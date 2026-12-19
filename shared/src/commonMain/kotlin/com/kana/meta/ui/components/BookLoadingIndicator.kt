package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val SmoothOutEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
fun FloatingBookLoader(
    label: String = "Loading...",
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val active = LocalTabActive.current
    val reduceMotion = LocalReduceMotion.current

    val floatPhaseState: State<Float>
    val flipPhaseState: State<Float>
    if (active && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "floatingBook")
        floatPhaseState = transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "bookLevitate"
        )
        flipPhaseState = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 980, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "bookPageTurn"
        )
    } else {
        floatPhaseState = remember { mutableFloatStateOf(0f) }
        flipPhaseState = remember { mutableFloatStateOf(0.25f) }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Canvas(modifier = Modifier.size(width = 104.dp, height = 84.dp)) {
                val floatNorm = sin(floatPhaseState.value.toDouble()).toFloat()
                val flipPhase = flipPhaseState.value
                val w = size.width
                val h = size.height
                val cx = w * 0.5f
                val liftPx = -floatNorm * 5.dp.toPx()

                val shadowScale = 1f - floatNorm * 0.12f
                val shadowW = 54.dp.toPx() * shadowScale
                val shadowH = 7.dp.toPx() * shadowScale
                val shadowAlpha = (if (fluent.isDark) 0.24f else 0.14f) * (1f - floatNorm * 0.22f)
                drawOval(
                    color = fluent.accent.copy(alpha = shadowAlpha),
                    topLeft = Offset(cx - shadowW * 0.5f, h - 10.dp.toPx() - shadowH * 0.5f),
                    size = Size(shadowW, shadowH)
                )

                val bookW = 72.dp.toPx()
                val bookH = 44.dp.toPx()
                val halfW = bookW * 0.5f
                val spineX = cx
                val baseY = h * 0.50f + liftPx
                val topY = baseY - bookH * 0.45f
                val bottomY = baseY + bookH * 0.45f
                val curveLift = 5.dp.toPx()

                val coverStroke = 2.2.dp.toPx()
                val coverLeft = Path().apply {
                    moveTo(spineX, bottomY + 2.dp.toPx())
                    quadraticTo(spineX - halfW * 0.5f, bottomY - curveLift * 0.4f, spineX - halfW - 3.dp.toPx(), bottomY + 1.dp.toPx())
                    lineTo(spineX - halfW - 3.dp.toPx(), topY + 2.dp.toPx())
                    quadraticTo(spineX - halfW * 0.5f, topY - curveLift * 0.3f, spineX, topY + 3.dp.toPx())
                    close()
                }
                val coverRight = Path().apply {
                    moveTo(spineX, bottomY + 2.dp.toPx())
                    quadraticTo(spineX + halfW * 0.5f, bottomY - curveLift * 0.4f, spineX + halfW + 3.dp.toPx(), bottomY + 1.dp.toPx())
                    lineTo(spineX + halfW + 3.dp.toPx(), topY + 2.dp.toPx())
                    quadraticTo(spineX + halfW * 0.5f, topY - curveLift * 0.3f, spineX, topY + 3.dp.toPx())
                    close()
                }
                drawPath(coverLeft, color = fluent.accent.copy(alpha = 0.22f))
                drawPath(coverRight, color = fluent.accent.copy(alpha = 0.22f))
                drawPath(
                    coverLeft,
                    color = fluent.accent,
                    style = Stroke(width = coverStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    coverRight,
                    color = fluent.accent,
                    style = Stroke(width = coverStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val leftPage = Path().apply {
                    moveTo(spineX, bottomY - 1.dp.toPx())
                    quadraticTo(spineX - halfW * 0.48f, bottomY - curveLift, spineX - halfW + 1.dp.toPx(), bottomY - 3.dp.toPx())
                    lineTo(spineX - halfW + 1.dp.toPx(), topY - 1.dp.toPx())
                    quadraticTo(spineX - halfW * 0.48f, topY - curveLift, spineX, topY + 1.dp.toPx())
                    close()
                }
                val rightPage = Path().apply {
                    moveTo(spineX, bottomY - 1.dp.toPx())
                    quadraticTo(spineX + halfW * 0.48f, bottomY - curveLift, spineX + halfW - 1.dp.toPx(), bottomY - 3.dp.toPx())
                    lineTo(spineX + halfW - 1.dp.toPx(), topY - 1.dp.toPx())
                    quadraticTo(spineX + halfW * 0.48f, topY - curveLift, spineX, topY + 1.dp.toPx())
                    close()
                }
                drawPath(leftPage, color = fluent.surfaceElevated)
                drawPath(rightPage, color = fluent.surfaceElevated)
                drawPath(
                    leftPage,
                    color = fluent.borderStrong,
                    style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
                )
                drawPath(
                    rightPage,
                    color = fluent.borderStrong,
                    style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
                )

                val inkLineColor = fluent.textTertiary.copy(alpha = 0.42f)
                val lineStroke = 1.2.dp.toPx()
                for (i in 0 until 3) {
                    val ly = topY + 9.dp.toPx() + i * 7.5.dp.toPx()
                    drawLine(
                        color = inkLineColor,
                        start = Offset(spineX - halfW + 7.dp.toPx(), ly),
                        end = Offset(spineX - 7.dp.toPx(), ly + 1.5.dp.toPx()),
                        strokeWidth = lineStroke,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = inkLineColor,
                        start = Offset(spineX + 7.dp.toPx(), ly + 1.5.dp.toPx()),
                        end = Offset(spineX + halfW - 7.dp.toPx(), ly),
                        strokeWidth = lineStroke,
                        cap = StrokeCap.Round
                    )
                }

                val angle = flipPhase * PI.toFloat()
                val cosA = cos(angle.toDouble()).toFloat()
                val sinA = sin(angle.toDouble()).toFloat()
                val turnTipX = spineX + cosA * (halfW - 1.dp.toPx())
                val arcLift = sinA * 15.dp.toPx()
                val ctrlX = spineX + cosA * (halfW * 0.52f)
                val turnTopY = topY - 1.dp.toPx() - arcLift * 0.85f
                val turnBottomY = bottomY - 3.dp.toPx() - arcLift * 0.55f

                val turningPage = Path().apply {
                    moveTo(spineX, bottomY - 1.dp.toPx())
                    quadraticTo(ctrlX, bottomY - curveLift - arcLift * 0.45f, turnTipX, turnBottomY)
                    lineTo(turnTipX, turnTopY)
                    quadraticTo(ctrlX, topY - curveLift - arcLift * 0.7f, spineX, topY + 1.dp.toPx())
                    close()
                }
                val pageShade = if (flipPhase < 0.5f) {
                    fluent.surfaceElevated
                } else {
                    fluent.accentContainer.copy(alpha = if (fluent.isDark) 0.55f else 0.72f)
                }
                drawPath(turningPage, color = pageShade)
                drawPath(
                    turningPage,
                    color = fluent.accent.copy(alpha = 0.85f),
                    style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                drawRoundRect(
                    color = fluent.accent,
                    topLeft = Offset(spineX - 2.dp.toPx(), topY),
                    size = Size(4.dp.toPx(), bottomY - topY + 2.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
            }

            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    letterSpacing = 0.6.sp
                ),
                fontWeight = FontWeight.Medium,
                color = fluent.textSecondary,
                modifier = Modifier.graphicsLayer {
                    val floatNorm = sin(floatPhaseState.value.toDouble()).toFloat()
                    alpha = 0.72f + 0.28f * ((floatNorm + 1f) * 0.5f)
                }
            )
        }
    }
}

@Composable
fun BookPageTurnStage(
    pageKey: String,
    pageDirection: Int,
    isLoadingPage: Boolean,
    loadingLabel: String,
    modifier: Modifier = Modifier,
    loaderBottomPadding: Dp = 0.dp,
    content: @Composable () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val tabActive = LocalTabActive.current
    val density = LocalDensity.current
    val rtlSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val dir = (if (pageDirection >= 0) 1f else -1f) * rtlSign
    val slideDistancePx = with(density) { 32.dp.toPx() }
    val outgoingShiftPx = with(density) { 24.dp.toPx() }

    var lastSettledKey by remember { mutableStateOf<String?>(null) }
    val turnProgress = remember { Animatable(0f) }
    val outgoingProgress = remember { Animatable(if (isLoadingPage) 1f else 0f) }

    LaunchedEffect(pageKey, isLoadingPage, reduceMotion) {
        if (isLoadingPage) {
            if (reduceMotion) {
                turnProgress.snapTo(0f)
                outgoingProgress.snapTo(1f)
            } else {
                coroutineScope {
                    if (turnProgress.value > 0.001f) {
                        launch {
                            turnProgress.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = 120,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        }
                    }
                    launch {
                        outgoingProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = 220,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                }
            }
            return@LaunchedEffect
        }

        val prev = lastSettledKey
        lastSettledKey = pageKey
        if (reduceMotion || prev == null) {
            outgoingProgress.snapTo(0f)
            turnProgress.snapTo(0f)
        } else if (prev != pageKey) {
            outgoingProgress.snapTo(0f)
            turnProgress.snapTo(1f)
            turnProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 280, easing = SmoothOutEasing)
            )
        } else if (outgoingProgress.value > 0.001f) {
            outgoingProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 220, easing = SmoothOutEasing)
            )
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val inP = if (reduceMotion) 0f else turnProgress.value
                    val outP = outgoingProgress.value.coerceIn(0f, 1f)
                    val outShift = if (reduceMotion) 0f else -dir * outgoingShiftPx * outP
                    val inShift = if (reduceMotion) 0f else dir * slideDistancePx * inP
                    translationX = inShift + outShift
                    if (!reduceMotion && inP > 0.001f) {
                        rotationY = dir * 6.5f * inP
                        cameraDistance = 14f * density.density
                    } else {
                        rotationY = 0f
                    }
                    val inAlpha = (1f - 0.16f * inP).coerceIn(0f, 1f)
                    val outAlpha = (1f - 0.62f * outP).coerceIn(0.38f, 1f)
                    alpha = (inAlpha * outAlpha).coerceIn(0f, 1f)
                }
        ) {
            content()
        }

        val veilColor = fluent.canvas.copy(alpha = 0.62f)
        if (reduceMotion) {
            if (isLoadingPage) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(veilColor)
                ) {
                    FloatingBookLoader(
                        label = loadingLabel,
                        modifier = Modifier.padding(bottom = loaderBottomPadding)
                    )
                }
            }
        } else {
            AnimatedVisibility(
                visible = isLoadingPage,
                enter = fadeIn(tween(durationMillis = 130, easing = LucianMotionTokens.Ease)),
                exit = fadeOut(tween(durationMillis = 180, easing = LucianMotionTokens.Ease)),
                modifier = Modifier.fillMaxSize()
            ) {
                val pulseAlphaState: State<Float> = if (tabActive) {
                    val inf = rememberInfiniteTransition(label = "bookStageVeilPulse")
                    inf.animateFloat(
                        initialValue = 0.02f,
                        targetValue = 0.07f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "bookStageVeilPulseAlpha"
                    )
                } else {
                    remember { mutableFloatStateOf(0.03f) }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(veilColor)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(color = fluent.accent.copy(alpha = pulseAlphaState.value))
                    }
                    FloatingBookLoader(
                        label = loadingLabel,
                        modifier = Modifier.padding(bottom = loaderBottomPadding)
                    )
                }
            }
        }
    }
}
