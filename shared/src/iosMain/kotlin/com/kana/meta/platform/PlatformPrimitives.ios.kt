package com.kana.meta.platform

import com.kana.meta.platform.iosnet.meta_net_continuous_realtime_ms
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner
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
import platform.Foundation.NSLog
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSRecursiveLock
import platform.posix.CLOCK_REALTIME
import platform.posix.clock_gettime
import platform.posix.localtime_r
import platform.posix.pthread_rwlock_destroy
import platform.posix.pthread_rwlock_init
import platform.posix.pthread_rwlock_rdlock
import platform.posix.pthread_rwlock_t
import platform.posix.pthread_rwlock_unlock
import platform.posix.pthread_rwlock_wrlock
import platform.posix.time_tVar
import platform.posix.timespec
import platform.posix.tm

actual object PlatformTime {
    @OptIn(ExperimentalForeignApi::class)
    actual fun currentTimeMillis(): Long = memScoped {
        val ts = alloc<timespec>()
        if (clock_gettime(CLOCK_REALTIME.toUInt(), ts.ptr) != 0) {
            0L
        } else {
            ts.tv_sec * 1000L + (ts.tv_nsec / 1_000_000L)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun elapsedRealtimeMillis(): Long {
        return meta_net_continuous_realtime_ms()
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun currentLocalClockHHmm(): String = memScoped {
        val ts = alloc<timespec>()
        clock_gettime(CLOCK_REALTIME.toUInt(), ts.ptr)
        val t = alloc<time_tVar>()
        t.value = ts.tv_sec
        val outTm = alloc<tm>()
        localtime_r(t.ptr, outTm.ptr)
        val h = outTm.tm_hour.coerceIn(0, 23)
        val m = outTm.tm_min.coerceIn(0, 59)
        "${if (h < 10) "0" else ""}$h:${if (m < 10) "0" else ""}$m"
    }
}

actual object PlatformCalendar {
    @OptIn(ExperimentalForeignApi::class)
    actual fun localDateForEpochMillis(epochMillis: Long): PlatformLocalDate = memScoped {
        val t = alloc<time_tVar>()
        t.value = if (epochMillis >= 0L) epochMillis / 1000L else (epochMillis - 999L) / 1000L
        val outTm = alloc<tm>()
        localtime_r(t.ptr, outTm.ptr)
        PlatformLocalDate(
            year = outTm.tm_year + 1900,
            month = outTm.tm_mon + 1,
            dayOfMonth = outTm.tm_mday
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

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
actual class PlatformReadWriteLock actual constructor() {
    private val rwlockPtr: CPointer<pthread_rwlock_t> = nativeHeap.alloc<pthread_rwlock_t>().let { allocated ->
        val rc = pthread_rwlock_init(allocated.ptr, null)
        if (rc != 0) {
            nativeHeap.free(allocated.ptr)
            error("pthread_rwlock_init failed: $rc")
        }
        allocated.ptr
    }

    @Suppress("unused")
    private val cleaner = createCleaner(rwlockPtr) { ptr ->
        pthread_rwlock_destroy(ptr)
        nativeHeap.free(ptr)
    }

    actual fun readLock() {
        pthread_rwlock_rdlock(rwlockPtr)
    }

    actual fun readUnlock() {
        pthread_rwlock_unlock(rwlockPtr)
    }

    actual fun writeLock() {
        pthread_rwlock_wrlock(rwlockPtr)
    }

    actual fun writeUnlock() {
        pthread_rwlock_unlock(rwlockPtr)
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
