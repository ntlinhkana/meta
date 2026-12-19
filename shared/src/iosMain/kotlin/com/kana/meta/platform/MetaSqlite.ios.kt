package com.kana.meta.platform

import cnames.structs.sqlite3
import cnames.structs.sqlite3_stmt
import com.kana.meta.platform.sqlite3.SQLITE_BLOB
import com.kana.meta.platform.sqlite3.SQLITE_DONE
import com.kana.meta.platform.sqlite3.SQLITE_FLOAT
import com.kana.meta.platform.sqlite3.SQLITE_INTEGER
import com.kana.meta.platform.sqlite3.SQLITE_NULL
import com.kana.meta.platform.sqlite3.SQLITE_OK
import com.kana.meta.platform.sqlite3.SQLITE_OPEN_CREATE
import com.kana.meta.platform.sqlite3.SQLITE_OPEN_FULLMUTEX
import com.kana.meta.platform.sqlite3.SQLITE_OPEN_READWRITE
import com.kana.meta.platform.sqlite3.SQLITE_ROW
import com.kana.meta.platform.sqlite3.sqlite3_bind_blob
import com.kana.meta.platform.sqlite3.sqlite3_bind_double
import com.kana.meta.platform.sqlite3.sqlite3_bind_int64
import com.kana.meta.platform.sqlite3.sqlite3_bind_null
import com.kana.meta.platform.sqlite3.sqlite3_bind_text
import com.kana.meta.platform.sqlite3.sqlite3_changes
import com.kana.meta.platform.sqlite3.sqlite3_clear_bindings
import com.kana.meta.platform.sqlite3.sqlite3_close_v2
import com.kana.meta.platform.sqlite3.sqlite3_column_count
import com.kana.meta.platform.sqlite3.sqlite3_column_double
import com.kana.meta.platform.sqlite3.sqlite3_column_int
import com.kana.meta.platform.sqlite3.sqlite3_column_int64
import com.kana.meta.platform.sqlite3.sqlite3_column_name
import com.kana.meta.platform.sqlite3.sqlite3_column_text
import com.kana.meta.platform.sqlite3.sqlite3_column_type
import com.kana.meta.platform.sqlite3.sqlite3_errmsg
import com.kana.meta.platform.sqlite3.sqlite3_finalize
import com.kana.meta.platform.sqlite3.sqlite3_get_autocommit
import com.kana.meta.platform.sqlite3.sqlite3_open_v2
import com.kana.meta.platform.sqlite3.sqlite3_prepare_v2
import com.kana.meta.platform.sqlite3.sqlite3_reset
import com.kana.meta.platform.sqlite3.sqlite3_step
import kotlin.concurrent.Volatile
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.Path
import platform.Foundation.NSFileManager

@OptIn(ExperimentalForeignApi::class)
actual object MetaSqliteDriver {
    actual fun open(path: Path): MetaSqliteDb {
        path.parent?.let { parent ->
            NSFileManager.defaultManager.createDirectoryAtPath(
                parent.toString(),
                withIntermediateDirectories = true,
                attributes = null,
                error = null
            )
        }
        val dbPtr = memScoped {
            val outPtr = alloc<CPointerVar<sqlite3>>()
            val flags = SQLITE_OPEN_READWRITE or SQLITE_OPEN_CREATE or SQLITE_OPEN_FULLMUTEX or 0x00300000
            val rc = sqlite3_open_v2(path.toString(), outPtr.ptr, flags, null)
            val ptr = outPtr.value
            if (rc != SQLITE_OK || ptr == null) {
                val msg = ptr?.let { sqlite3_errmsg(it)?.toKString() } ?: "rc=$rc"
                if (ptr != null) sqlite3_close_v2(ptr)
                error("Failed to open SQLite database at $path: $msg")
            }
            ptr
        }
        return try {
            IosSqliteDb(dbPtr)
        } catch (t: Throwable) {
            sqlite3_close_v2(dbPtr)
            throw t
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosSqliteDb(private val db: CPointer<sqlite3>) : MetaSqliteDb {
    private val lock = PlatformLock()
    private var txDepth: Int = 0
    @Volatile
    private var closed: Boolean = false
    private val transientDestructor: CPointer<CFunction<(COpaquePointer?) -> Unit>>? =
        (-1L).toCPointer()

    init {
        val physBytes = platform.Foundation.NSProcessInfo.processInfo.physicalMemory
        val cacheSizeKib = if (physBytes in 1uL..(4uL * 1024uL * 1024uL * 1024uL)) -4096 else -8192
        exec("PRAGMA journal_mode = DELETE")
        exec("PRAGMA busy_timeout = 5000")
        exec("PRAGMA foreign_keys = OFF")
        exec("PRAGMA temp_store = MEMORY")
        exec("PRAGMA cache_size = $cacheSizeKib")
    }

    override fun exec(sql: String, args: List<Any?>) {
        lock.withLock {
            ensureOpen()
            val stmt = prepare(sql)
            try {
                bindAll(stmt, args)
                var rc = sqlite3_step(stmt)
                while (rc == SQLITE_ROW) {
                    rc = sqlite3_step(stmt)
                }
                if (rc != SQLITE_DONE) {
                    throw SqliteNativeException("SQLite exec failed ($rc): ${lastError()} for SQL: $sql")
                }
            } finally {
                sqlite3_finalize(stmt)
            }
        }
    }

    override fun query(sql: String, args: List<Any?>, onRow: (MetaSqliteRow) -> Unit) {
        lock.withLock {
            ensureOpen()
            val stmt = prepare(sql)
            try {
                bindAll(stmt, args)
                val colCount = sqlite3_column_count(stmt)
                val row = IosSqliteRow(stmt, colCount)
                while (true) {
                    val rc = sqlite3_step(stmt)
                    if (rc == SQLITE_ROW) {
                        onRow(row)
                    } else if (rc == SQLITE_DONE) {
                        break
                    } else {
                        throw SqliteNativeException("SQLite query failed ($rc): ${lastError()} for SQL: $sql")
                    }
                }
            } finally {
                sqlite3_finalize(stmt)
            }
        }
    }

    override fun querySingleInt(sql: String, args: List<Any?>): Int? {
        var found: Int? = null
        query(sql, args) { row ->
            if (found == null && !row.isNull(0)) {
                found = row.getInt(0)
            }
        }
        return found
    }

    override fun querySingleString(sql: String, args: List<Any?>): String? {
        var found: String? = null
        query(sql, args) { row ->
            if (found == null && !row.isNull(0)) {
                found = row.getString(0)
            }
        }
        return found
    }

    override fun <T> transaction(block: (MetaSqliteDb) -> T): T = lock.withLock {
        ensureOpen()
        val depth = txDepth
        val savepointName = if (depth > 0) "meta_sp_$depth" else null
        if (savepointName == null) {
            exec("BEGIN IMMEDIATE")
        } else {
            exec("SAVEPOINT $savepointName")
        }
        txDepth = depth + 1
        var committed = false
        try {
            val res = block(this)
            if (savepointName == null) {
                exec("COMMIT")
            } else {
                exec("RELEASE SAVEPOINT $savepointName")
            }
            committed = true
            res
        } finally {
            txDepth = depth
            if (!committed && !closed && sqlite3_get_autocommit(db) == 0) {
                if (savepointName == null) {
                    runCatching { exec("ROLLBACK") }
                } else {
                    runCatching {
                        exec("ROLLBACK TO SAVEPOINT $savepointName")
                        exec("RELEASE SAVEPOINT $savepointName")
                    }
                }
            }
        }
    }

    override fun prepareBatch(sql: String, block: (MetaSqlitePreparedStatement) -> Unit) {
        lock.withLock {
            ensureOpen()
            val stmt = prepare(sql)
            try {
                val prepared = object : MetaSqlitePreparedStatement {
                    override fun execute(args: List<Any?>) {
                        executeReturningChanges(args)
                    }

                    override fun executeReturningChanges(args: List<Any?>): Int {
                        ensureOpen()
                        try {
                            bindAll(stmt, args)
                            val rc = sqlite3_step(stmt)
                            if (rc != SQLITE_DONE && rc != SQLITE_ROW) {
                                throw SqliteNativeException("SQLite batch step failed ($rc): ${lastError()}")
                            }
                            return sqlite3_changes(db)
                        } finally {
                            sqlite3_reset(stmt)
                            sqlite3_clear_bindings(stmt)
                        }
                    }
                }
                block(prepared)
            } finally {
                sqlite3_finalize(stmt)
            }
        }
    }

    override fun shrinkMemory() {
        lock.withLock {
            if (closed) return
            runCatching { exec("PRAGMA shrink_memory") }
        }
    }

    override fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            sqlite3_close_v2(db)
        }
    }

    private fun ensureOpen() {
        if (closed) {
            throw SqliteNativeException("SQLite database is closed")
        }
    }

    private fun prepare(sql: String): CPointer<sqlite3_stmt> = memScoped {
        ensureOpen()
        val stmtPtr = alloc<CPointerVar<sqlite3_stmt>>()
        val rc = sqlite3_prepare_v2(db, sql, -1, stmtPtr.ptr, null)
        val stmt = stmtPtr.value
        if (rc != SQLITE_OK || stmt == null) {
            throw SqliteNativeException("SQLite prepare failed ($rc): ${lastError()} for SQL: $sql")
        }
        stmt
    }

    private fun bindAll(stmt: CPointer<sqlite3_stmt>, args: List<Any?>) {
        for (i in args.indices) {
            val idx = i + 1
            val rc = when (val v = args[i]) {
                null -> sqlite3_bind_null(stmt, idx)
                is Int -> sqlite3_bind_int64(stmt, idx, v.toLong())
                is Long -> sqlite3_bind_int64(stmt, idx, v)
                is Double -> sqlite3_bind_double(stmt, idx, v)
                is Float -> sqlite3_bind_double(stmt, idx, v.toDouble())
                is Boolean -> sqlite3_bind_int64(stmt, idx, if (v) 1L else 0L)
                is ByteArray -> {
                    if (v.isEmpty()) {
                        sqlite3_bind_blob(stmt, idx, null, 0, transientDestructor)
                    } else {
                        v.usePinned { pinned ->
                            sqlite3_bind_blob(stmt, idx, pinned.addressOf(0), v.size, transientDestructor)
                        }
                    }
                }
                else -> {
                    val str = v.toString()
                    sqlite3_bind_text(stmt, idx, str, -1, transientDestructor)
                }
            }
            if (rc != SQLITE_OK) {
                throw SqliteNativeException("SQLite bind failed at index $idx ($rc): ${lastError()}")
            }
        }
    }

    private fun lastError(): String = sqlite3_errmsg(db)?.toKString() ?: "unknown error"
}

@OptIn(ExperimentalForeignApi::class)
private class IosSqliteRow(
    private val stmt: CPointer<sqlite3_stmt>,
    override val columnCount: Int
) : MetaSqliteRow {
    private var cachedNames: Array<String>? = null
    private var cachedNameMap: Map<String, Int>? = null

    private fun ensureNames(): Array<String> {
        cachedNames?.let { return it }
        val built = Array(columnCount) { i ->
            sqlite3_column_name(stmt, i)?.toKString().orEmpty()
        }
        cachedNames = built
        return built
    }

    private fun ensureNameMap(): Map<String, Int> {
        cachedNameMap?.let { return it }
        val names = ensureNames()
        val built = HashMap<String, Int>(columnCount * 2)
        for (i in 0 until columnCount) {
            built[names[i]] = i
            built[names[i].lowercase()] = i
        }
        cachedNameMap = built
        return built
    }

    override fun columnName(index: Int): String = ensureNames()[index]

    override fun columnType(index: Int): SqliteColumnType = when (sqlite3_column_type(stmt, index)) {
        SQLITE_INTEGER -> SqliteColumnType.INTEGER
        SQLITE_FLOAT -> SqliteColumnType.FLOAT
        SQLITE_BLOB -> SqliteColumnType.BLOB
        SQLITE_NULL -> SqliteColumnType.NULL
        else -> SqliteColumnType.TEXT
    }

    override fun isNull(index: Int): Boolean = sqlite3_column_type(stmt, index) == SQLITE_NULL

    override fun getInt(index: Int): Int = sqlite3_column_int(stmt, index)

    override fun getLong(index: Int): Long = sqlite3_column_int64(stmt, index)

    override fun getDouble(index: Int): Double = sqlite3_column_double(stmt, index)

    override fun getString(index: Int): String? {
        if (isNull(index)) return null
        val ptr = sqlite3_column_text(stmt, index) ?: return ""
        return ptr.reinterpret<kotlinx.cinterop.ByteVar>().toKString()
    }

    override fun indexOf(name: String): Int {
        val map = ensureNameMap()
        return map[name] ?: map[name.lowercase()] ?: -1
    }
}

class SqliteNativeException(message: String) : RuntimeException(message)
