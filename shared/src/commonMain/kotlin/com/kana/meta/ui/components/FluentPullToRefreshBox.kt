package com.kana.meta.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens.PullRefresh
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

private const val MAX_DT_SEC: Float = 0.032f
private const val INITIAL_FRAME_DT_SEC: Float = 1f / 120f
private const val PHYSICS_SUBSTEPS: Int = 4
private const val REDUCE_MOTION_K: Float = 720f
private const val SPINNER_DEG_PER_SEC: Float = 450f
private const val REDUCE_MOTION_SPIN_DEG_PER_SEC: Float = 210f
private const val POS_SETTLE_DP: Float = 0.08f
private const val VEL_SETTLE_DP: Float = 0.5f
private const val UNIT_SETTLE: Float = 0.002f
private const val UNIT_VEL_SETTLE: Float = 0.02f
private const val NECK_SNAP_PROGRESS: Float = 0.94f
private val INDICATOR_CANVAS_HEIGHT: Dp = 120.dp

private class Spring1D(
    initial: Float,
    var stiffness: Float,
    var damping: Float
) {
    var x: Float = initial
    var v: Float = 0f
    var t: Float = initial

    fun tune(k: Float, c: Float, reduceMotion: Boolean) {
        stiffness = k
        damping = if (reduceMotion) 2f * sqrt(k) else c
    }

    fun step(dt: Float) {
        if (!dt.isFinite() || dt <= 0f) return
        val a = -stiffness * (x - t) - damping * v
        v += a * dt
        x += v * dt
        if (!x.isFinite() || !v.isFinite()) {
            val safeTarget = if (t.isFinite()) t else 0f
            x = safeTarget
            v = 0f
            t = safeTarget
        }
    }

    fun snap(value: Float) {
        x = value
        v = 0f
        t = value
    }

    fun isSettled(posEps: Float, velEps: Float): Boolean {
        return abs(x - t) <= posEps && abs(v) <= velEps
    }
}

internal fun inverseRubberBand(offsetDp: Float): Float {
    if (!offsetDp.isFinite()) return 0f
    val y = offsetDp.coerceAtLeast(0f)
    return if (y <= 99f) {
        y / 0.55f
    } else {
        val u = ((y - 99f) / 60f).coerceIn(0f, 0.96f)
        180f + (60f / 0.55f) * (u / (1f - u))
    }
}

private fun smoothStep(edge0: Float, edge1: Float, value: Float): Float {
    val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Stable
private class PullRefreshPhysicsState(
    initialEnabled: Boolean,
    initialRefreshing: Boolean,
    initialReduceMotion: Boolean,
    initialDensity: Float,
    initialOnRefresh: () -> Unit,
    initialHaptic: HapticFeedback
) {
    private val p = Spring1D(0f, PullRefresh.RETURN_K, PullRefresh.RETURN_C)
    private val d = Spring1D(PullRefresh.REST_Y_DP, PullRefresh.DROP_Y_K, PullRefresh.DROP_Y_C)
    private val ds = Spring1D(PullRefresh.REST_SCALE, PullRefresh.DROP_SCALE_K, PullRefresh.DROP_SCALE_C)
    private val sp = Spring1D(0f, PullRefresh.SPINNER_K, PullRefresh.SPINNER_C)

    val neckPath: Path = Path()

    var enabled: Boolean = initialEnabled
    var effectivelyRefreshing: Boolean = initialRefreshing
    var reduceMotion: Boolean = initialReduceMotion
    var density: Float = initialDensity
    var onRefresh: () -> Unit = initialOnRefresh
    var haptic: HapticFeedback = initialHaptic
    var rawPullPx: Float = 0f
    var loopActive: Boolean = false
    var consumeNextPreFling: Boolean = false

    var pX by mutableFloatStateOf(0f)
    var dX by mutableFloatStateOf(PullRefresh.REST_Y_DP)
    var dV by mutableFloatStateOf(0f)
    var dsX by mutableFloatStateOf(PullRefresh.REST_SCALE)
    var spX by mutableFloatStateOf(0f)
    var spinDeg by mutableFloatStateOf(0f)

    var isDragging by mutableStateOf(false)
    var isArmed by mutableStateOf(false)
    var isSettled by mutableStateOf(true)
    var isIndicatorVisible by mutableStateOf(false)
    var holdFloorActive by mutableStateOf(false)
    var holdTriggerNonce by mutableIntStateOf(0)
    var loopNonce by mutableIntStateOf(0)

    fun wakeLoop() {
        isSettled = false
        if (!loopActive) {
            loopNonce += 1
        }
    }

    fun accumulatePull(deltaY: Float) {
        if (!deltaY.isFinite()) return
        val safeDensity = if (density.isFinite()) density.coerceAtLeast(0.5f) else 1f
        if (!isDragging && rawPullPx <= 0f && p.x > 0.5f) {
            rawPullPx = inverseRubberBand(p.x) * safeDensity
        }
        rawPullPx = (rawPullPx + deltaY).coerceAtLeast(0f)
        consumeNextPreFling = false
        isDragging = true
        wakeLoop()
        val pulledDp = PullRefresh.rubberBand(rawPullPx / safeDensity)
        val over = pulledDp >= PullRefresh.THRESHOLD_DP
        if (over && !isArmed) {
            isArmed = true
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (!reduceMotion) {
                ds.v += PullRefresh.DROP_ARM_SCALE_VELOCITY
            }
        } else if (!over && isArmed) {
            isArmed = false
        }
    }

    fun retractPull(deltaY: Float): Float {
        val safeDensity = density.coerceAtLeast(0.5f)
        val previous = rawPullPx
        val next = (previous + deltaY).coerceAtLeast(0f)
        val consumedY = next - previous
        rawPullPx = next
        if (next <= 0f) {
            isDragging = false
            isArmed = false
        } else {
            val pulledDp = PullRefresh.rubberBand(next / safeDensity)
            if (pulledDp < PullRefresh.THRESHOLD_DP && isArmed) {
                isArmed = false
            }
        }
        wakeLoop()
        return consumedY
    }

    fun releaseDrag() {
        val safeDensity = density.coerceAtLeast(0.5f)
        val pulledDp = PullRefresh.rubberBand(rawPullPx / safeDensity)
        val shouldRefresh = enabled && !effectivelyRefreshing && pulledDp >= PullRefresh.THRESHOLD_DP
        rawPullPx = 0f
        isDragging = false
        isArmed = false
        if (shouldRefresh) {
            holdFloorActive = true
            effectivelyRefreshing = true
            holdTriggerNonce += 1
            wakeLoop()
            onRefresh()
        } else {
            wakeLoop()
        }
    }

    fun cancelDrag() {
        rawPullPx = 0f
        consumeNextPreFling = false
        isDragging = false
        isArmed = false
        wakeLoop()
    }

    fun stepFrame(dtSec: Float): Boolean {
        val safeDt = if (dtSec.isFinite()) dtSec.coerceIn(0.001f, 0.050f) else 1f / 120f
        val safeDensity = if (density.isFinite()) density.coerceAtLeast(0.5f) else 1f
        val reduce = reduceMotion
        val dragging = isDragging
        val refreshing = effectivelyRefreshing

        if (dragging) {
            p.tune(PullRefresh.DRAG_K, PullRefresh.DRAG_C, reduce)
            p.t = PullRefresh.rubberBand(rawPullPx / safeDensity)
        } else {
            p.tune(if (reduce) REDUCE_MOTION_K else PullRefresh.RETURN_K, PullRefresh.RETURN_C, reduce)
            p.t = if (refreshing) PullRefresh.HOLD_DP else 0f
        }
        d.tune(if (reduce) REDUCE_MOTION_K else PullRefresh.DROP_Y_K, PullRefresh.DROP_Y_C, reduce)
        ds.tune(if (reduce) REDUCE_MOTION_K else PullRefresh.DROP_SCALE_K, PullRefresh.DROP_SCALE_C, reduce)
        sp.tune(if (reduce) REDUCE_MOTION_K else PullRefresh.SPINNER_K, PullRefresh.SPINNER_C, reduce)

        val subDt = safeDt / PHYSICS_SUBSTEPS
        for (i in 0 until PHYSICS_SUBSTEPS) {
            val progress = (p.x / PullRefresh.THRESHOLD_DP).coerceIn(0f, 1f)
            if (dragging) {
                d.t = max(PullRefresh.REST_Y_DP, p.x * 0.5f)
                ds.t = PullRefresh.REST_SCALE + (1f - PullRefresh.REST_SCALE) * progress
                sp.t = 0f
            } else if (refreshing) {
                d.t = PullRefresh.HOLD_DP * 0.5f
                ds.t = 1f
                sp.t = 1f
            } else {
                d.t = PullRefresh.REST_Y_DP
                ds.t = PullRefresh.REST_SCALE
                sp.t = 0f
            }
            p.step(subDt)
            d.step(subDt)
            ds.step(subDt)
            sp.step(subDt)
        }

        if (refreshing || sp.x > 0.005f) {
            val spinSpeed = if (reduce) REDUCE_MOTION_SPIN_DEG_PER_SEC else SPINNER_DEG_PER_SEC
            spinDeg = (spinDeg + safeDt * spinSpeed) % 360f
        }

        if (
            !dragging &&
            !refreshing &&
            p.isSettled(POS_SETTLE_DP, VEL_SETTLE_DP) &&
            d.isSettled(POS_SETTLE_DP, VEL_SETTLE_DP) &&
            ds.isSettled(UNIT_SETTLE, UNIT_VEL_SETTLE) &&
            sp.isSettled(UNIT_SETTLE, UNIT_VEL_SETTLE)
        ) {
            snapToRest()
            return true
        }

        pX = p.x
        dX = d.x
        dV = d.v
        dsX = ds.x
        spX = sp.x

        val visible = p.x > 0.25f || d.x > PullRefresh.REST_Y_DP + 0.25f || sp.x > 0.01f
        if (visible && !isIndicatorVisible) {
            isIndicatorVisible = true
        }
        return false
    }

    private fun snapToRest() {
        p.snap(0f)
        d.snap(PullRefresh.REST_Y_DP)
        ds.snap(PullRefresh.REST_SCALE)
        sp.snap(0f)
        pX = 0f
        dX = PullRefresh.REST_Y_DP
        dV = 0f
        dsX = PullRefresh.REST_SCALE
        spX = 0f
        isIndicatorVisible = false
        isSettled = true
    }
}

@Composable
fun FluentPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    indicatorTopOffset: Dp = 0.dp,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit
) {
    val densityValue = LocalDensity.current.density
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current

    val state = remember {
        PullRefreshPhysicsState(
            initialEnabled = enabled,
            initialRefreshing = isRefreshing,
            initialReduceMotion = reduceMotion,
            initialDensity = densityValue,
            initialOnRefresh = onRefresh,
            initialHaptic = haptic
        )
    }

    val effectivelyRefreshing = isRefreshing || state.holdFloorActive
    val needsAnimation = state.isDragging || effectivelyRefreshing || !state.isSettled

    SideEffect {
        state.enabled = enabled
        state.effectivelyRefreshing = effectivelyRefreshing
        state.reduceMotion = reduceMotion
        state.density = densityValue
        state.onRefresh = onRefresh
        state.haptic = haptic
    }

    LaunchedEffect(enabled) {
        if (!enabled && (state.isDragging || state.rawPullPx > 0f)) {
            state.cancelDrag()
        }
    }

    var previousRefreshing by remember { mutableStateOf(isRefreshing) }

    LaunchedEffect(isRefreshing) {
        val becameRefreshing = isRefreshing && !previousRefreshing
        previousRefreshing = isRefreshing
        if (isRefreshing && (state.isDragging || state.rawPullPx > 0f)) {
            state.cancelDrag()
        } else if (becameRefreshing && !state.loopActive) {
            state.wakeLoop()
        }
    }

    LaunchedEffect(state.holdTriggerNonce) {
        if (state.holdTriggerNonce > 0) {
            delay(DesignBookmarkMotionTokens.PullRefresh.HOLD_MIN_MS)
            state.holdFloorActive = false
        }
    }

    LaunchedEffect(needsAnimation, state.loopNonce) {
        if (!needsAnimation) return@LaunchedEffect
        state.loopActive = true
        state.isSettled = false
        try {
            var lastNanos = 0L
            while (true) {
                val settled = withFrameNanos { frameNanos ->
                    val dtSec = if (lastNanos == 0L) {
                        INITIAL_FRAME_DT_SEC
                    } else {
                        ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, MAX_DT_SEC)
                    }
                    lastNanos = frameNanos
                    state.stepFrame(dtSec)
                }
                if (settled) {
                    break
                }
            }
        } finally {
            state.loopActive = false
        }
    }

    val connection = remember(state) {
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0f || state.rawPullPx <= 0f) {
                    return Offset.Zero
                }
                val consumedY = state.retractPull(available.y)
                return Offset(0f, consumedY)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!state.enabled || state.effectivelyRefreshing || source != NestedScrollSource.UserInput) {
                    return Offset.Zero
                }
                if (available.y <= 0f) {
                    return Offset.Zero
                }
                if (state.rawPullPx <= 0f && abs(available.x) > available.y) {
                    return Offset.Zero
                }
                state.accumulatePull(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (state.isDragging || state.rawPullPx > 0f) {
                    state.consumeNextPreFling = false
                    state.releaseDrag()
                    return Velocity(0f, available.y)
                }
                if (state.consumeNextPreFling) {
                    state.consumeNextPreFling = false
                    return Velocity(0f, available.y)
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (state.isDragging || state.rawPullPx > 0f) {
                    state.cancelDrag()
                }
                return Velocity.Zero
            }
        }
    }

    Box(
        modifier = modifier
            .semantics {
                if (effectivelyRefreshing) {
                    liveRegion = LiveRegionMode.Polite
                    stateDescription = "Refreshing"
                } else if (enabled) {
                    customActions = listOf(
                        CustomAccessibilityAction("Refresh") {
                            onRefresh()
                            true
                        }
                    )
                }
            }
            .pointerInput(state) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        if (event.changes.any { it.pressed }) {
                            state.consumeNextPreFling = false
                        } else if (state.isDragging) {
                            state.consumeNextPreFling = true
                            state.releaseDrag()
                        }
                    }
                }
            }
            .nestedScroll(connection)
            .clipToBounds()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = state.pX * densityValue
                },
            contentAlignment = contentAlignment,
            content = content
        )

        if (state.isIndicatorVisible) {
            PullRefreshIndicatorCanvas(
                state = state,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = indicatorTopOffset)
                    .height(INDICATOR_CANVAS_HEIGHT)
                    .zIndex(2f)
            )
        }
    }
}

@Composable
private fun PullRefreshIndicatorCanvas(
    state: PullRefreshPhysicsState,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current

    Spacer(
        modifier = modifier.drawWithCache {
            val handleW = 44.dp.toPx()
            val handleH = 6.dp.toPx()
            val handleTop = 2.dp.toPx()
            val handleCy = handleTop + handleH * 0.5f
            val handleSize = Size(handleW, handleH)
            val handleCorner = CornerRadius(handleH * 0.5f)
            val dropBaseR = 16.dp.toPx()
            val rimStrokeWidth = 1.dp.toPx()
            val rimStroke = Stroke(width = rimStrokeWidth)
            val rimRadius = (dropBaseR - rimStrokeWidth * 0.5f).coerceAtLeast(0.5f)
            val arcRadius = 7.dp.toPx()
            val arcDiameter = arcRadius * 2f
            val arcSize = Size(arcDiameter, arcDiameter)
            val arcStroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)

            onDrawBehind {
                val pX = state.pX
                val dX = state.dX
                val dV = state.dV
                val dsX = state.dsX
                val spX = state.spX
                val armed = state.isArmed

                val cx = size.width * 0.5f
                val progress = (pX / PullRefresh.THRESHOLD_DP).coerceIn(0f, 1f)
                val spAlpha = spX.coerceIn(0f, 1f)

                val handleReveal = smoothStep(0f, 8f, pX)
                val handleColor = if (armed) fluent.accent else fluent.textPrimary
                val handleAlpha = handleReveal * (1f - 0.55f * spAlpha)

                val st = if (reduceMotion) 1f else PullRefresh.velocityStretch(dV)
                val dropScaleX = (dsX / st).coerceAtLeast(0f)
                val dropScaleY = (dsX * st).coerceAtLeast(0f)
                val dropRx = dropBaseR * dropScaleX
                val dropRy = dropBaseR * dropScaleY
                val dropCy = dX.dp.toPx()
                val dropReveal = max(smoothStep(0f, 6f, pX), spAlpha)
                val dropAlpha = ((1f - spAlpha) * dropReveal).coerceIn(0f, 1f)

                if (handleAlpha > 0.005f) {
                    drawRoundRect(
                        color = handleColor.copy(alpha = handleAlpha),
                        topLeft = Offset(cx - handleW * 0.5f, handleTop),
                        size = handleSize,
                        cornerRadius = handleCorner
                    )
                }

                if (
                    pX > 2f &&
                    spAlpha < 0.8f &&
                    progress < NECK_SNAP_PROGRESS &&
                    !reduceMotion &&
                    dropAlpha > 0.005f &&
                    dropRx > 1f &&
                    dropRy > 1f
                ) {
                    val u = (progress / NECK_SNAP_PROGRESS).coerceIn(0f, 1f)
                    val pinch = (1f - u).coerceIn(0f, 1f)
                    val snapFade = ((NECK_SNAP_PROGRESS - progress) / 0.10f).coerceIn(0f, 1f)
                    val neckAlpha = minOf(handleAlpha, dropAlpha) * snapFade

                    val w0 = handleW * (0.40f - 0.24f * u)
                    val w1Ratio = 0.94f - 0.60f * u
                    val w1 = dropRx * w1Ratio
                    val ellipseLift = sqrt((1f - w1Ratio * w1Ratio).coerceAtLeast(0f))
                    val y0 = handleCy
                    val y1 = dropCy - dropRy * ellipseLift * 0.78f

                    if (neckAlpha > 0.005f && y1 > y0 + 0.5f) {
                        val spanY = y1 - y0
                        val waistY = y0 + spanY * 0.48f
                        val waistHalfW = minOf(w0, w1) * (0.82f * pinch * pinch)
                        val upperSpan = waistY - y0
                        val lowerSpan = y1 - waistY

                        val neck = state.neckPath
                        neck.reset()
                        neck.moveTo(cx + w0, y0)
                        neck.cubicTo(
                            cx + w0 * 0.55f + waistHalfW * 0.45f,
                            y0 + upperSpan * 0.15f,
                            cx + waistHalfW,
                            y0 + upperSpan * 0.55f,
                            cx + waistHalfW,
                            waistY
                        )
                        neck.cubicTo(
                            cx + waistHalfW,
                            waistY + lowerSpan * 0.45f,
                            cx + w1,
                            waistY + lowerSpan * 0.82f,
                            cx + w1,
                            y1
                        )
                        neck.lineTo(cx - w1, y1)
                        neck.cubicTo(
                            cx - w1,
                            waistY + lowerSpan * 0.82f,
                            cx - waistHalfW,
                            waistY + lowerSpan * 0.45f,
                            cx - waistHalfW,
                            waistY
                        )
                        neck.cubicTo(
                            cx - waistHalfW,
                            y0 + upperSpan * 0.55f,
                            cx - w0 * 0.55f - waistHalfW * 0.45f,
                            y0 + upperSpan * 0.15f,
                            cx - w0,
                            y0
                        )
                        neck.close()

                        drawPath(
                            path = neck,
                            color = fluent.textPrimary.copy(alpha = neckAlpha)
                        )
                    }
                }

                if (dropAlpha > 0.005f && dropRx > 0.5f && dropRy > 0.5f) {
                    drawOval(
                        color = fluent.textPrimary.copy(alpha = dropAlpha),
                        topLeft = Offset(cx - dropRx, dropCy - dropRy),
                        size = Size(dropRx * 2f, dropRy * 2f)
                    )
                }

                if (spAlpha > 0.005f) {
                    val spinnerScale = if (reduceMotion) 1f else (0.6f + 0.4f * spX).coerceAtLeast(0f)
                    if (spinnerScale > 0.02f) {
                        val center = Offset(cx, dropCy)
                        val arcTopLeft = Offset(cx - arcRadius, dropCy - arcRadius)
                        scale(scale = spinnerScale, pivot = center) {
                            drawCircle(
                                color = fluent.textPrimary.copy(alpha = spAlpha),
                                radius = dropBaseR,
                                center = center
                            )
                            drawCircle(
                                color = fluent.border.copy(alpha = (fluent.border.alpha * spAlpha).coerceIn(0f, 1f)),
                                radius = rimRadius,
                                center = center,
                                style = rimStroke
                            )
                            drawArc(
                                color = fluent.canvas.copy(alpha = spAlpha),
                                startAngle = state.spinDeg - 90f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = arcStroke
                            )
                        }
                    }
                }
            }
        }
    )
}
