package com.kana.meta.data.storage

import android.content.Context
import androidx.compose.runtime.Immutable
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.cache.ManagedCoilDiskCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

@Immutable
data class StorageBreakdownSnapshot(
    val offlineLibraryBytes: Long = 0L,
    val coilImageCacheBytes: Long = 0L,
    val apiMetadataCacheBytes: Long = 0L,
    val archiveCacheBytes: Long = 0L,
    val databaseAndStateBytes: Long = 0L,
    val tempAndOrphanBytes: Long = 0L
) {
    val totalManagedCacheBytes: Long
        get() = coilImageCacheBytes + apiMetadataCacheBytes + archiveCacheBytes + tempAndOrphanBytes

    val grandTotalBytes: Long
        get() = offlineLibraryBytes + totalManagedCacheBytes + databaseAndStateBytes
}

@Immutable
data class HygieneSweepReport(
    val deletedFileCount: Int = 0,
    val reclaimedBytes: Long = 0L
)

class CacheHygieneManager(
    private val appContext: Context,
    private val storageTree: StorageTree,
    private val offlineLibraryBytesProvider: () -> Long,
    private val protectedDownloadIdsProvider: suspend () -> Set<Int>,
    private val managedCoilDiskCacheProvider: (() -> ManagedCoilDiskCache?) = { null },
    private val isCoilEvictionBlockedProvider: () -> Boolean = { false },
    private val isOtaUpdatesProtectedProvider: () -> Boolean = { false },
    private val imageCacheTtlMillisProvider: () -> Long = { 2L * 3_600_000L },
    private val maxImageCacheBytesProvider: () -> Long = { 640L * 1024L * 1024L },
    private val apiCacheExpiredPruner: (suspend (Long) -> HygieneSweepReport)? = null
) {
    private val sweepMutex = Mutex()
    suspend fun computeBreakdown(): StorageBreakdownSnapshot = withContext(Dispatchers.IO) {
        val cacheDir = appContext.cacheDir
        val filesDir = appContext.filesDir
        val dbDir = appContext.getDatabasePath("Entries.db").parentFile

        val offlineBytes = offlineLibraryBytesProvider().coerceAtLeast(0L)
        val coilBytes = storageTree.recursiveSize(File(cacheDir, "coil_image_cache")) +
            storageTree.recursiveSize(File(cacheDir, "image_manager_disk_cache"))
        val apiBytes = storageTree.recursiveSize(File(cacheDir, "meta_api_cache"))
        val archiveBytes = storageTree.recursiveSize(File(filesDir, "meta_archive_covers")) +
            storageTree.recursiveSize(File(cacheDir, "meta_archive_covers")) +
            storageTree.recursiveSize(File(cacheDir, "meta_archive_pages"))

        var dbAndStateBytes = 0L
        dbDir?.listFiles()?.forEach { f ->
            if (f.isFile) dbAndStateBytes += f.length()
        }
        filesDir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.startsWith("meta_") || f.name.endsWith(".json") || f.name.endsWith(".bin"))) {
                dbAndStateBytes += f.length()
            }
        }

        val protectedIds = runSuspendCatching { protectedDownloadIdsProvider() }.getOrDefault(emptySet())
        val stagedBackupBytes = measureStagedBackupBytes(cacheDir, minAgeMillis = 0L)
        val tempBytes = storageTree.recursiveSize(File(cacheDir, "shared_pages")) +
            storageTree.recursiveSize(storageTree.updateFolder) +
            storageTree.recursiveSize(File(cacheDir, StorageTree.OTA_UPDATES_CACHE_DIR_NAME)) +
            measureOrphanStagingBytes(protectedIds, minAgeMillis = 0L) +
            stagedBackupBytes

        StorageBreakdownSnapshot(
            offlineLibraryBytes = offlineBytes,
            coilImageCacheBytes = coilBytes,
            apiMetadataCacheBytes = apiBytes,
            archiveCacheBytes = archiveBytes,
            databaseAndStateBytes = dbAndStateBytes,
            tempAndOrphanBytes = tempBytes
        )
    }

    suspend fun sweepExpiredCaches(): HygieneSweepReport = withContext(Dispatchers.IO) {
        sweepMutex.withLock {
            val now = System.currentTimeMillis()
            val ttlMs = imageCacheTtlMillisProvider().coerceAtLeast(0L)
            val maxBytes = maxImageCacheBytesProvider().coerceAtLeast(1L)
            var deletedCount = 0
            var reclaimedBytes = 0L

            val coilBlocked = try {
                isCoilEvictionBlockedProvider()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                true
            }
            if (!coilBlocked) {
                val managed = try {
                    managedCoilDiskCacheProvider()
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    null
                }
                if (managed != null) {
                    try {
                        val beforeBytes = managed.size
                        val evictedCount = managed.evictExpiredAndTrim(
                            nowMs = now,
                            ttlMs = ttlMs,
                            maxBytes = maxBytes,
                            allowFullClearFallback = true
                        )
                        val afterBytes = managed.size
                        if (evictedCount > 0) {
                            deletedCount += evictedCount
                        }
                        reclaimedBytes += (beforeBytes - afterBytes).coerceAtLeast(0L)
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                    }
                }
                val legacyDir = File(appContext.cacheDir, "image_manager_disk_cache")
                if (legacyDir.exists()) {
                    val legacySize = storageTree.recursiveSize(legacyDir)
                    if (legacyDir.deleteRecursively()) {
                        deletedCount++
                        reclaimedBytes += legacySize
                    }
                }
            }

            val apiPruner = apiCacheExpiredPruner
            if (apiPruner != null) {
                val apiMaxAgeMs = if (ttlMs > 0L) {
                    maxOf(ttlMs, ApiCachePolicy.DEFAULT_TTL_MS)
                } else {
                    24L * 3_600_000L
                }
                val apiReport = try {
                    apiPruner.invoke(apiMaxAgeMs)
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    HygieneSweepReport()
                }
                deletedCount += apiReport.deletedFileCount
                reclaimedBytes += apiReport.reclaimedBytes
            }

            val sharedPageMaxAgeMs = if (ttlMs > 0L) {
                minOf(ttlMs, 6L * 3_600_000L)
            } else {
                6L * 3_600_000L
            }
            val archivePageMaxAgeMs = if (ttlMs > 0L) {
                minOf(ttlMs, 24L * 3_600_000L)
            } else {
                24L * 3_600_000L
            }
            val tempReport = sweepTempAndOrphansInternal(
                sharedPageMaxAgeMs = sharedPageMaxAgeMs,
                sharedPageMaxFiles = 16,
                archivePageMaxAgeMs = archivePageMaxAgeMs,
                archivePageMaxFiles = 24,
                otaMaxAgeMs = 24L * 3_600_000L,
                orphanPartMaxAgeMs = 24L * 3_600_000L
            )
            deletedCount += tempReport.deletedFileCount
            reclaimedBytes += tempReport.reclaimedBytes

            HygieneSweepReport(
                deletedFileCount = deletedCount,
                reclaimedBytes = reclaimedBytes
            )
        }
    }

    suspend fun runStartupSweep(): HygieneSweepReport = sweepExpiredCaches()

    suspend fun sweepAllTempAndOrphansNow(): HygieneSweepReport = withContext(Dispatchers.IO) {
        sweepMutex.withLock {
            sweepTempAndOrphansInternal(
                sharedPageMaxAgeMs = 0L,
                sharedPageMaxFiles = 0,
                archivePageMaxAgeMs = 0L,
                archivePageMaxFiles = 0,
                otaMaxAgeMs = 0L,
                orphanPartMaxAgeMs = 60_000L
            )
        }
    }

    private suspend fun sweepTempAndOrphansInternal(
        sharedPageMaxAgeMs: Long,
        sharedPageMaxFiles: Int,
        archivePageMaxAgeMs: Long,
        archivePageMaxFiles: Int,
        otaMaxAgeMs: Long,
        orphanPartMaxAgeMs: Long
    ): HygieneSweepReport {
        val now = System.currentTimeMillis()
        var deletedCount = 0
        var reclaimed = 0L

        fun deleteTracked(target: File) {
            val size = storageTree.recursiveSize(target)
            val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
            if (ok) {
                deletedCount++
                reclaimed += size
            }
        }

        val cacheDir = appContext.cacheDir
        val sharedRes = pruneFlatCacheDir(File(cacheDir, "shared_pages"), now, sharedPageMaxAgeMs, sharedPageMaxFiles)
        deletedCount += sharedRes.deletedFileCount
        reclaimed += sharedRes.reclaimedBytes

        val archPageRes = pruneFlatCacheDir(File(cacheDir, "meta_archive_pages"), now, archivePageMaxAgeMs, archivePageMaxFiles)
        deletedCount += archPageRes.deletedFileCount
        reclaimed += archPageRes.reclaimedBytes

        File(cacheDir, "meta_api_cache").listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".tmp") && (now - f.lastModified()) >= 60_000L) {
                deleteTracked(f)
            }
        }
        appContext.filesDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".tmp") && (now - f.lastModified()) >= 60_000L) {
                deleteTracked(f)
            }
        }
        val backupStageMaxAge = if (otaMaxAgeMs <= 0L) 60_000L else 3600_000L
        cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && isStagedBackupTempFile(f.name) && (now - f.lastModified()) >= backupStageMaxAge) {
                deleteTracked(f)
            }
        }

        val updateDir = storageTree.updateFolder
        if (updateDir.isDirectory) {
            updateDir.listFiles()?.forEach { f ->
                if (f.isFile && (otaMaxAgeMs <= 0L || (now - f.lastModified()) >= otaMaxAgeMs)) {
                    deleteTracked(f)
                }
            }
        }

        val otaProtected = try {
            isOtaUpdatesProtectedProvider()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            true
        }
        if (!otaProtected) {
            val otaCacheDir = File(cacheDir, StorageTree.OTA_UPDATES_CACHE_DIR_NAME)
            if (otaCacheDir.isDirectory) {
                otaCacheDir.listFiles()?.forEach { f ->
                    if (f.isFile && (otaMaxAgeMs <= 0L || (now - f.lastModified()) >= otaMaxAgeMs)) {
                        deleteTracked(f)
                    }
                }
            }
        }

        val protectedIds = runSuspendCatching { protectedDownloadIdsProvider() }.getOrDefault(emptySet())
        val dlDir = storageTree.downloadFolder
        if (dlDir.isDirectory && dlDir.canWrite()) {
            dlDir.listFiles()?.forEach { child ->
                val name = child.name
                if (child.isDirectory && name.startsWith(".staging_")) {
                    val stagingId = name.removePrefix(".staging_").toIntOrNull() ?: -1
                    val age = now - child.lastModified()
                    if (stagingId !in protectedIds && age >= orphanPartMaxAgeMs) {
                        deleteTracked(child)
                    }
                } else if (child.isFile && (name.endsWith(".part") || name.endsWith(".part.meta") || name.endsWith(".tmp"))) {
                    val age = now - child.lastModified()
                    val matchesProtected = protectedIds.any { id -> name.contains("[$id]") }
                    if (!matchesProtected && age >= orphanPartMaxAgeMs) {
                        deleteTracked(child)
                    }
                }
            }
        }

        return HygieneSweepReport(deletedFileCount = deletedCount, reclaimedBytes = reclaimed)
    }

    private fun pruneFlatCacheDir(
        dir: File,
        nowMs: Long,
        maxAgeMs: Long,
        maxRemainingFiles: Int
    ): HygieneSweepReport {
        if (!dir.isDirectory) return HygieneSweepReport()
        val files = dir.listFiles()?.filter { it.isFile }?.toMutableList() ?: return HygieneSweepReport()
        var deleted = 0
        var bytes = 0L

        val iter = files.iterator()
        while (iter.hasNext()) {
            val f = iter.next()
            if (maxAgeMs <= 0L || (nowMs - f.lastModified()) >= maxAgeMs) {
                val len = f.length()
                if (f.delete()) {
                    deleted++
                    bytes += len
                    iter.remove()
                }
            }
        }

        if (files.size > maxRemainingFiles) {
            files.sortBy { it.lastModified() }
            val excess = files.size - maxRemainingFiles
            for (i in 0 until excess) {
                val f = files[i]
                val len = f.length()
                if (f.delete()) {
                    deleted++
                    bytes += len
                }
            }
        }
        return HygieneSweepReport(deletedFileCount = deleted, reclaimedBytes = bytes)
    }

    private fun measureOrphanStagingBytes(protectedIds: Set<Int>, minAgeMillis: Long): Long {
        val dlDir = storageTree.downloadFolder
        if (!dlDir.isDirectory || !dlDir.canRead()) return 0L
        val now = System.currentTimeMillis()
        var sum = 0L
        dlDir.listFiles()?.forEach { child ->
            val name = child.name
            val age = now - child.lastModified()
            if (age < minAgeMillis) return@forEach
            if (child.isDirectory && name.startsWith(".staging_")) {
                val id = name.removePrefix(".staging_").toIntOrNull() ?: -1
                if (id !in protectedIds) sum += storageTree.recursiveSize(child)
            } else if (child.isFile && (name.endsWith(".part") || name.endsWith(".part.meta") || name.endsWith(".tmp"))) {
                val matchesProtected = protectedIds.any { id -> name.contains("[$id]") }
                if (!matchesProtected) sum += child.length()
            }
        }
        return sum
    }

    private fun isStagedBackupTempFile(name: String): Boolean {
        return name.endsWith(".zip", ignoreCase = true) && (
            name.startsWith("meta_import_preview_") ||
                name.startsWith("meta_import_stage_") ||
                name.startsWith("meta_backup_stage_") ||
                name.startsWith("meta_autobackup_stage_")
            )
    }

    private fun measureStagedBackupBytes(cacheDir: File, minAgeMillis: Long): Long {
        val now = System.currentTimeMillis()
        var sum = 0L
        cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && isStagedBackupTempFile(f.name) && (now - f.lastModified()) >= minAgeMillis) {
                sum += f.length()
            }
        }
        return sum
    }
}
