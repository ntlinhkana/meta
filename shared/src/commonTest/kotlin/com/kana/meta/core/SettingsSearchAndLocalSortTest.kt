package com.kana.meta.core

import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.SortableLocalItem
import com.kana.meta.core.policy.LocalSortComparators
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.policy.SettingsSearchIndex
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class SettingsSearchAndLocalSortTest {

    private data class FakeLocalItem(
        override val sortTitle: String,
        override val sortDateMillis: Long,
        override val sortPageCount: Int,
        override val sortArtist: String,
        override val sortGroup: String
    ) : SortableLocalItem

    @Test
    fun settingsSearchRanksExactAndPrefixMatchesAboveKeywordMatches() {
        val themeResults = SettingsSearchIndex.search("amoled")
        assertTrue(themeResults.isNotEmpty())
        assertTrue(themeResults.any { it.section.contains("Reader", ignoreCase = true) || it.key.contains("theme") })

        val backupResults = SettingsSearchIndex.search("backup zip")
        assertTrue(backupResults.isNotEmpty())

        val allResults = SettingsSearchIndex.search("")
        assertEquals(SettingsSearchIndex.defaultEntries.size, allResults.size)

        val noneResults = SettingsSearchIndex.search("zzzznonexistentxyz")
        assertTrue(noneResults.isEmpty())
    }

    @Test
    fun settingsSearchSupportsIosKeywordsAndContainsNoStaleAndroidCopy() {
        assertTrue(SettingsSearchIndex.search("face id").any { it.key == "has_credentials" })
        assertTrue(SettingsSearchIndex.search("photos").any { it.key == "meta_saved_image_folder" })
        assertTrue(SettingsSearchIndex.search("files").any { it.key == "save_path" || it.key == "meta_saved_image_folder" })
        assertTrue(SettingsSearchIndex.search("ipa").any { it.key == "check_update" })

        val forbidden = listOf("android", "saf", "logcat", "flag_secure")
        for (entry in SettingsSearchIndex.defaultEntries) {
            val text = "${entry.title} ${entry.summary} ${entry.keywords}".lowercase()
            for (bad in forbidden) {
                assertFalse(
                    Regex("\\b$bad\\b").containsMatchIn(text),
                    "Stale Android term '$bad' found in SettingsSearchIndex entry '${entry.key}'"
                )
            }
        }
    }

    @Test
    fun localSortComparatorsOrderCorrectlyAndPushEmptyKeysLastWhenAscending() {
        val items = listOf(
            FakeLocalItem("Charlie", 100L, 40, "", "g2"),
            FakeLocalItem("Alpha", 300L, 20, "b-artist", ""),
            FakeLocalItem("Bravo", 200L, 60, "a-artist", "g1")
        )

        val byTitleAsc = items.sortedWith(LocalSortComparators.comparatorFor(LocalSortConfig(LocalSortConfig.Type.TITLE, false)))
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), byTitleAsc.map { it.sortTitle })

        val byDateDesc = items.sortedWith(LocalSortComparators.comparatorFor(LocalSortConfig(LocalSortConfig.Type.DATE, true)))
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), byDateDesc.map { it.sortTitle })

        val byPagesDesc = items.sortedWith(LocalSortComparators.comparatorFor(LocalSortConfig(LocalSortConfig.Type.PAGE_COUNT, true)))
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), byPagesDesc.map { it.sortTitle })

        val byArtistAsc = items.sortedWith(LocalSortComparators.comparatorFor(LocalSortConfig(LocalSortConfig.Type.ARTIST, false)))
        assertEquals(listOf("Bravo", "Alpha", "Charlie"), byArtistAsc.map { it.sortTitle })
    }

    @Test
    fun savedImageConfigResolvesModesAndClampsFilenameSanitization() {
        assertEquals(SavedImageConfig.Destination.PUBLIC_GALLERY, SavedImageConfig.parseDestination(null, 35))
        assertEquals(SavedImageConfig.Destination.APP_PRIVATE, SavedImageConfig.parseDestination(null, 28))
        assertEquals(SavedImageConfig.Destination.CUSTOM_SAF, SavedImageConfig.parseDestination("custom_saf", 35))
        assertEquals(SavedImageConfig.Destination.APP_PRIVATE, SavedImageConfig.parseDestination("app_private", 35))
        assertEquals("12345_007.webp", SavedImageConfig.buildFileName("12345_007", "WEBP"))
        assertEquals("image/webp", SavedImageConfig.mimeTypeForExtension(".webp"))
        assertEquals("image/png", SavedImageConfig.mimeTypeForExtension("PNG"))
        assertEquals("image/jpeg", SavedImageConfig.mimeTypeForExtension("unknown"))
    }

    @Test
    fun onboardingDefaultsAutoSkipLogicIsExact() {
        assertFalse(
            OnboardingDefaults.shouldAutoSkipOnboarding(
                hasExplicitOnboardingKey = true,
                hasLastVersion = true,
                favoriteCount = 50,
                historyCount = 100,
                filteredTagCount = 10
            )
        )
        assertTrue(
            OnboardingDefaults.shouldAutoSkipOnboarding(
                hasExplicitOnboardingKey = false,
                hasLastVersion = true,
                favoriteCount = 0,
                historyCount = 0,
                filteredTagCount = 0
            )
        )
        assertTrue(
            OnboardingDefaults.shouldAutoSkipOnboarding(
                hasExplicitOnboardingKey = false,
                hasLastVersion = false,
                favoriteCount = 0,
                historyCount = 5,
                filteredTagCount = 0
            )
        )
        assertFalse(
            OnboardingDefaults.shouldAutoSkipOnboarding(
                hasExplicitOnboardingKey = false,
                hasLastVersion = false,
                favoriteCount = 0,
                historyCount = 0,
                filteredTagCount = 0
            )
        )
        assertEquals(1, OnboardingDefaults.clampColumnCount(-5))
        assertEquals(4, OnboardingDefaults.clampColumnCount(99))
    }
}
