package com.kana.meta.data.sync

import android.os.SystemClock
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.tags.OfflineSimilarityRecommendations
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class BlendedRelatedEntry(
    val summary: GallerySummary,
    val isOffline: Boolean,
    val isSeries: Boolean,
    val relationBadge: String?,
    val isAvoided: Boolean
)

data class BlendedRelatedSnapshot(
    val anchorId: Int,
    val seriesItems: List<BlendedRelatedEntry> = emptyList(),
    val nonSeriesBlendedItems: List<BlendedRelatedEntry> = emptyList(),
    val allBlendedItems: List<BlendedRelatedEntry> = emptyList(),
    val offlineOnlyItems: List<BlendedRelatedEntry> = emptyList(),
    val onlineOnlyItems: List<BlendedRelatedEntry> = emptyList(),
    val rawOnlinePool: List<GallerySummary> = emptyList(),
    val hasExpandedOnline: Boolean = false
)

class RelatedBlendedRepository(
    private val api: NhentaiApi,
    private val apiCache: MetaApiCache,
    private val database: MetaDatabase,
    private val tagSearchIndex: PascalTagSearchIndex,
    private val gallerySearchIndex: PascalGallerySearchIndex,
    private val networkMonitor: NetworkMonitor
) {
    private val sessionExpandedPool = ConcurrentHashMap<String, List<GallerySummary>>()
    private val rateLimitedUntilElapsedMs = AtomicLong(0L)

    fun clearMemory() {
        sessionExpandedPool.clear()
    }

    fun isInRateLimitCooldown(): Boolean {
        return SystemClock.elapsedRealtime() < rateLimitedUntilElapsedMs.get()
    }

    fun recordRateLimitIfApplicable(error: Throwable?) {
        if (error == null) return
        val status = when (error) {
            is MetaApiException -> error.statusCode
            is NhentaiApi.HttpStatusException -> error.code
            else -> 0
        }
        if (status == 429) {
            rateLimitedUntilElapsedMs.set(SystemClock.elapsedRealtime() + RATE_LIMIT_COOLDOWN_MS)
        }
    }

    suspend fun computeBlended(
        anchor: GalleryDetail,
        rawSeeds: List<GallerySummary>,
        offlineLibrary: List<LocalGalleryItem>,
        feedLanguage: Language,
        titleType: TitleType,
        useAccountTags: Boolean,
        removeAvoided: Boolean,
        maxSeries: Int = 12,
        maxSimilar: Int = 24,
        explicitOnlinePool: List<GallerySummary>? = null
    ): BlendedRelatedSnapshot = withContext(Dispatchers.Default) {
        runSuspendCatching { tagSearchIndex.ensureLoaded() }
        val avoidedTags = runSuspendCatching { database.getAvoidedTags(useAccountTags) }.getOrDefault(emptyList())
        val tagSig = ApiCachePolicy.buildTagFilterSignature(
            tags = avoidedTags,
            removeAvoided = removeAvoided
        )
        val cacheKey = ApiCachePolicy.buildExpandedRelatedCacheKey(anchor.id, feedLanguage, tagSig)

        val offlineRecs = if (offlineLibrary.isNotEmpty()) {
            gallerySearchIndex.recommendFromLocalLibrary(
                anchorDetail = anchor,
                localItems = offlineLibrary,
                preferredTitle = titleType,
                maxSeries = maxSeries,
                maxSimilar = maxSimilar
            )
        } else {
            OfflineSimilarityRecommendations()
        }

        val cachedExpanded = if (explicitOnlinePool != null) {
            explicitOnlinePool to true
        } else if (anchor.id > 0) {
            val mem = sessionExpandedPool[cacheKey]
            if (!mem.isNullOrEmpty()) {
                mem to true
            } else {
                val disk = withContext(Dispatchers.IO) {
                    apiCache.getExpandedRelated(anchor.id, feedLanguage, tagSig)
                }
                if (disk.freshness == CacheFreshness.FRESH && !disk.value.isNullOrEmpty()) {
                    sessionExpandedPool[cacheKey] = disk.value
                    disk.value to true
                } else {
                    emptyList<GallerySummary>() to false
                }
            }
        } else {
            emptyList<GallerySummary>() to false
        }

        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = anchor.id,
            sourceTags = anchor.tags.allTags,
            sourceLanguage = anchor.language,
            userOnlyLanguage = feedLanguage,
            globalAvoidedTags = avoidedTags,
            globalCountLookup = tagSearchIndex::lookupGlobalCount
        )

        val combinedOnlineRaw = ArrayList<GallerySummary>(cachedExpanded.first.size + rawSeeds.size + anchor.related.size)
        val seenOnlineRaw = HashSet<Int>()
        for (src in listOf(cachedExpanded.first, rawSeeds, anchor.related)) {
            for (g in src) {
                if (g.id > 0 && g.id != anchor.id && seenOnlineRaw.add(g.id)) {
                    combinedOnlineRaw.add(g.withPreferredTitle(titleType))
                }
            }
        }

        val filteredOnline = ArrayList<GallerySummary>(combinedOnlineRaw.size)
        for (g in combinedOnlineRaw) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, g.tags.allTags)
            if (removeAvoided && isAv) continue
            filteredOnline.add(g)
        }

        val anchorTitle = anchor.displayTitle(titleType)
        val onlineSeriesIds = HashSet<Int>()
        for (g in filteredOnline) {
            if (RelatedQueryPlanner.isTitleSeriesMatch(anchorTitle, anchor.tags.allTags, g.title, g.tags.allTags)) {
                onlineSeriesIds.add(g.id)
            }
        }

        val rankedOnline = RelatedQueryPlanner.rerankWithMmr(
            plan = plan,
            candidates = filteredOnline,
            seriesPredicate = { it.id in onlineSeriesIds },
            lambda = RelatedQueryPlanner.ONLINE_MMR_LAMBDA,
            mmrWindow = 64,
            languageOf = { it.language },
            tagsOf = { it.tags.allTags }
        )

        val offlineById = HashMap<Int, LocalGalleryItem>(offlineLibrary.size)
        for (loc in offlineLibrary) {
            if (loc.id > 0) offlineById[loc.id] = loc
        }

        val seriesEntries = ArrayList<BlendedRelatedEntry>(offlineRecs.seriesInLibrary.size + onlineSeriesIds.size)
        val seriesSeenIds = HashSet<Int>()
        val seriesSeenPaths = HashSet<String>()

        for (ser in offlineRecs.seriesInLibrary) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, ser.tags.allTags)
            if (removeAvoided && isAv) continue
            if (anchor.id > 0 && ser.id == anchor.id) continue
            if (!anchor.localFolderPath.isNullOrBlank() && ser.localFolderPath == anchor.localFolderPath) continue
            val pathKey = ser.localFolderPath.orEmpty()
            if (ser.id > 0 && !seriesSeenIds.add(ser.id)) continue
            if (ser.id <= 0 && pathKey.isNotEmpty() && !seriesSeenPaths.add(pathKey)) continue
            seriesEntries.add(
                BlendedRelatedEntry(
                    summary = ser.withPreferredTitle(titleType),
                    isOffline = true,
                    isSeries = true,
                    relationBadge = "Series",
                    isAvoided = isAv
                )
            )
        }
        for (onl in rankedOnline) {
            if (onl.id !in onlineSeriesIds) continue
            if (!seriesSeenIds.add(onl.id)) continue
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, onl.tags.allTags)
            val savedOff = onl.id in offlineById
            seriesEntries.add(
                BlendedRelatedEntry(
                    summary = onl,
                    isOffline = savedOff,
                    isSeries = true,
                    relationBadge = "Series",
                    isAvoided = isAv
                )
            )
        }

        val mergedNonSeriesRaw = ArrayList<Pair<GallerySummary, Boolean>>(
            offlineRecs.similarInLibrary.size + rankedOnline.size
        )
        val nonSeriesSeenIds = HashSet<Int>(seriesSeenIds)
        val nonSeriesSeenPaths = HashSet<String>(seriesSeenPaths)

        for (sim in offlineRecs.similarInLibrary) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, sim.tags.allTags)
            if (removeAvoided && isAv) continue
            if (anchor.id > 0 && sim.id == anchor.id) continue
            if (!anchor.localFolderPath.isNullOrBlank() && sim.localFolderPath == anchor.localFolderPath) continue
            val pathKey = sim.localFolderPath.orEmpty()
            if (sim.id > 0 && !nonSeriesSeenIds.add(sim.id)) continue
            if (sim.id <= 0 && pathKey.isNotEmpty() && !nonSeriesSeenPaths.add(pathKey)) continue
            mergedNonSeriesRaw.add(sim.withPreferredTitle(titleType) to true)
        }
        for (onl in rankedOnline) {
            if (onl.id in nonSeriesSeenIds) continue
            nonSeriesSeenIds.add(onl.id)
            mergedNonSeriesRaw.add(onl to (onl.id in offlineById))
        }

        val mmrNonSeries = RelatedQueryPlanner.rerankWithMmr(
            plan = plan,
            candidates = mergedNonSeriesRaw,
            seriesPredicate = { false },
            lambda = RelatedQueryPlanner.ONLINE_MMR_LAMBDA,
            mmrWindow = 64,
            languageOf = { it.first.language },
            tagsOf = { it.first.tags.allTags }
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

        val offlineOnly = ArrayList<BlendedRelatedEntry>(offlineRecs.seriesInLibrary.size + offlineRecs.similarInLibrary.size)
        val offSeen = HashSet<String>()
        for (ser in offlineRecs.seriesInLibrary) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, ser.tags.allTags)
            if (removeAvoided && isAv) continue
            val k = if (ser.id > 0) "id:${ser.id}" else "p:${ser.localFolderPath}"
            if (offSeen.add(k)) {
                offlineOnly.add(
                    BlendedRelatedEntry(
                        summary = ser.withPreferredTitle(titleType),
                        isOffline = true,
                        isSeries = true,
                        relationBadge = "Series",
                        isAvoided = isAv
                    )
                )
            }
        }
        for (sim in offlineRecs.similarInLibrary) {
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, sim.tags.allTags)
            if (removeAvoided && isAv) continue
            val k = if (sim.id > 0) "id:${sim.id}" else "p:${sim.localFolderPath}"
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

        val onlineOnly = rankedOnline.map { onl ->
            val isSer = onl.id in onlineSeriesIds
            val isOff = onl.id in offlineById
            val isAv = RelatedQueryPlanner.hasAvoidedTag(plan, onl.tags.allTags)
            BlendedRelatedEntry(
                summary = onl,
                isOffline = isOff,
                isSeries = isSer,
                relationBadge = RelatedQueryPlanner.describeRelationBadge(
                    anchor = anchor,
                    candidate = onl,
                    isSeriesMatch = isSer,
                    isOfflineSaved = isOff
                ),
                isAvoided = isAv
            )
        }

        BlendedRelatedSnapshot(
            anchorId = anchor.id,
            seriesItems = seriesEntries,
            nonSeriesBlendedItems = nonSeriesEntries,
            allBlendedItems = allBlended,
            offlineOnlyItems = offlineOnly,
            onlineOnlyItems = onlineOnly,
            rawOnlinePool = rankedOnline,
            hasExpandedOnline = cachedExpanded.second
        )
    }

    suspend fun maybeExpandDetailTierOne(
        anchor: GalleryDetail,
        currentSnapshot: BlendedRelatedSnapshot,
        offlineLibrary: List<LocalGalleryItem>,
        feedLanguage: Language,
        titleType: TitleType,
        useAccountTags: Boolean,
        removeAvoided: Boolean
    ): BlendedRelatedSnapshot? {
        if (anchor.id <= 0) return null
        if (currentSnapshot.hasExpandedOnline) return null
        if (currentSnapshot.allBlendedItems.size >= DETAIL_PREVIEW_MIN_ITEMS) return null
        if (!networkMonitor.isOnline || isInRateLimitCooldown()) return null

        runSuspendCatching { tagSearchIndex.ensureLoaded() }
        val avoidedTags = runSuspendCatching { database.getAvoidedTags(useAccountTags) }.getOrDefault(emptyList())
        val tagSig = ApiCachePolicy.buildTagFilterSignature(
            tags = avoidedTags,
            removeAvoided = removeAvoided
        )
        val pager = RelatedGalleryPager(
            api = api,
            sourceGalleryId = anchor.id,
            initialSeeds = currentSnapshot.rawOnlinePool,
            initialSourceTags = anchor.tags.allTags,
            sourceLanguage = anchor.language,
            userOnlyLanguage = feedLanguage,
            globalAvoidedTags = avoidedTags,
            removeAvoided = removeAvoided,
            titleType = titleType,
            globalCountLookup = tagSearchIndex::lookupGlobalCount,
            allowInteractiveChallenge = false
        )
        val expandedBatch = try {
            pager.loadNextPage(maxRequests = 1)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            recordRateLimitIfApplicable(err)
            return null
        }
        val mergedOnline = (currentSnapshot.rawOnlinePool + expandedBatch).distinctBy { it.id }
        if (mergedOnline.isEmpty()) return null
        persistExpandedPool(anchor.id, feedLanguage, tagSig, mergedOnline)
        return computeBlended(
            anchor = anchor,
            rawSeeds = mergedOnline,
            offlineLibrary = offlineLibrary,
            feedLanguage = feedLanguage,
            titleType = titleType,
            useAccountTags = useAccountTags,
            removeAvoided = removeAvoided,
            explicitOnlinePool = mergedOnline
        )
    }

    suspend fun createFullPager(
        anchor: GalleryDetail,
        initialSeeds: List<GallerySummary>,
        feedLanguage: Language,
        titleType: TitleType,
        useAccountTags: Boolean,
        removeAvoided: Boolean
    ): Pair<RelatedGalleryPager, String> {
        runSuspendCatching { tagSearchIndex.ensureLoaded() }
        val avoidedTags = runSuspendCatching { database.getAvoidedTags(useAccountTags) }.getOrDefault(emptyList())
        val tagSig = ApiCachePolicy.buildTagFilterSignature(
            tags = avoidedTags,
            removeAvoided = removeAvoided
        )
        val pager = RelatedGalleryPager(
            api = api,
            sourceGalleryId = anchor.id,
            initialSeeds = initialSeeds,
            initialSourceTags = anchor.tags.allTags,
            sourceLanguage = anchor.language,
            userOnlyLanguage = feedLanguage,
            globalAvoidedTags = avoidedTags,
            removeAvoided = removeAvoided,
            titleType = titleType,
            globalCountLookup = tagSearchIndex::lookupGlobalCount,
            allowInteractiveChallenge = true
        )
        return pager to tagSig
    }

    suspend fun persistExpandedPool(
        galleryId: Int,
        feedLanguage: Language,
        tagSignature: String,
        onlineItems: List<GallerySummary>
    ) {
        if (galleryId <= 0 || onlineItems.isEmpty()) return
        val cacheKey = ApiCachePolicy.buildExpandedRelatedCacheKey(galleryId, feedLanguage, tagSignature)
        sessionExpandedPool[cacheKey] = onlineItems
        withContext(Dispatchers.IO) {
            apiCache.putExpandedRelated(galleryId, feedLanguage, tagSignature, onlineItems)
        }
    }

    companion object {
        const val DETAIL_IDLE_EXPAND_DELAY_MS: Long = 800L
        const val DETAIL_PREVIEW_MIN_ITEMS: Int = 8
        private const val RATE_LIMIT_COOLDOWN_MS: Long = 45_000L
    }
}
