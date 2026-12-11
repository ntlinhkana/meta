package com.maxwai.nclientv3.utility;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.utility.ThemeHelper.ThemeSwitchAction;

import org.junit.Test;

public class ThemeSwitchPolicyTest {

    @Test
    public void allSixTransitionsUnderSystemLightAndSystemDarkResolveDeterministically() {
        assertEquals(ThemeSwitchAction.APPLY_NIGHT_MODE,
            ThemeHelper.resolveSwitchAction(false, true, false, false));
        assertEquals(ThemeSwitchAction.APPLY_NIGHT_MODE,
            ThemeHelper.resolveSwitchAction(true, false, false, false));

        assertEquals(ThemeSwitchAction.APPLY_NIGHT_MODE,
            ThemeHelper.resolveSwitchAction(false, true, false, true));
        assertEquals(ThemeSwitchAction.APPLY_NIGHT_MODE,
            ThemeHelper.resolveSwitchAction(true, false, true, false));

        assertEquals(ThemeSwitchAction.MANUAL_RECREATE,
            ThemeHelper.resolveSwitchAction(true, true, false, true));
        assertEquals(ThemeSwitchAction.MANUAL_RECREATE,
            ThemeHelper.resolveSwitchAction(true, true, true, false));
    }

    @Test
    public void unchangedRenderedThemeRequiresNoRecreate() {
        assertEquals(ThemeSwitchAction.NONE,
            ThemeHelper.resolveSwitchAction(false, false, false, false));
        assertEquals(ThemeSwitchAction.NONE,
            ThemeHelper.resolveSwitchAction(true, true, false, false));
        assertEquals(ThemeSwitchAction.NONE,
            ThemeHelper.resolveSwitchAction(true, true, true, true));
        assertFalse(ThemeHelper.needsManualRecreate(false, false, false, false));
        assertFalse(ThemeHelper.needsManualRecreate(true, true, false, false));
        assertFalse(ThemeHelper.needsManualRecreate(true, true, true, true));
    }

    @Test
    public void darkToOledBlackRequiresSingleManualRecreate() {
        assertTrue(ThemeHelper.needsManualRecreate(true, true, false, true));
        assertTrue(ThemeHelper.needsManualRecreate(true, true, true, false));
    }

    @Test
    public void toggleTargetUsesRenderedNightModeEvenWhenSystemDarkDiffersFromDefaultPref() {
        assertEquals("light",
            ThemeHelper.resolveToggleTarget(true, false, "dark", "light", "dark", "black"));
        assertEquals("light",
            ThemeHelper.resolveToggleTarget(true, true, "black", "light", "dark", "black"));

        assertEquals("dark",
            ThemeHelper.resolveToggleTarget(false, false, "dark", "light", "dark", "black"));
        assertEquals("black",
            ThemeHelper.resolveToggleTarget(false, false, "black", "light", "dark", "black"));
        assertEquals("dark",
            ThemeHelper.resolveToggleTarget(false, false, null, "light", "dark", "black"));
        assertEquals("dark",
            ThemeHelper.resolveToggleTarget(false, false, "light", "light", "dark", "black"));
    }
}
