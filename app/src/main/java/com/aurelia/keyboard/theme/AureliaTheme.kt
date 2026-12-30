package com.aurelia.keyboard.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.ColorInt

enum class ThemeCategory(val id: String, val label: String) {
    ADAPTIVE("adaptive", "Adaptive"),
    MINIMAL("minimal", "Minimal"),
    DARK("dark", "Dark"),
    LUXURY("luxury", "Luxury"),
    VIBRANT("vibrant", "Vibrant")
}

/**
 * Pure flat minimalist color palette for Patrick's Keyboard.
 * Designed with clean contrast, zero 3D bevels, and zero top highlight lines.
 */
data class AureliaThemeSpec(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val category: ThemeCategory,
    val isLight: Boolean,
    val isDynamicAdaptive: Boolean = false,
    // Tray backdrop
    @ColorInt val trayTop: Int,
    @ColorInt val trayBottom: Int,
    @ColorInt val trayTopBorder: Int,
    // Smart suggestion strip
    @ColorInt val stripBg: Int,
    @ColorInt val stripDivider: Int,
    @ColorInt val stripTextPrimary: Int,
    @ColorInt val stripTextSecondary: Int,
    @ColorInt val stripPillBg: Int,
    // Standard keycap
    @ColorInt val keyTop: Int,
    @ColorInt val keyBottom: Int,
    @ColorInt val keyPressedTop: Int,
    @ColorInt val keyPressedBottom: Int,
    @ColorInt val keyBorder: Int,
    @ColorInt val keySpecularTop: Int,
    @ColorInt val keyShadow: Int,
    @ColorInt val keyText: Int,
    @ColorInt val keyHintText: Int,
    // Modifier keycaps (Shift, Backspace, 123, Emoji)
    @ColorInt val modTop: Int,
    @ColorInt val modBottom: Int,
    @ColorInt val modPressedTop: Int,
    @ColorInt val modPressedBottom: Int,
    @ColorInt val modActiveTop: Int,
    @ColorInt val modActiveBottom: Int,
    @ColorInt val modText: Int,
    @ColorInt val modActiveText: Int,
    // Action / Return key accent
    @ColorInt val accentStart: Int,
    @ColorInt val accentEnd: Int,
    @ColorInt val accentText: Int,
    @ColorInt val accentGlow: Int,
    // Flat key press popup
    @ColorInt val popupTop: Int,
    @ColorInt val popupBottom: Int,
    @ColorInt val popupBorder: Int,
    @ColorInt val popupText: Int,
    @ColorInt val popupShadow: Int,
    // Spacebar trackpad & glide ribbon
    @ColorInt val trackpadOverlay: Int,
    @ColorInt val glideStart: Int,
    @ColorInt val glideEnd: Int,
    // Companion Studio UI surface colors
    @ColorInt val studioBg: Int,
    @ColorInt val studioCard: Int,
    @ColorInt val studioCardBorder: Int,
    @ColorInt val studioMuted: Int
)

private fun flatTheme(
    id: String,
    name: String,
    subtitle: String,
    category: ThemeCategory,
    isLight: Boolean,
    isDynamic: Boolean = false,
    tray: Long,
    key: Long,
    keyPress: Long,
    mod: Long,
    modPress: Long,
    text: Long,
    hint: Long,
    accent: Long,
    accentText: Long,
    glideEnd: Long,
    studioBg: Long,
    studioCard: Long,
    popup: Long = key
): AureliaThemeSpec {
    val t = tray.toInt()
    val k = key.toInt()
    val kp = keyPress.toInt()
    val m = mod.toInt()
    val mp = modPress.toInt()
    val fg = text.toInt()
    val h = hint.toInt()
    val ac = accent.toInt()
    val act = accentText.toInt()
    val ge = glideEnd.toInt()
    val sb = studioBg.toInt()
    val sc = studioCard.toInt()
    val pp = popup.toInt()
    val divider = if (isLight) 0x16000000 else 0x1CFFFFFF
    val cardBorder = if (isLight) 0x14000000 else 0x1AFFFFFF
    val shadow = if (isLight) 0x260F172A else 0x55000000
    val overlay = if (isLight) 0xD8F1F5F9.toInt() else 0xD80B0E14.toInt()
    val shiftActiveBg = if (isLight) 0xFFFFFFFF.toInt() else fg
    val shiftActiveFg = if (isLight) ac else t

    return AureliaThemeSpec(
        id = id,
        displayName = name,
        subtitle = subtitle,
        category = category,
        isLight = isLight,
        isDynamicAdaptive = isDynamic,
        trayTop = t,
        trayBottom = t,
        trayTopBorder = 0x00000000,
        stripBg = t,
        stripDivider = divider,
        stripTextPrimary = fg,
        stripTextSecondary = h,
        stripPillBg = k,
        keyTop = k,
        keyBottom = k,
        keyPressedTop = kp,
        keyPressedBottom = kp,
        keyBorder = 0x00000000,
        keySpecularTop = 0x00000000,
        keyShadow = 0x00000000,
        keyText = fg,
        keyHintText = h,
        modTop = m,
        modBottom = m,
        modPressedTop = mp,
        modPressedBottom = mp,
        modActiveTop = shiftActiveBg,
        modActiveBottom = shiftActiveBg,
        modText = fg,
        modActiveText = shiftActiveFg,
        accentStart = ac,
        accentEnd = ac,
        accentText = act,
        accentGlow = 0x00000000,
        popupTop = pp,
        popupBottom = pp,
        popupBorder = 0x00000000,
        popupText = fg,
        popupShadow = shadow,
        trackpadOverlay = overlay,
        glideStart = ac,
        glideEnd = ge,
        studioBg = sb,
        studioCard = sc,
        studioCardBorder = cardBorder,
        studioMuted = h
    )
}

object AureliaThemes {

    // --- ADAPTIVE (Wallpaper / System Light & Dark Dynamic) ---
    val SYSTEM_ADAPTIVE = flatTheme(
        id = "system_adaptive", name = "System Adaptive", subtitle = "Matches wallpaper & dark mode",
        category = ThemeCategory.ADAPTIVE, isLight = false, isDynamic = true,
        tray = 0xFF13161C, key = 0xFF282D38, keyPress = 0xFF394050, mod = 0xFF1D212A, modPress = 0xFF2C3240,
        text = 0xFFF4F6FA, hint = 0xFF99A3B8, accent = 0xFF60A5FA, accentText = 0xFF0A1220, glideEnd = 0xFF93C5FD,
        studioBg = 0xFF0B0E14, studioCard = 0xFF141821
    )
    private val ALABASTER_PEARL_DARK = flatTheme(
        id = "alabaster_pearl_adaptive", name = "Alabaster Adaptive", subtitle = "Alabaster · Dark",
        category = ThemeCategory.ADAPTIVE, isLight = false, isDynamic = true,
        tray = 0xFF15171C, key = 0xFF2B2F38, keyPress = 0xFF3C424F, mod = 0xFF1F222A, modPress = 0xFF2E333F,
        text = 0xFFF5F7FA, hint = 0xFF98A1B3, accent = 0xFF3B82F6, accentText = 0xFFFFFFFF, glideEnd = 0xFF93C5FD,
        studioBg = 0xFF0D0F14, studioCard = 0xFF161921
    )
    val ALABASTER_PEARL_ADAPTIVE = flatTheme(
        id = "alabaster_pearl_adaptive", name = "Alabaster Adaptive", subtitle = "Alabaster · Light & Dark",
        category = ThemeCategory.ADAPTIVE, isLight = true, isDynamic = true,
        tray = 0xFFECEDF1, key = 0xFFFFFFFF, keyPress = 0xFFDCDFE7, mod = 0xFFD5D8E0, modPress = 0xFFC5C9D4,
        text = 0xFF14161B, hint = 0xFF68707E, accent = 0xFF0A66FF, accentText = 0xFFFFFFFF, glideEnd = 0xFF60A5FA,
        studioBg = 0xFFF5F6F8, studioCard = 0xFFFFFFFF
    )
    val MATERIAL_OCEAN = flatTheme(
        id = "material_ocean", name = "Dynamic Ocean", subtitle = "Tonal coastal blue",
        category = ThemeCategory.ADAPTIVE, isLight = false,
        tray = 0xFF0E1721, key = 0xFF1C2D3E, keyPress = 0xFF2A4259, mod = 0xFF13202E, modPress = 0xFF203347,
        text = 0xFFE8F2FC, hint = 0xFF8AA8C6, accent = 0xFF7CC4FA, accentText = 0xFF082136, glideEnd = 0xFF38BDF8,
        studioBg = 0xFF081018, studioCard = 0xFF101C28
    )
    val MATERIAL_SAGE = flatTheme(
        id = "material_sage", name = "Dynamic Sage", subtitle = "Botanical calm tone",
        category = ThemeCategory.ADAPTIVE, isLight = true,
        tray = 0xFFE7EDE7, key = 0xFFF9FCF9, keyPress = 0xFFD9E3D9, mod = 0xFFD2DCD2, modPress = 0xFFC2CFC2,
        text = 0xFF182419, hint = 0xFF5D705E, accent = 0xFF3F6A44, accentText = 0xFFFFFFFF, glideEnd = 0xFF6BA070,
        studioBg = 0xFFF2F6F2, studioCard = 0xFFFFFFFF
    )
    val MATERIAL_ROSE = flatTheme(
        id = "material_rose", name = "Dynamic Rose", subtitle = "Warm tonal clay",
        category = ThemeCategory.ADAPTIVE, isLight = true,
        tray = 0xFFF4E8E8, key = 0xFFFFFAFA, keyPress = 0xFFE8D5D5, mod = 0xFFE2CECE, modPress = 0xFFD5BCBC,
        text = 0xFF2C1919, hint = 0xFF7E6161, accent = 0xFFB04E5C, accentText = 0xFFFFFFFF, glideEnd = 0xFFD97885,
        studioBg = 0xFFFAF3F3, studioCard = 0xFFFFFFFF
    )

    // --- MINIMAL & LIGHT ---
    val ALABASTER_PEARL = flatTheme(
        id = "alabaster_pearl", name = "Alabaster Pearl", subtitle = "Clean porcelain light",
        category = ThemeCategory.MINIMAL, isLight = true,
        tray = 0xFFECEDF1, key = 0xFFFFFFFF, keyPress = 0xFFDCDFE7, mod = 0xFFD5D8E0, modPress = 0xFFC5C9D4,
        text = 0xFF14161B, hint = 0xFF68707E, accent = 0xFF0A66FF, accentText = 0xFFFFFFFF, glideEnd = 0xFF60A5FA,
        studioBg = 0xFFF5F6F8, studioCard = 0xFFFFFFFF
    )
    val PURE_SNOW = flatTheme(
        id = "pure_snow", name = "Pure Snow", subtitle = "Airy crisp white",
        category = ThemeCategory.MINIMAL, isLight = true,
        tray = 0xFFF4F5F7, key = 0xFFFFFFFF, keyPress = 0xFFE4E6EB, mod = 0xFFE5E7EC, modPress = 0xFFD5D8DF,
        text = 0xFF111318, hint = 0xFF6B7280, accent = 0xFF18181B, accentText = 0xFFFFFFFF, glideEnd = 0xFF71717A,
        studioBg = 0xFFFAFAFC, studioCard = 0xFFFFFFFF
    )
    val WARM_LINEN = flatTheme(
        id = "warm_linen", name = "Warm Linen", subtitle = "Cream editorial paper",
        category = ThemeCategory.MINIMAL, isLight = true,
        tray = 0xFFEFEAE2, key = 0xFFFDFBF7, keyPress = 0xFFE2DACE, mod = 0xFFDFD7CA, modPress = 0xFFD2C8B8,
        text = 0xFF231E18, hint = 0xFF7A7064, accent = 0xFF8C6239, accentText = 0xFFFFFFFF, glideEnd = 0xFFC08E5C,
        studioBg = 0xFFF7F4EF, studioCard = 0xFFFFFFFF
    )
    val MIST_GRAY = flatTheme(
        id = "mist_gray", name = "Mist Gray", subtitle = "Swiss neutral slate",
        category = ThemeCategory.MINIMAL, isLight = true,
        tray = 0xFFE4E7EB, key = 0xFFF7F8FA, keyPress = 0xFFD4D9E0, mod = 0xFFCFD5DD, modPress = 0xFFBEC6D0,
        text = 0xFF1A202C, hint = 0xFF64748B, accent = 0xFF334155, accentText = 0xFFFFFFFF, glideEnd = 0xFF64748B,
        studioBg = 0xFFF1F3F6, studioCard = 0xFFFFFFFF
    )
    val BLUSH_SAND = flatTheme(
        id = "blush_sand", name = "Blush Sand", subtitle = "Soft champagne mist",
        category = ThemeCategory.MINIMAL, isLight = true,
        tray = 0xFFF2E9E4, key = 0xFFFFFAF8, keyPress = 0xFFE5D7D0, mod = 0xFFE3D5CD, modPress = 0xFFD5C4BA,
        text = 0xFF2B211D, hint = 0xFF806D65, accent = 0xFF9C6644, accentText = 0xFFFFFFFF, glideEnd = 0xFFC99573,
        studioBg = 0xFFF9F4F1, studioCard = 0xFFFFFFFF
    )

    // --- DARK & PRO ---
    val OBSIDIAN = flatTheme(
        id = "obsidian_titanium", name = "Obsidian", subtitle = "Matte titanium dark",
        category = ThemeCategory.DARK, isLight = false,
        tray = 0xFF14161A, key = 0xFF2E323A, keyPress = 0xFF424752, mod = 0xFF22252B, modPress = 0xFF323640,
        text = 0xFFF5F7FA, hint = 0xFF98A0AE, accent = 0xFF3B82F6, accentText = 0xFFFFFFFF, glideEnd = 0xFF93C5FD,
        studioBg = 0xFF0A0B0E, studioCard = 0xFF14161B
    )
    val PITCH_OLED = flatTheme(
        id = "pitch_oled", name = "Pitch OLED", subtitle = "True deep black",
        category = ThemeCategory.DARK, isLight = false,
        tray = 0xFF000000, key = 0xFF1A1A1D, keyPress = 0xFF2C2C31, mod = 0xFF111113, modPress = 0xFF232327,
        text = 0xFFF4F4F5, hint = 0xFF8C8C96, accent = 0xFFFFFFFF, accentText = 0xFF000000, glideEnd = 0xFFA1A1AA,
        studioBg = 0xFF000000, studioCard = 0xFF101012
    )
    val GRAPHITE_SLATE = flatTheme(
        id = "graphite_slate", name = "Graphite Slate", subtitle = "Muted architectural gray",
        category = ThemeCategory.DARK, isLight = false,
        tray = 0xFF1F2227, key = 0xFF383C44, keyPress = 0xFF4B505B, mod = 0xFF2B2F36, modPress = 0xFF3D424C,
        text = 0xFFF2F4F7, hint = 0xFFA2AAB8, accent = 0xFF94A3B8, accentText = 0xFF0F172A, glideEnd = 0xFFCBD5E1,
        studioBg = 0xFF121418, studioCard = 0xFF1C1F25
    )
    val MIDNIGHT_INK = flatTheme(
        id = "midnight_ink", name = "Midnight Ink", subtitle = "Deep indigo noir",
        category = ThemeCategory.DARK, isLight = false,
        tray = 0xFF111322, key = 0xFF242842, keyPress = 0xFF33395C, mod = 0xFF1A1D32, modPress = 0xFF292E4C,
        text = 0xFFEEF1FF, hint = 0xFF949CC4, accent = 0xFF818CF8, accentText = 0xFF0E1021, glideEnd = 0xFFC7D2FE,
        studioBg = 0xFF090A14, studioCard = 0xFF121426
    )
    val CARBON_ASH = flatTheme(
        id = "carbon_ash", name = "Carbon Ash", subtitle = "Minimal matte charcoal",
        category = ThemeCategory.DARK, isLight = false,
        tray = 0xFF181818, key = 0xFF2D2D2D, keyPress = 0xFF404040, mod = 0xFF222222, modPress = 0xFF333333,
        text = 0xFFF3F3F3, hint = 0xFF9E9E9E, accent = 0xFFE5E5E5, accentText = 0xFF141414, glideEnd = 0xFFA3A3A3,
        studioBg = 0xFF0D0D0D, studioCard = 0xFF171717
    )

    // --- LUXURY ---
    val CHAMPAGNE_GOLD = flatTheme(
        id = "champagne_gold", name = "Champagne Gold", subtitle = "Warm espresso & 18k gold",
        category = ThemeCategory.LUXURY, isLight = false,
        tray = 0xFF15120F, key = 0xFF2A241E, keyPress = 0xFF3C332A, mod = 0xFF1F1A16, modPress = 0xFF302921,
        text = 0xFFFBF3E4, hint = 0xFFB5A183, accent = 0xFFD9B675, accentText = 0xFF17120A, glideEnd = 0xFFF3DCAD,
        studioBg = 0xFF0A0806, studioCard = 0xFF15120E
    )
    val EMERALD_ATELIER = flatTheme(
        id = "emerald_atelier", name = "Emerald Atelier", subtitle = "Racing green & brass",
        category = ThemeCategory.LUXURY, isLight = false,
        tray = 0xFF0B1913, key = 0xFF183126, keyPress = 0xFF244738, mod = 0xFF11241C, modPress = 0xFF1C382B,
        text = 0xFFF5F1E6, hint = 0xFF99B2A4, accent = 0xFFD6BA7E, accentText = 0xFF0B1712, glideEnd = 0xFF6EE7B7,
        studioBg = 0xFF050C09, studioCard = 0xFF0D1D16
    )
    val ROYAL_BURGUNDY = flatTheme(
        id = "royal_burgundy", name = "Royal Burgundy", subtitle = "Velvet wine & ivory",
        category = ThemeCategory.LUXURY, isLight = false,
        tray = 0xFF1D0D12, key = 0xFF361922, keyPress = 0xFF4A2430, mod = 0xFF281219, modPress = 0xFF3C1C26,
        text = 0xFFFCF0F2, hint = 0xFFC29AA4, accent = 0xFFE3B997, accentText = 0xFF1E0D12, glideEnd = 0xFFF4B6C2,
        studioBg = 0xFF100609, studioCard = 0xFF1D0D12
    )
    val BRONZE_NOIR = flatTheme(
        id = "bronze_noir", name = "Bronze Noir", subtitle = "Dark walnut & copper",
        category = ThemeCategory.LUXURY, isLight = false,
        tray = 0xFF171210, key = 0xFF2F2520, keyPress = 0xFF42342D, mod = 0xFF221B17, modPress = 0xFF342923,
        text = 0xFFF8EDE6, hint = 0xFFB89E8E, accent = 0xFFD4926B, accentText = 0xFF1A110C, glideEnd = 0xFFF1B896,
        studioBg = 0xFF0B0807, studioCard = 0xFF171210
    )
    val ROSE_GOLD = flatTheme(
        id = "rose_gold", name = "Rose Gold", subtitle = "Matte blush & copper",
        category = ThemeCategory.LUXURY, isLight = true,
        tray = 0xFFF1E5E3, key = 0xFFFFFAF9, keyPress = 0xFFE5D2CE, mod = 0xFFE2D0CD, modPress = 0xFFD4BEBA,
        text = 0xFF2E1E1B, hint = 0xFF8A6E69, accent = 0xFFC58C7D, accentText = 0xFFFFFFFF, glideEnd = 0xFFE0ACA0,
        studioBg = 0xFFF9F2F0, studioCard = 0xFFFFFFFF
    )

    // --- VIBRANT & PASTEL ---
    val SAPPHIRE_BLUE = flatTheme(
        id = "sapphire_glass", name = "Sapphire", subtitle = "Deep electric navy",
        category = ThemeCategory.VIBRANT, isLight = false,
        tray = 0xFF0D1729, key = 0xFF1C2E4F, keyPress = 0xFF294270, mod = 0xFF13213A, modPress = 0xFF203457,
        text = 0xFFF1F6FF, hint = 0xFF8FAAD4, accent = 0xFF3B82F6, accentText = 0xFFFFFFFF, glideEnd = 0xFF93C5FD,
        studioBg = 0xFF060B16, studioCard = 0xFF0F192D
    )
    val ARCTIC_SKY = flatTheme(
        id = "arctic_sky", name = "Arctic Sky", subtitle = "Crisp glacier pastel",
        category = ThemeCategory.VIBRANT, isLight = true,
        tray = 0xFFE2EEF8, key = 0xFFF8FCFF, keyPress = 0xFFCEE0F0, mod = 0xFFCBE0F2, modPress = 0xFFB8D2E8,
        text = 0xFF102438, hint = 0xFF567491, accent = 0xFF0284C7, accentText = 0xFFFFFFFF, glideEnd = 0xFF38BDF8,
        studioBg = 0xFFF0F7FC, studioCard = 0xFFFFFFFF
    )
    val MATCHA_MINT = flatTheme(
        id = "matcha_mint", name = "Matcha Mint", subtitle = "Fresh Japanese green",
        category = ThemeCategory.VIBRANT, isLight = true,
        tray = 0xFFE4F0E7, key = 0xFFFAFDFA, keyPress = 0xFFCFE4D5, mod = 0xFFCCE1D2, modPress = 0xFFBAD5C1,
        text = 0xFF142B1D, hint = 0xFF547861, accent = 0xFF16A34A, accentText = 0xFFFFFFFF, glideEnd = 0xFF4ADE80,
        studioBg = 0xFFF1F8F3, studioCard = 0xFFFFFFFF
    )
    val SUNSET_PEACH = flatTheme(
        id = "sunset_peach", name = "Sunset Peach", subtitle = "Soft warm coral",
        category = ThemeCategory.VIBRANT, isLight = true,
        tray = 0xFFF7E6DE, key = 0xFFFFFBF9, keyPress = 0xFFEDD2C5, mod = 0xFFEBD0C3, modPress = 0xFFE0BEA9,
        text = 0xFF301B14, hint = 0xFF8C6253, accent = 0xFFEA580C, accentText = 0xFFFFFFFF, glideEnd = 0xFFFB923C,
        studioBg = 0xFFFDF3EE, studioCard = 0xFFFFFFFF
    )
    val PLUM_VELVET = flatTheme(
        id = "plum_velvet", name = "Plum Velvet", subtitle = "Deep royal violet",
        category = ThemeCategory.VIBRANT, isLight = false,
        tray = 0xFF1A1124, key = 0xFF302042, keyPress = 0xFF432E5C, mod = 0xFF231731, modPress = 0xFF35244A,
        text = 0xFFF6F0FF, hint = 0xFFAC96C7, accent = 0xFFA855F7, accentText = 0xFFFFFFFF, glideEnd = 0xFFD8B4FE,
        studioBg = 0xFF0E0815, studioCard = 0xFF1A1024
    )

    val ALL: List<AureliaThemeSpec> = listOf(
        // Adaptive
        SYSTEM_ADAPTIVE, ALABASTER_PEARL_ADAPTIVE, MATERIAL_OCEAN, MATERIAL_SAGE, MATERIAL_ROSE,
        // Minimal
        ALABASTER_PEARL, PURE_SNOW, WARM_LINEN, MIST_GRAY, BLUSH_SAND,
        // Dark
        OBSIDIAN, PITCH_OLED, GRAPHITE_SLATE, MIDNIGHT_INK, CARBON_ASH,
        // Luxury
        CHAMPAGNE_GOLD, EMERALD_ATELIER, ROYAL_BURGUNDY, BRONZE_NOIR, ROSE_GOLD,
        // Vibrant
        SAPPHIRE_BLUE, ARCTIC_SKY, MATCHA_MINT, SUNSET_PEACH, PLUM_VELVET
    )

    fun byCategory(category: ThemeCategory): List<AureliaThemeSpec> = ALL.filter { it.category == category }

    fun byId(id: String?): AureliaThemeSpec = ALL.firstOrNull { it.id == id } ?: SYSTEM_ADAPTIVE

    /**
     * Resolves adaptive themes dynamically:
     * - "Alabaster Adaptive" switches strictly between Alabaster Pearl Light and Dark (no wallpaper tinting).
     * - "System Adaptive" uses Android 12+ wallpaper colors & system Light/Dark mode.
     */
    fun resolve(id: String?, context: Context): AureliaThemeSpec {
        val base = byId(id)
        if (!base.isDynamicAdaptive) return base

        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        if (base.id == ALABASTER_PEARL_ADAPTIVE.id) {
            return if (isDark) {
                ALABASTER_PEARL_DARK
            } else {
                ALABASTER_PEARL.copy(
                    id = ALABASTER_PEARL_ADAPTIVE.id,
                    displayName = "Alabaster Adaptive",
                    subtitle = "Alabaster · Light",
                    category = ThemeCategory.ADAPTIVE,
                    isDynamicAdaptive = true
                )
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return try {
                if (isDark) {
                    flatTheme(
                        id = "system_adaptive", name = "System Adaptive", subtitle = "Wallpaper · Dark",
                        category = ThemeCategory.ADAPTIVE, isLight = false, isDynamic = true,
                        tray = context.getColor(android.R.color.system_neutral1_900).toLong(),
                        key = context.getColor(android.R.color.system_neutral2_800).toLong(),
                        keyPress = context.getColor(android.R.color.system_neutral2_700).toLong(),
                        mod = context.getColor(android.R.color.system_neutral1_800).toLong(),
                        modPress = context.getColor(android.R.color.system_neutral1_700).toLong(),
                        text = context.getColor(android.R.color.system_neutral1_50).toLong(),
                        hint = context.getColor(android.R.color.system_neutral2_300).toLong(),
                        accent = context.getColor(android.R.color.system_accent1_200).toLong(),
                        accentText = context.getColor(android.R.color.system_accent1_900).toLong(),
                        glideEnd = context.getColor(android.R.color.system_accent2_200).toLong(),
                        studioBg = context.getColor(android.R.color.system_neutral1_1000).toLong(),
                        studioCard = context.getColor(android.R.color.system_neutral1_900).toLong()
                    )
                } else {
                    flatTheme(
                        id = "system_adaptive", name = "System Adaptive", subtitle = "Wallpaper · Light",
                        category = ThemeCategory.ADAPTIVE, isLight = true, isDynamic = true,
                        tray = context.getColor(android.R.color.system_neutral2_100).toLong(),
                        key = context.getColor(android.R.color.system_neutral1_0).toLong(),
                        keyPress = context.getColor(android.R.color.system_neutral2_200).toLong(),
                        mod = context.getColor(android.R.color.system_neutral2_200).toLong(),
                        modPress = context.getColor(android.R.color.system_neutral2_300).toLong(),
                        text = context.getColor(android.R.color.system_neutral1_900).toLong(),
                        hint = context.getColor(android.R.color.system_neutral2_600).toLong(),
                        accent = context.getColor(android.R.color.system_accent1_600).toLong(),
                        accentText = 0xFFFFFFFF,
                        glideEnd = context.getColor(android.R.color.system_accent2_400).toLong(),
                        studioBg = context.getColor(android.R.color.system_neutral1_50).toLong(),
                        studioCard = context.getColor(android.R.color.system_neutral1_0).toLong()
                    )
                }
            } catch (_: Throwable) {
                if (isDark) OBSIDIAN else ALABASTER_PEARL
            }
        }
        return if (isDark) {
            OBSIDIAN.copy(id = "system_adaptive", displayName = "System Adaptive", subtitle = "Auto · Dark", category = ThemeCategory.ADAPTIVE, isDynamicAdaptive = true)
        } else {
            ALABASTER_PEARL.copy(id = "system_adaptive", displayName = "System Adaptive", subtitle = "Auto · Light", category = ThemeCategory.ADAPTIVE, isDynamicAdaptive = true)
        }
    }
}
