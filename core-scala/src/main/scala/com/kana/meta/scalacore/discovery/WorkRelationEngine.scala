package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.DomainTypes
import DomainTypes.{GalleryId, NormalizedStem, PageCount, PartNum, UnitScore}
import java.util.Locale
import scala.annotation.switch
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.util.boundary, boundary.break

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

  val BoilerplateStopList: Set[String] = Set(
    "translated",
    "english",
    "japanese",
    "chinese",
    "doujinshi",
    "manga",
    "misc",
    "artistcg",
    "gamecg",
    "imageset",
    "western",
    "non-h",
    "mosaic censorship",
    "full censorship",
    "uncensored",
    "sole female",
    "sole male",
    "digital",
    "tankoubon",
    "rewrite",
    "multi-work series",
    "story arc",
    "incomplete",
    "sample",
    "replaced"
  )

  val MegaGenericTags: Set[String] = Set(
    "big breasts",
    "sole female",
    "sole male",
    "nakadashi",
    "group",
    "stockings",
    "blowjob",
    "schoolgirl uniform",
    "full color",
    "anal",
    "defloration",
    "glasses",
    "lolicon",
    "shotacon",
    "ahegao",
    "paizuri",
    "rape",
    "x-ray",
    "femdom"
  )

  inline def isBoilerplateName(lowerName: String): Boolean =
    lowerName == null || lowerName.isEmpty || BoilerplateStopList.contains(lowerName)

  inline def isMegaGenericTag(lowerName: String): Boolean =
    lowerName != null && MegaGenericTags.contains(lowerName)

/*
 * Closed work-relation ADT matching com.kana.meta.core.policy.WorkRelationKind:
 * 0=SAME_WORK_EDITION, 1=SERIES_SIBLING, 2=DISTINCT_WORK.
 */
enum WorkRelationKind(val ordinalCode: Int) derives CanEqual:
  case SameWorkEdition extends WorkRelationKind(0)
  case SeriesSibling extends WorkRelationKind(1)
  case DistinctWork extends WorkRelationKind(2)

object WorkRelationKind:
  def fromOrdinalCode(code: Int): WorkRelationKind =
    (code: @switch) match
      case 0 => SameWorkEdition
      case 1 => SeriesSibling
      case _ => DistinctWork

final case class WorkClassification(
    kind: WorkRelationKind,
    confidence: UnitScore,
    resolvedAnchorPart: Option[PartNum],
    resolvedCandidatePart: Option[PartNum],
    seriesStemKey: NormalizedStem = NormalizedStem.Empty
) derives CanEqual

final case class ClassifiedIndex(
    batchIndex: Int,
    classification: WorkClassification
) derives CanEqual

final case class PoolClassificationResult(
    clusterHasThreePartSignal: Boolean,
    resolvedAnchorPart: Option[PartNum],
    sameWorkEditions: IArray[ClassifiedIndex],
    seriesSiblings: IArray[ClassifiedIndex],
    distinctWorks: IArray[ClassifiedIndex]
) derives CanEqual

final case class WorkProfile(
    id: GalleryId,
    localFolderPath: Option[String],
    language: GalleryLanguage,
    pageCount: PageCount,
    jpVersion: VersionKey,
    enVersion: VersionKey,
    jpSeries: Option[ParsedSeriesTitle],
    enSeries: Option[ParsedSeriesTitle],
    bestPartParsed: Option[ParsedSeriesTitle],
    creators: Set[String],
    nonOriginalParodies: Set[String],
    characters: Set[String],
    specificContentTags: Set[String],
    specificRawTagIds: Set[Int],
    hasMultiWorkTag: Boolean,
    isUncensored: Boolean,
    isColorized: Boolean,
    isDigital: Boolean,
    latinVersions: IArray[VersionKey] = IArray.empty,
    latinSeries: IArray[ParsedSeriesTitle] = IArray.empty
) derives CanEqual:

  def resolvedPart(clusterHasThreePartSignal: Boolean): Option[PartNum] =
    bestPartParsed.flatMap(_.resolvePartNumber(clusterHasThreePartSignal))

  def contributesThreePartSignal: Boolean =
    if jpSeries.exists(WorkRelationEngine.seriesContributesThreePart) then true
    else if enSeries.exists(WorkRelationEngine.seriesContributesThreePart) then true
    else
      boundary:
        var i = 0
        while i < latinSeries.length do
          if WorkRelationEngine.seriesContributesThreePart(latinSeries(i)) then break(true)
          i += 1
        false

  def hasDistinctEditionFlagFrom(other: WorkProfile): Boolean =
    isUncensored != other.isUncensored ||
      isColorized != other.isColorized ||
      isDigital != other.isDigital

/*
 * Zero-regex, strictly symmetric work relation classifier with 100% behavioral
 * parity with com.kana.meta.core.policy.WorkRelationClassifier (including all
 * 1.4 symmetry fixes across JP <-> EN <-> CN: refPages = maxOf, all-pairs
 * Latin/Romaji matching, jpTitleVeto bypass on strong Romaji, symmetric
 * overlap-coefficient Proof C, belongsToAnchorSeriesCluster, and direct
 * GalleryBatch SoA pool classification).
 */
object WorkRelationEngine:

  type TagOverlapStats = (
      shared: Int,
      jaccard: Double,
      overlapCoeff: Double,
      minSize: Int
  )

  type LatinMatchStats = (
      anyComparable: Boolean,
      anyFullExact: Boolean,
      anyStemExact: Boolean,
      bestStemSim: Double,
      bestFullExactMinAlnum: Int,
      bestStemExactMinAlnum: Int,
      anyDistinctSubtitleSameStem: Boolean
  )

  private val EditionIgnoredTags: Set[String] = Set(
    "translated",
    "english",
    "japanese",
    "chinese",
    "korean",
    "uncensored",
    "decensored",
    "mosaic censorship",
    "full censorship",
    "rewrite",
    "digital",
    "tankoubon",
    "incomplete",
    "sample",
    "replaced",
    "full color",
    "multi-work series",
    "story arc",
    "doujinshi",
    "manga",
    "artistcg",
    "gamecg",
    "imageset",
    "western",
    "misc",
    "non-h"
  )

  private val IgnoredRawTagIds: Set[Int] = Set(
    DiscoveryTagConstants.SpecialLangEnglishId,
    DiscoveryTagConstants.SpecialLangJapaneseId,
    DiscoveryTagConstants.SpecialLangChineseId,
    17249,
    33172,
    33173
  )

  /* Symmetric tag-Jaccard similarity typeclass instance for WorkProfile */
  given workProfileTagJaccardScorer: SymmetricScorer[WorkProfile] with
    def similarity(a: WorkProfile, b: WorkProfile): Double =
      computeSpecificTagJaccard(a, b).jaccard

  private[discovery] def seriesContributesThreePart(ser: ParsedSeriesTitle): Boolean =
    if ser.isMiddleKanjiMarker then true
    else
      ser.partKind match
        case PartResolutionKind.ExplicitNumber =>
          ser.partNumber.exists(n => n.raw >= 3 && n.raw <= 90)
        case PartResolutionKind.Unmarked | PartResolutionKind.SecondOrThird =>
          false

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
    val folderOpt = if !SeriesStemEngine.isTitleBlank(folderPath) then Some(folderPath) else None
    val titleJapanese = SeriesStemEngine.nonNull(titleJp)
    val safeTitlePretty = SeriesStemEngine.nonNull(titlePretty)
    val titleEnglish = SeriesStemEngine.nonNull(titleEn)
    val safeFallbackTitle = SeriesStemEngine.nonNull(fallbackTitle)

    val jpVer = SeriesStemEngine.extractVersionKey(titleJapanese)
    val jpSer =
      if !SeriesStemEngine.isTitleBlank(titleJapanese) then
        Some(SeriesStemEngine.extractSeriesStemAndPart(titleJapanese))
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
      if !SeriesStemEngine.isTitleBlank(titleEnglish) then titleEnglish
      else if !SeriesStemEngine.isTitleBlank(safeTitlePretty) then safeTitlePretty
      else safeFallbackTitle
    val enVer =
      if latinVersions.nonEmpty then latinVersions(0)
      else SeriesStemEngine.extractVersionKey(enFallbackSrc)
    val enSer =
      if latinSeries.nonEmpty then Some(latinSeries(0))
      else None
    val bestPart = selectBestPartParsed(jpSer, latinSeries)

    val creators = new mutable.HashSet[String]()
    val parodies = new mutable.HashSet[String]()
    val characters = new mutable.HashSet[String]()
    val specificTags = new mutable.HashSet[String]()
    val specificIds = new mutable.HashSet[Int]()
    val creatorIds = new mutable.HashSet[Int]()
    var hasMultiWork = false
    var isUncensored = false
    var isColorized = false
    var isDigital = false

    var ti = tagStart
    while ti < tagEnd do
      val low = SeriesStemEngine.trimLowerRoot(tagNames(ti))
      if low.nonEmpty then
        val tid = tagIds(ti)
        (tagTypeIds(ti).toInt: @switch) match
          case DiscoveryTagConstants.TagTypeArtist | DiscoveryTagConstants.TagTypeGroup =>
            val _ = creators.add(low)
            if tid > 0 then
              val _ = creatorIds.add(tid)
          case DiscoveryTagConstants.TagTypeParody =>
            if low != "original" then
              val _ = parodies.add(low)
              val _ = specificTags.add("p:" + low)
              if tid > 0 then
                val _ = specificIds.add(tid)
          case DiscoveryTagConstants.TagTypeCharacter =>
            val _ = characters.add(low)
            val _ = specificTags.add("c:" + low)
            if tid > 0 then
              val _ = specificIds.add(tid)
          case DiscoveryTagConstants.TagTypeTag =>
            if low == "multi-work series" || low == "story arc" then hasMultiWork = true
            if low == "uncensored" || low == "decensored" then isUncensored = true
            if low == "full color" then isColorized = true
            if low == "digital" then isDigital = true
            if !EditionIgnoredTags.contains(low) &&
              !DiscoveryTagConstants.isMegaGenericTag(low) &&
              !DiscoveryTagConstants.isBoilerplateName(low)
            then
              val gCount = tagResolvedCounts(ti)
              if gCount <= 0 || gCount < DiscoveryTagConstants.MegaTagCountThreshold then
                val _ = specificTags.add("t:" + low)
                if tid > 0 then
                  val _ = specificIds.add(tid)
          case _ => ()
      ti += 1

    var ri = rawStart
    while ri < rawEnd do
      val tid = rawTagIds(ri)
      if tid > 0 && !IgnoredRawTagIds.contains(tid) && !creatorIds.contains(tid) then
        val _ = specificIds.add(tid)
      ri += 1

    if !isUncensored || !isColorized || !isDigital then
      val sb = new java.lang.StringBuilder(
        titleJapanese.length + titleEnglish.length + safeTitlePretty.length + safeFallbackTitle.length + 3
      )
      val _ = sb
        .append(titleJapanese)
        .append(' ')
        .append(titleEnglish)
        .append(' ')
        .append(safeTitlePretty)
        .append(' ')
        .append(safeFallbackTitle)
      val combinedTitles = sb.toString.toLowerCase(Locale.ROOT)
      if !isUncensored && (
          combinedTitles.contains("無修正") ||
            combinedTitles.contains("无修正") ||
            combinedTitles.contains("無修") ||
            combinedTitles.contains("无修") ||
            combinedTitles.contains("uncensored") ||
            combinedTitles.contains("decensored")
        )
      then isUncensored = true
      if !isColorized && (
          combinedTitles.contains("full color") ||
            combinedTitles.contains("colorized") ||
            combinedTitles.contains("フルカラー") ||
            combinedTitles.contains("カラー版")
        )
      then isColorized = true
      if !isDigital && (
          combinedTitles.contains("digital") ||
            combinedTitles.contains("デジタル") ||
            combinedTitles.contains("dl版") ||
            combinedTitles.contains("電子版")
        )
      then isDigital = true

    WorkProfile(
      id = id,
      localFolderPath = folderOpt,
      language = language,
      pageCount = pageCount,
      jpVersion = jpVer,
      enVersion = enVer,
      jpSeries = jpSer,
      enSeries = enSer,
      bestPartParsed = bestPart,
      creators = creators.toSet,
      nonOriginalParodies = parodies.toSet,
      characters = characters.toSet,
      specificContentTags = specificTags.toSet,
      specificRawTagIds = specificIds.toSet,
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
    if n <= 0 then IArray.empty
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
    boundary:
      var secondOrThirdFallback: Option[ParsedSeriesTitle] = None
      jpSeries match
        case Some(jp) =>
          jp.partKind match
            case PartResolutionKind.ExplicitNumber if jp.partNumber.isDefined =>
              break(Some(jp))
            case PartResolutionKind.SecondOrThird =>
              secondOrThirdFallback = Some(jp)
            case PartResolutionKind.ExplicitNumber | PartResolutionKind.Unmarked =>
              ()
        case None => ()
      var i = 0
      while i < latinSeries.length do
        val ser = latinSeries(i)
        ser.partKind match
          case PartResolutionKind.ExplicitNumber if ser.partNumber.isDefined =>
            break(Some(ser))
          case PartResolutionKind.SecondOrThird if secondOrThirdFallback.isEmpty =>
            secondOrThirdFallback = Some(ser)
          case PartResolutionKind.ExplicitNumber | PartResolutionKind.SecondOrThird | PartResolutionKind.Unmarked =>
            ()
        i += 1
      secondOrThirdFallback

  def isSameIdentityRaw(idA: Int, folderA: String, idB: Int, folderB: String): Boolean =
    if idA > 0 && idB > 0 && idA == idB then true
    else folderA != null && folderB != null && folderA == folderB

  def isSameIdentity(a: WorkProfile, b: WorkProfile): Boolean =
    if a.id.isPositive && b.id.isPositive && a.id == b.id then true
    else
      (a.localFolderPath, b.localFolderPath) match
        case (Some(pa), Some(pb))                             => pa == pb
        case (Some(_), None) | (None, Some(_)) | (None, None) => false

  private def hasSetOverlap[A](a: Set[A], b: Set[A]): Boolean =
    if a.isEmpty || b.isEmpty then false
    else
      val (smaller, larger) = if a.size <= b.size then (a, b) else (b, a)
      smaller.exists(larger.contains)

  private def effectiveLatinVersions(profile: WorkProfile): IArray[VersionKey] =
    if profile.latinVersions.nonEmpty then profile.latinVersions
    else if profile.enVersion.normalizedKey.nonEmpty then IArray(profile.enVersion)
    else IArray.empty

  private def effectiveLatinSeries(profile: WorkProfile): IArray[ParsedSeriesTitle] =
    if profile.latinSeries.nonEmpty then profile.latinSeries
    else
      profile.enSeries match
        case Some(ser) => IArray(ser)
        case None      => IArray.empty

  private inline def hasUsableJpStem(key: VersionKey): Boolean =
    key.normalizedKey.nonEmpty && (key.cjkCount >= 2 || key.alnumCount >= 4)

  private inline def hasUsableEnStem(key: VersionKey): Boolean =
    key.normalizedKey.nonEmpty && (key.alnumCount >= 4 || key.cjkCount >= 2)

  private def isStrongCjkPrefixContainment(a: String, b: String): Boolean =
    val (shorter, longer) = if a.length <= b.length then (a, b) else (b, a)
    var cjk = 0
    var i = 0
    val sLen = shorter.length
    while i < sLen do
      if SeriesStemEngine.isCjkOrKana(shorter.charAt(i)) then cjk += 1
      i += 1
    if cjk < 4 then false
    else longer.startsWith(shorter) && (longer.length - sLen) <= 18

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
            val pairMinAlnum = math.min(aVer.alnumCount, cVer.alnumCount)
            val pairMinCjk = math.min(aVer.cjkCount, cVer.cjkCount)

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

    (
      anyComparable = anyComparable,
      anyFullExact = anyFullExact,
      anyStemExact = anyStemExact,
      bestStemSim = bestStemSim,
      bestFullExactMinAlnum = bestFullExactMinAlnum,
      bestStemExactMinAlnum = bestStemExactMinAlnum,
      anyDistinctSubtitleSameStem = anyDistinctSubtitleSameStem
    )

  private def computeSetOverlap[A](a: Set[A], b: Set[A]): TagOverlapStats =
    val (smaller, larger) = if a.size <= b.size then (a, b) else (b, a)
    var shared = 0
    val iter = smaller.iterator
    while iter.hasNext do
      if larger.contains(iter.next()) then shared += 1
    val union = a.size + b.size - shared
    val minSize = smaller.size
    val jaccard = if union > 0 then shared.toDouble / union.toDouble else 0.0
    val overlapCoeff = if minSize > 0 then shared.toDouble / minSize.toDouble else 0.0
    (shared = shared, jaccard = jaccard, overlapCoeff = overlapCoeff, minSize = minSize)

  def computeSpecificTagJaccard(a: WorkProfile, b: WorkProfile): TagOverlapStats =
    if a.specificContentTags.nonEmpty && b.specificContentTags.nonEmpty then
      computeSetOverlap(a.specificContentTags, b.specificContentTags)
    else if a.specificRawTagIds.nonEmpty && b.specificRawTagIds.nonEmpty then
      computeSetOverlap(a.specificRawTagIds, b.specificRawTagIds)
    else
      (shared = 0, jaccard = 0.0, overlapCoeff = 0.0, minSize = 0)

  def belongsToAnchorSeriesCluster(anchor: WorkProfile, cand: WorkProfile): Boolean =
    val sameCreator = hasSetOverlap(anchor.creators, cand.creators)
    val sameParody = hasSetOverlap(anchor.nonOriginalParodies, cand.nonOriginalParodies)
    val jpScore = SeriesStemEngine.scoreSeriesStemPair(anchor.jpSeries, cand.jpSeries, sameCreator, sameParody)
    if jpScore.raw > 0.0 then true
    else
      val aLatinSeries = effectiveLatinSeries(anchor)
      val cLatinSeries = effectiveLatinSeries(cand)
      boundary:
        var ai = 0
        while ai < aLatinSeries.length do
          val aSer = Some(aLatinSeries(ai))
          var ci = 0
          while ci < cLatinSeries.length do
            if SeriesStemEngine.scoreSeriesStemPair(aSer, Some(cLatinSeries(ci)), sameCreator, sameParody).raw > 0.0
            then break(true)
            ci += 1
          ai += 1
        false

  def classifyPair(
      anchor: WorkProfile,
      candidate: WorkProfile,
      clusterHasThreePartSignal: Boolean
  )(using stemScorer: SymmetricScorer[NormalizedStem] = SeriesStemEngine.normalizedStemOsaScorer): WorkClassification =
    val anchorPart = anchor.resolvedPart(clusterHasThreePartSignal)
    val candPart = candidate.resolvedPart(clusterHasThreePartSignal)

    if isSameIdentity(anchor, candidate) then
      WorkClassification(
        kind = WorkRelationKind.DistinctWork,
        confidence = UnitScore.Zero,
        resolvedAnchorPart = anchorPart,
        resolvedCandidatePart = candPart,
        seriesStemKey = NormalizedStem.Empty
      )
    else
      val sameCreator = hasSetOverlap(anchor.creators, candidate.creators)
      val sameParody = hasSetOverlap(anchor.nonOriginalParodies, candidate.nonOriginalParodies)
      val sameCharacter = hasSetOverlap(anchor.characters, candidate.characters)

      val parodyConflict =
        anchor.nonOriginalParodies.nonEmpty && candidate.nonOriginalParodies.nonEmpty && !sameParody
      val characterConflict =
        anchor.characters.nonEmpty && candidate.characters.nonEmpty && !sameCharacter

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
          (math.min(anchor.jpVersion.cjkCount, candidate.jpVersion.cjkCount) >= 2 ||
            math.min(anchor.jpVersion.alnumCount, candidate.jpVersion.alnumCount) >= 4)
      val jpStemSim =
        if jpStemExact then 1.0
        else if jpValid && aJpStem.nonEmpty && cJpStem.nonEmpty then stemScorer.similarity(aJpStem, cJpStem)
        else 0.0
      val jpPrefixContains = jpValid && isStrongCjkPrefixContainment(aJpStem.raw, cJpStem.raw)

      val aLatinVersions = effectiveLatinVersions(anchor)
      val cLatinVersions = effectiveLatinVersions(candidate)
      val latinMatch = compareLatinVersions(aLatinVersions, cLatinVersions)
      val aEnStem =
        if anchor.enVersion.stemWithoutPart.nonEmpty then anchor.enVersion.stemWithoutPart
        else anchor.enVersion.normalizedKey

      val resolvedPartConflict = anchorPart.isDefined && candPart.isDefined && anchorPart != candPart
      val oneSidedPartConflict =
        (anchorPart.exists(p => p.raw >= 2 || p.isPrologue) && candPart.isEmpty) ||
          (candPart.exists(p => p.raw >= 2 || p.isPrologue) && anchorPart.isEmpty)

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
        WorkClassification(
          kind = WorkRelationKind.SameWorkEdition,
          confidence = UnitScore.clamped(editionConfidence),
          resolvedAnchorPart = anchorPart,
          resolvedCandidatePart = candPart,
          seriesStemKey = if aJpStem.nonEmpty then aJpStem else aEnStem
        )
      else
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
        val bestSeriesStemScore = math.max(jpSeriesScore, enSeriesScore)
        if bestSeriesStemScore > 0.0 && !parodyConflict then
          val differentParts =
            resolvedPartConflict ||
              (anchorPart.isEmpty && candPart.isDefined) ||
              (anchorPart.isDefined && candPart.isEmpty)
          val distinctPageCount =
            bothHavePages && pageDelta > math.max(3, (refPages * 8) / 100)
          val distinctSubtitles =
            (jpValid && aJpFull != cJpFull && jpStemExact) ||
              latinMatch.anyDistinctSubtitleSameStem
          val samePartBoth = anchorPart.isDefined && candPart.isDefined && anchorPart == candPart
          if !samePartBoth && (differentParts || distinctPageCount || distinctSubtitles) then
            val partBonus = if differentParts then 0.12 else 0.0
            val seriesKey =
              anchor.jpSeries
                .map(_.seriesStem)
                .filter(_.nonEmpty)
                .orElse(anchor.enSeries.map(_.seriesStem))
                .getOrElse(NormalizedStem.Empty)
            WorkClassification(
              kind = WorkRelationKind.SeriesSibling,
              confidence = UnitScore.clamped(bestSeriesStemScore + partBonus),
              resolvedAnchorPart = anchorPart,
              resolvedCandidatePart = candPart,
              seriesStemKey = seriesKey
            )
          else
            WorkClassification(
              kind = WorkRelationKind.DistinctWork,
              confidence = UnitScore.Zero,
              resolvedAnchorPart = anchorPart,
              resolvedCandidatePart = candPart,
              seriesStemKey = NormalizedStem.Empty
            )
        else
          WorkClassification(
            kind = WorkRelationKind.DistinctWork,
            confidence = UnitScore.Zero,
            resolvedAnchorPart = anchorPart,
            resolvedCandidatePart = candPart,
            seriesStemKey = NormalizedStem.Empty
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
    boundary:
      if resolvedPartConflict || parodyConflict || oneSidedPartConflict then break(0.0)

      val jpExactEdition = jpFullExact || (jpStemExact && anchorPart == candPart)
      val enExactEdition = latinMatch.anyFullExact || (latinMatch.anyStemExact && anchorPart == candPart)
      val strongTitleProof =
        jpExactEdition ||
          enExactEdition ||
          (jpValid && jpStemSim >= 0.86) ||
          latinMatch.bestStemSim >= 0.88

      if bothHavePages then
        val hardMaxDelta =
          if strongTitleProof then math.max(8, (refPages * 20) / 100)
          else math.max(5, (refPages * 15) / 100)
        if pageDelta > hardMaxDelta then break(0.0)
      if characterConflict && !jpExactEdition then break(0.0)

      val hasStrongLatinMatch = enExactEdition || latinMatch.bestStemSim >= 0.88
      val jpTitleVeto =
        !hasStrongLatinMatch &&
          jpValid &&
          (anchor.jpVersion.cjkCount >= 3 || anchor.jpVersion.alnumCount >= 5) &&
          (candidate.jpVersion.cjkCount >= 3 || candidate.jpVersion.alnumCount >= 5) &&
          jpStemSim < 0.45 &&
          !jpPrefixContains
      if jpTitleVeto then break(0.0)

      val knownSameLanguage =
        anchor.language != GalleryLanguage.Unknown &&
          anchor.language != GalleryLanguage.All &&
          anchor.language == candidate.language
      if knownSameLanguage && !anchor.hasDistinctEditionFlagFrom(candidate) then
        val (sameLangComparable, sameLangSim) = anchor.language match
          case GalleryLanguage.Japanese =>
            (jpValid || latinMatch.anyComparable, if jpValid then jpStemSim else latinMatch.bestStemSim)
          case GalleryLanguage.Chinese =>
            (jpValid || latinMatch.anyComparable, math.max(jpStemSim, latinMatch.bestStemSim))
          case GalleryLanguage.English | GalleryLanguage.All | GalleryLanguage.Unknown =>
            (latinMatch.anyComparable || jpValid, if latinMatch.anyComparable then latinMatch.bestStemSim else jpStemSim)
        if sameLangComparable && sameLangSim < 0.50 && !jpPrefixContains then break(0.0)

      val pageScore =
        if bothHavePages then
          if pageDelta == 0 then 0.20
          else if pageDelta <= 2 then 0.14
          else if pageDelta <= 4 then 0.08
          else 0.0
        else 0.05
      val creatorBonus = if sameCreator then 0.14 else 0.0
      val contextBonus = (if sameParody then 0.06 else 0.0) + (if sameCharacter then 0.06 else 0.0)

      val minJpCjk = math.min(anchor.jpVersion.cjkCount, candidate.jpVersion.cjkCount)
      val minJpAlnum = math.min(anchor.jpVersion.alnumCount, candidate.jpVersion.alnumCount)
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
          (!bothHavePages || pageDelta <= math.max(8, (refPages * 20) / 100)) &&
          anchor.jpVersion.cjkCount >= 3 &&
          candidate.jpVersion.cjkCount >= 3 &&
          jpStemSim >= 0.62
      if proofAExact || proofAFuzzy || proofACjkNumberedCrossLang then
        val base =
          if proofAExact then 0.72
          else if proofAFuzzy then 0.60
          else 0.58
        break(math.min(1.0, base + pageScore + creatorBonus + contextBonus))

      val enExactMinAlnum = math.max(
        latinMatch.bestFullExactMinAlnum,
        if anchorPart == candPart then latinMatch.bestStemExactMinAlnum else 0
      )
      val proofBExact =
        enExactEdition && (sameCreator || (enExactMinAlnum >= 14 && (sameParody || sameCharacter)))
      val proofBFuzzy =
        latinMatch.anyComparable && sameCreator && latinMatch.bestStemSim >= 0.84 && anchorPart == candPart
      if proofBExact || proofBFuzzy then
        val base = if proofBExact then 0.66 else 0.56
        break(math.min(1.0, base + pageScore + creatorBonus + contextBonus))

      val diffLangOrEdition =
        (anchor.language != GalleryLanguage.Unknown &&
          candidate.language != GalleryLanguage.Unknown &&
          anchor.language != candidate.language) ||
          anchor.hasDistinctEditionFlagFrom(candidate)
      val tightPageMatch = bothHavePages && pageDelta <= math.max(5, (refPages * 15) / 100)
      if sameCreator && diffLangOrEdition && tightPageMatch && !parodyConflict && !characterConflict && !jpTitleVeto
      then
        val tagStats = computeSpecificTagJaccard(anchor, candidate)
        val passesProofC =
          (tagStats.shared >= 4 && tagStats.jaccard >= 0.60) ||
            (tagStats.shared >= 4 && tagStats.minSize >= 4 && tagStats.overlapCoeff >= 0.80) ||
            (tagStats.shared >= 2 && tagStats.shared <= 3 && tagStats.minSize <= 4 && tagStats.jaccard >= 0.78)
        if passesProofC then
          break(math.min(0.94, 0.56 + 0.24 * tagStats.jaccard + pageScore * 0.6 + contextBonus))

      0.0

  def classifyPool(anchorIdx: Int, batch: GalleryBatch): PoolClassificationResult =
    val n = batch.count
    if anchorIdx < 0 || anchorIdx >= n then
      throw new IllegalArgumentException(s"anchorIdx $anchorIdx out of bounds for GalleryBatch count $n")
    val profiles = buildAllProfiles(batch)
    val anchorProfile = profiles(anchorIdx)
    if n <= 1 then
      val threePart = anchorProfile.contributesThreePartSignal
      PoolClassificationResult(
        clusterHasThreePartSignal = threePart,
        resolvedAnchorPart = anchorProfile.resolvedPart(threePart),
        sameWorkEditions = IArray.empty,
        seriesSiblings = IArray.empty,
        distinctWorks = IArray.empty
      )
    else
      classifyPoolInternal(anchorProfile, profiles, skipIndex = anchorIdx)

  def classifyPoolWithAnchor(
      anchorProfile: WorkProfile,
      candidatesBatch: GalleryBatch
  ): PoolClassificationResult =
    if candidatesBatch.count == 0 then
      val threePart = anchorProfile.contributesThreePartSignal
      PoolClassificationResult(
        clusterHasThreePartSignal = threePart,
        resolvedAnchorPart = anchorProfile.resolvedPart(threePart),
        sameWorkEditions = IArray.empty,
        seriesSiblings = IArray.empty,
        distinctWorks = IArray.empty
      )
    else
      classifyPoolInternal(anchorProfile, buildAllProfiles(candidatesBatch), skipIndex = -1)

  def classifyPoolFromProfiles(
      anchorProfile: WorkProfile,
      candidateProfiles: IArray[WorkProfile]
  ): PoolClassificationResult =
    if candidateProfiles.isEmpty then
      val threePart = anchorProfile.contributesThreePartSignal
      PoolClassificationResult(
        clusterHasThreePartSignal = threePart,
        resolvedAnchorPart = anchorProfile.resolvedPart(threePart),
        sameWorkEditions = IArray.empty,
        seriesSiblings = IArray.empty,
        distinctWorks = IArray.empty
      )
    else
      classifyPoolInternal(anchorProfile, candidateProfiles, skipIndex = -1)

  private def classifyPoolInternal(
      anchorProfile: WorkProfile,
      profiles: IArray[WorkProfile],
      skipIndex: Int
  ): PoolClassificationResult =
    val n = profiles.length
    val threePartSignal =
      if anchorProfile.contributesThreePartSignal then true
      else
        boundary:
          var i = 0
          while i < n do
            if i != skipIndex then
              val cand = profiles(i)
              if !isSameIdentity(anchorProfile, cand) &&
                cand.contributesThreePartSignal &&
                belongsToAnchorSeriesCluster(anchorProfile, cand)
              then break(true)
            i += 1
          false

    val resolvedAnchorPart = anchorProfile.resolvedPart(threePartSignal)
    val editions = new ArrayBuffer[ClassifiedIndex]()
    val siblings = new ArrayBuffer[ClassifiedIndex]()
    val distinct = new ArrayBuffer[ClassifiedIndex]()

    var i = 0
    while i < n do
      if i != skipIndex then
        val cand = profiles(i)
        if !isSameIdentity(anchorProfile, cand) then
          val cls = classifyPair(anchorProfile, cand, threePartSignal)
          val entry = ClassifiedIndex(i, cls)
          cls.kind match
            case WorkRelationKind.SameWorkEdition => editions += entry
            case WorkRelationKind.SeriesSibling   => siblings += entry
            case WorkRelationKind.DistinctWork    => distinct += entry
      i += 1

    PoolClassificationResult(
      clusterHasThreePartSignal = threePartSignal,
      resolvedAnchorPart = resolvedAnchorPart,
      sameWorkEditions = IArray.unsafeFromArray(editions.toArray),
      seriesSiblings = IArray.unsafeFromArray(siblings.toArray),
      distinctWorks = IArray.unsafeFromArray(distinct.toArray)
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

  def deduplicateRelatedEditions(
      batch: GalleryBatch,
      preferredLanguage: GalleryLanguage,
      offlineIds: Set[Int]
  ): IArray[Int] =
    val n = batch.count
    if n <= 1 then IArray.tabulate(n)(identity)
    else
      val profiles = buildAllProfiles(batch)
      val clusters = new ArrayBuffer[ArrayBuffer[Int]](n)
      var i = 0
      while i < n do
        val p = profiles(i)
        val matchedClusterIdx =
          boundary:
            var cIdx = 0
            while cIdx < clusters.length do
              val rep = profiles(clusters(cIdx)(0))
              val threePart = p.contributesThreePartSignal || rep.contributesThreePartSignal
              if classifyPair(rep, p, threePart).kind == WorkRelationKind.SameWorkEdition then
                break(cIdx)
              cIdx += 1
            -1
        if matchedClusterIdx >= 0 then clusters(matchedClusterIdx) += i
        else
          val group = new ArrayBuffer[Int](2)
          group += i
          clusters += group
        i += 1

      val prefLangOpt: Option[GalleryLanguage] = preferredLanguage match
        case GalleryLanguage.All | GalleryLanguage.Unknown => None
        case GalleryLanguage.English                       => Some(GalleryLanguage.English)
        case GalleryLanguage.Chinese                       => Some(GalleryLanguage.Chinese)
        case GalleryLanguage.Japanese                      => Some(GalleryLanguage.Japanese)

      val out = new Array[Int](clusters.length)
      var gIdx = 0
      while gIdx < clusters.length do
        val group = clusters(gIdx)
        if group.length == 1 then out(gIdx) = group(0)
        else
          var bestIdx = group(0)
          var bestScore = editionPreferenceScore(batch, bestIdx, prefLangOpt, offlineIds)
          var k = 1
          while k < group.length do
            val idx = group(k)
            val sc = editionPreferenceScore(batch, idx, prefLangOpt, offlineIds)
            if sc > bestScore then
              bestScore = sc
              bestIdx = idx
            k += 1
          out(gIdx) = bestIdx
        gIdx += 1
      IArray.unsafeFromArray(out)

  private def editionPreferenceScore(
      batch: GalleryBatch,
      idx: Int,
      preferredLanguage: Option[GalleryLanguage],
      offlineIds: Set[Int]
  ): Int =
    var score = 0
    if preferredLanguage.contains(batch.languageAt(idx)) then score += 8
    val gid = batch.galleryIdAt(idx)
    if batch.isLocalAt(idx) || (gid.isPositive && offlineIds.contains(gid.raw)) then score += 4
    if SeriesStemEngine.hasUncensoredMarkerAt(batch, idx) then score += 1
    score
