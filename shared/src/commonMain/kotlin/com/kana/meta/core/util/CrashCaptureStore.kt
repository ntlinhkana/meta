package com.kana.meta.core.util

import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import okio.FileSystem
import okio.Path

object CrashCaptureStore {
    const val CRASH_FILE_NAME: String = "meta_last_crash.txt"
    const val MAX_CRASH_BYTES: Int = 32 * 1024

    fun crashFilePath(appSupportDir: Path = PlatformPaths.appSupportDir): Path {
        return appSupportDir / CRASH_FILE_NAME
    }

    fun buildFormattedReport(
        bundleId: String,
        versionName: String,
        versionCode: Int,
        commitSha: String,
        platformDetails: String,
        threadLabel: String,
        stackTrace: String,
        epochMs: Long = PlatformTime.currentTimeMillis()
    ): String {
        return buildString(minOf(MAX_CRASH_BYTES, stackTrace.length + 512)) {
            appendLine("=== Meta Crash Report ===")
            appendLine("TimestampUtcMs: $epochMs")
            appendLine("Package: $bundleId")
            appendLine("Version: $versionName (code=$versionCode, sha=$commitSha)")
            if (platformDetails.isNotBlank()) {
                appendLine("Platform: $platformDetails")
            }
            if (threadLabel.isNotBlank()) {
                appendLine("Thread: $threadLabel")
            }
            appendLine()
            append(stackTrace)
        }
    }

    fun writeCrashReportSynchronously(
        report: String,
        appSupportDir: Path = PlatformPaths.appSupportDir,
        fs: FileSystem = PlatformFs.fileSystem
    ) {
        runCatching {
            val file = crashFilePath(appSupportDir)
            file.parent?.let { parent ->
                if (!fs.exists(parent)) {
                    fs.createDirectories(parent)
                }
            }
            val rawBytes = report.encodeToByteArray()
            val finalBytes = if (rawBytes.size <= MAX_CRASH_BYTES) {
                rawBytes
            } else {
                val suffix = "\n...[truncated at 32 KB]".encodeToByteArray()
                val keep = (MAX_CRASH_BYTES - suffix.size).coerceAtLeast(0)
                val out = ByteArray(keep + suffix.size)
                rawBytes.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = keep)
                suffix.copyInto(out, destinationOffset = keep, startIndex = 0, endIndex = suffix.size)
                out
            }
            PlatformFs.atomicWriteBytes(file, finalBytes)
            runCatching { PlatformFs.setExcludedFromBackup(file, true) }
        }
    }

    fun hasLastCrashLog(
        appSupportDir: Path = PlatformPaths.appSupportDir,
        fs: FileSystem = PlatformFs.fileSystem
    ): Boolean {
        return runCatching {
            val file = crashFilePath(appSupportDir)
            val meta = fs.metadataOrNull(file) ?: return false
            meta.isRegularFile && (meta.size ?: 0L) > 0L
        }.getOrDefault(false)
    }

    fun readLastCrashLog(
        appSupportDir: Path = PlatformPaths.appSupportDir,
        fs: FileSystem = PlatformFs.fileSystem
    ): String? {
        return runCatching {
            val file = crashFilePath(appSupportDir)
            val meta = fs.metadataOrNull(file) ?: return null
            if (!meta.isRegularFile || (meta.size ?: 0L) <= 0L) return null
            val bytes = fs.read(file) { readByteArray() }
            if (bytes.isEmpty()) return null
            val capped = if (bytes.size > MAX_CRASH_BYTES) {
                bytes.copyOf(MAX_CRASH_BYTES)
            } else {
                bytes
            }
            capped.decodeToString().trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun clearLastCrashLog(
        appSupportDir: Path = PlatformPaths.appSupportDir,
        fs: FileSystem = PlatformFs.fileSystem
    ) {
        runCatching {
            val file = crashFilePath(appSupportDir)
            if (fs.exists(file)) {
                fs.delete(file, mustExist = false)
            }
        }
    }
}
