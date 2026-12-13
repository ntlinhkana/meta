package com.kana.meta.platform

import androidx.compose.ui.graphics.ImageBitmap
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.kana.meta.data.cache.NoOpDiskOnlyDecoder
import io.ktor.client.HttpClient
import okio.Path

expect object PlatformCoilSupport {
    fun platformContext(): PlatformContext
    fun recommendedMemoryCacheBytes(): Long
}

object MetaImageLoaderFactory {
    fun build(
        imageHttpClient: HttpClient,
        cacheRoot: Path = PlatformPaths.cacheDir
    ): ImageLoader {
        val ctx = PlatformCoilSupport.platformContext()
        val memBytes = PlatformCoilSupport.recommendedMemoryCacheBytes()
        return ImageLoader.Builder(ctx)
            .components {
                add(NoOpDiskOnlyDecoder.Factory())
                add(KtorNetworkFetcherFactory(httpClient = { imageHttpClient }))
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
}

expect object PlatformNotifications {
    fun ensurePermissionAndChannels()
    fun post(id: String, title: String, body: String)
    fun cancel(id: String)
}

expect object PlatformBackgroundTask {
    fun begin(name: String): Long
    fun end(token: Long)
}

expect object PlatformPdfExporter {
    fun exportImagesToPdf(imagePaths: List<Path>, outputPdfPath: Path): Boolean
}

expect object PlatformPhotosAndShare {
    suspend fun saveImageToPhotos(bytes: ByteArray, fileName: String): Pair<Boolean, String>
    fun shareFile(path: Path, title: String)
    fun shareText(text: String)
    fun openExternalUrl(url: String): Boolean
    fun copyToClipboard(text: String)
    fun presentBackupExportPicker(sourcePath: Path, onFinished: (Boolean, String) -> Unit)
    fun presentBackupImportPicker(onPickedPath: (Path?) -> Unit)
}

expect object PlatformTallStripDecoder {
    fun decodeTallStrip(path: Path): DecodedPlatformStrip?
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
}
