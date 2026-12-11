package com.maxwai.nclientv3.data.download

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
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.model.ActiveDownloadState
import com.maxwai.nclientv3.core.model.DownloadStatus
import com.maxwai.nclientv3.core.model.GalleryDetail
import com.maxwai.nclientv3.core.model.LocalGalleryItem
import com.maxwai.nclientv3.core.policy.DownloadConcurrencyPolicy
import com.maxwai.nclientv3.core.policy.SavedImageConfig
import com.maxwai.nclientv3.core.util.MetaLog
import com.maxwai.nclientv3.core.util.UrlUtils
import com.maxwai.nclientv3.data.MetaContainer
import com.maxwai.nclientv3.data.db.MetaDatabase
import com.maxwai.nclientv3.data.network.NhentaiApi
import com.maxwai.nclientv3.data.prefs.SettingsStore
import com.maxwai.nclientv3.data.storage.LocalLibraryScanner
import com.maxwai.nclientv3.data.storage.StorageTree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MetaNotificationHelper(private val appContext: Context) {
    private val idCounter = AtomicInteger(1000)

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
        runCatching { NotificationManagerCompat.from(appContext).notify(id, notification) }
    }

    fun cancel(id: Int) {
        runCatching { NotificationManagerCompat.from(appContext).cancel(id) }
    }

    companion object {
        const val CHANNEL_DOWNLOADS: String = "meta_downloads"
        const val CHANNEL_EXPORTS: String = "meta_exports"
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
    private val notifications: MetaNotificationHelper
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMutex = Mutex()
    private val cachedDetails = ConcurrentHashMap<Int, GalleryDetail>()
    private val pausedIds = ConcurrentHashMap.newKeySet<Int>()
    private val canceledIds = ConcurrentHashMap.newKeySet<Int>()

    private val _downloads = MutableStateFlow<Map<Int, ActiveDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<Int, ActiveDownloadState>> = _downloads.asStateFlow()

    private val _completedLibraryVersion = MutableStateFlow(0)
    val completedLibraryVersion: StateFlow<Int> = _completedLibraryVersion.asStateFlow()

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
        val current = _downloads.value[galleryId] ?: return
        if (current.status == DownloadStatus.PAUSED) {
            pausedIds.remove(galleryId)
            _downloads.update { it + (galleryId to current.copy(status = DownloadStatus.NOT_STARTED)) }
            scheduleWorker()
        } else if (current.status == DownloadStatus.DOWNLOADING || current.status == DownloadStatus.NOT_STARTED) {
            pausedIds.add(galleryId)
            _downloads.update { it + (galleryId to current.copy(status = DownloadStatus.PAUSED)) }
        }
    }

    fun pauseAll() {
        _downloads.update { map ->
            map.mapValues { (id, state) ->
                if (state.status == DownloadStatus.DOWNLOADING || state.status == DownloadStatus.NOT_STARTED) {
                    pausedIds.add(id)
                    state.copy(status = DownloadStatus.PAUSED)
                } else {
                    state
                }
            }
        }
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
        _downloads.update { it - galleryId }
        scope.launch {
            database.removePendingDownload(galleryId)
        }
    }

    fun scheduleWorker() {
        val req = OneTimeWorkRequestBuilder<MetaDownloadWorker>().build()
        WorkManager.getInstance(appContext)
            .enqueueUniqueWork("meta_gallery_downloads", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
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
    }

    private suspend fun runSingleGalleryDownload(entry: ActiveDownloadState) {
        val id = entry.galleryId
        val detail = cachedDetails[id] ?: runCatching {
            database.getGalleryById(id)?.takeIf { it.pages.isNotEmpty() } ?: api.fetchGalleryDetail(id)
        }.getOrNull() ?: run {
            _downloads.update { it + (id to entry.copy(status = DownloadStatus.PAUSED)) }
            pausedIds.add(id)
            return
        }
        cachedDetails[id] = detail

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

        val notifId = notifications.nextId()
        val doneCounter = AtomicInteger(0)
        val pendingPages = mutableListOf<com.maxwai.nclientv3.core.model.Page>()
        for (page in targetPages) {
            val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
            val file = File(folder, formatPageFileName(page.index + 1, ext))
            if (file.isFile && file.length() > 0L) {
                doneCounter.incrementAndGet()
            } else {
                pendingPages.add(page)
            }
        }

        fun publishProgress() {
            val done = doneCounter.get()
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                if (pausedIds.contains(id) || canceledIds.contains(id)) map
                else map + (id to cur.copy(
                    title = title,
                    status = DownloadStatus.DOWNLOADING,
                    downloadedPages = done,
                    totalPages = totalCount
                ))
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

        publishProgress()

        val workers = DownloadConcurrencyPolicy.resolveWorkerCount(pendingPages.size)
        val semaphore = Semaphore(workers)
        var anyFailed = false

        coroutineScope {
            pendingPages.map { page ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        if (pausedIds.contains(id) || canceledIds.contains(id)) return@withPermit
                        val ok = downloadSinglePage(folder, page, id)
                        if (ok) {
                            doneCounter.incrementAndGet()
                            publishProgress()
                        } else if (!pausedIds.contains(id) && !canceledIds.contains(id)) {
                            anyFailed = true
                        }
                    }
                }
            }.awaitAll()
        }

        notifications.cancel(notifId)

        if (canceledIds.contains(id)) {
            database.removePendingDownload(id)
            _downloads.update { it - id }
            return
        }
        if (pausedIds.contains(id) || anyFailed || doneCounter.get() < totalCount) {
            pausedIds.add(id)
            _downloads.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(status = DownloadStatus.PAUSED, downloadedPages = doneCounter.get(), totalPages = totalCount))
            }
            return
        }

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

    private suspend fun downloadSinglePage(folder: File, page: com.maxwai.nclientv3.core.model.Page, galleryId: Int): Boolean {
        val ext = SavedImageConfig.normalizeExtension(page.imageUrl)
        val finalFile = File(folder, formatPageFileName(page.index + 1, ext))
        val partFile = File(folder, "${finalFile.name}.part")

        for (attempt in 0 until DownloadConcurrencyPolicy.MAX_RETRIES_PER_PAGE) {
            if (pausedIds.contains(galleryId) || canceledIds.contains(galleryId)) return false
            try {
                val req = Request.Builder().url(page.imageUrl).get().build()
                imageClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw java.io.IOException("HTTP ${resp.code}")
                    }
                    FileOutputStream(partFile).use { out ->
                        resp.body.byteStream().copyTo(out)
                        out.flush()
                    }
                }
                if (verifyImageFile(partFile, ext)) {
                    if (finalFile.exists()) finalFile.delete()
                    if (partFile.renameTo(finalFile)) return true
                }
                partFile.delete()
            } catch (e: CancellationException) {
                partFile.delete()
                throw e
            } catch (e: Exception) {
                partFile.delete()
                MetaLog.w("Page ${page.index + 1} attempt $attempt failed for $galleryId", e)
            }
            if (DownloadConcurrencyPolicy.shouldRetry(attempt + 1)) {
                delay(DownloadConcurrencyPolicy.backoffDelayMs(attempt))
            }
        }
        return false
    }

    private fun verifyImageFile(file: File, ext: String): Boolean {
        if (!file.isFile || file.length() < 32L) return false
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return false
        if (ext == "jpg" || ext == "jpeg") {
            return runCatching {
                java.io.RandomAccessFile(file, "r").use { raf ->
                    raf.seek(file.length() - 2)
                    val b1 = raf.read()
                    val b2 = raf.read()
                    b1 == 0xFF && b2 == 0xD9
                }
            }.getOrDefault(true)
        }
        return true
    }

    private fun formatPageFileName(oneBasedPage: Int, ext: String): String {
        return String.format(Locale.US, "%03d.%s", oneBasedPage, ext)
    }

    private fun resolveRangeCount(totalPages: Int, rangeStart: Int, rangeEnd: Int): Int {
        if (totalPages <= 0) return 0
        if (rangeStart > 0 && rangeEnd >= rangeStart) {
            return (rangeEnd - rangeStart + 1).coerceAtMost(totalPages)
        }
        return totalPages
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
                        val bmp = BitmapFactory.decodeFile(page.localPath) ?: return@forEachIndexed
                        try {
                            val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                            val pdfPage = doc.startPage(pageInfo)
                            pdfPage.canvas.drawBitmap(bmp, 0f, 0f, null)
                            doc.finishPage(pdfPage)
                        } finally {
                            bmp.recycle()
                        }
                    }
                    FileOutputStream(outFile).use { doc.writeTo(it) }
                } finally {
                    doc.close()
                }
            } else {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
                    for (page in local.pageFiles) {
                        val f = page.localPath?.let(::File) ?: continue
                        if (!f.isFile) continue
                        zos.putNextEntry(ZipEntry(f.name))
                        FileInputStream(f).use { it.copyTo(zos) }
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
    }
}
