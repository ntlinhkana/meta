package com.kana.meta.platform

import coil3.PlatformContext
import okio.Path
import java.io.File

actual object PlatformCoilSupport {
    actual fun platformContext(): PlatformContext = PlatformContext.INSTANCE

    actual fun recommendedMemoryCacheBytes(): Long = 128L * 1024L * 1024L
}

actual object PlatformNotifications {
    actual fun ensurePermissionAndChannels() {
    }

    actual fun post(id: String, title: String, body: String) {
    }

    actual fun cancel(id: String) {
    }
}

actual object PlatformBackgroundTask {
    actual fun begin(name: String): Long = 0L

    actual fun end(token: Long) {
    }
}

actual object PlatformPdfExporter {
    actual fun exportImagesToPdf(imagePaths: List<Path>, outputPdfPath: Path): Boolean {
        if (imagePaths.isEmpty()) return false
        val out = File(outputPdfPath.toString())
        out.parentFile?.mkdirs()
        out.writeBytes("%PDF-1.4\n%%EOF\n".encodeToByteArray())
        return true
    }
}

actual object PlatformPhotosAndShare {
    actual suspend fun saveImageToPhotos(bytes: ByteArray, fileName: String): Pair<Boolean, String> {
        return true to "Photos Library"
    }

    actual fun shareFile(path: Path, title: String) {
    }

    actual fun shareText(text: String) {
    }

    actual fun openExternalUrl(url: String): Boolean = url.isNotBlank()

    actual fun openExternalUrlWithFallback(urls: List<String>): Boolean = urls.any { it.isNotBlank() }

    actual fun copyToClipboard(text: String) {
    }

    actual fun presentBackupExportPicker(sourcePath: Path, onFinished: (Boolean, String) -> Unit) {
        onFinished(true, sourcePath.toString())
    }

    actual fun presentBackupImportPicker(onPickedPath: (Path?) -> Unit) {
        onPickedPath(null)
    }
}

actual object PlatformTallStripDecoder {
    actual fun decodeTallStrip(path: Path): DecodedPlatformStrip? = null
}
