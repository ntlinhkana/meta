package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.policy.WorkClassification
import com.kana.meta.core.policy.WorkProfile
import com.kana.meta.core.policy.WorkRelationClassifier
import com.kana.meta.core.policy.WorkRelationKind

object RelatedBlendedCoreEngine {
    const val DETAIL_PREVIEW_MIN_ITEMS: Int = 8
    const val DETAIL_SERIES_EXPAND_MIN_ITEMS: Int = 3

    fun shouldIdleExpandDetail(
        anchor: GalleryDetail,
        snapshot: BlendedRelatedSnapshot
    ): Boolean {
        if (anchor.id <= 0 || snapshot.hasExpandedOnline) return false
        if (snapshot.allBlendedItems.size < DETAIL_PREVIEW_MIN_ITEMS) return true
        val distinctCross = RelatedQueryPlanner.countDistinctCrossArtists(
            anchor = anchor,
            summaries = snapshot.nonSeriesBlendedItems.map { it.summary }
        )
        if (distinctCross < 6) return true
        return snapshot.seriesItems.size < DETAIL_SERIES_EXPAND_MIN_ITEMS &&
            SeriesStemPolicy.looksLikeNumberedSeriesWork(anchor)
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
        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = anchor.id,
            sourceTags = anchor.tags.allTags,
            sourceLanguage = anchor.language,
            userOnlyLanguage = feedLanguage,
            globalAvoidedTags = avoidedTags,
            globalCountLookup = globalCountLookup,
            anchorTitleJapanese = anchor.titleJapanese,
            anchorTitlePretty = anchor.titlePretty,
            anchorTitleEnglish = anchor.titleEnglish,
            includeSeriesTierZero = true
        )

        val behavioralSeedIds = HashSet<Int>(anchor.related.size + rawSeeds.size + 4)
        for (r in anchor.related) {
            if (r.id > 0 && r.id != anchor.id) behavioralSeedIds.add(r.id)
        }
        for (r in rawSeeds) {
            if (r.id > 0 && r.id != anchor.id) behavioralSeedIds.add(r.id)
        }

        val combinedOnlineRaw = precomputedCombinedOnlineRaw ?: collectCombinedOnlineRaw(
            anchor = anchor,
            cachedExpandedOnline = cachedExpandedOnline,
            rawSeeds = rawSeeds,
            titleType = titleType
        )

        val offlineById = HashMap<Int, LocalGalleryItem>(offlineLibrary.size)
        for (loc in offlineLibrary) {
            if (loc.id > 0) offlineById[loc.id] = loc
        }

        val anchorProfile = WorkRelationClassifier.buildProfile(anchor, globalCountLookup)

        val allPoolForCluster = ArrayList<GallerySummary>(
            combinedOnlineRaw.size + offlineSeriesInLibrary.size + offlineSimilarInLibrary.size
        )
        allPoolForCluster.addAll(combinedOnlineRaw)
        allPoolForCluster.addAll(offlineSeriesInLibrary)
        allPoolForCluster.addAll(offlineSimilarInLibrary)

        val profileByKey = HashMap<String, WorkProfile>(allPoolForCluster.size * 2)
        val poolProfiles = ArrayList<WorkProfile>(allPoolForCluster.size)
        for (item in allPoolForCluster) {
            val k = summaryCacheKey(item)
            val prof = if (k != null) {
                profileByKey.getOrPut(k) { WorkRelationClassifier.buildProfile(item, globalCountLookup) }
            } else {
                WorkRelationClassifier.buildProfile(item, globalCountLookup)
            }
            poolProfiles.add(prof)
        }

        var clusterThreePart = anchorProfile.contributesThreePartSignal()
        if (!clusterThreePart) {
            for (cand in poolProfiles) {
                if (WorkRelationClassifier.isSameIdentity(anchorProfile, cand)) continue
                if (cand.contributesThreePartSignal() &&
                    WorkRelationClassifier.belongsToAnchorSeriesCluster(anchorProfile, cand)
                ) {
                    clusterThreePart = true
                    break
                }
            }
        }

        val classificationByKey = HashMap<String, WorkClassification>(allPoolForCluster.size * 2)
        val editionExcludedKeys = HashSet<String>(16)
        val onlineSeriesMatches = HashMap<Int, WorkClassification>(16)
        val unifiedSeriesSiblings = ArrayList<GallerySummary>(16)
        for (i in allPoolForCluster.indices) {
            val item = allPoolForCluster[i]
            val cand = poolProfiles[i]
            if (WorkRelationClassifier.isSameIdentity(anchorProfile, cand)) continue
            val k = summaryCacheKey(item)
            val cls = if (k != null) {
                classificationByKey.getOrPut(k) {
                    WorkRelationClassifier.classifyPair(anchorProfile, cand, clusterThreePart)
                }
            } else {
                WorkRelationClassifier.classifyPair(anchorProfile, cand, clusterThreePart)
            }
            when (cls.kind) {
                WorkRelationKind.SAME_WORK_EDITION -> {
                    if (item.id > 0) editionExcludedKeys.add("id:${item.id}")
                    item.localFolderPath?.takeIf { it.isNotBlank() }?.let { editionExcludedKeys.add("p:$it") }
                }
                WorkRelationKind.SERIES_SIBLING -> {
                    unifiedSeriesSiblings.add(item)
                    if (item.id > 0) {
                        onlineSeriesMatches[item.id] = cls
                    }
                }
                WorkRelationKind.DISTINCT_WORK -> Unit
            }
        }

        val filteredOnline = ArrayList<GallerySummary>(combinedOnlineRaw.size)
        for (g in combinedOnlineRaw) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, g.tags.allTags)
            if (removeAvoided && isAv) continue
            if ("id:${g.id}" in editionExcludedKeys) continue
            if (g.id in onlineSeriesMatches) {
                filteredOnline.add(g)
                continue
            }
            if (!RelatedQueryPlanner.passesRelevanceGate(
                    plan = plan,
                    candidateTags = g.tags.allTags,
                    isSeriesMatch = false,
                    isBehavioralSeed = g.id in behavioralSeedIds
                )
            ) {
                continue
            }
            filteredOnline.add(g)
        }

        val rankedOnline = RelatedQueryPlanner.rerankWithMmr(
            plan = plan,
            candidates = filteredOnline,
            seriesPredicate = { it.id in onlineSeriesMatches },
            lambda = RelatedQueryPlanner.ONLINE_MMR_LAMBDA,
            mmrWindow = 96,
            languageOf = { it.language },
            tagsOf = { it.tags.allTags },
            isBehavioralSeedOf = { it.id in behavioralSeedIds }
        )

        val promotedOfflineSeries = ArrayList<GallerySummary>(offlineSeriesInLibrary.size + unifiedSeriesSiblings.size)
        val promotedOfflineSeriesKeys = HashSet<String>((offlineSeriesInLibrary.size + unifiedSeriesSiblings.size) * 2)
        for (ser in offlineSeriesInLibrary) {
            val k = summaryCacheKey(ser)
            if (k != null && k in editionExcludedKeys) continue
            if (k == null || promotedOfflineSeriesKeys.add(k)) {
                promotedOfflineSeries.add(ser)
            }
        }
        for (s in unifiedSeriesSiblings) {
            val isOfflineItem = s.isLocal || (s.id > 0 && s.id in offlineById)
            if (!isOfflineItem) continue
            val k = summaryCacheKey(s)
            if (k != null && k in editionExcludedKeys) continue
            if (k == null || promotedOfflineSeriesKeys.add(k)) {
                promotedOfflineSeries.add(s)
            }
        }

        val onlineSeriesRaw = ArrayList<Pair<GallerySummary, Boolean>>(onlineSeriesMatches.size)
        for (onl in rankedOnline) {
            if (onl.id in onlineSeriesMatches) {
                onlineSeriesRaw.add(onl to (onl.id in offlineById))
            }
        }
        val rawSeriesPool = ArrayList<Pair<GallerySummary, Boolean>>(
            promotedOfflineSeries.size + onlineSeriesRaw.size
        )
        for (ser in promotedOfflineSeries) {
            rawSeriesPool.add(ser to true)
        }
        rawSeriesPool.addAll(onlineSeriesRaw)

        val seriesEntries = orderAndDeduplicateSeriesCached(
            anchor = anchor,
            anchorProfile = anchorProfile,
            rawCandidates = rawSeriesPool,
            feedLanguage = feedLanguage,
            plan = plan,
            removeAvoided = removeAvoided,
            titleType = titleType,
            clusterHasThreePartSignal = clusterThreePart,
            profileByKey = profileByKey,
            classificationByKey = classificationByKey,
            globalCountLookup = globalCountLookup
        )

        val seriesSeenIds = HashSet<Int>(seriesEntries.size * 2)
        val seriesSeenPaths = HashSet<String>(seriesEntries.size)
        for (entry in seriesEntries) {
            if (entry.summary.id > 0) seriesSeenIds.add(entry.summary.id)
            entry.summary.localFolderPath?.takeIf { it.isNotBlank() }?.let { seriesSeenPaths.add(it) }
        }
        for (onlId in onlineSeriesMatches.keys) {
            seriesSeenIds.add(onlId)
        }
        for (ser in promotedOfflineSeries) {
            if (ser.id > 0) seriesSeenIds.add(ser.id)
            ser.localFolderPath?.takeIf { it.isNotBlank() }?.let { seriesSeenPaths.add(it) }
        }

        val mergedNonSeriesRaw = ArrayList<Pair<GallerySummary, Boolean>>(
            offlineSimilarInLibrary.size + rankedOnline.size
        )
        val nonSeriesSeenIds = HashSet<Int>(seriesSeenIds)
        val nonSeriesSeenPaths = HashSet<String>(seriesSeenPaths)

        for (sim in offlineSimilarInLibrary) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, sim.tags.allTags)
            if (removeAvoided && isAv) continue
            if (anchor.id > 0 && sim.id == anchor.id) continue
            if (!anchor.localFolderPath.isNullOrBlank() && sim.localFolderPath == anchor.localFolderPath) continue
            val kId = if (sim.id > 0) "id:${sim.id}" else ""
            val kPath = sim.localFolderPath?.takeIf { it.isNotBlank() }?.let { "p:$it" }.orEmpty()
            if (kId in editionExcludedKeys || kPath in editionExcludedKeys) continue
            val pathKey = sim.localFolderPath?.trim().orEmpty()
            if (sim.id > 0 && !nonSeriesSeenIds.add(sim.id)) continue
            if (sim.id <= 0) {
                if (pathKey.isEmpty() || !nonSeriesSeenPaths.add(pathKey)) continue
            }
            mergedNonSeriesRaw.add(sim.withPreferredTitle(titleType) to true)
        }
        for (onl in rankedOnline) {
            if (onl.id in nonSeriesSeenIds) continue
            if ("id:${onl.id}" in editionExcludedKeys) continue
            nonSeriesSeenIds.add(onl.id)
            mergedNonSeriesRaw.add(onl to (onl.id in offlineById))
        }

        val preferredLang = if (feedLanguage != Language.ALL && feedLanguage != Language.UNKNOWN) {
            feedLanguage
        } else {
            anchor.language
        }
        val onlineNonSeriesCandidates = rankedOnline.filter {
            it.id !in onlineSeriesMatches && "id:${it.id}" !in editionExcludedKeys
        }
        val (dedupNonSeriesSummaries, onlineNonSeriesDedup) = deduplicateBlendedAndOnlineEditions(
            blendedCandidates = mergedNonSeriesRaw.map { it.first },
            onlineCandidates = onlineNonSeriesCandidates,
            preferredLanguage = preferredLang,
            offlineIds = offlineById.keys,
            profileByKey = profileByKey,
            globalCountLookup = globalCountLookup
        )
        val dedupNonSeriesPairs = dedupNonSeriesSummaries.map { sum ->
            sum to (sum.isLocal || (sum.id > 0 && sum.id in offlineById))
        }

        val mmrNonSeries = RelatedQueryPlanner.rerankWithMmr(
            plan = plan,
            candidates = dedupNonSeriesPairs,
            seriesPredicate = { false },
            lambda = RelatedQueryPlanner.ONLINE_MMR_LAMBDA,
            mmrWindow = 96,
            languageOf = { it.first.language },
            tagsOf = { it.first.tags.allTags },
            isBehavioralSeedOf = { it.first.id in behavioralSeedIds }
        )

        val nonSeriesEntries = mmrNonSeries.map { (sum, isOff) ->
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, sum.tags.allTags)
            val badge = RelatedQueryPlanner.describeRelationBadge(
                anchor = anchor,
                candidate = sum,
                isSeriesMatch = false,
                isOfflineSaved = isOff
            )
            BlendedRelatedEntry(
                summary = sum,
                isOffline = isOff,
                isSeries = false,
                relationBadge = badge,
                isAvoided = isAv
            )
        }

        val allBlended = ArrayList<BlendedRelatedEntry>(seriesEntries.size + nonSeriesEntries.size)
        allBlended.addAll(seriesEntries)
        allBlended.addAll(nonSeriesEntries)

        val offlineSeriesOrdered = orderAndDeduplicateSeriesCached(
            anchor = anchor,
            anchorProfile = anchorProfile,
            rawCandidates = promotedOfflineSeries.map { it to true },
            feedLanguage = feedLanguage,
            plan = plan,
            removeAvoided = removeAvoided,
            titleType = titleType,
            clusterHasThreePartSignal = clusterThreePart,
            profileByKey = profileByKey,
            classificationByKey = classificationByKey,
            globalCountLookup = globalCountLookup
        )
        val offlineOnly = ArrayList<BlendedRelatedEntry>(offlineSeriesOrdered.size + offlineSimilarInLibrary.size)
        val offSeen = HashSet<String>()
        for (entry in offlineSeriesOrdered) {
            val lp = entry.summary.localFolderPath?.takeIf { it.isNotBlank() }
            val k = if (entry.summary.id > 0) "id:${entry.summary.id}" else if (lp != null) "p:$lp" else continue
            if (offSeen.add(k)) {
                offlineOnly.add(entry)
            }
        }
        for (sim in offlineSimilarInLibrary) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, sim.tags.allTags)
            if (removeAvoided && isAv) continue
            val lp = sim.localFolderPath?.takeIf { it.isNotBlank() }
            val k = if (sim.id > 0) "id:${sim.id}" else if (lp != null) "p:$lp" else continue
            if (k in editionExcludedKeys) continue
            if (offSeen.add(k)) {
                val badge = RelatedQueryPlanner.describeRelationBadge(
                    anchor = anchor,
                    candidate = sim,
                    isSeriesMatch = false,
                    isOfflineSaved = true
                )
                offlineOnly.add(
                    BlendedRelatedEntry(
                        summary = sim.withPreferredTitle(titleType),
                        isOffline = true,
                        isSeries = false,
                        relationBadge = badge,
                        isAvoided = isAv
                    )
                )
            }
        }

        val onlineSeriesOrdered = orderAndDeduplicateSeriesCached(
            anchor = anchor,
            anchorProfile = anchorProfile,
            rawCandidates = onlineSeriesRaw,
            feedLanguage = feedLanguage,
            plan = plan,
            removeAvoided = removeAvoided,
            titleType = titleType,
            clusterHasThreePartSignal = clusterThreePart,
            profileByKey = profileByKey,
            classificationByKey = classificationByKey,
            globalCountLookup = globalCountLookup
        )
        val onlineOnly = ArrayList<BlendedRelatedEntry>(onlineSeriesOrdered.size + onlineNonSeriesDedup.size)
        onlineOnly.addAll(onlineSeriesOrdered)
        for (onl in onlineNonSeriesDedup) {
            val isOff = onl.id in offlineById
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, onl.tags.allTags)
            onlineOnly.add(
                BlendedRelatedEntry(
                    summary = onl,
                    isOffline = isOff,
                    isSeries = false,
                    relationBadge = RelatedQueryPlanner.describeRelationBadge(
                        anchor = anchor,
                        candidate = onl,
                        isSeriesMatch = false,
                        isOfflineSaved = isOff
                    ),
                    isAvoided = isAv
                )
            )
        }

        return BlendedRelatedSnapshot(
            anchorId = anchor.id,
            seriesItems = seriesEntries,
            nonSeriesBlendedItems = nonSeriesEntries,
            allBlendedItems = allBlended,
            offlineOnlyItems = offlineOnly,
            onlineOnlyItems = onlineOnly,
            rawOnlinePool = rankedOnline,
            hasExpandedOnline = hasExpandedOnline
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
        fun profileFor(s: GallerySummary): WorkProfile {
            val k = summaryCacheKey(s)
            return if (k != null) {
                profileByKey.getOrPut(k) { WorkRelationClassifier.buildProfile(s, globalCountLookup) }
            } else {
                WorkRelationClassifier.buildProfile(s, globalCountLookup)
            }
        }

        val prefLang = preferredLanguage.takeIf { it != Language.ALL && it != Language.UNKNOWN }
        val onlineById = HashMap<Int, GallerySummary>(onlineCandidates.size * 2)
        val onlineOrderById = HashMap<Int, Int>(onlineCandidates.size * 2)
        for (idx in onlineCandidates.indices) {
            val onl = onlineCandidates[idx]
            if (onl.id > 0 && onl.id !in onlineById) {
                onlineById[onl.id] = onl
                onlineOrderById[onl.id] = idx
            }
        }

        val blendedProfiles = ArrayList<WorkProfile>(blendedCandidates.size)
        for (c in blendedCandidates) {
            blendedProfiles.add(profileFor(c))
        }

        val clusters = ArrayList<MutableList<Int>>(blendedCandidates.size)
        for (i in blendedCandidates.indices) {
            val p = blendedProfiles[i]
            var matchedClusterIdx = -1
            for (cIdx in clusters.indices) {
                val repIdx = clusters[cIdx][0]
                val rep = blendedProfiles[repIdx]
                val threePart = p.contributesThreePartSignal() || rep.contributesThreePartSignal()
                if (WorkRelationClassifier.classifyPair(rep, p, threePart).kind == WorkRelationKind.SAME_WORK_EDITION) {
                    matchedClusterIdx = cIdx
                    break
                }
            }
            if (matchedClusterIdx >= 0) {
                clusters[matchedClusterIdx].add(i)
            } else {
                clusters.add(mutableListOf(i))
            }
        }

        val blendedOut = ArrayList<GallerySummary>(clusters.size)
        val onlineClusterReps = ArrayList<Pair<WorkProfile, MutableList<GallerySummary>>>(clusters.size)
        val visitedOnlineIds = HashSet<Int>(onlineById.size * 2)
        for (group in clusters) {
            if (group.size == 1) {
                val only = blendedCandidates[group[0]]
                blendedOut.add(only)
                val onlMatch = if (only.id > 0) onlineById[only.id] else null
                if (onlMatch != null && visitedOnlineIds.add(onlMatch.id)) {
                    onlineClusterReps.add(blendedProfiles[group[0]] to mutableListOf(onlMatch))
                }
                continue
            }
            var bestIdx = group[0]
            var bestScore = editionPreferenceScore(blendedCandidates[bestIdx], prefLang, offlineIds)
            var onlineMembers: MutableList<GallerySummary>? = null
            for (k in group.indices) {
                val idx = group[k]
                val cand = blendedCandidates[idx]
                if (k > 0) {
                    val sc = editionPreferenceScore(cand, prefLang, offlineIds)
                    if (sc > bestScore) {
                        bestScore = sc
                        bestIdx = idx
                    }
                }
                val onlMatch = if (cand.id > 0) onlineById[cand.id] else null
                if (onlMatch != null && visitedOnlineIds.add(onlMatch.id)) {
                    if (onlineMembers == null) onlineMembers = ArrayList(group.size)
                    onlineMembers.add(onlMatch)
                }
            }
            blendedOut.add(blendedCandidates[bestIdx])
            if (onlineMembers != null) {
                onlineClusterReps.add(blendedProfiles[group[0]] to onlineMembers)
            }
        }

        for (onl in onlineCandidates) {
            if (onl.id <= 0 || !visitedOnlineIds.add(onl.id)) continue
            val p = profileFor(onl)
            var matchedIdx = -1
            for (cIdx in onlineClusterReps.indices) {
                val rep = onlineClusterReps[cIdx].first
                val threePart = p.contributesThreePartSignal() || rep.contributesThreePartSignal()
                if (WorkRelationClassifier.classifyPair(rep, p, threePart).kind == WorkRelationKind.SAME_WORK_EDITION) {
                    matchedIdx = cIdx
                    break
                }
            }
            if (matchedIdx >= 0) {
                onlineClusterReps[matchedIdx].second.add(onl)
            } else {
                onlineClusterReps.add(p to mutableListOf(onl))
            }
        }

        val orderedOnline = ArrayList<Pair<Int, GallerySummary>>(onlineClusterReps.size)
        for ((_, members) in onlineClusterReps) {
            var earliestOrder = Int.MAX_VALUE
            var bestMember = members[0]
            var bestScore = Int.MIN_VALUE
            for (m in members) {
                val ord = onlineOrderById[m.id] ?: Int.MAX_VALUE
                if (ord < earliestOrder) earliestOrder = ord
                val sc = editionPreferenceScore(m, prefLang, offlineIds)
                if (sc > bestScore) {
                    bestScore = sc
                    bestMember = m
                }
            }
            orderedOnline.add(earliestOrder to bestMember)
        }
        orderedOnline.sortBy { it.first }
        val onlineOut = ArrayList<GallerySummary>(orderedOnline.size)
        for (pair in orderedOnline) {
            onlineOut.add(pair.second)
        }
        return blendedOut to onlineOut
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
        val anchorProfile = WorkRelationClassifier.buildProfile(anchor, globalCountLookup)
        val profileByKey = HashMap<String, WorkProfile>(rawCandidates.size * 2)
        return orderAndDeduplicateSeriesCached(
            anchor = anchor,
            anchorProfile = anchorProfile,
            rawCandidates = rawCandidates,
            feedLanguage = feedLanguage,
            plan = plan,
            removeAvoided = removeAvoided,
            titleType = titleType,
            clusterHasThreePartSignal = clusterHasThreePartSignal,
            profileByKey = profileByKey,
            classificationByKey = null,
            globalCountLookup = globalCountLookup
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
    ): List<BlendedRelatedEntry> {
        if (rawCandidates.isEmpty()) return emptyList()
        class CandidateSlot(
            val summary: GallerySummary,
            val profile: WorkProfile,
            val isOffline: Boolean,
            val isAvoided: Boolean,
            val partNumber: Int?,
            val confidence: Double
        )

        fun profileFor(s: GallerySummary): WorkProfile {
            val k = summaryCacheKey(s)
            return if (k != null) {
                profileByKey.getOrPut(k) { WorkRelationClassifier.buildProfile(s, globalCountLookup) }
            } else {
                WorkRelationClassifier.buildProfile(s, globalCountLookup)
            }
        }

        val candidateProfiles = ArrayList<WorkProfile>(rawCandidates.size)
        for ((rawSum, _) in rawCandidates) {
            candidateProfiles.add(profileFor(rawSum))
        }

        val effectiveThreePart = clusterHasThreePartSignal ?: run {
            var threePart = anchorProfile.contributesThreePartSignal()
            if (!threePart) {
                for (cand in candidateProfiles) {
                    if (WorkRelationClassifier.isSameIdentity(anchorProfile, cand)) continue
                    if (cand.contributesThreePartSignal() &&
                        WorkRelationClassifier.belongsToAnchorSeriesCluster(anchorProfile, cand)
                    ) {
                        threePart = true
                        break
                    }
                }
            }
            threePart
        }
        val anchorPart = anchorProfile.resolvedPart(effectiveThreePart)

        val byPart = LinkedHashMap<Int, CandidateSlot>(8)
        val unnumberedClusters = ArrayList<CandidateSlot>(4)
        val seenIds = HashSet<Int>(rawCandidates.size * 2)
        val seenPaths = HashSet<String>(rawCandidates.size)
        val anchorLang = anchor.language.takeIf { it != Language.UNKNOWN && it != Language.ALL }
        val userLang = feedLanguage.takeIf { it != Language.UNKNOWN && it != Language.ALL }

        fun editionPriority(slot: CandidateSlot): Int {
            var p = 0
            if (anchorLang != null && slot.summary.language == anchorLang) p += 8
            if (userLang != null && slot.summary.language == userLang) p += 4
            if (slot.isOffline) p += 2
            return p
        }

        fun isBetterEdition(cand: CandidateSlot, cur: CandidateSlot): Boolean {
            val pDiff = editionPriority(cand) - editionPriority(cur)
            if (pDiff != 0) return pDiff > 0
            val cDiff = cand.confidence.compareTo(cur.confidence)
            if (cDiff != 0) return cDiff > 0
            return cand.summary.id > cur.summary.id
        }

        for (idx in rawCandidates.indices) {
            val (rawSum, isOff) = rawCandidates[idx]
            if (anchor.id > 0 && rawSum.id == anchor.id) continue
            if (!anchor.localFolderPath.isNullOrBlank() && rawSum.localFolderPath == anchor.localFolderPath) continue
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, rawSum.tags.allTags)
            if (removeAvoided && isAv) continue

            val candProfile = candidateProfiles[idx]
            val cacheKey = summaryCacheKey(rawSum)
            val cls = if (classificationByKey != null && cacheKey != null) {
                classificationByKey.getOrPut(cacheKey) {
                    WorkRelationClassifier.classifyPair(anchorProfile, candProfile, effectiveThreePart)
                }
            } else {
                WorkRelationClassifier.classifyPair(anchorProfile, candProfile, effectiveThreePart)
            }
            if (cls.kind != WorkRelationKind.SERIES_SIBLING) continue

            val partNum = cls.resolvedCandidatePart ?: candProfile.resolvedPart(effectiveThreePart)
            if (anchorPart != null && partNum != null && anchorPart == partNum) continue

            if (rawSum.id > 0 && !seenIds.add(rawSum.id)) continue
            val lp = rawSum.localFolderPath?.trim().orEmpty()
            if (rawSum.id <= 0 && (lp.isEmpty() || !seenPaths.add(lp))) continue

            val normalized = rawSum.withPreferredTitle(titleType)
            val slot = CandidateSlot(
                summary = normalized,
                profile = candProfile,
                isOffline = isOff,
                isAvoided = isAv,
                partNumber = partNum,
                confidence = cls.confidence
            )

            if (partNum != null) {
                val prev = byPart[partNum]
                if (prev == null || isBetterEdition(slot, prev)) {
                    byPart[partNum] = slot
                }
            } else {
                var mergedIdx = -1
                for (cIdx in unnumberedClusters.indices) {
                    val repProfile = unnumberedClusters[cIdx].profile
                    val sameEd = if (WorkRelationClassifier.isSameIdentity(repProfile, candProfile)) {
                        true
                    } else {
                        val pairThreePart = effectiveThreePart ||
                            repProfile.contributesThreePartSignal() ||
                            candProfile.contributesThreePartSignal()
                        WorkRelationClassifier.classifyPair(repProfile, candProfile, pairThreePart).kind == WorkRelationKind.SAME_WORK_EDITION
                    }
                    if (sameEd) {
                        mergedIdx = cIdx
                        break
                    }
                }
                if (mergedIdx >= 0) {
                    if (isBetterEdition(slot, unnumberedClusters[mergedIdx])) {
                        unnumberedClusters[mergedIdx] = slot
                    }
                } else {
                    unnumberedClusters.add(slot)
                }
            }
        }

        val remainingUnnumbered = ArrayList<CandidateSlot>(unnumberedClusters.size)
        for (unnumberedSlot in unnumberedClusters) {
            var matchedPartKey: Int? = null
            for ((partKey, numberedSlot) in byPart) {
                val sameEd = if (WorkRelationClassifier.isSameIdentity(numberedSlot.profile, unnumberedSlot.profile)) {
                    true
                } else {
                    val pairThreePart = effectiveThreePart ||
                        numberedSlot.profile.contributesThreePartSignal() ||
                        unnumberedSlot.profile.contributesThreePartSignal()
                    WorkRelationClassifier.classifyPair(
                        numberedSlot.profile,
                        unnumberedSlot.profile,
                        pairThreePart
                    ).kind == WorkRelationKind.SAME_WORK_EDITION
                }
                if (sameEd) {
                    matchedPartKey = partKey
                    break
                }
            }
            if (matchedPartKey != null) {
                val existing = byPart.getValue(matchedPartKey)
                if (isBetterEdition(unnumberedSlot, existing)) {
                    byPart[matchedPartKey] = CandidateSlot(
                        summary = unnumberedSlot.summary,
                        profile = unnumberedSlot.profile,
                        isOffline = unnumberedSlot.isOffline,
                        isAvoided = unnumberedSlot.isAvoided,
                        partNumber = existing.partNumber,
                        confidence = maxOf(existing.confidence, unnumberedSlot.confidence)
                    )
                }
            } else {
                remainingUnnumbered.add(unnumberedSlot)
            }
        }

        val numberedSorted = byPart.values.sortedBy { it.partNumber ?: Int.MAX_VALUE }
        val numberedIds = HashSet<Int>(numberedSorted.size * 2)
        val numberedPaths = HashSet<String>(numberedSorted.size * 2)
        for (slot in numberedSorted) {
            if (slot.summary.id > 0) numberedIds.add(slot.summary.id)
            slot.summary.localFolderPath?.takeIf { it.isNotBlank() }?.let { numberedPaths.add(it) }
        }
        val unnumberedSorted = remainingUnnumbered
            .filterNot { slot ->
                (slot.summary.id > 0 && slot.summary.id in numberedIds) ||
                    (!slot.summary.localFolderPath.isNullOrBlank() && slot.summary.localFolderPath in numberedPaths)
            }
            .sortedBy { it.summary.id }
        val out = ArrayList<BlendedRelatedEntry>(numberedSorted.size + unnumberedSorted.size)
        for (slot in numberedSorted) {
            val badge = when (slot.partNumber) {
                0 -> "Prologue"
                99 -> "Extra"
                else -> "Part ${slot.partNumber}"
            }
            out.add(
                BlendedRelatedEntry(
                    summary = slot.summary,
                    isOffline = slot.isOffline,
                    isSeries = true,
                    relationBadge = badge,
                    isAvoided = slot.isAvoided
                )
            )
        }
        for (slot in unnumberedSorted) {
            out.add(
                BlendedRelatedEntry(
                    summary = slot.summary,
                    isOffline = slot.isOffline,
                    isSeries = true,
                    relationBadge = "Series",
                    isAvoided = slot.isAvoided
                )
            )
        }
        return out
    }

    private fun summaryCacheKey(s: GallerySummary): String? {
        if (s.id > 0) return "id:${s.id}"
        val lp = s.localFolderPath?.takeIf { it.isNotBlank() } ?: return null
        return "p:$lp"
    }

    private fun editionPreferenceScore(
        summary: GallerySummary,
        preferredLanguage: Language?,
        offlineIds: Set<Int>
    ): Int {
        var score = 0
        if (preferredLanguage != null && summary.language == preferredLanguage) score += 8
        if (summary.isLocal || (summary.id > 0 && summary.id in offlineIds)) score += 4
        if (SeriesStemPolicy.hasUncensoredMarker(summary)) score += 1
        return score
    }
}
