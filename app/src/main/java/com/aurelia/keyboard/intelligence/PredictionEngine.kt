package com.aurelia.keyboard.intelligence

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * High-accuracy Google Keyboard (Gboard) style offline predictive engine:
 * - Natural frequency ranking across everyday English + Indian conversational Hinglish
 * - Trigram & bigram contextual next-word prediction
 * - Strong prefix completion ("hel" -> "hello", "goi" -> "going", "tom" -> "tomorrow")
 * - Smart contractions & common typo auto-correction
 * - Exact 3-slot Gboard layout: [left/verbatim, CENTER PRIMARY, right alternate]
 */
class PredictionEngine {

    private val coreWords: List<Pair<String, Int>> = buildCoreLexicon()
    private val wordRank: Map<String, Int> = coreWords.toMap()

    private val quickFixes: Map<String, String> = mapOf(
        "teh" to "the", "hte" to "the", "adn" to "and", "nad" to "and",
        "taht" to "that", "thta" to "that", "wiht" to "with", "wtih" to "with",
        "yuo" to "you", "oyu" to "you", "u" to "you", "ur" to "your", "yoru" to "your",
        "r" to "are", "i" to "I", "im" to "I'm", "ive" to "I've", "ill" to "I'll", "id" to "I'd",
        "dont" to "don't", "cant" to "can't", "wont" to "won't", "didnt" to "didn't",
        "doesnt" to "doesn't", "isnt" to "isn't", "arent" to "aren't", "wasnt" to "wasn't",
        "werent" to "weren't", "wouldnt" to "wouldn't", "shouldnt" to "shouldn't",
        "couldnt" to "couldn't", "havent" to "haven't", "hasnt" to "hasn't",
        "thats" to "that's", "whats" to "what's", "wheres" to "where's", "whens" to "when's",
        "heres" to "here's", "theres" to "there's", "youre" to "you're", "youll" to "you'll",
        "youve" to "you've", "theyre" to "they're", "lets" to "let's",
        "helo" to "hello", "hllo" to "hello", "godo" to "good", "goood" to "good", "gud" to "good",
        "thnaks" to "thanks", "thansk" to "thanks", "thx" to "thanks", "tnx" to "thanks", "tx" to "thanks",
        "plese" to "please", "plz" to "please", "pls" to "please", "plss" to "please",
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
        "tbh" to "to be honest", "btw" to "by the way"
    )

    private val trigrams: Map<String, List<String>> = mapOf(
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
        "kya kar" to listOf("rahe", "raha", "rahi"),
        "kya haal" to listOf("hai", "hain", "chal"),
        "main abhi" to listOf("aa", "ghar", "bahar"),
        "aap kaise" to listOf("hain", "ho", "hai"),
        "tum kaise" to listOf("ho", "hai", "hain"),
        "thik hai" to listOf("bhai", "main", "hum")
    )

    private val bigrams: Map<String, List<String>> = mapOf(
        "i" to listOf("am", "will", "have"),
        "i'm" to listOf("not", "going", "on"),
        "you" to listOf("are", "can", "have"),
        "we" to listOf("are", "can", "will"),
        "they" to listOf("are", "have", "will"),
        "he" to listOf("is", "was", "will"),
        "she" to listOf("is", "was", "will"),
        "it" to listOf("is", "was", "will"),
        "this" to listOf("is", "one", "looks"),
        "that" to listOf("is", "was", "sounds"),
        "thank" to listOf("you", "so", "god"),
        "thanks" to listOf("for", "a", "so"),
        "good" to listOf("morning", "night", "to"),
        "have" to listOf("a", "to", "you"),
        "how" to listOf("are", "is", "about"),
        "what" to listOf("is", "are", "time"),
        "where" to listOf("are", "is", "did"),
        "when" to listOf("are", "is", "can"),
        "why" to listOf("are", "is", "not"),
        "please" to listOf("send", "let", "check"),
        "can" to listOf("you", "i", "we"),
        "will" to listOf("be", "send", "call"),
        "would" to listOf("you", "be", "like"),
        "could" to listOf("you", "be", "please"),
        "on" to listOf("my", "the", "time"),
        "in" to listOf("the", "a", "my"),
        "at" to listOf("the", "home", "work"),
        "to" to listOf("the", "be", "you"),
        "for" to listOf("the", "you", "me"),
        "with" to listOf("you", "me", "the"),
        "of" to listOf("the", "my", "you"),
        "my" to listOf("way", "phone", "name"),
        "your" to listOf("name", "phone", "time"),
        "our" to listOf("team", "plan", "meeting"),
        "let" to listOf("me", "us", "you"),
        "let's" to listOf("go", "meet", "do"),
        "see" to listOf("you", "the", "what"),
        "talk" to listOf("to", "soon", "later"),
        "sounds" to listOf("good", "great", "perfect"),
        "very" to listOf("good", "nice", "much"),
        "so" to listOf("much", "good", "sorry"),
        "really" to listOf("good", "nice", "like"),
        "just" to listOf("wanted", "checking", "got"),
        "don't" to listOf("know", "worry", "think"),
        "didn't" to listOf("get", "know", "see"),
        "hope" to listOf("you", "everything", "we"),
        "best" to listOf("regards", "wishes", "one"),
        "happy" to listOf("birthday", "to", "new"),
        "call" to listOf("me", "you", "later"),
        "send" to listOf("me", "the", "it"),
        "check" to listOf("the", "it", "this"),
        "wait" to listOf("a", "for", "i"),
        "going" to listOf("to", "home", "out"),
        "want" to listOf("to", "some", "it"),
        "need" to listOf("to", "some", "help"),
        "kya" to listOf("haal", "kar", "hua"),
        "kaise" to listOf("ho", "hain", "aap"),
        "kahan" to listOf("ho", "hai", "ja"),
        "main" to listOf("abhi", "thik", "aa"),
        "nahi" to listOf("hai", "hota", "karna"),
        "acha" to listOf("hai", "lag", "theek"),
        "accha" to listOf("hai", "lag", "theek"),
        "bahut" to listOf("acha", "badiya", "sahi"),
        "abhi" to listOf("aa", "ghar", "nahi"),
        "kal" to listOf("milte", "subah", "baje"),
        "aaj" to listOf("raat", "shaam", "kya"),
        "thik" to listOf("hai", "ho", "hoon"),
        "theek" to listOf("hai", "ho", "hoon"),
        "mera" to listOf("naam", "ghar", "phone"),
        "meri" to listOf("baat", "gadi", "side")
    )

    private val qwertyCoords: Map<Char, Pair<Float, Float>> = buildMap {
        "qwertyuiop".forEachIndexed { i, c -> put(c, i.toFloat() to 0f) }
        "asdfghjkl".forEachIndexed { i, c -> put(c, (i + 0.5f) to 1f) }
        "zxcvbnm".forEachIndexed { i, c -> put(c, (i + 1.5f) to 2f) }
    }

    fun getAllWords(personal: Map<String, Int> = emptyMap()): List<Pair<String, Int>> {
        if (personal.isEmpty()) return coreWords
        val merged = wordRank.toMutableMap()
        personal.forEach { (w, count) ->
            merged[w] = (merged[w] ?: 80) + (count * 110)
        }
        return merged.entries.map { it.key to it.value }.sortedByDescending { it.second }
    }

    fun suggest(
        currentWord: String,
        previousWord: String,
        twoWordsBack: String = "",
        personal: Map<String, Int> = emptyMap()
    ): List<String> {
        val raw = currentWord.trim()
        val prev = previousWord.trim().lowercase().trimEnd('.', ',', '!', '?', ';', ':')
        val prev2 = twoWordsBack.trim().lowercase().trimEnd('.', ',', '!', '?', ';', ':')

        if (raw.isEmpty()) {
            val trigramKey = if (prev2.isNotEmpty() && prev.isNotEmpty()) "$prev2 $prev" else ""
            val list = trigrams[trigramKey] ?: bigrams[prev] ?: listOf("I", "The", "How")
            return when (list.size) {
                3 -> listOf(list[1], list[0], list[2])
                else -> list.take(3)
            }
        }

        val lower = raw.lowercase()
        val isAllCaps = raw.length > 1 && raw.all { it.isUpperCase() }
        val isTitleCase = raw.first().isUpperCase() && !isAllCaps

        val vocabulary = getAllWords(personal)
        val exactValid = wordRank.containsKey(lower) || personal.containsKey(lower)
        val quickFix = quickFixes[lower]

        // 1. Direct Gboard-style contraction / typo fix
        if (quickFix != null && !quickFix.equals(raw, ignoreCase = false)) {
            val alt = vocabulary.firstOrNull {
                it.first.startsWith(lower) && !it.first.equals(quickFix, ignoreCase = true)
            }?.first
            val fixed = if (quickFix.contains(' ')) quickFix else applyCase(quickFix, isTitleCase, isAllCaps)
            return listOfNotNull(
                raw,
                fixed,
                alt?.let { applyCase(it, isTitleCase, isAllCaps) }
            ).distinct().take(3)
        }

        // 2. Smart prefix completions (boost natural high-frequency words!)
        val prefixMatches = vocabulary
            .asSequence()
            .filter { it.first.startsWith(lower) }
            .sortedByDescending { (word, score) ->
                val exactBoost = if (word == lower && exactValid) 120 else 0
                val distPenalty = (word.length - lower.length) * 9
                score + exactBoost - distPenalty
            }
            .map { it.first }
            .take(5)
            .toMutableList()

        // 3. Spatial QWERTY typo correction when needed
        if (lower.length >= 2 && (!exactValid || prefixMatches.size < 3)) {
            val fuzzy = vocabulary
                .asSequence()
                .filter { (w, _) -> abs(w.length - lower.length) <= 1 && w !in prefixMatches }
                .mapNotNull { (w, score) ->
                    val d = spatialEditDistance(lower, w)
                    if (d <= 1.45f) w to (score - (d * 520).toInt()) else null
                }
                .sortedByDescending { it.second }
                .map { it.first }
                .take(3)
                .toList()
            prefixMatches.addAll(fuzzy)
        }

        val ranked = prefixMatches.distinct().take(3).map { applyCase(it, isTitleCase, isAllCaps) }
        if (ranked.isEmpty()) return listOf(raw)
        if (ranked.size == 1) {
            return if (ranked[0].equals(raw, ignoreCase = true)) listOf(raw) else listOf(raw, ranked[0])
        }

        val primary = ranked[0]
        return if (!exactValid && !primary.startsWith(raw, ignoreCase = true)) {
            // Clear typo: [verbatim, AUTO_CORRECTION, alternative]
            listOfNotNull(raw, primary, ranked.getOrNull(1)).distinct().take(3)
        } else if (exactValid && !primary.equals(raw, ignoreCase = true)) {
            // Valid prefix with stronger completion: [raw, COMPLETION, next]
            listOfNotNull(raw, primary, ranked.getOrNull(1)).distinct().take(3)
        } else {
            // Exact word on center: [2nd, exact, 3rd]
            listOfNotNull(ranked.getOrNull(1), primary, ranked.getOrNull(2)).distinct().take(3)
        }
    }

    fun autoCorrectionFor(word: String, personal: Map<String, Int> = emptyMap()): String? {
        val raw = word.trim()
        if (raw.isEmpty() || raw.any { !it.isLetter() && it != '\'' }) return null
        val lower = raw.lowercase()
        val isAllCaps = raw.length > 1 && raw.all { it.isUpperCase() }
        val isTitleCase = raw.first().isUpperCase() && !isAllCaps

        quickFixes[lower]?.let { fixed ->
            if (!fixed.contains(' ') && fixed != raw) return applyCase(fixed, isTitleCase, isAllCaps)
        }
        if (raw.length < 3 || wordRank.containsKey(lower) || personal.containsKey(lower)) return null

        val best = coreWords
            .asSequence()
            .filter { (w, freq) -> freq >= 350 && abs(w.length - lower.length) <= 1 }
            .mapNotNull { (w, freq) ->
                val d = spatialEditDistance(lower, w)
                if (d <= 0.98f) w to (freq - (d * 580).toInt()) else null
            }
            .maxByOrNull { it.second }
            ?.first ?: return null

        return applyCase(best, isTitleCase, isAllCaps)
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
                val subCost = when {
                    c1 == c2 -> 0f
                    else -> keyDistance(c1, c2).let { d ->
                        when {
                            d <= 1.25f -> 0.50f
                            d <= 1.8f -> 0.85f
                            else -> 1.15f
                        }
                    }
                }
                var best = min(dp[i - 1][j] + 1f, min(dp[i][j - 1] + 1f, dp[i - 1][j - 1] + subCost))
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, dp[i - 2][j - 2] + 0.42f)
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

    private fun buildCoreLexicon(): List<Pair<String, Int>> {
        val ranked = listOf(
            // Tier 1: Ultra-high frequency core (1000..850)
            "the","to","and","of","a","in","is","i","you","that","it","for","on","are","with","as","be","at",
            "this","have","from","or","not","but","my","your","all","will","can","so","what","if","me","we",
            "just","about","up","out","get","good","like","time","know","how","now","more","when","see","go",
            "would","there","was","were","had","has","been","did","do","does","am","an","by","he","she","they",
            "them","their","his","her","our","us","who","which","one","two","no","yes","very","much","well",
            // Tier 2: Everyday messaging & high-probability completions (849..620)
            "hello","hey","hi","thanks","thank","please","sorry","okay","yeah","sure","great","nice","cool",
            "good","morning","afternoon","evening","night","today","tomorrow","yesterday","tonight","soon","later",
            "going","want","need","think","love","happy","really","always","never","still","should","could",
            "make","take","come","give","tell","talk","call","send","sent","share","check","reply","text",
            "message","email","phone","number","address","home","house","work","office","room","time","day",
            "week","weekend","month","year","hour","hours","minute","minutes","second","moment","ready","done",
            "wait","keep","hold","find","open","close","start","stop","help","right","left","back","here","where",
            "why","also","only","just","even","after","before","over","under","again","because","maybe","probably",
            "definitely","actually","already","almost","always","better","best","worst","fine","awesome","amazing",
            "wonderful","beautiful","perfect","pretty","funny","sweet","kind","warm","smart","fast","slow","easy",
            "hard","free","busy","long","short","big","small","new","old","first","last","next","same","different",
            "other","another","every","each","both","few","many","some","any","most","more","less","enough",
            "something","everything","nothing","everyone","someone","anyone","nobody","people","person","friend",
            "friends","family","mother","father","brother","sister","baby","love","dear","miss","care","safe",
            "stay","reach","reached","coming","leaving","meeting","waiting","looking","trying","making","taking",
            "getting","giving","telling","talking","asking","helping","checking","sending","sharing","watching",
            "reading","writing","calling","running","walking","eating","drinking","sleeping","playing","working",
            // Tier 3: Contractions & frequent verbs (619..480)
            "i'm","i've","i'll","i'd","don't","can't","won't","didn't","doesn't","isn't","aren't","wasn't",
            "weren't","wouldn't","shouldn't","couldn't","haven't","hasn't","hadn't","it's","that's","what's",
            "who's","where's","when's","here's","there's","let's","you're","you've","you'll","we're","we've",
            "we'll","they're","they've","they'll","he's","she's","let","look","looks","feel","feels","felt",
            "mean","means","meant","seem","seems","thought","knew","known","told","said","says","made","got",
            "went","gone","came","done","seen","heard","found","left","kept","held","put","set","run","read",
            "write","written","speak","spoke","listen","heard","watch","watched","buy","bought","pay","paid",
            "show","shown","bring","brought","build","built","change","changed","move","moved","live","lived",
            "believe","understand","remember","forget","forgot","hope","wish","enjoy","enjoyed","welcome",
            // Tier 4: Daily life, tech, travel, India & Hinglish (479..260)
            "coffee","tea","water","food","dinner","lunch","breakfast","order","ordered","delivery","restaurant",
            "hotel","flight","airport","train","bus","cab","taxi","car","bike","drive","ride","travel","trip",
            "vacation","party","birthday","congrats","cheers","regards","wishes","plan","plans","schedule","calendar",
            "company","business","team","client","partner","boss","manager","project","update","status","report",
            "review","details","document","file","link","website","app","android","iphone","google","keyboard",
            "patrick","theme","themes","adaptive","sound","sounds","haptic","haptics","glide","swipe","type",
            "typing","word","words","screen","display","battery","charge","charger","wifi","internet","online",
            "offline","photo","photos","video","videos","camera","music","song","songs","movie","movies","game",
            "games","money","price","cost","bank","card","account","password","login","settings","problem","issue",
            "error","bug","fix","fixed","works","working","clean","minimal","modern","smooth","crisp","sharp",
            "soft","dark","light","black","white","blue","green","red","pink","gold","silver","purple","orange",
            "yellow","gray","grey","india","mumbai","delhi","bengaluru","bangalore","hyderabad","pune","chennai",
            "kolkata","jaipur","ahmedabad","surat","lucknow","dubai","london","paris","tokyo","rupees","money",
            // Conversational Hinglish
            "kya","kaise","kahan","kyun","kab","kaun","hai","hain","nahi","haan","acha","accha","theek","thik",
            "sahi","galat","bahut","badiya","mast","abhi","baad","pehle","kal","aaj","subah","shaam","raat",
            "ghar","kaam","paisa","bhai","bro","yaar","dost","kar","karo","karna","raha","rahi","rahe","ho",
            "hoon","hoga","hogi","hua","hui","mil","milte","chalo","chal","batao","bhej","bhejo","dekho","suno",
            "aao","jao","main","mera","meri","mere","tum","tera","teri","aap","aapka","hum","hamara","yeh","woh",
            "bhi","sirf","sab","kuch","koi","zyada","kam","matlab","bilkul","zaroor","shukriya","namaste","yaad",
            "baat","side","baje","gadi","khana","paani","chahiye","lagta","samajh","pata","bol","bolo","sun"
        )
        return ranked.distinct().mapIndexed { i, w ->
            val score = (1000 - (i * 2).coerceAtMost(760)).coerceAtLeast(220)
            w to score
        }
    }
}
