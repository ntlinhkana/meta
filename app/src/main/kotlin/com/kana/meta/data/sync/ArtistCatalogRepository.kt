package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class CreatorCatalogPartition(
    val sameWorkEditions: List<GallerySummary> = emptyList(),
    val seriesSiblings: List<GallerySummary> = emptyList(),
    val topThematicNonSeries: List<GallerySummary> = emptyList()
)

data class CreatorCatalogFetchResult(
    val items: List<GallerySummary> = emptyList(),
    val isCompleteCatalog: Boolean = false,
    val totalPages: Int = 1,
    val hasCreator: Boolean = false
)

class ArtistCatalogRepository(
    private val api: NhentaiApi,
    private val apiCache: MetaApiCache,
    private val tagSearchIndex: PascalTagSearchIndex,
    private val networkMonitor: NetworkMonitor
) {
    private data class CatalogPageSnapshot(
        val galleries: List<GallerySummary>,
        val totalPages: Int,
        val hasResolvedFeed: Boolean = true
    ) {
        fun withPreferredTitle(titleType: TitleType): CatalogPageSnapshot {
            return CatalogPageSnapshot(
                galleries = galleries.map { it.withPreferredTitle(titleType) },
                totalPages = totalPages,
                hasResolvedFeed = hasResolvedFeed
            )
        }
    }

    private data class TimedPoolEntry<T>(
        val value: T,
        val storedAtMs: Long
    )

    private class BoundedTtlLruCache<T>(
        private val maxEntries: Int,
        private val ttlMs: Long = ApiCachePolicy.DEFAULT_TTL_MS,
        private val clockMs: () -> Long = { System.currentTimeMillis() }
    ) {
        private val lock = Any()
        private val map = object : LinkedHashMap<String, TimedPoolEntry<T>>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TimedPoolEntry<T>>?): Boolean {
                return size > maxEntries
            }
        }

        fun get(key: String): T? {
            val now = clockMs()
            return synchronized(lock) {
                val entry = map[key] ?: return@synchronized null
                if (ApiCachePolicy.evaluateFreshness(entry.storedAtMs, now, ttlMs) == CacheFreshness.FRESH) {
                    entry.value
                } else {
                    map.remove(key)
                    null
                }
            }
        }

        fun put(key: String, value: T, storedAtMs: Long = clockMs()) {
            val effectiveStoredAt = if (storedAtMs > 0L) storedAtMs else clockMs()
            synchronized(lock) {
                map[key] = TimedPoolEntry(value = value, storedAtMs = effectiveStoredAt)
            }
        }

        fun clear() {
            synchronized(lock) {
                map.clear()
            }
        }
    }

    private class FlightEntry<T>(
        val deferred: Deferred<T>,
        val allowInteractiveChallenge: Boolean,
        val priority: ApiRequestPriority
    )

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheEpoch = AtomicLong(0L)
    private val inFlightLock = Any()
    private val memCache = BoundedTtlLruCache<CatalogPageSnapshot>(maxEntries = MAX_ARTIST_MEM_ENTRIES)
    private val inFlight = HashMap<String, FlightEntry<CatalogPageSnapshot>>()
    private val topicMemCache = BoundedTtlLruCache<List<GallerySummary>>(maxEntries = MAX_TOPIC_MEM_ENTRIES)
    private val topicInFlight = HashMap<String, FlightEntry<List<GallerySummary>>>()

    fun clearMemory() {
        cacheEpoch.incrementAndGet()
        memCache.clear()
        topicMemCache.clear()
        synchronized(inFlightLock) {
            inFlight.clear()
            topicInFlight.clear()
        }
        repoScope.coroutineContext.cancelChildren()
    }

    private fun isRateLimitedError(err: Throwable): Boolean {
        return (err is MetaApiException && (err.apiError is MetaApiError.RateLimited || err.statusCode == 429)) ||
            (err is NhentaiApi.HttpStatusException && err.code == 429)
    }

    private fun isCloudflareOrForbiddenError(err: Throwable): Boolean {
        return (err is MetaApiException && (err.apiError is MetaApiError.CloudflareChallenge || err.statusCode == 403)) ||
            (err is NhentaiApi.HttpStatusException && err.code == 403)
    }

    private suspend fun <T> runSingleFlight(
        inFlightMap: HashMap<String, FlightEntry<T>>,
        flightKey: String,
        allowInteractiveChallenge: Boolean,
        priority: ApiRequestPriority,
        allowRetryOnCoalescedDegradation: Boolean = true,
        block: suspend () -> T
    ): T {
        var joinedExisting = false
        val entry = synchronized(inFlightLock) {
            val existing = inFlightMap[flightKey]
            if (existing != null && existing.deferred.isActive) {
                joinedExisting = true
                existing
            } else {
                var selfRef: FlightEntry<T>? = null
                val fresh = repoScope.async(start = CoroutineStart.LAZY) {
                    try {
                        block()
                    } finally {
                        synchronized(inFlightLock) {
                            val self = selfRef
                            if (self != null && inFlightMap[flightKey] === self) {
                                inFlightMap.remove(flightKey)
                            }
                        }
                    }
                }
                val created = FlightEntry(
                    deferred = fresh,
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority
                )
                selfRef = created
                inFlightMap[flightKey] = created
                fresh.invokeOnCompletion {
                    synchronized(inFlightLock) {
                        if (inFlightMap[flightKey] === created) {
                            inFlightMap.remove(flightKey)
                        }
                    }
                }
                fresh.start()
                created
            }
        }
        return try {
            entry.deferred.await()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            val shouldUpgradeRetry = joinedExisting && allowRetryOnCoalescedDegradation && (
                (allowInteractiveChallenge && !entry.allowInteractiveChallenge && isCloudflareOrForbiddenError(err)) ||
                    (priority == ApiRequestPriority.FOREGROUND && entry.priority != ApiRequestPriority.FOREGROUND && isRateLimitedError(err))
                )
            if (shouldUpgradeRetry) {
                runSingleFlight(
                    inFlightMap = inFlightMap,
                    flightKey = flightKey,
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority,
                    allowRetryOnCoalescedDegradation = false,
                    block = block
                )
            } else {
                throw err
            }
        }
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
        if (!forceForOtherVersions) {
            val creator = pickPrimaryCreator(anchor) ?: return CreatorCatalogFetchResult()
            val resolvedTagId = resolveCreatorTagId(creator)
            if (resolvedTagId <= 0) return CreatorCatalogFetchResult()

            val lookupCount = tagSearchIndex.lookupGlobalCount(creator.type, creator.name)
            val globalCount = maxOf(creator.count, lookupCount)
            if (globalCount > MAX_AUTO_CATALOG_COUNT && !SeriesStemPolicy.looksLikeNumberedSeriesWork(anchor)) {
                return CreatorCatalogFetchResult(hasCreator = true)
            }

            val page1Snap = fetchByTagIdWithMeta(
                tagId = resolvedTagId,
                titleType = titleType,
                page = 1,
                allowInteractiveChallenge = allowInteractiveChallenge,
                priority = priority
            )
            val page1 = page1Snap.galleries
            val page1Complete = page1Snap.hasResolvedFeed && page1Snap.totalPages <= 1
            if (page1Complete) {
                return CreatorCatalogFetchResult(
                    items = page1,
                    isCompleteCatalog = true,
                    totalPages = page1Snap.totalPages,
                    hasCreator = true
                )
            }
            val oldestPage1Id = page1.lastOrNull()?.id ?: 0
            val anchorOlderThanPage1 = anchor.id > 0 && oldestPage1Id > 0 && anchor.id < oldestPage1Id
            val needsPage2ForSeries = shouldFetchCatalogPageTwo(
                anchor = anchor,
                page1 = page1,
                anchorOlderThanPage1 = anchorOlderThanPage1
            )
            if (!page1Snap.hasResolvedFeed || !needsPage2ForSeries || !networkMonitor.isOnline) {
                return CreatorCatalogFetchResult(
                    items = page1,
                    isCompleteCatalog = false,
                    totalPages = page1Snap.totalPages,
                    hasCreator = true
                )
            }
            if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE &&
                !api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
            ) {
                return CreatorCatalogFetchResult(
                    items = page1,
                    isCompleteCatalog = false,
                    totalPages = page1Snap.totalPages,
                    hasCreator = true
                )
            }
            val page2Snap = try {
                fetchByTagIdWithMeta(
                    tagId = resolvedTagId,
                    titleType = titleType,
                    page = 2,
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (page2Snap == null || !page2Snap.hasResolvedFeed) {
                return CreatorCatalogFetchResult(
                    items = page1,
                    isCompleteCatalog = false,
                    totalPages = page1Snap.totalPages,
                    hasCreator = true
                )
            }
            val merged = mergeUniqueGalleries(page1, page2Snap.galleries)
            val effectiveTotalPages = maxOf(page1Snap.totalPages, page2Snap.totalPages)
            return CreatorCatalogFetchResult(
                items = merged,
                isCompleteCatalog = effectiveTotalPages <= 2,
                totalPages = effectiveTotalPages,
                hasCreator = true
            )
        }

        val creatorTagIds = resolveDistinctCreatorTagIds(anchor)
        if (creatorTagIds.isEmpty()) return CreatorCatalogFetchResult()

        val primaryTagId = creatorTagIds[0]
        val secondaryTagId = creatorTagIds.getOrNull(1)

        val page1Snap = fetchByTagIdWithMeta(
            tagId = primaryTagId,
            titleType = titleType,
            page = 1,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        )
        val page1 = page1Snap.galleries
        val page1Complete = page1Snap.hasResolvedFeed && page1Snap.totalPages <= 1
        var primaryTotalPages = page1Snap.totalPages
        var primaryComplete = page1Complete
        var merged = page1
        var hitRateLimit = false

        if (!page1Complete && page1Snap.hasResolvedFeed && networkMonitor.isOnline) {
            val oldestPage1Id = page1.lastOrNull()?.id ?: 0
            val anchorOlderThanPage1 = anchor.id > 0 && oldestPage1Id > 0 && anchor.id < oldestPage1Id
            val shouldFetchPage2 = page1Snap.totalPages <= 3 ||
                !allCoreLanguagesCoveredForAnchor(anchor, page1) ||
                shouldFetchCatalogPageTwo(
                    anchor = anchor,
                    page1 = page1,
                    anchorOlderThanPage1 = anchorOlderThanPage1
                )
            val hasBudget = priority != ApiRequestPriority.BACKGROUND_SPECULATIVE ||
                api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
            if (shouldFetchPage2 && hasBudget) {
                val page2Snap = try {
                    fetchByTagIdWithMeta(
                        tagId = primaryTagId,
                        titleType = titleType,
                        page = 2,
                        allowInteractiveChallenge = allowInteractiveChallenge,
                        priority = priority
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    if (isRateLimitedError(err)) hitRateLimit = true
                    null
                }
                if (page2Snap != null && page2Snap.hasResolvedFeed) {
                    merged = mergeUniqueGalleries(merged, page2Snap.galleries)
                    primaryTotalPages = maxOf(primaryTotalPages, page2Snap.totalPages)
                    primaryComplete = primaryTotalPages <= 2
                }
            }
        }

        var allFetchedCreatorsComplete = primaryComplete
        if (secondaryTagId != null && !allCoreLanguagesCoveredForAnchor(anchor, merged)) {
            if (!hitRateLimit && networkMonitor.isOnline) {
                val hasBudget = priority != ApiRequestPriority.BACKGROUND_SPECULATIVE ||
                    api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
                if (hasBudget) {
                    val secondarySnap = try {
                        fetchByTagIdWithMeta(
                            tagId = secondaryTagId,
                            titleType = titleType,
                            page = 1,
                            allowInteractiveChallenge = allowInteractiveChallenge,
                            priority = priority
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                    if (secondarySnap != null && secondarySnap.hasResolvedFeed) {
                        merged = mergeUniqueGalleries(merged, secondarySnap.galleries)
                        allFetchedCreatorsComplete = primaryComplete && secondarySnap.totalPages <= 1
                    } else {
                        allFetchedCreatorsComplete = false
                    }
                } else {
                    allFetchedCreatorsComplete = false
                }
            } else {
                allFetchedCreatorsComplete = false
            }
        }

        return CreatorCatalogFetchResult(
            items = merged,
            isCompleteCatalog = allFetchedCreatorsComplete,
            totalPages = primaryTotalPages,
            hasCreator = true
        )
    }

    private fun mergeUniqueGalleries(
        first: List<GallerySummary>,
        second: List<GallerySummary>
    ): List<GallerySummary> {
        if (second.isEmpty()) return first
        if (first.isEmpty()) return second
        val merged = ArrayList<GallerySummary>(first.size + second.size)
        val seen = HashSet<Int>(first.size + second.size)
        for (g in first) {
            if (g.id <= 0 || seen.add(g.id)) merged.add(g)
        }
        for (g in second) {
            if (g.id <= 0 || seen.add(g.id)) merged.add(g)
        }
        return merged
    }

    private fun allCoreLanguagesCoveredForAnchor(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>
    ): Boolean {
        val foundLanguages = HashSet<Language>(4)
        if (anchor.language != Language.UNKNOWN) {
            foundLanguages.add(anchor.language)
        }
        if (candidates.isNotEmpty()) {
            val classified = WorkRelationClassifier.classifyPool(
                anchor = anchor,
                candidates = candidates,
                summaryOf = { it },
                globalCountLookup = tagSearchIndex::lookupGlobalCount
            )
            for (edition in classified.sameWorkEditions) {
                if (edition.summary.language != Language.UNKNOWN) {
                    foundLanguages.add(edition.summary.language)
                }
            }
        }
        return Language.JAPANESE in foundLanguages &&
            Language.ENGLISH in foundLanguages &&
            Language.CHINESE in foundLanguages
    }

    private suspend fun resolveCreatorTagId(tag: Tag): Int {
        if (tag.id > 0) return tag.id
        return runSuspendCatching { tagSearchIndex.resolveExactTagId(tag.type, tag.name) }.getOrDefault(0)
    }

    private suspend fun resolveDistinctCreatorTagIds(anchor: GalleryDetail): List<Int> {
        val artist = anchor.tags.forType(TagType.ARTIST).firstOrNull { it.name.isNotBlank() }
        val group = anchor.tags.forType(TagType.GROUP).firstOrNull { it.name.isNotBlank() }
        val ids = ArrayList<Int>(2)
        if (artist != null) {
            val id = resolveCreatorTagId(artist)
            if (id > 0) ids.add(id)
        }
        if (group != null) {
            val id = resolveCreatorTagId(group)
            if (id > 0 && id !in ids) ids.add(id)
        }
        return ids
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

    private suspend fun fetchByTagIdWithMeta(
        tagId: Int,
        titleType: TitleType,
        page: Int = 1,
        allowInteractiveChallenge: Boolean = false,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): CatalogPageSnapshot {
        if (tagId <= 0) return CatalogPageSnapshot(emptyList(), 1, hasResolvedFeed = false)
        val safePage = page.coerceAtLeast(1)
        val memKey = "$tagId:$safePage"
        memCache.get(memKey)?.let { cached ->
            return cached.withPreferredTitle(titleType)
        }
        val cacheKey = buildCacheKey(tagId, safePage)
        val diskLookup = withContext(Dispatchers.IO) {
            apiCache.getFeed(cacheKey)
        }
        val cachedPage = diskLookup.value
        if (diskLookup.freshness == CacheFreshness.FRESH && cachedPage != null) {
            val snap = CatalogPageSnapshot(
                galleries = cachedPage.galleries,
                totalPages = cachedPage.totalPages.coerceAtLeast(1),
                hasResolvedFeed = true
            )
            memCache.put(memKey, snap, storedAtMs = diskLookup.storedAtMs)
            return snap.withPreferredTitle(titleType)
        }
        if (!networkMonitor.isOnline) {
            return if (cachedPage != null) {
                CatalogPageSnapshot(
                    galleries = cachedPage.galleries.map { it.withPreferredTitle(titleType) },
                    totalPages = cachedPage.totalPages.coerceAtLeast(1),
                    hasResolvedFeed = true
                )
            } else {
                CatalogPageSnapshot(emptyList(), 1, hasResolvedFeed = false)
            }
        }
        if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE &&
            !api.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_TAGGED)
        ) {
            return if (cachedPage != null) {
                CatalogPageSnapshot(
                    galleries = cachedPage.galleries.map { it.withPreferredTitle(titleType) },
                    totalPages = cachedPage.totalPages.coerceAtLeast(1),
                    hasResolvedFeed = true
                )
            } else {
                CatalogPageSnapshot(emptyList(), 1, hasResolvedFeed = false)
            }
        }

        val resolved = runSingleFlight(
            inFlightMap = inFlight,
            flightKey = memKey,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        ) {
            val startEpoch = cacheEpoch.get()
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
                val snap = CatalogPageSnapshot(
                    galleries = feed.galleries,
                    totalPages = feed.totalPages.coerceAtLeast(1),
                    hasResolvedFeed = true
                )
                if (cacheEpoch.get() == startEpoch) {
                    memCache.put(memKey, snap)
                }
                runCatching { apiCache.putFeed(cacheKey, feed) }
                snap
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (cachedPage != null && cachedPage.galleries.isNotEmpty()) {
                    CatalogPageSnapshot(
                        galleries = cachedPage.galleries,
                        totalPages = cachedPage.totalPages.coerceAtLeast(1),
                        hasResolvedFeed = true
                    )
                } else {
                    throw err
                }
            }
        }
        return resolved.withPreferredTitle(titleType)
    }

    suspend fun fetchByTagId(
        tagId: Int,
        titleType: TitleType,
        page: Int = 1,
        allowInteractiveChallenge: Boolean = false,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): List<GallerySummary> {
        return fetchByTagIdWithMeta(
            tagId = tagId,
            titleType = titleType,
            page = page,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        ).galleries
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

        val resolved = runSingleFlight(
            inFlightMap = topicInFlight,
            flightKey = memKey,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        ) {
            val startEpoch = cacheEpoch.get()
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
                if (cacheEpoch.get() == startEpoch) {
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
