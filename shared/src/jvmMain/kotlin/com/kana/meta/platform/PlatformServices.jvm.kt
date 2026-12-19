package com.kana.meta.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import coil3.PlatformContext
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.ui.screens.reader.TallStripTilingPolicy
import okio.Path
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.awt.Color
import java.awt.Rectangle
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

    actual fun recommendedDecoderParallelism(): Int = 3

    actual fun recommendedTier1PreloadAhead(): Int = 8
}

actual object PlatformNotifications {
    actual fun setDisguiseModeActive(enabled: Boolean) {
    }

    actual fun ensurePermissionAndChannels() {
    }

    actual fun post(id: String, title: String, body: String) {
    }

    actual fun cancel(id: String) {
    }
}

actual object PlatformBackgroundTask {
    actual fun begin(name: String, onExpire: (() -> Unit)?): Long = 0L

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

    actual fun shareFiles(paths: List<Path>, title: String) {
    }

    actual fun shareText(text: String) {
    }

    actual fun openExternalUrl(url: String): Boolean = url.isNotBlank()

    actual fun openExternalUrlWithFallback(urls: List<String>): Boolean = urls.any { it.isNotBlank() }

    actual fun copyToClipboard(text: String) {
    }

    actual suspend fun readClipboardText(maxChars: Int): String? = null

    actual fun presentBackupExportPicker(sourcePath: Path, onFinished: (Boolean, String) -> Unit) {
        onFinished(true, sourcePath.toString())
    }

    actual fun presentBackupImportPicker(onPickedPath: (Path?) -> Unit) {
        onPickedPath(null)
    }
}

actual object PlatformTallStripDecoder {
    actual fun clearPool() {
    }

    actual fun probeDimensions(path: Path): Pair<Int, Int>? {
        val file = File(path.toString())
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            ImageIO.createImageInputStream(file)?.use { iis ->
                val readers = ImageIO.getImageReaders(iis)
                if (!readers.hasNext()) return@use null
                val reader = readers.next()
                try {
                    reader.input = iis
                    val w = reader.getWidth(0)
                    val h = reader.getHeight(0)
                    if (w > 0 && h > 0) w to h else null
                } finally {
                    reader.dispose()
                }
            }
        }.getOrNull()
    }

    private fun bufferedToComposeBitmap(img: BufferedImage): ImageBitmap {
        val w = img.width
        val h = img.height
        val argbPixels = img.getRGB(0, 0, w, h, null, 0, w)
        return runCatching {
            val rgba = ByteArray(w * h * 4)
            var dst = 0
            for (i in argbPixels.indices) {
                val argb = argbPixels[i]
                val a = (argb ushr 24) and 0xFF
                var r = (argb ushr 16) and 0xFF
                var g = (argb ushr 8) and 0xFF
                var b = argb and 0xFF
                if (a in 0..254) {
                    r = (r * a + 127) / 255
                    g = (g * a + 127) / 255
                    b = (b * a + 127) / 255
                }
                rgba[dst++] = r.toByte()
                rgba[dst++] = g.toByte()
                rgba[dst++] = b.toByte()
                rgba[dst++] = a.toByte()
            }
            val bmp = Bitmap()
            val info = ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            bmp.installPixels(info, rgba, w * 4)
            bmp.asComposeImageBitmap()
        }.getOrElse {
            JvmArrayImageBitmap(
                width = w,
                height = h,
                argbPixels = argbPixels,
                hasAlpha = img.colorModel.hasAlpha()
            )
        }
    }

    actual fun decodeRegionBatch(
        path: Path,
        slices: List<TileSliceRequest>,
        sampleSize: Int,
        hasAlpha: Boolean,
        shouldAbort: () -> Boolean
    ): Map<Int, ImageBitmap> {
        if (slices.isEmpty() || shouldAbort()) return emptyMap()
        val file = File(path.toString())
        if (!file.isFile || file.length() <= 0L) return emptyMap()
        val safeSample = sampleSize.coerceIn(1, 16)
        return runCatching {
            val (w, h) = probeDimensions(path) ?: return@runCatching emptyMap()
            ImageIO.createImageInputStream(file)?.use { probeStream ->
                val readers = ImageIO.getImageReaders(probeStream)
                if (!readers.hasNext()) return@use emptyMap()
                val reader = readers.next()
                try {
                    val out = LinkedHashMap<Int, ImageBitmap>(slices.size)
                    for (slice in slices) {
                        if (shouldAbort()) break
                        val l = slice.left.coerceIn(0, w - 1)
                        val t = slice.top.coerceIn(0, h - 1)
                        val r = slice.right.coerceIn(l + 1, w)
                        val b = slice.bottom.coerceIn(t + 1, h)
                        ImageIO.createImageInputStream(file)?.use { sliceIis ->
                            reader.setInput(sliceIis, false, true)
                            val param = reader.defaultReadParam
                            param.sourceRegion = Rectangle(l, t, r - l, b - t)
                            if (safeSample > 1) {
                                param.setSourceSubsampling(safeSample, safeSample, 0, 0)
                            }
                            val decoded = reader.read(0, param)
                            if (decoded != null) {
                                out[slice.index] = bufferedToComposeBitmap(decoded)
                            }
                        }
                    }
                    out
                } finally {
                    reader.dispose()
                }
            } ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    actual fun decodeSingleRegion(
        path: Path,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        sampleSize: Int,
        hasAlpha: Boolean
    ): DecodedPlatformRegion? {
        val safeSample = sampleSize.coerceIn(1, 16)
        val map = decodeRegionBatch(
            path = path,
            slices = listOf(TileSliceRequest(0, left, top, right, bottom)),
            sampleSize = safeSample,
            hasAlpha = hasAlpha
        )
        val bmp = map[0] ?: return null
        return DecodedPlatformRegion(bmp, safeSample)
    }

    actual fun decodeTallStrip(path: Path): DecodedPlatformStrip? {
        val (w, h) = probeDimensions(path) ?: return null
        if (!TallStripTilingPolicy.shouldTile(w, h)) return null
        val sample = TallStripTilingPolicy.computeSampleSize(w)
        val slices = TallStripTilingPolicy.computeTileSlices(w, h)
        val reqs = slices.map { TileSliceRequest(it.index, it.left, it.top, it.right, it.bottom) }
        val map = decodeRegionBatch(path, reqs, sample, hasAlpha = true)
        if (map.size < reqs.size) return null
        val tiles = reqs.mapNotNull { map[it.index] }
        return if (tiles.size == reqs.size) DecodedPlatformStrip(w, h, tiles) else null
    }
}

internal class JvmArrayImageBitmap(
    override val width: Int,
    override val height: Int,
    private val argbPixels: IntArray,
    override val hasAlpha: Boolean = true
) : ImageBitmap {
    override val colorSpace: ColorSpace = ColorSpaces.Srgb
    override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888

    override fun readPixels(
        buffer: IntArray,
        startX: Int,
        startY: Int,
        width: Int,
        height: Int,
        bufferOffset: Int,
        stride: Int
    ) {
        val sx = startX.coerceIn(0, this.width)
        val sy = startY.coerceIn(0, this.height)
        val copyW = width.coerceIn(0, this.width - sx)
        val copyH = height.coerceIn(0, this.height - sy)
        for (y in 0 until copyH) {
            val srcOff = (sy + y) * this.width + sx
            val dstOff = bufferOffset + y * stride
            argbPixels.copyInto(buffer, dstOff, srcOff, srcOff + copyW)
        }
    }

    override fun prepareToDraw() = Unit
}

actual object PlatformProxyDecoder {
    actual fun decodeFileProxyRgba(path: Path, maxDimPx: Int): RgbaProxyBitmap? {
        val file = File(path.toString())
        if (!file.isFile || file.length() <= 0L) return null
        val img = runCatching { ImageIO.read(file) }.getOrNull() ?: return null
        return bufferedToRgbaProxy(img, maxDimPx)
    }

    actual fun decodeBytesProxyRgba(bytes: ByteArray, maxDimPx: Int): RgbaProxyBitmap? {
        if (bytes.isEmpty()) return null
        val img = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull() ?: return null
        return bufferedToRgbaProxy(img, maxDimPx)
    }

    private fun bufferedToRgbaProxy(src: BufferedImage, maxDimPx: Int): RgbaProxyBitmap? {
        val sw = src.width
        val sh = src.height
        if (sw < 8 || sh < 8) return null
        val safeMax = maxDimPx.coerceIn(32, 512)
        val scale = minOf(1.0f, safeMax.toFloat() / maxOf(sw, sh).toFloat())
        val tw = (sw * scale).roundToInt().coerceIn(8, safeMax)
        val th = (sh * scale).roundToInt().coerceIn(8, safeMax)
        val scaled = if (tw == sw && th == sh && src.type == BufferedImage.TYPE_INT_ARGB) {
            src
        } else {
            val outImg = BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB)
            val g = outImg.createGraphics()
            try {
                g.color = Color.WHITE
                g.fillRect(0, 0, tw, th)
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.drawImage(src, 0, 0, tw, th, null)
            } finally {
                g.dispose()
            }
            outImg
        }
        val argb = scaled.getRGB(0, 0, tw, th, null, 0, tw)
        val rgba = ByteArray(tw * th * 4)
        var dst = 0
        for (i in argb.indices) {
            val c = argb[i]
            val a = (c ushr 24) and 0xFF
            var r = (c ushr 16) and 0xFF
            var g = (c ushr 8) and 0xFF
            var b = c and 0xFF
            if (a in 0..254) {
                r = (r * a + 127) / 255
                g = (g * a + 127) / 255
                b = (b * a + 127) / 255
            }
            rgba[dst++] = r.toByte()
            rgba[dst++] = g.toByte()
            rgba[dst++] = b.toByte()
            rgba[dst++] = a.toByte()
        }
        return RgbaProxyBitmap(width = tw, height = th, rgbaBytes = rgba)
    }
}
