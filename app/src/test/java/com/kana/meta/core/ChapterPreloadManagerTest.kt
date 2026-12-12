package com.kana.meta.core

import coil3.decode.ImageSource
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TagList
import com.kana.meta.data.cache.ChapterPreloadManager
import com.kana.meta.data.cache.NoOpDiskOnlyDecoder
import com.kana.meta.data.cache.PagePreloadBackend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ChapterPreloadManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingBackend(
        private val preCachedUrls: MutableSet<String> = Collections.synchronizedSet(HashSet()),
        private val tier2Gate: CompletableDeferred<Unit>? = null
    ) : PagePreloadBackend {
        val events = CopyOnWriteArrayList<String>()
        val tier1Pages = CopyOnWriteArrayList<Int>()
        val tier2Pages = CopyOnWriteArrayList<Int>()
        val thumbPages = CopyOnWriteArrayList<Int>()
        val tier2Started = CompletableDeferred<Unit>()

        override fun isOnDisk(diskCacheKey: String): Boolean = diskCacheKey in preCachedUrls

        override suspend fun loadTier1Page(galleryId: Int, page: Page, targetUrl: String?): Boolean {
            events.add("T1:${page.index + 1}")
            tier1Pages.add(page.index + 1)
            if (targetUrl != null) preCachedUrls.add(targetUrl)
            return true
        }

        override suspend fun loadTier2DiskOnlyPage(galleryId: Int, page: Page, targetUrl: String): Boolean {
            tier2Started.complete(Unit)
            tier2Gate?.await()
            events.add("T2:${page.index + 1}")
            tier2Pages.add(page.index + 1)
            preCachedUrls.add(targetUrl)
            return true
        }

        override suspend fun loadPreviewThumb(galleryId: Int, page: Page, thumbUrl: String): Boolean {
            events.add("THUMB:${page.index + 1}")
            thumbPages.add(page.index + 1)
            return true
        }
    }

    @Test
    fun startFromDetail_finishesTier1BeforeTier2AndThumbsAndCachesAll80Pages() = runBlocking {
        val backend = RecordingBackend()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val manager = ChapterPreloadManager(
            backend = backend,
            usageProvider = { DataUsageType.FULL },
            isWifiProvider = { true },
            scope = scope
        )

        val detail = buildRemoteDetail(id = 600001, pageCount = 80)
        manager.startFromDetail(detail, startPageOneBased = 1)
        manager.awaitActiveSweepForTest()

        assertEquals((1..10).toSet(), backend.tier1Pages.toSet())
        assertEquals((11..80).toSet(), backend.tier2Pages.toSet())
        assertEquals(80, backend.thumbPages.size)

        val lastTier1Idx = backend.events.indexOfLast { it.startsWith("T1:") }
        val firstTier2Idx = backend.events.indexOfFirst { it.startsWith("T2:") }
        val firstThumbIdx = backend.events.indexOfFirst { it.startsWith("THUMB:") }
        assertTrue("Tier 1 must complete before Tier 2 starts", lastTier1Idx < firstTier2Idx)
        assertTrue("Tier 1 must complete before preview thumbs start", lastTier1Idx < firstThumbIdx)

        val st = manager.status.value
        assertEquals(600001, st.galleryId)
        assertEquals(80, st.cachedPagesCount)
        assertEquals(80, st.totalPages)
        assertFalse(st.isActive)
    }

    @Test
    fun detailToReaderTransition_doesNotCancelRunningFullChapterSweep() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val backend = RecordingBackend(tier2Gate = gate)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val manager = ChapterPreloadManager(
            backend = backend,
            usageProvider = { DataUsageType.FULL },
            isWifiProvider = { true },
            scope = scope
        )

        val detail = buildRemoteDetail(id = 600002, pageCount = 40)
        manager.startFromDetail(detail, startPageOneBased = 1)
        backend.tier2Started.await()

        manager.markOpeningReader(detail.id)
        manager.onEnterReader(detail.id, detail, currentPageOneBased = 1)
        manager.onLeaveDetailWithoutReader(detail.id)
        manager.onPageChanged(detail.id, newPageOneBased = 1)

        gate.complete(Unit)
        manager.awaitActiveSweepForTest()

        assertEquals(40, manager.status.value.cachedPagesCount)
        assertEquals(10, backend.tier1Pages.size)
        assertEquals(30, backend.tier2Pages.size)
        assertFalse(manager.status.value.isActive)
    }

    @Test
    fun leavingDetailWithoutReader_cancelsTier2SweepCleanly() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val backend = RecordingBackend(tier2Gate = gate)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val manager = ChapterPreloadManager(
            backend = backend,
            usageProvider = { DataUsageType.FULL },
            isWifiProvider = { true },
            scope = scope
        )

        val detail = buildRemoteDetail(id = 600003, pageCount = 50)
        manager.startFromDetail(detail, startPageOneBased = 1)
        backend.tier2Started.await()

        manager.onLeaveDetailWithoutReader(detail.id)
        delay(50)

        assertFalse(manager.status.value.isActive)
        assertTrue(backend.tier2Pages.isEmpty())
    }

    @Test
    fun reopeningAlreadyDiskCachedGallery_skipsTier2NetworkCallsAndReportsReady() = runBlocking {
        val detail = buildRemoteDetail(id = 600004, pageCount = 30)
        val preCached = Collections.synchronizedSet(detail.pages.map { it.imageUrl }.toMutableSet())
        val backend = RecordingBackend(preCachedUrls = preCached)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val manager = ChapterPreloadManager(
            backend = backend,
            usageProvider = { DataUsageType.FULL },
            isWifiProvider = { true },
            scope = scope
        )

        manager.startFromDetail(detail, startPageOneBased = 1)
        manager.awaitActiveSweepForTest()

        assertTrue(backend.tier2Pages.isEmpty())
        assertEquals(30, manager.status.value.cachedPagesCount)
        assertEquals(30, manager.status.value.totalPages)
        assertFalse(manager.status.value.isActive)
    }

    @Test
    fun noOpDiskOnlyDecoder_alwaysClosesImageSourceAndReturnsLightweightDummy() = runBlocking {
        val closeCalls = AtomicInteger(0)
        val dummyFile = tempFolder.newFile("page1.webp")
        dummyFile.writeBytes(byteArrayOf(1, 2, 3, 4))
        val realFileImageSource = ImageSource(
            file = dummyFile.toOkioPath(),
            fileSystem = FileSystem.SYSTEM,
            diskCacheKey = "https://i.nhentai.net/galleries/1/1.webp",
            closeable = AutoCloseable { closeCalls.incrementAndGet() }
        )

        val decoder = NoOpDiskOnlyDecoder(realFileImageSource)
        val result = decoder.decode()

        assertEquals(1, closeCalls.get())
        assertFalse(result.isSampled)
        assertEquals(0L, result.image.size)
    }

    private fun buildRemoteDetail(id: Int, pageCount: Int): GalleryDetail {
        val pages = (0 until pageCount).map { i ->
            Page(
                index = i,
                imageUrl = "https://i.nhentai.net/galleries/$id/${i + 1}.webp",
                thumbUrl = "https://t.nhentai.net/galleries/$id/${i + 1}t.webp",
                width = 1200,
                height = 1700
            )
        }
        return GalleryDetail(
            id = id,
            mediaId = id,
            titlePretty = "Preload Gallery $id",
            titleEnglish = "Preload Gallery $id",
            titleJapanese = "",
            favoriteCount = 10,
            uploadDateMillis = 0L,
            pageCount = pageCount,
            coverUrl = "https://t.nhentai.net/galleries/$id/cover.webp",
            thumbnailUrl = "https://t.nhentai.net/galleries/$id/thumb.webp",
            pages = pages,
            tags = TagList(),
            language = Language.ENGLISH
        )
    }
}
