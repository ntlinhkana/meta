package com.kana.meta.scalacore.reader

/*
 * Closed ADT collapsing ResumeSessionState's protectedJumpMode,
 * pendingJumpAnchorPage?, and consecutiveStepsFromJump into a single
 * exhaustive state machine with 100% parity with ResumeProgressPolicy.kt.
 */
enum ResumeGuardMode derives CanEqual:
  case Tracking
  case ProtectedJump(pendingAnchorPage: Option[Int], consecutiveSteps: Int)

enum ResumeEvent derives CanEqual:
  case PageObserved(newPage: Int)
  case UserScrubbing(newPage: Int)
  case ExplicitBookmark(newPage: Int)

final case class ResumeSession(
    savedResumePage: Int,
    lastObservedPage: Int,
    guardMode: ResumeGuardMode
) derives CanEqual

enum ResumeAction derives CanEqual:
  case CommitNewResume(newResumePage: Int, nextState: ResumeSession)
  case KeepExistingResume(keptResumePage: Int, nextState: ResumeSession)

object ResumeProgressEngine:

  final val MaxAutoAdvanceDelta: Int = 5
  final val SequentialConfirmSteps: Int = 3

  /*
   * Zero-allocation packed 64-bit representation for ResumeSession + decision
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

    given CanEqual[PackedResumeState, PackedResumeState] = CanEqual.derived

    inline def fromRaw(bits: Long): PackedResumeState = bits

    inline def pack(
        savedResumePage: Int,
        lastObservedPage: Int,
        protectedJumpMode: Boolean,
        pendingJumpAnchorPage: Int,
        consecutiveStepsFromJump: Int,
        commitNewResume: Boolean
    ): PackedResumeState =
      val saved = clampPackPage(savedResumePage)
      val lastObs = clampPackPage(lastObservedPage)
      val anchor = if protectedJumpMode then clampPackPage(pendingJumpAnchorPage) else 0L
      val steps =
        if !protectedJumpMode then 0L
        else if consecutiveStepsFromJump <= 0 then 0L
        else if consecutiveStepsFromJump >= 15 then 15L
        else consecutiveStepsFromJump.toLong
      val protBits = if protectedJumpMode then ProtectedBit else 0L
      val commitBits = if commitNewResume then CommitBit else 0L
      saved |
        (lastObs << LastObservedShift) |
        (anchor << PendingAnchorShift) |
        (steps << StepsShift) |
        protBits |
        commitBits

    private inline def clampPackPage(p: Int): Long =
      if p <= 0 then 0L
      else if p >= MaxPackablePage then PageMask
      else p.toLong

    def fromSession(session: ResumeSession, commitNewResume: Boolean = false): PackedResumeState =
      session.guardMode match
        case ResumeGuardMode.Tracking =>
          pack(
            savedResumePage = session.savedResumePage,
            lastObservedPage = session.lastObservedPage,
            protectedJumpMode = false,
            pendingJumpAnchorPage = 0,
            consecutiveStepsFromJump = 0,
            commitNewResume = commitNewResume
          )
        case ResumeGuardMode.ProtectedJump(anchorOpt, steps) =>
          pack(
            savedResumePage = session.savedResumePage,
            lastObservedPage = session.lastObservedPage,
            protectedJumpMode = true,
            pendingJumpAnchorPage = anchorOpt.getOrElse(0),
            consecutiveStepsFromJump = steps,
            commitNewResume = commitNewResume
          )

    def fromAction(action: ResumeAction): PackedResumeState =
      action match
        case ResumeAction.CommitNewResume(_, next) =>
          fromSession(next, commitNewResume = true)
        case ResumeAction.KeepExistingResume(_, next) =>
          fromSession(next, commitNewResume = false)

    extension (p: PackedResumeState)
      inline def raw: Long = p
      inline def savedResumePage: Int = (p & PageMask).toInt
      inline def lastObservedPage: Int = ((p >>> LastObservedShift) & PageMask).toInt
      inline def pendingJumpAnchorPage: Int = ((p >>> PendingAnchorShift) & PageMask).toInt
      inline def hasPendingJumpAnchor: Boolean = ((p >>> PendingAnchorShift) & PageMask) != 0L
      inline def consecutiveStepsFromJump: Int = ((p >>> StepsShift) & StepsMask).toInt
      inline def protectedJumpMode: Boolean = (p & ProtectedBit) != 0L
      inline def isCommitNewResume: Boolean = (p & CommitBit) != 0L

      def toSession: ResumeSession =
        val mode =
          if protectedJumpMode then
            val anchorRaw = pendingJumpAnchorPage
            val anchorOpt = if anchorRaw > 0 then Some(anchorRaw) else None
            ResumeGuardMode.ProtectedJump(anchorOpt, consecutiveStepsFromJump)
          else ResumeGuardMode.Tracking
        ResumeSession(
          savedResumePage = savedResumePage,
          lastObservedPage = lastObservedPage,
          guardMode = mode
        )

  private inline def absDiffLong(a: Int, b: Int): Long =
    val d = a.toLong - b.toLong
    if d < 0L then -d else d

  private inline def atLeastOne(v: Int): Int =
    if v < 1 then 1 else v

  def shouldPromptBeforeOpeningPage(savedResumePage: Int, requestedPage: Int): Boolean =
    savedResumePage > 1 &&
      requestedPage > 1 &&
      absDiffLong(requestedPage, savedResumePage) > MaxAutoAdvanceDelta.toLong

  def initialSession(
      savedResumePage: Int,
      openedPage: Int,
      startInProtectedJump: Boolean,
      totalPages: Int = 0
  ): ResumeSession =
    val safeSaved = atLeastOne(savedResumePage)
    val safeOpened = atLeastOne(openedPage)
    val isExplicitReadAgainFromStart =
      !startInProtectedJump &&
        safeOpened == 1 &&
        totalPages > 1 &&
        safeSaved >= totalPages
    if isExplicitReadAgainFromStart then
      ResumeSession(
        savedResumePage = 1,
        lastObservedPage = 1,
        guardMode = ResumeGuardMode.Tracking
      )
    else
      val protect =
        safeSaved > 1 && safeOpened != safeSaved && (
          startInProtectedJump ||
            safeOpened < safeSaved ||
            absDiffLong(safeOpened, safeSaved) > MaxAutoAdvanceDelta.toLong
        )
      val mode =
        if protect then ResumeGuardMode.ProtectedJump(Some(safeOpened), 0)
        else ResumeGuardMode.Tracking
      ResumeSession(
        savedResumePage = safeSaved,
        lastObservedPage = safeOpened,
        guardMode = mode
      )

  inline def eventFromFlags(
      newPage: Int,
      isExplicitBookmark: Boolean,
      isUserScrubbing: Boolean
  ): ResumeEvent =
    if isExplicitBookmark then ResumeEvent.ExplicitBookmark(newPage)
    else if isUserScrubbing then ResumeEvent.UserScrubbing(newPage)
    else ResumeEvent.PageObserved(newPage)

  def evaluate(state: ResumeSession, event: ResumeEvent): ResumeAction =
    event match
      case ResumeEvent.ExplicitBookmark(newPage) =>
        val clampedNew = atLeastOne(newPage)
        val committed = ResumeSession(
          savedResumePage = clampedNew,
          lastObservedPage = clampedNew,
          guardMode = ResumeGuardMode.Tracking
        )
        ResumeAction.CommitNewResume(clampedNew, committed)

      case ResumeEvent.UserScrubbing(newPage) =>
        val clampedNew = atLeastOne(newPage)
        val scrubbingState =
          if state.savedResumePage > 1 && absDiffLong(clampedNew, state.savedResumePage) > MaxAutoAdvanceDelta.toLong then
            ResumeSession(
              savedResumePage = state.savedResumePage,
              lastObservedPage = clampedNew,
              guardMode = ResumeGuardMode.ProtectedJump(Some(clampedNew), 0)
            )
          else
            state.copy(lastObservedPage = clampedNew)
        ResumeAction.KeepExistingResume(state.savedResumePage, scrubbingState)

      case ResumeEvent.PageObserved(newPage) =>
        val clampedNew = atLeastOne(newPage)
        state.guardMode match
          case ResumeGuardMode.ProtectedJump(anchorOpt, steps) =>
            if clampedNew == state.lastObservedPage then
              ResumeAction.KeepExistingResume(state.savedResumePage, state)
            else
              val step = clampedNew.toLong - state.lastObservedPage.toLong
              if step >= 1L && step <= 2L then
                val nextSteps = steps + 1
                if nextSteps >= SequentialConfirmSteps then
                  val committed = ResumeSession(
                    savedResumePage = clampedNew,
                    lastObservedPage = clampedNew,
                    guardMode = ResumeGuardMode.Tracking
                  )
                  ResumeAction.CommitNewResume(clampedNew, committed)
                else
                  val progressed = ResumeSession(
                    savedResumePage = state.savedResumePage,
                    lastObservedPage = clampedNew,
                    guardMode = ResumeGuardMode.ProtectedJump(anchorOpt, nextSteps)
                  )
                  ResumeAction.KeepExistingResume(state.savedResumePage, progressed)
              else
                val reanchored = ResumeSession(
                  savedResumePage = state.savedResumePage,
                  lastObservedPage = clampedNew,
                  guardMode = ResumeGuardMode.ProtectedJump(Some(clampedNew), 0)
                )
                ResumeAction.KeepExistingResume(state.savedResumePage, reanchored)

          case ResumeGuardMode.Tracking =>
            if state.savedResumePage <= 1 then
              val committed = ResumeSession(
                savedResumePage = clampedNew,
                lastObservedPage = clampedNew,
                guardMode = ResumeGuardMode.Tracking
              )
              ResumeAction.CommitNewResume(clampedNew, committed)
            else if absDiffLong(clampedNew, state.savedResumePage) <= MaxAutoAdvanceDelta.toLong then
              val committed = ResumeSession(
                savedResumePage = clampedNew,
                lastObservedPage = clampedNew,
                guardMode = ResumeGuardMode.Tracking
              )
              ResumeAction.CommitNewResume(clampedNew, committed)
            else
              val enteredProtected = ResumeSession(
                savedResumePage = state.savedResumePage,
                lastObservedPage = clampedNew,
                guardMode = ResumeGuardMode.ProtectedJump(Some(clampedNew), 0)
              )
              ResumeAction.KeepExistingResume(state.savedResumePage, enteredProtected)

  def evaluatePageChange(
      state: ResumeSession,
      newPage: Int,
      isExplicitBookmark: Boolean = false,
      isUserScrubbing: Boolean = false
  ): ResumeAction =
    evaluate(state, eventFromFlags(newPage, isExplicitBookmark, isUserScrubbing))

  inline def resolveFinalResumeOnExit(state: ResumeSession): Int =
    atLeastOne(state.savedResumePage)

  inline def resolveFinalResumePage(savedResumePage: Int): Int =
    atLeastOne(savedResumePage)

  /* Zero-allocation packed transitions mirroring initialSession & evaluatePageChange */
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
            absDiffLong(safeOpened, safeSaved) > MaxAutoAdvanceDelta.toLong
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
      PackedResumeState.pack(clampedNew, clampedNew, false, 0, 0, true)
    else if isUserScrubbing then
      if saved > 1 && absDiffLong(clampedNew, saved) > MaxAutoAdvanceDelta.toLong then
        PackedResumeState.pack(saved, clampedNew, true, clampedNew, 0, false)
      else
        PackedResumeState.pack(saved, clampedNew, isProtected, anchor, steps, false)
    else if isProtected then
      if clampedNew == lastObs then
        PackedResumeState.pack(saved, lastObs, true, anchor, steps, false)
      else
        val step = clampedNew.toLong - lastObs.toLong
        if step >= 1L && step <= 2L then
          val nextSteps = steps + 1
          if nextSteps >= SequentialConfirmSteps then
            PackedResumeState.pack(clampedNew, clampedNew, false, 0, 0, true)
          else
            PackedResumeState.pack(saved, clampedNew, true, anchor, nextSteps, false)
        else
          PackedResumeState.pack(saved, clampedNew, true, clampedNew, 0, false)
    else if saved <= 1 then
      PackedResumeState.pack(clampedNew, clampedNew, false, 0, 0, true)
    else if absDiffLong(clampedNew, saved) <= MaxAutoAdvanceDelta.toLong then
      PackedResumeState.pack(clampedNew, clampedNew, false, 0, 0, true)
    else
      PackedResumeState.pack(saved, clampedNew, true, clampedNew, 0, false)

  inline def resolveFinalResumeOnExitPacked(packedState: PackedResumeState): Int =
    atLeastOne(PackedResumeState.savedResumePage(packedState))
