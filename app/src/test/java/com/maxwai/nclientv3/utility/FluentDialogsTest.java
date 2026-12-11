package com.maxwai.nclientv3.utility;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FluentDialogsTest {

    @Test
    public void computeQuickJumpValuesHandlesLargeRange() {
        List<Integer> jumps = FluentDialogs.computeQuickJumpValues(1, 82);
        assertEquals(4, jumps.size());
        assertEquals(Integer.valueOf(1), jumps.get(0));
        assertEquals(Integer.valueOf(82), jumps.get(jumps.size() - 1));
        assertTrue(jumps.get(1) > 1 && jumps.get(1) < jumps.get(2));
        assertTrue(jumps.get(2) < 82);
    }

    @Test
    public void computeQuickJumpValuesHandlesSmallRange() {
        assertEquals(Arrays.asList(1, 3, 5), FluentDialogs.computeQuickJumpValues(1, 5));
        assertEquals(Arrays.asList(1, 2), FluentDialogs.computeQuickJumpValues(1, 2));
        assertEquals(Collections.singletonList(4), FluentDialogs.computeQuickJumpValues(4, 4));
        assertTrue(FluentDialogs.computeQuickJumpValues(5, 2).isEmpty());
    }
}
