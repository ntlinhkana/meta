package com.kana.meta.core

import com.kana.meta.core.policy.ClipboardCopyPolicy
import com.kana.meta.core.policy.GalleryTagClassifier
import com.kana.meta.core.policy.PageImageSourceKind
import com.kana.meta.core.policy.ReaderLongPressPolicy
import com.kana.meta.core.policy.SavedImageConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipboardAndReaderLongPressTest {

    @Test
    fun clipboardCopyPolicyNormalizesCountSuffixesPlaceholdersAndMessages() {
        assertNull(ClipboardCopyPolicy.normalizeCopyText(null))
        assertNull(ClipboardCopyPolicy.normalizeCopyText("   \t "))
        assertEquals(
            "sole female",
            ClipboardCopyPolicy.normalizeCopyText("  sole female (206,097) ", stripCountSuffix = true)
        )
        assertEquals(
            "title (2024)",
            ClipboardCopyPolicy.normalizeCopyText("title (2024)", stripCountSuffix = false)
        )
        assertNull(
            ClipboardCopyPolicy.normalizeCopyText(
                GalleryTagClassifier.FALLBACK_CREATOR,
                stripCountSuffix = false,
                rejectPlaceholderCreator = true
            )
        )
        assertNull(
            ClipboardCopyPolicy.normalizeCopyText(
                "  jane doe ",
                stripCountSuffix = false,
                rejectPlaceholderCreator = true
            )
        )
        assertEquals(
            "shindol",
            ClipboardCopyPolicy.normalizeCopyText(
                "shindol",
                stripCountSuffix = false,
                rejectPlaceholderCreator = true
            )
        )

        val shortMsg = ClipboardCopyPolicy.formatCopiedMessage("sole female")
        assertEquals("Copied \"sole female\"", shortMsg)

        val longTitle = "A Very Long Doujinshi Title That Exceeds Forty Eight Characters Easily"
        val longMsg = ClipboardCopyPolicy.formatCopiedMessage(longTitle)
        assertTrue(longMsg.startsWith("Copied \""))
        assertTrue(longMsg.endsWith("…\""))
    }

    @Test
    fun readerLongPressPolicyCancelsOnlyOnMultiTouchSlopOrActiveTransform() {
        assertFalse(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 1,
                displacementPx = 4f,
                touchSlopPx = 8f,
                isTransformActive = false
            )
        )
        assertTrue(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 2,
                displacementPx = 0f,
                touchSlopPx = 8f,
                isTransformActive = false
            )
        )
        assertTrue(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 1,
                displacementPx = 9f,
                touchSlopPx = 8f,
                isTransformActive = false
            )
        )
        assertTrue(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 1,
                displacementPx = 1f,
                touchSlopPx = 8f,
                isTransformActive = true
            )
        )
    }

    @Test
    fun readerLongPressPolicyResolvesSourcePriorityAndSniffsMagicBytes() {
        val localWin = ReaderLongPressPolicy.resolveSourcePriority(
            localFileExists = true,
            localPath = "/docs/NClientV3/Download/test/001.jpg",
            inDiskCache = true,
            remoteUrl = "https://i3.nhentai.net/galleries/1/1.jpg"
        )
        assertEquals(PageImageSourceKind.LOCAL_FILE, localWin.kind)
        assertEquals("Offline file", localWin.badgeLabel)

        val diskWin = ReaderLongPressPolicy.resolveSourcePriority(
            localFileExists = false,
            localPath = null,
            inDiskCache = true,
            remoteUrl = "https://i3.nhentai.net/galleries/1/1.png"
        )
        assertEquals(PageImageSourceKind.DISK_CACHE, diskWin.kind)
        assertEquals("Cached / Online", diskWin.badgeLabel)

        val netOnly = ReaderLongPressPolicy.resolveSourcePriority(
            localFileExists = false,
            localPath = "/missing/001.jpg",
            inDiskCache = false,
            remoteUrl = "https://i3.nhentai.net/galleries/1/1.jpg"
        )
        assertEquals(PageImageSourceKind.ONLINE_NETWORK, netOnly.kind)
        assertEquals("Cached / Online", netOnly.badgeLabel)

        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val gif = "GIF89a".encodeToByteArray()
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".encodeToByteArray()

        assertEquals("jpg", ReaderLongPressPolicy.sniffImageExtension(jpg, jpg.size))
        assertEquals("png", ReaderLongPressPolicy.sniffImageExtension(png, png.size))
        assertEquals("gif", ReaderLongPressPolicy.sniffImageExtension(gif, gif.size))
        assertEquals("webp", ReaderLongPressPolicy.sniffImageExtension(webp, webp.size))

        val (extPng, mimePng) = ReaderLongPressPolicy.resolveExtensionAndMime(
            localPath = "/tmp/001.jpg",
            remoteUrl = "https://example.com/1.jpg",
            headerBytes = png,
            headerLength = png.size
        )
        assertEquals("png", extPng)
        assertEquals("image/png", mimePng)

        val (extFallback, mimeFallback) = ReaderLongPressPolicy.resolveExtensionAndMime(
            localPath = "/tmp/001.jpeg",
            remoteUrl = null,
            headerBytes = byteArrayOf(0x01, 0x02, 0x03),
            headerLength = 3
        )
        assertEquals("jpg", extFallback)
        assertEquals("image/jpeg", mimeFallback)
        assertEquals("Photos Library", SavedImageConfig.IOS_PUBLIC_DISPLAY_LABEL)
    }
}
