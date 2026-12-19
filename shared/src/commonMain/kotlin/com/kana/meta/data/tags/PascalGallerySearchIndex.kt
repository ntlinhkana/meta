package com.kana.meta.data.tags

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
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
        const val FIELD_COUNT: Int = 8
        const val FIELD_TITLE: Int = 0
        const val FIELD_ARTIST: Int = 1
        const val FIELD_GROUP: Int = 2
        const val FIELD_PARODY: Int = 3
        const val FIELD_CHARACTER: Int = 4
        const val FIELD_CATEGORY: Int = 5
        const val FIELD_LANGUAGE: Int = 6
        const val FIELD_TAG: Int = 7

        private const val MAX_FIELD_CHARS = 4096
        private const val RECENCY_BOOST_CEILING = 18_000

        val EMPTY = CompactGalleryCorpus(
            ids = IntArray(0),
            scores = IntArray(0),
            offsets = IntArray(1),
            utf8Data = ByteArray(0)
        )

        private fun joinUniquePipeValues(
            primary: List<String>,
            extras: List<String?> = emptyList(),
            splitOnPipe: Boolean = false
        ): String {
            val sb = StringBuilder(96)
            val seen = HashSet<String>(primary.size + extras.size + 4)

            fun appendOne(raw: String?) {
                if (raw.isNullOrBlank() || sb.length >= MAX_FIELD_CHARS) return
                val trimmed = PlatformFs.normalizeUnicodeNfc(raw.trim())
                if (trimmed.isEmpty()) return
                val key = trimmed.lowercase()
                if (!seen.add(key)) return
                val sepLen = if (sb.isEmpty()) 0 else 3
                val remaining = MAX_FIELD_CHARS - sb.length - sepLen
                if (remaining <= 0) return
                if (sepLen > 0) sb.append(" | ")
                if (trimmed.length <= remaining) {
                    sb.append(trimmed)
                } else {
                    sb.append(trimmed, 0, remaining)
                }
            }

            fun feed(raw: String?) {
                if (raw.isNullOrBlank()) return
                if (splitOnPipe && raw.indexOf('|') >= 0) {
                    for (part in raw.split('|')) {
                        appendOne(part)
                    }
                } else {
                    appendOne(raw)
                }
            }

            for (v in primary) feed(v)
            for (v in extras) feed(v)
            return sb.toString()
        }

        fun buildFieldsForLocal(item: LocalGalleryItem): Array<String> {
            val fields = Array(FIELD_COUNT) { "" }
            fields[FIELD_TITLE] = joinUniquePipeValues(
                primary = emptyList(),
                extras = listOf(
                    item.detail?.titlePretty,
                    item.detail?.titleEnglish,
                    item.detail?.titleJapanese,
                    item.title,
                    item.folderName
                ),
                splitOnPipe = true
            )
            fields[FIELD_ARTIST] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.ARTIST).map { it.name },
                extras = listOf(item.sortArtist)
            )
            fields[FIELD_GROUP] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.GROUP).map { it.name },
                extras = listOf(item.sortGroup)
            )
            fields[FIELD_PARODY] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.PARODY).map { it.name }
            )
            fields[FIELD_CHARACTER] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.CHARACTER).map { it.name }
            )
            fields[FIELD_CATEGORY] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.CATEGORY).map { it.name }
            )
            val fallbackLang = if (item.language != Language.UNKNOWN && item.language != Language.ALL) {
                item.language.name.lowercase()
            } else {
                null
            }
            fields[FIELD_LANGUAGE] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.LANGUAGE).map { it.name },
                extras = listOf(fallbackLang)
            )
            fields[FIELD_TAG] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.TAG).map { it.name }
            )
            return fields
        }

        fun buildFieldsForSummary(item: GallerySummary): Array<String> {
            val fields = Array(FIELD_COUNT) { "" }
            fields[FIELD_TITLE] = joinUniquePipeValues(
                primary = emptyList(),
                extras = listOf(item.searchTitles, item.title),
                splitOnPipe = true
            )
            fields[FIELD_ARTIST] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.ARTIST).map { it.name }
            )
            fields[FIELD_GROUP] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.GROUP).map { it.name }
            )
            fields[FIELD_PARODY] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.PARODY).map { it.name }
            )
            fields[FIELD_CHARACTER] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.CHARACTER).map { it.name }
            )
            fields[FIELD_CATEGORY] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.CATEGORY).map { it.name }
            )
            val fallbackLang = if (item.language != Language.UNKNOWN && item.language != Language.ALL) {
                item.language.name.lowercase()
            } else {
                null
            }
            fields[FIELD_LANGUAGE] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.LANGUAGE).map { it.name },
                extras = listOf(fallbackLang)
            )
            fields[FIELD_TAG] = joinUniquePipeValues(
                primary = item.tags.forType(TagType.TAG).map { it.name }
            )
            return fields
        }

        fun fromLocalGalleries(items: List<LocalGalleryItem>): Pair<CompactGalleryCorpus, Map<Int, LocalGalleryItem>> {
            val n = items.size
            if (n == 0) return EMPTY to emptyMap()
            val ids = IntArray(n)
            val scores = IntArray(n)
            val offsets = IntArray(n * FIELD_COUNT + 1)
            val idToItem = LinkedHashMap<Int, LocalGalleryItem>(n)

            var minDate = Long.MAX_VALUE
            var maxDate = Long.MIN_VALUE
            for (item in items) {
                val d = item.sortDateMillis
                if (d < minDate) minDate = d
                if (d > maxDate) maxDate = d
            }
            val dateSpan = (maxDate - minDate).coerceAtLeast(1L)

            var buf = ByteArray((n * 192).coerceAtLeast(512))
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

                val fields = buildFieldsForLocal(item)
                val baseFieldIdx = i * FIELD_COUNT
                for (f in 0 until FIELD_COUNT) {
                    offsets[baseFieldIdx + f] = writePos
                    val text = fields[f]
                    if (text.isNotEmpty()) {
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
                }
            }
            offsets[n * FIELD_COUNT] = writePos
            val finalBytes = if (writePos == buf.size) buf else buf.copyOf(writePos)
            return CompactGalleryCorpus(ids, scores, offsets, finalBytes) to idToItem
        }

        fun fromSummaries(items: List<GallerySummary>): Pair<CompactGalleryCorpus, Map<Int, GallerySummary>> {
            val n = items.size
            if (n == 0) return EMPTY to emptyMap()
            val ids = IntArray(n)
            val scores = IntArray(n)
            val offsets = IntArray(n * FIELD_COUNT + 1)
            val idToItem = LinkedHashMap<Int, GallerySummary>(n)

            var buf = ByteArray((n * 160).coerceAtLeast(512))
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

                val fields = buildFieldsForSummary(item)
                val baseFieldIdx = i * FIELD_COUNT
                for (f in 0 until FIELD_COUNT) {
                    offsets[baseFieldIdx + f] = writePos
                    val text = fields[f]
                    if (text.isNotEmpty()) {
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
                }
            }
            offsets[n * FIELD_COUNT] = writePos
            val finalBytes = if (writePos == buf.size) buf else buf.copyOf(writePos)
            return CompactGalleryCorpus(ids, scores, offsets, finalBytes) to idToItem
        }
    }
}

class PascalGallerySearchIndex(
    private val isNativeAvailable: () -> Boolean = { PascalEngine.isAvailable },
    private val ensureTagIndexLoaded: suspend () -> Int = { 0 },
    private val globalCountLookup: (com.kana.meta.core.model.TagType, String) -> Int = { _, _ -> 0 }
) {
    private class CorpusSlotState {
        val lock = PlatformLock()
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
        return slot.lock.withLock { slot.itemCount }
    }

    fun indexLocalGalleries(items: List<LocalGalleryItem>): Int {
        val slot = slots[CORPUS_DOWNLOADED]
        val sig = computeLocalSignature(items)
        slot.lock.withLock {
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
        slot.lock.withLock {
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
            val queryUtf8 = PlatformFs.normalizeUnicodeNfc(trimmed).encodeToByteArray()
            val (ids, lookup) = slot.lock.withLock {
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
            val queryUtf8 = PlatformFs.normalizeUnicodeNfc(trimmed).encodeToByteArray()
            val (ids, lookup) = slot.lock.withLock {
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

    suspend fun recommendFromLocalLibrary(
        anchorDetail: GalleryDetail,
        localItems: List<LocalGalleryItem>,
        preferredTitle: TitleType = TitleType.PRETTY,
        maxSeries: Int = 12,
        maxSimilar: Int = 16
    ): OfflineSimilarityRecommendations = withContext(Dispatchers.Default) {
        if (localItems.isEmpty()) return@withContext OfflineSimilarityRecommendations()
        runSuspendCatching { ensureTagIndexLoaded() }
        indexLocalGalleries(localItems)
        val slot = slots[CORPUS_DOWNLOADED]
        slot.lock.withLock {
            OfflineSimilarityEngine.recommendNativeOrFallback(
                corpusId = CORPUS_DOWNLOADED,
                anchorDetail = anchorDetail,
                localItems = localItems,
                localLookup = slot.localLookup,
                preferredTitle = preferredTitle,
                maxSeries = maxSeries,
                maxSimilar = maxSimilar,
                globalCountLookup = globalCountLookup,
                allowNative = isNativeAvailable()
            )
        }
    }

    suspend fun computeLocalEntityHistogram(
        fieldIdx: Int,
        localItems: List<LocalGalleryItem>,
        topK: Int = 50,
        mergeNameSwaps: Boolean = true
    ): List<EntityHistogramEntry> = withContext(Dispatchers.Default) {
        if (localItems.isEmpty() || topK <= 0) return@withContext emptyList()
        val slot = slots[CORPUS_DOWNLOADED]
        slot.lock.withLock {
            indexLocalGalleries(localItems)
            LibraryEntityStatsEngine.computeHistogramNativeOrFallback(
                corpusId = CORPUS_DOWNLOADED,
                fieldIdx = fieldIdx,
                localItems = localItems,
                topK = topK,
                mergeNameSwaps = mergeNameSwaps,
                allowNative = isNativeAvailable()
            )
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
            val queryUtf8 = PlatformFs.normalizeUnicodeNfc(trimmed).encodeToByteArray()
            val (ids, lookup) = slot.lock.withLock {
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
        slot.lock.withLock {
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
            h = h * 31L + (item.detail?.titleEnglish?.hashCode() ?: 0).toLong()
            h = h * 31L + (item.detail?.titleJapanese?.hashCode() ?: 0).toLong()
            h = h * 31L + item.sortArtist.hashCode().toLong()
            h = h * 31L + item.sortGroup.hashCode().toLong()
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
            h = h * 31L + item.searchTitles.hashCode().toLong()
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
                    if (!collected.containsKey(tag.id)) collected[tag.id] = tag
                }
            }
            return collected.values.toList()
        }
    }
}

internal class FallbackGalleryFieldRecord(
    val unionMask: Long,
    val fieldMasks: LongArray,
    val refStarts: IntArray,
    val refCounts: IntArray,
    val maxItemLens: IntArray
)

internal class FallbackGalleryCorpus(
    val ids: IntArray,
    val scores: IntArray,
    val recs: Array<FallbackGalleryFieldRecord>,
    val poolMasks: LongArray,
    val poolOffsets: IntArray,
    val poolLengths: IntArray,
    val poolRefs: IntArray,
    val lowerBytes: ByteArray,
    val rawBytes: ByteArray
) {
    val size: Int get() = ids.size
    val poolSize: Int get() = poolOffsets.size
}

internal object GalleryFuzzyScorer {
    private const val FIELD_COUNT = CompactGalleryCorpus.FIELD_COUNT
    private const val FIELD_TITLE = CompactGalleryCorpus.FIELD_TITLE
    private const val FIELD_ARTIST = CompactGalleryCorpus.FIELD_ARTIST
    private const val FIELD_GROUP = CompactGalleryCorpus.FIELD_GROUP
    private const val FIELD_PARODY = CompactGalleryCorpus.FIELD_PARODY
    private const val FIELD_CHARACTER = CompactGalleryCorpus.FIELD_CHARACTER
    private const val FIELD_CATEGORY = CompactGalleryCorpus.FIELD_CATEGORY
    private const val FIELD_LANGUAGE = CompactGalleryCorpus.FIELD_LANGUAGE
    private const val FIELD_TAG = CompactGalleryCorpus.FIELD_TAG

    private const val MAX_RESULTS = 512
    private const val MAX_CLAUSES = 8
    private const val MAX_FIELD_BYTES = 4096
    private const val ALL_FIELDS_MASK = 0xFF
    private const val DIRECT_ID_SCORE = 1_250_000
    private const val MIN_BASE_SCORE = 520_000
    private const val MIN_HEAP_CAP = 64

    private const val CLAUSE_NEG = 0
    private const val CLAUSE_QUAL = 1
    private const val CLAUSE_FREE = 2

    private val FIELD_WEIGHT_PCT = intArrayOf(118, 104, 102, 98, 98, 86, 84, 82)
    private val FIELD_EVAL_ORDER = intArrayOf(
        FIELD_TITLE,
        FIELD_ARTIST,
        FIELD_GROUP,
        FIELD_PARODY,
        FIELD_CHARACTER,
        FIELD_CATEGORY,
        FIELD_LANGUAGE,
        FIELD_TAG
    )

    private class QueryClause(
        val kind: Int,
        val fieldMask: Int,
        val cacheSlot: Int,
        val pq: HybridFuzzyCore.PreparedQuery
    )

    private class ParsedGalleryQuery(
        val negClauses: List<QueryClause>,
        val qualClauses: List<QueryClause>,
        val freeClauses: List<QueryClause>,
        val freePhrasePq: HybridFuzzyCore.PreparedQuery?,
        val freePhraseCacheSlot: Int,
        val directNumericId: Int,
        val directIdHasHash: Boolean,
        val directIdDigits: Int,
        val allowDirectIdPrefix: Boolean
    )

    private class PoolKey(
        val fieldIdx: Int,
        val lowerText: String
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PoolKey) return false
            return fieldIdx == other.fieldIdx && lowerText == other.lowerText
        }

        override fun hashCode(): Int = fieldIdx * 31 + lowerText.hashCode()
    }

    private fun latin1Key(buf: ByteArray, off: Int, len: Int): String =
        CharArray(len) { idx -> (buf[off + idx].toInt() and 0xFF).toChar() }.concatToString()

    fun prepare(corpus: CompactGalleryCorpus): FallbackGalleryCorpus {
        val n = corpus.size
        val ids = corpus.ids.copyOf()
        val scores = corpus.scores.copyOf()
        val rawSrc = corpus.utf8Data
        val internMap = HashMap<PoolKey, Int>(n * 4)

        var poolCap = (n * 4).coerceAtLeast(64)
        var poolMasks = LongArray(poolCap)
        var poolOffsets = IntArray(poolCap)
        var poolLengths = IntArray(poolCap)
        var poolCount = 0

        var refsCap = (n * 16).coerceAtLeast(128)
        var poolRefs = IntArray(refsCap)
        var refCount = 0

        val lowerBytes = ByteArray(rawSrc.size.coerceAtLeast(1))
        val rawBytes = ByteArray(rawSrc.size.coerceAtLeast(1))
        var outOff = 0

        val recs = Array(n) { i ->
            val fieldMasks = LongArray(FIELD_COUNT)
            val refStarts = IntArray(FIELD_COUNT)
            val refCounts = IntArray(FIELD_COUNT)
            val maxItemLens = IntArray(FIELD_COUNT)
            var unionMask = 0L

            for (f in 0 until FIELD_COUNT) {
                val offIdx = i * FIELD_COUNT + f
                val sOff = corpus.offsets[offIdx]
                val rawEnd = corpus.offsets[offIdx + 1]
                refStarts[f] = refCount
                if (sOff < 0 || rawEnd <= sOff || rawEnd > rawSrc.size) {
                    continue
                }
                val eOff = minOf(rawEnd, sOff + MAX_FIELD_BYTES)
                var pos = sOff
                var fMask = 0L
                var fCnt = 0
                var fMaxLen = 0
                while (pos < eOff) {
                    var segEnd = pos
                    while (segEnd < eOff && (rawSrc[segEnd].toInt() and 0xFF) != '|'.code) segEnd++
                    var tStart = pos
                    while (tStart < segEnd && (rawSrc[tStart].toInt() and 0xFF) <= 32) tStart++
                    var tEnd = segEnd
                    while (tEnd > tStart && (rawSrc[tEnd - 1].toInt() and 0xFF) <= 32) tEnd--
                    val segLen = tEnd - tStart
                    if (segLen > 0) {
                        val foldTmp = ByteArray(segLen)
                        val rawFoldLen = HybridFuzzyCore.foldUtf8Lower(rawSrc, tStart, segLen, foldTmp, 0, segLen)
                        var fStart = 0
                        var fEnd = rawFoldLen
                        while (fStart < fEnd && (foldTmp[fStart].toInt() and 0xFF) <= 32) fStart++
                        while (fEnd > fStart && (foldTmp[fEnd - 1].toInt() and 0xFF) <= 32) fEnd--
                        val foldLen = fEnd - fStart
                        if (foldLen > 0) {
                            val key = PoolKey(f, latin1Key(foldTmp, fStart, foldLen))
                            var poolId = internMap[key]
                            val itemMask: Long
                            if (poolId == null) {
                                poolId = poolCount
                                if (poolCount == poolCap) {
                                    poolCap = poolCap shl 1
                                    poolMasks = poolMasks.copyOf(poolCap)
                                    poolOffsets = poolOffsets.copyOf(poolCap)
                                    poolLengths = poolLengths.copyOf(poolCap)
                                }
                                for (k in 0 until foldLen) {
                                    val fb = foldTmp[fStart + k]
                                    rawBytes[outOff + k] = fb
                                    lowerBytes[outOff + k] = fb
                                }
                                itemMask = HybridFuzzyCore.computeMask(lowerBytes, outOff, foldLen)
                                poolMasks[poolId] = itemMask
                                poolOffsets[poolId] = outOff
                                poolLengths[poolId] = foldLen
                                internMap[key] = poolId
                                outOff += foldLen
                                poolCount++
                            } else {
                                itemMask = poolMasks[poolId]
                            }
                            if (refCount == refsCap) {
                                refsCap = refsCap shl 1
                                poolRefs = poolRefs.copyOf(refsCap)
                            }
                            poolRefs[refCount++] = poolId
                            fMask = fMask or itemMask
                            if (foldLen > fMaxLen) fMaxLen = foldLen
                            fCnt++
                        }
                    }
                    pos = segEnd + 1
                }
                fieldMasks[f] = fMask
                refCounts[f] = fCnt
                maxItemLens[f] = fMaxLen
                unionMask = unionMask or fMask
            }

            FallbackGalleryFieldRecord(
                unionMask = unionMask,
                fieldMasks = fieldMasks,
                refStarts = refStarts,
                refCounts = refCounts,
                maxItemLens = maxItemLens
            )
        }

        return FallbackGalleryCorpus(
            ids = ids,
            scores = scores,
            recs = recs,
            poolMasks = poolMasks.copyOf(poolCount),
            poolOffsets = poolOffsets.copyOf(poolCount),
            poolLengths = poolLengths.copyOf(poolCount),
            poolRefs = poolRefs.copyOf(refCount),
            lowerBytes = lowerBytes.copyOf(outOff),
            rawBytes = rawBytes.copyOf(outOff)
        )
    }

    private fun resolveQualifierMask(prefix: String): Int {
        return when (prefix.lowercase()) {
            "title", "t" -> 1 shl FIELD_TITLE
            "artist", "a" -> 1 shl FIELD_ARTIST
            "group", "g", "circle" -> 1 shl FIELD_GROUP
            "parody", "p" -> 1 shl FIELD_PARODY
            "character", "ch", "c" -> 1 shl FIELD_CHARACTER
            "category", "cat", "type" -> 1 shl FIELD_CATEGORY
            "language", "lang", "l" -> 1 shl FIELD_LANGUAGE
            "tag" -> 1 shl FIELD_TAG
            else -> 0
        }
    }

    private fun querySpaceStep(buf: ByteArray, pos: Int, len: Int): Int {
        val b0 = buf[pos].toInt() and 0xFF
        if (b0 <= 32) return 1
        if (b0 == 0xE3 && pos + 2 < len &&
            (buf[pos + 1].toInt() and 0xFF) == 0x80 &&
            (buf[pos + 2].toInt() and 0xFF) == 0x80
        ) {
            return 3
        }
        return 0
    }

    private fun parseQuery(queryUtf8: ByteArray): ParsedGalleryQuery? {
        if (queryUtf8.isEmpty()) return null
        val neg = ArrayList<QueryClause>(2)
        val qual = ArrayList<QueryClause>(4)
        val free = ArrayList<QueryClause>(4)
        val freePhraseBytes = ArrayList<Byte>(queryUtf8.size)
        var clauseCount = 0
        var i = 0
        val qLen = queryUtf8.size

        while (i < qLen) {
            while (i < qLen) {
                val sp = querySpaceStep(queryUtf8, i, qLen)
                if (sp == 0) break
                i += sp
            }
            if (i >= qLen) break

            var negated = false
            if (queryUtf8[i] == '-'.code.toByte() && i + 1 < qLen &&
                querySpaceStep(queryUtf8, i + 1, qLen) == 0
            ) {
                negated = true
                i++
            }

            var qualified = false
            var fMask = ALL_FIELDS_MASK
            var colonPos = -1
            var k = i
            while (k < qLen) {
                if (querySpaceStep(queryUtf8, k, qLen) != 0) break
                val c = queryUtf8[k].toInt() and 0xFF
                if (c == '"'.code) break
                if (c == ':'.code) {
                    colonPos = k
                    break
                }
                k++
            }
            if (colonPos > i && colonPos + 1 < qLen) {
                val prefix = queryUtf8.decodeToString(startIndex = i, endIndex = colonPos)
                val resolved = resolveQualifierMask(prefix)
                if (resolved != 0) {
                    fMask = resolved
                    qualified = true
                    i = colonPos + 1
                }
            }

            val valStart: Int
            val valEnd: Int
            if (i < qLen && queryUtf8[i] == '"'.code.toByte()) {
                i++
                valStart = i
                while (i < qLen && queryUtf8[i] != '"'.code.toByte()) i++
                valEnd = i
                if (i < qLen && queryUtf8[i] == '"'.code.toByte()) i++
            } else {
                valStart = i
                while (i < qLen && querySpaceStep(queryUtf8, i, qLen) == 0) i++
                valEnd = i
            }

            if (valEnd <= valStart) continue

            val kind = when {
                negated -> CLAUSE_NEG
                qualified -> CLAUSE_QUAL
                else -> CLAUSE_FREE
            }
            if (kind == CLAUSE_FREE) {
                if (freePhraseBytes.isNotEmpty()) freePhraseBytes.add(32.toByte())
                for (p in valStart until valEnd) {
                    if (freePhraseBytes.size >= HybridFuzzyCore.MAX_QUERY_LEN) break
                    freePhraseBytes.add(queryUtf8[p])
                }
            }
            if (kind == CLAUSE_FREE && (valEnd - valStart) == 1 &&
                HybridFuzzyCore.WORD_SEP_LUT[queryUtf8[valStart].toInt() and 0xFF].toInt() != 0
            ) {
                continue
            }
            if (clauseCount >= MAX_CLAUSES) continue

            val valBytes = queryUtf8.copyOfRange(valStart, valEnd)
            val pq = HybridFuzzyCore.prepareQuery(valBytes) ?: continue
            val clause = QueryClause(kind = kind, fieldMask = fMask, cacheSlot = clauseCount, pq = pq)
            clauseCount++
            when (kind) {
                CLAUSE_NEG -> neg.add(clause)
                CLAUSE_QUAL -> qual.add(clause)
                else -> free.add(clause)
            }
        }

        if (neg.isEmpty() && qual.isEmpty() && free.isEmpty()) return null

        val freePhrasePq: HybridFuzzyCore.PreparedQuery?
        val freePhraseSlot: Int
        var directId = -1
        var directIdHasHash = false
        var directIdDigits = 0
        var allowDirectIdPrefix = false
        if (free.size == 1) {
            freePhrasePq = free[0].pq
            freePhraseSlot = free[0].cacheSlot
            if (qual.isEmpty() && neg.isEmpty() && free[0].pq.numericId > 0) {
                directId = free[0].pq.numericId
                directIdHasHash = free[0].pq.len > 1 && free[0].pq.buf[0] == '#'.code.toByte()
                val numStart = if (directIdHasHash) 1 else 0
                directIdDigits = free[0].pq.len - numStart
                allowDirectIdPrefix = directIdDigits > 0 &&
                    free[0].pq.buf[numStart] != '0'.code.toByte() &&
                    (directIdHasHash || directIdDigits >= 3)
            }
        } else if (freePhraseBytes.isNotEmpty()) {
            val arr = ByteArray(freePhraseBytes.size) { freePhraseBytes[it] }
            freePhrasePq = HybridFuzzyCore.prepareQuery(arr)
            freePhraseSlot = MAX_CLAUSES
            if (freePhrasePq != null && qual.isEmpty() && neg.isEmpty() && freePhrasePq.numericId > 0) {
                directId = freePhrasePq.numericId
                directIdHasHash = freePhrasePq.len > 1 && freePhrasePq.buf[0] == '#'.code.toByte()
                val numStart = if (directIdHasHash) 1 else 0
                directIdDigits = freePhrasePq.len - numStart
                allowDirectIdPrefix = directIdDigits > 0 &&
                    freePhrasePq.buf[numStart] != '0'.code.toByte() &&
                    (directIdHasHash || directIdDigits >= 3)
            }
        } else {
            freePhrasePq = null
            freePhraseSlot = MAX_CLAUSES
        }

        return ParsedGalleryQuery(
            negClauses = neg,
            qualClauses = qual,
            freeClauses = free,
            freePhrasePq = freePhrasePq,
            freePhraseCacheSlot = freePhraseSlot,
            directNumericId = directId,
            directIdHasHash = directIdHasHash,
            directIdDigits = directIdDigits,
            allowDirectIdPrefix = allowDirectIdPrefix
        )
    }

    private fun scoreFieldMemoized(
        corpus: FallbackGalleryCorpus,
        rec: FallbackGalleryFieldRecord,
        pq: HybridFuzzyCore.PreparedQuery,
        fieldIdx: Int,
        cacheBase: Int,
        cacheScores: IntArray,
        cacheValid: BooleanArray,
        minRawExclusive: Int
    ): Int {
        val startIdx = rec.refStarts[fieldIdx]
        val cnt = rec.refCounts[fieldIdx]
        if (cnt <= 0) return 0

        val profile = if (fieldIdx == FIELD_TITLE || fieldIdx == FIELD_PARODY) {
            HybridFuzzyCore.PROFILE_LONG_GALLERY
        } else {
            if (pq.len >= 4 && rec.maxItemLens[fieldIdx] + 2 < pq.len) return 0
            HybridFuzzyCore.PROFILE_GALLERY_ENTITY
        }

        var best = 0
        val endIdx = startIdx + cnt
        for (k in startIdx until endIdx) {
            val poolId = corpus.poolRefs[k]
            val slot = cacheBase + poolId
            val scoreVal: Int
            if (cacheValid[slot]) {
                scoreVal = cacheScores[slot]
            } else {
                val itemLen = corpus.poolLengths[poolId]
                if (!HybridFuzzyCore.prefilterPass(pq, corpus.poolMasks[poolId], itemLen, profile)) {
                    scoreVal = 0
                    cacheScores[slot] = 0
                    cacheValid[slot] = true
                } else {
                    val off = corpus.poolOffsets[poolId]
                    val s = HybridFuzzyCore.scoreCandidate(
                        pq = pq,
                        candLower = corpus.lowerBytes,
                        candOff = off,
                        candLen = itemLen,
                        candRaw = null,
                        rawOff = off,
                        profile = profile,
                        minScoreExclusive = minRawExclusive
                    )
                    scoreVal = s
                    if (minRawExclusive == 0 || s > minRawExclusive) {
                        cacheScores[slot] = s
                        cacheValid[slot] = true
                    }
                }
            }
            if (scoreVal > best) {
                best = scoreVal
                if (best >= HybridFuzzyCore.TIER_EXACT) return best
            }
        }
        return best
    }

    private fun matchesExclusion(
        corpus: FallbackGalleryCorpus,
        rec: FallbackGalleryFieldRecord,
        clause: QueryClause,
        cacheScores: IntArray,
        cacheValid: BooleanArray
    ): Boolean {
        if (clause.fieldMask == ALL_FIELDS_MASK) {
            if (!HybridFuzzyCore.prefilterPass(clause.pq, rec.unionMask, 64, HybridFuzzyCore.PROFILE_LONG_GALLERY)) {
                return false
            }
        }
        val threshold = if (clause.pq.tokens.size >= 2) 705_000 else 780_000
        val cacheBase = clause.cacheSlot * corpus.poolSize
        for (f in FIELD_EVAL_ORDER) {
            if ((clause.fieldMask and (1 shl f)) == 0) continue
            if (rec.refCounts[f] <= 0) continue
            if (!HybridFuzzyCore.prefilterPass(clause.pq, rec.fieldMasks[f], rec.maxItemLens[f], HybridFuzzyCore.PROFILE_LONG_GALLERY)) {
                continue
            }
            val minRaw = if (f == FIELD_TITLE) threshold - 1 else 0
            val raw = scoreFieldMemoized(corpus, rec, clause.pq, f, cacheBase, cacheScores, cacheValid, minRaw)
            if (raw >= threshold) return true
        }
        return false
    }

    private fun scoreAcrossFields(
        corpus: FallbackGalleryCorpus,
        rec: FallbackGalleryFieldRecord,
        pq: HybridFuzzyCore.PreparedQuery,
        fieldMaskBits: Int,
        cacheSlot: Int,
        cacheScores: IntArray,
        cacheValid: BooleanArray,
        applyTitlePhraseBonus: Boolean,
        outMatchedField: IntArray
    ): Int {
        var bestWeighted = 0
        var matchedField = -1
        val cacheBase = cacheSlot * corpus.poolSize
        for (f in FIELD_EVAL_ORDER) {
            if ((fieldMaskBits and (1 shl f)) == 0) continue
            if (rec.refCounts[f] <= 0) continue
            val maxFieldWeighted = if (applyTitlePhraseBonus && f == FIELD_TITLE) {
                1_200_000
            } else {
                ((HybridFuzzyCore.TIER_EXACT.toLong() * FIELD_WEIGHT_PCT[f]) / 100L).toInt()
            }
            if (maxFieldWeighted <= bestWeighted) continue
            if (!HybridFuzzyCore.prefilterPass(pq, rec.fieldMasks[f], rec.maxItemLens[f], HybridFuzzyCore.PROFILE_LONG_GALLERY)) {
                continue
            }
            val minRaw = if (f == FIELD_TITLE && bestWeighted > 0 && !applyTitlePhraseBonus) {
                ((bestWeighted.toLong() * 100L) / FIELD_WEIGHT_PCT[FIELD_TITLE]).toInt()
            } else {
                0
            }
            val raw = scoreFieldMemoized(corpus, rec, pq, f, cacheBase, cacheScores, cacheValid, minRaw)
            if (raw <= 0) continue
            var weighted = ((raw.toLong() * FIELD_WEIGHT_PCT[f]) / 100L).toInt()
            if (applyTitlePhraseBonus && f == FIELD_TITLE && raw >= 790_000) {
                weighted = (weighted + 60_000).coerceAtMost(1_200_000)
            }
            if (weighted > bestWeighted) {
                bestWeighted = weighted
                matchedField = f
            }
        }
        outMatchedField[0] = matchedField
        return bestWeighted
    }

    private fun matchNumericIdPrefixDigits(targetPrefix: Int, candId: Int): Int {
        if (targetPrefix <= 0 || candId <= targetPrefix) return 0
        var tmp = candId
        var digits = 0
        while (tmp > 0) {
            digits++
            tmp /= 10
        }
        tmp = candId
        while (tmp > targetPrefix) {
            tmp /= 10
        }
        return if (tmp == targetPrefix) digits else 0
    }

    private fun computeRelativeMinBase(topEffectiveBase: Int): Int {
        val cappedTop = topEffectiveBase.coerceAtMost(1_025_000)
        if (cappedTop >= 850_000) {
            return maxOf(680_000, cappedTop - 300_000)
        }
        if (cappedTop >= 700_000) {
            return 580_000
        }
        return MIN_BASE_SCORE
    }

    fun search(
        corpus: FallbackGalleryCorpus,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray {
        val n = corpus.size
        if (n <= 0 || limit <= 0 || queryUtf8.isEmpty() || corpus.poolSize <= 0) return IntArray(0)
        val parsed = parseQuery(queryUtf8) ?: return IntArray(0)
        val maxResults = minOf(limit, MAX_RESULTS)
        val heapCap = maxResults.coerceAtLeast(MIN_HEAP_CAP).coerceAtMost(MAX_RESULTS)

        val totalCacheCells = corpus.poolSize * (MAX_CLAUSES + 1)
        val cacheScores = IntArray(totalCacheCells)
        val cacheValid = BooleanArray(totalCacheCells)
        val hitFieldOut = IntArray(1)

        val heapScores = IntArray(heapCap)
        val heapTieA = IntArray(heapCap)
        val heapTieB = IntArray(heapCap)
        val heapIds = IntArray(heapCap)
        var heapSize = 0
        var topEffectiveBase = 0

        for (i in 0 until n) {
            val idVal = corpus.ids[i]
            val rec = corpus.recs[i]

            var excluded = false
            for (c in parsed.negClauses) {
                if (matchesExclusion(corpus, rec, c, cacheScores, cacheValid)) {
                    excluded = true
                    break
                }
            }
            if (excluded) continue

            val recencyBoost = corpus.scores[i].coerceIn(0, HybridFuzzyCore.MAX_TIE_BOOST)
            val baseScore: Int

            if (parsed.directNumericId > 0 && idVal == parsed.directNumericId) {
                baseScore = DIRECT_ID_SCORE
            } else if (parsed.allowDirectIdPrefix && parsed.directIdHasHash) {
                val idDigits = matchNumericIdPrefixDigits(parsed.directNumericId, idVal)
                baseScore = if (idDigits > 0) {
                    950_000 + kotlin.math.round(45_000.0 * (parsed.directIdDigits.toDouble() / idDigits.toDouble())).toInt()
                } else {
                    0
                }
            } else if (parsed.qualClauses.isEmpty() && parsed.freeClauses.isEmpty()) {
                baseScore = 600_000
            } else {
                var idPrefixScore = 0
                if (parsed.allowDirectIdPrefix) {
                    val idDigits = matchNumericIdPrefixDigits(parsed.directNumericId, idVal)
                    if (idDigits > 0) {
                        idPrefixScore = 860_000 + kotlin.math.round(60_000.0 * (parsed.directIdDigits.toDouble() / idDigits.toDouble())).toInt()
                    }
                }
                var qualSum = 0
                var failedQual = false
                for (c in parsed.qualClauses) {
                    val s = scoreAcrossFields(
                        corpus, rec, c.pq, c.fieldMask, c.cacheSlot, cacheScores, cacheValid, false, hitFieldOut
                    )
                    if (s <= 0) {
                        failedQual = true
                        break
                    }
                    qualSum += s
                }
                if (failedQual) continue

                if (parsed.freeClauses.isNotEmpty()) {
                    var singlePhraseScore = 0
                    var crossScore = 0
                    val freeCount = parsed.freeClauses.size
                    val phrasePq = parsed.freePhrasePq

                    if (freeCount == 1) {
                        if (phrasePq != null &&
                            HybridFuzzyCore.prefilterPass(phrasePq, rec.unionMask, 64, HybridFuzzyCore.PROFILE_LONG_GALLERY)
                        ) {
                            singlePhraseScore = scoreAcrossFields(
                                corpus, rec, phrasePq, ALL_FIELDS_MASK, parsed.freePhraseCacheSlot,
                                cacheScores, cacheValid, false, hitFieldOut
                            )
                        }
                    } else {
                        var matchedClauses = 0
                        var missedClauses = 0
                        var distinctMask = 0
                        var clauseSum = 0
                        var minClauseScore = Int.MAX_VALUE
                        for (ci in 0 until freeCount) {
                            val c = parsed.freeClauses[ci]
                            if (!HybridFuzzyCore.prefilterPass(c.pq, rec.unionMask, 64, HybridFuzzyCore.PROFILE_LONG_GALLERY)) {
                                if (freeCount <= 4) break
                                missedClauses++
                                if (missedClauses > 1) break
                                continue
                            }
                            val cs = scoreAcrossFields(
                                corpus, rec, c.pq, ALL_FIELDS_MASK, c.cacheSlot, cacheScores, cacheValid, false, hitFieldOut
                            )
                            if (cs > 0) {
                                matchedClauses++
                                clauseSum += cs
                                if (cs < minClauseScore) minClauseScore = cs
                                val hf = hitFieldOut[0]
                                if (hf >= 0) distinctMask = distinctMask or (1 shl hf)
                            } else {
                                if (freeCount <= 4) break
                                missedClauses++
                                if (missedClauses > 1) break
                            }
                        }

                        if (matchedClauses == freeCount) {
                            val avg = clauseSum / freeCount
                            if (minClauseScore < 685_000) {
                                crossScore = (minClauseScore + ((avg - minClauseScore) / 4)).coerceAtMost(675_000)
                            } else {
                                val distinctCount = distinctMask.countOneBits()
                                val synergy = if (distinctCount >= 2) ((distinctCount - 1) * 8_000).coerceAtMost(24_000) else 0
                                crossScore = avg + synergy
                            }
                        } else if (freeCount >= 5 && matchedClauses >= freeCount - 1 && (clauseSum / matchedClauses) >= 680_000) {
                            val rawPartial = (((clauseSum / freeCount).toLong() * 88L) / 100L).toInt()
                            crossScore = if (minClauseScore < 685_000) rawPartial.coerceAtMost(675_000) else rawPartial
                        }

                        if (phrasePq != null &&
                            (freeCount <= 4 || matchedClauses > 0) &&
                            HybridFuzzyCore.prefilterPass(phrasePq, rec.unionMask, 64, HybridFuzzyCore.PROFILE_LONG_GALLERY)
                        ) {
                            singlePhraseScore = scoreAcrossFields(
                                corpus, rec, phrasePq, ALL_FIELDS_MASK, parsed.freePhraseCacheSlot,
                                cacheScores, cacheValid, true, hitFieldOut
                            )
                        }
                    }

                    val bestFree = maxOf(maxOf(crossScore, singlePhraseScore), idPrefixScore)
                    if (bestFree <= 0) continue
                    baseScore = if (parsed.qualClauses.isNotEmpty()) {
                        (qualSum + bestFree) / (parsed.qualClauses.size + 1)
                    } else {
                        bestFree
                    }
                } else {
                    baseScore = qualSum / parsed.qualClauses.size
                }
            }

            if (baseScore < MIN_BASE_SCORE) continue
            val effectiveBase = baseScore.coerceAtMost(1_025_000)
            if (effectiveBase > topEffectiveBase) topEffectiveBase = effectiveBase
            if (baseScore < computeRelativeMinBase(topEffectiveBase)) continue

            val totalScore = baseScore + recencyBoost
            if (heapSize == heapCap && totalScore < heapScores[0]) continue

            val tieA = recencyBoost
            val tieB = i
            if (heapSize < heapCap) {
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

        val sortedScores = IntArray(heapSize)
        val sortedTieA = IntArray(heapSize)
        val sortedIds = IntArray(heapSize)
        var remaining = heapSize
        for (pos in heapSize - 1 downTo 0) {
            sortedScores[pos] = heapScores[0]
            sortedTieA[pos] = heapTieA[0]
            sortedIds[pos] = heapIds[0]
            remaining--
            if (remaining > 0) {
                heapScores[0] = heapScores[remaining]
                heapTieA[0] = heapTieA[remaining]
                heapTieB[0] = heapTieB[remaining]
                heapIds[0] = heapIds[remaining]
                siftDown(heapScores, heapTieA, heapTieB, heapIds, remaining, 0)
            }
        }
        val finalMinBase = computeRelativeMinBase(topEffectiveBase)
        val filtered = IntArray(minOf(heapSize, maxResults))
        var outCount = 0
        for (idx in 0 until heapSize) {
            val entryBase = sortedScores[idx] - sortedTieA[idx]
            if (entryBase < finalMinBase) continue
            filtered[outCount++] = sortedIds[idx]
            if (outCount >= maxResults) break
        }
        return if (outCount == filtered.size) filtered else filtered.copyOf(outCount)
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
