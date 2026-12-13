package com.kana.meta.ui.screens.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.kana.meta.core.model.Page
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformTallStripDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

data class TileSlice(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

object TallStripTilingPolicy {
    const val TALL_STRIP_THRESHOLD_PX: Int = 3840
    const val TILE_HEIGHT_PX: Int = 2048
    const val MAX_TILE_WIDTH_PX: Int = 2048

    fun shouldTile(widthPx: Int, heightPx: Int): Boolean {
        return widthPx > 0 && heightPx > TALL_STRIP_THRESHOLD_PX
    }

    fun computeSampleSize(widthPx: Int, maxWidthPx: Int = MAX_TILE_WIDTH_PX): Int {
        if (widthPx <= maxWidthPx || maxWidthPx <= 0) return 1
        var sample = 1
        while (widthPx / sample > maxWidthPx) {
            sample *= 2
        }
        return sample
    }

    fun computeTileSlices(
        widthPx: Int,
        heightPx: Int,
        maxTileHeight: Int = TILE_HEIGHT_PX
    ): List<TileSlice> {
        if (widthPx <= 0 || heightPx <= 0) return emptyList()
        val step = maxTileHeight.coerceAtLeast(256)
        val slices = ArrayList<TileSlice>((heightPx + step - 1) / step)
        var top = 0
        while (top < heightPx) {
            val bottom = minOf(top + step, heightPx)
            slices.add(TileSlice(0, top, widthPx, bottom))
            top = bottom
        }
        return slices
    }
}

@Immutable
data class DecodedTallStrip(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val tiles: List<ImageBitmap>
)

object WebtoonTileDecoder {
    @OptIn(ExperimentalCoilApi::class)
    suspend fun decodeTilesIfTall(
        localPath: String?,
        diskCacheKey: String,
        imageLoader: ImageLoader
    ): DecodedTallStrip? = withContext(Dispatchers.IO) {
        val fs = PlatformFs.fileSystem
        if (!localPath.isNullOrBlank()) {
            val p = localPath.toPath()
            if (fs.exists(p)) {
                return@withContext PlatformTallStripDecoder.decodeTallStrip(p)?.let {
                    DecodedTallStrip(it.sourceWidth, it.sourceHeight, it.tiles)
                }
            }
        }
        if (diskCacheKey.isBlank()) return@withContext null
        val snapshot = runCatching { imageLoader.diskCache?.openSnapshot(diskCacheKey) }.getOrNull()
            ?: return@withContext null
        snapshot.use { snap ->
            val cachedPath = snap.data
            if (fs.exists(cachedPath)) {
                PlatformTallStripDecoder.decodeTallStrip(cachedPath)?.let {
                    DecodedTallStrip(it.sourceWidth, it.sourceHeight, it.tiles)
                }
            } else {
                null
            }
        }
    }
}

object ReaderImageRequestFactory {
    const val DEFAULT_MAX_EDGE_PX: Int = 2048

    fun resolveDiskCacheKey(page: Page, overrideUrl: String? = null): String {
        val local = page.localPath?.takeIf { it.isNotBlank() }
        if (local != null) return local
        return overrideUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
    }

    fun resolveMemoryCacheKey(galleryId: Int, page: Page, overrideUrl: String? = null): String {
        val canonical = resolveDiskCacheKey(page, overrideUrl)
        return "reader_${galleryId}_${page.index}_$canonical"
    }

    fun buildRequest(
        context: PlatformContext = PlatformCoilSupport.platformContext(),
        galleryId: Int,
        page: Page,
        overrideUrl: String? = null,
        memoryCachePolicy: CachePolicy = CachePolicy.ENABLED,
        diskOnlyPreload: Boolean = false
    ): ImageRequest {
        val local = page.localPath?.takeIf { it.isNotBlank() }
        val canonicalUrl = overrideUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
        val model: Any = if (local != null) local.toPath() else canonicalUrl
        val diskKey = resolveDiskCacheKey(page, overrideUrl)
        val memKey = resolveMemoryCacheKey(galleryId, page, overrideUrl)
        return ImageRequest.Builder(context)
            .data(model)
            .diskCacheKey(diskKey)
            .memoryCacheKey(memKey)
            .memoryCachePolicy(memoryCachePolicy)
            .diskCachePolicy(CachePolicy.ENABLED)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .apply {
                if (diskOnlyPreload) {
                    extras[DISK_ONLY_PRELOAD_EXTRA] = true
                }
            }
            .build()
    }
}
