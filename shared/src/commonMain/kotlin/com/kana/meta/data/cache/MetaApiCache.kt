package com.kana.meta.data.cache

import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.CacheLookup
import com.kana.meta.core.policy.DiskEntryMeta
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.hasKey
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.network.CommentsPage
import com.kana.meta.data.storage.HygieneSweepReport
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path
import kotlin.concurrent.Volatile
import kotlin.coroutines.coroutineContext

class MetaApiCache(
    private val diskDir: Path,
    private val ttlMs: Long = ApiCachePolicy.DEFAULT_TTL_MS,
    private val maxDiskBytes: Long = ApiCachePolicy.MAX_DISK_BYTES,
    private val clockMs: () -> Long = { PlatformTime.currentTimeMillis() },
    private val fs: FileSystem = PlatformFs.fileSystem
) {
    private data class TimedEntry<T>(
        val value: T,
        val storedAtMs: Long
    )

    private class PendingWrite(
        val fileName: String,
        val prefix: String,
        val rawKey: String,
        val storedAtMs: Long,
        val payload: JsonObject,
        val compressedBytes: ByteArray,
        val seq: Long
    )

    private class BoundedLru<K, V>(private val capacity: Int) {
        private val map = LinkedHashMap<K, V>(capacity)

        operator fun get(key: K): V? {
            val v = map.remove(key) ?: return null
            map[key] = v
            return v
        }

        operator fun set(key: K, value: V) {
            map.remove(key)
            map[key] = value
            while (map.size > capacity) {
                val eldest = map.keys.firstOrNull() ?: break
                map.remove(eldest)
            }
        }

        fun remove(key: K) {
            map.remove(key)
        }

        fun keysMatching(predicate: (K) -> Boolean): List<K> {
            val matched = ArrayList<K>()
            for (k in map.keys) {
                if (predicate(k)) matched.add(k)
            }
            return matched
        }

        fun removeValuesMatching(predicate: (V) -> Boolean) {
            val iter = map.entries.iterator()
            while (iter.hasNext()) {
                if (predicate(iter.next().value)) {
                    iter.remove()
                }
            }
        }

        fun clear() {
            map.clear()
        }
    }

    private val feedLock = PlatformLock()
    private val detailLock = PlatformLock()
    private val commentsLock = PlatformLock()
    private val relatedLock = PlatformLock()
    private val diskLock = PlatformLock()
    private val diskIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val diskIoMutex = Mutex()
    private var lastDiskIoJob: Job? = null

    private var diskIndexHydrated: Boolean = false
    @Volatile
    private var hasLegacy40HexFiles: Boolean = false
    private val diskMetaIndex = LinkedHashMap<String, DiskEntryMeta>()
    private var trackedDiskBytes: Long = 0L
    private var writeSeq: Long = 0L
    @Volatile
    private var minValidFeedWriteSeq: Long = 0L
    @Volatile
    private var relatedInvalidatedSeq: Long = 0L
    @Volatile
    private var allInvalidatedSeq: Long = 0L
    private val entryInvalidatedSeq = HashMap<String, Long>()
    private val fileWriteSeq = HashMap<String, Long>()
    private val pendingWrites = HashMap<String, PendingWrite>()
    private var writeCounter: Int = 0

    private val feedL1 = BoundedLru<String, TimedEntry<FeedPage>>(ApiCachePolicy.L1_FEED_CAPACITY)
    private val detailL1 = BoundedLru<String, TimedEntry<GalleryDetail>>(ApiCachePolicy.L1_DETAIL_CAPACITY)
    private val commentsL1 = BoundedLru<String, TimedEntry<CommentsPage>>(ApiCachePolicy.L1_COMMENTS_CAPACITY)
    private val relatedL1 = BoundedLru<String, TimedEntry<List<GallerySummary>>>(ApiCachePolicy.L1_RELATED_CAPACITY)

    fun getFeed(key: String): CacheLookup<FeedPage> {
        val now = clockMs()
        val mem = feedLock.withLock { feedL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = diskLock.withLock { writeSeq }
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_FEED)
        val disk = readEnvelope(key, PREFIX_FEED, fileName, ::decodeFeedPage)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = feedLock.withLock {
            val invalid = diskLock.withLock { isWriteSupersededOrInvalidatedLocked(fileName, PREFIX_FEED, seqBefore) }
            if (feedL1[key] == null && !invalid) {
                feedL1[key] = disk
            }
            invalid
        }
        if (superseded) return CacheLookup(null, CacheFreshness.MISS)
        return CacheLookup(
            value = disk.value,
            freshness = ApiCachePolicy.evaluateFreshness(disk.storedAtMs, now, ttlMs),
            storedAtMs = disk.storedAtMs
        )
    }

    fun putFeed(key: String, feedPage: FeedPage) {
        val now = clockMs()
        val seq = diskLock.withLock {
            feedLock.withLock { feedL1[key] = TimedEntry(feedPage, now) }
            writeSeq += 1L
            writeSeq
        }
        writeEnvelope(key, PREFIX_FEED, now, encodeFeedPage(feedPage), seq)
    }

    fun getDetail(galleryId: Int): CacheLookup<GalleryDetail> {
        if (galleryId <= 0) return CacheLookup(null, CacheFreshness.MISS)
        val key = ApiCachePolicy.buildDetailCacheKey(galleryId)
        val now = clockMs()
        val mem = detailLock.withLock { detailL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = diskLock.withLock { writeSeq }
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_DETAIL)
        val disk = readEnvelope(key, PREFIX_DETAIL, fileName, ::decodeGalleryDetail)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = detailLock.withLock {
            val invalid = diskLock.withLock { isWriteSupersededOrInvalidatedLocked(fileName, PREFIX_DETAIL, seqBefore) }
            if (detailL1[key] == null && !invalid) {
                detailL1[key] = disk
            }
            invalid
        }
        if (superseded) return CacheLookup(null, CacheFreshness.MISS)
        return CacheLookup(
            value = disk.value,
            freshness = ApiCachePolicy.evaluateFreshness(disk.storedAtMs, now, ttlMs),
            storedAtMs = disk.storedAtMs
        )
    }

    fun putDetail(detail: GalleryDetail) {
        if (detail.id <= 0 || detail.isLocal) return
        val key = ApiCachePolicy.buildDetailCacheKey(detail.id)
        val now = clockMs()
        val seq = diskLock.withLock {
            detailLock.withLock { detailL1[key] = TimedEntry(detail, now) }
            writeSeq += 1L
            writeSeq
        }
        writeEnvelope(key, PREFIX_DETAIL, now, encodeGalleryDetail(detail), seq)
    }

    fun getComments(galleryId: Int, page: Int): CacheLookup<CommentsPage> {
        if (galleryId <= 0) return CacheLookup(null, CacheFreshness.MISS)
        val key = ApiCachePolicy.buildCommentsCacheKey(galleryId, page)
        val now = clockMs()
        val mem = commentsLock.withLock { commentsL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = diskLock.withLock { writeSeq }
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_COMMENTS)
        val disk = readEnvelope(key, PREFIX_COMMENTS, fileName, ::decodeCommentsPage)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = commentsLock.withLock {
            val invalid = diskLock.withLock { isWriteSupersededOrInvalidatedLocked(fileName, PREFIX_COMMENTS, seqBefore) }
            if (commentsL1[key] == null && !invalid) {
                commentsL1[key] = disk
            }
            invalid
        }
        if (superseded) return CacheLookup(null, CacheFreshness.MISS)
        return CacheLookup(
            value = disk.value,
            freshness = ApiCachePolicy.evaluateFreshness(disk.storedAtMs, now, ttlMs),
            storedAtMs = disk.storedAtMs
        )
    }

    fun putComments(galleryId: Int, page: Int, commentsPage: CommentsPage) {
        if (galleryId <= 0) return
        val key = ApiCachePolicy.buildCommentsCacheKey(galleryId, page)
        val now = clockMs()
        val seq = diskLock.withLock {
            commentsLock.withLock { commentsL1[key] = TimedEntry(commentsPage, now) }
            writeSeq += 1L
            writeSeq
        }
        writeEnvelope(key, PREFIX_COMMENTS, now, encodeCommentsPage(commentsPage), seq)
    }

    fun getRelated(galleryId: Int): CacheLookup<List<GallerySummary>> {
        if (galleryId <= 0) return CacheLookup(null, CacheFreshness.MISS)
        val key = ApiCachePolicy.buildRelatedCacheKey(galleryId)
        val now = clockMs()
        val mem = relatedLock.withLock { relatedL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = diskLock.withLock { writeSeq }
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_RELATED)
        val disk = readEnvelope(key, PREFIX_RELATED, fileName, ::decodeRelatedList)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = relatedLock.withLock {
            val invalid = diskLock.withLock { isWriteSupersededOrInvalidatedLocked(fileName, PREFIX_RELATED, seqBefore) }
            if (relatedL1[key] == null && !invalid) {
                relatedL1[key] = disk
            }
            invalid
        }
        if (superseded) return CacheLookup(null, CacheFreshness.MISS)
        return CacheLookup(
            value = disk.value,
            freshness = ApiCachePolicy.evaluateFreshness(disk.storedAtMs, now, ttlMs),
            storedAtMs = disk.storedAtMs
        )
    }

    fun putRelated(galleryId: Int, related: List<GallerySummary>) {
        if (galleryId <= 0) return
        val key = ApiCachePolicy.buildRelatedCacheKey(galleryId)
        val now = clockMs()
        val seq = diskLock.withLock {
            relatedLock.withLock { relatedL1[key] = TimedEntry(related, now) }
            writeSeq += 1L
            writeSeq
        }
        writeEnvelope(key, PREFIX_RELATED, now, encodeRelatedList(related), seq)
    }

    fun getExpandedRelated(
        galleryId: Int,
        feedLanguage: Language,
        tagSignature: String
    ): CacheLookup<List<GallerySummary>> {
        if (galleryId <= 0) return CacheLookup(null, CacheFreshness.MISS)
        val key = ApiCachePolicy.buildExpandedRelatedCacheKey(galleryId, feedLanguage, tagSignature)
        val now = clockMs()
        val mem = relatedLock.withLock { relatedL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = diskLock.withLock { writeSeq }
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_RELATED_EXPANDED)
        val disk = readEnvelope(key, PREFIX_RELATED_EXPANDED, fileName, ::decodeRelatedList)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = relatedLock.withLock {
            val invalid = diskLock.withLock {
                isWriteSupersededOrInvalidatedLocked(fileName, PREFIX_RELATED_EXPANDED, seqBefore)
            }
            if (relatedL1[key] == null && !invalid) {
                relatedL1[key] = disk
            }
            invalid
        }
        if (superseded) return CacheLookup(null, CacheFreshness.MISS)
        return CacheLookup(
            value = disk.value,
            freshness = ApiCachePolicy.evaluateFreshness(disk.storedAtMs, now, ttlMs),
            storedAtMs = disk.storedAtMs
        )
    }

    fun putExpandedRelated(
        galleryId: Int,
        feedLanguage: Language,
        tagSignature: String,
        related: List<GallerySummary>
    ) {
        if (galleryId <= 0) return
        val key = ApiCachePolicy.buildExpandedRelatedCacheKey(galleryId, feedLanguage, tagSignature)
        val now = clockMs()
        val seq = diskLock.withLock {
            relatedLock.withLock { relatedL1[key] = TimedEntry(related, now) }
            writeSeq += 1L
            writeSeq
        }
        writeEnvelope(key, PREFIX_RELATED_EXPANDED, now, encodeRelatedList(related), seq)
    }

    fun invalidateAllRelated() {
        val snapshotRelSeq = diskLock.withLock {
            relatedLock.withLock { relatedL1.clear() }
            writeSeq += 1L
            val curSeq = writeSeq
            relatedInvalidatedSeq = curSeq
            val pendingIter = pendingWrites.entries.iterator()
            while (pendingIter.hasNext()) {
                val pw = pendingIter.next().value
                val prefix = pw.prefix
                if ((prefix == PREFIX_RELATED || prefix == PREFIX_RELATED_EXPANDED) && pw.seq <= curSeq) {
                    pendingIter.remove()
                }
            }
            if (diskIndexHydrated) {
                val indexIter = diskMetaIndex.entries.iterator()
                while (indexIter.hasNext()) {
                    val entry = indexIter.next()
                    val name = entry.key
                    if ((name.startsWith("${PREFIX_RELATED}_") || name.startsWith("${PREFIX_RELATED_EXPANDED}_")) &&
                        entry.value.writtenSeq <= curSeq
                    ) {
                        trackedDiskBytes = (trackedDiskBytes - entry.value.sizeBytes).coerceAtLeast(0L)
                        indexIter.remove()
                    }
                }
            }
            curSeq
        }
        enqueueDiskIo {
            val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            for (file in files) {
                val name = file.name
                if (!name.startsWith("${PREFIX_RELATED}_") && !name.startsWith("${PREFIX_RELATED_EXPANDED}_")) {
                    continue
                }
                val stillStale = diskLock.withLock {
                    val metaSeq = diskMetaIndex[name]?.writtenSeq ?: fileWriteSeq[name] ?: 0L
                    val stale = metaSeq <= snapshotRelSeq
                    if (stale) {
                        val removed = diskMetaIndex.remove(name)
                        if (removed != null) {
                            trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                        }
                    }
                    stale
                }
                if (stillStale) {
                    runCatching { fs.delete(file, mustExist = false) }
                }
            }
        }
    }

    fun invalidateFeedKey(key: String) {
        feedLock.withLock { feedL1.remove(key) }
        deleteDiskEntry(key, PREFIX_FEED)
    }

    fun invalidateFeedPagesFrom(
        scope: String,
        query: String,
        sort: SortType,
        feedLanguage: Language,
        tagSignature: String,
        fromPage: Int = 2,
        maxDiskPageSweep: Int = 64
    ) {
        val safeFrom = fromPage.coerceAtLeast(1)
        val normScope = scope.trim().lowercase()
        val normQuery = query.trim().lowercase()
        val prefix = "feed:$normScope|q=$normQuery|s=${sort.prefValue}|l=${feedLanguage.name}|t=$tagSignature|tt=ALL3|p="
        val keysToEvict = HashSet<String>()
        feedLock.withLock {
            val matched = feedL1.keysMatching { entryKey ->
                if (!entryKey.startsWith(prefix)) {
                    false
                } else {
                    val pNum = entryKey.substring(prefix.length).toIntOrNull()
                    pNum != null && pNum >= safeFrom
                }
            }
            for (k in matched) {
                feedL1.remove(k)
                keysToEvict.add(k)
            }
        }
        val sweepEnd = maxOf(safeFrom, maxDiskPageSweep)
        for (p in safeFrom..sweepEnd) {
            keysToEvict.add(
                ApiCachePolicy.buildFeedCacheKey(
                    scope = scope,
                    query = query,
                    sort = sort,
                    feedLanguage = feedLanguage,
                    tagSignature = tagSignature,
                    titleType = TitleType.PRETTY,
                    page = p
                )
            )
        }
        if (keysToEvict.isEmpty()) return
        val fileNames = ArrayList<String>(keysToEvict.size * 2)
        val seq = diskLock.withLock {
            writeSeq += 1L
            val curSeq = writeSeq
            for (k in keysToEvict) {
                val fileName = ApiCachePolicy.diskFileNameForKey(k, PREFIX_FEED)
                entryInvalidatedSeq[fileName] = curSeq
                pendingWrites.remove(fileName)
                fileWriteSeq.remove(fileName)
                val removed = diskMetaIndex.remove(fileName)
                if (removed != null) {
                    trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                }
                fileNames.add(fileName)
                if (hasLegacy40HexFiles) {
                    val legacyName = ApiCachePolicy.legacySha256DiskFileNameForKey(k, PREFIX_FEED)
                    entryInvalidatedSeq[legacyName] = curSeq
                    val removedLegacy = diskMetaIndex.remove(legacyName)
                    if (removedLegacy != null) {
                        trackedDiskBytes = (trackedDiskBytes - removedLegacy.sizeBytes).coerceAtLeast(0L)
                    }
                    fileNames.add(legacyName)
                }
            }
            curSeq
        }
        enqueueDiskIo {
            for (name in fileNames) {
                val stillStale = diskLock.withLock { (fileWriteSeq[name] ?: 0L) <= seq }
                if (stillStale) {
                    runCatching { fs.delete(diskDir / name, mustExist = false) }
                }
            }
        }
    }

    fun invalidateAllFeeds() {
        val snapshotMinSeq = diskLock.withLock {
            feedLock.withLock { feedL1.clear() }
            writeSeq += 1L
            val curSeq = writeSeq
            minValidFeedWriteSeq = curSeq
            val pendingIter = pendingWrites.entries.iterator()
            while (pendingIter.hasNext()) {
                val pw = pendingIter.next().value
                if (pw.prefix == PREFIX_FEED && pw.seq <= curSeq) {
                    pendingIter.remove()
                }
            }
            if (diskIndexHydrated) {
                val indexIter = diskMetaIndex.entries.iterator()
                while (indexIter.hasNext()) {
                    val entry = indexIter.next()
                    if (entry.key.startsWith("${PREFIX_FEED}_") && entry.value.writtenSeq <= curSeq) {
                        trackedDiskBytes = (trackedDiskBytes - entry.value.sizeBytes).coerceAtLeast(0L)
                        indexIter.remove()
                    }
                }
            }
            curSeq
        }
        enqueueDiskIo {
            val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            for (file in files) {
                val name = file.name
                if (!name.startsWith("${PREFIX_FEED}_")) continue
                val stillStale = diskLock.withLock {
                    val metaSeq = diskMetaIndex[name]?.writtenSeq ?: fileWriteSeq[name] ?: 0L
                    val stale = metaSeq <= snapshotMinSeq
                    if (stale) {
                        val removed = diskMetaIndex.remove(name)
                        if (removed != null) {
                            trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                        }
                    }
                    stale
                }
                if (stillStale) {
                    runCatching { fs.delete(file, mustExist = false) }
                }
            }
        }
    }

    suspend fun flushDiskForTest() {
        while (true) {
            val job = diskLock.withLock { lastDiskIoJob } ?: break
            job.join()
            val next = diskLock.withLock { lastDiskIoJob }
            if (next === job || next == null) break
        }
    }

    fun invalidateDetail(galleryId: Int) {
        val key = ApiCachePolicy.buildDetailCacheKey(galleryId)
        detailLock.withLock { detailL1.remove(key) }
        deleteDiskEntry(key, PREFIX_DETAIL)
    }

    fun invalidateComments(galleryId: Int, page: Int) {
        val key = ApiCachePolicy.buildCommentsCacheKey(galleryId, page)
        commentsLock.withLock { commentsL1.remove(key) }
        deleteDiskEntry(key, PREFIX_COMMENTS)
    }

    fun clearFeedMemoryOnly() {
        feedLock.withLock { feedL1.clear() }
    }

    fun clearRelatedMemoryOnly() {
        relatedLock.withLock { relatedL1.clear() }
    }

    fun clearFeedAndRelatedMemoryOnly() {
        diskLock.withLock {
            feedLock.withLock { feedL1.clear() }
            relatedLock.withLock { relatedL1.clear() }
            writeSeq += 1L
            val curSeq = writeSeq
            minValidFeedWriteSeq = curSeq
            relatedInvalidatedSeq = curSeq
            val iter = pendingWrites.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next().value
                val prefix = entry.prefix
                if ((prefix == PREFIX_FEED || prefix == PREFIX_RELATED || prefix == PREFIX_RELATED_EXPANDED) &&
                    entry.seq <= curSeq
                ) {
                    iter.remove()
                }
            }
        }
    }

    fun clearAllMemoryAndMarkInvalidated() {
        diskLock.withLock {
            feedLock.withLock { feedL1.clear() }
            detailLock.withLock { detailL1.clear() }
            commentsLock.withLock { commentsL1.clear() }
            relatedLock.withLock { relatedL1.clear() }
            writeSeq += 1L
            val curSeq = writeSeq
            allInvalidatedSeq = curSeq
            val iter = pendingWrites.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value.seq <= curSeq) {
                    iter.remove()
                }
            }
        }
    }

    fun clearMemoryOnly() {
        feedLock.withLock { feedL1.clear() }
        detailLock.withLock { detailL1.clear() }
        commentsLock.withLock { commentsL1.clear() }
        relatedLock.withLock { relatedL1.clear() }
    }

    fun clearAll() {
        clearMemoryOnly()
        val clearSeq = diskLock.withLock {
            writeSeq += 1L
            allInvalidatedSeq = writeSeq
            minValidFeedWriteSeq = writeSeq
            relatedInvalidatedSeq = writeSeq
            pendingWrites.clear()
            entryInvalidatedSeq.clear()
            diskMetaIndex.clear()
            fileWriteSeq.clear()
            trackedDiskBytes = 0L
            diskIndexHydrated = true
            hasLegacy40HexFiles = false
            writeSeq
        }
        enqueueDiskIo {
            val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            for (file in files) {
                val stillStale = diskLock.withLock { (fileWriteSeq[file.name] ?: 0L) <= clearSeq }
                if (stillStale) {
                    runCatching { fs.delete(file, mustExist = false) }
                }
            }
        }
    }

    fun diskUsageBytes(): Long = diskLock.withLock {
        ensureDiskIndexHydratedLocked()
        var total = trackedDiskBytes
        for ((name, pw) in pendingWrites) {
            if (!isWriteInvalidatedLocked(name, pw.prefix, pw.seq)) {
                val prevSize = diskMetaIndex[name]?.sizeBytes ?: 0L
                total = (total - prevSize + pw.compressedBytes.size.toLong()).coerceAtLeast(0L)
            }
        }
        total
    }

    fun pruneDiskIfNeeded(force: Boolean = true) {
        diskLock.withLock {
            ensureDiskIndexHydratedLocked()
            if (!force && trackedDiskBytes <= maxDiskBytes) return
            pruneDiskLocked()
        }
    }

    suspend fun pruneExpiredDiskEntries(
        maxAgeMs: Long = 24L * 3_600_000L,
        nowMs: Long = clockMs()
    ): HygieneSweepReport = withContext(Dispatchers.IO) {
        if (maxAgeMs <= 0L) return@withContext HygieneSweepReport()
        coroutineContext.ensureActive()
        flushDiskForTest()
        coroutineContext.ensureActive()

        feedLock.withLock { feedL1.removeValuesMatching { it.storedAtMs > 0L && (nowMs - it.storedAtMs) >= maxAgeMs } }
        detailLock.withLock { detailL1.removeValuesMatching { it.storedAtMs > 0L && (nowMs - it.storedAtMs) >= maxAgeMs } }
        commentsLock.withLock { commentsL1.removeValuesMatching { it.storedAtMs > 0L && (nowMs - it.storedAtMs) >= maxAgeMs } }
        relatedLock.withLock { relatedL1.removeValuesMatching { it.storedAtMs > 0L && (nowMs - it.storedAtMs) >= maxAgeMs } }

        var removedCount = 0
        var reclaimedBytes = 0L
        diskLock.withLock {
            ensureDiskIndexHydratedLocked()
            val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            for (f in files) {
                val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
                if (!meta.isRegularFile) continue
                val name = f.name
                if (name.endsWith(".tmp")) {
                    val mtime = PlatformFs.lastModifiedMillis(f)
                    if (mtime > 0L && (nowMs - mtime) >= STALE_TMP_AGE_MS) {
                        val size = (meta.size ?: 0L).coerceAtLeast(0L)
                        if (runCatching { fs.delete(f, mustExist = false); !fs.exists(f) }.getOrDefault(false)) {
                            removedCount++
                            reclaimedBytes += size
                        }
                    }
                }
            }
            val expiredNames = ArrayList<String>()
            for ((name, meta) in diskMetaIndex) {
                if (pendingWrites.containsKey(name)) continue
                if (meta.lastAccessedMs > 0L && (nowMs - meta.lastAccessedMs) >= maxAgeMs) {
                    expiredNames.add(name)
                }
            }
            for (name in expiredNames) {
                val removed = diskMetaIndex.remove(name)
                val size = (removed?.sizeBytes ?: 0L).coerceAtLeast(0L)
                if (removed != null) {
                    trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                }
                fileWriteSeq.remove(name)
                val deleted = runCatching {
                    val path = diskDir / name
                    fs.delete(path, mustExist = false)
                    !fs.exists(path)
                }.getOrDefault(false)
                if (deleted) {
                    removedCount++
                    reclaimedBytes += size
                }
            }
        }
        HygieneSweepReport(
            deletedFileCount = removedCount,
            reclaimedBytes = reclaimedBytes
        )
    }

    private fun enqueueDiskIo(block: () -> Unit) {
        val prev = diskLock.withLock { lastDiskIoJob }
        val next = diskIoScope.launch {
            prev?.join()
            diskIoMutex.withLock {
                block()
            }
        }
        diskLock.withLock { lastDiskIoJob = next }
    }

    private fun ensureDiskIndexHydratedLocked() {
        if (diskIndexHydrated) return
        diskMetaIndex.clear()
        trackedDiskBytes = 0L
        var foundLegacy = false
        val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
        val nowMs = clockMs()
        for (f in files) {
            val name = f.name
            if (name.endsWith(".tmp")) {
                val mtime = PlatformFs.lastModifiedMillis(f)
                if (mtime > 0L && (nowMs - mtime) > STALE_TMP_AGE_MS) {
                    runCatching { fs.delete(f, mustExist = false) }
                }
                continue
            }
            if (name.endsWith(".json")) {
                val size = runCatching { fs.metadataOrNull(f)?.size ?: 0L }.getOrDefault(0L)
                val mtime = PlatformFs.lastModifiedMillis(f)
                diskMetaIndex[name] = DiskEntryMeta(name, size, mtime)
                trackedDiskBytes += size
                if (ApiCachePolicy.isLegacy40HexFileName(name)) {
                    foundLegacy = true
                }
            }
        }
        hasLegacy40HexFiles = foundLegacy
        diskIndexHydrated = true
    }

    private fun pruneDiskLocked() {
        if (diskMetaIndex.isEmpty() || trackedDiskBytes <= maxDiskBytes) return
        val targetBytes = (maxDiskBytes * 85L) / 100L
        val toDelete = ApiCachePolicy.selectDiskEvictions(diskMetaIndex.values.toList(), maxDiskBytes, targetBytes)
        for (name in toDelete) {
            val removed = diskMetaIndex.remove(name)
            if (removed != null) {
                trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
            }
            fileWriteSeq.remove(name)
            runCatching { fs.delete(diskDir / name, mustExist = false) }
        }
    }

    private fun isWriteSupersededOrInvalidatedLocked(fileName: String, prefix: String, seq: Long): Boolean {
        if (allInvalidatedSeq > 0L && seq <= allInvalidatedSeq) return true
        if (prefix == PREFIX_FEED && minValidFeedWriteSeq > 0L && seq <= minValidFeedWriteSeq) return true
        if ((prefix == PREFIX_RELATED || prefix == PREFIX_RELATED_EXPANDED) &&
            relatedInvalidatedSeq > 0L &&
            seq <= relatedInvalidatedSeq
        ) {
            return true
        }
        val entrySeq = entryInvalidatedSeq[fileName]
        return entrySeq != null && seq <= entrySeq
    }

    private fun isWriteInvalidatedLocked(fileName: String, prefix: String, seq: Long): Boolean =
        isWriteSupersededOrInvalidatedLocked(fileName, prefix, seq)

    private fun deleteDiskEntry(rawKey: String, prefix: String) {
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val seq = diskLock.withLock {
            writeSeq += 1L
            entryInvalidatedSeq[fileName] = writeSeq
            pendingWrites.remove(fileName)
            val removed = diskMetaIndex.remove(fileName)
            if (removed != null) {
                trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
            }
            fileWriteSeq.remove(fileName)
            if (hasLegacy40HexFiles) {
                val legacyName = ApiCachePolicy.legacySha256DiskFileNameForKey(rawKey, prefix)
                entryInvalidatedSeq[legacyName] = writeSeq
                val remLegacy = diskMetaIndex.remove(legacyName)
                if (remLegacy != null) {
                    trackedDiskBytes = (trackedDiskBytes - remLegacy.sizeBytes).coerceAtLeast(0L)
                }
                fileWriteSeq.remove(legacyName)
            }
            writeSeq
        }
        enqueueDiskIo {
            val stillInvalidated = diskLock.withLock {
                (fileWriteSeq[fileName] ?: 0L) <= seq
            }
            if (stillInvalidated) {
                runCatching { fs.delete(diskDir / fileName, mustExist = false) }
                if (hasLegacy40HexFiles) {
                    val legacyName = ApiCachePolicy.legacySha256DiskFileNameForKey(rawKey, prefix)
                    runCatching { fs.delete(diskDir / legacyName, mustExist = false) }
                }
            }
        }
    }

    private fun purgeCorruptDiskEntryLocked(fileName: String) {
        runCatching { fs.delete(diskDir / fileName, mustExist = false) }
        val removed = diskMetaIndex.remove(fileName)
        if (removed != null) {
            trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
        }
    }

    private fun writeEnvelope(
        rawKey: String,
        prefix: String,
        storedAtMs: Long,
        payload: JsonObject,
        seq: Long
    ) {
        val envelope = buildJsonObject {
            put("v", ENVELOPE_VERSION)
            put("k", rawKey)
            put("t", storedAtMs)
            put("p", payload)
        }
        val rawBytes = envelope.toString().encodeToByteArray()
        val compressedBytes = MetaLz4Codec.compressJsonFrame(rawBytes)
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val pending = diskLock.withLock {
            val existing = pendingWrites[fileName]
            if (existing != null && existing.seq > seq) {
                return
            }
            fileWriteSeq[fileName] = seq
            val item = PendingWrite(fileName, prefix, rawKey, storedAtMs, payload, compressedBytes, seq)
            pendingWrites[fileName] = item
            item
        }
        enqueueDiskIo {
            val shouldPersist = diskLock.withLock {
                pendingWrites[fileName] === pending && !isWriteInvalidatedLocked(fileName, prefix, pending.seq)
            }
            if (!shouldPersist) {
                diskLock.withLock {
                    if (pendingWrites[fileName] === pending) pendingWrites.remove(fileName)
                }
                return@enqueueDiskIo
            }
            val tmpFile = diskDir / "$fileName.${pending.seq}.tmp"
            val targetFile = diskDir / fileName
            val wroteOk = try {
                fs.createDirectories(diskDir)
                fs.write(tmpFile) { write(pending.compressedBytes) }
                val stillValid = diskLock.withLock {
                    pendingWrites[fileName] === pending && !isWriteInvalidatedLocked(fileName, prefix, pending.seq)
                }
                if (!stillValid) {
                    runCatching { fs.delete(tmpFile, mustExist = false) }
                    return@enqueueDiskIo
                }
                val moved = runCatching {
                    if (fs.exists(targetFile)) fs.delete(targetFile, mustExist = false)
                    fs.atomicMove(tmpFile, targetFile)
                    true
                }.getOrDefault(false)
                if (!moved) {
                    PlatformFs.atomicWriteBytes(targetFile, pending.compressedBytes)
                    runCatching { fs.delete(tmpFile, mustExist = false) }
                }
                true
            } catch (_: Throwable) {
                runCatching { fs.delete(tmpFile, mustExist = false) }
                false
            }
            diskLock.withLock {
                ensureDiskIndexHydratedLocked()
                writeCounter++
                if (pendingWrites[fileName] === pending) {
                    pendingWrites.remove(fileName)
                }
                if (wroteOk && !isWriteInvalidatedLocked(fileName, prefix, pending.seq)) {
                    val prev = diskMetaIndex.put(
                        fileName,
                        DiskEntryMeta(
                            fileName = fileName,
                            sizeBytes = pending.compressedBytes.size.toLong(),
                            lastAccessedMs = pending.storedAtMs,
                            writtenSeq = pending.seq
                        )
                    )
                    if (prev != null) {
                        trackedDiskBytes = (trackedDiskBytes - prev.sizeBytes).coerceAtLeast(0L)
                    }
                    trackedDiskBytes += pending.compressedBytes.size.toLong()
                    if (trackedDiskBytes > maxDiskBytes) {
                        pruneDiskLocked()
                    }
                } else {
                    val removed = diskMetaIndex.remove(fileName)
                    if (removed != null) {
                        trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                    }
                    if (wroteOk) {
                        runCatching { fs.delete(targetFile, mustExist = false) }
                    }
                }
            }
        }
    }

    private fun <T> readEnvelope(
        rawKey: String,
        prefix: String,
        fileName: String,
        decoder: (JsonObject) -> T
    ): TimedEntry<T>? {
        val pendingHit = diskLock.withLock {
            val pending = pendingWrites[fileName]
            if (pending != null &&
                pending.rawKey == rawKey &&
                !isWriteInvalidatedLocked(fileName, prefix, pending.seq)
            ) {
                pending
            } else {
                null
            }
        }
        if (pendingHit != null) {
            return runCatching { TimedEntry(decoder(pendingHit.payload), pendingHit.storedAtMs) }.getOrNull()
        }

        val definiteMiss = diskLock.withLock {
            ensureDiskIndexHydratedLocked()
            val meta = diskMetaIndex[fileName]
            if (meta != null) {
                isWriteSupersededOrInvalidatedLocked(fileName, prefix, meta.writtenSeq)
            } else if (hasLegacy40HexFiles) {
                val legacyName = ApiCachePolicy.legacySha256DiskFileNameForKey(rawKey, prefix)
                val legacyMeta = diskMetaIndex[legacyName]
                legacyMeta == null ||
                    isWriteSupersededOrInvalidatedLocked(fileName, prefix, legacyMeta.writtenSeq) ||
                    isWriteSupersededOrInvalidatedLocked(legacyName, prefix, legacyMeta.writtenSeq)
            } else {
                true
            }
        }
        if (definiteMiss) return null

        var sawFileOnDisk = false
        var migratedLegacyName: String? = null
        val rawText: String? = diskLock.withLock {
            var file = diskDir / fileName
            var sourceName = fileName
            if (!fs.exists(file) && hasLegacy40HexFiles) {
                val legacyName = ApiCachePolicy.legacySha256DiskFileNameForKey(rawKey, prefix)
                val legacyFile = diskDir / legacyName
                if (fs.exists(legacyFile)) {
                    migratedLegacyName = legacyName
                    sourceName = legacyName
                    file = legacyFile
                }
            }
            if (!fs.exists(file)) return@withLock null
            sawFileOnDisk = true
            val fileBytes = runCatching { fs.read(file) { readByteArray() } }.getOrNull()
            if (fileBytes == null) {
                purgeCorruptDiskEntryLocked(sourceName)
                return@withLock null
            }
            val decodedBytes = runCatching { MetaLz4Codec.decompressAuto(fileBytes) }.getOrNull()
            if (decodedBytes == null) {
                purgeCorruptDiskEntryLocked(sourceName)
                return@withLock null
            }
            runCatching { decodedBytes.decodeToString() }.getOrElse {
                purgeCorruptDiskEntryLocked(sourceName)
                null
            }
        }

        val legacySourceName = migratedLegacyName
        if (rawText == null) {
            if (sawFileOnDisk) {
                diskLock.withLock { purgeCorruptDiskEntryLocked(legacySourceName ?: fileName) }
            }
            return null
        }

        val parsed = runCatching {
            val env = MetaJson.parseObjectOrNull(rawText) ?: return@runCatching null
            if (env.optInt("v", 0) != ENVELOPE_VERSION) return@runCatching null
            if (env.optString("k") != rawKey) return@runCatching null
            val storedAt = env.optLong("t", 0L)
            if (storedAt <= 0L) return@runCatching null
            val payload = env.optObject("p") ?: return@runCatching null
            TimedEntry(decoder(payload), storedAt)
        }.getOrNull()

        if (parsed == null) {
            diskLock.withLock { purgeCorruptDiskEntryLocked(legacySourceName ?: fileName) }
            return null
        }

        val now = clockMs()
        if (legacySourceName != null) {
            diskLock.withLock {
                val legacyFile = diskDir / legacySourceName
                val targetFile = diskDir / fileName
                val renamed = fs.exists(legacyFile) && !fs.exists(targetFile) && runCatching {
                    fs.atomicMove(legacyFile, targetFile)
                    true
                }.getOrDefault(false)
                if (renamed) {
                    val moved = diskMetaIndex.remove(legacySourceName)
                    if (moved != null) {
                        diskMetaIndex[fileName] = moved.copy(lastAccessedMs = now)
                    } else {
                        val len = runCatching { fs.metadataOrNull(targetFile)?.size ?: 0L }.getOrDefault(0L)
                        diskMetaIndex[fileName] = DiskEntryMeta(fileName, len, now)
                        trackedDiskBytes += len
                    }
                }
            }
        } else {
            diskLock.withLock {
                val prev = diskMetaIndex[fileName]
                if (prev != null) {
                    diskMetaIndex[fileName] = prev.copy(lastAccessedMs = now)
                }
            }
        }
        return parsed
    }

    private fun diskIndexLoadedOrTrue(): Boolean = diskIndexHydrated

    private fun encodeFeedPage(fp: FeedPage): JsonObject = buildJsonObject {
        put("page", fp.page)
        put("totalPages", fp.totalPages)
        put("galleries", buildJsonArray { for (g in fp.galleries) add(encodeSummary(g)) })
    }

    private fun decodeFeedPage(obj: JsonObject): FeedPage {
        val arr = obj.optArray("galleries") ?: JsonArray(emptyList())
        val list = ArrayList<GallerySummary>(arr.size)
        for (i in arr.indices) {
            arr.optObject(i)?.let { list.add(decodeSummary(it)) }
        }
        return FeedPage(
            galleries = list,
            page = obj.optInt("page", 1).coerceAtLeast(1),
            totalPages = obj.optInt("totalPages", 1).coerceAtLeast(1)
        )
    }

    private fun encodeSummary(g: GallerySummary): JsonObject = buildJsonObject {
        put("id", g.id)
        put("mediaId", g.mediaId)
        put("title", g.title)
        put("thumb", g.thumbnailUrl)
        put("pages", g.pageCount)
        put("lang", g.language.name)
        put("tags", encodeTags(g.tags))
        if (g.statusName != null) put("statusName", g.statusName)
        if (g.statusColorArgb != null) put("statusColor", g.statusColorArgb)
        put("isLocal", g.isLocal)
        if (g.localFolderPath != null) put("localPath", g.localFolderPath)
        put("needsHydration", g.needsHydration)
        if (g.searchTitles.isNotBlank()) put("searchTitles", g.searchTitles)
        if (g.titlePretty.isNotBlank()) put("tp", g.titlePretty)
        if (g.titleEnglish.isNotBlank()) put("te", g.titleEnglish)
        if (g.titleJapanese.isNotBlank()) put("tj", g.titleJapanese)
        if (g.rawTagIds.isNotEmpty()) {
            put("tagIds", buildJsonArray { for (tid in g.rawTagIds) add(kotlinx.serialization.json.JsonPrimitive(tid)) })
        }
    }

    private fun decodeSummary(obj: JsonObject): GallerySummary {
        val lang = runCatching { Language.valueOf(obj.optString("lang", Language.UNKNOWN.name)) }
            .getOrDefault(Language.UNKNOWN)
        val rawIdsArr = obj.optArray("tagIds")
        val rawTagIds = if (rawIdsArr != null && rawIdsArr.isNotEmpty()) {
            HashSet<Int>(rawIdsArr.size).apply {
                for (i in rawIdsArr.indices) {
                    val tid = rawIdsArr.optInt(i, -1)
                    if (tid > 0) add(tid)
                }
            }
        } else {
            emptySet()
        }
        return GallerySummary(
            id = obj.optInt("id", 0),
            mediaId = obj.optInt("mediaId", 0),
            title = obj.optString("title"),
            thumbnailUrl = obj.optString("thumb"),
            pageCount = obj.optInt("pages", 0),
            language = lang,
            tags = decodeTags(obj.optArray("tags")),
            statusName = optNullableString(obj, "statusName"),
            statusColorArgb = if (obj.hasKey("statusColor") && obj["statusColor"] !is JsonNull) obj.optInt("statusColor") else null,
            isLocal = obj.optBoolean("isLocal", false),
            localFolderPath = optNullableString(obj, "localPath")?.takeIf { it.isNotBlank() },
            needsHydration = obj.optBoolean("needsHydration", false),
            searchTitles = obj.optString("searchTitles", ""),
            titlePretty = obj.optString("tp", ""),
            titleEnglish = obj.optString("te", ""),
            titleJapanese = obj.optString("tj", ""),
            rawTagIds = rawTagIds
        )
    }

    private fun encodeGalleryDetail(d: GalleryDetail): JsonObject = buildJsonObject {
        put("id", d.id)
        put("mediaId", d.mediaId)
        put("tp", d.titlePretty)
        put("te", d.titleEnglish)
        put("tj", d.titleJapanese)
        put("favs", d.favoriteCount)
        put("up", d.uploadDateMillis)
        put("pc", d.pageCount)
        put("cover", d.coverUrl)
        put("thumb", d.thumbnailUrl)
        put(
            "pages",
            buildJsonArray {
                for (p in d.pages) {
                    add(
                        buildJsonObject {
                            put("i", p.index)
                            put("u", p.imageUrl)
                            if (p.thumbUrl != null) put("t", p.thumbUrl)
                            put("w", p.width)
                            put("h", p.height)
                            if (p.localPath != null) put("lp", p.localPath)
                        }
                    )
                }
            }
        )
        put("tags", encodeTags(d.tags))
        put("lang", d.language.name)
        put("related", buildJsonArray { for (r in d.related) add(encodeSummary(r)) })
        put("onlineFav", d.onlineFavorite)
        if (d.commentCount >= 0) put("commentCount", d.commentCount)
        put("isLocal", d.isLocal)
        if (d.localFolderPath != null) put("localPath", d.localFolderPath)
        put("maxW", d.maxSize.width)
        put("maxH", d.maxSize.height)
        put("minW", d.minSize.width)
        put("minH", d.minSize.height)
    }

    private fun decodeGalleryDetail(obj: JsonObject): GalleryDetail {
        val pagesArr = obj.optArray("pages") ?: JsonArray(emptyList())
        val pages = ArrayList<Page>(pagesArr.size)
        for (i in pagesArr.indices) {
            val po = pagesArr.optObject(i) ?: continue
            pages.add(
                Page(
                    index = po.optInt("i", i),
                    imageUrl = po.optString("u"),
                    thumbUrl = optNullableString(po, "t"),
                    width = po.optInt("w", 0),
                    height = po.optInt("h", 0),
                    localPath = optNullableString(po, "lp")?.takeIf { it.isNotBlank() }
                )
            )
        }
        val relArr = obj.optArray("related") ?: JsonArray(emptyList())
        val related = ArrayList<GallerySummary>(relArr.size)
        for (i in relArr.indices) {
            relArr.optObject(i)?.let { related.add(decodeSummary(it)) }
        }
        val lang = runCatching { Language.valueOf(obj.optString("lang", Language.UNKNOWN.name)) }
            .getOrDefault(Language.UNKNOWN)
        return GalleryDetail(
            id = obj.optInt("id", 0),
            mediaId = obj.optInt("mediaId", 0),
            titlePretty = obj.optString("tp"),
            titleEnglish = obj.optString("te"),
            titleJapanese = obj.optString("tj"),
            favoriteCount = obj.optInt("favs", 0),
            uploadDateMillis = obj.optLong("up", 0L),
            pageCount = obj.optInt("pc", pages.size),
            coverUrl = obj.optString("cover"),
            thumbnailUrl = obj.optString("thumb"),
            pages = pages,
            tags = decodeTags(obj.optArray("tags")),
            language = lang,
            related = related,
            onlineFavorite = obj.optBoolean("onlineFav", false),
            commentCount = obj.optInt("commentCount", -1),
            isLocal = obj.optBoolean("isLocal", false),
            localFolderPath = optNullableString(obj, "localPath")?.takeIf { it.isNotBlank() },
            maxSize = Size(obj.optInt("maxW", 0), obj.optInt("maxH", 0)),
            minSize = Size(obj.optInt("minW", 0), obj.optInt("minH", 0))
        )
    }

    private fun encodeCommentsPage(cp: CommentsPage): JsonObject = buildJsonObject {
        put("page", cp.page)
        put("totalPages", cp.totalPages)
        put("totalCount", cp.totalCount)
        put(
            "comments",
            buildJsonArray {
                for (c in cp.comments) {
                    add(
                        buildJsonObject {
                            put("id", c.id)
                            put("gid", c.galleryId)
                            put("pid", c.posterId)
                            put("un", c.posterUsername)
                            put("slug", c.posterSlug)
                            if (c.posterAvatarUrl != null) put("av", c.posterAvatarUrl)
                            put("st", c.isStaff)
                            put("su", c.isSuperuser)
                            put("dt", c.postDateMillis)
                            put("b", c.body)
                        }
                    )
                }
            }
        )
    }

    private fun decodeCommentsPage(obj: JsonObject): CommentsPage {
        val arr = obj.optArray("comments") ?: JsonArray(emptyList())
        val list = ArrayList<CommentItem>(arr.size)
        for (i in arr.indices) {
            val co = arr.optObject(i) ?: continue
            list.add(
                CommentItem(
                    id = co.optInt("id", 0),
                    galleryId = co.optInt("gid", 0),
                    posterId = co.optInt("pid", 0),
                    posterUsername = co.optString("un"),
                    posterSlug = co.optString("slug"),
                    posterAvatarUrl = optNullableString(co, "av"),
                    isStaff = co.optBoolean("st", false),
                    isSuperuser = co.optBoolean("su", false),
                    postDateMillis = co.optLong("dt", 0L),
                    body = co.optString("b")
                )
            )
        }
        return CommentsPage(
            comments = list,
            page = obj.optInt("page", 1).coerceAtLeast(1),
            totalPages = obj.optInt("totalPages", 1).coerceAtLeast(1),
            totalCount = obj.optInt("totalCount", list.size).coerceAtLeast(0)
        )
    }

    private fun encodeRelatedList(list: List<GallerySummary>): JsonObject = buildJsonObject {
        put("items", buildJsonArray { for (item in list) add(encodeSummary(item)) })
    }

    private fun decodeRelatedList(obj: JsonObject): List<GallerySummary> {
        val arr = obj.optArray("items") ?: JsonArray(emptyList())
        val list = ArrayList<GallerySummary>(arr.size)
        for (i in arr.indices) {
            arr.optObject(i)?.let { list.add(decodeSummary(it)) }
        }
        return list
    }

    private fun encodeTags(tagList: TagList): JsonArray = buildJsonArray {
        for (t in tagList.allTags) {
            add(
                buildJsonObject {
                    put("id", t.id)
                    put("n", t.name)
                    put("c", t.count)
                    put("t", t.type.id)
                    put("s", t.status.ordinal)
                    put("o", t.online)
                }
            )
        }
    }

    private fun decodeTags(arr: JsonArray?): TagList {
        if (arr == null || arr.isEmpty()) return TagList()
        val flat = ArrayList<Tag>(arr.size)
        for (i in arr.indices) {
            val to = arr.optObject(i) ?: continue
            val type = TagType.fromId(to.optInt("t", TagType.TAG.id))
            val statusOrd = to.optInt("s", TagStatus.DEFAULT.ordinal)
            val status = TagStatus.entries.getOrNull(statusOrd) ?: TagStatus.DEFAULT
            flat.add(
                Tag(
                    id = to.optInt("id", 0),
                    name = to.optString("n"),
                    count = to.optInt("c", 0),
                    type = type,
                    status = status,
                    online = to.optBoolean("o", false)
                )
            )
        }
        return TagList.fromFlatList(flat)
    }

    private fun optNullableString(obj: JsonObject, key: String): String? {
        if (!obj.hasKey(key) || obj[key] is JsonNull) return null
        return obj.optString(key)
    }

    companion object {
        private const val ENVELOPE_VERSION: Int = 2
        private const val STALE_TMP_AGE_MS: Long = 60_000L
        private const val PREFIX_FEED: String = "f"
        private const val PREFIX_DETAIL: String = "d"
        private const val PREFIX_COMMENTS: String = "c"
        private const val PREFIX_RELATED: String = "r"
        private const val PREFIX_RELATED_EXPANDED: String = "rx"
    }
}
