/* Lucian UX/UI Prompt #012 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#012 */
package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val RibbonPourEasing = CubicBezierEasing(0.60f, 0.00f, 0.30f, 1.00f)
private val RibbonFillTop = Color(0xFFFFC14D)
private val RibbonFillBottom = Color(0xFFFF6B6B)
private val RibbonRingColor = Color(0xFFFF9F5A)

@Immutable
private data class RibbonConfettiSpec(val angleDeg: Float, val color: Color)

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

private fun buildLucianRibbonPath(scale: Float, offsetX: Float, offsetY: Float): Path {
    fun x(v: Float): Float = offsetX + v * scale
    fun y(v: Float): Float = offsetY + v * scale
    return Path().apply {
        moveTo(x(10f), y(6f))
        lineTo(x(34f), y(6f))
        quadraticTo(x(38f), y(6f), x(38f), y(10f))
        lineTo(x(38f), y(48f))
        lineTo(x(22f), y(36f))
        lineTo(x(6f), y(48f))
        lineTo(x(6f), y(10f))
        quadraticTo(x(6f), y(6f), x(10f), y(6f))
        close()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LucianBookmarkRibbonButton(
    isSaved: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    bookmarkCount: Int? = null,
    compactIconOnly: Boolean = false,
    idleLabel: String = "Bookmark",
    savedLabel: String = "Saved",
    onLongClick: (() -> Unit)? = null,
    accentColor: Color? = null,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    contentDescriptionText: String? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val pourFraction = remember { Animatable(if (isSaved) 1f else 0f) }
    val dropBounce = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }
    val confettiProgress = remember { Animatable(0f) }
    var lastSaved by remember { mutableStateOf(isSaved) }

    LaunchedEffect(isSaved, reduceMotion) {
        val becameSaved = isSaved && !lastSaved
        lastSaved = isSaved
        if (reduceMotion) {
            pourFraction.snapTo(if (isSaved) 1f else 0f)
            dropBounce.snapTo(1f)
            ringProgress.snapTo(0f)
            confettiProgress.snapTo(0f)
            return@LaunchedEffect
        }
        if (becameSaved) {
            launch {
                pourFraction.snapTo(0f)
                pourFraction.animateTo(1f, tween(520, easing = RibbonPourEasing))
            }
            launch {
                dropBounce.snapTo(0.84f)
                dropBounce.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 620
                        1.18f at 180 using LucianMotionTokens.Spring
                        0.95f at 360 using LucianMotionTokens.Ease
                        1f at 620
                    }
                )
            }
            launch {
                ringProgress.snapTo(0f)
                ringProgress.animateTo(1f, tween(560, easing = LucianMotionTokens.Ease))
            }
            launch {
                confettiProgress.snapTo(0f)
                confettiProgress.animateTo(1f, tween(700, easing = LucianMotionTokens.Ease))
            }
        } else {
            pourFraction.animateTo(if (isSaved) 1f else 0f, tween(220))
            ringProgress.snapTo(0f)
            confettiProgress.snapTo(0f)
        }
    }

    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.88f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(if (pressed) 110 else 360, easing = LucianMotionTokens.Spring, reduceMotion = reduceMotion),
        label = "ribbonPressScale"
    )
    val baseFill = accentColor ?: RibbonFillBottom
    val topHighlight = accentColor?.copy(alpha = 0.72f) ?: RibbonFillTop
    val textColor by animateColorAsState(
        targetValue = if (isSaved) baseFill else fluent.textSecondary,
        animationSpec = LucianMotionTokens.tweenOrInstant(220, reduceMotion = reduceMotion),
        label = "ribbonTextColor"
    )
    val effectiveLabel = if (compactIconOnly) null else (label ?: if (isSaved) savedLabel else idleLabel)
    val resolvedDesc = contentDescriptionText ?: effectiveLabel ?: if (isSaved) savedLabel else idleLabel

    val innerContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .padding(
                    horizontal = if (compactIconOnly) 4.dp else 12.dp,
                    vertical = if (compactIconOnly) 4.dp else 8.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactIconOnly) 0.dp else 6.dp, Alignment.CenterHorizontally)
        ) {
            Box(
                modifier = Modifier
                    .size(iconSize)
                    .graphicsLayer {
                        val s = dropBounce.value * pressScale
                        scaleX = s
                        scaleY = s
                    }
                    .drawWithCache {
                        val scale = minOf(size.width / 44f, size.height / 56f)
                        val ox = (size.width - 44f * scale) * 0.5f
                        val oy = (size.height - 56f * scale) * 0.5f
                        val path = buildLucianRibbonPath(scale, ox, oy)
                        val center = Offset(size.width * 0.5f, size.height * 0.5f)
                        val outline = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val ringStroke = Stroke(width = 2.dp.toPx())
                        val outlineColor = fluent.textPrimary

                        onDrawBehind {
                            val rp = ringProgress.value
                            if (rp in 0.01f..0.99f) {
                                drawCircle(
                                    color = (accentColor ?: RibbonRingColor).copy(alpha = (1f - rp) * 0.7f),
                                    radius = size.minDimension * (0.28f + 0.54f * rp),
                                    center = center,
                                    style = ringStroke
                                )
                            }
                            val cp = confettiProgress.value
                            if (cp in 0.01f..0.99f) {
                                val fade = (1f - cp).coerceIn(0f, 1f)
                                val dist = size.minDimension * (0.36f + 0.44f * cp)
                                for (p in RibbonConfettiParticles) {
                                    val rad = p.angleDeg.toDouble() * (PI / 180.0)
                                    drawCircle(
                                        color = p.color.copy(alpha = fade),
                                        radius = 1.8.dp.toPx() * (0.45f + 0.55f * fade),
                                        center = Offset(center.x + (cos(rad) * dist).toFloat(), center.y + (sin(rad) * dist).toFloat())
                                    )
                                }
                            }

                            val pour = pourFraction.value.coerceIn(0f, 1f)
                            if (pour > 0.01f) {
                                clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height * pour) {
                                    drawPath(path = path, color = baseFill)
                                }
                                clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height * minOf(pour, 0.44f)) {
                                    drawPath(path = path, color = topHighlight.copy(alpha = 0.55f))
                                }
                            }
                            if (pour < 0.99f) {
                                drawPath(path = path, color = outlineColor.copy(alpha = 1f - pour * 0.6f), style = outline)
                            }
                        }
                    }
            )
            if (!effectiveLabel.isNullOrBlank()) {
                Text(
                    text = effectiveLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSaved) FontWeight.SemiBold else FontWeight.Medium,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!compactIconOnly && bookmarkCount != null && bookmarkCount > 0) {
                AnimatedContent(
                    targetState = bookmarkCount,
                    label = "ribbonCountRoll",
                    transitionSpec = {
                        if (reduceMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            val dir = if (targetState >= initialState) 1 else -1
                            (slideInVertically(tween(240, easing = LucianMotionTokens.Ease)) { dir * it / 2 } + fadeIn(tween(160)) togetherWith
                                slideOutVertically(tween(180)) { -dir * it / 2 } + fadeOut(tween(120)))
                                .using(SizeTransform(clip = false))
                        }
                    }
                ) { c ->
                    Text(
                        text = c.toString(),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        maxLines = 1
                    )
                }
            }
        }
    }

    val clickMod = Modifier
        .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
        .clip(RoundedCornerShape(12.dp))
        .semantics {
            role = Role.Button
            contentDescription = resolvedDesc
            stateDescription = if (isSaved) "Saved" else "Not saved"
        }
        .combinedClickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
            onLongClick = onLongClick
        )

    if (compactIconOnly) {
        Box(
            modifier = modifier.then(clickMod),
            contentAlignment = Alignment.Center
        ) {
            innerContent()
        }
    } else {
        Surface(
            modifier = modifier.then(clickMod),
            shape = RoundedCornerShape(12.dp),
            color = if (isSaved) baseFill.copy(alpha = 0.14f) else fluent.surface,
            border = BorderStroke(1.dp, if (isSaved) baseFill else fluent.border)
        ) {
            innerContent()
        }
    }
}
