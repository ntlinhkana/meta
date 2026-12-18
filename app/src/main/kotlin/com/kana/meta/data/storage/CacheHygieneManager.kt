package com.kana.meta.data.storage

import android.content.Context
import androidx.compose.runtime.Immutable
import com.kana.meta.core.util.runSuspendCatching
import kotlinx.coroutines.Dispatchers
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
    private val protectedDownloadIdsProvider: suspend () -> Set<Int>
) {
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

    suspend fun runStartupSweep(): HygieneSweepReport = withContext(Dispatchers.IO) {
        sweepTempAndOrphansInternal(
            sharedPageMaxAgeMs = 6L * 3600_000L,
            sharedPageMaxFiles = 16,
            archivePageMaxAgeMs = 24L * 3600_000L,
            archivePageMaxFiles = 24,
            otaMaxAgeMs = 24L * 3600_000L,
            orphanPartMaxAgeMs = 24L * 3600_000L
        )
    }

    suspend fun sweepAllTempAndOrphansNow(): HygieneSweepReport = withContext(Dispatchers.IO) {
        sweepTempAndOrphansInternal(
            sharedPageMaxAgeMs = 0L,
            sharedPageMaxFiles = 0,
            archivePageMaxAgeMs = 0L,
            archivePageMaxFiles = 0,
            otaMaxAgeMs = 0L,
            orphanPartMaxAgeMs = 60_000L
        )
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
