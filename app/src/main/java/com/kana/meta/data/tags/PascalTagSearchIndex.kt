package com.kana.meta.data.tags

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.nativebridge.PascalEngine
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

class CompactTagCorpus(
    val ids: IntArray,
    val types: ByteArray,
    val counts: IntArray,
    val nameOffsets: IntArray,
    val nameBytes: ByteArray
) {
    val size: Int get() = ids.size

    companion object {
        val EMPTY = CompactTagCorpus(
            ids = IntArray(0),
            types = ByteArray(0),
            counts = IntArray(0),
            nameOffsets = IntArray(1),
            nameBytes = ByteArray(0)
        )

        fun fromTags(tags: List<Tag>): CompactTagCorpus {
            val n = tags.size
            if (n == 0) return EMPTY
            val ids = IntArray(n)
            val types = ByteArray(n)
            val counts = IntArray(n)
            val offsets = IntArray(n + 1)
            var buf = ByteArray((n * 16).coerceAtLeast(64))
            var writePos = 0
            for (i in 0 until n) {
                val t = tags[i]
                ids[i] = t.id
                types[i] = t.type.id.toByte()
                counts[i] = t.count
                offsets[i] = writePos
                val name = t.name
                val nameLen = name.length
                val needed = writePos + nameLen * 3
                if (needed > buf.size) {
                    var nextSize = buf.size shl 1
                    while (nextSize < needed) {
                        nextSize = nextSize shl 1
                    }
                    buf = buf.copyOf(nextSize)
                }
                writePos = encodeUtf8Into(name, buf, writePos)
            }
            offsets[n] = writePos
            val finalBytes = if (writePos == buf.size) buf else buf.copyOf(writePos)
            return CompactTagCorpus(
                ids = ids,
                types = types,
                counts = counts,
                nameOffsets = offsets,
                nameBytes = finalBytes
            )
        }

        internal fun encodeUtf8Into(text: CharSequence, dst: ByteArray, startPos: Int): Int {
            var pos = startPos
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i].code
                if (ch < 0x80) {
                    dst[pos++] = ch.toByte()
                    i++
                } else if (ch < 0x800) {
                    dst[pos++] = (0xC0 or (ch shr 6)).toByte()
                    dst[pos++] = (0x80 or (ch and 0x3F)).toByte()
                    i++
                } else if (ch in 0xD800..0xDBFF && i + 1 < len) {
                    val low = text[i + 1].code
                    if (low in 0xDC00..0xDFFF) {
                        val cp = 0x10000 + (((ch - 0xD800) shl 10) or (low - 0xDC00))
                        dst[pos++] = (0xF0 or (cp shr 18)).toByte()
                        dst[pos++] = (0x80 or ((cp shr 12) and 0x3F)).toByte()
                        dst[pos++] = (0x80 or ((cp shr 6) and 0x3F)).toByte()
                        dst[pos++] = (0x80 or (cp and 0x3F)).toByte()
                        i += 2
                    } else {
                        dst[pos++] = '?'.code.toByte()
                        i++
                    }
                } else {
                    dst[pos++] = (0xE0 or (ch shr 12)).toByte()
                    dst[pos++] = (0x80 or ((ch shr 6) and 0x3F)).toByte()
                    dst[pos++] = (0x80 or (ch and 0x3F)).toByte()
                    i++
                }
            }
            return pos
        }
    }
}

class PascalTagSearchIndex(
    private val loadCorpus: suspend () -> CompactTagCorpus,
    private val hydrateTagsByIds: suspend (List<Int>) -> Map<Int, Tag>,
    private val isNativeAvailable: () -> Boolean = { PascalEngine.isAvailable }
) {
    private val loadMutex = Mutex()
    private val requestedVersion = AtomicLong(1L)
    private val loadedVersion = AtomicLong(0L)
    private val countRef = AtomicInteger(0)

    @Volatile
    private var fallbackCorpus: FallbackPreparedCorpus? = null

    val indexedCount: Int get() = countRef.get()

    fun invalidate() {
        requestedVersion.incrementAndGet()
    }

    suspend fun ensureLoaded(): Int {
        if (loadedVersion.get() == requestedVersion.get()) {
            return countRef.get()
        }
        return loadMutex.withLock {
            while (true) {
                val targetVersion = requestedVersion.get()
                if (loadedVersion.get() == targetVersion) {
                    return@withLock countRef.get()
                }
                val corpus = loadCorpus()
                val loadedCount = withContext(Dispatchers.Default) {
                    if (corpus.size == 0) {
                        if (isNativeAvailable()) {
                            PascalEngine.clearTagIndex()
                        }
                        fallbackCorpus = null
                        0
                    } else if (isNativeAvailable()) {
                        fallbackCorpus = null
                        PascalEngine.loadTagIndex(
                            ids = corpus.ids,
                            types = corpus.types,
                            counts = corpus.counts,
                            nameOffsets = corpus.nameOffsets,
                            nameBytes = corpus.nameBytes
                        )
                    } else {
                        val prepared = TagFuzzyScorer.prepare(corpus)
                        fallbackCorpus = prepared
                        prepared.size
                    }
                }
                countRef.set(loadedCount)
                loadedVersion.set(targetVersion)
                if (requestedVersion.get() == targetVersion) {
                    return@withLock loadedCount
                }
            }
            @Suppress("UNREACHABLE_CODE")
            countRef.get()
        }
    }

    suspend fun searchTagIds(
        query: String,
        type: TagType? = null,
        minCount: Int = 0,
        limit: Int = 36
    ): IntArray {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) {
            return IntArray(0)
        }
        val count = ensureLoaded()
        if (count <= 0) {
            return IntArray(0)
        }
        val typeFilter = type?.id ?: -1
        val queryUtf8 = trimmed.toByteArray(Charsets.UTF_8)
        return withContext(Dispatchers.Default) {
            if (isNativeAvailable()) {
                PascalEngine.searchTags(
                    queryUtf8 = queryUtf8,
                    typeFilter = typeFilter,
                    minCount = minCount,
                    limit = limit
                )
            } else {
                val prepared = fallbackCorpus ?: return@withContext IntArray(0)
                TagFuzzyScorer.search(
                    corpus = prepared,
                    queryUtf8 = queryUtf8,
                    typeFilter = typeFilter,
                    minCount = minCount,
                    limit = limit
                )
            }
        }
    }

    suspend fun searchTags(
        query: String,
        type: TagType? = null,
        minCount: Int = 0,
        limit: Int = 36
    ): List<Tag> {
        val ids = searchTagIds(query = query, type = type, minCount = minCount, limit = limit)
        if (ids.isEmpty()) {
            return emptyList()
        }
        val idList = ArrayList<Int>(ids.size)
        for (id in ids) {
            idList.add(id)
        }
        val hydrated = hydrateTagsByIds(idList)
        val ordered = ArrayList<Tag>(ids.size)
        for (id in ids) {
            val tag = hydrated[id]
            if (tag != null) {
                ordered.add(tag)
            }
        }
        return ordered
    }
}

internal class FallbackPreparedCorpus(
    val ids: IntArray,
    val types: ByteArray,
    val counts: IntArray,
    val nameOffsets: IntArray,
    val nameLengths: IntArray,
    val firstChars: ByteArray,
    val secondChars: ByteArray,
    val lowerNameBytes: ByteArray,
    val nameMasks: LongArray,
    val typeStarts: IntArray,
    val typeEnds: IntArray
) {
    val size: Int get() = ids.size
}

internal object TagFuzzyScorer {
    private const val MAX_RESULTS = 512
    private const val MAX_QUERY_LEN = 128
    private const val BUCKET_COUNT = 9
    private const val OTHER_BUCKET = 8
    private val SCAN_ORDER = intArrayOf(3, 4, 1, 2, 5, 6, 7, 0, 8)

    private val ASCII_LOWER_LUT = ByteArray(256) { i ->
        if (i in 65..90) (i + 32).toByte() else i.toByte()
    }

    private val WORD_SEP_LUT = ByteArray(256) { i ->
        if (i == 32 || i == 45 || i == 95 || i == 47 || i == 40 || i == 46) 1 else 0
    }

    private val CHAR_MASK_LUT = LongArray(256) { i ->
        when {
            i in 97..122 -> 1L shl (i - 97)
            i in 65..90 -> 1L shl (i - 65)
            i in 48..57 -> 1L shl (26 + (i - 48))
            i > 32 && WORD_SEP_LUT[i].toInt() == 0 -> 1L shl (36 + ((i * 17) % 28))
            else -> 0L
        }
    }

    fun prepare(corpus: CompactTagCorpus): FallbackPreparedCorpus {
        val n = corpus.size
        val bucketCounts = IntArray(BUCKET_COUNT)
        for (i in 0 until n) {
            val t = corpus.types[i].toInt() and 0xFF
            val b = if (t < OTHER_BUCKET) t else OTHER_BUCKET
            bucketCounts[b]++
        }
        val typeStarts = IntArray(BUCKET_COUNT)
        val typeEnds = IntArray(BUCKET_COUNT)
        val bucketWrite = IntArray(BUCKET_COUNT)
        var cursor = 0
        for (b in 0 until BUCKET_COUNT) {
            typeStarts[b] = cursor
            bucketWrite[b] = cursor
            cursor += bucketCounts[b]
            typeEnds[b] = cursor
        }

        val order = IntArray(n)
        for (i in 0 until n) {
            val t = corpus.types[i].toInt() and 0xFF
            val b = if (t < OTHER_BUCKET) t else OTHER_BUCKET
            order[bucketWrite[b]++] = i
        }

        for (b in 0 until BUCKET_COUNT) {
            val lo = typeStarts[b]
            val hi = typeEnds[b] - 1
            if (hi > lo) {
                sortBucketByCountDesc(order, lo, hi, corpus.counts, corpus.ids)
            }
        }

        val orderedIds = IntArray(n)
        val orderedTypes = ByteArray(n)
        val orderedCounts = IntArray(n)
        val nameOffsets = IntArray(n)
        val nameLengths = IntArray(n)
        val firstChars = ByteArray(n)
        val secondChars = ByteArray(n)
        val nameMasks = LongArray(n)
        val rawBytes = corpus.nameBytes
        val orderedBytes = ByteArray(rawBytes.size)
        var writeOff = 0

        for (i in 0 until n) {
            val rawIdx = order[i]
            orderedIds[i] = corpus.ids[rawIdx]
            orderedTypes[i] = corpus.types[rawIdx]
            orderedCounts[i] = corpus.counts[rawIdx]

            val sOff = corpus.nameOffsets[rawIdx]
            val eOff = corpus.nameOffsets[rawIdx + 1]
            if (sOff >= 0 && eOff > sOff && eOff <= rawBytes.size) {
                val segLen = eOff - sOff
                nameOffsets[i] = writeOff
                nameLengths[i] = segLen
                var mask = 0L
                for (k in 0 until segLen) {
                    val lowered = ASCII_LOWER_LUT[rawBytes[sOff + k].toInt() and 0xFF]
                    orderedBytes[writeOff + k] = lowered
                    mask = mask or CHAR_MASK_LUT[lowered.toInt() and 0xFF]
                }
                firstChars[i] = orderedBytes[writeOff]
                secondChars[i] = if (segLen >= 2) orderedBytes[writeOff + 1] else 0
                nameMasks[i] = mask
                writeOff += segLen
            }
        }

        val finalBytes = if (writeOff == orderedBytes.size) orderedBytes else orderedBytes.copyOf(writeOff)
        return FallbackPreparedCorpus(
            ids = orderedIds,
            types = orderedTypes,
            counts = orderedCounts,
            nameOffsets = nameOffsets,
            nameLengths = nameLengths,
            firstChars = firstChars,
            secondChars = secondChars,
            lowerNameBytes = finalBytes,
            nameMasks = nameMasks,
            typeStarts = typeStarts,
            typeEnds = typeEnds
        )
    }

    private fun rawIsBefore(idxA: Int, idxB: Int, counts: IntArray, ids: IntArray): Boolean {
        val ca = counts[idxA]
        val cb = counts[idxB]
        if (ca != cb) return ca > cb
        return ids[idxA] < ids[idxB]
    }

    private fun sortBucketByCountDesc(order: IntArray, loIdx: Int, hiIdx: Int, counts: IntArray, ids: IntArray) {
        val stackLo = IntArray(64)
        val stackHi = IntArray(64)
        var top = 0
        stackLo[0] = loIdx
        stackHi[0] = hiIdx
        top++

        while (top > 0) {
            top--
            var lo = stackLo[top]
            var hi = stackHi[top]

            while (hi - lo > 16) {
                val mid = lo + ((hi - lo) ushr 1)
                if (rawIsBefore(order[mid], order[lo], counts, ids)) {
                    val t = order[lo]; order[lo] = order[mid]; order[mid] = t
                }
                if (rawIsBefore(order[hi], order[lo], counts, ids)) {
                    val t = order[lo]; order[lo] = order[hi]; order[hi] = t
                }
                if (rawIsBefore(order[hi], order[mid], counts, ids)) {
                    val t = order[mid]; order[mid] = order[hi]; order[hi] = t
                }
                val pivot = order[mid]
                var i = lo
                var j = hi
                while (i <= j) {
                    while (rawIsBefore(order[i], pivot, counts, ids)) i++
                    while (rawIsBefore(pivot, order[j], counts, ids)) j--
                    if (i <= j) {
                        val t = order[i]; order[i] = order[j]; order[j] = t
                        i++
                        j--
                    }
                }
                if (j - lo > hi - i) {
                    if (lo < j && top < 64) {
                        stackLo[top] = lo; stackHi[top] = j; top++
                    }
                    lo = i
                } else {
                    if (i < hi && top < 64) {
                        stackLo[top] = i; stackHi[top] = hi; top++
                    }
                    hi = j
                }
            }

            for (i in lo + 1..hi) {
                val key = order[i]
                var j = i - 1
                while (j >= lo && rawIsBefore(key, order[j], counts, ids)) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = key
            }
        }
    }

    fun search(
        corpus: FallbackPreparedCorpus,
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray {
        val n = corpus.size
        if (n <= 0 || limit <= 0 || queryUtf8.isEmpty()) {
            return IntArray(0)
        }
        var trimStart = 0
        var trimEnd = queryUtf8.size - 1
        while (trimStart <= trimEnd && (queryUtf8[trimStart].toInt() and 0xFF) <= 32) {
            trimStart++
        }
        while (trimEnd >= trimStart && (queryUtf8[trimEnd].toInt() and 0xFF) <= 32) {
            trimEnd--
        }
        if (trimStart > trimEnd) {
            return IntArray(0)
        }
        val cleanLen = minOf(trimEnd - trimStart + 1, MAX_QUERY_LEN)
        val qBuf = ByteArray(cleanLen)
        var qMask = 0L
        for (i in 0 until cleanLen) {
            val lowered = ASCII_LOWER_LUT[queryUtf8[trimStart + i].toInt() and 0xFF]
            qBuf[i] = lowered
            qMask = qMask or CHAR_MASK_LUT[lowered.toInt() and 0xFF]
        }
        val q0 = qBuf[0]
        val q1 = if (cleanLen >= 2) qBuf[1] else 0
        val maxResults = minOf(limit, MAX_RESULTS)
        var allowTypoNow = cleanLen >= 4
        var minReqLen = if (allowTypoNow) cleanLen - 1 else cleanLen

        val heapKeys = LongArray(maxResults)
        val heapIds = IntArray(maxResults)
        var heapSize = 0
        var minScore = 0

        val counts = corpus.counts
        val ids = corpus.ids
        val types = corpus.types
        val masks = corpus.nameMasks
        val offsets = corpus.nameOffsets
        val lengths = corpus.nameLengths
        val firstChars = corpus.firstChars
        val secondChars = corpus.secondChars
        val lowerBytes = corpus.lowerNameBytes
        val checkExactType = typeFilter >= OTHER_BUCKET

        for (bucketStep in 0 until BUCKET_COUNT) {
            val bucketId = if (typeFilter >= 0) {
                if (bucketStep > 0) break
                if (typeFilter < OTHER_BUCKET) typeFilter else OTHER_BUCKET
            } else {
                SCAN_ORDER[bucketStep]
            }
            val startIdx = corpus.typeStarts[bucketId]
            val endIdx = corpus.typeEnds[bucketId]
            if (startIdx >= endIdx) continue

            for (i in startIdx until endIdx) {
                val tagCount = counts[i]
                if (minCount > 0 && tagCount < minCount) break
                if (checkExactType && (types[i].toInt() and 0xFF) != typeFilter) continue

                val nameLen = lengths[i]
                if (nameLen < minReqLen) continue

                val missMask = qMask and masks[i].inv()
                val allBitsPresent: Boolean
                if (missMask != 0L) {
                    if (!allowTypoNow || (missMask and (missMask - 1L)) != 0L) continue
                    allBitsPresent = false
                } else {
                    allBitsPresent = true
                }

                val nameOff = offsets[i]
                val score = if (minScore > 7000) {
                    if (!allBitsPresent || nameLen < cleanLen || firstChars[i] != q0 ||
                        (cleanLen >= 2 && secondChars[i] != q1)
                    ) {
                        continue
                    }
                    if (minScore >= 8500 && nameLen != cleanLen) {
                        continue
                    }
                    if (bytesEqual(lowerBytes, nameOff, qBuf, 0, cleanLen)) {
                        if (nameLen == cleanLen) 10000 else 8500 - minOf(nameLen - cleanLen, 400)
                    } else {
                        0
                    }
                } else {
                    scoreCandidate(lowerBytes, nameOff, nameLen, qBuf, cleanLen, allBitsPresent, minScore)
                }

                if (score <= 0) continue
                if (heapSize == maxResults && score < minScore) continue

                val countPart = if (tagCount < 0) 0L else (tagCount.toLong() and 0xFFFFFFFFL)
                val candKey = (score.toLong() shl 32) or countPart
                val tagId = ids[i]

                if (heapSize < maxResults) {
                    heapKeys[heapSize] = candKey
                    heapIds[heapSize] = tagId
                    siftUp(heapKeys, heapIds, heapSize)
                    heapSize++
                    if (heapSize == maxResults) {
                        minScore = (heapKeys[0] ushr 32).toInt()
                        if (minScore > 4200) {
                            allowTypoNow = false
                            minReqLen = cleanLen
                        }
                    }
                } else if (isBetter(candKey, tagId, heapKeys[0], heapIds[0])) {
                    heapKeys[0] = candKey
                    heapIds[0] = tagId
                    siftDown(heapKeys, heapIds, heapSize, 0)
                    minScore = (heapKeys[0] ushr 32).toInt()
                    if (allowTypoNow && minScore > 4200) {
                        allowTypoNow = false
                        minReqLen = cleanLen
                    }
                }
            }
        }

        val out = IntArray(heapSize)
        var remaining = heapSize
        for (pos in heapSize - 1 downTo 0) {
            out[pos] = heapIds[0]
            remaining--
            if (remaining > 0) {
                heapKeys[0] = heapKeys[remaining]
                heapIds[0] = heapIds[remaining]
                siftDown(heapKeys, heapIds, remaining, 0)
            }
        }
        return out
    }

    private fun bytesEqual(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Boolean {
        for (i in 0 until len) {
            if (a[aOff + i] != b[bOff + i]) return false
        }
        return true
    }

    private fun scoreSubstringMatch(name: ByteArray, nameOff: Int, nameLen: Int, q: ByteArray, qLen: Int, minScore: Int): Int {
        if (qLen <= 0 || qLen >= nameLen) return 0
        val first = q[0]
        val last = q[qLen - 1]
        val maxStart = nameLen - qLen
        var firstMidPos = -1
        for (i in 1..maxStart) {
            if (name[nameOff + i] == first && name[nameOff + i + qLen - 1] == last) {
                var matched = true
                for (k in 1 until qLen - 1) {
                    if (name[nameOff + i + k] != q[k]) {
                        matched = false
                        break
                    }
                }
                if (matched) {
                    if (WORD_SEP_LUT[name[nameOff + i - 1].toInt() and 0xFF].toInt() != 0) {
                        val penalty = minOf(i * 10 + (nameLen - qLen), 500)
                        return 7000 - penalty
                    } else if (firstMidPos < 0 && minScore <= 5500) {
                        firstMidPos = i
                    }
                }
            }
        }
        if (firstMidPos > 0) {
            val penalty = minOf(firstMidPos * 10 + (nameLen - qLen), 500)
            return 5500 - penalty
        }
        return 0
    }

    private fun isWithinOneEdit(a: ByteArray, aOff: Int, aLen: Int, b: ByteArray, bOff: Int, bLen: Int): Boolean {
        val diff = aLen - bLen
        if (diff > 1 || diff < -1) return false
        if (aLen >= 2 && bLen >= 2) {
            val a0 = a[aOff]
            val a1 = a[aOff + 1]
            val b0 = b[bOff]
            val b1 = b[bOff + 1]
            if (a0 != b0 && a1 != b1 && a0 != b1 && a1 != b0) return false
        }
        var i = 0
        var j = 0
        var edits = 0
        while (i < aLen && j < bLen) {
            if (a[aOff + i] == b[bOff + j]) {
                i++
                j++
            } else {
                edits++
                if (edits > 1) return false
                if (aLen == bLen && i + 1 < aLen && a[aOff + i + 1] == b[bOff + j] && a[aOff + i] == b[bOff + j + 1]) {
                    i += 2
                    j += 2
                } else if (aLen > bLen) {
                    i++
                } else if (bLen > aLen) {
                    j++
                } else {
                    i++
                    j++
                }
            }
        }
        if (i < aLen || j < bLen) edits++
        return edits <= 1
    }

    private fun matchSubsequenceScore(name: ByteArray, nameOff: Int, nameLen: Int, q: ByteArray, qLen: Int): Int {
        if (qLen < 2 || qLen > nameLen) return 0
        var qi = 0
        var curQ = q[0]
        var firstPos = -1
        var prevPos = -2
        var consecutive = 0
        var wordStarts = 0
        var gaps = 0
        for (ni in 0 until nameLen) {
            if (name[nameOff + ni] == curQ) {
                if (firstPos < 0) {
                    firstPos = ni
                } else if (ni == prevPos + 1) {
                    consecutive++
                } else {
                    gaps += ni - prevPos - 1
                }
                if (ni == 0 || WORD_SEP_LUT[name[nameOff + ni - 1].toInt() and 0xFF].toInt() != 0) {
                    wordStarts++
                }
                prevPos = ni
                qi++
                if (qi == qLen) break
                curQ = q[qi]
            }
        }
        if (qi < qLen) return 0
        var score = if (wordStarts == qLen) 4700 else 3200
        score += consecutive * 80
        score += wordStarts * 90
        score -= firstPos * 12
        score -= gaps * 18
        return score.coerceIn(1800, 4950)
    }

    private fun matchOneEditWordOrPrefix(
        name: ByteArray,
        nameOff: Int,
        nameLen: Int,
        q: ByteArray,
        qLen: Int,
        allBitsPresent: Boolean
    ): Int {
        if (qLen < 4 || nameLen < qLen - 1) return 0
        if (abs(nameLen - qLen) <= 1 && (allBitsPresent || nameLen <= qLen)) {
            if (isWithinOneEdit(name, nameOff, nameLen, q, 0, qLen)) {
                return 4200
            }
        }
        if (nameLen > qLen) {
            if (isWithinOneEdit(name, nameOff, qLen, q, 0, qLen)) {
                return 3750
            }
            if (qLen >= 5 && isWithinOneEdit(name, nameOff, qLen - 1, q, 0, qLen)) {
                return 3700
            }
            if (allBitsPresent && qLen + 1 <= nameLen && isWithinOneEdit(name, nameOff, qLen + 1, q, 0, qLen)) {
                return 3650
            }
        } else if (qLen >= 5 && nameLen == qLen) {
            if (isWithinOneEdit(name, nameOff, qLen - 1, q, 0, qLen)) {
                return 3700
            }
        }
        var wordStart = 0
        var i = 0
        while (i <= nameLen) {
            if (i == nameLen || WORD_SEP_LUT[name[nameOff + i].toInt() and 0xFF].toInt() != 0) {
                val wordLen = i - wordStart
                if (wordLen >= 3 && abs(wordLen - qLen) <= 1 && (allBitsPresent || wordLen <= qLen)) {
                    if (isWithinOneEdit(name, nameOff + wordStart, wordLen, q, 0, qLen)) {
                        return 3600
                    }
                }
                wordStart = i + 1
            }
            i++
        }
        return 0
    }

    private fun scoreCandidate(
        name: ByteArray,
        nameOff: Int,
        nameLen: Int,
        q: ByteArray,
        qLen: Int,
        allBitsPresent: Boolean,
        minScore: Int
    ): Int {
        if (allBitsPresent) {
            if (nameLen >= qLen) {
                if (name[nameOff] == q[0] && bytesEqual(name, nameOff, q, 0, qLen)) {
                    return if (nameLen == qLen) 10000 else 8500 - minOf(nameLen - qLen, 400)
                }
                if (minScore <= 7000) {
                    val subScore = scoreSubstringMatch(name, nameOff, nameLen, q, qLen, minScore)
                    if (subScore > 0) return subScore
                }
            }
            if (minScore > 4950) return 0
            val typoScore = if (minScore <= 4200) {
                matchOneEditWordOrPrefix(name, nameOff, nameLen, q, qLen, true)
            } else {
                0
            }
            val subseqScore = matchSubsequenceScore(name, nameOff, nameLen, q, qLen)
            return maxOf(typoScore, subseqScore)
        }
        if (minScore > 4200) return 0
        return matchOneEditWordOrPrefix(name, nameOff, nameLen, q, qLen, false)
    }

    private fun isBetter(keyA: Long, idA: Int, keyB: Long, idB: Int): Boolean {
        if (keyA != keyB) return keyA > keyB
        return idA < idB
    }

    private fun siftUp(keys: LongArray, ids: IntArray, startIdx: Int) {
        var idx = startIdx
        val candKey = keys[idx]
        val candId = ids[idx]
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (isBetter(keys[parent], ids[parent], candKey, candId)) {
                keys[idx] = keys[parent]
                ids[idx] = ids[parent]
                idx = parent
            } else {
                break
            }
        }
        keys[idx] = candKey
        ids[idx] = candId
    }

    private fun siftDown(keys: LongArray, ids: IntArray, size: Int, startIdx: Int) {
        var idx = startIdx
        val candKey = keys[idx]
        val candId = ids[idx]
        while (true) {
            val left = (idx shl 1) + 1
            if (left >= size) break
            val right = left + 1
            var worst = left
            if (right < size && isBetter(keys[left], ids[left], keys[right], ids[right])) {
                worst = right
            }
            if (isBetter(candKey, candId, keys[worst], ids[worst])) {
                keys[idx] = keys[worst]
                ids[idx] = ids[worst]
                idx = worst
            } else {
                break
            }
        }
        keys[idx] = candKey
        ids[idx] = candId
    }
}
