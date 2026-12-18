package com.kana.meta

import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformTallStripDecoder
import com.kana.meta.platform.TileSliceRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class IosImageIoTilingNativeTest {

    @Test
    fun darwinImageIoPooledDecoderHandlesBatchAndRegionZoom() {
        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_ios_imageio_tiling")
        try {
            val pngPath = dir / "webtoon_tall.png"
            fs.write(pngPath) { write(buildUncompressedRgbPng(width = 48, height = 4200)) }

            val dims = PlatformTallStripDecoder.probeDimensions(pngPath)
            assertNotNull(dims)
            assertEquals(48, dims.first)
            assertEquals(4200, dims.second)

            val batch = PlatformTallStripDecoder.decodeRegionBatch(
                path = pngPath,
                slices = listOf(
                    TileSliceRequest(index = 0, left = 0, top = 0, right = 48, bottom = 1024),
                    TileSliceRequest(index = 1, left = 0, top = 2048, right = 48, bottom = 3072)
                ),
                sampleSize = 1,
                hasAlpha = false
            )
            assertEquals(2, batch.size)
            assertEquals(48, batch[0]?.width)
            assertEquals(1024, batch[0]?.height)

            val zoomTile = PlatformTallStripDecoder.decodeSingleRegion(
                path = pngPath,
                left = 4,
                top = 512,
                right = 44,
                bottom = 768,
                sampleSize = 1,
                hasAlpha = false
            )
            assertNotNull(zoomTile)
            assertEquals(40, zoomTile.bitmap.width)
            assertEquals(256, zoomTile.bitmap.height)

            PlatformTallStripDecoder.clearPool()
        } finally {
            runCatching { fs.deleteRecursively(dir) }
        }
    }

    private fun buildUncompressedRgbPng(width: Int, height: Int): ByteArray {
        val rowLen = 1 + width * 3
        val raw = ByteArray(rowLen * height)
        for (y in 0 until height) {
            val rowStart = y * rowLen
            raw[rowStart] = 0
            val shade = ((y * 255) / height.coerceAtLeast(1)).toByte()
            for (x in 0 until width) {
                val p = rowStart + 1 + x * 3
                raw[p] = shade
                raw[p + 1] = ((x * 5) and 0xFF).toByte()
                raw[p + 2] = 0x55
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
        val ihdrChunk = pngChunk("IHDR", ihdr)
        val idatChunk = pngChunk("IDAT", zlib)
        val iendChunk = pngChunk("IEND", ByteArray(0))
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val out = ByteArray(sig.size + ihdrChunk.size + idatChunk.size + iendChunk.size)
        var pos = 0
        sig.copyInto(out, pos); pos += sig.size
        ihdrChunk.copyInto(out, pos); pos += ihdrChunk.size
        idatChunk.copyInto(out, pos); pos += idatChunk.size
        iendChunk.copyInto(out, pos)
        return out
    }

    private fun wrapStoredZlib(raw: ByteArray): ByteArray {
        val blockCount = ((raw.size + 65534) / 65535).coerceAtLeast(1)
        val out = ByteArray(2 + blockCount * 5 + raw.size + 4)
        out[0] = 0x78
        out[1] = 0x01
        var outPos = 2
        var srcPos = 0
        while (srcPos < raw.size || outPos == 2) {
            val len = minOf(65535, raw.size - srcPos)
            val isFinal = (srcPos + len) >= raw.size
            out[outPos++] = if (isFinal) 0x01 else 0x00
            out[outPos++] = (len and 0xFF).toByte()
            out[outPos++] = ((len ushr 8) and 0xFF).toByte()
            val nlen = len xor 0xFFFF
            out[outPos++] = (nlen and 0xFF).toByte()
            out[outPos++] = ((nlen ushr 8) and 0xFF).toByte()
            if (len > 0) {
                raw.copyInto(out, outPos, srcPos, srcPos + len)
                outPos += len
                srcPos += len
            }
            if (isFinal) break
        }
        var s1 = 1
        var s2 = 0
        for (b in raw) {
            s1 = (s1 + (b.toInt() and 0xFF)) % 65521
            s2 = (s2 + s1) % 65521
        }
        val adler = (s2 shl 16) or s1
        writeBe32(out, outPos, adler)
        return out
    }

    private fun pngChunk(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(4 + 4 + payload.size + 4)
        writeBe32(out, 0, payload.size)
        val typeBytes = type.encodeToByteArray()
        typeBytes.copyInto(out, 4)
        if (payload.isNotEmpty()) {
            payload.copyInto(out, 8)
        }
        val crc = crc32(out, 4, 4 + payload.size)
        writeBe32(out, 8 + payload.size, crc)
        return out
    }

    private fun writeBe32(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = ((value ushr 24) and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 3] = (value and 0xFF).toByte()
    }

    private fun crc32(data: ByteArray, offset: Int, length: Int): Int {
        var c = -1
        for (i in offset until (offset + length)) {
            c = c xor (data[i].toInt() and 0xFF)
            for (bit in 0 until 8) {
                c = if ((c and 1) != 0) (c ushr 1) xor 0xEDB88320.toInt() else (c ushr 1)
            }
        }
        return c xor -1
    }
}
