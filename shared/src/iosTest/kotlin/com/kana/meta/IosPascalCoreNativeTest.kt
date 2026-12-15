package com.kana.meta

import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalGallerySearchIndex
import kotlinx.coroutines.test.runTest
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.toLowerHexString
import kotlin.test.Test
import kotlin.test.assertEquals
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
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }
}
