/* Lucian UX/UI Prompt #438 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#438 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class LucianLoadingDoneState {
    IDLE,
    LOADING,
    SUCCESS
}

object LucianLoadingDoneDefaults {
    const val SUCCESS_HOLD_MS: Long = 1000L
    const val REDUCED_MOTION_SUCCESS_HOLD_MS: Long = 600L

    fun successHoldMs(reduceMotion: Boolean): Long {
        return if (reduceMotion) REDUCED_MOTION_SUCCESS_HOLD_MS else SUCCESS_HOLD_MS
    }
}

private const val WIDTH_SHRINK_MS = 460
private const val WIDTH_REGROW_MS = 620
private const val COLOR_TRANSITION_MS = 350
private const val SPINNER_ROTATION_MS = 750
private const val SUCCESS_POP_MS = 500
private const val CHECK_DRAW_MS = 360

@Composable
fun LucianLoadingDoneButton(
    state: LucianLoadingDoneState,
    onClick: () -> Unit,
    idleLabel: String,
    successLabel: String = "Done",
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 44.dp,
    minIdleWidth: Dp = 112.dp
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val heightPx = with(density) { height.toPx() }
    val minIdlePx = with(density) { minIdleWidth.toPx() }
    val successWidthPx = with(density) { maxOf(minIdleWidth, 108.dp).toPx() }

    val widthAnim = remember { Animatable(minIdlePx) }
    val labelAlpha = remember { Animatable(if (state == LucianLoadingDoneState.IDLE) 1f else 0f) }
    val spinnerAlpha = remember { Animatable(if (state == LucianLoadingDoneState.LOADING) 1f else 0f) }
    val checkProgress = remember { Animatable(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0f) }
    val popScale = remember { Animatable(1f) }
    val orbitDeg = remember { Animatable(0f) }
    var prevState by remember { mutableStateOf(state) }

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled && state == LucianLoadingDoneState.IDLE && !reduceMotion) 0.94f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(if (pressed) 120 else 360, easing = LucianMotionTokens.Spring, reduceMotion = reduceMotion),
        label = "loadingDonePress"
    )

    LaunchedEffect(state, reduceMotion) {
        val targetW = when (state) {
            LucianLoadingDoneState.IDLE -> minIdlePx
            LucianLoadingDoneState.LOADING -> heightPx
            LucianLoadingDoneState.SUCCESS -> successWidthPx
        }
        val was = prevState
        prevState = state
        if (reduceMotion) {
            widthAnim.snapTo(targetW)
            labelAlpha.snapTo(if (state == LucianLoadingDoneState.IDLE) 1f else 0f)
            spinnerAlpha.snapTo(if (state == LucianLoadingDoneState.LOADING) 1f else 0f)
            checkProgress.snapTo(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0f)
            popScale.snapTo(1f)
            return@LaunchedEffect
        }
        launch {
            widthAnim.animateTo(
                targetValue = targetW,
                animationSpec = tween(
                    durationMillis = if (state == LucianLoadingDoneState.LOADING) WIDTH_SHRINK_MS else WIDTH_REGROW_MS,
                    easing = LucianMotionTokens.Spring
                )
            )
        }
        launch {
            labelAlpha.animateTo(
                targetValue = if (state == LucianLoadingDoneState.IDLE) 1f else 0f,
                animationSpec = tween(220, delayMillis = if (state == LucianLoadingDoneState.IDLE) 140 else 0, easing = LucianMotionTokens.Ease)
            )
        }
        launch {
            spinnerAlpha.animateTo(
                targetValue = if (state == LucianLoadingDoneState.LOADING) 1f else 0f,
                animationSpec = tween(180, delayMillis = if (state == LucianLoadingDoneState.LOADING) 120 else 0)
            )
        }
        if (state == LucianLoadingDoneState.SUCCESS) {
            launch {
                popScale.snapTo(1f)
                popScale.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = SUCCESS_POP_MS
                        1.06f at 180 using LucianMotionTokens.Ease
                        1f at SUCCESS_POP_MS
                    }
                )
            }
            launch {
                delay(100L)
                checkProgress.snapTo(0f)
                checkProgress.animateTo(1f, tween(CHECK_DRAW_MS, easing = LucianMotionTokens.Ease))
            }
        } else if (was == LucianLoadingDoneState.SUCCESS) {
            checkProgress.snapTo(0f)
        }
    }

    LaunchedEffect(state, reduceMotion) {
        if (state == LucianLoadingDoneState.LOADING && !reduceMotion) {
            orbitDeg.snapTo(0f)
            orbitDeg.animateTo(
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(SPINNER_ROTATION_MS, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                )
            )
        } else {
            orbitDeg.snapTo(0f)
        }
    }

    val targetBg = when (state) {
        LucianLoadingDoneState.SUCCESS -> fluent.success
        LucianLoadingDoneState.LOADING -> fluent.accent
        LucianLoadingDoneState.IDLE -> if (enabled) fluent.accent else fluent.accent.copy(alpha = 0.45f)
    }
    val bg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = LucianMotionTokens.tweenOrInstant(COLOR_TRANSITION_MS, reduceMotion = reduceMotion),
        label = "loadingDoneBg"
    )
    val contentColor = fluent.onAccent
    val clickableEnabled = enabled && state == LucianLoadingDoneState.IDLE
    val semanticState = when (state) {
        LucianLoadingDoneState.IDLE -> idleLabel
        LucianLoadingDoneState.LOADING -> "$idleLabel, loading"
        LucianLoadingDoneState.SUCCESS -> successLabel
    }

    Box(
        modifier = modifier
            .height(height)
            .layout { measurable, constraints ->
                val targetPx = widthAnim.value.toInt().coerceIn(constraints.minWidth, constraints.maxWidth.coerceAtLeast(heightPx.toInt()))
                val p = measurable.measure(Constraints.fixed(targetPx, heightPx.toInt()))
                layout(targetPx, heightPx.toInt()) { p.place(0, 0) }
            }
            .graphicsLayer {
                val s = pressScale * popScale.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .drawBehind {
                drawRoundRect(color = bg, cornerRadius = CornerRadius(size.height * 0.5f, size.height * 0.5f))
            }
            .semantics {
                role = Role.Button
                contentDescription = semanticState
                stateDescription = semanticState
                if (state != LucianLoadingDoneState.IDLE) liveRegion = LiveRegionMode.Polite
            }
            .clickable(
                enabled = clickableEnabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (labelAlpha.value > 0.02f) {
            Text(
                text = idleLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clearAndSetSemantics {}
                    .padding(horizontal = 16.dp)
                    .graphicsLayer { alpha = labelAlpha.value.coerceIn(0f, 1f) }
            )
        }
        if (spinnerAlpha.value > 0.02f) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        alpha = spinnerAlpha.value.coerceIn(0f, 1f)
                        rotationZ = orbitDeg.value
                    }
                    .drawWithCache {
                        val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                        val pad = stroke.width * 0.5f
                        val arcSize = Size(size.width - stroke.width, size.height - stroke.width)
                        onDrawBehind {
                            drawArc(
                                color = contentColor.copy(alpha = 0.25f),
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = Offset(pad, pad),
                                size = arcSize,
                                style = stroke
                            )
                            drawArc(
                                color = contentColor,
                                startAngle = -90f,
                                sweepAngle = 220f,
                                useCenter = false,
                                topLeft = Offset(pad, pad),
                                size = arcSize,
                                style = stroke
                            )
                        }
                    }
            )
        }
        if (state == LucianLoadingDoneState.SUCCESS || checkProgress.value > 0.02f) {
            val checkPath = remember { Path() }
            val segPath = remember { Path() }
            val measure = remember { PathMeasure() }
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        onDrawBehind {
                            val f = checkProgress.value.coerceIn(0f, 1f)
                            if (f > 0.01f) {
                                checkPath.reset()
                                checkPath.moveTo(w * 0.16f, h * 0.52f)
                                checkPath.lineTo(w * 0.42f, h * 0.78f)
                                checkPath.lineTo(w * 0.86f, h * 0.26f)
                                measure.setPath(checkPath, false)
                                segPath.reset()
                                measure.getSegment(0f, measure.length * f, segPath, true)
                                drawPath(path = segPath, color = contentColor, style = stroke)
                            }
                        }
                    }
            )
        }
    }
}
