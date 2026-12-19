package com.kana.meta.platform

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

actual object PlatformPaths : MetaPlatformPaths {
    private val baseDir: File by lazy {
        val dir = File(System.getProperty("java.io.tmpdir"), "meta_kmp_jvm")
        dir.mkdirs()
        dir
    }

    override val documentsDir: Path
        get() = File(baseDir, "Documents").apply { mkdirs() }.absolutePath.toPath()

    override val appSupportDir: Path
        get() = File(baseDir, "AppSupport").apply { mkdirs() }.absolutePath.toPath()

    override val cacheDir: Path
        get() = File(baseDir, "Caches").apply { mkdirs() }.absolutePath.toPath()

    override val databasePath: Path
        get() = appSupportDir / "Entries.db"

    override val bundleId: String = "com.kana.meta"
    override val osApiLevel: Int = 34
    override val isIos: Boolean = false
    override val appVersionName: String = "1.3"
    override val appBuildNumber: Int = 0
}

actual object PlatformFs {
    actual val fileSystem: FileSystem = FileSystem.SYSTEM

    actual fun atomicWriteBytes(path: Path, bytes: ByteArray) {
        val target = File(path.toString())
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            if (bytes.isNotEmpty()) {
                fos.write(bytes)
            }
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        runCatching {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        }.onFailure {
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        }
    }

    actual fun lastModifiedMillis(path: Path): Long {
        return File(path.toString()).lastModified().coerceAtLeast(0L)
    }

    actual fun isReadableDirectory(path: String): Boolean {
        val f = File(path)
        return f.exists() && f.isDirectory && f.canRead()
    }

    actual fun deleteRecursively(path: Path) {
        File(path.toString()).deleteRecursively()
    }

    actual fun createTempDir(prefix: String): Path {
        return Files.createTempDirectory(prefix).toFile().absolutePath.toPath()
    }

    actual fun toFileUri(path: Path): String {
        return File(path.toString()).toURI().toString()
    }

    actual fun availableDiskSpaceBytes(path: Path): Long {
        var probe: File? = File(path.toString())
        while (probe != null && !probe.exists()) {
            probe = probe.parentFile
        }
        val usable = probe?.usableSpace ?: 0L
        return if (usable > 0L) usable else Long.MAX_VALUE
    }

    actual fun totalDiskSpaceBytes(path: Path): Long {
        var probe: File? = File(path.toString())
        while (probe != null && !probe.exists()) {
            probe = probe.parentFile
        }
        val total = probe?.totalSpace ?: 0L
        return if (total > 0L) total else 0L
    }

    actual fun setExcludedFromBackup(path: Path, excluded: Boolean): Boolean = true

    actual fun normalizeUnicodeNfc(text: String): String {
        if (text.all { it.code < 0x80 }) return text
        return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)
    }
}
