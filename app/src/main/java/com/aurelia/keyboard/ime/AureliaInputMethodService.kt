package com.aurelia.keyboard.ime

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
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
import com.aurelia.keyboard.data.AureliaPreferences
import com.aurelia.keyboard.data.AureliaSettings
import com.aurelia.keyboard.intelligence.EmojiCatalog
import com.aurelia.keyboard.intelligence.GlideEngine
import com.aurelia.keyboard.intelligence.PredictionEngine
import com.aurelia.keyboard.theme.AureliaThemeSpec
import com.aurelia.keyboard.theme.AureliaThemes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Patrick's Keyboard IME with:
 * - Unclipped FrameLayout + KeyPopupOverlayView so Row 1 (q–p) popups float cleanly over the suggestion bar!
 * - Floating Liquid Glass capsule suggestion bar matching reference Image 1
 * - Adaptive Android 15 bottom nav-bar insets
 * - Real bundled iOS 10 OGG SoundPool audio & crisp LRA haptics
 */
class AureliaInputMethodService : InputMethodService(), AureliaKeyboardView.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefs: AureliaPreferences
    private lateinit var tactile: TactileFeedbackEngine
    private val predictor = PredictionEngine()
    private val glideEngine = GlideEngine(predictor)

    private var theme: AureliaThemeSpec = AureliaThemes.SYSTEM_ADAPTIVE
    private var settings: AureliaSettings = AureliaSettings()
    private var emojiOpen: Boolean = false
    private var activeEmojiCategory = 0
    private var currentSuggestions: List<String> = listOf("The", "I", "How")

    private var overlayRoot: FrameLayout? = null
    private var contentColumn: LinearLayout? = null
    private var stripContainer: LinearLayout? = null
    private var stripPill: LinearLayout? = null
    private var emojiHost: FrameLayout? = null
    private var keyboardView: AureliaKeyboardView? = null
    private var popupOverlay: KeyPopupOverlayView? = null
    private var bottomSpacer: View? = null
    private var detectedBottomInsetPx: Int = 0
    private var currentActionId: Int = EditorInfo.IME_ACTION_NONE
    private var lastCommittedSpaceFromSuggestion = false
    private var lastAutoOriginal: String? = null
    private var lastAutoCorrected: String? = null

    private val dp: (Float) -> Int = { value ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()
    }

    override fun onCreate() {
        super.onCreate()
        prefs = AureliaPreferences.getInstance(this)
        tactile = TactileFeedbackEngine(this)
        settings = prefs.current()
        theme = AureliaThemes.resolve(settings.themeId, this)

        scope.launch {
            prefs.settings.collectLatest { updated ->
                settings = updated
                theme = AureliaThemes.resolve(updated.themeId, this@AureliaInputMethodService)
                refreshVisuals()
            }
        }
    }

    override fun onCreateInputView(): View {
        // Custom FrameLayout measures STRICTLY to contentColumn (strip + keyboard + bottomSpacer)
        // so KeyPopupOverlayView NEVER stretches the IME window to full screen height!
        val frame = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val content = if (childCount > 0) getChildAt(0) else null
                if (content == null) {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    return
                }
                val totalW = MeasureSpec.getSize(widthMeasureSpec)
                val innerW = (totalW - paddingLeft - paddingRight).coerceAtLeast(0)
                val wSpec = MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY)
                content.measure(wSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                val h = content.measuredHeight
                setMeasuredDimension(totalW, h + paddingTop + paddingBottom)
                for (i in 1 until childCount) {
                    getChildAt(i).measure(
                        MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
                    )
                }
            }
        }.apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        overlayRoot = frame

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        contentColumn = root

        // Top headroom + floating Liquid Glass suggestion capsule (matches Image 1!)
        val stripWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52f)
            )
            setPadding(dp(10f), dp(8f), dp(10f), dp(6f))
        }
        stripContainer = stripWrap

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        }
        stripPill = pill
        stripWrap.addView(pill)
        root.addView(stripWrap)

        // Expandable Emoji panel (opens from bottom emoji key)
        val eHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            visibility = View.GONE
        }
        emojiHost = eHost
        root.addView(eHost)

        // Liquid Glass Keyboard Canvas (delegates popups to overlay so Row 1 NEVER clips!)
        val kb = AureliaKeyboardView(this).apply {
            listener = this@AureliaInputMethodService
            useExternalPopupOverlay = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        keyboardView = kb
        root.addView(kb)

        // Adaptive bottom chin spacer clearing Android 15 nav bar / gesture pill / dismiss chevron
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                computeBottomSpacerPx()
            )
        }
        bottomSpacer = spacer
        root.addView(spacer)

        frame.addView(root)

        // Dedicated unclipped popup layer sized EXACTLY to contentColumn!
        val overlay = KeyPopupOverlayView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        popupOverlay = overlay
        frame.addView(overlay)

        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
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
        return frame
    }

    override fun onWindowShown() {
        super.onWindowShown()
        overlayRoot?.let { root ->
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
        theme = AureliaThemes.resolve(settings.themeId, this)
        emojiOpen = false
        lastAutoOriginal = null
        lastAutoCorrected = null
        popupOverlay?.hide(immediate = true)
        renderEmojiHost()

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
        overlayRoot?.let { ViewCompat.requestApplyInsets(it) }
        updateSuggestions()
    }

    private fun computeBottomSpacerPx(): Int {
        val maxAuto = dp(68f)
        val systemInset = when {
            detectedBottomInsetPx > 0 -> (detectedBottomInsetPx + dp(6f)).coerceAtMost(maxAuto)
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
        val root = overlayRoot ?: return
        @Suppress("DEPRECATION")
        win.navigationBarColor = theme.trayBottom
        WindowInsetsControllerCompat(win, root).isAppearanceLightNavigationBars = theme.isLight
    }

    private fun refreshVisuals() {
        contentColumn?.setBackgroundColor(theme.trayTop)
        popupOverlay?.setTheme(theme)
        // Always keep suggestion strip space when strip is enabled; when hidden keep subtle 12dp top room for Row 1 popup!
        stripContainer?.apply {
            setBackgroundColor(theme.trayTop)
            if (settings.showSuggestionStrip) {
                layoutParams = layoutParams.apply { height = dp(52f) }
                stripPill?.visibility = View.VISIBLE
            } else {
                // Keep clean subtle top headroom so Row 1 popup still floats clearly!
                layoutParams = layoutParams.apply { height = dp(10f) }
                stripPill?.visibility = View.GONE
            }
        }
        // Floating Liquid Glass capsule styling (exact Image 1!)
        stripPill?.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                blendColor(theme.keyTop, if (theme.isLight) 0xFFFFFFFF.toInt() else 0xFFFFFFFF.toInt(), if (theme.isLight) 0.25f else 0.08f),
                blendColor(theme.modTop, 0xFF000000.toInt(), if (theme.isLight) 0.02f else 0.12f)
            )
        ).apply {
            cornerRadius = dp(999f).toFloat()
            setStroke(
                dp(1f),
                if (theme.isLight) 0xCCFFFFFF.toInt() else 0x38FFFFFF
            )
        }
        keyboardView?.applyConfig(theme, settings)
        updateBottomSpacer()
        syncNavigationBarStyle()
        renderSuggestionStrip()
        if (emojiOpen) renderEmojiHost()
    }

    private fun renderSuggestionStrip() {
        val pill = stripPill ?: return
        pill.removeAllViews()
        if (!settings.showSuggestionStrip) return

        val items = currentSuggestions.take(3)
        items.forEachIndexed { idx, word ->
            val isCenterPrimary = idx == 1 || items.size == 1
            val tv = TextView(this).apply {
                text = word
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCenterPrimary) 14.5f else 13.5f)
                typeface = Typeface.create(
                    if (isCenterPrimary) "sans-serif-medium" else "sans-serif",
                    Typeface.NORMAL
                )
                setTextColor(if (isCenterPrimary) theme.stripTextPrimary else theme.stripTextSecondary)
                // Inner Liquid Glass active pill on center primary suggestion (exact Image 1!)
                background = if (isCenterPrimary) {
                    GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            blendColor(theme.keyTop, 0xFFFFFFFF.toInt(), if (theme.isLight) 0.5f else 0.18f),
                            blendColor(theme.keyTop, 0xFFFFFFFF.toInt(), if (theme.isLight) 0.18f else 0.05f)
                        )
                    ).apply {
                        cornerRadius = dp(999f).toFloat()
                        setStroke(dp(0.8f), if (theme.isLight) 0xFFFFFFFF.toInt() else 0x42FFFFFF)
                    }
                } else null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    setMargins(dp(2f), 0, dp(2f), 0)
                }
                setOnClickListener { commitSuggestion(word) }
            }
            pill.addView(tv)
        }
    }

    override fun onPopupShown(label: String, keyRect: RectF) {
        val kb = keyboardView ?: return
        val overlay = popupOverlay ?: return
        val kbLoc = IntArray(2)
        val ovLoc = IntArray(2)
        kb.getLocationInWindow(kbLoc)
        overlay.getLocationInWindow(ovLoc)
        val offsetX = (kbLoc[0] - ovLoc[0]).toFloat()
        val offsetY = (kbLoc[1] - ovLoc[1]).toFloat()
        overlay.show(label, RectF(keyRect.left + offsetX, keyRect.top + offsetY, keyRect.right + offsetX, keyRect.bottom + offsetY))
    }

    override fun onPopupHidden(immediate: Boolean) {
        popupOverlay?.hide(immediate)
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
        popupOverlay?.hide(immediate = true)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(206f))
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
                    cornerRadius = dp(999f).toFloat()
                    setColor(theme.keyTop)
                    setStroke(dp(1f), if (theme.isLight) 0xCCFFFFFF.toInt() else 0x33FFFFFF)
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
                        tactile.perform(v, TactileFeedbackEngine.EventKind.KEY, settings.hapticLevel, settings.keySoundEnabled)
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
                cornerRadius = dp(999f).toFloat()
                setColor(theme.modTop)
                setStroke(dp(1f), if (theme.isLight) 0xCCFFFFFF.toInt() else 0x33FFFFFF)
            }
            setOnClickListener {
                emojiOpen = false
                renderEmojiHost()
            }
        })
        footer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        footer.addView(TextView(this).apply {
            text = "⌫"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(theme.modText)
            setPadding(dp(18f), dp(5f), dp(18f), dp(5f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(theme.modTop)
                setStroke(dp(1f), if (theme.isLight) 0xCCFFFFFF.toInt() else 0x33FFFFFF)
            }
            setOnClickListener { onBackspace() }
        })
        container.addView(footer)
        host.addView(container)
    }

    private fun commitSuggestion(word: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: ""
        val currentToken = extractCurrentWord(before)
        if (currentToken.isNotEmpty()) ic.deleteSurroundingText(currentToken.length, 0)
        ic.commitText("$word ", 1)
        prefs.recordPersonalWord(word)
        lastCommittedSpaceFromSuggestion = true
        lastAutoOriginal = null
        lastAutoCorrected = null
        keyboardView?.let { v ->
            tactile.perform(v, TactileFeedbackEngine.EventKind.SUGGESTION, settings.hapticLevel, settings.keySoundEnabled)
        }
        applyAutoCapIfNeeded()
        updateSuggestions()
    }

    override fun onKeyOutput(text: String) {
        val ic = currentInputConnection ?: return
        if (lastCommittedSpaceFromSuggestion && text in listOf(".", ",", "!", "?", ";", ":")) {
            ic.deleteSurroundingText(1, 0)
        }
        lastCommittedSpaceFromSuggestion = false

        if (text == " ") {
            val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: ""
            val finished = extractCurrentWord(before)
            if (settings.autoCorrectOnSpace && finished.isNotEmpty()) {
                val fixed = predictor.autoCorrectionFor(finished, prefs.getPersonalWords())
                if (fixed != null && fixed != finished) {
                    ic.deleteSurroundingText(finished.length, 0)
                    ic.commitText("$fixed ", 1)
                    prefs.recordPersonalWord(fixed)
                    lastAutoOriginal = finished
                    lastAutoCorrected = "$fixed "
                    applyAutoCapIfNeeded()
                    updateSuggestions()
                    return
                }
            }
            if (finished.length >= 2) prefs.recordPersonalWord(finished)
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
        if (!selected.isNullOrEmpty()) ic.commitText("", 1) else ic.deleteSurroundingText(1, 0)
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

    override fun onGlideWord(trail: List<PointF>, keyCenters: Map<String, PointF>, keyUnitWidth: Float) {
        val matches = glideEngine.matchGlide(trail, keyCenters, keyUnitWidth, prefs.getPersonalWords())
        if (matches.isEmpty()) return
        val ic = currentInputConnection ?: return
        val best = matches.first()
        val before = ic.getTextBeforeCursor(4, 0)?.toString() ?: ""
        val needLeadingSpace = before.isNotEmpty() && !before.last().isWhitespace()
        val formatted = if (keyboardView?.getShiftState() != ShiftState.OFF) {
            best.replaceFirstChar { it.uppercaseChar() }
        } else best
        ic.commitText((if (needLeadingSpace) " " else "") + formatted + " ", 1)
        prefs.recordPersonalWord(best)
        lastCommittedSpaceFromSuggestion = true
        lastAutoOriginal = null
        lastAutoCorrected = null
        if (keyboardView?.getShiftState() == ShiftState.ONCE) keyboardView?.setShiftState(ShiftState.OFF)
        currentSuggestions = if (matches.size == 3) listOf(matches[1], matches[0], matches[2]) else matches
        renderSuggestionStrip()
        applyAutoCapIfNeeded()
    }

    override fun onShiftChanged(state: ShiftState) {}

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
        tactile.perform(view, kind, settings.hapticLevel, settings.keySoundEnabled)
    }

    private fun applyAutoCapIfNeeded() {
        if (!settings.autoCapitalize) return
        if (keyboardView?.getShiftState() == ShiftState.LOCKED) return
        val before = currentInputConnection?.getTextBeforeCursor(32, 0)?.toString() ?: ""
        val shouldCap = before.isEmpty() || before.endsWith("\n") || Regex("[.!?]\\s+$").containsMatchIn(before)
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
            personal = prefs.getPersonalWords()
        )
        renderSuggestionStrip()
    }

    private fun extractCurrentWord(before: String): String {
        var idx = before.length - 1
        while (idx >= 0 && (before[idx].isLetter() || before[idx] == '\'')) idx--
        return before.substring(idx + 1)
    }

    private fun blendColor(c1: Int, c2: Int, t: Float): Int {
        val inv = 1f - t
        val r = (((c1 shr 16) and 0xFF) * inv + ((c2 shr 16) and 0xFF) * t).toInt()
        val g = (((c1 shr 8) and 0xFF) * inv + ((c2 shr 8) and 0xFF) * t).toInt()
        val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    override fun onDestroy() {
        scope.cancel()
        tactile.release()
        super.onDestroy()
    }
}
