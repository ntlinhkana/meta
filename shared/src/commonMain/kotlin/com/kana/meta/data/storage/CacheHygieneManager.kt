package com.kana.meta.data.storage

import androidx.compose.runtime.Immutable
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.cache.ManagedCoilDiskCache
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val managedCoilDiskCacheProvider: () -> ManagedCoilDiskCache? = { null },
    private val isCoilEvictionBlockedProvider: () -> Boolean = { false },
    private val isOtaUpdatesProtectedProvider: () -> Boolean = { false },
    private val imageCacheTtlMillisProvider: () -> Long = { 2L * 3_600_000L },
    private val maxImageCacheBytesProvider: () -> Long = { 640L * 1024L * 1024L },
    private val apiCacheExpiredPruner: (suspend (Long) -> HygieneSweepReport)? = null,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = { PlatformTime.currentTimeMillis() }
) {
    private val sweepMutex = Mutex()
    private val bgTaskLock = PlatformLock()
    private var bgHygieneJob: Job? = null

    @Volatile
    private var startupSweepJob: Job? = null

    fun isBackgroundHygieneDue(): Boolean = imageCacheTtlMillisProvider() > 0L

    fun startBackgroundHygiene(onComplete: (Boolean) -> Unit) {
        val job = bgTaskLock.withLock {
            bgHygieneJob?.cancel()
            val launched = scope.launch {
                val success = try {
                    sweepExpiredCaches()
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    false
                }
                onComplete(success)
            }
            bgHygieneJob = launched
            launched
        }
        job.invokeOnCompletion {
            bgTaskLock.withLock {
                if (bgHygieneJob === job) {
                    bgHygieneJob = null
                }
            }
        }
    }

    fun cancelBackgroundHygiene() {
        val job = bgTaskLock.withLock {
            val cur = bgHygieneJob
            bgHygieneJob = null
            cur
        }
        job?.cancel()
    }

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
            storageTree.recursiveSize(cacheDir / StorageTree.OTA_UPDATES_CACHE_DIR_NAME) +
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
            val now = clockMs()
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
                val legacyDir = cacheDir / "image_manager_disk_cache"
                if (runCatching { fs.exists(legacyDir) }.getOrDefault(false)) {
                    val legacySize = storageTree.recursiveSize(legacyDir)
                    PlatformFs.deleteRecursively(legacyDir)
                    if (!runCatching { fs.exists(legacyDir) }.getOrDefault(false)) {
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

            val sharedPageMaxAgeMs = if (ttlMs > 0L) minOf(ttlMs, 6L * 3_600_000L) else 6L * 3_600_000L
            val archivePageMaxAgeMs = if (ttlMs > 0L) minOf(ttlMs, 24L * 3_600_000L) else 24L * 3_600_000L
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

        val updateMeta = runCatching { fs.metadataOrNull(storageTree.updateFolder) }.getOrNull()
        if (updateMeta?.isDirectory == true) {
            for (f in runCatching { fs.list(storageTree.updateFolder) }.getOrDefault(emptyList())) {
                val fm = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
                if (fm.isRegularFile && (otaMaxAgeMs <= 0L || (now - PlatformFs.lastModifiedMillis(f)) >= otaMaxAgeMs)) {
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
            val otaCacheDir = cacheDir / StorageTree.OTA_UPDATES_CACHE_DIR_NAME
            val otaCacheMeta = runCatching { fs.metadataOrNull(otaCacheDir) }.getOrNull()
            if (otaCacheMeta?.isDirectory == true) {
                for (f in runCatching { fs.list(otaCacheDir) }.getOrDefault(emptyList())) {
                    val fm = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
                    if (fm.isRegularFile && (otaMaxAgeMs <= 0L || (now - PlatformFs.lastModifiedMillis(f)) >= otaMaxAgeMs)) {
                        deleteTracked(f)
                    }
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
