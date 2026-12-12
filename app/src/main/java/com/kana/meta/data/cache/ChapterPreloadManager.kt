package com.kana.meta.data.cache

import android.content.Context
import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import coil3.request.CachePolicy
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Collections
import kotlin.math.abs

@Immutable
data class ChapterPreloadStatus(
    val galleryId: Int = -1,
    val cachedPagesCount: Int = 0,
    val totalPages: Int = 0,
    val isActive: Boolean = false
)

interface PagePreloadBackend {
    fun isOnDisk(diskCacheKey: String): Boolean
    suspend fun loadTier1Page(galleryId: Int, page: Page, targetUrl: String?): Boolean
    suspend fun loadTier2DiskOnlyPage(galleryId: Int, page: Page, targetUrl: String): Boolean
    suspend fun loadPreviewThumb(galleryId: Int, page: Page, thumbUrl: String): Boolean
}

class CoilPagePreloadBackend(
    private val appContext: Context,
    private val imageLoader: ImageLoader
) : PagePreloadBackend {

    override fun isOnDisk(diskCacheKey: String): Boolean {
        if (diskCacheKey.isBlank()) return false
        return runCatching {
            imageLoader.diskCache?.openSnapshot(diskCacheKey)?.use { true } ?: false
        }.getOrDefault(false)
    }

    override suspend fun loadTier1Page(galleryId: Int, page: Page, targetUrl: String?): Boolean {
        val req = ReaderImageRequestFactory.buildRequest(
            context = appContext,
            galleryId = galleryId,
            page = page,
            overrideUrl = targetUrl,
            memoryCachePolicy = CachePolicy.ENABLED,
            diskOnlyPreload = false
        )
        return imageLoader.execute(req) is SuccessResult
    }

    override suspend fun loadTier2DiskOnlyPage(galleryId: Int, page: Page, targetUrl: String): Boolean {
        val req = ReaderImageRequestFactory.buildRequest(
            context = appContext,
            galleryId = galleryId,
            page = page,
            overrideUrl = targetUrl,
            memoryCachePolicy = CachePolicy.DISABLED,
            diskOnlyPreload = true
        )
        return imageLoader.execute(req) is SuccessResult
    }

    override suspend fun loadPreviewThumb(galleryId: Int, page: Page, thumbUrl: String): Boolean {
        val req = CoverImageRequestFactory.buildPreviewThumb(
            context = appContext,
            galleryId = galleryId,
            pageIndex = page.index,
            rawUrl = thumbUrl
        ) ?: return false
        return imageLoader.execute(req) is SuccessResult
    }
}

class ChapterPreloadManager(
    private val backend: PagePreloadBackend,
    private val usageProvider: () -> DataUsageType,
    private val isWifiProvider: () -> Boolean,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(
        appContext: Context,
        imageLoader: ImageLoader,
        networkMonitor: NetworkMonitor
    ) : this(
        backend = CoilPagePreloadBackend(appContext, imageLoader),
        usageProvider = { networkMonitor.currentDataUsagePolicy() },
        isWifiProvider = { networkMonitor.transport.value != TransportKind.CELLULAR }
    )

    private val stateLock = Any()

    private var activeGallery: GalleryDetail? = null
    private var activeAnchorPage: Int = 1
    private var mountedDetailGalleryId: Int? = null
    private var inReaderGalleryId: Int? = null
    private var activeSweepJob: Job? = null

    private val _status = MutableStateFlow(ChapterPreloadStatus())
    val status: StateFlow<ChapterPreloadStatus> = _status.asStateFlow()

    private val completedDiskByGallery = object : LinkedHashMap<Int, MutableSet<Int>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, MutableSet<Int>>?): Boolean {
            return size > 32
        }
    }

    fun onDetailMounted(galleryId: Int) {
        if (galleryId <= 0) return
        synchronized(stateLock) {
            mountedDetailGalleryId = galleryId
        }
    }

    fun markOpeningReader(galleryId: Int) {
        if (galleryId <= 0) return
        synchronized(stateLock) {
            inReaderGalleryId = galleryId
        }
    }

    fun startFromDetail(detail: GalleryDetail, startPageOneBased: Int) {
        if (detail.pages.isEmpty()) return
        val shouldSkipRestart = synchronized(stateLock) {
            mountedDetailGalleryId = detail.id
            activeGallery?.id == detail.id && activeSweepJob?.isActive == true
        }
        if (shouldSkipRestart) return
        startChapter(detail, startPageOneBased, includePreviewThumbs = true)
    }

    fun onEnterReader(galleryId: Int, detail: GalleryDetail, currentPageOneBased: Int) {
        if (detail.pages.isEmpty()) return
        val clamped = currentPageOneBased.coerceIn(1, detail.pages.size)
        val shouldKeepRunning = synchronized(stateLock) {
            inReaderGalleryId = galleryId
            activeGallery?.id == galleryId &&
                activeSweepJob?.isActive == true &&
                abs(activeAnchorPage - clamped) <= 2
        }
        if (shouldKeepRunning) return
        startChapter(detail, clamped, includePreviewThumbs = false)
    }

    fun onPageChanged(galleryId: Int, newPageOneBased: Int) {
        val decision = synchronized(stateLock) {
            val detail = activeGallery?.takeIf { it.id == galleryId } ?: return
            val clamped = newPageOneBased.coerceIn(1, detail.pages.size.coerceAtLeast(1))
            val running = activeSweepJob?.isActive == true
            val completed = completedDiskByGallery[galleryId]
            val upcomingReady = completed != null && (clamped..minOf(detail.pages.size, clamped + 4)).all { it in completed }
            when {
                running && clamped == activeAnchorPage -> null
                running && upcomingReady && abs(clamped - activeAnchorPage) <= 3 -> null
                !running && clamped == activeAnchorPage && completed != null && completed.size >= detail.pages.size -> null
                else -> detail to clamped
            }
        } ?: return
        startChapter(decision.first, decision.second, includePreviewThumbs = false)
    }

    fun onLeaveReader(galleryId: Int) {
        synchronized(stateLock) {
            if (inReaderGalleryId == galleryId) {
                inReaderGalleryId = null
            }
            if (mountedDetailGalleryId != galleryId && activeGallery?.id == galleryId) {
                cancelActiveSweepLocked(galleryId)
            }
        }
    }

    fun onLeaveDetailWithoutReader(galleryId: Int) {
        synchronized(stateLock) {
            if (mountedDetailGalleryId == galleryId) {
                mountedDetailGalleryId = null
            }
            if (inReaderGalleryId == galleryId) {
                return
            }
            if (activeGallery?.id == galleryId) {
                cancelActiveSweepLocked(galleryId)
            }
        }
    }

    fun startChapter(
        detail: GalleryDetail,
        currentPageOneBased: Int,
        includePreviewThumbs: Boolean = false
    ) {
        if (detail.pages.isEmpty()) return
        val usage = usageProvider()
        val isLocal = detail.isLocal || detail.pages.all { !it.localPath.isNullOrBlank() }
        if (!isLocal && usage == DataUsageType.NONE) return

        val clampedAnchor = currentPageOneBased.coerceIn(1, detail.pages.size)
        val completedSet = synchronized(stateLock) {
            activeGallery = detail
            activeAnchorPage = clampedAnchor
            activeSweepJob?.cancel()
            completedDiskByGallery.getOrPut(detail.id) {
                Collections.synchronizedSet(HashSet())
            }
        }

        val totalPages = detail.pages.size
        val job = scope.launch {
            if (!isLocal) {
                for (i in detail.pages.indices) {
                    val pageNum = i + 1
                    if (pageNum in completedSet) continue
                    val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(detail.pages[i], usage) ?: continue
                    if (backend.isOnDisk(targetUrl)) {
                        completedSet.add(pageNum)
                    }
                }
                publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages)
            } else {
                publishStatus(detail.id, totalPages, totalPages, isActive = false)
            }

            val completedSnapshot = synchronized(completedSet) { completedSet.toSet() }
            val plan = ChapterPreloadPlanner.buildPlan(
                totalPages = totalPages,
                currentPageOneBased = clampedAnchor,
                completedDiskPages = completedSnapshot,
                isLocal = isLocal
            )

            val tier1Concurrency = if (isLocal) 2 else ChapterPreloadPlanner.resolveConcurrency(isWifiProvider())
            val tier1Semaphore = Semaphore(tier1Concurrency)
            val tier1Jobs = plan.tier1HotPages.mapNotNull { pageNum ->
                val page = detail.pages.getOrNull(pageNum - 1) ?: return@mapNotNull null
                launch {
                    tier1Semaphore.withPermit {
                        val liveUsage = usageProvider()
                        if (!isLocal && liveUsage == DataUsageType.NONE) return@withPermit
                        val targetUrl = if (isLocal) null else ChapterPreloadPlanner.resolveTargetUrl(page, liveUsage)
                        if (!isLocal && targetUrl == null) return@withPermit
                        val ok = runCatching {
                            backend.loadTier1Page(detail.id, page, targetUrl)
                        }.getOrElse { e ->
                            if (e is CancellationException) throw e
                            false
                        }
                        if (ok && !isLocal) {
                            completedSet.add(pageNum)
                            publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages)
                        }
                    }
                }
            }
            tier1Jobs.joinAll()

            if (isLocal) {
                publishStatus(detail.id, totalPages, totalPages, isActive = false)
                return@launch
            }

            val sweepConcurrency = ChapterPreloadPlanner.resolveConcurrency(isWifiProvider())
            val tier2Semaphore = Semaphore(sweepConcurrency)
            val tier2Jobs = plan.tier2SweepPages.mapNotNull { pageNum ->
                val page = detail.pages.getOrNull(pageNum - 1) ?: return@mapNotNull null
                launch {
                    tier2Semaphore.withPermit {
                        if (pageNum in completedSet) return@withPermit
                        val liveUsage = usageProvider()
                        if (liveUsage == DataUsageType.NONE) return@withPermit
                        val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, liveUsage) ?: return@withPermit
                        if (backend.isOnDisk(targetUrl)) {
                            completedSet.add(pageNum)
                            publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages)
                            return@withPermit
                        }
                        val ok = runCatching {
                            backend.loadTier2DiskOnlyPage(detail.id, page, targetUrl)
                        }.getOrElse { e ->
                            if (e is CancellationException) throw e
                            false
                        }
                        if (ok) {
                            completedSet.add(pageNum)
                            publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages)
                        }
                    }
                }
            }

            val thumbJobs = if (includePreviewThumbs) {
                val thumbSemaphore = Semaphore(if (isWifiProvider()) 4 else 2)
                detail.pages.mapNotNull { page ->
                    if (!page.localPath.isNullOrBlank()) return@mapNotNull null
                    val thumbUrl = page.thumbUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
                    if (thumbUrl.isBlank()) return@mapNotNull null
                    launch {
                        thumbSemaphore.withPermit {
                            if (usageProvider() == DataUsageType.NONE) return@withPermit
                            runCatching {
                                backend.loadPreviewThumb(detail.id, page, thumbUrl)
                            }.onFailure { e ->
                                if (e is CancellationException) throw e
                            }
                        }
                    }
                }
            } else {
                emptyList()
            }

            tier2Jobs.joinAll()
            publishStatus(detail.id, completedSet.size.coerceAtMost(totalPages), totalPages, isActive = false)
            thumbJobs.joinAll()
        }

        synchronized(stateLock) {
            activeSweepJob = job
        }
    }

    internal suspend fun awaitActiveSweepForTest() {
        val job = synchronized(stateLock) { activeSweepJob }
        job?.join()
    }

    private fun cancelActiveSweepLocked(galleryId: Int) {
        activeSweepJob?.cancel()
        activeSweepJob = null
        val cur = _status.value
        if (cur.galleryId == galleryId) {
            _status.value = cur.copy(isActive = false)
        }
    }

    private fun publishStatus(galleryId: Int, cachedCount: Int, totalPages: Int, isActive: Boolean) {
        val currentActiveId = synchronized(stateLock) { activeGallery?.id }
        if (currentActiveId != galleryId) return
        _status.value = ChapterPreloadStatus(
            galleryId = galleryId,
            cachedPagesCount = cachedCount.coerceIn(0, totalPages),
            totalPages = totalPages,
            isActive = isActive
        )
    }
}
