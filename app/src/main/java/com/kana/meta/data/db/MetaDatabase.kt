package com.kana.meta.data.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.GalleryPagesCodec
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.tags.CompactTagCorpus
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MetaDatabase(private val helper: EntriesDatabaseHelper) {
    private val writeMutex = Mutex()

    val db: SQLiteDatabase
        get() = helper.writableDatabase

    suspend fun <T> runWrite(block: (SQLiteDatabase) -> T): T = writeMutex.withLock {
        withContext(Dispatchers.IO) {
            block(db)
        }
    }

    suspend fun upsertGallery(detail: GalleryDetail) = runWrite { d ->
        upsertGalleryInternal(d, detail)
    }

    private fun upsertGalleryInternal(d: SQLiteDatabase, detail: GalleryDetail) {
        d.beginTransaction()
        try {
            val encodedPages = GalleryPagesCodec.encodeV2Relative(
                coverUrl = detail.coverUrl,
                thumbnailUrl = detail.thumbnailUrl,
                pages = detail.pages
            )
            val cv = ContentValues(12).apply {
                put("idGallery", detail.id)
                put("title_eng", detail.titleEnglish)
                put("title_jp", detail.titleJapanese)
                put("title_pretty", detail.titlePretty)
                put("favorite_count", detail.favoriteCount)
                put("mediaId", detail.mediaId)
                put("pages", encodedPages)
                put("upload", detail.uploadDateMillis)
                put("maxW", detail.maxSize.width)
                put("maxH", detail.maxSize.height)
                put("minW", detail.minSize.width)
                put("minH", detail.minSize.height)
            }
            d.insertWithOnConflict("Gallery", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

            for (tag in detail.tags.allTags) {
                val tagCv = ContentValues(5).apply {
                    put("idTag", tag.id)
                    put("name", tag.name)
                    put("type", tag.type.id)
                    put("count", tag.count)
                    put("status", tag.status.ordinal)
                }
                d.insertWithOnConflict("Tags", null, tagCv, SQLiteDatabase.CONFLICT_IGNORE)
                val bridgeCv = ContentValues(2).apply {
                    put("id_gallery", detail.id)
                    put("id_tag", tag.id)
                }
                d.insertWithOnConflict("GalleryTags", null, bridgeCv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun upsertFavoriteSummaryItem(itemJson: JSONObject, sortTime: Long?, preserveSortTime: Boolean) =
        runWrite { d ->
            val id = itemJson.optInt("id", -1)
            if (id <= 0) return@runWrite
            val mediaId = itemJson.optString("media_id").toIntOrNull() ?: itemJson.optInt("media_id", 0)
            val titleObj = itemJson.optJSONObject("title")
            val eng = titleObj?.optString("english").orEmpty().ifBlank { itemJson.optString("english_title") }
            val jp = titleObj?.optString("japanese").orEmpty().ifBlank { itemJson.optString("japanese_title") }
            val pretty = titleObj?.optString("pretty").orEmpty().ifBlank { eng.ifBlank { jp } }
            val favCount = itemJson.optInt("num_favorites", 0)
            val upload = itemJson.optLong("upload_date", 0L) * 1000L

            d.beginTransaction()
            try {
                val existingPages = d.rawQuery(
                    "SELECT pages FROM Gallery WHERE idGallery = ? LIMIT 1",
                    arrayOf(id.toString())
                ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

                val shouldWriteSummary = existingPages == null ||
                    GalleryPagesCodec.detectFormat(existingPages) != GalleryPagesCodec.Format.V2_RELATIVE

                if (shouldWriteSummary) {
                    val cv = ContentValues(12).apply {
                        put("idGallery", id)
                        put("title_eng", eng)
                        put("title_jp", jp)
                        put("title_pretty", pretty)
                        put("favorite_count", favCount)
                        put("mediaId", mediaId)
                        put("pages", GalleryPagesCodec.FAVORITE_SUMMARY_PREFIX + itemJson.toString())
                        put("upload", upload)
                        put("maxW", 0)
                        put("maxH", 0)
                        put("minW", 0)
                        put("minH", 0)
                    }
                    d.insertWithOnConflict("Gallery", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }

                val favCv = ContentValues(2).apply {
                    put("id_gallery", id)
                    put("time", sortTime ?: System.currentTimeMillis())
                }
                d.insertWithOnConflict("Favorite", null, favCv, SQLiteDatabase.CONFLICT_IGNORE)
                if (!preserveSortTime && sortTime != null) {
                    val upd = ContentValues(1).apply { put("time", sortTime) }
                    d.update("Favorite", upd, "id_gallery = ?", arrayOf(id.toString()))
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }

    suspend fun getGalleryById(id: Int): GalleryDetail? = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT * FROM Gallery WHERE idGallery = ? LIMIT 1", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return@withContext null
            readGalleryDetailRow(c)
        }
    }

    suspend fun addFavorite(detail: GalleryDetail) = runWrite { d ->
        upsertGalleryInternal(d, detail)
        val cv = ContentValues(2).apply {
            put("id_gallery", detail.id)
            put("time", System.currentTimeMillis())
        }
        d.insertWithOnConflict("Favorite", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    suspend fun removeFavorite(galleryId: Int) = runWrite { d ->
        d.delete("Favorite", "id_gallery = ?", arrayOf(galleryId.toString()))
    }

    suspend fun isFavorite(galleryId: Int): Boolean = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext false
        db.rawQuery("SELECT 1 FROM Favorite WHERE id_gallery = ? LIMIT 1", arrayOf(galleryId.toString())).use {
            it.moveToFirst()
        }
    }

    suspend fun getFavoriteCount(query: String = ""): Int = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            db.rawQuery("SELECT COUNT(*) FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery", null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
        } else {
            val like = "%$trimmed%"
            db.rawQuery(
                "SELECT COUNT(*) FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery " +
                    "WHERE title_eng LIKE ? OR title_jp LIKE ? OR title_pretty LIKE ?",
                arrayOf(like, like, like)
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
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
        val args = mutableListOf<String>()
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
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            val out = ArrayList<GallerySummary>(c.count)
            while (c.moveToNext()) {
                out.add(readGallerySummaryRow(c, titleType))
            }
            out
        }
    }

    suspend fun getFavoriteIdsOldestFirst(): List<Int> = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT id_gallery FROM Favorite ORDER BY time ASC", null).use { c ->
            val ids = ArrayList<Int>(c.count)
            while (c.moveToNext()) ids.add(c.getInt(0))
            ids
        }
    }

    suspend fun getAllFavoriteIds(): List<Int> = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT id_gallery FROM Favorite ORDER BY time DESC", null).use { c ->
            val ids = ArrayList<Int>(c.count)
            while (c.moveToNext()) ids.add(c.getInt(0))
            ids
        }
    }

    suspend fun getSyncBaselineIds(): Set<Int> = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT id_gallery FROM FavoriteSyncBaseline", null).use { c ->
            val set = HashSet<Int>(c.count)
            while (c.moveToNext()) set.add(c.getInt(0))
            set
        }
    }

    suspend fun replaceSyncBaseline(ids: Collection<Int>) = runWrite { d ->
        d.beginTransaction()
        try {
            d.delete("FavoriteSyncBaseline", null, null)
            for (id in ids) {
                val cv = ContentValues(1).apply { put("id_gallery", id) }
                d.insertWithOnConflict("FavoriteSyncBaseline", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun clearSyncBaseline() = runWrite { d ->
        d.delete("FavoriteSyncBaseline", null, null)
    }

    suspend fun getTagsForGallery(galleryId: Int): TagList = withContext(Dispatchers.IO) {
        readTagsForGallerySync(galleryId)
    }

    suspend fun getTagsByIds(ids: Collection<Int>): Map<Int, Tag> = withContext(Dispatchers.IO) {
        getTagsByIdsSync(ids)
    }

    suspend fun loadAllTagsCompact(): CompactTagCorpus = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT idTag, name, type, count FROM Tags", null).use { c ->
            val n = c.count
            if (n <= 0) return@use CompactTagCorpus.EMPTY
            val ids = IntArray(n)
            val types = ByteArray(n)
            val counts = IntArray(n)
            val offsets = IntArray(n + 1)
            val out = ByteArrayOutputStream(n * 14)
            var idx = 0
            var currentOffset = 0
            while (c.moveToNext() && idx < n) {
                ids[idx] = c.getInt(0)
                val name = c.getString(1).orEmpty()
                types[idx] = c.getInt(2).toByte()
                counts[idx] = c.getInt(3)
                offsets[idx] = currentOffset
                val raw = name.toByteArray(Charsets.UTF_8)
                out.write(raw)
                currentOffset += raw.size
                idx++
            }
            offsets[idx] = currentOffset
            if (idx == n) {
                CompactTagCorpus(ids, types, counts, offsets, out.toByteArray())
            } else {
                CompactTagCorpus(
                    ids = ids.copyOf(idx),
                    types = types.copyOf(idx),
                    counts = counts.copyOf(idx),
                    nameOffsets = offsets.copyOf(idx + 1),
                    nameBytes = out.toByteArray()
                )
            }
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
        val built = com.kana.meta.core.policy.TagFilterPolicy.buildPagedSql(
            query = query,
            type = type,
            onlyApplied = onlyApplied,
            onlyOnline = onlyOnline,
            sortByName = sortByName,
            minCount = minCount,
            limit = limit,
            offset = offset
        )
        db.rawQuery(built.sql, built.args.toTypedArray()).use { c ->
            val out = ArrayList<Tag>(c.count)
            while (c.moveToNext()) out.add(readTagRow(c))
            out
        }
    }

    suspend fun searchTagsAutocomplete(prefixOrContains: String, limit: Int = 20): List<Tag> =
        withContext(Dispatchers.IO) {
            val trimmed = prefixOrContains.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            db.rawQuery(
                "SELECT * FROM Tags WHERE name LIKE ? ORDER BY count DESC, name ASC LIMIT ?",
                arrayOf("%$trimmed%", limit.toString())
            ).use { c ->
                val out = ArrayList<Tag>(c.count)
                while (c.moveToNext()) out.add(readTagRow(c))
                out
            }
        }

    suspend fun getFilteredTags(includeAvoided: Boolean = true): List<Tag> = withContext(Dispatchers.IO) {
        val sql = if (includeAvoided) {
            "SELECT * FROM Tags WHERE status != 0 ORDER BY count DESC"
        } else {
            "SELECT * FROM Tags WHERE status = ${TagStatus.ACCEPTED.ordinal} ORDER BY count DESC"
        }
        db.rawQuery(sql, null).use { c ->
            val out = ArrayList<Tag>(c.count)
            while (c.moveToNext()) out.add(readTagRow(c))
            out
        }
    }

    suspend fun getAvoidedTags(includeOnline: Boolean): List<Tag> = withContext(Dispatchers.IO) {
        val sql = if (includeOnline) {
            "SELECT * FROM Tags WHERE status = ${TagStatus.AVOIDED.ordinal} OR online = 1"
        } else {
            "SELECT * FROM Tags WHERE status = ${TagStatus.AVOIDED.ordinal}"
        }
        db.rawQuery(sql, null).use { c ->
            val out = ArrayList<Tag>(c.count)
            while (c.moveToNext()) out.add(readTagRow(c).copy(status = TagStatus.AVOIDED))
            out
        }
    }

    suspend fun getFilteredTagCounts(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var accepted = 0
        var avoided = 0
        db.rawQuery("SELECT status, COUNT(*) FROM Tags WHERE status != 0 GROUP BY status", null).use { c ->
            while (c.moveToNext()) {
                when (c.getInt(0)) {
                    TagStatus.ACCEPTED.ordinal -> accepted = c.getInt(1)
                    TagStatus.AVOIDED.ordinal -> avoided = c.getInt(1)
                }
            }
        }
        accepted to avoided
    }

    suspend fun updateTagStatus(tag: Tag, newStatus: TagStatus) = runWrite { d ->
        val insertCv = ContentValues(5).apply {
            put("idTag", tag.id)
            put("name", tag.name)
            put("type", tag.type.id)
            put("count", tag.count)
            put("status", newStatus.ordinal)
        }
        d.insertWithOnConflict("Tags", null, insertCv, SQLiteDatabase.CONFLICT_IGNORE)
        val upd = ContentValues(1).apply { put("status", newStatus.ordinal) }
        d.update("Tags", upd, "idTag = ?", arrayOf(tag.id.toString()))
    }

    suspend fun resetAllTagStatuses() = runWrite { d ->
        val cv = ContentValues(1).apply { put("status", TagStatus.DEFAULT.ordinal) }
        d.update("Tags", cv, null, null)
    }

    suspend fun setOnlineBlacklistedTags(tagIds: Set<Int>) = runWrite { d ->
        d.beginTransaction()
        try {
            val clearCv = ContentValues(1).apply { put("online", 0) }
            d.update("Tags", clearCv, null, null)
            val setCv = ContentValues(1).apply { put("online", 1) }
            for (id in tagIds) {
                d.update("Tags", setCv, "idTag = ?", arrayOf(id.toString()))
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun setOnlineTagBlacklisted(tagId: Int, blacklisted: Boolean) = runWrite { d ->
        val cv = ContentValues(1).apply { put("online", if (blacklisted) 1 else 0) }
        d.update("Tags", cv, "idTag = ?", arrayOf(tagId.toString()))
    }

    suspend fun bulkUpsertScrapedTags(tags: List<Tag>) = runWrite { d ->
        val existingStatuses = HashMap<Int, Pair<Int, Int>>()
        d.rawQuery("SELECT idTag, status, online FROM Tags WHERE status != 0 OR online = 1", null).use { c ->
            while (c.moveToNext()) {
                existingStatuses[c.getInt(0)] = c.getInt(1) to c.getInt(2)
            }
        }
        val chunkSize = 5000
        var idx = 0
        while (idx < tags.size) {
            val end = minOf(idx + chunkSize, tags.size)
            d.beginTransaction()
            try {
                val stmt = d.compileStatement(
                    "INSERT OR REPLACE INTO Tags(idTag, name, type, count, status, online) VALUES(?, ?, ?, ?, ?, ?)"
                )
                for (i in idx until end) {
                    val t = tags[i]
                    val preserved = existingStatuses[t.id]
                    stmt.clearBindings()
                    stmt.bindLong(1, t.id.toLong())
                    stmt.bindString(2, t.name)
                    stmt.bindLong(3, t.type.id.toLong())
                    stmt.bindLong(4, t.count.toLong())
                    stmt.bindLong(5, (preserved?.first ?: 0).toLong())
                    stmt.bindLong(6, (preserved?.second ?: 0).toLong())
                    stmt.executeInsert()
                }
                stmt.close()
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
            idx = end
        }
    }

    private fun countHistoryInternal(d: SQLiteDatabase): Int {
        return d.rawQuery("SELECT COUNT(*) FROM History", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    suspend fun getHistoryCount(): Int = withContext(Dispatchers.IO) {
        countHistoryInternal(db)
    }

    suspend fun addHistory(summary: GallerySummary, configuredCap: Int, userExplicitlyLowered: Boolean = false): Int =
        runWrite { d ->
            if (summary.id <= 0) return@runWrite countHistoryInternal(d)
            val existingCount = countHistoryInternal(d)
            val cv = ContentValues(5).apply {
                put("id", summary.id)
                put("mediaId", summary.mediaId)
                put("title", summary.title)
                put("thumbType", summary.thumbnailUrl)
                put("time", System.currentTimeMillis())
            }
            d.insertWithOnConflict("History", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            val newCount = countHistoryInternal(d)
            val effectiveCap = HistoryPruningPolicy.computeEffectiveCap(configuredCap, existingCount, userExplicitlyLowered)
            val excess = HistoryPruningPolicy.rowsToPrune(newCount, effectiveCap)
            if (excess > 0) {
                d.execSQL(
                    "DELETE FROM History WHERE id IN (SELECT id FROM History ORDER BY time ASC LIMIT ?)",
                    arrayOf(excess)
                )
            }
            countHistoryInternal(d)
        }

    suspend fun pruneHistoryToCap(cap: Int) = runWrite { d ->
        if (cap <= HistoryPruningPolicy.UNLIMITED) return@runWrite
        val current = countHistoryInternal(d)
        val excess = HistoryPruningPolicy.rowsToPrune(current, cap)
        if (excess > 0) {
            d.execSQL(
                "DELETE FROM History WHERE id IN (SELECT id FROM History ORDER BY time ASC LIMIT ?)",
                arrayOf(excess)
            )
        }
    }

    suspend fun getHistory(limit: Int = 1000): List<GallerySummary> = withContext(Dispatchers.IO) {
        val lim = if (limit <= 0) "" else "LIMIT $limit"
        val rawRows = db.rawQuery("SELECT id, mediaId, title, thumbType, time FROM History ORDER BY time DESC $lim", null).use { c ->
            val out = ArrayList<GallerySummary>(c.count)
            while (c.moveToNext()) {
                val id = c.getInt(0)
                val mediaId = c.getInt(1)
                val title = c.getString(2).orEmpty()
                val rawThumb = c.getString(3).orEmpty()
                val thumbUrl = resolveHistoryThumb(rawThumb, mediaId)
                out.add(
                    GallerySummary(
                        id = id,
                        mediaId = mediaId,
                        title = title,
                        thumbnailUrl = thumbUrl
                    )
                )
            }
            out
        }
        if (rawRows.isEmpty()) return@withContext emptyList()
        val ids = rawRows.mapNotNull { it.id.takeIf { gid -> gid > 0 } }.distinct()
        val tagsByGallery = readTagsForGalleriesSync(ids)
        val pagesByGallery = readPageCountsForGalleriesSync(ids)
        val statusByGallery = readStatusesForGalleriesSync(ids)
        rawRows.map { item ->
            val tags = tagsByGallery[item.id] ?: TagList()
            val lang = if (!tags.isEmpty()) tags.language() else Language.UNKNOWN
            val pageCount = pagesByGallery[item.id] ?: item.pageCount
            val status = statusByGallery[item.id]
            item.copy(
                pageCount = pageCount,
                language = lang,
                tags = tags,
                statusName = status?.name,
                statusColorArgb = status?.colorArgb
            )
        }
    }

    suspend fun removeHistory(galleryId: Int) = runWrite { d ->
        if (galleryId <= 0) return@runWrite
        d.delete("History", "id = ?", arrayOf(galleryId.toString()))
    }

    suspend fun clearHistory() = runWrite { d ->
        d.delete("History", null, null)
    }

    suspend fun getResumePage(galleryId: Int): Int = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext -1
        db.rawQuery("SELECT page FROM Resume WHERE id_gallery = ? LIMIT 1", arrayOf(galleryId.toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) else -1
        }
    }

    suspend fun setResumePage(galleryId: Int, pageOneBased: Int) = runWrite { d ->
        if (galleryId <= 0) return@runWrite
        if (pageOneBased <= 0) {
            d.delete("Resume", "id_gallery = ?", arrayOf(galleryId.toString()))
        } else {
            val cv = ContentValues(2).apply {
                put("id_gallery", galleryId)
                put("page", pageOneBased)
            }
            d.insertWithOnConflict("Resume", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    suspend fun getAllStatuses(): List<ReadingStatus> = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT name, color FROM Status ORDER BY name ASC", null).use { c ->
            val out = ArrayList<ReadingStatus>(c.count)
            while (c.moveToNext()) {
                out.add(ReadingStatus(c.getString(0), c.getInt(1)))
            }
            out
        }
    }

    suspend fun getStatusCounts(): Map<String, Int> = withContext(Dispatchers.IO) {
        val map = HashMap<String, Int>()
        val sql = "SELECT StatusManga.name, COUNT(*) FROM StatusManga " +
            "INNER JOIN Gallery ON StatusManga.gallery = Gallery.idGallery GROUP BY StatusManga.name"
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) map[c.getString(0)] = c.getInt(1)
        }
        map
    }

    suspend fun upsertStatus(status: ReadingStatus, oldName: String? = null) = runWrite { d ->
        upsertStatusInternal(d, status, oldName)
    }

    private fun upsertStatusInternal(d: SQLiteDatabase, status: ReadingStatus, oldName: String? = null) {
        d.beginTransaction()
        try {
            if (oldName != null && oldName != status.name) {
                val cv = ContentValues(2).apply {
                    put("name", status.name)
                    put("color", status.colorArgb)
                }
                d.insertWithOnConflict("Status", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                val upd = ContentValues(1).apply { put("name", status.name) }
                d.update("StatusManga", upd, "name = ?", arrayOf(oldName))
                d.delete("Status", "name = ?", arrayOf(oldName))
            } else {
                val cv = ContentValues(2).apply {
                    put("name", status.name)
                    put("color", status.colorArgb)
                }
                d.insertWithOnConflict("Status", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun deleteStatus(name: String) = runWrite { d ->
        if (name == ReadingStatus.DEFAULT_NONE) return@runWrite
        d.beginTransaction()
        try {
            d.delete("StatusManga", "name = ?", arrayOf(name))
            d.delete("Status", "name = ?", arrayOf(name))
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun getStatusForGallery(galleryId: Int): ReadingStatus? = withContext(Dispatchers.IO) {
        val sql = "SELECT Status.name, Status.color FROM StatusManga " +
            "INNER JOIN Status ON Status.name = StatusManga.name WHERE StatusManga.gallery = ? LIMIT 1"
        db.rawQuery(sql, arrayOf(galleryId.toString())).use { c ->
            if (c.moveToFirst()) ReadingStatus(c.getString(0), c.getInt(1)) else null
        }
    }

    suspend fun setGalleryStatus(detail: GalleryDetail, status: ReadingStatus?) = runWrite { d ->
        if (status == null || status.name == ReadingStatus.DEFAULT_NONE) {
            d.delete("StatusManga", "gallery = ?", arrayOf(detail.id.toString()))
            return@runWrite
        }
        upsertGalleryInternal(d, detail)
        upsertStatusInternal(d, status)
        val cv = ContentValues(3).apply {
            put("gallery", detail.id)
            put("name", status.name)
            put("time", System.currentTimeMillis())
        }
        d.insertWithOnConflict("StatusManga", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun getGalleriesForStatus(statusName: String, titleType: TitleType): List<GallerySummary> =
        withContext(Dispatchers.IO) {
            val sql = "SELECT Gallery.*, StatusManga.name AS sm_name, Status.color AS sm_color " +
                "FROM StatusManga INNER JOIN Gallery ON StatusManga.gallery = Gallery.idGallery " +
                "LEFT JOIN Status ON Status.name = StatusManga.name " +
                "WHERE StatusManga.name = ? ORDER BY StatusManga.time DESC"
            db.rawQuery(sql, arrayOf(statusName)).use { c ->
                val out = ArrayList<GallerySummary>(c.count)
                while (c.moveToNext()) out.add(readGallerySummaryRow(c, titleType))
                out
            }
        }

    suspend fun addPendingDownload(detail: GalleryDetail, rangeStart: Int, rangeEnd: Int) =
        runWrite { d ->
            upsertGalleryInternal(d, detail)
            val cv = ContentValues(3).apply {
                put("id_gallery", detail.id)
                put("range_start", rangeStart)
                put("range_end", rangeEnd)
            }
            d.insertWithOnConflict("Downloads", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }

    suspend fun removePendingDownload(galleryId: Int) = runWrite { d ->
        d.delete("Downloads", "id_gallery = ?", arrayOf(galleryId.toString()))
    }

    suspend fun isPendingDownload(galleryId: Int): Boolean = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext false
        db.rawQuery("SELECT 1 FROM Downloads WHERE id_gallery = ? LIMIT 1", arrayOf(galleryId.toString())).use {
            it.moveToFirst()
        }
    }

    suspend fun getAllPendingDownloads(): List<Triple<GalleryDetail, Int, Int>> = withContext(Dispatchers.IO) {
        val sql = "SELECT Gallery.*, Downloads.range_start, Downloads.range_end " +
            "FROM Downloads INNER JOIN Gallery ON Downloads.id_gallery = Gallery.idGallery"
        db.rawQuery(sql, null).use { c ->
            val out = ArrayList<Triple<GalleryDetail, Int, Int>>(c.count)
            val rsCol = c.getColumnIndex("range_start")
            val reCol = c.getColumnIndex("range_end")
            while (c.moveToNext()) {
                val detail = readGalleryDetailRow(c)
                out.add(Triple(detail, c.getInt(rsCol), c.getInt(reCol)))
            }
            out
        }
    }

    private fun readTagRow(c: Cursor): Tag = Tag(
        id = c.getInt(c.getColumnIndexOrThrow("idTag")),
        name = c.getString(c.getColumnIndexOrThrow("name")).orEmpty(),
        count = c.getInt(c.getColumnIndexOrThrow("count")),
        type = TagType.fromId(c.getInt(c.getColumnIndexOrThrow("type"))),
        status = TagStatus.fromOrdinal(c.getInt(c.getColumnIndexOrThrow("status"))),
        online = c.getInt(c.getColumnIndexOrThrow("online")) == 1
    )

    private fun readGalleryDetailRow(c: Cursor): GalleryDetail {
        val id = c.getInt(c.getColumnIndexOrThrow("idGallery"))
        val mediaId = c.getInt(c.getColumnIndexOrThrow("mediaId"))
        val eng = c.getString(c.getColumnIndexOrThrow("title_eng")).orEmpty()
        val jp = c.getString(c.getColumnIndexOrThrow("title_jp")).orEmpty()
        val pretty = c.getString(c.getColumnIndexOrThrow("title_pretty")).orEmpty()
        val favCount = c.getInt(c.getColumnIndexOrThrow("favorite_count"))
        val rawPages = c.getString(c.getColumnIndexOrThrow("pages")).orEmpty()
        val upload = c.getLong(c.getColumnIndexOrThrow("upload"))
        val maxW = c.getInt(c.getColumnIndexOrThrow("maxW"))
        val maxH = c.getInt(c.getColumnIndexOrThrow("maxH"))
        val minW = c.getInt(c.getColumnIndexOrThrow("minW"))
        val minH = c.getInt(c.getColumnIndexOrThrow("minH"))
        val decoded = GalleryPagesCodec.decode(rawPages, mediaId)
        val tags = readTagsForGallerySync(id)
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
            tags = tags,
            language = tags.language(),
            maxSize = Size(maxW, maxH),
            minSize = Size(minW, minH)
        )
    }

    private fun readGallerySummaryRow(c: Cursor, preferredTitle: TitleType): GallerySummary {
        val id = c.getInt(c.getColumnIndexOrThrow("idGallery"))
        val mediaId = c.getInt(c.getColumnIndexOrThrow("mediaId"))
        val eng = c.getString(c.getColumnIndexOrThrow("title_eng")).orEmpty()
        val jp = c.getString(c.getColumnIndexOrThrow("title_jp")).orEmpty()
        val pretty = c.getString(c.getColumnIndexOrThrow("title_pretty")).orEmpty()
        val rawPages = c.getString(c.getColumnIndexOrThrow("pages")).orEmpty()
        val statusNameCol = c.getColumnIndex("sm_name")
        val statusColorCol = c.getColumnIndex("sm_color")
        val statusName = if (statusNameCol >= 0 && !c.isNull(statusNameCol)) c.getString(statusNameCol) else null
        val statusColor = if (statusColorCol >= 0 && !c.isNull(statusColorCol)) c.getInt(statusColorCol) else null

        val decoded = GalleryPagesCodec.decode(rawPages, mediaId)
        var thumb = decoded.thumbnailUrl.ifBlank { decoded.coverUrl }
        var pageCount = decoded.declaredCount
        var tags = readTagsForGallerySync(id)
        var lang = if (!tags.isEmpty()) tags.language() else Language.UNKNOWN

        if (decoded.format == GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON && !decoded.summaryJson.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(decoded.summaryJson)
                pageCount = obj.optInt("num_pages", pageCount)
                val thumbPath = obj.optString("thumbnail").ifBlank { obj.optJSONObject("thumbnail")?.optString("path").orEmpty() }
                if (thumbPath.isNotBlank()) {
                    thumb = UrlUtils.resolveV2MediaUrl(thumbPath, isFullPage = false)
                }
                if (tags.isEmpty()) {
                    val tagIdsArr = obj.optJSONArray("tag_ids")
                    if (tagIdsArr != null && tagIdsArr.length() > 0) {
                        val tagIds = ArrayList<Int>(tagIdsArr.length())
                        for (i in 0 until tagIdsArr.length()) {
                            val tid = tagIdsArr.optInt(i, -1)
                            if (tid > 0) tagIds.add(tid)
                        }
                        if (tagIds.isNotEmpty()) {
                            val resolved = getTagsByIdsSync(tagIds).values
                            if (resolved.isNotEmpty()) {
                                tags = TagList.fromFlatList(resolved)
                                lang = tags.language()
                            }
                            if (lang == Language.UNKNOWN) {
                                lang = when {
                                    com.kana.meta.core.model.SpecialTagIds.LANGUAGE_ENGLISH in tagIds -> Language.ENGLISH
                                    com.kana.meta.core.model.SpecialTagIds.LANGUAGE_JAPANESE in tagIds -> Language.JAPANESE
                                    com.kana.meta.core.model.SpecialTagIds.LANGUAGE_CHINESE in tagIds -> Language.CHINESE
                                    else -> Language.UNKNOWN
                                }
                            }
                        }
                    }
                }
            }
        }

        val candidates = when (preferredTitle) {
            TitleType.PRETTY -> listOf(pretty, eng, jp)
            TitleType.ENGLISH -> listOf(eng, pretty, jp)
            TitleType.JAPANESE -> listOf(jp, pretty, eng)
        }
        val title = candidates.firstOrNull { it.trim().length > 2 }?.trim()
            ?: candidates.firstOrNull { it.isNotBlank() }?.trim()
            ?: "Gallery #$id"

        return GallerySummary(
            id = id,
            mediaId = mediaId,
            title = title,
            thumbnailUrl = thumb,
            pageCount = pageCount,
            language = lang,
            tags = tags,
            statusName = statusName,
            statusColorArgb = statusColor,
            needsHydration = decoded.needsApiRefresh
        )
    }

    private fun readTagsForGallerySync(galleryId: Int): TagList {
        val sql = "SELECT Tags.* FROM Tags INNER JOIN GalleryTags ON Tags.idTag = GalleryTags.id_tag WHERE GalleryTags.id_gallery = ?"
        return db.rawQuery(sql, arrayOf(galleryId.toString())).use { tc ->
            val list = ArrayList<Tag>(tc.count)
            while (tc.moveToNext()) list.add(readTagRow(tc))
            TagList.fromFlatList(list)
        }
    }

    private fun getTagsByIdsSync(ids: Collection<Int>): Map<Int, Tag> {
        val unique = ids.filter { it > 0 }.distinct()
        if (unique.isEmpty()) return emptyMap()
        val result = HashMap<Int, Tag>(unique.size)
        for (chunk in chunkIdsForInClause(unique)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            db.rawQuery(
                "SELECT idTag, name, count, type, status, online FROM Tags WHERE idTag IN ($placeholders)",
                args
            ).use { c ->
                while (c.moveToNext()) {
                    val tag = readTagRow(c)
                    result[tag.id] = tag
                }
            }
        }
        return result
    }

    private fun readTagsForGalleriesSync(galleryIds: List<Int>): Map<Int, TagList> {
        if (galleryIds.isEmpty()) return emptyMap()
        val grouped = HashMap<Int, MutableList<Tag>>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            val sql = "SELECT GalleryTags.id_gallery, Tags.idTag, Tags.name, Tags.count, Tags.type, Tags.status, Tags.online " +
                "FROM Tags INNER JOIN GalleryTags ON Tags.idTag = GalleryTags.id_tag " +
                "WHERE GalleryTags.id_gallery IN ($placeholders)"
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    val gid = c.getInt(0)
                    val tag = Tag(
                        id = c.getInt(1),
                        name = c.getString(2).orEmpty(),
                        count = c.getInt(3),
                        type = TagType.fromId(c.getInt(4)),
                        status = TagStatus.fromOrdinal(c.getInt(5)),
                        online = c.getInt(6) != 0
                    )
                    grouped.getOrPut(gid) { ArrayList() }.add(tag)
                }
            }
        }
        return grouped.mapValues { (_, list) -> TagList.fromFlatList(list) }
    }

    private fun readPageCountsForGalleriesSync(galleryIds: List<Int>): Map<Int, Int> {
        if (galleryIds.isEmpty()) return emptyMap()
        val out = HashMap<Int, Int>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            db.rawQuery("SELECT idGallery, mediaId, pages FROM Gallery WHERE idGallery IN ($placeholders)", args).use { c ->
                while (c.moveToNext()) {
                    val gid = c.getInt(0)
                    val mediaId = c.getInt(1)
                    val raw = c.getString(2).orEmpty()
                    val decoded = GalleryPagesCodec.decode(raw, mediaId)
                    var count = decoded.declaredCount
                    if (count <= 0 &&
                        decoded.format == GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON &&
                        !decoded.summaryJson.isNullOrBlank()
                    ) {
                        count = runCatching {
                            JSONObject(decoded.summaryJson).optInt("num_pages", 0)
                        }.getOrDefault(0)
                    }
                    if (count > 0) {
                        out[gid] = count
                    }
                }
            }
        }
        return out
    }

    private fun readStatusesForGalleriesSync(galleryIds: List<Int>): Map<Int, ReadingStatus> {
        if (galleryIds.isEmpty()) return emptyMap()
        val out = HashMap<Int, ReadingStatus>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            val sql = "SELECT StatusManga.gallery, Status.name, Status.color " +
                "FROM StatusManga INNER JOIN Status ON Status.name = StatusManga.name " +
                "WHERE StatusManga.gallery IN ($placeholders)"
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    out[c.getInt(0)] = ReadingStatus(c.getString(1).orEmpty(), c.getInt(2))
                }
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
