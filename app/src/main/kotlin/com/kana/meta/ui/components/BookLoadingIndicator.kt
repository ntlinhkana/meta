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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalTabActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val SmoothOutEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
fun FloatingBookLoader(
    modifier: Modifier = Modifier,
    label: String = "Loading..."
) {
    val fluent = LocalFluentColors.current
    val active = LocalTabActive.current

    val floatPhaseState: State<Float>
    val flipPhaseState: State<Float>
    if (active) {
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
            Spacer(
                modifier = Modifier
                    .size(width = 104.dp, height = 84.dp)
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val cx = w * 0.5f
                        val bookW = 72.dp.toPx()
                        val bookH = 44.dp.toPx()
                        val halfW = bookW * 0.5f
                        val spineX = cx
                        val baseY = h * 0.50f
                        val topY = baseY - bookH * 0.45f
                        val bottomY = baseY + bookH * 0.45f
                        val curveLift = 5.dp.toPx()
                        val dp1 = 1.dp.toPx()
                        val dp2 = 2.dp.toPx()
                        val dp3 = 3.dp.toPx()
                        val dp4 = 4.dp.toPx()
                        val dp5 = 5.dp.toPx()
                        val dp7 = 7.dp.toPx()
                        val dp9 = 9.dp.toPx()
                        val dp10 = 10.dp.toPx()
                        val dp15 = 15.dp.toPx()
                        val lineStep = 7.5.dp.toPx()
                        val lineTilt = 1.5.dp.toPx()
                        val shadowBaseW = 54.dp.toPx()
                        val shadowBaseH = 7.dp.toPx()
                        val baseShadowAlpha = if (fluent.isDark) 0.24f else 0.14f
                        val coverFillColor = fluent.accent.copy(alpha = 0.22f)
                        val inkLineColor = fluent.textTertiary.copy(alpha = 0.42f)
                        val turningStrokeColor = fluent.accent.copy(alpha = 0.85f)
                        val turningBackColor = fluent.accentContainer.copy(alpha = if (fluent.isDark) 0.55f else 0.72f)
                        val coverStrokeStyle = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val pageStrokeStyle = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
                        val turnStrokeStyle = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val lineStrokeWidth = 1.2.dp.toPx()
                        val spineCorner = CornerRadius(dp2, dp2)
                        val spineTopLeft = Offset(spineX - dp2, topY)
                        val spineSize = Size(dp4, bottomY - topY + dp2)

                        val coverLeft = Path().apply {
                            moveTo(spineX, bottomY + dp2)
                            quadraticTo(spineX - halfW * 0.5f, bottomY - curveLift * 0.4f, spineX - halfW - dp3, bottomY + dp1)
                            lineTo(spineX - halfW - dp3, topY + dp2)
                            quadraticTo(spineX - halfW * 0.5f, topY - curveLift * 0.3f, spineX, topY + dp3)
                            close()
                        }
                        val coverRight = Path().apply {
                            moveTo(spineX, bottomY + dp2)
                            quadraticTo(spineX + halfW * 0.5f, bottomY - curveLift * 0.4f, spineX + halfW + dp3, bottomY + dp1)
                            lineTo(spineX + halfW + dp3, topY + dp2)
                            quadraticTo(spineX + halfW * 0.5f, topY - curveLift * 0.3f, spineX, topY + dp3)
                            close()
                        }
                        val leftPage = Path().apply {
                            moveTo(spineX, bottomY - dp1)
                            quadraticTo(spineX - halfW * 0.48f, bottomY - curveLift, spineX - halfW + dp1, bottomY - dp3)
                            lineTo(spineX - halfW + dp1, topY - dp1)
                            quadraticTo(spineX - halfW * 0.48f, topY - curveLift, spineX, topY + dp1)
                            close()
                        }
                        val rightPage = Path().apply {
                            moveTo(spineX, bottomY - dp1)
                            quadraticTo(spineX + halfW * 0.48f, bottomY - curveLift, spineX + halfW - dp1, bottomY - dp3)
                            lineTo(spineX + halfW - dp1, topY - dp1)
                            quadraticTo(spineX + halfW * 0.48f, topY - curveLift, spineX, topY + dp1)
                            close()
                        }
                        val turningPage = Path()

                        onDrawBehind {
                            val floatNorm = sin(floatPhaseState.value.toDouble()).toFloat()
                            val flipPhase = flipPhaseState.value
                            val liftPx = -floatNorm * dp5

                            val shadowScale = 1f - floatNorm * 0.12f
                            val shadowW = shadowBaseW * shadowScale
                            val shadowH = shadowBaseH * shadowScale
                            val shadowAlpha = baseShadowAlpha * (1f - floatNorm * 0.22f)
                            drawOval(
                                color = fluent.accent.copy(alpha = shadowAlpha),
                                topLeft = Offset(cx - shadowW * 0.5f, h - dp10 - shadowH * 0.5f),
                                size = Size(shadowW, shadowH)
                            )

                            translate(top = liftPx) {
                                drawPath(coverLeft, color = coverFillColor)
                                drawPath(coverRight, color = coverFillColor)
                                drawPath(coverLeft, color = fluent.accent, style = coverStrokeStyle)
                                drawPath(coverRight, color = fluent.accent, style = coverStrokeStyle)

                                drawPath(leftPage, color = fluent.surfaceElevated)
                                drawPath(rightPage, color = fluent.surfaceElevated)
                                drawPath(leftPage, color = fluent.borderStrong, style = pageStrokeStyle)
                                drawPath(rightPage, color = fluent.borderStrong, style = pageStrokeStyle)

                                for (i in 0 until 3) {
                                    val ly = topY + dp9 + i * lineStep
                                    drawLine(
                                        color = inkLineColor,
                                        start = Offset(spineX - halfW + dp7, ly),
                                        end = Offset(spineX - dp7, ly + lineTilt),
                                        strokeWidth = lineStrokeWidth,
                                        cap = StrokeCap.Round
                                    )
                                    drawLine(
                                        color = inkLineColor,
                                        start = Offset(spineX + dp7, ly + lineTilt),
                                        end = Offset(spineX + halfW - dp7, ly),
                                        strokeWidth = lineStrokeWidth,
                                        cap = StrokeCap.Round
                                    )
                                }

                                val angle = flipPhase * PI.toFloat()
                                val cosA = cos(angle.toDouble()).toFloat()
                                val sinA = sin(angle.toDouble()).toFloat()
                                val turnTipX = spineX + cosA * (halfW - dp1)
                                val arcLift = sinA * dp15
                                val ctrlX = spineX + cosA * (halfW * 0.52f)
                                val turnTopY = topY - dp1 - arcLift * 0.85f
                                val turnBottomY = bottomY - dp3 - arcLift * 0.55f

                                turningPage.reset()
                                turningPage.moveTo(spineX, bottomY - dp1)
                                turningPage.quadraticTo(ctrlX, bottomY - curveLift - arcLift * 0.45f, turnTipX, turnBottomY)
                                turningPage.lineTo(turnTipX, turnTopY)
                                turningPage.quadraticTo(ctrlX, topY - curveLift - arcLift * 0.7f, spineX, topY + dp1)
                                turningPage.close()

                                val pageShade = if (flipPhase < 0.5f) fluent.surfaceElevated else turningBackColor
                                drawPath(turningPage, color = pageShade)
                                drawPath(turningPage, color = turningStrokeColor, style = turnStrokeStyle)

                                drawRoundRect(
                                    color = fluent.accent,
                                    topLeft = spineTopLeft,
                                    size = spineSize,
                                    cornerRadius = spineCorner
                                )
                            }
                        }
                    }
            )

            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    letterSpacing = 0.6.sp
                ),
                fontWeight = FontWeight.Medium,
                color = fluent.textSecondary,
                modifier = Modifier.graphicsLayer {
                    val fn = sin(floatPhaseState.value.toDouble()).toFloat()
                    alpha = 0.72f + 0.28f * ((fn + 1f) * 0.5f)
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
    val reduceMotion = com.kana.meta.ui.theme.LocalReduceMotion.current
    val density = LocalDensity.current
    val slideDistancePx = with(density) { 32.dp.toPx() }
    val dir = if (pageDirection >= 0) 1f else -1f

    var lastSettledKey by remember { mutableStateOf<String?>(null) }
    val turnProgress = remember { Animatable(0f) }

    LaunchedEffect(pageKey, isLoadingPage, reduceMotion) {
        if (isLoadingPage) return@LaunchedEffect
        val prev = lastSettledKey
        lastSettledKey = pageKey
        if (reduceMotion) {
            turnProgress.snapTo(0f)
        } else if (prev != null && prev != pageKey) {
            turnProgress.snapTo(1f)
            turnProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 280, easing = SmoothOutEasing)
            )
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = if (reduceMotion) 0f else turnProgress.value
                    if (p > 0.001f) {
                        translationX = dir * slideDistancePx * p
                        rotationY = dir * 6.5f * p
                        alpha = 1f - 0.16f * p
                        cameraDistance = 14f * density.density
                    }
                }
        ) {
            content()
        }

        if (reduceMotion) {
            if (isLoadingPage) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(fluent.canvas)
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
                enter = fadeIn(tween(180, easing = SmoothOutEasing)),
                exit = fadeOut(tween(150, easing = SmoothOutEasing)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(fluent.canvas)
                ) {
                    FloatingBookLoader(
                        label = loadingLabel,
                        modifier = Modifier.padding(bottom = loaderBottomPadding)
                    )
                }
            }
        }
    }
}
