package com.kana.meta.data.cache

import android.content.Context
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.SuccessResult
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ChapterPreloadPlanner
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.TransportKind
import com.kana.meta.ui.screens.reader.ReaderImageRequestFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Collections

class ChapterPreloadManager(
    private val appContext: Context,
    private val imageLoader: ImageLoader,
    private val networkMonitor: NetworkMonitor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()

    private var activeGallery: GalleryDetail? = null
    private var inReaderGalleryId: Int? = null
    private var activeSweepJob: Job? = null
    private var activeThumbDisposables: List<Disposable> = emptyList()

    private val completedDiskByGallery = object : LinkedHashMap<Int, MutableSet<Int>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, MutableSet<Int>>?): Boolean {
            return size > 32
        }
    }

    fun startFromDetail(detail: GalleryDetail, startPageOneBased: Int) {
        val usage = networkMonitor.currentDataUsagePolicy()
        if (!detail.isLocal && usage != DataUsageType.NONE) {
            enqueueAllPreviewThumbs(detail)
        }
        startChapter(detail, startPageOneBased)
    }

    fun onEnterReader(galleryId: Int, detail: GalleryDetail, currentPageOneBased: Int) {
        synchronized(stateLock) {
            inReaderGalleryId = galleryId
        }
        startChapter(detail, currentPageOneBased)
    }

    fun onPageChanged(galleryId: Int, newPageOneBased: Int) {
        val detail = synchronized(stateLock) {
            activeGallery?.takeIf { it.id == galleryId }
        } ?: return
        startChapter(detail, newPageOneBased)
    }

    fun onLeaveReader(galleryId: Int) {
        synchronized(stateLock) {
            if (inReaderGalleryId == galleryId) {
                inReaderGalleryId = null
            }
            if (activeGallery?.id == galleryId) {
                activeSweepJob?.cancel()
                activeSweepJob = null
            }
        }
    }

    fun onLeaveDetailWithoutReader(galleryId: Int) {
        synchronized(stateLock) {
            if (inReaderGalleryId == galleryId) {
                return
            }
            if (activeGallery?.id == galleryId) {
                activeSweepJob?.cancel()
                activeSweepJob = null
                cancelPreviewThumbsLocked()
            }
        }
    }

    fun startChapter(detail: GalleryDetail, currentPageOneBased: Int) {
        if (detail.pages.isEmpty()) return
        val usage = networkMonitor.currentDataUsagePolicy()
        if (!detail.isLocal && usage == DataUsageType.NONE) return

        val completedSet = synchronized(stateLock) {
            val switched = activeGallery?.id != detail.id
            activeGallery = detail
            activeSweepJob?.cancel()
            if (switched) {
                cancelPreviewThumbsLocked()
            }
            completedDiskByGallery.getOrPut(detail.id) {
                Collections.synchronizedSet(HashSet())
            }
        }

        val isLocal = detail.isLocal || detail.pages.all { !it.localPath.isNullOrBlank() }
        val completedSnapshot = synchronized(completedSet) { completedSet.toSet() }
        val plan = ChapterPreloadPlanner.buildPlan(
            totalPages = detail.pages.size,
            currentPageOneBased = currentPageOneBased,
            completedDiskPages = completedSnapshot,
            isLocal = isLocal
        )

        val job = scope.launch {
            val isWifi = networkMonitor.transport.value != TransportKind.CELLULAR
            val tier1Semaphore = Semaphore(if (isLocal) 2 else ChapterPreloadPlanner.resolveConcurrency(isWifi))

            val tier1Jobs = plan.tier1HotPages.mapNotNull { pageNum ->
                val page = detail.pages.getOrNull(pageNum - 1) ?: return@mapNotNull null
                launch {
                    tier1Semaphore.withPermit {
                        executePageLoad(
                            galleryId = detail.id,
                            page = page,
                            usage = usage,
                            memoryPolicy = CachePolicy.ENABLED,
                            completedDiskSet = completedSet
                        )
                    }
                }
            }
            tier1Jobs.joinAll()

            if (isLocal || plan.tier2SweepPages.isEmpty()) return@launch

            val sweepConcurrency = ChapterPreloadPlanner.resolveConcurrency(
                networkMonitor.transport.value != TransportKind.CELLULAR
            )
            val tier2Semaphore = Semaphore(sweepConcurrency)
            val tier2Jobs = plan.tier2SweepPages.mapNotNull { pageNum ->
                val page = detail.pages.getOrNull(pageNum - 1) ?: return@mapNotNull null
                launch {
                    tier2Semaphore.withPermit {
                        val liveUsage = networkMonitor.currentDataUsagePolicy()
                        if (liveUsage == DataUsageType.NONE) return@withPermit
                        executePageLoad(
                            galleryId = detail.id,
                            page = page,
                            usage = liveUsage,
                            memoryPolicy = CachePolicy.DISABLED,
                            completedDiskSet = completedSet
                        )
                    }
                }
            }
            tier2Jobs.joinAll()
        }

        synchronized(stateLock) {
            activeSweepJob = job
        }
    }

    private suspend fun executePageLoad(
        galleryId: Int,
        page: Page,
        usage: DataUsageType,
        memoryPolicy: CachePolicy,
        completedDiskSet: MutableSet<Int>
    ) {
        try {
            val req = if (!page.localPath.isNullOrBlank()) {
                ReaderImageRequestFactory.buildRequest(
                    context = appContext,
                    galleryId = galleryId,
                    page = page,
                    memoryCachePolicy = memoryPolicy
                )
            } else {
                val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, usage) ?: return
                ReaderImageRequestFactory.buildRequest(
                    context = appContext,
                    galleryId = galleryId,
                    page = page,
                    overrideUrl = targetUrl,
                    memoryCachePolicy = memoryPolicy
                )
            }
            val result = imageLoader.execute(req)
            if (result is SuccessResult && page.localPath.isNullOrBlank()) {
                completedDiskSet.add(page.index)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    private fun enqueueAllPreviewThumbs(detail: GalleryDetail) {
        val disposables = ArrayList<Disposable>(detail.pages.size)
        for (page in detail.pages) {
            if (!page.localPath.isNullOrBlank()) continue
            val url = page.thumbUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
            val req = CoverImageRequestFactory.buildPreviewThumb(appContext, detail.id, page.index, url) ?: continue
            disposables.add(imageLoader.enqueue(req))
        }
        synchronized(stateLock) {
            cancelPreviewThumbsLocked()
            activeThumbDisposables = disposables
        }
    }

    private fun cancelPreviewThumbsLocked() {
        activeThumbDisposables.forEach { it.dispose() }
        activeThumbDisposables = emptyList()
    }
}
