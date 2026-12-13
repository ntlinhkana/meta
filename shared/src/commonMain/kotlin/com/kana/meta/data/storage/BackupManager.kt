package com.kana.meta.data.storage

import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.hasKey
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optDouble
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.KeyValueStore
import com.kana.meta.platform.MetaSqliteDb
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.SqliteColumnType
import com.kana.meta.platform.ZipCompression
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okio.BufferedSink
import okio.Path
import okio.buffer
import okio.use

data class BackupOperationResult(
    val success: Boolean,
    val message: String,
    val restoredTables: Int = 0
)

class BackupManager(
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

    suspend fun exportToPath(targetPath: Path): BackupOperationResult = withContext(Dispatchers.IO) {
        val fs = PlatformFs.fileSystem
        val tempDbPath = PlatformPaths.cacheDir / "meta_backup_db_${PlatformTime.currentTimeMillis()}.json"
        runCatching {
            tempDbPath.parent?.let { fs.createDirectories(it) }
            writeDatabaseJsonToFile(tempDbPath)
            val settingsJsonBytes = exportPrefsJson(settingsStore.prefs).toString().encodeToByteArray()
            val scrapedJsonBytes = exportPrefsJson(searchHistoryStore.scrapedTagsPrefs()).toString().encodeToByteArray()

            PlatformZip.writeZip(targetPath) { writer ->
                writer.writeEntryFile("Database.json", tempDbPath, ZipCompression.DEFLATE)
                writer.writeEntryBytes("Settings.json", settingsJsonBytes, ZipCompression.DEFLATE)
                writer.writeEntryBytes("ScrapedTags.json", scrapedJsonBytes, ZipCompression.DEFLATE)
            }
            BackupOperationResult(true, "Backup exported successfully", exportedTables.size)
        }.also {
            runCatching { if (fs.exists(tempDbPath)) fs.delete(tempDbPath) }
        }.getOrElse {
            MetaLog.e("Backup export failed", it)
            BackupOperationResult(false, it.message ?: "Backup export failed")
        }
    }

    suspend fun importFromPath(sourcePath: Path): BackupOperationResult = withContext(Dispatchers.IO) {
        runCatching {
            var dbJson: JsonObject? = null
            var settingsJson: JsonObject? = null
            var scrapedJson: JsonObject? = null

            PlatformZip.readZipEntries(sourcePath) { name, readBytes ->
                when (name) {
                    "Database.json" -> dbJson = MetaJson.parseObjectOrNull(readBytes().decodeToString())
                    "Settings.json" -> settingsJson = MetaJson.parseObjectOrNull(readBytes().decodeToString())
                    "ScrapedTags.json" -> scrapedJson = MetaJson.parseObjectOrNull(readBytes().decodeToString())
                }
            }

            if (dbJson == null && settingsJson == null && scrapedJson == null) {
                return@withContext BackupOperationResult(false, "Backup archive contains no valid Meta backup entries")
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
                searchHistoryStore.refreshScrapedPrefs()
            }
            BackupOperationResult(true, "Backup restored ($tableCount tables)", tableCount)
        }.getOrElse {
            MetaLog.e("Backup import failed", it)
            BackupOperationResult(false, it.message ?: "Backup import failed")
        }
    }

    private fun writeDatabaseJsonToFile(targetFile: Path) {
        val fs = PlatformFs.fileSystem
        val db = database.db
        fs.sink(targetFile).buffer().use { sink ->
            sink.writeUtf8("{")
            for (tIdx in exportedTables.indices) {
                if (tIdx > 0) sink.writeUtf8(",")
                val table = exportedTables[tIdx]
                writeJsonString(sink, table)
                sink.writeUtf8(":[")
                var rowCount = 0
                db.query("SELECT * FROM `$table`") { row ->
                    if (rowCount > 0) sink.writeUtf8(",")
                    rowCount++
                    sink.writeUtf8("{")
                    val colCount = row.columnCount
                    for (i in 0 until colCount) {
                        if (i > 0) sink.writeUtf8(",")
                        writeJsonString(sink, row.columnName(i))
                        sink.writeUtf8(":")
                        when (row.columnType(i)) {
                            SqliteColumnType.NULL -> sink.writeUtf8("null")
                            SqliteColumnType.INTEGER -> sink.writeUtf8(row.getLong(i).toString())
                            SqliteColumnType.FLOAT -> sink.writeUtf8(row.getDouble(i).toString())
                            SqliteColumnType.TEXT -> writeJsonString(sink, row.getString(i).orEmpty())
                            SqliteColumnType.BLOB -> sink.writeUtf8("\"\"")
                        }
                    }
                    sink.writeUtf8("}")
                }
                sink.writeUtf8("]")
            }
            sink.writeUtf8("}")
            sink.flush()
        }
    }

    private fun importDatabaseJson(db: MetaSqliteDb, root: JsonObject): Int {
        var count = 0
        db.transaction { tx ->
            for (table in exportedTables) {
                val arr = root.optArray(table) ?: continue
                tx.exec("DELETE FROM `$table`")
                val rowsByCols = LinkedHashMap<List<String>, ArrayList<JsonObject>>()
                for (i in arr.indices) {
                    val obj = arr.optObject(i) ?: continue
                    val cols = obj.keys.toList()
                    if (cols.isEmpty()) continue
                    rowsByCols.getOrPut(cols) { ArrayList() }.add(obj)
                }
                for ((cols, rowObjs) in rowsByCols) {
                    val colSql = cols.joinToString(",") { "`$it`" }
                    val placeholders = cols.joinToString(",") { "?" }
                    val sql = "INSERT OR REPLACE INTO `$table`($colSql) VALUES($placeholders)"
                    tx.prepareBatch(sql) { stmt ->
                        for (obj in rowObjs) {
                            val args = ArrayList<Any?>(cols.size)
                            for (c in cols) {
                                args.add(jsonElementToSqlArg(obj[c]))
                            }
                            stmt.execute(args)
                        }
                    }
                }
                count++
            }
        }
        return count
    }

    private fun jsonElementToSqlArg(el: kotlinx.serialization.json.JsonElement?): Any? {
        if (el == null || el is JsonNull) return null
        val prim = el as? JsonPrimitive ?: return el.toString()
        if (prim.isString) return prim.content
        prim.booleanOrNull?.let { return if (it) 1 else 0 }
        prim.longOrNull?.let { return it }
        prim.doubleOrNull?.let { return it }
        return prim.content
    }

    private fun exportPrefsJson(prefs: KeyValueStore): JsonObject = buildJsonObject {
        for ((key, value) in prefs.allEntries()) {
            if (value == null) continue
            val entry = when (value) {
                is Boolean -> buildJsonObject {
                    put("type", "boolean")
                    put("value", value)
                }
                is Int -> buildJsonObject {
                    put("type", "int")
                    put("value", value)
                }
                is Long -> buildJsonObject {
                    put("type", "long")
                    put("value", value)
                }
                is Float -> buildJsonObject {
                    put("type", "float")
                    put("value", value.toDouble())
                }
                is String -> buildJsonObject {
                    put("type", "string")
                    put("value", value)
                }
                is Set<*> -> buildJsonObject {
                    put("type", "set")
                    put(
                        "value",
                        buildJsonArray {
                            for (item in value) {
                                add(JsonPrimitive(item.toString()))
                            }
                        }
                    )
                }
                else -> null
            }
            if (entry != null) {
                put(key, entry)
            }
        }
    }

    private fun importPrefsJson(prefs: KeyValueStore, root: JsonObject) {
        prefs.edit {
            for ((k, raw) in root) {
                if (raw is JsonObject && raw.hasKey("type")) {
                    when (raw.optString("type")) {
                        "boolean" -> putBoolean(k, raw.optBoolean("value"))
                        "int" -> putInt(k, raw.optInt("value"))
                        "long" -> putLong(k, raw.optLong("value"))
                        "float" -> putFloat(k, raw.optDouble("value").toFloat())
                        "string" -> putString(k, raw.optString("value"))
                        "set" -> {
                            val arr = raw.optArray("value")
                            if (arr != null) {
                                val set = HashSet<String>(arr.size)
                                for (i in arr.indices) set.add(arr.optString(i))
                                putStringSet(k, set)
                            }
                        }
                    }
                } else if (raw is JsonPrimitive) {
                    when {
                        raw.isString -> putString(k, raw.content)
                        raw.booleanOrNull != null -> putBoolean(k, raw.booleanOrNull!!)
                        raw.longOrNull != null -> {
                            val lv = raw.longOrNull!!
                            if (lv in Int.MIN_VALUE..Int.MAX_VALUE) putInt(k, lv.toInt()) else putLong(k, lv)
                        }
                        raw.doubleOrNull != null -> putFloat(k, raw.doubleOrNull!!.toFloat())
                    }
                }
            }
        }
    }

    private fun writeJsonString(sink: BufferedSink, value: String) {
        sink.writeUtf8("\"")
        var chunkStart = 0
        for (i in value.indices) {
            val c = value[i]
            val escaped: String? = when (c) {
                '\\' -> "\\\\"
                '"' -> "\\\""
                '\n' -> "\\n"
                '\r' -> "\\r"
                '\t' -> "\\t"
                else -> if (c.code < 0x20) {
                    "\\u" + c.code.toString(16).padStart(4, '0')
                } else {
                    null
                }
            }
            if (escaped != null) {
                if (i > chunkStart) {
                    sink.writeUtf8(value, chunkStart, i)
                }
                sink.writeUtf8(escaped)
                chunkStart = i + 1
            }
        }
        if (chunkStart < value.length) {
            sink.writeUtf8(value, chunkStart, value.length)
        }
        sink.writeUtf8("\"")
    }
}
