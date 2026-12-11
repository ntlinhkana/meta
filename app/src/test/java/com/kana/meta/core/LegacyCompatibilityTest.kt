package com.kana.meta.core

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.SortType
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.util.FormattingUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyCompatibilityTest {

    @Test
    fun localSortConfig_decodesLegacySignedMinus127AsDateDesc() {
        val decoded = LocalSortConfig.decode(-127)
        assertEquals(LocalSortConfig.Type.DATE, decoded.type)
        assertTrue(decoded.descending)
        assertEquals(-127, decoded.encode())
    }

    @Test
    fun languageOrdinals_matchLegacyNclientSettingsXmlExactMapping() {
        assertEquals(0, Language.ENGLISH.ordinal)
        assertEquals(1, Language.CHINESE.ordinal)
        assertEquals(2, Language.JAPANESE.ordinal)
        assertEquals(3, Language.ALL.ordinal)
        assertEquals(4, Language.UNKNOWN.ordinal)
        assertEquals(Language.ALL, Language.fromOrdinal(Language.UNKNOWN.ordinal))
    }

    @Test
    fun sortType_mapsLegacyOrdinal2ToWeeklyPopularAndAvoidsSubstringShadowing() {
        assertEquals(SortType.POPULAR_WEEKLY, SortType.fromLegacyOrdinal(2))
        assertEquals(SortType.POPULAR_WEEKLY, SortType.findFromAddition("popular-week"))
        assertEquals(SortType.POPULAR_DAILY, SortType.findFromAddition("popular-today"))
        assertEquals(SortType.POPULAR_MONTH, SortType.findFromAddition("popular-month"))
        assertEquals(SortType.POPULAR_ALL_TIME, SortType.findFromAddition("popular"))
        assertEquals(SortType.RECENT_ALL_TIME, SortType.findFromAddition(null))
    }

    @Test
    fun autoSkipOnboarding_skipsWhenImportedLegacyDataExists() {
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
                favoriteCount = 13,
                historyCount = 0,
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
        assertFalse(
            OnboardingDefaults.shouldAutoSkipOnboarding(
                hasExplicitOnboardingKey = true,
                hasLastVersion = true,
                favoriteCount = 13,
                historyCount = 706,
                filteredTagCount = 3
            )
        )
    }

    @Test
    fun foreignSavePath_autoRemapsUnreadableAndroidDataPathButKeepsSharedPaths() {
        val remapped = OnboardingDefaults.resolveSafeSavePath(
            savedPath = "/storage/emulated/0/Android/data/com.IlFforever.nclientv3/files",
            currentPackageName = "com.kana.meta.debug",
            defaultPackageRoot = "/storage/emulated/0/Android/data/com.kana.meta.debug/files",
            isSavedPathReadable = false
        )
        assertEquals("/storage/emulated/0/Android/data/com.kana.meta.debug/files", remapped)

        val keptReadableForeign = OnboardingDefaults.resolveSafeSavePath(
            savedPath = "/storage/emulated/0/Android/data/com.IlFforever.nclientv3/files",
            currentPackageName = "com.kana.meta.debug",
            defaultPackageRoot = "/storage/emulated/0/Android/data/com.kana.meta.debug/files",
            isSavedPathReadable = true
        )
        assertEquals("/storage/emulated/0/Android/data/com.IlFforever.nclientv3/files", keptReadableForeign)

        val keptShared = OnboardingDefaults.resolveSafeSavePath(
            savedPath = "/storage/emulated/0/NClientV3",
            currentPackageName = "com.kana.meta.debug",
            defaultPackageRoot = "/storage/emulated/0/Android/data/com.kana.meta.debug/files",
            isSavedPathReadable = false
        )
        assertEquals("/storage/emulated/0/NClientV3", keptShared)

        val keptOwn = OnboardingDefaults.resolveSafeSavePath(
            savedPath = "/storage/emulated/0/Android/data/com.kana.meta.debug/files",
            currentPackageName = "com.kana.meta.debug",
            defaultPackageRoot = "/storage/emulated/0/Android/data/com.kana.meta.debug/files",
            isSavedPathReadable = false
        )
        assertEquals("/storage/emulated/0/Android/data/com.kana.meta.debug/files", keptOwn)
    }

    @Test
    fun storageTree_downloadDirForRootResolvesNclientV3WithoutDoubleNesting() {
        val parent = java.io.File("/storage/emulated/0")
        assertEquals(
            java.io.File("/storage/emulated/0/NClientV3/Download").path,
            com.kana.meta.data.storage.StorageTree.downloadDirForRoot(parent).path
        )
        val direct = java.io.File("/storage/emulated/0/NClientV3")
        assertEquals(
            java.io.File("/storage/emulated/0/NClientV3/Download").path,
            com.kana.meta.data.storage.StorageTree.downloadDirForRoot(direct).path
        )
    }

    @Test
    fun legacyIdFileRegex_supportsOneThroughEightDigitIds() {
        assertTrue(OnboardingDefaults.ID_FILE_REGEX.matches(".1"))
        assertTrue(OnboardingDefaults.ID_FILE_REGEX.matches(".702542"))
        assertTrue(OnboardingDefaults.ID_FILE_REGEX.matches(".1234567"))
        assertTrue(OnboardingDefaults.ID_FILE_REGEX.matches(".12345678"))
        assertFalse(OnboardingDefaults.ID_FILE_REGEX.matches(".nomedia"))
        assertFalse(OnboardingDefaults.ID_FILE_REGEX.matches("123456"))
    }

    @Test
    fun legacySearchHistoryCleaner_stripsEmbeddedNewlineAutocompleteSuffixes() {
        assertEquals("Fukemachi", FormattingUtils.cleanLegacySearchHistoryEntry("Fukemachi\n1"))
        assertEquals("Hamachi", FormattingUtils.cleanLegacySearchHistoryEntry("Hamachi\n★\n2"))
        assertEquals("Shumoo", FormattingUtils.cleanLegacySearchHistoryEntry("Shumoo"))
    }
}
