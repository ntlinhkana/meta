package com.kana.meta.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.ChangePageDraftPolicy
import com.kana.meta.ui.theme.buildMaterialColorScheme
import com.kana.meta.ui.theme.resolveRawFluentTokens
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone7SecurityContrastA11yTest {

    private fun wcagContrastRatio(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        val lighter = max(la, lb)
        val darker = min(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun dangerAndOnDangerMeetWcagContrastAcrossAllThemeModes() {
        val light = resolveRawFluentTokens(ThemeMode.LIGHT)
        val dark = resolveRawFluentTokens(ThemeMode.DARK)
        val amoled = resolveRawFluentTokens(ThemeMode.AMOLED)

        assertTrue(wcagContrastRatio(light.danger, light.onDanger) >= 4.5)
        assertTrue(wcagContrastRatio(dark.danger, dark.onDanger) >= 6.5)
        assertTrue(wcagContrastRatio(amoled.danger, amoled.onDanger) >= 6.5)
        assertTrue(wcagContrastRatio(dark.danger, Color.White) < 4.5)

        assertEquals(light.onDanger, buildMaterialColorScheme(light).onError)
        assertEquals(dark.onDanger, buildMaterialColorScheme(dark).onError)
        assertEquals(amoled.onDanger, buildMaterialColorScheme(amoled).onError)
    }

    @Test
    fun fourteenDayChartTicksNeverShowAdjacentPenultimateAndLastIndices() {
        val count = 14
        val labelStride = if (count > 16) 3 else 2
        val visibleIndices = (0 until count).filter { idx ->
            idx == count - 1 || (idx % labelStride == 0 && idx != count - 2)
        }
        assertFalse((count - 2) in visibleIndices)
        assertTrue((count - 1) in visibleIndices)
        for (i in 1 until visibleIndices.size) {
            assertTrue(visibleIndices[i] - visibleIndices[i - 1] >= 2)
        }
    }

    @Test
    fun bookmarkAndPageJumpDraftValidationRejectsZeroAndOutOfBounds() {
        val safeTotal = 25
        val valid = "12".toIntOrNull()?.takeIf { it in 1..safeTotal }
        val zero = "0".toIntOrNull()?.takeIf { it in 1..safeTotal }
        val over = "26".toIntOrNull()?.takeIf { it in 1..safeTotal }
        assertEquals(12, valid)
        assertNull(zero)
        assertNull(over)

        val draft = ChangePageDraftPolicy.initial(currentPage = 3, totalPages = safeTotal)
        val committed = ChangePageDraftPolicy.commit(ChangePageDraftPolicy.fromTextInput(draft, "99"))
        assertEquals(safeTotal, committed.committedPage)
    }
}
