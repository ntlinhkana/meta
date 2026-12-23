package com.kana.meta.scalacore.reader

import com.kana.meta.scalacore.common.{DomainTypes, SoaGuards}

/*
 * Zero-allocation bit-packed 64-bit resume progress state machine with 100%
 * behavioral parity with ResumeProgressPolicy.kt. PackedResumeState is the
 * single source of truth (zero heap allocation per page transition).
 */
object ResumeProgressEngine:

  final val MaxAutoAdvanceDelta: Int = 5
  final val SequentialConfirmSteps: Int = 3

  /*
   * Zero-allocation packed 64-bit representation for resume session + decision
   * when page numbers fit within 18 bits (0..262,143):
   *   bits  0..17 (18 bits): savedResumePage          (0..262143)
   *   bits 18..35 (18 bits): lastObservedPage         (0..262143)
   *   bits 36..53 (18 bits): pendingJumpAnchorPage    (0 = None, 1..262143 = Some)
   *   bits 54..57 ( 4 bits): consecutiveStepsFromJump (0..15)
   *   bit  58     ( 1 bit ): protectedJumpMode        (0 = Tracking, 1 = ProtectedJump)
   *   bit  59     ( 1 bit ): commitNewResume          (0 = KeepExisting, 1 = CommitNew)
   *   bits 60..63 ( 4 bits): reserved (0)
   */
  opaque type PackedResumeState = Long

  object PackedResumeState:
    final val PageMask: Long = 0x3ffffL
    final val MaxPackablePage: Int = 0x3ffff
    final val LastObservedShift: Int = 18
    final val PendingAnchorShift: Int = 36
    final val StepsShift: Int = 54
    final val StepsMask: Long = 0xfL
    final val ProtectedBit: Long = 0x0400000000000000L
    final val CommitBit: Long = 0x0800000000000000L

    inline given CanEqual[PackedResumeState, PackedResumeState] = CanEqual.derived

    inline def fromRaw(bits: Long): PackedResumeState = bits

    inline def pack(
        savedResumePage: Int,
        lastObservedPage: Int,
        protectedJumpMode: Boolean,
        pendingJumpAnchorPage: Int,
        consecutiveStepsFromJump: Int,
        commitNewResume: Boolean
    ): PackedResumeState =
      val saved = SoaGuards.clampInt(savedResumePage, 0, MaxPackablePage).toLong
      val lastObs = SoaGuards.clampInt(lastObservedPage, 0, MaxPackablePage).toLong
      val anchor =
        if protectedJumpMode then SoaGuards.clampInt(pendingJumpAnchorPage, 0, MaxPackablePage).toLong
        else 0L
      val steps =
        if protectedJumpMode then SoaGuards.clampInt(consecutiveStepsFromJump, 0, 15).toLong
        else 0L
      val protBits = if protectedJumpMode then ProtectedBit else 0L
      val commitBits = if commitNewResume then CommitBit else 0L
      saved |
        (lastObs << LastObservedShift) |
        (anchor << PendingAnchorShift) |
        (steps << StepsShift) |
        protBits |
        commitBits

    extension (p: PackedResumeState)
      inline def raw: Long = p
      inline def savedResumePage: Int = (p & PageMask).toInt
      inline def lastObservedPage: Int = ((p >>> LastObservedShift) & PageMask).toInt
      inline def pendingJumpAnchorPage: Int = ((p >>> PendingAnchorShift) & PageMask).toInt
      inline def hasPendingJumpAnchor: Boolean = ((p >>> PendingAnchorShift) & PageMask) != 0L
      inline def consecutiveStepsFromJump: Int = ((p >>> StepsShift) & StepsMask).toInt
      inline def protectedJumpMode: Boolean = (p & ProtectedBit) != 0L
      inline def isCommitNewResume: Boolean = (p & CommitBit) != 0L

  private inline def atLeastOne(v: Int): Int =
    if v < 1 then 1 else v

  private inline def commitPage(page: Int): PackedResumeState =
    PackedResumeState.pack(page, page, false, 0, 0, true)

  private inline def enterProtected(saved: Int, page: Int): PackedResumeState =
    PackedResumeState.pack(saved, page, true, page, 0, false)

  def shouldPromptBeforeOpeningPage(savedResumePage: Int, requestedPage: Int): Boolean =
    savedResumePage > 1 &&
      requestedPage > 1 &&
      DomainTypes.absDiffLong(requestedPage.toLong, savedResumePage.toLong) > MaxAutoAdvanceDelta.toLong

  def initialSessionPacked(
      savedResumePage: Int,
      openedPage: Int,
      startInProtectedJump: Boolean,
      totalPages: Int
  ): PackedResumeState =
    val safeSaved = atLeastOne(savedResumePage)
    val safeOpened = atLeastOne(openedPage)
    val isExplicitReadAgainFromStart =
      !startInProtectedJump &&
        safeOpened == 1 &&
        totalPages > 1 &&
        safeSaved >= totalPages
    if isExplicitReadAgainFromStart then
      PackedResumeState.pack(1, 1, false, 0, 0, false)
    else
      val protect =
        safeSaved > 1 && safeOpened != safeSaved && (
          startInProtectedJump ||
            safeOpened < safeSaved ||
            DomainTypes.absDiffLong(safeOpened.toLong, safeSaved.toLong) > MaxAutoAdvanceDelta.toLong
        )
      PackedResumeState.pack(
        savedResumePage = safeSaved,
        lastObservedPage = safeOpened,
        protectedJumpMode = protect,
        pendingJumpAnchorPage = if protect then safeOpened else 0,
        consecutiveStepsFromJump = 0,
        commitNewResume = false
      )

  def evaluatePageChangePacked(
      packedState: PackedResumeState,
      newPage: Int,
      isExplicitBookmark: Boolean,
      isUserScrubbing: Boolean
  ): PackedResumeState =
    val clampedNew = atLeastOne(newPage)
    val saved = PackedResumeState.savedResumePage(packedState)
    val lastObs = PackedResumeState.lastObservedPage(packedState)
    val isProtected = PackedResumeState.protectedJumpMode(packedState)
    val anchor = PackedResumeState.pendingJumpAnchorPage(packedState)
    val steps = PackedResumeState.consecutiveStepsFromJump(packedState)

    if isExplicitBookmark then
      commitPage(clampedNew)
    else if isUserScrubbing then
      if saved > 1 && DomainTypes.absDiffLong(clampedNew.toLong, saved.toLong) > MaxAutoAdvanceDelta.toLong then
        enterProtected(saved, clampedNew)
      else
        PackedResumeState.pack(saved, clampedNew, isProtected, anchor, steps, false)
    else if isProtected then
      if clampedNew == lastObs then
        PackedResumeState.pack(saved, lastObs, true, anchor, steps, false)
      else
        val step = clampedNew.toLong - lastObs.toLong
        if step >= 1L && step <= 2L then
          val nextSteps = steps + 1
          if nextSteps >= SequentialConfirmSteps then commitPage(clampedNew)
          else PackedResumeState.pack(saved, clampedNew, true, anchor, nextSteps, false)
        else
          enterProtected(saved, clampedNew)
    else if saved <= 1 || DomainTypes.absDiffLong(clampedNew.toLong, saved.toLong) <= MaxAutoAdvanceDelta.toLong then
      commitPage(clampedNew)
    else
      enterProtected(saved, clampedNew)

  inline def resolveFinalResumeOnExitPacked(packedState: PackedResumeState): Int =
    atLeastOne(PackedResumeState.savedResumePage(packedState))
