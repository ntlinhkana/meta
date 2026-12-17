package com.kana.meta.data.cache

import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import kotlin.concurrent.Volatile

object MetaLz4Codec {
    const val MAGIC_INT_BE: Int = 0x4D4C5A34
    const val MAGIC_MLZ5_INT_BE: Int = 0x4D4C5A35
    private const val MIN_COMPRESS_BYTES = 128
    private const val MAX_UNCOMPRESSED_BYTES = 64 * 1024 * 1024
    private const val HASH_LOG = 12
    private const val HASH_BUCKETS = 1 shl HASH_LOG
    private const val MIN_MATCH = 4
    private const val LAST_LITERALS = 5
    private const val MFLIMIT = 12
    private const val MAX_DISTANCE = 65535
    private const val PRIME32 = -1640531535

    private val JSON_PRESET_DICT: ByteArray = (
        """{"v":1,"k":"feed:","t":1700000000000,"p":{"result":[""" +
            """{"id":,"media_id":"","title":{"english":"","japanese":"","pretty":""},""" +
            """"images":{"pages":[{"t":"j","w":1280,"h":1800},{"t":"p","w":1280,"h":1800},{"t":"w","w":1280,"h":1800}],""" +
            """"cover":{"t":"j","w":350,"h":495},"thumbnail":{"t":"j","w":250,"h":354}},""" +
            """"scanlator":"","upload_date":1700000000,"num_pages":,"num_favorites":,""" +
            """"tags":[{"id":35762,"type":"tag","name":"sole female","url":"/tag/sole-female/","count":},""" +
            """{"id":35763,"type":"tag","name":"sole male","url":"/tag/sole-male/","count":},""" +
            """{"id":17249,"type":"language","name":"translated","url":"/language/translated/","count":},""" +
            """{"id":12227,"type":"language","name":"english","url":"/language/english/","count":},""" +
            """{"id":6346,"type":"language","name":"japanese","url":"/language/japanese/","count":},""" +
            """{"id":29963,"type":"language","name":"chinese","url":"/language/chinese/","count":},""" +
            """{"id":33172,"type":"category","name":"doujinshi","url":"/category/doujinshi/","count":},""" +
            """{"id":33173,"type":"category","name":"manga","url":"/category/manga/","count":},""" +
            """{"id":20905,"type":"tag","name":"full color","url":"/tag/full-color/","count":},""" +
            """{"id":8693,"type":"tag","name":"uncensored","url":"/tag/uncensored/","count":},""" +
            """{"id":2937,"type":"tag","name":"big breasts","url":"/tag/big-breasts/","count":},""" +
            """{"id":10314,"type":"tag","name":"schoolgirl uniform","url":"/tag/schoolgirl-uniform/","count":},""" +
            """{"id":13720,"type":"tag","name":"nakadashi","url":"/tag/nakadashi/","count":},""" +
            """{"id":24201,"type":"tag","name":"stockings","url":"/tag/stockings/","count":},""" +
            """{"id":29859,"type":"tag","name":"blowjob","url":"/tag/blowjob/","count":},""" +
            """{"id":14283,"type":"tag","name":"anal","url":"/tag/anal/","count":},""" +
            """{"id":20525,"type":"tag","name":"defloration","url":"/tag/defloration/","count":},""" +
            """{"id":19440,"type":"tag","name":"lolicon","url":"/tag/lolicon/","count":},""" +
            """{"id":8010,"type":"tag","name":"group","url":"/tag/group/","count":},""" +
            """{"id":7256,"type":"tag","name":"mmf threesome","url":"/tag/mmf-threesome/","count":},""" +
            """{"id":15348,"type":"tag","name":"ffm threesome","url":"/tag/ffm-threesome/","count":},""" +
            """{"id":12824,"type":"tag","name":"condom","url":"/tag/condom/","count":},""" +
            """{"id":25614,"type":"tag","name":"paizuri","url":"/tag/paizuri/","count":},""" +
            """{"id":20035,"type":"tag","name":"x-ray","url":"/tag/x-ray/","count":},""" +
            """{"id":13989,"type":"tag","name":"ahegao","url":"/tag/ahegao/","count":},""" +
            """{"id":31044,"type":"tag","name":"collar","url":"/tag/collar/","count":},""" +
            """{"id":19018,"type":"tag","name":"dark skin","url":"/tag/dark-skin/","count":},""" +
            """{"id":35970,"type":"tag","name":"dickgirl on dickgirl","url":"/tag/dickgirl-on-dickgirl/","count":},""" +
            """{"id":90671,"type":"parody","name":"original","url":"/parody/original/","count":},""" +
            """{"id":,"type":"artist","name":"","url":"/artist/","count":},""" +
            """{"id":,"type":"group","name":"","url":"/group/","count":},""" +
            """{"id":,"type":"character","name":"","url":"/character/","count":},""" +
            """{"id":,"type":"parody","name":"","url":"/parody/","count":}]""" +
            """}],"num_pages":,"per_page":25,"total":,""" +
            """"items":[{"id":,"media_id":"","title":"","english_title":"","japanese_title":"",""" +
            """"pretty_title":"","cover_url":"https://t3.nhentai.net/galleries/","thumbnail_url":"",""" +
            """"pages_count":,"favorites":,"upload_date":,"tag_ids":[],"blacklisted":false,""" +
            """"language":"english","category":"doujinshi","artists":[],"groups":[],"parodies":[],"characters":[]}],""" +
            """"comments":[{"id":,"gallery_id":,"poster":{"id":,"username":"","slug":"","avatar_url":"",""" +
            """"is_superuser":false,"is_staff":false},"post_date":,"body":""}],"related":[""" +
            """"gallery":{"id":,"media_id":"","pages":[{"number":1,"path":"galleries/","width":1280,"height":1800,""" +
            """"thumbnail_path":"galleries/","ext":"jpg"}]}}}"""
        ).encodeToByteArray()

    private val nativeDictLock = PlatformLock()

    @Volatile
    private var nativeDictLoaded = false

    private fun ensureNativePresetDictLoaded(): Boolean {
        if (!PascalEngine.isAvailable) return false
        if (nativeDictLoaded) return true
        return nativeDictLock.withLock {
            if (nativeDictLoaded) return@withLock true
            val ok = PascalEngine.setLz4PresetDict(JSON_PRESET_DICT)
            if (ok) {
                nativeDictLoaded = true
            }
            ok
        }
    }

    private fun hasLz4MagicPrefix(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 'M'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'Z'.code.toByte() &&
            (bytes[3] == '4'.code.toByte() || bytes[3] == '5'.code.toByte())
    }

    private fun isExpansionPlausible(srcLen: Int, originalLen: Int): Boolean {
        if (srcLen <= 0 || originalLen <= 0 || originalLen > MAX_UNCOMPRESSED_BYTES) return false
        if (srcLen < 3 && originalLen > 15) return false
        return originalLen.toLong() <= srcLen.toLong() * 255L + 16L
    }

    fun isLz4Frame(bytes: ByteArray): Boolean {
        return bytes.size >= 9 && hasLz4MagicPrefix(bytes)
    }

    fun isDictFrame(bytes: ByteArray): Boolean {
        return bytes.size >= 9 &&
            bytes[0] == 'M'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'Z'.code.toByte() &&
            bytes[3] == '5'.code.toByte()
    }

    fun compressFrame(raw: ByteArray): ByteArray {
        return compressFrameInternal(raw, usePresetDict = false)
    }

    fun compressJsonFrame(raw: ByteArray): ByteArray {
        return compressFrameInternal(raw, usePresetDict = true)
    }

    private fun compressFrameInternal(raw: ByteArray, usePresetDict: Boolean): ByteArray {
        if (raw.size < MIN_COMPRESS_BYTES || raw.size > MAX_UNCOMPRESSED_BYTES) {
            return raw
        }
        val block = compressBlock(raw, usePresetDict = usePresetDict) ?: return raw
        if (block.isEmpty() || block.size + 8 >= raw.size) {
            return raw
        }
        val framed = ByteArray(8 + block.size)
        framed[0] = 'M'.code.toByte()
        framed[1] = 'L'.code.toByte()
        framed[2] = 'Z'.code.toByte()
        framed[3] = if (usePresetDict) '5'.code.toByte() else '4'.code.toByte()
        val orig = raw.size
        framed[4] = ((orig ushr 24) and 0xFF).toByte()
        framed[5] = ((orig ushr 16) and 0xFF).toByte()
        framed[6] = ((orig ushr 8) and 0xFF).toByte()
        framed[7] = (orig and 0xFF).toByte()
        block.copyInto(framed, destinationOffset = 8, startIndex = 0, endIndex = block.size)
        return framed
    }

    fun decompressAuto(payload: ByteArray): ByteArray? {
        if (!hasLz4MagicPrefix(payload)) {
            return payload
        }
        if (payload.size < 9) {
            return null
        }
        val usePresetDict = payload[3] == '5'.code.toByte()
        val origLen = ((payload[4].toInt() and 0xFF) shl 24) or
            ((payload[5].toInt() and 0xFF) shl 16) or
            ((payload[6].toInt() and 0xFF) shl 8) or
            (payload[7].toInt() and 0xFF)
        val srcLen = payload.size - 8
        if (!isExpansionPlausible(srcLen, origLen)) {
            return null
        }
        return decompressBlockSlice(
            compressed = payload,
            srcOffset = 8,
            srcLen = srcLen,
            originalLen = origLen,
            usePresetDict = usePresetDict
        )
    }

    fun compressBlock(raw: ByteArray, usePresetDict: Boolean = false): ByteArray? {
        if (raw.isEmpty() || raw.size > MAX_UNCOMPRESSED_BYTES) return null
        if (PascalEngine.isAvailable) {
            if (!usePresetDict || ensureNativePresetDictLoaded()) {
                PascalEngine.lz4Compress(raw, usePresetDict = usePresetDict)?.let { return it }
            }
        }
        return compressBlockFallback(raw, if (usePresetDict) JSON_PRESET_DICT else null)
    }

    fun decompressBlock(
        compressed: ByteArray,
        originalLen: Int,
        usePresetDict: Boolean = false
    ): ByteArray? {
        return decompressBlockSlice(
            compressed = compressed,
            srcOffset = 0,
            srcLen = compressed.size,
            originalLen = originalLen,
            usePresetDict = usePresetDict
        )
    }

    fun decompressBlockSlice(
        compressed: ByteArray,
        srcOffset: Int,
        srcLen: Int,
        originalLen: Int,
        usePresetDict: Boolean = false
    ): ByteArray? {
        if (srcOffset < 0 || srcLen <= 0 || srcOffset > compressed.size ||
            srcLen > compressed.size - srcOffset || !isExpansionPlausible(srcLen, originalLen)
        ) {
            return null
        }
        if (PascalEngine.isAvailable && (!usePresetDict || ensureNativePresetDictLoaded())) {
            return PascalEngine.lz4Decompress(
                compressed = compressed,
                originalLen = originalLen,
                srcOffset = srcOffset,
                srcLen = srcLen,
                usePresetDict = usePresetDict
            )
        }
        return decompressBlockFallback(
            src = compressed,
            srcOffset = srcOffset,
            srcLen = srcLen,
            originalLen = originalLen,
            dict = if (usePresetDict) JSON_PRESET_DICT else null
        )
    }

    internal fun compressBlockFallback(src: ByteArray, dict: ByteArray? = null): ByteArray? {
        val srcLen = src.size
        if (srcLen <= 0 || srcLen > MAX_UNCOMPRESSED_BYTES) return null
        val dstCap = srcLen + (srcLen / 255) + 16
        val dst = ByteArray(dstCap)
        if (srcLen < MFLIMIT + 1) {
            val end = emitFinalLiteralsFallback(src, 0, srcLen, dst, 0)
            return if (end > 0) dst.copyOf(end) else null
        }

        val dictLen = if (dict != null && dict.size >= MIN_MATCH) dict.size else 0
        val effectiveDict = if (dictLen > 0) dict else null
        val table = IntArray(HASH_BUCKETS * 2) { -1 }
        if (effectiveDict != null) {
            var dPos = 0
            while (dPos <= dictLen - MIN_MATCH) {
                insertTwoWay(table, hashSeq4(readLe32(effectiveDict, dPos)) * 2, dPos)
                dPos++
            }
        }

        val matchLimit = srcLen - LAST_LITERALS
        val searchLimit = srcLen - MFLIMIT
        var anchor = 0
        var dstPos = 0
        var pos = 0

        while (pos <= searchLimit) {
            val seq = readLe32(src, pos)
            val bucket = hashSeq4(seq) * 2
            var bestRef = -1
            var matchLen = findBestTwoWayFallback(
                dict = effectiveDict,
                dictLen = dictLen,
                src = src,
                pos = pos,
                matchLimit = matchLimit,
                seq = seq,
                bucketBase = bucket,
                table = table,
                minBeatLen = 0
            ) { bestRef = it }
            insertTwoWay(table, bucket, dictLen + pos)

            if (matchLen < MIN_MATCH) {
                pos += 1 + ((pos - anchor) ushr 6)
                continue
            }

            if (matchLen < 64 && pos + 1 <= searchLimit) {
                val nextSeq = readLe32(src, pos + 1)
                val nextBucket = hashSeq4(nextSeq) * 2
                var lazyRef = -1
                val lazyLen = findBestTwoWayFallback(
                    dict = effectiveDict,
                    dictLen = dictLen,
                    src = src,
                    pos = pos + 1,
                    matchLimit = matchLimit,
                    seq = nextSeq,
                    bucketBase = nextBucket,
                    table = table,
                    minBeatLen = matchLen + 1
                ) { lazyRef = it }
                if (lazyLen >= matchLen + 2) {
                    insertTwoWay(table, nextBucket, dictLen + pos + 1)
                    pos++
                    matchLen = lazyLen
                    bestRef = lazyRef
                }
            }

            while (pos > anchor && bestRef > 0 &&
                ((dictLen - (bestRef - 1) + (pos - 1)) <= MAX_DISTANCE) &&
                readVirtualByte(effectiveDict, dictLen, src, bestRef - 1) == src[pos - 1]
            ) {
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
                src.copyInto(dst, destinationOffset = dstPos, startIndex = anchor, endIndex = anchor + litLen)
                dstPos += litLen
            }

            val offset = (dictLen + pos) - bestRef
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
            if (anchor + 2 >= 0 && anchor + 2 < pos - 2 && anchor + 2 <= searchLimit) {
                val headSeq = readLe32(src, anchor + 2)
                insertTwoWay(table, hashSeq4(headSeq) * 2, dictLen + anchor + 2)
            }
            anchor = pos

            if (pos - 2 in 0..searchLimit) {
                val tailSeq = readLe32(src, pos - 2)
                insertTwoWay(table, hashSeq4(tailSeq) * 2, dictLen + pos - 2)
            }
        }

        val finalLen = emitFinalLiteralsFallback(src, anchor, srcLen - anchor, dst, dstPos)
        return if (finalLen > 0) dst.copyOf(finalLen) else null
    }

    internal fun decompressBlockFallback(
        src: ByteArray,
        originalLen: Int,
        srcOffset: Int = 0,
        srcLen: Int = src.size - srcOffset,
        dict: ByteArray? = null
    ): ByteArray? {
        if (srcOffset < 0 || srcLen <= 0 || srcOffset > src.size ||
            srcLen > src.size - srcOffset || !isExpansionPlausible(srcLen, originalLen)
        ) {
            return null
        }
        val dictLen = dict?.size ?: 0
        val dst = try {
            ByteArray(originalLen)
        } catch (_: Throwable) {
            return null
        }
        val srcEnd = srcOffset + srcLen
        var srcPos = srcOffset
        var dstPos = 0

        while (srcPos < srcEnd) {
            val token = src[srcPos++].toInt() and 0xFF
            var litLen = token ushr 4
            if (litLen == 15) {
                while (true) {
                    if (srcPos >= srcEnd) return null
                    val extra = src[srcPos++].toInt() and 0xFF
                    if (litLen > originalLen - dstPos - extra) return null
                    litLen += extra
                    if (extra != 255) break
                }
            }
            if (litLen < 0 || litLen > srcEnd - srcPos || litLen > originalLen - dstPos) {
                return null
            }
            if (litLen > 0) {
                src.copyInto(dst, destinationOffset = dstPos, startIndex = srcPos, endIndex = srcPos + litLen)
                srcPos += litLen
                dstPos += litLen
            }
            if (srcPos == srcEnd) {
                break
            }
            if (srcEnd - srcPos < 2) return null
            val offset = (src[srcPos].toInt() and 0xFF) or ((src[srcPos + 1].toInt() and 0xFF) shl 8)
            srcPos += 2
            if (offset <= 0 || offset > dstPos + dictLen) return null

            val matchExtra = token and 0x0F
            var matchLen = matchExtra + MIN_MATCH
            if (matchExtra == 15) {
                while (true) {
                    if (srcPos >= srcEnd) return null
                    val extra = src[srcPos++].toInt() and 0xFF
                    if (matchLen > originalLen - dstPos - extra) return null
                    matchLen += extra
                    if (extra != 255) break
                }
            }
            if (matchLen < MIN_MATCH || dstPos + matchLen > originalLen) {
                return null
            }

            if (offset <= dstPos) {
                val matchSrc = dstPos - offset
                if (offset >= matchLen) {
                    dst.copyInto(dst, destinationOffset = dstPos, startIndex = matchSrc, endIndex = matchSrc + matchLen)
                } else {
                    for (i in 0 until matchLen) {
                        dst[dstPos + i] = dst[matchSrc + i]
                    }
                }
                dstPos += matchLen
            } else {
                val effectiveDict = dict ?: return null
                val dictBack = offset - dstPos
                val dictOff = dictLen - dictBack
                if (dictOff < 0) return null
                val dictTake = minOf(matchLen, dictBack)
                effectiveDict.copyInto(dst, destinationOffset = dstPos, startIndex = dictOff, endIndex = dictOff + dictTake)
                dstPos += dictTake
                val rem = matchLen - dictTake
                if (rem > 0) {
                    for (i in 0 until rem) {
                        dst[dstPos + i] = dst[i]
                    }
                    dstPos += rem
                }
            }
        }
        return if (dstPos == originalLen) dst else null
    }

    private fun readVirtualByte(dict: ByteArray?, dictLen: Int, src: ByteArray, vPos: Int): Byte {
        return if (vPos < dictLen && dict != null) dict[vPos] else src[vPos - dictLen]
    }

    private fun readLe32(buf: ByteArray, off: Int): Int {
        return (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)
    }

    private fun readVirtualLe32(dict: ByteArray?, dictLen: Int, src: ByteArray, vPos: Int): Int {
        if (dict != null && vPos + 4 <= dictLen) {
            return readLe32(dict, vPos)
        }
        if (vPos >= dictLen) {
            return readLe32(src, vPos - dictLen)
        }
        val b0 = readVirtualByte(dict, dictLen, src, vPos).toInt() and 0xFF
        val b1 = readVirtualByte(dict, dictLen, src, vPos + 1).toInt() and 0xFF
        val b2 = readVirtualByte(dict, dictLen, src, vPos + 2).toInt() and 0xFF
        val b3 = readVirtualByte(dict, dictLen, src, vPos + 3).toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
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

    private inline fun findBestTwoWayFallback(
        dict: ByteArray?,
        dictLen: Int,
        src: ByteArray,
        pos: Int,
        matchLimit: Int,
        seq: Int,
        bucketBase: Int,
        table: IntArray,
        minBeatLen: Int,
        onRef: (Int) -> Unit
    ): Int {
        val maxAdd = matchLimit - (pos + MIN_MATCH)
        if (maxAdd < 0) return 0
        val maxPossible = MIN_MATCH + maxAdd
        var checkLen = minBeatLen
        if (checkLen >= maxPossible) return 0
        val vPos = dictLen + pos
        var bestLen = 0
        val cand0 = table[bucketBase]
        if (cand0 >= 0 && vPos > cand0 && (vPos - cand0) <= MAX_DISTANCE &&
            (checkLen == 0 || readVirtualByte(dict, dictLen, src, cand0 + checkLen) == src[pos + checkLen]) &&
            readVirtualLe32(dict, dictLen, src, cand0) == seq
        ) {
            val len0 = MIN_MATCH + countMatchVirtualFallback(dict, dictLen, src, pos + MIN_MATCH, cand0 + MIN_MATCH, maxAdd)
            if (len0 > checkLen) {
                bestLen = len0
                checkLen = len0
                onRef(cand0)
            }
        }
        if (checkLen >= maxPossible) return bestLen
        val cand1 = table[bucketBase + 1]
        if (cand1 >= 0 && cand1 != cand0 && vPos > cand1 && (vPos - cand1) <= MAX_DISTANCE &&
            (checkLen == 0 || readVirtualByte(dict, dictLen, src, cand1 + checkLen) == src[pos + checkLen]) &&
            readVirtualLe32(dict, dictLen, src, cand1) == seq
        ) {
            val len1 = MIN_MATCH + countMatchVirtualFallback(dict, dictLen, src, pos + MIN_MATCH, cand1 + MIN_MATCH, maxAdd)
            if (len1 > checkLen) {
                bestLen = len1
                onRef(cand1)
            }
        }
        return bestLen
    }

    private fun countMatchVirtualFallback(
        dict: ByteArray?,
        dictLen: Int,
        src: ByteArray,
        srcOff: Int,
        refVOff: Int,
        maxAdd: Int
    ): Int {
        var i = 0
        if (refVOff >= dictLen) {
            val bOff = refVOff - dictLen
            while (i < maxAdd && src[srcOff + i] == src[bOff + i]) {
                i++
            }
            return i
        }
        while (i < maxAdd && src[srcOff + i] == readVirtualByte(dict, dictLen, src, refVOff + i)) {
            i++
        }
        return i
    }

    private fun emitFinalLiteralsFallback(src: ByteArray, anchor: Int, litLen: Int, dst: ByteArray, startDst: Int): Int {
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
            src.copyInto(dst, destinationOffset = dstPos, startIndex = anchor, endIndex = anchor + litLen)
            dstPos += litLen
        }
        return dstPos
    }
}
