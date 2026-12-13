package com.kana.meta.platform

import okio.Path
import okio.Path.Companion.toPath
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

actual object PlatformZip {
    actual fun writeZip(targetPath: Path, block: (ZipEntryWriter) -> Unit) {
        val target = File(targetPath.toString())
        target.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(target), 65536)).use { zos ->
            val writer = object : ZipEntryWriter {
                override fun writeEntryBytes(name: String, bytes: ByteArray, compression: ZipCompression) {
                    val entry = ZipEntry(name)
                    if (compression == ZipCompression.STORE) {
                        entry.method = ZipEntry.STORED
                        entry.size = bytes.size.toLong()
                        entry.compressedSize = bytes.size.toLong()
                        val crc = CRC32()
                        crc.update(bytes)
                        entry.crc = crc.value
                    } else {
                        entry.method = ZipEntry.DEFLATED
                    }
                    zos.putNextEntry(entry)
                    zos.write(bytes)
                    zos.closeEntry()
                }

                override fun writeEntryFile(name: String, sourcePath: Path, compression: ZipCompression) {
                    val file = File(sourcePath.toString())
                    if (!file.isFile) return
                    val entry = ZipEntry(name)
                    if (compression == ZipCompression.STORE) {
                        val crc = CRC32()
                        val buf = ByteArray(65536)
                        var total = 0L
                        FileInputStream(file).use { fis ->
                            while (true) {
                                val read = fis.read(buf)
                                if (read <= 0) break
                                crc.update(buf, 0, read)
                                total += read
                            }
                        }
                        entry.method = ZipEntry.STORED
                        entry.size = total
                        entry.compressedSize = total
                        entry.crc = crc.value
                    } else {
                        entry.method = ZipEntry.DEFLATED
                    }
                    zos.putNextEntry(entry)
                    FileInputStream(file).use { fis ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val read = fis.read(buf)
                            if (read <= 0) break
                            zos.write(buf, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }
            block(writer)
        }
    }

    actual fun readZipEntries(sourcePath: Path, onEntry: (name: String, readBytes: () -> ByteArray) -> Unit) {
        val file = File(sourcePath.toString())
        ZipInputStream(BufferedInputStream(FileInputStream(file), 65536)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    onEntry(entry.name) { zis.readBytes() }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    actual fun extractEntriesToDir(sourcePath: Path, targetDir: Path, entryNames: Set<String>): Map<String, Path> {
        if (entryNames.isEmpty()) return emptyMap()
        val outDir = File(targetDir.toString())
        outDir.mkdirs()
        val extracted = LinkedHashMap<String, Path>()
        val buf = ByteArray(65536)
        val file = File(sourcePath.toString())
        ZipInputStream(BufferedInputStream(FileInputStream(file), 65536)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory && name in entryNames) {
                    val safeName = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "entry" }
                    val outFile = File(outDir, safeName)
                    BufferedOutputStream(FileOutputStream(outFile), 65536).use { fos ->
                        while (true) {
                            val read = zis.read(buf)
                            if (read <= 0) break
                            fos.write(buf, 0, read)
                        }
                        fos.flush()
                    }
                    extracted[name] = outFile.absolutePath.toPath()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extracted
    }
}
