package com.maxwai.nclientv3.data.storage

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.maxwai.nclientv3.core.util.MetaLog
import com.maxwai.nclientv3.data.db.MetaDatabase
import com.maxwai.nclientv3.data.prefs.SearchHistoryStore
import com.maxwai.nclientv3.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupOperationResult(
    val success: Boolean,
    val message: String,
    val restoredTables: Int = 0
)

class BackupManager(
    private val appContext: Context,
    private val database: MetaDatabase,
    private val settingsStore: SettingsStore,
    private val searchHistoryStore: SearchHistoryStore
) {
    private val exportedTables = listOf(
        "Gallery",
        "Tags",
        "GalleryTags",
        "Bookmark",
        "Downloads",
        "History",
        "Favorite",
        "Resume",
        "Status",
        "StatusManga"
    )

    suspend fun exportToUri(targetUri: Uri): BackupOperationResult = withContext(Dispatchers.IO) {
        runCatching {
            val out = appContext.contentResolver.openOutputStream(targetUri)
                ?: return@withContext BackupOperationResult(false, "Unable to open output file")
            ZipOutputStream(BufferedOutputStream(out)).use { zos ->
                writeZipJsonEntry(zos, "Database.json", exportDatabaseJson())
                writeZipJsonEntry(zos, "Settings.json", exportPrefsJson(settingsStore.prefs))
                writeZipJsonEntry(zos, "ScrapedTags.json", exportPrefsJson(searchHistoryStore.scrapedTagsPrefs()))
            }
            BackupOperationResult(true, "Backup exported successfully", exportedTables.size)
        }.getOrElse {
            MetaLog.e("Backup export failed", it)
            BackupOperationResult(false, it.message ?: "Backup export failed")
        }
    }

    suspend fun importFromUri(sourceUri: Uri): BackupOperationResult = withContext(Dispatchers.IO) {
        runCatching {
            val input = appContext.contentResolver.openInputStream(sourceUri)
                ?: return@withContext BackupOperationResult(false, "Unable to open backup file")
            var dbJson: JSONObject? = null
            var settingsJson: JSONObject? = null
            var scrapedJson: JSONObject? = null

            ZipInputStream(BufferedInputStream(input)).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    val content = zis.readBytes().toString(StandardCharsets.UTF_8)
                    when (entry.name) {
                        "Database.json" -> dbJson = JSONObject(content)
                        "Settings.json" -> settingsJson = JSONObject(content)
                        "ScrapedTags.json" -> scrapedJson = JSONObject(content)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            var tableCount = 0
            dbJson?.let { json ->
                tableCount = database.runWrite { d -> importDatabaseJson(d, json) }
            }
            settingsJson?.let {
                importPrefsJson(settingsStore.prefs, it)
                settingsStore.refresh()
            }
            scrapedJson?.let {
                importPrefsJson(searchHistoryStore.scrapedTagsPrefs(), it)
            }
            BackupOperationResult(true, "Backup restored ($tableCount tables)", tableCount)
        }.getOrElse {
            MetaLog.e("Backup import failed", it)
            BackupOperationResult(false, it.message ?: "Backup import failed")
        }
    }

    private fun exportDatabaseJson(): JSONObject {
        val root = JSONObject()
        val db = database.db
        for (table in exportedTables) {
            val rows = JSONArray()
            db.rawQuery("SELECT * FROM `$table`", null).use { c ->
                val cols = c.columnNames
                while (c.moveToNext()) {
                    val row = JSONObject()
                    for (i in cols.indices) {
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> row.put(cols[i], JSONObject.NULL)
                            Cursor.FIELD_TYPE_INTEGER -> row.put(cols[i], c.getLong(i))
                            Cursor.FIELD_TYPE_FLOAT -> row.put(cols[i], c.getDouble(i))
                            Cursor.FIELD_TYPE_STRING -> row.put(cols[i], c.getString(i))
                            Cursor.FIELD_TYPE_BLOB -> row.put(cols[i], "")
                        }
                    }
                    rows.put(row)
                }
            }
            root.put(table, rows)
        }
        return root
    }

    private fun importDatabaseJson(db: SQLiteDatabase, root: JSONObject): Int {
        var count = 0
        db.beginTransaction()
        try {
            for (table in exportedTables) {
                val arr = root.optJSONArray(table) ?: continue
                db.delete(table, null, null)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val cv = ContentValues()
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.opt(k)
                        when (v) {
                            null, JSONObject.NULL -> cv.putNull(k)
                            is Boolean -> cv.put(k, if (v) 1 else 0)
                            is Int -> cv.put(k, v)
                            is Long -> cv.put(k, v)
                            is Double -> cv.put(k, v)
                            else -> cv.put(k, v.toString())
                        }
                    }
                    db.insertWithOnConflict(table, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
                count++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return count
    }

    private fun exportPrefsJson(prefs: SharedPreferences): JSONObject {
        val root = JSONObject()
        for ((key, value) in prefs.all) {
            if (value == null) continue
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

    private fun importPrefsJson(prefs: SharedPreferences, root: JSONObject) {
        val editor = prefs.edit()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val raw = root.opt(k) ?: continue
            if (raw is JSONObject && raw.has("type")) {
                when (raw.optString("type")) {
                    "boolean" -> editor.putBoolean(k, raw.optBoolean("value"))
                    "int" -> editor.putInt(k, raw.optInt("value"))
                    "long" -> editor.putLong(k, raw.optLong("value"))
                    "float" -> editor.putFloat(k, raw.optDouble("value").toFloat())
                    "string" -> editor.putString(k, raw.optString("value"))
                    "set" -> {
                        val arr = raw.optJSONArray("value")
                        if (arr != null) {
                            val set = HashSet<String>(arr.length())
                            for (i in 0 until arr.length()) set.add(arr.optString(i))
                            editor.putStringSet(k, set)
                        }
                    }
                }
            } else {
                when (raw) {
                    is Boolean -> editor.putBoolean(k, raw)
                    is Int -> editor.putInt(k, raw)
                    is Long -> editor.putLong(k, raw)
                    is Double -> editor.putFloat(k, raw.toFloat())
                    is String -> editor.putString(k, raw)
                }
            }
        }
        editor.apply()
    }

    private fun writeZipJsonEntry(zos: ZipOutputStream, name: String, json: JSONObject) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(json.toString().toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()
    }
}
