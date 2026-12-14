package com.kana.meta.core

import com.kana.meta.core.policy.ClipboardCopyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClipboardCopyPolicyTest {

    @Test
    fun normalizeCopyTextStripsCountsAndPreservesLegitimateParentheses() {
        assertEquals("full color", ClipboardCopyPolicy.normalizeCopyText("full color (82,512)"))
        assertEquals("shindol", ClipboardCopyPolicy.normalizeCopyText("  shindol  (142)  "))
        assertEquals("fate (series)", ClipboardCopyPolicy.normalizeCopyText("fate (series)"))
        assertEquals("fate (series)", ClipboardCopyPolicy.normalizeCopyText("fate (series) (1,200)"))
        assertEquals("Gallery (2024)", ClipboardCopyPolicy.normalizeCopyText("Gallery (2024)", stripCountSuffix = false))
    }

    @Test
    fun normalizeCopyTextRejectsBlankAndPlaceholderCreator() {
        assertNull(ClipboardCopyPolicy.normalizeCopyText(null))
        assertNull(ClipboardCopyPolicy.normalizeCopyText(""))
        assertNull(ClipboardCopyPolicy.normalizeCopyText("   \t\n "))
        assertNull(ClipboardCopyPolicy.normalizeCopyText(" (42) "))
        assertNull(ClipboardCopyPolicy.normalizeCopyText("Jane Doe", rejectPlaceholderCreator = true))
        assertNull(ClipboardCopyPolicy.normalizeCopyText("  jane doe  ", rejectPlaceholderCreator = true))
        assertEquals("Jane Doe", ClipboardCopyPolicy.normalizeCopyText("Jane Doe", rejectPlaceholderCreator = false))
        assertEquals("shindol", ClipboardCopyPolicy.normalizeCopyText("shindol", rejectPlaceholderCreator = true))
    }

    @Test
    fun formatCopiedMessageQuotesAndBoundsLongStrings() {
        assertEquals("Copied \"full color\"", ClipboardCopyPolicy.formatCopiedMessage("full color"))
        val longTitle = "A".repeat(80)
        val formatted = ClipboardCopyPolicy.formatCopiedMessage(longTitle)
        assertTrue(formatted.startsWith("Copied \""))
        assertTrue(formatted.endsWith("…\""))
        assertTrue(formatted.length <= 60)
    }

    @Test
    fun allTagAndCreatorSurfacesWireCombinedClickableLongPressCopy() {
        val requiredFiles = listOf(
            "ui/screens/gallery/GalleryDetailScreen.kt",
            "ui/screens/reader/ReaderScreen.kt",
            "ui/screens/tags/ManageTagsScreen.kt",
            "ui/screens/search/SearchScreen.kt",
            "ui/screens/search/FeedSubScreen.kt",
            "ui/screens/profile/UserProfileScreen.kt"
        )
        for (rel in requiredFiles) {
            val file = listOf(
                File("app/src/main/java/com/kana/meta/$rel"),
                File("src/main/java/com/kana/meta/$rel")
            ).firstOrNull { it.isFile } ?: error("Missing $rel")
            val src = file.readText()
            assertTrue("$rel must use combinedClickable for long-press copy", src.contains("combinedClickable("))
            assertTrue("$rel must route copy through ClipboardFeedbackHelper", src.contains("ClipboardFeedbackHelper.copyWithFeedback("))
        }
    }
}
