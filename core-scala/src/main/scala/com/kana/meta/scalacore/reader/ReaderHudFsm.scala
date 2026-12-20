package com.kana.meta.scalacore.reader

import scala.annotation.switch

/*
 * Strictly closed HUD visibility mode making the illegal
 * (!topBarVisible && bottomBarVisible) combination unrepresentable by
 * construction:
 *   0 = Hidden  (top=false, bottom=false, cornerPill=true,  immersive=true)
 *   1 = TopOnly (top=true,  bottom=false, cornerPill=false, immersive=false)
 *   2 = Both    (top=true,  bottom=true,  cornerPill=false, immersive=false)
 */
enum HudVisibilityMode(val code: Int) derives CanEqual:
  case Hidden extends HudVisibilityMode(0)
  case TopOnly extends HudVisibilityMode(1)
  case Both extends HudVisibilityMode(2)

object HudVisibilityMode:
  def fromCode(code: Int): HudVisibilityMode =
    (code: @switch) match
      case 0 => Hidden
      case 1 => TopOnly
      case _ => Both

/*
 * Strict 120Hz zero-allocation HUD scroll state machine with 100% behavioral
 * parity with ReaderHudScrollStateMachine.kt. Every state transition operates
 * purely on a bit-packed primitive Long with ZERO heap allocations per frame.
 */
object ReaderHudFsm:

  final val VisHidden: Int = 0
  final val VisTopOnly: Int = 1
  final val VisBoth: Int = 2

  /*
   * Bit layout of PackedHudState (4 bits used, bits 4..63 = 0):
   *   bits 0..1 (mask 0x3L): visMode         (0=Hidden, 1=TopOnly, 2=Both)
   *   bit  2    (mask 0x4L): inTopSpacerZone (0=false, 1=true; always 0 if !webtoonMode)
   *   bit  3    (mask 0x8L): webtoonMode     (0=false, 1=true)
   */
  opaque type PackedHudState = Long

  object PackedHudState:
    final val VisMask: Long = 0x3L
    final val TopSpacerBit: Long = 0x4L
    final val WebtoonBit: Long = 0x8L
    final val ClearVisMask: Long = -4L

    /* Default constructor state: webtoonMode=false, inTopSpacerZone=false, Both(2) */
    inline def DefaultInitial: PackedHudState = 2L

    given CanEqual[PackedHudState, PackedHudState] = CanEqual.derived

    inline def fromRaw(bits: Long): PackedHudState = bits

    inline def pack(
        webtoonMode: Boolean,
        inTopSpacerZone: Boolean,
        visMode: Int
    ): PackedHudState =
      val safeVis =
        if visMode <= 0 then 0L
        else if visMode == 1 then 1L
        else 2L
      val webBits = if webtoonMode then WebtoonBit else 0L
      val spacerBits = if webtoonMode && inTopSpacerZone then TopSpacerBit else 0L
      webBits | spacerBits | safeVis

    inline def packFlags(
        webtoonMode: Boolean,
        inTopSpacerZone: Boolean,
        topBarVisible: Boolean,
        bottomBarVisible: Boolean
    ): PackedHudState =
      val visMode =
        if bottomBarVisible then VisBoth
        else if topBarVisible then VisTopOnly
        else VisHidden
      pack(webtoonMode, inTopSpacerZone, visMode)

    extension (s: PackedHudState)
      inline def raw: Long = s
      inline def visModeCode: Int =
        val v = (s & VisMask).toInt
        if v >= 2 then 2 else v
      inline def visibilityMode: HudVisibilityMode =
        HudVisibilityMode.fromCode(visModeCode)
      inline def webtoonMode: Boolean = (s & WebtoonBit) != 0L
      inline def inTopSpacerZone: Boolean = (s & TopSpacerBit) != 0L
      inline def topBarVisible: Boolean = (s & VisMask) != 0L
      inline def bottomBarVisible: Boolean = (s & VisMask) >= 2L
      inline def cornerPillVisible: Boolean = (s & VisMask) == 0L
      inline def immersiveSystemBars: Boolean = (s & VisMask) == 0L
      inline def isFullyHidden: Boolean = (s & VisMask) == 0L

      inline def withVisMode(visMode: Int): PackedHudState =
        val safeVis =
          if visMode <= 0 then 0L
          else if visMode == 1 then 1L
          else 2L
        (s & ClearVisMask) | safeVis

  inline def init: PackedHudState =
    PackedHudState.DefaultInitial

  inline def reset(isWebtoon: Boolean, startsInTopSpacer: Boolean): PackedHudState =
    PackedHudState.pack(
      webtoonMode = isWebtoon,
      inTopSpacerZone = isWebtoon && startsInTopSpacer,
      visMode = VisBoth
    )

  inline def onReadingModeChanged(isWebtoon: Boolean, startsInTopSpacer: Boolean): PackedHudState =
    reset(isWebtoon, startsInTopSpacer)

  inline def onWebtoonDragPastThreshold(
      state: PackedHudState,
      isDragging: Boolean,
      suppressed: Boolean
  ): PackedHudState =
    if !PackedHudState.webtoonMode(state) || !isDragging || suppressed then state
    else if PackedHudState.inTopSpacerZone(state) then PackedHudState.withVisMode(state)(VisTopOnly)
    else PackedHudState.withVisMode(state)(VisHidden)

  inline def onSpacerZoneChanged(
      state: PackedHudState,
      nowInSpacerZone: Boolean,
      isUserDragging: Boolean,
      suppressed: Boolean
  ): PackedHudState =
    if !PackedHudState.webtoonMode(state) || nowInSpacerZone == PackedHudState.inTopSpacerZone(state) then state
    else if !nowInSpacerZone then
      val cleared: PackedHudState =
        PackedHudState.fromRaw(PackedHudState.raw(state) & ~PackedHudState.TopSpacerBit)
      if !suppressed && (!PackedHudState.bottomBarVisible(state) || isUserDragging) then
        PackedHudState.withVisMode(cleared)(VisHidden)
      else cleared
    else
      val entered: PackedHudState =
        PackedHudState.fromRaw(PackedHudState.raw(state) | PackedHudState.TopSpacerBit)
      if PackedHudState.visModeCode(state) == VisHidden then
        PackedHudState.withVisMode(entered)(VisTopOnly)
      else entered

  inline def onCenterImageTapped(state: PackedHudState): PackedHudState =
    if !PackedHudState.bottomBarVisible(state) then PackedHudState.withVisMode(state)(VisBoth)
    else if PackedHudState.webtoonMode(state) && PackedHudState.inTopSpacerZone(state) then
      PackedHudState.withVisMode(state)(VisTopOnly)
    else PackedHudState.withVisMode(state)(VisHidden)

  inline def onHideButtonClicked(state: PackedHudState): PackedHudState =
    if PackedHudState.webtoonMode(state) && PackedHudState.inTopSpacerZone(state) then
      PackedHudState.withVisMode(state)(VisTopOnly)
    else PackedHudState.withVisMode(state)(VisHidden)

  inline def onCornerPillTapped(state: PackedHudState): PackedHudState =
    PackedHudState.withVisMode(state)(VisBoth)

  inline def onExplicitShow(state: PackedHudState): PackedHudState =
    onCornerPillTapped(state)

  inline def onExplicitHide(state: PackedHudState): PackedHudState =
    onHideButtonClicked(state)

  inline def onPagerDragStarted(state: PackedHudState, suppressed: Boolean): PackedHudState =
    if PackedHudState.webtoonMode(state) || suppressed then state
    else PackedHudState.withVisMode(state)(VisHidden)

  inline def isInTopSpacerZone(
      firstVisibleIndex: Int,
      firstVisibleScrollOffsetPx: Int,
      measuredTopBarHeightPx: Int
  ): Boolean =
    if measuredTopBarHeightPx <= 0 || firstVisibleIndex != 0 then false
    else firstVisibleScrollOffsetPx < measuredTopBarHeightPx
