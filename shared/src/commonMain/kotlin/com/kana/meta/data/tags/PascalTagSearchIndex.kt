package com.kana.meta.data.tags

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.nativebridge.PascalEngine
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

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var indexedCountValue: Int = 0

    @Volatile
    private var fallbackCorpus: FallbackPreparedCorpus? = null

    val indexedCount: Int get() = indexedCountValue

    fun invalidate() {
        loaded = false
    }

    suspend fun ensureLoaded(): Int {
        if (loaded) {
            return indexedCountValue
        }
        return loadMutex.withLock {
            if (loaded) {
                return@withLock indexedCountValue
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
            indexedCountValue = loadedCount
            loaded = true
            loadedCount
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
    val lowerNameBytes: ByteArray,
    val nameMasks: IntArray,
    val typeBucketStarts: IntArray,
    val typeBucketEnds: IntArray
) {
    val size: Int get() = ids.size
}

internal object TagFuzzyScorer {
    private const val MAX_RESULTS = 512
    private const val MAX_QUERY_LEN = 128
    private const val NUM_TYPE_BUCKETS = 8

    fun prepare(corpus: CompactTagCorpus): FallbackPreparedCorpus {
        val n = corpus.size
        if (n <= 0) {
            return FallbackPreparedCorpus(
                ids = IntArray(0),
                types = ByteArray(0),
                counts = IntArray(0),
                nameOffsets = IntArray(1),
                lowerNameBytes = ByteArray(0),
                nameMasks = IntArray(0),
                typeBucketStarts = IntArray(NUM_TYPE_BUCKETS),
                typeBucketEnds = IntArray(NUM_TYPE_BUCKETS)
            )
        }

        val order = IntArray(n) { it }
        val sortedIndices = order.sortedWith(
            compareBy<Int> { (corpus.types[it].toInt() and 0xFF).coerceIn(0, NUM_TYPE_BUCKETS - 1) }
                .thenByDescending { corpus.counts[it] }
                .thenBy { corpus.ids[it] }
        )

        val ids = IntArray(n)
        val types = ByteArray(n)
        val counts = IntArray(n)
        val offsets = IntArray(n + 1)
        val lower = ByteArray(corpus.nameBytes.size)
        val masks = IntArray(n)
        val bucketStarts = IntArray(NUM_TYPE_BUCKETS) { -1 }
        val bucketEnds = IntArray(NUM_TYPE_BUCKETS) { 0 }

        var cursor = 0
        for (dst in 0 until n) {
            val src = sortedIndices[dst]
            val tVal = (corpus.types[src].toInt() and 0xFF).coerceIn(0, NUM_TYPE_BUCKETS - 1)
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
                var mask = 0
                for (k in 0 until len) {
                    val lb = asciiLower(corpus.nameBytes[srcStart + k])
                    lower[cursor + k] = lb
                    mask = mask or charMaskBit(lb)
                }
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
            qBuf[i] = asciiLower(queryUtf8[trimStart + i])
        }
        val maxResults = minOf(limit, MAX_RESULTS)
        val qMask = computeBitmask(qBuf, 0, cleanLen)
        val allowTypo = cleanLen >= 4
        val tokens = splitTokens(qBuf, cleanLen)

        val heapScores = IntArray(maxResults)
        val heapCounts = IntArray(maxResults)
        val heapIds = IntArray(maxResults)
        val heapTypes = ByteArray(maxResults)
        var heapSize = 0

        val startBucket = if (typeFilter in 0 until NUM_TYPE_BUCKETS) typeFilter else 0
        val endBucket = if (typeFilter in 0 until NUM_TYPE_BUCKETS) typeFilter + 1 else NUM_TYPE_BUCKETS

        for (b in startBucket until endBucket) {
            val rangeStart = corpus.typeBucketStarts[b]
            val rangeEnd = corpus.typeBucketEnds[b]
            for (i in rangeStart until rangeEnd) {
                val tagCount = corpus.counts[i]
                if (minCount > 0 && tagCount < minCount) {
                    break
                }
                val missMask = qMask and corpus.nameMasks[i].inv()
                val allBitsPresent: Boolean
                if (missMask != 0) {
                    if (!allowTypo || (missMask and (missMask - 1)) != 0) {
                        continue
                    }
                    allBitsPresent = false
                } else {
                    allBitsPresent = true
                }

                val start = corpus.nameOffsets[i]
                val end = corpus.nameOffsets[i + 1]
                val nameLen = end - start
                if (nameLen <= 0 || start < 0 || end > corpus.lowerNameBytes.size) {
                    continue
                }
                val score = scoreCandidate(
                    name = corpus.lowerNameBytes,
                    nameOff = start,
                    nameLen = nameLen,
                    q = qBuf,
                    qLen = cleanLen,
                    tokens = tokens,
                    allBitsPresent = allBitsPresent
                )
                if (score <= 0) {
                    continue
                }
                val tagId = corpus.ids[i]
                val tagType = corpus.types[i]
                if (heapSize < maxResults) {
                    heapScores[heapSize] = score
                    heapCounts[heapSize] = tagCount
                    heapIds[heapSize] = tagId
                    heapTypes[heapSize] = tagType
                    siftUp(heapScores, heapCounts, heapIds, heapTypes, heapSize)
                    heapSize++
                } else if (isBetter(score, tagCount, tagId, heapScores[0], heapCounts[0], heapIds[0])) {
                    heapScores[0] = score
                    heapCounts[0] = tagCount
                    heapIds[0] = tagId
                    heapTypes[0] = tagType
                    siftDown(heapScores, heapCounts, heapIds, heapTypes, heapSize, 0)
                }
            }
        }

        val outIds = IntArray(heapSize)
        var remaining = heapSize
        for (pos in heapSize - 1 downTo 0) {
            outIds[pos] = heapIds[0]
            remaining--
            if (remaining > 0) {
                heapScores[0] = heapScores[remaining]
                heapCounts[0] = heapCounts[remaining]
                heapIds[0] = heapIds[remaining]
                heapTypes[0] = heapTypes[remaining]
                siftDown(heapScores, heapCounts, heapIds, heapTypes, remaining, 0)
            }
        }
        return outIds
    }

    private fun splitTokens(q: ByteArray, qLen: Int): List<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>(4)
        var start = 0
        var i = 0
        while (i <= qLen) {
            if (i == qLen || isWordSep(q[i])) {
                if (i > start) {
                    result.add(start to (i - start))
                }
                start = i + 1
            }
            i++
        }
        return result
    }

    private fun asciiLower(b: Byte): Byte {
        val v = b.toInt() and 0xFF
        return if (v in 65..90) (v + 32).toByte() else b
    }

    private fun charMaskBit(b: Byte): Int {
        val v = b.toInt() and 0xFF
        return when (v) {
            in 97..122 -> 1 shl (v - 97)
            in 48..57 -> 1 shl 26
            else -> 0
        }
    }

    private fun isWordSep(b: Byte): Boolean {
        val v = b.toInt() and 0xFF
        return v == 32 || v == 45 || v == 95 || v == 47 || v == 40 || v == 46
    }

    private fun computeBitmask(buf: ByteArray, offset: Int, len: Int): Int {
        var mask = 0
        for (i in 0 until len) {
            mask = mask or charMaskBit(buf[offset + i])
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
        for (i in 0..maxStart) {
            if (name[nameOff + i] == first && bytesEqual(name, nameOff + i, q, qOff, qLen)) {
                return i
            }
        }
        return -1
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
                if (i + 1 < aLen && j + 1 < bLen && a[aOff + i + 1] == b[bOff + j] && a[aOff + i] == b[bOff + j + 1]) {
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
        tokens: List<Pair<Int, Int>>
    ): Int {
        if (tokens.size < 2) return 0
        var wordBoundaryHits = 0
        var totalPos = 0
        for ((tOff, tLen) in tokens) {
            val pos = findSubstringPos(name, nameOff, nameLen, q, tOff, tLen)
            if (pos < 0) return 0
            totalPos += pos
            if (pos == 0 || isWordSep(name[nameOff + pos - 1])) {
                wordBoundaryHits++
            }
        }
        val base = if (wordBoundaryHits == tokens.size) 6400 else 5100
        val penalty = minOf(totalPos * 4 + abs(nameLen - q.size) * 2, 400)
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
                if (ni == 0 || isWordSep(name[nameOff + ni - 1])) {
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
        var wordStart = 0
        var i = 0
        while (i <= nameLen) {
            if (i == nameLen || isWordSep(name[nameOff + i])) {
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

    private fun scoreCandidate(
        name: ByteArray,
        nameOff: Int,
        nameLen: Int,
        q: ByteArray,
        qLen: Int,
        tokens: List<Pair<Int, Int>>,
        allBitsPresent: Boolean
    ): Int {
        if (nameLen <= 0 || qLen <= 0) return 0
        if (allBitsPresent) {
            if (nameLen == qLen && bytesEqual(name, nameOff, q, 0, qLen)) {
                return 10000
            }
            if (nameLen > qLen && bytesEqual(name, nameOff, q, 0, qLen)) {
                val penalty = minOf(nameLen - qLen, 400)
                return 8500 - penalty
            }
            val subPos = findSubstringPos(name, nameOff, nameLen, q, 0, qLen)
            if (subPos > 0) {
                val penalty = minOf(subPos * 10 + (nameLen - qLen), 500)
                return if (isWordSep(name[nameOff + subPos - 1])) 7000 - penalty else 5500 - penalty
            }
            val multiTokenScore = matchMultiTokenScore(name, nameOff, nameLen, q, tokens)
            if (multiTokenScore > 0) {
                return multiTokenScore
            }
            val typoScore = matchOneEditWordOrPrefix(name, nameOff, nameLen, q, qLen)
            val subseqScore = matchSubsequenceScore(name, nameOff, nameLen, q, qLen)
            return maxOf(typoScore, subseqScore)
        }
        return matchOneEditWordOrPrefix(name, nameOff, nameLen, q, qLen)
    }

    private fun isBetter(
        scoreA: Int,
        countA: Int,
        idA: Int,
        scoreB: Int,
        countB: Int,
        idB: Int
    ): Boolean {
        if (scoreA != scoreB) return scoreA > scoreB
        if (countA != countB) return countA > countB
        return idA < idB
    }

    private fun siftUp(
        scores: IntArray,
        counts: IntArray,
        ids: IntArray,
        types: ByteArray,
        startIdx: Int
    ) {
        var idx = startIdx
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (isBetter(scores[parent], counts[parent], ids[parent], scores[idx], counts[idx], ids[idx])) {
                swap(scores, counts, ids, types, parent, idx)
                idx = parent
            } else {
                break
            }
        }
    }

    private fun siftDown(
        scores: IntArray,
        counts: IntArray,
        ids: IntArray,
        types: ByteArray,
        size: Int,
        startIdx: Int
    ) {
        var idx = startIdx
        while (true) {
            val left = (idx shl 1) + 1
            if (left >= size) break
            val right = left + 1
            var worst = left
            if (right < size && isBetter(scores[left], counts[left], ids[left], scores[right], counts[right], ids[right])) {
                worst = right
            }
            if (isBetter(scores[idx], counts[idx], ids[idx], scores[worst], counts[worst], ids[worst])) {
                swap(scores, counts, ids, types, idx, worst)
                idx = worst
            } else {
                break
            }
        }
    }

    private fun swap(
        scores: IntArray,
        counts: IntArray,
        ids: IntArray,
        types: ByteArray,
        i: Int,
        j: Int
    ) {
        val ts = scores[i]
        scores[i] = scores[j]
        scores[j] = ts
        val tc = counts[i]
        counts[i] = counts[j]
        counts[j] = tc
        val ti = ids[i]
        ids[i] = ids[j]
        ids[j] = ti
        val tt = types[i]
        types[i] = types[j]
        types[j] = tt
    }
}
