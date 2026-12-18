package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.ApiRequestPriority
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.RateLimitBucket
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.policy.WorkRelationClassifier
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.withContext

data class CreatorCatalogPartition(
    val sameWorkEditions: List<GallerySummary> = emptyList(),
    val seriesSiblings: List<GallerySummary> = emptyList(),
    val topThematicNonSeries: List<GallerySummary> = emptyList()
)

data class CreatorCatalogFetchResult(
    val items: List<GallerySummary> = emptyList(),
    val isCompleteCatalog: Boolean = false
)

class ArtistCatalogRepository(
    private val api: NhentaiApi,
    private val apiCache: MetaApiCache,
    private val tagSearchIndex: PascalTagSearchIndex,
    private val networkMonitor: NetworkMonitor
) {
    private data class TimedPoolEntry(
        val items: List<GallerySummary>,
        val storedAtMs: Long
    )

    private class BoundedTtlLruCache(
        private val maxEntries: Int,
        private val ttlMs: Long = ApiCachePolicy.DEFAULT_TTL_MS,
        private val clockMs: () -> Long = { PlatformTime.currentTimeMillis() }
    ) {
        private val lock = PlatformLock()
        private val map = LinkedHashMap<String, TimedPoolEntry>(32)

        fun get(key: String): List<GallerySummary>? {
            val now = clockMs()
            return lock.withLock {
                val entry = map.remove(key) ?: return@withLock null
                if (ApiCachePolicy.evaluateFreshness(entry.storedAtMs, now, ttlMs) == CacheFreshness.FRESH) {
                    map[key] = entry
                    entry.items
                } else {
                    null
                }
            }
        }

        fun put(key: String, items: List<GallerySummary>, storedAtMs: Long = clockMs()) {
            val effectiveStoredAt = if (storedAtMs > 0L) storedAtMs else clockMs()
            lock.withLock {
                map.remove(key)
                map[key] = TimedPoolEntry(items = items, storedAtMs = effectiveStoredAt)
                while (map.size > maxEntries) {
                    val oldest = map.keys.firstOrNull() ?: break
                    map.remove(oldest)
                }
            }
        }

        fun clear() {
            lock.withLock {
                map.clear()
            }
        }
    }

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightLock = PlatformLock()
    private var cacheEpoch: Long = 0L
    private val memCache = BoundedTtlLruCache(maxEntries = MAX_ARTIST_MEM_ENTRIES)
    private val inFlight = HashMap<String, Deferred<List<GallerySummary>>>()
    private val topicMemCache = BoundedTtlLruCache(maxEntries = MAX_TOPIC_MEM_ENTRIES)
    private val topicInFlight = HashMap<String, Deferred<List<GallerySummary>>>()

    fun clearMemory() {
        inFlightLock.withLock {
            cacheEpoch += 1L
        }
        memCache.clear()
        topicMemCache.clear()
        repoScope.coroutineContext.cancelChildren()
    }

    private suspend fun runSingleFlight(
        inFlightMap: HashMap<String, Deferred<List<GallerySummary>>>,
        flightKey: String,
        block: suspend () -> List<GallerySummary>
    ): List<GallerySummary> {
        val deferred = inFlightLock.withLock {
            val existing = inFlightMap[flightKey]
            if (existing != null && existing.isActive) {
                existing
            } else {
                var selfRef: Deferred<List<GallerySummary>>? = null
                val fresh = repoScope.async(start = CoroutineStart.LAZY) {
                    try {
                        block()
                    } finally {
                        inFlightLock.withLock {
                            val self = selfRef
                            if (self != null && inFlightMap[flightKey] === self) {
                                inFlightMap.remove(flightKey)
                            }
                        }
                    }
                }
                selfRef = fresh
                inFlightMap[flightKey] = fresh
                fresh.invokeOnCompletion {
                    inFlightLock.withLock {
                        if (inFlightMap[flightKey] === fresh) {
                            inFlightMap.remove(flightKey)
                        }
                    }
                }
                fresh.start()
                fresh
            }
        }
        return deferred.await()
    }

    suspend fun fetchForAnchor(
        anchor: GalleryDetail,
        titleType: TitleType,
        forceForOtherVersions: Boolean = false,
        allowInteractiveChallenge: Boolean = false,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): List<GallerySummary> {
        return fetchForAnchorWithMeta(
            anchor = anchor,
            titleType = titleType,
            forceForOtherVersions = forceForOtherVersions,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        ).items
    }

    suspend fun fetchForAnchorWithMeta(
        anchor: GalleryDetail,
        titleType: TitleType,
        forceForOtherVersions: Boolean = false,
        allowInteractiveChallenge: Boolean = false,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): CreatorCatalogFetchResult {
        val creator = pickPrimaryCreator(anchor) ?: return CreatorCatalogFetchResult()
        val resolvedTagId = if (creator.id > 0) {
            creator.id
        } else {
            runSuspendCatching { tagSearchIndex.resolveExactTagId(creator.type, creator.name) }.getOrDefault(0)
        }
        if (resolvedTagId <= 0) return CreatorCatalogFetchResult()

        if (!forceForOtherVersions) {
            val lookupCount = tagSearchIndex.lookupGlobalCount(creator.type, creator.name)
            val globalCount = maxOf(creator.count, lookupCount)
            if (globalCount > MAX_AUTO_CATALOG_COUNT && !SeriesStemPolicy.looksLikeNumberedSeriesWork(anchor)) {
                return CreatorCatalogFetchResult()
            }
        }
        val page1 = fetchByTagId(
            tagId = resolvedTagId,
            titleType = titleType,
            page = 1,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        )
        if (page1.size < CATALOG_PER_PAGE) {
            return CreatorCatalogFetchResult(items = page1, isCompleteCatalog = true)
        }
        val oldestPage1Id = page1.lastOrNull()?.id ?: 0
        val anchorOlderThanPage1 = anchor.id > 0 && oldestPage1Id > 0 && anchor.id < oldestPage1Id
        val needsPage2ForSeries = shouldFetchCatalogPageTwo(
            anchor = anchor,
            page1 = page1,
            anchorOlderThanPage1 = anchorOlderThanPage1
        )
        if (!needsPage2ForSeries || !networkMonitor.isOnline) {
            return CreatorCatalogFetchResult(items = page1, isCompleteCatalog = false)
        }
        if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE &&
            !api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
        ) {
            return CreatorCatalogFetchResult(items = page1, isCompleteCatalog = false)
        }
        val page2 = try {
            fetchByTagId(
                tagId = resolvedTagId,
                titleType = titleType,
                page = 2,
                allowInteractiveChallenge = allowInteractiveChallenge,
                priority = priority
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
        if (page2.isEmpty()) {
            return CreatorCatalogFetchResult(items = page1, isCompleteCatalog = false)
        }
        val merged = ArrayList<GallerySummary>(page1.size + page2.size)
        val seen = HashSet<Int>(page1.size + page2.size)
        for (g in page1) {
            if (g.id <= 0 || seen.add(g.id)) merged.add(g)
        }
        for (g in page2) {
            if (g.id <= 0 || seen.add(g.id)) merged.add(g)
        }
        return CreatorCatalogFetchResult(
            items = merged,
            isCompleteCatalog = page2.size < CATALOG_PER_PAGE
        )
    }

    private fun shouldFetchCatalogPageTwo(
        anchor: GalleryDetail,
        page1: List<GallerySummary>,
        anchorOlderThanPage1: Boolean
    ): Boolean {
        if (anchorOlderThanPage1) return true
        val looksLikeSeries = SeriesStemPolicy.looksLikeNumberedSeriesWork(anchor)
        if (!looksLikeSeries) return false
        val classified = WorkRelationClassifier.classifyPool(
            anchor = anchor,
            candidates = page1,
            summaryOf = { it },
            globalCountLookup = tagSearchIndex::lookupGlobalCount
        )
        if (classified.seriesSiblings.size < 2) return true
        val tailIds = page1.takeLast(15).mapTo(HashSet(16)) { it.id }
        return classified.seriesSiblings.any { it.summary.id in tailIds }
    }

    suspend fun fetchByTagId(
        tagId: Int,
        titleType: TitleType,
        page: Int = 1,
        allowInteractiveChallenge: Boolean = false,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): List<GallerySummary> {
        if (tagId <= 0) return emptyList()
        val safePage = page.coerceAtLeast(1)
        val memKey = "$tagId:$safePage"
        memCache.get(memKey)?.let { cached ->
            return cached.map { it.withPreferredTitle(titleType) }
        }
        val cacheKey = buildCacheKey(tagId, safePage)
        val diskLookup = withContext(Dispatchers.IO) {
            apiCache.getFeed(cacheKey)
        }
        val cachedPage = diskLookup.value
        if (diskLookup.freshness == CacheFreshness.FRESH && cachedPage != null) {
            memCache.put(memKey, cachedPage.galleries, storedAtMs = diskLookup.storedAtMs)
            return cachedPage.galleries.map { it.withPreferredTitle(titleType) }
        }
        if (!networkMonitor.isOnline) {
            return cachedPage?.galleries?.map { it.withPreferredTitle(titleType) }.orEmpty()
        }
        if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE &&
            !api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
        ) {
            return cachedPage?.galleries?.map { it.withPreferredTitle(titleType) }.orEmpty()
        }

        val flightKey = "$memKey|cf=${if (allowInteractiveChallenge) 1 else 0}|p=${priority.ordinal}"
        val resolved = runSingleFlight(inFlight, flightKey) {
            val startEpoch = inFlightLock.withLock { cacheEpoch }
            try {
                val feed = api.fetchTaggedGalleries(
                    tagId = tagId,
                    sort = SortType.RECENT_ALL_TIME,
                    page = safePage,
                    perPage = CATALOG_PER_PAGE,
                    titleType = TitleType.PRETTY,
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority
                )
                val currentEpoch = inFlightLock.withLock { cacheEpoch }
                if (currentEpoch == startEpoch) {
                    memCache.put(memKey, feed.galleries)
                }
                runCatching { apiCache.putFeed(cacheKey, feed) }
                feed.galleries
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val stale = cachedPage?.galleries
                if (!stale.isNullOrEmpty()) {
                    stale
                } else {
                    throw err
                }
            }
        }
        return resolved.map { it.withPreferredTitle(titleType) }
    }

    suspend fun fetchTopicTagPool(
        tag: Tag,
        sort: SortType = SortType.POPULAR_ALL_TIME,
        perPage: Int = TOPIC_POOL_PER_PAGE,
        titleType: TitleType,
        allowInteractiveChallenge: Boolean = false,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): List<GallerySummary> {
        val resolvedTagId = if (tag.id > 0) {
            tag.id
        } else {
            runSuspendCatching { tagSearchIndex.resolveExactTagId(tag.type, tag.name) }.getOrDefault(0)
        }
        if (resolvedTagId <= 0) return emptyList()
        val safePerPage = perPage.coerceIn(1, 100)
        val memKey = "$resolvedTagId|${sort.prefValue}|$safePerPage"
        topicMemCache.get(memKey)?.let { cached ->
            return cached.map { it.withPreferredTitle(titleType) }
        }
        val cacheKey = buildTopicCacheKey(resolvedTagId, sort, safePerPage)
        val diskLookup = withContext(Dispatchers.IO) {
            apiCache.getFeed(cacheKey)
        }
        val cachedPage = diskLookup.value
        if (diskLookup.freshness == CacheFreshness.FRESH && cachedPage != null) {
            topicMemCache.put(memKey, cachedPage.galleries, storedAtMs = diskLookup.storedAtMs)
            return cachedPage.galleries.map { it.withPreferredTitle(titleType) }
        }
        if (!networkMonitor.isOnline) {
            return cachedPage?.galleries?.map { it.withPreferredTitle(titleType) }.orEmpty()
        }
        if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE &&
            !api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
        ) {
            return cachedPage?.galleries?.map { it.withPreferredTitle(titleType) }.orEmpty()
        }

        val flightKey = "$memKey|cf=${if (allowInteractiveChallenge) 1 else 0}|p=${priority.ordinal}"
        val resolved = runSingleFlight(topicInFlight, flightKey) {
            val startEpoch = inFlightLock.withLock { cacheEpoch }
            try {
                val feed = api.fetchTaggedGalleries(
                    tagId = resolvedTagId,
                    sort = sort,
                    page = 1,
                    perPage = safePerPage,
                    titleType = TitleType.PRETTY,
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority
                )
                val currentEpoch = inFlightLock.withLock { cacheEpoch }
                if (currentEpoch == startEpoch) {
                    topicMemCache.put(memKey, feed.galleries)
                }
                runCatching { apiCache.putFeed(cacheKey, feed) }
                feed.galleries
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val stale = cachedPage?.galleries
                if (!stale.isNullOrEmpty()) {
                    stale
                } else {
                    throw err
                }
            }
        }
        return resolved.map { it.withPreferredTitle(titleType) }
    }

    suspend fun fetchCrossArtistPoolsForAnchor(
        anchor: GalleryDetail,
        plan: RelatedQueryPlanner.Plan,
        titleType: TitleType,
        allowInteractiveChallenge: Boolean = false,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): List<GallerySummary> {
        val targets = plan.crossArtistTaggedTargets.take(2)
        if (targets.isEmpty()) return emptyList()
        val merged = ArrayList<GallerySummary>(targets.size * TOPIC_POOL_PER_PAGE)
        val seenIds = HashSet<Int>(targets.size * TOPIC_POOL_PER_PAGE)
        if (anchor.id > 0) seenIds.add(anchor.id)
        for (target in targets) {
            if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE &&
                !api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
            ) {
                break
            }
            val batch = try {
                fetchTopicTagPool(
                    tag = target,
                    sort = SortType.POPULAR_ALL_TIME,
                    perPage = TOPIC_POOL_PER_PAGE,
                    titleType = titleType,
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyList()
            }
            for (g in batch) {
                if (g.id > 0 && seenIds.add(g.id)) {
                    merged.add(g)
                }
            }
        }
        return merged
    }

    private fun pickPrimaryCreator(anchor: GalleryDetail): Tag? {
        val artist = anchor.tags.forType(TagType.ARTIST).firstOrNull { it.name.isNotBlank() }
        if (artist != null) return artist
        return anchor.tags.forType(TagType.GROUP).firstOrNull { it.name.isNotBlank() }
    }

    companion object {
        const val CACHE_SCOPE: String = "artist_catalog_v1"
        const val TOPIC_CACHE_SCOPE: String = "topic_tag_pool_v1"
        const val CATALOG_PER_PAGE: Int = 100
        const val TOPIC_POOL_PER_PAGE: Int = 50
        const val MAX_AUTO_CATALOG_COUNT: Int = 800
        const val MAX_CREATOR_NON_SERIES_SEEDS: Int = 6
        private const val MAX_ARTIST_MEM_ENTRIES: Int = 64
        private const val MAX_TOPIC_MEM_ENTRIES: Int = 64

        fun buildCacheKey(tagId: Int, page: Int = 1): String {
            return ApiCachePolicy.buildFeedCacheKey(
                scope = CACHE_SCOPE,
                query = "tag:$tagId",
                sort = SortType.RECENT_ALL_TIME,
                feedLanguage = Language.ALL,
                tagSignature = "|ra=0",
                titleType = TitleType.PRETTY,
                page = page.coerceAtLeast(1)
            )
        }

        fun buildTopicCacheKey(tagId: Int, sort: SortType, perPage: Int): String {
            return ApiCachePolicy.buildFeedCacheKey(
                scope = TOPIC_CACHE_SCOPE,
                query = "tag:$tagId|pp=$perPage",
                sort = sort,
                feedLanguage = Language.ALL,
                tagSignature = "|ra=0",
                titleType = TitleType.PRETTY,
                page = 1
            )
        }

        fun partitionCreatorCatalogForRelated(
            anchor: GalleryDetail,
            catalog: List<GallerySummary>,
            plan: RelatedQueryPlanner.Plan,
            globalCountLookup: (TagType, String) -> Int,
            maxNonSeriesThematic: Int = MAX_CREATOR_NON_SERIES_SEEDS
        ): CreatorCatalogPartition {
            if (catalog.isEmpty()) return CreatorCatalogPartition()
            val classified = WorkRelationClassifier.classifyPool(
                anchor = anchor,
                candidates = catalog,
                summaryOf = { it },
                globalCountLookup = globalCountLookup
            )
            val editions = classified.sameWorkEditions.map { it.summary }
            val series = classified.seriesSiblings.map { it.summary }
            val distinct = classified.distinctWorks.map { it.summary }
            if (distinct.isEmpty() || maxNonSeriesThematic <= 0) {
                return CreatorCatalogPartition(
                    sameWorkEditions = editions,
                    seriesSiblings = series,
                    topThematicNonSeries = emptyList()
                )
            }
            val scored = ArrayList<Pair<GallerySummary, Double>>(distinct.size)
            for (cand in distinct) {
                if (RelatedQueryPlanner.passesRelevanceGate(plan, cand.tags.allTags, isSeriesMatch = false)) {
                    val s = RelatedQueryPlanner.scoreCandidate(plan, cand.language, cand.tags.allTags)
                    scored.add(cand to s)
                }
            }
            scored.sortByDescending { it.second }
            val topThematic = scored.take(maxNonSeriesThematic).map { it.first }
            return CreatorCatalogPartition(
                sameWorkEditions = editions,
                seriesSiblings = series,
                topThematicNonSeries = topThematic
            )
        }
    }
}
