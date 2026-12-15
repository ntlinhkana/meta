package com.kana.meta

import coil3.request.CachePolicy
import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TagList
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.util.MetaJson
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.cache.GalleryDetailCache
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.network.CommentsPage
import com.kana.meta.data.update.AppUpdateManager
import com.kana.meta.platform.ImageHeaderVerifier
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.ui.components.StatusFeedbackController
import com.kana.meta.ui.screens.reader.TallStripTilingPolicy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CacheAndReaderPipelineTest {

    private fun sampleDetail(id: Int, title: String): GalleryDetail = GalleryDetail(
        id = id,
        mediaId = id * 10,
        titlePretty = title,
        titleEnglish = title,
        titleJapanese = title,
        favoriteCount = 42,
        uploadDateMillis = 1700000000000L,
        pageCount = 1,
        coverUrl = "https://t3.nhentai.net/galleries/${id * 10}/cover.webp",
        thumbnailUrl = "https://t3.nhentai.net/galleries/${id * 10}/thumb.webp",
        pages = listOf(Page(0, "https://i3.nhentai.net/galleries/${id * 10}/1.webp")),
        tags = TagList(),
        language = Language.ENGLISH
    )

    @Test
    fun metaApiCachePersistsFeedAndSurvivesMemoryClear() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "test_api_cache_${PlatformTime.currentTimeMillis()}"
        try {
            val cache = MetaApiCache(diskDir = root, fs = fs)
            val feed = FeedPage(
                galleries = listOf(
                    GallerySummary(
                        id = 177013,
                        mediaId = 987654,
                        title = "Test Gallery",
                        thumbnailUrl = "https://t3.nhentai.net/galleries/987654/thumb.webp",
                        language = Language.ENGLISH,
                        pageCount = 24
                    )
                ),
                page = 1,
                totalPages = 10
            )
            val key = "feed_key_1"
            cache.putFeed(key, feed)

            val fromMemory = cache.getFeed(key)
            assertEquals(CacheFreshness.FRESH, fromMemory.freshness)
            assertNotNull(fromMemory.value)
            assertEquals(177013, fromMemory.value!!.galleries.first().id)

            cache.clearMemoryOnly()
            val fromDisk = cache.getFeed(key)
            assertNotNull(fromDisk.value)
            assertEquals("Test Gallery", fromDisk.value!!.galleries.first().title)
            assertTrue(cache.diskUsageBytes() > 0L)

            val commentsPage = CommentsPage(
                comments = listOf(
                    CommentItem(
                        id = 1,
                        galleryId = 177013,
                        posterId = 2,
                        posterUsername = "Alice",
                        posterSlug = "alice",
                        posterAvatarUrl = null,
                        isStaff = false,
                        isSuperuser = false,
                        postDateMillis = 1700000000000L,
                        body = "Nice!"
                    )
                ),
                page = 1,
                totalPages = 1,
                totalCount = 1
            )
            cache.putComments(177013, 1, commentsPage)
            cache.clearMemoryOnly()
            val comments = cache.getComments(177013, 1)
            assertNotNull(comments.value)
            assertEquals("Alice", comments.value!!.comments.first().posterUsername)

            cache.invalidateAllFeeds()
            assertNull(cache.getFeed(key).value)
            cache.flushDiskForTest()
            val remainingFeeds = fs.list(root).filter { it.name.startsWith("f_") }
            assertTrue(remainingFeeds.isEmpty())
            assertNotNull(cache.getComments(177013, 1).value)
        } finally {
            runCatching { fs.deleteRecursively(root) }
        }
    }

    @Test
    fun galleryDetailCacheStoresAndClears() {
        val cache = GalleryDetailCache(capacity = 2)
        val g1 = CachedGallerySnapshot(detail = sampleDetail(1, "One"))
        val g2 = CachedGallerySnapshot(detail = sampleDetail(2, "Two"))
        val g3 = CachedGallerySnapshot(detail = sampleDetail(3, "Three"))

        cache.put(g1)
        cache.put(g2)
        assertNotNull(cache.get(1))
        cache.put(g3)
        assertNull(cache.get(2))
        assertNotNull(cache.get(1))
        assertNotNull(cache.get(3))

        cache.clear()
        assertNull(cache.get(1))
    }

    @Test
    fun tallStripTilingPolicySlicesTallWebtoonSafely() {
        assertFalse(TallStripTilingPolicy.shouldTile(1000, 1400))
        assertTrue(TallStripTilingPolicy.shouldTile(800, 5000))
        assertEquals(2, TallStripTilingPolicy.computeSampleSize(3200, maxWidthPx = 1600))
        val slices = TallStripTilingPolicy.computeTileSlices(widthPx = 800, heightPx = 5000, maxTileHeight = 2048)
        assertEquals(3, slices.size)
        assertEquals(0, slices[0].top)
        assertEquals(2048, slices[0].bottom)
        assertEquals(2048, slices[1].top)
        assertEquals(4096, slices[1].bottom)
        assertEquals(4096, slices[2].top)
        assertEquals(5000, slices[2].bottom)
    }

    @Test
    fun imageHeaderVerifierValidatesJpegEoiAndFormats() {
        val validJpeg = ByteArray(64)
        validJpeg[0] = 0xFF.toByte()
        validJpeg[1] = 0xD8.toByte()
        validJpeg[62] = 0xFF.toByte()
        validJpeg[63] = 0xD9.toByte()
        assertTrue(ImageHeaderVerifier.verifyBytes(validJpeg, "jpg"))

        val truncatedJpeg = ByteArray(64)
        truncatedJpeg[0] = 0xFF.toByte()
        truncatedJpeg[1] = 0xD8.toByte()
        assertFalse(ImageHeaderVerifier.verifyBytes(truncatedJpeg, "jpg"))

        val validPng = ByteArray(48)
        validPng[0] = 0x89.toByte()
        validPng[1] = 0x50
        validPng[2] = 0x4E
        validPng[3] = 0x47
        assertTrue(ImageHeaderVerifier.verifyBytes(validPng, "png"))

        val validWebp = ByteArray(48)
        "RIFF".encodeToByteArray().copyInto(validWebp, 0)
        "WEBP".encodeToByteArray().copyInto(validWebp, 8)
        assertTrue(ImageHeaderVerifier.verifyBytes(validWebp, "webp"))
    }

    @Test
    fun imageHeaderVerifierVerifyFileReadsHeaderAndTailWithoutFullLoad() {
        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_hdr_verify")
        try {
            val largeJpg = ByteArray(128 * 1024)
            largeJpg[0] = 0xFF.toByte()
            largeJpg[1] = 0xD8.toByte()
            largeJpg[largeJpg.size - 6] = 0xFF.toByte()
            largeJpg[largeJpg.size - 5] = 0xD9.toByte()
            val jpgPath = dir / "valid.jpg"
            fs.write(jpgPath) { write(largeJpg) }
            assertTrue(ImageHeaderVerifier.verifyFile(fs, jpgPath, "jpg"))

            val badJpg = ByteArray(1024)
            badJpg[0] = 0xFF.toByte()
            badJpg[1] = 0xD8.toByte()
            val badJpgPath = dir / "trunc.jpg"
            fs.write(badJpgPath) { write(badJpg) }
            assertFalse(ImageHeaderVerifier.verifyFile(fs, badJpgPath, "jpeg"))

            val pngBytes = ByteArray(64)
            pngBytes[0] = 0x89.toByte()
            pngBytes[1] = 0x50
            pngBytes[2] = 0x4E
            pngBytes[3] = 0x47
            val pngPath = dir / "valid.png"
            fs.write(pngPath) { write(pngBytes) }
            assertTrue(ImageHeaderVerifier.verifyFile(fs, pngPath, "png"))

            val gifBytes = ByteArray(64)
            "GIF89a".encodeToByteArray().copyInto(gifBytes, 0)
            val gifPath = dir / "valid.gif"
            fs.write(gifPath) { write(gifBytes) }
            assertTrue(ImageHeaderVerifier.verifyFile(fs, gifPath, "gif"))

            val webpBytes = ByteArray(64)
            "RIFF".encodeToByteArray().copyInto(webpBytes, 0)
            "WEBP".encodeToByteArray().copyInto(webpBytes, 8)
            val webpPath = dir / "valid.webp"
            fs.write(webpPath) { write(webpBytes) }
            assertTrue(ImageHeaderVerifier.verifyFile(fs, webpPath, "webp"))
        } finally {
            PlatformFs.deleteRecursively(dir)
        }
    }

    @Test
    fun previewThumbDiskOnlyPreloadDisablesMemoryCacheAndSetsNoOpExtra() {
        val url = "https://t3.nhentai.net/galleries/12345/1t.webp"
        val diskOnlyReq = CoverImageRequestFactory.buildPreviewThumb(
            galleryId = 999,
            pageIndex = 0,
            rawUrl = url,
            diskOnlyPreload = true
        )
        assertNotNull(diskOnlyReq)
        assertEquals(CachePolicy.DISABLED, diskOnlyReq.memoryCachePolicy)
        assertEquals(CachePolicy.ENABLED, diskOnlyReq.diskCachePolicy)
        assertEquals(true, diskOnlyReq.extras[DISK_ONLY_PRELOAD_EXTRA])

        val uiReq = CoverImageRequestFactory.buildPreviewThumb(
            galleryId = 999,
            pageIndex = 0,
            rawUrl = url,
            diskOnlyPreload = false
        )
        assertNotNull(uiReq)
        assertEquals(CachePolicy.ENABLED, uiReq.memoryCachePolicy)
        assertNull(uiReq.extras[DISK_ONLY_PRELOAD_EXTRA])
    }

    @Test
    fun appUpdateManagerParsesIosManifestFields() {
        val raw = """
            {
              "schemaVersion": 2,
              "applicationId": "com.kana.meta",
              "minIosVersion": "16.0",
              "stable": {
                "versionName": "1.0",
                "versionCode": 100015,
                "ipaUrl": "https://github.com/ntlinhkana/meta/releases/download/ios-v1.0-15/Meta_iOS_1.0_15.ipa",
                "altStoreSourceUrl": "https://raw.githubusercontent.com/ntlinhkana/meta/ios/altstore-source.json",
                "sizeBytes": 24000000,
                "changelog": "120Hz ProMotion improvements"
              }
            }
        """.trimIndent()
        val obj = MetaJson.parseObjectOrNull(raw)
        assertNotNull(obj)
        val manifest = AppUpdateManager.parseManifest(obj)
        assertEquals("com.kana.meta", manifest.applicationId)
        assertNotNull(manifest.stable)
        assertTrue(manifest.stable!!.ipaUrl.endsWith(".ipa"))
        assertTrue(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 100012,
                deviceSdkInt = 35,
                manifest = manifest,
                candidate = manifest.stable
            )
        )
        assertEquals("Meta_iOS_1.0_15.ipa", OtaUpdatePolicy.formatIpaFileName("1.0", 100015))
    }

    @Test
    fun statusFeedbackControllerShowsAndDismisses() {
        val controller = StatusFeedbackController()
        controller.show("Saved to Photos", durationMs = 200L)
        val msg = controller.current.value
        assertNotNull(msg)
        assertEquals("Saved to Photos", msg.text)
        assertEquals(500L, msg.durationMs)
        controller.dismiss(msg.id + 99)
        assertNotNull(controller.current.value)
        controller.dismiss(msg.id)
        assertNull(controller.current.value)
    }

    @Test
    fun metaApiCacheAsyncWriteFencesInvalidationAndReadYourWrites() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "test_api_cache_fenced_${PlatformTime.currentTimeMillis()}"
        try {
            val cache = MetaApiCache(diskDir = root, fs = fs)
            val feed = FeedPage(
                galleries = listOf(
                    GallerySummary(
                        id = 265918,
                        mediaId = 123456,
                        title = "Fenced Gallery",
                        thumbnailUrl = "https://t3.nhentai.net/galleries/123456/thumb.webp",
                        language = Language.ENGLISH,
                        pageCount = 12
                    )
                ),
                page = 1,
                totalPages = 1
            )
            val detail = sampleDetail(265918, "Fenced Detail")
            cache.putFeed("k1", feed)
            cache.putDetail(detail)
            cache.clearMemoryOnly()
            assertEquals("Fenced Gallery", cache.getFeed("k1").value?.galleries?.firstOrNull()?.title)
            assertTrue(cache.diskUsageBytes() > 0L)

            cache.invalidateAllFeeds()
            cache.flushDiskForTest()
            cache.clearMemoryOnly()
            assertNull(cache.getFeed("k1").value)
            assertEquals("Fenced Detail", cache.getDetail(265918).value?.titlePretty)
        } finally {
            runCatching { fs.deleteRecursively(root) }
        }
    }
}
