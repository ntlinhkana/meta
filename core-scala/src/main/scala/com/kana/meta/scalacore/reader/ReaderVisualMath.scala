package com.kana.meta.scalacore.reader

import com.kana.meta.scalacore.common.{CharScan, SoaGuards}
import com.kana.meta.scalacore.common.DomainTypes.NormalizedStem
import com.kana.meta.scalacore.common.MutExt.*
import com.kana.meta.scalacore.discovery.{GalleryBatch, GalleryLanguage, SeriesStemEngine}
import java.util.{Arrays, HashMap}
import scala.annotation.switch

/*
 * Closed JVM enums matching ReaderColorPreset, ReaderSpreadMode,
 * SpreadSliceHalf, and ReaderVirtualSlot in ReaderVisualPolicy.kt.
 * Extending java.lang.Enum emits zero $anon$ subclasses while preserving
 * exhaustive pattern matching.
 */
enum ColorFilterPreset extends java.lang.Enum[ColorFilterPreset]:
  case Off, ScanRescue, WarmPaper, NightAmber, DimSepia, Grayscale, Invert, Custom

object ColorFilterPreset:
  inline given CanEqual[ColorFilterPreset, ColorFilterPreset] = CanEqual.derived

  def fromStorageKey(key: Int): ColorFilterPreset =
    (key: @switch) match
      case 1 => ScanRescue
      case 2 => WarmPaper
      case 3 => NightAmber
      case 4 => DimSepia
      case 5 => Grayscale
      case 6 => Invert
      case 7 => Custom
      case _ => Off

enum SpreadMode extends java.lang.Enum[SpreadMode]:
  case Single, Double, Automatic, SplitWide

object SpreadMode:
  inline given CanEqual[SpreadMode, SpreadMode] = CanEqual.derived

  def fromStorageKey(key: Int): SpreadMode =
    (key: @switch) match
      case 1 => Double
      case 2 => Automatic
      case 3 => SplitWide
      case _ => Single

enum SliceHalf extends java.lang.Enum[SliceHalf]:
  case Unspecified, LeftHalf, RightHalf
  inline def code: Int = this.ordinal

object SliceHalf:
  inline given CanEqual[SliceHalf, SliceHalf] = CanEqual.derived

  def fromCode(code: Int): SliceHalf =
    (code: @switch) match
      case 1 => LeftHalf
      case 2 => RightHalf
      case _ => Unspecified

enum VirtualSlotKind extends java.lang.Enum[VirtualSlotKind]:
  case Single, DoublePair, EndContinuity
  inline def code: Int = this.ordinal

object VirtualSlotKind:
  inline given CanEqual[VirtualSlotKind, VirtualSlotKind] = CanEqual.derived

  def fromCode(code: Int): VirtualSlotKind =
    (code: @switch) match
      case 1 => DoublePair
      case 2 => EndContinuity
      case _ => Single

final class VirtualSlotsPlan(
    val slotKinds: Array[Int],
    val firstPageListIndices: Array[Int],
    val secondPageListIndices: Array[Int],
    val sliceHalfCodes: Array[Int],
    val rtlOrders: Array[Boolean]
)

final class AdjacentSeriesResult(
    val hasPrevious: Boolean,
    val previousCandidateIndex: Int,
    val previousPartNumber: Int,
    val hasNext: Boolean,
    val nextCandidateIndex: Int,
    val nextPartNumber: Int
)

/*
 * Pure 4x5 ColorMatrix float composition (matching Compose ColorMatrix
 * timesAssign & setToSaturation down to IEEE-754 float ops), adaptive Scan
 * Rescue effectiveWhite whitening, brightness/dimming curves, virtual-slot
 * spread planner, webtoon aspect-ratio detector, and adjacent-series resolver
 * delegating directly to SeriesStemEngine inside :core-scala.
 */
object ReaderVisualMath:

  final val MinBrightness: Int = -75
  final val MaxBrightness: Int = 100
  final val MinContrast: Int = -40
  final val MaxContrast: Int = 60
  final val MinSaturation: Int = -100
  final val MaxSaturation: Int = 60
  final val MinWarmth: Int = -50
  final val MaxWarmth: Int = 50
  final val WindowBrightnessSystemDefault: Float = -1f

  private val EmptySlotsPlan: VirtualSlotsPlan = new VirtualSlotsPlan(
    slotKinds = SoaGuards.EmptyInts,
    firstPageListIndices = SoaGuards.EmptyInts,
    secondPageListIndices = SoaGuards.EmptyInts,
    sliceHalfCodes = SoaGuards.EmptyInts,
    rtlOrders = SoaGuards.EmptyBooleans
  )

  private val EmptyAdjacentResult: AdjacentSeriesResult = new AdjacentSeriesResult(
    hasPrevious = false,
    previousCandidateIndex = -1,
    previousPartNumber = -1,
    hasNext = false,
    nextCandidateIndex = -1,
    nextPartNumber = -1
  )

  private final class CandidatePick(
      val candidateIndex: Int,
      val galleryId: Int,
      val part: Int,
      val confidence: Double,
      val editionRank: Int
  )

  /* ==================== 4x5 ColorMatrix Builders ========================= */

  private inline def setRgbRow(
      m: Array[Float],
      rowStart: Int,
      c0: Float,
      c1: Float,
      c2: Float,
      offset: Float
  ): Unit =
    m(rowStart) = c0
    m(rowStart + 1) = c1
    m(rowStart + 2) = c2
    m(rowStart + 4) = offset

  private def rgbScaleOffsetMatrix(
      rScale: Float,
      gScale: Float,
      bScale: Float,
      rOffset: Float,
      gOffset: Float,
      bOffset: Float
  ): Array[Float] =
    val m = new Array[Float](20)
    m(0) = rScale
    m(4) = rOffset
    m(6) = gScale
    m(9) = gOffset
    m(12) = bScale
    m(14) = bOffset
    m(18) = 1f
    m

  private inline def diagColorMatrix(scale: Float, offset: Float): Array[Float] =
    rgbScaleOffsetMatrix(scale, scale, scale, offset, offset, offset)

  private def dimSepiaMatrix(): Array[Float] =
    val m = new Array[Float](20)
    setRgbRow(m, 0, 0.358f, 0.704f, 0.136f, -8f)
    setRgbRow(m, 5, 0.299f, 0.587f, 0.114f, -10f)
    setRgbRow(m, 10, 0.239f, 0.469f, 0.091f, -14f)
    m(18) = 1f
    m

  private inline def composeNullable(first: Array[Float], second: Array[Float]): Array[Float] =
    if first == null then second
    else if second == null then first
    else concatenateColorMatrices(first, second)

  /*
   * Applies `first` followed by `second`, identical to Compose:
   *   val result = ColorMatrix(second.values.copyOf())
   *   result.timesAssign(first)
   */
  def concatenateColorMatrices(first: Array[Float], second: Array[Float]): Array[Float] =
    if second == null then null
    else if first == null || first.length < 20 || second.length < 20 then second.clone()
    else
      val out = new Array[Float](20)
      var row = 0
      while row < 4 do
        val r = row * 5
        val s0 = second(r)
        val s1 = second(r + 1)
        val s2 = second(r + 2)
        val s3 = second(r + 3)
        val s4 = second(r + 4)
        out(r) = s0 * first(0) + s1 * first(5) + s2 * first(10) + s3 * first(15)
        out(r + 1) = s0 * first(1) + s1 * first(6) + s2 * first(11) + s3 * first(16)
        out(r + 2) = s0 * first(2) + s1 * first(7) + s2 * first(12) + s3 * first(17)
        out(r + 3) = s0 * first(3) + s1 * first(8) + s2 * first(13) + s3 * first(18)
        out(r + 4) = s0 * first(4) + s1 * first(9) + s2 * first(14) + s3 * first(19) + s4
        row += 1
      out

  /* Exact Compose ColorMatrix.setToSaturation(sat) matrix (Rec.709 weights) */
  def buildSaturationMatrix(sat: Float): Array[Float] =
    val invSat = 1f - sat
    val r = 0.213f * invSat
    val g = 0.715f * invSat
    val b = 0.072f * invSat
    val m = new Array[Float](20)
    setRgbRow(m, 0, r + sat, g, b, 0f)
    setRgbRow(m, 5, r, g + sat, b, 0f)
    setRgbRow(m, 10, r, g, b + sat, 0f)
    m(18) = 1f
    m

  def buildPresetColorMatrix(preset: ColorFilterPreset, customArgb: Int): Array[Float] =
    preset match
      case ColorFilterPreset.Off =>
        null

      case ColorFilterPreset.ScanRescue =>
        val blackPoint = 30f
        val whitePoint = 231f
        val scale = 255f / (whitePoint - blackPoint)
        diagColorMatrix(scale, -blackPoint * scale)

      case ColorFilterPreset.WarmPaper =>
        rgbScaleOffsetMatrix(1.00f, 0.955f, 0.865f, 0f, 0f, 0f)

      case ColorFilterPreset.NightAmber =>
        rgbScaleOffsetMatrix(0.96f, 0.80f, 0.56f, 0f, 0f, 0f)

      case ColorFilterPreset.DimSepia =>
        dimSepiaMatrix()

      case ColorFilterPreset.Grayscale =>
        buildSaturationMatrix(0f)

      case ColorFilterPreset.Invert =>
        diagColorMatrix(-1f, 255f)

      case ColorFilterPreset.Custom =>
        val a = ((customArgb >>> 24) & 0xff).toFloat / 255f
        if a <= 0.01f then null
        else
          val r = ((customArgb >>> 16) & 0xff).toFloat
          val g = ((customArgb >>> 8) & 0xff).toFloat
          val b = (customArgb & 0xff).toFloat
          val keep = SoaGuards.clampFloat(1f - a * 0.65f, 0.35f, 1f)
          val boost = a * 0.65f
          rgbScaleOffsetMatrix(keep, keep, keep, r * boost, g * boost, b * boost)

  def buildToneColorMatrix(contrast: Int, saturation: Int, warmth: Int): Array[Float] =
    val c = SoaGuards.clampInt(contrast, MinContrast, MaxContrast)
    val s = SoaGuards.clampInt(saturation, MinSaturation, MaxSaturation)
    val w = SoaGuards.clampInt(warmth, MinWarmth, MaxWarmth)
    if c == 0 && s == 0 && w == 0 then return null
    var combined: Array[Float] = null
    if c != 0 then
      val factor = 1f + (c.toFloat / 100f)
      combined = diagColorMatrix(factor, 127.5f * (1f - factor))
    if s != 0 then
      val sFactor = SoaGuards.clampFloat(1f + s.toFloat / 100f, 0f, 1.60f)
      combined = composeNullable(combined, buildSaturationMatrix(sFactor))
    if w != 0 then
      val t = w.toFloat / 50f
      val rScale: Float = if t > 0f then 1f + 0.14f * t else 1f + 0.16f * t
      val gScale: Float = if t > 0f then 1f + 0.03f * t else 1f + 0.02f * t
      val bScale: Float = if t > 0f then 1f - 0.24f * t else 1f - 0.14f * t
      combined = composeNullable(combined, rgbScaleOffsetMatrix(rScale, gScale, bScale, 0f, 0f, 0f))
    combined

  def buildDisplayColorMatrix(
      preset: ColorFilterPreset,
      customArgb: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    composeNullable(
      buildPresetColorMatrix(preset, customArgb),
      buildToneColorMatrix(contrast, saturation, warmth)
    )

  def buildAdaptiveScanRescueMatrix(blackPoint: Int, whitePoint: Int): Array[Float] =
    val bp = SoaGuards.clampInt(blackPoint, 0, 255)
    val wp = SoaGuards.clampInt(whitePoint, bp, 255)
    if wp - bp < 28 || (bp <= 14 && wp >= 242) then return null
    val effectiveBlack: Float =
      if wp < 120 then SoaGuards.clampFloat(bp.toFloat * 0.85f, 0f, 24f)
      else SoaGuards.clampFloat(bp.toFloat * 0.85f, 0f, 68f)
    val effectiveWhite: Float =
      val wpf = wp.toFloat
      if wp < 120 then if wpf >= 185f then wpf else 185f
      else SoaGuards.clampFloat(wpf - (255f - wpf) * 0.08f, effectiveBlack + 28f, 255f)
    val diff = effectiveWhite - effectiveBlack
    val denom = if diff >= 80f then diff else 80f
    val scale = SoaGuards.clampFloat(255f / denom, 1.0f, 1.85f)
    if scale <= 1.03f && effectiveBlack <= 4f then null
    else diagColorMatrix(scale, -effectiveBlack * scale)

  def buildCombinedAdaptiveDisplayMatrix(
      blackPoint: Int,
      whitePoint: Int,
      preset: ColorFilterPreset,
      customArgb: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    val adaptive = buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)
    val tone = buildToneColorMatrix(contrast, saturation, warmth)
    if adaptive != null then composeNullable(adaptive, tone)
    else if preset == ColorFilterPreset.ScanRescue then tone
    else buildDisplayColorMatrix(preset, customArgb, contrast, saturation, warmth)

  def buildPreviewBrightnessColorMatrix(
      preset: ColorFilterPreset,
      customArgb: Int,
      brightnessLevel: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    val base = buildDisplayColorMatrix(preset, customArgb, contrast, saturation, warmth)
    if brightnessLevel <= 0 then base
    else
      val f = SoaGuards.clampInt(brightnessLevel, 0, MaxBrightness).toFloat / 100f
      composeNullable(base, diagColorMatrix(1f + f * 0.28f, f * 14f))

  /* Returns WindowBrightnessSystemDefault (-1f) when level clamps to 0 */
  def resolveWindowBrightnessOverride(level: Int): Float =
    val clamped = SoaGuards.clampInt(level, MinBrightness, MaxBrightness)
    if clamped == 0 then WindowBrightnessSystemDefault
    else if clamped > 0 then
      SoaGuards.clampFloat(0.04f + (clamped.toFloat / 100f) * 0.96f, 0.04f, 1.0f)
    else 0.01f

  def resolveSubZeroDimOverlayAlpha(level: Int): Float =
    val clamped = SoaGuards.clampInt(level, MinBrightness, MaxBrightness)
    if clamped >= 0 then 0f
    else SoaGuards.clampFloat((-clamped).toFloat / 100f, 0f, 0.78f)

  /* ==================== Layout & Virtual Slot Planning =================== */

  def shouldAutoDetectWebtoon(pageWidths: IArray[Int], pageHeights: IArray[Int]): Boolean =
    val count = pageWidths.length
    if count < 3 then return false
    var knownCount = 0
    var ratioSum = 0f
    var tallCount = 0
    val sampleLimit = if count < 16 then count else 16
    var i = 0
    while i < sampleLimit do
      val w = pageWidths(i)
      val h = pageHeights(i)
      if w > 0 && h > 0 then
        val hOverW = h.toFloat / w.toFloat
        knownCount += 1
        ratioSum += hOverW
        if hOverW >= 2.35f then tallCount += 1
      i += 1
    if knownCount < 3 then false
    else
      val meanHOverW = ratioSum / knownCount.toFloat
      meanHOverW >= 2.60f || tallCount * 2 >= knownCount

  private def buildSortedIntLookup(flags: IArray[Int]): Array[Int] =
    if flags.length <= 4 then null
    else
      val copy = new Array[Int](flags.length)
      var i = 0
      while i < flags.length do
        copy(i) = flags(i)
        i += 1
      Arrays.sort(copy)
      copy

  private def containsIntFlag(flags: IArray[Int], sorted: Array[Int], target: Int): Boolean =
    if sorted != null then Arrays.binarySearch(sorted, target) >= 0
    else
      var i = 0
      while i < flags.length do
        if flags(i) == target then return true
        i += 1
      false

  private inline def isWideRatio(width: Int, height: Int, thresholdPct: Long): Boolean =
    width > 0 && height > 0 && width.toLong * 100L >= height.toLong * thresholdPct

  private inline def isWidePageAt(
      pageIndices: IArray[Int],
      pageWidths: IArray[Int],
      pageHeights: IArray[Int],
      widePageFlags: IArray[Int],
      wideSorted: Array[Int],
      idx: Int,
      thresholdPct: Long
  ): Boolean =
    isWideRatio(pageWidths(idx), pageHeights(idx), thresholdPct) ||
      containsIntFlag(widePageFlags, wideSorted, pageIndices(idx))

  private def writeSlot(
      kinds: Array[Int],
      firstList: Array[Int],
      secondList: Array[Int],
      sliceCodes: Array[Int],
      rtlFlags: Array[Boolean],
      idx: Int,
      kindCode: Int,
      firstIdx: Int,
      secondIdx: Int,
      sliceCode: Int,
      rtl: Boolean
  ): Int =
    kinds(idx) = kindCode
    firstList(idx) = firstIdx
    secondList(idx) = secondIdx
    sliceCodes(idx) = sliceCode
    rtlFlags(idx) = rtl
    idx + 1

  def buildVirtualSlots(
      pageIndices: IArray[Int],
      pageWidths: IArray[Int],
      pageHeights: IArray[Int],
      spreadMode: SpreadMode,
      isLandscapeViewport: Boolean,
      coverAsSingle: Boolean,
      useRtl: Boolean,
      widePageFlags: IArray[Int],
      appendContinuitySlot: Boolean
  ): VirtualSlotsPlan =
    val n = pageIndices.length
    if n == 0 then return EmptySlotsPlan
    val effectiveMode = spreadMode match
      case SpreadMode.Automatic =>
        if isLandscapeViewport then SpreadMode.Double else SpreadMode.Single
      case SpreadMode.Single    => SpreadMode.Single
      case SpreadMode.Double    => SpreadMode.Double
      case SpreadMode.SplitWide => SpreadMode.SplitWide

    val wideSorted = buildSortedIntLookup(widePageFlags)
    val maxCap =
      (effectiveMode match
        case SpreadMode.SplitWide                                         => n * 2
        case SpreadMode.Single | SpreadMode.Double | SpreadMode.Automatic => n
      ) + (if appendContinuitySlot then 1 else 0)

    val kinds = new Array[Int](maxCap)
    val firstList = new Array[Int](maxCap)
    val secondList = new Array[Int](maxCap)
    val sliceCodes = new Array[Int](maxCap)
    val rtlFlags = new Array[Boolean](maxCap)
    var outLen = 0

    effectiveMode match
      case SpreadMode.Single =>
        var i = 0
        while i < n do
          outLen = writeSlot(kinds, firstList, secondList, sliceCodes, rtlFlags, outLen, VirtualSlotKind.Single.code, i, -1, 0, false)
          i += 1

      case SpreadMode.SplitWide =>
        val firstHalfCode = if useRtl then SliceHalf.RightHalf.code else SliceHalf.LeftHalf.code
        val secondHalfCode = if useRtl then SliceHalf.LeftHalf.code else SliceHalf.RightHalf.code
        var i = 0
        while i < n do
          if isWidePageAt(pageIndices, pageWidths, pageHeights, widePageFlags, wideSorted, i, 118L) then
            outLen = writeSlot(kinds, firstList, secondList, sliceCodes, rtlFlags, outLen, VirtualSlotKind.Single.code, i, -1, firstHalfCode, false)
            outLen = writeSlot(kinds, firstList, secondList, sliceCodes, rtlFlags, outLen, VirtualSlotKind.Single.code, i, -1, secondHalfCode, false)
          else
            outLen = writeSlot(kinds, firstList, secondList, sliceCodes, rtlFlags, outLen, VirtualSlotKind.Single.code, i, -1, 0, false)
          i += 1

      case SpreadMode.Double | SpreadMode.Automatic =>
        var i = 0
        while i < n do
          val curWide = isWidePageAt(pageIndices, pageWidths, pageHeights, widePageFlags, wideSorted, i, 115L)
          val pairWithNext =
            !(i == 0 && coverAsSingle) && !curWide && i + 1 < n &&
              !isWidePageAt(pageIndices, pageWidths, pageHeights, widePageFlags, wideSorted, i + 1, 115L)
          if pairWithNext then
            outLen = writeSlot(kinds, firstList, secondList, sliceCodes, rtlFlags, outLen, VirtualSlotKind.DoublePair.code, i, i + 1, 0, useRtl)
            i += 2
          else
            outLen = writeSlot(kinds, firstList, secondList, sliceCodes, rtlFlags, outLen, VirtualSlotKind.Single.code, i, -1, 0, false)
            i += 1

    if appendContinuitySlot then
      outLen = writeSlot(kinds, firstList, secondList, sliceCodes, rtlFlags, outLen, VirtualSlotKind.EndContinuity.code, -1, -1, 0, false)

    if outLen == maxCap then
      new VirtualSlotsPlan(kinds, firstList, secondList, sliceCodes, rtlFlags)
    else
      new VirtualSlotsPlan(
        slotKinds = Arrays.copyOf(kinds, outLen),
        firstPageListIndices = Arrays.copyOf(firstList, outLen),
        secondPageListIndices = Arrays.copyOf(secondList, outLen),
        sliceHalfCodes = Arrays.copyOf(sliceCodes, outLen),
        rtlOrders = Arrays.copyOf(rtlFlags, outLen)
      )

  def slotIndexForPageZero(
      slotKinds: IArray[Int],
      firstPageZeroIndices: IArray[Int],
      secondPageZeroIndices: IArray[Int],
      sliceHalfCodes: IArray[Int],
      pageZero: Int,
      preferredSliceHalf: SliceHalf
  ): Int =
    val len = slotKinds.length
    if len == 0 then return 0
    val prefCode = preferredSliceHalf.code
    var fallbackIdx = -1
    var idx = 0
    while idx < len do
      VirtualSlotKind.fromCode(slotKinds(idx)) match
        case VirtualSlotKind.Single =>
          if firstPageZeroIndices(idx) == pageZero then
            if prefCode == 0 || sliceHalfCodes(idx) == prefCode then return idx
            if fallbackIdx < 0 then fallbackIdx = idx
        case VirtualSlotKind.DoublePair =>
          if firstPageZeroIndices(idx) == pageZero || secondPageZeroIndices(idx) == pageZero then
            return idx
        case VirtualSlotKind.EndContinuity =>
          ()
      idx += 1
    if fallbackIdx >= 0 then return fallbackIdx
    var back = len - 1
    while back >= 0 do
      VirtualSlotKind.fromCode(slotKinds(back)) match
        case VirtualSlotKind.Single | VirtualSlotKind.DoublePair => return back
        case VirtualSlotKind.EndContinuity                       => back -= 1
    0

  /* ==================== Adjacent Series Continuity ======================= */

  private inline def isConcreteLanguage(lang: GalleryLanguage): Boolean =
    lang match
      case GalleryLanguage.English | GalleryLanguage.Chinese | GalleryLanguage.Japanese => true
      case GalleryLanguage.All | GalleryLanguage.Unknown                                => false

  private def isBetterCandidate(cand: CandidatePick, cur: CandidatePick): Boolean =
    val r = cand.editionRank - cur.editionRank
    if r != 0 then r > 0
    else
      val c = java.lang.Double.compare(cand.confidence, cur.confidence)
      if c != 0 then c > 0
      else cand.galleryId > cur.galleryId

  private def scoreAdjacentCandidate(
      batch: GalleryBatch,
      batchIdx: Int,
      anchorId: Int,
      anchorFolder: String,
      anchorFolderNonBlank: Boolean,
      hasAnchorPart: Boolean,
      anchorPartRaw: Int,
      anchorLang: GalleryLanguage,
      hasAnchorLang: Boolean,
      preferredLanguage: GalleryLanguage,
      hasUserLang: Boolean,
      offlineIds: IArray[Int],
      offlineSorted: Array[Int]
  ): CandidatePick =
    val candId = batch.ids(batchIdx)
    if (anchorId > 0 && candId == anchorId) ||
      (anchorFolderNonBlank && batch.folderPathAt(batchIdx) == anchorFolder)
    then return null
    val matchRes = SeriesStemEngine.matchSeriesSiblingAt(batch, 0, batchIdx)
    if !matchRes.isSeries then return null
    val candPart = matchRes.candidatePart match
      case Some(cp) => cp.raw
      case None     => return null
    if hasAnchorPart && candPart == anchorPartRaw then return null
    val candLang = batch.languageAt(batchIdx)
    var rank = 0
    if hasAnchorLang && candLang == anchorLang then rank += 8
    if hasUserLang && candLang == preferredLanguage then rank += 4
    if batch.isLocalAt(batchIdx) || containsIntFlag(offlineIds, offlineSorted, candId) then
      rank += 2
    new CandidatePick(
      candidateIndex = batchIdx - 1,
      galleryId = candId,
      part = candPart,
      confidence = matchRes.confidence.raw,
      editionRank = rank
    )

  /*
   * Resolves previous and next series parts for anchor at batch index 0 across
   * candidates at batch indices 1..(batch.count - 1). Reuses SeriesStemEngine
   * directly inside :core-scala with zero duplicated title-parsing logic.
   */
  def detectAdjacentSeriesParts(
      batch: GalleryBatch,
      preferredLanguage: GalleryLanguage,
      offlineIds: IArray[Int]
  ): AdjacentSeriesResult =
    if batch.count <= 1 then return EmptyAdjacentResult
    val anchorPartOpt = SeriesStemEngine.extractBestPartNumber(
      titleJapanese = batch.titleJp(0),
      titlePretty = batch.titlePretty(0),
      titleEnglish = batch.titleEn(0)
    )
    val hasAnchorPart = anchorPartOpt.isDefined
    val anchorPartRaw = anchorPartOpt match
      case Some(ap) => ap.raw
      case None     => 1
    val anchorLang = batch.languageAt(0)
    val hasAnchorLang = isConcreteLanguage(anchorLang)
    val hasUserLang = isConcreteLanguage(preferredLanguage)
    val anchorId = batch.ids(0)
    val anchorFolder = batch.folderPathAt(0)
    val anchorFolderNonBlank = !CharScan.isBlank(anchorFolder)
    val offlineSorted = buildSortedIntLookup(offlineIds)

    val bestByPart = new HashMap[Integer, CandidatePick]()
    var batchIdx = 1
    while batchIdx < batch.count do
      val pick = scoreAdjacentCandidate(
        batch, batchIdx, anchorId, anchorFolder, anchorFolderNonBlank,
        hasAnchorPart, anchorPartRaw, anchorLang, hasAnchorLang,
        preferredLanguage, hasUserLang, offlineIds, offlineSorted
      )
      if pick != null then
        val key = Integer.valueOf(pick.part)
        val prev = bestByPart.get(key)
        if prev == null || isBetterCandidate(pick, prev) then
          bestByPart.putUnit(key, pick)
      batchIdx += 1

    if bestByPart.isEmpty then return EmptyAdjacentResult
    var bestPrev: CandidatePick = null
    var bestNext: CandidatePick = null
    val it = bestByPart.values().iterator()
    while it.hasNext do
      val pick = it.next()
      val part = pick.part
      if hasAnchorPart && part < anchorPartRaw then
        if bestPrev == null || part > bestPrev.part then bestPrev = pick
      else if part > anchorPartRaw then
        if bestNext == null || part < bestNext.part then bestNext = pick

    new AdjacentSeriesResult(
      hasPrevious = bestPrev != null,
      previousCandidateIndex = if bestPrev != null then bestPrev.candidateIndex else -1,
      previousPartNumber = if bestPrev != null then bestPrev.part else -1,
      hasNext = bestNext != null,
      nextCandidateIndex = if bestNext != null then bestNext.candidateIndex else -1,
      nextPartNumber = if bestNext != null then bestNext.part else -1
    )

  private def pickCandidateTitle(
      pretty: String,
      english: String,
      fallback: String
  ): String =
    if !CharScan.isBlank(pretty) then pretty
    else if !CharScan.isBlank(english) then english
    else CharScan.nonNull(fallback)

  private def matchedCandidatePartOrAbsent(
      title: String,
      curStem: NormalizedStem
  ): Int =
    val parsed = SeriesStemEngine.extractSeriesStemAndPart(title)
    parsed.partNumber match
      case Some(p) => if parsed.seriesStem == curStem then p.raw else Int.MinValue
      case None    => Int.MinValue

  def detectNextPartCandidateIndex(
      currentGalleryId: Int,
      currentTitle: String,
      candidateIds: IArray[Int],
      candidateTitlesPretty: IArray[String],
      candidateTitlesEnglish: IArray[String],
      candidateTitlesFallback: IArray[String]
  ): Int =
    val n = candidateIds.length
    if n == 0 then return -1
    val curParsed = SeriesStemEngine.extractSeriesStemAndPart(CharScan.nonNull(currentTitle))
    val curPart = curParsed.partNumber match
      case Some(p) => p.raw
      case None    => return -1
    if curParsed.seriesStem.length < 3 then return -1
    val targetNext = curPart + 1
    var closestHigherPart = Int.MaxValue
    var closestHigherIdx = -1
    var i = 0
    while i < n do
      if candidateIds(i) != currentGalleryId then
        val title = pickCandidateTitle(
          candidateTitlesPretty(i),
          candidateTitlesEnglish(i),
          candidateTitlesFallback(i)
        )
        val candPart = matchedCandidatePartOrAbsent(title, curParsed.seriesStem)
        if candPart != Int.MinValue then
          if candPart == targetNext then return i
          if candPart > curPart && (closestHigherIdx < 0 || candPart < closestHigherPart) then
            closestHigherPart = candPart
            closestHigherIdx = i
      i += 1
    closestHigherIdx
