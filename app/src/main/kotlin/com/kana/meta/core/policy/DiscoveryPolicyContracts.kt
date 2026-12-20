package com.kana.meta.core.policy

import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language

enum class PartResolutionKind {
    NONE,
    EXPLICIT_NUMBER,
    SECOND_OR_THIRD
}

data class VersionKey(
    val queryStem: String,
    val normalizedKey: String,
    val cjkCount: Int,
    val alnumCount: Int,
    val partNumber: Int?,
    val partKind: PartResolutionKind = if (partNumber != null) PartResolutionKind.EXPLICIT_NUMBER else PartResolutionKind.NONE,
    val isMiddleKanjiMarker: Boolean = false,
    val stemWithoutPart: String = normalizedKey
)

data class ParsedSeriesTitle(
    val seriesStem: String,
    val queryStem: String,
    val partNumber: Int?,
    val cjkCount: Int,
    val alnumCount: Int,
    val partKind: PartResolutionKind = if (partNumber != null) PartResolutionKind.EXPLICIT_NUMBER else PartResolutionKind.NONE,
    val isMiddleKanjiMarker: Boolean = false,
    val baseStemBeforeSubtitle: String = ""
) {
    fun resolvePartNumber(clusterHasThreePartSignal: Boolean): Int? {
        return when (partKind) {
            PartResolutionKind.NONE -> null
            PartResolutionKind.EXPLICIT_NUMBER -> partNumber
            PartResolutionKind.SECOND_OR_THIRD -> if (clusterHasThreePartSignal) 3 else 2
        }
    }
}

data class SeriesMatchResult(
    val isSeries: Boolean,
    val anchorPart: Int? = null,
    val candidatePart: Int? = null,
    val confidence: Double = 0.0,
    val anchorPartKind: PartResolutionKind = PartResolutionKind.NONE,
    val candidatePartKind: PartResolutionKind = PartResolutionKind.NONE
)

enum class WorkRelationKind {
    SAME_WORK_EDITION,
    SERIES_SIBLING,
    DISTINCT_WORK
}

data class WorkClassification(
    val kind: WorkRelationKind,
    val confidence: Double,
    val resolvedAnchorPart: Int?,
    val resolvedCandidatePart: Int?,
    val seriesStemKey: String = ""
)

data class ClassifiedPoolItem<T>(
    val item: T,
    val summary: GallerySummary,
    val classification: WorkClassification
)

data class PoolClassificationResult<T>(
    val clusterHasThreePartSignal: Boolean,
    val resolvedAnchorPart: Int?,
    val sameWorkEditions: List<ClassifiedPoolItem<T>>,
    val seriesSiblings: List<ClassifiedPoolItem<T>>,
    val distinctWorks: List<ClassifiedPoolItem<T>>
)

data class WorkProfile(
    val id: Int,
    val localFolderPath: String?,
    val language: Language,
    val pageCount: Int,
    val jpVersion: VersionKey,
    val enVersion: VersionKey,
    val jpSeries: ParsedSeriesTitle?,
    val enSeries: ParsedSeriesTitle?,
    val bestPartParsed: ParsedSeriesTitle?,
    val creators: Set<String>,
    val nonOriginalParodies: Set<String>,
    val characters: Set<String>,
    val specificContentTags: Set<String>,
    val specificRawTagIds: Set<Int>,
    val hasMultiWorkTag: Boolean,
    val isUncensored: Boolean,
    val isColorized: Boolean,
    val isDigital: Boolean,
    val latinVersions: List<VersionKey> = emptyList(),
    val latinSeries: List<ParsedSeriesTitle> = emptyList()
) {
    fun resolvedPart(clusterHasThreePartSignal: Boolean): Int? {
        return bestPartParsed?.resolvePartNumber(clusterHasThreePartSignal)
    }

    fun contributesThreePartSignal(): Boolean {
        if (jpSeries?.isMiddleKanjiMarker == true || enSeries?.isMiddleKanjiMarker == true) {
            return true
        }
        if (jpSeries?.partKind == PartResolutionKind.EXPLICIT_NUMBER) {
            val n = jpSeries.partNumber
            if (n != null && n in 3..90) return true
        }
        if (enSeries?.partKind == PartResolutionKind.EXPLICIT_NUMBER) {
            val n = enSeries.partNumber
            if (n != null && n in 3..90) return true
        }
        for (ser in latinSeries) {
            if (ser.isMiddleKanjiMarker) return true
            if (ser.partKind == PartResolutionKind.EXPLICIT_NUMBER) {
                val n = ser.partNumber
                if (n != null && n in 3..90) return true
            }
        }
        return false
    }

    fun hasDistinctEditionFlagFrom(other: WorkProfile): Boolean {
        return isUncensored != other.isUncensored ||
            isColorized != other.isColorized ||
            isDigital != other.isDigital
    }
}
