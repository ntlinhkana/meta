package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, MutExt, SoaGuards}
import DomainTypes.{DurationMs, EpochMs, GalleryId}
import MutExt.*
import SoaGuards.EmptyInts
import java.util.Arrays
import scala.annotation.tailrec

/*
 * Closed JVM enum matching ApiCachePolicy.CacheFreshness ordinals:
 * 0=Fresh, 1=Stale, 2=Miss.
 */
enum CacheFreshness extends java.lang.Enum[CacheFreshness]:
  case Fresh, Stale, Miss
  inline def code: Int = this.ordinal

/*
 * Pure deterministic API cache key builder, TTL freshness evaluator, and
 * zero-boxing min-heap LRU eviction selector matching ApiCachePolicy.kt with
 * 100% parity. Zero Scala collections, zero Predef, zero Regex.
 */
object ApiCacheKeyEngine:

  final val DefaultTtlMs: Long = 2L * 60L * 60L * 1000L
  final val MaxDiskBytes: Long = 32L * 1024L * 1024L
  final val ClockSkewToleranceMs: Long = 5L * 60L * 1000L

  final val L1FeedCapacity: Int = 120
  final val L1DetailCapacity: Int = 128
  final val L1CommentsCapacity: Int = 60
  final val L1RelatedCapacity: Int = 60
  final val RelatedExpandedPrefix: String = "related_expanded_v4:"

  def sortPrefValue(sort: SortKind): String =
    sort match
      case SortKind.RecentAllTime  => "recent"
      case SortKind.PopularAllTime => "popular"
      case SortKind.PopularWeekly  => "popular-week"
      case SortKind.PopularDaily   => "popular-today"
      case SortKind.PopularMonth   => "popular-month"

  def evaluateFreshness(
      storedAtMs: Option[EpochMs],
      nowMs: EpochMs,
      ttlMs: DurationMs
  ): CacheFreshness =
    evaluateFreshness(storedAtMs, nowMs, ttlMs, DurationMs(ClockSkewToleranceMs))

  def evaluateFreshness(
      storedAtMs: Option[EpochMs],
      nowMs: EpochMs,
      ttlMs: DurationMs,
      clockSkewToleranceMs: DurationMs
  ): CacheFreshness =
    storedAtMs match
      case None => CacheFreshness.Miss
      case Some(stored) =>
        val storedRaw = stored.raw
        if storedRaw <= 0L then CacheFreshness.Miss
        else
          val age = nowMs.raw - storedRaw
          if age >= 0L && age <= ttlMs.raw then CacheFreshness.Fresh
          else if age < 0L && age != Long.MinValue && -age <= clockSkewToleranceMs.raw then CacheFreshness.Fresh
          else CacheFreshness.Stale

  def buildTagFilterSignature(
      tagTypeIds: IArray[Int],
      tagStatusOrds: IArray[Int],
      tagIds: IArray[Int],
      removeAvoided: Boolean
  ): String =
    val suffix = if removeAvoided then "|ra=1" else "|ra=0"
    val n = tagIds.length
    if n == 0 then return suffix

    val order = new Array[Int](n)
    var i = 0
    while i < n do
      order(i) = i
      i += 1
    if n > 1 then sortTagOrderInPlace(order, tagTypeIds, tagStatusOrds, tagIds)

    val sb = new java.lang.StringBuilder(n * 12 + suffix.length)
    var k = 0
    while k < n do
      if k > 0 then sb.putChar(',')
      val idx = order(k)
      sb.putInt(tagTypeIds(idx))
      sb.putChar(':')
      sb.putInt(tagStatusOrds(idx))
      sb.putChar(':')
      sb.putInt(tagIds(idx))
      k += 1
    sb.put(suffix)
    sb.toString

  private def sortTagOrderInPlace(
      order: Array[Int],
      tagTypeIds: IArray[Int],
      tagStatusOrds: IArray[Int],
      tagIds: IArray[Int]
  ): Unit =
    def isGreater(ia: Int, ib: Int): Boolean =
      val typeCmp = Integer.compare(tagTypeIds(ia), tagTypeIds(ib))
      if typeCmp != 0 then typeCmp > 0
      else
        val statusCmp = Integer.compare(tagStatusOrds(ia), tagStatusOrds(ib))
        if statusCmp != 0 then statusCmp > 0
        else Integer.compare(tagIds(ia), tagIds(ib)) > 0

    @tailrec
    def siftDownMax(size: Int, idx: Int, item: Int): Unit =
      val left = (idx << 1) + 1
      if left >= size then order(idx) = item
      else
        val right = left + 1
        val largest =
          if right < size && isGreater(order(right), order(left)) then right
          else left
        if isGreater(order(largest), item) then
          order(idx) = order(largest)
          siftDownMax(size, largest, item)
        else
          order(idx) = item

    val n = order.length
    var start = (n >>> 1) - 1
    while start >= 0 do
      siftDownMax(n, start, order(start))
      start -= 1
    var end = n - 1
    while end > 0 do
      val maxIdx = order(0)
      val last = order(end)
      order(end) = maxIdx
      siftDownMax(end, 0, last)
      end -= 1

  def buildFeedCacheKey(
      scope: String,
      query: String,
      sort: SortKind,
      feedLanguage: QueryLanguage,
      tagSignature: String,
      page: Int
  ): String =
    val normScope = CharScan.trimLowerRoot(scope)
    val normQuery = CharScan.trimLowerRoot(query)
    val sig = CharScan.nonNull(tagSignature)
    val effPage = if page < 1 then 1 else page
    val sb = new java.lang.StringBuilder(40 + normScope.length + normQuery.length + sig.length)
    sb.put("feed:")
    sb.put(normScope)
    sb.put("|q=")
    sb.put(normQuery)
    sb.put("|s=")
    sb.put(sortPrefValue(sort))
    sb.put("|l=")
    sb.put(feedLanguage.enumName)
    sb.put("|t=")
    sb.put(sig)
    sb.put("|tt=ALL3|p=")
    sb.putInt(effPage)
    sb.toString

  def buildDetailCacheKey(galleryId: GalleryId): String =
    s"detail:${galleryId.raw}"

  def buildCommentsCacheKey(galleryId: GalleryId, page: Int): String =
    val effPage = if page < 1 then 1 else page
    s"comments:${galleryId.raw}:p$effPage"

  def buildRelatedCacheKey(galleryId: GalleryId): String =
    s"related:${galleryId.raw}"

  def buildExpandedRelatedCacheKey(
      galleryId: GalleryId,
      feedLanguage: QueryLanguage,
      tagSignature: String
  ): String =
    val sig = CharScan.nonNull(tagSignature)
    s"$RelatedExpandedPrefix${galleryId.raw}|l=${feedLanguage.enumName}|t=$sig"

  def selectEvictionIndices(
      sizes: IArray[Long],
      lastAccessedMs: IArray[Long],
      fileNames: IArray[String],
      maxBytes: Long,
      targetBytes: Long
  ): Array[Int] =
    val n = sizes.length
    if n == 0 then return EmptyInts
    val clampedMax = if maxBytes < 0L then 0L else maxBytes
    var total = 0L
    var i = 0
    while i < n do
      val sz = sizes(i)
      if sz > 0L then total += sz
      i += 1
    if total <= clampedMax then return EmptyInts

    val effectiveTarget =
      if targetBytes < 0L then 0L
      else if targetBytes > clampedMax then clampedMax
      else targetBytes
    val useFileNames = fileNames.length == n

    def isOlder(idxA: Int, idxB: Int): Boolean =
      val cmp = java.lang.Long.compare(lastAccessedMs(idxA), lastAccessedMs(idxB))
      if cmp != 0 then cmp < 0
      else if useFileNames then
        CharScan.nonNull(fileNames(idxA)).compareTo(CharScan.nonNull(fileNames(idxB))) < 0
      else idxA < idxB

    @tailrec
    def siftDownMin(heap: Array[Int], size: Int, idx: Int, item: Int): Unit =
      val left = (idx << 1) + 1
      if left >= size then heap(idx) = item
      else
        val right = left + 1
        val smallest =
          if right < size && isOlder(heap(right), heap(left)) then right
          else left
        if isOlder(heap(smallest), item) then
          heap(idx) = heap(smallest)
          siftDownMin(heap, size, smallest, item)
        else
          heap(idx) = item

    val heap = new Array[Int](n)
    var k = 0
    while k < n do
      heap(k) = k
      k += 1
    var startIdx = (n >>> 1) - 1
    while startIdx >= 0 do
      siftDownMin(heap, n, startIdx, heap(startIdx))
      startIdx -= 1

    val evict = new Array[Int](n)
    var evictCount = 0
    var heapSize = n
    while total > effectiveTarget && heapSize > 0 do
      val oldestIdx = heap(0)
      evict(evictCount) = oldestIdx
      evictCount += 1
      val sz = sizes(oldestIdx)
      if sz > 0L then total -= sz
      heapSize -= 1
      if heapSize > 0 then siftDownMin(heap, heapSize, 0, heap(heapSize))

    if evictCount == n then evict else Arrays.copyOf(evict, evictCount)
