package com.kana.meta

import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.data.reader.PageCropMetrics
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPdfEngine
import com.kana.meta.platform.PlatformPdfExporter
import com.kana.meta.platform.PlatformTallStripDecoder
import com.kana.meta.platform.TileSliceRequest
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.autoreleasepool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class IosPdfImageIoCropStressTest {

    @Test
    fun pdfExportRenderRegionPascalCropAndAutoreleaseStressLoop() {
        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_ios_pdf_crop_stress")
        try {
            val w = 160
            val h = 240
            val pagePaths = (1..3).map { idx ->
                val p = dir / "page_$idx.png"
                val shade = if (idx == 2) 18 else 28
                fs.write(p) { write(buildFramedRgbPng(w, h, borderShade = 248, innerShade = shade)) }
                p
            }
            val pdfPath = dir / "stress_three_pages.pdf"
            val exported = PlatformPdfExporter.exportImagesToPdf(pagePaths, pdfPath)
            assertTrue(exported, "Expected PlatformPdfExporter to export 3-page PDF")

            val probe = PlatformPdfEngine.probeDocument(pdfPath)
            assertNotNull(probe)
            assertEquals(3, probe.pageCount)

            val full = PlatformPdfEngine.renderPageRgba(pdfPath, pageZeroBased = 0, maxWidthPx = 160, maxHeightPx = 240)
            assertNotNull(full)
            assertEquals(160, full.width)
            assertEquals(240, full.height)

            val region = PlatformPdfEngine.renderPageRegionRgba(
                pdfPath = pdfPath,
                pageZeroBased = 1,
                srcLeft = 0.25f,
                srcTop = 0.25f,
                srcRight = 0.75f,
                srcBottom = 0.75f,
                outWidthPx = 80,
                outHeightPx = 120
            )
            assertNotNull(region)
            assertEquals(80, region.width)
            assertEquals(120, region.height)

            val crop = PascalEngine.analyzePixelBufferCrop(
                pixels = full.rgbaBytes,
                width = full.width,
                height = full.height,
                stride = full.width * 4,
                bitmapFormat = 1,
                alphaFlags = 0
            )
            assertNotNull(crop, "Expected Pascal crop analyzer result")
            assertEquals(10, crop.size)
            val metrics = PageCropMetrics.fromNativeArray(crop)
            assertTrue((crop[6] and 8) != 0 && metrics.isCropped, "Expected border crop detection, flags=${crop[6]} metrics=$metrics")

            val tallPath = pagePaths.first()
            repeat(12) { iter ->
                autoreleasepool {
                    val batch = PlatformTallStripDecoder.decodeRegionBatch(
                        path = tallPath,
                        slices = listOf(
                            TileSliceRequest(index = iter, left = 0, top = 0, right = 160, bottom = 120),
                            TileSliceRequest(index = iter + 100, left = 0, top = 120, right = 160, bottom = 240)
                        ),
                        sampleSize = 1,
                        hasAlpha = false
                    )
                    assertEquals(2, batch.size)
                    val single = PlatformTallStripDecoder.decodeSingleRegion(
                        path = tallPath,
                        left = 20,
                        top = 20,
                        right = 140,
                        bottom = 220,
                        sampleSize = 1,
                        hasAlpha = false
                    )
                    assertNotNull(single)
                }
            }
        } finally {
            PlatformTallStripDecoder.clearPool()
            PlatformPdfEngine.closeAllSessions()
            runCatching { fs.deleteRecursively(dir) }
        }
    }

    private fun buildFramedRgbPng(width: Int, height: Int, borderShade: Int, innerShade: Int): ByteArray {
        val rowLen = 1 + width * 3
        val raw = ByteArray(rowLen * height)
        for (y in 0 until height) {
            val rs = y * rowLen
            raw[rs] = 0
            for (x in 0 until width) {
                val p = rs + 1 + x * 3
                val isBorder = x < 20 || x >= width - 20 || y < 24 || y >= height - 24
                val v = (if (isBorder) borderShade else innerShade).toByte()
                raw[p] = v
                raw[p + 1] = v
                raw[p + 2] = v
            }
        }
        val zlib = wrapStoredZlib(raw)
        val ihdr = ByteArray(13).apply {
            writeBe32(this, 0, width)
            writeBe32(this, 4, height)
            this[8] = 8
            this[9] = 2
            this[10] = 0
            this[11] = 0
            this[12] = 0
        }
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val ihdrChunk = pngChunk("IHDR", ihdr)
        val idatChunk = pngChunk("IDAT", zlib)
        val iendChunk = pngChunk("IEND", ByteArray(0))
        val out = ByteArray(sig.size + ihdrChunk.size + idatChunk.size + iendChunk.size)
        var pos = 0
        sig.copyInto(out, pos); pos += sig.size
        ihdrChunk.copyInto(out, pos); pos += ihdrChunk.size
        idatChunk.copyInto(out, pos); pos += idatChunk.size
        iendChunk.copyInto(out, pos)
        return out
    }

    private fun wrapStoredZlib(raw: ByteArray): ByteArray {
        val maxBlock = 65535
        val blockCount = (raw.size + maxBlock - 1) / maxBlock
        val out = ByteArray(2 + raw.size + blockCount * 5 + 4)
        out[0] = 0x78
        out[1] = 0x01
        var srcPos = 0
        var dstPos = 2
        while (srcPos < raw.size) {
            val len = minOf(maxBlock, raw.size - srcPos)
            val isLast = (srcPos + len) == raw.size
            out[dstPos++] = if (isLast) 1 else 0
            out[dstPos++] = (len and 0xFF).toByte()
            out[dstPos++] = ((len ushr 8) and 0xFF).toByte()
            val nlen = len.inv() and 0xFFFF
            out[dstPos++] = (nlen and 0xFF).toByte()
            out[dstPos++] = ((nlen ushr 8) and 0xFF).toByte()
            raw.copyInto(out, dstPos, srcPos, srcPos + len)
            srcPos += len
            dstPos += len
        }
        val adler = adler32(raw)
        writeBe32(out, dstPos, adler)
        return out
    }

    private fun adler32(data: ByteArray): Int {
        var a = 1
        var b = 0
        for (byte in data) {
            a = (a + (byte.toInt() and 0xFF)) % 65521
            b = (b + a) % 65521
        }
        return (b shl 16) or a
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val out = ByteArray(12 + data.size)
        writeBe32(out, 0, data.size)
        val t = type.encodeToByteArray()
        t.copyInto(out, 4)
        data.copyInto(out, 8)
        var crc = -1
        for (i in 4 until 8 + data.size) {
            crc = crc xor (out[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xEDB88320.toInt() else crc ushr 1
            }
        }
        writeBe32(out, 8 + data.size, crc.inv())
        return out
    }

    private fun writeBe32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = ((v ushr 24) and 0xFF).toByte()
        buf[off + 1] = ((v ushr 16) and 0xFF).toByte()
        buf[off + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[off + 3] = (v and 0xFF).toByte()
    }
}
