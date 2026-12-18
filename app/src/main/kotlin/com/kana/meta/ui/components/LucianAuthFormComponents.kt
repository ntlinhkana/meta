/* Lucian UX/UI Prompt #403 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#403 */
package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens

enum class LucianAuthSubmitState {
    IDLE,
    BUSY,
    SUCCESS
}

@Composable
fun LucianAuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePasswordVisible: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    errorText: String? = null,
    errorShakeNonce: Int = 0,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    var isFocused by remember { mutableStateOf(false) }
    val isError = !errorText.isNullOrBlank()
    val isFloating = isFocused || value.isNotEmpty()
    val showPasswordEye = isPassword && onTogglePasswordVisible != null
    val hasTrailingRow = trailingContent != null || showPasswordEye

    var latestErrorText by remember { mutableStateOf(errorText.orEmpty()) }
    LaunchedEffect(errorText) {
        if (!errorText.isNullOrBlank()) {
            latestErrorText = errorText
        }
    }
    val renderedErrorText = if (!errorText.isNullOrBlank()) errorText else latestErrorText

    val borderColor by animateColorAsState(
        targetValue = when {
            isError -> fluent.danger.copy(alpha = 0.55f)
            isFocused && enabled -> fluent.accent
            else -> fluent.borderStrong
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldBorderColor"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (isFocused && !isError && enabled) 1.5.dp else 1.dp,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldBorderWidth"
    )
    val glowProgress by animateFloatAsState(
        targetValue = if (isFocused && !isError && enabled) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldGlow"
    )
    val underlineProgress by animateFloatAsState(
        targetValue = if (isError) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 500,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldUnderline"
    )
    val floatProgress by animateFloatAsState(
        targetValue = if (isFloating) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 400,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldLabelFloat"
    )
    val labelColor by animateColorAsState(
        targetValue = when {
            isError -> fluent.danger
            isFocused && enabled -> fluent.accent
            value.isNotEmpty() -> fluent.textSecondary
            else -> fluent.textTertiary
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldLabelColor"
    )
    val errorAlpha by animateFloatAsState(
        targetValue = if (isError) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldErrorAlpha"
    )
    val errorSlide by animateFloatAsState(
        targetValue = if (isError) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 350,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthFieldErrorSlide"
    )

    val shakeOffsetDp = remember { Animatable(0f) }
    LaunchedEffect(isError) {
        if (!isError) {
            shakeOffsetDp.snapTo(0f)
        }
    }
    LaunchedEffect(errorShakeNonce) {
        if (errorShakeNonce > 0 && isError) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (reduceMotion) {
                shakeOffsetDp.snapTo(0f)
            } else {
                shakeOffsetDp.snapTo(0f)
                shakeOffsetDp.animateTo(
                    targetValue = 0f,
                    animationSpec = keyframes {
                        durationMillis = 450
                        0f at 0 using LucianMotionTokens.ShakeEase
                        (-7f) at 68 using LucianMotionTokens.ShakeEase
                        6f at 158 using LucianMotionTokens.ShakeEase
                        (-4f) at 248 using LucianMotionTokens.ShakeEase
                        2f at 338 using LucianMotionTokens.ShakeEase
                        0f at 450
                    }
                )
            }
        }
    }

    val textStyle = MaterialTheme.typography.bodyMedium.copy(
        color = fluent.textPrimary,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = if (isPassword && !passwordVisible && value.isNotEmpty()) {
            0.14.em
        } else {
            TextUnit.Unspecified
        }
    )
    val extraFontScale = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
    val fieldMinHeight = (54f + extraFontScale * 18f).dp
    val inputTopPadding = (22f + extraFontScale * 12f).dp
    val inputBottomPadding = (6f + extraFontScale * 4f).dp
    val labelRestTopPadding = (17f + extraFontScale * 5f).dp
    val labelFloatShiftDp = (10f + extraFontScale * 3f).dp
    val contentEndPadding = if (hasTrailingRow) 6.dp else 15.dp

    Column(modifier = modifier.fillMaxWidth()) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = textStyle,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = if (isPassword && !passwordVisible) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            cursorBrush = SolidColor(fluent.accent),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = fieldMinHeight)
                .graphicsLayer {
                    translationX = shakeOffsetDp.value.dp.toPx()
                }
                .registerFocusedTextFieldBounds()
                .onFocusChanged { focusState ->
                    isFocused = focusState.isFocused
                }
                .semantics {
                    if (isError && !errorText.isNullOrBlank()) {
                        error(errorText)
                    }
                },
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = fieldMinHeight)
                        .graphicsLayer {
                            alpha = if (enabled) 1f else 0.65f
                        }
                        .drawBehind {
                            val cornerPx = 12.dp.toPx()
                            val glowPx = 4.dp.toPx()
                            val clampedGlow = glowProgress.coerceIn(0f, 1f)
                            if (clampedGlow > 0.001f) {
                                val outerCorner = cornerPx + glowPx
                                drawRoundRect(
                                    color = fluent.accent.copy(alpha = (0.14f * clampedGlow).coerceIn(0f, 1f)),
                                    topLeft = Offset(-glowPx, -glowPx),
                                    size = Size(size.width + glowPx * 2f, size.height + glowPx * 2f),
                                    cornerRadius = CornerRadius(outerCorner, outerCorner)
                                )
                            }
                            drawRoundRect(
                                color = fluent.surface,
                                cornerRadius = CornerRadius(cornerPx, cornerPx)
                            )
                            val strokePx = borderWidth.toPx()
                            val halfStroke = strokePx / 2f
                            drawRoundRect(
                                color = borderColor,
                                topLeft = Offset(halfStroke, halfStroke),
                                size = Size(
                                    (size.width - strokePx).coerceAtLeast(0f),
                                    (size.height - strokePx).coerceAtLeast(0f)
                                ),
                                cornerRadius = CornerRadius(
                                    (cornerPx - halfStroke).coerceAtLeast(0f),
                                    (cornerPx - halfStroke).coerceAtLeast(0f)
                                ),
                                style = Stroke(width = strokePx)
                            )
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = fieldMinHeight),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = fieldMinHeight)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = 15.dp,
                                        top = inputTopPadding,
                                        bottom = inputBottomPadding,
                                        end = contentEndPadding
                                    ),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                innerTextField()
                            }

                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = FontWeight.Normal
                                ),
                                color = labelColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopStart)
                                    .padding(
                                        start = 15.dp,
                                        top = labelRestTopPadding,
                                        end = contentEndPadding
                                    )
                                    .graphicsLayer {
                                        val progress = floatProgress
                                        val scaleVal = (1f - 0.24f * progress).coerceIn(0.60f, 1.15f)
                                        translationY = (-labelFloatShiftDp.toPx()) * progress
                                        scaleX = scaleVal
                                        scaleY = scaleVal
                                        transformOrigin = TransformOrigin(if (isRtl) 1f else 0f, 0f)
                                    }
                            )
                        }

                        if (hasTrailingRow) {
                            Row(
                                modifier = Modifier.padding(end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                trailingContent?.invoke(this)
                                if (isPassword && onTogglePasswordVisible != null) {
                                    LucianPasswordEyeButton(
                                        visible = passwordVisible,
                                        onToggle = onTogglePasswordVisible,
                                        enabled = enabled
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(2.dp)
                            .graphicsLayer {
                                val clamped = underlineProgress.coerceIn(0f, 1f)
                                scaleX = clamped
                                transformOrigin = TransformOrigin(if (isRtl) 1f else 0f, 0.5f)
                                alpha = if (clamped > 0.001f) 1f else 0f
                            }
                            .background(fluent.danger, RoundedCornerShape(2.dp))
                    )
                }
            }
        )

        AnimatedVisibility(
            visible = isError,
            enter = expandVertically(
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 220,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                clip = false
            ),
            exit = shrinkVertically(
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 200,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                clip = false
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 20.dp)
                    .padding(start = 4.dp, top = 5.dp, end = 4.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                    }
            ) {
                Text(
                    text = renderedErrorText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = fluent.danger,
                    modifier = Modifier.graphicsLayer {
                        alpha = errorAlpha.coerceIn(0f, 1f)
                        translationY = (-4.dp.toPx()) * (1f - errorSlide)
                    }
                )
            }
        }
    }
}

@Composable
fun LucianPasswordEyeButton(
    visible: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val description = if (visible) "Hide password" else "Show password"

    val iconColor by animateColorAsState(
        targetValue = when {
            !enabled -> fluent.textTertiary.copy(alpha = 0.55f)
            isPressed -> fluent.textPrimary
            visible -> fluent.textSecondary
            else -> fluent.textTertiary
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianEyeIconColor"
    )
    val containerColor by animateColorAsState(
        targetValue = if (isPressed && enabled) fluent.surfaceElevated else Color.Transparent,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianEyeBgColor"
    )
    val lidScaleY by animateFloatAsState(
        targetValue = if (visible) 1f else 0.10f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 450,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianEyeLidScaleY"
    )
    val lashAlpha by animateFloatAsState(
        targetValue = if (visible) 0f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianEyeLashAlpha"
    )
    val lashLiftProgress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 400,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianEyeLashLift"
    )

    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(shape)
            .background(containerColor, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = description,
                onClick = onToggle
            )
            .semantics {
                contentDescription = description
                stateDescription = if (visible) "Shown" else "Hidden"
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .drawWithCache {
                    val sx = size.width / 20f
                    val sy = size.height / 20f
                    val lidPath = Path().apply {
                        moveTo(2f * sx, 10f * sy)
                        cubicTo(2f * sx, 10f * sy, 5f * sx, 4.8f * sy, 10f * sx, 4.8f * sy)
                        cubicTo(15f * sx, 4.8f * sy, 18f * sx, 10f * sy, 18f * sx, 10f * sy)
                        cubicTo(18f * sx, 10f * sy, 15f * sx, 15.2f * sy, 10f * sx, 15.2f * sy)
                        cubicTo(5f * sx, 15.2f * sy, 2f * sx, 10f * sy, 2f * sx, 10f * sy)
                        close()
                    }
                    val lashPath = Path().apply {
                        moveTo(3f * sx, 10.4f * sy)
                        cubicTo(5f * sx, 12.8f * sy, 7.4f * sx, 13.8f * sy, 10f * sx, 13.8f * sy)
                        cubicTo(12.6f * sx, 13.8f * sy, 15f * sx, 12.8f * sy, 17f * sx, 10.4f * sy)
                        moveTo(6f * sx, 13f * sy)
                        lineTo(5f * sx, 14.6f * sy)
                        moveTo(10f * sx, 14f * sy)
                        lineTo(10f * sx, 15.8f * sy)
                        moveTo(14f * sx, 13f * sy)
                        lineTo(15f * sx, 14.6f * sy)
                    }
                    val stroke = Stroke(
                        width = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    val pivot = Offset(10f * sx, 10f * sy)
                    val pupilRadius = 2.4f * sx
                    onDrawBehind {
                        val clampedScaleY = lidScaleY.coerceIn(0.02f, 1.25f)
                        scale(
                            scaleX = 1f,
                            scaleY = clampedScaleY,
                            pivot = pivot
                        ) {
                            drawPath(
                                path = lidPath,
                                color = iconColor,
                                style = stroke
                            )
                            drawCircle(
                                color = iconColor,
                                radius = pupilRadius,
                                center = pivot,
                                style = stroke
                            )
                        }
                        val clampedLashAlpha = lashAlpha.coerceIn(0f, 1f)
                        if (clampedLashAlpha > 0.001f) {
                            val lashColor = iconColor.copy(
                                alpha = (iconColor.alpha * clampedLashAlpha).coerceIn(0f, 1f)
                            )
                            translate(top = (-3.dp.toPx()) * lashLiftProgress) {
                                drawPath(
                                    path = lashPath,
                                    color = lashColor,
                                    style = stroke
                                )
                            }
                        }
                    }
                }
        )
    }
}

@Composable
fun LucianAuthSubmitButton(
    label: String,
    state: LucianAuthSubmitState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val isCompact = state != LucianAuthSubmitState.IDLE
    val isInteractive = enabled && state == LucianAuthSubmitState.IDLE
    val activePressed = isPressed && isInteractive
    val contentColor = fluent.onAccent

    val targetBgColor = when (state) {
        LucianAuthSubmitState.SUCCESS -> fluent.success
        LucianAuthSubmitState.BUSY -> fluent.accent
        LucianAuthSubmitState.IDLE -> if (enabled) fluent.accent else fluent.accent.copy(alpha = 0.55f)
    }
    val backgroundColor by animateColorAsState(
        targetValue = targetBgColor,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 350,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitBg"
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (isCompact) 24.dp else 14.dp,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 450,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitCorner"
    )
    val pressScaleX by animateFloatAsState(
        targetValue = if (activePressed) 0.97f else 1f,
        animationSpec = if (activePressed) {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 100,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        } else {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 400,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            )
        },
        label = "lucianAuthSubmitPressX"
    )
    val pressScaleY by animateFloatAsState(
        targetValue = if (activePressed) 0.94f else 1f,
        animationSpec = if (activePressed) {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 100,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        } else {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 400,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            )
        },
        label = "lucianAuthSubmitPressY"
    )
    val labelAlpha by animateFloatAsState(
        targetValue = if (state == LucianAuthSubmitState.IDLE) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitLabelAlpha"
    )
    val labelScale by animateFloatAsState(
        targetValue = if (state == LucianAuthSubmitState.IDLE) 1f else 0.8f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 400,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitLabelScale"
    )
    val busyAlpha by animateFloatAsState(
        targetValue = if (state == LucianAuthSubmitState.BUSY) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitBusyAlpha"
    )
    val busyScale by animateFloatAsState(
        targetValue = if (state == LucianAuthSubmitState.BUSY) 1f else 0.5f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 400,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitBusyScale"
    )
    val successAlpha by animateFloatAsState(
        targetValue = if (state == LucianAuthSubmitState.SUCCESS) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitSuccessAlpha"
    )
    val successScale by animateFloatAsState(
        targetValue = if (state == LucianAuthSubmitState.SUCCESS) 1f else 0.5f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 400,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianAuthSubmitSuccessScale"
    )
    val checkDrawProgress by animateFloatAsState(
        targetValue = if (state == LucianAuthSubmitState.SUCCESS) 1f else 0f,
        animationSpec = if (state == LucianAuthSubmitState.SUCCESS) {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 400,
                delayMillis = 100,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        } else {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 200,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        },
        label = "lucianAuthSubmitCheckDraw"
    )

    val spinnerRotation = remember { Animatable(0f) }
    LaunchedEffect(state, reduceMotion) {
        if (state == LucianAuthSubmitState.BUSY) {
            spinnerRotation.snapTo(0f)
            if (!reduceMotion) {
                spinnerRotation.animateTo(
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 700, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    )
                )
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val fullWidth = maxWidth
        val minCompactWidth = 48.dp.coerceAtMost(fullWidth)
        val targetWidth = if (isCompact) minCompactWidth else fullWidth
        val animatedWidth by animateDpAsState(
            targetValue = targetWidth,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 550,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            ),
            label = "lucianAuthSubmitWidth"
        )
        val clampedWidth = animatedWidth.coerceIn(40.dp.coerceAtMost(fullWidth), fullWidth)
        val shape = RoundedCornerShape(cornerRadius.coerceAtLeast(0.dp))

        Box(
            modifier = Modifier
                .width(clampedWidth)
                .height(48.dp)
                .graphicsLayer {
                    scaleX = pressScaleX.coerceIn(0.85f, 1.10f)
                    scaleY = pressScaleY.coerceIn(0.85f, 1.10f)
                }
                .clip(shape)
                .background(backgroundColor, shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = isInteractive,
                    role = Role.Button,
                    onClick = onClick
                )
                .semantics {
                    when (state) {
                        LucianAuthSubmitState.IDLE -> Unit
                        LucianAuthSubmitState.BUSY -> {
                            stateDescription = "Submitting"
                            liveRegion = LiveRegionMode.Polite
                        }
                        LucianAuthSubmitState.SUCCESS -> {
                            stateDescription = "Completed"
                            liveRegion = LiveRegionMode.Polite
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val clampedLabelAlpha = labelAlpha.coerceIn(0f, 1f)
            if (clampedLabelAlpha > 0.001f) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .graphicsLayer {
                            alpha = clampedLabelAlpha
                            val s = labelScale.coerceIn(0.65f, 1.15f)
                            scaleX = s
                            scaleY = s
                        }
                )
            }

            val clampedBusyAlpha = busyAlpha.coerceIn(0f, 1f)
            if (clampedBusyAlpha > 0.001f) {
                Canvas(
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            alpha = clampedBusyAlpha
                            val s = busyScale.coerceIn(0.35f, 1.25f)
                            scaleX = s
                            scaleY = s
                            rotationZ = spinnerRotation.value
                        }
                ) {
                    val strokePx = 2.dp.toPx()
                    val inset = strokePx / 2f
                    drawArc(
                        color = contentColor,
                        startAngle = 45f,
                        sweepAngle = 270f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(
                            (size.width - strokePx).coerceAtLeast(0f),
                            (size.height - strokePx).coerceAtLeast(0f)
                        ),
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }
            }

            val clampedSuccessAlpha = successAlpha.coerceIn(0f, 1f)
            if (clampedSuccessAlpha > 0.001f) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            alpha = clampedSuccessAlpha
                            val s = successScale.coerceIn(0.35f, 1.25f)
                            scaleX = s
                            scaleY = s
                        }
                        .drawWithCache {
                            val sx = size.width / 22f
                            val sy = size.height / 22f
                            val fullPath = Path().apply {
                                moveTo(5.5f * sx, 11.5f * sy)
                                lineTo(9.5f * sx, 15.5f * sy)
                                lineTo(17f * sx, 7.5f * sy)
                            }
                            val measure = PathMeasure().apply {
                                setPath(fullPath, false)
                            }
                            val totalLength = measure.length
                            val segmentPath = Path()
                            val stroke = Stroke(
                                width = 2.6.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            onDrawBehind {
                                val progress = checkDrawProgress.coerceIn(0f, 1f)
                                if (progress > 0.001f && totalLength > 0f) {
                                    segmentPath.reset()
                                    measure.getSegment(
                                        startDistance = 0f,
                                        stopDistance = totalLength * progress,
                                        destination = segmentPath,
                                        startWithMoveTo = true
                                    )
                                    drawPath(
                                        path = segmentPath,
                                        color = contentColor,
                                        style = stroke
                                    )
                                }
                            }
                        }
                )
            }
        }
    }
}
