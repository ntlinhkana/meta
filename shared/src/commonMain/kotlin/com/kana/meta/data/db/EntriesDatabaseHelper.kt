package com.kana.meta.data.db

import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.util.MetaLog
import com.kana.meta.platform.MetaSqliteDb
import com.kana.meta.platform.MetaSqliteDriver
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import okio.Path

class EntriesDatabaseHelper(
    private val databasePath: Path = PlatformPaths.databasePath
) {
    private val openLock = PlatformLock()
    private var cachedDb: MetaSqliteDb? = null

    val writableDatabase: MetaSqliteDb
        get() = openLock.withLock {
            cachedDb ?: openAndInitialize().also { cachedDb = it }
        }

    fun close() {
        openLock.withLock {
            cachedDb?.close()
            cachedDb = null
        }
    }

    private fun openAndInitialize(): MetaSqliteDb {
        val db = MetaSqliteDriver.open(databasePath)
        val currentVersion = db.querySingleInt("PRAGMA user_version") ?: 0
        when {
            currentVersion == 0 -> {
                db.transaction { tx ->
                    createAllTables(tx)
                    ensureTagIndices(tx)
                    seedDefaultTags(tx)
                    seedDefaultStatuses(tx)
                    tx.exec("PRAGMA user_version = $DATABASE_VERSION")
                }
            }
            currentVersion < DATABASE_VERSION -> {
                db.transaction { tx ->
                    onUpgrade(tx, currentVersion)
                    tx.exec("PRAGMA user_version = $DATABASE_VERSION")
                }
            }
            currentVersion > DATABASE_VERSION -> {
                MetaLog.w("Downgrading Entries.db from $currentVersion to $DATABASE_VERSION")
                db.transaction { tx ->
                    createAllTables(tx)
                    ensureTagIndices(tx)
                    tx.exec("PRAGMA user_version = $DATABASE_VERSION")
                }
            }
            else -> {
                ensureTagIndicesIfMissing(db)
            }
        }
        return db
    }

    private fun onUpgrade(db: MetaSqliteDb, oldVersion: Int) {
        if (oldVersion <= 4) db.exec(CREATE_BOOKMARK)
        if (oldVersion <= 5) {
            runCatching {
                db.exec("ALTER TABLE Gallery ADD COLUMN `maxW` INT NOT NULL DEFAULT 0")
                db.exec("ALTER TABLE Gallery ADD COLUMN `maxH` INT NOT NULL DEFAULT 0")
                db.exec("ALTER TABLE Gallery ADD COLUMN `minW` INT NOT NULL DEFAULT 0")
                db.exec("ALTER TABLE Gallery ADD COLUMN `minH` INT NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion <= 6) db.exec(CREATE_DOWNLOADS)
        if (oldVersion <= 7) db.exec(CREATE_HISTORY)
        if (oldVersion <= 8) db.exec(CREATE_FAVORITE)
        if (oldVersion <= 9) {
            runCatching {
                db.exec("ALTER TABLE Downloads ADD COLUMN `range_start` INT NOT NULL DEFAULT -1")
                db.exec("ALTER TABLE Downloads ADD COLUMN `range_end` INT NOT NULL DEFAULT -1")
            }
        }
        if (oldVersion <= 10) db.exec(CREATE_RESUME)
        if (oldVersion <= 11) {
            runCatching {
                db.exec("ALTER TABLE Favorite ADD COLUMN `time` INT NOT NULL DEFAULT ${PlatformTime.currentTimeMillis()}")
            }
        }
        if (oldVersion <= 12) {
            db.exec(CREATE_STATUS)
            db.exec(CREATE_STATUS_MANGA)
            seedDefaultStatuses(db)
        }
        if (oldVersion <= 14) db.exec(CREATE_FAVORITE_SYNC_BASELINE)
        ensureTagIndices(db)
    }

    fun clearOrphanedGalleries(db: MetaSqliteDb) {
        db.transaction { tx ->
            tx.exec(
                "DELETE FROM Gallery WHERE " +
                    "NOT EXISTS (SELECT 1 FROM Downloads WHERE Downloads.id_gallery = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM Favorite WHERE Favorite.id_gallery = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM StatusManga WHERE StatusManga.gallery = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM History WHERE History.id = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM Resume WHERE Resume.id_gallery = Gallery.idGallery)"
            )
            tx.exec("DELETE FROM GalleryTags WHERE NOT EXISTS (SELECT 1 FROM Gallery WHERE Gallery.idGallery = GalleryTags.id_gallery)")
            tx.exec("DELETE FROM Favorite WHERE NOT EXISTS (SELECT 1 FROM Gallery WHERE Gallery.idGallery = Favorite.id_gallery)")
            tx.exec("DELETE FROM Downloads WHERE NOT EXISTS (SELECT 1 FROM Gallery WHERE Gallery.idGallery = Downloads.id_gallery)")
        }
    }

    private fun createAllTables(db: MetaSqliteDb) {
        db.exec(CREATE_GALLERY)
        db.exec(CREATE_TAGS)
        db.exec(CREATE_GALLERY_TAGS)
        db.exec(CREATE_BOOKMARK)
        db.exec(CREATE_DOWNLOADS)
        db.exec(CREATE_HISTORY)
        db.exec(CREATE_FAVORITE)
        db.exec(CREATE_RESUME)
        db.exec(CREATE_STATUS)
        db.exec(CREATE_STATUS_MANGA)
        db.exec(CREATE_FAVORITE_SYNC_BASELINE)
    }

    private fun ensureTagIndicesIfMissing(db: MetaSqliteDb) {
        val existing = db.querySingleInt(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name IN (" +
                "'idx_tags_type_count_name', 'idx_tags_type_name', 'idx_tags_status', 'idx_tags_online', " +
                "'idx_favorite_time', 'idx_status_manga_name_time', 'idx_history_time')"
        ) ?: 0
        if (existing < 7) {
            ensureTagIndices(db)
        }
    }

    private fun ensureTagIndices(db: MetaSqliteDb) {
        db.exec("CREATE INDEX IF NOT EXISTS idx_tags_type_count_name ON Tags(type, count DESC, name ASC)")
        db.exec("CREATE INDEX IF NOT EXISTS idx_tags_type_name ON Tags(type, name ASC)")
        db.exec("CREATE INDEX IF NOT EXISTS idx_tags_status ON Tags(status)")
        db.exec("CREATE INDEX IF NOT EXISTS idx_tags_online ON Tags(online)")
        db.exec("CREATE INDEX IF NOT EXISTS idx_favorite_time ON Favorite(time DESC, id_gallery)")
        db.exec("CREATE INDEX IF NOT EXISTS idx_status_manga_name_time ON StatusManga(name, time DESC, gallery)")
        db.exec("CREATE INDEX IF NOT EXISTS idx_history_time ON History(time DESC, id)")
    }

    private fun seedDefaultTags(db: MetaSqliteDb) {
        val defaults = listOf(
            Triple(SpecialTagIds.LANGUAGE_ENGLISH, "english", TagType.LANGUAGE),
            Triple(SpecialTagIds.LANGUAGE_JAPANESE, "japanese", TagType.LANGUAGE),
            Triple(SpecialTagIds.LANGUAGE_CHINESE, "chinese", TagType.LANGUAGE),
            Triple(33172, "doujinshi", TagType.CATEGORY),
            Triple(33173, "manga", TagType.CATEGORY),
            Triple(97152, "misc", TagType.CATEGORY),
            Triple(34125, "western", TagType.CATEGORY),
            Triple(34065, "non-h", TagType.CATEGORY),
            Triple(36320, "artistcg", TagType.CATEGORY)
        )
        db.prepareBatch(
            "INSERT OR IGNORE INTO Tags(idTag, name, type, count, status, online) VALUES(?, ?, ?, 0, ?, 0)"
        ) { stmt ->
            for ((id, name, type) in defaults) {
                stmt.execute(listOf(id, name, type.id, TagStatus.DEFAULT.ordinal))
            }
        }
    }

    internal fun seedDefaultStatuses(db: MetaSqliteDb) {
        val statuses = listOf(
            "Reading" to (0x0000FF or 0x7F000000),
            "Completed" to (0x00FF00 or 0x7F000000),
            "On Hold" to (0xFFFF00 or 0x7F000000),
            "Dropped" to (0xFF0000 or 0x7F000000),
            "Plan to read" to (0x888888 or 0x7F000000),
            ReadingStatus.DEFAULT_NONE to (0x000000 or 0x7F000000)
        )
        db.prepareBatch("INSERT OR IGNORE INTO Status(name, color) VALUES(?, ?)") { stmt ->
            for ((name, color) in statuses) {
                stmt.execute(listOf(name, color))
            }
        }
    }

    companion object {
        const val DATABASE_NAME: String = "Entries.db"
        const val DATABASE_VERSION: Int = 15

        val CANONICAL_TABLES: Set<String> = setOf(
            "Gallery",
            "Tags",
            "GalleryTags",
            "Bookmark",
            "Downloads",
            "History",
            "Favorite",
            "FavoriteSyncBaseline",
            "Resume",
            "Status",
            "StatusManga"
        )

        val CANONICAL_TAG_INDICES: Set<String> = setOf(
            "idx_tags_type_count_name",
            "idx_tags_type_name",
            "idx_tags_status",
            "idx_tags_online"
        )

        val CANONICAL_TIMELINE_INDICES: Set<String> = setOf(
            "idx_favorite_time",
            "idx_status_manga_name_time",
            "idx_history_time"
        )

        val CANONICAL_ALL_INDICES: Set<String> = CANONICAL_TAG_INDICES + CANONICAL_TIMELINE_INDICES

        const val CREATE_GALLERY: String =
            "CREATE TABLE IF NOT EXISTS `Gallery` ( " +
                "`idGallery`      INT               NOT NULL PRIMARY KEY , " +
                "`title_eng`      TINYTEXT          NOT NULL, " +
                "`title_jp`       TINYTEXT          NOT NULL, " +
                "`title_pretty`   TINYTEXT          NOT NULL, " +
                "`favorite_count` INT               NOT NULL, " +
                "`mediaId`        INT               NOT NULL, " +
                "`pages`          TEXT              NOT NULL," +
                "`upload`         UNSIGNED BIG INT  NOT NULL," +
                "`maxW`           INT               NOT NULL," +
                "`maxH`           INT               NOT NULL," +
                "`minW`           INT               NOT NULL," +
                "`minH`           INT               NOT NULL" +
                ");"

        const val CREATE_TAGS: String =
            "CREATE TABLE IF NOT EXISTS `Tags` (" +
                " `idTag` INT  NOT NULL PRIMARY KEY," +
                " `name` TEXT NOT NULL , " +
                "`type` TINYINT(1) NOT NULL , " +
                "`count` INT NOT NULL," +
                "`status` TINYINT(1) NOT NULL," +
                "`online` TINYINT(1) NOT NULL DEFAULT 0);"

        const val CREATE_GALLERY_TAGS: String =
            "CREATE TABLE IF NOT EXISTS `GalleryTags` (" +
                "`id_gallery` INT NOT NULL , " +
                "`id_tag` INT NOT NULL ," +
                "PRIMARY KEY (`id_gallery`, `id_tag`), " +
                "FOREIGN KEY(`id_gallery`) REFERENCES `Gallery`(`idGallery`) ON UPDATE CASCADE ON DELETE CASCADE , " +
                "FOREIGN KEY(`id_tag`) REFERENCES `Tags`(`idTag`) ON UPDATE CASCADE ON DELETE RESTRICT );"

        const val CREATE_BOOKMARK: String =
            "CREATE TABLE IF NOT EXISTS `Bookmark`(" +
                "`url` TEXT NOT NULL UNIQUE," +
                "`page` INT NOT NULL," +
                "`type` INT NOT NULL," +
                "`tagId` INT NOT NULL" +
                ");"

        const val CREATE_DOWNLOADS: String =
            "CREATE TABLE IF NOT EXISTS `Downloads` (" +
                "`id_gallery`  INT NOT NULL PRIMARY KEY , " +
                "`range_start` INT NOT NULL," +
                "`range_end`   INT NOT NULL," +
                "FOREIGN KEY(`id_gallery`) REFERENCES `Gallery`(`idGallery`) ON UPDATE CASCADE ON DELETE CASCADE" +
                ");"

        const val CREATE_HISTORY: String =
            "CREATE TABLE IF NOT EXISTS `History`(" +
                "`id` INT NOT NULL PRIMARY KEY," +
                "`mediaId` INT NOT NULL," +
                "`title` TEXT NOT NULL," +
                "`thumbType` TINYINT(1) NOT NULL," +
                "`time` INT NOT NULL" +
                ");"

        const val CREATE_FAVORITE: String =
            "CREATE TABLE IF NOT EXISTS `Favorite` (" +
                "`id_gallery` INT NOT NULL PRIMARY KEY , " +
                "`time` INT NOT NULL," +
                "FOREIGN KEY(`id_gallery`) REFERENCES `Gallery`(`idGallery`) ON UPDATE CASCADE ON DELETE CASCADE);"

        const val CREATE_FAVORITE_SYNC_BASELINE: String =
            "CREATE TABLE IF NOT EXISTS `FavoriteSyncBaseline` (" +
                "`id_gallery` INT NOT NULL PRIMARY KEY);"

        const val CREATE_RESUME: String =
            "CREATE TABLE IF NOT EXISTS `Resume` (" +
                "`id_gallery` INT NOT NULL PRIMARY KEY , " +
                "`page` INT NOT NULL" +
                ");"

        const val CREATE_STATUS: String =
            "CREATE TABLE IF NOT EXISTS `Status` (" +
                "`name` TINYTEXT NOT NULL PRIMARY KEY, " +
                "`color` INT NOT NULL " +
                ");"

        const val CREATE_STATUS_MANGA: String =
            "CREATE TABLE IF NOT EXISTS `StatusManga` (" +
                "`gallery` INT NOT NULL PRIMARY KEY, " +
                "`name` TINYTEXT NOT NULL, " +
                "`time` INT NOT NULL," +
                "FOREIGN KEY(`gallery`) REFERENCES `Gallery`(`idGallery`) ON UPDATE CASCADE ON DELETE CASCADE," +
                "FOREIGN KEY(`name`) REFERENCES `Status`(`name`) ON UPDATE CASCADE ON DELETE CASCADE" +
                ");"
    }
}
