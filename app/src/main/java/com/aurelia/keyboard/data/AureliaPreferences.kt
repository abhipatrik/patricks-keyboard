package com.aurelia.keyboard.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class HapticLevel(val id: String, val label: String) {
    OFF("off", "Off"),
    DELICATE("delicate", "Light"),
    CRISP("crisp", "Crisp"),
    TACTILE("tactile", "Strong");

    companion object {
        fun fromId(id: String?): HapticLevel = entries.firstOrNull { it.id == id } ?: CRISP
    }
}

data class ClipboardItem(
    val text: String,
    val timestampMs: Long,
    val pinned: Boolean = false
)

enum class ClipboardRetention(val minutes: Int, val shortLabel: String, val label: String) {
    MIN_15(15, "15m", "15 minutes"),
    HOUR_1(60, "1h", "1 hour"),
    HOUR_6(360, "6h", "6 hours"),
    HOUR_24(1440, "24h", "24 hours"),
    DAYS_7(10080, "7d", "7 days"),
    NEVER(0, "Never", "Never auto-delete");

    companion object {
        fun fromMinutes(minutes: Int): ClipboardRetention =
            entries.firstOrNull { it.minutes == minutes } ?: HOUR_1
    }
}

data class AureliaSettings(
    val themeId: String = "system_adaptive",
    val keyHeightScale: Float = 0.96f,
    val cornerRadiusDp: Float = 9.5f,
    val bottomOffsetDp: Float = 0f,
    val hapticLevel: HapticLevel = HapticLevel.CRISP,
    val keySoundEnabled: Boolean = true, // Crisp tactile key sound
    val keySoundVolume: Float = 0.85f,
    val showNumberRow: Boolean = false,
    val showSuggestionStrip: Boolean = true,
    val suggestionStripHeightDp: Float = 34f,
    // Independent bottom-row symbol key controls (matches reference: 123 · emoji · space · return)
    val showCommaKey: Boolean = false,
    val showEmojiKey: Boolean = true,
    val showPeriodKey: Boolean = false,
    val revealHiddenOnShift: Boolean = false,
    val showKeyPopup: Boolean = true,
    val popupMorphAnimation: Boolean = false,
    val fastTypingAccuracy: Boolean = true,
    val enterInsertsNewLine: Boolean = true,
    val enableGlideTyping: Boolean = true,
    val enableSpaceTrackpad: Boolean = true,
    val spaceTrackpadAllDirections: Boolean = true,
    val smoothCursorMovement: Boolean = true,
    val clipboardEnabled: Boolean = true,
    val clipboardRetentionMinutes: Int = 60,
    val autoCapitalize: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val autoCorrectOnSpace: Boolean = true,
    val smartPredictions: Boolean = true
)

class AureliaPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        if (!prefs.getBoolean(KEY_LAYOUT_109_APPLIED, false)) {
            prefs.edit()
                .putBoolean(KEY_SHOW_COMMA, false)
                .putBoolean(KEY_SHOW_EMOJI, true)
                .putBoolean(KEY_SHOW_PERIOD, false)
                .putBoolean(KEY_REVEAL_ON_SHIFT, false)
                .putBoolean(KEY_LAYOUT_109_APPLIED, true)
                .apply()
        }
        if (!prefs.getBoolean(KEY_DEFAULTS_112_APPLIED, false)) {
            prefs.edit()
                .putBoolean(KEY_POPUP_MORPH, false)
                .putBoolean(KEY_FAST_TYPING, true)
                .putBoolean(KEY_ENTER_NEWLINE, true)
                .putBoolean(KEY_TRACKPAD, true)
                .putBoolean(KEY_TRACKPAD_2D, true)
                .putBoolean(KEY_SMOOTH_CURSOR, true)
                .putBoolean(KEY_PREDICTIONS, true)
                .putBoolean(KEY_DEFAULTS_112_APPLIED, true)
                .apply()
        }
    }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AureliaSettings> = _settings.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != KEY_CLIPBOARD_ITEMS && key != KEY_LAST_UPDATE_CHECK_MS) {
            _settings.value = loadSettings()
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun current(): AureliaSettings = _settings.value

    fun update(transform: (AureliaSettings) -> AureliaSettings) {
        val prev = loadSettings()
        val next = transform(prev)
        prefs.edit()
            .putString(KEY_THEME_ID, next.themeId)
            .putFloat(KEY_HEIGHT_SCALE, next.keyHeightScale.coerceIn(0.65f, 1.15f))
            .putFloat(KEY_CORNER_RADIUS, next.cornerRadiusDp.coerceIn(0.0f, 22.0f))
            .putFloat(KEY_BOTTOM_OFFSET, next.bottomOffsetDp.coerceIn(0f, 36f))
            .putString(KEY_HAPTIC, next.hapticLevel.id)
            .putBoolean(KEY_SOUND_ENABLED, next.keySoundEnabled)
            .putFloat(KEY_SOUND_VOLUME, next.keySoundVolume.coerceIn(0.05f, 1.0f))
            .putBoolean(KEY_NUMBER_ROW, next.showNumberRow)
            .putBoolean(KEY_SHOW_STRIP, next.showSuggestionStrip)
            .putFloat(KEY_STRIP_HEIGHT, next.suggestionStripHeightDp.coerceIn(22f, 56f))
            .putBoolean(KEY_SHOW_COMMA, next.showCommaKey)
            .putBoolean(KEY_SHOW_EMOJI, next.showEmojiKey)
            .putBoolean(KEY_SHOW_PERIOD, next.showPeriodKey)
            .putBoolean(KEY_REVEAL_ON_SHIFT, next.revealHiddenOnShift)
            .putBoolean(KEY_POPUP, next.showKeyPopup)
            .putBoolean(KEY_POPUP_MORPH, next.popupMorphAnimation)
            .putBoolean(KEY_FAST_TYPING, next.fastTypingAccuracy)
            .putBoolean(KEY_ENTER_NEWLINE, next.enterInsertsNewLine)
            .putBoolean(KEY_GLIDE, next.enableGlideTyping)
            .putBoolean(KEY_TRACKPAD, next.enableSpaceTrackpad)
            .putBoolean(KEY_TRACKPAD_2D, next.spaceTrackpadAllDirections)
            .putBoolean(KEY_SMOOTH_CURSOR, next.smoothCursorMovement)
            .putBoolean(KEY_CLIPBOARD_ENABLED, next.clipboardEnabled)
            .putInt(KEY_CLIPBOARD_RETENTION, next.clipboardRetentionMinutes.coerceAtLeast(0))
            .putBoolean(KEY_AUTO_CAP, next.autoCapitalize)
            .putBoolean(KEY_DOUBLE_SPACE, next.doubleSpacePeriod)
            .putBoolean(KEY_AUTOCORRECT, next.autoCorrectOnSpace)
            .putBoolean(KEY_PREDICTIONS, next.smartPredictions)
            .apply()
        _settings.value = next
        if (next.clipboardRetentionMinutes != prev.clipboardRetentionMinutes) {
            pruneClipboard(next.clipboardRetentionMinutes)
        }
    }

    // === Adaptive Personal Word / Bigram / Trigram Learning (RAM-cached for ultra-low CPU & battery) ===

    @Volatile
    private var personalWordsCache: MutableMap<String, Int>? = null
    @Volatile
    private var userBigramsCache: MutableMap<String, Int>? = null
    @Volatile
    private var userTrigramsCache: MutableMap<String, Int>? = null
    @Volatile
    private var clipboardCache: List<ClipboardItem>? = null

    private fun ensurePersonalWords(): MutableMap<String, Int> {
        personalWordsCache?.let { return it }
        synchronized(this) {
            personalWordsCache?.let { return it }
            val raw = prefs.getStringSet(KEY_PERSONAL_WORDS, emptySet()) ?: emptySet()
            val result = HashMap<String, Int>(raw.size + 8)
            for (entry in raw) {
                val parts = entry.split(':')
                if (parts.size == 2) {
                    result[parts[0]] = parts[1].toIntOrNull() ?: 1
                }
            }
            personalWordsCache = result
            return result
        }
    }

    private fun ensureUserBigrams(): MutableMap<String, Int> {
        userBigramsCache?.let { return it }
        synchronized(this) {
            userBigramsCache?.let { return it }
            val raw = prefs.getStringSet(KEY_USER_BIGRAMS, emptySet()) ?: emptySet()
            val map = HashMap<String, Int>(raw.size + 8)
            for (entry in raw) {
                val colon = entry.lastIndexOf(':')
                if (colon > 0) {
                    map[entry.substring(0, colon)] = entry.substring(colon + 1).toIntOrNull() ?: 1
                }
            }
            userBigramsCache = map
            return map
        }
    }

    private fun ensureUserTrigrams(): MutableMap<String, Int> {
        userTrigramsCache?.let { return it }
        synchronized(this) {
            userTrigramsCache?.let { return it }
            val raw = prefs.getStringSet(KEY_USER_TRIGRAMS, emptySet()) ?: emptySet()
            val map = HashMap<String, Int>(raw.size + 8)
            for (entry in raw) {
                val colon = entry.lastIndexOf(':')
                if (colon > 0) {
                    map[entry.substring(0, colon)] = entry.substring(colon + 1).toIntOrNull() ?: 1
                }
            }
            userTrigramsCache = map
            return map
        }
    }

    fun getPersonalWords(): Map<String, Int> = ensurePersonalWords()

    fun recordPersonalWord(word: String) {
        val clean = word.lowercase().trim()
        if (clean.length < 2 || !clean.all { it.isLetter() || it == '\'' }) return
        synchronized(this) {
            val current = ensurePersonalWords()
            current[clean] = (current[clean] ?: 0) + 1
            val trimmed = current.entries
                .sortedByDescending { it.value }
                .take(600)
            if (current.size > 600) {
                current.clear()
                trimmed.forEach { current[it.key] = it.value }
            }
            prefs.edit().putStringSet(KEY_PERSONAL_WORDS, trimmed.map { "${it.key}:${it.value}" }.toSet()).apply()
        }
    }

    fun getUserBigramPredictions(previousWord: String): List<String> {
        val prev = previousWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        if (prev.length < 2) return emptyList()
        val map = ensureUserBigrams()
        if (map.isEmpty()) return emptyList()
        val prefix = "$prev>"
        val hits = ArrayList<Pair<String, Int>>(6)
        for ((k, count) in map) {
            if (!k.startsWith(prefix)) continue
            hits.add(k.substring(prefix.length) to count)
        }
        if (hits.isEmpty()) return emptyList()
        return hits.sortedByDescending { it.second }.map { it.first }.take(4)
    }

    fun recordUserBigram(previousWord: String, nextWord: String) {
        val p = previousWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        val n = nextWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        if (p.length < 2 || n.length < 2) return
        if (!p.all { it.isLetter() || it == '\'' } || !n.all { it.isLetter() || it == '\'' }) return

        synchronized(this) {
            val map = ensureUserBigrams()
            val key = "$p>$n"
            map[key] = (map[key] ?: 0) + 1
            val trimmed = map.entries
                .sortedByDescending { it.value }
                .take(500)
            if (map.size > 500) {
                map.clear()
                trimmed.forEach { map[it.key] = it.value }
            }
            prefs.edit().putStringSet(KEY_USER_BIGRAMS, trimmed.map { "${it.key}:${it.value}" }.toSet()).apply()
        }
    }

    fun getUserTrigramPredictions(twoWordsBack: String, previousWord: String): List<String> {
        val p2 = twoWordsBack.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        val p1 = previousWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        if (p2.length < 2 || p1.length < 2) return emptyList()
        val map = ensureUserTrigrams()
        if (map.isEmpty()) return emptyList()
        val prefix = "$p2 $p1>"
        val hits = ArrayList<Pair<String, Int>>(6)
        for ((k, count) in map) {
            if (!k.startsWith(prefix)) continue
            hits.add(k.substring(prefix.length) to count)
        }
        if (hits.isEmpty()) return emptyList()
        return hits.sortedByDescending { it.second }.map { it.first }.take(4)
    }

    fun recordUserTrigram(twoWordsBack: String, previousWord: String, nextWord: String) {
        val p2 = twoWordsBack.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        val p1 = previousWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        val n = nextWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        if (p2.length < 2 || p1.length < 2 || n.length < 2) return
        if (!p2.all { it.isLetter() || it == '\'' } ||
            !p1.all { it.isLetter() || it == '\'' } ||
            !n.all { it.isLetter() || it == '\'' }
        ) return

        synchronized(this) {
            val map = ensureUserTrigrams()
            val key = "$p2 $p1>$n"
            map[key] = (map[key] ?: 0) + 1
            val trimmed = map.entries
                .sortedByDescending { it.value }
                .take(500)
            if (map.size > 500) {
                map.clear()
                trimmed.forEach { map[it.key] = it.value }
            }
            prefs.edit().putStringSet(KEY_USER_TRIGRAMS, trimmed.map { "${it.key}:${it.value}" }.toSet()).apply()
        }
    }

    // === Inbuilt Clipboard History with Auto-Delete Retention (RAM-cached) ===

    private fun loadClipboardItemsRaw(): List<ClipboardItem> {
        clipboardCache?.let { return it }
        synchronized(this) {
            clipboardCache?.let { return it }
            val raw = prefs.getString(KEY_CLIPBOARD_ITEMS, null)
            if (raw == null) {
                clipboardCache = emptyList()
                return emptyList()
            }
            val parsed = ArrayList<ClipboardItem>()
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val text = obj.optString("text", "")
                    if (text.isBlank()) continue
                    parsed.add(
                        ClipboardItem(
                            text = text,
                            timestampMs = obj.optLong("ts", 0L),
                            pinned = obj.optBoolean("pinned", false)
                        )
                    )
                }
            } catch (_: Throwable) {
                clipboardCache = emptyList()
                return emptyList()
            }
            clipboardCache = parsed
            return parsed
        }
    }

    fun getClipboardItems(): List<ClipboardItem> {
        val parsed = loadClipboardItemsRaw()
        if (parsed.isEmpty()) return emptyList()
        val retention = current().clipboardRetentionMinutes
        val kept = filterValidClips(parsed, retention)
        if (kept.size != parsed.size) {
            persistClipboardItems(kept)
        }
        return kept.sortedWith(compareByDescending<ClipboardItem> { it.pinned }.thenByDescending { it.timestampMs })
    }

    fun saveClipboardClip(text: String) {
        if (!current().clipboardEnabled) return
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > 4000) return
        val existing = getClipboardItems().toMutableList()
        val wasPinned = existing.firstOrNull { it.text == clean }?.pinned ?: false
        existing.removeAll { it.text == clean }
        existing.add(0, ClipboardItem(text = clean, timestampMs = System.currentTimeMillis(), pinned = wasPinned))
        val trimmed = filterValidClips(existing, current().clipboardRetentionMinutes)
            .sortedWith(compareByDescending<ClipboardItem> { it.pinned }.thenByDescending { it.timestampMs })
            .take(50)
        persistClipboardItems(trimmed)
    }

    fun togglePinClip(text: String) {
        val updated = getClipboardItems().map {
            if (it.text == text) it.copy(pinned = !it.pinned) else it
        }.sortedWith(compareByDescending<ClipboardItem> { it.pinned }.thenByDescending { it.timestampMs })
        persistClipboardItems(updated)
    }

    fun deleteClipboardClip(text: String) {
        val updated = getClipboardItems().filterNot { it.text == text }
        persistClipboardItems(updated)
    }

    fun clearClipboard(keepPinned: Boolean = true) {
        val updated = if (keepPinned) getClipboardItems().filter { it.pinned } else emptyList()
        persistClipboardItems(updated)
    }

    fun pruneClipboard(retentionMinutes: Int = current().clipboardRetentionMinutes) {
        val parsed = loadClipboardItemsRaw()
        if (parsed.isEmpty()) return
        val kept = filterValidClips(parsed, retentionMinutes)
        if (kept.size != parsed.size) {
            persistClipboardItems(kept)
        }
    }

    private fun filterValidClips(items: List<ClipboardItem>, retentionMinutes: Int): List<ClipboardItem> {
        if (retentionMinutes <= 0) return items
        val cutoff = System.currentTimeMillis() - retentionMinutes * 60_000L
        return items.filter { it.pinned || it.timestampMs >= cutoff }
    }

    private fun persistClipboardItems(items: List<ClipboardItem>) {
        clipboardCache = items
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("text", item.text)
                    .put("ts", item.timestampMs)
                    .put("pinned", item.pinned)
            )
        }
        prefs.edit().putString(KEY_CLIPBOARD_ITEMS, arr.toString()).apply()
    }

    // === Update Metadata ===

    fun getLastSeenVersionCode(): Int = prefs.getInt(KEY_LAST_SEEN_VERSION, 0)

    fun setLastSeenVersionCode(code: Int) {
        prefs.edit().putInt(KEY_LAST_SEEN_VERSION, code).apply()
    }

    fun getLastUpdateCheckMs(): Long = prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)

    fun setLastUpdateCheckMs(timeMs: Long) {
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, timeMs).apply()
    }

    private fun loadSettings(): AureliaSettings {
        return AureliaSettings(
            themeId = prefs.getString(KEY_THEME_ID, "system_adaptive") ?: "system_adaptive",
            keyHeightScale = prefs.getFloat(KEY_HEIGHT_SCALE, 0.96f).coerceIn(0.65f, 1.15f),
            cornerRadiusDp = prefs.getFloat(KEY_CORNER_RADIUS, 9.5f).coerceIn(0.0f, 22.0f),
            bottomOffsetDp = prefs.getFloat(KEY_BOTTOM_OFFSET, 0f).coerceIn(0f, 36f),
            hapticLevel = HapticLevel.fromId(prefs.getString(KEY_HAPTIC, HapticLevel.CRISP.id)),
            keySoundEnabled = prefs.getBoolean(KEY_SOUND_ENABLED, true),
            keySoundVolume = prefs.getFloat(KEY_SOUND_VOLUME, 0.85f).coerceIn(0.05f, 1.0f),
            showNumberRow = prefs.getBoolean(KEY_NUMBER_ROW, false),
            showSuggestionStrip = prefs.getBoolean(KEY_SHOW_STRIP, true),
            suggestionStripHeightDp = prefs.getFloat(KEY_STRIP_HEIGHT, 34f).coerceIn(22f, 56f),
            showCommaKey = prefs.getBoolean(KEY_SHOW_COMMA, false),
            showEmojiKey = prefs.getBoolean(KEY_SHOW_EMOJI, true),
            showPeriodKey = prefs.getBoolean(KEY_SHOW_PERIOD, false),
            revealHiddenOnShift = prefs.getBoolean(KEY_REVEAL_ON_SHIFT, false),
            showKeyPopup = prefs.getBoolean(KEY_POPUP, true),
            popupMorphAnimation = prefs.getBoolean(KEY_POPUP_MORPH, false),
            fastTypingAccuracy = prefs.getBoolean(KEY_FAST_TYPING, true),
            enterInsertsNewLine = prefs.getBoolean(KEY_ENTER_NEWLINE, true),
            enableGlideTyping = prefs.getBoolean(KEY_GLIDE, true),
            enableSpaceTrackpad = prefs.getBoolean(KEY_TRACKPAD, true),
            spaceTrackpadAllDirections = prefs.getBoolean(KEY_TRACKPAD_2D, true),
            smoothCursorMovement = prefs.getBoolean(KEY_SMOOTH_CURSOR, true),
            clipboardEnabled = prefs.getBoolean(KEY_CLIPBOARD_ENABLED, true),
            clipboardRetentionMinutes = prefs.getInt(KEY_CLIPBOARD_RETENTION, 60).coerceAtLeast(0),
            autoCapitalize = prefs.getBoolean(KEY_AUTO_CAP, true),
            doubleSpacePeriod = prefs.getBoolean(KEY_DOUBLE_SPACE, true),
            autoCorrectOnSpace = prefs.getBoolean(KEY_AUTOCORRECT, true),
            smartPredictions = prefs.getBoolean(KEY_PREDICTIONS, true)
        )
    }

    companion object {
        private const val PREFS_NAME = "patricks_keyboard_prefs"
        private const val KEY_THEME_ID = "theme_id"
        private const val KEY_HEIGHT_SCALE = "height_scale"
        private const val KEY_CORNER_RADIUS = "corner_radius"
        private const val KEY_BOTTOM_OFFSET = "bottom_offset_dp"
        private const val KEY_HAPTIC = "haptic_level"
        private const val KEY_SOUND_ENABLED = "iphone_sound_enabled"
        private const val KEY_SOUND_VOLUME = "key_sound_volume"
        private const val KEY_NUMBER_ROW = "show_number_row"
        private const val KEY_SHOW_STRIP = "show_suggestion_strip"
        private const val KEY_STRIP_HEIGHT = "suggestion_strip_height_dp"
        private const val KEY_SHOW_COMMA = "show_comma_key"
        private const val KEY_SHOW_EMOJI = "show_emoji_key"
        private const val KEY_SHOW_PERIOD = "show_period_key"
        private const val KEY_REVEAL_ON_SHIFT = "reveal_hidden_on_shift"
        private const val KEY_LAYOUT_109_APPLIED = "layout_109_applied"
        private const val KEY_DEFAULTS_112_APPLIED = "defaults_112_applied"
        private const val KEY_POPUP = "show_key_popup"
        private const val KEY_POPUP_MORPH = "popup_morph_animation"
        private const val KEY_FAST_TYPING = "fast_typing_accuracy"
        private const val KEY_ENTER_NEWLINE = "enter_inserts_newline"
        private const val KEY_GLIDE = "enable_glide"
        private const val KEY_TRACKPAD = "enable_trackpad"
        private const val KEY_TRACKPAD_2D = "trackpad_all_directions"
        private const val KEY_SMOOTH_CURSOR = "smooth_cursor_movement"
        private const val KEY_CLIPBOARD_ENABLED = "clipboard_enabled"
        private const val KEY_CLIPBOARD_RETENTION = "clipboard_retention_minutes"
        private const val KEY_CLIPBOARD_ITEMS = "clipboard_items"
        private const val KEY_AUTO_CAP = "auto_cap"
        private const val KEY_DOUBLE_SPACE = "double_space_period"
        private const val KEY_AUTOCORRECT = "auto_correct_space"
        private const val KEY_PREDICTIONS = "smart_predictions"
        private const val KEY_PERSONAL_WORDS = "personal_words"
        private const val KEY_USER_BIGRAMS = "user_bigrams"
        private const val KEY_USER_TRIGRAMS = "user_trigrams"
        private const val KEY_LAST_SEEN_VERSION = "last_seen_version_code"
        private const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms"

        @Volatile
        private var instance: AureliaPreferences? = null

        fun getInstance(context: Context): AureliaPreferences {
            return instance ?: synchronized(this) {
                instance ?: AureliaPreferences(context.applicationContext).also { instance = it }
            }
        }
    }
}
