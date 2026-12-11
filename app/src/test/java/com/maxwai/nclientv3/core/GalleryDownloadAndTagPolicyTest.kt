package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.model.DownloadStatus
import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagList
import com.maxwai.nclientv3.core.model.TagStatus
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.policy.DownloadConcurrencyPolicy
import com.maxwai.nclientv3.core.policy.GalleryDownloadTileState
import com.maxwai.nclientv3.core.policy.GalleryTagClassifier
import com.maxwai.nclientv3.core.policy.TagFilterPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDownloadAndTagPolicyTest {

    @Test
    fun downloadTileResolvesAllFivePhasesAccurately() {
        val queued = GalleryDownloadTileState.resolve(
            isLocalGallery = false,
            activeQueueStatus = DownloadStatus.NOT_STARTED,
            activeDownloadedPages = 0,
            activeTotalPages = 40,
            hasPendingDbDownload = true,
            onDiskPageCount = 0,
            expectedPageCount = 40
        )
        assertEquals(GalleryDownloadTileState.Phase.QUEUED, queued.phase)

        val downloading = GalleryDownloadTileState.resolve(
            isLocalGallery = false,
            activeQueueStatus = DownloadStatus.DOWNLOADING,
            activeDownloadedPages = 20,
            activeTotalPages = 40,
            hasPendingDbDownload = true,
            onDiskPageCount = 20,
            expectedPageCount = 40
        )
        assertEquals(GalleryDownloadTileState.Phase.DOWNLOADING, downloading.phase)
        assertEquals(50, downloading.progressPercent)

        val paused = GalleryDownloadTileState.resolve(
            isLocalGallery = false,
            activeQueueStatus = DownloadStatus.PAUSED,
            activeDownloadedPages = 10,
            activeTotalPages = 40,
            hasPendingDbDownload = true,
            onDiskPageCount = 10,
            expectedPageCount = 40
        )
        assertEquals(GalleryDownloadTileState.Phase.PAUSED, paused.phase)
        assertEquals(25, paused.progressPercent)

        val pendingFromDbOnly = GalleryDownloadTileState.resolve(
            isLocalGallery = false,
            activeQueueStatus = null,
            activeDownloadedPages = 0,
            activeTotalPages = 0,
            hasPendingDbDownload = true,
            onDiskPageCount = 12,
            expectedPageCount = 24
        )
        assertEquals(GalleryDownloadTileState.Phase.PAUSED, pendingFromDbOnly.phase)
        assertEquals(50, pendingFromDbOnly.progressPercent)

        val savedOnDisk = GalleryDownloadTileState.resolve(
            isLocalGallery = false,
            activeQueueStatus = null,
            activeDownloadedPages = 0,
            activeTotalPages = 0,
            hasPendingDbDownload = false,
            onDiskPageCount = 40,
            expectedPageCount = 40
        )
        assertEquals(GalleryDownloadTileState.Phase.SAVED, savedOnDisk.phase)
        assertEquals(100, savedOnDisk.progressPercent)

        val partialNotPendingIsIdle = GalleryDownloadTileState.resolve(
            isLocalGallery = false,
            activeQueueStatus = DownloadStatus.CANCELED,
            activeDownloadedPages = 5,
            activeTotalPages = 40,
            hasPendingDbDownload = false,
            onDiskPageCount = 5,
            expectedPageCount = 40
        )
        assertEquals(GalleryDownloadTileState.Phase.IDLE, partialNotPendingIsIdle.phase)
    }

    @Test
    fun downloadTileNeverShowsSavedWhileActiveOrQueued() {
        val state = GalleryDownloadTileState.resolve(
            isLocalGallery = true,
            activeQueueStatus = DownloadStatus.DOWNLOADING,
            activeDownloadedPages = 1,
            activeTotalPages = 10,
            hasPendingDbDownload = true,
            onDiskPageCount = 1,
            expectedPageCount = 10
        )
        assertEquals(GalleryDownloadTileState.Phase.DOWNLOADING, state.phase)
    }

    @Test
    fun galleryTagClassifierAppliesO1BucketsAndFallbackCreator() {
        assertEquals(
            GalleryTagClassifier.TagVisualTone.AVOIDED,
            GalleryTagClassifier.classify("full color", TagStatus.AVOIDED)
        )
        assertEquals(
            GalleryTagClassifier.TagVisualTone.FORMAT,
            GalleryTagClassifier.classify("Full Color", TagStatus.DEFAULT)
        )
        assertEquals(
            GalleryTagClassifier.TagVisualTone.WARNING,
            GalleryTagClassifier.classify("guro", TagStatus.DEFAULT)
        )
        assertEquals(
            GalleryTagClassifier.TagVisualTone.NEUTRAL,
            GalleryTagClassifier.classify("schoolgirl uniform", TagStatus.DEFAULT)
        )
        assertEquals(
            GalleryTagClassifier.FALLBACK_CREATOR,
            GalleryTagClassifier.resolveCreator(TagList())
        )
        assertEquals(
            "Demo Artist",
            GalleryTagClassifier.resolveCreator(
                TagList.fromFlatList(listOf(Tag(1, "demo artist", 10, TagType.ARTIST)))
            )
        )
    }

    @Test
    fun downloadConcurrencyPolicyResolvesWorkersBackoffAndRetries() {
        assertEquals(1, DownloadConcurrencyPolicy.resolveWorkerCount(0))
        assertEquals(1, DownloadConcurrencyPolicy.resolveWorkerCount(1))
        assertEquals(3, DownloadConcurrencyPolicy.resolveWorkerCount(3))
        assertEquals(4, DownloadConcurrencyPolicy.resolveWorkerCount(50))
        assertEquals(250L, DownloadConcurrencyPolicy.backoffDelayMs(0))
        assertEquals(500L, DownloadConcurrencyPolicy.backoffDelayMs(1))
        assertEquals(1000L, DownloadConcurrencyPolicy.backoffDelayMs(2))
        assertEquals(4000L, DownloadConcurrencyPolicy.backoffDelayMs(6))
        assertTrue(DownloadConcurrencyPolicy.shouldRetry(0))
        assertTrue(DownloadConcurrencyPolicy.shouldRetry(3))
        assertFalse(DownloadConcurrencyPolicy.shouldRetry(4))
        assertEquals(4, DownloadConcurrencyPolicy.MAX_CONCURRENT_WORKERS)
    }

    @Test
    fun tagFilterPolicyGuardsStaleGenerationsAndDebounce() {
        val sig1 = TagFilterPolicy.QuerySignature.create("  blue ", 3, false, 25, 1)
        val sig2 = TagFilterPolicy.QuerySignature.create("blue", 3, false, 25, 1)
        val sig3 = TagFilterPolicy.QuerySignature.create("blue", 3, true, 25, 1)
        assertFalse(TagFilterPolicy.shouldReload(sig1, sig2))
        assertTrue(TagFilterPolicy.shouldReload(sig1, sig3))
        assertTrue(TagFilterPolicy.shouldApplyResult(5, 5, destroyed = false))
        assertFalse(TagFilterPolicy.shouldApplyResult(4, 5, destroyed = false))
        assertFalse(TagFilterPolicy.shouldApplyResult(5, 5, destroyed = true))
        assertEquals(TagFilterPolicy.TYPING_DEBOUNCE_MS, TagFilterPolicy.resolveDebounceDelayMs(true))
        assertEquals(0L, TagFilterPolicy.resolveDebounceDelayMs(false))
    }
}
