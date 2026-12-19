/* Lucian UX/UI Prompt #462 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#462 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs

private val SHIMMER_BAND_WEIGHTS = floatArrayOf(0.12f, 0.38f, 0.72f, 1.0f, 0.72f, 0.38f, 0.12f)

@Composable
fun LucianSlideToUnlock(
    label: String,
    confirmedLabel: String,
    resetNonce: Int,
    onSlideConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    onConfirmedClick: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    val latestOnSlideConfirmed by rememberUpdatedState(onSlideConfirmed)
    val latestOnConfirmedClick by rememberUpdatedState(onConfirmedClick)
    val latestReduceMotion by rememberUpdatedState(reduceMotion)
    val latestHaptics by rememberUpdatedState(haptics)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val fontScale = density.fontScale
        val minTrackW = minOf(220.dp, maxWidth)
        val desiredMaxW = if (fontScale >= 1.35f) 320.dp else 280.dp
        val idleWidthDp = maxWidth.coerceIn(minTrackW, maxOf(minTrackW, desiredMaxW))
        val doneBaseW = if (fontScale >= 1.35f) 204.dp else 172.dp
        val doneWidthDp = doneBaseW.coerceAtMost(idleWidthDp)
        val trackHeight = 60.dp
        val thumbSize = 52.dp
        val pad = 4.dp

        val idleWidthPx = with(density) { idleWidthDp.toPx() }
        val thumbPx = with(density) { thumbSize.toPx() }
        val padPx = with(density) { pad.toPx() }
        val trackHeightPx = with(density) { trackHeight.toPx() }
        val maxTravelPx = (idleWidthPx - thumbPx - padPx * 2f).coerceAtLeast(1f)

        val latestMaxTravelPx by rememberUpdatedState(maxTravelPx)
        val latestThumbPx by rememberUpdatedState(thumbPx)
        val latestPadPx by rememberUpdatedState(padPx)

        var isConfirmed by remember { mutableStateOf(false) }
        var isDragging by remember { mutableStateOf(false) }
        var animatingSpring by remember { mutableStateOf(false) }
        var isResetting by remember { mutableStateOf(false) }
        val thumbXState = remember { mutableFloatStateOf(0f) }
        var springVelocity by remember { mutableFloatStateOf(0f) }
        var targetX by remember { mutableFloatStateOf(0f) }
        var resetStartX by remember { mutableFloatStateOf(0f) }
        var resetTrigger by remember { mutableIntStateOf(0) }

        fun confirmSlide() {
            if (isConfirmed) return
            isConfirmed = true
            animatingSpring = false
            isResetting = false
            springVelocity = 0f
            thumbXState.floatValue = latestMaxTravelPx
            latestHaptics.performHapticFeedback(HapticFeedbackType.LongPress)
            latestOnSlideConfirmed()
        }

        val trackWidthDpState = animateDpAsState(
            targetValue = if (isConfirmed) doneWidthDp else idleWidthDp,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 620,
                easing = LucianMotionTokens.ElasticGrow,
                reduceMotion = reduceMotion
            ),
            label = "slideTrackWidth"
        )

        val idleTrackBg = if (fluent.isDark) fluent.surfaceElevated else fluent.sunken
        val trackBgColorState = animateColorAsState(
            targetValue = if (isConfirmed) fluent.success else idleTrackBg,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 350,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideTrackBg"
        )

        val borderAlphaState = animateFloatAsState(
            targetValue = if (isConfirmed) 0f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 350,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideBorderAlpha"
        )

        val trailAlphaState = animateFloatAsState(
            targetValue = if (isConfirmed) 0f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 200,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideTrailAlpha"
        )

        val shimmerDoneAlphaState = animateFloatAsState(
            targetValue = if (isConfirmed) 0f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 150,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideShimmerDoneAlpha"
        )

        val confirmedLabelAlphaState = animateFloatAsState(
            targetValue = if (isConfirmed) 1f else 0f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 250,
                delayMillis = if (isConfirmed) 220 else 0,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideConfirmedLabelAlpha"
        )

        val confirmedLabelLiftState = animateFloatAsState(
            targetValue = if (isConfirmed) 0f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 450,
                delayMillis = if (isConfirmed) 220 else 0,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            ),
            label = "slideConfirmedLabelLift"
        )

        val thumbBgColorState = animateColorAsState(
            targetValue = if (isConfirmed) Color.White.copy(alpha = 0.22f) else fluent.accent,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 350,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideThumbBg"
        )

        val thumbElevationAlphaState = animateFloatAsState(
            targetValue = if (isConfirmed) 0f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 350,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideThumbElevation"
        )

        val chevronAlphaState = animateFloatAsState(
            targetValue = if (isConfirmed) 0f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 200,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideChevronAlpha"
        )

        val chevronScaleState = animateFloatAsState(
            targetValue = if (isConfirmed) 0.5f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 450,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            ),
            label = "slideChevronScale"
        )

        val checkAlphaState = animateFloatAsState(
            targetValue = if (isConfirmed) 1f else 0f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 200,
                delayMillis = if (isConfirmed) 180 else 0,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideCheckAlpha"
        )

        val checkAppearState = animateFloatAsState(
            targetValue = if (isConfirmed) 1f else 0f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 450,
                delayMillis = if (isConfirmed) 180 else 0,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            ),
            label = "slideCheckAppear"
        )

        val checkDrawProgressState = animateFloatAsState(
            targetValue = if (isConfirmed) 1f else 0f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 400,
                delayMillis = if (isConfirmed) 280 else 0,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "slideCheckDraw"
        )

        val shimmerCycle: State<Float> = if (!reduceMotion && !isConfirmed) {
            val infiniteTransition = rememberInfiniteTransition(label = "slideShimmerCycle")
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2600, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "slideShimmerPhase"
            )
        } else {
            remember { mutableFloatStateOf(1f) }
        }

        val shockwaveProgress = remember { Animatable(0f) }
        var shockwaveActive by remember { mutableStateOf(false) }

        LaunchedEffect(isConfirmed, reduceMotion) {
            if (isConfirmed && !reduceMotion) {
                shockwaveActive = false
                shockwaveProgress.snapTo(0f)
                delay(350L)
                shockwaveActive = true
                shockwaveProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 800,
                        easing = LucianMotionTokens.Ease
                    )
                )
                shockwaveActive = false
            } else {
                shockwaveActive = false
                shockwaveProgress.snapTo(0f)
            }
        }

        LaunchedEffect(animatingSpring, isDragging, isConfirmed, maxTravelPx) {
            if (!animatingSpring || isDragging || isConfirmed) return@LaunchedEffect
            var x = if (thumbXState.floatValue.isFinite()) thumbXState.floatValue else 0f
            var v = if (springVelocity.isFinite()) springVelocity else 0f
            var prevNanos = 0L
            while (animatingSpring && !isDragging && !isConfirmed) {
                withFrameNanos { frameNanos ->
                    val dtSec = if (prevNanos == 0L) {
                        1f / 120f
                    } else {
                        ((frameNanos - prevNanos) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
                    }
                    prevNanos = frameNanos
                    val subStepDt = dtSec / 4f
                    val target = if (targetX.isFinite()) targetX else 0f
                    repeat(4) {
                        val a = 260f * (target - x) - 15f * v
                        v += a * subStepDt
                        if (!v.isFinite() || !x.isFinite()) {
                            x = target
                            v = 0f
                        }
                        x += v * subStepDt
                    }
                }
                thumbXState.floatValue = x
                springVelocity = v
                val target = targetX
                if (target >= maxTravelPx && !isDragging && !isConfirmed && x >= maxTravelPx - 0.5f) {
                    animatingSpring = false
                    springVelocity = 0f
                    confirmSlide()
                    break
                }
                if (abs(target - x) < 0.05f && abs(v) < 0.5f) {
                    thumbXState.floatValue = target
                    springVelocity = 0f
                    animatingSpring = false
                    if (target >= maxTravelPx && !isDragging && !isConfirmed) {
                        confirmSlide()
                    }
                    break
                }
            }
        }

        LaunchedEffect(resetNonce) {
            if (resetNonce <= 0) return@LaunchedEffect
            val startX = if (isConfirmed) {
                (with(density) { trackWidthDpState.value.toPx() } - latestThumbPx - latestPadPx * 2f)
                    .coerceAtLeast(0f)
            } else {
                thumbXState.floatValue
            }
            isConfirmed = false
            animatingSpring = false
            springVelocity = 0f
            targetX = 0f
            if (latestReduceMotion || abs(startX) < 0.05f) {
                thumbXState.floatValue = 0f
                isResetting = false
            } else {
                resetStartX = startX
                thumbXState.floatValue = startX
                isResetting = true
                resetTrigger += 1
            }
        }

        LaunchedEffect(isResetting, resetTrigger) {
            if (!isResetting) return@LaunchedEffect
            try {
                animate(
                    initialValue = resetStartX,
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = 620,
                        easing = LucianMotionTokens.ElasticGrow
                    )
                ) { value, _ ->
                    if (!isDragging && !isConfirmed) {
                        thumbXState.floatValue = value
                    }
                }
                if (!isDragging && !isConfirmed) {
                    thumbXState.floatValue = 0f
                }
            } finally {
                isResetting = false
            }
        }

        val chevronPrimaryPath = remember { Path() }
        val chevronSecondaryPath = remember { Path() }
        val checkFullPath = remember { Path() }
        val checkDstPath = remember { Path() }
        val checkPathMeasure = remember { PathMeasure() }
        val trackShape = remember { RoundedCornerShape(30.dp) }
        val shockwaveStrokePx = with(density) { 2.dp.toPx() }
        val shockwaveStroke = remember(shockwaveStrokePx) { Stroke(width = shockwaveStrokePx) }
        val borderStrokePx = with(density) { 1.dp.toPx() }
        val borderStroke = remember(borderStrokePx) { Stroke(width = borderStrokePx) }
        val iconStrokePx = with(density) { 2.4.dp.toPx() }
        val iconStroke = remember(iconStrokePx) {
            Stroke(
                width = iconStrokePx,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        }

        val labelTextStyle = MaterialTheme.typography.labelLarge.copy(
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.15).sp
        )

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                modifier = Modifier
                    .width(trackWidthDpState.value.coerceAtLeast(trackHeight))
                    .height(trackHeight)
                    .drawBehind {
                        if (shockwaveActive) {
                            val p = shockwaveProgress.value.coerceIn(0f, 1f)
                            if (p < 1f) {
                                val ringAlpha = (0.6f * (1f - p)).coerceIn(0f, 1f)
                                val sx = 1f + 0.35f * p
                                val sy = 1f + 0.90f * p
                                val cornerPx = size.height / 2f
                                scale(scaleX = sx, scaleY = sy, pivot = center) {
                                    drawRoundRect(
                                        color = fluent.success.copy(alpha = ringAlpha),
                                        topLeft = Offset.Zero,
                                        size = size,
                                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                                        style = shockwaveStroke
                                    )
                                }
                            }
                        }
                    }
                    .semantics {
                        role = Role.Button
                        stateDescription = if (isConfirmed) "Unlocked" else "Locked"
                        contentDescription = if (isConfirmed) confirmedLabel else label
                        customActions = listOf(
                            CustomAccessibilityAction(if (isConfirmed) confirmedLabel else "Unlock") {
                                if (!isConfirmed) {
                                    confirmSlide()
                                } else {
                                    latestOnConfirmedClick?.invoke()
                                }
                                true
                            }
                        )
                        onClick(label = if (isConfirmed) confirmedLabel else "Unlock") {
                            if (!isConfirmed) {
                                confirmSlide()
                            } else {
                                latestOnConfirmedClick?.invoke()
                            }
                            true
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(trackShape)
                        .drawBehind {
                            drawRect(color = trackBgColorState.value)

                            val trailA = (0.16f * trailAlphaState.value.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                            if (trailA > 0.001f) {
                                val clampedX = if (isConfirmed) {
                                    (size.width - trackHeightPx).coerceAtLeast(0f)
                                } else {
                                    thumbXState.floatValue.coerceIn(0f, maxTravelPx)
                                }
                                val fillW = (clampedX + trackHeightPx).coerceIn(0f, size.width)
                                val radiusPx = size.height / 2f
                                drawRoundRect(
                                    color = fluent.accent.copy(alpha = trailA),
                                    topLeft = Offset.Zero,
                                    size = Size(fillW, size.height),
                                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                                )
                            }

                            val borderA = (fluent.border.alpha * borderAlphaState.value.coerceIn(0f, 1f))
                                .coerceIn(0f, 1f)
                            if (borderA > 0.001f) {
                                val halfStroke = borderStrokePx / 2f
                                val insetW = (size.width - borderStrokePx).coerceAtLeast(0f)
                                val insetH = (size.height - borderStrokePx).coerceAtLeast(0f)
                                val radiusPx = insetH / 2f
                                drawRoundRect(
                                    color = fluent.border.copy(alpha = borderA),
                                    topLeft = Offset(halfStroke, halfStroke),
                                    size = Size(insetW, insetH),
                                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                                    style = borderStroke
                                )
                            }
                        }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (isConfirmed) {
                                    val callback = latestOnConfirmedClick
                                    if (callback != null) {
                                        down.consume()
                                        val up = waitForUpOrCancellation()
                                        if (up != null && isConfirmed) {
                                            up.consume()
                                            latestHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            callback()
                                        }
                                    }
                                    return@awaitEachGesture
                                }

                                val curMaxTravel = latestMaxTravelPx
                                val curThumbPx = latestThumbPx
                                val curPadPx = latestPadPx
                                val curClampedX = thumbXState.floatValue.coerceIn(0f, curMaxTravel)
                                val hitSlopPx = 12.dp.toPx()
                                val thumbLeft = curPadPx + curClampedX - hitSlopPx
                                val thumbRight = curPadPx + curClampedX + curThumbPx + hitSlopPx
                                if (down.position.x !in thumbLeft..thumbRight) return@awaitEachGesture

                                val pointerId = down.id
                                val startPointerX = down.position.x
                                val startThumbX = thumbXState.floatValue
                                var lastX = startPointerX
                                var lastTimeMs = down.uptimeMillis
                                var velPxPerMs = 0f
                                var dragHandled = false

                                isDragging = true
                                animatingSpring = false
                                isResetting = false
                                springVelocity = 0f
                                down.consume()

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            dragHandled = true
                                            isDragging = false
                                            val fling = velPxPerMs * 160f
                                            val shouldCommit = thumbXState.floatValue + fling >= curMaxTravel * 0.90f
                                            targetX = if (shouldCommit) curMaxTravel else 0f
                                            if (latestReduceMotion) {
                                                if (shouldCommit) {
                                                    confirmSlide()
                                                } else {
                                                    thumbXState.floatValue = 0f
                                                    springVelocity = 0f
                                                }
                                            } else {
                                                springVelocity = (velPxPerMs * 1000f).coerceIn(-6000f, 6000f)
                                                animatingSpring = true
                                            }
                                            break
                                        }
                                        val nowMs = change.uptimeMillis
                                        val dtMs = (nowMs - lastTimeMs).coerceAtLeast(1L).toFloat()
                                        val curX = change.position.x
                                        val instVel = (curX - lastX) / dtMs
                                        velPxPerMs = velPxPerMs * 0.6f + instVel * 0.4f
                                        lastX = curX
                                        lastTimeMs = nowMs
                                        val raw = startThumbX + (curX - startPointerX)
                                        val nextX = when {
                                            raw < 0f -> raw * 0.25f
                                            raw > curMaxTravel -> curMaxTravel + (raw - curMaxTravel) * 0.15f
                                            else -> raw
                                        }
                                        thumbXState.floatValue = nextX
                                        change.consume()
                                        if (raw >= curMaxTravel) {
                                            dragHandled = true
                                            isDragging = false
                                            targetX = curMaxTravel
                                            confirmSlide()
                                            break
                                        }
                                    }
                                    if (!dragHandled) {
                                        isDragging = false
                                        if (!isConfirmed) {
                                            val fling = velPxPerMs * 160f
                                            val shouldCommit = thumbXState.floatValue + fling >= curMaxTravel * 0.90f
                                            targetX = if (shouldCommit) curMaxTravel else 0f
                                            if (latestReduceMotion) {
                                                if (shouldCommit) {
                                                    confirmSlide()
                                                } else {
                                                    thumbXState.floatValue = 0f
                                                    springVelocity = 0f
                                                }
                                            } else {
                                                springVelocity = (velPxPerMs * 1000f).coerceIn(-6000f, 6000f)
                                                animatingSpring = true
                                            }
                                        }
                                    }
                                } catch (ce: CancellationException) {
                                    isDragging = false
                                    throw ce
                                }
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 52.dp)
                            .clearAndSetSemantics {}
                            .graphicsLayer {
                                val clampedX = thumbXState.floatValue.coerceIn(0f, maxTravelPx)
                                val p = (clampedX / maxTravelPx).coerceIn(0f, 1f)
                                val dragAlpha = (1f - p * 1.7f).coerceIn(0f, 1f)
                                val doneAlpha = shimmerDoneAlphaState.value.coerceIn(0f, 1f)
                                alpha = (dragAlpha * doneAlpha).coerceIn(0f, 1f)
                                translationX = p * 18.dp.toPx()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        ShimmerSlideLabel(
                            text = label,
                            fallbackSpanPx = (idleWidthPx - thumbPx).coerceAtLeast(1f),
                            reduceMotion = reduceMotion,
                            shimmerPhase = shimmerCycle,
                            baseColor = fluent.textSecondary,
                            highlightColor = fluent.textPrimary,
                            style = labelTextStyle
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = 52.dp)
                            .clearAndSetSemantics {}
                            .graphicsLayer {
                                alpha = confirmedLabelAlphaState.value.coerceIn(0f, 1f)
                                translationY = confirmedLabelLiftState.value * 6.dp.toPx()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = confirmedLabel,
                            style = labelTextStyle,
                            color = fluent.onAccent,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.wrapContentWidth(unbounded = true)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = pad)
                            .size(thumbSize)
                            .graphicsLayer {
                                val xPx = if (isConfirmed) {
                                    (trackWidthDpState.value.toPx() - thumbPx - padPx * 2f)
                                        .coerceAtLeast(0f)
                                } else {
                                    thumbXState.floatValue.coerceIn(0f, maxTravelPx)
                                }
                                val q = if (isConfirmed) {
                                    0f
                                } else {
                                    ((-thumbXState.floatValue) / 36.dp.toPx()).coerceIn(0f, 0.16f)
                                }
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                translationX = xPx
                                scaleX = 1f - q
                                scaleY = 1f + q * 0.5f
                                shadowElevation = (4.dp.toPx() * thumbElevationAlphaState.value.coerceIn(0f, 1f))
                                    .coerceAtLeast(0f)
                                shape = CircleShape
                                clip = true
                            }
                            .drawBehind {
                                drawRect(color = thumbBgColorState.value)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(
                            modifier = Modifier
                                .size(24.dp)
                                .graphicsLayer {
                                    alpha = chevronAlphaState.value.coerceIn(0f, 1f)
                                    val s = chevronScaleState.value.coerceAtLeast(0f)
                                    scaleX = s
                                    scaleY = s
                                    translationX = if (reduceMotion || isConfirmed || isDragging) {
                                        0f
                                    } else {
                                        val t = shimmerCycle.value
                                        val nudge = when {
                                            t <= 0.55f -> 0f
                                            t <= 0.70f -> LucianMotionTokens.Ease.transform(
                                                ((t - 0.55f) / 0.15f).coerceIn(0f, 1f)
                                            )
                                            else -> 1f - LucianMotionTokens.Ease.transform(
                                                ((t - 0.70f) / 0.30f).coerceIn(0f, 1f)
                                            )
                                        }
                                        nudge * 3.dp.toPx()
                                    }
                                }
                        ) {
                            val sx = size.width / 24f
                            val sy = size.height / 24f
                            chevronPrimaryPath.reset()
                            chevronPrimaryPath.moveTo(9f * sx, 6f * sy)
                            chevronPrimaryPath.lineTo(15f * sx, 12f * sy)
                            chevronPrimaryPath.lineTo(9f * sx, 18f * sy)

                            chevronSecondaryPath.reset()
                            chevronSecondaryPath.moveTo(3f * sx, 7f * sy)
                            chevronSecondaryPath.lineTo(8f * sx, 12f * sy)
                            chevronSecondaryPath.lineTo(3f * sx, 17f * sy)

                            val iconTint = fluent.onAccent
                            drawPath(
                                path = chevronPrimaryPath,
                                color = iconTint,
                                style = iconStroke
                            )
                            drawPath(
                                path = chevronSecondaryPath,
                                color = iconTint.copy(alpha = (iconTint.alpha * 0.45f).coerceIn(0f, 1f)),
                                style = iconStroke
                            )
                        }

                        Canvas(
                            modifier = Modifier
                                .size(24.dp)
                                .graphicsLayer {
                                    val appear = checkAppearState.value
                                    alpha = checkAlphaState.value.coerceIn(0f, 1f)
                                    val s = (0.5f + 0.5f * appear).coerceAtLeast(0f)
                                    scaleX = s
                                    scaleY = s
                                    rotationZ = -20f * (1f - appear)
                                }
                        ) {
                            val drawProgress = checkDrawProgressState.value.coerceIn(0f, 1f)
                            if (drawProgress > 0.001f) {
                                val sx = size.width / 24f
                                val sy = size.height / 24f
                                checkFullPath.reset()
                                checkFullPath.moveTo(5.5f * sx, 12.5f * sy)
                                checkFullPath.lineTo(10f * sx, 17f * sy)
                                checkFullPath.lineTo(18.5f * sx, 7.5f * sy)
                                checkPathMeasure.setPath(checkFullPath, false)
                                val totalLen = checkPathMeasure.length
                                if (totalLen > 0f) {
                                    checkDstPath.reset()
                                    checkPathMeasure.getSegment(
                                        startDistance = 0f,
                                        stopDistance = totalLen * drawProgress,
                                        destination = checkDstPath,
                                        startWithMoveTo = true
                                    )
                                    drawPath(
                                        path = checkDstPath,
                                        color = fluent.onAccent,
                                        style = iconStroke
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShimmerSlideLabel(
    text: String,
    fallbackSpanPx: Float,
    reduceMotion: Boolean,
    shimmerPhase: State<Float>,
    baseColor: Color,
    highlightColor: Color,
    style: TextStyle
) {
    if (reduceMotion) {
        Text(
            text = text,
            style = style,
            color = baseColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.wrapContentWidth(unbounded = true)
        )
        return
    }
    Text(
        text = text,
        style = style,
        color = baseColor,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .wrapContentWidth(unbounded = true)
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithCache {
                val span = size.width.takeIf { it > 1f } ?: fallbackSpanPx.coerceAtLeast(1f)
                val bandHalf = span * 0.24f
                val bandWidth = bandHalf * 2f
                val stripWidth = bandWidth / SHIMMER_BAND_WEIGHTS.size.toFloat()
                onDrawWithContent {
                    drawContent()
                    val sweep = (shimmerPhase.value / 0.70f).coerceIn(0f, 1f)
                    val bandCenter = -bandHalf + (span + bandWidth) * sweep
                    for (i in SHIMMER_BAND_WEIGHTS.indices) {
                        val stripLeft = bandCenter - bandHalf + i * stripWidth
                        val w = SHIMMER_BAND_WEIGHTS[i]
                        drawRect(
                            color = highlightColor.copy(alpha = w),
                            topLeft = Offset(stripLeft, 0f),
                            size = Size(stripWidth + 0.5f, size.height),
                            blendMode = BlendMode.SrcAtop
                        )
                    }
                }
            }
    )
}
