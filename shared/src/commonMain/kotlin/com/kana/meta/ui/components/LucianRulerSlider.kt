/* Lucian UX/UI Prompt #464 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#464 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.platform.PlatformTime
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

private const val UNICODE_MINUS = "\u2212"
private const val TICK_PULSE_DURATION_MS = 320
private const val TICK_PULSE_PEAK_MS = 128
private const val TICK_PULSE_PEAK_SCALE = 1.09f
private const val RUBBER_BAND_FACTOR = 0.35f
private const val COAST_DECAY_BASE = 0.0022
private const val COAST_BOUNDARY_PULL = 120f
private const val COAST_TO_SNAP_VEL = 3.2f
private const val SNAP_LOOKAHEAD_SEC = 0.08f
private const val SNAP_STIFFNESS = 260f
private const val SNAP_DAMPING = 17f
private const val SNAP_POS_EPS = 0.002f
private const val SNAP_VEL_EPS = 0.01f
private const val SUBSTEPS = 4

private val RulerTickGapDp = 8.dp
private val RulerViewportShape = RoundedCornerShape(10.dp)
private val AxisBayShape = RoundedCornerShape(14.dp)

private enum class RulerPhysicsMode { REST, DRAG, COAST, SNAP }

internal fun computeRulerEdgeAlpha(u: Float): Float {
    val clamped = u.coerceIn(0f, 1f)
    return when {
        clamped < 0.24f -> {
            val t = (clamped / 0.24f).coerceIn(0f, 1f)
            t * t * (3f - 2f * t)
        }
        clamped > 0.76f -> {
            val t = ((1f - clamped) / 0.24f).coerceIn(0f, 1f)
            t * t * (3f - 2f * t)
        }
        else -> 1f
    }
}

internal fun applyRulerRubberBand(rawPos: Float, min: Float, max: Float): Float {
    return when {
        rawPos < min -> min + (rawPos - min) * RUBBER_BAND_FACTOR
        rawPos > max -> max + (rawPos - max) * RUBBER_BAND_FACTOR
        else -> rawPos
    }
}

internal fun formatSignedAxisValue(value: Int, suffix: String = ""): String {
    return when {
        value > 0 -> "+$value$suffix"
        value < 0 -> "$UNICODE_MINUS${abs(value)}$suffix"
        else -> "0$suffix"
    }
}

@Composable
fun LucianRulerSlider(
    label: String,
    value: Int,
    valueRange: IntRange,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    defaultValue: Int = 0,
    majorTickStep: Int = 10,
    valueFormatter: (Int) -> String = { formatSignedAxisValue(it) },
    onReset: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val tickGapPx = with(density) { RulerTickGapDp.toPx() }.coerceAtLeast(1f)
    val minF = valueRange.first.toFloat()
    val maxF = valueRange.last.toFloat()
    val isModified = value != defaultValue

    var pos by remember { mutableFloatStateOf(value.toFloat().coerceIn(minF, maxF)) }
    var vel by remember { mutableFloatStateOf(0f) }
    var target by remember { mutableFloatStateOf(value.toFloat().coerceIn(minF, maxF)) }
    var mode by remember { mutableStateOf(RulerPhysicsMode.REST) }
    var lastEmitted by remember { mutableIntStateOf(value) }
    val pulseAnim = remember { Animatable(1f) }
    var pulseNonce by remember { mutableIntStateOf(0) }
    val latestOnChange by rememberUpdatedState(onValueChange)

    LaunchedEffect(value) {
        if (mode == RulerPhysicsMode.REST && abs(value.toFloat() - pos) > 0.5f) {
            pos = value.toFloat().coerceIn(minF, maxF)
            target = pos
            lastEmitted = value
        }
    }

    LaunchedEffect(pulseNonce, reduceMotion) {
        if (pulseNonce <= 0 || reduceMotion) {
            pulseAnim.snapTo(1f)
            return@LaunchedEffect
        }
        pulseAnim.snapTo(1f)
        pulseAnim.animateTo(
            targetValue = 1f,
            animationSpec = keyframes {
                durationMillis = TICK_PULSE_DURATION_MS
                1f at 0 using LucianMotionTokens.Ease
                TICK_PULSE_PEAK_SCALE at TICK_PULSE_PEAK_MS using LucianMotionTokens.Ease
                1f at TICK_PULSE_DURATION_MS
            }
        )
    }

    LaunchedEffect(mode, reduceMotion) {
        if (mode == RulerPhysicsMode.REST || mode == RulerPhysicsMode.DRAG) return@LaunchedEffect
        if (reduceMotion) {
            pos = target.coerceIn(minF, maxF)
            vel = 0f
            mode = RulerPhysicsMode.REST
            return@LaunchedEffect
        }
        var lastNanos = 0L
        while (mode == RulerPhysicsMode.COAST || mode == RulerPhysicsMode.SNAP) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) {
                    lastNanos = frameNanos
                    return@withFrameNanos
                }
                val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
                lastNanos = frameNanos
                val subDt = dt / SUBSTEPS
                repeat(SUBSTEPS) {
                    if (mode == RulerPhysicsMode.COAST) {
                        val decay = COAST_DECAY_BASE.pow(subDt.toDouble()).toFloat()
                        vel *= decay
                        if (pos < minF) {
                            vel += (minF - pos) * COAST_BOUNDARY_PULL * subDt
                        } else if (pos > maxF) {
                            vel += (maxF - pos) * COAST_BOUNDARY_PULL * subDt
                        }
                        pos += vel * subDt
                        if (abs(vel) < COAST_TO_SNAP_VEL && pos in (minF - 0.5f)..(maxF + 0.5f)) {
                            target = (pos + vel * SNAP_LOOKAHEAD_SEC).roundToInt().toFloat().coerceIn(minF, maxF)
                            mode = RulerPhysicsMode.SNAP
                        }
                    } else if (mode == RulerPhysicsMode.SNAP) {
                        val disp = pos - target
                        val accel = -SNAP_STIFFNESS * disp - SNAP_DAMPING * vel
                        vel += accel * subDt
                        pos += vel * subDt
                        if (abs(disp) < SNAP_POS_EPS && abs(vel) < SNAP_VEL_EPS) {
                            pos = target
                            vel = 0f
                            mode = RulerPhysicsMode.REST
                        }
                    }
                }
                val rounded = pos.roundToInt().coerceIn(valueRange.first, valueRange.last)
                if (rounded != lastEmitted) {
                    lastEmitted = rounded
                    pulseNonce += 1
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    latestOnChange(rounded)
                }
            }
        }
    }

    val tickColor = fluent.textTertiary
    val majorTickColor = fluent.textSecondary
    val accentColor = fluent.accent
    val defaultTickColor = fluent.borderStrong

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = AxisBayShape,
        color = fluent.surface,
        border = BorderStroke(1.dp, if (isModified) fluent.accent.copy(alpha = 0.45f) else fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isModified && onReset != null) {
                        Text(
                            text = "Reset",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    pos = defaultValue.toFloat()
                                    target = pos
                                    vel = 0f
                                    mode = RulerPhysicsMode.REST
                                    lastEmitted = defaultValue
                                    onReset()
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isModified) fluent.accentContainer else fluent.sunken,
                        border = BorderStroke(
                            1.dp,
                            if (isModified) fluent.accent.copy(alpha = 0.45f) else fluent.border
                        ),
                        modifier = Modifier.graphicsLayer {
                            val s = pulseAnim.value
                            scaleX = s
                            scaleY = s
                        }
                    ) {
                        Text(
                            text = valueFormatter(value),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = if (isModified) fluent.accent else fluent.textSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(RulerViewportShape)
                        .clipToBounds()
                        .semantics {
                            contentDescription = "$label slider"
                            progressBarRangeInfo = ProgressBarRangeInfo(
                                current = value.toFloat(),
                                range = minF..maxF,
                                steps = (valueRange.last - valueRange.first - 1).coerceAtLeast(0)
                            )
                            setProgress { next ->
                                val clamped = next.roundToInt().coerceIn(valueRange.first, valueRange.last)
                                pos = clamped.toFloat()
                                target = pos
                                vel = 0f
                                mode = RulerPhysicsMode.REST
                                lastEmitted = clamped
                                latestOnChange(clamped)
                                true
                            }
                        }
                        .pointerInput(valueRange, tickGapPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                mode = RulerPhysicsMode.DRAG
                                vel = 0f
                                var lastX = down.position.x
                                var lastMs = PlatformTime.elapsedRealtimeMillis()
                                var rawPos = pos

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    val nowMs = PlatformTime.elapsedRealtimeMillis()
                                    val dx = change.position.x - lastX
                                    val dtSec = ((nowMs - lastMs) / 1000f).coerceIn(0.004f, 0.05f)
                                    lastX = change.position.x
                                    lastMs = nowMs
                                    change.consume()

                                    rawPos -= dx / tickGapPx
                                    pos = applyRulerRubberBand(rawPos, minF, maxF)
                                    val instVel = (-dx / tickGapPx) / dtSec
                                    vel = vel * 0.65f + instVel * 0.35f

                                    val rounded = pos.roundToInt().coerceIn(valueRange.first, valueRange.last)
                                    if (rounded != lastEmitted) {
                                        lastEmitted = rounded
                                        pulseNonce += 1
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        latestOnChange(rounded)
                                    }
                                }

                                mode = if (abs(vel) > COAST_TO_SNAP_VEL && !reduceMotion) {
                                    RulerPhysicsMode.COAST
                                } else {
                                    target = pos.roundToInt().toFloat().coerceIn(minF, maxF)
                                    RulerPhysicsMode.SNAP
                                }
                            }
                        }
                        .drawWithCache {
                            val centerX = size.width * 0.5f
                            val baseY = size.height - 4.dp.toPx()
                            val minorH = 10.dp.toPx()
                            val midH = 15.dp.toPx()
                            val majorH = 22.dp.toPx()
                            val strokeW = 1.6.dp.toPx()
                            val indicatorW = 2.6.dp.toPx()
                            val halfVisibleTicks = ceil((size.width * 0.5f) / tickGapPx).toInt() + 2
                            val bgCorner = CornerRadius(10.dp.toPx(), 10.dp.toPx())

                            onDrawBehind {
                                drawRoundRect(color = fluent.sunken, cornerRadius = bgCorner)
                                val centerTick = pos
                                val startTick = maxOf(valueRange.first, floor(centerTick).toInt() - halfVisibleTicks)
                                val endTick = minOf(valueRange.last, ceil(centerTick).toInt() + halfVisibleTicks)

                                for (t in startTick..endTick) {
                                    val x = centerX + (t - centerTick) * tickGapPx
                                    val u = (x / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val edgeAlpha = computeRulerEdgeAlpha(u)
                                    if (edgeAlpha <= 0.01f) continue
                                    val isDefault = t == defaultValue
                                    val isMajor = t % majorTickStep == 0
                                    val isMid = !isMajor && t % (majorTickStep / 2).coerceAtLeast(1) == 0
                                    val h = when {
                                        isMajor || isDefault -> majorH
                                        isMid -> midH
                                        else -> minorH
                                    }
                                    val col = when {
                                        isDefault -> defaultTickColor
                                        isMajor -> majorTickColor
                                        else -> tickColor
                                    }.copy(alpha = edgeAlpha)
                                    drawLine(
                                        color = col,
                                        start = Offset(x, baseY - h),
                                        end = Offset(x, baseY),
                                        strokeWidth = if (isMajor || isDefault) strokeW * 1.2f else strokeW
                                    )
                                }

                                drawRoundRect(
                                    color = accentColor,
                                    topLeft = Offset(centerX - indicatorW * 0.5f, 4.dp.toPx()),
                                    size = Size(indicatorW, size.height - 8.dp.toPx()),
                                    cornerRadius = CornerRadius(indicatorW, indicatorW)
                                )
                            }
                        }
                ) {}
            }
        }
    }
}
