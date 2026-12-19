package com.kana.meta.data.archive

import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformRawDeflate
import com.kana.meta.platform.PlatformReadWriteLock
import com.kana.meta.platform.ZipInflateResult
import com.kana.meta.platform.withLock
import com.kana.meta.platform.withReadLock
import com.kana.meta.platform.withWriteLock
import okio.Buffer
import okio.FileHandle
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import kotlin.concurrent.Volatile

data class ZipArchiveEntryMeta(
    val name: String,
    val method: Int,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
    val isDirectory: Boolean
)

object PooledZipArchiveReader {
    private const val MAX_OPEN_ZIP_SESSIONS = 3
    private const val LOCAL_HEADER_SIG: Long = 0x04034B50L
    private const val CENTRAL_HEADER_SIG: Long = 0x02014B50L
    private const val EOCD_SIG: Long = 0x06054B50L
    private const val ZIP64_LOCATOR_SIG: Long = 0x07064B50L
    private const val ZIP64_EOCD_SIG: Long = 0x06064B50L
    private const val MAX_CENTRAL_DIR_BYTES: Long = 64L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES: Int = 200_000
    private const val STREAM_CHUNK_SIZE: Int = 65536

    private class ZipSession(
        val filePath: String,
        val fileMtimeMs: Long,
        val fileLength: Long,
        val handle: FileHandle,
        val entries: List<ZipArchiveEntryMeta>,
        val byName: Map<String, ZipArchiveEntryMeta>,
        val byNameNfc: Map<String, ZipArchiveEntryMeta> = byName.entries.associate { (k, v) ->
            PlatformFs.normalizeUnicodeNfc(k) to v
        }
    ) {
        fun lookupEntry(entryName: String): ZipArchiveEntryMeta? {
            return byName[entryName] ?: byNameNfc[PlatformFs.normalizeUnicodeNfc(entryName)]
        }

        val ioLock = PlatformReadWriteLock()

        @Volatile
        var closed: Boolean = false

        fun closeQuietly() {
            ioLock.withWriteLock {
                if (closed) return@withWriteLock
                closed = true
                runCatching { handle.close() }
            }
        }
    }

    private val poolLock = PlatformLock()
    private val pool = LinkedHashMap<String, ZipSession>(4)

    fun listEntries(archivePath: Path, fs: FileSystem = PlatformFs.fileSystem): List<ZipArchiveEntryMeta>? {
        return withPooledSession(archivePath, fs) { session ->
            session.entries
        }
    }

    fun readEntryBounded(
        archivePath: Path,
        entryName: String,
        maxInMemoryBytes: Long,
        fs: FileSystem = PlatformFs.fileSystem
    ): Pair<ZipInflateResult, Boolean> {
        var found = false
        val result = withPooledSession(archivePath, fs) { session ->
            val meta = session.lookupEntry(entryName) ?: return@withPooledSession null
            found = true
            if (meta.isDirectory) return@withPooledSession ZipInflateResult(ByteArray(0), exceededLimit = false)
            if (meta.uncompressedSize > maxInMemoryBytes) {
                return@withPooledSession ZipInflateResult(null, exceededLimit = true)
            }
            val dataRange = resolveDataOffset(session.handle, session.fileLength, meta)
                ?: return@withPooledSession ZipInflateResult(null, exceededLimit = false)
            val dataStart = dataRange.first
            val compSize = dataRange.second
            when (meta.method) {
                0 -> {
                    if (compSize > maxInMemoryBytes) {
                        ZipInflateResult(null, exceededLimit = true)
                    } else if (compSize <= 0L) {
                        ZipInflateResult(ByteArray(0), exceededLimit = false)
                    } else {
                        val bytes = ByteArray(compSize.toInt())
                        val read = readFully(session.handle, dataStart, bytes, bytes.size)
                        if (read == bytes.size) {
                            ZipInflateResult(bytes, exceededLimit = false)
                        } else {
                            ZipInflateResult(null, exceededLimit = false)
                        }
                    }
                }
                8 -> PlatformRawDeflate.inflateBytesBounded(
                    handle = session.handle,
                    offset = dataStart,
                    compSize = compSize,
                    maxOutBytes = maxInMemoryBytes
                )
                else -> ZipInflateResult(null, exceededLimit = false)
            }
        }
        return if (!found) {
            ZipInflateResult(null, exceededLimit = false) to false
        } else {
            (result ?: ZipInflateResult(null, exceededLimit = false)) to true
        }
    }

    fun extractEntryToFileBounded(
        archivePath: Path,
        entryName: String,
        destPath: Path,
        maxOutBytes: Long,
        fs: FileSystem = PlatformFs.fileSystem
    ): Boolean {
        return withPooledSession(archivePath, fs) { session ->
            val meta = session.lookupEntry(entryName) ?: return@withPooledSession false
            if (meta.isDirectory || meta.uncompressedSize > maxOutBytes) return@withPooledSession false
            val dataRange = resolveDataOffset(session.handle, session.fileLength, meta)
                ?: return@withPooledSession false
            val dataStart = dataRange.first
            val compSize = dataRange.second
            when (meta.method) {
                0 -> streamStoreToFile(session.handle, dataStart, compSize, destPath, maxOutBytes, fs)
                8 -> PlatformRawDeflate.inflateToFileBounded(
                    handle = session.handle,
                    offset = dataStart,
                    compSize = compSize,
                    destPath = destPath,
                    maxOutBytes = maxOutBytes
                )
                else -> false
            }
        } ?: false
    }

    fun closeSession(filePath: String) {
        val key = PlatformFs.normalizeUnicodeNfc(filePath)
        val removed = poolLock.withLock { pool.remove(key) ?: pool.remove(filePath) }
        removed?.closeQuietly()
    }

    fun closeAllSessions() {
        val snapshot = poolLock.withLock {
            val copy = pool.values.toList()
            pool.clear()
            copy
        }
        for (session in snapshot) {
            session.closeQuietly()
        }
    }

    private inline fun <T> withPooledSession(
        archivePath: Path,
        fs: FileSystem,
        block: (ZipSession) -> T?
    ): T? {
        repeat(2) {
            val session = acquireSession(archivePath, fs) ?: return null
            var observedClosed = false
            val out = session.ioLock.withReadLock {
                if (session.closed) {
                    observedClosed = true
                    null
                } else {
                    block(session)
                }
            }
            if (!observedClosed) return out
        }
        return null
    }

    private fun acquireSession(archivePath: Path, fs: FileSystem): ZipSession? {
        val pathStr = PlatformFs.normalizeUnicodeNfc(archivePath.toString())
        val meta = runCatching { fs.metadataOrNull(archivePath) }.getOrNull() ?: return null
        val len = meta.size ?: return null
        if (!meta.isRegularFile || len < 22L) return null
        val mtimeMs = PlatformFs.lastModifiedMillis(archivePath)

        var toClose: ZipSession? = null
        poolLock.withLock {
            val existing = pool.remove(pathStr)
            if (existing != null && !existing.closed && existing.fileMtimeMs == mtimeMs && existing.fileLength == len) {
                pool[pathStr] = existing
                return existing
            }
            toClose = existing
        }
        toClose?.closeQuietly()

        val created = openAndParseCentralDirectory(pathStr, archivePath, mtimeMs, len, fs) ?: return null

        var evicted: ZipSession? = null
        poolLock.withLock {
            val race = pool.remove(pathStr)
            if (race != null && !race.closed && race.fileMtimeMs == mtimeMs && race.fileLength == len) {
                pool[pathStr] = race
                created.closeQuietly()
                return race
            }
            if (race != null) {
                evicted = race
            }
            while (pool.size >= MAX_OPEN_ZIP_SESSIONS) {
                val eldestKey = pool.keys.firstOrNull() ?: break
                val dropped = pool.remove(eldestKey)
                if (dropped != null && evicted == null) {
                    evicted = dropped
                } else {
                    dropped?.closeQuietly()
                }
            }
            pool[pathStr] = created
        }
        evicted?.closeQuietly()
        return created
    }

    private fun openAndParseCentralDirectory(
        pathStr: String,
        archivePath: Path,
        mtimeMs: Long,
        fileSize: Long,
        fs: FileSystem
    ): ZipSession? {
        val handle = runCatching { fs.openReadOnly(archivePath) }.getOrNull() ?: return null
        return try {
            val tailLen = minOf(fileSize, 65557L).toInt()
            val tailOffset = fileSize - tailLen.toLong()
            val tailBuf = ByteArray(tailLen)
            if (readFully(handle, tailOffset, tailBuf, tailLen) != tailLen) {
                handle.close()
                return null
            }
            val eocdRel = findEocdOffset(tailBuf)
            if (eocdRel < 0) {
                handle.close()
                return null
            }
            val eocdAbsOffset = tailOffset + eocdRel.toLong()
            var entryCount = readU16LE(tailBuf, eocdRel + 10).toLong()
            var cdSize = readU32LE(tailBuf, eocdRel + 12)
            var cdOffset = readU32LE(tailBuf, eocdRel + 16)

            val needZip64 = entryCount == 0xFFFFL || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL
            if (needZip64 || eocdAbsOffset >= 20L) {
                if (eocdAbsOffset >= 20L) {
                    val locBuf = ByteArray(20)
                    if (readFully(handle, eocdAbsOffset - 20L, locBuf, 20) == 20 &&
                        readU32LE(locBuf, 0) == ZIP64_LOCATOR_SIG
                    ) {
                        val z64Offset = readU64LE(locBuf, 8)
                        if (z64Offset in 0L..(eocdAbsOffset - 56L)) {
                            val z64Buf = ByteArray(56)
                            if (readFully(handle, z64Offset, z64Buf, 56) == 56 &&
                                readU32LE(z64Buf, 0) == ZIP64_EOCD_SIG
                            ) {
                                val z64Entries = readU64LE(z64Buf, 32)
                                val z64CdSize = readU64LE(z64Buf, 40)
                                val z64CdOffset = readU64LE(z64Buf, 48)
                                if (entryCount == 0xFFFFL && z64Entries > 0L) entryCount = z64Entries
                                if (cdSize == 0xFFFFFFFFL) cdSize = z64CdSize
                                if (cdOffset == 0xFFFFFFFFL) cdOffset = z64CdOffset
                            }
                        }
                    }
                }
            }

            if (cdOffset < 0L || cdSize <= 0L || cdSize > MAX_CENTRAL_DIR_BYTES || cdOffset + cdSize > fileSize) {
                handle.close()
                return null
            }
            val safeEntryLimit = entryCount.coerceIn(0L, MAX_ZIP_ENTRIES.toLong()).toInt()
            val cdBuf = ByteArray(cdSize.toInt())
            if (readFully(handle, cdOffset, cdBuf, cdBuf.size) != cdBuf.size) {
                handle.close()
                return null
            }

            val entries = ArrayList<ZipArchiveEntryMeta>(minOf(safeEntryLimit, 4096))
            val byName = LinkedHashMap<String, ZipArchiveEntryMeta>(minOf(safeEntryLimit * 2, 8192))
            var pos = 0
            while (pos + 46 <= cdBuf.size && entries.size < MAX_ZIP_ENTRIES) {
                if (readU32LE(cdBuf, pos) != CENTRAL_HEADER_SIG) break
                val method = readU16LE(cdBuf, pos + 10)
                var compSize = readU32LE(cdBuf, pos + 20)
                var uncompSize = readU32LE(cdBuf, pos + 24)
                val nameLen = readU16LE(cdBuf, pos + 28)
                val extraLen = readU16LE(cdBuf, pos + 30)
                val commentLen = readU16LE(cdBuf, pos + 32)
                var localOffset = readU32LE(cdBuf, pos + 42)
                val nameStart = pos + 46
                val extraStart = nameStart + nameLen
                val nextPos = extraStart + extraLen + commentLen
                if (nameStart > cdBuf.size || extraStart > cdBuf.size || nextPos > cdBuf.size) break

                val rawName = cdBuf.decodeToString(startIndex = nameStart, endIndex = extraStart)
                if (extraLen >= 4 &&
                    (uncompSize == 0xFFFFFFFFL || compSize == 0xFFFFFFFFL || localOffset == 0xFFFFFFFFL)
                ) {
                    val z64Vals = parseZip64ExtraField(
                        buf = cdBuf,
                        offset = extraStart,
                        length = extraLen,
                        needUncomp = uncompSize == 0xFFFFFFFFL,
                        needComp = compSize == 0xFFFFFFFFL,
                        needLocalOffset = localOffset == 0xFFFFFFFFL
                    )
                    if (z64Vals.first >= 0L) uncompSize = z64Vals.first
                    if (z64Vals.second >= 0L) compSize = z64Vals.second
                    if (z64Vals.third >= 0L) localOffset = z64Vals.third
                }
                pos = nextPos

                if (rawName.isEmpty() || !isSafeEntryPath(rawName)) continue
                val isDir = rawName.endsWith("/") || rawName.endsWith("\\")
                val entryMeta = ZipArchiveEntryMeta(
                    name = rawName,
                    method = method,
                    compressedSize = compSize.coerceAtLeast(0L),
                    uncompressedSize = uncompSize.coerceAtLeast(0L),
                    localHeaderOffset = localOffset,
                    isDirectory = isDir
                )
                entries.add(entryMeta)
                if (!isDir) {
                    byName[rawName] = entryMeta
                }
            }
            ZipSession(
                filePath = pathStr,
                fileMtimeMs = mtimeMs,
                fileLength = fileSize,
                handle = handle,
                entries = entries,
                byName = byName
            )
        } catch (_: Throwable) {
            runCatching { handle.close() }
            null
        }
    }

    private fun resolveDataOffset(
        handle: FileHandle,
        fileSize: Long,
        meta: ZipArchiveEntryMeta
    ): Pair<Long, Long>? {
        val localOff = meta.localHeaderOffset
        if (localOff < 0L || localOff + 30L > fileSize) return null
        val localHdr = ByteArray(30)
        if (readFully(handle, localOff, localHdr, 30) != 30) return null
        if (readU32LE(localHdr, 0) != LOCAL_HEADER_SIG) return null
        val localNameLen = readU16LE(localHdr, 26)
        val localExtraLen = readU16LE(localHdr, 28)
        val dataStart = localOff + 30L + localNameLen.toLong() + localExtraLen.toLong()
        if (dataStart < 0L || dataStart > fileSize) return null
        val maxAvail = fileSize - dataStart
        val compSize = meta.compressedSize.coerceAtMost(maxAvail)
        return dataStart to compSize
    }

    private fun streamStoreToFile(
        handle: FileHandle,
        offset: Long,
        length: Long,
        destPath: Path,
        maxOutBytes: Long,
        fs: FileSystem
    ): Boolean {
        if (length < 0L || length > maxOutBytes) return false
        destPath.parent?.let { fs.createDirectories(it) }
        var ok = false
        return try {
            val buf = ByteArray(STREAM_CHUNK_SIZE)
            var remaining = length
            var cursor = offset
            fs.sink(destPath).buffer().use { sink ->
                while (remaining > 0L) {
                    val toRead = minOf(remaining, buf.size.toLong()).toInt()
                    val n = handle.read(cursor, buf, 0, toRead)
                    if (n <= 0) break
                    sink.write(buf, 0, n)
                    cursor += n.toLong()
                    remaining -= n.toLong()
                }
                sink.flush()
            }
            ok = remaining == 0L
            ok
        } catch (_: Throwable) {
            false
        } finally {
            if (!ok) {
                runCatching { fs.delete(destPath, mustExist = false) }
            }
        }
    }

    private fun isSafeEntryPath(name: String): Boolean {
        if (name.startsWith("/") || name.startsWith("\\")) return false
        if (name.length >= 2 && name[1] == ':') return false
        val normalized = name.replace('\\', '/')
        var start = 0
        while (start <= normalized.length) {
            val slash = normalized.indexOf('/', start)
            val end = if (slash >= 0) slash else normalized.length
            if (end - start == 2 && normalized[start] == '.' && normalized[start + 1] == '.') {
                return false
            }
            if (slash < 0) break
            start = slash + 1
        }
        return true
    }

    private fun parseZip64ExtraField(
        buf: ByteArray,
        offset: Int,
        length: Int,
        needUncomp: Boolean,
        needComp: Boolean,
        needLocalOffset: Boolean
    ): Triple<Long, Long, Long> {
        var pos = offset
        val limit = offset + length
        while (pos + 4 <= limit) {
            val headerId = readU16LE(buf, pos)
            val dataSize = readU16LE(buf, pos + 2)
            val dataStart = pos + 4
            if (dataStart + dataSize > limit) break
            if (headerId == 0x0001) {
                var p = dataStart
                val end = dataStart + dataSize
                val uncomp = if (needUncomp && p + 8 <= end) {
                    val v = readU64LE(buf, p)
                    p += 8
                    v
                } else {
                    -1L
                }
                val comp = if (needComp && p + 8 <= end) {
                    val v = readU64LE(buf, p)
                    p += 8
                    v
                } else {
                    -1L
                }
                val localOff = if (needLocalOffset && p + 8 <= end) {
                    val v = readU64LE(buf, p)
                    p += 8
                    v
                } else {
                    -1L
                }
                return Triple(uncomp, comp, localOff)
            }
            pos = dataStart + dataSize
        }
        return Triple(-1L, -1L, -1L)
    }

    private fun findEocdOffset(data: ByteArray): Int {
        val minPos = maxOf(0, data.size - 65557)
        for (p in data.size - 22 downTo minPos) {
            if (readU32LE(data, p) == EOCD_SIG) {
                val commentLen = readU16LE(data, p + 20)
                if (p + 22 + commentLen == data.size) {
                    return p
                }
            }
        }
        for (p in data.size - 22 downTo minPos) {
            if (readU32LE(data, p) == EOCD_SIG) return p
        }
        return -1
    }

    private fun readFully(handle: FileHandle, offset: Long, dst: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = handle.read(offset + total.toLong(), dst, total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun readU16LE(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readU32LE(data: ByteArray, offset: Int): Long {
        return (data[offset].toLong() and 0xFFL) or
            ((data[offset + 1].toLong() and 0xFFL) shl 8) or
            ((data[offset + 2].toLong() and 0xFFL) shl 16) or
            ((data[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun readU64LE(data: ByteArray, offset: Int): Long {
        var acc = 0L
        for (i in 0 until 8) {
            acc = acc or ((data[offset + i].toLong() and 0xFFL) shl (i * 8))
        }
        return acc
    }
}
