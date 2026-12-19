package com.kana.meta.ui.screens.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Size
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ChapterPreloadPlanner
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.platform.DecodedPlatformRegion
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPdfEngine
import com.kana.meta.platform.PlatformTallStripDecoder
import com.kana.meta.platform.TileSliceRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.math.max
import kotlin.math.min

data class TileSlice(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val index: Int = 0
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

object TallStripTilingPolicy {
    const val TALL_STRIP_THRESHOLD_PX: Int = 3840
    const val TILE_HEIGHT_PX: Int = 2048
    const val MAX_TILE_WIDTH_PX: Int = 2048
    const val MIN_WEBTOON_ASPECT_RATIO: Float = 0.015f
    const val MIN_PAGED_ASPECT_RATIO: Float = 0.20f
    const val MAX_TILE_HEIGHT: Int = 2048
    const val MAX_BITMAP_EDGE_PX: Int = 4096
    const val MAX_DECODED_PIXELS_SOFT_LIMIT: Int = 4_800_000
    const val ZOOM_TILE_ACTIVATION_SCALE: Float = 1.85f
    const val PDF_ZOOM_ACTIVATION_SCALE: Float = 1.55f
    const val VIEWPORT_TILE_OVERSCAN_RATIO: Float = 0.30f
    const val MAX_VIEWPORT_TILES_CACHED: Int = 12
    const val MAX_PAGED_ZOOM_BITMAP_BYTES: Int = 18 * 1024 * 1024

    fun shouldTile(
        widthPx: Int,
        heightPx: Int,
        webtoonMode: Boolean = true,
        zoomedDeep: Boolean = false
    ): Boolean {
        if (widthPx <= 0 || heightPx <= 0) return false
        if (webtoonMode) {
            return heightPx > TALL_STRIP_THRESHOLD_PX || (heightPx.toFloat() / widthPx.toFloat()) > 3.0f
        }
        if (zoomedDeep) return false
        return heightPx > MAX_BITMAP_EDGE_PX || (heightPx.toFloat() / widthPx.toFloat()) > 4.2f
    }

    fun computeSampleSize(widthPx: Int, maxWidthPx: Int = MAX_TILE_WIDTH_PX): Int {
        if (widthPx <= maxWidthPx || maxWidthPx <= 0) return 1
        var sample = 1
        while (widthPx / sample > maxWidthPx) {
            sample *= 2
        }
        return sample
    }

    fun computeDynamicSampleSize(
        width: Int,
        height: Int,
        targetWidthPx: Int = 1440
    ): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        val safeTargetWidth = targetWidthPx.coerceAtLeast(720)
        while ((width / (sample * 2)) >= safeTargetWidth) {
            sample *= 2
        }
        while (((width.toLong() / sample) * (height.toLong() / sample)) > 24_000_000L && sample < 16) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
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
        var idx = 0
        while (top < heightPx) {
            val bottom = min(top + step, heightPx)
            slices.add(TileSlice(0, top, widthPx, bottom, idx))
            idx += 1
            top = bottom
        }
        return slices
    }

    fun clampPageAspectRatio(width: Int, height: Int, webtoonMode: Boolean): Float {
        if (width <= 0 || height <= 0) {
            return if (webtoonMode) 0.55f else 0.707f
        }
        val raw = width.toFloat() / height.toFloat()
        return if (webtoonMode) {
            raw.coerceIn(MIN_WEBTOON_ASPECT_RATIO, 6.0f)
        } else {
            raw.coerceIn(MIN_PAGED_ASPECT_RATIO, 6.0f)
        }
    }
}

@Immutable
data class TallStripPlan(
    val sourceFile: Path,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val sampleSize: Int,
    val hasAlpha: Boolean,
    val sliceTops: List<Int>,
    val sliceHeights: List<Int>
)

@Immutable
data class DecodedTallStrip(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val tiles: List<ImageBitmap>
)

@Immutable
data class PagedZoomSource(
    val sourceFile: Path,
    val diskCacheKey: String,
    val isArchivePdf: Boolean,
    val pdfFilePath: String? = null,
    val pdfPageZeroBased: Int = 0,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val hasAlpha: Boolean,
    val cacheTag: String = diskCacheKey
)

@Immutable
data class DecodedPagedTile(
    val regionLeft: Int,
    val regionTop: Int,
    val regionRight: Int,
    val regionBottom: Int,
    val sampleSize: Int,
    val bitmap: ImageBitmap
)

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

object WebtoonTileDecoder {
    private val _trimEpoch = MutableStateFlow(0)
    val trimEpoch: StateFlow<Int> = _trimEpoch.asStateFlow()
    private val decodeSemaphore = Semaphore(permits = 2)

    fun clearPool() {
        PlatformTallStripDecoder.clearPool()
        _trimEpoch.value += 1
    }

    suspend fun resolveLocalOrCachedFile(
        diskCache: DiskCache?,
        galleryId: Int,
        page: Page,
        resolvedLocalPath: Path?,
        resolvedArchiveUri: String? = null,
        overrideUrl: String? = null
    ): Path? = withContext(Dispatchers.IO) {
        val fs = PlatformFs.fileSystem
        if (resolvedLocalPath != null && LocalLibraryIndex.isNonEmptyRegularFile(fs, resolvedLocalPath)) {
            return@withContext resolvedLocalPath
        }
        val embedded = page.localPath?.takeIf { it.isNotBlank() }
        val archiveCandidate = resolvedArchiveUri?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: embedded?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
        if (archiveCandidate != null) {
            val parsed = ArchivePageUri.parse(archiveCandidate)
            if (parsed is ParsedArchiveUri.PdfPageRef) {
                return@withContext null
            }
            if (parsed is ParsedArchiveUri.ZipEntryRef) {
                val materialized = ArchiveDocumentEngine.materializeTempPageFile(
                    cacheDir = PlatformPaths.cacheDir,
                    rawUri = archiveCandidate,
                    fs = fs
                )
                if (materialized != null && LocalLibraryIndex.isNonEmptyRegularFile(fs, materialized)) {
                    return@withContext materialized
                }
            }
            return@withContext null
        }
        if (embedded != null) {
            val path = embedded.toPath()
            if (LocalLibraryIndex.isNonEmptyRegularFile(fs, path)) {
                return@withContext path
            }
        }
        if (diskCache == null) return@withContext null
        val diskCacheKey = ReaderImageRequestFactory.resolveDiskCacheKey(
            page = page,
            overrideUrl = overrideUrl,
            resolvedLocalPath = resolvedLocalPath
        )
        if (diskCacheKey.isBlank() || ArchivePageUri.isArchiveUri(diskCacheKey)) return@withContext null
        runCatching {
            diskCache.openSnapshot(diskCacheKey)?.use { snap ->
                val dataPath = snap.data
                if (LocalLibraryIndex.isNonEmptyRegularFile(fs, dataPath)) dataPath else null
            }
        }.getOrNull()
    }

    suspend fun decodeTilesIfTall(
        localPath: String?,
        diskCacheKey: String,
        diskCache: DiskCache?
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
        val snapshot = runCatching { diskCache?.openSnapshot(diskCacheKey) }.getOrNull()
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

    suspend fun inspectPlan(
        diskCache: DiskCache?,
        galleryId: Int,
        page: Page,
        resolvedLocalPath: Path?,
        resolvedArchiveUri: String? = null,
        overrideUrl: String? = null,
        webtoonMode: Boolean,
        zoomedDeep: Boolean = false,
        targetViewportWidthPx: Int = 1440
    ): TallStripPlan? = withContext(Dispatchers.IO) {
        val file = resolveLocalOrCachedFile(
            diskCache = diskCache,
            galleryId = galleryId,
            page = page,
            resolvedLocalPath = resolvedLocalPath,
            resolvedArchiveUri = resolvedArchiveUri,
            overrideUrl = overrideUrl
        ) ?: return@withContext null

        val probed = runCatching {
            ImageHeaderProber.probeFile(file, fs = PlatformFs.fileSystem, verifyTail = false)
        }.getOrNull()
        if (probed?.isAnimated == true) {
            return@withContext null
        }

        val dims = if (probed != null && probed.hasValidDimensions) {
            probed.width to probed.height
        } else {
            PlatformTallStripDecoder.probeDimensions(file)
        } ?: return@withContext null

        val (width, height) = dims
        if (!TallStripTilingPolicy.shouldTile(width, height, webtoonMode, zoomedDeep)) {
            return@withContext null
        }

        val sampleSize = TallStripTilingPolicy.computeDynamicSampleSize(
            width = width,
            height = height,
            targetWidthPx = targetViewportWidthPx
        )
        val rawSlices = TallStripTilingPolicy.computeTileSlices(
            widthPx = width,
            heightPx = height,
            maxTileHeight = TallStripTilingPolicy.MAX_TILE_HEIGHT
        )
        if (rawSlices.isEmpty()) return@withContext null

        val tops = ArrayList<Int>(rawSlices.size)
        val heights = ArrayList<Int>(rawSlices.size)
        for (slice in rawSlices) {
            tops.add(slice.top)
            heights.add(slice.height)
        }
        TallStripPlan(
            sourceFile = file,
            sourceWidth = width,
            sourceHeight = height,
            sampleSize = sampleSize,
            hasAlpha = probed?.hasAlpha ?: false,
            sliceTops = tops,
            sliceHeights = heights
        )
    }

    suspend fun decodeSliceBatch(
        plan: TallStripPlan,
        sliceIndices: List<Int>,
        shouldAbort: () -> Boolean = { false }
    ): Map<Int, ImageBitmap> {
        if (sliceIndices.isEmpty() || shouldAbort()) return emptyMap()
        val requests = ArrayList<TileSliceRequest>(sliceIndices.size)
        for (idx in sliceIndices) {
            if (idx !in plan.sliceTops.indices) continue
            val top = plan.sliceTops[idx]
            val height = plan.sliceHeights[idx]
            requests.add(
                TileSliceRequest(
                    index = idx,
                    left = 0,
                    top = top,
                    right = plan.sourceWidth,
                    bottom = (top + height).coerceAtMost(plan.sourceHeight)
                )
            )
        }
        if (requests.isEmpty()) return emptyMap()
        return decodeSemaphore.withPermit {
            if (shouldAbort()) return@withPermit emptyMap()
            withContext(Dispatchers.IO) {
                PlatformTallStripDecoder.decodeRegionBatch(
                    path = plan.sourceFile,
                    slices = requests,
                    sampleSize = plan.sampleSize,
                    hasAlpha = plan.hasAlpha,
                    shouldAbort = shouldAbort
                )
            }
        }
    }

    suspend fun inspectPagedZoomSource(
        diskCache: DiskCache?,
        galleryId: Int,
        page: Page,
        resolvedLocalPath: Path?,
        resolvedArchiveUri: String? = null,
        overrideUrl: String? = null
    ): PagedZoomSource? = withContext(Dispatchers.IO) {
        val archiveCandidate = resolvedArchiveUri?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
        val parsedArchive = ArchivePageUri.parse(archiveCandidate)
        if (parsedArchive is ParsedArchiveUri.PdfPageRef) {
            val pdfPath = parsedArchive.filePath.toPath()
            val scan = runCatching {
                PlatformPdfEngine.probeDocument(
                    pdfPath = pdfPath,
                    maxEagerDimPages = (parsedArchive.pageZeroBased + 1).coerceIn(1, 200)
                )
            }.getOrNull()
            val w = scan?.widths?.getOrNull(parsedArchive.pageZeroBased)?.takeIf { it > 0 }
                ?: page.width.takeIf { it > 0 }
                ?: 1000
            val h = scan?.heights?.getOrNull(parsedArchive.pageZeroBased)?.takeIf { it > 0 }
                ?: page.height.takeIf { it > 0 }
                ?: 1414
            return@withContext PagedZoomSource(
                sourceFile = pdfPath,
                diskCacheKey = archiveCandidate ?: "",
                isArchivePdf = true,
                pdfFilePath = parsedArchive.filePath,
                pdfPageZeroBased = parsedArchive.pageZeroBased,
                sourceWidth = w,
                sourceHeight = h,
                hasAlpha = true,
                cacheTag = "pdf:${parsedArchive.filePath}:${parsedArchive.pageZeroBased}"
            )
        }

        val file = resolveLocalOrCachedFile(
            diskCache = diskCache,
            galleryId = galleryId,
            page = page,
            resolvedLocalPath = resolvedLocalPath,
            resolvedArchiveUri = archiveCandidate,
            overrideUrl = overrideUrl
        ) ?: return@withContext null

        val probed = runCatching {
            ImageHeaderProber.probeFile(file, fs = PlatformFs.fileSystem, verifyTail = false)
        }.getOrNull()
        if (probed?.isAnimated == true) return@withContext null
        val dims = if (probed != null && probed.hasValidDimensions) {
            probed.width to probed.height
        } else {
            PlatformTallStripDecoder.probeDimensions(file)
        } ?: return@withContext null

        val cacheKey = ReaderImageRequestFactory.resolveDiskCacheKey(
            page = page,
            overrideUrl = overrideUrl,
            resolvedLocalPath = resolvedLocalPath
        )
        PagedZoomSource(
            sourceFile = file,
            diskCacheKey = cacheKey,
            isArchivePdf = false,
            sourceWidth = dims.first,
            sourceHeight = dims.second,
            hasAlpha = probed?.hasAlpha ?: false,
            cacheTag = "$cacheKey:$file"
        )
    }

    suspend fun decodePagedViewportRegion(
        source: PagedZoomSource,
        viewportLeft: Int,
        viewportTop: Int,
        viewportRight: Int,
        viewportBottom: Int,
        sampleSize: Int
    ): DecodedPagedTile? {
        if (source.isArchivePdf) return null
        val left = viewportLeft.coerceIn(0, max(0, source.sourceWidth - 1))
        val top = viewportTop.coerceIn(0, max(0, source.sourceHeight - 1))
        val right = viewportRight.coerceIn(left + 1, source.sourceWidth)
        val bottom = viewportBottom.coerceIn(top + 1, source.sourceHeight)
        if (right <= left || bottom <= top) return null

        val regionW = right - left
        val regionH = bottom - top
        var effectiveSample = sampleSize.coerceAtLeast(1)
        while (((regionW.toLong() / effectiveSample) * (regionH.toLong() / effectiveSample) * 4L) > TallStripTilingPolicy.MAX_PAGED_ZOOM_BITMAP_BYTES && effectiveSample < 16) {
            effectiveSample *= 2
        }

        return decodeSemaphore.withPermit {
            withContext(Dispatchers.IO) {
                val decoded: DecodedPlatformRegion = PlatformTallStripDecoder.decodeSingleRegion(
                    path = source.sourceFile,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    sampleSize = effectiveSample,
                    hasAlpha = source.hasAlpha
                ) ?: return@withContext null
                DecodedPagedTile(
                    regionLeft = left,
                    regionTop = top,
                    regionRight = right,
                    regionBottom = bottom,
                    sampleSize = decoded.effectiveSampleSize,
                    bitmap = decoded.bitmap
                )
            }
        }
    }
}

object ReaderImageRequestFactory {
    const val DEFAULT_MAX_EDGE_PX: Int = 2048
    const val MAX_TEXTURE_WIDTH_PX: Int = 2048
    const val MAX_TEXTURE_HEIGHT_PX: Int = 3840

    fun resolveDiskCacheKey(
        page: Page,
        overrideUrl: String? = null,
        resolvedLocalPath: Path? = null
    ): String {
        if (resolvedLocalPath != null) return resolvedLocalPath.toString()
        val local = page.localPath?.takeIf { it.isNotBlank() }
        if (local != null) return local
        val candidate = overrideUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
        return candidate
    }

    fun cacheKeyFor(
        galleryId: Int,
        page: Page,
        overrideUrl: String? = null,
        resolvedLocalPath: Path? = null
    ): String {
        val canonical = resolveDiskCacheKey(page, overrideUrl, resolvedLocalPath)
        return canonical.ifBlank { "meta_reader_${galleryId}_${page.index}" }
    }

    fun resolveMemoryCacheKey(
        galleryId: Int,
        page: Page,
        overrideUrl: String? = null,
        resolvedLocalPath: Path? = null
    ): String = cacheKeyFor(galleryId, page, overrideUrl, resolvedLocalPath)

    fun buildRequest(
        context: PlatformContext = PlatformCoilSupport.platformContext(),
        galleryId: Int,
        page: Page,
        overrideUrl: String? = null,
        memoryCachePolicy: CachePolicy = CachePolicy.ENABLED,
        diskOnlyPreload: Boolean = false,
        resolvedLocalPath: Path? = null,
        fs: FileSystem = PlatformFs.fileSystem,
        bypassMemoryCache: Boolean = false,
        resolvedArchiveUri: String? = null
    ): ImageRequest {
        val embeddedLocal = page.localPath?.takeIf { it.isNotBlank() }
        val embeddedArchiveUri = resolvedArchiveUri?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: embeddedLocal?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
        val effectiveLocal = if (embeddedArchiveUri == null) {
            resolvedLocalPath
                ?.takeIf { LocalLibraryIndex.isNonEmptyRegularFile(fs, it) }
                ?: embeddedLocal?.takeIf { !ArchivePageUri.isArchiveUri(it) }?.toPath()
                    ?.takeIf { LocalLibraryIndex.isNonEmptyRegularFile(fs, it) }
        } else {
            null
        }
        val rawUrl = overrideUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
        val canonicalUrl = embeddedArchiveUri ?: rawUrl
        val isArchive = ArchivePageUri.isArchiveUri(canonicalUrl)
        val isLocal = effectiveLocal != null || isArchive
        val model: Any = effectiveLocal ?: canonicalUrl
        val key = if (isArchive) canonicalUrl else cacheKeyFor(galleryId, page, overrideUrl, effectiveLocal)
        val resolvedMemPolicy = when {
            diskOnlyPreload && !isLocal -> CachePolicy.DISABLED
            bypassMemoryCache -> CachePolicy.WRITE_ONLY
            else -> memoryCachePolicy
        }
        val resolvedDiskPolicy = if (isLocal) CachePolicy.DISABLED else CachePolicy.ENABLED

        val builder = ImageRequest.Builder(context)
            .data(model)
            .diskCacheKey(key)
            .memoryCacheKey(key)
            .memoryCachePolicy(resolvedMemPolicy)
            .diskCachePolicy(resolvedDiskPolicy)
            .size(Size(MAX_TEXTURE_WIDTH_PX, MAX_TEXTURE_HEIGHT_PX))
            .precision(Precision.INEXACT)
            .crossfade(false)

        if (diskOnlyPreload && !isLocal) {
            builder.extras[DISK_ONLY_PRELOAD_EXTRA] = true
        }
        return builder.build()
    }
}
