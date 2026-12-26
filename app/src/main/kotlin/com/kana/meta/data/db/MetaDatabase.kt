package com.kana.meta.data.db

import android.content.ContentValues
import android.database.CharArrayBuffer
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDoneException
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
import com.kana.meta.core.policy.DecodedGalleryPages
import com.kana.meta.core.policy.GalleryPagesCodec
import com.kana.meta.core.policy.GalleryPagesFormat
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.TagFilterPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.tags.CompactTagCorpus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class FavoriteSummaryUpsert(
    val id: Int,
    val itemJson: JSONObject,
    val sortTime: Long?,
    val preserveSortTime: Boolean
)

data class GalleryBadgesSnapshot(
    val isFavorite: Boolean,
    val resumePage: Int,
    val currentStatus: ReadingStatus?,
    val allStatuses: List<ReadingStatus>,
    val isPendingDownload: Boolean
)

data class TimestampedGallerySummary(
    val summary: GallerySummary,
    val timestampMs: Long
)

class MetaDatabase(private val helper: EntriesDatabaseHelper) {
    private val writeMutex = Mutex()

    val db: SQLiteDatabase
        get() = helper.writableDatabase

    suspend fun <T> runWrite(block: (SQLiteDatabase) -> T): T = writeMutex.withLock {
        withContext(Dispatchers.IO) {
            block(db)
        }
    }

    suspend fun clearOrphanedGalleries() = runWrite { d ->
        helper.clearOrphanedGalleries(d)
    }

    suspend fun upsertGallery(detail: GalleryDetail) = runWrite { d ->
        if (detail.id <= 0) return@runWrite
        d.beginTransaction()
        try {
            upsertGalleryInsideTx(d, detail)
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun upsertGalleryAndAddHistory(
        detail: GalleryDetail,
        summary: GallerySummary,
        configuredCap: Int,
        userExplicitlyLowered: Boolean = false
    ): Int = runWrite { d ->
        if (detail.id <= 0) return@runWrite countHistoryInternal(d)
        d.beginTransaction()
        try {
            upsertGalleryInsideTx(d, detail)
            val result = if (summary.id > 0) {
                addHistoryInsideTx(d, summary, configuredCap, userExplicitlyLowered)
            } else {
                countHistoryInternal(d)
            }
            d.setTransactionSuccessful()
            result
        } finally {
            d.endTransaction()
        }
    }

    private fun upsertGalleryInsideTx(d: SQLiteDatabase, detail: GalleryDetail) {
        if (detail.id <= 0) return
        val hasRemoteHttpPages = !detail.isLocal &&
            detail.pages.isNotEmpty() &&
            detail.pages.all { p ->
                p.imageUrl.startsWith("http://") || p.imageUrl.startsWith("https://")
            }

        var existingPages: String? = null
        var existingMediaId = 0
        var existingFavCount = 0
        var existingUpload = 0L
        var existingEng = ""
        var existingJp = ""
        var existingPretty = ""
        var existingMaxW = 0
        var existingMaxH = 0
        var existingMinW = 0
        var existingMinH = 0

        if (!hasRemoteHttpPages && detail.id > 0) {
            d.rawQuery(
                "SELECT mediaId, pages, favorite_count, upload, title_eng, title_jp, title_pretty, maxW, maxH, minW, minH " +
                    "FROM Gallery WHERE idGallery = ?",
                arrayOf(detail.id.toString())
            ).use { c ->
                if (c.moveToFirst()) {
                    existingMediaId = c.getInt(0)
                    existingPages = c.getString(1)
                    existingFavCount = c.getInt(2)
                    existingUpload = c.getLong(3)
                    existingEng = c.getString(4).orEmpty()
                    existingJp = c.getString(5).orEmpty()
                    existingPretty = c.getString(6).orEmpty()
                    existingMaxW = c.getInt(7)
                    existingMaxH = c.getInt(8)
                    existingMinW = c.getInt(9)
                    existingMinH = c.getInt(10)
                }
            }
        }

        val existingFormat = GalleryPagesCodec.detectFormat(existingPages)
        val preserveExistingRemotePages = !hasRemoteHttpPages &&
            !existingPages.isNullOrBlank() &&
            (existingFormat == GalleryPagesFormat.V2_RELATIVE ||
                existingFormat == GalleryPagesFormat.LEGACY_ABSOLUTE_URL)

        val hasLocalOrArchivePages = detail.pages.any { p ->
            val u = p.imageUrl.trim()
            u.startsWith("meta-archive://") || u.startsWith("file:") || u.startsWith("/")
        }
        val encodedPages = if (preserveExistingRemotePages) {
            existingPages!!
        } else if (!hasRemoteHttpPages && (detail.mediaId <= 0 || hasLocalOrArchivePages)) {
            ""
        } else {
            val safeCover = if (detail.isLocal || detail.coverUrl.startsWith("/") || detail.coverUrl.startsWith("file:") || detail.coverUrl.startsWith("meta-archive://")) {
                "/cover.jpg"
            } else {
                detail.coverUrl
            }
            val safeThumb = if (detail.isLocal || detail.thumbnailUrl.startsWith("/") || detail.thumbnailUrl.startsWith("file:") || detail.thumbnailUrl.startsWith("meta-archive://")) {
                "/thumb.jpg"
            } else {
                detail.thumbnailUrl
            }
            GalleryPagesCodec.encodeV2Relative(
                coverUrl = safeCover,
                thumbnailUrl = safeThumb,
                pages = detail.pages
            )
        }

        val cv = ContentValues(12).apply {
            put("idGallery", detail.id)
            put("title_eng", detail.titleEnglish.ifBlank { existingEng })
            put("title_jp", detail.titleJapanese.ifBlank { existingJp })
            put("title_pretty", detail.titlePretty.ifBlank { existingPretty })
            put("favorite_count", if (detail.favoriteCount > 0) detail.favoriteCount else existingFavCount)
            put("mediaId", if (detail.mediaId > 0) detail.mediaId else existingMediaId)
            put("pages", encodedPages)
            put("upload", if (detail.uploadDateMillis > 0L) detail.uploadDateMillis else existingUpload)
            put("maxW", if (detail.maxSize.width > 0) detail.maxSize.width else existingMaxW)
            put("maxH", if (detail.maxSize.height > 0) detail.maxSize.height else existingMaxH)
            put("minW", if (detail.minSize.width > 0) detail.minSize.width else existingMinW)
            put("minH", if (detail.minSize.height > 0) detail.minSize.height else existingMinH)
        }
        d.insertWithOnConflict("Gallery", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

        val tags = detail.tags.allTags
        if (tags.isNotEmpty()) {
            d.compileStatement(
                "INSERT OR IGNORE INTO Tags(idTag, name, type, count, status) VALUES(?, ?, ?, ?, ?)"
            ).use { tagStmt ->
                d.compileStatement(
                    "INSERT OR IGNORE INTO GalleryTags(id_gallery, id_tag) VALUES(?, ?)"
                ).use { bridgeStmt ->
                    val galleryIdLong = detail.id.toLong()
                    for (i in tags.indices) {
                        val tag = tags[i]
                        if (tag.id <= 0 || tag.name.isBlank()) continue
                        tagStmt.clearBindings()
                        tagStmt.bindLong(1, tag.id.toLong())
                        tagStmt.bindString(2, tag.name)
                        tagStmt.bindLong(3, tag.type.id.toLong())
                        tagStmt.bindLong(4, tag.count.toLong())
                        tagStmt.bindLong(5, tag.status.ordinal.toLong())
                        tagStmt.executeInsert()

                        bridgeStmt.clearBindings()
                        bridgeStmt.bindLong(1, galleryIdLong)
                        bridgeStmt.bindLong(2, tag.id.toLong())
                        bridgeStmt.executeInsert()
                    }
                }
            }
        }
    }

    suspend fun upsertFavoriteSummaryItem(itemJson: JSONObject, sortTime: Long?, preserveSortTime: Boolean) {
        val id = itemJson.optInt("id", -1)
        if (id <= 0) return
        bulkUpsertFavoriteSummaryItems(listOf(FavoriteSummaryUpsert(id, itemJson, sortTime, preserveSortTime)))
    }

    suspend fun bulkUpsertFavoriteSummaryItems(items: List<FavoriteSummaryUpsert>) {
        if (items.isEmpty()) return
        val chunkSize = SQL_IN_CHUNK_SIZE
        var idx = 0
        while (idx < items.size) {
            val end = minOf(idx + chunkSize, items.size)
            val slice = items.subList(idx, end)
            runWrite { d ->
                val sliceIds = ArrayList<Int>(slice.size)
                for (i in slice.indices) {
                    val gid = slice[i].id
                    if (gid > 0) sliceIds.add(gid)
                }
                if (sliceIds.isEmpty()) return@runWrite

                val v2Existing = HashSet<Int>(sliceIds.size)
                for (idChunk in chunkIdsForInClause(sliceIds)) {
                    val (placeholders, args) = buildBucketedInClause(idChunk)
                    d.rawQuery("SELECT idGallery, pages FROM Gallery WHERE idGallery IN ($placeholders)", args).use { c ->
                        while (c.moveToNext()) {
                            val rawPages = c.getString(1)
                            if (GalleryPagesCodec.detectFormat(rawPages) == GalleryPagesFormat.V2_RELATIVE) {
                                v2Existing.add(c.getInt(0))
                            }
                        }
                    }
                }

                d.beginTransaction()
                try {
                    d.compileStatement(
                        "INSERT OR REPLACE INTO Gallery(idGallery, title_eng, title_jp, title_pretty, " +
                            "favorite_count, mediaId, pages, upload, maxW, maxH, minW, minH) " +
                            "VALUES(?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0, 0)"
                    ).use { galleryStmt ->
                        d.compileStatement(
                            "INSERT OR IGNORE INTO Favorite(id_gallery, time) VALUES(?, ?)"
                        ).use { favInsertStmt ->
                            d.compileStatement(
                                "UPDATE Favorite SET time = ? WHERE id_gallery = ?"
                            ).use { favUpdateStmt ->
                                val now = System.currentTimeMillis()
                                for (i in slice.indices) {
                                    val entry = slice[i]
                                    val id = entry.id
                                    if (id <= 0) continue
                                    val itemJson = entry.itemJson
                                    if (id !in v2Existing) {
                                        val mediaId = itemJson.optString("media_id").toIntOrNull()
                                            ?: itemJson.optInt("media_id", 0)
                                        val titleObj = itemJson.optJSONObject("title")
                                        val eng = titleObj?.optString("english").orEmpty()
                                            .ifBlank { itemJson.optString("english_title") }
                                        val jp = titleObj?.optString("japanese").orEmpty()
                                            .ifBlank { itemJson.optString("japanese_title") }
                                        val pretty = titleObj?.optString("pretty").orEmpty()
                                            .ifBlank { eng.ifBlank { jp } }
                                        val favCount = itemJson.optInt("num_favorites", 0)
                                        val upload = itemJson.optLong("upload_date", 0L) * 1000L

                                        galleryStmt.clearBindings()
                                        galleryStmt.bindLong(1, id.toLong())
                                        galleryStmt.bindString(2, eng)
                                        galleryStmt.bindString(3, jp)
                                        galleryStmt.bindString(4, pretty)
                                        galleryStmt.bindLong(5, favCount.toLong())
                                        galleryStmt.bindLong(6, mediaId.toLong())
                                        galleryStmt.bindString(7, GalleryPagesCodec.FAVORITE_SUMMARY_PREFIX + itemJson.toString())
                                        galleryStmt.bindLong(8, upload)
                                        galleryStmt.executeInsert()
                                    }

                                    val effectiveTime = entry.sortTime ?: now
                                    favInsertStmt.clearBindings()
                                    favInsertStmt.bindLong(1, id.toLong())
                                    favInsertStmt.bindLong(2, effectiveTime)
                                    val inserted = favInsertStmt.executeInsert()
                                    if (inserted == -1L && !entry.preserveSortTime && entry.sortTime != null) {
                                        favUpdateStmt.clearBindings()
                                        favUpdateStmt.bindLong(1, entry.sortTime)
                                        favUpdateStmt.bindLong(2, id.toLong())
                                        favUpdateStmt.executeUpdateDelete()
                                    }
                                }
                            }
                        }
                    }
                    d.setTransactionSuccessful()
                } finally {
                    d.endTransaction()
                }
            }
            idx = end
        }
    }

    suspend fun getGalleryById(id: Int): GalleryDetail? = withContext(Dispatchers.IO) {
        val sql = "SELECT idGallery, mediaId, title_eng, title_jp, title_pretty, favorite_count, " +
            "pages, upload, maxW, maxH, minW, minH FROM Gallery WHERE idGallery = ? LIMIT 1"
        db.rawQuery(sql, arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return@withContext null
            val tags = readTagsForGallerySync(id)
            readGalleryDetailPositional(c, tags)
        }
    }

    suspend fun getGallerySummaryByIdForRandom(galleryId: Int, titleType: TitleType): GallerySummary? = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext null
        val sql = "SELECT Gallery.idGallery, Gallery.mediaId, Gallery.title_eng, Gallery.title_jp, " +
            "Gallery.title_pretty, Gallery.pages, StatusManga.name AS sm_name, Status.color AS sm_color " +
            "FROM Gallery " +
            "LEFT JOIN StatusManga ON StatusManga.gallery = Gallery.idGallery " +
            "LEFT JOIN Status ON Status.name = StatusManga.name " +
            "WHERE Gallery.idGallery = ? LIMIT 1"
        val rawRow = db.rawQuery(sql, arrayOf(galleryId.toString())).use { c ->
            if (!c.moveToFirst()) return@use null
            readRawSummaryRowPositional(c)
        } ?: return@withContext null
        hydrateSummaryRowsBatch(listOf(rawRow), titleType).firstOrNull()
    }

    suspend fun loadGalleryBadges(galleryId: Int): GalleryBadgesSnapshot = withContext(Dispatchers.IO) {
        val d = db
        var isFav = false
        var resume = -1
        var status: ReadingStatus? = null
        var pendingDl = false
        if (galleryId > 0) {
            val idStr = galleryId.toString()
            val badgeSql = "SELECT " +
                "EXISTS(SELECT 1 FROM Favorite WHERE id_gallery = ?), " +
                "COALESCE((SELECT page FROM Resume WHERE id_gallery = ? LIMIT 1), -1), " +
                "EXISTS(SELECT 1 FROM Downloads WHERE id_gallery = ?), " +
                "(SELECT Status.name FROM StatusManga INNER JOIN Status ON Status.name = StatusManga.name WHERE StatusManga.gallery = ? LIMIT 1), " +
                "(SELECT Status.color FROM StatusManga INNER JOIN Status ON Status.name = StatusManga.name WHERE StatusManga.gallery = ? LIMIT 1)"
            d.rawQuery(badgeSql, arrayOf(idStr, idStr, idStr, idStr, idStr)).use { c ->
                if (c.moveToFirst()) {
                    isFav = c.getInt(0) != 0
                    resume = c.getInt(1)
                    pendingDl = c.getInt(2) != 0
                    if (!c.isNull(3)) {
                        status = ReadingStatus(c.getString(3), c.getInt(4))
                    }
                }
            }
        }
        val allStatuses = d.rawQuery("SELECT name, color FROM Status ORDER BY name ASC", null).use { c ->
            val out = ArrayList<ReadingStatus>(c.count)
            while (c.moveToNext()) out.add(ReadingStatus(c.getString(0), c.getInt(1)))
            out
        }
        GalleryBadgesSnapshot(
            isFavorite = isFav,
            resumePage = resume,
            currentStatus = status,
            allStatuses = allStatuses,
            isPendingDownload = pendingDl
        )
    }

    suspend fun addFavorite(detail: GalleryDetail) = runWrite { d ->
        if (detail.id <= 0) return@runWrite
        d.beginTransaction()
        try {
            upsertGalleryInsideTx(d, detail)
            val cv = ContentValues(2).apply {
                put("id_gallery", detail.id)
                put("time", System.currentTimeMillis())
            }
            d.insertWithOnConflict("Favorite", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun removeFavorite(galleryId: Int) = runWrite { d ->
        d.delete("Favorite", "id_gallery = ?", arrayOf(galleryId.toString()))
    }

    suspend fun removeFavorites(galleryIds: Collection<Int>) {
        val chunks = chunkIdsForInClause(galleryIds)
        if (chunks.isEmpty()) return
        runWrite { d ->
            d.beginTransaction()
            try {
                for (chunk in chunks) {
                    val placeholders = buildPlaceholders(chunk.size)
                    val args = Array(chunk.size) { chunk[it].toString() }
                    d.delete("Favorite", "id_gallery IN ($placeholders)", args)
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }
    }

    suspend fun isFavorite(galleryId: Int): Boolean = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext false
        queryLongScalar(db, "SELECT EXISTS(SELECT 1 FROM Favorite WHERE id_gallery = ?)", arrayOf(galleryId.toString()), 0L) != 0L
    }

    suspend fun getRawFavoriteTableCount(): Int = withContext(Dispatchers.IO) {
        queryLongScalar(db, "SELECT COUNT(*) FROM Favorite", null, 0L).toInt()
    }

    suspend fun getAssignedStatusMangaCount(): Int = withContext(Dispatchers.IO) {
        queryLongScalar(db, "SELECT COUNT(*) FROM StatusManga", null, 0L).toInt()
    }

    suspend fun getFavoriteCount(query: String = ""): Int = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            queryLongScalar(
                db,
                "SELECT COUNT(*) FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery",
                null,
                0L
            ).toInt()
        } else {
            val like = "%${escapeSqlLike(trimmed)}%"
            queryLongScalar(
                db,
                "SELECT COUNT(*) FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery " +
                    "WHERE title_eng LIKE ? ESCAPE '\\' OR title_jp LIKE ? ESCAPE '\\' OR title_pretty LIKE ? ESCAPE '\\'",
                arrayOf(like, like, like),
                0L
            ).toInt()
        }
    }

    private fun escapeSqlLike(raw: String): String {
        val sb = StringBuilder(raw.length + 4)
        for (i in raw.indices) {
            val c = raw[i]
            if (c == '\\' || c == '%' || c == '_') sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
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
        val args = ArrayList<String>(3)
        val where = if (trimmed.isNotEmpty()) {
            val like = "%${escapeSqlLike(trimmed)}%"
            args.add(like)
            args.add(like)
            args.add(like)
            "WHERE Gallery.title_eng LIKE ? ESCAPE '\\' OR Gallery.title_jp LIKE ? ESCAPE '\\' OR Gallery.title_pretty LIKE ? ESCAPE '\\' "
        } else {
            ""
        }
        val limitClause = if (limit > 0) "LIMIT $limit OFFSET $offset" else ""
        val sql = "SELECT Gallery.idGallery, Gallery.mediaId, Gallery.title_eng, Gallery.title_jp, " +
            "Gallery.title_pretty, Gallery.pages, StatusManga.name AS sm_name, Status.color AS sm_color " +
            "FROM Favorite INNER JOIN Gallery ON Favorite.id_gallery = Gallery.idGallery " +
            "LEFT JOIN StatusManga ON StatusManga.gallery = Gallery.idGallery " +
            "LEFT JOIN Status ON Status.name = StatusManga.name " +
            where +
            "ORDER BY $orderBy $limitClause"
        val rawRows = db.rawQuery(sql, args.toTypedArray()).use { c ->
            val out = ArrayList<RawSummaryRow>(c.count)
            while (c.moveToNext()) {
                out.add(readRawSummaryRowPositional(c))
            }
            out
        }
        hydrateSummaryRowsBatch(rawRows, titleType)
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
            d.compileStatement("INSERT OR IGNORE INTO FavoriteSyncBaseline(id_gallery) VALUES(?)").use { stmt ->
                d.delete("FavoriteSyncBaseline", null, null)
                for (id in ids) {
                    stmt.clearBindings()
                    stmt.bindLong(1, id.toLong())
                    stmt.executeInsert()
                }
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun clearSyncBaseline() = runWrite { d ->
        d.delete("FavoriteSyncBaseline", null, null)
    }

    suspend fun updateSyncBaselineSingle(galleryId: Int, present: Boolean) = runWrite { d ->
        if (galleryId <= 0) return@runWrite
        if (present) {
            d.compileStatement("INSERT OR IGNORE INTO FavoriteSyncBaseline(id_gallery) VALUES(?)").use { stmt ->
                stmt.bindLong(1, galleryId.toLong())
                stmt.executeInsert()
            }
        } else {
            d.delete("FavoriteSyncBaseline", "id_gallery = ?", arrayOf(galleryId.toString()))
        }
    }

    suspend fun getTagsForGallery(galleryId: Int): TagList = withContext(Dispatchers.IO) {
        readTagsForGallerySync(galleryId)
    }

    suspend fun getTagsByIds(ids: Collection<Int>): Map<Int, Tag> = withContext(Dispatchers.IO) {
        getTagsByIdsSync(ids)
    }

    suspend fun loadAllTagsCompact(): CompactTagCorpus = withContext(Dispatchers.IO) {
        val totalCount = db.rawQuery("SELECT COUNT(*) FROM Tags", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        if (totalCount <= 0) return@withContext CompactTagCorpus.EMPTY

        db.rawQuery("SELECT idTag, name, type, count FROM Tags", null).use { c ->
            var ids = IntArray(totalCount)
            var types = ByteArray(totalCount)
            var counts = IntArray(totalCount)
            var offsets = IntArray(totalCount + 1)
            var nameBuf = ByteArray((totalCount * 18).coerceAtLeast(1024))
            val charBuf = CharArrayBuffer(128)
            var idx = 0
            var writePos = 0

            while (c.moveToNext()) {
                if (idx >= ids.size) {
                    val grown = (ids.size * 3) / 2 + 16
                    ids = ids.copyOf(grown)
                    types = types.copyOf(grown)
                    counts = counts.copyOf(grown)
                    offsets = offsets.copyOf(grown + 1)
                }
                ids[idx] = c.getInt(0)
                c.copyStringToBuffer(1, charBuf)
                types[idx] = c.getInt(2).toByte()
                counts[idx] = c.getInt(3)
                offsets[idx] = writePos

                val charLen = charBuf.sizeCopied
                val needed = writePos + charLen * 3
                if (needed > nameBuf.size) {
                    var nextSize = nameBuf.size shl 1
                    while (nextSize < needed) {
                        nextSize = nextSize shl 1
                    }
                    nameBuf = nameBuf.copyOf(nextSize)
                }
                val chars = charBuf.data
                var i = 0
                while (i < charLen) {
                    val ch = chars[i].code
                    if (ch < 0x80) {
                        nameBuf[writePos++] = ch.toByte()
                        i++
                    } else if (ch < 0x800) {
                        nameBuf[writePos++] = (0xC0 or (ch shr 6)).toByte()
                        nameBuf[writePos++] = (0x80 or (ch and 0x3F)).toByte()
                        i++
                    } else if (ch in 0xD800..0xDBFF && i + 1 < charLen) {
                        val low = chars[i + 1].code
                        if (low in 0xDC00..0xDFFF) {
                            val cp = 0x10000 + (((ch - 0xD800) shl 10) or (low - 0xDC00))
                            nameBuf[writePos++] = (0xF0 or (cp shr 18)).toByte()
                            nameBuf[writePos++] = (0x80 or ((cp shr 12) and 0x3F)).toByte()
                            nameBuf[writePos++] = (0x80 or ((cp shr 6) and 0x3F)).toByte()
                            nameBuf[writePos++] = (0x80 or (cp and 0x3F)).toByte()
                            i += 2
                        } else {
                            nameBuf[writePos++] = '?'.code.toByte()
                            i++
                        }
                    } else {
                        nameBuf[writePos++] = (0xE0 or (ch shr 12)).toByte()
                        nameBuf[writePos++] = (0x80 or ((ch shr 6) and 0x3F)).toByte()
                        nameBuf[writePos++] = (0x80 or (ch and 0x3F)).toByte()
                        i++
                    }
                }
                idx++
            }
            offsets[idx] = writePos
            val finalBytes = if (writePos == nameBuf.size) nameBuf else nameBuf.copyOf(writePos)
            if (idx == ids.size) {
                CompactTagCorpus(ids, types, counts, offsets, finalBytes)
            } else {
                CompactTagCorpus(
                    ids = ids.copyOf(idx),
                    types = types.copyOf(idx),
                    counts = counts.copyOf(idx),
                    nameOffsets = offsets.copyOf(idx + 1),
                    nameBytes = finalBytes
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
        db.rawQuery(built.sql, built.args.toTypedArray()).use { c ->
            readAllTagRowsPositional(c)
        }
    }

    suspend fun searchTagsAutocomplete(prefixOrContains: String, limit: Int = 20): List<Tag> =
        withContext(Dispatchers.IO) {
            val trimmed = prefixOrContains.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            db.rawQuery(
                "SELECT idTag, name, count, type, status, online FROM Tags WHERE name LIKE ? ESCAPE '\\' ORDER BY count DESC, name ASC LIMIT ?",
                arrayOf("%${escapeSqlLike(trimmed)}%", limit.toString())
            ).use { c ->
                readAllTagRowsPositional(c)
            }
        }

    suspend fun getFilteredTags(includeAvoided: Boolean = true): List<Tag> = withContext(Dispatchers.IO) {
        val sql = if (includeAvoided) {
            "SELECT idTag, name, count, type, status, online FROM Tags " +
                "WHERE status IN (${TagStatus.AVOIDED.ordinal}, ${TagStatus.ACCEPTED.ordinal}) ORDER BY count DESC"
        } else {
            "SELECT idTag, name, count, type, status, online FROM Tags " +
                "WHERE status = ${TagStatus.ACCEPTED.ordinal} ORDER BY count DESC"
        }
        db.rawQuery(sql, null).use { c ->
            readAllTagRowsPositional(c)
        }
    }

    suspend fun getAvoidedTags(includeOnline: Boolean): List<Tag> = withContext(Dispatchers.IO) {
        val sql = if (includeOnline) {
            "SELECT idTag, name, count, type, status, online FROM Tags " +
                "WHERE status = ${TagStatus.AVOIDED.ordinal} OR online = 1"
        } else {
            "SELECT idTag, name, count, type, status, online FROM Tags " +
                "WHERE status = ${TagStatus.AVOIDED.ordinal}"
        }
        db.rawQuery(sql, null).use { c ->
            val out = ArrayList<Tag>(c.count)
            while (c.moveToNext()) {
                out.add(
                    Tag(
                        id = c.getInt(0),
                        name = c.getString(1).orEmpty(),
                        count = c.getInt(2),
                        type = TagType.fromId(c.getInt(3)),
                        status = TagStatus.AVOIDED,
                        online = c.getInt(5) == 1
                    )
                )
            }
            out
        }
    }

    suspend fun getFilteredTagCounts(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var accepted = 0
        var avoided = 0
        val sql = "SELECT status, COUNT(*) FROM Tags " +
            "WHERE status IN (${TagStatus.AVOIDED.ordinal}, ${TagStatus.ACCEPTED.ordinal}) GROUP BY status"
        db.rawQuery(sql, null).use { c ->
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
        d.beginTransaction()
        try {
            val insertCv = ContentValues(5).apply {
                put("idTag", tag.id)
                put("name", tag.name)
                put("type", tag.type.id)
                put("count", tag.count)
                put("status", newStatus.ordinal)
            }
            val inserted = d.insertWithOnConflict("Tags", null, insertCv, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted == -1L) {
                val upd = ContentValues(1).apply { put("status", newStatus.ordinal) }
                d.update("Tags", upd, "idTag = ?", arrayOf(tag.id.toString()))
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun resetAllTagStatuses() = runWrite { d ->
        val cv = ContentValues(1).apply { put("status", TagStatus.DEFAULT.ordinal) }
        d.update(
            "Tags",
            cv,
            "status IN (${TagStatus.AVOIDED.ordinal}, ${TagStatus.ACCEPTED.ordinal})",
            null
        )
    }

    suspend fun setOnlineBlacklistedTags(tagIds: Set<Int>): Boolean = runWrite { d ->
        d.beginTransaction()
        try {
            val existingIds = HashSet<Int>()
            d.rawQuery("SELECT idTag FROM Tags WHERE online = 1", null).use { c ->
                while (c.moveToNext()) {
                    existingIds.add(c.getInt(0))
                }
            }
            val toClear = existingIds.filter { it !in tagIds }
            val toSet = tagIds.filter { it !in existingIds }
            if (toClear.isEmpty() && toSet.isEmpty()) {
                d.setTransactionSuccessful()
                return@runWrite false
            }
            var changedRows = 0
            if (toClear.isNotEmpty()) {
                d.compileStatement("UPDATE Tags SET online = 0 WHERE idTag = ?").use { stmt ->
                    for (id in toClear) {
                        stmt.clearBindings()
                        stmt.bindLong(1, id.toLong())
                        changedRows += stmt.executeUpdateDelete()
                    }
                }
            }
            if (toSet.isNotEmpty()) {
                d.compileStatement("UPDATE Tags SET online = 1 WHERE idTag = ?").use { stmt ->
                    for (id in toSet) {
                        stmt.clearBindings()
                        stmt.bindLong(1, id.toLong())
                        changedRows += stmt.executeUpdateDelete()
                    }
                }
            }
            d.setTransactionSuccessful()
            changedRows > 0
        } finally {
            d.endTransaction()
        }
    }

    suspend fun setOnlineTagBlacklisted(tagId: Int, blacklisted: Boolean) = runWrite { d ->
        val cv = ContentValues(1).apply { put("online", if (blacklisted) 1 else 0) }
        d.update("Tags", cv, "idTag = ?", arrayOf(tagId.toString()))
    }

    suspend fun loadPreservedTagFlags(): Map<Int, Long> = withContext(Dispatchers.IO) {
        val existing = HashMap<Int, Long>()
        val sql = "SELECT idTag, status, online FROM Tags " +
            "WHERE status IN (${TagStatus.AVOIDED.ordinal}, ${TagStatus.ACCEPTED.ordinal}) OR online = 1"
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val status = c.getInt(1).toLong()
                val online = c.getInt(2).toLong()
                existing[c.getInt(0)] = (status shl 8) or (online and 0xFFL)
            }
        }
        existing
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun bulkUpsertScrapedTagsChunk(tags: List<Tag>, preservedFlags: Map<Int, Long> = emptyMap()) {
        if (tags.isEmpty()) return
        runWrite { d ->
            d.beginTransaction()
            try {
                d.compileStatement(
                    "INSERT OR IGNORE INTO Tags(idTag, name, type, count, status, online) VALUES(?, ?, ?, ?, 0, 0)"
                ).use { insertStmt ->
                    d.compileStatement(
                        "UPDATE Tags SET name = ?, type = ?, count = ? WHERE idTag = ?"
                    ).use { updateStmt ->
                        for (i in tags.indices) {
                            val t = tags[i]
                            insertStmt.clearBindings()
                            insertStmt.bindLong(1, t.id.toLong())
                            insertStmt.bindString(2, t.name)
                            insertStmt.bindLong(3, t.type.id.toLong())
                            insertStmt.bindLong(4, t.count.toLong())
                            if (insertStmt.executeInsert() == -1L) {
                                updateStmt.clearBindings()
                                updateStmt.bindString(1, t.name)
                                updateStmt.bindLong(2, t.type.id.toLong())
                                updateStmt.bindLong(3, t.count.toLong())
                                updateStmt.bindLong(4, t.id.toLong())
                                updateStmt.executeUpdateDelete()
                            }
                        }
                    }
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }
    }

    suspend fun bulkUpsertScrapedTags(tags: List<Tag>) {
        if (tags.isEmpty()) return
        val chunkSize = 5000
        var idx = 0
        while (idx < tags.size) {
            val end = minOf(idx + chunkSize, tags.size)
            bulkUpsertScrapedTagsChunk(tags.subList(idx, end), emptyMap())
            idx = end
        }
    }

    private fun countHistoryInternal(d: SQLiteDatabase): Int {
        return queryLongScalar(d, "SELECT COUNT(*) FROM History", null, 0L).toInt()
    }

    private fun hasLegacySecondsHistory(d: SQLiteDatabase): Boolean {
        return queryLongScalar(
            d,
            "SELECT EXISTS(SELECT 1 FROM History WHERE time > 0 AND time < 100000000000 LIMIT 1)",
            null,
            0L
        ) != 0L
    }

    suspend fun getHistoryCount(): Int = withContext(Dispatchers.IO) {
        countHistoryInternal(db)
    }

    suspend fun addHistory(summary: GallerySummary, configuredCap: Int, userExplicitlyLowered: Boolean = false): Int =
        runWrite { d ->
            if (summary.id <= 0) return@runWrite countHistoryInternal(d)
            d.beginTransaction()
            try {
                val finalCount = addHistoryInsideTx(d, summary, configuredCap, userExplicitlyLowered)
                d.setTransactionSuccessful()
                finalCount
            } finally {
                d.endTransaction()
            }
        }

    private fun addHistoryInsideTx(
        d: SQLiteDatabase,
        summary: GallerySummary,
        configuredCap: Int,
        userExplicitlyLowered: Boolean
    ): Int {
        val existingCount = countHistoryInternal(d)
        val alreadyPresent = queryLongScalar(
            d,
            "SELECT EXISTS(SELECT 1 FROM History WHERE id = ?)",
            arrayOf(summary.id.toString()),
            0L
        ) != 0L
        d.compileStatement(
            "INSERT OR REPLACE INTO History(id, mediaId, title, thumbType, time) VALUES(?, ?, ?, ?, ?)"
        ).use { stmt ->
            stmt.bindLong(1, summary.id.toLong())
            stmt.bindLong(2, summary.mediaId.toLong())
            stmt.bindString(3, summary.title)
            stmt.bindString(4, summary.thumbnailUrl)
            stmt.bindLong(5, System.currentTimeMillis())
            stmt.executeInsert()
        }
        val newCount = if (alreadyPresent) existingCount else existingCount + 1
        val effectiveCap = HistoryPruningPolicy.computeEffectiveCap(configuredCap, existingCount, userExplicitlyLowered)
        val excess = HistoryPruningPolicy.rowsToPrune(newCount, effectiveCap)
        if (excess > 0) {
            val orderExpr = if (hasLegacySecondsHistory(d)) SQL_NORMALIZED_HISTORY_TIME else "time"
            d.execSQL(
                "DELETE FROM History WHERE id IN (SELECT id FROM History ORDER BY $orderExpr ASC LIMIT ?)",
                arrayOf(excess)
            )
            return (newCount - excess).coerceAtLeast(0)
        }
        return newCount
    }

    suspend fun pruneHistoryToCap(cap: Int) = runWrite { d ->
        if (cap <= HistoryPruningPolicy.UNLIMITED) return@runWrite
        val current = countHistoryInternal(d)
        val excess = HistoryPruningPolicy.rowsToPrune(current, cap)
        if (excess > 0) {
            val orderExpr = if (hasLegacySecondsHistory(d)) SQL_NORMALIZED_HISTORY_TIME else "time"
            d.execSQL(
                "DELETE FROM History WHERE id IN (SELECT id FROM History ORDER BY $orderExpr ASC LIMIT ?)",
                arrayOf(excess)
            )
        }
    }

    suspend fun getHistory(limit: Int = 1000): List<GallerySummary> =
        getHistoryWithTimestamps(limit).map { it.summary }

    suspend fun getHistoryWithTimestamps(limit: Int = 1000): List<TimestampedGallerySummary> = withContext(Dispatchers.IO) {
        class RawHistoryRow(
            val id: Int,
            val mediaId: Int,
            val title: String,
            val thumbUrl: String,
            val timeMs: Long
        )
        val lim = if (limit <= 0) "" else "LIMIT $limit"
        val orderExpr = if (hasLegacySecondsHistory(db)) SQL_NORMALIZED_HISTORY_TIME else "time"
        val rawRows = ArrayList<RawHistoryRow>()
        db.rawQuery(
            "SELECT id, mediaId, title, thumbType, time FROM History ORDER BY $orderExpr DESC $lim",
            null
        ).use { c ->
            rawRows.ensureCapacity(c.count)
            while (c.moveToNext()) {
                val id = c.getInt(0)
                val mediaId = c.getInt(1)
                val title = c.getString(2).orEmpty()
                val rawThumb = c.getString(3).orEmpty()
                val timeMs = HistoryPruningPolicy.normalizeEpochMillis(c.getLong(4))
                val thumbUrl = resolveHistoryThumb(rawThumb, mediaId)
                rawRows.add(RawHistoryRow(id, mediaId, title, thumbUrl, timeMs))
            }
        }
        if (rawRows.isEmpty()) return@withContext emptyList()
        val ids = ArrayList<Int>(rawRows.size)
        for (i in rawRows.indices) {
            val gid = rawRows[i].id
            if (gid > 0) ids.add(gid)
        }
        val tagsByGallery = readTagsForGalleriesSync(ids)
        val galleryMetaById = readPageCountsAndTitlesForGalleriesSync(ids)
        val statusByGallery = readStatusesForGalleriesSync(ids)
        val out = ArrayList<TimestampedGallerySummary>(rawRows.size)
        for (i in rawRows.indices) {
            val row = rawRows[i]
            val tags = tagsByGallery[row.id] ?: TagList()
            val lang = if (!tags.isEmpty()) tags.language() else Language.UNKNOWN
            val meta = galleryMetaById[row.id]
            val pageCount = meta?.first ?: 0
            val searchTitles = GallerySummary.combineSearchTitles(row.title, meta?.second)
            val status = statusByGallery[row.id]
            out.add(
                TimestampedGallerySummary(
                    summary = GallerySummary(
                        id = row.id,
                        mediaId = row.mediaId,
                        title = row.title,
                        thumbnailUrl = row.thumbUrl,
                        pageCount = pageCount,
                        language = lang,
                        tags = tags,
                        statusName = status?.name,
                        statusColorArgb = status?.colorArgb,
                        searchTitles = searchTitles
                    ),
                    timestampMs = row.timeMs
                )
            )
        }
        out
    }

    suspend fun removeHistory(galleryId: Int) = runWrite { d ->
        if (galleryId <= 0) return@runWrite
        d.delete("History", "id = ?", arrayOf(galleryId.toString()))
    }

    suspend fun removeHistoryBatch(galleryIds: Collection<Int>) {
        val chunks = chunkIdsForInClause(galleryIds)
        if (chunks.isEmpty()) return
        runWrite { d ->
            d.beginTransaction()
            try {
                for (chunk in chunks) {
                    val placeholders = buildPlaceholders(chunk.size)
                    val args = Array(chunk.size) { chunk[it].toString() }
                    d.delete("History", "id IN ($placeholders)", args)
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }
    }

    suspend fun clearHistory() = runWrite { d ->
        d.delete("History", null, null)
    }

    suspend fun getResumePage(galleryId: Int): Int = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext -1
        queryLongScalar(db, "SELECT page FROM Resume WHERE id_gallery = ? LIMIT 1", arrayOf(galleryId.toString()), -1L).toInt()
    }

    suspend fun getAllResumePages(): Map<Int, Int> = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT id_gallery, page FROM Resume WHERE page > 0", null).use { c ->
            val out = HashMap<Int, Int>(c.count + 4)
            while (c.moveToNext()) {
                val gid = c.getInt(0)
                val pg = c.getInt(1)
                if (gid > 0 && pg > 0) out[gid] = pg
            }
            out
        }
    }

    suspend fun getCompletedGalleryIdsFromStatusAndResume(): Set<Int> = withContext(Dispatchers.IO) {
        val completed = LinkedHashSet<Int>()
        db.rawQuery(
            "SELECT gallery FROM StatusManga WHERE LOWER(TRIM(name)) = 'completed'",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val gid = c.getInt(0)
                if (gid > 0) completed.add(gid)
            }
        }
        db.rawQuery(
            "SELECT Resume.id_gallery, Resume.page, Gallery.mediaId, Gallery.pages " +
                "FROM Resume INNER JOIN Gallery ON Resume.id_gallery = Gallery.idGallery " +
                "WHERE Resume.page > 0",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val gid = c.getInt(0)
                val resumePage = c.getInt(1)
                if (gid <= 0 || resumePage <= 0 || gid in completed) continue
                val mediaId = c.getInt(2)
                val rawPages = c.getString(3).orEmpty()
                val decoded = GalleryPagesCodec.decodeHeaderOnly(rawPages, mediaId)
                var totalPages = decoded.declaredCount
                if (totalPages <= 0 &&
                    decoded.format == GalleryPagesFormat.FAVORITE_SUMMARY_JSON &&
                    !decoded.summaryJson.isNullOrBlank()
                ) {
                    totalPages = runCatching {
                        JSONObject(decoded.summaryJson).optInt("num_pages", 0)
                    }.getOrDefault(0)
                }
                if (totalPages > 0 && resumePage >= totalPages) {
                    completed.add(gid)
                }
            }
        }
        completed
    }

    suspend fun getTrackedOnlineGalleryTags(): Map<Int, TagList> = withContext(Dispatchers.IO) {
        val trackedIds = LinkedHashSet<Int>()
        db.rawQuery(
            "SELECT id FROM History " +
                "UNION SELECT id_gallery FROM Favorite " +
                "UNION SELECT gallery FROM StatusManga",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val gid = c.getInt(0)
                if (gid > 0) trackedIds.add(gid)
            }
        }
        if (trackedIds.isEmpty()) return@withContext emptyMap()
        val idList = ArrayList(trackedIds)
        val tagsByGallery = HashMap(readTagsForGalleriesSync(idList))
        val missingIds = ArrayList<Int>()
        for (gid in idList) {
            if (tagsByGallery[gid]?.allTags.isNullOrEmpty()) {
                missingIds.add(gid)
            }
        }
        if (missingIds.isNotEmpty()) {
            val tagIdsByGallery = HashMap<Int, List<Int>>()
            val allTagIds = LinkedHashSet<Int>()
            for (chunk in chunkIdsForInClause(missingIds)) {
                val (placeholders, args) = buildBucketedInClause(chunk)
                db.rawQuery(
                    "SELECT idGallery, mediaId, pages FROM Gallery WHERE idGallery IN ($placeholders)",
                    args
                ).use { c ->
                    while (c.moveToNext()) {
                        val gid = c.getInt(0)
                        val mediaId = c.getInt(1)
                        val rawPages = c.getString(2).orEmpty()
                        val decoded = GalleryPagesCodec.decodeHeaderOnly(rawPages, mediaId)
                        if (decoded.format == GalleryPagesFormat.FAVORITE_SUMMARY_JSON &&
                            !decoded.summaryJson.isNullOrBlank()
                        ) {
                            val parsedTagIds = runCatching {
                                val arr = JSONObject(decoded.summaryJson).optJSONArray("tag_ids")
                                if (arr == null) emptyList()
                                else List(arr.length()) { idx -> arr.optInt(idx, 0) }.filter { it > 0 }
                            }.getOrDefault(emptyList())
                            if (parsedTagIds.isNotEmpty()) {
                                tagIdsByGallery[gid] = parsedTagIds
                                allTagIds.addAll(parsedTagIds)
                            }
                        }
                    }
                }
            }
            if (allTagIds.isNotEmpty()) {
                val tagLookup = getTagsByIdsSync(allTagIds)
                for ((gid, tIds) in tagIdsByGallery) {
                    val resolved = tIds.mapNotNull { tagLookup[it] }
                    if (resolved.isNotEmpty()) {
                        tagsByGallery[gid] = TagList.fromFlatList(resolved)
                    }
                }
            }
        }
        val out = LinkedHashMap<Int, TagList>(idList.size)
        for (gid in idList) {
            out[gid] = tagsByGallery[gid] ?: TagList()
        }
        out
    }

    suspend fun getHistoryAndFavoriteCounts(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val hist = queryLongScalar(db, "SELECT COUNT(*) FROM History", null, 0L).toInt()
        val fav = queryLongScalar(db, "SELECT COUNT(*) FROM Favorite", null, 0L).toInt()
        hist to fav
    }

    suspend fun getMostRecentHistoryGalleryId(): Int = withContext(Dispatchers.IO) {
        queryLongScalar(db, "SELECT id FROM History ORDER BY time DESC LIMIT 1", null, -1L).toInt()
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
        d.beginTransaction()
        try {
            upsertStatusInsideTx(d, status, oldName)
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    private fun upsertStatusInsideTx(d: SQLiteDatabase, status: ReadingStatus, oldName: String? = null) {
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
        if (detail.id <= 0) return@runWrite
        if (status == null || status.name == ReadingStatus.DEFAULT_NONE) {
            d.delete("StatusManga", "gallery = ?", arrayOf(detail.id.toString()))
            return@runWrite
        }
        d.beginTransaction()
        try {
            upsertGalleryInsideTx(d, detail)
            upsertStatusInsideTx(d, status)
            val cv = ContentValues(3).apply {
                put("gallery", detail.id)
                put("name", status.name)
                put("time", System.currentTimeMillis())
            }
            d.insertWithOnConflict("StatusManga", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun setGalleryStatusById(galleryId: Int, status: ReadingStatus?) = runWrite { d ->
        if (galleryId <= 0) return@runWrite
        if (status == null || status.name == ReadingStatus.DEFAULT_NONE) {
            d.delete("StatusManga", "gallery = ?", arrayOf(galleryId.toString()))
            return@runWrite
        }
        d.beginTransaction()
        try {
            val stub = ContentValues(6).apply {
                put("idGallery", galleryId)
                put("mediaId", 0)
                put("title_eng", "Gallery #$galleryId")
                put("title_jp", "")
                put("title_pretty", "Gallery #$galleryId")
                put("pages", "")
            }
            d.insertWithOnConflict("Gallery", null, stub, SQLiteDatabase.CONFLICT_IGNORE)
            upsertStatusInsideTx(d, status)
            val cv = ContentValues(3).apply {
                put("gallery", galleryId)
                put("name", status.name)
                put("time", System.currentTimeMillis())
            }
            d.insertWithOnConflict("StatusManga", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun removeGalleryStatusByIds(galleryIds: List<Int>) = runWrite { d ->
        val valid = galleryIds.filter { it > 0 }.distinct()
        if (valid.isEmpty()) return@runWrite
        d.beginTransaction()
        try {
            for (chunk in chunkIdsForInClause(valid)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                d.delete("StatusManga", "gallery IN ($placeholders)", args)
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    suspend fun getGalleriesForStatus(statusName: String, titleType: TitleType): List<GallerySummary> =
        withContext(Dispatchers.IO) {
            val sql = "SELECT Gallery.idGallery, Gallery.mediaId, Gallery.title_eng, Gallery.title_jp, " +
                "Gallery.title_pretty, Gallery.pages, StatusManga.name AS sm_name, Status.color AS sm_color " +
                "FROM StatusManga INNER JOIN Gallery ON StatusManga.gallery = Gallery.idGallery " +
                "LEFT JOIN Status ON Status.name = StatusManga.name " +
                "WHERE StatusManga.name = ? ORDER BY StatusManga.time DESC"
            val rawRows = db.rawQuery(sql, arrayOf(statusName)).use { c ->
                val out = ArrayList<RawSummaryRow>(c.count)
                while (c.moveToNext()) out.add(readRawSummaryRowPositional(c))
                out
            }
            hydrateSummaryRowsBatch(rawRows, titleType)
        }

    suspend fun addPendingDownload(detail: GalleryDetail, rangeStart: Int, rangeEnd: Int) =
        runWrite { d ->
            if (detail.id <= 0) return@runWrite
            d.beginTransaction()
            try {
                upsertGalleryInsideTx(d, detail)
                val cv = ContentValues(3).apply {
                    put("id_gallery", detail.id)
                    put("range_start", rangeStart)
                    put("range_end", rangeEnd)
                }
                d.insertWithOnConflict("Downloads", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }

    suspend fun addPendingDownloadStubsBatch(items: List<Pair<Int, String>>) {
        if (items.isEmpty()) return
        runWrite { d ->
            d.beginTransaction()
            try {
                d.compileStatement(
                    "INSERT OR IGNORE INTO Gallery(idGallery, title_eng, title_jp, title_pretty, " +
                        "favorite_count, mediaId, pages, upload, maxW, maxH, minW, minH) " +
                        "VALUES(?, '', '', ?, 0, 0, '', 0, 0, 0, 0, 0)"
                ).use { galleryStmt ->
                    d.compileStatement(
                        "INSERT OR REPLACE INTO Downloads(id_gallery, range_start, range_end) VALUES(?, -1, -1)"
                    ).use { dlStmt ->
                        for (i in items.indices) {
                            val (id, rawTitle) = items[i]
                            if (id <= 0) continue
                            val safeTitle = rawTitle.ifBlank { "Gallery #$id" }
                            galleryStmt.clearBindings()
                            galleryStmt.bindLong(1, id.toLong())
                            galleryStmt.bindString(2, safeTitle)
                            galleryStmt.executeInsert()

                            dlStmt.clearBindings()
                            dlStmt.bindLong(1, id.toLong())
                            dlStmt.executeInsert()
                        }
                    }
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
        }
    }

    suspend fun removePendingDownload(galleryId: Int) = runWrite { d ->
        d.delete("Downloads", "id_gallery = ?", arrayOf(galleryId.toString()))
    }

    suspend fun isPendingDownload(galleryId: Int): Boolean = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext false
        queryLongScalar(db, "SELECT EXISTS(SELECT 1 FROM Downloads WHERE id_gallery = ?)", arrayOf(galleryId.toString()), 0L) != 0L
    }

    suspend fun getAllPendingDownloads(): List<Triple<GalleryDetail, Int, Int>> = withContext(Dispatchers.IO) {
        class RawPending(
            val id: Int,
            val mediaId: Int,
            val eng: String,
            val jp: String,
            val pretty: String,
            val favCount: Int,
            val rawPages: String,
            val upload: Long,
            val maxW: Int,
            val maxH: Int,
            val minW: Int,
            val minH: Int,
            val rangeStart: Int,
            val rangeEnd: Int
        )
        val sql = "SELECT Gallery.idGallery, Gallery.mediaId, Gallery.title_eng, Gallery.title_jp, " +
            "Gallery.title_pretty, Gallery.favorite_count, Gallery.pages, Gallery.upload, " +
            "Gallery.maxW, Gallery.maxH, Gallery.minW, Gallery.minH, " +
            "Downloads.range_start, Downloads.range_end " +
            "FROM Downloads INNER JOIN Gallery ON Downloads.id_gallery = Gallery.idGallery"
        val raws = db.rawQuery(sql, null).use { c ->
            val out = ArrayList<RawPending>(c.count)
            while (c.moveToNext()) {
                out.add(
                    RawPending(
                        id = c.getInt(0),
                        mediaId = c.getInt(1),
                        eng = c.getString(2).orEmpty(),
                        jp = c.getString(3).orEmpty(),
                        pretty = c.getString(4).orEmpty(),
                        favCount = c.getInt(5),
                        rawPages = c.getString(6).orEmpty(),
                        upload = c.getLong(7),
                        maxW = c.getInt(8),
                        maxH = c.getInt(9),
                        minW = c.getInt(10),
                        minH = c.getInt(11),
                        rangeStart = c.getInt(12),
                        rangeEnd = c.getInt(13)
                    )
                )
            }
            out
        }
        if (raws.isEmpty()) return@withContext emptyList()
        val ids = ArrayList<Int>(raws.size)
        for (r in raws) ids.add(r.id)
        val tagsByGallery = readTagsForGalleriesSync(ids)
        val out = ArrayList<Triple<GalleryDetail, Int, Int>>(raws.size)
        for (r in raws) {
            val decoded = GalleryPagesCodec.decode(r.rawPages, r.mediaId)
            val tags = tagsByGallery[r.id] ?: TagList()
            val detail = GalleryDetail(
                id = r.id,
                mediaId = r.mediaId,
                titlePretty = r.pretty,
                titleEnglish = r.eng,
                titleJapanese = r.jp,
                favoriteCount = r.favCount,
                uploadDateMillis = r.upload,
                pageCount = decoded.declaredCount.coerceAtLeast(decoded.pages.size),
                coverUrl = decoded.coverUrl,
                thumbnailUrl = decoded.thumbnailUrl,
                pages = decoded.pages,
                tags = tags,
                language = tags.language(),
                maxSize = Size(r.maxW, r.maxH),
                minSize = Size(r.minW, r.minH)
            )
            out.add(Triple(detail, r.rangeStart, r.rangeEnd))
        }
        out
    }

    private class RawSummaryRow(
        val id: Int,
        val mediaId: Int,
        val eng: String,
        val jp: String,
        val pretty: String,
        val rawPages: String,
        val statusName: String?,
        val statusColor: Int?
    )

    private fun readRawSummaryRowPositional(c: Cursor): RawSummaryRow {
        return RawSummaryRow(
            id = c.getInt(0),
            mediaId = c.getInt(1),
            eng = c.getString(2).orEmpty(),
            jp = c.getString(3).orEmpty(),
            pretty = c.getString(4).orEmpty(),
            rawPages = c.getString(5).orEmpty(),
            statusName = if (!c.isNull(6)) c.getString(6) else null,
            statusColor = if (!c.isNull(7)) c.getInt(7) else null
        )
    }

    private fun hydrateSummaryRowsBatch(rawRows: List<RawSummaryRow>, preferredTitle: TitleType): List<GallerySummary> {
        if (rawRows.isEmpty()) return emptyList()
        val ids = ArrayList<Int>(rawRows.size)
        for (i in rawRows.indices) {
            val gid = rawRows[i].id
            if (gid > 0) ids.add(gid)
        }
        val tagsByGallery = readTagsForGalleriesSync(ids)

        val headers = ArrayList<DecodedGalleryPages>(rawRows.size)
        val parsedSummaryObjs = arrayOfNulls<JSONObject>(rawRows.size)
        val fallbackTagIdsByRow = arrayOfNulls<IntArray>(rawRows.size)
        val allFallbackTagIds = LinkedHashSet<Int>()

        for (i in rawRows.indices) {
            val row = rawRows[i]
            val decoded = GalleryPagesCodec.decodeHeaderOnly(row.rawPages, row.mediaId)
            headers.add(decoded)
            if (decoded.format == GalleryPagesFormat.FAVORITE_SUMMARY_JSON && !decoded.summaryJson.isNullOrBlank()) {
                val obj = runCatching { JSONObject(decoded.summaryJson) }.getOrNull()
                parsedSummaryObjs[i] = obj
                if (obj != null) {
                    val needsTagLookup = tagsByGallery[row.id]?.isEmpty() != false
                    val tagIdsArr = obj.optJSONArray("tag_ids")
                    if (tagIdsArr != null && tagIdsArr.length() > 0) {
                        val rowIds = IntArray(tagIdsArr.length())
                        var count = 0
                        for (j in 0 until tagIdsArr.length()) {
                            val tid = tagIdsArr.optInt(j, -1)
                            if (tid > 0) {
                                rowIds[count++] = tid
                                if (needsTagLookup) {
                                    allFallbackTagIds.add(tid)
                                }
                            }
                        }
                        if (count > 0) {
                            fallbackTagIdsByRow[i] = if (count == rowIds.size) rowIds else rowIds.copyOf(count)
                        }
                    }
                }
            }
        }

        val resolvedFallbackTags = if (allFallbackTagIds.isNotEmpty()) {
            getTagsByIdsSync(allFallbackTagIds)
        } else {
            emptyMap()
        }

        val out = ArrayList<GallerySummary>(rawRows.size)
        for (i in rawRows.indices) {
            val row = rawRows[i]
            val decoded = headers[i]
            var thumb = decoded.thumbnailUrl.ifBlank { decoded.coverUrl }
            var pageCount = decoded.declaredCount
            var tags = tagsByGallery[row.id] ?: TagList()
            var lang = if (!tags.isEmpty()) tags.language() else Language.UNKNOWN

            val obj = parsedSummaryObjs[i]
            val rowTagIds = fallbackTagIdsByRow[i]
            if (obj != null) {
                pageCount = obj.optInt("num_pages", pageCount)
                val thumbObj = obj.optJSONObject("thumbnail")
                val thumbPath = thumbObj?.optString("path").orEmpty().ifBlank { obj.optString("thumbnail") }
                if (thumbPath.isNotBlank()) {
                    thumb = UrlUtils.resolveV2MediaUrl(thumbPath, isFullPage = false)
                }
                if (tags.isEmpty() && rowTagIds != null) {
                    val found = ArrayList<Tag>(rowTagIds.size)
                    for (tid in rowTagIds) {
                        resolvedFallbackTags[tid]?.let(found::add)
                    }
                    if (found.isNotEmpty()) {
                        tags = TagList.fromFlatList(found)
                        lang = tags.language()
                    }
                    if (lang == Language.UNKNOWN) {
                        for (tid in rowTagIds) {
                            when (tid) {
                                SpecialTagIds.LANGUAGE_ENGLISH -> { lang = Language.ENGLISH; break }
                                SpecialTagIds.LANGUAGE_JAPANESE -> { lang = Language.JAPANESE; break }
                                SpecialTagIds.LANGUAGE_CHINESE -> { lang = Language.CHINESE; break }
                            }
                        }
                    }
                }
            }

            val title = selectSummaryTitle(row.id, row.pretty, row.eng, row.jp, preferredTitle)
            out.add(
                GallerySummary(
                    id = row.id,
                    mediaId = row.mediaId,
                    title = title,
                    thumbnailUrl = thumb,
                    pageCount = pageCount,
                    language = lang,
                    tags = tags,
                    statusName = row.statusName,
                    statusColorArgb = row.statusColor,
                    needsHydration = decoded.needsApiRefresh,
                    searchTitles = GallerySummary.combineSearchTitles(row.pretty, row.eng, row.jp),
                    titlePretty = row.pretty,
                    titleEnglish = row.eng,
                    titleJapanese = row.jp,
                    rawTagIds = rowTagIds?.toSet() ?: emptySet()
                )
            )
        }
        return out
    }

    private fun selectSummaryTitle(
        id: Int,
        pretty: String,
        eng: String,
        jp: String,
        preferredTitle: TitleType
    ): String {
        val first: String
        val second: String
        val third: String
        when (preferredTitle) {
            TitleType.PRETTY -> { first = pretty; second = eng; third = jp }
            TitleType.ENGLISH -> { first = eng; second = pretty; third = jp }
            TitleType.JAPANESE -> { first = jp; second = pretty; third = eng }
        }
        val t1 = first.trim()
        if (t1.length > 2) return t1
        val t2 = second.trim()
        if (t2.length > 2) return t2
        val t3 = third.trim()
        if (t3.length > 2) return t3
        if (t1.isNotEmpty()) return t1
        if (t2.isNotEmpty()) return t2
        if (t3.isNotEmpty()) return t3
        return "Gallery #$id"
    }

    private fun readAllTagRows(c: Cursor): List<Tag> {
        val count = c.count
        if (count <= 0) return emptyList()
        val idCol = c.getColumnIndexOrThrow("idTag")
        val nameCol = c.getColumnIndexOrThrow("name")
        val countCol = c.getColumnIndexOrThrow("count")
        val typeCol = c.getColumnIndexOrThrow("type")
        val statusCol = c.getColumnIndexOrThrow("status")
        val onlineCol = c.getColumnIndexOrThrow("online")
        val out = ArrayList<Tag>(count)
        while (c.moveToNext()) {
            out.add(
                Tag(
                    id = c.getInt(idCol),
                    name = c.getString(nameCol).orEmpty(),
                    count = c.getInt(countCol),
                    type = TagType.fromId(c.getInt(typeCol)),
                    status = TagStatus.fromOrdinal(c.getInt(statusCol)),
                    online = c.getInt(onlineCol) == 1
                )
            )
        }
        return out
    }

    private fun readAllTagRowsPositional(c: Cursor): List<Tag> {
        val out = ArrayList<Tag>(c.count)
        while (c.moveToNext()) {
            out.add(
                Tag(
                    id = c.getInt(0),
                    name = c.getString(1).orEmpty(),
                    count = c.getInt(2),
                    type = TagType.fromId(c.getInt(3)),
                    status = TagStatus.fromOrdinal(c.getInt(4)),
                    online = c.getInt(5) == 1
                )
            )
        }
        return out
    }

    private fun readGalleryDetailPositional(c: Cursor, tags: TagList): GalleryDetail {
        val id = c.getInt(0)
        val mediaId = c.getInt(1)
        val eng = c.getString(2).orEmpty()
        val jp = c.getString(3).orEmpty()
        val pretty = c.getString(4).orEmpty()
        val favCount = c.getInt(5)
        val rawPages = c.getString(6).orEmpty()
        val upload = c.getLong(7)
        val maxW = c.getInt(8)
        val maxH = c.getInt(9)
        val minW = c.getInt(10)
        val minH = c.getInt(11)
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
            tags = tags,
            language = tags.language(),
            maxSize = Size(maxW, maxH),
            minSize = Size(minW, minH)
        )
    }

    private fun readTagsForGallerySync(galleryId: Int): TagList {
        val sql = "SELECT Tags.idTag, Tags.name, Tags.count, Tags.type, Tags.status, Tags.online " +
            "FROM Tags INNER JOIN GalleryTags ON Tags.idTag = GalleryTags.id_tag WHERE GalleryTags.id_gallery = ?"
        return db.rawQuery(sql, arrayOf(galleryId.toString())).use { tc ->
            TagList.fromFlatList(readAllTagRowsPositional(tc))
        }
    }

    private fun getTagsByIdsSync(ids: Collection<Int>): Map<Int, Tag> {
        val chunks = chunkIdsForInClause(ids)
        if (chunks.isEmpty()) return emptyMap()
        val result = HashMap<Int, Tag>(ids.size)
        for (chunk in chunks) {
            val (placeholders, args) = buildBucketedInClause(chunk)
            db.rawQuery(
                "SELECT idTag, name, count, type, status, online FROM Tags WHERE idTag IN ($placeholders)",
                args
            ).use { c ->
                while (c.moveToNext()) {
                    val tagId = c.getInt(0)
                    result[tagId] = Tag(
                        id = tagId,
                        name = c.getString(1).orEmpty(),
                        count = c.getInt(2),
                        type = TagType.fromId(c.getInt(3)),
                        status = TagStatus.fromOrdinal(c.getInt(4)),
                        online = c.getInt(5) == 1
                    )
                }
            }
        }
        return result
    }

    private fun readTagsForGalleriesSync(galleryIds: List<Int>): Map<Int, TagList> {
        if (galleryIds.isEmpty()) return emptyMap()
        val grouped = HashMap<Int, MutableList<Tag>>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val (placeholders, args) = buildBucketedInClause(chunk)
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
        val out = HashMap<Int, TagList>(grouped.size)
        for ((gid, list) in grouped) {
            out[gid] = TagList.fromFlatList(list)
        }
        return out
    }

    private fun readPageCountsAndTitlesForGalleriesSync(galleryIds: List<Int>): Map<Int, Pair<Int?, String>> {
        if (galleryIds.isEmpty()) return emptyMap()
        val out = HashMap<Int, Pair<Int?, String>>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val (placeholders, args) = buildBucketedInClause(chunk)
            db.rawQuery(
                "SELECT idGallery, mediaId, pages, title_pretty, title_eng, title_jp FROM Gallery WHERE idGallery IN ($placeholders)",
                args
            ).use { c ->
                while (c.moveToNext()) {
                    val gid = c.getInt(0)
                    val mediaId = c.getInt(1)
                    val raw = c.getString(2).orEmpty()
                    val decoded = GalleryPagesCodec.decodeHeaderOnly(raw, mediaId)
                    var count = decoded.declaredCount
                    if (count <= 0 &&
                        decoded.format == GalleryPagesFormat.FAVORITE_SUMMARY_JSON &&
                        !decoded.summaryJson.isNullOrBlank()
                    ) {
                        count = runCatching {
                            JSONObject(decoded.summaryJson).optInt("num_pages", 0)
                        }.getOrDefault(0)
                    }
                    val combinedTitles = GallerySummary.combineSearchTitles(
                        c.getString(3),
                        c.getString(4),
                        c.getString(5)
                    )
                    out[gid] = (if (count > 0) count else null) to combinedTitles
                }
            }
        }
        return out
    }

    suspend fun getStatusesForGalleries(galleryIds: List<Int>): Map<Int, ReadingStatus> = withContext(Dispatchers.IO) {
        readStatusesForGalleriesSync(galleryIds)
    }

    private fun readStatusesForGalleriesSync(galleryIds: List<Int>): Map<Int, ReadingStatus> {
        if (galleryIds.isEmpty()) return emptyMap()
        val out = HashMap<Int, ReadingStatus>(galleryIds.size)
        for (chunk in chunkIdsForInClause(galleryIds)) {
            val (placeholders, args) = buildBucketedInClause(chunk)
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

    private fun queryLongScalar(d: SQLiteDatabase, sql: String, args: Array<String>?, defaultValue: Long): Long {
        return try {
            DatabaseUtils.longForQuery(d, sql, args)
        } catch (_: SQLiteDoneException) {
            defaultValue
        }
    }

    private fun buildBucketedInClause(chunk: List<Int>): Pair<String, Array<String>> {
        val rawSize = chunk.size
        var bucketIdx = SQL_IN_BUCKETS.lastIndex
        for (i in SQL_IN_BUCKETS.indices) {
            if (rawSize <= SQL_IN_BUCKETS[i]) {
                bucketIdx = i
                break
            }
        }
        val bucketSize = SQL_IN_BUCKETS[bucketIdx]
        val padStr = chunk[rawSize - 1].toString()
        val args = Array(bucketSize) { idx ->
            if (idx < rawSize) chunk[idx].toString() else padStr
        }
        return SQL_IN_BUCKET_PLACEHOLDERS[bucketIdx] to args
    }

    private fun buildPlaceholders(count: Int): String {
        if (count <= 1) return "?"
        val sb = StringBuilder(count * 2 - 1)
        sb.append('?')
        for (i in 1 until count) {
            sb.append(",?")
        }
        return sb.toString()
    }

    companion object {
        const val SQL_IN_CHUNK_SIZE: Int = 400
        private val SQL_IN_BUCKETS: IntArray = intArrayOf(1, 4, 8, 16, 25, 64, 200, 400)
        private val SQL_IN_BUCKET_PLACEHOLDERS: Array<String> = Array(SQL_IN_BUCKETS.size) { idx ->
            val count = SQL_IN_BUCKETS[idx]
            if (count <= 1) {
                "?"
            } else {
                val sb = StringBuilder(count * 2 - 1)
                sb.append('?')
                for (i in 1 until count) {
                    sb.append(",?")
                }
                sb.toString()
            }
        }
        private const val SQL_NORMALIZED_HISTORY_TIME: String =
            "(CASE WHEN time > 0 AND time < 100000000000 THEN time * 1000 ELSE time END)"

        fun chunkIdsForInClause(
            ids: Collection<Int>,
            chunkSize: Int = SQL_IN_CHUNK_SIZE
        ): List<List<Int>> {
            val safeSize = chunkSize.coerceIn(1, 900)
            val seen = LinkedHashSet<Int>(ids.size)
            for (id in ids) {
                if (id > 0) seen.add(id)
            }
            if (seen.isEmpty()) return emptyList()
            val out = ArrayList<List<Int>>((seen.size + safeSize - 1) / safeSize)
            var bucket = ArrayList<Int>(minOf(safeSize, seen.size))
            for (id in seen) {
                bucket.add(id)
                if (bucket.size == safeSize) {
                    out.add(bucket)
                    bucket = ArrayList(safeSize)
                }
            }
            if (bucket.isNotEmpty()) {
                out.add(bucket)
            }
            return out
        }
    }
}
