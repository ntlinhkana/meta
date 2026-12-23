package com.kana.meta.scalacore.reader

import com.kana.meta.scalacore.common.SoaGuards
import com.kana.meta.scalacore.discovery.{GalleryBatch, GalleryLanguage}
import scala.annotation.unused
import scala.beans.BeanProperty

/*
 * Java-flat immutable DTOs ONLY for cold-path / multi-field / array results
 * crossing the Kotlin <-> Scala boundary in Cluster 4 (reader).
 * All ReaderHudFsm and packed ResumeProgressEngine methods on ReaderFacade
 * take and return raw JVM primitives (Long, Int, Boolean) with ZERO heap
 * allocations per scroll/page frame.
 */

final class VirtualSlotsDto(
    @BeanProperty val slotKinds: Array[Int],
    @BeanProperty val firstPageListIndices: Array[Int],
    @BeanProperty val secondPageListIndices: Array[Int],
    @BeanProperty val sliceHalfCodes: Array[Int],
    @BeanProperty val rtlOrders: Array[Boolean]
)

final class AdjacentSeriesDto(
    @BeanProperty val hasPrevious: Boolean,
    @BeanProperty val previousCandidateIndex: Int,
    @BeanProperty val previousPartNumber: Int,
    @BeanProperty val hasNext: Boolean,
    @BeanProperty val nextCandidateIndex: Int,
    @BeanProperty val nextPartNumber: Int
)

final class JumpStackTransitionDto(
    @BeanProperty val performed: Boolean,
    @BeanProperty val targetPageOneBased: Int,
    @BeanProperty val undoPagesOneBased: Array[Int],
    @BeanProperty val redoPagesOneBased: Array[Int],
    @BeanProperty val pinnedPageOneBased: Int
)

/*
 * Standalone Scala singleton facade (no companion class -> clean static JVM
 * forwarders callable directly from Kotlin without MODULE$).
 */
object ReaderFacade:

  import SoaGuards.{safeWrapInts, safeWrapStrings}

  private def toJumpStackTransitionDto(res: JumpStackTransition): JumpStackTransitionDto =
    new JumpStackTransitionDto(
      performed = res.performed,
      targetPageOneBased = res.targetPageOneBased,
      undoPagesOneBased = res.undoPagesOneBased,
      redoPagesOneBased = res.redoPagesOneBased,
      pinnedPageOneBased = res.pinnedPageOneBased
    )

  /* ==================== ResumeProgressEngine Facade ====================== */
  /* Zero-allocation packed Long resume transitions (pages up to 262,143)    */

  def shouldPromptBeforeOpeningPage(savedResumePage: Int, requestedPage: Int): Boolean =
    ResumeProgressEngine.shouldPromptBeforeOpeningPage(savedResumePage, requestedPage)

  def packResumeState(
      savedResumePage: Int,
      lastObservedPage: Int,
      protectedJumpMode: Boolean,
      pendingJumpAnchorPage: Int,
      consecutiveStepsFromJump: Int,
      commitNewResume: Boolean
  ): Long =
    ResumeProgressEngine.PackedResumeState
      .pack(
        savedResumePage = savedResumePage,
        lastObservedPage = lastObservedPage,
        protectedJumpMode = protectedJumpMode,
        pendingJumpAnchorPage = pendingJumpAnchorPage,
        consecutiveStepsFromJump = consecutiveStepsFromJump,
        commitNewResume = commitNewResume
      )
      .raw

  def initialResumeSessionPacked(
      savedResumePage: Int,
      openedPage: Int,
      startInProtectedJump: Boolean,
      totalPages: Int
  ): Long =
    ResumeProgressEngine
      .initialSessionPacked(savedResumePage, openedPage, startInProtectedJump, totalPages)
      .raw

  def evaluateResumePageChangePacked(
      packedState: Long,
      newPage: Int,
      isExplicitBookmark: Boolean,
      isUserScrubbing: Boolean
  ): Long =
    ResumeProgressEngine
      .evaluatePageChangePacked(
        ResumeProgressEngine.PackedResumeState.fromRaw(packedState),
        newPage,
        isExplicitBookmark,
        isUserScrubbing
      )
      .raw

  def resumePackedSavedPage(packedState: Long): Int =
    ResumeProgressEngine.PackedResumeState.fromRaw(packedState).savedResumePage

  def resumePackedLastObservedPage(packedState: Long): Int =
    ResumeProgressEngine.PackedResumeState.fromRaw(packedState).lastObservedPage

  def resumePackedPendingAnchorPage(packedState: Long): Int =
    ResumeProgressEngine.PackedResumeState.fromRaw(packedState).pendingJumpAnchorPage

  def resumePackedHasPendingAnchor(packedState: Long): Boolean =
    ResumeProgressEngine.PackedResumeState.fromRaw(packedState).hasPendingJumpAnchor

  def resumePackedConsecutiveSteps(packedState: Long): Int =
    ResumeProgressEngine.PackedResumeState.fromRaw(packedState).consecutiveStepsFromJump

  def resumePackedIsProtectedJump(packedState: Long): Boolean =
    ResumeProgressEngine.PackedResumeState.fromRaw(packedState).protectedJumpMode

  def resumePackedIsCommit(packedState: Long): Boolean =
    ResumeProgressEngine.PackedResumeState.fromRaw(packedState).isCommitNewResume

  def resolveFinalResumeOnExitPacked(packedState: Long): Int =
    ResumeProgressEngine.resolveFinalResumeOnExitPacked(
      ResumeProgressEngine.PackedResumeState.fromRaw(packedState)
    )

  /* ====================== ReaderVisualMath Facade ======================== */

  def concatenateColorMatrices(first: Array[Float], second: Array[Float]): Array[Float] =
    ReaderVisualMath.concatenateColorMatrices(first, second)

  def buildPresetColorMatrix(presetStorageKey: Int, customArgb: Int): Array[Float] =
    ReaderVisualMath.buildPresetColorMatrix(
      ColorFilterPreset.fromStorageKey(presetStorageKey),
      customArgb
    )

  def buildToneColorMatrix(contrast: Int, saturation: Int, warmth: Int): Array[Float] =
    ReaderVisualMath.buildToneColorMatrix(contrast, saturation, warmth)

  def buildDisplayColorMatrix(
      presetStorageKey: Int,
      customArgb: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    ReaderVisualMath.buildDisplayColorMatrix(
      preset = ColorFilterPreset.fromStorageKey(presetStorageKey),
      customArgb = customArgb,
      contrast = contrast,
      saturation = saturation,
      warmth = warmth
    )

  def buildAdaptiveScanRescueMatrix(blackPoint: Int, whitePoint: Int): Array[Float] =
    ReaderVisualMath.buildAdaptiveScanRescueMatrix(blackPoint, whitePoint)

  def buildCombinedAdaptiveDisplayMatrix(
      blackPoint: Int,
      whitePoint: Int,
      presetStorageKey: Int,
      customArgb: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    ReaderVisualMath.buildCombinedAdaptiveDisplayMatrix(
      blackPoint = blackPoint,
      whitePoint = whitePoint,
      preset = ColorFilterPreset.fromStorageKey(presetStorageKey),
      customArgb = customArgb,
      contrast = contrast,
      saturation = saturation,
      warmth = warmth
    )

  def buildPreviewBrightnessColorMatrix(
      presetStorageKey: Int,
      customArgb: Int,
      brightnessLevel: Int,
      contrast: Int,
      saturation: Int,
      warmth: Int
  ): Array[Float] =
    ReaderVisualMath.buildPreviewBrightnessColorMatrix(
      preset = ColorFilterPreset.fromStorageKey(presetStorageKey),
      customArgb = customArgb,
      brightnessLevel = brightnessLevel,
      contrast = contrast,
      saturation = saturation,
      warmth = warmth
    )

  /* Returns -1f (WindowBrightnessSystemDefault) when brightness override is off */
  def resolveWindowBrightnessOverride(level: Int): Float =
    ReaderVisualMath.resolveWindowBrightnessOverride(level)

  def resolveSubZeroDimOverlayAlpha(level: Int): Float =
    ReaderVisualMath.resolveSubZeroDimOverlayAlpha(level)

  def shouldAutoDetectWebtoon(pageWidths: Array[Int], pageHeights: Array[Int]): Boolean =
    val widths = safeWrapInts(pageWidths)
    val heights = safeWrapInts(pageHeights)
    SoaGuards.requireLength("pageHeights", heights.length, widths.length)
    ReaderVisualMath.shouldAutoDetectWebtoon(widths, heights)

  def buildVirtualSlots(
      pageIndices: Array[Int],
      pageWidths: Array[Int],
      pageHeights: Array[Int],
      spreadModeKey: Int,
      isLandscapeViewport: Boolean,
      coverAsSingle: Boolean,
      useRtl: Boolean,
      widePageFlags: Array[Int],
      appendContinuitySlot: Boolean
  ): VirtualSlotsDto =
    val indices = safeWrapInts(pageIndices)
    val widths = safeWrapInts(pageWidths)
    val heights = safeWrapInts(pageHeights)
    val n = indices.length
    SoaGuards.requireLength("pageWidths", widths.length, n)
    SoaGuards.requireLength("pageHeights", heights.length, n)
    val plan = ReaderVisualMath.buildVirtualSlots(
      pageIndices = indices,
      pageWidths = widths,
      pageHeights = heights,
      spreadMode = SpreadMode.fromStorageKey(spreadModeKey),
      isLandscapeViewport = isLandscapeViewport,
      coverAsSingle = coverAsSingle,
      useRtl = useRtl,
      widePageFlags = safeWrapInts(widePageFlags),
      appendContinuitySlot = appendContinuitySlot
    )
    new VirtualSlotsDto(
      slotKinds = plan.slotKinds,
      firstPageListIndices = plan.firstPageListIndices,
      secondPageListIndices = plan.secondPageListIndices,
      sliceHalfCodes = plan.sliceHalfCodes,
      rtlOrders = plan.rtlOrders
    )

  def slotIndexForPageZero(
      slotKinds: Array[Int],
      firstPageZeroIndices: Array[Int],
      secondPageZeroIndices: Array[Int],
      sliceHalfCodes: Array[Int],
      pageZero: Int,
      preferredSliceHalfCode: Int
  ): Int =
    val kinds = safeWrapInts(slotKinds)
    val first = safeWrapInts(firstPageZeroIndices)
    val second = safeWrapInts(secondPageZeroIndices)
    val slices = safeWrapInts(sliceHalfCodes)
    val n = kinds.length
    SoaGuards.requireLength("firstPageZeroIndices", first.length, n)
    SoaGuards.requireLength("secondPageZeroIndices", second.length, n)
    SoaGuards.requireLength("sliceHalfCodes", slices.length, n)
    ReaderVisualMath.slotIndexForPageZero(
      slotKinds = kinds,
      firstPageZeroIndices = first,
      secondPageZeroIndices = second,
      sliceHalfCodes = slices,
      pageZero = pageZero,
      preferredSliceHalf = SliceHalf.fromCode(preferredSliceHalfCode)
    )

  def detectAdjacentSeriesParts(
      preferredLanguageOrd: Int,
      offlineIds: Array[Int],
      ids: Array[Int],
      folderPaths: Array[String],
      langOrdinals: Array[Byte],
      pageCounts: Array[Int],
      isLocalFlags: Array[Boolean],
      titleJp: Array[String],
      titlePretty: Array[String],
      titleEn: Array[String],
      fallbackTitle: Array[String],
      tagOffsets: Array[Int],
      tagIds: Array[Int],
      tagTypeIds: Array[Byte],
      tagNames: Array[String],
      tagResolvedCounts: Array[Int],
      rawTagOffsets: Array[Int],
      rawTagIds: Array[Int]
  ): AdjacentSeriesDto =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    val res = ReaderVisualMath.detectAdjacentSeriesParts(
      batch = batch,
      preferredLanguage = GalleryLanguage.fromOrdinalSafe(preferredLanguageOrd),
      offlineIds = safeWrapInts(offlineIds)
    )
    new AdjacentSeriesDto(
      hasPrevious = res.hasPrevious,
      previousCandidateIndex = res.previousCandidateIndex,
      previousPartNumber = res.previousPartNumber,
      hasNext = res.hasNext,
      nextCandidateIndex = res.nextCandidateIndex,
      nextPartNumber = res.nextPartNumber
    )

  def detectNextPartCandidateIndex(
      currentGalleryId: Int,
      currentTitle: String,
      candidateIds: Array[Int],
      candidateTitlesPretty: Array[String],
      candidateTitlesEnglish: Array[String],
      candidateTitlesFallback: Array[String]
  ): Int =
    val ids = safeWrapInts(candidateIds)
    val pretty = safeWrapStrings(candidateTitlesPretty)
    val eng = safeWrapStrings(candidateTitlesEnglish)
    val fb = safeWrapStrings(candidateTitlesFallback)
    val n = ids.length
    SoaGuards.requireLength("candidateTitlesPretty", pretty.length, n)
    SoaGuards.requireLength("candidateTitlesEnglish", eng.length, n)
    SoaGuards.requireLength("candidateTitlesFallback", fb.length, n)
    ReaderVisualMath.detectNextPartCandidateIndex(
      currentGalleryId = currentGalleryId,
      currentTitle = currentTitle,
      candidateIds = ids,
      candidateTitlesPretty = pretty,
      candidateTitlesEnglish = eng,
      candidateTitlesFallback = fb
    )

  /* ==================== ReaderLocationCore Facade ======================== */

  def locationIsSignificantJump(fromPageOneBased: Int, toPageOneBased: Int): Boolean =
    ReaderLocationCore.isSignificantJump(fromPageOneBased, toPageOneBased)

  def locationNextReadoutModeOrd(storageKey: Int): Int =
    ReaderLocationCore.nextReadoutModeOrd(storageKey)

  def locationTogglePin(currentPinnedPage: Int, pageOneBased: Int, totalPages: Int): Int =
    ReaderLocationCore.togglePin(currentPinnedPage, pageOneBased, totalPages)

  def locationEstimateRemainingSeconds(
      currentPageOneBased: Int,
      totalPages: Int,
      secondsPerPage: Float
  ): Int =
    ReaderLocationCore.estimateRemainingSeconds(currentPageOneBased, totalPages, secondsPerPage)

  def locationRecordJump(
      undoPagesOneBased: Array[Int],
      @unused redoPagesOneBased: Array[Int],
      pinnedPageOneBased: Int,
      fromPageOneBased: Int,
      toPageOneBased: Int,
      totalPages: Int
  ): JumpStackTransitionDto =
    toJumpStackTransitionDto(
      ReaderLocationCore.recordJump(
        undoPages = safeWrapInts(undoPagesOneBased),
        pinnedPageOneBased = pinnedPageOneBased,
        fromPageOneBased = fromPageOneBased,
        toPageOneBased = toPageOneBased,
        totalPages = totalPages
      )
    )

  def locationUndoJump(
      undoPagesOneBased: Array[Int],
      redoPagesOneBased: Array[Int],
      pinnedPageOneBased: Int,
      currentPageOneBased: Int,
      totalPages: Int
  ): JumpStackTransitionDto =
    toJumpStackTransitionDto(
      ReaderLocationCore.undoJump(
        undoPages = safeWrapInts(undoPagesOneBased),
        redoPages = safeWrapInts(redoPagesOneBased),
        pinnedPageOneBased = pinnedPageOneBased,
        currentPageOneBased = currentPageOneBased,
        totalPages = totalPages
      )
    )

  def locationRedoJump(
      undoPagesOneBased: Array[Int],
      redoPagesOneBased: Array[Int],
      pinnedPageOneBased: Int,
      currentPageOneBased: Int,
      totalPages: Int
  ): JumpStackTransitionDto =
    toJumpStackTransitionDto(
      ReaderLocationCore.redoJump(
        undoPages = safeWrapInts(undoPagesOneBased),
        redoPages = safeWrapInts(redoPagesOneBased),
        pinnedPageOneBased = pinnedPageOneBased,
        currentPageOneBased = currentPageOneBased,
        totalPages = totalPages
      )
    )

  def formatEtaLabel(pagesLeft: Int, secondsPerPage: Float): String =
    ReaderLocationCore.formatEtaLabel(pagesLeft, secondsPerPage)

  def formatCornerPillText(
      modeStorageKey: Int,
      currentPageOneBased: Int,
      totalPages: Int,
      secondsPerPage: Float,
      clockText: String
  ): String =
    ReaderLocationCore.formatCornerPillText(
      mode = CornerPillReadoutMode.fromStorageKey(modeStorageKey),
      currentPageOneBased = currentPageOneBased,
      totalPages = totalPages,
      secondsPerPage = secondsPerPage,
      clockText = clockText
    )

  /* ======================= ReaderHudFsm Facade =========================== */
  /* 100% raw JVM primitives (Long/Int/Boolean) — ZERO heap allocations!     */

  def hudPack(webtoonMode: Boolean, inTopSpacerZone: Boolean, visModeCode: Int): Long =
    ReaderHudFsm.PackedHudState.pack(webtoonMode, inTopSpacerZone, visModeCode).raw

  def hudPackFlags(
      webtoonMode: Boolean,
      inTopSpacerZone: Boolean,
      topBarVisible: Boolean,
      bottomBarVisible: Boolean
  ): Long =
    ReaderHudFsm.PackedHudState
      .packFlags(webtoonMode, inTopSpacerZone, topBarVisible, bottomBarVisible)
      .raw

  def hudReset(isWebtoon: Boolean, startsInTopSpacer: Boolean): Long =
    ReaderHudFsm.reset(isWebtoon, startsInTopSpacer).raw

  def hudOnWebtoonDragPastThreshold(
      packedState: Long,
      isDragging: Boolean,
      suppressed: Boolean
  ): Long =
    ReaderHudFsm
      .onWebtoonDragPastThreshold(
        ReaderHudFsm.PackedHudState.fromRaw(packedState),
        isDragging,
        suppressed
      )
      .raw

  def hudOnSpacerZoneChanged(
      packedState: Long,
      nowInSpacerZone: Boolean,
      isUserDragging: Boolean,
      suppressed: Boolean
  ): Long =
    ReaderHudFsm
      .onSpacerZoneChanged(
        ReaderHudFsm.PackedHudState.fromRaw(packedState),
        nowInSpacerZone,
        isUserDragging,
        suppressed
      )
      .raw

  def hudOnCenterImageTapped(packedState: Long): Long =
    ReaderHudFsm.onCenterImageTapped(ReaderHudFsm.PackedHudState.fromRaw(packedState)).raw

  def hudOnHideButtonClicked(packedState: Long): Long =
    ReaderHudFsm.onHideButtonClicked(ReaderHudFsm.PackedHudState.fromRaw(packedState)).raw

  def hudOnCornerPillTapped(packedState: Long): Long =
    ReaderHudFsm.onCornerPillTapped(ReaderHudFsm.PackedHudState.fromRaw(packedState)).raw

  def hudOnPagerDragStarted(packedState: Long, suppressed: Boolean): Long =
    ReaderHudFsm
      .onPagerDragStarted(ReaderHudFsm.PackedHudState.fromRaw(packedState), suppressed)
      .raw

  def hudWebtoonMode(packedState: Long): Boolean =
    ReaderHudFsm.PackedHudState.fromRaw(packedState).webtoonMode

  def hudInTopSpacerZone(packedState: Long): Boolean =
    ReaderHudFsm.PackedHudState.fromRaw(packedState).inTopSpacerZone

  def hudTopBarVisible(packedState: Long): Boolean =
    ReaderHudFsm.PackedHudState.fromRaw(packedState).topBarVisible

  def hudBottomBarVisible(packedState: Long): Boolean =
    ReaderHudFsm.PackedHudState.fromRaw(packedState).bottomBarVisible

  def hudIsFullyHidden(packedState: Long): Boolean =
    ReaderHudFsm.PackedHudState.fromRaw(packedState).isFullyHidden
