package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, MutExt, SoaGuards}
import DomainTypes.{GalleryId, NormalizedStem, PageCount, PartNum, UnitScore}
import MutExt.*
import java.util.{ArrayList, HashSet, Locale}
import scala.annotation.switch

/*
 * Shared discovery tag constants reused across SeriesStemEngine,
 * WorkRelationEngine, and RelatedPlannerEngine to guarantee identical
 * boilerplate and mega-generic filtering behavior with Kotlin policies.
 */
object DiscoveryTagConstants:

  final val TagTypeUnknown = 0
  final val TagTypeParody = 1
  final val TagTypeCharacter = 2
  final val TagTypeTag = 3
  final val TagTypeArtist = 4
  final val TagTypeGroup = 5
  final val TagTypeLanguage = 6
  final val TagTypeCategory = 7

  final val SpecialLangJapaneseId = 6346
  final val SpecialLangEnglishId = 12227
  final val SpecialLangChineseId = 29963

  final val MegaTagCountThreshold = 45_000

  val BoilerplateStopList: HashSet[String] = SoaGuards.setFromPipe(
    "translated|english|japanese|chinese|doujinshi|manga|misc|artistcg|gamecg|imageset|western|" +
      "non-h|mosaic censorship|full censorship|uncensored|sole female|sole male|digital|" +
      "tankoubon|rewrite|multi-work series|story arc|incomplete|sample|replaced"
  )

  val MegaGenericTags: HashSet[String] = SoaGuards.setFromPipe(
    "big breasts|sole female|sole male|nakadashi|group|stockings|blowjob|schoolgirl uniform|" +
      "full color|anal|defloration|glasses|lolicon|shotacon|ahegao|paizuri|rape|x-ray|femdom"
  )

  inline def isBoilerplateName(lowerName: String): Boolean =
    lowerName == null || lowerName.isEmpty || BoilerplateStopList.contains(lowerName)

  inline def isMegaGenericTag(lowerName: String): Boolean =
    lowerName != null && MegaGenericTags.contains(lowerName)

/*
 * Closed work-relation ADT matching com.kana.meta.core.policy.WorkRelationKind:
 * 0=SAME_WORK_EDITION, 1=SERIES_SIBLING, 2=DISTINCT_WORK.
 */
enum WorkRelationKind extends java.lang.Enum[WorkRelationKind]:
  case SameWorkEdition, SeriesSibling, DistinctWork
  inline def ordinalCode: Int = this.ordinal

object WorkRelationKind:
  inline given CanEqual[WorkRelationKind, WorkRelationKind] = CanEqual.derived

  def fromOrdinalCode(code: Int): WorkRelationKind =
    (code: @switch) match
      case 0 => SameWorkEdition
      case 1 => SeriesSibling
      case _ => DistinctWork

final class WorkClassification(
    val kind: WorkRelationKind,
    val confidence: UnitScore,
    val resolvedAnchorPart: Option[PartNum],
    val resolvedCandidatePart: Option[PartNum],
    val seriesStemKey: NormalizedStem = NormalizedStem.Empty
)

final class ClassifiedIndex(
    val batchIndex: Int,
    val classification: WorkClassification
)

final class PoolClassificationResult(
    val clusterHasThreePartSignal: Boolean,
    val resolvedAnchorPart: Option[PartNum],
    val sameWorkEditions: IArray[ClassifiedIndex],
    val seriesSiblings: IArray[ClassifiedIndex],
    val distinctWorks: IArray[ClassifiedIndex]
)

final class TagOverlapStats(
    val shared: Int,
    val jaccard: Double,
    val overlapCoeff: Double,
    val minSize: Int
)

final class WorkProfile(
    val id: GalleryId,
    val localFolderPath: Option[String],
    val language: GalleryLanguage,
    val pageCount: PageCount,
    val jpVersion: VersionKey,
    val enVersion: VersionKey,
    val jpSeries: Option[ParsedSeriesTitle],
    val enSeries: Option[ParsedSeriesTitle],
    val bestPartParsed: Option[ParsedSeriesTitle],
    val creators: HashSet[String],
    val nonOriginalParodies: HashSet[String],
    val characters: HashSet[String],
    val specificContentTags: HashSet[String],
    val specificRawTagIds: HashSet[java.lang.Integer],
    val hasMultiWorkTag: Boolean,
    val isUncensored: Boolean,
    val isColorized: Boolean,
    val isDigital: Boolean,
    val latinVersions: IArray[VersionKey],
    val latinSeries: IArray[ParsedSeriesTitle]
):
  def resolvedPart(clusterHasThreePartSignal: Boolean): Option[PartNum] =
    bestPartParsed match
      case Some(p) => p.resolvePartNumber(clusterHasThreePartSignal)
      case None    => None

  def contributesThreePartSignal: Boolean =
    jpSeries match
      case Some(s) if WorkRelationEngine.seriesContributesThreePart(s) => return true
      case Some(_) | None                                              => ()
    enSeries match
      case Some(s) if WorkRelationEngine.seriesContributesThreePart(s) => return true
      case Some(_) | None                                              => ()
    var i = 0
    while i < latinSeries.length do
      if WorkRelationEngine.seriesContributesThreePart(latinSeries(i)) then return true
      i += 1
    false

  def hasDistinctEditionFlagFrom(other: WorkProfile): Boolean =
    isUncensored != other.isUncensored ||
      isColorized != other.isColorized ||
      isDigital != other.isDigital

/*
 * Zero-regex, zero-scala.collection, strictly symmetric work relation
 * classifier with 100% behavioral parity with WorkRelationClassifier.kt.
 */
object WorkRelationEngine:

  private final class LatinMatchStats(
      val anyComparable: Boolean,
      val anyFullExact: Boolean,
      val anyStemExact: Boolean,
      val bestStemSim: Double,
      val bestFullExactMinAlnum: Int,
      val bestStemExactMinAlnum: Int,
      val anyDistinctSubtitleSameStem: Boolean
  )

  private[discovery] val EmptyVersionKeys: IArray[VersionKey] =
    IArray.unsafeFromArray(new Array[VersionKey](0))

  private[discovery] val EmptyParsedSeries: IArray[ParsedSeriesTitle] =
    IArray.unsafeFromArray(new Array[ParsedSeriesTitle](0))

  private val EmptyClassified: IArray[ClassifiedIndex] =
    IArray.unsafeFromArray(new Array[ClassifiedIndex](0))

  private val EmptyProfiles: IArray[WorkProfile] =
    IArray.unsafeFromArray(new Array[WorkProfile](0))

  private val ZeroTagOverlap: TagOverlapStats =
    new TagOverlapStats(0, 0.0, 0.0, 0)

  private val EditionIgnoredTags: HashSet[String] = SoaGuards.setFromPipe(
    "translated|english|japanese|chinese|korean|uncensored|decensored|mosaic censorship|" +
      "full censorship|rewrite|digital|tankoubon|incomplete|sample|replaced|full color|" +
      "multi-work series|story arc|doujinshi|manga|artistcg|gamecg|imageset|western|misc|non-h"
  )

  private def isIgnoredRawTagId(tid: Int): Boolean =
    (tid: @switch) match
      case DiscoveryTagConstants.SpecialLangEnglishId |
          DiscoveryTagConstants.SpecialLangJapaneseId |
          DiscoveryTagConstants.SpecialLangChineseId |
          17249 | 33172 | 33173 =>
        true
      case _ =>
        false

  private[discovery] def seriesContributesThreePart(ser: ParsedSeriesTitle): Boolean =
    if ser.isMiddleKanjiMarker then true
    else
      ser.partKind match
        case PartResolutionKind.ExplicitNumber =>
          ser.partNumber match
            case Some(n) => n.raw >= 3 && n.raw <= 90
            case None    => false
        case PartResolutionKind.Unmarked | PartResolutionKind.SecondOrThird =>
          false

  private inline def isSpecificContentTag(low: String, resolvedCount: Int): Boolean =
    !EditionIgnoredTags.contains(low) &&
      !DiscoveryTagConstants.isMegaGenericTag(low) &&
      !DiscoveryTagConstants.isBoilerplateName(low) &&
      (resolvedCount <= 0 || resolvedCount < DiscoveryTagConstants.MegaTagCountThreshold)

  private def addTaggedId(target: HashSet[java.lang.Integer], tid: Int): Unit =
    if tid > 0 then target.addUnit(java.lang.Integer.valueOf(tid))

  private def buildCombinedLower4(t1: String, t2: String, t3: String, t4: String): String =
    val sb = new java.lang.StringBuilder(t1.length + t2.length + t3.length + t4.length + 3)
    sb.put(t1)
    sb.putChar(' ')
    sb.put(t2)
    sb.putChar(' ')
    sb.put(t3)
    sb.putChar(' ')
    sb.put(t4)
    sb.toString.toLowerCase(Locale.ROOT)

  def buildProfileDirect(
      id: GalleryId,
      folderPath: String,
      language: GalleryLanguage,
      pageCount: PageCount,
      titleJp: String,
      titlePretty: String,
      titleEn: String,
      fallbackTitle: String,
      tagIds: IArray[Int],
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagResolvedCounts: IArray[Int],
      tagStart: Int,
      tagEnd: Int,
      rawTagIds: IArray[Int],
      rawStart: Int,
      rawEnd: Int
  ): WorkProfile =
    val folderOpt = if !CharScan.isBlank(folderPath) then Some(folderPath) else None
    val titleJapanese = CharScan.nonNull(titleJp)
    val safeTitlePretty = CharScan.nonNull(titlePretty)
    val titleEnglish = CharScan.nonNull(titleEn)
    val safeFallbackTitle = CharScan.nonNull(fallbackTitle)

    val jpVer = SeriesStemEngine.extractVersionKey(titleJapanese)
    val jpSer =
      if !CharScan.isBlank(titleJapanese) then Some(SeriesStemEngine.extractSeriesStemAndPart(titleJapanese))
      else None

    val latinCandidates = SeriesStemEngine.extractLatinTitleCandidates(
      titlePretty = safeTitlePretty,
      titleEnglish = titleEnglish,
      fallbackTitle = safeFallbackTitle
    )
    val latinCount = latinCandidates.length
    val latinVersionsArr = new Array[VersionKey](latinCount)
    val latinSeriesArr = new Array[ParsedSeriesTitle](latinCount)
    var li = 0
    while li < latinCount do
      val cand = latinCandidates(li)
      latinVersionsArr(li) = SeriesStemEngine.extractVersionKey(cand)
      latinSeriesArr(li) = SeriesStemEngine.extractSeriesStemAndPart(cand)
      li += 1
    val latinVersions = IArray.unsafeFromArray(latinVersionsArr)
    val latinSeries = IArray.unsafeFromArray(latinSeriesArr)

    val enFallbackSrc =
      if !CharScan.isBlank(titleEnglish) then titleEnglish
      else if !CharScan.isBlank(safeTitlePretty) then safeTitlePretty
      else safeFallbackTitle
    val enVer =
      if latinVersions.length > 0 then latinVersions(0)
      else SeriesStemEngine.extractVersionKey(enFallbackSrc)
    val enSer = if latinSeries.length > 0 then Some(latinSeries(0)) else None
    val bestPart = selectBestPartParsed(jpSer, latinSeries)

    val creators = new HashSet[String]()
    val parodies = new HashSet[String]()
    val characters = new HashSet[String]()
    val specificTags = new HashSet[String]()
    val specificIds = new HashSet[java.lang.Integer]()
    val creatorIds = new HashSet[java.lang.Integer]()
    var hasMultiWork = false
    var isUncensored = false
    var isColorized = false
    var isDigital = false

    var ti = tagStart
    while ti < tagEnd do
      val low = CharScan.trimLowerRoot(tagNames(ti))
      if !low.isEmpty then
        val tid = tagIds(ti)
        (tagTypeIds(ti).toInt: @switch) match
          case DiscoveryTagConstants.TagTypeArtist | DiscoveryTagConstants.TagTypeGroup =>
            creators.addUnit(low)
            addTaggedId(creatorIds, tid)
          case DiscoveryTagConstants.TagTypeParody =>
            if low != "original" then
              parodies.addUnit(low)
              specificTags.addUnit("p:" + low)
              addTaggedId(specificIds, tid)
          case DiscoveryTagConstants.TagTypeCharacter =>
            characters.addUnit(low)
            specificTags.addUnit("c:" + low)
            addTaggedId(specificIds, tid)
          case DiscoveryTagConstants.TagTypeTag =>
            if low == "multi-work series" || low == "story arc" then hasMultiWork = true
            if low == "uncensored" || low == "decensored" then isUncensored = true
            if low == "full color" then isColorized = true
            if low == "digital" then isDigital = true
            if isSpecificContentTag(low, tagResolvedCounts(ti)) then
              specificTags.addUnit("t:" + low)
              addTaggedId(specificIds, tid)
          case _ => ()
      ti += 1

    var ri = rawStart
    while ri < rawEnd do
      val tid = rawTagIds(ri)
      if tid > 0 && !isIgnoredRawTagId(tid) then
        val boxed = java.lang.Integer.valueOf(tid)
        if !creatorIds.contains(boxed) then specificIds.addUnit(boxed)
      ri += 1

    if !isUncensored || !isColorized || !isDigital then
      val combinedTitles = buildCombinedLower4(titleJapanese, titleEnglish, safeTitlePretty, safeFallbackTitle)
      if !isUncensored && SeriesStemEngine.containsAnySubstring(combinedTitles, SeriesStemEngine.UncensoredProfileTitleMarkers) then
        isUncensored = true
      if !isColorized && SeriesStemEngine.containsAnySubstring(combinedTitles, SeriesStemEngine.ColorizedTitleMarkers) then
        isColorized = true
      if !isDigital && SeriesStemEngine.containsAnySubstring(combinedTitles, SeriesStemEngine.DigitalTitleMarkers) then
        isDigital = true

    new WorkProfile(
      id = id,
      localFolderPath = folderOpt,
      language = language,
      pageCount = pageCount,
      jpVersion = jpVer,
      enVersion = enVer,
      jpSeries = jpSer,
      enSeries = enSer,
      bestPartParsed = bestPart,
      creators = creators,
      nonOriginalParodies = parodies,
      characters = characters,
      specificContentTags = specificTags,
      specificRawTagIds = specificIds,
      hasMultiWorkTag = hasMultiWork,
      isUncensored = isUncensored,
      isColorized = isColorized,
      isDigital = isDigital,
      latinVersions = latinVersions,
      latinSeries = latinSeries
    )

  def buildProfile(batch: GalleryBatch, idx: Int): WorkProfile =
    buildProfileDirect(
      id = batch.galleryIdAt(idx),
      folderPath = batch.folderPathAt(idx),
      language = batch.languageAt(idx),
      pageCount = batch.pageCountAt(idx),
      titleJp = batch.titleJp(idx),
      titlePretty = batch.titlePretty(idx),
      titleEn = batch.titleEn(idx),
      fallbackTitle = batch.fallbackTitle(idx),
      tagIds = batch.tagIds,
      tagTypeIds = batch.tagTypeIds,
      tagNames = batch.tagNames,
      tagResolvedCounts = batch.tagResolvedCounts,
      tagStart = batch.tagStart(idx),
      tagEnd = batch.tagEnd(idx),
      rawTagIds = batch.rawTagIds,
      rawStart = batch.rawTagStart(idx),
      rawEnd = batch.rawTagEnd(idx)
    )

  def buildAllProfiles(batch: GalleryBatch): IArray[WorkProfile] =
    val n = batch.count
    if n <= 0 then EmptyProfiles
    else
      val arr = new Array[WorkProfile](n)
      var i = 0
      while i < n do
        arr(i) = buildProfile(batch, i)
        i += 1
      IArray.unsafeFromArray(arr)

  private def selectBestPartParsed(
      jpSeries: Option[ParsedSeriesTitle],
      latinSeries: IArray[ParsedSeriesTitle]
  ): Option[ParsedSeriesTitle] =
    var secondOrThirdFallback: ParsedSeriesTitle = null
    jpSeries match
      case Some(jp) =>
        jp.partKind match
          case PartResolutionKind.ExplicitNumber if jp.partNumber.isDefined =>
            return Some(jp)
          case PartResolutionKind.SecondOrThird =>
            secondOrThirdFallback = jp
          case PartResolutionKind.ExplicitNumber | PartResolutionKind.Unmarked =>
            ()
      case None => ()
    var i = 0
    while i < latinSeries.length do
      val ser = latinSeries(i)
      ser.partKind match
        case PartResolutionKind.ExplicitNumber if ser.partNumber.isDefined =>
          return Some(ser)
        case PartResolutionKind.SecondOrThird if secondOrThirdFallback == null =>
          secondOrThirdFallback = ser
        case PartResolutionKind.ExplicitNumber | PartResolutionKind.SecondOrThird | PartResolutionKind.Unmarked =>
          ()
      i += 1
    if secondOrThirdFallback != null then Some(secondOrThirdFallback) else None

  def isSameIdentityRaw(idA: Int, folderA: String, idB: Int, folderB: String): Boolean =
    if idA > 0 && idB > 0 && idA == idB then true
    else folderA != null && folderB != null && folderA == folderB

  def isSameIdentity(a: WorkProfile, b: WorkProfile): Boolean =
    if a.id.isPositive && b.id.isPositive && a.id == b.id then true
    else
      a.localFolderPath match
        case None => false
        case Some(pa) =>
          b.localFolderPath match
            case Some(pb) => pa == pb
            case None     => false

  private def hasSetOverlap[A](a: HashSet[A], b: HashSet[A]): Boolean =
    if a.isEmpty() || b.isEmpty() then false
    else
      val smaller = if a.size() <= b.size() then a else b
      val larger = if a.size() <= b.size() then b else a
      val iter = smaller.iterator()
      while iter.hasNext() do
        if larger.contains(iter.next()) then return true
      false

  private def effectiveLatinVersions(profile: WorkProfile): IArray[VersionKey] =
    if profile.latinVersions.length > 0 then profile.latinVersions
    else if profile.enVersion.normalizedKey.nonEmpty then
      val arr = new Array[VersionKey](1)
      arr(0) = profile.enVersion
      IArray.unsafeFromArray(arr)
    else EmptyVersionKeys

  private def effectiveLatinSeries(profile: WorkProfile): IArray[ParsedSeriesTitle] =
    if profile.latinSeries.length > 0 then profile.latinSeries
    else
      profile.enSeries match
        case Some(ser) =>
          val arr = new Array[ParsedSeriesTitle](1)
          arr(0) = ser
          IArray.unsafeFromArray(arr)
        case None => EmptyParsedSeries

  private inline def hasUsableJpStem(key: VersionKey): Boolean =
    key.normalizedKey.nonEmpty && (key.cjkCount >= 2 || key.alnumCount >= 4)

  private inline def hasUsableEnStem(key: VersionKey): Boolean =
    key.normalizedKey.nonEmpty && (key.alnumCount >= 4 || key.cjkCount >= 2)

  private def isStrongCjkPrefixContainment(a: String, b: String): Boolean =
    val shorter = if a.length <= b.length then a else b
    val longer = if a.length <= b.length then b else a
    var cjk = 0
    var i = 0
    val sLen = shorter.length
    while i < sLen do
      if SeriesStemEngine.isCjkOrKana(shorter.charAt(i)) then cjk += 1
      i += 1
    cjk >= 4 && longer.startsWith(shorter) && (longer.length - sLen) <= 18

  private def compareLatinVersions(
      aVersions: IArray[VersionKey],
      cVersions: IArray[VersionKey]
  )(using stemScorer: SymmetricScorer[NormalizedStem]): LatinMatchStats =
    var anyComparable = false
    var anyFullExact = false
    var anyStemExact = false
    var bestStemSim = 0.0
    var bestFullExactMinAlnum = 0
    var bestStemExactMinAlnum = 0
    var anyDistinctSubtitleSameStem = false

    var ai = 0
    while ai < aVersions.length do
      val aVer = aVersions(ai)
      if hasUsableEnStem(aVer) then
        val aFull = aVer.normalizedKey
        val aStem = if aVer.stemWithoutPart.nonEmpty then aVer.stemWithoutPart else aFull
        var ci = 0
        while ci < cVersions.length do
          val cVer = cVersions(ci)
          if hasUsableEnStem(cVer) then
            anyComparable = true
            val cFull = cVer.normalizedKey
            val cStem = if cVer.stemWithoutPart.nonEmpty then cVer.stemWithoutPart else cFull
            val pairMinAlnum = Math.min(aVer.alnumCount, cVer.alnumCount)
            val pairMinCjk = Math.min(aVer.cjkCount, cVer.cjkCount)

            val fullExact = aFull == cFull
            if fullExact then
              anyFullExact = true
              if pairMinAlnum > bestFullExactMinAlnum then bestFullExactMinAlnum = pairMinAlnum

            val stemExact =
              aStem.nonEmpty && aStem == cStem && (pairMinAlnum >= 5 || pairMinCjk >= 2)
            if stemExact then
              anyStemExact = true
              if pairMinAlnum > bestStemExactMinAlnum then bestStemExactMinAlnum = pairMinAlnum
              if aFull != cFull then anyDistinctSubtitleSameStem = true

            val sim =
              if fullExact || stemExact then 1.0
              else if aStem.nonEmpty && cStem.nonEmpty then stemScorer.similarity(aStem, cStem)
              else 0.0
            if sim > bestStemSim then bestStemSim = sim
          ci += 1
      ai += 1

    new LatinMatchStats(
      anyComparable = anyComparable,
      anyFullExact = anyFullExact,
      anyStemExact = anyStemExact,
      bestStemSim = bestStemSim,
      bestFullExactMinAlnum = bestFullExactMinAlnum,
      bestStemExactMinAlnum = bestStemExactMinAlnum,
      anyDistinctSubtitleSameStem = anyDistinctSubtitleSameStem
    )

  private def computeSetOverlap[A](a: HashSet[A], b: HashSet[A]): TagOverlapStats =
    val smaller = if a.size() <= b.size() then a else b
    val larger = if a.size() <= b.size() then b else a
    var shared = 0
    val iter = smaller.iterator()
    while iter.hasNext() do
      if larger.contains(iter.next()) then shared += 1
    val union = a.size() + b.size() - shared
    val minSize = smaller.size()
    val jaccard = if union > 0 then shared.toDouble / union.toDouble else 0.0
    val overlapCoeff = if minSize > 0 then shared.toDouble / minSize.toDouble else 0.0
    new TagOverlapStats(shared, jaccard, overlapCoeff, minSize)

  def computeSpecificTagJaccard(a: WorkProfile, b: WorkProfile): TagOverlapStats =
    if !a.specificContentTags.isEmpty() && !b.specificContentTags.isEmpty() then
      computeSetOverlap(a.specificContentTags, b.specificContentTags)
    else if !a.specificRawTagIds.isEmpty() && !b.specificRawTagIds.isEmpty() then
      computeSetOverlap(a.specificRawTagIds, b.specificRawTagIds)
    else ZeroTagOverlap

  def belongsToAnchorSeriesCluster(anchor: WorkProfile, cand: WorkProfile): Boolean =
    val sameCreator = hasSetOverlap(anchor.creators, cand.creators)
    val sameParody = hasSetOverlap(anchor.nonOriginalParodies, cand.nonOriginalParodies)
    if SeriesStemEngine.scoreSeriesStemPair(anchor.jpSeries, cand.jpSeries, sameCreator, sameParody).raw > 0.0 then
      return true
    val aLatinSeries = effectiveLatinSeries(anchor)
    val cLatinSeries = effectiveLatinSeries(cand)
    var ai = 0
    while ai < aLatinSeries.length do
      val aSer = Some(aLatinSeries(ai))
      var ci = 0
      while ci < cLatinSeries.length do
        if SeriesStemEngine.scoreSeriesStemPair(aSer, Some(cLatinSeries(ci)), sameCreator, sameParody).raw > 0.0 then
          return true
        ci += 1
      ai += 1
    false

  private def evaluateSeriesSibling(
      anchor: WorkProfile,
      candidate: WorkProfile,
      sameCreator: Boolean,
      sameParody: Boolean,
      parodyConflict: Boolean,
      bothHavePages: Boolean,
      pageDelta: Int,
      refPages: Int,
      resolvedPartConflict: Boolean,
      anchorPart: Option[PartNum],
      candPart: Option[PartNum],
      jpValid: Boolean,
      aJpFull: NormalizedStem,
      cJpFull: NormalizedStem,
      jpStemExact: Boolean,
      latinMatch: LatinMatchStats
  ): WorkClassification =
    val distinctResult = new WorkClassification(
      kind = WorkRelationKind.DistinctWork,
      confidence = UnitScore.Zero,
      resolvedAnchorPart = anchorPart,
      resolvedCandidatePart = candPart,
      seriesStemKey = NormalizedStem.Empty
    )
    if parodyConflict then return distinctResult

    val jpSeriesScore =
      SeriesStemEngine.scoreSeriesStemPair(anchor.jpSeries, candidate.jpSeries, sameCreator, sameParody).raw
    val aLatinSeries = effectiveLatinSeries(anchor)
    val cLatinSeries = effectiveLatinSeries(candidate)
    var enSeriesScore = 0.0
    var ai = 0
    while ai < aLatinSeries.length do
      val aSer = Some(aLatinSeries(ai))
      var ci = 0
      while ci < cLatinSeries.length do
        val sc = SeriesStemEngine.scoreSeriesStemPair(aSer, Some(cLatinSeries(ci)), sameCreator, sameParody).raw
        if sc > enSeriesScore then enSeriesScore = sc
        ci += 1
      ai += 1
    val bestSeriesStemScore = Math.max(jpSeriesScore, enSeriesScore)
    if bestSeriesStemScore <= 0.0 then return distinctResult

    val differentParts =
      resolvedPartConflict ||
        (anchorPart.isEmpty && candPart.isDefined) ||
        (anchorPart.isDefined && candPart.isEmpty)
    val distinctPageCount =
      bothHavePages && pageDelta > Math.max(3, (refPages * 8) / 100)
    val distinctSubtitles =
      (jpValid && aJpFull != cJpFull && jpStemExact) ||
        latinMatch.anyDistinctSubtitleSameStem
    val samePartBoth = anchorPart.isDefined && candPart.isDefined && anchorPart == candPart
    if samePartBoth || !(differentParts || distinctPageCount || distinctSubtitles) then return distinctResult

    val partBonus = if differentParts then 0.12 else 0.0
    val seriesKey = anchor.jpSeries match
      case Some(jp) if jp.seriesStem.nonEmpty => jp.seriesStem
      case Some(_) | None =>
        anchor.enSeries match
          case Some(en) => en.seriesStem
          case None     => NormalizedStem.Empty
    new WorkClassification(
      kind = WorkRelationKind.SeriesSibling,
      confidence = UnitScore.clamped(bestSeriesStemScore + partBonus),
      resolvedAnchorPart = anchorPart,
      resolvedCandidatePart = candPart,
      seriesStemKey = seriesKey
    )

  def classifyPair(
      anchor: WorkProfile,
      candidate: WorkProfile,
      clusterHasThreePartSignal: Boolean
  )(using stemScorer: SymmetricScorer[NormalizedStem] = SeriesStemEngine.normalizedStemOsaScorer): WorkClassification =
    val anchorPart = anchor.resolvedPart(clusterHasThreePartSignal)
    val candPart = candidate.resolvedPart(clusterHasThreePartSignal)

    if isSameIdentity(anchor, candidate) then
      return new WorkClassification(
        kind = WorkRelationKind.DistinctWork,
        confidence = UnitScore.Zero,
        resolvedAnchorPart = anchorPart,
        resolvedCandidatePart = candPart,
        seriesStemKey = NormalizedStem.Empty
      )

    val sameCreator = hasSetOverlap(anchor.creators, candidate.creators)
    val sameParody = hasSetOverlap(anchor.nonOriginalParodies, candidate.nonOriginalParodies)
    val sameCharacter = hasSetOverlap(anchor.characters, candidate.characters)
    val parodyConflict =
      !anchor.nonOriginalParodies.isEmpty() && !candidate.nonOriginalParodies.isEmpty() && !sameParody
    val characterConflict =
      !anchor.characters.isEmpty() && !candidate.characters.isEmpty() && !sameCharacter

    val aPages = anchor.pageCount
    val cPages = candidate.pageCount
    val bothHavePages = aPages.raw > 0 && cPages.raw > 0
    val pageDelta = if bothHavePages then aPages.absDiff(cPages) else 0
    val refPages = aPages.maxWith(cPages).raw

    val jpValid = hasUsableJpStem(anchor.jpVersion) && hasUsableJpStem(candidate.jpVersion)
    val aJpFull = anchor.jpVersion.normalizedKey
    val cJpFull = candidate.jpVersion.normalizedKey
    val aJpStem = if anchor.jpVersion.stemWithoutPart.nonEmpty then anchor.jpVersion.stemWithoutPart else aJpFull
    val cJpStem = if candidate.jpVersion.stemWithoutPart.nonEmpty then candidate.jpVersion.stemWithoutPart else cJpFull

    val jpFullExact = jpValid && aJpFull == cJpFull
    val jpStemExact =
      jpValid && aJpStem.nonEmpty && aJpStem == cJpStem &&
        (Math.min(anchor.jpVersion.cjkCount, candidate.jpVersion.cjkCount) >= 2 ||
          Math.min(anchor.jpVersion.alnumCount, candidate.jpVersion.alnumCount) >= 4)
    val jpStemSim =
      if jpStemExact then 1.0
      else if jpValid && aJpStem.nonEmpty && cJpStem.nonEmpty then stemScorer.similarity(aJpStem, cJpStem)
      else 0.0
    val jpPrefixContains = jpValid && isStrongCjkPrefixContainment(aJpStem.raw, cJpStem.raw)

    val latinMatch = compareLatinVersions(effectiveLatinVersions(anchor), effectiveLatinVersions(candidate))
    val aEnStem =
      if anchor.enVersion.stemWithoutPart.nonEmpty then anchor.enVersion.stemWithoutPart
      else anchor.enVersion.normalizedKey

    val resolvedPartConflict = anchorPart.isDefined && candPart.isDefined && anchorPart != candPart
    val oneSidedPartConflict = SeriesStemEngine.isOneSidedPartConflict(anchorPart, candPart)

    val editionConfidence = evaluateSameWorkEdition(
      anchor = anchor,
      candidate = candidate,
      sameCreator = sameCreator,
      sameParody = sameParody,
      sameCharacter = sameCharacter,
      parodyConflict = parodyConflict,
      characterConflict = characterConflict,
      bothHavePages = bothHavePages,
      pageDelta = pageDelta,
      refPages = refPages,
      resolvedPartConflict = resolvedPartConflict,
      oneSidedPartConflict = oneSidedPartConflict,
      anchorPart = anchorPart,
      candPart = candPart,
      jpValid = jpValid,
      jpFullExact = jpFullExact,
      jpStemExact = jpStemExact,
      jpStemSim = jpStemSim,
      jpPrefixContains = jpPrefixContains,
      latinMatch = latinMatch
    )

    if editionConfidence > 0.0 then
      new WorkClassification(
        kind = WorkRelationKind.SameWorkEdition,
        confidence = UnitScore.clamped(editionConfidence),
        resolvedAnchorPart = anchorPart,
        resolvedCandidatePart = candPart,
        seriesStemKey = if aJpStem.nonEmpty then aJpStem else aEnStem
      )
    else
      evaluateSeriesSibling(
        anchor = anchor,
        candidate = candidate,
        sameCreator = sameCreator,
        sameParody = sameParody,
        parodyConflict = parodyConflict,
        bothHavePages = bothHavePages,
        pageDelta = pageDelta,
        refPages = refPages,
        resolvedPartConflict = resolvedPartConflict,
        anchorPart = anchorPart,
        candPart = candPart,
        jpValid = jpValid,
        aJpFull = aJpFull,
        cJpFull = cJpFull,
        jpStemExact = jpStemExact,
        latinMatch = latinMatch
      )

  private def evaluateSameWorkEdition(
      anchor: WorkProfile,
      candidate: WorkProfile,
      sameCreator: Boolean,
      sameParody: Boolean,
      sameCharacter: Boolean,
      parodyConflict: Boolean,
      characterConflict: Boolean,
      bothHavePages: Boolean,
      pageDelta: Int,
      refPages: Int,
      resolvedPartConflict: Boolean,
      oneSidedPartConflict: Boolean,
      anchorPart: Option[PartNum],
      candPart: Option[PartNum],
      jpValid: Boolean,
      jpFullExact: Boolean,
      jpStemExact: Boolean,
      jpStemSim: Double,
      jpPrefixContains: Boolean,
      latinMatch: LatinMatchStats
  ): Double =
    if resolvedPartConflict || parodyConflict || oneSidedPartConflict then return 0.0

    val jpExactEdition = jpFullExact || (jpStemExact && anchorPart == candPart)
    val enExactEdition = latinMatch.anyFullExact || (latinMatch.anyStemExact && anchorPart == candPart)
    val strongTitleProof =
      jpExactEdition ||
        enExactEdition ||
        (jpValid && jpStemSim >= 0.86) ||
        latinMatch.bestStemSim >= 0.88

    if bothHavePages then
      val hardMaxDelta =
        if strongTitleProof then Math.max(8, (refPages * 20) / 100)
        else Math.max(5, (refPages * 15) / 100)
      if pageDelta > hardMaxDelta then return 0.0
    if characterConflict && !jpExactEdition then return 0.0

    val hasStrongLatinMatch = enExactEdition || latinMatch.bestStemSim >= 0.88
    val jpTitleVeto =
      !hasStrongLatinMatch &&
        jpValid &&
        (anchor.jpVersion.cjkCount >= 3 || anchor.jpVersion.alnumCount >= 5) &&
        (candidate.jpVersion.cjkCount >= 3 || candidate.jpVersion.alnumCount >= 5) &&
        jpStemSim < 0.45 &&
        !jpPrefixContains
    if jpTitleVeto then return 0.0

    val knownSameLanguage =
      anchor.language != GalleryLanguage.Unknown &&
        anchor.language != GalleryLanguage.All &&
        anchor.language == candidate.language
    if knownSameLanguage && !anchor.hasDistinctEditionFlagFrom(candidate) && (jpValid || latinMatch.anyComparable) then
      val sameLangSim = anchor.language match
        case GalleryLanguage.Japanese =>
          if jpValid then jpStemSim else latinMatch.bestStemSim
        case GalleryLanguage.Chinese =>
          Math.max(jpStemSim, latinMatch.bestStemSim)
        case GalleryLanguage.English | GalleryLanguage.All | GalleryLanguage.Unknown =>
          if latinMatch.anyComparable then latinMatch.bestStemSim else jpStemSim
      if sameLangSim < 0.50 && !jpPrefixContains then return 0.0

    val pageScore =
      if !bothHavePages then 0.05
      else if pageDelta == 0 then 0.20
      else if pageDelta <= 2 then 0.14
      else if pageDelta <= 4 then 0.08
      else 0.0
    val creatorBonus = if sameCreator then 0.14 else 0.0
    val contextBonus = (if sameParody then 0.06 else 0.0) + (if sameCharacter then 0.06 else 0.0)

    val minJpCjk = Math.min(anchor.jpVersion.cjkCount, candidate.jpVersion.cjkCount)
    val minJpAlnum = Math.min(anchor.jpVersion.alnumCount, candidate.jpVersion.alnumCount)
    val proofAExact = jpExactEdition && (sameCreator || minJpCjk >= 4 || minJpAlnum >= 8)
    val proofAFuzzy = jpValid && sameCreator && jpStemSim >= 0.80 && anchorPart == candPart
    val proofACjkNumberedCrossLang =
      jpValid &&
        sameCreator &&
        anchorPart.isDefined &&
        anchorPart == candPart &&
        anchor.language != GalleryLanguage.Unknown &&
        candidate.language != GalleryLanguage.Unknown &&
        anchor.language != candidate.language &&
        (!bothHavePages || pageDelta <= Math.max(8, (refPages * 20) / 100)) &&
        anchor.jpVersion.cjkCount >= 3 &&
        candidate.jpVersion.cjkCount >= 3 &&
        jpStemSim >= 0.62
    if proofAExact || proofAFuzzy || proofACjkNumberedCrossLang then
      val base = if proofAExact then 0.72 else if proofAFuzzy then 0.60 else 0.58
      return Math.min(1.0, base + pageScore + creatorBonus + contextBonus)

    val enExactMinAlnum = Math.max(
      latinMatch.bestFullExactMinAlnum,
      if anchorPart == candPart then latinMatch.bestStemExactMinAlnum else 0
    )
    val proofBExact =
      enExactEdition && (sameCreator || (enExactMinAlnum >= 14 && (sameParody || sameCharacter)))
    val proofBFuzzy =
      latinMatch.anyComparable && sameCreator && latinMatch.bestStemSim >= 0.84 && anchorPart == candPart
    if proofBExact || proofBFuzzy then
      val base = if proofBExact then 0.66 else 0.56
      return Math.min(1.0, base + pageScore + creatorBonus + contextBonus)

    val diffLangOrEdition =
      (anchor.language != GalleryLanguage.Unknown &&
        candidate.language != GalleryLanguage.Unknown &&
        anchor.language != candidate.language) ||
        anchor.hasDistinctEditionFlagFrom(candidate)
    val tightPageMatch = bothHavePages && pageDelta <= Math.max(5, (refPages * 15) / 100)
    if sameCreator && diffLangOrEdition && tightPageMatch && !parodyConflict && !characterConflict && !jpTitleVeto then
      val tagStats = computeSpecificTagJaccard(anchor, candidate)
      val passesProofC =
        (tagStats.shared >= 4 && tagStats.jaccard >= 0.60) ||
          (tagStats.shared >= 4 && tagStats.minSize >= 4 && tagStats.overlapCoeff >= 0.80) ||
          (tagStats.shared >= 2 && tagStats.shared <= 3 && tagStats.minSize <= 4 && tagStats.jaccard >= 0.78)
      if passesProofC then
        return Math.min(0.94, 0.56 + 0.24 * tagStats.jaccard + pageScore * 0.6 + contextBonus)

    0.0

  private def emptyPoolResult(anchorProfile: WorkProfile): PoolClassificationResult =
    val threePart = anchorProfile.contributesThreePartSignal
    new PoolClassificationResult(
      clusterHasThreePartSignal = threePart,
      resolvedAnchorPart = anchorProfile.resolvedPart(threePart),
      sameWorkEditions = EmptyClassified,
      seriesSiblings = EmptyClassified,
      distinctWorks = EmptyClassified
    )

  def classifyPool(anchorIdx: Int, batch: GalleryBatch): PoolClassificationResult =
    val n = batch.count
    if anchorIdx < 0 || anchorIdx >= n then
      throw new IllegalArgumentException("anchorIdx " + anchorIdx + " out of bounds for GalleryBatch count " + n)
    val profiles = buildAllProfiles(batch)
    val anchorProfile = profiles(anchorIdx)
    if n <= 1 then emptyPoolResult(anchorProfile)
    else classifyPoolInternal(anchorProfile, profiles, skipIndex = anchorIdx)

  def classifyPoolFromProfiles(
      anchorProfile: WorkProfile,
      candidateProfiles: IArray[WorkProfile]
  ): PoolClassificationResult =
    if candidateProfiles.length == 0 then emptyPoolResult(anchorProfile)
    else classifyPoolInternal(anchorProfile, candidateProfiles, skipIndex = -1)

  private def detectThreePartSignal(
      anchorProfile: WorkProfile,
      profiles: IArray[WorkProfile],
      skipIndex: Int
  ): Boolean =
    if anchorProfile.contributesThreePartSignal then return true
    var i = 0
    while i < profiles.length do
      if i != skipIndex then
        val cand = profiles(i)
        if !isSameIdentity(anchorProfile, cand) &&
          cand.contributesThreePartSignal &&
          belongsToAnchorSeriesCluster(anchorProfile, cand)
        then return true
      i += 1
    false

  private def toClassifiedIArray(list: ArrayList[ClassifiedIndex]): IArray[ClassifiedIndex] =
    if list.isEmpty() then EmptyClassified
    else IArray.unsafeFromArray(list.toArray(new Array[ClassifiedIndex](list.size())))

  private def classifyPoolInternal(
      anchorProfile: WorkProfile,
      profiles: IArray[WorkProfile],
      skipIndex: Int
  ): PoolClassificationResult =
    val n = profiles.length
    val threePartSignal = detectThreePartSignal(anchorProfile, profiles, skipIndex)
    val resolvedAnchorPart = anchorProfile.resolvedPart(threePartSignal)
    val editions = new ArrayList[ClassifiedIndex]()
    val siblings = new ArrayList[ClassifiedIndex]()
    val distinct = new ArrayList[ClassifiedIndex]()

    var i = 0
    while i < n do
      if i != skipIndex then
        val cand = profiles(i)
        if !isSameIdentity(anchorProfile, cand) then
          val cls = classifyPair(anchorProfile, cand, threePartSignal)
          val entry = new ClassifiedIndex(i, cls)
          cls.kind match
            case WorkRelationKind.SameWorkEdition => editions.addUnit(entry)
            case WorkRelationKind.SeriesSibling   => siblings.addUnit(entry)
            case WorkRelationKind.DistinctWork    => distinct.addUnit(entry)
      i += 1

    new PoolClassificationResult(
      clusterHasThreePartSignal = threePartSignal,
      resolvedAnchorPart = resolvedAnchorPart,
      sameWorkEditions = toClassifiedIArray(editions),
      seriesSiblings = toClassifiedIArray(siblings),
      distinctWorks = toClassifiedIArray(distinct)
    )

  def classifySingle(
      anchor: WorkProfile,
      candidate: WorkProfile,
      clusterHasThreePartSignal: Boolean = false
  ): WorkClassification =
    val effectiveThreePart =
      clusterHasThreePartSignal ||
        anchor.contributesThreePartSignal ||
        (candidate.contributesThreePartSignal && belongsToAnchorSeriesCluster(anchor, candidate))
    classifyPair(anchor, candidate, effectiveThreePart)

  def classifySingleAt(
      batch: GalleryBatch,
      anchorIdx: Int,
      candIdx: Int,
      clusterHasThreePartSignal: Boolean = false
  ): WorkClassification =
    classifySingle(
      anchor = buildProfile(batch, anchorIdx),
      candidate = buildProfile(batch, candIdx),
      clusterHasThreePartSignal = clusterHasThreePartSignal
    )

  def areSameEdition(
      a: WorkProfile,
      b: WorkProfile,
      clusterHasThreePartSignal: Boolean = false
  ): Boolean =
    if isSameIdentity(a, b) then true
    else
      val effectiveThreePart =
        clusterHasThreePartSignal ||
          a.contributesThreePartSignal ||
          b.contributesThreePartSignal
      classifyPair(a, b, effectiveThreePart).kind == WorkRelationKind.SameWorkEdition

  def areSameEditionAt(
      batch: GalleryBatch,
      idxA: Int,
      idxB: Int,
      clusterHasThreePartSignal: Boolean = false
  ): Boolean =
    areSameEdition(
      a = buildProfile(batch, idxA),
      b = buildProfile(batch, idxB),
      clusterHasThreePartSignal = clusterHasThreePartSignal
    )

  private def findEditionCluster(
      clusters: ArrayList[ArrayList[java.lang.Integer]],
      profiles: IArray[WorkProfile],
      p: WorkProfile
  ): Int =
    var cIdx = 0
    while cIdx < clusters.size() do
      val rep = profiles(clusters.get(cIdx).get(0).intValue())
      val threePart = p.contributesThreePartSignal || rep.contributesThreePartSignal
      if classifyPair(rep, p, threePart).kind == WorkRelationKind.SameWorkEdition then return cIdx
      cIdx += 1
    -1

  def deduplicateRelatedEditions(
      batch: GalleryBatch,
      preferredLanguage: GalleryLanguage,
      offlineIds: HashSet[java.lang.Integer]
  ): Array[Int] =
    val n = batch.count
    if n <= 0 then return SoaGuards.EmptyInts
    if n == 1 then
      val single = new Array[Int](1)
      single(0) = 0
      return single

    val profiles = buildAllProfiles(batch)
    val clusters = new ArrayList[ArrayList[java.lang.Integer]](n)
    var i = 0
    while i < n do
      val matchedIdx = findEditionCluster(clusters, profiles, profiles(i))
      val boxedIdx = java.lang.Integer.valueOf(i)
      if matchedIdx >= 0 then clusters.get(matchedIdx).addUnit(boxedIdx)
      else
        val group = new ArrayList[java.lang.Integer](2)
        group.addUnit(boxedIdx)
        clusters.addUnit(group)
      i += 1

    val hasPrefLang =
      preferredLanguage != GalleryLanguage.All && preferredLanguage != GalleryLanguage.Unknown
    val out = new Array[Int](clusters.size())
    var gIdx = 0
    while gIdx < clusters.size() do
      val group = clusters.get(gIdx)
      var bestIdx = group.get(0).intValue()
      if group.size() > 1 then
        var bestScore = editionPreferenceScore(batch, bestIdx, hasPrefLang, preferredLanguage, offlineIds)
        var k = 1
        while k < group.size() do
          val idx = group.get(k).intValue()
          val sc = editionPreferenceScore(batch, idx, hasPrefLang, preferredLanguage, offlineIds)
          if sc > bestScore then
            bestScore = sc
            bestIdx = idx
          k += 1
      out(gIdx) = bestIdx
      gIdx += 1
    out

  private def editionPreferenceScore(
      batch: GalleryBatch,
      idx: Int,
      hasPrefLang: Boolean,
      preferredLanguage: GalleryLanguage,
      offlineIds: HashSet[java.lang.Integer]
  ): Int =
    var score = 0
    if hasPrefLang && batch.languageAt(idx) == preferredLanguage then score += 8
    val gid = batch.galleryIdAt(idx)
    if batch.isLocalAt(idx) || (gid.isPositive && offlineIds.contains(java.lang.Integer.valueOf(gid.raw))) then
      score += 4
    if SeriesStemEngine.hasUncensoredMarkerAt(batch, idx) then score += 1
    score
