package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Ranges
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.data.tags.QuerySuggestionSpan
import com.kana.meta.data.tags.ScoredTag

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

data class QueryRawToken(
    val text: String,
    val start: Int,
    val end: Int
)

data class StructuredQuerySegment(
    val excluded: Boolean,
    val type: TagType?,
    val isRange: Boolean,
    val value: String,
    val isClosedQuoted: Boolean
)

object OnlineQueryCompiler {

    fun resolveQualifierType(prefix: String): TagType? =
        OnlineQueryCoreEngine.resolveQualifierType(prefix)

    fun typeBadgeLabel(type: TagType): String =
        OnlineQueryCoreEngine.typeBadgeLabel(type)

    fun formatCompactCount(count: Int): String =
        OnlineQueryCoreEngine.formatCompactCount(count)

    fun formatTagForApiV2(tag: Tag, excluded: Boolean = false): String =
        OnlineQueryCoreEngine.formatTagForApiV2(tag, excluded)

    fun parseManageTagsQualifier(rawQuery: String): Pair<TagType?, String> =
        OnlineQueryCoreEngine.parseManageTagsQualifier(rawQuery)

    fun parseActiveSearchToken(rawQuery: String): ActiveTypedQueryToken? =
        OnlineQueryCoreEngine.parseActiveSearchToken(rawQuery)

    suspend fun searchTypedSuggestions(
        rawQuery: String,
        tagSearchIndex: PascalTagSearchIndex,
        limit: Int = 10
    ): List<TypedTagSuggestion> {
        if (limit <= 0) return emptyList()
        val parsed = OnlineQueryCoreEngine.parseActiveSearchToken(rawQuery) ?: return emptyList()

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

    fun normalizeExplicitQualifiers(rawQuery: String): String =
        OnlineQueryCoreEngine.normalizeExplicitQualifiers(rawQuery)

    fun resolveKnownLanguageTagId(rawName: String): Int =
        OnlineQueryCoreEngine.resolveKnownLanguageTagId(rawName)

    fun extractSinglePositiveTagClause(
        rawQuery: String,
        extraTags: List<Tag> = emptyList(),
        ranges: Ranges? = null
    ): Pair<TagType, String>? =
        OnlineQueryCoreEngine.extractSinglePositiveTagClause(rawQuery, extraTags, ranges)

    fun tryExtractSinglePositiveTagOffload(
        rawQuery: String,
        extraTags: List<Tag> = emptyList(),
        ranges: Ranges? = null,
        tagIdLookup: (TagType, String) -> Int
    ): Int? =
        OnlineQueryCoreEngine.tryExtractSinglePositiveTagOffload(rawQuery, extraTags, ranges, tagIdLookup)

    fun hasExplicitLanguageClause(rawQuery: String): Boolean =
        OnlineQueryCoreEngine.hasExplicitLanguageClause(rawQuery)

    fun resolveEffectiveFeedLanguage(
        rawQuery: String,
        configuredFeedLanguage: Language,
        applyGlobalFeedLanguage: Boolean
    ): Language =
        OnlineQueryCoreEngine.resolveEffectiveFeedLanguage(rawQuery, configuredFeedLanguage, applyGlobalFeedLanguage)

    fun extractPositiveExplicitTagNames(rawQuery: String): Set<String> =
        OnlineQueryCoreEngine.extractPositiveExplicitTagNames(rawQuery)

    fun splitRemovableQueryClauses(rawQuery: String): List<RemovableQueryClause> =
        OnlineQueryCoreEngine.splitRemovableQueryClauses(rawQuery)

    suspend fun buildZeroResultRecovery(
        rawQuery: String,
        tagSearchIndex: PascalTagSearchIndex,
        limit: Int = 6
    ): OnlineRecoveryResult {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty() || GalleryCodeJumpPolicy.parseDirectGalleryCode(trimmed) != null || OnlineQueryCoreEngine.isPureNumeric(trimmed)) {
            return OnlineRecoveryResult(combinedQuery = null, suggestedTags = emptyList())
        }

        val tokens = OnlineQueryCoreEngine.tokenizeSpans(trimmed, 0, trimmed.length)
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
            val seg = OnlineQueryCoreEngine.parseStructuredSegment(tok.text)
            if (seg != null) {
                if (seg.isRange) {
                    compiledParts.add(tok.text)
                    idx++
                    continue
                }
                val cleanVal = seg.value.trim()
                if (cleanVal.length >= 2 && !OnlineQueryCoreEngine.isPureNumeric(cleanVal)) {
                    val hits = queryWithCategoryFallbackScored(
                        term = cleanVal,
                        explicitType = seg.type,
                        tagSearchIndex = tagSearchIndex,
                        limit = limit
                    )
                    for (st in hits) {
                        if (suggestedById.size < limit) suggestedById.putIfAbsent(st.tag.id, st.tag)
                    }
                    val best = OnlineQueryCoreEngine.pickBestHighConfidenceMatch(
                        phrase = cleanVal,
                        candidates = hits,
                        minScore = OnlineQueryCoreEngine.MIN_COMBINED_ENTITY_SCORE,
                        allowLongerCanonical = true
                    )
                    if (best != null) {
                        val formatted = OnlineQueryCoreEngine.formatTagForApiV2(best, excluded = seg.excluded)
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
                    if (suggestedById.size < limit) suggestedById.putIfAbsent(st.tag.id, st.tag)
                }
                val best = OnlineQueryCoreEngine.pickBestHighConfidenceMatch(
                    phrase = bare,
                    candidates = hits,
                    minScore = OnlineQueryCoreEngine.MIN_SINGLE_TOKEN_COMBINED_SCORE
                )
                if (best != null) {
                    val formatted = OnlineQueryCoreEngine.formatTagForApiV2(best, excluded = true)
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
                if (OnlineQueryCoreEngine.parseStructuredSegment(t) != null || t.startsWith("-")) break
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
                    if (suggestedById.size < limit) suggestedById.putIfAbsent(t.id, t)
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
                    if (phrase.length < 4 || OnlineQueryCoreEngine.isPureNumeric(phrase)) continue
                    val hits = tagSearchIndex.searchTagsWithScores(query = phrase, type = null, minCount = 1, limit = 6)
                    for (st in hits) {
                        if (suggestedById.size < limit) suggestedById.putIfAbsent(st.tag.id, st.tag)
                    }
                    val best = OnlineQueryCoreEngine.pickBestHighConfidenceMatch(
                        phrase = phrase,
                        candidates = hits,
                        minScore = OnlineQueryCoreEngine.MIN_COMBINED_ENTITY_SCORE,
                        requireMultiWordCandidate = true
                    )
                    if (best != null) {
                        compiledParts.add(OnlineQueryCoreEngine.formatTagForApiV2(best, excluded = false))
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
                if (wordClean.length >= 3 && !OnlineQueryCoreEngine.isPureNumeric(wordClean)) {
                    val hits = tagSearchIndex.searchTagsWithScores(query = wordClean, type = null, minCount = 1, limit = 6)
                    for (st in hits) {
                        if (suggestedById.size < limit) suggestedById.putIfAbsent(st.tag.id, st.tag)
                    }
                    val best = OnlineQueryCoreEngine.pickBestHighConfidenceMatch(
                        phrase = wordClean,
                        candidates = hits,
                        minScore = OnlineQueryCoreEngine.MIN_SINGLE_TOKEN_COMBINED_SCORE,
                        requireSingleWordOrExact = true
                    )
                    if (best != null) {
                        compiledParts.add(OnlineQueryCoreEngine.formatTagForApiV2(best, excluded = false))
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
                suggestedById.putIfAbsent(t.id, t)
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
}
