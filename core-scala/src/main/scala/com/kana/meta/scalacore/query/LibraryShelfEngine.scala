package com.kana.meta.scalacore.query

import java.io.File
import java.util.{Arrays, Comparator, HashSet, LinkedHashMap, Locale, Random}
import scala.annotation.{switch, tailrec}
import scala.collection.mutable.ArrayBuffer

/*
 * Closed tri-state facet chip ADT matching TriStateFilterChipState codes.
 */
enum TriStateFilter(val code: Int) derives CanEqual:
  case Off extends TriStateFilter(0)
  case Include extends TriStateFilter(1)
  case Exclude extends TriStateFilter(2)

  def nextOnTap: TriStateFilter = this match
    case TriStateFilter.Off     => TriStateFilter.Include
    case TriStateFilter.Include => TriStateFilter.Off
    case TriStateFilter.Exclude => TriStateFilter.Off

  def nextOnLongPress: TriStateFilter = this match
    case TriStateFilter.Off | TriStateFilter.Include => TriStateFilter.Exclude
    case TriStateFilter.Exclude                      => TriStateFilter.Off

object TriStateFilter:
  def fromCode(code: Int): TriStateFilter =
    (code: @switch) match
      case 1 => Include
      case 2 => Exclude
      case _ => Off

/*
 * Closed progress bucket ADT matching LibraryProgressBucket ordinals.
 */
enum ProgressBucket(val code: Int, val label: String) derives CanEqual:
  case Unread extends ProgressBucket(0, "Unread")
  case InProgress extends ProgressBucket(1, "In Progress")
  case Completed extends ProgressBucket(2, "Completed")

object ProgressBucket:
  def classify(resumePage: Int, totalPages: Int): ProgressBucket =
    if totalPages > 0 && resumePage >= totalPages then Completed
    else if resumePage > 1 then InProgress
    else Unread

/*
 * Closed length bucket ADT matching LibraryLengthBucket ordinals.
 */
enum LengthBucket(val code: Int, val label: String) derives CanEqual:
  case Short extends LengthBucket(0, "Short <25P")
  case Medium extends LengthBucket(1, "Medium 25\u201380P")
  case Long extends LengthBucket(2, "Long 80P+")

object LengthBucket:
  def classify(pageCount: Int): LengthBucket =
    if pageCount >= 80 then Long
    else if pageCount >= 25 then Medium
    else Short

/*
 * Closed container format ADT matching LocalContainerFormat ordinals.
 */
enum ContainerKind(val code: Int, val badgeLabel: String) derives CanEqual:
  case Folder extends ContainerKind(0, "Folder")
  case Cbz extends ContainerKind(1, "CBZ")
  case Zip extends ContainerKind(2, "ZIP")
  case Pdf extends ContainerKind(3, "PDF")

object ContainerKind:
  def fromCode(code: Int): ContainerKind =
    (code: @switch) match
      case 1 => Cbz
      case 2 => Zip
      case 3 => Pdf
      case _ => Folder

/*
 * Closed 8-field dynamic grouping ADT matching LibraryGroupBy storage keys.
 */
enum LibraryGroupKind(val storageKey: Int, val label: String) derives CanEqual:
  case None extends LibraryGroupKind(0, "None")
  case Artist extends LibraryGroupKind(1, "Artist")
  case Group extends LibraryGroupKind(2, "Group / Circle")
  case Parody extends LibraryGroupKind(3, "Parody / Series")
  case Character extends LibraryGroupKind(4, "Character")
  case Category extends LibraryGroupKind(5, "Category")
  case Language extends LibraryGroupKind(6, "Language")
  case StorageFolder extends LibraryGroupKind(7, "Storage Folder")

  def isSwapEligible: Boolean = this match
    case LibraryGroupKind.Artist | LibraryGroupKind.Character => true
    case LibraryGroupKind.None | LibraryGroupKind.Group | LibraryGroupKind.Parody |
        LibraryGroupKind.Category | LibraryGroupKind.Language | LibraryGroupKind.StorageFolder =>
      false

object LibraryGroupKind:
  def fromStorageKey(key: Int): LibraryGroupKind =
    (key: @switch) match
      case 1 => Artist
      case 2 => Group
      case 3 => Parody
      case 4 => Character
      case 5 => Category
      case 6 => Language
      case 7 => StorageFolder
      case _ => None

/*
 * Closed smart shelf preset ADT matching SmartShelfPreset ordinals.
 */
enum SmartShelfFilter(val code: Int, val label: String) derives CanEqual:
  case UnreadShort extends SmartShelfFilter(0, "Unread Short Reads")
  case InProgress extends SmartShelfFilter(1, "In Progress")
  case LongEpics extends SmartShelfFilter(2, "Long Epics 80P+")
  case ArchivesOnly extends SmartShelfFilter(3, "Archives (CBZ / PDF)")

object SmartShelfFilter:
  def fromCode(code: Int): SmartShelfFilter =
    (code: @switch) match
      case 0 => UnreadShort
      case 1 => InProgress
      case 2 => LongEpics
      case 3 => ArchivesOnly
      case _ => UnreadShort

/*
 * Closed filter evaluation verdict capturing why an item matched or failed.
 */
enum ShelfFilterMatch(val matched: Boolean) derives CanEqual:
  case Matched extends ShelfFilterMatch(true)
  case RejectedNotFavorite extends ShelfFilterMatch(false)
  case RejectedProgress extends ShelfFilterMatch(false)
  case RejectedFormat extends ShelfFilterMatch(false)
  case RejectedLanguage extends ShelfFilterMatch(false)
  case RejectedLength extends ShelfFilterMatch(false)

final case class LibraryFacetFilter(
    progressStates: IArray[TriStateFilter],
    formatStates: IArray[TriStateFilter],
    languageStates: IArray[TriStateFilter],
    lengthStates: IArray[TriStateFilter],
    favoritesOnly: Boolean
):
  def activeChipCount: Int =
    LibraryShelfEngine.countActiveStates(progressStates) +
      LibraryShelfEngine.countActiveStates(formatStates) +
      LibraryShelfEngine.countActiveStates(languageStates) +
      LibraryShelfEngine.countActiveStates(lengthStates) +
      (if favoritesOnly then 1 else 0)

  def isActive: Boolean = activeChipCount > 0

final case class GroupedSectionResult(
    groupKey: String,
    title: String,
    totalCount: Int,
    collapsed: Boolean,
    itemIndices: Array[Int]
)

/*
 * Pure zero-regex local library policy engine: tri-state facet filtering,
 * smart shelf counts, continue-reading rail selection, deterministic shuffle,
 * 8-field dynamic grouping with two-token name-swap canonicalization, and
 * subtitle formatting matching LibraryShelfPolicy.kt with 100% parity.
 */
object LibraryShelfEngine:

  private val UnspecifiedKey: String = "__unspecified__"
  private val EmptyIntArr: Array[Int] = new Array[Int](0)

  private val OffProgress: IArray[TriStateFilter] =
    IArray(TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Off)
  private val OffFormats: IArray[TriStateFilter] =
    IArray(TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Off)
  private val OffLanguages: IArray[TriStateFilter] =
    IArray(TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Off)
  private val OffLengths: IArray[TriStateFilter] =
    IArray(TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Off)

  def countActiveStates(states: IArray[TriStateFilter]): Int =
    val n = states.length
    @tailrec
    def loop(i: Int, acc: Int): Int =
      if i >= n then acc
      else
        val inc = states(i) match
          case TriStateFilter.Off                         => 0
          case TriStateFilter.Include | TriStateFilter.Exclude => 1
        loop(i + 1, acc + inc)
    loop(0, 0)

  def decodeTriStates(codes: Array[Int], expectedLen: Int): IArray[TriStateFilter] =
    val arr = new Array[TriStateFilter](expectedLen)
    val srcLen = if codes == null then 0 else codes.length
    var i = 0
    while i < expectedLen do
      arr(i) = if i < srcLen then TriStateFilter.fromCode(codes(i)) else TriStateFilter.Off
      i += 1
    IArray.unsafeFromArray(arr)

  def filterForPreset(preset: SmartShelfFilter): LibraryFacetFilter =
    preset match
      case SmartShelfFilter.UnreadShort =>
        LibraryFacetFilter(
          progressStates = IArray(TriStateFilter.Include, TriStateFilter.Off, TriStateFilter.Off),
          formatStates = OffFormats,
          languageStates = OffLanguages,
          lengthStates = IArray(TriStateFilter.Include, TriStateFilter.Off, TriStateFilter.Off),
          favoritesOnly = false
        )
      case SmartShelfFilter.InProgress =>
        LibraryFacetFilter(
          progressStates = IArray(TriStateFilter.Off, TriStateFilter.Include, TriStateFilter.Off),
          formatStates = OffFormats,
          languageStates = OffLanguages,
          lengthStates = OffLengths,
          favoritesOnly = false
        )
      case SmartShelfFilter.LongEpics =>
        LibraryFacetFilter(
          progressStates = OffProgress,
          formatStates = OffFormats,
          languageStates = OffLanguages,
          lengthStates = IArray(TriStateFilter.Off, TriStateFilter.Off, TriStateFilter.Include),
          favoritesOnly = false
        )
      case SmartShelfFilter.ArchivesOnly =>
        LibraryFacetFilter(
          progressStates = OffProgress,
          formatStates = IArray(
            TriStateFilter.Off,
            TriStateFilter.Include,
            TriStateFilter.Include,
            TriStateFilter.Include
          ),
          languageStates = OffLanguages,
          lengthStates = OffLengths,
          favoritesOnly = false
        )

  private def facetMatches(valueOrd: Int, rules: IArray[TriStateFilter]): Boolean =
    val n = rules.length
    if n == 0 then true
    else if valueOrd >= 0 && valueOrd < n && rules(valueOrd) == TriStateFilter.Exclude then false
    else
      @tailrec
      def loop(i: Int, hasInclude: Boolean): Boolean =
        if i >= n then !hasInclude
        else
          rules(i) match
            case TriStateFilter.Include =>
              if i == valueOrd then true
              else loop(i + 1, hasInclude = true)
            case TriStateFilter.Off | TriStateFilter.Exclude =>
              loop(i + 1, hasInclude)
      loop(0, hasInclude = false)

  def evaluateFilterMatch(
      itemId: Int,
      isFavorite: Boolean,
      pageCount: Int,
      formatKind: ContainerKind,
      language: QueryLanguage,
      resumePage: Int,
      filter: LibraryFacetFilter
  ): ShelfFilterMatch =
    if !filter.isActive then ShelfFilterMatch.Matched
    else if filter.favoritesOnly && (itemId <= 0 || !isFavorite) then
      ShelfFilterMatch.RejectedNotFavorite
    else
      val progressBucket = ProgressBucket.classify(resumePage, pageCount)
      if !facetMatches(progressBucket.code, filter.progressStates) then
        ShelfFilterMatch.RejectedProgress
      else if !facetMatches(formatKind.code, filter.formatStates) then
        ShelfFilterMatch.RejectedFormat
      else
        val effectiveLang = language match
          case QueryLanguage.All => QueryLanguage.Unknown
          case QueryLanguage.English | QueryLanguage.Chinese | QueryLanguage.Japanese | QueryLanguage.Unknown =>
            language
        if !facetMatches(effectiveLang.ordinalCode, filter.languageStates) then
          ShelfFilterMatch.RejectedLanguage
        else
          val lengthBucket = LengthBucket.classify(pageCount)
          if !facetMatches(lengthBucket.code, filter.lengthStates) then
            ShelfFilterMatch.RejectedLength
          else
            ShelfFilterMatch.Matched

  def matchesFilter(
      itemId: Int,
      isFavorite: Boolean,
      pageCount: Int,
      formatKind: ContainerKind,
      language: QueryLanguage,
      resumePage: Int,
      filter: LibraryFacetFilter
  ): Boolean =
    evaluateFilterMatch(itemId, isFavorite, pageCount, formatKind, language, resumePage, filter).matched

  def filterMatchingIndices(
      itemIds: IArray[Int],
      isFavoriteFlags: IArray[Boolean],
      pageCounts: IArray[Int],
      formatCodes: IArray[Int],
      languageOrds: IArray[Int],
      resumePages: IArray[Int],
      filter: LibraryFacetFilter
  ): Array[Int] =
    val n = itemIds.length
    if n == 0 then EmptyIntArr
    else if !filter.isActive then
      val all = new Array[Int](n)
      var i = 0
      while i < n do
        all(i) = i
        i += 1
      all
    else
      val out = new ArrayBuffer[Int](n)
      var i = 0
      while i < n do
        val verdict = evaluateFilterMatch(
          itemId = itemIds(i),
          isFavorite = isFavoriteFlags(i),
          pageCount = pageCounts(i),
          formatKind = ContainerKind.fromCode(formatCodes(i)),
          language = QueryLanguage.fromOrdinalSafe(languageOrds(i)),
          resumePage = resumePages(i),
          filter = filter
        )
        if verdict.matched then out += i
        i += 1
      out.toArray

  /*
   * Single-pass O(N) smart shelf counts aligned with SmartShelfFilter codes:
   * [0]=UnreadShort, [1]=InProgress, [2]=LongEpics, [3]=ArchivesOnly.
   */
  def computeSmartShelfCounts(
      pageCounts: IArray[Int],
      formatCodes: IArray[Int],
      resumePages: IArray[Int]
  ): Array[Int] =
    val counts = new Array[Int](4)
    val n = pageCounts.length
    var i = 0
    while i < n do
      val pages = pageCounts(i)
      val resume = resumePages(i)
      val progress = ProgressBucket.classify(resume, pages)
      val length = LengthBucket.classify(pages)
      val fmt = ContainerKind.fromCode(formatCodes(i))

      progress match
        case ProgressBucket.Unread =>
          length match
            case LengthBucket.Short => counts(0) += 1
            case LengthBucket.Medium | LengthBucket.Long => ()
        case ProgressBucket.InProgress =>
          counts(1) += 1
        case ProgressBucket.Completed => ()

      length match
        case LengthBucket.Long => counts(2) += 1
        case LengthBucket.Short | LengthBucket.Medium => ()

      fmt match
        case ContainerKind.Cbz | ContainerKind.Zip | ContainerKind.Pdf => counts(3) += 1
        case ContainerKind.Folder => ()

      i += 1
    counts

  /*
   * Exact Fisher-Yates shuffle matching java.util.Collections.shuffle(list, Random(seed)).
   */
  def deterministicShuffleIndices(count: Int, seed: Long): Array[Int] =
    if count <= 0 then EmptyIntArr
    else
      val indices = new Array[Int](count)
      var k = 0
      while k < count do
        indices(k) = k
        k += 1
      if count > 1 then
        val rnd = new Random(seed)
        @tailrec
        def loop(i: Int): Unit =
          if i > 1 then
            val j = rnd.nextInt(i)
            val tmp = indices(i - 1)
            indices(i - 1) = indices(j)
            indices(j) = tmp
            loop(i - 1)
        loop(count)
      indices

  def selectContinueReadingIndices(
      totalPages: IArray[Int],
      resumePages: IArray[Int],
      lastModifiedMs: IArray[Long],
      maxCount: Int
  ): Array[Int] =
    val n = totalPages.length
    if n == 0 || maxCount <= 0 then EmptyIntArr
    else
      val candidates = new ArrayBuffer[Int](if n < 32 then n else 32)
      var i = 0
      while i < n do
        val total = totalPages(i)
        val resume = resumePages(i)
        if resume > 1 && (total <= 0 || resume < total) then
          candidates += i
        i += 1
      val m = candidates.length
      if m == 0 then EmptyIntArr
      else
        val boxed = new Array[Integer](m)
        var j = 0
        while j < m do
          boxed(j) = Integer.valueOf(candidates(j))
          j += 1
        Arrays.sort(
          boxed,
          new Comparator[Integer]:
            override def compare(a: Integer, b: Integer): Int =
              val ia = a.intValue()
              val ib = b.intValue()
              val cmp = java.lang.Long.compare(lastModifiedMs(ib), lastModifiedMs(ia))
              if cmp != 0 then cmp else Integer.compare(ia, ib)
        )
        val take = if m > maxCount then maxCount else m
        val out = new Array[Int](take)
        var r = 0
        while r < take do
          out(r) = boxed(r).intValue()
          r += 1
        out

  /* Exact parity with OfflineSimilarityEngine.canonicalizeTwoTokenSwapKey */
  def canonicalizeTwoTokenSwapKey(rawName: String): String =
    if rawName == null then ""
    else
      val clean = OnlineQueryAst.trimUnicode(rawName).toLowerCase(Locale.ROOT)
      val space = clean.indexOf(' ')
      if space <= 0 || space >= clean.length - 1 || clean.indexOf(' ', space + 1) >= 0 then
        clean
      else
        val a = clean.substring(0, space)
        val b = clean.substring(space + 1)
        if a.compareTo(b) <= 0 then a + " " + b else b + " " + a

  def formatGroupDisplayLabel(raw: String, groupBy: LibraryGroupKind): String =
    if raw == null || raw.isEmpty then ""
    else
      groupBy match
        case LibraryGroupKind.StorageFolder | LibraryGroupKind.Language =>
          raw
        case LibraryGroupKind.None | LibraryGroupKind.Artist | LibraryGroupKind.Group |
            LibraryGroupKind.Parody | LibraryGroupKind.Character | LibraryGroupKind.Category =>
          val len = raw.length
          val sb = new java.lang.StringBuilder(len)
          @tailrec
          def loop(i: Int, capNext: Boolean): Unit =
            if i < len then
              val c = raw.charAt(i)
              if capNext && Character.isLetter(c) then
                sb.append(Character.toUpperCase(c))
                loop(i + 1, capNext = false)
              else
                sb.append(c)
                loop(i + 1, capNext = c == ' ' || c == '-' || c == '/')
          loop(0, capNext = true)
          sb.toString

  private def extractPrimaryRawValue(
      idx: Int,
      groupBy: LibraryGroupKind,
      primaryTagNames: IArray[String],
      languageOrds: IArray[Int],
      folderPaths: IArray[String],
      preResolvedFolderLabels: Boolean
  ): String =
    groupBy match
      case LibraryGroupKind.None => ""
      case LibraryGroupKind.Artist | LibraryGroupKind.Group | LibraryGroupKind.Parody |
          LibraryGroupKind.Character | LibraryGroupKind.Category =>
        if idx < primaryTagNames.length then OnlineQueryAst.trimUnicode(primaryTagNames(idx))
        else ""
      case LibraryGroupKind.Language =>
        val lang =
          if idx < languageOrds.length then QueryLanguage.fromOrdinalSafe(languageOrds(idx))
          else QueryLanguage.Unknown
        lang match
          case QueryLanguage.English | QueryLanguage.Chinese | QueryLanguage.Japanese =>
            lang.displayName
          case QueryLanguage.All | QueryLanguage.Unknown =>
            if idx < primaryTagNames.length then OnlineQueryAst.trimUnicode(primaryTagNames(idx))
            else ""
      case LibraryGroupKind.StorageFolder =>
        val path = if idx < folderPaths.length && folderPaths(idx) != null then folderPaths(idx) else ""
        if path.isEmpty then ""
        else if preResolvedFolderLabels then OnlineQueryAst.trimUnicode(path)
        else
          val parent = new File(path).getParentFile
          val label =
            if parent != null then
              val pName = parent.getName
              if pName != null && !OnlineQueryAst.isUnicodeBlank(pName) then pName
              else path
            else path
          OnlineQueryAst.trimUnicode(label)

  def buildGroups(
      itemCount: Int,
      groupBy: LibraryGroupKind,
      primaryTagNames: IArray[String],
      languageOrds: IArray[Int],
      folderPaths: IArray[String],
      collapsedKeys: IArray[String]
  ): IArray[GroupedSectionResult] =
    buildGroups(
      itemCount = itemCount,
      groupBy = groupBy,
      primaryTagNames = primaryTagNames,
      languageOrds = languageOrds,
      folderPaths = folderPaths,
      collapsedKeys = collapsedKeys,
      preResolvedFolderLabels = false
    )

  def buildGroups(
      itemCount: Int,
      groupBy: LibraryGroupKind,
      primaryTagNames: IArray[String],
      languageOrds: IArray[Int],
      folderPaths: IArray[String],
      collapsedKeys: IArray[String],
      preResolvedFolderLabels: Boolean
  ): IArray[GroupedSectionResult] =
    if groupBy == LibraryGroupKind.None || itemCount <= 0 then IArray.empty
    else
      val collapsedSet = new HashSet[String](collapsedKeys.length * 2 + 1)
      var ci = 0
      while ci < collapsedKeys.length do
        val k = collapsedKeys(ci)
        if k != null then
          val _ = collapsedSet.add(k)
        ci += 1

      val buckets = new LinkedHashMap[String, ArrayBuffer[Int]]()
      val labelCountsByKey = new LinkedHashMap[String, LinkedHashMap[String, Int]]()
      val unspecifiedBucket = new ArrayBuffer[Int]()
      val swapEligible = groupBy.isSwapEligible
      val prefix = Integer.toString(groupBy.storageKey) + ":"

      var i = 0
      while i < itemCount do
        val primaryRaw = extractPrimaryRawValue(
          i,
          groupBy,
          primaryTagNames,
          languageOrds,
          folderPaths,
          preResolvedFolderLabels
        )
        if primaryRaw.isEmpty then
          unspecifiedBucket += i
        else
          val key =
            if swapEligible then prefix + canonicalizeTwoTokenSwapKey(primaryRaw)
            else prefix + primaryRaw.toLowerCase(Locale.ROOT)
          var bucket = buckets.get(key)
          if bucket == null then
            bucket = new ArrayBuffer[Int](4)
            val _ = buckets.put(key, bucket)
          bucket += i

          val displayForm = formatGroupDisplayLabel(primaryRaw, groupBy)
          var forms = labelCountsByKey.get(key)
          if forms == null then
            forms = new LinkedHashMap[String, Int](4)
            val _ = labelCountsByKey.put(key, forms)
          val prevCount = forms.getOrDefault(displayForm, 0)
          val _ = forms.put(displayForm, prevCount + 1)
        i += 1

      val sectionCount = buckets.size()
      val sorted = new Array[GroupedSectionResult](sectionCount)
      val iter = buckets.entrySet().iterator()
      var si = 0
      while iter.hasNext do
        val entry = iter.next()
        val key = entry.getKey
        val bucketItems = entry.getValue
        val forms = labelCountsByKey.get(key)
        var bestLabel = key.substring(prefix.length)
        var bestCount = -1
        if forms != null then
          val fIter = forms.entrySet().iterator()
          while fIter.hasNext do
            val fe = fIter.next()
            if fe.getValue > bestCount then
              bestCount = fe.getValue
              bestLabel = fe.getKey
        val isCollapsed = collapsedSet.contains(key)
        sorted(si) = GroupedSectionResult(
          groupKey = key,
          title = bestLabel,
          totalCount = bucketItems.length,
          collapsed = isCollapsed,
          itemIndices = if isCollapsed then EmptyIntArr else bucketItems.toArray
        )
        si += 1

      Arrays.sort(
        sorted,
        new Comparator[GroupedSectionResult]:
          override def compare(a: GroupedSectionResult, b: GroupedSectionResult): Int =
            val cntCmp = Integer.compare(b.totalCount, a.totalCount)
            if cntCmp != 0 then cntCmp
            else a.title.toLowerCase(Locale.ROOT).compareTo(b.title.toLowerCase(Locale.ROOT))
      )

      if unspecifiedBucket.isEmpty then
        IArray.unsafeFromArray(sorted)
      else
        val fullUnspecKey = prefix + UnspecifiedKey
        val isCollapsed = collapsedSet.contains(fullUnspecKey)
        val unspecSection = GroupedSectionResult(
          groupKey = fullUnspecKey,
          title = "Unspecified",
          totalCount = unspecifiedBucket.length,
          collapsed = isCollapsed,
          itemIndices = if isCollapsed then EmptyIntArr else unspecifiedBucket.toArray
        )
        val out = new Array[GroupedSectionResult](sectionCount + 1)
        System.arraycopy(sorted, 0, out, 0, sectionCount)
        out(sectionCount) = unspecSection
        IArray.unsafeFromArray(out)

  def formatByteSize(bytes: Long): String =
    if bytes < 1024L then s"$bytes B"
    else
      val kb = bytes / 1024.0
      if kb < 1024.0 then String.format(Locale.US, "%.1f KB", java.lang.Double.valueOf(kb))
      else
        val mb = kb / 1024.0
        if mb < 1024.0 then String.format(Locale.US, "%.1f MB", java.lang.Double.valueOf(mb))
        else String.format(Locale.US, "%.2f GB", java.lang.Double.valueOf(mb / 1024.0))

  def formatLocalItemSubtitle(
      formatKind: ContainerKind,
      pageFileCount: Int,
      totalSizeBytes: Long
  ): String =
    val sb = new java.lang.StringBuilder(32)
    sb.append(formatKind.badgeLabel)
    if pageFileCount > 0 then
      val _ = sb.append(" \u00B7 ").append(pageFileCount).append('P')
    if totalSizeBytes > 0L then
      val _ = sb.append(" \u00B7 ").append(formatByteSize(totalSizeBytes))
    sb.toString
