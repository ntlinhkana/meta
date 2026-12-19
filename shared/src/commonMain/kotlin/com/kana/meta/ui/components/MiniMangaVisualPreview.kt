package com.kana.meta.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.resources.Res
import com.kana.meta.resources.img_filter_preview
import com.kana.meta.ui.theme.LocalFluentColors
import org.jetbrains.compose.resources.painterResource

@Composable
fun BeforeAfterMangaPreviewCard(
    draftParams: DisplayAdjustmentParams,
    modifier: Modifier = Modifier,
    isAmoledTheme: Boolean = false,
    livePageUrlOrPath: String? = null,
    imageLoader: ImageLoader? = null,
    compactOverlayMode: Boolean = false,
    detectedPageBgArgb: Int? = null,
    previewPaneHeight: Dp? = null
) {
    val fluent = LocalFluentColors.current
    val context = PlatformCoilSupport.platformContext()
    var liveLoadFailed by remember(livePageUrlOrPath) { mutableStateOf(false) }

    val afterFilter = remember(draftParams) {
        ReaderVisualPolicy.resolvePreviewBrightnessColorFilter(draftParams)
    }
    val subZeroDimAlpha = remember(draftParams.brightnessLevel) {
        ReaderVisualPolicy.resolveSubZeroDimOverlayAlpha(draftParams.brightnessLevel)
    }
    val liveRequest = remember(context, livePageUrlOrPath) {
        livePageUrlOrPath?.takeIf { it.isNotBlank() }?.let { raw ->
            val model = CoverImageRequestFactory.resolveDataModel(raw) ?: return@let null
            val isLocal = CoverImageRequestFactory.isLocalSource(raw)
            ImageRequest.Builder(context)
                .data(model)
                .memoryCacheKey(raw)
                .diskCacheKey(raw)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(if (isLocal) CachePolicy.DISABLED else CachePolicy.ENABLED)
                .size(CoverImageRequestFactory.COVER_WIDTH_PX, CoverImageRequestFactory.COVER_HEIGHT_PX)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .build()
        }
    }
    val effectiveDetectedBgArgb = detectedPageBgArgb
        ?: if (liveRequest == null || liveLoadFailed) 0xFFF7F5F0.toInt() else null
    val beforeMatBg = fluent.sunken
    val afterMatBg = remember(
        draftParams.backgroundMode,
        isAmoledTheme,
        fluent.canvas,
        effectiveDetectedBgArgb
    ) {
        ReaderVisualPolicy.resolveCanvasBackground(
            mode = draftParams.backgroundMode,
            isAmoledTheme = isAmoledTheme,
            themeCanvas = fluent.canvas,
            detectedPageBgArgb = effectiveDetectedBgArgb
        )
    }
    val deltaReadout = remember(draftParams) {
        formatDisplayDeltaReadout(draftParams)
    }
    val hasAfterChanges = !draftParams.isDefaultVisuals
    val resolvedPaneHeight = previewPaneHeight ?: if (compactOverlayMode) 186.dp else 224.dp

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = fluent.sunken,
        border = BorderStroke(1.dp, fluent.borderStrong)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Before · After · ${draftParams.colorPreset.displayLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = deltaReadout,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (hasAfterChanges) fluent.accent else fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(resolvedPaneHeight),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PreviewSplitPane(
                    badgeLabel = "Before",
                    isAfterPane = false,
                    matColor = beforeMatBg,
                    borderColor = fluent.border,
                    liveRequest = liveRequest,
                    imageLoader = imageLoader,
                    liveLoadFailed = liveLoadFailed,
                    onLiveLoadFailed = { liveLoadFailed = true },
                    colorFilter = null,
                    subZeroDimAlpha = 0f,
                    modifier = Modifier.weight(1f)
                )

                PreviewSplitPane(
                    badgeLabel = "After",
                    isAfterPane = true,
                    matColor = afterMatBg,
                    borderColor = if (hasAfterChanges) fluent.accent.copy(alpha = 0.72f) else fluent.border,
                    liveRequest = liveRequest,
                    imageLoader = imageLoader,
                    liveLoadFailed = liveLoadFailed,
                    onLiveLoadFailed = { liveLoadFailed = true },
                    colorFilter = afterFilter,
                    subZeroDimAlpha = subZeroDimAlpha,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun PreviewSplitPane(
    badgeLabel: String,
    isAfterPane: Boolean,
    matColor: Color,
    borderColor: Color,
    liveRequest: ImageRequest?,
    imageLoader: ImageLoader?,
    liveLoadFailed: Boolean,
    onLiveLoadFailed: () -> Unit,
    colorFilter: ColorFilter?,
    subZeroDimAlpha: Float,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val outerShape = RoundedCornerShape(10.dp)
    val innerShape = RoundedCornerShape(6.dp)

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(outerShape)
            .background(matColor)
            .border(1.dp, borderColor, outerShape)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
                .clip(innerShape),
            contentAlignment = Alignment.Center
        ) {
            if (liveRequest != null && !liveLoadFailed) {
                if (imageLoader != null) {
                    AsyncImage(
                        model = liveRequest,
                        imageLoader = imageLoader,
                        contentDescription = if (isAfterPane) "After page preview" else "Before page preview",
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.Center,
                        colorFilter = colorFilter,
                        onError = { onLiveLoadFailed() },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AsyncImage(
                        model = liveRequest,
                        contentDescription = if (isAfterPane) "After page preview" else "Before page preview",
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.Center,
                        colorFilter = colorFilter,
                        onError = { onLiveLoadFailed() },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Image(
                    painter = painterResource(Res.drawable.img_filter_preview),
                    contentDescription = if (isAfterPane) "After manga preview" else "Before manga preview",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.Center,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (isAfterPane && subZeroDimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = subZeroDimAlpha))
            )
        }

        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp),
            shape = CircleShape,
            color = if (isAfterPane) {
                fluent.accent.copy(alpha = 0.90f)
            } else {
                Color.Black.copy(alpha = 0.62f)
            },
            border = BorderStroke(
                0.75.dp,
                if (isAfterPane) fluent.onAccent.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.24f)
            )
        ) {
            Text(
                text = badgeLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isAfterPane) fluent.onAccent else Color.White,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

private fun formatSignedDelta(value: Int, suffix: String = ""): String {
    return if (value > 0) "+$value$suffix" else "$value$suffix"
}

private fun formatDisplayDeltaReadout(params: DisplayAdjustmentParams): String {
    val parts = ArrayList<String>(4)
    if (params.brightnessLevel != 0) {
        parts.add("B ${formatSignedDelta(params.brightnessLevel, "%")}")
    }
    if (params.contrast != 0) {
        parts.add("C ${formatSignedDelta(params.contrast)}")
    }
    if (params.saturation != 0) {
        parts.add("S ${formatSignedDelta(params.saturation)}")
    }
    if (params.warmth != 0) {
        parts.add("W ${formatSignedDelta(params.warmth)}")
    }
    if (parts.isEmpty()) {
        return if (params.backgroundMode != ReaderBackgroundMode.THEME) {
            params.backgroundMode.displayLabel
        } else {
            "Default"
        }
    }
    return parts.joinToString(" · ")
}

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
    BeforeAfterMangaPreviewCard(
        draftParams = DisplayAdjustmentParams(
            colorPreset = colorPreset,
            customFilterArgb = customFilterArgb,
            brightnessLevel = brightnessLevel,
            backgroundMode = backgroundMode
        ),
        modifier = modifier,
        isAmoledTheme = isAmoledTheme,
        livePageUrlOrPath = livePageUrlOrPath,
        imageLoader = imageLoader,
        compactOverlayMode = compactOverlayMode
    )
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Live Typography Sample",
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = activeFontLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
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
