package com.maxwai.nclientv3.components.viewmodel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.enums.SortType;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

public class MainSubScreenViewModelTest {

    @Test
    public void retainsFeedSortPaginationAndScrollAcrossThemeRecreation() {
        MainSubScreenViewModel vm = new MainSubScreenViewModel();
        assertFalse(vm.isLoaded());

        List<GenericGallery> page1 = Collections.singletonList(null);
        vm.setFeed(page1, SortType.POPULAR_WEEKLY, 1, 14);
        vm.saveScroll(6, -42);
        vm.setSearchContext("touhou", Collections.emptyList(), null, null);

        assertTrue(vm.isLoaded());
        assertEquals(1, vm.getGalleries().size());
        assertEquals(SortType.POPULAR_WEEKLY, vm.getSortType());
        assertEquals(1, vm.getPage());
        assertEquals(14, vm.getPageCount());
        assertEquals(6, vm.getScrollPosition());
        assertEquals(-42, vm.getScrollOffset());
        assertEquals("touhou", vm.getSearchQuery());

        vm.appendGalleries(Collections.singletonList(null), 2, 14);
        assertEquals(2, vm.getGalleries().size());
        assertEquals(2, vm.getPage());

        vm.clearFeed();
        assertFalse(vm.isLoaded());
        assertEquals(0, vm.getGalleries().size());
        assertEquals(1, vm.getPage());
    }

    @Test
    public void requestGenerationInvalidatesInFlightRequests() {
        MainSubScreenViewModel vm = new MainSubScreenViewModel();
        int gen1 = vm.nextRequestGeneration();
        assertEquals(gen1, vm.getRequestGeneration());

        vm.invalidateRequests();
        assertTrue(vm.getRequestGeneration() > gen1);

        int gen2 = vm.nextRequestGeneration();
        assertTrue(gen2 > gen1 + 1);
    }

    @Test
    public void inspectorSuppressesFailuresOnCancelOrThemeRecreation() {
        assertFalse(InspectorV3.shouldSuppressFailure(false, false, false, false));
        assertTrue(InspectorV3.shouldSuppressFailure(true, false, false, false));
        assertTrue(InspectorV3.shouldSuppressFailure(false, true, false, false));
        assertTrue(InspectorV3.shouldSuppressFailure(false, false, true, false));
        assertTrue(InspectorV3.shouldSuppressFailure(false, false, false, true));
    }
}
