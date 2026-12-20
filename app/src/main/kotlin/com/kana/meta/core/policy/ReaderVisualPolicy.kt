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
    const val DEFAULT_CUSTOM_FILTER_ARGB: Int = ReaderVisualCoreEngine.DEFAULT_CUSTOM_FILTER_ARGB
    const val MIN_BRIGHTNESS: Int = ReaderVisualCoreEngine.MIN_BRIGHTNESS
    const val MAX_BRIGHTNESS: Int = ReaderVisualCoreEngine.MAX_BRIGHTNESS
    const val MIN_CONTRAST: Int = ReaderVisualCoreEngine.MIN_CONTRAST
    const val MAX_CONTRAST: Int = ReaderVisualCoreEngine.MAX_CONTRAST
    const val MIN_SATURATION: Int = ReaderVisualCoreEngine.MIN_SATURATION
    const val MAX_SATURATION: Int = ReaderVisualCoreEngine.MAX_SATURATION
    const val MIN_WARMTH: Int = ReaderVisualCoreEngine.MIN_WARMTH
    const val MAX_WARMTH: Int = ReaderVisualCoreEngine.MAX_WARMTH

    fun buildPresetColorMatrix(preset: ReaderColorPreset, customArgb: Int): ColorMatrix? =
        ReaderVisualCoreEngine.buildPresetMatrix(preset, customArgb)?.let { ColorMatrix(it) }

    fun buildPageColorFilter(preset: ReaderColorPreset, customArgb: Int): ColorFilter? =
        buildPresetColorMatrix(preset, customArgb)?.let { ColorFilter.colorMatrix(it) }

    fun buildToneColorMatrix(contrast: Int, saturation: Int, warmth: Int): ColorMatrix? =
        ReaderVisualCoreEngine.buildToneMatrix(contrast, saturation, warmth)?.let { ColorMatrix(it) }

    fun buildDisplayColorMatrix(params: DisplayAdjustmentParams): ColorMatrix? =
        ReaderVisualCoreEngine.buildDisplayMatrix(params)?.let { ColorMatrix(it) }

    fun buildDisplayColorFilter(params: DisplayAdjustmentParams): ColorFilter? =
        buildDisplayColorMatrix(params)?.let { ColorFilter.colorMatrix(it) }

    fun buildAdaptiveScanRescueMatrix(blackPoint: Int, whitePoint: Int): ColorMatrix? =
        ReaderVisualCoreEngine.buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)?.let { ColorMatrix(it) }

    fun buildAdaptiveScanRescueFilter(blackPoint: Int, whitePoint: Int): ColorFilter? =
        buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)?.let { ColorFilter.colorMatrix(it) }

    fun buildCombinedAdaptiveDisplayFilter(
        blackPoint: Int,
        whitePoint: Int,
        params: DisplayAdjustmentParams
    ): ColorFilter? = ReaderVisualCoreEngine.buildCombinedAdaptiveDisplayMatrix(
        blackPoint = blackPoint,
        whitePoint = whitePoint,
        params = params
    )?.let { ColorFilter.colorMatrix(ColorMatrix(it)) }

    fun resolvePreviewBrightnessColorFilter(params: DisplayAdjustmentParams): ColorFilter? =
        ReaderVisualCoreEngine.buildPreviewBrightnessMatrix(params)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) }

    fun resolveWindowBrightnessOverride(level: Int): Float? =
        ReaderVisualCoreEngine.resolveWindowBrightnessOverride(level)

    fun resolveSubZeroDimOverlayAlpha(level: Int): Float =
        ReaderVisualCoreEngine.resolveSubZeroDimOverlayAlpha(level)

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

    fun shouldAutoDetectWebtoon(pages: List<Page>): Boolean =
        ReaderVisualCoreEngine.shouldAutoDetectWebtoon(pages)

    fun buildVirtualSlots(
        pages: List<Page>,
        spreadMode: ReaderSpreadMode,
        isLandscapeViewport: Boolean,
        coverAsSingle: Boolean,
        useRtl: Boolean,
        widePageFlags: Set<Int>,
        appendContinuitySlot: Boolean
    ): List<ReaderVirtualSlot> = ReaderVisualCoreEngine.buildVirtualSlots(
        pages = pages,
        spreadMode = spreadMode,
        isLandscapeViewport = isLandscapeViewport,
        coverAsSingle = coverAsSingle,
        useRtl = useRtl,
        widePageFlags = widePageFlags,
        appendContinuitySlot = appendContinuitySlot
    )

    fun slotIndexForPageZero(
        slots: List<ReaderVirtualSlot>,
        pageZero: Int,
        preferredSliceHalf: SpreadSliceHalf? = null
    ): Int = ReaderVisualCoreEngine.slotIndexForPageZero(
        slots = slots,
        pageZero = pageZero,
        preferredSliceHalf = preferredSliceHalf
    )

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
    ): AdjacentSeriesParts = ReaderVisualCoreEngine.detectAdjacentSeriesParts(
        anchor = anchor,
        candidates = candidates,
        preferredLanguage = preferredLanguage,
        offlineIds = offlineIds
    )

    fun detectNextPartCandidate(
        currentGalleryId: Int,
        currentTitle: String,
        candidates: List<GallerySummary>
    ): GallerySummary? = ReaderVisualCoreEngine.detectNextPartCandidate(
        currentGalleryId = currentGalleryId,
        currentTitle = currentTitle,
        candidates = candidates
    )
}
