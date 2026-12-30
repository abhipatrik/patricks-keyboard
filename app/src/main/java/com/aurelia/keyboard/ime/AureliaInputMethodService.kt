package com.aurelia.keyboard.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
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
 * - Pure clean suggestion strip (blank when empty, one-tap clipboard paste chip when recently copied)
 * - Automatic dialer-style number/phone keypad & smart email (@, @gmail.com, .com) suggestions
 * - Full trigram/bigram prediction + auto-correct on Space
 * - Material You / System Adaptive theme support
 * - Smooth glide typing, 2D spacebar trackpad cursor, and hide-until-Shift bottom symbols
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
    private var clipboardOpen: Boolean = false
    private var activeEmojiCategory = 0
    private var currentSuggestions: List<String> = emptyList()
    private var activePasteChipText: String? = null
    private var isEmailField: Boolean = false
    private var isNumericField: Boolean = false
    private var isNoAutoCapField: Boolean = false
    private var recentClipText: String? = null
    private var recentClipTimestampMs: Long = 0L
    private var consumedClipText: String? = null

    private var clipboardManager: ClipboardManager? = null
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureCurrentClipboard(isFreshCopyEvent = true)
        if (clipboardOpen) {
            renderEmojiHost()
        } else {
            updateSuggestions()
        }
    }

    private var rootContainer: LinearLayout? = null
    private var stripContainer: LinearLayout? = null
    private var emojiHost: FrameLayout? = null
    private var keyboardView: AureliaKeyboardView? = null
    private var bottomSpacer: View? = null
    private var detectedBottomInsetPx: Int = 0
    private var detectedMandatoryBottomPx: Int = 0
    private var currentActionId: Int = EditorInfo.IME_ACTION_NONE
    private var shouldEnterInsertNewLine: Boolean = true
    private var lastCommittedSpaceFromSuggestion = false
    private var lastAutoOriginal: String? = null
    private var lastAutoCorrected: String? = null
    private var lastGlideCommitted: String? = null
    private var currentHostPackage: String = ""
    private var isCheckingUpdateInBg = false
    private var lastSuggestionSig: String? = null
    private var lastStripSig: String? = null
    private var isMovingCursor = false
    private var lastWindowShownMs = 0L
    private val luxuryEaseOut = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)

    private val dp: (Float) -> Int = { value ->
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()
    }

    private fun isWhatsAppHost(): Boolean =
        currentHostPackage == "com.whatsapp" || currentHostPackage == "com.whatsapp.w4b"

    private fun isChatOrPromptOrNotesApp(pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        return pkg in CHAT_PROMPT_NOTES_PACKAGES ||
            pkg.contains("whatsapp") ||
            pkg.contains("telegram") ||
            pkg.contains("messenger") ||
            pkg.contains("chatgpt") ||
            pkg.contains("claude") ||
            pkg.contains("perplexity") ||
            pkg.contains("notes")
    }

    private fun currentTopCornerRadiusPx(): Int =
        if (isWhatsAppHost()) 0 else dp(24f)

    private fun captureCurrentClipboard(isFreshCopyEvent: Boolean = false) {
        if (!settings.clipboardEnabled) return
        try {
            val clip = clipboardManager?.primaryClip ?: return
            if (clip.itemCount <= 0) return
            val text = clip.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: return
            if (text.isNotBlank()) {
                val isNew = text != recentClipText
                prefs.saveClipboardClip(text)
                if (isFreshCopyEvent || isNew) {
                    val clipDescTs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        clip.description?.timestamp ?: 0L
                    } else {
                        0L
                    }
                    recentClipText = text
                    recentClipTimestampMs = when {
                        isFreshCopyEvent -> System.currentTimeMillis()
                        clipDescTs > 0L -> clipDescTs
                        else -> System.currentTimeMillis()
                    }
                    if (isFreshCopyEvent || text != consumedClipText) {
                        consumedClipText = null
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun getFreshPasteClip(): String? {
        if (!settings.clipboardEnabled) return null
        val text = recentClipText ?: return null
        if (text.isBlank() || text == consumedClipText) return null
        val ageMs = System.currentTimeMillis() - recentClipTimestampMs
        return if (ageMs <= 15 * 60_000L) text else null
    }

    private fun hasActiveNetwork(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            cm.activeNetwork != null
        } catch (_: Throwable) {
            true
        }
    }

    private fun maybeCheckUpdateInBackground(force: Boolean = false) {
        if (isCheckingUpdateInBg || !hasActiveNetwork()) return
        val now = System.currentTimeMillis()
        val last = prefs.getLastUpdateCheckMs()
        // Battery-friendly 10-minute throttle while typing (JobScheduler handles idle checks)
        if (!force && now - last < 10 * 60 * 1000L) return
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

        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipListener)
        prefs.pruneClipboard(settings.clipboardRetentionMinutes)
        captureCurrentClipboard()

        scope.launch {
            prefs.settings.collectLatest { updated ->
                settings = updated
                theme = AureliaThemes.resolve(updated.themeId, this@AureliaInputMethodService)
                refreshVisuals()
            }
        }
        UpdateNotificationHelper.schedulePeriodicUpdateCheck(this)
        maybeCheckUpdateInBackground(force = true)
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        win.setFormat(PixelFormat.TRANSPARENT)
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        win.setWindowAnimations(R.style.AureliaImeWindowAnimation)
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
            val mandatory = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(maxOf(nav.left, cutout.left), 0, maxOf(nav.right, cutout.right), 0)
            detectedBottomInsetPx = nav.bottom
            detectedMandatoryBottomPx = mandatory.bottom
            updateBottomSpacer()
            v.post { updateBottomSpacer() }
            insets
        }

        refreshVisuals()
        updateSuggestions()
        root.post {
            syncNavigationBarStyle()
            updateBottomSpacer()
        }
        return root
    }

    override fun onWindowShown() {
        super.onWindowShown()
        rootContainer?.let { root ->
            ViewCompat.requestApplyInsets(root)
            ViewCompat.getRootWindowInsets(root)?.let { insets ->
                val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                val mandatory = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
                detectedBottomInsetPx = nav.bottom
                detectedMandatoryBottomPx = mandatory.bottom
            }
            root.post { updateBottomSpacer() }
        }
        updateBottomSpacer()
        syncNavigationBarStyle()
        playOpenEntranceAnimation()
    }

    override fun onWindowHidden() {
        rootContainer?.animate()?.cancel()
        keyboardView?.animate()?.cancel()
        stripContainer?.animate()?.cancel()
        rootContainer?.apply {
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
        }
        keyboardView?.apply { translationY = 0f; alpha = 1f }
        stripContainer?.apply { translationY = 0f; alpha = 1f }
        isMovingCursor = false
        super.onWindowHidden()
    }

    private fun playOpenEntranceAnimation() {
        val now = System.currentTimeMillis()
        if (now - lastWindowShownMs < 180L) return
        lastWindowShownMs = now

        val root = rootContainer ?: return
        val kb = keyboardView
        val strip = stripContainer

        val runAnim = {
            val h = root.height.toFloat()
            val sheetOffset = if (h > 0f) (h * 0.44f).coerceIn(dp(90f).toFloat(), dp(148f).toFloat()) else dp(115f).toFloat()

            root.animate().cancel()
            root.pivotX = root.width * 0.5f
            root.pivotY = if (h > 0f) h else dp(260f).toFloat()
            root.translationY = sheetOffset
            root.scaleX = 0.972f
            root.scaleY = 0.972f
            root.alpha = 0.48f
            root.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(390L)
                .setInterpolator(luxuryEaseOut)
                .start()

            if (kb != null && kb.visibility == View.VISIBLE) {
                kb.animate().cancel()
                kb.translationY = dp(24f).toFloat()
                kb.alpha = 0.72f
                kb.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setStartDelay(24L)
                    .setDuration(390L)
                    .setInterpolator(luxuryEaseOut)
                    .start()
            }
            if (strip != null && strip.visibility == View.VISIBLE) {
                strip.animate().cancel()
                strip.translationY = dp(18f).toFloat()
                strip.alpha = 0.0f
                strip.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setStartDelay(58L)
                    .setDuration(350L)
                    .setInterpolator(luxuryEaseOut)
                    .start()
            }
        }

        if (root.height > 0) {
            runAnim()
        } else {
            root.post { runAnim() }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        currentHostPackage = info?.packageName.orEmpty()
        theme = AureliaThemes.resolve(settings.themeId, this)
        emojiOpen = false
        clipboardOpen = false
        lastAutoOriginal = null
        lastAutoCorrected = null
        lastSuggestionSig = null
        lastStripSig = null
        prefs.pruneClipboard(settings.clipboardRetentionMinutes)
        captureCurrentClipboard()
        renderEmojiHost()
        maybeCheckUpdateInBackground()

        val inputType = info?.inputType ?: 0
        val imeOptions = info?.imeOptions ?: 0
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val isDecimal = (inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0
        val isMultiLineFlag = (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0 ||
            (inputType and InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0

        val targetMode = when (inputClass) {
            InputType.TYPE_CLASS_PHONE -> KeyboardMode.PHONE_PAD
            InputType.TYPE_CLASS_DATETIME -> KeyboardMode.NUMBER_PAD
            InputType.TYPE_CLASS_NUMBER -> if (isDecimal) KeyboardMode.DECIMAL_PAD else KeyboardMode.NUMBER_PAD
            else -> KeyboardMode.ALPHA
        }
        isNumericField = targetMode.isNumericPad()
        isEmailField = inputClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )
        isNoAutoCapField = isNumericField || isEmailField || (
            inputClass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_URI
                )
            )

        currentActionId = imeOptions and EditorInfo.IME_MASK_ACTION
        val isSearchOrGo = currentActionId == EditorInfo.IME_ACTION_SEARCH ||
            currentActionId == EditorInfo.IME_ACTION_GO
        val hasExplicitAction = currentActionId == EditorInfo.IME_ACTION_SEND ||
            currentActionId == EditorInfo.IME_ACTION_DONE ||
            currentActionId == EditorInfo.IME_ACTION_SEARCH ||
            currentActionId == EditorInfo.IME_ACTION_GO ||
            currentActionId == EditorInfo.IME_ACTION_NEXT ||
            currentActionId == EditorInfo.IME_ACTION_PREVIOUS

        // Intelligent Enter decision:
        // - Always execute action on numeric/email/password/URL and Search/Go fields (even inside chat apps)
        // - Always insert new line on multi-line fields, NO_ENTER_ACTION fields, or chat/AI-prompt/notes apps
        // - Otherwise (video watching, payment, single-line forms, etc.) perform the app's required action
        shouldEnterInsertNewLine = when {
            isNumericField || isEmailField || isNoAutoCapField -> false
            isSearchOrGo -> false
            noEnterAction || isMultiLineFlag -> true
            isChatOrPromptOrNotesApp(currentHostPackage) && currentActionId != EditorInfo.IME_ACTION_NEXT -> true
            hasExplicitAction -> false
            else -> true
        }

        val returnLabel = if (shouldEnterInsertNewLine) {
            "return"
        } else {
            when (currentActionId) {
                EditorInfo.IME_ACTION_SEND -> "send"
                EditorInfo.IME_ACTION_SEARCH -> "search"
                EditorInfo.IME_ACTION_GO -> "go"
                EditorInfo.IME_ACTION_NEXT -> "next"
                EditorInfo.IME_ACTION_DONE -> "done"
                else -> "return"
            }
        }
        keyboardView?.setReturnLabel(returnLabel)
        keyboardView?.setMode(targetMode)
        if (isNoAutoCapField) {
            keyboardView?.setShiftState(ShiftState.OFF)
        } else {
            applyAutoCapIfNeeded()
        }
        refreshVisuals()
        rootContainer?.let { ViewCompat.requestApplyInsets(it) }
        updateSuggestions()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (!isMovingCursor) {
            updateSuggestions()
        }
    }

    private fun getRealScreenHeightPx(): Int {
        return try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                wm.currentWindowMetrics.bounds.height()
            } else {
                val dm = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                wm?.defaultDisplay?.getRealMetrics(dm)
                if (dm.heightPixels > 0) dm.heightPixels else resources.displayMetrics.heightPixels
            }
        } catch (_: Throwable) {
            resources.displayMetrics.heightPixels
        }
    }

    /**
     * Reliably distinguishes Gesture Navigation (mode 2) from 3-Button / 2-Button Navigation (mode 0 / 1)
     * across stock Android, Samsung One UI, OnePlus OxygenOS, Xiaomi HyperOS/MIUI, Vivo, and Realme.
     */
    private fun isGestureNavigationMode(): Boolean {
        try {
            val resId = resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
            if (resId > 0) {
                val mode = resources.getInteger(resId)
                if (mode == 2) return true
                if (mode == 0 || mode == 1) return false
            }
        } catch (_: Throwable) {
        }
        try {
            val secureMode = Settings.Secure.getInt(contentResolver, "navigation_mode", -1)
            if (secureMode == 2) return true
            if (secureMode == 0 || secureMode == 1) return false
        } catch (_: Throwable) {
        }
        val navPx = detectedBottomInsetPx
        if (navPx >= dp(36f)) return false
        if (detectedMandatoryBottomPx > navPx + dp(6f)) return true
        return navPx in 1..dp(30f)
    }

    private fun computeBottomSpacerPx(): Int {
        val extraUserOffset = dp(settings.bottomOffsetDp)
        val isGesture = isGestureNavigationMode()
        val navPx = detectedBottomInsetPx.coerceAtMost(dp(56f))
        val root = rootContainer

        if (root == null || root.height <= 0 || !root.isAttachedToWindow) {
            // Safe first-open / first-install default before screen coordinates exist:
            // Gesture Nav gets comfortable initial thumb lift instead of hugging the bottom glass edge;
            // 3-Button Nav starts tight so it never flashes an oversized slab.
            val initialLift = if (isGesture) dp(18f) else dp(4f)
            return initialLift + extraUserOffset
        }

        val loc = IntArray(2)
        root.getLocationOnScreen(loc)
        val settledBottom = (loc[1] + root.height) - root.translationY.toInt()
        val screenH = getRealScreenHeightPx()
        val alreadyClearedBySystem = (screenH - settledBottom).coerceAtLeast(0)

        val autoLiftPx = if (isGesture) {
            if (alreadyClearedBySystem >= dp(26f)) {
                // OEM phone already places a gesture pill + switcher bar below the IME window (e.g. OnePlus)
                dp(4f)
            } else {
                // Flush-to-bottom Gesture Nav (first-install issue): keep ergonomic ~32dp total clearance from bottom glass
                val desiredTotalClearance = dp(32f)
                val neededAboveCleared = (desiredTotalClearance - alreadyClearedBySystem).coerceAtLeast(dp(10f))
                val realOverlap = (navPx - alreadyClearedBySystem).coerceAtLeast(0)
                maxOf(neededAboveCleared, realOverlap + dp(10f))
            }
        } else {
            // 3-Button / 2-Button Navigation:
            if (alreadyClearedBySystem >= dp(24f)) {
                // System already positioned the IME cleanly above the 3-button bar (e.g. Samsung)
                dp(4f)
            } else {
                // Edge-to-edge IME draws behind the 3-button bar — clear exact bar height + subtle cushion
                (navPx - alreadyClearedBySystem).coerceAtLeast(0) + dp(4f)
            }
        }
        return autoLiftPx + extraUserOffset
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
        lastStripSig = null
        renderSuggestionStrip()
        if (emojiOpen || clipboardOpen) renderEmojiHost()
    }

    private fun renderSuggestionStrip() {
        val strip = stripContainer ?: return
        val stripHeightDp = settings.suggestionStripHeightDp
        val pasteText = activePasteChipText
        val items = currentSuggestions.take(3)
        val sig = "${theme.id}|$stripHeightDp|${settings.showSuggestionStrip}|$isEmailField|${pasteText.orEmpty()}|${items.joinToString("\u0001")}"
        if (sig == lastStripSig) return
        lastStripSig = sig

        strip.removeAllViews()
        strip.visibility = if (settings.showSuggestionStrip) View.VISIBLE else View.GONE
        if (!settings.showSuggestionStrip) return

        val dividerHeightPx = dp((stripHeightDp * 0.52f).coerceIn(10f, 22f))
        val primarySp = (14.5f + (stripHeightDp - 34f) * 0.14f).coerceIn(11f, 17.5f)
        val secondarySp = (primarySp - 1.0f).coerceAtLeast(10.5f)

        if (!pasteText.isNullOrBlank()) {
            // Sleek one-tap paste chip centered inside the clean suggestion strip
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(4f), dp(14f), dp(4f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16f).toFloat()
                    setColor(theme.stripPillBg)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp((stripHeightDp - 6f).coerceIn(20f, 38f))
                ).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
                setOnClickListener {
                    currentInputConnection?.commitText(pasteText, 1)
                    consumedClipText = pasteText
                    activePasteChipText = null
                    keyboardView?.let { v ->
                        tactile.perform(v, TactileFeedbackEngine.EventKind.SUGGESTION, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
                    }
                    updateSuggestions()
                }
            }
            val icon = ImageView(this).apply {
                setImageResource(R.drawable.ic_copy)
                imageTintList = ColorStateList.valueOf(theme.accentStart)
                layoutParams = LinearLayout.LayoutParams(dp(14f), dp(14f)).apply {
                    rightMargin = dp(7f)
                }
            }
            val label = TextView(this).apply {
                text = pasteText.replace('\n', ' ')
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(240f)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, (primarySp - 1.0f).coerceIn(11f, 15.5f))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(theme.stripTextPrimary)
            }
            chip.addView(icon)
            chip.addView(label)

            strip.gravity = Gravity.CENTER
            strip.addView(chip)
            return
        }

        strip.gravity = Gravity.CENTER_VERTICAL
        if (items.isEmpty()) return // Pure blank strip when text box is blank!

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
                    if (isEmailField) commitEmailSuggestion(word) else commitSuggestion(word)
                }
            }
            strip.addView(tv)
        }
    }

    private fun formatRemainingTime(timestampMs: Long, retentionMinutes: Int, pinned: Boolean): String {
        if (pinned) return "Pinned"
        if (retentionMinutes <= 0) return "Saved"
        val remainMs = (timestampMs + retentionMinutes * 60_000L) - System.currentTimeMillis()
        if (remainMs <= 0L) return "Expiring"
        val remainMin = (remainMs / 60_000L).toInt().coerceAtLeast(1)
        return when {
            remainMin >= 1440 -> "${remainMin / 1440}d left"
            remainMin >= 60 -> "${remainMin / 60}h left"
            else -> "${remainMin}m left"
        }
    }

    private fun renderEmojiHost() {
        val host = emojiHost ?: return
        host.removeAllViews()
        if (!emojiOpen && !clipboardOpen) {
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
                dp(218f)
            )
            setBackgroundColor(theme.trayBottom)
        }

        // Top mode tab bar: Emoji categories + 📋 Clips (keeps suggestion strip 100% pure!)
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            setBackgroundColor(theme.trayTop)
        }
        EmojiCatalog.CATEGORIES.forEachIndexed { idx, cat ->
            val selected = emojiOpen && !clipboardOpen && idx == activeEmojiCategory
            tabs.addView(TextView(this).apply {
                text = cat.icon
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(if (selected) theme.stripTextPrimary else theme.stripTextSecondary)
                setPadding(dp(6f), dp(5f), dp(6f), dp(5f))
                background = if (selected) GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(theme.stripPillBg)
                } else null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    emojiOpen = true
                    clipboardOpen = false
                    activeEmojiCategory = idx
                    renderEmojiHost()
                }
            })
        }
        if (settings.clipboardEnabled) {
            val clipSelected = clipboardOpen
            tabs.addView(TextView(this).apply {
                text = "Clips"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (clipSelected) theme.stripTextPrimary else theme.stripTextSecondary)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = if (clipSelected) GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(theme.stripPillBg)
                } else null
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(4f), 0, 0, 0) }
                setOnClickListener {
                    clipboardOpen = true
                    emojiOpen = false
                    captureCurrentClipboard()
                    renderEmojiHost()
                }
            })
        }
        container.addView(tabs)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        if (clipboardOpen) {
            val listCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            }
            val clips = prefs.getClipboardItems()
            if (clips.isEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = if (settings.clipboardEnabled) "Copy any text to save it here.\nLong-press Emoji anytime to open Clipboard." else "Clipboard history is turned off in Settings."
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(theme.stripTextSecondary)
                    setPadding(dp(16f), dp(36f), dp(16f), dp(36f))
                })
            } else {
                for (item in clips) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12f), dp(9f), dp(8f), dp(9f))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(12f).toFloat()
                            setColor(theme.keyTop)
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(6f) }
                    }
                    val textCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener {
                            currentInputConnection?.commitText(item.text, 1)
                            keyboardView?.let { v ->
                                tactile.perform(v, TactileFeedbackEngine.EventKind.SUGGESTION, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
                            }
                            updateSuggestions()
                        }
                    }
                    textCol.addView(TextView(this).apply {
                        text = item.text
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTextColor(theme.keyText)
                    })
                    textCol.addView(TextView(this).apply {
                        text = formatRemainingTime(item.timestampMs, settings.clipboardRetentionMinutes, item.pinned)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTextColor(if (item.pinned) theme.accentStart else theme.keyHintText)
                        setPadding(0, dp(2f), 0, 0)
                    })
                    card.addView(textCol)

                    // Copy icon ONLY (no text) on the right side
                    card.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ic_copy)
                        imageTintList = ColorStateList.valueOf(theme.accentStart)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        contentDescription = "Copy"
                        layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f))
                        setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
                        setOnClickListener {
                            clipboardManager?.setPrimaryClip(ClipData.newPlainText("clip", item.text))
                            keyboardView?.let { v ->
                                tactile.perform(v, TactileFeedbackEngine.EventKind.TICK, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
                            }
                        }
                    })

                    // Pin / Unpin button
                    card.addView(TextView(this).apply {
                        text = if (item.pinned) "★" else "☆"
                        gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        setTextColor(if (item.pinned) theme.accentStart else theme.keyHintText)
                        setPadding(dp(8f), dp(4f), dp(6f), dp(4f))
                        setOnClickListener {
                            prefs.togglePinClip(item.text)
                            renderEmojiHost()
                        }
                    })
                    // Delete button
                    card.addView(TextView(this).apply {
                        text = "×"
                        gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                        setTextColor(theme.keyHintText)
                        setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
                        setOnClickListener {
                            prefs.deleteClipboardClip(item.text)
                            renderEmojiHost()
                        }
                    })
                    listCol.addView(card)
                }
            }
            scroll.addView(listCol)
        } else {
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
        }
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
                clipboardOpen = false
                renderEmojiHost()
            }
        })
        if (clipboardOpen) {
            footer.addView(TextView(this).apply {
                text = "Clear"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(theme.modText)
                setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8f).toFloat()
                    setColor(theme.modTop)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(8f) }
                setOnClickListener {
                    prefs.clearClipboard(keepPinned = true)
                    renderEmojiHost()
                }
            })
        }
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

    private fun recordContextPhrase(priorTokens: List<String>, word: String) {
        if (word.contains(' ') || word.length < 2) return
        prefs.recordPersonalWord(word)
        val prev1 = priorTokens.lastOrNull() ?: ""
        val prev2 = if (priorTokens.size >= 2) priorTokens[priorTokens.size - 2] else ""
        if (prev1.isNotEmpty()) prefs.recordUserBigram(prev1, word)
        if (prev2.isNotEmpty() && prev1.isNotEmpty()) prefs.recordUserTrigram(prev2, prev1, word)
    }

    private fun commitSuggestion(word: String) {
        val ic = currentInputConnection ?: return
        val glideWord = lastGlideCommitted
        lastGlideCommitted = null
        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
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
        val priorTokens = baseBefore.trimEnd().split(Regex("\\s+")).filter { it.isNotEmpty() }
        ic.commitText("$word ", 1)
        recordContextPhrase(priorTokens, word)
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
            val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
            val finished = extractCurrentWord(before)
            val priorTokens = before.dropLast(finished.length).trimEnd().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val prevWord = priorTokens.lastOrNull() ?: ""
            val prev2Word = if (priorTokens.size >= 2) priorTokens[priorTokens.size - 2] else ""
            if (!isNoAutoCapField && settings.autoCorrectOnSpace && finished.isNotEmpty()) {
                val fixed = predictor.autoCorrectionFor(
                    word = finished,
                    personal = prefs.getPersonalWords(),
                    previousWord = prevWord,
                    twoWordsBack = prev2Word,
                    userBigramNext = prefs.getUserBigramPredictions(prevWord),
                    userTrigramNext = prefs.getUserTrigramPredictions(prev2Word, prevWord)
                )
                if (fixed != null && fixed != finished) {
                    ic.deleteSurroundingText(finished.length, 0)
                    ic.commitText("$fixed ", 1)
                    recordContextPhrase(priorTokens, fixed)
                    lastAutoOriginal = finished
                    lastAutoCorrected = "$fixed "
                    applyAutoCapIfNeeded()
                    updateSuggestions()
                    return
                }
            }
            if (finished.length >= 2) {
                recordContextPhrase(priorTokens, finished)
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

        // Smart Undo Auto-Correct on immediate Backspace!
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

        if (shouldEnterInsertNewLine) {
            // Smooth newline in chat, AI prompt, notes, and multi-line fields — never hides keyboard!
            ic.commitText("\n", 1)
            applyAutoCapIfNeeded()
            updateSuggestions()
            return
        }

        when (currentActionId) {
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_DONE -> {
                if (!ic.performEditorAction(currentActionId)) {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
                requestHideSelf(0)
                return
            }
            EditorInfo.IME_ACTION_NEXT,
            EditorInfo.IME_ACTION_PREVIOUS -> {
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
        clipboardOpen = false
        emojiOpen = !emojiOpen
        renderEmojiHost()
    }

    override fun onClipboardPanelRequested() {
        if (!settings.clipboardEnabled) return
        emojiOpen = false
        clipboardOpen = !clipboardOpen
        if (clipboardOpen) {
            prefs.pruneClipboard(settings.clipboardRetentionMinutes)
            captureCurrentClipboard()
        }
        renderEmojiHost()
    }

    override fun onMoveCursor(steps: Int) {
        val ic = currentInputConnection ?: return
        lastAutoOriginal = null
        lastAutoCorrected = null
        if (settings.smoothCursorMovement) {
            val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
            if (extracted != null) {
                val newPos = (extracted.selectionEnd + steps).coerceIn(0, extracted.text.length)
                ic.setSelection(newPos, newPos)
                return
            }
        }
        val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(kotlin.math.abs(steps)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    override fun onMoveCursorVertical(rows: Int) {
        val ic = currentInputConnection ?: return
        lastAutoOriginal = null
        lastAutoCorrected = null
        val keyCode = if (rows > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        repeat(kotlin.math.abs(rows)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    override fun onGlideWord(
        trail: List<PointF>,
        keyCenters: Map<String, PointF>,
        keyUnitWidth: Float
    ) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        val priorTokens = before.trimEnd().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val prevWord = priorTokens.lastOrNull() ?: ""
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
        recordContextPhrase(priorTokens, best)
        lastCommittedSpaceFromSuggestion = true
        lastGlideCommitted = "$formatted "
        lastAutoOriginal = null
        lastAutoCorrected = null
        if (keyboardView?.getShiftState() == ShiftState.ONCE) {
            keyboardView?.setShiftState(ShiftState.OFF)
        }
        activePasteChipText = null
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
        if (isNoAutoCapField) {
            if (keyboardView?.getShiftState() != ShiftState.LOCKED) {
                keyboardView?.setShiftState(ShiftState.OFF)
            }
            return
        }
        if (!settings.autoCapitalize) return
        if (keyboardView?.getShiftState() == ShiftState.LOCKED) return
        val before = currentInputConnection?.getTextBeforeCursor(32, 0)?.toString() ?: ""
        val shouldCap = before.isEmpty() ||
            before.endsWith("\n") ||
            Regex("[.!?]\\s+$").containsMatchIn(before)
        keyboardView?.setShiftState(if (shouldCap) ShiftState.ONCE else ShiftState.OFF)
    }

    private fun buildEmailSuggestions(before: String): List<String> {
        val token = before.substringAfterLast(' ').substringAfterLast('\n').trim()
        val atIdx = token.indexOf('@')
        if (atIdx < 0) {
            return listOf("@", "@gmail.com", ".com")
        }
        val domainPart = token.substring(atIdx + 1).lowercase()
        val domains = listOf(
            "gmail.com", "yahoo.com", "outlook.com",
            "icloud.com", "hotmail.com", "proton.me",
            "rediffmail.com", "live.com", "zoho.com"
        )
        if (domainPart.isEmpty()) {
            return listOf("gmail.com", "yahoo.com", "outlook.com")
        }
        val matches = domains.filter { it.startsWith(domainPart) && it != domainPart }
        if (matches.isNotEmpty()) {
            return matches.take(3)
        }
        if (!domainPart.contains('.')) {
            return listOf(".com", ".in", ".co.in")
        }
        return emptyList()
    }

    private fun commitEmailSuggestion(item: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        val token = before.substringAfterLast(' ').substringAfterLast('\n')
        val atIdx = token.indexOf('@')
        when {
            atIdx >= 0 && !item.startsWith("@") && !item.startsWith(".") -> {
                val partialDomainLen = token.length - atIdx - 1
                if (partialDomainLen > 0) {
                    ic.deleteSurroundingText(partialDomainLen, 0)
                }
                ic.commitText(item, 1)
            }
            else -> ic.commitText(item, 1)
        }
        keyboardView?.let { v ->
            tactile.perform(v, TactileFeedbackEngine.EventKind.SUGGESTION, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
        }
        updateSuggestions()
    }

    private fun updateSuggestions() {
        val before = currentInputConnection?.getTextBeforeCursor(120, 0)?.toString() ?: ""
        val freshClip = getFreshPasteClip()
        val sugSig = "$isNumericField|$isEmailField|${settings.smartPredictions}|${freshClip.orEmpty()}|$before"
        if (sugSig == lastSuggestionSig) return
        lastSuggestionSig = sugSig

        // 1. Numeric / Phone / Decimal keypad: blank strip, or one-tap paste chip if blank & recently copied
        if (isNumericField) {
            activePasteChipText = if (before.isBlank()) freshClip else null
            currentSuggestions = emptyList()
            renderSuggestionStrip()
            return
        }

        // 2. Email fields: offer one-tap email paste if copied, otherwise smart @ / @gmail.com / .com helpers
        if (isEmailField) {
            if (before.isBlank() && freshClip != null && freshClip.contains('@') && !freshClip.contains(' ')) {
                activePasteChipText = freshClip
                currentSuggestions = emptyList()
            } else {
                activePasteChipText = null
                currentSuggestions = buildEmailSuggestions(before)
            }
            renderSuggestionStrip()
            return
        }

        // 3. Blank text box: keep one-tap clipboard paste chip when freshly copied, otherwise show smart starter suggestions!
        if (before.isBlank()) {
            if (freshClip != null) {
                activePasteChipText = freshClip
                currentSuggestions = emptyList()
            } else {
                activePasteChipText = null
                currentSuggestions = if (settings.smartPredictions) listOf("The", "I", "How") else emptyList()
            }
            renderSuggestionStrip()
            return
        }

        activePasteChipText = null
        val currentWord = extractCurrentWord(before)
        if (!settings.smartPredictions) {
            currentSuggestions = if (currentWord.isNotEmpty()) listOf(currentWord) else emptyList()
            renderSuggestionStrip()
            return
        }

        val priorTokens = before.dropLast(currentWord.length).trimEnd().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val previousWord = priorTokens.lastOrNull() ?: ""
        val twoWordsBack = if (priorTokens.size >= 2) priorTokens[priorTokens.size - 2] else ""
        currentSuggestions = predictor.suggest(
            currentWord = currentWord,
            previousWord = previousWord,
            twoWordsBack = twoWordsBack,
            personal = prefs.getPersonalWords(),
            userBigramNext = prefs.getUserBigramPredictions(previousWord),
            userTrigramNext = prefs.getUserTrigramPredictions(twoWordsBack, previousWord)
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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val resolved = AureliaThemes.resolve(settings.themeId, this)
        if (resolved != theme) {
            theme = resolved
            refreshVisuals()
        }
    }

    override fun onDestroy() {
        try {
            clipboardManager?.removePrimaryClipChangedListener(clipListener)
        } catch (_: Throwable) {
        }
        scope.cancel()
        tactile.release()
        super.onDestroy()
    }

    companion object {
        private val CHAT_PROMPT_NOTES_PACKAGES: Set<String> = hashSetOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.telegram.plus",
            "com.radolyn.ayugram",
            "org.thoughtcrime.securesms",
            "com.snapchat.android",
            "com.discord",
            "com.Slack",
            "com.microsoft.teams",
            "com.facebook.orca",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.google.android.gm",
            "com.microsoft.office.outlook",
            "com.openai.chatgpt",
            "com.google.android.apps.bard",
            "com.anthropic.claude",
            "ai.perplexity.app.android",
            "com.microsoft.copilot",
            "com.deepseek.chat",
            "ai.x.grok",
            "com.quora.poe",
            "com.google.android.keep",
            "com.samsung.android.app.notes",
            "notion.id",
            "md.obsidian",
            "com.microsoft.office.onenote",
            "com.evernote"
        )
    }
}

