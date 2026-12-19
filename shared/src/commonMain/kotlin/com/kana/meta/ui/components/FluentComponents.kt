package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.ThemePolicy
import com.kana.meta.platform.PlatformIme
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_arrow_back
import com.kana.meta.resources.ic_arrow_forward
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_flag_cn
import com.kana.meta.resources.ic_flag_gb
import com.kana.meta.resources.ic_flag_jp
import com.kana.meta.resources.ic_hashtag
import com.kana.meta.resources.ic_refresh
import com.kana.meta.resources.ic_search
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.launch
import io.github.alexzhirkevich.compottie.Compottie
import io.github.alexzhirkevich.compottie.LottieCompositionSpec
import io.github.alexzhirkevich.compottie.rememberLottieComposition
import io.github.alexzhirkevich.compottie.rememberLottiePainter
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.painterResource

fun Modifier.tactilePressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.97f
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) pressedScale else 1f,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "tactileScale"
    )
    this.graphicsLayer {
        val s = scaleState.value
        scaleX = s
        scaleY = s
    }
}

@Composable
fun FluentCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    backgroundColor: Color = LocalFluentColors.current.surface,
    borderColor: Color = LocalFluentColors.current.border,
    borderWidth: Dp = 1.dp,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val cardModifier = if (onClick != null) {
        modifier
            .tactilePressScale(interactionSource, 0.985f)
            .clip(shape)
            .background(backgroundColor)
            .border(BorderStroke(borderWidth, borderColor), shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    } else {
        modifier
            .clip(shape)
            .background(backgroundColor)
            .border(BorderStroke(borderWidth, borderColor), shape)
    }
    Column(
        modifier = cardModifier.padding(contentPadding),
        content = content
    )
}

@Composable
fun FluentSpringSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    FluentSwitch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled
    )
}

@Composable
fun FluentSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val currentChecked by rememberUpdatedState(checked)
    val currentReduceMotion by rememberUpdatedState(reduceMotion)
    val interactionSource = remember { MutableInteractionSource() }

    val pos = remember { Animatable(if (checked) 1f else 0f) }
    val stretch = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(checked) {
        val target = if (checked) 1f else 0f
        if (!initialized) {
            initialized = true
            pos.snapTo(target)
            stretch.snapTo(0f)
            return@LaunchedEffect
        }
        if (currentReduceMotion) {
            pos.snapTo(target)
            stretch.snapTo(0f)
        } else {
            launch {
                pos.animateTo(
                    targetValue = target,
                    animationSpec = DesignBookmarkMotionTokens.floatSpring(
                        stiffness = DesignBookmarkMotionTokens.ToggleSwitch.POS_K,
                        damping = DesignBookmarkMotionTokens.ToggleSwitch.POS_C
                    )
                )
            }
            launch {
                stretch.animateTo(
                    targetValue = 0f,
                    animationSpec = DesignBookmarkMotionTokens.floatSpring(
                        stiffness = DesignBookmarkMotionTokens.ToggleSwitch.STRETCH_K,
                        damping = DesignBookmarkMotionTokens.ToggleSwitch.STRETCH_C
                    ),
                    initialVelocity = DesignBookmarkMotionTokens.ToggleSwitch.STRETCH_VELOCITY
                )
            }
        }
    }

    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            pos.snapTo(if (currentChecked) 1f else 0f)
            stretch.snapTo(0f)
        }
    }

    val onTrackColor = fluent.accent
    val offTrackColor = if (fluent.isDark) {
        fluent.borderStrong
    } else {
        fluent.borderStrong.copy(alpha = 0.72f)
    }
    val disabledTrackColor = fluent.sunken
    val uncheckedBorderColor = fluent.borderStrong
    val disabledBorderColor = fluent.border
    val onThumbColor = if (enabled) fluent.onAccent else fluent.textTertiary.copy(alpha = 0.65f)
    val offThumbColor = if (enabled) {
        if (fluent.isDark) Color.White else fluent.surfaceElevated
    } else {
        fluent.textTertiary.copy(alpha = 0.65f)
    }

    Spacer(
        modifier = modifier
            .size(
                width = DesignBookmarkMotionTokens.ToggleSwitch.TRACK_WIDTH_DP.dp,
                height = DesignBookmarkMotionTokens.ToggleSwitch.TRACK_HEIGHT_DP.dp
            )
            .toggleable(
                value = checked,
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { next ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(next)
                }
            )
            .drawWithCache {
                val borderWidthPx = 1.dp.toPx()
                val halfBorderPx = borderWidthPx * 0.5f
                val borderStroke = Stroke(width = borderWidthPx)
                val insetPx = DesignBookmarkMotionTokens.ToggleSwitch.KNOB_INSET_DP.dp.toPx()
                val knobBasePx = DesignBookmarkMotionTokens.ToggleSwitch.KNOB_BASE_DP.dp.toPx()
                val travelPx = DesignBookmarkMotionTokens.ToggleSwitch.KNOB_TRAVEL_DP.dp.toPx()
                val maxGrowPx = DesignBookmarkMotionTokens.ToggleSwitch.KNOB_MAX_GROW_DP.dp.toPx()
                val overshootPadPx = 1.5.dp.toPx()
                val trackCornerRadius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                val borderTopLeft = Offset(halfBorderPx, halfBorderPx)
                val borderSize = Size(
                    (size.width - borderWidthPx).coerceAtLeast(0f),
                    (size.height - borderWidthPx).coerceAtLeast(0f)
                )
                val borderRadiusVal = (borderSize.height * 0.5f).coerceAtLeast(0f)
                val borderCornerRadius = CornerRadius(borderRadiusVal, borderRadiusVal)
                onDrawBehind {
                    val p = pos.value.coerceIn(0f, 1f)
                    val trackColor = if (enabled) {
                        lerp(offTrackColor, onTrackColor, p)
                    } else {
                        disabledTrackColor
                    }
                    drawRoundRect(
                        color = trackColor,
                        cornerRadius = trackCornerRadius
                    )

                    if (enabled) {
                        val borderAlpha = (1f - p) * uncheckedBorderColor.alpha
                        if (borderAlpha > 0.004f) {
                            drawRoundRect(
                                color = uncheckedBorderColor.copy(alpha = borderAlpha),
                                topLeft = borderTopLeft,
                                size = borderSize,
                                cornerRadius = borderCornerRadius,
                                style = borderStroke
                            )
                        }
                    } else {
                        drawRoundRect(
                            color = disabledBorderColor,
                            topLeft = borderTopLeft,
                            size = borderSize,
                            cornerRadius = borderCornerRadius,
                            style = borderStroke
                        )
                    }

                    val knobHeight = knobBasePx.coerceAtMost((size.height - insetPx * 2f).coerceAtLeast(0f))
                    val innerTrackWidth = (size.width - insetPx * 2f).coerceAtLeast(0f)
                    if (knobHeight > 0f && innerTrackWidth > 0f) {
                        val effectiveKnobBase = knobHeight.coerceAtMost(innerTrackWidth)
                        val growPx = stretch.value.coerceIn(0f, 1f) * maxGrowPx
                        val knobWidth = (effectiveKnobBase + growPx).coerceAtMost(size.width)
                        val xPx = pos.value * travelPx
                        val rawLeft = insetPx + xPx - growPx * p
                        val minLeft = -overshootPadPx
                        val maxLeft = (size.width - knobWidth + overshootPadPx).coerceAtLeast(minLeft)
                        val knobLeft = rawLeft.coerceIn(minLeft, maxLeft)
                        val knobTop = (size.height - knobHeight) * 0.5f
                        val knobRadius = knobHeight * 0.5f
                        val thumbColor = lerp(offThumbColor, onThumbColor, p)
                        drawRoundRect(
                            color = thumbColor,
                            topLeft = Offset(knobLeft, knobTop),
                            size = Size(knobWidth, knobHeight),
                            cornerRadius = CornerRadius(knobRadius, knobRadius)
                        )
                    }
                }
            }
    )
}

@Composable
fun FluentSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = fluent.accent,
                activeTrackColor = fluent.accent,
                inactiveTrackColor = fluent.borderStrong
            )
        )
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = fluent.accentContainer,
            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.25f))
        ) {
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelLarge,
                color = fluent.textPrimary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
fun FluentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: DrawableResource? = null,
    onClickWithCenterInRoot: ((Offset) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    var chipCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val bg by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.surface,
        animationSpec = tween(if (reduceMotion) 0 else 160),
        label = "chipBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) fluent.onAccent else fluent.textSecondary,
        animationSpec = tween(if (reduceMotion) 0 else 160),
        label = "chipFg"
    )
    val stroke by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.border,
        animationSpec = tween(if (reduceMotion) 0 else 160),
        label = "chipBorder"
    )
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .then(
                if (onClickWithCenterInRoot != null) {
                    Modifier.onGloballyPositioned { coords ->
                        chipCoords = if (coords.isAttached) coords else null
                    }
                } else {
                    Modifier
                }
            )
            .tactilePressScale(interactionSource, 0.96f)
            .clip(RoundedCornerShape(12.dp))
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = {
                    if (onClickWithCenterInRoot != null) {
                        val center = chipCoords
                            ?.takeIf { it.isAttached }
                            ?.boundsInRoot()
                            ?.center
                            ?: Offset.Unspecified
                        onClickWithCenterInRoot(center)
                    } else {
                        onClick()
                    }
                }
            ),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, stroke)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    painter = painterResource(leadingIcon),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun FluentIconButton(
    iconRes: DrawableResource,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalFluentColors.current.textPrimary,
    containerColor: Color = Color.Transparent,
    size: Dp = 42.dp,
    iconSize: Dp = 22.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .tactilePressScale(interactionSource, 0.92f)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
fun VectorLanguageFlag(
    language: Language,
    modifier: Modifier = Modifier,
    width: Dp = 20.dp,
    height: Dp = 14.dp
) {
    val drawableRes = when (language) {
        Language.ENGLISH -> Res.drawable.ic_flag_gb
        Language.JAPANESE -> Res.drawable.ic_flag_jp
        Language.CHINESE -> Res.drawable.ic_flag_cn
        Language.ALL, Language.UNKNOWN -> return
    }
    Image(
        painter = painterResource(drawableRes),
        contentDescription = language.displayName,
        modifier = modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(3.dp))
    )
}

@Composable
fun FluentTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            FluentIconButton(
                iconRes = Res.drawable.ic_arrow_back,
                contentDescription = "Back",
                onClick = onBack
            )
            Spacer(Modifier.width(4.dp))
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = actions
        )
    }
}

object MetaLottieFiles {
    const val BIOMETRIC_PULSE: String = "files/lottie_biometric_pulse.json"
    const val EMPTY_STATE: String = "files/lottie_empty_state.json"
    const val ONBOARDING_DONE: String = "files/lottie_onboarding_done.json"
}

@OptIn(ExperimentalResourceApi::class)
@Composable
fun MonetLottieAnimation(
    assetPath: String,
    modifier: Modifier = Modifier,
    iterations: Int = Compottie.IterateForever,
    isPlaying: Boolean = LocalTabActive.current
) {
    val reduceMotion = LocalReduceMotion.current
    val composition by rememberLottieComposition(assetPath) {
        LottieCompositionSpec.JsonString(
            Res.readBytes(assetPath).decodeToString()
        )
    }
    Image(
        painter = rememberLottiePainter(
            composition = composition,
            iterations = iterations,
            isPlaying = isPlaying && !reduceMotion
        ),
        contentDescription = null,
        modifier = modifier
    )
}

@Composable
fun FluentEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    emptyKind: FluentEmptyKind? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    tertiaryActionLabel: String? = null,
    onTertiaryAction: (() -> Unit)? = null,
    bottomPadding: Dp = 0.dp
) {
    val fluent = LocalFluentColors.current
    val emptyBody: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 32.dp,
                    top = 40.dp,
                    end = 32.dp,
                    bottom = 40.dp + bottomPadding
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (emptyKind != null) {
                BespokeEmptyEmblem(kind = emptyKind)
            } else {
                MonetLottieAnimation(
                    assetPath = MetaLottieFiles.EMPTY_STATE,
                    modifier = Modifier.size(132.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textSecondary,
                textAlign = TextAlign.Center
            )
            val hasPrimary = !actionLabel.isNullOrBlank() && onAction != null
            val hasSecondary = !secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null
            val hasTertiary = !tertiaryActionLabel.isNullOrBlank() && onTertiaryAction != null
            if (hasPrimary || hasSecondary || hasTertiary) {
                Spacer(Modifier.height(16.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (hasPrimary) {
                        Button(
                            onClick = onAction!!,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            )
                        ) {
                            Text(
                                text = actionLabel!!,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (hasSecondary) {
                        OutlinedButton(
                            onClick = onSecondaryAction!!,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, fluent.accent)
                        ) {
                            Text(
                                text = secondaryActionLabel!!,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (hasTertiary) {
                        OutlinedButton(
                            onClick = onTertiaryAction!!,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, fluent.borderStrong)
                        ) {
                            Text(
                                text = tertiaryActionLabel!!,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
    BoxWithConstraints(modifier = modifier) {
        if (constraints.hasBoundedHeight) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center
            ) {
                emptyBody()
            }
        } else {
            emptyBody()
        }
    }
}

@Composable
fun FluentInlineSearchBar(
    visible: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequestNonce: Int = 0
) {
    val fluent = LocalFluentColors.current
    val isTabActive = LocalTabActive.current
    val reduceMotion = LocalReduceMotion.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = query, selection = TextRange(query.length)))
    }

    LaunchedEffect(query) {
        if (query != textFieldValue.text) {
            textFieldValue = TextFieldValue(text = query, selection = TextRange(query.length))
        }
    }

    LaunchedEffect(visible, isTabActive) {
        if (!visible || !isTabActive) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            PlatformIme.dismissKeyboard()
        }
    }

    LaunchedEffect(focusRequestNonce) {
        if (focusRequestNonce > 0 && visible && isTabActive) {
            textFieldValue = TextFieldValue(text = query, selection = TextRange(query.length))
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    val openSizeSpec = remember(reduceMotion) {
        if (reduceMotion) {
            snap<IntSize>()
        } else {
            DesignBookmarkMotionTokens.springFromKc(
                stiffness = DesignBookmarkMotionTokens.CommandButton.OPEN_K,
                damping = DesignBookmarkMotionTokens.CommandButton.openDamping(),
                visibilityThreshold = IntSize.VisibilityThreshold
            )
        }
    }
    val outerFadeInSpec = remember(reduceMotion) {
        if (reduceMotion) {
            tween<Float>(durationMillis = 80)
        } else {
            tween<Float>(
                durationMillis = 120,
                easing = DesignBookmarkMotionTokens.CommandButton.SwapEasing
            )
        }
    }
    val outerFadeOutSpec = remember(reduceMotion) {
        if (reduceMotion) {
            tween<Float>(durationMillis = 60)
        } else {
            tween<Float>(
                durationMillis = DesignBookmarkMotionTokens.CommandButton.SWAP_DURATION_MS,
                easing = DesignBookmarkMotionTokens.CommandButton.SwapEasing
            )
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(outerFadeInSpec) + expandVertically(animationSpec = openSizeSpec),
        exit = fadeOut(outerFadeOutSpec) + shrinkVertically(animationSpec = openSizeSpec),
        modifier = modifier
    ) {
        var isFocused by remember { mutableStateOf(false) }
        val borderColorState = animateColorAsState(
            targetValue = if (isFocused) fluent.accent else fluent.borderStrong,
            animationSpec = if (reduceMotion) snap() else tween(durationMillis = 150),
            label = "inlineSearchBorder"
        )
        val pillMorph = transition.animateFloat(
            transitionSpec = {
                if (reduceMotion) {
                    snap()
                } else {
                    DesignBookmarkMotionTokens.CommandButton.openSpring(
                        reduceMotion = false
                    )
                }
            },
            label = "inlineSearchPillMorph"
        ) { state ->
            if (state == EnterExitState.Visible) 1f else 0f
        }
        val contentAlpha = transition.animateFloat(
            transitionSpec = {
                if (reduceMotion) {
                    snap()
                } else if (targetState == EnterExitState.Visible) {
                    tween(
                        durationMillis = DesignBookmarkMotionTokens.CommandButton.SWAP_DURATION_MS,
                        delayMillis = DesignBookmarkMotionTokens.CommandButton.SWAP_DELAY_MS,
                        easing = DesignBookmarkMotionTokens.CommandButton.SwapEasing
                    )
                } else {
                    snap()
                }
            },
            label = "inlineSearchContentSwap"
        ) { state ->
            if (state == EnterExitState.PreEnter) 0f else 1f
        }
        val closeInteractionSource = remember { MutableInteractionSource() }
        val closePressed by closeInteractionSource.collectIsPressedAsState()
        val closeScaleState = animateFloatAsState(
            targetValue = if (closePressed && !reduceMotion) {
                DesignBookmarkMotionTokens.CommandButton.PRESSED_SCALE
            } else {
                1f
            },
            animationSpec = DesignBookmarkMotionTokens.CommandButton.pressSpring(
                reduceMotion = reduceMotion
            ),
            label = "inlineSearchClosePressScale"
        )
        val inputTextStyle = MaterialTheme.typography.bodyMedium.copy(color = fluent.textPrimary)

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .graphicsLayer {
                    if (!reduceMotion) {
                        val progress = pillMorph.value.coerceAtLeast(0f)
                        scaleX = 0.42f + 0.58f * progress
                        scaleY = 0.90f + 0.10f * progress
                        transformOrigin = TransformOrigin(0.92f, 0.5f)
                    }
                }
                .drawWithCache {
                    val strokeWidthPx = 1.dp.toPx()
                    val halfStrokePx = strokeWidthPx * 0.5f
                    val stroke = Stroke(width = strokeWidthPx)
                    val cr = 20.dp.toPx()
                    val insetTopLeft = Offset(halfStrokePx, halfStrokePx)
                    val insetSize = Size(
                        (size.width - strokeWidthPx).coerceAtLeast(0f),
                        (size.height - strokeWidthPx).coerceAtLeast(0f)
                    )
                    val insetCr = CornerRadius(
                        (cr - halfStrokePx).coerceAtLeast(0f),
                        (cr - halfStrokePx).coerceAtLeast(0f)
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRoundRect(
                            color = borderColorState.value,
                            topLeft = insetTopLeft,
                            size = insetSize,
                            cornerRadius = insetCr,
                            style = stroke
                        )
                    }
                },
            shape = RoundedCornerShape(20.dp),
            color = fluent.surfaceElevated
        ) {
            BasicTextField(
                value = textFieldValue,
                onValueChange = { next ->
                    textFieldValue = next
                    if (next.text != query) {
                        onQueryChange(next.text)
                    }
                },
                singleLine = true,
                textStyle = inputTextStyle,
                cursorBrush = SolidColor(fluent.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        PlatformIme.dismissKeyboard()
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { isFocused = it.isFocused }
                    .registerFocusedTextFieldBounds(),
                decorationBox = { innerTextField ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .graphicsLayer {
                                alpha = contentAlpha.value.coerceIn(0f, 1f)
                            }
                            .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_search),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                            propagateMinConstraints = true
                        ) {
                            if (textFieldValue.text.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = fluent.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                        val hasQuery = query.isNotEmpty() || textFieldValue.text.isNotEmpty()
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .graphicsLayer {
                                    val s = closeScaleState.value
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(CircleShape)
                                .background(fluent.textPrimary.copy(alpha = if (closePressed) 0.14f else 0.07f))
                                .clickable(
                                    interactionSource = closeInteractionSource,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = {
                                        if (hasQuery) {
                                            textFieldValue = TextFieldValue("", TextRange.Zero)
                                            onQueryChange("")
                                        } else {
                                            focusManager.clearFocus(force = true)
                                            keyboardController?.hide()
                                            PlatformIme.dismissKeyboard()
                                            onClose()
                                        }
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_close),
                                contentDescription = if (hasQuery) "Clear search" else "Close search",
                                tint = if (hasQuery) fluent.textPrimary else fluent.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            )
        }
    }
}

@Composable
fun DirectGalleryCodeBanner(
    galleryId: Int?,
    onOpenGalleryById: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var lastValidId by remember { mutableIntStateOf(0) }
    if (galleryId != null && galleryId > 0) {
        lastValidId = galleryId
    }
    AnimatedVisibility(
        visible = galleryId != null && galleryId > 0,
        enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn(tween(140)) + expandVertically(tween(170)),
        exit = if (reduceMotion) fadeOut(tween(100)) else fadeOut(tween(110)) + shrinkVertically(tween(140)),
        modifier = modifier
    ) {
        val targetId = if (galleryId != null && galleryId > 0) galleryId else lastValidId
        if (targetId <= 0) return@AnimatedVisibility
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    PlatformIme.dismissKeyboard()
                    onOpenGalleryById(targetId)
                },
            shape = RoundedCornerShape(12.dp),
            color = fluent.accentContainer,
            border = BorderStroke(1.dp, fluent.accent)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_hashtag),
                    contentDescription = null,
                    tint = fluent.accent,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Open #$targetId directly",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    painter = painterResource(Res.drawable.ic_arrow_forward),
                    contentDescription = null,
                    tint = fluent.accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

fun Modifier.inlineSearchContentDismiss(
    searchOpen: Boolean,
    queryIsBlank: Boolean,
    onCollapseBlankSearch: () -> Unit
): Modifier = composed {
    if (!searchOpen) return@composed this
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val currentQueryIsBlank by rememberUpdatedState(queryIsBlank)
    val currentCollapse by rememberUpdatedState(onCollapseBlankSearch)
    this.pointerInput(searchOpen) {
        val touchSlop = viewConfiguration.touchSlop
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                val down = downEvent.changes.firstOrNull { it.pressed } ?: continue
                val startPos = down.position
                var movedPastSlop = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!movedPastSlop && (change.position - startPos).getDistance() > touchSlop) {
                        movedPastSlop = true
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        PlatformIme.dismissKeyboard()
                    }
                    if (!change.pressed) {
                        if (!movedPastSlop) {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            PlatformIme.dismissKeyboard()
                            if (currentQueryIsBlank) {
                                change.consume()
                                currentCollapse()
                            }
                        }
                        break
                    }
                }
            }
        }
    }
}

fun Modifier.dismissKeyboardOnInteraction(): Modifier = composed {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    this.pointerInput(Unit) {
        val touchSlop = viewConfiguration.touchSlop
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                val down = downEvent.changes.firstOrNull { it.pressed } ?: continue
                val startPos = down.position
                var dismissed = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!dismissed && (change.position - startPos).getDistance() > touchSlop) {
                        dismissed = true
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        PlatformIme.dismissKeyboard()
                    }
                    if (!change.pressed) {
                        break
                    }
                }
            }
        }
    }
}

@Composable
fun ThemeCycleIconButton(
    themeMode: ThemeMode,
    onCycle: () -> Unit,
    modifier: Modifier = Modifier,
    onCycleWithOrigin: ((Offset) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val themeRevealController = LocalThemeRevealController.current
    val interactionSource = remember { MutableInteractionSource() }
    var buttonCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val initialMode = remember { themeMode }
    val hasCycled = remember { booleanArrayOf(false) }
    if (themeMode != initialMode) {
        hasCycled[0] = true
    }
    val desc = when (themeMode) {
        ThemeMode.LIGHT -> "Theme: Light"
        ThemeMode.DARK -> "Theme: Dark"
        ThemeMode.AMOLED -> "Theme: AMOLED"
    }
    Box(
        modifier = modifier
            .size(42.dp)
            .onGloballyPositioned { coords ->
                buttonCoords = if (coords.isAttached) coords else null
            }
            .tactilePressScale(interactionSource, 0.90f)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    val clickCenter = buttonCoords
                        ?.takeIf { it.isAttached }
                        ?.boundsInRoot()
                        ?.center
                        ?: Offset.Unspecified
                    when {
                        onCycleWithOrigin != null -> onCycleWithOrigin(clickCenter)
                        themeRevealController != null -> {
                            themeRevealController.requestThemeChange(
                                nextMode = ThemePolicy.resolveCycleNextMode(themeMode),
                                originInRoot = clickCenter
                            )
                        }
                        else -> onCycle()
                    }
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = themeMode,
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(tween(100)) togetherWith fadeOut(tween(80))
                } else {
                    (fadeIn(tween(170, easing = FastOutSlowInEasing)) +
                        scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.70f)) togetherWith
                        (fadeOut(tween(120, easing = FastOutSlowInEasing)) +
                            scaleOut(tween(130, easing = FastOutSlowInEasing), targetScale = 0.70f))
                }
            },
            label = "themeCycleIcon"
        ) { mode ->
            val iconRotation = remember(mode) {
                Animatable(if (hasCycled[0] && !reduceMotion) 90f else 0f)
            }
            LaunchedEffect(mode, reduceMotion) {
                if (reduceMotion) {
                    iconRotation.snapTo(0f)
                } else if (iconRotation.value != 0f) {
                    iconRotation.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 600,
                            easing = LucianMotionTokens.IconSpinEase
                        )
                    )
                }
            }
            val icon = when (mode) {
                ThemeMode.LIGHT -> MetaIcons.LightMode
                ThemeMode.DARK -> MetaIcons.DarkMode
                ThemeMode.AMOLED -> MetaIcons.Contrast
            }
            val tint = when (mode) {
                ThemeMode.LIGHT -> fluent.warning
                ThemeMode.DARK -> fluent.accent
                ThemeMode.AMOLED -> fluent.textPrimary
            }
            Icon(
                imageVector = icon,
                contentDescription = desc,
                tint = tint,
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer {
                        rotationZ = iconRotation.value
                    }
            )
        }
    }
}

@Composable
fun InlineThemeModeBadge(
    visible: Boolean,
    themeMode: ThemeMode,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val label = when (themeMode) {
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
        ThemeMode.AMOLED -> "AMOLED"
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduceMotion) {
            fadeIn(tween(120))
        } else {
            fadeIn(tween(220, easing = SmoothOutEasing)) +
                expandHorizontally(tween(220, easing = SmoothOutEasing), expandFrom = Alignment.Start)
        },
        exit = if (reduceMotion) {
            fadeOut(tween(100))
        } else {
            fadeOut(tween(180, easing = SmoothOutEasing)) +
                shrinkHorizontally(tween(200, easing = SmoothOutEasing), shrinkTowards = Alignment.Start)
        }
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, fluent.borderStrong),
            modifier = Modifier.heightIn(min = 26.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(fluent.accent)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
fun SpinningRefreshIconButton(
    refreshing: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    iconSize: Dp = 22.dp
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val active = LocalTabActive.current
    val reduceMotion = LocalReduceMotion.current
    val rotationDeg: Float = if (refreshing && active && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "refreshSpin")
        val deg by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 720, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "refreshDeg"
        )
        deg
    } else {
        0f
    }

    Box(
        modifier = modifier
            .size(size)
            .tactilePressScale(interactionSource, 0.90f)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_refresh),
            contentDescription = contentDescription,
            tint = if (refreshing) fluent.accent else fluent.textPrimary,
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer { rotationZ = rotationDeg }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentInlineNetworkBanner(
    visible: Boolean,
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String = "Retry",
    rescueLabel: String? = null,
    onRescue: (() -> Unit)? = null,
    offlineLabel: String? = null,
    onOpenOffline: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    AnimatedVisibility(
        visible = visible && message.isNotBlank(),
        enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn(tween(160)) + expandVertically(tween(190)),
        exit = if (reduceMotion) fadeOut(tween(100)) else fadeOut(tween(130)) + shrinkVertically(tween(150)),
        modifier = modifier
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            shape = RoundedCornerShape(12.dp),
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, fluent.warning)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = fluent.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (onDismiss != null) {
                        Box(
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_close),
                                contentDescription = "Dismiss error",
                                tint = fluent.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(onClick = onRetry),
                        shape = RoundedCornerShape(9.dp),
                        color = fluent.accent,
                        border = BorderStroke(1.dp, fluent.accent)
                    ) {
                        Text(
                            text = retryLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.onAccent,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                        )
                    }
                    if (!rescueLabel.isNullOrBlank() && onRescue != null) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable(onClick = onRescue),
                            shape = RoundedCornerShape(9.dp),
                            color = fluent.accentContainer,
                            border = BorderStroke(1.dp, fluent.accent)
                        ) {
                            Text(
                                text = rescueLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (!offlineLabel.isNullOrBlank() && onOpenOffline != null) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable(onClick = onOpenOffline),
                            shape = RoundedCornerShape(9.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.borderStrong)
                        ) {
                            Text(
                                text = offlineLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FluentInfiniteScrollFooter(
    loading: Boolean,
    nextPage: Int,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    totalPages: Int = 0,
    errorMessage: String? = null
) {
    if (!loading && errorMessage.isNullOrBlank()) return
    val fluent = LocalFluentColors.current
    if (loading) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.CircularProgressIndicator(
                color = fluent.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (totalPages > 1) {
                    "Loading Page $nextPage of $totalPages..."
                } else {
                    "Loading Page $nextPage..."
                },
                style = MaterialTheme.typography.labelMedium,
                color = fluent.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    } else if (!errorMessage.isNullOrBlank()) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onRetry),
            shape = RoundedCornerShape(12.dp),
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, fluent.warning)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Could not load Page $nextPage · Tap to Retry",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    painter = painterResource(Res.drawable.ic_refresh),
                    contentDescription = "Retry",
                    tint = fluent.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
