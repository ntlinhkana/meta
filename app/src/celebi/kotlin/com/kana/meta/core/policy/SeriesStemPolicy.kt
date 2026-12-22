package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Tag
import com.kana.meta.scalacore.discovery.DiscoveryFacade
import com.kana.meta.scalacore.discovery.SeriesMatchDto

object SeriesStemPolicy {

    private fun toSeriesMatchResult(dto: SeriesMatchDto): SeriesMatchResult = SeriesMatchResult(
        isSeries = dto.getIsSeries(),
        anchorPart = if (dto.hasAnchorPart) dto.anchorPart else null,
        candidatePart = if (dto.hasCandidatePart) dto.candidatePart else null,
        confidence = dto.confidence,
        anchorPartKind = DiscoveryDtoCodec.partKindFromOrd(dto.anchorPartKindOrd),
        candidatePartKind = DiscoveryDtoCodec.partKindFromOrd(dto.candidatePartKindOrd)
    )

    fun isCjkOrKana(ch: Char): Boolean = DiscoveryFacade.isCjkOrKana(ch)

    fun foldFullwidthChar(ch: Char): Char = DiscoveryFacade.foldFullwidthChar(ch)

    fun circledNumeralValue(ch: Char): Int = DiscoveryFacade.circledNumeralValue(ch)

    fun stripAllBracketPairs(raw: String): String = DiscoveryFacade.stripAllBracketPairs(raw)

    fun extractVersionKey(rawTitle: String): VersionKey =
        DiscoveryDtoCodec.toVersionKey(DiscoveryFacade.extractVersionKey(rawTitle))

    fun extractSeriesStemAndPart(rawTitle: String): ParsedSeriesTitle =
        DiscoveryDtoCodec.toParsedSeriesTitle(DiscoveryFacade.extractSeriesStemAndPart(rawTitle))

    fun osaDistance(a: String, b: String, maxDist: Int = 64): Int =
        DiscoveryFacade.osaDistance(a, b, maxDist)

    fun osaSimilarity(a: String, b: String): Double =
        DiscoveryFacade.osaSimilarity(a, b)

    fun extractLatinTitleCandidates(
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = ""
    ): List<String> = DiscoveryFacade.extractLatinTitleCandidates(
        titlePretty,
        titleEnglish,
        fallbackTitle
    ).asList()

    fun extractPreferredRomajiQueryStem(
        titleEnglish: String,
        titlePretty: String
    ): String = DiscoveryFacade.extractPreferredRomajiQueryStem(titleEnglish, titlePretty)

    fun extractBestParsedPart(
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = ""
    ): ParsedSeriesTitle? = DiscoveryFacade.extractBestParsedPart(
        titleJapanese,
        titlePretty,
        titleEnglish,
        fallbackTitle
    )?.let(DiscoveryDtoCodec::toParsedSeriesTitle)

    fun extractBestPartNumber(
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = "",
        clusterHasThreePartSignal: Boolean = false
    ): Int? {
        val part = DiscoveryFacade.extractBestPartNumber(
            titleJapanese,
            titlePretty,
            titleEnglish,
            fallbackTitle,
            clusterHasThreePartSignal
        )
        return if (part >= 0) part else null
    }

    fun clusterHasThreePartSignal(parsedTitles: Iterable<ParsedSeriesTitle>): Boolean {
        val list = if (parsedTitles is List<ParsedSeriesTitle>) parsedTitles else parsedTitles.toList()
        if (list.isEmpty()) return false
        val n = list.size
        val partNumbers = IntArray(n)
        val partKindOrds = IntArray(n)
        val isMiddleFlags = BooleanArray(n)
        for (i in 0 until n) {
            val item = list[i]
            partNumbers[i] = item.partNumber ?: -1
            partKindOrds[i] = item.partKind.ordinal
            isMiddleFlags[i] = item.isMiddleKanjiMarker
        }
        return DiscoveryFacade.clusterHasThreePartSignal(partNumbers, partKindOrds, isMiddleFlags)
    }

    fun scoreSeriesStemPair(
        a: ParsedSeriesTitle?,
        c: ParsedSeriesTitle?,
        sameCreator: Boolean,
        sameParody: Boolean
    ): Double = DiscoveryFacade.scoreSeriesStemPair(
        a?.let(DiscoveryDtoCodec::toParsedSeriesTitleDto),
        c?.let(DiscoveryDtoCodec::toParsedSeriesTitleDto),
        sameCreator,
        sameParody
    )

    fun hasColorizedMarker(summary: GallerySummary): Boolean {
        val (types, names) = GalleryBatchCodec.packTagListTypesAndNames(summary.tags)
        return DiscoveryFacade.hasColorizedMarker(
            summary.titleJapanese,
            summary.titleEnglish,
            summary.title,
            types,
            names
        )
    }

    fun extractPreferredSeriesQueryStems(
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = ""
    ): Pair<ParsedSeriesTitle?, ParsedSeriesTitle?> {
        val arr = DiscoveryFacade.extractPreferredSeriesQueryStems(
            titleJapanese,
            titlePretty,
            titleEnglish,
            fallbackTitle
        )
        val jp = arr[0]?.let(DiscoveryDtoCodec::toParsedSeriesTitle)
        val en = arr[1]?.let(DiscoveryDtoCodec::toParsedSeriesTitle)
        return jp to en
    }

    fun looksLikeNumberedSeriesWork(detail: GalleryDetail): Boolean {
        val (types, names) = GalleryBatchCodec.packTagListTypesAndNames(detail.tags)
        return DiscoveryFacade.looksLikeNumberedSeriesWork(
            detail.titleJapanese,
            detail.titlePretty,
            detail.titleEnglish,
            types,
            names
        )
    }

    fun isSameEditionTranslation(
        anchorJp: String,
        anchorPretty: String,
        anchorEng: String,
        anchorPages: Int,
        anchorPart: Int?,
        candJp: String,
        candPretty: String,
        candEng: String,
        candPages: Int,
        candPart: Int?,
        sameCreator: Boolean
    ): Boolean = DiscoveryFacade.isSameEditionTranslation(
        anchorJp,
        anchorPretty,
        anchorEng,
        anchorPages,
        anchorPart != null,
        anchorPart ?: -1,
        candJp,
        candPretty,
        candEng,
        candPages,
        candPart != null,
        candPart ?: -1,
        sameCreator
    )

    fun matchSeriesSibling(
        anchorTitleJp: String,
        anchorTitlePretty: String,
        anchorTitleEng: String,
        anchorPages: Int,
        anchorTags: Collection<Tag>?,
        candTitleJp: String,
        candTitlePretty: String,
        candTitleEng: String,
        candFallbackTitle: String,
        candPages: Int,
        candTags: Collection<Tag>?
    ): SeriesMatchResult {
        val (sameCreator, sameParody) = checkCreatorAndParodyOverlap(anchorTags, candTags)
        return toSeriesMatchResult(
            DiscoveryFacade.matchSeriesSibling(
                anchorTitleJp,
                anchorTitlePretty,
                anchorTitleEng,
                anchorPages,
                sameCreator,
                sameParody,
                candTitleJp,
                candTitlePretty,
                candTitleEng,
                candFallbackTitle,
                candPages
            )
        )
    }

    fun checkCreatorAndParodyOverlap(
        anchorTags: Collection<Tag>?,
        candTags: Collection<Tag>?
    ): Pair<Boolean, Boolean> {
        if (anchorTags.isNullOrEmpty() || candTags.isNullOrEmpty()) return false to false
        val (aTypes, aNames) = GalleryBatchCodec.packFlatTagTypesAndNames(anchorTags)
        val (bTypes, bNames) = GalleryBatchCodec.packFlatTagTypesAndNames(candTags)
        val mask = DiscoveryFacade.checkCreatorAndParodyOverlapPacked(aTypes, aNames, bTypes, bNames)
        return ((mask and 1) != 0) to ((mask and 2) != 0)
    }

    fun isSameEditionTranslation(
        anchor: GalleryDetail,
        candidate: GallerySummary
    ): Boolean {
        val (aTypes, aNames) = GalleryBatchCodec.packTagListTypesAndNames(anchor.tags)
        val (cTypes, cNames) = GalleryBatchCodec.packTagListTypesAndNames(candidate.tags)
        val mask = if (aTypes.isEmpty() || cTypes.isEmpty()) {
            0
        } else {
            DiscoveryFacade.checkCreatorAndParodyOverlapPacked(aTypes, aNames, cTypes, cNames)
        }
        val anchorPart = DiscoveryFacade.extractBestPartNumber(
            anchor.titleJapanese,
            anchor.titlePretty,
            anchor.titleEnglish,
            "",
            false
        )
        val candPart = DiscoveryFacade.extractBestPartNumber(
            candidate.titleJapanese,
            candidate.titlePretty,
            candidate.titleEnglish,
            candidate.title,
            false
        )
        return DiscoveryFacade.isSameEditionTranslation(
            anchor.titleJapanese,
            anchor.titlePretty,
            anchor.titleEnglish,
            anchor.pageCount.coerceAtLeast(anchor.pages.size),
            anchorPart >= 0,
            anchorPart,
            candidate.titleJapanese,
            candidate.titlePretty.ifBlank { candidate.title },
            candidate.titleEnglish,
            candidate.pageCount,
            candPart >= 0,
            candPart,
            (mask and 1) != 0
        )
    }

    fun matchSeriesSibling(
        anchor: GalleryDetail,
        candidate: GallerySummary
    ): SeriesMatchResult {
        val (aTypes, aNames) = GalleryBatchCodec.packTagListTypesAndNames(anchor.tags)
        val (cTypes, cNames) = GalleryBatchCodec.packTagListTypesAndNames(candidate.tags)
        val mask = if (aTypes.isEmpty() || cTypes.isEmpty()) {
            0
        } else {
            DiscoveryFacade.checkCreatorAndParodyOverlapPacked(aTypes, aNames, cTypes, cNames)
        }
        return toSeriesMatchResult(
            DiscoveryFacade.matchSeriesSibling(
                anchor.titleJapanese,
                anchor.titlePretty,
                anchor.titleEnglish,
                anchor.pageCount.coerceAtLeast(anchor.pages.size),
                (mask and 1) != 0,
                (mask and 2) != 0,
                candidate.titleJapanese,
                candidate.titlePretty,
                candidate.titleEnglish,
                candidate.title,
                candidate.pageCount
            )
        )
    }

    fun matchSeriesSiblingTitles(
        anchorTitle: String,
        anchorTags: Collection<Tag>?,
        candidateTitle: String,
        candidateTags: Collection<Tag>?
    ): SeriesMatchResult {
        val (aTypes, aNames) = GalleryBatchCodec.packFlatTagTypesAndNames(anchorTags)
        val (cTypes, cNames) = GalleryBatchCodec.packFlatTagTypesAndNames(candidateTags)
        return toSeriesMatchResult(
            DiscoveryFacade.matchSeriesSiblingTitles(
                anchorTitle,
                aTypes,
                aNames,
                candidateTitle,
                cTypes,
                cNames
            )
        )
    }

    fun hasUncensoredMarker(summary: GallerySummary): Boolean {
        val (types, names) = GalleryBatchCodec.packTagListTypesAndNames(summary.tags)
        return DiscoveryFacade.hasUncensoredMarker(
            summary.titleJapanese,
            summary.titleEnglish,
            summary.title,
            types,
            names
        )
    }
}
