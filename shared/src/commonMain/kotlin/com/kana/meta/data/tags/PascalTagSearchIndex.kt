package com.kana.meta.data.tags

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Buffer
import kotlin.concurrent.Volatile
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
            val out = Buffer()
            var currentOffset = 0
            for (i in 0 until n) {
                val t = tags[i]
                ids[i] = t.id
                types[i] = t.type.id.toByte()
                counts[i] = t.count
                offsets[i] = currentOffset
                val raw = t.name.encodeToByteArray()
                out.write(raw)
                currentOffset += raw.size
            }
            offsets[n] = currentOffset
            return CompactTagCorpus(
                ids = ids,
                types = types,
                counts = counts,
                nameOffsets = offsets,
                nameBytes = out.readByteArray()
            )
        }
    }
}

class PascalTagSearchIndex(
    private val loadCorpus: suspend () -> CompactTagCorpus,
    private val hydrateTagsByIds: suspend (List<Int>) -> Map<Int, Tag>,
    private val isNativeAvailable: () -> Boolean = { PascalEngine.isAvailable }
) {
    private val loadMutex = Mutex()
    private val stateLock = PlatformLock()

    @Volatile
    private var generation: Int = 0

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var indexedCountValue: Int = 0

    @Volatile
    private var fallbackCorpus: FallbackPreparedCorpus? = null

    val indexedCount: Int get() = indexedCountValue

    fun invalidate() {
        stateLock.withLock {
            generation += 1
            loaded = false
        }
    }

    suspend fun ensureLoaded(): Int {
        if (loaded) {
            return indexedCountValue
        }
        return loadMutex.withLock {
            var resultCount = indexedCountValue
            while (!loaded) {
                val startGen = stateLock.withLock { generation }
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
                val committed = stateLock.withLock {
                    if (generation == startGen) {
                        indexedCountValue = loadedCount
                        loaded = true
                        true
                    } else {
                        false
                    }
                }
                if (committed) {
                    resultCount = loadedCount
                }
            }
            resultCount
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
        val queryUtf8 = trimmed.encodeToByteArray()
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
    val nameLens: IntArray,
    val lowerNameBytes: ByteArray,
    val nameMasks: LongArray,
    val typeBucketStarts: IntArray,
    val typeBucketEnds: IntArray
) {
    val size: Int get() = ids.size
}

internal object TagFuzzyScorer {
    private const val MAX_RESULTS = 512
    private const val MAX_QUERY_LEN = 128
    private const val NUM_TYPE_BUCKETS = 8
    private const val MAX_QUERY_TOKENS = 3
    private const val STRONG_COLLISION_SCORE = 8100

    private val ASCII_LOWER_LUT = ByteArray(256) { i ->
        if (i in 65..90) (i + 32).toByte() else i.toByte()
    }

    private val WORD_SEP_LUT = BooleanArray(256) { i ->
        i == 32 || i == 45 || i == 95 || i == 47 || i == 40 || i == 46
    }

    private val CHAR_MASK64_LUT = LongArray(256) { v ->
        when {
            v in 65..90 -> 1L shl (v - 65)
            v in 97..122 -> 1L shl (v - 97)
            v in 48..57 -> 1L shl (26 + (v - 48))
            v <= 32 || WORD_SEP_LUT[v] -> 0L
            else -> 1L shl (36 + (v % 28))
        }
    }

    fun prepare(corpus: CompactTagCorpus): FallbackPreparedCorpus {
        val n = corpus.size
        if (n <= 0) {
            return FallbackPreparedCorpus(
                ids = IntArray(0),
                types = ByteArray(0),
                counts = IntArray(0),
                nameOffsets = IntArray(1),
                nameLens = IntArray(0),
                lowerNameBytes = ByteArray(0),
                nameMasks = LongArray(0),
                typeBucketStarts = IntArray(NUM_TYPE_BUCKETS),
                typeBucketEnds = IntArray(NUM_TYPE_BUCKETS)
            )
        }

        val order = IntArray(n) { it }
        val sortedIndices = order.sortedWith(
            compareBy<Int> { clampBucket(corpus.types[it]) }
                .thenByDescending { corpus.counts[it] }
                .thenBy { corpus.ids[it] }
        )

        val ids = IntArray(n)
        val types = ByteArray(n)
        val counts = IntArray(n)
        val offsets = IntArray(n + 1)
        val lens = IntArray(n)
        val lower = ByteArray(corpus.nameBytes.size)
        val masks = LongArray(n)
        val bucketStarts = IntArray(NUM_TYPE_BUCKETS) { -1 }
        val bucketEnds = IntArray(NUM_TYPE_BUCKETS) { 0 }

        var cursor = 0
        for (dst in 0 until n) {
            val src = sortedIndices[dst]
            val tVal = clampBucket(corpus.types[src])
            if (bucketStarts[tVal] < 0) bucketStarts[tVal] = dst
            bucketEnds[tVal] = dst + 1

            ids[dst] = corpus.ids[src]
            types[dst] = corpus.types[src]
            counts[dst] = corpus.counts[src]
            offsets[dst] = cursor

            val srcStart = corpus.nameOffsets[src]
            val srcEnd = corpus.nameOffsets[src + 1]
            val len = (srcEnd - srcStart).coerceAtLeast(0)
            if (srcStart >= 0 && srcEnd <= corpus.nameBytes.size && cursor + len <= lower.size) {
                var mask = 0L
                for (k in 0 until len) {
                    val lb = ASCII_LOWER_LUT[corpus.nameBytes[srcStart + k].toInt() and 0xFF]
                    lower[cursor + k] = lb
                    mask = mask or CHAR_MASK64_LUT[lb.toInt() and 0xFF]
                }
                lens[dst] = len
                masks[dst] = mask
                cursor += len
            }
        }
        offsets[n] = cursor
        for (b in 0 until NUM_TYPE_BUCKETS) {
            if (bucketStarts[b] < 0) {
                bucketStarts[b] = 0
                bucketEnds[b] = 0
            }
        }

        return FallbackPreparedCorpus(
            ids = ids,
            types = types,
            counts = counts,
            nameOffsets = offsets,
            nameLens = lens,
            lowerNameBytes = lower.copyOf(cursor),
            nameMasks = masks,
            typeBucketStarts = bucketStarts,
            typeBucketEnds = bucketEnds
        )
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
        for (i in 0 until cleanLen) {
            qBuf[i] = ASCII_LOWER_LUT[queryUtf8[trimStart + i].toInt() and 0xFF]
        }
        val maxResults = minOf(limit, MAX_RESULTS)
        val qMask = computeBitmask64(qBuf, cleanLen)
        val allowTypo = cleanLen >= 4
        val tokOff = IntArray(MAX_QUERY_TOKENS)
        val tokLen = IntArray(MAX_QUERY_TOKENS)
        val tokenCount = splitTokens(qBuf, cleanLen, tokOff, tokLen)

        val heapKeys = LongArray(maxResults)
        val heapIds = IntArray(maxResults)
        val heapTypes = ByteArray(maxResults)
        var heapSize = 0
        var minHeapScore = 0
        val useCrossTypeDiversity = typeFilter < 0 && maxResults >= 2
        val bestCrossPresent = BooleanArray(NUM_TYPE_BUCKETS)
        val bestCrossKeys = LongArray(NUM_TYPE_BUCKETS)
        val bestCrossIds = IntArray(NUM_TYPE_BUCKETS)

        if (typeFilter >= NUM_TYPE_BUCKETS) return IntArray(0)
        val startBucket = if (typeFilter in 0 until NUM_TYPE_BUCKETS) typeFilter else 0
        val endBucket = if (typeFilter in 0 until NUM_TYPE_BUCKETS) typeFilter + 1 else NUM_TYPE_BUCKETS

        val ids = corpus.ids
        val types = corpus.types
        val counts = corpus.counts
        val offsets = corpus.nameOffsets
        val lens = corpus.nameLens
        val nameBytes = corpus.lowerNameBytes
        val masks = corpus.nameMasks

        for (b in startBucket until endBucket) {
            val rangeStart = corpus.typeBucketStarts[b]
            val rangeEnd = corpus.typeBucketEnds[b]
            for (i in rangeStart until rangeEnd) {
                val tagCount = counts[i]
                if (minCount > 0 && tagCount < minCount) {
                    break
                }
                val missMask = qMask and masks[i].inv()
                val allBitsPresent: Boolean
                if (missMask != 0L) {
                    if (!allowTypo || minHeapScore > 4200 || (missMask and (missMask - 1L)) != 0L) {
                        continue
                    }
                    allBitsPresent = false
                } else {
                    allBitsPresent = true
                }

                val nameLen = lens[i]
                if (nameLen <= 0) continue
                val start = offsets[i]

                val score = if (allBitsPresent) {
                    if (nameLen == cleanLen && bytesEqual(nameBytes, start, qBuf, 0, cleanLen)) {
                        10000
                    } else if (nameLen > cleanLen && bytesEqual(nameBytes, start, qBuf, 0, cleanLen)) {
                        8500 - minOf(nameLen - cleanLen, 400)
                    } else if (minHeapScore <= 7000) {
                        scoreCandidateSlow(
                            name = nameBytes,
                            nameOff = start,
                            nameLen = nameLen,
                            q = qBuf,
                            qLen = cleanLen,
                            allBitsPresent = true,
                            minScoreFloor = minHeapScore,
                            tokenCount = tokenCount,
                            tokOff = tokOff,
                            tokLen = tokLen
                        )
                    } else {
                        0
                    }
                } else {
                    scoreCandidateSlow(
                        name = nameBytes,
                        nameOff = start,
                        nameLen = nameLen,
                        q = qBuf,
                        qLen = cleanLen,
                        allBitsPresent = false,
                        minScoreFloor = minHeapScore,
                        tokenCount = tokenCount,
                        tokOff = tokOff,
                        tokLen = tokLen
                    )
                }
                if (score <= 0) continue

                val tagId = ids[i]
                val tagType = types[i]
                val candKey = packHeapKey(score, tagCount)

                if (useCrossTypeDiversity && score >= STRONG_COLLISION_SCORE) {
                    if (!bestCrossPresent[b] || keyIsBetter(candKey, tagId, bestCrossKeys[b], bestCrossIds[b])) {
                        bestCrossPresent[b] = true
                        bestCrossKeys[b] = candKey
                        bestCrossIds[b] = tagId
                    }
                }

                if (heapSize < maxResults) {
                    heapKeys[heapSize] = candKey
                    heapIds[heapSize] = tagId
                    heapTypes[heapSize] = tagType
                    siftUp(heapKeys, heapIds, heapTypes, heapSize)
                    heapSize++
                    if (heapSize == maxResults) {
                        minHeapScore = (heapKeys[0] ushr 32).toInt()
                    }
                } else if (keyIsBetter(candKey, tagId, heapKeys[0], heapIds[0])) {
                    heapKeys[0] = candKey
                    heapIds[0] = tagId
                    heapTypes[0] = tagType
                    siftDown(heapKeys, heapIds, heapTypes, heapSize, 0)
                    minHeapScore = (heapKeys[0] ushr 32).toInt()
                }
            }
        }

        if (useCrossTypeDiversity && heapSize == maxResults) {
            val typeCounts = IntArray(NUM_TYPE_BUCKETS)
            for (j in 0 until heapSize) {
                typeCounts[clampBucket(heapTypes[j])]++
            }
            for (b in 0 until NUM_TYPE_BUCKETS) {
                if (!bestCrossPresent[b]) continue
                var alreadyInHeap = false
                for (j in 0 until heapSize) {
                    if (heapIds[j] == bestCrossIds[b]) {
                        alreadyInHeap = true
                        break
                    }
                }
                if (alreadyInHeap) continue

                var replaceIdx = -1
                for (j in 0 until heapSize) {
                    val existingBucket = clampBucket(heapTypes[j])
                    if (typeCounts[existingBucket] > 1) {
                        if (replaceIdx < 0 || keyIsBetter(heapKeys[replaceIdx], heapIds[replaceIdx], heapKeys[j], heapIds[j])) {
                            replaceIdx = j
                        }
                    }
                }
                if (replaceIdx >= 0) {
                    typeCounts[clampBucket(heapTypes[replaceIdx])]--
                    typeCounts[b]++
                    heapKeys[replaceIdx] = bestCrossKeys[b]
                    heapIds[replaceIdx] = bestCrossIds[b]
                    heapTypes[replaceIdx] = b.toByte()
                }
            }
            for (j in (heapSize / 2) - 1 downTo 0) {
                siftDown(heapKeys, heapIds, heapTypes, heapSize, j)
            }
        }

        val outIds = IntArray(heapSize)
        var remaining = heapSize
        for (pos in heapSize - 1 downTo 0) {
            outIds[pos] = heapIds[0]
            remaining--
            if (remaining > 0) {
                heapKeys[0] = heapKeys[remaining]
                heapIds[0] = heapIds[remaining]
                heapTypes[0] = heapTypes[remaining]
                siftDown(heapKeys, heapIds, heapTypes, remaining, 0)
            }
        }
        return outIds
    }

    private fun clampBucket(rawType: Byte): Int {
        val v = rawType.toInt() and 0xFF
        return if (v < NUM_TYPE_BUCKETS) v else NUM_TYPE_BUCKETS - 1
    }

    private fun splitTokens(q: ByteArray, qLen: Int, tokOff: IntArray, tokLen: IntArray): Int {
        var count = 0
        var start = 0
        var i = 0
        while (i <= qLen) {
            if (i == qLen || WORD_SEP_LUT[q[i].toInt() and 0xFF]) {
                if (i > start) {
                    if (count < MAX_QUERY_TOKENS) {
                        tokOff[count] = start
                        tokLen[count] = i - start
                        count++
                    } else {
                        return 0
                    }
                }
                start = i + 1
            }
            i++
        }
        return count
    }

    private fun computeBitmask64(buf: ByteArray, len: Int): Long {
        var mask = 0L
        for (i in 0 until len) {
            mask = mask or CHAR_MASK64_LUT[buf[i].toInt() and 0xFF]
        }
        return mask
    }

    private fun bytesEqual(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Boolean {
        for (i in 0 until len) {
            if (a[aOff + i] != b[bOff + i]) return false
        }
        return true
    }

    private fun findSubstringPos(
        name: ByteArray,
        nameOff: Int,
        nameLen: Int,
        q: ByteArray,
        qOff: Int,
        qLen: Int
    ): Int {
        if (qLen <= 0 || qLen > nameLen) return -1
        val first = q[qOff]
        val maxStart = nameLen - qLen
        var firstMidWord = -1
        for (i in 0..maxStart) {
            if (name[nameOff + i] == first && bytesEqual(name, nameOff + i, q, qOff, qLen)) {
                if (i == 0 || WORD_SEP_LUT[name[nameOff + i - 1].toInt() and 0xFF]) {
                    return i
                }
                if (firstMidWord < 0) {
                    firstMidWord = i
                }
            }
        }
        return firstMidWord
    }

    private fun isWithinOneEdit(a: ByteArray, aOff: Int, aLen: Int, b: ByteArray, bOff: Int, bLen: Int): Boolean {
        val diff = aLen - bLen
        if (diff > 1 || diff < -1) return false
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

    private fun matchMultiTokenScore(
        name: ByteArray,
        nameOff: Int,
        nameLen: Int,
        q: ByteArray,
        qLen: Int,
        tokenCount: Int,
        tokOff: IntArray,
        tokLen: IntArray
    ): Int {
        if (tokenCount < 2) return 0
        var wordBoundaryHits = 0
        var totalPos = 0
        for (t in 0 until tokenCount) {
            val pos = findSubstringPos(name, nameOff, nameLen, q, tokOff[t], tokLen[t])
            if (pos < 0) return 0
            totalPos += pos
            if (pos == 0 || WORD_SEP_LUT[name[nameOff + pos - 1].toInt() and 0xFF]) {
                wordBoundaryHits++
            }
        }
        val base = if (wordBoundaryHits == tokenCount) 6400 else 5100
        val penalty = minOf(totalPos * 4 + abs(nameLen - qLen) * 2, 400)
        return (base - penalty).coerceAtLeast(4500)
    }

    private fun matchSubsequenceScore(name: ByteArray, nameOff: Int, nameLen: Int, q: ByteArray, qLen: Int): Int {
        if (qLen < 2 || qLen > nameLen) return 0
        var qi = 0
        var firstPos = -1
        var prevPos = -2
        var consecutive = 0
        var wordStarts = 0
        var gaps = 0
        for (ni in 0 until nameLen) {
            if (name[nameOff + ni] == q[qi]) {
                if (firstPos < 0) {
                    firstPos = ni
                } else if (ni == prevPos + 1) {
                    consecutive++
                } else {
                    gaps += ni - prevPos - 1
                }
                if (ni == 0 || WORD_SEP_LUT[name[nameOff + ni - 1].toInt() and 0xFF]) {
                    wordStarts++
                }
                prevPos = ni
                qi++
                if (qi == qLen) break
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

    private fun matchOneEditWordOrPrefix(name: ByteArray, nameOff: Int, nameLen: Int, q: ByteArray, qLen: Int): Int {
        if (qLen < 4) return 0
        if (isWithinOneEdit(name, nameOff, nameLen, q, 0, qLen)) {
            return 4200
        }
        if (nameLen > qLen) {
            if (isWithinOneEdit(name, nameOff, qLen, q, 0, qLen)) {
                return 3750
            }
            if (qLen + 1 <= nameLen && isWithinOneEdit(name, nameOff, qLen + 1, q, 0, qLen)) {
                return 3650
            }
        }
        if (qLen >= 5 && nameLen >= qLen - 1) {
            if (isWithinOneEdit(name, nameOff, qLen - 1, q, 0, qLen)) {
                return 3620
            }
        }
        var wordStart = 0
        var i = 0
        while (i <= nameLen) {
            if (i == nameLen || WORD_SEP_LUT[name[nameOff + i].toInt() and 0xFF]) {
                val wordLen = i - wordStart
                if (wordLen >= 3 && abs(wordLen - qLen) <= 1) {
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

    private fun scoreCandidateSlow(
        name: ByteArray,
        nameOff: Int,
        nameLen: Int,
        q: ByteArray,
        qLen: Int,
        allBitsPresent: Boolean,
        minScoreFloor: Int,
        tokenCount: Int,
        tokOff: IntArray,
        tokLen: IntArray
    ): Int {
        if (allBitsPresent) {
            if (minScoreFloor <= 7000) {
                val subPos = findSubstringPos(name, nameOff, nameLen, q, 0, qLen)
                if (subPos > 0) {
                    val penalty = minOf(subPos * 10 + (nameLen - qLen), 500)
                    return if (WORD_SEP_LUT[name[nameOff + subPos - 1].toInt() and 0xFF]) {
                        7000 - penalty
                    } else {
                        5500 - penalty
                    }
                }
            }
            if (tokenCount >= 2 && minScoreFloor <= 6400) {
                val multiScore = matchMultiTokenScore(name, nameOff, nameLen, q, qLen, tokenCount, tokOff, tokLen)
                if (multiScore > 0) return multiScore
            }
            if (minScoreFloor > 4950) return 0
            val typoScore = if (minScoreFloor <= 4200) {
                matchOneEditWordOrPrefix(name, nameOff, nameLen, q, qLen)
            } else {
                0
            }
            val subseqScore = matchSubsequenceScore(name, nameOff, nameLen, q, qLen)
            return maxOf(typoScore, subseqScore)
        }
        if (minScoreFloor > 4200) return 0
        return matchOneEditWordOrPrefix(name, nameOff, nameLen, q, qLen)
    }

    private fun packHeapKey(score: Int, count: Int): Long {
        val safeCount = count.coerceAtLeast(0).toLong() and 0xFFFFFFFFL
        return (score.toLong() shl 32) or safeCount
    }

    private fun keyIsBetter(keyA: Long, idA: Int, keyB: Long, idB: Int): Boolean {
        if (keyA != keyB) return keyA > keyB
        return idA < idB
    }

    private fun siftUp(keys: LongArray, ids: IntArray, types: ByteArray, startIdx: Int) {
        var idx = startIdx
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (keyIsBetter(keys[parent], ids[parent], keys[idx], ids[idx])) {
                swap(keys, ids, types, parent, idx)
                idx = parent
            } else {
                break
            }
        }
    }

    private fun siftDown(keys: LongArray, ids: IntArray, types: ByteArray, size: Int, startIdx: Int) {
        var idx = startIdx
        while (true) {
            val left = (idx shl 1) + 1
            if (left >= size) break
            val right = left + 1
            var worst = left
            if (right < size && keyIsBetter(keys[left], ids[left], keys[right], ids[right])) {
                worst = right
            }
            if (keyIsBetter(keys[idx], ids[idx], keys[worst], ids[worst])) {
                swap(keys, ids, types, idx, worst)
                idx = worst
            } else {
                break
            }
        }
    }

    private fun swap(keys: LongArray, ids: IntArray, types: ByteArray, i: Int, j: Int) {
        val tk = keys[i]; keys[i] = keys[j]; keys[j] = tk
        val ti = ids[i]; ids[i] = ids[j]; ids[j] = ti
        val tt = types[i]; types[i] = types[j]; types[j] = tt
    }
}
