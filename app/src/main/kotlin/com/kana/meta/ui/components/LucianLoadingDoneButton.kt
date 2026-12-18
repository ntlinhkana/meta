/* Lucian UX/UI Prompt #438 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#438 */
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
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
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

private const val PRESS_DOWN_MS = 120
private const val PRESS_RELEASE_MS = 500
private const val LABEL_FADE_MS = 220
private const val LABEL_REENTER_SCALE_MS = 300
private const val LABEL_REENTER_DELAY_MS = 160L
private const val WIDTH_SHRINK_MS = 460
private const val WIDTH_FAST_SETTLE_MS = 240
private const val WIDTH_REGROW_MS = 620
private const val COLOR_TRANSITION_MS = 350
private const val SPINNER_ENTER_DELAY_MS = 220L
private const val SPINNER_ROTATION_MS = 750
private const val ICON_FADE_MS = 200
private const val ICON_EXIT_FADE_MS = 180
private const val ICON_SCALE_IN_MS = 400
private const val ICON_SCALE_OUT_MS = 220
private const val SUCCESS_POP_MS = 500
private const val SUCCESS_POP_PEAK_MS = 200
private const val CHECK_DRAW_DELAY_MS = 120L
private const val CHECK_DRAW_MS = 380
private const val RING_DELAY_MS = 100L
private const val RING_EXPAND_MS = 700

@Composable
fun LucianLoadingDoneButton(
    state: LucianLoadingDoneState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String = "Post",
    loadingStateDescription: String = "Publishing",
    successStateDescription: String = "Published",
    minIdleWidth: Dp = 74.dp,
    height: Dp = 46.dp
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 8)

    val labelStyle = MaterialTheme.typography.labelLarge.copy(
        fontSize = 14.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.01).em
    )

    val measuredLabelWidthDp = remember(
        label,
        labelStyle,
        density.density,
        density.fontScale,
        textMeasurer
    ) {
        val result = textMeasurer.measure(
            text = label,
            style = labelStyle,
            maxLines = 1,
            softWrap = false
        )
        with(density) { result.size.width.toDp() }
    }

    val circleDiameter = height
    val idlePillWidth = (measuredLabelWidthDp + 44.dp)
        .coerceAtLeast(minIdleWidth)
        .coerceAtLeast(circleDiameter)

    val latestIdleWidthDp by rememberUpdatedState(idlePillWidth.value)
    val latestCircleDiameterDp by rememberUpdatedState(circleDiameter.value)

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isInteractive = enabled && state == LucianLoadingDoneState.IDLE
    val activePressed = isPressed && isInteractive
    val activeHovered = isHovered && isInteractive && !activePressed

    val pressScaleState = animateFloatAsState(
        targetValue = when {
            reduceMotion -> 1f
            activePressed -> 0.93f
            activeHovered -> 1.02f
            else -> 1f
        },
        animationSpec = when {
            reduceMotion -> LucianMotionTokens.tweenOrInstant(
                durationMillis = 1,
                reduceMotion = true
            )
            activePressed -> tween(
                durationMillis = PRESS_DOWN_MS,
                easing = LucianMotionTokens.Ease
            )
            else -> tween(
                durationMillis = PRESS_RELEASE_MS,
                easing = LucianMotionTokens.Overshoot17
            )
        },
        label = "lucianLoadingDonePressScale"
    )

    val targetBackgroundColor = when (state) {
        LucianLoadingDoneState.IDLE -> if (enabled) fluent.accent else fluent.sunken
        LucianLoadingDoneState.LOADING -> fluent.accent
        LucianLoadingDoneState.SUCCESS -> fluent.success
    }
    val backgroundColorState = animateColorAsState(
        targetValue = targetBackgroundColor,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = COLOR_TRANSITION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianLoadingDoneBg"
    )

    val targetContentColor = when (state) {
        LucianLoadingDoneState.IDLE -> if (enabled) fluent.onAccent else fluent.textTertiary
        LucianLoadingDoneState.LOADING -> fluent.onAccent
        LucianLoadingDoneState.SUCCESS -> fluent.onAccent
    }
    val contentColorState = animateColorAsState(
        targetValue = targetContentColor,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = COLOR_TRANSITION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianLoadingDoneContentColor"
    )

    val disabledBorderAlphaState = animateFloatAsState(
        targetValue = if (state == LucianLoadingDoneState.IDLE && !enabled) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 250,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianLoadingDoneDisabledBorder"
    )

    val widthAnim = remember {
        Animatable(
            if (state == LucianLoadingDoneState.IDLE) idlePillWidth.value else circleDiameter.value
        )
    }
    val labelAlpha = remember { Animatable(if (state == LucianLoadingDoneState.IDLE) 1f else 0f) }
    val labelScale = remember { Animatable(if (state == LucianLoadingDoneState.IDLE) 1f else 0.90f) }
    val spinnerAlpha = remember { Animatable(if (state == LucianLoadingDoneState.LOADING) 1f else 0f) }
    val spinnerScale = remember { Animatable(if (state == LucianLoadingDoneState.LOADING) 1f else 0.4f) }
    val checkAlpha = remember { Animatable(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0f) }
    val checkScale = remember { Animatable(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0.4f) }
    val checkDraw = remember { Animatable(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0f) }
    val popScale = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }
    var ringActive by remember { mutableStateOf(false) }
    var previousState by remember { mutableStateOf(state) }

    val spinnerRotation = remember { Animatable(0f) }
    LaunchedEffect(state, reduceMotion) {
        if (state == LucianLoadingDoneState.LOADING && !reduceMotion) {
            spinnerRotation.snapTo(0f)
            spinnerRotation.animateTo(
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = SPINNER_ROTATION_MS,
                        easing = LinearEasing
                    ),
                    repeatMode = RepeatMode.Restart
                )
            )
        } else {
            spinnerRotation.stop()
            if (reduceMotion) {
                spinnerRotation.snapTo(0f)
            }
        }
    }

    LaunchedEffect(idlePillWidth, circleDiameter) {
        val targetWidth = if (state == LucianLoadingDoneState.IDLE) {
            idlePillWidth.value
        } else {
            circleDiameter.value
        }
        if (!widthAnim.isRunning) {
            widthAnim.snapTo(targetWidth)
        }
    }

    LaunchedEffect(state, reduceMotion) {
        val prev = previousState
        previousState = state
        val idleTarget = latestIdleWidthDp
        val circleTarget = latestCircleDiameterDp
        val targetWidth = if (state == LucianLoadingDoneState.IDLE) idleTarget else circleTarget

        if (reduceMotion || prev == state) {
            ringActive = false
            ringProgress.snapTo(0f)
            popScale.snapTo(1f)
            widthAnim.snapTo(targetWidth)
            labelAlpha.snapTo(if (state == LucianLoadingDoneState.IDLE) 1f else 0f)
            labelScale.snapTo(if (state == LucianLoadingDoneState.IDLE || reduceMotion) 1f else 0.90f)
            spinnerAlpha.snapTo(if (state == LucianLoadingDoneState.LOADING) 1f else 0f)
            spinnerScale.snapTo(if (state == LucianLoadingDoneState.LOADING) 1f else 0.4f)
            checkAlpha.snapTo(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0f)
            checkScale.snapTo(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0.4f)
            checkDraw.snapTo(if (state == LucianLoadingDoneState.SUCCESS) 1f else 0f)
            return@LaunchedEffect
        }

        when (state) {
            LucianLoadingDoneState.IDLE -> {
                ringActive = false
                ringProgress.snapTo(0f)
                launch {
                    popScale.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = 160,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    spinnerAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = ICON_EXIT_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    spinnerScale.animateTo(
                        targetValue = 0.4f,
                        animationSpec = tween(
                            durationMillis = ICON_SCALE_OUT_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    checkAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = ICON_EXIT_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    checkScale.animateTo(
                        targetValue = 0.4f,
                        animationSpec = tween(
                            durationMillis = ICON_SCALE_OUT_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    checkDraw.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = ICON_EXIT_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    widthAnim.animateTo(
                        targetValue = idleTarget,
                        animationSpec = tween(
                            durationMillis = WIDTH_REGROW_MS,
                            easing = LucianMotionTokens.ElasticGrow
                        )
                    )
                }
                launch {
                    delay(LABEL_REENTER_DELAY_MS)
                    launch {
                        labelAlpha.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = LABEL_FADE_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                    launch {
                        labelScale.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = LABEL_REENTER_SCALE_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                }
            }

            LucianLoadingDoneState.LOADING -> {
                ringActive = false
                ringProgress.snapTo(0f)
                launch {
                    popScale.snapTo(1f)
                }
                launch {
                    checkAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 160,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    checkScale.animateTo(
                        targetValue = 0.4f,
                        animationSpec = tween(
                            durationMillis = 200,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    checkDraw.snapTo(0f)
                }
                launch {
                    labelAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = LABEL_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    labelScale.animateTo(
                        targetValue = 0.90f,
                        animationSpec = tween(
                            durationMillis = LABEL_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    widthAnim.animateTo(
                        targetValue = circleTarget,
                        animationSpec = tween(
                            durationMillis = WIDTH_SHRINK_MS,
                            easing = LucianMotionTokens.CircularRevealEase
                        )
                    )
                }
                launch {
                    spinnerAlpha.snapTo(0f)
                    spinnerScale.snapTo(0.4f)
                    delay(SPINNER_ENTER_DELAY_MS)
                    launch {
                        spinnerAlpha.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = ICON_FADE_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                    launch {
                        spinnerScale.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = ICON_SCALE_IN_MS,
                                easing = LucianMotionTokens.Overshoot16
                            )
                        )
                    }
                }
            }

            LucianLoadingDoneState.SUCCESS -> {
                launch {
                    labelAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = ICON_EXIT_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    labelScale.animateTo(
                        targetValue = 0.90f,
                        animationSpec = tween(
                            durationMillis = ICON_EXIT_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    spinnerAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = ICON_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    spinnerScale.animateTo(
                        targetValue = 0.4f,
                        animationSpec = tween(
                            durationMillis = ICON_SCALE_OUT_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    val shrinkDuration = if (prev == LucianLoadingDoneState.IDLE) {
                        WIDTH_SHRINK_MS
                    } else {
                        WIDTH_FAST_SETTLE_MS
                    }
                    widthAnim.animateTo(
                        targetValue = circleTarget,
                        animationSpec = tween(
                            durationMillis = shrinkDuration,
                            easing = LucianMotionTokens.CircularRevealEase
                        )
                    )
                }
                launch {
                    popScale.snapTo(1f)
                    popScale.animateTo(
                        targetValue = 1f,
                        animationSpec = keyframes {
                            durationMillis = SUCCESS_POP_MS
                            1.0f at 0 using LucianMotionTokens.Overshoot17
                            1.12f at SUCCESS_POP_PEAK_MS using LucianMotionTokens.Overshoot17
                            1.0f at SUCCESS_POP_MS
                        }
                    )
                }
                launch {
                    checkAlpha.snapTo(0f)
                    checkScale.snapTo(0.4f)
                    launch {
                        checkAlpha.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = ICON_FADE_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                    launch {
                        checkScale.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = ICON_SCALE_IN_MS,
                                easing = LucianMotionTokens.Overshoot16
                            )
                        )
                    }
                }
                launch {
                    checkDraw.snapTo(0f)
                    delay(CHECK_DRAW_DELAY_MS)
                    checkDraw.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = CHECK_DRAW_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    ringActive = false
                    ringProgress.snapTo(0f)
                    delay(RING_DELAY_MS)
                    ringActive = true
                    try {
                        ringProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = RING_EXPAND_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    } finally {
                        ringActive = false
                    }
                }
            }
        }
    }

    val ringStrokePx = with(density) { 2.dp.toPx() }
    val ringStroke = remember(ringStrokePx) { Stroke(width = ringStrokePx) }
    val disabledBorderStrokePx = with(density) { 1.dp.toPx() }
    val disabledBorderStroke = remember(disabledBorderStrokePx) { Stroke(width = disabledBorderStrokePx) }
    val successColor = fluent.success
    val disabledBorderColor = fluent.border

    Box(
        modifier = modifier
            .size(width = idlePillWidth, height = circleDiameter)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                when (state) {
                    LucianLoadingDoneState.IDLE -> Unit
                    LucianLoadingDoneState.LOADING -> {
                        stateDescription = loadingStateDescription
                        liveRegion = LiveRegionMode.Polite
                    }
                    LucianLoadingDoneState.SUCCESS -> {
                        stateDescription = successStateDescription
                        liveRegion = LiveRegionMode.Polite
                    }
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = isInteractive,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .layout { measurable, _ ->
                    val hPx = circleDiameter.roundToPx().coerceAtLeast(1)
                    val wPx = widthAnim.value
                        .coerceAtLeast(circleDiameter.value * 0.85f)
                        .dp
                        .roundToPx()
                        .coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints.fixed(wPx, hPx))
                    layout(wPx, hPx) {
                        placeable.placeRelative(0, 0)
                    }
                }
                .graphicsLayer {
                    val combinedScale = (pressScaleState.value * popScale.value)
                        .coerceIn(0.80f, 1.25f)
                    scaleX = combinedScale
                    scaleY = combinedScale
                }
                .drawBehind {
                    if (ringActive) {
                        val p = ringProgress.value.coerceIn(0f, 1f)
                        val ringAlpha = (0.7f * (1f - p)).coerceIn(0f, 1f)
                        if (ringAlpha > 0.001f) {
                            val ringScale = 1f + 0.7f * p
                            val cornerRadiusPx = size.height * 0.5f + ringStrokePx * 0.5f
                            scale(scaleX = ringScale, scaleY = ringScale, pivot = center) {
                                drawRoundRect(
                                    color = successColor.copy(alpha = ringAlpha),
                                    topLeft = Offset(-ringStrokePx * 0.5f, -ringStrokePx * 0.5f),
                                    size = Size(
                                        size.width + ringStrokePx,
                                        size.height + ringStrokePx
                                    ),
                                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                                    style = ringStroke
                                )
                            }
                        }
                    }
                }
                .clip(CircleShape)
                .drawBehind {
                    drawRect(color = backgroundColorState.value)
                    val borderAlpha = disabledBorderAlphaState.value.coerceIn(0f, 1f)
                    if (borderAlpha > 0.001f) {
                        val inset = disabledBorderStrokePx * 0.5f
                        val innerCorner = (size.height * 0.5f - inset).coerceAtLeast(0f)
                        drawRoundRect(
                            color = disabledBorderColor.copy(alpha = borderAlpha),
                            topLeft = Offset(inset, inset),
                            size = Size(
                                (size.width - disabledBorderStrokePx).coerceAtLeast(0f),
                                (size.height - disabledBorderStrokePx).coerceAtLeast(0f)
                            ),
                            cornerRadius = CornerRadius(innerCorner, innerCorner),
                            style = disabledBorderStroke
                        )
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = labelStyle,
                color = contentColorState.value,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .wrapContentWidth(unbounded = true)
                    .clearAndSetSemantics {}
                    .graphicsLayer {
                        alpha = labelAlpha.value.coerceIn(0f, 1f)
                        val s = labelScale.value.coerceAtLeast(0f)
                        scaleX = s
                        scaleY = s
                    }
            )

            Spacer(
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer {
                        alpha = spinnerAlpha.value.coerceIn(0f, 1f)
                        val s = spinnerScale.value.coerceAtLeast(0f)
                        scaleX = s
                        scaleY = s
                        rotationZ = if (reduceMotion) 0f else spinnerRotation.value
                    }
                    .drawWithCache {
                        val strokePx = 2.5.dp.toPx()
                        val diameter = (size.minDimension - strokePx).coerceAtLeast(0f)
                        val arcTopLeft = Offset(
                            x = (size.width - diameter) * 0.5f,
                            y = (size.height - diameter) * 0.5f
                        )
                        val arcSize = Size(diameter, diameter)
                        val trackStroke = Stroke(width = strokePx)
                        val headStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                        val headSweep = if (reduceMotion) 225f else 95f
                        onDrawBehind {
                            val a = spinnerAlpha.value.coerceIn(0f, 1f)
                            if (a > 0.001f && diameter > 0f) {
                                val ink = contentColorState.value
                                drawArc(
                                    color = ink.copy(alpha = 0.28f),
                                    startAngle = 0f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = trackStroke
                                )
                                drawArc(
                                    color = ink,
                                    startAngle = -135f,
                                    sweepAngle = headSweep,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = headStroke
                                )
                            }
                        }
                    }
            )

            Spacer(
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer {
                        alpha = checkAlpha.value.coerceIn(0f, 1f)
                        val s = checkScale.value.coerceAtLeast(0f)
                        scaleX = s
                        scaleY = s
                    }
                    .drawWithCache {
                        val sx = size.width / 24f
                        val sy = size.height / 24f
                        val fullCheckPath = Path().apply {
                            moveTo(5.5f * sx, 12.5f * sy)
                            lineTo(10.0f * sx, 17.0f * sy)
                            lineTo(18.5f * sx, 7.5f * sy)
                        }
                        val checkMeasure = PathMeasure().apply {
                            setPath(fullCheckPath, false)
                        }
                        val totalLen = checkMeasure.length
                        val segmentPath = Path()
                        val checkStroke = Stroke(
                            width = 2.8f * sx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                        onDrawBehind {
                            val a = checkAlpha.value.coerceIn(0f, 1f)
                            val progress = checkDraw.value.coerceIn(0f, 1f)
                            if (a > 0.001f && progress > 0.001f && totalLen > 0f) {
                                segmentPath.reset()
                                checkMeasure.getSegment(
                                    startDistance = 0f,
                                    stopDistance = totalLen * progress,
                                    destination = segmentPath,
                                    startWithMoveTo = true
                                )
                                drawPath(
                                    path = segmentPath,
                                    color = contentColorState.value,
                                    style = checkStroke
                                )
                            }
                        }
                    }
            )
        }
    }
}
