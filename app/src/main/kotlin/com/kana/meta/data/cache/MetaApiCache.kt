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
import com.kana.meta.data.network.CommentsPage
import com.kana.meta.data.storage.HygieneSweepReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.coroutines.coroutineContext

class MetaApiCache(
    private val diskDir: File,
    private val ttlMs: Long = ApiCachePolicy.DEFAULT_TTL_MS,
    private val maxDiskBytes: Long = ApiCachePolicy.MAX_DISK_BYTES,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val asyncDiskWrites: Boolean = false
) {
    private data class TimedEntry<T>(
        val value: T,
        val storedAtMs: Long
    )

    private class DiskMeta(
        var sizeBytes: Long,
        var lastAccessedMs: Long,
        var writtenSeq: Long = 0L
    )

    private class PendingDiskWrite(
        val fileName: String,
        val prefix: String,
        val rawKey: String,
        val storedAtMs: Long,
        val payload: JSONObject,
        val seq: Long
    )

    private val feedLock = Any()
    private val detailLock = Any()
    private val commentsLock = Any()
    private val relatedLock = Any()
    private val diskRwLock = ReentrantReadWriteLock()
    private val indexLock = Any()
    private val writeCounter = AtomicInteger(0)
    private val seqGenerator = AtomicLong(0L)

    private val diskIndex = HashMap<String, DiskMeta>(64)
    private var totalDiskBytes: Long = 0L
    private var diskIndexLoaded: Boolean = false
    @Volatile
    private var hasLegacy40HexFiles: Boolean = false

    private val pendingWrites = ConcurrentHashMap<String, PendingDiskWrite>()
    private val entryInvalidatedSeq = ConcurrentHashMap<String, Long>()
    @Volatile
    private var feedInvalidatedSeq: Long = 0L
    @Volatile
    private var relatedInvalidatedSeq: Long = 0L
    @Volatile
    private var allInvalidatedSeq: Long = 0L

    private val diskWriterExecutor: ExecutorService? = if (asyncDiskWrites) {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "meta-api-cache-io").apply { isDaemon = true }
        }
    } else {
        null
    }

    private val feedL1 = lruMap<String, TimedEntry<FeedPage>>(ApiCachePolicy.L1_FEED_CAPACITY)
    private val detailL1 = lruMap<String, TimedEntry<GalleryDetail>>(ApiCachePolicy.L1_DETAIL_CAPACITY)
    private val commentsL1 = lruMap<String, TimedEntry<CommentsPage>>(ApiCachePolicy.L1_COMMENTS_CAPACITY)
    private val relatedL1 = lruMap<String, TimedEntry<List<GallerySummary>>>(ApiCachePolicy.L1_RELATED_CAPACITY)

    fun getFeed(key: String): CacheLookup<FeedPage> {
        val now = clockMs()
        val mem = synchronized(feedLock) { feedL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = seqGenerator.get()
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_FEED)
        val disk = readEnvelope(key, PREFIX_FEED, fileName, ::decodeFeedPage) ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = synchronized(feedLock) {
            val invalid = isWriteSupersededOrInvalidated(fileName, PREFIX_FEED, seqBefore)
            if (!invalid && feedL1[key] == null) {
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
        val seq = synchronized(feedLock) {
            feedL1[key] = TimedEntry(feedPage, now)
            seqGenerator.incrementAndGet()
        }
        writeEnvelope(key, PREFIX_FEED, now, encodeFeedPage(feedPage), seq)
    }

    fun getDetail(galleryId: Int): CacheLookup<GalleryDetail> {
        if (galleryId <= 0) return CacheLookup(null, CacheFreshness.MISS)
        val key = ApiCachePolicy.buildDetailCacheKey(galleryId)
        val now = clockMs()
        val mem = synchronized(detailLock) { detailL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = seqGenerator.get()
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_DETAIL)
        val disk = readEnvelope(key, PREFIX_DETAIL, fileName, ::decodeGalleryDetail)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = synchronized(detailLock) {
            val invalid = isWriteSupersededOrInvalidated(fileName, PREFIX_DETAIL, seqBefore)
            if (!invalid && detailL1[key] == null) {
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
        val seq = synchronized(detailLock) {
            detailL1[key] = TimedEntry(detail, now)
            seqGenerator.incrementAndGet()
        }
        writeEnvelope(key, PREFIX_DETAIL, now, encodeGalleryDetail(detail), seq)
    }

    fun getComments(galleryId: Int, page: Int): CacheLookup<CommentsPage> {
        if (galleryId <= 0) return CacheLookup(null, CacheFreshness.MISS)
        val key = ApiCachePolicy.buildCommentsCacheKey(galleryId, page)
        val now = clockMs()
        val mem = synchronized(commentsLock) { commentsL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = seqGenerator.get()
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_COMMENTS)
        val disk = readEnvelope(key, PREFIX_COMMENTS, fileName, ::decodeCommentsPage)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = synchronized(commentsLock) {
            val invalid = isWriteSupersededOrInvalidated(fileName, PREFIX_COMMENTS, seqBefore)
            if (!invalid && commentsL1[key] == null) {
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
        val seq = synchronized(commentsLock) {
            commentsL1[key] = TimedEntry(commentsPage, now)
            seqGenerator.incrementAndGet()
        }
        writeEnvelope(key, PREFIX_COMMENTS, now, encodeCommentsPage(commentsPage), seq)
    }

    fun getRelated(galleryId: Int): CacheLookup<List<GallerySummary>> {
        if (galleryId <= 0) return CacheLookup(null, CacheFreshness.MISS)
        val key = ApiCachePolicy.buildRelatedCacheKey(galleryId)
        val now = clockMs()
        val mem = synchronized(relatedLock) { relatedL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = seqGenerator.get()
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_RELATED)
        val disk = readEnvelope(key, PREFIX_RELATED, fileName, ::decodeRelatedList)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = synchronized(relatedLock) {
            val invalid = isWriteSupersededOrInvalidated(fileName, PREFIX_RELATED, seqBefore)
            if (!invalid && relatedL1[key] == null) {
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
        val seq = synchronized(relatedLock) {
            relatedL1[key] = TimedEntry(related, now)
            seqGenerator.incrementAndGet()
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
        val mem = synchronized(relatedLock) { relatedL1[key] }
        if (mem != null) {
            return CacheLookup(
                value = mem.value,
                freshness = ApiCachePolicy.evaluateFreshness(mem.storedAtMs, now, ttlMs),
                storedAtMs = mem.storedAtMs
            )
        }
        val seqBefore = seqGenerator.get()
        val fileName = ApiCachePolicy.diskFileNameForKey(key, PREFIX_RELATED_EXPANDED)
        val disk = readEnvelope(key, PREFIX_RELATED_EXPANDED, fileName, ::decodeRelatedList)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        val superseded = synchronized(relatedLock) {
            val invalid = isWriteSupersededOrInvalidated(fileName, PREFIX_RELATED_EXPANDED, seqBefore)
            if (!invalid && relatedL1[key] == null) {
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
        val seq = synchronized(relatedLock) {
            relatedL1[key] = TimedEntry(related, now)
            seqGenerator.incrementAndGet()
        }
        writeEnvelope(key, PREFIX_RELATED_EXPANDED, now, encodeRelatedList(related), seq)
    }

    fun invalidateAllRelated() {
        val seq = synchronized(relatedLock) {
            relatedL1.clear()
            seqGenerator.incrementAndGet().also { s ->
                relatedInvalidatedSeq = s
            }
        }
        val iter = pendingWrites.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            val prefix = entry.prefix
            if ((prefix == PREFIX_RELATED || prefix == PREFIX_RELATED_EXPANDED) && entry.seq <= seq) {
                iter.remove()
            }
        }
        diskRwLock.write {
            synchronized(indexLock) {
                ensureDiskIndexLoadedLocked()
                val relPrefix = "${PREFIX_RELATED}_"
                val expPrefix = "${PREFIX_RELATED_EXPANDED}_"
                val indexIter = diskIndex.entries.iterator()
                while (indexIter.hasNext()) {
                    val entry = indexIter.next()
                    if ((entry.key.startsWith(relPrefix) || entry.key.startsWith(expPrefix)) &&
                        entry.value.writtenSeq <= seq
                    ) {
                        runCatching { File(diskDir, entry.key).delete() }
                        totalDiskBytes = (totalDiskBytes - entry.value.sizeBytes).coerceAtLeast(0L)
                        indexIter.remove()
                    }
                }
            }
        }
    }

    fun invalidateFeedKey(key: String) {
        synchronized(feedLock) { feedL1.remove(key) }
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
        val normScope = scope.trim().lowercase(java.util.Locale.ROOT)
        val normQuery = query.trim().lowercase(java.util.Locale.ROOT)
        val prefix = "feed:$normScope|q=$normQuery|s=${sort.prefValue}|l=${feedLanguage.name}|t=$tagSignature|tt=ALL3|p="
        val keysToEvict = HashSet<String>()
        synchronized(feedLock) {
            val iter = feedL1.entries.iterator()
            while (iter.hasNext()) {
                val entryKey = iter.next().key
                if (entryKey.startsWith(prefix)) {
                    val pNum = entryKey.substring(prefix.length).toIntOrNull()
                    if (pNum != null && pNum >= safeFrom) {
                        iter.remove()
                        keysToEvict.add(entryKey)
                    }
                }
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
        val fileNames = ArrayList<String>(keysToEvict.size)
        val legacyNames = if (hasLegacy40HexFiles) ArrayList<String>(keysToEvict.size) else null
        val seq = seqGenerator.incrementAndGet()
        for (k in keysToEvict) {
            val fileName = ApiCachePolicy.diskFileNameForKey(k, PREFIX_FEED)
            entryInvalidatedSeq[fileName] = seq
            pendingWrites.remove(fileName)
            fileNames.add(fileName)
            if (legacyNames != null) {
                legacyNames.add(ApiCachePolicy.legacySha256DiskFileNameForKey(k, PREFIX_FEED))
            }
        }
        if (fileNames.isEmpty()) return
        diskRwLock.write {
            synchronized(indexLock) {
                ensureDiskIndexLoadedLocked()
                for (fileName in fileNames) {
                    val removed = diskIndex.remove(fileName)
                    if (removed != null) {
                        runCatching { File(diskDir, fileName).delete() }
                        totalDiskBytes = (totalDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                    }
                }
                if (legacyNames != null) {
                    for (legacyName in legacyNames) {
                        val removed = diskIndex.remove(legacyName)
                        if (removed != null) {
                            runCatching { File(diskDir, legacyName).delete() }
                            totalDiskBytes = (totalDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                        }
                    }
                }
            }
        }
    }

    fun invalidateAllFeeds() {
        val seq = synchronized(feedLock) {
            feedL1.clear()
            seqGenerator.incrementAndGet().also { s ->
                feedInvalidatedSeq = s
            }
        }
        val iter = pendingWrites.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            if (entry.prefix == PREFIX_FEED && entry.seq <= seq) {
                iter.remove()
            }
        }
        diskRwLock.write {
            synchronized(indexLock) {
                ensureDiskIndexLoadedLocked()
                val feedPrefix = "${PREFIX_FEED}_"
                val indexIter = diskIndex.entries.iterator()
                while (indexIter.hasNext()) {
                    val entry = indexIter.next()
                    if (entry.key.startsWith(feedPrefix) && entry.value.writtenSeq <= seq) {
                        runCatching { File(diskDir, entry.key).delete() }
                        totalDiskBytes = (totalDiskBytes - entry.value.sizeBytes).coerceAtLeast(0L)
                        indexIter.remove()
                    }
                }
            }
        }
    }

    fun invalidateDetail(galleryId: Int) {
        val key = ApiCachePolicy.buildDetailCacheKey(galleryId)
        synchronized(detailLock) { detailL1.remove(key) }
        deleteDiskEntry(key, PREFIX_DETAIL)
    }

    fun invalidateComments(galleryId: Int, page: Int) {
        val key = ApiCachePolicy.buildCommentsCacheKey(galleryId, page)
        synchronized(commentsLock) { commentsL1.remove(key) }
        deleteDiskEntry(key, PREFIX_COMMENTS)
    }

    fun clearFeedMemoryOnly() {
        synchronized(feedLock) { feedL1.clear() }
    }

    fun clearFeedAndRelatedMemoryOnly() {
        val seq = synchronized(feedLock) {
            synchronized(relatedLock) {
                feedL1.clear()
                relatedL1.clear()
                seqGenerator.incrementAndGet().also { s ->
                    feedInvalidatedSeq = s
                    relatedInvalidatedSeq = s
                }
            }
        }
        val iter = pendingWrites.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            val prefix = entry.prefix
            if ((prefix == PREFIX_FEED || prefix == PREFIX_RELATED || prefix == PREFIX_RELATED_EXPANDED) &&
                entry.seq <= seq
            ) {
                iter.remove()
            }
        }
    }

    fun clearAllMemoryAndMarkInvalidated() {
        val seq = synchronized(feedLock) {
            synchronized(detailLock) {
                synchronized(commentsLock) {
                    synchronized(relatedLock) {
                        feedL1.clear()
                        detailL1.clear()
                        commentsL1.clear()
                        relatedL1.clear()
                        seqGenerator.incrementAndGet().also { s ->
                            allInvalidatedSeq = s
                        }
                    }
                }
            }
        }
        val iter = pendingWrites.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.seq <= seq) {
                iter.remove()
            }
        }
    }

    fun clearMemoryOnly() {
        synchronized(feedLock) { feedL1.clear() }
        synchronized(detailLock) { detailL1.clear() }
        synchronized(commentsLock) { commentsL1.clear() }
        synchronized(relatedLock) { relatedL1.clear() }
    }

    fun clearAll() {
        clearMemoryOnly()
        val seq = seqGenerator.incrementAndGet()
        allInvalidatedSeq = seq
        pendingWrites.clear()
        entryInvalidatedSeq.clear()
        diskRwLock.write {
            diskDir.listFiles()?.forEach { file ->
                if (file.isFile) runCatching { file.delete() }
            }
            synchronized(indexLock) {
                diskIndex.clear()
                totalDiskBytes = 0L
                diskIndexLoaded = true
            }
        }
    }

    fun flushPendingWrites() {
        val executor = diskWriterExecutor ?: return
        runCatching { executor.submit {}.get() }
    }

    fun diskUsageBytes(): Long {
        if (asyncDiskWrites) {
            flushPendingWrites()
        }
        return diskRwLock.read {
            synchronized(indexLock) {
                ensureDiskIndexLoadedLocked()
                totalDiskBytes
            }
        }
    }

    fun pruneDiskIfNeeded(force: Boolean = true) {
        if (!force && writeCounter.get() % 8 != 0) return
        if (asyncDiskWrites && force) {
            flushPendingWrites()
        }
        diskRwLock.write {
            synchronized(indexLock) {
                ensureDiskIndexLoadedLocked()
                pruneDiskIndexLocked()
            }
        }
    }

    suspend fun pruneExpiredDiskEntries(maxAgeMs: Long): HygieneSweepReport = withContext(Dispatchers.IO) {
        if (maxAgeMs <= 0L) return@withContext HygieneSweepReport()
        coroutineContext.ensureActive()
        if (asyncDiskWrites) {
            flushPendingWrites()
        }
        coroutineContext.ensureActive()

        val now = clockMs()
        val wallNow = System.currentTimeMillis()

        synchronized(feedLock) { pruneExpiredL1Locked(feedL1, now, maxAgeMs) }
        synchronized(detailLock) { pruneExpiredL1Locked(detailL1, now, maxAgeMs) }
        synchronized(commentsLock) { pruneExpiredL1Locked(commentsL1, now, maxAgeMs) }
        synchronized(relatedLock) { pruneExpiredL1Locked(relatedL1, now, maxAgeMs) }

        diskRwLock.write {
            if (!diskDir.isDirectory) return@write HygieneSweepReport()
            val files = diskDir.listFiles() ?: return@write HygieneSweepReport()
            synchronized(indexLock) {
                var deletedCount = 0
                var reclaimedBytes = 0L
                for (file in files) {
                    if (!file.isFile) continue
                    val name = file.name
                    if (name.endsWith(".tmp")) {
                        val mtime = file.lastModified()
                        if (mtime > 0L && (wallNow - mtime) >= STALE_TMP_AGE_MS) {
                            val len = file.length().coerceAtLeast(0L)
                            val deleted = try {
                                file.delete()
                            } catch (_: SecurityException) {
                                false
                            }
                            if (deleted) {
                                deletedCount++
                                reclaimedBytes += len
                            }
                        }
                        continue
                    }
                    if (pendingWrites.containsKey(name)) continue
                    val mtime = file.lastModified()
                    if (mtime > 0L && (now - mtime) >= maxAgeMs) {
                        val len = file.length().coerceAtLeast(0L)
                        val deleted = try {
                            file.delete()
                        } catch (_: SecurityException) {
                            false
                        }
                        if (deleted) {
                            deletedCount++
                            reclaimedBytes += len
                            if (diskIndexLoaded) {
                                val removed = diskIndex.remove(name)
                                if (removed != null) {
                                    totalDiskBytes = (totalDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                                }
                            }
                        }
                    }
                }
                HygieneSweepReport(
                    deletedFileCount = deletedCount,
                    reclaimedBytes = reclaimedBytes
                )
            }
        }
    }

    private fun <T> pruneExpiredL1Locked(
        map: LinkedHashMap<String, TimedEntry<T>>,
        nowMs: Long,
        maxAgeMs: Long
    ) {
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            val storedAt = iter.next().value.storedAtMs
            if (storedAt > 0L && (nowMs - storedAt) >= maxAgeMs) {
                iter.remove()
            }
        }
    }

    private fun ensureDiskIndexLoadedLocked() {
        if (diskIndexLoaded) return
        diskIndex.clear()
        totalDiskBytes = 0L
        val files = diskDir.listFiles()
        if (files != null) {
            val nowMs = System.currentTimeMillis()
            for (file in files) {
                if (!file.isFile) continue
                val name = file.name
                if (name.endsWith(".tmp")) {
                    val mtime = file.lastModified()
                    if (mtime > 0L && (nowMs - mtime) > STALE_TMP_AGE_MS) {
                        runCatching { file.delete() }
                    }
                    continue
                }
                if (name.endsWith(".json")) {
                    val len = file.length().coerceAtLeast(0L)
                    diskIndex[name] = DiskMeta(len, file.lastModified())
                    totalDiskBytes += len
                    if (ApiCachePolicy.isLegacy40HexFileName(name)) {
                        hasLegacy40HexFiles = true
                    }
                }
            }
        }
        diskIndexLoaded = true
    }

    private fun pruneDiskIndexLocked() {
        if (totalDiskBytes <= maxDiskBytes || diskIndex.isEmpty()) return
        val targetBytes = (maxDiskBytes * 85L) / 100L
        val metas = ArrayList<DiskEntryMeta>(diskIndex.size)
        for ((name, meta) in diskIndex) {
            metas.add(DiskEntryMeta(name, meta.sizeBytes, meta.lastAccessedMs))
        }
        val toDelete = ApiCachePolicy.selectDiskEvictions(metas, maxDiskBytes, targetBytes)
        for (name in toDelete) {
            runCatching { File(diskDir, name).delete() }
            val removed = diskIndex.remove(name)
            if (removed != null) {
                totalDiskBytes = (totalDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
            }
        }
    }

    private fun isWriteSupersededOrInvalidated(fileName: String, prefix: String, seq: Long): Boolean {
        if (allInvalidatedSeq > 0L && seq <= allInvalidatedSeq) return true
        if (prefix == PREFIX_FEED && feedInvalidatedSeq > 0L && seq <= feedInvalidatedSeq) return true
        if ((prefix == PREFIX_RELATED || prefix == PREFIX_RELATED_EXPANDED) && relatedInvalidatedSeq > 0L && seq <= relatedInvalidatedSeq) return true
        val entrySeq = entryInvalidatedSeq[fileName]
        return entrySeq != null && seq <= entrySeq
    }

    private fun deleteDiskEntry(rawKey: String, prefix: String) {
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val legacyName = if (hasLegacy40HexFiles) {
            ApiCachePolicy.legacySha256DiskFileNameForKey(rawKey, prefix)
        } else {
            null
        }
        val seq = seqGenerator.incrementAndGet()
        entryInvalidatedSeq[fileName] = seq
        if (legacyName != null) {
            entryInvalidatedSeq[legacyName] = seq
            pendingWrites.remove(legacyName)
        }
        pendingWrites.remove(fileName)
        diskRwLock.write {
            runCatching { File(diskDir, fileName).delete() }
            if (legacyName != null) {
                runCatching { File(diskDir, legacyName).delete() }
            }
            synchronized(indexLock) {
                if (diskIndexLoaded) {
                    val removed = diskIndex.remove(fileName)
                    if (removed != null) {
                        totalDiskBytes = (totalDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                    }
                    if (legacyName != null) {
                        val removedLegacy = diskIndex.remove(legacyName)
                        if (removedLegacy != null) {
                            totalDiskBytes = (totalDiskBytes - removedLegacy.sizeBytes).coerceAtLeast(0L)
                        }
                    }
                }
            }
        }
    }

    private fun writeEnvelope(
        rawKey: String,
        prefix: String,
        storedAtMs: Long,
        payload: JSONObject,
        seq: Long = seqGenerator.incrementAndGet()
    ) {
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val executor = diskWriterExecutor
        if (executor == null) {
            persistEnvelopeToDisk(fileName, prefix, rawKey, storedAtMs, payload, seq)
            return
        }
        val pending = PendingDiskWrite(fileName, prefix, rawKey, storedAtMs, payload, seq)
        val installed = pendingWrites.compute(fileName) { _, cur ->
            if (cur != null && cur.seq > seq) cur else pending
        }
        if (installed !== pending) return
        runCatching {
            executor.execute {
                try {
                    if (pendingWrites[fileName] !== pending) return@execute
                    if (isWriteSupersededOrInvalidated(fileName, prefix, seq)) return@execute
                    persistEnvelopeToDisk(fileName, prefix, rawKey, storedAtMs, payload, seq)
                } finally {
                    pendingWrites.remove(fileName, pending)
                }
            }
        }.onFailure {
            pendingWrites.remove(fileName, pending)
        }
    }

    private fun persistEnvelopeToDisk(
        fileName: String,
        prefix: String,
        rawKey: String,
        storedAtMs: Long,
        payload: JSONObject,
        seq: Long
    ) {
        if (isWriteSupersededOrInvalidated(fileName, prefix, seq)) return
        val envelope = JSONObject().apply {
            put("v", ENVELOPE_VERSION)
            put("k", rawKey)
            put("t", storedAtMs)
            put("p", payload)
        }
        val rawBytes = envelope.toString().toByteArray(StandardCharsets.UTF_8)
        val bytes = MetaLz4Codec.compressJsonFrame(rawBytes)
        val count = writeCounter.incrementAndGet()
        diskRwLock.write {
            if (isWriteSupersededOrInvalidated(fileName, prefix, seq)) return
            val target = File(diskDir, fileName)
            val tmp = File(diskDir, "$fileName.$count.tmp")
            val written = try {
                if (!diskDir.exists()) diskDir.mkdirs()
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                }
                target.setLastModified(storedAtMs)
                true
            } catch (_: Throwable) {
                false
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
            if (written) {
                synchronized(indexLock) {
                    ensureDiskIndexLoadedLocked()
                    val prev = diskIndex[fileName]
                    val newLen = bytes.size.toLong()
                    if (prev != null) {
                        totalDiskBytes = (totalDiskBytes - prev.sizeBytes + newLen).coerceAtLeast(0L)
                        prev.sizeBytes = newLen
                        prev.lastAccessedMs = storedAtMs
                        prev.writtenSeq = seq
                    } else {
                        diskIndex[fileName] = DiskMeta(newLen, storedAtMs, seq)
                        totalDiskBytes += newLen
                    }
                    if (totalDiskBytes > maxDiskBytes) {
                        pruneDiskIndexLocked()
                    }
                }
            }
        }
    }

    private fun purgeCorruptDiskEntry(fileName: String) {
        diskRwLock.write {
            runCatching { File(diskDir, fileName).delete() }
            synchronized(indexLock) {
                if (diskIndexLoaded) {
                    val removed = diskIndex.remove(fileName)
                    if (removed != null) {
                        totalDiskBytes = (totalDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                    }
                }
            }
        }
    }

    private fun <T> readEnvelope(
        rawKey: String,
        prefix: String,
        fileName: String,
        decoder: (JSONObject) -> T
    ): TimedEntry<T>? {
        val pending = pendingWrites[fileName]
        if (pending != null &&
            pending.rawKey == rawKey &&
            !isWriteSupersededOrInvalidated(fileName, prefix, pending.seq)
        ) {
            return runCatching {
                TimedEntry(decoder(pending.payload), pending.storedAtMs)
            }.getOrNull()
        }
        val definiteMiss = synchronized(indexLock) {
            ensureDiskIndexLoadedLocked()
            val meta = diskIndex[fileName]
            if (meta != null) {
                isWriteSupersededOrInvalidated(fileName, prefix, meta.writtenSeq)
            } else if (hasLegacy40HexFiles) {
                val legacyName = ApiCachePolicy.legacySha256DiskFileNameForKey(rawKey, prefix)
                val legacyMeta = diskIndex[legacyName]
                legacyMeta == null ||
                    isWriteSupersededOrInvalidated(fileName, prefix, legacyMeta.writtenSeq) ||
                    isWriteSupersededOrInvalidated(legacyName, prefix, legacyMeta.writtenSeq)
            } else {
                true
            }
        }
        if (definiteMiss) return null
        var sawFileOnDisk = false
        var migratedLegacyName: String? = null
        val rawText = diskRwLock.read {
            var file = File(diskDir, fileName)
            if (!file.isFile && hasLegacy40HexFiles) {
                val legacyName = ApiCachePolicy.legacySha256DiskFileNameForKey(rawKey, prefix)
                val legacyFile = File(diskDir, legacyName)
                if (legacyFile.isFile) {
                    migratedLegacyName = legacyName
                    file = legacyFile
                }
            }
            if (!file.isFile) return@read null
            sawFileOnDisk = true
            val fileBytes = runCatching { file.readBytes() }.getOrNull() ?: return@read null
            val decodedBytes = runCatching { MetaLz4Codec.decompressAuto(fileBytes) }.getOrNull() ?: return@read null
            runCatching { String(decodedBytes, StandardCharsets.UTF_8) }.getOrNull()
        }
        val legacySourceName = migratedLegacyName
        if (rawText == null) {
            if (sawFileOnDisk) purgeCorruptDiskEntry(legacySourceName ?: fileName)
            return null
        }
        val parsed = runCatching {
            val env = JSONObject(rawText)
            if (env.optInt("v", 0) != ENVELOPE_VERSION) return@runCatching null
            if (env.optString("k") != rawKey) return@runCatching null
            val storedAt = env.optLong("t", 0L)
            if (storedAt <= 0L) return@runCatching null
            val payload = env.optJSONObject("p") ?: return@runCatching null
            TimedEntry(decoder(payload), storedAt)
        }.getOrNull()
        if (parsed == null) {
            purgeCorruptDiskEntry(legacySourceName ?: fileName)
            return null
        }
        val now = clockMs()
        if (legacySourceName != null) {
            diskRwLock.write {
                val legacyFile = File(diskDir, legacySourceName)
                val targetFile = File(diskDir, fileName)
                val renamed = legacyFile.isFile && !targetFile.exists() && runCatching { legacyFile.renameTo(targetFile) }.getOrDefault(false)
                if (renamed) {
                    synchronized(indexLock) {
                        val moved = diskIndex.remove(legacySourceName)
                        if (moved != null) {
                            moved.lastAccessedMs = now
                            diskIndex[fileName] = moved
                        } else {
                            val len = targetFile.length().coerceAtLeast(0L)
                            diskIndex[fileName] = DiskMeta(len, now)
                            totalDiskBytes += len
                        }
                    }
                }
            }
        } else {
            synchronized(indexLock) {
                diskIndex[fileName]?.lastAccessedMs = now
            }
        }
        return parsed
    }

    private fun encodeFeedPage(fp: FeedPage): JSONObject {
        val arr = JSONArray()
        for (g in fp.galleries) arr.put(encodeSummary(g))
        return JSONObject().apply {
            put("page", fp.page)
            put("totalPages", fp.totalPages)
            put("galleries", arr)
        }
    }

    private fun decodeFeedPage(obj: JSONObject): FeedPage {
        val arr = obj.optJSONArray("galleries") ?: JSONArray()
        val list = ArrayList<GallerySummary>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { list.add(decodeSummary(it)) }
        }
        return FeedPage(
            galleries = list,
            page = obj.optInt("page", 1).coerceAtLeast(1),
            totalPages = obj.optInt("totalPages", 1).coerceAtLeast(1)
        )
    }

    private fun encodeSummary(g: GallerySummary): JSONObject {
        return JSONObject().apply {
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
                val idsArr = JSONArray()
                for (tid in g.rawTagIds) idsArr.put(tid)
                put("tagIds", idsArr)
            }
        }
    }

    private fun decodeSummary(obj: JSONObject): GallerySummary {
        val lang = runCatching { Language.valueOf(obj.optString("lang", Language.UNKNOWN.name)) }
            .getOrDefault(Language.UNKNOWN)
        val rawIdsArr = obj.optJSONArray("tagIds")
        val rawTagIds = if (rawIdsArr != null && rawIdsArr.length() > 0) {
            HashSet<Int>(rawIdsArr.length()).apply {
                for (i in 0 until rawIdsArr.length()) {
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
            tags = decodeTags(obj.optJSONArray("tags")),
            statusName = if (obj.has("statusName") && !obj.isNull("statusName")) obj.optString("statusName") else null,
            statusColorArgb = if (obj.has("statusColor") && !obj.isNull("statusColor")) obj.optInt("statusColor") else null,
            isLocal = obj.optBoolean("isLocal", false),
            localFolderPath = if (obj.has("localPath") && !obj.isNull("localPath")) {
                obj.optString("localPath").takeIf { it.isNotBlank() }
            } else {
                null
            },
            needsHydration = obj.optBoolean("needsHydration", false),
            searchTitles = obj.optString("searchTitles", ""),
            titlePretty = obj.optString("tp", ""),
            titleEnglish = obj.optString("te", ""),
            titleJapanese = obj.optString("tj", ""),
            rawTagIds = rawTagIds
        )
    }

    private fun encodeGalleryDetail(d: GalleryDetail): JSONObject {
        val pagesArr = JSONArray()
        for (p in d.pages) {
            pagesArr.put(
                JSONObject().apply {
                    put("i", p.index)
                    put("u", p.imageUrl)
                    if (p.thumbUrl != null) put("t", p.thumbUrl)
                    put("w", p.width)
                    put("h", p.height)
                    if (p.localPath != null) put("lp", p.localPath)
                }
            )
        }
        val relArr = JSONArray()
        for (r in d.related) relArr.put(encodeSummary(r))
        return JSONObject().apply {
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
            put("pages", pagesArr)
            put("tags", encodeTags(d.tags))
            put("lang", d.language.name)
            put("related", relArr)
            put("onlineFav", d.onlineFavorite)
            if (d.commentCount >= 0) put("commentCount", d.commentCount)
            put("isLocal", d.isLocal)
            if (d.localFolderPath != null) put("localPath", d.localFolderPath)
            put("maxW", d.maxSize.width)
            put("maxH", d.maxSize.height)
            put("minW", d.minSize.width)
            put("minH", d.minSize.height)
        }
    }

    private fun decodeGalleryDetail(obj: JSONObject): GalleryDetail {
        val pagesArr = obj.optJSONArray("pages") ?: JSONArray()
        val pages = ArrayList<Page>(pagesArr.length())
        for (i in 0 until pagesArr.length()) {
            val po = pagesArr.optJSONObject(i) ?: continue
            pages.add(
                Page(
                    index = po.optInt("i", i),
                    imageUrl = po.optString("u"),
                    thumbUrl = if (po.has("t") && !po.isNull("t")) po.optString("t") else null,
                    width = po.optInt("w", 0),
                    height = po.optInt("h", 0),
                    localPath = if (po.has("lp") && !po.isNull("lp")) {
                        po.optString("lp").takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                )
            )
        }
        val relArr = obj.optJSONArray("related") ?: JSONArray()
        val related = ArrayList<GallerySummary>(relArr.length())
        for (i in 0 until relArr.length()) {
            relArr.optJSONObject(i)?.let { related.add(decodeSummary(it)) }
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
            tags = decodeTags(obj.optJSONArray("tags")),
            language = lang,
            related = related,
            onlineFavorite = obj.optBoolean("onlineFav", false),
            commentCount = obj.optInt("commentCount", -1),
            isLocal = obj.optBoolean("isLocal", false),
            localFolderPath = if (obj.has("localPath") && !obj.isNull("localPath")) {
                obj.optString("localPath").takeIf { it.isNotBlank() }
            } else {
                null
            },
            maxSize = Size(obj.optInt("maxW", 0), obj.optInt("maxH", 0)),
            minSize = Size(obj.optInt("minW", 0), obj.optInt("minH", 0))
        )
    }

    private fun encodeCommentsPage(cp: CommentsPage): JSONObject {
        val arr = JSONArray()
        for (c in cp.comments) {
            arr.put(
                JSONObject().apply {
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
        return JSONObject().apply {
            put("page", cp.page)
            put("totalPages", cp.totalPages)
            put("totalCount", cp.totalCount)
            put("comments", arr)
        }
    }

    private fun decodeCommentsPage(obj: JSONObject): CommentsPage {
        val arr = obj.optJSONArray("comments") ?: JSONArray()
        val list = ArrayList<CommentItem>(arr.length())
        for (i in 0 until arr.length()) {
            val co = arr.optJSONObject(i) ?: continue
            list.add(
                CommentItem(
                    id = co.optInt("id", 0),
                    galleryId = co.optInt("gid", 0),
                    posterId = co.optInt("pid", 0),
                    posterUsername = co.optString("un"),
                    posterSlug = co.optString("slug"),
                    posterAvatarUrl = if (co.has("av") && !co.isNull("av")) co.optString("av") else null,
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

    private fun encodeRelatedList(list: List<GallerySummary>): JSONObject {
        val arr = JSONArray()
        for (item in list) arr.put(encodeSummary(item))
        return JSONObject().apply { put("items", arr) }
    }

    private fun decodeRelatedList(obj: JSONObject): List<GallerySummary> {
        val arr = obj.optJSONArray("items") ?: JSONArray()
        val list = ArrayList<GallerySummary>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { list.add(decodeSummary(it)) }
        }
        return list
    }

    private fun encodeTags(tagList: TagList): JSONArray {
        val arr = JSONArray()
        for (t in tagList.allTags) {
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("n", t.name)
                    put("c", t.count)
                    put("t", t.type.id)
                    put("s", t.status.ordinal)
                    put("o", t.online)
                }
            )
        }
        return arr
    }

    private fun decodeTags(arr: JSONArray?): TagList {
        if (arr == null || arr.length() == 0) return TagList()
        val flat = ArrayList<Tag>(arr.length())
        for (i in 0 until arr.length()) {
            val to = arr.optJSONObject(i) ?: continue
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

    private fun <K, V> lruMap(capacity: Int): LinkedHashMap<K, V> {
        return object : LinkedHashMap<K, V>(capacity, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
                return size > capacity
            }
        }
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
