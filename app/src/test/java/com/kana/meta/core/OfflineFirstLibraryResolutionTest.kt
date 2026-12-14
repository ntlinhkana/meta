package com.kana.meta.core

import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.GalleryDownloadTileState
import com.kana.meta.data.cache.ChapterPreloadManager
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.data.cache.PagePreloadBackend
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.ui.screens.reader.ReaderPageSourceResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

class OfflineFirstLibraryResolutionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class CountingPreloadBackend : PagePreloadBackend {
        val tier1Pages = CopyOnWriteArrayList<Int>()
        val tier2Pages = CopyOnWriteArrayList<Int>()
        val thumbPages = CopyOnWriteArrayList<Int>()

        override fun isOnDisk(diskCacheKey: String): Boolean = false

        override suspend fun loadTier1Page(galleryId: Int, page: Page, targetUrl: String?): Boolean {
            tier1Pages.add(page.index + 1)
            return true
        }

        override suspend fun loadTier2DiskOnlyPage(galleryId: Int, page: Page, targetUrl: String): Boolean {
            tier2Pages.add(page.index + 1)
            return true
        }

        override suspend fun loadPreviewThumb(galleryId: Int, page: Page, thumbUrl: String): Boolean {
            thumbPages.add(page.index + 1)
            return true
        }
    }

    @Test
    fun completeDownloadedGalleryOpenedFromHomepage_resolvesOfflineWithZeroNetworkPreload() = runBlocking {
        val downloadRoot = tempFolder.newFolder("NClientV3", "Download")
        val galleryId = 610001
        val folder = createDownloadedGalleryFolder(
            downloadRoot = downloadRoot,
            folderName = "Complete_Offline_Manga",
            galleryId = galleryId,
            downloadedPageNumbers = (1..6).toList(),
            nomediaNumPages = 6
        )

        val scanner = LocalLibraryScanner()
        val index = LocalLibraryIndex(
            downloadDirsProvider = { listOf(downloadRoot) },
            findFolderById = { id -> if (id == galleryId) folder else null },
            scanner = scanner,
            titleTypeProvider = { TitleType.PRETTY }
        )
        index.rescanNow()

        val record = index.getRecord(galleryId)
        assertNotNull(record)
        assertTrue(record!!.isComplete)
        assertFalse(record.isPartial)
        assertEquals(6, record.downloadedPageCount)
        assertTrue(galleryId in index.downloadedIds.value)

        val onlineDetail = buildRemoteDetail(id = galleryId, pageCount = 6)
        val merged = LocalLibraryIndex.mergeLocalPagesIntoDetail(onlineDetail, record)
        assertTrue(merged.isLocal)
        assertEquals(folder.absolutePath, merged.localFolderPath)
        assertEquals(record.coverFile!!.absolutePath, merged.coverUrl)
        assertEquals(record.coverFile!!.absolutePath, merged.thumbnailUrl)
        assertTrue(merged.pages.all { !it.localPath.isNullOrBlank() && File(it.localPath!!).isFile })
        assertEquals(1, merged.tags.forType(TagType.ARTIST).size)

        val backend = CountingPreloadBackend()
        val manager = ChapterPreloadManager(
            backend = backend,
            usageProvider = { DataUsageType.FULL },
            isWifiProvider = { true },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            localPageFileProvider = index::getPageFile
        )
        manager.startFromDetail(onlineDetail, startPageOneBased = 1)
        manager.awaitActiveSweepForTest()

        assertTrue("Expected zero Tier-1 network loads for complete local gallery", backend.tier1Pages.isEmpty())
        assertTrue("Expected zero Tier-2 network loads for complete local gallery", backend.tier2Pages.isEmpty())
        assertTrue("Expected zero preview thumb network loads for complete local gallery", backend.thumbPages.isEmpty())
        assertTrue(manager.status.value.allOffline)
        assertEquals(6, manager.status.value.cachedPagesCount)
        assertEquals(6, manager.status.value.totalPages)
        assertFalse(manager.status.value.isActive)

        for (page in onlineDetail.pages) {
            val resolved = ReaderPageSourceResolver.resolve(galleryId, page, DataUsageType.FULL, index)
            assertTrue(resolved.isLocalFile)
            assertNotNull(resolved.localFile)
            assertNull(resolved.remoteUrl)
            assertEquals(index.getPageFile(galleryId, page.index + 1)!!.absolutePath, resolved.localFile!!.absolutePath)
        }
    }

    @Test
    fun partialRangeDownload_resolvesLocalPagesFromDiskAndOnlyPreloadsMissingPages() = runBlocking {
        val downloadRoot = tempFolder.newFolder("PartialRoot", "Download")
        val galleryId = 610002
        val folder = createDownloadedGalleryFolder(
            downloadRoot = downloadRoot,
            folderName = "Partial_Range_Manga",
            galleryId = galleryId,
            downloadedPageNumbers = listOf(1, 2, 3, 4),
            nomediaNumPages = 10
        )

        val scanner = LocalLibraryScanner()
        val index = LocalLibraryIndex(
            downloadDirsProvider = { listOf(downloadRoot) },
            findFolderById = { id -> if (id == galleryId) folder else null },
            scanner = scanner,
            titleTypeProvider = { TitleType.PRETTY }
        )
        index.rescanNow()

        val record = index.getRecord(galleryId)
        assertNotNull(record)
        assertTrue(record!!.isPartial)
        assertFalse(record.isComplete)
        assertEquals(4, record.downloadedPageCount)
        assertEquals(10, record.expectedTotalPages)

        val onlineDetail = buildRemoteDetail(id = galleryId, pageCount = 10)
        val merged = LocalLibraryIndex.mergeLocalPagesIntoDetail(onlineDetail, record)
        assertFalse(merged.isLocal)
        assertEquals(10, merged.pages.size)
        for (i in 0 until 4) {
            assertNotNull("Page ${i + 1} should point to local file", merged.pages[i].localPath)
        }
        for (i in 4 until 10) {
            assertNull("Page ${i + 1} should remain remote", merged.pages[i].localPath)
        }

        val backend = CountingPreloadBackend()
        val manager = ChapterPreloadManager(
            backend = backend,
            usageProvider = { DataUsageType.FULL },
            isWifiProvider = { true },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            localPageFileProvider = index::getPageFile
        )
        manager.startFromDetail(merged, startPageOneBased = 1)
        manager.awaitActiveSweepForTest()

        val loadedRemotePages = (backend.tier1Pages + backend.tier2Pages).toSet()
        assertEquals(setOf(5, 6, 7, 8, 9, 10), loadedRemotePages)
        assertEquals(setOf(5, 6, 7, 8, 9, 10), backend.thumbPages.toSet())
        assertFalse(manager.status.value.allOffline)
        assertEquals(10, manager.status.value.cachedPagesCount)

        for (page in merged.pages) {
            val resolved = ReaderPageSourceResolver.resolve(galleryId, page, DataUsageType.FULL, index)
            if (page.index < 4) {
                assertTrue(resolved.isLocalFile)
                assertNotNull(resolved.localFile)
            } else {
                assertFalse(resolved.isLocalFile)
                assertNull(resolved.localFile)
                assertEquals(page.imageUrl, resolved.remoteUrl)
            }
        }

        val tile = GalleryDownloadTileState.resolve(
            isLocalGallery = merged.isLocal,
            activeQueueStatus = null,
            activeDownloadedPages = 0,
            activeTotalPages = 0,
            hasPendingDbDownload = false,
            onDiskPageCount = record.downloadedPageCount,
            expectedPageCount = merged.pageCount
        )
        assertEquals(GalleryDownloadTileState.Phase.IDLE, tile.phase)
        assertEquals(4, tile.downloadedPages)
        assertEquals(10, tile.totalPages)
    }

    @Test
    fun coldStartFindOrProbeAndLiveDeletion_keepIndexConsistent() = runBlocking {
        val downloadRoot = tempFolder.newFolder("ColdProbe", "Download")
        val galleryId = 610003
        val folder = createDownloadedGalleryFolder(
            downloadRoot = downloadRoot,
            folderName = "Cold_Probe_Manga",
            galleryId = galleryId,
            downloadedPageNumbers = listOf(1, 2, 3),
            nomediaNumPages = 3
        )

        val scanner = LocalLibraryScanner()
        val index = LocalLibraryIndex(
            downloadDirsProvider = { listOf(downloadRoot) },
            findFolderById = { id -> if (id == galleryId) folder else null },
            scanner = scanner,
            titleTypeProvider = { TitleType.PRETTY }
        )

        assertNull(index.getRecord(galleryId))

        val probed = index.findOrProbe(galleryId)
        assertNotNull(probed)
        assertTrue(probed!!.isComplete)
        assertTrue(galleryId in index.downloadedIds.value)
        assertNotNull(index.getPageFile(galleryId, 2))

        val remotePage2 = Page(index = 1, imageUrl = "https://i.nhentai.net/galleries/900/2.jpg")
        assertTrue(ReaderPageSourceResolver.resolve(galleryId, remotePage2, DataUsageType.FULL, index).isLocalFile)

        index.onGalleryDeleted(galleryId, folder.absolutePath)
        assertNull(index.getRecord(galleryId))
        assertNull(index.getPageFile(galleryId, 2))
        assertFalse(galleryId in index.downloadedIds.value)

        val afterDelete = ReaderPageSourceResolver.resolve(galleryId, remotePage2, DataUsageType.FULL, index)
        assertFalse(afterDelete.isLocalFile)
        assertEquals(remotePage2.imageUrl, afterDelete.remoteUrl)
    }

    @Test
    fun liveIncrementalPageDownloaded_updatesRecordWithoutFullRescan() {
        val dir = tempFolder.newFolder("LiveDownload")
        val p1 = File(dir, "001.jpg").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())) }
        val index = LocalLibraryIndex(
            downloadDirsProvider = { emptyList() },
            findFolderById = { null },
            scanner = LocalLibraryScanner(),
            titleTypeProvider = { TitleType.PRETTY }
        )

        index.onPageDownloaded(
            galleryId = 610004,
            folder = dir,
            pageNumberOneBased = 1,
            pageFile = p1,
            expectedTotalPages = 5
        )

        val rec = index.getRecord(610004)
        assertNotNull(rec)
        assertTrue(rec!!.isPartial)
        assertEquals(1, rec.downloadedPageCount)
        assertEquals(5, rec.expectedTotalPages)
        assertEquals(p1.absolutePath, index.getPageFile(610004, 1)?.absolutePath)
        assertEquals(p1.absolutePath, index.getCoverFile(610004)?.absolutePath)
    }

    @Test
    fun localFilesDisableCoilDiskCachingAndRecognizeLocalPaths() {
        assertTrue(CoverImageRequestFactory.isLocalSource("/storage/emulated/0/NClientV3/Download/a/001.jpg"))
        assertTrue(CoverImageRequestFactory.isLocalSource("file:///storage/emulated/0/001.jpg"))
        assertFalse(CoverImageRequestFactory.isLocalSource("https://t.nhentai.net/galleries/123/cover.jpg"))

        val projectRoot = resolveProjectRoot()
        val coverFactorySource = File(projectRoot, "app/src/main/java/com/kana/meta/data/cache/CoverImageRequestFactory.kt").readText()
        val readerPipelineSource = File(projectRoot, "app/src/main/java/com/kana/meta/ui/screens/reader/ReaderImagePipeline.kt").readText()

        assertTrue(
            "CoverImageRequestFactory must disable disk cache for local files",
            coverFactorySource.contains("diskCachePolicy(if (localSource) CachePolicy.DISABLED else CachePolicy.ENABLED)")
        )
        assertTrue(
            "ReaderImageRequestFactory must disable disk cache for local files",
            readerPipelineSource.contains("val resolvedDiskPolicy = if (isLocal) CachePolicy.DISABLED else CachePolicy.ENABLED") &&
                readerPipelineSource.contains(".diskCachePolicy(resolvedDiskPolicy)")
        )
    }

    private fun createDownloadedGalleryFolder(
        downloadRoot: File,
        folderName: String,
        galleryId: Int,
        downloadedPageNumbers: List<Int>,
        nomediaNumPages: Int
    ): File {
        val dir = File(downloadRoot, folderName).apply { mkdirs() }
        File(dir, ".$galleryId").writeText("")
        val nomediaJson = """{"id":$galleryId,"media_id":"999999","num_pages":$nomediaNumPages,"title":{"pretty":"$folderName","english":"$folderName","japanese":""},"tags":[{"id":1,"name":"sample artist","type":"artist","count":10}]}"""
        File(dir, ".nomedia").writeText(nomediaJson, StandardCharsets.UTF_8)
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0xFF.toByte(), 0xD9.toByte())
        for (pageNum in downloadedPageNumbers) {
            File(dir, String.format("%03d.jpg", pageNum)).writeBytes(fakeJpeg)
        }
        return dir
    }

    private fun buildRemoteDetail(id: Int, pageCount: Int): GalleryDetail {
        val pages = (0 until pageCount).map { idx ->
            Page(
                index = idx,
                imageUrl = "https://i.nhentai.net/galleries/$id/${idx + 1}.jpg",
                thumbUrl = "https://t.nhentai.net/galleries/$id/${idx + 1}t.jpg",
                localPath = null
            )
        }
        val artist = Tag(id = 42, name = "test artist", count = 99, type = TagType.ARTIST, status = TagStatus.DEFAULT)
        return GalleryDetail(
            id = id,
            mediaId = id,
            titlePretty = "Online Title #$id",
            titleEnglish = "Online Title #$id",
            titleJapanese = "",
            favoriteCount = 500,
            uploadDateMillis = 1_700_000_000_000L,
            pageCount = pageCount,
            coverUrl = "https://t.nhentai.net/galleries/$id/cover.jpg",
            thumbnailUrl = "https://t.nhentai.net/galleries/$id/thumb.jpg",
            pages = pages,
            tags = TagList.fromFlatList(listOf(artist)),
            language = Language.ENGLISH,
            isLocal = false,
            localFolderPath = null
        )
    }

    private fun resolveProjectRoot(): File {
        val direct = File(".")
        if (File(direct, "app/src/main/java").isDirectory) return direct.canonicalFile
        val parent = direct.canonicalFile.parentFile
        if (parent != null && File(parent, "app/src/main/java").isDirectory) return parent
        error("Unable to locate project root from ${direct.canonicalPath}")
    }
}
