package com.kana.meta.core

import coil3.request.CachePolicy
import com.kana.meta.core.model.Page
import com.kana.meta.data.cache.NoOpDiskOnlyPolicy
import com.kana.meta.ui.screens.reader.ReaderImageRequestFactory
import com.kana.meta.ui.screens.reader.TallStripTilingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LottieAndReaderPipelineTest {

    private fun resolveRawDir(): File {
        val candidates = listOf(
            File("src/main/res/raw"),
            File("app/src/main/res/raw")
        )
        return candidates.first { it.isDirectory }
    }

    @Test
    fun allBundledLottieAssetsAreValidBodymovinWithNormalizedColors() {
        val rawDir = resolveRawDir()
        val files = rawDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
        assertTrue("Expected at least 3 Lottie assets", files.size >= 3)

        val expectedNames = setOf(
            "lottie_biometric_pulse.json",
            "lottie_empty_state.json",
            "lottie_onboarding_done.json"
        )
        assertTrue(files.map { it.name }.containsAll(expectedNames))

        val colorArrayRegex = Regex("\"ty\"\\s*:\\s*\"(?:fl|st)\"[^\\}]*\"c\"\\s*:\\s*\\{\"a\"\\s*:\\s*0\\s*,\\s*\"k\"\\s*:\\s*\\[([^\\]]+)\\]")
        for (file in files) {
            val text = file.readText(Charsets.UTF_8)
            assertTrue("${file.name} missing version", text.contains("\"v\":\"5."))
            assertTrue("${file.name} missing framerate", text.contains("\"fr\":"))
            assertTrue("${file.name} missing in-point", text.contains("\"ip\":"))
            assertTrue("${file.name} missing out-point", text.contains("\"op\":"))
            assertTrue("${file.name} missing width", text.contains("\"w\":"))
            assertTrue("${file.name} missing height", text.contains("\"h\":"))
            assertTrue("${file.name} missing layers", text.contains("\"layers\":["))

            val colorMatches = colorArrayRegex.findAll(text).toList()
            assertTrue("${file.name} should have tintable fill/stroke color shapes", colorMatches.isNotEmpty())
            for (match in colorMatches) {
                val nums = match.groupValues[1].split(',').map { it.trim().toDouble() }
                assertTrue("${file.name} color must have 3 or 4 channels", nums.size in 3..4)
                for (channel in nums) {
                    assertTrue(
                        "${file.name} color channel $channel out of 0.0..1.0 range",
                        channel in 0.0..1.0
                    )
                }
            }
        }
    }

    @Test
    fun readerImageRequestFactoryKeysAreDeterministicAndBoundedBelowMaxTextureSize() {
        val p1 = Page(index = 1, imageUrl = "https://i.nhentai.net/galleries/500/1.jpg")
        val p2 = Page(index = 2, imageUrl = "https://i.nhentai.net/galleries/500/2.jpg")
        assertEquals(
            ReaderImageRequestFactory.cacheKeyFor(42, p1),
            ReaderImageRequestFactory.cacheKeyFor(42, p1)
        )
        assertNotEquals(
            ReaderImageRequestFactory.cacheKeyFor(42, p1),
            ReaderImageRequestFactory.cacheKeyFor(42, p2)
        )
        val (w, h) = ReaderImageRequestFactory.resolveBoundedSize(9999, 12000)
        assertTrue(w <= 2048)
        assertTrue(h <= 3840)
        val (minW, minH) = ReaderImageRequestFactory.resolveBoundedSize(10, 10)
        assertEquals(256, minW)
        assertEquals(256, minH)
    }

    @Test
    fun tallStripTilingPolicySlicesUltraTallWebtoonAtFullReadableWidth() {
        assertFalse(TallStripTilingPolicy.shouldTile(1200, 1700))
        assertFalse(TallStripTilingPolicy.shouldTile(800, 3840))
        assertTrue(TallStripTilingPolicy.shouldTile(800, 12000))

        assertEquals(1, TallStripTilingPolicy.computeSampleSize(800))
        assertEquals(1, TallStripTilingPolicy.computeSampleSize(2048))
        assertEquals(2, TallStripTilingPolicy.computeSampleSize(4096))

        val slices = TallStripTilingPolicy.computeTileSlices(800, 12000)
        assertEquals(6, slices.size)
        assertEquals(0, slices.first().top)
        assertEquals(12000, slices.last().bottom)
        for (i in slices.indices) {
            assertEquals(800, slices[i].width)
            assertTrue(slices[i].height in 1..TallStripTilingPolicy.TILE_HEIGHT_PX)
            if (i > 0) {
                assertEquals(slices[i - 1].bottom, slices[i].top)
            }
        }
    }

    @Test
    fun noOpDiskOnlyDecoderActivatesOnlyWhenDiskOnlyExtraAndMemoryCacheDisabled() {
        assertTrue(NoOpDiskOnlyPolicy.shouldUseNoOpDecoder(true, CachePolicy.DISABLED))
        assertFalse(NoOpDiskOnlyPolicy.shouldUseNoOpDecoder(true, CachePolicy.ENABLED))
        assertFalse(NoOpDiskOnlyPolicy.shouldUseNoOpDecoder(true, CachePolicy.READ_ONLY))
        assertFalse(NoOpDiskOnlyPolicy.shouldUseNoOpDecoder(true, CachePolicy.WRITE_ONLY))
        assertFalse(NoOpDiskOnlyPolicy.shouldUseNoOpDecoder(false, CachePolicy.DISABLED))
        assertFalse(NoOpDiskOnlyPolicy.shouldUseNoOpDecoder(false, CachePolicy.ENABLED))
    }
}
