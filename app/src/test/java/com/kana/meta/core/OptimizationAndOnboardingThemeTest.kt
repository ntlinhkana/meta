package com.kana.meta.core

import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.DiskEntryMeta
import com.kana.meta.core.policy.GalleryPagesCodec
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.storage.LocalLibraryScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class OptimizationAndOnboardingThemeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun onboardingDefaultsIncludeThemeStepAfterPreviewDensity() {
        assertEquals(8, OnboardingDefaults.ONBOARDING_STEP_COUNT)
        assertEquals(5, OnboardingDefaults.THEME_STEP_INDEX)
        assertEquals(
            listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.AMOLED),
            OnboardingDefaults.onboardingThemeModes
        )
    }

    @Test
    fun onboardingScreenPlacesThemeStepImmediatelyAfterPreviewDensityWithZeroGradients() {
        val screenFile = resolveMainSource("ui/screens/onboarding/OnboardingScreen.kt")
        val source = screenFile.readText()
        val step4Idx = source.indexOf("4 -> StepPreviewDensity(")
        val step5Idx = source.indexOf("5 -> StepThemeMode(")
        val step6Idx = source.indexOf("6 -> StepReadingStyle(")
        assertTrue("Expected step 4 to be StepPreviewDensity", step4Idx > 0)
        assertTrue("Expected step 5 to be StepThemeMode", step5Idx > step4Idx)
        assertTrue("Expected step 6 to be StepReadingStyle", step6Idx > step5Idx)
        assertTrue("Expected setThemeMode wired on StepThemeMode", source.contains("setThemeMode(it)"))
        assertTrue("Expected Step 3 autocomplete routed via tagSearchIndex", source.contains("container.tagSearchIndex.searchTags("))
        assertFalse("OnboardingScreen must not use gradient brushes", source.contains("Gradient("))
    }

    @Test
    fun galleryPagesCodecHeaderOnlyMatchesFullDecodeAcrossAllFourFormats() {
        val pages = (0 until 300).map { idx ->
            Page(
                index = idx,
                imageUrl = "https://i1.nhentai.net/galleries/998877/${idx + 1}.webp",
                thumbUrl = "https://t1.nhentai.net/galleries/998877/${idx + 1}t.webp",
                width = 1280,
                height = 1800
            )
        }
        val v2Raw = GalleryPagesCodec.encodeV2Relative(
            coverUrl = "https://t1.nhentai.net/galleries/998877/cover.webp",
            thumbnailUrl = "https://t1.nhentai.net/galleries/998877/thumb.webp",
            pages = pages
        )
        val legacyExtRaw = "w|w|" + (1..40).joinToString(",") { "w" }
        val legacyCharRaw = "jwj20w10p"
        val favJsonRaw = GalleryPagesCodec.FAVORITE_SUMMARY_PREFIX +
            """{"id":555,"media_id":"998877","num_pages":42,"thumbnail":"galleries/998877/thumb.webp"}"""

        val samples = listOf(v2Raw, legacyExtRaw, legacyCharRaw, favJsonRaw)
        for (raw in samples) {
            val full = GalleryPagesCodec.decode(raw, 998877)
            val header = GalleryPagesCodec.decodeHeaderOnly(raw, 998877)
            assertEquals("declaredCount mismatch for ${full.format}", full.declaredCount, header.declaredCount)
            assertEquals("coverUrl mismatch for ${full.format}", full.coverUrl, header.coverUrl)
            assertEquals("thumbnailUrl mismatch for ${full.format}", full.thumbnailUrl, header.thumbnailUrl)
            assertEquals("format mismatch", full.format, header.format)
        }

        val iterations = 1500
        repeat(200) {
            GalleryPagesCodec.decode(v2Raw, 998877)
            GalleryPagesCodec.decodeHeaderOnly(v2Raw, 998877)
        }
        val tFullStart = System.nanoTime()
        var fullCountSink = 0
        repeat(iterations) {
            fullCountSink += GalleryPagesCodec.decode(v2Raw, 998877).declaredCount
        }
        val fullMs = (System.nanoTime() - tFullStart) / 1_000_000.0

        val tHeaderStart = System.nanoTime()
        var headerCountSink = 0
        repeat(iterations) {
            headerCountSink += GalleryPagesCodec.decodeHeaderOnly(v2Raw, 998877).declaredCount
        }
        val headerMs = (System.nanoTime() - tHeaderStart) / 1_000_000.0
        assertEquals(fullCountSink, headerCountSink)
        assertTrue(
            "Expected decodeHeaderOnly (${headerMs}ms) to beat full decode (${fullMs}ms)",
            headerMs < fullMs
        )
        println("BENCH_CODEC_HEADER_ONLY fullMs=${"%.2f".format(fullMs)} headerMs=${"%.2f".format(headerMs)} speedup=${"%.2f".format(fullMs / headerMs.coerceAtLeast(0.001))}x")
    }

    @Test
    fun urlUtilsFastPathNormalizationAndUnicodeUnescapeStayExact() {
        assertEquals(
            "https://t.nhentai.net/galleries/123/thumb.webp",
            UrlUtils.normalizeImageHost("https://t1.nhentai.net/galleries/123/thumb.webp")
        )
        assertEquals(
            "https://i.nhentai.net/galleries/123/1.jpg",
            UrlUtils.normalizeImageHost("https://i1.nhentai.net/galleries/123/1.jpg")
        )
        val alreadyClean = "https://t.nhentai.net/galleries/123/cover.webp"
        assertEquals(alreadyClean, UrlUtils.normalizeImageHost(alreadyClean))
        assertEquals("https://t.nhentai.net/galleries/123/1t.jpg", UrlUtils.resolveV2MediaUrl("galleries/123/1t.jpg", isFullPage = false))
        assertEquals("https://i.nhentai.net/galleries/123/1.jpg", UrlUtils.resolveV2MediaUrl("galleries/123/1.jpg", isFullPage = true))
        assertEquals("Hello World", UrlUtils.unescapeUnicode("Hello World"))
        assertEquals("A\u3042B", UrlUtils.unescapeUnicode("A\\u3042B"))
        assertEquals("bad\\u12z", UrlUtils.unescapeUnicode("bad\\u12z"))
    }

    @Test
    fun apiCachePolicyPartialHeapEvictionSelectsOldestExactCount() {
        val entries = (0 until 1000).map { i ->
            val accessed = ((i * 7919) % 1000).toLong() + 1L
            DiskEntryMeta("entry_$i.json", 1024L, accessed)
        }
        val toEvict = ApiCachePolicy.selectDiskEvictions(entries, maxBytes = 950L * 1024L)
        assertEquals(50, toEvict.size)
        val expectedOldest = entries.sortedBy { it.lastAccessedMs }.take(50).map { it.fileName }.toSet()
        assertEquals(expectedOldest, toEvict.toSet())
    }

    @Test
    fun metaApiCacheAsyncDiskWritesKeepReadYourWritesAndInvalidationFence() {
        val now = 1_000_000L
        val dir = tempFolder.newFolder("async_cache")
        val cache = MetaApiCache(
            diskDir = dir,
            ttlMs = 3600_000L,
            clockMs = { now },
            asyncDiskWrites = true
        )
        val page1 = FeedPage(
            galleries = listOf(GallerySummary(id = 101, mediaId = 202, title = "Alpha", thumbnailUrl = "https://t.nhentai.net/galleries/202/thumb.webp", language = Language.ENGLISH)),
            page = 1,
            totalPages = 5
        )
        val page2 = FeedPage(
            galleries = listOf(GallerySummary(id = 102, mediaId = 203, title = "Beta", thumbnailUrl = "https://t.nhentai.net/galleries/203/thumb.webp", language = Language.ENGLISH)),
            page = 2,
            totalPages = 5
        )

        cache.putFeed("feed:1", page1)
        cache.putFeed("feed:2", page2)
        cache.invalidateFeedKey("feed:1")
        cache.clearMemoryOnly()
        assertEquals(CacheFreshness.MISS, cache.getFeed("feed:1").freshness)
        val hitBeforeFlush = cache.getFeed("feed:2")
        assertEquals(CacheFreshness.FRESH, hitBeforeFlush.freshness)
        assertEquals(102, hitBeforeFlush.value?.galleries?.first()?.id)

        cache.flushPendingWrites()

        val coldCache = MetaApiCache(
            diskDir = dir,
            ttlMs = 3600_000L,
            clockMs = { now },
            asyncDiskWrites = false
        )
        assertEquals(CacheFreshness.MISS, coldCache.getFeed("feed:1").freshness)
        val coldHit = coldCache.getFeed("feed:2")
        assertEquals(CacheFreshness.FRESH, coldHit.freshness)
        assertEquals(102, coldHit.value?.galleries?.first()?.id)

        cache.invalidateAllFeeds()
        cache.flushPendingWrites()
        val afterInvalidation = MetaApiCache(dir, ttlMs = 3600_000L, clockMs = { now }, asyncDiskWrites = false)
        assertEquals(CacheFreshness.MISS, afterInvalidation.getFeed("feed:2").freshness)
    }

    @Test
    fun defaultPoWSolverParallelAndAsciiCarryRolloverAreExact() = runBlocking {
        assertEquals(1, DefaultPoWSolver.resolveParallelWorkerCount(1))
        assertEquals(1, DefaultPoWSolver.resolveParallelWorkerCount(2))
        assertEquals(3, DefaultPoWSolver.resolveParallelWorkerCount(4))
        assertEquals(4, DefaultPoWSolver.resolveParallelWorkerCount(8))
        assertEquals(4, DefaultPoWSolver.resolveParallelWorkerCount(16))

        val buf = ByteArray(32)
        val offset = 4
        var len = DefaultPoWSolver.writeAsciiLongAt(8L, buf, offset)
        assertEquals("8", String(buf, offset, len, Charsets.US_ASCII))
        len = DefaultPoWSolver.incrementAsciiInPlace(buf, offset, len)
        assertEquals("9", String(buf, offset, len, Charsets.US_ASCII))
        len = DefaultPoWSolver.incrementAsciiInPlace(buf, offset, len)
        assertEquals("10", String(buf, offset, len, Charsets.US_ASCII))

        len = DefaultPoWSolver.writeAsciiLongAt(999L, buf, offset)
        len = DefaultPoWSolver.incrementAsciiInPlace(buf, offset, len)
        assertEquals("1000", String(buf, offset, len, Charsets.US_ASCII))

        len = DefaultPoWSolver.writeAsciiLongAt(1999L, buf, offset)
        len = DefaultPoWSolver.incrementAsciiInPlace(buf, offset, len)
        assertEquals("2000", String(buf, offset, len, Charsets.US_ASCII))

        val solver = DefaultPoWSolver()
        val challenge = "deadbeefcafebabe0123456789abcdef"
        val t0 = System.nanoTime()
        val res14 = solver.solve(challenge, 14)
        val ms14 = (System.nanoTime() - t0) / 1_000_000.0
        assertTrue(res14 is PowSolveResult.Solved)
        val solved14 = res14 as PowSolveResult.Solved
        val digest14 = MessageDigest.getInstance("SHA-256")
            .digest((challenge + solved14.nonce).toByteArray(Charsets.UTF_8))
        assertTrue(DefaultPoWSolver.hasLeadingZeroBits(digest14, 14))

        val t1 = System.nanoTime()
        val res16 = solver.solve(challenge, 16)
        val ms16 = (System.nanoTime() - t1) / 1_000_000.0
        assertTrue(res16 is PowSolveResult.Solved)
        val solved16 = res16 as PowSolveResult.Solved
        val digest16 = MessageDigest.getInstance("SHA-256")
            .digest((challenge + solved16.nonce).toByteArray(Charsets.UTF_8))
        assertTrue(DefaultPoWSolver.hasLeadingZeroBits(digest16, 16))
        println("BENCH_POW_PARALLEL diff14Ms=${"%.2f".format(ms14)} diff16Ms=${"%.2f".format(ms16)} workers=${DefaultPoWSolver.resolveParallelWorkerCount()}")
    }

    @Test
    fun cloudflareChallengeBridgeCoalescesConcurrentCallersAndAppliesGraceWindow() = runBlocking {
        var fakeNanos = 10_000_000_000L
        val bridge = CloudflareChallengeBridge(clockNanos = { fakeNanos })
        val d1 = async(Dispatchers.Default) { bridge.awaitChallengeResolution("https://nhentai.net/a") }
        val d2 = async(Dispatchers.Default) { bridge.awaitChallengeResolution("https://nhentai.net/b") }
        val d3 = async(Dispatchers.Default) { bridge.awaitChallengeResolution("https://nhentai.net/c") }

        var waited = 0
        while (bridge.activeChallenge.value == null && waited < 50) {
            delay(10)
            waited++
        }
        assertNotNull(bridge.activeChallenge.value)
        val firstRequestId = bridge.activeChallenge.value!!.id
        delay(25)
        assertEquals(firstRequestId, bridge.activeChallenge.value?.id)

        bridge.complete(true)
        assertEquals(listOf(true, true, true), awaitAll(d1, d2, d3))

        fakeNanos += 1_000_000_000L
        assertTrue(bridge.awaitChallengeResolution("https://nhentai.net/grace"))
        assertEquals(null, bridge.activeChallenge.value)
    }

    @Test
    fun localLibraryScannerParsersAndFolderCacheHandleEdgeCasesAndInvalidation() {
        assertEquals(123456, LocalLibraryScanner.parseIdMarker(".123456"))
        assertEquals(-1, LocalLibraryScanner.parseIdMarker(".nomedia"))
        assertEquals(-1, LocalLibraryScanner.parseIdMarker(".0"))
        assertEquals(-1, LocalLibraryScanner.parseIdMarker("123456"))

        assertEquals(1, LocalLibraryScanner.parsePageNumber("001.jpg"))
        assertEquals(42, LocalLibraryScanner.parsePageNumber("42.WEBP"))
        assertEquals(99, LocalLibraryScanner.parsePageNumber("099.JPEG"))
        assertEquals(-1, LocalLibraryScanner.parsePageNumber("cover.jpg"))
        assertEquals(-1, LocalLibraryScanner.parsePageNumber("1.txt"))

        assertEquals(
            "file:///storage/emulated/0/My%20Manga/%231%20%5B25%25%5D/001.jpg",
            LocalLibraryScanner.fileUrlFromPath("/storage/emulated/0/My Manga/#1 [25%]/001.jpg")
        )
        assertEquals(
            "file:///storage/emulated/0/simple/1.webp",
            LocalLibraryScanner.fileUrlFromPath("/storage/emulated/0/simple/1.webp")
        )

        val dlRoot = tempFolder.newFolder("dl_cache_test")
        val galleryDir = File(dlRoot, "Sample Manga").apply { mkdirs() }
        File(galleryDir, ".424242").writeText("")
        File(galleryDir, "001.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(galleryDir, "002.jpg").writeBytes(byteArrayOf(4, 5, 6))

        val scanner = LocalLibraryScanner()
        val first = scanner.parseLocalFolder(galleryDir)
        assertNotNull(first)
        assertEquals(424242, first!!.id)
        assertEquals(2, first.pageFiles.size)

        val cached = scanner.parseLocalFolder(galleryDir)
        assertTrue("Expected cache hit returning identical object", first === cached)

        scanner.invalidateCache(galleryDir.absolutePath)
        val afterInvalidate = scanner.parseLocalFolder(galleryDir)
        assertNotNull(afterInvalidate)
        assertFalse("Expected fresh parse after invalidateCache", first === afterInvalidate)
    }

    @Test
    fun tagListHasAnyIdAndSettingsSearchIndexMaintainExactParity() {
        val tagList = TagList.fromFlatList(
            listOf(
                Tag(10, "english", 1000, TagType.LANGUAGE),
                Tag(20, "full color", 500, TagType.TAG),
                Tag(30, "artist_x", 50, TagType.ARTIST)
            )
        )
        assertTrue(tagList.hasAnyId(setOf(99, 20)))
        assertFalse(tagList.hasAnyId(setOf(99, 100)))
        assertFalse(tagList.hasAnyId(emptySet()))

        val amoledHits = SettingsSearchIndex.search("amoled")
        assertTrue(amoledHits.any { it.section == "Reader & Display" })
        val backupHits = SettingsSearchIndex.search("zip backup")
        assertTrue(backupHits.any { it.section == "Storage & Downloads" })
    }

    private fun resolveMainSource(relativeUnderPackage: String): File {
        val candidates = listOf(
            File("app/src/main/java/com/kana/meta/$relativeUnderPackage"),
            File("src/main/java/com/kana/meta/$relativeUnderPackage")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Unable to locate $relativeUnderPackage from ${File(".").absolutePath}")
    }
}
