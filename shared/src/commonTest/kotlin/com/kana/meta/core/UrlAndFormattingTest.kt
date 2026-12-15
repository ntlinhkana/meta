package com.kana.meta.core

import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.UrlUtils
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.Test

class UrlAndFormattingTest {

    @AfterTest
    fun resetMirror() {
        UrlUtils.configuredMirror = UrlUtils.ORIGINAL_HOST
    }

    @Test
    fun baseUrlsUseConfiguredMirror() {
        UrlUtils.configuredMirror = "nhentai.xxx"
        assertEquals("nhentai.xxx", UrlUtils.baseHost())
        assertEquals("https://nhentai.xxx/", UrlUtils.baseUrl())
        assertEquals("https://nhentai.xxx/api/v2/", UrlUtils.apiBaseUrl())
        assertEquals("i.nhentai.xxx", UrlUtils.imageHost())
        assertEquals("t.nhentai.xxx", UrlUtils.thumbHost())
    }

    @Test
    fun blankMirrorFallsBackToOriginalHost() {
        UrlUtils.configuredMirror = "   "
        assertEquals("nhentai.net", UrlUtils.baseHost())
    }

    @Test
    fun normalizeImageHostCollapsesNumberedSubdomains() {
        assertEquals(
            "https://i.nhentai.net/galleries/123/1.jpg",
            UrlUtils.normalizeImageHost("https://i3.nhentai.net/galleries/123/1.jpg")
        )
        assertEquals(
            "https://t.nhentai.net/galleries/123/cover.webp",
            UrlUtils.normalizeImageHost("https://t2.nhentai.net/galleries/123/cover.webp")
        )
    }

    @Test
    fun normalizeAvatarUrlHandlesAllFormsAndRejectsBlankPlaceholder() {
        assertNull(UrlUtils.normalizeAvatarUrl(null))
        assertNull(UrlUtils.normalizeAvatarUrl("  "))
        assertNull(UrlUtils.normalizeAvatarUrl("https://i.nhentai.net/avatars/blank.png"))
        assertEquals(
            "https://i.nhentai.net/avatars/42.png",
            UrlUtils.normalizeAvatarUrl("//i2.nhentai.net/avatars/42.png")
        )
        assertEquals(
            "https://i.nhentai.net/avatars/42.png",
            UrlUtils.normalizeAvatarUrl("/avatars/42.png")
        )
        assertEquals(
            "https://i.nhentai.net/avatars/42.png",
            UrlUtils.normalizeAvatarUrl("avatars/42.png")
        )
    }

    @Test
    fun resolveV2MediaUrlResolvesRelativeAndAbsolutePaths() {
        assertEquals(
            "https://i.nhentai.net/galleries/99/1.webp",
            UrlUtils.resolveV2MediaUrl("galleries/99/1.webp", isFullPage = true)
        )
        assertEquals(
            "https://t.nhentai.net/galleries/99/cover.webp.webp",
            UrlUtils.resolveV2MediaUrl("/galleries/99/cover.webp.webp", isFullPage = false)
        )
        assertEquals(
            "https://i.nhentai.net/galleries/99/2.png",
            UrlUtils.resolveV2MediaUrl("https://i4.nhentai.net/galleries/99/2.png", isFullPage = true)
        )
        assertEquals("", UrlUtils.resolveV2MediaUrl("  ", isFullPage = true))
    }

    @Test
    fun formatRelativeDateCoversAllBuckets() {
        val now = 1_700_000_000_000L
        assertEquals("", FormattingUtils.formatRelativeDate(0L, now))
        assertEquals("Just now", FormattingUtils.formatRelativeDate(now - 20_000L, now))
        assertEquals("5m ago", FormattingUtils.formatRelativeDate(now - 5 * 60_000L, now))
        assertEquals("3h ago", FormattingUtils.formatRelativeDate(now - 3 * 3_600_000L, now))
        assertEquals("4d ago", FormattingUtils.formatRelativeDate(now - 4 * 86_400_000L, now))
        assertEquals("2mo ago", FormattingUtils.formatRelativeDate(now - 65 * 86_400_000L, now))
    }

    @Test
    fun formatByteSizeFormatsUnitsCleanly() {
        assertEquals("512 B", FormattingUtils.formatByteSize(512L))
        assertEquals("2.0 KB", FormattingUtils.formatByteSize(2048L))
        assertEquals("1.5 MB", FormattingUtils.formatByteSize((1.5 * 1024 * 1024).toLong()))
        assertEquals("1.00 GB", FormattingUtils.formatByteSize(1024L * 1024L * 1024L))
    }

    @Test
    fun cleanLegacySearchHistoryEntryStripsTrailingNewlines() {
        assertEquals("full color", FormattingUtils.cleanLegacySearchHistoryEntry("full color\n"))
        assertEquals("artist:demo", FormattingUtils.cleanLegacySearchHistoryEntry("  artist:demo\r\nsecond"))
        assertEquals("", FormattingUtils.cleanLegacySearchHistoryEntry("   "))
    }

    @Test
    fun unescapeUnicodeFastPathAndMirrorNormalizationWorkWithoutRegex() {
        assertEquals("Plain Title", UrlUtils.unescapeUnicode("Plain Title"))
        assertEquals("Hello\n\tA", UrlUtils.unescapeUnicode("Hello\\n\\t\\u0041"))
        UrlUtils.configuredMirror = "nhentai.xxx"
        assertEquals(
            "https://i.nhentai.xxx/galleries/42/1.webp",
            UrlUtils.normalizeImageHost("https://i4.nhentai.net/galleries/42/1.webp")
        )
        assertEquals(
            "https://t.nhentai.xxx/galleries/42/cover.webp",
            UrlUtils.normalizeImageHost("https://t3.nhentai.xxx/galleries/42/cover.webp")
        )
    }
}
