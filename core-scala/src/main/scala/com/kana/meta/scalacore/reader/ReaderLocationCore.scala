package com.kana.meta.scalacore.reader

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, SoaGuards}
import scala.annotation.switch

/*
 * Closed JVM enum matching CornerPillReadoutMode in ReaderLocationTracker.kt:
 * 0=PageFraction, 1=PagesLeftEta, 2=PageAndClock.
 */
enum CornerPillReadoutMode extends java.lang.Enum[CornerPillReadoutMode]:
  case PageFraction, PagesLeftEta, PageAndClock

  inline def storageKey: Int = this.ordinal

  def next: CornerPillReadoutMode =
    this match
      case PageFraction => PagesLeftEta
      case PagesLeftEta => PageAndClock
      case PageAndClock => PageFraction

object CornerPillReadoutMode:
  inline given CanEqual[CornerPillReadoutMode, CornerPillReadoutMode] = CanEqual.derived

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
 * Pure reader location, jump-stack, pin, and ETA/readout core with 100%
 * behavioral parity with ReaderLocationTracker.kt (explicit inputs only,
 * zero wall-clock calls, zero scala.collection / Predef overhead).
 */
object ReaderLocationCore:

  final val MaxStackDepth: Int = 8
  final val MinJumpDeltaPages: Int = 3
  final val MinSecondsPerPage: Float = 2.5f
  final val MaxSecondsPerPage: Float = 45.0f
  final val DefaultSecondsPerPage: Float = 8.0f

  private inline def safeSecondsPerPage(secondsPerPage: Float): Float =
    if java.lang.Float.isNaN(secondsPerPage) then DefaultSecondsPerPage
    else SoaGuards.clampFloat(secondsPerPage, MinSecondsPerPage, MaxSecondsPerPage)

  private def noOpTransition(pinnedPageOneBased: Int): JumpStackTransition =
    new JumpStackTransition(
      performed = false,
      targetPageOneBased = 0,
      undoPagesOneBased = SoaGuards.EmptyInts,
      redoPagesOneBased = SoaGuards.EmptyInts,
      pinnedPageOneBased = pinnedPageOneBased
    )

  private def pushCappedStack(
      stack: IArray[Int],
      pushedPage: Int,
      excludeExactPage: Int,
      safeTotal: Int
  ): Array[Int] =
    val tmp = new Array[Int](stack.length + 1)
    var len = 0
    var i = 0
    while i < stack.length do
      val existing = stack(i)
      val keep =
        DomainTypes.absDiffLong(existing.toLong, pushedPage.toLong) > 1L &&
          (excludeExactPage <= 0 || existing != excludeExactPage)
      if keep then
        tmp(len) = SoaGuards.clampInt(existing, 1, safeTotal)
        len += 1
      i += 1
    tmp(len) = pushedPage
    len += 1
    val start = if len > MaxStackDepth then len - MaxStackDepth else 0
    val finalLen = len - start
    if start == 0 && finalLen == tmp.length then tmp
    else
      val out = new Array[Int](finalLen)
      System.arraycopy(tmp, start, out, 0, finalLen)
      out

  inline def isSignificantJump(fromPageOneBased: Int, toPageOneBased: Int): Boolean =
    DomainTypes.absDiffLong(fromPageOneBased.toLong, toPageOneBased.toLong) >= MinJumpDeltaPages.toLong

  inline def nextReadoutModeOrd(storageKey: Int): Int =
    CornerPillReadoutMode.fromStorageKey(storageKey).next.storageKey

  inline def togglePin(currentPinnedPage: Int, pageOneBased: Int, totalPages: Int): Int =
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val safePage = SoaGuards.clampInt(pageOneBased, 1, safeTotal)
    if currentPinnedPage == safePage then 0 else safePage

  def recordJump(
      undoPages: IArray[Int],
      pinnedPageOneBased: Int,
      fromPageOneBased: Int,
      toPageOneBased: Int,
      totalPages: Int
  ): JumpStackTransition =
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val from = SoaGuards.clampInt(fromPageOneBased, 1, safeTotal)
    val to = SoaGuards.clampInt(toPageOneBased, 1, safeTotal)
    if DomainTypes.absDiffLong(to.toLong, from.toLong) < MinJumpDeltaPages.toLong then
      noOpTransition(pinnedPageOneBased)
    else
      val nextUndo = pushCappedStack(undoPages, from, to, safeTotal)
      new JumpStackTransition(
        performed = true,
        targetPageOneBased = to,
        undoPagesOneBased = nextUndo,
        redoPagesOneBased = SoaGuards.EmptyInts,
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
    if popFrom.length == 0 then return noOpTransition(pinnedPageOneBased)
    val safeTotal = if totalPages < 1 then 1 else totalPages
    val cur = SoaGuards.clampInt(currentPageOneBased, 1, safeTotal)
    var endIdx = popFrom.length - 1
    var target = SoaGuards.clampInt(popFrom(endIdx), 1, safeTotal)
    while target == cur && endIdx > 0 do
      endIdx -= 1
      target = SoaGuards.clampInt(popFrom(endIdx), 1, safeTotal)
    if target == cur then return noOpTransition(pinnedPageOneBased)
    val remaining =
      if endIdx == 0 then SoaGuards.EmptyInts
      else
        val arr = new Array[Int](endIdx)
        var ri = 0
        while ri < endIdx do
          arr(ri) = popFrom(ri)
          ri += 1
        arr
    val pushed = pushCappedStack(pushTo, cur, 0, safeTotal)
    new JumpStackTransition(
      performed = true,
      targetPageOneBased = target,
      undoPagesOneBased = if isUndo then remaining else pushed,
      redoPagesOneBased = if isUndo then pushed else remaining,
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
    else java.lang.Math.round(left.toFloat * safeSecondsPerPage(secondsPerPage))

  def formatEtaLabel(pagesLeft: Int, secondsPerPage: Float): String =
    val left = if pagesLeft < 0 then 0 else pagesLeft
    if left == 0 then ""
    else
      val totalSec = java.lang.Math.round(left.toFloat * safeSecondsPerPage(secondsPerPage))
      if totalSec < 60 then "<1m"
      else if totalSec < 3600 then s"~${(totalSec + 30) / 60}m"
      else
        val hrs = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        s"~${hrs}h ${mins}m"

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
        if left == 0 then "Last page"
        else s"$left left \u00b7 ${formatEtaLabel(left, secondsPerPage)}"
      case CornerPillReadoutMode.PageAndClock =>
        if !CharScan.isBlank(clockText) then s"$cur / $safeTotal \u00b7 $clockText"
        else s"$cur / $safeTotal"
