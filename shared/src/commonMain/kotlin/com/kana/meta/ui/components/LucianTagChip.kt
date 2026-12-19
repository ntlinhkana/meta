/* Lucian UX/UI Prompt #019 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#019 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens

enum class LucianTagChipState {
    NEUTRAL,
    INCLUDED,
    EXCLUDED
}

private const val ICON_EXPAND_DURATION_MS = 450
private const val ICON_ALPHA_DURATION_MS = 250
private const val ICON_DRAW_DURATION_MS = 300
private const val COLOR_TRANSITION_DURATION_MS = 220
private const val SHAKE_DURATION_MS = 360

private val PillChipShape = RoundedCornerShape(20.dp)
private val StackedChipShape = RoundedCornerShape(14.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LucianTagChip(
    label: String,
    state: LucianTagChipState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shakeTrigger: Int = 0,
    stateDescriptionText: String? = null,
    strikeThroughExcluded: Boolean = true,
    subtitleBelow: Boolean = false,
    shape: Shape = if (subtitleBelow) StackedChipShape else PillChipShape
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val isSelected = state != LucianTagChipState.NEUTRAL

    val colorSpec = LucianMotionTokens.tweenOrInstant<Color>(
        durationMillis = COLOR_TRANSITION_DURATION_MS,
        easing = LucianMotionTokens.Ease,
        reduceMotion = reduceMotion
    )

    val excludedBg = lerp(
        fluent.surface,
        fluent.danger,
        if (fluent.isDark) 0.14f else 0.11f
    )
    val excludedContent = lerp(
        fluent.danger,
        fluent.textPrimary,
        if (fluent.isDark) 0.18f else 0.24f
    )

    val targetBackground = when (state) {
        LucianTagChipState.NEUTRAL -> fluent.surface
        LucianTagChipState.INCLUDED -> fluent.accent
        LucianTagChipState.EXCLUDED -> excludedBg
    }
    val targetBorder = when (state) {
        LucianTagChipState.NEUTRAL -> fluent.borderStrong
        LucianTagChipState.INCLUDED -> fluent.accent
        LucianTagChipState.EXCLUDED -> fluent.danger
    }
    val targetContent = when (state) {
        LucianTagChipState.NEUTRAL -> fluent.textPrimary
        LucianTagChipState.INCLUDED -> fluent.onAccent
        LucianTagChipState.EXCLUDED -> excludedContent
    }
    val targetSubtitle = when (state) {
        LucianTagChipState.NEUTRAL -> fluent.textSecondary
        LucianTagChipState.INCLUDED -> fluent.onAccent.copy(alpha = 0.88f)
        LucianTagChipState.EXCLUDED -> excludedContent.copy(alpha = 0.85f)
    }

    val backgroundColor by animateColorAsState(targetBackground, colorSpec, label = "lucianTagChipBg")
    val borderColor by animateColorAsState(targetBorder, colorSpec, label = "lucianTagChipBorder")
    val contentColor by animateColorAsState(targetContent, colorSpec, label = "lucianTagChipContent")
    val subtitleColor by animateColorAsState(targetSubtitle, colorSpec, label = "lucianTagChipSubtitle")

    val iconExpandRaw by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = ICON_EXPAND_DURATION_MS,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianTagChipIconExpand"
    )
    val iconAlphaRaw by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = ICON_ALPHA_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianTagChipIconAlpha"
    )
    val checkDrawRaw by animateFloatAsState(
        targetValue = if (state == LucianTagChipState.INCLUDED) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = ICON_DRAW_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianTagChipCheckDraw"
    )
    val crossDrawRaw by animateFloatAsState(
        targetValue = if (state == LucianTagChipState.EXCLUDED) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = ICON_DRAW_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianTagChipCrossDraw"
    )

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScaleState = animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.94f else 1f,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.60f, stiffness = 500f),
        label = "lucianTagChipPressScale"
    )

    var lastHandledShake by remember { mutableIntStateOf(shakeTrigger) }
    val shakeOffsetDp = remember { Animatable(0f) }
    LaunchedEffect(shakeTrigger, reduceMotion) {
        if (shakeTrigger == lastHandledShake) return@LaunchedEffect
        lastHandledShake = shakeTrigger
        if (shakeTrigger <= 0 || reduceMotion) {
            shakeOffsetDp.snapTo(0f)
            return@LaunchedEffect
        }
        shakeOffsetDp.snapTo(0f)
        shakeOffsetDp.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = SHAKE_DURATION_MS
                0f at 0 using LucianMotionTokens.ShakeEase
                (-6f) at 72 using LucianMotionTokens.ShakeEase
                5f at 162 using LucianMotionTokens.ShakeEase
                (-3f) at 252 using LucianMotionTokens.ShakeEase
                1.5f at 306 using LucianMotionTokens.ShakeEase
                0f at SHAKE_DURATION_MS
            }
        )
    }

    val resolvedStateDescription = stateDescriptionText ?: when (state) {
        LucianTagChipState.NEUTRAL -> "Not selected"
        LucianTagChipState.INCLUDED -> "Included"
        LucianTagChipState.EXCLUDED -> "Excluded"
    }

    val clampedExpand = LucianMotionTokens.clampUnit(iconExpandRaw)
    val iconSlotWidth = (18f * iconExpandRaw).coerceAtLeast(0f).dp
    val iconEndGap = (6f * iconExpandRaw).coerceAtLeast(0f).dp
    val iconScale = (0.4f + 0.6f * iconExpandRaw).coerceAtLeast(0f)
    val iconAlpha = LucianMotionTokens.clampUnit(iconAlphaRaw)
    val checkFraction = LucianMotionTokens.clampUnit(checkDrawRaw)
    val crossFraction = LucianMotionTokens.clampUnit(crossDrawRaw)

    val startPadding = if (subtitleBelow) lerp(12.dp, 10.dp, clampedExpand) else lerp(14.dp, 10.dp, clampedExpand)
    val endPadding = if (subtitleBelow) 12.dp else 14.dp
    val verticalPadding = if (subtitleBelow) 10.dp else 7.dp
    val labelDecoration = if (state == LucianTagChipState.EXCLUDED && strikeThroughExcluded) {
        TextDecoration.LineThrough
    } else {
        TextDecoration.None
    }

    Surface(
        modifier = modifier
            .heightIn(min = 36.dp)
            .graphicsLayer {
                val scale = pressScaleState.value
                scaleX = scale
                scaleY = scale
                translationX = if (reduceMotion) 0f else shakeOffsetDp.value.dp.toPx()
                alpha = if (enabled) 1f else 0.45f
            }
            .clip(shape)
            .semantics(mergeDescendants = true) {
                role = Role.Checkbox
                stateDescription = resolvedStateDescription
            }
            .combinedClickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Checkbox,
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = shape,
        color = backgroundColor,
        border = BorderStroke(
            width = if (state == LucianTagChipState.EXCLUDED) 1.25.dp else 1.dp,
            color = borderColor
        )
    ) {
        Row(
            modifier = Modifier.padding(
                start = startPadding,
                end = endPadding,
                top = verticalPadding,
                bottom = verticalPadding
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (iconSlotWidth > 0.25.dp || isSelected) {
                Box(
                    modifier = Modifier
                        .width(iconSlotWidth)
                        .height(18.dp)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    LucianTagChipGlyph(
                        color = contentColor,
                        checkFraction = checkFraction,
                        crossFraction = crossFraction,
                        modifier = Modifier
                            .requiredSize(16.dp)
                            .graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                                alpha = iconAlpha
                            }
                    )
                }
                if (iconEndGap > 0.25.dp) {
                    Spacer(Modifier.width(iconEndGap))
                }
            }
            if (subtitleBelow) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleSmall.copy(textDecoration = labelDecoration),
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(textDecoration = labelDecoration),
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = subtitleColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun LucianTagChipGlyph(
    color: Color,
    checkFraction: Float,
    crossFraction: Float,
    modifier: Modifier = Modifier
) {
    val checkPath = remember { Path() }
    val segmentPath = remember { Path() }
    val measure = remember { PathMeasure() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (checkFraction > 0.01f) {
            checkPath.reset()
            checkPath.moveTo(w * 0.18f, h * 0.52f)
            checkPath.lineTo(w * 0.42f, h * 0.76f)
            checkPath.lineTo(w * 0.84f, h * 0.28f)
            measure.setPath(checkPath, false)
            segmentPath.reset()
            measure.getSegment(0f, measure.length * checkFraction, segmentPath, true)
            drawPath(path = segmentPath, color = color, style = stroke)
        }
        if (crossFraction > 0.01f) {
            val f1 = (crossFraction * 2f).coerceIn(0f, 1f)
            val f2 = ((crossFraction - 0.5f) * 2f).coerceIn(0f, 1f)
            val pad = w * 0.22f
            val far = w - pad
            if (f1 > 0.01f) {
                drawLine(
                    color = color,
                    start = Offset(pad, pad),
                    end = Offset(pad + (far - pad) * f1, pad + (far - pad) * f1),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round
                )
            }
            if (f2 > 0.01f) {
                drawLine(
                    color = color,
                    start = Offset(far, pad),
                    end = Offset(far - (far - pad) * f2, pad + (far - pad) * f2),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
fun LucianTagSelectionDots(
    count: Int,
    maxDots: Int = 8,
    dotColor: Color = LocalFluentColors.current.accent,
    modifier: Modifier = Modifier
) {
    val shown = count.coerceIn(0, maxDots)
    if (shown == 0) return
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(shown) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}
