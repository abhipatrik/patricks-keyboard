package com.aurelia.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import com.aurelia.keyboard.theme.AureliaThemeSpec
import com.aurelia.keyboard.theme.AureliaThemes
import kotlin.math.max

/**
 * Dedicated full-height transparent overlay drawn ABOVE BOTH the suggestion strip
 * and the keyboard canvas. Guarantees Row 1 (q–p) and Number Row (1–0) key popups
 * float visibly above the finger with ZERO clipping or clamping!
 */
class KeyPopupOverlayView(context: Context) : View(context) {

    private var theme: AureliaThemeSpec = AureliaThemes.SYSTEM_ADAPTIVE
    private var label: String? = null
    private val anchorRect = RectF()
    private var alpha = 0f
    private var isHolding = false
    private var lastFrameTime = 0L

    private val density = resources.displayMetrics.density
    private val dp: (Float) -> Float = { it * density }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setTheme(spec: AureliaThemeSpec) {
        this.theme = spec
        invalidate()
    }

    fun show(label: String, keyRectInOverlay: RectF) {
        this.label = label
        this.anchorRect.set(keyRectInOverlay)
        this.isHolding = true
        this.alpha = 1f
        this.lastFrameTime = SystemClock.uptimeMillis()
        invalidate()
    }

    fun hide(immediate: Boolean = false) {
        this.isHolding = false
        if (immediate) {
            this.label = null
            this.alpha = 0f
            invalidate()
        } else {
            this.lastFrameTime = SystemClock.uptimeMillis()
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val text = label ?: return
        if (alpha <= 0.01f) {
            label = null
            return
        }

        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameTime == 0L) 0.016f else ((now - lastFrameTime) / 1000f).coerceIn(0.001f, 0.05f)
        lastFrameTime = now

        if (!isHolding) {
            alpha -= dt * 11f
            if (alpha <= 0.02f) {
                alpha = 0f
                label = null
                return
            }
            postInvalidateOnAnimation()
        }

        val popW = max(anchorRect.width() * 1.44f, dp(46f))
        val popH = dp(52f)
        val cx = anchorRect.centerX().coerceIn(popW * 0.5f + dp(4f), (width - popW * 0.5f - dp(4f)).coerceAtLeast(popW * 0.5f + dp(4f)))
        // Always float cleanly ABOVE the tapped key — even for Row 1 (overlapping suggestion bar)!
        val popBottom = anchorRect.top - dp(5f)
        val popTop = (popBottom - popH).coerceAtLeast(dp(2f))
        val rect = RectF(cx - popW * 0.5f, popTop, cx + popW * 0.5f, popTop + popH)
        val rad = dp(16f)

        val a = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.saveLayerAlpha(null, a)

        // Soft diffused liquid-glass shadow
        shadowPaint.color = if (theme.isLight) 0x260F172A else 0x66000000
        canvas.drawRoundRect(
            RectF(rect.left, rect.top + dp(3f), rect.right, rect.bottom + dp(3.5f)),
            rad, rad, shadowPaint
        )

        // Luminous Liquid Glass fill
        val topGlass = if (theme.isLight) 0xF8FFFFFF.toInt() else blend(theme.keyTop, 0xFFFFFFFF.toInt(), 0.22f)
        val botGlass = if (theme.isLight) 0xEEF1F5F9.toInt() else blend(theme.keyTop, 0xFF000000.toInt(), 0.08f)
        fillPaint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, topGlass, botGlass, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, rad, rad, fillPaint)

        // Crisp optical glass rim (bright top catchlight -> softer edge -> bright bottom bounce)
        rimPaint.strokeWidth = dp(1.05f)
        val rimTop = if (theme.isLight) 0xFFFFFFFF.toInt() else 0x85FFFFFF.toInt()
        val rimMid = if (theme.isLight) 0x33000000 else 0x22FFFFFF
        val rimBot = if (theme.isLight) 0xCCFFFFFF.toInt() else 0x55FFFFFF
        rimPaint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, intArrayOf(rimTop, rimMid, rimBot), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, rad, rad, rimPaint)

        textPaint.textSize = dp(28f)
        textPaint.color = theme.keyText
        val fm = textPaint.fontMetrics
        canvas.drawText(text, cx, rect.centerY() - (fm.ascent + fm.descent) * 0.5f, textPaint)

        canvas.restore()
    }

    private fun blend(c1: Int, c2: Int, t: Float): Int {
        val inv = 1f - t
        val r = (((c1 shr 16) and 0xFF) * inv + ((c2 shr 16) and 0xFF) * t).toInt()
        val g = (((c1 shr 8) and 0xFF) * inv + ((c2 shr 8) and 0xFF) * t).toInt()
        val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
