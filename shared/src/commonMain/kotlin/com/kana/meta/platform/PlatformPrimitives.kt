package com.kana.meta.platform

import okio.Path

enum class NetworkErrorKind {
    DNS_FAILURE,
    TIMEOUT,
    TLS_ERROR,
    CONNECTION_RESET,
    IO_GENERIC,
    OTHER
}

expect object PlatformTime {
    fun currentTimeMillis(): Long
}

expect object PlatformCrypto {
    fun sha256(input: ByteArray): ByteArray
    fun sha256File(path: Path): ByteArray
}

expect class PlatformLock() {
    fun lock()
    fun unlock()
}

inline fun <T> PlatformLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}

expect class PlatformReadWriteLock() {
    fun readLock()
    fun readUnlock()
    fun writeLock()
    fun writeUnlock()
}

inline fun <T> PlatformReadWriteLock.withReadLock(block: () -> T): T {
    readLock()
    return try {
        block()
    } finally {
        readUnlock()
    }
}

inline fun <T> PlatformReadWriteLock.withWriteLock(block: () -> T): T {
    writeLock()
    return try {
        block()
    } finally {
        writeUnlock()
    }
}

expect object PlatformLog {
    fun d(tag: String, message: String)
    fun i(tag: String, message: String)
    fun w(tag: String, message: String, throwable: Throwable? = null)
    fun e(tag: String, message: String, throwable: Throwable? = null)
}

expect object PlatformCpu {
    val coreCount: Int
}

expect fun classifyPlatformNetworkError(error: Throwable): NetworkErrorKind

fun PlatformCrypto.sha256Hex(input: ByteArray): String = sha256(input).toLowerHexString()

fun PlatformCrypto.sha256FileHex(path: Path): String = sha256File(path).toLowerHexString()

fun ByteArray.toLowerHexString(): String {
    val chars = "0123456789abcdef"
    val sb = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        sb.append(chars[v ushr 4])
        sb.append(chars[v and 0x0F])
    }
    return sb.toString()
}
