package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.SoaGuards
import java.util.{Arrays, Comparator}
import scala.annotation.switch
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.util.boundary, boundary.break

final case class OtherVersionsVerifyResult(
    rankedBatchIndices: Array[Int],
    confidences: Array[Double],
    pageDeltas: Array[Int],
    isLocalFlags: Array[Boolean],
    badges: Array[Array[String]]
)

final case class OfflinePreclassifyResult(
    verified: OtherVersionsVerifyResult,
    retainedBatchIndices: Array[Int]
)

final case class BlendedEntryItem(
    batchIndex: Int,
    isOffline: Boolean,
    isSeries: Boolean,
    relationBadge: Option[String],
    isAvoided: Boolean
) derives CanEqual

final case class BlendedComputeResult(
    anchorId: Int,
    hasExpandedOnline: Boolean,
    seriesEntries: IArray[BlendedEntryItem],
    nonSeriesEntries: IArray[BlendedEntryItem],
    offlineOnlyEntries: IArray[BlendedEntryItem],
    onlineOnlyEntries: IArray[BlendedEntryItem],
    rawOnlinePoolIndices: Array[Int]
)

final case class BlendedOnlineDedupResult(
    blendedIndices: Array[Int],
    onlineIndices: Array[Int]
)

/*
 * Zero-regex Scala 3.9.0 LTS engine with 100% behavioral parity with
 * com.kana.meta.data.sync.OtherVersionsCoreEngine operating directly over
 * GalleryBatch SoA arrays.
 */
object OtherVersionsCore:

  final val MinConfidenceFloor: Double = 0.55

  type FallbackCreatorSearch = (query: Option[String], label: Option[String])

  private type CreatorTagHit = (typeId: Int, rawName: String, globalCount: Int)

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

  private val EmptyVerifyResult: OtherVersionsVerifyResult = OtherVersionsVerifyResult(
    rankedBatchIndices = new Array[Int](0),
    confidences = new Array[Double](0),
    pageDeltas = new Array[Int](0),
    isLocalFlags = new Array[Boolean](0),
    badges = new Array[Array[String]](0)
  )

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
  ): Option[CreatorTagHit] =
    boundary:
      var firstGroup: Option[CreatorTagHit] = None
      var i = 0
      val n = tagNames.length
      while i < n do
        val rawName = SeriesStemEngine.nonNull(tagNames(i))
        if !SeriesStemEngine.isTitleBlank(rawName) then
          val gCount = if i < creatorGlobalCounts.length then creatorGlobalCounts(i) else 0
          (tagTypeIds(i).toInt: @switch) match
            case DiscoveryTagConstants.TagTypeArtist =>
              break(Some((typeId = DiscoveryTagConstants.TagTypeArtist, rawName = rawName, globalCount = gCount)))
            case DiscoveryTagConstants.TagTypeGroup =>
              if firstGroup.isEmpty then
                firstGroup = Some(
                  (typeId = DiscoveryTagConstants.TagTypeGroup, rawName = rawName, globalCount = gCount)
                )
            case _ => ()
        i += 1
      firstGroup

  private def findNonOriginalParody(
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String]
  ): Option[String] =
    boundary:
      var i = 0
      val n = tagNames.length
      while i < n do
        if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeParody then
          val rawName = SeriesStemEngine.nonNull(tagNames(i))
          if !rawName.equalsIgnoreCase("original") then break(Some(rawName))
        i += 1
      None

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

    val queries = new mutable.LinkedHashSet[String]()
    val primaryCreatorOpt = findPrimaryCreator(tagTypeIds, tagNames, creatorGlobalCounts)
    val creatorClauseOpt = primaryCreatorOpt.map(c =>
      RelatedPlannerEngine.formatQueryTag(c.typeId, c.rawName, avoided = false)
    )

    val pageBandClauseOpt: Option[String] =
      if pageCount > 0 then
        val tol = math.max(8, (pageCount * 20) / 100)
        val lo = math.max(pageCount - tol, 1)
        val hi = pageCount + tol
        Some(s"pages:>=$lo pages:<=$hi")
      else None

    def formatQuotedStemQuery(rawStem: String): Option[String] =
      val cleaned = SeriesStemEngine.trimTitleWhitespace(rawStem.replace('"', ' '))
      if cleaned.isEmpty then None
      else
        val quoted = "\"" + cleaned + "\""
        creatorClauseOpt match
          case Some(cc) => Some(quoted + " " + cc)
          case None =>
            pageBandClauseOpt match
              case Some(pb) => Some(quoted + " " + pb)
              case None     => Some(quoted)

    val safeJp = SeriesStemEngine.nonNull(titleJp)
    val jpSeriesOpt =
      if !SeriesStemEngine.isTitleBlank(safeJp) then Some(SeriesStemEngine.extractSeriesStemAndPart(safeJp))
      else None
    val jpVersionOpt =
      if !SeriesStemEngine.isTitleBlank(safeJp) then Some(SeriesStemEngine.extractVersionKey(safeJp))
      else None

    val jpStemRaw = jpSeriesOpt match
      case Some(ser) if ser.cjkCount >= 2 || ser.alnumCount >= 4 => ser.queryStem
      case Some(_) | None =>
        jpVersionOpt match
          case Some(ver) if ver.cjkCount >= 2 || ver.alnumCount >= 4 => ver.queryStem
          case Some(_) | None                                        => ""
    val jpStemForQuery = SeriesStemEngine.trimTitleWhitespace(jpStemRaw)

    if !SeriesStemEngine.isTitleBlank(jpStemForQuery) then
      formatQuotedStemQuery(jpStemForQuery).foreach { q =>
        val _ = queries.add(q)
      }

    val romajiStemForQuery = SeriesStemEngine.trimTitleWhitespace(
      SeriesStemEngine.extractPreferredRomajiQueryStem(titleEn, titlePretty)
    )
    if !SeriesStemEngine.isTitleBlank(romajiStemForQuery) &&
      !romajiStemForQuery.equalsIgnoreCase(jpStemForQuery)
    then
      formatQuotedStemQuery(romajiStemForQuery).foreach { q =>
        val _ = queries.add(q)
      }

    if queries.size < 2 then
      for
        creator <- primaryCreatorOpt
        pageBand <- pageBandClauseOpt
      do
        val creatorTag = RelatedPlannerEngine.formatQueryTag(creator.typeId, creator.rawName, avoided = false)
        val nonOriginalParodyOpt = findNonOriginalParody(tagTypeIds, tagNames)
        val structuralQuery =
          if creator.globalCount >= 140 then
            nonOriginalParodyOpt match
              case Some(parodyName) =>
                val pTag = RelatedPlannerEngine.formatQueryTag(
                  DiscoveryTagConstants.TagTypeParody,
                  parodyName,
                  avoided = false
                )
                creatorTag + " " + pTag + " " + pageBand
              case None =>
                creatorTag + " " + pageBand
          else creatorTag + " " + pageBand
        val _ = queries.add(structuralQuery)

    val outLen = math.min(2, queries.size)
    val out = new Array[String](outLen)
    val iter = queries.iterator
    var idx = 0
    while idx < outLen && iter.hasNext do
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
    findPrimaryCreator(tagTypeIds, tagNames, IArray.empty) match
      case Some(creator) =>
        (
          query = Some(RelatedPlannerEngine.formatQueryTag(creator.typeId, creator.rawName, avoided = false)),
          label = Some("Search all by " + creator.rawName)
        )
      case None =>
        val romajiStem = SeriesStemEngine.trimTitleWhitespace(
          SeriesStemEngine.extractPreferredRomajiQueryStem(titleEn, titlePretty).replace('"', ' ')
        )
        if romajiStem.length >= 3 then
          (query = Some("\"" + romajiStem + "\""), label = Some("Search title on nhentai"))
        else
          val src =
            if !SeriesStemEngine.isTitleBlank(titleJp) then titleJp
            else if !SeriesStemEngine.isTitleBlank(titlePretty) then titlePretty
            else SeriesStemEngine.nonNull(titleEn)
          val jpStem = SeriesStemEngine.trimTitleWhitespace(
            SeriesStemEngine.extractVersionKey(src).queryStem.replace('"', ' ')
          )
          if jpStem.length >= 3 then
            (query = Some("\"" + jpStem + "\""), label = Some("Search title on nhentai"))
          else (query = None, label = None)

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
    val out = new ArrayBuffer[String](5)
    val isTranslated =
      boundary:
        var i = tagStart
        while i < tagEnd do
          if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeLanguage &&
            SeriesStemEngine.nonNull(tagNames(i)).equalsIgnoreCase("translated")
          then break(true)
          i += 1
        false

    language match
      case GalleryLanguage.Japanese =>
        out += (if !isTranslated then "Japanese Raw" else "Japanese")
      case GalleryLanguage.Chinese =>
        out += "Chinese"
      case GalleryLanguage.English =>
        out += "English"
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
    then out += "Uncensored"

    if SeriesStemEngine.hasColorizedMarker(
        titleJapanese = titleJp,
        titleEnglish = titleEn,
        fallbackTitle = fallbackTitle,
        tagTypeIds = tagTypeIds,
        tagNames = tagNames,
        tagStart = tagStart,
        tagEnd = tagEnd
      )
    then out += "Full Color"

    if isLocal then out += "In Library"
    out.toArray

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
      throw new IllegalArgumentException(s"anchorIdx $anchorIdx out of bounds for GalleryBatch count ${batch.count}")
    if startIdx >= endIdx then new Array[Int](0)
    else
      val anchorId = batch.ids(anchorIdx)
      val anchorFolder = SeriesStemEngine.nonNull(batch.folderPathAt(anchorIdx))
      val anchorHasFolder = !SeriesStemEngine.isTitleBlank(anchorFolder)
      val deduped = new mutable.LinkedHashMap[String, Int]()

      var idx = startIdx
      while idx < endIdx do
        if idx != anchorIdx then
          val candId = batch.ids(idx)
          val candFolder = SeriesStemEngine.nonNull(batch.folderPathAt(idx))
          val sameAsAnchor =
            (anchorId > 0 && candId == anchorId) ||
              (anchorHasFolder && candFolder == anchorFolder)
          if !sameAsAnchor then
            val dedupKey = if candId > 0 then "id:" + candId else "p:" + candFolder
            if dedupKey != "p:" then
              val prevIdx = deduped.getOrElse(dedupKey, -1)
              if prevIdx < 0 then deduped.update(dedupKey, idx)
              else
                val candTags = batch.tagEnd(idx) - batch.tagStart(idx)
                val prevTags = batch.tagEnd(prevIdx) - batch.tagStart(prevIdx)
                if candTags > prevTags || (batch.isLocalAt(idx) && !batch.isLocalAt(prevIdx)) then
                  deduped.update(dedupKey, idx)
        idx += 1

      val out = new Array[Int](deduped.size)
      val iter = deduped.valuesIterator
      var k = 0
      while iter.hasNext do
        out(k) = iter.next()
        k += 1
      out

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
    if n == 0 then SoaGuards.EmptyInts
    else
      val safeAnchorFolder = SeriesStemEngine.nonNull(anchorFolder)
      val anchorHasFolder = !SeriesStemEngine.isTitleBlank(safeAnchorFolder)
      val deduped = new mutable.LinkedHashMap[String, Int]()

      var idx = 0
      while idx < n do
        val candId = ids(idx)
        val candFolder = SeriesStemEngine.nonNull(folderPaths(idx))
        val sameAsAnchor =
          (anchorId > 0 && candId == anchorId) ||
            (anchorHasFolder && candFolder == safeAnchorFolder)
        if !sameAsAnchor then
          val dedupKey = if candId > 0 then "id:" + candId else "p:" + candFolder
          if dedupKey != "p:" then
            val prevIdx = deduped.getOrElse(dedupKey, -1)
            if prevIdx < 0 then deduped.update(dedupKey, idx)
            else if tagCounts(idx) > tagCounts(prevIdx) || (isLocalFlags(idx) && !isLocalFlags(prevIdx)) then
              deduped.update(dedupKey, idx)
        idx += 1

      if deduped.isEmpty then SoaGuards.EmptyInts
      else
        val out = new Array[Int](deduped.size)
        val iter = deduped.valuesIterator
        var k = 0
        while iter.hasNext do
          out(k) = iter.next()
          k += 1
        out

  private def buildLocalIdSet(localLibraryIds: IArray[Int]): mutable.HashSet[Int] =
    val set = new mutable.HashSet[Int]()
    var i = 0
    while i < localLibraryIds.length do
      val id = localLibraryIds(i)
      if id > 0 then
        val _ = set.add(id)
      i += 1
    set

  private def insertRankedEdition(
      batch: GalleryBatch,
      bIdx: Int,
      conf: Double,
      anchorPages: Int,
      localIdSet: mutable.HashSet[Int],
      bestByKey: mutable.LinkedHashMap[String, RankedEdition]
  ): Unit =
    val gid = batch.ids(bIdx)
    val folder = SeriesStemEngine.nonNull(batch.folderPathAt(bIdx))
    val dedupKey = if gid > 0 then "id:" + gid else "p:" + folder
    val isLocal = batch.isLocalAt(bIdx) || (gid > 0 && localIdSet.contains(gid))
    val candPages = batch.pageCountAt(bIdx).raw
    val pageDelta = if anchorPages > 0 && candPages > 0 then math.abs(candPages - anchorPages) else 0
    val badges = buildVersionBadgesAt(batch, bIdx, isLocal)
    val ranked = new RankedEdition(
      batchIndex = bIdx,
      galleryId = gid,
      confidence = conf,
      pageDelta = pageDelta,
      isLocal = isLocal,
      badges = badges
    )
    bestByKey.get(dedupKey) match
      case None =>
        bestByKey.update(dedupKey, ranked)
      case Some(prev) =>
        if ranked.confidence > prev.confidence || (ranked.isLocal && !prev.isLocal) then
          bestByKey.update(dedupKey, ranked)

  private def finalizeRankedEditions(
      bestByKey: mutable.LinkedHashMap[String, RankedEdition]
  ): OtherVersionsVerifyResult =
    val count = bestByKey.size
    if count == 0 then EmptyVerifyResult
    else
      val arr = new Array[RankedEdition](count)
      val iter = bestByKey.valuesIterator
      var k = 0
      while iter.hasNext do
        arr(k) = iter.next()
        k += 1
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
      OtherVersionsVerifyResult(
        rankedBatchIndices = outIndices,
        confidences = outConfs,
        pageDeltas = outDeltas,
        isLocalFlags = outLocal,
        badges = outBadges
      )

  def rankSameWorkEditions(
      anchorPages: Int,
      confidences: IArray[Double],
      localLibraryIds: IArray[Int],
      batch: GalleryBatch
  ): OtherVersionsVerifyResult =
    val n = batch.count
    SoaGuards.requireLength("confidences", confidences.length, n)
    if n == 0 then EmptyVerifyResult
    else
      val localIdSet = buildLocalIdSet(localLibraryIds)
      val bestByKey = new mutable.LinkedHashMap[String, RankedEdition]()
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
      localIdSet: mutable.HashSet[Int]
  ): OtherVersionsVerifyResult =
    if sameWorkEditions.isEmpty then EmptyVerifyResult
    else
      val anchorPages = batch.pageCountAt(anchorIdx).raw
      val bestByKey = new mutable.LinkedHashMap[String, RankedEdition]()
      var i = 0
      while i < sameWorkEditions.length do
        val entry = sameWorkEditions(i)
        val conf = entry.classification.confidence.raw
        if conf >= MinConfidenceFloor then
          insertRankedEdition(batch, poolBatchIndices(entry.batchIndex), conf, anchorPages, localIdSet, bestByKey)
        i += 1
      finalizeRankedEditions(bestByKey)

  def verifyAndRankCandidates(
      batch: GalleryBatch,
      anchorIdx: Int,
      localLibraryIds: IArray[Int]
  ): OtherVersionsVerifyResult =
    val poolIndices = deduplicateAndEnrichIndices(batch, anchorIdx)
    if poolIndices.isEmpty then EmptyVerifyResult
    else
      val anchorProfile = WorkRelationEngine.buildProfile(batch, anchorIdx)
      val poolProfilesArr = new Array[WorkProfile](poolIndices.length)
      var i = 0
      while i < poolIndices.length do
        poolProfilesArr(i) = WorkRelationEngine.buildProfile(batch, poolIndices(i))
        i += 1
      val classified = WorkRelationEngine.classifyPoolFromProfiles(
        anchorProfile = anchorProfile,
        candidateProfiles = IArray.unsafeFromArray(poolProfilesArr)
      )
      val localIdSet = buildLocalIdSet(localLibraryIds)
      rankSameWorkEditions(batch, anchorIdx, poolIndices, classified.sameWorkEditions, localIdSet)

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
        s"Invalid offlineCount $offlineCount for GalleryBatch count ${batch.count}"
      )

    val extraStart = 1 + offlineCount
    val poolIndices = deduplicateAndEnrichIndicesRange(batch, anchorIdx = 0, startIdx = 1, endIdx = extraStart)
    if poolIndices.isEmpty then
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
      OfflinePreclassifyResult(EmptyVerifyResult, retainedSeeds)
    else
      val anchorProfile = WorkRelationEngine.buildProfile(batch, 0)
      val poolProfilesArr = new Array[WorkProfile](poolIndices.length)
      var i = 0
      while i < poolIndices.length do
        poolProfilesArr(i) = WorkRelationEngine.buildProfile(batch, poolIndices(i))
        i += 1
      val classified = WorkRelationEngine.classifyPoolFromProfiles(
        anchorProfile = anchorProfile,
        candidateProfiles = IArray.unsafeFromArray(poolProfilesArr)
      )
      val localIdSet = buildLocalIdSet(localLibraryIds)
      val verified = rankSameWorkEditions(batch, 0, poolIndices, classified.sameWorkEditions, localIdSet)

      val retainedByKey = new mutable.LinkedHashMap[String, Int]()
      def retain(bIdx: Int): Unit =
        val gid = batch.ids(bIdx)
        val folder = SeriesStemEngine.nonNull(batch.folderPathAt(bIdx))
        val k = if gid > 0 then "id:" + gid else "p:" + folder
        if k != "p:" && !retainedByKey.contains(k) then retainedByKey.update(k, bIdx)

      var ei = 0
      while ei < classified.sameWorkEditions.length do
        retain(poolIndices(classified.sameWorkEditions(ei).batchIndex))
        ei += 1

      var si = 0
      while si < classified.seriesSiblings.length do
        retain(poolIndices(classified.seriesSiblings(si).batchIndex))
        si += 1

      if !classified.clusterHasThreePartSignal then
        val anchorCreators = new mutable.HashSet[String]()
        var ati = batch.tagStart(0)
        val atEnd = batch.tagEnd(0)
        while ati < atEnd do
          val tid = batch.tagTypeIds(ati).toInt
          if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
            val low = SeriesStemEngine.trimLowerRoot(batch.tagNames(ati))
            if low.nonEmpty then
              val _ = anchorCreators.add(low)
          ati += 1

        if anchorCreators.nonEmpty then
          var di = 0
          while di < classified.distinctWorks.length do
            val bIdx = poolIndices(classified.distinctWorks(di).batchIndex)
            val sharesCreator =
              boundary:
                var ti = batch.tagStart(bIdx)
                val tEnd = batch.tagEnd(bIdx)
                while ti < tEnd do
                  val tid = batch.tagTypeIds(ti).toInt
                  if tid == DiscoveryTagConstants.TagTypeArtist || tid == DiscoveryTagConstants.TagTypeGroup then
                    val low = SeriesStemEngine.trimLowerRoot(batch.tagNames(ti))
                    if low.nonEmpty && anchorCreators.contains(low) then break(true)
                  ti += 1
                false
            if sharesCreator then retain(bIdx)
            di += 1

      var seedIdx = extraStart
      while seedIdx < batch.count do
        retain(seedIdx)
        seedIdx += 1

      val retainedArr = new Array[Int](retainedByKey.size)
      val rIter = retainedByKey.valuesIterator
      var rk = 0
      while rIter.hasNext do
        retainedArr(rk) = rIter.next()
        rk += 1
      OfflinePreclassifyResult(verified, retainedArr)

/*
 * Zero-regex Scala 3.9.0 LTS engine with 100% behavioral parity with
 * com.kana.meta.data.sync.RelatedBlendedCoreEngine. Keeps WorkProfile reuse,
 * 3-part cluster detection, edition deduplication, series ordering, and
 * double-MMR completely internal to Scala across a single SoA crossing.
 */
object RelatedBlendedCore:

  final val DetailPreviewMinItems: Int = 8
  final val DetailSeriesExpandMinItems: Int = 3

  private type TaggedSeriesCandidate = (batchIdx: Int, isOffline: Boolean)
  private type DeduplicatedEditions = (blendedIndices: IArray[Int], onlineIndices: IArray[Int])
  private type OnlineClusterRep = (repProfile: WorkProfile, members: ArrayBuffer[Int])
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
      val partNumber: Option[Int],
      val confidence: Double
  )

  private val OrderedOnlineComparator: Comparator[OrderedOnlineItem] =
    (a: OrderedOnlineItem, b: OrderedOnlineItem) => Integer.compare(a.earliestOrder, b.earliestOrder)

  private val NumberedSlotComparator: Comparator[SeriesCandidateSlot] =
    (a: SeriesCandidateSlot, b: SeriesCandidateSlot) =>
      val ap = a.partNumber.getOrElse(Int.MaxValue)
      val bp = b.partNumber.getOrElse(Int.MaxValue)
      Integer.compare(ap, bp)

  private val UnnumberedSlotComparator: Comparator[SeriesCandidateSlot] =
    (a: SeriesCandidateSlot, b: SeriesCandidateSlot) => Integer.compare(a.galleryId, b.galleryId)

  def selectCombinedOnlineRawIndices(anchorId: Int, allIds: IArray[Int]): Array[Int] =
    val n = allIds.length
    if n == 0 then SoaGuards.EmptyInts
    else
      val seen = new mutable.HashSet[Int]()
      val out = new Array[Int](n)
      var outLen = 0
      var i = 0
      while i < n do
        val gid = allIds(i)
        if gid > 0 && gid != anchorId && seen.add(gid) then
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
        s"Invalid blendedCount $blendedCount for GalleryBatch count ${batch.count}"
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
    val offlineIdSet = new mutable.HashSet[Int]()
    var li = 0
    while li < offlineIds.length do
      val lid = offlineIds(li)
      if lid > 0 then
        val _ = offlineIdSet.add(lid)
      li += 1
    val profilesByBatchIdx = new Array[WorkProfile](batch.count)
    val profileByKey = new mutable.HashMap[String, WorkProfile]()
    var pi = 0
    while pi < batch.count do
      val prof = summaryCacheKey(batch, pi) match
        case Some(k) => profileByKey.getOrElseUpdate(k, WorkRelationEngine.buildProfile(batch, pi))
        case None    => WorkRelationEngine.buildProfile(batch, pi)
      profilesByBatchIdx(pi) = prof
      pi += 1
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
    BlendedOnlineDedupResult(blendedIndices = bOut, onlineIndices = oOut)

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

  private def summaryCacheKey(batch: GalleryBatch, idx: Int): Option[String] =
    val gid = batch.ids(idx)
    if gid > 0 then Some("id:" + gid)
    else
      val lp = SeriesStemEngine.nonNull(batch.folderPathAt(idx))
      if !SeriesStemEngine.isTitleBlank(lp) then Some("p:" + lp) else None

  private def editionPreferenceScore(
      batch: GalleryBatch,
      idx: Int,
      preferredLanguageOpt: Option[GalleryLanguage],
      offlineIds: mutable.HashSet[Int]
  ): Int =
    var score = 0
    if preferredLanguageOpt.contains(batch.languageAt(idx)) then score += 8
    val gid = batch.ids(idx)
    if batch.isLocalAt(idx) || (gid > 0 && offlineIds.contains(gid)) then score += 4
    if SeriesStemEngine.hasUncensoredMarkerAt(batch, idx) then score += 1
    score

  private def concreteLanguageOpt(lang: GalleryLanguage): Option[GalleryLanguage] =
    lang match
      case GalleryLanguage.English                       => Some(GalleryLanguage.English)
      case GalleryLanguage.Chinese                       => Some(GalleryLanguage.Chinese)
      case GalleryLanguage.Japanese                      => Some(GalleryLanguage.Japanese)
      case GalleryLanguage.All | GalleryLanguage.Unknown => None

  private def deduplicateBlendedAndOnlineEditions(
      batch: GalleryBatch,
      blendedIndices: IArray[Int],
      onlineIndices: IArray[Int],
      preferredLanguage: GalleryLanguage,
      offlineIds: mutable.HashSet[Int],
      profilesByBatchIdx: Array[WorkProfile]
  ): DeduplicatedEditions =
    val prefLangOpt = concreteLanguageOpt(preferredLanguage)
    val onlineById = new mutable.HashMap[Int, Int]()
    val onlineOrderById = new mutable.HashMap[Int, Int]()
    var oi = 0
    while oi < onlineIndices.length do
      val bIdx = onlineIndices(oi)
      val gid = batch.ids(bIdx)
      if gid > 0 && !onlineById.contains(gid) then
        onlineById.update(gid, bIdx)
        onlineOrderById.update(gid, oi)
      oi += 1

    val clusters = new ArrayBuffer[ArrayBuffer[Int]](blendedIndices.length)
    var bi = 0
    while bi < blendedIndices.length do
      val bIdx = blendedIndices(bi)
      val p = profilesByBatchIdx(bIdx)
      val matchedClusterIdx =
        boundary:
          var cIdx = 0
          while cIdx < clusters.length do
            val repIdx = blendedIndices(clusters(cIdx)(0))
            val rep = profilesByBatchIdx(repIdx)
            val threePart = p.contributesThreePartSignal || rep.contributesThreePartSignal
            if WorkRelationEngine.classifyPair(rep, p, threePart).kind == WorkRelationKind.SameWorkEdition then
              break(cIdx)
            cIdx += 1
          -1
      if matchedClusterIdx >= 0 then clusters(matchedClusterIdx) += bi
      else
        val g = new ArrayBuffer[Int](2)
        g += bi
        clusters += g
      bi += 1

    val blendedOut = new Array[Int](clusters.length)
    val onlineClusterReps = new ArrayBuffer[OnlineClusterRep](clusters.length)
    val visitedOnlineIds = new mutable.HashSet[Int]()

    var ci = 0
    while ci < clusters.length do
      val group = clusters(ci)
      if group.length == 1 then
        val onlyBatchIdx = blendedIndices(group(0))
        blendedOut(ci) = onlyBatchIdx
        val gid = batch.ids(onlyBatchIdx)
        if gid > 0 then
          val onlIdx = onlineById.getOrElse(gid, -1)
          if onlIdx >= 0 && visitedOnlineIds.add(gid) then
            val members = new ArrayBuffer[Int](2)
            members += onlIdx
            val repEntry: OnlineClusterRep = (repProfile = profilesByBatchIdx(onlyBatchIdx), members = members)
            onlineClusterReps += repEntry
      else
        var bestBatchIdx = blendedIndices(group(0))
        var bestScore = editionPreferenceScore(batch, bestBatchIdx, prefLangOpt, offlineIds)
        var onlineMembers: ArrayBuffer[Int] = null
        var k = 0
        while k < group.length do
          val candBatchIdx = blendedIndices(group(k))
          if k > 0 then
            val sc = editionPreferenceScore(batch, candBatchIdx, prefLangOpt, offlineIds)
            if sc > bestScore then
              bestScore = sc
              bestBatchIdx = candBatchIdx
          val gid = batch.ids(candBatchIdx)
          if gid > 0 then
            val onlIdx = onlineById.getOrElse(gid, -1)
            if onlIdx >= 0 && visitedOnlineIds.add(gid) then
              if onlineMembers == null then onlineMembers = new ArrayBuffer[Int](group.length)
              onlineMembers += onlIdx
          k += 1
        blendedOut(ci) = bestBatchIdx
        if onlineMembers != null then
          val repBatchIdx = blendedIndices(group(0))
          val repEntry: OnlineClusterRep = (repProfile = profilesByBatchIdx(repBatchIdx), members = onlineMembers)
          onlineClusterReps += repEntry
      ci += 1

    var ui = 0
    while ui < onlineIndices.length do
      val onlBatchIdx = onlineIndices(ui)
      val gid = batch.ids(onlBatchIdx)
      if gid > 0 && visitedOnlineIds.add(gid) then
        val p = profilesByBatchIdx(onlBatchIdx)
        val matchedIdx =
          boundary:
            var cIdx = 0
            while cIdx < onlineClusterReps.length do
              val rep = onlineClusterReps(cIdx).repProfile
              val threePart = p.contributesThreePartSignal || rep.contributesThreePartSignal
              if WorkRelationEngine.classifyPair(rep, p, threePart).kind == WorkRelationKind.SameWorkEdition then
                break(cIdx)
              cIdx += 1
            -1
        if matchedIdx >= 0 then onlineClusterReps(matchedIdx).members += onlBatchIdx
        else
          val members = new ArrayBuffer[Int](2)
          members += onlBatchIdx
          val repEntry: OnlineClusterRep = (repProfile = p, members = members)
          onlineClusterReps += repEntry
      ui += 1

    val orderedOnline = new Array[OrderedOnlineItem](onlineClusterReps.length)
    var ri = 0
    while ri < onlineClusterReps.length do
      val members = onlineClusterReps(ri).members
      var earliestOrder = Int.MaxValue
      var bestMember = members(0)
      var bestScore = Int.MinValue
      var mi = 0
      while mi < members.length do
        val mBatchIdx = members(mi)
        val ord = onlineOrderById.getOrElse(batch.ids(mBatchIdx), Int.MaxValue)
        if ord < earliestOrder then earliestOrder = ord
        val sc = editionPreferenceScore(batch, mBatchIdx, prefLangOpt, offlineIds)
        if sc > bestScore then
          bestScore = sc
          bestMember = mBatchIdx
        mi += 1
      orderedOnline(ri) = new OrderedOnlineItem(earliestOrder = earliestOrder, batchIdx = bestMember)
      ri += 1

    if orderedOnline.length > 1 then Arrays.sort(orderedOnline, OrderedOnlineComparator)
    val onlineOut = new Array[Int](orderedOnline.length)
    var ok = 0
    while ok < orderedOnline.length do
      onlineOut(ok) = orderedOnline(ok).batchIdx
      ok += 1

    (blendedIndices = IArray.unsafeFromArray(blendedOut), onlineIndices = IArray.unsafeFromArray(onlineOut))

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
      classificationByKeyOpt: Option[mutable.HashMap[String, WorkClassification]]
  ): IArray[BlendedEntryItem] =
    if rawCandidates.isEmpty then IArray.empty
    else
      val effectiveThreePart: Boolean = clusterHasThreePartSignalOpt match
        case Some(v) => v
        case None =>
          if anchorProfile.contributesThreePartSignal then true
          else
            boundary:
              var i = 0
              while i < rawCandidates.length do
                val cand = profilesByBatchIdx(rawCandidates(i).batchIdx)
                if !WorkRelationEngine.isSameIdentity(anchorProfile, cand) &&
                  cand.contributesThreePartSignal &&
                  WorkRelationEngine.belongsToAnchorSeriesCluster(anchorProfile, cand)
                then break(true)
                i += 1
              false

      val anchorPart = anchorProfile.resolvedPart(effectiveThreePart)
      val anchorId = batch.ids(anchorIdx)
      val anchorFolder = SeriesStemEngine.nonNull(batch.folderPathAt(anchorIdx))
      val anchorHasFolder = !SeriesStemEngine.isTitleBlank(anchorFolder)

      val byPart = new mutable.LinkedHashMap[Int, SeriesCandidateSlot]()
      val unnumberedClusters = new ArrayBuffer[SeriesCandidateSlot](4)
      val seenIds = new mutable.HashSet[Int]()
      val seenPaths = new mutable.HashSet[String]()
      val anchorLangOpt = concreteLanguageOpt(batch.languageAt(anchorIdx))
      val userLangOpt = concreteLanguageOpt(feedLanguage)

      def editionPriority(slot: SeriesCandidateSlot): Int =
        var p = 0
        if anchorLangOpt.contains(slot.language) then p += 8
        if userLangOpt.contains(slot.language) then p += 4
        if slot.isOffline then p += 2
        p

      def isBetterEdition(cand: SeriesCandidateSlot, cur: SeriesCandidateSlot): Boolean =
        val pDiff = editionPriority(cand) - editionPriority(cur)
        if pDiff != 0 then pDiff > 0
        else
          val cDiff = java.lang.Double.compare(cand.confidence, cur.confidence)
          if cDiff != 0 then cDiff > 0
          else cand.galleryId > cur.galleryId

      def arePairSameEdition(a: WorkProfile, b: WorkProfile): Boolean =
        if WorkRelationEngine.isSameIdentity(a, b) then true
        else
          val pairThreePart =
            effectiveThreePart || a.contributesThreePartSignal || b.contributesThreePartSignal
          WorkRelationEngine.classifyPair(a, b, pairThreePart).kind == WorkRelationKind.SameWorkEdition

      var idx = 0
      while idx < rawCandidates.length do
        val item = rawCandidates(idx)
        val bIdx = item.batchIdx
        val gid = batch.ids(bIdx)
        val lp = SeriesStemEngine.nonNull(batch.folderPathAt(bIdx))
        val isSameAnchor =
          (anchorId > 0 && gid == anchorId) || (anchorHasFolder && lp == anchorFolder)
        if !isSameAnchor then
          val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, bIdx)
          if !(removeAvoided && isAv) then
            val candProfile = profilesByBatchIdx(bIdx)
            val cacheKeyOpt = summaryCacheKey(batch, bIdx)
            val cls: WorkClassification = (classificationByKeyOpt, cacheKeyOpt) match
              case (Some(cacheMap), Some(ck)) =>
                cacheMap.getOrElseUpdate(
                  ck,
                  WorkRelationEngine.classifyPair(anchorProfile, candProfile, effectiveThreePart)
                )
              case (Some(_), None) | (None, Some(_)) | (None, None) =>
                WorkRelationEngine.classifyPair(anchorProfile, candProfile, effectiveThreePart)

            if cls.kind == WorkRelationKind.SeriesSibling then
              val partNumOpt = cls.resolvedCandidatePart.orElse(candProfile.resolvedPart(effectiveThreePart))
              val sameAsAnchorPart =
                anchorPart.isDefined && partNumOpt.isDefined && anchorPart == partNumOpt
              if !sameAsAnchorPart then
                val lpTrim = SeriesStemEngine.trimTitleWhitespace(lp)
                val uniqueOk =
                  if gid > 0 then seenIds.add(gid)
                  else lpTrim.nonEmpty && seenPaths.add(lpTrim)
                if uniqueOk then
                  val slot = new SeriesCandidateSlot(
                    batchIdx = bIdx,
                    galleryId = gid,
                    folderPath = lp,
                    language = batch.languageAt(bIdx),
                    profile = candProfile,
                    isOffline = item.isOffline,
                    isAvoided = isAv,
                    partNumber = partNumOpt.map(_.raw),
                    confidence = cls.confidence.raw
                  )
                  partNumOpt match
                    case Some(pn) =>
                      val pnRaw = pn.raw
                      byPart.get(pnRaw) match
                        case None => byPart.update(pnRaw, slot)
                        case Some(prev) =>
                          if isBetterEdition(slot, prev) then byPart.update(pnRaw, slot)
                    case None =>
                      val mergedIdx =
                        boundary:
                          var cIdx = 0
                          while cIdx < unnumberedClusters.length do
                            if arePairSameEdition(unnumberedClusters(cIdx).profile, candProfile) then
                              break(cIdx)
                            cIdx += 1
                          -1
                      if mergedIdx >= 0 then
                        if isBetterEdition(slot, unnumberedClusters(mergedIdx)) then
                          unnumberedClusters(mergedIdx) = slot
                      else unnumberedClusters += slot
        idx += 1

      val remainingUnnumbered = new ArrayBuffer[SeriesCandidateSlot](unnumberedClusters.length)
      var ui = 0
      while ui < unnumberedClusters.length do
        val unnumberedSlot = unnumberedClusters(ui)
        val matchedPartKeyOpt: Option[Int] =
          boundary:
            val pIter = byPart.iterator
            while pIter.hasNext do
              val (partKey, numberedSlot) = pIter.next()
              if arePairSameEdition(numberedSlot.profile, unnumberedSlot.profile) then
                break(Some(partKey))
            None
        matchedPartKeyOpt match
          case Some(matchedPartKey) =>
            val existing = byPart(matchedPartKey)
            if isBetterEdition(unnumberedSlot, existing) then
              byPart.update(
                matchedPartKey,
                new SeriesCandidateSlot(
                  batchIdx = unnumberedSlot.batchIdx,
                  galleryId = unnumberedSlot.galleryId,
                  folderPath = unnumberedSlot.folderPath,
                  language = unnumberedSlot.language,
                  profile = unnumberedSlot.profile,
                  isOffline = unnumberedSlot.isOffline,
                  isAvoided = unnumberedSlot.isAvoided,
                  partNumber = existing.partNumber,
                  confidence = math.max(existing.confidence, unnumberedSlot.confidence)
                )
              )
          case None =>
            remainingUnnumbered += unnumberedSlot
        ui += 1

      val numberedSorted = new Array[SeriesCandidateSlot](byPart.size)
      val npIter = byPart.valuesIterator
      var nk = 0
      while npIter.hasNext do
        numberedSorted(nk) = npIter.next()
        nk += 1
      if numberedSorted.length > 1 then Arrays.sort(numberedSorted, NumberedSlotComparator)

      val numberedIds = new mutable.HashSet[Int]()
      val numberedPaths = new mutable.HashSet[String]()
      var ni = 0
      while ni < numberedSorted.length do
        val slot = numberedSorted(ni)
        if slot.galleryId > 0 then
          val _ = numberedIds.add(slot.galleryId)
        if !SeriesStemEngine.isTitleBlank(slot.folderPath) then
          val _ = numberedPaths.add(slot.folderPath)
        ni += 1

      val filteredUnnumbered = new ArrayBuffer[SeriesCandidateSlot](remainingUnnumbered.length)
      var rui = 0
      while rui < remainingUnnumbered.length do
        val slot = remainingUnnumbered(rui)
        val dupId = slot.galleryId > 0 && numberedIds.contains(slot.galleryId)
        val dupPath =
          !SeriesStemEngine.isTitleBlank(slot.folderPath) && numberedPaths.contains(slot.folderPath)
        if !dupId && !dupPath then filteredUnnumbered += slot
        rui += 1
      val unnumberedSorted = filteredUnnumbered.toArray
      if unnumberedSorted.length > 1 then Arrays.sort(unnumberedSorted, UnnumberedSlotComparator)

      val totalOut = numberedSorted.length + unnumberedSorted.length
      val out = new Array[BlendedEntryItem](totalOut)
      var oi = 0
      while oi < numberedSorted.length do
        val slot = numberedSorted(oi)
        val badge = slot.partNumber match
          case Some(0)  => "Prologue"
          case Some(99) => "Extra"
          case Some(n)  => s"Part $n"
          case None     => "Series"
        out(oi) = BlendedEntryItem(
          batchIndex = slot.batchIdx,
          isOffline = slot.isOffline,
          isSeries = true,
          relationBadge = Some(badge),
          isAvoided = slot.isAvoided
        )
        oi += 1

      var uj = 0
      while uj < unnumberedSorted.length do
        val slot = unnumberedSorted(uj)
        out(oi + uj) = BlendedEntryItem(
          batchIndex = slot.batchIdx,
          isOffline = slot.isOffline,
          isSeries = true,
          relationBadge = Some("Series"),
          isAvoided = slot.isAvoided
        )
        uj += 1

      IArray.unsafeFromArray(out)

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
    if candCount == 0 then IArray.empty
    else
      val profilesByBatchIdx = new Array[WorkProfile](batch.count)
      val anchorProfile = WorkRelationEngine.buildProfile(batch, 0)
      profilesByBatchIdx(0) = anchorProfile
      val profileByKey = new mutable.HashMap[String, WorkProfile]()
      val rawCandidatesArr = new Array[TaggedSeriesCandidate](candCount)
      var i = 0
      while i < candCount do
        val bIdx = 1 + i
        val prof = summaryCacheKey(batch, bIdx) match
          case Some(k) => profileByKey.getOrElseUpdate(k, WorkRelationEngine.buildProfile(batch, bIdx))
          case None    => WorkRelationEngine.buildProfile(batch, bIdx)
        profilesByBatchIdx(bIdx) = prof
        rawCandidatesArr(i) = (batchIdx = bIdx, isOffline = candidateIsOfflineFlags(i))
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
        classificationByKeyOpt = None
      )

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
        s"Negative slice count: online=$onlineCount offlineSeries=$offlineSeriesCount offlineSimilar=$offlineSimilarCount"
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
    val anchorFolder = SeriesStemEngine.nonNull(batch.folderPathAt(0))
    val anchorHasFolder = !SeriesStemEngine.isTitleBlank(anchorFolder)

    val plan = RelatedPlannerEngine.buildPlanFromBatch(
      batch = batch,
      anchorIdx = 0,
      userOnlyLanguage = feedLanguage,
      avoidedTagTypeIds = avoidedTagTypeIds,
      avoidedTagNames = avoidedTagNames,
      includeSeriesTierZero = false
    )
    val anchorBadgeProfile = Some(RelatedPlannerEngine.extractAnchorBadgeProfile(batch, 0))

    val behavioralSeedIdSet = new mutable.HashSet[Int]()
    var bsi = 0
    while bsi < behavioralSeedIds.length do
      val sid = behavioralSeedIds(bsi)
      if sid > 0 && sid != anchorId then
        val _ = behavioralSeedIdSet.add(sid)
      bsi += 1

    val offlineIdSet = new mutable.HashSet[Int]()
    var oli = 0
    while oli < offlineLibraryIds.length do
      val lid = offlineLibraryIds(oli)
      if lid > 0 then
        val _ = offlineIdSet.add(lid)
      oli += 1

    val anchorProfile = WorkRelationEngine.buildProfile(batch, 0)
    val profilesByBatchIdx = new Array[WorkProfile](batch.count)
    profilesByBatchIdx(0) = anchorProfile
    val profileByKey = new mutable.HashMap[String, WorkProfile]()
    var pIdx = 1
    while pIdx < batch.count do
      val prof = summaryCacheKey(batch, pIdx) match
        case Some(k) => profileByKey.getOrElseUpdate(k, WorkRelationEngine.buildProfile(batch, pIdx))
        case None    => WorkRelationEngine.buildProfile(batch, pIdx)
      profilesByBatchIdx(pIdx) = prof
      pIdx += 1

    val clusterThreePart: Boolean =
      if anchorProfile.contributesThreePartSignal then true
      else
        boundary:
          var i = 1
          while i < batch.count do
            val cand = profilesByBatchIdx(i)
            if !WorkRelationEngine.isSameIdentity(anchorProfile, cand) &&
              cand.contributesThreePartSignal &&
              WorkRelationEngine.belongsToAnchorSeriesCluster(anchorProfile, cand)
            then break(true)
            i += 1
          false

    val classificationByKey = new mutable.HashMap[String, WorkClassification]()
    val editionExcludedKeys = new mutable.HashSet[String]()
    val onlineSeriesMatches = new mutable.HashMap[Int, WorkClassification]()
    val unifiedSeriesSiblingIndices = new ArrayBuffer[Int](16)

    var ci = 1
    while ci < batch.count do
      val cand = profilesByBatchIdx(ci)
      if !WorkRelationEngine.isSameIdentity(anchorProfile, cand) then
        val cls = summaryCacheKey(batch, ci) match
          case Some(k) =>
            classificationByKey.getOrElseUpdate(
              k,
              WorkRelationEngine.classifyPair(anchorProfile, cand, clusterThreePart)
            )
          case None =>
            WorkRelationEngine.classifyPair(anchorProfile, cand, clusterThreePart)
        cls.kind match
          case WorkRelationKind.SameWorkEdition =>
            val gid = batch.ids(ci)
            if gid > 0 then
              val _ = editionExcludedKeys.add("id:" + gid)
            val lp = SeriesStemEngine.nonNull(batch.folderPathAt(ci))
            if !SeriesStemEngine.isTitleBlank(lp) then
              val _ = editionExcludedKeys.add("p:" + lp)
          case WorkRelationKind.SeriesSibling =>
            unifiedSeriesSiblingIndices += ci
            val gid = batch.ids(ci)
            if gid > 0 then onlineSeriesMatches.update(gid, cls)
          case WorkRelationKind.DistinctWork => ()
      ci += 1

    val filteredOnlineIndices = new ArrayBuffer[Int](onlineCount)
    var oi = onlineStart
    while oi < onlineEnd do
      val gid = batch.ids(oi)
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, oi)
      if !(removeAvoided && isAv) && !editionExcludedKeys.contains("id:" + gid) then
        if onlineSeriesMatches.contains(gid) then filteredOnlineIndices += oi
        else if RelatedPlannerEngine.passesRelevanceGateAt(
            plan = plan,
            batch = batch,
            idx = oi,
            isSeriesMatch = false,
            isBehavioralSeed = behavioralSeedIdSet.contains(gid)
          )
        then filteredOnlineIndices += oi
      oi += 1

    val rankedOnlineIndices = RelatedPlannerEngine.rerankIndicesWithMmr(
      plan = plan,
      batch = batch,
      candidateIndices = IArray.unsafeFromArray(filteredOnlineIndices.toArray),
      isSeriesAtBatchIdx = idx => onlineSeriesMatches.contains(batch.ids(idx)),
      lambda = RelatedPlannerEngine.OnlineMmrLambda,
      mmrWindow = 96,
      isBehavioralSeedAtBatchIdx = idx => behavioralSeedIdSet.contains(batch.ids(idx))
    )

    val promotedOfflineSeries = new ArrayBuffer[Int](offlineSeriesCount + unifiedSeriesSiblingIndices.length)
    val promotedOfflineSeriesKeys = new mutable.HashSet[String]()
    var osi = offlineSeriesStart
    while osi < offlineSeriesEnd do
      val kOpt = summaryCacheKey(batch, osi)
      val excluded = kOpt.exists(editionExcludedKeys.contains)
      if !excluded && kOpt.forall(promotedOfflineSeriesKeys.add) then
        promotedOfflineSeries += osi
      osi += 1

    var usi = 0
    while usi < unifiedSeriesSiblingIndices.length do
      val bIdx = unifiedSeriesSiblingIndices(usi)
      val gid = batch.ids(bIdx)
      val isOfflineItem = batch.isLocalAt(bIdx) || (gid > 0 && offlineIdSet.contains(gid))
      if isOfflineItem then
        val kOpt = summaryCacheKey(batch, bIdx)
        val excluded = kOpt.exists(editionExcludedKeys.contains)
        if !excluded && kOpt.forall(promotedOfflineSeriesKeys.add) then
          promotedOfflineSeries += bIdx
      usi += 1

    val onlineSeriesRawBuf = new ArrayBuffer[TaggedSeriesCandidate](onlineSeriesMatches.size)
    var roi = 0
    while roi < rankedOnlineIndices.length do
      val bIdx = rankedOnlineIndices(roi)
      val gid = batch.ids(bIdx)
      if onlineSeriesMatches.contains(gid) then
        val tagged: TaggedSeriesCandidate = (batchIdx = bIdx, isOffline = offlineIdSet.contains(gid))
        onlineSeriesRawBuf += tagged
      roi += 1
    val onlineSeriesRaw = IArray.unsafeFromArray(onlineSeriesRawBuf.toArray)

    val rawSeriesPoolArr = new Array[TaggedSeriesCandidate](promotedOfflineSeries.length + onlineSeriesRaw.length)
    var psi = 0
    while psi < promotedOfflineSeries.length do
      rawSeriesPoolArr(psi) = (batchIdx = promotedOfflineSeries(psi), isOffline = true)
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
      classificationByKeyOpt = Some(classificationByKey)
    )

    val nonSeriesSeenIds = new mutable.HashSet[Int]()
    val nonSeriesSeenPaths = new mutable.HashSet[String]()
    var sei = 0
    while sei < seriesEntries.length do
      val bIdx = seriesEntries(sei).batchIndex
      val gid = batch.ids(bIdx)
      if gid > 0 then
        val _ = nonSeriesSeenIds.add(gid)
      val lp = SeriesStemEngine.nonNull(batch.folderPathAt(bIdx))
      if !SeriesStemEngine.isTitleBlank(lp) then
        val _ = nonSeriesSeenPaths.add(lp)
      sei += 1

    val osmIter = onlineSeriesMatches.keysIterator
    while osmIter.hasNext do
      val _ = nonSeriesSeenIds.add(osmIter.next())

    var psk = 0
    while psk < promotedOfflineSeries.length do
      val bIdx = promotedOfflineSeries(psk)
      val gid = batch.ids(bIdx)
      if gid > 0 then
        val _ = nonSeriesSeenIds.add(gid)
      val lp = SeriesStemEngine.nonNull(batch.folderPathAt(bIdx))
      if !SeriesStemEngine.isTitleBlank(lp) then
        val _ = nonSeriesSeenPaths.add(lp)
      psk += 1

    val mergedNonSeriesBuf = new ArrayBuffer[Int](offlineSimilarCount + rankedOnlineIndices.length)
    var smi = offlineSimilarStart
    while smi < offlineSimilarEnd do
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, smi)
      if !(removeAvoided && isAv) then
        val gid = batch.ids(smi)
        val lp = SeriesStemEngine.nonNull(batch.folderPathAt(smi))
        val sameAnchor =
          (anchorId > 0 && gid == anchorId) || (anchorHasFolder && lp == anchorFolder)
        if !sameAnchor then
          val kId = if gid > 0 then "id:" + gid else ""
          val kPath = if !SeriesStemEngine.isTitleBlank(lp) then "p:" + lp else ""
          if !editionExcludedKeys.contains(kId) && !editionExcludedKeys.contains(kPath) then
            val uniqueOk =
              if gid > 0 then nonSeriesSeenIds.add(gid)
              else
                val pathKey = SeriesStemEngine.trimTitleWhitespace(lp)
                pathKey.nonEmpty && nonSeriesSeenPaths.add(pathKey)
            if uniqueOk then mergedNonSeriesBuf += smi
      smi += 1

    var rni = 0
    while rni < rankedOnlineIndices.length do
      val bIdx = rankedOnlineIndices(rni)
      val gid = batch.ids(bIdx)
      if !nonSeriesSeenIds.contains(gid) && !editionExcludedKeys.contains("id:" + gid) then
        val _ = nonSeriesSeenIds.add(gid)
        mergedNonSeriesBuf += bIdx
      rni += 1

    val preferredLang =
      if feedLanguage != GalleryLanguage.All && feedLanguage != GalleryLanguage.Unknown then feedLanguage
      else batch.languageAt(0)

    val onlineNonSeriesBuf = new ArrayBuffer[Int](rankedOnlineIndices.length)
    var oni = 0
    while oni < rankedOnlineIndices.length do
      val bIdx = rankedOnlineIndices(oni)
      val gid = batch.ids(bIdx)
      if !onlineSeriesMatches.contains(gid) && !editionExcludedKeys.contains("id:" + gid) then
        onlineNonSeriesBuf += bIdx
      oni += 1

    val dedupResult = deduplicateBlendedAndOnlineEditions(
      batch = batch,
      blendedIndices = IArray.unsafeFromArray(mergedNonSeriesBuf.toArray),
      onlineIndices = IArray.unsafeFromArray(onlineNonSeriesBuf.toArray),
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
      isBehavioralSeedAtBatchIdx = idx => behavioralSeedIdSet.contains(batch.ids(idx))
    )

    val nonSeriesEntriesArr = new Array[BlendedEntryItem](mmrNonSeriesIndices.length)
    var nsi = 0
    while nsi < mmrNonSeriesIndices.length do
      val bIdx = mmrNonSeriesIndices(nsi)
      val gid = batch.ids(bIdx)
      val isOff = batch.isLocalAt(bIdx) || (gid > 0 && offlineIdSet.contains(gid))
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, bIdx)
      val badge = RelatedPlannerEngine.describeRelationBadgeAt(
        anchorProfileOpt = anchorBadgeProfile,
        batch = batch,
        candIdx = bIdx,
        isSeriesMatch = false,
        isOfflineSaved = isOff
      )
      nonSeriesEntriesArr(nsi) = BlendedEntryItem(
        batchIndex = bIdx,
        isOffline = isOff,
        isSeries = false,
        relationBadge = badge,
        isAvoided = isAv
      )
      nsi += 1

    val promotedOfflineTaggedArr = new Array[TaggedSeriesCandidate](promotedOfflineSeries.length)
    var pti = 0
    while pti < promotedOfflineSeries.length do
      promotedOfflineTaggedArr(pti) = (batchIdx = promotedOfflineSeries(pti), isOffline = true)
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
      classificationByKeyOpt = Some(classificationByKey)
    )

    val offlineOnlyBuf = new ArrayBuffer[BlendedEntryItem](offlineSeriesOrdered.length + offlineSimilarCount)
    val offSeen = new mutable.HashSet[String]()
    var ofsi = 0
    while ofsi < offlineSeriesOrdered.length do
      val entry = offlineSeriesOrdered(ofsi)
      val bIdx = entry.batchIndex
      val gid = batch.ids(bIdx)
      val lp = SeriesStemEngine.nonNull(batch.folderPathAt(bIdx))
      val kOpt =
        if gid > 0 then Some("id:" + gid)
        else if !SeriesStemEngine.isTitleBlank(lp) then Some("p:" + lp)
        else None
      kOpt.foreach { k =>
        if offSeen.add(k) then offlineOnlyBuf += entry
      }
      ofsi += 1

    var ofmi = offlineSimilarStart
    while ofmi < offlineSimilarEnd do
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, ofmi)
      if !(removeAvoided && isAv) then
        val gid = batch.ids(ofmi)
        val lp = SeriesStemEngine.nonNull(batch.folderPathAt(ofmi))
        val kOpt =
          if gid > 0 then Some("id:" + gid)
          else if !SeriesStemEngine.isTitleBlank(lp) then Some("p:" + lp)
          else None
        kOpt.foreach { k =>
          if !editionExcludedKeys.contains(k) && offSeen.add(k) then
            val badge = RelatedPlannerEngine.describeRelationBadgeAt(
              anchorProfileOpt = anchorBadgeProfile,
              batch = batch,
              candIdx = ofmi,
              isSeriesMatch = false,
              isOfflineSaved = true
            )
            offlineOnlyBuf += BlendedEntryItem(
              batchIndex = ofmi,
              isOffline = true,
              isSeries = false,
              relationBadge = badge,
              isAvoided = isAv
            )
        }
      ofmi += 1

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
      classificationByKeyOpt = Some(classificationByKey)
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
      val isOff = gid > 0 && offlineIdSet.contains(gid)
      val isAv = RelatedPlannerEngine.hasAvoidedTagAt(plan, batch, bIdx)
      val badge = RelatedPlannerEngine.describeRelationBadgeAt(
        anchorProfileOpt = anchorBadgeProfile,
        batch = batch,
        candIdx = bIdx,
        isSeriesMatch = false,
        isOfflineSaved = isOff
      )
      onlineOnlyArr(ooi + onj) = BlendedEntryItem(
        batchIndex = bIdx,
        isOffline = isOff,
        isSeries = false,
        relationBadge = badge,
        isAvoided = isAv
      )
      onj += 1

    BlendedComputeResult(
      anchorId = anchorId,
      hasExpandedOnline = hasExpandedOnline,
      seriesEntries = seriesEntries,
      nonSeriesEntries = IArray.unsafeFromArray(nonSeriesEntriesArr),
      offlineOnlyEntries = IArray.unsafeFromArray(offlineOnlyBuf.toArray),
      onlineOnlyEntries = IArray.unsafeFromArray(onlineOnlyArr),
      rawOnlinePoolIndices = rankedOnlineIndices
    )
