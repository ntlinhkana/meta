package com.kana.meta.data.download

import com.kana.meta.core.model.ActiveDownloadState
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.DownloadConcurrencyPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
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
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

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
    private val fs: FileSystem = PlatformFs.fileSystem
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMutex = Mutex()
    private val stateLock = PlatformLock()
    private val cachedDetails = HashMap<Int, GalleryDetail>()
    private val pausedIds = HashSet<Int>()
    private val canceledIds = HashSet<Int>()
    private val activeGalleryJobs = HashMap<Int, kotlinx.coroutines.Job>()

    private val _downloads = MutableStateFlow<Map<Int, ActiveDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<Int, ActiveDownloadState>> = _downloads.asStateFlow()

    private val _completedLibraryVersion = MutableStateFlow(0)
    val completedLibraryVersion: StateFlow<Int> = _completedLibraryVersion.asStateFlow()

    internal fun notifyLibraryCompletedForTest() {
        _completedLibraryVersion.update { it + 1 }
    }

    fun restorePendingFromDatabase() {
        scope.launch {
            val pending = runCatching { database.getAllPendingDownloads() }.getOrDefault(emptyList())
            if (pending.isEmpty()) return@launch
            val restored = LinkedHashMap<Int, ActiveDownloadState>()
            for ((detail, rangeStart, rangeEnd) in pending) {
                stateLock.withLock {
                    cachedDetails[detail.id] = detail
                    pausedIds.add(detail.id)
                }
                val title = detail.displayTitle(settingsStore.current.titleType)
                val folder = storageTree.findGalleryFolder(detail.id, UrlUtils.sanitizeFolderName(title, detail.id))
                val existingPages = scanner.countOnDiskPages(folder)
                val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
                restored[detail.id] = ActiveDownloadState(
                    galleryId = detail.id,
                    title = title,
                    thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
                    status = DownloadStatus.PAUSED,
                    downloadedPages = existingPages,
                    totalPages = total,
                    rangeStart = rangeStart,
                    rangeEnd = rangeEnd
                )
            }
            _downloads.update { current -> restored + current }
        }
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
        stateLock.withLock {
            canceledIds.remove(id)
            pausedIds.remove(id)
            cachedDetails[id] = detail
        }
        val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
        val initial = ActiveDownloadState(
            galleryId = id,
            title = detail.displayTitle(settingsStore.current.titleType),
            thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
            status = DownloadStatus.NOT_STARTED,
            downloadedPages = existing?.downloadedPages ?: 0,
            totalPages = total,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd
        )
        _downloads.update { it + (id to initial) }
        scope.launch {
            database.addPendingDownload(detail, rangeStart, rangeEnd)
            scheduleWorker()
        }
    }

    fun enqueueById(galleryId: Int, title: String = "Gallery #$galleryId", thumbnailUrl: String = "") {
        if (galleryId <= 0) return
        val existing = _downloads.value[galleryId]
        if (existing != null && (existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.NOT_STARTED)) {
            return
        }
        stateLock.withLock {
            canceledIds.remove(galleryId)
            pausedIds.remove(galleryId)
        }
        _downloads.update {
            it + (galleryId to ActiveDownloadState(
                galleryId = galleryId,
                title = title,
                thumbnailUrl = thumbnailUrl,
                status = DownloadStatus.NOT_STARTED,
                downloadedPages = 0,
                totalPages = 0
            ))
        }
        scope.launch {
            runCatching {
                val cached = stateLock.withLock { cachedDetails[galleryId] }
                val detail = cached ?: api.fetchGalleryDetail(galleryId)
                stateLock.withLock { cachedDetails[galleryId] = detail }
                database.addPendingDownload(detail, -1, -1)
                _downloads.update { current ->
                    val prev = current[galleryId] ?: return@update current
                    current + (galleryId to prev.copy(
                        title = detail.displayTitle(settingsStore.current.titleType),
                        thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
                        totalPages = detail.pageCount
                    ))
                }
                scheduleWorker()
            }.onFailure {
                MetaLog.w("Failed queuing gallery $galleryId", it)
                _downloads.update { current -> current - galleryId }
            }
        }
    }

    fun togglePause(galleryId: Int) {
        val current = _downloads.value[galleryId] ?: return
        if (current.status == DownloadStatus.PAUSED) {
            stateLock.withLock { pausedIds.remove(galleryId) }
            _downloads.update { it + (galleryId to current.copy(status = DownloadStatus.NOT_STARTED)) }
            scheduleWorker()
        } else if (current.status == DownloadStatus.DOWNLOADING || current.status == DownloadStatus.NOT_STARTED) {
            val activeJob = stateLock.withLock {
                pausedIds.add(galleryId)
                activeGalleryJobs[galleryId]
            }
            activeJob?.cancel()
            _downloads.update { it + (galleryId to current.copy(status = DownloadStatus.PAUSED)) }
        }
    }

    fun pauseAll() {
        val jobsToCancel = ArrayList<kotlinx.coroutines.Job>()
        _downloads.update { map ->
            map.mapValues { (id, state) ->
                if (state.status == DownloadStatus.DOWNLOADING || state.status == DownloadStatus.NOT_STARTED) {
                    stateLock.withLock {
                        pausedIds.add(id)
                        activeGalleryJobs[id]?.let { jobsToCancel.add(it) }
                    }
                    state.copy(status = DownloadStatus.PAUSED)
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
                    state.copy(status = DownloadStatus.NOT_STARTED)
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
        activeJob?.cancel()
        _downloads.update { it - galleryId }
        scope.launch {
            database.removePendingDownload(galleryId)
        }
    }

    private var bgTaskJob: kotlinx.coroutines.Job? = null

    fun scheduleWorker() {
        scope.launch {
            processQueueInWorker()
        }
    }

    fun startBackgroundDownloadTask(onComplete: (Boolean) -> Unit) {
        bgTaskJob?.cancel()
        bgTaskJob = scope.launch {
            var completedOk = false
            try {
                restorePendingFromDatabaseSync()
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

    private suspend fun restorePendingFromDatabaseSync() {
        val pending = runCatching { database.getAllPendingDownloads() }.getOrDefault(emptyList())
        if (pending.isEmpty()) return
        val restored = LinkedHashMap<Int, ActiveDownloadState>()
        for ((detail, rangeStart, rangeEnd) in pending) {
            stateLock.withLock {
                cachedDetails[detail.id] = detail
                pausedIds.add(detail.id)
            }
            val title = detail.displayTitle(settingsStore.current.titleType)
            val folder = storageTree.findGalleryFolder(detail.id, UrlUtils.sanitizeFolderName(title, detail.id))
            val existingPages = scanner.countOnDiskPages(folder)
            val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
            restored[detail.id] = ActiveDownloadState(
                galleryId = detail.id,
                title = title,
                thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
                status = DownloadStatus.PAUSED,
                downloadedPages = existingPages,
                totalPages = total,
                rangeStart = rangeStart,
                rangeEnd = rangeEnd
            )
        }
        _downloads.update { current -> restored + current }
    }

    suspend fun processQueueInWorker() {
        workerMutex.withLock {
            val bgToken = PlatformBackgroundTask.begin("com.kana.meta.downloads")
            try {
                while (true) {
                    val nextEntry = _downloads.value.values.firstOrNull { entry ->
                        entry.status == DownloadStatus.NOT_STARTED && !isPausedOrCanceled(entry.galleryId)
                    } ?: break
                    runSingleGalleryDownload(nextEntry)
                }
            } finally {
                PlatformBackgroundTask.end(bgToken)
            }
        }
    }

    private fun isPaused(id: Int): Boolean = stateLock.withLock { pausedIds.contains(id) }

    private fun isCanceled(id: Int): Boolean = stateLock.withLock { canceledIds.contains(id) }

    private fun isPausedOrCanceled(id: Int): Boolean = stateLock.withLock {
        pausedIds.contains(id) || canceledIds.contains(id)
    }

    private suspend fun runSingleGalleryDownload(entry: ActiveDownloadState) {
        val id = entry.galleryId
        val detail = stateLock.withLock { cachedDetails[id] } ?: runCatching {
            database.getGalleryById(id)?.takeIf { it.pages.isNotEmpty() } ?: api.fetchGalleryDetail(id)
        }.getOrNull() ?: run {
            _downloads.update { it + (id to entry.copy(status = DownloadStatus.PAUSED)) }
            stateLock.withLock { pausedIds.add(id) }
            return
        }
        stateLock.withLock { cachedDetails[id] = detail }

        val title = detail.displayTitle(settingsStore.current.titleType)
        val sanitized = UrlUtils.sanitizeFolderName(title, id)
        val folder = storageTree.allocateDownloadFolder(sanitized, id)
        scanner.writeNomediaMetadata(folder, detail)

        val startIdx = if (entry.rangeStart > 0) (entry.rangeStart - 1).coerceIn(0, (detail.pages.size - 1).coerceAtLeast(0)) else 0
        val endIdx = if (entry.rangeEnd > 0) (entry.rangeEnd - 1).coerceIn(startIdx, (detail.pages.size - 1).coerceAtLeast(0)) else (detail.pages.size - 1)
        val targetPages = if (detail.pages.isEmpty()) emptyList() else detail.pages.subList(startIdx, endIdx + 1)
        val totalCount = targetPages.size
        if (totalCount == 0) {
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }

        val counterLock = PlatformLock()
        var doneCount = 0
        var lastEmitMs = 0L
        var anyFailed = false
        val pendingPages = mutableListOf<Page>()

        for (page in targetPages) {
            val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
            val file = folder / formatPageFileName(page.index + 1, ext)
            val meta = runCatching { fs.metadataOrNull(file) }.getOrNull()
            if (meta?.isRegularFile == true && (meta.size ?: 0L) > 0L) {
                doneCount++
            } else {
                pendingPages.add(page)
            }
        }

        fun publishProgress(force: Boolean = false) {
            val now = PlatformTime.currentTimeMillis()
            val (done, shouldEmit) = counterLock.withLock {
                val emit = force || doneCount >= totalCount || (now - lastEmitMs) >= 120L
                if (emit) lastEmitMs = now
                doneCount to emit
            }
            if (!shouldEmit) return
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                if (isPausedOrCanceled(id)) map
                else map + (id to cur.copy(
                    title = title,
                    status = DownloadStatus.DOWNLOADING,
                    downloadedPages = maxOf(cur.downloadedPages, done),
                    totalPages = totalCount
                ))
            }
        }

        publishProgress(force = true)

        val workers = DownloadConcurrencyPolicy.resolveWorkerCount(pendingPages.size)
        val semaphore = Semaphore(workers)

        val galleryJob = scope.launch {
            coroutineScope {
                pendingPages.map { page ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            if (isPausedOrCanceled(id)) return@withPermit
                            val savedPath = downloadSinglePage(folder, page, id)
                            if (savedPath != null) {
                                localLibraryIndex?.onPageDownloaded(
                                    galleryId = id,
                                    folder = folder,
                                    pageNumberOneBased = page.index + 1,
                                    pagePath = savedPath,
                                    expectedTotalPages = detail.pageCount
                                )
                                counterLock.withLock { doneCount++ }
                                publishProgress()
                            } else if (!isPausedOrCanceled(id)) {
                                counterLock.withLock { anyFailed = true }
                            }
                        }
                    }
                }.awaitAll()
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

        val finalDone = counterLock.withLock { doneCount }
        val hadFailure = counterLock.withLock { anyFailed }

        if (isCanceled(id)) {
            stateLock.withLock { cachedDetails.remove(id) }
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }
        if (isPaused(id) || hadFailure || finalDone < totalCount) {
            stateLock.withLock { pausedIds.add(id) }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(status = DownloadStatus.PAUSED, downloadedPages = finalDone, totalPages = totalCount))
            }
            return
        }

        stateLock.withLock { cachedDetails.remove(id) }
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

    private suspend fun downloadSinglePage(folder: Path, page: Page, galleryId: Int): Path? {
        val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
        val finalPath = folder / formatPageFileName(page.index + 1, ext)
        val partPath = folder / "${finalPath.name}.part"

        for (attempt in 0 until DownloadConcurrencyPolicy.MAX_RETRIES_PER_PAGE) {
            if (isPausedOrCanceled(galleryId)) return null
            try {
                val downloaded = imageClient.prepareGet(page.imageUrl).execute { resp ->
                    if (!resp.status.isSuccess()) {
                        throw okio.IOException("HTTP ${resp.status.value}")
                    }
                    val channel = resp.bodyAsChannel()
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    var total = 0L
                    fs.sink(partPath).buffer().use { sink ->
                        while (true) {
                            if (isPausedOrCanceled(galleryId)) {
                                throw CancellationException("Download paused or canceled")
                            }
                            val read = channel.readAvailable(buffer, 0, buffer.size)
                            if (read < 0) break
                            if (read > 0) {
                                sink.write(buffer, 0, read)
                                total += read
                            }
                        }
                        sink.flush()
                    }
                    total
                }
                if (downloaded >= 32L && verifyImageFile(partPath, ext)) {
                    if (fs.exists(finalPath)) runCatching { fs.delete(finalPath) }
                    val moved = runCatching {
                        fs.atomicMove(partPath, finalPath)
                        true
                    }.getOrElse {
                        runCatching {
                            fs.copy(partPath, finalPath)
                            fs.delete(partPath)
                            true
                        }.getOrDefault(false)
                    }
                    if (moved) return finalPath
                }
                runCatching { fs.delete(partPath) }
            } catch (e: CancellationException) {
                runCatching { fs.delete(partPath) }
                throw e
            } catch (e: Throwable) {
                runCatching { fs.delete(partPath) }
                MetaLog.w("Page ${page.index + 1} attempt $attempt failed for $galleryId", e)
            }
            if (DownloadConcurrencyPolicy.shouldRetry(attempt + 1)) {
                delay(DownloadConcurrencyPolicy.backoffDelayMs(attempt))
            }
        }
        return null
    }

    private fun verifyImageFile(path: Path, ext: String): Boolean {
        val meta = runCatching { fs.metadataOrNull(path) }.getOrNull() ?: return false
        val size = meta.size ?: 0L
        if (!meta.isRegularFile || size < 32L) return false
        return ImageHeaderVerifier.verifyFile(fs, path, ext)
    }

    private fun formatPageFileName(oneBasedPage: Int, ext: String): String {
        return "${FormattingUtils.padZero3(oneBasedPage)}.$ext"
    }

    private fun resolveRangeCount(totalPages: Int, rangeStart: Int, rangeEnd: Int): Int {
        if (totalPages <= 0) return 0
        if (rangeStart > 0 && rangeEnd >= rangeStart) {
            return (rangeEnd - rangeStart + 1).coerceAtMost(totalPages)
        }
        return totalPages
    }

    fun enqueueExport(
        item: LocalGalleryItem,
        asPdf: Boolean,
        shareAfter: Boolean = false,
        onCompleted: ((Path?) -> Unit)? = null
    ) {
        scope.launch {
            val result = exportGallery(item, asPdf)
            if (result != null && shareAfter) {
                PlatformPhotosAndShare.shareFile(result, item.title)
            }
            onCompleted?.invoke(result)
        }
    }

    suspend fun exportGallery(item: LocalGalleryItem, asPdf: Boolean): Path? = withContext(Dispatchers.IO) {
        val bgToken = PlatformBackgroundTask.begin("com.kana.meta.export")
        try {
            storageTree.ensureDirectories()
            val local = scanner.parseLocalFolder(item.folderPath.toPath()) ?: return@withContext null
            val sanitized = UrlUtils.sanitizeFolderName(item.title, local.id)
            val outPath = if (asPdf) {
                if (!fs.exists(storageTree.pdfFolder)) fs.createDirectories(storageTree.pdfFolder)
                storageTree.pdfFolder / "$sanitized.pdf"
            } else {
                if (!fs.exists(storageTree.zipFolder)) fs.createDirectories(storageTree.zipFolder)
                storageTree.zipFolder / "$sanitized.zip"
            }

            if (asPdf) {
                val imagePaths = local.pageFiles.mapNotNull { it.localPath?.toPath() }
                val ok = PlatformPdfExporter.exportImagesToPdf(imagePaths, outPath)
                if (!ok) return@withContext null
            } else {
                PlatformZip.writeZip(outPath) { writer ->
                    for (page in local.pageFiles) {
                        val p = page.localPath?.toPath() ?: continue
                        if (fs.metadataOrNull(p)?.isRegularFile != true) continue
                        writer.writeEntryFile(p.name, p, ZipCompression.STORE)
                    }
                }
            }

            notifications.notifySafe(
                id = "export_done_${notifications.nextId()}",
                title = if (asPdf) "PDF Created" else "ZIP Created",
                body = outPath.name
            )
            outPath
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MetaLog.e("Export failed for ${item.folderPath}", e)
            null
        } finally {
            PlatformBackgroundTask.end(bgToken)
        }
    }

    companion object {
        private const val STREAM_BUFFER_BYTES: Int = 64 * 1024
    }
}
