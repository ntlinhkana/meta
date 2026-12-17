package com.kana.meta.data

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.MetaPlatformPaths
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SqliteV15AndBackupRoundtripTest {

    private fun testPaths(root: Path): MetaPlatformPaths = object : MetaPlatformPaths {
        override val documentsDir: Path = root / "Documents"
        override val appSupportDir: Path = root / "AppSupport"
        override val cacheDir: Path = root / "Caches"
        override val databasePath: Path = appSupportDir / "Entries.db"
        override val bundleId: String = "com.kana.meta"
        override val osApiLevel: Int = 34
        override val isIos: Boolean = true
    }

    private fun sampleDetail(id: Int = 177013): GalleryDetail = GalleryDetail(
        id = id,
        mediaId = 987654,
        titlePretty = "Editorial Sample $id",
        titleEnglish = "[Artist] Editorial Sample $id (English)",
        titleJapanese = "日本語タイトル $id",
        favoriteCount = 4200,
        uploadDateMillis = 1_700_000_000_000L,
        pageCount = 2,
        coverUrl = "https://t.nhentai.net/galleries/987654/cover.webp.webp",
        thumbnailUrl = "https://t.nhentai.net/galleries/987654/thumb.webp",
        pages = listOf(
            Page(0, "https://i.nhentai.net/galleries/987654/1.webp", width = 1280, height = 1800),
            Page(1, "https://i.nhentai.net/galleries/987654/2.jpg", width = 1280, height = 1800)
        ),
        tags = TagList.fromFlatList(
            listOf(
                Tag(12227, "english", 100000, TagType.LANGUAGE),
                Tag(20905, "full color", 82000, TagType.TAG),
                Tag(7001, "shindol", 50, TagType.ARTIST)
            )
        ),
        language = Language.ENGLISH
    )

    @Test
    fun sqliteV15SchemaPragmasChunkedQueriesAndBackupRoundtrip() = runTest {
        val tmp = PlatformFs.createTempDir("meta_db_test")
        try {
            val paths = testPaths(tmp)
            val helper = EntriesDatabaseHelper(paths.databasePath)
            val db = MetaDatabase(helper)

            assertEquals(15, db.db.querySingleInt("PRAGMA user_version"))
            assertEquals("delete", db.db.querySingleString("PRAGMA journal_mode")?.lowercase())
            assertEquals(0, db.db.querySingleInt("PRAGMA foreign_keys"))

            val tables = HashSet<String>()
            db.db.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'") { row ->
                tables.add(row.getString(0).orEmpty())
            }
            assertEquals(EntriesDatabaseHelper.CANONICAL_TABLES, tables)

            val indices = HashSet<String>()
            db.db.query("SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='Tags'") { row ->
                indices.add(row.getString(0).orEmpty())
            }
            assertTrue(indices.containsAll(EntriesDatabaseHelper.CANONICAL_TAG_INDICES))

            val seededStatuses = db.getAllStatuses()
            assertEquals(6, seededStatuses.size)

            val bulkTags = (1..1250).map { i ->
                Tag(id = 100_000 + i, name = "bulk_tag_$i", count = 1300 - i, type = TagType.TAG)
            }
            db.updateTagStatus(bulkTags.first(), TagStatus.ACCEPTED)
            db.bulkUpsertScrapedTags(bulkTags)
            val fetched = db.getTagsByIds(bulkTags.map { it.id })
            assertEquals(1250, fetched.size)
            assertEquals(TagStatus.ACCEPTED, fetched[bulkTags.first().id]?.status)

            val detail = sampleDetail(177013)
            db.addFavorite(detail)
            assertTrue(db.isFavorite(177013))
            assertEquals(1, db.getFavoriteCount())
            val favPage = db.getFavoritesPage("", false, TitleType.PRETTY, 25, 0)
            assertEquals(1, favPage.size)
            assertEquals("Editorial Sample 177013", favPage.first().title)

            db.setResumePage(177013, 2)
            assertEquals(2, db.getResumePage(177013))
            db.addHistory(detail.toSummary(), configuredCap = 50)
            assertEquals(1, db.getHistoryCount())
            db.setGalleryStatus(detail, ReadingStatus("Reading", 0x7F0000FF))
            assertEquals("Reading", db.getStatusForGallery(177013)?.name)

            val settingsPrefs = InMemoryKeyValueStore()
            val settingsStore = SettingsStore(settingsPrefs, paths)
            settingsStore.setThemeMode(ThemeMode.AMOLED)
            settingsStore.setDefaultSortType(SortType.POPULAR_WEEKLY)
            settingsStore.setUseRtl(true)

            val historyPrefs = InMemoryKeyValueStore()
            val scrapedPrefs = InMemoryKeyValueStore()
            val searchStore = SearchHistoryStore(historyPrefs, scrapedPrefs)
            searchStore.setTagMinCount(42)

            val backupPath = tmp / "Meta_Backup.zip"
            val exporter = BackupManager(db, settingsStore, searchStore)
            val expRes = exporter.exportToPath(backupPath)
            assertTrue(expRes.success, expRes.message)
            assertEquals(11, expRes.restoredTables)
            db.close()

            val paths2 = testPaths(tmp / "restored")
            val helper2 = EntriesDatabaseHelper(paths2.databasePath)
            val db2 = MetaDatabase(helper2)
            val settings2 = SettingsStore(InMemoryKeyValueStore(), paths2)
            val search2 = SearchHistoryStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val importer = BackupManager(db2, settings2, search2)
            val impRes = importer.importFromPath(backupPath)
            assertTrue(impRes.success, impRes.message)
            assertEquals(11, impRes.restoredTables)

            assertTrue(db2.isFavorite(177013))
            assertEquals(2, db2.getResumePage(177013))
            assertEquals(1, db2.getHistoryCount())
            assertEquals("Reading", db2.getStatusForGallery(177013)?.name)
            val restoredDetail = db2.getGalleryById(177013)
            assertNotNull(restoredDetail)
            assertTrue(restoredDetail.coverUrl.endsWith("/cover.webp.webp"))
            assertEquals(ThemeMode.AMOLED, settings2.current.themeMode)
            assertEquals(SortType.POPULAR_WEEKLY, settings2.current.defaultSortType)
            assertTrue(settings2.current.useRtl)
            assertEquals(42, search2.tagMinCount.value)
            db2.close()
        } finally {
            PlatformFs.deleteRecursively(tmp)
        }
    }

    @Test
    fun storageTreeLocalLibraryScannerAndStoreZipRoundtrip() = runTest {
        val tmp = PlatformFs.createTempDir("meta_storage_test")
        try {
            val paths = testPaths(tmp)
            val settings = SettingsStore(InMemoryKeyValueStore(), paths)
            val tree = StorageTree(settings, paths)
            tree.ensureDirectories()
            assertEquals(tree.mainFolder / "Download", StorageTree.downloadDirForRoot(paths.documentsDir))
            assertEquals(tree.mainFolder / "Download", StorageTree.downloadDirForRoot(tree.mainFolder))

            val detail = sampleDetail(543210)
            val folder = tree.allocateDownloadFolder("Editorial Sample 543210", detail.id)
            val scanner = LocalLibraryScanner(tree)
            scanner.writeNomediaMetadata(folder, detail)
            PlatformFs.atomicWriteBytes(folder / "001.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            PlatformFs.atomicWriteBytes(folder / "002.webp", byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x10, 0x00))

            assertNotNull(tree.findGalleryFolder(543210))
            assertEquals(2, scanner.countOnDiskPages(folder))
            val scanned = scanner.scanFolder()
            assertEquals(1, scanned.size)
            assertEquals(543210, scanned.first().id)
            assertTrue(scanned.first().hasNomediaMetadata)
            assertEquals(Language.ENGLISH, scanned.first().language)

            val storeZip = tmp / "manga_store.zip"
            PlatformZip.writeZip(storeZip) { writer ->
                writer.writeEntryFile("001.jpg", folder / "001.jpg", ZipCompression.STORE)
                writer.writeEntryFile("002.webp", folder / "002.webp", ZipCompression.STORE)
            }
            val readBack = LinkedHashMap<String, Int>()
            PlatformZip.readZipEntries(storeZip) { name, readBytes ->
                readBack[name] = readBytes().size
            }
            assertEquals(mapOf("001.jpg" to 4, "002.webp" to 6), readBack)

            val randomStore = RandomHistoryStore(tmp / "meta_random_history.json")
            randomStore.record(detail, TitleType.PRETTY, rolledAtMs = 1000L)
            assertEquals(1, randomStore.items.value.size)
            val reloadedRandom = RandomHistoryStore(tmp / "meta_random_history.json")
            assertEquals(543210, reloadedRandom.items.value.first().id)
            reloadedRandom.remove(543210)
            assertFalse(reloadedRandom.items.value.any { it.id == 543210 })
        } finally {
            PlatformFs.deleteRecursively(tmp)
        }
    }

    @Test
    fun loadGalleryBadgesAndFusedUpsertGalleryAndHistoryWorkCleanly() = runTest {
        val tmp = PlatformFs.createTempDir("meta_badges_fused_test")
        try {
            val dbPath = tmp / "Entries.db"
            val helper = EntriesDatabaseHelper(dbPath)
            val db = MetaDatabase(helper)
            val detail = sampleDetail(314159)
            val countAfterFused = db.upsertGalleryAndRecordHistory(
                detail = detail,
                summary = detail.toSummary(TitleType.PRETTY),
                configuredCap = 50
            )
            assertEquals(1, countAfterFused)
            db.addFavorite(detail)
            db.setResumePage(314159, 4)
            db.setGalleryStatus(detail, ReadingStatus("Reading", 0xFF2196F3.toInt()))
            db.addPendingDownload(detail, 1, 5)

            val badges = db.loadGalleryBadges(314159)
            assertTrue(badges.isFavorite)
            assertEquals(4, badges.resumePage)
            assertEquals("Reading", badges.currentStatus?.name)
            assertTrue(badges.allStatuses.any { it.name == "Reading" })
            assertTrue(badges.isPendingDownload)
            db.close()
        } finally {
            PlatformFs.deleteRecursively(tmp)
        }
    }
}
