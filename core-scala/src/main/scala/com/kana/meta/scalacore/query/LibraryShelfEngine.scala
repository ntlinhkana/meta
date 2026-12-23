package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.{CharScan, MutExt, SoaGuards}
import MutExt.*
import SoaGuards.EmptyInts
import java.io.File
import java.util.{Arrays, Comparator, HashSet, LinkedHashMap, Locale}
import scala.annotation.{switch, tailrec}

/*
 * Closed JVM enum matching TriStateFilterChipState codes (0=Off, 1=Include, 2=Exclude).
 */
enum TriStateFilter extends java.lang.Enum[TriStateFilter]:
  case Off, Include, Exclude
  inline def code: Int = this.ordinal

object TriStateFilter:
  inline given CanEqual[TriStateFilter, TriStateFilter] = CanEqual.derived

  def fromCode(code: Int): TriStateFilter =
    (code: @switch) match
      case 1 => Include
      case 2 => Exclude
      case _ => Off

/*
 * Closed JVM enum matching LibraryProgressBucket ordinals (0=Unread, 1=InProgress, 2=Completed).
 */
enum ProgressBucket extends java.lang.Enum[ProgressBucket]:
  case Unread, InProgress, Completed
  inline def code: Int = this.ordinal

object ProgressBucket:
  def classify(resumePage: Int, totalPages: Int): ProgressBucket =
    if totalPages > 0 && resumePage >= totalPages then Completed
    else if resumePage > 1 then InProgress
    else Unread

/*
 * Closed JVM enum matching LibraryLengthBucket ordinals (0=Short, 1=Medium, 2=Long).
 */
enum LengthBucket extends java.lang.Enum[LengthBucket]:
  case Short, Medium, Long
  inline def code: Int = this.ordinal

object LengthBucket:
  def classify(pageCount: Int): LengthBucket =
    if pageCount >= 80 then Long
    else if pageCount >= 25 then Medium
    else Short

/*
 * Closed JVM enum matching LocalContainerFormat ordinals (0=Folder, 1=Cbz, 2=Zip, 3=Pdf).
 */
enum ContainerKind extends java.lang.Enum[ContainerKind]:
  case Folder, Cbz, Zip, Pdf
  inline def code: Int = this.ordinal

object ContainerKind:
  def fromCode(code: Int): ContainerKind =
    (code: @switch) match
      case 1 => Cbz
      case 2 => Zip
      case 3 => Pdf
      case _ => Folder

/*
 * Closed JVM enum matching LibraryGroupBy storage keys (0..7).
 */
enum LibraryGroupKind extends java.lang.Enum[LibraryGroupKind]:
  case None, Artist, Group, Parody, Character, Category, Language, StorageFolder
  inline def storageKey: Int = this.ordinal

  def isSwapEligible: Boolean = this match
    case LibraryGroupKind.Artist | LibraryGroupKind.Character => true
    case LibraryGroupKind.None | LibraryGroupKind.Group | LibraryGroupKind.Parody |
        LibraryGroupKind.Category | LibraryGroupKind.Language | LibraryGroupKind.StorageFolder =>
      false

object LibraryGroupKind:
  inline given CanEqual[LibraryGroupKind, LibraryGroupKind] = CanEqual.derived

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

final class GroupedSectionResult(
    val groupKey: String,
    val title: String,
    val totalCount: Int,
    val collapsed: Boolean,
    val itemIndices: Array[Int]
)

/*
 * Pure zero-regex, zero-Predef, zero-scala.collection local library policy
 * engine: tri-state facet filtering, smart shelf preset arrays, continue-reading
 * rail selection, and 8-field dynamic grouping with two-token name-swap
 * canonicalization matching LibraryShelfPolicy.kt with 100% parity.
 */
object LibraryShelfEngine:

  private final val UnspecifiedKey: String = "__unspecified__"
  private val EmptyGroups: IArray[GroupedSectionResult] =
    IArray.unsafeFromArray(new Array[GroupedSectionResult](0))

  private final class IntList(initialCap: Int):
    private var buf: Array[Int] = new Array[Int](initialCap)
    var size: Int = 0

    def add(v: Int): Unit =
      if size == buf.length then buf = Arrays.copyOf(buf, buf.length << 1)
      buf(size) = v
      size += 1

    def toArray: Array[Int] =
      if size == 0 then EmptyInts
      else if size == buf.length then buf
      else Arrays.copyOf(buf, size)

  private final class GroupBucket(val key: String):
    val items: IntList = new IntList(4)
    val labelCounts: LinkedHashMap[String, Integer] = new LinkedHashMap[String, Integer](4)

    def record(idx: Int, displayForm: String): Unit =
      items.add(idx)
      val prev = labelCounts.get(displayForm)
      val next = if prev == null then 1 else prev.intValue() + 1
      labelCounts.putUnit(displayForm, Integer.valueOf(next))

    def bestTitle(fallback: String): String =
      var bestLabel = fallback
      var bestCount = -1
      val iter = labelCounts.entrySet().iterator()
      while iter.hasNext do
        val entry = iter.next()
        val cnt = entry.getValue.intValue()
        if cnt > bestCount then
          bestCount = cnt
          bestLabel = entry.getKey
      bestLabel

  /*
   * Direct flat 15-slot preset tri-state vector:
   * [0..2]=progress, [3..6]=format, [7..11]=language, [12..14]=length.
   */
  def presetFilterTriStates(presetOrd: Int): Array[Int] =
    val out = new Array[Int](15)
    (presetOrd: @switch) match
      case 1 =>
        out(1) = TriStateFilter.Include.code
      case 2 =>
        out(14) = TriStateFilter.Include.code
      case 3 =>
        out(4) = TriStateFilter.Include.code
        out(5) = TriStateFilter.Include.code
        out(6) = TriStateFilter.Include.code
      case _ =>
        out(0) = TriStateFilter.Include.code
        out(12) = TriStateFilter.Include.code
    out

  private def hasActiveCode(codes: IArray[Int], expectedLen: Int): Boolean =
    val limit = java.lang.Math.min(codes.length, expectedLen)
    var i = 0
    while i < limit do
      TriStateFilter.fromCode(codes(i)) match
        case TriStateFilter.Include | TriStateFilter.Exclude => return true
        case TriStateFilter.Off                              => ()
      i += 1
    false

  private def facetMatches(valueOrd: Int, codes: IArray[Int], expectedLen: Int): Boolean =
    val limit = java.lang.Math.min(codes.length, expectedLen)
    if limit == 0 then return true
    if valueOrd >= 0 && valueOrd < limit && TriStateFilter.fromCode(codes(valueOrd)) == TriStateFilter.Exclude then
      return false
    var hasInclude = false
    var i = 0
    while i < limit do
      TriStateFilter.fromCode(codes(i)) match
        case TriStateFilter.Include =>
          if i == valueOrd then return true
          hasInclude = true
        case TriStateFilter.Off | TriStateFilter.Exclude => ()
      i += 1
    !hasInclude

  def matchesFilter(
      itemId: Int,
      isFavorite: Boolean,
      pageCount: Int,
      formatKind: ContainerKind,
      language: QueryLanguage,
      resumePage: Int,
      progressCodes: IArray[Int],
      formatCodes: IArray[Int],
      languageCodes: IArray[Int],
      lengthCodes: IArray[Int],
      favoritesOnly: Boolean
  ): Boolean =
    val isActive =
      favoritesOnly ||
        hasActiveCode(progressCodes, 3) ||
        hasActiveCode(formatCodes, 4) ||
        hasActiveCode(languageCodes, 5) ||
        hasActiveCode(lengthCodes, 3)
    if !isActive then return true
    if favoritesOnly && (itemId <= 0 || !isFavorite) then return false

    val progressBucket = ProgressBucket.classify(resumePage, pageCount)
    if !facetMatches(progressBucket.code, progressCodes, 3) then return false
    if !facetMatches(formatKind.code, formatCodes, 4) then return false

    val effectiveLang = language match
      case QueryLanguage.All => QueryLanguage.Unknown
      case QueryLanguage.English | QueryLanguage.Chinese | QueryLanguage.Japanese | QueryLanguage.Unknown =>
        language
    if !facetMatches(effectiveLang.ordinalCode, languageCodes, 5) then return false

    val lengthBucket = LengthBucket.classify(pageCount)
    facetMatches(lengthBucket.code, lengthCodes, 3)

  def selectContinueReadingIndices(
      totalPages: IArray[Int],
      resumePages: IArray[Int],
      lastModifiedMs: IArray[Long],
      maxCount: Int
  ): Array[Int] =
    val n = totalPages.length
    if n == 0 || maxCount <= 0 then return EmptyInts
    val heap = new Array[Int](n)
    var m = 0
    var i = 0
    while i < n do
      val total = totalPages(i)
      val resume = resumePages(i)
      if resume > 1 && (total <= 0 || resume < total) then
        heap(m) = i
        m += 1
      i += 1
    if m == 0 then return EmptyInts

    def isBetter(ia: Int, ib: Int): Boolean =
      val cmp = java.lang.Long.compare(lastModifiedMs(ia), lastModifiedMs(ib))
      if cmp != 0 then cmp > 0 else ia < ib

    @tailrec
    def siftDown(size: Int, idx: Int, item: Int): Unit =
      val left = (idx << 1) + 1
      if left >= size then heap(idx) = item
      else
        val right = left + 1
        val best =
          if right < size && isBetter(heap(right), heap(left)) then right
          else left
        if isBetter(heap(best), item) then
          heap(idx) = heap(best)
          siftDown(size, best, item)
        else
          heap(idx) = item

    var start = (m >>> 1) - 1
    while start >= 0 do
      siftDown(m, start, heap(start))
      start -= 1

    val take = java.lang.Math.min(m, maxCount)
    val out = new Array[Int](take)
    var heapSize = m
    var r = 0
    while r < take do
      out(r) = heap(0)
      heapSize -= 1
      if heapSize > 0 then siftDown(heapSize, 0, heap(heapSize))
      r += 1
    out

  /* Exact parity with OfflineSimilarityEngine.canonicalizeTwoTokenSwapKey */
  private def canonicalizeTwoTokenSwapKey(rawName: String): String =
    val clean = CharScan.trimLowerRoot(rawName)
    val space = clean.indexOf(' ')
    if space <= 0 || space >= clean.length - 1 || clean.indexOf(' ', space + 1) >= 0 then clean
    else
      val a = clean.substring(0, space)
      val b = clean.substring(space + 1)
      if a.compareTo(b) <= 0 then a + " " + b else b + " " + a

  private def formatGroupDisplayLabel(raw: String, groupBy: LibraryGroupKind): String =
    if raw == null || raw.isEmpty then return ""
    groupBy match
      case LibraryGroupKind.StorageFolder | LibraryGroupKind.Language => raw
      case LibraryGroupKind.None | LibraryGroupKind.Artist | LibraryGroupKind.Group |
          LibraryGroupKind.Parody | LibraryGroupKind.Character | LibraryGroupKind.Category =>
        val len = raw.length
        val sb = new java.lang.StringBuilder(len)
        var capNext = true
        var i = 0
        while i < len do
          val c = raw.charAt(i)
          if capNext && Character.isLetter(c) then
            sb.putChar(Character.toUpperCase(c))
            capNext = false
          else
            sb.putChar(c)
            capNext = c == ' ' || c == '-' || c == '/'
          i += 1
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
        if idx < primaryTagNames.length then CharScan.trim(primaryTagNames(idx)) else ""
      case LibraryGroupKind.Language =>
        val lang =
          if idx < languageOrds.length then QueryLanguage.fromOrdinalSafe(languageOrds(idx))
          else QueryLanguage.Unknown
        lang match
          case QueryLanguage.English | QueryLanguage.Chinese | QueryLanguage.Japanese => lang.displayName
          case QueryLanguage.All | QueryLanguage.Unknown =>
            if idx < primaryTagNames.length then CharScan.trim(primaryTagNames(idx)) else ""
      case LibraryGroupKind.StorageFolder =>
        val path = if idx < folderPaths.length then CharScan.nonNull(folderPaths(idx)) else ""
        if path.isEmpty then ""
        else if preResolvedFolderLabels then CharScan.trim(path)
        else resolveParentFolderLabel(path)

  private def resolveParentFolderLabel(path: String): String =
    val parent = new File(path).getParentFile
    val pName = if parent != null then parent.getName else null
    if !CharScan.isBlank(pName) then CharScan.trim(pName) else CharScan.trim(path)

  def buildGroups(
      itemCount: Int,
      groupBy: LibraryGroupKind,
      primaryTagNames: IArray[String],
      languageOrds: IArray[Int],
      folderPaths: IArray[String],
      collapsedKeys: IArray[String],
      preResolvedFolderLabels: Boolean
  ): IArray[GroupedSectionResult] =
    if groupBy == LibraryGroupKind.None || itemCount <= 0 then return EmptyGroups

    val collapsedSet = new HashSet[String](collapsedKeys.length * 2 + 1)
    var ci = 0
    while ci < collapsedKeys.length do
      val k = collapsedKeys(ci)
      if k != null then collapsedSet.addUnit(k)
      ci += 1

    val buckets = new LinkedHashMap[String, GroupBucket]()
    val unspecified = new IntList(8)
    val swapEligible = groupBy.isSwapEligible
    val prefix = Integer.toString(groupBy.storageKey) + ":"

    var i = 0
    while i < itemCount do
      val primaryRaw = extractPrimaryRawValue(
        i, groupBy, primaryTagNames, languageOrds, folderPaths, preResolvedFolderLabels
      )
      if primaryRaw.isEmpty then unspecified.add(i)
      else
        val key =
          if swapEligible then prefix + canonicalizeTwoTokenSwapKey(primaryRaw)
          else prefix + primaryRaw.toLowerCase(Locale.ROOT)
        var bucket = buckets.get(key)
        if bucket == null then
          bucket = new GroupBucket(key)
          buckets.putUnit(key, bucket)
        bucket.record(i, formatGroupDisplayLabel(primaryRaw, groupBy))
      i += 1

    val sectionCount = buckets.size()
    val sorted = new Array[GroupedSectionResult](sectionCount)
    val iter = buckets.values().iterator()
    var si = 0
    while iter.hasNext do
      val b = iter.next()
      val isCollapsed = collapsedSet.contains(b.key)
      sorted(si) = new GroupedSectionResult(
        groupKey = b.key,
        title = b.bestTitle(b.key.substring(prefix.length)),
        totalCount = b.items.size,
        collapsed = isCollapsed,
        itemIndices = if isCollapsed then EmptyInts else b.items.toArray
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

    if unspecified.size == 0 then return IArray.unsafeFromArray(sorted)
    val fullUnspecKey = prefix + UnspecifiedKey
    val isCollapsed = collapsedSet.contains(fullUnspecKey)
    val out = new Array[GroupedSectionResult](sectionCount + 1)
    System.arraycopy(sorted, 0, out, 0, sectionCount)
    out(sectionCount) = new GroupedSectionResult(
      groupKey = fullUnspecKey,
      title = "Unspecified",
      totalCount = unspecified.size,
      collapsed = isCollapsed,
      itemIndices = if isCollapsed then EmptyInts else unspecified.toArray
    )
    IArray.unsafeFromArray(out)
