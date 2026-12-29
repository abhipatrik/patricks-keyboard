package com.aurelia.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.PopupWindow
import com.aurelia.keyboard.data.AureliaSettings
import com.aurelia.keyboard.theme.AureliaThemeSpec
import com.aurelia.keyboard.theme.AureliaThemes
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * High-precision flat minimalist keyboard canvas featuring:
 * - True FIFO multi-touch fast typing (prevents swapped/dropped/wrong neighbor keys!)
 * - Smart Glide guard (never triggers accidentally during two-thumb typing)
 * - Pure flat matte finish (zero 3D bevels, zero top lines, zero corner hint symbols)
 * - Smooth auto-hiding flat key press popup
 * - Independent comma, emoji, and full stop toggles (with optional reveal-on-Shift)
 */
class AureliaKeyboardView(context: Context) : View(context) {

    interface Listener {
        fun onKeyOutput(text: String)
        fun onBackspace()
        fun onBackspaceWord()
        fun onReturn()
        fun onEmojiPanelRequested()
        fun onMoveCursor(steps: Int)
        fun onGlideWord(trail: List<PointF>, keyCenters: Map<String, PointF>, keyUnitWidth: Float)
        fun onShiftChanged(state: ShiftState)
        fun onSpacebarDoubleTap()
        fun onTactileEvent(kind: TactileFeedbackEngine.EventKind)
    }

    var listener: Listener? = null

    private var theme: AureliaThemeSpec = AureliaThemes.SYSTEM_ADAPTIVE
    private var settings: AureliaSettings = AureliaSettings()
    private var mode: KeyboardMode = KeyboardMode.ALPHA
    private var shiftState: ShiftState = ShiftState.OFF
    private var returnLabel: String = "return"

    private var rows: List<List<KeyModel>> = emptyList()
    private val keyCenters = mutableMapOf<String, PointF>()
    private var keyUnitWidth: Float = 90f

    // Visual animation states
    private val pressProgress = mutableMapOf<String, Float>()
    private var lastFrameTime = 0L

    // Per-pointer FIFO fast-typing tracker (fixes swapped/wrong/dropped taps!)
    private val pointerKeys = LinkedHashMap<Int, KeyModel>()
    private val committedPointers = HashSet<Int>()
    private var primaryPointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var lastTapSpaceTime = 0L
    private var lastTapShiftTime = 0L

    // Popup state (unclipped floating PopupWindow, stays visible until finger lifts)
    private var popupKey: KeyModel? = null
    private var popupAlpha = 0f
    private var popupDownTime = 0L
    private var popupWindow: PopupWindow? = null
    private var popupBubbleView: KeyPopupBubbleView? = null
    private val windowLocation = IntArray(2)

    // Spacebar trackpad state
    private var isTrackpadActive = false
    private var trackpadLastX = 0f
    private var trackpadAccumulator = 0f
    private var trackpadFade = 0f

    // Glide typing trail
    private data class TrailPoint(val x: Float, val y: Float, val timeMs: Long)
    private val glideTrail = mutableListOf<TrailPoint>()
    private var isGliding = false

    private val handler = Handler(Looper.getMainLooper())
    private var backspaceRepeatCount = 0

    private val popupDismissRunnable = Runnable {
        dismissPopupImmediate()
    }

    private val spaceTrackpadRunnable = Runnable {
        val k = pointerKeys[primaryPointerId] ?: return@Runnable
        if (k.kind == KeyKind.SPACE && settings.enableSpaceTrackpad && !committedPointers.contains(primaryPointerId)) {
            isTrackpadActive = true
            trackpadLastX = downX
            trackpadAccumulator = 0f
            dismissPopupImmediate()
            listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
            invalidate()
        }
    }

    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            val k = pointerKeys[primaryPointerId]
            if (k?.kind == KeyKind.BACKSPACE) {
                backspaceRepeatCount++
                if (backspaceRepeatCount >= 8) {
                    listener?.onBackspaceWord()
                } else {
                    listener?.onBackspace()
                }
                listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                handler.postDelayed(this, if (backspaceRepeatCount >= 8) 95L else 55L)
            }
        }
    }

    private val density = resources.displayMetrics.density
    private val dp: (Float) -> Float = { it * density }

    private val trayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val modTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val popupFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val popupShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackpadOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tempRect = RectF()
    private val tempPath = Path()

    init {
        isClickable = true
        isFocusable = false
        setLayerType(LAYER_TYPE_HARDWARE, null)
        rebuildLayout()
    }

    fun applyConfig(theme: AureliaThemeSpec, settings: AureliaSettings) {
        this.theme = theme
        this.settings = settings
        if (!settings.showKeyPopup) {
            dismissPopupImmediate()
        } else {
            popupBubbleView?.invalidate()
        }
        rebuildLayout()
        requestLayout()
        invalidate()
    }

    fun setShiftState(state: ShiftState) {
        if (this.shiftState != state) {
            this.shiftState = state
            rebuildLayout()
            invalidate()
        }
    }

    fun getShiftState(): ShiftState = shiftState

    fun setMode(newMode: KeyboardMode) {
        if (this.mode != newMode) {
            this.mode = newMode
            rebuildLayout()
            invalidate()
        }
    }

    fun setReturnLabel(label: String) {
        if (this.returnLabel != label) {
            this.returnLabel = label
            rebuildLayout()
            invalidate()
        }
    }

    private fun rebuildLayout() {
        rows = KeyboardLayouts.buildRows(
            mode = mode,
            includeNumberRow = settings.showNumberRow,
            shiftState = shiftState,
            returnLabel = returnLabel,
            showCommaKey = settings.showCommaKey,
            showEmojiKey = settings.showEmojiKey,
            showPeriodKey = settings.showPeriodKey,
            revealHiddenOnShift = settings.revealHiddenOnShift
        )
        if (width > 0 && height > 0) {
            computeBounds(width.toFloat(), height.toFloat())
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val baseRowHeight = dp(39.0f) * settings.keyHeightScale
        val rowCount = if (settings.showNumberRow && mode == KeyboardMode.ALPHA) 5 else 4
        val topPad = dp(4.5f)
        val bottomPad = dp(4.5f)
        val rowGap = dp(5.5f)
        val desiredHeight = (topPad + bottomPad + rowCount * baseRowHeight + (rowCount - 1) * rowGap).toInt()
        setMeasuredDimension(width, desiredHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeBounds(w.toFloat(), h.toFloat())
    }

    private fun computeBounds(totalWidth: Float, totalHeight: Float) {
        if (rows.isEmpty() || totalWidth <= 0f || totalHeight <= 0f) return
        keyCenters.clear()

        val sidePad = dp(4.0f)
        val topPad = dp(4.5f)
        val bottomPad = dp(4.5f)
        val rowGap = dp(5.5f)
        val hGap = dp(4.5f)
        val innerW = totalWidth - sidePad * 2f
        val innerH = totalHeight - topPad - bottomPad
        val rowCount = rows.size
        val rowH = (innerH - (rowCount - 1) * rowGap) / rowCount

        keyUnitWidth = innerW / 10f

        rows.forEachIndexed { rIdx, row ->
            val y = topPad + rIdx * (rowH + rowGap)
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()

            // Authentic iOS home-row inset ONLY for the 9-letter row (asdfghjkl),
            // NOT shift+zxcvbnm+backspace (which also has row.size == 9)
            val extraRowInset = if (mode == KeyboardMode.ALPHA && row.size == 9 && row.all { it.kind == KeyKind.LETTER }) {
                innerW * 0.048f
            } else {
                0f
            }
            val usableW = innerW - extraRowInset * 2f
            var curX = sidePad + extraRowInset

            row.forEach { key ->
                val kw = usableW * (key.weight / totalWeight)
                // Clean non-overlapping touch hit-box per key
                key.bounds.set(curX, y - rowGap * 0.48f, curX + kw, y + rowH + rowGap * 0.48f)
                key.drawRect.set(curX + hGap * 0.5f, y, curX + kw - hGap * 0.5f, y + rowH)
                if (key.kind == KeyKind.LETTER) {
                    keyCenters[key.id.lowercase()] = PointF(key.drawRect.centerX(), key.drawRect.centerY())
                }
                curX += kw
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameTime == 0L) 0.016f else ((now - lastFrameTime) / 1000f).coerceIn(0.001f, 0.05f)
        lastFrameTime = now
        var needsNextFrame = false

        // 1. Flat tray fill (no top line)
        trayPaint.color = theme.trayTop
        canvas.drawRect(0f, 0f, w, h, trayPaint)

        val targetFade = if (isTrackpadActive) 1f else 0f
        if (abs(trackpadFade - targetFade) > 0.01f) {
            trackpadFade += (targetFade - trackpadFade) * min(1f, dt * 12f)
            needsNextFrame = true
        } else {
            trackpadFade = targetFade
        }

        // 2. Render pure flat keycaps
        val radius = dp(settings.cornerRadiusDp)
        for (row in rows) {
            for (key in row) {
                val isPressed = pointerKeys.values.any { it.id == key.id }
                val cur = pressProgress[key.id] ?: 0f
                val target = if (isPressed) 1f else 0f
                val speed = if (isPressed) 32f else 20f
                val next = cur + (target - cur) * min(1f, dt * speed)
                if (abs(next - target) > 0.008f) {
                    pressProgress[key.id] = next
                    needsNextFrame = true
                } else {
                    pressProgress[key.id] = target
                }
                drawKeycap(canvas, key, next, radius)
            }
        }

        // 3. Spacebar trackpad overlay
        if (trackpadFade > 0.02f) {
            val alpha = (trackpadFade * 215).toInt().coerceIn(0, 225)
            trackpadOverlayPaint.color = (theme.trackpadOverlay and 0x00FFFFFF) or (alpha shl 24)
            canvas.drawRect(0f, 0f, w, h, trackpadOverlayPaint)

            modTextPaint.color = (theme.stripTextPrimary and 0x00FFFFFF) or ((trackpadFade * 240).toInt() shl 24)
            modTextPaint.textSize = dp(13.5f)
            canvas.drawText("‹   Precision Cursor   ›", w * 0.5f, h * 0.52f, modTextPaint)
        }

        // 4. Glide typing ribbon
        if (glideTrail.isNotEmpty()) {
            val cutoff = now - 360L
            glideTrail.removeAll { it.timeMs < cutoff }
            if (glideTrail.size >= 2) {
                drawGlideRibbon(canvas, now)
                needsNextFrame = true
            }
        }

        // 5. Fallback key press popup only when floating PopupWindow is unavailable
        val pKey = popupKey
        if (pKey != null && popupWindow?.isShowing != true && (!isAttachedToWindow || windowToken == null) &&
            !isTrackpadActive && !isGliding && settings.showKeyPopup && isPopupEligible(pKey)
        ) {
            popupAlpha = 1f
            drawFlatPopup(canvas, pKey)
        }

        if (needsNextFrame) {
            postInvalidateOnAnimation()
        } else {
            lastFrameTime = 0L
        }
    }

    private fun drawKeycap(canvas: Canvas, key: KeyModel, press: Float, baseRadius: Float) {
        val r = tempRect
        val inset = dp(0.85f) * press
        r.set(
            key.drawRect.left + inset,
            key.drawRect.top + inset * 0.55f,
            key.drawRect.right - inset,
            key.drawRect.bottom - inset * 0.55f
        )
        val radius = baseRadius.coerceIn(0f, min(r.width(), r.height()) * 0.5f)
        val isReturn = key.kind == KeyKind.RETURN
        val isShiftActive = key.kind == KeyKind.SHIFT && shiftState != ShiftState.OFF

        val fillColor = when {
            isReturn -> if (press > 0.35f) blendColor(theme.accentStart, 0xFF000000.toInt(), 0.16f) else theme.accentStart
            isShiftActive -> theme.modActiveTop
            key.isModifier -> if (press > 0.35f) theme.modPressedTop else theme.modTop
            else -> if (press > 0.35f) theme.keyPressedTop else theme.keyTop
        }

        keyFillPaint.color = fillColor
        canvas.drawRoundRect(r, radius, radius, keyFillPaint)

        val glyphAlpha = if (isTrackpadActive && key.kind != KeyKind.SPACE) {
            ((1f - trackpadFade * 0.85f) * 255).toInt().coerceIn(30, 255)
        } else {
            255
        }

        val cx = r.centerX()
        val cy = r.centerY()
        when (key.kind) {
            KeyKind.SHIFT -> drawShiftIcon(canvas, cx, cy, isShiftActive, glyphAlpha)
            KeyKind.BACKSPACE -> drawBackspaceIcon(canvas, cx, cy, glyphAlpha)
            KeyKind.EMOJI -> drawEmojiIcon(canvas, cx, cy, glyphAlpha)
            KeyKind.SPACE -> {
                modTextPaint.textSize = dp(11.6f)
                modTextPaint.letterSpacing = 0.04f
                modTextPaint.color = (theme.keyHintText and 0x00FFFFFF) or ((if (isTrackpadActive) 235 else 175) shl 24)
                val fm = modTextPaint.fontMetrics
                canvas.drawText(key.label, cx, cy - (fm.ascent + fm.descent) * 0.5f, modTextPaint)
                modTextPaint.letterSpacing = 0f
            }
            KeyKind.RETURN -> drawReturnIcon(canvas, cx, cy, glyphAlpha)
            KeyKind.MODE_SWITCH -> {
                modTextPaint.textSize = dp(12.6f)
                modTextPaint.color = (theme.modText and 0x00FFFFFF) or (glyphAlpha shl 24)
                val fm = modTextPaint.fontMetrics
                canvas.drawText(key.label, cx, cy - (fm.ascent + fm.descent) * 0.5f, modTextPaint)
            }
            else -> {
                val baseTextSize = when {
                    key.kind == KeyKind.LETTER && shiftState == ShiftState.OFF -> 20.0f
                    key.kind == KeyKind.LETTER -> 18.4f
                    else -> 17.6f
                }
                glyphPaint.textSize = min(dp(baseTextSize), r.height() * 0.58f)
                glyphPaint.color = (theme.keyText and 0x00FFFFFF) or (glyphAlpha shl 24)
                val fm = glyphPaint.fontMetrics
                val verticalNudge = if (key.kind == KeyKind.LETTER && shiftState == ShiftState.OFF) dp(-0.6f) else 0f
                canvas.drawText(key.label, cx, cy - (fm.ascent + fm.descent) * 0.5f + verticalNudge, glyphPaint)
            }
        }
    }

    private fun drawShiftIcon(canvas: Canvas, cx: Float, cy: Float, active: Boolean, alpha: Int) {
        val color = ((if (active) theme.modActiveText else theme.modText) and 0x00FFFFFF) or (alpha shl 24)
        val s = dp(8.4f)
        tempPath.reset()
        tempPath.moveTo(cx, cy - s * 1.05f)
        tempPath.lineTo(cx + s * 1.05f, cy + s * 0.05f)
        tempPath.lineTo(cx + s * 0.45f, cy + s * 0.05f)
        tempPath.lineTo(cx + s * 0.45f, cy + s * 0.85f)
        tempPath.lineTo(cx - s * 0.45f, cy + s * 0.85f)
        tempPath.lineTo(cx - s * 0.45f, cy + s * 0.05f)
        tempPath.lineTo(cx - s * 1.05f, cy + s * 0.05f)
        tempPath.close()

        if (active) {
            iconFillPaint.color = color
            canvas.drawPath(tempPath, iconFillPaint)
            if (shiftState == ShiftState.LOCKED) {
                iconPaint.color = color
                iconPaint.strokeWidth = dp(2.0f)
                canvas.drawLine(cx - s * 0.5f, cy + s * 1.25f, cx + s * 0.5f, cy + s * 1.25f, iconPaint)
            }
        } else {
            iconPaint.color = color
            iconPaint.strokeWidth = dp(1.7f)
            canvas.drawPath(tempPath, iconPaint)
        }
    }

    private fun drawBackspaceIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val color = (theme.modText and 0x00FFFFFF) or (alpha shl 24)
        iconPaint.color = color
        iconPaint.strokeWidth = dp(1.65f)
        val w = dp(10.0f)
        val h = dp(7.0f)
        tempPath.reset()
        tempPath.moveTo(cx - w * 1.08f, cy)
        tempPath.lineTo(cx - w * 0.42f, cy - h)
        tempPath.lineTo(cx + w * 0.92f, cy - h)
        tempPath.lineTo(cx + w * 0.92f, cy + h)
        tempPath.lineTo(cx - w * 0.42f, cy + h)
        tempPath.close()
        canvas.drawPath(tempPath, iconPaint)

        val xOff = cx + w * 0.22f
        val xSize = dp(2.8f)
        canvas.drawLine(xOff - xSize, cy - xSize, xOff + xSize, cy + xSize, iconPaint)
        canvas.drawLine(xOff + xSize, cy - xSize, xOff - xSize, cy + xSize, iconPaint)
    }

    private fun drawEmojiIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val color = (theme.modText and 0x00FFFFFF) or (alpha shl 24)
        iconPaint.color = color
        iconPaint.strokeWidth = dp(1.55f)
        canvas.drawCircle(cx, cy, dp(8.4f), iconPaint)
        iconFillPaint.color = color
        canvas.drawCircle(cx - dp(2.7f), cy - dp(2.0f), dp(1.05f), iconFillPaint)
        canvas.drawCircle(cx + dp(2.7f), cy - dp(2.0f), dp(1.05f), iconFillPaint)
        tempRect.set(cx - dp(4.0f), cy - dp(1.5f), cx + dp(4.0f), cy + dp(4.2f))
        canvas.drawArc(tempRect, 20f, 140f, false, iconPaint)
    }

    private fun drawReturnIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val color = (theme.accentText and 0x00FFFFFF) or (alpha shl 24)
        iconPaint.color = color
        iconPaint.strokeWidth = dp(1.85f)

        val leftX = cx - dp(7.6f)
        val rightX = cx + dp(7.6f)
        val topY = cy - dp(5.2f)
        val botY = cy + dp(1.4f)
        val head = dp(3.8f)

        tempPath.reset()
        tempPath.moveTo(rightX, topY)
        tempPath.lineTo(rightX, botY)
        tempPath.lineTo(leftX, botY)
        canvas.drawPath(tempPath, iconPaint)

        tempPath.reset()
        tempPath.moveTo(leftX + head, botY - head)
        tempPath.lineTo(leftX, botY)
        tempPath.lineTo(leftX + head, botY + head)
        canvas.drawPath(tempPath, iconPaint)
    }

    private fun drawGlideRibbon(canvas: Canvas, now: Long) {
        val count = glideTrail.size
        for (i in 1 until count) {
            val prev = glideTrail[i - 1]
            val curr = glideTrail[i]
            val life = (1f - (now - curr.timeMs).toFloat() / 360f).coerceIn(0f, 1f)
            val progress = i.toFloat() / count
            val widthPx = dp(2.0f + progress * 6.0f) * life
            val color = blendColor(theme.glideStart, theme.glideEnd, progress)
            glidePaint.color = (color and 0x00FFFFFF) or (((life * 220).toInt()) shl 24)
            glidePaint.strokeWidth = widthPx
            canvas.drawLine(prev.x, prev.y, curr.x, curr.y, glidePaint)
        }
    }

    private fun isPopupEligible(key: KeyModel): Boolean =
        key.kind == KeyKind.LETTER || key.kind == KeyKind.SYMBOL || key.kind == KeyKind.NUMBER

    private inner class KeyPopupBubbleView(context: Context) : View(context) {
        var label: String = ""
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(0.85f)
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val bubbleRect = RectF()
        private val shadowRect = RectF()

        override fun onDraw(canvas: Canvas) {
            if (label.isEmpty()) return
            val pad = dp(8f)
            val rad = dp(12f)
            bubbleRect.set(pad, pad, width - pad, height - pad)
            shadowRect.set(bubbleRect.left, bubbleRect.top + dp(3f), bubbleRect.right, bubbleRect.bottom + dp(3f))

            shadowPaint.color = theme.popupShadow
            canvas.drawRoundRect(shadowRect, rad, rad, shadowPaint)

            fillPaint.color = theme.popupTop
            canvas.drawRoundRect(bubbleRect, rad, rad, fillPaint)

            // Crisp hairline outline so floating popup reads clearly over both light & dark apps
            borderPaint.color = if (theme.isLight) 0x1A000000 else 0x29FFFFFF
            canvas.drawRoundRect(bubbleRect, rad, rad, borderPaint)

            textPaint.color = theme.popupText
            textPaint.textSize = dp(27f)
            val fm = textPaint.fontMetrics
            canvas.drawText(label, bubbleRect.centerX(), bubbleRect.centerY() - (fm.ascent + fm.descent) * 0.5f, textPaint)
        }
    }

    private fun showOrUpdatePopup(key: KeyModel) {
        popupKey = key
        popupDownTime = SystemClock.uptimeMillis()
        handler.removeCallbacks(popupDismissRunnable)
        if (!settings.showKeyPopup || !isPopupEligible(key) || isTrackpadActive || isGliding) {
            dismissPopupWindowOnly()
            return
        }
        if (!isAttachedToWindow || windowToken == null || width <= 0 || height <= 0) {
            invalidate()
            return
        }

        val kr = key.drawRect
        val shadowPad = dp(8f)
        val bubbleW = max(kr.width() * 1.44f, dp(44f))
        val bubbleH = dp(48f)
        val totalW = (bubbleW + shadowPad * 2f).toInt()
        val totalH = (bubbleH + shadowPad * 2f).toInt()

        getLocationInWindow(windowLocation)
        val minBubbleLeft = windowLocation[0] + dp(3f)
        val maxBubbleLeft = (windowLocation[0] + width - bubbleW - dp(3f)).coerceAtLeast(minBubbleLeft)
        val bubbleLeft = (windowLocation[0] + kr.centerX() - bubbleW * 0.5f).coerceIn(minBubbleLeft, maxBubbleLeft)
        // Float cleanly above the key's top edge (even past keyboard/strip top boundary for Row 1!)
        val bubbleTop = windowLocation[1] + kr.top - bubbleH - dp(8f)

        val popX = (bubbleLeft - shadowPad).toInt()
        val popY = (bubbleTop - shadowPad).toInt()

        try {
            val bubble = popupBubbleView ?: KeyPopupBubbleView(context).also { popupBubbleView = it }
            bubble.label = key.label
            bubble.invalidate()

            val pw = popupWindow ?: PopupWindow(bubble, totalW, totalH, false).apply {
                isTouchable = false
                isFocusable = false
                isOutsideTouchable = false
                isClippingEnabled = false
                setBackgroundDrawable(null)
                animationStyle = 0
                elevation = 0f
            }.also { popupWindow = it }

            if (pw.isShowing) {
                pw.update(popX, popY, totalW, totalH)
            } else {
                pw.width = totalW
                pw.height = totalH
                pw.showAtLocation(this, Gravity.NO_GRAVITY, popX, popY)
            }
            popupAlpha = 1f
        } catch (_: Throwable) {
            // Safe fallback if window token became invalid mid-frame
            invalidate()
        }
    }

    private fun dismissPopupWindowOnly() {
        val pw = popupWindow ?: return
        try {
            if (pw.isShowing) {
                pw.dismiss()
            }
        } catch (_: Throwable) {
        }
    }

    private fun dismissPopupImmediate() {
        handler.removeCallbacks(popupDismissRunnable)
        popupKey = null
        popupAlpha = 0f
        dismissPopupWindowOnly()
        invalidate()
    }

    private fun drawFlatPopup(canvas: Canvas, key: KeyModel) {
        val kr = key.drawRect
        val popW = max(kr.width() * 1.40f, dp(42f))
        val popH = dp(46f)
        val cx = kr.centerX().coerceIn(popW * 0.5f + dp(4f), width - popW * 0.5f - dp(4f))
        val popTop = (kr.top - popH - dp(6f)).coerceAtLeast(dp(2f))
        val popRect = RectF(cx - popW * 0.5f, popTop, cx + popW * 0.5f, popTop + popH)
        val rad = dp(11f)

        popupShadowPaint.color = theme.popupShadow
        canvas.drawRoundRect(
            RectF(popRect.left, popRect.top + dp(3f), popRect.right, popRect.bottom + dp(3f)),
            rad, rad, popupShadowPaint
        )
        popupFillPaint.color = theme.popupTop
        canvas.drawRoundRect(popRect, rad, rad, popupFillPaint)

        glyphPaint.textSize = dp(26f)
        glyphPaint.color = theme.popupText
        val fm = glyphPaint.fontMetrics
        canvas.drawText(key.label, cx, popRect.centerY() - (fm.ascent + fm.descent) * 0.5f, glyphPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pid = event.getPointerId(0)
                val x = event.x
                val y = event.y
                val key = findKeyAt(x, y) ?: return true

                pointerKeys.clear()
                committedPointers.clear()
                primaryPointerId = pid
                pointerKeys[pid] = key
                downX = x
                downY = y
                isTrackpadActive = false
                isGliding = false
                backspaceRepeatCount = 0

                handler.removeCallbacks(spaceTrackpadRunnable)
                handler.removeCallbacks(backspaceRepeatRunnable)
                handler.removeCallbacks(popupDismissRunnable)

                // Show popup immediately and keep it visible for the entire press (no early timeout!)
                showOrUpdatePopup(key)

                fireFeedbackFor(key)

                when (key.kind) {
                    KeyKind.BACKSPACE -> {
                        listener?.onBackspace()
                        committedPointers.add(pid)
                        handler.postDelayed(backspaceRepeatRunnable, 360L)
                    }
                    KeyKind.SPACE -> {
                        handler.postDelayed(spaceTrackpadRunnable, 270L)
                    }
                    else -> {
                        if (settings.enableGlideTyping && key.kind == KeyKind.LETTER) {
                            glideTrail.clear()
                            glideTrail.add(TrailPoint(x, y, SystemClock.uptimeMillis()))
                        }
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // CRITICAL FAST-TYPING FIX:
                // Commit all earlier uncommitted pointers FIRST in strict FIFO order
                // so rapid two-thumb typing NEVER swaps or drops letters!
                handler.removeCallbacks(spaceTrackpadRunnable)
                handler.removeCallbacks(popupDismissRunnable)
                isGliding = false
                glideTrail.clear()

                val toFlush = pointerKeys.entries
                    .filter { it.key !in committedPointers && it.value.kind != KeyKind.BACKSPACE }
                    .toList()
                for ((oldPid, oldKey) in toFlush) {
                    committedPointers.add(oldPid)
                    if (!isTrackpadActive) {
                        commitKey(oldKey)
                    }
                }

                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val key = findKeyAt(event.getX(idx), event.getY(idx)) ?: return true
                pointerKeys[pid] = key
                primaryPointerId = pid
                showOrUpdatePopup(key)
                fireFeedbackFor(key)

                if (key.kind == KeyKind.BACKSPACE) {
                    listener?.onBackspace()
                    committedPointers.add(pid)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pIdx = event.findPointerIndex(primaryPointerId)
                if (pIdx < 0) return true
                val x = event.getX(pIdx)
                val y = event.getY(pIdx)
                val activeKey = pointerKeys[primaryPointerId] ?: return true

                if (isTrackpadActive) {
                    val delta = x - trackpadLastX
                    trackpadLastX = x
                    trackpadAccumulator += delta
                    val stepPx = dp(10.5f)
                    val steps = (trackpadAccumulator / stepPx).toInt()
                    if (steps != 0) {
                        trackpadAccumulator -= steps * stepPx
                        listener?.onMoveCursor(steps)
                        listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                    }
                    return true
                }

                // Spacebar horizontal slide activates cursor trackpad (single pointer only)
                if (event.pointerCount == 1 && activeKey.kind == KeyKind.SPACE &&
                    settings.enableSpaceTrackpad && !committedPointers.contains(primaryPointerId) &&
                    abs(x - downX) > dp(18f)
                ) {
                    handler.removeCallbacks(spaceTrackpadRunnable)
                    dismissPopupImmediate()
                    isTrackpadActive = true
                    trackpadLastX = x
                    trackpadAccumulator = 0f
                    listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                    invalidate()
                    return true
                }

                // Smart Glide Guard: ONLY enter glide for single finger moving clearly (>34dp)
                // across onto a DIFFERENT letter key (prevents accidental fast-typing misfires!)
                if (settings.enableGlideTyping &&
                    event.pointerCount == 1 &&
                    activeKey.kind == KeyKind.LETTER &&
                    !committedPointers.contains(primaryPointerId)
                ) {
                    val dist = hypot(x - downX, y - downY)
                    if (isGliding) {
                        val nowMs = SystemClock.uptimeMillis()
                        for (h in 0 until event.historySize) {
                            glideTrail.add(TrailPoint(event.getHistoricalX(pIdx, h), event.getHistoricalY(pIdx, h), event.getHistoricalEventTime(h)))
                        }
                        glideTrail.add(TrailPoint(x, y, nowMs))
                        invalidate()
                        return true
                    } else if (dist > dp(34f)) {
                        val over = findKeyAt(x, y)
                        if (over != null && over.kind == KeyKind.LETTER && over.id != activeKey.id) {
                            isGliding = true
                            dismissPopupImmediate()
                            val nowMs = SystemClock.uptimeMillis()
                            for (h in 0 until event.historySize) {
                                glideTrail.add(TrailPoint(event.getHistoricalX(pIdx, h), event.getHistoricalY(pIdx, h), event.getHistoricalEventTime(h)))
                            }
                            glideTrail.add(TrailPoint(x, y, nowMs))
                            invalidate()
                            return true
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val key = pointerKeys.remove(pid)
                if (key != null && !committedPointers.remove(pid) && !isTrackpadActive && !isGliding) {
                    commitKey(key)
                }
                if (pid == primaryPointerId) {
                    handler.removeCallbacks(spaceTrackpadRunnable)
                    handler.removeCallbacks(backspaceRepeatRunnable)
                    val remaining = pointerKeys.entries.lastOrNull()
                    if (remaining != null) {
                        primaryPointerId = remaining.key
                        showOrUpdatePopup(remaining.value)
                    } else {
                        dismissPopupImmediate()
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(spaceTrackpadRunnable)
                handler.removeCallbacks(backspaceRepeatRunnable)
                handler.removeCallbacks(popupDismissRunnable)

                val wasTrackpad = isTrackpadActive
                val wasGliding = isGliding

                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    when {
                        wasTrackpad -> Unit
                        wasGliding && glideTrail.size >= 2 -> {
                            glideTrail.add(TrailPoint(event.x, event.y, SystemClock.uptimeMillis()))
                            val pts = glideTrail.map { PointF(it.x, it.y) }
                            listener?.onGlideWord(pts, keyCenters.toMap(), keyUnitWidth)
                        }
                        else -> {
                            for ((pid, k) in pointerKeys.entries) {
                                if (pid !in committedPointers) {
                                    commitKey(k)
                                }
                            }
                        }
                    }
                }

                pointerKeys.clear()
                committedPointers.clear()
                primaryPointerId = -1
                isTrackpadActive = false
                isGliding = false

                if (event.actionMasked == MotionEvent.ACTION_CANCEL || wasGliding || wasTrackpad) {
                    dismissPopupImmediate()
                } else {
                    // Instant dismiss once a held key is released; brief 70ms floor for ultra-quick taps
                    val heldMs = SystemClock.uptimeMillis() - popupDownTime
                    val remaining = (70L - heldMs).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        dismissPopupImmediate()
                    } else {
                        handler.postDelayed(popupDismissRunnable, remaining)
                    }
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun fireFeedbackFor(key: KeyModel) {
        val kind = when (key.kind) {
            KeyKind.SPACE -> TactileFeedbackEngine.EventKind.SPACE
            KeyKind.BACKSPACE -> TactileFeedbackEngine.EventKind.BACKSPACE
            KeyKind.RETURN -> TactileFeedbackEngine.EventKind.RETURN
            KeyKind.SHIFT, KeyKind.MODE_SWITCH, KeyKind.EMOJI -> TactileFeedbackEngine.EventKind.MODIFIER
            else -> TactileFeedbackEngine.EventKind.KEY
        }
        listener?.onTactileEvent(kind)
    }

    private fun commitKey(key: KeyModel) {
        val now = SystemClock.uptimeMillis()
        when (key.kind) {
            KeyKind.LETTER, KeyKind.SYMBOL, KeyKind.NUMBER -> listener?.onKeyOutput(key.output)
            KeyKind.SPACE -> {
                if (settings.doubleSpacePeriod && now - lastTapSpaceTime < 340L) {
                    lastTapSpaceTime = 0L
                    listener?.onSpacebarDoubleTap()
                } else {
                    lastTapSpaceTime = now
                    listener?.onKeyOutput(" ")
                }
            }
            KeyKind.BACKSPACE -> Unit // Handled on ACTION_DOWN for zero latency
            KeyKind.RETURN -> listener?.onReturn()
            KeyKind.EMOJI -> listener?.onEmojiPanelRequested()
            KeyKind.SHIFT -> {
                val next = when {
                    now - lastTapShiftTime < 320L && shiftState == ShiftState.ONCE -> ShiftState.LOCKED
                    shiftState == ShiftState.OFF -> ShiftState.ONCE
                    else -> ShiftState.OFF
                }
                lastTapShiftTime = now
                shiftState = next
                rebuildLayout()
                listener?.onShiftChanged(next)
            }
            KeyKind.MODE_SWITCH -> {
                mode = when (key.id) {
                    "mode_sym" -> KeyboardMode.SYMBOLS
                    "mode_ext" -> KeyboardMode.SYMBOLS_EXT
                    else -> KeyboardMode.ALPHA
                }
                rebuildLayout()
            }
        }
    }

    private fun findKeyAt(x: Float, y: Float): KeyModel? {
        for (row in rows) {
            for (key in row) {
                if (key.bounds.contains(x, y)) return key
            }
        }
        // Fallback only for near-edge taps within 14dp
        var closest: KeyModel? = null
        var minDist = dp(14f) * dp(14f) * 9f
        for (row in rows) {
            for (key in row) {
                val dx = x - key.drawRect.centerX()
                val dy = y - key.drawRect.centerY()
                val d = dx * dx + dy * dy
                if (d < minDist) {
                    minDist = d
                    closest = key
                }
            }
        }
        return closest
    }

    private fun blendColor(c1: Int, c2: Int, t: Float): Int {
        val inv = 1f - t
        val r = (((c1 shr 16) and 0xFF) * inv + ((c2 shr 16) and 0xFF) * t).toInt()
        val g = (((c1 shr 8) and 0xFF) * inv + ((c2 shr 8) and 0xFF) * t).toInt()
        val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            handler.removeCallbacksAndMessages(null)
            pointerKeys.clear()
            committedPointers.clear()
            isTrackpadActive = false
            isGliding = false
            dismissPopupImmediate()
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        dismissPopupImmediate()
        popupWindow = null
        popupBubbleView = null
        super.onDetachedFromWindow()
    }
}
