package com.kana.meta.data.storage

import com.kana.meta.platform.MetaSqliteDb
import okio.BufferedSource
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

object BackupDatabaseStreamReader {
    private const val BATCH_FLUSH_ROWS: Int = 2000

    fun importDatabaseFile(
        fs: FileSystem,
        dbJsonPath: Path,
        tx: MetaSqliteDb,
        allowedTables: List<String>
    ): Int {
        val allowedSet = allowedTables.toSet()
        return fs.source(dbJsonPath).buffer().use { source ->
            val reader = JsonTokenStream(source)
            reader.skipWhitespace()
            if (reader.peek() != '{'.code) return@use 0
            reader.consume()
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
                if (tableName in allowedSet && reader.peek() == '['.code) {
                    importTableArray(reader, tx, tableName)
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

    private fun importTableArray(
        reader: JsonTokenStream,
        tx: MetaSqliteDb,
        tableName: String
    ) {
        reader.expect('['.code)
        tx.exec("DELETE FROM `$tableName`")
        val chunkByCols = LinkedHashMap<List<String>, ArrayList<ArrayList<Any?>>>()
        var bufferedRows = 0

        fun flushChunk() {
            if (bufferedRows == 0) return
            for ((cols, rowValuesList) in chunkByCols) {
                val colSql = cols.joinToString(",") { "`$it`" }
                val placeholders = cols.joinToString(",") { "?" }
                val sql = "INSERT OR REPLACE INTO `$tableName`($colSql) VALUES($placeholders)"
                tx.prepareBatch(sql) { stmt ->
                    for (args in rowValuesList) {
                        stmt.execute(args)
                    }
                }
            }
            chunkByCols.clear()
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
                val row = readRowObject(reader)
                if (row.first.isNotEmpty()) {
                    chunkByCols.getOrPut(row.first) { ArrayList() }.add(row.second)
                    bufferedRows++
                    if (bufferedRows >= BATCH_FLUSH_ROWS) {
                        flushChunk()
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

    private fun readRowObject(reader: JsonTokenStream): Pair<List<String>, ArrayList<Any?>> {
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
            cols.add(colName)
            vals.add(sqlArg)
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
