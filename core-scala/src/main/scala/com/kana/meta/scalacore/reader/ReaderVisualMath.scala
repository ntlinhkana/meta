package com.kana.meta.scalacore.reader

import com.kana.meta.scalacore.common.SoaGuards
import com.kana.meta.scalacore.discovery.{GalleryBatch, GalleryLanguage, SeriesStemEngine}
import scala.annotation.switch
import scala.collection.mutable
import scala.util.boundary, boundary.break

/*
 * Closed ADTs matching ReaderColorPreset, ReaderBackgroundMode,
 * ReaderSpreadMode, SpreadSliceHalf, and ReaderVirtualSlot in
 * ReaderVisualPolicy.kt.
 */
enum ColorFilterPreset(val storageKey: Int) derives CanEqual:
  case Off extends ColorFilterPreset(0)
  case ScanRescue extends ColorFilterPreset(1)
  case WarmPaper extends ColorFilterPreset(2)
  case NightAmber extends ColorFilterPreset(3)
  case DimSepia extends ColorFilterPreset(4)
  case Grayscale extends ColorFilterPreset(5)
  case Invert extends ColorFilterPreset(6)
  case Custom extends ColorFilterPreset(7)

object ColorFilterPreset:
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

enum BackgroundMode(val storageKey: Int) derives CanEqual:
  case Theme extends BackgroundMode(0)
  case SmartAdaptive extends BackgroundMode(1)
  case PureBlack extends BackgroundMode(2)
  case WarmCream extends BackgroundMode(3)

object BackgroundMode:
  def fromStorageKey(key: Int): BackgroundMode =
    (key: @switch) match
      case 1 => SmartAdaptive
      case 2 => PureBlack
      case 3 => WarmCream
      case _ => Theme

enum CanvasBackgroundSource(val code: Int) derives CanEqual:
  case ThemeCanvas extends CanvasBackgroundSource(0)
  case PureBlack extends CanvasBackgroundSource(1)
  case WarmCream extends CanvasBackgroundSource(2)
  case DetectedPageBg extends CanvasBackgroundSource(3)

enum SpreadMode(val storageKey: Int) derives CanEqual:
  case Single extends SpreadMode(0)
  case Double extends SpreadMode(1)
  case Automatic extends SpreadMode(2)
  case SplitWide extends SpreadMode(3)

object SpreadMode:
  def fromStorageKey(key: Int): SpreadMode =
    (key: @switch) match
      case 1 => Double
      case 2 => Automatic
      case 3 => SplitWide
      case _ => Single

enum SliceHalf(val code: Int) derives CanEqual:
  case LeftHalf extends SliceHalf(1)
  case RightHalf extends SliceHalf(2)

object SliceHalf:
  def fromCode(code: Int): Option[SliceHalf] =
    (code: @switch) match
      case 1 => Some(LeftHalf)
      case 2 => Some(RightHalf)
      case _ => None

enum VirtualSlotKind(val code: Int) derives CanEqual:
  case Single extends VirtualSlotKind(0)
  case DoublePair extends VirtualSlotKind(1)
  case EndContinuity extends VirtualSlotKind(2)

object VirtualSlotKind:
  def fromCode(code: Int): VirtualSlotKind =
    (code: @switch) match
      case 1 => DoublePair
      case 2 => EndContinuity
      case _ => Single

final class VirtualSlotsPlan(
    val slotKinds: Array[Int],
    val firstPageListIndices: Array[Int],
    val secondPageListIndices: Array[Int],
    val firstPageZeroIndices: Array[Int],
    val secondPageZeroIndices: Array[Int],
    val sliceHalfCodes: Array[Int],
    val rtlOrders: Array[Boolean]
)

final case class AdjacentSeriesResult(
    previousCandidateIndex: Int,
    previousPartNumber: Option[Int],
    nextCandidateIndex: Int,
    nextPartNumber: Option[Int]
) derives CanEqual

/*
 * Pure 4x5 ColorMatrix float composition (matching Compose ColorMatrix
 * timesAssign & setToSaturation down to IEEE-754 float ops), adaptive Scan
 * Rescue effectiveWhite whitening, brightness/dimming curves, virtual-slot
 * spread planner, webtoon aspect-ratio detector, and adjacent-series resolver
 * delegating directly to SeriesStemEngine inside :core-scala.
 */
object ReaderVisualMath:

  val DefaultCustomFilterArgb: Int = 0x26ffb74d
  val MinBrightness: Int = -75
  val MaxBrightness: Int = 100
  val MinContrast: Int = -40
  val MaxContrast: Int = 60
  val MinSaturation: Int = -100
  val MaxSaturation: Int = 60
  val MinWarmth: Int = -50
  val MaxWarmth: Int = 50

  val PureBlackArgb: Int = 0xff000000
  val WarmCreamArgb: Int = 0xfff4efe6
  val WindowBrightnessSystemDefault: Float = -1f

  private val EmptyIntArr: Array[Int] = new Array[Int](0)
  private val EmptyBoolArr: Array[Boolean] = new Array[Boolean](0)

  private val EmptySlotsPlan: VirtualSlotsPlan = new VirtualSlotsPlan(
    slotKinds = EmptyIntArr,
    firstPageListIndices = EmptyIntArr,
    secondPageListIndices = EmptyIntArr,
    firstPageZeroIndices = EmptyIntArr,
    secondPageZeroIndices = EmptyIntArr,
    sliceHalfCodes = EmptyIntArr,
    rtlOrders = EmptyBoolArr
  )

  private val EmptyAdjacentResult: AdjacentSeriesResult = AdjacentSeriesResult(
    previousCandidateIndex = -1,
    previousPartNumber = None,
    nextCandidateIndex = -1,
    nextPartNumber = None
  )

  private final class CandidatePick(
      val candidateIndex: Int,
      val galleryId: Int,
      val part: Int,
      val confidence: Double,
      val editionRank: Int
  )

  def isDefaultVisuals(
      preset: ColorFilterPreset,
      brightnessLevel: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int,
      backgroundMode: BackgroundMode
  ): Boolean =
    preset == ColorFilterPreset.Off &&
      brightnessLevel == 0 &&
      contrast == 0 &&
      saturation == 0 &&
      warmth == 0 &&
      backgroundMode == BackgroundMode.Theme

  def normalizeDisplayParamsIntArray(raw: IArray[Int]): Array[Int] =
    if raw.length < 7 then
      Array(
        ColorFilterPreset.Off.storageKey,
        DefaultCustomFilterArgb,
        0,
        0,
        0,
        0,
        BackgroundMode.Theme.storageKey
      )
    else
      Array(
        ColorFilterPreset.fromStorageKey(raw(0)).storageKey,
        raw(1),
        SoaGuards.clampInt(raw(2), MinBrightness, MaxBrightness),
        SoaGuards.clampInt(raw(3), MinContrast, MaxContrast),
        SoaGuards.clampInt(raw(4), MinSaturation, MaxSaturation),
        SoaGuards.clampInt(raw(5), MinWarmth, MaxWarmth),
        BackgroundMode.fromStorageKey(raw(6)).storageKey
      )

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
    Array(
      r + sat, g,       b,       0f, 0f,
      r,       g + sat, b,       0f, 0f,
      r,       g,       b + sat, 0f, 0f,
      0f,      0f,      0f,      1f, 0f
    )

  def buildPresetColorMatrix(preset: ColorFilterPreset, customArgb: Int): Array[Float] =
    preset match
      case ColorFilterPreset.Off =>
        null

      case ColorFilterPreset.ScanRescue =>
        val blackPoint = 30f
        val whitePoint = 231f
        val scale = 255f / (whitePoint - blackPoint)
        val offset = -blackPoint * scale
        Array(
          scale, 0f,    0f,    0f, offset,
          0f,    scale, 0f,    0f, offset,
          0f,    0f,    scale, 0f, offset,
          0f,    0f,    0f,    1f, 0f
        )

      case ColorFilterPreset.WarmPaper =>
        Array(
          1.00f, 0f,     0f,     0f, 0f,
          0f,    0.955f, 0f,     0f, 0f,
          0f,    0f,     0.865f, 0f, 0f,
          0f,    0f,     0f,     1f, 0f
        )

      case ColorFilterPreset.NightAmber =>
        Array(
          0.96f, 0f,    0f,    0f, 0f,
          0f,    0.80f, 0f,    0f, 0f,
          0f,    0f,    0.56f, 0f, 0f,
          0f,    0f,    0f,    1f, 0f
        )

      case ColorFilterPreset.DimSepia =>
        Array(
          0.358f, 0.704f, 0.136f, 0f, -8f,
          0.299f, 0.587f, 0.114f, 0f, -10f,
          0.239f, 0.469f, 0.091f, 0f, -14f,
          0f,     0f,     0f,     1f, 0f
        )

      case ColorFilterPreset.Grayscale =>
        buildSaturationMatrix(0f)

      case ColorFilterPreset.Invert =>
        Array(
          -1f, 0f,  0f,  0f, 255f,
          0f,  -1f, 0f,  0f, 255f,
          0f,  0f,  -1f, 0f, 255f,
          0f,  0f,  0f,  1f, 0f
        )

      case ColorFilterPreset.Custom =>
        val a = ((customArgb >>> 24) & 0xff).toFloat / 255f
        if a <= 0.01f then null
        else
          val r = ((customArgb >>> 16) & 0xff).toFloat
          val g = ((customArgb >>> 8) & 0xff).toFloat
          val b = (customArgb & 0xff).toFloat
          val keep = SoaGuards.clampFloat(1f - a * 0.65f, 0.35f, 1f)
          val boost = a * 0.65f
          Array(
            keep, 0f,   0f,   0f, r * boost,
            0f,   keep, 0f,   0f, g * boost,
            0f,   0f,   keep, 0f, b * boost,
            0f,   0f,   0f,   1f, 0f
          )

  def buildToneColorMatrix(contrast: Int, saturation: Int, warmth: Int): Array[Float] =
    val c = SoaGuards.clampInt(contrast, MinContrast, MaxContrast)
    val s = SoaGuards.clampInt(saturation, MinSaturation, MaxSaturation)
    val w = SoaGuards.clampInt(warmth, MinWarmth, MaxWarmth)
    if c == 0 && s == 0 && w == 0 then null
    else
      var combined: Array[Float] = null
      if c != 0 then
        val factor = 1f + (c.toFloat / 100f)
        val offset = 127.5f * (1f - factor)
        combined = Array(
          factor, 0f,     0f,     0f, offset,
          0f,     factor, 0f,     0f, offset,
          0f,     0f,     factor, 0f, offset,
          0f,     0f,     0f,     1f, 0f
        )
      if s != 0 then
        val sFactor = SoaGuards.clampFloat(1f + s.toFloat / 100f, 0f, 1.60f)
        val satMat = buildSaturationMatrix(sFactor)
        combined =
          if combined != null then concatenateColorMatrices(combined, satMat)
          else satMat
      if w != 0 then
        val t = w.toFloat / 50f
        val rScale: Float = if t > 0f then 1f + 0.14f * t else 1f + 0.16f * t
        val gScale: Float = if t > 0f then 1f + 0.03f * t else 1f + 0.02f * t
        val bScale: Float = if t > 0f then 1f - 0.24f * t else 1f - 0.14f * t
        val warmthMat = Array(
          rScale, 0f,     0f,     0f, 0f,
          0f,     gScale, 0f,     0f, 0f,
          0f,     0f,     bScale, 0f, 0f,
          0f,     0f,     0f,     1f, 0f
        )
        combined =
          if combined != null then concatenateColorMatrices(combined, warmthMat)
          else warmthMat
      combined

  def buildDisplayColorMatrix(
      preset: ColorFilterPreset,
      customArgb: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    val presetMat = buildPresetColorMatrix(preset, customArgb)
    val toneMat = buildToneColorMatrix(contrast, saturation, warmth)
    if presetMat != null && toneMat != null then concatenateColorMatrices(presetMat, toneMat)
    else if presetMat != null then presetMat
    else toneMat

  def buildAdaptiveScanRescueMatrix(blackPoint: Int, whitePoint: Int): Array[Float] =
    val bp = SoaGuards.clampInt(blackPoint, 0, 255)
    val wp = SoaGuards.clampInt(whitePoint, bp, 255)
    val span = wp - bp
    if span < 28 then null
    else if bp <= 14 && wp >= 242 then null
    else
      val effectiveBlack: Float =
        if wp < 120 then SoaGuards.clampFloat(bp.toFloat * 0.85f, 0f, 24f)
        else SoaGuards.clampFloat(bp.toFloat * 0.85f, 0f, 68f)
      val effectiveWhite: Float =
        if wp < 120 then
          val wpf = wp.toFloat
          if wpf >= 185f then wpf else 185f
        else
          val wpf = wp.toFloat
          SoaGuards.clampFloat(wpf - (255f - wpf) * 0.08f, effectiveBlack + 28f, 255f)
      val diff = effectiveWhite - effectiveBlack
      val denom = if diff >= 80f then diff else 80f
      val scale = SoaGuards.clampFloat(255f / denom, 1.0f, 1.85f)
      if scale <= 1.03f && effectiveBlack <= 4f then null
      else
        val offset = -effectiveBlack * scale
        Array(
          scale, 0f,    0f,    0f, offset,
          0f,    scale, 0f,    0f, offset,
          0f,    0f,    scale, 0f, offset,
          0f,    0f,    0f,    1f, 0f
        )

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
    if adaptive != null then
      if tone != null then concatenateColorMatrices(adaptive, tone)
      else adaptive
    else if preset == ColorFilterPreset.ScanRescue then
      tone
    else
      buildDisplayColorMatrix(preset, customArgb, contrast, saturation, warmth)

  def buildPreviewBrightnessColorMatrix(
      preset: ColorFilterPreset,
      customArgb: Int,
      brightnessLevel: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    val base = buildDisplayColorMatrix(preset, customArgb, contrast, saturation, warmth)
    if brightnessLevel > 0 then
      val f = SoaGuards.clampInt(brightnessLevel, 0, MaxBrightness).toFloat / 100f
      val gain = 1f + f * 0.28f
      val lift = f * 14f
      val brightnessMat = Array(
        gain, 0f,   0f,   0f, lift,
        0f,   gain, 0f,   0f, lift,
        0f,   0f,   gain, 0f, lift,
        0f,   0f,   0f,   1f, 0f
      )
      if base != null then concatenateColorMatrices(base, brightnessMat)
      else brightnessMat
    else base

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

  def resolveCanvasBackgroundSource(
      mode: BackgroundMode,
      isAmoledTheme: Boolean,
      hasDetectedPageBg: Boolean
  ): CanvasBackgroundSource =
    mode match
      case BackgroundMode.Theme =>
        if isAmoledTheme then CanvasBackgroundSource.PureBlack
        else CanvasBackgroundSource.ThemeCanvas
      case BackgroundMode.PureBlack =>
        CanvasBackgroundSource.PureBlack
      case BackgroundMode.WarmCream =>
        CanvasBackgroundSource.WarmCream
      case BackgroundMode.SmartAdaptive =>
        if hasDetectedPageBg then CanvasBackgroundSource.DetectedPageBg
        else if isAmoledTheme then CanvasBackgroundSource.PureBlack
        else CanvasBackgroundSource.ThemeCanvas

  def resolveCanvasBackgroundArgb(
      mode: BackgroundMode,
      isAmoledTheme: Boolean,
      themeCanvasArgb: Int,
      hasDetectedPageBg: Boolean,
      detectedPageBgArgb: Int
  ): Int =
    resolveCanvasBackgroundSource(mode, isAmoledTheme, hasDetectedPageBg) match
      case CanvasBackgroundSource.ThemeCanvas    => themeCanvasArgb
      case CanvasBackgroundSource.PureBlack      => PureBlackArgb
      case CanvasBackgroundSource.WarmCream      => WarmCreamArgb
      case CanvasBackgroundSource.DetectedPageBg => detectedPageBgArgb

  def shouldAutoDetectWebtoon(pageWidths: IArray[Int], pageHeights: IArray[Int]): Boolean =
    val count = pageWidths.length
    if count < 3 then false
    else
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

  private def containsIntFlag(flags: IArray[Int], flagSet: mutable.HashSet[Int], target: Int): Boolean =
    if flagSet != null then flagSet.contains(target)
    else if flags.isEmpty then false
    else
      boundary:
        var i = 0
        while i < flags.length do
          if flags(i) == target then break(true)
          i += 1
        false

  private inline def isWideRatio(width: Int, height: Int, thresholdPct: Long): Boolean =
    width > 0 && height > 0 && width.toLong * 100L >= height.toLong * thresholdPct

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
    if n == 0 then EmptySlotsPlan
    else
      val effectiveMode = spreadMode match
        case SpreadMode.Automatic =>
          if isLandscapeViewport then SpreadMode.Double else SpreadMode.Single
        case SpreadMode.Single    => SpreadMode.Single
        case SpreadMode.Double    => SpreadMode.Double
        case SpreadMode.SplitWide => SpreadMode.SplitWide

      val wideSet: mutable.HashSet[Int] =
        if widePageFlags.length > 4 then
          val hs = new mutable.HashSet[Int](widePageFlags.length * 2, mutable.HashSet.defaultLoadFactor)
          var wi = 0
          while wi < widePageFlags.length do
            val _ = hs.add(widePageFlags(wi))
            wi += 1
          hs
        else null

      /* Worst case: SplitWide splits every page into 2 slots + 1 continuity slot */
      val maxCap =
        (effectiveMode match
          case SpreadMode.SplitWide => n * 2
          case SpreadMode.Single | SpreadMode.Double | SpreadMode.Automatic => n
        ) + (if appendContinuitySlot then 1 else 0)

      val kinds = new Array[Int](maxCap)
      val firstList = new Array[Int](maxCap)
      val secondList = new Array[Int](maxCap)
      val firstZero = new Array[Int](maxCap)
      val secondZero = new Array[Int](maxCap)
      val sliceCodes = new Array[Int](maxCap)
      val rtlFlags = new Array[Boolean](maxCap)
      var outLen = 0

      def emitSingle(listIdx: Int, pageZero: Int, sliceCode: Int): Unit =
        kinds(outLen) = VirtualSlotKind.Single.code
        firstList(outLen) = listIdx
        secondList(outLen) = -1
        firstZero(outLen) = pageZero
        secondZero(outLen) = -1
        sliceCodes(outLen) = sliceCode
        rtlFlags(outLen) = false
        outLen += 1

      def emitDouble(listA: Int, pageA: Int, listB: Int, pageB: Int, rtl: Boolean): Unit =
        kinds(outLen) = VirtualSlotKind.DoublePair.code
        firstList(outLen) = listA
        secondList(outLen) = listB
        firstZero(outLen) = pageA
        secondZero(outLen) = pageB
        sliceCodes(outLen) = 0
        rtlFlags(outLen) = rtl
        outLen += 1

      effectiveMode match
        case SpreadMode.Single =>
          var i = 0
          while i < n do
            emitSingle(i, pageIndices(i), 0)
            i += 1

        case SpreadMode.SplitWide =>
          val firstHalfCode = if useRtl then SliceHalf.RightHalf.code else SliceHalf.LeftHalf.code
          val secondHalfCode = if useRtl then SliceHalf.LeftHalf.code else SliceHalf.RightHalf.code
          var i = 0
          while i < n do
            val pIdx = pageIndices(i)
            val isWide =
              isWideRatio(pageWidths(i), pageHeights(i), 118L) ||
                containsIntFlag(widePageFlags, wideSet, pIdx)
            if isWide then
              emitSingle(i, pIdx, firstHalfCode)
              emitSingle(i, pIdx, secondHalfCode)
            else
              emitSingle(i, pIdx, 0)
            i += 1

        case SpreadMode.Double | SpreadMode.Automatic =>
          var i = 0
          while i < n do
            val curIdx = pageIndices(i)
            val curIsWide =
              isWideRatio(pageWidths(i), pageHeights(i), 115L) ||
                containsIntFlag(widePageFlags, wideSet, curIdx)
            if (i == 0 && coverAsSingle) || curIsWide || i + 1 >= n then
              emitSingle(i, curIdx, 0)
              i += 1
            else
              val nextIdx = pageIndices(i + 1)
              val nextIsWide =
                isWideRatio(pageWidths(i + 1), pageHeights(i + 1), 115L) ||
                  containsIntFlag(widePageFlags, wideSet, nextIdx)
              if nextIsWide then
                emitSingle(i, curIdx, 0)
                i += 1
              else
                emitDouble(i, curIdx, i + 1, nextIdx, useRtl)
                i += 2

      if appendContinuitySlot then
        kinds(outLen) = VirtualSlotKind.EndContinuity.code
        firstList(outLen) = -1
        secondList(outLen) = -1
        firstZero(outLen) = -1
        secondZero(outLen) = -1
        sliceCodes(outLen) = 0
        rtlFlags(outLen) = false
        outLen += 1

      if outLen == maxCap then
        new VirtualSlotsPlan(kinds, firstList, secondList, firstZero, secondZero, sliceCodes, rtlFlags)
      else
        new VirtualSlotsPlan(
          slotKinds = java.util.Arrays.copyOf(kinds, outLen),
          firstPageListIndices = java.util.Arrays.copyOf(firstList, outLen),
          secondPageListIndices = java.util.Arrays.copyOf(secondList, outLen),
          firstPageZeroIndices = java.util.Arrays.copyOf(firstZero, outLen),
          secondPageZeroIndices = java.util.Arrays.copyOf(secondZero, outLen),
          sliceHalfCodes = java.util.Arrays.copyOf(sliceCodes, outLen),
          rtlOrders = java.util.Arrays.copyOf(rtlFlags, outLen)
        )

  def slotIndexForPageZero(
      slotKinds: IArray[Int],
      firstPageZeroIndices: IArray[Int],
      secondPageZeroIndices: IArray[Int],
      sliceHalfCodes: IArray[Int],
      pageZero: Int,
      preferredSliceHalf: Option[SliceHalf]
  ): Int =
    val len = slotKinds.length
    if len == 0 then 0
    else
      val prefCode = preferredSliceHalf match
        case Some(h) => h.code
        case None    => 0
      boundary:
        var fallbackIdx = -1
        var idx = 0
        while idx < len do
          VirtualSlotKind.fromCode(slotKinds(idx)) match
            case VirtualSlotKind.Single =>
              if firstPageZeroIndices(idx) == pageZero then
                if prefCode == 0 || sliceHalfCodes(idx) == prefCode then break(idx)
                if fallbackIdx < 0 then fallbackIdx = idx
            case VirtualSlotKind.DoublePair =>
              if firstPageZeroIndices(idx) == pageZero || secondPageZeroIndices(idx) == pageZero then
                break(idx)
            case VirtualSlotKind.EndContinuity =>
              ()
          idx += 1
        if fallbackIdx >= 0 then break(fallbackIdx)
        var back = len - 1
        while back >= 0 do
          VirtualSlotKind.fromCode(slotKinds(back)) match
            case VirtualSlotKind.Single | VirtualSlotKind.DoublePair => break(back)
            case VirtualSlotKind.EndContinuity                       => back -= 1
        0

  private def isKotlinBlank(s: String): Boolean =
    if s == null || s.isEmpty then true
    else
      boundary:
        var i = 0
        while i < s.length do
          val c = s.charAt(i)
          if !Character.isWhitespace(c) && !Character.isSpaceChar(c) then break(false)
          i += 1
        true

  private inline def isConcreteLanguage(lang: GalleryLanguage): Boolean =
    lang match
      case GalleryLanguage.English | GalleryLanguage.Chinese | GalleryLanguage.Japanese => true
      case GalleryLanguage.All | GalleryLanguage.Unknown                                => false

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
    if batch.count <= 1 then EmptyAdjacentResult
    else
      val anchorPartOpt = SeriesStemEngine.extractBestPartNumber(
        titleJapanese = batch.titleJp(0),
        titlePretty = batch.titlePretty(0),
        titleEnglish = batch.titleEn(0)
      )
      val anchorLang = batch.languageAt(0)
      val hasAnchorLang = isConcreteLanguage(anchorLang)
      val hasUserLang = isConcreteLanguage(preferredLanguage)
      val anchorId = batch.ids(0)
      val anchorFolder = batch.folderPathAt(0)
      val anchorFolderNonBlank = !isKotlinBlank(anchorFolder)

      val offlineSet: mutable.HashSet[Int] =
        if offlineIds.length > 4 then
          val hs = new mutable.HashSet[Int](offlineIds.length * 2, mutable.HashSet.defaultLoadFactor)
          var oi = 0
          while oi < offlineIds.length do
            val _ = hs.add(offlineIds(oi))
            oi += 1
          hs
        else null

      def isBetter(cand: CandidatePick, cur: CandidatePick): Boolean =
        val r = cand.editionRank - cur.editionRank
        if r != 0 then r > 0
        else
          val c = java.lang.Double.compare(cand.confidence, cur.confidence)
          if c != 0 then c > 0
          else cand.galleryId > cur.galleryId

      val bestByPart = new mutable.HashMap[Int, CandidatePick]()
      var batchIdx = 1
      while batchIdx < batch.count do
        val candId = batch.ids(batchIdx)
        val sameId = anchorId > 0 && candId == anchorId
        val sameFolder = anchorFolderNonBlank && batch.folderPathAt(batchIdx) == anchorFolder
        if !sameId && !sameFolder then
          val matchRes = SeriesStemEngine.matchSeriesSiblingAt(batch, 0, batchIdx)
          if matchRes.isSeries then
            matchRes.candidatePart match
              case Some(cp) =>
                val candPart = cp.raw
                val samePart = anchorPartOpt match
                  case Some(ap) => ap.raw == candPart
                  case None     => false
                if !samePart then
                  val candLang = batch.languageAt(batchIdx)
                  var rank = 0
                  if hasAnchorLang && candLang == anchorLang then rank += 8
                  if hasUserLang && candLang == preferredLanguage then rank += 4
                  if batch.isLocalAt(batchIdx) || containsIntFlag(offlineIds, offlineSet, candId) then
                    rank += 2
                  val pick = new CandidatePick(
                    candidateIndex = batchIdx - 1,
                    galleryId = candId,
                    part = candPart,
                    confidence = matchRes.confidence.raw,
                    editionRank = rank
                  )
                  bestByPart.get(candPart) match
                    case None =>
                      val _ = bestByPart.put(candPart, pick)
                    case Some(prev) =>
                      if isBetter(pick, prev) then
                        val _ = bestByPart.put(candPart, pick)
              case None => ()
        batchIdx += 1

      if bestByPart.isEmpty then EmptyAdjacentResult
      else
        var bestPrev: CandidatePick = null
        var bestNext: CandidatePick = null
        val hasAnchorPart = anchorPartOpt.isDefined
        val effectiveAnchorPart = anchorPartOpt match
          case Some(ap) => ap.raw
          case None     => 1

        val it = bestByPart.iterator
        while it.hasNext do
          val (part, pick) = it.next()
          if hasAnchorPart && part < effectiveAnchorPart then
            if bestPrev == null || part > bestPrev.part then bestPrev = pick
          else if part > effectiveAnchorPart then
            if bestNext == null || part < bestNext.part then bestNext = pick

        AdjacentSeriesResult(
          previousCandidateIndex = if bestPrev != null then bestPrev.candidateIndex else -1,
          previousPartNumber = if bestPrev != null then Some(bestPrev.part) else None,
          nextCandidateIndex = if bestNext != null then bestNext.candidateIndex else -1,
          nextPartNumber = if bestNext != null then Some(bestNext.part) else None
        )

  def detectNextPartCandidateIndex(
      currentGalleryId: Int,
      currentTitle: String,
      candidateIds: IArray[Int],
      candidateTitlesPretty: IArray[String],
      candidateTitlesEnglish: IArray[String],
      candidateTitlesFallback: IArray[String]
  ): Int =
    val n = candidateIds.length
    if n == 0 then -1
    else
      val curParsed = SeriesStemEngine.extractSeriesStemAndPart(
        if currentTitle == null then "" else currentTitle
      )
      curParsed.partNumber match
        case None => -1
        case Some(curPartNum) =>
          if curParsed.seriesStem.length < 3 then -1
          else
            val curPart = curPartNum.raw
            val targetNext = curPart + 1
            boundary:
              var closestHigherPart = Int.MaxValue
              var closestHigherIdx = -1
              var i = 0
              while i < n do
                if candidateIds(i) != currentGalleryId then
                  val pretty = candidateTitlesPretty(i)
                  val titleToParse =
                    if !isKotlinBlank(pretty) then pretty
                    else
                      val eng = candidateTitlesEnglish(i)
                      if !isKotlinBlank(eng) then eng
                      else
                        val fb = candidateTitlesFallback(i)
                        if fb == null then "" else fb
                  val parsed = SeriesStemEngine.extractSeriesStemAndPart(titleToParse)
                  parsed.partNumber match
                    case Some(candPartNum) =>
                      val candPart = candPartNum.raw
                      if parsed.seriesStem == curParsed.seriesStem then
                        if candPart == targetNext then break(i)
                        else if candPart > curPart && (closestHigherIdx < 0 || candPart < closestHigherPart) then
                          closestHigherPart = candPart
                          closestHigherIdx = i
                    case None => ()
                i += 1
              closestHigherIdx
