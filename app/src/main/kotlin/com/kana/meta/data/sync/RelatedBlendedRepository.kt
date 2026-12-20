package com.kana.meta.data.sync

import android.os.SystemClock
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.ApiRequestPriority
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.RateLimitBucket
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    private val networkMonitor: NetworkMonitor,
    private val artistCatalogRepository: ArtistCatalogRepository,
    private val onSeedOtherVersions: ((GalleryDetail, List<GallerySummary>) -> Unit)? = null
) {
    private val sessionExpandedPool = ConcurrentHashMap<String, List<GallerySummary>>()
    private val rateLimitedUntilElapsedMs = AtomicLong(0L)

    fun clearMemory() {
        sessionExpandedPool.clear()
    }

    fun getCachedExpandedOnlineForGallery(galleryId: Int): List<GallerySummary> {
        if (galleryId <= 0) return emptyList()
        val prefix = "${ApiCachePolicy.RELATED_EXPANDED_PREFIX}$galleryId|"
        for ((k, v) in sessionExpandedPool) {
            if (k.startsWith(prefix) && v.isNotEmpty()) {
                return v
            }
        }
        return emptyList()
    }

    fun isInRateLimitCooldown(): Boolean {
        return SystemClock.elapsedRealtime() < rateLimitedUntilElapsedMs.get()
    }

    fun recordRateLimitIfApplicable(error: Throwable?, fromSpeculative: Boolean = false) {
        if (error == null) return
        if (isSyntheticSpeculativeRateLimit(error, fromSpeculative)) return
        val status = when (error) {
            is MetaApiException -> error.statusCode
                ?: if (error.apiError is MetaApiError.RateLimited) 429 else 0
            is NhentaiApi.HttpStatusException -> error.code
            else -> 0
        }
        if (status == 429) {
            rateLimitedUntilElapsedMs.set(SystemClock.elapsedRealtime() + RATE_LIMIT_COOLDOWN_MS)
        }
    }

    private fun isSyntheticSpeculativeRateLimit(error: Throwable, fromSpeculative: Boolean): Boolean {
        val rateLimited = (error as? MetaApiException)?.apiError as? MetaApiError.RateLimited
        if (rateLimited?.isLocalSynthetic == true) {
            return true
        }
        val msg = error.message
        if (fromSpeculative && msg != null && msg.contains("speculative", ignoreCase = true)) {
            return true
        }
        return false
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

        val combinedOnlineRaw = RelatedBlendedCoreEngine.collectCombinedOnlineRaw(
            anchor = anchor,
            cachedExpandedOnline = cachedExpanded.first,
            rawSeeds = rawSeeds,
            titleType = titleType
        )
        if (combinedOnlineRaw.isNotEmpty()) {
            onSeedOtherVersions?.invoke(anchor, combinedOnlineRaw)
        }

        RelatedBlendedCoreEngine.computeBlendedCore(
            anchor = anchor,
            rawSeeds = rawSeeds,
            cachedExpandedOnline = cachedExpanded.first,
            hasExpandedOnline = cachedExpanded.second,
            offlineSeriesInLibrary = offlineRecs.seriesInLibrary,
            offlineSimilarInLibrary = offlineRecs.similarInLibrary,
            offlineLibrary = offlineLibrary,
            avoidedTags = avoidedTags,
            feedLanguage = feedLanguage,
            titleType = titleType,
            removeAvoided = removeAvoided,
            globalCountLookup = tagSearchIndex::lookupGlobalCount,
            precomputedCombinedOnlineRaw = combinedOnlineRaw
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
        if (!shouldIdleExpandDetail(anchor, currentSnapshot)) return null
        if (!networkMonitor.isOnline ||
            isInRateLimitCooldown() ||
            !api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
        ) {
            return null
        }

        runSuspendCatching { tagSearchIndex.ensureLoaded() }
        val avoidedTags = runSuspendCatching { database.getAvoidedTags(useAccountTags) }.getOrDefault(emptyList())
        val tagSig = ApiCachePolicy.buildTagFilterSignature(
            tags = avoidedTags,
            removeAvoided = removeAvoided
        )
        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = anchor.id,
            sourceTags = anchor.tags.allTags,
            sourceLanguage = anchor.language,
            userOnlyLanguage = feedLanguage,
            globalAvoidedTags = avoidedTags,
            globalCountLookup = tagSearchIndex::lookupGlobalCount,
            anchorTitleJapanese = anchor.titleJapanese,
            anchorTitlePretty = anchor.titlePretty,
            anchorTitleEnglish = anchor.titleEnglish,
            includeSeriesTierZero = true
        )
        val (rawArtistCatalog, crossArtistPools) = coroutineScope {
            val artistDeferred = async {
                if (!api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)) {
                    emptyList()
                } else {
                    try {
                        artistCatalogRepository.fetchForAnchorWithMeta(
                            anchor = anchor,
                            titleType = titleType,
                            forceForOtherVersions = false,
                            allowInteractiveChallenge = false,
                            priority = ApiRequestPriority.BACKGROUND_SPECULATIVE
                        ).items
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Throwable) {
                        recordRateLimitIfApplicable(err, fromSpeculative = true)
                        emptyList()
                    }
                }
            }
            val crossDeferred = async {
                if (!isInRateLimitCooldown() && api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)) {
                    try {
                        artistCatalogRepository.fetchCrossArtistPoolsForAnchor(
                            anchor = anchor,
                            plan = plan,
                            titleType = titleType,
                            allowInteractiveChallenge = false,
                            priority = ApiRequestPriority.BACKGROUND_SPECULATIVE
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Throwable) {
                        recordRateLimitIfApplicable(err, fromSpeculative = true)
                        emptyList()
                    }
                } else {
                    emptyList()
                }
            }
            artistDeferred.await() to crossDeferred.await()
        }
        if (rawArtistCatalog.isEmpty() && crossArtistPools.isEmpty()) return null
        if (rawArtistCatalog.isNotEmpty()) {
            onSeedOtherVersions?.invoke(anchor, rawArtistCatalog)
        }
        val partitionedArtist = ArtistCatalogRepository.partitionCreatorCatalogForRelated(
            anchor = anchor,
            catalog = rawArtistCatalog,
            plan = plan,
            globalCountLookup = tagSearchIndex::lookupGlobalCount
        )
        val expandedCombined = ArrayList<GallerySummary>(
            currentSnapshot.rawOnlinePool.size +
                partitionedArtist.seriesSiblings.size +
                partitionedArtist.topThematicNonSeries.size +
                crossArtistPools.size
        )
        expandedCombined.addAll(currentSnapshot.rawOnlinePool)
        expandedCombined.addAll(partitionedArtist.seriesSiblings)
        expandedCombined.addAll(partitionedArtist.topThematicNonSeries)
        expandedCombined.addAll(crossArtistPools)
        val mergedOnline = expandedCombined.distinctBy { it.id }
        if (mergedOnline.isEmpty()) return null
        persistExpandedPool(anchor.id, feedLanguage, tagSig, mergedOnline)
        return computeBlended(
            anchor = anchor,
            rawSeeds = anchor.related,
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
            allowInteractiveChallenge = true,
            anchorDetail = anchor,
            artistCatalogRepository = artistCatalogRepository,
            initialHydratedOnline = anchor.id > 0 && !anchor.tags.isEmpty()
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
        const val DETAIL_PREVIEW_MIN_ITEMS: Int = RelatedBlendedCoreEngine.DETAIL_PREVIEW_MIN_ITEMS
        const val DETAIL_SERIES_EXPAND_MIN_ITEMS: Int = RelatedBlendedCoreEngine.DETAIL_SERIES_EXPAND_MIN_ITEMS
        private const val RATE_LIMIT_COOLDOWN_MS: Long = 45_000L

        fun shouldIdleExpandDetail(
            anchor: GalleryDetail,
            snapshot: BlendedRelatedSnapshot
        ): Boolean = RelatedBlendedCoreEngine.shouldIdleExpandDetail(anchor, snapshot)

        fun orderAndDeduplicateSeries(
            anchor: GalleryDetail,
            rawCandidates: List<Pair<GallerySummary, Boolean>>,
            feedLanguage: Language,
            plan: RelatedQueryPlanner.Plan,
            removeAvoided: Boolean,
            titleType: TitleType,
            clusterHasThreePartSignal: Boolean? = null,
            globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
        ): List<BlendedRelatedEntry> = RelatedBlendedCoreEngine.orderAndDeduplicateSeries(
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
}
