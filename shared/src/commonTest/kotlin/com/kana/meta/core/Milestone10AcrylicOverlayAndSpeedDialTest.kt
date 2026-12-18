package com.kana.meta.core

import androidx.compose.ui.geometry.Rect
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.ui.components.GalleryContextMenuTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone10AcrylicOverlayAndSpeedDialTest {

    @Test
    fun galleryContextMenuTargetMatchesNumericAndLocalCardsSafely() {
        val onlineTarget = GalleryContextMenuTarget(
            gallery = GallerySummary(id = 424242, title = "Sample Online", thumbnailUrl = "", pageCount = 24),
            anchorBoundsInRoot = Rect(0f, 0f, 100f, 140f)
        )
        assertTrue(onlineTarget.matchesCard(424242))
        assertFalse(onlineTarget.matchesCard(424243))
        assertFalse(onlineTarget.matchesCard(0))

        val archiveTarget = GalleryContextMenuTarget(
            gallery = GallerySummary(
                id = -17,
                title = "Sample Archive",
                thumbnailUrl = "",
                localFolderPath = "/docs/archive_a.cbz",
                pageCount = 18
            ),
            anchorBoundsInRoot = Rect(0f, 0f, 100f, 140f),
            localPath = "/docs/archive_a.cbz",
            isDownloaded = true,
            displayMode = LibraryDisplayMode.DETAILED_LIST
        )
        assertTrue(archiveTarget.matchesCard(-17, "/docs/archive_a.cbz"))
        assertFalse(archiveTarget.matchesCard(-17, "/docs/archive_b.cbz"))
        assertFalse(archiveTarget.matchesCard(-17, null))
    }

    @Test
    fun speedDialClipboardAndManualJumpParsingHandlesUrlsAndRejectsNoise() {
        assertEquals(
            177013,
            GalleryCodeJumpPolicy.extractClipboardGalleryCode("https://nhentai.net/g/177013/12/")
        )
        assertEquals(
            265918,
            GalleryCodeJumpPolicy.extractClipboardGalleryCode("#265918")
        )
        assertNull(
            GalleryCodeJumpPolicy.extractClipboardGalleryCode("hello world nothing numeric")
        )

        val parsedUrl = GalleryCodeJumpPolicy.parseJumpTarget("nhentai.net/g/331461/4")
        assertEquals(331461, parsedUrl?.galleryId)
        assertEquals(4, parsedUrl?.pageOneBased)

        val parsedDigits = GalleryCodeJumpPolicy.parseJumpTarget("512345")
        assertEquals(512345, parsedDigits?.galleryId)
        assertNull(parsedDigits?.pageOneBased)
    }
}
