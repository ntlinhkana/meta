package com.kana.meta.data.storage

import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.platform.MetaSqliteDb
import okio.BufferedSource
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

enum class BackupRestoreMode(
    val label: String,
    val subtitle: String
) {
    MERGE(
        label = "Merge with Current Data",
        subtitle = "Keep newer timestamps, higher resume pages, existing downloads, and combine favorites & notes."
    ),
    REPLACE(
        label = "Replace All Data",
        subtitle = "Overwrite local database, settings, and extensions with the backup (saves a safety snapshot first)."
    )
}

data class BackupDatabaseCounts(
    val tablesPresent: Int = 0,
    val galleries: Int = 0,
    val favorites: Int = 0,
    val history: Int = 0,
    val statuses: Int = 0,
    val statusManga: Int = 0,
    val tags: Int = 0,
    val downloads: Int = 0,
    val resume: Int = 0
)

object BackupDatabaseStreamReader {
    private const val BATCH_FLUSH_ROWS: Int = 2000

    private val REPLACE_CLEAR_ORDER = listOf(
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

    fun inspectDatabaseCounts(
        fs: FileSystem,
        dbJsonPath: Path,
        allowedTables: Set<String>
    ): BackupDatabaseCounts {
        return fs.source(dbJsonPath).buffer().use { source ->
            val reader = JsonTokenStream(source)
            reader.skipWhitespace()
            if (reader.peek() != '{'.code) return@use BackupDatabaseCounts()
            reader.consume()
            var tables = 0
            var galleries = 0
            var favorites = 0
            var history = 0
            var statuses = 0
            var statusManga = 0
            var tags = 0
            var downloads = 0
            var resume = 0

            reader.skipWhitespace()
            if (reader.peek() == '}'.code) {
                reader.consume()
                return@use BackupDatabaseCounts()
            }
            while (true) {
                reader.skipWhitespace()
                val tableName = reader.readString()
                reader.skipWhitespace()
                reader.expect(':'.code)
                reader.skipWhitespace()
                if (tableName in allowedTables && reader.peek() == '['.code) {
                    tables++
                    val count = countArrayObjects(reader)
                    when (tableName) {
                        "Gallery" -> galleries = count
                        "Favorite" -> favorites = count
                        "History" -> history = count
                        "Status" -> statuses = count
                        "StatusManga" -> statusManga = count
                        "Tags" -> tags = count
                        "Downloads" -> downloads = count
                        "Resume" -> resume = count
                    }
                } else {
                    reader.skipValue()
                }
                reader.skipWhitespace()
                val next = reader.peek()
                if (next == ','.code) {
                    reader.consume()
                    continue
                }
                if (next == '}'.code) {
                    reader.consume()
                }
                break
            }
            BackupDatabaseCounts(
                tablesPresent = tables,
                galleries = galleries,
                favorites = favorites,
                history = history,
                statuses = statuses,
                statusManga = statusManga,
                tags = tags,
                downloads = downloads,
                resume = resume
            )
        }
    }

    private fun countArrayObjects(reader: JsonTokenStream): Int {
        reader.expect('['.code)
        var count = 0
        reader.skipWhitespace()
        if (reader.peek() == ']'.code) {
            reader.consume()
            return 0
        }
        while (true) {
            reader.skipWhitespace()
            if (reader.peek() == '{'.code) {
                reader.skipValue()
                count++
            } else {
                reader.skipValue()
            }
            reader.skipWhitespace()
            val next = reader.peek()
            if (next == ','.code) {
                reader.consume()
                continue
            }
            if (next == ']'.code) {
                reader.consume()
            }
            break
        }
        return count
    }

    fun importDatabaseFile(
        fs: FileSystem,
        dbJsonPath: Path,
        tx: MetaSqliteDb,
        allowedTables: List<String>,
        mode: BackupRestoreMode = BackupRestoreMode.REPLACE
    ): Int {
        val allowedSet = allowedTables.toSet()
        return fs.source(dbJsonPath).buffer().use { source ->
            val reader = JsonTokenStream(source)
            reader.skipWhitespace()
            if (reader.peek() != '{'.code) return@use 0
            reader.consume()

            if (mode == BackupRestoreMode.REPLACE) {
                for (clearTable in REPLACE_CLEAR_ORDER) {
                    if (clearTable in allowedSet) {
                        runCatching { tx.exec("DELETE FROM `$clearTable`") }
                    }
                }
            }

            var importedTables = 0
            reader.skipWhitespace()
            if (reader.peek() == '}'.code) {
                reader.consume()
                return@use 0
            }
            while (true) {
                reader.skipWhitespace()
                val tableName = reader.readString()
                reader.skipWhitespace()
                reader.expect(':'.code)
                reader.skipWhitespace()
                if (tableName in allowedSet && isSafeIdentifier(tableName) && reader.peek() == '['.code) {
                    importTableArray(reader, tx, tableName, mode)
                    importedTables++
                } else {
                    reader.skipValue()
                }
                reader.skipWhitespace()
                val next = reader.peek()
                if (next == ','.code) {
                    reader.consume()
                    continue
                }
                if (next == '}'.code) {
                    reader.consume()
                }
                break
            }
            importedTables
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

    private fun readTableSchema(tx: MetaSqliteDb, tableName: String): LinkedHashMap<String, ColumnSchema> {
        val schema = LinkedHashMap<String, ColumnSchema>(16)
        runCatching {
            tx.query("PRAGMA table_info(`$tableName`)") { row ->
                val name = row.getString(1)?.trim().orEmpty()
                if (name.isNotEmpty() && isSafeIdentifier(name)) {
                    val typeUpper = row.getString(2).orEmpty().uppercase()
                    val notNull = row.getLong(3) != 0L
                    val hasDefault = !row.isNull(4)
                    schema[name] = ColumnSchema(
                        name = name,
                        notNull = notNull,
                        hasDefault = hasDefault,
                        typeUpper = typeUpper
                    )
                }
            }
        }
        return schema
    }

    private fun importTableArray(
        reader: JsonTokenStream,
        tx: MetaSqliteDb,
        tableName: String,
        mode: BackupRestoreMode
    ) {
        reader.expect('['.code)
        val tableSchema = readTableSchema(tx, tableName)
        val requiredNoDefaultCols = tableSchema.values.filter { it.notNull && !it.hasDefault }
        val isMerge = mode == BackupRestoreMode.MERGE
        val existingTagFlags = if (isMerge && tableName == "Tags") preloadExistingTagFlags(tx) else null
        val existingResume = if (isMerge && tableName == "Resume") preloadLongMap(tx, "Resume", "id_gallery", "page") else null
        val existingHistory = if (isMerge && tableName == "History") preloadLongMap(tx, "History", "id", "time") else null
        val existingFavorite = if (isMerge && tableName == "Favorite") preloadLongMap(tx, "Favorite", "id_gallery", "time") else null
        val existingStatusManga = if (isMerge && tableName == "StatusManga") preloadLongMap(tx, "StatusManga", "gallery", "time") else null
        val existingGalleryPagesLen = if (isMerge && tableName == "Gallery") preloadGalleryPagesLength(tx) else null

        val chunkBySig = LinkedHashMap<Pair<String, List<String>>, ArrayList<ArrayList<Any?>>>()
        var bufferedRows = 0

        fun flushChunk() {
            if (bufferedRows == 0) return
            for ((sig, rowValuesList) in chunkBySig) {
                val verb = sig.first
                val cols = sig.second
                val colSql = cols.joinToString(",") { "`$it`" }
                val placeholders = cols.joinToString(",") { "?" }
                val sql = "$verb INTO `$tableName`($colSql) VALUES($placeholders)"
                tx.prepareBatch(sql) { stmt ->
                    for (args in rowValuesList) {
                        stmt.execute(args)
                    }
                }
            }
            chunkBySig.clear()
            bufferedRows = 0
        }

        reader.skipWhitespace()
        if (reader.peek() == ']'.code) {
            reader.consume()
            return
        }

        while (true) {
            reader.skipWhitespace()
            if (reader.peek() == '{'.code) {
                val row = readRowObject(reader, tableSchema)
                val cols = row.first
                val vals = row.second
                if (cols.isNotEmpty()) {
                    for (req in requiredNoDefaultCols) {
                        if (req.name !in cols) {
                            cols.add(req.name)
                            vals.add(req.fallbackDefaultValue())
                        }
                    }
                    var skipRow = false
                    var useInsertIgnore = false

                    if (isMerge) {
                        when (tableName) {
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
                                    val mergedStatus = if (localStatus != 0L) localStatus else incStatus
                                    val mergedOnline = maxOf(localOnline, incOnline)
                                    if (stIdx >= 0) {
                                        vals[stIdx] = mergedStatus
                                    } else {
                                        cols.add("status")
                                        vals.add(mergedStatus)
                                    }
                                    if (onIdx >= 0) {
                                        vals[onIdx] = mergedOnline
                                    } else {
                                        cols.add("online")
                                        vals.add(mergedOnline)
                                    }
                                    if (tagId > 0L && existingTagFlags != null) {
                                        existingTagFlags[tagId] = ((mergedStatus and 0xFFL) shl 8) or (mergedOnline and 0xFFL)
                                    }
                                }
                            }
                            "Status", "GalleryTags", "Bookmark", "Downloads", "FavoriteSyncBaseline" -> {
                                useInsertIgnore = true
                            }
                            "Resume" -> {
                                val idIdx = cols.indexOf("id_gallery")
                                val pgIdx = cols.indexOf("page")
                                if (idIdx >= 0 && pgIdx >= 0) {
                                    val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                    val incPage = (vals[pgIdx] as? Number)?.toLong() ?: 0L
                                    val curPage = existingResume?.get(gId) ?: 0L
                                    if (incPage <= curPage) {
                                        skipRow = true
                                    } else if (gId > 0L && existingResume != null) {
                                        existingResume[gId] = incPage
                                    }
                                }
                            }
                            "History" -> {
                                val idIdx = cols.indexOf("id")
                                val tmIdx = cols.indexOf("time")
                                if (idIdx >= 0 && tmIdx >= 0) {
                                    val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                    val incTime = HistoryPruningPolicy.normalizeEpochMillis((vals[tmIdx] as? Number)?.toLong() ?: 0L)
                                    val curTime = HistoryPruningPolicy.normalizeEpochMillis(existingHistory?.get(gId) ?: 0L)
                                    if (incTime < curTime) {
                                        skipRow = true
                                    } else if (gId > 0L && existingHistory != null) {
                                        existingHistory[gId] = incTime
                                    }
                                }
                            }
                            "Favorite" -> {
                                val idIdx = cols.indexOf("id_gallery")
                                val tmIdx = cols.indexOf("time")
                                if (idIdx >= 0 && tmIdx >= 0) {
                                    val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                    val incTime = (vals[tmIdx] as? Number)?.toLong() ?: 0L
                                    val curTime = existingFavorite?.get(gId) ?: 0L
                                    if (incTime < curTime) {
                                        skipRow = true
                                    } else if (gId > 0L && existingFavorite != null) {
                                        existingFavorite[gId] = incTime
                                    }
                                }
                            }
                            "StatusManga" -> {
                                val idIdx = cols.indexOf("gallery")
                                val tmIdx = cols.indexOf("time")
                                if (idIdx >= 0 && tmIdx >= 0) {
                                    val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                    val incTime = (vals[tmIdx] as? Number)?.toLong() ?: 0L
                                    val curTime = existingStatusManga?.get(gId) ?: 0L
                                    if (incTime < curTime) {
                                        skipRow = true
                                    } else if (gId > 0L && existingStatusManga != null) {
                                        existingStatusManga[gId] = incTime
                                    }
                                }
                            }
                            "Gallery" -> {
                                val idIdx = cols.indexOf("idGallery")
                                val pgIdx = cols.indexOf("pages")
                                if (idIdx >= 0) {
                                    val gId = (vals[idIdx] as? Number)?.toLong() ?: -1L
                                    val incLen = if (pgIdx >= 0) (vals[pgIdx] as? String)?.length ?: 0 else 0
                                    val curLen = existingGalleryPagesLen?.get(gId)
                                    if (curLen != null) {
                                        if (curLen >= incLen) {
                                            useInsertIgnore = true
                                        } else if (gId > 0L && existingGalleryPagesLen != null) {
                                            existingGalleryPagesLen[gId] = incLen
                                        }
                                    } else if (gId > 0L && existingGalleryPagesLen != null) {
                                        existingGalleryPagesLen[gId] = incLen
                                    }
                                }
                            }
                        }
                    }

                    if (!skipRow) {
                        val verb = if (useInsertIgnore) "INSERT OR IGNORE" else "INSERT OR REPLACE"
                        chunkBySig.getOrPut(verb to cols) { ArrayList() }.add(vals)
                        bufferedRows++
                        if (bufferedRows >= BATCH_FLUSH_ROWS) {
                            flushChunk()
                        }
                    }
                }
            } else {
                reader.skipValue()
            }
            reader.skipWhitespace()
            val next = reader.peek()
            if (next == ','.code) {
                reader.consume()
                continue
            }
            if (next == ']'.code) {
                reader.consume()
            }
            break
        }
        flushChunk()
    }

    private fun preloadLongMap(
        tx: MetaSqliteDb,
        table: String,
        keyCol: String,
        valCol: String
    ): HashMap<Long, Long> {
        val map = HashMap<Long, Long>()
        runCatching {
            tx.query("SELECT `$keyCol`, `$valCol` FROM `$table`") { row ->
                map[row.getLong(0)] = row.getLong(1)
            }
        }
        return map
    }

    private fun preloadGalleryPagesLength(tx: MetaSqliteDb): HashMap<Long, Int> {
        val map = HashMap<Long, Int>()
        runCatching {
            tx.query("SELECT `idGallery`, LENGTH(`pages`) FROM `Gallery`") { row ->
                map[row.getLong(0)] = row.getInt(1)
            }
        }
        return map
    }

    private fun preloadExistingTagFlags(tx: MetaSqliteDb): HashMap<Long, Long> {
        val map = HashMap<Long, Long>()
        runCatching {
            tx.query("SELECT `idTag`, `status`, `online` FROM `Tags` WHERE `status` != 0 OR `online` != 0") { row ->
                val status = row.getLong(1) and 0xFFL
                val online = row.getLong(2) and 0xFFL
                map[row.getLong(0)] = (status shl 8) or online
            }
        }
        return map
    }

    private fun readRowObject(
        reader: JsonTokenStream,
        tableSchema: LinkedHashMap<String, ColumnSchema>
    ): Pair<ArrayList<String>, ArrayList<Any?>> {
        reader.expect('{'.code)
        val cols = ArrayList<String>(12)
        val vals = ArrayList<Any?>(12)
        reader.skipWhitespace()
        if (reader.peek() == '}'.code) {
            reader.consume()
            return cols to vals
        }
        while (true) {
            reader.skipWhitespace()
            val colName = reader.readString()
            reader.skipWhitespace()
            reader.expect(':'.code)
            reader.skipWhitespace()
            val sqlArg = reader.readSqlValue()
            if (isSafeIdentifier(colName)) {
                if (tableSchema.isEmpty()) {
                    cols.add(colName)
                    vals.add(sqlArg)
                } else {
                    val colSchema = tableSchema[colName]
                    if (colSchema != null) {
                        cols.add(colName)
                        val normalized = if (sqlArg == null && colSchema.notNull) {
                            colSchema.fallbackDefaultValue()
                        } else {
                            sqlArg
                        }
                        vals.add(normalized)
                    }
                }
            }
            reader.skipWhitespace()
            val next = reader.peek()
            if (next == ','.code) {
                reader.consume()
                continue
            }
            if (next == '}'.code) {
                reader.consume()
            }
            break
        }
        return cols to vals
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

    private class JsonTokenStream(private val source: BufferedSource) {
        private var hasPeeked: Boolean = false
        private var peekedCodePoint: Int = -1
        private val scratch = StringBuilder(128)

        fun peek(): Int {
            if (!hasPeeked) {
                peekedCodePoint = readNextCodePoint()
                hasPeeked = true
            }
            return peekedCodePoint
        }

        fun consume(): Int {
            val cp = peek()
            hasPeeked = false
            return cp
        }

        fun expect(expected: Int) {
            val actual = consume()
            if (actual != expected) {
                error("Malformed Database.json: expected '${expected.toChar()}' but found '$actual'")
            }
        }

        fun skipWhitespace() {
            while (true) {
                when (peek()) {
                    ' '.code, '\n'.code, '\r'.code, '\t'.code -> consume()
                    else -> return
                }
            }
        }

        fun readString(): String {
            expect('"'.code)
            scratch.setLength(0)
            while (true) {
                val cp = consume()
                if (cp < 0) error("Unterminated JSON string in Database.json")
                if (cp == '"'.code) return scratch.toString()
                if (cp == '\\'.code) {
                    val esc = consume()
                    when (esc) {
                        '"'.code -> scratch.append('"')
                        '\\'.code -> scratch.append('\\')
                        '/'.code -> scratch.append('/')
                        'b'.code -> scratch.append('\b')
                        'f'.code -> scratch.append('\u000C')
                        'n'.code -> scratch.append('\n')
                        'r'.code -> scratch.append('\r')
                        't'.code -> scratch.append('\t')
                        'u'.code -> {
                            val codeUnit = readHex4()
                            scratch.append(codeUnit.toChar())
                        }
                        else -> if (esc >= 0) appendCodePoint(scratch, esc)
                    }
                } else {
                    appendCodePoint(scratch, cp)
                }
            }
        }

        fun readSqlValue(): Any? {
            skipWhitespace()
            return when (val cp = peek()) {
                '"'.code -> readString()
                'n'.code -> {
                    readLiteralWord()
                    null
                }
                't'.code -> {
                    readLiteralWord()
                    1
                }
                'f'.code -> {
                    readLiteralWord()
                    0
                }
                '{'.code, '['.code -> {
                    skipValue()
                    null
                }
                else -> {
                    val token = readNumberToken()
                    token.toLongOrNull() ?: token.toDoubleOrNull() ?: token
                }
            }
        }

        fun skipValue() {
            skipWhitespace()
            when (peek()) {
                '"'.code -> readString()
                '{'.code -> {
                    consume()
                    skipWhitespace()
                    if (peek() == '}'.code) {
                        consume()
                        return
                    }
                    while (true) {
                        skipWhitespace()
                        readString()
                        skipWhitespace()
                        expect(':'.code)
                        skipValue()
                        skipWhitespace()
                        if (peek() == ','.code) {
                            consume()
                            continue
                        }
                        if (peek() == '}'.code) consume()
                        return
                    }
                }
                '['.code -> {
                    consume()
                    skipWhitespace()
                    if (peek() == ']'.code) {
                        consume()
                        return
                    }
                    while (true) {
                        skipValue()
                        skipWhitespace()
                        if (peek() == ','.code) {
                            consume()
                            continue
                        }
                        if (peek() == ']'.code) consume()
                        return
                    }
                }
                else -> readNumberOrLiteralToken()
            }
        }

        private fun readLiteralWord(): String {
            scratch.setLength(0)
            while (true) {
                val cp = peek()
                if (cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code) {
                    scratch.append(consume().toChar())
                } else {
                    break
                }
            }
            return scratch.toString()
        }

        private fun readNumberToken(): String {
            scratch.setLength(0)
            while (true) {
                val cp = peek()
                val isNumChar = cp in '0'.code..'9'.code ||
                    cp == '-'.code || cp == '+'.code ||
                    cp == '.'.code || cp == 'e'.code || cp == 'E'.code
                if (isNumChar) {
                    scratch.append(consume().toChar())
                } else {
                    break
                }
            }
            return scratch.toString()
        }

        private fun readNumberOrLiteralToken() {
            while (true) {
                val cp = peek()
                if (cp < 0 || cp == ','.code || cp == '}'.code || cp == ']'.code ||
                    cp == ' '.code || cp == '\n'.code || cp == '\r'.code || cp == '\t'.code
                ) {
                    return
                }
                consume()
            }
        }

        private fun readHex4(): Int {
            var acc = 0
            for (i in 0 until 4) {
                val c = consume()
                val digit = when {
                    c in '0'.code..'9'.code -> c - '0'.code
                    c in 'a'.code..'f'.code -> c - 'a'.code + 10
                    c in 'A'.code..'F'.code -> c - 'A'.code + 10
                    else -> error("Invalid hex escape in Database.json")
                }
                acc = (acc shl 4) or digit
            }
            return acc
        }

        private fun readNextCodePoint(): Int {
            if (source.exhausted()) return -1
            return source.readUtf8CodePoint()
        }

        private fun appendCodePoint(sb: StringBuilder, cp: Int) {
            if (cp <= 0xFFFF) {
                sb.append(cp.toChar())
            } else {
                val v = cp - 0x10000
                sb.append(((v ushr 10) + 0xD800).toChar())
                sb.append(((v and 0x3FF) + 0xDC00).toChar())
            }
        }
    }
}
