package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{DomainTypes, SoaGuards}
import DomainTypes.{GalleryId, NormalizedStem, PageCount, PartNum}
import scala.beans.BeanProperty

/*
 * Java-flat immutable DTOs for zero-Scala-type Kotlin interop across
 * DiscoveryFacade. Part numbers use hasPartNumber=false and partNumber=-1
 * when absent so Prologue (partNumber=0) is never ambiguous.
 */
final class VersionKeyDto(
    @BeanProperty val queryStem: String,
    @BeanProperty val normalizedKey: String,
    @BeanProperty val cjkCount: Int,
    @BeanProperty val alnumCount: Int,
    @BeanProperty val hasPartNumber: Boolean,
    @BeanProperty val partNumber: Int,
    @BeanProperty val partKindOrd: Int,
    @BeanProperty val isMiddleKanjiMarker: Boolean,
    @BeanProperty val stemWithoutPart: String
)

final class ParsedSeriesTitleDto(
    @BeanProperty val seriesStem: String,
    @BeanProperty val queryStem: String,
    @BeanProperty val hasPartNumber: Boolean,
    @BeanProperty val partNumber: Int,
    @BeanProperty val cjkCount: Int,
    @BeanProperty val alnumCount: Int,
    @BeanProperty val partKindOrd: Int,
    @BeanProperty val isMiddleKanjiMarker: Boolean,
    @BeanProperty val baseStemBeforeSubtitle: String
)

final class SeriesMatchDto(
    @BeanProperty val isSeries: Boolean,
    @BeanProperty val hasAnchorPart: Boolean,
    @BeanProperty val anchorPart: Int,
    @BeanProperty val hasCandidatePart: Boolean,
    @BeanProperty val candidatePart: Int,
    @BeanProperty val confidence: Double,
    @BeanProperty val anchorPartKindOrd: Int,
    @BeanProperty val candidatePartKindOrd: Int
)

final class WorkClassificationDto(
    @BeanProperty val kindOrd: Int,
    @BeanProperty val confidence: Double,
    @BeanProperty val hasResolvedAnchorPart: Boolean,
    @BeanProperty val resolvedAnchorPart: Int,
    @BeanProperty val hasResolvedCandidatePart: Boolean,
    @BeanProperty val resolvedCandidatePart: Int,
    @BeanProperty val seriesStemKey: String
)

final class PoolClassificationDto(
    @BeanProperty val clusterHasThreePartSignal: Boolean,
    @BeanProperty val hasResolvedAnchorPart: Boolean,
    @BeanProperty val resolvedAnchorPart: Int,
    @BeanProperty val editionIndices: Array[Int],
    @BeanProperty val editionClassifications: Array[WorkClassificationDto],
    @BeanProperty val siblingIndices: Array[Int],
    @BeanProperty val siblingClassifications: Array[WorkClassificationDto],
    @BeanProperty val distinctIndices: Array[Int],
    @BeanProperty val distinctClassifications: Array[WorkClassificationDto]
)

final class QueryTierDto(
    @BeanProperty val tierNumber: Int,
    @BeanProperty val label: String,
    @BeanProperty val query: String,
    @BeanProperty val maxPages: Int,
    @BeanProperty val sortOrd: Int,
    @BeanProperty val isSeriesTier: Boolean,
    @BeanProperty val isUnnumberedSeriesProbe: Boolean
)

final class CrossArtistTargetDto(
    @BeanProperty val sourceTagIndex: Int,
    @BeanProperty val tagId: Int,
    @BeanProperty val tagTypeId: Int,
    @BeanProperty val tagName: String,
    @BeanProperty val tagRawCount: Int
)

/*
 * Immutable opaque Scala handle wrapping a pre-indexed RelatedPlan so Kotlin
 * RelatedQueryPlanner.Plan never rebuilds type-indexed weight or avoided maps
 * across hasAvoidedTag / passesRelevanceGate / scoreCandidate / MMR calls.
 */
final class RelatedPlanHandle private[discovery] (
    private[discovery] val plan: RelatedPlan,
    @BeanProperty val sourceGalleryId: Int,
    @BeanProperty val preferredLanguageOrd: Int,
    @BeanProperty val tiers: Array[QueryTierDto],
    @BeanProperty val tagWeightKeys: Array[String],
    @BeanProperty val tagWeightValues: Array[Double],
    @BeanProperty val avoidedTagKeys: Array[String],
    @BeanProperty val anchorNorm: Double,
    @BeanProperty val anchorArtists: Array[String],
    @BeanProperty val anchorGroups: Array[String],
    @BeanProperty val anchorCreatorKeys: Array[String],
    @BeanProperty val anchorParodies: Array[String],
    @BeanProperty val anchorCharacters: Array[String],
    @BeanProperty val anchorNonMegaTagKeys: Array[String],
    @BeanProperty val crossArtistTargets: Array[CrossArtistTargetDto]
)

final class OtherVersionsVerifyDto(
    @BeanProperty val rankedBatchIndices: Array[Int],
    @BeanProperty val confidences: Array[Double],
    @BeanProperty val pageDeltas: Array[Int],
    @BeanProperty val isLocalFlags: Array[Boolean],
    @BeanProperty val badges: Array[Array[String]]
)

final class OfflinePreclassifyDto(
    @BeanProperty val verified: OtherVersionsVerifyDto,
    @BeanProperty val retainedBatchIndices: Array[Int]
)

/*
 * Java-flat immutable result for computeBlendedCore and standalone
 * orderAndDeduplicateSeries (which populates anchorId + series* arrays and
 * leaves nonSeries/offlineOnly/onlineOnly/rawOnlinePool arrays empty).
 * Badge strings are null when an entry has no badge.
 */
final class BlendedComputeDto(
    @BeanProperty val anchorId: Int,
    @BeanProperty val hasExpandedOnline: Boolean,
    @BeanProperty val seriesIndices: Array[Int],
    @BeanProperty val seriesIsOffline: Array[Boolean],
    @BeanProperty val seriesBadges: Array[String],
    @BeanProperty val seriesIsAvoided: Array[Boolean],
    @BeanProperty val nonSeriesIndices: Array[Int],
    @BeanProperty val nonSeriesIsOffline: Array[Boolean],
    @BeanProperty val nonSeriesBadges: Array[String],
    @BeanProperty val nonSeriesIsAvoided: Array[Boolean],
    @BeanProperty val offlineOnlyIndices: Array[Int],
    @BeanProperty val offlineOnlyIsOffline: Array[Boolean],
    @BeanProperty val offlineOnlyIsSeries: Array[Boolean],
    @BeanProperty val offlineOnlyBadges: Array[String],
    @BeanProperty val offlineOnlyIsAvoided: Array[Boolean],
    @BeanProperty val onlineOnlyIndices: Array[Int],
    @BeanProperty val onlineOnlyIsOffline: Array[Boolean],
    @BeanProperty val onlineOnlyIsSeries: Array[Boolean],
    @BeanProperty val onlineOnlyBadges: Array[String],
    @BeanProperty val onlineOnlyIsAvoided: Array[Boolean],
    @BeanProperty val rawOnlinePoolIndices: Array[Int]
)

/*
 * Standalone Scala singleton facade (no companion class -> clean static JVM
 * forwarders callable directly from Kotlin without MODULE$). Every SoA array
 * input is strictly validated through GalleryBatch.wrapValidated.
 */
object DiscoveryFacade:

  private val EmptyIntArr: Array[Int] = new Array[Int](0)
  private val EmptyBoolArr: Array[Boolean] = new Array[Boolean](0)
  private val EmptyStrArr: Array[String] = new Array[String](0)

  private def safeWrapBytes(arr: Array[Byte]): IArray[Byte] =
    if arr == null then IArray.empty else SoaGuards.wrapReadOnly(arr)

  private def safeWrapInts(arr: Array[Int]): IArray[Int] =
    if arr == null then IArray.empty else SoaGuards.wrapReadOnly(arr)

  private def safeWrapDoubles(arr: Array[Double]): IArray[Double] =
    if arr == null then IArray.empty else SoaGuards.wrapReadOnly(arr)

  private def safeWrapBooleans(arr: Array[Boolean]): IArray[Boolean] =
    if arr == null then IArray.empty else SoaGuards.wrapReadOnly(arr)

  private def safeWrapStrings(arr: Array[String]): IArray[String] =
    if arr == null then IArray.empty else SoaGuards.wrapReadOnly(arr)

  private def toVersionKeyDto(v: VersionKey): VersionKeyDto =
    new VersionKeyDto(
      queryStem = v.queryStem,
      normalizedKey = v.normalizedKey.raw,
      cjkCount = v.cjkCount,
      alnumCount = v.alnumCount,
      hasPartNumber = v.partNumber.isDefined,
      partNumber = v.partNumber.map(_.raw).getOrElse(-1),
      partKindOrd = v.partKind.ordinalCode,
      isMiddleKanjiMarker = v.isMiddleKanjiMarker,
      stemWithoutPart = v.stemWithoutPart.raw
    )

  private def toParsedSeriesDto(p: ParsedSeriesTitle): ParsedSeriesTitleDto =
    new ParsedSeriesTitleDto(
      seriesStem = p.seriesStem.raw,
      queryStem = p.queryStem,
      hasPartNumber = p.partNumber.isDefined,
      partNumber = p.partNumber.map(_.raw).getOrElse(-1),
      cjkCount = p.cjkCount,
      alnumCount = p.alnumCount,
      partKindOrd = p.partKind.ordinalCode,
      isMiddleKanjiMarker = p.isMiddleKanjiMarker,
      baseStemBeforeSubtitle = p.baseStemBeforeSubtitle.raw
    )

  private def fromParsedSeriesDto(dto: ParsedSeriesTitleDto): Option[ParsedSeriesTitle] =
    if dto == null then None
    else
      Some(
        ParsedSeriesTitle(
          seriesStem = NormalizedStem(SeriesStemEngine.nonNull(dto.seriesStem)),
          queryStem = SeriesStemEngine.nonNull(dto.queryStem),
          partNumber = if dto.hasPartNumber then Some(PartNum(dto.partNumber)) else None,
          cjkCount = dto.cjkCount,
          alnumCount = dto.alnumCount,
          partKind = PartResolutionKind.fromOrdinalCode(dto.partKindOrd),
          isMiddleKanjiMarker = dto.isMiddleKanjiMarker,
          baseStemBeforeSubtitle = NormalizedStem(SeriesStemEngine.nonNull(dto.baseStemBeforeSubtitle))
        )
      )

  private def toSeriesMatchDto(m: SeriesMatchResult): SeriesMatchDto =
    new SeriesMatchDto(
      isSeries = m.isSeries,
      hasAnchorPart = m.anchorPart.isDefined,
      anchorPart = m.anchorPart.map(_.raw).getOrElse(-1),
      hasCandidatePart = m.candidatePart.isDefined,
      candidatePart = m.candidatePart.map(_.raw).getOrElse(-1),
      confidence = m.confidence.raw,
      anchorPartKindOrd = m.anchorPartKind.ordinalCode,
      candidatePartKindOrd = m.candidatePartKind.ordinalCode
    )

  private def toWorkClassificationDto(c: WorkClassification): WorkClassificationDto =
    new WorkClassificationDto(
      kindOrd = c.kind.ordinalCode,
      confidence = c.confidence.raw,
      hasResolvedAnchorPart = c.resolvedAnchorPart.isDefined,
      resolvedAnchorPart = c.resolvedAnchorPart.map(_.raw).getOrElse(-1),
      hasResolvedCandidatePart = c.resolvedCandidatePart.isDefined,
      resolvedCandidatePart = c.resolvedCandidatePart.map(_.raw).getOrElse(-1),
      seriesStemKey = c.seriesStemKey.raw
    )

  private def unpackClassifiedBucket(
      items: IArray[ClassifiedIndex]
  ): (indices: Array[Int], dtos: Array[WorkClassificationDto]) =
    val n = items.length
    val idxs = new Array[Int](n)
    val dtos = new Array[WorkClassificationDto](n)
    var i = 0
    while i < n do
      val entry = items(i)
      idxs(i) = entry.batchIndex
      dtos(i) = toWorkClassificationDto(entry.classification)
      i += 1
    (indices = idxs, dtos = dtos)

  private def toPoolClassificationDto(res: PoolClassificationResult): PoolClassificationDto =
    val ed = unpackClassifiedBucket(res.sameWorkEditions)
    val sib = unpackClassifiedBucket(res.seriesSiblings)
    val dist = unpackClassifiedBucket(res.distinctWorks)
    new PoolClassificationDto(
      clusterHasThreePartSignal = res.clusterHasThreePartSignal,
      hasResolvedAnchorPart = res.resolvedAnchorPart.isDefined,
      resolvedAnchorPart = res.resolvedAnchorPart.map(_.raw).getOrElse(-1),
      editionIndices = ed.indices,
      editionClassifications = ed.dtos,
      siblingIndices = sib.indices,
      siblingClassifications = sib.dtos,
      distinctIndices = dist.indices,
      distinctClassifications = dist.dtos
    )

  private def toPlanHandle(plan: RelatedPlan): RelatedPlanHandle =
    val tiersArr = new Array[QueryTierDto](plan.tiers.length)
    var ti = 0
    while ti < plan.tiers.length do
      val t = plan.tiers(ti)
      tiersArr(ti) = new QueryTierDto(
        tierNumber = t.tierNumber,
        label = t.label,
        query = t.query,
        maxPages = t.maxPages,
        sortOrd = t.sort.ordinalCode,
        isSeriesTier = t.isSeriesTier,
        isUnnumberedSeriesProbe = t.isUnnumberedSeriesProbe
      )
      ti += 1

    val targetsArr = new Array[CrossArtistTargetDto](plan.crossArtistTargets.length)
    var ci = 0
    while ci < plan.crossArtistTargets.length do
      val ct = plan.crossArtistTargets(ci)
      targetsArr(ci) = new CrossArtistTargetDto(
        sourceTagIndex = ct.sourceTagIndex,
        tagId = ct.tagId,
        tagTypeId = ct.tagTypeId,
        tagName = ct.tagName,
        tagRawCount = ct.tagRawCount
      )
      ci += 1

    new RelatedPlanHandle(
      plan = plan,
      sourceGalleryId = plan.sourceGalleryId.raw,
      preferredLanguageOrd = plan.preferredLanguage.ordinalCode,
      tiers = tiersArr,
      tagWeightKeys = Array.tabulate(plan.tagWeightKeys.length)(plan.tagWeightKeys),
      tagWeightValues = Array.tabulate(plan.tagWeightValues.length)(plan.tagWeightValues),
      avoidedTagKeys = Array.tabulate(plan.avoidedTagKeys.length)(plan.avoidedTagKeys),
      anchorNorm = plan.anchorNorm,
      anchorArtists = plan.anchorArtists.toArray,
      anchorGroups = plan.anchorGroups.toArray,
      anchorCreatorKeys = plan.anchorCreatorKeys.toArray,
      anchorParodies = plan.anchorParodies.toArray,
      anchorCharacters = plan.anchorCharacters.toArray,
      anchorNonMegaTagKeys = plan.anchorNonMegaTagKeys.toArray,
      crossArtistTargets = targetsArr
    )

  private def toOtherVersionsVerifyDto(res: OtherVersionsVerifyResult): OtherVersionsVerifyDto =
    new OtherVersionsVerifyDto(
      rankedBatchIndices = res.rankedBatchIndices,
      confidences = res.confidences,
      pageDeltas = res.pageDeltas,
      isLocalFlags = res.isLocalFlags,
      badges = res.badges
    )

  private def flattenBlendedEntries(
      entries: IArray[BlendedEntryItem]
  ): (
      indices: Array[Int],
      isOffline: Array[Boolean],
      isSeries: Array[Boolean],
      badges: Array[String],
      isAvoided: Array[Boolean]
  ) =
    val n = entries.length
    val idxs = new Array[Int](n)
    val off = new Array[Boolean](n)
    val ser = new Array[Boolean](n)
    val badges = new Array[String](n)
    val av = new Array[Boolean](n)
    var i = 0
    while i < n do
      val e = entries(i)
      idxs(i) = e.batchIndex
      off(i) = e.isOffline
      ser(i) = e.isSeries
      badges(i) = e.relationBadge.orNull
      av(i) = e.isAvoided
      i += 1
    (indices = idxs, isOffline = off, isSeries = ser, badges = badges, isAvoided = av)

  private def requirePlanHandle(planHandle: RelatedPlanHandle): RelatedPlan =
    if planHandle == null then throw new IllegalArgumentException("planHandle must not be null")
    planHandle.plan

  /* ======================= SeriesStemEngine Facade ======================= */

  def isCjkOrKana(ch: Char): Boolean =
    SeriesStemEngine.isCjkOrKana(ch)

  def foldFullwidthChar(ch: Char): Char =
    SeriesStemEngine.foldFullwidthChar(ch)

  def circledNumeralValue(ch: Char): Int =
    SeriesStemEngine.circledNumeralValue(ch)

  def stripAllBracketPairs(raw: String): String =
    SeriesStemEngine.stripAllBracketPairs(raw)

  def extractVersionKey(rawTitle: String): VersionKeyDto =
    toVersionKeyDto(SeriesStemEngine.extractVersionKey(rawTitle))

  def extractSeriesStemAndPart(rawTitle: String): ParsedSeriesTitleDto =
    toParsedSeriesDto(SeriesStemEngine.extractSeriesStemAndPart(rawTitle))

  def osaDistance(a: String, b: String, maxDist: Int): Int =
    SeriesStemEngine.osaDistance(SeriesStemEngine.nonNull(a), SeriesStemEngine.nonNull(b), maxDist)

  def osaSimilarity(a: String, b: String): Double =
    SeriesStemEngine.osaSimilarity(a, b)

  def extractLatinTitleCandidates(
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String
  ): Array[String] =
    val res = SeriesStemEngine.extractLatinTitleCandidates(titlePretty, titleEnglish, fallbackTitle)
    Array.tabulate(res.length)(res)

  def extractPreferredRomajiQueryStem(titleEnglish: String, titlePretty: String): String =
    SeriesStemEngine.extractPreferredRomajiQueryStem(titleEnglish, titlePretty)

  def extractBestParsedPart(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String
  ): ParsedSeriesTitleDto =
    SeriesStemEngine
      .extractBestParsedPart(titleJapanese, titlePretty, titleEnglish, fallbackTitle) match
      case Some(p) => toParsedSeriesDto(p)
      case None    => null

  def extractBestPartNumber(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String,
      clusterHasThreePartSignal: Boolean
  ): Int =
    SeriesStemEngine
      .extractBestPartNumber(
        titleJapanese = titleJapanese,
        titlePretty = titlePretty,
        titleEnglish = titleEnglish,
        fallbackTitle = fallbackTitle,
        clusterHasThreePartSignal = clusterHasThreePartSignal
      ) match
      case Some(p) => p.raw
      case None    => -1

  def clusterHasThreePartSignal(
      partNumbers: Array[Int],
      partKindOrds: Array[Int],
      isMiddleKanjiFlags: Array[Boolean]
  ): Boolean =
    val nums = safeWrapInts(partNumbers)
    val kinds = safeWrapInts(partKindOrds)
    val middles = safeWrapBooleans(isMiddleKanjiFlags)
    SoaGuards.requireLength("partKindOrds", kinds.length, nums.length)
    SoaGuards.requireLength("isMiddleKanjiFlags", middles.length, nums.length)
    val parsed = new Array[ParsedSeriesTitle](nums.length)
    var i = 0
    while i < nums.length do
      val pn = nums(i)
      parsed(i) = ParsedSeriesTitle(
        seriesStem = NormalizedStem.Empty,
        queryStem = "",
        partNumber = if pn >= 0 then Some(PartNum(pn)) else None,
        cjkCount = 0,
        alnumCount = 0,
        partKind = PartResolutionKind.fromOrdinalCode(kinds(i)),
        isMiddleKanjiMarker = middles(i),
        baseStemBeforeSubtitle = NormalizedStem.Empty
      )
      i += 1
    SeriesStemEngine.clusterHasThreePartSignal(IArray.unsafeFromArray(parsed))

  def scoreSeriesStemPair(
      a: ParsedSeriesTitleDto,
      c: ParsedSeriesTitleDto,
      sameCreator: Boolean,
      sameParody: Boolean
  ): Double =
    SeriesStemEngine
      .scoreSeriesStemPair(
        aOpt = fromParsedSeriesDto(a),
        cOpt = fromParsedSeriesDto(c),
        sameCreator = sameCreator,
        sameParody = sameParody
      )
      .raw

  def extractPreferredSeriesQueryStems(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String
  ): Array[ParsedSeriesTitleDto] =
    val stems = SeriesStemEngine.extractPreferredSeriesQueryStems(
      titleJapanese = titleJapanese,
      titlePretty = titlePretty,
      titleEnglish = titleEnglish,
      fallbackTitle = fallbackTitle
    )
    val out = new Array[ParsedSeriesTitleDto](2)
    out(0) = stems.jp match
      case Some(p) => toParsedSeriesDto(p)
      case None    => null
    out(1) = stems.en match
      case Some(p) => toParsedSeriesDto(p)
      case None    => null
    out

  def hasColorizedMarker(
      titleJapanese: String,
      titleEnglish: String,
      fallbackTitle: String,
      tagTypeIds: Array[Byte],
      tagNames: Array[String]
  ): Boolean =
    val types = safeWrapBytes(tagTypeIds)
    val names = safeWrapStrings(tagNames)
    SoaGuards.requireLength("tagNames", names.length, types.length)
    SeriesStemEngine.hasColorizedMarker(
      titleJapanese = titleJapanese,
      titleEnglish = titleEnglish,
      fallbackTitle = fallbackTitle,
      tagTypeIds = types,
      tagNames = names,
      tagStart = 0,
      tagEnd = types.length
    )

  def hasUncensoredMarker(
      titleJapanese: String,
      titleEnglish: String,
      fallbackTitle: String,
      tagTypeIds: Array[Byte],
      tagNames: Array[String]
  ): Boolean =
    val types = safeWrapBytes(tagTypeIds)
    val names = safeWrapStrings(tagNames)
    SoaGuards.requireLength("tagNames", names.length, types.length)
    SeriesStemEngine.hasUncensoredMarker(
      titleJapanese = titleJapanese,
      titleEnglish = titleEnglish,
      fallbackTitle = fallbackTitle,
      tagTypeIds = types,
      tagNames = names,
      tagStart = 0,
      tagEnd = types.length
    )

  def looksLikeNumberedSeriesWork(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      tagTypeIds: Array[Byte],
      tagNames: Array[String]
  ): Boolean =
    val types = safeWrapBytes(tagTypeIds)
    val names = safeWrapStrings(tagNames)
    SoaGuards.requireLength("tagNames", names.length, types.length)
    SeriesStemEngine.looksLikeNumberedSeriesWork(
      titleJapanese = titleJapanese,
      titlePretty = titlePretty,
      titleEnglish = titleEnglish,
      tagTypeIds = types,
      tagNames = names,
      tagStart = 0,
      tagEnd = types.length
    )

  /* Returns bitmask: bit 0 = sameCreator, bit 1 = sameParody */
  def checkCreatorAndParodyOverlapPacked(
      tagTypeIdsA: Array[Byte],
      tagNamesA: Array[String],
      tagTypeIdsB: Array[Byte],
      tagNamesB: Array[String]
  ): Int =
    val typesA = safeWrapBytes(tagTypeIdsA)
    val namesA = safeWrapStrings(tagNamesA)
    val typesB = safeWrapBytes(tagTypeIdsB)
    val namesB = safeWrapStrings(tagNamesB)
    SoaGuards.requireLength("tagNamesA", namesA.length, typesA.length)
    SoaGuards.requireLength("tagNamesB", namesB.length, typesB.length)
    val ov = SeriesStemEngine.checkCreatorAndParodyOverlap(
      tagTypeIdsA = typesA,
      tagNamesA = namesA,
      startA = 0,
      endA = typesA.length,
      tagTypeIdsB = typesB,
      tagNamesB = namesB,
      startB = 0,
      endB = typesB.length
    )
    (if ov.sameCreator then 1 else 0) | (if ov.sameParody then 2 else 0)

  def isSameEditionTranslation(
      anchorJp: String,
      anchorPretty: String,
      anchorEng: String,
      anchorPages: Int,
      hasAnchorPart: Boolean,
      anchorPart: Int,
      candJp: String,
      candPretty: String,
      candEng: String,
      candPages: Int,
      hasCandPart: Boolean,
      candPart: Int,
      sameCreator: Boolean
  ): Boolean =
    SeriesStemEngine.isSameEditionTranslation(
      anchorJp = anchorJp,
      anchorPretty = anchorPretty,
      anchorEng = anchorEng,
      anchorPages = PageCount(anchorPages),
      anchorPart = if hasAnchorPart then Some(PartNum(anchorPart)) else None,
      candJp = candJp,
      candPretty = candPretty,
      candEng = candEng,
      candPages = PageCount(candPages),
      candPart = if hasCandPart then Some(PartNum(candPart)) else None,
      sameCreator = sameCreator
    )

  private inline def requireBatchIndex(name: String, idx: Int, count: Int): Unit =
    if idx < 0 || idx >= count then
      throw new IllegalArgumentException(s"SoA index '$name'=$idx out of bounds [0, $count)")

  def isSameEditionTranslationAt(
      anchorIdx: Int,
      candIdx: Int,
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
  ): Boolean =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    requireBatchIndex("anchorIdx", anchorIdx, batch.count)
    requireBatchIndex("candIdx", candIdx, batch.count)
    SeriesStemEngine.isSameEditionTranslationAt(batch, anchorIdx, candIdx)

  def matchSeriesSibling(
      anchorTitleJp: String,
      anchorTitlePretty: String,
      anchorTitleEng: String,
      anchorPages: Int,
      sameCreator: Boolean,
      sameParody: Boolean,
      candTitleJp: String,
      candTitlePretty: String,
      candTitleEng: String,
      candFallbackTitle: String,
      candPages: Int
  ): SeriesMatchDto =
    toSeriesMatchDto(
      SeriesStemEngine.matchSeriesSibling(
        anchorTitleJp = anchorTitleJp,
        anchorTitlePretty = anchorTitlePretty,
        anchorTitleEng = anchorTitleEng,
        anchorPages = PageCount(anchorPages),
        sameCreator = sameCreator,
        sameParody = sameParody,
        candTitleJp = candTitleJp,
        candTitlePretty = candTitlePretty,
        candTitleEng = candTitleEng,
        candFallbackTitle = candFallbackTitle,
        candPages = PageCount(candPages)
      )
    )

  def matchSeriesSiblingAt(
      anchorIdx: Int,
      candIdx: Int,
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
  ): SeriesMatchDto =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    requireBatchIndex("anchorIdx", anchorIdx, batch.count)
    requireBatchIndex("candIdx", candIdx, batch.count)
    toSeriesMatchDto(SeriesStemEngine.matchSeriesSiblingAt(batch, anchorIdx, candIdx))

  def matchSeriesSiblingTitles(
      anchorTitle: String,
      anchorTagTypeIds: Array[Byte],
      anchorTagNames: Array[String],
      candidateTitle: String,
      candidateTagTypeIds: Array[Byte],
      candidateTagNames: Array[String]
  ): SeriesMatchDto =
    val aTypes = safeWrapBytes(anchorTagTypeIds)
    val aNames = safeWrapStrings(anchorTagNames)
    val cTypes = safeWrapBytes(candidateTagTypeIds)
    val cNames = safeWrapStrings(candidateTagNames)
    SoaGuards.requireLength("anchorTagNames", aNames.length, aTypes.length)
    SoaGuards.requireLength("candidateTagNames", cNames.length, cTypes.length)
    toSeriesMatchDto(
      SeriesStemEngine.matchSeriesSiblingTitles(
        anchorTitle = anchorTitle,
        anchorTagTypeIds = aTypes,
        anchorTagNames = aNames,
        candidateTitle = candidateTitle,
        candidateTagTypeIds = cTypes,
        candidateTagNames = cNames
      )
    )

  /* ====================== WorkRelationEngine Facade ====================== */

  def classifyPool(
      anchorIdx: Int,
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
  ): PoolClassificationDto =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    toPoolClassificationDto(WorkRelationEngine.classifyPool(anchorIdx, batch))

  def classifySingle(
      anchorIdx: Int,
      candIdx: Int,
      clusterHasThreePartSignal: Boolean,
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
  ): WorkClassificationDto =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    requireBatchIndex("anchorIdx", anchorIdx, batch.count)
    requireBatchIndex("candIdx", candIdx, batch.count)
    toWorkClassificationDto(
      WorkRelationEngine.classifySingleAt(batch, anchorIdx, candIdx, clusterHasThreePartSignal)
    )

  def areSameEdition(
      idxA: Int,
      idxB: Int,
      clusterHasThreePartSignal: Boolean,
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
  ): Boolean =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    requireBatchIndex("idxA", idxA, batch.count)
    requireBatchIndex("idxB", idxB, batch.count)
    WorkRelationEngine.areSameEditionAt(batch, idxA, idxB, clusterHasThreePartSignal)

  def belongsToAnchorSeriesCluster(
      anchorIdx: Int,
      candIdx: Int,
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
  ): Boolean =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    requireBatchIndex("anchorIdx", anchorIdx, batch.count)
    requireBatchIndex("candIdx", candIdx, batch.count)
    WorkRelationEngine.belongsToAnchorSeriesCluster(
      WorkRelationEngine.buildProfile(batch, anchorIdx),
      WorkRelationEngine.buildProfile(batch, candIdx)
    )

  def deduplicateRelatedEditions(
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
  ): Array[Int] =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    val offSet = if offlineIds == null then Set.empty[Int] else offlineIds.toSet
    val res = WorkRelationEngine.deduplicateRelatedEditions(
      batch = batch,
      preferredLanguage = GalleryLanguage.fromOrdinalSafe(preferredLanguageOrd),
      offlineIds = offSet
    )
    Array.tabulate(res.length)(res)

  /* ===================== RelatedPlannerEngine Facade ===================== */

  def isBoilerplateName(lowerName: String): Boolean =
    RelatedPlannerEngine.isBoilerplateName(lowerName)

  def isBoilerplateTag(tagTypeId: Int, tagName: String): Boolean =
    RelatedPlannerEngine.isBoilerplateTag(tagTypeId, tagName)

  def isMegaGenericTag(lowerName: String): Boolean =
    RelatedPlannerEngine.isMegaGenericTag(lowerName)

  def tagKey(tagTypeId: Int, tagName: String): String =
    RelatedPlannerEngine.tagKey(tagTypeId, tagName)

  def computeTagWeight(tagTypeId: Int, tagName: String, resolvedCount: Int): Double =
    RelatedPlannerEngine.computeTagWeight(tagTypeId, tagName, resolvedCount)

  def canonicalCreatorKey(rawName: String): String =
    RelatedPlannerEngine.canonicalCreatorKey(rawName)

  def primaryCreatorKey(tagTypeIds: Array[Byte], tagNames: Array[String]): String =
    val types = safeWrapBytes(tagTypeIds)
    val names = safeWrapStrings(tagNames)
    SoaGuards.requireLength("tagNames", names.length, types.length)
    RelatedPlannerEngine.primaryCreatorKey(types, names, 0, types.length).orNull

  def isAnchorCreator(
      planHandle: RelatedPlanHandle,
      tagTypeIds: Array[Byte],
      tagNames: Array[String]
  ): Boolean =
    val plan = requirePlanHandle(planHandle)
    val types = safeWrapBytes(tagTypeIds)
    val names = safeWrapStrings(tagNames)
    SoaGuards.requireLength("tagNames", names.length, types.length)
    RelatedPlannerEngine.isAnchorCreator(plan, types, names, 0, types.length)

  def countDistinctCrossArtists(
      anchorIdx: Int,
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
  ): Int =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    if anchorIdx < 0 || anchorIdx >= batch.count then
      throw new IllegalArgumentException(s"anchorIdx $anchorIdx out of bounds for GalleryBatch count ${batch.count}")
    RelatedPlannerEngine.countDistinctCrossArtists(batch, anchorIdx)

  def describeRelationBadge(
      hasAnchor: Boolean,
      anchorTagTypeIds: Array[Byte],
      anchorTagNames: Array[String],
      candTagTypeIds: Array[Byte],
      candTagNames: Array[String],
      isSeriesMatch: Boolean,
      isOfflineSaved: Boolean
  ): String =
    val cTypes = safeWrapBytes(candTagTypeIds)
    val cNames = safeWrapStrings(candTagNames)
    SoaGuards.requireLength("candTagNames", cNames.length, cTypes.length)
    val anchorProfileOpt =
      if !hasAnchor then None
      else
        val aTypes = safeWrapBytes(anchorTagTypeIds)
        val aNames = safeWrapStrings(anchorTagNames)
        SoaGuards.requireLength("anchorTagNames", aNames.length, aTypes.length)
        Some(RelatedPlannerEngine.extractAnchorBadgeProfileFromArrays(aTypes, aNames, 0, aTypes.length))
    RelatedPlannerEngine
      .describeRelationBadgeWithProfile(
        anchorProfileOpt = anchorProfileOpt,
        candTagTypeIds = cTypes,
        candTagNames = cNames,
        start = 0,
        end = cTypes.length,
        isSeriesMatch = isSeriesMatch,
        isOfflineSaved = isOfflineSaved
      )
      .orNull

  def buildRelatedPlan(
      sourceGalleryId: Int,
      sourceTagIds: Array[Int],
      sourceTagTypeIds: Array[Byte],
      sourceTagNames: Array[String],
      sourceTagRawCounts: Array[Int],
      sourceTagResolvedCounts: Array[Int],
      sourceLanguageOrd: Int,
      userOnlyLanguageOrd: Int,
      avoidedTagTypeIds: Array[Byte],
      avoidedTagNames: Array[String],
      anchorTitleJapanese: String,
      anchorTitlePretty: String,
      anchorTitleEnglish: String,
      includeSeriesTierZero: Boolean
  ): RelatedPlanHandle =
    val sIds = safeWrapInts(sourceTagIds)
    val sTypes = safeWrapBytes(sourceTagTypeIds)
    val sNames = safeWrapStrings(sourceTagNames)
    val sRawCounts = safeWrapInts(sourceTagRawCounts)
    val sResCounts = safeWrapInts(sourceTagResolvedCounts)
    val n = sNames.length
    SoaGuards.requireLength("sourceTagIds", sIds.length, n)
    SoaGuards.requireLength("sourceTagTypeIds", sTypes.length, n)
    SoaGuards.requireLength("sourceTagRawCounts", sRawCounts.length, n)
    SoaGuards.requireLength("sourceTagResolvedCounts", sResCounts.length, n)

    val avTypes = safeWrapBytes(avoidedTagTypeIds)
    val avNames = safeWrapStrings(avoidedTagNames)
    SoaGuards.requireLength("avoidedTagNames", avNames.length, avTypes.length)

    val plan = RelatedPlannerEngine.buildPlan(
      sourceGalleryId = GalleryId(sourceGalleryId),
      sourceTagIds = sIds,
      sourceTagTypeIds = sTypes,
      sourceTagNames = sNames,
      sourceTagRawCounts = sRawCounts,
      sourceTagResolvedCounts = sResCounts,
      sourceLanguage = GalleryLanguage.fromOrdinalSafe(sourceLanguageOrd),
      userOnlyLanguage = GalleryLanguage.fromOrdinalSafe(userOnlyLanguageOrd),
      avoidedTagTypeIds = avTypes,
      avoidedTagNames = avNames,
      anchorTitleJapanese = anchorTitleJapanese,
      anchorTitlePretty = anchorTitlePretty,
      anchorTitleEnglish = anchorTitleEnglish,
      includeSeriesTierZero = includeSeriesTierZero
    )
    toPlanHandle(plan)

  def createRelatedPlanHandle(
      sourceGalleryId: Int,
      preferredLanguageOrd: Int,
      tagWeightKeys: Array[String],
      tagWeightValues: Array[Double],
      avoidedTagKeys: Array[String],
      anchorNorm: Double,
      anchorArtists: Array[String],
      anchorGroups: Array[String],
      anchorCreatorKeys: Array[String],
      anchorParodies: Array[String],
      anchorCharacters: Array[String],
      anchorNonMegaTagKeys: Array[String]
  ): RelatedPlanHandle =
    val wKeys = safeWrapStrings(tagWeightKeys)
    val wVals = safeWrapDoubles(tagWeightValues)
    SoaGuards.requireLength("tagWeightValues", wVals.length, wKeys.length)
    val plan = RelatedPlannerEngine.buildManualPlan(
      sourceGalleryId = GalleryId(sourceGalleryId),
      preferredLanguage = GalleryLanguage.fromOrdinalSafe(preferredLanguageOrd),
      tagWeightKeys = wKeys,
      tagWeightValues = wVals,
      avoidedTagKeys = safeWrapStrings(avoidedTagKeys),
      anchorNorm = anchorNorm,
      anchorArtists = safeWrapStrings(anchorArtists),
      anchorGroups = safeWrapStrings(anchorGroups),
      anchorCreatorKeys = safeWrapStrings(anchorCreatorKeys),
      anchorParodies = safeWrapStrings(anchorParodies),
      anchorCharacters = safeWrapStrings(anchorCharacters),
      anchorNonMegaTagKeys = safeWrapStrings(anchorNonMegaTagKeys)
    )
    toPlanHandle(plan)

  def hasAvoidedTag(
      planHandle: RelatedPlanHandle,
      tagTypeIds: Array[Byte],
      tagNames: Array[String]
  ): Boolean =
    val plan = requirePlanHandle(planHandle)
    val types = safeWrapBytes(tagTypeIds)
    val names = safeWrapStrings(tagNames)
    SoaGuards.requireLength("tagNames", names.length, types.length)
    RelatedPlannerEngine.hasAvoidedTag(plan, types, names, 0, types.length)

  def passesRelevanceGate(
      planHandle: RelatedPlanHandle,
      candTagTypeIds: Array[Byte],
      candTagNames: Array[String],
      candTagResolvedCounts: Array[Int],
      isSeriesMatch: Boolean,
      isBehavioralSeed: Boolean
  ): Boolean =
    val plan = requirePlanHandle(planHandle)
    val types = safeWrapBytes(candTagTypeIds)
    val names = safeWrapStrings(candTagNames)
    val counts = safeWrapInts(candTagResolvedCounts)
    SoaGuards.requireLength("candTagNames", names.length, types.length)
    SoaGuards.requireLength("candTagResolvedCounts", counts.length, types.length)
    RelatedPlannerEngine.passesRelevanceGate(
      plan = plan,
      tagTypeIds = types,
      tagNames = names,
      tagResolvedCounts = counts,
      start = 0,
      end = types.length,
      isSeriesMatch = isSeriesMatch,
      isBehavioralSeed = isBehavioralSeed
    )

  def scoreCandidate(
      planHandle: RelatedPlanHandle,
      candidateLanguageOrd: Int,
      candTagTypeIds: Array[Byte],
      candTagNames: Array[String],
      candTagResolvedCounts: Array[Int],
      isBehavioralSeed: Boolean
  ): Double =
    val plan = requirePlanHandle(planHandle)
    val types = safeWrapBytes(candTagTypeIds)
    val names = safeWrapStrings(candTagNames)
    val counts = safeWrapInts(candTagResolvedCounts)
    SoaGuards.requireLength("candTagNames", names.length, types.length)
    SoaGuards.requireLength("candTagResolvedCounts", counts.length, types.length)
    RelatedPlannerEngine.scoreCandidate(
      plan = plan,
      candidateLanguage = GalleryLanguage.fromOrdinalSafe(candidateLanguageOrd),
      tagTypeIds = types,
      tagNames = names,
      tagResolvedCounts = counts,
      start = 0,
      end = types.length,
      isBehavioralSeed = isBehavioralSeed
    )

  def rerankWithMmr(
      planHandle: RelatedPlanHandle,
      seriesFlags: Array[Boolean],
      behavioralSeedFlags: Array[Boolean],
      lambda: Double,
      mmrWindow: Int,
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
  ): Array[Int] =
    val plan = requirePlanHandle(planHandle)
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    RelatedPlannerEngine.rerankWithMmr(
      plan = plan,
      batch = batch,
      seriesFlags = safeWrapBooleans(seriesFlags),
      behavioralSeedFlags = safeWrapBooleans(behavioralSeedFlags),
      lambda = lambda,
      mmrWindow = mmrWindow
    )

  def filterAndRankCandidates(
      planHandle: RelatedPlanHandle,
      seenIds: Array[Int],
      removeAvoided: Boolean,
      enforceRelevanceGate: Boolean,
      seriesFlags: Array[Boolean],
      behavioralSeedFlags: Array[Boolean],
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
  ): Array[Int] =
    val plan = requirePlanHandle(planHandle)
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    RelatedPlannerEngine.filterAndRankCandidates(
      plan = plan,
      batch = batch,
      initialSeenIds = safeWrapInts(seenIds),
      removeAvoided = removeAvoided,
      enforceRelevanceGate = enforceRelevanceGate,
      seriesFlags = safeWrapBooleans(seriesFlags),
      behavioralSeedFlags = safeWrapBooleans(behavioralSeedFlags)
    )

  /* ====================== OtherVersionsCore Facade ======================= */

  def hasAllCoreLanguages(anchorLanguageOrd: Int, versionLanguageOrdinals: Array[Byte]): Boolean =
    OtherVersionsCore.hasAllCoreLanguages(
      anchorLanguage = GalleryLanguage.fromOrdinalSafe(anchorLanguageOrd),
      versionLangOrdinals = safeWrapBytes(versionLanguageOrdinals)
    )

  def buildDualAnchorQueries(
      titleJp: String,
      titlePretty: String,
      titleEn: String,
      pageCount: Int,
      tagTypeIds: Array[Byte],
      tagNames: Array[String],
      creatorGlobalCounts: Array[Int]
  ): Array[String] =
    OtherVersionsCore.buildDualAnchorQueries(
      titleJp = titleJp,
      titlePretty = titlePretty,
      titleEn = titleEn,
      pageCount = pageCount,
      tagTypeIds = safeWrapBytes(tagTypeIds),
      tagNames = safeWrapStrings(tagNames),
      creatorGlobalCounts = safeWrapInts(creatorGlobalCounts)
    )

  /* Returns length-2 array [queryOrNull, labelOrNull] */
  def buildFallbackCreatorSearch(
      titleJp: String,
      titlePretty: String,
      titleEn: String,
      tagTypeIds: Array[Byte],
      tagNames: Array[String]
  ): Array[String] =
    val res = OtherVersionsCore.buildFallbackCreatorSearch(
      titleJp = titleJp,
      titlePretty = titlePretty,
      titleEn = titleEn,
      tagTypeIds = safeWrapBytes(tagTypeIds),
      tagNames = safeWrapStrings(tagNames)
    )
    val out = new Array[String](2)
    out(0) = res.query.orNull
    out(1) = res.label.orNull
    out

  def buildVersionBadges(
      languageOrd: Int,
      titleJp: String,
      titleEn: String,
      fallbackTitle: String,
      tagTypeIds: Array[Byte],
      tagNames: Array[String],
      isLocal: Boolean
  ): Array[String] =
    val types = safeWrapBytes(tagTypeIds)
    val names = safeWrapStrings(tagNames)
    SoaGuards.requireLength("tagNames", names.length, types.length)
    OtherVersionsCore.buildVersionBadges(
      language = GalleryLanguage.fromOrdinalSafe(languageOrd),
      titleJp = titleJp,
      titleEn = titleEn,
      fallbackTitle = fallbackTitle,
      tagTypeIds = types,
      tagNames = names,
      tagStart = 0,
      tagEnd = types.length,
      isLocal = isLocal
    )

  def deduplicateOtherVersionIndices(
      anchorIdx: Int,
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
  ): Array[Int] =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    OtherVersionsCore.deduplicateAndEnrichIndices(batch, anchorIdx)

  def verifyAndRankOtherVersions(
      anchorIdx: Int,
      localLibraryIds: Array[Int],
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
  ): OtherVersionsVerifyDto =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    toOtherVersionsVerifyDto(
      OtherVersionsCore.verifyAndRankCandidates(batch, anchorIdx, safeWrapInts(localLibraryIds))
    )

  def classifyOfflineOtherVersionsOnce(
      offlineCount: Int,
      localLibraryIds: Array[Int],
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
  ): OfflinePreclassifyDto =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    val res = OtherVersionsCore.classifyOfflineCandidatesOnce(
      batch = batch,
      offlineCount = offlineCount,
      localLibraryIds = safeWrapInts(localLibraryIds)
    )
    new OfflinePreclassifyDto(
      verified = toOtherVersionsVerifyDto(res.verified),
      retainedBatchIndices = res.retainedBatchIndices
    )

  /* ====================== RelatedBlendedCore Facade ====================== */

  def shouldIdleExpandDetail(
      hasExpandedOnline: Boolean,
      allBlendedCount: Int,
      seriesCount: Int,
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
  ): Boolean =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    RelatedBlendedCore.shouldIdleExpandDetail(
      batch = batch,
      hasExpandedOnline = hasExpandedOnline,
      allBlendedCount = allBlendedCount,
      seriesCount = seriesCount
    )

  def computeBlendedCore(
      onlineCount: Int,
      offlineSeriesCount: Int,
      offlineSimilarCount: Int,
      behavioralSeedIds: Array[Int],
      offlineLibraryIds: Array[Int],
      avoidedTagTypeIds: Array[Byte],
      avoidedTagNames: Array[String],
      feedLanguageOrd: Int,
      removeAvoided: Boolean,
      hasExpandedOnline: Boolean,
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
  ): BlendedComputeDto =
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    val res = RelatedBlendedCore.computeBlendedCore(
      batch = batch,
      onlineCount = onlineCount,
      offlineSeriesCount = offlineSeriesCount,
      offlineSimilarCount = offlineSimilarCount,
      behavioralSeedIds = safeWrapInts(behavioralSeedIds),
      offlineLibraryIds = safeWrapInts(offlineLibraryIds),
      avoidedTagTypeIds = safeWrapBytes(avoidedTagTypeIds),
      avoidedTagNames = safeWrapStrings(avoidedTagNames),
      feedLanguage = GalleryLanguage.fromOrdinalSafe(feedLanguageOrd),
      removeAvoided = removeAvoided,
      hasExpandedOnline = hasExpandedOnline
    )
    val ser = flattenBlendedEntries(res.seriesEntries)
    val nonSer = flattenBlendedEntries(res.nonSeriesEntries)
    val off = flattenBlendedEntries(res.offlineOnlyEntries)
    val onl = flattenBlendedEntries(res.onlineOnlyEntries)
    new BlendedComputeDto(
      anchorId = res.anchorId,
      hasExpandedOnline = res.hasExpandedOnline,
      seriesIndices = ser.indices,
      seriesIsOffline = ser.isOffline,
      seriesBadges = ser.badges,
      seriesIsAvoided = ser.isAvoided,
      nonSeriesIndices = nonSer.indices,
      nonSeriesIsOffline = nonSer.isOffline,
      nonSeriesBadges = nonSer.badges,
      nonSeriesIsAvoided = nonSer.isAvoided,
      offlineOnlyIndices = off.indices,
      offlineOnlyIsOffline = off.isOffline,
      offlineOnlyIsSeries = off.isSeries,
      offlineOnlyBadges = off.badges,
      offlineOnlyIsAvoided = off.isAvoided,
      onlineOnlyIndices = onl.indices,
      onlineOnlyIsOffline = onl.isOffline,
      onlineOnlyIsSeries = onl.isSeries,
      onlineOnlyBadges = onl.badges,
      onlineOnlyIsAvoided = onl.isAvoided,
      rawOnlinePoolIndices = res.rawOnlinePoolIndices
    )

  /*
   * clusterThreePartMode: -1 = auto-detect, 0 = false, 1 = true.
   * Populates anchorId + series* arrays on BlendedComputeDto.
   */
  def orderAndDeduplicateSeries(
      planHandle: RelatedPlanHandle,
      candidateIsOfflineFlags: Array[Boolean],
      feedLanguageOrd: Int,
      removeAvoided: Boolean,
      clusterThreePartMode: Int,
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
  ): BlendedComputeDto =
    val plan = requirePlanHandle(planHandle)
    val batch = GalleryBatch.wrapValidated(
      ids, folderPaths, langOrdinals, pageCounts, isLocalFlags,
      titleJp, titlePretty, titleEn, fallbackTitle,
      tagOffsets, tagIds, tagTypeIds, tagNames, tagResolvedCounts,
      rawTagOffsets, rawTagIds
    )
    val threePartOpt: Option[Boolean] =
      if clusterThreePartMode == 0 then Some(false)
      else if clusterThreePartMode == 1 then Some(true)
      else None
    val entries = RelatedBlendedCore.orderAndDeduplicateSeries(
      batch = batch,
      candidateIsOfflineFlags = safeWrapBooleans(candidateIsOfflineFlags),
      feedLanguage = GalleryLanguage.fromOrdinalSafe(feedLanguageOrd),
      plan = plan,
      removeAvoided = removeAvoided,
      clusterHasThreePartSignalOpt = threePartOpt
    )
    val ser = flattenBlendedEntries(entries)
    new BlendedComputeDto(
      anchorId = if batch.count > 0 then batch.ids(0) else 0,
      hasExpandedOnline = false,
      seriesIndices = ser.indices,
      seriesIsOffline = ser.isOffline,
      seriesBadges = ser.badges,
      seriesIsAvoided = ser.isAvoided,
      nonSeriesIndices = EmptyIntArr,
      nonSeriesIsOffline = EmptyBoolArr,
      nonSeriesBadges = EmptyStrArr,
      nonSeriesIsAvoided = EmptyBoolArr,
      offlineOnlyIndices = EmptyIntArr,
      offlineOnlyIsOffline = EmptyBoolArr,
      offlineOnlyIsSeries = EmptyBoolArr,
      offlineOnlyBadges = EmptyStrArr,
      offlineOnlyIsAvoided = EmptyBoolArr,
      onlineOnlyIndices = EmptyIntArr,
      onlineOnlyIsOffline = EmptyBoolArr,
      onlineOnlyIsSeries = EmptyBoolArr,
      onlineOnlyBadges = EmptyStrArr,
      onlineOnlyIsAvoided = EmptyBoolArr,
      rawOnlinePoolIndices = EmptyIntArr
    )
