package com.kana.meta.data.download

import com.kana.meta.core.model.ActiveDownloadState
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GalleryDownloadFormat
import com.kana.meta.core.model.GalleryExportFormat
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.DownloadConcurrencyPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UriParser
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ComicInfoXmlCodec
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.archive.PooledZipArchiveReader
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.platform.ImageHeaderVerifier
import com.kana.meta.platform.PlatformBackgroundTask
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformNotifications
import com.kana.meta.platform.PlatformPdfExporter
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import com.kana.meta.platform.withLock
import com.kana.meta.ui.components.ExportJobPhase
import com.kana.meta.ui.components.ExportJobState
import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import kotlin.concurrent.Volatile

data class GalleryIntegrityReport(
    val galleryId: Int,
    val expectedPages: Int,
    val presentValidPages: Int,
    val missingPagesOneBased: List<Int> = emptyList(),
    val corruptPagesOneBased: List<Int> = emptyList(),
    val containerPath: String = "",
    val hasLocalContainer: Boolean = false,
    val repairQueued: Boolean = false,
    val message: String = ""
)

data class GalleryExportResult(
    val success: Boolean,
    val outputPath: Path?,
    val message: String
)

class MetaNotificationHelper {
    private val lock = PlatformLock()
    private var idCounter: Int = 1000

    fun ensureChannels() {
        PlatformNotifications.ensurePermissionAndChannels()
    }

    fun nextId(): Int = lock.withLock {
        idCounter += 1
        idCounter
    }

    fun notifySafe(id: String, title: String, body: String) {
        PlatformNotifications.post(id, title, body)
    }

    fun cancel(id: String) {
        PlatformNotifications.cancel(id)
    }
}

class DownloadRepository(
    private val database: MetaDatabase,
    private val api: NhentaiApi,
    private val imageClient: HttpClient,
    private val storageTree: StorageTree,
    private val scanner: LocalLibraryScanner,
    private val settingsStore: SettingsStore,
    private val notifications: MetaNotificationHelper,
    private val localLibraryIndex: LocalLibraryIndex? = null,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val freeSpaceProvider: (Path) -> Long = { p -> PlatformFs.availableDiskSpaceBytes(p) },
    private val imageClientProvider: () -> HttpClient = { imageClient }
) {
    private sealed interface PageOutcome {
        data class Saved(val path: Path) : PageOutcome
        data class Failed(val reason: String, val fatalUpstreamMissing: Boolean = false) : PageOutcome
        data object Interrupted : PageOutcome
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMutex = Mutex()
    private val restoreMutex = Mutex()
    @Volatile
    private var initialRestoreCompleted: Boolean = false
    private val stateLock = PlatformLock()
    private val freeSpaceLock = PlatformLock()
    private val cooldownLock = PlatformLock()
    private val demandLock = PlatformLock()

    private val cachedDetails = HashMap<Int, GalleryDetail>()
    private val pausedIds = HashSet<Int>()
    private val canceledIds = HashSet<Int>()
    private val activeGalleryJobs = HashMap<Int, Job>()
    private val freeSpaceCache = HashMap<String, Pair<Long, Long>>()
    private val hostCooldownUntilMs = HashMap<String, Long>()
    private val readerDemandZeroBasedPage = HashMap<Int, Int>()

    private var queueOrderSeq: Long = 1_000_000L
    private var priorityHeadSeq: Long = 999_999L
    private var bgTaskJob: Job? = null

    @Volatile
    private var recheckRequested: Boolean = false

    private val _downloads = MutableStateFlow<Map<Int, ActiveDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<Int, ActiveDownloadState>> = _downloads.asStateFlow()

    private val _completedLibraryVersion = MutableStateFlow(0)
    val completedLibraryVersion: StateFlow<Int> = _completedLibraryVersion.asStateFlow()

    private val _exportJobState = MutableStateFlow(ExportJobState())
    val exportJobState: StateFlow<ExportJobState> = _exportJobState.asStateFlow()

    private data class LastExportRequest(
        val items: List<LocalGalleryItem>,
        val format: GalleryExportFormat,
        val shareAfter: Boolean
    )

    private var activeExportJob: Job? = null
    private var exportGeneration: Long = 0L
    private var lastExportRequest: LastExportRequest? = null

    private fun updateExportStateIfCurrent(gen: Long, transform: (ExportJobState) -> ExportJobState) {
        if (gen > 0L && stateLock.withLock { exportGeneration != gen }) return
        _exportJobState.update(transform)
    }

    private fun setExportStateIfCurrent(gen: Long, next: ExportJobState) {
        if (gen > 0L && stateLock.withLock { exportGeneration != gen }) return
        _exportJobState.value = next
    }

    fun runExportInBackground() {
        _exportJobState.update { current ->
            if (current.phase == ExportJobPhase.EXPORTING) {
                current.copy(modalDismissed = true)
            } else {
                current
            }
        }
    }

    fun dismissExportModal() {
        if (_exportJobState.value.phase == ExportJobPhase.EXPORTING) {
            runExportInBackground()
        } else {
            _exportJobState.value = ExportJobState()
        }
    }

    fun retryFailedExport() {
        val last = stateLock.withLock { lastExportRequest } ?: return
        if (last.items.size > 1) {
            enqueueExportBatch(last.items, last.format, shareAfter = last.shareAfter)
        } else if (last.items.size == 1) {
            enqueueExport(last.items.first(), last.format, shareAfter = last.shareAfter)
        }
    }

    fun cancelActiveExport() {
        val job = stateLock.withLock {
            exportGeneration += 1L
            val current = activeExportJob
            activeExportJob = null
            current
        }
        job?.cancel()
        if (_exportJobState.value.phase == ExportJobPhase.EXPORTING) {
            _exportJobState.update { it.copy(phase = ExportJobPhase.CANCELLED) }
        }
    }

    internal fun notifyLibraryCompletedForTest() {
        _completedLibraryVersion.update { it + 1 }
    }

    fun currentDownload(galleryId: Int): ActiveDownloadState? = _downloads.value[galleryId]

    fun prioritizeActiveReaderPage(galleryId: Int, pageZeroBased: Int) {
        if (galleryId <= 0 || pageZeroBased < 0) return
        demandLock.withLock {
            readerDemandZeroBasedPage[galleryId] = pageZeroBased
        }
    }

    fun clearActiveReaderPagePriority(galleryId: Int? = null) {
        demandLock.withLock {
            if (galleryId == null) {
                readerDemandZeroBasedPage.clear()
            } else if (galleryId > 0) {
                readerDemandZeroBasedPage.remove(galleryId)
            }
        }
    }

    internal fun checkAvailableDiskSpaceBytes(targetDir: Path): Long {
        val key = targetDir.toString()
        val now = PlatformTime.currentTimeMillis()
        freeSpaceLock.withLock {
            val cached = freeSpaceCache[key]
            if (cached != null && (now - cached.first) in 0L..FREE_SPACE_CACHE_TTL_MS) {
                return cached.second
            }
        }
        val available = runCatching { freeSpaceProvider(targetDir) }.getOrDefault(Long.MAX_VALUE)
        if (available != Long.MAX_VALUE) {
            freeSpaceLock.withLock {
                if (freeSpaceCache.size > 32) {
                    freeSpaceCache.clear()
                }
                freeSpaceCache[key] = now to available
            }
        }
        return available
    }

    private fun hasMinimumFreeStorage(targetDir: Path): Boolean {
        return checkAvailableDiskSpaceBytes(targetDir) >= MIN_FREE_SPACE_BYTES
    }

    private suspend fun awaitHostCooldown(url: String) {
        val host = UriParser.parse(url)?.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return
        while (true) {
            val until = cooldownLock.withLock { hostCooldownUntilMs[host] ?: 0L }
            val now = PlatformTime.currentTimeMillis()
            val rem = until - now
            if (rem <= 0L) break
            delay(rem.coerceAtMost(1_500L))
        }
    }

    private fun recordHostCooldown(url: String, retryAfterHeader: String?, attempt: Int) {
        val host = UriParser.parse(url)?.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return
        val waitMs = parseRetryAfterMillis(retryAfterHeader, attempt)
        val target = PlatformTime.currentTimeMillis() + waitMs
        cooldownLock.withLock {
            val prev = hostCooldownUntilMs[host] ?: 0L
            if (target > prev) {
                hostCooldownUntilMs[host] = target
            }
        }
    }

    fun restorePendingFromDatabase() {
        scope.launch {
            restorePendingFromDatabaseInternal(resumeWhenQueueEmpty = false, skipIfAlreadyDone = false)
        }
    }

    suspend fun awaitInitialRestore(resumeIfEmpty: Boolean = true) {
        if (initialRestoreCompleted) return
        restorePendingFromDatabaseInternal(resumeWhenQueueEmpty = resumeIfEmpty, skipIfAlreadyDone = true)
    }

    fun getCachedDetail(galleryId: Int): GalleryDetail? = stateLock.withLock { cachedDetails[galleryId] }

    fun hasPendingOrActiveDownloads(): Boolean {
        return _downloads.value.values.any { state ->
            state.status == DownloadStatus.NOT_STARTED ||
                state.status == DownloadStatus.DOWNLOADING ||
                state.status == DownloadStatus.PAUSED
        }
    }

    fun enqueue(detail: GalleryDetail, rangeStart: Int = -1, rangeEnd: Int = -1) {
        val id = detail.id
        if (id <= 0) return
        val existing = _downloads.value[id]
        if (existing != null && (existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.NOT_STARTED)) {
            return
        }
        val assignedOrder = stateLock.withLock {
            canceledIds.remove(id)
            pausedIds.remove(id)
            cachedDetails[id] = detail
            existing?.queueOrder?.takeIf { it > 0L } ?: nextQueueOrderLocked()
        }
        val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
        val dlFormat = settingsStore.current.downloadFormat
        val initial = ActiveDownloadState(
            galleryId = id,
            title = detail.displayTitle(settingsStore.current.titleType),
            thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
            status = DownloadStatus.NOT_STARTED,
            downloadedPages = existing?.downloadedPages ?: 0,
            totalPages = total,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            queueOrder = assignedOrder,
            errorMessage = null,
            downloadFormat = dlFormat
        )
        _downloads.update { it + (id to initial) }
        scope.launch {
            runSuspendCatching { database.addPendingDownload(detail, rangeStart, rangeEnd) }
            scheduleWorker()
        }
    }

    fun enqueueById(galleryId: Int, title: String = "Gallery #$galleryId", thumbnailUrl: String = "") {
        if (galleryId <= 0) return
        val existing = _downloads.value[galleryId]
        if (existing != null && (existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.NOT_STARTED)) {
            return
        }
        val assignedOrder = stateLock.withLock {
            canceledIds.remove(galleryId)
            pausedIds.remove(galleryId)
            existing?.queueOrder?.takeIf { it > 0L } ?: nextQueueOrderLocked()
        }
        val dlFormat = settingsStore.current.downloadFormat
        _downloads.update {
            it + (galleryId to ActiveDownloadState(
                galleryId = galleryId,
                title = title,
                thumbnailUrl = thumbnailUrl,
                status = DownloadStatus.NOT_STARTED,
                downloadedPages = existing?.downloadedPages ?: 0,
                totalPages = existing?.totalPages ?: 0,
                queueOrder = assignedOrder,
                errorMessage = null,
                downloadFormat = dlFormat
            ))
        }
        scope.launch {
            try {
                val cached = stateLock.withLock { cachedDetails[galleryId] }
                val detail = cached?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) }
                    ?: database.getGalleryById(galleryId)?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) }
                    ?: api.fetchGalleryDetail(galleryId)
                if (isCanceled(galleryId)) return@launch
                stateLock.withLock { cachedDetails[galleryId] = detail }
                database.addPendingDownload(detail, -1, -1)
                if (isCanceled(galleryId)) {
                    runSuspendCatching { database.removePendingDownload(galleryId) }
                    return@launch
                }
                _downloads.update { current ->
                    val prev = current[galleryId] ?: return@update current
                    current + (galleryId to prev.copy(
                        title = detail.displayTitle(settingsStore.current.titleType),
                        thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
                        totalPages = detail.pageCount,
                        errorMessage = null
                    ))
                }
                scheduleWorker()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                MetaLog.w("Failed queuing gallery $galleryId", err)
                val friendly = NhentaiApi.friendlyErrorMessage(err, "Could not fetch gallery metadata")
                stateLock.withLock { pausedIds.add(galleryId) }
                _downloads.update { current ->
                    val prev = current[galleryId] ?: return@update current
                    current + (galleryId to prev.copy(
                        status = DownloadStatus.PAUSED,
                        bytesPerSecond = 0L,
                        etaSeconds = -1,
                        errorMessage = friendly
                    ))
                }
            }
        }
    }

    suspend fun enqueueBatchLazyByIds(
        ids: List<Int>,
        titlesById: Map<Int, String> = emptyMap(),
        thumbsById: Map<Int, String> = emptyMap()
    ): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        val additions = LinkedHashMap<Int, ActiveDownloadState>()
        val dbStubs = ArrayList<Pair<Int, String>>(ids.size)
        val cur = _downloads.value
        val dlFormat = settingsStore.current.downloadFormat
        var added = 0
        for (galleryId in ids) {
            if (galleryId <= 0) continue
            val rec = localLibraryIndex?.getRecord(galleryId)
            if (rec != null && rec.isComplete) continue
            val existing = cur[galleryId]
            if (existing != null && (existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.NOT_STARTED)) {
                continue
            }
            if (galleryId in additions) continue
            val order = stateLock.withLock {
                canceledIds.remove(galleryId)
                pausedIds.remove(galleryId)
                existing?.queueOrder?.takeIf { it > 0L } ?: nextQueueOrderLocked()
            }
            val cleanTitle = titlesById[galleryId]?.trim()?.takeIf { it.isNotEmpty() } ?: "Gallery #$galleryId"
            additions[galleryId] = ActiveDownloadState(
                galleryId = galleryId,
                title = cleanTitle,
                thumbnailUrl = thumbsById[galleryId].orEmpty(),
                status = DownloadStatus.NOT_STARTED,
                downloadedPages = existing?.downloadedPages ?: 0,
                totalPages = existing?.totalPages ?: 0,
                queueOrder = order,
                errorMessage = null,
                downloadFormat = dlFormat
            )
            dbStubs.add(galleryId to cleanTitle)
            added++
        }
        if (additions.isNotEmpty()) {
            runSuspendCatching { database.addPendingDownloadStubsBatch(dbStubs) }
            _downloads.update { it + additions }
            scheduleWorker()
        }
        added
    }

    fun moveToTop(galleryId: Int) {
        if (galleryId <= 0) return
        val nextTopOrder = stateLock.withLock {
            val minExisting = _downloads.value.values.minOfOrNull { it.queueOrder } ?: priorityHeadSeq
            val candidate = minOf(priorityHeadSeq, minExisting - 1L)
            priorityHeadSeq = candidate - 1L
            candidate
        }
        var shouldSchedule = false
        _downloads.update { map ->
            val cur = map[galleryId] ?: return@update map
            val nextStatus = if (cur.status == DownloadStatus.PAUSED) {
                stateLock.withLock { pausedIds.remove(galleryId) }
                shouldSchedule = true
                DownloadStatus.NOT_STARTED
            } else {
                if (cur.status == DownloadStatus.NOT_STARTED) shouldSchedule = true
                cur.status
            }
            map + (galleryId to cur.copy(
                status = nextStatus,
                queueOrder = nextTopOrder,
                errorMessage = null
            ))
        }
        if (shouldSchedule) scheduleWorker()
    }

    fun retryDownload(galleryId: Int) {
        if (galleryId <= 0) return
        freeSpaceLock.withLock { freeSpaceCache.clear() }
        stateLock.withLock {
            pausedIds.remove(galleryId)
            canceledIds.remove(galleryId)
        }
        var found = false
        _downloads.update { map ->
            val cur = map[galleryId] ?: return@update map
            found = true
            map + (galleryId to cur.copy(
                status = DownloadStatus.NOT_STARTED,
                bytesPerSecond = 0L,
                etaSeconds = -1,
                errorMessage = null
            ))
        }
        if (found) scheduleWorker()
    }

    fun togglePause(galleryId: Int) {
        var shouldSchedule = false
        var activeJobToCancel: Job? = null
        _downloads.update { map ->
            val current = map[galleryId] ?: return@update map
            if (current.status == DownloadStatus.PAUSED) {
                stateLock.withLock { pausedIds.remove(galleryId) }
                shouldSchedule = true
                map + (galleryId to current.copy(
                    status = DownloadStatus.NOT_STARTED,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = null
                ))
            } else if (current.status == DownloadStatus.DOWNLOADING || current.status == DownloadStatus.NOT_STARTED) {
                activeJobToCancel = stateLock.withLock {
                    pausedIds.add(galleryId)
                    activeGalleryJobs[galleryId]
                }
                map + (galleryId to current.copy(
                    status = DownloadStatus.PAUSED,
                    bytesPerSecond = 0L,
                    etaSeconds = -1
                ))
            } else {
                map
            }
        }
        activeJobToCancel?.cancel()
        if (shouldSchedule) scheduleWorker()
    }

    fun pauseAll() {
        val jobsToCancel = ArrayList<Job>()
        _downloads.update { map ->
            map.mapValues { (id, state) ->
                if (state.status == DownloadStatus.DOWNLOADING || state.status == DownloadStatus.NOT_STARTED) {
                    stateLock.withLock {
                        pausedIds.add(id)
                        activeGalleryJobs[id]?.let { jobsToCancel.add(it) }
                    }
                    state.copy(status = DownloadStatus.PAUSED, bytesPerSecond = 0L, etaSeconds = -1)
                } else {
                    state
                }
            }
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    fun resumeAll() {
        var anyResumed = false
        _downloads.update { map ->
            map.mapValues { (id, state) ->
                if (state.status == DownloadStatus.PAUSED) {
                    stateLock.withLock { pausedIds.remove(id) }
                    anyResumed = true
                    state.copy(
                        status = DownloadStatus.NOT_STARTED,
                        bytesPerSecond = 0L,
                        etaSeconds = -1,
                        errorMessage = null
                    )
                } else {
                    state
                }
            }
        }
        if (anyResumed) scheduleWorker()
    }

    fun cancel(galleryId: Int) {
        val activeJob = stateLock.withLock {
            canceledIds.add(galleryId)
            pausedIds.remove(galleryId)
            cachedDetails.remove(galleryId)
            activeGalleryJobs.remove(galleryId)
        }
        clearActiveReaderPagePriority(galleryId)
        activeJob?.cancel()
        _downloads.update { it - galleryId }
        scope.launch {
            if (!isCanceled(galleryId)) return@launch
            runSuspendCatching { database.removePendingDownload(galleryId) }
            if (!isCanceled(galleryId)) return@launch
            runCatching { cleanupCanceledArtifacts(galleryId) }
        }
    }

    fun scheduleWorker() {
        recheckRequested = true
        scope.launch {
            processQueueInWorker()
        }
    }

    fun startBackgroundDownloadTask(onComplete: (Boolean) -> Unit) {
        bgTaskJob?.cancel()
        bgTaskJob = scope.launch {
            var completedOk = false
            try {
                awaitInitialRestore(resumeIfEmpty = true)
                resumeAll()
                processQueueInWorker()
                completedOk = true
            } catch (e: CancellationException) {
                pauseAll()
                completedOk = false
            } catch (t: Throwable) {
                MetaLog.w("Background download task failed", t)
                completedOk = false
            } finally {
                onComplete(completedOk)
            }
        }
    }

    fun cancelBackgroundDownloadTask() {
        pauseAll()
        bgTaskJob?.cancel()
        bgTaskJob = null
    }

    private suspend fun restorePendingFromDatabaseInternal(
        resumeWhenQueueEmpty: Boolean,
        skipIfAlreadyDone: Boolean
    ) {
        restoreMutex.withLock {
            if (skipIfAlreadyDone && initialRestoreCompleted) return
            val pending = try {
                database.getAllPendingDownloads()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                return
            }
            if (pending.isEmpty()) {
                initialRestoreCompleted = true
                return
            }
            val initialStatus = if (resumeWhenQueueEmpty && _downloads.value.isEmpty()) {
                DownloadStatus.NOT_STARTED
            } else {
                DownloadStatus.PAUSED
            }
            val restored = LinkedHashMap<Int, ActiveDownloadState>()
            val dlFormat = settingsStore.current.downloadFormat
            for ((detail, rangeStart, rangeEnd) in pending) {
                if (detail.id <= 0 || isCanceled(detail.id)) continue
                val existingNow = _downloads.value[detail.id]
                if (existingNow != null &&
                    (existingNow.status == DownloadStatus.DOWNLOADING || existingNow.status == DownloadStatus.NOT_STARTED)
                ) {
                    continue
                }
                val order = stateLock.withLock {
                    if (!cachedDetails.containsKey(detail.id)) {
                        cachedDetails[detail.id] = detail
                    }
                    nextQueueOrderLocked()
                }
                val title = detail.displayTitle(settingsStore.current.titleType)
                val folder = storageTree.findGalleryFolder(detail.id, UrlUtils.sanitizeFolderName(title, detail.id))
                val existingPages = scanner.countOnDiskPages(folder)
                val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
                restored[detail.id] = ActiveDownloadState(
                    galleryId = detail.id,
                    title = title,
                    thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
                    status = initialStatus,
                    downloadedPages = existingPages,
                    totalPages = total,
                    rangeStart = rangeStart,
                    rangeEnd = rangeEnd,
                    queueOrder = order,
                    downloadFormat = dlFormat
                )
            }
            if (restored.isEmpty()) {
                initialRestoreCompleted = true
                return
            }
            val insertedIds = ArrayList<Int>(restored.size)
            _downloads.update { current ->
                insertedIds.clear()
                val merged = LinkedHashMap<Int, ActiveDownloadState>(current.size + restored.size)
                for ((gid, state) in restored) {
                    if (!isCanceled(gid) && !current.containsKey(gid)) {
                        merged[gid] = state
                        insertedIds.add(gid)
                    }
                }
                merged.putAll(current)
                merged
            }
            stateLock.withLock {
                for (gid in insertedIds) {
                    if (initialStatus == DownloadStatus.PAUSED) {
                        pausedIds.add(gid)
                    } else {
                        pausedIds.remove(gid)
                    }
                }
            }
            initialRestoreCompleted = true
            if (initialStatus == DownloadStatus.NOT_STARTED && insertedIds.isNotEmpty()) {
                scheduleWorker()
            }
        }
    }

    suspend fun processQueueInWorker() {
        awaitInitialRestore(resumeIfEmpty = true)
        while (true) {
            workerMutex.withLock {
                val bgToken = PlatformBackgroundTask.begin("com.kana.meta.downloads") {
                    pauseAll()
                }
                try {
                    while (true) {
                        recheckRequested = false
                        val nextEntry = _downloads.value.values
                            .filter { entry ->
                                entry.status == DownloadStatus.NOT_STARTED && !isPausedOrCanceled(entry.galleryId)
                            }
                            .minByOrNull { it.queueOrder }
                            ?: break
                        runSingleGalleryDownload(nextEntry)
                    }
                } finally {
                    PlatformBackgroundTask.end(bgToken)
                }
            }
            if (recheckRequested) {
                recheckRequested = false
                continue
            }
            val hasMoreReady = _downloads.value.values.any { entry ->
                entry.status == DownloadStatus.NOT_STARTED && !isPausedOrCanceled(entry.galleryId)
            }
            if (!hasMoreReady) break
        }
    }

    suspend fun inspectMissingOrCorruptPages(
        detail: GalleryDetail,
        containerPath: Path? = null
    ): GalleryIntegrityReport = withContext(Dispatchers.IO) {
        val id = detail.id
        val recordExpected = if (id > 0) localLibraryIndex?.getRecord(id)?.expectedTotalPages ?: 0 else 0
        val expectedTotal = maxOf(detail.pages.size, detail.pageCount, recordExpected)
        val container = containerPath
            ?: detail.localFolderPath?.takeIf { it.isNotBlank() }?.toPath()
            ?: (if (id > 0) localLibraryIndex?.getRecord(id)?.directory else null)
            ?: (if (id > 0) storageTree.findGalleryContainer(id, detail.displayTitle(settingsStore.current.titleType)) else null)

        if (container == null) {
            return@withContext GalleryIntegrityReport(
                galleryId = id,
                expectedPages = expectedTotal,
                presentValidPages = 0,
                missingPagesOneBased = if (expectedTotal > 0) (1..expectedTotal).toList() else emptyList(),
                containerPath = "",
                hasLocalContainer = false,
                message = "No local files found"
            )
        }
        val meta = runCatching { fs.metadataOrNull(container) }.getOrNull()
        if (meta == null) {
            return@withContext GalleryIntegrityReport(
                galleryId = id,
                expectedPages = expectedTotal,
                presentValidPages = 0,
                missingPagesOneBased = if (expectedTotal > 0) (1..expectedTotal).toList() else emptyList(),
                containerPath = container.toString(),
                hasLocalContainer = false,
                message = "Local container does not exist"
            )
        }
        if (meta.isRegularFile && ArchiveDocumentEngine.isSupportedArchiveFileName(container.name)) {
            return@withContext inspectArchiveIntegrity(detail, container, expectedTotal)
        }
        if (!meta.isDirectory) {
            return@withContext GalleryIntegrityReport(
                galleryId = id,
                expectedPages = expectedTotal,
                presentValidPages = 0,
                missingPagesOneBased = if (expectedTotal > 0) (1..expectedTotal).toList() else emptyList(),
                containerPath = container.toString(),
                hasLocalContainer = false,
                message = "Not a valid local gallery folder"
            )
        }

        val children = runCatching { fs.list(container) }.getOrDefault(emptyList())
        val validPages = HashSet<Int>(children.size)
        val corruptPages = ArrayList<Int>()
        for (child in children) {
            val childMeta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
            if (!childMeta.isRegularFile || child.name == ".nomedia" || child.name.endsWith(".part", ignoreCase = true)) {
                continue
            }
            val pageNum = LocalLibraryScanner.parsePageFileNameFast(child.name)
            if (pageNum <= 0) continue
            val ext = child.name.substringAfterLast('.', "").lowercase()
            if ((childMeta.size ?: 0L) >= 32L && verifyImageFile(child, ext)) {
                validPages.add(pageNum)
            } else {
                corruptPages.add(pageNum)
            }
        }
        val safeExpected = expectedTotal.coerceAtLeast(validPages.maxOrNull() ?: 0)
        val missingPages = ArrayList<Int>()
        for (p in 1..safeExpected) {
            if (p !in validPages && p !in corruptPages) {
                missingPages.add(p)
            }
        }
        corruptPages.sort()
        GalleryIntegrityReport(
            galleryId = id,
            expectedPages = safeExpected,
            presentValidPages = validPages.size,
            missingPagesOneBased = missingPages,
            corruptPagesOneBased = corruptPages,
            containerPath = container.toString(),
            hasLocalContainer = true,
            message = if (missingPages.isEmpty() && corruptPages.isEmpty()) {
                "Verified all ${validPages.size} page(s) intact"
            } else {
                "${validPages.size}/$safeExpected intact · ${missingPages.size} missing · ${corruptPages.size} corrupt"
            }
        )
    }

    suspend fun verifyAndRepairLocalGallery(
        detail: GalleryDetail,
        containerPath: Path? = null
    ): GalleryIntegrityReport = withContext(Dispatchers.IO) {
        val id = detail.id
        val activeState = if (id > 0) _downloads.value[id] else null
        if (activeState != null &&
            (activeState.status == DownloadStatus.DOWNLOADING || activeState.status == DownloadStatus.NOT_STARTED)
        ) {
            return@withContext GalleryIntegrityReport(
                galleryId = id,
                expectedPages = maxOf(detail.pageCount, activeState.totalPages),
                presentValidPages = activeState.downloadedPages,
                containerPath = containerPath?.toString().orEmpty(),
                hasLocalContainer = true,
                repairQueued = false,
                message = "Download is active — pause it before verifying"
            )
        }

        val initialReport = inspectMissingOrCorruptPages(detail, containerPath)
        val resolvedPath = initialReport.containerPath.takeIf { it.isNotBlank() }?.toPath()
        if (resolvedPath != null &&
            runCatching { fs.metadataOrNull(resolvedPath)?.isRegularFile == true }.getOrDefault(false) &&
            ArchiveDocumentEngine.isSupportedArchiveFileName(resolvedPath.name)
        ) {
            if (initialReport.corruptPagesOneBased.isEmpty() && initialReport.missingPagesOneBased.isEmpty()) {
                return@withContext initialReport
            }
            ArchiveDocumentEngine.closeSessionsSync(resolvedPath.toString())
            runCatching { fs.delete(resolvedPath, mustExist = false) }
            scanner.invalidateCache(resolvedPath.toString())
            storageTree.invalidateDirectoryCache()
            localLibraryIndex?.onGalleryDeleted(id, resolvedPath.toString())
            val repairQueued = id > 0 && initialReport.expectedPages > 0
            if (repairQueued) {
                enqueueRepairTarget(detail, initialReport.expectedPages)
            }
            return@withContext initialReport.copy(
                repairQueued = repairQueued,
                message = if (repairQueued) {
                    "Corrupt archive removed · Re-downloading ${initialReport.expectedPages} pages"
                } else {
                    "Archive ${resolvedPath.name} is corrupted"
                }
            )
        }

        if (resolvedPath == null || !initialReport.hasLocalContainer) {
            val repairQueued = id > 0 && initialReport.expectedPages > 0
            if (repairQueued) {
                enqueueRepairTarget(detail, initialReport.expectedPages)
            }
            return@withContext initialReport.copy(
                repairQueued = repairQueued,
                message = if (repairQueued) {
                    "Folder missing · Queued full download (${initialReport.expectedPages} pages)"
                } else {
                    initialReport.message
                }
            )
        }

        var corruptDeleted = 0
        val children = runCatching { fs.list(resolvedPath) }.getOrDefault(emptyList())
        for (child in children) {
            val childMeta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
            if (!childMeta.isRegularFile || child.name == ".nomedia") continue
            if (child.name.endsWith(".part", ignoreCase = true)) {
                runCatching { fs.delete(child, mustExist = false) }
                continue
            }
            val pageNum = LocalLibraryScanner.parsePageFileNameFast(child.name)
            if (pageNum <= 0) continue
            val ext = child.name.substringAfterLast('.', "").lowercase()
            if ((childMeta.size ?: 0L) < 32L || !verifyImageFile(child, ext)) {
                if (runCatching { fs.delete(child, mustExist = false); true }.getOrDefault(false)) {
                    corruptDeleted++
                }
            }
        }

        if (corruptDeleted > 0) {
            scanner.invalidateCache(resolvedPath.toString())
            storageTree.invalidateDirectoryCache()
            if (initialReport.presentValidPages > 0 && id > 0) {
                localLibraryIndex?.onGalleryDownloadCompleted(id, resolvedPath)
            } else {
                localLibraryIndex?.onGalleryDeleted(id, resolvedPath.toString())
            }
        }

        val needsRepair = corruptDeleted > 0 || initialReport.missingPagesOneBased.isNotEmpty()
        val repairQueued = needsRepair && id > 0 && initialReport.expectedPages > 0
        if (repairQueued) {
            enqueueRepairTarget(detail, initialReport.expectedPages)
        }
        val msg = when {
            !needsRepair -> "Verified all ${initialReport.presentValidPages} page(s) intact"
            repairQueued -> buildString {
                if (corruptDeleted > 0) append("Removed $corruptDeleted damaged · ")
                val missingCount = initialReport.missingPagesOneBased.size
                if (missingCount > 0) {
                    append("Queued repair ($missingCount missing)")
                } else {
                    append("Queued repair for $corruptDeleted page(s)")
                }
            }
            else -> "${initialReport.presentValidPages}/${initialReport.expectedPages} intact (${initialReport.missingPagesOneBased.size} missing)"
        }
        initialReport.copy(
            repairQueued = repairQueued,
            message = msg
        )
    }

    private fun inspectArchiveIntegrity(
        detail: GalleryDetail,
        archivePath: Path,
        expectedTotal: Int
    ): GalleryIntegrityReport {
        val format = ArchiveDocumentEngine.detectContainerFormat(archivePath.toString())
        if (format.name == "PDF") {
            val probe = com.kana.meta.platform.PlatformPdfEngine.probeDocument(archivePath, 4)
            val pages = probe?.pageCount ?: 0
            val minExpected = expectedTotal.coerceAtLeast(1)
            val ok = pages >= minExpected
            return GalleryIntegrityReport(
                galleryId = detail.id,
                expectedPages = maxOf(expectedTotal, pages),
                presentValidPages = pages,
                missingPagesOneBased = if (ok) emptyList() else ((pages + 1)..minExpected).toList(),
                containerPath = archivePath.toString(),
                hasLocalContainer = true,
                message = if (ok) "Verified PDF ($pages pages) intact" else "PDF truncated ($pages/$minExpected pages)"
            )
        }
        val entries = PooledZipArchiveReader.listEntries(archivePath, fs)
        if (entries == null) {
            return GalleryIntegrityReport(
                galleryId = detail.id,
                expectedPages = expectedTotal,
                presentValidPages = 0,
                corruptPagesOneBased = if (expectedTotal > 0) listOf(1) else emptyList(),
                containerPath = archivePath.toString(),
                hasLocalContainer = true,
                message = "Archive ${archivePath.name} could not be read"
            )
        }
        val imageEntries = entries.filter { !it.isDirectory && ArchiveDocumentEngine.isSupportedImageEntryName(it.name) }
        val nonEmpty = imageEntries.filter { it.uncompressedSize > 0L || it.compressedSize > 0L }
        val minExpected = expectedTotal.coerceAtLeast(1)
        val ok = nonEmpty.size >= minExpected && nonEmpty.isNotEmpty()
        val missing = if (nonEmpty.size < minExpected) ((nonEmpty.size + 1)..minExpected).toList() else emptyList()
        return GalleryIntegrityReport(
            galleryId = detail.id,
            expectedPages = maxOf(expectedTotal, nonEmpty.size),
            presentValidPages = nonEmpty.size,
            missingPagesOneBased = missing,
            containerPath = archivePath.toString(),
            hasLocalContainer = true,
            message = if (ok) {
                "Verified archive ${archivePath.name} (${nonEmpty.size} pages) intact"
            } else {
                "Archive ${archivePath.name} incomplete (${nonEmpty.size}/$minExpected pages)"
            }
        )
    }

    private fun enqueueRepairTarget(detail: GalleryDetail, expectedTotal: Int) {
        val id = detail.id
        if (id <= 0) return
        if (hasCompleteRemotePageUrls(detail, expectedTotal)) {
            enqueue(detail)
        } else {
            stateLock.withLock { cachedDetails.remove(id) }
            enqueueById(
                galleryId = id,
                title = detail.displayTitle(settingsStore.current.titleType),
                thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl }
            )
        }
    }

    private fun nextQueueOrderLocked(): Long {
        val value = queueOrderSeq
        queueOrderSeq += 1L
        return value
    }

    private fun isPaused(id: Int): Boolean = stateLock.withLock { pausedIds.contains(id) }

    private fun isCanceled(id: Int): Boolean = stateLock.withLock { canceledIds.contains(id) }

    private fun isPausedOrCanceled(id: Int): Boolean = stateLock.withLock {
        pausedIds.contains(id) || canceledIds.contains(id)
    }

    private suspend fun runSingleGalleryDownload(entry: ActiveDownloadState) {
        val id = entry.galleryId
        if (isCanceled(id)) return

        val detail = stateLock.withLock { cachedDetails[id] }
            ?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) }
            ?: try {
                val resolved = database.getGalleryById(id)?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) }
                    ?: api.fetchGalleryDetail(id)
                if (isCanceled(id)) return
                runSuspendCatching { database.addPendingDownload(resolved, entry.rangeStart, entry.rangeEnd) }
                resolved
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val friendly = NhentaiApi.friendlyErrorMessage(err, "Could not fetch gallery #$id")
                stateLock.withLock { pausedIds.add(id) }
                _downloads.update { map ->
                    val cur = map[id] ?: return@update map
                    map + (id to cur.copy(
                        status = DownloadStatus.PAUSED,
                        bytesPerSecond = 0L,
                        etaSeconds = -1,
                        errorMessage = friendly
                    ))
                }
                return
            }

        if (isCanceled(id)) return
        stateLock.withLock { cachedDetails[id] = detail }

        storageTree.ensureDirectories()
        if (!hasMinimumFreeStorage(storageTree.downloadFolder)) {
            stateLock.withLock { pausedIds.add(id) }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    status = DownloadStatus.PAUSED,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = LOW_STORAGE_ERROR_MESSAGE
                ))
            }
            return
        }

        val titleType = settingsStore.current.titleType
        val title = detail.displayTitle(titleType)
        val sanitized = UrlUtils.sanitizeFolderName(title, id)
        val maxPageIdx = (detail.pages.size - 1).coerceAtLeast(0)
        val (startIdx, endIdx) = resolveZeroBasedRangeBounds(
            rangeStart = entry.rangeStart,
            rangeEnd = entry.rangeEnd,
            totalPages = detail.pages.size
        )
        val targetPages = if (detail.pages.isEmpty()) emptyList() else detail.pages.subList(startIdx, endIdx + 1)
        val totalCount = targetPages.size
        if (totalCount == 0) {
            stateLock.withLock { cachedDetails.remove(id) }
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }

        val existingFolder = storageTree.findGalleryFolder(id, sanitized)
            ?.takeIf { runCatching { fs.metadataOrNull(it)?.isDirectory == true }.getOrDefault(false) }
        val dlFormat = settingsStore.current.downloadFormat
        if (existingFolder == null && (dlFormat == GalleryDownloadFormat.CBZ || dlFormat == GalleryDownloadFormat.ZIP)) {
            runArchiveGalleryDownload(
                id = id,
                detail = detail,
                title = title,
                titleType = titleType,
                sanitized = sanitized,
                targetPages = targetPages,
                isFullGallery = startIdx == 0 && endIdx == maxPageIdx,
                format = dlFormat
            )
            return
        }

        val folder = existingFolder ?: storageTree.allocateDownloadFolder(sanitized, id)
        scanner.writeNomediaMetadata(folder, detail)

        val counterLock = PlatformLock()
        var doneCount = 0
        var lastEmitMs = 0L
        var bytesThisRun = 0L
        var anyFailed = false
        var firstError: String? = null

        val existingByPage = HashMap<Int, Path>(totalCount)
        val folderFiles = runCatching { fs.list(folder) }.getOrDefault(emptyList())
        for (f in folderFiles) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (!meta.isRegularFile) continue
            val parsedNum = LocalLibraryScanner.parsePageFileNameFast(f.name)
            if (parsedNum > 0) {
                val prev = existingByPage[parsedNum]
                val prevSize = prev?.let { runCatching { fs.metadataOrNull(it)?.size ?: 0L }.getOrDefault(0L) } ?: 0L
                val curSize = meta.size ?: 0L
                if (prev == null || curSize > prevSize) {
                    existingByPage[parsedNum] = f
                }
            }
        }

        val pendingPages = ArrayList<Page>(totalCount)
        for (page in targetPages) {
            val pageNum = page.index + 1
            val existingFile = existingByPage[pageNum]
            val existingLen = existingFile?.let { runCatching { fs.metadataOrNull(it)?.size ?: 0L }.getOrDefault(0L) } ?: 0L
            if (existingFile != null && existingLen >= 32L &&
                verifyImageFile(existingFile, existingFile.name.substringAfterLast('.', "").lowercase())
            ) {
                doneCount++
            } else {
                if (existingFile != null && existingLen > 0L) {
                    runCatching { fs.delete(existingFile, mustExist = false) }
                }
                pendingPages.add(page)
            }
        }

        val startedAtMs = PlatformTime.currentTimeMillis()
        val initialDone = doneCount

        fun publishProgress(force: Boolean = false) {
            val now = PlatformTime.currentTimeMillis()
            val snapshot = counterLock.withLock {
                val emit = force || doneCount >= totalCount || (now - lastEmitMs) >= PROGRESS_THROTTLE_MS
                if (emit) lastEmitMs = now
                Triple(emit, doneCount, bytesThisRun)
            }
            if (!snapshot.first) return
            val done = snapshot.second
            val elapsedMs = (now - startedAtMs).coerceAtLeast(1L)
            val totalBytes = snapshot.third
            val bps = if (elapsedMs >= 400L && totalBytes > 0L) (totalBytes * 1000L) / elapsedMs else 0L
            val newlyDone = (done - initialDone).coerceAtLeast(0)
            val remaining = (totalCount - done).coerceAtLeast(0)
            val etaSec = if (newlyDone >= 1 && remaining > 0 && elapsedMs >= 600L) {
                val msPerPage = elapsedMs.toDouble() / newlyDone.toDouble()
                ((msPerPage * remaining.toDouble()) / 1000.0).toInt().coerceIn(1, 86_400)
            } else {
                -1
            }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                if (isPausedOrCanceled(id)) {
                    map
                } else {
                    map + (id to cur.copy(
                        title = title,
                        status = DownloadStatus.DOWNLOADING,
                        downloadedPages = maxOf(cur.downloadedPages, done),
                        totalPages = totalCount,
                        bytesPerSecond = bps,
                        etaSeconds = etaSec,
                        errorMessage = null,
                        downloadFormat = GalleryDownloadFormat.FOLDER
                    ))
                }
            }
        }

        publishProgress(force = true)

        val queueLock = PlatformLock()
        val remainingQueue = ArrayDeque<Page>(pendingPages)

        fun pollNextPage(): Page? = queueLock.withLock {
            if (remainingQueue.isEmpty()) return null
            val demandIdx = demandLock.withLock { readerDemandZeroBasedPage[id] ?: -1 }
            if (demandIdx >= 0) {
                val windowEnd = demandIdx + 5
                val prioIdx = remainingQueue.indexOfFirst { p -> p.index in demandIdx..windowEnd }
                if (prioIdx >= 0) {
                    return remainingQueue.removeAt(prioIdx)
                }
            }
            remainingQueue.removeFirst()
        }

        val workers = DownloadConcurrencyPolicy.resolveWorkerCount(pendingPages.size)
        val galleryJob = scope.launch {
            if (pendingPages.isEmpty()) return@launch
            coroutineScope {
                val jobs = ArrayList<Job>(workers)
                repeat(workers) {
                    jobs.add(
                        launch(Dispatchers.IO) {
                            while (true) {
                                if (isPausedOrCanceled(id)) break
                                if (!hasMinimumFreeStorage(folder)) {
                                    counterLock.withLock {
                                        if (firstError == null) firstError = LOW_STORAGE_ERROR_MESSAGE
                                        anyFailed = true
                                    }
                                    stateLock.withLock { pausedIds.add(id) }
                                    break
                                }
                                val pageItem = pollNextPage() ?: break
                                when (val outcome = downloadSinglePage(folder, pageItem, id) { delta ->
                                    counterLock.withLock { bytesThisRun += delta }
                                }) {
                                    is PageOutcome.Saved -> {
                                        localLibraryIndex?.onPageDownloaded(
                                            galleryId = id,
                                            folder = folder,
                                            pageNumberOneBased = pageItem.index + 1,
                                            pagePath = outcome.path,
                                            expectedTotalPages = detail.pageCount
                                        )
                                        val done = counterLock.withLock {
                                            doneCount += 1
                                            doneCount
                                        }
                                        publishProgress(force = done >= totalCount)
                                    }
                                    is PageOutcome.Failed -> {
                                        if (!isPausedOrCanceled(id)) {
                                            counterLock.withLock {
                                                anyFailed = true
                                                if (firstError == null) firstError = outcome.reason
                                            }
                                            if (outcome.fatalUpstreamMissing) {
                                                stateLock.withLock { pausedIds.add(id) }
                                                break
                                            }
                                        }
                                    }
                                    PageOutcome.Interrupted -> Unit
                                }
                            }
                        }
                    )
                }
                jobs.joinAll()
            }
        }
        stateLock.withLock {
            activeGalleryJobs[id] = galleryJob
        }
        if (isPausedOrCanceled(id)) {
            galleryJob.cancel()
        }
        try {
            galleryJob.join()
        } finally {
            stateLock.withLock {
                if (activeGalleryJobs[id] === galleryJob) {
                    activeGalleryJobs.remove(id)
                }
            }
        }

        val (finalDone, hadFailure, surfacedError) = counterLock.withLock {
            Triple(doneCount, anyFailed, firstError)
        }

        if (isCanceled(id)) {
            cleanupPartFilesInDir(folder)
            deleteFolderIfNoImagePages(folder)
            stateLock.withLock { cachedDetails.remove(id) }
            clearActiveReaderPagePriority(id)
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }
        if (isPaused(id) || hadFailure || finalDone < totalCount) {
            stateLock.withLock { pausedIds.add(id) }
            val msg = surfacedError ?: if (hadFailure) {
                "Download interrupted ($finalDone/$totalCount saved). Tap Retry to resume."
            } else {
                null
            }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedPages = finalDone,
                    totalPages = totalCount,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = msg
                ))
            }
            return
        }

        stateLock.withLock { cachedDetails.remove(id) }
        clearActiveReaderPagePriority(id)
        database.removePendingDownload(id)
        storageTree.invalidateDirectoryCache()
        localLibraryIndex?.onGalleryDownloadCompleted(id, folder)
        _downloads.update { it - id }
        _completedLibraryVersion.update { it + 1 }
        notifications.notifySafe(
            id = "download_done_$id",
            title = title,
            body = "Download complete ($totalCount pages)"
        )
    }

    private suspend fun runArchiveGalleryDownload(
        id: Int,
        detail: GalleryDetail,
        title: String,
        titleType: TitleType,
        sanitized: String,
        targetPages: List<Page>,
        isFullGallery: Boolean,
        format: GalleryDownloadFormat
    ) {
        val ext = format.fileExtension ?: "cbz"
        storageTree.ensureDirectories()
        val downloadDir = storageTree.downloadFolder
        if (!hasMinimumFreeStorage(downloadDir)) {
            stateLock.withLock { pausedIds.add(id) }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    status = DownloadStatus.PAUSED,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = LOW_STORAGE_ERROR_MESSAGE
                ))
            }
            return
        }

        val finalArchiveFile = downloadDir / "$sanitized [$id].$ext"
        val streamPartFile = downloadDir / "${finalArchiveFile.name}.part"
        val streamPartMetaFile = downloadDir / "${streamPartFile.name}.meta"
        val stagingDir = downloadDir / ".staging_$id"
        val totalCount = targetPages.size
        val startedAtMs = PlatformTime.currentTimeMillis()
        val statLock = PlatformLock()
        var bytesThisRun = 0L
        var lastPublishMs = 0L
        var lastReportedDone = 0
        var lastError: String? = null

        fun publishArchiveProgress(doneUnits: Int, force: Boolean = false) {
            val clamped = doneUnits.coerceIn(0, totalCount)
            val now = PlatformTime.currentTimeMillis()
            val stats = statLock.withLock {
                lastReportedDone = clamped
                val emit = force || clamped >= totalCount || (now - lastPublishMs) >= PROGRESS_THROTTLE_MS
                if (emit) lastPublishMs = now
                emit to bytesThisRun
            }
            if (!stats.first) return
            val elapsedMs = (now - startedAtMs).coerceAtLeast(1L)
            val totalBytes = stats.second
            val bps = if (elapsedMs >= 400L && totalBytes > 0L) (totalBytes * 1000L) / elapsedMs else 0L
            val remUnits = (totalCount - clamped).coerceAtLeast(0)
            val etaSec = if (clamped >= 1 && remUnits > 0 && elapsedMs >= 600L) {
                (((elapsedMs.toDouble() / clamped.toDouble()) * remUnits.toDouble()) / 1000.0)
                    .toInt()
                    .coerceIn(1, 86_400)
            } else {
                -1
            }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                if (isPausedOrCanceled(id)) {
                    map
                } else {
                    map + (id to cur.copy(
                        title = title,
                        status = DownloadStatus.DOWNLOADING,
                        downloadedPages = maxOf(cur.downloadedPages, clamped),
                        totalPages = totalCount,
                        bytesPerSecond = bps,
                        etaSeconds = etaSec,
                        errorMessage = null,
                        downloadFormat = format
                    ))
                }
            }
        }

        publishArchiveProgress(0, force = true)

        val archiveJob = scope.launch {
            var officialStreamSucceeded = false
            val stagingExists = runCatching { fs.metadataOrNull(stagingDir)?.isDirectory == true }.getOrDefault(false)
            if (isFullGallery && !stagingExists && !isPausedOrCanceled(id)) {
                val signedUrl = api.requestGalleryArchiveDownloadUrl(id, ext)
                if (!signedUrl.isNullOrBlank()) {
                    officialStreamSucceeded = streamOfficialArchiveToFile(
                        galleryId = id,
                        signedUrl = signedUrl,
                        partFile = streamPartFile,
                        metaFile = streamPartMetaFile,
                        finalFile = finalArchiveFile,
                        totalPages = totalCount,
                        onError = { err -> statLock.withLock { if (lastError == null) lastError = err } },
                        onBytesRead = { delta -> statLock.withLock { bytesThisRun += delta } },
                        onProgressPages = { est -> publishArchiveProgress(est) }
                    )
                }
            }

            if (!officialStreamSucceeded && !isPausedOrCanceled(id)) {
                runCatching { fs.createDirectories(stagingDir) }
                val stageLock = PlatformLock()
                var doneCount = 0
                val existingSizes = HashMap<String, Long>()
                val stageFiles = runCatching { fs.list(stagingDir) }.getOrDefault(emptyList())
                for (f in stageFiles) {
                    val m = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
                    if (m.isRegularFile) {
                        existingSizes[f.name] = m.size ?: 0L
                    }
                }
                val pendingPages = ArrayList<Page>(totalCount)
                for (page in targetPages) {
                    val pExt = SavedImageConfig.normalizeExtension(page.imageUrl)
                    val fileName = formatPageFileName(page.index + 1, pExt)
                    val existingLen = existingSizes[fileName] ?: 0L
                    val pageFile = stagingDir / fileName
                    if (existingLen >= 32L && verifyImageFile(pageFile, pExt)) {
                        doneCount++
                    } else {
                        if (existingLen > 0L) runCatching { fs.delete(pageFile, mustExist = false) }
                        pendingPages.add(page)
                    }
                }
                publishArchiveProgress(doneCount, force = true)

                var anyFailed = false
                if (pendingPages.isNotEmpty()) {
                    val queueLock = PlatformLock()
                    val queue = ArrayDeque<Page>(pendingPages)
                    val workers = DownloadConcurrencyPolicy.resolveWorkerCount(pendingPages.size)
                    coroutineScope {
                        val jobs = ArrayList<Job>(workers)
                        repeat(workers) {
                            jobs.add(
                                launch(Dispatchers.IO) {
                                    while (true) {
                                        if (isPausedOrCanceled(id)) break
                                        if (!hasMinimumFreeStorage(stagingDir)) {
                                            statLock.withLock { if (lastError == null) lastError = LOW_STORAGE_ERROR_MESSAGE }
                                            stageLock.withLock { anyFailed = true }
                                            stateLock.withLock { pausedIds.add(id) }
                                            break
                                        }
                                        val pageItem = queueLock.withLock {
                                            if (queue.isEmpty()) null else queue.removeFirst()
                                        } ?: break
                                        when (val outcome = downloadSinglePage(stagingDir, pageItem, id) { delta ->
                                            statLock.withLock { bytesThisRun += delta }
                                        }) {
                                            is PageOutcome.Saved -> {
                                                val done = stageLock.withLock {
                                                    doneCount += 1
                                                    doneCount
                                                }
                                                publishArchiveProgress(done, force = done >= totalCount)
                                            }
                                            is PageOutcome.Failed -> {
                                                if (!isPausedOrCanceled(id)) {
                                                    stageLock.withLock { anyFailed = true }
                                                    statLock.withLock { if (lastError == null) lastError = outcome.reason }
                                                    if (outcome.fatalUpstreamMissing) {
                                                        stateLock.withLock { pausedIds.add(id) }
                                                        break
                                                    }
                                                }
                                            }
                                            PageOutcome.Interrupted -> Unit
                                        }
                                    }
                                }
                            )
                        }
                        jobs.joinAll()
                    }
                }

                val stageSnapshot = stageLock.withLock { doneCount to anyFailed }
                statLock.withLock { lastReportedDone = stageSnapshot.first }

                if (isCanceled(id)) return@launch
                if (isPaused(id) || stageSnapshot.second || stageSnapshot.first < totalCount) {
                    stateLock.withLock { pausedIds.add(id) }
                    statLock.withLock {
                        if (lastError == null && stageSnapshot.second) {
                            lastError = "Archive download interrupted (${stageSnapshot.first}/$totalCount staged). Tap Retry to resume."
                        }
                    }
                    return@launch
                }

                runCatching { fs.delete(streamPartMetaFile, mustExist = false) }
                val packedOk = packStagedFolderToStoredArchive(
                    stagingDir = stagingDir,
                    targetPages = targetPages,
                    detail = detail,
                    titleType = titleType,
                    partFile = streamPartFile,
                    finalFile = finalArchiveFile
                )
                runCatching { fs.delete(streamPartMetaFile, mustExist = false) }
                if (!packedOk) {
                    stateLock.withLock { pausedIds.add(id) }
                    statLock.withLock {
                        if (lastError == null) {
                            lastError = "Could not pack archive (check available disk space)"
                        }
                    }
                    return@launch
                }
                runCatching { PlatformFs.deleteRecursively(stagingDir) }
            }
        }
        stateLock.withLock { activeGalleryJobs[id] = archiveJob }
        if (isPausedOrCanceled(id)) archiveJob.cancel()
        try {
            archiveJob.join()
        } finally {
            stateLock.withLock {
                if (activeGalleryJobs[id] === archiveJob) {
                    activeGalleryJobs.remove(id)
                }
            }
        }

        if (isCanceled(id)) {
            runCatching { fs.delete(streamPartFile, mustExist = false) }
            runCatching { fs.delete(streamPartMetaFile, mustExist = false) }
            runCatching { PlatformFs.deleteRecursively(stagingDir) }
            stateLock.withLock { cachedDetails.remove(id) }
            clearActiveReaderPagePriority(id)
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }

        val finalArchiveReady = runCatching {
            val m = fs.metadataOrNull(finalArchiveFile)
            m?.isRegularFile == true && (m.size ?: 0L) > 32L
        }.getOrDefault(false)

        if (isPaused(id) || !finalArchiveReady) {
            stateLock.withLock { pausedIds.add(id) }
            val (reportedDone, errMsg) = statLock.withLock { lastReportedDone to lastError }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedPages = reportedDone,
                    totalPages = totalCount,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = errMsg ?: cur.errorMessage
                ))
            }
            return
        }

        runSuspendCatching { database.upsertGallery(detail) }
        stateLock.withLock { cachedDetails.remove(id) }
        clearActiveReaderPagePriority(id)
        database.removePendingDownload(id)
        storageTree.invalidateDirectoryCache()
        localLibraryIndex?.onGalleryDownloadCompleted(id, finalArchiveFile, detailOverride = detail)
        _downloads.update { it - id }
        _completedLibraryVersion.update { it + 1 }
        notifications.notifySafe(
            id = "download_done_$id",
            title = title,
            body = "${ext.uppercase()} saved ($totalCount pages)"
        )
    }

    private suspend fun streamOfficialArchiveToFile(
        galleryId: Int,
        signedUrl: String,
        partFile: Path,
        metaFile: Path,
        finalFile: Path,
        totalPages: Int,
        onError: (String) -> Unit,
        onBytesRead: (Long) -> Unit,
        onProgressPages: (Int) -> Unit
    ): Boolean {
        for (attempt in 0..1) {
            if (isPausedOrCanceled(galleryId)) return false
            awaitHostCooldown(signedUrl)
            val partMeta = runCatching { fs.metadataOrNull(partFile) }.getOrNull()
            val existingOffset = if (partMeta?.isRegularFile == true) (partMeta.size ?: 0L).coerceAtLeast(0L) else 0L
            val savedValidator = if (existingOffset > 0L && fs.exists(metaFile)) {
                runCatching { fs.read(metaFile) { readUtf8() }.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            var retryAfter416 = false
            try {
                val downloadedTotal = imageClientProvider().prepareGet(signedUrl) {
                    if (existingOffset > 0L) {
                        headers {
                            append(HttpHeaders.Range, "bytes=$existingOffset-")
                            if (savedValidator != null) {
                                append(HttpHeaders.IfRange, savedValidator)
                            }
                        }
                    }
                }.execute { resp ->
                    val code = resp.status.value
                    if (code == 416) {
                        runCatching { fs.delete(partFile, mustExist = false) }
                        runCatching { fs.delete(metaFile, mustExist = false) }
                        if (attempt == 0 && existingOffset > 0L) {
                            retryAfter416 = true
                            return@execute -1L
                        }
                        return@execute -2L
                    }
                    if (code == 429 || code == 503) {
                        recordHostCooldown(signedUrl, resp.headers[HttpHeaders.RetryAfter], attempt)
                        return@execute -2L
                    }
                    if (!resp.status.isSuccess()) return@execute -2L

                    val contentRange = resp.headers[HttpHeaders.ContentRange]?.trim().orEmpty()
                    val appendMode = code == 206 && existingOffset > 0L &&
                        contentRange.startsWith("bytes $existingOffset-", ignoreCase = true)
                    if (code == 206 && existingOffset > 0L && !appendMode) {
                        runCatching { fs.delete(partFile, mustExist = false) }
                        runCatching { fs.delete(metaFile, mustExist = false) }
                        if (attempt == 0) {
                            retryAfter416 = true
                            return@execute -1L
                        }
                        return@execute -2L
                    }
                    val strongEtag = resp.headers[HttpHeaders.ETag]
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() && !it.startsWith("W/", ignoreCase = true) }
                    val validator = strongEtag ?: resp.headers[HttpHeaders.LastModified]?.trim()?.takeIf { it.isNotEmpty() }
                    if (!appendMode) {
                        if (validator != null) {
                            PlatformFs.atomicWriteBytes(metaFile, validator.encodeToByteArray())
                        } else {
                            runCatching { fs.delete(metaFile, mustExist = false) }
                        }
                    } else if (validator != null && !fs.exists(metaFile)) {
                        PlatformFs.atomicWriteBytes(metaFile, validator.encodeToByteArray())
                    }

                    val baseBytes = if (appendMode) existingOffset else 0L
                    val bodyLen = resp.contentLength() ?: -1L
                    val totalBytes = if (bodyLen > 0L) baseBytes + bodyLen else -1L
                    var readBytes = baseBytes
                    val channel = resp.bodyAsChannel()
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    var chunksSinceSpaceCheck = 0
                    val parentDir = partFile.parent ?: storageTree.downloadFolder

                    fun pumpStream(sink: okio.BufferedSink) {
                        sink.flush()
                    }

                    val writeResult = if (appendMode) {
                        fs.openReadWrite(partFile).use { handle ->
                            handle.sink(existingOffset).buffer().use { sink ->
                                while (true) {
                                    if (isPausedOrCanceled(galleryId)) {
                                        sink.flush()
                                        throw CancellationException("Download paused or canceled")
                                    }
                                    if (++chunksSinceSpaceCheck >= 16) {
                                        chunksSinceSpaceCheck = 0
                                        if (!hasMinimumFreeStorage(parentDir)) {
                                            onError(LOW_STORAGE_ERROR_MESSAGE)
                                            stateLock.withLock { pausedIds.add(galleryId) }
                                            sink.flush()
                                            runCatching { fs.delete(partFile, mustExist = false) }
                                            runCatching { fs.delete(metaFile, mustExist = false) }
                                            return@execute -2L
                                        }
                                    }
                                    val n = channel.readAvailable(buffer, 0, buffer.size)
                                    if (n < 0) break
                                    if (n > 0) {
                                        sink.write(buffer, 0, n)
                                        readBytes += n.toLong()
                                        onBytesRead(n.toLong())
                                        if (totalBytes > 0L && totalPages > 0) {
                                            val est = ((readBytes.toDouble() / totalBytes.toDouble()) * totalPages.toDouble())
                                                .toInt()
                                                .coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                            onProgressPages(est)
                                        }
                                    }
                                }
                                pumpStream(sink)
                            }
                        }
                        readBytes to totalBytes
                    } else {
                        fs.sink(partFile).buffer().use { sink ->
                            while (true) {
                                if (isPausedOrCanceled(galleryId)) {
                                    sink.flush()
                                    throw CancellationException("Download paused or canceled")
                                }
                                if (++chunksSinceSpaceCheck >= 16) {
                                    chunksSinceSpaceCheck = 0
                                    if (!hasMinimumFreeStorage(parentDir)) {
                                        onError(LOW_STORAGE_ERROR_MESSAGE)
                                        stateLock.withLock { pausedIds.add(galleryId) }
                                        sink.flush()
                                        runCatching { fs.delete(partFile, mustExist = false) }
                                        runCatching { fs.delete(metaFile, mustExist = false) }
                                        return@execute -2L
                                    }
                                }
                                val n = channel.readAvailable(buffer, 0, buffer.size)
                                if (n < 0) break
                                if (n > 0) {
                                    sink.write(buffer, 0, n)
                                    readBytes += n.toLong()
                                    onBytesRead(n.toLong())
                                    if (totalBytes > 0L && totalPages > 0) {
                                        val est = ((readBytes.toDouble() / totalBytes.toDouble()) * totalPages.toDouble())
                                            .toInt()
                                            .coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                        onProgressPages(est)
                                    }
                                }
                            }
                            pumpStream(sink)
                        }
                        readBytes to totalBytes
                    }

                    if (writeResult.second > 0L && writeResult.first != writeResult.second) {
                        if (writeResult.first > writeResult.second) {
                            runCatching { fs.delete(partFile, mustExist = false) }
                            runCatching { fs.delete(metaFile, mustExist = false) }
                        }
                        return@execute -2L
                    }
                    writeResult.first
                }

                if (retryAfter416) continue
                if (downloadedTotal <= 32L) return false

                if (!verifyArchiveHasImages(partFile, expectedMinPages = totalPages.coerceAtLeast(1))) {
                    runCatching { fs.delete(partFile, mustExist = false) }
                    runCatching { fs.delete(metaFile, mustExist = false) }
                    return false
                }
                ArchiveDocumentEngine.closeSessionsSync(finalFile.toString())
                if (!moveFileAtomically(partFile, finalFile)) {
                    return false
                }
                runCatching { fs.delete(metaFile, mustExist = false) }
                val finalMeta = runCatching { fs.metadataOrNull(finalFile) }.getOrNull()
                return finalMeta?.isRegularFile == true && (finalMeta.size ?: 0L) > 32L
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                return false
            }
        }
        return false
    }

    private fun verifyArchiveHasImages(archivePath: Path, expectedMinPages: Int = 1): Boolean {
        val meta = runCatching { fs.metadataOrNull(archivePath) }.getOrNull() ?: return false
        if (!meta.isRegularFile || (meta.size ?: 0L) < 32L) return false
        val entries = PooledZipArchiveReader.listEntries(archivePath, fs) ?: return false
        var validCount = 0
        val minReq = expectedMinPages.coerceAtLeast(1)
        for (e in entries) {
            if (!e.isDirectory &&
                (e.uncompressedSize > 0L || e.compressedSize > 0L) &&
                ArchiveDocumentEngine.isSupportedImageEntryName(e.name)
            ) {
                validCount++
                if (validCount >= minReq) return true
            }
        }
        return false
    }

    private fun packStagedFolderToStoredArchive(
        stagingDir: Path,
        targetPages: List<Page>,
        detail: GalleryDetail,
        titleType: TitleType,
        partFile: Path,
        finalFile: Path
    ): Boolean {
        return try {
            var writtenPages = 0
            PlatformZip.writeZip(partFile) { writer ->
                writer.writeEntryBytes(
                    name = "ComicInfo.xml",
                    bytes = ComicInfoXmlCodec.encode(detail, titleType),
                    compression = ZipCompression.STORE
                )
                writer.writeEntryBytes(
                    name = ".nomedia",
                    bytes = LocalLibraryScanner.encodeNomediaMetadataBytes(detail),
                    compression = ZipCompression.STORE
                )
                for (page in targetPages) {
                    val pExt = SavedImageConfig.normalizeExtension(page.imageUrl)
                    val fileName = formatPageFileName(page.index + 1, pExt)
                    val pageFile = stagingDir / fileName
                    val pMeta = runCatching { fs.metadataOrNull(pageFile) }.getOrNull()
                    if (pMeta?.isRegularFile != true || (pMeta.size ?: 0L) <= 0L) continue
                    writer.writeEntryFile(fileName, pageFile, ZipCompression.STORE)
                    writtenPages++
                }
            }
            if (writtenPages < targetPages.size) {
                runCatching { fs.delete(partFile, mustExist = false) }
                return false
            }
            ArchiveDocumentEngine.closeSessionsSync(finalFile.toString())
            if (!moveFileAtomically(partFile, finalFile)) {
                runCatching { fs.delete(partFile, mustExist = false) }
                return false
            }
            val finalMeta = runCatching { fs.metadataOrNull(finalFile) }.getOrNull()
            finalMeta?.isRegularFile == true && (finalMeta.size ?: 0L) > 32L
        } catch (ce: CancellationException) {
            runCatching { fs.delete(partFile, mustExist = false) }
            throw ce
        } catch (t: Throwable) {
            MetaLog.w("Failed packing stored archive for ${detail.id}", t)
            runCatching { fs.delete(partFile, mustExist = false) }
            false
        }
    }

    private suspend fun downloadSinglePage(
        folder: Path,
        page: Page,
        galleryId: Int,
        onBytesRead: (Long) -> Unit
    ): PageOutcome {
        val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
        val finalPath = folder / formatPageFileName(page.index + 1, ext)
        val partPath = folder / "${finalPath.name}.part"
        var lastReason = "Network error on Page ${page.index + 1}"

        for (attempt in 0 until DownloadConcurrencyPolicy.MAX_RETRIES_PER_PAGE) {
            if (isPausedOrCanceled(galleryId)) return PageOutcome.Interrupted
            awaitHostCooldown(page.imageUrl)
            if (isPausedOrCanceled(galleryId)) return PageOutcome.Interrupted

            val partMeta = runCatching { fs.metadataOrNull(partPath) }.getOrNull()
            val resumeOffset = if (partMeta?.isRegularFile == true) (partMeta.size ?: 0L).coerceAtLeast(0L) else 0L
            var outcomeFromRequest: PageOutcome? = null
            var skipBackoffOnce = false
            try {
                imageClientProvider().prepareGet(page.imageUrl) {
                    if (resumeOffset > 0L) {
                        headers {
                            append(HttpHeaders.Range, "bytes=$resumeOffset-")
                        }
                    }
                }.execute { resp ->
                    val code = resp.status.value
                    when (code) {
                        404, 410 -> {
                            runCatching { fs.delete(partPath, mustExist = false) }
                            outcomeFromRequest = PageOutcome.Failed(
                                reason = "Page ${page.index + 1} removed upstream (HTTP $code)",
                                fatalUpstreamMissing = true
                            )
                            return@execute
                        }
                        416 -> {
                            runCatching { fs.delete(partPath, mustExist = false) }
                            skipBackoffOnce = true
                            lastReason = "Resetting partial range for Page ${page.index + 1}"
                            return@execute
                        }
                        429, 503 -> {
                            recordHostCooldown(page.imageUrl, resp.headers[HttpHeaders.RetryAfter], attempt)
                            lastReason = "Server rate-limited (HTTP $code). Cooling down..."
                            throw okio.IOException(lastReason)
                        }
                    }
                    if (!resp.status.isSuccess()) {
                        lastReason = "Page ${page.index + 1} failed (HTTP $code)"
                        throw okio.IOException(lastReason)
                    }
                    val contentRange = resp.headers[HttpHeaders.ContentRange]?.trim().orEmpty()
                    val appendMode = code == 206 && resumeOffset > 0L &&
                        contentRange.startsWith("bytes $resumeOffset-", ignoreCase = true)
                    if (code == 206 && resumeOffset > 0L && !appendMode) {
                        runCatching { fs.delete(partPath, mustExist = false) }
                        skipBackoffOnce = true
                        lastReason = "Resetting mismatched partial range for Page ${page.index + 1}"
                        return@execute
                    }

                    val channel = resp.bodyAsChannel()
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    if (appendMode) {
                        fs.openReadWrite(partPath).use { handle ->
                            handle.sink(resumeOffset).buffer().use { sink ->
                                while (true) {
                                    if (isPausedOrCanceled(galleryId)) {
                                        sink.flush()
                                        outcomeFromRequest = PageOutcome.Interrupted
                                        return@execute
                                    }
                                    val read = channel.readAvailable(buffer, 0, buffer.size)
                                    if (read < 0) break
                                    if (read > 0) {
                                        sink.write(buffer, 0, read)
                                        onBytesRead(read.toLong())
                                    }
                                }
                                sink.flush()
                            }
                        }
                    } else {
                        fs.sink(partPath).buffer().use { sink ->
                            while (true) {
                                if (isPausedOrCanceled(galleryId)) {
                                    sink.flush()
                                    outcomeFromRequest = PageOutcome.Interrupted
                                    return@execute
                                }
                                val read = channel.readAvailable(buffer, 0, buffer.size)
                                if (read < 0) break
                                if (read > 0) {
                                    sink.write(buffer, 0, read)
                                    onBytesRead(read.toLong())
                                }
                            }
                            sink.flush()
                        }
                    }
                }

                outcomeFromRequest?.let { return it }
                if (skipBackoffOnce) continue

                if (verifyImageFile(partPath, ext)) {
                    if (moveFileAtomically(partPath, finalPath)) {
                        val finalMeta = runCatching { fs.metadataOrNull(finalPath) }.getOrNull()
                        if (finalMeta?.isRegularFile == true && (finalMeta.size ?: 0L) >= 32L) {
                            return PageOutcome.Saved(finalPath)
                        }
                    }
                }
                runCatching { fs.delete(partPath, mustExist = false) }
                lastReason = "Corrupted image received on Page ${page.index + 1}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (isPausedOrCanceled(galleryId)) {
                    return PageOutcome.Interrupted
                }
                lastReason = NhentaiApi.friendlyErrorMessage(e, "Connection lost on Page ${page.index + 1}")
                MetaLog.w("Page ${page.index + 1} attempt $attempt failed for $galleryId", e)
            }
            if (!isPausedOrCanceled(galleryId) && DownloadConcurrencyPolicy.shouldRetry(attempt + 1)) {
                delay(DownloadConcurrencyPolicy.backoffDelayMs(attempt))
            }
        }
        return PageOutcome.Failed(lastReason)
    }

    internal fun verifyImageFile(path: Path, ext: String): Boolean {
        val meta = runCatching { fs.metadataOrNull(path) }.getOrNull() ?: return false
        if (!meta.isRegularFile || (meta.size ?: 0L) < 32L) return false
        val probed = ImageHeaderProber.probeFile(path, fs = fs, verifyTail = true)
        if (probed != null) {
            return probed.isValidHeader && probed.hasValidDimensions && !probed.isTruncated
        }
        return ImageHeaderVerifier.verifyFile(fs, path, ext)
    }

    private fun moveFileAtomically(src: Path, dst: Path): Boolean {
        return try {
            fs.atomicMove(src, dst)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            try {
                if (fs.exists(dst)) {
                    runCatching { fs.delete(dst, mustExist = false) }
                }
                try {
                    fs.atomicMove(src, dst)
                    return true
                } catch (_: Throwable) {
                }
                fs.copy(src, dst)
                runCatching { fs.delete(src, mustExist = false) }
                true
            } catch (ce: CancellationException) {
                runCatching { fs.delete(dst, mustExist = false) }
                throw ce
            } catch (_: Throwable) {
                runCatching { fs.delete(dst, mustExist = false) }
                false
            }
        }
    }

    private fun cleanupPartFilesInDir(dir: Path) {
        val files = runCatching { fs.list(dir) }.getOrDefault(emptyList())
        for (f in files) {
            if (f.name.endsWith(".part", ignoreCase = true) || f.name.endsWith(".part.meta", ignoreCase = true)) {
                runCatching { fs.delete(f, mustExist = false) }
            }
        }
    }

    private fun deleteFolderIfNoImagePages(folder: Path) {
        val meta = runCatching { fs.metadataOrNull(folder) }.getOrNull()
        if (meta?.isDirectory != true) return
        val children = runCatching { fs.list(folder) }.getOrNull() ?: return
        val hasAnyImageOrSubdir = children.any { child ->
            val childMeta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: return@any false
            childMeta.isDirectory ||
                (childMeta.isRegularFile && LocalLibraryScanner.parsePageFileNameFast(child.name) > 0 && (childMeta.size ?: 0L) > 0L)
        }
        if (!hasAnyImageOrSubdir) {
            PlatformFs.deleteRecursively(folder)
            if (!fs.exists(folder)) {
                scanner.invalidateCache(folder.toString())
                storageTree.invalidateDirectoryCache()
            }
        }
    }

    private fun cleanupCanceledArtifacts(galleryId: Int) {
        if (galleryId <= 0) return
        val dlDir = storageTree.downloadFolder
        if (runCatching { fs.metadataOrNull(dlDir)?.isDirectory == true }.getOrDefault(false)) {
            val stagingDir = dlDir / ".staging_$galleryId"
            if (fs.exists(stagingDir)) {
                runCatching { PlatformFs.deleteRecursively(stagingDir) }
            }
            val token = "[$galleryId]"
            val children = runCatching { fs.list(dlDir) }.getOrDefault(emptyList())
            for (f in children) {
                if ((f.name.endsWith(".part", ignoreCase = true) || f.name.endsWith(".part.meta", ignoreCase = true)) &&
                    f.name.contains(token)
                ) {
                    runCatching { fs.delete(f, mustExist = false) }
                }
            }
        }
        val existingFolder = storageTree.findGalleryFolder(galleryId, null)
        if (existingFolder != null && runCatching { fs.metadataOrNull(existingFolder)?.isDirectory == true }.getOrDefault(false)) {
            cleanupPartFilesInDir(existingFolder)
            deleteFolderIfNoImagePages(existingFolder)
        }
    }

    private fun hasCompleteRemotePageUrls(detail: GalleryDetail, expectedTotal: Int): Boolean {
        val targetCount = expectedTotal.coerceAtLeast(detail.pageCount)
        return detail.pages.isNotEmpty() &&
            detail.pages.size >= targetCount &&
            detail.pages.all { page ->
                page.imageUrl.startsWith("http://", ignoreCase = true) ||
                    page.imageUrl.startsWith("https://", ignoreCase = true)
            }
    }

    private fun formatPageFileName(oneBasedPage: Int, ext: String): String {
        return "${FormattingUtils.padZero3(oneBasedPage)}.$ext"
    }

    private fun resolveRangeCount(totalPages: Int, rangeStart: Int, rangeEnd: Int): Int {
        if (totalPages <= 0) return 0
        val (s, e) = resolveZeroBasedRangeBounds(rangeStart, rangeEnd, totalPages)
        return (e - s + 1).coerceIn(1, totalPages)
    }

    fun enqueueExport(
        item: LocalGalleryItem,
        asPdf: Boolean,
        shareAfter: Boolean = false,
        onCompleted: ((Path?) -> Unit)? = null
    ) {
        val format = if (asPdf) GalleryExportFormat.PDF else GalleryExportFormat.ZIP
        enqueueExport(item, format, shareAfter, onCompleted)
    }

    fun enqueueExport(
        item: LocalGalleryItem,
        format: GalleryExportFormat,
        shareAfter: Boolean = false,
        onCompleted: ((Path?) -> Unit)? = null
    ) {
        val gen: Long
        val previous: Job?
        val job: Job = stateLock.withLock {
            exportGeneration += 1L
            val myGen = exportGeneration
            gen = myGen
            lastExportRequest = LastExportRequest(listOf(item), format, shareAfter)
            previous = activeExportJob
            val created = scope.launch(start = CoroutineStart.LAZY) {
                previous?.join()
                if (stateLock.withLock { exportGeneration != myGen }) return@launch
                val res = exportGalleryItem(item, format, generationOverride = myGen)
                if (stateLock.withLock { exportGeneration != myGen }) return@launch
                if (res.success && res.outputPath != null && shareAfter) {
                    PlatformPhotosAndShare.shareFile(res.outputPath, item.title)
                }
                onCompleted?.invoke(res.outputPath)
            }
            activeExportJob = created
            created
        }
        previous?.cancel()
        job.invokeOnCompletion {
            stateLock.withLock {
                if (activeExportJob === job) {
                    activeExportJob = null
                }
            }
        }
        job.start()
    }

    fun enqueueExportBatch(
        items: List<LocalGalleryItem>,
        format: GalleryExportFormat,
        shareAfter: Boolean = false,
        onCompleted: ((List<Path>) -> Unit)? = null
    ) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            val single = items.first()
            enqueueExport(single, format, shareAfter = shareAfter) { out ->
                onCompleted?.invoke(if (out != null) listOf(out) else emptyList())
            }
            return
        }
        val batchSnapshot = items.toList()
        val totalJobs = batchSnapshot.size
        val previous: Job?
        val job: Job = stateLock.withLock {
            exportGeneration += 1L
            val myGen = exportGeneration
            lastExportRequest = LastExportRequest(batchSnapshot, format, shareAfter)
            previous = activeExportJob
            val created = scope.launch(start = CoroutineStart.LAZY) {
                previous?.join()
                if (stateLock.withLock { exportGeneration != myGen }) return@launch
                val outputs = ArrayList<Path>(totalJobs)
                var totalBytes = 0L
                var failedCount = 0
                var firstError: String? = null
                setExportStateIfCurrent(
                    myGen,
                    ExportJobState(
                        phase = ExportJobPhase.EXPORTING,
                        title = "Exporting $totalJobs galleries",
                        formatLabel = format.label,
                        progress = 0f,
                        currentItem = 0,
                        totalItems = 0,
                        completedJobs = 0,
                        totalJobs = totalJobs,
                        activeJobIndex = 1,
                        modalDismissed = false
                    )
                )
                for ((idx, item) in batchSnapshot.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    if (stateLock.withLock { exportGeneration != myGen }) return@launch
                    updateExportStateIfCurrent(myGen) { prev ->
                        prev.copy(
                            phase = ExportJobPhase.EXPORTING,
                            title = item.title,
                            formatLabel = format.label,
                            completedJobs = outputs.size,
                            totalJobs = totalJobs,
                            activeJobIndex = idx + 1,
                            progress = (idx.toFloat() / totalJobs.toFloat()).coerceIn(0f, 0.99f)
                        )
                    }
                    val res = exportGalleryItem(
                        item = item,
                        format = format,
                        generationOverride = myGen,
                        emitTerminalState = false,
                        progressTransform = { rawItemProgress ->
                            ((idx.toFloat() + rawItemProgress.coerceIn(0f, 1f)) / totalJobs.toFloat()).coerceIn(0f, 0.99f)
                        },
                        activeJobIndexOverride = idx + 1,
                        totalJobsOverride = totalJobs
                    )
                    if (res.success && res.outputPath != null) {
                        outputs.add(res.outputPath)
                        totalBytes += runCatching { fs.metadataOrNull(res.outputPath)?.size ?: 0L }.getOrDefault(0L)
                    } else {
                        failedCount++
                        if (firstError == null) {
                            firstError = res.message
                        }
                    }
                }
                if (stateLock.withLock { exportGeneration != myGen }) return@launch
                if (outputs.size == totalJobs) {
                    setExportStateIfCurrent(
                        myGen,
                        ExportJobState(
                            phase = ExportJobPhase.DONE,
                            title = "$totalJobs ${format.label} files ready",
                            formatLabel = format.label,
                            progress = 1f,
                            completedJobs = outputs.size,
                            totalJobs = totalJobs,
                            activeJobIndex = totalJobs,
                            outputPath = outputs.firstOrNull(),
                            outputPaths = outputs.toList(),
                            outputBytes = totalBytes,
                            modalDismissed = false
                        )
                    )
                    if (shareAfter && outputs.isNotEmpty()) {
                        PlatformPhotosAndShare.shareFiles(outputs, "$totalJobs ${format.label} exports")
                    }
                } else {
                    val msg = if (outputs.isNotEmpty()) {
                        "$failedCount of $totalJobs exports failed (${outputs.size} completed)"
                    } else {
                        firstError ?: "$failedCount of $totalJobs exports failed"
                    }
                    setExportStateIfCurrent(
                        myGen,
                        ExportJobState(
                            phase = ExportJobPhase.FAILED,
                            title = "$totalJobs ${format.label} batch export",
                            formatLabel = format.label,
                            progress = (outputs.size.toFloat() / totalJobs.toFloat()).coerceIn(0f, 0.99f),
                            completedJobs = outputs.size,
                            totalJobs = totalJobs,
                            activeJobIndex = totalJobs,
                            outputPath = outputs.firstOrNull(),
                            outputPaths = outputs.toList(),
                            outputBytes = totalBytes,
                            canRetry = true,
                            errorMessage = msg,
                            modalDismissed = false
                        )
                    )
                }
                onCompleted?.invoke(outputs.toList())
            }
            activeExportJob = created
            created
        }
        previous?.cancel()
        job.invokeOnCompletion {
            stateLock.withLock {
                if (activeExportJob === job) {
                    activeExportJob = null
                }
            }
        }
        job.start()
    }

    suspend fun exportGallery(item: LocalGalleryItem, asPdf: Boolean): Path? {
        val format = if (asPdf) GalleryExportFormat.PDF else GalleryExportFormat.ZIP
        return exportGalleryItem(item, format).outputPath
    }

    suspend fun exportGallery(detail: GalleryDetail, format: GalleryExportFormat): GalleryExportResult =
        withContext(Dispatchers.IO) {
            val record = if (detail.id > 0) localLibraryIndex?.getRecord(detail.id) else null
            val item = record?.localGalleryItem ?: resolveExportableItem(detail.id, detail.localFolderPath, detail.displayTitle(settingsStore.current.titleType))
                ?: return@withContext GalleryExportResult(false, null, "No local gallery pages found to export")
            exportGalleryItem(item, format, detailOverride = detail)
        }

    suspend fun exportGalleryItem(
        item: LocalGalleryItem,
        format: GalleryExportFormat,
        detailOverride: GalleryDetail? = null,
        generationOverride: Long = 0L,
        emitTerminalState: Boolean = true,
        progressTransform: (Float) -> Float = { it },
        activeJobIndexOverride: Int = 1,
        totalJobsOverride: Int = 1
    ): GalleryExportResult = withContext(Dispatchers.IO) {
        val gen = if (generationOverride > 0L) {
            generationOverride
        } else {
            stateLock.withLock {
                exportGeneration += 1L
                exportGeneration
            }
        }
        val bgToken = PlatformBackgroundTask.begin("com.kana.meta.export") {
            cancelActiveExport()
        }
        try {
            storageTree.ensureDirectories()
            val resolvedItem = if (item.pageFiles.isNotEmpty()) {
                item
            } else {
                resolveExportableItem(item.id, item.folderPath, item.title)
                    ?: run {
                        setExportStateIfCurrent(
                            gen,
                            ExportJobState(
                                phase = ExportJobPhase.FAILED,
                                title = item.title,
                                formatLabel = format.label,
                                errorMessage = "Unable to locate local pages for export"
                            )
                        )
                        return@withContext GalleryExportResult(false, null, "Unable to locate local pages for export")
                    }
            }
            val effectiveDetail = detailOverride ?: resolvedItem.detail
            val sanitized = UrlUtils.sanitizeFolderName(resolvedItem.title, resolvedItem.id)
            val fileStem = if (resolvedItem.id > 0) "$sanitized [${resolvedItem.id}]" else sanitized
            val targetDir = if (format == GalleryExportFormat.PDF) storageTree.pdfFolder else storageTree.zipFolder
            if (!fs.exists(targetDir)) fs.createDirectories(targetDir)
            val outPath = targetDir / "$fileStem.${format.fileExtension}"
            val tmpPath = targetDir / "${outPath.name}.${PlatformTime.currentTimeMillis()}.tmp"
            val totalExportItems = resolvedItem.pageFiles.size.coerceAtLeast(1)
            setExportStateIfCurrent(
                gen,
                ExportJobState(
                    phase = ExportJobPhase.EXPORTING,
                    title = resolvedItem.title,
                    formatLabel = format.label,
                    progress = progressTransform(0f),
                    currentItem = 0,
                    totalItems = totalExportItems,
                    completedJobs = (activeJobIndexOverride - 1).coerceAtLeast(0),
                    totalJobs = totalJobsOverride,
                    activeJobIndex = activeJobIndexOverride,
                    modalDismissed = _exportJobState.value.modalDismissed && !emitTerminalState
                )
            )

            try {
                if (format == GalleryExportFormat.PDF) {
                    val refs = resolvedItem.pageFiles.mapNotNull { page ->
                        (page.localPath ?: page.imageUrl).takeIf { it.isNotBlank() }
                    }
                    if (refs.isEmpty()) {
                        setExportStateIfCurrent(
                            gen,
                            ExportJobState(
                                phase = ExportJobPhase.FAILED,
                                title = resolvedItem.title,
                                formatLabel = format.label,
                                errorMessage = "Gallery contains zero exportable pages"
                            )
                        )
                        return@withContext GalleryExportResult(false, null, "Gallery contains zero exportable pages")
                    }
                    updateExportStateIfCurrent(gen) { it.copy(progress = progressTransform(0.25f), totalItems = refs.size) }
                    val ok = PlatformPdfExporter.exportPagesToPdf(refs, tmpPath)
                    currentCoroutineContext().ensureActive()
                    if (stateLock.withLock { exportGeneration != gen }) {
                        throw CancellationException("Superseded export")
                    }
                    if (!ok) {
                        runCatching { fs.delete(tmpPath, mustExist = false) }
                        setExportStateIfCurrent(
                            gen,
                            ExportJobState(
                                phase = ExportJobPhase.FAILED,
                                title = resolvedItem.title,
                                formatLabel = format.label,
                                errorMessage = "PDF generation failed"
                            )
                        )
                        return@withContext GalleryExportResult(false, null, "PDF generation failed")
                    }
                    ArchiveDocumentEngine.closeSessionsSync(outPath.toString())
                    if (!moveFileAtomically(tmpPath, outPath)) {
                        setExportStateIfCurrent(
                            gen,
                            ExportJobState(
                                phase = ExportJobPhase.FAILED,
                                title = resolvedItem.title,
                                formatLabel = format.label,
                                errorMessage = "Failed writing ${outPath.name}"
                            )
                        )
                        return@withContext GalleryExportResult(false, null, "Failed writing ${outPath.name}")
                    }
                } else {
                    var writtenPages = 0
                    val exportCtx = currentCoroutineContext()
                    PlatformZip.writeZip(tmpPath) { writer ->
                        effectiveDetail?.let { det ->
                            writer.writeEntryBytes(
                                name = "ComicInfo.xml",
                                bytes = ComicInfoXmlCodec.encode(det, settingsStore.current.titleType),
                                compression = ZipCompression.STORE
                            )
                            writer.writeEntryBytes(
                                name = ".nomedia",
                                bytes = LocalLibraryScanner.encodeNomediaMetadataBytes(det),
                                compression = ZipCompression.STORE
                            )
                        }
                        for (page in resolvedItem.pageFiles) {
                            exportCtx.ensureActive()
                            val rawRef = page.localPath ?: page.imageUrl
                            if (rawRef.isBlank()) continue
                            if (ArchivePageUri.isArchiveUri(rawRef)) {
                                val bytes = ArchiveDocumentEngine.readArchivePageBytes(rawRef) ?: continue
                                if (bytes.isEmpty()) continue
                                val parsed = ArchivePageUri.parse(rawRef)
                                val entryExt = when (parsed) {
                                    is ParsedArchiveUri.ZipEntryRef -> SavedImageConfig.normalizeExtension(parsed.entryName)
                                    else -> "jpg"
                                }
                                writer.writeEntryBytes(
                                    name = formatPageFileName(page.index + 1, entryExt),
                                    bytes = bytes,
                                    compression = ZipCompression.STORE
                                )
                                writtenPages++
                            } else {
                                val p = rawRef.toPath()
                                val m = runCatching { fs.metadataOrNull(p) }.getOrNull()
                                if (m?.isRegularFile != true || (m.size ?: 0L) <= 0L) continue
                                writer.writeEntryFile(p.name, p, ZipCompression.STORE)
                                writtenPages++
                            }
                            if (writtenPages == 1 || writtenPages % 2 == 0 || writtenPages == totalExportItems) {
                                updateExportStateIfCurrent(gen) {
                                    it.copy(
                                        currentItem = writtenPages,
                                        totalItems = totalExportItems,
                                        progress = progressTransform((writtenPages.toFloat() / totalExportItems.toFloat()).coerceIn(0f, 0.99f))
                                    )
                                }
                            }
                        }
                    }
                    if (writtenPages <= 0) {
                        runCatching { fs.delete(tmpPath, mustExist = false) }
                        setExportStateIfCurrent(
                            gen,
                            ExportJobState(
                                phase = ExportJobPhase.FAILED,
                                title = resolvedItem.title,
                                formatLabel = format.label,
                                errorMessage = "No valid pages found to archive"
                            )
                        )
                        return@withContext GalleryExportResult(false, null, "No valid pages found to archive")
                    }
                    exportCtx.ensureActive()
                    if (stateLock.withLock { exportGeneration != gen }) {
                        throw CancellationException("Superseded export")
                    }
                    ArchiveDocumentEngine.closeSessionsSync(outPath.toString())
                    if (!moveFileAtomically(tmpPath, outPath)) {
                        setExportStateIfCurrent(
                            gen,
                            ExportJobState(
                                phase = ExportJobPhase.FAILED,
                                title = resolvedItem.title,
                                formatLabel = format.label,
                                errorMessage = "Failed writing ${outPath.name}"
                            )
                        )
                        return@withContext GalleryExportResult(false, null, "Failed writing ${outPath.name}")
                    }
                }
            } finally {
                if (fs.exists(tmpPath)) {
                    runCatching { fs.delete(tmpPath, mustExist = false) }
                }
            }

            currentCoroutineContext().ensureActive()
            if (stateLock.withLock { exportGeneration != gen }) {
                throw CancellationException("Superseded export")
            }
            val finalBytes = runCatching { fs.metadataOrNull(outPath)?.size ?: 0L }.getOrDefault(0L)
            storageTree.invalidateDirectoryCache()
            scanner.invalidateCache(outPath.toString())
            localLibraryIndex?.onGalleryDownloadCompleted(
                galleryId = resolvedItem.id,
                folder = outPath,
                detailOverride = effectiveDetail
            )
            if (emitTerminalState) {
                setExportStateIfCurrent(
                    gen,
                    ExportJobState(
                        phase = ExportJobPhase.DONE,
                        title = resolvedItem.title,
                        formatLabel = format.label,
                        progress = 1f,
                        currentItem = totalExportItems,
                        totalItems = totalExportItems,
                        completedJobs = 1,
                        totalJobs = 1,
                        activeJobIndex = 1,
                        outputPath = outPath,
                        outputPaths = listOf(outPath),
                        outputBytes = finalBytes
                    )
                )
            }
            notifications.notifySafe(
                id = "export_done_${notifications.nextId()}",
                title = "${format.label} Created",
                body = outPath.name
            )
            GalleryExportResult(true, outPath, "Exported ${outPath.name}")
        } catch (e: CancellationException) {
            updateExportStateIfCurrent(gen) {
                if (it.phase == ExportJobPhase.EXPORTING) it.copy(phase = ExportJobPhase.CANCELLED) else it
            }
            throw e
        } catch (t: Throwable) {
            MetaLog.e("Export failed for ${item.folderPath}", t)
            if (emitTerminalState) {
                setExportStateIfCurrent(
                    gen,
                    ExportJobState(
                        phase = ExportJobPhase.FAILED,
                        title = item.title,
                        formatLabel = format.label,
                        canRetry = true,
                        errorMessage = t.message ?: "Export failed"
                    )
                )
            }
            GalleryExportResult(false, null, t.message ?: "Export failed")
        } finally {
            PlatformBackgroundTask.end(bgToken)
        }
    }

    private fun resolveExportableItem(galleryId: Int, localPath: String?, title: String): LocalGalleryItem? {
        if (galleryId > 0) {
            localLibraryIndex?.getRecord(galleryId)?.localGalleryItem?.let { return it }
        }
        val path = localPath?.takeIf { it.isNotBlank() }?.toPath()
            ?: (if (galleryId > 0) storageTree.findGalleryContainer(galleryId, title) else null)
            ?: return null
        val meta = runCatching { fs.metadataOrNull(path) }.getOrNull() ?: return null
        return if (meta.isDirectory) {
            scanner.parseLocalFolder(path, settingsStore.current.titleType)
        } else if (meta.isRegularFile && ArchiveDocumentEngine.isSupportedArchiveFileName(path.name)) {
            ArchiveDocumentEngine.scanArchiveFile(
                archivePath = path,
                coverRootDir = PlatformPathsAccessor.coverRootDir(),
                preferredTitle = settingsStore.current.titleType,
                fs = fs
            )?.first
        } else {
            null
        }
    }

    companion object {
        private const val STREAM_BUFFER_BYTES: Int = 64 * 1024
        private const val PROGRESS_THROTTLE_MS: Long = 200L
        private const val FREE_SPACE_CACHE_TTL_MS: Long = 3_000L
        const val MIN_FREE_SPACE_BYTES: Long = 200L * 1024L * 1024L
        const val LOW_STORAGE_ERROR_MESSAGE: String =
            "Low storage (< 200 MB free). Free up space and tap Retry."

        fun resolveZeroBasedRangeBounds(
            rangeStart: Int,
            rangeEnd: Int,
            totalPages: Int
        ): Pair<Int, Int> {
            if (totalPages <= 0) return 0 to 0
            val maxIdx = totalPages - 1
            if (rangeStart >= 1 && rangeEnd >= rangeStart) {
                val s = (rangeStart - 1).coerceIn(0, maxIdx)
                val e = (rangeEnd - 1).coerceIn(s, maxIdx)
                return s to e
            }
            if (rangeStart == 0 && rangeEnd >= 0) {
                val e = rangeEnd.coerceIn(0, maxIdx)
                return 0 to e
            }
            return 0 to maxIdx
        }

        fun parseRetryAfterMillis(header: String?, attempt: Int = 0): Long {
            val secs = header?.trim()?.toLongOrNull()
            return if (secs != null && secs > 0L) {
                (secs * 1000L).coerceIn(1_500L, 60_000L)
            } else {
                (3_000L * (attempt + 1)).coerceIn(3_000L, 30_000L)
            }
        }
    }
}

private object PlatformPathsAccessor {
    fun coverRootDir(): Path = com.kana.meta.platform.PlatformPaths.appSupportDir
}
