package com.kana.meta.platform

import okio.Path
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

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
    fun elapsedRealtimeMillis(): Long
    fun currentLocalClockHHmm(): String
}

data class PlatformLocalDate(
    val year: Int,
    val month: Int,
    val dayOfMonth: Int
) : Comparable<PlatformLocalDate> {
    override fun compareTo(other: PlatformLocalDate): Int {
        if (year != other.year) return year.compareTo(other.year)
        if (month != other.month) return month.compareTo(other.month)
        return dayOfMonth.compareTo(other.dayOfMonth)
    }

    fun toEpochDay(): Long {
        val y = year.toLong() - (if (month <= 2) 1L else 0L)
        val era = (if (y >= 0L) y else y - 399L) / 400L
        val yoe = y - era * 400L
        val doy = (153L * (month + (if (month > 2) -3L else 9L)) + 2L) / 5L + dayOfMonth - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146097L + doe - 719468L
    }

    fun minusDays(days: Long): PlatformLocalDate = fromEpochDay(toEpochDay() - days)

    fun minusYears(years: Long): PlatformLocalDate {
        val targetYear = (year.toLong() - years).toInt()
        val maxDay = daysInMonth(targetYear, month)
        return PlatformLocalDate(targetYear, month, dayOfMonth.coerceAtMost(maxDay))
    }

    companion object {
        fun fromEpochDay(epochDay: Long): PlatformLocalDate {
            val z = epochDay + 719468L
            val era = (if (z >= 0L) z else z - 146096L) / 146097L
            val doe = z - era * 146097L
            val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
            val y = yoe + era * 400L
            val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
            val mp = (5L * doy + 2L) / 153L
            val d = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
            val m = (mp + (if (mp < 10L) 3L else -9L)).toInt()
            return PlatformLocalDate((y + (if (m <= 2) 1L else 0L)).toInt(), m, d)
        }

        private fun daysInMonth(year: Int, month: Int): Int = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if ((year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)) 29 else 28
            else -> 30
        }
    }
}

expect object PlatformCalendar {
    fun localDateForEpochMillis(epochMillis: Long): PlatformLocalDate
}

expect object PlatformCrypto {
    fun sha256(input: ByteArray): ByteArray
    fun sha256File(path: Path): ByteArray
}

expect class PlatformLock() {
    fun lock()
    fun unlock()
}

@OptIn(ExperimentalContracts::class)
inline fun <T> PlatformLock.withLock(block: () -> T): T {
    contract {
        callsInPlace(block, InvocationKind.EXACTLY_ONCE)
    }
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

@OptIn(ExperimentalContracts::class)
inline fun <T> PlatformReadWriteLock.withReadLock(block: () -> T): T {
    contract {
        callsInPlace(block, InvocationKind.EXACTLY_ONCE)
    }
    readLock()
    return try {
        block()
    } finally {
        readUnlock()
    }
}

@OptIn(ExperimentalContracts::class)
inline fun <T> PlatformReadWriteLock.withWriteLock(block: () -> T): T {
    contract {
        callsInPlace(block, InvocationKind.EXACTLY_ONCE)
    }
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
