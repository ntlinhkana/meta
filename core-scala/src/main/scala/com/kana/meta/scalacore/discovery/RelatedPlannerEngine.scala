package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, MutExt, SoaGuards}
import DomainTypes.GalleryId
import MutExt.*
import java.util.{ArrayList, Arrays, Comparator, HashMap, HashSet, LinkedHashMap, LinkedHashSet, Locale}
import scala.annotation.switch

/*
 * Closed sort-order ADT matching com.kana.meta.core.model.SortType ordinals
 * and prefValue strings used in tier deduplication keys.
 */
enum PlannerSortOrder extends java.lang.Enum[PlannerSortOrder]:
  case RecentAllTime, PopularAllTime, PopularWeekly, PopularDaily, PopularMonth
  inline def ordinalCode: Int = this.ordinal
  def prefValue: String = this match
    case PlannerSortOrder.RecentAllTime  => "recent"
    case PlannerSortOrder.PopularAllTime => "popular"
    case PlannerSortOrder.PopularWeekly  => "popular-week"
    case PlannerSortOrder.PopularDaily   => "popular-today"
    case PlannerSortOrder.PopularMonth   => "popular-month"

object PlannerSortOrder:
  inline given CanEqual[PlannerSortOrder, PlannerSortOrder] = CanEqual.derived

/*
 * Closed ADT capturing why a candidate passed the online relevance gate.
 * Replaces the 7-boolean conjunction in RelatedQueryPlanner.kt.
 */
enum CandidateMatchTier extends java.lang.Enum[CandidateMatchTier]:
  case SeriesSibling, SameCreatorNoMetadata, SameCreatorParodyOrCharacter,
    SameCreatorThematic, CrossCreatorParodyOrCharacter, CrossCreatorBehavioralSeed,
    CrossCreatorSpecificTags, CrossCreatorRareTag, CrossCreatorGenericCosine

object CandidateMatchTier:
  inline given CanEqual[CandidateMatchTier, CandidateMatchTier] = CanEqual.derived

/*
 * Closed ADT for candidate relevance evaluation: rejected on avoided tag,
 * accepted with its winning CandidateMatchTier, or below relevance threshold.
 */
enum RelevanceDecision:
  case RejectedAvoided
  case Accepted(tier: CandidateMatchTier, score: Double, cosine: Double)
  case BelowRelevanceThreshold(score: Double, cosine: Double)

object RelevanceDecision:
  inline given CanEqual[RelevanceDecision, RelevanceDecision] = CanEqual.derived

final class QueryTier(
    val tierNumber: Int,
    val label: String,
    val query: String,
    val maxPages: Int,
    val sort: PlannerSortOrder,
    val isSeriesTier: Boolean,
    val isUnnumberedSeriesProbe: Boolean
)

final class CrossArtistTarget(
    val sourceTagIndex: Int,
    val tagId: Int,
    val tagTypeId: Int,
    val tagName: String,
    val tagRawCount: Int
)

/*
 * Immutable pre-indexed related query plan. All type-indexed lookup tables
 * (weightsByType, avoidedByType) are eagerly built at construction time so
 * scoring, gating, and MMR reranking never rebuild maps and never use lazy val.
 */
final class RelatedPlan(
    val sourceGalleryId: GalleryId,
    val preferredLanguage: GalleryLanguage,
    val tiers: IArray[QueryTier],
    val tagWeightKeys: IArray[String],
    val tagWeightValues: IArray[Double],
    val avoidedTagKeys: IArray[String],
    val anchorNorm: Double,
    val anchorArtists: HashSet[String],
    val anchorGroups: HashSet[String],
    val anchorCreatorKeys: HashSet[String],
    val anchorParodies: HashSet[String],
    val anchorCharacters: HashSet[String],
    val anchorNonMegaTagKeys: HashSet[String],
    val crossArtistTargets: IArray[CrossArtistTarget],
    val weightsByType: IArray[HashMap[String, java.lang.Double]],
    val avoidedByType: IArray[HashSet[String]]
):
  inline def hasAvoidedRules: Boolean = avoidedTagKeys.length > 0
  inline def hasWeights: Boolean = tagWeightKeys.length > 0

/*
 * Tag weight vector for MMR inter-candidate cosine redundancy, paired with a
 * SymmetricScorer[TagWeightVector] instance to guarantee symmetry by construction.
 */
final class TagWeightVector(
    val weights: HashMap[String, java.lang.Double],
    val norm: Double
)

final class AnchorBadgeProfile(
    val artists: HashSet[String],
    val groups: HashSet[String],
    val characters: HashSet[String],
    val parodies: HashSet[String]
)

/*
 * Zero-regex, zero-scala.collection Scala 3.9.0 engine with 100% behavioral
 * parity with com.kana.meta.core.policy.RelatedQueryPlanner and Pascal
 * meta_similarity.pas (IDF weighting curve, 2-token creator swap
 * canonicalization, closed-ADT relevance gate, slate-capped MMR reranker,
 * and flat index ranking).
 */
object RelatedPlannerEngine:

  final val GlobalCorpusDocs: Double = 580_000.0
  final val UnknownTagCountFallback: Int = 1_500
  final val MaxAvoidedQueryTags: Int = 12
  final val LanguageMatchBonus: Double = 0.04
  final val SameArtistThematicBonus: Double = 0.11
  final val SameArtistWeakBonus: Double = 0.04
  final val SameGroupThematicBonus: Double = 0.06
  final val SameGroupWeakBonus: Double = 0.03
  final val SameCharacterBonus: Double = 0.08
  final val SameParodyBonus: Double = 0.06
  final val BehavioralSeedBonus: Double = 0.10
  final val OnlineMmrLambda: Double = 0.72
  final val SlateWindowSize: Int = 20
  final val MaxAnchorCreatorPerSlate: Int = 3
  final val MaxOtherCreatorPerSlate: Int = 2
  final val PreMmrMaxAnchorCreator: Int = 6
  final val PreMmrMaxOtherCreator: Int = 4
  final val CreatorSpacingPenalty: Double = 0.30

  private final val TagTypeBucketCount: Int = 8

  private val EmptyQueryTiers: IArray[QueryTier] =
    IArray.unsafeFromArray(new Array[QueryTier](0))

  private val EmptyCrossArtistTargets: IArray[CrossArtistTarget] =
    IArray.unsafeFromArray(new Array[CrossArtistTarget](0))

  private val EmptyWeightVector: TagWeightVector =
    new TagWeightVector(new HashMap[String, java.lang.Double](0), 0.0)

  private final class WeightedTagEntry(
      val sourceIndex: Int,
      val tagId: Int,
      val tagTypeId: Int,
      val rawName: String,
      val lowerName: String,
      val rawCount: Int,
      val resolvedCount: Int,
      val weight: Double
  )

  private final class CandidateScanStats(
      val rejectedAvoided: Boolean,
      val dot: Double,
      val candNormSq: Double,
      val sameArtist: Boolean,
      val sameGroup: Boolean,
      val sameParody: Boolean,
      val sameCharacter: Boolean,
      val nonMegaSharedTags: Int,
      val bestSharedNonMegaCount: Int
  )

  private val RejectedScanStats: CandidateScanStats = new CandidateScanStats(
    rejectedAvoided = true,
    dot = 0.0,
    candNormSq = 0.0,
    sameArtist = false,
    sameGroup = false,
    sameParody = false,
    sameCharacter = false,
    nonMegaSharedTags = 0,
    bestSharedNonMegaCount = Int.MaxValue
  )

  private final class MmrNode(
      val batchIndex: Int,
      val rel: Double,
      val vector: TagWeightVector,
      val creatorKey: String,
      val isAnchorCreator: Boolean,
      var selected: Boolean = false
  )

  private final class RankedEntry(
      val batchIndex: Int,
      val score: Double,
      val isSeries: Boolean,
      val order: Int
  )

  private val WeightedTagComparator: Comparator[WeightedTagEntry] =
    (a: WeightedTagEntry, b: WeightedTagEntry) =>
      val cmp = java.lang.Double.compare(b.weight, a.weight)
      if cmp != 0 then cmp else Integer.compare(a.rawCount, b.rawCount)

  private val MmrNodeRelDescComparator: Comparator[MmrNode] =
    (a: MmrNode, b: MmrNode) => java.lang.Double.compare(b.rel, a.rel)

  private val RankedEntryComparator: Comparator[RankedEntry] =
    (a: RankedEntry, b: RankedEntry) =>
      val serCmp = java.lang.Boolean.compare(b.isSeries, a.isSeries)
      if serCmp != 0 then serCmp
      else
        val scoreCmp = java.lang.Double.compare(b.score, a.score)
        if scoreCmp != 0 then scoreCmp else Integer.compare(a.order, b.order)

  /* Symmetric cosine scorer for MMR candidate redundancy */
  given tagWeightCosineScorer: SymmetricScorer[TagWeightVector] with
    def similarity(a: TagWeightVector, b: TagWeightVector): Double =
      if a.norm <= 1e-6 || b.norm <= 1e-6 || a.weights.isEmpty() || b.weights.isEmpty() then 0.0
      else
        val smaller = if a.weights.size() <= b.weights.size() then a.weights else b.weights
        val larger = if a.weights.size() <= b.weights.size() then b.weights else a.weights
        var dot = 0.0
        val iter = smaller.entrySet().iterator()
        while iter.hasNext() do
          val entry = iter.next()
          val ow = larger.get(entry.getKey())
          if ow != null then
            val ov = ow.doubleValue()
            if ov > 0.0 then dot += entry.getValue().doubleValue() * ov
        if dot > 0.0 then SoaGuards.clampDouble(dot / (a.norm * b.norm), 0.0, 1.0)
        else 0.0

  def tagTypeSingle(tagTypeId: Int): String =
    (tagTypeId: @switch) match
      case DiscoveryTagConstants.TagTypeParody    => "parody"
      case DiscoveryTagConstants.TagTypeCharacter => "character"
      case DiscoveryTagConstants.TagTypeTag       => "tag"
      case DiscoveryTagConstants.TagTypeArtist    => "artist"
      case DiscoveryTagConstants.TagTypeGroup     => "group"
      case DiscoveryTagConstants.TagTypeLanguage  => "language"
      case DiscoveryTagConstants.TagTypeCategory  => "category"
      case _                                      => ""

  private def matchTagTypeLower(s: String): Int =
    s match
      case "tag"       => DiscoveryTagConstants.TagTypeTag
      case "parody"    => DiscoveryTagConstants.TagTypeParody
      case "character" => DiscoveryTagConstants.TagTypeCharacter
      case "artist"    => DiscoveryTagConstants.TagTypeArtist
      case "group"     => DiscoveryTagConstants.TagTypeGroup
      case "language"  => DiscoveryTagConstants.TagTypeLanguage
      case "category"  => DiscoveryTagConstants.TagTypeCategory
      case _           => DiscoveryTagConstants.TagTypeUnknown

  def tagTypeFromSingleName(name: String): Int =
    if name == null || name.isEmpty then DiscoveryTagConstants.TagTypeUnknown
    else
      val direct = matchTagTypeLower(name)
      if direct != DiscoveryTagConstants.TagTypeUnknown then direct
      else matchTagTypeLower(CharScan.trimLowerRoot(name))

  def formatQueryTag(tagTypeId: Int, rawName: String, avoided: Boolean): String =
    val safeName = CharScan.nonNull(rawName)
    val prefix = if avoided then "-" else ""
    val single = tagTypeSingle(tagTypeId)
    val typePrefix = if !single.isEmpty then single + ":" else ""
    prefix + typePrefix + "\"" + safeName + "\""

  private def languageQueryTagOrNull(lang: GalleryLanguage): String =
    lang match
      case GalleryLanguage.English                     => "language:\"english\""
      case GalleryLanguage.Chinese                     => "language:\"chinese\""
      case GalleryLanguage.Japanese                    => "language:\"japanese\""
      case GalleryLanguage.All | GalleryLanguage.Unknown => null

  def normalizeLanguage(lang: GalleryLanguage): GalleryLanguage =
    lang match
      case GalleryLanguage.Unknown  => GalleryLanguage.All
      case GalleryLanguage.English  => GalleryLanguage.English
      case GalleryLanguage.Chinese  => GalleryLanguage.Chinese
      case GalleryLanguage.Japanese => GalleryLanguage.Japanese
      case GalleryLanguage.All      => GalleryLanguage.All

  private def needsRootLower(s: String): Boolean =
    var i = 0
    val len = s.length
    while i < len do
      val c = s.charAt(i)
      if (c >= 'A' && c <= 'Z') || c.toInt >= 128 then return true
      i += 1
    false

  def normalizeTagName(raw: String): String =
    val trimmed = CharScan.trim(raw)
    if trimmed.isEmpty then ""
    else if needsRootLower(trimmed) then trimmed.toLowerCase(Locale.ROOT)
    else trimmed

  inline def isBoilerplateName(lowerName: String): Boolean =
    DiscoveryTagConstants.isBoilerplateName(lowerName)

  def isBoilerplateTag(tagTypeId: Int, tagName: String): Boolean =
    (tagTypeId: @switch) match
      case DiscoveryTagConstants.TagTypeLanguage |
          DiscoveryTagConstants.TagTypeCategory |
          DiscoveryTagConstants.TagTypeUnknown =>
        true
      case DiscoveryTagConstants.TagTypeParody |
          DiscoveryTagConstants.TagTypeCharacter |
          DiscoveryTagConstants.TagTypeTag |
          DiscoveryTagConstants.TagTypeArtist |
          DiscoveryTagConstants.TagTypeGroup =>
        isBoilerplateName(normalizeTagName(tagName))
      case _ =>
        true

  def tagKey(tagTypeId: Int, tagName: String): String =
    tagTypeSingle(tagTypeId) + ":" + normalizeTagName(tagName)

  def computeTagWeight(tagTypeId: Int, tagName: String, resolvedCount: Int): Double =
    (tagTypeId: @switch) match
      case DiscoveryTagConstants.TagTypeLanguage |
          DiscoveryTagConstants.TagTypeCategory |
          DiscoveryTagConstants.TagTypeUnknown =>
        0.0
      case _ =>
        computeTagWeightNormalized(tagTypeId, normalizeTagName(tagName), resolvedCount)

  def computeTagWeightNormalized(tagTypeId: Int, lowerName: String, resolvedCount: Int): Double =
    if lowerName.isEmpty || DiscoveryTagConstants.BoilerplateStopList.contains(lowerName) then 0.0
    else
      val typeMultiplier =
        (tagTypeId: @switch) match
          case DiscoveryTagConstants.TagTypeCharacter => 4.0
          case DiscoveryTagConstants.TagTypeParody =>
            if lowerName == "original" then 0.0 else 3.8
          case DiscoveryTagConstants.TagTypeTag => 2.4
          case _                                => 0.0
      if typeMultiplier <= 0.0 then 0.0
      else
        val isKnownMega =
          tagTypeId == DiscoveryTagConstants.TagTypeTag &&
            DiscoveryTagConstants.MegaGenericTags.contains(lowerName)
        val effectiveCount =
          if resolvedCount > 0 then resolvedCount
          else if isKnownMega then 120_000
          else UnknownTagCountFallback
        val rawIdf = SoaGuards.clampDouble(
          Math.log((GlobalCorpusDocs + 1.0) / (effectiveCount.toDouble + 10.0)),
          0.18,
          9.50
        )
        val normIdf = rawIdf / 4.20
        val idfFactor =
          if tagTypeId == DiscoveryTagConstants.TagTypeTag then
            if effectiveCount >= 90_000 then 0.06
            else if effectiveCount >= 45_000 then 0.18
            else if effectiveCount >= 18_000 then 0.50 * normIdf
            else normIdf * normIdf
          else 0.85 + 0.18 * normIdf
        typeMultiplier * idfFactor

  private def computeCreatorSalience(tagTypeId: Int, lowerName: String, resolvedCount: Int): Double =
    if lowerName.isEmpty then 0.0
    else
      val base =
        (tagTypeId: @switch) match
          case DiscoveryTagConstants.TagTypeArtist => 4.0
          case DiscoveryTagConstants.TagTypeGroup  => 3.2
          case _                                   => 0.0
      if base <= 0.0 then 0.0
      else
        val effectiveCount = if resolvedCount > 0 then resolvedCount else UnknownTagCountFallback
        val rawIdf = SoaGuards.clampDouble(
          Math.log((GlobalCorpusDocs + 1.0) / (effectiveCount.toDouble + 10.0)),
          0.18,
          9.50
        )
        base * (0.85 + 0.18 * (rawIdf / 4.20))

  /* Canonicalizes 2-token artist/group names via lexicographic token swap */
  def canonicalCreatorKey(rawName: String): String =
    val clean = normalizeTagName(rawName)
    if clean.isEmpty then ""
    else
      val space = clean.indexOf(' ')
      if space <= 0 || space >= clean.length - 1 || clean.indexOf(' ', space + 1) >= 0 then clean
      else
        val a = clean.substring(0, space)
        val b = clean.substring(space + 1)
        if a.compareTo(b) <= 0 then a + " " + b else b + " " + a

  def primaryCreatorKey(
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      start: Int,
      end: Int
  ): String =
    if start >= end then return null
    var groupFallback: String = null
    var i = start
    while i < end do
      (tagTypeIds(i).toInt: @switch) match
        case DiscoveryTagConstants.TagTypeArtist =>
          val key = canonicalCreatorKey(tagNames(i))
          if !key.isEmpty then return key
        case DiscoveryTagConstants.TagTypeGroup =>
          if groupFallback == null then
            val key = canonicalCreatorKey(tagNames(i))
            if !key.isEmpty then groupFallback = key
        case _ => ()
      i += 1
    groupFallback

  def primaryCreatorKeyAt(batch: GalleryBatch, idx: Int): String =
    primaryCreatorKey(batch.tagTypeIds, batch.tagNames, batch.tagStart(idx), batch.tagEnd(idx))

  def isAnchorCreator(
      plan: RelatedPlan,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      start: Int,
      end: Int
  ): Boolean =
    if start >= end || plan.anchorCreatorKeys.isEmpty() then return false
    var i = start
    while i < end do
      val tid = tagTypeIds(i).toInt
      if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
        val key = canonicalCreatorKey(tagNames(i))
        if !key.isEmpty && plan.anchorCreatorKeys.contains(key) then return true
      i += 1
    false

  def isAnchorCreatorAt(plan: RelatedPlan, batch: GalleryBatch, idx: Int): Boolean =
    isAnchorCreator(plan, batch.tagTypeIds, batch.tagNames, batch.tagStart(idx), batch.tagEnd(idx))

  private def sharesAnchorCreator(
      batch: GalleryBatch,
      idx: Int,
      anchorKeys: HashSet[String]
  ): Boolean =
    if anchorKeys.isEmpty() then return false
    var j = batch.tagStart(idx)
    val jEnd = batch.tagEnd(idx)
    while j < jEnd do
      val tid = batch.tagTypeIds(j).toInt
      if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
        val k = canonicalCreatorKey(batch.tagNames(j))
        if !k.isEmpty && anchorKeys.contains(k) then return true
      j += 1
    false

  def countDistinctCrossArtistsInRange(
      batch: GalleryBatch,
      anchorIdx: Int,
      startIdx: Int,
      endIdx: Int
  ): Int =
    if startIdx >= endIdx then return 0
    val anchorKeys = new HashSet[String]()
    var ti = batch.tagStart(anchorIdx)
    val tEnd = batch.tagEnd(anchorIdx)
    while ti < tEnd do
      val tid = batch.tagTypeIds(ti).toInt
      if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
        val k = canonicalCreatorKey(batch.tagNames(ti))
        if !k.isEmpty then anchorKeys.addUnit(k)
      ti += 1

    val distinct = new HashSet[String]()
    var i = startIdx
    while i < endIdx do
      if i != anchorIdx && !sharesAnchorCreator(batch, i, anchorKeys) then
        val pk = primaryCreatorKeyAt(batch, i)
        if pk != null then distinct.addUnit(pk)
      i += 1
    distinct.size()

  def countDistinctCrossArtists(batch: GalleryBatch, anchorIdx: Int): Int =
    countDistinctCrossArtistsInRange(batch, anchorIdx, 0, batch.count)

  def extractAnchorBadgeProfileFromArrays(
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      start: Int,
      end: Int
  ): AnchorBadgeProfile =
    val artists = new HashSet[String]()
    val groups = new HashSet[String]()
    val characters = new HashSet[String]()
    val parodies = new HashSet[String]()
    var i = start
    while i < end do
      (tagTypeIds(i).toInt: @switch) match
        case DiscoveryTagConstants.TagTypeArtist =>
          val k = canonicalCreatorKey(tagNames(i))
          if !k.isEmpty then artists.addUnit(k)
        case DiscoveryTagConstants.TagTypeGroup =>
          val k = canonicalCreatorKey(tagNames(i))
          if !k.isEmpty then groups.addUnit(k)
        case DiscoveryTagConstants.TagTypeCharacter =>
          val n = normalizeTagName(tagNames(i))
          if !n.isEmpty then characters.addUnit(n)
        case DiscoveryTagConstants.TagTypeParody =>
          val n = normalizeTagName(tagNames(i))
          if !n.isEmpty && n != "original" then parodies.addUnit(n)
        case _ => ()
      i += 1
    new AnchorBadgeProfile(artists, groups, characters, parodies)

  def extractAnchorBadgeProfile(batch: GalleryBatch, anchorIdx: Int): AnchorBadgeProfile =
    extractAnchorBadgeProfileFromArrays(
      batch.tagTypeIds,
      batch.tagNames,
      batch.tagStart(anchorIdx),
      batch.tagEnd(anchorIdx)
    )

  def describeRelationBadgeWithProfile(
      anchorProfile: AnchorBadgeProfile,
      candTagTypeIds: IArray[Byte],
      candTagNames: IArray[String],
      start: Int,
      end: Int,
      isSeriesMatch: Boolean,
      isOfflineSaved: Boolean
  ): String =
    if isSeriesMatch then return "Series"
    if anchorProfile == null then return if isOfflineSaved then "In Library" else null
    var sameArtist = false
    var sameGroup = false
    var sameChar = false
    var sameParody = false
    var i = start
    while i < end && !sameArtist do
      (candTagTypeIds(i).toInt: @switch) match
        case DiscoveryTagConstants.TagTypeArtist =>
          if !anchorProfile.artists.isEmpty() then
            val k = canonicalCreatorKey(candTagNames(i))
            if !k.isEmpty && anchorProfile.artists.contains(k) then sameArtist = true
        case DiscoveryTagConstants.TagTypeGroup =>
          if !sameGroup && !anchorProfile.groups.isEmpty() then
            val k = canonicalCreatorKey(candTagNames(i))
            if !k.isEmpty && anchorProfile.groups.contains(k) then sameGroup = true
        case DiscoveryTagConstants.TagTypeCharacter =>
          if !sameChar && !anchorProfile.characters.isEmpty() then
            val n = normalizeTagName(candTagNames(i))
            if !n.isEmpty && anchorProfile.characters.contains(n) then sameChar = true
        case DiscoveryTagConstants.TagTypeParody =>
          if !sameParody && !anchorProfile.parodies.isEmpty() then
            val n = normalizeTagName(candTagNames(i))
            if !n.isEmpty && anchorProfile.parodies.contains(n) then sameParody = true
        case _ => ()
      i += 1
    if sameArtist then "Same Artist"
    else if sameGroup then "Same Circle"
    else if sameChar then "Same Character"
    else if sameParody then "Same Parody"
    else if isOfflineSaved then "In Library"
    else null

  def describeRelationBadgeAt(
      anchorProfile: AnchorBadgeProfile,
      batch: GalleryBatch,
      candIdx: Int,
      isSeriesMatch: Boolean,
      isOfflineSaved: Boolean
  ): String =
    describeRelationBadgeWithProfile(
      anchorProfile = anchorProfile,
      candTagTypeIds = batch.tagTypeIds,
      candTagNames = batch.tagNames,
      start = batch.tagStart(candIdx),
      end = batch.tagEnd(candIdx),
      isSeriesMatch = isSeriesMatch,
      isOfflineSaved = isOfflineSaved
    )

  private def isBetterWeighted(
      candidate: WeightedTagEntry,
      currentBest: WeightedTagEntry
  ): Boolean =
    currentBest == null || WeightedTagComparator.compare(candidate, currentBest) < 0

  private def isNonMegaContentTag(lowerName: String, resolvedCount: Int): Boolean =
    if lowerName.isEmpty ||
      DiscoveryTagConstants.BoilerplateStopList.contains(lowerName) ||
      DiscoveryTagConstants.MegaGenericTags.contains(lowerName)
    then false
    else resolvedCount <= 0 || resolvedCount < DiscoveryTagConstants.MegaTagCountThreshold

  private def isTooGenericForBroadFallback(entry: WeightedTagEntry): Boolean =
    val low = entry.lowerName
    if low.isEmpty ||
      DiscoveryTagConstants.BoilerplateStopList.contains(low) ||
      DiscoveryTagConstants.MegaGenericTags.contains(low)
    then true
    else entry.resolvedCount >= 25_000

  private def selectCrossArtistTaggedTargets(
      bestParody: WeightedTagEntry,
      bestCharacter: WeightedTagEntry,
      sortedContentTags: Array[WeightedTagEntry]
  ): IArray[CrossArtistTarget] =
    val out = new ArrayList[CrossArtistTarget](2)
    val seenKeys = new HashSet[String]()

    def tryAdd(entry: WeightedTagEntry): Unit =
      if out.size() < 2 && !entry.lowerName.isEmpty then
        val key = entry.tagTypeId.toString + ":" + entry.lowerName
        if seenKeys.add(key) then
          out.addUnit(
            new CrossArtistTarget(
              sourceTagIndex = entry.sourceIndex,
              tagId = entry.tagId,
              tagTypeId = entry.tagTypeId,
              tagName = entry.rawName,
              tagRawCount = entry.rawCount
            )
          )

    if bestCharacter != null && (bestCharacter.resolvedCount <= 0 || bestCharacter.resolvedCount >= 5) then
      tryAdd(bestCharacter)
    if bestParody != null && out.size() < 2 then tryAdd(bestParody)

    val sweetSpotMax = if bestParody == null && bestCharacter == null then 18_000 else 22_000
    var i = 0
    while i < sortedContentTags.length && out.size() < 2 do
      val wt = sortedContentTags(i)
      val low = wt.lowerName
      if !DiscoveryTagConstants.BoilerplateStopList.contains(low) &&
        !DiscoveryTagConstants.MegaGenericTags.contains(low)
      then
        val c = wt.resolvedCount
        if c <= 0 || (c >= 25 && c <= sweetSpotMax) then tryAdd(wt)
      i += 1

    var j = 0
    while j < sortedContentTags.length && out.size() < 2 do
      val wt = sortedContentTags(j)
      val low = wt.lowerName
      if !DiscoveryTagConstants.BoilerplateStopList.contains(low) &&
        !DiscoveryTagConstants.MegaGenericTags.contains(low)
      then
        val c = wt.resolvedCount
        if c <= 0 || c < DiscoveryTagConstants.MegaTagCountThreshold then tryAdd(wt)
      j += 1

    if out.isEmpty() then EmptyCrossArtistTargets
    else IArray.unsafeFromArray(out.toArray(new Array[CrossArtistTarget](out.size())))

  private def appendQueryClause(sb: java.lang.StringBuilder, clause: String): Unit =
    if sb.length() > 0 then sb.putChar(' ')
    sb.put(clause)

  private def finishQuery(
      sb: java.lang.StringBuilder,
      lang: GalleryLanguage,
      avoidedClauses: IArray[String]
  ): String =
    val lt = languageQueryTagOrNull(lang)
    if lt != null then appendQueryClause(sb, lt)
    var j = 0
    while j < avoidedClauses.length do
      appendQueryClause(sb, avoidedClauses(j))
      j += 1
    sb.toString

  private def assembleQuery1(c1: String, lang: GalleryLanguage, avoided: IArray[String]): String =
    val sb = new java.lang.StringBuilder(64)
    sb.put(c1)
    finishQuery(sb, lang, avoided)

  private def assembleQuery2(c1: String, c2: String, lang: GalleryLanguage, avoided: IArray[String]): String =
    val sb = new java.lang.StringBuilder(80)
    sb.put(c1)
    sb.putChar(' ')
    sb.put(c2)
    finishQuery(sb, lang, avoided)

  private def assembleQuery3(
      c1: String,
      c2: String,
      c3: String,
      lang: GalleryLanguage,
      avoided: IArray[String]
  ): String =
    val sb = new java.lang.StringBuilder(96)
    sb.put(c1)
    sb.putChar(' ')
    sb.put(c2)
    sb.putChar(' ')
    sb.put(c3)
    finishQuery(sb, lang, avoided)

  private def addTierIfNew(
      tiers: ArrayList[QueryTier],
      seenQueries: HashSet[String],
      tierNumber: Int,
      label: String,
      query: String,
      maxPages: Int,
      sort: PlannerSortOrder = PlannerSortOrder.PopularAllTime,
      isSeriesTier: Boolean = false,
      isUnnumberedSeriesProbe: Boolean = false
  ): Unit =
    val trimmed = CharScan.trim(query)
    if !trimmed.isEmpty then
      val dedupKey = sort.prefValue + "|" + trimmed
      if seenQueries.add(dedupKey) then
        tiers.addUnit(
          new QueryTier(
            tierNumber = tierNumber,
            label = label,
            query = trimmed,
            maxPages = maxPages,
            sort = sort,
            isSeriesTier = isSeriesTier,
            isUnnumberedSeriesProbe = isUnnumberedSeriesProbe
          )
        )

  private inline def acceptedClause(e: WeightedTagEntry): String =
    formatQueryTag(e.tagTypeId, e.rawName, avoided = false)

  private def addSingleTier(
      tiers: ArrayList[QueryTier],
      seenQueries: HashSet[String],
      entry: WeightedTagEntry,
      tierNumber: Int,
      label: String,
      lang: GalleryLanguage,
      avoided: IArray[String],
      maxPages: Int
  ): Unit =
    if entry != null then
      val q = assembleQuery1(acceptedClause(entry), lang, avoided)
      addTierIfNew(tiers, seenQueries, tierNumber, label, q, maxPages)

  private def addPairTier(
      tiers: ArrayList[QueryTier],
      seenQueries: HashSet[String],
      a: WeightedTagEntry,
      b: WeightedTagEntry,
      tierNumber: Int,
      label: String,
      lang: GalleryLanguage,
      avoided: IArray[String],
      maxPages: Int
  ): Unit =
    if a != null && b != null then
      val q = assembleQuery2(acceptedClause(a), acceptedClause(b), lang, avoided)
      addTierIfNew(tiers, seenQueries, tierNumber, label, q, maxPages)

  private def addSeriesTierZero(
      tiers: ArrayList[QueryTier],
      seenQueries: HashSet[String],
      anchorTitleJapanese: String,
      anchorTitlePretty: String,
      anchorTitleEnglish: String,
      hasMultiWorkTag: Boolean,
      bestArtist: WeightedTagEntry,
      bestGroup: WeightedTagEntry,
      avoidedClauses: IArray[String]
  ): Unit =
    val stems = SeriesStemEngine.extractPreferredSeriesQueryStems(
      titleJapanese = anchorTitleJapanese,
      titlePretty = anchorTitlePretty,
      titleEnglish = anchorTitleEnglish
    )
    val seriesStems = new LinkedHashSet[String]()
    if stems.jp != null && !CharScan.isBlank(stems.jp.queryStem) then seriesStems.addUnit(stems.jp.queryStem)
    if stems.en != null && !CharScan.isBlank(stems.en.queryStem) then seriesStems.addUnit(stems.en.queryStem)

    val primaryCreatorClause =
      if bestArtist != null then acceptedClause(bestArtist)
      else if bestGroup != null then acceptedClause(bestGroup)
      else null
    val anchorPartNum = SeriesStemEngine.extractBestPartNumber(
      titleJapanese = anchorTitleJapanese,
      titlePretty = anchorTitlePretty,
      titleEnglish = anchorTitleEnglish
    )
    if anchorPartNum.isEmpty && !hasMultiWorkTag && primaryCreatorClause == null then return

    val isUnnumberedProbe = anchorPartNum.isEmpty && !hasMultiWorkTag
    val iter = seriesStems.iterator()
    while iter.hasNext() do
      val safeQuoted = "\"" + CharScan.trim(iter.next().replace('"', ' ')) + "\""
      val q =
        if primaryCreatorClause != null then
          assembleQuery2(safeQuoted, primaryCreatorClause, GalleryLanguage.All, avoidedClauses)
        else
          assembleQuery1(safeQuoted, GalleryLanguage.All, avoidedClauses)
      addTierIfNew(
        tiers = tiers,
        seenQueries = seenQueries,
        tierNumber = 0,
        label = "Series parts",
        query = q,
        maxPages = 1,
        sort = PlannerSortOrder.RecentAllTime,
        isSeriesTier = true,
        isUnnumberedSeriesProbe = isUnnumberedProbe
      )

  private def newWeightBuckets(): Array[HashMap[String, java.lang.Double]] =
    val arr = new Array[HashMap[String, java.lang.Double]](TagTypeBucketCount)
    var i = 0
    while i < TagTypeBucketCount do
      arr(i) = new HashMap[String, java.lang.Double]()
      i += 1
    arr

  private def newAvoidedBuckets(): Array[HashSet[String]] =
    val arr = new Array[HashSet[String]](TagTypeBucketCount)
    var i = 0
    while i < TagTypeBucketCount do
      arr(i) = new HashSet[String]()
      i += 1
    arr

  private def recordTagWeight(
      weightMap: LinkedHashMap[String, java.lang.Double],
      weightBuckets: Array[HashMap[String, java.lang.Double]],
      typeId: Int,
      lowerName: String,
      weight: Double
  ): Unit =
    val key = tagTypeSingle(typeId) + ":" + lowerName
    val prev = weightMap.get(key)
    if prev == null || weight > prev.doubleValue() then
      val boxed = java.lang.Double.valueOf(weight)
      weightMap.putUnit(key, boxed)
      weightBuckets(typeId).putUnit(lowerName, boxed)

  private def recordWeightedTag(
      weightMap: LinkedHashMap[String, java.lang.Double],
      weightBuckets: Array[HashMap[String, java.lang.Double]],
      anchorSet: HashSet[String],
      sourceIdx: Int,
      tagId: Int,
      typeId: Int,
      rawName: String,
      lowerName: String,
      rawCount: Int,
      resolvedCount: Int,
      currentBest: WeightedTagEntry
  ): WeightedTagEntry =
    val w = computeTagWeightNormalized(typeId, lowerName, resolvedCount)
    if w <= 0.0 then currentBest
    else
      recordTagWeight(weightMap, weightBuckets, typeId, lowerName, w)
      anchorSet.addUnit(lowerName)
      val entry = new WeightedTagEntry(sourceIdx, tagId, typeId, rawName, lowerName, rawCount, resolvedCount, w)
      if isBetterWeighted(entry, currentBest) then entry else currentBest

  private def iarrayToStringSet(arr: IArray[String]): HashSet[String] =
    val out = new HashSet[String](Math.max(arr.length * 2, 4))
    var i = 0
    while i < arr.length do
      val s = arr(i)
      if s != null then out.addUnit(s)
      i += 1
    out

  def buildPlan(
      sourceGalleryId: GalleryId,
      sourceTagIds: IArray[Int],
      sourceTagTypeIds: IArray[Byte],
      sourceTagNames: IArray[String],
      sourceTagRawCounts: IArray[Int],
      sourceTagResolvedCounts: IArray[Int],
      sourceLanguage: GalleryLanguage,
      userOnlyLanguage: GalleryLanguage,
      avoidedTagTypeIds: IArray[Byte],
      avoidedTagNames: IArray[String],
      anchorTitleJapanese: String,
      anchorTitlePretty: String,
      anchorTitleEnglish: String,
      includeSeriesTierZero: Boolean
  ): RelatedPlan =
    val tagCount = sourceTagNames.length
    var bestParody: WeightedTagEntry = null
    var bestCharacter: WeightedTagEntry = null
    var bestArtist: WeightedTagEntry = null
    var bestGroup: WeightedTagEntry = null
    var hasOriginalParody = false
    var hasMultiWorkTag = false

    val anchorArtists = new HashSet[String]()
    val anchorGroups = new HashSet[String]()
    val anchorCreatorKeys = new HashSet[String]()
    val anchorParodies = new HashSet[String]()
    val anchorCharacters = new HashSet[String]()
    val anchorNonMegaTagKeys = new HashSet[String]()
    val contentTagsBuf = new ArrayList[WeightedTagEntry](16)
    val weightMap = new LinkedHashMap[String, java.lang.Double]()
    val weightBuckets = newWeightBuckets()

    var ti = 0
    while ti < tagCount do
      val typeId = sourceTagTypeIds(ti).toInt
      val rawName = CharScan.nonNull(sourceTagNames(ti))
      val lowerName = normalizeTagName(rawName)
      if !lowerName.isEmpty then
        val rawCount = sourceTagRawCounts(ti)
        val resolvedCount = if rawCount > 0 then rawCount else sourceTagResolvedCounts(ti)
        val tagId = sourceTagIds(ti)
        (typeId: @switch) match
          case DiscoveryTagConstants.TagTypeArtist =>
            anchorArtists.addUnit(lowerName)
            val cKey = canonicalCreatorKey(lowerName)
            if !cKey.isEmpty then anchorCreatorKeys.addUnit(cKey)
            val w = computeCreatorSalience(typeId, lowerName, resolvedCount)
            if w > 0.0 then
              val entry = new WeightedTagEntry(ti, tagId, typeId, rawName, lowerName, rawCount, resolvedCount, w)
              if isBetterWeighted(entry, bestArtist) then bestArtist = entry

          case DiscoveryTagConstants.TagTypeGroup =>
            anchorGroups.addUnit(lowerName)
            val cKey = canonicalCreatorKey(lowerName)
            if !cKey.isEmpty then anchorCreatorKeys.addUnit(cKey)
            val w = computeCreatorSalience(typeId, lowerName, resolvedCount)
            if w > 0.0 then
              val entry = new WeightedTagEntry(ti, tagId, typeId, rawName, lowerName, rawCount, resolvedCount, w)
              if isBetterWeighted(entry, bestGroup) then bestGroup = entry

          case DiscoveryTagConstants.TagTypeParody =>
            if lowerName == "original" then hasOriginalParody = true
            else
              bestParody = recordWeightedTag(
                weightMap, weightBuckets, anchorParodies, ti, tagId, typeId, rawName, lowerName, rawCount, resolvedCount, bestParody
              )

          case DiscoveryTagConstants.TagTypeCharacter =>
            bestCharacter = recordWeightedTag(
              weightMap, weightBuckets, anchorCharacters, ti, tagId, typeId, rawName, lowerName, rawCount, resolvedCount, bestCharacter
            )

          case DiscoveryTagConstants.TagTypeTag =>
            if lowerName == "multi-work series" || lowerName == "story arc" then hasMultiWorkTag = true
            val w = computeTagWeightNormalized(typeId, lowerName, resolvedCount)
            if w > 0.0 then
              recordTagWeight(weightMap, weightBuckets, typeId, lowerName, w)
              contentTagsBuf.addUnit(new WeightedTagEntry(ti, tagId, typeId, rawName, lowerName, rawCount, resolvedCount, w))
              if isNonMegaContentTag(lowerName, resolvedCount) then anchorNonMegaTagKeys.addUnit(lowerName)

          case _ => ()
      ti += 1

    val contentTagsArr = contentTagsBuf.toArray(new Array[WeightedTagEntry](contentTagsBuf.size()))
    if contentTagsArr.length > 1 then Arrays.sort(contentTagsArr, WeightedTagComparator)
    val crossArtistTargets = selectCrossArtistTaggedTargets(bestParody, bestCharacter, contentTagsArr)

    val weightCount = weightMap.size()
    val weightKeysArr = new Array[String](weightCount)
    val weightValsArr = new Array[Double](weightCount)
    var anchorNormSq = 0.0
    var wi = 0
    val wIter = weightMap.entrySet().iterator()
    while wIter.hasNext() do
      val e = wIter.next()
      val w = e.getValue().doubleValue()
      weightKeysArr(wi) = e.getKey()
      weightValsArr(wi) = w
      anchorNormSq += w * w
      wi += 1
    val anchorNorm = if anchorNormSq > 0.0 then Math.sqrt(anchorNormSq) else 0.0

    val effectiveUserLang = normalizeLanguage(userOnlyLanguage)
    val effectiveSourceLang = normalizeLanguage(sourceLanguage)
    val preferredLang =
      if effectiveUserLang != GalleryLanguage.All then effectiveUserLang else effectiveSourceLang
    val strictUserLang = effectiveUserLang != GalleryLanguage.All

    val avoidedKeysSet = new LinkedHashSet[String]()
    val avoidedBuckets = newAvoidedBuckets()
    val avoidedClausesBuf = new ArrayList[String](MaxAvoidedQueryTags)
    var ai = 0
    while ai < avoidedTagNames.length do
      val rawName = CharScan.nonNull(avoidedTagNames(ai))
      val lower = normalizeTagName(rawName)
      if !lower.isEmpty then
        val typeId = avoidedTagTypeIds(ai).toInt
        val safeType = if typeId >= 0 && typeId < TagTypeBucketCount then typeId else 0
        avoidedKeysSet.addUnit(tagTypeSingle(safeType) + ":" + lower)
        avoidedBuckets(safeType).addUnit(lower)
        if avoidedClausesBuf.size() < MaxAvoidedQueryTags then
          avoidedClausesBuf.addUnit(formatQueryTag(safeType, rawName, avoided = true))
      ai += 1
    val avoidedClauses =
      if avoidedClausesBuf.isEmpty() then SoaGuards.EmptyIStrings
      else IArray.unsafeFromArray(avoidedClausesBuf.toArray(new Array[String](avoidedClausesBuf.size())))

    val excludeCreatorClause =
      if bestArtist != null then formatQueryTag(bestArtist.tagTypeId, bestArtist.rawName, avoided = true)
      else if bestGroup != null then formatQueryTag(bestGroup.tagTypeId, bestGroup.rawName, avoided = true)
      else null
    val crossArtistAvoided: IArray[String] =
      if excludeCreatorClause == null then avoidedClauses
      else
        val arr = new Array[String](avoidedClauses.length + 1)
        arr(0) = excludeCreatorClause
        var k = 0
        while k < avoidedClauses.length do
          arr(k + 1) = avoidedClauses(k)
          k += 1
        IArray.unsafeFromArray(arr)

    val tiers = new ArrayList[QueryTier](16)
    val seenQueries = new HashSet[String]()
    if includeSeriesTierZero then
      addSeriesTierZero(
        tiers,
        seenQueries,
        anchorTitleJapanese,
        anchorTitlePretty,
        anchorTitleEnglish,
        hasMultiWorkTag,
        bestArtist,
        bestGroup,
        avoidedClauses
      )

    val topTag1 = if contentTagsArr.length > 0 then contentTagsArr(0) else null
    val topTag2 = if contentTagsArr.length > 1 then contentTagsArr(1) else null
    val topTag3 = if contentTagsArr.length > 2 then contentTagsArr(2) else null
    val isOriginalWork = bestParody == null && hasOriginalParody
    val originalClause = "parody:\"original\""

    addPairTier(tiers, seenQueries, bestCharacter, topTag1, 1, "Character & theme", preferredLang, crossArtistAvoided, 2)
    addPairTier(tiers, seenQueries, bestParody, topTag1, 1, "Parody & theme", preferredLang, crossArtistAvoided, 2)
    addPairTier(tiers, seenQueries, bestParody, topTag2, 2, "Parody & secondary theme", preferredLang, crossArtistAvoided, 2)
    if isOriginalWork && topTag1 != null && topTag2 != null then
      val q = assembleQuery3(originalClause, acceptedClause(topTag1), acceptedClause(topTag2), preferredLang, crossArtistAvoided)
      addTierIfNew(tiers, seenQueries, 1, "Original shared themes", q, 2)
    addPairTier(tiers, seenQueries, topTag1, topTag2, 2, "Shared themes", preferredLang, crossArtistAvoided, 3)
    addPairTier(tiers, seenQueries, topTag1, topTag3, 2, "Shared themes", preferredLang, crossArtistAvoided, 2)
    addPairTier(tiers, seenQueries, topTag2, topTag3, 2, "Shared themes", preferredLang, crossArtistAvoided, 2)
    addSingleTier(tiers, seenQueries, bestCharacter, 3, "Same character", preferredLang, crossArtistAvoided, 2)
    addSingleTier(tiers, seenQueries, bestParody, 3, "Same parody", preferredLang, crossArtistAvoided, 2)

    if topTag1 != null && !isTooGenericForBroadFallback(topTag1) then
      val q =
        if isOriginalWork then assembleQuery2(originalClause, acceptedClause(topTag1), preferredLang, crossArtistAvoided)
        else assembleQuery1(acceptedClause(topTag1), preferredLang, crossArtistAvoided)
      addTierIfNew(tiers, seenQueries, 3, "Distinctive theme", q, 2)

    if topTag2 != null && !isTooGenericForBroadFallback(topTag2) then
      addSingleTier(tiers, seenQueries, topTag2, 4, "Broad theme", preferredLang, crossArtistAvoided, 2)

    if !strictUserLang && preferredLang != GalleryLanguage.All then
      if bestParody != null then
        addSingleTier(tiers, seenQueries, bestParody, 4, "All languages parody", GalleryLanguage.All, crossArtistAvoided, 2)
      else if topTag1 != null && !isTooGenericForBroadFallback(topTag1) then
        addSingleTier(tiers, seenQueries, topTag1, 4, "All languages theme", GalleryLanguage.All, crossArtistAvoided, 2)

    addPairTier(tiers, seenQueries, bestArtist, topTag1, 4, "Same artist & theme", preferredLang, avoidedClauses, 1)

    val tiersI =
      if tiers.isEmpty() then EmptyQueryTiers
      else IArray.unsafeFromArray(tiers.toArray(new Array[QueryTier](tiers.size())))
    val avoidedKeysI =
      if avoidedKeysSet.isEmpty() then SoaGuards.EmptyIStrings
      else IArray.unsafeFromArray(avoidedKeysSet.toArray(new Array[String](avoidedKeysSet.size())))

    new RelatedPlan(
      sourceGalleryId = sourceGalleryId,
      preferredLanguage = preferredLang,
      tiers = tiersI,
      tagWeightKeys = IArray.unsafeFromArray(weightKeysArr),
      tagWeightValues = IArray.unsafeFromArray(weightValsArr),
      avoidedTagKeys = avoidedKeysI,
      anchorNorm = anchorNorm,
      anchorArtists = anchorArtists,
      anchorGroups = anchorGroups,
      anchorCreatorKeys = anchorCreatorKeys,
      anchorParodies = anchorParodies,
      anchorCharacters = anchorCharacters,
      anchorNonMegaTagKeys = anchorNonMegaTagKeys,
      crossArtistTargets = crossArtistTargets,
      weightsByType = IArray.unsafeFromArray(weightBuckets),
      avoidedByType = IArray.unsafeFromArray(avoidedBuckets)
    )

  def buildPlanFromBatch(
      batch: GalleryBatch,
      anchorIdx: Int,
      userOnlyLanguage: GalleryLanguage,
      avoidedTagTypeIds: IArray[Byte],
      avoidedTagNames: IArray[String],
      includeSeriesTierZero: Boolean
  ): RelatedPlan =
    val tStart = batch.tagStart(anchorIdx)
    val tEnd = batch.tagEnd(anchorIdx)
    val n = tEnd - tStart
    val ids = new Array[Int](n)
    val types = new Array[Byte](n)
    val names = new Array[String](n)
    val counts = new Array[Int](n)
    var i = 0
    while i < n do
      val p = tStart + i
      ids(i) = batch.tagIds(p)
      types(i) = batch.tagTypeIds(p)
      names(i) = batch.tagNames(p)
      counts(i) = batch.tagResolvedCounts(p)
      i += 1
    val countsI = IArray.unsafeFromArray(counts)
    buildPlan(
      sourceGalleryId = batch.galleryIdAt(anchorIdx),
      sourceTagIds = IArray.unsafeFromArray(ids),
      sourceTagTypeIds = IArray.unsafeFromArray(types),
      sourceTagNames = IArray.unsafeFromArray(names),
      sourceTagRawCounts = countsI,
      sourceTagResolvedCounts = countsI,
      sourceLanguage = batch.languageAt(anchorIdx),
      userOnlyLanguage = userOnlyLanguage,
      avoidedTagTypeIds = avoidedTagTypeIds,
      avoidedTagNames = avoidedTagNames,
      anchorTitleJapanese = batch.titleJp(anchorIdx),
      anchorTitlePretty = batch.titlePretty(anchorIdx),
      anchorTitleEnglish = batch.titleEn(anchorIdx),
      includeSeriesTierZero = includeSeriesTierZero
    )

  /*
   * Constructs a pre-indexed RelatedPlan from caller-supplied weight maps and
   * anchor metadata (used when Kotlin callers instantiate Plan directly).
   */
  def buildManualPlan(
      sourceGalleryId: GalleryId,
      preferredLanguage: GalleryLanguage,
      tagWeightKeys: IArray[String],
      tagWeightValues: IArray[Double],
      avoidedTagKeys: IArray[String],
      anchorNorm: Double,
      anchorArtists: IArray[String],
      anchorGroups: IArray[String],
      anchorCreatorKeys: IArray[String],
      anchorParodies: IArray[String],
      anchorCharacters: IArray[String],
      anchorNonMegaTagKeys: IArray[String]
  ): RelatedPlan =
    val weightBuckets = newWeightBuckets()
    var wi = 0
    while wi < tagWeightKeys.length do
      val key = CharScan.nonNull(tagWeightKeys(wi))
      val colon = key.indexOf(':')
      if colon > 0 then
        val typeId = tagTypeFromSingleName(key.substring(0, colon))
        weightBuckets(typeId).putUnit(key.substring(colon + 1), java.lang.Double.valueOf(tagWeightValues(wi)))
      wi += 1

    val avoidedBuckets = newAvoidedBuckets()
    var ai = 0
    while ai < avoidedTagKeys.length do
      val key = CharScan.nonNull(avoidedTagKeys(ai))
      val colon = key.indexOf(':')
      if colon >= 0 then
        val typeId = tagTypeFromSingleName(key.substring(0, colon))
        avoidedBuckets(typeId).addUnit(key.substring(colon + 1))
      ai += 1

    new RelatedPlan(
      sourceGalleryId = sourceGalleryId,
      preferredLanguage = normalizeLanguage(preferredLanguage),
      tiers = EmptyQueryTiers,
      tagWeightKeys = tagWeightKeys,
      tagWeightValues = tagWeightValues,
      avoidedTagKeys = avoidedTagKeys,
      anchorNorm = anchorNorm,
      anchorArtists = iarrayToStringSet(anchorArtists),
      anchorGroups = iarrayToStringSet(anchorGroups),
      anchorCreatorKeys = iarrayToStringSet(anchorCreatorKeys),
      anchorParodies = iarrayToStringSet(anchorParodies),
      anchorCharacters = iarrayToStringSet(anchorCharacters),
      anchorNonMegaTagKeys = iarrayToStringSet(anchorNonMegaTagKeys),
      crossArtistTargets = EmptyCrossArtistTargets,
      weightsByType = IArray.unsafeFromArray(weightBuckets),
      avoidedByType = IArray.unsafeFromArray(avoidedBuckets)
    )

  def hasAvoidedTag(
      plan: RelatedPlan,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      start: Int,
      end: Int
  ): Boolean =
    if start >= end || !plan.hasAvoidedRules then return false
    var i = start
    while i < end do
      val tid = tagTypeIds(i).toInt
      if tid >= 0 && tid < TagTypeBucketCount then
        val bucket = plan.avoidedByType(tid)
        if !bucket.isEmpty() && bucket.contains(normalizeTagName(tagNames(i))) then return true
      i += 1
    false

  def hasAvoidedTagAt(plan: RelatedPlan, batch: GalleryBatch, idx: Int): Boolean =
    hasAvoidedTag(plan, batch.tagTypeIds, batch.tagNames, batch.tagStart(idx), batch.tagEnd(idx))

  private def scanCandidateTags(
      plan: RelatedPlan,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagResolvedCounts: IArray[Int],
      start: Int,
      end: Int,
      rejectAvoided: Boolean
  ): CandidateScanStats =
    var dot = 0.0
    var candNormSq = 0.0
    var sameArtist = false
    var sameGroup = false
    var sameParody = false
    var sameCharacter = false
    var nonMegaSharedTags = 0
    var bestSharedNonMegaCount = Int.MaxValue
    val checkAvoided = rejectAvoided && plan.hasAvoidedRules
    val hasWeights = plan.hasWeights

    var i = start
    while i < end do
      val tid = tagTypeIds(i).toInt
      val normName = normalizeTagName(tagNames(i))
      if checkAvoided && tid >= 0 && tid < TagTypeBucketCount then
        val avBucket = plan.avoidedByType(tid)
        if !avBucket.isEmpty() && avBucket.contains(normName) then return RejectedScanStats

      (tid: @switch) match
        case DiscoveryTagConstants.TagTypeArtist =>
          if !sameArtist && (
              plan.anchorArtists.contains(normName) ||
                plan.anchorCreatorKeys.contains(canonicalCreatorKey(normName))
            )
          then sameArtist = true

        case DiscoveryTagConstants.TagTypeGroup =>
          if !sameGroup && (
              plan.anchorGroups.contains(normName) ||
                plan.anchorCreatorKeys.contains(canonicalCreatorKey(normName))
            )
          then sameGroup = true

        case DiscoveryTagConstants.TagTypeParody |
            DiscoveryTagConstants.TagTypeCharacter |
            DiscoveryTagConstants.TagTypeTag =>
          val resolvedCount = tagResolvedCounts(i)
          val anchorBoxed = if hasWeights then plan.weightsByType(tid).get(normName) else null
          val anchorW = if anchorBoxed != null then anchorBoxed.doubleValue() else -1.0
          val candW =
            if anchorW >= 0.0 then anchorW
            else computeTagWeightNormalized(tid, normName, resolvedCount)
          if candW > 0.0 then candNormSq += candW * candW
          if anchorW > 0.0 then dot += anchorW * anchorW

          if tid == DiscoveryTagConstants.TagTypeParody then
            if !sameParody && plan.anchorParodies.contains(normName) then sameParody = true
          else if tid == DiscoveryTagConstants.TagTypeCharacter then
            if !sameCharacter && plan.anchorCharacters.contains(normName) then sameCharacter = true
          else if plan.anchorNonMegaTagKeys.contains(normName) then
            nonMegaSharedTags += 1
            if resolvedCount >= 1 && resolvedCount < bestSharedNonMegaCount then
              bestSharedNonMegaCount = resolvedCount

        case _ => ()
      i += 1

    new CandidateScanStats(
      rejectedAvoided = false,
      dot = dot,
      candNormSq = candNormSq,
      sameArtist = sameArtist,
      sameGroup = sameGroup,
      sameParody = sameParody,
      sameCharacter = sameCharacter,
      nonMegaSharedTags = nonMegaSharedTags,
      bestSharedNonMegaCount = bestSharedNonMegaCount
    )

  private def resolveSameCreatorTier(
      stats: CandidateScanStats,
      cosine: Double,
      hasParodyOrChar: Boolean,
      specificCount: Int
  ): CandidateMatchTier =
    if !stats.sameArtist && !stats.sameGroup then null
    else if !hasParodyOrChar && specificCount == 0 then CandidateMatchTier.SameCreatorNoMetadata
    else if stats.sameParody || stats.sameCharacter then CandidateMatchTier.SameCreatorParodyOrCharacter
    else if specificCount >= 3 then
      if stats.nonMegaSharedTags >= 2 || (stats.nonMegaSharedTags >= 1 && cosine >= 0.16) then
        CandidateMatchTier.SameCreatorThematic
      else null
    else if stats.nonMegaSharedTags >= 1 && cosine >= 0.10 then
      CandidateMatchTier.SameCreatorThematic
    else null

  private def resolveMatchTier(
      plan: RelatedPlan,
      stats: CandidateScanStats,
      cosine: Double,
      isSeriesMatch: Boolean,
      isBehavioralSeed: Boolean
  ): CandidateMatchTier =
    if isSeriesMatch then return CandidateMatchTier.SeriesSibling
    val specificCount = plan.anchorNonMegaTagKeys.size()
    val hasParodyOrChar = !plan.anchorParodies.isEmpty() || !plan.anchorCharacters.isEmpty()

    val sameCreatorTier = resolveSameCreatorTier(stats, cosine, hasParodyOrChar, specificCount)
    if sameCreatorTier != null then return sameCreatorTier

    if (stats.sameParody || stats.sameCharacter) && cosine >= 0.16 then
      CandidateMatchTier.CrossCreatorParodyOrCharacter
    else if isBehavioralSeed && (
        (stats.nonMegaSharedTags >= 1 && cosine >= 0.12) ||
          stats.sameParody ||
          stats.sameCharacter ||
          (!hasParodyOrChar && specificCount == 0 && cosine >= 0.30)
      )
    then CandidateMatchTier.CrossCreatorBehavioralSeed
    else if specificCount >= 4 && stats.nonMegaSharedTags >= 2 && cosine >= 0.22 then
      CandidateMatchTier.CrossCreatorSpecificTags
    else if specificCount >= 4 &&
      stats.bestSharedNonMegaCount >= 1 &&
      stats.bestSharedNonMegaCount <= 8_000 &&
      cosine >= 0.26
    then CandidateMatchTier.CrossCreatorRareTag
    else if specificCount >= 1 && specificCount <= 3 && stats.nonMegaSharedTags >= 1 && cosine >= 0.20 then
      CandidateMatchTier.CrossCreatorSpecificTags
    else if !hasParodyOrChar && specificCount == 0 && cosine >= 0.38 then
      CandidateMatchTier.CrossCreatorGenericCosine
    else null

  def evaluateCandidate(
      plan: RelatedPlan,
      candidateLanguage: GalleryLanguage,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagResolvedCounts: IArray[Int],
      start: Int,
      end: Int,
      rejectAvoided: Boolean,
      isSeriesMatch: Boolean,
      isBehavioralSeed: Boolean
  ): RelevanceDecision =
    val stats = scanCandidateTags(
      plan = plan,
      tagTypeIds = tagTypeIds,
      tagNames = tagNames,
      tagResolvedCounts = tagResolvedCounts,
      start = start,
      end = end,
      rejectAvoided = rejectAvoided
    )
    if stats.rejectedAvoided then return RelevanceDecision.RejectedAvoided

    val cosine =
      if plan.anchorNorm > 1e-6 && stats.candNormSq > 1e-6 && stats.dot > 0.0 then
        SoaGuards.clampDouble(stats.dot / (plan.anchorNorm * Math.sqrt(stats.candNormSq)), 0.0, 1.0)
      else 0.0

    var score = cosine
    if stats.sameCharacter then score += SameCharacterBonus
    if stats.sameParody then score += SameParodyBonus
    if stats.sameArtist then
      score += (
        if cosine > 0.02 || stats.sameParody || stats.sameCharacter then SameArtistThematicBonus
        else SameArtistWeakBonus
      )
    else if stats.sameGroup then
      score += (
        if cosine > 0.02 || stats.sameParody || stats.sameCharacter then SameGroupThematicBonus
        else SameGroupWeakBonus
      )
    if isBehavioralSeed then score += BehavioralSeedBonus
    if plan.preferredLanguage != GalleryLanguage.All && candidateLanguage == plan.preferredLanguage then
      score += LanguageMatchBonus

    val tier = resolveMatchTier(plan, stats, cosine, isSeriesMatch, isBehavioralSeed)
    if tier != null then RelevanceDecision.Accepted(tier, score, cosine)
    else RelevanceDecision.BelowRelevanceThreshold(score, cosine)

  def evaluateCandidateAt(
      plan: RelatedPlan,
      batch: GalleryBatch,
      idx: Int,
      rejectAvoided: Boolean,
      isSeriesMatch: Boolean,
      isBehavioralSeed: Boolean
  ): RelevanceDecision =
    evaluateCandidate(
      plan = plan,
      candidateLanguage = batch.languageAt(idx),
      tagTypeIds = batch.tagTypeIds,
      tagNames = batch.tagNames,
      tagResolvedCounts = batch.tagResolvedCounts,
      start = batch.tagStart(idx),
      end = batch.tagEnd(idx),
      rejectAvoided = rejectAvoided,
      isSeriesMatch = isSeriesMatch,
      isBehavioralSeed = isBehavioralSeed
    )

  def passesRelevanceGate(
      plan: RelatedPlan,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagResolvedCounts: IArray[Int],
      start: Int,
      end: Int,
      isSeriesMatch: Boolean,
      isBehavioralSeed: Boolean
  ): Boolean =
    if isSeriesMatch then true
    else
      evaluateCandidate(
        plan = plan,
        candidateLanguage = GalleryLanguage.Unknown,
        tagTypeIds = tagTypeIds,
        tagNames = tagNames,
        tagResolvedCounts = tagResolvedCounts,
        start = start,
        end = end,
        rejectAvoided = false,
        isSeriesMatch = false,
        isBehavioralSeed = isBehavioralSeed
      ) match
        case RelevanceDecision.Accepted(_, _, _)             => true
        case RelevanceDecision.BelowRelevanceThreshold(_, _) => false
        case RelevanceDecision.RejectedAvoided               => false

  def passesRelevanceGateAt(
      plan: RelatedPlan,
      batch: GalleryBatch,
      idx: Int,
      isSeriesMatch: Boolean,
      isBehavioralSeed: Boolean
  ): Boolean =
    if isSeriesMatch then true
    else
      passesRelevanceGate(
        plan = plan,
        tagTypeIds = batch.tagTypeIds,
        tagNames = batch.tagNames,
        tagResolvedCounts = batch.tagResolvedCounts,
        start = batch.tagStart(idx),
        end = batch.tagEnd(idx),
        isSeriesMatch = false,
        isBehavioralSeed = isBehavioralSeed
      )

  def scoreCandidate(
      plan: RelatedPlan,
      candidateLanguage: GalleryLanguage,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagResolvedCounts: IArray[Int],
      start: Int,
      end: Int,
      isBehavioralSeed: Boolean
  ): Double =
    evaluateCandidate(
      plan = plan,
      candidateLanguage = candidateLanguage,
      tagTypeIds = tagTypeIds,
      tagNames = tagNames,
      tagResolvedCounts = tagResolvedCounts,
      start = start,
      end = end,
      rejectAvoided = false,
      isSeriesMatch = false,
      isBehavioralSeed = isBehavioralSeed
    ) match
      case RelevanceDecision.RejectedAvoided               => Double.NegativeInfinity
      case RelevanceDecision.Accepted(_, score, _)         => score
      case RelevanceDecision.BelowRelevanceThreshold(s, _) => s

  private def buildCandidateWeightVector(batch: GalleryBatch, idx: Int): TagWeightVector =
    val tStart = batch.tagStart(idx)
    val tEnd = batch.tagEnd(idx)
    if tStart >= tEnd then return EmptyWeightVector
    val vec = new HashMap[String, java.lang.Double]()
    var i = tStart
    while i < tEnd do
      val tid = batch.tagTypeIds(i).toInt
      val low = normalizeTagName(batch.tagNames(i))
      val w = computeTagWeightNormalized(tid, low, batch.tagResolvedCounts(i))
      if w > 0.0 then
        val key = tagTypeSingle(tid) + ":" + low
        val prev = vec.get(key)
        if prev == null || w > prev.doubleValue() then vec.putUnit(key, java.lang.Double.valueOf(w))
      i += 1
    var normSq = 0.0
    val iter = vec.values().iterator()
    while iter.hasNext() do
      val w = iter.next().doubleValue()
      normSq += w * w
    new TagWeightVector(vec, if normSq > 0.0 then Math.sqrt(normSq) else 0.0)

  private def getIntCount(map: HashMap[String, java.lang.Integer], key: String): Int =
    val boxed = map.get(key)
    if boxed != null then boxed.intValue() else 0

  private def incIntCount(map: HashMap[String, java.lang.Integer], key: String): Unit =
    map.putUnit(key, java.lang.Integer.valueOf(getIntCount(map, key) + 1))

  private def applyPreMmrCreatorCaps(
      sortedNodes: Array[MmrNode],
      targetLimit: Int
  ): Array[MmrNode] =
    val maxCap = Math.min(sortedNodes.length, targetLimit)
    val preCapped = new Array[MmrNode](maxCap)
    var preLen = 0
    var preAnchorCount = 0
    val preOtherCounts = new HashMap[String, java.lang.Integer]()
    var i = 0
    while i < sortedNodes.length && preLen < targetLimit do
      val node = sortedNodes(i)
      val allow =
        if node.isAnchorCreator then
          if preAnchorCount >= PreMmrMaxAnchorCreator then false
          else
            preAnchorCount += 1
            true
        else if node.creatorKey == null then true
        else
          val cur = getIntCount(preOtherCounts, node.creatorKey)
          if cur >= PreMmrMaxOtherCreator then false
          else
            preOtherCounts.putUnit(node.creatorKey, java.lang.Integer.valueOf(cur + 1))
            true
      if allow then
        preCapped(preLen) = node
        preLen += 1
      i += 1
    if preLen == maxCap then preCapped else Arrays.copyOf(preCapped, preLen)

  private def exceedsSlateCap(
      cand: MmrNode,
      slateAnchorPicks: Int,
      slateOtherPicks: HashMap[String, java.lang.Integer]
  ): Boolean =
    if cand.isAnchorCreator then slateAnchorPicks >= MaxAnchorCreatorPerSlate
    else if cand.creatorKey != null then getIntCount(slateOtherPicks, cand.creatorKey) >= MaxOtherCreatorPerSlate
    else false

  private def computeCandidateRedundancy(
      cand: MmrNode,
      selectedNodes: Array[MmrNode],
      selectedCount: Int,
      compareStart: Int,
      totalAnchorPicks: Int,
      totalCreatorPicks: HashMap[String, java.lang.Integer]
  )(using scorer: SymmetricScorer[TagWeightVector]): Double =
    if selectedCount == 0 then return 0.0
    var maxRed = 0.0
    if cand.vector.norm > 1e-6 then
      var sIdx = compareStart
      while sIdx < selectedCount do
        val sim = scorer.similarity(cand.vector, selectedNodes(sIdx).vector)
        if sim > maxRed then maxRed = sim
        sIdx += 1
    val prevSameCreator =
      if cand.isAnchorCreator then totalAnchorPicks
      else if cand.creatorKey != null then getIntCount(totalCreatorPicks, cand.creatorKey)
      else 0
    if prevSameCreator > 0 then
      Math.min(maxRed + CreatorSpacingPenalty * prevSameCreator.toDouble, 1.40)
    else maxRed

  private def selectNextMmrWinner(
      preCapped: Array[MmrNode],
      selectedNodes: Array[MmrNode],
      selectedCount: Int,
      slateAnchorPicks: Int,
      slateOtherPicks: HashMap[String, java.lang.Integer],
      totalAnchorPicks: Int,
      totalCreatorPicks: HashMap[String, java.lang.Integer],
      lambda: Double,
      diversity: Double
  )(using scorer: SymmetricScorer[TagWeightVector]): Int =
    val compareStart = Math.max(selectedCount - 24, 0)
    var bestIdx = -1
    var bestMmr = Double.NegativeInfinity
    var i = 0
    while i < preCapped.length do
      val cand = preCapped(i)
      if !cand.selected && !exceedsSlateCap(cand, slateAnchorPicks, slateOtherPicks) then
        val maxRed = computeCandidateRedundancy(
          cand,
          selectedNodes,
          selectedCount,
          compareStart,
          totalAnchorPicks,
          totalCreatorPicks
        )
        val mmr = lambda * cand.rel - diversity * maxRed
        if mmr > bestMmr then
          bestMmr = mmr
          bestIdx = i
      i += 1
    bestIdx

  /*
   * Slate-capped Maximal Marginal Relevance reranking over a subset of indices
   * in a GalleryBatch, returning primitive Array[Int] batch indices.
   */
  def rerankIndicesWithMmr(
      plan: RelatedPlan,
      batch: GalleryBatch,
      candidateIndices: IArray[Int],
      isSeriesAtBatchIdx: Int => Boolean,
      lambda: Double = OnlineMmrLambda,
      mmrWindow: Int = 96,
      isBehavioralSeedAtBatchIdx: Int => Boolean = _ => false
  )(using scorer: SymmetricScorer[TagWeightVector] = tagWeightCosineScorer): Array[Int] =
    val candCount = candidateIndices.length
    if candCount == 0 then return SoaGuards.EmptyInts

    val out = new Array[Int](candCount)
    val poolIndices = new Array[Int](candCount)
    var outLen = 0
    var poolLen = 0
    var ci = 0
    while ci < candCount do
      val bIdx = candidateIndices(ci)
      if isSeriesAtBatchIdx(bIdx) then
        out(outLen) = bIdx
        outLen += 1
      else
        poolIndices(poolLen) = bIdx
        poolLen += 1
      ci += 1

    if poolLen == 0 then return if outLen == candCount then out else Arrays.copyOf(out, outLen)

    val nodes = new Array[MmrNode](poolLen)
    var pi = 0
    while pi < poolLen do
      val bIdx = poolIndices(pi)
      val relRaw = evaluateCandidateAt(
        plan = plan,
        batch = batch,
        idx = bIdx,
        rejectAvoided = false,
        isSeriesMatch = false,
        isBehavioralSeed = isBehavioralSeedAtBatchIdx(bIdx)
      ) match
        case RelevanceDecision.RejectedAvoided               => 0.0
        case RelevanceDecision.Accepted(_, score, _)         => score
        case RelevanceDecision.BelowRelevanceThreshold(s, _) => s
      val rel = if relRaw < 0.0 then 0.0 else relRaw
      nodes(pi) = new MmrNode(
        batchIndex = bIdx,
        rel = rel,
        vector = buildCandidateWeightVector(batch, bIdx),
        creatorKey = primaryCreatorKeyAt(batch, bIdx),
        isAnchorCreator = isAnchorCreatorAt(plan, batch, bIdx)
      )
      pi += 1

    Arrays.sort(nodes, MmrNodeRelDescComparator)

    val preCapped = applyPreMmrCreatorCaps(nodes, Math.max(mmrWindow, 24))
    val selectedNodes = new Array[MmrNode](preCapped.length)
    var selectedCount = 0
    val totalCreatorPicks = new HashMap[String, java.lang.Integer]()
    var totalAnchorPicks = 0
    var slateAnchorPicks = 0
    val slateOtherPicks = new HashMap[String, java.lang.Integer]()
    val safeLambda =
      if java.lang.Double.isNaN(lambda) then OnlineMmrLambda
      else SoaGuards.clampDouble(lambda, 0.0, 1.0)
    val diversity = SoaGuards.clampDouble(1.0 - safeLambda, 0.0, 1.0)

    var step = 0
    var done = false
    while step < preCapped.length && !done do
      if step > 0 && step % SlateWindowSize == 0 then
        slateAnchorPicks = 0
        slateOtherPicks.clear()
      val bestIdx = selectNextMmrWinner(
        preCapped,
        selectedNodes,
        selectedCount,
        slateAnchorPicks,
        slateOtherPicks,
        totalAnchorPicks,
        totalCreatorPicks,
        safeLambda,
        diversity
      )
      if bestIdx < 0 then done = true
      else
        val winner = preCapped(bestIdx)
        winner.selected = true
        selectedNodes(selectedCount) = winner
        selectedCount += 1
        if winner.isAnchorCreator then
          totalAnchorPicks += 1
          slateAnchorPicks += 1
        else if winner.creatorKey != null then
          incIntCount(totalCreatorPicks, winner.creatorKey)
          incIntCount(slateOtherPicks, winner.creatorKey)
        out(outLen) = winner.batchIndex
        outLen += 1
        step += 1

    if outLen == candCount then out else Arrays.copyOf(out, outLen)

  def rerankWithMmr(
      plan: RelatedPlan,
      batch: GalleryBatch,
      seriesFlags: IArray[Boolean],
      behavioralSeedFlags: IArray[Boolean],
      lambda: Double = OnlineMmrLambda,
      mmrWindow: Int = 96
  ): Array[Int] =
    val n = batch.count
    SoaGuards.requireLength("seriesFlags", seriesFlags.length, n)
    SoaGuards.requireLength("behavioralSeedFlags", behavioralSeedFlags.length, n)
    if n == 0 then return SoaGuards.EmptyInts
    val allIndices = new Array[Int](n)
    var i = 0
    while i < n do
      allIndices(i) = i
      i += 1
    rerankIndicesWithMmr(
      plan = plan,
      batch = batch,
      candidateIndices = IArray.unsafeFromArray(allIndices),
      isSeriesAtBatchIdx = idx => seriesFlags(idx),
      lambda = lambda,
      mmrWindow = mmrWindow,
      isBehavioralSeedAtBatchIdx = idx => behavioralSeedFlags(idx)
    )

  /*
   * Deduplicates against seenIds and sourceGalleryId, applies avoided-tag and
   * closed-ADT relevance gates, and ranks surviving candidates into primitive
   * Array[Int] batch indices (series first, then score desc, then input order).
   */
  def filterAndRankCandidates(
      plan: RelatedPlan,
      batch: GalleryBatch,
      initialSeenIds: IArray[Int],
      removeAvoided: Boolean,
      enforceRelevanceGate: Boolean,
      seriesFlags: IArray[Boolean],
      behavioralSeedFlags: IArray[Boolean]
  ): Array[Int] =
    val n = batch.count
    SoaGuards.requireLength("seriesFlags", seriesFlags.length, n)
    SoaGuards.requireLength("behavioralSeedFlags", behavioralSeedFlags.length, n)
    if n == 0 then return SoaGuards.EmptyInts

    val seen = new HashSet[java.lang.Integer](Math.max(initialSeenIds.length * 2, 16))
    var si = 0
    while si < initialSeenIds.length do
      seen.addUnit(java.lang.Integer.valueOf(initialSeenIds(si)))
      si += 1

    val sourceId = plan.sourceGalleryId.raw
    val scored = new ArrayList[RankedEntry](n)
    var i = 0
    while i < n do
      val gid = batch.ids(i)
      val boxedId = if gid > 0 && gid != sourceId then java.lang.Integer.valueOf(gid) else null
      if boxedId != null && !seen.contains(boxedId) then
        val isSeries = seriesFlags(i)
        val score = evaluateCandidateAt(
          plan = plan,
          batch = batch,
          idx = i,
          rejectAvoided = removeAvoided,
          isSeriesMatch = isSeries,
          isBehavioralSeed = behavioralSeedFlags(i)
        ) match
          case RelevanceDecision.RejectedAvoided               => Double.NaN
          case RelevanceDecision.Accepted(_, s, _)             => s
          case RelevanceDecision.BelowRelevanceThreshold(s, _) => if enforceRelevanceGate then Double.NaN else s
        if !java.lang.Double.isNaN(score) then
          seen.addUnit(boxedId)
          scored.addUnit(new RankedEntry(i, score, isSeries, i))
      i += 1

    if scored.isEmpty() then return SoaGuards.EmptyInts
    val arr = scored.toArray(new Array[RankedEntry](scored.size()))
    if arr.length > 1 then Arrays.sort(arr, RankedEntryComparator)
    val out = new Array[Int](arr.length)
    var j = 0
    while j < arr.length do
      out(j) = arr(j).batchIndex
      j += 1
    out
