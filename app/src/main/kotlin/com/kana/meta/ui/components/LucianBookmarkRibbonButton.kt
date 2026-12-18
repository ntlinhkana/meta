/* Lucian UX/UI Prompt #012 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#012 */
package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.launch

private const val RIBBON_VIEWBOX_W = 44f
private const val RIBBON_VIEWBOX_H = 56f
private const val RIBBON_POUR_DURATION_MS = 550
private const val RIBBON_OUTLINE_FADE_MS = 200
private const val RIBBON_OUTLINE_FADE_DELAY_MS = 400
private const val RIBBON_DROP_DURATION_MS = 700
private const val RIBBON_CONFETTI_DURATION_MS = 800
private const val RIBBON_RING_DURATION_MS = 600
private const val RIBBON_PRESS_DOWN_MS = 120
private const val RIBBON_PRESS_RELEASE_MS = 500
private const val RIBBON_COLOR_TRANSITION_MS = 300
private const val RIBBON_LABEL_ROLL_MS = 500
private const val RIBBON_LABEL_FADE_MS = 300
private const val RIBBON_LABEL_WIDTH_MS = 450

private val RibbonPourEasing = CubicBezierEasing(0.60f, 0.00f, 0.30f, 1.00f)
private val RibbonFillTopColor = Color(0xFFFFC14D)
private val RibbonFillBottomColor = Color(0xFFFF6B6B)
private val RibbonRingColor = Color(0xFFFF9F5A)

@Immutable
private data class RibbonConfettiSpec(
    val angleDeg: Float,
    val color: Color
)

private val RibbonConfettiParticles: List<RibbonConfettiSpec> = listOf(
    RibbonConfettiSpec(0f, Color(0xFFFFC14D)),
    RibbonConfettiSpec(45f, Color(0xFFFF6B6B)),
    RibbonConfettiSpec(90f, Color(0xFF8B6CFF)),
    RibbonConfettiSpec(135f, Color(0xFF22C3A6)),
    RibbonConfettiSpec(180f, Color(0xFFFFC14D)),
    RibbonConfettiSpec(225f, Color(0xFFFF6B6B)),
    RibbonConfettiSpec(270f, Color(0xFF3D8BFF)),
    RibbonConfettiSpec(315f, Color(0xFFFF9F5A))
)

private fun buildLucianRibbonPath(
    scale: Float,
    offsetX: Float,
    offsetY: Float
): Path {
    fun x(v: Float): Float = offsetX + v * scale
    fun y(v: Float): Float = offsetY + v * scale
    return Path().apply {
        moveTo(x(6f), y(4f))
        lineTo(x(38f), y(4f))
        arcTo(
            rect = Rect(x(36f), y(4f), x(40f), y(8f)),
            startAngleDegrees = -90f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false
        )
        lineTo(x(40f), y(52f))
        lineTo(x(22f), y(40f))
        lineTo(x(4f), y(52f))
        lineTo(x(4f), y(6f))
        arcTo(
            rect = Rect(x(4f), y(4f), x(8f), y(8f)),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false
        )
        close()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LucianBookmarkRibbonButton(
    isBookmarked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    bookmarkCount: Int? = null,
    compactIconOnly: Boolean = false,
    iconSize: Dp = 22.dp,
    idleLabel: String = "Bookmark",
    savedLabel: String = "Saved",
    enabled: Boolean = true,
    contentDescription: String = if (isBookmarked) "Remove bookmark" else "Bookmark page",
    onLongClick: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val activePressed = isPressed && enabled
    val activeHovered = isHovered && enabled && !activePressed

    val pressScaleState = animateFloatAsState(
        targetValue = when {
            reduceMotion -> 1f
            activePressed -> 0.90f
            else -> 1f
        },
        animationSpec = when {
            reduceMotion -> LucianMotionTokens.tweenOrInstant(
                durationMillis = 1,
                reduceMotion = true
            )
            activePressed -> tween(
                durationMillis = RIBBON_PRESS_DOWN_MS,
                easing = LucianMotionTokens.Ease
            )
            else -> tween(
                durationMillis = RIBBON_PRESS_RELEASE_MS,
                easing = LucianMotionTokens.Spring
            )
        },
        label = "lucianBookmarkPressScale"
    )

    val hoverLiftDpState = animateFloatAsState(
        targetValue = if (!reduceMotion && activeHovered) -2f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianBookmarkHoverLift"
    )

    var previousBookmarked by remember { mutableStateOf(isBookmarked) }
    val pourProgress = remember { Animatable(if (isBookmarked) 1f else 0f) }
    val outlineAlpha = remember { Animatable(if (isBookmarked) 0f else 1f) }
    val dropOffsetUnits = remember { Animatable(0f) }
    val dropScaleY = remember { Animatable(1f) }
    val confettiProgress = remember { Animatable(0f) }
    var confettiActive by remember { mutableStateOf(false) }
    val ringProgress = remember { Animatable(0f) }
    var ringActive by remember { mutableStateOf(false) }

    LaunchedEffect(isBookmarked, reduceMotion) {
        val transitioned = previousBookmarked != isBookmarked
        previousBookmarked = isBookmarked

        if (!transitioned) {
            if (reduceMotion) {
                confettiActive = false
                ringActive = false
                confettiProgress.snapTo(0f)
                ringProgress.snapTo(0f)
                dropOffsetUnits.snapTo(0f)
                dropScaleY.snapTo(1f)
                pourProgress.snapTo(if (isBookmarked) 1f else 0f)
                outlineAlpha.snapTo(if (isBookmarked) 0f else 1f)
            }
            return@LaunchedEffect
        }

        if (reduceMotion) {
            confettiActive = false
            ringActive = false
            confettiProgress.snapTo(0f)
            ringProgress.snapTo(0f)
            dropOffsetUnits.snapTo(0f)
            dropScaleY.snapTo(1f)
            pourProgress.snapTo(if (isBookmarked) 1f else 0f)
            outlineAlpha.snapTo(if (isBookmarked) 0f else 1f)
            return@LaunchedEffect
        }

        if (isBookmarked) {
            launch {
                pourProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = RIBBON_POUR_DURATION_MS,
                        easing = RibbonPourEasing
                    )
                )
            }
            launch {
                outlineAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = RIBBON_OUTLINE_FADE_MS,
                        delayMillis = RIBBON_OUTLINE_FADE_DELAY_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            launch {
                dropOffsetUnits.snapTo(0f)
                dropOffsetUnits.animateTo(
                    targetValue = 0f,
                    animationSpec = keyframes {
                        durationMillis = RIBBON_DROP_DURATION_MS
                        0f at 0 using LucianMotionTokens.Ease
                        7f at 210 using LucianMotionTokens.Ease
                        (-5f) at 420 using LucianMotionTokens.Ease
                        0f at RIBBON_DROP_DURATION_MS
                    }
                )
            }
            launch {
                dropScaleY.snapTo(1f)
                dropScaleY.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = RIBBON_DROP_DURATION_MS
                        1.00f at 0 using LucianMotionTokens.Ease
                        0.90f at 210 using LucianMotionTokens.Ease
                        1.00f at 420 using LucianMotionTokens.Ease
                        1.00f at RIBBON_DROP_DURATION_MS
                    }
                )
            }
            launch {
                confettiActive = true
                confettiProgress.snapTo(0f)
                try {
                    confettiProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = RIBBON_CONFETTI_DURATION_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                } finally {
                    confettiActive = false
                }
            }
            launch {
                ringActive = true
                ringProgress.snapTo(0f)
                try {
                    ringProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = RIBBON_RING_DURATION_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                } finally {
                    ringActive = false
                }
            }
        } else {
            confettiActive = false
            ringActive = false
            confettiProgress.snapTo(0f)
            ringProgress.snapTo(0f)
            launch {
                dropOffsetUnits.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = 160,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            launch {
                dropScaleY.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 160,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            launch {
                pourProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = RIBBON_POUR_DURATION_MS,
                        easing = RibbonPourEasing
                    )
                )
            }
            launch {
                outlineAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = RIBBON_OUTLINE_FADE_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
        }
    }

    val colorSpec = LucianMotionTokens.tweenOrInstant<Color>(
        durationMillis = RIBBON_COLOR_TRANSITION_MS,
        easing = LucianMotionTokens.Ease,
        reduceMotion = reduceMotion
    )

    val activeContainerColor = lerp(
        fluent.surface,
        RibbonRingColor,
        if (fluent.isDark) 0.16f else 0.11f
    )
    val activeBorderColor = RibbonRingColor.copy(
        alpha = if (fluent.isDark) 0.58f else 0.46f
    )

    val containerColorState = animateColorAsState(
        targetValue = if (isBookmarked) activeContainerColor else fluent.surface,
        animationSpec = colorSpec,
        label = "lucianBookmarkBg"
    )
    val borderColorState = animateColorAsState(
        targetValue = if (isBookmarked) activeBorderColor else fluent.border,
        animationSpec = colorSpec,
        label = "lucianBookmarkBorder"
    )
    val labelColor by animateColorAsState(
        targetValue = if (isBookmarked) fluent.textPrimary else fluent.textSecondary,
        animationSpec = colorSpec,
        label = "lucianBookmarkLabelColor"
    )

    val inactiveIconTint = if (enabled) fluent.textPrimary else fluent.textTertiary
    val sizeModifier = if (compactIconOnly) {
        Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)
    } else {
        Modifier.heightIn(min = 44.dp)
    }

    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick
        )
    } else {
        Modifier.clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClick = onClick
        )
    }

    Box(
        modifier = modifier
            .then(sizeModifier)
            .graphicsLayer {
                val sc = pressScaleState.value.coerceIn(0.80f, 1.15f)
                scaleX = sc
                scaleY = sc
                translationY = hoverLiftDpState.value.dp.toPx()
                alpha = if (enabled) 1f else 0.45f
            }
            .drawBehind {
                val inset = if (compactIconOnly && size.minDimension >= 43.dp.toPx()) {
                    2.dp.toPx()
                } else {
                    0f
                }
                val strokePx = 1.dp.toPx()
                val rectLeft = inset
                val rectTop = inset
                val rectW = (size.width - inset * 2f).coerceAtLeast(1f)
                val rectH = (size.height - inset * 2f).coerceAtLeast(1f)
                val cornerPx = 12.dp.toPx()

                drawRoundRect(
                    color = containerColorState.value,
                    topLeft = Offset(rectLeft, rectTop),
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                )
                drawRoundRect(
                    color = borderColorState.value,
                    topLeft = Offset(rectLeft + strokePx * 0.5f, rectTop + strokePx * 0.5f),
                    size = Size(
                        (rectW - strokePx).coerceAtLeast(1f),
                        (rectH - strokePx).coerceAtLeast(1f)
                    ),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = strokePx)
                )

                if (ringActive) {
                    val p = LucianMotionTokens.clampUnit(ringProgress.value)
                    val rAlpha = LucianMotionTokens.clampUnit(1f - p)
                    if (rAlpha > 0.001f) {
                        val rScale = 0.90f + 0.45f * p
                        val expand = 2.dp.toPx()
                        val ringStrokePx = 2.dp.toPx()
                        val ringCornerPx = cornerPx + expand
                        val pivot = Offset(
                            x = rectLeft + rectW * 0.5f,
                            y = rectTop + rectH * 0.5f
                        )
                        scale(scaleX = rScale, scaleY = rScale, pivot = pivot) {
                            drawRoundRect(
                                color = RibbonRingColor.copy(alpha = rAlpha),
                                topLeft = Offset(rectLeft - expand, rectTop - expand),
                                size = Size(rectW + expand * 2f, rectH + expand * 2f),
                                cornerRadius = CornerRadius(ringCornerPx, ringCornerPx),
                                style = Stroke(width = ringStrokePx)
                            )
                        }
                    }
                }
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.contentDescription = contentDescription
                stateDescription = if (isBookmarked) savedLabel else idleLabel
            }
            .then(clickModifier),
        contentAlignment = Alignment.Center
    ) {
        if (compactIconOnly) {
            LucianBookmarkRibbonGlyph(
                pourProgressProvider = { pourProgress.value },
                outlineAlphaProvider = { outlineAlpha.value },
                dropOffsetUnitsProvider = { dropOffsetUnits.value },
                dropScaleYProvider = { dropScaleY.value },
                confettiActiveProvider = { confettiActive },
                confettiProgressProvider = { confettiProgress.value },
                inactiveTint = inactiveIconTint,
                iconWidth = iconSize,
                iconHeight = iconSize
            )
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                LucianBookmarkRibbonGlyph(
                    pourProgressProvider = { pourProgress.value },
                    outlineAlphaProvider = { outlineAlpha.value },
                    dropOffsetUnitsProvider = { dropOffsetUnits.value },
                    dropScaleYProvider = { dropScaleY.value },
                    confettiActiveProvider = { confettiActive },
                    confettiProgressProvider = { confettiProgress.value },
                    inactiveTint = inactiveIconTint,
                    iconWidth = iconSize * (RIBBON_VIEWBOX_W / RIBBON_VIEWBOX_H),
                    iconHeight = iconSize
                )
                Spacer(modifier = Modifier.width(8.dp))
                LucianRollingBookmarkLabel(
                    isBookmarked = isBookmarked,
                    idleLabel = idleLabel,
                    savedLabel = savedLabel,
                    textColor = labelColor,
                    reduceMotion = reduceMotion
                )
                if (bookmarkCount != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "· $bookmarkCount",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textTertiary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun LucianBookmarkRibbonGlyph(
    pourProgressProvider: () -> Float,
    outlineAlphaProvider: () -> Float,
    dropOffsetUnitsProvider: () -> Float,
    dropScaleYProvider: () -> Float,
    confettiActiveProvider: () -> Boolean,
    confettiProgressProvider: () -> Float,
    inactiveTint: Color,
    iconWidth: Dp,
    iconHeight: Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(width = iconWidth, height = iconHeight)
            .drawWithCache {
                val scaleW = this.size.width / RIBBON_VIEWBOX_W
                val scaleH = this.size.height / RIBBON_VIEWBOX_H
                val s = minOf(scaleW, scaleH)
                val drawnW = RIBBON_VIEWBOX_W * s
                val drawnH = RIBBON_VIEWBOX_H * s
                val ox = (this.size.width - drawnW) * 0.5f
                val oy = (this.size.height - drawnH) * 0.5f
                val ribbonPath = buildLucianRibbonPath(scale = s, offsetX = ox, offsetY = oy)
                val fillBrush = Brush.verticalGradient(
                    colors = listOf(RibbonFillTopColor, RibbonFillBottomColor),
                    startY = oy + 4f * s,
                    endY = oy + 52f * s
                )
                val outlineStroke = Stroke(
                    width = (2.6f * s).coerceAtLeast(1f),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                val centerPivot = Offset(
                    x = this.size.width * 0.5f,
                    y = this.size.height * 0.5f
                )
                val burstBaseRadius = maxOf(drawnH * 2.0f, 40.dp.toPx())
                val confettiBaseSize = maxOf(10f * s, 3.6.dp.toPx())

                onDrawBehind {
                    if (confettiActiveProvider()) {
                        val p = LucianMotionTokens.clampUnit(confettiProgressProvider())
                        val cAlpha = LucianMotionTokens.clampUnit(1f - p)
                        if (cAlpha > 0.001f) {
                            val travelY = -(0.30f + 0.62f * p) * burstBaseRadius
                            val confettiScale = 0.60f + 0.50f * p
                            val spinDeg = 160f * p
                            val sqSize = confettiBaseSize * confettiScale
                            val half = sqSize * 0.5f
                            val cr = sqSize * 0.30f
                            for (i in RibbonConfettiParticles.indices) {
                                val particle = RibbonConfettiParticles[i]
                                rotate(degrees = particle.angleDeg, pivot = centerPivot) {
                                    val particleCenter = Offset(
                                        x = centerPivot.x,
                                        y = centerPivot.y + travelY
                                    )
                                    rotate(degrees = spinDeg, pivot = particleCenter) {
                                        drawRoundRect(
                                            color = particle.color.copy(alpha = cAlpha),
                                            topLeft = Offset(
                                                x = particleCenter.x - half,
                                                y = particleCenter.y - half
                                            ),
                                            size = Size(sqSize, sqSize),
                                            cornerRadius = CornerRadius(cr, cr)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val pour = LucianMotionTokens.clampUnit(pourProgressProvider())
                    val oAlpha = LucianMotionTokens.clampUnit(outlineAlphaProvider())
                    val dyPx = dropOffsetUnitsProvider() * s
                    val sy = dropScaleYProvider().coerceIn(0.75f, 1.15f)

                    translate(top = dyPx) {
                        scale(scaleX = 1f, scaleY = sy, pivot = centerPivot) {
                            if (pour > 0.001f) {
                                clipRect(
                                    left = ox,
                                    top = oy,
                                    right = ox + drawnW,
                                    bottom = oy + drawnH * pour
                                ) {
                                    drawPath(path = ribbonPath, brush = fillBrush)
                                }
                            }
                            if (oAlpha > 0.001f) {
                                val strokeAlpha = LucianMotionTokens.clampUnit(inactiveTint.alpha * oAlpha)
                                drawPath(
                                    path = ribbonPath,
                                    color = inactiveTint.copy(alpha = strokeAlpha),
                                    style = outlineStroke
                                )
                            }
                        }
                    }
                }
            }
    )
}

@Composable
private fun LucianRollingBookmarkLabel(
    isBookmarked: Boolean,
    idleLabel: String,
    savedLabel: String,
    textColor: Color,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val sizeSpec = remember(reduceMotion) {
        if (reduceMotion) {
            snap<IntSize>()
        } else {
            tween<IntSize>(
                durationMillis = RIBBON_LABEL_WIDTH_MS,
                easing = LucianMotionTokens.Spring
            )
        }
    }

    Box(
        modifier = modifier.animateContentSize(animationSpec = sizeSpec),
        contentAlignment = Alignment.CenterStart
    ) {
        AnimatedContent(
            targetState = isBookmarked,
            transitionSpec = {
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val rollUp = targetState
                    val enter = slideInVertically(
                        animationSpec = tween(
                            durationMillis = RIBBON_LABEL_ROLL_MS,
                            easing = LucianMotionTokens.Spring
                        )
                    ) { fullHeight -> if (rollUp) fullHeight else -fullHeight } + fadeIn(
                        animationSpec = tween(
                            durationMillis = RIBBON_LABEL_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                    val exit = slideOutVertically(
                        animationSpec = tween(
                            durationMillis = RIBBON_LABEL_ROLL_MS,
                            easing = LucianMotionTokens.Spring
                        )
                    ) { fullHeight -> if (rollUp) -fullHeight else fullHeight } + fadeOut(
                        animationSpec = tween(
                            durationMillis = RIBBON_LABEL_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                    (enter togetherWith exit).using(SizeTransform(clip = true))
                }
            },
            label = "lucianBookmarkRollingLabel"
        ) { saved ->
            Text(
                text = if (saved) savedLabel else idleLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
