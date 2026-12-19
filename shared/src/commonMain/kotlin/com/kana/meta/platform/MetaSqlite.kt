package com.kana.meta.platform

import okio.Path

enum class SqliteColumnType {
    NULL,
    INTEGER,
    FLOAT,
    TEXT,
    BLOB
}

interface MetaSqliteRow {
    val columnCount: Int
    fun columnName(index: Int): String
    fun columnType(index: Int): SqliteColumnType
    fun isNull(index: Int): Boolean
    fun getInt(index: Int): Int
    fun getLong(index: Int): Long
    fun getDouble(index: Int): Double
    fun getString(index: Int): String?
    fun indexOf(name: String): Int
}

interface MetaSqlitePreparedStatement {
    fun execute(args: List<Any?>)
    fun executeReturningChanges(args: List<Any?> = emptyList()): Int
}

interface MetaSqliteDb {
    fun exec(sql: String, args: List<Any?> = emptyList())
    fun query(sql: String, args: List<Any?> = emptyList(), onRow: (MetaSqliteRow) -> Unit)
    fun querySingleInt(sql: String, args: List<Any?> = emptyList()): Int?
    fun querySingleString(sql: String, args: List<Any?> = emptyList()): String?
    fun <T> transaction(block: (MetaSqliteDb) -> T): T
    fun prepareBatch(sql: String, block: (MetaSqlitePreparedStatement) -> Unit)
    fun shrinkMemory() {}
    fun close()
}

expect object MetaSqliteDriver {
    fun open(path: Path): MetaSqliteDb
}
