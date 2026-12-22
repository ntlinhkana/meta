package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.CelebiMarshal
import com.kana.meta.core.policy.ClassifiedPoolItem
import com.kana.meta.core.policy.GalleryBatchCodec
import com.kana.meta.scalacore.discovery.DiscoveryFacade
import com.kana.meta.scalacore.discovery.OtherVersionsVerifyDto

object OtherVersionsCoreEngine {
    const val MIN_CONFIDENCE_FLOOR: Double = 0.55

    private fun enrichSingleWithLocal(
        rawCand: GallerySummary,
        localById: Map<Int, LocalGalleryItem>
    ): GallerySummary {
        val localMatch = if (rawCand.id > 0) localById[rawCand.id] else null
        return if (localMatch?.detail != null &&
            (rawCand.tags.isEmpty() || rawCand.titleJapanese.isBlank() || rawCand.titlePretty.isBlank())
        ) {
            rawCand.copy(
                tags = if (rawCand.tags.isEmpty()) localMatch.detail.tags else rawCand.tags,
                titleJapanese = rawCand.titleJapanese.ifBlank { localMatch.detail.titleJapanese },
                titleEnglish = rawCand.titleEnglish.ifBlank { localMatch.detail.titleEnglish },
                titlePretty = rawCand.titlePretty.ifBlank { localMatch.detail.titlePretty }
            )
        } else {
            rawCand
        }
    }

    private fun enrichWithLocal(
        candidates: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>
    ): List<GallerySummary> {
        if (candidates.isEmpty() || localById.isEmpty()) return candidates
        val out = ArrayList<GallerySummary>(candidates.size)
        for (i in candidates.indices) {
            out.add(enrichSingleWithLocal(candidates[i], localById))
        }
        return out
    }

    private fun unpackVerifiedVersions(
        dto: OtherVersionsVerifyDto,
        pool: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType,
        indexOffset: Int
    ): List<VerifiedOtherVersion> {
        val indices = dto.rankedBatchIndices
        if (indices.isEmpty()) return emptyList()
        val confidences = dto.confidences
        val pageDeltas = dto.pageDeltas
        val isLocalFlags = dto.getIsLocalFlags()
        val badgesArr = dto.badges
        val out = ArrayList<VerifiedOtherVersion>(indices.size)
        for (i in indices.indices) {
            val mergedCand = pool[indices[i] - indexOffset]
            val localMatch = if (mergedCand.id > 0) localById[mergedCand.id] else null
            val isLocal = isLocalFlags[i]
            val effectiveFolder = mergedCand.localFolderPath ?: localMatch?.folderPath
            val normalizedSummary = mergedCand.withPreferredTitle(titleType).let { s ->
                if (isLocal && !s.isLocal && effectiveFolder != null) {
                    s.copy(
                        localFolderPath = effectiveFolder,
                        thumbnailUrl = localMatch?.coverFilePath?.takeIf { it.isNotBlank() } ?: s.thumbnailUrl
                    )
                } else {
                    s
                }
            }
            val resolvedLocalCover = localMatch?.coverFilePath?.takeIf { it.isNotBlank() }
                ?: mergedCand.thumbnailUrl.takeIf { mergedCand.isLocal && it.isNotBlank() }
            out.add(
                VerifiedOtherVersion(
                    summary = normalizedSummary,
                    confidence = confidences[i],
                    badges = badgesArr[i].asList(),
                    isInLocalLibrary = isLocal,
                    localFolderPath = effectiveFolder,
                    localCoverPath = resolvedLocalCover,
                    pageDelta = pageDeltas[i]
                )
            )
        }
        return out
    }

    fun hasAllCoreLanguages(
        anchorLanguage: Language,
        versions: List<VerifiedOtherVersion>
    ): Boolean {
        val langBytes = if (versions.isEmpty()) {
            CelebiMarshal.EMPTY_BYTES
        } else {
            ByteArray(versions.size) { versions[it].summary.language.ordinal.toByte() }
        }
        return DiscoveryFacade.hasAllCoreLanguages(anchorLanguage.ordinal, langBytes)
    }

    fun classifyOfflineCandidatesOnce(
        anchor: GalleryDetail,
        offlineCandidates: List<GallerySummary>,
        extraOnlineSeeds: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): OfflinePreclassification {
        if (offlineCandidates.isEmpty()) {
            return OfflinePreclassification(emptyList(), extraOnlineSeeds)
        }
        val combinedPool = ArrayList<GallerySummary>(offlineCandidates.size + extraOnlineSeeds.size)
        if (localById.isEmpty()) {
            combinedPool.addAll(offlineCandidates)
        } else {
            for (i in offlineCandidates.indices) {
                combinedPool.add(enrichSingleWithLocal(offlineCandidates[i], localById))
            }
        }
        combinedPool.addAll(extraOnlineSeeds)
        val batch = GalleryBatchCodec.packBatch(anchor, combinedPool, globalCountLookup)
        val dto = DiscoveryFacade.classifyOfflineOtherVersionsOnce(
            offlineCandidates.size,
            CelebiMarshal.toIntArray(localById.keys),
            batch
        )
        val verified = unpackVerifiedVersions(dto.verified, combinedPool, localById, titleType, indexOffset = 1)
        val retained = CelebiMarshal.gatherByIndices(combinedPool, dto.retainedBatchIndices, indexOffset = 1)
        return OfflinePreclassification(
            verified = verified,
            retainedCandidates = retained
        )
    }

    fun buildDualAnchorQueries(
        anchor: GalleryDetail,
        creatorGlobalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): List<String> {
        val n = GalleryBatchCodec.countTags(anchor.tags)
        val types = if (n == 0) CelebiMarshal.EMPTY_BYTES else ByteArray(n)
        val names = CelebiMarshal.allocStrings(n)
        val creatorCounts = if (n == 0) CelebiMarshal.EMPTY_INTS else IntArray(n)
        if (n > 0) {
            var pos = 0
            for (bucket in anchor.tags.tagsByType.values) {
                for (i in bucket.indices) {
                    val tag = bucket[i]
                    types[pos] = tag.type.id.toByte()
                    names[pos] = tag.name
                    if (tag.type == TagType.ARTIST || tag.type == TagType.GROUP) {
                        creatorCounts[pos] = creatorGlobalCountLookup(tag.type, tag.name)
                    }
                    pos += 1
                }
            }
        }
        val pageCount = anchor.pageCount.coerceAtLeast(anchor.pages.size)
        return DiscoveryFacade.buildDualAnchorQueries(
            anchor.titleJapanese,
            anchor.titlePretty,
            anchor.titleEnglish,
            pageCount,
            types,
            names,
            creatorCounts
        ).asList()
    }

    fun buildFallbackCreatorSearch(anchor: GalleryDetail): Pair<String?, String?> {
        val (types, names) = GalleryBatchCodec.packTagListTypesAndNames(anchor.tags)
        val res = DiscoveryFacade.buildFallbackCreatorSearch(
            anchor.titleJapanese,
            anchor.titlePretty,
            anchor.titleEnglish,
            types,
            names
        )
        return res[0] to res[1]
    }

    fun deduplicateAndEnrichCandidates(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>
    ): List<GallerySummary> {
        if (candidates.isEmpty()) return emptyList()
        val enriched = enrichWithLocal(candidates, localById)
        val n = enriched.size
        val ids = IntArray(n)
        val folderPaths = CelebiMarshal.allocStrings(n)
        val isLocalFlags = BooleanArray(n)
        val tagCounts = IntArray(n)
        for (i in 0 until n) {
            val s = enriched[i]
            ids[i] = s.id
            folderPaths[i] = s.localFolderPath.orEmpty()
            isLocalFlags[i] = s.isLocal
            tagCounts[i] = GalleryBatchCodec.countTags(s.tags)
        }
        val indices = DiscoveryFacade.deduplicateOtherVersionIndicesSlim(
            anchor.id,
            anchor.localFolderPath.orEmpty(),
            ids,
            folderPaths,
            isLocalFlags,
            tagCounts
        )
        return CelebiMarshal.gatherByIndices(enriched, indices)
    }

    fun rankSameWorkEditions(
        anchor: GalleryDetail,
        sameWorkEditions: List<ClassifiedPoolItem<GallerySummary>>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType
    ): List<VerifiedOtherVersion> {
        val n = sameWorkEditions.size
        if (n == 0) return emptyList()
        val summaries = ArrayList<GallerySummary>(n)
        val confidences = DoubleArray(n)
        for (i in 0 until n) {
            val entry = sameWorkEditions[i]
            summaries.add(entry.summary)
            confidences[i] = entry.classification.confidence
        }
        val batch = GalleryBatchCodec.packBatch(null, summaries)
        val anchorPages = anchor.pageCount.coerceAtLeast(anchor.pages.size)
        val dto = DiscoveryFacade.rankSameWorkEditions(
            anchorPages,
            confidences,
            CelebiMarshal.toIntArray(localById.keys),
            batch
        )
        return unpackVerifiedVersions(dto, summaries, localById, titleType, indexOffset = 0)
    }

    fun verifyAndRankCandidates(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): List<VerifiedOtherVersion> {
        if (candidates.isEmpty()) return emptyList()
        val enriched = enrichWithLocal(candidates, localById)
        val batch = GalleryBatchCodec.packBatch(anchor, enriched, globalCountLookup)
        val dto = DiscoveryFacade.verifyAndRankOtherVersions(
            0,
            CelebiMarshal.toIntArray(localById.keys),
            batch
        )
        return unpackVerifiedVersions(dto, enriched, localById, titleType, indexOffset = 1)
    }

    fun buildVersionBadges(summary: GallerySummary, isLocal: Boolean): List<String> {
        val (types, names) = GalleryBatchCodec.packTagListTypesAndNames(summary.tags)
        return DiscoveryFacade.buildVersionBadges(
            summary.language.ordinal,
            summary.titleJapanese,
            summary.titleEnglish,
            summary.title,
            types,
            names,
            isLocal
        ).asList()
    }
}
