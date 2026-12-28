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
import android.view.MotionEvent
import android.view.View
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
        fun onPopupShown(label: String, keyRect: RectF) {}
        fun onPopupHidden(immediate: Boolean) {}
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

    // Per-pointer FIFO fast-typing tracker
    private val pointerKeys = LinkedHashMap<Int, KeyModel>()
    private val committedPointers = HashSet<Int>()
    private var primaryPointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var lastTapSpaceTime = 0L
    private var lastTapShiftTime = 0L

    // Popup state (forwarded to unclipped KeyPopupOverlayView so Row 1 NEVER clips!)
    private var popupKey: KeyModel? = null
    private var popupAlpha = 0f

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
        popupKey = null
        popupAlpha = 0f
        listener?.onPopupHidden(false)
        invalidate()
    }

    private val spaceTrackpadRunnable = Runnable {
        val k = pointerKeys[primaryPointerId] ?: return@Runnable
        if (k.kind == KeyKind.SPACE && settings.enableSpaceTrackpad && !committedPointers.contains(primaryPointerId)) {
            isTrackpadActive = true
            trackpadLastX = downX
            trackpadAccumulator = 0f
            popupKey = null
            listener?.onPopupHidden(true)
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
    private val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
        val baseRowHeight = dp(43.5f) * settings.keyHeightScale
        val rowCount = if (settings.showNumberRow && mode == KeyboardMode.ALPHA) 5 else 4
        val topPad = dp(6f)
        val bottomPad = dp(6.5f)
        val rowGap = dp(6.8f)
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
        val topPad = dp(6f)
        val bottomPad = dp(6.5f)
        val rowGap = dp(6.8f)
        val hGap = dp(4.5f)
        val innerW = totalWidth - sidePad * 2f
        val innerH = totalHeight - topPad - bottomPad
        val rowCount = rows.size
        val rowH = (innerH - (rowCount - 1) * rowGap) / rowCount

        keyUnitWidth = innerW / 10f

        rows.forEachIndexed { rIdx, row ->
            val y = topPad + rIdx * (rowH + rowGap)
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()

            // Authentic iOS home-row inset for 9-key row (asdfghjkl)
            val extraRowInset = if (mode == KeyboardMode.ALPHA && row.size == 9) {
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

        // 5. Internal fallback popup only if host isn't using KeyPopupOverlayView
        if (!useExternalPopupOverlay) {
            val pKey = popupKey
            if (pKey != null && !isTrackpadActive && !isGliding && settings.showKeyPopup &&
                (pKey.kind == KeyKind.LETTER || pKey.kind == KeyKind.SYMBOL || pKey.kind == KeyKind.NUMBER)
            ) {
                val stillHolding = pointerKeys.values.any { it.id == pKey.id }
                if (!stillHolding) {
                    popupAlpha -= dt * 12f
                    if (popupAlpha <= 0.02f) {
                        popupAlpha = 0f
                        popupKey = null
                    } else {
                        needsNextFrame = true
                        canvas.saveLayerAlpha(null, (popupAlpha * 255).toInt().coerceIn(0, 255))
                        drawFlatPopup(canvas, pKey)
                        canvas.restore()
                    }
                } else {
                    popupAlpha = 1f
                    drawFlatPopup(canvas, pKey)
                }
            } else {
                popupAlpha = 0f
            }
        }

        if (needsNextFrame) {
            postInvalidateOnAnimation()
        } else {
            lastFrameTime = 0L
        }
    }

    var useExternalPopupOverlay: Boolean = false

    private fun drawKeycap(canvas: Canvas, key: KeyModel, press: Float, baseRadius: Float) {
        val r = tempRect
        val inset = dp(0.9f) * press
        r.set(
            key.drawRect.left + inset,
            key.drawRect.top + inset * 0.55f,
            key.drawRect.right - inset,
            key.drawRect.bottom - inset * 0.55f
        )
        // Exact Image 1: full capsule pill on bottom row (123, emoji, space, return),
        // sleek soft squircle on letter/modifier rows!
        val radius = if (key.isPill) {
            r.height() * 0.5f
        } else {
            min(max(baseRadius, dp(8.5f)), r.height() * 0.30f)
        }
        val isReturn = key.kind == KeyKind.RETURN
        val isShiftActive = key.kind == KeyKind.SHIFT && shiftState != ShiftState.OFF

        // Subtle diffused shadow under Liquid Glass pill (matches Images 1, 2, 3, 4)
        keyShadowPaint.color = if (theme.isLight) 0x160F172A else 0x38000000
        canvas.drawRoundRect(
            RectF(r.left, r.top + dp(1.5f), r.right, r.bottom + dp(1.8f)),
            radius, radius, keyShadowPaint
        )

        // Luminous Liquid Glass fill (subtle vertical frosted gradient)
        val baseFill = when {
            isReturn -> if (press > 0.35f) blendColor(theme.accentStart, theme.keyTop, 0.25f) else blendColor(theme.accentStart, theme.keyTop, 0.08f)
            isShiftActive -> theme.modActiveTop
            key.isModifier -> if (press > 0.35f) theme.modPressedTop else theme.modTop
            else -> if (press > 0.35f) theme.keyPressedTop else theme.keyTop
        }
        val topTint = if (theme.isLight) {
            blendColor(baseFill, 0xFFFFFFFF.toInt(), if (isReturn) 0.24f else 0.36f)
        } else {
            blendColor(baseFill, 0xFFFFFFFF.toInt(), if (isReturn) 0.22f else 0.14f)
        }
        val botTint = if (theme.isLight) {
            blendColor(baseFill, 0xFF000000.toInt(), if (isReturn) 0.06f else 0.03f)
        } else {
            blendColor(baseFill, 0xFF000000.toInt(), 0.08f)
        }
        keyFillPaint.shader = android.graphics.LinearGradient(
            0f, r.top, 0f, r.bottom, topTint, botTint, android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(r, radius, radius, keyFillPaint)

        // Signature Liquid Glass optical rim stroke (bright top catchlight + subtle edge + bright bottom bounce)
        glassRimPaint.strokeWidth = dp(if (key.isPill) 1.0f else 0.8f)
        val rimTop = when {
            isReturn -> if (theme.isLight) 0xCCFFFFFF.toInt() else 0x88FFFFFF.toInt()
            theme.isLight -> 0xEEFFFFFF.toInt()
            else -> 0x52FFFFFF
        }
        val rimMid = if (theme.isLight) 0x22000000 else 0x16FFFFFF
        val rimBot = when {
            isReturn -> if (theme.isLight) 0x99FFFFFF.toInt() else 0x55FFFFFF
            theme.isLight -> 0xB8FFFFFF.toInt()
            else -> 0x38FFFFFF
        }
        glassRimPaint.shader = android.graphics.LinearGradient(
            0f, r.top, 0f, r.bottom,
            intArrayOf(rimTop, rimMid, rimBot),
            floatArrayOf(0f, 0.52f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(r, radius, radius, glassRimPaint)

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
                modTextPaint.textSize = dp(12.2f)
                modTextPaint.letterSpacing = 0.02f
                modTextPaint.color = (theme.keyText and 0x00FFFFFF) or ((if (isTrackpadActive) 245 else 195) shl 24)
                val fm = modTextPaint.fontMetrics
                canvas.drawText(key.label, cx, cy - (fm.ascent + fm.descent) * 0.5f, modTextPaint)
                modTextPaint.letterSpacing = 0f
            }
            KeyKind.RETURN -> {
                modTextPaint.textSize = dp(13.5f)
                modTextPaint.color = theme.accentText
                val fm = modTextPaint.fontMetrics
                canvas.drawText(key.label, cx, cy - (fm.ascent + fm.descent) * 0.5f, modTextPaint)
            }
            KeyKind.MODE_SWITCH -> {
                modTextPaint.textSize = dp(13.0f)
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
                glyphPaint.textSize = dp(baseTextSize)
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
                popupKey = key
                isTrackpadActive = false
                isGliding = false
                backspaceRepeatCount = 0

                handler.removeCallbacks(spaceTrackpadRunnable)
                handler.removeCallbacks(backspaceRepeatRunnable)
                handler.removeCallbacks(popupDismissRunnable)
                showPopupForKey(key)
                handler.postDelayed(popupDismissRunnable, 420L)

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
                popupKey = key
                showPopupForKey(key)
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

                if (event.pointerCount == 1 && activeKey.kind == KeyKind.SPACE &&
                    settings.enableSpaceTrackpad && !committedPointers.contains(primaryPointerId) &&
                    abs(x - downX) > dp(18f)
                ) {
                    handler.removeCallbacks(spaceTrackpadRunnable)
                    popupKey = null
                    listener?.onPopupHidden(true)
                    isTrackpadActive = true
                    trackpadLastX = x
                    trackpadAccumulator = 0f
                    listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                    invalidate()
                    return true
                }

                if (settings.enableGlideTyping &&
                    event.pointerCount == 1 &&
                    activeKey.kind == KeyKind.LETTER &&
                    !committedPointers.contains(primaryPointerId)
                ) {
                    val dist = hypot(x - downX, y - downY)
                    if (isGliding) {
                        glideTrail.add(TrailPoint(x, y, SystemClock.uptimeMillis()))
                        invalidate()
                        return true
                    } else if (dist > dp(34f)) {
                        val over = findKeyAt(x, y)
                        if (over != null && over.kind == KeyKind.LETTER && over.id != activeKey.id) {
                            handler.removeCallbacks(popupDismissRunnable)
                            isGliding = true
                            popupKey = null
                            listener?.onPopupHidden(true)
                            glideTrail.add(TrailPoint(x, y, SystemClock.uptimeMillis()))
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
                    popupKey = null
                    popupAlpha = 0f
                    listener?.onPopupHidden(false)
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
                    popupKey = null
                    popupAlpha = 0f
                    listener?.onPopupHidden(true)
                } else {
                    listener?.onPopupHidden(false)
                    handler.postDelayed(popupDismissRunnable, 95L)
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun showPopupForKey(key: KeyModel) {
        if (!settings.showKeyPopup) return
        if (key.kind == KeyKind.LETTER || key.kind == KeyKind.SYMBOL || key.kind == KeyKind.NUMBER) {
            listener?.onPopupShown(key.label, RectF(key.drawRect))
        } else {
            listener?.onPopupHidden(true)
        }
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
            popupKey = null
            popupAlpha = 0f
            isTrackpadActive = false
            isGliding = false
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }
}
