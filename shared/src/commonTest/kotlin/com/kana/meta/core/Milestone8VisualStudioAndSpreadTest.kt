package com.kana.meta.core

import androidx.compose.ui.graphics.Color
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderVirtualSlot
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.SpreadSliceHalf
import com.kana.meta.data.prefs.GalleryReaderOverride
import com.kana.meta.data.prefs.ReaderOverridesStore
import com.kana.meta.data.reader.PageCropMetrics
import com.kana.meta.data.reader.ReaderCropRepository
import com.kana.meta.data.reader.SmartBorderCropAnalyzer
import com.kana.meta.platform.PlatformFs
import com.kana.meta.ui.screens.reader.ReaderImageRequestFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone8VisualStudioAndSpreadTest {

    @Test
    fun colorPresetsAndAdaptiveScanRescueProduceValidFilters() {
        assertNull(ReaderVisualPolicy.buildPageColorMatrixValues(ReaderColorPreset.OFF, 0))
        for (preset in ReaderColorPreset.entries) {
            if (preset == ReaderColorPreset.OFF) continue
            val matrix = ReaderVisualPolicy.buildPageColorMatrixValues(
                preset,
                ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB
            )
            assertNotNull(matrix, "Expected non-null ColorMatrix values for preset $preset")
            assertEquals(20, matrix.size)
        }
        assertNull(ReaderVisualPolicy.buildAdaptiveScanRescueMatrixValues(blackPoint = 10, whitePoint = 248))
        val rescued = ReaderVisualPolicy.buildAdaptiveScanRescueMatrixValues(blackPoint = 48, whitePoint = 196)
        assertNotNull(rescued)
        assertEquals(20, rescued.size)
        assertTrue(rescued[0] > 1.05f)
        assertTrue(rescued[4] < -10f)
    }

    @Test
    fun brightnessSubZeroDimAndSmartPaperBackgroundResolveCorrectly() {
        assertNull(ReaderVisualPolicy.resolveWindowBrightnessOverride(0))
        assertEquals(0f, ReaderVisualPolicy.resolveSubZeroDimOverlayAlpha(0))
        assertTrue((ReaderVisualPolicy.resolveWindowBrightnessOverride(80) ?: 0f) > 0.7f)
        assertEquals(0.01f, ReaderVisualPolicy.resolveWindowBrightnessOverride(-50))
        assertEquals(0.50f, ReaderVisualPolicy.resolveSubZeroDimOverlayAlpha(-50))
        assertEquals(0.75f, ReaderVisualPolicy.resolveSubZeroDimOverlayAlpha(-95))

        assertEquals(
            Color.Black,
            ReaderVisualPolicy.resolveCanvasBackground(
                mode = ReaderBackgroundMode.PURE_BLACK,
                isAmoledTheme = false,
                themeCanvas = Color.White,
                detectedPageBgArgb = 0xFF223344.toInt()
            )
        )
        assertEquals(
            Color(0xFFF4EFE6),
            ReaderVisualPolicy.resolveCanvasBackground(
                mode = ReaderBackgroundMode.WARM_CREAM,
                isAmoledTheme = true,
                themeCanvas = Color.Black,
                detectedPageBgArgb = null
            )
        )
        assertEquals(
            Color(0xFFEEE4D0),
            ReaderVisualPolicy.resolveCanvasBackground(
                mode = ReaderBackgroundMode.SMART_ADAPTIVE,
                isAmoledTheme = false,
                themeCanvas = Color.White,
                detectedPageBgArgb = 0xFFEEE4D0.toInt()
            )
        )
    }

    @Test
    fun autoWebtoonDetectionRequiresTallCorpus() {
        val mangaPages = List(6) { idx ->
            Page(index = idx, imageUrl = "https://i.nhentai.net/g/1/${idx + 1}.jpg", width = 1200, height = 1700)
        }
        assertFalse(ReaderVisualPolicy.shouldAutoDetectWebtoon(mangaPages))

        val tallPages = List(5) { idx ->
            Page(index = idx, imageUrl = "https://i.nhentai.net/g/2/${idx + 1}.jpg", width = 800, height = 2400)
        }
        assertTrue(ReaderVisualPolicy.shouldAutoDetectWebtoon(tallPages))
        assertFalse(ReaderVisualPolicy.shouldAutoDetectWebtoon(tallPages.take(2)))
    }

    @Test
    fun doubleSpreadsAndSplitWideMaintainZeroDriftSlotMapping() {
        val pages = listOf(
            Page(0, "u0", width = 1000, height = 1400),
            Page(1, "u1", width = 1000, height = 1400),
            Page(2, "u2", width = 1000, height = 1400),
            Page(3, "u3", width = 2200, height = 1400),
            Page(4, "u4", width = 1000, height = 1400),
            Page(5, "u5", width = 1000, height = 1400)
        )

        val doubleSlots = ReaderVisualPolicy.buildVirtualSlots(
            pages = pages,
            spreadMode = ReaderSpreadMode.DOUBLE,
            isLandscapeViewport = true,
            coverAsSingle = true,
            useRtl = true,
            widePageFlags = emptySet(),
            appendContinuitySlot = true
        )
        assertEquals(5, doubleSlots.size)
        assertTrue(doubleSlots[0] is ReaderVirtualSlot.Single)
        val pair = doubleSlots[1] as ReaderVirtualSlot.DoublePair
        assertEquals(1, pair.firstPage.index)
        assertEquals(2, pair.secondPage.index)
        assertTrue(pair.rtlOrder)
        assertEquals(3, (doubleSlots[2] as ReaderVirtualSlot.Single).page.index)
        assertTrue(doubleSlots[3] is ReaderVirtualSlot.DoublePair)
        assertEquals(ReaderVirtualSlot.EndContinuity, doubleSlots[4])

        assertEquals(1, ReaderVisualPolicy.slotIndexForPageZero(doubleSlots, pageZero = 2))
        assertEquals(2, ReaderVisualPolicy.slotIndexForPageZero(doubleSlots, pageZero = 3))

        val splitSlots = ReaderVisualPolicy.buildVirtualSlots(
            pages = pages,
            spreadMode = ReaderSpreadMode.SPLIT_WIDE,
            isLandscapeViewport = false,
            coverAsSingle = true,
            useRtl = true,
            widePageFlags = emptySet(),
            appendContinuitySlot = false
        )
        assertEquals(7, splitSlots.size)
        val splitFirst = splitSlots[3] as ReaderVirtualSlot.Single
        val splitSecond = splitSlots[4] as ReaderVirtualSlot.Single
        assertEquals(3, splitFirst.page.index)
        assertEquals(SpreadSliceHalf.RIGHT_HALF, splitFirst.sliceHalf)
        assertEquals(3, splitSecond.page.index)
        assertEquals(SpreadSliceHalf.LEFT_HALF, splitSecond.sliceHalf)
        assertEquals(4, ReaderVisualPolicy.slotIndexForPageZero(splitSlots, pageZero = 3, preferredSliceHalf = SpreadSliceHalf.LEFT_HALF))
    }

    @Test
    fun detectAdjacentSeriesPartsFindsNextAndPrevVolumes() {
        val anchor = GalleryDetail(
            id = 1002,
            mediaId = 2002,
            titlePretty = "Chronicle Series Vol. 2",
            titleEnglish = "[Artist] Chronicle Series Vol. 2 (English)",
            titleJapanese = "",
            favoriteCount = 10,
            uploadDateMillis = 0L,
            pageCount = 24,
            coverUrl = "https://t.nhentai.net/galleries/2002/cover.jpg",
            thumbnailUrl = "https://t.nhentai.net/galleries/2002/thumb.jpg",
            pages = emptyList(),
            tags = TagList.fromFlatList(listOf(Tag(1, "Artist Name", 10, TagType.ARTIST))),
            language = Language.ENGLISH
        )
        val vol1 = GallerySummary(
            id = 1001,
            mediaId = 2001,
            title = "Chronicle Series Vol. 1",
            thumbnailUrl = "https://t.nhentai.net/galleries/2001/thumb.jpg",
            pageCount = 24,
            language = Language.ENGLISH
        )
        val vol3 = GallerySummary(
            id = 1003,
            mediaId = 2003,
            title = "Chronicle Series Vol. 3",
            thumbnailUrl = "https://t.nhentai.net/galleries/2003/thumb.jpg",
            pageCount = 28,
            language = Language.ENGLISH
        )
        val unrelated = GallerySummary(
            id = 9999,
            mediaId = 9999,
            title = "Completely Different Story Vol. 3",
            thumbnailUrl = "https://t.nhentai.net/galleries/9999/thumb.jpg",
            pageCount = 20,
            language = Language.ENGLISH
        )

        val adj = ReaderVisualPolicy.detectAdjacentSeriesParts(
            anchor = anchor,
            candidates = listOf(unrelated, vol3, vol1),
            preferredLanguage = Language.ENGLISH,
            offlineIds = setOf(1003)
        )
        assertEquals(1001, adj.previousPart?.id)
        assertEquals(1, adj.previousPartNumber)
        assertEquals(1003, adj.nextPart?.id)
        assertEquals(3, adj.nextPartNumber)
    }

    @Test
    fun readerOverridesStorePersistsAndClearsCleanly() {
        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_m8_overrides")
        try {
            val path = dir / ReaderOverridesStore.FILE_NAME
            val job = Job()
            val scope = CoroutineScope(Dispatchers.Unconfined + job)
            val store = ReaderOverridesStore(file = path, fs = fs, scope = scope)
            store.upsert(
                GalleryReaderOverride(
                    galleryId = 555001,
                    readingMode = ReadingMode.WEBTOON,
                    useRtl = false,
                    autoCropBorders = true,
                    spreadMode = ReaderSpreadMode.SINGLE,
                    coverSingleInSpread = false,
                    colorPreset = ReaderColorPreset.DIM_SEPIA,
                    brightnessLevel = -25,
                    contrast = 18,
                    saturation = -40,
                    warmth = 22,
                    backgroundMode = ReaderBackgroundMode.WARM_CREAM
                )
            )
            assertEquals(ReadingMode.WEBTOON, store.getForGallery(555001)?.readingMode)
            assertEquals(ReaderColorPreset.DIM_SEPIA, store.getForGallery(555001)?.colorPreset)

            val reloaded = ReaderOverridesStore(file = path, fs = fs, scope = scope)
            val restored = reloaded.getForGallery(555001)
            assertNotNull(restored)
            assertEquals(true, restored.autoCropBorders)
            assertEquals(ReaderColorPreset.DIM_SEPIA, restored.colorPreset)
            assertEquals(-25, restored.brightnessLevel)
            assertEquals(18, restored.contrast)
            assertEquals(-40, restored.saturation)
            assertEquals(22, restored.warmth)
            assertEquals(ReaderBackgroundMode.WARM_CREAM, restored.backgroundMode)

            reloaded.clearForGallery(555001)
            assertNull(reloaded.getForGallery(555001))
            job.cancel()
        } finally {
            runCatching { fs.deleteRecursively(dir) }
        }
    }

    @Test
    fun borderCropAnalysisAndRunningMedianStabilizationPreventJitter() {
        val w = 120
        val h = 160
        val rgba = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val inMargins = x < 12 || x >= 108 || y < 16 || y >= 144
                val v = if (inMargins) 252.toByte() else 28.toByte()
                rgba[idx] = v
                rgba[idx + 1] = v
                rgba[idx + 2] = v
                rgba[idx + 3] = 0xFF.toByte()
            }
        }
        val metrics = SmartBorderCropAnalyzer.analyzeRgba8888(rgba, width = w, height = h)
        assertTrue(metrics.isCropped)
        assertTrue(metrics.leftFrac in 0.06f..0.13f)
        assertTrue(metrics.rightFrac in 0.87f..0.94f)
        assertTrue(metrics.topFrac in 0.06f..0.13f)
        assertTrue(metrics.bottomFrac in 0.87f..0.94f)

        val repo = ReaderCropRepository(
            imageLoaderProvider = { error("Unused in stabilizeForPage unit test") },
            fs = PlatformFs.fileSystem
        )
        val steady = PageCropMetrics(leftFrac = 0.05f, rightFrac = 0.95f, topFrac = 0.04f, bottomFrac = 0.96f, isCropped = true)
        val outlier = PageCropMetrics(leftFrac = 0.25f, rightFrac = 0.75f, topFrac = 0.20f, bottomFrac = 0.80f, isCropped = true)
        val map = mapOf(
            0 to steady,
            1 to steady,
            2 to outlier,
            3 to steady,
            4 to steady
        )
        val stabilized = repo.stabilizeForPage(pageIndex = 2, rawByPageIndex = map)
        assertNotNull(stabilized)
        assertTrue(abs(stabilized.widthFrac - 0.90f) < 0.02f)
        assertNull(repo.stabilizeForPage(pageIndex = 99, rawByPageIndex = map))
    }

    @Test
    fun displayAdjustmentColorMatrixAndVisualOverrideDecouplingWorkCleanly() {
        assertNull(ReaderVisualPolicy.buildDisplayColorMatrix(DisplayAdjustmentParams()))
        val params = DisplayAdjustmentParams(
            colorPreset = ReaderColorPreset.WARM_PAPER,
            brightnessLevel = 45,
            contrast = 20,
            saturation = -35,
            warmth = 25,
            backgroundMode = ReaderBackgroundMode.WARM_CREAM
        )
        assertFalse(params.isDefaultVisuals)
        val roundTrip = DisplayAdjustmentParams.fromSaveableIntList(params.toSaveableIntList())
        assertEquals(params, roundTrip)
        val baseMatrix = ReaderVisualPolicy.buildDisplayColorMatrix(params)
        assertNotNull(baseMatrix)
        assertTrue(baseMatrix.values[0] > baseMatrix.values[12])
        val previewMatrix = ReaderVisualPolicy.resolvePreviewBrightnessColorMatrix(params)
        assertNotNull(previewMatrix)
        assertTrue(previewMatrix.values[4] > baseMatrix.values[4])
        val adaptiveMatrix = ReaderVisualPolicy.buildCombinedAdaptiveDisplayMatrix(
            blackPoint = 28,
            whitePoint = 220,
            params = params.copy(colorPreset = ReaderColorPreset.SCAN_RESCUE)
        )
        assertNotNull(adaptiveMatrix)

        val clamped = DisplayAdjustmentParams.fromSaveableIntList(
            listOf(ReaderColorPreset.OFF.storageKey, 0, -999, 999, -999, 999, ReaderBackgroundMode.THEME.storageKey)
        )
        assertEquals(ReaderVisualPolicy.MIN_BRIGHTNESS, clamped.brightnessLevel)
        assertEquals(ReaderVisualPolicy.MAX_CONTRAST, clamped.contrast)
        assertEquals(ReaderVisualPolicy.MIN_SATURATION, clamped.saturation)
        assertEquals(ReaderVisualPolicy.MAX_WARMTH, clamped.warmth)

        val fullOverride = GalleryReaderOverride(
            galleryId = 777001,
            readingMode = ReadingMode.WEBTOON,
            useRtl = false,
            autoCropBorders = true,
            spreadMode = ReaderSpreadMode.SINGLE,
            coverSingleInSpread = true,
            colorPreset = ReaderColorPreset.NIGHT_AMBER,
            customFilterArgb = 0x40FF0000,
            brightnessLevel = -30,
            contrast = 15,
            saturation = -20,
            warmth = 18,
            backgroundMode = ReaderBackgroundMode.PURE_BLACK
        )
        assertTrue(fullOverride.hasLayoutOverride)
        assertTrue(fullOverride.hasVisualOverride)
        val layoutOnly = fullOverride.withoutVisualOverrides()
        assertTrue(layoutOnly.hasLayoutOverride)
        assertFalse(layoutOnly.hasVisualOverride)
        assertFalse(layoutOnly.isEmpty)
        val visualOnly = fullOverride.withoutLayoutOverrides()
        assertFalse(visualOnly.hasLayoutOverride)
        assertTrue(visualOnly.hasVisualOverride)
        assertFalse(visualOnly.isEmpty)
        assertTrue(visualOnly.withoutVisualOverrides().isEmpty)

        val page = Page(index = 4, imageUrl = "https://i.nhentai.net/galleries/12345/5.webp")
        assertEquals(
            ReaderImageRequestFactory.resolveDiskCacheKey(page),
            ReaderImageRequestFactory.resolveMemoryCacheKey(12345, page)
        )
    }
}
