package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.model.ThemeMode
import com.maxwai.nclientv3.core.policy.ThemePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePolicyTest {

    @Test
    fun startupResolution_handlesLegacySettingsXmlCombinations() {
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveStartupMode("light", false))
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveStartupMode("light", true))
        assertEquals(ThemeMode.DARK, ThemePolicy.resolveStartupMode("dark", false))
        assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveStartupMode("dark", true))
        assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveStartupMode("black", false))
        assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveStartupMode("black", true))
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveStartupMode(null, false))
        assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveStartupMode(null, true))
    }

    @Test
    fun quickToggle_allSixTransitionsWorkDeterministically() {
        assertEquals(ThemeMode.DARK, ThemePolicy.resolveQuickToggleTarget(ThemeMode.LIGHT, "dark"))
        assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveQuickToggleTarget(ThemeMode.LIGHT, "black"))
        assertEquals(ThemeMode.DARK, ThemePolicy.resolveQuickToggleTarget(ThemeMode.LIGHT, null))
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveQuickToggleTarget(ThemeMode.DARK, "dark"))
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveQuickToggleTarget(ThemeMode.AMOLED, "black"))
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveQuickToggleTarget(ThemeMode.AMOLED, "dark"))
    }

    @Test
    fun lastDarkMemory_preservesAmoledAcrossLightRoundTrip() {
        val afterEnteringAmoled = ThemePolicy.resolveNextLastDarkPref(ThemeMode.AMOLED, "dark")
        assertEquals("black", afterEnteringAmoled)

        val afterTogglingToLight = ThemePolicy.resolveNextLastDarkPref(ThemeMode.LIGHT, afterEnteringAmoled)
        assertEquals("black", afterTogglingToLight)

        val restoredMode = ThemePolicy.resolveQuickToggleTarget(ThemeMode.LIGHT, afterTogglingToLight)
        assertEquals(ThemeMode.AMOLED, restoredMode)
    }

    @Test
    fun blackThemeFlag_matchesOnlyAmoled() {
        assertFalse(ThemePolicy.toBlackThemeFlag(ThemeMode.LIGHT))
        assertFalse(ThemePolicy.toBlackThemeFlag(ThemeMode.DARK))
        assertTrue(ThemePolicy.toBlackThemeFlag(ThemeMode.AMOLED))
    }
}
