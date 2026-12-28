package com.aurelia.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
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
 * Hardware-accelerated 120Hz custom keyboard canvas combining:
 * - Authentic iPhone Pro keycap geometry, specular catchlights, and teardrop press popups
 * - Fluid Gboard glide-typing luminous Bezier ribbon
 * - Spacebar haptic trackpad cursor scrubbing
 * - Long-press diacritic pill picker & accelerated backspace hold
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

    private var theme: AureliaThemeSpec = AureliaThemes.CHAMPAGNE_GOLD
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

    // Active pointer tracking
    private val activeKeys = mutableMapOf<Int, KeyModel>()
    private var primaryPointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var downKey: KeyModel? = null
    private var lastTapSpaceTime = 0L
    private var lastTapShiftTime = 0L

    // Popup & accent picker state (with guaranteed auto-hide failsafe)
    private var popupKey: KeyModel? = null
    private var popupAlpha = 0f
    private var accentOptions: List<String> = emptyList()
    private var selectedAccentIndex = 0
    private var isShowingAccents = false

    // Spacebar trackpad mode
    private var isTrackpadActive = false
    private var trackpadLastX = 0f
    private var trackpadAccumulator = 0f
    private var trackpadFade = 0f

    // Glide typing trail
    private data class TrailPoint(val x: Float, val y: Float, val timeMs: Long)
    private val glideTrail = mutableListOf<TrailPoint>()
    private var isGliding = false

    // Handlers for long-press accents, trackpad activation, repeating backspace, and auto-hide popup
    private val handler = Handler(Looper.getMainLooper())
    private var backspaceRepeatCount = 0

    private val popupDismissRunnable = Runnable {
        if (!isShowingAccents) {
            popupKey = null
            popupAlpha = 0f
            invalidate()
        }
    }

    private val longPressRunnable = Runnable {
        val k = downKey ?: return@Runnable
        when {
            k.kind == KeyKind.SPACE && settings.enableSpaceTrackpad -> {
                isTrackpadActive = true
                trackpadLastX = downX
                trackpadAccumulator = 0f
                listener?.onTactileEvent(TactileFeedbackEngine.EventKind.SPACE)
                invalidate()
            }
            k.alternates.isNotEmpty() && !isGliding -> {
                handler.removeCallbacks(popupDismissRunnable)
                accentOptions = k.alternates
                selectedAccentIndex = 0
                isShowingAccents = true
                listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                invalidate()
            }
        }
    }

    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            val k = downKey
            if (k?.kind == KeyKind.BACKSPACE) {
                backspaceRepeatCount++
                if (backspaceRepeatCount >= 8) {
                    listener?.onBackspaceWord()
                } else {
                    listener?.onBackspace()
                }
                listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                val nextDelay = if (backspaceRepeatCount >= 8) 95L else 58L
                handler.postDelayed(this, nextDelay)
            }
        }
    }

    // Reusable drawing objects (zero allocation in onDraw!)
    private val density = resources.displayMetrics.density
    private val dp: (Float) -> Float = { it * density }

    private val trayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trayBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val keyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyLipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val innerSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val modTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val popupFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val popupBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val popupShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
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
        rows = KeyboardLayouts.buildRows(mode, settings.showNumberRow, shiftState, returnLabel)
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

            // Authentic iOS middle row indentation for 9-key home row (asdfghjkl)
            val extraRowInset = if (mode == KeyboardMode.ALPHA && row.size == 9) {
                innerW * 0.048f
            } else {
                0f
            }
            val usableW = innerW - extraRowInset * 2f
            var curX = sidePad + extraRowInset

            row.forEach { key ->
                val kw = usableW * (key.weight / totalWeight)
                key.bounds.set(curX, y - rowGap * 0.42f, curX + kw, y + rowH + rowGap * 0.42f)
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

        // 1. Clean flat luxury tray backdrop gradient (no top border line)
        trayPaint.shader = LinearGradient(0f, 0f, 0f, h, theme.trayTop, theme.trayBottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, trayPaint)

        // Smooth trackpad fade animation
        val targetFade = if (isTrackpadActive) 1f else 0f
        if (abs(trackpadFade - targetFade) > 0.01f) {
            trackpadFade += (targetFade - trackpadFade) * min(1f, dt * 12f)
            needsNextFrame = true
        } else {
            trackpadFade = targetFade
        }

        // 2. Render every keycap with flat ultra-clean minimalist finish
        val radius = dp(settings.cornerRadiusDp)
        for (row in rows) {
            for (key in row) {
                val isPressed = activeKeys.values.any { it.id == key.id } || downKey?.id == key.id
                val cur = pressProgress[key.id] ?: 0f
                val target = if (isPressed) 1f else 0f
                val speed = if (isPressed) 30f else 18f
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

        // 3. Spacebar trackpad frosted glass dim overlay when scrubbing cursor
        if (trackpadFade > 0.02f) {
            val alpha = (trackpadFade * 215).toInt().coerceIn(0, 225)
            trackpadOverlayPaint.color = (theme.trackpadOverlay and 0x00FFFFFF) or (alpha shl 24)
            canvas.drawRect(0f, 0f, w, h, trackpadOverlayPaint)

            modTextPaint.color = (theme.stripTextPrimary and 0x00FFFFFF) or ((trackpadFade * 240).toInt() shl 24)
            modTextPaint.textSize = dp(13.5f)
            canvas.drawText("‹   Precision Cursor   ›", w * 0.5f, h * 0.52f, modTextPaint)
        }

        // 4. Luminous Gboard-style Glide Typing Bezier ribbon
        if (glideTrail.isNotEmpty()) {
            val cutoff = now - 360L
            glideTrail.removeAll { it.timeMs < cutoff }
            if (glideTrail.size >= 2) {
                drawGlideRibbon(canvas, now)
                needsNextFrame = true
            }
        }

        // 5. Floating iOS-style teardrop key popup or horizontal accent pill picker
        val pKey = popupKey
        if (pKey != null && !isTrackpadActive && !isGliding) {
            if (isShowingAccents && accentOptions.isNotEmpty()) {
                popupAlpha = 1f
                drawAccentPicker(canvas, pKey)
            } else if (settings.showKeyPopup && (pKey.kind == KeyKind.LETTER || pKey.kind == KeyKind.SYMBOL || pKey.kind == KeyKind.NUMBER)) {
                val targetAlpha = if (downKey != null) 1f else 0f
                if (targetAlpha == 0f) {
                    popupAlpha -= dt * 11f
                    if (popupAlpha <= 0.02f) {
                        popupAlpha = 0f
                        popupKey = null
                    } else {
                        needsNextFrame = true
                        canvas.saveLayerAlpha(null, (popupAlpha * 255).toInt().coerceIn(0, 255))
                        drawTeardropPopup(canvas, pKey)
                        canvas.restore()
                    }
                } else {
                    popupAlpha = 1f
                    drawTeardropPopup(canvas, pKey)
                }
            }
        } else {
            popupAlpha = 0f
        }

        if (needsNextFrame) {
            postInvalidateOnAnimation()
        } else {
            lastFrameTime = 0L
        }
    }

    private fun drawKeycap(canvas: Canvas, key: KeyModel, press: Float, baseRadius: Float) {
        val r = tempRect
        val inset = dp(0.9f) * press

        r.set(
            key.drawRect.left + inset,
            key.drawRect.top + inset * 0.6f,
            key.drawRect.right - inset,
            key.drawRect.bottom - inset * 0.6f
        )
        val radius = min(max(baseRadius, dp(7.5f)), r.height() * 0.28f)

        val isReturn = key.kind == KeyKind.RETURN
        val isShiftActive = key.kind == KeyKind.SHIFT && shiftState != ShiftState.OFF

        val fillColor = when {
            isReturn -> if (press > 0.35f) blendColor(theme.accentStart, theme.accentEnd, 0.65f) else theme.accentStart
            isShiftActive -> theme.modActiveTop
            key.isModifier -> if (press > 0.35f) theme.modPressedTop else theme.modTop
            else -> if (press > 0.35f) theme.keyPressedTop else theme.keyTop
        }

        // Flat, pure satin matte keycap (zero 3D lip, zero drop shadow, zero top line)
        keyFillPaint.shader = null
        keyFillPaint.color = fillColor
        canvas.drawRoundRect(r, radius, radius, keyFillPaint)

        // Dim letters slightly during spacebar trackpad mode
        val glyphAlpha = if (isTrackpadActive && key.kind != KeyKind.SPACE) {
            ((1f - trackpadFade * 0.85f) * 255).toInt().coerceIn(30, 255)
        } else {
            255
        }

        // Primary key glyph / custom vector icon (zero corner hint symbols)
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
            KeyKind.RETURN -> {
                modTextPaint.textSize = dp(13.2f)
                modTextPaint.color = theme.accentText
                val fm = modTextPaint.fontMetrics
                canvas.drawText(key.label, cx, cy - (fm.ascent + fm.descent) * 0.5f, modTextPaint)
            }
            KeyKind.MODE_SWITCH -> {
                modTextPaint.textSize = dp(12.8f)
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
        val s = dp(8.8f)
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
                canvas.drawLine(cx - s * 0.5f, cy + s * 1.25f, cx + s * 0.5f, cy + s * 1.25f, iconPaint.apply {
                    this.color = color
                    strokeWidth = dp(2.0f)
                })
            }
        } else {
            iconPaint.color = color
            iconPaint.strokeWidth = dp(1.75f)
            canvas.drawPath(tempPath, iconPaint)
        }
    }

    private fun drawBackspaceIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val color = (theme.modText and 0x00FFFFFF) or (alpha shl 24)
        iconPaint.color = color
        iconPaint.strokeWidth = dp(1.7f)
        val w = dp(10.5f)
        val h = dp(7.4f)
        tempPath.reset()
        tempPath.moveTo(cx - w * 1.1f, cy)
        tempPath.lineTo(cx - w * 0.45f, cy - h)
        tempPath.lineTo(cx + w * 0.95f, cy - h)
        tempPath.lineTo(cx + w * 0.95f, cy + h)
        tempPath.lineTo(cx - w * 0.45f, cy + h)
        tempPath.close()
        canvas.drawPath(tempPath, iconPaint)

        val xOff = cx + w * 0.22f
        val xSize = dp(3.0f)
        canvas.drawLine(xOff - xSize, cy - xSize, xOff + xSize, cy + xSize, iconPaint)
        canvas.drawLine(xOff + xSize, cy - xSize, xOff - xSize, cy + xSize, iconPaint)
    }

    private fun drawEmojiIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val color = (theme.modText and 0x00FFFFFF) or (alpha shl 24)
        iconPaint.color = color
        iconPaint.strokeWidth = dp(1.6f)
        val r = dp(8.8f)
        canvas.drawCircle(cx, cy, r, iconPaint)
        iconFillPaint.color = color
        canvas.drawCircle(cx - dp(2.8f), cy - dp(2.1f), dp(1.1f), iconFillPaint)
        canvas.drawCircle(cx + dp(2.8f), cy - dp(2.1f), dp(1.1f), iconFillPaint)
        tempRect.set(cx - dp(4.2f), cy - dp(1.6f), cx + dp(4.2f), cy + dp(4.4f))
        canvas.drawArc(tempRect, 20f, 140f, false, iconPaint)
    }

    private fun drawGlideRibbon(canvas: Canvas, now: Long) {
        val count = glideTrail.size
        for (i in 1 until count) {
            val prev = glideTrail[i - 1]
            val curr = glideTrail[i]
            val age = (now - curr.timeMs).toFloat() / 360f
            val life = (1f - age).coerceIn(0f, 1f)
            val progress = i.toFloat() / count
            val widthPx = dp(2.2f + progress * 6.8f) * life

            val color = blendColor(theme.glideStart, theme.glideEnd, progress)
            // Soft outer halo
            glidePaint.color = (color and 0x00FFFFFF) or (((life * 75).toInt()) shl 24)
            glidePaint.strokeWidth = widthPx * 2.1f
            canvas.drawLine(prev.x, prev.y, curr.x, curr.y, glidePaint)
            // Luminous inner ribbon core
            glidePaint.color = (color and 0x00FFFFFF) or (((life * 225).toInt()) shl 24)
            glidePaint.strokeWidth = widthPx
            canvas.drawLine(prev.x, prev.y, curr.x, curr.y, glidePaint)
        }
    }

    private fun drawTeardropPopup(canvas: Canvas, key: KeyModel) {
        val kr = key.drawRect
        val popW = max(kr.width() * 1.42f, dp(44f))
        val popH = dp(48f)
        val cx = kr.centerX().coerceIn(popW * 0.5f + dp(4f), width - popW * 0.5f - dp(4f))
        val popTop = (kr.top - popH - dp(6f)).coerceAtLeast(dp(2f))
        val popRect = RectF(cx - popW * 0.5f, popTop, cx + popW * 0.5f, popTop + popH)
        val rad = dp(12f)

        // Subtle soft shadow
        popupShadowPaint.color = theme.popupShadow
        canvas.drawRoundRect(
            RectF(popRect.left, popRect.top + dp(3f), popRect.right, popRect.bottom + dp(3f)),
            rad, rad, popupShadowPaint
        )

        // Flat solid clean bubble (no border line, no gradient emboss)
        popupFillPaint.shader = null
        popupFillPaint.color = theme.popupTop
        canvas.drawRoundRect(popRect, rad, rad, popupFillPaint)

        glyphPaint.textSize = dp(27f)
        glyphPaint.color = theme.popupText
        val fm = glyphPaint.fontMetrics
        canvas.drawText(key.label, cx, popRect.centerY() - (fm.ascent + fm.descent) * 0.5f, glyphPaint)
    }

    private fun drawAccentPicker(canvas: Canvas, key: KeyModel) {
        val count = accentOptions.size
        val cellW = dp(36f)
        val pillW = cellW * count + dp(10f)
        val pillH = dp(48f)
        val startX = (key.drawRect.centerX() - pillW * 0.5f)
            .coerceIn(dp(6f), (width - pillW - dp(6f)).coerceAtLeast(dp(6f)))
        val topY = (key.drawRect.top - pillH - dp(8f)).coerceAtLeast(dp(2f))
        val pillRect = RectF(startX, topY, startX + pillW, topY + pillH)

        // Shadow
        popupShadowPaint.color = theme.popupShadow
        canvas.drawRoundRect(
            RectF(pillRect.left, pillRect.top + dp(4f), pillRect.right, pillRect.bottom + dp(4f)),
            dp(14f), dp(14f), popupShadowPaint
        )
        popupFillPaint.shader = LinearGradient(0f, pillRect.top, 0f, pillRect.bottom, theme.popupTop, theme.popupBottom, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(pillRect, dp(14f), dp(14f), popupFillPaint)
        popupBorderPaint.strokeWidth = dp(1f)
        popupBorderPaint.color = theme.popupBorder
        canvas.drawRoundRect(pillRect, dp(14f), dp(14f), popupBorderPaint)

        accentOptions.forEachIndexed { idx, opt ->
            val cellLeft = startX + dp(5f) + idx * cellW
            val cellRect = RectF(cellLeft, topY + dp(5f), cellLeft + cellW, topY + pillH - dp(5f))
            if (idx == selectedAccentIndex) {
                glowPaint.color = theme.accentStart
                canvas.drawRoundRect(cellRect, dp(10f), dp(10f), glowPaint)
                glyphPaint.color = theme.accentText
            } else {
                glyphPaint.color = theme.popupText
            }
            glyphPaint.textSize = dp(20f)
            val fm = glyphPaint.fontMetrics
            canvas.drawText(opt, cellRect.centerX(), cellRect.centerY() - (fm.ascent + fm.descent) * 0.5f, glyphPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pid = event.getPointerId(0)
                val x = event.x
                val y = event.y
                val key = findKeyAt(x, y) ?: return true

                primaryPointerId = pid
                activeKeys[pid] = key
                downKey = key
                downX = x
                downY = y
                popupKey = key
                isShowingAccents = false
                isTrackpadActive = false
                isGliding = false
                backspaceRepeatCount = 0

                listener?.onTactileEvent(
                    when (key.kind) {
                        KeyKind.SPACE -> TactileFeedbackEngine.EventKind.SPACE
                        KeyKind.BACKSPACE -> TactileFeedbackEngine.EventKind.BACKSPACE
                        KeyKind.RETURN -> TactileFeedbackEngine.EventKind.RETURN
                        else -> TactileFeedbackEngine.EventKind.KEY
                    }
                )

                handler.removeCallbacks(longPressRunnable)
                handler.removeCallbacks(backspaceRepeatRunnable)
                handler.removeCallbacks(popupDismissRunnable)
                // Failsafe auto-hide if a touch sequence is ever interrupted
                if (key.alternates.isEmpty()) {
                    handler.postDelayed(popupDismissRunnable, 420L)
                }

                when (key.kind) {
                    KeyKind.BACKSPACE -> {
                        listener?.onBackspace()
                        handler.postDelayed(backspaceRepeatRunnable, 360L)
                    }
                    KeyKind.SPACE -> {
                        handler.postDelayed(longPressRunnable, 280L)
                    }
                    else -> {
                        if (key.alternates.isNotEmpty()) {
                            handler.postDelayed(longPressRunnable, 390L)
                        }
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
                // Multi-touch fast rollover support
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val key = findKeyAt(event.getX(idx), event.getY(idx))
                if (key != null) {
                    activeKeys[pid] = key
                    listener?.onTactileEvent(TactileFeedbackEngine.EventKind.KEY)
                    if (key.kind == KeyKind.LETTER || key.kind == KeyKind.SYMBOL || key.kind == KeyKind.NUMBER) {
                        listener?.onKeyOutput(key.output)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pIdx = event.findPointerIndex(primaryPointerId)
                if (pIdx < 0) return true
                val x = event.getX(pIdx)
                val y = event.getY(pIdx)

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

                if (isShowingAccents && accentOptions.isNotEmpty()) {
                    val cellW = dp(36f)
                    val pillW = cellW * accentOptions.size + dp(10f)
                    val startX = (downKey!!.drawRect.centerX() - pillW * 0.5f)
                        .coerceIn(dp(6f), (width - pillW - dp(6f)).coerceAtLeast(dp(6f)))
                    val rel = ((x - startX - dp(5f)) / cellW).toInt()
                    val clamped = rel.coerceIn(0, accentOptions.lastIndex)
                    if (clamped != selectedAccentIndex) {
                        selectedAccentIndex = clamped
                        listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                        invalidate()
                    }
                    return true
                }

                val dist = hypot(x - downX, y - downY)

                // Instant horizontal slide on Spacebar activates precision cursor trackpad
                if (downKey?.kind == KeyKind.SPACE && settings.enableSpaceTrackpad && abs(x - downX) > dp(16f)) {
                    handler.removeCallbacks(longPressRunnable)
                    handler.removeCallbacks(popupDismissRunnable)
                    popupKey = null
                    isTrackpadActive = true
                    trackpadLastX = x
                    trackpadAccumulator = 0f
                    listener?.onTactileEvent(TactileFeedbackEngine.EventKind.TICK)
                    invalidate()
                    return true
                }

                // Activate Gboard Glide Typing ribbon when dragging across letters
                if (settings.enableGlideTyping && downKey?.kind == KeyKind.LETTER && dist > dp(16f)) {
                    handler.removeCallbacks(longPressRunnable)
                    handler.removeCallbacks(popupDismissRunnable)
                    isGliding = true
                    popupKey = null
                    glideTrail.add(TrailPoint(x, y, SystemClock.uptimeMillis()))
                    invalidate()
                    return true
                }

                // Slide-to-change target key cleanly when not gliding
                if (!isGliding && downKey?.kind != KeyKind.BACKSPACE) {
                    val overKey = findKeyAt(x, y)
                    if (overKey != null && overKey.id != downKey?.id && overKey.kind == KeyKind.LETTER) {
                        activeKeys[primaryPointerId] = overKey
                        popupKey = overKey
                        downKey = overKey
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                handler.removeCallbacks(backspaceRepeatRunnable)
                handler.removeCallbacks(popupDismissRunnable)

                val key = downKey
                val wasTrackpad = isTrackpadActive
                val wasAccents = isShowingAccents
                val wasGliding = isGliding

                if (event.actionMasked == MotionEvent.ACTION_UP && key != null) {
                    when {
                        wasTrackpad -> {
                            // Cursor already moved live during drag
                        }
                        wasAccents && accentOptions.isNotEmpty() -> {
                            listener?.onKeyOutput(accentOptions[selectedAccentIndex])
                        }
                        wasGliding && glideTrail.size >= 3 -> {
                            val pts = glideTrail.map { PointF(it.x, it.y) }
                            listener?.onGlideWord(pts, keyCenters.toMap(), keyUnitWidth)
                        }
                        else -> handleSingleKeyCommit(key)
                    }
                }

                activeKeys.clear()
                primaryPointerId = -1
                downKey = null
                isTrackpadActive = false
                isShowingAccents = false
                isGliding = false
                accentOptions = emptyList()
                if (event.actionMasked == MotionEvent.ACTION_CANCEL || wasAccents || wasGliding || wasTrackpad) {
                    popupKey = null
                    popupAlpha = 0f
                } else {
                    // Brief graceful auto-dismiss backup so popup never lingers
                    handler.postDelayed(popupDismissRunnable, 95L)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pid = event.getPointerId(event.actionIndex)
                activeKeys.remove(pid)
                if (pid == primaryPointerId) {
                    handler.removeCallbacks(popupDismissRunnable)
                    popupKey = null
                    popupAlpha = 0f
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            handler.removeCallbacksAndMessages(null)
            activeKeys.clear()
            downKey = null
            popupKey = null
            popupAlpha = 0f
            isShowingAccents = false
            isTrackpadActive = false
            invalidate()
        }
    }

    private fun handleSingleKeyCommit(key: KeyModel) {
        val now = SystemClock.uptimeMillis()
        when (key.kind) {
            KeyKind.LETTER, KeyKind.SYMBOL, KeyKind.NUMBER -> {
                listener?.onKeyOutput(key.output)
            }
            KeyKind.SPACE -> {
                if (settings.doubleSpacePeriod && now - lastTapSpaceTime < 340L) {
                    lastTapSpaceTime = 0L
                    listener?.onSpacebarDoubleTap()
                } else {
                    lastTapSpaceTime = now
                    listener?.onKeyOutput(" ")
                }
            }
            KeyKind.BACKSPACE -> {
                // Already deleted on ACTION_DOWN for zero perceived latency
            }
            KeyKind.RETURN -> {
                listener?.onReturn()
            }
            KeyKind.EMOJI -> {
                listener?.onEmojiPanelRequested()
            }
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
        // Fallback: nearest key center within horizontal row band
        var closest: KeyModel? = null
        var minDist = Float.MAX_VALUE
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

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }
}
