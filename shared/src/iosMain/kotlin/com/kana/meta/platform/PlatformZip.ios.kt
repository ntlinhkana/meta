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
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import platform.zlib.MAX_WBITS
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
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
    private const val CENTRAL_HEADER_SIG: Int = 0x02014B50
    private const val EOCD_SIG: Int = 0x06054B50
    private const val CHUNK_SIZE: Int = 65536

    private data class CentralRecord(
        val nameBytes: ByteArray,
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
                    offset += writeLocalHeader(sink, nameBytes, method, crcVal, payload.size.toLong(), bytes.size.toLong())
                    if (payload.isNotEmpty()) {
                        sink.write(payload)
                        offset += payload.size.toLong()
                    }
                    records.add(
                        CentralRecord(
                            nameBytes = nameBytes,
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
                    if (compression == ZipCompression.STORE) {
                        val nameBytes = name.encodeToByteArray()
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
                        offset += writeLocalHeader(sink, nameBytes, 0, crcAcc.toLong() and 0xFFFFFFFFL, totalSize, totalSize)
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
                                method = 0,
                                crc = crcAcc.toLong() and 0xFFFFFFFFL,
                                compSize = totalSize,
                                uncompSize = totalSize,
                                localOffset = localOffset
                            )
                        )
                    } else {
                        val allBytes = fs.read(sourcePath) { readByteArray() }
                        writeEntryBytes(name, allBytes, ZipCompression.DEFLATE)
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
        val data = fs.read(sourcePath) { readByteArray() }
        if (data.size < 22) return

        val eocdPos = findEocdOffset(data)
        if (eocdPos < 0) return

        val entryCount = readU16LE(data, eocdPos + 10)
        val cdOffset = readU32LE(data, eocdPos + 16).toInt()
        var pos = cdOffset

        for (i in 0 until entryCount) {
            if (pos + 46 > data.size) break
            if (readU32LE(data, pos) != CENTRAL_HEADER_SIG.toLong()) break
            val method = readU16LE(data, pos + 10)
            val compSize = readU32LE(data, pos + 20).toInt()
            val uncompSize = readU32LE(data, pos + 24).toInt()
            val nameLen = readU16LE(data, pos + 28)
            val extraLen = readU16LE(data, pos + 30)
            val commentLen = readU16LE(data, pos + 32)
            val localOff = readU32LE(data, pos + 42).toInt()
            val nameStart = pos + 46
            if (nameStart + nameLen > data.size) break
            val name = data.copyOfRange(nameStart, nameStart + nameLen).decodeToString()
            pos = nameStart + nameLen + extraLen + commentLen

            if (name.endsWith("/")) continue
            if (localOff + 30 > data.size) continue
            if (readU32LE(data, localOff) != LOCAL_HEADER_SIG.toLong()) continue
            val localNameLen = readU16LE(data, localOff + 26)
            val localExtraLen = readU16LE(data, localOff + 28)
            val dataStart = localOff + 30 + localNameLen + localExtraLen
            val dataEnd = dataStart + compSize
            if (dataStart < 0 || dataEnd > data.size) continue

            onEntry(name) {
                val slice = data.copyOfRange(dataStart, dataEnd)
                when (method) {
                    0 -> slice
                    8 -> rawInflate(slice, uncompSize.coerceAtLeast(slice.size * 2))
                    else -> error("Unsupported ZIP compression method: $method")
                }
            }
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
        if (input.isEmpty()) return ByteArray(0)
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
        method: Int,
        crc: Long,
        compSize: Long,
        uncompSize: Long
    ): Long {
        sink.writeIntLe(LOCAL_HEADER_SIG)
        sink.writeShortLe(20)
        sink.writeShortLe(0x0800)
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

    private fun writeCentralHeader(sink: BufferedSink, rec: CentralRecord): Long {
        sink.writeIntLe(CENTRAL_HEADER_SIG)
        sink.writeShortLe(20)
        sink.writeShortLe(20)
        sink.writeShortLe(0x0800)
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
