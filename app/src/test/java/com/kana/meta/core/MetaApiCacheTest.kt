package com.kana.meta.core

import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.network.CommentsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MetaApiCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun evaluateFreshness_respectsExactTwoHourTtlAndClockSkew() {
        val t0 = 1_700_000_000_000L
        assertEquals(CacheFreshness.MISS, ApiCachePolicy.evaluateFreshness(null, t0))
        assertEquals(CacheFreshness.MISS, ApiCachePolicy.evaluateFreshness(0L, t0))
        assertEquals(CacheFreshness.FRESH, ApiCachePolicy.evaluateFreshness(t0, t0))
        assertEquals(CacheFreshness.FRESH, ApiCachePolicy.evaluateFreshness(t0, t0 + ApiCachePolicy.DEFAULT_TTL_MS))
        assertEquals(CacheFreshness.STALE, ApiCachePolicy.evaluateFreshness(t0, t0 + ApiCachePolicy.DEFAULT_TTL_MS + 1L))
        assertEquals(CacheFreshness.FRESH, ApiCachePolicy.evaluateFreshness(t0, t0 - 60_000L))
    }

    @Test
    fun page1ToPage20AndBack_servesZeroNetworkFreshHits() {
        var now = 1_700_000_000_000L
        val cache = MetaApiCache(diskDir = tempFolder.newFolder("feed_pages"), clockMs = { now })

        val keyP1 = ApiCachePolicy.buildFeedCacheKey(
            scope = "home",
            query = "",
            sort = SortType.POPULAR_WEEKLY,
            feedLanguage = Language.ENGLISH,
            tagSignature = "",
            titleType = TitleType.PRETTY,
            page = 1
        )
        val keyP20 = ApiCachePolicy.buildFeedCacheKey(
            scope = "home",
            query = "",
            sort = SortType.POPULAR_WEEKLY,
            feedLanguage = Language.ENGLISH,
            tagSignature = "",
            titleType = TitleType.PRETTY,
            page = 20
        )

        val feed1 = FeedPage(listOf(sampleSummary(100001, "Page One Item")), page = 1, totalPages = 500)
        val feed20 = FeedPage(listOf(sampleSummary(100020, "Page Twenty Item")), page = 20, totalPages = 500)

        cache.putFeed(keyP1, feed1)
        cache.putFeed(keyP20, feed20)

        now += 30L * 60L * 1000L
        val hit20 = cache.getFeed(keyP20)
        val hit1 = cache.getFeed(keyP1)

        assertEquals(CacheFreshness.FRESH, hit20.freshness)
        assertEquals(100020, hit20.value?.galleries?.first()?.id)
        assertEquals(CacheFreshness.FRESH, hit1.freshness)
        assertEquals(100001, hit1.value?.galleries?.first()?.id)
    }

    @Test
    fun weeklyPopularToRecentAndBack_isolatedKeysServeFreshHits() {
        val now = 1_700_000_000_000L
        val cache = MetaApiCache(diskDir = tempFolder.newFolder("sorts"), clockMs = { now })

        val weeklyKey = ApiCachePolicy.buildFeedCacheKey(
            scope = "home",
            query = "",
            sort = SortType.POPULAR_WEEKLY,
            feedLanguage = Language.ALL,
            tagSignature = "",
            titleType = TitleType.PRETTY,
            page = 1
        )
        val recentKey = ApiCachePolicy.buildFeedCacheKey(
            scope = "home",
            query = "",
            sort = SortType.RECENT_ALL_TIME,
            feedLanguage = Language.ALL,
            tagSignature = "",
            titleType = TitleType.PRETTY,
            page = 1
        )
        assertNotEquals(weeklyKey, recentKey)

        cache.putFeed(weeklyKey, FeedPage(listOf(sampleSummary(555, "Weekly Hit")), 1, 100))
        cache.putFeed(recentKey, FeedPage(listOf(sampleSummary(777, "Recent Hit")), 1, 100))

        assertEquals(555, cache.getFeed(weeklyKey).value?.galleries?.first()?.id)
        assertEquals(777, cache.getFeed(recentKey).value?.galleries?.first()?.id)
        assertEquals(555, cache.getFeed(weeklyKey).value?.galleries?.first()?.id)
    }

    @Test
    fun coldReopenWithinTwoHours_hydratesFeedDetailCommentsRelatedFromL2Disk() {
        var now = 1_700_000_000_000L
        val dir = tempFolder.newFolder("cold_reopen")
        val firstRun = MetaApiCache(diskDir = dir, clockMs = { now })

        val feedKey = ApiCachePolicy.buildFeedCacheKey(
            scope = "home",
            query = "",
            sort = SortType.POPULAR_WEEKLY,
            feedLanguage = Language.ENGLISH,
            tagSignature = "ra=0",
            titleType = TitleType.PRETTY,
            page = 1
        )
        val detail = sampleDetail(674013)
        val comments = CommentsPage(
            comments = listOf(
                CommentItem(
                    id = 9001,
                    galleryId = 674013,
                    posterId = 42,
                    posterUsername = "reader",
                    posterSlug = "reader",
                    posterAvatarUrl = "https://i.nhentai.net/avatars/42.png",
                    isStaff = false,
                    isSuperuser = false,
                    postDateMillis = 1_699_000_000_000L,
                    body = "Great chapter!"
                )
            ),
            page = 1,
            totalPages = 3,
            totalCount = 45
        )
        val related = listOf(sampleSummary(674014, "Related Work"))

        firstRun.putFeed(feedKey, FeedPage(listOf(sampleSummary(674013, "Persisted Work")), 1, 88))
        firstRun.putDetail(detail)
        firstRun.putComments(674013, 1, comments)
        firstRun.putRelated(674013, related)

        now += 90L * 60L * 1000L
        val reopened = MetaApiCache(diskDir = dir, clockMs = { now })

        val feedHit = reopened.getFeed(feedKey)
        assertEquals(CacheFreshness.FRESH, feedHit.freshness)
        assertEquals(674013, feedHit.value?.galleries?.first()?.id)
        assertEquals(88, feedHit.value?.totalPages)

        val detailHit = reopened.getDetail(674013)
        assertEquals(CacheFreshness.FRESH, detailHit.freshness)
        assertEquals("Sample Title 674013", detailHit.value?.titlePretty)
        assertEquals(3, detailHit.value?.pages?.size)
        assertEquals("https://i.nhentai.net/galleries/999/2.webp", detailHit.value?.pages?.get(1)?.imageUrl)

        val commentsHit = reopened.getComments(674013, 1)
        assertEquals(CacheFreshness.FRESH, commentsHit.freshness)
        assertEquals(45, commentsHit.value?.totalCount)
        assertEquals("Great chapter!", commentsHit.value?.comments?.first()?.body)

        val relatedHit = reopened.getRelated(674013)
        assertEquals(CacheFreshness.FRESH, relatedHit.freshness)
        assertEquals(674014, relatedHit.value?.first()?.id)
    }

    @Test
    fun afterTwoHours_transitionsToStaleWithOfflineFallbackPayloadPreserved() {
        var now = 1_700_000_000_000L
        val cache = MetaApiCache(diskDir = tempFolder.newFolder("stale_fallback"), clockMs = { now })
        val key = ApiCachePolicy.buildFeedCacheKey(
            scope = "home",
            query = "",
            sort = SortType.POPULAR_WEEKLY,
            feedLanguage = Language.ALL,
            tagSignature = "",
            titleType = TitleType.PRETTY,
            page = 1
        )
        cache.putFeed(key, FeedPage(listOf(sampleSummary(300, "Cached Item")), 1, 10))

        now += ApiCachePolicy.DEFAULT_TTL_MS + 5_000L
        cache.clearMemoryOnly()

        val lookup = cache.getFeed(key)
        assertEquals(CacheFreshness.STALE, lookup.freshness)
        assertNotNull(lookup.value)
        assertEquals(300, lookup.value?.galleries?.first()?.id)
    }

    @Test
    fun tagSignatureIsOrderIndependentAndInvalidateAllFeedsPreservesDetails() {
        val cache = MetaApiCache(diskDir = tempFolder.newFolder("invalidation"))
        val t1 = Tag(id = 10, name = "a", type = TagType.TAG, status = TagStatus.ACCEPTED)
        val t2 = Tag(id = 20, name = "b", type = TagType.ARTIST, status = TagStatus.AVOIDED)

        assertEquals(
            ApiCachePolicy.buildTagFilterSignature(listOf(t1, t2), removeAvoided = true),
            ApiCachePolicy.buildTagFilterSignature(listOf(t2, t1), removeAvoided = true)
        )

        val feedKey = ApiCachePolicy.buildFeedCacheKey("home", "", SortType.RECENT_ALL_TIME, Language.ALL, "sig", TitleType.PRETTY, 1)
        cache.putFeed(feedKey, FeedPage(listOf(sampleSummary(1, "F")), 1, 2))
        cache.putDetail(sampleDetail(50))

        cache.invalidateAllFeeds()

        assertEquals(CacheFreshness.MISS, cache.getFeed(feedKey).freshness)
        assertNull(cache.getFeed(feedKey).value)
        assertEquals(CacheFreshness.FRESH, cache.getDetail(50).freshness)
    }

    @Test
    fun diskLruPruning_evictsOldestFilesDownToBudget() {
        var now = 1_700_000_000_000L
        val dir = tempFolder.newFolder("lru_prune")
        val cache = MetaApiCache(
            diskDir = dir,
            maxDiskBytes = 1200L,
            clockMs = { now }
        )

        for (i in 1..6) {
            now += 1000L
            val k = ApiCachePolicy.buildFeedCacheKey("home", "q$i", SortType.RECENT_ALL_TIME, Language.ALL, "", TitleType.PRETTY, i)
            cache.putFeed(k, FeedPage(listOf(sampleSummary(i, "Title $i with extra padding text")), i, 10))
        }
        cache.pruneDiskIfNeeded(force = true)

        assertTrue(cache.diskUsageBytes() <= 1200L)
        assertTrue(cache.diskUsageBytes() > 0L)
    }

    private fun sampleSummary(id: Int, title: String): GallerySummary {
        return GallerySummary(
            id = id,
            mediaId = id + 100,
            title = title,
            thumbnailUrl = "https://t.nhentai.net/galleries/$id/thumb.webp",
            pageCount = 24,
            language = Language.ENGLISH,
            tags = TagList.fromFlatList(
                listOf(
                    Tag(id = 12227, name = "english", type = TagType.LANGUAGE),
                    Tag(id = 99, name = "artist_one", type = TagType.ARTIST)
                )
            )
        )
    }

    private fun sampleDetail(id: Int): GalleryDetail {
        return GalleryDetail(
            id = id,
            mediaId = 999,
            titlePretty = "Sample Title $id",
            titleEnglish = "Sample English $id",
            titleJapanese = "",
            favoriteCount = 420,
            uploadDateMillis = 1_690_000_000_000L,
            pageCount = 3,
            coverUrl = "https://t.nhentai.net/galleries/999/cover.webp",
            thumbnailUrl = "https://t.nhentai.net/galleries/999/thumb.webp",
            pages = listOf(
                Page(0, "https://i.nhentai.net/galleries/999/1.webp", "https://t.nhentai.net/galleries/999/1t.webp", 1200, 1700),
                Page(1, "https://i.nhentai.net/galleries/999/2.webp", "https://t.nhentai.net/galleries/999/2t.webp", 1200, 1700),
                Page(2, "https://i.nhentai.net/galleries/999/3.webp", "https://t.nhentai.net/galleries/999/3t.webp", 1200, 1700)
            ),
            tags = TagList.fromFlatList(listOf(Tag(12227, "english", 100, TagType.LANGUAGE))),
            language = Language.ENGLISH,
            related = listOf(sampleSummary(id + 1, "Rel")),
            maxSize = Size(1200, 1700),
            minSize = Size(1200, 1700)
        )
    }
}
