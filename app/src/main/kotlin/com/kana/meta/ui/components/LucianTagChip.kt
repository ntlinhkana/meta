/* Lucian UX/UI Prompt #019 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#019 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
private const val WARN_FLASH_DURATION_MS = 500
private const val WARN_HOLD_DURATION_MS = 1600L
private const val MAX_COUNTER_DOTS = 8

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

    val includedAnim = remember { Animatable(if (state == LucianTagChipState.INCLUDED) 1f else 0f) }
    val excludedAnim = remember { Animatable(if (state == LucianTagChipState.EXCLUDED) 1f else 0f) }
    val iconExpandAnim = remember { Animatable(if (isSelected) 1f else 0f) }
    var lastAnimatedState by remember { mutableStateOf(state) }

    LaunchedEffect(state, reduceMotion) {
        val targetInc = if (state == LucianTagChipState.INCLUDED) 1f else 0f
        val targetExc = if (state == LucianTagChipState.EXCLUDED) 1f else 0f
        val targetExp = if (state != LucianTagChipState.NEUTRAL) 1f else 0f
        if (state == lastAnimatedState &&
            includedAnim.value == targetInc &&
            excludedAnim.value == targetExc &&
            iconExpandAnim.value == targetExp
        ) {
            return@LaunchedEffect
        }
        lastAnimatedState = state
        if (reduceMotion) {
            includedAnim.snapTo(targetInc)
            excludedAnim.snapTo(targetExc)
            iconExpandAnim.snapTo(targetExp)
        } else {
            coroutineScope {
                launch {
                    includedAnim.animateTo(
                        targetValue = targetInc,
                        animationSpec = tween(
                            durationMillis = ICON_DRAW_DURATION_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    excludedAnim.animateTo(
                        targetValue = targetExc,
                        animationSpec = tween(
                            durationMillis = ICON_DRAW_DURATION_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                }
                launch {
                    iconExpandAnim.animateTo(
                        targetValue = targetExp,
                        animationSpec = tween(
                            durationMillis = ICON_EXPAND_DURATION_MS,
                            easing = LucianMotionTokens.Spring
                        )
                    )
                }
            }
        }
    }

    val incT = LucianMotionTokens.clampUnit(includedAnim.value)
    val excT = LucianMotionTokens.clampUnit(excludedAnim.value)
    val backgroundColor = lerp(
        lerp(fluent.surface, fluent.accent, incT),
        excludedBg,
        excT
    )
    val borderColor = lerp(
        lerp(fluent.borderStrong, fluent.accent, incT),
        fluent.danger,
        excT
    )
    val contentColor = lerp(
        lerp(fluent.textPrimary, fluent.onAccent, incT),
        excludedContent,
        excT
    )
    val subtitleColor = lerp(
        lerp(fluent.textSecondary, fluent.onAccent.copy(alpha = 0.88f), incT),
        excludedContent.copy(alpha = 0.85f),
        excT
    )

    val iconExpandRaw = iconExpandAnim.value
    val iconAlphaRaw = maxOf(incT, excT)
    val checkDrawRaw = incT
    val crossDrawRaw = excT

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScaleState = animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.94f else 1f,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            spring(
                dampingRatio = 0.60f,
                stiffness = 500f
            )
        },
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
    val iconSlotWidth = (18f * clampedExpand).dp
    val iconEndGap = (6f * clampedExpand).dp
    val iconScale = (0.4f + 0.6f * iconExpandRaw).coerceIn(0f, 1.15f)
    val iconAlpha = LucianMotionTokens.clampUnit(iconAlphaRaw)
    val checkFraction = LucianMotionTokens.clampUnit(checkDrawRaw)
    val crossFraction = LucianMotionTokens.clampUnit(crossDrawRaw)

    val startPadding = if (subtitleBelow) {
        lerp(12.dp, 10.dp, clampedExpand)
    } else {
        lerp(14.dp, 10.dp, clampedExpand)
    }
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
                        scale = iconScale,
                        alpha = iconAlpha
                    )
                }
                if (iconEndGap > 0.25.dp) {
                    Spacer(modifier = Modifier.width(iconEndGap))
                }
            }

            if (subtitleBelow) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                        textDecoration = labelDecoration,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum"
                            ),
                            color = subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor,
                    textDecoration = labelDecoration,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        color = subtitleColor,
                        maxLines = 1,
                        softWrap = false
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
    scale: Float,
    alpha: Float
) {
    Spacer(
        modifier = Modifier
            .requiredSize(16.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = LucianMotionTokens.clampUnit(alpha)
            }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val unit = size.minDimension / 16f
                val fullCheckPath = Path().apply {
                    moveTo(w * (3.5f / 16f), h * (8.4f / 16f))
                    lineTo(w * (6.5f / 16f), h * (11.4f / 16f))
                    lineTo(w * (12.5f / 16f), h * (5.0f / 16f))
                }
                val checkMeasure = PathMeasure().apply { setPath(fullCheckPath, false) }
                val checkTotalLen = checkMeasure.length
                val segmentCheckPath = Path()
                val checkStroke = Stroke(
                    width = (2.5f * unit).coerceAtLeast(1.5f),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                val crossStrokeWidth = (2.4f * unit).coerceAtLeast(1.5f)
                val x0 = w * (4.2f / 16f)
                val y0 = h * (4.2f / 16f)
                val x1 = w * (11.8f / 16f)
                val y1 = h * (11.8f / 16f)

                onDrawBehind {
                    val clampedCheck = LucianMotionTokens.clampUnit(checkFraction)
                    if (clampedCheck > 0.01f && checkTotalLen > 0f) {
                        segmentCheckPath.reset()
                        checkMeasure.getSegment(
                            startDistance = 0f,
                            stopDistance = checkTotalLen * clampedCheck,
                            destination = segmentCheckPath,
                            startWithMoveTo = true
                        )
                        drawPath(
                            path = segmentCheckPath,
                            color = color,
                            style = checkStroke
                        )
                    }

                    val clampedCross = LucianMotionTokens.clampUnit(crossFraction)
                    if (clampedCross > 0.01f) {
                        val firstLeg = LucianMotionTokens.clampUnit(clampedCross / 0.55f)
                        val secondLeg = LucianMotionTokens.clampUnit((clampedCross - 0.45f) / 0.55f)
                        if (firstLeg > 0.01f) {
                            drawLine(
                                color = color,
                                start = Offset(x0, y0),
                                end = Offset(
                                    x = x0 + (x1 - x0) * firstLeg,
                                    y = y0 + (y1 - y0) * firstLeg
                                ),
                                strokeWidth = crossStrokeWidth,
                                cap = StrokeCap.Round
                            )
                        }
                        if (secondLeg > 0.01f) {
                            drawLine(
                                color = color,
                                start = Offset(x1, y0),
                                end = Offset(
                                    x = x1 + (x0 - x1) * secondLeg,
                                    y = y0 + (y1 - y0) * secondLeg
                                ),
                                strokeWidth = crossStrokeWidth,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
            }
    )
}

@Composable
fun LucianTagSelectionCounter(
    count: Int,
    modifier: Modifier = Modifier,
    maxSelection: Int? = null,
    warnTrigger: Int = 0
) {
    if (maxSelection == null || maxSelection <= 0) return

    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val safeCount = count.coerceAtLeast(0)

    var lastHandledWarn by remember { mutableIntStateOf(warnTrigger) }
    var isWarning by remember { mutableStateOf(false) }
    val flashScale = remember { Animatable(1f) }

    LaunchedEffect(warnTrigger, reduceMotion) {
        if (warnTrigger == lastHandledWarn) return@LaunchedEffect
        lastHandledWarn = warnTrigger
        if (warnTrigger <= 0) return@LaunchedEffect
        isWarning = true
        if (reduceMotion) {
            flashScale.snapTo(1f)
        } else {
            flashScale.snapTo(1f)
            flashScale.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = WARN_FLASH_DURATION_MS
                    1f at 0 using LucianMotionTokens.Ease
                    1.08f at 150 using LucianMotionTokens.Ease
                    1f at WARN_FLASH_DURATION_MS
                }
            )
        }
        delay(WARN_HOLD_DURATION_MS)
        isWarning = false
    }

    val counterColor by animateColorAsState(
        targetValue = if (isWarning) fluent.danger else fluent.textSecondary,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 300,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianTagCounterColor"
    )

    Row(
        modifier = modifier
            .graphicsLayer {
                val scale = if (reduceMotion) 1f else flashScale.value
                scaleX = scale
                scaleY = scale
            }
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (maxSelection <= MAX_COUNTER_DOTS) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (index in 0 until maxSelection) {
                    val filled = index < safeCount
                    val dotColor by animateColorAsState(
                        targetValue = when {
                            isWarning -> fluent.danger
                            filled -> fluent.accent
                            else -> fluent.borderStrong
                        },
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = 300,
                            easing = LucianMotionTokens.Ease,
                            reduceMotion = reduceMotion
                        ),
                        label = "lucianTagCounterDotColor"
                    )
                    val dotScale by animateFloatAsState(
                        targetValue = if (filled && !reduceMotion) 1.15f else 1f,
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = 400,
                            easing = LucianMotionTokens.Spring,
                            reduceMotion = reduceMotion
                        ),
                        label = "lucianTagCounterDotScale"
                    )
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .graphicsLayer {
                                val s = dotScale.coerceAtLeast(0f)
                                scaleX = s
                                scaleY = s
                            }
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
        }
        Text(
            text = "$safeCount / $maxSelection",
            style = MaterialTheme.typography.labelMedium.copy(
                fontFeatureSettings = "tnum"
            ),
            fontWeight = FontWeight.Bold,
            color = counterColor,
            maxLines = 1,
            softWrap = false
        )
    }
}
