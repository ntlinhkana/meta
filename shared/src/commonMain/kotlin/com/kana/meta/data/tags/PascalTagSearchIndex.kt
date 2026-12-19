package com.kana.meta.data.tags

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ScoredTag(
    val tag: Tag,
    val baseScore: Int
)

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
    private val stateLock = PlatformLock()

    @Volatile
    private var requestedVersion: Long = 1L

    @Volatile
    private var loadedVersion: Long = 0L

    @Volatile
    private var countRef: Int = 0

    @Volatile
    private var fallbackCorpus: FallbackPreparedCorpus? = null

    @Volatile
    private var globalCountTable: CompactGlobalCountLookup? = null

    val indexedCount: Int get() = countRef

    fun lookupGlobalCount(type: TagType, rawName: String): Int {
        val table = globalCountTable ?: return 0
        return table.lookup(type.id, rawName)
    }

    fun lookupExactTagId(type: TagType, rawName: String): Int {
        val table = globalCountTable ?: return 0
        return table.lookupExactId(type.id, rawName)
    }

    suspend fun resolveExactTagId(type: TagType, rawName: String): Int {
        if (globalCountTable == null) {
            ensureLoaded()
        }
        return lookupExactTagId(type, rawName)
    }

    fun invalidate() {
        stateLock.withLock { requestedVersion += 1L }
    }

    suspend fun ensureLoaded(): Int {
        val fastSnap = stateLock.withLock {
            if (loadedVersion == requestedVersion) countRef else -1
        }
        if (fastSnap >= 0) {
            return fastSnap
        }
        return loadMutex.withLock {
            while (true) {
                val (targetVersion, alreadyLoaded, cachedCount) = stateLock.withLock {
                    Triple(requestedVersion, loadedVersion == requestedVersion, countRef)
                }
                if (alreadyLoaded) {
                    return@withLock cachedCount
                }
                val corpus = loadCorpus()
                val loadedCount = withContext(Dispatchers.Default) {
                    if (corpus.size == 0) {
                        if (isNativeAvailable()) {
                            PascalEngine.clearTagIndex()
                        }
                        fallbackCorpus = null
                        globalCountTable = null
                        0
                    } else if (isNativeAvailable()) {
                        globalCountTable = CompactGlobalCountLookup.build(corpus)
                        val nativeLoaded = PascalEngine.loadTagIndex(
                            ids = corpus.ids,
                            types = corpus.types,
                            counts = corpus.counts,
                            nameOffsets = corpus.nameOffsets,
                            nameBytes = corpus.nameBytes
                        )
                        if (nativeLoaded > 0) {
                            fallbackCorpus = null
                            nativeLoaded
                        } else {
                            val prepared = TagFuzzyScorer.prepare(corpus)
                            fallbackCorpus = prepared
                            prepared.size
                        }
                    } else {
                        val prepared = TagFuzzyScorer.prepare(corpus)
                        fallbackCorpus = prepared
                        globalCountTable = CompactGlobalCountLookup.build(corpus)
                        prepared.size
                    }
                }
                val upToDate = stateLock.withLock {
                    countRef = loadedCount
                    loadedVersion = targetVersion
                    requestedVersion == targetVersion
                }
                if (upToDate) {
                    return@withLock loadedCount
                }
            }
            @Suppress("UNREACHABLE_CODE")
            countRef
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
            val prepared = fallbackCorpus
            if (prepared != null) {
                TagFuzzyScorer.search(
                    corpus = prepared,
                    queryUtf8 = queryUtf8,
                    typeFilter = typeFilter,
                    minCount = minCount,
                    limit = limit
                )
            } else if (isNativeAvailable()) {
                PascalEngine.searchTags(
                    queryUtf8 = queryUtf8,
                    typeFilter = typeFilter,
                    minCount = minCount,
                    limit = limit
                )
            } else {
                IntArray(0)
            }
        }
    }

    suspend fun searchTagIdsWithScores(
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
            val prepared = fallbackCorpus
            if (prepared != null) {
                TagFuzzyScorer.searchWithScores(
                    corpus = prepared,
                    queryUtf8 = queryUtf8,
                    typeFilter = typeFilter,
                    minCount = minCount,
                    limit = limit
                )
            } else if (isNativeAvailable()) {
                PascalEngine.searchTagsWithScores(
                    queryUtf8 = queryUtf8,
                    typeFilter = typeFilter,
                    minCount = minCount,
                    limit = limit
                )
            } else {
                IntArray(0)
            }
        }
    }

    suspend fun searchTagsWithScores(
        query: String,
        type: TagType? = null,
        minCount: Int = 0,
        limit: Int = 36
    ): List<ScoredTag> {
        val interleaved = searchTagIdsWithScores(query = query, type = type, minCount = minCount, limit = limit)
        val pairs = interleaved.size / 2
        if (pairs <= 0) {
            return emptyList()
        }
        val idList = ArrayList<Int>(pairs)
        for (i in 0 until pairs) {
            idList.add(interleaved[i * 2])
        }
        val hydrated = hydrateTagsByIds(idList)
        val ordered = ArrayList<ScoredTag>(pairs)
        for (i in 0 until pairs) {
            val id = interleaved[i * 2]
            val tag = hydrated[id]
            if (tag != null) {
                ordered.add(ScoredTag(tag = tag, baseScore = interleaved[i * 2 + 1]))
            }
        }
        return ordered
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

internal class CompactGlobalCountLookup private constructor(
    private val ids: IntArray,
    private val types: ByteArray,
    private val counts: IntArray,
    private val foldedOffsets: IntArray,
    private val foldedBytes: ByteArray,
    private val slots: IntArray,
    private val mask: Int
) {
    fun lookup(typeId: Int, rawName: String): Int {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return 0
        val rawBytes = trimmed.encodeToByteArray()
        val foldedQuery = ByteArray(rawBytes.size)
        val foldedLen = HybridFuzzyCore.foldUtf8Lower(
            src = rawBytes,
            srcOff = 0,
            srcLen = rawBytes.size,
            dst = foldedQuery,
            dstOff = 0,
            dstCap = foldedQuery.size
        )
        if (foldedLen <= 0) return 0
        val exactIdx = lookupExactIndex(typeId, foldedQuery, foldedLen)
        if (exactIdx >= 0) return counts[exactIdx]
        if (typeId != TagType.TAG.id) {
            val tagIdx = lookupExactIndex(TagType.TAG.id, foldedQuery, foldedLen)
            if (tagIdx >= 0) return counts[tagIdx]
        }
        return 0
    }

    fun lookupExactId(typeId: Int, rawName: String): Int {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return 0
        val rawBytes = trimmed.encodeToByteArray()
        val foldedQuery = ByteArray(rawBytes.size)
        val foldedLen = HybridFuzzyCore.foldUtf8Lower(
            src = rawBytes,
            srcOff = 0,
            srcLen = rawBytes.size,
            dst = foldedQuery,
            dstOff = 0,
            dstCap = foldedQuery.size
        )
        if (foldedLen <= 0) return 0
        val idx = lookupExactIndex(typeId, foldedQuery, foldedLen)
        return if (idx >= 0) ids[idx] else 0
    }

    private fun lookupExactIndex(typeId: Int, foldedQuery: ByteArray, queryLen: Int): Int {
        val h = hashKey(typeId, foldedQuery, 0, queryLen)
        var slot = h and mask
        var probes = 0
        while (probes <= mask) {
            val idx = slots[slot]
            if (idx < 0) return -1
            if ((types[idx].toInt() and 0xFF) == typeId) {
                val start = foldedOffsets[idx]
                val end = foldedOffsets[idx + 1]
                if (equalsSlice(foldedBytes, start, end - start, foldedQuery, 0, queryLen)) {
                    return idx
                }
            }
            slot = (slot + 1) and mask
            probes++
        }
        return -1
    }

    companion object {
        fun build(corpus: CompactTagCorpus): CompactGlobalCountLookup {
            val n = corpus.size
            var cap = 16
            while (cap < n * 2) cap = cap shl 1
            val slots = IntArray(cap) { -1 }
            val mask = cap - 1
            val ids = corpus.ids
            val types = corpus.types
            val counts = corpus.counts
            val offsets = corpus.nameOffsets
            val bytes = corpus.nameBytes
            val foldedOffsets = IntArray(n + 1)
            val foldedBuf = ByteArray(bytes.size)
            var writeOff = 0

            for (i in 0 until n) {
                foldedOffsets[i] = writeOff
                val start = offsets[i]
                val end = offsets[i + 1]
                if (start < 0 || end <= start || end > bytes.size) {
                    foldedOffsets[i + 1] = writeOff
                    continue
                }
                val foldedLen = HybridFuzzyCore.foldUtf8Lower(
                    src = bytes,
                    srcOff = start,
                    srcLen = end - start,
                    dst = foldedBuf,
                    dstOff = writeOff,
                    dstCap = foldedBuf.size - writeOff
                )
                val entryStart = writeOff
                writeOff += foldedLen
                foldedOffsets[i + 1] = writeOff
                if (foldedLen <= 0) continue

                val typeId = types[i].toInt() and 0xFF
                var slot = hashKey(typeId, foldedBuf, entryStart, foldedLen) and mask
                var probes = 0
                while (probes <= mask) {
                    val existing = slots[slot]
                    if (existing < 0) {
                        slots[slot] = i
                        break
                    }
                    if ((types[existing].toInt() and 0xFF) == typeId) {
                        val eStart = foldedOffsets[existing]
                        val eEnd = foldedOffsets[existing + 1]
                        if (equalsSlice(foldedBuf, eStart, eEnd - eStart, foldedBuf, entryStart, foldedLen)) {
                            if (counts[i] > counts[existing]) {
                                slots[slot] = i
                            }
                            break
                        }
                    }
                    slot = (slot + 1) and mask
                    probes++
                }
            }
            val finalFolded = if (writeOff == foldedBuf.size) foldedBuf else foldedBuf.copyOf(writeOff)
            return CompactGlobalCountLookup(ids, types, counts, foldedOffsets, finalFolded, slots, mask)
        }

        private fun hashKey(typeId: Int, buf: ByteArray, offset: Int, len: Int): Int {
            var h = 0x811C9DC5.toInt()
            h = (h xor (typeId and 0xFF)) * 0x01000193
            for (i in 0 until len) {
                val b = buf[offset + i].toInt() and 0xFF
                h = (h xor b) * 0x01000193
            }
            return h
        }

        private fun equalsSlice(
            a: ByteArray,
            aOff: Int,
            aLen: Int,
            b: ByteArray,
            bOff: Int,
            bLen: Int
        ): Boolean {
            if (aLen != bLen) return false
            for (i in 0 until aLen) {
                if (a[aOff + i] != b[bOff + i]) return false
            }
            return true
        }
    }
}

internal class FallbackPreparedCorpus(
    val ids: IntArray,
    val types: ByteArray,
    val counts: IntArray,
    val nameOffsets: IntArray,
    val nameLengths: IntArray,
    val lowerNameBytes: ByteArray,
    val nameMasks: LongArray,
    val typeStarts: IntArray,
    val typeEnds: IntArray
) {
    val size: Int get() = ids.size
}

internal object TagFuzzyScorer {
    private const val MAX_RESULTS = 512
    private const val BUCKET_COUNT = 9
    private const val OTHER_BUCKET = 8
    private val SCAN_ORDER = intArrayOf(3, 4, 1, 2, 5, 6, 7, 0, 8)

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
        val nameMasks = LongArray(n)
        val rawSrc = corpus.nameBytes
        val orderedLower = ByteArray(rawSrc.size)
        var writeOff = 0

        for (i in 0 until n) {
            val rawIdx = order[i]
            orderedIds[i] = corpus.ids[rawIdx]
            orderedTypes[i] = corpus.types[rawIdx]
            orderedCounts[i] = corpus.counts[rawIdx]

            val sOff = corpus.nameOffsets[rawIdx]
            val eOff = corpus.nameOffsets[rawIdx + 1]
            if (sOff >= 0 && eOff > sOff && eOff <= rawSrc.size) {
                val segLen = eOff - sOff
                val foldedLen = HybridFuzzyCore.foldUtf8Lower(
                    src = rawSrc,
                    srcOff = sOff,
                    srcLen = segLen,
                    dst = orderedLower,
                    dstOff = writeOff,
                    dstCap = orderedLower.size - writeOff
                )
                nameOffsets[i] = writeOff
                nameLengths[i] = foldedLen
                if (foldedLen > 0) {
                    nameMasks[i] = HybridFuzzyCore.computeMask(orderedLower, writeOff, foldedLen)
                    writeOff += foldedLen
                }
            }
        }

        val finalLower = if (writeOff == orderedLower.size) orderedLower else orderedLower.copyOf(writeOff)
        return FallbackPreparedCorpus(
            ids = orderedIds,
            types = orderedTypes,
            counts = orderedCounts,
            nameOffsets = nameOffsets,
            nameLengths = nameLengths,
            lowerNameBytes = finalLower,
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
        return searchInternal(corpus, queryUtf8, typeFilter, minCount, limit, includeBaseScores = false)
    }

    fun searchWithScores(
        corpus: FallbackPreparedCorpus,
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray {
        return searchInternal(corpus, queryUtf8, typeFilter, minCount, limit, includeBaseScores = true)
    }

    private fun searchInternal(
        corpus: FallbackPreparedCorpus,
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int,
        includeBaseScores: Boolean
    ): IntArray {
        val n = corpus.size
        if (n <= 0 || limit <= 0 || queryUtf8.isEmpty()) {
            return IntArray(0)
        }
        val pq = HybridFuzzyCore.prepareQuery(queryUtf8) ?: return IntArray(0)
        val maxResults = minOf(limit, MAX_RESULTS)

        val heapKeys = LongArray(maxResults)
        val heapIds = IntArray(maxResults)
        val heapBaseScores = if (includeBaseScores) IntArray(maxResults) else null
        var heapSize = 0
        var minTotalScore = 0

        val counts = corpus.counts
        val ids = corpus.ids
        val types = corpus.types
        val masks = corpus.nameMasks
        val offsets = corpus.nameOffsets
        val lengths = corpus.nameLengths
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
                if (!HybridFuzzyCore.prefilterPass(pq, masks[i], nameLen, HybridFuzzyCore.PROFILE_SHORT_TAG)) {
                    continue
                }

                val popBoost = HybridFuzzyCore.logPopBoost(tagCount)
                val minBaseNeeded = if (heapSize == maxResults) {
                    (minTotalScore - popBoost - 1).coerceAtLeast(0)
                } else {
                    0
                }
                val nameOff = offsets[i]
                val baseScore = HybridFuzzyCore.scoreCandidate(
                    pq = pq,
                    candLower = lowerBytes,
                    candOff = nameOff,
                    candLen = nameLen,
                    candRaw = null,
                    rawOff = 0,
                    profile = HybridFuzzyCore.PROFILE_SHORT_TAG,
                    minScoreExclusive = minBaseNeeded
                )
                if (baseScore <= 0) continue

                val totalScore = baseScore + popBoost
                if (heapSize == maxResults && totalScore < minTotalScore) continue

                val countPart = if (tagCount < 0) 0L else (tagCount.toLong() and 0xFFFFFFFFL)
                val candKey = (totalScore.toLong() shl 32) or countPart
                val tagId = ids[i]

                if (heapSize < maxResults) {
                    heapKeys[heapSize] = candKey
                    heapIds[heapSize] = tagId
                    heapBaseScores?.set(heapSize, baseScore)
                    siftUp(heapKeys, heapIds, heapBaseScores, heapSize)
                    heapSize++
                    if (heapSize == maxResults) {
                        minTotalScore = (heapKeys[0] ushr 32).toInt()
                    }
                } else if (isBetter(candKey, tagId, heapKeys[0], heapIds[0])) {
                    heapKeys[0] = candKey
                    heapIds[0] = tagId
                    heapBaseScores?.set(0, baseScore)
                    siftDown(heapKeys, heapIds, heapBaseScores, heapSize, 0)
                    minTotalScore = (heapKeys[0] ushr 32).toInt()
                }
            }
        }

        if (!includeBaseScores || heapBaseScores == null) {
            val out = IntArray(heapSize)
            var remaining = heapSize
            for (pos in heapSize - 1 downTo 0) {
                out[pos] = heapIds[0]
                remaining--
                if (remaining > 0) {
                    heapKeys[0] = heapKeys[remaining]
                    heapIds[0] = heapIds[remaining]
                    siftDown(heapKeys, heapIds, null, remaining, 0)
                }
            }
            return out
        }

        val out = IntArray(heapSize * 2)
        var remaining = heapSize
        for (pos in heapSize - 1 downTo 0) {
            out[pos * 2] = heapIds[0]
            out[pos * 2 + 1] = heapBaseScores[0]
            remaining--
            if (remaining > 0) {
                heapKeys[0] = heapKeys[remaining]
                heapIds[0] = heapIds[remaining]
                heapBaseScores[0] = heapBaseScores[remaining]
                siftDown(heapKeys, heapIds, heapBaseScores, remaining, 0)
            }
        }
        return out
    }

    private fun isBetter(keyA: Long, idA: Int, keyB: Long, idB: Int): Boolean {
        if (keyA != keyB) return keyA > keyB
        return idA < idB
    }

    private fun siftUp(keys: LongArray, ids: IntArray, baseScores: IntArray?, startIdx: Int) {
        var idx = startIdx
        val candKey = keys[idx]
        val candId = ids[idx]
        val candBase = baseScores?.get(idx) ?: 0
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (isBetter(keys[parent], ids[parent], candKey, candId)) {
                keys[idx] = keys[parent]
                ids[idx] = ids[parent]
                if (baseScores != null) baseScores[idx] = baseScores[parent]
                idx = parent
            } else {
                break
            }
        }
        keys[idx] = candKey
        ids[idx] = candId
        if (baseScores != null) baseScores[idx] = candBase
    }

    private fun siftDown(keys: LongArray, ids: IntArray, baseScores: IntArray?, size: Int, startIdx: Int) {
        var idx = startIdx
        val candKey = keys[idx]
        val candId = ids[idx]
        val candBase = baseScores?.get(idx) ?: 0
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
                if (baseScores != null) baseScores[idx] = baseScores[worst]
                idx = worst
            } else {
                break
            }
        }
        keys[idx] = candKey
        ids[idx] = candId
        if (baseScores != null) baseScores[idx] = candBase
    }
}
