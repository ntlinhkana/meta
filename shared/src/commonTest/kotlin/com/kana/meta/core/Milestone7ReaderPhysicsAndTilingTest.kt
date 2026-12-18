package com.kana.meta.core

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.CornerPillReadoutMode
import com.kana.meta.core.policy.ReaderLocationState
import com.kana.meta.core.policy.ReaderLocationTracker
import com.kana.meta.core.policy.ReaderTapAction
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderTapZonePolicy
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformTallStripDecoder
import com.kana.meta.platform.TileSliceRequest
import com.kana.meta.ui.screens.reader.ReaderGestureMath
import com.kana.meta.ui.screens.reader.ScrollEdge
import com.kana.meta.ui.screens.reader.TallStripTilingPolicy
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone7ReaderPhysicsAndTilingTest {

    @Test
    fun gestureMathPreservesFocalInvarianceAndRejectsNaN() {
        val prevScale = 1.5f
        val nextScale = 2.75f
        val focal = Offset(420f, 680f)
        val prevOffset = Offset(-120f, -210f)
        val imagePointX = (focal.x - prevOffset.x) / prevScale
        val imagePointY = (focal.y - prevOffset.y) / prevScale

        val nextOffset = ReaderGestureMath.computeFocalOffset(
            focalPoint = focal,
            previousOffset = prevOffset,
            previousScale = prevScale,
            nextScale = nextScale
        )
        val mappedBackX = (focal.x - nextOffset.x) / nextScale
        val mappedBackY = (focal.y - nextOffset.y) / nextScale
        assertTrue(abs(mappedBackX - imagePointX) < 0.01f)
        assertTrue(abs(mappedBackY - imagePointY) < 0.01f)

        val nanSafe = ReaderGestureMath.computeFocalOffset(
            focalPoint = Offset.Unspecified,
            previousOffset = prevOffset,
            previousScale = prevScale,
            nextScale = nextScale,
            panDelta = Offset(Float.NaN, 12f)
        )
        assertEquals(prevOffset.x, nanSafe.x)
        assertEquals(-198f, nanSafe.y)
    }

    @Test
    fun gestureMathComputesFittedRectBoundsAndEdgeRelease() {
        val viewport = IntSize(1080, 2400)
        val bounds1x = ReaderGestureMath.computeBounds(
            viewport = viewport,
            contentAspectRatio = 0.75f,
            fillWidthLayout = false,
            scale = 1f
        )
        assertEquals(0f, bounds1x.minX)
        assertEquals(0f, bounds1x.maxX)
        assertEquals(ScrollEdge.BOTH, bounds1x.edgeX(0f))
        assertEquals(ScrollEdge.BOTH, bounds1x.edgeY(0f))

        val bounds25x = ReaderGestureMath.computeBounds(
            viewport = viewport,
            contentAspectRatio = 0.75f,
            fillWidthLayout = false,
            scale = 2.5f
        )
        assertTrue(bounds25x.maxX > bounds25x.minX)
        assertEquals(ScrollEdge.START, bounds25x.edgeX(bounds25x.maxX))
        assertEquals(ScrollEdge.END, bounds25x.edgeX(bounds25x.minX))

        assertTrue(
            ReaderGestureMath.shouldReleaseSingleFingerPanToParent(
                dx = 28f,
                dy = 4f,
                edgeX = ScrollEdge.START,
                edgeY = ScrollEdge.NONE,
                parentScrollsVertically = false
            )
        )
        assertFalse(
            ReaderGestureMath.shouldReleaseSingleFingerPanToParent(
                dx = -28f,
                dy = 4f,
                edgeX = ScrollEdge.START,
                edgeY = ScrollEdge.NONE,
                parentScrollsVertically = false
            )
        )

        val pagedFillDefault = ReaderGestureMath.computeDoubleTapFillScale(
            viewport = viewport,
            contentAspectRatio = 0.75f,
            fillWidthLayout = false
        )
        assertEquals(2.0f, pagedFillDefault)
        val pagedFillMin24 = ReaderGestureMath.computeDoubleTapFillScale(
            viewport = viewport,
            contentAspectRatio = 0.75f,
            fillWidthLayout = false,
            minScale = 2.4f
        )
        assertEquals(2.4f, pagedFillMin24)
        val wideFill = ReaderGestureMath.computeDoubleTapFillScale(
            viewport = viewport,
            contentAspectRatio = 1.5f,
            fillWidthLayout = false
        )
        assertTrue(wideFill > 3.0f)
        val webtoonFill = ReaderGestureMath.computeDoubleTapFillScale(
            viewport = viewport,
            contentAspectRatio = 0.55f,
            fillWidthLayout = true
        )
        assertEquals(2.0f, webtoonFill)
    }

    @Test
    fun tapZonePolicyCoversAllLayoutsAndModes() {
        assertEquals(
            ReaderTapAction.PREV,
            ReaderTapZonePolicy.resolveAction(0.10f, 0.50f, ReaderTapZoneLayout.RIGHT_AND_LEFT, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.MENU,
            ReaderTapZonePolicy.resolveAction(0.18f, 0.50f, ReaderTapZoneLayout.RIGHT_AND_LEFT, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.NEXT,
            ReaderTapZonePolicy.resolveAction(0.90f, 0.50f, ReaderTapZoneLayout.RIGHT_AND_LEFT, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.NEXT,
            ReaderTapZonePolicy.resolveAction(0.10f, 0.50f, ReaderTapZoneLayout.RIGHT_AND_LEFT, useRtl = true)
        )
        assertEquals(
            ReaderTapAction.PREV,
            ReaderTapZonePolicy.resolveAction(
                0.10f,
                0.50f,
                ReaderTapZoneLayout.RIGHT_AND_LEFT,
                useRtl = true,
                invertMode = ReaderTapInvertMode.HORIZONTAL
            )
        )
        assertEquals(
            ReaderTapAction.MENU,
            ReaderTapZonePolicy.resolveAction(0.50f, 0.50f, ReaderTapZoneLayout.L_SHAPED, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.PREV,
            ReaderTapZonePolicy.resolveAction(0.50f, 0.15f, ReaderTapZoneLayout.L_SHAPED, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.NEXT,
            ReaderTapZonePolicy.resolveAction(0.80f, 0.80f, ReaderTapZoneLayout.L_SHAPED, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.MENU,
            ReaderTapZonePolicy.resolveAction(0.50f, 0.10f, ReaderTapZoneLayout.KINDLE, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.NEXT,
            ReaderTapZonePolicy.resolveAction(0.45f, 0.60f, ReaderTapZoneLayout.KINDLE, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.MENU,
            ReaderTapZonePolicy.resolveAction(0.145f, 0.50f, ReaderTapZoneLayout.EDGE, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.MENU,
            ReaderTapZonePolicy.resolveAction(0.10f, 0.50f, ReaderTapZoneLayout.DISABLED, useRtl = false)
        )
        assertEquals(
            ReaderTapAction.MENU,
            ReaderTapZonePolicy.resolveAction(
                0.10f,
                0.50f,
                ReaderTapZoneLayout.RIGHT_AND_LEFT,
                useRtl = false,
                readingMode = ReadingMode.WEBTOON
            )
        )
        assertEquals(
            ReaderTapAction.MENU,
            ReaderTapZonePolicy.resolveAction(
                0.95f,
                0.50f,
                ReaderTapZoneLayout.RIGHT_AND_LEFT,
                useRtl = false,
                readingMode = ReadingMode.VERTICAL
            )
        )
    }

    @Test
    fun locationTrackerMaintainsEightEntryUndoRedoAndPin() {
        var state = ReaderLocationState()
        state = ReaderLocationTracker.recordJump(state, 10, 11, 100)
        assertNull(state.lastUndoPageOneBased)

        for (i in 1..10) {
            val from = i * 5
            val to = from + 10
            state = ReaderLocationTracker.recordJump(state, from, to, 200)
        }
        assertEquals(8, state.undoPagesOneBased.size)

        val undoPair = ReaderLocationTracker.undo(state, 60, 200)
        assertNotNull(undoPair)
        val (undoTarget, afterUndo) = undoPair
        assertEquals(50, undoTarget)
        assertEquals(60, afterUndo.lastRedoPageOneBased)

        val redoPair = ReaderLocationTracker.redo(afterUndo, undoTarget, 200)
        assertNotNull(redoPair)
        assertEquals(60, redoPair.first)

        val pinned = ReaderLocationTracker.togglePin(redoPair.second, 42, 200)
        assertEquals(42, pinned.pinnedPageOneBased)
        val unpinned = ReaderLocationTracker.togglePin(pinned, 42, 200)
        assertEquals(0, unpinned.pinnedPageOneBased)

        assertEquals(
            "14 / 54",
            ReaderLocationTracker.formatCornerPillText(CornerPillReadoutMode.PAGE_FRACTION, 14, 54, 7.5f, "23:45")
        )
        assertEquals(
            "40 left · ~5m",
            ReaderLocationTracker.formatCornerPillText(CornerPillReadoutMode.PAGES_LEFT_ETA, 14, 54, 7.5f, "23:45")
        )
        assertEquals(
            "14 / 54 · 23:45",
            ReaderLocationTracker.formatCornerPillText(CornerPillReadoutMode.PAGE_AND_CLOCK, 14, 54, 7.5f, "23:45")
        )
    }

    @Test
    fun platformTallStripDecoderProbesAndDecodesRegionsCleanly() {
        assertEquals(0.015f, TallStripTilingPolicy.MIN_WEBTOON_ASPECT_RATIO)
        assertEquals(1.85f, TallStripTilingPolicy.ZOOM_TILE_ACTIVATION_SCALE)
        assertEquals(1.55f, TallStripTilingPolicy.PDF_ZOOM_ACTIVATION_SCALE)
        assertTrue(TallStripTilingPolicy.clampPageAspectRatio(100, 10000, webtoonMode = true) == 0.015f)

        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_m7_region_test")
        try {
            val pngPath = dir / "tall_test.png"
            val bytes = buildUncompressedRgbPng(width = 48, height = 4200)
            fs.write(pngPath) { write(bytes) }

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

            val region = PlatformTallStripDecoder.decodeSingleRegion(
                path = pngPath,
                left = 8,
                top = 100,
                right = 40,
                bottom = 228,
                sampleSize = 1,
                hasAlpha = false
            )
            assertNotNull(region)
            assertEquals(32, region.bitmap.width)
            assertEquals(128, region.bitmap.height)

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
                raw[p + 2] = 0x7F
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
