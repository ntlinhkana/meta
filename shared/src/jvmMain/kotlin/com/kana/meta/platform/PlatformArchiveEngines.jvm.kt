package com.kana.meta.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.Image
import okio.Buffer
import okio.FileHandle
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Inflater
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.abs
import kotlin.math.roundToInt

actual object PlatformRawDeflate {
    private const val CHUNK_SIZE: Int = 65536

    actual fun inflateBytesBounded(
        handle: FileHandle,
        offset: Long,
        compSize: Long,
        maxOutBytes: Long
    ): ZipInflateResult {
        if (compSize <= 0L) return ZipInflateResult(ByteArray(0), exceededLimit = false)
        val inflater = Inflater(true)
        return try {
            val outBuffer = Buffer()
            val inBuf = ByteArray(CHUNK_SIZE)
            val outBuf = ByteArray(CHUNK_SIZE)
            var remaining = compSize
            var cursor = offset
            var totalOut = 0L
            while (!inflater.finished()) {
                if (inflater.needsInput()) {
                    if (remaining <= 0L) break
                    val toRead = minOf(remaining, inBuf.size.toLong()).toInt()
                    val n = handle.read(cursor, inBuf, 0, toRead)
                    if (n <= 0) break
                    cursor += n.toLong()
                    remaining -= n.toLong()
                    inflater.setInput(inBuf, 0, n)
                }
                val produced = inflater.inflate(outBuf)
                if (produced > 0) {
                    totalOut += produced.toLong()
                    if (totalOut > maxOutBytes) {
                        return ZipInflateResult(null, exceededLimit = true)
                    }
                    outBuffer.write(outBuf, 0, produced)
                } else if (inflater.needsDictionary()) {
                    return ZipInflateResult(null, exceededLimit = false)
                }
            }
            ZipInflateResult(outBuffer.readByteArray(), exceededLimit = false)
        } catch (_: Throwable) {
            ZipInflateResult(null, exceededLimit = false)
        } finally {
            inflater.end()
        }
    }

    actual fun inflateToFileBounded(
        handle: FileHandle,
        offset: Long,
        compSize: Long,
        destPath: Path,
        maxOutBytes: Long
    ): Boolean {
        val fs = FileSystem.SYSTEM
        destPath.parent?.let { fs.createDirectories(it) }
        if (compSize <= 0L) {
            fs.sink(destPath).buffer().use { it.flush() }
            return true
        }
        val inflater = Inflater(true)
        var success = false
        return try {
            val inBuf = ByteArray(CHUNK_SIZE)
            val outBuf = ByteArray(CHUNK_SIZE)
            var remaining = compSize
            var cursor = offset
            var totalOut = 0L
            fs.sink(destPath).buffer().use { sink ->
                while (!inflater.finished()) {
                    if (inflater.needsInput()) {
                        if (remaining <= 0L) break
                        val toRead = minOf(remaining, inBuf.size.toLong()).toInt()
                        val n = handle.read(cursor, inBuf, 0, toRead)
                        if (n <= 0) break
                        cursor += n.toLong()
                        remaining -= n.toLong()
                        inflater.setInput(inBuf, 0, n)
                    }
                    val produced = inflater.inflate(outBuf)
                    if (produced > 0) {
                        totalOut += produced.toLong()
                        if (totalOut > maxOutBytes) return false
                        sink.write(outBuf, 0, produced)
                    } else if (inflater.needsDictionary()) {
                        return false
                    }
                }
                sink.flush()
            }
            success = totalOut > 0L || inflater.finished()
            success
        } catch (_: Throwable) {
            false
        } finally {
            inflater.end()
            if (!success) {
                runCatching { fs.delete(destPath, mustExist = false) }
            }
        }
    }
}

actual object PlatformPdfEngine {
    private const val MAX_OPEN_PDF_SESSIONS = 3

    private class PdfSession(
        val filePath: String,
        val fileMtimeMs: Long,
        val fileLength: Long,
        val doc: PDDocument
    ) {
        val lock = PlatformLock()
        var closed: Boolean = false

        fun release() {
            lock.withLock {
                if (closed) return
                closed = true
                runCatching { doc.close() }
            }
        }
    }

    private val poolLock = PlatformLock()
    private val pool = LinkedHashMap<String, PdfSession>(4, 0.75f, true)

    private fun acquireSession(pdfPath: Path): PdfSession? {
        val file = File(pdfPath.toString())
        if (!file.isFile || file.length() < 16L) return null
        val pathStr = file.absolutePath
        val len = file.length()
        val mtimeMs = file.lastModified()

        var toClose: PdfSession? = null
        poolLock.withLock {
            val existing = pool[pathStr]
            if (existing != null && !existing.closed && existing.fileMtimeMs == mtimeMs && existing.fileLength == len) {
                return existing
            }
            if (existing != null) {
                pool.remove(pathStr)
                toClose = existing
            }
        }
        toClose?.release()

        val doc = try {
            Loader.loadPDF(file)
        } catch (_: Throwable) {
            return null
        }
        if (doc.numberOfPages <= 0) {
            runCatching { doc.close() }
            return null
        }

        val created = PdfSession(pathStr, mtimeMs, len, doc)
        var evicted: PdfSession? = null
        poolLock.withLock {
            val race = pool[pathStr]
            if (race != null && !race.closed && race.fileMtimeMs == mtimeMs && race.fileLength == len) {
                created.release()
                return race
            }
            if (race != null) {
                pool.remove(pathStr)
                evicted = race
            }
            while (pool.size >= MAX_OPEN_PDF_SESSIONS) {
                val eldestKey = pool.keys.firstOrNull() ?: break
                val dropped = pool.remove(eldestKey)
                if (dropped != null && evicted == null) {
                    evicted = dropped
                } else {
                    dropped?.release()
                }
            }
            pool[pathStr] = created
        }
        evicted?.release()
        return created
    }

    private fun uprightPageDimensions(doc: PDDocument, pageIndex: Int): Pair<Int, Int> {
        val page = doc.getPage(pageIndex)
        val box = page.mediaBox ?: page.cropBox
        val rawW = abs(box.width.toDouble()).coerceAtLeast(1.0)
        val rawH = abs(box.height.toDouble()).coerceAtLeast(1.0)
        val rot = ((page.rotation % 360) + 360) % 360
        val swap = rot == 90 || rot == 270
        val w = (if (swap) rawH else rawW).roundToInt().coerceIn(1, 65535)
        val h = (if (swap) rawW else rawH).roundToInt().coerceIn(1, 65535)
        return w to h
    }

    actual fun probeDocument(pdfPath: Path, maxEagerDimPages: Int): PdfScanResult? {
        repeat(2) {
            val session = acquireSession(pdfPath) ?: return null
            var retry = false
            val res = session.lock.withLock {
                if (session.closed) {
                    retry = true
                    return@withLock null
                }
                val count = session.doc.numberOfPages
                if (count <= 0) return@withLock null
                val (firstW, firstH) = uprightPageDimensions(session.doc, 0)
                val widths = IntArray(count)
                val heights = IntArray(count)
                widths[0] = firstW
                heights[0] = firstH
                val probeLimit = minOf(count, maxEagerDimPages.coerceAtLeast(1))
                for (i in 1 until probeLimit) {
                    val (w, h) = uprightPageDimensions(session.doc, i)
                    widths[i] = w
                    heights[i] = h
                }
                for (i in probeLimit until count) {
                    widths[i] = firstW
                    heights[i] = firstH
                }
                PdfScanResult(count, widths, heights)
            }
            if (!retry) return res
        }
        return null
    }

    actual fun renderPageToJpegFile(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        outputPath: Path,
        quality: Int
    ): Boolean {
        val bytes = renderPageEncodedJpeg(pdfPath, pageZeroBased, maxWidthPx, maxHeightPx, quality) ?: return false
        if (bytes.isEmpty()) return false
        PlatformFs.atomicWriteBytes(outputPath, bytes)
        return true
    }

    actual fun renderPageAsCoilImage(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): Image? = null

    actual fun renderPageEncodedJpeg(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        quality: Int
    ): ByteArray? {
        val rendered = renderBufferedImage(pdfPath, pageZeroBased, maxWidthPx, maxHeightPx) ?: return null
        return encodeJpeg(rendered, quality)
    }

    actual fun renderPageRgba(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): RenderedRgbaFrame? {
        val img = renderBufferedImage(pdfPath, pageZeroBased, maxWidthPx, maxHeightPx) ?: return null
        return bufferedImageToRgba(img)
    }

    actual fun renderPageRegionRgba(
        pdfPath: Path,
        pageZeroBased: Int,
        srcLeft: Float,
        srcTop: Float,
        srcRight: Float,
        srcBottom: Float,
        outWidthPx: Int,
        outHeightPx: Int
    ): RenderedRgbaFrame? {
        val u0 = srcLeft.coerceIn(0f, 0.99f)
        val v0 = srcTop.coerceIn(0f, 0.99f)
        val u1 = srcRight.coerceIn(u0 + 0.01f, 1f)
        val v1 = srcBottom.coerceIn(v0 + 0.01f, 1f)
        val fullW = (outWidthPx / (u1 - u0)).roundToInt().coerceIn(64, 4096)
        val fullH = (outHeightPx / (v1 - v0)).roundToInt().coerceIn(64, 4096)
        val fullImg = renderBufferedImage(pdfPath, pageZeroBased, fullW, fullH) ?: return null
        val x = (u0 * fullImg.width).roundToInt().coerceIn(0, fullImg.width - 1)
        val y = (v0 * fullImg.height).roundToInt().coerceIn(0, fullImg.height - 1)
        val w = ((u1 - u0) * fullImg.width).roundToInt().coerceIn(1, fullImg.width - x)
        val h = ((v1 - v0) * fullImg.height).roundToInt().coerceIn(1, fullImg.height - y)
        val cropped = BufferedImage(outWidthPx.coerceIn(16, 4096), outHeightPx.coerceIn(16, 4096), BufferedImage.TYPE_INT_RGB)
        val g = cropped.createGraphics()
        try {
            g.color = Color.WHITE
            g.fillRect(0, 0, cropped.width, cropped.height)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(fullImg, 0, 0, cropped.width, cropped.height, x, y, x + w, y + h, null)
        } finally {
            g.dispose()
        }
        return bufferedImageToRgba(cropped)
    }

    private fun renderBufferedImage(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): BufferedImage? {
        repeat(2) {
            val session = acquireSession(pdfPath) ?: return null
            var retry = false
            val res = session.lock.withLock {
                if (session.closed) {
                    retry = true
                    return@withLock null
                }
                if (pageZeroBased !in 0 until session.doc.numberOfPages) return@withLock null
                val (pw, ph) = uprightPageDimensions(session.doc, pageZeroBased)
                val boundW = maxWidthPx.coerceIn(16, 4096)
                val boundH = maxHeightPx.coerceIn(16, 4096)
                val scale = minOf(boundW.toFloat() / pw.toFloat(), boundH.toFloat() / ph.toFloat())
                    .coerceIn(0.01f, 8.0f)
                runCatching {
                    val renderer = PDFRenderer(session.doc)
                    renderer.renderImage(pageZeroBased, scale, ImageType.RGB)
                }.getOrNull()
            }
            if (!retry) return res
        }
        return null
    }

    private fun bufferedImageToRgba(img: BufferedImage): RenderedRgbaFrame {
        val w = img.width
        val h = img.height
        val rgba = ByteArray(w * h * 4)
        var dst = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val argb = img.getRGB(x, y)
                rgba[dst++] = ((argb ushr 16) and 0xFF).toByte()
                rgba[dst++] = ((argb ushr 8) and 0xFF).toByte()
                rgba[dst++] = (argb and 0xFF).toByte()
                rgba[dst++] = ((argb ushr 24) and 0xFF).toByte()
            }
        }
        return RenderedRgbaFrame(w, h, rgba)
    }

    actual fun closeSession(pdfPath: String) {
        val removed = poolLock.withLock { pool.remove(pdfPath) }
        removed?.release()
    }

    actual fun closeAllSessions() {
        val copy = poolLock.withLock {
            val list = pool.values.toList()
            pool.clear()
            list
        }
        for (s in copy) {
            s.release()
        }
    }
}

actual object PlatformImageCodec {
    actual fun writeDownsampledCoverJpeg(
        rawBytes: ByteArray,
        destPath: Path,
        maxWidthPx: Int,
        maxHeightPx: Int,
        quality: Int
    ): Boolean {
        if (rawBytes.size < 8) return false
        val safeMaxW = maxWidthPx.coerceIn(64, 1024)
        val safeMaxH = maxHeightPx.coerceIn(64, 2048)
        return try {
            val decoded = ImageIO.read(ByteArrayInputStream(rawBytes)) ?: return false
            val w = decoded.width
            val h = decoded.height
            if (w <= 0 || h <= 0) return false
            val scale = if (w > safeMaxW || h > safeMaxH) {
                minOf(safeMaxW.toDouble() / w.toDouble(), safeMaxH.toDouble() / h.toDouble())
            } else {
                1.0
            }
            val outW = (w * scale).roundToInt().coerceIn(1, safeMaxW)
            val outH = (h * scale).roundToInt().coerceIn(1, safeMaxH)
            val rgb = BufferedImage(outW, outH, BufferedImage.TYPE_INT_RGB)
            val g = rgb.createGraphics()
            try {
                g.color = Color.WHITE
                g.fillRect(0, 0, outW, outH)
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.drawImage(decoded, 0, 0, outW, outH, null)
            } finally {
                g.dispose()
            }
            val jpg = encodeJpeg(rgb, quality) ?: return false
            if (jpg.isEmpty()) return false
            PlatformFs.atomicWriteBytes(destPath, jpg)
            true
        } catch (_: Throwable) {
            PlatformFs.deleteRecursively(destPath)
            false
        }
    }

    actual fun rgbaFrameToImageBitmap(frame: RenderedRgbaFrame): ImageBitmap? {
        if (frame.width <= 0 || frame.height <= 0 || frame.rgbaBytes.size < frame.width * frame.height * 4) {
            return null
        }
        return runCatching {
            val bmp = Bitmap()
            val info = ImageInfo(
                width = frame.width,
                height = frame.height,
                colorType = ColorType.RGBA_8888,
                alphaType = ColorAlphaType.PREMUL
            )
            bmp.installPixels(info, frame.rgbaBytes, frame.width * 4)
            bmp.asComposeImageBitmap()
        }.getOrElse {
            val total = frame.width * frame.height
            val argb = IntArray(total)
            for (i in 0 until total) {
                val base = i * 4
                val r = frame.rgbaBytes[base].toInt() and 0xFF
                val g = frame.rgbaBytes[base + 1].toInt() and 0xFF
                val b = frame.rgbaBytes[base + 2].toInt() and 0xFF
                val a = frame.rgbaBytes[base + 3].toInt() and 0xFF
                argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            JvmArrayImageBitmap(frame.width, frame.height, argb, hasAlpha = true)
        }
    }
}

actual object PlatformExternalFolderAccess {
    actual fun presentFolderPicker(onPicked: (path: String?, bookmarkBase64: String?) -> Unit) {
        onPicked(null, null)
    }

    actual fun restorePersistedBookmark(bookmarkBase64: String): RestoredFolderBookmark? = null

    actual fun releaseActiveFolderAccess() {
    }
}

private fun encodeJpeg(img: BufferedImage, quality: Int): ByteArray? {
    val rgbImg = if (img.type == BufferedImage.TYPE_INT_RGB) {
        img
    } else {
        val converted = BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_RGB)
        val g = converted.createGraphics()
        try {
            g.color = Color.WHITE
            g.fillRect(0, 0, img.width, img.height)
            g.drawImage(img, 0, 0, null)
        } finally {
            g.dispose()
        }
        converted
    }
    val writers = ImageIO.getImageWritersByFormatName("jpg")
    if (!writers.hasNext()) return null
    val writer = writers.next()
    val baos = ByteArrayOutputStream(32 * 1024)
    return try {
        val ios = ImageIO.createImageOutputStream(baos) ?: return null
        ios.use { out ->
            writer.output = out
            val param = writer.defaultWriteParam
            if (param.canWriteCompressed()) {
                param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                param.compressionQuality = (quality.toFloat() / 100f).coerceIn(0.1f, 1.0f)
            }
            writer.write(null, IIOImage(rgbImg, null, null), param)
        }
        baos.toByteArray()
    } catch (_: Throwable) {
        null
    } finally {
        writer.dispose()
    }
}
