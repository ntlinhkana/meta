package com.kana.meta.core.util

import android.content.Context
import android.os.Build
import com.kana.meta.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object CrashCaptureHandler {
    const val CRASH_FILE_NAME: String = "meta_last_crash.txt"
    private const val MAX_CRASH_BYTES: Int = 32 * 1024

    @Volatile
    private var installed: Boolean = false

    fun install(context: Context) {
        if (installed) return
        val appContext = context.applicationContext ?: context
        val crashFile = File(appContext.filesDir, CRASH_FILE_NAME)
        synchronized(this) {
            if (installed) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                writeCrashSynchronously(crashFile, thread, throwable)
                previous?.uncaughtException(thread, throwable)
            }
            installed = true
        }
    }

    fun hasLastCrashLog(context: Context): Boolean {
        return try {
            val file = File(context.filesDir, CRASH_FILE_NAME)
            file.isFile && file.length() > 0L
        } catch (_: Throwable) {
            false
        }
    }

    fun readLastCrashLog(context: Context): String? {
        return try {
            val file = File(context.filesDir, CRASH_FILE_NAME)
            if (!file.isFile || file.length() <= 0L) return null
            val bytes = file.readBytes()
            if (bytes.isEmpty()) return null
            val capped = if (bytes.size > MAX_CRASH_BYTES) {
                bytes.copyOf(MAX_CRASH_BYTES)
            } else {
                bytes
            }
            String(capped, StandardCharsets.UTF_8).trim().takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    fun clearLastCrashLog(context: Context) {
        try {
            val file = File(context.filesDir, CRASH_FILE_NAME)
            if (file.exists()) {
                file.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun writeCrashSynchronously(
        crashFile: File,
        thread: Thread,
        throwable: Throwable
    ) {
        try {
            val parent = crashFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val now = Date()
            val utcFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val abis = try {
                Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty()
            } catch (_: Throwable) {
                ""
            }
            val stackText = try {
                throwable.stackTraceToString()
            } catch (_: Throwable) {
                "${throwable.javaClass.name}: ${throwable.message}"
            }
            val report = buildString(minOf(MAX_CRASH_BYTES, stackText.length + 512)) {
                appendLine("=== Meta Crash Report ===")
                appendLine("TimestampUtc: ${utcFmt.format(now)} (epochMs=${now.time})")
                appendLine("Package: ${BuildConfig.APPLICATION_ID}")
                appendLine("Version: ${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE}, sha=${BuildConfig.GIT_COMMIT_SHA})")
                appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.PRODUCT})")
                appendLine("ABIs: $abis")
                appendLine("Thread: ${thread.name} (prio=${thread.priority}, state=${thread.state})")
                appendLine()
                append(stackText)
            }
            val rawBytes = report.toByteArray(StandardCharsets.UTF_8)
            val finalBytes = if (rawBytes.size <= MAX_CRASH_BYTES) {
                rawBytes
            } else {
                val suffix = "\n...[truncated at 32 KB]".toByteArray(StandardCharsets.UTF_8)
                val keep = (MAX_CRASH_BYTES - suffix.size).coerceAtLeast(0)
                val out = ByteArray(keep + suffix.size)
                System.arraycopy(rawBytes, 0, out, 0, keep)
                System.arraycopy(suffix, 0, out, keep, suffix.size)
                out
            }
            FileOutputStream(crashFile, false).use { fos ->
                fos.write(finalBytes)
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }
}
