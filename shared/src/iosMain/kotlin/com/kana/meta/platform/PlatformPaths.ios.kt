package com.kana.meta.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileSystemSize
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.posix.arc4random
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.rename
import platform.posix.unlink

actual object PlatformPaths : MetaPlatformPaths {
    private fun directoryUrl(searchPath: ULong): String {
        val urls = NSFileManager.defaultManager.URLsForDirectory(searchPath, NSUserDomainMask)
        val first = urls.firstOrNull() as? NSURL
        return first?.path ?: NSTemporaryDirectory().trimEnd('/')
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun ensureDir(pathStr: String): Path {
        NSFileManager.defaultManager.createDirectoryAtPath(
            pathStr,
            withIntermediateDirectories = true,
            attributes = null,
            error = null
        )
        return pathStr.toPath()
    }

    override val documentsDir: Path
        get() = ensureDir(directoryUrl(NSDocumentDirectory))

    override val appSupportDir: Path
        get() = ensureDir("${directoryUrl(NSApplicationSupportDirectory)}/com.kana.meta")

    override val cacheDir: Path
        get() = ensureDir(directoryUrl(NSCachesDirectory))

    override val databasePath: Path
        get() = appSupportDir / "Entries.db"

    override val bundleId: String = "com.kana.meta"
    override val osApiLevel: Int = 34
    override val isIos: Boolean = true

    override val appVersionName: String
        get() {
            val raw = NSBundle.mainBundle.infoDictionary?.get("CFBundleShortVersionString") as? String
            return raw?.trim()?.takeIf { it.isNotEmpty() } ?: "1.3"
        }

    override val appBuildNumber: Int
        get() {
            val raw = NSBundle.mainBundle.infoDictionary?.get("CFBundleVersion") as? String
            return raw?.trim()?.toIntOrNull()?.takeIf { it >= 0 } ?: 0
        }
}

actual object PlatformFs {
    actual val fileSystem: FileSystem = FileSystem.SYSTEM

    @OptIn(ExperimentalForeignApi::class)
    actual fun atomicWriteBytes(path: Path, bytes: ByteArray) {
        val pathStr = path.toString()
        path.parent?.let { parent ->
            NSFileManager.defaultManager.createDirectoryAtPath(
                parent.toString(),
                withIntermediateDirectories = true,
                attributes = null,
                error = null
            )
        }
        val tmpPath = "$pathStr.${arc4random()}.tmp"
        var lastErrno = 0
        val posixWritten = try {
            val fp = fopen(tmpPath, "wb")
            if (fp != null) {
                var writeOk = true
                if (bytes.isNotEmpty()) {
                    val written = bytes.usePinned { pinned ->
                        fwrite(pinned.addressOf(0), 1uL, bytes.size.toULong(), fp)
                    }
                    if (written != bytes.size.toULong()) {
                        writeOk = false
                        lastErrno = errno
                    }
                }
                if (writeOk && fflush(fp) != 0) {
                    writeOk = false
                    lastErrno = errno
                }
                val fd = fileno(fp)
                if (writeOk && fd >= 0 && fsync(fd) != 0) {
                    writeOk = false
                    lastErrno = errno
                }
                if (fclose(fp) != 0) {
                    writeOk = false
                    if (lastErrno == 0) lastErrno = errno
                }
                if (writeOk && rename(tmpPath, pathStr) == 0) {
                    true
                } else {
                    if (lastErrno == 0) lastErrno = errno
                    unlink(tmpPath)
                    false
                }
            } else {
                lastErrno = errno
                false
            }
        } catch (_: Throwable) {
            unlink(tmpPath)
            false
        }
        if (posixWritten) return
        val nsData: NSData = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
        }
        if (!nsData.writeToFile(pathStr, atomically = true)) {
            throw okio.IOException("atomicWriteBytes failed for $pathStr (errno=$lastErrno)")
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun lastModifiedMillis(path: Path): Long {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path.toString(), error = null)
            ?: return 0L
        val modDate = attrs[NSFileModificationDate] as? NSDate ?: return 0L
        return (modDate.timeIntervalSince1970 * 1000.0).toLong().coerceAtLeast(0L)
    }

    actual fun isReadableDirectory(path: String): Boolean {
        return NSFileManager.defaultManager.isReadableFileAtPath(path)
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun deleteRecursively(path: Path) {
        NSFileManager.defaultManager.removeItemAtPath(path.toString(), error = null)
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun createTempDir(prefix: String): Path {
        val base = NSTemporaryDirectory().trimEnd('/')
        val candidate = "$base/${prefix}_${PlatformTime.currentTimeMillis()}_${arc4random()}"
        NSFileManager.defaultManager.createDirectoryAtPath(
            candidate,
            withIntermediateDirectories = true,
            attributes = null,
            error = null
        )
        return candidate.toPath()
    }

    actual fun toFileUri(path: Path): String {
        return NSURL.fileURLWithPath(path.toString()).absoluteString ?: "file://${path}"
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun availableDiskSpaceBytes(path: Path): Long {
        val fm = NSFileManager.defaultManager
        var probe: Path? = path
        while (probe != null) {
            val probeStr = probe.toString()
            if (fm.fileExistsAtPath(probeStr)) {
                val attrs = fm.attributesOfFileSystemForPath(probeStr, error = null)
                val freeNum = attrs?.get(NSFileSystemFreeSize) as? NSNumber
                val freeBytes = freeNum?.longLongValue ?: -1L
                if (freeBytes >= 0L) return freeBytes
                break
            }
            probe = probe.parent
        }
        return Long.MAX_VALUE
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun totalDiskSpaceBytes(path: Path): Long {
        val fm = NSFileManager.defaultManager
        var probe: Path? = path
        while (probe != null) {
            val probeStr = probe.toString()
            if (fm.fileExistsAtPath(probeStr)) {
                val attrs = fm.attributesOfFileSystemForPath(probeStr, error = null)
                val totalNum = attrs?.get(NSFileSystemSize) as? NSNumber
                val totalBytes = totalNum?.longLongValue ?: 0L
                return if (totalBytes > 0L) totalBytes else 0L
            }
            probe = probe.parent
        }
        return 0L
    }
}
