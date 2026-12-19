package com.kana.meta.data

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchiveResumeStore
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.RandomHistoryCodec
import com.kana.meta.data.prefs.RandomHistoryItem
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.data.storage.CacheHygieneManager
import com.kana.meta.data.storage.DownloadRootStatus
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.LocalLibrarySnapshotEntry
import com.kana.meta.data.storage.LocalLibrarySnapshotStore
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.MetaPlatformPaths
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone5DataStorageHygieneTest {

    private fun testPaths(root: Path): MetaPlatformPaths = object : MetaPlatformPaths {
        override val documentsDir: Path = root / "Documents"
        override val appSupportDir: Path = root / "AppSupport"
        override val cacheDir: Path = root / "Caches"
        override val databasePath: Path = appSupportDir / "Entries.db"
        override val bundleId: String = "com.kana.meta"
        override val osApiLevel: Int = 34
        override val isIos: Boolean = true
    }

    @Test
    fun bulkUpsertScrapedTagsPreservesUserStatusAndSavepointIsolatesFailure() = runTest {
        val root = PlatformFs.createTempDir("m5_db_test")
        try {
            val paths = testPaths(root)
            val helper = EntriesDatabaseHelper(paths.databasePath)
            val db = MetaDatabase(helper)

            val initialTag = Tag(id = 70001, name = "avoided_target", count = 120, type = TagType.TAG)
            db.bulkUpsertScrapedTags(listOf(initialTag))
            db.updateTagStatus(initialTag, TagStatus.AVOIDED)
            db.setOnlineBlacklistedTags(setOf(70001))

            db.bulkUpsertScrapedTags(
                listOf(Tag(id = 70001, name = "avoided_target_renamed", count = 540, type = TagType.TAG))
            )
            val statusRow = db.db.querySingleInt("SELECT status FROM Tags WHERE idTag = 70001")
            val onlineRow = db.db.querySingleInt("SELECT online FROM Tags WHERE idTag = 70001")
            val countRow = db.db.querySingleInt("SELECT count FROM Tags WHERE idTag = 70001")
            val nameRow = db.db.querySingleString("SELECT name FROM Tags WHERE idTag = 70001")
            assertEquals(TagStatus.AVOIDED.ordinal, statusRow)
            assertEquals(1, onlineRow)
            assertEquals(540, countRow)
            assertEquals("avoided_target_renamed", nameRow)

            db.db.transaction { outer ->
                outer.exec("INSERT INTO Resume(id_gallery, page) VALUES(100, 7)")
                runCatching {
                    db.db.transaction { inner ->
                        inner.exec("INSERT INTO Resume(id_gallery, page) VALUES(101, 14)")
                        error("force_savepoint_rollback")
                    }
                }
            }
            assertEquals(1, db.db.querySingleInt("SELECT COUNT(*) FROM Resume"))
            assertEquals(7, db.db.querySingleInt("SELECT page FROM Resume WHERE id_gallery = 100"))
            helper.close()
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun upsertGalleryProtectsRemotePagesFromLocalOrArchiveUris() = runTest {
        val root = PlatformFs.createTempDir("m5_gallery_guard")
        try {
            val paths = testPaths(root)
            val helper = EntriesDatabaseHelper(paths.databasePath)
            val db = MetaDatabase(helper)

            val remote = GalleryDetail(
                id = 601234,
                mediaId = 888999,
                titlePretty = "Remote Original",
                titleEnglish = "Remote Original",
                titleJapanese = "",
                favoriteCount = 50,
                uploadDateMillis = 1_700_000_000_000L,
                pageCount = 2,
                coverUrl = "https://t3.nhentai.net/galleries/888999/cover.jpg",
                thumbnailUrl = "https://t3.nhentai.net/galleries/888999/thumb.jpg",
                pages = listOf(
                    Page(0, "https://i3.nhentai.net/galleries/888999/1.jpg", width = 1000, height = 1400),
                    Page(1, "https://i3.nhentai.net/galleries/888999/2.jpg", width = 1000, height = 1400)
                ),
                tags = TagList(),
                language = Language.ENGLISH
            )
            db.upsertGallery(remote)

            val archiveOverlay = remote.copy(
                coverUrl = "meta-archive://zip?path=/tmp/x.cbz&entry=cover.jpg",
                thumbnailUrl = "meta-archive://zip?path=/tmp/x.cbz&entry=thumb.jpg",
                pages = listOf(
                    Page(0, "meta-archive://zip?path=/tmp/x.cbz&entry=001.jpg"),
                    Page(1, "meta-archive://zip?path=/tmp/x.cbz&entry=002.jpg")
                )
            )
            db.upsertGallery(archiveOverlay)

            val reloaded = db.getGalleryById(601234)
            assertNotNull(reloaded)
            assertEquals(2, reloaded.pages.size)
            assertTrue(reloaded.pages.first().imageUrl.startsWith("https://"))
            helper.close()
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun analyticsRejectsMalformedReplaceJsonWithoutWipingState() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m5_analytics_test")
        try {
            val file = root / "meta_reading_analytics.json"
            val store = ReadingAnalyticsStore(file = file, fs = fs, scope = this)
            store.recordActiveDelta(deltaSeconds = 45L, deltaPagesTurned = 5)
            assertEquals(5, store.snapshot.value.totalPagesTurned)

            store.importRawJson("{not-valid-json", merge = false)
            assertEquals(5, store.snapshot.value.totalPagesTurned)
            assertEquals(45L, store.snapshot.value.totalActiveSeconds)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun backupReplaceDeletesOrphanExtensionsWhenAbsentFromArchive() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m5_backup_replace_test")
        try {
            val paths = testPaths(root)
            fs.createDirectories(paths.appSupportDir)
            val helper = EntriesDatabaseHelper(paths.databasePath)
            val db = MetaDatabase(helper)
            val settingsStore = SettingsStore(InMemoryKeyValueStore())
            val searchHistory = SearchHistoryStore(InMemoryKeyValueStore())
            val storageTree = StorageTree(settingsStore, paths = paths, fs = fs)
            val resumeStore = ArchiveResumeStore(paths.appSupportDir / ArchiveResumeStore.FILE_NAME)
            val randomStore = RandomHistoryStore(storageFile = paths.appSupportDir / RandomHistoryStore.FILE_NAME)

            val notesFile = paths.appSupportDir / "meta_gallery_notes_bookmarks.json"
            val analyticsFile = paths.appSupportDir / ReadingAnalyticsStore.FILE_NAME
            fs.write(notesFile) { writeUtf8("""{"items":[{"key":"g:1","note":"keep"}]}""") }
            fs.write(analyticsFile) { writeUtf8("""{"days":[]}""") }
            resumeStore.setResumePage("/tmp/book.cbz", 14)
            randomStore.recordItem(
                RandomHistoryItem(
                    id = 999,
                    mediaId = 999,
                    title = "Sample",
                    coverUrl = "https://t3.nhentai.net/galleries/999/cover.jpg",
                    pageCount = 24,
                    language = Language.ENGLISH,
                    author = null,
                    parody = null,
                    rolledAtMs = 1234L
                )
            )

            val backupManager = BackupManager(
                database = db,
                settingsStore = settingsStore,
                searchHistoryStore = searchHistory,
                storageTree = storageTree,
                archiveResumeStore = resumeStore,
                randomHistoryStore = randomStore,
                appSupportDir = paths.appSupportDir
            )
            val legacyZip = root / "legacy_backup.zip"
            PlatformZip.writeZip(legacyZip) { writer ->
                writer.writeEntryBytes(
                    name = "Database.json",
                    bytes = """{"Status":[]}""".encodeToByteArray(),
                    compression = ZipCompression.DEFLATE
                )
            }

            val result = backupManager.importFromPath(
                sourcePath = legacyZip,
                mode = BackupRestoreMode.REPLACE,
                createSafetySnapshot = false
            )
            assertTrue(result.success, result.message)
            assertFalse(fs.exists(notesFile), "Expected orphan notes file to be deleted in REPLACE mode")
            assertFalse(fs.exists(analyticsFile), "Expected orphan analytics file to be deleted in REPLACE mode")
            assertTrue(resumeStore.exportEntries().isEmpty())
            assertTrue(randomStore.exportItems().isEmpty())
            helper.close()
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun localIndexPreHydrationTombstoneAndCacheHygienePartMetaSweep() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m5_index_hygiene")
        try {
            val paths = testPaths(root)
            val dlDir = root / "Download"
            fs.createDirectories(dlDir)
            val galleryDir = dlDir / "Gallery_424242"
            fs.createDirectories(galleryDir)
            fs.write(galleryDir / ".424242") { }
            fs.write(galleryDir / "001.jpg") { writeUtf8("page-bytes") }

            val liveDir = dlDir / "Gallery_111111"
            fs.createDirectories(liveDir)
            fs.write(liveDir / ".111111") { }
            fs.write(liveDir / "001.jpg") { writeUtf8("live-bytes") }

            val snapPath = paths.appSupportDir / LocalLibrarySnapshotStore.SNAPSHOT_FILE_NAME
            val snapStore = LocalLibrarySnapshotStore(snapPath, fs = fs)
            snapStore.saveEntries(
                listOf(
                    LocalLibrarySnapshotEntry(
                        dirPath = galleryDir.toString(),
                        dirMtimeSec = 1000L,
                        nomediaMtimeSec = 0L,
                        galleryId = 424242,
                        mediaId = 424242,
                        uploadDateMillis = 0L,
                        favoriteCount = 0,
                        expectedTotalPages = 1,
                        hasNomediaMetadata = false,
                        titlePretty = "Deleted Before Hydration",
                        titleEnglish = "Deleted Before Hydration",
                        titleJapanese = "",
                        coverRelativeName = "001.jpg",
                        pageNumbers = intArrayOf(1),
                        pageRelativeNames = listOf("001.jpg"),
                        tags = TagList(),
                        totalSizeBytes = 10L
                    ),
                    LocalLibrarySnapshotEntry(
                        dirPath = liveDir.toString(),
                        dirMtimeSec = 1000L,
                        nomediaMtimeSec = 0L,
                        galleryId = 111111,
                        mediaId = 111111,
                        uploadDateMillis = 0L,
                        favoriteCount = 0,
                        expectedTotalPages = 1,
                        hasNomediaMetadata = false,
                        titlePretty = "Live Remaining",
                        titleEnglish = "Live Remaining",
                        titleJapanese = "",
                        coverRelativeName = "001.jpg",
                        pageNumbers = intArrayOf(1),
                        pageRelativeNames = listOf("001.jpg"),
                        tags = TagList(),
                        totalSizeBytes = 10L
                    )
                )
            )

            PlatformFs.deleteRecursively(galleryDir)

            val scanner = LocalLibraryScanner(storageTree = null, fs = fs)
            val index = LocalLibraryIndex(
                downloadDirsProvider = { listOf(dlDir) },
                findFolderById = { null },
                scanner = scanner,
                titleTypeProvider = { TitleType.PRETTY },
                snapshotStore = snapStore,
                fs = fs,
                scope = this
            )
            index.onGalleryDeleted(424242, galleryDir.toString())
            index.rescanNow(forceFullVerify = false, userInitiated = false)
            assertFalse(424242 in index.downloadedIds.value)
            assertTrue(111111 in index.downloadedIds.value)

            val settingsStore = SettingsStore(InMemoryKeyValueStore())
            settingsStore.setSavePath(root.toString())
            val storageTree = StorageTree(settingsStore, paths = paths, fs = fs)
            storageTree.ensureDirectories()
            val stalePartMeta = storageTree.downloadFolder / "Test [12345].cbz.part.meta"
            val partMetaContent = "\"etag-v1\""
            fs.write(stalePartMeta) { writeUtf8(partMetaContent) }

            val hygieneFresh = CacheHygieneManager(
                storageTree = storageTree,
                databasePath = paths.databasePath,
                appSupportDir = paths.appSupportDir,
                cacheDir = paths.cacheDir,
                protectedDownloadIdsProvider = { emptySet() },
                fs = fs,
                scope = this
            )
            val beforeBreakdown = hygieneFresh.computeBreakdown()
            assertTrue(beforeBreakdown.tempAndOrphanBytes >= partMetaContent.length.toLong())
            val freshSweep = hygieneFresh.sweepAllTempAndOrphansNow()
            assertTrue(fs.exists(stalePartMeta), "Fresh .part.meta under 60s should not be swept prematurely")
            assertEquals(0, freshSweep.deletedFileCount)

            val hygieneAged = CacheHygieneManager(
                storageTree = storageTree,
                databasePath = paths.databasePath,
                appSupportDir = paths.appSupportDir,
                cacheDir = paths.cacheDir,
                protectedDownloadIdsProvider = { emptySet() },
                fs = fs,
                scope = this,
                clockMs = { com.kana.meta.platform.PlatformTime.currentTimeMillis() + 120_000L }
            )
            val sweep = hygieneAged.sweepAllTempAndOrphansNow()
            assertTrue(sweep.deletedFileCount >= 1)
            assertFalse(fs.exists(stalePartMeta))
            assertEquals(DownloadRootStatus.OK_WITH_ENTRIES, scanner.probeRootSubdirs(dlDir).status)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun backupRestoreSyncFlushSurvivesImmediateExtensionReloadAndNormalizesSeconds() = runTest {
        val root = PlatformFs.createTempDir("m5_backup_sync_flush")
        val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val paths = testPaths(root)
            val fs = PlatformFs.fileSystem
            fs.createDirectories(paths.appSupportDir)
            fs.createDirectories(paths.documentsDir)
            fs.createDirectories(paths.cacheDir)

            val db = MetaDatabase(EntriesDatabaseHelper(paths.databasePath))
            val settings = SettingsStore(InMemoryKeyValueStore())
            val searchHistory = SearchHistoryStore(InMemoryKeyValueStore())
            val resumeFile = paths.appSupportDir / "meta_archive_resumes.json"
            val randomFile = paths.appSupportDir / "meta_random_history.json"
            val resumeStore = ArchiveResumeStore(file = resumeFile, fs = fs, scope = bgScope)
            val randomStore = RandomHistoryStore(storageFile = randomFile, asyncScope = bgScope)

            val expectedArchive = (root / "sample.cbz").toString()
            resumeStore.replaceAll(mapOf(expectedArchive to 17), syncDisk = true)
            val expectedRoll = RandomHistoryItem(
                id = 777001,
                mediaId = 777001,
                title = "Restored Roll",
                coverUrl = "https://t3.nhentai.net/galleries/777001/cover.jpg",
                pageCount = 24,
                language = Language.ENGLISH,
                author = null,
                parody = null,
                rolledAtMs = 1_700_000_000_000L
            )
            randomStore.replaceAll(listOf(expectedRoll), syncDisk = true)

            val backupPath = root / "backup_sync_flush.zip"
            val exporter = BackupManager(
                database = db,
                settingsStore = settings,
                searchHistoryStore = searchHistory,
                archiveResumeStore = resumeStore,
                randomHistoryStore = randomStore,
                appSupportDir = paths.appSupportDir
            )
            val exportRes = exporter.exportToPath(backupPath)
            assertTrue(exportRes.success, exportRes.message)

            resumeStore.replaceAll(emptyMap(), syncDisk = true)
            randomStore.replaceAll(emptyList(), syncDisk = true)
            assertEquals(0, resumeStore.getResumePage(expectedArchive))
            assertTrue(randomStore.items.value.isEmpty())

            val importer = BackupManager(
                database = db,
                settingsStore = settings,
                searchHistoryStore = searchHistory,
                archiveResumeStore = resumeStore,
                randomHistoryStore = randomStore,
                appSupportDir = paths.appSupportDir,
                onAfterRestoreExtensions = {
                    resumeStore.reloadFromDisk()
                    randomStore.reloadFromDisk()
                }
            )
            val importRes = importer.importFromPath(
                sourcePath = backupPath,
                mode = BackupRestoreMode.REPLACE,
                createSafetySnapshot = false
            )
            assertTrue(importRes.success, importRes.message)

            assertEquals(17, resumeStore.getResumePage(expectedArchive))
            assertEquals(listOf(777001), randomStore.items.value.map { it.id })

            val reloadedResume = ArchiveResumeStore(file = resumeFile, fs = fs, scope = bgScope)
            val reloadedRandom = RandomHistoryStore(storageFile = randomFile, asyncScope = bgScope)
            assertEquals(17, reloadedResume.getResumePage(expectedArchive))
            assertEquals(listOf(777001), reloadedRandom.items.value.map { it.id })

            val secondsJson = """[{"id":991,"mediaId":991,"title":"Sec","coverUrl":"","pageCount":8,"language":"ENGLISH","rolledAtMs":1700000123}]"""
            val decodedSec = RandomHistoryCodec.decodeJson(secondsJson)
            assertEquals(1, decodedSec.size)
            assertEquals(
                HistoryPruningPolicy.normalizeEpochMillis(1_700_000_123L),
                decodedSec.first().rolledAtMs
            )
        } finally {
            bgScope.cancel()
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun cacheHygieneSkipsArchiveCoverPruneUntilCleanVerifiedScan() = runTest {
        val root = PlatformFs.createTempDir("m5_archive_cover_gate")
        try {
            val paths = testPaths(root)
            val fs = PlatformFs.fileSystem
            val settings = SettingsStore(InMemoryKeyValueStore())
            settings.setSavePath(root.toString())
            val storageTree = StorageTree(settings, paths = paths, fs = fs)
            storageTree.ensureDirectories()

            val archiveCoversDir = paths.cacheDir / ArchiveDocumentEngine.COVER_DIR_NAME
            fs.createDirectories(archiveCoversDir)
            val orphanCover = archiveCoversDir / "orphan_archive.jpg"
            val liveCover = archiveCoversDir / "live_archive.jpg"
            fs.write(orphanCover) { writeUtf8("old-cover") }
            fs.write(liveCover) { writeUtf8("live-cover") }

            val staleClock = { com.kana.meta.platform.PlatformTime.currentTimeMillis() + 600_000L }

            val gatedHygiene = CacheHygieneManager(
                storageTree = storageTree,
                databasePath = paths.databasePath,
                appSupportDir = paths.appSupportDir,
                cacheDir = paths.cacheDir,
                protectedDownloadIdsProvider = { emptySet() },
                liveArchiveCoverPathsProvider = { null },
                fs = fs,
                scope = this,
                clockMs = staleClock
            )
            gatedHygiene.sweepAllTempAndOrphansNow()
            assertTrue(fs.exists(orphanCover), "Unverified scan must not prune archive covers")
            assertTrue(fs.exists(liveCover))

            val verifiedHygiene = CacheHygieneManager(
                storageTree = storageTree,
                databasePath = paths.databasePath,
                appSupportDir = paths.appSupportDir,
                cacheDir = paths.cacheDir,
                protectedDownloadIdsProvider = { emptySet() },
                liveArchiveCoverPathsProvider = { setOf(liveCover.toString()) },
                fs = fs,
                scope = this,
                clockMs = staleClock
            )
            verifiedHygiene.sweepAllTempAndOrphansNow()
            assertFalse(fs.exists(orphanCover), "Clean verified scan should prune orphan archive cover")
            assertTrue(fs.exists(liveCover), "Live archive cover must stay protected")
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }
}
