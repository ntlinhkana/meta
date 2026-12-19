package com.kana.meta.data.cache

import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import com.kana.meta.core.util.MetaLog
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.Path
import kotlin.concurrent.Volatile
import kotlin.coroutines.coroutineContext

class ImageCacheTtlIndex(
    private val indexPath: Path,
    private val coilCacheDir: Path,
    private val ioScope: CoroutineScope,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val clockMs: () -> Long = { PlatformTime.currentTimeMillis() }
) {
    private data class LoadedIndex(
        val lastActivityMs: Long,
        val pairs: List<Pair<String, Long>>
    )

    private val mapLock = PlatformLock()
    private val entries = LinkedHashMap<String, Long>(256)
    private val flushLock = PlatformLock()
    private val flushMutex = Mutex()
    private var pendingFlushJob: Job? = null
    private var dirty: Boolean = false

    @Volatile
    var lastActivityEpochMs: Long = 0L

    @Volatile
    var hasLegacyUntrackedEntries: Boolean = false

    val entryCount: Int
        get() = mapLock.withLock { entries.size }

    fun loadFromDiskSync() {
        val loaded = readIndexFileOrNull()
        if (loaded != null) {
            mapLock.withLock {
                entries.clear()
                for ((key, ts) in loaded.pairs) {
                    entries.remove(key)
                    entries[key] = ts
                }
                lastActivityEpochMs = loaded.lastActivityMs
                hasLegacyUntrackedEntries = false
                dirty = false
            }
            return
        }
        val legacyNewestMtime = scanLegacyCacheNewestMtime()
        mapLock.withLock {
            entries.clear()
            if (legacyNewestMtime > 0L) {
                lastActivityEpochMs = legacyNewestMtime
                hasLegacyUntrackedEntries = true
            } else {
                lastActivityEpochMs = 0L
                hasLegacyUntrackedEntries = false
            }
            dirty = false
        }
    }

    fun touch(key: String, nowMs: Long = clockMs()) {
        if (key.isEmpty()) return
        mapLock.withLock {
            entries.remove(key)
            entries[key] = nowMs
            if (nowMs > lastActivityEpochMs) {
                lastActivityEpochMs = nowMs
            }
            dirty = true
        }
        scheduleDebouncedFlush(FLUSH_DEBOUNCE_MS)
    }

    fun remove(key: String) {
        if (key.isEmpty()) return
        val removed = mapLock.withLock {
            val prev = entries.remove(key)
            if (prev != null) {
                dirty = true
                true
            } else {
                false
            }
        }
        if (removed) {
            scheduleDebouncedFlush(FLUSH_DEBOUNCE_MS)
        }
    }

    fun clear() {
        mapLock.withLock {
            entries.clear()
            lastActivityEpochMs = 0L
            hasLegacyUntrackedEntries = false
            dirty = true
        }
        scheduleDebouncedFlush(0L)
    }

    fun expiredKeys(nowMs: Long, ttlMs: Long): List<String> {
        if (ttlMs <= 0L) return emptyList()
        return mapLock.withLock {
            if (entries.isEmpty()) return@withLock emptyList()
            val expired = ArrayList<String>()
            for ((key, ts) in entries) {
                if (nowMs - ts >= ttlMs) {
                    expired.add(key)
                }
            }
            expired
        }
    }

    fun oldestKeys(limit: Int = Int.MAX_VALUE): List<String> {
        if (limit <= 0) return emptyList()
        return mapLock.withLock {
            if (entries.isEmpty()) return@withLock emptyList()
            val cap = minOf(limit, entries.size)
            val oldest = ArrayList<String>(cap)
            for (key in entries.keys) {
                oldest.add(key)
                if (oldest.size >= cap) break
            }
            oldest
        }
    }

    suspend fun flushNow() {
        withContext(Dispatchers.IO + NonCancellable) {
            flushMutex.withLock {
                val snapshot: ArrayList<Pair<String, Long>>
                val snapLastActivity: Long
                val shouldWrite = mapLock.withLock {
                    if (!dirty) {
                        snapshot = ArrayList(0)
                        snapLastActivity = lastActivityEpochMs
                        false
                    } else {
                        snapshot = ArrayList(entries.size)
                        for ((key, ts) in entries) {
                            snapshot.add(key to ts)
                        }
                        snapLastActivity = lastActivityEpochMs
                        dirty = false
                        true
                    }
                }
                if (!shouldWrite) return@withLock
                try {
                    val buf = Buffer()
                    buf.write(MAGIC_BYTES)
                    buf.writeInt(FORMAT_VERSION)
                    buf.writeLong(snapLastActivity)
                    buf.writeInt(snapshot.size)
                    for ((key, ts) in snapshot) {
                        val keyBytes = key.encodeToByteArray()
                        buf.writeInt(keyBytes.size)
                        buf.write(keyBytes)
                        buf.writeLong(ts)
                    }
                    PlatformFs.atomicWriteBytes(indexPath, buf.readByteArray())
                    runCatching { PlatformFs.setExcludedFromBackup(indexPath, true) }
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    mapLock.withLock { dirty = true }
                    MetaLog.w("ImageCacheTtlIndex flush failed", e)
                }
            }
        }
    }

    private fun scheduleDebouncedFlush(delayMs: Long) {
        flushLock.withLock {
            if (delayMs <= 0L) {
                pendingFlushJob?.cancel()
                pendingFlushJob = launchFlushJobLocked(0L)
                return
            }
            if (pendingFlushJob?.isActive == true) {
                return
            }
            pendingFlushJob = launchFlushJobLocked(delayMs)
        }
    }

    private fun launchFlushJobLocked(delayMs: Long): Job {
        return ioScope.launch {
            if (delayMs > 0L) {
                delay(delayMs)
            }
            flushNow()
            val self = coroutineContext[Job]
            flushLock.withLock {
                if (pendingFlushJob === self) {
                    pendingFlushJob = null
                    val stillDirty = mapLock.withLock { dirty }
                    if (stillDirty) {
                        pendingFlushJob = launchFlushJobLocked(FLUSH_DEBOUNCE_MS)
                    }
                }
            }
        }
    }

    private fun readIndexFileOrNull(): LoadedIndex? {
        val meta = runCatching { fs.metadataOrNull(indexPath) }.getOrNull() ?: return null
        if (!meta.isRegularFile) return null
        return try {
            val bytes = fs.read(indexPath) { readByteArray() }
            if (bytes.size < 20) return null
            val buf = Buffer().write(bytes)
            val magic = buf.readByteArray(MAGIC_BYTES.size.toLong())
            if (!magic.contentEquals(MAGIC_BYTES)) return null
            val version = buf.readInt()
            if (version != FORMAT_VERSION) return null
            val savedLastActivity = buf.readLong()
            if (savedLastActivity < 0L) return null
            val count = buf.readInt()
            if (count < 0 || count > MAX_REASONABLE_ENTRY_COUNT) return null
            val pairs = ArrayList<Pair<String, Long>>(minOf(count, 4096))
            var maxEntryTs = 0L
            repeat(count) {
                if (buf.size < 4L) return null
                val keyLen = buf.readInt()
                if (keyLen <= 0 || keyLen > MAX_KEY_BYTES || buf.size < keyLen.toLong() + 8L) return null
                val key = buf.readUtf8(keyLen.toLong())
                val ts = buf.readLong()
                if (ts > 0L) {
                    pairs.add(key to ts)
                    if (ts > maxEntryTs) maxEntryTs = ts
                }
            }
            pairs.sortBy { it.second }
            LoadedIndex(
                lastActivityMs = maxOf(savedLastActivity, maxEntryTs),
                pairs = pairs
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            null
        }
    }

    private fun scanLegacyCacheNewestMtime(): Long {
        val list = runCatching { fs.listOrNull(coilCacheDir) }.getOrNull() ?: return 0L
        var newest = 0L
        for (p in list) {
            val m = PlatformFs.lastModifiedMillis(p)
            if (m > newest) newest = m
        }
        return newest
    }

    companion object {
        const val FILE_NAME: String = "coil_ttl_index.mttl"
        private val MAGIC_BYTES: ByteArray = byteArrayOf('M'.code.toByte(), 'T'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte())
        private const val FORMAT_VERSION: Int = 1
        private const val FLUSH_DEBOUNCE_MS: Long = 2_500L
        private const val MAX_REASONABLE_ENTRY_COUNT: Int = 500_000
        private const val MAX_KEY_BYTES: Int = 65_536
    }
}

@OptIn(ExperimentalCoilApi::class)
class ManagedCoilDiskCache(
    private val delegate: DiskCache,
    val ttlIndex: ImageCacheTtlIndex,
    private val maxSizeBytesProvider: () -> Long,
    private val trimScope: CoroutineScope,
    private val clockMs: () -> Long = { PlatformTime.currentTimeMillis() }
) : DiskCache {
    private data class TrimResult(
        val evictedCount: Int,
        val indexMutated: Boolean
    )

    private val trimMutex = Mutex()
    private val trimScheduleLock = PlatformLock()
    private var pendingTrimJob: Job? = null

    override val size: Long
        get() = delegate.size

    override val maxSize: Long
        get() = maxSizeBytesProvider().coerceAtLeast(1L)

    override val directory: Path
        get() = delegate.directory

    override val fileSystem: FileSystem
        get() = delegate.fileSystem

    override fun openSnapshot(key: String): DiskCache.Snapshot? {
        val snap = delegate.openSnapshot(key) ?: return null
        ttlIndex.touch(key, clockMs())
        return TrackingSnapshot(key, snap)
    }

    override fun openEditor(key: String): DiskCache.Editor? {
        val editor = delegate.openEditor(key) ?: return null
        return TrackingEditor(key, editor)
    }

    override fun remove(key: String): Boolean {
        ttlIndex.remove(key)
        return delegate.remove(key)
    }

    override fun clear() {
        delegate.clear()
        ttlIndex.clear()
    }

    override fun shutdown() {
        delegate.shutdown()
    }

    suspend fun evictExpiredAndTrim(
        nowMs: Long = clockMs(),
        ttlMs: Long,
        maxBytes: Long,
        allowFullClearFallback: Boolean
    ): Int = withContext(Dispatchers.IO) {
        trimMutex.withLock {
            if (ttlMs > 0L &&
                allowFullClearFallback &&
                ttlIndex.lastActivityEpochMs > 0L &&
                (nowMs - ttlIndex.lastActivityEpochMs) >= ttlMs &&
                safeDelegateSize() > 0L
            ) {
                val prevEntries = ttlIndex.entryCount
                runCatching { clear() }.onFailure { e ->
                    if (e is CancellationException) throw e
                }
                ttlIndex.flushNow()
                return@withLock maxOf(1, prevEntries)
            }

            var evictedCount = 0
            var indexMutated = false

            if (ttlMs > 0L) {
                val expired = ttlIndex.expiredKeys(nowMs, ttlMs)
                for (key in expired) {
                    coroutineContext.ensureActive()
                    indexMutated = true
                    val removed = runCatching { remove(key) }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        false
                    }
                    if (removed) evictedCount++
                }
            }

            val trimResult = trimToMaxBytesLocked(maxBytes, allowFullClearFallback)
            evictedCount += trimResult.evictedCount
            if (trimResult.indexMutated) {
                indexMutated = true
            }

            if (indexMutated) {
                ttlIndex.flushNow()
            }
            evictedCount
        }
    }

    suspend fun trimToMaxBytes(
        maxBytes: Long,
        allowFullClearFallback: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        trimMutex.withLock {
            val result = trimToMaxBytesLocked(maxBytes, allowFullClearFallback)
            if (result.indexMutated) {
                ttlIndex.flushNow()
            }
            result.evictedCount
        }
    }

    private suspend fun trimToMaxBytesLocked(
        maxBytes: Long,
        allowFullClearFallback: Boolean
    ): TrimResult {
        val cap = maxBytes.coerceAtLeast(1L)
        if (safeDelegateSize() <= cap) {
            return TrimResult(evictedCount = 0, indexMutated = false)
        }
        var evictedCount = 0
        var indexMutated = false
        val oldest = ttlIndex.oldestKeys()
        for (key in oldest) {
            coroutineContext.ensureActive()
            if (safeDelegateSize() <= cap) break
            indexMutated = true
            val removed = runCatching { remove(key) }.getOrElse { e ->
                if (e is CancellationException) throw e
                false
            }
            if (removed) evictedCount++
        }
        if (ttlIndex.entryCount == 0 && safeDelegateSize() > cap && allowFullClearFallback) {
            runCatching { clear() }.onFailure { e ->
                if (e is CancellationException) throw e
            }
            indexMutated = true
            evictedCount = maxOf(1, evictedCount + 1)
        }
        return TrimResult(evictedCount = evictedCount, indexMutated = indexMutated)
    }

    private fun onEntryCommitted(key: String) {
        ttlIndex.touch(key, clockMs())
        scheduleTrimIfNeeded()
    }

    private fun scheduleTrimIfNeeded() {
        val limit = maxSizeBytesProvider().coerceAtLeast(1L)
        if (safeDelegateSize() <= limit) return
        trimScheduleLock.withLock {
            if (pendingTrimJob?.isActive == true) return
            pendingTrimJob = trimScope.launch(Dispatchers.IO) {
                try {
                    delay(TRIM_COALESCE_DELAY_MS)
                    val targetLimit = maxSizeBytesProvider().coerceAtLeast(1L)
                    runCatching {
                        trimToMaxBytes(maxBytes = targetLimit, allowFullClearFallback = false)
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                    }
                } finally {
                    val self = coroutineContext[Job]
                    trimScheduleLock.withLock {
                        if (pendingTrimJob === self) {
                            pendingTrimJob = null
                        }
                    }
                }
            }
        }
    }

    private fun safeDelegateSize(): Long = runCatching { delegate.size }.getOrElse { e ->
        if (e is CancellationException) throw e
        0L
    }

    private inner class TrackingSnapshot(
        private val key: String,
        private val inner: DiskCache.Snapshot
    ) : DiskCache.Snapshot by inner {
        override fun closeAndOpenEditor(): DiskCache.Editor? {
            val editor = inner.closeAndOpenEditor() ?: return null
            return TrackingEditor(key, editor)
        }
    }

    private inner class TrackingEditor(
        private val key: String,
        private val inner: DiskCache.Editor
    ) : DiskCache.Editor by inner {
        override fun commit() {
            inner.commit()
            onEntryCommitted(key)
        }

        override fun commitAndOpenSnapshot(): DiskCache.Snapshot? {
            val snap = inner.commitAndOpenSnapshot() ?: return null
            onEntryCommitted(key)
            return TrackingSnapshot(key, snap)
        }
    }

    companion object {
        private const val TRIM_COALESCE_DELAY_MS: Long = 1_500L
    }
}
