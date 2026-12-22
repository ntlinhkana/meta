package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.{DomainTypes, SoaGuards}
import DomainTypes.{DurationMs, EpochMs, GalleryId, PackedState, PageIndex}
import scala.beans.BeanProperty

/*
 * Java-flat immutable DTO returned by QueryFacade.parseDeepLink.
 * kindOrd: 0=Home, 1=Favorites, 2=Random, 3=Search, 4=TagFeed,
 *          5=GalleryDetail, 6=ReaderPage, 7=ManageTags.
 */
final class DeepLinkDto(
    @BeanProperty val kindOrd: Int,
    @BeanProperty val textArg: String,
    @BeanProperty val intArg1: Int,
    @BeanProperty val intArg2: Int,
    @BeanProperty val sortOrd: Int,
    @BeanProperty val tagTypeOrd: Int
)

/*
 * Java-flat immutable DTOs for OnlineQueryAst, GalleryPagesCodecEngine,
 * and LibraryShelfEngine interop (zero Scala types crossing Kotlin boundary).
 */
final class ManageTagsQualifierDto(
    @BeanProperty val tagTypeId: Int,
    @BeanProperty val value: String
)

final class ActiveSearchTokenDto(
    @BeanProperty val spanTerm: String,
    @BeanProperty val spanStart: Int,
    @BeanProperty val spanEnd: Int,
    @BeanProperty val term: String,
    @BeanProperty val explicitTypeId: Int,
    @BeanProperty val excluded: Boolean,
    @BeanProperty val hasTrailingFallback: Boolean,
    @BeanProperty val trailingTerm: String,
    @BeanProperty val trailingStart: Int,
    @BeanProperty val trailingEnd: Int
)

final class SingleTagClauseDto(
    @BeanProperty val tagTypeId: Int,
    @BeanProperty val value: String,
    @BeanProperty val knownLanguageTagId: Int
)

final class RemovableClauseDto(
    @BeanProperty val rawClause: String,
    @BeanProperty val displayLabel: String,
    @BeanProperty val remainingQuery: String
)

final class RawTokenDto(
    @BeanProperty val text: String,
    @BeanProperty val start: Int,
    @BeanProperty val end: Int
)

final class QuerySegmentDto(
    @BeanProperty val text: String,
    @BeanProperty val start: Int,
    @BeanProperty val end: Int,
    @BeanProperty val isStructured: Boolean,
    @BeanProperty val excluded: Boolean,
    @BeanProperty val tagTypeId: Int,
    @BeanProperty val isRange: Boolean,
    @BeanProperty val value: String,
    @BeanProperty val isClosedQuoted: Boolean
)

final class DecodedPagesDto(
    @BeanProperty val formatOrd: Int,
    @BeanProperty val declaredCount: Int,
    @BeanProperty val coverUrl: String,
    @BeanProperty val thumbnailUrl: String,
    @BeanProperty val pageImageUrls: Array[String],
    @BeanProperty val pageThumbUrls: Array[String],
    @BeanProperty val summaryJson: String,
    @BeanProperty val needsApiRefresh: Boolean
)

final class LibraryGroupSectionDto(
    @BeanProperty val groupKey: String,
    @BeanProperty val title: String,
    @BeanProperty val totalCount: Int,
    @BeanProperty val collapsed: Boolean,
    @BeanProperty val itemIndices: Array[Int]
)

/*
 * Standalone Scala singleton facade (no companion class -> clean static JVM
 * forwarders callable directly from Kotlin without MODULE$).
 */
object QueryFacade:

  import SoaGuards.{safeWrapBooleans, safeWrapInts, safeWrapLongs, safeWrapStrings}

  private def toDecodedPagesDto(d: DecodedGalleryPages): DecodedPagesDto =
    new DecodedPagesDto(
      formatOrd = d.format.code,
      declaredCount = d.declaredCount,
      coverUrl = d.coverUrl,
      thumbnailUrl = d.thumbnailUrl,
      pageImageUrls = d.pageImageUrls,
      pageThumbUrls = d.pageThumbUrls,
      summaryJson = d.summaryJson.orNull,
      needsApiRefresh = d.needsApiRefresh
    )

  /* ==================== NavigationTargetEngine Facade ==================== */

  def parseJumpTargetPacked(rawInput: String): Long =
    NavigationTargetEngine.packJumpTarget(
      NavigationTargetEngine.parseJumpTarget(rawInput)
    ).raw

  def shouldAutoOpenTargetOnSubmitPacked(
      rawInput: String,
      hasActiveAdvancedFilters: Boolean
  ): Long =
    if hasActiveAdvancedFilters then PackedState.Absent.raw
    else
      NavigationTargetEngine.packJumpTarget(
        NavigationTargetEngine.parseJumpTarget(rawInput)
      ).raw

  def formatHistoryToken(galleryId: Int, pageOneBased: Int): String =
    val pageOpt = if pageOneBased > 0 then Some(PageIndex(pageOneBased)) else None
    NavigationTargetEngine.formatHistoryToken(GalleryId(galleryId), pageOpt)

  def extractClipboardJumpTargetPacked(rawClipboardText: String): Long =
    NavigationTargetEngine.packJumpTarget(
      NavigationTargetEngine.extractClipboardJumpTarget(rawClipboardText)
    ).raw

  def findInlineJumpSpansFlat(text: String): Array[Int] =
    NavigationTargetEngine.findInlineJumpSpans(text)

  def parseDeepLink(
      rawUrl: String,
      configuredMirror: String,
      originalHost: String
  ): DeepLinkDto =
    NavigationTargetEngine.parseDeepLink(rawUrl, configuredMirror, originalHost) match
      case None => null
      case Some(target) =>
        target match
          case NavigationTarget.Home =>
            new DeepLinkDto(0, "", 0, 0, 0, 0)
          case NavigationTarget.Favorites =>
            new DeepLinkDto(1, "", 0, 0, 0, 0)
          case NavigationTarget.Random =>
            new DeepLinkDto(2, "", 0, 0, 0, 0)
          case NavigationTarget.Search(q, sort) =>
            new DeepLinkDto(3, q, 0, 0, sort.ordinalCode, 0)
          case NavigationTarget.TagFeed(tagType, slug, sort) =>
            new DeepLinkDto(4, slug, 0, 0, sort.ordinalCode, tagType.id)
          case NavigationTarget.GalleryDetail(gid) =>
            new DeepLinkDto(5, "", gid.raw, 0, 0, 0)
          case NavigationTarget.ReaderPage(gid, page) =>
            new DeepLinkDto(6, "", gid.raw, page.raw, 0, 0)
          case NavigationTarget.ManageTags(tabIdx) =>
            new DeepLinkDto(7, "", tabIdx, 0, 0, 0)

  /* ======================= OnlineQueryAst Facade ========================= */

  def resolveQualifierTypeId(prefix: String): Int =
    OnlineQueryAst.resolveQualifierType(prefix) match
      case Some(ns) => ns.id
      case None     => -1

  def typeBadgeLabel(tagTypeId: Int): String =
    OnlineQueryAst.typeBadgeLabel(OnlineQueryAst.tagNamespaceFromId(tagTypeId))

  def formatCompactCount(count: Int): String =
    OnlineQueryAst.formatCompactCount(count)

  def formatTagForApiV2(
      tagTypeId: Int,
      tagName: String,
      tagCount: Int,
      excluded: Boolean
  ): String =
    OnlineQueryAst.formatTagForApiV2(
      tagType = OnlineQueryAst.tagNamespaceFromId(tagTypeId),
      tagName = tagName,
      tagCount = tagCount,
      excluded = excluded
    )

  def resolveKnownLanguageTagId(rawName: String): Int =
    OnlineQueryAst.resolveKnownLanguageTagId(rawName)

  def parseManageTagsQualifier(rawQuery: String): ManageTagsQualifierDto =
    val parsed = OnlineQueryAst.parseManageTagsQualifier(rawQuery)
    val typeId = parsed.tagType match
      case Some(ns) => ns.id
      case None     => -1
    new ManageTagsQualifierDto(tagTypeId = typeId, value = parsed.value)

  def parseActiveSearchToken(rawQuery: String): ActiveSearchTokenDto =
    OnlineQueryAst.parseActiveSearchToken(rawQuery) match
      case None => null
      case Some(tok) =>
        val typeId = tok.explicitType match
          case Some(ns) => ns.id
          case None     => -1
        tok.trailingFallbackSpan match
          case Some(fb) =>
            new ActiveSearchTokenDto(
              spanTerm = tok.span.term,
              spanStart = tok.span.start,
              spanEnd = tok.span.end,
              term = tok.term,
              explicitTypeId = typeId,
              excluded = tok.excluded,
              hasTrailingFallback = true,
              trailingTerm = fb.term,
              trailingStart = fb.start,
              trailingEnd = fb.end
            )
          case None =>
            new ActiveSearchTokenDto(
              spanTerm = tok.span.term,
              spanStart = tok.span.start,
              spanEnd = tok.span.end,
              term = tok.term,
              explicitTypeId = typeId,
              excluded = tok.excluded,
              hasTrailingFallback = false,
              trailingTerm = "",
              trailingStart = 0,
              trailingEnd = 0
            )

  def normalizeExplicitQualifiers(rawQuery: String): String =
    OnlineQueryAst.normalizeExplicitQualifiers(rawQuery)

  def extractSinglePositiveTagClause(
      rawQuery: String,
      hasExtraTags: Boolean,
      hasNonDefaultRanges: Boolean
  ): SingleTagClauseDto =
    OnlineQueryAst.extractSinglePositiveTagClause(rawQuery, hasExtraTags, hasNonDefaultRanges) match
      case None => null
      case Some(res) =>
        val knownLangId =
          if res.tagType == TagNamespace.Language then
            OnlineQueryAst.resolveKnownLanguageTagId(res.value)
          else 0
        new SingleTagClauseDto(
          tagTypeId = res.tagType.id,
          value = res.value,
          knownLanguageTagId = knownLangId
        )

  def hasExplicitLanguageClause(rawQuery: String): Boolean =
    OnlineQueryAst.hasExplicitLanguageClause(rawQuery)

  def resolveEffectiveFeedLanguageOrd(
      rawQuery: String,
      configuredFeedLanguageOrd: Int,
      applyGlobalFeedLanguage: Boolean
  ): Int =
    OnlineQueryAst
      .resolveEffectiveFeedLanguage(
        rawQuery = rawQuery,
        configuredFeedLanguage = QueryLanguage.fromOrdinalSafe(configuredFeedLanguageOrd),
        applyGlobalFeedLanguage = applyGlobalFeedLanguage
      )
      .ordinalCode

  def extractPositiveExplicitTagNames(rawQuery: String): Array[String] =
    OnlineQueryAst.extractPositiveExplicitTagNames(rawQuery)

  def splitRemovableQueryClauses(rawQuery: String): Array[RemovableClauseDto] =
    val clauses = OnlineQueryAst.splitRemovableQueryClauses(rawQuery)
    val out = new Array[RemovableClauseDto](clauses.length)
    var i = 0
    while i < clauses.length do
      val c = clauses(i)
      out(i) = new RemovableClauseDto(
        rawClause = c.rawClause,
        displayLabel = c.displayLabel,
        remainingQuery = c.remainingQuery
      )
      i += 1
    out

  def tokenizeRawSpans(raw: String, start: Int, end: Int): Array[RawTokenDto] =
    val spans = OnlineQueryAst.tokenizeRawSpans(raw, start, end)
    val out = new Array[RawTokenDto](spans.length)
    var i = 0
    while i < spans.length do
      val sp = spans(i)
      out(i) = new RawTokenDto(text = sp.term, start = sp.start, end = sp.end)
      i += 1
    out

  def parseStructuredSegment(token: String): QuerySegmentDto =
    OnlineQueryAst.parseSingleStructuredSegment(token) match
      case None => null
      case Some(s) =>
        val typeId = s.tagType match
          case Some(ns) => ns.id
          case None     => -1
        new QuerySegmentDto(
          text = s.text,
          start = s.start,
          end = s.end,
          isStructured = s.isStructured,
          excluded = s.excluded,
          tagTypeId = typeId,
          isRange = s.isRange,
          value = s.value,
          isClosedQuoted = s.isClosedQuoted
        )

  def tokenizeStructuredQuery(rawQuery: String): Array[QuerySegmentDto] =
    val segs = OnlineQueryAst.tokenizeStructuredQuery(rawQuery)
    val out = new Array[QuerySegmentDto](segs.length)
    var i = 0
    while i < segs.length do
      val s = segs(i)
      val typeId = s.tagType match
        case Some(ns) => ns.id
        case None     => -1
      out(i) = new QuerySegmentDto(
        text = s.text,
        start = s.start,
        end = s.end,
        isStructured = s.isStructured,
        excluded = s.excluded,
        tagTypeId = typeId,
        isRange = s.isRange,
        value = s.value,
        isClosedQuoted = s.isClosedQuoted
      )
      i += 1
    out

  def pickBestHighConfidenceMatch(
      phrase: String,
      candidateNames: Array[String],
      candidateCounts: Array[Int],
      candidateScores: Array[Int],
      minScore: Int,
      modeCode: Int
  ): Int =
    val names = safeWrapStrings(candidateNames)
    val counts = safeWrapInts(candidateCounts)
    val scores = safeWrapInts(candidateScores)
    SoaGuards.requireLength("candidateCounts", counts.length, names.length)
    SoaGuards.requireLength("candidateScores", scores.length, names.length)
    OnlineQueryAst.pickBestHighConfidenceMatch(
      phrase = phrase,
      candidateNames = names,
      candidateCounts = counts,
      candidateScores = scores,
      minScore = minScore,
      mode = MatchPickMode.fromCode(modeCode)
    )

  def pickBestHighConfidenceMatch(
      phrase: String,
      candidateNames: Array[String],
      candidateCounts: Array[Int],
      candidateScores: Array[Int],
      minScore: Int,
      requireMultiWordCandidate: Boolean,
      requireSingleWordOrExact: Boolean,
      allowLongerCanonical: Boolean
  ): Int =
    val names = safeWrapStrings(candidateNames)
    val counts = safeWrapInts(candidateCounts)
    val scores = safeWrapInts(candidateScores)
    SoaGuards.requireLength("candidateCounts", counts.length, names.length)
    SoaGuards.requireLength("candidateScores", scores.length, names.length)
    OnlineQueryAst.pickBestHighConfidenceMatch(
      phrase = phrase,
      candidateNames = names,
      candidateCounts = counts,
      candidateScores = scores,
      minScore = minScore,
      requireMultiWordCandidate = requireMultiWordCandidate,
      requireSingleWordOrExact = requireSingleWordOrExact,
      allowLongerCanonical = allowLongerCanonical
    )

  def countAlphaNumWords(text: String): Int =
    OnlineQueryAst.countAlphaNumWords(text)

  def isPureNumeric(s: String): Boolean =
    OnlineQueryAst.isPureNumeric(s)

  def isSimpleSingleWord(s: String): Boolean =
    OnlineQueryAst.isSimpleSingleWord(s)

  /* =================== GalleryPagesCodecEngine Facade ==================== */

  def detectGalleryPagesFormatOrd(raw: String): Int =
    GalleryPagesCodecEngine.detectFormat(raw).code

  def normalizeImageHost(
      url: String,
      baseHost: String,
      originalHost: String,
      imageHost: String,
      thumbHost: String
  ): String =
    GalleryPagesCodecEngine.normalizeImageHost(url, baseHost, originalHost, imageHost, thumbHost)

  def encodeV2RelativePages(
      coverUrl: String,
      thumbnailUrl: String,
      pageImageUrls: Array[String]
  ): String =
    GalleryPagesCodecEngine.encodeV2Relative(
      coverUrl = coverUrl,
      thumbnailUrl = thumbnailUrl,
      pageImageUrls = safeWrapStrings(pageImageUrls)
    )

  def decodeGalleryPagesHeaderOnly(
      raw: String,
      mediaId: Int,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedPagesDto =
    toDecodedPagesDto(
      GalleryPagesCodecEngine.decodeHeaderOnly(
        raw = raw,
        mediaId = mediaId,
        imageHost = imageHost,
        thumbHost = thumbHost,
        baseHost = baseHost,
        originalHost = originalHost
      )
    )

  def decodeGalleryPages(
      raw: String,
      mediaId: Int,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedPagesDto =
    toDecodedPagesDto(
      GalleryPagesCodecEngine.decode(
        raw = raw,
        mediaId = mediaId,
        imageHost = imageHost,
        thumbHost = thumbHost,
        baseHost = baseHost,
        originalHost = originalHost
      )
    )

  /* ====================== LibraryShelfEngine Facade ====================== */

  def triStateNextOnTap(code: Int): Int =
    TriStateFilter.fromCode(code).nextOnTap.code

  def triStateNextOnLongPress(code: Int): Int =
    TriStateFilter.fromCode(code).nextOnLongPress.code

  def classifyProgressBucketOrd(resumePage: Int, totalPages: Int): Int =
    ProgressBucket.classify(resumePage, totalPages).code

  def classifyLengthBucketOrd(pageCount: Int): Int =
    LengthBucket.classify(pageCount).code

  def resolveResumePage(
      itemId: Int,
      resumeByIdValue: Int,
      archiveByPathValue: Int
  ): Int =
    if itemId > 0 && resumeByIdValue >= 0 then resumeByIdValue
    else if archiveByPathValue >= 0 then archiveByPathValue
    else 0

  def effectiveLocalPageCount(pageFileCount: Int, sortPageCount: Int): Int =
    if pageFileCount >= sortPageCount then pageFileCount else sortPageCount

  def presetFilterTriStates(presetOrd: Int): Array[Int] =
    val f = LibraryShelfEngine.filterForPreset(SmartShelfFilter.fromCode(presetOrd))
    val out = new Array[Int](15)
    var i = 0
    while i < 3 do
      out(i) = f.progressStates(i).code
      i += 1
    var j = 0
    while j < 4 do
      out(3 + j) = f.formatStates(j).code
      j += 1
    var k = 0
    while k < 5 do
      out(7 + k) = f.languageStates(k).code
      k += 1
    var m = 0
    while m < 3 do
      out(12 + m) = f.lengthStates(m).code
      m += 1
    out

  def matchesLibraryFilter(
      itemId: Int,
      isFavorite: Boolean,
      pageCount: Int,
      formatCode: Int,
      languageOrd: Int,
      resumePage: Int,
      progressStates: Array[Int],
      formatStates: Array[Int],
      languageStates: Array[Int],
      lengthStates: Array[Int],
      favoritesOnly: Boolean
  ): Boolean =
    val filter = LibraryFacetFilter(
      progressStates = LibraryShelfEngine.decodeTriStates(progressStates, 3),
      formatStates = LibraryShelfEngine.decodeTriStates(formatStates, 4),
      languageStates = LibraryShelfEngine.decodeTriStates(languageStates, 5),
      lengthStates = LibraryShelfEngine.decodeTriStates(lengthStates, 3),
      favoritesOnly = favoritesOnly
    )
    LibraryShelfEngine.matchesFilter(
      itemId = itemId,
      isFavorite = isFavorite,
      pageCount = pageCount,
      formatKind = ContainerKind.fromCode(formatCode),
      language = QueryLanguage.fromOrdinalSafe(languageOrd),
      resumePage = resumePage,
      filter = filter
    )

  def filterLibraryIndices(
      itemIds: Array[Int],
      isFavoriteFlags: Array[Boolean],
      pageCounts: Array[Int],
      formatCodes: Array[Int],
      languageOrds: Array[Int],
      resumePages: Array[Int],
      progressStates: Array[Int],
      formatStates: Array[Int],
      languageStates: Array[Int],
      lengthStates: Array[Int],
      favoritesOnly: Boolean
  ): Array[Int] =
    val ids = safeWrapInts(itemIds)
    val favs = safeWrapBooleans(isFavoriteFlags)
    val pages = safeWrapInts(pageCounts)
    val fmts = safeWrapInts(formatCodes)
    val langs = safeWrapInts(languageOrds)
    val resumes = safeWrapInts(resumePages)
    val n = ids.length
    SoaGuards.requireLength("isFavoriteFlags", favs.length, n)
    SoaGuards.requireLength("pageCounts", pages.length, n)
    SoaGuards.requireLength("formatCodes", fmts.length, n)
    SoaGuards.requireLength("languageOrds", langs.length, n)
    SoaGuards.requireLength("resumePages", resumes.length, n)
    val filter = LibraryFacetFilter(
      progressStates = LibraryShelfEngine.decodeTriStates(progressStates, 3),
      formatStates = LibraryShelfEngine.decodeTriStates(formatStates, 4),
      languageStates = LibraryShelfEngine.decodeTriStates(languageStates, 5),
      lengthStates = LibraryShelfEngine.decodeTriStates(lengthStates, 3),
      favoritesOnly = favoritesOnly
    )
    LibraryShelfEngine.filterMatchingIndices(ids, favs, pages, fmts, langs, resumes, filter)

  def computeSmartShelfCounts(
      pageCounts: Array[Int],
      formatCodes: Array[Int],
      resumePages: Array[Int]
  ): Array[Int] =
    val pages = safeWrapInts(pageCounts)
    val fmts = safeWrapInts(formatCodes)
    val resumes = safeWrapInts(resumePages)
    SoaGuards.requireLength("formatCodes", fmts.length, pages.length)
    SoaGuards.requireLength("resumePages", resumes.length, pages.length)
    LibraryShelfEngine.computeSmartShelfCounts(pages, fmts, resumes)

  def deterministicShuffleIndices(count: Int, seed: Long): Array[Int] =
    LibraryShelfEngine.deterministicShuffleIndices(count, seed)

  def selectContinueReadingIndices(
      totalPages: Array[Int],
      resumePages: Array[Int],
      lastModifiedMs: Array[Long],
      maxCount: Int
  ): Array[Int] =
    val totals = safeWrapInts(totalPages)
    val resumes = safeWrapInts(resumePages)
    val mods = safeWrapLongs(lastModifiedMs)
    SoaGuards.requireLength("resumePages", resumes.length, totals.length)
    SoaGuards.requireLength("lastModifiedMs", mods.length, totals.length)
    LibraryShelfEngine.selectContinueReadingIndices(totals, resumes, mods, maxCount)

  def canonicalizeTwoTokenSwapKey(rawName: String): String =
    LibraryShelfEngine.canonicalizeTwoTokenSwapKey(rawName)

  def buildLibraryGroups(
      itemCount: Int,
      groupByStorageKey: Int,
      primaryTagNames: Array[String],
      languageOrds: Array[Int],
      folderPaths: Array[String],
      collapsedKeys: Array[String]
  ): Array[LibraryGroupSectionDto] =
    buildLibraryGroups(
      itemCount = itemCount,
      groupByStorageKey = groupByStorageKey,
      primaryTagNames = primaryTagNames,
      languageOrds = languageOrds,
      folderPaths = folderPaths,
      collapsedKeys = collapsedKeys,
      preResolvedFolderLabels = false
    )

  def buildLibraryGroups(
      itemCount: Int,
      groupByStorageKey: Int,
      primaryTagNames: Array[String],
      languageOrds: Array[Int],
      folderPaths: Array[String],
      collapsedKeys: Array[String],
      preResolvedFolderLabels: Boolean
  ): Array[LibraryGroupSectionDto] =
    val groups = LibraryShelfEngine.buildGroups(
      itemCount = itemCount,
      groupBy = LibraryGroupKind.fromStorageKey(groupByStorageKey),
      primaryTagNames = safeWrapStrings(primaryTagNames),
      languageOrds = safeWrapInts(languageOrds),
      folderPaths = safeWrapStrings(folderPaths),
      collapsedKeys = safeWrapStrings(collapsedKeys),
      preResolvedFolderLabels = preResolvedFolderLabels
    )
    val out = new Array[LibraryGroupSectionDto](groups.length)
    var i = 0
    while i < groups.length do
      val g = groups(i)
      out(i) = new LibraryGroupSectionDto(
        groupKey = g.groupKey,
        title = g.title,
        totalCount = g.totalCount,
        collapsed = g.collapsed,
        itemIndices = g.itemIndices
      )
      i += 1
    out

  def formatLocalItemSubtitle(
      formatCode: Int,
      pageFileCount: Int,
      totalSizeBytes: Long
  ): String =
    LibraryShelfEngine.formatLocalItemSubtitle(
      formatKind = ContainerKind.fromCode(formatCode),
      pageFileCount = pageFileCount,
      totalSizeBytes = totalSizeBytes
    )

  def formatByteSize(bytes: Long): String =
    LibraryShelfEngine.formatByteSize(bytes)

  /* ====================== ApiCacheKeyEngine Facade ======================= */

  def evaluateCacheFreshnessOrd(
      storedAtMs: Long,
      nowMs: Long,
      ttlMs: Long
  ): Int =
    evaluateCacheFreshnessOrd(storedAtMs, nowMs, ttlMs, ApiCacheKeyEngine.ClockSkewToleranceMs)

  def evaluateCacheFreshnessOrd(
      storedAtMs: Long,
      nowMs: Long,
      ttlMs: Long,
      clockSkewToleranceMs: Long
  ): Int =
    val storedOpt = if storedAtMs > 0L then Some(EpochMs(storedAtMs)) else None
    ApiCacheKeyEngine
      .evaluateFreshness(
        storedOpt,
        EpochMs(nowMs),
        DurationMs(ttlMs),
        DurationMs(clockSkewToleranceMs)
      )
      .code

  def buildTagFilterSignature(
      tagTypeIds: Array[Int],
      tagStatusOrds: Array[Int],
      tagIds: Array[Int],
      removeAvoided: Boolean
  ): String =
    val types = safeWrapInts(tagTypeIds)
    val statuses = safeWrapInts(tagStatusOrds)
    val ids = safeWrapInts(tagIds)
    SoaGuards.requireLength("tagStatusOrds", statuses.length, types.length)
    SoaGuards.requireLength("tagIds", ids.length, types.length)
    ApiCacheKeyEngine.buildTagFilterSignature(types, statuses, ids, removeAvoided)

  def buildFeedCacheKey(
      scope: String,
      query: String,
      sortOrd: Int,
      feedLanguageOrd: Int,
      tagSignature: String,
      page: Int
  ): String =
    ApiCacheKeyEngine.buildFeedCacheKey(
      scope = scope,
      query = query,
      sort = NavigationTargetEngine.sortKindFromOrdinal(sortOrd),
      feedLanguage = QueryLanguage.fromOrdinalSafe(feedLanguageOrd),
      tagSignature = tagSignature,
      page = page
    )

  def buildDetailCacheKey(galleryId: Int): String =
    ApiCacheKeyEngine.buildDetailCacheKey(GalleryId(galleryId))

  def buildCommentsCacheKey(galleryId: Int, page: Int): String =
    ApiCacheKeyEngine.buildCommentsCacheKey(GalleryId(galleryId), page)

  def buildRelatedCacheKey(galleryId: Int): String =
    ApiCacheKeyEngine.buildRelatedCacheKey(GalleryId(galleryId))

  def buildExpandedRelatedCacheKey(
      galleryId: Int,
      feedLanguageOrd: Int,
      tagSignature: String
  ): String =
    ApiCacheKeyEngine.buildExpandedRelatedCacheKey(
      galleryId = GalleryId(galleryId),
      feedLanguage = QueryLanguage.fromOrdinalSafe(feedLanguageOrd),
      tagSignature = tagSignature
    )

  def diskFileNameForCacheKey(rawKey: String, prefix: String): String =
    ApiCacheKeyEngine.diskFileNameForKey(rawKey, prefix)

  def legacySha256DiskFileNameForCacheKey(rawKey: String, prefix: String): String =
    ApiCacheKeyEngine.legacySha256DiskFileNameForKey(rawKey, prefix)

  def isLegacy40HexFileName(fileName: String): Boolean =
    ApiCacheKeyEngine.isLegacy40HexFileName(fileName)

  def selectCacheEvictionIndices(
      sizes: Array[Long],
      lastModifiedMs: Array[Long],
      maxBytes: Long
  ): Array[Int] =
    val sz = safeWrapLongs(sizes)
    val lm = safeWrapLongs(lastModifiedMs)
    SoaGuards.requireLength("lastModifiedMs", lm.length, sz.length)
    ApiCacheKeyEngine.selectEvictionIndices(sz, lm, maxBytes)

  def selectCacheEvictionIndicesWithTarget(
      sizes: Array[Long],
      lastAccessedMs: Array[Long],
      fileNames: Array[String],
      maxBytes: Long,
      targetBytes: Long
  ): Array[Int] =
    val sz = safeWrapLongs(sizes)
    val la = safeWrapLongs(lastAccessedMs)
    val fns = safeWrapStrings(fileNames)
    SoaGuards.requireLength("lastAccessedMs", la.length, sz.length)
    if fns.nonEmpty then SoaGuards.requireLength("fileNames", fns.length, sz.length)
    ApiCacheKeyEngine.selectEvictionIndices(sz, la, fns, maxBytes, targetBytes)
