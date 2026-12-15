package com.kana.meta.data.db

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.GalleryPagesCodec
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.TagFilterPolicy
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.platform.MetaSqliteDb
import com.kana.meta.platform.MetaSqliteRow
import com.kana.meta.platform.PlatformTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okio.Buffer

data class GalleryBadgesSnapshot(
    val isFavorite: Boolean,
    val resumePage: Int,
    val currentStatus: ReadingStatus?,
    val allStatuses: List<ReadingStatus>,
    val isPendingDownload: Boolean
)

class MetaDatabase(private val helper: EntriesDatabaseHelper) {
    private val writeMutex = Mutex()

    val db: MetaSqliteDb
        get() = helper.writableDatabase

    suspend fun <T> runWrite(block: (MetaSqliteDb) -> T): T = writeMutex.withLock {
        withContext(Dispatchers.IO) {
            block(db)
        }
    }

    suspend fun clearOrphanedGalleriesAsync() = runWrite { d ->
        helper.clearOrphanedGalleries(d)
    }

    fun close() {
        helper.close()
    }

    suspend fun upsertGallery(detail: GalleryDetail) = runWrite { d ->
        upsertGalleryInternal(d, detail)
    }

    suspend fun upsertGalleryAndRecordHistory(
        detail: GalleryDetail,
        summary: GallerySummary,
        configuredCap: Int,
        userExplicitlyLowered: Boolean = false
    ): Int = runWrite { d ->
        d.transaction { tx ->
            upsertGalleryInsideTx(tx, detail)
            if (summary.id > 0) {
                addHistoryInsideTx(tx, summary, configuredCap, userExplicitlyLowered)
            } else {
                countHistoryInternal(tx)
            }
        }
    }

    private fun upsertGalleryInternal(d: MetaSqliteDb, detail: GalleryDetail) {
        d.transaction { tx ->
            upsertGalleryInsideTx(tx, detail)
        }
    }

    private fun upsertGalleryInsideTx(tx: MetaSqliteDb, detail: GalleryDetail) {
            val encodedPages = GalleryPagesCodec.encodeV2Relative(
                coverUrl = detail.coverUrl,
                thumbnailUrl = detail.thumbnailUrl,
                pages = detail.pages
            )
            tx.exec(
                "INSERT OR REPLACE INTO Gallery(" +
                    "idGallery, title_eng, title_jp, title_pretty, favorite_count, mediaId, pages, upload, maxW, maxH, minW, minH" +
                    ") VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                listOf(
                    detail.id,
                    detail.titleEnglish,
                    detail.titleJapanese,
                    detail.titlePretty,
                    detail.favoriteCount,
                    detail.mediaId,
                    encodedPages,
                    detail.uploadDateMillis,
                    detail.maxSize.width,
                    detail.maxSize.height,
                    detail.minSize.width,
                    detail.minSize.height
                )
            )
            val tags = detail.tags.allTags
            if (tags.isNotEmpty()) {
                tx.prepareBatch(
                    "INSERT OR IGNORE INTO Tags(idTag, name, type, count, status, online) VALUES(?, ?, ?, ?, ?, 0)"
                ) { stmt ->
                    for (tag in tags) {
                        stmt.execute(listOf(tag.id, tag.name, tag.type.id, tag.count, tag.status.ordinal))
                    }
                }
                tx.prepareBatch(
                    "INSERT OR IGNORE INTO GalleryTags(id_gallery, id_tag) VALUES(?, ?)"
                ) { stmt ->
                    for (tag in tags) {
                        stmt.execute(listOf(detail.id, tag.id))
                    }
                }
            }
    }

    suspend fun upsertFavoriteSummaryItem(itemJson: JsonObject, sortTime: Long?, preserveSortTime: Boolean) =
        runWrite { d ->
            d.transaction { tx ->
                upsertFavoriteSummaryInternal(tx, itemJson, sortTime, preserveSortTime)
            }
        }

    suspend fun upsertFavoriteSummaryBatch(items: List<Triple<JsonObject, Long?, Boolean>>) =
        runWrite { d ->
            if (items.isEmpty()) return@runWrite
            d.transaction { tx ->
                for ((itemJson, sortTime, preserveSortTime) in items) {
                    upsertFavoriteSummaryInternal(tx, itemJson, sortTime, preserveSortTime)
                }
            }
        }

    private fun upsertFavoriteSummaryInternal(
        tx: MetaSqliteDb,
        itemJson: JsonObject,
        sortTime: Long?,
        preserveSortTime: Boolean
    ) {
        val id = itemJson.optInt("id", -1)
        if (id <= 0) return
        val mediaId = itemJson.optString("media_id").toIntOrNull() ?: itemJson.optInt("media_id", 0)
        val titleObj = itemJson.optObject("title")
        val eng = titleObj?.optString("english").orEmpty().ifBlank { itemJson.optString("english_title") }
        val jp = titleObj?.optString("japanese").orEmpty().ifBlank { itemJson.optString("japanese_title") }
        val pretty = titleObj?.optString("pretty").orEmpty().ifBlank { eng.ifBlank { jp } }
        val favCount = itemJson.optInt("num_favorites", 0)
        val upload = itemJson.optLong("upload_date", 0L) * 1000L

        val existingPages = tx.querySingleString(
            "SELECT pages FROM Gallery WHERE idGallery = ? LIMIT 1",
            listOf(id)
        )
        val shouldWriteSummary = existingPages == null ||
            GalleryPagesCodec.detectFormat(existingPages) != GalleryPagesCodec.Format.V2_RELATIVE

        if (shouldWriteSummary) {
            tx.exec(
                "INSERT OR REPLACE INTO Gallery(" +
                    "idGallery, title_eng, title_jp, title_pretty, favorite_count, mediaId, pages, upload, maxW, maxH, minW, minH" +
                    ") VALUES(?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0, 0)",
                listOf(
                    id,
                    eng,
                    jp,
                    pretty,
                    favCount,
                    mediaId,
                    GalleryPagesCodec.FAVORITE_SUMMARY_PREFIX + itemJson.toString(),
                    upload
                )
            )
        }

        tx.exec(
            "INSERT OR IGNORE INTO Favorite(id_gallery, time) VALUES(?, ?)",
            listOf(id, sortTime ?: PlatformTime.currentTimeMillis())
        )
        if (!preserveSortTime && sortTime != null) {
            tx.exec(
                "UPDATE Favorite SET time = ? WHERE id_gallery = ?",
                listOf(sortTime, id)
            )
        }
    }

    suspend fun getGalleryById(id: Int): GalleryDetail? = withContext(Dispatchers.IO) {
        var result: GalleryDetail? = null
        db.query("SELECT * FROM Gallery WHERE idGallery = ? LIMIT 1", listOf(id)) { row ->
            if (result == null) {
                result = readGalleryDetailRow(row)
            }
        }
        result
    }

    suspend fun loadGalleryBadges(galleryId: Int): GalleryBadgesSnapshot = withContext(Dispatchers.IO) {
        val isFav = if (galleryId > 0) {
            db.querySingleInt("SELECT 1 FROM Favorite WHERE id_gallery = ? LIMIT 1", listOf(galleryId)) != null
        } else {
            false
        }
        val resume = if (galleryId > 0) {
            db.querySingleInt("SELECT page FROM Resume WHERE id_gallery = ? LIMIT 1", listOf(galleryId)) ?: -1
        } else {
            -1
        }
        var currentStatus: ReadingStatus? = null
        if (galleryId > 0) {
            val statusSql = "SELECT Status.name, Status.color FROM StatusManga " +
                "INNER JOIN Status ON Status.name = StatusManga.name WHERE StatusManga.gallery = ? LIMIT 1"
            db.query(statusSql, listOf(galleryId)) { row ->
                if (currentStatus == null) {
                    currentStatus = ReadingStatus(row.getString(0).orEmpty(), row.getInt(1))
                }
            }
        }
        val allStatuses = ArrayList<ReadingStatus>()
        db.query("SELECT name, color FROM Status ORDER BY name ASC") { row ->
            allStatuses.add(ReadingStatus(row.getString(0).orEmpty(), row.getInt(1)))
        }
        val pendingDl = if (galleryId > 0) {
            db.querySingleInt("SELECT 1 FROM Downloads WHERE id_gallery = ? LIMIT 1", listOf(galleryId)) != null
        } else {
            false
        }
        GalleryBadgesSnapshot(
            isFavorite = isFav,
            resumePage = resume,
            currentStatus = currentStatus,
            allStatuses = allStatuses,
            isPendingDownload = pendingDl
        )
    }

    suspend fun addFavorite(detail: GalleryDetail) = runWrite { d ->
        upsertGalleryInternal(d, detail)
        d.exec(
            "INSERT OR IGNORE INTO Favorite(id_gallery, time) VALUES(?, ?)",
            listOf(detail.id, PlatformTime.currentTimeMillis())
        )
    }

    suspend fun removeFavorite(galleryId: Int) = runWrite { d ->
        d.exec("DELETE FROM Favorite WHERE id_gallery = ?", listOf(galleryId))
    }

    suspend fun isFavorite(galleryId: Int): Boolean = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext false
        db.querySingleInt("SELECT 1 FROM Favorite WHERE id_gallery = ? LIMIT 1", listOf(galleryId)) != null
    }

    suspend fun getFavoriteCount(query: String = ""): Int = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            db.querySingleInt(
                "SELECT COUNT(*) FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery"
            ) ?: 0
        } else {
            val like = "%$trimmed%"
            db.querySingleInt(
                "SELECT COUNT(*) FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery " +
                    "WHERE title_eng LIKE ? OR title_jp LIKE ? OR title_pretty LIKE ?",
                listOf(like, like, like)
            ) ?: 0
        }
    }

    suspend fun getFavoritesPage(
        query: String,
        sortByTitle: Boolean,
        titleType: TitleType,
        limit: Int,
        offset: Int
    ): List<GallerySummary> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val titleCol = when (titleType) {
            TitleType.PRETTY -> "Gallery.title_pretty"
            TitleType.ENGLISH -> "Gallery.title_eng"
            TitleType.JAPANESE -> "Gallery.title_jp"
        }
        val orderBy = if (sortByTitle) "$titleCol COLLATE NOCASE ASC" else "Favorite.time DESC"
        val args = mutableListOf<Any?>()
        val where = if (trimmed.isNotEmpty()) {
            val like = "%$trimmed%"
            args.add(like)
            args.add(like)
            args.add(like)
            "WHERE Gallery.title_eng LIKE ? OR Gallery.title_jp LIKE ? OR Gallery.title_pretty LIKE ? "
        } else {
            ""
        }
        val limitClause = if (limit > 0) "LIMIT $limit OFFSET $offset" else ""
        val sql = "SELECT Gallery.*, StatusManga.name AS sm_name, Status.color AS sm_color " +
            "FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery " +
            "LEFT JOIN StatusManga ON StatusManga.gallery = Gallery.idGallery " +
            "LEFT JOIN Status ON Status.name = StatusManga.name " +
            where +
            "ORDER BY $orderBy $limitClause"

        val rawRows = ArrayList<RawGallerySummaryRow>()
        db.query(sql, args) { row ->
            rawRows.add(extractRawSummaryRow(row))
        }
        hydrateSummaryRows(rawRows, titleType)
    }

    suspend fun getFavoriteIdsOldestFirst(): List<Int> = withContext(Dispatchers.IO) {
        val ids = ArrayList<Int>()
        db.query("SELECT id_gallery FROM Favorite ORDER BY time ASC") { row ->
            ids.add(row.getInt(0))
        }
        ids
    }

    suspend fun getAllFavoriteIds(): List<Int> = withContext(Dispatchers.IO) {
        val ids = ArrayList<Int>()
        db.query("SELECT id_gallery FROM Favorite ORDER BY time DESC") { row ->
            ids.add(row.getInt(0))
        }
        ids
    }

    suspend fun getSyncBaselineIds(): Set<Int> = withContext(Dispatchers.IO) {
        val set = HashSet<Int>()
        db.query("SELECT id_gallery FROM FavoriteSyncBaseline") { row ->
            set.add(row.getInt(0))
        }
        set
    }

    suspend fun replaceSyncBaseline(ids: Collection<Int>) = runWrite { d ->
        d.transaction { tx ->
            tx.exec("DELETE FROM FavoriteSyncBaseline")
            if (ids.isNotEmpty()) {
                tx.prepareBatch("INSERT OR IGNORE INTO FavoriteSyncBaseline(id_gallery) VALUES(?)") { stmt ->
                    for (id in ids) {
                        stmt.execute(listOf(id))
                    }
                }
            }
        }
    }

    suspend fun clearSyncBaseline() = runWrite { d ->
        d.exec("DELETE FROM FavoriteSyncBaseline")
    }

    suspend fun getTagsForGallery(galleryId: Int): TagList = withContext(Dispatchers.IO) {
        readTagsForGallerySync(galleryId)
    }

    suspend fun getTagsByIds(ids: Collection<Int>): Map<Int, Tag> = withContext(Dispatchers.IO) {
        getTagsByIdsSync(ids)
    }

    suspend fun loadAllTagsCompact(): CompactTagCorpus = withContext(Dispatchers.IO) {
        val total = db.querySingleInt("SELECT COUNT(*) FROM Tags") ?: 0
        if (total <= 0) return@withContext CompactTagCorpus.EMPTY
        val ids = IntArray(total)
        val types = ByteArray(total)
        val counts = IntArray(total)
        val offsets = IntArray(total + 1)
        val out = Buffer()
        var idx = 0
        var currentOffset = 0
        db.query("SELECT idTag, name, type, count FROM Tags") { row ->
            if (idx < total) {
                ids[idx] = row.getInt(0)
                val name = row.getString(1).orEmpty()
                types[idx] = row.getInt(2).toByte()
                counts[idx] = row.getInt(3)
                offsets[idx] = currentOffset
                val raw = name.encodeToByteArray()
                out.write(raw)
                currentOffset += raw.size
                idx++
            }
        }
        offsets[idx] = currentOffset
        if (idx == total) {
            CompactTagCorpus(ids, types, counts, offsets, out.readByteArray())
        } else {
            CompactTagCorpus(
                ids = ids.copyOf(idx),
                types = types.copyOf(idx),
                counts = counts.copyOf(idx),
                nameOffsets = offsets.copyOf(idx + 1),
                nameBytes = out.readByteArray()
            )
        }
    }

    suspend fun queryTags(
        query: String,
        type: TagType?,
        onlineOnly: Boolean,
        sortByName: Boolean,
        minCount: Int,
        limit: Int = 500
    ): List<Tag> = queryTagsPaged(
        query = query,
        type = type,
        onlyApplied = !onlineOnly && type == null,
        onlyOnline = onlineOnly,
        sortByName = sortByName,
        minCount = minCount,
        limit = limit,
        offset = 0
    )

    suspend fun queryTagsPaged(
        query: String,
        type: TagType?,
        onlyApplied: Boolean,
        onlyOnline: Boolean,
        sortByName: Boolean,
        minCount: Int,
        limit: Int,
        offset: Int
    ): List<Tag> = withContext(Dispatchers.IO) {
        val built = TagFilterPolicy.buildPagedSql(
            query = query,
            type = type,
            onlyApplied = onlyApplied,
            onlyOnline = onlyOnline,
            sortByName = sortByName,
            minCount = minCount,
            limit = limit,
            offset = offset
        )
        val out = ArrayList<Tag>()
        db.query(built.sql, built.args) { row ->
            out.add(readTagRow(row))
        }
        out
    }

    suspend fun searchTagsAutocomplete(prefixOrContains: String, limit: Int = 20): List<Tag> =
        withContext(Dispatchers.IO) {
            val trimmed = prefixOrContains.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            val out = ArrayList<Tag>()
            db.query(
                "SELECT * FROM Tags WHERE name LIKE ? ORDER BY count DESC, name ASC LIMIT ?",
                listOf("%$trimmed%", limit)
            ) { row ->
                out.add(readTagRow(row))
            }
            out
        }

    suspend fun getFilteredTags(includeAvoided: Boolean = true): List<Tag> = withContext(Dispatchers.IO) {
        val sql = if (includeAvoided) {
            "SELECT * FROM Tags WHERE status IN (1, 2) ORDER BY count DESC"
        } else {
            "SELECT * FROM Tags WHERE status = ${TagStatus.ACCEPTED.ordinal} ORDER BY count DESC"
        }
        val out = ArrayList<Tag>()
        db.query(sql) { row -> out.add(readTagRow(row)) }
        out
    }

    suspend fun getAvoidedTags(includeOnline: Boolean): List<Tag> = withContext(Dispatchers.IO) {
        val sql = if (includeOnline) {
            "SELECT * FROM Tags WHERE status = ${TagStatus.AVOIDED.ordinal} OR online = 1"
        } else {
            "SELECT * FROM Tags WHERE status = ${TagStatus.AVOIDED.ordinal}"
        }
        val out = ArrayList<Tag>()
        db.query(sql) { row -> out.add(readTagRow(row).copy(status = TagStatus.AVOIDED)) }
        out
    }

    suspend fun getFilteredTagCounts(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var accepted = 0
        var avoided = 0
        db.query("SELECT status, COUNT(*) FROM Tags WHERE status IN (1, 2) GROUP BY status") { row ->
            when (row.getInt(0)) {
                TagStatus.ACCEPTED.ordinal -> accepted = row.getInt(1)
                TagStatus.AVOIDED.ordinal -> avoided = row.getInt(1)
            }
        }
        accepted to avoided
    }

    suspend fun updateTagStatus(tag: Tag, newStatus: TagStatus) = runWrite { d ->
        d.transaction { tx ->
            tx.exec(
                "INSERT OR IGNORE INTO Tags(idTag, name, type, count, status, online) VALUES(?, ?, ?, ?, ?, 0)",
                listOf(tag.id, tag.name, tag.type.id, tag.count, newStatus.ordinal)
            )
            tx.exec(
                "UPDATE Tags SET status = ? WHERE idTag = ?",
                listOf(newStatus.ordinal, tag.id)
            )
        }
    }

    suspend fun resetAllTagStatuses() = runWrite { d ->
        d.exec("UPDATE Tags SET status = ? WHERE status IN (1, 2)", listOf(TagStatus.DEFAULT.ordinal))
    }

    suspend fun setOnlineBlacklistedTags(tagIds: Set<Int>) = runWrite { d ->
        d.transaction { tx ->
            tx.exec("UPDATE Tags SET online = 0 WHERE online = 1")
            if (tagIds.isNotEmpty()) {
                tx.prepareBatch("UPDATE Tags SET online = 1 WHERE idTag = ?") { stmt ->
                    for (id in tagIds) {
                        stmt.execute(listOf(id))
                    }
                }
            }
        }
    }

    suspend fun setOnlineTagBlacklisted(tagId: Int, blacklisted: Boolean) = runWrite { d ->
        d.exec("UPDATE Tags SET online = ? WHERE idTag = ?", listOf(if (blacklisted) 1 else 0, tagId))
    }

    suspend fun getPreservedTagStatusMap(): Map<Int, Pair<Int, Int>> = withContext(Dispatchers.IO) {
        val map = HashMap<Int, Pair<Int, Int>>()
        db.query("SELECT idTag, status, online FROM Tags WHERE status IN (1, 2) OR online = 1") { row ->
            map[row.getInt(0)] = row.getInt(1) to row.getInt(2)
        }
        map
    }

    suspend fun bulkUpsertScrapedTags(
        tags: List<Tag>,
        preservedStatuses: Map<Int, Pair<Int, Int>>? = null
    ) {
        if (tags.isEmpty()) return
        val existingStatuses = preservedStatuses ?: getPreservedTagStatusMap()
        val chunkSize = 5000
        var idx = 0
        while (idx < tags.size) {
            val end = minOf(idx + chunkSize, tags.size)
            runWrite { d ->
                d.transaction { tx ->
                    tx.prepareBatch(
                        "INSERT OR REPLACE INTO Tags(idTag, name, type, count, status, online) VALUES(?, ?, ?, ?, ?, ?)"
                    ) { stmt ->
                        for (i in idx until end) {
                            val t = tags[i]
                            val preserved = existingStatuses[t.id]
                            stmt.execute(
                                listOf(
                                    t.id,
                                    t.name,
                                    t.type.id,
                                    t.count,
                                    preserved?.first ?: 0,
                                    preserved?.second ?: 0
                                )
                            )
                        }
                    }
                }
            }
            idx = end
        }
    }

    private fun countHistoryInternal(d: MetaSqliteDb): Int {
        return d.querySingleInt("SELECT COUNT(*) FROM History") ?: 0
    }

    suspend fun getHistoryCount(): Int = withContext(Dispatchers.IO) {
        countHistoryInternal(db)
    }

    suspend fun addHistory(
        summary: GallerySummary,
        configuredCap: Int,
        userExplicitlyLowered: Boolean = false
    ): Int = runWrite { d ->
        if (summary.id <= 0) return@runWrite countHistoryInternal(d)
        d.transaction { tx ->
            addHistoryInsideTx(tx, summary, configuredCap, userExplicitlyLowered)
        }
    }

    private fun addHistoryInsideTx(
        tx: MetaSqliteDb,
        summary: GallerySummary,
        configuredCap: Int,
        userExplicitlyLowered: Boolean
    ): Int {
        val existingCount = countHistoryInternal(tx)
        tx.exec(
            "INSERT OR REPLACE INTO History(id, mediaId, title, thumbType, time) VALUES(?, ?, ?, ?, ?)",
            listOf(
                summary.id,
                summary.mediaId,
                summary.title,
                summary.thumbnailUrl,
                PlatformTime.currentTimeMillis()
            )
        )
        val newCount = countHistoryInternal(tx)
        val effectiveCap = HistoryPruningPolicy.computeEffectiveCap(configuredCap, existingCount, userExplicitlyLowered)
        val excess = HistoryPruningPolicy.rowsToPrune(newCount, effectiveCap)
        if (excess > 0) {
            tx.exec(
                "DELETE FROM History WHERE id IN (SELECT id FROM History ORDER BY time ASC LIMIT ?)",
                listOf(excess)
            )
        }
        return countHistoryInternal(tx)
    }

    suspend fun pruneHistoryToCap(cap: Int) = runWrite { d ->
        if (cap <= HistoryPruningPolicy.UNLIMITED) return@runWrite
        val current = countHistoryInternal(d)
        val excess = HistoryPruningPolicy.rowsToPrune(current, cap)
        if (excess > 0) {
            d.exec(
                "DELETE FROM History WHERE id IN (SELECT id FROM History ORDER BY time ASC LIMIT ?)",
                listOf(excess)
            )
        }
    }

    suspend fun getHistory(limit: Int = 1000): List<GallerySummary> = withContext(Dispatchers.IO) {
        val lim = if (limit <= 0) "" else "LIMIT $limit"
        val rawRows = ArrayList<GallerySummary>()
        db.query("SELECT id, mediaId, title, thumbType, time FROM History ORDER BY time DESC $lim") { row ->
            val id = row.getInt(0)
            val mediaId = row.getInt(1)
            val title = row.getString(2).orEmpty()
            val rawThumb = row.getString(3).orEmpty()
            rawRows.add(
                GallerySummary(
                    id = id,
                    mediaId = mediaId,
                    title = title,
                    thumbnailUrl = resolveHistoryThumb(rawThumb, mediaId)
                )
            )
        }
        if (rawRows.isEmpty()) return@withContext emptyList()
        val ids = rawRows.mapNotNull { it.id.takeIf { gid -> gid > 0 } }.distinct()
        val tagsByGallery = readTagsForGalleriesSync(ids)
        val galleryMetaById = readPageCountsAndTitlesForGalleriesSync(ids)
        val statusByGallery = readStatusesForGalleriesSync(ids)
        rawRows.map { item ->
            val tags = tagsByGallery[item.id] ?: TagList()
            val lang = if (!tags.isEmpty()) tags.language() else Language.UNKNOWN
            val meta = galleryMetaById[item.id]
            val pageCount = meta?.first ?: item.pageCount
            val searchTitles = GallerySummary.combineSearchTitles(item.title, meta?.second)
            val status = statusByGallery[item.id]
            item.copy(
                pageCount = pageCount,
                language = lang,
                tags = tags,
                statusName = status?.name,
                statusColorArgb = status?.colorArgb,
                searchTitles = searchTitles
            )
        }
    }

    suspend fun removeHistory(galleryId: Int) = runWrite { d ->
        if (galleryId <= 0) return@runWrite
        d.exec("DELETE FROM History WHERE id = ?", listOf(galleryId))
    }

    suspend fun clearHistory() = runWrite { d ->
        d.exec("DELETE FROM History")
    }

    suspend fun getResumePage(galleryId: Int): Int = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext -1
        db.querySingleInt("SELECT page FROM Resume WHERE id_gallery = ? LIMIT 1", listOf(galleryId)) ?: -1
    }

    suspend fun setResumePage(galleryId: Int, pageOneBased: Int) = runWrite { d ->
        if (galleryId <= 0) return@runWrite
        if (pageOneBased <= 0) {
            d.exec("DELETE FROM Resume WHERE id_gallery = ?", listOf(galleryId))
        } else {
            d.exec(
                "INSERT OR REPLACE INTO Resume(id_gallery, page) VALUES(?, ?)",
                listOf(galleryId, pageOneBased)
            )
        }
    }

    suspend fun getAllStatuses(): List<ReadingStatus> = withContext(Dispatchers.IO) {
        val out = ArrayList<ReadingStatus>()
        db.query("SELECT name, color FROM Status ORDER BY name ASC") { row ->
            out.add(ReadingStatus(row.getString(0).orEmpty(), row.getInt(1)))
        }
        out
    }

    suspend fun getStatusesForGalleries(galleryIds: List<Int>): Map<Int, ReadingStatus> = withContext(Dispatchers.IO) {
        readStatusesForGalleriesSync(galleryIds)
    }

    suspend fun getStatusCounts(): Map<String, Int> = withContext(Dispatchers.IO) {
        val map = HashMap<String, Int>()
        val sql = "SELECT StatusManga.name, COUNT(*) FROM StatusManga " +
            "INNER JOIN Gallery ON StatusManga.gallery = Gallery.idGallery GROUP BY StatusManga.name"
        db.query(sql) { row ->
            map[row.getString(0).orEmpty()] = row.getInt(1)
        }
        map
    }

    suspend fun upsertStatus(status: ReadingStatus, oldName: String? = null) = runWrite { d ->
        upsertStatusInternal(d, status, oldName)
    }

    private fun upsertStatusInternal(d: MetaSqliteDb, status: ReadingStatus, oldName: String? = null) {
        d.transaction { tx ->
            if (oldName != null && oldName != status.name) {
                tx.exec(
                    "INSERT OR REPLACE INTO Status(name, color) VALUES(?, ?)",
                    listOf(status.name, status.colorArgb)
                )
                tx.exec("UPDATE StatusManga SET name = ? WHERE name = ?", listOf(status.name, oldName))
                tx.exec("DELETE FROM Status WHERE name = ?", listOf(oldName))
            } else {
                tx.exec(
                    "INSERT OR REPLACE INTO Status(name, color) VALUES(?, ?)",
                    listOf(status.name, status.colorArgb)
                )
            }
        }
    }

    suspend fun deleteStatus(name: String) = runWrite { d ->
        if (name == ReadingStatus.DEFAULT_NONE) return@runWrite
        d.transaction { tx ->
            tx.exec("DELETE FROM StatusManga WHERE name = ?", listOf(name))
            tx.exec("DELETE FROM Status WHERE name = ?", listOf(name))
        }
    }

    suspend fun getStatusForGallery(galleryId: Int): ReadingStatus? = withContext(Dispatchers.IO) {
        var found: ReadingStatus? = null
        val sql = "SELECT Status.name, Status.color FROM StatusManga " +
            "INNER JOIN Status ON Status.name = StatusManga.name WHERE StatusManga.gallery = ? LIMIT 1"
        db.query(sql, listOf(galleryId)) { row ->
            if (found == null) {
                found = ReadingStatus(row.getString(0).orEmpty(), row.getInt(1))
            }
        }
        found
    }

    suspend fun setGalleryStatus(detail: GalleryDetail, status: ReadingStatus?) = runWrite { d ->
        if (status == null || status.name == ReadingStatus.DEFAULT_NONE) {
            d.exec("DELETE FROM StatusManga WHERE gallery = ?", listOf(detail.id))
            return@runWrite
        }
        upsertGalleryInternal(d, detail)
        upsertStatusInternal(d, status)
        d.exec(
            "INSERT OR REPLACE INTO StatusManga(gallery, name, time) VALUES(?, ?, ?)",
            listOf(detail.id, status.name, PlatformTime.currentTimeMillis())
        )
    }

    suspend fun getGalleriesForStatus(statusName: String, titleType: TitleType): List<GallerySummary> =
        withContext(Dispatchers.IO) {
            val sql = "SELECT Gallery.*, StatusManga.name AS sm_name, Status.color AS sm_color " +
                "FROM StatusManga INNER JOIN Gallery ON StatusManga.gallery = Gallery.idGallery " +
                "LEFT JOIN Status ON Status.name = StatusManga.name " +
                "WHERE StatusManga.name = ? ORDER BY StatusManga.time DESC"
            val rawRows = ArrayList<RawGallerySummaryRow>()
            db.query(sql, listOf(statusName)) { row ->
                rawRows.add(extractRawSummaryRow(row))
            }
            hydrateSummaryRows(rawRows, titleType)
        }

    suspend fun addPendingDownload(detail: GalleryDetail, rangeStart: Int, rangeEnd: Int) =
        runWrite { d ->
            upsertGalleryInternal(d, detail)
            d.exec(
                "INSERT OR REPLACE INTO Downloads(id_gallery, range_start, range_end) VALUES(?, ?, ?)",
                listOf(detail.id, rangeStart, rangeEnd)
            )
        }

    suspend fun removePendingDownload(galleryId: Int) = runWrite { d ->
        d.exec("DELETE FROM Downloads WHERE id_gallery = ?", listOf(galleryId))
    }

    suspend fun isPendingDownload(galleryId: Int): Boolean = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext false
        db.querySingleInt("SELECT 1 FROM Downloads WHERE id_gallery = ? LIMIT 1", listOf(galleryId)) != null
    }

    suspend fun getAllPendingDownloads(): List<Triple<GalleryDetail, Int, Int>> = withContext(Dispatchers.IO) {
        val sql = "SELECT Gallery.*, Downloads.range_start, Downloads.range_end " +
            "FROM Downloads INNER JOIN Gallery ON Downloads.id_gallery = Gallery.idGallery"
        val rawRows = ArrayList<Triple<GalleryDetail, Int, Int>>()
        val ids = ArrayList<Int>()
        db.query(sql) { row ->
            val detail = readGalleryDetailRowWithoutTags(row)
            val rs = row.getInt(row.indexOf("range_start"))
            val re = row.getInt(row.indexOf("range_end"))
            ids.add(detail.id)
            rawRows.add(Triple(detail, rs, re))
        }
        if (rawRows.isEmpty()) return@withContext emptyList()
        val tagsByGallery = readTagsForGalleriesSync(ids)
        rawRows.map { (detail, rs, re) ->
            val tags = tagsByGallery[detail.id] ?: TagList()
            Triple(detail.copy(tags = tags, language = tags.language()), rs, re)
        }
    }

    private data class RawGallerySummaryRow(
        val id: Int,
        val mediaId: Int,
        val titleEng: String,
        val titleJp: String,
        val titlePretty: String,
        val rawPages: String,
        val statusName: String?,
        val statusColor: Int?
    )

    private fun extractRawSummaryRow(row: MetaSqliteRow): RawGallerySummaryRow {
        val statusNameCol = row.indexOf("sm_name")
        val statusColorCol = row.indexOf("sm_color")
        val statusName = if (statusNameCol >= 0 && !row.isNull(statusNameCol)) row.getString(statusNameCol) else null
        val statusColor = if (statusColorCol >= 0 && !row.isNull(statusColorCol)) row.getInt(statusColorCol) else null
        return RawGallerySummaryRow(
            id = row.getInt(row.indexOf("idGallery")),
            mediaId = row.getInt(row.indexOf("mediaId")),
            titleEng = row.getString(row.indexOf("title_eng")).orEmpty(),
            titleJp = row.getString(row.indexOf("title_jp")).orEmpty(),
            titlePretty = row.getString(row.indexOf("title_pretty")).orEmpty(),
            rawPages = row.getString(row.indexOf("pages")).orEmpty(),
            statusName = statusName,
            statusColor = statusColor
        )
    }

    private fun hydrateSummaryRows(
        rows: List<RawGallerySummaryRow>,
        preferredTitle: TitleType
    ): List<GallerySummary> {
        if (rows.isEmpty()) return emptyList()
        val ids = rows.map { it.id }.distinct()
        val tagsByGallery = readTagsForGalleriesSync(ids)

        val extraTagIds = HashSet<Int>()
        val parsedSummaries = HashMap<Int, JsonObject>()
        val decodedHeaders = ArrayList<GalleryPagesCodec.DecodedHeader>(rows.size)
        for (r in rows) {
            val decoded = GalleryPagesCodec.decodeHeaderOnly(r.rawPages, r.mediaId)
            decodedHeaders.add(decoded)
            val existingTags = tagsByGallery[r.id]
            if (existingTags == null || existingTags.isEmpty()) {
                if (decoded.format == GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON && !decoded.summaryJson.isNullOrBlank()) {
                    val obj = MetaJson.parseObjectOrNull(decoded.summaryJson)
                    if (obj != null) {
                        parsedSummaries[r.id] = obj
                        val arr = obj.optArray("tag_ids")
                        if (arr != null) {
                            for (i in arr.indices) {
                                val tid = arr.optInt(i, -1)
                                if (tid > 0) extraTagIds.add(tid)
                            }
                        }
                    }
                }
            }
        }
        val extraTagMap = if (extraTagIds.isNotEmpty()) getTagsByIdsSync(extraTagIds) else emptyMap()

        return rows.mapIndexed { idx, r ->
            val decoded = decodedHeaders[idx]
            var thumb = decoded.thumbnailUrl.ifBlank { decoded.coverUrl }
            var pageCount = decoded.declaredCount
            var tags = tagsByGallery[r.id] ?: TagList()
            var lang = if (!tags.isEmpty()) tags.language() else Language.UNKNOWN

            if (decoded.format == GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON && !decoded.summaryJson.isNullOrBlank()) {
                val obj = parsedSummaries[r.id] ?: MetaJson.parseObjectOrNull(decoded.summaryJson)
                if (obj != null) {
                    pageCount = obj.optInt("num_pages", pageCount)
                    val thumbPath = obj.optString("thumbnail")
                        .ifBlank { obj.optObject("thumbnail")?.optString("path").orEmpty() }
                    if (thumbPath.isNotBlank()) {
                        thumb = UrlUtils.resolveV2MediaUrl(thumbPath, isFullPage = false)
                    }
                    if (tags.isEmpty()) {
                        val tagIdsArr = obj.optArray("tag_ids")
                        if (tagIdsArr != null && tagIdsArr.isNotEmpty()) {
                            val tagIds = ArrayList<Int>(tagIdsArr.size)
                            for (i in tagIdsArr.indices) {
                                val tid = tagIdsArr.optInt(i, -1)
                                if (tid > 0) tagIds.add(tid)
                            }
                            if (tagIds.isNotEmpty()) {
                                val resolved = tagIds.mapNotNull { extraTagMap[it] }
                                if (resolved.isNotEmpty()) {
                                    tags = TagList.fromFlatList(resolved)
                                    lang = tags.language()
                                }
                                if (lang == Language.UNKNOWN) {
                                    lang = when {
                                        SpecialTagIds.LANGUAGE_ENGLISH in tagIds -> Language.ENGLISH
                                        SpecialTagIds.LANGUAGE_JAPANESE in tagIds -> Language.JAPANESE
                                        SpecialTagIds.LANGUAGE_CHINESE in tagIds -> Language.CHINESE
                                        else -> Language.UNKNOWN
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val candidates = when (preferredTitle) {
                TitleType.PRETTY -> listOf(r.titlePretty, r.titleEng, r.titleJp)
                TitleType.ENGLISH -> listOf(r.titleEng, r.titlePretty, r.titleJp)
                TitleType.JAPANESE -> listOf(r.titleJp, r.titlePretty, r.titleEng)
            }
            val title = candidates.firstOrNull { it.trim().length > 2 }?.trim()
                ?: candidates.firstOrNull { it.isNotBlank() }?.trim()
                ?: "Gallery #${r.id}"

            GallerySummary(
                id = r.id,
                mediaId = r.mediaId,
                title = title,
                thumbnailUrl = thumb,
                pageCount = pageCount,
                language = lang,
                tags = tags,
                statusName = r.statusName,
                statusColorArgb = r.statusColor,
                needsHydration = decoded.needsApiRefresh,
                searchTitles = GallerySummary.combineSearchTitles(r.titlePretty, r.titleEng, r.titleJp)
            )
        }
    }

    private fun readTagRow(row: MetaSqliteRow): Tag = Tag(
        id = row.getInt(row.indexOf("idTag")),
        name = row.getString(row.indexOf("name")).orEmpty(),
        count = row.getInt(row.indexOf("count")),
        type = TagType.fromId(row.getInt(row.indexOf("type"))),
        status = TagStatus.fromOrdinal(row.getInt(row.indexOf("status"))),
        online = row.getInt(row.indexOf("online")) == 1
    )

    private fun readGalleryDetailRow(row: MetaSqliteRow): GalleryDetail {
        val base = readGalleryDetailRowWithoutTags(row)
        val tags = readTagsForGallerySync(base.id)
        return base.copy(tags = tags, language = tags.language())
    }

    private fun readGalleryDetailRowWithoutTags(row: MetaSqliteRow): GalleryDetail {
        val id = row.getInt(row.indexOf("idGallery"))
        val mediaId = row.getInt(row.indexOf("mediaId"))
        val eng = row.getString(row.indexOf("title_eng")).orEmpty()
        val jp = row.getString(row.indexOf("title_jp")).orEmpty()
        val pretty = row.getString(row.indexOf("title_pretty")).orEmpty()
        val favCount = row.getInt(row.indexOf("favorite_count"))
        val rawPages = row.getString(row.indexOf("pages")).orEmpty()
        val upload = row.getLong(row.indexOf("upload"))
        val maxW = row.getInt(row.indexOf("maxW"))
        val maxH = row.getInt(row.indexOf("maxH"))
        val minW = row.getInt(row.indexOf("minW"))
        val minH = row.getInt(row.indexOf("minH"))
        val decoded = GalleryPagesCodec.decode(rawPages, mediaId)
        return GalleryDetail(
            id = id,
            mediaId = mediaId,
            titlePretty = pretty,
            titleEnglish = eng,
            titleJapanese = jp,
            favoriteCount = favCount,
            uploadDateMillis = upload,
            pageCount = decoded.declaredCount.coerceAtLeast(decoded.pages.size),
            coverUrl = decoded.coverUrl,
            thumbnailUrl = decoded.thumbnailUrl,
            pages = decoded.pages,
            tags = TagList(),
            language = Language.UNKNOWN,
            maxSize = Size(maxW, maxH),
            minSize = Size(minW, minH)
        )
    }

    private fun readTagsForGallerySync(galleryId: Int): TagList {
        val sql = "SELECT Tags.* FROM Tags INNER JOIN GalleryTags ON Tags.idTag = GalleryTags.id_tag WHERE GalleryTags.id_gallery = ?"
        val list = ArrayList<Tag>()
        db.query(sql, listOf(galleryId)) { row ->
            list.add(readTagRow(row))
        }
        return TagList.fromFlatList(list)
    }

    private fun getTagsByIdsSync(ids: Collection<Int>): Map<Int, Tag> {
        val unique = ids.filter { it > 0 }.distinct()
        if (unique.isEmpty()) return emptyMap()
        val result = HashMap<Int, Tag>(unique.size)
        for (chunk in chunkIdsForInClause(unique)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.query(
                "SELECT idTag, name, count, type, status, online FROM Tags WHERE idTag IN ($placeholders)",
                chunk
            ) { row ->
                val tag = readTagRow(row)
                result[tag.id] = tag
            }
        }
        return result
    }

    private fun readTagsForGalleriesSync(galleryIds: List<Int>): Map<Int, TagList> {
        if (galleryIds.isEmpty()) return emptyMap()
        val grouped = HashMap<Int, MutableList<Tag>>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val sql = "SELECT GalleryTags.id_gallery, Tags.idTag, Tags.name, Tags.count, Tags.type, Tags.status, Tags.online " +
                "FROM Tags INNER JOIN GalleryTags ON Tags.idTag = GalleryTags.id_tag " +
                "WHERE GalleryTags.id_gallery IN ($placeholders)"
            db.query(sql, chunk) { row ->
                val gid = row.getInt(0)
                val tag = Tag(
                    id = row.getInt(1),
                    name = row.getString(2).orEmpty(),
                    count = row.getInt(3),
                    type = TagType.fromId(row.getInt(4)),
                    status = TagStatus.fromOrdinal(row.getInt(5)),
                    online = row.getInt(6) != 0
                )
                grouped.getOrPut(gid) { ArrayList() }.add(tag)
            }
        }
        return grouped.mapValues { (_, list) -> TagList.fromFlatList(list) }
    }

    private fun readPageCountsAndTitlesForGalleriesSync(galleryIds: List<Int>): Map<Int, Pair<Int?, String>> {
        if (galleryIds.isEmpty()) return emptyMap()
        val out = HashMap<Int, Pair<Int?, String>>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.query(
                "SELECT idGallery, mediaId, pages, title_pretty, title_eng, title_jp FROM Gallery WHERE idGallery IN ($placeholders)",
                chunk
            ) { row ->
                val gid = row.getInt(0)
                val mediaId = row.getInt(1)
                val raw = row.getString(2).orEmpty()
                val decoded = GalleryPagesCodec.decodeHeaderOnly(raw, mediaId)
                var count = decoded.declaredCount
                if (count <= 0 &&
                    decoded.format == GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON &&
                    !decoded.summaryJson.isNullOrBlank()
                ) {
                    count = MetaJson.parseObjectOrNull(decoded.summaryJson)?.optInt("num_pages", 0) ?: 0
                }
                val combinedTitles = GallerySummary.combineSearchTitles(
                    row.getString(3),
                    row.getString(4),
                    row.getString(5)
                )
                out[gid] = (if (count > 0) count else null) to combinedTitles
            }
        }
        return out
    }

    private fun readStatusesForGalleriesSync(galleryIds: List<Int>): Map<Int, ReadingStatus> {
        if (galleryIds.isEmpty()) return emptyMap()
        val out = HashMap<Int, ReadingStatus>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val sql = "SELECT StatusManga.gallery, Status.name, Status.color " +
                "FROM StatusManga INNER JOIN Status ON Status.name = StatusManga.name " +
                "WHERE StatusManga.gallery IN ($placeholders)"
            db.query(sql, chunk) { row ->
                out[row.getInt(0)] = ReadingStatus(row.getString(1).orEmpty(), row.getInt(2))
            }
        }
        return out
    }

    private fun resolveHistoryThumb(rawThumb: String, mediaId: Int): String {
        val trimmed = rawThumb.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return UrlUtils.normalizeImageHost(trimmed)
        }
        val ext = when (trimmed) {
            "0" -> "jpg"
            "1" -> "png"
            "2" -> "gif"
            "3" -> "webp"
            else -> "jpg"
        }
        return if (mediaId > 0) "https://${UrlUtils.thumbHost()}/galleries/$mediaId/thumb.$ext" else ""
    }

    companion object {
        const val SQL_IN_CHUNK_SIZE: Int = 400

        fun chunkIdsForInClause(
            ids: Collection<Int>,
            chunkSize: Int = SQL_IN_CHUNK_SIZE
        ): List<List<Int>> {
            val safeSize = chunkSize.coerceIn(1, 900)
            val unique = ids.filter { it > 0 }.distinct()
            if (unique.isEmpty()) return emptyList()
            return unique.chunked(safeSize)
        }
    }
}
