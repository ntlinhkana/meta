package com.kana.meta.ui

import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.platform.LUCIAN_GOOEY_SKIA_ALPHA_OFFSET
import com.kana.meta.platform.LUCIAN_GOOEY_SKIA_ALPHA_SCALE
import com.kana.meta.ui.components.LucianPageSlot
import com.kana.meta.ui.components.computeGooeyBubbleOffsets
import com.kana.meta.ui.components.computeLucianPaginationSlots
import com.kana.meta.ui.components.resolveLucianPaginationMaxSlots
import com.kana.meta.ui.components.resolveLucianSlotFontSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Milestone2NavigationGooeyAndSearchTest {

    @Test
    fun paginationBreakpointAndSlotsMatchSpec() {
        assertEquals(5, resolveLucianPaginationMaxSlots(323.dp))
        assertEquals(7, resolveLucianPaginationMaxSlots(324.dp))

        val small = computeLucianPaginationSlots(currentPage = 2, totalPages = 4, maxSlots = 7)
        assertEquals(listOf(1, 2, 3, 4), small.map { (it as LucianPageSlot.Page).number })

        val start = computeLucianPaginationSlots(currentPage = 2, totalPages = 20, maxSlots = 7)
        assertEquals(7, start.size)
        assertEquals(LucianPageSlot.Page(1), start.first())
        assertTrue(start[5] is LucianPageSlot.Ellipsis)
        assertEquals(LucianPageSlot.Page(20), start.last())

        val mid = computeLucianPaginationSlots(currentPage = 10, totalPages = 20, maxSlots = 7)
        assertEquals(7, mid.size)
        assertEquals(LucianPageSlot.Page(1), mid.first())
        assertTrue(mid[1] is LucianPageSlot.Ellipsis)
        assertEquals(LucianPageSlot.Page(9), mid[2])
        assertEquals(LucianPageSlot.Page(10), mid[3])
        assertEquals(LucianPageSlot.Page(11), mid[4])
        assertTrue(mid[5] is LucianPageSlot.Ellipsis)
        assertEquals(LucianPageSlot.Page(20), mid.last())

        val end = computeLucianPaginationSlots(currentPage = 19, totalPages = 20, maxSlots = 7)
        assertEquals(7, end.size)
        assertEquals(LucianPageSlot.Page(1), end.first())
        assertTrue(end[1] is LucianPageSlot.Ellipsis)
        assertEquals(LucianPageSlot.Page(20), end.last())
    }

    @Test
    fun paginationFontScaleDampsLargeDigitCounts() {
        val base4 = resolveLucianSlotFontSize("1234", fontScale = 1f)
        val damped4 = resolveLucianSlotFontSize("1234", fontScale = 1.4f)
        assertTrue(damped4.value < base4.value)
        assertTrue(damped4.value >= 6.8f)

        val base2 = resolveLucianSlotFontSize("12", fontScale = 1f)
        val same2 = resolveLucianSlotFontSize("12", fontScale = 1.4f)
        assertEquals(base2.value, same2.value)
    }

    @Test
    fun gooeyThreeIconEquidistantGeometryAndRtlMirror() {
        val ltr = computeGooeyBubbleOffsets(
            itemCount = 3,
            availableUpPx = 500f,
            availableLeftPx = 500f,
            density = 3f,
            isRtl = false
        )
        assertEquals(3, ltr.size)
        assertEquals(listOf(-90f, -135f, -180f), ltr.map { it.angleDeg })
        assertTrue(ltr[0].labelAbove)
        assertFalse(ltr[2].labelAbove)
        assertTrue(abs(ltr[0].offsetX) < 0.01f)
        assertTrue(abs(ltr[2].offsetY) < 0.01f)

        val rtl = computeGooeyBubbleOffsets(
            itemCount = 3,
            availableUpPx = 500f,
            availableLeftPx = 500f,
            density = 3f,
            isRtl = true
        )
        assertEquals(listOf(-90f, -45f, 0f), rtl.map { it.angleDeg })
        assertTrue(rtl[0].labelAbove)
        assertFalse(rtl[2].labelAbove)
        assertTrue(rtl[2].offsetX > 0f)
    }

    @Test
    fun skiaGooeyMatrixUsesNormalizedAlphaOffset() {
        assertEquals(24f, LUCIAN_GOOEY_SKIA_ALPHA_SCALE)
        assertEquals(-11f, LUCIAN_GOOEY_SKIA_ALPHA_OFFSET)
    }

    @Test
    fun scrollViewportTrackerReportsContinuousProgressAndCommands() {
        val tracker = ScrollViewportTracker()
        assertFalse(tracker.isScrolledDown)
        assertEquals(0f, tracker.scrollProgress)

        tracker.updatePosition(
            index = 0,
            offset = 300,
            totalItems = 40,
            visibleItems = 6,
            firstItemSizePx = 600,
            averageItemSizePx = 600,
            viewportSizePx = 1800,
            itemsPerRow = 2,
            canScrollForward = true,
            isScrollInProgress = true
        )
        assertTrue(tracker.isScrolledDown)
        assertTrue(tracker.isScrollInProgress)
        assertTrue(tracker.scrollProgress > 0f && tracker.scrollProgress < 1f)

        tracker.updatePosition(
            index = 34,
            offset = 0,
            totalItems = 40,
            visibleItems = 6,
            canScrollForward = false,
            isScrollInProgress = false
        )
        assertEquals(1f, tracker.scrollProgress)
        assertFalse(tracker.isScrollInProgress)

        val cmd = tracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
        assertTrue(tracker.isPending(cmd))
        tracker.markConsumed(cmd.nonce)
        assertFalse(tracker.isPending(cmd))
    }
}
