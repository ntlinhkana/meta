package com.kana.meta.data.cache

import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ChapterPreloadPlanner
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.TransportKind
import com.kana.meta.platform.withLock
import com.kana.meta.ui.screens.reader.ReaderImageRequestFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Path
import kotlin.math.abs

@Immutable
data class ChapterPreloadStatus(
    val galleryId: Int = -1,
    val cachedPagesCount: Int = 0,
    val totalPages: Int = 0,
    val isActive: Boolean = false,
    val allOffline: Boolean = false
)

interface PagePreloadBackend {
    fun isOnDisk(diskCacheKey: String): Boolean
    suspend fun loadTier1Page(galleryId: Int, page: Page, targetUrl: String?): Boolean
    suspend fun loadTier2DiskOnlyPage(galleryId: Int, page: Page, targetUrl: String): Boolean
    suspend fun loadPreviewThumb(galleryId: Int, page: Page, thumbUrl: String): Boolean
}

class CoilPagePreloadBackend(
    private val imageLoader: ImageLoader,
    private val platformContext: PlatformContext = PlatformCoilSupport.platformContext()
) : PagePreloadBackend {

    @OptIn(ExperimentalCoilApi::class)
    override fun isOnDisk(diskCacheKey: String): Boolean {
        if (diskCacheKey.isBlank()) return false
        return runCatching {
            imageLoader.diskCache?.openSnapshot(diskCacheKey)?.use { true } ?: false
        }.getOrDefault(false)
    }

    override suspend fun loadTier1Page(galleryId: Int, page: Page, targetUrl: String?): Boolean {
        val req = ReaderImageRequestFactory.buildRequest(
            context = platformContext,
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
            context = platformContext,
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
            context = platformContext,
            galleryId = galleryId,
            pageIndex = page.index,
            rawUrl = thumbUrl,
            diskOnlyPreload = true
        ) ?: return false
        return imageLoader.execute(req) is SuccessResult
    }
}

class ChapterPreloadManager(
    private val backend: PagePreloadBackend,
    private val usageProvider: () -> DataUsageType,
    private val isWifiProvider: () -> Boolean,
    private val offscreenLimitProvider: () -> Int = { ChapterPreloadPlanner.TIER1_AHEAD },
    private val localPagePathProvider: (galleryId: Int, pageNumberOneBased: Int) -> Path? = { _, _ -> null },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(
        imageLoader: ImageLoader,
        networkMonitor: NetworkMonitor,
        offscreenLimitProvider: () -> Int = { ChapterPreloadPlanner.TIER1_AHEAD },
        localPagePathProvider: (galleryId: Int, pageNumberOneBased: Int) -> Path? = { _, _ -> null },
        platformContext: PlatformContext = PlatformCoilSupport.platformContext()
    ) : this(
        backend = CoilPagePreloadBackend(imageLoader, platformContext),
        usageProvider = { networkMonitor.currentDataUsagePolicy() },
        isWifiProvider = { networkMonitor.transport.value != TransportKind.CELLULAR },
        offscreenLimitProvider = offscreenLimitProvider,
        localPagePathProvider = localPagePathProvider
    )

    private val stateLock = PlatformLock()
    private val completedLock = PlatformLock()

    private var activeGallery: GalleryDetail? = null
    private var activeAnchorPage: Int = 1
    private var mountedDetailGalleryId: Int? = null
    private var inReaderGalleryId: Int? = null
    private var activeSweepJob: Job? = null

    private val _status = MutableStateFlow(ChapterPreloadStatus())
    val status: StateFlow<ChapterPreloadStatus> = _status.asStateFlow()

    private val completedDiskByGallery = LinkedHashMap<Int, MutableSet<Int>>(32)

    fun onDetailMounted(galleryId: Int) {
        if (galleryId <= 0) return
        stateLock.withLock {
            mountedDetailGalleryId = galleryId
        }
    }

    fun markOpeningReader(galleryId: Int) {
        if (galleryId <= 0) return
        stateLock.withLock {
            inReaderGalleryId = galleryId
        }
    }

    val hasActivePreloadOrReaderSession: Boolean
        get() = stateLock.withLock {
            inReaderGalleryId != null || activeSweepJob?.isActive == true
        }

    fun startFromDetail(detail: GalleryDetail, startPageOneBased: Int) {
        if (detail.id <= 0 || detail.pages.isEmpty()) return
        val shouldSkipRestart = stateLock.withLock {
            mountedDetailGalleryId = detail.id
            activeGallery?.id == detail.id && activeSweepJob?.isActive == true
        }
        if (shouldSkipRestart) return
        startChapter(detail, startPageOneBased, includePreviewThumbs = true)
    }

    fun onEnterReader(galleryId: Int, detail: GalleryDetail, currentPageOneBased: Int) {
        if (galleryId <= 0 || detail.pages.isEmpty()) return
        val clamped = currentPageOneBased.coerceIn(1, detail.pages.size)
        val shouldKeepRunning = stateLock.withLock {
            inReaderGalleryId = galleryId
            activeGallery?.id == galleryId &&
                activeSweepJob?.isActive == true &&
                abs(activeAnchorPage - clamped) <= 2
        }
        if (shouldKeepRunning) return
        startChapter(detail, clamped, includePreviewThumbs = false)
    }

    fun onPageChanged(galleryId: Int, newPageOneBased: Int) {
        val decision = stateLock.withLock {
            val detail = activeGallery?.takeIf { it.id == galleryId } ?: return
            val clamped = newPageOneBased.coerceIn(1, detail.pages.size.coerceAtLeast(1))
            val running = activeSweepJob?.isActive == true
            val completed = completedDiskByGallery[galleryId]
            val upcomingReady = completed != null && completedLock.withLock {
                (clamped..minOf(detail.pages.size, clamped + 4)).all { it in completed }
            }
            val completedSize = completed?.let { completedLock.withLock { it.size } } ?: 0
            when {
                running && clamped == activeAnchorPage -> null
                running && upcomingReady && abs(clamped - activeAnchorPage) <= 3 -> null
                !running && clamped == activeAnchorPage && completedSize >= detail.pages.size -> null
                else -> detail to clamped
            }
        } ?: return
        startChapter(decision.first, decision.second, includePreviewThumbs = false)
    }

    fun onLeaveReader(galleryId: Int) {
        stateLock.withLock {
            if (inReaderGalleryId == galleryId) {
                inReaderGalleryId = null
            }
            if (mountedDetailGalleryId != galleryId && activeGallery?.id == galleryId) {
                cancelActiveSweepLocked(galleryId)
            }
        }
    }

    fun onLeaveDetailWithoutReader(galleryId: Int) {
        stateLock.withLock {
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
        val hasIndexedLocalPage: (Int, Page) -> Boolean = { pageNum, page ->
            !page.localPath.isNullOrBlank() || localPagePathProvider(detail.id, pageNum) != null
        }
        val localCount = detail.pages.count { page -> hasIndexedLocalPage(page.index + 1, page) }
        val isLocal = detail.isLocal || localCount == detail.pages.size
        if (!isLocal && usage == DataUsageType.NONE) return

        val clampedAnchor = currentPageOneBased.coerceIn(1, detail.pages.size)
        val totalPages = detail.pages.size

        if (isLocal) {
            stateLock.withLock {
                activeGallery = detail
                activeAnchorPage = clampedAnchor
                activeSweepJob?.cancel()
                activeSweepJob = null
            }
            publishStatus(detail.id, totalPages, totalPages, isActive = false, allOffline = true)
            return
        }

        val jobToStart: Job = stateLock.withLock {
            activeGallery = detail
            activeAnchorPage = clampedAnchor
            activeSweepJob?.cancel()
            val completedSet = completedDiskByGallery.getOrPut(detail.id) { HashSet() }
            completedLock.withLock {
                for (page in detail.pages) {
                    val pageNum = page.index + 1
                    if (hasIndexedLocalPage(pageNum, page)) {
                        completedSet.add(pageNum)
                    }
                }
            }
            while (completedDiskByGallery.size > 32) {
                val eldest = completedDiskByGallery.keys.firstOrNull { it != detail.id } ?: break
                completedDiskByGallery.remove(eldest)
            }

            val lazyJob = scope.launch(start = CoroutineStart.LAZY) {
                val hotWindowAhead = offscreenLimitProvider().coerceIn(1, PlatformCoilSupport.recommendedTier1PreloadAhead())
                val initialSnapshot = completedLock.withLock { completedSet.toSet() }
                val initialPlan = ChapterPreloadPlanner.buildPlan(
                    totalPages = totalPages,
                    currentPageOneBased = clampedAnchor,
                    completedDiskPages = initialSnapshot,
                    isLocal = false,
                    tier1Ahead = hotWindowAhead
                )

                val tier1Concurrency = ChapterPreloadPlanner.resolveConcurrency(isWifiProvider())
                val tier1Semaphore = Semaphore(tier1Concurrency)
                val tier1Jobs = initialPlan.tier1HotPages.mapNotNull { pageNum ->
                    val page = detail.pages.getOrNull(pageNum - 1) ?: return@mapNotNull null
                    if (hasIndexedLocalPage(pageNum, page)) return@mapNotNull null
                    launch {
                        tier1Semaphore.withPermit {
                            val liveUsage = usageProvider()
                            if (liveUsage == DataUsageType.NONE) return@withPermit
                            val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, liveUsage) ?: return@withPermit
                            val ok = runCatching {
                                backend.loadTier1Page(detail.id, page, targetUrl)
                            }.getOrElse { e ->
                                if (e is CancellationException) throw e
                                false
                            }
                            if (ok) {
                                val sizeNow = completedLock.withLock {
                                    completedSet.add(pageNum)
                                    completedSet.size
                                }
                                publishStatus(detail.id, sizeNow, totalPages, isActive = sizeNow < totalPages)
                            }
                        }
                    }
                }
                tier1Jobs.joinAll()

                for (i in detail.pages.indices) {
                    val pageNum = i + 1
                    val already = completedLock.withLock { pageNum in completedSet }
                    if (already) continue
                    val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(detail.pages[i], usage) ?: continue
                    if (backend.isOnDisk(targetUrl)) {
                        completedLock.withLock { completedSet.add(pageNum) }
                    }
                }
                val afterProbeSize = completedLock.withLock { completedSet.size }
                publishStatus(detail.id, afterProbeSize, totalPages, isActive = afterProbeSize < totalPages)

                val completedSnapshot = completedLock.withLock { completedSet.toSet() }
                val sweepPlan = ChapterPreloadPlanner.buildPlan(
                    totalPages = totalPages,
                    currentPageOneBased = clampedAnchor,
                    completedDiskPages = completedSnapshot,
                    isLocal = false,
                    tier1Ahead = hotWindowAhead
                )

                val sweepConcurrency = ChapterPreloadPlanner.resolveConcurrency(isWifiProvider())
                val tier2Semaphore = Semaphore(sweepConcurrency)
                val tier2Jobs = sweepPlan.tier2SweepPages.mapNotNull { pageNum ->
                    val page = detail.pages.getOrNull(pageNum - 1) ?: return@mapNotNull null
                    if (hasIndexedLocalPage(pageNum, page)) return@mapNotNull null
                    launch {
                        tier2Semaphore.withPermit {
                            val already = completedLock.withLock { pageNum in completedSet }
                            if (already) return@withPermit
                            val liveUsage = usageProvider()
                            if (liveUsage == DataUsageType.NONE) return@withPermit
                            val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, liveUsage) ?: return@withPermit
                            if (backend.isOnDisk(targetUrl)) {
                                val sizeNow = completedLock.withLock {
                                    completedSet.add(pageNum)
                                    completedSet.size
                                }
                                publishStatus(detail.id, sizeNow, totalPages, isActive = sizeNow < totalPages)
                                return@withPermit
                            }
                            val ok = runCatching {
                                backend.loadTier2DiskOnlyPage(detail.id, page, targetUrl)
                            }.getOrElse { e ->
                                if (e is CancellationException) throw e
                                false
                            }
                            if (ok) {
                                val sizeNow = completedLock.withLock {
                                    completedSet.add(pageNum)
                                    completedSet.size
                                }
                                publishStatus(detail.id, sizeNow, totalPages, isActive = sizeNow < totalPages)
                            }
                        }
                    }
                }

                val thumbJobs = if (includePreviewThumbs) {
                    val thumbSemaphore = Semaphore(if (isWifiProvider()) 4 else 2)
                    detail.pages.mapNotNull { page ->
                        if (hasIndexedLocalPage(page.index + 1, page)) return@mapNotNull null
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
                val finalSize = completedLock.withLock { completedSet.size }
                publishStatus(detail.id, finalSize.coerceAtMost(totalPages), totalPages, isActive = false)
                thumbJobs.joinAll()
            }
            activeSweepJob = lazyJob
            lazyJob
        }
        jobToStart.start()
    }

    internal suspend fun awaitActiveSweepForTest() {
        val job = stateLock.withLock { activeSweepJob }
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

    private fun publishStatus(
        galleryId: Int,
        cachedCount: Int,
        totalPages: Int,
        isActive: Boolean,
        allOffline: Boolean = false
    ) {
        val currentActiveId = stateLock.withLock { activeGallery?.id }
        if (currentActiveId != galleryId) return
        _status.value = ChapterPreloadStatus(
            galleryId = galleryId,
            cachedPagesCount = cachedCount.coerceIn(0, totalPages),
            totalPages = totalPages,
            isActive = isActive,
            allOffline = allOffline
        )
    }

    companion object {
        const val MAX_IOS_TIER1_AHEAD: Int = 8
    }
}
