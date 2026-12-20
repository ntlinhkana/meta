package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ClassifiedPoolItem
import com.kana.meta.core.policy.GalleryBatchCodec
import com.kana.meta.scalacore.discovery.DiscoveryFacade
import com.kana.meta.scalacore.discovery.OtherVersionsVerifyDto
import kotlin.math.abs

object OtherVersionsCoreEngine {
    const val MIN_CONFIDENCE_FLOOR: Double = 0.55

    private fun enrichWithLocal(
        candidates: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>
    ): List<GallerySummary> {
        if (candidates.isEmpty() || localById.isEmpty()) return candidates
        val out = ArrayList<GallerySummary>(candidates.size)
        for (i in candidates.indices) {
            val rawCand = candidates[i]
            val localMatch = if (rawCand.id > 0) localById[rawCand.id] else null
            val merged = if (localMatch?.detail != null &&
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
            out.add(merged)
        }
        return out
    }

    private fun unpackVerifiedVersions(
        dto: OtherVersionsVerifyDto,
        pool: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType
    ): List<VerifiedOtherVersion> {
        val indices = dto.rankedBatchIndices
        if (indices.isEmpty()) return emptyList()
        val confidences = dto.confidences
        val pageDeltas = dto.pageDeltas
        val isLocalFlags = dto.getIsLocalFlags()
        val badgesArr = dto.badges
        val out = ArrayList<VerifiedOtherVersion>(indices.size)
        for (i in indices.indices) {
            val mergedCand = pool[indices[i] - 1]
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
        val langBytes = ByteArray(versions.size) { versions[it].summary.language.ordinal.toByte() }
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
        val enrichedOffline = enrichWithLocal(offlineCandidates, localById)
        val combinedPool = ArrayList<GallerySummary>(enrichedOffline.size + extraOnlineSeeds.size)
        combinedPool.addAll(enrichedOffline)
        combinedPool.addAll(extraOnlineSeeds)
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, combinedPool, globalCountLookup)
        val dto = DiscoveryFacade.classifyOfflineOtherVersionsOnce(
            enrichedOffline.size,
            localById.keys.toIntArray(),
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
        val verified = unpackVerifiedVersions(dto.verified, combinedPool, localById, titleType)
        val retainedIndices = dto.retainedBatchIndices
        val retained = ArrayList<GallerySummary>(retainedIndices.size)
        for (bIdx in retainedIndices) {
            retained.add(combinedPool[bIdx - 1])
        }
        return OfflinePreclassification(
            verified = verified,
            retainedCandidates = retained
        )
    }

    fun buildDualAnchorQueries(
        anchor: GalleryDetail,
        creatorGlobalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): List<String> {
        val allTags = anchor.tags.allTags
        val n = allTags.size
        val types = ByteArray(n)
        val names = Array(n) { "" }
        val creatorCounts = IntArray(n)
        for (i in 0 until n) {
            val tag = allTags[i]
            types[i] = tag.type.id.toByte()
            names[i] = tag.name
            if (tag.type == TagType.ARTIST || tag.type == TagType.GROUP) {
                creatorCounts[i] = creatorGlobalCountLookup(tag.type, tag.name)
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
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, enriched)
        val indices = DiscoveryFacade.deduplicateOtherVersionIndices(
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
        val out = ArrayList<GallerySummary>(indices.size)
        for (bIdx in indices) {
            out.add(enriched[bIdx - 1])
        }
        return out
    }

    fun rankSameWorkEditions(
        anchor: GalleryDetail,
        sameWorkEditions: List<ClassifiedPoolItem<GallerySummary>>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType
    ): List<VerifiedOtherVersion> {
        val anchorPages = anchor.pageCount.coerceAtLeast(anchor.pages.size)
        val bestById = LinkedHashMap<String, VerifiedOtherVersion>(sameWorkEditions.size.coerceAtLeast(4))
        for (entry in sameWorkEditions) {
            val mergedCand = entry.summary
            val confidence = entry.classification.confidence
            if (confidence < MIN_CONFIDENCE_FLOOR) continue

            val dedupKey = if (mergedCand.id > 0) "id:${mergedCand.id}" else "p:${mergedCand.localFolderPath.orEmpty()}"
            val localMatch = if (mergedCand.id > 0) localById[mergedCand.id] else null
            val isLocal = mergedCand.isLocal || localMatch != null
            val effectiveFolder = mergedCand.localFolderPath ?: localMatch?.folderPath
            val candPages = mergedCand.pageCount
            val pageDelta = if (anchorPages > 0 && candPages > 0) abs(candPages - anchorPages) else 0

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
            val badges = buildVersionBadges(normalizedSummary, isLocal)
            val verified = VerifiedOtherVersion(
                summary = normalizedSummary,
                confidence = confidence,
                badges = badges,
                isInLocalLibrary = isLocal,
                localFolderPath = effectiveFolder,
                localCoverPath = resolvedLocalCover,
                pageDelta = pageDelta
            )

            val prev = bestById[dedupKey]
            if (prev == null || verified.confidence > prev.confidence || (verified.isInLocalLibrary && !prev.isInLocalLibrary)) {
                bestById[dedupKey] = verified
            }
        }

        return bestById.values.sortedWith(
            compareByDescending<VerifiedOtherVersion> { it.confidence + (if (it.isInLocalLibrary) 0.04 else 0.0) }
                .thenBy { it.pageDelta }
                .thenByDescending { it.summary.id }
        )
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
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, enriched, globalCountLookup)
        val dto = DiscoveryFacade.verifyAndRankOtherVersions(
            0,
            localById.keys.toIntArray(),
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
        return unpackVerifiedVersions(dto, enriched, localById, titleType)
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
