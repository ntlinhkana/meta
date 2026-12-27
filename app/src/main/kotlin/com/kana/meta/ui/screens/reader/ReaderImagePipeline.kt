package com.kana.meta.ui.screens.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.os.Process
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
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.reader.ProbedImageFormat
import com.kana.meta.data.root.RootManager
import com.kana.meta.data.storage.LocalLibraryIndex
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@Immutable
data class TileSlice(
    val index: Int,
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
    const val MIN_WEBTOON_ASPECT_RATIO: Float = 0.015f
    const val MIN_PAGED_ASPECT_RATIO: Float = 0.20f

    fun shouldTile(widthPx: Int, heightPx: Int, zoomedDeep: Boolean = false): Boolean {
        if (widthPx <= 0 || heightPx <= 0) return false
        if (heightPx > TALL_STRIP_THRESHOLD_PX) return true
        return zoomedDeep && (widthPx > MAX_TILE_WIDTH_PX || heightPx > MAX_TILE_WIDTH_PX)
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
        regionWidthPx: Int,
        regionHeightPx: Int,
        targetScreenWidthPx: Float,
        targetScreenHeightPx: Float,
        maxDecodedDimPx: Int = MAX_TILE_WIDTH_PX
    ): Int {
        if (regionWidthPx <= 0 || regionHeightPx <= 0) return 1
        val desiredW = targetScreenWidthPx.coerceIn(64f, maxDecodedDimPx.toFloat())
        val desiredH = targetScreenHeightPx.coerceIn(64f, maxDecodedDimPx.toFloat())
        var sample = 1
        while ((regionWidthPx / (sample * 2)) >= desiredW &&
            (regionHeightPx / (sample * 2)) >= desiredH
        ) {
            sample *= 2
        }
        while ((regionWidthPx / sample) > maxDecodedDimPx ||
            (regionHeightPx / sample) > maxDecodedDimPx
        ) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    fun computeTileSlices(
        widthPx: Int,
        heightPx: Int,
        maxTileHeight: Int = TILE_HEIGHT_PX
    ): ImmutableList<TileSlice> {
        if (widthPx <= 0 || heightPx <= 0) return emptyList<TileSlice>().toImmutableList()
        val step = maxTileHeight.coerceAtLeast(256)
        val slices = ArrayList<TileSlice>((heightPx + step - 1) / step)
        var top = 0
        var idx = 0
        while (top < heightPx) {
            val bottom = minOf(top + step, heightPx)
            slices.add(TileSlice(index = idx++, left = 0, top = top, right = widthPx, bottom = bottom))
            top = bottom
        }
        return slices.toImmutableList()
    }
}

@Immutable
data class TallStripPlan(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val hasAlpha: Boolean,
    val isAnimated: Boolean,
    val localFilePath: String?,
    val diskCacheKey: String,
    val sampleSize: Int,
    val slices: ImmutableList<TileSlice>
) {
    val aspectRatio: Float
        get() = if (sourceWidth > 0 && sourceHeight > 0) {
            (sourceWidth.toFloat() / sourceHeight.toFloat())
                .coerceIn(TallStripTilingPolicy.MIN_WEBTOON_ASPECT_RATIO, 4.0f)
        } else {
            100f / 141f
        }
}

@Immutable
data class PagedZoomSource(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val hasAlpha: Boolean,
    val localFilePath: String?,
    val diskCacheKey: String
)

@Immutable
data class DecodedPagedTile(
    val bitmap: ImageBitmap,
    val srcLeft: Int,
    val srcTop: Int,
    val srcRight: Int,
    val srcBottom: Int,
    val srcWidth: Int,
    val srcHeight: Int,
    val sampleSize: Int
)

object WebtoonTileDecoder {
    private const val MAX_POOLED_DECODERS: Int = 3
    private val decodeSemaphore = Semaphore(2)
    private val poolLock = Any()
    private val trimEpochSeq = AtomicInteger(0)
    private val _trimEpoch = MutableStateFlow(0)
    val trimEpoch: StateFlow<Int> = _trimEpoch.asStateFlow()

    @Volatile
    private var rootManagerRef: RootManager? = null

    fun attachRootManager(manager: RootManager) {
        rootManagerRef = manager
    }

    private class PooledRegionDecoder(
        val key: String,
        val lastModified: Long,
        val length: Long,
        val decoder: BitmapRegionDecoder
    ) {
        val decodeLock = Any()
        var activeLeases: Int = 0
        var evicted: Boolean = false
        var recycled: Boolean = false
    }

    private val decoderPool = LinkedHashMap<String, PooledRegionDecoder>(MAX_POOLED_DECODERS + 2, 0.75f, true)

    fun clearPool() {
        val toRecycleNow = ArrayList<PooledRegionDecoder>(MAX_POOLED_DECODERS)
        synchronized(poolLock) {
            for (entry in decoderPool.values) {
                entry.evicted = true
                if (entry.activeLeases == 0 && !entry.recycled) {
                    entry.recycled = true
                    toRecycleNow.add(entry)
                }
            }
            decoderPool.clear()
        }
        for (entry in toRecycleNow) {
            runCatching { entry.decoder.recycle() }
        }
        _trimEpoch.value = trimEpochSeq.incrementAndGet()
    }

    private fun resolveHeapSafeSampleSize(
        regionWidth: Int,
        regionHeight: Int,
        baseSampleSize: Int,
        bytesPerPixel: Int
    ): Int {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val avail = (rt.maxMemory() - used).coerceAtLeast(0L)
        val budget = (avail / 5L).coerceAtLeast(4L * 1024L * 1024L)
        var s = baseSampleSize.coerceAtLeast(1)
        while (s < 16) {
            val estW = (regionWidth / s).coerceAtLeast(1).toLong()
            val estH = (regionHeight / s).coerceAtLeast(1).toLong()
            val estBytes = estW * estH * bytesPerPixel.toLong()
            if (estBytes <= budget) break
            s *= 2
        }
        return s
    }

    private fun decodeRegionWithGuardAndRetry(
        pooled: PooledRegionDecoder,
        rect: Rect,
        baseSampleSize: Int,
        hasAlpha: Boolean
    ): Pair<Bitmap, Int>? {
        val preferredConfig = if (hasAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        val preferredBpp = if (preferredConfig == Bitmap.Config.ARGB_8888) 4 else 2
        val safeSample = resolveHeapSafeSampleSize(rect.width(), rect.height(), baseSampleSize, preferredBpp)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = safeSample
            inPreferredConfig = preferredConfig
        }
        var bmp = synchronized(pooled.decodeLock) {
            if (pooled.recycled) null else pooled.decoder.decodeRegion(rect, opts)
        }
        if (bmp != null) {
            return bmp to safeSample
        }
        if (preferredConfig == Bitmap.Config.RGB_565) {
            val retrySample = resolveHeapSafeSampleSize(rect.width(), rect.height(), safeSample, 4)
            val retryOpts = BitmapFactory.Options().apply {
                inSampleSize = retrySample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            bmp = synchronized(pooled.decodeLock) {
                if (pooled.recycled) null else pooled.decoder.decodeRegion(rect, retryOpts)
            }
            if (bmp != null) {
                return bmp to retrySample
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun acquireDecoder(file: File): PooledRegionDecoder? {
        val path = file.absolutePath
        val mtime = file.lastModified()
        val len = file.length()
        if (len <= 0L) return null

        var staleToRecycle: PooledRegionDecoder? = null
        synchronized(poolLock) {
            val existing = decoderPool[path]
            if (existing != null) {
                if (existing.lastModified == mtime && existing.length == len && !existing.evicted && !existing.recycled) {
                    existing.activeLeases++
                    return existing
                }
                decoderPool.remove(path)
                existing.evicted = true
                if (existing.activeLeases == 0 && !existing.recycled) {
                    existing.recycled = true
                    staleToRecycle = existing
                }
            }
        }
        staleToRecycle?.let { runCatching { it.decoder.recycle() } }

        val freshDecoder = run {
            val rm = rootManagerRef
            val viaRootFd = if (rm != null && rm.isScmRightsFdActive()) {
                runCatching {
                    runBlocking { rm.openLocalFileDescriptorViaFuseBypass(file) }?.use { pfd ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            BitmapRegionDecoder.newInstance(pfd)
                        } else {
                            BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                        }
                    }
                }.getOrNull()
            } else {
                null
            }
            viaRootFd ?: runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(path)
                } else {
                    BitmapRegionDecoder.newInstance(path, false)
                }
            }.getOrNull()
        } ?: return null

        val created = PooledRegionDecoder(path, mtime, len, freshDecoder)
        val evictedIdle = ArrayList<PooledRegionDecoder>(2)
        var duplicateCreated: PooledRegionDecoder? = null
        val chosen: PooledRegionDecoder
        synchronized(poolLock) {
            val raced = decoderPool[path]
            if (raced != null && raced.lastModified == mtime && raced.length == len && !raced.evicted && !raced.recycled) {
                raced.activeLeases++
                duplicateCreated = created
                chosen = raced
            } else {
                if (raced != null) {
                    raced.evicted = true
                    if (raced.activeLeases == 0 && !raced.recycled) {
                        raced.recycled = true
                        evictedIdle.add(raced)
                    }
                }
                created.activeLeases = 1
                decoderPool[path] = created
                chosen = created
                while (decoderPool.size > MAX_POOLED_DECODERS) {
                    val iter = decoderPool.entries.iterator()
                    if (!iter.hasNext()) break
                    val eldest = iter.next().value
                    if (eldest === created) break
                    iter.remove()
                    eldest.evicted = true
                    if (eldest.activeLeases == 0 && !eldest.recycled) {
                        eldest.recycled = true
                        evictedIdle.add(eldest)
                    }
                }
            }
        }
        duplicateCreated?.let { runCatching { it.decoder.recycle() } }
        for (entry in evictedIdle) {
            runCatching { entry.decoder.recycle() }
        }
        return chosen
    }

    private fun releaseDecoder(entry: PooledRegionDecoder, invalidateOnError: Boolean = false) {
        var shouldRecycle = false
        synchronized(poolLock) {
            if (invalidateOnError) {
                if (decoderPool[entry.key] === entry) {
                    decoderPool.remove(entry.key)
                }
                entry.evicted = true
            }
            entry.activeLeases = (entry.activeLeases - 1).coerceAtLeast(0)
            if (entry.evicted && entry.activeLeases == 0 && !entry.recycled) {
                entry.recycled = true
                shouldRecycle = true
            }
        }
        if (shouldRecycle) {
            runCatching { entry.decoder.recycle() }
        }
    }

    suspend fun inspectPlan(
        localPath: String?,
        diskCacheKey: String,
        imageLoader: ImageLoader,
        zoomedDeep: Boolean = false,
        cacheDir: File? = null
    ): TallStripPlan? = withContext(Dispatchers.IO) {
        val archiveCandidate = localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: diskCacheKey.takeIf { ArchivePageUri.isArchiveUri(it) }
        if (archiveCandidate != null) {
            val parsed = ArchivePageUri.parse(archiveCandidate)
            if (parsed is ParsedArchiveUri.PdfPageRef || cacheDir == null) {
                return@withContext null
            }
            val tempFile = ArchiveDocumentEngine.materializeTempPageFile(cacheDir, archiveCandidate)
                ?: return@withContext null
            return@withContext inspectFileForPlan(
                file = tempFile,
                localFilePath = tempFile.absolutePath,
                diskCacheKey = diskCacheKey,
                zoomedDeep = zoomedDeep
            )
        }
        val localFile = localPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        if (localFile != null) {
            return@withContext inspectFileForPlan(
                file = localFile,
                localFilePath = localFile.absolutePath,
                diskCacheKey = diskCacheKey,
                zoomedDeep = zoomedDeep
            )
        }
        if (diskCacheKey.isBlank()) return@withContext null
        val snapshot = runCatching { imageLoader.diskCache?.openSnapshot(diskCacheKey) }.getOrNull()
            ?: return@withContext null
        snapshot.use { snap ->
            val cachedFile = snap.data.toFile()
            if (cachedFile.isFile && cachedFile.length() > 0L) {
                inspectFileForPlan(
                    file = cachedFile,
                    localFilePath = null,
                    diskCacheKey = diskCacheKey,
                    zoomedDeep = zoomedDeep
                )
            } else {
                null
            }
        }
    }

    private fun inspectFileForPlan(
        file: File,
        localFilePath: String?,
        diskCacheKey: String,
        zoomedDeep: Boolean
    ): TallStripPlan? {
        val probed = ImageHeaderProber.probeFile(file, verifyTail = false)
        if (probed != null) {
            if (probed.isAnimated || probed.format == ProbedImageFormat.GIF) {
                return null
            }
            if (probed.hasValidDimensions) {
                if (!TallStripTilingPolicy.shouldTile(probed.width, probed.height, zoomedDeep)) {
                    return null
                }
                val maxWidth = if (zoomedDeep) 3072 else TallStripTilingPolicy.MAX_TILE_WIDTH_PX
                return TallStripPlan(
                    sourceWidth = probed.width,
                    sourceHeight = probed.height,
                    hasAlpha = probed.hasAlpha,
                    isAnimated = false,
                    localFilePath = localFilePath,
                    diskCacheKey = diskCacheKey,
                    sampleSize = TallStripTilingPolicy.computeSampleSize(probed.width, maxWidth),
                    slices = TallStripTilingPolicy.computeTileSlices(probed.width, probed.height)
                )
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (!TallStripTilingPolicy.shouldTile(w, h, zoomedDeep)) return null
        val mime = bounds.outMimeType.orEmpty()
        if (mime.equals("image/gif", ignoreCase = true)) return null
        val likelyHasAlpha = mime.equals("image/png", ignoreCase = true) ||
            mime.equals("image/webp", ignoreCase = true)
        val maxWidth = if (zoomedDeep) 3072 else TallStripTilingPolicy.MAX_TILE_WIDTH_PX
        return TallStripPlan(
            sourceWidth = w,
            sourceHeight = h,
            hasAlpha = likelyHasAlpha,
            isAnimated = false,
            localFilePath = localFilePath,
            diskCacheKey = diskCacheKey,
            sampleSize = TallStripTilingPolicy.computeSampleSize(w, maxWidth),
            slices = TallStripTilingPolicy.computeTileSlices(w, h)
        )
    }

    suspend fun decodeSliceBatch(
        plan: TallStripPlan,
        requestedIndices: List<Int>,
        imageLoader: ImageLoader,
        isTransformPaused: () -> Boolean,
        isCancelled: () -> Boolean,
        cacheDir: File? = null
    ): Map<Int, ImageBitmap> {
        if (requestedIndices.isEmpty() || isCancelled()) return emptyMap()
        var pauseSpins = 0
        while (isTransformPaused() && !isCancelled() && pauseSpins < 45) {
            delay(24L)
            pauseSpins++
        }
        if (isCancelled()) return emptyMap()

        return decodeSemaphore.withPermit {
            if (isCancelled()) return@withPermit emptyMap()
            withContext(Dispatchers.IO) {
                val rm = rootManagerRef
                val boostedTid = if (rm != null && rm.isIoprioActive()) {
                    val tid = Process.myTid()
                    com.kana.meta.core.util.runSuspendCatching {
                        rm.applyThreadIoPriority(tid, highPriority = true)
                    }
                    tid
                } else {
                    0
                }
                try {
                    var localFile = plan.localFilePath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                    if (localFile == null && cacheDir != null && ArchivePageUri.isArchiveUri(plan.diskCacheKey)) {
                        localFile = ArchiveDocumentEngine.materializeTempPageFile(cacheDir, plan.diskCacheKey)
                            ?.takeIf { it.isFile && it.length() > 0L }
                    }
                    if (localFile != null) {
                        decodeFromResolvedFile(localFile, plan, requestedIndices, isTransformPaused, isCancelled)
                    } else {
                        val snapshot = runCatching {
                            imageLoader.diskCache?.openSnapshot(plan.diskCacheKey)
                        }.getOrNull() ?: return@withContext emptyMap()
                        snapshot.use { snap ->
                            val cachedFile = snap.data.toFile()
                            if (cachedFile.isFile && cachedFile.length() > 0L) {
                                decodeFromResolvedFile(cachedFile, plan, requestedIndices, isTransformPaused, isCancelled)
                            } else {
                                emptyMap()
                            }
                        }
                    }
                } finally {
                    if (boostedTid > 0 && rm != null) {
                        com.kana.meta.core.util.runSuspendCatching {
                            rm.restoreThreadIoPriority(boostedTid)
                        }
                    }
                }
            }
        }
    }

    suspend fun inspectPagedZoomSource(
        localPath: String?,
        diskCacheKey: String,
        imageLoader: ImageLoader,
        cacheDir: File? = null
    ): PagedZoomSource? = withContext(Dispatchers.IO) {
        val archiveCandidate = localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: diskCacheKey.takeIf { ArchivePageUri.isArchiveUri(it) }
        if (archiveCandidate != null) {
            val parsed = ArchivePageUri.parse(archiveCandidate)
            if (parsed is ParsedArchiveUri.PdfPageRef || cacheDir == null) {
                return@withContext null
            }
            val tempFile = ArchiveDocumentEngine.materializeTempPageFile(cacheDir, archiveCandidate)
                ?: return@withContext null
            return@withContext inspectFileForPagedZoom(
                file = tempFile,
                localFilePath = tempFile.absolutePath,
                diskCacheKey = diskCacheKey
            )
        }
        val localFile = localPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        if (localFile != null) {
            return@withContext inspectFileForPagedZoom(
                file = localFile,
                localFilePath = localFile.absolutePath,
                diskCacheKey = diskCacheKey
            )
        }
        if (diskCacheKey.isBlank()) return@withContext null
        val snapshot = runCatching { imageLoader.diskCache?.openSnapshot(diskCacheKey) }.getOrNull()
            ?: return@withContext null
        snapshot.use { snap ->
            val cachedFile = snap.data.toFile()
            if (cachedFile.isFile && cachedFile.length() > 0L) {
                inspectFileForPagedZoom(
                    file = cachedFile,
                    localFilePath = null,
                    diskCacheKey = diskCacheKey
                )
            } else {
                null
            }
        }
    }

    private fun inspectFileForPagedZoom(
        file: File,
        localFilePath: String?,
        diskCacheKey: String
    ): PagedZoomSource? {
        val probed = ImageHeaderProber.probeFile(file, verifyTail = false)
        if (probed != null) {
            if (probed.isAnimated || probed.format == ProbedImageFormat.GIF) {
                return null
            }
            if (probed.hasValidDimensions && probed.width >= 64 && probed.height >= 64) {
                return PagedZoomSource(
                    sourceWidth = probed.width,
                    sourceHeight = probed.height,
                    hasAlpha = probed.hasAlpha,
                    localFilePath = localFilePath,
                    diskCacheKey = diskCacheKey
                )
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w < 64 || h < 64) return null
        val mime = bounds.outMimeType.orEmpty()
        if (mime.equals("image/gif", ignoreCase = true)) return null
        val likelyHasAlpha = mime.equals("image/png", ignoreCase = true) ||
            mime.equals("image/webp", ignoreCase = true)
        return PagedZoomSource(
            sourceWidth = w,
            sourceHeight = h,
            hasAlpha = likelyHasAlpha,
            localFilePath = localFilePath,
            diskCacheKey = diskCacheKey
        )
    }

    suspend fun decodePagedViewportRegion(
        source: PagedZoomSource,
        srcLeft: Int,
        srcTop: Int,
        srcRight: Int,
        srcBottom: Int,
        sampleSize: Int,
        imageLoader: ImageLoader,
        isTransformPaused: () -> Boolean,
        isCancelled: () -> Boolean,
        cacheDir: File? = null
    ): DecodedPagedTile? {
        if (isCancelled()) return null
        var pauseSpins = 0
        while (isTransformPaused() && !isCancelled() && pauseSpins < 45) {
            delay(24L)
            pauseSpins++
        }
        if (isCancelled()) return null

        val l = srcLeft.coerceIn(0, (source.sourceWidth - 1).coerceAtLeast(0))
        val t = srcTop.coerceIn(0, (source.sourceHeight - 1).coerceAtLeast(0))
        val r = srcRight.coerceIn(l + 1, source.sourceWidth)
        val b = srcBottom.coerceIn(t + 1, source.sourceHeight)
        if (r <= l || b <= t) return null

        return decodeSemaphore.withPermit {
            if (isCancelled() || isTransformPaused()) return@withPermit null
            withContext(Dispatchers.IO) {
                val rm = rootManagerRef
                val boostedTid = if (rm != null && rm.isIoprioActive()) {
                    val tid = Process.myTid()
                    com.kana.meta.core.util.runSuspendCatching {
                        rm.applyThreadIoPriority(tid, highPriority = true)
                    }
                    tid
                } else {
                    0
                }
                try {
                    var localFile = source.localFilePath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                    if (localFile == null && cacheDir != null && ArchivePageUri.isArchiveUri(source.diskCacheKey)) {
                        localFile = ArchiveDocumentEngine.materializeTempPageFile(cacheDir, source.diskCacheKey)
                            ?.takeIf { it.isFile && it.length() > 0L }
                    }
                    if (localFile != null) {
                        decodeSingleRegionFromFile(localFile, source, l, t, r, b, sampleSize, isCancelled)
                    } else {
                        val snapshot = runCatching {
                            imageLoader.diskCache?.openSnapshot(source.diskCacheKey)
                        }.getOrNull() ?: return@withContext null
                        snapshot.use { snap ->
                            val cachedFile = snap.data.toFile()
                            if (cachedFile.isFile && cachedFile.length() > 0L) {
                                decodeSingleRegionFromFile(cachedFile, source, l, t, r, b, sampleSize, isCancelled)
                            } else {
                                null
                            }
                        }
                    }
                } finally {
                    if (boostedTid > 0 && rm != null) {
                        com.kana.meta.core.util.runSuspendCatching {
                            rm.restoreThreadIoPriority(boostedTid)
                        }
                    }
                }
            }
        }
    }

    private fun decodeSingleRegionFromFile(
        file: File,
        source: PagedZoomSource,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
        sampleSize: Int,
        isCancelled: () -> Boolean
    ): DecodedPagedTile? {
        if (isCancelled()) return null
        val pooled = acquireDecoder(file) ?: return null
        var failed = false
        try {
            val rect = Rect(l, t, r, b)
            val decoded = decodeRegionWithGuardAndRetry(pooled, rect, sampleSize, source.hasAlpha)
                ?: return null
            val (bmp, effectiveSample) = decoded
            if (isCancelled()) {
                if (!bmp.isRecycled) bmp.recycle()
                return null
            }
            return DecodedPagedTile(
                bitmap = bmp.asImageBitmap(),
                srcLeft = l,
                srcTop = t,
                srcRight = r,
                srcBottom = b,
                srcWidth = source.sourceWidth,
                srcHeight = source.sourceHeight,
                sampleSize = effectiveSample
            )
        } catch (_: Throwable) {
            failed = true
            return null
        } finally {
            releaseDecoder(pooled, invalidateOnError = failed)
        }
    }

    private fun decodeFromResolvedFile(
        file: File,
        plan: TallStripPlan,
        requestedIndices: List<Int>,
        isTransformPaused: () -> Boolean,
        isCancelled: () -> Boolean
    ): Map<Int, ImageBitmap> {
        if (isCancelled()) return emptyMap()
        val pooled = acquireDecoder(file) ?: return emptyMap()

        val out = LinkedHashMap<Int, ImageBitmap>(requestedIndices.size)
        val rawWorkerPairs = ArrayList<Pair<Int, Bitmap>>(requestedIndices.size)
        var failed = false
        try {
            for (sliceIdx in requestedIndices) {
                if (isCancelled() || isTransformPaused()) break
                if (sliceIdx !in plan.slices.indices) continue
                val slice = plan.slices[sliceIdx]
                val rect = Rect(slice.left, slice.top, slice.right, slice.bottom)
                val decoded = decodeRegionWithGuardAndRetry(pooled, rect, plan.sampleSize, plan.hasAlpha)
                    ?: continue
                val bmp = decoded.first
                if (isCancelled()) {
                    if (!bmp.isRecycled) bmp.recycle()
                    break
                }
                rawWorkerPairs.add(sliceIdx to bmp)
            }
            if (isCancelled()) {
                for ((_, bmp) in rawWorkerPairs) {
                    if (!bmp.isRecycled) bmp.recycle()
                }
                return emptyMap()
            }
            for ((sliceIdx, bmp) in rawWorkerPairs) {
                out[sliceIdx] = bmp.asImageBitmap()
            }
            return out
        } catch (_: Throwable) {
            failed = true
            for ((_, bmp) in rawWorkerPairs) {
                if (!bmp.isRecycled) bmp.recycle()
            }
            return emptyMap()
        } finally {
            releaseDecoder(pooled, invalidateOnError = failed)
        }
    }
}

@Immutable
data class ResolvedReaderPageSource(
    val localFile: File?,
    val remoteUrl: String?,
    val diskCacheKey: String,
    val archiveUri: String? = null
) {
    val isLocalFile: Boolean
        get() = localFile != null || !archiveUri.isNullOrBlank()
}

object ReaderPageSourceResolver {
    fun resolve(
        galleryId: Int,
        page: Page,
        dataUsageType: DataUsageType = DataUsageType.FULL,
        localLibraryIndex: LocalLibraryIndex? = null
    ): ResolvedReaderPageSource {
        val indexedArchiveUri = if (galleryId > 0) {
            localLibraryIndex?.getRecord(galleryId)?.archivePageUrisByNumber?.get(page.index + 1)
        } else {
            null
        }
        if (!indexedArchiveUri.isNullOrBlank() && ArchivePageUri.isArchiveUri(indexedArchiveUri)) {
            return ResolvedReaderPageSource(
                localFile = null,
                remoteUrl = null,
                diskCacheKey = indexedArchiveUri,
                archiveUri = indexedArchiveUri
            )
        }
        val indexedFile = localLibraryIndex?.getPageFileNoStat(galleryId, page.index + 1)
        if (indexedFile != null) {
            return ResolvedReaderPageSource(
                localFile = indexedFile,
                remoteUrl = null,
                diskCacheKey = indexedFile.absolutePath
            )
        }
        val embeddedPath = page.localPath?.takeIf { it.isNotBlank() }
        if (embeddedPath != null) {
            if (ArchivePageUri.isArchiveUri(embeddedPath)) {
                return ResolvedReaderPageSource(
                    localFile = null,
                    remoteUrl = null,
                    diskCacheKey = embeddedPath,
                    archiveUri = embeddedPath
                )
            }
            val embeddedFile = File(embeddedPath)
            if (embeddedFile.isFile && embeddedFile.length() > 0L) {
                return ResolvedReaderPageSource(
                    localFile = embeddedFile,
                    remoteUrl = null,
                    diskCacheKey = embeddedFile.absolutePath
                )
            }
        }
        if (ArchivePageUri.isArchiveUri(page.imageUrl)) {
            return ResolvedReaderPageSource(
                localFile = null,
                remoteUrl = null,
                diskCacheKey = page.imageUrl,
                archiveUri = page.imageUrl
            )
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
        if (resolvedLocalFile != null) {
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
        resolvedLocalFile: File? = null,
        resolvedArchiveUri: String? = null
    ): ImageRequest {
        val archiveUri = resolvedArchiveUri?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
        val localFile = if (archiveUri != null) {
            null
        } else {
            resolvedLocalFile
                ?: page.localPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        }
        val isLocal = localFile != null || archiveUri != null
        val data: Any = localFile
            ?: archiveUri
            ?: overrideUrl?.takeIf { it.isNotBlank() }
            ?: page.imageUrl
        val key = archiveUri ?: cacheKeyFor(galleryId, page, overrideUrl, localFile)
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
