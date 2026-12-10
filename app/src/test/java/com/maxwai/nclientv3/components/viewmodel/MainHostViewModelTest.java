package com.maxwai.nclientv3.components.viewmodel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.api.enums.SortType;
import com.maxwai.nclientv3.components.views.MetaBottomNavController;

import org.junit.Test;

import java.util.Collections;

/**
 * Pure-JVM tests verifying MainHostViewModel retains tab selection, scroll offsets,
 * sort selection, and request-generation cancellation across theme toggles.
 */
public class MainHostViewModelTest {

    @Test
    public void retainsTabSortAndScrollAcrossRecreation() {
        MainHostViewModel vm = new MainHostViewModel();
        assertEquals(MetaBottomNavController.Tab.HOME, vm.getActiveTab());
        assertFalse(vm.isHomeLoaded());

        vm.setActiveTab(MetaBottomNavController.Tab.SETTINGS);
        vm.setHomeFeed(Collections.emptyList(), SortType.POPULAR_WEEKLY, 2, 10);
        vm.saveHomeScroll(7, -42);

        assertEquals(MetaBottomNavController.Tab.SETTINGS, vm.getActiveTab());
        assertTrue(vm.isHomeLoaded());
        assertEquals(SortType.POPULAR_WEEKLY, vm.getHomeSortType());
        assertEquals(2, vm.getHomePage());
        assertEquals(10, vm.getHomePageCount());
        assertEquals(7, vm.getHomeScrollPosition());
        assertEquals(-42, vm.getHomeScrollOffset());
    }

    @Test
    public void requestGenerationInvalidatesInFlightCallsOnThemeToggle() {
        MainHostViewModel vm = new MainHostViewModel();
        int gen1 = vm.nextHomeRequestGeneration();
        assertEquals(gen1, vm.getHomeRequestGeneration());

        // Simulated theme toggle / view teardown invalidates pending callbacks
        vm.invalidateHomeRequests();
        assertNotEquals(gen1, vm.getHomeRequestGeneration());

        int gen2 = vm.nextHomeRequestGeneration();
        assertTrue(gen2 > gen1);
    }
}
