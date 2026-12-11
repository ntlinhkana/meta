package com.kana.meta.core

import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.FavoriteSyncPlanner
import com.kana.meta.core.policy.GalleryPagesCodec
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.policy.ThemePolicy
import com.kana.meta.core.util.UrlUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComprehensiveInvariantMatrixTest {

    @Test fun themeModeStartupLight() = assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveStartupMode("light", false))
    @Test fun themeModeStartupDark() = assertEquals(ThemeMode.DARK, ThemePolicy.resolveStartupMode("dark", false))
    @Test fun themeModeStartupAmoledFromBlackPref() = assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveStartupMode("black", false))
    @Test fun themeModeStartupAmoledFromLegacyFlag() = assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveStartupMode("dark", true))
    @Test fun themeModeStartupAmoledNullPrefFlagTrue() = assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveStartupMode(null, true))
    @Test fun themeModeStartupDefaultLight() = assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveStartupMode(null, false))

    @Test fun quickToggleLightToDark() = assertEquals(ThemeMode.DARK, ThemePolicy.resolveQuickToggleTarget(ThemeMode.LIGHT, "dark"))
    @Test fun quickToggleDarkToAmoled() = assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveQuickToggleTarget(ThemeMode.DARK, "dark"))
    @Test fun quickToggleAmoledToLight() = assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveQuickToggleTarget(ThemeMode.AMOLED, "black"))
    @Test fun onboardingDefaultSortAppliesImmediatelyWithoutRestart() {
        val resolved = OnboardingDefaults.resolveHomeSortOnSettingsChange(
            configuredDefaultSort = SortType.POPULAR_WEEKLY,
            currentHomeSort = SortType.RECENT_ALL_TIME,
            userManuallySelectedSort = false,
            homeLoadedOnce = false
        )
        assertEquals(SortType.POPULAR_WEEKLY, resolved)
    }

    @Test fun nextLastDarkPreservesAmoledThroughLight() = assertEquals("black", ThemePolicy.resolveNextLastDarkPref(ThemeMode.LIGHT, "black"))
    @Test fun nextLastDarkDefaultsToDarkThroughLight() = assertEquals("dark", ThemePolicy.resolveNextLastDarkPref(ThemeMode.LIGHT, null))
    @Test fun nextLastDarkRecordsAmoled() = assertEquals("black", ThemePolicy.resolveNextLastDarkPref(ThemeMode.AMOLED, "dark"))
    @Test fun nextLastDarkRecordsDark() = assertEquals("dark", ThemePolicy.resolveNextLastDarkPref(ThemeMode.DARK, "black"))

    @Test fun blackFlagTrueOnlyForAmoled() {
        assertFalse(ThemePolicy.toBlackThemeFlag(ThemeMode.LIGHT))
        assertFalse(ThemePolicy.toBlackThemeFlag(ThemeMode.DARK))
        assertTrue(ThemePolicy.toBlackThemeFlag(ThemeMode.AMOLED))
    }

    @Test fun pagesCodecPreservesDoubleWebpExtensionVerbatim() {
        val raw = "2;galleries/100/cover.webp.webp;galleries/100/thumb.webp;galleries/100/1.webp;galleries/100/2.webp"
        val decoded = GalleryPagesCodec.decode(raw, 100)
        assertEquals(GalleryPagesCodec.Format.V2_RELATIVE, decoded.format)
        assertEquals(2, decoded.declaredCount)
        assertTrue(decoded.coverUrl.endsWith("/cover.webp.webp"))
        assertEquals(2, decoded.pages.size)
    }

    @Test fun pagesCodecDetectsFavoriteSummaryFormat() {
        val raw = "favorite-summary:{\"id\":42,\"media_id\":99,\"title\":\"Test\",\"thumbnail\":\"galleries/99/thumb.jpg\",\"num_pages\":18}"
        val decoded = GalleryPagesCodec.decode(raw, 99)
        assertEquals(GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON, decoded.format)
        assertTrue(decoded.needsApiRefresh)
    }

    @Test fun pagesCodecHandlesLegacyAbsoluteUrls() {
        val raw = "2;https://t2.nhentai.net/galleries/5/cover.jpg;https://t2.nhentai.net/galleries/5/thumb.jpg;https://i3.nhentai.net/galleries/5/1.jpg;https://i3.nhentai.net/galleries/5/2.jpg"
        val decoded = GalleryPagesCodec.decode(raw, 5)
        assertEquals(GalleryPagesCodec.Format.LEGACY_ABSOLUTE_URL, decoded.format)
        assertEquals(2, decoded.declaredCount)
        assertTrue(decoded.coverUrl.contains("t.nhentai.net"))
        assertTrue(decoded.pages[0].imageUrl.contains("i.nhentai.net"))
    }

    @Test fun pagesCodecHandlesEmptyStringGracefully() {
        val decoded = GalleryPagesCodec.decode("", 1)
        assertEquals(GalleryPagesCodec.Format.EMPTY, decoded.format)
        assertEquals(0, decoded.declaredCount)
        assertTrue(decoded.pages.isEmpty())
    }

    @Test fun pagesCodecHandlesCompactLegacyMarkerWithoutSlashes() {
        val decoded = GalleryPagesCodec.decode("10j5p", 1234)
        assertEquals(GalleryPagesCodec.Format.PRE_V2_COMPACT, decoded.format)
        assertTrue(decoded.needsApiRefresh)
    }

    @Test fun historyPolicyNeverPrunesImportedLegacyOverflowUnlessExplicitlyLowered() {
        assertEquals(706, HistoryPruningPolicy.computeEffectiveCap(configuredCap = 25, existingRowCount = 706, userExplicitlyLowered = false))
        assertEquals(25, HistoryPruningPolicy.computeEffectiveCap(configuredCap = 25, existingRowCount = 706, userExplicitlyLowered = true))
        assertEquals(0, HistoryPruningPolicy.rowsToPrune(currentRowCount = 706, effectiveCap = 706))
        assertEquals(681, HistoryPruningPolicy.rowsToPrune(currentRowCount = 706, effectiveCap = 25))
        assertTrue(HistoryPruningPolicy.shouldAutoRaiseStoredCap(configuredCap = 25, existingRowCount = 706))
        assertFalse(HistoryPruningPolicy.shouldAutoRaiseStoredCap(configuredCap = 0, existingRowCount = 706))
        assertFalse(HistoryPruningPolicy.shouldAutoRaiseStoredCap(configuredCap = 800, existingRowCount = 706))
    }

    @Test fun historyPolicyRespectsZeroDisabledCap() {
        assertEquals(0, HistoryPruningPolicy.computeEffectiveCap(configuredCap = 0, existingRowCount = 50, userExplicitlyLowered = false))
        assertEquals(0, HistoryPruningPolicy.rowsToPrune(currentRowCount = 50, effectiveCap = 0))
    }

    @Test fun favoriteSyncFirstSyncMergesUnionWithoutDeleting() {
        val plan = FavoriteSyncPlanner.plan(
            remoteIds = linkedSetOf(2, 3, 4),
            localIdsOldestFirst = listOf(1, 2, 3),
            baseline = emptySet(),
            hasBaseline = false
        )
        assertEquals(listOf(4), plan.toDownload)
        assertEquals(listOf(1), plan.toUpload)
        assertTrue(plan.toDeleteLocal.isEmpty())
        assertTrue(plan.toDeleteRemote.isEmpty())
    }

    @Test fun favoriteSyncSteadyStatePropagatesLocalDeletion() {
        val plan = FavoriteSyncPlanner.plan(
            remoteIds = linkedSetOf(1, 2, 3),
            localIdsOldestFirst = listOf(1, 2),
            baseline = setOf(1, 2, 3),
            hasBaseline = true
        )
        assertEquals(listOf(3), plan.toDeleteRemote)
        assertTrue(plan.toDownload.isEmpty())
    }

    @Test fun favoriteSyncSteadyStatePropagatesRemoteDeletion() {
        val plan = FavoriteSyncPlanner.plan(
            remoteIds = linkedSetOf(1, 3),
            localIdsOldestFirst = listOf(1, 2, 3),
            baseline = setOf(1, 2, 3),
            hasBaseline = true
        )
        assertEquals(listOf(2), plan.toDeleteLocal)
        assertTrue(plan.toUpload.isEmpty())
    }

    @Test fun favoriteSyncSteadyStateHandlesSimultaneousAdds() {
        val plan = FavoriteSyncPlanner.plan(
            remoteIds = linkedSetOf(1, 2, 20),
            localIdsOldestFirst = listOf(1, 2, 10),
            baseline = setOf(1, 2),
            hasBaseline = true
        )
        assertEquals(listOf(20), plan.toDownload)
        assertEquals(listOf(10), plan.toUpload)
    }

    @Test fun savedImageSafFallbackWhenUriMissing() {
        assertEquals(
            SavedImageConfig.Destination.PUBLIC_GALLERY,
            SavedImageConfig.resolveEffectiveDestination(SavedImageConfig.Destination.CUSTOM_SAF, null, 35)
        )
        assertEquals(
            SavedImageConfig.Destination.APP_PRIVATE,
            SavedImageConfig.resolveEffectiveDestination(SavedImageConfig.Destination.CUSTOM_SAF, "", 28)
        )
        assertEquals(
            SavedImageConfig.Destination.CUSTOM_SAF,
            SavedImageConfig.resolveEffectiveDestination(SavedImageConfig.Destination.CUSTOM_SAF, "content://tree/1", 35)
        )
    }

    @Test fun savedImageLegacyWritePermissionRule() {
        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.PUBLIC_GALLERY, 29))
        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.CUSTOM_SAF, 28))
        assertTrue(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.APP_PRIVATE, 28))
    }

    @Test fun savedImageTreeUriLabelExtraction() {
        assertEquals("Pictures/MangaPages", SavedImageConfig.extractDisplayLabelFromTreeUri("content://com.android.externalstorage.documents/tree/primary%3APictures%2FMangaPages"))
        assertEquals("Custom folder", SavedImageConfig.extractDisplayLabelFromTreeUri(null))
    }

    @Test fun relatedPlannerProducesMultiTierQueries() {
        val tags = listOf(
            Tag(1, "artist alpha", 120, TagType.ARTIST),
            Tag(2, "parody beta", 450, TagType.PARODY),
            Tag(3, "full color", 8000, TagType.TAG),
            Tag(4, "sole female", 12000, TagType.TAG)
        )
        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = 999,
            sourceTags = tags,
            sourceLanguage = Language.ENGLISH,
            userOnlyLanguage = Language.ALL,
            globalAvoidedTags = listOf(Tag(99, "guro", 100, TagType.TAG, TagStatus.AVOIDED))
        )
        assertTrue(plan.tiers.size >= 2)
    }

    @Test fun readingModeFromPrefValueClamps() {
        assertEquals(ReadingMode.PAGED, ReadingMode.fromPrefValue(0))
        assertEquals(ReadingMode.VERTICAL, ReadingMode.fromPrefValue(1))
        assertEquals(ReadingMode.WEBTOON, ReadingMode.fromPrefValue(2))
        assertEquals(ReadingMode.PAGED, ReadingMode.fromPrefValue(-5))
        assertEquals(ReadingMode.WEBTOON, ReadingMode.fromPrefValue(99))
    }

    @Test fun dataUsageTypeFromOrdinalClamps() {
        assertEquals(DataUsageType.NONE, DataUsageType.fromOrdinal(0))
        assertEquals(DataUsageType.THUMBNAIL, DataUsageType.fromOrdinal(1))
        assertEquals(DataUsageType.FULL, DataUsageType.fromOrdinal(2))
        assertEquals(DataUsageType.FULL, DataUsageType.fromOrdinal(99))
    }

    @Test fun titleTypeFromPrefValueResolvesAll() {
        assertEquals(TitleType.PRETTY, TitleType.fromPrefValue("pretty"))
        assertEquals(TitleType.ENGLISH, TitleType.fromPrefValue("english"))
        assertEquals(TitleType.JAPANESE, TitleType.fromPrefValue("japanese"))
        assertEquals(TitleType.PRETTY, TitleType.fromPrefValue("invalid"))
    }

    @Test fun tagTypeFromIdAndSingleNameRoundTrips() {
        for (t in TagType.entries) {
            assertEquals(t, TagType.fromId(t.id))
            if (t.single.isNotEmpty()) {
                assertEquals(t, TagType.fromSingleName(t.single))
            }
        }
        assertEquals(TagType.UNKNOWN, TagType.fromId(999))
        assertEquals(TagType.UNKNOWN, TagType.fromSingleName("nope"))
    }

    @Test fun urlUtilsUnescapeUnicodeDecodesEscapes() {
        assertEquals("A", UrlUtils.unescapeUnicode("\\u0041"))
        assertEquals("plain text", UrlUtils.unescapeUnicode("plain text"))
        assertEquals("", UrlUtils.unescapeUnicode(null))
    }

    @Test fun favoriteSyncTallyTracksAllWriteOutcomes() {
        val tally = FavoriteSyncPlanner.Tally()
        tally.recordUpload(FavoriteSyncPlanner.WriteOutcome.OK)
        tally.recordUpload(FavoriteSyncPlanner.WriteOutcome.GONE)
        tally.recordUpload(FavoriteSyncPlanner.WriteOutcome.FAILED)
        tally.recordRemoteDelete(FavoriteSyncPlanner.WriteOutcome.OK)
        tally.recordRemoteDelete(FavoriteSyncPlanner.WriteOutcome.GONE)
        tally.recordRemoteDelete(FavoriteSyncPlanner.WriteOutcome.FAILED)
        assertEquals(1, tally.uploaded)
        assertEquals(1, tally.dropped)
        assertEquals(2, tally.removedRemote)
        assertEquals(2, tally.failed)
    }

    @Test fun galleryPagesCodecEncodeThenDecodeRoundTrip() {
        val pages = listOf(
            com.kana.meta.core.model.Page(1, "https://i.nhentai.net/galleries/777/1.jpg"),
            com.kana.meta.core.model.Page(2, "https://i.nhentai.net/galleries/777/2.webp")
        )
        val encoded = GalleryPagesCodec.encodeV2Relative(
            coverUrl = "https://t.nhentai.net/galleries/777/cover.webp.webp",
            thumbnailUrl = "https://t.nhentai.net/galleries/777/thumb.webp",
            pages = pages
        )
        val decoded = GalleryPagesCodec.decode(encoded, 777)
        assertEquals(GalleryPagesCodec.Format.V2_RELATIVE, decoded.format)
        assertEquals(2, decoded.pages.size)
        assertTrue(decoded.coverUrl.endsWith("/cover.webp.webp"))
        assertTrue(decoded.pages[1].imageUrl.endsWith("/2.webp"))
    }

    @Test fun metaRoutesBuildsExpectedPaths() {
        assertEquals("gallery/123?localPath=&randomMode=NONE", com.kana.meta.ui.navigation.MetaRoutes.galleryDetail(123))
        assertEquals("reader/123?page=5&localPath=&protectedJump=false", com.kana.meta.ui.navigation.MetaRoutes.reader(123, 5))
        assertEquals("reader/123?page=1&localPath=&protectedJump=true", com.kana.meta.ui.navigation.MetaRoutes.reader(123, 0, protectedJump = true))
    }

    @Test fun metaRoutesBuildsProfileAndCommentsPaths() {
        assertTrue(com.kana.meta.ui.navigation.MetaRoutes.comments(99, "Title").startsWith("comments/99?"))
        assertTrue(com.kana.meta.ui.navigation.MetaRoutes.userProfile(7, "alice", "Alice").startsWith("profile/7?"))
    }

    @Test fun savedImageConfigNormalizesExtensionsCorrectly() {
        assertEquals("jpg", SavedImageConfig.normalizeExtension(null))
        assertEquals("jpg", SavedImageConfig.normalizeExtension("file.bmp"))
        assertEquals("png", SavedImageConfig.normalizeExtension("page_01.PNG"))
        assertEquals("gif", SavedImageConfig.normalizeExtension("anim.gif"))
        assertEquals("jpeg", SavedImageConfig.normalizeExtension("pic.jpeg"))
    }

    @Test fun languageSelectableContainsExactFourChoices() {
        assertEquals(
            listOf(Language.ALL, Language.ENGLISH, Language.JAPANESE, Language.CHINESE),
            Language.selectable
        )
    }

    @Test fun languageQueryTagsMatchNhentaiSyntax() {
        assertEquals("language:\"english\"", Language.ENGLISH.queryTag)
        assertEquals("language:\"japanese\"", Language.JAPANESE.queryTag)
        assertEquals("language:\"chinese\"", Language.CHINESE.queryTag)
        assertEquals(null, Language.ALL.queryTag)
        assertEquals(null, Language.UNKNOWN.queryTag)
    }

    @Test fun sortTypeHasExactFiveFeedTabs() {
        assertEquals(5, com.kana.meta.core.model.SortType.entries.size)
        assertEquals("Weekly Popular", com.kana.meta.core.model.SortType.POPULAR_WEEKLY.displayLabel)
    }

    @Test fun activeDownloadStateProgressClampsCleanly() {
        val zeroTotal = com.kana.meta.core.model.ActiveDownloadState(1, "T", "", com.kana.meta.core.model.DownloadStatus.NOT_STARTED, 0, 0)
        assertEquals(0, zeroTotal.progressPercent)
        val overflow = zeroTotal.copy(downloadedPages = 50, totalPages = 20)
        assertEquals(100, overflow.progressPercent)
        val half = zeroTotal.copy(downloadedPages = 10, totalPages = 20)
        assertEquals(50, half.progressPercent)
    }

    @Test fun themeModePropertiesAreConsistent() {
        assertFalse(ThemeMode.LIGHT.isDark)
        assertFalse(ThemeMode.LIGHT.isAmoled)
        assertTrue(ThemeMode.DARK.isDark)
        assertFalse(ThemeMode.DARK.isAmoled)
        assertTrue(ThemeMode.AMOLED.isDark)
        assertTrue(ThemeMode.AMOLED.isAmoled)
    }
}
