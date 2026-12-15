package com.kana.meta.data

import coil3.request.CachePolicy
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.cache.ChapterPreloadManager
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.cache.PagePreloadBackend
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.platform.PlatformFs
import com.kana.meta.ui.screens.reader.ReaderImageRequestFactory
import com.kana.meta.ui.screens.reader.ReaderPageSourceResolver
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalLibraryIndexTest {

    private fun buildSampleDetail(id: Int, pageCount: Int = 3): GalleryDetail {
        val pages = (0 until pageCount).map { idx ->
            Page(
                index = idx,
                imageUrl = "https://i3.nhentai.net/galleries/$id/${idx + 1}.jpg",
                thumbUrl = "https://t3.nhentai.net/galleries/$id/${idx + 1}t.jpg",
                localPath = null
            )
        }
        return GalleryDetail(
            id = id,
            mediaId = id * 10,
            titlePretty = "Sample Gallery $id",
            titleEnglish = "Sample Gallery $id",
            titleJapanese = "",
            favoriteCount = 10,
            uploadDateMillis = 1700000000000L,
            pageCount = pageCount,
            coverUrl = "https://t3.nhentai.net/galleries/$id/cover.jpg",
            thumbnailUrl = "https://t3.nhentai.net/galleries/$id/thumb.jpg",
            pages = pages,
            tags = TagList(),
            language = Language.ENGLISH
        )
    }

    @Test
    fun incrementalPageDownloadsPartialMergeAndDeleteUpdateGlobalIndexImmediately() {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("local_idx_test")
        try {
            val galleryDir = root / "Sample_512345"
            fs.createDirectories(galleryDir)
            val p1 = galleryDir / "001.jpg"
            val p2 = galleryDir / "002.jpg"
            val p3 = galleryDir / "003.jpg"
            fs.write(p1) { writeUtf8("fake-jpeg-page-1") }
            fs.write(p2) { writeUtf8("fake-jpeg-page-2") }

            val scanner = LocalLibraryScanner(storageTree = null, fs = fs)
            val index = LocalLibraryIndex(
                downloadDirsProvider = { listOf(root) },
                findFolderById = { null },
                scanner = scanner,
                titleTypeProvider = { TitleType.PRETTY },
                fs = fs
            )

            index.onPageDownloaded(
                galleryId = 512345,
                folder = galleryDir,
                pageNumberOneBased = 1,
                pagePath = p1,
                expectedTotalPages = 3
            )
            index.onPageDownloaded(
                galleryId = 512345,
                folder = galleryDir,
                pageNumberOneBased = 2,
                pagePath = p2,
                expectedTotalPages = 3
            )

            assertTrue(512345 in index.downloadedIds.value)
            val partialRec = index.getRecord(512345)
            assertNotNull(partialRec)
            assertEquals(2, partialRec.downloadedPageCount)
            assertTrue(partialRec.isPartial)
            assertFalse(partialRec.isComplete)
            assertEquals(p1.toString(), index.getCoverPath(512345)?.toString())

            val base = buildSampleDetail(512345, pageCount = 3)
            val partialMerged = LocalLibraryIndex.mergeLocalPagesIntoDetail(base, partialRec, fs)
            assertEquals(p1.toString(), partialMerged.pages[0].localPath)
            assertEquals(p2.toString(), partialMerged.pages[1].localPath)
            assertNull(partialMerged.pages[2].localPath)
            assertFalse(partialMerged.isLocal)

            val resolvedPage1 = ReaderPageSourceResolver.resolve(
                galleryId = 512345,
                page = base.pages[0],
                dataUsageType = DataUsageType.FULL,
                localLibraryIndex = index,
                fs = fs
            )
            assertTrue(resolvedPage1.isLocalFile)
            assertEquals(p1, resolvedPage1.localPath)
            assertNull(resolvedPage1.remoteUrl)

            fs.write(p3) { writeUtf8("fake-jpeg-page-3") }
            index.onPageDownloaded(
                galleryId = 512345,
                folder = galleryDir,
                pageNumberOneBased = 3,
                pagePath = p3,
                expectedTotalPages = 3
            )
            val completeRec = index.getRecord(512345)!!
            assertTrue(completeRec.isComplete)
            val completeMerged = LocalLibraryIndex.mergeLocalPagesIntoDetail(base, completeRec, fs)
            assertTrue(completeMerged.isLocal)
            assertEquals(p1.toString(), completeMerged.coverUrl)

            index.onGalleryDeleted(512345, galleryDir.toString())
            assertFalse(512345 in index.downloadedIds.value)
            assertNull(index.getRecord(512345))
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun zeroDoubleCachingPoliciesDisableDiskCacheForLocalFilesAndKeepRemoteEnabled() {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("zero_cache_test")
        try {
            val localFile = root / "001.jpg"
            fs.write(localFile) { writeUtf8("fake-local-image-bytes") }

            val localCoverReq = CoverImageRequestFactory.build(rawUrl = localFile.toString())
            assertNotNull(localCoverReq)
            assertEquals(CachePolicy.DISABLED, localCoverReq.diskCachePolicy)
            assertEquals(CachePolicy.ENABLED, localCoverReq.memoryCachePolicy)

            val remoteCoverReq = CoverImageRequestFactory.build(rawUrl = "https://t3.nhentai.net/galleries/99/thumb.jpg")
            assertNotNull(remoteCoverReq)
            assertEquals(CachePolicy.ENABLED, remoteCoverReq.diskCachePolicy)

            assertNull(
                CoverImageRequestFactory.buildPreviewThumb(
                    galleryId = 99,
                    pageIndex = 0,
                    rawUrl = localFile.toString(),
                    diskOnlyPreload = true
                )
            )

            val dummyPage = Page(index = 0, imageUrl = "https://i3.nhentai.net/galleries/99/1.jpg", thumbUrl = null)
            val localReaderReq = ReaderImageRequestFactory.buildRequest(
                galleryId = 99,
                page = dummyPage,
                diskOnlyPreload = true,
                resolvedLocalPath = localFile,
                fs = fs
            )
            assertEquals(CachePolicy.DISABLED, localReaderReq.diskCachePolicy)
            assertEquals(CachePolicy.ENABLED, localReaderReq.memoryCachePolicy)
            assertNull(localReaderReq.extras[DISK_ONLY_PRELOAD_EXTRA])
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun chapterPreloadManagerSkipsNetworkForIndexedLocalPagesAndMarksAllOffline() = runTest {
        val remoteCalls = mutableListOf<String>()
        val fakeBackend = object : PagePreloadBackend {
            override fun isOnDisk(diskCacheKey: String): Boolean = false
            override suspend fun loadTier1Page(galleryId: Int, page: Page, targetUrl: String?): Boolean {
                remoteCalls.add("t1:${page.index}:${targetUrl ?: "local"}")
                return true
            }
            override suspend fun loadTier2DiskOnlyPage(galleryId: Int, page: Page, targetUrl: String): Boolean {
                remoteCalls.add("t2:${page.index}:$targetUrl")
                return true
            }
            override suspend fun loadPreviewThumb(galleryId: Int, page: Page, thumbUrl: String): Boolean {
                remoteCalls.add("thumb:${page.index}:$thumbUrl")
                return true
            }
        }

        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("preload_offline_test")
        try {
            val pagesByNum = (1..3).associateWith { num ->
                val f = root / "00$num.jpg"
                fs.write(f) { writeUtf8("p$num") }
                f
            }
            val manager = ChapterPreloadManager(
                backend = fakeBackend,
                usageProvider = { DataUsageType.FULL },
                isWifiProvider = { true },
                localPagePathProvider = { gid, pageNum ->
                    if (gid == 777) pagesByNum[pageNum] else null
                }
            )
            val onlineStyleDetail = buildSampleDetail(777, pageCount = 3)
            manager.startFromDetail(onlineStyleDetail, startPageOneBased = 1)
            manager.awaitActiveSweepForTest()

            assertTrue(remoteCalls.isEmpty(), "Expected zero remote preloads when all pages are indexed locally: $remoteCalls")
            val status = manager.status.value
            assertEquals(777, status.galleryId)
            assertEquals(3, status.cachedPagesCount)
            assertTrue(status.allOffline)
            assertFalse(status.isActive)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }
}
