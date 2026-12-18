package com.kana.meta.platform

import okio.FileSystem
import okio.IOException
import okio.Path
import okio.buffer
import okio.use
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.net.ssl.SSLException

actual object PlatformTime {
    actual fun currentTimeMillis(): Long = System.currentTimeMillis()
    actual fun elapsedRealtimeMillis(): Long = System.nanoTime() / 1_000_000L
    actual fun currentLocalClockHHmm(): String {
        val cal = Calendar.getInstance()
        val h = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        val m = cal.get(Calendar.MINUTE).coerceIn(0, 59)
        return "${if (h < 10) "0" else ""}$h:${if (m < 10) "0" else ""}$m"
    }
}

actual object PlatformCalendar {
    actual fun localDateForEpochMillis(epochMillis: Long): PlatformLocalDate {
        val cal = Calendar.getInstance()
        cal.timeInMillis = epochMillis
        return PlatformLocalDate(
            year = cal.get(Calendar.YEAR),
            month = cal.get(Calendar.MONTH) + 1,
            dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
        )
    }
}

actual object PlatformCrypto {
    actual fun sha256(input: ByteArray): ByteArray {
        return MessageDigest.getInstance("SHA-256").digest(input)
    }

    actual fun sha256File(path: Path): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileSystem.SYSTEM.source(path).buffer().use { src ->
            while (true) {
                val read = src.read(buf, 0, buf.size)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest()
    }
}

actual class PlatformLock actual constructor() {
    private val delegate = ReentrantLock()

    actual fun lock() {
        delegate.lock()
    }

    actual fun unlock() {
        delegate.unlock()
    }
}

actual class PlatformReadWriteLock actual constructor() {
    private val delegate = ReentrantReadWriteLock()

    actual fun readLock() {
        delegate.readLock().lock()
    }

    actual fun readUnlock() {
        delegate.readLock().unlock()
    }

    actual fun writeLock() {
        delegate.writeLock().lock()
    }

    actual fun writeUnlock() {
        delegate.writeLock().unlock()
    }
}

actual object PlatformLog {
    actual fun d(tag: String, message: String) {
        runCatching { println("D/$tag: $message") }
    }

    actual fun i(tag: String, message: String) {
        runCatching { println("I/$tag: $message") }
    }

    actual fun w(tag: String, message: String, throwable: Throwable?) {
        runCatching {
            println("W/$tag: $message")
            throwable?.let { println(it.stackTraceToString()) }
        }
    }

    actual fun e(tag: String, message: String, throwable: Throwable?) {
        runCatching {
            println("E/$tag: $message")
            throwable?.let { println(it.stackTraceToString()) }
        }
    }
}

actual object PlatformCpu {
    actual val coreCount: Int
        get() = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
}

actual fun classifyPlatformNetworkError(error: Throwable): NetworkErrorKind {
    var cur: Throwable? = error
    var depth = 0
    while (cur != null && depth < 8) {
        when (cur) {
            is UnknownHostException -> return NetworkErrorKind.DNS_FAILURE
            is SocketTimeoutException -> return NetworkErrorKind.TIMEOUT
            is SSLException -> return NetworkErrorKind.TLS_ERROR
            is ConnectException, is SocketException -> return NetworkErrorKind.CONNECTION_RESET
        }
        val next = cur.cause
        if (next === cur) break
        cur = next
        depth++
    }
    return when {
        error is IOException || error is java.io.IOException -> NetworkErrorKind.IO_GENERIC
        else -> {
            val msg = error.message?.lowercase().orEmpty()
            when {
                msg.contains("timed out") || msg.contains("timeout") -> NetworkErrorKind.TIMEOUT
                msg.contains("unknown host") || msg.contains("unable to resolve host") -> NetworkErrorKind.DNS_FAILURE
                msg.contains("ssl") || msg.contains("tls") || msg.contains("certificate") -> NetworkErrorKind.TLS_ERROR
                msg.contains("connection reset") || msg.contains("connection refused") -> NetworkErrorKind.CONNECTION_RESET
                else -> NetworkErrorKind.OTHER
            }
        }
    }
}
