package com.kana.meta.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.ui.theme.LocalFluentColors

@Composable
fun MiniMangaVisualPreviewCard(
    colorPreset: ReaderColorPreset,
    customFilterArgb: Int,
    brightnessLevel: Int,
    modifier: Modifier = Modifier,
    backgroundMode: ReaderBackgroundMode = ReaderBackgroundMode.THEME,
    isAmoledTheme: Boolean = false,
    livePageUrlOrPath: String? = null
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val activeFilter = remember(colorPreset, customFilterArgb) {
        ReaderVisualPolicy.buildPageColorFilter(colorPreset, customFilterArgb)
    }
    val subZeroDimAlpha = remember(brightnessLevel) {
        ReaderVisualPolicy.resolveSubZeroDimOverlayAlpha(brightnessLevel)
    }
    val boostGlowAlpha = remember(brightnessLevel) {
        if (brightnessLevel > 0) (brightnessLevel / 100f) * 0.16f else 0f
    }
    val canvasBg = remember(backgroundMode, isAmoledTheme, fluent.canvas) {
        ReaderVisualPolicy.resolveCanvasBackground(
            mode = backgroundMode,
            isAmoledTheme = isAmoledTheme,
            themeCanvas = fluent.sunken,
            detectedPageBgArgb = null
        )
    }
    val liveRequest = remember(context, livePageUrlOrPath) {
        livePageUrlOrPath?.takeIf { it.isNotBlank() }?.let { raw ->
            CoverImageRequestFactory.build(context, raw)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = canvasBg,
        border = BorderStroke(1.dp, fluent.borderStrong)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Live Page Preview · ${colorPreset.displayLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (backgroundMode == ReaderBackgroundMode.PURE_BLACK) Color(0xFFE6EAF2) else fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                val dimBadge = when {
                    brightnessLevel < 0 -> "OLED Dim $brightnessLevel%"
                    brightnessLevel > 0 -> "Bright +$brightnessLevel%"
                    else -> "System Brightness"
                }
                Text(
                    text = dimBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.accent
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (liveRequest != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(100f / 140f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF14171F))
                            .border(1.dp, fluent.border, RoundedCornerShape(8.dp))
                    ) {
                        AsyncImage(
                            model = liveRequest,
                            contentDescription = "Current manga page preview",
                            contentScale = ContentScale.Crop,
                            colorFilter = activeFilter,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (subZeroDimAlpha > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = subZeroDimAlpha))
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .border(1.dp, fluent.border, RoundedCornerShape(9.dp))
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                    ) {
                        val w = size.width
                        val h = size.height
                        drawIntoCanvas { rawCanvas ->
                            val layerPaint = Paint().apply {
                                colorFilter = activeFilter
                            }
                            rawCanvas.saveLayer(Rect(0f, 0f, w, h), layerPaint)

                            val paperBase = Color(0xFFF6F4EE)
                            val fadedScanPaper = Color(0xFFE7E4DC)
                            val inkDeep = Color(0xFF1F2024)
                            val inkMid = Color(0xFF3E4047)

                            drawRect(color = paperBase, size = size)

                            val pad = 8.dp.toPx()
                            val gap = 6.dp.toPx()
                            val leftW = (w - pad * 2f - gap) * 0.46f
                            val rightX = pad + leftW + gap
                            val rightW = (w - pad - rightX).coerceAtLeast(10f)
                            val panelH = (h - pad * 2f).coerceAtLeast(10f)
                            val topRightH = (panelH - gap) * 0.52f
                            val botRightY = pad + topRightH + gap
                            val botRightH = (h - pad - botRightY).coerceAtLeast(10f)
                            val strokePx = 1.6.dp.toPx()

                            drawRect(
                                color = fadedScanPaper,
                                topLeft = Offset(pad, pad),
                                size = Size(leftW, panelH)
                            )

                            val dotSpacing = 5.5.dp.toPx()
                            var dy = pad + 6.dp.toPx()
                            while (dy < pad + panelH * 0.64f) {
                                var dx = pad + 6.dp.toPx()
                                while (dx < pad + leftW - 4.dp.toPx()) {
                                    drawCircle(
                                        color = inkMid.copy(alpha = 0.42f),
                                        radius = 1.15.dp.toPx(),
                                        center = Offset(dx, dy)
                                    )
                                    dx += dotSpacing
                                }
                                dy += dotSpacing
                            }

                            for (s in 0..5) {
                                val frac = s / 5f
                                drawLine(
                                    color = inkDeep,
                                    start = Offset(pad + leftW * 0.08f + frac * leftW * 0.72f, pad + panelH * 0.94f),
                                    end = Offset(pad + leftW * 0.28f + frac * leftW * 0.64f, pad + panelH * 0.48f),
                                    strokeWidth = if (s % 2 == 0) 1.5.dp.toPx() else 0.9.dp.toPx()
                                )
                            }

                            val silhouette = Path().apply {
                                moveTo(pad + leftW * 0.16f, pad + panelH)
                                lineTo(pad + leftW * 0.30f, pad + panelH * 0.58f)
                                lineTo(pad + leftW * 0.62f, pad + panelH * 0.52f)
                                lineTo(pad + leftW * 0.80f, pad + panelH)
                                close()
                            }
                            drawPath(path = silhouette, color = inkDeep)

                            drawRect(
                                color = inkDeep,
                                topLeft = Offset(pad, pad),
                                size = Size(leftW, panelH),
                                style = Stroke(width = strokePx)
                            )

                            drawRect(
                                color = Color(0xFFD9ECFF),
                                topLeft = Offset(rightX, pad),
                                size = Size(rightW, topRightH)
                            )
                            drawCircle(
                                color = Color(0xFFFFDFC4),
                                radius = (minOf(rightW, topRightH) * 0.28f),
                                center = Offset(rightX + rightW * 0.36f, pad + topRightH * 0.54f)
                            )
                            drawRoundRect(
                                color = Color(0xFFE05368),
                                topLeft = Offset(rightX + rightW * 0.60f, pad + topRightH * 0.26f),
                                size = Size(rightW * 0.26f, topRightH * 0.48f),
                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                            )
                            drawRect(
                                color = inkDeep,
                                topLeft = Offset(rightX, pad),
                                size = Size(rightW, topRightH),
                                style = Stroke(width = strokePx)
                            )

                            drawRect(
                                color = Color(0xFFFEFEFC),
                                topLeft = Offset(rightX, botRightY),
                                size = Size(rightW, botRightH)
                            )
                            val bubbleMarginX = 8.dp.toPx()
                            val bubbleMarginY = 6.dp.toPx()
                            val bubbleW = (rightW - bubbleMarginX * 2f).coerceAtLeast(12f)
                            val bubbleH = (botRightH - bubbleMarginY * 2f).coerceAtLeast(12f)
                            drawOval(
                                color = Color.White,
                                topLeft = Offset(rightX + bubbleMarginX, botRightY + bubbleMarginY),
                                size = Size(bubbleW, bubbleH)
                            )
                            drawOval(
                                color = inkDeep,
                                topLeft = Offset(rightX + bubbleMarginX, botRightY + bubbleMarginY),
                                size = Size(bubbleW, bubbleH),
                                style = Stroke(width = 1.3.dp.toPx())
                            )

                            val lineXStart = rightX + bubbleMarginX + bubbleW * 0.22f
                            val lineXEnd = rightX + bubbleMarginX + bubbleW * 0.78f
                            val midY = botRightY + botRightH * 0.50f
                            drawLine(
                                color = inkDeep,
                                start = Offset(lineXStart, midY - 4.dp.toPx()),
                                end = Offset(lineXEnd, midY - 4.dp.toPx()),
                                strokeWidth = 1.6.dp.toPx()
                            )
                            drawLine(
                                color = inkDeep,
                                start = Offset(lineXStart + bubbleW * 0.08f, midY + 3.dp.toPx()),
                                end = Offset(lineXEnd - bubbleW * 0.08f, midY + 3.dp.toPx()),
                                strokeWidth = 1.4.dp.toPx()
                            )

                            drawRect(
                                color = inkDeep,
                                topLeft = Offset(rightX, botRightY),
                                size = Size(rightW, botRightH),
                                style = Stroke(width = strokePx)
                            )

                            rawCanvas.restore()
                        }

                        if (boostGlowAlpha > 0f) {
                            drawRect(color = Color.White.copy(alpha = boostGlowAlpha), size = size)
                        }
                        if (subZeroDimAlpha > 0f) {
                            drawRect(color = Color.Black.copy(alpha = subZeroDimAlpha), size = size)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LiveTypographyPreviewCard(
    activeFontLabel: String,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = fluent.sunken,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Live Typography Sample",
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textTertiary
                )
                Text(
                    text = activeFontLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.accent
                )
            }
            Text(
                text = "After-School Ink & Screentone Vol. 2",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Studio Kana · 54 pages · Page 14 / 54",
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary
            )
        }
    }
}
