package com.kana.meta.platform

import okio.Path
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import kotlin.concurrent.Volatile

actual object MetaSqliteDriver {
    actual fun open(path: Path): MetaSqliteDb {
        val file = File(path.toString())
        file.parentFile?.mkdirs()
        val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        return try {
            JvmSqliteDb(conn)
        } catch (t: Throwable) {
            runCatching { conn.close() }
            throw t
        }
    }
}

private class JvmSqliteDb(private val conn: Connection) : MetaSqliteDb {
    private val lock = PlatformLock()
    private var txDepth: Int = 0
    @Volatile
    private var closed: Boolean = false

    init {
        exec("PRAGMA journal_mode = DELETE")
        exec("PRAGMA busy_timeout = 5000")
        exec("PRAGMA foreign_keys = OFF")
        exec("PRAGMA temp_store = MEMORY")
        exec("PRAGMA cache_size = -8192")
    }

    override fun exec(sql: String, args: List<Any?>) {
        lock.withLock {
            check(!closed) { "SQLite database is closed" }
            if (args.isEmpty()) {
                conn.createStatement().use { st -> st.execute(sql) }
            } else {
                conn.prepareStatement(sql).use { ps ->
                    bindAll(ps, args)
                    ps.executeUpdate()
                }
            }
        }
    }

    override fun query(sql: String, args: List<Any?>, onRow: (MetaSqliteRow) -> Unit) {
        lock.withLock {
            check(!closed) { "SQLite database is closed" }
            conn.prepareStatement(sql).use { ps ->
                bindAll(ps, args)
                ps.executeQuery().use { rs ->
                    val meta = rs.metaData
                    val colCount = meta.columnCount
                    val colNames = Array(colCount) { i -> meta.getColumnLabel(i + 1) }
                    val nameMap = HashMap<String, Int>(colCount * 2)
                    for (i in 0 until colCount) {
                        nameMap[colNames[i]] = i
                        nameMap[colNames[i].lowercase()] = i
                    }
                    val row = JvmSqliteRow(rs, colNames, nameMap)
                    while (rs.next()) {
                        onRow(row)
                    }
                }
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
        check(!closed) { "SQLite database is closed" }
        val depth = txDepth
        if (depth == 0) {
            conn.autoCommit = false
            txDepth = 1
            var committed = false
            try {
                val res = block(this)
                conn.commit()
                committed = true
                res
            } catch (t: Throwable) {
                runCatching { conn.rollback() }
                throw t
            } finally {
                txDepth = 0
                if (!committed || !conn.autoCommit) {
                    runCatching { conn.autoCommit = true }
                }
            }
        } else {
            val sp = "meta_sp_$depth"
            exec("SAVEPOINT $sp")
            txDepth = depth + 1
            var released = false
            try {
                val res = block(this)
                exec("RELEASE SAVEPOINT $sp")
                released = true
                res
            } finally {
                txDepth = depth
                if (!released && !closed) {
                    runCatching {
                        exec("ROLLBACK TO SAVEPOINT $sp")
                        exec("RELEASE SAVEPOINT $sp")
                    }
                }
            }
        }
    }

    override fun prepareBatch(sql: String, block: (MetaSqlitePreparedStatement) -> Unit) {
        lock.withLock {
            check(!closed) { "SQLite database is closed" }
            conn.prepareStatement(sql).use { ps ->
                val stmt = object : MetaSqlitePreparedStatement {
                    override fun execute(args: List<Any?>) {
                        executeReturningChanges(args)
                    }

                    override fun executeReturningChanges(args: List<Any?>): Int {
                        check(!closed) { "SQLite database is closed" }
                        ps.clearParameters()
                        bindAll(ps, args)
                        return ps.executeUpdate()
                    }
                }
                block(stmt)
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
            runCatching { conn.close() }
        }
    }

    private fun bindAll(ps: PreparedStatement, args: List<Any?>) {
        for (i in args.indices) {
            val idx = i + 1
            when (val v = args[i]) {
                null -> ps.setNull(idx, Types.NULL)
                is Int -> ps.setInt(idx, v)
                is Long -> ps.setLong(idx, v)
                is Double -> ps.setDouble(idx, v)
                is Float -> ps.setDouble(idx, v.toDouble())
                is Boolean -> ps.setInt(idx, if (v) 1 else 0)
                is ByteArray -> ps.setBytes(idx, v)
                else -> ps.setString(idx, v.toString())
            }
        }
    }
}

private class JvmSqliteRow(
    private val rs: ResultSet,
    private val names: Array<String>,
    private val nameMap: Map<String, Int>
) : MetaSqliteRow {
    override val columnCount: Int get() = names.size

    override fun columnName(index: Int): String = names[index]

    override fun columnType(index: Int): SqliteColumnType {
        val obj = rs.getObject(index + 1) ?: return SqliteColumnType.NULL
        return when (obj) {
            is Int, is Long, is Short, is Byte -> SqliteColumnType.INTEGER
            is Float, is Double -> SqliteColumnType.FLOAT
            is ByteArray -> SqliteColumnType.BLOB
            else -> SqliteColumnType.TEXT
        }
    }

    override fun isNull(index: Int): Boolean = rs.getObject(index + 1) == null

    override fun getInt(index: Int): Int = rs.getInt(index + 1)

    override fun getLong(index: Int): Long = rs.getLong(index + 1)

    override fun getDouble(index: Int): Double = rs.getDouble(index + 1)

    override fun getString(index: Int): String? = rs.getString(index + 1)

    override fun indexOf(name: String): Int {
        return nameMap[name] ?: nameMap[name.lowercase()] ?: -1
    }
}
