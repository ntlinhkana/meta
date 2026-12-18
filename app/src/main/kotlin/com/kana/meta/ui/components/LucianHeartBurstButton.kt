/* Lucian UX/UI Prompt #022 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#022 */
package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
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
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val HEART_VIEWBOX_SIZE = 52f
private const val HEART_BEAT_DURATION_MS = 700
private const val HEART_RING_DELAY_MS = 100L
private const val HEART_RING_DURATION_MS = 600
private const val HEART_DOTS_DELAY_MS = 180L
private const val HEART_DOTS_DURATION_MS = 700
private const val HEART_UNLIKE_DURATION_MS = 200
private const val HEART_PRESS_DOWN_MS = 120
private const val HEART_PRESS_RELEASE_MS = 450
private const val HEART_COLOR_TRANSITION_MS = 300
private const val HEART_COUNT_ROLL_MS = 500
private const val HEART_COUNT_FADE_MS = 300

private val HeartFillTopColor = Color(0xFFFF7A93)
private val HeartFillBottomColor = Color(0xFFF0264D)
private val HeartAccentRoseColor = Color(0xFFFF4D6D)
private val HeartRingColor = Color(0xFFFF7A93)
private val HeartActiveTextDark = Color(0xFFFF8AA0)
private val HeartActiveTextLight = Color(0xFFD91F45)

@Immutable
private data class HeartBurstDotPair(
    val angleDeg: Float,
    val primary: Color,
    val secondary: Color
)

private val HeartDotPairs: List<HeartBurstDotPair> = listOf(
    HeartBurstDotPair(0f, Color(0xFFFF4D6D), Color(0xFFFFB26B)),
    HeartBurstDotPair(51f, Color(0xFF8B6CFF), Color(0xFFFF7A93)),
    HeartBurstDotPair(103f, Color(0xFFFFB547), Color(0xFF22C3A6)),
    HeartBurstDotPair(154f, Color(0xFFFF4D6D), Color(0xFF8B6CFF)),
    HeartBurstDotPair(206f, Color(0xFF22C3A6), Color(0xFFFFB547)),
    HeartBurstDotPair(257f, Color(0xFFFF7A93), Color(0xFF3D8BFF)),
    HeartBurstDotPair(309f, Color(0xFF3D8BFF), Color(0xFFFF4D6D))
)

private fun buildLucianHeartPath(
    scale: Float,
    offsetX: Float,
    offsetY: Float
): Path {
    fun x(v: Float): Float = offsetX + v * scale
    fun y(v: Float): Float = offsetY + v * scale
    return Path().apply {
        moveTo(x(26f), y(45f))
        cubicTo(x(26f), y(45f), x(5f), y(33f), x(5f), y(18.5f))
        cubicTo(x(5f), y(11.6f), x(10.4f), y(7f), x(16.4f), y(7f))
        cubicTo(x(20.7f), y(7f), x(24.0f), y(9.3f), x(26.0f), y(12.6f))
        cubicTo(x(28.0f), y(9.3f), x(31.3f), y(7f), x(35.6f), y(7f))
        cubicTo(x(41.6f), y(7f), x(47f), y(11.6f), x(47f), y(18.5f))
        cubicTo(x(47f), y(33f), x(26f), y(45f), x(26f), y(45f))
        close()
    }
}

@Composable
fun LucianHeartBurstIcon(
    isFavorited: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    inactiveTint: Color = LocalFluentColors.current.textSecondary
) {
    val reduceMotion = LocalReduceMotion.current

    var previousFavorited by remember { mutableStateOf(isFavorited) }
    val fillScale = remember { Animatable(if (isFavorited) 1f else 0f) }
    val outlineAlpha = remember { Animatable(if (isFavorited) 0f else 1f) }
    val heartBeatScale = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }
    var ringActive by remember { mutableStateOf(false) }
    val dotsProgress = remember { Animatable(0f) }
    var dotsActive by remember { mutableStateOf(false) }

    LaunchedEffect(isFavorited, reduceMotion) {
        val transitioned = previousFavorited != isFavorited
        previousFavorited = isFavorited

        if (!transitioned) {
            if (reduceMotion) {
                ringActive = false
                dotsActive = false
                ringProgress.snapTo(0f)
                dotsProgress.snapTo(0f)
                heartBeatScale.snapTo(1f)
                fillScale.snapTo(if (isFavorited) 1f else 0f)
                outlineAlpha.snapTo(if (isFavorited) 0f else 1f)
            }
            return@LaunchedEffect
        }

        if (reduceMotion) {
            ringActive = false
            dotsActive = false
            ringProgress.snapTo(0f)
            dotsProgress.snapTo(0f)
            heartBeatScale.snapTo(1f)
            fillScale.snapTo(if (isFavorited) 1f else 0f)
            outlineAlpha.snapTo(if (isFavorited) 0f else 1f)
            return@LaunchedEffect
        }

        if (isFavorited) {
            launch {
                heartBeatScale.snapTo(1f)
                heartBeatScale.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = HEART_BEAT_DURATION_MS
                        1.00f at 0 using LucianMotionTokens.Ease
                        0.72f at 126 using LucianMotionTokens.Ease
                        1.24f at 336 using LucianMotionTokens.Ease
                        0.94f at 490 using LucianMotionTokens.Ease
                        1.00f at HEART_BEAT_DURATION_MS
                    }
                )
            }
            launch {
                fillScale.snapTo(0f)
                fillScale.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = HEART_BEAT_DURATION_MS
                        0.0f at 0 using LucianMotionTokens.Ease
                        0.0f at 126 using LucianMotionTokens.Ease
                        1.0f at 336 using LucianMotionTokens.Ease
                        1.0f at HEART_BEAT_DURATION_MS
                    }
                )
            }
            launch {
                outlineAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = 160,
                        delayMillis = 126,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            launch {
                ringActive = false
                ringProgress.snapTo(0f)
                delay(HEART_RING_DELAY_MS)
                ringActive = true
                try {
                    ringProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = HEART_RING_DURATION_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                } finally {
                    ringActive = false
                }
            }
            launch {
                dotsActive = false
                dotsProgress.snapTo(0f)
                delay(HEART_DOTS_DELAY_MS)
                dotsActive = true
                try {
                    dotsProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = HEART_DOTS_DURATION_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                } finally {
                    dotsActive = false
                }
            }
        } else {
            ringActive = false
            dotsActive = false
            ringProgress.snapTo(0f)
            dotsProgress.snapTo(0f)
            launch {
                heartBeatScale.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 160,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            launch {
                fillScale.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = HEART_UNLIKE_DURATION_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            launch {
                outlineAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = HEART_UNLIKE_DURATION_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val dim = minOf(this.size.width, this.size.height)
                val s = dim / HEART_VIEWBOX_SIZE
                val ox = (this.size.width - dim) * 0.5f
                val oy = (this.size.height - dim) * 0.5f
                val heartPath = buildLucianHeartPath(scale = s, offsetX = ox, offsetY = oy)
                val fillBrush = Brush.verticalGradient(
                    colors = listOf(HeartFillTopColor, HeartFillBottomColor),
                    startY = oy + 7f * s,
                    endY = oy + 45f * s
                )
                val outlineStroke = Stroke(
                    width = (2.6f * s).coerceAtLeast(1f),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                val fillPivot = Offset(
                    x = ox + dim * 0.50f,
                    y = oy + dim * 0.55f
                )
                val centerPivot = Offset(
                    x = this.size.width * 0.5f,
                    y = this.size.height * 0.5f
                )
                val ringMaxRadius = (dim * 2.7f) * 0.5f

                onDrawBehind {
                    if (ringActive) {
                        val p = LucianMotionTokens.clampUnit(ringProgress.value)
                        val rAlpha = LucianMotionTokens.clampUnit(1f - p)
                        if (rAlpha > 0.001f) {
                            val rScale = 0.3f + 0.7f * p
                            val outerRadius = ringMaxRadius * rScale
                            val strokeW = (ringMaxRadius * 0.22f * (1f - p)).coerceAtLeast(0f)
                            if (strokeW > 0.1f) {
                                val drawRadius = (outerRadius - strokeW * 0.5f).coerceAtLeast(0.5f)
                                drawCircle(
                                    color = HeartRingColor.copy(alpha = rAlpha),
                                    radius = drawRadius,
                                    center = centerPivot,
                                    style = Stroke(width = strokeW)
                                )
                            }
                        }
                    }

                    if (dotsActive) {
                        val p = LucianMotionTokens.clampUnit(dotsProgress.value)
                        val dAlpha = LucianMotionTokens.clampUnit(1f - p)
                        if (dAlpha > 0.001f) {
                            val dotScale = (1.0f - 0.8f * p).coerceIn(0.2f, 1.0f)
                            val primaryRadius = 4.5f * s * dotScale
                            val secondaryRadius = 3.0f * s * dotScale
                            val primaryY = -(46f + 38f * p) * s
                            val secondaryX = (9f + 7f * p) * s
                            val secondaryY = -(40f + 34f * p) * s
                            for (i in HeartDotPairs.indices) {
                                val pair = HeartDotPairs[i]
                                rotate(degrees = pair.angleDeg, pivot = centerPivot) {
                                    drawCircle(
                                        color = pair.primary.copy(alpha = dAlpha),
                                        radius = primaryRadius,
                                        center = Offset(
                                            x = centerPivot.x,
                                            y = centerPivot.y + primaryY
                                        )
                                    )
                                    drawCircle(
                                        color = pair.secondary.copy(alpha = dAlpha),
                                        radius = secondaryRadius,
                                        center = Offset(
                                            x = centerPivot.x + secondaryX,
                                            y = centerPivot.y + secondaryY
                                        )
                                    )
                                }
                            }
                        }
                    }

                    val beat = heartBeatScale.value.coerceIn(0.60f, 1.35f)
                    val fScale = fillScale.value.coerceIn(0f, 1.20f)
                    val oAlpha = LucianMotionTokens.clampUnit(outlineAlpha.value)

                    scale(scaleX = beat, scaleY = beat, pivot = centerPivot) {
                        if (fScale > 0.001f) {
                            scale(scaleX = fScale, scaleY = fScale, pivot = fillPivot) {
                                drawPath(path = heartPath, brush = fillBrush)
                            }
                        }
                        if (oAlpha > 0.001f) {
                            val strokeAlpha = LucianMotionTokens.clampUnit(inactiveTint.alpha * oAlpha)
                            drawPath(
                                path = heartPath,
                                color = inactiveTint.copy(alpha = strokeAlpha),
                                style = outlineStroke
                            )
                        }
                    }
                }
            }
    )
}

@Composable
fun LucianHeartBurstButton(
    isFavorited: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    favoriteCount: Int? = null,
    label: String? = null,
    compactIconOnly: Boolean = false,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    contentDescription: String = if (isFavorited) "Remove from favorites" else "Add to favorites"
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
            activeHovered -> 1.05f
            else -> 1f
        },
        animationSpec = when {
            reduceMotion -> LucianMotionTokens.tweenOrInstant(
                durationMillis = 1,
                reduceMotion = true
            )
            activePressed -> tween(
                durationMillis = HEART_PRESS_DOWN_MS,
                easing = LucianMotionTokens.Ease
            )
            else -> tween(
                durationMillis = HEART_PRESS_RELEASE_MS,
                easing = LucianMotionTokens.Spring
            )
        },
        label = "lucianHeartBurstPressScale"
    )

    val colorSpec = LucianMotionTokens.tweenOrInstant<Color>(
        durationMillis = HEART_COLOR_TRANSITION_MS,
        easing = LucianMotionTokens.Ease,
        reduceMotion = reduceMotion
    )

    val activeContainerColor = lerp(
        fluent.surface,
        HeartAccentRoseColor,
        if (fluent.isDark) 0.16f else 0.10f
    )
    val activeBorderColor = HeartAccentRoseColor.copy(
        alpha = if (fluent.isDark) 0.56f else 0.42f
    )
    val activeLabelColor = if (fluent.isDark) HeartActiveTextDark else HeartActiveTextLight

    val containerColorState = animateColorAsState(
        targetValue = if (isFavorited) activeContainerColor else fluent.surface,
        animationSpec = colorSpec,
        label = "lucianHeartBurstBg"
    )
    val borderColorState = animateColorAsState(
        targetValue = if (isFavorited) activeBorderColor else fluent.border,
        animationSpec = colorSpec,
        label = "lucianHeartBurstBorder"
    )
    val labelColor by animateColorAsState(
        targetValue = if (isFavorited) activeLabelColor else fluent.textPrimary,
        animationSpec = colorSpec,
        label = "lucianHeartBurstLabelColor"
    )
    val countColor by animateColorAsState(
        targetValue = if (isFavorited) activeLabelColor else fluent.textSecondary,
        animationSpec = colorSpec,
        label = "lucianHeartBurstCountColor"
    )

    val inactiveIconTint = if (enabled) fluent.textPrimary else fluent.textTertiary
    val showLabel = !compactIconOnly && !label.isNullOrBlank()
    val showCount = !compactIconOnly && favoriteCount != null

    val sizeModifier = if (compactIconOnly) {
        Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)
    } else {
        Modifier.heightIn(min = 44.dp)
    }

    Box(
        modifier = modifier
            .then(sizeModifier)
            .graphicsLayer {
                val sc = pressScaleState.value.coerceIn(0.80f, 1.15f)
                scaleX = sc
                scaleY = sc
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
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.contentDescription = contentDescription
                stateDescription = if (isFavorited) "Favorited" else "Not favorited"
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onToggle
            ),
        contentAlignment = Alignment.Center
    ) {
        if (compactIconOnly) {
            LucianHeartBurstIcon(
                isFavorited = isFavorited,
                size = iconSize,
                inactiveTint = inactiveIconTint
            )
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                LucianHeartBurstIcon(
                    isFavorited = isFavorited,
                    size = iconSize,
                    inactiveTint = inactiveIconTint
                )
                if (showLabel) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = label.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = labelColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (showCount) Modifier.weight(1f, fill = false) else Modifier
                    )
                }
                if (showCount) {
                    Spacer(modifier = Modifier.width(6.dp))
                    LucianRollingHeartCount(
                        count = favoriteCount ?: 0,
                        isFavorited = isFavorited,
                        textColor = countColor,
                        reduceMotion = reduceMotion
                    )
                }
            }
        }
    }
}

@Composable
private fun LucianRollingHeartCount(
    count: Int,
    isFavorited: Boolean,
    textColor: Color,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            if (reduceMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val rollUp = targetState > initialState || (targetState == initialState && isFavorited)
                val enter = slideInVertically(
                    animationSpec = tween(
                        durationMillis = HEART_COUNT_ROLL_MS,
                        easing = LucianMotionTokens.Spring
                    )
                ) { fullHeight -> if (rollUp) fullHeight else -fullHeight } + fadeIn(
                    animationSpec = tween(
                        durationMillis = HEART_COUNT_FADE_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
                val exit = slideOutVertically(
                    animationSpec = tween(
                        durationMillis = HEART_COUNT_ROLL_MS,
                        easing = LucianMotionTokens.Spring
                    )
                ) { fullHeight -> if (rollUp) -fullHeight else fullHeight } + fadeOut(
                    animationSpec = tween(
                        durationMillis = HEART_COUNT_FADE_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
                (enter togetherWith exit).using(SizeTransform(clip = true))
            }
        },
        modifier = modifier,
        label = "lucianHeartRollingCount"
    ) { displayedCount ->
        Text(
            text = displayedCount.toString(),
            style = MaterialTheme.typography.labelLarge.copy(
                fontFeatureSettings = "tnum"
            ),
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}
