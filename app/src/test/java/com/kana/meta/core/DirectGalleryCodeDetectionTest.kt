package com.kana.meta.core

import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectGalleryCodeDetectionTest {

    @Test
    fun bareFiveAndSixDigitCodesParseDirectly() {
        assertEquals(12345, GalleryCodeJumpPolicy.parseDirectGalleryCode("12345"))
        assertEquals(99999, GalleryCodeJumpPolicy.parseDirectGalleryCode("99999"))
        assertEquals(177013, GalleryCodeJumpPolicy.parseDirectGalleryCode("177013"))
        assertEquals(691551, GalleryCodeJumpPolicy.parseDirectGalleryCode("691551"))
        assertEquals(691551, GalleryCodeJumpPolicy.parseDirectGalleryCode("   691551  "))
        assertEquals(177013, GalleryCodeJumpPolicy.parseDirectGalleryCode("\t177013\n"))
        assertEquals(12345, GalleryCodeJumpPolicy.parseDirectGalleryCode("012345"))
    }

    @Test
    fun explicitHashPrefixSupportsOneThroughSevenDigits() {
        assertEquals(1, GalleryCodeJumpPolicy.parseDirectGalleryCode("#1"))
        assertEquals(42, GalleryCodeJumpPolicy.parseDirectGalleryCode("#42"))
        assertEquals(2026, GalleryCodeJumpPolicy.parseDirectGalleryCode("#2026"))
        assertEquals(177013, GalleryCodeJumpPolicy.parseDirectGalleryCode(" #177013 "))
        assertEquals(1234567, GalleryCodeJumpPolicy.parseDirectGalleryCode("#1234567"))
    }

    @Test
    fun rejectsFourDigitYearsZerosOversizedNumbersAndMixedText() {
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode(null))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode(""))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("   "))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("1"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("42"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("999"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("1234"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("2024"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("2025"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("2026"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("00000"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("000000"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("#0"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("#00000"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("1234567"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("#12345678"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("-177013"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("177013 english"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("2024 full color"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("pages:>50"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("""tag:"177013""""))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("177013a"))
    }

    @Test
    fun autoOpenOnSubmitRespectsActiveAdvancedFilters() {
        assertEquals(177013, GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("177013", hasActiveAdvancedFilters = false))
        assertEquals(42, GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("#42", hasActiveAdvancedFilters = false))
        assertNull(GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("177013", hasActiveAdvancedFilters = true))
        assertNull(GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("#42", hasActiveAdvancedFilters = true))
        assertNull(GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("2026", hasActiveAdvancedFilters = false))
        assertNull(GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("shindol", hasActiveAdvancedFilters = false))
    }
}
