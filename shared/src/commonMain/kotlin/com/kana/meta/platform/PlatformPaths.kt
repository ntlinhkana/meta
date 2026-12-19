package com.kana.meta.platform

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

interface MetaPlatformPaths {
    val documentsDir: Path
    val appSupportDir: Path
    val cacheDir: Path
    val databasePath: Path
    val bundleId: String
    val osApiLevel: Int
    val isIos: Boolean
    val appVersionName: String
        get() = "1.3"
    val appBuildNumber: Int
        get() = 1
}

expect object PlatformPaths : MetaPlatformPaths

expect object PlatformFs {
    val fileSystem: FileSystem
    fun atomicWriteBytes(path: Path, bytes: ByteArray)
    fun lastModifiedMillis(path: Path): Long
    fun isReadableDirectory(path: String): Boolean
    fun deleteRecursively(path: Path)
    fun createTempDir(prefix: String): Path
    fun toFileUri(path: Path): String
    fun availableDiskSpaceBytes(path: Path): Long
    fun totalDiskSpaceBytes(path: Path): Long
    fun setExcludedFromBackup(path: Path, excluded: Boolean = true): Boolean
    fun normalizeUnicodeNfc(text: String): String
}

fun String.toPlatformPath(): Path = this.toPath()
