package com.kana.meta.data.cache

import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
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
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path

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
        val bytes: ByteArray,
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
    private val diskMetaIndex = LinkedHashMap<String, DiskEntryMeta>()
    private var trackedDiskBytes: Long = 0L
    private var writeSeq: Long = 0L
    private var minValidFeedWriteSeq: Long = 0L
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
        val disk = readEnvelope(key, PREFIX_FEED, ::decodeFeedPage) ?: return CacheLookup(null, CacheFreshness.MISS)
        feedLock.withLock { feedL1[key] = disk }
        return CacheLookup(
            value = disk.value,
            freshness = ApiCachePolicy.evaluateFreshness(disk.storedAtMs, now, ttlMs),
            storedAtMs = disk.storedAtMs
        )
    }

    fun putFeed(key: String, feedPage: FeedPage) {
        val now = clockMs()
        feedLock.withLock { feedL1[key] = TimedEntry(feedPage, now) }
        writeEnvelope(key, PREFIX_FEED, now, encodeFeedPage(feedPage))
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
        val disk = readEnvelope(key, PREFIX_DETAIL, ::decodeGalleryDetail)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        detailLock.withLock { detailL1[key] = disk }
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
        detailLock.withLock { detailL1[key] = TimedEntry(detail, now) }
        writeEnvelope(key, PREFIX_DETAIL, now, encodeGalleryDetail(detail))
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
        val disk = readEnvelope(key, PREFIX_COMMENTS, ::decodeCommentsPage)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        commentsLock.withLock { commentsL1[key] = disk }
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
        commentsLock.withLock { commentsL1[key] = TimedEntry(commentsPage, now) }
        writeEnvelope(key, PREFIX_COMMENTS, now, encodeCommentsPage(commentsPage))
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
        val disk = readEnvelope(key, PREFIX_RELATED, ::decodeRelatedList)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        relatedLock.withLock { relatedL1[key] = disk }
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
        relatedLock.withLock { relatedL1[key] = TimedEntry(related, now) }
        writeEnvelope(key, PREFIX_RELATED, now, encodeRelatedList(related))
    }

    fun invalidateFeedKey(key: String) {
        feedLock.withLock { feedL1.remove(key) }
        deleteDiskEntry(key, PREFIX_FEED)
    }

    fun invalidateAllFeeds() {
        feedLock.withLock { feedL1.clear() }
        val (snapshotMinSeq, namesToDelete) = diskLock.withLock {
            writeSeq += 1L
            minValidFeedWriteSeq = writeSeq
            val pendingIter = pendingWrites.entries.iterator()
            while (pendingIter.hasNext()) {
                if (pendingIter.next().value.prefix == PREFIX_FEED) {
                    pendingIter.remove()
                }
            }
            val targets = if (diskIndexHydrated) {
                val matched = diskMetaIndex.keys.filter { it.startsWith("${PREFIX_FEED}_") }
                for (name in matched) {
                    val removed = diskMetaIndex.remove(name)
                    if (removed != null) {
                        trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                    }
                }
                matched
            } else {
                null
            }
            minValidFeedWriteSeq to targets
        }
        enqueueDiskIo {
            val filesToDelete = namesToDelete ?: diskLock.withLock {
                ensureDiskIndexHydratedLocked()
                val matched = diskMetaIndex.keys.filter {
                    it.startsWith("${PREFIX_FEED}_") && (fileWriteSeq[it] ?: 0L) <= snapshotMinSeq
                }
                for (name in matched) {
                    val removed = diskMetaIndex.remove(name)
                    if (removed != null) {
                        trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                    }
                }
                matched
            }
            for (name in filesToDelete) {
                val stillStale = diskLock.withLock { (fileWriteSeq[name] ?: 0L) <= snapshotMinSeq }
                if (stillStale) {
                    runCatching { fs.delete(diskDir / name) }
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
            pendingWrites.clear()
            entryInvalidatedSeq.clear()
            diskMetaIndex.clear()
            fileWriteSeq.clear()
            trackedDiskBytes = 0L
            diskIndexHydrated = true
            writeSeq
        }
        enqueueDiskIo {
            val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            for (file in files) {
                val stillStale = diskLock.withLock { (fileWriteSeq[file.name] ?: 0L) <= clearSeq }
                if (stillStale) {
                    runCatching { fs.delete(file) }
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
                total = (total - prevSize + pw.bytes.size.toLong()).coerceAtLeast(0L)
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
        val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
        for (f in files) {
            if (f.name.endsWith(".json")) {
                val size = runCatching { fs.metadataOrNull(f)?.size ?: 0L }.getOrDefault(0L)
                val mtime = PlatformFs.lastModifiedMillis(f)
                diskMetaIndex[f.name] = DiskEntryMeta(f.name, size, mtime)
                trackedDiskBytes += size
            }
        }
        diskIndexHydrated = true
    }

    private fun pruneDiskLocked() {
        if (diskMetaIndex.isEmpty() || trackedDiskBytes <= maxDiskBytes) return
        val toDelete = ApiCachePolicy.selectDiskEvictions(diskMetaIndex.values.toList(), maxDiskBytes)
        for (name in toDelete) {
            val removed = diskMetaIndex.remove(name)
            if (removed != null) {
                trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
            }
            fileWriteSeq.remove(name)
            runCatching { fs.delete(diskDir / name) }
        }
    }

    private fun isWriteInvalidatedLocked(fileName: String, prefix: String, seq: Long): Boolean {
        if (seq <= allInvalidatedSeq) return true
        if (prefix == PREFIX_FEED && seq <= minValidFeedWriteSeq) return true
        val entrySeq = entryInvalidatedSeq[fileName]
        return entrySeq != null && seq <= entrySeq
    }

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
            writeSeq
        }
        enqueueDiskIo {
            val stillInvalidated = diskLock.withLock {
                (fileWriteSeq[fileName] ?: 0L) <= seq
            }
            if (stillInvalidated) {
                runCatching { fs.delete(diskDir / fileName) }
            }
        }
    }

    private fun writeEnvelope(rawKey: String, prefix: String, storedAtMs: Long, payload: JsonObject) {
        val envelope = buildJsonObject {
            put("v", ENVELOPE_VERSION)
            put("k", rawKey)
            put("t", storedAtMs)
            put("p", payload)
        }
        val bytes = envelope.toString().encodeToByteArray()
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val pending = diskLock.withLock {
            writeSeq += 1L
            val seq = writeSeq
            fileWriteSeq[fileName] = seq
            val item = PendingWrite(fileName, prefix, rawKey, storedAtMs, bytes, seq)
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
            val wroteOk = runCatching {
                fs.createDirectories(diskDir)
                PlatformFs.atomicWriteBytes(diskDir / fileName, pending.bytes)
                true
            }.getOrDefault(false)
            diskLock.withLock {
                ensureDiskIndexHydratedLocked()
                writeCounter++
                if (pendingWrites[fileName] === pending) {
                    pendingWrites.remove(fileName)
                }
                if (wroteOk && !isWriteInvalidatedLocked(fileName, prefix, pending.seq)) {
                    val prev = diskMetaIndex.put(
                        fileName,
                        DiskEntryMeta(fileName, pending.bytes.size.toLong(), pending.storedAtMs)
                    )
                    if (prev != null) {
                        trackedDiskBytes = (trackedDiskBytes - prev.sizeBytes).coerceAtLeast(0L)
                    }
                    trackedDiskBytes += pending.bytes.size.toLong()
                    if (trackedDiskBytes > maxDiskBytes) {
                        pruneDiskLocked()
                    }
                } else if (!wroteOk) {
                    val removed = diskMetaIndex.remove(fileName)
                    if (removed != null) {
                        trackedDiskBytes = (trackedDiskBytes - removed.sizeBytes).coerceAtLeast(0L)
                    }
                }
            }
        }
    }

    private fun <T> readEnvelope(
        rawKey: String,
        prefix: String,
        decoder: (JsonObject) -> T
    ): TimedEntry<T>? {
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val rawText = diskLock.withLock {
            val pending = pendingWrites[fileName]
            if (pending != null &&
                pending.rawKey == rawKey &&
                !isWriteInvalidatedLocked(fileName, prefix, pending.seq)
            ) {
                pending.bytes.decodeToString()
            } else {
                val lastSeq = fileWriteSeq[fileName] ?: 0L
                if (lastSeq > 0L && isWriteInvalidatedLocked(fileName, prefix, lastSeq)) {
                    return null
                }
                if (prefix == PREFIX_FEED && lastSeq > 0L && lastSeq <= minValidFeedWriteSeq) {
                    return null
                }
                val file = diskDir / fileName
                if (!fs.exists(file)) return null
                runCatching { fs.read(file) { readUtf8() } }.getOrNull() ?: return null
            }
        }
        val env = MetaJson.parseObjectOrNull(rawText) ?: return null
        if (env.optInt("v", 0) != ENVELOPE_VERSION) return null
        if (env.optString("k") != rawKey) return null
        val storedAt = env.optLong("t", 0L)
        if (storedAt <= 0L) return null
        val payload = env.optObject("p") ?: return null
        return runCatching { TimedEntry(decoder(payload), storedAt) }.getOrNull()
    }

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
    }

    private fun decodeSummary(obj: JsonObject): GallerySummary {
        val lang = runCatching { Language.valueOf(obj.optString("lang", Language.UNKNOWN.name)) }
            .getOrDefault(Language.UNKNOWN)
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
            localFolderPath = optNullableString(obj, "localPath"),
            needsHydration = obj.optBoolean("needsHydration", false),
            searchTitles = obj.optString("searchTitles", "")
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
                    localPath = optNullableString(po, "lp")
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
            isLocal = obj.optBoolean("isLocal", false),
            localFolderPath = optNullableString(obj, "localPath"),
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
        private const val PREFIX_FEED: String = "f"
        private const val PREFIX_DETAIL: String = "d"
        private const val PREFIX_COMMENTS: String = "c"
        private const val PREFIX_RELATED: String = "r"
    }
}
