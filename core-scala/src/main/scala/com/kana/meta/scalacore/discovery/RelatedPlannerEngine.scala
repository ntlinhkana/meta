package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{DomainTypes, SoaGuards}
import DomainTypes.GalleryId
import java.util.{Arrays, Comparator, Locale}
import scala.annotation.switch
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.util.boundary, boundary.break

/*
 * Closed sort-order ADT matching com.kana.meta.core.model.SortType ordinals
 * and prefValue strings used in tier deduplication keys.
 */
enum PlannerSortOrder(val ordinalCode: Int, val prefValue: String) derives CanEqual:
  case RecentAllTime extends PlannerSortOrder(0, "recent")
  case PopularAllTime extends PlannerSortOrder(1, "popular")
  case PopularWeekly extends PlannerSortOrder(2, "popular-week")
  case PopularDaily extends PlannerSortOrder(3, "popular-today")
  case PopularMonth extends PlannerSortOrder(4, "popular-month")

/*
 * Closed ADT capturing why a candidate passed the online relevance gate.
 * Replaces the 7-boolean conjunction in RelatedQueryPlanner.kt.
 */
enum CandidateMatchTier derives CanEqual:
  case SeriesSibling
  case SameCreatorNoMetadata
  case SameCreatorParodyOrCharacter
  case SameCreatorThematic
  case CrossCreatorParodyOrCharacter
  case CrossCreatorBehavioralSeed
  case CrossCreatorSpecificTags
  case CrossCreatorRareTag
  case CrossCreatorGenericCosine

/*
 * Closed ADT for candidate relevance evaluation: rejected on avoided tag,
 * accepted with its winning CandidateMatchTier, or below relevance threshold.
 */
enum RelevanceDecision derives CanEqual:
  case RejectedAvoided
  case Accepted(tier: CandidateMatchTier, score: Double, cosine: Double)
  case BelowRelevanceThreshold(score: Double, cosine: Double)

final case class QueryTier(
    tierNumber: Int,
    label: String,
    query: String,
    maxPages: Int,
    sort: PlannerSortOrder,
    isSeriesTier: Boolean,
    isUnnumberedSeriesProbe: Boolean
) derives CanEqual

final case class CrossArtistTarget(
    sourceTagIndex: Int,
    tagId: Int,
    tagTypeId: Int,
    tagName: String,
    tagRawCount: Int
) derives CanEqual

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
    val anchorArtists: Set[String],
    val anchorGroups: Set[String],
    val anchorCreatorKeys: Set[String],
    val anchorParodies: Set[String],
    val anchorCharacters: Set[String],
    val anchorNonMegaTagKeys: Set[String],
    val crossArtistTargets: IArray[CrossArtistTarget],
    val weightsByType: IArray[Map[String, Double]],
    val avoidedByType: IArray[Set[String]]
):
  inline def hasAvoidedRules: Boolean = avoidedTagKeys.nonEmpty
  inline def hasWeights: Boolean = tagWeightKeys.nonEmpty

/*
 * Tag weight vector for MMR inter-candidate cosine redundancy, paired with a
 * SymmetricScorer[TagWeightVector] instance to guarantee symmetry by construction.
 */
final class TagWeightVector(
    val weights: scala.collection.Map[String, Double],
    val norm: Double
)

final case class AnchorBadgeProfile(
    artists: Set[String],
    groups: Set[String],
    characters: Set[String],
    parodies: Set[String]
) derives CanEqual

/*
 * Zero-regex Scala 3.9.0 LTS engine with 100% behavioral parity with
 * com.kana.meta.core.policy.RelatedQueryPlanner and Pascal meta_similarity.pas
 * (IDF weighting curve, 2-token creator swap canonicalization, closed-ADT
 * relevance gate, slate-capped MMR reranker, and flat index ranking).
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

  private type CandidateScanStats = (
      rejectedAvoided: Boolean,
      dot: Double,
      candNormSq: Double,
      sameArtist: Boolean,
      sameGroup: Boolean,
      sameParody: Boolean,
      sameCharacter: Boolean,
      nonMegaSharedTags: Int,
      bestSharedNonMegaCount: Int
  )

  private final class MmrNode(
      val batchIndex: Int,
      val rel: Double,
      val vector: TagWeightVector,
      val creatorKey: Option[String],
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
      if a.norm <= 1e-6 || b.norm <= 1e-6 || a.weights.isEmpty || b.weights.isEmpty then 0.0
      else
        val (smaller, larger) =
          if a.weights.size <= b.weights.size then (a.weights, b.weights)
          else (b.weights, a.weights)
        var dot = 0.0
        val iter = smaller.iterator
        while iter.hasNext do
          val (k, w) = iter.next()
          val ow = larger.getOrElse(k, 0.0)
          if ow > 0.0 then dot += w * ow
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

  def tagTypeFromSingleName(name: String): Int =
    if name == null || name.isEmpty then DiscoveryTagConstants.TagTypeUnknown
    else
      name match
        case "tag"       => DiscoveryTagConstants.TagTypeTag
        case "parody"    => DiscoveryTagConstants.TagTypeParody
        case "character" => DiscoveryTagConstants.TagTypeCharacter
        case "artist"    => DiscoveryTagConstants.TagTypeArtist
        case "group"     => DiscoveryTagConstants.TagTypeGroup
        case "language"  => DiscoveryTagConstants.TagTypeLanguage
        case "category"  => DiscoveryTagConstants.TagTypeCategory
        case _ =>
          SeriesStemEngine.trimLowerRoot(name) match
            case "tag"       => DiscoveryTagConstants.TagTypeTag
            case "parody"    => DiscoveryTagConstants.TagTypeParody
            case "character" => DiscoveryTagConstants.TagTypeCharacter
            case "artist"    => DiscoveryTagConstants.TagTypeArtist
            case "group"     => DiscoveryTagConstants.TagTypeGroup
            case "language"  => DiscoveryTagConstants.TagTypeLanguage
            case "category"  => DiscoveryTagConstants.TagTypeCategory
            case _           => DiscoveryTagConstants.TagTypeUnknown

  def formatQueryTag(tagTypeId: Int, rawName: String, avoided: Boolean): String =
    val safeName = SeriesStemEngine.nonNull(rawName)
    val prefix = if avoided then "-" else ""
    val single = tagTypeSingle(tagTypeId)
    val typePrefix = if single.nonEmpty then single + ":" else ""
    prefix + typePrefix + "\"" + safeName + "\""

  def languageQueryTag(lang: GalleryLanguage): Option[String] =
    lang match
      case GalleryLanguage.English                     => Some("language:\"english\"")
      case GalleryLanguage.Chinese                     => Some("language:\"chinese\"")
      case GalleryLanguage.Japanese                    => Some("language:\"japanese\"")
      case GalleryLanguage.All | GalleryLanguage.Unknown => None

  def normalizeLanguage(lang: GalleryLanguage): GalleryLanguage =
    lang match
      case GalleryLanguage.Unknown => GalleryLanguage.All
      case GalleryLanguage.English => GalleryLanguage.English
      case GalleryLanguage.Chinese => GalleryLanguage.Chinese
      case GalleryLanguage.Japanese => GalleryLanguage.Japanese
      case GalleryLanguage.All     => GalleryLanguage.All

  def normalizeTagName(raw: String): String =
    val trimmed = SeriesStemEngine.trimTitleWhitespace(raw)
    if trimmed.isEmpty then ""
    else
      val needsLower =
        boundary:
          var i = 0
          val len = trimmed.length
          while i < len do
            val c = trimmed.charAt(i)
            if (c >= 'A' && c <= 'Z') || c.toInt >= 128 then break(true)
            i += 1
          false
      if needsLower then trimmed.toLowerCase(Locale.ROOT) else trimmed

  inline def isBoilerplateName(lowerName: String): Boolean =
    DiscoveryTagConstants.isBoilerplateName(lowerName)

  inline def isMegaGenericTag(lowerName: String): Boolean =
    DiscoveryTagConstants.isMegaGenericTag(lowerName)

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
          math.log((GlobalCorpusDocs + 1.0) / (effectiveCount.toDouble + 10.0)),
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
          math.log((GlobalCorpusDocs + 1.0) / (effectiveCount.toDouble + 10.0)),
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
  ): Option[String] =
    if start >= end then None
    else
      boundary:
        var groupFallback: Option[String] = None
        var i = start
        while i < end do
          (tagTypeIds(i).toInt: @switch) match
            case DiscoveryTagConstants.TagTypeArtist =>
              val key = canonicalCreatorKey(tagNames(i))
              if key.nonEmpty then break(Some(key))
            case DiscoveryTagConstants.TagTypeGroup =>
              if groupFallback.isEmpty then
                val key = canonicalCreatorKey(tagNames(i))
                if key.nonEmpty then groupFallback = Some(key)
            case _ => ()
          i += 1
        groupFallback

  def primaryCreatorKeyAt(batch: GalleryBatch, idx: Int): Option[String] =
    primaryCreatorKey(batch.tagTypeIds, batch.tagNames, batch.tagStart(idx), batch.tagEnd(idx))

  def isAnchorCreator(
      plan: RelatedPlan,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      start: Int,
      end: Int
  ): Boolean =
    if start >= end || plan.anchorCreatorKeys.isEmpty then false
    else
      boundary:
        var i = start
        while i < end do
          val tid = tagTypeIds(i).toInt
          if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
            val key = canonicalCreatorKey(tagNames(i))
            if key.nonEmpty && plan.anchorCreatorKeys.contains(key) then break(true)
          i += 1
        false

  def isAnchorCreatorAt(plan: RelatedPlan, batch: GalleryBatch, idx: Int): Boolean =
    isAnchorCreator(plan, batch.tagTypeIds, batch.tagNames, batch.tagStart(idx), batch.tagEnd(idx))

  def countDistinctCrossArtistsInRange(
      batch: GalleryBatch,
      anchorIdx: Int,
      startIdx: Int,
      endIdx: Int
  ): Int =
    if startIdx >= endIdx then 0
    else
      val anchorKeys = new mutable.HashSet[String]()
      var ti = batch.tagStart(anchorIdx)
      val tEnd = batch.tagEnd(anchorIdx)
      while ti < tEnd do
        val tid = batch.tagTypeIds(ti).toInt
        if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
          val k = canonicalCreatorKey(batch.tagNames(ti))
          if k.nonEmpty then
            val _ = anchorKeys.add(k)
        ti += 1

      val distinct = new mutable.HashSet[String]()
      var i = startIdx
      while i < endIdx do
        if i != anchorIdx then
          val belongsToAnchor =
            if anchorKeys.isEmpty then false
            else
              boundary:
                var j = batch.tagStart(i)
                val jEnd = batch.tagEnd(i)
                while j < jEnd do
                  val tid = batch.tagTypeIds(j).toInt
                  if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
                    val k = canonicalCreatorKey(batch.tagNames(j))
                    if k.nonEmpty && anchorKeys.contains(k) then break(true)
                  j += 1
                false
          if !belongsToAnchor then
            primaryCreatorKeyAt(batch, i).foreach { pk =>
              val _ = distinct.add(pk)
            }
        i += 1
      distinct.size

  def countDistinctCrossArtists(batch: GalleryBatch, anchorIdx: Int): Int =
    countDistinctCrossArtistsInRange(batch, anchorIdx, 0, batch.count)

  def extractAnchorBadgeProfileFromArrays(
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      start: Int,
      end: Int
  ): AnchorBadgeProfile =
    val artists = new mutable.HashSet[String]()
    val groups = new mutable.HashSet[String]()
    val characters = new mutable.HashSet[String]()
    val parodies = new mutable.HashSet[String]()
    var i = start
    while i < end do
      (tagTypeIds(i).toInt: @switch) match
        case DiscoveryTagConstants.TagTypeArtist =>
          val k = canonicalCreatorKey(tagNames(i))
          if k.nonEmpty then
            val _ = artists.add(k)
        case DiscoveryTagConstants.TagTypeGroup =>
          val k = canonicalCreatorKey(tagNames(i))
          if k.nonEmpty then
            val _ = groups.add(k)
        case DiscoveryTagConstants.TagTypeCharacter =>
          val n = normalizeTagName(tagNames(i))
          if n.nonEmpty then
            val _ = characters.add(n)
        case DiscoveryTagConstants.TagTypeParody =>
          val n = normalizeTagName(tagNames(i))
          if n.nonEmpty && n != "original" then
            val _ = parodies.add(n)
        case _ => ()
      i += 1
    AnchorBadgeProfile(
      artists = artists.toSet,
      groups = groups.toSet,
      characters = characters.toSet,
      parodies = parodies.toSet
    )

  def extractAnchorBadgeProfile(batch: GalleryBatch, anchorIdx: Int): AnchorBadgeProfile =
    extractAnchorBadgeProfileFromArrays(
      batch.tagTypeIds,
      batch.tagNames,
      batch.tagStart(anchorIdx),
      batch.tagEnd(anchorIdx)
    )

  def describeRelationBadgeWithProfile(
      anchorProfileOpt: Option[AnchorBadgeProfile],
      candTagTypeIds: IArray[Byte],
      candTagNames: IArray[String],
      start: Int,
      end: Int,
      isSeriesMatch: Boolean,
      isOfflineSaved: Boolean
  ): Option[String] =
    if isSeriesMatch then Some("Series")
    else
      anchorProfileOpt match
        case None =>
          if isOfflineSaved then Some("In Library") else None
        case Some(ap) =>
          var sameArtist = false
          var sameGroup = false
          var sameChar = false
          var sameParody = false
          var i = start
          while i < end && !sameArtist do
            (candTagTypeIds(i).toInt: @switch) match
              case DiscoveryTagConstants.TagTypeArtist =>
                if ap.artists.nonEmpty then
                  val k = canonicalCreatorKey(candTagNames(i))
                  if k.nonEmpty && ap.artists.contains(k) then sameArtist = true
              case DiscoveryTagConstants.TagTypeGroup =>
                if !sameGroup && ap.groups.nonEmpty then
                  val k = canonicalCreatorKey(candTagNames(i))
                  if k.nonEmpty && ap.groups.contains(k) then sameGroup = true
              case DiscoveryTagConstants.TagTypeCharacter =>
                if !sameChar && ap.characters.nonEmpty then
                  val n = normalizeTagName(candTagNames(i))
                  if n.nonEmpty && ap.characters.contains(n) then sameChar = true
              case DiscoveryTagConstants.TagTypeParody =>
                if !sameParody && ap.parodies.nonEmpty then
                  val n = normalizeTagName(candTagNames(i))
                  if n.nonEmpty && ap.parodies.contains(n) then sameParody = true
              case _ => ()
            i += 1
          if sameArtist then Some("Same Artist")
          else if sameGroup then Some("Same Circle")
          else if sameChar then Some("Same Character")
          else if sameParody then Some("Same Parody")
          else if isOfflineSaved then Some("In Library")
          else None

  def describeRelationBadgeAt(
      anchorProfileOpt: Option[AnchorBadgeProfile],
      batch: GalleryBatch,
      candIdx: Int,
      isSeriesMatch: Boolean,
      isOfflineSaved: Boolean
  ): Option[String] =
    describeRelationBadgeWithProfile(
      anchorProfileOpt = anchorProfileOpt,
      candTagTypeIds = batch.tagTypeIds,
      candTagNames = batch.tagNames,
      start = batch.tagStart(candIdx),
      end = batch.tagEnd(candIdx),
      isSeriesMatch = isSeriesMatch,
      isOfflineSaved = isOfflineSaved
    )

  private def isBetterWeighted(
      candidate: WeightedTagEntry,
      currentBest: Option[WeightedTagEntry]
  ): Boolean =
    currentBest match
      case None       => true
      case Some(best) => WeightedTagComparator.compare(candidate, best) < 0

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
      bestParody: Option[WeightedTagEntry],
      bestCharacter: Option[WeightedTagEntry],
      sortedContentTags: Array[WeightedTagEntry]
  ): IArray[CrossArtistTarget] =
    val out = new ArrayBuffer[CrossArtistTarget](2)
    val seenKeys = new mutable.HashSet[String]()

    def tryAdd(entry: WeightedTagEntry): Unit =
      if out.length < 2 && entry.lowerName.nonEmpty then
        val key = entry.tagTypeId.toString + ":" + entry.lowerName
        if seenKeys.add(key) then
          out += CrossArtistTarget(
            sourceTagIndex = entry.sourceIndex,
            tagId = entry.tagId,
            tagTypeId = entry.tagTypeId,
            tagName = entry.rawName,
            tagRawCount = entry.rawCount
          )

    bestCharacter.foreach { bc =>
      if bc.resolvedCount <= 0 || bc.resolvedCount >= 5 then tryAdd(bc)
    }
    bestParody.foreach { bp =>
      if out.length < 2 then tryAdd(bp)
    }

    val sweetSpotMax = if bestParody.isEmpty && bestCharacter.isEmpty then 18_000 else 22_000
    var i = 0
    while i < sortedContentTags.length && out.length < 2 do
      val wt = sortedContentTags(i)
      val low = wt.lowerName
      if !DiscoveryTagConstants.BoilerplateStopList.contains(low) &&
        !DiscoveryTagConstants.MegaGenericTags.contains(low)
      then
        val c = wt.resolvedCount
        if c <= 0 || (c >= 25 && c <= sweetSpotMax) then tryAdd(wt)
      i += 1

    if out.length < 2 then
      var j = 0
      while j < sortedContentTags.length && out.length < 2 do
        val wt = sortedContentTags(j)
        val low = wt.lowerName
        if !DiscoveryTagConstants.BoilerplateStopList.contains(low) &&
          !DiscoveryTagConstants.MegaGenericTags.contains(low)
        then
          val c = wt.resolvedCount
          if c <= 0 || c < DiscoveryTagConstants.MegaTagCountThreshold then tryAdd(wt)
        j += 1

    IArray.unsafeFromArray(out.toArray)

  private def assembleQuery(
      positiveClauses: IArray[String],
      lang: GalleryLanguage,
      avoidedClauses: IArray[String]
  ): String =
    val sb = new java.lang.StringBuilder(64)
    var i = 0
    while i < positiveClauses.length do
      if sb.length > 0 then
        val _ = sb.append(' ')
      val _ = sb.append(positiveClauses(i))
      i += 1
    languageQueryTag(lang).foreach { lt =>
      if sb.length > 0 then
        val _ = sb.append(' ')
      val _ = sb.append(lt)
    }
    var j = 0
    while j < avoidedClauses.length do
      if sb.length > 0 then
        val _ = sb.append(' ')
      val _ = sb.append(avoidedClauses(j))
      j += 1
    sb.toString

  private def addTierIfNew(
      tiers: ArrayBuffer[QueryTier],
      seenQueries: mutable.HashSet[String],
      tierNumber: Int,
      label: String,
      query: String,
      maxPages: Int,
      sort: PlannerSortOrder = PlannerSortOrder.PopularAllTime,
      isSeriesTier: Boolean = false,
      isUnnumberedSeriesProbe: Boolean = false
  ): Unit =
    val trimmed = SeriesStemEngine.trimTitleWhitespace(query)
    if trimmed.nonEmpty then
      val dedupKey = sort.prefValue + "|" + trimmed
      if seenQueries.add(dedupKey) then
        tiers += QueryTier(
          tierNumber = tierNumber,
          label = label,
          query = trimmed,
          maxPages = maxPages,
          sort = sort,
          isSeriesTier = isSeriesTier,
          isUnnumberedSeriesProbe = isUnnumberedSeriesProbe
        )

  private def freezeWeightsByType(
      buckets: Array[mutable.HashMap[String, Double]]
  ): IArray[Map[String, Double]] =
    val out = new Array[Map[String, Double]](TagTypeBucketCount)
    var i = 0
    while i < TagTypeBucketCount do
      out(i) = if buckets(i).isEmpty then Map.empty[String, Double] else buckets(i).toMap
      i += 1
    IArray.unsafeFromArray(out)

  private def freezeAvoidedByType(
      buckets: Array[mutable.HashSet[String]]
  ): IArray[Set[String]] =
    val out = new Array[Set[String]](TagTypeBucketCount)
    var i = 0
    while i < TagTypeBucketCount do
      out(i) = if buckets(i).isEmpty then Set.empty[String] else buckets(i).toSet
      i += 1
    IArray.unsafeFromArray(out)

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
    var bestParody: Option[WeightedTagEntry] = None
    var bestCharacter: Option[WeightedTagEntry] = None
    var bestArtist: Option[WeightedTagEntry] = None
    var bestGroup: Option[WeightedTagEntry] = None
    var hasOriginalParody = false
    var hasMultiWorkTag = false

    val anchorArtists = new mutable.HashSet[String]()
    val anchorGroups = new mutable.HashSet[String]()
    val anchorCreatorKeys = new mutable.HashSet[String]()
    val anchorParodies = new mutable.HashSet[String]()
    val anchorCharacters = new mutable.HashSet[String]()
    val anchorNonMegaTagKeys = new mutable.HashSet[String]()
    val contentTagsBuf = new ArrayBuffer[WeightedTagEntry](16)
    val weightMap = new mutable.LinkedHashMap[String, Double]()
    val weightBuckets = Array.fill(TagTypeBucketCount)(new mutable.HashMap[String, Double]())

    var ti = 0
    while ti < tagCount do
      val typeId = sourceTagTypeIds(ti).toInt
      val rawName = SeriesStemEngine.nonNull(sourceTagNames(ti))
      val lowerName = normalizeTagName(rawName)
      if lowerName.nonEmpty then
        val rawCount = sourceTagRawCounts(ti)
        val resolvedCount = if rawCount > 0 then rawCount else sourceTagResolvedCounts(ti)
        val tagId = sourceTagIds(ti)
        (typeId: @switch) match
          case DiscoveryTagConstants.TagTypeArtist =>
            val _ = anchorArtists.add(lowerName)
            val cKey = canonicalCreatorKey(lowerName)
            if cKey.nonEmpty then
              val _ = anchorCreatorKeys.add(cKey)
            val w = computeCreatorSalience(typeId, lowerName, resolvedCount)
            if w > 0.0 then
              val entry = new WeightedTagEntry(
                sourceIndex = ti,
                tagId = tagId,
                tagTypeId = typeId,
                rawName = rawName,
                lowerName = lowerName,
                rawCount = rawCount,
                resolvedCount = resolvedCount,
                weight = w
              )
              if isBetterWeighted(entry, bestArtist) then bestArtist = Some(entry)

          case DiscoveryTagConstants.TagTypeGroup =>
            val _ = anchorGroups.add(lowerName)
            val cKey = canonicalCreatorKey(lowerName)
            if cKey.nonEmpty then
              val _ = anchorCreatorKeys.add(cKey)
            val w = computeCreatorSalience(typeId, lowerName, resolvedCount)
            if w > 0.0 then
              val entry = new WeightedTagEntry(
                sourceIndex = ti,
                tagId = tagId,
                tagTypeId = typeId,
                rawName = rawName,
                lowerName = lowerName,
                rawCount = rawCount,
                resolvedCount = resolvedCount,
                weight = w
              )
              if isBetterWeighted(entry, bestGroup) then bestGroup = Some(entry)

          case DiscoveryTagConstants.TagTypeParody =>
            if lowerName == "original" then hasOriginalParody = true
            else
              val w = computeTagWeightNormalized(typeId, lowerName, resolvedCount)
              if w > 0.0 then
                val key = "parody:" + lowerName
                val prev = weightMap.getOrElse(key, -1.0)
                if prev < 0.0 || w > prev then
                  weightMap.update(key, w)
                  weightBuckets(typeId).update(lowerName, w)
                val _ = anchorParodies.add(lowerName)
                val entry = new WeightedTagEntry(
                  sourceIndex = ti,
                  tagId = tagId,
                  tagTypeId = typeId,
                  rawName = rawName,
                  lowerName = lowerName,
                  rawCount = rawCount,
                  resolvedCount = resolvedCount,
                  weight = w
                )
                if isBetterWeighted(entry, bestParody) then bestParody = Some(entry)

          case DiscoveryTagConstants.TagTypeCharacter =>
            val w = computeTagWeightNormalized(typeId, lowerName, resolvedCount)
            if w > 0.0 then
              val key = "character:" + lowerName
              val prev = weightMap.getOrElse(key, -1.0)
              if prev < 0.0 || w > prev then
                weightMap.update(key, w)
                weightBuckets(typeId).update(lowerName, w)
              val _ = anchorCharacters.add(lowerName)
              val entry = new WeightedTagEntry(
                sourceIndex = ti,
                tagId = tagId,
                tagTypeId = typeId,
                rawName = rawName,
                lowerName = lowerName,
                rawCount = rawCount,
                resolvedCount = resolvedCount,
                weight = w
              )
              if isBetterWeighted(entry, bestCharacter) then bestCharacter = Some(entry)

          case DiscoveryTagConstants.TagTypeTag =>
            if lowerName == "multi-work series" || lowerName == "story arc" then
              hasMultiWorkTag = true
            val w = computeTagWeightNormalized(typeId, lowerName, resolvedCount)
            if w > 0.0 then
              val key = "tag:" + lowerName
              val prev = weightMap.getOrElse(key, -1.0)
              if prev < 0.0 || w > prev then
                weightMap.update(key, w)
                weightBuckets(typeId).update(lowerName, w)
              val entry = new WeightedTagEntry(
                sourceIndex = ti,
                tagId = tagId,
                tagTypeId = typeId,
                rawName = rawName,
                lowerName = lowerName,
                rawCount = rawCount,
                resolvedCount = resolvedCount,
                weight = w
              )
              contentTagsBuf += entry
              if isNonMegaContentTag(lowerName, resolvedCount) then
                val _ = anchorNonMegaTagKeys.add(lowerName)

          case _ => ()
      ti += 1

    val contentTagsArr = contentTagsBuf.toArray
    if contentTagsArr.length > 1 then Arrays.sort(contentTagsArr, WeightedTagComparator)

    val crossArtistTargets = selectCrossArtistTaggedTargets(bestParody, bestCharacter, contentTagsArr)

    val weightCount = weightMap.size
    val weightKeysArr = new Array[String](weightCount)
    val weightValsArr = new Array[Double](weightCount)
    var anchorNormSq = 0.0
    var wi = 0
    val wIter = weightMap.iterator
    while wIter.hasNext do
      val (k, w) = wIter.next()
      weightKeysArr(wi) = k
      weightValsArr(wi) = w
      anchorNormSq += w * w
      wi += 1
    val anchorNorm = if anchorNormSq > 0.0 then math.sqrt(anchorNormSq) else 0.0

    val effectiveUserLang = normalizeLanguage(userOnlyLanguage)
    val effectiveSourceLang = normalizeLanguage(sourceLanguage)
    val preferredLang =
      if effectiveUserLang != GalleryLanguage.All then effectiveUserLang else effectiveSourceLang
    val strictUserLang = effectiveUserLang != GalleryLanguage.All

    val avoidedKeysSet = new mutable.LinkedHashSet[String]()
    val avoidedBuckets = Array.fill(TagTypeBucketCount)(new mutable.HashSet[String]())
    val avoidedClausesBuf = new ArrayBuffer[String](MaxAvoidedQueryTags)
    var ai = 0
    while ai < avoidedTagNames.length do
      val rawName = SeriesStemEngine.nonNull(avoidedTagNames(ai))
      val lower = normalizeTagName(rawName)
      if lower.nonEmpty then
        val typeId = avoidedTagTypeIds(ai).toInt
        val safeType = if typeId >= 0 && typeId < TagTypeBucketCount then typeId else 0
        val _ = avoidedKeysSet.add(tagTypeSingle(safeType) + ":" + lower)
        val _ = avoidedBuckets(safeType).add(lower)
        if avoidedClausesBuf.length < MaxAvoidedQueryTags then
          avoidedClausesBuf += formatQueryTag(safeType, rawName, avoided = true)
      ai += 1
    val avoidedClauses = IArray.unsafeFromArray(avoidedClausesBuf.toArray)

    val excludeCreatorClauseOpt: Option[String] =
      bestArtist
        .map(a => formatQueryTag(a.tagTypeId, a.rawName, avoided = true))
        .orElse(bestGroup.map(g => formatQueryTag(g.tagTypeId, g.rawName, avoided = true)))

    val crossArtistAvoided: IArray[String] = excludeCreatorClauseOpt match
      case None => avoidedClauses
      case Some(exClause) =>
        val arr = new Array[String](avoidedClauses.length + 1)
        arr(0) = exClause
        var k = 0
        while k < avoidedClauses.length do
          arr(k + 1) = avoidedClauses(k)
          k += 1
        IArray.unsafeFromArray(arr)

    val tiers = new ArrayBuffer[QueryTier](16)
    val seenQueries = new mutable.HashSet[String]()

    if includeSeriesTierZero then
      val stems = SeriesStemEngine.extractPreferredSeriesQueryStems(
        titleJapanese = anchorTitleJapanese,
        titlePretty = anchorTitlePretty,
        titleEnglish = anchorTitleEnglish
      )
      val seriesStems = new mutable.LinkedHashSet[String]()
      stems.jp.foreach { p =>
        if !SeriesStemEngine.isTitleBlank(p.queryStem) then
          val _ = seriesStems.add(p.queryStem)
      }
      stems.en.foreach { p =>
        if !SeriesStemEngine.isTitleBlank(p.queryStem) then
          val _ = seriesStems.add(p.queryStem)
      }
      val primaryCreatorClauseOpt: Option[String] =
        bestArtist
          .map(a => formatQueryTag(a.tagTypeId, a.rawName, avoided = false))
          .orElse(bestGroup.map(g => formatQueryTag(g.tagTypeId, g.rawName, avoided = false)))
      val anchorPartNum = SeriesStemEngine.extractBestPartNumber(
        titleJapanese = anchorTitleJapanese,
        titlePretty = anchorTitlePretty,
        titleEnglish = anchorTitleEnglish
      )
      if anchorPartNum.isDefined || hasMultiWorkTag || primaryCreatorClauseOpt.isDefined then
        val isUnnumberedProbe = anchorPartNum.isEmpty && !hasMultiWorkTag
        val sIter = seriesStems.iterator
        while sIter.hasNext do
          val stem = sIter.next()
          val safeQuoted = "\"" + SeriesStemEngine.trimTitleWhitespace(stem.replace('"', ' ')) + "\""
          val posClauses = primaryCreatorClauseOpt match
            case Some(creatorClause) => IArray(safeQuoted, creatorClause)
            case None                => IArray(safeQuoted)
          addTierIfNew(
            tiers = tiers,
            seenQueries = seenQueries,
            tierNumber = 0,
            label = "Series parts",
            query = assembleQuery(posClauses, GalleryLanguage.All, avoidedClauses),
            maxPages = 1,
            sort = PlannerSortOrder.RecentAllTime,
            isSeriesTier = true,
            isUnnumberedSeriesProbe = isUnnumberedProbe
          )

    val topTag1: Option[WeightedTagEntry] = if contentTagsArr.length > 0 then Some(contentTagsArr(0)) else None
    val topTag2: Option[WeightedTagEntry] = if contentTagsArr.length > 1 then Some(contentTagsArr(1)) else None
    val topTag3: Option[WeightedTagEntry] = if contentTagsArr.length > 2 then Some(contentTagsArr(2)) else None
    val isOriginalWork = bestParody.isEmpty && hasOriginalParody
    val originalClause = "parody:\"original\""

    def acceptedClause(e: WeightedTagEntry): String =
      formatQueryTag(e.tagTypeId, e.rawName, avoided = false)

    for
      bc <- bestCharacter
      t1 <- topTag1
    do
      addTierIfNew(
        tiers,
        seenQueries,
        1,
        "Character & theme",
        assembleQuery(IArray(acceptedClause(bc), acceptedClause(t1)), preferredLang, crossArtistAvoided),
        2
      )

    for
      bp <- bestParody
      t1 <- topTag1
    do
      addTierIfNew(
        tiers,
        seenQueries,
        1,
        "Parody & theme",
        assembleQuery(IArray(acceptedClause(bp), acceptedClause(t1)), preferredLang, crossArtistAvoided),
        2
      )

    for
      bp <- bestParody
      t2 <- topTag2
    do
      addTierIfNew(
        tiers,
        seenQueries,
        2,
        "Parody & secondary theme",
        assembleQuery(IArray(acceptedClause(bp), acceptedClause(t2)), preferredLang, crossArtistAvoided),
        2
      )

    if isOriginalWork then
      for
        t1 <- topTag1
        t2 <- topTag2
      do
        addTierIfNew(
          tiers,
          seenQueries,
          1,
          "Original shared themes",
          assembleQuery(IArray(originalClause, acceptedClause(t1), acceptedClause(t2)), preferredLang, crossArtistAvoided),
          2
        )

    for
      t1 <- topTag1
      t2 <- topTag2
    do
      addTierIfNew(
        tiers,
        seenQueries,
        2,
        "Shared themes",
        assembleQuery(IArray(acceptedClause(t1), acceptedClause(t2)), preferredLang, crossArtistAvoided),
        3
      )

    for
      t1 <- topTag1
      t3 <- topTag3
    do
      addTierIfNew(
        tiers,
        seenQueries,
        2,
        "Shared themes",
        assembleQuery(IArray(acceptedClause(t1), acceptedClause(t3)), preferredLang, crossArtistAvoided),
        2
      )

    for
      t2 <- topTag2
      t3 <- topTag3
    do
      addTierIfNew(
        tiers,
        seenQueries,
        2,
        "Shared themes",
        assembleQuery(IArray(acceptedClause(t2), acceptedClause(t3)), preferredLang, crossArtistAvoided),
        2
      )

    bestCharacter.foreach { bc =>
      addTierIfNew(
        tiers,
        seenQueries,
        3,
        "Same character",
        assembleQuery(IArray(acceptedClause(bc)), preferredLang, crossArtistAvoided),
        2
      )
    }

    bestParody.foreach { bp =>
      addTierIfNew(
        tiers,
        seenQueries,
        3,
        "Same parody",
        assembleQuery(IArray(acceptedClause(bp)), preferredLang, crossArtistAvoided),
        2
      )
    }

    topTag1.foreach { t1 =>
      if !isTooGenericForBroadFallback(t1) then
        val clauses =
          if isOriginalWork then IArray(originalClause, acceptedClause(t1))
          else IArray(acceptedClause(t1))
        addTierIfNew(
          tiers,
          seenQueries,
          3,
          "Distinctive theme",
          assembleQuery(clauses, preferredLang, crossArtistAvoided),
          2
        )
    }

    topTag2.foreach { t2 =>
      if !isTooGenericForBroadFallback(t2) then
        addTierIfNew(
          tiers,
          seenQueries,
          4,
          "Broad theme",
          assembleQuery(IArray(acceptedClause(t2)), preferredLang, crossArtistAvoided),
          2
        )
    }

    if !strictUserLang && preferredLang != GalleryLanguage.All then
      bestParody match
        case Some(bp) =>
          addTierIfNew(
            tiers,
            seenQueries,
            4,
            "All languages parody",
            assembleQuery(IArray(acceptedClause(bp)), GalleryLanguage.All, crossArtistAvoided),
            2
          )
        case None =>
          topTag1.foreach { t1 =>
            if !isTooGenericForBroadFallback(t1) then
              addTierIfNew(
                tiers,
                seenQueries,
                4,
                "All languages theme",
                assembleQuery(IArray(acceptedClause(t1)), GalleryLanguage.All, crossArtistAvoided),
                2
              )
          }

    for
      ba <- bestArtist
      t1 <- topTag1
    do
      addTierIfNew(
        tiers,
        seenQueries,
        4,
        "Same artist & theme",
        assembleQuery(IArray(acceptedClause(ba), acceptedClause(t1)), preferredLang, avoidedClauses),
        1
      )

    new RelatedPlan(
      sourceGalleryId = sourceGalleryId,
      preferredLanguage = preferredLang,
      tiers = IArray.unsafeFromArray(tiers.toArray),
      tagWeightKeys = IArray.unsafeFromArray(weightKeysArr),
      tagWeightValues = IArray.unsafeFromArray(weightValsArr),
      avoidedTagKeys = IArray.unsafeFromArray(avoidedKeysSet.toArray),
      anchorNorm = anchorNorm,
      anchorArtists = anchorArtists.toSet,
      anchorGroups = anchorGroups.toSet,
      anchorCreatorKeys = anchorCreatorKeys.toSet,
      anchorParodies = anchorParodies.toSet,
      anchorCharacters = anchorCharacters.toSet,
      anchorNonMegaTagKeys = anchorNonMegaTagKeys.toSet,
      crossArtistTargets = crossArtistTargets,
      weightsByType = freezeWeightsByType(weightBuckets),
      avoidedByType = freezeAvoidedByType(avoidedBuckets)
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
    val weightBuckets = Array.fill(TagTypeBucketCount)(new mutable.HashMap[String, Double]())
    var wi = 0
    while wi < tagWeightKeys.length do
      val key = SeriesStemEngine.nonNull(tagWeightKeys(wi))
      val colon = key.indexOf(':')
      if colon > 0 then
        val typeId = tagTypeFromSingleName(key.substring(0, colon))
        val name = key.substring(colon + 1)
        weightBuckets(typeId).update(name, tagWeightValues(wi))
      wi += 1

    val avoidedBuckets = Array.fill(TagTypeBucketCount)(new mutable.HashSet[String]())
    var ai = 0
    while ai < avoidedTagKeys.length do
      val key = SeriesStemEngine.nonNull(avoidedTagKeys(ai))
      val colon = key.indexOf(':')
      if colon >= 0 then
        val typeId = tagTypeFromSingleName(key.substring(0, colon))
        val name = key.substring(colon + 1)
        val _ = avoidedBuckets(typeId).add(name)
      ai += 1

    new RelatedPlan(
      sourceGalleryId = sourceGalleryId,
      preferredLanguage = normalizeLanguage(preferredLanguage),
      tiers = IArray.empty,
      tagWeightKeys = tagWeightKeys,
      tagWeightValues = tagWeightValues,
      avoidedTagKeys = avoidedTagKeys,
      anchorNorm = anchorNorm,
      anchorArtists = anchorArtists.toSet,
      anchorGroups = anchorGroups.toSet,
      anchorCreatorKeys = anchorCreatorKeys.toSet,
      anchorParodies = anchorParodies.toSet,
      anchorCharacters = anchorCharacters.toSet,
      anchorNonMegaTagKeys = anchorNonMegaTagKeys.toSet,
      crossArtistTargets = IArray.empty,
      weightsByType = freezeWeightsByType(weightBuckets),
      avoidedByType = freezeAvoidedByType(avoidedBuckets)
    )

  def hasAvoidedTag(
      plan: RelatedPlan,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      start: Int,
      end: Int
  ): Boolean =
    if start >= end || !plan.hasAvoidedRules then false
    else
      boundary:
        var i = start
        while i < end do
          val tid = tagTypeIds(i).toInt
          if tid >= 0 && tid < TagTypeBucketCount then
            val bucket = plan.avoidedByType(tid)
            if bucket.nonEmpty && bucket.contains(normalizeTagName(tagNames(i))) then break(true)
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

    boundary:
      var i = start
      while i < end do
        val tid = tagTypeIds(i).toInt
        val normName = normalizeTagName(tagNames(i))
        if checkAvoided && tid >= 0 && tid < TagTypeBucketCount then
          val avBucket = plan.avoidedByType(tid)
          if avBucket.nonEmpty && avBucket.contains(normName) then
            break(
              (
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
            )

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
            val anchorW =
              if hasWeights then plan.weightsByType(tid).getOrElse(normName, -1.0)
              else -1.0
            val candW =
              if anchorW >= 0.0 then anchorW
              else computeTagWeightNormalized(tid, normName, resolvedCount)
            if candW > 0.0 then candNormSq += candW * candW
            if anchorW > 0.0 then dot += anchorW * anchorW

            (tid: @switch) match
              case DiscoveryTagConstants.TagTypeParody =>
                if !sameParody && plan.anchorParodies.contains(normName) then sameParody = true
              case DiscoveryTagConstants.TagTypeCharacter =>
                if !sameCharacter && plan.anchorCharacters.contains(normName) then sameCharacter = true
              case DiscoveryTagConstants.TagTypeTag =>
                if plan.anchorNonMegaTagKeys.contains(normName) then
                  nonMegaSharedTags += 1
                  if resolvedCount >= 1 && resolvedCount < bestSharedNonMegaCount then
                    bestSharedNonMegaCount = resolvedCount
              case _ => ()

          case _ => ()
        i += 1

      (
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

  private def resolveMatchTier(
      plan: RelatedPlan,
      stats: CandidateScanStats,
      cosine: Double,
      isSeriesMatch: Boolean,
      isBehavioralSeed: Boolean
  ): Option[CandidateMatchTier] =
    if isSeriesMatch then Some(CandidateMatchTier.SeriesSibling)
    else
      val specificCount = plan.anchorNonMegaTagKeys.size
      val hasParodyOrChar = plan.anchorParodies.nonEmpty || plan.anchorCharacters.nonEmpty

      val sameCreatorTier: Option[CandidateMatchTier] =
        if stats.sameArtist || stats.sameGroup then
          if !hasParodyOrChar && specificCount == 0 then
            Some(CandidateMatchTier.SameCreatorNoMetadata)
          else if stats.sameParody || stats.sameCharacter then
            Some(CandidateMatchTier.SameCreatorParodyOrCharacter)
          else if specificCount >= 3 then
            if stats.nonMegaSharedTags >= 2 || (stats.nonMegaSharedTags >= 1 && cosine >= 0.16) then
              Some(CandidateMatchTier.SameCreatorThematic)
            else None
          else if stats.nonMegaSharedTags >= 1 && cosine >= 0.10 then
            Some(CandidateMatchTier.SameCreatorThematic)
          else None
        else None

      sameCreatorTier match
        case some @ Some(_) => some
        case None =>
          if (stats.sameParody || stats.sameCharacter) && cosine >= 0.16 then
            Some(CandidateMatchTier.CrossCreatorParodyOrCharacter)
          else if isBehavioralSeed && (
              (stats.nonMegaSharedTags >= 1 && cosine >= 0.12) ||
                stats.sameParody ||
                stats.sameCharacter ||
                (!hasParodyOrChar && specificCount == 0 && cosine >= 0.30)
            )
          then Some(CandidateMatchTier.CrossCreatorBehavioralSeed)
          else if specificCount >= 4 && stats.nonMegaSharedTags >= 2 && cosine >= 0.22 then
            Some(CandidateMatchTier.CrossCreatorSpecificTags)
          else if specificCount >= 4 &&
            stats.bestSharedNonMegaCount >= 1 &&
            stats.bestSharedNonMegaCount <= 8_000 &&
            cosine >= 0.26
          then Some(CandidateMatchTier.CrossCreatorRareTag)
          else if specificCount >= 1 &&
            specificCount <= 3 &&
            stats.nonMegaSharedTags >= 1 &&
            cosine >= 0.20
          then Some(CandidateMatchTier.CrossCreatorSpecificTags)
          else if !hasParodyOrChar && specificCount == 0 && cosine >= 0.38 then
            Some(CandidateMatchTier.CrossCreatorGenericCosine)
          else None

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
    if stats.rejectedAvoided then RelevanceDecision.RejectedAvoided
    else
      val cosine =
        if plan.anchorNorm > 1e-6 && stats.candNormSq > 1e-6 && stats.dot > 0.0 then
          SoaGuards.clampDouble(stats.dot / (plan.anchorNorm * math.sqrt(stats.candNormSq)), 0.0, 1.0)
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

      resolveMatchTier(plan, stats, cosine, isSeriesMatch, isBehavioralSeed) match
        case Some(tier) => RelevanceDecision.Accepted(tier, score, cosine)
        case None       => RelevanceDecision.BelowRelevanceThreshold(score, cosine)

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
        case RelevanceDecision.Accepted(_, _, _)          => true
        case RelevanceDecision.BelowRelevanceThreshold(_, _) => false
        case RelevanceDecision.RejectedAvoided            => false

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
      case RelevanceDecision.RejectedAvoided              => Double.NegativeInfinity
      case RelevanceDecision.Accepted(_, score, _)        => score
      case RelevanceDecision.BelowRelevanceThreshold(s, _) => s

  private def buildCandidateWeightVector(batch: GalleryBatch, idx: Int): TagWeightVector =
    val tStart = batch.tagStart(idx)
    val tEnd = batch.tagEnd(idx)
    if tStart >= tEnd then new TagWeightVector(Map.empty, 0.0)
    else
      val vec = new mutable.HashMap[String, Double]()
      var i = tStart
      while i < tEnd do
        val tid = batch.tagTypeIds(i).toInt
        val low = normalizeTagName(batch.tagNames(i))
        val w = computeTagWeightNormalized(tid, low, batch.tagResolvedCounts(i))
        if w > 0.0 then
          val key = tagTypeSingle(tid) + ":" + low
          val prev = vec.getOrElse(key, -1.0)
          if prev < 0.0 || w > prev then vec.update(key, w)
        i += 1
      var normSq = 0.0
      val iter = vec.valuesIterator
      while iter.hasNext do
        val w = iter.next()
        normSq += w * w
      new TagWeightVector(vec, if normSq > 0.0 then math.sqrt(normSq) else 0.0)

  private def applyPreMmrCreatorCaps(
      sortedNodes: Array[MmrNode],
      targetLimit: Int
  ): Array[MmrNode] =
    val preCapped = new ArrayBuffer[MmrNode](math.min(sortedNodes.length, targetLimit))
    var preAnchorCount = 0
    val preOtherCounts = new mutable.HashMap[String, Int]()
    boundary:
      var i = 0
      while i < sortedNodes.length do
        val node = sortedNodes(i)
        val allow =
          if node.isAnchorCreator then
            if preAnchorCount >= PreMmrMaxAnchorCreator then false
            else
              preAnchorCount += 1
              true
          else
            node.creatorKey match
              case Some(ck) =>
                val cur = preOtherCounts.getOrElse(ck, 0)
                if cur >= PreMmrMaxOtherCreator then false
                else
                  preOtherCounts.update(ck, cur + 1)
                  true
              case None => true
        if allow then
          preCapped += node
          if preCapped.length >= targetLimit then break()
        i += 1
    preCapped.toArray

  private def exceedsSlateCap(
      cand: MmrNode,
      slateAnchorPicks: Int,
      slateOtherPicks: mutable.HashMap[String, Int]
  ): Boolean =
    if cand.isAnchorCreator then slateAnchorPicks >= MaxAnchorCreatorPerSlate
    else
      cand.creatorKey match
        case Some(ck) => slateOtherPicks.getOrElse(ck, 0) >= MaxOtherCreatorPerSlate
        case None     => false

  private def computeCandidateRedundancy(
      cand: MmrNode,
      selectedNodes: ArrayBuffer[MmrNode],
      compareStart: Int,
      totalAnchorPicks: Int,
      totalCreatorPicks: mutable.HashMap[String, Int]
  )(using scorer: SymmetricScorer[TagWeightVector]): Double =
    if selectedNodes.isEmpty then 0.0
    else
      var maxRed = 0.0
      if cand.vector.norm > 1e-6 then
        var sIdx = compareStart
        val selSize = selectedNodes.length
        while sIdx < selSize do
          val sim = scorer.similarity(cand.vector, selectedNodes(sIdx).vector)
          if sim > maxRed then maxRed = sim
          sIdx += 1
      val prevSameCreator =
        if cand.isAnchorCreator then totalAnchorPicks
        else
          cand.creatorKey match
            case Some(ck) => totalCreatorPicks.getOrElse(ck, 0)
            case None     => 0
      if prevSameCreator > 0 then
        math.min(maxRed + CreatorSpacingPenalty * prevSameCreator.toDouble, 1.40)
      else maxRed

  private def selectNextMmrWinner(
      preCapped: Array[MmrNode],
      selectedNodes: ArrayBuffer[MmrNode],
      slateAnchorPicks: Int,
      slateOtherPicks: mutable.HashMap[String, Int],
      totalAnchorPicks: Int,
      totalCreatorPicks: mutable.HashMap[String, Int],
      lambda: Double,
      diversity: Double
  )(using scorer: SymmetricScorer[TagWeightVector]): Int =
    val compareStart = math.max(selectedNodes.length - 24, 0)
    var bestIdx = -1
    var bestMmr = Double.NegativeInfinity
    var i = 0
    while i < preCapped.length do
      val cand = preCapped(i)
      if !cand.selected && !exceedsSlateCap(cand, slateAnchorPicks, slateOtherPicks) then
        val maxRed = computeCandidateRedundancy(
          cand = cand,
          selectedNodes = selectedNodes,
          compareStart = compareStart,
          totalAnchorPicks = totalAnchorPicks,
          totalCreatorPicks = totalCreatorPicks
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
    if candCount == 0 then new Array[Int](0)
    else
      val seriesOut = new ArrayBuffer[Int](candCount)
      val poolIndices = new ArrayBuffer[Int](candCount)
      var ci = 0
      while ci < candCount do
        val bIdx = candidateIndices(ci)
        if isSeriesAtBatchIdx(bIdx) then seriesOut += bIdx
        else poolIndices += bIdx
        ci += 1

      if poolIndices.isEmpty then seriesOut.toArray
      else
        val poolSize = poolIndices.length
        val nodes = new Array[MmrNode](poolSize)
        var pi = 0
        while pi < poolSize do
          val bIdx = poolIndices(pi)
          val relRaw = evaluateCandidateAt(
            plan = plan,
            batch = batch,
            idx = bIdx,
            rejectAvoided = false,
            isSeriesMatch = false,
            isBehavioralSeed = isBehavioralSeedAtBatchIdx(bIdx)
          ) match
            case RelevanceDecision.RejectedAvoided              => 0.0
            case RelevanceDecision.Accepted(_, score, _)        => score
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

        val targetLimit = math.max(mmrWindow, 24)
        val preCapped = applyPreMmrCreatorCaps(nodes, targetLimit)
        val selectedNodes = new ArrayBuffer[MmrNode](preCapped.length)
        val totalCreatorPicks = new mutable.HashMap[String, Int]()
        var totalAnchorPicks = 0
        var slateAnchorPicks = 0
        val slateOtherPicks = new mutable.HashMap[String, Int]()
        val safeLambda =
          if java.lang.Double.isNaN(lambda) then OnlineMmrLambda
          else SoaGuards.clampDouble(lambda, 0.0, 1.0)
        val diversity = SoaGuards.clampDouble(1.0 - safeLambda, 0.0, 1.0)

        boundary:
          var step = 0
          while step < preCapped.length do
            if step > 0 && step % SlateWindowSize == 0 then
              slateAnchorPicks = 0
              slateOtherPicks.clear()
            val bestIdx = selectNextMmrWinner(
              preCapped = preCapped,
              selectedNodes = selectedNodes,
              slateAnchorPicks = slateAnchorPicks,
              slateOtherPicks = slateOtherPicks,
              totalAnchorPicks = totalAnchorPicks,
              totalCreatorPicks = totalCreatorPicks,
              lambda = safeLambda,
              diversity = diversity
            )
            if bestIdx < 0 then break()
            val winner = preCapped(bestIdx)
            winner.selected = true
            selectedNodes += winner
            if winner.isAnchorCreator then
              totalAnchorPicks += 1
              slateAnchorPicks += 1
            else
              winner.creatorKey.foreach { ck =>
                totalCreatorPicks.update(ck, totalCreatorPicks.getOrElse(ck, 0) + 1)
                slateOtherPicks.update(ck, slateOtherPicks.getOrElse(ck, 0) + 1)
              }
            seriesOut += winner.batchIndex
            step += 1

        seriesOut.toArray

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
    if n == 0 then new Array[Int](0)
    else
      val allIndices = IArray.tabulate(n)(identity)
      rerankIndicesWithMmr(
        plan = plan,
        batch = batch,
        candidateIndices = allIndices,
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
    if n == 0 then new Array[Int](0)
    else
      val seen = new mutable.HashSet[Int]()
      var si = 0
      while si < initialSeenIds.length do
        val _ = seen.add(initialSeenIds(si))
        si += 1

      val sourceId = plan.sourceGalleryId.raw
      val scored = new ArrayBuffer[RankedEntry](n)
      var i = 0
      while i < n do
        val gid = batch.ids(i)
        if gid > 0 && gid != sourceId && !seen.contains(gid) then
          val isSeries = seriesFlags(i)
          val decision = evaluateCandidateAt(
            plan = plan,
            batch = batch,
            idx = i,
            rejectAvoided = removeAvoided,
            isSeriesMatch = isSeries,
            isBehavioralSeed = behavioralSeedFlags(i)
          )
          decision match
            case RelevanceDecision.RejectedAvoided => ()
            case RelevanceDecision.Accepted(_, score, _) =>
              val _ = seen.add(gid)
              scored += new RankedEntry(i, score, isSeries, i)
            case RelevanceDecision.BelowRelevanceThreshold(score, _) =>
              if !enforceRelevanceGate then
                val _ = seen.add(gid)
                scored += new RankedEntry(i, score, isSeries, i)
        i += 1

      val arr = scored.toArray
      if arr.length > 1 then Arrays.sort(arr, RankedEntryComparator)
      val out = new Array[Int](arr.length)
      var j = 0
      while j < arr.length do
        out(j) = arr(j).batchIndex
        j += 1
      out
