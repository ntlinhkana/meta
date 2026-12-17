package com.kana.meta.platform

import coil3.PlatformContext
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import okio.Path
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToInt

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
    private const val MAX_PDF_DIM_PX: Int = 2400

    actual fun exportImagesToPdf(imagePaths: List<Path>, outputPdfPath: Path): Boolean {
        return exportPagesToPdf(imagePaths.map { it.toString() }, outputPdfPath)
    }

    actual fun exportPagesToPdf(pageRefs: List<String>, outputPdfPath: Path): Boolean {
        if (pageRefs.isEmpty()) return false
        val outFile = File(outputPdfPath.toString())
        outFile.parentFile?.mkdirs()
        val tmpFile = File(outFile.parentFile, "${outFile.name}.${System.currentTimeMillis()}.tmp")
        var writtenPages = 0
        return try {
            PDDocument().use { doc ->
                for (ref in pageRefs) {
                    val rawBytes = if (ArchivePageUri.isArchiveUri(ref)) {
                        ArchiveDocumentEngine.readArchivePageBytes(ref)
                    } else {
                        val f = File(ref)
                        if (f.isFile && f.length() > 8L) f.readBytes() else null
                    } ?: continue
                    val decoded = ImageIO.read(ByteArrayInputStream(rawBytes)) ?: continue
                    val finalImg = downsampleIfNeeded(decoded, MAX_PDF_DIM_PX)
                    val encodedBytes = if (finalImg === decoded) {
                        rawBytes
                    } else {
                        ByteArrayOutputStream().use { baos ->
                            ImageIO.write(finalImg, "jpg", baos)
                            baos.toByteArray()
                        }
                    }
                    val pdImage = runCatching {
                        PDImageXObject.createFromByteArray(doc, encodedBytes, "page_$writtenPages")
                    }.getOrElse {
                        val jpegFallback = ByteArrayOutputStream().use { baos ->
                            ImageIO.write(finalImg, "jpg", baos)
                            baos.toByteArray()
                        }
                        PDImageXObject.createFromByteArray(doc, jpegFallback, "page_$writtenPages")
                    }
                    val w = pdImage.width.toFloat().coerceAtLeast(1f)
                    val h = pdImage.height.toFloat().coerceAtLeast(1f)
                    val page = PDPage(PDRectangle(w, h))
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { stream ->
                        stream.drawImage(pdImage, 0f, 0f, w, h)
                    }
                    writtenPages++
                }
                if (writtenPages <= 0) return false
                doc.save(tmpFile)
            }
            ArchiveDocumentEngine.closeSessionsSync(outFile.absolutePath)
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            outFile.isFile && outFile.length() > 16L
        } catch (_: Throwable) {
            false
        } finally {
            if (tmpFile.exists()) runCatching { tmpFile.delete() }
        }
    }

    private fun downsampleIfNeeded(src: BufferedImage, maxDim: Int): BufferedImage {
        val sw = src.width
        val sh = src.height
        if (sw <= maxDim && sh <= maxDim) return src
        val scale = minOf(maxDim.toDouble() / sw.toDouble(), maxDim.toDouble() / sh.toDouble())
        val dw = (sw * scale).roundToInt().coerceAtLeast(1)
        val dh = (sh * scale).roundToInt().coerceAtLeast(1)
        val out = BufferedImage(dw, dh, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.color = Color.WHITE
            g.fillRect(0, 0, dw, dh)
            g.drawImage(src, 0, 0, dw, dh, null)
        } finally {
            g.dispose()
        }
        return out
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
