package com.kana.meta.platform

import okio.Path

enum class ZipCompression {
    DEFLATE,
    STORE
}

interface ZipEntryWriter {
    fun writeEntryBytes(name: String, bytes: ByteArray, compression: ZipCompression = ZipCompression.DEFLATE)
    fun writeEntryFile(name: String, sourcePath: Path, compression: ZipCompression = ZipCompression.STORE)
}

expect object PlatformZip {
    fun writeZip(targetPath: Path, block: (ZipEntryWriter) -> Unit)
    fun readZipEntries(sourcePath: Path, onEntry: (name: String, readBytes: () -> ByteArray) -> Unit)
    fun extractEntriesToDir(sourcePath: Path, targetDir: Path, entryNames: Set<String>): Map<String, Path>
}
