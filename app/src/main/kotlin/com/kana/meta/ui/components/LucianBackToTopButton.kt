/* Lucian UX/UI Prompt #450 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#450 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.math.roundToInt

private data class BackToTopRingInput(
    val progress: Float,
    val isScrolling: Boolean,
    val isReturningToTop: Boolean,
    val isFastFinishingExit: Boolean,
    val mounted: Boolean
)

@Composable
fun LucianBackToTopButton(
    visible: Boolean,
    progressProvider: () -> Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isScrollingProvider: () -> Boolean = { false }
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val latestProgressProvider by rememberUpdatedState(progressProvider)
    val latestIsScrollingProvider by rememberUpdatedState(isScrollingProvider)

    var mounted by remember { mutableStateOf(visible) }
    val enterAnim = remember { Animatable(if (visible) 1f else 0f) }
    val ringProgressAnim = remember {
        Animatable(Snapshot.withoutReadObservation { progressProvider().coerceIn(0f, 1f) })
    }
    val tapKickDp = remember { Animatable(0f) }

    var tapLaunchNonce by remember { mutableIntStateOf(0) }
    var isReturningToTop by remember { mutableStateOf(false) }
    var isFastFinishingExit by remember { mutableStateOf(false) }
    var tapStartProgress by remember { mutableFloatStateOf(0f) }
    var minProgressDuringReturn by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(visible, reduceMotion) {
        if (visible) {
            isFastFinishingExit = false
            mounted = true
            if (reduceMotion) {
                enterAnim.snapTo(1f)
            } else {
                enterAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 280,
                        easing = LucianMotionTokens.Spring
                    )
                )
            }
        } else if (mounted) {
            try {
                if (reduceMotion) {
                    isReturningToTop = false
                    enterAnim.snapTo(0f)
                } else {
                    val wasReturning = isReturningToTop
                    if (wasReturning) {
                        isFastFinishingExit = true
                        isReturningToTop = false
                        val remaining = ringProgressAnim.value.coerceIn(0f, 1f)
                        if (remaining > 0.01f) {
                            val finishMs = (220 + (remaining * 60f).roundToInt()).coerceIn(220, 280)
                            ringProgressAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = finishMs,
                                    easing = LucianMotionTokens.RingUnwindEase
                                )
                            )
                        }
                    }
                    enterAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 220,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                mounted = false
            } finally {
                isFastFinishingExit = false
            }
        }
    }

    LaunchedEffect(tapLaunchNonce, reduceMotion) {
        if (tapLaunchNonce <= 0) return@LaunchedEffect
        if (reduceMotion) {
            tapKickDp.snapTo(0f)
            return@LaunchedEffect
        }
        tapKickDp.snapTo(0f)
        tapKickDp.animateTo(
            targetValue = -6f,
            animationSpec = tween(
                durationMillis = 140,
                easing = LucianMotionTokens.ArrowFlyEase
            )
        )
        tapKickDp.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = 320,
                easing = LucianMotionTokens.Spring
            )
        )
    }

    LaunchedEffect(isReturningToTop, tapLaunchNonce, reduceMotion) {
        if (!isReturningToTop || tapLaunchNonce <= 0) return@LaunchedEffect
        if (reduceMotion) {
            ringProgressAnim.snapTo(0f)
            isReturningToTop = false
            return@LaunchedEffect
        }
        ringProgressAnim.snapTo(tapStartProgress)
        ringProgressAnim.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = 780,
                easing = LucianMotionTokens.RingUnwindEase
            )
        )
        var waitedMs = 0L
        while (isReturningToTop && waitedMs < 2500L) {
            if (latestProgressProvider() <= 0.01f || !latestIsScrollingProvider()) {
                break
            }
            delay(50L)
            waitedMs += 50L
        }
        isReturningToTop = false
    }

    LaunchedEffect(reduceMotion) {
        snapshotFlow {
            BackToTopRingInput(
                progress = latestProgressProvider().coerceIn(0f, 1f),
                isScrolling = latestIsScrollingProvider(),
                isReturningToTop = isReturningToTop,
                isFastFinishingExit = isFastFinishingExit,
                mounted = mounted
            )
        }
            .distinctUntilChanged()
            .collectLatest { input ->
                if (reduceMotion) {
                    if (isReturningToTop) {
                        isReturningToTop = false
                    }
                    ringProgressAnim.snapTo(input.progress)
                    return@collectLatest
                }
                if (input.isFastFinishingExit) {
                    return@collectLatest
                }
                if (input.isReturningToTop) {
                    if (input.progress < minProgressDuringReturn) {
                        minProgressDuringReturn = input.progress
                    } else if (input.progress > minProgressDuringReturn + 0.02f) {
                        isReturningToTop = false
                        ringProgressAnim.snapTo(input.progress)
                    }
                    return@collectLatest
                }
                if (input.isScrolling || !input.mounted) {
                    ringProgressAnim.snapTo(input.progress)
                } else if (abs(input.progress - ringProgressAnim.value) > 0.005f) {
                    ringProgressAnim.animateTo(
                        targetValue = input.progress,
                        animationSpec = tween(
                            durationMillis = 140,
                            easing = LucianMotionTokens.RingUnwindEase
                        )
                    )
                } else if (ringProgressAnim.value != input.progress) {
                    ringProgressAnim.snapTo(input.progress)
                }
            }
    }

    if (!mounted) return

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val pressScaleState = animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) 0.92f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 150,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "backToTopPressScale"
    )
    val hoverPressKickDpState = animateFloatAsState(
        targetValue = if ((isPressed || isHovered) && !reduceMotion) -3f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "backToTopArrowHoverKick"
    )

    val enterShiftPx = with(density) { 12.dp.toPx() }
    val trackColor = fluent.borderStrong.copy(alpha = 0.42f)
    val accentColor = fluent.accent
    val arrowColor = fluent.textPrimary

    val baseTouchModifier = modifier
        .size(46.dp)
        .graphicsLayer {
            val raw = enterAnim.value
            val clamped = raw.coerceIn(0f, 1f)
            val enterScale = if (reduceMotion) 1f else (0.72f + 0.28f * raw).coerceAtLeast(0.01f)
            val totalScale = enterScale * pressScaleState.value
            scaleX = totalScale
            scaleY = totalScale
            alpha = clamped
            translationY = if (reduceMotion) 0f else (1f - raw) * enterShiftPx
        }
        .clip(CircleShape)
        .clickable(
            enabled = visible,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val liveProgress = latestProgressProvider().coerceIn(0f, 1f)
            if (!reduceMotion) {
                tapStartProgress = if (isReturningToTop) {
                    ringProgressAnim.value.coerceIn(0f, 1f)
                } else {
                    liveProgress
                }
                minProgressDuringReturn = if (isReturningToTop) {
                    minOf(minProgressDuringReturn, liveProgress)
                } else {
                    liveProgress
                }
                isReturningToTop = true
            }
            tapLaunchNonce++
            onClick()
        }

    val semanticModifier = if (visible) {
        baseTouchModifier.semantics {
            contentDescription = "Back to top"
        }
    } else {
        baseTouchModifier.clearAndSetSemantics {}
    }

    Box(
        modifier = semanticModifier,
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.size(42.dp),
            shape = CircleShape,
            color = fluent.surfaceElevated.copy(alpha = 0.96f),
            border = BorderStroke(1.dp, fluent.border),
            shadowElevation = 4.dp
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val ringStrokeWidth = 2.4.dp.toPx()
                        val ringInset = ringStrokeWidth * 0.5f + 1.dp.toPx()
                        val arcDiameter = (size.minDimension - ringInset * 2f).coerceAtLeast(1f)
                        val arcTopLeft = Offset(
                            x = (size.width - arcDiameter) * 0.5f,
                            y = (size.height - arcDiameter) * 0.5f
                        )
                        val arcSize = Size(arcDiameter, arcDiameter)
                        val ringStroke = Stroke(width = ringStrokeWidth, cap = StrokeCap.Round)
                        onDrawBehind {
                            drawArc(
                                color = trackColor,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = ringStroke
                            )
                            val liveProgress = latestProgressProvider().coerceIn(0f, 1f)
                            val isScrolling = latestIsScrollingProvider()
                            val displayedProgress = when {
                                reduceMotion -> liveProgress
                                isReturningToTop || isFastFinishingExit -> ringProgressAnim.value.coerceIn(0f, 1f)
                                isScrolling -> liveProgress
                                ringProgressAnim.isRunning -> ringProgressAnim.value.coerceIn(0f, 1f)
                                abs(liveProgress - ringProgressAnim.value) > 0.005f -> ringProgressAnim.value.coerceIn(0f, 1f)
                                else -> liveProgress
                            }
                            val sweep = 360f * displayedProgress
                            if (sweep > 0.5f) {
                                drawArc(
                                    color = accentColor,
                                    startAngle = -90f,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = ringStroke
                                )
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(17.dp)
                        .graphicsLayer {
                            translationY = if (reduceMotion) {
                                0f
                            } else {
                                (hoverPressKickDpState.value + tapKickDp.value).dp.toPx()
                            }
                        }
                        .drawWithCache {
                            val sx = size.width / 18f
                            val sy = size.height / 18f
                            val arrowPath = Path().apply {
                                moveTo(9f * sx, 14.5f * sy)
                                lineTo(9f * sx, 4f * sy)
                                moveTo(4.5f * sx, 8f * sy)
                                lineTo(9f * sx, 3.5f * sy)
                                lineTo(13.5f * sx, 8f * sy)
                            }
                            val arrowStroke = Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            onDrawBehind {
                                drawPath(
                                    path = arrowPath,
                                    color = arrowColor,
                                    style = arrowStroke
                                )
                            }
                        }
                )
            }
        }
    }
}
