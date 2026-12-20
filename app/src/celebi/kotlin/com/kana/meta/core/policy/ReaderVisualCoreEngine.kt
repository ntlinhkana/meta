package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.scalacore.reader.ReaderFacade

object ReaderVisualCoreEngine {
    const val DEFAULT_CUSTOM_FILTER_ARGB: Int = 0x26FFB74D
    const val MIN_BRIGHTNESS: Int = -75
    const val MAX_BRIGHTNESS: Int = 100
    const val MIN_CONTRAST: Int = -40
    const val MAX_CONTRAST: Int = 60
    const val MIN_SATURATION: Int = -100
    const val MAX_SATURATION: Int = 60
    const val MIN_WARMTH: Int = -50
    const val MAX_WARMTH: Int = 50

    private fun toIntArray(values: Set<Int>): IntArray {
        if (values.isEmpty()) return GalleryBatchCodec.EMPTY_INTS
        val out = IntArray(values.size)
        var i = 0
        for (v in values) {
            out[i] = v
            i += 1
        }
        return out
    }

    private fun sliceHalfToCode(sliceHalf: SpreadSliceHalf?): Int = when (sliceHalf) {
        SpreadSliceHalf.LEFT_HALF -> 1
        SpreadSliceHalf.RIGHT_HALF -> 2
        null -> 0
    }

    private fun sliceHalfFromCode(code: Int): SpreadSliceHalf? = when (code) {
        1 -> SpreadSliceHalf.LEFT_HALF
        2 -> SpreadSliceHalf.RIGHT_HALF
        else -> null
    }

    fun concatenateColorMatrices(first: FloatArray, second: FloatArray): FloatArray =
        ReaderFacade.concatenateColorMatrices(first, second)

    fun buildPresetMatrix(preset: ReaderColorPreset, customArgb: Int): FloatArray? =
        ReaderFacade.buildPresetColorMatrix(preset.storageKey, customArgb)

    fun buildToneMatrix(contrast: Int, saturation: Int, warmth: Int): FloatArray? =
        ReaderFacade.buildToneColorMatrix(contrast, saturation, warmth)

    fun buildDisplayMatrix(params: DisplayAdjustmentParams): FloatArray? =
        ReaderFacade.buildDisplayColorMatrix(
            params.colorPreset.storageKey,
            params.customFilterArgb,
            params.contrast,
            params.saturation,
            params.warmth
        )

    fun buildAdaptiveScanRescueMatrix(blackPoint: Int, whitePoint: Int): FloatArray? =
        ReaderFacade.buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)

    fun buildCombinedAdaptiveDisplayMatrix(
        blackPoint: Int,
        whitePoint: Int,
        params: DisplayAdjustmentParams
    ): FloatArray? = ReaderFacade.buildCombinedAdaptiveDisplayMatrix(
        blackPoint,
        whitePoint,
        params.colorPreset.storageKey,
        params.customFilterArgb,
        params.contrast,
        params.saturation,
        params.warmth
    )

    fun buildPreviewBrightnessMatrix(params: DisplayAdjustmentParams): FloatArray? =
        ReaderFacade.buildPreviewBrightnessColorMatrix(
            params.colorPreset.storageKey,
            params.customFilterArgb,
            params.brightnessLevel,
            params.contrast,
            params.saturation,
            params.warmth
        )

    fun resolveWindowBrightnessOverride(level: Int): Float? {
        val value = ReaderFacade.resolveWindowBrightnessOverride(level)
        return if (value < 0f) null else value
    }

    fun resolveSubZeroDimOverlayAlpha(level: Int): Float =
        ReaderFacade.resolveSubZeroDimOverlayAlpha(level)

    fun shouldAutoDetectWebtoon(pages: List<Page>): Boolean {
        val n = pages.size
        if (n == 0) {
            return ReaderFacade.shouldAutoDetectWebtoon(
                GalleryBatchCodec.EMPTY_INTS,
                GalleryBatchCodec.EMPTY_INTS
            )
        }
        val widths = IntArray(n)
        val heights = IntArray(n)
        for (i in 0 until n) {
            val p = pages[i]
            widths[i] = p.width
            heights[i] = p.height
        }
        return ReaderFacade.shouldAutoDetectWebtoon(widths, heights)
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
        val n = pages.size
        if (n == 0) return emptyList()
        val indices = IntArray(n)
        val widths = IntArray(n)
        val heights = IntArray(n)
        for (i in 0 until n) {
            val p = pages[i]
            indices[i] = p.index
            widths[i] = p.width
            heights[i] = p.height
        }
        val dto = ReaderFacade.buildVirtualSlots(
            indices,
            widths,
            heights,
            spreadMode.storageKey,
            isLandscapeViewport,
            coverAsSingle,
            useRtl,
            toIntArray(widePageFlags),
            appendContinuitySlot
        )
        val kinds = dto.slotKinds
        val count = kinds.size
        if (count == 0) return emptyList()
        val firstList = dto.firstPageListIndices
        val secondList = dto.secondPageListIndices
        val sliceCodes = dto.sliceHalfCodes
        val rtlOrders = dto.rtlOrders
        val out = ArrayList<ReaderVirtualSlot>(count)
        for (i in 0 until count) {
            when (kinds[i]) {
                1 -> out.add(
                    ReaderVirtualSlot.DoublePair(
                        firstPage = pages[firstList[i]],
                        secondPage = pages[secondList[i]],
                        rtlOrder = rtlOrders[i]
                    )
                )
                2 -> out.add(ReaderVirtualSlot.EndContinuity)
                else -> out.add(
                    ReaderVirtualSlot.Single(
                        page = pages[firstList[i]],
                        sliceHalf = sliceHalfFromCode(sliceCodes[i])
                    )
                )
            }
        }
        return out
    }

    fun slotIndexForPageZero(
        slots: List<ReaderVirtualSlot>,
        pageZero: Int,
        preferredSliceHalf: SpreadSliceHalf? = null
    ): Int {
        val n = slots.size
        if (n == 0) {
            return ReaderFacade.slotIndexForPageZero(
                GalleryBatchCodec.EMPTY_INTS,
                GalleryBatchCodec.EMPTY_INTS,
                GalleryBatchCodec.EMPTY_INTS,
                GalleryBatchCodec.EMPTY_INTS,
                pageZero,
                sliceHalfToCode(preferredSliceHalf)
            )
        }
        val kinds = IntArray(n)
        val firstZero = IntArray(n)
        val secondZero = IntArray(n)
        val sliceCodes = IntArray(n)
        for (i in 0 until n) {
            when (val slot = slots[i]) {
                is ReaderVirtualSlot.Single -> {
                    kinds[i] = 0
                    firstZero[i] = slot.page.index
                    secondZero[i] = -1
                    sliceCodes[i] = sliceHalfToCode(slot.sliceHalf)
                }
                is ReaderVirtualSlot.DoublePair -> {
                    kinds[i] = 1
                    firstZero[i] = slot.firstPage.index
                    secondZero[i] = slot.secondPage.index
                    sliceCodes[i] = 0
                }
                ReaderVirtualSlot.EndContinuity -> {
                    kinds[i] = 2
                    firstZero[i] = -1
                    secondZero[i] = -1
                    sliceCodes[i] = 0
                }
            }
        }
        return ReaderFacade.slotIndexForPageZero(
            kinds,
            firstZero,
            secondZero,
            sliceCodes,
            pageZero,
            sliceHalfToCode(preferredSliceHalf)
        )
    }

    fun detectAdjacentSeriesParts(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        preferredLanguage: Language = Language.ALL,
        offlineIds: Set<Int> = emptySet()
    ): ReaderVisualPolicy.AdjacentSeriesParts {
        if (candidates.isEmpty()) return ReaderVisualPolicy.AdjacentSeriesParts()
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, candidates)
        val dto = ReaderFacade.detectAdjacentSeriesParts(
            preferredLanguage.ordinal,
            toIntArray(offlineIds),
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
        val prevIdx = dto.previousCandidateIndex
        val nextIdx = dto.nextCandidateIndex
        return ReaderVisualPolicy.AdjacentSeriesParts(
            previousPart = if (dto.hasPrevious && prevIdx in candidates.indices) candidates[prevIdx] else null,
            previousPartNumber = if (dto.hasPrevious && prevIdx in candidates.indices) dto.previousPartNumber else null,
            nextPart = if (dto.hasNext && nextIdx in candidates.indices) candidates[nextIdx] else null,
            nextPartNumber = if (dto.hasNext && nextIdx in candidates.indices) dto.nextPartNumber else null
        )
    }

    fun detectNextPartCandidate(
        currentGalleryId: Int,
        currentTitle: String,
        candidates: List<GallerySummary>
    ): GallerySummary? {
        val n = candidates.size
        if (n == 0) return null
        val ids = IntArray(n)
        val pretty = Array(n) { "" }
        val english = Array(n) { "" }
        val fallback = Array(n) { "" }
        for (i in 0 until n) {
            val c = candidates[i]
            ids[i] = c.id
            pretty[i] = c.titlePretty
            english[i] = c.titleEnglish
            fallback[i] = c.title
        }
        val idx = ReaderFacade.detectNextPartCandidateIndex(
            currentGalleryId,
            currentTitle,
            ids,
            pretty,
            english,
            fallback
        )
        return if (idx in 0 until n) candidates[idx] else null
    }
}
