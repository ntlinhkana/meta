package com.kana.meta.core

import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.ThemePolicy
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
    fun threeWayCycle_cyclesLightDarkAmoledLightDeterministically() {
        assertEquals(ThemeMode.DARK, ThemePolicy.resolveCycleNextMode(ThemeMode.LIGHT))
        assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveCycleNextMode(ThemeMode.DARK))
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveCycleNextMode(ThemeMode.AMOLED))

        assertEquals(ThemeMode.DARK, ThemePolicy.resolveQuickToggleTarget(ThemeMode.LIGHT, "dark"))
        assertEquals(ThemeMode.AMOLED, ThemePolicy.resolveQuickToggleTarget(ThemeMode.DARK, "dark"))
        assertEquals(ThemeMode.LIGHT, ThemePolicy.resolveQuickToggleTarget(ThemeMode.AMOLED, "black"))
    }

    @Test
    fun lastDarkMemory_recordsDarkAndAmoledWithoutAffectingThreeWayCycle() {
        val afterEnteringAmoled = ThemePolicy.resolveNextLastDarkPref(ThemeMode.AMOLED, "dark")
        assertEquals("black", afterEnteringAmoled)

        val afterTogglingToLight = ThemePolicy.resolveNextLastDarkPref(ThemeMode.LIGHT, afterEnteringAmoled)
        assertEquals("black", afterTogglingToLight)

        assertEquals(ThemeMode.DARK, ThemePolicy.resolveCycleNextMode(ThemeMode.LIGHT))
    }

    @Test
    fun blackThemeFlag_matchesOnlyAmoled() {
        assertFalse(ThemePolicy.toBlackThemeFlag(ThemeMode.LIGHT))
        assertFalse(ThemePolicy.toBlackThemeFlag(ThemeMode.DARK))
        assertTrue(ThemePolicy.toBlackThemeFlag(ThemeMode.AMOLED))
    }
}
