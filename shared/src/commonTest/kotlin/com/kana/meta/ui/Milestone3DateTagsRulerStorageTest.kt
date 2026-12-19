package com.kana.meta.ui

import com.kana.meta.core.util.CivilDate
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.ui.components.YearMonthKey
import com.kana.meta.ui.components.applyRulerRubberBand
import com.kana.meta.ui.components.buildCalendarMonthCells
import com.kana.meta.ui.components.canNavigateToNextMonth
import com.kana.meta.ui.components.canNavigateToPreviousMonth
import com.kana.meta.ui.components.civilDateToDayKey
import com.kana.meta.ui.components.computeRulerEdgeAlpha
import com.kana.meta.ui.components.computeStorageSegmentWidthsDp
import com.kana.meta.ui.components.dayKeyToCivilDate
import com.kana.meta.ui.components.formatHistoryPickerChipLabel
import com.kana.meta.ui.components.formatSignedAxisValue
import com.kana.meta.ui.components.isHistoryDateSelectable
import com.kana.meta.ui.components.sundayBasedDayOfWeek
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone3DateTagsRulerStorageTest {

    @Test
    fun calendarGridHandlesLeapYearAnd42CellLayout() {
        val feb2024 = YearMonthKey(2024, 2)
        val cells2024 = buildCalendarMonthCells(feb2024)
        assertEquals(42, cells2024.size)
        val inMonth2024 = cells2024.filter { it.inCurrentMonth }
        assertEquals(29, inMonth2024.size)
        assertEquals(0, sundayBasedDayOfWeek(cells2024.first().date))

        val feb2025 = YearMonthKey(2025, 2)
        assertEquals(28, buildCalendarMonthCells(feb2025).count { it.inCurrentMonth })

        assertEquals(YearMonthKey(2025, 1), YearMonthKey(2024, 12).plusMonths(1))
        assertEquals(YearMonthKey(2023, 12), YearMonthKey(2024, 1).plusMonths(-1))

        val leapDay = dayKeyToCivilDate(20240229)
        assertNotNull(leapDay)
        assertEquals(20240229, civilDateToDayKey(leapDay))
        assertNull(dayKeyToCivilDate(20250229))

        val todayKey = 20261219
        assertTrue(isHistoryDateSelectable(20261219, todayKey))
        assertTrue(isHistoryDateSelectable(20200101, todayKey))
        assertFalse(isHistoryDateSelectable(20261220, todayKey))
        assertTrue(canNavigateToPreviousMonth(YearMonthKey(2026, 12)))
        assertFalse(canNavigateToPreviousMonth(YearMonthKey(2000, 1)))
        assertTrue(canNavigateToNextMonth(YearMonthKey(2026, 11), YearMonthKey(2026, 12)))
        assertFalse(canNavigateToNextMonth(YearMonthKey(2026, 12), YearMonthKey(2026, 12)))

        assertEquals("Pick Date", formatHistoryPickerChipLabel(null, todayYear = 2026))
        assertEquals("Dec 19", formatHistoryPickerChipLabel(20261219, todayYear = 2026))
        assertEquals("Feb 29, 2024", formatHistoryPickerChipLabel(20240229, todayYear = 2026))
    }

    @Test
    fun rulerSliderEdgeAlphaAndRubberBandMath() {
        assertEquals(0f, computeRulerEdgeAlpha(0f))
        assertEquals(1f, computeRulerEdgeAlpha(0.5f))
        assertEquals(0f, computeRulerEdgeAlpha(1f))
        val midFade = computeRulerEdgeAlpha(0.12f)
        assertTrue(midFade > 0.4f && midFade < 0.6f)
        assertTrue(abs(midFade - computeRulerEdgeAlpha(0.88f)) < 1e-4f)

        assertEquals(0f, applyRulerRubberBand(0f, -100f, 100f))
        assertEquals(103.5f, applyRulerRubberBand(110f, -100f, 100f), 0.001f)
        assertEquals(-103.5f, applyRulerRubberBand(-110f, -100f, 100f), 0.001f)
        assertEquals("+25%", formatSignedAxisValue(25, "%"))
        assertEquals("\u221210%", formatSignedAxisValue(-10, "%"))
        assertEquals("0%", formatSignedAxisValue(0, "%"))
    }

    @Test
    fun storageMeterPreservesSliverFloorsAndTotalDiskSpaceIsPositive() {
        val widths = computeStorageSegmentWidthsDp(
            segmentBytes = listOf(1024L, 2048L, 512L, 1_000_000_000L, 9_000_000_000L),
            usableWidthDp = 300f
        )
        assertEquals(5, widths.size)
        assertTrue(widths[0] >= 6f)
        assertTrue(widths[1] >= 6f)
        assertTrue(widths[2] >= 6f)
        assertTrue(abs(widths.sum() - 300f) < 0.1f)

        val total = PlatformFs.totalDiskSpaceBytes(PlatformPaths.documentsDir)
        assertTrue(total > 0L, "Expected positive total disk space on JVM host")
    }
}
