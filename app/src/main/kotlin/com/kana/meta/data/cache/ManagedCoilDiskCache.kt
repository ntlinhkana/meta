package com.kana.meta.data.cache

import coil3.disk.DiskCache
import com.kana.meta.core.util.MetaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

class ImageCacheTtlIndex(
    private val indexFile: File,
    private val coilCacheDir: File,
    private val ioScope: CoroutineScope
) {
    private data class LoadedIndex(
        val lastActivityMs: Long,
        val pairs: List<Pair<String, Long>>
    )

    private val mapLock = Any()
    private val entries = LinkedHashMap<String, Long>(256, 0.75f, true)
    private val flushLock = Any()
    private val flushMutex = Mutex()
    private var pendingFlushJob: Job? = null
    private var dirty: Boolean = false

    @Volatile
    var lastActivityEpochMs: Long = 0L

    @Volatile
    var hasLegacyUntrackedEntries: Boolean = false

    val entryCount: Int
        get() = synchronized(mapLock) { entries.size }

    fun loadFromDiskSync() {
        val loaded = readIndexFileOrNull()
        if (loaded != null) {
            synchronized(mapLock) {
                entries.clear()
                for ((key, ts) in loaded.pairs) {
                    entries[key] = ts
                }
                lastActivityEpochMs = loaded.lastActivityMs
                hasLegacyUntrackedEntries = false
                dirty = false
            }
            return
        }
        val legacyNewestMtime = scanLegacyCacheNewestMtime()
        synchronized(mapLock) {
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

    fun touch(key: String, nowMs: Long = System.currentTimeMillis()) {
        if (key.isEmpty()) return
        synchronized(mapLock) {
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
        val removed = synchronized(mapLock) {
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
        synchronized(mapLock) {
            entries.clear()
            lastActivityEpochMs = 0L
            hasLegacyUntrackedEntries = false
            dirty = true
        }
        scheduleDebouncedFlush(0L)
    }

    fun expiredKeys(nowMs: Long, ttlMs: Long): List<String> {
        if (ttlMs <= 0L) return emptyList()
        return synchronized(mapLock) {
            if (entries.isEmpty()) return emptyList()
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
        return synchronized(mapLock) {
            if (entries.isEmpty()) return emptyList()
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
                synchronized(mapLock) {
                    snapshot = ArrayList(entries.size)
                    for ((key, ts) in entries) {
                        snapshot.add(key to ts)
                    }
                    snapLastActivity = lastActivityEpochMs
                    dirty = false
                }
                val parent = indexFile.parentFile
                if (parent != null && !parent.exists()) {
                    parent.mkdirs()
                }
                val tmp = if (parent != null) {
                    File(parent, "${indexFile.name}.tmp")
                } else {
                    File("${indexFile.path}.tmp")
                }
                try {
                    DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
                        out.write(MAGIC_BYTES)
                        out.writeInt(FORMAT_VERSION)
                        out.writeLong(snapLastActivity)
                        out.writeInt(snapshot.size)
                        for ((key, ts) in snapshot) {
                            val keyBytes = key.toByteArray(Charsets.UTF_8)
                            out.writeInt(keyBytes.size)
                            out.write(keyBytes)
                            out.writeLong(ts)
                        }
                        out.flush()
                    }
                    var renamed = tmp.renameTo(indexFile)
                    if (!renamed) {
                        if (indexFile.exists()) {
                            indexFile.delete()
                        }
                        renamed = tmp.renameTo(indexFile)
                    }
                    if (!renamed) {
                        tmp.copyTo(indexFile, overwrite = true)
                        tmp.delete()
                    }
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    MetaLog.w("ImageCacheTtlIndex flush failed", e)
                } finally {
                    if (tmp.exists()) {
                        runCatching { tmp.delete() }
                    }
                }
            }
        }
    }

    private fun scheduleDebouncedFlush(delayMs: Long) {
        synchronized(flushLock) {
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
            synchronized(flushLock) {
                if (pendingFlushJob === self) {
                    pendingFlushJob = null
                    val stillDirty = synchronized(mapLock) { dirty }
                    if (stillDirty) {
                        pendingFlushJob = launchFlushJobLocked(FLUSH_DEBOUNCE_MS)
                    }
                }
            }
        }
    }

    private fun readIndexFileOrNull(): LoadedIndex? {
        if (!indexFile.isFile) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(indexFile))).use { input ->
                val magic = ByteArray(MAGIC_BYTES.size)
                input.readFully(magic)
                if (!magic.contentEquals(MAGIC_BYTES)) return null
                val version = input.readInt()
                if (version != FORMAT_VERSION) return null
                val savedLastActivity = input.readLong()
                if (savedLastActivity < 0L) return null
                val count = input.readInt()
                if (count < 0 || count > MAX_REASONABLE_ENTRY_COUNT) return null
                val pairs = ArrayList<Pair<String, Long>>(minOf(count, 4096))
                var maxEntryTs = 0L
                repeat(count) {
                    val keyLen = input.readInt()
                    if (keyLen <= 0 || keyLen > MAX_KEY_BYTES) return null
                    val keyBytes = ByteArray(keyLen)
                    input.readFully(keyBytes)
                    val key = String(keyBytes, Charsets.UTF_8)
                    val ts = input.readLong()
                    if (ts > 0L) {
                        pairs.add(key to ts)
                        if (ts > maxEntryTs) {
                            maxEntryTs = ts
                        }
                    }
                }
                pairs.sortBy { it.second }
                LoadedIndex(
                    lastActivityMs = maxOf(savedLastActivity, maxEntryTs),
                    pairs = pairs
                )
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            null
        }
    }

    private fun scanLegacyCacheNewestMtime(): Long {
        if (!coilCacheDir.isDirectory) return 0L
        val files = coilCacheDir.listFiles() ?: return 0L
        var foundLegacyFile = false
        var newestMtime = 0L
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (name == "journal" || name.startsWith("journal.")) continue
            if (name.endsWith(".0") || name.endsWith(".1")) {
                foundLegacyFile = true
                val mtime = file.lastModified()
                if (mtime > newestMtime) {
                    newestMtime = mtime
                }
            }
        }
        if (!foundLegacyFile) return 0L
        return if (newestMtime > 0L) newestMtime else System.currentTimeMillis()
    }

    companion object {
        private val MAGIC_BYTES: ByteArray = byteArrayOf(
            'M'.code.toByte(),
            'T'.code.toByte(),
            'T'.code.toByte(),
            'L'.code.toByte()
        )
        private const val FORMAT_VERSION: Int = 1
        private const val FLUSH_DEBOUNCE_MS: Long = 2_500L
        private const val MAX_REASONABLE_ENTRY_COUNT: Int = 500_000
        private const val MAX_KEY_BYTES: Int = 65_536
    }
}

class ManagedCoilDiskCache(
    private val delegate: DiskCache,
    val ttlIndex: ImageCacheTtlIndex,
    private val maxSizeBytesProvider: () -> Long,
    private val trimScope: CoroutineScope
) : DiskCache {
    private data class TrimResult(
        val evictedCount: Int,
        val indexMutated: Boolean
    )

    private val trimMutex = Mutex()
    private val trimScheduleLock = Any()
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
        ttlIndex.touch(key)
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
        nowMs: Long = System.currentTimeMillis(),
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
                    if (removed) {
                        evictedCount++
                    }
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
        val safeMaxBytes = maxBytes.coerceAtLeast(1L)
        if (safeDelegateSize() <= safeMaxBytes) {
            return TrimResult(evictedCount = 0, indexMutated = false)
        }

        var evictedCount = 0
        var indexMutated = false
        val candidates = ttlIndex.oldestKeys()
        for (key in candidates) {
            coroutineContext.ensureActive()
            if (safeDelegateSize() <= safeMaxBytes) break
            indexMutated = true
            val removed = runCatching { remove(key) }.getOrElse { e ->
                if (e is CancellationException) throw e
                false
            }
            if (removed) {
                evictedCount++
            }
        }

        if (ttlIndex.entryCount == 0 && safeDelegateSize() > safeMaxBytes && allowFullClearFallback) {
            runCatching { clear() }.onFailure { e ->
                if (e is CancellationException) throw e
            }
            indexMutated = true
            evictedCount = maxOf(1, evictedCount + 1)
        }

        return TrimResult(evictedCount = evictedCount, indexMutated = indexMutated)
    }

    private fun onEntryCommitted(key: String) {
        ttlIndex.touch(key)
        scheduleTrimIfNeeded()
    }

    private fun scheduleTrimIfNeeded() {
        val limit = maxSizeBytesProvider().coerceAtLeast(1L)
        if (safeDelegateSize() <= limit) return
        synchronized(trimScheduleLock) {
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
                    synchronized(trimScheduleLock) {
                        if (pendingTrimJob === self) {
                            pendingTrimJob = null
                        }
                    }
                }
            }
        }
    }

    private fun safeDelegateSize(): Long {
        return runCatching { delegate.size }.getOrElse { e ->
            if (e is CancellationException) throw e
            0L
        }
    }

    private inner class TrackingSnapshot(
        private val key: String,
        private val inner: DiskCache.Snapshot
    ) : DiskCache.Snapshot {
        override val metadata: Path
            get() = inner.metadata

        override val data: Path
            get() = inner.data

        override fun close() {
            inner.close()
        }

        override fun closeAndOpenEditor(): DiskCache.Editor? {
            val editor = inner.closeAndOpenEditor() ?: return null
            return TrackingEditor(key, editor)
        }
    }

    private inner class TrackingEditor(
        private val key: String,
        private val inner: DiskCache.Editor
    ) : DiskCache.Editor {
        override val metadata: Path
            get() = inner.metadata

        override val data: Path
            get() = inner.data

        override fun commit() {
            inner.commit()
            onEntryCommitted(key)
        }

        override fun commitAndOpenSnapshot(): DiskCache.Snapshot? {
            val snap = inner.commitAndOpenSnapshot()
            if (snap != null) {
                onEntryCommitted(key)
                return TrackingSnapshot(key, snap)
            }
            return null
        }

        override fun abort() {
            inner.abort()
        }
    }

    companion object {
        private const val TRIM_COALESCE_DELAY_MS: Long = 1_500L
    }
}
