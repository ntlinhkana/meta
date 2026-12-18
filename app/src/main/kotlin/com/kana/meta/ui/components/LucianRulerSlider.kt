/* Lucian UX/UI Prompt #464 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#464 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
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
private const val RECENT_EMITTED_CAP = 12

private val RulerTickGapDp = 8.dp
private val RulerViewportShape = RoundedCornerShape(10.dp)
private val AxisSegmentShape = RoundedCornerShape(12.dp)
private val AxisBayShape = RoundedCornerShape(14.dp)
private val AxisResetShape = RoundedCornerShape(10.dp)

private enum class RulerPhysicsMode {
    REST,
    DRAG,
    COAST,
    SNAP
}

private class RulerPhysicsState(initialValue: Int) {
    var pos by mutableFloatStateOf(initialValue.toFloat())
    var vel: Float = 0f
    var target: Float = initialValue.toFloat()
    var mode by mutableStateOf(RulerPhysicsMode.REST)
    var shownValue by mutableIntStateOf(initialValue)
    var lastEmittedValue: Int = initialValue
    var tickPulseNonce by mutableIntStateOf(0)
    var suppressEmitUntilSettled: Boolean = false
    var pointerActive by mutableStateOf(false)
    val recentEmitted: ArrayDeque<Int> = ArrayDeque<Int>(RECENT_EMITTED_CAP).apply {
        addLast(initialValue)
    }

    fun recordEmitted(value: Int) {
        lastEmittedValue = value
        if (recentEmitted.size >= RECENT_EMITTED_CAP) {
            recentEmitted.removeFirst()
        }
        recentEmitted.addLast(value)
    }
}

private fun formatLucianRulerValue(value: Int, unitSuffix: String): String {
    return when {
        value > 0 -> "+$value$unitSuffix"
        value < 0 -> "$UNICODE_MINUS${abs(value)}$unitSuffix"
        else -> "0$unitSuffix"
    }
}

private fun formatLucianTickLabel(tick: Int): String {
    return when {
        tick > 0 -> "+$tick"
        tick < 0 -> "$UNICODE_MINUS${abs(tick)}"
        else -> "0"
    }
}

private fun syncRulerShownAndEmit(
    state: RulerPhysicsState,
    minVal: Int,
    maxVal: Int,
    safeMajorStep: Int,
    safeDefault: Int,
    reduceMotion: Boolean,
    haptic: HapticFeedback,
    onValueChange: (Int) -> Unit
) {
    val snapped = state.pos.roundToInt().coerceIn(minVal, maxVal)
    if (snapped != state.shownValue) {
        state.shownValue = snapped
        if (!reduceMotion) {
            state.tickPulseNonce += 1
        }
        if (!state.suppressEmitUntilSettled &&
            (snapped % safeMajorStep == 0 || snapped == safeDefault)
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    if (!state.suppressEmitUntilSettled && snapped != state.lastEmittedValue) {
        state.recordEmitted(snapped)
        onValueChange(snapped)
    }
}

private fun snapRulerToTarget(
    state: RulerPhysicsState,
    targetInt: Int,
    minVal: Int,
    maxVal: Int,
    safeMajorStep: Int,
    safeDefault: Int,
    reduceMotion: Boolean,
    haptic: HapticFeedback,
    onValueChange: (Int) -> Unit
) {
    val clamped = targetInt.coerceIn(minVal, maxVal)
    state.suppressEmitUntilSettled = false
    state.target = clamped.toFloat()
    if (reduceMotion) {
        state.pos = clamped.toFloat()
        state.vel = 0f
        state.mode = RulerPhysicsMode.REST
        syncRulerShownAndEmit(
            state = state,
            minVal = minVal,
            maxVal = maxVal,
            safeMajorStep = safeMajorStep,
            safeDefault = safeDefault,
            reduceMotion = true,
            haptic = haptic,
            onValueChange = onValueChange
        )
    } else {
        state.mode = RulerPhysicsMode.SNAP
    }
}

@Composable
fun LucianRulerSlider(
    label: String,
    value: Int,
    valueRange: IntRange,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    unitSuffix: String = "%",
    majorStep: Int = 10,
    midStep: Int = 5,
    defaultValue: Int = 0,
    compact: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 32)

    val minVal = minOf(valueRange.first, valueRange.last)
    val maxVal = maxOf(valueRange.first, valueRange.last)
    val safeValue = value.coerceIn(minVal, maxVal)
    val safeDefault = defaultValue.coerceIn(minVal, maxVal)
    val safeMajorStep = majorStep.coerceAtLeast(1)
    val safeMidStep = midStep.coerceAtLeast(1)

    val state = remember(label, minVal, maxVal) {
        RulerPhysicsState(safeValue)
    }

    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestReduceMotion by rememberUpdatedState(reduceMotion)
    val latestHaptic by rememberUpdatedState(haptic)
    val latestMinVal by rememberUpdatedState(minVal)
    val latestMaxVal by rememberUpdatedState(maxVal)
    val latestDefaultValue by rememberUpdatedState(safeDefault)
    val latestMajorStep by rememberUpdatedState(safeMajorStep)
    val tickGapPx = with(density) { RulerTickGapDp.toPx() }
    val latestTickGapPx by rememberUpdatedState(tickGapPx)

    val physicsRunning = state.mode == RulerPhysicsMode.COAST ||
        state.mode == RulerPhysicsMode.SNAP

    LaunchedEffect(state, safeValue, state.mode, state.pointerActive, reduceMotion) {
        if (state.pointerActive || state.mode == RulerPhysicsMode.DRAG) return@LaunchedEffect
        val needsSync = if (state.mode == RulerPhysicsMode.REST) {
            safeValue != state.shownValue
        } else {
            safeValue != state.lastEmittedValue && safeValue !in state.recentEmitted
        }
        if (!needsSync) return@LaunchedEffect

        state.recordEmitted(safeValue)
        if (reduceMotion) {
            state.pos = safeValue.toFloat()
            state.target = safeValue.toFloat()
            state.vel = 0f
            state.mode = RulerPhysicsMode.REST
            state.shownValue = safeValue
            state.suppressEmitUntilSettled = false
        } else {
            state.suppressEmitUntilSettled = true
            state.target = safeValue.toFloat()
            state.mode = RulerPhysicsMode.SNAP
        }
    }

    LaunchedEffect(state, physicsRunning, reduceMotion) {
        if (!physicsRunning) return@LaunchedEffect
        if (reduceMotion) {
            val settled = if (state.mode == RulerPhysicsMode.SNAP) {
                state.target.roundToInt().coerceIn(minVal, maxVal)
            } else {
                state.pos.roundToInt().coerceIn(minVal, maxVal)
            }
            state.pos = settled.toFloat()
            state.target = settled.toFloat()
            state.vel = 0f
            state.mode = RulerPhysicsMode.REST
            syncRulerShownAndEmit(
                state = state,
                minVal = minVal,
                maxVal = maxVal,
                safeMajorStep = safeMajorStep,
                safeDefault = safeDefault,
                reduceMotion = true,
                haptic = latestHaptic,
                onValueChange = latestOnValueChange
            )
            state.suppressEmitUntilSettled = false
            return@LaunchedEffect
        }

        val minF = minVal.toFloat()
        val maxF = maxVal.toFloat()
        var lastFrameNanos = 0L

        while (state.mode == RulerPhysicsMode.COAST || state.mode == RulerPhysicsMode.SNAP) {
            withFrameNanos { frameNanos ->
                val frameDtSec = if (lastFrameNanos == 0L) {
                    1f / 60f
                } else {
                    ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.050f)
                }
                lastFrameNanos = frameNanos

                val substeps = maxOf(4, ceil(frameDtSec * 240f).toInt())
                val subDt = frameDtSec / substeps.toFloat()
                var curPos = state.pos
                var curVel = state.vel
                var curTarget = state.target
                var curMode = state.mode

                repeat(substeps) {
                    when (curMode) {
                        RulerPhysicsMode.COAST -> {
                            curVel *= COAST_DECAY_BASE.pow(subDt.toDouble()).toFloat()
                            if (curPos < minF) {
                                curVel += (minF - curPos) * COAST_BOUNDARY_PULL * subDt
                            } else if (curPos > maxF) {
                                curVel += (maxF - curPos) * COAST_BOUNDARY_PULL * subDt
                            }
                            curPos += curVel * subDt
                            if (abs(curVel) < COAST_TO_SNAP_VEL) {
                                curMode = RulerPhysicsMode.SNAP
                                curTarget = (curPos + curVel * SNAP_LOOKAHEAD_SEC)
                                    .roundToInt()
                                    .coerceIn(minVal, maxVal)
                                    .toFloat()
                            }
                        }
                        RulerPhysicsMode.SNAP -> {
                            val accel = SNAP_STIFFNESS * (curTarget - curPos) -
                                SNAP_DAMPING * curVel
                            curVel += accel * subDt
                            curPos += curVel * subDt
                            if (abs(curTarget - curPos) < SNAP_POS_EPS &&
                                abs(curVel) < SNAP_VEL_EPS
                            ) {
                                curPos = curTarget
                                curVel = 0f
                                curMode = RulerPhysicsMode.REST
                            }
                        }
                        else -> Unit
                    }
                }

                state.pos = curPos
                state.vel = curVel
                state.target = curTarget
                state.mode = curMode
            }

            syncRulerShownAndEmit(
                state = state,
                minVal = minVal,
                maxVal = maxVal,
                safeMajorStep = safeMajorStep,
                safeDefault = safeDefault,
                reduceMotion = false,
                haptic = latestHaptic,
                onValueChange = latestOnValueChange
            )
        }

        if (state.mode == RulerPhysicsMode.REST) {
            state.suppressEmitUntilSettled = false
        }
    }

    val pillScaleAnim = remember(state) { Animatable(1f) }
    LaunchedEffect(state, state.tickPulseNonce, reduceMotion) {
        if (state.tickPulseNonce == 0 || reduceMotion) {
            pillScaleAnim.snapTo(1f)
            return@LaunchedEffect
        }
        pillScaleAnim.snapTo(1f)
        pillScaleAnim.animateTo(
            targetValue = 1f,
            animationSpec = keyframes {
                durationMillis = TICK_PULSE_DURATION_MS
                1.00f at 0 using LucianMotionTokens.Overshoot18
                TICK_PULSE_PEAK_SCALE at TICK_PULSE_PEAK_MS using LucianMotionTokens.Overshoot18
                1.00f at TICK_PULSE_DURATION_MS using LucianMotionTokens.Ease
            }
        )
    }

    val formattedValue = formatLucianRulerValue(state.shownValue, unitSuffix)
    val viewportHeight = if (compact) 46.dp else 50.dp
    val pillGap = if (compact) 6.dp else 7.dp

    val tickLabelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        lineHeight = 12.sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum"
    )
    val majorTickLayouts = remember(minVal, maxVal, safeMajorStep, tickLabelStyle, textMeasurer) {
        val span = maxVal - minVal
        val approxCount = (span / safeMajorStep) + 2
        if (approxCount <= 64) {
            buildMap(approxCount) {
                var tick = minVal
                val rem = tick % safeMajorStep
                if (rem != 0) {
                    tick += if (tick >= 0) (safeMajorStep - rem) else (-rem)
                }
                while (tick <= maxVal) {
                    put(
                        tick,
                        textMeasurer.measure(
                            text = formatLucianTickLabel(tick),
                            style = tickLabelStyle,
                            maxLines = 1,
                            softWrap = false
                        )
                    )
                    tick += safeMajorStep
                }
            }
        } else {
            emptyMap()
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "$label, $formattedValue"
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = safeValue.toFloat(),
                    range = minVal.toFloat()..maxVal.toFloat(),
                    steps = (maxVal - minVal).coerceAtLeast(0)
                )
                setProgress { targetFloat ->
                    val snapped = targetFloat.roundToInt().coerceIn(minVal, maxVal)
                    if (snapped == state.shownValue && snapped == safeValue) {
                        false
                    } else {
                        state.recordEmitted(snapped)
                        latestOnValueChange(snapped)
                        if (latestReduceMotion) {
                            state.suppressEmitUntilSettled = false
                            state.pos = snapped.toFloat()
                            state.target = snapped.toFloat()
                            state.vel = 0f
                            state.mode = RulerPhysicsMode.REST
                            state.shownValue = snapped
                        } else {
                            state.suppressEmitUntilSettled = true
                            state.target = snapped.toFloat()
                            state.mode = RulerPhysicsMode.SNAP
                        }
                        true
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 54.dp, minHeight = 26.dp)
                .graphicsLayer {
                    val s = pillScaleAnim.value.coerceAtLeast(0.85f)
                    scaleX = s
                    scaleY = s
                }
                .drawBehind {
                    val pillRadius = minOf(13.dp.toPx(), size.height * 0.5f)
                    val glowOffsetY = 3.dp.toPx()
                    val glowAlpha = (if (fluent.isDark) 0.24f else 0.18f).coerceIn(0f, 1f)
                    drawRoundRect(
                        color = fluent.accent.copy(alpha = glowAlpha),
                        topLeft = Offset(2.dp.toPx(), glowOffsetY),
                        size = Size(
                            (size.width - 4.dp.toPx()).coerceAtLeast(0f),
                            size.height
                        ),
                        cornerRadius = CornerRadius(pillRadius, pillRadius)
                    )
                    val caretSize = 8.dp.toPx()
                    val caretCorner = 1.5.dp.toPx()
                    val caretPivot = Offset(size.width * 0.5f, size.height)
                    rotate(degrees = 45f, pivot = caretPivot) {
                        drawRoundRect(
                            color = fluent.accent,
                            topLeft = Offset(
                                caretPivot.x - caretSize * 0.5f,
                                caretPivot.y - caretSize * 0.5f
                            ),
                            size = Size(caretSize, caretSize),
                            cornerRadius = CornerRadius(caretCorner, caretCorner)
                        )
                    }
                    drawRoundRect(
                        color = fluent.accent,
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = CornerRadius(pillRadius, pillRadius)
                    )
                }
                .padding(horizontal = 11.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = formattedValue,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                    letterSpacing = (-0.13).sp
                ),
                color = fluent.onAccent,
                maxLines = 1,
                softWrap = false
            )
        }

        Spacer(Modifier.height(pillGap))

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(viewportHeight)
                    .clip(RulerViewportShape)
                    .clipToBounds()
                    .pointerInput(state) {
                        var lastTapTimeMs = 0L
                        var lastTapX = 0f
                        var lastTapY = 0f
                        val doubleTapSlopPx = 48.dp.toPx()

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            val pointerId = down.id
                            val startX = down.position.x
                            val startY = down.position.y
                            val downTimeMs = down.uptimeMillis
                            val touchSlop = viewConfiguration.touchSlop
                            val doubleTapTimeoutMs = viewConfiguration.doubleTapTimeoutMillis

                            val curTickGapPx = latestTickGapPx
                            val curMinVal = latestMinVal
                            val curMaxVal = latestMaxVal
                            val curDefault = latestDefaultValue
                            val curMajorStep = latestMajorStep
                            val curMinF = curMinVal.toFloat()
                            val curMaxF = curMaxVal.toFloat()
                            val maxCoastVel = maxOf(60f, (curMaxVal - curMinVal) * 1.2f)
                                .coerceAtMost(240f)

                            if (state.mode == RulerPhysicsMode.COAST ||
                                state.mode == RulerPhysicsMode.SNAP
                            ) {
                                state.mode = RulerPhysicsMode.REST
                                state.vel = 0f
                                state.suppressEmitUntilSettled = false
                            }
                            state.pointerActive = true

                            val p0 = state.pos
                            var lastX = startX
                            var lastTimeMs = downTimeMs
                            var smoothedVel = 0f
                            var horizontalLocked = false
                            var abortedForVertical = false
                            var upPosX = startX
                            var upPosY = startY
                            var upTimeMs = downTimeMs
                            var endedNormally = false

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pointerId }
                                        ?: break
                                    if (!change.pressed) {
                                        upPosX = change.position.x
                                        upPosY = change.position.y
                                        upTimeMs = change.uptimeMillis
                                        endedNormally = true
                                        if (!abortedForVertical) {
                                            change.consume()
                                        }
                                        break
                                    }
                                    if (change.isConsumed && !horizontalLocked) {
                                        abortedForVertical = true
                                        break
                                    }
                                    val dx = change.position.x - startX
                                    val dy = change.position.y - startY
                                    if (!horizontalLocked) {
                                        if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                                            abortedForVertical = true
                                            break
                                        }
                                        if (abs(dx) > touchSlop && abs(dx) >= abs(dy)) {
                                            horizontalLocked = true
                                            state.mode = RulerPhysicsMode.DRAG
                                            state.vel = 0f
                                            state.suppressEmitUntilSettled = false
                                            lastTapTimeMs = 0L
                                        }
                                    }
                                    if (horizontalLocked) {
                                        val nowMs = change.uptimeMillis
                                        val dtMs = (nowMs - lastTimeMs).coerceAtLeast(1L).toFloat()
                                        val stepDx = change.position.x - lastX
                                        val instVel = (-stepDx / curTickGapPx) / dtMs * 1000f
                                        smoothedVel = smoothedVel * 0.5f + instVel * 0.5f
                                        lastX = change.position.x
                                        lastTimeMs = nowMs

                                        val raw = p0 - dx / curTickGapPx
                                        state.pos = when {
                                            raw < curMinF -> curMinF + (raw - curMinF) * RUBBER_BAND_FACTOR
                                            raw > curMaxF -> curMaxF + (raw - curMaxF) * RUBBER_BAND_FACTOR
                                            else -> raw
                                        }
                                        syncRulerShownAndEmit(
                                            state = state,
                                            minVal = curMinVal,
                                            maxVal = curMaxVal,
                                            safeMajorStep = curMajorStep,
                                            safeDefault = curDefault,
                                            reduceMotion = latestReduceMotion,
                                            haptic = latestHaptic,
                                            onValueChange = latestOnValueChange
                                        )
                                        change.consume()
                                    }
                                }

                                when {
                                    abortedForVertical -> {
                                        val nearest = state.pos.roundToInt()
                                            .coerceIn(curMinVal, curMaxVal)
                                        if (abs(state.pos - nearest) > SNAP_POS_EPS) {
                                            state.target = nearest.toFloat()
                                            if (latestReduceMotion) {
                                                state.pos = nearest.toFloat()
                                                state.vel = 0f
                                                state.mode = RulerPhysicsMode.REST
                                            } else {
                                                state.mode = RulerPhysicsMode.SNAP
                                            }
                                        }
                                    }
                                    horizontalLocked && endedNormally -> {
                                        if (latestReduceMotion) {
                                            val settled = state.pos.roundToInt()
                                                .coerceIn(curMinVal, curMaxVal)
                                            state.pos = settled.toFloat()
                                            state.target = settled.toFloat()
                                            state.vel = 0f
                                            state.mode = RulerPhysicsMode.REST
                                            syncRulerShownAndEmit(
                                                state = state,
                                                minVal = curMinVal,
                                                maxVal = curMaxVal,
                                                safeMajorStep = curMajorStep,
                                                safeDefault = curDefault,
                                                reduceMotion = true,
                                                haptic = latestHaptic,
                                                onValueChange = latestOnValueChange
                                            )
                                        } else {
                                            val isStale = (upTimeMs - lastTimeMs) > 90L
                                            val launchVel = if (isStale) {
                                                0f
                                            } else {
                                                smoothedVel.coerceIn(-maxCoastVel, maxCoastVel)
                                            }
                                            state.vel = launchVel
                                            state.mode = RulerPhysicsMode.COAST
                                        }
                                    }
                                    !horizontalLocked && endedNormally -> {
                                        val isDoubleTap = lastTapTimeMs > 0L &&
                                            (upTimeMs - lastTapTimeMs) <= doubleTapTimeoutMs &&
                                            hypot(upPosX - lastTapX, upPosY - lastTapY) <= doubleTapSlopPx
                                        if (isDoubleTap) {
                                            lastTapTimeMs = 0L
                                            latestHaptic.performHapticFeedback(
                                                HapticFeedbackType.TextHandleMove
                                            )
                                            snapRulerToTarget(
                                                state = state,
                                                targetInt = curDefault,
                                                minVal = curMinVal,
                                                maxVal = curMaxVal,
                                                safeMajorStep = curMajorStep,
                                                safeDefault = curDefault,
                                                reduceMotion = latestReduceMotion,
                                                haptic = latestHaptic,
                                                onValueChange = latestOnValueChange
                                            )
                                        } else {
                                            lastTapTimeMs = upTimeMs
                                            lastTapX = upPosX
                                            lastTapY = upPosY
                                            val midX = size.width * 0.5f
                                            val tapTarget = (state.pos + (upPosX - midX) / curTickGapPx)
                                                .roundToInt()
                                                .coerceIn(curMinVal, curMaxVal)
                                            snapRulerToTarget(
                                                state = state,
                                                targetInt = tapTarget,
                                                minVal = curMinVal,
                                                maxVal = curMaxVal,
                                                safeMajorStep = curMajorStep,
                                                safeDefault = curDefault,
                                                reduceMotion = latestReduceMotion,
                                                haptic = latestHaptic,
                                                onValueChange = latestOnValueChange
                                            )
                                        }
                                    }
                                    else -> {
                                        val nearest = state.pos.roundToInt()
                                            .coerceIn(curMinVal, curMaxVal)
                                        snapRulerToTarget(
                                            state = state,
                                            targetInt = nearest,
                                            minVal = curMinVal,
                                            maxVal = curMaxVal,
                                            safeMajorStep = curMajorStep,
                                            safeDefault = curDefault,
                                            reduceMotion = latestReduceMotion,
                                            haptic = latestHaptic,
                                            onValueChange = latestOnValueChange
                                        )
                                    }
                                }
                            } catch (ce: CancellationException) {
                                if (state.mode == RulerPhysicsMode.DRAG) {
                                    val nearest = state.pos.roundToInt()
                                        .coerceIn(curMinVal, curMaxVal)
                                    state.pos = nearest.toFloat()
                                    state.target = nearest.toFloat()
                                    state.vel = 0f
                                    state.mode = RulerPhysicsMode.REST
                                }
                                throw ce
                            } finally {
                                state.pointerActive = false
                            }
                        }
                    }
            ) {
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .drawWithCache {
                            val fadeMaskBrush = Brush.horizontalGradient(
                                colorStops = arrayOf(
                                    0.00f to Color.Transparent,
                                    0.24f to Color.Black,
                                    0.76f to Color.Black,
                                    1.00f to Color.Transparent
                                ),
                                startX = 0f,
                                endX = size.width
                            )
                            val cachedTickGapPx = RulerTickGapDp.toPx()
                            val majorWidthPx = 2.dp.toPx()
                            val midWidthPx = 1.75.dp.toPx()
                            val minorWidthPx = 1.5.dp.toPx()
                            val majorHeightPx = (if (compact) 14.dp else 16.dp).toPx()
                            val midHeightPx = (if (compact) 11.dp else 12.dp).toPx()
                            val minorHeightPx = (if (compact) 7.5.dp else 8.dp).toPx()
                            val majorTopPx = (if (compact) 5.dp else 6.dp).toPx()
                            val midTopPx = (if (compact) 6.5.dp else 8.dp).toPx()
                            val minorTopPx = (if (compact) 8.5.dp else 10.dp).toPx()
                            val labelTopPx = (if (compact) 22.dp else 25.dp).toPx()
                            val majorCorner = CornerRadius(majorWidthPx * 0.5f, majorWidthPx * 0.5f)
                            val midCorner = CornerRadius(midWidthPx * 0.5f, midWidthPx * 0.5f)
                            val minorCorner = CornerRadius(minorWidthPx * 0.5f, minorWidthPx * 0.5f)

                            onDrawBehind {
                                val curPos = state.pos
                                val midX = size.width * 0.5f
                                val halfVisibleTicks = (midX / cachedTickGapPx) + 2f
                                val firstTick = maxOf(minVal, floor(curPos - halfVisibleTicks).toInt())
                                val lastTick = minOf(maxVal, ceil(curPos + halfVisibleTicks).toInt())

                                val majorTickColor = fluent.textTertiary
                                val defaultAnchorColor = fluent.textSecondary
                                val midTickColor = fluent.textTertiary.copy(
                                    alpha = (fluent.textTertiary.alpha * 0.68f).coerceIn(0f, 1f)
                                )
                                val minorTickColor = fluent.borderStrong

                                for (tick in firstTick..lastTick) {
                                    val x = midX + (tick - curPos) * cachedTickGapPx
                                    val isMajor = tick % safeMajorStep == 0
                                    val isMid = !isMajor && tick % safeMidStep == 0

                                    when {
                                        isMajor -> {
                                            drawRoundRect(
                                                color = if (tick == safeDefault) {
                                                    defaultAnchorColor
                                                } else {
                                                    majorTickColor
                                                },
                                                topLeft = Offset(x - majorWidthPx * 0.5f, majorTopPx),
                                                size = Size(majorWidthPx, majorHeightPx),
                                                cornerRadius = majorCorner
                                            )
                                            val layout = majorTickLayouts[tick]
                                                ?: textMeasurer.measure(
                                                    text = formatLucianTickLabel(tick),
                                                    style = tickLabelStyle,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            drawText(
                                                textLayoutResult = layout,
                                                color = if (tick == safeDefault) {
                                                    defaultAnchorColor
                                                } else {
                                                    majorTickColor
                                                },
                                                topLeft = Offset(
                                                    x - layout.size.width * 0.5f,
                                                    labelTopPx
                                                )
                                            )
                                        }
                                        isMid -> {
                                            drawRoundRect(
                                                color = midTickColor,
                                                topLeft = Offset(x - midWidthPx * 0.5f, midTopPx),
                                                size = Size(midWidthPx, midHeightPx),
                                                cornerRadius = midCorner
                                            )
                                        }
                                        else -> {
                                            drawRoundRect(
                                                color = minorTickColor,
                                                topLeft = Offset(x - minorWidthPx * 0.5f, minorTopPx),
                                                size = Size(minorWidthPx, minorHeightPx),
                                                cornerRadius = minorCorner
                                            )
                                        }
                                    }
                                }

                                drawRect(
                                    brush = fadeMaskBrush,
                                    topLeft = Offset.Zero,
                                    size = size,
                                    blendMode = BlendMode.DstIn
                                )
                            }
                        }
                )

                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val needleWidthPx = 3.dp.toPx()
                            val needleHeightPx = (if (compact) 21.dp else 24.dp).toPx()
                            val needleTopPx = 2.dp.toPx()
                            val needleRadiusPx = 2.dp.toPx()
                            drawRoundRect(
                                color = fluent.accent,
                                topLeft = Offset(size.width * 0.5f - needleWidthPx * 0.5f, needleTopPx),
                                size = Size(needleWidthPx, needleHeightPx),
                                cornerRadius = CornerRadius(needleRadiusPx, needleRadiusPx)
                            )
                        }
                )
            }
        }
    }
}

private enum class DisplayStudioRulerAxis(
    val shortLabel: String,
    val sliderLabel: String,
    val range: IntRange
) {
    BRIGHTNESS(
        shortLabel = "Brightness",
        sliderLabel = "Screen Brightness",
        range = ReaderVisualPolicy.MIN_BRIGHTNESS..ReaderVisualPolicy.MAX_BRIGHTNESS
    ),
    CONTRAST(
        shortLabel = "Contrast",
        sliderLabel = "Contrast",
        range = ReaderVisualPolicy.MIN_CONTRAST..ReaderVisualPolicy.MAX_CONTRAST
    ),
    SATURATION(
        shortLabel = "Saturation",
        sliderLabel = "Saturation",
        range = ReaderVisualPolicy.MIN_SATURATION..ReaderVisualPolicy.MAX_SATURATION
    ),
    WARMTH(
        shortLabel = "Warmth",
        sliderLabel = "Warmth",
        range = ReaderVisualPolicy.MIN_WARMTH..ReaderVisualPolicy.MAX_WARMTH
    );

    fun readValue(draft: DisplayAdjustmentParams): Int = when (this) {
        BRIGHTNESS -> draft.brightnessLevel
        CONTRAST -> draft.contrast
        SATURATION -> draft.saturation
        WARMTH -> draft.warmth
    }

    fun applyValue(draft: DisplayAdjustmentParams, next: Int): DisplayAdjustmentParams {
        val clamped = next.coerceIn(range.first, range.last)
        return when (this) {
            BRIGHTNESS -> draft.copy(brightnessLevel = clamped)
            CONTRAST -> draft.copy(contrast = clamped)
            SATURATION -> draft.copy(saturation = clamped)
            WARMTH -> draft.copy(warmth = clamped)
        }
    }

    fun activeHeaderTitle(value: Int): String = when (this) {
        BRIGHTNESS -> when {
            value == 0 -> "Brightness / OLED Dim · System"
            value < 0 -> "OLED Sub-Zero Dim"
            else -> "Screen Brightness"
        }
        CONTRAST -> "Contrast"
        SATURATION -> "Saturation"
        WARMTH -> when {
            value == 0 -> "Warmth · Neutral"
            value > 0 -> "Warmth · Warm"
            else -> "Warmth · Cool"
        }
    }
}

@Composable
fun LucianDisplayStudioRulerGroup(
    draft: DisplayAdjustmentParams,
    onDraftChange: (DisplayAdjustmentParams) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var selectedAxisIndex by rememberSaveable { mutableIntStateOf(0) }
    val axes = DisplayStudioRulerAxis.entries
    val safeIndex = selectedAxisIndex.coerceIn(0, axes.lastIndex)
    val activeAxis = axes[safeIndex]
    val activeValue = activeAxis.readValue(draft)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useEqualSegments = maxWidth >= 292.dp && density.fontScale <= 1.10f
            val rowModifier = if (useEqualSegments) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            }
            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(if (useEqualSegments) 5.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                axes.forEachIndexed { index, axis ->
                    val axisValue = axis.readValue(draft)
                    val isSelected = index == safeIndex
                    DisplayStudioAxisSegment(
                        label = axis.shortLabel,
                        valueText = formatLucianRulerValue(axisValue, "%"),
                        selected = isSelected,
                        modified = axisValue != 0,
                        compact = compact,
                        densePadding = useEqualSegments,
                        reduceMotion = reduceMotion,
                        onClick = {
                            if (selectedAxisIndex != index) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedAxisIndex = index
                            }
                        },
                        modifier = if (useEqualSegments) {
                            Modifier.weight(1f)
                        } else {
                            Modifier.widthIn(min = 78.dp)
                        }
                    )
                }
            }
        }

        val bayBgAlpha = if (fluent.isAmoled) 0.72f else 0.45f
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = AxisBayShape,
            color = fluent.sunken.copy(alpha = bayBgAlpha.coerceIn(0f, 1f)),
            border = BorderStroke(1.dp, fluent.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (compact) 8.dp else 10.dp,
                        vertical = if (compact) 8.dp else 10.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 26.dp)
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = activeAxis.activeHeaderTitle(activeValue),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (activeValue != 0) {
                        Surface(
                            modifier = Modifier
                                .clip(AxisResetShape)
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDraftChange(activeAxis.applyValue(draft, 0))
                                },
                            shape = AxisResetShape,
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Text(
                                text = "Reset",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                LucianRulerSlider(
                    label = activeAxis.sliderLabel,
                    value = activeValue,
                    valueRange = activeAxis.range,
                    onValueChange = { next ->
                        onDraftChange(activeAxis.applyValue(draft, next))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    unitSuffix = "%",
                    majorStep = 10,
                    midStep = 5,
                    defaultValue = 0,
                    compact = compact
                )

                if (!compact) {
                    Text(
                        text = "Drag · Flick · Tap tick · Double-tap to reset",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp
                        ),
                        color = fluent.textTertiary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun DisplayStudioAxisSegment(
    label: String,
    valueText: String,
    selected: Boolean,
    modified: Boolean,
    compact: Boolean,
    densePadding: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val bgColor by animateColorAsState(
        targetValue = if (selected) fluent.accentContainer else fluent.surface,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "axisSegmentBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.border,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "axisSegmentBorder"
    )
    val labelColor = if (selected) fluent.accent else fluent.textPrimary
    val valueColor = when {
        selected -> fluent.accent
        modified -> fluent.textPrimary
        else -> fluent.textTertiary
    }

    Surface(
        modifier = modifier
            .heightIn(min = if (compact) 42.dp else 46.dp)
            .clip(AxisSegmentShape)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected
                contentDescription = "$label, $valueText"
            }
            .clickable(role = Role.Tab, onClick = onClick),
        shape = AxisSegmentShape,
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (densePadding) 4.dp else 10.dp,
                vertical = if (compact) 5.dp else 6.dp
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (densePadding) 10.5.sp else 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = labelColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (modified) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(fluent.accent)
                    )
                }
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = if (selected || modified) FontWeight.SemiBold else FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                ),
                color = valueColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
