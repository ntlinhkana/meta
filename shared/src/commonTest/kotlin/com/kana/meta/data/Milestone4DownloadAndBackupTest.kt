package com.kana.meta.data

import com.kana.meta.core.model.AutoBackupFrequency
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GalleryDownloadFormat
import com.kana.meta.core.model.GalleryExportFormat
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ArchiveResumeStore
import com.kana.meta.data.archive.ComicInfoXmlCodec
import com.kana.meta.data.archive.PooledZipArchiveReader
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.download.DownloadRepository
import com.kana.meta.data.download.MetaNotificationHelper
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HostFilteredCookieJar
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.RandomHistoryItem
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.LocalLibrarySnapshotStore
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.MetaPlatformPaths
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPdfEngine
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Milestone4DownloadAndBackupTest {

    private fun testPaths(root: Path): MetaPlatformPaths = object : MetaPlatformPaths {
        override val documentsDir: Path = root / "Documents"
        override val appSupportDir: Path = root / "AppSupport"
        override val cacheDir: Path = root / "Caches"
        override val databasePath: Path = appSupportDir / "Entries.db"
        override val bundleId: String = "com.kana.meta"
        override val osApiLevel: Int = 34
        override val isIos: Boolean = true
    }

    private fun sampleDetail(
        id: Int = 550001,
        pages: List<Page> = listOf(
            Page(0, "https://i1.nhentai.net/galleries/999/1.png", width = 16, height = 16),
            Page(1, "https://i1.nhentai.net/galleries/999/2.png", width = 16, height = 16)
        )
    ): GalleryDetail = GalleryDetail(
        id = id,
        mediaId = 999,
        titlePretty = "Milestone4 Sample $id",
        titleEnglish = "[Group] Milestone4 Sample $id",
        titleJapanese = "サンプル $id",
        favoriteCount = 123,
        uploadDateMillis = 1_710_000_000_000L,
        pageCount = pages.size,
        coverUrl = "https://t1.nhentai.net/galleries/999/cover.png",
        thumbnailUrl = "https://t1.nhentai.net/galleries/999/thumb.png",
        pages = pages,
        tags = TagList.fromFlatList(
            listOf(
                Tag(12227, "english", 50000, TagType.LANGUAGE),
                Tag(1, "sample_tag", 100, TagType.TAG)
            )
        ),
        language = Language.ENGLISH
    )

    @Test
    fun resolveRangeBoundsAndRetryAfterParsingWorkCleanly() {
        assertEquals(0 to 4, DownloadRepository.resolveZeroBasedRangeBounds(1, 5, 10))
        assertEquals(2 to 6, DownloadRepository.resolveZeroBasedRangeBounds(3, 7, 10))
        assertEquals(0 to 3, DownloadRepository.resolveZeroBasedRangeBounds(0, 3, 10))
        assertEquals(0 to 9, DownloadRepository.resolveZeroBasedRangeBounds(-1, -1, 10))
        assertEquals(1500L, DownloadRepository.parseRetryAfterMillis("1", 0))
        assertEquals(5000L, DownloadRepository.parseRetryAfterMillis("5", 0))
        assertEquals(60000L, DownloadRepository.parseRetryAfterMillis("120", 0))
        assertEquals(3000L, DownloadRepository.parseRetryAfterMillis(null, 0))
    }

    @Test
    fun freeSpaceGuardPausesDownloadBeforeWriting() = runTest {
        val tmp = PlatformFs.createTempDir("m4_low_space")
        val paths = testPaths(tmp)
        val helper = EntriesDatabaseHelper(paths.databasePath)
        try {
            val db = MetaDatabase(helper)
            val settings = SettingsStore(InMemoryKeyValueStore(), paths)
            val tree = StorageTree(settings, paths)
            tree.ensureDirectories()
            val scanner = LocalLibraryScanner(tree, archiveCoverRootDirProvider = { paths.appSupportDir })
            val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val mockEngine = MockEngine { respond("ok", HttpStatusCode.OK) }
            val http = HttpClientProvider(authStore, CloudflareChallengeBridge(), HostFilteredCookieJar(InMemoryKeyValueStore()), mockEngine, mockEngine, mockEngine)
            val repo = DownloadRepository(
                database = db,
                api = NhentaiApi(http),
                imageClient = http.imageClient,
                storageTree = tree,
                scanner = scanner,
                settingsStore = settings,
                notifications = MetaNotificationHelper(),
                freeSpaceProvider = { 50L * 1024L * 1024L }
            )
            val detail = sampleDetail(550002)
            repo.enqueue(detail)
            repo.processQueueInWorker()
            val state = repo.currentDownload(550002)
            assertNotNull(state)
            assertEquals(DownloadStatus.PAUSED, state.status)
            assertEquals(DownloadRepository.LOW_STORAGE_ERROR_MESSAGE, state.errorMessage)
        } finally {
            helper.close()
            PlatformFs.deleteRecursively(tmp)
        }
    }

    @Test
    fun resumableHttp206And416RecoveryAnd404FatalStopWorkEndToEnd() = runTest {
        val tmp = PlatformFs.createTempDir("m4_resume_http")
        val paths = testPaths(tmp)
        val helper = EntriesDatabaseHelper(paths.databasePath)
        try {
            val db = MetaDatabase(helper)
            val settings = SettingsStore(InMemoryKeyValueStore(), paths)
            val tree = StorageTree(settings, paths)
            tree.ensureDirectories()
            val scanner = LocalLibraryScanner(tree, archiveCoverRootDirProvider = { paths.appSupportDir })
            val index = LocalLibraryIndex(
                storageTree = tree,
                scanner = scanner,
                settingsStore = settings,
                snapshotStore = LocalLibrarySnapshotStore(paths.appSupportDir / "lib_snap.dat"),
                archiveCoverRootDir = paths.appSupportDir
            )

            val pngBytes = createSolidPngBytes(16, 16)
            val split = 20
            var page1Calls = 0
            val imageEngine = MockEngine { req ->
                val urlStr = req.url.toString()
                when {
                    urlStr.endsWith("/1.png") -> {
                        page1Calls++
                        val rangeHeader = req.headers[HttpHeaders.Range]
                        if (rangeHeader == "bytes=$split-") {
                            respond(
                                content = pngBytes.copyOfRange(split, pngBytes.size),
                                status = HttpStatusCode.PartialContent,
                                headers = headersOf(
                                    HttpHeaders.ContentRange to listOf("bytes $split-${pngBytes.size - 1}/${pngBytes.size}"),
                                    HttpHeaders.ContentLength to listOf((pngBytes.size - split).toString())
                                )
                            )
                        } else {
                            respond(
                                content = pngBytes,
                                status = HttpStatusCode.OK
                            )
                        }
                    }
                    urlStr.endsWith("/2.png") -> {
                        if (req.headers[HttpHeaders.Range] != null) {
                            respond(
                                content = "range invalid",
                                status = HttpStatusCode.RequestedRangeNotSatisfiable
                            )
                        } else {
                            respond(
                                content = pngBytes,
                                status = HttpStatusCode.OK
                            )
                        }
                    }
                    urlStr.endsWith("/missing.png") -> {
                        respond(
                            content = "not found",
                            status = HttpStatusCode.NotFound
                        )
                    }
                    else -> respond(ByteArray(0), HttpStatusCode.NotFound)
                }
            }
            val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val http = HttpClientProvider(authStore, CloudflareChallengeBridge(), HostFilteredCookieJar(InMemoryKeyValueStore()), imageEngine, imageEngine, imageEngine)
            val repo = DownloadRepository(
                database = db,
                api = NhentaiApi(http),
                imageClient = http.imageClient,
                storageTree = tree,
                scanner = scanner,
                settingsStore = settings,
                notifications = MetaNotificationHelper(),
                localLibraryIndex = index,
                freeSpaceProvider = { 5L * 1024L * 1024L * 1024L }
            )

            val detail = sampleDetail(550003)
            val targetFolder = tree.allocateDownloadFolder("Milestone4 Sample 550003", 550003)
            PlatformFs.atomicWriteBytes(targetFolder / "001.png.part", pngBytes.copyOfRange(0, split))
            PlatformFs.atomicWriteBytes(targetFolder / "002.png.part", ByteArray(256) { 1 })

            repo.enqueue(detail)
            repo.processQueueInWorker()

            assertEquals(1, page1Calls)
            assertEquals(null, repo.currentDownload(550003))
            val report = repo.inspectMissingOrCorruptPages(detail, targetFolder)
            assertTrue(report.hasLocalContainer)
            assertEquals(2, report.presentValidPages)
            assertTrue(report.missingPagesOneBased.isEmpty())
            assertTrue(report.corruptPagesOneBased.isEmpty())

            val fs = PlatformFs.fileSystem
            PlatformFs.atomicWriteBytes(targetFolder / "002.png", byteArrayOf(0x01, 0x02, 0x03, 0x04) + ByteArray(64))
            val corruptReport = repo.inspectMissingOrCorruptPages(detail, targetFolder)
            assertEquals(1, corruptReport.presentValidPages)
            assertEquals(listOf(2), corruptReport.corruptPagesOneBased)
            assertTrue(fs.exists(targetFolder / "002.png"))

            val fatalDetail = sampleDetail(
                id = 550004,
                pages = listOf(Page(0, "https://i1.nhentai.net/galleries/999/missing.png", width = 16, height = 16))
            )
            repo.enqueue(fatalDetail)
            repo.processQueueInWorker()
            val fatalState = repo.currentDownload(550004)
            assertNotNull(fatalState)
            assertEquals(DownloadStatus.PAUSED, fatalState.status)
            assertTrue(fatalState.errorMessage?.contains("404") == true)
        } finally {
            helper.close()
            PlatformFs.deleteRecursively(tmp)
        }
    }

    @Test
    fun hybridCbzStagingAndMultiFormatExportsWorkAcrossFolderAndArchive() = runTest {
        val tmp = PlatformFs.createTempDir("m4_cbz_export")
        val paths = testPaths(tmp)
        val helper = EntriesDatabaseHelper(paths.databasePath)
        try {
            val db = MetaDatabase(helper)
            val settings = SettingsStore(InMemoryKeyValueStore(), paths)
            settings.setDownloadFormat(GalleryDownloadFormat.CBZ)
            val tree = StorageTree(settings, paths)
            tree.ensureDirectories()
            val scanner = LocalLibraryScanner(tree, archiveCoverRootDirProvider = { paths.appSupportDir })
            val index = LocalLibraryIndex(
                storageTree = tree,
                scanner = scanner,
                settingsStore = settings,
                snapshotStore = LocalLibrarySnapshotStore(paths.appSupportDir / "lib_snap.dat"),
                archiveCoverRootDir = paths.appSupportDir
            )

            val pngBytes = createSolidPngBytes(24, 32)
            val engine = MockEngine { req ->
                val url = req.url.toString()
                when {
                    url.contains("/galleries/550005/download") -> respond(
                        content = """{"error":"not available"}""",
                        status = HttpStatusCode.NotFound,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                    url.endsWith("/1.png") || url.endsWith("/2.png") -> respond(
                        content = pngBytes,
                        status = HttpStatusCode.OK
                    )
                    else -> respond(ByteArray(0), HttpStatusCode.NotFound)
                }
            }
            val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val http = HttpClientProvider(authStore, CloudflareChallengeBridge(), HostFilteredCookieJar(InMemoryKeyValueStore()), engine, engine, engine)
            val repo = DownloadRepository(
                database = db,
                api = NhentaiApi(http),
                imageClient = http.imageClient,
                storageTree = tree,
                scanner = scanner,
                settingsStore = settings,
                notifications = MetaNotificationHelper(),
                localLibraryIndex = index,
                freeSpaceProvider = { 5L * 1024L * 1024L * 1024L }
            )

            val detail = sampleDetail(550005)
            repo.enqueue(detail)
            repo.processQueueInWorker()

            assertEquals(null, repo.currentDownload(550005))
            val rec = index.getRecord(550005)
            assertNotNull(rec)
            assertTrue(rec.directory.name.endsWith(".cbz"))
            val entries = PooledZipArchiveReader.listEntries(rec.directory)
            assertNotNull(entries)
            assertTrue(entries.any { it.name == "ComicInfo.xml" && it.method == 0 })
            assertTrue(entries.any { it.name == ".nomedia" && it.method == 0 })
            assertTrue(entries.any { it.name == "001.png" && it.method == 0 })
            assertTrue(entries.any { it.name == "002.png" && it.method == 0 })

            val comicBytes = PooledZipArchiveReader.readEntryBounded(rec.directory, "ComicInfo.xml", 1024 * 1024).first.bytes
            assertNotNull(comicBytes)
            assertEquals(550005, ComicInfoXmlCodec.parse(comicBytes)?.galleryId)

            val zipExport = repo.exportGallery(detail, GalleryExportFormat.ZIP)
            assertTrue(zipExport.success, zipExport.message)
            assertNotNull(zipExport.outputPath)
            assertTrue(zipExport.outputPath!!.name.endsWith(".zip"))
            assertNotNull(PooledZipArchiveReader.listEntries(zipExport.outputPath!!))

            val pdfExport = repo.exportGallery(detail, GalleryExportFormat.PDF)
            assertTrue(pdfExport.success, pdfExport.message)
            val pdfOut = pdfExport.outputPath
            assertNotNull(pdfOut)
            assertTrue(pdfOut.name.endsWith(".pdf"))
            val probedPdf = PlatformPdfEngine.probeDocument(pdfOut, 4)
            assertNotNull(probedPdf)
            assertEquals(2, probedPdf.pageCount)

            val firstUri = rec.archivePageUrisByNumber[1]
            assertNotNull(firstUri)
            assertTrue(ArchivePageUri.isArchiveUri(firstUri))
        } finally {
            ArchiveDocumentEngine.closeAllSessions()
            helper.close()
            PlatformFs.deleteRecursively(tmp)
        }
    }

    @Test
    fun transactionalBackupDiffPreviewMergeReplaceAndRollingAutoBackupWork() = runTest {
        val tmp = PlatformFs.createTempDir("m4_backup_v2")
        val sourcePaths = testPaths(tmp / "src")
        val targetPaths = testPaths(tmp / "dst")
        val srcHelper = EntriesDatabaseHelper(sourcePaths.databasePath)
        val dstHelper = EntriesDatabaseHelper(targetPaths.databasePath)
        try {
            val srcDb = MetaDatabase(srcHelper)
            val srcSettings = SettingsStore(InMemoryKeyValueStore(), sourcePaths)
            srcSettings.setAutoBackupFrequency(AutoBackupFrequency.DAILY)
            val srcTree = StorageTree(srcSettings, sourcePaths)
            srcTree.ensureDirectories()
            val srcSearch = SearchHistoryStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val srcResume = ArchiveResumeStore(sourcePaths.appSupportDir / ArchiveResumeStore.FILE_NAME)
            val srcRandom = RandomHistoryStore(sourcePaths.appSupportDir / RandomHistoryStore.FILE_NAME)

            val gBackup = sampleDetail(700001)
            srcDb.upsertGallery(gBackup)
            srcDb.addFavorite(gBackup)
            srcDb.replaceSyncBaseline(listOf(700001))
            srcDb.setResumePage(700001, 14)
            srcDb.addHistory(gBackup.toSummary(), configuredCap = 50)
            srcDb.setGalleryStatus(gBackup, ReadingStatus("Reading", 0x7F0000FF))
            srcDb.updateTagStatus(Tag(1, "sample_tag", 100, TagType.TAG), TagStatus.ACCEPTED)
            srcResume.replaceAll(mapOf("/archives/book.cbz" to 9))
            srcRandom.replaceAll(
                listOf(
                    RandomHistoryItem(
                        id = 700001,
                        mediaId = 999,
                        title = "Backup Random",
                        coverUrl = "https://t1.nhentai.net/galleries/999/thumb.png",
                        pageCount = 2,
                        language = Language.ENGLISH,
                        author = "AuthorA",
                        parody = null,
                        rolledAtMs = 5_000_000L
                    )
                )
            )

            val backupZip = tmp / "Meta_Src_Backup.zip"
            val srcBackup = BackupManager(
                database = srcDb,
                settingsStore = srcSettings,
                searchHistoryStore = srcSearch,
                storageTree = srcTree,
                archiveResumeStore = srcResume,
                randomHistoryStore = srcRandom,
                appSupportDir = sourcePaths.appSupportDir
            )
            val expRes = srcBackup.exportToPath(backupZip)
            assertTrue(expRes.success, expRes.message)
            assertEquals(11, expRes.restoredTables)

            val zipEntries = PooledZipArchiveReader.listEntries(backupZip)?.map { it.name }.orEmpty()
            assertTrue("Database.json" in zipEntries)
            assertTrue(BackupManager.EXTENSIONS_ENTRY_NAME in zipEntries)

            val dstDb = MetaDatabase(dstHelper)
            val dstSettings = SettingsStore(InMemoryKeyValueStore(), targetPaths)
            val dstTree = StorageTree(dstSettings, targetPaths)
            dstTree.ensureDirectories()
            val dstSearch = SearchHistoryStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val dstResume = ArchiveResumeStore(targetPaths.appSupportDir / ArchiveResumeStore.FILE_NAME)
            val dstRandom = RandomHistoryStore(targetPaths.appSupportDir / RandomHistoryStore.FILE_NAME)

            val gDevice = sampleDetail(700002)
            dstDb.upsertGallery(gDevice)
            dstDb.addFavorite(gDevice)
            dstDb.setResumePage(700001, 4)
            dstDb.updateTagStatus(Tag(1, "sample_tag", 100, TagType.TAG), TagStatus.AVOIDED)
            dstResume.replaceAll(mapOf("/archives/book.cbz" to 3, "/archives/local_only.cbz" to 12))
            dstRandom.replaceAll(
                listOf(
                    RandomHistoryItem(
                        id = 700002,
                        mediaId = 888,
                        title = "Local Random",
                        coverUrl = "",
                        pageCount = 5,
                        language = Language.ENGLISH,
                        author = null,
                        parody = null,
                        rolledAtMs = 9_000_000L
                    )
                )
            )

            val dstBackup = BackupManager(
                database = dstDb,
                settingsStore = dstSettings,
                searchHistoryStore = dstSearch,
                storageTree = dstTree,
                archiveResumeStore = dstResume,
                randomHistoryStore = dstRandom,
                appSupportDir = targetPaths.appSupportDir
            )

            val inspectRes = dstBackup.inspectFromPath(backupZip, deleteStagedOnClose = false)
            assertTrue(inspectRes.success, inspectRes.message)
            val preview = inspectRes.preview
            assertNotNull(preview)
            assertEquals(1, preview.backupCounts.favorites)
            assertEquals(1, preview.backupCounts.history)
            assertEquals(1, preview.backupCounts.statuses)
            assertEquals(1, preview.backupCounts.archiveResumes)
            assertEquals(1, preview.backupCounts.randomRolls)
            assertEquals(1, preview.deviceCounts.favorites)

            val mergeRes = dstBackup.executeConfirmedRestore(preview, BackupRestoreMode.MERGE)
            assertTrue(mergeRes.success, mergeRes.message)
            assertTrue(dstDb.isFavorite(700001))
            assertTrue(dstDb.isFavorite(700002))
            assertEquals(14, dstDb.getResumePage(700001))
            assertEquals(TagStatus.AVOIDED, dstDb.getTagsByIds(listOf(1))[1]?.status)
            assertEquals(9, dstResume.getResumePage("/archives/book.cbz"))
            assertEquals(12, dstResume.getResumePage("/archives/local_only.cbz"))
            assertEquals(2, dstRandom.exportItems().size)
            assertTrue(dstBackup.listLocalBackups().any { it.isPreRestoreSnapshot })

            val replaceRes = dstBackup.executeConfirmedRestore(preview, BackupRestoreMode.REPLACE)
            assertTrue(replaceRes.success, replaceRes.message)
            assertTrue(dstDb.isFavorite(700001))
            assertFalse(dstDb.isFavorite(700002))
            assertTrue(dstDb.getSyncBaselineIds().contains(700001))
            assertTrue(dstDb.getAllStatuses().isNotEmpty())
            assertEquals(9, dstResume.getResumePage("/archives/book.cbz"))
            assertEquals(0, dstResume.getResumePage("/archives/local_only.cbz"))

            repeat(6) {
                val autoRes = dstBackup.createAutoBackupNow()
                assertTrue(autoRes.success, autoRes.message)
            }
            val locals = dstBackup.listLocalBackups()
            val autoCount = locals.count { it.isAutoBackup }
            val safetyCount = locals.count { it.isPreRestoreSnapshot }
            assertEquals(BackupManager.MAX_AUTO_BACKUPS, autoCount)
            assertEquals(BackupManager.MAX_PRE_RESTORE_SNAPSHOTS, safetyCount)
        } finally {
            srcHelper.close()
            dstHelper.close()
            PlatformFs.deleteRecursively(tmp)
        }
    }

    private fun createSolidPngBytes(width: Int, height: Int): ByteArray {
        val rowBytes = 1 + width * 3
        val raw = ByteArray(rowBytes * height)
        for (y in 0 until height) {
            val rowStart = y * rowBytes
            raw[rowStart] = 0
            for (x in 0 until width) {
                raw[rowStart + 1 + x * 3] = 200.toByte()
                raw[rowStart + 2 + x * 3] = 100.toByte()
                raw[rowStart + 3 + x * 3] = 50.toByte()
            }
        }
        val adler = computeAdler32(raw)
        val zlibBlock = ByteArray(2 + 5 + raw.size + 4)
        zlibBlock[0] = 0x78
        zlibBlock[1] = 0x01
        zlibBlock[2] = 0x01
        val len = raw.size
        val nlen = len xor 0xFFFF
        zlibBlock[3] = (len and 0xFF).toByte()
        zlibBlock[4] = ((len ushr 8) and 0xFF).toByte()
        zlibBlock[5] = (nlen and 0xFF).toByte()
        zlibBlock[6] = ((nlen ushr 8) and 0xFF).toByte()
        raw.copyInto(zlibBlock, destinationOffset = 7)
        val adlerPos = 7 + raw.size
        zlibBlock[adlerPos] = ((adler ushr 24) and 0xFF).toByte()
        zlibBlock[adlerPos + 1] = ((adler ushr 16) and 0xFF).toByte()
        zlibBlock[adlerPos + 2] = ((adler ushr 8) and 0xFF).toByte()
        zlibBlock[adlerPos + 3] = (adler and 0xFF).toByte()

        val ihdr = ByteArray(13)
        writeIntBe(ihdr, 0, width)
        writeIntBe(ihdr, 4, height)
        ihdr[8] = 8
        ihdr[9] = 2
        ihdr[10] = 0
        ihdr[11] = 0
        ihdr[12] = 0

        val out = ArrayList<Byte>()
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        sig.forEach { out.add(it) }
        appendPngChunk(out, "IHDR", ihdr)
        appendPngChunk(out, "IDAT", zlibBlock)
        appendPngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun appendPngChunk(dst: MutableList<Byte>, type: String, data: ByteArray) {
        val header = ByteArray(4)
        writeIntBe(header, 0, data.size)
        header.forEach { dst.add(it) }
        val typeBytes = type.encodeToByteArray()
        typeBytes.forEach { dst.add(it) }
        data.forEach { dst.add(it) }
        val crcInput = ByteArray(typeBytes.size + data.size)
        typeBytes.copyInto(crcInput, 0)
        data.copyInto(crcInput, typeBytes.size)
        val crc = computeCrc32(crcInput)
        val crcBytes = ByteArray(4)
        writeIntBe(crcBytes, 0, crc)
        crcBytes.forEach { dst.add(it) }
    }

    private fun writeIntBe(dst: ByteArray, off: Int, v: Int) {
        dst[off] = ((v ushr 24) and 0xFF).toByte()
        dst[off + 1] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 2] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 3] = (v and 0xFF).toByte()
    }

    private fun computeAdler32(data: ByteArray): Int {
        var s1 = 1
        var s2 = 0
        for (b in data) {
            s1 = (s1 + (b.toInt() and 0xFF)) % 65521
            s2 = (s2 + s1) % 65521
        }
        return (s2 shl 16) or s1
    }

    private fun computeCrc32(data: ByteArray): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) {
                    (crc ushr 1) xor 0xEDB88320.toInt()
                } else {
                    crc ushr 1
                }
            }
        }
        return crc xor 0xFFFFFFFF.toInt()
    }
}
