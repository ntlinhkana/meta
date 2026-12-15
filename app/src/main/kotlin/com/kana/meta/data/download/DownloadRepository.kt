package com.kana.meta.data.download

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kana.meta.R
import com.kana.meta.core.model.ActiveDownloadState
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.policy.DownloadConcurrencyPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MetaNotificationHelper(
    private val appContext: Context,
    private val maxActiveProvider: () -> Int = { 25 }
) {
    private val idCounter = AtomicInteger(1000)
    private val activeIdLock = Any()
    private val activeNotificationIds = LinkedHashSet<Int>()

    fun ensureChannels() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val downloadChannel = NotificationChannel(
            CHANNEL_DOWNLOADS,
            appContext.getString(R.string.channel1_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = appContext.getString(R.string.channel1_description)
        }
        val exportChannel = NotificationChannel(
            CHANNEL_EXPORTS,
            appContext.getString(R.string.channel2_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = appContext.getString(R.string.channel2_description)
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
    private val localLibraryIndex: LocalLibraryIndex? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMutex = Mutex()
    private val cachedDetails = ConcurrentHashMap<Int, GalleryDetail>()
    private val pausedIds = ConcurrentHashMap.newKeySet<Int>()
    private val canceledIds = ConcurrentHashMap.newKeySet<Int>()
    private val activeCalls = ConcurrentHashMap<Int, MutableSet<Call>>()

    private val _downloads = MutableStateFlow<Map<Int, ActiveDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<Int, ActiveDownloadState>> = _downloads.asStateFlow()

    private val _completedLibraryVersion = MutableStateFlow(0)
    val completedLibraryVersion: StateFlow<Int> = _completedLibraryVersion.asStateFlow()

    private fun cancelActiveCallsFor(galleryId: Int) {
        activeCalls.remove(galleryId)?.forEach { call ->
            runCatching { call.cancel() }
        }
    }

    fun restorePendingFromDatabase() {
        scope.launch {
            val pending = runCatching { database.getAllPendingDownloads() }.getOrDefault(emptyList())
            if (pending.isEmpty()) return@launch
            val restored = LinkedHashMap<Int, ActiveDownloadState>()
            for ((detail, rangeStart, rangeEnd) in pending) {
                cachedDetails[detail.id] = detail
                pausedIds.add(detail.id)
                val folder = storageTree.findGalleryFolder(detail.id, UrlUtils.sanitizeFolderName(detail.displayTitle(settingsStore.current.titleType), detail.id))
                val existingPages = scanner.countOnDiskPages(folder)
                val total = resolveRangeCount(detail.pageCount, rangeStart, rangeEnd)
                restored[detail.id] = ActiveDownloadState(
                    galleryId = detail.id,
                    title = detail.displayTitle(settingsStore.current.titleType),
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
        canceledIds.remove(galleryId)
        pausedIds.remove(galleryId)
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
                val detail = cachedDetails[galleryId] ?: api.fetchGalleryDetail(galleryId)
                cachedDetails[galleryId] = detail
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
        var shouldSchedule = false
        var shouldCancelCalls = false
        _downloads.update { map ->
            val current = map[galleryId] ?: return@update map
            if (current.status == DownloadStatus.PAUSED) {
                pausedIds.remove(galleryId)
                shouldSchedule = true
                map + (galleryId to current.copy(status = DownloadStatus.NOT_STARTED))
            } else if (current.status == DownloadStatus.DOWNLOADING || current.status == DownloadStatus.NOT_STARTED) {
                pausedIds.add(galleryId)
                shouldCancelCalls = true
                map + (galleryId to current.copy(status = DownloadStatus.PAUSED))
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
                    state.copy(status = DownloadStatus.PAUSED)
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
        canceledIds.add(galleryId)
        pausedIds.remove(galleryId)
        cachedDetails.remove(galleryId)
        cancelActiveCallsFor(galleryId)
        _downloads.update { it - galleryId }
        scope.launch {
            database.removePendingDownload(galleryId)
        }
    }

    fun scheduleWorker() {
        val req = OneTimeWorkRequestBuilder<MetaDownloadWorker>().build()
        WorkManager.getInstance(appContext)
            .enqueueUniqueWork("meta_gallery_downloads", ExistingWorkPolicy.KEEP, req)
    }

    suspend fun processQueueInWorker() {
        workerMutex.withLock {
            while (true) {
                val nextEntry = _downloads.value.values.firstOrNull {
                    it.status == DownloadStatus.NOT_STARTED && !pausedIds.contains(it.galleryId) && !canceledIds.contains(it.galleryId)
                } ?: break
                runSingleGalleryDownload(nextEntry)
            }
        }
        val hasMoreReady = _downloads.value.values.any {
            it.status == DownloadStatus.NOT_STARTED && !pausedIds.contains(it.galleryId) && !canceledIds.contains(it.galleryId)
        }
        if (hasMoreReady) {
            scheduleWorker()
        }
    }

    private suspend fun runSingleGalleryDownload(entry: ActiveDownloadState) {
        val id = entry.galleryId
        val detail = cachedDetails[id] ?: runCatching {
            database.getGalleryById(id)?.takeIf { it.pages.isNotEmpty() } ?: api.fetchGalleryDetail(id)
        }.getOrNull() ?: run {
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(status = DownloadStatus.PAUSED))
            }
            pausedIds.add(id)
            return
        }
        cachedDetails[id] = detail

        val title = detail.displayTitle(settingsStore.current.titleType)
        val sanitized = UrlUtils.sanitizeFolderName(title, id)
        val folder = storageTree.allocateDownloadFolder(sanitized, id)
        scanner.writeNomediaMetadata(folder, detail)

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
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }

        val notifId = notifications.nextId()
        val doneCounter = AtomicInteger(0)
        val existingFiles = HashMap<String, Long>()
        folder.listFiles()?.forEach { f ->
            if (f.isFile) existingFiles[f.name] = f.length()
        }
        val pendingPages = ArrayList<com.kana.meta.core.model.Page>(totalCount)
        for (page in targetPages) {
            val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
            val fileName = formatPageFileName(page.index + 1, ext)
            val existingSize = existingFiles[fileName] ?: 0L
            if (existingSize > 0L) {
                doneCounter.incrementAndGet()
            } else {
                pendingPages.add(page)
            }
        }

        val lastPublishMs = AtomicLong(0L)
        fun publishProgress(force: Boolean = false) {
            val done = doneCounter.get()
            if (!force && done < totalCount) {
                val now = SystemClock.elapsedRealtime()
                val prev = lastPublishMs.get()
                if (now - prev < PROGRESS_THROTTLE_MS || !lastPublishMs.compareAndSet(prev, now)) {
                    return
                }
            } else {
                lastPublishMs.set(SystemClock.elapsedRealtime())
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
                        totalPages = totalCount
                    ))
                }
            }
            val n = NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_meta_download)
                .setContentTitle(title)
                .setContentText("$done / $totalCount")
                .setProgress(totalCount, done, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
            notifications.notifySafe(notifId, n)
        }

        publishProgress(force = true)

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
                                val idx = cursor.getAndIncrement()
                                if (idx >= pendingPages.size) break
                                val pageItem = pendingPages[idx]
                                val savedFile = downloadSinglePage(folder, pageItem, id)
                                if (savedFile != null) {
                                    localLibraryIndex?.onPageDownloaded(
                                        galleryId = id,
                                        folder = folder,
                                        pageNumberOneBased = pageItem.index + 1,
                                        pageFile = savedFile,
                                        expectedTotalPages = detail.pageCount
                                    )
                                    val done = doneCounter.incrementAndGet()
                                    publishProgress(force = done >= totalCount)
                                } else if (!pausedIds.contains(id) && !canceledIds.contains(id)) {
                                    anyFailed.set(true)
                                }
                            }
                        }
                    )
                }
                jobs.joinAll()
            }
        }

        activeCalls.remove(id)
        notifications.cancel(notifId)

        if (canceledIds.contains(id)) {
            cachedDetails.remove(id)
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }
        if (pausedIds.contains(id) || anyFailed.get() || doneCounter.get() < totalCount) {
            pausedIds.add(id)
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(status = DownloadStatus.PAUSED, downloadedPages = doneCounter.get(), totalPages = totalCount))
            }
            return
        }

        cachedDetails.remove(id)
        scanner.invalidateCache(folder.absolutePath)
        storageTree.invalidateDirectoryCache(folder.parentFile)
        localLibraryIndex?.onGalleryDownloadCompleted(id, folder)
        database.removePendingDownload(id)
        _downloads.update { it - id }
        _completedLibraryVersion.update { it + 1 }
        val doneNotif = NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle(title)
            .setContentText("Download complete ($totalCount pages)")
            .setAutoCancel(true)
            .build()
        notifications.notifySafe(notifications.nextId(), doneNotif)
    }

    private suspend fun downloadSinglePage(folder: File, page: com.kana.meta.core.model.Page, galleryId: Int): File? {
        val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
        val finalFile = File(folder, formatPageFileName(page.index + 1, ext))
        val partFile = File(folder, "${finalFile.name}.part")
        val callSet = activeCalls.computeIfAbsent(galleryId) { ConcurrentHashMap.newKeySet() }

        for (attempt in 0 until DownloadConcurrencyPolicy.MAX_RETRIES_PER_PAGE) {
            if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) return null
            val req = Request.Builder().url(page.imageUrl).get().build()
            val call = imageClient.newCall(req)
            callSet.add(call)
            try {
                if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                    call.cancel()
                    return null
                }
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw java.io.IOException("HTTP ${resp.code}")
                    }
                    val buf = ByteArray(IO_BUFFER_BYTES)
                    resp.body.byteStream().use { input ->
                        BufferedOutputStream(FileOutputStream(partFile), IO_BUFFER_BYTES).use { out ->
                            while (true) {
                                if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) {
                                    call.cancel()
                                    throw java.io.IOException("Download interrupted")
                                }
                                val read = input.read(buf)
                                if (read < 0) break
                                out.write(buf, 0, read)
                            }
                            out.flush()
                        }
                    }
                }
                if (verifyImageFile(partFile, ext)) {
                    if (finalFile.exists()) finalFile.delete()
                    if (partFile.renameTo(finalFile)) return finalFile
                }
                partFile.delete()
            } catch (e: CancellationException) {
                call.cancel()
                partFile.delete()
                throw e
            } catch (e: Exception) {
                partFile.delete()
                if (!pausedIds.contains(galleryId) && !canceledIds.contains(galleryId)) {
                    MetaLog.w("Page ${page.index + 1} attempt $attempt failed for $galleryId", e)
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
        return null
    }

    private fun verifyImageFile(file: File, ext: String): Boolean {
        val length = file.length()
        if (!file.isFile || length < 32L) return false
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return false
        if (ext == "jpg" || ext == "jpeg") {
            return runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val tailSize = minOf(64L, length).toInt()
                    val tail = ByteArray(tailSize)
                    raf.seek(length - tailSize)
                    raf.readFully(tail)
                    for (i in tailSize - 2 downTo 0) {
                        if ((tail[i].toInt() and 0xFF) == 0xFF && (tail[i + 1].toInt() and 0xFF) == 0xD9) {
                            return@use true
                        }
                    }
                    false
                }
            }.getOrDefault(true)
        }
        return true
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

    fun enqueueExport(item: LocalGalleryItem, asPdf: Boolean) {
        val data = Data.Builder()
            .putString(MetaExportWorker.KEY_FOLDER_PATH, item.folderPath)
            .putString(MetaExportWorker.KEY_TITLE, item.title)
            .putBoolean(MetaExportWorker.KEY_AS_PDF, asPdf)
            .build()
        val req = OneTimeWorkRequestBuilder<MetaExportWorker>().setInputData(data).build()
        WorkManager.getInstance(appContext).enqueue(req)
    }

    companion object {
        private const val PROGRESS_THROTTLE_MS = 250L
        private const val IO_BUFFER_BYTES = 64 * 1024
    }
}

class MetaDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = MetaContainer.get(applicationContext)
        container.downloadRepository.processQueueInWorker()
        return Result.success()
    }
}

class MetaExportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val folderPath = inputData.getString(KEY_FOLDER_PATH) ?: return@withContext Result.failure()
        val title = inputData.getString(KEY_TITLE) ?: "gallery"
        val asPdf = inputData.getBoolean(KEY_AS_PDF, false)
        val container = MetaContainer.get(applicationContext)
        val storage = container.storageTree
        storage.ensureDirectories()
        val local = container.localScanner.parseLocalFolder(File(folderPath)) ?: return@withContext Result.failure()
        val sanitized = UrlUtils.sanitizeFolderName(title, local.id)
        val notifId = container.notifications.nextId()

        try {
            val outFile = if (asPdf) {
                storage.pdfFolder.mkdirs()
                File(storage.pdfFolder, "$sanitized.pdf")
            } else {
                storage.zipFolder.mkdirs()
                File(storage.zipFolder, "$sanitized.zip")
            }

            if (asPdf) {
                val doc = PdfDocument()
                try {
                    local.pageFiles.forEachIndexed { idx, page ->
                        val path = page.localPath ?: return@forEachIndexed
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(path, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@forEachIndexed
                        var sample = 1
                        while ((bounds.outWidth / sample) > MAX_PDF_DIM_PX || (bounds.outHeight / sample) > MAX_PDF_DIM_PX) {
                            sample = sample shl 1
                        }
                        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                        val bmp = BitmapFactory.decodeFile(path, decodeOpts) ?: return@forEachIndexed
                        try {
                            val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                            val pdfPage = doc.startPage(pageInfo)
                            pdfPage.canvas.drawBitmap(bmp, 0f, 0f, null)
                            doc.finishPage(pdfPage)
                        } finally {
                            bmp.recycle()
                        }
                    }
                    BufferedOutputStream(FileOutputStream(outFile), EXPORT_BUFFER_BYTES).use { out ->
                        doc.writeTo(out)
                        out.flush()
                    }
                } finally {
                    doc.close()
                }
            } else {
                val buf = ByteArray(EXPORT_BUFFER_BYTES)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), EXPORT_BUFFER_BYTES)).use { zos ->
                    zos.setLevel(Deflater.NO_COMPRESSION)
                    for (page in local.pageFiles) {
                        val f = page.localPath?.let(::File) ?: continue
                        if (!f.isFile) continue
                        zos.putNextEntry(ZipEntry(f.name))
                        FileInputStream(f).use { input ->
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                zos.write(buf, 0, read)
                            }
                        }
                        zos.closeEntry()
                    }
                }
            }

            val mime = if (asPdf) "application/pdf" else "application/zip"
            val uri = FileProvider.getUriForFile(applicationContext, "${applicationContext.packageName}.provider", outFile)
            val openIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val pending = PendingIntent.getActivity(
                applicationContext,
                notifId,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val doneNotif = NotificationCompat.Builder(applicationContext, MetaNotificationHelper.CHANNEL_EXPORTS)
                .setSmallIcon(R.drawable.ic_check)
                .setContentTitle(if (asPdf) "PDF Created" else "ZIP Created")
                .setContentText(outFile.name)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            container.notifications.notifySafe(notifId, doneNotif)
            Result.success()
        } catch (e: Exception) {
            MetaLog.e("Export failed for $folderPath", e)
            Result.failure()
        }
    }

    companion object {
        const val KEY_FOLDER_PATH: String = "folder_path"
        const val KEY_TITLE: String = "title"
        const val KEY_AS_PDF: String = "as_pdf"
        private const val EXPORT_BUFFER_BYTES: Int = 64 * 1024
        private const val MAX_PDF_DIM_PX: Int = 2400
    }
}
