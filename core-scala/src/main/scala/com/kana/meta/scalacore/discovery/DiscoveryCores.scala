package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{CharScan, MutExt, SoaGuards}
import MutExt.*
import java.util.{ArrayList, Arrays, Comparator, HashMap, HashSet, LinkedHashMap, LinkedHashSet}
import scala.annotation.switch

final class OtherVersionsVerifyResult(
    val rankedBatchIndices: Array[Int],
    val confidences: Array[Double],
    val pageDeltas: Array[Int],
    val isLocalFlags: Array[Boolean],
    val badges: Array[Array[String]]
)

final class OfflinePreclassifyResult(
    val verified: OtherVersionsVerifyResult,
    val retainedBatchIndices: Array[Int]
)

final class FallbackCreatorSearch(
    val query: String,
    val label: String
)

final class BlendedEntryItem(
    val batchIndex: Int,
    val isOffline: Boolean,
    val isSeries: Boolean,
    val relationBadge: String,
    val isAvoided: Boolean
)

final class BlendedComputeResult(
    val anchorId: Int,
    val hasExpandedOnline: Boolean,
    val seriesEntries: IArray[BlendedEntryItem],
    val nonSeriesEntries: IArray[BlendedEntryItem],
    val offlineOnlyEntries: IArray[BlendedEntryItem],
    val onlineOnlyEntries: IArray[BlendedEntryItem],
    val rawOnlinePoolIndices: Array[Int]
)

final class BlendedOnlineDedupResult(
    val blendedIndices: Array[Int],
    val onlineIndices: Array[Int]
)

/*
 * Zero-regex, zero-scala.collection Scala 3.9.0 engine with 100% behavioral
 * parity with com.kana.meta.data.sync.OtherVersionsCoreEngine operating
 * directly over GalleryBatch SoA arrays.
 */
object OtherVersionsCore:

  final val MinConfidenceFloor: Double = 0.55

  private final class CreatorTagHit(
      val typeId: Int,
      val rawName: String,
      val globalCount: Int
  )

  private final class RankedEdition(
      val batchIndex: Int,
      val galleryId: Int,
      val confidence: Double,
      val pageDelta: Int,
      val isLocal: Boolean,
      val badges: Array[String]
  )

  private val RankedEditionComparator: Comparator[RankedEdition] =
    (a: RankedEdition, b: RankedEdition) =>
      val aScore = a.confidence + (if a.isLocal then 0.04 else 0.0)
      val bScore = b.confidence + (if b.isLocal then 0.04 else 0.0)
      val scCmp = java.lang.Double.compare(bScore, aScore)
      if scCmp != 0 then scCmp
      else
        val pdCmp = Integer.compare(a.pageDelta, b.pageDelta)
        if pdCmp != 0 then pdCmp else Integer.compare(b.galleryId, a.galleryId)

  private val EmptyVerifyResult: OtherVersionsVerifyResult = new OtherVersionsVerifyResult(
    rankedBatchIndices = SoaGuards.EmptyInts,
    confidences = SoaGuards.EmptyDoubles,
    pageDeltas = SoaGuards.EmptyInts,
    isLocalFlags = SoaGuards.EmptyBooleans,
    badges = new Array[Array[String]](0)
  )

  private val EmptyFallbackSearch: FallbackCreatorSearch = new FallbackCreatorSearch(null, null)

  private[discovery] def dedupKeyNonEmpty(gid: Int, folderPath: String): String =
    if gid > 0 then "id:" + gid
    else
      val folder = CharScan.nonNull(folderPath)
      if folder.isEmpty then null else "p:" + folder

  private[discovery] def dedupKeyBatch(batch: GalleryBatch, idx: Int): String =
    val gid = batch.ids(idx)
    if gid > 0 then "id:" + gid
    else
      val lp = CharScan.nonNull(batch.folderPathAt(idx))
      if !CharScan.isBlank(lp) then "p:" + lp else null

  private[discovery] def isSameAsAnchor(
      anchorId: Int,
      anchorFolder: String,
      anchorHasFolder: Boolean,
      candId: Int,
      candFolder: String
  ): Boolean =
    (anchorId > 0 && candId == anchorId) || (anchorHasFolder && candFolder == anchorFolder)

  private[discovery] def buildPositiveIntSet(src: IArray[Int], skipValue: Int): HashSet[java.lang.Integer] =
    val set = new HashSet[java.lang.Integer](Math.max(src.length * 2, 8))
    var i = 0
    while i < src.length do
      val id = src(i)
      if id > 0 && id != skipValue then set.addUnit(java.lang.Integer.valueOf(id))
      i += 1
    set

  private def mapValuesToIntArray(map: LinkedHashMap[String, java.lang.Integer]): Array[Int] =
    val n = map.size()
    if n == 0 then SoaGuards.EmptyInts
    else
      val out = new Array[Int](n)
      val iter = map.values().iterator()
      var k = 0
      while iter.hasNext() do
        out(k) = iter.next().intValue()
        k += 1
      out

  def hasAllCoreLanguages(
      anchorLanguage: GalleryLanguage,
      versionLangOrdinals: IArray[Byte]
  ): Boolean =
    var hasJp = false
    var hasEn = false
    var hasCn = false

    def mark(lang: GalleryLanguage): Unit =
      lang match
        case GalleryLanguage.Japanese                      => hasJp = true
        case GalleryLanguage.English                       => hasEn = true
        case GalleryLanguage.Chinese                       => hasCn = true
        case GalleryLanguage.All | GalleryLanguage.Unknown => ()

    mark(anchorLanguage)
    var i = 0
    while i < versionLangOrdinals.length && !(hasJp && hasEn && hasCn) do
      mark(GalleryLanguage.fromOrdinalSafe(versionLangOrdinals(i).toInt))
      i += 1
    hasJp && hasEn && hasCn

  private def findPrimaryCreator(
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      creatorGlobalCounts: IArray[Int]
  ): CreatorTagHit =
    var firstGroup: CreatorTagHit = null
    var i = 0
    val n = tagNames.length
    while i < n do
      val rawName = CharScan.nonNull(tagNames(i))
      if !CharScan.isBlank(rawName) then
        val gCount = if i < creatorGlobalCounts.length then creatorGlobalCounts(i) else 0
        (tagTypeIds(i).toInt: @switch) match
          case DiscoveryTagConstants.TagTypeArtist =>
            return new CreatorTagHit(DiscoveryTagConstants.TagTypeArtist, rawName, gCount)
          case DiscoveryTagConstants.TagTypeGroup =>
            if firstGroup == null then
              firstGroup = new CreatorTagHit(DiscoveryTagConstants.TagTypeGroup, rawName, gCount)
          case _ => ()
      i += 1
    firstGroup

  private def findNonOriginalParody(
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String]
  ): String =
    var i = 0
    val n = tagNames.length
    while i < n do
      if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeParody then
        val rawName = CharScan.nonNull(tagNames(i))
        if !rawName.equalsIgnoreCase("original") then return rawName
      i += 1
    null

  private def formatQuotedStemQuery(
      rawStem: String,
      creatorClause: String,
      pageBandClause: String
  ): String =
    val cleaned = CharScan.trim(rawStem.replace('"', ' '))
    if cleaned.isEmpty then null
    else
      val quoted = "\"" + cleaned + "\""
      if creatorClause != null then quoted + " " + creatorClause
      else if pageBandClause != null then quoted + " " + pageBandClause
      else quoted

  private def extractJpQueryStem(titleJp: String): String =
    val safeJp = CharScan.nonNull(titleJp)
    if CharScan.isBlank(safeJp) then ""
    else
      val ser = SeriesStemEngine.extractSeriesStemAndPart(safeJp)
      if ser.cjkCount >= 2 || ser.alnumCount >= 4 then CharScan.trim(ser.queryStem)
      else
        val ver = SeriesStemEngine.extractVersionKey(safeJp)
        if ver.cjkCount >= 2 || ver.alnumCount >= 4 then CharScan.trim(ver.queryStem)
        else ""

  def buildDualAnchorQueries(
      titleJp: String,
      titlePretty: String,
      titleEn: String,
      pageCount: Int,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      creatorGlobalCounts: IArray[Int]
  ): Array[String] =
    SoaGuards.requireLength("tagNames", tagNames.length, tagTypeIds.length)
    SoaGuards.requireLength("creatorGlobalCounts", creatorGlobalCounts.length, tagTypeIds.length)

    val queries = new LinkedHashSet[String]()
    val primaryCreator = findPrimaryCreator(tagTypeIds, tagNames, creatorGlobalCounts)
    val creatorClause =
      if primaryCreator != null then
        RelatedPlannerEngine.formatQueryTag(primaryCreator.typeId, primaryCreator.rawName, avoided = false)
      else null
    val pageBandClause =
      if pageCount > 0 then
        val tol = Math.max(8, (pageCount * 20) / 100)
        val lo = Math.max(pageCount - tol, 1)
        val hi = pageCount + tol
        "pages:>=" + lo + " pages:<=" + hi
      else null

    val jpStemForQuery = extractJpQueryStem(titleJp)
    if !CharScan.isBlank(jpStemForQuery) then
      val q = formatQuotedStemQuery(jpStemForQuery, creatorClause, pageBandClause)
      if q != null then queries.addUnit(q)

    val romajiStemForQuery = CharScan.trim(
      SeriesStemEngine.extractPreferredRomajiQueryStem(titleEn, titlePretty)
    )
    if !CharScan.isBlank(romajiStemForQuery) && !romajiStemForQuery.equalsIgnoreCase(jpStemForQuery) then
      val q = formatQuotedStemQuery(romajiStemForQuery, creatorClause, pageBandClause)
      if q != null then queries.addUnit(q)

    if queries.size() < 2 && primaryCreator != null && pageBandClause != null then
      val parodyName =
        if primaryCreator.globalCount >= 140 then findNonOriginalParody(tagTypeIds, tagNames)
        else null
      val structuralQuery =
        if parodyName != null then
          val pTag = RelatedPlannerEngine.formatQueryTag(DiscoveryTagConstants.TagTypeParody, parodyName, avoided = false)
          creatorClause + " " + pTag + " " + pageBandClause
        else creatorClause + " " + pageBandClause
      queries.addUnit(structuralQuery)

    val outLen = Math.min(2, queries.size())
    if outLen == 0 then return SoaGuards.EmptyStrings
    val out = new Array[String](outLen)
    val iter = queries.iterator()
    var idx = 0
    while idx < outLen && iter.hasNext() do
      out(idx) = iter.next()
      idx += 1
    out

  def buildFallbackCreatorSearch(
      titleJp: String,
      titlePretty: String,
      titleEn: String,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String]
  ): FallbackCreatorSearch =
    SoaGuards.requireLength("tagNames", tagNames.length, tagTypeIds.length)
    val creator = findPrimaryCreator(tagTypeIds, tagNames, SoaGuards.EmptyIInts)
    if creator != null then
      return new FallbackCreatorSearch(
        query = RelatedPlannerEngine.formatQueryTag(creator.typeId, creator.rawName, avoided = false),
        label = "Search all by " + creator.rawName
      )
    val romajiStem = CharScan.trim(
      SeriesStemEngine.extractPreferredRomajiQueryStem(titleEn, titlePretty).replace('"', ' ')
    )
    if romajiStem.length >= 3 then
      return new FallbackCreatorSearch("\"" + romajiStem + "\"", "Search title on nhentai")
    val src =
      if !CharScan.isBlank(titleJp) then titleJp
      else if !CharScan.isBlank(titlePretty) then titlePretty
      else CharScan.nonNull(titleEn)
    val jpStem = CharScan.trim(SeriesStemEngine.extractVersionKey(src).queryStem.replace('"', ' '))
    if jpStem.length >= 3 then new FallbackCreatorSearch("\"" + jpStem + "\"", "Search title on nhentai")
    else EmptyFallbackSearch

  private def hasTranslatedLanguageTag(
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagStart: Int,
      tagEnd: Int
  ): Boolean =
    var i = tagStart
    while i < tagEnd do
      if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeLanguage &&
        CharScan.nonNull(tagNames(i)).equalsIgnoreCase("translated")
      then return true
      i += 1
    false

  def buildVersionBadges(
      language: GalleryLanguage,
      titleJp: String,
      titleEn: String,
      fallbackTitle: String,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagStart: Int,
      tagEnd: Int,
      isLocal: Boolean
  ): Array[String] =
    val out = new ArrayList[String](5)
    language match
      case GalleryLanguage.Japanese =>
        val isTranslated = hasTranslatedLanguageTag(tagTypeIds, tagNames, tagStart, tagEnd)
        out.addUnit(if !isTranslated then "Japanese Raw" else "Japanese")
      case GalleryLanguage.Chinese =>
        out.addUnit("Chinese")
      case GalleryLanguage.English =>
        out.addUnit("English")
      case GalleryLanguage.All | GalleryLanguage.Unknown => ()

    if SeriesStemEngine.hasUncensoredMarker(
        titleJapanese = titleJp,
        titleEnglish = titleEn,
        fallbackTitle = fallbackTitle,
        tagTypeIds = tagTypeIds,
        tagNames = tagNames,
        tagStart = tagStart,
        tagEnd = tagEnd
      )
    then out.addUnit("Uncensored")

    if SeriesStemEngine.hasColorizedMarker(
        titleJapanese = titleJp,
        titleEnglish = titleEn,
        fallbackTitle = fallbackTitle,
        tagTypeIds = tagTypeIds,
        tagNames = tagNames,
        tagStart = tagStart,
        tagEnd = tagEnd
      )
    then out.addUnit("Full Color")

    if isLocal then out.addUnit("In Library")
    if out.isEmpty() then SoaGuards.EmptyStrings
    else out.toArray(new Array[String](out.size()))

  def buildVersionBadgesAt(batch: GalleryBatch, idx: Int, isLocal: Boolean): Array[String] =
    buildVersionBadges(
      language = batch.languageAt(idx),
      titleJp = batch.titleJp(idx),
      titleEn = batch.titleEn(idx),
      fallbackTitle = batch.fallbackTitle(idx),
      tagTypeIds = batch.tagTypeIds,
      tagNames = batch.tagNames,
      tagStart = batch.tagStart(idx),
      tagEnd = batch.tagEnd(idx),
      isLocal = isLocal
    )

  private def upsertDedupIndex(
      deduped: LinkedHashMap[String, java.lang.Integer],
      key: String,
      idx: Int,
      candTags: Int,
      candLocal: Boolean,
      prevTags: Int,
      prevLocal: Boolean
  ): Unit =
    if candTags > prevTags || (candLocal && !prevLocal) then
      deduped.putUnit(key, java.lang.Integer.valueOf(idx))

  /*
   * Deduplicates candidate batch indices in [startIdx, endIdx) against the anchor
   * and by id/folderPath key, preferring richer tag lists or local entries.
   */
  def deduplicateAndEnrichIndicesRange(
      batch: GalleryBatch,
      anchorIdx: Int,
      startIdx: Int,
      endIdx: Int
  ): Array[Int] =
    if anchorIdx < 0 || anchorIdx >= batch.count then
      throw new IllegalArgumentException(
        "anchorIdx " + anchorIdx + " out of bounds for GalleryBatch count " + batch.count
      )
    if startIdx >= endIdx then return SoaGuards.EmptyInts

    val anchorId = batch.ids(anchorIdx)
    val anchorFolder = CharScan.nonNull(batch.folderPathAt(anchorIdx))
    val anchorHasFolder = !CharScan.isBlank(anchorFolder)
    val deduped = new LinkedHashMap[String, java.lang.Integer]()

    var idx = startIdx
    while idx < endIdx do
      val candId = batch.ids(idx)
      val candFolder = CharScan.nonNull(batch.folderPathAt(idx))
      val key =
        if idx == anchorIdx || isSameAsAnchor(anchorId, anchorFolder, anchorHasFolder, candId, candFolder) then null
        else dedupKeyNonEmpty(candId, candFolder)
      if key != null then
        val prevBoxed = deduped.get(key)
        if prevBoxed == null then deduped.putUnit(key, java.lang.Integer.valueOf(idx))
        else
          val prevIdx = prevBoxed.intValue()
          upsertDedupIndex(
            deduped,
            key,
            idx,
            batch.tagEnd(idx) - batch.tagStart(idx),
            batch.isLocalAt(idx),
            batch.tagEnd(prevIdx) - batch.tagStart(prevIdx),
            batch.isLocalAt(prevIdx)
          )
      idx += 1

    mapValuesToIntArray(deduped)

  def deduplicateAndEnrichIndices(batch: GalleryBatch, anchorIdx: Int): Array[Int] =
    deduplicateAndEnrichIndicesRange(batch, anchorIdx, 0, batch.count)

  def deduplicateOtherVersionIndicesSlim(
      anchorId: Int,
      anchorFolder: String,
      ids: IArray[Int],
      folderPaths: IArray[String],
      isLocalFlags: IArray[Boolean],
      tagCounts: IArray[Int]
  ): Array[Int] =
    val n = ids.length
    SoaGuards.requireLength("folderPaths", folderPaths.length, n)
    SoaGuards.requireLength("isLocalFlags", isLocalFlags.length, n)
    SoaGuards.requireLength("tagCounts", tagCounts.length, n)
    if n == 0 then return SoaGuards.EmptyInts

    val safeAnchorFolder = CharScan.nonNull(anchorFolder)
    val anchorHasFolder = !CharScan.isBlank(safeAnchorFolder)
    val deduped = new LinkedHashMap[String, java.lang.Integer]()

    var idx = 0
    while idx < n do
      val candId = ids(idx)
      val candFolder = CharScan.nonNull(folderPaths(idx))
      val key =
        if isSameAsAnchor(anchorId, safeAnchorFolder, anchorHasFolder, candId, candFolder) then null
        else dedupKeyNonEmpty(candId, candFolder)
      if key != null then
        val prevBoxed = deduped.get(key)
        if prevBoxed == null then deduped.putUnit(key, java.lang.Integer.valueOf(idx))
        else
          val prevIdx = prevBoxed.intValue()
          upsertDedupIndex(deduped, key, idx, tagCounts(idx), isLocalFlags(idx), tagCounts(prevIdx), isLocalFlags(prevIdx))
      idx += 1

    mapValuesToIntArray(deduped)

  private def insertRankedEdition(
      batch: GalleryBatch,
      bIdx: Int,
      conf: Double,
      anchorPages: Int,
      localIdSet: HashSet[java.lang.Integer],
      bestByKey: LinkedHashMap[String, RankedEdition]
  ): Unit =
    val gid = batch.ids(bIdx)
    val folder = CharScan.nonNull(batch.folderPathAt(bIdx))
    val key = if gid > 0 then "id:" + gid else "p:" + folder
    val isLocal = batch.isLocalAt(bIdx) || (gid > 0 && localIdSet.contains(java.lang.Integer.valueOf(gid)))
    val candPages = batch.pageCountAt(bIdx).raw
    val pageDelta = if anchorPages > 0 && candPages > 0 then Math.abs(candPages - anchorPages) else 0
    val ranked = new RankedEdition(
      batchIndex = bIdx,
      galleryId = gid,
      confidence = conf,
      pageDelta = pageDelta,
      isLocal = isLocal,
      badges = buildVersionBadgesAt(batch, bIdx, isLocal)
    )
    val prev = bestByKey.get(key)
    if prev == null || ranked.confidence > prev.confidence || (ranked.isLocal && !prev.isLocal) then
      bestByKey.putUnit(key, ranked)

  private def finalizeRankedEditions(
      bestByKey: LinkedHashMap[String, RankedEdition]
  ): OtherVersionsVerifyResult =
    val count = bestByKey.size()
    if count == 0 then return EmptyVerifyResult
    val arr = bestByKey.values().toArray(new Array[RankedEdition](count))
    if count > 1 then Arrays.sort(arr, RankedEditionComparator)

    val outIndices = new Array[Int](count)
    val outConfs = new Array[Double](count)
    val outDeltas = new Array[Int](count)
    val outLocal = new Array[Boolean](count)
    val outBadges = new Array[Array[String]](count)
    var j = 0
    while j < count do
      val item = arr(j)
      outIndices(j) = item.batchIndex
      outConfs(j) = item.confidence
      outDeltas(j) = item.pageDelta
      outLocal(j) = item.isLocal
      outBadges(j) = item.badges
      j += 1
    new OtherVersionsVerifyResult(outIndices, outConfs, outDeltas, outLocal, outBadges)

  def rankSameWorkEditions(
      anchorPages: Int,
      confidences: IArray[Double],
      localLibraryIds: IArray[Int],
      batch: GalleryBatch
  ): OtherVersionsVerifyResult =
    val n = batch.count
    SoaGuards.requireLength("confidences", confidences.length, n)
    if n == 0 then return EmptyVerifyResult
    val localIdSet = buildPositiveIntSet(localLibraryIds, 0)
    val bestByKey = new LinkedHashMap[String, RankedEdition]()
    var i = 0
    while i < n do
      val conf = confidences(i)
      if conf >= MinConfidenceFloor then
        insertRankedEdition(batch, i, conf, anchorPages, localIdSet, bestByKey)
      i += 1
    finalizeRankedEditions(bestByKey)

  private def rankSameWorkEditions(
      batch: GalleryBatch,
      anchorIdx: Int,
      poolBatchIndices: Array[Int],
      sameWorkEditions: IArray[ClassifiedIndex],
      localIdSet: HashSet[java.lang.Integer]
  ): OtherVersionsVerifyResult =
    if sameWorkEditions.length == 0 then return EmptyVerifyResult
    val anchorPages = batch.pageCountAt(anchorIdx).raw
    val bestByKey = new LinkedHashMap[String, RankedEdition]()
    var i = 0
    while i < sameWorkEditions.length do
      val entry = sameWorkEditions(i)
      val conf = entry.classification.confidence.raw
      if conf >= MinConfidenceFloor then
        insertRankedEdition(batch, poolBatchIndices(entry.batchIndex), conf, anchorPages, localIdSet, bestByKey)
      i += 1
    finalizeRankedEditions(bestByKey)

  private def buildPoolProfiles(batch: GalleryBatch, poolIndices: Array[Int]): IArray[WorkProfile] =
    val arr = new Array[WorkProfile](poolIndices.length)
    var i = 0
    while i < poolIndices.length do
      arr(i) = WorkRelationEngine.buildProfile(batch, poolIndices(i))
      i += 1
    IArray.unsafeFromArray(arr)

  def verifyAndRankCandidates(
      batch: GalleryBatch,
      anchorIdx: Int,
      localLibraryIds: IArray[Int]
  ): OtherVersionsVerifyResult =
    val poolIndices = deduplicateAndEnrichIndices(batch, anchorIdx)
    if poolIndices.length == 0 then return EmptyVerifyResult
    val anchorProfile = WorkRelationEngine.buildProfile(batch, anchorIdx)
    val classified = WorkRelationEngine.classifyPoolFromProfiles(
      anchorProfile = anchorProfile,
      candidateProfiles = buildPoolProfiles(batch, poolIndices)
    )
    rankSameWorkEditions(batch, anchorIdx, poolIndices, classified.sameWorkEditions, buildPositiveIntSet(localLibraryIds, 0))

  private def sharesLowerCreator(
      batch: GalleryBatch,
      idx: Int,
      anchorCreators: HashSet[String]
  ): Boolean =
    var ti = batch.tagStart(idx)
    val tEnd = batch.tagEnd(idx)
    while ti < tEnd do
      val tid = batch.tagTypeIds(ti).toInt
      if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
        val low = CharScan.trimLowerRoot(batch.tagNames(ti))
        if !low.isEmpty && anchorCreators.contains(low) then return true
      ti += 1
    false

  private def retainBatchIdx(
      batch: GalleryBatch,
      bIdx: Int,
      retainedByKey: LinkedHashMap[String, java.lang.Integer]
  ): Unit =
    val k = dedupKeyNonEmpty(batch.ids(bIdx), batch.folderPathAt(bIdx))
    if k != null && !retainedByKey.containsKey(k) then
      retainedByKey.putUnit(k, java.lang.Integer.valueOf(bIdx))

  private def retainSameCreatorDistinctWorks(
      batch: GalleryBatch,
      poolIndices: Array[Int],
      distinctWorks: IArray[ClassifiedIndex],
      retainedByKey: LinkedHashMap[String, java.lang.Integer]
  ): Unit =
    val anchorCreators = new HashSet[String]()
    var ati = batch.tagStart(0)
    val atEnd = batch.tagEnd(0)
    while ati < atEnd do
      val tid = batch.tagTypeIds(ati).toInt
      if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
        val low = CharScan.trimLowerRoot(batch.tagNames(ati))
        if !low.isEmpty then anchorCreators.addUnit(low)
      ati += 1
    if anchorCreators.isEmpty() then return
    var di = 0
    while di < distinctWorks.length do
      val bIdx = poolIndices(distinctWorks(di).batchIndex)
      if sharesLowerCreator(batch, bIdx, anchorCreators) then retainBatchIdx(batch, bIdx, retainedByKey)
      di += 1

  /*
   * Single-crossing offline preclassification over a GalleryBatch laid out as:
   *   [0]                         = anchor
   *   [1, 1 + offlineCount)       = offlineCandidates (already enriched)
   *   [1 + offlineCount, count)   = extraOnlineSeeds
   */
  def classifyOfflineCandidatesOnce(
      batch: GalleryBatch,
      offlineCount: Int,
      localLibraryIds: IArray[Int]
  ): OfflinePreclassifyResult =
    if batch.count < 1 then
      throw new IllegalArgumentException("GalleryBatch must contain at least the anchor at index 0")
    if offlineCount < 0 || 1 + offlineCount > batch.count then
      throw new IllegalArgumentException(
        "Invalid offlineCount " + offlineCount + " for GalleryBatch count " + batch.count
      )

    val extraStart = 1 + offlineCount
    val poolIndices = deduplicateAndEnrichIndicesRange(batch, anchorIdx = 0, startIdx = 1, endIdx = extraStart)
    if poolIndices.length == 0 then
      val extraLen = batch.count - extraStart
      val retainedSeeds =
        if extraLen <= 0 then SoaGuards.EmptyInts
        else
          val arr = new Array[Int](extraLen)
          var k = 0
          while k < extraLen do
            arr(k) = extraStart + k
            k += 1
          arr
      return new OfflinePreclassifyResult(EmptyVerifyResult, retainedSeeds)

    val anchorProfile = WorkRelationEngine.buildProfile(batch, 0)
    val classified = WorkRelationEngine.classifyPoolFromProfiles(
      anchorProfile = anchorProfile,
      candidateProfiles = buildPoolProfiles(batch, poolIndices)
    )
    val verified = rankSameWorkEditions(batch, 0, poolIndices, classified.sameWorkEditions, buildPositiveIntSet(localLibraryIds, 0))

    val retainedByKey = new LinkedHashMap[String, java.lang.Integer]()
    var ei = 0
    while ei < classified.sameWorkEditions.length do
      retainBatchIdx(batch, poolIndices(classified.sameWorkEditions(ei).batchIndex), retainedByKey)
      ei += 1
    var si = 0
    while si < classified.seriesSiblings.length do
      retainBatchIdx(batch, poolIndices(classified.seriesSiblings(si).batchIndex), retainedByKey)
      si += 1
    if !classified.clusterHasThreePartSignal then
      retainSameCreatorDistinctWorks(batch, poolIndices, classified.distinctWorks, retainedByKey)
    var seedIdx = extraStart
    while seedIdx < batch.count do
      retainBatchIdx(batch, seedIdx, retainedByKey)
      seedIdx += 1

    new OfflinePreclassifyResult(verified, mapValuesToIntArray(retainedByKey))

/*
 * Zero-regex, zero-scala.collection Scala 3.9.0 engine with 100% behavioral
 * parity with com.kana.meta.data.sync.RelatedBlendedCoreEngine. Keeps
 * WorkProfile reuse, 3-part cluster detection, edition deduplication, series
 * ordering, and double-MMR completely internal to Scala across one crossing.
 */
object RelatedBlendedCore:

  final val DetailPreviewMinItems: Int = 8
  final val DetailSeriesExpandMinItems: Int = 3

  private val EmptyBlendedEntries: IArray[BlendedEntryItem] =
    IArray.unsafeFromArray(new Array[BlendedEntryItem](0))

  private final class TaggedSeriesCandidate(
      val batchIdx: Int,
      val isOffline: Boolean
  )

  private final class DeduplicatedEditions(
      val blendedIndices: IArray[Int],
      val onlineIndices: IArray[Int]
  )

  private final class OnlineClusterRep(
      val repProfile: WorkProfile,
      val members: ArrayList[java.lang.Integer]
  )

  private final class OrderedOnlineItem(
      val earliestOrder: Int,
      val batchIdx: Int
  )

  private final class SeriesCandidateSlot(
      val batchIdx: Int,
      val galleryId: Int,
      val folderPath: String,
      val language: GalleryLanguage,
      val profile: WorkProfile,
      val isOffline: Boolean,
      val isAvoided: Boolean,
      val hasPartNumber: Boolean,
      val partNumber: Int,
      val confidence: Double
  )

  private val OrderedOnlineComparator: Comparator[OrderedOnlineItem] =
    (a: OrderedOnlineItem, b: OrderedOnlineItem) => Integer.compare(a.earliestOrder, b.earliestOrder)

  private val NumberedSlotComparator: Comparator[SeriesCandidateSlot] =
    (a: SeriesCandidateSlot, b: SeriesCandidateSlot) =>
      val ap = if a.hasPartNumber then a.partNumber else Int.MaxValue
      val bp = if b.hasPartNumber then b.partNumber else Int.MaxValue
      Integer.compare(ap, bp)

  private val UnnumberedSlotComparator: Comparator[SeriesCandidateSlot] =
    (a: SeriesCandidateSlot, b: SeriesCandidateSlot) => Integer.compare(a.galleryId, b.galleryId)

  private inline def isConcreteLanguage(lang: GalleryLanguage): Boolean =
    lang != GalleryLanguage.All && lang != GalleryLanguage.Unknown

  private def buildCachedProfiles(batch: GalleryBatch, startIdx: Int): Array[WorkProfile] =
    val profiles = new Array[WorkProfile](batch.count)
    val byKey = new HashMap[String, WorkProfile]()
    var i = startIdx
    while i < batch.count do
      val key = OtherVersionsCore.dedupKeyBatch(batch, i)
      val prof =
        if key == null then WorkRelationEngine.buildProfile(batch, i)
        else
          val cached = byKey.get(key)
          if cached != null then cached
          else
            val built = WorkRelationEngine.buildProfile(batch, i)
            byKey.putUnit(key, built)
            built
      profiles(i) = prof
      i += 1
    profiles

  def selectCombinedOnlineRawIndices(anchorId: Int, allIds: IArray[Int]): Array[Int] =
    val n = allIds.length
    if n == 0 then return SoaGuards.EmptyInts
    val seen = new HashSet[java.lang.Integer](Math.max(n * 2, 8))
    val out = new Array[Int](n)
    var outLen = 0
    var i = 0
    while i < n do
      val gid = allIds(i)
      if gid > 0 && gid != anchorId && seen.add(java.lang.Integer.valueOf(gid)) then
        out(outLen) = i
        outLen += 1
      i += 1
    if outLen == 0 then SoaGuards.EmptyInts
    else if outLen == n then out
    else Arrays.copyOf(out, outLen)

  def deduplicateBlendedAndOnlineEditionsBatch(
      batch: GalleryBatch,
      blendedCount: Int,
      preferredLanguage: GalleryLanguage,
      offlineIds: IArray[Int]
  ): BlendedOnlineDedupResult =
    if blendedCount < 0 || blendedCount > batch.count then
      throw new IllegalArgumentException(
        "Invalid blendedCount " + blendedCount + " for GalleryBatch count " + batch.count
      )
    val onlineCount = batch.count - blendedCount
    val blendedIdxArr = new Array[Int](blendedCount)
    var bi = 0
    while bi < blendedCount do
      blendedIdxArr(bi) = bi
      bi += 1
    val onlineIdxArr = new Array[Int](onlineCount)
    var oi = 0
    while oi < onlineCount do
      onlineIdxArr(oi) = blendedCount + oi
      oi += 1

    val offlineIdSet = OtherVersionsCore.buildPositiveIntSet(offlineIds, 0)
    val profilesByBatchIdx = buildCachedProfiles(batch, 0)
    val dedup = deduplicateBlendedAndOnlineEditions(
      batch = batch,
      blendedIndices = IArray.unsafeFromArray(blendedIdxArr),
      onlineIndices = IArray.unsafeFromArray(onlineIdxArr),
      preferredLanguage = preferredLanguage,
      offlineIds = offlineIdSet,
      profilesByBatchIdx = profilesByBatchIdx
    )

    val bLen = dedup.blendedIndices.length
    val bOut =
      if bLen == 0 then SoaGuards.EmptyInts
      else
        val arr = new Array[Int](bLen)
        var k = 0
        while k < bLen do
          arr(k) = dedup.blendedIndices(k)
          k += 1
        arr
    val oLen = dedup.onlineIndices.length
    val oOut =
      if oLen == 0 then SoaGuards.EmptyInts
      else
        val arr = new Array[Int](oLen)
        var m = 0
        while m < oLen do
          arr(m) = dedup.onlineIndices(m) - blendedCount
          m += 1
        arr
    new BlendedOnlineDedupResult(bOut, oOut)

  def shouldIdleExpandDetail(
      batch: GalleryBatch,
      hasExpandedOnline: Boolean,
      allBlendedCount: Int,
      seriesCount: Int
  ): Boolean =
    if batch.count < 1 then
      throw new IllegalArgumentException("GalleryBatch must contain at least the anchor at index 0")
    if batch.ids(0) <= 0 || hasExpandedOnline then false
    else if allBlendedCount < DetailPreviewMinItems then true
    else
      val distinctCross = RelatedPlannerEngine.countDistinctCrossArtistsInRange(
        batch = batch,
        anchorIdx = 0,
        startIdx = 1,
        endIdx = batch.count
      )
      if distinctCross < 6 then true
      else seriesCount < DetailSeriesExpandMinItems && SeriesStemEngine.looksLikeNumberedSeriesWorkAt(batch, 0)

  private def editionPreferenceScore(
      batch: GalleryBatch,
      idx: Int,
      hasPrefLang: Boolean,
      preferredLanguage: GalleryLanguage,
      offlineIds: HashSet[java.lang.Integer]
  ): Int =
    var score = 0
    if hasPrefLang && batch.languageAt(idx) == preferredLanguage then score += 8
    val gid = batch.ids(idx)
    if batch.isLocalAt(idx) || (gid > 0 && offlineIds.contains(java.lang.Integer.valueOf(gid))) then score += 4
    if SeriesStemEngine.hasUncensoredMarkerAt(batch, idx) then score += 1
    score

  private def findMatchingBlendedCluster(
      clusters: ArrayList[ArrayList[java.lang.Integer]],
      blendedIndices: IArray[Int],
      profilesByBatchIdx: Array[WorkProfile],
      p: WorkProfile
  ): Int =
    var cIdx = 0
    while cIdx < clusters.size() do
      val rep = profilesByBatchIdx(blendedIndices(clusters.get(cIdx).get(0).intValue()))
      val threePart = p.contributesThreePartSignal || rep.contributesThreePartSignal
      if WorkRelationEngine.classifyPair(rep, p, threePart).kind == WorkRelationKind.SameWorkEdition then
        return cIdx
      cIdx += 1
    -1

  private def findMatchingOnlineCluster(
      reps: ArrayList[OnlineClusterRep],
      p: WorkProfile
  ): Int =
    var cIdx = 0
    while cIdx < reps.size() do
      val rep = reps.get(cIdx).repProfile
      val threePart = p.contributesThreePartSignal || rep.contributesThreePartSignal
      if WorkRelationEngine.classifyPair(rep, p, threePart).kind == WorkRelationKind.SameWorkEdition then
        return cIdx
      cIdx += 1
    -1

  private def deduplicateBlendedAndOnlineEditions(
      batch: GalleryBatch,
      blendedIndices: IArray[Int],
      onlineIndices: IArray[Int],
      preferredLanguage: GalleryLanguage,
      offlineIds: HashSet[java.lang.Integer],
      profilesByBatchIdx: Array[WorkProfile]
  ): DeduplicatedEditions =
    val hasPrefLang = isConcreteLanguage(preferredLanguage)
    val onlineById = new HashMap[java.lang.Integer, java.lang.Integer]()
    val onlineOrderById = new HashMap[java.lang.Integer, java.lang.Integer]()
    var oi = 0
    while oi < onlineIndices.length do
      val bIdx = onlineIndices(oi)
      val gid = batch.ids(bIdx)
      if gid > 0 then
        val key = java.lang.Integer.valueOf(gid)
        if !onlineById.containsKey(key) then
          onlineById.putUnit(key, java.lang.Integer.valueOf(bIdx))
          onlineOrderById.putUnit(key, java.lang.Integer.valueOf(oi))
      oi += 1

    val clusters = new ArrayList[ArrayList[java.lang.Integer]](blendedIndices.length)
    var bi = 0
    while bi < blendedIndices.length do
      val matchedIdx = findMatchingBlendedCluster(clusters, blendedIndices, profilesByBatchIdx, profilesByBatchIdx(blendedIndices(bi)))
      val boxedBi = java.lang.Integer.valueOf(bi)
      if matchedIdx >= 0 then clusters.get(matchedIdx).addUnit(boxedBi)
      else
        val g = new ArrayList[java.lang.Integer](2)
        g.addUnit(boxedBi)
        clusters.addUnit(g)
      bi += 1

    val blendedOut = new Array[Int](clusters.size())
    val onlineClusterReps = new ArrayList[OnlineClusterRep](clusters.size())
    val visitedOnlineIds = new HashSet[java.lang.Integer]()

    var ci = 0
    while ci < clusters.size() do
      val group = clusters.get(ci)
      var bestBatchIdx = blendedIndices(group.get(0).intValue())
      var bestScore =
        if group.size() > 1 then editionPreferenceScore(batch, bestBatchIdx, hasPrefLang, preferredLanguage, offlineIds)
        else 0
      var onlineMembers: ArrayList[java.lang.Integer] = null
      var k = 0
      while k < group.size() do
        val candBatchIdx = blendedIndices(group.get(k).intValue())
        if k > 0 then
          val sc = editionPreferenceScore(batch, candBatchIdx, hasPrefLang, preferredLanguage, offlineIds)
          if sc > bestScore then
            bestScore = sc
            bestBatchIdx = candBatchIdx
        val gid = batch.ids(candBatchIdx)
        if gid > 0 then
          val gidKey = java.lang.Integer.valueOf(gid)
          val onlIdx = onlineById.get(gidKey)
          if onlIdx != null && visitedOnlineIds.add(gidKey) then
            if onlineMembers == null then onlineMembers = new ArrayList[java.lang.Integer](Math.max(group.size(), 2))
            onlineMembers.addUnit(onlIdx)
        k += 1
      blendedOut(ci) = bestBatchIdx
      if onlineMembers != null then
        val repBatchIdx = blendedIndices(group.get(0).intValue())
        onlineClusterReps.addUnit(new OnlineClusterRep(profilesByBatchIdx(repBatchIdx), onlineMembers))
      ci += 1

    var ui = 0
    while ui < onlineIndices.length do
      val onlBatchIdx = onlineIndices(ui)
      val gid = batch.ids(onlBatchIdx)
      if gid > 0 && visitedOnlineIds.add(java.lang.Integer.valueOf(gid)) then
        val p = profilesByBatchIdx(onlBatchIdx)
        val matchedIdx = findMatchingOnlineCluster(onlineClusterReps, p)
        val boxedIdx = java.lang.Integer.valueOf(onlBatchIdx)
        if matchedIdx >= 0 then onlineClusterReps.get(matchedIdx).members.addUnit(boxedIdx)
        else
          val members = new ArrayList[java.lang.Integer](2)
          members.addUnit(boxedIdx)
          onlineClusterReps.addUnit(new OnlineClusterRep(p, members))
      ui += 1

    val orderedOnline = new Array[OrderedOnlineItem](onlineClusterReps.size())
    var ri = 0
    while ri < onlineClusterReps.size() do
      val members = onlineClusterReps.get(ri).members
      var earliestOrder = Int.MaxValue
      var bestMember = members.get(0).intValue()
      var bestScore = Int.MinValue
      var mi = 0
      while mi < members.size() do
        val mBatchIdx = members.get(mi).intValue()
        val ordBoxed = onlineOrderById.get(java.lang.Integer.valueOf(batch.ids(mBatchIdx)))
        val ord = if ordBoxed != null then ordBoxed.intValue() else Int.MaxValue
        if ord < earliestOrder then earliestOrder = ord
        val sc = editionPreferenceScore(batch, mBatchIdx, hasPrefLang, preferredLanguage, offlineIds)
        if sc > bestScore then
          bestScore = sc
          bestMember = mBatchIdx
        mi += 1
      orderedOnline(ri) = new OrderedOnlineItem(earliestOrder, bestMember)
      ri += 1

    if orderedOnline.length > 1 then Arrays.sort(orderedOnline, OrderedOnlineComparator)
    val onlineOut = new Array[Int](orderedOnline.length)
    var ok = 0
    while ok < orderedOnline.length do
      onlineOut(ok) = orderedOnline(ok).batchIdx
      ok += 1

    new DeduplicatedEditions(IArray.unsafeFromArray(blendedOut), IArray.unsafeFromArray(onlineOut))

  private def detectSeriesThreePartSignal(
      anchorProfile: WorkProfile,
      rawCandidates: IArray[TaggedSeriesCandidate],
      profilesByBatchIdx: Array[WorkProfile]
  ): Boolean =
    if anchorProfile.contributesThreePartSignal then return true
    var i = 0
    while i < rawCandidates.length do
      val cand = profilesByBatchIdx(rawCandidates(i).batchIdx)
      if !WorkRelationEngine.isSameIdentity(anchorProfile, cand) &&
        cand.contributesThreePartSignal &&
        WorkRelationEngine.belongsToAnchorSeriesCluster(anchorProfile, cand)
      then return true
      i += 1
    false

  private final class SeriesOrderCtx(
      val batch: GalleryBatch,
      val anchorId: Int,
      val anchorFolder: String,
      val anchorHasFolder: Boolean,
      val anchorProfile: WorkProfile,
      val anchorPart: Option[com.kana.meta.scalacore.common.DomainTypes.PartNum],
      val anchorLang: GalleryLanguage,
      val hasAnchorLang: Boolean,
      val userLang: GalleryLanguage,
      val hasUserLang: Boolean,
      val effectiveThreePart: Boolean,
      val plan: RelatedPlan,
      val removeAvoided: Boolean,
      val profilesByBatchIdx: Array[WorkProfile],
      val classificationByKey: HashMap[String, WorkClassification]
  ):
    def editionPriority(slot: SeriesCandidateSlot): Int =
      var p = 0
      if hasAnchorLang && slot.language == anchorLang then p += 8
      if hasUserLang && slot.language == userLang then p += 4
      if slot.isOffline then p += 2
      p

    def isBetterEdition(cand: SeriesCandidateSlot, cur: SeriesCandidateSlot): Boolean =
      val pDiff = editionPriority(cand) - editionPriority(cur)
      if pDiff != 0 then pDiff > 0
      else
        val cDiff = java.lang.Double.compare(cand.confidence, cur.confidence)
        if cDiff != 0 then cDiff > 0 else cand.galleryId > cur.galleryId

    def areSameEdition(a: WorkProfile, b: WorkProfile): Boolean =
      if WorkRelationEngine.isSameIdentity(a, b) then true
      else
        val pairThreePart =
          effectiveThreePart || a.contributesThreePartSignal || b.contributesThreePartSignal
        WorkRelationEngine.classifyPair(a, b, pairThreePart).kind == WorkRelationKind.SameWorkEdition

  private def classifyCandidateCached(
      batch: GalleryBatch,
      bIdx: Int,
      anchorProfile: WorkProfile,
      candProfile: WorkProfile,
      effectiveThreePart: Boolean,
      classificationByKey: HashMap[String, WorkClassification]
  ): WorkClassification =
    if classificationByKey == null then
      return WorkRelationEngine.classifyPair(anchorProfile, candProfile, effectiveThreePart)
    val ck = OtherVersionsCore.dedupKeyBatch(batch, bIdx)
    if ck == null then
      return WorkRelationEngine.classifyPair(anchorProfile, candProfile, effectiveThreePart)
    val cached = classificationByKey.get(ck)
    if cached != null then cached
    else
      val built = WorkRelationEngine.classifyPair(anchorProfile, candProfile, effectiveThreePart)
      classificationByKey.putUnit(ck, built)
      built

  private def buildSeriesSlotIfValid(
      ctx: SeriesOrderCtx,
      item: TaggedSeriesCandidate,
      seenIds: HashSet[java.lang.Integer],
      seenPaths: HashSet[String]
  ): SeriesCandidateSlot =
    val bIdx = item.batchIdx
    val gid = ctx.batch.ids(bIdx)
    val lp = CharScan.nonNull(ctx.batch.folderPathAt(bIdx))
    if OtherVersionsCore.isSameAsAnchor(ctx.anchorId, ctx.anchorFolder, ctx.anchorHasFolder, gid, lp) then return null

    val isAv = RelatedPlannerEngine.hasAvoidedTagAt(ctx.plan, ctx.batch, bIdx)
    if ctx.removeAvoided && isAv then return null

    val candProfile = ctx.profilesByBatchIdx(bIdx)
    val cls = classifyCandidateCached(
      ctx.batch, bIdx, ctx.anchorProfile, candProfile, ctx.effectiveThreePart, ctx.classificationByKey
    )
    if cls.kind != WorkRelationKind.SeriesSibling then return null

    val partNumOpt = cls.resolvedCandidatePart match
      case some @ Some(_) => some
      case None           => candProfile.resolvedPart(ctx.effectiveThreePart)
    if ctx.anchorPart.isDefined && partNumOpt.isDefined && ctx.anchorPart == partNumOpt then return null

    val lpTrim = CharScan.trim(lp)
    val uniqueOk =
      if gid > 0 then seenIds.add(java.lang.Integer.valueOf(gid))
      else !lpTrim.isEmpty && seenPaths.add(lpTrim)
    if !uniqueOk then return null

    val partRaw = partNumOpt match
      case Some(pn) => pn.raw
      case None     => -1
    new SeriesCandidateSlot(
      bIdx, gid, lp, ctx.batch.languageAt(bIdx), candProfile,
      item.isOffline, isAv, partNumOpt.isDefined, partRaw, cls.confidence.raw
    )

  private def findUnnumberedClusterMatch(
      ctx: SeriesOrderCtx,
      clusters: Array[SeriesCandidateSlot],
      count: Int,
      candProfile: WorkProfile
  ): Int =
    var i = 0
    while i < count do
      if ctx.areSameEdition(clusters(i).profile, candProfile) then return i
      i += 1
    -1

  private def findMatchingNumberedPartKey(
      ctx: SeriesOrderCtx,
      byPart: LinkedHashMap[java.lang.Integer, SeriesCandidateSlot],
      unnumberedProfile: WorkProfile
  ): java.lang.Integer =
    val iter = byPart.entrySet().iterator()
    while iter.hasNext() do
      val entry = iter.next()
      if ctx.areSameEdition(entry.getValue().profile, unnumberedProfile) then return entry.getKey()
    null

  private def reconcileUnnumberedSlots(
      ctx: SeriesOrderCtx,
      byPart: LinkedHashMap[java.lang.Integer, SeriesCandidateSlot],
      unnumberedClusters: Array[SeriesCandidateSlot],
      unnumberedCount: Int
  ): ArrayList[SeriesCandidateSlot] =
    val remaining = new ArrayList[SeriesCandidateSlot](unnumberedCount)
    var ui = 0
    while ui < unnumberedCount do
      val slot = unnumberedClusters(ui)
      val matchedKey = findMatchingNumberedPartKey(ctx, byPart, slot.profile)
      if matchedKey == null then remaining.addUnit(slot)
      else
        val existing = byPart.get(matchedKey)
        if ctx.isBetterEdition(slot, existing) then
          val upgraded = new SeriesCandidateSlot(
            slot.batchIdx, slot.galleryId, slot.folderPath, slot.language, slot.profile,
            slot.isOffline, slot.isAvoided, existing.hasPartNumber, existing.partNumber,
            Math.max(existing.confidence, slot.confidence)
          )
          byPart.putUnit(matchedKey, upgraded)
      ui += 1
    remaining

  private def formatSeriesPartBadge(slot: SeriesCandidateSlot): String =
    if !slot.hasPartNumber then "Series"
    else if slot.partNumber == 0 then "Prologue"
    else if slot.partNumber == 99 then "Extra"
    else "Part " + slot.partNumber

  private def finalizeSeriesBlendedEntries(
      byPart: LinkedHashMap[java.lang.Integer, SeriesCandidateSlot],
      remainingUnnumbered: ArrayList[SeriesCandidateSlot]
  ): IArray[BlendedEntryItem] =
    val numberedSorted = byPart.values().toArray(new Array[SeriesCandidateSlot](byPart.size()))
    if numberedSorted.length > 1 then Arrays.sort(numberedSorted, NumberedSlotComparator)

    val numberedIds = new HashSet[java.lang.Integer]()
    val numberedPaths = new HashSet[String]()
    var ni = 0
    while ni < numberedSorted.length do
      val slot = numberedSorted(ni)
      if slot.galleryId > 0 then numberedIds.addUnit(java.lang.Integer.valueOf(slot.galleryId))
      if !CharScan.isBlank(slot.folderPath) then numberedPaths.addUnit(slot.folderPath)
      ni += 1

    val filteredUnnumbered = new ArrayList[SeriesCandidateSlot](remainingUnnumbered.size())
    var rui = 0
    while rui < remainingUnnumbered.size() do
      val slot = remainingUnnumbered.get(rui)
      val dupId = slot.galleryId > 0 && numberedIds.contains(java.lang.Integer.valueOf(slot.galleryId))
      val dupPath = !CharScan.isBlank(slot.folderPath) && numberedPaths.contains(slot.folderPath)
      if !dupId && !dupPath then filteredUnnumbered.addUnit(slot)
      rui += 1
    val unnumberedSorted = filteredUnnumbered.toArray(new Array[SeriesCandidateSlot](filteredUnnumbered.size()))
    if unnumberedSorted.length > 1 then Arrays.sort(unnumberedSorted, UnnumberedSlotComparator)

    val totalOut = numberedSorted.length + unnumberedSorted.length
    if totalOut == 0 then return EmptyBlendedEntries
    val out = new Array[BlendedEntryItem](totalOut)
    var oi = 0
    while oi < numberedSorted.length do
      val slot = numberedSorted(oi)
      out(oi) = new BlendedEntryItem(slot.batchIdx, slot.isOffline, true, formatSeriesPartBadge(slot), slot.isAvoided)
      oi += 1
    var uj = 0
    while uj < unnumberedSorted.length do
      val slot = unnumberedSorted(uj)
      out(oi + uj) = new BlendedEntryItem(slot.batchIdx, slot.isOffline, true, "Series", slot.isAvoided)
      uj += 1
    IArray.unsafeFromArray(out)

  private def orderAndDeduplicateSeriesCached(
      batch: GalleryBatch,
      anchorIdx: Int,
      anchorProfile: WorkProfile,
      rawCandidates: IArray[TaggedSeriesCandidate],
      feedLanguage: GalleryLanguage,
      plan: RelatedPlan,
      removeAvoided: Boolean,
      clusterHasThreePartSignalOpt: Option[Boolean],
      profilesByBatchIdx: Array[WorkProfile],
      classificationByKey: HashMap[String, WorkClassification]
  ): IArray[BlendedEntryItem] =
    if rawCandidates.length == 0 then return EmptyBlendedEntries

    val effectiveThreePart = clusterHasThreePartSignalOpt match
      case Some(v) => v
      case None    => detectSeriesThreePartSignal(anchorProfile, rawCandidates, profilesByBatchIdx)

    val anchorFolder = CharScan.nonNull(batch.folderPathAt(anchorIdx))
    val anchorLang = batch.languageAt(anchorIdx)
    val ctx = new SeriesOrderCtx(
      batch = batch,
      anchorId = batch.ids(anchorIdx),
      anchorFolder = anchorFolder,
      anchorHasFolder = !CharScan.isBlank(anchorFolder),
      anchorProfile = anchorProfile,
      anchorPart = anchorProfile.resolvedPart(effectiveThreePart),
      anchorLang = anchorLang,
      hasAnchorLang = isConcreteLanguage(anchorLang),
      userLang = feedLanguage,
      hasUserLang = isConcreteLanguage(feedLanguage),
      effectiveThreePart = effectiveThreePart,
      plan = plan,
      removeAvoided = removeAvoided,
      profilesByBatchIdx = profilesByBatchIdx,
      classificationByKey = classificationByKey
    )

    val byPart = new LinkedHashMap[java.lang.Integer, SeriesCandidateSlot]()
    val unnumberedClusters = new Array[SeriesCandidateSlot](rawCandidates.length)
    var unnumberedCount = 0
    val seenIds = new HashSet[java.lang.Integer]()
    val seenPaths = new HashSet[String]()

    var idx = 0
    while idx < rawCandidates.length do
      val slot = buildSeriesSlotIfValid(ctx, rawCandidates(idx), seenIds, seenPaths)
      if slot != null then
        if slot.hasPartNumber then
          val key = java.lang.Integer.valueOf(slot.partNumber)
          val prev = byPart.get(key)
          if prev == null || ctx.isBetterEdition(slot, prev) then byPart.putUnit(key, slot)
        else
          val mergedIdx = findUnnumberedClusterMatch(ctx, unnumberedClusters, unnumberedCount, slot.profile)
          if mergedIdx < 0 then
            unnumberedClusters(unnumberedCount) = slot
            unnumberedCount += 1
          else if ctx.isBetterEdition(slot, unnumberedClusters(mergedIdx)) then
            unnumberedClusters(mergedIdx) = slot
      idx += 1

    val remainingUnnumbered = reconcileUnnumberedSlots(ctx, byPart, unnumberedClusters, unnumberedCount)
    finalizeSeriesBlendedEntries(byPart, remainingUnnumbered)

  /*
   * Standalone series ordering and edition deduplication over a GalleryBatch
   * laid out as: [0] = anchor, [1, count) = rawCandidates.
   */
  def orderAndDeduplicateSeries(
      batch: GalleryBatch,
      candidateIsOfflineFlags: IArray[Boolean],
      feedLanguage: GalleryLanguage,
      plan: RelatedPlan,
      removeAvoided: Boolean,
      clusterHasThreePartSignalOpt: Option[Boolean]
  ): IArray[BlendedEntryItem] =
    if batch.count < 1 then
      throw new IllegalArgumentException("GalleryBatch must contain at least the anchor at index 0")
    val candCount = batch.count - 1
    SoaGuards.requireLength("candidateIsOfflineFlags", candidateIsOfflineFlags.length, candCount)
    if candCount == 0 then return EmptyBlendedEntries

    val profilesByBatchIdx = buildCachedProfiles(batch, 1)
    val anchorProfile = WorkRelationEngine.buildProfile(batch, 0)
    profilesByBatchIdx(0) = anchorProfile
    val rawCandidatesArr = new Array[TaggedSeriesCandidate](candCount)
    var i = 0
    while i < candCount do
      rawCandidatesArr(i) = new TaggedSeriesCandidate(1 + i, candidateIsOfflineFlags(i))
      i += 1
    orderAndDeduplicateSeriesCached(
      batch = batch,
      anchorIdx = 0,
      anchorProfile = anchorProfile,
      rawCandidates = IArray.unsafeFromArray(rawCandidatesArr),
      feedLanguage = feedLanguage,
      plan = plan,
      removeAvoided = removeAvoided,
      clusterHasThreePartSignalOpt = clusterHasThreePartSignalOpt,
      profilesByBatchIdx = profilesByBatchIdx,
      classificationByKey = null
    )

  private def detectBatchThreePartSignal(
      anchorProfile: WorkProfile,
      profilesByBatchIdx: Array[WorkProfile]
  ): Boolean =
    if anchorProfile.contributesThreePartSignal then return true
    var i = 1
    while i < profilesByBatchIdx.length do
      val cand = profilesByBatchIdx(i)
      if !WorkRelationEngine.isSameIdentity(anchorProfile, cand) &&
        cand.contributesThreePartSignal &&
        WorkRelationEngine.belongsToAnchorSeriesCluster(anchorProfile, cand)
      then return true
      i += 1
    false

  private def intListToArray(list: ArrayList[java.lang.Integer]): Array[Int] =
    val n = list.size()
    if n == 0 then SoaGuards.EmptyInts
    else
      val out = new Array[Int](n)
      var i = 0
      while i < n do
        out(i) = list.get(i).intValue()
        i += 1
      out

  private def recordSeenBatchEntry(
      batch: GalleryBatch,
      bIdx: Int,
      seenIds: HashSet[java.lang.Integer],
      seenPaths: HashSet[String]
  ): Unit =
    val gid = batch.ids(bIdx)
    if gid > 0 then seenIds.addUnit(java.lang.Integer.valueOf(gid))
    val lp = CharScan.nonNull(batch.folderPathAt(bIdx))
    if !CharScan.isBlank(lp) then seenPaths.addUnit(lp)

  private def collectMergedNonSeries(
      batch: GalleryBatch,
      offlineSimilarStart: Int,
      offlineSimilarEnd: Int,
      rankedOnlineIndices: Array[Int],
      anchorId: Int,
      anchorFolder: String,
      anchorHasFolder: Boolean,
      plan: RelatedPlan,
      removeAvoided: Boolean,
      editionExcludedKeys: HashSet[String],
      nonSeriesSeenIds: HashSet[java.lang.Integer],
      nonSeriesSeenPaths: HashSet[String]
  ): IArray[Int] =
    val buf = new ArrayList[java.lang.Integer]((offlineSimilarEnd - offlineSimilarStart) + rankedOnlineIndices.length)
    var smi = offlineSimilarStart
    while smi < offlineSimilarEnd do
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, smi)
      val gid = batch.ids(smi)
      val lp = CharScan.nonNull(batch.folderPathAt(smi))
      val allowed =
        !(removeAvoided && isAv) &&
          !OtherVersionsCore.isSameAsAnchor(anchorId, anchorFolder, anchorHasFolder, gid, lp) &&
          (gid <= 0 || !editionExcludedKeys.contains("id:" + gid)) &&
          (CharScan.isBlank(lp) || !editionExcludedKeys.contains("p:" + lp))
      if allowed then
        val uniqueOk =
          if gid > 0 then nonSeriesSeenIds.add(java.lang.Integer.valueOf(gid))
          else
            val pathKey = CharScan.trim(lp)
            !pathKey.isEmpty && nonSeriesSeenPaths.add(pathKey)
        if uniqueOk then buf.addUnit(java.lang.Integer.valueOf(smi))
      smi += 1

    var rni = 0
    while rni < rankedOnlineIndices.length do
      val bIdx = rankedOnlineIndices(rni)
      val gid = batch.ids(bIdx)
      val boxedId = java.lang.Integer.valueOf(gid)
      if !nonSeriesSeenIds.contains(boxedId) && !editionExcludedKeys.contains("id:" + gid) then
        nonSeriesSeenIds.addUnit(boxedId)
        buf.addUnit(java.lang.Integer.valueOf(bIdx))
      rni += 1
    IArray.unsafeFromArray(intListToArray(buf))

  private def collectOfflineOnlyEntries(
      batch: GalleryBatch,
      offlineSeriesOrdered: IArray[BlendedEntryItem],
      offlineSimilarStart: Int,
      offlineSimilarEnd: Int,
      plan: RelatedPlan,
      removeAvoided: Boolean,
      editionExcludedKeys: HashSet[String],
      anchorBadgeProfile: AnchorBadgeProfile
  ): IArray[BlendedEntryItem] =
    val buf = new ArrayList[BlendedEntryItem](offlineSeriesOrdered.length + (offlineSimilarEnd - offlineSimilarStart))
    val offSeen = new HashSet[String]()
    var ofsi = 0
    while ofsi < offlineSeriesOrdered.length do
      val entry = offlineSeriesOrdered(ofsi)
      val k = OtherVersionsCore.dedupKeyBatch(batch, entry.batchIndex)
      if k != null && offSeen.add(k) then buf.addUnit(entry)
      ofsi += 1

    var ofmi = offlineSimilarStart
    while ofmi < offlineSimilarEnd do
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, ofmi)
      if !(removeAvoided && isAv) then
        val k = OtherVersionsCore.dedupKeyBatch(batch, ofmi)
        if k != null && !editionExcludedKeys.contains(k) && offSeen.add(k) then
          val badge = RelatedPlannerEngine.describeRelationBadgeAt(anchorBadgeProfile, batch, ofmi, false, true)
          buf.addUnit(new BlendedEntryItem(ofmi, true, false, badge, isAv))
      ofmi += 1

    if buf.isEmpty() then EmptyBlendedEntries
    else IArray.unsafeFromArray(buf.toArray(new Array[BlendedEntryItem](buf.size())))

  /*
   * Single-crossing blended related recommendation pipeline over a single
   * GalleryBatch laid out as:
   *   [0]                                                              = anchor
   *   [1, 1 + onlineCount)                                             = combinedOnlineRaw
   *   [1 + onlineCount, 1 + onlineCount + offlineSeriesCount)          = offlineSeriesInLibrary
   *   [1 + onlineCount + offlineSeriesCount, count)                    = offlineSimilarInLibrary
   */
  def computeBlendedCore(
      batch: GalleryBatch,
      onlineCount: Int,
      offlineSeriesCount: Int,
      offlineSimilarCount: Int,
      behavioralSeedIds: IArray[Int],
      offlineLibraryIds: IArray[Int],
      avoidedTagTypeIds: IArray[Byte],
      avoidedTagNames: IArray[String],
      feedLanguage: GalleryLanguage,
      removeAvoided: Boolean,
      hasExpandedOnline: Boolean
  ): BlendedComputeResult =
    if batch.count < 1 then
      throw new IllegalArgumentException("GalleryBatch must contain at least the anchor at index 0")
    if onlineCount < 0 || offlineSeriesCount < 0 || offlineSimilarCount < 0 then
      throw new IllegalArgumentException(
        "Negative slice count: online=" + onlineCount +
          " offlineSeries=" + offlineSeriesCount +
          " offlineSimilar=" + offlineSimilarCount
      )
    val expectedCount = 1 + onlineCount + offlineSeriesCount + offlineSimilarCount
    SoaGuards.requireLength("GalleryBatch.count", batch.count, expectedCount)
    SoaGuards.requireLength("avoidedTagNames", avoidedTagNames.length, avoidedTagTypeIds.length)

    val onlineStart = 1
    val onlineEnd = onlineStart + onlineCount
    val offlineSeriesStart = onlineEnd
    val offlineSeriesEnd = offlineSeriesStart + offlineSeriesCount
    val offlineSimilarStart = offlineSeriesEnd
    val offlineSimilarEnd = offlineSimilarStart + offlineSimilarCount

    val anchorId = batch.ids(0)
    val anchorFolder = CharScan.nonNull(batch.folderPathAt(0))
    val anchorHasFolder = !CharScan.isBlank(anchorFolder)

    val plan = RelatedPlannerEngine.buildPlanFromBatch(
      batch = batch,
      anchorIdx = 0,
      userOnlyLanguage = feedLanguage,
      avoidedTagTypeIds = avoidedTagTypeIds,
      avoidedTagNames = avoidedTagNames,
      includeSeriesTierZero = false
    )
    val anchorBadgeProfile = RelatedPlannerEngine.extractAnchorBadgeProfile(batch, 0)
    val behavioralSeedIdSet = OtherVersionsCore.buildPositiveIntSet(behavioralSeedIds, anchorId)
    val offlineIdSet = OtherVersionsCore.buildPositiveIntSet(offlineLibraryIds, 0)

    val profilesByBatchIdx = buildCachedProfiles(batch, 1)
    val anchorProfile = WorkRelationEngine.buildProfile(batch, 0)
    profilesByBatchIdx(0) = anchorProfile
    val clusterThreePart = detectBatchThreePartSignal(anchorProfile, profilesByBatchIdx)

    val classificationByKey = new HashMap[String, WorkClassification]()
    val editionExcludedKeys = new HashSet[String]()
    val onlineSeriesMatches = new HashMap[java.lang.Integer, WorkClassification]()
    val unifiedSeriesSiblingIndices = new ArrayList[java.lang.Integer](16)

    var ci = 1
    while ci < batch.count do
      val cand = profilesByBatchIdx(ci)
      if !WorkRelationEngine.isSameIdentity(anchorProfile, cand) then
        val cls = classifyCandidateCached(batch, ci, anchorProfile, cand, clusterThreePart, classificationByKey)
        cls.kind match
          case WorkRelationKind.SameWorkEdition =>
            val gid = batch.ids(ci)
            if gid > 0 then editionExcludedKeys.addUnit("id:" + gid)
            val lp = CharScan.nonNull(batch.folderPathAt(ci))
            if !CharScan.isBlank(lp) then editionExcludedKeys.addUnit("p:" + lp)
          case WorkRelationKind.SeriesSibling =>
            unifiedSeriesSiblingIndices.addUnit(java.lang.Integer.valueOf(ci))
            val gid = batch.ids(ci)
            if gid > 0 then onlineSeriesMatches.putUnit(java.lang.Integer.valueOf(gid), cls)
          case WorkRelationKind.DistinctWork => ()
      ci += 1

    val filteredOnlineBuf = new ArrayList[java.lang.Integer](onlineCount)
    var oi = onlineStart
    while oi < onlineEnd do
      val gid = batch.ids(oi)
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, oi)
      if !(removeAvoided && isAv) && !editionExcludedKeys.contains("id:" + gid) then
        val boxedId = java.lang.Integer.valueOf(gid)
        val keep =
          onlineSeriesMatches.containsKey(boxedId) ||
            RelatedPlannerEngine.passesRelevanceGateAt(
              plan = plan,
              batch = batch,
              idx = oi,
              isSeriesMatch = false,
              isBehavioralSeed = behavioralSeedIdSet.contains(boxedId)
            )
        if keep then filteredOnlineBuf.addUnit(java.lang.Integer.valueOf(oi))
      oi += 1

    val rankedOnlineIndices = RelatedPlannerEngine.rerankIndicesWithMmr(
      plan = plan,
      batch = batch,
      candidateIndices = IArray.unsafeFromArray(intListToArray(filteredOnlineBuf)),
      isSeriesAtBatchIdx = idx => onlineSeriesMatches.containsKey(java.lang.Integer.valueOf(batch.ids(idx))),
      lambda = RelatedPlannerEngine.OnlineMmrLambda,
      mmrWindow = 96,
      isBehavioralSeedAtBatchIdx = idx => behavioralSeedIdSet.contains(java.lang.Integer.valueOf(batch.ids(idx)))
    )

    val promotedOfflineSeries = new ArrayList[java.lang.Integer](offlineSeriesCount + unifiedSeriesSiblingIndices.size())
    val promotedOfflineSeriesKeys = new HashSet[String]()
    var osi = offlineSeriesStart
    while osi < offlineSeriesEnd do
      val k = OtherVersionsCore.dedupKeyBatch(batch, osi)
      if k == null || (!editionExcludedKeys.contains(k) && promotedOfflineSeriesKeys.add(k)) then
        promotedOfflineSeries.addUnit(java.lang.Integer.valueOf(osi))
      osi += 1

    var usi = 0
    while usi < unifiedSeriesSiblingIndices.size() do
      val bIdx = unifiedSeriesSiblingIndices.get(usi).intValue()
      val gid = batch.ids(bIdx)
      val isOfflineItem = batch.isLocalAt(bIdx) || (gid > 0 && offlineIdSet.contains(java.lang.Integer.valueOf(gid)))
      if isOfflineItem then
        val k = OtherVersionsCore.dedupKeyBatch(batch, bIdx)
        if k == null || (!editionExcludedKeys.contains(k) && promotedOfflineSeriesKeys.add(k)) then
          promotedOfflineSeries.addUnit(java.lang.Integer.valueOf(bIdx))
      usi += 1

    val onlineSeriesRawBuf = new ArrayList[TaggedSeriesCandidate](onlineSeriesMatches.size())
    var roi = 0
    while roi < rankedOnlineIndices.length do
      val bIdx = rankedOnlineIndices(roi)
      val gidKey = java.lang.Integer.valueOf(batch.ids(bIdx))
      if onlineSeriesMatches.containsKey(gidKey) then
        onlineSeriesRawBuf.addUnit(new TaggedSeriesCandidate(bIdx, offlineIdSet.contains(gidKey)))
      roi += 1
    val onlineSeriesRaw = IArray.unsafeFromArray(
      onlineSeriesRawBuf.toArray(new Array[TaggedSeriesCandidate](onlineSeriesRawBuf.size()))
    )

    val promotedOfflineCount = promotedOfflineSeries.size()
    val rawSeriesPoolArr = new Array[TaggedSeriesCandidate](promotedOfflineCount + onlineSeriesRaw.length)
    var psi = 0
    while psi < promotedOfflineCount do
      rawSeriesPoolArr(psi) = new TaggedSeriesCandidate(promotedOfflineSeries.get(psi).intValue(), true)
      psi += 1
    var osj = 0
    while osj < onlineSeriesRaw.length do
      rawSeriesPoolArr(psi + osj) = onlineSeriesRaw(osj)
      osj += 1

    val seriesEntries = orderAndDeduplicateSeriesCached(
      batch = batch,
      anchorIdx = 0,
      anchorProfile = anchorProfile,
      rawCandidates = IArray.unsafeFromArray(rawSeriesPoolArr),
      feedLanguage = feedLanguage,
      plan = plan,
      removeAvoided = removeAvoided,
      clusterHasThreePartSignalOpt = Some(clusterThreePart),
      profilesByBatchIdx = profilesByBatchIdx,
      classificationByKey = classificationByKey
    )

    val nonSeriesSeenIds = new HashSet[java.lang.Integer]()
    val nonSeriesSeenPaths = new HashSet[String]()
    var sei = 0
    while sei < seriesEntries.length do
      recordSeenBatchEntry(batch, seriesEntries(sei).batchIndex, nonSeriesSeenIds, nonSeriesSeenPaths)
      sei += 1
    val osmIter = onlineSeriesMatches.keySet().iterator()
    while osmIter.hasNext() do nonSeriesSeenIds.addUnit(osmIter.next())
    var psk = 0
    while psk < promotedOfflineCount do
      recordSeenBatchEntry(batch, promotedOfflineSeries.get(psk).intValue(), nonSeriesSeenIds, nonSeriesSeenPaths)
      psk += 1

    val mergedNonSeries = collectMergedNonSeries(
      batch,
      offlineSimilarStart,
      offlineSimilarEnd,
      rankedOnlineIndices,
      anchorId,
      anchorFolder,
      anchorHasFolder,
      plan,
      removeAvoided,
      editionExcludedKeys,
      nonSeriesSeenIds,
      nonSeriesSeenPaths
    )

    val preferredLang =
      if isConcreteLanguage(feedLanguage) then feedLanguage else batch.languageAt(0)

    val onlineNonSeriesBuf = new ArrayList[java.lang.Integer](rankedOnlineIndices.length)
    var oni = 0
    while oni < rankedOnlineIndices.length do
      val bIdx = rankedOnlineIndices(oni)
      val gid = batch.ids(bIdx)
      if !onlineSeriesMatches.containsKey(java.lang.Integer.valueOf(gid)) && !editionExcludedKeys.contains("id:" + gid) then
        onlineNonSeriesBuf.addUnit(java.lang.Integer.valueOf(bIdx))
      oni += 1

    val dedupResult = deduplicateBlendedAndOnlineEditions(
      batch = batch,
      blendedIndices = mergedNonSeries,
      onlineIndices = IArray.unsafeFromArray(intListToArray(onlineNonSeriesBuf)),
      preferredLanguage = preferredLang,
      offlineIds = offlineIdSet,
      profilesByBatchIdx = profilesByBatchIdx
    )

    val mmrNonSeriesIndices = RelatedPlannerEngine.rerankIndicesWithMmr(
      plan = plan,
      batch = batch,
      candidateIndices = dedupResult.blendedIndices,
      isSeriesAtBatchIdx = _ => false,
      lambda = RelatedPlannerEngine.OnlineMmrLambda,
      mmrWindow = 96,
      isBehavioralSeedAtBatchIdx = idx => behavioralSeedIdSet.contains(java.lang.Integer.valueOf(batch.ids(idx)))
    )

    val nonSeriesEntriesArr = new Array[BlendedEntryItem](mmrNonSeriesIndices.length)
    var nsi = 0
    while nsi < mmrNonSeriesIndices.length do
      val bIdx = mmrNonSeriesIndices(nsi)
      val gid = batch.ids(bIdx)
      val isOff = batch.isLocalAt(bIdx) || (gid > 0 && offlineIdSet.contains(java.lang.Integer.valueOf(gid)))
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, bIdx)
      val badge = RelatedPlannerEngine.describeRelationBadgeAt(anchorBadgeProfile, batch, bIdx, false, isOff)
      nonSeriesEntriesArr(nsi) = new BlendedEntryItem(bIdx, isOff, false, badge, isAv)
      nsi += 1

    val promotedOfflineTaggedArr = new Array[TaggedSeriesCandidate](promotedOfflineCount)
    var pti = 0
    while pti < promotedOfflineCount do
      promotedOfflineTaggedArr(pti) = new TaggedSeriesCandidate(promotedOfflineSeries.get(pti).intValue(), true)
      pti += 1

    val offlineSeriesOrdered = orderAndDeduplicateSeriesCached(
      batch = batch,
      anchorIdx = 0,
      anchorProfile = anchorProfile,
      rawCandidates = IArray.unsafeFromArray(promotedOfflineTaggedArr),
      feedLanguage = feedLanguage,
      plan = plan,
      removeAvoided = removeAvoided,
      clusterHasThreePartSignalOpt = Some(clusterThreePart),
      profilesByBatchIdx = profilesByBatchIdx,
      classificationByKey = classificationByKey
    )

    val offlineOnlyEntries = collectOfflineOnlyEntries(
      batch,
      offlineSeriesOrdered,
      offlineSimilarStart,
      offlineSimilarEnd,
      plan,
      removeAvoided,
      editionExcludedKeys,
      anchorBadgeProfile
    )

    val onlineSeriesOrdered = orderAndDeduplicateSeriesCached(
      batch = batch,
      anchorIdx = 0,
      anchorProfile = anchorProfile,
      rawCandidates = onlineSeriesRaw,
      feedLanguage = feedLanguage,
      plan = plan,
      removeAvoided = removeAvoided,
      clusterHasThreePartSignalOpt = Some(clusterThreePart),
      profilesByBatchIdx = profilesByBatchIdx,
      classificationByKey = classificationByKey
    )

    val onlineNonSeriesDedup = dedupResult.onlineIndices
    val onlineOnlyArr = new Array[BlendedEntryItem](onlineSeriesOrdered.length + onlineNonSeriesDedup.length)
    var ooi = 0
    while ooi < onlineSeriesOrdered.length do
      onlineOnlyArr(ooi) = onlineSeriesOrdered(ooi)
      ooi += 1
    var onj = 0
    while onj < onlineNonSeriesDedup.length do
      val bIdx = onlineNonSeriesDedup(onj)
      val gid = batch.ids(bIdx)
      val isOff = gid > 0 && offlineIdSet.contains(java.lang.Integer.valueOf(gid))
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, bIdx)
      val badge = RelatedPlannerEngine.describeRelationBadgeAt(anchorBadgeProfile, batch, bIdx, false, isOff)
      onlineOnlyArr(ooi + onj) = new BlendedEntryItem(bIdx, isOff, false, badge, isAv)
      onj += 1

    new BlendedComputeResult(
      anchorId = anchorId,
      hasExpandedOnline = hasExpandedOnline,
      seriesEntries = seriesEntries,
      nonSeriesEntries = IArray.unsafeFromArray(nonSeriesEntriesArr),
      offlineOnlyEntries = offlineOnlyEntries,
      onlineOnlyEntries = IArray.unsafeFromArray(onlineOnlyArr),
      rawOnlinePoolIndices = rankedOnlineIndices
    )
