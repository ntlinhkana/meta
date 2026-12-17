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
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ChapterPreloadPlanner
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTallStripDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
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
            if (ArchivePageUri.isArchiveUri(localPath)) {
                val parsed = ArchivePageUri.parse(localPath) ?: return@withContext null
                if (parsed is ParsedArchiveUri.PdfPageRef) return@withContext null
                val tempPath = ArchiveDocumentEngine.materializeTempPageFile(PlatformPaths.cacheDir, localPath, fs)
                    ?: return@withContext null
                return@withContext PlatformTallStripDecoder.decodeTallStrip(tempPath)?.let {
                    DecodedTallStrip(it.sourceWidth, it.sourceHeight, it.tiles)
                }
            }
            val p = localPath.toPath()
            if (fs.exists(p)) {
                return@withContext PlatformTallStripDecoder.decodeTallStrip(p)?.let {
                    DecodedTallStrip(it.sourceWidth, it.sourceHeight, it.tiles)
                }
            }
        }
        if (diskCacheKey.isBlank() || ArchivePageUri.isArchiveUri(diskCacheKey)) return@withContext null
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

@Immutable
data class ResolvedReaderPageSource(
    val localPath: Path?,
    val remoteUrl: String?,
    val diskCacheKey: String
) {
    val isLocalFile: Boolean
        get() = localPath != null
}

object ReaderPageSourceResolver {
    fun resolve(
        galleryId: Int,
        page: Page,
        dataUsageType: DataUsageType = DataUsageType.FULL,
        localLibraryIndex: LocalLibraryIndex? = null,
        fs: FileSystem = PlatformFs.fileSystem
    ): ResolvedReaderPageSource {
        val indexedPath = localLibraryIndex?.getPagePath(galleryId, page.index + 1)
        if (indexedPath != null && LocalLibraryIndex.isNonEmptyRegularFile(fs, indexedPath)) {
            return ResolvedReaderPageSource(
                localPath = indexedPath,
                remoteUrl = null,
                diskCacheKey = indexedPath.toString()
            )
        }
        val indexedArchiveUri = localLibraryIndex?.getArchivePageUri(galleryId, page.index + 1)
        if (!indexedArchiveUri.isNullOrBlank()) {
            return ResolvedReaderPageSource(
                localPath = null,
                remoteUrl = indexedArchiveUri,
                diskCacheKey = indexedArchiveUri
            )
        }
        val embeddedStr = page.localPath?.takeIf { it.isNotBlank() }
        if (embeddedStr != null) {
            if (ArchivePageUri.isArchiveUri(embeddedStr)) {
                return ResolvedReaderPageSource(
                    localPath = null,
                    remoteUrl = embeddedStr,
                    diskCacheKey = embeddedStr
                )
            }
            val embeddedPath = embeddedStr.toPath()
            if (LocalLibraryIndex.isNonEmptyRegularFile(fs, embeddedPath)) {
                return ResolvedReaderPageSource(
                    localPath = embeddedPath,
                    remoteUrl = null,
                    diskCacheKey = embeddedPath.toString()
                )
            }
        }
        val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, dataUsageType)
            ?: page.imageUrl.takeIf { it.isNotBlank() }
        val key = targetUrl ?: "meta_reader_${galleryId}_${page.index}"
        return ResolvedReaderPageSource(
            localPath = null,
            remoteUrl = targetUrl,
            diskCacheKey = key
        )
    }
}

object ReaderImageRequestFactory {
    const val DEFAULT_MAX_EDGE_PX: Int = 2048

    fun resolveDiskCacheKey(
        page: Page,
        overrideUrl: String? = null,
        resolvedLocalPath: Path? = null
    ): String {
        if (resolvedLocalPath != null) return resolvedLocalPath.toString()
        val local = page.localPath?.takeIf { it.isNotBlank() }
        if (local != null) return local
        return overrideUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
    }

    fun resolveMemoryCacheKey(
        galleryId: Int,
        page: Page,
        overrideUrl: String? = null,
        resolvedLocalPath: Path? = null
    ): String {
        val canonical = resolveDiskCacheKey(page, overrideUrl, resolvedLocalPath)
        return "reader_${galleryId}_${page.index}_$canonical"
    }

    fun buildRequest(
        context: PlatformContext = PlatformCoilSupport.platformContext(),
        galleryId: Int,
        page: Page,
        overrideUrl: String? = null,
        memoryCachePolicy: CachePolicy = CachePolicy.ENABLED,
        diskOnlyPreload: Boolean = false,
        resolvedLocalPath: Path? = null,
        fs: FileSystem = PlatformFs.fileSystem
    ): ImageRequest {
        val embeddedLocal = page.localPath?.takeIf { it.isNotBlank() }
        val embeddedArchiveUri = embeddedLocal?.takeIf { ArchivePageUri.isArchiveUri(it) }
        val effectiveLocal = resolvedLocalPath
            ?.takeIf { LocalLibraryIndex.isNonEmptyRegularFile(fs, it) }
            ?: embeddedLocal?.takeIf { !ArchivePageUri.isArchiveUri(it) }?.toPath()
                ?.takeIf { LocalLibraryIndex.isNonEmptyRegularFile(fs, it) }
        val canonicalUrl = embeddedArchiveUri
            ?: overrideUrl?.takeIf { it.isNotBlank() }
            ?: page.imageUrl
        val isArchive = ArchivePageUri.isArchiveUri(canonicalUrl)
        val isLocal = effectiveLocal != null || isArchive
        val model: Any = effectiveLocal ?: canonicalUrl
        val diskKey = if (isArchive) canonicalUrl else resolveDiskCacheKey(page, overrideUrl, effectiveLocal)
        val memKey = if (isArchive) {
            "reader_${galleryId}_${page.index}_$canonicalUrl"
        } else {
            resolveMemoryCacheKey(galleryId, page, overrideUrl, effectiveLocal)
        }
        val resolvedMemPolicy = when {
            diskOnlyPreload && !isLocal -> CachePolicy.DISABLED
            else -> memoryCachePolicy
        }
        val resolvedDiskPolicy = if (isLocal) CachePolicy.DISABLED else CachePolicy.ENABLED
        return ImageRequest.Builder(context)
            .data(model)
            .diskCacheKey(diskKey)
            .memoryCacheKey(memKey)
            .memoryCachePolicy(resolvedMemPolicy)
            .diskCachePolicy(resolvedDiskPolicy)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .apply {
                if (diskOnlyPreload && !isLocal) {
                    extras[DISK_ONLY_PRELOAD_EXTRA] = true
                }
            }
            .build()
    }
}
