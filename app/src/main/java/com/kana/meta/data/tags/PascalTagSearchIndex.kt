package com.kana.meta.data.tags

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.nativebridge.PascalEngine
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
            val out = ByteArrayOutputStream(n * 14)
            var currentOffset = 0
            for (i in 0 until n) {
                val t = tags[i]
                ids[i] = t.id
                types[i] = t.type.id.toByte()
                counts[i] = t.count
                offsets[i] = currentOffset
                val raw = t.name.toByteArray(Charsets.UTF_8)
                out.write(raw)
                currentOffset += raw.size
            }
            offsets[n] = currentOffset
            return CompactTagCorpus(
                ids = ids,
                types = types,
                counts = counts,
                nameOffsets = offsets,
                nameBytes = out.toByteArray()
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
    private val loadedFlag = AtomicBoolean(false)
    private val countRef = AtomicInteger(0)

    @Volatile
    private var fallbackCorpus: FallbackPreparedCorpus? = null

    val indexedCount: Int get() = countRef.get()

    fun invalidate() {
        loadedFlag.set(false)
    }

    suspend fun ensureLoaded(): Int {
        if (loadedFlag.get()) {
            return countRef.get()
        }
        return loadMutex.withLock {
            if (loadedFlag.get()) {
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
            loadedFlag.set(true)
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
    val lowerNameBytes: ByteArray,
    val nameMasks: IntArray
) {
    val size: Int get() = ids.size
}

internal object TagFuzzyScorer {
    private const val MAX_RESULTS = 512
    private const val MAX_QUERY_LEN = 128

    fun prepare(corpus: CompactTagCorpus): FallbackPreparedCorpus {
        val n = corpus.size
        val lower = ByteArray(corpus.nameBytes.size)
        for (i in corpus.nameBytes.indices) {
            lower[i] = asciiLower(corpus.nameBytes[i])
        }
        val masks = IntArray(n)
        for (i in 0 until n) {
            val start = corpus.nameOffsets[i]
            val end = corpus.nameOffsets[i + 1]
            if (start >= 0 && end >= start && end <= lower.size) {
                masks[i] = computeBitmask(lower, start, end - start)
            }
        }
        return FallbackPreparedCorpus(
            ids = corpus.ids,
            types = corpus.types,
            counts = corpus.counts,
            nameOffsets = corpus.nameOffsets,
            lowerNameBytes = lower,
            nameMasks = masks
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

        val heapScores = IntArray(maxResults)
        val heapCounts = IntArray(maxResults)
        val heapIds = IntArray(maxResults)
        var heapSize = 0

        for (i in 0 until n) {
            if (typeFilter >= 0 && (corpus.types[i].toInt() and 0xFF) != typeFilter) {
                continue
            }
            if (minCount > 0 && corpus.counts[i] < minCount) {
                continue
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
            val score = scoreCandidate(corpus.lowerNameBytes, start, nameLen, qBuf, cleanLen, allBitsPresent)
            if (score <= 0) {
                continue
            }
            val tagCount = corpus.counts[i]
            val tagId = corpus.ids[i]
            if (heapSize < maxResults) {
                heapScores[heapSize] = score
                heapCounts[heapSize] = tagCount
                heapIds[heapSize] = tagId
                siftUp(heapScores, heapCounts, heapIds, heapSize)
                heapSize++
            } else if (isBetter(score, tagCount, tagId, heapScores[0], heapCounts[0], heapIds[0])) {
                heapScores[0] = score
                heapCounts[0] = tagCount
                heapIds[0] = tagId
                siftDown(heapScores, heapCounts, heapIds, heapSize, 0)
            }
        }

        val out = IntArray(heapSize)
        var remaining = heapSize
        for (pos in heapSize - 1 downTo 0) {
            out[pos] = heapIds[0]
            remaining--
            if (remaining > 0) {
                heapScores[0] = heapScores[remaining]
                heapCounts[0] = heapCounts[remaining]
                heapIds[0] = heapIds[remaining]
                siftDown(heapScores, heapCounts, heapIds, remaining, 0)
            }
        }
        return out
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

    private fun findSubstringPos(name: ByteArray, nameOff: Int, nameLen: Int, q: ByteArray, qLen: Int): Int {
        if (qLen <= 0 || qLen > nameLen) return -1
        val first = q[0]
        val maxStart = nameLen - qLen
        for (i in 0..maxStart) {
            if (name[nameOff + i] == first && bytesEqual(name, nameOff + i, q, 0, qLen)) {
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
                if (wordLen >= 3 && kotlin.math.abs(wordLen - qLen) <= 1) {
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
            val subPos = findSubstringPos(name, nameOff, nameLen, q, qLen)
            if (subPos > 0) {
                val penalty = minOf(subPos * 10 + (nameLen - qLen), 500)
                return if (isWordSep(name[nameOff + subPos - 1])) 7000 - penalty else 5500 - penalty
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

    private fun siftUp(scores: IntArray, counts: IntArray, ids: IntArray, startIdx: Int) {
        var idx = startIdx
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (isBetter(scores[parent], counts[parent], ids[parent], scores[idx], counts[idx], ids[idx])) {
                swap(scores, counts, ids, parent, idx)
                idx = parent
            } else {
                break
            }
        }
    }

    private fun siftDown(scores: IntArray, counts: IntArray, ids: IntArray, size: Int, startIdx: Int) {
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
                swap(scores, counts, ids, idx, worst)
                idx = worst
            } else {
                break
            }
        }
    }

    private fun swap(scores: IntArray, counts: IntArray, ids: IntArray, i: Int, j: Int) {
        val ts = scores[i]
        scores[i] = scores[j]
        scores[j] = ts
        val tc = counts[i]
        counts[i] = counts[j]
        counts[j] = tc
        val ti = ids[i]
        ids[i] = ids[j]
        ids[j] = ti
    }
}
