package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Ranges
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.tags.QuerySuggestionSpan
import com.kana.meta.data.tags.ScoredTag
import com.kana.meta.scalacore.query.QueryFacade

object OnlineQueryCoreEngine {
    const val MIN_COMBINED_ENTITY_SCORE: Int = 600_000
    const val MIN_SINGLE_TOKEN_COMBINED_SCORE: Int = 615_000

    private fun languageFromOrd(ord: Int): Language = when (ord) {
        0 -> Language.ENGLISH
        1 -> Language.CHINESE
        2 -> Language.JAPANESE
        3 -> Language.ALL
        else -> Language.UNKNOWN
    }

    fun isPureNumeric(text: String): Boolean = QueryFacade.isPureNumeric(text)

    fun resolveQualifierType(prefix: String): TagType? {
        val id = QueryFacade.resolveQualifierTypeId(prefix)
        return if (id >= 0) TagType.fromId(id) else null
    }

    fun typeBadgeLabel(type: TagType): String = QueryFacade.typeBadgeLabel(type.id)

    fun formatCompactCount(count: Int): String = QueryFacade.formatCompactCount(count)

    fun formatTagForApiV2(tag: Tag, excluded: Boolean = false): String =
        QueryFacade.formatTagForApiV2(tag.type.id, tag.name, tag.count, excluded)

    fun parseManageTagsQualifier(rawQuery: String): Pair<TagType?, String> {
        val dto = QueryFacade.parseManageTagsQualifier(rawQuery)
        val type = if (dto.tagTypeId >= 0) TagType.fromId(dto.tagTypeId) else null
        return type to dto.value
    }

    fun parseActiveSearchToken(rawQuery: String): ActiveTypedQueryToken? {
        val dto = QueryFacade.parseActiveSearchToken(rawQuery) ?: return null
        val explicitType = if (dto.explicitTypeId >= 0) TagType.fromId(dto.explicitTypeId) else null
        val trailing = if (dto.hasTrailingFallback) {
            QuerySuggestionSpan(dto.trailingTerm, dto.trailingStart, dto.trailingEnd)
        } else {
            null
        }
        return ActiveTypedQueryToken(
            span = QuerySuggestionSpan(dto.spanTerm, dto.spanStart, dto.spanEnd),
            term = dto.term,
            explicitType = explicitType,
            excluded = dto.excluded,
            trailingFallbackSpan = trailing
        )
    }

    fun normalizeExplicitQualifiers(rawQuery: String): String =
        QueryFacade.normalizeExplicitQualifiers(rawQuery)

    fun resolveKnownLanguageTagId(rawName: String): Int =
        QueryFacade.resolveKnownLanguageTagId(rawName)

    fun extractSinglePositiveTagClause(
        rawQuery: String,
        extraTags: List<Tag> = emptyList(),
        ranges: Ranges? = null
    ): Pair<TagType, String>? {
        val dto = QueryFacade.extractSinglePositiveTagClause(
            rawQuery,
            extraTags.isNotEmpty(),
            ranges != null && !ranges.isDefault
        ) ?: return null
        return TagType.fromId(dto.tagTypeId) to dto.value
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

    fun hasExplicitLanguageClause(rawQuery: String): Boolean =
        QueryFacade.hasExplicitLanguageClause(rawQuery)

    fun resolveEffectiveFeedLanguage(
        rawQuery: String,
        configuredFeedLanguage: Language,
        applyGlobalFeedLanguage: Boolean
    ): Language {
        val ord = QueryFacade.resolveEffectiveFeedLanguageOrd(
            rawQuery,
            configuredFeedLanguage.ordinal,
            applyGlobalFeedLanguage
        )
        return languageFromOrd(ord)
    }

    fun extractPositiveExplicitTagNames(rawQuery: String): Set<String> {
        val arr = QueryFacade.extractPositiveExplicitTagNames(rawQuery)
        if (arr.isEmpty()) return emptySet()
        val out = LinkedHashSet<String>(arr.size * 2)
        for (item in arr) {
            out.add(item)
        }
        return out
    }

    fun splitRemovableQueryClauses(rawQuery: String): List<RemovableQueryClause> {
        val dtos = QueryFacade.splitRemovableQueryClauses(rawQuery)
        if (dtos.isEmpty()) return emptyList()
        val out = ArrayList<RemovableQueryClause>(dtos.size)
        for (dto in dtos) {
            out.add(
                RemovableQueryClause(
                    rawClause = dto.rawClause,
                    displayLabel = dto.displayLabel,
                    remainingQuery = dto.remainingQuery
                )
            )
        }
        return out
    }

    fun pickBestHighConfidenceMatch(
        phrase: String,
        candidates: List<ScoredTag>,
        minScore: Int,
        requireMultiWordCandidate: Boolean = false,
        requireSingleWordOrExact: Boolean = false,
        allowLongerCanonical: Boolean = false
    ): Tag? {
        if (candidates.isEmpty()) return null
        val n = candidates.size
        val names = Array(n) { "" }
        val counts = IntArray(n)
        val scores = IntArray(n)
        for (i in 0 until n) {
            val scored = candidates[i]
            names[i] = scored.tag.name
            counts[i] = scored.tag.count
            scores[i] = scored.baseScore
        }
        val bestIdx = QueryFacade.pickBestHighConfidenceMatch(
            phrase,
            names,
            counts,
            scores,
            minScore,
            requireMultiWordCandidate,
            requireSingleWordOrExact,
            allowLongerCanonical
        )
        return if (bestIdx >= 0) candidates[bestIdx].tag else null
    }

    fun tokenizeSpans(raw: String, start: Int = 0, end: Int = raw.length): List<QueryRawToken> {
        val dtos = QueryFacade.tokenizeRawSpans(raw, start, end)
        if (dtos.isEmpty()) return emptyList()
        val out = ArrayList<QueryRawToken>(dtos.size)
        for (dto in dtos) {
            out.add(QueryRawToken(dto.text, dto.start, dto.end))
        }
        return out
    }

    fun parseStructuredSegment(token: String): StructuredQuerySegment? {
        val dto = QueryFacade.parseStructuredSegment(token) ?: return null
        val type = if (dto.tagTypeId >= 0) TagType.fromId(dto.tagTypeId) else null
        return StructuredQuerySegment(
            excluded = dto.excluded,
            type = type,
            isRange = dto.getIsRange(),
            value = dto.value,
            isClosedQuoted = dto.getIsClosedQuoted()
        )
    }
}
