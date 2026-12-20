package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page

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

    fun concatenateColorMatrices(first: FloatArray, second: FloatArray): FloatArray {
        if (first.size < 20 || second.size < 20) return second.copyOf()
        val out = FloatArray(20)
        for (row in 0 until 4) {
            val r = row * 5
            val s0 = second[r]
            val s1 = second[r + 1]
            val s2 = second[r + 2]
            val s3 = second[r + 3]
            out[r] = s0 * first[0] + s1 * first[5] + s2 * first[10] + s3 * first[15]
            out[r + 1] = s0 * first[1] + s1 * first[6] + s2 * first[11] + s3 * first[16]
            out[r + 2] = s0 * first[2] + s1 * first[7] + s2 * first[12] + s3 * first[17]
            out[r + 3] = s0 * first[3] + s1 * first[8] + s2 * first[13] + s3 * first[18]
            out[r + 4] = s0 * first[4] + s1 * first[9] + s2 * first[14] + s3 * first[19] + second[r + 4]
        }
        return out
    }

    fun buildPresetMatrix(preset: ReaderColorPreset, customArgb: Int): FloatArray? {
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
            ReaderColorPreset.GRAYSCALE -> buildSaturationMatrix(0f)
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

    fun buildToneMatrix(contrast: Int, saturation: Int, warmth: Int): FloatArray? {
        val c = contrast.coerceIn(MIN_CONTRAST, MAX_CONTRAST)
        val s = saturation.coerceIn(MIN_SATURATION, MAX_SATURATION)
        val w = warmth.coerceIn(MIN_WARMTH, MAX_WARMTH)
        if (c == 0 && s == 0 && w == 0) return null

        var combined: FloatArray? = null
        if (c != 0) {
            val factor = 1f + (c / 100f)
            val offset = 127.5f * (1f - factor)
            combined = floatArrayOf(
                factor, 0f, 0f, 0f, offset,
                0f, factor, 0f, 0f, offset,
                0f, 0f, factor, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        }
        if (s != 0) {
            val sFactor = (1f + s / 100f).coerceIn(0f, 1.60f)
            val saturationMatrix = buildSaturationMatrix(sFactor)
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
            val warmthMatrix = floatArrayOf(
                rScale, 0f, 0f, 0f, 0f,
                0f, gScale, 0f, 0f, 0f,
                0f, 0f, bScale, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
            combined = combined?.let { concatenateColorMatrices(it, warmthMatrix) } ?: warmthMatrix
        }
        return combined
    }

    fun buildDisplayMatrix(params: DisplayAdjustmentParams): FloatArray? {
        val preset = buildPresetMatrix(params.colorPreset, params.customFilterArgb)
        val tone = buildToneMatrix(params.contrast, params.saturation, params.warmth)
        return when {
            preset != null && tone != null -> concatenateColorMatrices(preset, tone)
            preset != null -> preset
            else -> tone
        }
    }

    fun buildAdaptiveScanRescueMatrix(blackPoint: Int, whitePoint: Int): FloatArray? {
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

    fun buildCombinedAdaptiveDisplayMatrix(
        blackPoint: Int,
        whitePoint: Int,
        params: DisplayAdjustmentParams
    ): FloatArray? {
        val adaptive = buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)
        val tone = buildToneMatrix(params.contrast, params.saturation, params.warmth)
        if (adaptive != null) {
            return if (tone != null) concatenateColorMatrices(adaptive, tone) else adaptive
        }
        if (params.colorPreset == ReaderColorPreset.SCAN_RESCUE) {
            return tone
        }
        return buildDisplayMatrix(params)
    }

    fun buildPreviewBrightnessMatrix(params: DisplayAdjustmentParams): FloatArray? {
        val base = buildDisplayMatrix(params)
        if (params.brightnessLevel > 0) {
            val f = params.brightnessLevel.coerceIn(0, MAX_BRIGHTNESS) / 100f
            val gain = 1f + f * 0.28f
            val lift = f * 14f
            val brightnessMatrix = floatArrayOf(
                gain, 0f, 0f, 0f, lift,
                0f, gain, 0f, 0f, lift,
                0f, 0f, gain, 0f, lift,
                0f, 0f, 0f, 1f, 0f
            )
            return base?.let { concatenateColorMatrices(it, brightnessMatrix) } ?: brightnessMatrix
        }
        return base
    }

    fun resolveWindowBrightnessOverride(level: Int): Float? {
        val clamped = level.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        return when {
            clamped == 0 -> null
            clamped > 0 -> (0.04f + (clamped / 100f) * 0.96f).coerceIn(0.04f, 1.0f)
            else -> 0.01f
        }
    }

    fun resolveSubZeroDimOverlayAlpha(level: Int): Float {
        val clamped = level.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        return if (clamped >= 0) 0f else (-clamped / 100f).coerceIn(0f, 0.78f)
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

    fun detectAdjacentSeriesParts(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        preferredLanguage: Language = Language.ALL,
        offlineIds: Set<Int> = emptySet()
    ): ReaderVisualPolicy.AdjacentSeriesParts {
        if (candidates.isEmpty()) return ReaderVisualPolicy.AdjacentSeriesParts()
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
        if (bestByPart.isEmpty()) return ReaderVisualPolicy.AdjacentSeriesParts()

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
        return ReaderVisualPolicy.AdjacentSeriesParts(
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

    private fun buildSaturationMatrix(sat: Float): FloatArray {
        val invSat = 1f - sat
        val r = 0.213f * invSat
        val g = 0.715f * invSat
        val b = 0.072f * invSat
        return floatArrayOf(
            r + sat, g, b, 0f, 0f,
            r, g + sat, b, 0f, 0f,
            r, g, b + sat, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    }
}
