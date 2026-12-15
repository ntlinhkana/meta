package com.kana.meta.data

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.LocalLibrarySnapshotEntry
import com.kana.meta.data.storage.LocalLibrarySnapshotStore
import com.kana.meta.platform.PlatformFs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalLibrarySnapshotStoreTest {

    @Test
    fun binarySnapshotRoundtripsUnicodeTagsPagesAndDiscardsCorruptFiles() {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("snapshot_store_test")
        try {
            val snapPath = root / LocalLibrarySnapshotStore.SNAPSHOT_FILE_NAME
            val store = LocalLibrarySnapshotStore(snapPath, fs)

            val entries = listOf(
                LocalLibrarySnapshotEntry(
                    dirPath = (root / "Download" / "Test_Gallery").toString(),
                    dirMtimeSec = 1_700_000_123L,
                    nomediaMtimeSec = 1_700_000_120L,
                    galleryId = 512345,
                    mediaId = 2900111,
                    uploadDateMillis = 1_699_000_000_000L,
                    favoriteCount = 420,
                    expectedTotalPages = 12,
                    hasNomediaMetadata = true,
                    titlePretty = "Pretty Title ★",
                    titleEnglish = "[ShindoL] English Title",
                    titleJapanese = "日本語タイトル",
                    coverRelativeName = "001.jpg",
                    pageNumbers = intArrayOf(1, 2, 10),
                    pageRelativeNames = listOf("001.jpg", "002.webp", "010.png"),
                    tags = TagList.fromFlatList(
                        listOf(
                            Tag(1, "shindol", 2500, TagType.ARTIST),
                            Tag(2, "full color", 82000, TagType.TAG)
                        )
                    )
                )
            )
            store.saveEntries(entries)
            assertTrue(fs.exists(snapPath))

            val loaded = store.loadEntries()
            assertEquals(1, loaded.size)
            val got = loaded[0]
            assertEquals(512345, got.galleryId)
            assertEquals(1_700_000_123L, got.dirMtimeSec)
            assertEquals("日本語タイトル", got.titleJapanese)
            assertEquals(listOf("001.jpg", "002.webp", "010.png"), got.pageRelativeNames)
            assertEquals(listOf(1, 2, 10), got.pageNumbers.toList())
            assertEquals("shindol", got.tags.forType(TagType.ARTIST).firstOrNull()?.name)

            val item = got.toLocalGalleryItem(TitleType.JAPANESE)
            assertEquals("日本語タイトル", item.title)
            assertEquals(3, item.pageFiles.size)

            fs.write(snapPath) { writeUtf8("CORRUPT_HEADER_DATA_BYTES") }
            val afterCorrupt = store.loadEntries()
            assertTrue(afterCorrupt.isEmpty())
            assertFalse(fs.exists(snapPath))
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun incrementalScannerReusesUnchangedEntriesAndHydratesColdStartIndexFromSnapshot() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("inc_scan_test")
        try {
            val downloadDir = root / "Download"
            val gDir = downloadDir / "Sample_612345"
            fs.createDirectories(gDir)
            fs.write(gDir / ".612345") { }
            fs.write(gDir / ".nomedia") {
                writeUtf8(
                    """{"id":612345,"media_id":"9911","num_pages":2,"title":{"pretty":"Incremental Title","english":"Incremental English","japanese":"インクリメンタル"},"tags":[{"id":7,"name":"sole female","type":"tag","count":206097}]}"""
                )
            }
            fs.write(gDir / "002.webp") { writeUtf8("webp-bytes-page-2") }
            fs.write(gDir / "001.jpg") { writeUtf8("jpg-bytes-page-1") }

            val snapPath = root / LocalLibrarySnapshotStore.SNAPSHOT_FILE_NAME
            val store = LocalLibrarySnapshotStore(snapPath, fs)
            val scanner = LocalLibraryScanner(storageTree = null, fs = fs)

            val firstScan = scanner.scanIncremental(
                downloadDirs = listOf(downloadDir),
                existingByPath = emptyMap(),
                preferredTitle = TitleType.PRETTY
            )
            assertEquals(1, firstScan.items.size)
            assertEquals(1, firstScan.scannedFolderCount)
            assertTrue(firstScan.mutated)
            assertEquals("Incremental Title", firstScan.items[0].title)
            assertEquals(612345, firstScan.items[0].id)
            assertEquals(2, firstScan.items[0].pageFiles.size)
            assertTrue(firstScan.items[0].pageFiles[0].localPath?.endsWith("001.jpg") == true)

            store.saveEntries(firstScan.entries)

            val existingMap = firstScan.entries.associateBy { it.dirPath }
            val secondScan = scanner.scanIncremental(
                downloadDirs = listOf(downloadDir),
                existingByPath = existingMap,
                preferredTitle = TitleType.PRETTY,
                skipUnchangedMaterialization = true
            )
            assertFalse(secondScan.mutated)
            assertEquals(0, secondScan.scannedFolderCount)

            val hydratedIndex = LocalLibraryIndex(
                downloadDirsProvider = { listOf(downloadDir) },
                findFolderById = { null },
                scanner = scanner,
                titleTypeProvider = { TitleType.JAPANESE },
                snapshotStore = store,
                fs = fs
            )
            hydratedIndex.hydrateSnapshotNowForTest()
            assertTrue(hydratedIndex.hasHydratedOrScanned.value)
            assertTrue(612345 in hydratedIndex.downloadedIds.value)
            assertEquals("インクリメンタル", hydratedIndex.items.value.firstOrNull()?.title)
            assertNotNull(hydratedIndex.getPagePath(612345, 2))
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }
}
