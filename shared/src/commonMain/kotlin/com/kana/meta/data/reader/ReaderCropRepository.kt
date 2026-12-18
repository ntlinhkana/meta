package com.kana.meta.data.reader

import coil3.ImageLoader
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.archive.PooledZipArchiveReader
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPdfEngine
import com.kana.meta.platform.PlatformProxyDecoder
import com.kana.meta.platform.RgbaProxyBitmap
import com.kana.meta.platform.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

class ReaderCropRepository(
    private val imageLoaderProvider: () -> ImageLoader,
    private val fs: FileSystem = PlatformFs.fileSystem
) {
    private val cacheLock = PlatformLock()
    private val rawCropCache = LinkedHashMap<String, PageCropMetrics>(256)
    private val decodePermits = Semaphore(2)

    fun peekCachedRaw(cacheKey: String): PageCropMetrics? {
        if (cacheKey.isEmpty()) return null
        return cacheLock.withLock {
            val hit = rawCropCache.remove(cacheKey) ?: return@withLock null
            rawCropCache[cacheKey] = hit
            hit
        }
    }

    fun clearCache() {
        cacheLock.withLock {
            rawCropCache.clear()
        }
    }

    suspend fun analyzePageSource(
        localFile: Path?,
        diskCacheKey: String,
        cacheDir: Path = PlatformPaths.cacheDir
    ): PageCropMetrics {
        val canonicalKey = localFile?.toString()?.takeIf { it.isNotEmpty() } ?: diskCacheKey
        if (canonicalKey.isEmpty()) return PageCropMetrics.IDENTITY
        peekCachedRaw(canonicalKey)?.let { return it }

        return decodePermits.withPermit {
            peekCachedRaw(canonicalKey)?.let { return@withPermit it }
            val computed = withContext(Dispatchers.IO) {
                val hasLocal = localFile != null && runCatching {
                    val meta = fs.metadataOrNull(localFile)
                    meta?.isRegularFile == true && (meta.size ?: 0L) > 0L
                }.getOrDefault(false)

                if (hasLocal && localFile != null) {
                    analyzeImageFile(localFile)
                } else if (ArchivePageUri.isArchiveUri(diskCacheKey)) {
                    analyzeArchiveUriInMemory(diskCacheKey, cacheDir)
                } else if (diskCacheKey.isNotEmpty()) {
                    val snapshot = runCatching {
                        imageLoaderProvider().diskCache?.openSnapshot(diskCacheKey)
                    }.getOrNull()
                    if (snapshot != null) {
                        snapshot.use { snap ->
                            val cachedPath = snap.data
                            val ok = runCatching {
                                val meta = fs.metadataOrNull(cachedPath)
                                meta?.isRegularFile == true && (meta.size ?: 0L) > 0L
                            }.getOrDefault(false)
                            if (ok) analyzeImageFile(cachedPath) else null
                        }
                    } else {
                        null
                    }
                } else {
                    null
                }
            } ?: return@withPermit PageCropMetrics.IDENTITY

            cacheLock.withLock {
                rawCropCache.remove(canonicalKey)
                rawCropCache[canonicalKey] = computed
                while (rawCropCache.size > MAX_CACHED_PAGES) {
                    val eldest = rawCropCache.keys.firstOrNull() ?: break
                    rawCropCache.remove(eldest)
                }
            }
            computed
        }
    }

    fun stabilizeForPage(
        pageIndex: Int,
        rawByPageIndex: Map<Int, PageCropMetrics>,
        stabilizeVertical: Boolean = true
    ): PageCropMetrics {
        val raw = rawByPageIndex[pageIndex] ?: return PageCropMetrics.IDENTITY
        if (raw.isWideSpread || !raw.isCropped) return raw
        val windowWidths = FloatArray(5)
        val windowHeights = FloatArray(5)
        var count = 0
        for (idx in (pageIndex - 2)..(pageIndex + 2)) {
            val neighbor = rawByPageIndex[idx] ?: continue
            if (!neighbor.isWideSpread) {
                windowWidths[count] = neighbor.widthFrac
                windowHeights[count] = neighbor.heightFrac
                count++
            }
        }
        if (count < 3) return raw
        sortFloatPrefix(windowWidths, count)
        val medianWidth = windowWidths[count / 2]
        var stabilized = raw.withMinimumHorizontalSpan(medianWidth)
        if (stabilizeVertical) {
            sortFloatPrefix(windowHeights, count)
            val medianHeight = windowHeights[count / 2]
            stabilized = stabilized.withMinimumVerticalSpan(medianHeight)
        }
        return stabilized
    }

    private fun sortFloatPrefix(arr: FloatArray, count: Int) {
        for (i in 1 until count) {
            val v = arr[i]
            var j = i - 1
            while (j >= 0 && arr[j] > v) {
                arr[j + 1] = arr[j]
                j--
            }
            arr[j + 1] = v
        }
    }

    private suspend fun analyzeArchiveUriInMemory(
        archiveUri: String,
        cacheDir: Path
    ): PageCropMetrics? {
        val parsed = ArchivePageUri.parse(archiveUri) ?: return null
        val archivePath = parsed.filePath.toPath()
        val isRegular = runCatching { fs.metadataOrNull(archivePath)?.isRegularFile == true }.getOrDefault(false)
        if (!isRegular) return null

        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val (res, found) = PooledZipArchiveReader.readEntryBounded(
                    archivePath = archivePath,
                    entryName = parsed.entryName,
                    maxInMemoryBytes = MAX_IN_MEMORY_ZIP_PROXY_BYTES,
                    fs = fs
                )
                val bytes = res.bytes
                if (found && !res.exceededLimit && bytes != null && bytes.isNotEmpty()) {
                    val proxy = PlatformProxyDecoder.decodeBytesProxyRgba(bytes, PROXY_TARGET_MAX_DIM)
                        ?: return null
                    analyzeProxy(proxy)
                } else {
                    val tempFile = ArchiveDocumentEngine.materializeTempPageFile(
                        cacheDir = cacheDir,
                        rawUri = archiveUri,
                        fs = fs
                    )
                    if (tempFile != null && runCatching { fs.metadataOrNull(tempFile)?.isRegularFile == true }.getOrDefault(false)) {
                        analyzeImageFile(tempFile)
                    } else {
                        null
                    }
                }
            }
            is ParsedArchiveUri.PdfPageRef -> {
                val frame = PlatformPdfEngine.renderPageRgba(
                    pdfPath = archivePath,
                    pageZeroBased = parsed.pageZeroBased,
                    maxWidthPx = PROXY_TARGET_MAX_DIM,
                    maxHeightPx = 384
                ) ?: return null
                SmartBorderCropAnalyzer.analyzeRgba8888(
                    pixels = frame.rgbaBytes,
                    width = frame.width,
                    height = frame.height
                )
            }
        }
    }

    private fun analyzeImageFile(path: Path): PageCropMetrics? {
        val proxy = PlatformProxyDecoder.decodeFileProxyRgba(path, PROXY_TARGET_MAX_DIM) ?: return null
        return analyzeProxy(proxy)
    }

    private fun analyzeProxy(proxy: RgbaProxyBitmap): PageCropMetrics {
        return SmartBorderCropAnalyzer.analyzeRgba8888(
            pixels = proxy.rgbaBytes,
            width = proxy.width,
            height = proxy.height
        )
    }

    companion object {
        private const val MAX_CACHED_PAGES = 512
        private const val PROXY_TARGET_MAX_DIM = 256
        private const val MAX_IN_MEMORY_ZIP_PROXY_BYTES = 24L * 1024L * 1024L
    }
}
