package com.kana.meta

import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.cache.MetaLz4Codec
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.reader.ProbedImageFormat
import com.kana.meta.data.storage.DownloadRootStatus
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.tags.CompactGalleryCorpus
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.test.runTest
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.toLowerHexString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IosPascalCoreNativeTest {

    @Test
    fun pascalEngineIsAvailableAndReportsFpcVersion() {
        assertTrue(PascalEngine.isAvailable, "PascalEngine must be active on iOS ARM64")
        val info = PascalEngine.engineInfo()
        assertTrue(info.contains("FPC 3.2.4"), "Unexpected engineInfo: $info")
    }

    @Test
    fun pascalSha256MatchesAllNistVectorsAndThroughput() {
        val emptyHex = assertNotNull(PascalEngine.sha256(ByteArray(0))).toLowerHexString()
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", emptyHex)

        val abcHex = assertNotNull(PascalEngine.sha256("abc".encodeToByteArray())).toLowerHexString()
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", abcHex)

        val twoBlockHex = assertNotNull(
            PascalEngine.sha256("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray())
        ).toLowerHexString()
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", twoBlockHex)

        val millionA = ByteArray(1_000_000) { 'a'.code.toByte() }
        val millionHex = assertNotNull(PascalEngine.sha256(millionA)).toLowerHexString()
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", millionHex)

        val t0 = PlatformTime.currentTimeMillis()
        repeat(8) {
            assertNotNull(PascalEngine.sha256(millionA))
        }
        val elapsedMs = (PlatformTime.currentTimeMillis() - t0).coerceAtLeast(1L)
        val mbPerSec = (8.0 * 1_000_000.0 / (1024.0 * 1024.0)) / (elapsedMs / 1000.0)
        println("IOS_PASCAL_SHA256_MB_PER_SEC=${mbPerSec.toInt()}")
    }

    @Test
    fun pascalFuzzySearchFixesAllThreeBugsAndHandles86kVariedCorpus() {
        val sample = listOf(
            Tag(1, "sole female", 206097, TagType.TAG),
            Tag(2, "sole male", 184731, TagType.TAG),
            Tag(3, "lalala", 5000, TagType.TAG),
            Tag(4, "female male", 1000, TagType.TAG),
            Tag(5, "female", 50000, TagType.TAG),
            Tag(6, "schoolgirl uniform", 68000, TagType.TAG),
            Tag(7, "kuro shiro", 900, TagType.ARTIST),
            Tag(8, "mikoto", 15, TagType.ARTIST),
            Tag(9, "mikoto", 20, TagType.GROUP),
            Tag(10, "mikoto", 5000, TagType.CHARACTER),
            Tag(11, "mikoto", 90000, TagType.TAG),
            Tag(12, "mikoto alpha", 85000, TagType.TAG),
            Tag(13, "full color", 95000, TagType.TAG),
            Tag(14, "face", 200000, TagType.TAG),
            Tag(15, "safe", 200000, TagType.TAG),
            Tag(16, "shindol", 2500, TagType.ARTIST),
            Tag(17, "loli", 160000, TagType.TAG),
            Tag(18, "miku hatsune", 620, TagType.CHARACTER)
        )
        val corpus = CompactTagCorpus.fromTags(sample)
        val loaded = PascalEngine.loadTagIndex(corpus.ids, corpus.types, corpus.counts, corpus.nameOffsets, corpus.nameBytes)
        assertEquals(sample.size, loaded)
        assertEquals(sample.size, PascalEngine.getTagIndexCount())

        val fcHits = PascalEngine.searchTags("fc".encodeToByteArray(), -1, 0, 5)
        assertTrue(fcHits.isNotEmpty() && fcHits[0] == 13, "Acronym fc must rank 'full color' #1 ahead of 'face'")

        val sfHits = PascalEngine.searchTags("sf".encodeToByteArray(), -1, 0, 5)
        assertTrue(sfHits.isNotEmpty() && sfHits[0] == 1, "Acronym sf must rank 'sole female' #1 ahead of 'safe'")

        val osaHits = PascalEngine.searchTags("shindlo".encodeToByteArray(), -1, 0, 5)
        assertTrue(osaHits.isNotEmpty() && osaHits[0] == 16, "OSA transposition shindlo must rank 'shindol' #1")

        val swappedHits = PascalEngine.searchTags("hatsune miku".encodeToByteArray(), -1, 0, 5)
        assertTrue(swappedHits.isNotEmpty() && swappedHits[0] == 18, "Swapped name hatsune miku must rank 'miku hatsune' #1")

        val bug1 = PascalEngine.searchTags("lallala".encodeToByteArray(), -1, 0, 5)
        assertTrue(bug1.contains(3), "Bug 1 regression failed on iOS Pascal core")

        val bug2 = PascalEngine.searchTags("male".encodeToByteArray(), -1, 0, 10)
        val idxFemaleMale = bug2.indexOf(4)
        val idxFemale = bug2.indexOf(5)
        assertTrue(idxFemaleMale in 0 until idxFemale, "Bug 2 regression failed on iOS Pascal core")

        val bug3 = PascalEngine.searchTags("schoolgg".encodeToByteArray(), -1, 0, 5)
        assertTrue(bug3.contains(6), "Bug 3 regression failed on iOS Pascal core")

        val multi = PascalEngine.searchTags("shiro kuro".encodeToByteArray(), -1, 0, 5)
        assertTrue(multi.isNotEmpty() && multi[0] == 7, "Multi-token search failed on iOS Pascal core")

        val cross = PascalEngine.searchTags("mikoto".encodeToByteArray(), -1, 0, 4).toSet()
        assertTrue(cross.containsAll(setOf(8, 9, 10, 11)), "Cross-type collision diversity failed: $cross")

        val wordsA = arrayOf(
            "sakura", "hikari", "yume", "kuro", "shiro", "akane", "haruka", "mitsuki",
            "ren", "sora", "kaede", "minato", "tsubasa", "aoi", "kanade", "rin"
        )
        val wordsB = arrayOf(
            "atelier", "studio", "project", "works", "circle", "maid", "uniform", "ribbon",
            "witch", "knight", "shrine", "summer", "winter", "dream", "story", "fantasy"
        )
        val benchTags = ArrayList<Tag>(86_411)
        for (t in sample) benchTags.add(t)
        for (i in sample.size until 86_411) {
            val type = TagType.fromId((i % 7) + 1)
            val name = "${wordsA[i and 15]} ${wordsB[(i ushr 4) and 15]} $i"
            benchTags.add(Tag(1000 + i, name, (i * 37) % 150_000, type))
        }
        val benchCorpus = CompactTagCorpus.fromTags(benchTags)
        val benchLoaded = PascalEngine.loadTagIndex(
            benchCorpus.ids,
            benchCorpus.types,
            benchCorpus.counts,
            benchCorpus.nameOffsets,
            benchCorpus.nameBytes
        )
        assertEquals(86_411, benchLoaded)

        val benchQueries = arrayOf("loli", "fc", "sf", "shindlo", "color full", "full collor", "hatsune miku")
        val expectedIds = intArrayOf(17, 13, 1, 16, 13, 13, 18)
        for (idx in benchQueries.indices) {
            val hits = PascalEngine.searchTags(benchQueries[idx].encodeToByteArray(), -1, 0, 36)
            assertTrue(hits.isNotEmpty() && hits[0] == expectedIds[idx], "86k Rank #1 failed for '${benchQueries[idx]}'")
        }
        val t0 = PlatformTime.currentTimeMillis()
        for (round in 0 until 21) {
            val hits = PascalEngine.searchTags(benchQueries[round % benchQueries.size].encodeToByteArray(), -1, 0, 36)
            assertTrue(hits.isNotEmpty())
        }
        val avgMs = (PlatformTime.currentTimeMillis() - t0).toDouble() / 21.0
        println("IOS_PASCAL_86K_AVG_MS=$avgMs")
        assertTrue(avgMs < 25.0, "86k iOS Pascal fuzzy latency too high: ${avgMs}ms")

        PascalEngine.clearTagIndex()
        assertEquals(0, PascalEngine.getTagIndexCount())
    }

    @Test
    fun pascalGalleryMultiCorpusSearchQualifiersExclusionsAndSwappedNames() = runTest {
        val g1 = GallerySummary(
            id = 177013,
            title = "Metamorphosis",
            thumbnailUrl = "",
            pageCount = 225,
            language = Language.ENGLISH,
            tags = TagList.fromFlatList(
                listOf(
                    Tag(1, "shindol", 2500, TagType.ARTIST),
                    Tag(2, "doujinshi", 90000, TagType.CATEGORY),
                    Tag(3, "english", 120000, TagType.LANGUAGE),
                    Tag(4, "full color", 80000, TagType.TAG)
                )
            ),
            searchTitles = GallerySummary.combineSearchTitles("Metamorphosis", "[ShindoL] Henshin", "変身")
        )
        val g2 = GallerySummary(
            id = 412345,
            title = "Summer Anthology",
            thumbnailUrl = "",
            pageCount = 48,
            language = Language.ENGLISH,
            tags = TagList.fromFlatList(
                listOf(
                    Tag(10, "studio alpha", 500, TagType.GROUP),
                    Tag(11, "miku hatsune", 15000, TagType.CHARACTER),
                    Tag(12, "doujinshi", 90000, TagType.CATEGORY)
                )
            ),
            searchTitles = "Summer Anthology"
        )
        val g3 = GallerySummary(
            id = 691551,
            title = "Witch Hat Atelier Side Story",
            thumbnailUrl = "",
            pageCount = 32,
            language = Language.CHINESE,
            tags = TagList.fromFlatList(
                listOf(
                    Tag(20, "circle beta", 400, TagType.GROUP),
                    Tag(21, "manga", 60000, TagType.CATEGORY),
                    Tag(22, "western", 3000, TagType.TAG)
                )
            ),
            searchTitles = "Witch Hat Atelier Side Story | とんがり帽子のアトリエ"
        )

        val index = PascalGallerySearchIndex(isNativeAvailable = { true })
        val items = listOf(g1, g2, g3)
        assertEquals(3, index.indexSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, items))
        assertEquals(3, index.indexSummaries(PascalGallerySearchIndex.CORPUS_HISTORY, items.reversed()))

        val crossHits = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "shindlo english", items)
        assertEquals(listOf(177013), crossHits.map { it.id })

        val swappedHits = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "character:\"hatsune miku\"", items)
        assertEquals(listOf(412345), swappedHits.map { it.id })

        val excludedHits = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "group:\"circle beta\" -western", items)
        assertTrue(excludedHits.isEmpty())

        val directId = index.searchSummaries(PascalGallerySearchIndex.CORPUS_HISTORY, "#691551", items)
        assertEquals(listOf(691551), directId.map { it.id })

        index.clearCorpus(PascalGallerySearchIndex.CORPUS_FAVORITES)
        assertEquals(0, index.indexedCount(PascalGallerySearchIndex.CORPUS_FAVORITES))
        assertEquals(3, index.indexedCount(PascalGallerySearchIndex.CORPUS_HISTORY))
        index.clearCorpus(PascalGallerySearchIndex.CORPUS_HISTORY)
    }

    @Test
    fun pascalDarwinPosixScannerListsRootDirsAndScansGalleryBatch() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("ios_pascal_scanner_test")
        try {
            val downloadDir = root / "Download"
            val galleryDir = downloadDir / "Sample_Darwin_712345"
            fs.createDirectories(galleryDir)
            fs.write(galleryDir / ".712345") { }
            fs.write(galleryDir / ".nomedia") {
                writeUtf8("""{"id":712345,"num_pages":3,"title":{"pretty":"Test Darwin Gallery","english":"Test Darwin Gallery"}}""")
            }
            fs.write(galleryDir / "002.webp") { writeUtf8("webp-p2") }
            fs.write(galleryDir / "001.jpg") { writeUtf8("jpg-p1") }
            fs.write(galleryDir / "cover.png") { writeUtf8("png-cover") }

            val rawDirs = PascalEngine.listDownloadRootDirs(downloadDir.toString().encodeToByteArray())
            assertNotNull(rawDirs, "Darwin Pascal listDownloadRootDirs must return a buffer")
            assertTrue(rawDirs.size >= 4)

            val scanner = LocalLibraryScanner(storageTree = null, fs = fs)
            val subdirs = scanner.listRootSubdirsFast(downloadDir)
            assertEquals(1, subdirs.size)
            assertEquals("Sample_Darwin_712345", subdirs[0].dirName)
            assertTrue(subdirs[0].mtimeSec > 0L, "TDarwinStat st_mtimespec.tv_sec must decode > 0 on iOS")

            val scanned = scanner.scanFolder(downloadDir, TitleType.PRETTY)
            assertEquals(1, scanned.size)
            val item = scanned[0]
            assertEquals(712345, item.id)
            assertEquals("Test Darwin Gallery", item.title)
            assertEquals(2, item.pageFiles.size)
            assertTrue(item.pageFiles[0].localPath?.endsWith("001.jpg") == true)
            assertTrue(item.pageFiles[1].localPath?.endsWith("002.webp") == true)

            val probe = scanner.probeRootSubdirs(downloadDir)
            assertEquals(DownloadRootStatus.OK_WITH_ENTRIES, probe.status)
            assertEquals(0, probe.errno)
            assertEquals(1, probe.subdirs.size)

            val validJpg = ByteArray(48)
            validJpg[0] = 0xFF.toByte(); validJpg[1] = 0xD8.toByte(); validJpg[2] = 0xFF.toByte(); validJpg[3] = 0xE0.toByte()
            validJpg[4] = 0; validJpg[5] = 2
            validJpg[6] = 0xFF.toByte(); validJpg[7] = 0xC0.toByte(); validJpg[8] = 0; validJpg[9] = 11; validJpg[10] = 8
            validJpg[11] = 0x03; validJpg[12] = 0x20; validJpg[13] = 0x02; validJpg[14] = 0x58
            validJpg[46] = 0xFF.toByte(); validJpg[47] = 0xD9.toByte()
            fs.write(galleryDir / "001.jpg") { write(validJpg) }
            scanner.invalidateCache(galleryDir.toString())

            val batchWithHeaders = scanner.scanGalleryDirsBatchFast(
                dirPaths = listOf(galleryDir.toString()),
                preferredTitle = TitleType.PRETTY,
                probeHeaders = true
            )
            assertEquals(1, batchWithHeaders.size)
            assertTrue(batchWithHeaders[0].item.totalSizeBytes >= 48L)
            assertEquals(600, batchWithHeaders[0].item.pageFiles[0].width)
            assertEquals(800, batchWithHeaders[0].item.pageFiles[0].height)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun pascalNativeV2EnginesWorkOnIosArm64() = runTest {
        assertEquals("FPC 3.2.4 (aarch64-ios, static C-ABI v2)", PascalEngine.engineInfo())
        assertTrue(PascalEngine.diagnosticSummary().startsWith("Active: FPC 3.2.4"))

        val sampleJson = (
            """{"v":1,"k":"feed:","p":{"result":[{"id":177013,"title":{"english":"Sample","pretty":"Sample"},""" +
                """"tags":[{"id":35762,"type":"tag","name":"sole female","count":100000},""" +
                """{"id":12227,"type":"language","name":"english","count":90000}]}]}}"""
            ).encodeToByteArray()
        val mlz5 = MetaLz4Codec.compressJsonFrame(sampleJson)
        assertTrue(MetaLz4Codec.isDictFrame(mlz5))
        assertEquals(sampleJson.decodeToString(), MetaLz4Codec.decompressAuto(mlz5)?.decodeToString())

        val pixels = ByteArray(100 * 120 * 4)
        for (y in 0 until 120) {
            for (x in 0 until 100) {
                val off = (y * 100 + x) * 4
                val c = if (x in 14..85 && y in 16..103) 20.toByte() else 252.toByte()
                pixels[off] = c; pixels[off + 1] = c; pixels[off + 2] = c; pixels[off + 3] = 255.toByte()
            }
        }
        val cropArr = PascalEngine.analyzePixelBufferCrop(pixels, 100, 120)
        assertNotNull(cropArr)
        assertEquals(10, cropArr.size)
        assertTrue((cropArr[6] and 8) != 0)

        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("ios_pascal_v2_probe")
        try {
            val jpgPath = root / "test.jpg"
            val jpg = ByteArray(48)
            jpg[0] = 0xFF.toByte(); jpg[1] = 0xD8.toByte(); jpg[2] = 0xFF.toByte(); jpg[3] = 0xE0.toByte()
            jpg[4] = 0; jpg[5] = 2
            jpg[6] = 0xFF.toByte(); jpg[7] = 0xC0.toByte(); jpg[8] = 0; jpg[9] = 11; jpg[10] = 8
            jpg[11] = 0x01; jpg[12] = 0xE0.toByte(); jpg[13] = 0x02; jpg[14] = 0x80.toByte()
            jpg[46] = 0xFF.toByte(); jpg[47] = 0xD9.toByte()
            fs.write(jpgPath) { write(jpg) }
            val probed = ImageHeaderProber.probeFile(jpgPath, fs = fs, verifyTail = true)
            assertNotNull(probed)
            assertEquals(ProbedImageFormat.JPEG, probed.format)
            assertEquals(640, probed.width)
            assertEquals(480, probed.height)
            assertTrue(probed.isTailVerified)
            assertFalse(probed.isTruncated)
        } finally {
            PlatformFs.deleteRecursively(root)
        }

        val scoredTags = listOf(
            Tag(10, "cafe", 500, TagType.TAG),
            Tag(11, "sole female", 100000, TagType.TAG)
        )
        val tagIndex = PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(scoredTags) },
            hydrateTagsByIds = { ids -> scoredTags.filter { it.id in ids }.associateBy { it.id } },
            isNativeAvailable = { true }
        )
        assertEquals(2, tagIndex.ensureLoaded())
        val hits = tagIndex.searchTagsWithScores("café", limit = 4)
        assertEquals(listOf(10), hits.map { it.tag.id })
        tagIndex.invalidate()

        val corpusSummaries = listOf(
            GallerySummary(101, title = "Alpha Magic Ch. 1", thumbnailUrl = "", language = Language.ENGLISH,
                tags = TagList.fromFlatList(listOf(
                    Tag(1, "shindol", 2000, TagType.ARTIST),
                    Tag(2, "vocaloid", 4000, TagType.PARODY),
                    Tag(3, "miku hatsune", 15000, TagType.CHARACTER),
                    Tag(4, "glasses", 5000, TagType.TAG)
                ))),
            GallerySummary(102, title = "Alpha Magic Ch. 2", thumbnailUrl = "", language = Language.ENGLISH,
                tags = TagList.fromFlatList(listOf(
                    Tag(1, "shindol", 2000, TagType.ARTIST),
                    Tag(2, "vocaloid", 4000, TagType.PARODY),
                    Tag(3, "miku hatsune", 15000, TagType.CHARACTER),
                    Tag(4, "glasses", 5000, TagType.TAG)
                ))),
            GallerySummary(103, title = "Unrelated Crossover", thumbnailUrl = "", language = Language.ENGLISH,
                tags = TagList.fromFlatList(listOf(
                    Tag(1, "shindol", 2000, TagType.ARTIST),
                    Tag(2, "vocaloid", 4000, TagType.PARODY),
                    Tag(5, "hatsune miku", 15000, TagType.CHARACTER),
                    Tag(4, "glasses", 5000, TagType.TAG)
                ))),
            GallerySummary(104, title = "Filler One", thumbnailUrl = "", language = Language.JAPANESE,
                tags = TagList.fromFlatList(listOf(Tag(20, "other1", 10, TagType.ARTIST), Tag(21, "sportz", 10, TagType.PARODY)))),
            GallerySummary(105, title = "Filler Two", thumbnailUrl = "", language = Language.JAPANESE,
                tags = TagList.fromFlatList(listOf(Tag(22, "other2", 10, TagType.ARTIST), Tag(23, "fantasyx", 10, TagType.PARODY)))),
            GallerySummary(106, title = "Filler Three", thumbnailUrl = "", language = Language.CHINESE,
                tags = TagList.fromFlatList(listOf(Tag(24, "other3", 10, TagType.ARTIST), Tag(25, "cyberz", 10, TagType.PARODY)))),
            GallerySummary(107, title = "Filler Four", thumbnailUrl = "", language = Language.JAPANESE,
                tags = TagList.fromFlatList(listOf(Tag(26, "other4", 10, TagType.ARTIST), Tag(27, "cooking", 10, TagType.PARODY)))),
            GallerySummary(108, title = "Filler Five", thumbnailUrl = "", language = Language.JAPANESE,
                tags = TagList.fromFlatList(listOf(Tag(28, "other5", 10, TagType.ARTIST), Tag(29, "bandx", 10, TagType.PARODY))))
        )
        val galleryIdx = PascalGallerySearchIndex(isNativeAvailable = { true })
        assertEquals(8, galleryIdx.indexSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, corpusSummaries))
        val simPacked = PascalEngine.recommendSimilarInCorpus(
            corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
            anchorGalleryId = 101,
            fieldsConcatUtf8 = null,
            fieldOffsets = null,
            maxSeries = 4,
            maxSimilar = 4
        )
        assertNotNull(simPacked)
        assertTrue(simPacked.size >= 3)
        assertEquals(1, simPacked[0])
        assertEquals(102, simPacked[2])

        val histRaw = PascalEngine.computeEntityHistogram(
            corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
            fieldIdx = CompactGalleryCorpus.FIELD_CHARACTER,
            topK = 5,
            mergeNameSwaps = true
        )
        assertNotNull(histRaw)
        assertTrue(histRaw.size >= 6)
        galleryIdx.clearCorpus(PascalGallerySearchIndex.CORPUS_FAVORITES)
    }
}
