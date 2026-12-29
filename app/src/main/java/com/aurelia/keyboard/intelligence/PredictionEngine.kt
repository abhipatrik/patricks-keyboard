package com.aurelia.keyboard.intelligence

import android.content.Context
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Multi-Layer Gboard-Style Offline Prediction & Typo-Recovery Engine:
 * - Layer 1: Adaptive User Habit Memory (personal words + on-device learned user bigrams)
 * - Layer 2: Massive Context N-gram Engine (trigrams.txt + 8,500-key / 30,053-transition Google & Hinglish bigrams)
 * - Layer 3: Multi-Error Typo Recovery (QuickFixes, repeat-char collapse, missing-space split,
 *            phonetic English/Hinglish normalization, consonant skeleton index, 2-error spatial Damerau-Levenshtein)
 * - Layer 4: Two-Tier Dictionary (48K instant core + 935,717-word packed binary dict_full.pak in ~14MB compact RAM)
 * - Layer 5: Unified Score Fusion -> exact 3-slot Gboard strip [left/verbatim, CENTER PRIMARY, right alternate]
 */
class PredictionEngine(context: Context? = null) {

    data class WordEntry(val word: String, val score: Int)

    private val coreWords: List<WordEntry>
    private val wordRank: Map<String, Int>
    private val byPrefix1: Array<ArrayList<WordEntry>> = Array(26) { ArrayList() }
    private val byPrefix2: HashMap<Int, ArrayList<WordEntry>> = HashMap()
    private val glideBuckets: Array<Array<ArrayList<WordEntry>>> =
        Array(26) { Array(26) { ArrayList() } }
    private val fuzzyBuckets: Array<Array<ArrayList<WordEntry>>> =
        Array(26) { Array(18) { ArrayList() } }

    // Layer 3 indexes: Phonetic (Hinglish/English sound-alike) & Consonant Skeleton (vowel-drop typos)
    private val phoneticIndex: HashMap<String, ArrayList<WordEntry>> = HashMap(16000)
    private val skeletonIndex: HashMap<String, ArrayList<WordEntry>> = HashMap(14000)

    @Volatile
    private var extDict: ExtendedDictionary? = null

    private val bigrams: Map<String, List<String>>
    private val trigrams: Map<String, List<String>>

    init {
        val loaded = if (context != null) loadDictionaryFromAssets(context) else emptyList()
        coreWords = if (loaded.isNotEmpty()) loaded else fallbackLexicon()

        val rankMap = HashMap<String, Int>(coreWords.size * 2)
        var indexedPhonetic = 0
        for (entry in coreWords) {
            val w = entry.word
            rankMap[w] = entry.score
            val c0 = w[0] - 'a'
            if (c0 !in 0..25) continue

            byPrefix1[c0].add(entry)
            if (w.length >= 2) {
                val key2 = (c0 shl 8) or w[1].code
                byPrefix2.getOrPut(key2) { ArrayList() }.add(entry)
            }
            if (w.length in 2..17 && w.all { it in 'a'..'z' }) {
                val last = w.last() - 'a'
                if (last in 0..25) {
                    glideBuckets[c0][last].add(entry)
                }
                fuzzyBuckets[c0][w.length].add(entry)

                // Index top 18,000 everyday words for phonetic & consonant-skeleton typo recovery
                if (indexedPhonetic < 18000 && w.length >= 3) {
                    val pk = phoneticKey(w)
                    if (pk.length >= 2) {
                        val list = phoneticIndex.getOrPut(pk) { ArrayList(3) }
                        if (list.size < 4) list.add(entry)
                    }
                    if (indexedPhonetic < 15000 && w.length >= 4) {
                        val sk = consonantSkeleton(w)
                        if (sk.length >= 3) {
                            val list = skeletonIndex.getOrPut(sk) { ArrayList(3) }
                            if (list.size < 4) list.add(entry)
                        }
                    }
                    indexedPhonetic++
                }
            }
        }
        wordRank = rankMap

        val loadedBigrams = if (context != null) loadBigramsFromAssets(context) else emptyMap()
        bigrams = if (loadedBigrams.isNotEmpty()) loadedBigrams else fallbackBigrams()

        val mergedTrigrams = HashMap<String, List<String>>(420)
        mergedTrigrams.putAll(baseTrigramsMap())
        if (context != null) {
            loadTrigramsFromAssets(context).forEach { (k, vs) ->
                val existing = mergedTrigrams[k]
                mergedTrigrams[k] = if (existing == null) vs else (existing + vs).distinct().take(4)
            }
        }
        trigrams = mergedTrigrams

        // Load full 935,717-word compact binary dictionary off the main thread (zero ANR!)
        if (context != null) {
            val appCtx = context.applicationContext
            Thread({
                extDict = loadExtendedDictionary(appCtx)
            }, "dict-ext-loader").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY + 1
                start()
            }
        }
    }

    private fun loadDictionaryFromAssets(context: Context): List<WordEntry> {
        return try {
            val list = ArrayList<WordEntry>(49000)
            context.assets.open("dict_en_hi.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val word = line.substring(0, tab).trim().lowercase()
                    val score = line.substring(tab + 1).trim().toIntOrNull() ?: continue
                    if (word.isNotEmpty() && word[0] in 'a'..'z') {
                        list.add(WordEntry(word, score))
                    }
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun loadBigramsFromAssets(context: Context): Map<String, List<String>> {
        return try {
            val map = HashMap<String, List<String>>(9000)
            context.assets.open("bigrams.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val key = line.substring(0, tab).trim().lowercase()
                    val vals = line.substring(tab + 1).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    if (key.isNotEmpty() && vals.isNotEmpty()) {
                        map[key] = vals
                    }
                }
            }
            map
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun loadTrigramsFromAssets(context: Context): Map<String, List<String>> {
        return try {
            val map = HashMap<String, List<String>>(400)
            context.assets.open("trigrams.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val key = line.substring(0, tab).trim().lowercase()
                    val vals = line.substring(tab + 1).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    if (key.isNotEmpty() && vals.isNotEmpty()) {
                        map[key] = vals
                    }
                }
            }
            map
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private val quickFixes: Map<String, String> = mapOf(
        "teh" to "the", "hte" to "the", "tge" to "the", "adn" to "and", "nad" to "and",
        "taht" to "that", "thta" to "that", "wiht" to "with", "wtih" to "with",
        "yuo" to "you", "oyu" to "you", "yoi" to "you", "u" to "you", "ur" to "your", "yoru" to "your",
        "r" to "are", "i" to "I", "im" to "I'm", "ive" to "I've", "ill" to "I'll", "id" to "I'd",
        "iam" to "I am", "dont" to "don't", "cant" to "can't", "wont" to "won't", "didnt" to "didn't",
        "doesnt" to "doesn't", "isnt" to "isn't", "arent" to "aren't", "wasnt" to "wasn't",
        "werent" to "weren't", "wouldnt" to "wouldn't", "shouldnt" to "shouldn't",
        "couldnt" to "couldn't", "havent" to "haven't", "hasnt" to "hasn't",
        "thats" to "that's", "whats" to "what's", "wheres" to "where's", "whens" to "when's",
        "heres" to "here's", "theres" to "there's", "youre" to "you're", "youll" to "you'll",
        "youve" to "you've", "theyre" to "they're", "lets" to "let's",
        "helo" to "hello", "hllo" to "hello", "gello" to "hello", "hwllo" to "hello", "hellp" to "hello",
        "godo" to "good", "goood" to "good", "gud" to "good",
        "thnaks" to "thanks", "thansk" to "thanks", "thx" to "thanks", "tnx" to "thanks", "tx" to "thanks",
        "plese" to "please", "plz" to "please", "pls" to "please", "plss" to "please", "plzz" to "please",
        "sory" to "sorry", "srry" to "sorry", "beutiful" to "beautiful", "beautifull" to "beautiful",
        "keybord" to "keyboard", "keybaord" to "keyboard", "tomorow" to "tomorrow", "tommorow" to "tomorrow",
        "tmrw" to "tomorrow", "recieve" to "receive", "beleive" to "believe", "definatly" to "definitely",
        "definately" to "definitely", "seperate" to "separate", "occured" to "occurred",
        "wht" to "what", "abt" to "about", "bcz" to "because", "becoz" to "because", "cuz" to "because",
        "msg" to "message", "msgs" to "messages", "hav" to "have", "hv" to "have",
        "wen" to "when", "wr" to "where", "whr" to "where", "snd" to "send", "gd" to "good",
        "morn" to "morning", "mrng" to "morning", "evng" to "evening", "nite" to "night", "gn" to "good night",
        "frnd" to "friend", "frnds" to "friends", "wth" to "with", "frm" to "from",
        "tody" to "today", "tday" to "today", "wrk" to "work", "bday" to "birthday",
        "congo" to "congrats", "awsm" to "awesome", "grt" to "great", "phn" to "phone",
        "yr" to "your", "clg" to "college", "ofc" to "office", "prob" to "problem",
        "smth" to "something", "nthg" to "nothing", "evry" to "every", "evrything" to "everything",
        "rly" to "really", "rlly" to "really", "bc" to "because", "np" to "no problem",
        "omw" to "on my way", "brb" to "be right back", "idk" to "I don't know",
        "tbh" to "to be honest", "btw" to "by the way", "thankyou" to "thank you",
        // Common Hinglish shortcuts & missing spaces
        "nhi" to "nahi", "ni" to "nahi", "h" to "hai", "hn" to "haan", "kr" to "kar",
        "kro" to "karo", "krna" to "karna", "krde" to "kardo", "bht" to "bahut", "bhut" to "bahut",
        "thk" to "theek", "m" to "main", "ap" to "aap", "tujh" to "tujhe", "mujh" to "mujhe",
        "smjh" to "samajh", "zyda" to "zyada", "jyda" to "zyada", "cl" to "call",
        "kyahai" to "kya hai", "theekhai" to "theek hai", "thikh" to "theek hai",
        "achha" to "accha", "bohot" to "bahut", "ksiae" to "kaise", "kese" to "kaise"
    )

    private fun baseTrigramsMap(): Map<String, List<String>> = mapOf(
        "how are" to listOf("you", "things", "your"),
        "how is" to listOf("it", "your", "everything"),
        "what are" to listOf("you", "we", "they"),
        "what is" to listOf("your", "the", "this"),
        "where are" to listOf("you", "we", "they"),
        "when are" to listOf("you", "we", "they"),
        "why are" to listOf("you", "we", "they"),
        "i am" to listOf("not", "going", "good"),
        "i'm not" to listOf("sure", "going", "able"),
        "i have" to listOf("to", "a", "been"),
        "i will" to listOf("be", "send", "call"),
        "i want" to listOf("to", "a", "you"),
        "i need" to listOf("to", "help", "some"),
        "i think" to listOf("it", "we", "you"),
        "i love" to listOf("you", "this", "it"),
        "i can" to listOf("do", "help", "send"),
        "i don't" to listOf("know", "think", "have"),
        "i would" to listOf("love", "like", "be"),
        "thank you" to listOf("so", "very", "for"),
        "thanks for" to listOf("the", "your", "sharing"),
        "good morning" to listOf("everyone", "have", "to"),
        "good night" to listOf("sweet", "everyone", "all"),
        "good evening" to listOf("everyone", "sir", "ma'am"),
        "see you" to listOf("soon", "tomorrow", "later"),
        "talk to" to listOf("you", "me", "him"),
        "on my" to listOf("way", "phone", "own"),
        "let me" to listOf("know", "check", "see"),
        "looking forward" to listOf("to", "for", "with"),
        "have a" to listOf("great", "good", "nice"),
        "this is" to listOf("so", "the", "really"),
        "it is" to listOf("not", "so", "a"),
        "that is" to listOf("so", "great", "true"),
        "can you" to listOf("please", "send", "help"),
        "could you" to listOf("please", "send", "check"),
        "would you" to listOf("like", "please", "be"),
        "please send" to listOf("me", "the", "it"),
        "please let" to listOf("me", "us", "them"),
        "do you" to listOf("want", "have", "know"),
        "are you" to listOf("free", "coming", "okay"),
        "what time" to listOf("is", "are", "should"),
        "no problem" to listOf("at", "bro", "thanks"),
        "a lot" to listOf("of", "for", "to"),
        "all the" to listOf("best", "time", "way"),
        "my name" to listOf("is", "and", "was"),
        "nice to" to listOf("meet", "see", "know"),
        "happy birthday" to listOf("to", "bro", "dear"),
        "take care" to listOf("of", "and", "bro"),
        "as soon" to listOf("as", "possible", "i"),
        "soon as" to listOf("possible", "i", "you"),
        "going to" to listOf("be", "do", "the"),
        "want to" to listOf("go", "see", "do"),
        "need to" to listOf("be", "do", "check"),
        "will be" to listOf("there", "in", "done"),
        "call me" to listOf("when", "later", "back"),
        "text me" to listOf("when", "later", "back"),
        // Everyday conversational Hinglish trigrams
        "kya kar" to listOf("rahe", "raha", "rahi"),
        "kya haal" to listOf("hai", "hain", "chal"),
        "kya baat" to listOf("hai", "hain", "yaar"),
        "main abhi" to listOf("aa", "ghar", "bahar"),
        "main theek" to listOf("hoon", "hu", "hun"),
        "aap kaise" to listOf("hain", "ho", "hai"),
        "tum kaise" to listOf("ho", "hai", "hain"),
        "tum kahan" to listOf("ho", "ja", "ho"),
        "aap kahan" to listOf("hain", "ho", "ja"),
        "thik hai" to listOf("bhai", "main", "yaar"),
        "theek hai" to listOf("bhai", "main", "yaar"),
        "accha hai" to listOf("yaar", "bhai", "bahut"),
        "bahut accha" to listOf("hai", "lag", "tha"),
        "bahut badiya" to listOf("hai", "yaar", "bhai"),
        "kab aa" to listOf("rahe", "raha", "rahi"),
        "aa raha" to listOf("hoon", "hai", "hun"),
        "ja raha" to listOf("hoon", "hai", "hun"),
        "kar raha" to listOf("hoon", "hai", "hun"),
        "kar rahe" to listOf("ho", "hain", "the"),
        "bhej do" to listOf("bhai", "yaar", "please"),
        "bata do" to listOf("bhai", "yaar", "please"),
        "kal milte" to listOf("hain", "hai", "bhai"),
        "nahi pata" to listOf("yaar", "bhai", "mujhe"),
        "mujhe nahi" to listOf("pata", "lagta", "chahiye"),
        "samajh nahi" to listOf("aaya", "aayi", "aa"),
        "bhai kya" to listOf("haal", "kar", "baat"),
        "kya ho" to listOf("raha", "gaya", "sakta"),
        "abhi tak" to listOf("nahi", "kuch", "aaya"),
        "koi baat" to listOf("nahi", "hai", "yaar"),
        "chalo theek" to listOf("hai", "bhai", "phir"),
        "kal subah" to listOf("milte", "baat", "aana"),
        "aaj raat" to listOf("milte", "ko", "free"),
        "thodi der" to listOf("mein", "baad", "ruk"),
        "ek minute" to listOf("ruk", "ruko", "bhai"),
        "ghar pahunch" to listOf("gaya", "gaye", "kar"),
        "call kar" to listOf("raha", "lena", "du"),
        "whatsapp par" to listOf("bhej", "msg", "message"),
        "mere ko" to listOf("nahi", "bhi", "lagta"),
        "tujhe pata" to listOf("hai", "kya", "tha"),
        "aapko pata" to listOf("hai", "kya", "tha"),
        "good evening" to listOf("everyone", "bro", "sir"),
        "where are" to listOf("you", "we", "they"),
        "let's go" to listOf("for", "to", "out"),
        "sounds good" to listOf("to", "bro", "thanks"),
        "no worries" to listOf("at", "bro", "mate"),
        "just checking" to listOf("in", "if", "on"),
        "got it" to listOf("thanks", "bro", "will"),
        "i'm going" to listOf("to", "home", "out"),
        "i'm on" to listOf("my", "the", "it"),
        "will call" to listOf("you", "later", "back"),
        "will send" to listOf("you", "it", "the")
    )

    private val hinglishAnchors: Set<String> = hashSetOf(
        "kya", "hai", "hain", "nahi", "nhi", "bhai", "yaar", "main", "tum", "aap", "hum",
        "woh", "wo", "yeh", "ye", "kaise", "kahan", "kaha", "kyun", "kyu", "kab", "accha",
        "achha", "theek", "thik", "bahut", "bohot", "bht", "kar", "karo", "karna", "raha",
        "rahe", "rahi", "hoon", "hu", "hun", "tha", "the", "thi", "mein", "aur", "bhi",
        "toh", "to", "ab", "abhi", "phir", "fir", "kal", "aaj", "mujhe", "tujhe", "unhe",
        "hume", "mere", "tere", "apne", "apna", "apni", "sab", "kuch", "koi", "wala", "wali",
        "bhej", "bata", "milte", "chalo", "dekho", "suno", "ruk", "ruko", "haan", "hn", "ji",
        "arre", "arey", "paisa", "paise", "ghar", "kaam", "khana", "paani", "pyar", "dil",
        "dost", "zindagi", "mast", "badiya", "badhiya", "shukriya", "namaste", "mat", "hua",
        "hui", "huye", "gaya", "gayi", "gaye", "diya", "liya", "kiya", "sakta", "sakte",
        "sakti", "chahiye", "lagta", "lagti", "pata", "samajh", "bol", "bola", "boli",
        "sun", "suna", "dekh", "dekha", "baat", "log", "waqt", "samay", "subah", "shaam",
        "raat", "din", "matlab", "kyunki", "agar", "jab", "tab", "lekin", "magar", "sirf",
        "bas", "thoda", "zyada", "jyada", "kam", "bilkul", "zaroor", "shayad", "dono",
        "yahan", "wahan", "jahan", "kidhar", "idhar", "udhar", "haal", "chalta", "chal",
        "aaya", "aayi", "aaye", "aana", "jaana", "jana", "khush", "yaad", "neend", "aajkal"
    )

    private val qwertyCoords: Map<Char, Pair<Float, Float>> = buildMap {
        "qwertyuiop".forEachIndexed { i, c -> put(c, i.toFloat() to 0f) }
        "asdfghjkl".forEachIndexed { i, c -> put(c, (i + 0.5f) to 1f) }
        "zxcvbnm".forEachIndexed { i, c -> put(c, (i + 1.5f) to 2f) }
    }

    private val firstLetterNeighbors: Array<IntArray> = Array(26) { idx ->
        val ch = ('a' + idx)
        qwertyCoords.entries
            .map { (c, _) -> (c - 'a') to keyDistance(ch, c) }
            .filter { it.second <= 1.6f }
            .sortedBy { it.second }
            .map { it.first }
            .toIntArray()
    }

    fun getGlideCandidates(startIdx: Int, endIdx: Int): List<WordEntry> {
        if (startIdx !in 0..25 || endIdx !in 0..25) return emptyList()
        return glideBuckets[startIdx][endIdx]
    }

    fun getWordScore(word: String): Int = wordRank[word] ?: (extDict?.lookupScore(word) ?: 0)

    fun getBigramPredictions(previousWord: String): Set<String> {
        val prev = previousWord.trim().lowercase().trimEnd('.', ',', '!', '?', ';', ':')
        return bigrams[prev]?.toSet() ?: emptySet()
    }

    fun suggest(
        currentWord: String,
        previousWord: String,
        twoWordsBack: String = "",
        personal: Map<String, Int> = emptyMap(),
        userBigramNext: List<String> = emptyList(),
        userTrigramNext: List<String> = emptyList()
    ): List<String> {
        val raw = currentWord.trim()
        val prev = previousWord.trim().lowercase().trimEnd('.', ',', '!', '?', ';', ':')
        val prev2 = twoWordsBack.trim().lowercase().trimEnd('.', ',', '!', '?', ';', ':')
        val trigramKey = if (prev2.isNotEmpty() && prev.isNotEmpty()) "$prev2 $prev" else ""
        val inHinglishContext = prev in hinglishAnchors || prev2 in hinglishAnchors

        // === Next-word prediction (empty current token): User Trigrams -> User Bigrams -> Trigrams -> 30K Bigrams ===
        if (raw.isEmpty()) {
            val combined = ArrayList<String>(8)
            combined.addAll(userTrigramNext)
            combined.addAll(userBigramNext)
            trigrams[trigramKey]?.let { combined.addAll(it) }
            bigrams[prev]?.let { combined.addAll(it) }
            val unique = combined.distinct()
            val list = if (unique.isNotEmpty()) unique.take(3) else listOf("I", "The", "How")
            return when {
                list.size >= 3 -> listOf(list[1], list[0], list[2])
                else -> list.take(3)
            }
        }

        val lower = raw.lowercase()
        val isAllCaps = raw.length > 1 && raw.all { it.isUpperCase() }
        val isTitleCase = raw.first().isUpperCase() && !isAllCaps

        val ext = extDict
        val exactTier1 = wordRank[lower]
        val exactValid = exactTier1 != null || personal.containsKey(lower) || (ext?.lookupScore(lower) ?: 0) > 0
        val quickFix = quickFixes[lower]

        val triCtxSet = trigrams[trigramKey]?.toSet() ?: emptySet()
        val biCtxSet = bigrams[prev]?.toSet() ?: emptySet()
        val userTriSet = userTrigramNext.toSet()
        val userBiSet = userBigramNext.toSet()

        // === Layer 3a: Direct Gboard-style contraction / shorthand fix ===
        if (quickFix != null && !quickFix.equals(raw, ignoreCase = false)) {
            val alt = findPrefixCandidates(lower, personal, limit = 4)
                .sortedByDescending { e ->
                    e.score +
                        (if (e.word in userTriSet) 420 else 0) +
                        (if (e.word in userBiSet) 280 else 0) +
                        (if (e.word in triCtxSet) 320 else 0) +
                        (if (e.word in biCtxSet) 200 else 0)
                }
                .firstOrNull { !it.word.equals(quickFix, ignoreCase = true) }?.word
            val fixed = if (quickFix.contains(' ')) quickFix else applyCase(quickFix, isTitleCase, isAllCaps)
            return listOfNotNull(
                raw,
                fixed,
                alt?.let { applyCase(it, isTitleCase, isAllCaps) }
            ).distinct().take(3)
        }

        // === Layer 5: Multi-signal candidate fusion map (word -> fused score) ===
        val contextBoost = HashSet<String>(12).apply {
            addAll(biCtxSet)
            addAll(triCtxSet)
        }
        val userCtxBoost = HashSet<String>(8).apply {
            addAll(userBiSet)
            addAll(userTriSet)
        }

        val fused = LinkedHashMap<String, Int>(36)
        fun addCandidate(word: String, score: Int) {
            val prevScore = fused[word]
            if (prevScore == null || score > prevScore) {
                fused[word] = score
            }
        }

        // Layer 4a: Fast Tier 1 prefix completions with tiered context fusion
        val prefixHits = findPrefixCandidates(lower, personal, limit = 48)
        for (entry in prefixHits) {
            val exactBonus = if (entry.word == lower && exactValid) 135 else 0
            val ctxBonus = when {
                entry.word in triCtxSet -> 380
                entry.word in biCtxSet -> 240
                else -> 0
            }
            val userCtxBonus = when {
                entry.word in userTriSet -> 440
                entry.word in userBiSet -> 310
                else -> 0
            }
            val langBonus = if (inHinglishContext && entry.word in hinglishAnchors) 125 else 0
            val distPenalty = (entry.word.length - lower.length) * 9
            addCandidate(entry.word, entry.score + exactBonus + ctxBonus + userCtxBonus + langBonus - distPenalty)
        }

        // Also seed exact trigram / user-trigram / bigram prefix hits even if Tier 1 limit skipped them
        for (w in (userTrigramNext + userBigramNext + (trigrams[trigramKey] ?: emptyList()) + (bigrams[prev] ?: emptyList()))) {
            if (w.startsWith(lower) && !fused.containsKey(w)) {
                val base = wordRank[w] ?: 520
                val ctxBonus = when {
                    w in userTriSet -> 440
                    w in triCtxSet -> 380
                    w in userBiSet -> 310
                    else -> 240
                }
                addCandidate(w, base + ctxBonus - (w.length - lower.length) * 8)
            }
        }

        // Layer 4b: Extended 935,717-word binary-search completion fallback
        if (ext != null && (prefixHits.size < 4 || (lower.length >= 4 && exactTier1 == null))) {
            val seen = prefixHits.mapTo(HashSet(prefixHits.size * 2)) { it.word }
            for (entry in ext.findPrefix(lower, exclude = seen, limit = 14)) {
                val exactBonus = if (entry.word == lower) 160 else 0
                val langBonus = if (inHinglishContext && entry.word in hinglishAnchors) 125 else 0
                val distPenalty = (entry.word.length - lower.length) * 11
                addCandidate(entry.word, entry.score + exactBonus + langBonus - distPenalty)
            }
        }

        // Layer 3b: Repeated-character collapse ("helloooo" -> "hello", "acchaaa" -> "accha")
        if (!exactValid && lower.length >= 3) {
            val collapsed = collapseRepeats(lower)
            if (collapsed != lower) {
                val cScore = wordRank[collapsed] ?: (ext?.lookupScore(collapsed) ?: 0)
                if (cScore > 0) addCandidate(collapsed, cScore + 260)
                val collapsedOne = collapseToSingle(lower)
                if (collapsedOne != collapsed && collapsedOne != lower) {
                    val c1Score = wordRank[collapsedOne] ?: (ext?.lookupScore(collapsedOne) ?: 0)
                    if (c1Score > 0) addCandidate(collapsedOne, c1Score + 220)
                }
            }
        }

        // Layer 3c: Phonetic sound-alike matching (huge for Hinglish & phonetic English!)
        if (lower.length >= 3 && (!exactValid || fused.size < 3)) {
            val pk = phoneticKey(lower)
            phoneticIndex[pk]?.forEach { entry ->
                if (entry.word != lower) {
                    val ctxBonus = if (entry.word in contextBoost) 210 else 0
                    val langBonus = if (inHinglishContext && entry.word in hinglishAnchors) 115 else 0
                    val simBonus = if (entry.word[0] == lower[0]) 60 else 0
                    addCandidate(entry.word, entry.score + ctxBonus + langBonus + simBonus - 120)
                }
            }
        }

        // Layer 3d: Consonant-skeleton (vowel-dropped typos: "beautfl" -> "beautiful", "smjh" -> "samajh")
        if (lower.length >= 4 && (!exactValid || fused.size < 3)) {
            val sk = consonantSkeleton(lower)
            if (sk.length >= 3) {
                skeletonIndex[sk]?.forEach { entry ->
                    if (entry.word != lower) {
                        val ctxBonus = if (entry.word in contextBoost) 190 else 0
                        val langBonus = if (inHinglishContext && entry.word in hinglishAnchors) 100 else 0
                        addCandidate(entry.word, entry.score + ctxBonus + langBonus - 140)
                    }
                }
            }
        }

        // Layer 3e: Missing-space split recovery ("howare" -> "how are", "kyahai" -> "kya hai")
        var splitSuggestion: String? = null
        if (!exactValid && lower.length in 5..16) {
            splitSuggestion = findBestSplit(lower)
        }

        // Layer 3f: 2-error tolerant Spatial QWERTY + Damerau-Levenshtein fuzzy correction
        if (lower.length >= 2 && (!exactValid || fused.size < 3)) {
            val maxDist = if (lower.length >= 5) 1.95f else 1.45f
            val minFreq = if (exactValid) 420 else 280
            val fuzzy = findFuzzyCandidates(
                lower = lower,
                exclude = fused.keys,
                maxDist = maxDist,
                minFreq = minFreq,
                contextBoost = contextBoost,
                userCtxBoost = userCtxBoost,
                limit = 4
            )
            for ((w, sc) in fuzzy) {
                val langBonus = if (inHinglishContext && w in hinglishAnchors) 110 else 0
                addCandidate(w, sc + langBonus)
            }
        }

        val rankedWords = fused.entries
            .sortedByDescending { it.value }
            .map { applyCase(it.key, isTitleCase, isAllCaps) }
            .distinct()
            .take(3)
            .toMutableList()

        if (splitSuggestion != null && rankedWords.size < 3) {
            rankedWords.add(if (rankedWords.isEmpty()) 0 else 1, splitSuggestion)
        } else if (splitSuggestion != null && !exactValid && fused.values.maxOrNull()?.let { it < 420 } == true) {
            rankedWords.add(0, splitSuggestion)
        }

        val ranked = rankedWords.distinct().take(3)
        if (ranked.isEmpty()) return listOf(raw)
        if (ranked.size == 1) {
            return if (ranked[0].equals(raw, ignoreCase = true)) listOf(raw) else listOf(raw, ranked[0])
        }

        val primary = ranked[0]
        return if (!exactValid && !primary.startsWith(raw, ignoreCase = true)) {
            listOfNotNull(raw, primary, ranked.getOrNull(1)).distinct().take(3)
        } else if (exactValid && !primary.equals(raw, ignoreCase = true)) {
            listOfNotNull(raw, primary, ranked.getOrNull(1)).distinct().take(3)
        } else {
            listOfNotNull(ranked.getOrNull(1), primary, ranked.getOrNull(2)).distinct().take(3)
        }
    }

    fun autoCorrectionFor(
        word: String,
        personal: Map<String, Int> = emptyMap(),
        previousWord: String = "",
        twoWordsBack: String = "",
        userBigramNext: List<String> = emptyList(),
        userTrigramNext: List<String> = emptyList()
    ): String? {
        val raw = word.trim()
        if (raw.isEmpty() || raw.any { !it.isLetter() && it != '\'' }) return null
        val lower = raw.lowercase()
        val isAllCaps = raw.length > 1 && raw.all { it.isUpperCase() }
        val isTitleCase = raw.first().isUpperCase() && !isAllCaps

        quickFixes[lower]?.let { fixed ->
            if (!fixed.contains(' ') && fixed != raw) return applyCase(fixed, isTitleCase, isAllCaps)
        }
        // NEVER auto-correct a valid word from Tier 1 OR the 935,717-word Tier 2 dictionary!
        if (raw.length < 3 || wordRank.containsKey(lower) || personal.containsKey(lower) || (extDict?.lookupScore(lower) ?: 0) > 0) {
            return null
        }

        // 1. Check repeated-character collapse ("helloooo" -> "hello")
        val collapsed = collapseRepeats(lower)
        if (collapsed != lower && (wordRank[collapsed] ?: 0) >= 420) {
            return applyCase(collapsed, isTitleCase, isAllCaps)
        }

        // 2. Check high-confidence spatial edit correction boosted by full trigram/bigram/user context
        val prev = previousWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        val prev2 = twoWordsBack.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        val ctx = HashSet<String>(12).apply {
            bigrams[prev]?.let { addAll(it) }
            if (prev2.isNotEmpty() && prev.isNotEmpty()) {
                trigrams["$prev2 $prev"]?.let { addAll(it) }
            }
        }
        val userCtx = HashSet<String>(8).apply {
            addAll(userBigramNext)
            addAll(userTrigramNext)
        }
        val best = findFuzzyCandidates(
            lower = lower,
            exclude = emptySet(),
            maxDist = if (lower.length >= 5) 1.32f else 1.02f,
            minFreq = 420,
            contextBoost = ctx,
            userCtxBoost = userCtx,
            limit = 1
        ).firstOrNull()?.first
        if (best != null) return applyCase(best, isTitleCase, isAllCaps)

        // 3. Fallback: high-confidence skeleton match (only if exact unique match in top 15K)
        if (lower.length >= 5) {
            val sk = consonantSkeleton(lower)
            val skHits = skeletonIndex[sk]?.filter { it.score >= 600 && abs(it.word.length - lower.length) <= 2 }
            if (skHits != null && skHits.size == 1) {
                return applyCase(skHits[0].word, isTitleCase, isAllCaps)
            }
        }
        return null
    }

    private fun findPrefixCandidates(
        lower: String,
        personal: Map<String, Int>,
        limit: Int
    ): List<WordEntry> {
        val c0 = lower[0] - 'a'
        if (c0 !in 0..25) return emptyList()

        val bucket = if (lower.length >= 2) {
            val key2 = (c0 shl 8) or lower[1].code
            byPrefix2[key2] ?: emptyList()
        } else {
            byPrefix1[c0]
        }

        val out = ArrayList<WordEntry>(limit)
        for (entry in bucket) {
            if (entry.word.startsWith(lower)) {
                val pBonus = (personal[entry.word] ?: 0) * 105
                out.add(if (pBonus > 0) WordEntry(entry.word, entry.score + pBonus) else entry)
                if (out.size >= limit && pBonus == 0) break
            }
        }
        if (personal.isNotEmpty()) {
            for ((w, count) in personal) {
                if (w.startsWith(lower) && !wordRank.containsKey(w)) {
                    out.add(WordEntry(w, 550 + count * 110))
                }
            }
        }
        return out
    }

    private fun findFuzzyCandidates(
        lower: String,
        exclude: Set<String>,
        maxDist: Float,
        minFreq: Int,
        contextBoost: Set<String>,
        userCtxBoost: Set<String>,
        limit: Int
    ): List<Pair<String, Int>> {
        val c0 = lower[0] - 'a'
        if (c0 !in 0..25) return emptyList()

        val lenDelta = if (lower.length >= 6) 2 else 1
        val minLen = (lower.length - lenDelta).coerceAtLeast(2)
        val maxLen = (lower.length + lenDelta).coerceAtMost(17)
        val neighbors = firstLetterNeighbors[c0]
        val scored = ArrayList<Pair<String, Int>>(24)

        for (nIdx in neighbors) {
            for (len in minLen..maxLen) {
                val bucket = fuzzyBuckets[nIdx][len]
                for (entry in bucket) {
                    if (entry.score < minFreq) break
                    if (entry.word in exclude) continue
                    val d = spatialEditDistance(lower, entry.word)
                    if (d <= maxDist) {
                        val ctxBonus = if (entry.word in contextBoost) 160 else 0
                        val uBonus = if (entry.word in userCtxBoost) 220 else 0
                        scored.add(entry.word to (entry.score + ctxBonus + uBonus - (d * 460).toInt()))
                    }
                }
            }
        }
        return scored.sortedByDescending { it.second }.take(limit)
    }

    private fun findBestSplit(lower: String): String? {
        var bestPair: String? = null
        var bestScore = 0
        for (i in 2 until lower.length - 1) {
            val left = lower.substring(0, i)
            val right = lower.substring(i)
            val s1 = wordRank[left] ?: continue
            val s2 = wordRank[right] ?: continue
            if (s1 >= 730 && s2 >= 730) {
                val biHit = if (bigrams[left]?.contains(right) == true) 300 else 0
                val total = s1 + s2 + biHit
                if (total > bestScore) {
                    bestScore = total
                    bestPair = "$left $right"
                }
            }
        }
        return bestPair
    }

    private fun collapseRepeats(s: String): String {
        val sb = StringBuilder(s.length)
        var run = 1
        for (i in s.indices) {
            val c = s[i]
            if (i > 0 && c == s[i - 1]) {
                run++
                if (run <= 2) sb.append(c)
            } else {
                run = 1
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun collapseToSingle(s: String): String {
        val sb = StringBuilder(s.length)
        for (i in s.indices) {
            if (i == 0 || s[i] != s[i - 1]) sb.append(s[i])
        }
        return sb.toString()
    }

    /**
     * Phonetic normalization tuned for BOTH English & Indian Hinglish chat spellings:
     * "theek"/"thik", "kaise"/"kese", "jyada"/"zyada", "phone"/"fone", "accha"/"acha".
     */
    private fun phoneticKey(word: String): String {
        var s = word.lowercase()
            .replace("ph", "f")
            .replace("ck", "k")
            .replace("chh", "ch")
            .replace("sh", "s")
            .replace("th", "t")
            .replace("dh", "d")
            .replace("gh", "g")
            .replace("kh", "k")
            .replace("bh", "b")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("aa", "a")
            .replace("ai", "e")
            .replace("au", "o")
            .replace('v', 'w')
            .replace('z', 'j')
            .replace('q', 'k')
        if (s.startsWith('c')) s = "k" + s.substring(1)
        return collapseToSingle(s)
    }

    private fun consonantSkeleton(word: String): String {
        val sb = StringBuilder(word.length)
        for (i in word.indices) {
            val c = word[i]
            if (i == 0 || c !in "aeiou") {
                if (sb.isEmpty() || sb[sb.length - 1] != c) {
                    sb.append(c)
                }
            }
        }
        return sb.toString()
    }

    private fun applyCase(word: String, titleCase: Boolean, allCaps: Boolean): String {
        if (word == "I" || word.startsWith("I'")) return word
        return when {
            allCaps -> word.uppercase()
            titleCase -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }
    }

    private fun spatialEditDistance(a: String, b: String): Float {
        val m = a.length
        val n = b.length
        val dp = Array(m + 1) { FloatArray(n + 1) }
        for (i in 0..m) dp[i][0] = i.toFloat()
        for (j in 0..n) dp[0][j] = j.toFloat()

        for (i in 1..m) {
            for (j in 1..n) {
                val c1 = a[i - 1]
                val c2 = b[j - 1]
                val subCost = if (c1 == c2) 0f else {
                    when {
                        keyDistance(c1, c2) <= 1.25f -> 0.45f
                        keyDistance(c1, c2) <= 1.80f -> 0.82f
                        else -> 1.12f
                    }
                }
                var best = min(dp[i - 1][j] + 1f, min(dp[i][j - 1] + 1f, dp[i - 1][j - 1] + subCost))
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, dp[i - 2][j - 2] + 0.38f)
                }
                dp[i][j] = best
            }
        }
        return dp[m][n]
    }

    private fun keyDistance(a: Char, b: Char): Float {
        val p1 = qwertyCoords[a] ?: return 4f
        val p2 = qwertyCoords[b] ?: return 4f
        val dx = p1.first - p2.first
        val dy = p1.second - p2.second
        return sqrt(dx * dx + dy * dy)
    }

    private fun fallbackLexicon(): List<WordEntry> = listOf(
        WordEntry("the", 998), WordEntry("to", 997), WordEntry("and", 995), WordEntry("you", 1000),
        WordEntry("i", 999), WordEntry("is", 993), WordEntry("hello", 887), WordEntry("kya", 914),
        WordEntry("kaise", 905), WordEntry("nahi", 913), WordEntry("accha", 895), WordEntry("theek", 891)
    )

    private fun fallbackBigrams(): Map<String, List<String>> = mapOf(
        "how" to listOf("are", "is", "about"),
        "kya" to listOf("haal", "kar", "hua"),
        "kaise" to listOf("ho", "hain", "aap")
    )

    private fun loadExtendedDictionary(context: Context): ExtendedDictionary? {
        return try {
            DataInputStream(
                BufferedInputStream(GZIPInputStream(context.assets.open("dict_full.pak")), 64 * 1024)
            ).use { dis ->
                val count = dis.readInt()
                val totalBytes = dis.readInt()
                if (count <= 0 || totalBytes <= 0 || count > 2_000_000) return null

                val scores = ShortArray(count)
                for (i in 0 until count) {
                    scores[i] = dis.readShort()
                }
                val lengths = ByteArray(count)
                dis.readFully(lengths)

                val offsets = IntArray(count)
                var cur = 0
                for (i in 0 until count) {
                    offsets[i] = cur
                    cur += (lengths[i].toInt() and 0xFF)
                }
                if (cur != totalBytes) return null

                val bytes = ByteArray(totalBytes)
                dis.readFully(bytes)
                ExtendedDictionary(count, scores, lengths, offsets, bytes)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Memory-compact packed ASCII binary-search dictionary holding 935,717 words in ~14.5 MB RAM
     * (vs ~300 MB for boxed String/HashMap entries!). Supports <0.01ms exact spell-check and
     * <0.2ms prefix completion lookup.
     */
    private class ExtendedDictionary(
        private val count: Int,
        private val scores: ShortArray,
        private val lengths: ByteArray,
        private val offsets: IntArray,
        private val bytes: ByteArray
    ) {
        fun lookupScore(word: String): Int {
            val len = word.length
            if (len == 0 || len > 25) return 0
            var lo = 0
            var hi = count - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compareAt(mid, word)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> return scores[mid].toInt()
                }
            }
            return 0
        }

        fun findPrefix(prefix: String, exclude: Set<String>, limit: Int): List<WordEntry> {
            val pLen = prefix.length
            if (pLen == 0 || pLen > 25) return emptyList()
            val start = lowerBound(prefix)
            val hits = ArrayList<WordEntry>(limit * 2)
            val maxScan = min(count, start + 400)
            for (i in start until maxScan) {
                if (!hasPrefixAt(i, prefix)) break
                val off = offsets[i]
                val wLen = lengths[i].toInt() and 0xFF
                val w = String(bytes, off, wLen, Charsets.US_ASCII)
                if (w !in exclude) {
                    hits.add(WordEntry(w, scores[i].toInt()))
                }
            }
            return hits.sortedByDescending { it.score }.take(limit)
        }

        private fun lowerBound(prefix: String): Int {
            var lo = 0
            var hi = count
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compareAt(mid, prefix) < 0) lo = mid + 1 else hi = mid
            }
            return lo
        }

        private fun compareAt(index: Int, key: String): Int {
            val off = offsets[index]
            val wLen = lengths[index].toInt() and 0xFF
            val kLen = key.length
            val minLen = min(wLen, kLen)
            for (i in 0 until minLen) {
                val b1 = bytes[off + i].toInt() and 0xFF
                val b2 = key[i].code
                if (b1 != b2) return b1 - b2
            }
            return wLen - kLen
        }

        private fun hasPrefixAt(index: Int, prefix: String): Boolean {
            val off = offsets[index]
            val wLen = lengths[index].toInt() and 0xFF
            val pLen = prefix.length
            if (wLen < pLen) return false
            for (i in 0 until pLen) {
                if ((bytes[off + i].toInt() and 0xFF) != prefix[i].code) return false
            }
            return true
        }
    }
}
