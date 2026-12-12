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
import com.kana.meta.data.network.CommentsPage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

class MetaApiCache(
    private val diskDir: File,
    private val ttlMs: Long = ApiCachePolicy.DEFAULT_TTL_MS,
    private val maxDiskBytes: Long = ApiCachePolicy.MAX_DISK_BYTES,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private data class TimedEntry<T>(
        val value: T,
        val storedAtMs: Long
    )

    private val feedLock = Any()
    private val detailLock = Any()
    private val commentsLock = Any()
    private val relatedLock = Any()
    private val diskLock = Any()
    private val writeCounter = AtomicInteger(0)

    private val feedL1 = lruMap<String, TimedEntry<FeedPage>>(ApiCachePolicy.L1_FEED_CAPACITY)
    private val detailL1 = lruMap<String, TimedEntry<GalleryDetail>>(ApiCachePolicy.L1_DETAIL_CAPACITY)
    private val commentsL1 = lruMap<String, TimedEntry<CommentsPage>>(ApiCachePolicy.L1_COMMENTS_CAPACITY)
    private val relatedL1 = lruMap<String, TimedEntry<List<GallerySummary>>>(ApiCachePolicy.L1_RELATED_CAPACITY)

    init {
        runCatching { diskDir.mkdirs() }
    }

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
        val disk = readEnvelope(key, PREFIX_FEED, ::decodeFeedPage) ?: return CacheLookup(null, CacheFreshness.MISS)
        synchronized(feedLock) { feedL1[key] = disk }
        return CacheLookup(
            value = disk.value,
            freshness = ApiCachePolicy.evaluateFreshness(disk.storedAtMs, now, ttlMs),
            storedAtMs = disk.storedAtMs
        )
    }

    fun putFeed(key: String, feedPage: FeedPage) {
        val now = clockMs()
        synchronized(feedLock) { feedL1[key] = TimedEntry(feedPage, now) }
        writeEnvelope(key, PREFIX_FEED, now, encodeFeedPage(feedPage))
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
        val disk = readEnvelope(key, PREFIX_DETAIL, ::decodeGalleryDetail)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        synchronized(detailLock) { detailL1[key] = disk }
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
        synchronized(detailLock) { detailL1[key] = TimedEntry(detail, now) }
        writeEnvelope(key, PREFIX_DETAIL, now, encodeGalleryDetail(detail))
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
        val disk = readEnvelope(key, PREFIX_COMMENTS, ::decodeCommentsPage)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        synchronized(commentsLock) { commentsL1[key] = disk }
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
        synchronized(commentsLock) { commentsL1[key] = TimedEntry(commentsPage, now) }
        writeEnvelope(key, PREFIX_COMMENTS, now, encodeCommentsPage(commentsPage))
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
        val disk = readEnvelope(key, PREFIX_RELATED, ::decodeRelatedList)
            ?: return CacheLookup(null, CacheFreshness.MISS)
        synchronized(relatedLock) { relatedL1[key] = disk }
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
        synchronized(relatedLock) { relatedL1[key] = TimedEntry(related, now) }
        writeEnvelope(key, PREFIX_RELATED, now, encodeRelatedList(related))
    }

    fun invalidateFeedKey(key: String) {
        synchronized(feedLock) { feedL1.remove(key) }
        deleteDiskEntry(key, PREFIX_FEED)
    }

    fun invalidateAllFeeds() {
        synchronized(feedLock) { feedL1.clear() }
        synchronized(diskLock) {
            diskDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("${PREFIX_FEED}_")) {
                    runCatching { file.delete() }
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

    fun clearMemoryOnly() {
        synchronized(feedLock) { feedL1.clear() }
        synchronized(detailLock) { detailL1.clear() }
        synchronized(commentsLock) { commentsL1.clear() }
        synchronized(relatedLock) { relatedL1.clear() }
    }

    fun clearAll() {
        clearMemoryOnly()
        synchronized(diskLock) {
            diskDir.listFiles()?.forEach { file ->
                if (file.isFile) runCatching { file.delete() }
            }
        }
    }

    fun diskUsageBytes(): Long {
        return synchronized(diskLock) {
            diskDir.listFiles()?.sumOf { if (it.isFile && it.name.endsWith(".json")) it.length() else 0L } ?: 0L
        }
    }

    fun pruneDiskIfNeeded(force: Boolean = true) {
        if (!force && writeCounter.get() % 8 != 0) return
        synchronized(diskLock) {
            val files = diskDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") } ?: return
            val metas = files.map { DiskEntryMeta(it.name, it.length(), it.lastModified()) }
            val toDelete = ApiCachePolicy.selectDiskEvictions(metas, maxDiskBytes)
            for (name in toDelete) {
                runCatching { File(diskDir, name).delete() }
            }
        }
    }

    private fun deleteDiskEntry(rawKey: String, prefix: String) {
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        synchronized(diskLock) {
            runCatching { File(diskDir, fileName).delete() }
        }
    }

    private fun writeEnvelope(rawKey: String, prefix: String, storedAtMs: Long, payload: JSONObject) {
        val envelope = JSONObject().apply {
            put("v", ENVELOPE_VERSION)
            put("k", rawKey)
            put("t", storedAtMs)
            put("p", payload)
        }
        val bytes = envelope.toString().toByteArray(StandardCharsets.UTF_8)
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val count = writeCounter.incrementAndGet()
        synchronized(diskLock) {
            runCatching {
                if (!diskDir.exists()) diskDir.mkdirs()
                val target = File(diskDir, fileName)
                val tmp = File(diskDir, "$fileName.$count.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                }
                target.setLastModified(storedAtMs)
            }
            if (count % 8 == 0) {
                val files = diskDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") } ?: return
                val metas = files.map { DiskEntryMeta(it.name, it.length(), it.lastModified()) }
                val toDelete = ApiCachePolicy.selectDiskEvictions(metas, maxDiskBytes)
                for (name in toDelete) {
                    runCatching { File(diskDir, name).delete() }
                }
            }
        }
    }

    private fun <T> readEnvelope(
        rawKey: String,
        prefix: String,
        decoder: (JSONObject) -> T
    ): TimedEntry<T>? {
        val fileName = ApiCachePolicy.diskFileNameForKey(rawKey, prefix)
        val rawText = synchronized(diskLock) {
            val file = File(diskDir, fileName)
            if (!file.isFile) return null
            val text = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return null
            runCatching { file.setLastModified(clockMs()) }
            text
        }
        return runCatching {
            val env = JSONObject(rawText)
            if (env.optInt("v", 0) != ENVELOPE_VERSION) return null
            if (env.optString("k") != rawKey) return null
            val storedAt = env.optLong("t", 0L)
            if (storedAt <= 0L) return null
            val payload = env.optJSONObject("p") ?: return null
            TimedEntry(decoder(payload), storedAt)
        }.getOrNull()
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
        }
    }

    private fun decodeSummary(obj: JSONObject): GallerySummary {
        val lang = runCatching { Language.valueOf(obj.optString("lang", Language.UNKNOWN.name)) }
            .getOrDefault(Language.UNKNOWN)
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
            localFolderPath = if (obj.has("localPath") && !obj.isNull("localPath")) obj.optString("localPath") else null,
            needsHydration = obj.optBoolean("needsHydration", false)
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
                    localPath = if (po.has("lp") && !po.isNull("lp")) po.optString("lp") else null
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
            isLocal = obj.optBoolean("isLocal", false),
            localFolderPath = if (obj.has("localPath") && !obj.isNull("localPath")) obj.optString("localPath") else null,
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
        private const val PREFIX_FEED: String = "f"
        private const val PREFIX_DETAIL: String = "d"
        private const val PREFIX_COMMENTS: String = "c"
        private const val PREFIX_RELATED: String = "r"
    }
}
