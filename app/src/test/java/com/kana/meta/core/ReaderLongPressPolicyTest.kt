package com.kana.meta.core

import com.kana.meta.core.policy.PageImageSourceKind
import com.kana.meta.core.policy.ReaderLongPressPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReaderLongPressPolicyTest {

    @Test
    fun gestureCancellationRejectsMultiTouchSlopAndActiveTransform() {
        assertFalse(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 1,
                displacementPx = 4f,
                touchSlopPx = 18f,
                isTransformActive = false
            )
        )
        assertTrue(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 2,
                displacementPx = 0f,
                touchSlopPx = 18f,
                isTransformActive = false
            )
        )
        assertTrue(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 1,
                displacementPx = 22f,
                touchSlopPx = 18f,
                isTransformActive = false
            )
        )
        assertTrue(
            ReaderLongPressPolicy.shouldCancelLongPress(
                pointerCount = 1,
                displacementPx = 0f,
                touchSlopPx = 18f,
                isTransformActive = true
            )
        )
    }

    @Test
    fun sourcePriorityPrefersLocalFileThenDiskCacheThenOnline() {
        val local = ReaderLongPressPolicy.resolveSourcePriority(
            localFileExists = true,
            localPath = "/storage/emulated/0/NClientV3/Download/Sample/001.webp",
            inDiskCache = true,
            remoteUrl = "https://i.nhentai.net/galleries/123/1.webp"
        )
        assertEquals(PageImageSourceKind.LOCAL_FILE, local.kind)
        assertEquals("Offline file", local.badgeLabel)

        val cached = ReaderLongPressPolicy.resolveSourcePriority(
            localFileExists = false,
            localPath = null,
            inDiskCache = true,
            remoteUrl = "https://i.nhentai.net/galleries/123/1.webp"
        )
        assertEquals(PageImageSourceKind.DISK_CACHE, cached.kind)
        assertEquals("Cached / Online", cached.badgeLabel)

        val network = ReaderLongPressPolicy.resolveSourcePriority(
            localFileExists = false,
            localPath = null,
            inDiskCache = false,
            remoteUrl = "https://i.nhentai.net/galleries/123/1.webp"
        )
        assertEquals(PageImageSourceKind.ONLINE_NETWORK, network.kind)
    }

    @Test
    fun resolvesRealImageExtensionAndMimeFromMagicBytesAndPaths() {
        val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val gifMagic = "GIF89a".toByteArray()
        val webpMagic = "RIFF1234WEBP".toByteArray()
        val jpgMagic = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

        assertEquals("png" to "image/png", ReaderLongPressPolicy.resolveExtensionAndMime(null, "https://i.nhentai.net/1.jpg", pngMagic))
        assertEquals("gif" to "image/gif", ReaderLongPressPolicy.resolveExtensionAndMime(null, "https://i.nhentai.net/1.jpg", gifMagic))
        assertEquals("webp" to "image/webp", ReaderLongPressPolicy.resolveExtensionAndMime(null, "https://i.nhentai.net/1.jpg", webpMagic))
        assertEquals("jpg" to "image/jpeg", ReaderLongPressPolicy.resolveExtensionAndMime(null, "https://i.nhentai.net/1.webp", jpgMagic))

        assertEquals("webp" to "image/webp", ReaderLongPressPolicy.resolveExtensionAndMime("/dl/001.webp", null, null))
        assertEquals("png" to "image/png", ReaderLongPressPolicy.resolveExtensionAndMime(null, "https://i.nhentai.net/1.png?v=2", null))
        assertEquals("webp" to "image/webp", ReaderLongPressPolicy.resolveExtensionAndMime(null, "https://i.nhentai.net/1.jpg.webp", null))
    }

    @Test
    fun readerTopBarRemovesMoreVertAndSaveShareAndProviderCoversSharedPages() {
        val readerFile = listOf(
            File("app/src/main/java/com/kana/meta/ui/screens/reader/ReaderScreen.kt"),
            File("src/main/java/com/kana/meta/ui/screens/reader/ReaderScreen.kt")
        ).firstOrNull { it.isFile } ?: error("ReaderScreen.kt not found")
        val readerSrc = readerFile.readText()
        assertFalse("ReaderScreen must remove ic_more_vert overflow button", readerSrc.contains("ic_more_vert"))
        assertFalse("ReaderScreen must not hardcode wildcard image/* share MIME", readerSrc.contains("type = \"image/*\""))
        assertTrue("ReaderScreen must expose ReaderPageActionSheet on long-press", readerSrc.contains("ReaderPageActionSheet("))
        assertTrue("ReaderScreen must pass prepared.mimeType to ACTION_SEND", readerSrc.contains("type = prepared.mimeType"))

        val providerXml = listOf(
            File("app/src/main/res/xml/provider_paths.xml"),
            File("src/main/res/xml/provider_paths.xml")
        ).firstOrNull { it.isFile } ?: error("provider_paths.xml not found")
        val xml = providerXml.readText()
        assertTrue(
            "provider_paths.xml must explicitly declare shared_pages/ cache-path",
            Regex("<cache-path[^>]*name=\"shared_pages\"[^>]*path=\"shared_pages/\"[^>]*/>").containsMatchIn(xml)
        )
    }
}
