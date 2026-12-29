package com.aurelia.keyboard.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Optical liquid-glass ruler dial scrubber with a centered magnified stadium loupe,
 * chromatic prism refraction on the ticks hugging the curved lens edges,
 * and a luminous amber/gold center needle and numeric readout.
 */
@Composable
fun OpticalGlassDialSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float> = 0.05f..1.0f,
    enabled: Boolean = true,
    isLight: Boolean = false,
    displayScale: Float = 100f,
    tickUnitStep: Float = 2f,
    tapDeltaUnits: Int = 5,
    dpPerUnit: Dp = 4.2.dp,
    detentEvery: Int = 2,
    onValueChange: (Float) -> Unit,
    onStepPreview: ((Float) -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    height: Dp = 78.dp,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val dpPerUnitPx = with(density) { dpPerUnit.toPx() }

    val minVal = valueRange.start
    val maxVal = valueRange.endInclusive
    val minUnit = (minVal * displayScale).roundToInt()
    val maxUnit = (maxVal * displayScale).roundToInt()

    var isDragging by remember { mutableStateOf(false) }
    var dragUnits by remember { mutableFloatStateOf((value * displayScale).coerceIn(minUnit.toFloat(), maxUnit.toFloat())) }
    var lastDetentInt by remember { mutableIntStateOf((value * displayScale).roundToInt()) }
    var lastPreviewStep by remember { mutableIntStateOf((value * displayScale).roundToInt() / 10) }

    // Keep latest callbacks/values readable inside gesture coroutines.
    val currentValue by rememberUpdatedState(value)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnStepPreview by rememberUpdatedState(onStepPreview)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)

    val displayedUnits = if (isDragging) {
        dragUnits
    } else {
        (value * displayScale).coerceIn(minUnit.toFloat(), maxUnit.toFloat())
    }
    val displayedInt = displayedUnits.roundToInt().coerceIn(minUnit, maxUnit)

    val goldPrimary by animateColorAsState(
        targetValue = when {
            !enabled && isLight -> Color(0xFF94A3B8)
            !enabled -> Color(0xFF71717A)
            isLight -> Color(0xFFD97706)
            else -> Color(0xFFFFD60A)
        },
        animationSpec = tween(220),
        label = "dialGold"
    )
    val needlePrimary by animateColorAsState(
        targetValue = when {
            !enabled && isLight -> Color(0xFF94A3B8)
            !enabled -> Color(0xFF71717A)
            isLight -> Color(0xFFF59E0B)
            else -> Color(0xFFFFD60A)
        },
        animationSpec = tween(220),
        label = "dialNeedle"
    )
    val goldCore by animateColorAsState(
        targetValue = when {
            !enabled && isLight -> Color(0xFFCBD5E1)
            !enabled -> Color(0xFFA1A1AA)
            isLight -> Color(0xFFFEF3C7)
            else -> Color(0xFFFEF9C3)
        },
        animationSpec = tween(220),
        label = "dialGoldCore"
    )
    val outerTopColor by animateColorAsState(
        targetValue = if (isLight) Color(0xFFF1F4F9) else Color(0xFF0A0A0D),
        animationSpec = tween(220),
        label = "dialOuterTop"
    )
    val outerBottomColor by animateColorAsState(
        targetValue = if (isLight) Color(0xFFE4E9F2) else Color(0xFF020203),
        animationSpec = tween(220),
        label = "dialOuterBottom"
    )
    val loupeTopColor by animateColorAsState(
        targetValue = if (isLight) Color(0xFFFFFFFF) else Color(0xFF1D1D22),
        animationSpec = tween(220),
        label = "dialLoupeTop"
    )
    val loupeMidColor by animateColorAsState(
        targetValue = if (isLight) Color(0xFFF8FAFC) else Color(0xFF141418),
        animationSpec = tween(220),
        label = "dialLoupeMid"
    )
    val loupeBottomColor by animateColorAsState(
        targetValue = if (isLight) Color(0xFFEBEEF5) else Color(0xFF0A0A0D),
        animationSpec = tween(220),
        label = "dialLoupeBottom"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(percent = 50))
            .pointerInput(minUnit, maxUnit, dpPerUnitPx, displayScale, tapDeltaUnits) {
                detectTapGestures { offset ->
                    if (!currentEnabled) return@detectTapGestures
                    val delta = if (offset.x < size.width * 0.5f) -tapDeltaUnits else tapDeltaUnits
                    val currInt = (currentValue * displayScale).roundToInt()
                    val nextInt = (currInt + delta).coerceIn(minUnit, maxUnit)
                    val nextVal = (nextInt / displayScale).coerceIn(minVal, maxVal)
                    if (nextInt != currInt) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        currentOnValueChange(nextVal)
                        currentOnFinished?.invoke()
                    }
                }
            }
            .pointerInput(minUnit, maxUnit, dpPerUnitPx, displayScale, detentEvery) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        if (!currentEnabled) return@detectHorizontalDragGestures
                        isDragging = true
                        val startUnits = (currentValue * displayScale).coerceIn(minUnit.toFloat(), maxUnit.toFloat())
                        dragUnits = startUnits
                        lastDetentInt = startUnits.roundToInt()
                        lastPreviewStep = lastDetentInt / 10
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (!currentEnabled) return@detectHorizontalDragGestures
                        change.consume()
                        // Natural tape-measure dial direction: drag left reveals higher values on right.
                        val nextUnits = (dragUnits - (dragAmount / dpPerUnitPx))
                            .coerceIn(minUnit.toFloat(), maxUnit.toFloat())
                        dragUnits = nextUnits
                        val rounded = nextUnits.roundToInt().coerceIn(minUnit, maxUnit)
                        val clampedFloat = (nextUnits / displayScale).coerceIn(minVal, maxVal)
                        currentOnValueChange(clampedFloat)
                        if (rounded != lastDetentInt) {
                            lastDetentInt = rounded
                            if (detentEvery <= 1 || rounded % detentEvery == 0) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            val stepBucket = rounded / 10
                            if (stepBucket != lastPreviewStep) {
                                lastPreviewStep = stepBucket
                                currentOnStepPreview?.invoke(clampedFloat)
                            }
                        }
                    },
                    onDragEnd = {
                        if (!isDragging) return@detectHorizontalDragGestures
                        isDragging = false
                        val snapped = dragUnits.roundToInt().coerceIn(minUnit, maxUnit)
                        currentOnValueChange((snapped / displayScale).coerceIn(minVal, maxVal))
                        currentOnFinished?.invoke()
                    },
                    onDragCancel = {
                        isDragging = false
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val centerX = w * 0.5f
            val outerRadius = h * 0.5f

            val outerPath = Path().apply {
                addRoundRect(RoundRect(Rect(0f, 0f, w, h), CornerRadius(outerRadius, outerRadius)))
            }

            val loupeW = (w * 0.58f).coerceIn(h * 1.45f, h * 2.50f)
            val loupeH = h - 2.dp.toPx()
            val loupeLeft = centerX - loupeW * 0.5f
            val loupeTop = (h - loupeH) * 0.5f
            val loupeHalfW = loupeW * 0.5f
            val loupeRadius = loupeH * 0.5f
            val loupePath = Path().apply {
                addRoundRect(
                    RoundRect(
                        Rect(loupeLeft, loupeTop, loupeLeft + loupeW, loupeTop + loupeH),
                        CornerRadius(loupeRadius, loupeRadius)
                    )
                )
            }

            // Ruler scale parameters
            val tickSpacingPx = 11.5.dp.toPx()
            val tickBottomOuter = h * 0.72f
            val tickHeightOuter = h * 0.125f
            val tickBottomInner = h * 0.75f
            val tickHeightInner = h * 0.17f
            val outerStroke = 1.45.dp.toPx()
            val innerStroke = 1.95.dp.toPx()
            val alphaScale = if (enabled) 1f else 0.42f

            // 1. Matte black (dark mode) or frosted porcelain white (light mode) outer capsule
            clipPath(outerPath) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(outerTopColor, outerBottomColor),
                        startY = 0f,
                        endY = h
                    )
                )

                // 2. Outer dim ticks fading toward capsule edges
                val outerTickBase = if (isLight) Color(0xFF334155) else Color(0xFFE5E7EB)
                val visibleSpanUnits = (w * 0.6f / tickSpacingPx) * tickUnitStep
                val startTick = floor((displayedUnits - visibleSpanUnits) / tickUnitStep).toInt()
                val endTick = ceil((displayedUnits + visibleSpanUnits) / tickUnitStep).toInt()

                for (tIdx in startTick..endTick) {
                    val unitVal = tIdx * tickUnitStep
                    if (unitVal < minUnit - tickUnitStep || unitVal > maxUnit + tickUnitStep) continue
                    val deltaUnits = unitVal - displayedUnits
                    val dx = (deltaUnits / tickUnitStep) * tickSpacingPx
                    if (abs(dx) < loupeHalfW * 0.90f) continue
                    val x = centerX + dx
                    if (x < -10f || x > w + 10f) continue

                    val normEdge = (abs(dx) / (w * 0.50f)).coerceIn(0f, 1f)
                    val edgeFade = (1f - normEdge.pow(1.65f)).coerceIn(0f, 1f)
                    val outOfRange = if (unitVal < minUnit || unitVal > maxUnit) 0.18f else 1f
                    val isMajor = (tIdx % 5 == 0)
                    val th = if (isMajor) tickHeightOuter * 1.12f else tickHeightOuter
                    val tickAlpha = ((if (isLight) 0.58f else 0.78f) * edgeFade * outOfRange * alphaScale).coerceIn(0f, 1f)
                    if (tickAlpha > 0.02f) {
                        drawLine(
                            color = outerTickBase.copy(alpha = tickAlpha),
                            start = Offset(x, tickBottomOuter - th),
                            end = Offset(x, tickBottomOuter),
                            strokeWidth = outerStroke,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            // Outer capsule hairline border
            drawPath(
                path = outerPath,
                color = if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f),
                style = Stroke(width = 0.9.dp.toPx())
            )

            // 3. Liquid-glass stadium loupe (smoked glass in dark mode, clear crystal glass in light mode)
            clipPath(loupePath) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(loupeTopColor, loupeMidColor, loupeBottomColor),
                        startY = loupeTop,
                        endY = loupeTop + loupeH
                    ),
                    topLeft = Offset(loupeLeft, loupeTop),
                    size = Size(loupeW, loupeH)
                )

                // Soft glass specular dome wash near top
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (isLight) 0.75f else 0.09f),
                            Color.Transparent
                        ),
                        center = Offset(centerX, loupeTop + loupeH * 0.12f),
                        radius = loupeW * 0.48f
                    ),
                    topLeft = Offset(loupeLeft, loupeTop - loupeH * 0.35f),
                    size = Size(loupeW, loupeH * 0.85f)
                )

                // Subtle bottom-left and bottom-right prism aura hugging curved glass walls
                if (enabled) {
                    val blueAura = if (isLight) 0.15f else 0.24f
                    val cyanAura = if (isLight) 0.07f else 0.10f
                    val redAura = if (isLight) 0.12f else 0.20f
                    val orangeAura = if (isLight) 0.06f else 0.10f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF2563EB).copy(alpha = blueAura),
                                Color(0xFF38BDF8).copy(alpha = cyanAura),
                                Color.Transparent
                            ),
                            center = Offset(loupeLeft + loupeRadius * 0.25f, loupeTop + loupeH * 0.72f),
                            radius = loupeRadius * 0.95f
                        ),
                        radius = loupeRadius * 0.95f,
                        center = Offset(loupeLeft + loupeRadius * 0.25f, loupeTop + loupeH * 0.72f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFEF4444).copy(alpha = redAura),
                                Color(0xFFF97316).copy(alpha = orangeAura),
                                Color.Transparent
                            ),
                            center = Offset(loupeLeft + loupeRadius * 0.56f, loupeTop + loupeH * 0.82f),
                            radius = loupeRadius * 0.72f
                        ),
                        radius = loupeRadius * 0.72f,
                        center = Offset(loupeLeft + loupeRadius * 0.56f, loupeTop + loupeH * 0.82f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF2563EB).copy(alpha = blueAura),
                                Color(0xFF38BDF8).copy(alpha = cyanAura),
                                Color.Transparent
                            ),
                            center = Offset(loupeLeft + loupeW - loupeRadius * 0.25f, loupeTop + loupeH * 0.72f),
                            radius = loupeRadius * 0.95f
                        ),
                        radius = loupeRadius * 0.95f,
                        center = Offset(loupeLeft + loupeW - loupeRadius * 0.25f, loupeTop + loupeH * 0.72f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFEF4444).copy(alpha = redAura),
                                Color(0xFFF97316).copy(alpha = orangeAura),
                                Color.Transparent
                            ),
                            center = Offset(loupeLeft + loupeW - loupeRadius * 0.56f, loupeTop + loupeH * 0.82f),
                            radius = loupeRadius * 0.72f
                        ),
                        radius = loupeRadius * 0.72f,
                        center = Offset(loupeLeft + loupeW - loupeRadius * 0.56f, loupeTop + loupeH * 0.82f)
                    )
                }

                // 4. Magnified + Chromatically Refracted Ticks inside the glass lens
                val innerTickCore = if (isLight) Color(0xFF0F172A) else Color(0xFFF8FAFC)
                val prismBlueColor = if (isLight) Color(0xFF0284C7) else Color(0xFF38BDF8)
                val prismRedColor = if (isLight) Color(0xFFEA580C) else Color(0xFFF97316)
                val prismBlend = if (isLight) BlendMode.Multiply else BlendMode.Screen

                val innerSpanUnits = (loupeHalfW * 1.25f / tickSpacingPx) * tickUnitStep
                val startInner = floor((displayedUnits - innerSpanUnits) / tickUnitStep).toInt()
                val endInner = ceil((displayedUnits + innerSpanUnits) / tickUnitStep).toInt()

                for (tIdx in startInner..endInner) {
                    val unitVal = tIdx * tickUnitStep
                    if (unitVal < minUnit - tickUnitStep || unitVal > maxUnit + tickUnitStep) continue
                    val deltaUnits = unitVal - displayedUnits
                    val rawDx = (deltaUnits / tickUnitStep) * tickSpacingPx
                    val norm = rawDx / loupeHalfW
                    val absN = abs(norm)
                    if (absN > 1.08f) continue

                    val outOfRange = if (unitVal < minUnit || unitVal > maxUnit) 0.18f else 1f
                    // Gentle fisheye stretch inside lens center, compressing slightly at outer curved glass wall
                    val magnifiedDx = if (absN < 0.72f) {
                        rawDx * 1.15f
                    } else {
                        val edgeT = ((absN - 0.72f) / 0.36f).coerceIn(0f, 1f)
                        sign(rawDx) * (loupeHalfW * 0.828f + edgeT * loupeHalfW * 0.19f)
                    }
                    val x = centerX + magnifiedDx
                    val isMajor = (tIdx % 5 == 0)
                    val th = (if (isMajor) tickHeightInner * 1.10f else tickHeightInner) *
                        (1.06f - absN * 0.12f)
                    val yTop = tickBottomInner - th
                    val yBot = tickBottomInner

                    // Near the curved left/right glass walls: bend ticks & split cyan/orange prism channels
                    if (absN >= 0.56f) {
                        val bendStrength = ((absN - 0.56f) / 0.44f).coerceIn(0f, 1f)
                        val sideSign = sign(norm)
                        val bendPx = bendStrength * 11.dp.toPx() * sideSign
                        val shiftPx = bendStrength * 3.1.dp.toPx()
                        val bendAlpha = (0.92f * (1f - (absN - 0.86f).coerceAtLeast(0f) * 3.0f) * outOfRange * alphaScale)
                            .coerceIn(0f, 1f)
                        val tickPath = Path().apply {
                            moveTo(x - bendPx * 0.55f, yTop - bendStrength * 3.dp.toPx())
                            quadraticTo(
                                x - bendPx * 0.08f,
                                (yTop + yBot) * 0.52f,
                                x + bendPx * 0.85f,
                                yBot + bendStrength * 4.dp.toPx()
                            )
                        }
                        if (enabled && bendAlpha > 0.04f) {
                            // Outer cyan/blue refracted fringe
                            val bluePath = Path().apply {
                                moveTo(x + sideSign * shiftPx - bendPx * 0.55f, yTop - bendStrength * 3.dp.toPx())
                                quadraticTo(
                                    x + sideSign * shiftPx - bendPx * 0.08f,
                                    (yTop + yBot) * 0.52f,
                                    x + sideSign * shiftPx + bendPx * 0.90f,
                                    yBot + bendStrength * 4.dp.toPx()
                                )
                            }
                            drawPath(
                                path = bluePath,
                                color = prismBlueColor.copy(alpha = 0.82f * bendAlpha),
                                style = Stroke(width = innerStroke * 1.15f, cap = StrokeCap.Round),
                                blendMode = prismBlend
                            )
                            // Inner warm orange/red refracted fringe
                            val redPath = Path().apply {
                                moveTo(x - sideSign * shiftPx * 0.85f - bendPx * 0.55f, yTop - bendStrength * 3.dp.toPx())
                                quadraticTo(
                                    x - sideSign * shiftPx * 0.85f - bendPx * 0.08f,
                                    (yTop + yBot) * 0.52f,
                                    x - sideSign * shiftPx * 0.85f + bendPx * 0.80f,
                                    yBot + bendStrength * 4.dp.toPx()
                                )
                            }
                            drawPath(
                                path = redPath,
                                color = prismRedColor.copy(alpha = 0.78f * bendAlpha),
                                style = Stroke(width = innerStroke * 1.1f, cap = StrokeCap.Round),
                                blendMode = prismBlend
                            )
                        }
                        if (bendAlpha > 0.04f) {
                            drawPath(
                                path = tickPath,
                                color = innerTickCore.copy(alpha = (if (isLight) 0.88f else 0.95f) * bendAlpha),
                                style = Stroke(width = innerStroke, cap = StrokeCap.Round)
                            )
                        }
                    } else {
                        // Crisp flat magnified tick inside central lens
                        val centerAlpha = ((if (isLight) 0.84f else 0.94f) * outOfRange * alphaScale).coerceIn(0f, 1f)
                        drawLine(
                            color = innerTickCore.copy(alpha = centerAlpha),
                            start = Offset(x, yTop),
                            end = Offset(x, yBot),
                            strokeWidth = innerStroke,
                            cap = StrokeCap.Round
                        )
                    }
                }

                // 5. Center glowing golden needle bar inside the loupe
                val needleW = 5.5.dp.toPx()
                val needleH = h * 0.36f
                val needleTop = h - needleH - 5.5.dp.toPx()
                val needleLeft = centerX - needleW * 0.5f

                if (enabled) {
                    // Wide warm ambient glow
                    drawRoundRect(
                        color = (if (isLight) Color(0xFFF59E0B) else Color(0xFFFACC15)).copy(alpha = if (isLight) 0.18f else 0.22f),
                        topLeft = Offset(needleLeft - 4.5.dp.toPx(), needleTop - 3.dp.toPx()),
                        size = Size(needleW + 9.dp.toPx(), needleH + 6.dp.toPx()),
                        cornerRadius = CornerRadius(needleW, needleW)
                    )
                    // Tight bright halo
                    drawRoundRect(
                        color = (if (isLight) Color(0xFFD97706) else Color(0xFFFDE047)).copy(alpha = if (isLight) 0.26f else 0.38f),
                        topLeft = Offset(needleLeft - 1.8.dp.toPx(), needleTop - 1.2.dp.toPx()),
                        size = Size(needleW + 3.6.dp.toPx(), needleH + 2.4.dp.toPx()),
                        cornerRadius = CornerRadius(needleW * 0.75f, needleW * 0.75f)
                    )
                }

                // Main needle body
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            needlePrimary.copy(alpha = 0.94f),
                            goldCore,
                            needlePrimary.copy(alpha = 0.94f)
                        ),
                        startX = needleLeft,
                        endX = needleLeft + needleW
                    ),
                    topLeft = Offset(needleLeft, needleTop),
                    size = Size(needleW, needleH),
                    cornerRadius = CornerRadius(needleW * 0.5f, needleW * 0.5f)
                )

                // Crisp inner vertical specular filament
                drawRoundRect(
                    color = goldCore.copy(alpha = if (enabled) 0.95f else 0.55f),
                    topLeft = Offset(centerX - needleW * 0.17f, needleTop + 2.dp.toPx()),
                    size = Size(needleW * 0.34f, needleH - 4.dp.toPx()),
                    cornerRadius = CornerRadius(needleW * 0.2f, needleW * 0.2f)
                )
            }

            // 6. Glass loupe crisp perimeter rim highlight
            drawPath(
                path = loupePath,
                brush = Brush.verticalGradient(
                    colors = if (isLight) {
                        listOf(
                            Color.White.copy(alpha = 0.92f),
                            Color.Black.copy(alpha = 0.10f),
                            Color.Black.copy(alpha = 0.15f)
                        )
                    } else {
                        listOf(
                            Color.White.copy(alpha = 0.28f),
                            Color.White.copy(alpha = 0.08f),
                            Color.White.copy(alpha = 0.16f)
                        )
                    },
                    startY = loupeTop,
                    endY = loupeTop + loupeH
                ),
                style = Stroke(width = 1.0.dp.toPx())
            )
        }

        // Numeric tabular readout positioned inside upper half of the glass loupe
        Text(
            text = "$displayedInt",
            color = goldPrimary,
            fontSize = if (height < 75.dp) 20.sp else 21.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = height * 0.095f)
        )
    }
}
