package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.GalleryBatchCodec
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.WorkClassification
import com.kana.meta.core.policy.WorkProfile
import com.kana.meta.core.policy.WorkRelationClassifier
import com.kana.meta.scalacore.discovery.DiscoveryFacade

object RelatedBlendedCoreEngine {
    const val DETAIL_PREVIEW_MIN_ITEMS: Int = 8
    const val DETAIL_SERIES_EXPAND_MIN_ITEMS: Int = 3

    fun shouldIdleExpandDetail(
        anchor: GalleryDetail,
        snapshot: BlendedRelatedSnapshot
    ): Boolean {
        val nonSeriesSummaries = ArrayList<GallerySummary>(snapshot.nonSeriesBlendedItems.size)
        for (entry in snapshot.nonSeriesBlendedItems) {
            nonSeriesSummaries.add(entry.summary)
        }
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, nonSeriesSummaries)
        return DiscoveryFacade.shouldIdleExpandDetail(
            snapshot.hasExpandedOnline,
            snapshot.allBlendedItems.size,
            snapshot.seriesItems.size,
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

    fun collectCombinedOnlineRaw(
        anchor: GalleryDetail,
        cachedExpandedOnline: List<GallerySummary>,
        rawSeeds: List<GallerySummary>,
        titleType: TitleType
    ): List<GallerySummary> {
        val combinedOnlineRaw = ArrayList<GallerySummary>(
            cachedExpandedOnline.size + rawSeeds.size + anchor.related.size
        )
        val seenOnlineRaw = HashSet<Int>()
        for (src in listOf(cachedExpandedOnline, rawSeeds, anchor.related)) {
            for (g in src) {
                if (g.id > 0 && g.id != anchor.id && seenOnlineRaw.add(g.id)) {
                    combinedOnlineRaw.add(g.withPreferredTitle(titleType))
                }
            }
        }
        return combinedOnlineRaw
    }

    private fun unpackEntries(
        indices: IntArray,
        isOfflineFlags: BooleanArray,
        isSeriesFlags: BooleanArray?,
        fixedIsSeries: Boolean,
        badges: Array<String?>,
        isAvoidedFlags: BooleanArray,
        pool: List<GallerySummary>,
        titleType: TitleType
    ): List<BlendedRelatedEntry> {
        if (indices.isEmpty()) return emptyList()
        val out = ArrayList<BlendedRelatedEntry>(indices.size)
        for (i in indices.indices) {
            out.add(
                BlendedRelatedEntry(
                    summary = pool[indices[i] - 1].withPreferredTitle(titleType),
                    isOffline = isOfflineFlags[i],
                    isSeries = isSeriesFlags?.get(i) ?: fixedIsSeries,
                    relationBadge = badges[i],
                    isAvoided = isAvoidedFlags[i]
                )
            )
        }
        return out
    }

    fun computeBlendedCore(
        anchor: GalleryDetail,
        rawSeeds: List<GallerySummary>,
        cachedExpandedOnline: List<GallerySummary>,
        hasExpandedOnline: Boolean,
        offlineSeriesInLibrary: List<GallerySummary>,
        offlineSimilarInLibrary: List<GallerySummary>,
        offlineLibrary: List<LocalGalleryItem>,
        avoidedTags: List<Tag>,
        feedLanguage: Language,
        titleType: TitleType,
        removeAvoided: Boolean,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 },
        precomputedCombinedOnlineRaw: List<GallerySummary>? = null
    ): BlendedRelatedSnapshot {
        val combinedOnlineRaw = precomputedCombinedOnlineRaw ?: collectCombinedOnlineRaw(
            anchor = anchor,
            cachedExpandedOnline = cachedExpandedOnline,
            rawSeeds = rawSeeds,
            titleType = titleType
        )

        val seedIds = IntArray(anchor.related.size + rawSeeds.size)
        var sPos = 0
        for (r in anchor.related) {
            if (r.id > 0 && r.id != anchor.id) {
                seedIds[sPos] = r.id
                sPos += 1
            }
        }
        for (r in rawSeeds) {
            if (r.id > 0 && r.id != anchor.id) {
                seedIds[sPos] = r.id
                sPos += 1
            }
        }
        val behavioralSeedIds = if (sPos == seedIds.size) seedIds else seedIds.copyOf(sPos)

        val offIds = IntArray(offlineLibrary.size)
        var oPos = 0
        for (loc in offlineLibrary) {
            if (loc.id > 0) {
                offIds[oPos] = loc.id
                oPos += 1
            }
        }
        val offlineLibraryIds = if (oPos == offIds.size) offIds else offIds.copyOf(oPos)

        val (avoidedTypes, avoidedNames) = GalleryBatchCodec.packFlatTagTypesAndNames(avoidedTags)

        val allSummaries = ArrayList<GallerySummary>(
            combinedOnlineRaw.size + offlineSeriesInLibrary.size + offlineSimilarInLibrary.size
        )
        allSummaries.addAll(combinedOnlineRaw)
        allSummaries.addAll(offlineSeriesInLibrary)
        allSummaries.addAll(offlineSimilarInLibrary)

        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, allSummaries, globalCountLookup)
        val dto = DiscoveryFacade.computeBlendedCore(
            combinedOnlineRaw.size,
            offlineSeriesInLibrary.size,
            offlineSimilarInLibrary.size,
            behavioralSeedIds,
            offlineLibraryIds,
            avoidedTypes,
            avoidedNames,
            feedLanguage.ordinal,
            removeAvoided,
            hasExpandedOnline,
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

        val seriesItems = unpackEntries(
            indices = dto.seriesIndices,
            isOfflineFlags = dto.seriesIsOffline,
            isSeriesFlags = null,
            fixedIsSeries = true,
            badges = dto.seriesBadges,
            isAvoidedFlags = dto.seriesIsAvoided,
            pool = allSummaries,
            titleType = titleType
        )
        val nonSeriesItems = unpackEntries(
            indices = dto.nonSeriesIndices,
            isOfflineFlags = dto.nonSeriesIsOffline,
            isSeriesFlags = null,
            fixedIsSeries = false,
            badges = dto.nonSeriesBadges,
            isAvoidedFlags = dto.nonSeriesIsAvoided,
            pool = allSummaries,
            titleType = titleType
        )
        val allBlended = ArrayList<BlendedRelatedEntry>(seriesItems.size + nonSeriesItems.size)
        allBlended.addAll(seriesItems)
        allBlended.addAll(nonSeriesItems)

        val offlineOnly = unpackEntries(
            indices = dto.offlineOnlyIndices,
            isOfflineFlags = dto.offlineOnlyIsOffline,
            isSeriesFlags = dto.offlineOnlyIsSeries,
            fixedIsSeries = false,
            badges = dto.offlineOnlyBadges,
            isAvoidedFlags = dto.offlineOnlyIsAvoided,
            pool = allSummaries,
            titleType = titleType
        )
        val onlineOnly = unpackEntries(
            indices = dto.onlineOnlyIndices,
            isOfflineFlags = dto.onlineOnlyIsOffline,
            isSeriesFlags = dto.onlineOnlyIsSeries,
            fixedIsSeries = false,
            badges = dto.onlineOnlyBadges,
            isAvoidedFlags = dto.onlineOnlyIsAvoided,
            pool = allSummaries,
            titleType = titleType
        )
        val rawPoolIndices = dto.rawOnlinePoolIndices
        val rawOnlinePool = ArrayList<GallerySummary>(rawPoolIndices.size)
        for (bIdx in rawPoolIndices) {
            rawOnlinePool.add(allSummaries[bIdx - 1])
        }

        return BlendedRelatedSnapshot(
            anchorId = dto.anchorId,
            seriesItems = seriesItems,
            nonSeriesBlendedItems = nonSeriesItems,
            allBlendedItems = allBlended,
            offlineOnlyItems = offlineOnly,
            onlineOnlyItems = onlineOnly,
            rawOnlinePool = rawOnlinePool,
            hasExpandedOnline = dto.hasExpandedOnline
        )
    }

    fun deduplicateBlendedAndOnlineEditions(
        blendedCandidates: List<GallerySummary>,
        onlineCandidates: List<GallerySummary>,
        preferredLanguage: Language,
        offlineIds: Set<Int>,
        profileByKey: MutableMap<String, WorkProfile>,
        globalCountLookup: (TagType, String) -> Int
    ): Pair<List<GallerySummary>, List<GallerySummary>> {
        val blendedDedup = WorkRelationClassifier.deduplicateRelatedEditions(
            candidates = blendedCandidates,
            preferredLanguage = preferredLanguage,
            offlineIds = offlineIds,
            globalCountLookup = globalCountLookup
        )
        val onlineDedup = WorkRelationClassifier.deduplicateRelatedEditions(
            candidates = onlineCandidates,
            preferredLanguage = preferredLanguage,
            offlineIds = offlineIds,
            globalCountLookup = globalCountLookup
        )
        return blendedDedup to onlineDedup
    }

    fun orderAndDeduplicateSeries(
        anchor: GalleryDetail,
        rawCandidates: List<Pair<GallerySummary, Boolean>>,
        feedLanguage: Language,
        plan: RelatedQueryPlanner.Plan,
        removeAvoided: Boolean,
        titleType: TitleType,
        clusterHasThreePartSignal: Boolean? = null,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): List<BlendedRelatedEntry> {
        if (rawCandidates.isEmpty()) return emptyList()
        val n = rawCandidates.size
        val summaries = ArrayList<GallerySummary>(n)
        val offlineFlags = BooleanArray(n)
        for (i in 0 until n) {
            val pair = rawCandidates[i]
            summaries.add(pair.first)
            offlineFlags[i] = pair.second
        }
        val threePartMode = when (clusterHasThreePartSignal) {
            null -> -1
            false -> 0
            true -> 1
        }
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, summaries, globalCountLookup)
        val dto = DiscoveryFacade.orderAndDeduplicateSeries(
            plan.scalaHandle,
            offlineFlags,
            feedLanguage.ordinal,
            removeAvoided,
            threePartMode,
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
        return unpackEntries(
            indices = dto.seriesIndices,
            isOfflineFlags = dto.seriesIsOffline,
            isSeriesFlags = null,
            fixedIsSeries = true,
            badges = dto.seriesBadges,
            isAvoidedFlags = dto.seriesIsAvoided,
            pool = summaries,
            titleType = titleType
        )
    }

    fun orderAndDeduplicateSeriesCached(
        anchor: GalleryDetail,
        anchorProfile: WorkProfile,
        rawCandidates: List<Pair<GallerySummary, Boolean>>,
        feedLanguage: Language,
        plan: RelatedQueryPlanner.Plan,
        removeAvoided: Boolean,
        titleType: TitleType,
        clusterHasThreePartSignal: Boolean?,
        profileByKey: MutableMap<String, WorkProfile>,
        classificationByKey: MutableMap<String, WorkClassification>?,
        globalCountLookup: (TagType, String) -> Int
    ): List<BlendedRelatedEntry> = orderAndDeduplicateSeries(
        anchor = anchor,
        rawCandidates = rawCandidates,
        feedLanguage = feedLanguage,
        plan = plan,
        removeAvoided = removeAvoided,
        titleType = titleType,
        clusterHasThreePartSignal = clusterHasThreePartSignal,
        globalCountLookup = globalCountLookup
    )
}
