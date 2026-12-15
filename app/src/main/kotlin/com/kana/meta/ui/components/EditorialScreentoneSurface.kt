package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import kotlin.math.hypot

private val InkSettleEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EditorialScreentoneSurface(
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    elevation: Dp = 8.dp,
    pressedScale: Float = 0.94f,
    containerColor: Color = LocalFluentColors.current.accent,
    inkColor: Color = LocalFluentColors.current.onAccent,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    var tapNonce by remember { mutableIntStateOf(0) }
    val tapProgress = remember { Animatable(0f) }

    LaunchedEffect(tapNonce) {
        if (tapNonce > 0) {
            tapProgress.snapTo(0.01f)
            tapProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 180, easing = InkSettleEasing)
            )
            tapProgress.snapTo(0f)
        }
    }

    val dotBaseAlpha = if (fluent.isDark) 0.06f else 0.07f
    val rimColor = inkColor.copy(alpha = 0.16f)
    val specularColor = inkColor.copy(alpha = 0.14f)

    Box(
        modifier = modifier
            .tactilePressScale(interactionSource, pressedScale)
            .shadow(elevation = elevation, shape = shape, clip = false)
            .clip(shape)
            .background(containerColor)
            .drawWithCache {
                val stepPx = 5.4.dp.toPx()
                val minRadiusPx = 0.6.dp.toPx()
                val maxRadiusPx = 1.3.dp.toPx()
                val nudgePx = 1.4.dp.toPx()
                val specularStrokePx = 0.7.dp.toPx()
                val ringStrokePx = 1.dp.toPx()

                val cornerX = size.width
                val cornerY = size.height
                val coneRadius = (maxOf(size.width, size.height) * 0.38f).coerceAtLeast(18.dp.toPx())
                val startX = (cornerX - coneRadius).coerceAtLeast(0f)
                val startY = (cornerY - coneRadius).coerceAtLeast(0f)

                val cachedDots = ArrayList<Triple<Float, Float, Pair<Float, Float>>>(48)
                var rowIndex = 0
                var y = startY
                while (y <= cornerY + stepPx * 0.5f) {
                    val rowShift = if (rowIndex % 2 == 0) 0f else stepPx * 0.5f
                    var x = startX + rowShift
                    while (x <= cornerX + stepPx * 0.5f) {
                        val dist = hypot((cornerX - x).toDouble(), (cornerY - y).toDouble()).toFloat()
                        val rawT = (1f - dist / coneRadius).coerceIn(0f, 1f)
                        if (rawT > 0.06f) {
                            val easedT = rawT * rawT
                            val radius = minRadiusPx + (maxRadiusPx - minRadiusPx) * rawT
                            val alpha = dotBaseAlpha * easedT
                            cachedDots.add(Triple(x, y, radius to alpha))
                        }
                        x += stepPx
                    }
                    y += stepPx * 0.86f
                    rowIndex += 1
                }

                onDrawBehind {
                    val p = tapProgress.value
                    val phaseShift = if (p > 0f) nudgePx * (1f - kotlin.math.abs(2f * p - 1f)) else 0f
                    for (dot in cachedDots) {
                        val (dx, dy, meta) = dot
                        val (rad, a) = meta
                        drawCircle(
                            color = inkColor.copy(alpha = a),
                            radius = rad,
                            center = Offset(dx - phaseShift, dy - phaseShift)
                        )
                    }

                    val highlightSpanX = (size.width * 0.42f).coerceAtLeast(12.dp.toPx())
                    val inset = specularStrokePx * 1.4f
                    drawLine(
                        color = specularColor,
                        start = Offset(size.width * 0.14f, inset),
                        end = Offset((size.width * 0.14f + highlightSpanX).coerceAtMost(size.width * 0.86f), inset),
                        strokeWidth = specularStrokePx
                    )

                    if (p > 0f && p < 1f) {
                        val ringAlpha = 0.18f * (1f - p)
                        val maxR = size.minDimension * 0.52f
                        val ringR = maxR * (0.45f + 0.55f * p)
                        drawCircle(
                            color = inkColor.copy(alpha = ringAlpha),
                            radius = ringR,
                            center = Offset(size.width / 2f, size.height / 2f),
                            style = Stroke(width = ringStrokePx)
                        )
                    }
                }
            }
            .border(width = 1.dp, color = rimColor, shape = shape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    tapNonce += 1
                    onClick()
                },
                onLongClick = onLongClick?.let { cb ->
                    {
                        tapNonce += 1
                        cb()
                    }
                }
            ),
        contentAlignment = contentAlignment,
        content = content
    )
}
