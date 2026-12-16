package com.kana.meta.data.db

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Color
import android.os.Build
import androidx.core.database.sqlite.transaction
import com.kana.meta.R
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.util.MetaLog

class EntriesDatabaseHelper(private val appContext: Context) :
    SQLiteOpenHelper(appContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        createAllTables(db)
        ensureTagIndices(db)
        seedDefaultTags(db)
        seedDefaultStatuses(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion <= 4) db.execSQL(CREATE_BOOKMARK)
        if (oldVersion <= 5) {
            runCatching {
                db.execSQL("ALTER TABLE Gallery ADD COLUMN `maxW` INT NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE Gallery ADD COLUMN `maxH` INT NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE Gallery ADD COLUMN `minW` INT NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE Gallery ADD COLUMN `minH` INT NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion <= 6) db.execSQL(CREATE_DOWNLOADS)
        if (oldVersion <= 7) db.execSQL(CREATE_HISTORY)
        if (oldVersion <= 8) db.execSQL(CREATE_FAVORITE)
        if (oldVersion <= 9) {
            runCatching {
                db.execSQL("ALTER TABLE Downloads ADD COLUMN `range_start` INT NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE Downloads ADD COLUMN `range_end` INT NOT NULL DEFAULT -1")
            }
        }
        if (oldVersion <= 10) db.execSQL(CREATE_RESUME)
        if (oldVersion <= 11) {
            runCatching {
                db.execSQL("ALTER TABLE Favorite ADD COLUMN `time` INT NOT NULL DEFAULT ${System.currentTimeMillis()}")
            }
        }
        if (oldVersion <= 12) {
            db.execSQL(CREATE_STATUS)
            db.execSQL(CREATE_STATUS_MANGA)
            seedDefaultStatuses(db)
        }
        if (oldVersion <= 14) db.execSQL(CREATE_FAVORITE_SYNC_BASELINE)
        ensureTagIndices(db)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        MetaLog.w("Downgrading Entries.db from $oldVersion to $newVersion")
        createAllTables(db)
        ensureTagIndices(db)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.disableWriteAheadLogging() }
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
        }
        runCatching {
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() }
        }
        val isLowRamOr32Bit = runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            (am?.isLowRamDevice == true) || Build.SUPPORTED_64_BIT_ABIS.isEmpty()
        }.getOrDefault(true)
        val cachePragma = if (isLowRamOr32Bit) "PRAGMA cache_size = -4096" else "PRAGMA cache_size = -8192"
        runCatching {
            db.rawQuery(cachePragma, null).use { it.moveToFirst() }
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) {
            ensureTagIndicesIfMissing(db)
        }
    }

    private fun createAllTables(db: SQLiteDatabase) {
        db.execSQL(CREATE_GALLERY)
        db.execSQL(CREATE_TAGS)
        db.execSQL(CREATE_GALLERY_TAGS)
        db.execSQL(CREATE_BOOKMARK)
        db.execSQL(CREATE_DOWNLOADS)
        db.execSQL(CREATE_HISTORY)
        db.execSQL(CREATE_FAVORITE)
        db.execSQL(CREATE_RESUME)
        db.execSQL(CREATE_STATUS)
        db.execSQL(CREATE_STATUS_MANGA)
        db.execSQL(CREATE_FAVORITE_SYNC_BASELINE)
    }

    private fun ensureTagIndicesIfMissing(db: SQLiteDatabase) {
        val existingCount = runCatching {
            db.rawQuery(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name IN (" +
                    "'idx_tags_type_count_name', 'idx_tags_type_name', 'idx_tags_status', 'idx_tags_online', " +
                    "'idx_favorite_time', 'idx_status_manga_name_time', 'idx_history_time')",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        if (existingCount < 7) {
            ensureTagIndices(db)
        }
    }

    private fun ensureTagIndices(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tags_type_count_name ON Tags(type, count DESC, name ASC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tags_type_name ON Tags(type, name ASC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tags_status ON Tags(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tags_online ON Tags(online)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_favorite_time ON Favorite(time DESC, id_gallery)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_status_manga_name_time ON StatusManga(name, time DESC, gallery)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_history_time ON History(time DESC, id)")
    }

    internal fun clearOrphanedGalleries(db: SQLiteDatabase) {
        db.transaction {
            delete(
                "Gallery",
                "NOT EXISTS (SELECT 1 FROM Downloads WHERE Downloads.id_gallery = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM Favorite WHERE Favorite.id_gallery = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM StatusManga WHERE StatusManga.gallery = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM History WHERE History.id = Gallery.idGallery) AND " +
                    "NOT EXISTS (SELECT 1 FROM Resume WHERE Resume.id_gallery = Gallery.idGallery)",
                null
            )
            delete(
                "GalleryTags",
                "NOT EXISTS (SELECT 1 FROM Gallery WHERE Gallery.idGallery = GalleryTags.id_gallery)",
                null
            )
            delete(
                "Favorite",
                "NOT EXISTS (SELECT 1 FROM Gallery WHERE Gallery.idGallery = Favorite.id_gallery)",
                null
            )
            delete(
                "Downloads",
                "NOT EXISTS (SELECT 1 FROM Gallery WHERE Gallery.idGallery = Downloads.id_gallery)",
                null
            )
        }
    }

    private fun seedDefaultTags(db: SQLiteDatabase) {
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
        for ((id, name, type) in defaults) {
            val cv = ContentValues(5).apply {
                put("idTag", id)
                put("name", name)
                put("type", type.id)
                put("count", 0)
                put("status", TagStatus.DEFAULT.ordinal)
            }
            db.insertWithOnConflict("Tags", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    internal fun seedDefaultStatuses(db: SQLiteDatabase) {
        val statuses = listOf(
            appContext.getString(R.string.default_status_1) to (Color.BLUE and 0x00FFFFFF or 0x7F000000),
            appContext.getString(R.string.default_status_2) to (Color.GREEN and 0x00FFFFFF or 0x7F000000),
            appContext.getString(R.string.default_status_3) to (Color.YELLOW and 0x00FFFFFF or 0x7F000000),
            appContext.getString(R.string.default_status_4) to (Color.RED and 0x00FFFFFF or 0x7F000000),
            appContext.getString(R.string.default_status_5) to (Color.GRAY and 0x00FFFFFF or 0x7F000000),
            ReadingStatus.DEFAULT_NONE to (Color.BLACK and 0x00FFFFFF or 0x7F000000)
        )
        for ((name, color) in statuses) {
            val cv = ContentValues(2).apply {
                put("name", name)
                put("color", color)
            }
            db.insertWithOnConflict("Status", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    companion object {
        const val DATABASE_NAME: String = "Entries.db"
        const val DATABASE_VERSION: Int = 15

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
