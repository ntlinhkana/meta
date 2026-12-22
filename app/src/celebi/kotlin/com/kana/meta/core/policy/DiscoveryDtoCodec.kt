package com.kana.meta.core.policy

import com.kana.meta.scalacore.discovery.ParsedSeriesTitleDto
import com.kana.meta.scalacore.discovery.VersionKeyDto
import com.kana.meta.scalacore.discovery.WorkProfileDto

/*
 * Shared internal DTO codecs between Kotlin discovery contracts and Scala
 * DiscoveryFacade DTOs so SeriesStemPolicy, WorkRelationClassifier, and
 * RelatedQueryPlanner never duplicate conversion logic.
 */
internal object DiscoveryDtoCodec {
    private val EMPTY_VERSION_KEY_DTOS: Array<VersionKeyDto> = emptyArray()
    private val EMPTY_PARSED_SERIES_DTOS: Array<ParsedSeriesTitleDto> = emptyArray()

    fun setToStringArray(values: Set<String>): Array<String> {
        val n = values.size
        if (n == 0) return CelebiMarshal.EMPTY_STRINGS
        val out = CelebiMarshal.allocStrings(n)
        var i = 0
        for (v in values) {
            out[i] = v
            i += 1
        }
        return out
    }

    fun partKindFromOrd(ord: Int): PartResolutionKind = when (ord) {
        1 -> PartResolutionKind.EXPLICIT_NUMBER
        2 -> PartResolutionKind.SECOND_OR_THIRD
        else -> PartResolutionKind.NONE
    }

    fun toVersionKey(dto: VersionKeyDto): VersionKey = VersionKey(
        queryStem = dto.queryStem,
        normalizedKey = dto.normalizedKey,
        cjkCount = dto.cjkCount,
        alnumCount = dto.alnumCount,
        partNumber = if (dto.hasPartNumber) dto.partNumber else null,
        partKind = partKindFromOrd(dto.partKindOrd),
        isMiddleKanjiMarker = dto.getIsMiddleKanjiMarker(),
        stemWithoutPart = dto.stemWithoutPart
    )

    fun toVersionKeyDto(src: VersionKey): VersionKeyDto = VersionKeyDto(
        src.queryStem,
        src.normalizedKey,
        src.cjkCount,
        src.alnumCount,
        src.partNumber != null,
        src.partNumber ?: -1,
        src.partKind.ordinal,
        src.isMiddleKanjiMarker,
        src.stemWithoutPart
    )

    fun toParsedSeriesTitle(dto: ParsedSeriesTitleDto): ParsedSeriesTitle = ParsedSeriesTitle(
        seriesStem = dto.seriesStem,
        queryStem = dto.queryStem,
        partNumber = if (dto.hasPartNumber) dto.partNumber else null,
        cjkCount = dto.cjkCount,
        alnumCount = dto.alnumCount,
        partKind = partKindFromOrd(dto.partKindOrd),
        isMiddleKanjiMarker = dto.getIsMiddleKanjiMarker(),
        baseStemBeforeSubtitle = dto.baseStemBeforeSubtitle
    )

    fun toParsedSeriesTitleDto(src: ParsedSeriesTitle): ParsedSeriesTitleDto = ParsedSeriesTitleDto(
        src.seriesStem,
        src.queryStem,
        src.partNumber != null,
        src.partNumber ?: -1,
        src.cjkCount,
        src.alnumCount,
        src.partKind.ordinal,
        src.isMiddleKanjiMarker,
        src.baseStemBeforeSubtitle
    )

    fun toWorkProfile(dto: WorkProfileDto): WorkProfile {
        val rawIdsArr = dto.specificRawTagIds
        val rawIdSet = if (rawIdsArr.isEmpty()) {
            emptySet()
        } else {
            val out = HashSet<Int>(rawIdsArr.size * 2)
            for (i in rawIdsArr.indices) {
                out.add(rawIdsArr[i])
            }
            out
        }
        val lvDtos = dto.latinVersions
        val latinVersions = if (lvDtos.isEmpty()) {
            emptyList()
        } else {
            val out = ArrayList<VersionKey>(lvDtos.size)
            for (i in lvDtos.indices) {
                out.add(toVersionKey(lvDtos[i]))
            }
            out
        }
        val lsDtos = dto.latinSeries
        val latinSeries = if (lsDtos.isEmpty()) {
            emptyList()
        } else {
            val out = ArrayList<ParsedSeriesTitle>(lsDtos.size)
            for (i in lsDtos.indices) {
                out.add(toParsedSeriesTitle(lsDtos[i]))
            }
            out
        }
        return WorkProfile(
            id = dto.id,
            localFolderPath = dto.localFolderPath,
            language = CelebiMarshal.languageFromOrd(dto.languageOrd),
            pageCount = dto.pageCount,
            jpVersion = toVersionKey(dto.jpVersion),
            enVersion = toVersionKey(dto.enVersion),
            jpSeries = dto.jpSeries?.let(::toParsedSeriesTitle),
            enSeries = dto.enSeries?.let(::toParsedSeriesTitle),
            bestPartParsed = dto.bestPartParsed?.let(::toParsedSeriesTitle),
            creators = CelebiMarshal.toHashSet(dto.creators),
            nonOriginalParodies = CelebiMarshal.toHashSet(dto.nonOriginalParodies),
            characters = CelebiMarshal.toHashSet(dto.characters),
            specificContentTags = CelebiMarshal.toHashSet(dto.specificContentTags),
            specificRawTagIds = rawIdSet,
            hasMultiWorkTag = dto.hasMultiWorkTag,
            isUncensored = dto.getIsUncensored(),
            isColorized = dto.getIsColorized(),
            isDigital = dto.getIsDigital(),
            latinVersions = latinVersions,
            latinSeries = latinSeries
        )
    }

    fun toWorkProfileDto(src: WorkProfile): WorkProfileDto {
        val lvArr = if (src.latinVersions.isEmpty()) {
            EMPTY_VERSION_KEY_DTOS
        } else {
            Array(src.latinVersions.size) { toVersionKeyDto(src.latinVersions[it]) }
        }
        val lsArr = if (src.latinSeries.isEmpty()) {
            EMPTY_PARSED_SERIES_DTOS
        } else {
            Array(src.latinSeries.size) { toParsedSeriesTitleDto(src.latinSeries[it]) }
        }
        return WorkProfileDto(
            src.id,
            src.localFolderPath,
            src.language.ordinal,
            src.pageCount,
            toVersionKeyDto(src.jpVersion),
            toVersionKeyDto(src.enVersion),
            src.jpSeries?.let(::toParsedSeriesTitleDto),
            src.enSeries?.let(::toParsedSeriesTitleDto),
            src.bestPartParsed?.let(::toParsedSeriesTitleDto),
            setToStringArray(src.creators),
            setToStringArray(src.nonOriginalParodies),
            setToStringArray(src.characters),
            setToStringArray(src.specificContentTags),
            CelebiMarshal.toIntArray(src.specificRawTagIds),
            src.hasMultiWorkTag,
            src.isUncensored,
            src.isColorized,
            src.isDigital,
            lvArr,
            lsArr
        )
    }
}
