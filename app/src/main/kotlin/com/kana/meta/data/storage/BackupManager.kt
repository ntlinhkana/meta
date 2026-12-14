package com.kana.meta.data.storage

import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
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
    private val exportedTableSet = exportedTables.toHashSet()

    suspend fun exportToUri(targetUri: Uri): BackupOperationResult = withContext(Dispatchers.IO) {
        runCatching {
            val out = appContext.contentResolver.openOutputStream(targetUri)
                ?: return@withContext BackupOperationResult(false, "Unable to open output file")
            ZipOutputStream(BufferedOutputStream(out, STREAM_BUFFER_BYTES)).use { zos ->
                streamDatabaseJsonToZip(zos)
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
            var tableCount = 0
            var settingsJson: JSONObject? = null
            var scrapedJson: JSONObject? = null

            ZipInputStream(BufferedInputStream(input, STREAM_BUFFER_BYTES)).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    when (entry.name) {
                        "Database.json" -> {
                            tableCount = database.runWrite { d ->
                                importDatabaseJsonStream(d, zis)
                            }
                        }
                        "Settings.json" -> {
                            settingsJson = JSONObject(zis.readBytes().toString(StandardCharsets.UTF_8))
                        }
                        "ScrapedTags.json" -> {
                            scrapedJson = JSONObject(zis.readBytes().toString(StandardCharsets.UTF_8))
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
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

    private fun streamDatabaseJsonToZip(zos: ZipOutputStream) {
        zos.putNextEntry(ZipEntry("Database.json"))
        val writer = BufferedWriter(OutputStreamWriter(zos, StandardCharsets.UTF_8), STREAM_BUFFER_BYTES)
        val jsonWriter = JsonWriter(writer)
        val db = database.db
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
        writer.flush()
        zos.closeEntry()
    }

    private fun importDatabaseJsonStream(db: SQLiteDatabase, input: InputStream): Int {
        var count = 0
        val reader = JsonReader(BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8), STREAM_BUFFER_BYTES))
        db.beginTransaction()
        try {
            reader.beginObject()
            while (reader.hasNext()) {
                val table = reader.nextName()
                if (table !in exportedTableSet || reader.peek() != JsonToken.BEGIN_ARRAY) {
                    reader.skipValue()
                    continue
                }
                db.delete(table, null, null)
                importTableRowsStream(db, table, reader)
                count++
            }
            reader.endObject()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return count
    }

    private fun importTableRowsStream(db: SQLiteDatabase, table: String, reader: JsonReader) {
        val stmtCache = HashMap<String, SQLiteStatement>(2)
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
                    if (!isSafeIdentifier(col)) {
                        reader.skipValue()
                        continue
                    }
                    val value: Any? = when (reader.peek()) {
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
                    cols.add(col)
                    vals.add(value)
                    if (sigBuilder.isNotEmpty()) sigBuilder.append(',')
                    sigBuilder.append(col)
                }
                reader.endObject()
                if (cols.isEmpty()) continue
                val sig = sigBuilder.toString()
                val stmt = stmtCache.getOrPut(sig) {
                    val placeholders = buildString(cols.size * 2) {
                        for (i in cols.indices) {
                            if (i > 0) append(',')
                            append('?')
                        }
                    }
                    val quotedCols = buildString(sig.length + cols.size * 2) {
                        for (i in cols.indices) {
                            if (i > 0) append(',')
                            append('`').append(cols[i]).append('`')
                        }
                    }
                    db.compileStatement("INSERT OR REPLACE INTO `$table` ($quotedCols) VALUES ($placeholders)")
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

    companion object {
        private const val STREAM_BUFFER_BYTES = 32 * 1024
    }
}
