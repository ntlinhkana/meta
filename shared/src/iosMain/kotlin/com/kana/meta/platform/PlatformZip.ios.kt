package com.kana.meta.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import okio.Buffer
import okio.BufferedSink
import okio.FileHandle
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import platform.zlib.MAX_WBITS
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.crc32
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream

@OptIn(ExperimentalForeignApi::class)
actual object PlatformZip {
    private const val LOCAL_HEADER_SIG: Int = 0x04034B50
    private const val DATA_DESC_SIG: Int = 0x08074B50
    private const val CENTRAL_HEADER_SIG: Int = 0x02014B50
    private const val EOCD_SIG: Int = 0x06054B50
    private const val FLAG_UTF8: Int = 0x0800
    private const val FLAG_DATA_DESC_UTF8: Int = 0x0808
    private const val CHUNK_SIZE: Int = 65536

    private data class CentralRecord(
        val nameBytes: ByteArray,
        val flags: Int,
        val method: Int,
        val crc: Long,
        val compSize: Long,
        val uncompSize: Long,
        val localOffset: Long
    )

    actual fun writeZip(targetPath: Path, block: (ZipEntryWriter) -> Unit) {
        val fs = FileSystem.SYSTEM
        targetPath.parent?.let { fs.createDirectories(it) }
        val records = ArrayList<CentralRecord>()
        var offset = 0L

        fs.sink(targetPath).buffer().use { sink ->
            val writer = object : ZipEntryWriter {
                override fun writeEntryBytes(name: String, bytes: ByteArray, compression: ZipCompression) {
                    val nameBytes = name.encodeToByteArray()
                    val crcVal = computeCrc32(bytes)
                    val method: Int
                    val payload: ByteArray
                    if (compression == ZipCompression.STORE) {
                        method = 0
                        payload = bytes
                    } else {
                        method = 8
                        payload = rawDeflate(bytes)
                    }
                    val localOffset = offset
                    offset += writeLocalHeader(
                        sink = sink,
                        nameBytes = nameBytes,
                        flags = FLAG_UTF8,
                        method = method,
                        crc = crcVal,
                        compSize = payload.size.toLong(),
                        uncompSize = bytes.size.toLong()
                    )
                    if (payload.isNotEmpty()) {
                        sink.write(payload)
                        offset += payload.size.toLong()
                    }
                    records.add(
                        CentralRecord(
                            nameBytes = nameBytes,
                            flags = FLAG_UTF8,
                            method = method,
                            crc = crcVal,
                            compSize = payload.size.toLong(),
                            uncompSize = bytes.size.toLong(),
                            localOffset = localOffset
                        )
                    )
                }

                override fun writeEntryFile(name: String, sourcePath: Path, compression: ZipCompression) {
                    if (!fs.exists(sourcePath)) return
                    val nameBytes = name.encodeToByteArray()
                    if (compression == ZipCompression.STORE) {
                        var crcAcc = crc32(0uL, null, 0u)
                        var totalSize = 0L
                        val buf = ByteArray(CHUNK_SIZE)
                        fs.source(sourcePath).buffer().use { src ->
                            while (true) {
                                val read = src.read(buf, 0, buf.size)
                                if (read <= 0) break
                                buf.usePinned { pinned ->
                                    crcAcc = crc32(crcAcc, pinned.addressOf(0).reinterpret(), read.toUInt())
                                }
                                totalSize += read
                            }
                        }
                        val localOffset = offset
                        val finalCrc = crcAcc.toLong() and 0xFFFFFFFFL
                        offset += writeLocalHeader(
                            sink = sink,
                            nameBytes = nameBytes,
                            flags = FLAG_UTF8,
                            method = 0,
                            crc = finalCrc,
                            compSize = totalSize,
                            uncompSize = totalSize
                        )
                        fs.source(sourcePath).buffer().use { src ->
                            while (true) {
                                val read = src.read(buf, 0, buf.size)
                                if (read <= 0) break
                                sink.write(buf, 0, read)
                                offset += read
                            }
                        }
                        records.add(
                            CentralRecord(
                                nameBytes = nameBytes,
                                flags = FLAG_UTF8,
                                method = 0,
                                crc = finalCrc,
                                compSize = totalSize,
                                uncompSize = totalSize,
                                localOffset = localOffset
                            )
                        )
                    } else {
                        val localOffset = offset
                        offset += writeLocalHeader(
                            sink = sink,
                            nameBytes = nameBytes,
                            flags = FLAG_DATA_DESC_UTF8,
                            method = 8,
                            crc = 0L,
                            compSize = 0L,
                            uncompSize = 0L
                        )
                        val stats = streamDeflateFile(fs, sourcePath, sink)
                        offset += stats.compSize
                        offset += writeDataDescriptor(sink, stats.crc, stats.compSize, stats.uncompSize)
                        records.add(
                            CentralRecord(
                                nameBytes = nameBytes,
                                flags = FLAG_DATA_DESC_UTF8,
                                method = 8,
                                crc = stats.crc,
                                compSize = stats.compSize,
                                uncompSize = stats.uncompSize,
                                localOffset = localOffset
                            )
                        )
                    }
                }
            }

            block(writer)

            val cdStart = offset
            var cdSize = 0L
            for (rec in records) {
                cdSize += writeCentralHeader(sink, rec)
            }
            writeEocd(sink, records.size, cdSize, cdStart)
            sink.flush()
        }
    }

    actual fun readZipEntries(sourcePath: Path, onEntry: (name: String, readBytes: () -> ByteArray) -> Unit) {
        val fs = FileSystem.SYSTEM
        fs.openReadOnly(sourcePath).use { handle ->
            val fileSize = handle.size()
            if (fileSize < 22L) return

            val tailLen = minOf(fileSize, 65557L).toInt()
            val tailOffset = fileSize - tailLen.toLong()
            val tailBuf = readExact(handle, tailOffset, tailLen)
            val eocdRel = findEocdOffset(tailBuf)
            if (eocdRel < 0) return

            val entryCount = readU16LE(tailBuf, eocdRel + 10)
            val cdSize = readU32LE(tailBuf, eocdRel + 12)
            val cdOffset = readU32LE(tailBuf, eocdRel + 16)
            if (cdOffset < 0L || cdSize < 0L || cdOffset + cdSize > fileSize) return

            val cdBuf = readExact(handle, cdOffset, cdSize.toInt())
            val localHdr = ByteArray(30)
            var pos = 0

            for (i in 0 until entryCount) {
                if (pos + 46 > cdBuf.size) break
                if (readU32LE(cdBuf, pos) != CENTRAL_HEADER_SIG.toLong()) break
                val method = readU16LE(cdBuf, pos + 10)
                val compSize = readU32LE(cdBuf, pos + 20)
                val uncompSize = readU32LE(cdBuf, pos + 24)
                val nameLen = readU16LE(cdBuf, pos + 28)
                val extraLen = readU16LE(cdBuf, pos + 30)
                val commentLen = readU16LE(cdBuf, pos + 32)
                val localOff = readU32LE(cdBuf, pos + 42)
                val nameStart = pos + 46
                if (nameStart + nameLen > cdBuf.size) break
                val name = cdBuf.copyOfRange(nameStart, nameStart + nameLen).decodeToString()
                pos = nameStart + nameLen + extraLen + commentLen

                if (name.endsWith("/")) continue
                if (localOff < 0L || localOff + 30L > fileSize) continue
                readExactInto(handle, localOff, localHdr, 30)
                if (readU32LE(localHdr, 0) != LOCAL_HEADER_SIG.toLong()) continue
                val localNameLen = readU16LE(localHdr, 26)
                val localExtraLen = readU16LE(localHdr, 28)
                val dataStart = localOff + 30L + localNameLen.toLong() + localExtraLen.toLong()
                val dataEnd = dataStart + compSize
                if (dataStart < 0L || dataEnd > fileSize) continue

                onEntry(name) {
                    val compressed = if (compSize == 0L) {
                        ByteArray(0)
                    } else {
                        readExact(handle, dataStart, compSize.toInt())
                    }
                    when (method) {
                        0 -> compressed
                        8 -> rawInflate(compressed, uncompSize.toInt().coerceAtLeast(compressed.size * 2))
                        else -> error("Unsupported ZIP compression method: $method")
                    }
                }
            }
        }
    }

    actual fun extractEntriesToDir(sourcePath: Path, targetDir: Path, entryNames: Set<String>): Map<String, Path> {
        if (entryNames.isEmpty()) return emptyMap()
        val fs = FileSystem.SYSTEM
        fs.createDirectories(targetDir)
        val extracted = LinkedHashMap<String, Path>()
        fs.openReadOnly(sourcePath).use { handle ->
            val fileSize = handle.size()
            if (fileSize < 22L) return extracted

            val tailLen = minOf(fileSize, 65557L).toInt()
            val tailOffset = fileSize - tailLen.toLong()
            val tailBuf = readExact(handle, tailOffset, tailLen)
            val eocdRel = findEocdOffset(tailBuf)
            if (eocdRel < 0) return extracted

            val entryCount = readU16LE(tailBuf, eocdRel + 10)
            val cdSize = readU32LE(tailBuf, eocdRel + 12)
            val cdOffset = readU32LE(tailBuf, eocdRel + 16)
            if (cdOffset < 0L || cdSize < 0L || cdOffset + cdSize > fileSize) return extracted

            val cdBuf = readExact(handle, cdOffset, cdSize.toInt())
            val localHdr = ByteArray(30)
            var pos = 0

            for (i in 0 until entryCount) {
                if (pos + 46 > cdBuf.size) break
                if (readU32LE(cdBuf, pos) != CENTRAL_HEADER_SIG.toLong()) break
                val method = readU16LE(cdBuf, pos + 10)
                val compSize = readU32LE(cdBuf, pos + 20)
                val nameLen = readU16LE(cdBuf, pos + 28)
                val extraLen = readU16LE(cdBuf, pos + 30)
                val commentLen = readU16LE(cdBuf, pos + 32)
                val localOff = readU32LE(cdBuf, pos + 42)
                val nameStart = pos + 46
                if (nameStart + nameLen > cdBuf.size) break
                val name = cdBuf.copyOfRange(nameStart, nameStart + nameLen).decodeToString()
                pos = nameStart + nameLen + extraLen + commentLen

                if (name.endsWith("/") || name !in entryNames) continue
                if (localOff < 0L || localOff + 30L > fileSize) continue
                readExactInto(handle, localOff, localHdr, 30)
                if (readU32LE(localHdr, 0) != LOCAL_HEADER_SIG.toLong()) continue
                val localNameLen = readU16LE(localHdr, 26)
                val localExtraLen = readU16LE(localHdr, 28)
                val dataStart = localOff + 30L + localNameLen.toLong() + localExtraLen.toLong()
                val dataEnd = dataStart + compSize
                if (dataStart < 0L || dataEnd > fileSize) continue

                val safeName = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "entry" }
                val outPath = targetDir / safeName
                fs.sink(outPath).buffer().use { sink ->
                    when (method) {
                        0 -> streamStoreFromHandle(handle, dataStart, compSize, sink)
                        8 -> streamInflateFromHandle(handle, dataStart, compSize, sink)
                        else -> error("Unsupported ZIP compression method: $method")
                    }
                    sink.flush()
                }
                extracted[name] = outPath
            }
        }
        return extracted
    }

    private fun streamStoreFromHandle(
        handle: FileHandle,
        offset: Long,
        length: Long,
        sink: BufferedSink
    ) {
        val buf = ByteArray(CHUNK_SIZE)
        var remaining = length
        var cursor = offset
        while (remaining > 0L) {
            val toRead = minOf(remaining, buf.size.toLong()).toInt()
            val n = handle.read(cursor, buf, 0, toRead)
            if (n <= 0) break
            sink.write(buf, 0, n)
            cursor += n.toLong()
            remaining -= n.toLong()
        }
    }

    private fun streamInflateFromHandle(
        handle: FileHandle,
        offset: Long,
        compSize: Long,
        sink: BufferedSink
    ) = memScoped {
        if (compSize <= 0L) return@memScoped
        val stream = alloc<z_stream>()
        val initRc = inflateInit2(stream.ptr, -MAX_WBITS)
        if (initRc != Z_OK) error("zlib inflateInit2 failed: $initRc")
        try {
            val inBuf = ByteArray(CHUNK_SIZE)
            val outBuf = ByteArray(CHUNK_SIZE)
            var remaining = compSize
            var cursor = offset
            var reachedEnd = false
            outBuf.usePinned { outPin ->
                val outPtr = outPin.addressOf(0).reinterpret<UByteVar>()
                while (remaining > 0L && !reachedEnd) {
                    val toRead = minOf(remaining, inBuf.size.toLong()).toInt()
                    val n = handle.read(cursor, inBuf, 0, toRead)
                    if (n <= 0) break
                    cursor += n.toLong()
                    remaining -= n.toLong()
                    inBuf.usePinned { inPin ->
                        stream.next_in = inPin.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_in = n.toUInt()
                        while (!reachedEnd && (stream.avail_in > 0u || stream.avail_out == 0u)) {
                            stream.next_out = outPtr
                            stream.avail_out = outBuf.size.toUInt()
                            val rc = inflate(stream.ptr, Z_NO_FLUSH)
                            val produced = outBuf.size - stream.avail_out.toInt()
                            if (produced > 0) {
                                sink.write(outBuf, 0, produced)
                            }
                            if (rc == Z_STREAM_END) {
                                reachedEnd = true
                                break
                            }
                            if (rc == Z_BUF_ERROR && produced == 0 && stream.avail_in == 0u) {
                                break
                            }
                            if (rc != Z_OK) error("zlib stream inflate failed: $rc")
                        }
                    }
                }
                while (!reachedEnd) {
                    stream.next_in = null
                    stream.avail_in = 0u
                    stream.next_out = outPtr
                    stream.avail_out = outBuf.size.toUInt()
                    val rc = inflate(stream.ptr, Z_FINISH)
                    val produced = outBuf.size - stream.avail_out.toInt()
                    if (produced > 0) {
                        sink.write(outBuf, 0, produced)
                    }
                    if (rc == Z_STREAM_END) {
                        reachedEnd = true
                        break
                    }
                    if (rc == Z_BUF_ERROR || rc == Z_OK) {
                        if (produced == 0) break
                        continue
                    }
                    error("zlib stream tail drain failed: $rc")
                }
            }
        } finally {
            inflateEnd(stream.ptr)
        }
    }

    private data class StreamDeflateStats(
        val crc: Long,
        val compSize: Long,
        val uncompSize: Long
    )

    private fun streamDeflateFile(
        fs: FileSystem,
        sourcePath: Path,
        sink: BufferedSink
    ): StreamDeflateStats = memScoped {
        val stream = alloc<z_stream>()
        val initRc = deflateInit2(
            stream.ptr,
            Z_DEFAULT_COMPRESSION,
            Z_DEFLATED,
            -MAX_WBITS,
            8,
            Z_DEFAULT_STRATEGY
        )
        if (initRc != Z_OK) error("zlib deflateInit2 failed: $initRc")
        try {
            val inBuf = ByteArray(CHUNK_SIZE)
            val outBuf = ByteArray(CHUNK_SIZE)
            var crcAcc = crc32(0uL, null, 0u)
            var uncompTotal = 0L
            var compTotal = 0L

            outBuf.usePinned { outPin ->
                fs.source(sourcePath).buffer().use { src ->
                    while (true) {
                        val read = src.read(inBuf, 0, inBuf.size)
                        if (read <= 0) break
                        uncompTotal += read
                        inBuf.usePinned { inPin ->
                            crcAcc = crc32(crcAcc, inPin.addressOf(0).reinterpret(), read.toUInt())
                            stream.next_in = inPin.addressOf(0).reinterpret<UByteVar>()
                            stream.avail_in = read.toUInt()
                            while (stream.avail_in > 0u) {
                                stream.next_out = outPin.addressOf(0).reinterpret<UByteVar>()
                                stream.avail_out = outBuf.size.toUInt()
                                val rc = deflate(stream.ptr, Z_NO_FLUSH)
                                if (rc != Z_OK) error("zlib stream deflate failed: $rc")
                                val produced = outBuf.size - stream.avail_out.toInt()
                                if (produced > 0) {
                                    sink.write(outBuf, 0, produced)
                                    compTotal += produced
                                }
                            }
                        }
                    }
                }
                stream.next_in = null
                stream.avail_in = 0u
                while (true) {
                    stream.next_out = outPin.addressOf(0).reinterpret<UByteVar>()
                    stream.avail_out = outBuf.size.toUInt()
                    val rc = deflate(stream.ptr, Z_FINISH)
                    val produced = outBuf.size - stream.avail_out.toInt()
                    if (produced > 0) {
                        sink.write(outBuf, 0, produced)
                        compTotal += produced
                    }
                    if (rc == Z_STREAM_END) break
                    if (rc != Z_OK) error("zlib stream deflate finish failed: $rc")
                }
            }
            StreamDeflateStats(
                crc = crcAcc.toLong() and 0xFFFFFFFFL,
                compSize = compTotal,
                uncompSize = uncompTotal
            )
        } finally {
            deflateEnd(stream.ptr)
        }
    }

    private fun readExact(handle: FileHandle, offset: Long, length: Int): ByteArray {
        val buf = ByteArray(length)
        readExactInto(handle, offset, buf, length)
        return buf
    }

    private fun readExactInto(handle: FileHandle, offset: Long, target: ByteArray, length: Int) {
        var done = 0
        while (done < length) {
            val n = handle.read(offset + done.toLong(), target, done, length - done)
            if (n <= 0) break
            done += n
        }
    }

    private fun computeCrc32(bytes: ByteArray): Long {
        if (bytes.isEmpty()) return 0L
        var acc = crc32(0uL, null, 0u)
        bytes.usePinned { pinned ->
            acc = crc32(acc, pinned.addressOf(0).reinterpret(), bytes.size.toUInt())
        }
        return acc.toLong() and 0xFFFFFFFFL
    }

    private fun rawDeflate(input: ByteArray): ByteArray = memScoped {
        val stream = alloc<z_stream>()
        val initRc = deflateInit2(
            stream.ptr,
            Z_DEFAULT_COMPRESSION,
            Z_DEFLATED,
            -MAX_WBITS,
            8,
            Z_DEFAULT_STRATEGY
        )
        if (initRc != Z_OK) error("zlib deflateInit2 failed: $initRc")
        try {
            val outBuffer = Buffer()
            val chunk = ByteArray(CHUNK_SIZE)
            if (input.isEmpty()) {
                stream.next_in = null
                stream.avail_in = 0u
                chunk.usePinned { outPin ->
                    while (true) {
                        stream.next_out = outPin.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_out = chunk.size.toUInt()
                        val rc = deflate(stream.ptr, Z_FINISH)
                        val produced = chunk.size - stream.avail_out.toInt()
                        if (produced > 0) {
                            outBuffer.write(chunk, 0, produced)
                        }
                        if (rc == Z_STREAM_END) break
                        if (rc != Z_OK) error("zlib deflate failed: $rc")
                    }
                }
            } else {
                input.usePinned { inPin ->
                    stream.next_in = inPin.addressOf(0).reinterpret<UByteVar>()
                    stream.avail_in = input.size.toUInt()
                    chunk.usePinned { outPin ->
                        while (true) {
                            stream.next_out = outPin.addressOf(0).reinterpret<UByteVar>()
                            stream.avail_out = chunk.size.toUInt()
                            val rc = deflate(stream.ptr, Z_FINISH)
                            val produced = chunk.size - stream.avail_out.toInt()
                            if (produced > 0) {
                                outBuffer.write(chunk, 0, produced)
                            }
                            if (rc == Z_STREAM_END) break
                            if (rc != Z_OK) error("zlib deflate failed: $rc")
                        }
                    }
                }
            }
            outBuffer.readByteArray()
        } finally {
            deflateEnd(stream.ptr)
        }
    }

    private fun rawInflate(compressed: ByteArray, initialHint: Int): ByteArray = memScoped {
        if (compressed.isEmpty()) return ByteArray(0)
        val stream = alloc<z_stream>()
        val initRc = inflateInit2(stream.ptr, -MAX_WBITS)
        if (initRc != Z_OK) error("zlib inflateInit2 failed: $initRc")
        try {
            val outBuffer = Buffer()
            val chunk = ByteArray(maxOf(CHUNK_SIZE, minOf(initialHint, 262144)))
            compressed.usePinned { inPin ->
                stream.next_in = inPin.addressOf(0).reinterpret<UByteVar>()
                stream.avail_in = compressed.size.toUInt()
                chunk.usePinned { outPin ->
                    while (true) {
                        stream.next_out = outPin.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_out = chunk.size.toUInt()
                        val rc = inflate(stream.ptr, 0)
                        val produced = chunk.size - stream.avail_out.toInt()
                        if (produced > 0) {
                            outBuffer.write(chunk, 0, produced)
                        }
                        if (rc == Z_STREAM_END) break
                        if (rc != Z_OK) error("zlib inflate failed: $rc")
                        if (stream.avail_in == 0u && produced == 0) break
                    }
                }
            }
            outBuffer.readByteArray()
        } finally {
            inflateEnd(stream.ptr)
        }
    }

    private fun writeLocalHeader(
        sink: BufferedSink,
        nameBytes: ByteArray,
        flags: Int,
        method: Int,
        crc: Long,
        compSize: Long,
        uncompSize: Long
    ): Long {
        sink.writeIntLe(LOCAL_HEADER_SIG)
        sink.writeShortLe(20)
        sink.writeShortLe(flags)
        sink.writeShortLe(method)
        sink.writeShortLe(0)
        sink.writeShortLe(0)
        sink.writeIntLe(crc.toInt())
        sink.writeIntLe(compSize.toInt())
        sink.writeIntLe(uncompSize.toInt())
        sink.writeShortLe(nameBytes.size)
        sink.writeShortLe(0)
        sink.write(nameBytes)
        return 30L + nameBytes.size.toLong()
    }

    private fun writeDataDescriptor(
        sink: BufferedSink,
        crc: Long,
        compSize: Long,
        uncompSize: Long
    ): Long {
        sink.writeIntLe(DATA_DESC_SIG)
        sink.writeIntLe(crc.toInt())
        sink.writeIntLe(compSize.toInt())
        sink.writeIntLe(uncompSize.toInt())
        return 16L
    }

    private fun writeCentralHeader(sink: BufferedSink, rec: CentralRecord): Long {
        sink.writeIntLe(CENTRAL_HEADER_SIG)
        sink.writeShortLe(20)
        sink.writeShortLe(20)
        sink.writeShortLe(rec.flags)
        sink.writeShortLe(rec.method)
        sink.writeShortLe(0)
        sink.writeShortLe(0)
        sink.writeIntLe(rec.crc.toInt())
        sink.writeIntLe(rec.compSize.toInt())
        sink.writeIntLe(rec.uncompSize.toInt())
        sink.writeShortLe(rec.nameBytes.size)
        sink.writeShortLe(0)
        sink.writeShortLe(0)
        sink.writeShortLe(0)
        sink.writeShortLe(0)
        sink.writeIntLe(0)
        sink.writeIntLe(rec.localOffset.toInt())
        sink.write(rec.nameBytes)
        return 46L + rec.nameBytes.size.toLong()
    }

    private fun writeEocd(sink: BufferedSink, count: Int, cdSize: Long, cdOffset: Long) {
        sink.writeIntLe(EOCD_SIG)
        sink.writeShortLe(0)
        sink.writeShortLe(0)
        sink.writeShortLe(count)
        sink.writeShortLe(count)
        sink.writeIntLe(cdSize.toInt())
        sink.writeIntLe(cdOffset.toInt())
        sink.writeShortLe(0)
    }

    private fun findEocdOffset(data: ByteArray): Int {
        val minPos = maxOf(0, data.size - 65557)
        for (p in data.size - 22 downTo minPos) {
            if (readU32LE(data, p) == EOCD_SIG.toLong()) return p
        }
        return -1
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
}
