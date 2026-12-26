package com.kana.meta.data.storage

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteStatement
import android.net.Uri
import android.provider.OpenableColumns
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.ArchiveResumeStore
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.AutoBackupFrequency
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.prefs.RandomHistoryCodec
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.ReaderOverridesStore
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

enum class BackupRestoreMode(val label: String, val subtitle: String) {
    MERGE(
        label = "Merge (Recommended)",
        subtitle = "Keep existing favorites, tags, notes, and reading progress while adding items from backup"
    ),
    REPLACE(
        label = "Replace All",
        subtitle = "Overwrite current database, settings, and notes with the backup (saves a safety snapshot first)"
    )
}

data class LocalBackupEntry(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val modifiedAtMillis: Long,
    val isPreRestoreSnapshot: Boolean
)

data class BackupOperationResult(
    val success: Boolean,
    val message: String,
    val restoredTables: Int = 0,
    val outputFile: File? = null
)

data class BackupEntityCounts(
    val favorites: Int,
    val history: Int,
    val statuses: Int,
    val notesAndBookmarks: Int,
    val insightsDays: Int,
    val tableCount: Int = 0
)

data class BackupDiffPreview(
    val zipFile: File,
    val displayName: String,
    val sizeBytes: Long,
    val deleteStagedOnClose: Boolean,
    val backupCounts: BackupEntityCounts,
    val deviceCounts: BackupEntityCounts
)

class BackupManager(
    private val appContext: Context,
    private val database: MetaDatabase,
    private val settingsStore: SettingsStore,
    private val searchHistoryStore: SearchHistoryStore,
    private val storageTree: StorageTree? = null,
    private val onEnsureDefaultStatuses: ((SQLiteDatabase) -> Unit)? = null,
    private val onAfterRestoreExtensions: ((savePathChanged: Boolean) -> Unit)? = null,
    private val onBeforeWriteExtensions: (() -> Unit)? = null
) {
    private val exportedTables = listOf(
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
    private val replaceClearOrder = listOf(
        "StatusManga",
        "Favorite",
        "FavoriteSyncBaseline",
        "Downloads",
        "GalleryTags",
        "History",
        "Resume",
        "Bookmark",
        "Status",
        "Gallery",
        "Tags"
    )
    private val exportedTableSet = exportedTables.toHashSet()

    private val extensionFileNames = listOf(
        GalleryNotesAndBookmarksStore.FILE_NAME,
        ReadingAnalyticsStore.FILE_NAME,
        ArchiveResumeStore.FILE_NAME,
        RandomHistoryStore.FILE_NAME,
        ReaderOverridesStore.FILE_NAME
    )

    fun resolveBackupDirectory(): File {
        val preferred = storageTree?.let { tree ->
            runCatching {
                tree.ensureDirectories()
                tree.backupFolder
            }.getOrNull()
        }
        if (preferred != null && (preferred.isDirectory || preferred.mkdirs()) && preferred.canWrite()) {
            return preferred
        }
        val fallback = File(appContext.filesDir, "backups")
        fallback.mkdirs()
        return fallback
    }

    fun listLocalBackups(): List<LocalBackupEntry> {
        val seen = LinkedHashSet<String>()
        val candidates = ArrayList<LocalBackupEntry>()
        val dirs = buildList {
            storageTree?.let { add(it.backupFolder) }
            add(File(appContext.filesDir, "backups"))
        }
        for (dir in dirs) {
            val files = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (f in files) {
                if (!f.isFile || !f.name.endsWith(".zip", ignoreCase = true) || f.length() <= 32L) continue
                val key = runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
                if (!seen.add(key)) continue
                candidates.add(
                    LocalBackupEntry(
                        file = f,
                        name = f.name,
                        sizeBytes = f.length(),
                        modifiedAtMillis = f.lastModified(),
                        isPreRestoreSnapshot = f.name.startsWith(PRE_RESTORE_PREFIX)
                    )
                )
            }
        }
        return candidates.sortedByDescending { it.modifiedAtMillis }
    }

    suspend fun exportToUri(targetUri: Uri): BackupOperationResult = withContext(Dispatchers.IO) {
        val stagingFile = File(appContext.cacheDir, "meta_backup_stage_${System.currentTimeMillis()}.zip")
        try {
            writeAndValidateBackupZip(stagingFile)
            val out = appContext.contentResolver.openOutputStream(targetUri)
                ?: return@withContext BackupOperationResult(false, "Unable to open destination file")
            BufferedInputStream(FileInputStream(stagingFile), STREAM_BUFFER_BYTES).use { input ->
                BufferedOutputStream(out, STREAM_BUFFER_BYTES).use { dest ->
                    input.copyTo(dest, STREAM_BUFFER_BYTES)
                    dest.flush()
                }
            }
            BackupOperationResult(
                success = true,
                message = "Verified backup exported (${exportedTables.size} tables + Meta extensions)",
                restoredTables = exportedTables.size
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.e("Backup export failed", t)
            BackupOperationResult(false, t.message ?: "Backup export failed")
        } finally {
            runCatching { stagingFile.delete() }
        }
    }

    suspend fun exportAutoBackupNow(isPreRestoreSnapshot: Boolean = false): BackupOperationResult =
        withContext(Dispatchers.IO) {
            val backupDir = resolveBackupDirectory()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val prefix = if (isPreRestoreSnapshot) PRE_RESTORE_PREFIX else AUTO_BACKUP_PREFIX
            val finalFile = File(backupDir, "${prefix}${stamp}.zip")
            val stageParent = if (backupDir.isDirectory && backupDir.canWrite()) backupDir else appContext.cacheDir
            val stagingFile = File(stageParent, ".${prefix}${stamp}_${System.currentTimeMillis()}.tmp")
            try {
                writeAndValidateBackupZip(stagingFile)
                if (!stagingFile.renameTo(finalFile)) {
                    if (finalFile.exists()) finalFile.delete()
                    if (!stagingFile.renameTo(finalFile)) {
                        try {
                            stagingFile.copyTo(finalFile, overwrite = true)
                        } catch (ioe: IOException) {
                            runCatching { finalFile.delete() }
                            throw ioe
                        }
                        stagingFile.delete()
                    }
                }
                if (!validateBackupZipFile(finalFile)) {
                    runCatching { finalFile.delete() }
                    return@withContext BackupOperationResult(false, "Backup verification failed after write")
                }
                pruneRollingBackups(
                    dir = backupDir,
                    prefix = prefix,
                    maxKeep = if (isPreRestoreSnapshot) MAX_PRE_RESTORE_SNAPSHOTS else MAX_AUTO_BACKUPS
                )
                if (!isPreRestoreSnapshot) {
                    settingsStore.setLastAutoBackupMillis(System.currentTimeMillis())
                }
                BackupOperationResult(
                    success = true,
                    message = "Saved ${finalFile.name}",
                    restoredTables = exportedTables.size,
                    outputFile = finalFile
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MetaLog.e("Auto-backup export failed", t)
                BackupOperationResult(false, t.message ?: "Auto-backup failed")
            } finally {
                if (stagingFile.exists()) runCatching { stagingFile.delete() }
            }
        }

    suspend fun inspectFromUri(sourceUri: Uri): Result<BackupDiffPreview> = withContext(Dispatchers.IO) {
        val stagedImport = File(appContext.cacheDir, "meta_import_preview_${System.currentTimeMillis()}.zip")
        try {
            val resolvedName = resolveUriDisplayName(sourceUri) ?: "Selected Backup.zip"
            val input = appContext.contentResolver.openInputStream(sourceUri)
                ?: return@withContext Result.failure(IOException("Unable to open selected backup file"))
            BufferedInputStream(input, STREAM_BUFFER_BYTES).use { src ->
                BufferedOutputStream(FileOutputStream(stagedImport), STREAM_BUFFER_BYTES).use { dst ->
                    src.copyTo(dst, STREAM_BUFFER_BYTES)
                    dst.flush()
                }
            }
            val inspected = inspectZipFileInternal(
                zipFile = stagedImport,
                displayName = resolvedName,
                deleteStagedOnClose = true
            )
            if (inspected.isFailure) {
                try {
                    stagedImport.delete()
                } catch (_: SecurityException) {
                }
            }
            inspected
        } catch (ce: CancellationException) {
            try {
                stagedImport.delete()
            } catch (_: SecurityException) {
            }
            throw ce
        } catch (se: SecurityException) {
            try {
                stagedImport.delete()
            } catch (_: SecurityException) {
            }
            Result.failure(IOException("Permission denied reading selected backup file", se))
        } catch (fnf: FileNotFoundException) {
            try {
                stagedImport.delete()
            } catch (_: SecurityException) {
            }
            Result.failure(IOException("Selected backup file no longer exists", fnf))
        } catch (t: Throwable) {
            try {
                stagedImport.delete()
            } catch (_: SecurityException) {
            }
            MetaLog.e("Backup preview failed", t)
            Result.failure(IOException(mapBackupReadError(t), t))
        }
    }

    suspend fun inspectFromFile(sourceFile: File): Result<BackupDiffPreview> = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.isFile || !sourceFile.canRead() || sourceFile.length() <= 32L) {
                return@withContext Result.failure(IOException("Backup file is missing, empty, or unreadable"))
            }
            inspectZipFileInternal(
                zipFile = sourceFile,
                displayName = sourceFile.name,
                deleteStagedOnClose = false
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.e("Local backup preview failed", t)
            Result.failure(IOException(mapBackupReadError(t), t))
        }
    }

    suspend fun inspectLegacyNclientStageDir(stageDir: File): Result<BackupDiffPreview> = withContext(Dispatchers.IO) {
        val dbFile = File(stageDir, "Entries.db")
        if (!dbFile.isFile || dbFile.length() <= 100L) {
            runCatching { stageDir.deleteRecursively() }
            return@withContext Result.failure(IOException("Legacy NClientV3 Entries.db not found"))
        }
        val stagedZip = File(appContext.cacheDir, "meta_legacy_nclient_${System.currentTimeMillis()}.zip")
        val tempDbJson = File(appContext.cacheDir, "meta_legacy_db_${System.currentTimeMillis()}.json")
        try {
            val legacyDb = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            )
            try {
                writeSqliteDatabaseToJson(legacyDb, tempDbJson)
            } finally {
                runCatching { legacyDb.close() }
            }
            ZipOutputStream(BufferedOutputStream(FileOutputStream(stagedZip), STREAM_BUFFER_BYTES)).use { zos ->
                zos.putNextEntry(ZipEntry("Database.json"))
                BufferedInputStream(FileInputStream(tempDbJson), STREAM_BUFFER_BYTES).use { input ->
                    input.copyTo(zos, STREAM_BUFFER_BYTES)
                }
                zos.closeEntry()
                val settingsXml = File(stageDir, "Settings.xml")
                if (settingsXml.isFile) {
                    writeZipJsonEntry(zos, "Settings.json", parseSharedPrefsXmlToJson(settingsXml))
                }
                val scrapedXml = File(stageDir, "ScrapedTags.xml")
                if (scrapedXml.isFile) {
                    writeZipJsonEntry(zos, "ScrapedTags.json", parseSharedPrefsXmlToJson(scrapedXml))
                }
            }
            if (!validateBackupZipFile(stagedZip)) {
                runCatching { stagedZip.delete() }
                return@withContext Result.failure(IOException("Legacy NClientV3 export failed validation"))
            }
            val inspectResult = inspectZipFileInternal(
                zipFile = stagedZip,
                displayName = "NClientV3_Direct_Migration.zip",
                deleteStagedOnClose = true
            )
            if (inspectResult.isFailure) {
                runCatching { stagedZip.delete() }
            }
            inspectResult
        } catch (ce: CancellationException) {
            runCatching { stagedZip.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { stagedZip.delete() }
            Result.failure(IOException(mapBackupReadError(t), t))
        } finally {
            runCatching { tempDbJson.delete() }
            runCatching { stageDir.deleteRecursively() }
        }
    }

    private fun writeSqliteDatabaseToJson(db: SQLiteDatabase, destFile: File) {
        val existingTables = HashSet<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
            while (c.moveToNext()) {
                existingTables.add(c.getString(0))
            }
        }
        BufferedWriter(
            OutputStreamWriter(
                BufferedOutputStream(FileOutputStream(destFile), STREAM_BUFFER_BYTES),
                StandardCharsets.UTF_8
            ),
            STREAM_BUFFER_BYTES
        ).use { writer ->
            val jsonWriter = JsonWriter(writer)
            jsonWriter.beginObject()
            for (table in exportedTables) {
                if (table !in existingTables) continue
                jsonWriter.name(table)
                jsonWriter.beginArray()
                db.rawQuery("SELECT * FROM `$table`", null).use { c ->
                    val cols = c.columnNames
                    val colCount = cols.size
                    while (c.moveToNext()) {
                        jsonWriter.beginObject()
                        for (i in 0 until colCount) {
                            jsonWriter.name(cols[i])
                            when (c.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> jsonWriter.nullValue()
                                Cursor.FIELD_TYPE_INTEGER -> jsonWriter.value(c.getLong(i))
                                Cursor.FIELD_TYPE_FLOAT -> jsonWriter.value(c.getDouble(i))
                                Cursor.FIELD_TYPE_STRING -> jsonWriter.value(c.getString(i))
                                Cursor.FIELD_TYPE_BLOB -> jsonWriter.value(
                                    android.util.Base64.encodeToString(c.getBlob(i), android.util.Base64.NO_WRAP)
                                )
                                else -> jsonWriter.nullValue()
                            }
                        }
                        jsonWriter.endObject()
                    }
                }
                jsonWriter.endArray()
            }
            jsonWriter.endObject()
            jsonWriter.flush()
        }
    }

    private fun parseSharedPrefsXmlToJson(xmlFile: File): JSONObject {
        val root = JSONObject()
        try {
            val parser = android.util.Xml.newPullParser()
            BufferedInputStream(FileInputStream(xmlFile), 16384).use { input ->
                parser.setInput(input, "UTF-8")
                var event = parser.eventType
                while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        val tag = parser.name
                        val key = parser.getAttributeValue(null, "name")
                        if (!key.isNullOrEmpty() &&
                            key !in IMPORT_DENYLIST_PREF_KEYS &&
                            !com.kana.meta.data.root.RootCommandPolicy.isDenylistedBackupPrefKey(key)
                        ) {
                            when (tag) {
                                "boolean" -> {
                                    val v = parser.getAttributeValue(null, "value") == "true"
                                    root.put(key, JSONObject().put("type", "boolean").put("value", v))
                                }
                                "int" -> {
                                    val v = parser.getAttributeValue(null, "value")?.toIntOrNull()
                                    if (v != null) root.put(key, JSONObject().put("type", "int").put("value", v))
                                }
                                "long" -> {
                                    val v = parser.getAttributeValue(null, "value")?.toLongOrNull()
                                    if (v != null) root.put(key, JSONObject().put("type", "long").put("value", v))
                                }
                                "float" -> {
                                    val v = parser.getAttributeValue(null, "value")?.toDoubleOrNull()
                                    if (v != null) root.put(key, JSONObject().put("type", "float").put("value", v))
                                }
                                "string" -> {
                                    val v = parser.nextText()
                                    root.put(key, JSONObject().put("type", "string").put("value", v))
                                }
                                "set" -> {
                                    val arr = JSONArray()
                                    var inner = parser.next()
                                    while (!(inner == org.xmlpull.v1.XmlPullParser.END_TAG && parser.name == "set") &&
                                        inner != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                                    ) {
                                        if (inner == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "string") {
                                            arr.put(parser.nextText())
                                        }
                                        inner = parser.next()
                                    }
                                    root.put(key, JSONObject().put("type", "set").put("value", arr))
                                }
                            }
                        }
                    }
                    event = parser.next()
                }
            }
        } catch (_: Throwable) {
        }
        return root
    }

    fun discardPreview(preview: BackupDiffPreview?) {
        if (preview?.deleteStagedOnClose == true) {
            try {
                preview.zipFile.delete()
            } catch (_: SecurityException) {
            }
        }
    }

    suspend fun executeConfirmedRestore(
        preview: BackupDiffPreview,
        mode: BackupRestoreMode
    ): BackupOperationResult = withContext(Dispatchers.IO) {
        try {
            if (!preview.zipFile.isFile || !preview.zipFile.canRead()) {
                return@withContext BackupOperationResult(false, "Staged backup file is no longer available")
            }
            val createSafety = !preview.zipFile.name.startsWith(PRE_RESTORE_PREFIX)
            importValidatedZipFile(preview.zipFile, mode, createPreRestoreSnapshot = createSafety)
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SQLiteException) {
            MetaLog.e("Database error during backup restore", se)
            BackupOperationResult(false, "Database write error during restore — existing data preserved")
        } catch (t: Throwable) {
            MetaLog.e("Confirmed backup restore failed", t)
            BackupOperationResult(false, mapBackupReadError(t))
        } finally {
            if (preview.deleteStagedOnClose) {
                try {
                    preview.zipFile.delete()
                } catch (_: SecurityException) {
                }
            }
        }
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        } catch (_: Throwable) {
            null
        } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun mapBackupReadError(error: Throwable): String {
        return when (error) {
            is ZipException -> "Corrupted or invalid ZIP archive — restore canceled with zero changes"
            is EOFException -> "Truncated backup ZIP archive — restore canceled with zero changes"
            is SecurityException -> "Storage permission denied while reading backup archive"
            else -> error.message?.takeIf { it.isNotBlank() }
                ?: "Invalid or corrupted backup ZIP — restore canceled with zero changes"
        }
    }

    private suspend fun inspectZipFileInternal(
        zipFile: File,
        displayName: String,
        deleteStagedOnClose: Boolean
    ): Result<BackupDiffPreview> {
        if (!zipFile.isFile || zipFile.length() <= 32L) {
            return Result.failure(IOException("Backup ZIP is empty or unreadable"))
        }
        var favCount = 0
        var histCount = 0
        var statusCount = 0
        var notesCount = 0
        var insightsDays = 0
        var tableCount = 0

        try {
            ZipFile(zipFile).use { zf ->
                val dbEntry = zf.getEntry("Database.json")
                    ?: return Result.failure(IOException("Not a valid Meta / NClientV3 backup (missing Database.json)"))
                if (dbEntry.size == 0L) {
                    return Result.failure(IOException("Corrupted backup ZIP (Database.json is empty)"))
                }
                zf.getInputStream(dbEntry).use { raw ->
                    val reader = JsonReader(
                        BufferedReader(InputStreamReader(raw, StandardCharsets.UTF_8), STREAM_BUFFER_BYTES)
                    )
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        if (key in exportedTableSet && reader.peek() == JsonToken.BEGIN_ARRAY) {
                            tableCount++
                            when (key) {
                                "Favorite" -> favCount = countJsonArrayElements(reader)
                                "History" -> histCount = countJsonArrayElements(reader)
                                "StatusManga" -> statusCount = countJsonArrayElements(reader)
                                else -> reader.skipValue()
                            }
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
                val extEntry = zf.getEntry(EXTENSIONS_ENTRY_NAME)
                if (extEntry != null && extEntry.size <= MAX_JSON_ENTRY_BYTES) {
                    zf.getInputStream(extEntry).use { extIn ->
                        val extBytes = readStreamBounded(extIn, MAX_JSON_ENTRY_BYTES)
                        if (extBytes != null && extBytes.size >= 2) {
                            val extText = extBytes.toString(StandardCharsets.UTF_8)
                            val filesObj = JSONObject(extText).optJSONObject("files")
                            if (filesObj != null) {
                                notesCount = parseJsonPayloadArrayLength(
                                    filesObj.opt(GalleryNotesAndBookmarksStore.FILE_NAME),
                                    "items"
                                )
                                insightsDays = parseJsonPayloadArrayLength(
                                    filesObj.opt(ReadingAnalyticsStore.FILE_NAME),
                                    "days"
                                )
                            }
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return Result.failure(IOException(mapBackupReadError(t), t))
        }

        if (tableCount <= 0) {
            return Result.failure(IOException("Backup ZIP contains no recognizable database tables"))
        }

        val currentCounts = readCurrentDeviceEntityCounts()
        return Result.success(
            BackupDiffPreview(
                zipFile = zipFile,
                displayName = displayName,
                sizeBytes = zipFile.length(),
                deleteStagedOnClose = deleteStagedOnClose,
                backupCounts = BackupEntityCounts(
                    favorites = favCount,
                    history = histCount,
                    statuses = statusCount,
                    notesAndBookmarks = notesCount,
                    insightsDays = insightsDays,
                    tableCount = tableCount
                ),
                deviceCounts = currentCounts
            )
        )
    }

    private fun countJsonArrayElements(reader: JsonReader): Int {
        var total = 0
        reader.beginArray()
        while (reader.hasNext()) {
            reader.skipValue()
            total++
        }
        reader.endArray()
        return total
    }

    private fun parseJsonPayloadArrayLength(rawPayload: Any?, arrayKey: String): Int {
        if (rawPayload == null) return 0
        return try {
            val obj = when (rawPayload) {
                is JSONObject -> rawPayload
                is String -> if (rawPayload.isNotBlank()) JSONObject(rawPayload) else null
                else -> null
            } ?: return 0
            obj.optJSONArray(arrayKey)?.length() ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private suspend fun readCurrentDeviceEntityCounts(): BackupEntityCounts {
        val curFav = try {
            database.getRawFavoriteTableCount()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            0
        }
        val curHist = try {
            database.getHistoryCount()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            0
        }
        val curStatuses = try {
            database.getAssignedStatusMangaCount()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            0
        }
        val notesFile = File(appContext.filesDir, GalleryNotesAndBookmarksStore.FILE_NAME)
        val curNotes = if (notesFile.isFile && notesFile.length() in 2L..(8L * 1024L * 1024L)) {
            try {
                JSONObject(notesFile.readText(StandardCharsets.UTF_8)).optJSONArray("items")?.length() ?: 0
            } catch (_: Exception) {
                0
            }
        } else {
            0
        }
        val analyticsFile = File(appContext.filesDir, ReadingAnalyticsStore.FILE_NAME)
        val curDays = if (analyticsFile.isFile && analyticsFile.length() in 2L..(8L * 1024L * 1024L)) {
            try {
                JSONObject(analyticsFile.readText(StandardCharsets.UTF_8)).optJSONArray("days")?.length() ?: 0
            } catch (_: Exception) {
                0
            }
        } else {
            0
        }
        return BackupEntityCounts(
            favorites = curFav,
            history = curHist,
            statuses = curStatuses,
            notesAndBookmarks = curNotes,
            insightsDays = curDays,
            tableCount = exportedTables.size
        )
    }

    suspend fun importFromUri(
        sourceUri: Uri,
        mode: BackupRestoreMode = BackupRestoreMode.MERGE
    ): BackupOperationResult = withContext(Dispatchers.IO) {
        val stagedImport = File(appContext.cacheDir, "meta_import_stage_${System.currentTimeMillis()}.zip")
        try {
            val input = appContext.contentResolver.openInputStream(sourceUri)
                ?: return@withContext BackupOperationResult(false, "Unable to open selected backup file")
            BufferedInputStream(input, STREAM_BUFFER_BYTES).use { src ->
                BufferedOutputStream(FileOutputStream(stagedImport), STREAM_BUFFER_BYTES).use { dst ->
                    src.copyTo(dst, STREAM_BUFFER_BYTES)
                    dst.flush()
                }
            }
            importValidatedZipFile(stagedImport, mode, createPreRestoreSnapshot = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.e("Backup import failed", t)
            BackupOperationResult(false, t.message ?: "Backup restore failed")
        } finally {
            runCatching { stagedImport.delete() }
        }
    }

    suspend fun importFromFile(
        sourceFile: File,
        mode: BackupRestoreMode = BackupRestoreMode.MERGE
    ): BackupOperationResult = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.isFile || !sourceFile.canRead()) {
                return@withContext BackupOperationResult(false, "Backup file is missing or unreadable")
            }
            val createSafety = !sourceFile.name.startsWith(PRE_RESTORE_PREFIX)
            importValidatedZipFile(sourceFile, mode, createPreRestoreSnapshot = createSafety)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.e("Local backup import failed", t)
            BackupOperationResult(false, t.message ?: "Local backup restore failed")
        }
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 64L * 1024L).toInt().coerceAtLeast(1024))
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            if (r == 0) continue
            total += r
            if (total > maxBytes) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private suspend fun importValidatedZipFile(
        zipFile: File,
        mode: BackupRestoreMode,
        createPreRestoreSnapshot: Boolean
    ): BackupOperationResult {
        if (!validateBackupZipFile(zipFile)) {
            return BackupOperationResult(
                success = false,
                message = "Invalid or corrupted backup ZIP (missing valid Database.json)"
            )
        }

        var settingsJson: JSONObject? = null
        var scrapedJson: JSONObject? = null
        var extensionsJson: JSONObject? = null
        try {
            ZipFile(zipFile).use { zf ->
                zf.getEntry("Settings.json")?.let { e ->
                    val raw = zf.getInputStream(e).use { readStreamBounded(it, MAX_JSON_ENTRY_BYTES) }
                        ?: throw IOException("Settings.json exceeds maximum backup size")
                    settingsJson = JSONObject(raw.toString(StandardCharsets.UTF_8))
                }
                zf.getEntry("ScrapedTags.json")?.let { e ->
                    val raw = zf.getInputStream(e).use { readStreamBounded(it, MAX_JSON_ENTRY_BYTES) }
                        ?: throw IOException("ScrapedTags.json exceeds maximum backup size")
                    scrapedJson = JSONObject(raw.toString(StandardCharsets.UTF_8))
                }
                zf.getEntry(EXTENSIONS_ENTRY_NAME)?.let { e ->
                    val raw = zf.getInputStream(e).use { readStreamBounded(it, MAX_JSON_ENTRY_BYTES) }
                        ?: throw IOException("$EXTENSIONS_ENTRY_NAME exceeds maximum backup size")
                    extensionsJson = JSONObject(raw.toString(StandardCharsets.UTF_8))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return BackupOperationResult(
                success = false,
                message = "Backup validation failed before restore: ${mapBackupReadError(t)}"
            )
        }

        if (createPreRestoreSnapshot) {
            val safetyResult = try {
                exportAutoBackupNow(isPreRestoreSnapshot = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                BackupOperationResult(false, t.message ?: "Safety snapshot failed")
            }
            if (!safetyResult.success && mode == BackupRestoreMode.REPLACE) {
                return BackupOperationResult(
                    success = false,
                    message = "Pre-restore safety snapshot failed (${safetyResult.message}) — Replace All aborted with zero changes"
                )
            }
        }

        val oldSavePath = settingsStore.current.savePath
        var tableCount = 0
        ZipFile(zipFile).use { zf ->
            val dbEntry = zf.getEntry("Database.json")
                ?: return BackupOperationResult(false, "Backup ZIP is missing Database.json")
            zf.getInputStream(dbEntry).use { raw ->
                tableCount = database.runWrite { d ->
                    importDatabaseJsonStream(d, raw, mode)
                }
            }
        }

        settingsJson?.let {
            importPrefsJson(settingsStore.prefs, it, merge = mode == BackupRestoreMode.MERGE)
            settingsStore.refresh()
        }
        scrapedJson?.let {
            importPrefsJson(searchHistoryStore.scrapedTagsPrefs(), it, merge = mode == BackupRestoreMode.MERGE)
        }
        try {
            onBeforeWriteExtensions?.invoke()
            importMetaExtensionsJson(extensionsJson, mode)
        } finally {
            val savePathChanged = settingsStore.current.savePath != oldSavePath
            onAfterRestoreExtensions?.invoke(savePathChanged)
        }

        val modeWord = if (mode == BackupRestoreMode.MERGE) "Merged" else "Restored"
        return BackupOperationResult(
            success = true,
            message = "$modeWord backup successfully ($tableCount tables)",
            restoredTables = tableCount
        )
    }

    private suspend fun writeAndValidateBackupZip(targetFile: File) {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetFile), STREAM_BUFFER_BYTES)).use { zos ->
            streamDatabaseJsonToZip(zos)
            writeZipJsonEntry(zos, "Settings.json", exportPrefsJson(settingsStore.prefs))
            writeZipJsonEntry(zos, "ScrapedTags.json", exportPrefsJson(searchHistoryStore.scrapedTagsPrefs()))
            writeZipJsonEntry(zos, EXTENSIONS_ENTRY_NAME, exportMetaExtensionsJson())
        }
        if (!validateBackupZipFile(targetFile)) {
            throw java.io.IOException("Backup ZIP failed post-write integrity validation")
        }
    }

    fun validateBackupZipFile(file: File): Boolean {
        if (!file.isFile || file.length() <= 32L) return false
        return try {
            ZipFile(file).use { zf ->
                val dbEntry = zf.getEntry("Database.json") ?: return@use false
                if (dbEntry.size == 0L) return@use false
                zf.getInputStream(dbEntry).use { raw ->
                    val reader = JsonReader(BufferedReader(InputStreamReader(raw, StandardCharsets.UTF_8), 8192))
                    reader.beginObject()
                    var hasKnownTable = false
                    while (reader.hasNext()) {
                        val name = reader.nextName()
                        if (name in exportedTableSet && reader.peek() == JsonToken.BEGIN_ARRAY) {
                            hasKnownTable = true
                            break
                        }
                        reader.skipValue()
                    }
                    hasKnownTable
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun pruneRollingBackups(dir: File, prefix: String, maxKeep: Int) {
        val matching = runCatching { dir.listFiles() }.getOrNull()
            ?.filter { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(".zip", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        if (matching.size <= maxKeep) return
        for (i in maxKeep until matching.size) {
            runCatching { matching[i].delete() }
        }
    }

    private fun exportMetaExtensionsJson(): JSONObject {
        val root = JSONObject()
        root.put("schema", 1)
        val filesObj = JSONObject()
        for (fileName in extensionFileNames) {
            val f = File(appContext.filesDir, fileName)
            if (f.isFile && f.length() in 2L..(8L * 1024L * 1024L)) {
                runCatching {
                    filesObj.put(fileName, JSONObject(f.readText(StandardCharsets.UTF_8)))
                }.onFailure {
                    runCatching {
                        filesObj.put(fileName, f.readText(StandardCharsets.UTF_8))
                    }
                }
            }
        }
        root.put("files", filesObj)
        return root
    }

    private fun importMetaExtensionsJson(root: JSONObject?, mode: BackupRestoreMode) {
        val filesObj = root?.optJSONObject("files")
        if (filesObj == null) {
            if (mode == BackupRestoreMode.REPLACE) {
                for (fileName in extensionFileNames) {
                    val targetFile = File(appContext.filesDir, fileName)
                    if (targetFile.exists()) {
                        runCatching { targetFile.delete() }
                    }
                }
            }
            return
        }
        for (fileName in extensionFileNames) {
            val targetFile = File(appContext.filesDir, fileName)
            if (!filesObj.has(fileName) || filesObj.isNull(fileName)) {
                if (mode == BackupRestoreMode.REPLACE && targetFile.exists()) {
                    runCatching { targetFile.delete() }
                }
                continue
            }
            val incomingRaw = when (val v = filesObj.opt(fileName)) {
                is JSONObject -> v.toString()
                is JSONArray -> v.toString()
                is String -> v
                else -> null
            }
            if (incomingRaw.isNullOrBlank()) {
                if (mode == BackupRestoreMode.REPLACE && targetFile.exists()) {
                    runCatching { targetFile.delete() }
                }
                continue
            }

            if (mode == BackupRestoreMode.REPLACE || !targetFile.isFile || targetFile.length() <= 2L) {
                writeTextAtomically(targetFile, incomingRaw)
            } else {
                val mergedText = mergeExtensionJsonPayload(fileName, targetFile, incomingRaw)
                writeTextAtomically(targetFile, mergedText)
            }
        }
    }

    private fun mergeExtensionJsonPayload(fileName: String, existingFile: File, incomingRaw: String): String {
        val existingRaw = runCatching { existingFile.readText(StandardCharsets.UTF_8) }.getOrNull()
            ?: return incomingRaw
        return try {
            when (fileName) {
                ArchiveResumeStore.FILE_NAME -> {
                    val curArr = JSONObject(existingRaw).optJSONArray("items") ?: JSONArray()
                    val incArr = JSONObject(incomingRaw).optJSONArray("items") ?: JSONArray()
                    val byPath = LinkedHashMap<String, Int>()
                    for (i in 0 until curArr.length()) {
                        val o = curArr.optJSONObject(i) ?: continue
                        val p = o.optString("path")
                        val pg = o.optInt("page", 0)
                        if (p.isNotEmpty() && pg > 0) byPath[p] = pg
                    }
                    for (i in 0 until incArr.length()) {
                        val o = incArr.optJSONObject(i) ?: continue
                        val p = o.optString("path")
                        val pg = o.optInt("page", 0)
                        if (p.isNotEmpty() && pg > (byPath[p] ?: 0)) byPath[p] = pg
                    }
                    val outArr = JSONArray()
                    for ((p, pg) in byPath) {
                        outArr.put(JSONObject().put("path", p).put("page", pg))
                    }
                    JSONObject().put("version", 1).put("items", outArr).toString()
                }
                GalleryNotesAndBookmarksStore.FILE_NAME -> {
                    val curItems = JSONObject(existingRaw).optJSONArray("items") ?: JSONArray()
                    val incItems = JSONObject(incomingRaw).optJSONArray("items") ?: JSONArray()
                    val byKey = LinkedHashMap<String, JSONObject>()
                    for (i in 0 until curItems.length()) {
                        val o = curItems.optJSONObject(i) ?: continue
                        val k = o.optString("key").trim()
                        if (k.isNotEmpty()) byKey[k] = o
                    }
                    for (i in 0 until incItems.length()) {
                        val inc = incItems.optJSONObject(i) ?: continue
                        val k = inc.optString("key").trim()
                        if (k.isEmpty()) continue
                        val prev = byKey[k]
                        if (prev == null) {
                            byKey[k] = inc
                        } else {
                            val prevUpdated = maxOf(prev.optLong("updatedAtMs", 0L), prev.optLong("updatedAt", 0L))
                            val incUpdated = maxOf(inc.optLong("updatedAtMs", 0L), inc.optLong("updatedAt", 0L))
                            val mergedBm = LinkedHashMap<Int, JSONObject>()
                            val prevBmArr = prev.optJSONArray("bookmarks")
                            if (prevBmArr != null) {
                                for (j in 0 until prevBmArr.length()) {
                                    val b = prevBmArr.optJSONObject(j) ?: continue
                                    val pg = b.optInt("page", 0)
                                    if (pg > 0) mergedBm[pg] = b
                                }
                            }
                            val incBmArr = inc.optJSONArray("bookmarks")
                            if (incBmArr != null) {
                                for (j in 0 until incBmArr.length()) {
                                    val b = incBmArr.optJSONObject(j) ?: continue
                                    val pg = b.optInt("page", 0)
                                    if (pg <= 0) continue
                                    val oldB = mergedBm[pg]
                                    if (oldB == null || incUpdated >= prevUpdated || oldB.optString("label").isBlank()) {
                                        mergedBm[pg] = b
                                    }
                                }
                            }
                            val sortedBmArr = JSONArray()
                            for (pg in mergedBm.keys.sorted()) {
                                mergedBm[pg]?.let(sortedBmArr::put)
                            }
                            val prevNote = prev.optString("note").trim()
                            val incNote = inc.optString("note").trim()
                            val bestNote = when {
                                incNote.isNotEmpty() && (prevNote.isEmpty() || incUpdated >= prevUpdated) -> incNote
                                else -> prevNote
                            }
                            val gid = inc.optInt("galleryId", 0).takeIf { it > 0 } ?: prev.optInt("galleryId", 0)
                            byKey[k] = JSONObject()
                                .put("key", k)
                                .put("galleryId", gid)
                                .put("note", bestNote)
                                .put("updatedAtMs", maxOf(prevUpdated, incUpdated))
                                .put("bookmarks", sortedBmArr)
                        }
                    }
                    val outArr = JSONArray()
                    for (v in byKey.values) outArr.put(v)
                    JSONObject().put("version", 1).put("items", outArr).toString()
                }
                ReadingAnalyticsStore.FILE_NAME -> {
                    val curObj = JSONObject(existingRaw)
                    val incObj = JSONObject(incomingRaw)
                    val daysMap = LinkedHashMap<String, Triple<Long, Int, Int>>()
                    fun mergeDayArr(arr: JSONArray?) {
                        if (arr == null) return
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val date = o.optString("date").trim()
                            if (date.isEmpty()) continue
                            val sec = o.optLong("activeSeconds", 0L).coerceAtLeast(0L)
                            val pgs = o.optInt("pagesTurned", 0).coerceAtLeast(0)
                            val sess = o.optInt("sessionsCount", 0).coerceAtLeast(0)
                            val prev = daysMap[date]
                            daysMap[date] = if (prev == null) {
                                Triple(sec, pgs, sess)
                            } else {
                                Triple(maxOf(prev.first, sec), maxOf(prev.second, pgs), maxOf(prev.third, sess))
                            }
                        }
                    }
                    mergeDayArr(curObj.optJSONArray("days"))
                    mergeDayArr(incObj.optJSONArray("days"))
                    val compKeys = LinkedHashSet<String>()
                    fun mergeComp(idsArr: JSONArray?, keysArr: JSONArray?) {
                        if (idsArr != null) {
                            for (i in 0 until idsArr.length()) {
                                val id = idsArr.optInt(i, 0)
                                if (id > 0) compKeys.add("id:$id")
                            }
                        }
                        if (keysArr != null) {
                            for (i in 0 until keysArr.length()) {
                                val k = keysArr.optString(i).trim()
                                if (k.isNotEmpty()) compKeys.add(k)
                            }
                        }
                    }
                    mergeComp(curObj.optJSONArray("completedIds"), curObj.optJSONArray("completedKeys"))
                    mergeComp(incObj.optJSONArray("completedIds"), incObj.optJSONArray("completedKeys"))
                    val snapshotsByKey = LinkedHashMap<String, JSONObject>()
                    fun mergeSnapshots(arr: JSONArray?) {
                        if (arr == null) return
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val k = o.optString("key").trim()
                            if (k.isEmpty()) continue
                            val prev = snapshotsByKey[k]
                            val incTs = o.optLong("updatedAt", 0L)
                            val prevTs = prev?.optLong("updatedAt", 0L) ?: -1L
                            if (prev == null || incTs >= prevTs) {
                                snapshotsByKey.remove(k)
                                snapshotsByKey[k] = o
                            }
                        }
                    }
                    mergeSnapshots(curObj.optJSONArray("readSnapshots"))
                    mergeSnapshots(incObj.optJSONArray("readSnapshots"))
                    while (snapshotsByKey.size > ReadingAnalyticsStore.MAX_READ_SNAPSHOTS) {
                        val oldest = snapshotsByKey.keys.firstOrNull() ?: break
                        snapshotsByKey.remove(oldest)
                    }
                    val outDays = JSONArray()
                    for ((date, stats) in daysMap) {
                        outDays.put(
                            JSONObject()
                                .put("date", date)
                                .put("activeSeconds", stats.first)
                                .put("pagesTurned", stats.second)
                                .put("sessionsCount", stats.third)
                        )
                    }
                    val outCompIds = JSONArray()
                    val outCompKeys = JSONArray()
                    for (k in compKeys) {
                        outCompKeys.put(k)
                        if (k.startsWith("id:")) {
                            val id = k.substring(3).toIntOrNull()
                            if (id != null && id > 0) outCompIds.put(id)
                        }
                    }
                    val outSnaps = JSONArray()
                    for (snap in snapshotsByKey.values) outSnaps.put(snap)
                    JSONObject()
                        .put("version", 2)
                        .put("days", outDays)
                        .put("completedIds", outCompIds)
                        .put("completedKeys", outCompKeys)
                        .put("readSnapshots", outSnaps)
                        .toString()
                }
                RandomHistoryStore.FILE_NAME -> {
                    val curItems = RandomHistoryCodec.decodeJson(existingRaw)
                    val incItems = RandomHistoryCodec.decodeJson(incomingRaw)
                    val combined = ArrayList<com.kana.meta.data.prefs.RandomHistoryItem>(RandomHistoryCodec.MAX_ITEMS)
                    val seen = HashSet<Int>()
                    for (item in (curItems + incItems).sortedByDescending { it.rolledAtMs }) {
                        if (seen.add(item.id)) {
                            combined.add(item)
                            if (combined.size >= RandomHistoryCodec.MAX_ITEMS) break
                        }
                    }
                    RandomHistoryCodec.encodeJson(combined)
                }
                ReaderOverridesStore.FILE_NAME -> {
                    val curArr = JSONObject(existingRaw).optJSONArray("items") ?: JSONArray()
                    val incArr = JSONObject(incomingRaw).optJSONArray("items") ?: JSONArray()
                    val byId = LinkedHashMap<Int, JSONObject>()
                    for (i in 0 until incArr.length()) {
                        val o = incArr.optJSONObject(i) ?: continue
                        val id = o.optInt("id", -1)
                        if (id > 0) byId[id] = o
                    }
                    for (i in 0 until curArr.length()) {
                        val o = curArr.optJSONObject(i) ?: continue
                        val id = o.optInt("id", -1)
                        if (id > 0) byId[id] = o
                    }
                    val outArr = JSONArray()
                    for (v in byId.values) outArr.put(v)
                    JSONObject().put("version", 1).put("items", outArr).toString()
                }
                else -> existingRaw
            }
        } catch (_: Throwable) {
            existingRaw
        }
    }

    private fun writeTextAtomically(target: File, content: String) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.bak_tmp")
        try {
            tmp.writeText(content, StandardCharsets.UTF_8)
            if (target.exists() && !tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) {
                    target.writeText(content, StandardCharsets.UTF_8)
                }
            } else if (!target.exists() && !tmp.renameTo(target)) {
                target.writeText(content, StandardCharsets.UTF_8)
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    private suspend fun streamDatabaseJsonToZip(zos: ZipOutputStream) {
        val tempDbJson = File(
            appContext.cacheDir,
            "meta_backup_db_${System.currentTimeMillis()}_${System.nanoTime()}.json"
        )
        try {
            database.runWrite { db ->
                BufferedWriter(
                    OutputStreamWriter(
                        BufferedOutputStream(FileOutputStream(tempDbJson), STREAM_BUFFER_BYTES),
                        StandardCharsets.UTF_8
                    ),
                    STREAM_BUFFER_BYTES
                ).use { writer ->
                    val jsonWriter = JsonWriter(writer)
                    jsonWriter.beginObject()
                    for (table in exportedTables) {
                        jsonWriter.name(table)
                        jsonWriter.beginArray()
                        db.rawQuery("SELECT * FROM `$table`", null).use { c ->
                            val cols = c.columnNames
                            val colCount = cols.size
                            while (c.moveToNext()) {
                                jsonWriter.beginObject()
                                for (i in 0 until colCount) {
                                    jsonWriter.name(cols[i])
                                    when (c.getType(i)) {
                                        Cursor.FIELD_TYPE_NULL -> jsonWriter.nullValue()
                                        Cursor.FIELD_TYPE_INTEGER -> jsonWriter.value(c.getLong(i))
                                        Cursor.FIELD_TYPE_FLOAT -> jsonWriter.value(c.getDouble(i))
                                        Cursor.FIELD_TYPE_STRING -> jsonWriter.value(c.getString(i))
                                        Cursor.FIELD_TYPE_BLOB -> jsonWriter.value("")
                                        else -> jsonWriter.nullValue()
                                    }
                                }
                                jsonWriter.endObject()
                            }
                        }
                        jsonWriter.endArray()
                    }
                    jsonWriter.endObject()
                    jsonWriter.flush()
                }
            }
            zos.putNextEntry(ZipEntry("Database.json"))
            BufferedInputStream(FileInputStream(tempDbJson), STREAM_BUFFER_BYTES).use { input ->
                input.copyTo(zos, STREAM_BUFFER_BYTES)
            }
            zos.closeEntry()
        } finally {
            runCatching { tempDbJson.delete() }
        }
    }

    private data class ColumnSchema(
        val name: String,
        val notNull: Boolean,
        val hasDefault: Boolean,
        val typeUpper: String
    ) {
        fun fallbackDefaultValue(): Any {
            return when {
                typeUpper.contains("INT") -> 0L
                typeUpper.contains("REAL") || typeUpper.contains("FLOA") || typeUpper.contains("DOUB") -> 0.0
                else -> ""
            }
        }
    }

    private fun readTableSchema(db: SQLiteDatabase, table: String): LinkedHashMap<String, ColumnSchema> {
        val out = LinkedHashMap<String, ColumnSchema>(12)
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val typeUpper = (c.getString(2) ?: "").uppercase(Locale.ROOT)
                val notNull = c.getInt(3) != 0
                val hasDefault = !c.isNull(4)
                out[name] = ColumnSchema(name, notNull, hasDefault, typeUpper)
            }
        }
        return out
    }

    private fun importDatabaseJsonStream(
        db: SQLiteDatabase,
        input: InputStream,
        mode: BackupRestoreMode
    ): Int {
        var count = 0
        val reader = JsonReader(BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8), STREAM_BUFFER_BYTES))
        db.transaction {
            if (mode == BackupRestoreMode.REPLACE) {
                for (clearTable in replaceClearOrder) {
                    delete(clearTable, null, null)
                }
            }
            reader.beginObject()
            while (reader.hasNext()) {
                val table = reader.nextName()
                if (table !in exportedTableSet || reader.peek() != JsonToken.BEGIN_ARRAY) {
                    reader.skipValue()
                    continue
                }
                importTableRowsStream(this, table, reader, mode)
                count++
            }
            reader.endObject()
            if (mode == BackupRestoreMode.REPLACE && count == 0) {
                throw IOException("Backup Database.json contained no recognized Meta tables")
            }
            if (mode == BackupRestoreMode.REPLACE) {
                val statusCount = rawQuery("SELECT COUNT(*) FROM `Status`", null).use { c ->
                    if (c.moveToFirst()) c.getInt(0) else 0
                }
                if (statusCount == 0) {
                    onEnsureDefaultStatuses?.invoke(this)
                }
            }
        }
        return count
    }

    private fun preloadExistingLongColumnMap(
        db: SQLiteDatabase,
        table: String,
        keyCol: String,
        valCol: String
    ): HashMap<Long, Long> {
        val map = HashMap<Long, Long>()
        runCatching {
            db.rawQuery("SELECT `$keyCol`, `$valCol` FROM `$table`", null).use { c ->
                while (c.moveToNext()) {
                    map[c.getLong(0)] = c.getLong(1)
                }
            }
        }
        return map
    }

    private fun preloadExistingTagFlags(db: SQLiteDatabase): HashMap<Long, Long> {
        val map = HashMap<Long, Long>()
        runCatching {
            db.rawQuery(
                "SELECT `idTag`, `status`, `online` FROM `Tags` WHERE `status` != 0 OR `online` != 0",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val status = c.getLong(1) and 0xFFL
                    val online = c.getLong(2) and 0xFFL
                    map[c.getLong(0)] = (status shl 8) or online
                }
            }
        }
        return map
    }

    private fun importTableRowsStream(
        db: SQLiteDatabase,
        table: String,
        reader: JsonReader,
        mode: BackupRestoreMode
    ) {
        val isMerge = mode == BackupRestoreMode.MERGE
        val existingTagFlags = if (isMerge && table == "Tags") {
            preloadExistingTagFlags(db)
        } else null
        val existingResume = if (isMerge && table == "Resume") {
            preloadExistingLongColumnMap(db, "Resume", "id_gallery", "page")
        } else null
        val existingHistory = if (isMerge && table == "History") {
            preloadExistingLongColumnMap(db, "History", "id", "time")
        } else null
        val existingFavorite = if (isMerge && table == "Favorite") {
            preloadExistingLongColumnMap(db, "Favorite", "id_gallery", "time")
        } else null
        val existingStatusManga = if (isMerge && table == "StatusManga") {
            preloadExistingLongColumnMap(db, "StatusManga", "gallery", "time")
        } else null
        val existingV2Galleries = if (isMerge && table == "Gallery") {
            val set = HashSet<Long>()
            runCatching {
                db.rawQuery(
                    "SELECT `idGallery` FROM `Gallery` WHERE `pages` LIKE 'V2:%'",
                    null
                ).use { c ->
                    while (c.moveToNext()) set.add(c.getLong(0))
                }
            }
            set
        } else null

        val tableSchema = readTableSchema(db, table)
        val requiredNoDefaultCols = tableSchema.values.filter { it.notNull && !it.hasDefault }
        val stmtCache = HashMap<String, SQLiteStatement>(4)
        val cols = ArrayList<String>(16)
        val vals = ArrayList<Any?>(16)
        val sigBuilder = StringBuilder(128)
        try {
            reader.beginArray()
            while (reader.hasNext()) {
                if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                    reader.skipValue()
                    continue
                }
                cols.clear()
                vals.clear()
                sigBuilder.setLength(0)
                reader.beginObject()
                while (reader.hasNext()) {
                    val col = reader.nextName()
                    val colSchema = if (isSafeIdentifier(col)) tableSchema[col] else null
                    if (colSchema == null) {
                        reader.skipValue()
                        continue
                    }
                    val rawValue: Any? = when (reader.peek()) {
                        JsonToken.NULL -> {
                            reader.nextNull()
                            null
                        }
                        JsonToken.BOOLEAN -> if (reader.nextBoolean()) 1L else 0L
                        JsonToken.NUMBER -> {
                            val raw = reader.nextString()
                            raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: raw
                        }
                        JsonToken.STRING -> reader.nextString()
                        else -> {
                            reader.skipValue()
                            null
                        }
                    }
                    val value = if (rawValue == null && colSchema.notNull) {
                        colSchema.fallbackDefaultValue()
                    } else {
                        rawValue
                    }
                    cols.add(col)
                    vals.add(value)
                    if (sigBuilder.isNotEmpty()) sigBuilder.append(',')
                    sigBuilder.append(col)
                }
                reader.endObject()
                if (cols.isEmpty()) continue
                for (req in requiredNoDefaultCols) {
                    if (req.name !in cols) {
                        cols.add(req.name)
                        vals.add(req.fallbackDefaultValue())
                        if (sigBuilder.isNotEmpty()) sigBuilder.append(',')
                        sigBuilder.append(req.name)
                    }
                }

                var useInsertIgnore = false
                if (isMerge) {
                    when (table) {
                        "Tags" -> {
                            val idIdx = cols.indexOf("idTag")
                            val tagId = if (idIdx >= 0) (vals[idIdx] as? Number)?.toLong() ?: -1L else -1L
                            val stIdx = cols.indexOf("status")
                            val onIdx = cols.indexOf("online")
                            val incStatus = if (stIdx >= 0) (vals[stIdx] as? Number)?.toLong() ?: 0L else 0L
                            val incOnline = if (onIdx >= 0) (vals[onIdx] as? Number)?.toLong() ?: 0L else 0L
                            if (incStatus == 0L && incOnline == 0L) {
                                useInsertIgnore = true
                            } else {
                                val localPacked = if (tagId > 0L) existingTagFlags?.get(tagId) ?: 0L else 0L
                                val localStatus = (localPacked ushr 8) and 0xFFL
                                val localOnline = localPacked and 0xFFL
                                val mergedStatus = if (incStatus != 0L) incStatus else localStatus
                                val mergedOnline = maxOf(localOnline, incOnline)
                                if (stIdx >= 0) {
                                    vals[stIdx] = mergedStatus
                                } else if (tableSchema.containsKey("status")) {
                                    cols.add("status")
                                    vals.add(mergedStatus)
                                    if (sigBuilder.isNotEmpty()) sigBuilder.append(',')
                                    sigBuilder.append("status")
                                }
                                if (onIdx >= 0) {
                                    vals[onIdx] = mergedOnline
                                } else if (tableSchema.containsKey("online")) {
                                    cols.add("online")
                                    vals.add(mergedOnline)
                                    if (sigBuilder.isNotEmpty()) sigBuilder.append(',')
                                    sigBuilder.append("online")
                                }
                                if (tagId > 0L && existingTagFlags != null) {
                                    existingTagFlags[tagId] =
                                        ((mergedStatus and 0xFFL) shl 8) or (mergedOnline and 0xFFL)
                                }
                            }
                        }
                        "Status" -> {
                            useInsertIgnore = true
                        }
                        "Resume" -> {
                            val idIdx = cols.indexOf("id_gallery")
                            val pgIdx = cols.indexOf("page")
                            if (idIdx >= 0 && pgIdx >= 0) {
                                val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                val incPage = (vals[pgIdx] as? Number)?.toLong() ?: 0L
                                val curPage = existingResume?.get(gId) ?: 0L
                                if (incPage < curPage) continue
                            }
                        }
                        "History" -> {
                            val idIdx = cols.indexOf("id")
                            val tmIdx = cols.indexOf("time")
                            if (idIdx >= 0 && tmIdx >= 0) {
                                val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                val incTime = (vals[tmIdx] as? Number)?.toLong() ?: 0L
                                val curTime = existingHistory?.get(gId) ?: 0L
                                if (incTime < curTime) continue
                            }
                        }
                        "Favorite" -> {
                            val idIdx = cols.indexOf("id_gallery")
                            val tmIdx = cols.indexOf("time")
                            if (idIdx >= 0 && tmIdx >= 0) {
                                val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                val incTime = (vals[tmIdx] as? Number)?.toLong() ?: 0L
                                val curTime = existingFavorite?.get(gId) ?: 0L
                                if (incTime < curTime) continue
                            }
                        }
                        "StatusManga" -> {
                            val idIdx = cols.indexOf("gallery")
                            val tmIdx = cols.indexOf("time")
                            if (idIdx >= 0 && tmIdx >= 0) {
                                val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                val incTime = (vals[tmIdx] as? Number)?.toLong() ?: 0L
                                val curTime = existingStatusManga?.get(gId) ?: 0L
                                if (incTime < curTime) continue
                            }
                        }
                        "Gallery" -> {
                            val idIdx = cols.indexOf("idGallery")
                            val pagesIdx = cols.indexOf("pages")
                            if (idIdx >= 0 && existingV2Galleries != null) {
                                val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                val incPages = if (pagesIdx >= 0) vals[pagesIdx]?.toString().orEmpty() else ""
                                if (gId in existingV2Galleries && !incPages.startsWith("V2:")) {
                                    continue
                                }
                            }
                        }
                    }
                }

                val verb = if (useInsertIgnore) "INSERT OR IGNORE" else "INSERT OR REPLACE"
                val sig = "$verb|$sigBuilder"
                val stmt = stmtCache.getOrPut(sig) {
                    val placeholders = buildString(cols.size * 2) {
                        for (i in cols.indices) {
                            if (i > 0) append(',')
                            append('?')
                        }
                    }
                    val quotedCols = buildString(sigBuilder.length + cols.size * 2) {
                        for (i in cols.indices) {
                            if (i > 0) append(',')
                            append('`').append(cols[i]).append('`')
                        }
                    }
                    db.compileStatement("$verb INTO `$table` ($quotedCols) VALUES ($placeholders)")
                }
                stmt.clearBindings()
                for (i in vals.indices) {
                    val idx = i + 1
                    when (val v = vals[i]) {
                        null -> stmt.bindNull(idx)
                        is Long -> stmt.bindLong(idx, v)
                        is Double -> stmt.bindDouble(idx, v)
                        else -> stmt.bindString(idx, v.toString())
                    }
                }
                stmt.executeInsert()
            }
            reader.endArray()
        } finally {
            for (stmt in stmtCache.values) {
                runCatching { stmt.close() }
            }
        }
    }

    private fun isSafeIdentifier(name: String): Boolean {
        if (name.isEmpty()) return false
        for (i in name.indices) {
            val c = name[i]
            val valid = (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_'
            if (!valid) return false
        }
        return true
    }

    private fun exportPrefsJson(prefs: SharedPreferences): JSONObject {
        val root = JSONObject()
        for ((key, value) in prefs.all) {
            if (value == null) continue
            if (key == SettingsStore.KEY_CUSTOM_PROXY_PASSWORD ||
                key == SettingsStore.KEY_CUSTOM_PROXY_USERNAME ||
                com.kana.meta.data.root.RootCommandPolicy.isDenylistedBackupPrefKey(key)
            ) {
                continue
            }
            val entry = JSONObject()
            when (value) {
                is Boolean -> {
                    entry.put("type", "boolean")
                    entry.put("value", value)
                }
                is Int -> {
                    entry.put("type", "int")
                    entry.put("value", value)
                }
                is Long -> {
                    entry.put("type", "long")
                    entry.put("value", value)
                }
                is Float -> {
                    entry.put("type", "float")
                    entry.put("value", value.toDouble())
                }
                is String -> {
                    entry.put("type", "string")
                    entry.put("value", value)
                }
                is Set<*> -> {
                    entry.put("type", "set")
                    entry.put("value", JSONArray(value.map { it.toString() }))
                }
            }
            root.put(key, entry)
        }
        return root
    }

    @SuppressLint("ApplySharedPref")
    private fun importPrefsJson(prefs: SharedPreferences, root: JSONObject, merge: Boolean) {
        val existingKeys = if (merge) prefs.all.keys else emptySet()
        prefs.edit(commit = true) {
            if (!merge) {
                clear()
            }
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k in IMPORT_DENYLIST_PREF_KEYS ||
                    com.kana.meta.data.root.RootCommandPolicy.isDenylistedBackupPrefKey(k)
                ) continue
                if (merge && k in existingKeys) continue
                if (k == SettingsStore.KEY_SAVE_PATH && merge) continue
                val raw = root.opt(k) ?: continue
                if (raw is JSONObject && raw.has("type")) {
                    when (raw.optString("type")) {
                        "boolean" -> putBoolean(k, raw.optBoolean("value"))
                        "int" -> putInt(k, raw.optInt("value"))
                        "long" -> putLong(k, raw.optLong("value"))
                        "float" -> putFloat(k, raw.optDouble("value").toFloat())
                        "string" -> putString(k, raw.optString("value"))
                        "set" -> {
                            val arr = raw.optJSONArray("value")
                            if (arr != null) {
                                val set = HashSet<String>(arr.length())
                                for (i in 0 until arr.length()) set.add(arr.optString(i))
                                putStringSet(k, set)
                            }
                        }
                    }
                } else {
                    when (raw) {
                        is Boolean -> putBoolean(k, raw)
                        is Int -> putInt(k, raw)
                        is Long -> putLong(k, raw)
                        is Double -> putFloat(k, raw.toFloat())
                        is String -> putString(k, raw)
                    }
                }
            }
        }
    }

    private fun writeZipJsonEntry(zos: ZipOutputStream, name: String, json: JSONObject) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(json.toString().toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()
    }

    companion object {
        private const val STREAM_BUFFER_BYTES = 32 * 1024
        private const val MAX_JSON_ENTRY_BYTES = 16L * 1024L * 1024L
        const val EXTENSIONS_ENTRY_NAME: String = "MetaExtensions.json"
        private val IMPORT_DENYLIST_PREF_KEYS = setOf(
            SettingsStore.KEY_SITE_MIRROR,
            SettingsStore.KEY_CUSTOM_PROXY_TYPE,
            SettingsStore.KEY_CUSTOM_PROXY_HOST,
            SettingsStore.KEY_CUSTOM_PROXY_PORT,
            SettingsStore.KEY_CUSTOM_PROXY_USERNAME,
            SettingsStore.KEY_CUSTOM_PROXY_PASSWORD,
            "meta_custom_font_file",
            "meta_custom_font_name",
            "meta_app_font_choice"
        )
        const val AUTO_BACKUP_PREFIX: String = "Meta_AutoBackup_"
        const val PRE_RESTORE_PREFIX: String = "Meta_PreRestore_"
        const val MAX_AUTO_BACKUPS: Int = 4
        private const val MAX_PRE_RESTORE_SNAPSHOTS: Int = 2
        private const val AUTO_BACKUP_WORK_NAME: String = "meta_rolling_auto_backup"

        fun syncAutoBackupSchedule(appContext: Context, frequency: AutoBackupFrequency) {
            val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
            if (frequency == AutoBackupFrequency.OFF || frequency.intervalHours <= 0L) {
                runCatching { wm.cancelUniqueWork(AUTO_BACKUP_WORK_NAME) }
                return
            }
            val constraints = Constraints.Builder()
                .setRequiresStorageNotLow(true)
                .build()
            val req = PeriodicWorkRequestBuilder<MetaAutoBackupWorker>(
                frequency.intervalHours,
                TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()
            runCatching {
                wm.enqueueUniquePeriodicWork(
                    AUTO_BACKUP_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    req
                )
            }
        }
    }
}

class MetaAutoBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = MetaContainer.get(applicationContext)
        val freq = container.settingsStore.current.autoBackupFrequency
        if (freq == AutoBackupFrequency.OFF) {
            return Result.success()
        }
        val res = container.backupManager.exportAutoBackupNow(isPreRestoreSnapshot = false)
        return if (res.success) Result.success() else Result.retry()
    }
}
