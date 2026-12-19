package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page

val LocalPageColorFilter = compositionLocalOf<ColorFilter?> { null }
val LocalAdaptiveScanRescueEnabled = compositionLocalOf { false }
val LocalDisplayAdjustmentParams = compositionLocalOf { DisplayAdjustmentParams() }

enum class ReaderColorPreset(val storageKey: Int, val displayLabel: String, val subtitle: String) {
    OFF(0, "Off", "Original artwork colors"),
    SCAN_RESCUE(1, "Scan Rescue", "Crisp white paper & deep black ink for faded scans"),
    WARM_PAPER(2, "Warm Paper", "Soft 5400K paper warmth"),
    NIGHT_AMBER(3, "Night Amber", "Deep 3200K evening blue-light cut"),
    DIM_SEPIA(4, "Dim Sepia", "Low-glare vintage manga stock"),
    GRAYSCALE(5, "Grayscale", "Pure monochrome ink"),
    INVERT(6, "Invert", "Dark-page negative inversion"),
    CUSTOM(7, "Custom Tint", "Fine-tune custom RGB tint & strength");

    companion object {
        fun fromStorageKey(key: Int): ReaderColorPreset =
            entries.firstOrNull { it.storageKey == key } ?: OFF
    }
}

enum class ReaderBackgroundMode(val storageKey: Int, val displayLabel: String) {
    THEME(0, "Theme"),
    SMART_ADAPTIVE(1, "Smart Paper"),
    PURE_BLACK(2, "OLED Black"),
    WARM_CREAM(3, "Warm Cream");

    companion object {
        fun fromStorageKey(key: Int): ReaderBackgroundMode =
            entries.firstOrNull { it.storageKey == key } ?: THEME
    }
}

@Immutable
data class DisplayAdjustmentParams(
    val colorPreset: ReaderColorPreset = ReaderColorPreset.OFF,
    val customFilterArgb: Int = ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB,
    val brightnessLevel: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val warmth: Int = 0,
    val backgroundMode: ReaderBackgroundMode = ReaderBackgroundMode.THEME
) {
    val isDefaultVisuals: Boolean
        get() = colorPreset == ReaderColorPreset.OFF &&
            brightnessLevel == 0 &&
            contrast == 0 &&
            saturation == 0 &&
            warmth == 0 &&
            backgroundMode == ReaderBackgroundMode.THEME

    fun toSaveableIntList(): List<Int> = arrayListOf(
        colorPreset.storageKey,
        customFilterArgb,
        brightnessLevel,
        contrast,
        saturation,
        warmth,
        backgroundMode.storageKey
    )

    companion object {
        fun fromSaveableIntList(raw: List<Int>): DisplayAdjustmentParams {
            if (raw.size < 7) return DisplayAdjustmentParams()
            return DisplayAdjustmentParams(
                colorPreset = ReaderColorPreset.fromStorageKey(raw[0]),
                customFilterArgb = raw[1],
                brightnessLevel = raw[2].coerceIn(
                    ReaderVisualPolicy.MIN_BRIGHTNESS,
                    ReaderVisualPolicy.MAX_BRIGHTNESS
                ),
                contrast = raw[3].coerceIn(
                    ReaderVisualPolicy.MIN_CONTRAST,
                    ReaderVisualPolicy.MAX_CONTRAST
                ),
                saturation = raw[4].coerceIn(
                    ReaderVisualPolicy.MIN_SATURATION,
                    ReaderVisualPolicy.MAX_SATURATION
                ),
                warmth = raw[5].coerceIn(
                    ReaderVisualPolicy.MIN_WARMTH,
                    ReaderVisualPolicy.MAX_WARMTH
                ),
                backgroundMode = ReaderBackgroundMode.fromStorageKey(raw[6])
            )
        }
    }
}

enum class ReaderSpreadMode(val storageKey: Int, val displayLabel: String) {
    SINGLE(0, "Single Page"),
    DOUBLE(1, "Double Spread"),
    AUTOMATIC(2, "Auto Landscape"),
    SPLIT_WIDE(3, "Split Wide");

    companion object {
        fun fromStorageKey(key: Int): ReaderSpreadMode =
            entries.firstOrNull { it.storageKey == key } ?: SINGLE
    }
}

enum class SpreadSliceHalf {
    LEFT_HALF,
    RIGHT_HALF
}

@Immutable
sealed interface ReaderVirtualSlot {
    val primaryPageZero: Int

    @Immutable
    data class Single(
        val page: Page,
        val sliceHalf: SpreadSliceHalf? = null
    ) : ReaderVirtualSlot {
        override val primaryPageZero: Int
            get() = page.index
    }

    @Immutable
    data class DoublePair(
        val firstPage: Page,
        val secondPage: Page,
        val rtlOrder: Boolean
    ) : ReaderVirtualSlot {
        override val primaryPageZero: Int
            get() = firstPage.index
    }

    @Immutable
    data object EndContinuity : ReaderVirtualSlot {
        override val primaryPageZero: Int
            get() = -1
    }
}

object ReaderVisualPolicy {
    const val DEFAULT_CUSTOM_FILTER_ARGB: Int = 0x26FFB74D
    const val MIN_BRIGHTNESS: Int = -75
    const val MAX_BRIGHTNESS: Int = 100
    const val MIN_CONTRAST: Int = -40
    const val MAX_CONTRAST: Int = 60
    const val MIN_SATURATION: Int = -100
    const val MAX_SATURATION: Int = 60
    const val MIN_WARMTH: Int = -50
    const val MAX_WARMTH: Int = 50

    private fun concatenateColorMatrices(first: ColorMatrix, second: ColorMatrix): ColorMatrix {
        val result = ColorMatrix(second.values.copyOf())
        result.timesAssign(first)
        return result
    }

    fun buildPresetColorMatrix(preset: ReaderColorPreset, customArgb: Int): ColorMatrix? {
        val values = buildPageColorMatrixValues(preset, customArgb) ?: return null
        return ColorMatrix(values)
    }

    fun buildPageColorMatrixValues(preset: ReaderColorPreset, customArgb: Int): FloatArray? {
        return when (preset) {
            ReaderColorPreset.OFF -> null
            ReaderColorPreset.SCAN_RESCUE -> {
                val blackPoint = 30f
                val whitePoint = 231f
                val scale = 255f / (whitePoint - blackPoint)
                val offset = -blackPoint * scale
                floatArrayOf(
                    scale, 0f, 0f, 0f, offset,
                    0f, scale, 0f, 0f, offset,
                    0f, 0f, scale, 0f, offset,
                    0f, 0f, 0f, 1f, 0f
                )
            }
            ReaderColorPreset.WARM_PAPER -> floatArrayOf(
                1.00f, 0f, 0f, 0f, 0f,
                0f, 0.955f, 0f, 0f, 0f,
                0f, 0f, 0.865f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
            ReaderColorPreset.NIGHT_AMBER -> floatArrayOf(
                0.96f, 0f, 0f, 0f, 0f,
                0f, 0.80f, 0f, 0f, 0f,
                0f, 0f, 0.56f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
            ReaderColorPreset.DIM_SEPIA -> floatArrayOf(
                0.358f, 0.704f, 0.136f, 0f, -8f,
                0.299f, 0.587f, 0.114f, 0f, -10f,
                0.239f, 0.469f, 0.091f, 0f, -14f,
                0f, 0f, 0f, 1f, 0f
            )
            ReaderColorPreset.GRAYSCALE -> floatArrayOf(
                0.2126f, 0.7152f, 0.0722f, 0f, 0f,
                0.2126f, 0.7152f, 0.0722f, 0f, 0f,
                0.2126f, 0.7152f, 0.0722f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
            ReaderColorPreset.INVERT -> floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
            ReaderColorPreset.CUSTOM -> {
                val a = ((customArgb ushr 24) and 0xFF) / 255f
                if (a <= 0.01f) return null
                val r = ((customArgb ushr 16) and 0xFF).toFloat()
                val g = ((customArgb ushr 8) and 0xFF).toFloat()
                val b = (customArgb and 0xFF).toFloat()
                val keep = (1f - a * 0.65f).coerceIn(0.35f, 1f)
                val boost = a * 0.65f
                floatArrayOf(
                    keep, 0f, 0f, 0f, r * boost,
                    0f, keep, 0f, 0f, g * boost,
                    0f, 0f, keep, 0f, b * boost,
                    0f, 0f, 0f, 1f, 0f
                )
            }
        }
    }

    fun buildPageColorFilter(preset: ReaderColorPreset, customArgb: Int): ColorFilter? =
        buildPresetColorMatrix(preset, customArgb)?.let { ColorFilter.colorMatrix(it) }

    fun buildToneColorMatrix(contrast: Int, saturation: Int, warmth: Int): ColorMatrix? {
        val c = contrast.coerceIn(MIN_CONTRAST, MAX_CONTRAST)
        val s = saturation.coerceIn(MIN_SATURATION, MAX_SATURATION)
        val w = warmth.coerceIn(MIN_WARMTH, MAX_WARMTH)
        if (c == 0 && s == 0 && w == 0) return null

        var combined: ColorMatrix? = null
        if (c != 0) {
            val factor = 1f + (c / 100f)
            val offset = 127.5f * (1f - factor)
            combined = ColorMatrix(
                floatArrayOf(
                    factor, 0f, 0f, 0f, offset,
                    0f, factor, 0f, 0f, offset,
                    0f, 0f, factor, 0f, offset,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        if (s != 0) {
            val sFactor = (1f + s / 100f).coerceIn(0f, 1.60f)
            val saturationMatrix = ColorMatrix().apply { setToSaturation(sFactor) }
            combined = combined?.let { concatenateColorMatrices(it, saturationMatrix) } ?: saturationMatrix
        }
        if (w != 0) {
            val t = w / 50f
            val rScale: Float
            val gScale: Float
            val bScale: Float
            if (t > 0f) {
                rScale = 1f + 0.14f * t
                gScale = 1f + 0.03f * t
                bScale = 1f - 0.24f * t
            } else {
                rScale = 1f + 0.16f * t
                gScale = 1f + 0.02f * t
                bScale = 1f - 0.14f * t
            }
            val warmthMatrix = ColorMatrix(
                floatArrayOf(
                    rScale, 0f, 0f, 0f, 0f,
                    0f, gScale, 0f, 0f, 0f,
                    0f, 0f, bScale, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            combined = combined?.let { concatenateColorMatrices(it, warmthMatrix) } ?: warmthMatrix
        }
        return combined
    }

    fun buildDisplayColorMatrix(params: DisplayAdjustmentParams): ColorMatrix? {
        val preset = buildPresetColorMatrix(params.colorPreset, params.customFilterArgb)
        val tone = buildToneColorMatrix(params.contrast, params.saturation, params.warmth)
        return when {
            preset != null && tone != null -> concatenateColorMatrices(preset, tone)
            preset != null -> preset
            else -> tone
        }
    }

    fun buildDisplayColorFilter(params: DisplayAdjustmentParams): ColorFilter? =
        buildDisplayColorMatrix(params)?.let { ColorFilter.colorMatrix(it) }

    fun buildAdaptiveScanRescueMatrix(blackPoint: Int, whitePoint: Int): ColorMatrix? {
        val values = buildAdaptiveScanRescueMatrixValues(blackPoint, whitePoint) ?: return null
        return ColorMatrix(values)
    }

    fun buildAdaptiveScanRescueMatrixValues(blackPoint: Int, whitePoint: Int): FloatArray? {
        val bp = blackPoint.coerceIn(0, 255)
        val wp = whitePoint.coerceIn(bp, 255)
        val span = wp - bp
        if (span < 28) return null
        if (bp <= 14 && wp >= 242) return null

        val effectiveBlack: Float
        val effectiveWhite: Float
        if (wp < 120) {
            effectiveBlack = (bp * 0.85f).coerceIn(0f, 24f)
            effectiveWhite = maxOf(wp.toFloat(), 185f)
        } else {
            effectiveBlack = (bp * 0.85f).coerceIn(0f, 68f)
            effectiveWhite = (wp.toFloat() - (255f - wp.toFloat()) * 0.08f).coerceIn(effectiveBlack + 28f, 255f)
        }
        val denom = (effectiveWhite - effectiveBlack).coerceAtLeast(80f)
        val scale = (255f / denom).coerceIn(1.0f, 1.85f)
        if (scale <= 1.03f && effectiveBlack <= 4f) return null
        val offset = -effectiveBlack * scale
        return floatArrayOf(
            scale, 0f, 0f, 0f, offset,
            0f, scale, 0f, 0f, offset,
            0f, 0f, scale, 0f, offset,
            0f, 0f, 0f, 1f, 0f
        )
    }

    fun buildAdaptiveScanRescueFilter(blackPoint: Int, whitePoint: Int): ColorFilter? =
        buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)?.let { ColorFilter.colorMatrix(it) }

    fun buildCombinedAdaptiveDisplayMatrix(
        blackPoint: Int,
        whitePoint: Int,
        params: DisplayAdjustmentParams
    ): ColorMatrix? {
        val adaptive = buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)
        val tone = buildToneColorMatrix(params.contrast, params.saturation, params.warmth)
        if (adaptive != null) {
            return if (tone != null) concatenateColorMatrices(adaptive, tone) else adaptive
        }
        if (params.colorPreset == ReaderColorPreset.SCAN_RESCUE) {
            return tone
        }
        return buildDisplayColorMatrix(params)
    }

    fun buildCombinedAdaptiveDisplayFilter(
        blackPoint: Int,
        whitePoint: Int,
        params: DisplayAdjustmentParams
    ): ColorFilter? =
        buildCombinedAdaptiveDisplayMatrix(blackPoint, whitePoint, params)?.let { ColorFilter.colorMatrix(it) }

    fun resolvePreviewBrightnessColorMatrix(params: DisplayAdjustmentParams): ColorMatrix? {
        val base = buildDisplayColorMatrix(params)
        if (params.brightnessLevel > 0) {
            val f = params.brightnessLevel.coerceIn(0, MAX_BRIGHTNESS) / 100f
            val gain = 1f + f * 0.28f
            val lift = f * 14f
            val brightnessMatrix = ColorMatrix(
                floatArrayOf(
                    gain, 0f, 0f, 0f, lift,
                    0f, gain, 0f, 0f, lift,
                    0f, 0f, gain, 0f, lift,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            return base?.let { concatenateColorMatrices(it, brightnessMatrix) } ?: brightnessMatrix
        }
        return base
    }

    fun resolvePreviewBrightnessColorFilter(params: DisplayAdjustmentParams): ColorFilter? =
        resolvePreviewBrightnessColorMatrix(params)?.let { ColorFilter.colorMatrix(it) }

    fun resolveWindowBrightnessOverride(level: Int): Float? {
        val clamped = level.coerceIn(-75, 100)
        return when {
            clamped == 0 -> null
            clamped > 0 -> (0.04f + (clamped / 100f) * 0.96f).coerceIn(0.04f, 1.0f)
            else -> 0.01f
        }
    }

    fun resolveSubZeroDimOverlayAlpha(level: Int): Float {
        val clamped = level.coerceIn(-75, 100)
        return if (clamped >= 0) 0f else (-clamped / 100f).coerceIn(0f, 0.78f)
    }

    fun resolveCanvasBackground(
        mode: ReaderBackgroundMode,
        isAmoledTheme: Boolean,
        themeCanvas: Color,
        detectedPageBgArgb: Int?
    ): Color {
        return when (mode) {
            ReaderBackgroundMode.THEME -> if (isAmoledTheme) Color.Black else themeCanvas
            ReaderBackgroundMode.PURE_BLACK -> Color.Black
            ReaderBackgroundMode.WARM_CREAM -> Color(0xFFF4EFE6)
            ReaderBackgroundMode.SMART_ADAPTIVE -> {
                if (detectedPageBgArgb != null) Color(detectedPageBgArgb) else if (isAmoledTheme) Color.Black else themeCanvas
            }
        }
    }

    fun shouldAutoDetectWebtoon(pages: List<Page>): Boolean {
        if (pages.size < 3) return false
        var knownCount = 0
        var ratioSum = 0f
        var tallCount = 0
        val sampleLimit = minOf(pages.size, 16)
        for (i in 0 until sampleLimit) {
            val p = pages[i]
            if (p.width > 0 && p.height > 0) {
                val hOverW = p.height.toFloat() / p.width.toFloat()
                knownCount++
                ratioSum += hOverW
                if (hOverW >= 2.35f) tallCount++
            }
        }
        if (knownCount < 3) return false
        val meanHOverW = ratioSum / knownCount.toFloat()
        return meanHOverW >= 2.60f || tallCount * 2 >= knownCount
    }

    fun buildVirtualSlots(
        pages: List<Page>,
        spreadMode: ReaderSpreadMode,
        isLandscapeViewport: Boolean,
        coverAsSingle: Boolean,
        useRtl: Boolean,
        widePageFlags: Set<Int>,
        appendContinuitySlot: Boolean
    ): List<ReaderVirtualSlot> {
        if (pages.isEmpty()) return emptyList()
        val effectiveMode = when (spreadMode) {
            ReaderSpreadMode.AUTOMATIC -> if (isLandscapeViewport) ReaderSpreadMode.DOUBLE else ReaderSpreadMode.SINGLE
            else -> spreadMode
        }
        val out = ArrayList<ReaderVirtualSlot>(pages.size + 4)
        when (effectiveMode) {
            ReaderSpreadMode.SINGLE -> {
                for (p in pages) {
                    out.add(ReaderVirtualSlot.Single(p))
                }
            }
            ReaderSpreadMode.SPLIT_WIDE -> {
                val firstHalf = if (useRtl) SpreadSliceHalf.RIGHT_HALF else SpreadSliceHalf.LEFT_HALF
                val secondHalf = if (useRtl) SpreadSliceHalf.LEFT_HALF else SpreadSliceHalf.RIGHT_HALF
                for (p in pages) {
                    val isWide = (p.width > 0 && p.height > 0 && p.width * 100 >= p.height * 118) ||
                        (p.index in widePageFlags)
                    if (isWide) {
                        out.add(ReaderVirtualSlot.Single(p, firstHalf))
                        out.add(ReaderVirtualSlot.Single(p, secondHalf))
                    } else {
                        out.add(ReaderVirtualSlot.Single(p))
                    }
                }
            }
            ReaderSpreadMode.DOUBLE, ReaderSpreadMode.AUTOMATIC -> {
                var i = 0
                while (i < pages.size) {
                    val cur = pages[i]
                    val curIsWide = (cur.width > 0 && cur.height > 0 && cur.width * 100 >= cur.height * 115) ||
                        (cur.index in widePageFlags)
                    if ((i == 0 && coverAsSingle) || curIsWide || i + 1 >= pages.size) {
                        out.add(ReaderVirtualSlot.Single(cur))
                        i++
                    } else {
                        val next = pages[i + 1]
                        val nextIsWide = (next.width > 0 && next.height > 0 && next.width * 100 >= next.height * 115) ||
                            (next.index in widePageFlags)
                        if (nextIsWide) {
                            out.add(ReaderVirtualSlot.Single(cur))
                            i++
                        } else {
                            out.add(ReaderVirtualSlot.DoublePair(cur, next, rtlOrder = useRtl))
                            i += 2
                        }
                    }
                }
            }
        }
        if (appendContinuitySlot) {
            out.add(ReaderVirtualSlot.EndContinuity)
        }
        return out
    }

    fun slotIndexForPageZero(
        slots: List<ReaderVirtualSlot>,
        pageZero: Int,
        preferredSliceHalf: SpreadSliceHalf? = null
    ): Int {
        if (slots.isEmpty()) return 0
        var fallbackIdx = -1
        for (idx in slots.indices) {
            when (val slot = slots[idx]) {
                is ReaderVirtualSlot.Single -> if (slot.page.index == pageZero) {
                    if (preferredSliceHalf == null || slot.sliceHalf == preferredSliceHalf) {
                        return idx
                    }
                    if (fallbackIdx < 0) fallbackIdx = idx
                }
                is ReaderVirtualSlot.DoublePair -> {
                    if (slot.firstPage.index == pageZero || slot.secondPage.index == pageZero) return idx
                }
                ReaderVirtualSlot.EndContinuity -> Unit
            }
        }
        if (fallbackIdx >= 0) return fallbackIdx
        val lastContentIdx = slots.indexOfLast { it !is ReaderVirtualSlot.EndContinuity }
        return lastContentIdx.coerceAtLeast(0)
    }

    data class AdjacentSeriesParts(
        val previousPart: GallerySummary? = null,
        val previousPartNumber: Int? = null,
        val nextPart: GallerySummary? = null,
        val nextPartNumber: Int? = null
    )

    fun detectAdjacentSeriesParts(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        preferredLanguage: Language = Language.ALL,
        offlineIds: Set<Int> = emptySet()
    ): AdjacentSeriesParts {
        if (candidates.isEmpty()) return AdjacentSeriesParts()
        val anchorPart = SeriesStemPolicy.extractBestPartNumber(
            titleJapanese = anchor.titleJapanese,
            titlePretty = anchor.titlePretty,
            titleEnglish = anchor.titleEnglish
        )
        val anchorLang = anchor.language.takeIf { it != Language.UNKNOWN && it != Language.ALL }
        val userLang = preferredLanguage.takeIf { it != Language.UNKNOWN && it != Language.ALL }

        class Pick(val summary: GallerySummary, val part: Int, val confidence: Double)

        fun editionRank(p: Pick): Int {
            var score = 0
            if (anchorLang != null && p.summary.language == anchorLang) score += 8
            if (userLang != null && p.summary.language == userLang) score += 4
            if (p.summary.isLocal || p.summary.id in offlineIds) score += 2
            return score
        }

        fun isBetter(cand: Pick, cur: Pick): Boolean {
            val r = editionRank(cand) - editionRank(cur)
            if (r != 0) return r > 0
            val c = cand.confidence.compareTo(cur.confidence)
            if (c != 0) return c > 0
            return cand.summary.id > cur.summary.id
        }

        val bestByPart = HashMap<Int, Pick>(8)
        for (cand in candidates) {
            if (anchor.id > 0 && cand.id == anchor.id) continue
            if (!anchor.localFolderPath.isNullOrBlank() && cand.localFolderPath == anchor.localFolderPath) continue
            val match = SeriesStemPolicy.matchSeriesSibling(anchor, cand)
            if (!match.isSeries) continue
            val candPart = match.candidatePart ?: continue
            if (anchorPart != null && candPart == anchorPart) continue
            val pick = Pick(cand, candPart, match.confidence)
            val prev = bestByPart[candPart]
            if (prev == null || isBetter(pick, prev)) {
                bestByPart[candPart] = pick
            }
        }
        if (bestByPart.isEmpty()) return AdjacentSeriesParts()

        var bestPrev: Pick? = null
        var bestNext: Pick? = null
        val effectiveAnchorPart = anchorPart ?: 1
        for ((part, pick) in bestByPart) {
            if (anchorPart != null && part < anchorPart) {
                if (bestPrev == null || part > bestPrev.part) {
                    bestPrev = pick
                }
            } else if (part > effectiveAnchorPart) {
                if (bestNext == null || part < bestNext.part) {
                    bestNext = pick
                }
            }
        }
        return AdjacentSeriesParts(
            previousPart = bestPrev?.summary,
            previousPartNumber = bestPrev?.part,
            nextPart = bestNext?.summary,
            nextPartNumber = bestNext?.part
        )
    }

    fun detectNextPartCandidate(
        currentGalleryId: Int,
        currentTitle: String,
        candidates: List<GallerySummary>
    ): GallerySummary? {
        if (candidates.isEmpty()) return null
        val curParsed = SeriesStemPolicy.extractSeriesStemAndPart(currentTitle)
        val curPart = curParsed.partNumber ?: return null
        if (curParsed.seriesStem.length < 3) return null
        val targetNext = curPart + 1
        var exactNext: GallerySummary? = null
        var closestHigher: Pair<Int, GallerySummary>? = null
        for (cand in candidates) {
            if (cand.id == currentGalleryId) continue
            val parsed = SeriesStemPolicy.extractSeriesStemAndPart(
                cand.titlePretty.ifBlank { cand.titleEnglish.ifBlank { cand.title } }
            )
            val candPart = parsed.partNumber ?: continue
            if (parsed.seriesStem == curParsed.seriesStem) {
                if (candPart == targetNext) {
                    exactNext = cand
                    break
                } else if (candPart > curPart) {
                    val prevBest = closestHigher
                    if (prevBest == null || candPart < prevBest.first) {
                        closestHigher = candPart to cand
                    }
                }
            }
        }
        return exactNext ?: closestHigher?.second
    }
}
