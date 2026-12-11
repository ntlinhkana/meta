package com.maxwai.nclientv3.components.views;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.enums.SortType;
import com.maxwai.nclientv3.components.viewmodel.MainSubScreenViewModel;

import org.junit.Test;

import java.util.Collections;

public class SubScreenPaginationPolicyTest {

    @Test
    public void pageSwitcherVisibilityDependsOnPageCountAndInfiniteScroll() {
        assertFalse(PageSwitcher.shouldShow(0, false));
        assertFalse(PageSwitcher.shouldShow(1, false));
        assertTrue(PageSwitcher.shouldShow(2, false));
        assertTrue(PageSwitcher.shouldShow(42, false));

        assertFalse(PageSwitcher.shouldShow(0, true));
        assertFalse(PageSwitcher.shouldShow(1, true));
        assertFalse(PageSwitcher.shouldShow(2, true));
        assertFalse(PageSwitcher.shouldShow(42, true));
    }

    @Test
    public void inspectorComputesPageCountWithTotalPerPageFallback() {
        assertEquals(18, InspectorV3.computePageCount(18, 450, 25, 1));
        assertEquals(18, InspectorV3.computePageCount(0, 450, 25, 1));
        assertEquals(19, InspectorV3.computePageCount(-1, 451, 25, 1));
        assertEquals(1, InspectorV3.computePageCount(0, 0, 25, 1));
        assertEquals(3, InspectorV3.computePageCount(-1, -1, -1, 3));
    }

    @Test
    public void sortChangeResetsToPageOneAndInfiniteScrollAdvancesPagesCleanly() {
        MainSubScreenViewModel vm = new MainSubScreenViewModel();
        vm.setFeed(Collections.singletonList(null), SortType.RECENT_ALL_TIME, 1, 10);
        vm.appendGalleries(Collections.singletonList(null), 2, 10);
        assertEquals(2, vm.getPage());
        assertEquals(2, vm.getGalleries().size());

        vm.setFeed(Collections.singletonList(null), SortType.POPULAR_WEEKLY, 1, 7);
        assertEquals(1, vm.getPage());
        assertEquals(7, vm.getPageCount());
        assertEquals(SortType.POPULAR_WEEKLY, vm.getSortType());
        assertEquals(1, vm.getGalleries().size());
    }
}
