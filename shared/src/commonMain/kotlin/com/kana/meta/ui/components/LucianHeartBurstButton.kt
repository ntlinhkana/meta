/* Lucian UX/UI Prompt #022 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#022 */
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val HEART_VIEWBOX = 52f
private val HeartFillBase = Color(0xFFF0264D)
private val HeartFillHighlight = Color(0xFFFF7A93)
private val HeartActiveTextDark = Color(0xFFFF8AA0)
private val HeartActiveTextLight = Color(0xFFD91F45)

@Immutable
private data class HeartBurstDotPair(val angleDeg: Float, val primary: Color, val secondary: Color)

private val HeartDotPairs: List<HeartBurstDotPair> = listOf(
    HeartBurstDotPair(0f, Color(0xFFFF4D6D), Color(0xFFFFB26B)),
    HeartBurstDotPair(51f, Color(0xFF8B6CFF), Color(0xFFFF7A93)),
    HeartBurstDotPair(103f, Color(0xFFFFB547), Color(0xFF22C3A6)),
    HeartBurstDotPair(154f, Color(0xFFFF4D6D), Color(0xFF8B6CFF)),
    HeartBurstDotPair(206f, Color(0xFF22C3A6), Color(0xFFFFB547)),
    HeartBurstDotPair(257f, Color(0xFFFF7A93), Color(0xFF3D8BFF)),
    HeartBurstDotPair(309f, Color(0xFF3D8BFF), Color(0xFFFF4D6D))
)

private fun buildLucianHeartPath(scale: Float, offsetX: Float, offsetY: Float): Path {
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
    size: Dp = 24.dp,
    inactiveTint: Color = LocalFluentColors.current.textPrimary,
    pressScale: Float = 1f,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalReduceMotion.current
    val beatScale = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }
    val dotsProgress = remember { Animatable(0f) }
    var lastFav by remember { mutableStateOf(isFavorited) }

    LaunchedEffect(isFavorited, reduceMotion) {
        val becameFav = isFavorited && !lastFav
        lastFav = isFavorited
        if (reduceMotion) {
            beatScale.snapTo(1f)
            ringProgress.snapTo(0f)
            dotsProgress.snapTo(0f)
            return@LaunchedEffect
        }
        if (becameFav) {
            launch {
                beatScale.snapTo(0.76f)
                beatScale.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 650
                        1.26f at 160 using LucianMotionTokens.Spring
                        0.92f at 320 using LucianMotionTokens.Ease
                        1.08f at 460 using LucianMotionTokens.Ease
                        1f at 650
                    }
                )
            }
            launch {
                delay(80L)
                ringProgress.snapTo(0f)
                ringProgress.animateTo(1f, tween(560, easing = LucianMotionTokens.Ease))
            }
            launch {
                delay(120L)
                dotsProgress.snapTo(0f)
                dotsProgress.animateTo(1f, tween(640, easing = LucianMotionTokens.Ease))
            }
        } else {
            beatScale.animateTo(1f, tween(180))
            ringProgress.snapTo(0f)
            dotsProgress.snapTo(0f)
        }
    }

    val fillAlpha by animateFloatAsState(
        targetValue = if (isFavorited) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(260, easing = LucianMotionTokens.Ease, reduceMotion = reduceMotion),
        label = "heartFillAlpha"
    )

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = beatScale.value * pressScale
                scaleX = s
                scaleY = s
            }
            .drawWithCache {
                val scale = this.size.minDimension / HEART_VIEWBOX
                val ox = (this.size.width - HEART_VIEWBOX * scale) * 0.5f
                val oy = (this.size.height - HEART_VIEWBOX * scale) * 0.5f
                val heartPath = buildLucianHeartPath(scale, ox, oy)
                val center = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
                val outlineStroke = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val ringStroke = Stroke(width = 2.2.dp.toPx())

                onDrawBehind {
                    val rp = ringProgress.value
                    if (rp in 0.01f..0.99f) {
                        drawCircle(
                            color = HeartFillHighlight.copy(alpha = (1f - rp) * 0.75f),
                            radius = this.size.minDimension * (0.28f + 0.52f * rp),
                            center = center,
                            style = ringStroke
                        )
                    }
                    val dp = dotsProgress.value
                    if (dp in 0.01f..0.99f) {
                        val fade = (1f - dp).coerceIn(0f, 1f)
                        val radiusA = this.size.minDimension * (0.38f + 0.48f * dp)
                        val radiusB = this.size.minDimension * (0.32f + 0.38f * dp)
                        for (pair in HeartDotPairs) {
                            val rad = pair.angleDeg.toDouble() * (PI / 180.0)
                            val rad2 = (pair.angleDeg + 12f).toDouble() * (PI / 180.0)
                            drawCircle(
                                color = pair.primary.copy(alpha = fade),
                                radius = 2.0.dp.toPx() * (0.5f + 0.5f * fade),
                                center = Offset(center.x + (cos(rad) * radiusA).toFloat(), center.y + (sin(rad) * radiusA).toFloat())
                            )
                            drawCircle(
                                color = pair.secondary.copy(alpha = fade * 0.85f),
                                radius = 1.4.dp.toPx() * (0.5f + 0.5f * fade),
                                center = Offset(center.x + (cos(rad2) * radiusB).toFloat(), center.y + (sin(rad2) * radiusB).toFloat())
                            )
                        }
                    }

                    if (fillAlpha > 0.01f) {
                        drawPath(path = heartPath, color = HeartFillBase.copy(alpha = fillAlpha))
                        clipRect(left = 0f, top = 0f, right = this.size.width, bottom = this.size.height * 0.48f) {
                            drawPath(path = heartPath, color = HeartFillHighlight.copy(alpha = 0.52f * fillAlpha))
                        }
                    }
                    if (fillAlpha < 0.99f) {
                        drawPath(path = heartPath, color = inactiveTint.copy(alpha = 1f - fillAlpha), style = outlineStroke)
                    }
                }
            }
    )
}

@Composable
fun LucianHeartBurstButton(
    isFavorite: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    label: String? = null,
    compactIconOnly: Boolean = false,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    contentDescriptionText: String? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.88f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(if (pressed) 110 else 360, easing = LucianMotionTokens.Spring, reduceMotion = reduceMotion),
        label = "heartPressScale"
    )
    val textColor by animateColorAsState(
        targetValue = if (isFavorite) {
            if (fluent.isDark) HeartActiveTextDark else HeartActiveTextLight
        } else {
            fluent.textSecondary
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(240, reduceMotion = reduceMotion),
        label = "heartTextColor"
    )
    val resolvedDesc = contentDescriptionText ?: if (isFavorite) "Remove from favorites" else "Add to favorites"
    val clickMod = Modifier
        .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
        .clip(RoundedCornerShape(12.dp))
        .semantics {
            role = Role.Button
            contentDescription = resolvedDesc
            stateDescription = if (isFavorite) "Favorited" else "Not favorited"
        }
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
        )

    val rowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compactIconOnly) 4.dp else 12.dp,
                vertical = if (compactIconOnly) 4.dp else 8.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactIconOnly) 0.dp else 6.dp, Alignment.CenterHorizontally)
        ) {
            LucianHeartBurstIcon(
                isFavorited = isFavorite,
                size = iconSize,
                inactiveTint = fluent.textPrimary,
                pressScale = pressScale
            )
            if (!compactIconOnly && !label.isNullOrBlank()) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isFavorite) FontWeight.SemiBold else FontWeight.Medium,
                    color = textColor,
                    maxLines = 1
                )
            }
            if (!compactIconOnly && count != null) {
                AnimatedContent(
                    targetState = count,
                    label = "heartCountRoll",
                    transitionSpec = {
                        if (reduceMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            val dir = if (targetState >= initialState) 1 else -1
                            (slideInVertically(tween(260, easing = LucianMotionTokens.Ease)) { dir * it / 2 } + fadeIn(tween(180)) togetherWith
                                slideOutVertically(tween(200)) { -dir * it / 2 } + fadeOut(tween(140)))
                                .using(SizeTransform(clip = false))
                        }
                    }
                ) { c ->
                    Text(
                        text = c.toString(),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = if (isFavorite) FontWeight.Bold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1
                    )
                }
            }
        }
    }

    if (compactIconOnly) {
        Box(modifier = modifier.then(clickMod), contentAlignment = Alignment.Center) {
            rowContent()
        }
    } else {
        Surface(
            modifier = modifier.then(clickMod),
            shape = RoundedCornerShape(12.dp),
            color = if (isFavorite) HeartFillBase.copy(alpha = 0.14f) else fluent.surface,
            border = BorderStroke(1.dp, if (isFavorite) HeartFillBase.copy(alpha = 0.65f) else fluent.border)
        ) {
            rowContent()
        }
    }
}
