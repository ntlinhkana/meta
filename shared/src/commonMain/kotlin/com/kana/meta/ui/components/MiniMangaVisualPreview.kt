package com.kana.meta.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.resources.Res
import com.kana.meta.resources.img_filter_preview
import com.kana.meta.ui.theme.LocalFluentColors
import org.jetbrains.compose.resources.painterResource

@Composable
fun MiniMangaVisualPreviewCard(
    colorPreset: ReaderColorPreset,
    customFilterArgb: Int,
    brightnessLevel: Int,
    modifier: Modifier = Modifier,
    backgroundMode: ReaderBackgroundMode = ReaderBackgroundMode.THEME,
    isAmoledTheme: Boolean = false,
    livePageUrlOrPath: String? = null,
    imageLoader: ImageLoader? = null,
    compactOverlayMode: Boolean = false
) {
    val fluent = LocalFluentColors.current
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
    val liveRequest = remember(livePageUrlOrPath, imageLoader) {
        if (imageLoader != null) {
            livePageUrlOrPath?.takeIf { it.isNotBlank() }?.let { raw ->
                CoverImageRequestFactory.build(rawUrl = raw)
            }
        } else {
            null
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
                    color = when (backgroundMode) {
                        ReaderBackgroundMode.PURE_BLACK -> Color(0xFFE6EAF2)
                        ReaderBackgroundMode.WARM_CREAM -> Color(0xFF1C1E24)
                        else -> fluent.textPrimary
                    },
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

            val previewRowModifier = if (!compactOverlayMode && liveRequest == null) {
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .layout { measurable, constraints ->
                        val maxHeightPx = 300.dp.roundToPx()
                        val targetW = if (constraints.hasBoundedWidth) constraints.maxWidth else maxHeightPx
                        val targetH = targetW.coerceAtMost(maxHeightPx)
                            .coerceIn(constraints.minHeight, constraints.maxHeight)
                        val placeable = measurable.measure(Constraints.fixed(targetW, targetH))
                        layout(targetW, targetH) {
                            placeable.placeRelative(0, 0)
                        }
                    }
            } else {
                Modifier
                    .fillMaxWidth()
                    .height(172.dp)
            }

            Row(
                modifier = previewRowModifier,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (liveRequest != null && imageLoader != null) {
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
                            imageLoader = imageLoader,
                            contentDescription = "Current manga page preview",
                            contentScale = ContentScale.Crop,
                            colorFilter = activeFilter,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (boostGlowAlpha > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.White.copy(alpha = boostGlowAlpha))
                            )
                        }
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
                        .background(Color(0xFF14171F))
                        .border(1.dp, fluent.border, RoundedCornerShape(9.dp))
                ) {
                    Image(
                        painter = painterResource(Res.drawable.img_filter_preview),
                        contentDescription = "Manga page filter preview",
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        colorFilter = activeFilter,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (boostGlowAlpha > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White.copy(alpha = boostGlowAlpha))
                        )
                    }
                    if (subZeroDimAlpha > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = subZeroDimAlpha))
                        )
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
                text = "Editorial Manga Reader · #177013",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "The quick brown fox jumps over the lazy dog · 日本語タイトル · 0123456789",
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
