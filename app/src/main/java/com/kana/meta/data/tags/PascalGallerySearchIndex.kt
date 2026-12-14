package com.kana.meta.data.tags

import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.data.nativebridge.PascalEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class QuerySuggestionSpan(
    val term: String,
    val startIndex: Int,
    val endIndex: Int
)

data class ActiveQueryPhrase(
    val fullSpan: QuerySuggestionSpan,
    val trailingSpan: QuerySuggestionSpan?
)

class CompactGalleryCorpus(
    val ids: IntArray,
    val scores: IntArray,
    val offsets: IntArray,
    val utf8Data: ByteArray
) {
    val size: Int get() = ids.size

    companion object {
        private const val MAX_SEARCH_TEXT_CHARS = 4096
        private const val RECENCY_BOOST_CEILING = 18_000

        val EMPTY = CompactGalleryCorpus(
            ids = IntArray(0),
            scores = IntArray(0),
            offsets = IntArray(1),
            utf8Data = ByteArray(0)
        )

        fun buildSearchTextForLocal(item: LocalGalleryItem): String {
            val sb = StringBuilder(256)
            val seen = HashSet<String>(8)
            fun appendPart(raw: String?) {
                if (raw.isNullOrBlank()) return
                val trimmed = raw.trim()
                if (trimmed.isEmpty() || sb.length >= MAX_SEARCH_TEXT_CHARS) return
                val key = trimmed.lowercase()
                if (!seen.add(key)) return
                if (sb.isNotEmpty()) sb.append(' ')
                val remaining = MAX_SEARCH_TEXT_CHARS - sb.length
                if (trimmed.length <= remaining) {
                    sb.append(trimmed)
                } else {
                    sb.append(trimmed, 0, remaining)
                }
            }

            appendPart(item.detail?.titlePretty)
            appendPart(item.detail?.titleEnglish)
            appendPart(item.detail?.titleJapanese)
            appendPart(item.title)
            appendPart(item.folderName)
            appendPart(item.sortArtist)
            appendPart(item.sortGroup)
            appendPart(item.tags.primaryParody())
            if (item.language != Language.UNKNOWN && item.language != Language.ALL) {
                appendPart(item.language.name.lowercase())
            }
            for (tag in item.tags.allTags) {
                if (sb.length >= MAX_SEARCH_TEXT_CHARS) break
                appendPart(tag.name)
            }
            if (item.id > 0) {
                appendPart("#${item.id}")
                appendPart(item.id.toString())
            }
            return sb.toString()
        }

        fun buildSearchTextForSummary(item: GallerySummary): String {
            val sb = StringBuilder(224)
            val seen = HashSet<String>(8)
            fun appendPart(raw: String?) {
                if (raw.isNullOrBlank()) return
                val trimmed = raw.trim()
                if (trimmed.isEmpty() || sb.length >= MAX_SEARCH_TEXT_CHARS) return
                val key = trimmed.lowercase()
                if (!seen.add(key)) return
                if (sb.isNotEmpty()) sb.append(' ')
                val remaining = MAX_SEARCH_TEXT_CHARS - sb.length
                if (trimmed.length <= remaining) {
                    sb.append(trimmed)
                } else {
                    sb.append(trimmed, 0, remaining)
                }
            }

            appendPart(item.title)
            appendPart(item.authorDisplay)
            appendPart(item.parodyDisplay)
            if (item.language != Language.UNKNOWN && item.language != Language.ALL) {
                appendPart(item.language.name.lowercase())
            }
            for (tag in item.tags.allTags) {
                if (sb.length >= MAX_SEARCH_TEXT_CHARS) break
                appendPart(tag.name)
            }
            if (item.id > 0) {
                appendPart("#${item.id}")
                appendPart(item.id.toString())
            }
            return sb.toString()
        }

        fun fromLocalGalleries(items: List<LocalGalleryItem>): Pair<CompactGalleryCorpus, Map<Int, LocalGalleryItem>> {
            val n = items.size
            if (n == 0) return EMPTY to emptyMap()
            val ids = IntArray(n)
            val scores = IntArray(n)
            val offsets = IntArray(n + 1)
            val idToItem = LinkedHashMap<Int, LocalGalleryItem>(n)

            var minDate = Long.MAX_VALUE
            var maxDate = Long.MIN_VALUE
            for (item in items) {
                val d = item.sortDateMillis
                if (d < minDate) minDate = d
                if (d > maxDate) maxDate = d
            }
            val dateSpan = (maxDate - minDate).coerceAtLeast(1L)

            var buf = ByteArray((n * 96).coerceAtLeast(256))
            var writePos = 0
            for (i in 0 until n) {
                val item = items[i]
                val keyId = if (item.id > 0 && !idToItem.containsKey(item.id)) {
                    item.id
                } else {
                    -1 - i
                }
                ids[i] = keyId
                idToItem[keyId] = item
                scores[i] = if (maxDate > minDate) {
                    (((item.sortDateMillis - minDate).toDouble() / dateSpan.toDouble()) * RECENCY_BOOST_CEILING).toInt()
                        .coerceIn(0, RECENCY_BOOST_CEILING)
                } else {
                    ((n - i) * RECENCY_BOOST_CEILING) / n
                }
                offsets[i] = writePos

                val text = buildSearchTextForLocal(item)
                val needed = writePos + text.length * 4
                if (needed > buf.size) {
                    var nextSize = buf.size shl 1
                    while (nextSize < needed) {
                        nextSize = nextSize shl 1
                    }
                    buf = buf.copyOf(nextSize)
                }
                writePos = CompactTagCorpus.encodeUtf8Into(text, buf, writePos)
            }
            offsets[n] = writePos
            val finalBytes = if (writePos == buf.size) buf else buf.copyOf(writePos)
            return CompactGalleryCorpus(ids, scores, offsets, finalBytes) to idToItem
        }

        fun fromSummaries(items: List<GallerySummary>): Pair<CompactGalleryCorpus, Map<Int, GallerySummary>> {
            val n = items.size
            if (n == 0) return EMPTY to emptyMap()
            val ids = IntArray(n)
            val scores = IntArray(n)
            val offsets = IntArray(n + 1)
            val idToItem = LinkedHashMap<Int, GallerySummary>(n)

            var buf = ByteArray((n * 80).coerceAtLeast(256))
            var writePos = 0
            for (i in 0 until n) {
                val item = items[i]
                val keyId = if (item.id > 0 && !idToItem.containsKey(item.id)) {
                    item.id
                } else {
                    -1 - i
                }
                ids[i] = keyId
                idToItem[keyId] = item
                scores[i] = ((n - i) * RECENCY_BOOST_CEILING) / n
                offsets[i] = writePos

                val text = buildSearchTextForSummary(item)
                val needed = writePos + text.length * 4
                if (needed > buf.size) {
                    var nextSize = buf.size shl 1
                    while (nextSize < needed) {
                        nextSize = nextSize shl 1
                    }
                    buf = buf.copyOf(nextSize)
                }
                writePos = CompactTagCorpus.encodeUtf8Into(text, buf, writePos)
            }
            offsets[n] = writePos
            val finalBytes = if (writePos == buf.size) buf else buf.copyOf(writePos)
            return CompactGalleryCorpus(ids, scores, offsets, finalBytes) to idToItem
        }
    }
}

class PascalGallerySearchIndex(
    private val isNativeAvailable: () -> Boolean = { PascalEngine.isAvailable }
) {
    private class CorpusSlotState {
        val lock = Any()
        var signature: Long = Long.MIN_VALUE
        var fallbackCorpus: FallbackGalleryCorpus? = null
        var localLookup: Map<Int, LocalGalleryItem> = emptyMap()
        var summaryLookup: Map<Int, GallerySummary> = emptyMap()
        var itemCount: Int = 0
    }

    private val slots = Array(CORPUS_SLOT_COUNT) { CorpusSlotState() }

    fun indexedCount(corpusId: Int): Int {
        if (corpusId !in 0 until CORPUS_SLOT_COUNT) return 0
        val slot = slots[corpusId]
        return synchronized(slot.lock) { slot.itemCount }
    }

    fun indexLocalGalleries(items: List<LocalGalleryItem>): Int {
        val slot = slots[CORPUS_DOWNLOADED]
        val sig = computeLocalSignature(items)
        synchronized(slot.lock) {
            if (slot.signature == sig && slot.itemCount == items.size) {
                return slot.itemCount
            }
            if (items.isEmpty()) {
                if (isNativeAvailable()) {
                    PascalEngine.clearGalleryCorpus(CORPUS_DOWNLOADED)
                }
                slot.fallbackCorpus = null
                slot.localLookup = emptyMap()
                slot.summaryLookup = emptyMap()
                slot.itemCount = 0
                slot.signature = sig
                return 0
            }
            val (corpus, lookup) = CompactGalleryCorpus.fromLocalGalleries(items)
            val loaded = if (isNativeAvailable()) {
                slot.fallbackCorpus = null
                PascalEngine.loadGalleryCorpus(
                    corpusId = CORPUS_DOWNLOADED,
                    ids = corpus.ids,
                    scores = corpus.scores,
                    offsets = corpus.offsets,
                    utf8Data = corpus.utf8Data
                )
            } else {
                val prepared = GalleryFuzzyScorer.prepare(corpus)
                slot.fallbackCorpus = prepared
                prepared.size
            }
            slot.localLookup = lookup
            slot.summaryLookup = emptyMap()
            slot.itemCount = loaded
            slot.signature = sig
            return loaded
        }
    }

    fun indexSummaries(corpusId: Int, items: List<GallerySummary>): Int {
        if (corpusId !in 0 until CORPUS_SLOT_COUNT) return 0
        val slot = slots[corpusId]
        val sig = computeSummarySignature(items)
        synchronized(slot.lock) {
            if (slot.signature == sig && slot.itemCount == items.size) {
                return slot.itemCount
            }
            if (items.isEmpty()) {
                if (isNativeAvailable()) {
                    PascalEngine.clearGalleryCorpus(corpusId)
                }
                slot.fallbackCorpus = null
                slot.localLookup = emptyMap()
                slot.summaryLookup = emptyMap()
                slot.itemCount = 0
                slot.signature = sig
                return 0
            }
            val (corpus, lookup) = CompactGalleryCorpus.fromSummaries(items)
            val loaded = if (isNativeAvailable()) {
                slot.fallbackCorpus = null
                PascalEngine.loadGalleryCorpus(
                    corpusId = corpusId,
                    ids = corpus.ids,
                    scores = corpus.scores,
                    offsets = corpus.offsets,
                    utf8Data = corpus.utf8Data
                )
            } else {
                val prepared = GalleryFuzzyScorer.prepare(corpus)
                slot.fallbackCorpus = prepared
                prepared.size
            }
            slot.summaryLookup = lookup
            slot.localLookup = emptyMap()
            slot.itemCount = loaded
            slot.signature = sig
            return loaded
        }
    }

    suspend fun searchLocalGalleries(
        query: String,
        items: List<LocalGalleryItem>,
        limit: Int = 500
    ): List<LocalGalleryItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || items.isEmpty() || limit <= 0) {
            return if (trimmed.isEmpty()) items else emptyList()
        }
        return withContext(Dispatchers.Default) {
            indexLocalGalleries(items)
            val slot = slots[CORPUS_DOWNLOADED]
            val queryUtf8 = trimmed.toByteArray(Charsets.UTF_8)
            val (ids, lookup) = synchronized(slot.lock) {
                val matched = runSearchLocked(CORPUS_DOWNLOADED, slot, queryUtf8, limit)
                matched to slot.localLookup
            }
            if (ids.isEmpty()) return@withContext emptyList()
            val out = ArrayList<LocalGalleryItem>(ids.size)
            for (id in ids) {
                val item = lookup[id]
                if (item != null) out.add(item)
            }
            out
        }
    }

    suspend fun searchDownloadedSummaries(
        query: String,
        limit: Int = 12
    ): List<GallerySummary> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()
        return withContext(Dispatchers.Default) {
            val slot = slots[CORPUS_DOWNLOADED]
            val queryUtf8 = trimmed.toByteArray(Charsets.UTF_8)
            val (ids, lookup) = synchronized(slot.lock) {
                if (slot.itemCount <= 0 || slot.localLookup.isEmpty()) {
                    return@withContext emptyList()
                }
                val matched = runSearchLocked(CORPUS_DOWNLOADED, slot, queryUtf8, limit)
                matched to slot.localLookup
            }
            if (ids.isEmpty()) return@withContext emptyList()
            val out = ArrayList<GallerySummary>(ids.size)
            for (id in ids) {
                val local = lookup[id]
                if (local != null) {
                    out.add(local.toSummary())
                }
            }
            out
        }
    }

    suspend fun searchSummaries(
        corpusId: Int,
        query: String,
        items: List<GallerySummary>,
        limit: Int = 500
    ): List<GallerySummary> {
        if (corpusId !in 0 until CORPUS_SLOT_COUNT) return emptyList()
        val trimmed = query.trim()
        if (trimmed.isEmpty() || items.isEmpty() || limit <= 0) {
            return if (trimmed.isEmpty()) items else emptyList()
        }
        return withContext(Dispatchers.Default) {
            indexSummaries(corpusId, items)
            val slot = slots[corpusId]
            val queryUtf8 = trimmed.toByteArray(Charsets.UTF_8)
            val (ids, lookup) = synchronized(slot.lock) {
                val matched = runSearchLocked(corpusId, slot, queryUtf8, limit)
                matched to slot.summaryLookup
            }
            if (ids.isEmpty()) return@withContext emptyList()
            val out = ArrayList<GallerySummary>(ids.size)
            for (id in ids) {
                val item = lookup[id]
                if (item != null) out.add(item)
            }
            out
        }
    }

    fun clearCorpus(corpusId: Int) {
        if (corpusId !in 0 until CORPUS_SLOT_COUNT) return
        val slot = slots[corpusId]
        synchronized(slot.lock) {
            if (isNativeAvailable()) {
                PascalEngine.clearGalleryCorpus(corpusId)
            }
            slot.fallbackCorpus = null
            slot.localLookup = emptyMap()
            slot.summaryLookup = emptyMap()
            slot.itemCount = 0
            slot.signature = Long.MIN_VALUE
        }
    }

    private fun runSearchLocked(
        corpusId: Int,
        slot: CorpusSlotState,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray {
        if (slot.itemCount <= 0) return IntArray(0)
        return if (isNativeAvailable()) {
            PascalEngine.searchGalleryCorpus(corpusId, queryUtf8, limit)
        } else {
            val prepared = slot.fallbackCorpus ?: return IntArray(0)
            GalleryFuzzyScorer.search(prepared, queryUtf8, limit)
        }
    }

    private fun computeLocalSignature(items: List<LocalGalleryItem>): Long {
        var h = items.size.toLong() * 31L + 17L
        for (i in items.indices) {
            val item = items[i]
            h = h * 131L + item.id.toLong()
            h = h * 31L + item.folderPath.hashCode().toLong()
            h = h * 31L + item.title.hashCode().toLong()
            h = h * 31L + item.sortDateMillis
            h = h * 31L + item.tags.allTags.size.toLong()
        }
        return h
    }

    private fun computeSummarySignature(items: List<GallerySummary>): Long {
        var h = items.size.toLong() * 31L + 29L
        for (i in items.indices) {
            val item = items[i]
            h = h * 131L + item.id.toLong()
            h = h * 31L + item.title.hashCode().toLong()
            h = h * 31L + item.tags.allTags.size.toLong()
        }
        return h
    }

    companion object {
        const val CORPUS_DOWNLOADED: Int = 0
        const val CORPUS_FAVORITES: Int = 1
        const val CORPUS_HISTORY: Int = 2
        const val CORPUS_RANDOM_HISTORY: Int = 3
        private const val CORPUS_SLOT_COUNT: Int = 4

        private val RANGE_FILTER_REGEX = Regex("""(?i)\b(?:pages|uploaded):[^\s]+""")
        private val QUOTED_TAG_REGEX = Regex("""(?i)-?(?:tag|artist|parody|character|group|language|category):"([^"]+)"""")
        private val PURE_NUMERIC_REGEX = Regex("""^#?\d+$""")

        fun extractActiveQueryPhrase(rawQuery: String): ActiveQueryPhrase? {
            if (rawQuery.isBlank()) return null
            var start = 0
            while (start < rawQuery.length && rawQuery[start].isWhitespace()) start++
            var end = rawQuery.length
            while (end > start && rawQuery[end - 1].isWhitespace()) end--
            if (end <= start) return null
            val trimmed = rawQuery.substring(start, end)
            if (trimmed.length < 2) return null
            if (PURE_NUMERIC_REGEX.matches(trimmed)) return null

            val lastQuote = rawQuery.lastIndexOf('"')
            val quoteCount = rawQuery.count { it == '"' }
            if (quoteCount % 2 == 1 && lastQuote >= 0) return null

            val fullHasStructured = trimmed.contains(':') || trimmed.contains('"')
            var tokenStart = end
            while (tokenStart > start && !rawQuery[tokenStart - 1].isWhitespace()) {
                tokenStart--
            }
            val trailingText = rawQuery.substring(tokenStart, end)
            val trailingValid = trailingText.length >= 2 &&
                !trailingText.contains(':') &&
                !trailingText.contains('"') &&
                !PURE_NUMERIC_REGEX.matches(trailingText)

            val fullSpan = if (!fullHasStructured) {
                QuerySuggestionSpan(trimmed, start, end)
            } else if (trailingValid) {
                QuerySuggestionSpan(trailingText, tokenStart, end)
            } else {
                return null
            }

            val trailingSpan = if (trailingValid && tokenStart > start) {
                QuerySuggestionSpan(trailingText, tokenStart, end)
            } else {
                null
            }
            return ActiveQueryPhrase(fullSpan = fullSpan, trailingSpan = trailingSpan)
        }

        fun removeSpanFromQuery(rawQuery: String, span: QuerySuggestionSpan): String {
            val safeStart = span.startIndex.coerceIn(0, rawQuery.length)
            val safeEnd = span.endIndex.coerceIn(safeStart, rawQuery.length)
            val before = rawQuery.substring(0, safeStart).trimEnd()
            val after = rawQuery.substring(safeEnd).trimStart()
            return when {
                before.isEmpty() -> after
                after.isEmpty() -> before
                else -> "$before $after"
            }
        }

        fun extractRecoveryPhrases(rawQuery: String): List<String> {
            val trimmed = rawQuery.trim()
            if (trimmed.isEmpty() || PURE_NUMERIC_REGEX.matches(trimmed)) {
                return emptyList()
            }
            val phrases = LinkedHashSet<String>(6)
            val withoutRanges = RANGE_FILTER_REGEX.replace(trimmed, " ")
            for (match in QUOTED_TAG_REGEX.findAll(withoutRanges)) {
                val inner = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (inner.length >= 2 && !PURE_NUMERIC_REGEX.matches(inner)) {
                    phrases.add(inner)
                }
            }
            val freeText = QUOTED_TAG_REGEX.replace(withoutRanges, " ")
                .replace('"', ' ')
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (freeText.length >= 2 && !PURE_NUMERIC_REGEX.matches(freeText)) {
                phrases.add(freeText)
                val tokens = freeText.split(' ').filter { token ->
                    token.length >= 3 && !token.contains(':') && !PURE_NUMERIC_REGEX.matches(token)
                }
                if (tokens.size >= 2) {
                    for (token in tokens) {
                        phrases.add(token)
                    }
                }
            }
            return phrases.toList()
        }

        suspend fun suggestDidYouMeanTags(
            rawQuery: String,
            tagSearchIndex: PascalTagSearchIndex,
            limit: Int = 6
        ): List<Tag> {
            if (limit <= 0) return emptyList()
            val phrases = extractRecoveryPhrases(rawQuery)
            if (phrases.isEmpty()) return emptyList()
            val collected = LinkedHashMap<Int, Tag>(limit)
            for (phrase in phrases) {
                if (collected.size >= limit) break
                val hits = tagSearchIndex.searchTags(
                    query = phrase,
                    type = null,
                    minCount = 1,
                    limit = limit
                )
                for (tag in hits) {
                    if (collected.size >= limit) break
                    collected.putIfAbsent(tag.id, tag)
                }
            }
            return collected.values.toList()
        }
    }
}

internal class FallbackGalleryCorpus(
    val ids: IntArray,
    val scores: IntArray,
    val offsets: IntArray,
    val lengths: IntArray,
    val lowerBytes: ByteArray,
    val rawBytes: ByteArray,
    val masks: LongArray
) {
    val size: Int get() = ids.size
}

internal object GalleryFuzzyScorer {
    private const val MAX_RESULTS = 512
    private const val MAX_ENTRY_BYTES = 4096

    fun prepare(corpus: CompactGalleryCorpus): FallbackGalleryCorpus {
        val n = corpus.size
        val ids = corpus.ids.copyOf()
        val scores = corpus.scores.copyOf()
        val offsets = IntArray(n)
        val lengths = IntArray(n)
        val masks = LongArray(n)
        val rawSrc = corpus.utf8Data
        val lowerBytes = ByteArray(rawSrc.size)
        val rawBytes = ByteArray(rawSrc.size)
        var writeOff = 0

        for (i in 0 until n) {
            val sOff = corpus.offsets[i]
            val eOff = corpus.offsets[i + 1]
            if (sOff >= 0 && eOff > sOff && eOff <= rawSrc.size) {
                val segLen = (eOff - sOff).coerceAtMost(MAX_ENTRY_BYTES)
                offsets[i] = writeOff
                lengths[i] = segLen
                for (k in 0 until segLen) {
                    val b = rawSrc[sOff + k]
                    rawBytes[writeOff + k] = b
                    lowerBytes[writeOff + k] = HybridFuzzyCore.ASCII_LOWER_LUT[b.toInt() and 0xFF]
                }
                masks[i] = HybridFuzzyCore.computeMask(lowerBytes, writeOff, segLen)
                writeOff += segLen
            }
        }
        val finalLower = if (writeOff == lowerBytes.size) lowerBytes else lowerBytes.copyOf(writeOff)
        val finalRaw = if (writeOff == rawBytes.size) rawBytes else rawBytes.copyOf(writeOff)
        return FallbackGalleryCorpus(
            ids = ids,
            scores = scores,
            offsets = offsets,
            lengths = lengths,
            lowerBytes = finalLower,
            rawBytes = finalRaw,
            masks = masks
        )
    }

    fun search(
        corpus: FallbackGalleryCorpus,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray {
        val n = corpus.size
        if (n <= 0 || limit <= 0 || queryUtf8.isEmpty()) return IntArray(0)
        val pq = HybridFuzzyCore.prepareQuery(queryUtf8) ?: return IntArray(0)
        val maxResults = minOf(limit, MAX_RESULTS)

        val heapScores = IntArray(maxResults)
        val heapTieA = IntArray(maxResults)
        val heapTieB = IntArray(maxResults)
        val heapIds = IntArray(maxResults)
        var heapSize = 0

        for (i in 0 until n) {
            val idVal = corpus.ids[i]
            val candLen = corpus.lengths[i]
            val recencyBoost = corpus.scores[i].coerceIn(0, HybridFuzzyCore.MAX_TIE_BOOST)
            val baseScore = if (pq.numericId > 0 && idVal == pq.numericId) {
                HybridFuzzyCore.TIER_EXACT + 30_000
            } else {
                if (!HybridFuzzyCore.prefilterPass(pq, corpus.masks[i], candLen, HybridFuzzyCore.PROFILE_LONG_GALLERY)) {
                    continue
                }
                val minBaseNeeded = if (heapSize == maxResults) {
                    (heapScores[0] - recencyBoost - 1).coerceAtLeast(0)
                } else {
                    0
                }
                val off = corpus.offsets[i]
                val s = HybridFuzzyCore.scoreCandidate(
                    pq = pq,
                    candLower = corpus.lowerBytes,
                    candOff = off,
                    candLen = candLen,
                    candRaw = corpus.rawBytes,
                    rawOff = off,
                    profile = HybridFuzzyCore.PROFILE_LONG_GALLERY,
                    minScoreExclusive = minBaseNeeded
                )
                if (s <= 0) continue
                s
            }

            val totalScore = baseScore + recencyBoost
            if (heapSize == maxResults && totalScore < heapScores[0]) continue

            val tieA = corpus.scores[i]
            val tieB = i
            if (heapSize < maxResults) {
                heapScores[heapSize] = totalScore
                heapTieA[heapSize] = tieA
                heapTieB[heapSize] = tieB
                heapIds[heapSize] = idVal
                siftUp(heapScores, heapTieA, heapTieB, heapIds, heapSize)
                heapSize++
            } else if (isBetter(totalScore, tieA, tieB, idVal, heapScores[0], heapTieA[0], heapTieB[0], heapIds[0])) {
                heapScores[0] = totalScore
                heapTieA[0] = tieA
                heapTieB[0] = tieB
                heapIds[0] = idVal
                siftDown(heapScores, heapTieA, heapTieB, heapIds, heapSize, 0)
            }
        }

        val out = IntArray(heapSize)
        var remaining = heapSize
        for (pos in heapSize - 1 downTo 0) {
            out[pos] = heapIds[0]
            remaining--
            if (remaining > 0) {
                heapScores[0] = heapScores[remaining]
                heapTieA[0] = heapTieA[remaining]
                heapTieB[0] = heapTieB[remaining]
                heapIds[0] = heapIds[remaining]
                siftDown(heapScores, heapTieA, heapTieB, heapIds, remaining, 0)
            }
        }
        return out
    }

    private fun isBetter(
        scoreA: Int,
        tieAA: Int,
        tieBA: Int,
        idA: Int,
        scoreB: Int,
        tieAB: Int,
        tieBB: Int,
        idB: Int
    ): Boolean {
        if (scoreA != scoreB) return scoreA > scoreB
        if (tieAA != tieAB) return tieAA > tieAB
        if (tieBA != tieBB) return tieBA < tieBB
        return idA < idB
    }

    private fun siftUp(
        scores: IntArray,
        tieAs: IntArray,
        tieBs: IntArray,
        ids: IntArray,
        startIdx: Int
    ) {
        var idx = startIdx
        val s = scores[idx]
        val ta = tieAs[idx]
        val tb = tieBs[idx]
        val id = ids[idx]
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (isBetter(scores[parent], tieAs[parent], tieBs[parent], ids[parent], s, ta, tb, id)) {
                scores[idx] = scores[parent]
                tieAs[idx] = tieAs[parent]
                tieBs[idx] = tieBs[parent]
                ids[idx] = ids[parent]
                idx = parent
            } else {
                break
            }
        }
        scores[idx] = s
        tieAs[idx] = ta
        tieBs[idx] = tb
        ids[idx] = id
    }

    private fun siftDown(
        scores: IntArray,
        tieAs: IntArray,
        tieBs: IntArray,
        ids: IntArray,
        size: Int,
        startIdx: Int
    ) {
        var idx = startIdx
        val s = scores[idx]
        val ta = tieAs[idx]
        val tb = tieBs[idx]
        val id = ids[idx]
        while (true) {
            val left = (idx shl 1) + 1
            if (left >= size) break
            val right = left + 1
            var worst = left
            if (right < size &&
                isBetter(
                    scores[left], tieAs[left], tieBs[left], ids[left],
                    scores[right], tieAs[right], tieBs[right], ids[right]
                )
            ) {
                worst = right
            }
            if (isBetter(s, ta, tb, id, scores[worst], tieAs[worst], tieBs[worst], ids[worst])) {
                scores[idx] = scores[worst]
                tieAs[idx] = tieAs[worst]
                tieBs[idx] = tieBs[worst]
                ids[idx] = ids[worst]
                idx = worst
            } else {
                break
            }
        }
        scores[idx] = s
        tieAs[idx] = ta
        tieBs[idx] = tb
        ids[idx] = id
    }
}
