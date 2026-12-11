package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.model.DownloadStatus
import com.maxwai.nclientv3.core.model.LocalSortConfig
import com.maxwai.nclientv3.core.model.Ranges
import com.maxwai.nclientv3.core.model.SortableLocalItem
import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagList
import com.maxwai.nclientv3.core.model.TagStatus
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.policy.DownloadConcurrencyPolicy
import com.maxwai.nclientv3.core.policy.GalleryDownloadTileState
import com.maxwai.nclientv3.core.policy.GalleryTagClassifier
import com.maxwai.nclientv3.core.policy.HostSecurityPolicy
import com.maxwai.nclientv3.core.policy.LocalSortComparators
import com.maxwai.nclientv3.core.policy.OnboardingDefaults
import com.maxwai.nclientv3.core.policy.SavedImageConfig
import com.maxwai.nclientv3.core.policy.SettingsSearchIndex
import com.maxwai.nclientv3.core.policy.TagFilterPolicy
import com.maxwai.nclientv3.core.util.UrlUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainPoliciesTest {

    @Test
    fun galleryDownloadTileState_resolvesAllFivePhasesAccurately() {
        val queued = GalleryDownloadTileState.resolve(false, DownloadStatus.NOT_STARTED, 0, 50, true, 0, 50)
        assertEquals(GalleryDownloadTileState.Phase.QUEUED, queued.phase)

        val downloading = GalleryDownloadTileState.resolve(false, DownloadStatus.DOWNLOADING, 25, 50, true, 25, 50)
        assertEquals(GalleryDownloadTileState.Phase.DOWNLOADING, downloading.phase)
        assertEquals(50, downloading.progressPercent)

        val paused = GalleryDownloadTileState.resolve(false, DownloadStatus.PAUSED, 10, 50, true, 10, 50)
        assertEquals(GalleryDownloadTileState.Phase.PAUSED, paused.phase)

        val saved = GalleryDownloadTileState.resolve(false, null, 0, 0, false, 50, 50)
        assertEquals(GalleryDownloadTileState.Phase.SAVED, saved.phase)

        val incompleteOnDiskWithoutQueue = GalleryDownloadTileState.resolve(false, null, 0, 0, false, 10, 50)
        assertEquals(GalleryDownloadTileState.Phase.IDLE, incompleteOnDiskWithoutQueue.phase)
    }

    @Test
    fun galleryTagClassifier_classifiesFormatWarningAvoidedAndCreatorFallback() {
        assertEquals(GalleryTagClassifier.TagVisualTone.FORMAT, GalleryTagClassifier.classify("full color", TagStatus.DEFAULT))
        assertEquals(GalleryTagClassifier.TagVisualTone.WARNING, GalleryTagClassifier.classify("guro", TagStatus.DEFAULT))
        assertEquals(GalleryTagClassifier.TagVisualTone.AVOIDED, GalleryTagClassifier.classify("full color", TagStatus.AVOIDED))
        assertEquals(GalleryTagClassifier.TagVisualTone.NEUTRAL, GalleryTagClassifier.classify("wholesome", TagStatus.DEFAULT))

        assertEquals(GalleryTagClassifier.FALLBACK_CREATOR, GalleryTagClassifier.resolveCreator(TagList()))
        val groupOnly = TagList.fromFlatList(listOf(Tag(1, "studio foo", 10, TagType.GROUP)))
        assertEquals("Studio Foo", GalleryTagClassifier.resolveCreator(groupOnly))
        val artistAndGroup = TagList.fromFlatList(listOf(
            Tag(1, "studio foo", 10, TagType.GROUP),
            Tag(2, "jane artist", 10, TagType.ARTIST)
        ))
        assertEquals("Jane Artist", GalleryTagClassifier.resolveCreator(artistAndGroup))
    }

    @Test
    fun settingsSearchIndex_findsAmoledWifiAndReaderHyphenInsensitively() {
        val amoled = SettingsSearchIndex.search("amoled")
        assertTrue(amoled.any { it.key == "theme_select" })

        val wifi = SettingsSearchIndex.search("wi-fi")
        assertTrue(wifi.any { it.key == "wifi_usage" })

        val rtl = SettingsSearchIndex.search("right to left")
        assertTrue(rtl.any { it.key == "use_rtl" })
    }

    @Test
    fun savedImageConfig_bypassesLegacyPermissionOnApi29Plus() {
        assertEquals(SavedImageConfig.Destination.PUBLIC_GALLERY, SavedImageConfig.defaultDestinationForApi(29))
        assertEquals(SavedImageConfig.Destination.APP_PRIVATE, SavedImageConfig.defaultDestinationForApi(28))
        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.PUBLIC_GALLERY, 29))
        assertTrue(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.APP_PRIVATE, 28))
        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.CUSTOM_SAF, 28))
        assertEquals("image/webp", SavedImageConfig.mimeTypeForExtension("page_001.webp"))
    }

    @Test
    fun downloadConcurrencyPolicy_boundsWorkersAndBackoff() {
        assertEquals(1, DownloadConcurrencyPolicy.resolveWorkerCount(1))
        assertEquals(3, DownloadConcurrencyPolicy.resolveWorkerCount(3))
        assertEquals(4, DownloadConcurrencyPolicy.resolveWorkerCount(50))
        assertEquals(250L, DownloadConcurrencyPolicy.backoffDelayMs(0))
        assertEquals(500L, DownloadConcurrencyPolicy.backoffDelayMs(1))
        assertEquals(4000L, DownloadConcurrencyPolicy.backoffDelayMs(6))
        assertTrue(DownloadConcurrencyPolicy.shouldRetry(3))
        assertFalse(DownloadConcurrencyPolicy.shouldRetry(4))
    }

    @Test
    fun localSortComparators_ordersByPrecomputedKeys() {
        data class Item(
            override val sortTitle: String,
            override val sortDateMillis: Long,
            override val sortPageCount: Int,
            override val sortArtist: String,
            override val sortGroup: String
        ) : SortableLocalItem

        val a = Item("alpha", 100L, 40, "", "g1")
        val b = Item("beta", 200L, 20, "artist_a", "g2")
        val byDateDesc = listOf(a, b).sortedWith(LocalSortComparators.comparatorFor(LocalSortConfig(LocalSortConfig.Type.DATE, true)))
        assertEquals(listOf(b, a), byDateDesc)

        val byArtistAsc = listOf(a, b).sortedWith(LocalSortComparators.comparatorFor(LocalSortConfig(LocalSortConfig.Type.ARTIST, false)))
        assertEquals(listOf(b, a), byArtistAsc)
    }

    @Test
    fun tagFilterPolicy_deduplicatesAndRejectsStaleGenerations() {
        val sig1 = TagFilterPolicy.QuerySignature.create("  yuri ", 3, false, 25, 1)
        val sig2 = TagFilterPolicy.QuerySignature.create("yuri", 3, false, 25, 1)
        assertFalse(TagFilterPolicy.shouldReload(sig1, sig2))
        assertTrue(TagFilterPolicy.shouldReload(sig1, sig1.copy(dataRevision = 2)))
        assertTrue(TagFilterPolicy.shouldApplyResult(5, 5, false))
        assertFalse(TagFilterPolicy.shouldApplyResult(4, 5, false))
        assertFalse(TagFilterPolicy.shouldApplyResult(5, 5, true))
    }

    @Test
    fun hostSecurityPolicy_blocksLookalikeAndThirdPartyDomains() {
        assertTrue(HostSecurityPolicy.belongsToSite("nhentai.net", "nhentai.net"))
        assertTrue(HostSecurityPolicy.belongsToSite("i.nhentai.net", "nhentai.net"))
        assertTrue(HostSecurityPolicy.belongsToSite("t.nhentai.net", "nhentai.net"))
        assertFalse(HostSecurityPolicy.belongsToSite("evil-nhentai.net", "nhentai.net"))
        assertFalse(HostSecurityPolicy.belongsToSite("raw.githubusercontent.com", "nhentai.net"))
    }

    @Test
    fun onboardingDefaults_andRanges_andPageCountFallbackWorkCleanly() {
        assertTrue(OnboardingDefaults.shouldShowDirectionSelector(OnboardingDefaults.SCROLL_MODE_PAGED))
        assertFalse(OnboardingDefaults.shouldShowDirectionSelector(OnboardingDefaults.SCROLL_MODE_VERTICAL))
        assertFalse(OnboardingDefaults.shouldShowDirectionSelector(OnboardingDefaults.SCROLL_MODE_WEBTOON))
        assertEquals(listOf(1, 5, 10, 15, 20), OnboardingDefaults.computeQuickJumpPages(10, 20))

        val ranges = Ranges(fromPage = 20, toPage = 100, fromDate = 7, fromDateUnit = Ranges.TimeUnit.DAY)
        assertEquals("pages:>=20 pages:<=100 uploaded:>=7d", ranges.toQuery())

        assertEquals(4, UrlUtils.computePageCount(numPages = 0, total = 95, perPage = 25, currentPage = 1))
        assertEquals(12, UrlUtils.computePageCount(numPages = 12, total = 95, perPage = 25, currentPage = 1))
    }
}
