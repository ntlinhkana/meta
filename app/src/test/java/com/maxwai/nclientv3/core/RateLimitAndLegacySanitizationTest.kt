package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.util.FormattingUtils
import com.maxwai.nclientv3.data.network.NhentaiApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RateLimitAndLegacySanitizationTest {

    @Test
    fun parseRetryAfterSecondsHandlesValidAndInvalidHeaders() {
        assertEquals(30, NhentaiApi.parseRetryAfterSeconds("30"))
        assertEquals(120, NhentaiApi.parseRetryAfterSeconds("  120 "))
        assertNull(NhentaiApi.parseRetryAfterSeconds("0"))
        assertNull(NhentaiApi.parseRetryAfterSeconds("-5"))
        assertNull(NhentaiApi.parseRetryAfterSeconds("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull(NhentaiApi.parseRetryAfterSeconds(null))
    }

    @Test
    fun friendlyErrorMessageFormats429WithAndWithoutRetryAfter() {
        val withDelay = NhentaiApi.RateLimitException("HTTP 429", "45", 45)
        val msgWithDelay = NhentaiApi.friendlyErrorMessage(withDelay, "fallback")
        assertTrue(msgWithDelay.contains("45s"))
        assertTrue(msgWithDelay.contains("Rate limited"))

        val withoutDelay = NhentaiApi.RateLimitException("HTTP 429", null, null)
        val msgNoDelay = NhentaiApi.friendlyErrorMessage(withoutDelay, "fallback")
        assertTrue(msgNoDelay.contains("Rate limited"))
        assertTrue(msgNoDelay.contains("wait a moment"))

        val raw429 = NhentaiApi.HttpStatusException(429, "HTTP 429", "15")
        assertTrue(NhentaiApi.friendlyErrorMessage(raw429, "fallback").contains("15s"))

        val generic = IOException("Connection reset")
        assertEquals("Connection reset", NhentaiApi.friendlyErrorMessage(generic, "fallback"))
    }

    @Test
    fun legacyMultilineSearchHistorySuffixesAreStrippedCleanly() {
        assertEquals("sole female", FormattingUtils.cleanLegacySearchHistoryEntry("sole female\n142812"))
        assertEquals("full color", FormattingUtils.cleanLegacySearchHistoryEntry("full color\n★\n2"))
        assertEquals("artist:demo", FormattingUtils.cleanLegacySearchHistoryEntry("  artist:demo\r\n99\r\n"))
    }
}
