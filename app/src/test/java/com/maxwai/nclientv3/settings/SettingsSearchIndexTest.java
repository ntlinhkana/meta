package com.maxwai.nclientv3.settings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.components.views.FluentPreferenceCardDecoration;

import org.junit.Test;

import java.util.List;

public class SettingsSearchIndexTest {

    @Test
    public void emptyOrBlankQueryReturnsFullDefaultCatalog() {
        List<SettingsSearchIndex.Entry> all = SettingsSearchIndex.getDefaultEntries();
        assertTrue(all.size() >= 35);
        assertEquals(all.size(), SettingsSearchIndex.search(null).size());
        assertEquals(all.size(), SettingsSearchIndex.search("").size());
        assertEquals(all.size(), SettingsSearchIndex.search("   ").size());
    }

    @Test
    public void matchesThemeAndOledKeywordsCaseInsensitively() {
        List<SettingsSearchIndex.Entry> oledMatches = SettingsSearchIndex.search("OLED");
        assertFalse(oledMatches.isEmpty());
        assertEquals("theme_select", oledMatches.get(0).key);
        assertEquals(SettingsSearchIndex.TargetScreen.MAIN_PREFERENCE, oledMatches.get(0).target);
    }

    @Test
    public void matchesIntegratedNetworkAndColumnPreferencesCorrectly() {
        List<SettingsSearchIndex.Entry> wifiMatches = SettingsSearchIndex.search("wifi data");
        assertFalse(wifiMatches.isEmpty());
        assertEquals("wifi_usage", wifiMatches.get(0).key);
        assertEquals(SettingsSearchIndex.TargetScreen.MAIN_PREFERENCE, wifiMatches.get(0).target);

        List<SettingsSearchIndex.Entry> infiniteMatches = SettingsSearchIndex.search("home infinite");
        assertFalse(infiniteMatches.isEmpty());
        assertEquals("key_infinite_scroll", infiniteMatches.get(0).key);
        assertEquals(SettingsSearchIndex.TargetScreen.COLUMN_SCREEN, infiniteMatches.get(0).target);
    }

    @Test
    public void matchesAccountAndHubActions() {
        List<SettingsSearchIndex.Entry> loginMatches = SettingsSearchIndex.search("login");
        assertFalse(loginMatches.isEmpty());
        assertEquals(SettingsSearchIndex.TargetScreen.ACCOUNT_LOGIN, loginMatches.get(0).target);

        List<SettingsSearchIndex.Entry> sortMatches = SettingsSearchIndex.search("weekly popular");
        assertFalse(sortMatches.isEmpty());
        assertEquals("default_sort_type", sortMatches.get(0).key);

        List<SettingsSearchIndex.Entry> screenshotMatches = SettingsSearchIndex.search("screenshot");
        assertFalse(screenshotMatches.isEmpty());
        assertEquals("hide_multitasking", screenshotMatches.get(0).key);
    }

    @Test
    public void multiTokenQueryRequiresAllTokens() {
        List<SettingsSearchIndex.Entry> matches = SettingsSearchIndex.search("backup zip restore");
        assertFalse(matches.isEmpty());
        assertTrue(matches.stream().anyMatch(e -> "import".equals(e.key)));

        List<SettingsSearchIndex.Entry> none = SettingsSearchIndex.search("theme nonexistenttoken123");
        assertTrue(none.isEmpty());
    }

    @Test
    public void preferenceCardRowKindsComputeGroupedShapesCleanly() {
        boolean[] flags = new boolean[]{
            true, false,
            true, false, false, false,
            true, false, false
        };
        byte[] expected = new byte[]{
            FluentPreferenceCardDecoration.KIND_HEADER,
            FluentPreferenceCardDecoration.KIND_SINGLE,
            FluentPreferenceCardDecoration.KIND_HEADER,
            FluentPreferenceCardDecoration.KIND_TOP,
            FluentPreferenceCardDecoration.KIND_MIDDLE,
            FluentPreferenceCardDecoration.KIND_BOTTOM,
            FluentPreferenceCardDecoration.KIND_HEADER,
            FluentPreferenceCardDecoration.KIND_TOP,
            FluentPreferenceCardDecoration.KIND_BOTTOM
        };
        assertArrayEquals(expected, FluentPreferenceCardDecoration.computeRowKinds(flags));
    }
}
