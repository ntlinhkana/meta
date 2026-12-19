package com.kana.meta.data.storage

import androidx.compose.runtime.Immutable
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import kotlin.concurrent.Volatile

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
    private val storageTree: StorageTree,
    private val databasePath: Path = PlatformPaths.databasePath,
    private val appSupportDir: Path = PlatformPaths.appSupportDir,
    private val cacheDir: Path = PlatformPaths.cacheDir,
    private val offlineLibraryBytesProvider: () -> Long = { 0L },
    private val protectedDownloadIdsProvider: suspend () -> Set<Int> = { emptySet() },
    private val liveArchiveCoverPathsProvider: () -> Set<String>? = { null },
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = { PlatformTime.currentTimeMillis() }
) {
    @Volatile
    private var startupSweepJob: Job? = null

    fun scheduleStartupHygiene(delayMs: Long = 4000L) {
        if (startupSweepJob?.isActive == true) return
        startupSweepJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            runSuspendCatching { runStartupSweep() }
        }
    }

    suspend fun computeBreakdown(): StorageBreakdownSnapshot = withContext(Dispatchers.IO) {
        val offlineBytes = offlineLibraryBytesProvider().coerceAtLeast(0L)
        val coilBytes = storageTree.recursiveSize(cacheDir / "coil_image_cache") +
            storageTree.recursiveSize(cacheDir / "image_manager_disk_cache")
        val apiBytes = storageTree.recursiveSize(cacheDir / "meta_api_cache")
        val archiveBytes = storageTree.recursiveSize(appSupportDir / ArchiveDocumentEngine.COVER_DIR_NAME) +
            storageTree.recursiveSize(cacheDir / ArchiveDocumentEngine.COVER_DIR_NAME) +
            storageTree.recursiveSize(cacheDir / ArchiveDocumentEngine.TEMP_PAGES_DIR_NAME)

        var dbAndStateBytes = 0L
        val dbDir = databasePath.parent
        val seenDbStatePaths = HashSet<String>(16)
        if (dbDir != null) {
            for (f in runCatching { fs.list(dbDir) }.getOrDefault(emptyList())) {
                val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
                if (meta.isRegularFile) {
                    val p = f.toString()
                    if (seenDbStatePaths.add(p) && isDatabaseOrStateFileName(f.name)) {
                        dbAndStateBytes += meta.size ?: 0L
                    }
                }
            }
        }
        for (f in runCatching { fs.list(appSupportDir) }.getOrDefault(emptyList())) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (meta.isRegularFile && isDatabaseOrStateFileName(f.name)) {
                val p = f.toString()
                if (seenDbStatePaths.add(p)) {
                    dbAndStateBytes += meta.size ?: 0L
                }
            }
        }

        val protectedIds = runSuspendCatching { protectedDownloadIdsProvider() }.getOrDefault(emptySet())
        val stagedBackupBytes = measureStagedBackupBytes(cacheDir, minAgeMillis = 0L)
        val tempBytes = storageTree.recursiveSize(cacheDir / "shared_pages") +
            storageTree.recursiveSize(storageTree.updateFolder) +
            storageTree.recursiveSize(cacheDir / "meta_updates") +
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
            otaMaxAgeMs = 7L * 24L * 3600_000L,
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
        val now = clockMs()
        var deletedCount = 0
        var reclaimed = 0L

        fun deleteTracked(target: Path) {
            val size = storageTree.recursiveSize(target)
            val meta = runCatching { fs.metadataOrNull(target) }.getOrNull() ?: return
            val ok = if (meta.isDirectory) {
                PlatformFs.deleteRecursively(target)
                !fs.exists(target)
            } else {
                runCatching {
                    fs.delete(target, mustExist = false)
                    !fs.exists(target)
                }.getOrDefault(false)
            }
            if (ok) {
                deletedCount++
                reclaimed += size
            }
        }

        val sharedRes = pruneFlatCacheDir(cacheDir / "shared_pages", now, sharedPageMaxAgeMs, sharedPageMaxFiles)
        deletedCount += sharedRes.deletedFileCount
        reclaimed += sharedRes.reclaimedBytes

        val archPageRes = pruneFlatCacheDir(
            cacheDir / ArchiveDocumentEngine.TEMP_PAGES_DIR_NAME,
            now,
            archivePageMaxAgeMs,
            archivePageMaxFiles
        )
        deletedCount += archPageRes.deletedFileCount
        reclaimed += archPageRes.reclaimedBytes

        val liveCovers = runCatching { liveArchiveCoverPathsProvider() }.getOrNull()
        if (liveCovers != null) {
            deletedCount += ArchiveDocumentEngine.pruneOrphanArchiveCovers(appSupportDir, liveCovers, fs)
            deletedCount += ArchiveDocumentEngine.pruneOrphanArchiveCovers(cacheDir, liveCovers, fs)
        }

        for (f in runCatching { fs.list(cacheDir / "meta_api_cache") }.getOrDefault(emptyList())) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (meta.isRegularFile && f.name.endsWith(".tmp") && (now - PlatformFs.lastModifiedMillis(f)) >= 60_000L) {
                deleteTracked(f)
            }
        }
        for (f in runCatching { fs.list(appSupportDir) }.getOrDefault(emptyList())) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (meta.isRegularFile && f.name.endsWith(".tmp") && (now - PlatformFs.lastModifiedMillis(f)) >= 60_000L) {
                deleteTracked(f)
            }
        }

        val backupStageMaxAge = if (otaMaxAgeMs <= 0L) 60_000L else 3600_000L
        for (f in runCatching { fs.list(cacheDir) }.getOrDefault(emptyList())) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (meta.isRegularFile && isStagedBackupTempFile(f.name) &&
                (now - PlatformFs.lastModifiedMillis(f)) >= backupStageMaxAge
            ) {
                deleteTracked(f)
            }
        }

        for (otaDir in listOf(storageTree.updateFolder, cacheDir / "meta_updates")) {
            val otaMeta = runCatching { fs.metadataOrNull(otaDir) }.getOrNull() ?: continue
            if (!otaMeta.isDirectory) continue
            for (f in runCatching { fs.list(otaDir) }.getOrDefault(emptyList())) {
                val fm = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
                if (fm.isRegularFile && (otaMaxAgeMs <= 0L || (now - PlatformFs.lastModifiedMillis(f)) >= otaMaxAgeMs)) {
                    deleteTracked(f)
                }
            }
        }

        val protectedIds = runSuspendCatching { protectedDownloadIdsProvider() }.getOrDefault(emptySet())
        val dlDir = storageTree.downloadFolder
        if (runCatching { fs.metadataOrNull(dlDir)?.isDirectory == true }.getOrDefault(false)) {
            for (child in runCatching { fs.list(dlDir) }.getOrDefault(emptyList())) {
                val childMeta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
                val name = child.name
                val age = now - PlatformFs.lastModifiedMillis(child)
                if (childMeta.isDirectory && name.startsWith(".staging_")) {
                    val stagingId = name.removePrefix(".staging_").toIntOrNull() ?: -1
                    if (stagingId !in protectedIds && age >= orphanPartMaxAgeMs) {
                        deleteTracked(child)
                    }
                } else if (childMeta.isRegularFile && (name.endsWith(".part", ignoreCase = true) || name.endsWith(".part.meta", ignoreCase = true) || name.endsWith(".tmp", ignoreCase = true))) {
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
        dir: Path,
        nowMs: Long,
        maxAgeMs: Long,
        maxRemainingFiles: Int
    ): HygieneSweepReport {
        if (runCatching { fs.metadataOrNull(dir)?.isDirectory != true }.getOrDefault(true)) {
            return HygieneSweepReport()
        }
        val files = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            .filter { runCatching { fs.metadataOrNull(it)?.isRegularFile == true }.getOrDefault(false) }
            .toMutableList()
        var deleted = 0
        var bytes = 0L

        val iter = files.iterator()
        while (iter.hasNext()) {
            val f = iter.next()
            val age = nowMs - PlatformFs.lastModifiedMillis(f)
            if (maxAgeMs <= 0L || age >= maxAgeMs) {
                val len = runCatching { fs.metadataOrNull(f)?.size ?: 0L }.getOrDefault(0L)
                if (runCatching { fs.delete(f, mustExist = false); !fs.exists(f) }.getOrDefault(false)) {
                    deleted++
                    bytes += len
                    iter.remove()
                }
            }
        }

        if (files.size > maxRemainingFiles) {
            files.sortBy { PlatformFs.lastModifiedMillis(it) }
            val excess = files.size - maxRemainingFiles
            for (i in 0 until excess) {
                val f = files[i]
                val len = runCatching { fs.metadataOrNull(f)?.size ?: 0L }.getOrDefault(0L)
                if (runCatching { fs.delete(f, mustExist = false); !fs.exists(f) }.getOrDefault(false)) {
                    deleted++
                    bytes += len
                }
            }
        }
        return HygieneSweepReport(deletedFileCount = deleted, reclaimedBytes = bytes)
    }

    private fun measureOrphanStagingBytes(protectedIds: Set<Int>, minAgeMillis: Long): Long {
        val dlDir = storageTree.downloadFolder
        if (runCatching { fs.metadataOrNull(dlDir)?.isDirectory != true }.getOrDefault(true)) return 0L
        val now = clockMs()
        var sum = 0L
        for (child in runCatching { fs.list(dlDir) }.getOrDefault(emptyList())) {
            val meta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
            val name = child.name
            val age = now - PlatformFs.lastModifiedMillis(child)
            if (age < minAgeMillis) continue
            if (meta.isDirectory && name.startsWith(".staging_")) {
                val id = name.removePrefix(".staging_").toIntOrNull() ?: -1
                if (id !in protectedIds) sum += storageTree.recursiveSize(child)
            } else if (meta.isRegularFile && (name.endsWith(".part", ignoreCase = true) || name.endsWith(".part.meta", ignoreCase = true) || name.endsWith(".tmp", ignoreCase = true))) {
                val matchesProtected = protectedIds.any { id -> name.contains("[$id]") }
                if (!matchesProtected) sum += meta.size ?: 0L
            }
        }
        return sum
    }

    private fun measureStagedBackupBytes(dir: Path, minAgeMillis: Long): Long {
        val now = clockMs()
        var sum = 0L
        for (f in runCatching { fs.list(dir) }.getOrDefault(emptyList())) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (meta.isRegularFile && isStagedBackupTempFile(f.name) &&
                (now - PlatformFs.lastModifiedMillis(f)) >= minAgeMillis
            ) {
                sum += meta.size ?: 0L
            }
        }
        return sum
    }

    private fun isDatabaseOrStateFileName(name: String): Boolean {
        return name.startsWith("Entries.db") ||
            name.startsWith("meta_") ||
            name.endsWith(".json") ||
            name.endsWith(".bin")
    }

    private fun isStagedBackupTempFile(name: String): Boolean {
        return name.endsWith(".zip", ignoreCase = true) && (
            name.startsWith("meta_import_") ||
                name.startsWith("meta_import_preview_") ||
                name.startsWith("meta_import_stage_") ||
                name.startsWith("meta_backup_stage_") ||
                name.startsWith("meta_autobackup_stage_")
            )
    }
}
