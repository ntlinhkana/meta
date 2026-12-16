package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class ArtistCatalogRepository(
    private val api: NhentaiApi,
    private val apiCache: MetaApiCache,
    private val tagSearchIndex: PascalTagSearchIndex,
    private val networkMonitor: NetworkMonitor
) {
    private val memCache = ConcurrentHashMap<Int, List<GallerySummary>>()
    private val inFlight = ConcurrentHashMap<Int, CompletableDeferred<List<GallerySummary>>>()

    fun clearMemory() {
        memCache.clear()
    }

    suspend fun fetchForAnchor(
        anchor: GalleryDetail,
        titleType: TitleType,
        forceForOtherVersions: Boolean = false,
        allowInteractiveChallenge: Boolean = false
    ): List<GallerySummary> {
        val creator = pickPrimaryCreator(anchor) ?: return emptyList()
        val resolvedTagId = if (creator.id > 0) {
            creator.id
        } else {
            runSuspendCatching { tagSearchIndex.resolveExactTagId(creator.type, creator.name) }.getOrDefault(0)
        }
        if (resolvedTagId <= 0) return emptyList()

        if (!forceForOtherVersions) {
            val lookupCount = tagSearchIndex.lookupGlobalCount(creator.type, creator.name)
            val globalCount = maxOf(creator.count, lookupCount)
            if (globalCount > MAX_AUTO_CATALOG_COUNT && !SeriesStemPolicy.looksLikeNumberedSeriesWork(anchor)) {
                return emptyList()
            }
        }
        return fetchByTagId(
            tagId = resolvedTagId,
            titleType = titleType,
            allowInteractiveChallenge = allowInteractiveChallenge
        )
    }

    suspend fun fetchByTagId(
        tagId: Int,
        titleType: TitleType,
        allowInteractiveChallenge: Boolean = false
    ): List<GallerySummary> {
        if (tagId <= 0) return emptyList()
        memCache[tagId]?.let { cached ->
            return cached.map { it.withPreferredTitle(titleType) }
        }
        val cacheKey = buildCacheKey(tagId)
        val diskLookup = withContext(Dispatchers.IO) {
            apiCache.getFeed(cacheKey)
        }
        val cachedPage = diskLookup.value
        if (diskLookup.freshness == CacheFreshness.FRESH && cachedPage != null) {
            memCache[tagId] = cachedPage.galleries
            return cachedPage.galleries.map { it.withPreferredTitle(titleType) }
        }
        if (!networkMonitor.isOnline) {
            return cachedPage?.galleries?.map { it.withPreferredTitle(titleType) }.orEmpty()
        }

        val created = CompletableDeferred<List<GallerySummary>>()
        val existing = inFlight.putIfAbsent(tagId, created)
        if (existing != null) {
            return existing.await().map { it.withPreferredTitle(titleType) }
        }
        return try {
            val feed = api.fetchTaggedGalleries(
                tagId = tagId,
                sort = SortType.RECENT_ALL_TIME,
                page = 1,
                perPage = CATALOG_PER_PAGE,
                titleType = TitleType.PRETTY,
                allowInteractiveChallenge = allowInteractiveChallenge
            )
            memCache[tagId] = feed.galleries
            withContext(Dispatchers.IO) {
                runCatching { apiCache.putFeed(cacheKey, feed) }
            }
            created.complete(feed.galleries)
            feed.galleries.map { it.withPreferredTitle(titleType) }
        } catch (ce: CancellationException) {
            created.cancel(ce)
            throw ce
        } catch (err: Throwable) {
            val stale = cachedPage?.galleries
            if (!stale.isNullOrEmpty()) {
                created.complete(stale)
                stale.map { it.withPreferredTitle(titleType) }
            } else {
                created.completeExceptionally(err)
                throw err
            }
        } finally {
            inFlight.remove(tagId, created)
        }
    }

    private fun pickPrimaryCreator(anchor: GalleryDetail): Tag? {
        val artist = anchor.tags.forType(TagType.ARTIST).firstOrNull { it.name.isNotBlank() }
        if (artist != null) return artist
        return anchor.tags.forType(TagType.GROUP).firstOrNull { it.name.isNotBlank() }
    }

    companion object {
        const val CACHE_SCOPE: String = "artist_catalog_v1"
        const val CATALOG_PER_PAGE: Int = 100
        const val MAX_AUTO_CATALOG_COUNT: Int = 800

        fun buildCacheKey(tagId: Int): String {
            return ApiCachePolicy.buildFeedCacheKey(
                scope = CACHE_SCOPE,
                query = "tag:$tagId",
                sort = SortType.RECENT_ALL_TIME,
                feedLanguage = Language.ALL,
                tagSignature = "|ra=0",
                titleType = TitleType.PRETTY,
                page = 1
            )
        }
    }
}
