package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.scalacore.discovery.DiscoveryFacade
import com.kana.meta.scalacore.discovery.WorkClassificationDto
import java.util.Locale

object WorkRelationClassifier {
    private const val MEGA_TAG_COUNT_THRESHOLD: Int = 45_000

    private val EDITION_IGNORED_TAGS: Set<String> = hashSetOf(
        "translated",
        "english",
        "japanese",
        "chinese",
        "korean",
        "uncensored",
        "decensored",
        "mosaic censorship",
        "full censorship",
        "rewrite",
        "digital",
        "tankoubon",
        "incomplete",
        "sample",
        "replaced",
        "full color",
        "multi-work series",
        "story arc",
        "doujinshi",
        "manga",
        "artistcg",
        "gamecg",
        "imageset",
        "western",
        "misc",
        "non-h"
    )

    private val IGNORED_RAW_TAG_IDS: Set<Int> = hashSetOf(
        SpecialTagIds.LANGUAGE_ENGLISH,
        SpecialTagIds.LANGUAGE_JAPANESE,
        SpecialTagIds.LANGUAGE_CHINESE,
        17249,
        33172,
        33173
    )

    private fun kindFromOrd(ord: Int): WorkRelationKind = when (ord) {
        0 -> WorkRelationKind.SAME_WORK_EDITION
        1 -> WorkRelationKind.SERIES_SIBLING
        else -> WorkRelationKind.DISTINCT_WORK
    }

    private fun toWorkClassification(dto: WorkClassificationDto): WorkClassification = WorkClassification(
        kind = kindFromOrd(dto.kindOrd),
        confidence = dto.confidence,
        resolvedAnchorPart = if (dto.hasResolvedAnchorPart) dto.resolvedAnchorPart else null,
        resolvedCandidatePart = if (dto.hasResolvedCandidatePart) dto.resolvedCandidatePart else null,
        seriesStemKey = dto.seriesStemKey
    )

    fun buildProfile(
        detail: GalleryDetail,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): WorkProfile = buildProfileInternal(
        id = detail.id,
        localFolderPath = detail.localFolderPath,
        language = detail.language,
        pageCount = detail.pageCount.coerceAtLeast(detail.pages.size),
        titleJapanese = detail.titleJapanese,
        titlePretty = detail.titlePretty,
        titleEnglish = detail.titleEnglish,
        fallbackTitle = detail.displayTitle(),
        tags = detail.tags.allTags,
        rawTagIds = emptySet(),
        globalCountLookup = globalCountLookup
    )

    fun buildProfile(
        summary: GallerySummary,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): WorkProfile = buildProfileInternal(
        id = summary.id,
        localFolderPath = summary.localFolderPath,
        language = summary.language,
        pageCount = summary.pageCount,
        titleJapanese = summary.titleJapanese,
        titlePretty = summary.titlePretty,
        titleEnglish = summary.titleEnglish,
        fallbackTitle = summary.title,
        tags = summary.tags.allTags,
        rawTagIds = summary.rawTagIds,
        globalCountLookup = globalCountLookup
    )

    private fun buildProfileInternal(
        id: Int,
        localFolderPath: String?,
        language: Language,
        pageCount: Int,
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String,
        tags: Collection<Tag>,
        rawTagIds: Set<Int>,
        globalCountLookup: (TagType, String) -> Int
    ): WorkProfile {
        val jpVer = SeriesStemPolicy.extractVersionKey(titleJapanese)
        val jpSer = if (titleJapanese.isNotBlank()) SeriesStemPolicy.extractSeriesStemAndPart(titleJapanese) else null

        val latinCandidates = SeriesStemPolicy.extractLatinTitleCandidates(
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            fallbackTitle = fallbackTitle
        )
        val latinVersions = ArrayList<VersionKey>(latinCandidates.size)
        val latinSeries = ArrayList<ParsedSeriesTitle>(latinCandidates.size)
        for (cand in latinCandidates) {
            latinVersions.add(SeriesStemPolicy.extractVersionKey(cand))
            latinSeries.add(SeriesStemPolicy.extractSeriesStemAndPart(cand))
        }
        val enFallbackSrc = titleEnglish.ifBlank { titlePretty.ifBlank { fallbackTitle } }
        val enVer = latinVersions.firstOrNull() ?: SeriesStemPolicy.extractVersionKey(enFallbackSrc)
        val enSer = latinSeries.firstOrNull()
        val bestPart = SeriesStemPolicy.extractBestParsedPart(
            titleJapanese = titleJapanese,
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            fallbackTitle = fallbackTitle
        )

        val creators = HashSet<String>(4)
        val parodies = HashSet<String>(4)
        val characters = HashSet<String>(6)
        val specificTags = HashSet<String>(16)
        val specificIds = HashSet<Int>(tags.size + rawTagIds.size)
        val creatorIds = HashSet<Int>(4)
        var hasMultiWork = false
        var isUncensored = false
        var isColorized = false
        var isDigital = false

        for (t in tags) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low.isEmpty()) continue
            when (t.type) {
                TagType.ARTIST, TagType.GROUP -> {
                    creators.add(low)
                    if (t.id > 0) creatorIds.add(t.id)
                }
                TagType.PARODY -> {
                    if (low != "original") {
                        parodies.add(low)
                        specificTags.add("p:$low")
                        if (t.id > 0) specificIds.add(t.id)
                    }
                }
                TagType.CHARACTER -> {
                    characters.add(low)
                    specificTags.add("c:$low")
                    if (t.id > 0) specificIds.add(t.id)
                }
                TagType.TAG -> {
                    if (low == "multi-work series" || low == "story arc") hasMultiWork = true
                    if (low == "uncensored" || low == "decensored") isUncensored = true
                    if (low == "full color") isColorized = true
                    if (low == "digital") isDigital = true
                    if (low !in EDITION_IGNORED_TAGS &&
                        low !in RelatedQueryPlanner.MEGA_GENERIC_TAGS &&
                        !RelatedQueryPlanner.isBoilerplateName(low)
                    ) {
                        val gCount = if (t.count > 0) t.count else globalCountLookup(TagType.TAG, low)
                        if (gCount <= 0 || gCount < MEGA_TAG_COUNT_THRESHOLD) {
                            specificTags.add("t:$low")
                            if (t.id > 0) specificIds.add(t.id)
                        }
                    }
                }
                else -> Unit
            }
        }
        for (tid in rawTagIds) {
            if (tid > 0 && tid !in IGNORED_RAW_TAG_IDS && tid !in creatorIds) {
                specificIds.add(tid)
            }
        }

        val combinedTitles = "$titleJapanese $titleEnglish $titlePretty $fallbackTitle".lowercase(Locale.ROOT)
        if (!isUncensored && (
                combinedTitles.contains("無修正") ||
                    combinedTitles.contains("无修正") ||
                    combinedTitles.contains("無修") ||
                    combinedTitles.contains("无修") ||
                    combinedTitles.contains("uncensored") ||
                    combinedTitles.contains("decensored")
                )
        ) {
            isUncensored = true
        }
        if (!isColorized && (
                combinedTitles.contains("full color") ||
                    combinedTitles.contains("colorized") ||
                    combinedTitles.contains("フルカラー") ||
                    combinedTitles.contains("カラー版")
                )
        ) {
            isColorized = true
        }
        if (!isDigital && (
                combinedTitles.contains("digital") ||
                    combinedTitles.contains("デジタル") ||
                    combinedTitles.contains("dl版") ||
                    combinedTitles.contains("電子版")
                )
        ) {
            isDigital = true
        }

        return WorkProfile(
            id = id,
            localFolderPath = localFolderPath?.takeIf { it.isNotBlank() },
            language = language,
            pageCount = pageCount,
            jpVersion = jpVer,
            enVersion = enVer,
            jpSeries = jpSer,
            enSeries = enSer,
            bestPartParsed = bestPart,
            creators = creators,
            nonOriginalParodies = parodies,
            characters = characters,
            specificContentTags = specificTags,
            specificRawTagIds = specificIds,
            hasMultiWorkTag = hasMultiWork,
            isUncensored = isUncensored,
            isColorized = isColorized,
            isDigital = isDigital,
            latinVersions = latinVersions,
            latinSeries = latinSeries
        )
    }

    fun isSameIdentity(a: WorkProfile, b: WorkProfile): Boolean {
        if (a.id > 0 && b.id > 0 && a.id == b.id) return true
        if (a.localFolderPath != null && b.localFolderPath != null && a.localFolderPath == b.localFolderPath) {
            return true
        }
        return false
    }

    fun <T> classifyPool(
        anchor: GalleryDetail,
        candidates: List<T>,
        summaryOf: (T) -> GallerySummary,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): PoolClassificationResult<T> {
        val summaries = ArrayList<GallerySummary>(candidates.size)
        for (i in candidates.indices) {
            summaries.add(summaryOf(candidates[i]))
        }
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, summaries, globalCountLookup)
        val dto = DiscoveryFacade.classifyPool(
            0,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )

        fun unpackBucket(
            indices: IntArray,
            dtos: Array<WorkClassificationDto>
        ): List<ClassifiedPoolItem<T>> {
            if (indices.isEmpty()) return emptyList()
            val out = ArrayList<ClassifiedPoolItem<T>>(indices.size)
            for (i in indices.indices) {
                val candIdx = indices[i] - 1
                out.add(
                    ClassifiedPoolItem(
                        item = candidates[candIdx],
                        summary = summaries[candIdx],
                        classification = toWorkClassification(dtos[i])
                    )
                )
            }
            return out
        }

        return PoolClassificationResult(
            clusterHasThreePartSignal = dto.clusterHasThreePartSignal,
            resolvedAnchorPart = if (dto.hasResolvedAnchorPart) dto.resolvedAnchorPart else null,
            sameWorkEditions = unpackBucket(dto.editionIndices, dto.editionClassifications),
            seriesSiblings = unpackBucket(dto.siblingIndices, dto.siblingClassifications),
            distinctWorks = unpackBucket(dto.distinctIndices, dto.distinctClassifications)
        )
    }

    fun classifySingle(
        anchor: GalleryDetail,
        candidate: GallerySummary,
        clusterHasThreePartSignal: Boolean = false,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): WorkClassification {
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, listOf(candidate), globalCountLookup)
        val dto = DiscoveryFacade.classifySingle(
            0,
            1,
            clusterHasThreePartSignal,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
        return toWorkClassification(dto)
    }

    fun areSameEdition(
        a: GallerySummary,
        b: GallerySummary,
        clusterHasThreePartSignal: Boolean = false,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): Boolean {
        val batch = GalleryBatchCodec.packAnchorAndSummaries(null, listOf(a, b), globalCountLookup)
        return DiscoveryFacade.areSameEdition(
            0,
            1,
            clusterHasThreePartSignal,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
    }

    fun classifyPair(
        anchor: WorkProfile,
        candidate: WorkProfile,
        clusterHasThreePartSignal: Boolean
    ): WorkClassification {
        val batch = GalleryBatchCodec.packWorkProfilesPair(anchor, candidate)
        val dto = DiscoveryFacade.classifySingle(
            0,
            1,
            clusterHasThreePartSignal,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
        return toWorkClassification(dto)
    }

    internal fun belongsToAnchorSeriesCluster(anchor: WorkProfile, cand: WorkProfile): Boolean {
        val batch = GalleryBatchCodec.packWorkProfilesPair(anchor, cand)
        return DiscoveryFacade.belongsToAnchorSeriesCluster(
            0,
            1,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
    }

    fun deduplicateRelatedEditions(
        candidates: List<GallerySummary>,
        preferredLanguage: Language,
        offlineIds: Set<Int>,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): List<GallerySummary> {
        if (candidates.size <= 1) return candidates
        val batch = GalleryBatchCodec.packAnchorAndSummaries(null, candidates, globalCountLookup)
        val indices = DiscoveryFacade.deduplicateRelatedEditions(
            preferredLanguage.ordinal,
            offlineIds.toIntArray(),
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
        val out = ArrayList<GallerySummary>(indices.size)
        for (idx in indices) {
            out.add(candidates[idx])
        }
        return out
    }
}
