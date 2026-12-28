package com.aurelia.keyboard.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SoundProfile(val id: String, val label: String, val subtitle: String) {
    SILK("silk", "Silk Tap", "Airy precision micro-click"),
    CERAMIC("ceramic", "Ceramic", "Crisp sapphire glass tap"),
    THOCK("thock", "Soft Thock", "Deep weighted custom switch"),
    CHERRY_LINEAR("linear", "Linear Red", "Smooth lubricated mechanical"),
    CHERRY_TACTILE("tactile", "Tactile Brown", "Crisp executive bump"),
    TYPEWRITER("typewriter", "Typewriter", "Classic brass snap"),
    WATER_DROP("water", "Water Drop", "Organic serene droplet"),
    SOFT_WOOD("wood", "Soft Wood", "Warm walnut key tap"),
    CRYSTAL("crystal", "Crystal", "Delicate high glass ping"),
    VELVET_POP("pop", "Velvet Pop", "Muted rounded pop"),
    OFF("off", "Silent", "Zero key sound");

    companion object {
        fun fromId(id: String?): SoundProfile = entries.firstOrNull { it.id == id } ?: SILK
    }
}

enum class HapticLevel(val id: String, val label: String, val amplitude: Int) {
    OFF("off", "Off", 0),
    DELICATE("delicate", "Delicate", 55),
    CRISP("crisp", "Crisp", 115),
    TACTILE("tactile", "Weighted", 185);

    companion object {
        fun fromId(id: String?): HapticLevel = entries.firstOrNull { it.id == id } ?: CRISP
    }
}

data class AureliaSettings(
    val themeId: String = "system_adaptive",
    val keyHeightScale: Float = 0.96f,
    val cornerRadiusDp: Float = 9.5f,
    val bottomOffsetDp: Float = 0f, // extra lift above automatic system nav-bar height
    val hapticLevel: HapticLevel = HapticLevel.CRISP,
    val soundProfile: SoundProfile = SoundProfile.SILK,
    val showNumberRow: Boolean = false,
    val showSuggestionStrip: Boolean = true,
    val hideBottomSymbols: Boolean = false, // hides , . emoji; reveals them on Shift press!
    val showKeyPopup: Boolean = true,
    val enableGlideTyping: Boolean = true,
    val enableSpaceTrackpad: Boolean = true,
    val autoCapitalize: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val autoCorrectOnSpace: Boolean = true,
    val showKeyBorders: Boolean = false,
    val smartPredictions: Boolean = true,
    val showEmojiSuggestions: Boolean = false
)

class AureliaPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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
            .putFloat(KEY_HEIGHT_SCALE, next.keyHeightScale.coerceIn(0.80f, 1.12f))
            .putFloat(KEY_CORNER_RADIUS, next.cornerRadiusDp.coerceIn(6.0f, 13.5f))
            .putFloat(KEY_BOTTOM_OFFSET, next.bottomOffsetDp.coerceIn(0f, 36f))
            .putString(KEY_HAPTIC, next.hapticLevel.id)
            .putString(KEY_SOUND, next.soundProfile.id)
            .putBoolean(KEY_NUMBER_ROW, next.showNumberRow)
            .putBoolean(KEY_SHOW_STRIP, next.showSuggestionStrip)
            .putBoolean(KEY_HIDE_BOTTOM_SYMBOLS, next.hideBottomSymbols)
            .putBoolean(KEY_POPUP, next.showKeyPopup)
            .putBoolean(KEY_GLIDE, next.enableGlideTyping)
            .putBoolean(KEY_TRACKPAD, next.enableSpaceTrackpad)
            .putBoolean(KEY_AUTO_CAP, next.autoCapitalize)
            .putBoolean(KEY_DOUBLE_SPACE, next.doubleSpacePeriod)
            .putBoolean(KEY_AUTOCORRECT, next.autoCorrectOnSpace)
            .putBoolean(KEY_BORDERS, next.showKeyBorders)
            .putBoolean(KEY_PREDICTIONS, next.smartPredictions)
            .putBoolean(KEY_EMOJI_SUGGEST, next.showEmojiSuggestions)
            .apply()
        _settings.value = next
    }

    fun getPersonalWords(): Map<String, Int> {
        val raw = prefs.getStringSet(KEY_PERSONAL_WORDS, emptySet()) ?: emptySet()
        val result = mutableMapOf<String, Int>()
        for (entry in raw) {
            val parts = entry.split(':')
            if (parts.size == 2) {
                val freq = parts[1].toIntOrNull() ?: 1
                result[parts[0]] = freq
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
            .take(400)
            .map { "${it.key}:${it.value}" }
            .toSet()
        prefs.edit().putStringSet(KEY_PERSONAL_WORDS, trimmed).apply()
    }

    fun getPinnedClips(): List<String> {
        val raw = prefs.getString(KEY_PINNED_CLIPS, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(CLIP_DELIMITER).filter { it.isNotBlank() }
    }

    fun togglePinnedClip(text: String) {
        val current = getPinnedClips().toMutableList()
        if (current.contains(text)) current.remove(text) else current.add(0, text)
        prefs.edit()
            .putString(KEY_PINNED_CLIPS, current.take(12).joinToString(CLIP_DELIMITER))
            .apply()
    }

    private fun loadSettings(): AureliaSettings {
        return AureliaSettings(
            themeId = prefs.getString(KEY_THEME_ID, "system_adaptive") ?: "system_adaptive",
            keyHeightScale = prefs.getFloat(KEY_HEIGHT_SCALE, 0.96f).coerceIn(0.80f, 1.12f),
            cornerRadiusDp = prefs.getFloat(KEY_CORNER_RADIUS, 9.5f).coerceIn(6.0f, 13.5f),
            bottomOffsetDp = prefs.getFloat(KEY_BOTTOM_OFFSET, 0f).coerceIn(0f, 36f),
            hapticLevel = HapticLevel.fromId(prefs.getString(KEY_HAPTIC, HapticLevel.CRISP.id)),
            soundProfile = SoundProfile.fromId(prefs.getString(KEY_SOUND, SoundProfile.SILK.id)),
            showNumberRow = prefs.getBoolean(KEY_NUMBER_ROW, false),
            showSuggestionStrip = prefs.getBoolean(KEY_SHOW_STRIP, true),
            hideBottomSymbols = prefs.getBoolean(KEY_HIDE_BOTTOM_SYMBOLS, false),
            showKeyPopup = prefs.getBoolean(KEY_POPUP, true),
            enableGlideTyping = prefs.getBoolean(KEY_GLIDE, true),
            enableSpaceTrackpad = prefs.getBoolean(KEY_TRACKPAD, true),
            autoCapitalize = prefs.getBoolean(KEY_AUTO_CAP, true),
            doubleSpacePeriod = prefs.getBoolean(KEY_DOUBLE_SPACE, true),
            autoCorrectOnSpace = prefs.getBoolean(KEY_AUTOCORRECT, true),
            showKeyBorders = prefs.getBoolean(KEY_BORDERS, false),
            smartPredictions = prefs.getBoolean(KEY_PREDICTIONS, true),
            showEmojiSuggestions = prefs.getBoolean(KEY_EMOJI_SUGGEST, false)
        )
    }

    companion object {
        private const val PREFS_NAME = "patricks_keyboard_prefs"
        private const val KEY_THEME_ID = "theme_id"
        private const val KEY_HEIGHT_SCALE = "height_scale"
        private const val KEY_CORNER_RADIUS = "corner_radius"
        private const val KEY_BOTTOM_OFFSET = "bottom_offset_dp"
        private const val KEY_HAPTIC = "haptic_level"
        private const val KEY_SOUND = "sound_profile"
        private const val KEY_NUMBER_ROW = "show_number_row"
        private const val KEY_SHOW_STRIP = "show_suggestion_strip"
        private const val KEY_HIDE_BOTTOM_SYMBOLS = "hide_bottom_symbols"
        private const val KEY_POPUP = "show_key_popup"
        private const val KEY_GLIDE = "enable_glide"
        private const val KEY_TRACKPAD = "enable_trackpad"
        private const val KEY_AUTO_CAP = "auto_cap"
        private const val KEY_DOUBLE_SPACE = "double_space_period"
        private const val KEY_AUTOCORRECT = "auto_correct_space"
        private const val KEY_BORDERS = "show_key_borders"
        private const val KEY_PREDICTIONS = "smart_predictions"
        private const val KEY_EMOJI_SUGGEST = "show_emoji_suggest"
        private const val KEY_PERSONAL_WORDS = "personal_words"
        private const val KEY_PINNED_CLIPS = "pinned_clips"
        private const val CLIP_DELIMITER = "\u001E"

        @Volatile
        private var instance: AureliaPreferences? = null

        fun getInstance(context: Context): AureliaPreferences {
            return instance ?: synchronized(this) {
                instance ?: AureliaPreferences(context.applicationContext).also { instance = it }
            }
        }
    }
}
