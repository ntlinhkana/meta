package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Ranges
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.tags.HybridFuzzyCore
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.data.tags.QuerySuggestionSpan
import com.kana.meta.data.tags.ScoredTag
import kotlin.math.abs

@Immutable
data class ActiveTypedQueryToken(
    val span: QuerySuggestionSpan,
    val term: String,
    val explicitType: TagType?,
    val excluded: Boolean,
    val trailingFallbackSpan: QuerySuggestionSpan? = null
)

@Immutable
data class TypedTagSuggestion(
    val tag: Tag,
    val excluded: Boolean,
    val replaceSpan: QuerySuggestionSpan
)

@Immutable
data class CombinedQuerySuggestion(
    val compiledQuery: String,
    val displayLabel: String,
    val resolvedTags: List<Tag>
)

@Immutable
data class OnlineRecoveryResult(
    val combinedQuery: CombinedQuerySuggestion?,
    val suggestedTags: List<Tag>
)

@Immutable
data class RemovableQueryClause(
    val rawClause: String,
    val displayLabel: String,
    val remainingQuery: String
)

object OnlineQueryCompiler {
    private val PURE_NUMERIC_REGEX = Regex("""^#?\d+$""")
    private val SIMPLE_SINGLE_WORD_REGEX = Regex("""^[a-z0-9]+$""")
    private val RANGE_PREFIXES = setOf("pages", "uploaded")
    private val KNOWN_TAG_ONLY_CATEGORIES = setOf("artistcg", "western")
    private val EXPLICIT_LANGUAGE_NAMES = setOf("english", "japanese", "chinese", "translated")

    private const val MIN_COMBINED_ENTITY_SCORE = 600_000
    private const val MIN_SINGLE_TOKEN_COMBINED_SCORE = 615_000

    fun resolveQualifierType(prefix: String): TagType? {
        return when (prefix.trim().lowercase()) {
            "a", "artist" -> TagType.ARTIST
            "g", "group", "circle" -> TagType.GROUP
            "p", "parody" -> TagType.PARODY
            "ch", "c", "character" -> TagType.CHARACTER
            "cat", "category", "type" -> TagType.CATEGORY
            "l", "lang", "language" -> TagType.LANGUAGE
            "t", "tag" -> TagType.TAG
            else -> null
        }
    }

    fun typeBadgeLabel(type: TagType): String = when (type) {
        TagType.ARTIST -> "Artist"
        TagType.GROUP -> "Group"
        TagType.PARODY -> "Parody"
        TagType.CHARACTER -> "Character"
        TagType.CATEGORY -> "Category"
        TagType.LANGUAGE -> "Language"
        TagType.TAG -> "Tag"
        TagType.UNKNOWN -> "Tag"
    }

    fun formatCompactCount(count: Int): String = when {
        count <= 0 -> ""
        count >= 1_000_000 -> {
            val tenths = count / 100_000
            if (tenths % 10 == 0) "${tenths / 10}M" else "${tenths / 10}.${tenths % 10}M"
        }
        count >= 10_000 -> "${count / 1_000}k"
        count >= 1_000 -> {
            val tenths = (count / 100)
            if (tenths % 10 == 0) "${tenths / 10}k" else "${tenths / 10}.${tenths % 10}k"
        }
        else -> count.toString()
    }

    fun formatTagForApiV2(tag: Tag, excluded: Boolean = false): String {
        val cleanName = tag.name.trim()
        val lowerName = cleanName.lowercase()
        val effectiveType = if (
            tag.type == TagType.CATEGORY &&
            tag.count <= 0 &&
            lowerName in KNOWN_TAG_ONLY_CATEGORIES
        ) {
            TagType.TAG
        } else {
            tag.type
        }
        val sign = if (excluded) "-" else ""
        val qualifier = if (effectiveType.single.isNotEmpty()) "${effectiveType.single}:" else ""
        val needsQuotes = when (effectiveType) {
            TagType.CATEGORY, TagType.LANGUAGE -> !SIMPLE_SINGLE_WORD_REGEX.matches(lowerName)
            else -> true
        }
        return if (needsQuotes) {
            "$sign$qualifier\"$cleanName\""
        } else {
            "$sign$qualifier$cleanName"
        }
    }

    fun parseManageTagsQualifier(rawQuery: String): Pair<TagType?, String> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return null to ""
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) return null to trimmed
        val prefix = trimmed.substring(0, colonIdx)
        if (prefix.any { it.isWhitespace() }) return null to trimmed
        val type = resolveQualifierType(prefix) ?: return null to trimmed
        val value = trimmed.substring(colonIdx + 1).trim().removeSurrounding("\"").trim()
        return type to value
    }

    fun parseActiveSearchToken(rawQuery: String): ActiveTypedQueryToken? {
        if (rawQuery.isBlank()) return null
        var start = 0
        while (start < rawQuery.length && rawQuery[start].isWhitespace()) start++
        var end = rawQuery.length
        while (end > start && rawQuery[end - 1].isWhitespace()) end--
        if (end <= start) return null

        val trimmed = rawQuery.substring(start, end)
        if (GalleryCodeJumpPolicy.parseDirectGalleryCode(trimmed) != null) return null
        if (PURE_NUMERIC_REGEX.matches(trimmed)) return null

        val tokens = tokenizeSpans(rawQuery, start, end)
        if (tokens.isEmpty()) return null

        val last = tokens.last()
        val lastQualified = parseStructuredSegment(last.text)
        if (lastQualified != null) {
            if (lastQualified.isRange) return null
            if (lastQualified.isClosedQuoted) return null
            val term = lastQualified.value.trim()
            if (term.length < 2 || PURE_NUMERIC_REGEX.matches(term)) return null
            return ActiveTypedQueryToken(
                span = QuerySuggestionSpan(last.text, last.start, last.end),
                term = term,
                explicitType = lastQualified.type,
                excluded = lastQualified.excluded,
                trailingFallbackSpan = null
            )
        }

        if (tokens.size >= 2) {
            var qualIdx = -1
            for (i in tokens.lastIndex downTo 0) {
                val seg = parseStructuredSegment(tokens[i].text)
                if (seg != null) {
                    if (!seg.isRange && !seg.isClosedQuoted && !tokens[i].text.contains('"')) {
                        qualIdx = i
                    }
                    break
                }
            }
            if (qualIdx >= 0) {
                val head = parseStructuredSegment(tokens[qualIdx].text)
                if (head != null && head.type != null) {
                    val spanStart = tokens[qualIdx].start
                    val rawCombined = rawQuery.substring(spanStart, end)
                    val colonPos = rawCombined.indexOf(':')
                    val combinedValue = rawCombined.substring(colonPos + 1).trim()
                    if (combinedValue.length >= 2 && !PURE_NUMERIC_REGEX.matches(combinedValue)) {
                        return ActiveTypedQueryToken(
                            span = QuerySuggestionSpan(rawCombined, spanStart, end),
                            term = combinedValue,
                            explicitType = head.type,
                            excluded = head.excluded,
                            trailingFallbackSpan = null
                        )
                    }
                }
            }
        }

        if (last.text.startsWith("-") && last.text.length >= 3) {
            val bare = last.text.substring(1).trim()
            if (!bare.contains(':') && !bare.contains('"') && !PURE_NUMERIC_REGEX.matches(bare)) {
                return ActiveTypedQueryToken(
                    span = QuerySuggestionSpan(last.text, last.start, last.end),
                    term = bare,
                    explicitType = null,
                    excluded = true,
                    trailingFallbackSpan = null
                )
            }
        }

        var freeRunStartIdx = tokens.size
        for (i in tokens.lastIndex downTo 0) {
            val t = tokens[i].text
            if (parseStructuredSegment(t) != null || t.contains('"') || t.startsWith("-")) break
            freeRunStartIdx = i
        }
        if (freeRunStartIdx >= tokens.size) return null

        val runStart = tokens[freeRunStartIdx].start
        val fullText = rawQuery.substring(runStart, end).trim()
        if (fullText.length < 2 || PURE_NUMERIC_REGEX.matches(fullText)) return null
        val trailing = if (freeRunStartIdx < tokens.lastIndex && last.text.length >= 2 && !PURE_NUMERIC_REGEX.matches(last.text)) {
            QuerySuggestionSpan(last.text, last.start, last.end)
        } else {
            null
        }
        return ActiveTypedQueryToken(
            span = QuerySuggestionSpan(fullText, runStart, end),
            term = fullText,
            explicitType = null,
            excluded = false,
            trailingFallbackSpan = trailing
        )
    }

    suspend fun searchTypedSuggestions(
        rawQuery: String,
        tagSearchIndex: PascalTagSearchIndex,
        limit: Int = 10
    ): List<TypedTagSuggestion> {
        if (limit <= 0) return emptyList()
        val parsed = parseActiveSearchToken(rawQuery) ?: return emptyList()

        val primaryHits = queryWithCategoryFallback(
            term = parsed.term,
            explicitType = parsed.explicitType,
            tagSearchIndex = tagSearchIndex,
            limit = limit
        )
        if (primaryHits.isNotEmpty()) {
            return primaryHits.map { tag ->
                TypedTagSuggestion(
                    tag = tag,
                    excluded = parsed.excluded,
                    replaceSpan = parsed.span
                )
            }
        }

        val trailing = parsed.trailingFallbackSpan
        if (trailing != null) {
            val trailingHits = tagSearchIndex.searchTags(
                query = trailing.term,
                type = null,
                minCount = 1,
                limit = limit
            )
            if (trailingHits.isNotEmpty()) {
                return trailingHits.map { tag ->
                    TypedTagSuggestion(
                        tag = tag,
                        excluded = false,
                        replaceSpan = trailing
                    )
                }
            }
        }
        return emptyList()
    }

    fun normalizeExplicitQualifiers(rawQuery: String): String {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return ""
        val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
        if (tokens.isEmpty()) return trimmed
        val out = ArrayList<String>(tokens.size)
        for (tok in tokens) {
            val seg = parseStructuredSegment(tok.text)
            if (seg == null || seg.isRange || seg.type == null) {
                out.add(tok.text)
            } else {
                val value = seg.value.trim()
                if (value.isEmpty()) {
                    out.add(tok.text)
                } else {
                    val lower = value.lowercase()
                    val effectiveType = if (seg.type == TagType.CATEGORY && lower in KNOWN_TAG_ONLY_CATEGORIES) {
                        TagType.TAG
                    } else {
                        seg.type
                    }
                    val synthetic = Tag(
                        id = 0,
                        name = value,
                        count = 1,
                        type = effectiveType
                    )
                    out.add(formatTagForApiV2(synthetic, excluded = seg.excluded))
                }
            }
        }
        return out.joinToString(" ")
    }

    fun resolveKnownLanguageTagId(rawName: String): Int {
        return when (rawName.trim().lowercase()) {
            "english" -> SpecialTagIds.LANGUAGE_ENGLISH
            "japanese" -> SpecialTagIds.LANGUAGE_JAPANESE
            "chinese" -> SpecialTagIds.LANGUAGE_CHINESE
            else -> 0
        }
    }

    fun extractSinglePositiveTagClause(
        rawQuery: String,
        extraTags: List<Tag> = emptyList(),
        ranges: Ranges? = null
    ): Pair<TagType, String>? {
        if (extraTags.isNotEmpty()) return null
        if (ranges != null && !ranges.isDefault) return null
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return null
        val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
        if (tokens.size != 1) return null
        val rawTok = tokens[0].text
        val seg = parseStructuredSegment(rawTok) ?: return null
        if (seg.excluded || seg.isRange || seg.type == null) return null
        if (rawTok.contains('"') && !seg.isClosedQuoted) return null
        val value = seg.value.trim()
        if (value.isEmpty()) return null
        val lower = value.lowercase()
        val effectiveType = if (seg.type == TagType.CATEGORY && lower in KNOWN_TAG_ONLY_CATEGORIES) {
            TagType.TAG
        } else {
            seg.type
        }
        return effectiveType to value
    }

    fun tryExtractSinglePositiveTagOffload(
        rawQuery: String,
        extraTags: List<Tag> = emptyList(),
        ranges: Ranges? = null,
        tagIdLookup: (TagType, String) -> Int
    ): Int? {
        val (type, value) = extractSinglePositiveTagClause(rawQuery, extraTags, ranges) ?: return null
        if (type == TagType.LANGUAGE) {
            val known = resolveKnownLanguageTagId(value)
            if (known > 0) return known
        }
        return tagIdLookup(type, value).takeIf { it > 0 }
    }

    fun hasExplicitLanguageClause(rawQuery: String): Boolean {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return false
        val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
        for (tok in tokens) {
            val seg = parseStructuredSegment(tok.text)
            if (seg != null && seg.type == TagType.LANGUAGE && seg.value.isNotBlank()) {
                return true
            }
            val bare = tok.text.removePrefix("-").removeSurrounding("\"").trim().lowercase()
            if (bare in EXPLICIT_LANGUAGE_NAMES) {
                return true
            }
        }
        return false
    }

    fun resolveEffectiveFeedLanguage(
        rawQuery: String,
        configuredFeedLanguage: Language,
        applyGlobalFeedLanguage: Boolean
    ): Language {
        if (!applyGlobalFeedLanguage || configuredFeedLanguage == Language.ALL || configuredFeedLanguage == Language.UNKNOWN) {
            return Language.ALL
        }
        return if (hasExplicitLanguageClause(rawQuery)) {
            Language.ALL
        } else {
            configuredFeedLanguage
        }
    }

    fun extractPositiveExplicitTagNames(rawQuery: String): Set<String> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptySet()
        val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
        if (tokens.isEmpty()) return emptySet()
        val out = LinkedHashSet<String>()
        val freeWords = ArrayList<String>()
        for (tok in tokens) {
            val seg = parseStructuredSegment(tok.text)
            if (seg != null) {
                if (!seg.excluded && !seg.isRange) {
                    val v = seg.value.trim().lowercase()
                    if (v.isNotEmpty()) out.add(v)
                }
            } else if (!tok.text.startsWith("-")) {
                val cleaned = tok.text.removeSurrounding("\"").trim().lowercase()
                if (cleaned.isNotEmpty()) {
                    out.add(cleaned)
                    freeWords.add(cleaned)
                }
            }
        }
        if (freeWords.size >= 2) {
            out.add(freeWords.joinToString(" "))
        }
        return out
    }

    fun splitRemovableQueryClauses(rawQuery: String): List<RemovableQueryClause> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptyList()
        val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
        if (tokens.size < 2) return emptyList()
        val out = ArrayList<RemovableQueryClause>(tokens.size)
        for (i in tokens.indices) {
            val tok = tokens[i]
            val remaining = buildString {
                for (j in tokens.indices) {
                    if (j == i) continue
                    if (isNotEmpty()) append(' ')
                    append(tokens[j].text)
                }
            }.trim()
            if (remaining.isEmpty()) continue
            val seg = parseStructuredSegment(tok.text)
            val label = when {
                seg != null && seg.isRange -> tok.text
                seg != null && seg.type != null -> {
                    val sign = if (seg.excluded) "−" else ""
                    "$sign${typeBadgeLabel(seg.type)}: ${seg.value.trim()}"
                }
                tok.text.startsWith("-") -> "−${tok.text.substring(1).removeSurrounding("\"")}"
                else -> tok.text.removeSurrounding("\"")
            }
            out.add(
                RemovableQueryClause(
                    rawClause = tok.text,
                    displayLabel = label,
                    remainingQuery = remaining
                )
            )
        }
        return out
    }

    suspend fun buildZeroResultRecovery(
        rawQuery: String,
        tagSearchIndex: PascalTagSearchIndex,
        limit: Int = 6
    ): OnlineRecoveryResult {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty() || GalleryCodeJumpPolicy.parseDirectGalleryCode(trimmed) != null || PURE_NUMERIC_REGEX.matches(trimmed)) {
            return OnlineRecoveryResult(combinedQuery = null, suggestedTags = emptyList())
        }

        val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
        if (tokens.isEmpty()) {
            return OnlineRecoveryResult(combinedQuery = null, suggestedTags = emptyList())
        }

        val suggestedById = LinkedHashMap<Int, Tag>(limit * 2)
        val compiledParts = ArrayList<String>(tokens.size)
        val combinedResolvedTags = ArrayList<Tag>(tokens.size)
        var changedCount = 0

        var idx = 0
        while (idx < tokens.size) {
            val tok = tokens[idx]
            val seg = parseStructuredSegment(tok.text)
            if (seg != null) {
                if (seg.isRange) {
                    compiledParts.add(tok.text)
                    idx++
                    continue
                }
                val cleanVal = seg.value.trim()
                if (cleanVal.length >= 2 && !PURE_NUMERIC_REGEX.matches(cleanVal)) {
                    val hits = queryWithCategoryFallbackScored(
                        term = cleanVal,
                        explicitType = seg.type,
                        tagSearchIndex = tagSearchIndex,
                        limit = limit
                    )
                    for (st in hits) {
                        if (suggestedById.size < limit && !suggestedById.containsKey(st.tag.id)) {
                            suggestedById[st.tag.id] = st.tag
                        }
                    }
                    val best = pickBestHighConfidenceMatch(
                        phrase = cleanVal,
                        candidates = hits,
                        minScore = MIN_COMBINED_ENTITY_SCORE,
                        allowLongerCanonical = true
                    )
                    if (best != null) {
                        val formatted = formatTagForApiV2(best, excluded = seg.excluded)
                        compiledParts.add(formatted)
                        combinedResolvedTags.add(best)
                        if (!formatted.equals(tok.text, ignoreCase = true)) {
                            changedCount++
                        }
                    } else {
                        compiledParts.add(tok.text)
                    }
                } else {
                    compiledParts.add(tok.text)
                }
                idx++
                continue
            }

            if (tok.text.startsWith("-") && tok.text.length >= 3) {
                val bare = tok.text.substring(1).trim()
                val hits = tagSearchIndex.searchTagsWithScores(query = bare, type = null, minCount = 1, limit = limit)
                for (st in hits) {
                    if (suggestedById.size < limit && !suggestedById.containsKey(st.tag.id)) {
                        suggestedById[st.tag.id] = st.tag
                    }
                }
                val best = pickBestHighConfidenceMatch(
                    phrase = bare,
                    candidates = hits,
                    minScore = MIN_SINGLE_TOKEN_COMBINED_SCORE
                )
                if (best != null) {
                    val formatted = formatTagForApiV2(best, excluded = true)
                    compiledParts.add(formatted)
                    combinedResolvedTags.add(best)
                    changedCount++
                } else {
                    compiledParts.add(tok.text)
                }
                idx++
                continue
            }

            var runEnd = idx
            while (runEnd < tokens.size) {
                val t = tokens[runEnd].text
                if (parseStructuredSegment(t) != null || t.startsWith("-")) break
                runEnd++
            }

            val runTokens = tokens.subList(idx, runEnd)
            val fullRunPhrase = runTokens.joinToString(" ") { it.text.replace("\"", "") }.trim()
            if (runTokens.size >= 2 && fullRunPhrase.length >= 3) {
                val wholeHits = tagSearchIndex.searchTags(
                    query = fullRunPhrase,
                    type = null,
                    minCount = 1,
                    limit = limit
                )
                for (t in wholeHits) {
                    if (suggestedById.size < limit && !suggestedById.containsKey(t.id)) {
                        suggestedById[t.id] = t
                    }
                }
            }

            var rIdx = 0
            while (rIdx < runTokens.size) {
                var matchedMulti = false
                val maxWindow = minOf(3, runTokens.size - rIdx)
                for (win in maxWindow downTo 2) {
                    val phrase = (rIdx until (rIdx + win))
                        .joinToString(" ") { runTokens[it].text.replace("\"", "") }
                        .trim()
                    if (phrase.length < 4 || PURE_NUMERIC_REGEX.matches(phrase)) continue
                    val hits = tagSearchIndex.searchTagsWithScores(query = phrase, type = null, minCount = 1, limit = 6)
                    for (st in hits) {
                        if (suggestedById.size < limit && !suggestedById.containsKey(st.tag.id)) {
                            suggestedById[st.tag.id] = st.tag
                        }
                    }
                    val best = pickBestHighConfidenceMatch(
                        phrase = phrase,
                        candidates = hits,
                        minScore = MIN_COMBINED_ENTITY_SCORE,
                        requireMultiWordCandidate = true
                    )
                    if (best != null) {
                        compiledParts.add(formatTagForApiV2(best, excluded = false))
                        combinedResolvedTags.add(best)
                        changedCount++
                        rIdx += win
                        matchedMulti = true
                        break
                    }
                }
                if (matchedMulti) continue

                val wordRaw = runTokens[rIdx].text
                val wordClean = wordRaw.replace("\"", "").trim()
                if (wordClean.length >= 3 && !PURE_NUMERIC_REGEX.matches(wordClean)) {
                    val hits = tagSearchIndex.searchTagsWithScores(query = wordClean, type = null, minCount = 1, limit = 6)
                    for (st in hits) {
                        if (suggestedById.size < limit && !suggestedById.containsKey(st.tag.id)) {
                            suggestedById[st.tag.id] = st.tag
                        }
                    }
                    val best = pickBestHighConfidenceMatch(
                        phrase = wordClean,
                        candidates = hits,
                        minScore = MIN_SINGLE_TOKEN_COMBINED_SCORE,
                        requireSingleWordOrExact = true
                    )
                    if (best != null) {
                        compiledParts.add(formatTagForApiV2(best, excluded = false))
                        combinedResolvedTags.add(best)
                        changedCount++
                    } else {
                        compiledParts.add(wordRaw)
                    }
                } else {
                    compiledParts.add(wordRaw)
                }
                rIdx++
            }
            idx = runEnd
        }

        if (suggestedById.size < limit) {
            val fallbackTags = PascalGallerySearchIndex.suggestDidYouMeanTags(
                rawQuery = trimmed,
                tagSearchIndex = tagSearchIndex,
                limit = limit
            )
            for (t in fallbackTags) {
                if (suggestedById.size >= limit) break
                if (!suggestedById.containsKey(t.id)) suggestedById[t.id] = t
            }
        }

        val compiledQuery = compiledParts.joinToString(" ").trim()
        val combined = if (
            changedCount > 0 &&
            combinedResolvedTags.isNotEmpty() &&
            compiledQuery.isNotEmpty() &&
            !compiledQuery.equals(trimmed, ignoreCase = true)
        ) {
            CombinedQuerySuggestion(
                compiledQuery = compiledQuery,
                displayLabel = compiledQuery,
                resolvedTags = combinedResolvedTags.distinctBy { it.id }
            )
        } else {
            null
        }

        return OnlineRecoveryResult(
            combinedQuery = combined,
            suggestedTags = suggestedById.values.take(limit)
        )
    }

    private suspend fun queryWithCategoryFallback(
        term: String,
        explicitType: TagType?,
        tagSearchIndex: PascalTagSearchIndex,
        limit: Int
    ): List<Tag> {
        val primary = tagSearchIndex.searchTags(
            query = term,
            type = explicitType,
            minCount = 1,
            limit = limit
        )
        if (primary.isNotEmpty() || explicitType != TagType.CATEGORY) {
            return primary
        }
        return tagSearchIndex.searchTags(
            query = term,
            type = TagType.TAG,
            minCount = 1,
            limit = limit
        )
    }

    private suspend fun queryWithCategoryFallbackScored(
        term: String,
        explicitType: TagType?,
        tagSearchIndex: PascalTagSearchIndex,
        limit: Int
    ): List<ScoredTag> {
        val primary = tagSearchIndex.searchTagsWithScores(
            query = term,
            type = explicitType,
            minCount = 1,
            limit = limit
        )
        if (primary.isNotEmpty() || explicitType != TagType.CATEGORY) {
            return primary
        }
        return tagSearchIndex.searchTagsWithScores(
            query = term,
            type = TagType.TAG,
            minCount = 1,
            limit = limit
        )
    }

    private fun pickBestHighConfidenceMatch(
        phrase: String,
        candidates: List<ScoredTag>,
        minScore: Int,
        requireMultiWordCandidate: Boolean = false,
        requireSingleWordOrExact: Boolean = false,
        allowLongerCanonical: Boolean = false
    ): Tag? {
        if (candidates.isEmpty()) return null
        val trimmedPhrase = phrase.trim()
        if (trimmedPhrase.isEmpty()) return null
        val phraseWords = countAlphaNumWords(trimmedPhrase)
        val phraseLen = trimmedPhrase.length
        var bestTag: Tag? = null
        var bestScore = 0
        var bestCount = -1
        for (scored in candidates) {
            val tag = scored.tag
            if (tag.count <= 0) continue
            val candName = tag.name.trim()
            if (candName.isEmpty()) continue
            val candWords = countAlphaNumWords(candName)
            if (requireMultiWordCandidate && candWords < 2) continue
            if (requireSingleWordOrExact && candWords > 1 && !candName.equals(trimmedPhrase, ignoreCase = true)) continue

            val score = scored.baseScore
            val isEligible = if (allowLongerCanonical) {
                score >= minScore
            } else {
                score >= HybridFuzzyCore.TIER_EXACT ||
                    (score > HybridFuzzyCore.TIER_WORD_BOUNDARY_MAX && candWords == phraseWords && abs(candName.length - phraseLen) <= 2) ||
                    (score in 660_000..HybridFuzzyCore.TIER_TOKEN_SET_MAX && candWords == phraseWords) ||
                    (score in 560_000..HybridFuzzyCore.TIER_OSA_TYPO_MAX && abs(candName.length - phraseLen) <= 2)
            }
            if (!isEligible || score < minScore) continue

            val isBetter = when {
                bestTag == null -> true
                score != bestScore -> score > bestScore
                else -> tag.count > bestCount
            }
            if (isBetter) {
                bestTag = tag
                bestScore = score
                bestCount = tag.count
            }
        }
        return bestTag
    }

    private fun countAlphaNumWords(text: String): Int {
        var count = 0
        var inWord = false
        for (ch in text) {
            val sep = ch.code < 256 && HybridFuzzyCore.WORD_SEP_LUT[ch.code].toInt() != 0
            if (sep) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                count++
            }
        }
        return count
    }

    private class RawToken(
        val text: String,
        val start: Int,
        val end: Int
    )

    private class StructuredSegment(
        val excluded: Boolean,
        val type: TagType?,
        val isRange: Boolean,
        val value: String,
        val isClosedQuoted: Boolean
    )

    private fun tokenizeSpans(raw: String, start: Int, end: Int): List<RawToken> {
        val out = ArrayList<RawToken>(8)
        var i = start
        while (i < end) {
            while (i < end && raw[i].isWhitespace()) i++
            if (i >= end) break
            val tokStart = i
            var inQuotes = false
            while (i < end) {
                val c = raw[i]
                if (c == '"') {
                    inQuotes = !inQuotes
                    i++
                } else if (!inQuotes && c.isWhitespace()) {
                    break
                } else {
                    i++
                }
            }
            out.add(RawToken(raw.substring(tokStart, i), tokStart, i))
        }
        return out
    }

    private fun parseStructuredSegment(token: String): StructuredSegment? {
        if (token.isEmpty()) return null
        var idx = 0
        var excluded = false
        if (token[0] == '-' && token.length > 1) {
            excluded = true
            idx = 1
        }
        val colonIdx = token.indexOf(':', idx)
        if (colonIdx <= idx) return null
        val prefix = token.substring(idx, colonIdx).lowercase()
        if (prefix in RANGE_PREFIXES) {
            return StructuredSegment(
                excluded = excluded,
                type = null,
                isRange = true,
                value = token.substring(colonIdx + 1),
                isClosedQuoted = false
            )
        }
        val type = resolveQualifierType(prefix) ?: return null
        val rawVal = token.substring(colonIdx + 1)
        val closedQuoted = rawVal.length >= 2 && rawVal.startsWith("\"") && rawVal.endsWith("\"")
        val unquoted = if (rawVal.startsWith("\"")) {
            if (closedQuoted) rawVal.substring(1, rawVal.length - 1) else rawVal.substring(1)
        } else {
            rawVal
        }
        return StructuredSegment(
            excluded = excluded,
            type = type,
            isRange = false,
            value = unquoted,
            isClosedQuoted = closedQuoted
        )
    }
}
