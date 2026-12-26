package com.kana.meta.data.download

import com.kana.meta.core.util.runSuspendCatching

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.kana.meta.R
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
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ComicInfoXmlCodec
import com.kana.meta.data.archive.GalleryDownloadFormat
import com.kana.meta.data.archive.GalleryExportFormat
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.root.RootManager
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.StorageTree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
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
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class GalleryVerifyRepairResult(
    val verifiedIntactPages: Int,
    val expectedTotalPages: Int,
    val corruptDeletedCount: Int,
    val missingCount: Int,
    val missingPages: List<Int> = emptyList(),
    val repairQueued: Boolean,
    val message: String
)

data class PartialDownloadDiagnostic(
    val expectedTotal: Int,
    val intactCount: Int,
    val missingOrCorruptPages: List<Int>,
    val corruptCount: Int,
    val hasLocalFolder: Boolean
)

class MetaNotificationHelper(
    private val appContext: Context,
    private val maxActiveProvider: () -> Int = { 25 },
    private val disguiseActiveProvider: () -> Boolean = { false }
) {
    private val idCounter = AtomicInteger(1000)
    private val activeIdLock = Any()
    private val activeNotificationIds = LinkedHashSet<Int>()

    val isDisguiseActive: Boolean
        get() = disguiseActiveProvider()

    fun ensureChannels() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val disguise = disguiseActiveProvider()
        val downloadChannel = NotificationChannel(
            CHANNEL_DOWNLOADS,
            if (disguise) "Background Data" else appContext.getString(R.string.channel1_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = if (disguise) "Background data updates" else appContext.getString(R.string.channel1_description)
            if (disguise) {
                lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
            }
        }
        val exportChannel = NotificationChannel(
            CHANNEL_EXPORTS,
            if (disguise) "File Processing" else appContext.getString(R.string.channel2_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = if (disguise) "Background file operations" else appContext.getString(R.string.channel2_description)
            if (disguise) {
                lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
            }
        }
        nm.createNotificationChannel(downloadChannel)
        nm.createNotificationChannel(exportChannel)
    }

    fun nextId(): Int = idCounter.incrementAndGet()

    fun notifySafe(id: Int, notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        var evictedId: Int? = null
        val cap = maxActiveProvider().coerceIn(1, 50)
        synchronized(activeIdLock) {
            if (id !in activeNotificationIds) {
                while (activeNotificationIds.size >= cap) {
                    val oldest = activeNotificationIds.firstOrNull() ?: break
                    activeNotificationIds.remove(oldest)
                    evictedId = oldest
                    break
                }
                activeNotificationIds.add(id)
            }
        }
        if (evictedId != null) {
            runCatching { NotificationManagerCompat.from(appContext).cancel(evictedId!!) }
        }
        runCatching { NotificationManagerCompat.from(appContext).notify(id, notification) }
    }

    fun cancel(id: Int) {
        synchronized(activeIdLock) {
            activeNotificationIds.remove(id)
        }
        runCatching { NotificationManagerCompat.from(appContext).cancel(id) }
    }

    companion object {
        const val CHANNEL_DOWNLOADS: String = "com.kana.meta.downloads"
        const val CHANNEL_EXPORTS: String = "com.kana.meta.exports"
        const val FOREGROUND_WORKER_NOTIF_ID: Int = 991
    }
}

class DownloadRepository(
    private val appContext: Context,
    private val database: MetaDatabase,
    private val api: NhentaiApi,
    private val imageClient: OkHttpClient,
    private val storageTree: StorageTree,
    private val scanner: LocalLibraryScanner,
    private val settingsStore: SettingsStore,
    private val notifications: MetaNotificationHelper,
    private val localLibraryIndex: LocalLibraryIndex? = null,
    private val rootManager: RootManager? = null
) {
    private sealed interface PageOutcome {
        data class Saved(val file: File) : PageOutcome
        data class Failed(val reason: String, val fatalUpstreamMissing: Boolean = false) : PageOutcome
        data object Interrupted : PageOutcome
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMutex = Mutex()
    private val restoreMutex = Mutex()
    @Volatile
    private var initialRestoreCompleted: Boolean = false
    private val recheckRequested = AtomicBoolean(false)
    private val freeSpaceCache = ConcurrentHashMap<String, Pair<Long, Long>>()
    private val cachedDetails = ConcurrentHashMap<Int, GalleryDetail>()
    private val pausedIds = ConcurrentHashMap.newKeySet<Int>()
    private val canceledIds = ConcurrentHashMap.newKeySet<Int>()
    private val resolvingIds = ConcurrentHashMap.newKeySet<Int>()
    private val runGenerations = ConcurrentHashMap<Int, AtomicLong>()
    private val activeCalls = ConcurrentHashMap<Int, MutableSet<Call>>()

    private fun bumpRunGeneration(galleryId: Int): Long {
        return runGenerations.computeIfAbsent(galleryId) { AtomicLong(0L) }.incrementAndGet()
    }

    private fun currentRunGeneration(galleryId: Int): Long {
        return runGenerations[galleryId]?.get() ?: 0L
    }
    private val hostCooldownUntilElapsedMs = ConcurrentHashMap<String, AtomicLong>()
    private val readerDemandZeroBasedPage = ConcurrentHashMap<Int, AtomicInteger>()

    private val queueOrderSeq = AtomicLong(1_000_000L)
    private val priorityHeadSeq = AtomicLong(999_999L)

    private val _downloads = MutableStateFlow<Map<Int, ActiveDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<Int, ActiveDownloadState>> = _downloads.asStateFlow()

    fun currentDownload(galleryId: Int): ActiveDownloadState? = _downloads.value[galleryId]

    private val _completedLibraryVersion = MutableStateFlow(0)
    val completedLibraryVersion: StateFlow<Int> = _completedLibraryVersion.asStateFlow()

    private fun cancelActiveCallsFor(galleryId: Int) {
        activeCalls.remove(galleryId)?.forEach { call ->
            runCatching { call.cancel() }
        }
    }

    fun prioritizeActiveReaderPage(galleryId: Int, zeroBasedPageIndex: Int) {
        if (galleryId <= 0 || zeroBasedPageIndex < 0) return
        readerDemandZeroBasedPage.computeIfAbsent(galleryId) { AtomicInteger(-1) }
            .set(zeroBasedPageIndex)
    }

    fun clearActiveReaderPagePriority(galleryId: Int) {
        if (galleryId <= 0) return
        readerDemandZeroBasedPage.remove(galleryId)
    }

    private fun checkAvailableDiskSpaceBytes(targetDir: File): Long {
        val probeDir = generateSequence(targetDir) { it.parentFile }
            .firstOrNull { it.exists() }
            ?: appContext.filesDir
        val key = probeDir.absolutePath
        val now = SystemClock.elapsedRealtime()
        val cached = freeSpaceCache[key]
        if (cached != null && (now - cached.first) in 0L..FREE_SPACE_CACHE_TTL_MS) {
            return cached.second
        }
        val available = try {
            StatFs(key).availableBytes
        } catch (_: Throwable) {
            Long.MAX_VALUE
        }
        if (available != Long.MAX_VALUE) {
            if (freeSpaceCache.size > 32) {
                freeSpaceCache.clear()
            }
            freeSpaceCache[key] = now to available
        }
        return available
    }

    private fun hasMinimumFreeStorage(targetDir: File): Boolean {
        return checkAvailableDiskSpaceBytes(targetDir) >= MIN_FREE_SPACE_BYTES
    }

    private suspend fun awaitHostCooldown(url: String) {
        val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return
        val slot = hostCooldownUntilElapsedMs[host] ?: return
        while (true) {
            val until = slot.get()
            val now = SystemClock.elapsedRealtime()
            val rem = until - now
            if (rem <= 0L) break
            delay(rem.coerceAtMost(1_500L))
        }
    }

    private fun registerHostCooldown(url: String, retryAfterHeader: String?, attempt: Int) {
        val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return
        val parsedSec = retryAfterHeader?.trim()?.toLongOrNull()
        val waitMs = if (parsedSec != null && parsedSec > 0L) {
            (parsedSec * 1000L).coerceIn(1_500L, 60_000L)
        } else {
            (3_000L * (attempt + 1)).coerceIn(3_000L, 30_000L)
        }
        val target = SystemClock.elapsedRealtime() + waitMs
        val slot = hostCooldownUntilElapsedMs.computeIfAbsent(host) { AtomicLong(0L) }
        while (true) {
            val prev = slot.get()
            if (target <= prev || slot.compareAndSet(prev, target)) break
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
            for ((detail, rangeStart, rangeEnd) in pending) {
                if (detail.id <= 0 || canceledIds.contains(detail.id)) continue
                val existingNow = _downloads.value[detail.id]
                if (existingNow != null &&
                    (existingNow.status == DownloadStatus.DOWNLOADING || existingNow.status == DownloadStatus.NOT_STARTED)
                ) {
                    continue
                }
                cachedDetails.putIfAbsent(detail.id, detail)
                val folder = storageTree.findGalleryFolder(
                    detail.id,
                    UrlUtils.sanitizeFolderName(detail.displayTitle(settingsStore.current.titleType), detail.id)
                )
                val existingPages = scanner.countOnDiskPages(folder)
                val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
                restored[detail.id] = ActiveDownloadState(
                    galleryId = detail.id,
                    title = detail.displayTitle(settingsStore.current.titleType),
                    thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
                    status = initialStatus,
                    downloadedPages = existingPages,
                    totalPages = total,
                    rangeStart = rangeStart,
                    rangeEnd = rangeEnd,
                    queueOrder = queueOrderSeq.getAndIncrement()
                )
            }
            if (restored.isEmpty()) {
                initialRestoreCompleted = true
                return
            }
            var addedIds: List<Int> = emptyList()
            _downloads.update { current ->
                val addedNow = ArrayList<Int>(restored.size)
                val merged = LinkedHashMap<Int, ActiveDownloadState>(current.size + restored.size)
                for ((gid, restoredState) in restored) {
                    if (canceledIds.contains(gid)) continue
                    val live = current[gid]
                    if (live != null) {
                        continue
                    }
                    addedNow.add(gid)
                    merged[gid] = restoredState
                }
                merged.putAll(current)
                addedIds = addedNow
                merged
            }
            for (gid in addedIds) {
                val liveNow = _downloads.value[gid]
                if (liveNow != null && liveNow.status == DownloadStatus.PAUSED) {
                    pausedIds.add(gid)
                }
            }
            initialRestoreCompleted = true
        }
    }

    fun getCachedDetail(galleryId: Int): GalleryDetail? = cachedDetails[galleryId]

    fun enqueue(detail: GalleryDetail, rangeStart: Int = -1, rangeEnd: Int = -1) {
        val id = detail.id
        if (id <= 0) return
        val existing = _downloads.value[id]
        if (existing != null && (existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.NOT_STARTED)) {
            return
        }
        canceledIds.remove(id)
        pausedIds.remove(id)
        bumpRunGeneration(id)
        cachedDetails[id] = detail
        val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
        val initial = ActiveDownloadState(
            galleryId = id,
            title = detail.displayTitle(settingsStore.current.titleType),
            thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
            status = DownloadStatus.NOT_STARTED,
            downloadedPages = existing?.downloadedPages ?: 0,
            totalPages = total,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            queueOrder = existing?.queueOrder?.takeIf { it > 0L } ?: queueOrderSeq.getAndIncrement(),
            errorMessage = null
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
        canceledIds.remove(galleryId)
        pausedIds.remove(galleryId)
        val myGen = bumpRunGeneration(galleryId)
        resolvingIds.add(galleryId)
        val assignedOrder = existing?.queueOrder?.takeIf { it > 0L } ?: queueOrderSeq.getAndIncrement()
        _downloads.update {
            it + (galleryId to ActiveDownloadState(
                galleryId = galleryId,
                title = title,
                thumbnailUrl = thumbnailUrl,
                status = DownloadStatus.NOT_STARTED,
                downloadedPages = existing?.downloadedPages ?: 0,
                totalPages = existing?.totalPages ?: 0,
                queueOrder = assignedOrder,
                errorMessage = null
            ))
        }
        scope.launch {
            try {
                val detail = cachedDetails[galleryId]?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) }
                    ?: database.getGalleryById(galleryId)?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) }
                    ?: api.fetchGalleryDetail(galleryId)
                if (canceledIds.contains(galleryId) || currentRunGeneration(galleryId) != myGen) return@launch
                cachedDetails[galleryId] = detail
                database.addPendingDownload(detail, -1, -1)
                if (canceledIds.contains(galleryId) || currentRunGeneration(galleryId) != myGen) {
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
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (canceledIds.contains(galleryId) || currentRunGeneration(galleryId) != myGen) return@launch
                MetaLog.w("Failed queuing gallery $galleryId", err)
                val friendly = NhentaiApi.friendlyErrorMessage(err, "Could not fetch gallery metadata")
                pausedIds.add(galleryId)
                _downloads.update { current ->
                    val prev = current[galleryId] ?: return@update current
                    current + (galleryId to prev.copy(
                        status = DownloadStatus.PAUSED,
                        errorMessage = friendly
                    ))
                }
            } finally {
                resolvingIds.remove(galleryId)
                if (!canceledIds.contains(galleryId) && !pausedIds.contains(galleryId) && currentRunGeneration(galleryId) == myGen) {
                    scheduleWorker()
                }
            }
        }
    }

    suspend fun enqueueBatchLazyByIds(
        items: List<Triple<Int, String, String>>
    ): Int = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext 0
        var added = 0
        val additions = LinkedHashMap<Int, ActiveDownloadState>()
        val dbStubs = ArrayList<Pair<Int, String>>(items.size)
        val cur = _downloads.value
        for ((galleryId, rawTitle, rawThumb) in items) {
            if (galleryId <= 0) continue
            if (localLibraryIndex?.getRecord(galleryId)?.isComplete == true) continue
            val existing = cur[galleryId]
            if (existing != null && (existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.NOT_STARTED)) {
                continue
            }
            canceledIds.remove(galleryId)
            pausedIds.remove(galleryId)
            val cleanTitle = rawTitle.ifBlank { "Gallery #$galleryId" }
            additions[galleryId] = ActiveDownloadState(
                galleryId = galleryId,
                title = cleanTitle,
                thumbnailUrl = rawThumb,
                status = DownloadStatus.NOT_STARTED,
                downloadedPages = existing?.downloadedPages ?: 0,
                totalPages = existing?.totalPages ?: 0,
                queueOrder = queueOrderSeq.getAndIncrement(),
                errorMessage = null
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
        val nextTopOrder = priorityHeadSeq.getAndDecrement()
        var shouldSchedule = false
        _downloads.update { map ->
            val cur = map[galleryId] ?: return@update map
            val nextStatus = if (cur.status == DownloadStatus.PAUSED) {
                pausedIds.remove(galleryId)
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
        freeSpaceCache.clear()
        pausedIds.remove(galleryId)
        canceledIds.remove(galleryId)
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
        var shouldCancelCalls = false
        _downloads.update { map ->
            val current = map[galleryId] ?: return@update map
            if (current.status == DownloadStatus.PAUSED) {
                pausedIds.remove(galleryId)
                bumpRunGeneration(galleryId)
                shouldSchedule = true
                map + (galleryId to current.copy(
                    status = DownloadStatus.NOT_STARTED,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = null
                ))
            } else if (current.status == DownloadStatus.DOWNLOADING || current.status == DownloadStatus.NOT_STARTED) {
                pausedIds.add(galleryId)
                shouldCancelCalls = true
                map + (galleryId to current.copy(
                    status = DownloadStatus.PAUSED,
                    bytesPerSecond = 0L,
                    etaSeconds = -1
                ))
            } else {
                map
            }
        }
        if (shouldCancelCalls) cancelActiveCallsFor(galleryId)
        if (shouldSchedule) scheduleWorker()
    }

    fun pauseAll() {
        val pausedNow = ArrayList<Int>()
        _downloads.update { map ->
            map.mapValues { (id, state) ->
                if (state.status == DownloadStatus.DOWNLOADING || state.status == DownloadStatus.NOT_STARTED) {
                    pausedIds.add(id)
                    pausedNow.add(id)
                    state.copy(status = DownloadStatus.PAUSED, bytesPerSecond = 0L, etaSeconds = -1)
                } else {
                    state
                }
            }
        }
        for (id in pausedNow) cancelActiveCallsFor(id)
    }

    fun resumeAll() {
        var anyResumed = false
        _downloads.update { map ->
            map.mapValues { (id, state) ->
                if (state.status == DownloadStatus.PAUSED) {
                    pausedIds.remove(id)
                    bumpRunGeneration(id)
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
        canceledIds.add(galleryId)
        pausedIds.remove(galleryId)
        resolvingIds.remove(galleryId)
        bumpRunGeneration(galleryId)
        cachedDetails.remove(galleryId)
        readerDemandZeroBasedPage.remove(galleryId)
        cancelActiveCallsFor(galleryId)
        _downloads.update { it - galleryId }
        scope.launch {
            if (!canceledIds.contains(galleryId)) return@launch
            runSuspendCatching { database.removePendingDownload(galleryId) }
            if (!canceledIds.contains(galleryId)) return@launch
            runCatching { cleanupCanceledArtifacts(galleryId) }
        }
    }

    private fun deleteFolderIfNoImagePages(folder: File) {
        if (!folder.isDirectory) return
        val children = try {
            folder.listFiles()
        } catch (_: SecurityException) {
            null
        } ?: return
        val hasAnyImageOrSubdir = children.any { f ->
            f.isDirectory || (f.isFile && LocalLibraryScanner.parsePageNumber(f.name) > 0 && f.length() > 0L)
        }
        if (!hasAnyImageOrSubdir) {
            val parent = folder.parentFile
            if (runCatching { folder.deleteRecursively() }.getOrDefault(false)) {
                scanner.invalidateCache(folder.absolutePath)
                if (parent != null) {
                    storageTree.invalidateDirectoryCache(parent)
                }
            }
        }
    }

    private fun cleanupCanceledArtifacts(galleryId: Int) {
        if (galleryId <= 0) return
        val dlDir = storageTree.downloadFolder
        if (dlDir.isDirectory) {
            val stagingDir = File(dlDir, ".staging_$galleryId")
            if (stagingDir.exists()) {
                runCatching { stagingDir.deleteRecursively() }
            }
            val token = "[$galleryId]"
            dlDir.listFiles()?.forEach { f ->
                if (f.isFile &&
                    (f.name.endsWith(".part", ignoreCase = true) || f.name.endsWith(".part.meta", ignoreCase = true)) &&
                    f.name.contains(token)
                ) {
                    runCatching { f.delete() }
                }
            }
        }
        val existingFolder = storageTree.findGalleryFolder(galleryId, null)
        if (existingFolder != null && existingFolder.isDirectory) {
            existingFolder.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".part", ignoreCase = true)) {
                    runCatching { f.delete() }
                }
            }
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

    private fun enqueueRepairTarget(detail: GalleryDetail, expectedTotal: Int) {
        val id = detail.id
        if (id <= 0) return
        if (hasCompleteRemotePageUrls(detail, expectedTotal)) {
            enqueue(detail)
        } else {
            cachedDetails.remove(id)
            enqueueById(
                galleryId = id,
                title = detail.displayTitle(settingsStore.current.titleType),
                thumbnailUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl }
            )
        }
    }

    suspend fun inspectMissingOrCorruptPages(
        detail: GalleryDetail,
        localPathOverride: String? = null
    ): PartialDownloadDiagnostic = withContext(Dispatchers.IO) {
        val id = detail.id
        val recordExpected = if (id > 0) localLibraryIndex?.getRecord(id)?.expectedTotalPages ?: 0 else 0
        val expectedTotal = maxOf(detail.pages.size, detail.pageCount, recordExpected)
        if (expectedTotal <= 0) {
            return@withContext PartialDownloadDiagnostic(
                expectedTotal = 0,
                intactCount = 0,
                missingOrCorruptPages = emptyList(),
                corruptCount = 0,
                hasLocalFolder = false
            )
        }
        val folder = localPathOverride?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isDirectory }
            ?: (if (id > 0) localLibraryIndex?.getRecord(id)?.directory?.takeIf { it.isDirectory } else null)
            ?: (if (id > 0) storageTree.findGalleryFolder(id, detail.displayTitle(settingsStore.current.titleType)) else null)
        if (folder == null || !folder.isDirectory || !folder.exists()) {
            return@withContext PartialDownloadDiagnostic(
                expectedTotal = expectedTotal,
                intactCount = 0,
                missingOrCorruptPages = emptyList(),
                corruptCount = 0,
                hasLocalFolder = false
            )
        }
        val children = try {
            folder.listFiles()
        } catch (_: SecurityException) {
            null
        }
        if (children.isNullOrEmpty()) {
            return@withContext PartialDownloadDiagnostic(
                expectedTotal = expectedTotal,
                intactCount = 0,
                missingOrCorruptPages = emptyList(),
                corruptCount = 0,
                hasLocalFolder = false
            )
        }
        val validPageNums = HashSet<Int>(children.size)
        var corruptCount = 0
        var sawMediaEntry = false
        for (f in children) {
            if (!f.isFile || f.name == ".nomedia") continue
            if (f.name.endsWith(".part", ignoreCase = true)) {
                sawMediaEntry = true
                continue
            }
            val pageNum = LocalLibraryScanner.parsePageNumber(f.name)
            if (pageNum !in 1..expectedTotal) continue
            sawMediaEntry = true
            val ext = f.extension.lowercase(Locale.ROOT)
            if (f.length() > 32L && verifyImageFile(f, ext)) {
                validPageNums.add(pageNum)
            } else {
                corruptCount++
            }
        }
        if (!sawMediaEntry && validPageNums.isEmpty()) {
            return@withContext PartialDownloadDiagnostic(
                expectedTotal = expectedTotal,
                intactCount = 0,
                missingOrCorruptPages = emptyList(),
                corruptCount = 0,
                hasLocalFolder = false
            )
        }
        val missing = ArrayList<Int>((expectedTotal - validPageNums.size).coerceAtLeast(0))
        for (p in 1..expectedTotal) {
            if (p !in validPageNums) {
                missing.add(p)
            }
        }
        PartialDownloadDiagnostic(
            expectedTotal = expectedTotal,
            intactCount = validPageNums.size,
            missingOrCorruptPages = missing,
            corruptCount = corruptCount,
            hasLocalFolder = true
        )
    }

    suspend fun verifyAndRepairLocalGallery(
        detail: GalleryDetail,
        localPathOverride: String? = null
    ): GalleryVerifyRepairResult = withContext(Dispatchers.IO) {
        val id = detail.id
        val recordExpected = if (id > 0) localLibraryIndex?.getRecord(id)?.expectedTotalPages ?: 0 else 0
        val expectedTotal = maxOf(detail.pages.size, detail.pageCount, recordExpected)
        val activeState = if (id > 0) _downloads.value[id] else null
        if (activeState != null &&
            (activeState.status == DownloadStatus.DOWNLOADING || activeState.status == DownloadStatus.NOT_STARTED)
        ) {
            return@withContext GalleryVerifyRepairResult(
                verifiedIntactPages = activeState.downloadedPages,
                expectedTotalPages = expectedTotal.coerceAtLeast(activeState.totalPages),
                corruptDeletedCount = 0,
                missingCount = (expectedTotal - activeState.downloadedPages).coerceAtLeast(0),
                repairQueued = false,
                message = "Download is active — pause it before verifying"
            )
        }
        val containerFile = localPathOverride?.takeIf { it.isNotBlank() }?.let(::File)
            ?: (if (id > 0) localLibraryIndex?.getRecord(id)?.directory else null)
            ?: (if (id > 0) storageTree.findGalleryContainer(id, detail.displayTitle(settingsStore.current.titleType)) else null)

        if (containerFile != null && containerFile.isFile) {
            val archiveOk = verifyArchiveHasImages(
                file = containerFile,
                expectedMinPages = expectedTotal.coerceAtLeast(1)
            )
            return@withContext if (archiveOk) {
                GalleryVerifyRepairResult(
                    verifiedIntactPages = expectedTotal,
                    expectedTotalPages = expectedTotal,
                    corruptDeletedCount = 0,
                    missingCount = 0,
                    repairQueued = false,
                    message = "Verified archive ${containerFile.name} intact"
                )
            } else {
                ArchiveDocumentEngine.closeSessionsSync(containerFile.absolutePath)
                try {
                    containerFile.delete()
                } catch (_: SecurityException) {
                }
                scanner.invalidateCache(containerFile.absolutePath)
                storageTree.invalidateDirectoryCache(containerFile.parentFile)
                localLibraryIndex?.onGalleryDeleted(id, containerFile.absolutePath)
                if (id > 0 && expectedTotal > 0) {
                    enqueueRepairTarget(detail, expectedTotal)
                    GalleryVerifyRepairResult(
                        verifiedIntactPages = 0,
                        expectedTotalPages = expectedTotal,
                        corruptDeletedCount = 1,
                        missingCount = expectedTotal,
                        missingPages = (1..expectedTotal).toList(),
                        repairQueued = true,
                        message = "Corrupted archive removed · Re-downloading $expectedTotal pages"
                    )
                } else {
                    GalleryVerifyRepairResult(
                        verifiedIntactPages = 0,
                        expectedTotalPages = expectedTotal,
                        corruptDeletedCount = 1,
                        missingCount = expectedTotal,
                        repairQueued = false,
                        message = "Archive ${containerFile.name} is corrupted"
                    )
                }
            }
        }

        val folder = containerFile?.takeIf { it.isDirectory }
        if (folder == null || !folder.exists()) {
            return@withContext if (id > 0 && expectedTotal > 0) {
                enqueueRepairTarget(detail, expectedTotal)
                GalleryVerifyRepairResult(
                    verifiedIntactPages = 0,
                    expectedTotalPages = expectedTotal,
                    corruptDeletedCount = 0,
                    missingCount = expectedTotal,
                    missingPages = (1..expectedTotal).toList(),
                    repairQueued = true,
                    message = "Folder missing · Queued full download ($expectedTotal pages)"
                )
            } else {
                GalleryVerifyRepairResult(
                    verifiedIntactPages = 0,
                    expectedTotalPages = expectedTotal,
                    corruptDeletedCount = 0,
                    missingCount = expectedTotal,
                    repairQueued = false,
                    message = "No local files found to verify"
                )
            }
        }

        val filesByPageNumber = HashMap<Int, File>()
        var corruptDeleted = 0
        val children = try {
            folder.listFiles()
        } catch (_: SecurityException) {
            null
        }
        children?.forEach { f ->
            if (!f.isFile || f.name == ".nomedia") return@forEach
            if (f.name.endsWith(".part", ignoreCase = true)) {
                try {
                    f.delete()
                } catch (_: SecurityException) {
                }
                return@forEach
            }
            val pageNum = LocalLibraryScanner.parsePageNumber(f.name)
            if (pageNum <= 0) return@forEach
            val ext = f.extension.lowercase(Locale.ROOT)
            if (f.length() > 32L && verifyImageFile(f, ext)) {
                filesByPageNumber[pageNum] = f
            } else {
                try {
                    f.delete()
                } catch (_: SecurityException) {
                }
                corruptDeleted++
            }
        }

        val missingPages = ArrayList<Int>()
        for (p in 1..expectedTotal) {
            if (!filesByPageNumber.containsKey(p)) {
                missingPages.add(p)
            }
        }
        val intactCount = filesByPageNumber.size
        val missingCount = missingPages.size
        if (corruptDeleted > 0) {
            scanner.invalidateCache(folder.absolutePath)
            storageTree.invalidateDirectoryCache(folder.parentFile)
            if (intactCount > 0 && id > 0) {
                localLibraryIndex?.onGalleryDownloadCompleted(id, folder)
            } else {
                localLibraryIndex?.onGalleryDeleted(id, folder.absolutePath)
            }
        }

        if ((corruptDeleted > 0 || missingCount > 0) && id > 0 && expectedTotal > 0) {
            enqueueRepairTarget(detail, expectedTotal)
            val summary = formatMissingPagesSummary(missingPages, maxListed = 6)
            val msg = buildString {
                if (corruptDeleted > 0) append("Removed $corruptDeleted damaged · ")
                if (summary.isNotEmpty()) {
                    append("Queued repair (${summary.lowercase(Locale.ROOT)})")
                } else {
                    append("Repairing ${missingCount.coerceAtLeast(corruptDeleted)} missing page(s)")
                }
            }
            GalleryVerifyRepairResult(
                verifiedIntactPages = intactCount,
                expectedTotalPages = expectedTotal,
                corruptDeletedCount = corruptDeleted,
                missingCount = missingCount,
                missingPages = missingPages,
                repairQueued = true,
                message = msg
            )
        } else {
            GalleryVerifyRepairResult(
                verifiedIntactPages = intactCount,
                expectedTotalPages = expectedTotal,
                corruptDeletedCount = corruptDeleted,
                missingCount = missingCount,
                missingPages = missingPages,
                repairQueued = false,
                message = "Verified all $intactCount page(s) intact"
            )
        }
    }

    fun scheduleWorker() {
        recheckRequested.set(true)
        val req = OneTimeWorkRequestBuilder<MetaDownloadWorker>().build()
        runCatching {
            WorkManager.getInstance(appContext)
                .enqueueUniqueWork("meta_gallery_downloads", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }

    suspend fun processQueueInWorker(onForegroundProgress: ((String, String, Int, Int) -> Unit)? = null) {
        while (true) {
            workerMutex.withLock {
                while (true) {
                    recheckRequested.set(false)
                    val nextEntry = _downloads.value.values
                        .filter {
                            it.status == DownloadStatus.NOT_STARTED &&
                                !pausedIds.contains(it.galleryId) &&
                                !canceledIds.contains(it.galleryId) &&
                                !resolvingIds.contains(it.galleryId)
                        }
                        .minByOrNull { it.queueOrder }
                        ?: break
                    runSingleGalleryDownload(nextEntry, onForegroundProgress)
                }
            }
            if (recheckRequested.compareAndSet(true, false)) {
                continue
            }
            val hasMoreReady = _downloads.value.values.any {
                it.status == DownloadStatus.NOT_STARTED &&
                    !pausedIds.contains(it.galleryId) &&
                    !canceledIds.contains(it.galleryId) &&
                    !resolvingIds.contains(it.galleryId)
            }
            if (!hasMoreReady) {
                break
            }
        }
    }

    private suspend fun runSingleGalleryDownload(
        entry: ActiveDownloadState,
        onForegroundProgress: ((String, String, Int, Int) -> Unit)?
    ) {
        rootManager?.beginProtectedSession()
        try {
            runSingleGalleryDownloadBody(entry, onForegroundProgress)
        } finally {
            rootManager?.endProtectedSession()
        }
    }

    private suspend fun runSingleGalleryDownloadBody(
        entry: ActiveDownloadState,
        onForegroundProgress: ((String, String, Int, Int) -> Unit)?
    ) {
        val id = entry.galleryId
        val myGen = currentRunGeneration(id)
        if (canceledIds.contains(id)) return
        val detail = cachedDetails[id]?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) } ?: try {
            val resolved = database.getGalleryById(id)?.takeIf { hasCompleteRemotePageUrls(it, it.pageCount) }
                ?: api.fetchGalleryDetail(id)
            if (canceledIds.contains(id)) return
            runSuspendCatching { database.addPendingDownload(resolved, entry.rangeStart, entry.rangeEnd) }
            resolved
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            val friendly = NhentaiApi.friendlyErrorMessage(err, "Could not fetch gallery #$id")
            pausedIds.add(id)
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
        if (canceledIds.contains(id)) return
        cachedDetails[id] = detail

        storageTree.ensureDirectories()
        if (!hasMinimumFreeStorage(storageTree.downloadFolder)) {
            pausedIds.add(id)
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
            totalPages = detail.pages.size,
            rangeStart = entry.rangeStart,
            rangeEnd = entry.rangeEnd,
            maxPageIdx = maxPageIdx
        )
        val targetPages = if (detail.pages.isEmpty()) emptyList() else detail.pages.subList(startIdx, endIdx + 1)
        val totalCount = targetPages.size
        if (totalCount == 0) {
            cachedDetails.remove(id)
            runSuspendCatching { database.removePendingDownload(id) }
            _downloads.update { it - id }
            return
        }

        val existingFolder = storageTree.findGalleryFolder(id, title)
            ?.takeIf { it.isDirectory && it.exists() }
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
                format = dlFormat,
                onForegroundProgress = onForegroundProgress
            )
            return
        }

        val folder = existingFolder ?: storageTree.allocateDownloadFolder(sanitized, id)
        scanner.writeNomediaMetadata(folder, detail)

        val notifId = notifications.nextId()
        val doneCounter = AtomicInteger(0)
        val existingByPageNum = HashMap<Int, File>()
        folder.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val parsedNum = LocalLibraryScanner.parsePageNumber(f.name)
            if (parsedNum > 0) {
                val prev = existingByPageNum[parsedNum]
                if (prev == null || f.length() > prev.length()) {
                    existingByPageNum[parsedNum] = f
                }
            }
        }
        val pendingPages = ArrayList<Page>(totalCount)
        for (page in targetPages) {
            val pageNum = page.index + 1
            val existingFile = existingByPageNum[pageNum]
            if (existingFile != null && existingFile.length() > 32L &&
                verifyImageFile(existingFile, existingFile.extension.lowercase(Locale.ROOT))
            ) {
                doneCounter.incrementAndGet()
            } else {
                if (existingFile != null && existingFile.length() > 0L) {
                    runCatching { existingFile.delete() }
                }
                pendingPages.add(page)
            }
        }

        val startedAtMs = SystemClock.elapsedRealtime()
        val initialDone = doneCounter.get()
        val bytesDownloadedThisRun = AtomicLong(0L)
        val lastPublishMs = AtomicLong(0L)
        val lastErrorRef = AtomicReference<String?>(null)

        fun publishProgress(force: Boolean = false) {
            val done = doneCounter.get()
            val now = SystemClock.elapsedRealtime()
            if (!force && done < totalCount) {
                val prev = lastPublishMs.get()
                if (now - prev < PROGRESS_THROTTLE_MS || !lastPublishMs.compareAndSet(prev, now)) {
                    return
                }
            } else {
                lastPublishMs.set(now)
            }
            val elapsedMs = (now - startedAtMs).coerceAtLeast(1L)
            val totalBytes = bytesDownloadedThisRun.get()
            val bps = if (elapsedMs >= 400L && totalBytes > 0L) {
                (totalBytes * 1000L) / elapsedMs
            } else {
                0L
            }
            val newlyDonePages = (done - initialDone).coerceAtLeast(0)
            val remainingPages = (totalCount - done).coerceAtLeast(0)
            val etaSec = if (newlyDonePages >= 1 && remainingPages > 0 && elapsedMs >= 600L) {
                val msPerPage = elapsedMs.toDouble() / newlyDonePages.toDouble()
                ((msPerPage * remainingPages.toDouble()) / 1000.0).toInt().coerceIn(1, 86_400)
            } else {
                -1
            }

            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                if (pausedIds.contains(id) || canceledIds.contains(id)) {
                    map
                } else {
                    map + (id to cur.copy(
                        title = title,
                        status = DownloadStatus.DOWNLOADING,
                        downloadedPages = maxOf(cur.downloadedPages, done),
                        totalPages = totalCount,
                        bytesPerSecond = bps,
                        etaSeconds = etaSec,
                        errorMessage = null
                    ))
                }
            }
            val disguise = settingsStore.current.isCalculatorDisguiseActive
            val speedSuffix = if (bps > 0L) " · ${FormattingUtils.formatByteSize(bps)}/s" else ""
            val contentLine = if (disguise) "Processing files ($done / $totalCount)..." else "$done / $totalCount$speedSuffix"
            val notifTitle = if (disguise) "Updating data..." else title
            onForegroundProgress?.invoke(notifTitle, contentLine, done, totalCount)
            val n = NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_meta_download)
                .setContentTitle(notifTitle)
                .setContentText(contentLine)
                .setProgress(totalCount, done, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .apply {
                    if (disguise) setVisibility(NotificationCompat.VISIBILITY_SECRET)
                }
                .build()
            notifications.notifySafe(notifId, n)
        }

        val anyFailed = AtomicBoolean(false)
        try {
            publishProgress(force = true)

            if (pendingPages.isNotEmpty()) {
                val queueLock = Any()
                val remainingQueue = ArrayDeque<Page>(pendingPages)
                val workers = DownloadConcurrencyPolicy.resolveWorkerCount(pendingPages.size)

                fun pollNextPage(): Page? = synchronized(queueLock) {
                    if (remainingQueue.isEmpty()) return null
                    val demandIdx = readerDemandZeroBasedPage[id]?.get() ?: -1
                    if (demandIdx >= 0) {
                        val windowEnd = demandIdx + 5
                        val prioIdx = remainingQueue.indexOfFirst { p -> p.index in demandIdx..windowEnd }
                        if (prioIdx >= 0) {
                            return remainingQueue.removeAt(prioIdx)
                        }
                    }
                    remainingQueue.removeFirst()
                }

                coroutineScope {
                    val jobs = ArrayList<Job>(workers)
                    repeat(workers) {
                        jobs.add(
                            launch(Dispatchers.IO) {
                                while (true) {
                                    if (pausedIds.contains(id) || canceledIds.contains(id)) break
                                    if (!hasMinimumFreeStorage(folder)) {
                                        lastErrorRef.set(LOW_STORAGE_ERROR_MESSAGE)
                                        pausedIds.add(id)
                                        anyFailed.set(true)
                                        cancelActiveCallsFor(id)
                                        break
                                    }
                                    val pageItem = pollNextPage() ?: break
                                    when (val outcome = downloadSinglePage(folder, pageItem, id) { delta ->
                                        bytesDownloadedThisRun.addAndGet(delta)
                                    }) {
                                        is PageOutcome.Saved -> {
                                            localLibraryIndex?.onPageDownloaded(
                                                galleryId = id,
                                                folder = folder,
                                                pageNumberOneBased = pageItem.index + 1,
                                                pageFile = outcome.file,
                                                expectedTotalPages = detail.pageCount
                                            )
                                            val done = doneCounter.incrementAndGet()
                                            publishProgress(force = done >= totalCount)
                                        }
                                        is PageOutcome.Failed -> {
                                            if (!pausedIds.contains(id) && !canceledIds.contains(id)) {
                                                anyFailed.set(true)
                                                lastErrorRef.compareAndSet(null, outcome.reason)
                                                if (outcome.fatalUpstreamMissing) {
                                                    pausedIds.add(id)
                                                    cancelActiveCallsFor(id)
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
        } catch (ce: CancellationException) {
            cancelActiveCallsFor(id)
            if (!canceledIds.contains(id)) {
                pausedIds.add(id)
                _downloads.update { map ->
                    val cur = map[id] ?: return@update map
                    map + (id to cur.copy(
                        status = DownloadStatus.PAUSED,
                        downloadedPages = maxOf(cur.downloadedPages, doneCounter.get()),
                        totalPages = totalCount,
                        bytesPerSecond = 0L,
                        etaSeconds = -1
                    ))
                }
            }
            throw ce
        } finally {
            activeCalls.remove(id)
            notifications.cancel(notifId)
        }

        if (canceledIds.contains(id)) {
            folder.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".part", ignoreCase = true)) {
                    runCatching { f.delete() }
                }
            }
            deleteFolderIfNoImagePages(folder)
            cachedDetails.remove(id)
            runSuspendCatching { database.removePendingDownload(id) }
            _downloads.update { it - id }
            return
        }
        if (currentRunGeneration(id) != myGen) {
            return
        }
        if (pausedIds.contains(id) || anyFailed.get() || doneCounter.get() < totalCount) {
            pausedIds.add(id)
            val surfacedErr = lastErrorRef.get() ?: if (anyFailed.get()) {
                "Download interrupted (${doneCounter.get()}/$totalCount saved). Tap Retry to resume."
            } else {
                null
            }
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedPages = doneCounter.get(),
                    totalPages = totalCount,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = surfacedErr
                ))
            }
            return
        }

        cachedDetails.remove(id)
        readerDemandZeroBasedPage.remove(id)
        scanner.invalidateCache(folder.absolutePath)
        storageTree.invalidateDirectoryCache(folder.parentFile)
        localLibraryIndex?.onGalleryDownloadCompleted(id, folder)
        runSuspendCatching { database.removePendingDownload(id) }
        _downloads.update { it - id }
        _completedLibraryVersion.update { it + 1 }
        val disguiseDone = settingsStore.current.isCalculatorDisguiseActive
        val lockRedacted = settingsStore.current.hasCredentialsLock
        val doneNotif = NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle(if (disguiseDone) "Updating data..." else title)
            .setContentText(if (disguiseDone) "Data sync complete" else "Download complete ($totalCount pages)")
            .setAutoCancel(true)
            .apply {
                if (disguiseDone) {
                    setVisibility(NotificationCompat.VISIBILITY_SECRET)
                } else if (lockRedacted) {
                    setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    setPublicVersion(
                        NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
                            .setSmallIcon(R.drawable.ic_check)
                            .setContentTitle("Meta")
                            .setContentText("Download complete")
                            .build()
                    )
                }
            }
            .build()
        notifications.notifySafe(notifications.nextId(), doneNotif)
    }

    private suspend fun runArchiveGalleryDownload(
        id: Int,
        detail: GalleryDetail,
        title: String,
        titleType: com.kana.meta.core.model.TitleType,
        sanitized: String,
        targetPages: List<Page>,
        isFullGallery: Boolean,
        format: GalleryDownloadFormat,
        onForegroundProgress: ((String, String, Int, Int) -> Unit)?
    ) {
        val ext = format.extension ?: "cbz"
        storageTree.ensureDirectories()
        val downloadDir = storageTree.downloadFolder
        if (!hasMinimumFreeStorage(downloadDir)) {
            pausedIds.add(id)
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

        val finalArchiveFile = File(downloadDir, "$sanitized [$id].$ext")
        val myArchiveGen = currentRunGeneration(id)
        val streamPartFile = File(downloadDir, "${finalArchiveFile.name}.part")
        val streamPartMetaFile = File(downloadDir, "${streamPartFile.name}.meta")
        val stagingDir = File(downloadDir, ".staging_$id")
        val totalCount = targetPages.size
        val notifId = notifications.nextId()
        val startedAtMs = SystemClock.elapsedRealtime()
        val bytesDownloadedThisRun = AtomicLong(0L)
        val lastPublishMs = AtomicLong(0L)
        val lastErrorRef = AtomicReference<String?>(null)
        val lastReportedDone = AtomicInteger(0)

        fun publishArchiveProgress(doneUnits: Int, force: Boolean = false) {
            val clamped = doneUnits.coerceIn(0, totalCount)
            lastReportedDone.set(clamped)
            val now = SystemClock.elapsedRealtime()
            if (!force && clamped < totalCount) {
                val prev = lastPublishMs.get()
                if (now - prev < PROGRESS_THROTTLE_MS || !lastPublishMs.compareAndSet(prev, now)) {
                    return
                }
            } else {
                lastPublishMs.set(now)
            }
            val elapsedMs = (now - startedAtMs).coerceAtLeast(1L)
            val totalBytes = bytesDownloadedThisRun.get()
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
                if (pausedIds.contains(id) || canceledIds.contains(id)) {
                    map
                } else {
                    map + (id to cur.copy(
                        title = title,
                        status = DownloadStatus.DOWNLOADING,
                        downloadedPages = maxOf(cur.downloadedPages, clamped),
                        totalPages = totalCount,
                        bytesPerSecond = bps,
                        etaSeconds = etaSec,
                        errorMessage = null
                    ))
                }
            }
            val disguise = settingsStore.current.isCalculatorDisguiseActive
            val speedSuffix = if (bps > 0L) " · ${FormattingUtils.formatByteSize(bps)}/s" else ""
            val contentLine = if (disguise) {
                "Processing files ($clamped / $totalCount)..."
            } else {
                "$clamped / $totalCount (${ext.uppercase(Locale.ROOT)})$speedSuffix"
            }
            val notifTitle = if (disguise) "Updating data..." else title
            onForegroundProgress?.invoke(notifTitle, contentLine, clamped, totalCount)
            val n = NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_meta_download)
                .setContentTitle(notifTitle)
                .setContentText(contentLine)
                .setProgress(totalCount, clamped, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .apply {
                    if (disguise) setVisibility(NotificationCompat.VISIBILITY_SECRET)
                }
                .build()
            notifications.notifySafe(notifId, n)
        }

        try {
            publishArchiveProgress(0, force = true)

            var officialStreamSucceeded = false
            if (isFullGallery && !stagingDir.isDirectory && !pausedIds.contains(id) && !canceledIds.contains(id)) {
                val signedUrl = api.requestGalleryArchiveDownloadUrl(id, ext)
                if (!signedUrl.isNullOrBlank()) {
                    officialStreamSucceeded = streamOfficialArchiveToFile(
                        galleryId = id,
                        signedUrl = signedUrl,
                        partFile = streamPartFile,
                        finalFile = finalArchiveFile,
                        totalPages = totalCount,
                        lastErrorRef = lastErrorRef,
                        onBytesRead = { delta -> bytesDownloadedThisRun.addAndGet(delta) },
                        onProgressPages = { estPages -> publishArchiveProgress(estPages) }
                    )
                }
            }

            if (!officialStreamSucceeded && !pausedIds.contains(id) && !canceledIds.contains(id)) {
                stagingDir.mkdirs()
                val doneCounter = AtomicInteger(0)
                val existingFiles = HashMap<String, Long>()
                stagingDir.listFiles()?.forEach { f ->
                    if (f.isFile) existingFiles[f.name] = f.length()
                }
                val pendingPages = ArrayList<Page>(totalCount)
                for (page in targetPages) {
                    val pExt = SavedImageConfig.normalizeExtension(page.imageUrl)
                    val fileName = formatPageFileName(page.index + 1, pExt)
                    val existingLen = existingFiles[fileName] ?: 0L
                    if (existingLen > 32L && verifyImageFile(File(stagingDir, fileName), pExt)) {
                        doneCounter.incrementAndGet()
                    } else {
                        if (existingLen > 0L) runCatching { File(stagingDir, fileName).delete() }
                        pendingPages.add(page)
                    }
                }
                publishArchiveProgress(doneCounter.get(), force = true)

                val anyFailed = AtomicBoolean(false)
                if (pendingPages.isNotEmpty()) {
                    val workers = DownloadConcurrencyPolicy.resolveWorkerCount(pendingPages.size)
                    val cursor = AtomicInteger(0)
                    coroutineScope {
                        val jobs = ArrayList<Job>(workers)
                        repeat(workers) {
                            jobs.add(
                                launch(Dispatchers.IO) {
                                    while (true) {
                                        if (pausedIds.contains(id) || canceledIds.contains(id)) break
                                        if (!hasMinimumFreeStorage(stagingDir)) {
                                            lastErrorRef.set(LOW_STORAGE_ERROR_MESSAGE)
                                            pausedIds.add(id)
                                            anyFailed.set(true)
                                            cancelActiveCallsFor(id)
                                            break
                                        }
                                        val idx = cursor.getAndIncrement()
                                        if (idx >= pendingPages.size) break
                                        val pageItem = pendingPages[idx]
                                        when (val outcome = downloadSinglePage(stagingDir, pageItem, id) { delta ->
                                            bytesDownloadedThisRun.addAndGet(delta)
                                        }) {
                                            is PageOutcome.Saved -> {
                                                val done = doneCounter.incrementAndGet()
                                                publishArchiveProgress(done, force = done >= totalCount)
                                            }
                                            is PageOutcome.Failed -> {
                                                if (!pausedIds.contains(id) && !canceledIds.contains(id)) {
                                                    anyFailed.set(true)
                                                    lastErrorRef.compareAndSet(null, outcome.reason)
                                                    if (outcome.fatalUpstreamMissing) {
                                                        pausedIds.add(id)
                                                        cancelActiveCallsFor(id)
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

                if (canceledIds.contains(id)) {
                    runCatching { stagingDir.deleteRecursively() }
                    runCatching { streamPartFile.delete() }
                    runCatching { streamPartMetaFile.delete() }
                    cachedDetails.remove(id)
                    runSuspendCatching { database.removePendingDownload(id) }
                    _downloads.update { it - id }
                    return
                }

                if (currentRunGeneration(id) != myArchiveGen) {
                    return
                }
                if (pausedIds.contains(id) || anyFailed.get() || doneCounter.get() < totalCount) {
                    pausedIds.add(id)
                    val surfacedErr = lastErrorRef.get() ?: if (anyFailed.get()) {
                        "Archive download interrupted (${doneCounter.get()}/$totalCount staged). Tap Retry to resume."
                    } else null
                    _downloads.update { map ->
                        val cur = map[id] ?: return@update map
                        map + (id to cur.copy(
                            status = DownloadStatus.PAUSED,
                            downloadedPages = doneCounter.get(),
                            totalPages = totalCount,
                            bytesPerSecond = 0L,
                            etaSeconds = -1,
                            errorMessage = surfacedErr
                        ))
                    }
                    return
                }

                runCatching { streamPartMetaFile.delete() }
                val packedOk = packStagedFolderToStoredArchive(
                    stagingDir = stagingDir,
                    targetPages = targetPages,
                    detail = detail,
                    titleType = titleType,
                    partFile = streamPartFile,
                    finalFile = finalArchiveFile
                )
                runCatching { streamPartMetaFile.delete() }
                if (!packedOk) {
                    pausedIds.add(id)
                    _downloads.update { map ->
                        val cur = map[id] ?: return@update map
                        map + (id to cur.copy(
                            status = DownloadStatus.PAUSED,
                            downloadedPages = doneCounter.get(),
                            totalPages = totalCount,
                            bytesPerSecond = 0L,
                            etaSeconds = -1,
                            errorMessage = "Could not pack archive (check available disk space)"
                        ))
                    }
                    return
                }
                runCatching { stagingDir.deleteRecursively() }
            }
        } catch (ce: CancellationException) {
            cancelActiveCallsFor(id)
            if (!canceledIds.contains(id)) {
                pausedIds.add(id)
                _downloads.update { map ->
                    val cur = map[id] ?: return@update map
                    map + (id to cur.copy(
                        status = DownloadStatus.PAUSED,
                        downloadedPages = maxOf(cur.downloadedPages, lastReportedDone.get()),
                        totalPages = totalCount,
                        bytesPerSecond = 0L,
                        etaSeconds = -1
                    ))
                }
            }
            throw ce
        } finally {
            activeCalls.remove(id)
            notifications.cancel(notifId)
        }

        if (canceledIds.contains(id)) {
            runCatching { streamPartFile.delete() }
            runCatching { streamPartMetaFile.delete() }
            runCatching { stagingDir.deleteRecursively() }
            cachedDetails.remove(id)
            runSuspendCatching { database.removePendingDownload(id) }
            _downloads.update { it - id }
            return
        }
        if (currentRunGeneration(id) != myArchiveGen) {
            return
        }
        if (pausedIds.contains(id) || !finalArchiveFile.isFile) {
            pausedIds.add(id)
            val errMsg = lastErrorRef.get()
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    status = DownloadStatus.PAUSED,
                    bytesPerSecond = 0L,
                    etaSeconds = -1,
                    errorMessage = errMsg ?: cur.errorMessage
                ))
            }
            return
        }

        runSuspendCatching { database.upsertGallery(detail) }
        cachedDetails.remove(id)
        readerDemandZeroBasedPage.remove(id)
        scanner.invalidateCache(finalArchiveFile.absolutePath)
        storageTree.invalidateDirectoryCache(downloadDir)
        localLibraryIndex?.onGalleryDownloadCompleted(id, finalArchiveFile, detailOverride = detail)
        runSuspendCatching { database.removePendingDownload(id) }
        _downloads.update { it - id }
        _completedLibraryVersion.update { it + 1 }
        val disguiseArchiveDone = settingsStore.current.isCalculatorDisguiseActive
        val lockArchiveRedacted = settingsStore.current.hasCredentialsLock
        val doneNotif = NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle(if (disguiseArchiveDone) "Updating data..." else title)
            .setContentText(if (disguiseArchiveDone) "Data sync complete" else "${ext.uppercase(Locale.ROOT)} saved ($totalCount pages)")
            .setAutoCancel(true)
            .apply {
                if (disguiseArchiveDone) {
                    setVisibility(NotificationCompat.VISIBILITY_SECRET)
                } else if (lockArchiveRedacted) {
                    setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    setPublicVersion(
                        NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
                            .setSmallIcon(R.drawable.ic_check)
                            .setContentTitle("Meta")
                            .setContentText("Download complete")
                            .build()
                    )
                }
            }
            .build()
        notifications.notifySafe(notifications.nextId(), doneNotif)
    }

    private suspend fun streamOfficialArchiveToFile(
        galleryId: Int,
        signedUrl: String,
        partFile: File,
        finalFile: File,
        totalPages: Int,
        lastErrorRef: AtomicReference<String?>,
        onBytesRead: (Long) -> Unit,
        onProgressPages: (Int) -> Unit
    ): Boolean {
        val callSet = activeCalls.computeIfAbsent(galleryId) { ConcurrentHashMap.newKeySet() }
        val metaFile = File(partFile.parentFile, "${partFile.name}.meta")
        for (attempt in 0..1) {
            awaitHostCooldown(signedUrl)
            val existingOffset = if (partFile.isFile && partFile.length() > 0L) partFile.length() else 0L
            val savedValidator = if (existingOffset > 0L && metaFile.isFile) {
                runCatching { metaFile.readText(StandardCharsets.UTF_8).trim() }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val reqBuilder = Request.Builder().url(signedUrl).get()
            if (existingOffset > 0L) {
                reqBuilder.header("Range", "bytes=$existingOffset-")
                if (savedValidator != null) {
                    reqBuilder.header("If-Range", savedValidator)
                }
            }
            val call = imageClient.newCall(reqBuilder.build())
            callSet.add(call)
            var retryAfter416 = false
            var totalBytes = -1L
            var readBytes = 0L
            try {
                if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                    call.cancel()
                    return false
                }
                call.execute().use { resp ->
                    if (resp.code == 416) {
                        runCatching { partFile.delete() }
                        runCatching { metaFile.delete() }
                        if (attempt == 0 && existingOffset > 0L) {
                            retryAfter416 = true
                            return@use
                        }
                        return false
                    }
                    if (resp.code == 429 || resp.code == 503) {
                        registerHostCooldown(signedUrl, resp.header("Retry-After"), attempt)
                        return false
                    }
                    if (!resp.isSuccessful) return false
                    val contentRange = resp.header("Content-Range")?.trim().orEmpty()
                    val appendMode = resp.code == 206 && existingOffset > 0L &&
                        contentRange.startsWith("bytes $existingOffset-", ignoreCase = true)
                    if (resp.code == 206 && existingOffset > 0L && !appendMode) {
                        runCatching { partFile.delete() }
                        runCatching { metaFile.delete() }
                        return false
                    }
                    val strongEtag = resp.header("ETag")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() && !it.startsWith("W/", ignoreCase = true) }
                    val responseValidator = strongEtag
                        ?: resp.header("Last-Modified")?.trim()?.takeIf { it.isNotEmpty() }
                    if (!appendMode) {
                        if (responseValidator != null) {
                            runCatching { metaFile.writeText(responseValidator, StandardCharsets.UTF_8) }
                        } else {
                            runCatching { metaFile.delete() }
                        }
                    } else if (responseValidator != null && !metaFile.isFile) {
                        runCatching { metaFile.writeText(responseValidator, StandardCharsets.UTF_8) }
                    }
                    val baseBytes = if (appendMode) existingOffset else 0L
                    val bodyLen = resp.body.contentLength()
                    totalBytes = if (bodyLen > 0L) baseBytes + bodyLen else -1L
                    readBytes = baseBytes
                    val buf = ByteArray(IO_BUFFER_BYTES)
                    var chunksSinceSpaceCheck = 0
                    resp.body.byteStream().use { input ->
                        BufferedOutputStream(FileOutputStream(partFile, appendMode), IO_BUFFER_BYTES).use { out ->
                            while (true) {
                                if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                                    call.cancel()
                                    out.flush()
                                    return false
                                }
                                if (++chunksSinceSpaceCheck >= 16) {
                                    chunksSinceSpaceCheck = 0
                                    if (!hasMinimumFreeStorage(partFile.parentFile ?: partFile)) {
                                        lastErrorRef.compareAndSet(null, LOW_STORAGE_ERROR_MESSAGE)
                                        pausedIds.add(galleryId)
                                        call.cancel()
                                        out.flush()
                                        runCatching { partFile.delete() }
                                        runCatching { metaFile.delete() }
                                        return false
                                    }
                                }
                                val r = input.read(buf)
                                if (r < 0) break
                                if (r > 0) {
                                    out.write(buf, 0, r)
                                    readBytes += r
                                    onBytesRead(r.toLong())
                                    if (totalBytes > 0L && totalPages > 0) {
                                        val est = ((readBytes.toDouble() / totalBytes.toDouble()) * totalPages.toDouble())
                                            .toInt()
                                            .coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                        onProgressPages(est)
                                    }
                                }
                            }
                            out.flush()
                        }
                    }
                }
                if (retryAfter416) {
                    continue
                }
                if (totalBytes > 0L && readBytes != totalBytes) {
                    if (readBytes > totalBytes) {
                        runCatching { partFile.delete() }
                        runCatching { metaFile.delete() }
                    }
                    return false
                }
                if (!verifyArchiveHasImages(partFile, expectedMinPages = totalPages.coerceAtLeast(1))) {
                    runCatching { partFile.delete() }
                    runCatching { metaFile.delete() }
                    return false
                }
                ArchiveDocumentEngine.closeSessionsSync(finalFile.absolutePath)
                if (!partFile.renameTo(finalFile)) {
                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        try {
                            partFile.copyTo(finalFile, overwrite = true)
                        } catch (ioe: IOException) {
                            runCatching { finalFile.delete() }
                            throw ioe
                        }
                        partFile.delete()
                    }
                }
                runCatching { metaFile.delete() }
                return finalFile.isFile && finalFile.length() > 32L
            } catch (ce: CancellationException) {
                call.cancel()
                throw ce
            } catch (_: Throwable) {
                return false
            } finally {
                callSet.remove(call)
            }
        }
        return false
    }

    private fun verifyArchiveHasImages(file: File, expectedMinPages: Int = 1): Boolean {
        if (!file.isFile || file.length() < 32L) return false
        val minRequired = expectedMinPages.coerceAtLeast(1)
        return try {
            ZipFile(file).use { zf ->
                val entries = zf.entries()
                var validCount = 0
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (!e.isDirectory && e.size > 0L && ArchiveDocumentEngine.isSupportedImageEntryName(e.name.orEmpty())) {
                        validCount++
                        if (validCount >= minRequired) {
                            return@use true
                        }
                    }
                }
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun packStagedFolderToStoredArchive(
        stagingDir: File,
        targetPages: List<Page>,
        detail: GalleryDetail,
        titleType: com.kana.meta.core.model.TitleType,
        partFile: File,
        finalFile: File
    ): Boolean {
        return try {
            val buf = ByteArray(IO_BUFFER_BYTES)
            var writtenPages = 0
            ZipOutputStream(BufferedOutputStream(FileOutputStream(partFile), IO_BUFFER_BYTES)).use { zos ->
                zos.setMethod(ZipOutputStream.STORED)
                zos.setLevel(Deflater.NO_COMPRESSION)

                val comicInfoBytes = ComicInfoXmlCodec.encode(detail, titleType)
                writeStoredBytesEntry(zos, "ComicInfo.xml", comicInfoBytes)

                val nomediaBytes = encodeNomediaMetadataBytes(detail)
                writeStoredBytesEntry(zos, ".nomedia", nomediaBytes)

                for (page in targetPages) {
                    val pExt = SavedImageConfig.normalizeExtension(page.imageUrl)
                    val fileName = formatPageFileName(page.index + 1, pExt)
                    val pageFile = File(stagingDir, fileName)
                    if (!pageFile.isFile || pageFile.length() <= 0L) continue
                    writeStoredFileEntry(zos, fileName, pageFile, buf)
                    writtenPages++
                }
            }
            if (writtenPages < targetPages.size) {
                runCatching { partFile.delete() }
                return false
            }
            ArchiveDocumentEngine.closeSessionsSync(finalFile.absolutePath)
            if (!partFile.renameTo(finalFile)) {
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    try {
                        partFile.copyTo(finalFile, overwrite = true)
                    } catch (ioe: IOException) {
                        runCatching { finalFile.delete() }
                        throw ioe
                    }
                    partFile.delete()
                }
            }
            finalFile.isFile && finalFile.length() > 32L
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.w("Failed packing stored archive for ${detail.id}", t)
            runCatching { partFile.delete() }
            false
        }
    }

    private suspend fun downloadSinglePage(
        folder: File,
        page: Page,
        galleryId: Int,
        onBytesRead: (Long) -> Unit
    ): PageOutcome {
        val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
        val finalFile = File(folder, formatPageFileName(page.index + 1, ext))
        val partFile = File(folder, "${finalFile.name}.part")
        val callSet = activeCalls.computeIfAbsent(galleryId) { ConcurrentHashMap.newKeySet() }
        var lastReason = "Network error on Page ${page.index + 1}"

        for (attempt in 0 until DownloadConcurrencyPolicy.MAX_RETRIES_PER_PAGE) {
            if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                return PageOutcome.Interrupted
            }
            awaitHostCooldown(page.imageUrl)
            if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                return PageOutcome.Interrupted
            }

            val resumeOffset = if (partFile.isFile && partFile.length() > 0L) partFile.length() else 0L
            val reqBuilder = Request.Builder().url(page.imageUrl).get()
            if (resumeOffset > 0L) {
                reqBuilder.header("Range", "bytes=$resumeOffset-")
            }
            val call = imageClient.newCall(reqBuilder.build())
            callSet.add(call)
            var skipBackoffOnce = false
            try {
                if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                    call.cancel()
                    return PageOutcome.Interrupted
                }
                call.execute().use { resp ->
                    when (resp.code) {
                        404, 410 -> {
                            runCatching { partFile.delete() }
                            return PageOutcome.Failed(
                                reason = "Page ${page.index + 1} removed upstream (HTTP ${resp.code})",
                                fatalUpstreamMissing = true
                            )
                        }
                        416 -> {
                            runCatching { partFile.delete() }
                            skipBackoffOnce = true
                            lastReason = "Resetting partial range for Page ${page.index + 1}"
                            return@use
                        }
                        429, 503 -> {
                            registerHostCooldown(page.imageUrl, resp.header("Retry-After"), attempt)
                            lastReason = "Server rate-limited (HTTP ${resp.code}). Cooling down..."
                            throw IOException(lastReason)
                        }
                    }
                    if (!resp.isSuccessful) {
                        lastReason = "Page ${page.index + 1} failed (HTTP ${resp.code})"
                        throw IOException(lastReason)
                    }
                    val contentRange = resp.header("Content-Range")?.trim().orEmpty()
                    val appendMode = resp.code == 206 && resumeOffset > 0L &&
                        contentRange.startsWith("bytes $resumeOffset-", ignoreCase = true)
                    if (resp.code == 206 && resumeOffset > 0L && !appendMode) {
                        runCatching { partFile.delete() }
                        skipBackoffOnce = true
                        lastReason = "Resetting mismatched partial range for Page ${page.index + 1}"
                        return@use
                    }
                    val buf = ByteArray(IO_BUFFER_BYTES)
                    resp.body.byteStream().use { input ->
                        BufferedOutputStream(FileOutputStream(partFile, appendMode), IO_BUFFER_BYTES).use { out ->
                            while (true) {
                                if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                                    call.cancel()
                                    out.flush()
                                    return PageOutcome.Interrupted
                                }
                                val read = input.read(buf)
                                if (read < 0) break
                                if (read > 0) {
                                    out.write(buf, 0, read)
                                    onBytesRead(read.toLong())
                                }
                            }
                            out.flush()
                        }
                    }
                }
                if (skipBackoffOnce) {
                    continue
                }
                if (verifyImageFile(partFile, ext)) {
                    if (partFile.renameTo(finalFile)) {
                        return PageOutcome.Saved(finalFile)
                    }
                    if (finalFile.exists()) finalFile.delete()
                    if (partFile.renameTo(finalFile)) {
                        return PageOutcome.Saved(finalFile)
                    }
                    try {
                        partFile.copyTo(finalFile, overwrite = true)
                    } catch (ioe: IOException) {
                        runCatching { finalFile.delete() }
                        throw ioe
                    }
                    partFile.delete()
                    if (finalFile.isFile && finalFile.length() > 32L) {
                        return PageOutcome.Saved(finalFile)
                    }
                }
                runCatching { partFile.delete() }
                lastReason = "Corrupted image received on Page ${page.index + 1}"
            } catch (e: CancellationException) {
                call.cancel()
                throw e
            } catch (e: Exception) {
                if (!pausedIds.contains(galleryId) && !canceledIds.contains(galleryId)) {
                    lastReason = NhentaiApi.friendlyErrorMessage(e, "Connection lost on Page ${page.index + 1}")
                    MetaLog.w("Page ${page.index + 1} attempt $attempt failed for $galleryId", e)
                } else {
                    return PageOutcome.Interrupted
                }
            } finally {
                callSet.remove(call)
            }
            if (!pausedIds.contains(galleryId) && !canceledIds.contains(galleryId) &&
                DownloadConcurrencyPolicy.shouldRetry(attempt + 1)
            ) {
                delay(DownloadConcurrencyPolicy.backoffDelayMs(attempt))
            }
        }
        return PageOutcome.Failed(lastReason)
    }

    internal fun verifyImageFile(file: File, ext: String): Boolean {
        if (!file.isFile || file.length() < 32L) return false
        val probed = ImageHeaderProber.probeFile(file, verifyTail = true) ?: return false
        return probed.isValidHeader && probed.hasValidDimensions && !probed.isTruncated
    }

    private fun formatPageFileName(oneBasedPage: Int, ext: String): String {
        return String.format(Locale.US, "%03d.%s", oneBasedPage, ext)
    }

    private fun resolveZeroBasedRangeBounds(
        totalPages: Int,
        rangeStart: Int,
        rangeEnd: Int,
        maxPageIdx: Int
    ): Pair<Int, Int> {
        if (totalPages <= 0) return 0 to 0
        if (rangeStart >= 1 && rangeEnd >= rangeStart) {
            val s = (rangeStart - 1).coerceIn(0, maxPageIdx)
            val e = (rangeEnd - 1).coerceIn(s, maxPageIdx)
            return s to e
        }
        if (rangeStart == 0 && rangeEnd >= 0) {
            val s = 0
            val e = rangeEnd.coerceIn(0, maxPageIdx)
            return s to e
        }
        return 0 to maxPageIdx
    }

    private fun resolveRangeCount(totalPages: Int, rangeStart: Int, rangeEnd: Int): Int {
        if (totalPages <= 0) return 0
        val (s, e) = resolveZeroBasedRangeBounds(
            totalPages = totalPages,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            maxPageIdx = totalPages - 1
        )
        return (e - s + 1).coerceIn(1, totalPages)
    }

    fun enqueueExport(item: LocalGalleryItem, asPdf: Boolean): UUID? {
        return enqueueExport(item, if (asPdf) GalleryExportFormat.PDF else GalleryExportFormat.ZIP)
    }

    fun enqueueExport(item: LocalGalleryItem, format: GalleryExportFormat): UUID? {
        val data = Data.Builder()
            .putString(MetaExportWorker.KEY_FOLDER_PATH, item.folderPath)
            .putString(MetaExportWorker.KEY_TITLE, item.title)
            .putBoolean(MetaExportWorker.KEY_AS_PDF, format == GalleryExportFormat.PDF)
            .putString(MetaExportWorker.KEY_EXPORT_FORMAT, format.code)
            .build()
        val req = OneTimeWorkRequestBuilder<MetaExportWorker>()
            .setInputData(data)
            .build()
        val uniqueName = "meta_export_${item.id}_${format.code}_${System.nanoTime()}_${req.id}"
        return try {
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                uniqueName,
                ExistingWorkPolicy.KEEP,
                req
            )
            req.id
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            MetaLog.e("Failed to enqueue export for ${item.folderPath}", e)
            null
        }
    }

    fun enqueueExportBatch(items: List<LocalGalleryItem>, format: GalleryExportFormat): List<UUID> {
        if (items.isEmpty()) return emptyList()
        val ids = ArrayList<UUID>(items.size)
        for (item in items) {
            enqueueExport(item, format)?.let { ids.add(it) }
        }
        return ids
    }

    companion object {
        private const val PROGRESS_THROTTLE_MS = 250L
        private const val IO_BUFFER_BYTES = 64 * 1024
        private const val FREE_SPACE_CACHE_TTL_MS = 3_000L
        private const val SINGLE_PASS_ZIP_MAX_BYTES = 4L * 1024L * 1024L
        const val MIN_FREE_SPACE_BYTES: Long = 200L * 1024L * 1024L
        private const val LOW_STORAGE_ERROR_MESSAGE: String =
            "Low storage (< 200 MB free). Free up space and tap Retry."

        internal fun writeStoredBytesEntry(zos: ZipOutputStream, entryName: String, bytes: ByteArray) {
            val crc = CRC32().apply { update(bytes) }.value
            val entry = ZipEntry(entryName).apply {
                method = ZipEntry.STORED
                size = bytes.size.toLong()
                compressedSize = bytes.size.toLong()
                this.crc = crc
            }
            zos.putNextEntry(entry)
            zos.write(bytes)
            zos.closeEntry()
        }

        internal fun writeStoredFileEntry(zos: ZipOutputStream, entryName: String, file: File, buf: ByteArray) {
            val fileLen = file.length()
            if (fileLen in 1L..SINGLE_PASS_ZIP_MAX_BYTES) {
                writeStoredBytesEntry(zos, entryName, file.readBytes())
                return
            }
            val crc = CRC32()
            var sizeBytes = 0L
            FileInputStream(file).use { input ->
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    if (r > 0) {
                        crc.update(buf, 0, r)
                        sizeBytes += r
                    }
                }
            }
            val entry = ZipEntry(entryName).apply {
                method = ZipEntry.STORED
                size = sizeBytes
                compressedSize = sizeBytes
                this.crc = crc.value
            }
            zos.putNextEntry(entry)
            FileInputStream(file).use { input ->
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    if (r > 0) zos.write(buf, 0, r)
                }
            }
            zos.closeEntry()
        }

        internal fun encodeNomediaMetadataBytes(detail: GalleryDetail): ByteArray {
            val root = JSONObject().apply {
                put("id", detail.id)
                put("media_id", detail.mediaId.toString())
                put("upload_date", detail.uploadDateMillis / 1000L)
                put("num_favorites", detail.favoriteCount)
                put("num_pages", detail.pageCount)
                put(
                    "title",
                    JSONObject().apply {
                        put("pretty", detail.titlePretty)
                        put("english", detail.titleEnglish)
                        put("japanese", detail.titleJapanese)
                    }
                )
                val tagsJson = JSONArray()
                for (tag in detail.tags.allTags) {
                    tagsJson.put(
                        JSONObject().apply {
                            put("id", tag.id)
                            put("name", tag.name)
                            put("type", tag.type.single)
                            put("count", tag.count)
                        }
                    )
                }
                put("tags", tagsJson)
            }
            return root.toString().toByteArray(StandardCharsets.UTF_8)
        }

        fun formatMissingPagesSummary(missingPages: List<Int>, maxListed: Int = 8): String {
            if (missingPages.isEmpty()) return ""
            return when {
                missingPages.size == 1 -> "Missing 1 page: ${missingPages[0]}"
                missingPages.size <= maxListed ->
                    "Missing ${missingPages.size} pages: ${missingPages.joinToString(", ")}"
                else -> {
                    val shown = missingPages.take(maxListed).joinToString(", ")
                    val rest = missingPages.size - maxListed
                    "Missing ${missingPages.size} pages: $shown (+$rest more)"
                }
            }
        }
    }
}

class MetaDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private fun buildForegroundInfo(
        title: String,
        text: String,
        done: Int,
        total: Int,
        disguise: Boolean,
        redactLockScreen: Boolean = false
    ): ForegroundInfo {
        val builder = NotificationCompat.Builder(applicationContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_meta_download)
            .setContentTitle(if (disguise) "Updating data..." else title)
            .setContentText(if (disguise) "Processing files..." else text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (disguise) {
                    setVisibility(NotificationCompat.VISIBILITY_SECRET)
                } else if (redactLockScreen) {
                    setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    setPublicVersion(
                        NotificationCompat.Builder(applicationContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
                            .setSmallIcon(R.drawable.ic_meta_download)
                            .setContentTitle("Meta Downloads")
                            .setContentText("Download in progress")
                            .setOngoing(true)
                            .build()
                    )
                }
            }
        if (total > 0) {
            builder.setProgress(total, done.coerceIn(0, total), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        val notif = builder.build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                MetaNotificationHelper.FOREGROUND_WORKER_NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(MetaNotificationHelper.FOREGROUND_WORKER_NOTIF_ID, notif)
        }
    }

    override suspend fun doWork(): Result {
        val container = MetaContainer.get(applicationContext)
        container.notifications.ensureChannels()
        val initialSnap = container.settingsStore.current
        val initialDisguise = initialSnap.isCalculatorDisguiseActive
        var foregroundActive = try {
            setForeground(
                buildForegroundInfo(
                    title = if (initialDisguise) "Updating data..." else "Meta Downloads",
                    text = if (initialDisguise) "Processing files..." else "Preparing download queue...",
                    done = 0,
                    total = 0,
                    disguise = initialDisguise,
                    redactLockScreen = initialSnap.hasCredentialsLock
                )
            )
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }

        container.downloadRepository.awaitInitialRestore()
        container.downloadRepository.processQueueInWorker { title, contentLine, done, total ->
            if (foregroundActive) {
                try {
                    val liveSnap = container.settingsStore.current
                    setForegroundAsync(
                        buildForegroundInfo(
                            title = title,
                            text = contentLine,
                            done = done,
                            total = total,
                            disguise = liveSnap.isCalculatorDisguiseActive,
                            redactLockScreen = liveSnap.hasCredentialsLock
                        )
                    )
                } catch (_: Throwable) {
                    foregroundActive = false
                }
            }
        }
        return Result.success()
    }
}

class MetaExportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val folderPath = inputData.getString(KEY_FOLDER_PATH)
            ?: return@withContext Result.failure(
                workDataOf(KEY_ERROR_MESSAGE to "Missing gallery folder path")
            )
        val title = inputData.getString(KEY_TITLE) ?: "gallery"
        val formatCode = inputData.getString(KEY_EXPORT_FORMAT)
        val format = if (!formatCode.isNullOrBlank()) {
            GalleryExportFormat.fromCode(formatCode)
        } else if (inputData.getBoolean(KEY_AS_PDF, false)) {
            GalleryExportFormat.PDF
        } else {
            GalleryExportFormat.ZIP
        }
        val container = MetaContainer.get(applicationContext)
        val storage = container.storageTree
        storage.ensureDirectories()
        coroutineContext.ensureActive()
        val local = container.localScanner.parseLocalFolder(File(folderPath), container.settingsStore.current.titleType)
            ?: return@withContext Result.failure(
                workDataOf(
                    KEY_ERROR_MESSAGE to "Could not read local gallery files",
                    KEY_EXPORT_FORMAT to format.code
                )
            )
        val sanitized = UrlUtils.sanitizeFolderName(title, local.id)
        val fileStem = if (local.id > 0) "$sanitized [${local.id}]" else sanitized
        val notifId = container.notifications.nextId()

        val outFile = when (format) {
            GalleryExportFormat.PDF -> {
                storage.pdfFolder.mkdirs()
                File(storage.pdfFolder, "$fileStem.pdf")
            }
            GalleryExportFormat.CBZ -> {
                storage.zipFolder.mkdirs()
                File(storage.zipFolder, "$fileStem.cbz")
            }
            GalleryExportFormat.ZIP -> {
                storage.zipFolder.mkdirs()
                File(storage.zipFolder, "$fileStem.zip")
            }
        }
        val tmpOut = File(outFile.parentFile, "${outFile.name}.${System.currentTimeMillis()}.tmp")
        val totalPages = local.pageFiles.size
        var lastProgressEmitMs = 0L

        suspend fun emitProgress(donePages: Int, percent: Int, force: Boolean) {
            val now = SystemClock.elapsedRealtime()
            if (!force && (now - lastProgressEmitMs) < PROGRESS_EMIT_INTERVAL_MS) {
                return
            }
            lastProgressEmitMs = now
            setProgress(
                workDataOf(
                    KEY_PROGRESS_PERCENT to percent.coerceIn(0, 100),
                    KEY_DONE_PAGES to donePages.coerceAtLeast(0),
                    KEY_TOTAL_PAGES to totalPages.coerceAtLeast(0),
                    KEY_FILE_NAME to outFile.name,
                    KEY_EXPORT_FORMAT to format.code
                )
            )
        }

        fun computePagePercent(processedPages: Int, maxBeforeFinalize: Int): Int {
            if (totalPages <= 0) return 0
            return ((processedPages.toLong() * maxBeforeFinalize.toLong()) / totalPages.toLong())
                .toInt()
                .coerceIn(0, maxBeforeFinalize)
        }

        try {
            emitProgress(donePages = 0, percent = 0, force = true)
            var writtenPages = 0
            if (format == GalleryExportFormat.PDF) {
                val doc = PdfDocument()
                try {
                    for (pageIdx in local.pageFiles.indices) {
                        coroutineContext.ensureActive()
                        val page = local.pageFiles[pageIdx]
                        val rawPath = page.localPath ?: page.imageUrl
                        val bmp = try {
                            if (ArchivePageUri.isArchiveUri(rawPath)) {
                                val opened = ArchiveDocumentEngine.openArchivePageStream(rawPath)
                                if (opened == null) {
                                    null
                                } else {
                                    val bytes = opened.first.use { it.readBytes() }
                                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                                        null
                                    } else {
                                        var sample = 1
                                        while ((bounds.outWidth / sample) > MAX_PDF_DIM_PX || (bounds.outHeight / sample) > MAX_PDF_DIM_PX) {
                                            sample = sample shl 1
                                        }
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                                    }
                                }
                            } else {
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeFile(rawPath, bounds)
                                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                                    null
                                } else {
                                    var sample = 1
                                    while ((bounds.outWidth / sample) > MAX_PDF_DIM_PX || (bounds.outHeight / sample) > MAX_PDF_DIM_PX) {
                                        sample = sample shl 1
                                    }
                                    BitmapFactory.decodeFile(rawPath, BitmapFactory.Options().apply { inSampleSize = sample })
                                }
                            }
                        } catch (_: OutOfMemoryError) {
                            System.gc()
                            null
                        }
                        if (bmp != null) {
                            try {
                                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, writtenPages + 1).create()
                                val pdfPage = doc.startPage(pageInfo)
                                pdfPage.canvas.drawBitmap(bmp, 0f, 0f, null)
                                doc.finishPage(pdfPage)
                                writtenPages++
                            } finally {
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                        }
                        val processedPages = pageIdx + 1
                        val isLastPage = pageIdx == local.pageFiles.lastIndex
                        emitProgress(
                            donePages = processedPages,
                            percent = computePagePercent(processedPages, maxBeforeFinalize = 92),
                            force = isLastPage
                        )
                    }
                    if (writtenPages <= 0) {
                        return@withContext Result.failure(
                            workDataOf(
                                KEY_ERROR_MESSAGE to "No readable pages found to export",
                                KEY_FILE_NAME to outFile.name,
                                KEY_EXPORT_FORMAT to format.code
                            )
                        )
                    }
                    emitProgress(donePages = totalPages, percent = 96, force = true)
                    BufferedOutputStream(FileOutputStream(tmpOut), EXPORT_BUFFER_BYTES).use { out ->
                        doc.writeTo(out)
                        out.flush()
                    }
                } finally {
                    doc.close()
                }
            } else {
                val buf = ByteArray(EXPORT_BUFFER_BYTES)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpOut), EXPORT_BUFFER_BYTES)).use { zos ->
                    zos.setMethod(ZipOutputStream.STORED)
                    zos.setLevel(Deflater.NO_COMPRESSION)
                    local.detail?.let { det ->
                        val comicBytes = ComicInfoXmlCodec.encode(det, container.settingsStore.current.titleType)
                        DownloadRepository.writeStoredBytesEntry(zos, "ComicInfo.xml", comicBytes)
                    }
                    for (pageIdx in local.pageFiles.indices) {
                        coroutineContext.ensureActive()
                        val page = local.pageFiles[pageIdx]
                        val rawPath = page.localPath ?: page.imageUrl
                        if (ArchivePageUri.isArchiveUri(rawPath)) {
                            val opened = ArchiveDocumentEngine.openArchivePageStream(rawPath)
                            if (opened != null) {
                                val bytes = opened.first.use { it.readBytes() }
                                if (bytes.isNotEmpty()) {
                                    val entryName = String.format(Locale.US, "%03d.%s", page.index + 1, opened.second)
                                    DownloadRepository.writeStoredBytesEntry(zos, entryName, bytes)
                                    writtenPages++
                                }
                            }
                        } else {
                            val f = File(rawPath)
                            if (f.isFile && f.length() > 0L) {
                                DownloadRepository.writeStoredFileEntry(zos, f.name, f, buf)
                                writtenPages++
                            }
                        }
                        val processedPages = pageIdx + 1
                        val isLastPage = pageIdx == local.pageFiles.lastIndex
                        emitProgress(
                            donePages = processedPages,
                            percent = computePagePercent(processedPages, maxBeforeFinalize = 96),
                            force = isLastPage
                        )
                    }
                }
                if (writtenPages <= 0) {
                    return@withContext Result.failure(
                        workDataOf(
                            KEY_ERROR_MESSAGE to "No readable pages found to export",
                            KEY_FILE_NAME to outFile.name,
                            KEY_EXPORT_FORMAT to format.code
                        )
                    )
                }
            }

            ArchiveDocumentEngine.closeSessionsSync(outFile.absolutePath)
            if (!tmpOut.renameTo(outFile)) {
                if (outFile.exists()) outFile.delete()
                if (!tmpOut.renameTo(outFile)) {
                    try {
                        tmpOut.copyTo(outFile, overwrite = true)
                    } catch (ioe: IOException) {
                        runCatching { outFile.delete() }
                        throw ioe
                    }
                    tmpOut.delete()
                }
            }

            outFile.parentFile?.let { storage.invalidateDirectoryCache(it) }
            container.localScanner.invalidateCache(outFile.absolutePath)
            container.localLibraryIndex.refreshIncrementalAsync()

            val shareUri = runCatching {
                FileProvider.getUriForFile(applicationContext, "${applicationContext.packageName}.provider", outFile)
            }.getOrNull()
            val pending = shareUri?.let { uri ->
                val openIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, format.mimeType)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                PendingIntent.getActivity(
                    applicationContext,
                    notifId,
                    openIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            }
            val exportSnap = container.settingsStore.current
            val disguiseExport = exportSnap.isCalculatorDisguiseActive
            val lockExportRedacted = exportSnap.hasCredentialsLock
            val contentText = when {
                disguiseExport -> "File processing complete"
                shareUri != null -> outFile.name
                else -> outFile.absolutePath
            }
            val doneNotif = NotificationCompat.Builder(applicationContext, MetaNotificationHelper.CHANNEL_EXPORTS)
                .setSmallIcon(R.drawable.ic_check)
                .setContentTitle(if (disguiseExport) "Processing files..." else "${format.code.uppercase(Locale.ROOT)} Created")
                .setContentText(contentText)
                .setAutoCancel(true)
                .apply {
                    if (pending != null) setContentIntent(pending)
                    if (disguiseExport) {
                        setVisibility(NotificationCompat.VISIBILITY_SECRET)
                    } else if (lockExportRedacted) {
                        setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                        setPublicVersion(
                            NotificationCompat.Builder(applicationContext, MetaNotificationHelper.CHANNEL_EXPORTS)
                                .setSmallIcon(R.drawable.ic_check)
                                .setContentTitle("Meta")
                                .setContentText("Export complete")
                                .build()
                        )
                    }
                }
                .build()
            container.notifications.notifySafe(notifId, doneNotif)
            emitProgress(donePages = totalPages, percent = 100, force = true)
            val outputBytes = outFile.length().coerceAtLeast(0L)
            Result.success(
                workDataOf(
                    KEY_OUTPUT_PATH to outFile.absolutePath,
                    KEY_OUTPUT_BYTES to outputBytes,
                    KEY_SHARE_URI to shareUri?.toString(),
                    KEY_MIME_TYPE to format.mimeType,
                    KEY_FILE_NAME to outFile.name,
                    KEY_EXPORT_FORMAT to format.code,
                    KEY_DONE_PAGES to writtenPages,
                    KEY_TOTAL_PAGES to totalPages
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            MetaLog.e("Export failed for $folderPath", e)
            val errorMsg = e.localizedMessage?.trim()?.takeIf { it.isNotEmpty() }?.take(240)
                ?: "Export failed (${format.code.uppercase(Locale.ROOT)})"
            Result.failure(
                workDataOf(
                    KEY_ERROR_MESSAGE to errorMsg,
                    KEY_FILE_NAME to outFile.name,
                    KEY_EXPORT_FORMAT to format.code
                )
            )
        } finally {
            if (tmpOut.exists()) runCatching { tmpOut.delete() }
        }
    }

    companion object {
        const val KEY_FOLDER_PATH: String = "folder_path"
        const val KEY_TITLE: String = "title"
        const val KEY_AS_PDF: String = "as_pdf"
        const val KEY_EXPORT_FORMAT: String = "export_format"
        const val KEY_PROGRESS_PERCENT: String = "progress_percent"
        const val KEY_DONE_PAGES: String = "done_pages"
        const val KEY_TOTAL_PAGES: String = "total_pages"
        const val KEY_FILE_NAME: String = "file_name"
        const val KEY_OUTPUT_PATH: String = "output_path"
        const val KEY_OUTPUT_BYTES: String = "output_bytes"
        const val KEY_SHARE_URI: String = "share_uri"
        const val KEY_MIME_TYPE: String = "mime_type"
        const val KEY_ERROR_MESSAGE: String = "error_message"
        private const val PROGRESS_EMIT_INTERVAL_MS: Long = 120L
        private const val EXPORT_BUFFER_BYTES: Int = 64 * 1024
        private const val MAX_PDF_DIM_PX: Int = 2400
    }
}
