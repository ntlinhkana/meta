package com.kana.meta.platform

import androidx.compose.ui.graphics.ImageBitmap
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.kana.meta.data.archive.ArchiveCoilFetcherFactory
import com.kana.meta.data.cache.ImageCacheTtlIndex
import com.kana.meta.data.cache.ManagedCoilDiskCache
import com.kana.meta.data.cache.NoOpDiskOnlyDecoder
import com.kana.meta.data.prefs.MaxImageCacheSizeOption
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import okio.FileSystem
import okio.Path
import okio.use

object PlatformCoilMemoryPolicy {
    private const val MIB: Long = 1024L * 1024L
    private const val GIB: Long = 1024L * MIB

    fun recommendedMemoryCacheBytes(physicalBytes: Long): Long = when {
        physicalBytes <= 2L * GIB -> 32L * MIB
        physicalBytes <= 3L * GIB -> 56L * MIB
        physicalBytes <= 4L * GIB -> 96L * MIB
        physicalBytes <= 6L * GIB -> 144L * MIB
        else -> 192L * MIB
    }

    fun recommendedDecoderParallelism(physicalBytes: Long): Int =
        if (physicalBytes in 1L..(3L * GIB)) 2 else 3

    fun recommendedTier1PreloadAhead(physicalBytes: Long): Int =
        if (physicalBytes in 1L..(3L * GIB)) 4 else 8
}

expect object PlatformCoilSupport {
    fun platformContext(): PlatformContext
    fun recommendedMemoryCacheBytes(): Long
    fun recommendedDecoderParallelism(): Int
    fun recommendedTier1PreloadAhead(): Int
}

data class BuiltImageLoader(
    val imageLoader: ImageLoader,
    val managedDiskCache: ManagedCoilDiskCache
)

object MetaImageLoaderFactory {
    fun build(
        imageHttpClient: HttpClient,
        cacheRoot: Path = PlatformPaths.cacheDir
    ): ImageLoader = build(
        imageHttpClientProvider = { imageHttpClient },
        cacheRoot = cacheRoot
    )

    fun build(
        imageHttpClientProvider: () -> HttpClient,
        cacheRoot: Path = PlatformPaths.cacheDir
    ): ImageLoader {
        val ctx = PlatformCoilSupport.platformContext()
        val memBytes = PlatformCoilSupport.recommendedMemoryCacheBytes()
        return ImageLoader.Builder(ctx)
            .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(8))
            .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(PlatformCoilSupport.recommendedDecoderParallelism()))
            .components {
                add(NoOpDiskOnlyDecoder.Factory())
                add(ArchiveCoilFetcherFactory(cacheDir = cacheRoot))
                add(KtorNetworkFetcherFactory(httpClient = imageHttpClientProvider))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(memBytes)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheRoot / "coil_image_cache")
                    .maxSizeBytes(512L * 1024L * 1024L)
                    .build()
            }
            .build()
    }

    fun buildWithManagedDiskCache(
        imageHttpClientProvider: () -> HttpClient,
        cacheRoot: Path = PlatformPaths.cacheDir,
        indexPath: Path = PlatformPaths.appSupportDir / ImageCacheTtlIndex.FILE_NAME,
        ioScope: CoroutineScope,
        maxSizeBytesProvider: () -> Long = { 640L * 1024L * 1024L }
    ): BuiltImageLoader {
        val ctx = PlatformCoilSupport.platformContext()
        val memBytes = PlatformCoilSupport.recommendedMemoryCacheBytes()
        val coilCacheDir = cacheRoot / "coil_image_cache"
        val rawDiskCache = DiskCache.Builder()
            .directory(coilCacheDir)
            .maxSizeBytes(maxOf(MaxImageCacheSizeOption.GB_1.maxBytes, maxSizeBytesProvider().coerceAtLeast(1L)))
            .build()
        val ttlIndex = ImageCacheTtlIndex(
            indexPath = indexPath,
            coilCacheDir = coilCacheDir,
            ioScope = ioScope
        )
        ttlIndex.loadFromDiskSync()
        val managedDiskCache = ManagedCoilDiskCache(
            delegate = rawDiskCache,
            ttlIndex = ttlIndex,
            maxSizeBytesProvider = maxSizeBytesProvider,
            trimScope = ioScope
        )
        val loader = ImageLoader.Builder(ctx)
            .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(8))
            .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(PlatformCoilSupport.recommendedDecoderParallelism()))
            .components {
                add(NoOpDiskOnlyDecoder.Factory())
                add(ArchiveCoilFetcherFactory(cacheDir = cacheRoot))
                add(KtorNetworkFetcherFactory(httpClient = imageHttpClientProvider))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(memBytes)
                    .build()
            }
            .diskCache { managedDiskCache }
            .build()
        return BuiltImageLoader(
            imageLoader = loader,
            managedDiskCache = managedDiskCache
        )
    }
}

expect object PlatformNotifications {
    fun setDisguiseModeActive(enabled: Boolean)
    fun ensurePermissionAndChannels()
    fun post(id: String, title: String, body: String)
    fun cancel(id: String)
}

expect object PlatformBackgroundTask {
    fun begin(name: String, onExpire: (() -> Unit)? = null): Long
    fun end(token: Long)
}

expect object PlatformPdfExporter {
    fun exportImagesToPdf(imagePaths: List<Path>, outputPdfPath: Path): Boolean
    fun exportPagesToPdf(pageRefs: List<String>, outputPdfPath: Path): Boolean
}

expect object PlatformPhotosAndShare {
    suspend fun saveImageToPhotos(bytes: ByteArray, fileName: String): Pair<Boolean, String>
    fun shareFile(path: Path, title: String)
    fun shareFiles(paths: List<Path>, title: String)
    fun shareText(text: String)
    fun openExternalUrl(url: String): Boolean
    fun openExternalUrlWithFallback(urls: List<String>): Boolean
    fun copyToClipboard(text: String)
    suspend fun readClipboardText(maxChars: Int = 2048): String?
    fun presentBackupExportPicker(sourcePath: Path, onFinished: (Boolean, String) -> Unit)
    fun presentBackupImportPicker(onPickedPath: (Path?) -> Unit)
}

data class TileSliceRequest(
    val index: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class DecodedPlatformRegion(
    val bitmap: ImageBitmap,
    val effectiveSampleSize: Int
)

expect object PlatformTallStripDecoder {
    fun decodeTallStrip(path: Path): DecodedPlatformStrip?
    fun clearPool()
    fun probeDimensions(path: Path): Pair<Int, Int>?
    fun decodeRegionBatch(
        path: Path,
        slices: List<TileSliceRequest>,
        sampleSize: Int,
        hasAlpha: Boolean,
        shouldAbort: () -> Boolean = { false }
    ): Map<Int, ImageBitmap>
    fun decodeSingleRegion(
        path: Path,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        sampleSize: Int,
        hasAlpha: Boolean
    ): DecodedPlatformRegion?
}

data class DecodedPlatformStrip(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val tiles: List<ImageBitmap>
)

object ImageHeaderVerifier {
    fun verifyBytes(bytes: ByteArray, ext: String): Boolean {
        if (bytes.size < 32) return false
        return when (ext.lowercase()) {
            "jpg", "jpeg" -> {
                val soi = (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8
                if (!soi) return false
                var end = bytes.size - 1
                while (end > 2 && bytes[end].toInt() == 0) end--
                (bytes[end - 1].toInt() and 0xFF) == 0xFF && (bytes[end].toInt() and 0xFF) == 0xD9
            }
            "png" -> (bytes[0].toInt() and 0xFF) == 0x89 &&
                bytes[1].toInt() == 0x50 &&
                bytes[2].toInt() == 0x4E &&
                bytes[3].toInt() == 0x47
            "gif" -> bytes[0].toInt() == 0x47 &&
                bytes[1].toInt() == 0x49 &&
                bytes[2].toInt() == 0x46 &&
                bytes[3].toInt() == 0x38
            "webp" -> bytes[0].toInt() == 0x52 &&
                bytes[1].toInt() == 0x49 &&
                bytes[2].toInt() == 0x46 &&
                bytes[3].toInt() == 0x46 &&
                bytes[8].toInt() == 0x57 &&
                bytes[9].toInt() == 0x45 &&
                bytes[10].toInt() == 0x42 &&
                bytes[11].toInt() == 0x50
            else -> true
        }
    }

    fun verifyFile(fs: FileSystem, path: Path, ext: String): Boolean {
        return runCatching {
            fs.openReadOnly(path).use { handle ->
                val size = handle.size()
                if (size < 32L) return false
                val header = ByteArray(16)
                val headerRead = readFully(handle, 0L, header, 16)
                if (headerRead < 12) return false
                when (ext.lowercase()) {
                    "jpg", "jpeg" -> {
                        val soi = (header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xFF) == 0xD8
                        if (!soi) return false
                        val tailLen = minOf(size, 64L).toInt()
                        val tail = ByteArray(tailLen)
                        val tailRead = readFully(handle, size - tailLen.toLong(), tail, tailLen)
                        if (tailRead < 2) return false
                        var end = tailRead - 1
                        while (end > 1 && tail[end].toInt() == 0) end--
                        end >= 1 &&
                            (tail[end - 1].toInt() and 0xFF) == 0xFF &&
                            (tail[end].toInt() and 0xFF) == 0xD9
                    }
                    "png" -> (header[0].toInt() and 0xFF) == 0x89 &&
                        header[1].toInt() == 0x50 &&
                        header[2].toInt() == 0x4E &&
                        header[3].toInt() == 0x47
                    "gif" -> header[0].toInt() == 0x47 &&
                        header[1].toInt() == 0x49 &&
                        header[2].toInt() == 0x46 &&
                        header[3].toInt() == 0x38
                    "webp" -> header[0].toInt() == 0x52 &&
                        header[1].toInt() == 0x49 &&
                        header[2].toInt() == 0x46 &&
                        header[3].toInt() == 0x46 &&
                        header[8].toInt() == 0x57 &&
                        header[9].toInt() == 0x45 &&
                        header[10].toInt() == 0x42 &&
                        header[11].toInt() == 0x50
                    else -> true
                }
            }
        }.getOrDefault(false)
    }

    private fun readFully(handle: okio.FileHandle, offset: Long, dst: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = handle.read(offset + total.toLong(), dst, total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }
}

class RgbaProxyBitmap(
    val width: Int,
    val height: Int,
    val rgbaBytes: ByteArray
)

expect object PlatformProxyDecoder {
    fun decodeFileProxyRgba(path: Path, maxDimPx: Int = 256): RgbaProxyBitmap?
    fun decodeBytesProxyRgba(bytes: ByteArray, maxDimPx: Int = 256): RgbaProxyBitmap?
}
