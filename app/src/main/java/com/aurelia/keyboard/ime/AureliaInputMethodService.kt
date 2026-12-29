package com.aurelia.keyboard.ime

import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.aurelia.keyboard.R
import com.aurelia.keyboard.data.AureliaPreferences
import com.aurelia.keyboard.data.AureliaSettings
import com.aurelia.keyboard.intelligence.EmojiCatalog
import com.aurelia.keyboard.intelligence.GlideEngine
import com.aurelia.keyboard.intelligence.PredictionEngine
import com.aurelia.keyboard.theme.AureliaThemeSpec
import com.aurelia.keyboard.theme.AureliaThemes
import com.aurelia.keyboard.update.AppUpdateManager
import com.aurelia.keyboard.update.UpdateNotificationHelper
import com.aurelia.keyboard.update.UpdateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Patrick's Keyboard InputMethodService:
 * - Pure clean Gboard-style suggestion strip (ONLY suggestions, zero extra toolbar buttons)
 * - Toggleable suggestion strip visibility (hide/unhide)
 * - Full trigram/bigram prediction + auto-correct on Space
 * - Material You / System Adaptive theme support
 * - Smooth glide typing, spacebar trackpad cursor, and hide-until-Shift bottom symbols
 */
class AureliaInputMethodService : InputMethodService(), AureliaKeyboardView.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefs: AureliaPreferences
    private lateinit var tactile: TactileFeedbackEngine
    private lateinit var predictor: PredictionEngine
    private lateinit var glideEngine: GlideEngine

    private var theme: AureliaThemeSpec = AureliaThemes.SYSTEM_ADAPTIVE
    private var settings: AureliaSettings = AureliaSettings()
    private var emojiOpen: Boolean = false
    private var activeEmojiCategory = 0
    private var currentSuggestions: List<String> = listOf("The", "I", "How")

    private var rootContainer: LinearLayout? = null
    private var stripContainer: LinearLayout? = null
    private var emojiHost: FrameLayout? = null
    private var keyboardView: AureliaKeyboardView? = null
    private var bottomSpacer: View? = null
    private var detectedBottomInsetPx: Int = 0
    private var currentActionId: Int = EditorInfo.IME_ACTION_NONE
    private var lastCommittedSpaceFromSuggestion = false
    private var lastAutoOriginal: String? = null
    private var lastAutoCorrected: String? = null
    private var lastGlideCommitted: String? = null
    private var currentHostPackage: String = ""
    private var isCheckingUpdateInBg = false

    private val dp: (Float) -> Int = { value ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()
    }

    private fun isWhatsAppHost(): Boolean =
        currentHostPackage == "com.whatsapp" || currentHostPackage == "com.whatsapp.w4b"

    private fun currentTopCornerRadiusPx(): Int =
        if (isWhatsAppHost()) 0 else dp(24f)

    private fun maybeCheckUpdateInBackground(force: Boolean = false) {
        if (isCheckingUpdateInBg) return
        val now = System.currentTimeMillis()
        val last = prefs.getLastUpdateCheckMs()
        if (!force && now - last < 15 * 60 * 1000L) return
        isCheckingUpdateInBg = true
        prefs.setLastUpdateCheckMs(now)
        scope.launch(Dispatchers.IO) {
            try {
                when (val result = AppUpdateManager.checkForUpdate()) {
                    is UpdateState.Available ->
                        UpdateNotificationHelper.showPersistentUpdateNotification(this@AureliaInputMethodService, result.info)
                    is UpdateState.UpToDate ->
                        UpdateNotificationHelper.clearUpdateNotification(this@AureliaInputMethodService)
                    else -> Unit
                }
            } finally {
                isCheckingUpdateInBg = false
            }
        }
    }

    override fun onCreate() {
        setTheme(R.style.Theme_AureliaKeyboard_IME)
        super.onCreate()
        prefs = AureliaPreferences.getInstance(this)
        tactile = TactileFeedbackEngine(this)
        predictor = PredictionEngine(this)
        glideEngine = GlideEngine(predictor)
        settings = prefs.current()
        theme = AureliaThemes.resolve(settings.themeId, this)

        scope.launch {
            prefs.settings.collectLatest { updated ->
                settings = updated
                theme = AureliaThemes.resolve(updated.themeId, this@AureliaInputMethodService)
                refreshVisuals()
            }
        }
        maybeCheckUpdateInBackground(force = true)
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        win.setFormat(PixelFormat.TRANSPARENT)
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            win.isNavigationBarContrastEnforced = false
        }
    }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val r = currentTopCornerRadiusPx()
                    if (r > 0) {
                        // Extend bottom by +r so ONLY top-left and top-right corners are clipped round
                        outline.setRoundRect(view.paddingLeft, 0, view.width - view.paddingRight, view.height + r, r.toFloat())
                    } else {
                        outline.setRect(view.paddingLeft, 0, view.width - view.paddingRight, view.height)
                    }
                }
            }
            clipToOutline = true
        }
        rootContainer = root

        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(settings.suggestionStripHeightDp)
            )
            val vPad = if (settings.suggestionStripHeightDp < 28f) dp(0.5f) else dp(1.5f)
            setPadding(dp(6f), vPad, dp(6f), vPad)
        }
        stripContainer = strip
        root.addView(strip)

        val eHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            visibility = View.GONE
        }
        emojiHost = eHost
        root.addView(eHost)

        val kb = AureliaKeyboardView(this).apply {
            listener = this@AureliaInputMethodService
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        keyboardView = kb
        root.addView(kb)

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                computeBottomSpacerPx()
            )
        }
        bottomSpacer = spacer
        root.addView(spacer)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val tappable = insets.getInsets(WindowInsetsCompat.Type.tappableElement())
            val mandatory = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(maxOf(nav.left, cutout.left), 0, maxOf(nav.right, cutout.right), 0)
            detectedBottomInsetPx = maxOf(nav.bottom, tappable.bottom, mandatory.bottom)
            updateBottomSpacer()
            insets
        }

        refreshVisuals()
        updateSuggestions()
        root.post { syncNavigationBarStyle() }
        return root
    }

    override fun onWindowShown() {
        super.onWindowShown()
        rootContainer?.let { root ->
            ViewCompat.requestApplyInsets(root)
            ViewCompat.getRootWindowInsets(root)?.let { insets ->
                val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                val tappable = insets.getInsets(WindowInsetsCompat.Type.tappableElement())
                val mandatory = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
                detectedBottomInsetPx = maxOf(detectedBottomInsetPx, nav.bottom, tappable.bottom, mandatory.bottom)
            }
        }
        updateBottomSpacer()
        syncNavigationBarStyle()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        currentHostPackage = info?.packageName.orEmpty()
        theme = AureliaThemes.resolve(settings.themeId, this)
        emojiOpen = false
        lastAutoOriginal = null
        lastAutoCorrected = null
        renderEmojiHost()
        maybeCheckUpdateInBackground()

        currentActionId = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val returnLabel = when (currentActionId) {
            EditorInfo.IME_ACTION_SEND -> "send"
            EditorInfo.IME_ACTION_SEARCH -> "search"
            EditorInfo.IME_ACTION_GO -> "go"
            EditorInfo.IME_ACTION_NEXT -> "next"
            EditorInfo.IME_ACTION_DONE -> "done"
            else -> "return"
        }
        keyboardView?.setReturnLabel(returnLabel)
        keyboardView?.setMode(KeyboardMode.ALPHA)
        applyAutoCapIfNeeded()
        refreshVisuals()
        rootContainer?.let { ViewCompat.requestApplyInsets(it) }
        updateSuggestions()
    }

    private fun computeBottomSpacerPx(): Int {
        val maxAuto = dp(68f)
        val systemInset = when {
            detectedBottomInsetPx > 0 -> (detectedBottomInsetPx + dp(2f)).coerceAtMost(maxAuto)
            else -> {
                val resId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
                val fallback = if (resId > 0) resources.getDimensionPixelSize(resId) else dp(42f)
                fallback.coerceIn(dp(24f), dp(56f))
            }
        }
        return systemInset + dp(settings.bottomOffsetDp)
    }

    private fun updateBottomSpacer() {
        val spacer = bottomSpacer ?: return
        val desired = computeBottomSpacerPx()
        val lp = spacer.layoutParams
        if (lp.height != desired) {
            lp.height = desired
            spacer.layoutParams = lp
        }
        spacer.setBackgroundColor(theme.trayBottom)
    }

    private fun syncNavigationBarStyle() {
        val win = window?.window ?: return
        val root = rootContainer ?: return
        // Ensure outer top-corner triangles are truly transparent across all Android OEM wrappers
        win.setFormat(PixelFormat.TRANSPARENT)
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        win.decorView.background = null
        win.decorView.setBackgroundColor(Color.TRANSPARENT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            win.isNavigationBarContrastEnforced = false
        }
        val frameIds = intArrayOf(
            android.R.id.content,
            android.R.id.inputArea,
            android.R.id.extractArea,
            android.R.id.candidatesArea
        )
        for (id in frameIds) {
            win.findViewById<View>(id)?.apply {
                background = null
                setBackgroundColor(Color.TRANSPARENT)
            }
        }
        var p = root.parent
        while (p is View) {
            p.background = null
            p.setBackgroundColor(Color.TRANSPARENT)
            p = p.parent
        }
        @Suppress("DEPRECATION")
        win.navigationBarColor = theme.trayBottom
        WindowInsetsControllerCompat(win, root).isAppearanceLightNavigationBars = theme.isLight
    }

    private fun refreshVisuals() {
        val topRad = currentTopCornerRadiusPx().toFloat()
        rootContainer?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(theme.trayTop)
            cornerRadii = floatArrayOf(topRad, topRad, topRad, topRad, 0f, 0f, 0f, 0f)
        }
        rootContainer?.invalidateOutline()
        stripContainer?.apply {
            setBackgroundColor(theme.stripBg)
            val desiredHeight = dp(settings.suggestionStripHeightDp)
            val lp = layoutParams
            if (lp != null && lp.height != desiredHeight) {
                lp.height = desiredHeight
                layoutParams = lp
            }
            val vPad = if (settings.suggestionStripHeightDp < 28f) dp(0.5f) else dp(1.5f)
            setPadding(dp(6f), vPad, dp(6f), vPad)
            visibility = if (settings.showSuggestionStrip) View.VISIBLE else View.GONE
        }
        keyboardView?.applyConfig(theme, settings)
        updateBottomSpacer()
        syncNavigationBarStyle()
        renderSuggestionStrip()
        if (emojiOpen) renderEmojiHost()
    }

    private fun renderSuggestionStrip() {
        val strip = stripContainer ?: return
        strip.removeAllViews()
        strip.visibility = if (settings.showSuggestionStrip) View.VISIBLE else View.GONE
        if (!settings.showSuggestionStrip) return

        val stripHeightDp = settings.suggestionStripHeightDp
        val dividerHeightPx = dp((stripHeightDp * 0.52f).coerceIn(10f, 22f))
        val primarySp = (14.5f + (stripHeightDp - 34f) * 0.14f).coerceIn(11f, 17.5f)
        val secondarySp = (primarySp - 1.0f).coerceAtLeast(10.5f)

        val items = currentSuggestions.take(3)
        items.forEachIndexed { idx, word ->
            if (idx > 0) {
                strip.addView(View(this).apply {
                    setBackgroundColor(theme.stripDivider)
                    layoutParams = LinearLayout.LayoutParams(dp(1f), dividerHeightPx)
                })
            }
            val isCenterPrimary = idx == 1 || items.size == 1
            val tv = TextView(this).apply {
                text = word
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCenterPrimary) primarySp else secondarySp)
                typeface = Typeface.create(
                    if (isCenterPrimary) "sans-serif-medium" else "sans-serif",
                    Typeface.NORMAL
                )
                setTextColor(if (isCenterPrimary) theme.stripTextPrimary else theme.stripTextSecondary)
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    setMargins(dp(4f), 0, dp(4f), 0)
                }
                setOnClickListener {
                    commitSuggestion(word)
                }
            }
            strip.addView(tv)
        }
    }

    private fun renderEmojiHost() {
        val host = emojiHost ?: return
        host.removeAllViews()
        if (!emojiOpen) {
            host.visibility = View.GONE
            keyboardView?.visibility = View.VISIBLE
            return
        }
        host.visibility = View.VISIBLE
        keyboardView?.visibility = View.GONE

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(206f)
            )
            setBackgroundColor(theme.trayBottom)
        }

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            setBackgroundColor(theme.trayTop)
        }
        EmojiCatalog.CATEGORIES.forEachIndexed { idx, cat ->
            val selected = idx == activeEmojiCategory
            tabs.addView(TextView(this).apply {
                text = "${cat.icon} ${cat.name}"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (selected) theme.stripTextPrimary else theme.stripTextSecondary)
                setPadding(dp(6f), dp(5f), dp(6f), dp(5f))
                background = if (selected) GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(theme.stripPillBg)
                } else null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    activeEmojiCategory = idx
                    renderEmojiHost()
                }
            })
        }
        container.addView(tabs)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val grid = GridLayout(this).apply {
            columnCount = 8
            setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
        }
        EmojiCatalog.CATEGORIES[activeEmojiCategory].emojis.forEach { emoji ->
            grid.addView(TextView(this).apply {
                text = emoji
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp(42f)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener {
                    currentInputConnection?.commitText(emoji, 1)
                    keyboardView?.let { v ->
                        tactile.perform(v, TactileFeedbackEngine.EventKind.KEY, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
                    }
                }
            })
        }
        scroll.addView(grid)
        container.addView(scroll)

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(6f), dp(10f), dp(8f))
            setBackgroundColor(theme.trayTop)
        }
        footer.addView(TextView(this).apply {
            text = "ABC"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(theme.modText)
            setPadding(dp(18f), dp(6f), dp(18f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
                setColor(theme.modTop)
            }
            setOnClickListener {
                emojiOpen = false
                renderEmojiHost()
            }
        })
        footer.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        footer.addView(TextView(this).apply {
            text = "⌫"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(theme.modText)
            setPadding(dp(18f), dp(5f), dp(18f), dp(5f))
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
                setColor(theme.modTop)
            }
            setOnClickListener { onBackspace() }
        })
        container.addView(footer)
        host.addView(container)
    }

    private fun commitSuggestion(word: String) {
        val ic = currentInputConnection ?: return
        val glideWord = lastGlideCommitted
        lastGlideCommitted = null
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: ""
        val currentToken = extractCurrentWord(before)

        val baseBefore = when {
            glideWord != null && currentToken.isEmpty() && before.endsWith(glideWord) -> {
                ic.deleteSurroundingText(glideWord.length, 0)
                before.dropLast(glideWord.length)
            }
            currentToken.isNotEmpty() -> {
                ic.deleteSurroundingText(currentToken.length, 0)
                before.dropLast(currentToken.length)
            }
            else -> before
        }
        val prevWord = baseBefore.trimEnd().split(Regex("\\s+")).lastOrNull { it.isNotEmpty() } ?: ""
        ic.commitText("$word ", 1)
        if (!word.contains(' ')) {
            prefs.recordPersonalWord(word)
            if (prevWord.isNotEmpty()) prefs.recordUserBigram(prevWord, word)
        }
        lastCommittedSpaceFromSuggestion = true
        lastAutoOriginal = null
        lastAutoCorrected = null
        keyboardView?.let { v ->
            tactile.perform(v, TactileFeedbackEngine.EventKind.SUGGESTION, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
        }
        applyAutoCapIfNeeded()
        updateSuggestions()
    }

    override fun onKeyOutput(text: String) {
        val ic = currentInputConnection ?: return
        lastGlideCommitted = null
        if (lastCommittedSpaceFromSuggestion && text in listOf(".", ",", "!", "?", ";", ":")) {
            ic.deleteSurroundingText(1, 0)
        }
        lastCommittedSpaceFromSuggestion = false

        if (text == " ") {
            val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: ""
            val finished = extractCurrentWord(before)
            val prevWord = before.dropLast(finished.length).trimEnd().split(Regex("\\s+")).lastOrNull { it.isNotEmpty() } ?: ""
            if (settings.autoCorrectOnSpace && finished.isNotEmpty()) {
                val fixed = predictor.autoCorrectionFor(finished, prefs.getPersonalWords(), prevWord)
                if (fixed != null && fixed != finished) {
                    ic.deleteSurroundingText(finished.length, 0)
                    ic.commitText("$fixed ", 1)
                    prefs.recordPersonalWord(fixed)
                    if (prevWord.isNotEmpty()) prefs.recordUserBigram(prevWord, fixed)
                    lastAutoOriginal = finished
                    lastAutoCorrected = "$fixed "
                    applyAutoCapIfNeeded()
                    updateSuggestions()
                    return
                }
            }
            if (finished.length >= 2) {
                prefs.recordPersonalWord(finished)
                if (prevWord.isNotEmpty()) prefs.recordUserBigram(prevWord, finished)
            }
        }

        lastAutoOriginal = null
        lastAutoCorrected = null
        ic.commitText(text, 1)

        if (keyboardView?.getShiftState() == ShiftState.ONCE && text.any { it.isLetter() }) {
            keyboardView?.setShiftState(ShiftState.OFF)
        }
        if (text == " " || text == "." || text == "!" || text == "?") {
            applyAutoCapIfNeeded()
        }
        updateSuggestions()
    }

    override fun onBackspace() {
        val ic = currentInputConnection ?: return
        lastCommittedSpaceFromSuggestion = false
        lastGlideCommitted = null

        // Gboard-style Undo Auto-Correct on immediate Backspace!
        val orig = lastAutoOriginal
        val corr = lastAutoCorrected
        if (orig != null && corr != null) {
            val before = ic.getTextBeforeCursor(corr.length, 0)?.toString()
            if (before == corr) {
                ic.deleteSurroundingText(corr.length, 0)
                ic.commitText(orig, 1)
                lastAutoOriginal = null
                lastAutoCorrected = null
                applyAutoCapIfNeeded()
                updateSuggestions()
                return
            }
        }
        lastAutoOriginal = null
        lastAutoCorrected = null

        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
        applyAutoCapIfNeeded()
        updateSuggestions()
    }

    override fun onBackspaceWord() {
        val ic = currentInputConnection ?: return
        lastAutoOriginal = null
        lastAutoCorrected = null
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: ""
        if (before.isEmpty()) return
        val trimmed = before.trimEnd()
        val lastSpace = trimmed.lastIndexOf(' ')
        val deleteLen = if (lastSpace == -1) before.length else before.length - lastSpace - 1
        ic.deleteSurroundingText(deleteLen.coerceAtLeast(1), 0)
        applyAutoCapIfNeeded()
        updateSuggestions()
    }

    override fun onReturn() {
        val ic = currentInputConnection ?: return
        lastCommittedSpaceFromSuggestion = false
        lastAutoOriginal = null
        lastAutoCorrected = null
        when (currentActionId) {
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_NEXT,
            EditorInfo.IME_ACTION_DONE -> {
                if (!ic.performEditorAction(currentActionId)) {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
            }
            else -> ic.commitText("\n", 1)
        }
        applyAutoCapIfNeeded()
        updateSuggestions()
    }

    override fun onEmojiPanelRequested() {
        emojiOpen = !emojiOpen
        renderEmojiHost()
    }

    override fun onMoveCursor(steps: Int) {
        val ic = currentInputConnection ?: return
        lastAutoOriginal = null
        lastAutoCorrected = null
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (extracted != null) {
            val newPos = (extracted.selectionEnd + steps).coerceIn(0, extracted.text.length)
            ic.setSelection(newPos, newPos)
        } else {
            val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            repeat(kotlin.math.abs(steps)) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            }
        }
    }

    override fun onGlideWord(
        trail: List<PointF>,
        keyCenters: Map<String, PointF>,
        keyUnitWidth: Float
    ) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: ""
        val prevWord = before.trimEnd().split(Regex("\\s+")).lastOrNull { it.isNotEmpty() } ?: ""
        val matches = glideEngine.matchGlide(
            trail = trail,
            keyCenters = keyCenters,
            keyUnitWidth = keyUnitWidth,
            personalWords = prefs.getPersonalWords(),
            previousWord = prevWord
        )
        if (matches.isEmpty()) return
        val best = matches.first()
        val needLeadingSpace = before.isNotEmpty() && !before.last().isWhitespace()
        val formatted = if (keyboardView?.getShiftState() != ShiftState.OFF) {
            best.replaceFirstChar { it.uppercaseChar() }
        } else {
            best
        }
        val inserted = (if (needLeadingSpace) " " else "") + formatted + " "
        ic.commitText(inserted, 1)
        prefs.recordPersonalWord(best)
        if (prevWord.isNotEmpty()) prefs.recordUserBigram(prevWord, best)
        lastCommittedSpaceFromSuggestion = true
        lastGlideCommitted = "$formatted "
        lastAutoOriginal = null
        lastAutoCorrected = null
        if (keyboardView?.getShiftState() == ShiftState.ONCE) {
            keyboardView?.setShiftState(ShiftState.OFF)
        }
        currentSuggestions = when (matches.size) {
            3 -> listOf(matches[1], matches[0], matches[2])
            else -> matches
        }
        renderSuggestionStrip()
        applyAutoCapIfNeeded()
    }

    override fun onShiftChanged(state: ShiftState) {
    }

    override fun onSpacebarDoubleTap() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        if (before.endsWith(" ") && before.length >= 2 && before[before.length - 2].isLetterOrDigit()) {
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            applyAutoCapIfNeeded()
            updateSuggestions()
        } else {
            ic.commitText(" ", 1)
        }
    }

    override fun onTactileEvent(kind: TactileFeedbackEngine.EventKind) {
        val view = keyboardView ?: return
        tactile.perform(view, kind, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
    }

    private fun applyAutoCapIfNeeded() {
        if (!settings.autoCapitalize) return
        if (keyboardView?.getShiftState() == ShiftState.LOCKED) return
        val before = currentInputConnection?.getTextBeforeCursor(32, 0)?.toString() ?: ""
        val shouldCap = before.isEmpty() ||
            before.endsWith("\n") ||
            Regex("[.!?]\\s+$").containsMatchIn(before)
        keyboardView?.setShiftState(if (shouldCap) ShiftState.ONCE else ShiftState.OFF)
    }

    private fun updateSuggestions() {
        val before = currentInputConnection?.getTextBeforeCursor(100, 0)?.toString() ?: ""
        val currentWord = extractCurrentWord(before)
        val priorTokens = before.dropLast(currentWord.length).trimEnd().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val previousWord = priorTokens.lastOrNull() ?: ""
        val twoWordsBack = if (priorTokens.size >= 2) priorTokens[priorTokens.size - 2] else ""
        currentSuggestions = predictor.suggest(
            currentWord = currentWord,
            previousWord = previousWord,
            twoWordsBack = twoWordsBack,
            personal = prefs.getPersonalWords(),
            userBigramNext = prefs.getUserBigramPredictions(previousWord)
        )
        renderSuggestionStrip()
    }

    private fun extractCurrentWord(before: String): String {
        var idx = before.length - 1
        while (idx >= 0 && (before[idx].isLetter() || before[idx] == '\'')) {
            idx--
        }
        return before.substring(idx + 1)
    }

    override fun onDestroy() {
        scope.cancel()
        tactile.release()
        super.onDestroy()
    }
}
