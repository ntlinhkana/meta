package com.kana.meta.ui.screens.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ChapterPreloadPlanner
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.storage.LocalLibraryIndex
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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
    val tiles: ImmutableList<ImageBitmap>
)

object WebtoonTileDecoder {

    suspend fun decodeTilesIfTall(
        localPath: String?,
        diskCacheKey: String,
        imageLoader: ImageLoader
    ): DecodedTallStrip? = withContext(Dispatchers.IO) {
        val localFile = localPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        if (localFile != null) {
            return@withContext decodeFileIfTall(localFile)
        }
        val snapshot = runCatching { imageLoader.diskCache?.openSnapshot(diskCacheKey) }.getOrNull()
            ?: return@withContext null
        snapshot.use { snap ->
            val cachedFile = snap.data.toFile()
            if (cachedFile.isFile) {
                decodeFileIfTall(cachedFile)
            } else {
                null
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun decodeFileIfTall(file: File): DecodedTallStrip? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (!TallStripTilingPolicy.shouldTile(w, h)) return null
        val mime = bounds.outMimeType.orEmpty()
        if (mime.equals("image/gif", ignoreCase = true)) return null

        val decoder = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(file.absolutePath)
            } else {
                BitmapRegionDecoder.newInstance(file.absolutePath, false)
            }
        }.getOrNull() ?: return null

        val sample = TallStripTilingPolicy.computeSampleSize(w)
        val slices = TallStripTilingPolicy.computeTileSlices(w, h)
        val decoded = ArrayList<Bitmap>(slices.size)
        try {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            for (slice in slices) {
                val rect = Rect(slice.left, slice.top, slice.right, slice.bottom)
                val bmp = decoder.decodeRegion(rect, opts)
                if (bmp != null) {
                    decoded.add(bmp)
                }
            }
        } catch (e: Throwable) {
            decoded.forEach { if (!it.isRecycled) it.recycle() }
            return null
        } finally {
            runCatching { decoder.recycle() }
        }
        if (decoded.isEmpty()) return null
        val wrapped = ArrayList<ImageBitmap>(decoded.size)
        for (bmp in decoded) {
            wrapped.add(bmp.asImageBitmap())
        }
        return DecodedTallStrip(sourceWidth = w, sourceHeight = h, tiles = wrapped.toImmutableList())
    }
}

@Immutable
data class ResolvedReaderPageSource(
    val localFile: File?,
    val remoteUrl: String?,
    val diskCacheKey: String
) {
    val isLocalFile: Boolean
        get() = localFile != null
}

object ReaderPageSourceResolver {
    fun resolve(
        galleryId: Int,
        page: Page,
        dataUsageType: DataUsageType = DataUsageType.FULL,
        localLibraryIndex: LocalLibraryIndex? = null
    ): ResolvedReaderPageSource {
        val indexedFile = localLibraryIndex?.getPageFile(galleryId, page.index + 1)
        if (indexedFile != null && indexedFile.isFile && indexedFile.length() > 0L) {
            return ResolvedReaderPageSource(
                localFile = indexedFile,
                remoteUrl = null,
                diskCacheKey = indexedFile.absolutePath
            )
        }
        val embeddedPath = page.localPath?.takeIf { it.isNotBlank() }
        if (embeddedPath != null) {
            val embeddedFile = File(embeddedPath)
            if (embeddedFile.isFile && embeddedFile.length() > 0L) {
                return ResolvedReaderPageSource(
                    localFile = embeddedFile,
                    remoteUrl = null,
                    diskCacheKey = embeddedFile.absolutePath
                )
            }
        }
        val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, dataUsageType)
            ?: page.imageUrl.takeIf { it.isNotBlank() }
        val key = targetUrl ?: "meta_reader_${galleryId}_${page.index}"
        return ResolvedReaderPageSource(
            localFile = null,
            remoteUrl = targetUrl,
            diskCacheKey = key
        )
    }
}

object ReaderImageRequestFactory {
    const val MAX_TEXTURE_WIDTH_PX: Int = 2048
    const val MAX_TEXTURE_HEIGHT_PX: Int = 3840

    fun diskCacheKeyFor(page: Page, overrideUrl: String? = null, resolvedLocalFile: File? = null): String {
        if (resolvedLocalFile != null && resolvedLocalFile.isFile && resolvedLocalFile.length() > 0L) {
            return resolvedLocalFile.absolutePath
        }
        val local = page.localPath?.takeIf { it.isNotBlank() }
        if (local != null) return local
        return overrideUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
    }

    fun cacheKeyFor(galleryId: Int, page: Page, overrideUrl: String? = null, resolvedLocalFile: File? = null): String {
        val canonical = diskCacheKeyFor(page, overrideUrl, resolvedLocalFile)
        return canonical.ifBlank { "meta_reader_${galleryId}_${page.index}" }
    }

    fun resolveBoundedSize(
        maxWidthPx: Int = MAX_TEXTURE_WIDTH_PX,
        maxHeightPx: Int = MAX_TEXTURE_HEIGHT_PX
    ): Pair<Int, Int> {
        return maxWidthPx.coerceIn(256, MAX_TEXTURE_WIDTH_PX) to
            maxHeightPx.coerceIn(256, MAX_TEXTURE_HEIGHT_PX)
    }

    fun buildRequest(
        context: Context,
        galleryId: Int,
        page: Page,
        maxWidthPx: Int = MAX_TEXTURE_WIDTH_PX,
        maxHeightPx: Int = MAX_TEXTURE_HEIGHT_PX,
        bypassMemoryCache: Boolean = false,
        overrideUrl: String? = null,
        memoryCachePolicy: CachePolicy? = null,
        diskOnlyPreload: Boolean = false,
        resolvedLocalFile: File? = null
    ): ImageRequest {
        val localFile = resolvedLocalFile?.takeIf { it.isFile && it.length() > 0L }
            ?: page.localPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        val isLocal = localFile != null
        val data: Any = localFile
            ?: overrideUrl?.takeIf { it.isNotBlank() }
            ?: page.imageUrl
        val key = cacheKeyFor(galleryId, page, overrideUrl, localFile)
        val (boundedW, boundedH) = resolveBoundedSize(maxWidthPx, maxHeightPx)
        val resolvedMemPolicy = when {
            diskOnlyPreload && !isLocal -> CachePolicy.DISABLED
            memoryCachePolicy != null -> memoryCachePolicy
            bypassMemoryCache -> CachePolicy.WRITE_ONLY
            else -> CachePolicy.ENABLED
        }
        val resolvedDiskPolicy = if (isLocal) CachePolicy.DISABLED else CachePolicy.ENABLED
        val builder = ImageRequest.Builder(context)
            .data(data)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .memoryCachePolicy(resolvedMemPolicy)
            .diskCachePolicy(resolvedDiskPolicy)
            .size(boundedW, boundedH)
            .precision(Precision.INEXACT)
            .crossfade(false)
        if (diskOnlyPreload && !isLocal) {
            builder.extras.set(DISK_ONLY_PRELOAD_EXTRA, true)
        }
        return builder.build()
    }
}

class ReaderPagePrefetcher(
    private val context: Context,
    private val imageLoader: ImageLoader
) {
    private val prefetchedKeys = HashSet<String>()

    fun prefetchWindow(
        galleryId: Int,
        pages: List<Page>,
        currentZeroBased: Int,
        offscreenAhead: Int
    ) {
        if (pages.isEmpty()) return
        val start = (currentZeroBased - 1).coerceAtLeast(0)
        val end = (currentZeroBased + offscreenAhead.coerceIn(1, 16)).coerceAtMost(pages.lastIndex)
        for (i in start..end) {
            val page = pages[i]
            if (!page.localPath.isNullOrBlank()) continue
            val key = ReaderImageRequestFactory.cacheKeyFor(galleryId, page)
            if (prefetchedKeys.add(key)) {
                val request = ReaderImageRequestFactory.buildRequest(context, galleryId, page)
                imageLoader.enqueue(request)
            }
        }
    }

    fun clearHistory() {
        prefetchedKeys.clear()
    }
}
