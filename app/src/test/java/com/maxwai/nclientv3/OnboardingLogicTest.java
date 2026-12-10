package com.maxwai.nclientv3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.utility.OnboardingDefaults;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class OnboardingLogicTest {

    @Test
    public void directionSelectorOnlyShowsForPagedMode() {
        assertTrue(OnboardingDefaults.shouldShowDirectionSelector(OnboardingDefaults.SCROLL_MODE_PAGED));
        assertFalse(OnboardingDefaults.shouldShowDirectionSelector(OnboardingDefaults.SCROLL_MODE_VERTICAL));
        assertFalse(OnboardingDefaults.shouldShowDirectionSelector(OnboardingDefaults.SCROLL_MODE_WEBTOON));
        assertTrue(OnboardingDefaults.shouldShowDirectionSelector(-5));
        assertFalse(OnboardingDefaults.shouldShowDirectionSelector(99));
    }

    @Test
    public void columnAndScrollModeClampingIsSafe() {
        assertEquals(1, OnboardingDefaults.clampColumnCount(0));
        assertEquals(2, OnboardingDefaults.clampColumnCount(2));
        assertEquals(4, OnboardingDefaults.clampColumnCount(9));
        assertEquals(0, OnboardingDefaults.clampScrollMode(-1));
        assertEquals(2, OnboardingDefaults.clampScrollMode(4));
    }

    @Test
    public void curatedStarterTagsHaveUniquePositiveIds() {
        List<OnboardingDefaults.StarterTagSpec> specs = OnboardingDefaults.getStarterTagSpecs();
        assertTrue(specs.size() >= 12);
        Set<Integer> ids = new HashSet<>();
        for (OnboardingDefaults.StarterTagSpec spec : specs) {
            assertTrue("Tag id must be positive", spec.id > 0);
            assertFalse("Tag name must be non-empty", spec.name.trim().isEmpty());
            assertTrue("Duplicate starter tag id: " + spec.id, ids.add(spec.id));
        }
    }
}
