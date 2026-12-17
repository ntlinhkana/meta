package com.kana.meta.core

import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.data.cache.MetaLz4Codec
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.reader.ProbedImageFormat
import com.kana.meta.data.reader.SmartBorderCropAnalyzer
import com.kana.meta.data.tags.CompactGalleryCorpus
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.platform.PlatformFs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PascalParityAndCodecsTest {
    @Test
    fun metaLz4CodecRoundTripsMlz4AndMlz5AndRejectsCorruptOrOversizedFrames() {
        val sampleJson = (
            """{"v":1,"k":"feed:","t":1700000000000,"p":{"result":[""" +
                """{"id":177013,"media_id":"987654","title":{"english":"Sample Title","pretty":"Sample Title"},""" +
                """"images":{"pages":[{"t":"j","w":1280,"h":1800},{"t":"j","w":1280,"h":1800}]},""" +
                """"tags":[{"id":35762,"type":"tag","name":"sole female","count":100000},""" +
                """{"id":12227,"type":"language","name":"english","count":90000},""" +
                """{"id":33172,"type":"category","name":"doujinshi","count":200000}]}]}}"""
            ).encodeToByteArray()

        val rawFrame = MetaLz4Codec.compressFrame(sampleJson)
        assertTrue(MetaLz4Codec.isLz4Frame(rawFrame))
        assertFalse(MetaLz4Codec.isDictFrame(rawFrame))
        assertTrue(rawFrame.size < sampleJson.size)
        val rawDecoded = MetaLz4Codec.decompressAuto(rawFrame)
        assertNotNull(rawDecoded)
        assertEquals(sampleJson.decodeToString(), rawDecoded.decodeToString())

        val dictFrame = MetaLz4Codec.compressJsonFrame(sampleJson)
        assertTrue(MetaLz4Codec.isLz4Frame(dictFrame))
        assertTrue(MetaLz4Codec.isDictFrame(dictFrame))
        assertTrue(dictFrame.size <= rawFrame.size)
        val dictDecoded = MetaLz4Codec.decompressAuto(dictFrame)
        assertNotNull(dictDecoded)
        assertEquals(sampleJson.decodeToString(), dictDecoded.decodeToString())

        val tiny = "small".encodeToByteArray()
        val unframed = MetaLz4Codec.compressJsonFrame(tiny)
        assertEquals("small", unframed.decodeToString())
        assertEquals("small", MetaLz4Codec.decompressAuto(unframed)?.decodeToString())

        val dosBomb = byteArrayOf('M'.code.toByte(), 'L'.code.toByte(), 'Z'.code.toByte(), '4'.code.toByte(), 0x7F, 0x00, 0x00, 0x00, 0x10)
        assertNull(MetaLz4Codec.decompressAuto(dosBomb))

        val truncatedHeader = byteArrayOf('M'.code.toByte(), 'L'.code.toByte(), 'Z'.code.toByte(), '5'.code.toByte(), 0x00, 0x00)
        assertNull(MetaLz4Codec.decompressAuto(truncatedHeader))
    }

    @Test
    fun imageHeaderProberDetectsHeadersAndTailTruncationViaOkio() {
        val png = ByteArray(40)
        png[0] = 0x89.toByte(); png[1] = 0x50; png[2] = 0x4E; png[3] = 0x47
        png[4] = 0x0D; png[5] = 0x0A; png[6] = 0x1A; png[7] = 0x0A
        png[12] = 'I'.code.toByte(); png[13] = 'H'.code.toByte(); png[14] = 'D'.code.toByte(); png[15] = 'R'.code.toByte()
        png[18] = 0x04; png[19] = 0xB0.toByte()
        png[22] = 0x06; png[23] = 0x40
        png[25] = 6
        val pngInfo = ImageHeaderProber.probeBuffer(png)
        assertNotNull(pngInfo)
        assertEquals(ProbedImageFormat.PNG, pngInfo.format)
        assertEquals(1200, pngInfo.width)
        assertEquals(1600, pngInfo.height)
        assertTrue(pngInfo.hasAlpha)

        val webp = ByteArray(30)
        webp[0] = 'R'.code.toByte(); webp[1] = 'I'.code.toByte(); webp[2] = 'F'.code.toByte(); webp[3] = 'F'.code.toByte()
        webp[4] = 22
        webp[8] = 'W'.code.toByte(); webp[9] = 'E'.code.toByte(); webp[10] = 'B'.code.toByte(); webp[11] = 'P'.code.toByte()
        webp[12] = 'V'.code.toByte(); webp[13] = 'P'.code.toByte(); webp[14] = '8'.code.toByte(); webp[15] = 'X'.code.toByte()
        webp[20] = 0x12
        webp[24] = 0x8F.toByte(); webp[25] = 0x02; webp[26] = 0x00
        webp[27] = 0xEF.toByte(); webp[28] = 0x03; webp[29] = 0x00
        val webpInfo = ImageHeaderProber.probeBuffer(webp)
        assertNotNull(webpInfo)
        assertEquals(ProbedImageFormat.WEBP, webpInfo.format)
        assertEquals(656, webpInfo.width)
        assertEquals(1008, webpInfo.height)
        assertTrue(webpInfo.isAnimated)
        assertTrue(webpInfo.hasAlpha)

        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("prober_test")
        try {
            val validJpgPath = root / "valid.jpg"
            val validJpg = ByteArray(64)
            validJpg[0] = 0xFF.toByte(); validJpg[1] = 0xD8.toByte(); validJpg[2] = 0xFF.toByte(); validJpg[3] = 0xE0.toByte()
            validJpg[4] = 0; validJpg[5] = 2
            validJpg[6] = 0xFF.toByte(); validJpg[7] = 0xC0.toByte(); validJpg[8] = 0; validJpg[9] = 11; validJpg[10] = 8
            validJpg[11] = 0x02; validJpg[12] = 0x80.toByte(); validJpg[13] = 0x01; validJpg[14] = 0xE0.toByte()
            validJpg[62] = 0xFF.toByte(); validJpg[63] = 0xD9.toByte()
            fs.write(validJpgPath) { write(validJpg) }

            val validProbed = ImageHeaderProber.probeFile(validJpgPath, fs = fs, verifyTail = true)
            assertNotNull(validProbed)
            assertEquals(ProbedImageFormat.JPEG, validProbed.format)
            assertEquals(480, validProbed.width)
            assertEquals(640, validProbed.height)
            assertTrue(validProbed.isTailVerified)
            assertFalse(validProbed.isTruncated)

            val truncJpgPath = root / "trunc.jpg"
            validJpg[62] = 0x00; validJpg[63] = 0x00
            fs.write(truncJpgPath) { write(validJpg) }
            val truncProbed = ImageHeaderProber.probeFile(truncJpgPath, fs = fs, verifyTail = true)
            assertNotNull(truncProbed)
            assertFalse(truncProbed.isTailVerified)
            assertTrue(truncProbed.isTruncated)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun smartBorderCropAnalyzerTrimsWhiteMarginsAndDetectsSpreadGutter() {
        val w = 100
        val h = 120
        val pagePixels = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val off = (y * w + x) * 4
                val ink = x in 14..85 && y in 16..103
                val c = if (ink) 20.toByte() else 252.toByte()
                pagePixels[off] = c
                pagePixels[off + 1] = c
                pagePixels[off + 2] = c
                pagePixels[off + 3] = 255.toByte()
            }
        }
        val crop = SmartBorderCropAnalyzer.analyzeRgba8888(pagePixels, w, h)
        assertTrue(crop.isCropped)
        assertTrue(crop.leftFrac > 0.05f)
        assertTrue(crop.rightFrac < 0.95f)
        assertTrue(crop.topFrac > 0.05f)
        assertTrue(crop.bottomFrac < 0.95f)

        val sw = 200
        val sh = 100
        val spreadPixels = ByteArray(sw * sh * 4)
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                val off = (y * sw + x) * 4
                val ink = x in 4..92 || x in 108..195
                val c = if (ink) 15.toByte() else 254.toByte()
                spreadPixels[off] = c
                spreadPixels[off + 1] = c
                spreadPixels[off + 2] = c
                spreadPixels[off + 3] = 255.toByte()
            }
        }
        val spread = SmartBorderCropAnalyzer.analyzeRgba8888(spreadPixels, sw, sh)
        assertTrue(spread.isWideSpread)
        assertTrue(spread.hasCleanGutter)
        assertTrue(spread.gutterXFrac in 0.42f..0.58f)
    }

    @Test
    fun tagUtf8FoldingScoredSearchAndEntityHistogramSwapMergeWorkInFallback() = runTest {
        val tags = listOf(
            Tag(10, "cafe", 500, TagType.TAG),
            Tag(11, "sole female", 150000, TagType.TAG),
            Tag(12, "full color", 80000, TagType.TAG)
        )
        val tagIndex = PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(tags) },
            hydrateTagsByIds = { ids -> tags.filter { it.id in ids }.associateBy { it.id } },
            isNativeAvailable = { false }
        )
        assertEquals(3, tagIndex.ensureLoaded())
        assertEquals(80000, tagIndex.lookupGlobalCount(TagType.TAG, "full color"))

        val scored = tagIndex.searchTagsWithScores("café", limit = 5)
        assertEquals(listOf(10), scored.map { it.tag.id })
        assertTrue(scored[0].baseScore > 0)

        val g1 = LocalGalleryItem(
            id = 101,
            folderPath = "/tmp/101",
            folderName = "101",
            title = "One",
            coverFilePath = "",
            pageFiles = listOf(Page(0, "file:///1.jpg")),
            uploadDateMillis = 0L,
            lastModifiedMillis = 0L,
            favoriteCount = 0,
            tags = TagList.fromFlatList(listOf(Tag(1, "miku hatsune", 1000, TagType.CHARACTER))),
            language = Language.ENGLISH,
            hasNomediaMetadata = true,
            detail = null,
            sortTitle = "one",
            sortDateMillis = 0L,
            sortPageCount = 1,
            sortArtist = "",
            sortGroup = ""
        )
        val g2 = g1.copy(
            id = 102,
            folderPath = "/tmp/102",
            folderName = "102",
            tags = TagList.fromFlatList(listOf(Tag(2, "hatsune miku", 1000, TagType.CHARACTER)))
        )

        val galleryIndex = PascalGallerySearchIndex(isNativeAvailable = { false })
        val hist = galleryIndex.computeLocalEntityHistogram(
            fieldIdx = CompactGalleryCorpus.FIELD_CHARACTER,
            localItems = listOf(g1, g2),
            topK = 10,
            mergeNameSwaps = true
        )
        assertEquals(1, hist.size)
        assertEquals(2, hist[0].count)

        val prefixHits = galleryIndex.searchSummaries(
            corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
            query = "#10",
            items = listOf(
                GallerySummary(101, title = "Alpha", thumbnailUrl = ""),
                GallerySummary(102, title = "Beta", thumbnailUrl = ""),
                GallerySummary(205, title = "Gamma", thumbnailUrl = "")
            )
        )
        assertEquals(setOf(101, 102), prefixHits.map { it.id }.toSet())
    }
}
