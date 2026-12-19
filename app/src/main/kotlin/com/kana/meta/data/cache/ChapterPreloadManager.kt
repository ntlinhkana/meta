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
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.TransportKind
import com.kana.meta.ui.screens.reader.ReaderImageRequestFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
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
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val localPageFileProvider: (galleryId: Int, pageNumberOneBased: Int) -> File? = { _, _ -> null },
    private val tier1AheadProvider: () -> Int = { ChapterPreloadPlanner.TIER1_AHEAD },
    private val allowFullDetailPreloadOnCellularProvider: () -> Boolean = { false }
) {
    private data class CompletedKey(
        val galleryId: Int,
        val usage: DataUsageType
    )

    constructor(
        appContext: Context,
        imageLoader: ImageLoader,
        networkMonitor: NetworkMonitor,
        localPageFileProvider: (galleryId: Int, pageNumberOneBased: Int) -> File? = { _, _ -> null },
        tier1AheadProvider: () -> Int = { ChapterPreloadPlanner.TIER1_AHEAD },
        allowFullDetailPreloadOnCellularProvider: () -> Boolean = { false }
    ) : this(
        backend = CoilPagePreloadBackend(appContext, imageLoader),
        usageProvider = { networkMonitor.currentDataUsagePolicy() },
        isWifiProvider = { networkMonitor.transport.value != TransportKind.CELLULAR },
        localPageFileProvider = localPageFileProvider,
        tier1AheadProvider = tier1AheadProvider,
        allowFullDetailPreloadOnCellularProvider = allowFullDetailPreloadOnCellularProvider
    )

    private val stateLock = Any()

    private var activeGallery: GalleryDetail? = null
    private var activeAnchorPage: Int = 1
    private var mountedDetailGalleryId: Int? = null
    private var inReaderGalleryId: Int? = null
    private var activeSweepJob: Job? = null
    private var activeSweepCellularCapped: Boolean = false

    private val _status = MutableStateFlow(ChapterPreloadStatus())
    val status: StateFlow<ChapterPreloadStatus> = _status.asStateFlow()

    private val completedDiskByGallery = object : LinkedHashMap<CompletedKey, MutableSet<Int>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CompletedKey, MutableSet<Int>>?): Boolean {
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
        startChapter(detail, startPageOneBased, includePreviewThumbs = true, fromDetailOnly = true)
    }

    fun onEnterReader(galleryId: Int, detail: GalleryDetail, currentPageOneBased: Int) {
        if (detail.pages.isEmpty()) return
        val clamped = currentPageOneBased.coerceIn(1, detail.pages.size)
        val shouldKeepRunning = synchronized(stateLock) {
            inReaderGalleryId = galleryId
            !activeSweepCellularCapped &&
                activeGallery?.id == galleryId &&
                activeSweepJob?.isActive == true &&
                abs(activeAnchorPage - clamped) <= 2
        }
        if (shouldKeepRunning) return
        startChapter(detail, clamped, includePreviewThumbs = false, fromDetailOnly = false)
    }

    fun onPageChanged(galleryId: Int, newPageOneBased: Int) {
        val liveUsage = usageProvider()
        val decision = synchronized(stateLock) {
            val detail = activeGallery?.takeIf { it.id == galleryId } ?: return
            val clamped = newPageOneBased.coerceIn(1, detail.pages.size.coerceAtLeast(1))
            val running = activeSweepJob?.isActive == true
            val completed = completedDiskByGallery[CompletedKey(galleryId, liveUsage)]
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

    fun hasActivePreloadOrReaderSession(): Boolean = synchronized(stateLock) {
        activeSweepJob?.isActive == true || inReaderGalleryId != null
    }

    fun onLeaveReader(galleryId: Int) {
        synchronized(stateLock) {
            if (galleryId <= 0 || inReaderGalleryId == galleryId) {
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

    private fun isPageAlreadyLocal(galleryId: Int, page: Page): Boolean {
        if (ArchivePageUri.isArchiveUri(page.localPath) || ArchivePageUri.isArchiveUri(page.imageUrl)) {
            return true
        }
        return resolveExistingLocalPageFile(galleryId, page) != null
    }

    private fun resolveExistingLocalPageFile(galleryId: Int, page: Page): File? {
        val indexed = localPageFileProvider(galleryId, page.index + 1)
        if (indexed != null && indexed.isFile && indexed.length() > 0L) {
            return indexed
        }
        val embedded = page.localPath?.takeIf { it.isNotBlank() }?.let(::File)
        if (embedded != null && embedded.isFile && embedded.length() > 0L) {
            return embedded
        }
        return null
    }

    fun startChapter(
        detail: GalleryDetail,
        currentPageOneBased: Int,
        includePreviewThumbs: Boolean = false,
        fromDetailOnly: Boolean = false
    ) {
        if (detail.pages.isEmpty()) return
        val usage = usageProvider()
        val totalPages = detail.pages.size
        val clampedAnchor = currentPageOneBased.coerceIn(1, totalPages)
        val declaredFullyLocal = detail.isLocal || detail.pages.all { !it.localPath.isNullOrBlank() }
        if (declaredFullyLocal) {
            synchronized(stateLock) {
                activeGallery = detail
                activeAnchorPage = clampedAnchor
                activeSweepCellularCapped = false
                activeSweepJob?.cancel()
                activeSweepJob = null
            }
            publishStatus(detail.id, totalPages, totalPages, isActive = false, allOffline = true)
            return
        }

        val capDetailOnCellular = fromDetailOnly &&
            synchronized(stateLock) { inReaderGalleryId != detail.id } &&
            !isWifiProvider() &&
            !allowFullDetailPreloadOnCellularProvider()

        val completedKey = CompletedKey(detail.id, usage)
        lateinit var completedSet: MutableSet<Int>

        val job = scope.launch(start = CoroutineStart.LAZY) {
            val localPageNums = HashSet<Int>(totalPages)
            for (page in detail.pages) {
                if (isPageAlreadyLocal(detail.id, page)) {
                    localPageNums.add(page.index + 1)
                }
            }
            if (localPageNums.size >= totalPages) {
                publishStatus(detail.id, totalPages, totalPages, isActive = false, allOffline = true)
                return@launch
            }
            if (usage == DataUsageType.NONE) {
                if (localPageNums.isNotEmpty()) {
                    publishStatus(detail.id, localPageNums.size, totalPages, isActive = false, allOffline = false)
                }
                return@launch
            }
            if (localPageNums.isNotEmpty()) {
                completedSet.addAll(localPageNums)
            }
            val completedSnapshot = synchronized(completedSet) { completedSet.toSet() }
            val effectiveTier1Ahead = if (capDetailOnCellular) {
                (CELLULAR_DETAIL_PAGE_CAP - 1).coerceAtLeast(0)
            } else {
                tier1AheadProvider()
            }

            val plan = ChapterPreloadPlanner.buildPlan(
                totalPages = totalPages,
                currentPageOneBased = clampedAnchor,
                completedDiskPages = completedSnapshot,
                isLocal = false,
                tier1Ahead = effectiveTier1Ahead
            )

            val rawTier1Pages = plan.tier1HotPages.filterNot { it in localPageNums }
            val tier1Pages = if (capDetailOnCellular) {
                rawTier1Pages.take(CELLULAR_DETAIL_PAGE_CAP)
            } else {
                rawTier1Pages
            }
            val hasPendingWork = tier1Pages.isNotEmpty() || (!capDetailOnCellular && completedSnapshot.size < totalPages)
            publishStatus(detail.id, completedSnapshot.size, totalPages, isActive = hasPendingWork, allOffline = false)
            if (tier1Pages.isNotEmpty()) {
                val tier1Concurrency = ChapterPreloadPlanner.resolveConcurrency(isWifiProvider())
                val workerCount = minOf(tier1Concurrency, tier1Pages.size)
                val cursor = AtomicInteger(0)
                val tier1Workers = ArrayList<Job>(workerCount)
                repeat(workerCount) {
                    tier1Workers.add(
                        launch {
                            while (true) {
                                val idx = cursor.getAndIncrement()
                                if (idx >= tier1Pages.size) break
                                val pageNum = tier1Pages[idx]
                                val page = detail.pages.getOrNull(pageNum - 1) ?: continue
                                if (isPageAlreadyLocal(detail.id, page)) {
                                    completedSet.add(pageNum)
                                    publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages, allOffline = false)
                                    continue
                                }
                                val liveUsage = usageProvider()
                                if (liveUsage == DataUsageType.NONE) continue
                                val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, liveUsage) ?: continue
                                val ok = runCatching {
                                    backend.loadTier1Page(detail.id, page, targetUrl)
                                }.getOrElse { e ->
                                    if (e is CancellationException) throw e
                                    false
                                }
                                if (ok) {
                                    completedSet.add(pageNum)
                                    publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages, allOffline = false)
                                }
                            }
                        }
                    )
                }
                tier1Workers.joinAll()
            }

            val tier2Pages = if (capDetailOnCellular) {
                emptyList()
            } else {
                plan.tier2SweepPages.filterNot { it in localPageNums }
            }
            val tier2Workers = if (tier2Pages.isNotEmpty()) {
                val sweepConcurrency = ChapterPreloadPlanner.resolveConcurrency(isWifiProvider())
                val workerCount = minOf(sweepConcurrency, tier2Pages.size)
                val cursor = AtomicInteger(0)
                val workers = ArrayList<Job>(workerCount)
                repeat(workerCount) {
                    workers.add(
                        launch {
                            while (true) {
                                val idx = cursor.getAndIncrement()
                                if (idx >= tier2Pages.size) break
                                val pageNum = tier2Pages[idx]
                                if (pageNum in completedSet) continue
                                val page = detail.pages.getOrNull(pageNum - 1) ?: continue
                                if (isPageAlreadyLocal(detail.id, page)) {
                                    completedSet.add(pageNum)
                                    publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages, allOffline = false)
                                    continue
                                }
                                val liveUsage = usageProvider()
                                if (liveUsage == DataUsageType.NONE) continue
                                val targetUrl = ChapterPreloadPlanner.resolveTargetUrl(page, liveUsage) ?: continue
                                if (backend.isOnDisk(targetUrl)) {
                                    completedSet.add(pageNum)
                                    publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages, allOffline = false)
                                    continue
                                }
                                val ok = runCatching {
                                    backend.loadTier2DiskOnlyPage(detail.id, page, targetUrl)
                                }.getOrElse { e ->
                                    if (e is CancellationException) throw e
                                    false
                                }
                                if (ok) {
                                    completedSet.add(pageNum)
                                    publishStatus(detail.id, completedSet.size, totalPages, isActive = completedSet.size < totalPages, allOffline = false)
                                }
                            }
                        }
                    )
                }
                workers
            } else {
                emptyList()
            }

            val thumbWorkers = if (includePreviewThumbs) {
                val thumbTargets = ArrayList<Pair<Page, String>>(detail.pages.size)
                for (page in detail.pages) {
                    if (capDetailOnCellular && thumbTargets.size >= CELLULAR_DETAIL_THUMB_CAP) break
                    if (resolveExistingLocalPageFile(detail.id, page) != null) continue
                    val thumbUrl = page.thumbUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
                    if (thumbUrl.isNotBlank()) {
                        thumbTargets.add(page to thumbUrl)
                    }
                }
                if (thumbTargets.isEmpty()) {
                    emptyList()
                } else {
                    val thumbConcurrency = if (isWifiProvider()) 4 else 2
                    val workerCount = minOf(thumbConcurrency, thumbTargets.size)
                    val cursor = AtomicInteger(0)
                    val workers = ArrayList<Job>(workerCount)
                    repeat(workerCount) {
                        workers.add(
                            launch {
                                while (true) {
                                    val idx = cursor.getAndIncrement()
                                    if (idx >= thumbTargets.size) break
                                    if (usageProvider() == DataUsageType.NONE) continue
                                    val (page, thumbUrl) = thumbTargets[idx]
                                    runCatching {
                                        backend.loadPreviewThumb(detail.id, page, thumbUrl)
                                    }.onFailure { e ->
                                        if (e is CancellationException) throw e
                                    }
                                }
                            }
                        )
                    }
                    workers
                }
            } else {
                emptyList()
            }

            tier2Workers.joinAll()
            publishStatus(detail.id, completedSet.size.coerceAtMost(totalPages), totalPages, isActive = false, allOffline = false)
            thumbWorkers.joinAll()
        }

        synchronized(stateLock) {
            activeGallery = detail
            activeAnchorPage = clampedAnchor
            activeSweepCellularCapped = capDetailOnCellular
            activeSweepJob?.cancel()
            completedSet = completedDiskByGallery.getOrPut(completedKey) {
                Collections.synchronizedSet(HashSet())
            }
            activeSweepJob = job
        }
        job.start()
    }

    companion object {
        const val CELLULAR_DETAIL_PAGE_CAP: Int = 3
        const val CELLULAR_DETAIL_THUMB_CAP: Int = 6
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

    private fun publishStatus(
        galleryId: Int,
        cachedCount: Int,
        totalPages: Int,
        isActive: Boolean,
        allOffline: Boolean = false
    ) {
        synchronized(stateLock) {
            if (activeGallery?.id != galleryId) return
            val clamped = cachedCount.coerceIn(0, totalPages)
            val prev = _status.value
            val monotonicCount = if (prev.galleryId == galleryId && prev.totalPages == totalPages) {
                maxOf(prev.cachedPagesCount, clamped)
            } else {
                clamped
            }
            _status.value = ChapterPreloadStatus(
                galleryId = galleryId,
                cachedPagesCount = monotonicCount,
                totalPages = totalPages,
                isActive = isActive,
                allOffline = allOffline || (prev.galleryId == galleryId && prev.allOffline)
            )
        }
    }
}
