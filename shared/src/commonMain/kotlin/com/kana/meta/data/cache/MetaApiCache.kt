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
    private var writeCounter: Int = 0

    private val feedL1 = BoundedLru<String, TimedEntry<FeedPage>>(ApiCachePolicy.L1_FEED_CAPACITY)
    private val detailL1 = BoundedLru<String, TimedEntry<GalleryDetail>>(ApiCachePolicy.L1_DETAIL_CAPACITY)
    private val commentsL1 = BoundedLru<String, TimedEntry<CommentsPage>>(ApiCachePolicy.L1_COMMENTS_CAPACITY)
    private val relatedL1 = BoundedLru<String, TimedEntry<List<GallerySummary>>>(ApiCachePolicy.L1_RELATED_CAPACITY)

    init {
        runCatching { fs.createDirectories(diskDir) }
    }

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
        diskLock.withLock {
            val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            for (file in files) {
                if (file.name.startsWith("${PREFIX_FEED}_")) {
                    runCatching { fs.delete(file) }
                }
            }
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
        diskLock.withLock {
            val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            for (file in files) {
                runCatching { fs.delete(file) }
            }
        }
    }

    fun diskUsageBytes(): Long = diskLock.withLock {
        val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
        var sum = 0L
        for (f in files) {
            if (f.name.endsWith(".json")) {
                sum += runCatching { fs.metadataOrNull(f)?.size ?: 0L }.getOrDefault(0L)
            }
        }
        sum
    }

    fun pruneDiskIfNeeded(force: Boolean = true) {
        diskLock.withLock {
            if (!force && writeCounter % 8 != 0) return
            pruneDiskLocked()
        }
    }

    private fun pruneDiskLocked() {
        val files = runCatching { fs.list(diskDir) }.getOrDefault(emptyList())
            .filter { it.name.endsWith(".json") }
        if (files.isEmpty()) return
        val metas = files.map { f ->
            val size = runCatching { fs.metadataOrNull(f)?.size ?: 0L }.getOrDefault(0L)
            DiskEntryMeta(f.name, size, PlatformFs.lastModifiedMillis(f))
        }
        val toDelete = ApiCachePolicy.selectDiskEvictions(metas, maxDiskBytes)
        for (name in toDelete) {
            runCatching { fs.delete(diskDir / name) }
        }
    }

    private fun deleteDiskEntry(rawKey: String, prefix: String) {
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        diskLock.withLock {
            runCatching { fs.delete(diskDir / fileName) }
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
        diskLock.withLock {
            writeCounter++
            runCatching {
                fs.createDirectories(diskDir)
                PlatformFs.atomicWriteBytes(diskDir / fileName, bytes)
            }
            if (writeCounter % 8 == 0) {
                pruneDiskLocked()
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
            val file = diskDir / fileName
            if (!fs.exists(file)) return null
            runCatching { fs.read(file) { readUtf8() } }.getOrNull() ?: return null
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
            needsHydration = obj.optBoolean("needsHydration", false)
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
