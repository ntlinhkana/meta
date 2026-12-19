package com.kana.meta.ui

import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.data.update.AppUpdateUiState
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.ui.components.LucianSettingsCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Milestone6SettingsPushOtaTest {

    @Test
    fun settingsPushStackExposesSevenCanonicalCategories() {
        val ids = LucianSettingsCategory.entries.map { it.id }
        assertEquals(7, ids.size)
        assertTrue("appearance" in ids)
        assertTrue("browsing" in ids)
        assertTrue("reader" in ids)
        assertTrue("network" in ids)
        assertTrue("storage" in ids)
        assertTrue("privacy" in ids)
        assertTrue("backup_about" in ids)
    }

    @Test
    fun settingsSearchIndexAssignsCategoriesForEveryEntry() {
        val entries = SettingsSearchIndex.defaultEntries
        assertTrue(entries.isNotEmpty())
        val theme = entries.first { it.key == "theme_select" }
        assertEquals(SettingsSearchIndex.SettingsCategory.APPEARANCE, theme.category)
        val isp = entries.first { it.key == "meta_isp_bypass_enabled" }
        assertEquals(SettingsSearchIndex.SettingsCategory.NETWORK, isp.category)
        val cache = entries.first { it.key == "cache" }
        assertEquals(SettingsSearchIndex.SettingsCategory.STORAGE, cache.category)
        val export = entries.first { it.key == "export" }
        assertEquals(SettingsSearchIndex.SettingsCategory.BACKUP_ABOUT, export.category)
        val pin = entries.first { it.key == "has_credentials" }
        assertEquals(SettingsSearchIndex.SettingsCategory.PRIVACY, pin.category)
    }

    @Test
    fun otaUiStateTracksPausedPhaseAndProgressFraction() {
        val paused = AppUpdateUiState(
            phase = OtaPhase.PAUSED,
            downloadedBytes = 12_500_000L,
            totalBytes = 25_000_000L,
            speedBytesPerSec = 0L
        )
        assertEquals(OtaPhase.PAUSED, paused.phase)
        assertEquals(0.5f, paused.progressFraction)
    }
}
