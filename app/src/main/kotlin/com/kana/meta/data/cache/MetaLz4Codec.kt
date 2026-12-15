package com.kana.meta.data.cache

import com.kana.meta.data.nativebridge.PascalEngine

object MetaLz4Codec {
    const val MAGIC_INT_BE: Int = 0x4D4C5A34
    private const val MIN_COMPRESS_BYTES = 128
    private const val MAX_UNCOMPRESSED_BYTES = 64 * 1024 * 1024
    private const val HASH_LOG = 12
    private const val HASH_BUCKETS = 1 shl HASH_LOG
    private const val MIN_MATCH = 4
    private const val LAST_LITERALS = 5
    private const val MFLIMIT = 12
    private const val MAX_DISTANCE = 65535
    private const val PRIME32 = -1640531535

    fun isLz4Frame(bytes: ByteArray): Boolean {
        return bytes.size >= 9 &&
            bytes[0] == 'M'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'Z'.code.toByte() &&
            bytes[3] == '4'.code.toByte()
    }

    fun compressFrame(raw: ByteArray): ByteArray {
        if (raw.size < MIN_COMPRESS_BYTES || raw.size > MAX_UNCOMPRESSED_BYTES) {
            return raw
        }
        val block = compressBlock(raw) ?: return raw
        if (block.isEmpty() || block.size + 8 >= raw.size) {
            return raw
        }
        val framed = ByteArray(8 + block.size)
        framed[0] = 'M'.code.toByte()
        framed[1] = 'L'.code.toByte()
        framed[2] = 'Z'.code.toByte()
        framed[3] = '4'.code.toByte()
        val orig = raw.size
        framed[4] = ((orig ushr 24) and 0xFF).toByte()
        framed[5] = ((orig ushr 16) and 0xFF).toByte()
        framed[6] = ((orig ushr 8) and 0xFF).toByte()
        framed[7] = (orig and 0xFF).toByte()
        System.arraycopy(block, 0, framed, 8, block.size)
        return framed
    }

    fun decompressAuto(payload: ByteArray): ByteArray? {
        if (!isLz4Frame(payload)) {
            return payload
        }
        val origLen = ((payload[4].toInt() and 0xFF) shl 24) or
            ((payload[5].toInt() and 0xFF) shl 16) or
            ((payload[6].toInt() and 0xFF) shl 8) or
            (payload[7].toInt() and 0xFF)
        if (origLen <= 0 || origLen > MAX_UNCOMPRESSED_BYTES) {
            return null
        }
        val block = payload.copyOfRange(8, payload.size)
        return decompressBlock(block, origLen)
    }

    fun compressBlock(raw: ByteArray): ByteArray? {
        if (raw.isEmpty() || raw.size > MAX_UNCOMPRESSED_BYTES) return null
        if (PascalEngine.isAvailable) {
            PascalEngine.lz4Compress(raw)?.let { return it }
        }
        return compressBlockJvm(raw)
    }

    fun decompressBlock(compressed: ByteArray, originalLen: Int): ByteArray? {
        if (compressed.isEmpty() || originalLen <= 0 || originalLen > MAX_UNCOMPRESSED_BYTES) {
            return null
        }
        if (PascalEngine.isAvailable) {
            PascalEngine.lz4Decompress(compressed, originalLen)?.let { return it }
        }
        return decompressBlockJvm(compressed, originalLen)
    }

    internal fun compressBlockJvm(src: ByteArray): ByteArray? {
        val srcLen = src.size
        if (srcLen <= 0 || srcLen > MAX_UNCOMPRESSED_BYTES) return null
        val dstCap = srcLen + (srcLen / 255) + 16
        val dst = ByteArray(dstCap)
        if (srcLen < MFLIMIT + 1) {
            val end = emitFinalLiteralsJvm(src, 0, srcLen, dst, 0)
            return if (end > 0) dst.copyOf(end) else null
        }

        val table = IntArray(HASH_BUCKETS * 2) { -1 }
        val matchLimit = srcLen - LAST_LITERALS
        val searchLimit = srcLen - MFLIMIT
        var anchor = 0
        var dstPos = 0

        val firstSeq = readLe32(src, 0)
        insertTwoWay(table, hashSeq4(firstSeq) * 2, 0)
        var pos = 1

        while (pos <= searchLimit) {
            val seq = readLe32(src, pos)
            val bucket = hashSeq4(seq) * 2
            var bestRef = -1
            var matchLen = findBestTwoWayJvm(src, pos, matchLimit, seq, bucket, table) { bestRef = it }
            insertTwoWay(table, bucket, pos)

            if (matchLen < MIN_MATCH) {
                pos += 1 + ((pos - anchor) ushr 6)
                continue
            }

            if (matchLen < 64 && pos + 1 <= searchLimit) {
                val nextSeq = readLe32(src, pos + 1)
                val nextBucket = hashSeq4(nextSeq) * 2
                var lazyRef = -1
                val lazyLen = findBestTwoWayJvm(src, pos + 1, matchLimit, nextSeq, nextBucket, table) { lazyRef = it }
                if (lazyLen >= matchLen + 2) {
                    insertTwoWay(table, nextBucket, pos + 1)
                    pos++
                    matchLen = lazyLen
                    bestRef = lazyRef
                }
            }

            while (pos > anchor && bestRef > 0 && src[pos - 1] == src[bestRef - 1]) {
                pos--
                bestRef--
                matchLen++
            }

            val litLen = pos - anchor
            val matchExtra = matchLen - MIN_MATCH
            val tokenHigh = if (litLen >= 15) 15 shl 4 else litLen shl 4
            val tokenLow = if (matchExtra >= 15) 15 else matchExtra
            if (dstPos >= dstCap) return null
            dst[dstPos++] = (tokenHigh or tokenLow).toByte()

            if (litLen >= 15) {
                var rem = litLen - 15
                while (rem >= 255) {
                    if (dstPos >= dstCap) return null
                    dst[dstPos++] = 255.toByte()
                    rem -= 255
                }
                if (dstPos >= dstCap) return null
                dst[dstPos++] = rem.toByte()
            }

            if (litLen > 0) {
                if (dstPos + litLen > dstCap) return null
                System.arraycopy(src, anchor, dst, dstPos, litLen)
                dstPos += litLen
            }

            val offset = pos - bestRef
            if (offset <= 0 || offset > MAX_DISTANCE || dstPos + 2 > dstCap) return null
            dst[dstPos++] = (offset and 0xFF).toByte()
            dst[dstPos++] = ((offset ushr 8) and 0xFF).toByte()

            if (matchExtra >= 15) {
                var rem = matchExtra - 15
                while (rem >= 255) {
                    if (dstPos >= dstCap) return null
                    dst[dstPos++] = 255.toByte()
                    rem -= 255
                }
                if (dstPos >= dstCap) return null
                dst[dstPos++] = rem.toByte()
            }

            pos += matchLen
            anchor = pos

            if (pos - 2 in 0..searchLimit) {
                val tailSeq = readLe32(src, pos - 2)
                insertTwoWay(table, hashSeq4(tailSeq) * 2, pos - 2)
            }
        }

        val finalLen = emitFinalLiteralsJvm(src, anchor, srcLen - anchor, dst, dstPos)
        return if (finalLen > 0) dst.copyOf(finalLen) else null
    }

    internal fun decompressBlockJvm(src: ByteArray, originalLen: Int): ByteArray? {
        if (src.isEmpty() || originalLen <= 0 || originalLen > MAX_UNCOMPRESSED_BYTES) return null
        val dst = ByteArray(originalLen)
        val srcLen = src.size
        var srcPos = 0
        var dstPos = 0

        while (srcPos < srcLen) {
            val token = src[srcPos++].toInt() and 0xFF
            var litLen = token ushr 4
            if (litLen == 15) {
                while (true) {
                    if (srcPos >= srcLen) return null
                    val extra = src[srcPos++].toInt() and 0xFF
                    if (litLen > originalLen - dstPos - extra) return null
                    litLen += extra
                    if (extra != 255) break
                }
            }
            if (litLen < 0 || srcPos + litLen > srcLen || dstPos + litLen > originalLen) {
                return null
            }
            if (litLen > 0) {
                System.arraycopy(src, srcPos, dst, dstPos, litLen)
                srcPos += litLen
                dstPos += litLen
            }
            if (srcPos == srcLen) {
                break
            }
            if (srcPos + 2 > srcLen) return null
            val offset = (src[srcPos].toInt() and 0xFF) or ((src[srcPos + 1].toInt() and 0xFF) shl 8)
            srcPos += 2
            if (offset <= 0 || offset > dstPos) return null

            val matchExtra = token and 0x0F
            var matchLen = matchExtra + MIN_MATCH
            if (matchExtra == 15) {
                while (true) {
                    if (srcPos >= srcLen) return null
                    val extra = src[srcPos++].toInt() and 0xFF
                    if (matchLen > originalLen - dstPos - extra) return null
                    matchLen += extra
                    if (extra != 255) break
                }
            }
            if (matchLen < MIN_MATCH || dstPos + matchLen > originalLen) {
                return null
            }
            val matchSrc = dstPos - offset
            if (offset >= matchLen) {
                System.arraycopy(dst, matchSrc, dst, dstPos, matchLen)
            } else {
                for (i in 0 until matchLen) {
                    dst[dstPos + i] = dst[matchSrc + i]
                }
            }
            dstPos += matchLen
        }
        return if (dstPos == originalLen) dst else null
    }

    private fun readLe32(buf: ByteArray, off: Int): Int {
        return (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)
    }

    private fun hashSeq4(seq: Int): Int {
        return (seq * PRIME32) ushr (32 - HASH_LOG)
    }

    private fun insertTwoWay(table: IntArray, bucketBase: Int, pos: Int) {
        if (table[bucketBase] != pos) {
            table[bucketBase + 1] = table[bucketBase]
            table[bucketBase] = pos
        }
    }

    private inline fun findBestTwoWayJvm(
        src: ByteArray,
        pos: Int,
        matchLimit: Int,
        seq: Int,
        bucketBase: Int,
        table: IntArray,
        onRef: (Int) -> Unit
    ): Int {
        val maxAdd = matchLimit - (pos + MIN_MATCH)
        if (maxAdd < 0) return 0
        var bestLen = 0
        val cand0 = table[bucketBase]
        if (cand0 >= 0 && pos > cand0 && (pos - cand0) <= MAX_DISTANCE && readLe32(src, cand0) == seq) {
            bestLen = MIN_MATCH + countMatchJvm(src, pos + MIN_MATCH, cand0 + MIN_MATCH, maxAdd)
            onRef(cand0)
        }
        val cand1 = table[bucketBase + 1]
        if (cand1 >= 0 && cand1 != cand0 && pos > cand1 && (pos - cand1) <= MAX_DISTANCE && readLe32(src, cand1) == seq) {
            val len1 = MIN_MATCH + countMatchJvm(src, pos + MIN_MATCH, cand1 + MIN_MATCH, maxAdd)
            if (len1 > bestLen) {
                bestLen = len1
                onRef(cand1)
            }
        }
        return bestLen
    }

    private fun countMatchJvm(src: ByteArray, aOff: Int, bOff: Int, maxAdd: Int): Int {
        var i = 0
        while (i < maxAdd && src[aOff + i] == src[bOff + i]) {
            i++
        }
        return i
    }

    private fun emitFinalLiteralsJvm(src: ByteArray, anchor: Int, litLen: Int, dst: ByteArray, startDst: Int): Int {
        if (litLen < 0) return 0
        var dstPos = startDst
        val dstCap = dst.size
        val token = if (litLen >= 15) 15 shl 4 else litLen shl 4
        if (dstPos >= dstCap) return 0
        dst[dstPos++] = token.toByte()
        if (litLen >= 15) {
            var rem = litLen - 15
            while (rem >= 255) {
                if (dstPos >= dstCap) return 0
                dst[dstPos++] = 255.toByte()
                rem -= 255
            }
            if (dstPos >= dstCap) return 0
            dst[dstPos++] = rem.toByte()
        }
        if (litLen > 0) {
            if (dstPos + litLen > dstCap) return 0
            System.arraycopy(src, anchor, dst, dstPos, litLen)
            dstPos += litLen
        }
        return dstPos
    }
}
