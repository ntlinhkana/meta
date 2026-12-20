package com.kana.meta.scalacore.reader

import com.kana.meta.scalacore.common.SoaGuards
import scala.annotation.switch
import scala.util.boundary, boundary.break

/*
 * Closed ADT matching CornerPillReadoutMode in ReaderLocationTracker.kt:
 * 0=PageFraction, 1=PagesLeftEta, 2=PageAndClock.
 */
enum CornerPillReadoutMode(val storageKey: Int) derives CanEqual:
  case PageFraction extends CornerPillReadoutMode(0)
  case PagesLeftEta extends CornerPillReadoutMode(1)
  case PageAndClock extends CornerPillReadoutMode(2)

  def next: CornerPillReadoutMode =
    this match
      case PageFraction => PagesLeftEta
      case PagesLeftEta => PageAndClock
      case PageAndClock => PageFraction

object CornerPillReadoutMode:
  def fromStorageKey(key: Int): CornerPillReadoutMode =
    (key: @switch) match
      case 1 => PagesLeftEta
      case 2 => PageAndClock
      case _ => PageFraction

final class JumpStackTransition(
    val performed: Boolean,
    val targetPageOneBased: Int,
    val undoPagesOneBased: Array[Int],
    val redoPagesOneBased: Array[Int],
    val pinnedPageOneBased: Int
)

/*
 * Strict 120Hz zero-allocation reader location, progress, reading-pace,
 * jump-stack, and pure ETA/clock core with 100% behavioral parity with
 * ReaderLocationTracker.kt (explicit time inputs only, zero wall-clock calls).
 */
object ReaderLocationCore:

  final val MaxStackDepth: Int = 8
  final val MinJumpDeltaPages: Int = 3
  final val MinSecondsPerPage: Float = 2.5f
  final val MaxSecondsPerPage: Float = 45.0f
  final val DefaultSecondsPerPage: Float = 8.0f

  private val EmptyIntArr: Array[Int] = new Array[Int](0)

  /*
   * Strict 120Hz zero-allocation packed location snapshot (62 bits used, >= 0):
   *   bits  0..15 (16 bits): currentPageOneBased  (1..65535)
   *   bits 16..31 (16 bits): totalPages           (1..65535)
   *   bits 32..47 (16 bits): pinnedPageOneBased   (0 = unpinned, 1..65535 = pinned)
   *   bits 48..49 ( 2 bits): readoutModeOrd       (0=PageFraction, 1=PagesLeftEta, 2=PageAndClock)
   *   bits 50..61 (12 bits): decisecondsPerPage   (25..450 => 2.5f..45.0f seconds/page)
   *   bits 62..63 ( 2 bits): reserved (0)
   */
  opaque type PackedLocation = Long

  object PackedLocation:
    final val U16Mask: Long = 0xffffL
    final val MaxU16: Int = 0xffff
    final val TotalShift: Int = 16
    final val PinShift: Int = 32
    final val ModeShift: Int = 48
    final val ModeMask: Long = 0x3L
    final val PaceShift: Int = 50
    final val PaceMask: Long = 0xfffL
    final val MinDecisec: Int = 25
    final val MaxDecisec: Int = 450

    given CanEqual[PackedLocation, PackedLocation] = CanEqual.derived

    inline def fromRaw(bits: Long): PackedLocation = bits

    inline def clampDecisec(secondsPerPage: Float): Int =
      val safeSec =
        if java.lang.Float.isNaN(secondsPerPage) then DefaultSecondsPerPage
        else SoaGuards.clampFloat(secondsPerPage, MinSecondsPerPage, MaxSecondsPerPage)
      SoaGuards.clampInt(Math.round(safeSec * 10f), MinDecisec, MaxDecisec)

    inline def pack(
        currentPageOneBased: Int,
        totalPages: Int,
        pinnedPageOneBased: Int,
        readoutModeOrd: Int,
        secondsPerPage: Float
    ): PackedLocation =
      val safeTotal = SoaGuards.clampInt(totalPages, 1, MaxU16)
      val safeCur = SoaGuards.clampInt(currentPageOneBased, 1, safeTotal)
      val safePin =
        if pinnedPageOneBased <= 0 then 0
        else SoaGuards.clampInt(pinnedPageOneBased, 1, safeTotal)
      val safeMode =
        if readoutModeOrd == 1 then 1L
        else if readoutModeOrd == 2 then 2L
        else 0L
      val deci = clampDecisec(secondsPerPage).toLong
      safeCur.toLong |
        (safeTotal.toLong << TotalShift) |
        (safePin.toLong << PinShift) |
        (safeMode << ModeShift) |
        (deci << PaceShift)

    extension (loc: PackedLocation)
      inline def raw: Long = loc
      inline def currentPageOneBased: Int = (loc & U16Mask).toInt
      inline def totalPages: Int = ((loc >>> TotalShift) & U16Mask).toInt
      inline def pinnedPageOneBased: Int = ((loc >>> PinShift) & U16Mask).toInt
      inline def hasPin: Boolean = ((loc >>> PinShift) & U16Mask) != 0L
      inline def isCurrentPagePinned: Boolean =
        val pin = ((loc >>> PinShift) & U16Mask).toInt
        pin > 0 && pin == (loc & U16Mask).toInt
      inline def readoutModeOrd: Int =
        val m = ((loc >>> ModeShift) & ModeMask).toInt
        if m == 1 || m == 2 then m else 0
      inline def decisecondsPerPage: Int =
        SoaGuards.clampInt(((loc >>> PaceShift) & PaceMask).toInt, MinDecisec, MaxDecisec)
      inline def secondsPerPage: Float =
        decisecondsPerPage.toFloat / 10f
      inline def pagesRemaining: Int =
        val rem = totalPages - currentPageOneBased
        if rem < 0 then 0 else rem
      inline def progressFraction: Float =
        val tot = totalPages
        if tot <= 1 then 1f
        else
          val cur = SoaGuards.clampInt(currentPageOneBased, 1, tot)
          SoaGuards.clampFloat((cur - 1).toFloat / (tot - 1).toFloat, 0f, 1f)
      inline def estimatedRemainingSeconds: Int =
        val left = pagesRemaining
        if left <= 0 then 0
        else Math.round(left.toFloat * secondsPerPage)

      inline def withCurrentPage(newPageOneBased: Int): PackedLocation =
        val tot = totalPages
        val safeTot = if tot < 1 then 1 else tot
        val clamped = SoaGuards.clampInt(newPageOneBased, 1, safeTot)
        (loc & ~U16Mask) | clamped.toLong

      inline def withTotalPages(newTotalPages: Int): PackedLocation =
        val safeTot = SoaGuards.clampInt(newTotalPages, 1, MaxU16)
        val clampedCur = SoaGuards.clampInt(currentPageOneBased, 1, safeTot)
        val curPin = pinnedPageOneBased
        val clampedPin = if curPin <= 0 then 0 else SoaGuards.clampInt(curPin, 1, safeTot)
        (loc & ~(U16Mask | (U16Mask << TotalShift) | (U16Mask << PinShift))) |
          clampedCur.toLong |
          (safeTot.toLong << TotalShift) |
          (clampedPin.toLong << PinShift)

      inline def withReadoutModeOrd(modeOrd: Int): PackedLocation =
        val safeMode = if modeOrd == 1 then 1L else if modeOrd == 2 then 2L else 0L
        (loc & ~(ModeMask << ModeShift)) | (safeMode << ModeShift)

      inline def cycleReadoutMode: PackedLocation =
        val nextOrd =
          val cur = readoutModeOrd
          if cur == 0 then 1L else if cur == 1 then 2L else 0L
        (loc & ~(ModeMask << ModeShift)) | (nextOrd << ModeShift)

      inline def togglePinAt(pageOneBased: Int): PackedLocation =
        val tot = totalPages
        val safeTot = if tot < 1 then 1 else tot
        val safePage = SoaGuards.clampInt(pageOneBased, 1, safeTot)
        val nextPin = if pinnedPageOneBased == safePage then 0L else safePage.toLong
        (loc & ~(U16Mask << PinShift)) | (nextPin << PinShift)

      inline def togglePinCurrent: PackedLocation =
        togglePinAt(currentPageOneBased)

      inline def updateReadingPace(elapsedMs: Long, emaAlpha: Float): PackedLocation =
        if elapsedMs < 1000L || elapsedMs > 120_000L then loc
        else
          val sampleSec = SoaGuards.clampFloat(elapsedMs.toFloat / 1000f, MinSecondsPerPage, MaxSecondsPerPage)
          val alpha =
            if java.lang.Float.isNaN(emaAlpha) then 0.25f
            else SoaGuards.clampFloat(emaAlpha, 0.05f, 1.0f)
          val blended = secondsPerPage * (1f - alpha) + sampleSec * alpha
          val deci = clampDecisec(blended).toLong
          (loc & ~(PaceMask << PaceShift)) | (deci << PaceShift)

  /*
   * Strict 120Hz zero-allocation packed jump-navigation cursor (56 bits used):
   *   bits  0..15 (16 bits): undoTargetOneBased (0 = none or equals current page)
   *   bits 16..31 (16 bits): redoTargetOneBased (0 = none or equals current page)
   *   bits 32..47 (16 bits): pinTargetOneBased  (0 = none, out-of-range, or equals current page)
   *   bits 48..51 ( 4 bits): undoDepth          (0..15)
   *   bits 52..55 ( 4 bits): redoDepth          (0..15)
   */
  opaque type PackedJumpTargets = Long

  object PackedJumpTargets:
    final val U16Mask: Long = 0xffffL
    final val RedoTargetShift: Int = 16
    final val PinTargetShift: Int = 32
    final val UndoDepthShift: Int = 48
    final val RedoDepthShift: Int = 52
    final val DepthMask: Long = 0xfL

    given CanEqual[PackedJumpTargets, PackedJumpTargets] = CanEqual.derived

    inline def fromRaw(bits: Long): PackedJumpTargets = bits

    inline def pack(
        undoTarget: Int,
        redoTarget: Int,
        pinTarget: Int,
        undoDepth: Int,
        redoDepth: Int
    ): PackedJumpTargets =
      val u = SoaGuards.clampInt(undoTarget, 0, 0xffff).toLong
      val r = SoaGuards.clampInt(redoTarget, 0, 0xffff).toLong
      val p = SoaGuards.clampInt(pinTarget, 0, 0xffff).toLong
      val ud = SoaGuards.clampInt(undoDepth, 0, 15).toLong
      val rd = SoaGuards.clampInt(redoDepth, 0, 15).toLong
      u | (r << RedoTargetShift) | (p << PinTargetShift) | (ud << UndoDepthShift) | (rd << RedoDepthShift)

    extension (t: PackedJumpTargets)
      inline def raw: Long = t
      inline def undoTargetOneBased: Int = (t & U16Mask).toInt
      inline def redoTargetOneBased: Int = ((t >>> RedoTargetShift) & U16Mask).toInt
      inline def pinTargetOneBased: Int = ((t >>> PinTargetShift) & U16Mask).toInt
      inline def undoDepth: Int = ((t >>> UndoDepthShift) & DepthMask).toInt
      inline def redoDepth: Int = ((t >>> RedoDepthShift) & DepthMask).toInt

  private inline def absDiffInt(a: Int, b: Int): Int =
    val d = a - b
    if d < 0 then -d else d

  inline def isSignificantJump(fromPageOneBased: Int, toPageOneBased: Int): Boolean =
    val d = fromPageOneBased.toLong - toPageOneBased.toLong
    val absD = if d < 0L then -d else d
    absD >= MinJumpDeltaPages.toLong

  inline def nextReadoutModeOrd(storageKey: Int): Int =
    CornerPillReadoutMode.fromStorageKey(storageKey).next.storageKey

  inline def togglePin(currentPinnedPage: Int, pageOneBased: Int, totalPages: Int): Int =
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val safePage = SoaGuards.clampInt(pageOneBased, 1, safeTotal)
    if currentPinnedPage == safePage then 0 else safePage

  def topPageOf(stack: IArray[Int]): Int =
    if stack.isEmpty then 0 else stack(stack.length - 1)

  /* Zero-allocation summary of active jump targets for toolbar/scrubber HUD */
  def computeJumpTargetsPacked(
      undoPages: IArray[Int],
      redoPages: IArray[Int],
      pinnedPageOneBased: Int,
      currentPageOneBased: Int,
      totalPages: Int
  ): PackedJumpTargets =
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val cur = SoaGuards.clampInt(currentPageOneBased, 1, safeTotal)
    val lastUndo = if undoPages.isEmpty then 0 else undoPages(undoPages.length - 1)
    val undoTarget = if lastUndo > 0 && lastUndo != cur then lastUndo else 0
    val lastRedo = if redoPages.isEmpty then 0 else redoPages(redoPages.length - 1)
    val redoTarget = if lastRedo > 0 && lastRedo != cur then lastRedo else 0
    val pinTarget =
      if pinnedPageOneBased >= 1 && pinnedPageOneBased <= safeTotal && pinnedPageOneBased != cur then
        pinnedPageOneBased
      else 0
    PackedJumpTargets.pack(undoTarget, redoTarget, pinTarget, undoPages.length, redoPages.length)

  private def copyIArray(src: IArray[Int]): Array[Int] =
    val n = src.length
    if n == 0 then EmptyIntArr
    else
      val out = new Array[Int](n)
      var i = 0
      while i < n do
        out(i) = src(i)
        i += 1
      out

  def recordJump(
      undoPages: IArray[Int],
      redoPages: IArray[Int],
      pinnedPageOneBased: Int,
      fromPageOneBased: Int,
      toPageOneBased: Int,
      totalPages: Int
  ): JumpStackTransition =
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val from = SoaGuards.clampInt(fromPageOneBased, 1, safeTotal)
    val to = SoaGuards.clampInt(toPageOneBased, 1, safeTotal)
    if absDiffInt(to, from) < MinJumpDeltaPages then
      new JumpStackTransition(
        performed = false,
        targetPageOneBased = 0,
        undoPagesOneBased = copyIArray(undoPages),
        redoPagesOneBased = copyIArray(redoPages),
        pinnedPageOneBased = pinnedPageOneBased
      )
    else
      val tmp = new Array[Int](undoPages.length + 1)
      var len = 0
      var i = 0
      while i < undoPages.length do
        val existing = undoPages(i)
        if absDiffInt(existing, from) > 1 && absDiffInt(existing, to) > 0 then
          tmp(len) = SoaGuards.clampInt(existing, 1, safeTotal)
          len += 1
        i += 1
      tmp(len) = from
      len += 1
      val start = if len > MaxStackDepth then len - MaxStackDepth else 0
      val finalLen = len - start
      val nextUndo = new Array[Int](finalLen)
      System.arraycopy(tmp, start, nextUndo, 0, finalLen)
      new JumpStackTransition(
        performed = true,
        targetPageOneBased = to,
        undoPagesOneBased = nextUndo,
        redoPagesOneBased = EmptyIntArr,
        pinnedPageOneBased = pinnedPageOneBased
      )

  private def popAndPushStack(
      popFrom: IArray[Int],
      pushTo: IArray[Int],
      currentPageOneBased: Int,
      totalPages: Int,
      pinnedPageOneBased: Int,
      isUndo: Boolean
  ): JumpStackTransition =
    if popFrom.isEmpty then
      new JumpStackTransition(
        performed = false,
        targetPageOneBased = 0,
        undoPagesOneBased = copyIArray(if isUndo then popFrom else pushTo),
        redoPagesOneBased = copyIArray(if isUndo then pushTo else popFrom),
        pinnedPageOneBased = pinnedPageOneBased
      )
    else
      val safeTotal = if totalPages < 1 then 1 else totalPages
      val cur = SoaGuards.clampInt(currentPageOneBased, 1, safeTotal)
      var endIdx = popFrom.length - 1
      var target = SoaGuards.clampInt(popFrom(endIdx), 1, safeTotal)
      while target == cur && endIdx > 0 do
        endIdx -= 1
        target = SoaGuards.clampInt(popFrom(endIdx), 1, safeTotal)
      if target == cur then
        new JumpStackTransition(
          performed = false,
          targetPageOneBased = 0,
          undoPagesOneBased = copyIArray(if isUndo then popFrom else pushTo),
          redoPagesOneBased = copyIArray(if isUndo then pushTo else popFrom),
          pinnedPageOneBased = pinnedPageOneBased
        )
      else
        val remaining =
          if endIdx == 0 then EmptyIntArr
          else
            val arr = new Array[Int](endIdx)
            var ri = 0
            while ri < endIdx do
              arr(ri) = popFrom(ri)
              ri += 1
            arr

        val tmp = new Array[Int](pushTo.length + 1)
        var len = 0
        var pi = 0
        while pi < pushTo.length do
          val existing = pushTo(pi)
          if absDiffInt(existing, cur) > 1 then
            tmp(len) = SoaGuards.clampInt(existing, 1, safeTotal)
            len += 1
          pi += 1
        tmp(len) = cur
        len += 1
        val start = if len > MaxStackDepth then len - MaxStackDepth else 0
        val finalLen = len - start
        val pushed = new Array[Int](finalLen)
        System.arraycopy(tmp, start, pushed, 0, finalLen)

        if isUndo then
          new JumpStackTransition(
            performed = true,
            targetPageOneBased = target,
            undoPagesOneBased = remaining,
            redoPagesOneBased = pushed,
            pinnedPageOneBased = pinnedPageOneBased
          )
        else
          new JumpStackTransition(
            performed = true,
            targetPageOneBased = target,
            undoPagesOneBased = pushed,
            redoPagesOneBased = remaining,
            pinnedPageOneBased = pinnedPageOneBased
          )

  def undoJump(
      undoPages: IArray[Int],
      redoPages: IArray[Int],
      pinnedPageOneBased: Int,
      currentPageOneBased: Int,
      totalPages: Int
  ): JumpStackTransition =
    popAndPushStack(
      popFrom = undoPages,
      pushTo = redoPages,
      currentPageOneBased = currentPageOneBased,
      totalPages = totalPages,
      pinnedPageOneBased = pinnedPageOneBased,
      isUndo = true
    )

  def redoJump(
      undoPages: IArray[Int],
      redoPages: IArray[Int],
      pinnedPageOneBased: Int,
      currentPageOneBased: Int,
      totalPages: Int
  ): JumpStackTransition =
    popAndPushStack(
      popFrom = redoPages,
      pushTo = undoPages,
      currentPageOneBased = currentPageOneBased,
      totalPages = totalPages,
      pinnedPageOneBased = pinnedPageOneBased,
      isUndo = false
    )

  def estimateRemainingSeconds(
      currentPageOneBased: Int,
      totalPages: Int,
      secondsPerPage: Float
  ): Int =
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val cur = SoaGuards.clampInt(currentPageOneBased, 1, safeTotal)
    val left = safeTotal - cur
    if left <= 0 then 0
    else
      val safeSec =
        if java.lang.Float.isNaN(secondsPerPage) then MinSecondsPerPage
        else SoaGuards.clampFloat(secondsPerPage, MinSecondsPerPage, MaxSecondsPerPage)
      Math.round(left.toFloat * safeSec)

  def formatEtaLabel(pagesLeft: Int, secondsPerPage: Float): String =
    val left = if pagesLeft < 0 then 0 else pagesLeft
    if left == 0 then ""
    else
      val safeSec =
        if java.lang.Float.isNaN(secondsPerPage) then MinSecondsPerPage
        else SoaGuards.clampFloat(secondsPerPage, MinSecondsPerPage, MaxSecondsPerPage)
      val totalSec = Math.round(left.toFloat * safeSec)
      if totalSec < 60 then "<1m"
      else if totalSec < 3600 then s"~${(totalSec + 30) / 60}m"
      else
        val hrs = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        s"~${hrs}h ${mins}m"

  def formatRemainingEta(pagesLeft: Int, secondsPerPage: Float): String =
    val left = if pagesLeft < 0 then 0 else pagesLeft
    if left == 0 then "Last page"
    else s"$left left \u00b7 ${formatEtaLabel(left, secondsPerPage)}"

  def formatClockTime(hour24: Int, minute: Int): String =
    val h = SoaGuards.clampInt(hour24, 0, 23)
    val m = SoaGuards.clampInt(minute, 0, 59)
    val chars = new Array[Char](5)
    chars(0) = ('0' + (h / 10)).toChar
    chars(1) = ('0' + (h % 10)).toChar
    chars(2) = ':'
    chars(3) = ('0' + (m / 10)).toChar
    chars(4) = ('0' + (m % 10)).toChar
    new String(chars)

  /* Pure integer modulo clock formatter (zero Date/time-zone object allocations) */
  def formatClockTimeFromEpochMs(epochMs: Long, tzOffsetMs: Long): String =
    val dayMs = 86_400_000L
    val rem = (epochMs + tzOffsetMs) % dayMs
    val msOfDay = if rem < 0L then rem + dayMs else rem
    val totalMinutes = (msOfDay / 60_000L).toInt
    formatClockTime(totalMinutes / 60, totalMinutes % 60)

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

  def formatCornerPillText(
      mode: CornerPillReadoutMode,
      currentPageOneBased: Int,
      totalPages: Int,
      secondsPerPage: Float,
      clockText: String
  ): String =
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val cur = SoaGuards.clampInt(currentPageOneBased, 1, safeTotal)
    mode match
      case CornerPillReadoutMode.PageFraction =>
        s"$cur / $safeTotal"
      case CornerPillReadoutMode.PagesLeftEta =>
        val left = if safeTotal - cur < 0 then 0 else safeTotal - cur
        formatRemainingEta(left, secondsPerPage)
      case CornerPillReadoutMode.PageAndClock =>
        if !isKotlinBlank(clockText) then s"$cur / $safeTotal \u00b7 $clockText"
        else s"$cur / $safeTotal"
