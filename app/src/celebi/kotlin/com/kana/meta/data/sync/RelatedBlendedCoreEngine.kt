package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.CelebiMarshal
import com.kana.meta.core.policy.GalleryBatchCodec
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.WorkClassification
import com.kana.meta.core.policy.WorkProfile
import com.kana.meta.scalacore.discovery.DiscoveryFacade

object RelatedBlendedCoreEngine {
    const val DETAIL_PREVIEW_MIN_ITEMS: Int = 8
    const val DETAIL_SERIES_EXPAND_MIN_ITEMS: Int = 3

    fun shouldIdleExpandDetail(
        anchor: GalleryDetail,
        snapshot: BlendedRelatedSnapshot
    ): Boolean {
        val nonSeriesSummaries = ArrayList<GallerySummary>(snapshot.nonSeriesBlendedItems.size)
        for (i in snapshot.nonSeriesBlendedItems.indices) {
            nonSeriesSummaries.add(snapshot.nonSeriesBlendedItems[i].summary)
        }
        val batch = GalleryBatchCodec.packBatch(anchor, nonSeriesSummaries)
        return DiscoveryFacade.shouldIdleExpandDetail(
            snapshot.hasExpandedOnline,
            snapshot.allBlendedItems.size,
            snapshot.seriesItems.size,
            batch
        )
    }

    fun collectCombinedOnlineRaw(
        anchor: GalleryDetail,
        cachedExpandedOnline: List<GallerySummary>,
        rawSeeds: List<GallerySummary>,
        titleType: TitleType
    ): List<GallerySummary> {
        val cSize = cachedExpandedOnline.size
        val rSize = rawSeeds.size
        val aSize = anchor.related.size
        val total = cSize + rSize + aSize
        if (total == 0) return emptyList()
        val allIds = IntArray(total)
        var pos = 0
        for (i in 0 until cSize) {
            allIds[pos] = cachedExpandedOnline[i].id
            pos += 1
        }
        for (i in 0 until rSize) {
            allIds[pos] = rawSeeds[i].id
            pos += 1
        }
        for (i in 0 until aSize) {
            allIds[pos] = anchor.related[i].id
            pos += 1
        }
        val selected = DiscoveryFacade.selectCombinedOnlineRawIndices(anchor.id, allIds)
        if (selected.isEmpty()) return emptyList()
        val rEnd = cSize + rSize
        val out = ArrayList<GallerySummary>(selected.size)
        for (i in selected.indices) {
            val idx = selected[i]
            val src = when {
                idx < cSize -> cachedExpandedOnline[idx]
                idx < rEnd -> rawSeeds[idx - cSize]
                else -> anchor.related[idx - rEnd]
            }
            out.add(src.withPreferredTitle(titleType))
        }
        return out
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

        val totalSeeds = anchor.related.size + rawSeeds.size
        val behavioralSeedIds = if (totalSeeds == 0) {
            CelebiMarshal.EMPTY_INTS
        } else {
            val arr = IntArray(totalSeeds)
            var sPos = 0
            for (i in anchor.related.indices) {
                arr[sPos] = anchor.related[i].id
                sPos += 1
            }
            for (i in rawSeeds.indices) {
                arr[sPos] = rawSeeds[i].id
                sPos += 1
            }
            arr
        }

        val offlineLibraryIds = if (offlineLibrary.isEmpty()) {
            CelebiMarshal.EMPTY_INTS
        } else {
            IntArray(offlineLibrary.size) { offlineLibrary[it].id }
        }

        val (avoidedTypes, avoidedNames) = GalleryBatchCodec.packFlatTagTypesAndNames(avoidedTags)

        val allSummaries = ArrayList<GallerySummary>(
            combinedOnlineRaw.size + offlineSeriesInLibrary.size + offlineSimilarInLibrary.size
        )
        allSummaries.addAll(combinedOnlineRaw)
        allSummaries.addAll(offlineSeriesInLibrary)
        allSummaries.addAll(offlineSimilarInLibrary)

        val batch = GalleryBatchCodec.packBatch(anchor, allSummaries, globalCountLookup)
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
            batch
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
        val rawOnlinePool = CelebiMarshal.gatherByIndices(allSummaries, dto.rawOnlinePoolIndices, indexOffset = 1)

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
        if (blendedCandidates.isEmpty() && onlineCandidates.isEmpty()) {
            return emptyList<GallerySummary>() to emptyList()
        }
        val combined = ArrayList<GallerySummary>(blendedCandidates.size + onlineCandidates.size)
        combined.addAll(blendedCandidates)
        combined.addAll(onlineCandidates)
        val batch = GalleryBatchCodec.packBatch(null, combined, globalCountLookup)
        val dto = DiscoveryFacade.deduplicateBlendedAndOnlineEditions(
            blendedCandidates.size,
            preferredLanguage.ordinal,
            CelebiMarshal.toIntArray(offlineIds),
            batch
        )
        val blendedDedup = CelebiMarshal.gatherByIndices(blendedCandidates, dto.blendedIndices)
        val onlineDedup = CelebiMarshal.gatherByIndices(onlineCandidates, dto.onlineIndices)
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
        val batch = GalleryBatchCodec.packBatch(anchor, summaries, globalCountLookup)
        val dto = DiscoveryFacade.orderAndDeduplicateSeries(
            plan.scalaHandle,
            offlineFlags,
            feedLanguage.ordinal,
            removeAvoided,
            threePartMode,
            batch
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
