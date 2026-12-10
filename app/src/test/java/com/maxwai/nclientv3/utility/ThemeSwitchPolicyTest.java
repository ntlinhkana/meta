package com.maxwai.nclientv3.utility;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ThemeSwitchPolicyTest {

    @Test
    public void lightDarkSwitchesDelegateToSystemNightModeWithoutManualRecreate() {
        assertFalse(ThemeHelper.needsManualRecreate(false, true, false, false));
        assertFalse(ThemeHelper.needsManualRecreate(true, false, false, false));
        assertFalse(ThemeHelper.needsManualRecreate(false, true, false, true));
        assertFalse(ThemeHelper.needsManualRecreate(true, false, true, false));
    }

    @Test
    public void darkToOledBlackRequiresSingleManualRecreate() {
        assertTrue(ThemeHelper.needsManualRecreate(true, true, false, true));
        assertTrue(ThemeHelper.needsManualRecreate(true, true, true, false));
    }

    @Test
    public void unchangedThemeRequiresNoRecreate() {
        assertFalse(ThemeHelper.needsManualRecreate(false, false, false, false));
        assertFalse(ThemeHelper.needsManualRecreate(true, true, false, false));
        assertFalse(ThemeHelper.needsManualRecreate(true, true, true, true));
    }
}
