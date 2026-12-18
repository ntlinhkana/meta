package com.kana.meta.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.buffer
import okio.use
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSDate
import platform.Foundation.NSLog
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSRecursiveLock
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.darwin.mach_continuous_time
import platform.darwin.mach_timebase_info
import platform.darwin.mach_timebase_info_data_t
import platform.posix.pthread_rwlock_init
import platform.posix.pthread_rwlock_rdlock
import platform.posix.pthread_rwlock_t
import platform.posix.pthread_rwlock_unlock
import platform.posix.pthread_rwlock_wrlock

actual object PlatformTime {
    @OptIn(ExperimentalForeignApi::class)
    private val machTimebase: Pair<ULong, ULong> by lazy {
        memScoped {
            val info = alloc<mach_timebase_info_data_t>()
            if (mach_timebase_info(info.ptr) == 0 && info.denom > 0u) {
                info.numer.toULong() to info.denom.toULong()
            } else {
                1uL to 1uL
            }
        }
    }

    actual fun currentTimeMillis(): Long {
        return (NSDate().timeIntervalSince1970 * 1000.0).toLong()
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun elapsedRealtimeMillis(): Long {
        val ticks = mach_continuous_time()
        val (numer, denom) = machTimebase
        val nanos = ((ticks / denom) * numer) + (((ticks % denom) * numer) / denom)
        return (nanos / 1_000_000uL).toLong()
    }

    actual fun currentLocalClockHHmm(): String {
        val comps = NSCalendar.currentCalendar.components(
            NSCalendarUnitHour or NSCalendarUnitMinute,
            fromDate = NSDate()
        )
        val h = comps.hour.toInt().coerceIn(0, 23)
        val m = comps.minute.toInt().coerceIn(0, 59)
        return "${if (h < 10) "0" else ""}$h:${if (m < 10) "0" else ""}$m"
    }
}

actual object PlatformCalendar {
    actual fun localDateForEpochMillis(epochMillis: Long): PlatformLocalDate {
        val date = NSDate.dateWithTimeIntervalSince1970(epochMillis.toDouble() / 1000.0)
        val comps = NSCalendar.currentCalendar.components(
            NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay,
            fromDate = date
        )
        return PlatformLocalDate(
            year = comps.year.toInt(),
            month = comps.month.toInt(),
            dayOfMonth = comps.day.toInt()
        )
    }
}

actual object PlatformCrypto {
    @OptIn(ExperimentalForeignApi::class)
    actual fun sha256(input: ByteArray): ByteArray {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        digest.usePinned { outPin ->
            if (input.isEmpty()) {
                CC_SHA256(null, 0u, outPin.addressOf(0))
            } else {
                input.usePinned { inPin ->
                    CC_SHA256(inPin.addressOf(0), input.size.toUInt(), outPin.addressOf(0))
                }
            }
        }
        return ByteArray(CC_SHA256_DIGEST_LENGTH) { i -> digest[i].toByte() }
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun sha256File(path: Path): ByteArray {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        val buf = ByteArray(64 * 1024)
        memScoped {
            val ctx = alloc<CC_SHA256_CTX>()
            CC_SHA256_Init(ctx.ptr)
            FileSystem.SYSTEM.source(path).buffer().use { src ->
                while (true) {
                    val read = src.read(buf, 0, buf.size)
                    if (read <= 0) break
                    buf.usePinned { inPin ->
                        CC_SHA256_Update(ctx.ptr, inPin.addressOf(0), read.toUInt())
                    }
                }
            }
            digest.usePinned { outPin ->
                CC_SHA256_Final(outPin.addressOf(0), ctx.ptr)
            }
        }
        return ByteArray(CC_SHA256_DIGEST_LENGTH) { i -> digest[i].toByte() }
    }
}

actual class PlatformLock actual constructor() {
    private val delegate = NSRecursiveLock()

    actual fun lock() {
        delegate.lock()
    }

    actual fun unlock() {
        delegate.unlock()
    }
}

@OptIn(ExperimentalForeignApi::class)
actual class PlatformReadWriteLock actual constructor() {
    private val rwlock: pthread_rwlock_t = nativeHeap.alloc<pthread_rwlock_t>().also {
        pthread_rwlock_init(it.ptr, null)
    }

    actual fun readLock() {
        pthread_rwlock_rdlock(rwlock.ptr)
    }

    actual fun readUnlock() {
        pthread_rwlock_unlock(rwlock.ptr)
    }

    actual fun writeLock() {
        pthread_rwlock_wrlock(rwlock.ptr)
    }

    actual fun writeUnlock() {
        pthread_rwlock_unlock(rwlock.ptr)
    }
}

actual object PlatformLog {
    actual fun d(tag: String, message: String) {
        NSLog("D/%s: %s", tag, message)
    }

    actual fun i(tag: String, message: String) {
        NSLog("I/%s: %s", tag, message)
    }

    actual fun w(tag: String, message: String, throwable: Throwable?) {
        val suffix = throwable?.message?.let { " ($it)" }.orEmpty()
        NSLog("W/%s: %s%s", tag, message, suffix)
    }

    actual fun e(tag: String, message: String, throwable: Throwable?) {
        val suffix = throwable?.message?.let { " ($it)" }.orEmpty()
        NSLog("E/%s: %s%s", tag, message, suffix)
    }
}

actual object PlatformCpu {
    actual val coreCount: Int
        get() = NSProcessInfo.processInfo.processorCount.toInt().coerceAtLeast(1)
}

actual fun classifyPlatformNetworkError(error: Throwable): NetworkErrorKind {
    var cur: Throwable? = error
    var depth = 0
    while (cur != null && depth < 8) {
        val msg = cur.message?.lowercase().orEmpty()
        val cls = cur::class.simpleName?.lowercase().orEmpty()
        when {
            msg.contains("nsurlerrordomain") && (msg.contains("-1003") || msg.contains("-1006")) ->
                return NetworkErrorKind.DNS_FAILURE
            msg.contains("cannot find host") || msg.contains("hostname could not be found") || msg.contains("dns") ->
                return NetworkErrorKind.DNS_FAILURE
            msg.contains("-1001") || msg.contains("timed out") || msg.contains("timeout") || cls.contains("timeout") ->
                return NetworkErrorKind.TIMEOUT
            msg.contains("-1200") || msg.contains("-1201") || msg.contains("-1202") || msg.contains("-1206") ||
                msg.contains("ssl") || msg.contains("tls") || msg.contains("certificate") ->
                return NetworkErrorKind.TLS_ERROR
            msg.contains("-1004") || msg.contains("-1005") || msg.contains("-1009") ||
                msg.contains("connection was lost") || msg.contains("could not connect") ||
                msg.contains("connection reset") || msg.contains("connection refused") ||
                msg.contains("offline") ->
                return NetworkErrorKind.CONNECTION_RESET
        }
        val next = cur.cause
        if (next === cur) break
        cur = next
        depth++
    }
    return if (error is IOException) NetworkErrorKind.IO_GENERIC else NetworkErrorKind.OTHER
}
