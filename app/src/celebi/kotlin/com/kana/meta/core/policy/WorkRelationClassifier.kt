package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.scalacore.discovery.DiscoveryFacade
import com.kana.meta.scalacore.discovery.WorkClassificationDto
import java.util.Locale

object WorkRelationClassifier {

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
        tags = detail.tags,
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
        tags = summary.tags,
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
        tags: TagList,
        rawTagIds: Set<Int>,
        globalCountLookup: (TagType, String) -> Int
    ): WorkProfile {
        val tagCount = GalleryBatchCodec.countTags(tags)
        val tagIds: IntArray
        val tagTypeIds: ByteArray
        val tagNames: Array<String>
        val tagResolvedCounts: IntArray
        if (tagCount == 0) {
            tagIds = CelebiMarshal.EMPTY_INTS
            tagTypeIds = CelebiMarshal.EMPTY_BYTES
            tagNames = CelebiMarshal.EMPTY_STRINGS
            tagResolvedCounts = CelebiMarshal.EMPTY_INTS
        } else {
            tagIds = IntArray(tagCount)
            tagTypeIds = ByteArray(tagCount)
            tagNames = CelebiMarshal.allocStrings(tagCount)
            tagResolvedCounts = IntArray(tagCount)
            var pos = 0
            for (bucket in tags.tagsByType.values) {
                for (i in bucket.indices) {
                    val t = bucket[i]
                    tagIds[pos] = t.id
                    tagTypeIds[pos] = t.type.id.toByte()
                    tagNames[pos] = t.name
                    tagResolvedCounts[pos] = if (t.count > 0) {
                        t.count
                    } else if (t.type != TagType.TAG) {
                        0
                    } else {
                        val low = t.name.trim().lowercase(Locale.ROOT)
                        if (low.isEmpty()) 0 else globalCountLookup(TagType.TAG, low)
                    }
                    pos += 1
                }
            }
        }
        val dto = DiscoveryFacade.buildWorkProfile(
            id,
            localFolderPath.orEmpty(),
            language.ordinal,
            pageCount,
            titleJapanese,
            titlePretty,
            titleEnglish,
            fallbackTitle,
            tagIds,
            tagTypeIds,
            tagNames,
            tagResolvedCounts,
            CelebiMarshal.toIntArray(rawTagIds)
        )
        return DiscoveryDtoCodec.toWorkProfile(dto)
    }

    fun isSameIdentity(a: WorkProfile, b: WorkProfile): Boolean =
        DiscoveryFacade.isSameWorkIdentity(a.id, a.localFolderPath, b.id, b.localFolderPath)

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
        val batch = GalleryBatchCodec.packBatch(anchor, summaries, globalCountLookup)
        val dto = DiscoveryFacade.classifyPool(0, batch)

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
        val batch = GalleryBatchCodec.packBatch(anchor, listOf(candidate), globalCountLookup)
        return toWorkClassification(DiscoveryFacade.classifySingle(0, 1, clusterHasThreePartSignal, batch))
    }

    fun areSameEdition(
        a: GallerySummary,
        b: GallerySummary,
        clusterHasThreePartSignal: Boolean = false,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): Boolean {
        val batch = GalleryBatchCodec.packBatch(null, listOf(a, b), globalCountLookup)
        return DiscoveryFacade.areSameEdition(0, 1, clusterHasThreePartSignal, batch)
    }

    fun classifyPair(
        anchor: WorkProfile,
        candidate: WorkProfile,
        clusterHasThreePartSignal: Boolean
    ): WorkClassification = toWorkClassification(
        DiscoveryFacade.classifyWorkProfilePair(
            DiscoveryDtoCodec.toWorkProfileDto(anchor),
            DiscoveryDtoCodec.toWorkProfileDto(candidate),
            clusterHasThreePartSignal
        )
    )

    internal fun belongsToAnchorSeriesCluster(anchor: WorkProfile, cand: WorkProfile): Boolean =
        DiscoveryFacade.belongsToAnchorSeriesClusterProfiles(
            DiscoveryDtoCodec.toWorkProfileDto(anchor),
            DiscoveryDtoCodec.toWorkProfileDto(cand)
        )

    fun deduplicateRelatedEditions(
        candidates: List<GallerySummary>,
        preferredLanguage: Language,
        offlineIds: Set<Int>,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): List<GallerySummary> {
        if (candidates.size <= 1) return candidates
        val batch = GalleryBatchCodec.packBatch(null, candidates, globalCountLookup)
        val indices = DiscoveryFacade.deduplicateRelatedEditions(
            preferredLanguage.ordinal,
            CelebiMarshal.toIntArray(offlineIds),
            batch
        )
        return CelebiMarshal.gatherByIndices(candidates, indices)
    }
}
