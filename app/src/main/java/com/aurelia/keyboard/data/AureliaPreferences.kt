package com.aurelia.keyboard.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HapticLevel(val id: String, val label: String) {
    OFF("off", "Off"),
    DELICATE("delicate", "Light"),
    CRISP("crisp", "iPhone"),
    TACTILE("tactile", "Strong");

    companion object {
        fun fromId(id: String?): HapticLevel = entries.firstOrNull { it.id == id } ?: CRISP
    }
}

data class AureliaSettings(
    val themeId: String = "system_adaptive",
    val keyHeightScale: Float = 0.96f,
    val cornerRadiusDp: Float = 9.5f,
    val bottomOffsetDp: Float = 0f,
    val hapticLevel: HapticLevel = HapticLevel.CRISP,
    val keySoundEnabled: Boolean = true, // Single authentic iPhone Tock sound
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
    val enableGlideTyping: Boolean = true,
    val enableSpaceTrackpad: Boolean = true,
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
    }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AureliaSettings> = _settings.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _settings.value = loadSettings()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun current(): AureliaSettings = _settings.value

    fun update(transform: (AureliaSettings) -> AureliaSettings) {
        val next = transform(loadSettings())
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
            .putBoolean(KEY_GLIDE, next.enableGlideTyping)
            .putBoolean(KEY_TRACKPAD, next.enableSpaceTrackpad)
            .putBoolean(KEY_AUTO_CAP, next.autoCapitalize)
            .putBoolean(KEY_DOUBLE_SPACE, next.doubleSpacePeriod)
            .putBoolean(KEY_AUTOCORRECT, next.autoCorrectOnSpace)
            .putBoolean(KEY_PREDICTIONS, next.smartPredictions)
            .apply()
        _settings.value = next
    }

    fun getPersonalWords(): Map<String, Int> {
        val raw = prefs.getStringSet(KEY_PERSONAL_WORDS, emptySet()) ?: emptySet()
        val result = mutableMapOf<String, Int>()
        for (entry in raw) {
            val parts = entry.split(':')
            if (parts.size == 2) {
                result[parts[0]] = parts[1].toIntOrNull() ?: 1
            }
        }
        return result
    }

    fun recordPersonalWord(word: String) {
        val clean = word.lowercase().trim()
        if (clean.length < 2 || !clean.all { it.isLetter() || it == '\'' }) return
        val current = getPersonalWords().toMutableMap()
        current[clean] = (current[clean] ?: 0) + 1
        val trimmed = current.entries
            .sortedByDescending { it.value }
            .take(500)
            .map { "${it.key}:${it.value}" }
            .toSet()
        prefs.edit().putStringSet(KEY_PERSONAL_WORDS, trimmed).apply()
    }

    fun getUserBigramPredictions(previousWord: String): List<String> {
        val prev = previousWord.lowercase().trim()
        if (prev.length < 2) return emptyList()
        val raw = prefs.getStringSet(KEY_USER_BIGRAMS, emptySet()) ?: emptySet()
        val prefix = "$prev>"
        val hits = ArrayList<Pair<String, Int>>(6)
        for (entry in raw) {
            if (!entry.startsWith(prefix)) continue
            val rest = entry.substring(prefix.length)
            val colon = rest.indexOf(':')
            if (colon <= 0) continue
            val word = rest.substring(0, colon)
            val count = rest.substring(colon + 1).toIntOrNull() ?: 1
            hits.add(word to count)
        }
        return hits.sortedByDescending { it.second }.map { it.first }.take(4)
    }

    fun recordUserBigram(previousWord: String, nextWord: String) {
        val p = previousWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        val n = nextWord.lowercase().trim().trimEnd('.', ',', '!', '?', ';', ':')
        if (p.length < 2 || n.length < 2) return
        if (!p.all { it.isLetter() || it == '\'' } || !n.all { it.isLetter() || it == '\'' }) return

        val raw = prefs.getStringSet(KEY_USER_BIGRAMS, emptySet()) ?: emptySet()
        val map = HashMap<String, Int>(raw.size + 4)
        for (entry in raw) {
            val colon = entry.lastIndexOf(':')
            if (colon > 0) {
                map[entry.substring(0, colon)] = entry.substring(colon + 1).toIntOrNull() ?: 1
            }
        }
        val key = "$p>$n"
        map[key] = (map[key] ?: 0) + 1
        val trimmed = map.entries
            .sortedByDescending { it.value }
            .take(400)
            .map { "${it.key}:${it.value}" }
            .toSet()
        prefs.edit().putStringSet(KEY_USER_BIGRAMS, trimmed).apply()
    }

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
            enableGlideTyping = prefs.getBoolean(KEY_GLIDE, true),
            enableSpaceTrackpad = prefs.getBoolean(KEY_TRACKPAD, true),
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
        private const val KEY_POPUP = "show_key_popup"
        private const val KEY_GLIDE = "enable_glide"
        private const val KEY_TRACKPAD = "enable_trackpad"
        private const val KEY_AUTO_CAP = "auto_cap"
        private const val KEY_DOUBLE_SPACE = "double_space_period"
        private const val KEY_AUTOCORRECT = "auto_correct_space"
        private const val KEY_PREDICTIONS = "smart_predictions"
        private const val KEY_PERSONAL_WORDS = "personal_words"
        private const val KEY_USER_BIGRAMS = "user_bigrams"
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
