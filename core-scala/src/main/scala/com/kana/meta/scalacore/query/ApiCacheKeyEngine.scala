package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.DomainTypes
import DomainTypes.{DurationMs, EpochMs, GalleryId}
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.{Arrays, Comparator, Locale}
import scala.annotation.{switch, tailrec}
import scala.collection.mutable.ArrayBuffer

/*
 * Closed cache freshness ADT matching ApiCachePolicy.CacheFreshness ordinals:
 * 0=Fresh, 1=Stale, 2=Miss.
 */
enum CacheFreshness(val code: Int) derives CanEqual:
  case Fresh extends CacheFreshness(0)
  case Stale extends CacheFreshness(1)
  case Miss extends CacheFreshness(2)

object CacheFreshness:
  def fromCode(code: Int): CacheFreshness =
    (code: @switch) match
      case 0 => Fresh
      case 1 => Stale
      case _ => Miss

/*
 * Pure deterministic API cache key builder, TTL freshness evaluator, WyHash
 * and legacy SHA-256 disk filename generator, and zero-boxing min-heap LRU
 * eviction selector matching ApiCachePolicy.kt + WyHash.kt with 100% parity.
 */
object ApiCacheKeyEngine:

  val DefaultTtlMs: Long = 2L * 60L * 60L * 1000L
  val MaxDiskBytes: Long = 32L * 1024L * 1024L
  val ClockSkewToleranceMs: Long = 5L * 60L * 1000L

  val L1FeedCapacity: Int = 120
  val L1DetailCapacity: Int = 128
  val L1CommentsCapacity: Int = 60
  val L1RelatedCapacity: Int = 60
  val RelatedExpandedPrefix: String = "related_expanded_v4:"

  private val P0: Long = 0x2d358dccaa6c78a5L
  private val P1: Long = -0x7447b46c69d15337L
  private val P2: Long = 0x4b33a62ed433d4a3L
  private val M32: Long = 0xffff_ffffL
  private val HexChars: String = "0123456789abcdef"
  private val EmptyIntArr: Array[Int] = new Array[Int](0)

  private val Sha256Digest: ThreadLocal[MessageDigest] =
    ThreadLocal.withInitial(() => MessageDigest.getInstance("SHA-256"))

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
    if n == 0 then suffix
    else
      val order = new Array[Integer](n)
      var i = 0
      while i < n do
        order(i) = Integer.valueOf(i)
        i += 1
      if n > 1 then
        Arrays.sort(
          order,
          new Comparator[Integer]:
            override def compare(a: Integer, b: Integer): Int =
              val ia = a.intValue()
              val ib = b.intValue()
              val typeCmp = Integer.compare(tagTypeIds(ia), tagTypeIds(ib))
              if typeCmp != 0 then typeCmp
              else
                val statusCmp = Integer.compare(tagStatusOrds(ia), tagStatusOrds(ib))
                if statusCmp != 0 then statusCmp
                else Integer.compare(tagIds(ia), tagIds(ib))
        )
      val sb = new java.lang.StringBuilder(n * 12 + suffix.length)
      var k = 0
      while k < n do
        if k > 0 then
          val _ = sb.append(',')
        val idx = order(k).intValue()
        sb.append(tagTypeIds(idx))
          .append(':')
          .append(tagStatusOrds(idx))
          .append(':')
          .append(tagIds(idx))
        k += 1
      sb.append(suffix)
      sb.toString

  def buildFeedCacheKey(
      scope: String,
      query: String,
      sort: SortKind,
      feedLanguage: QueryLanguage,
      tagSignature: String,
      page: Int
  ): String =
    val normScope = OnlineQueryAst.trimUnicode(scope).toLowerCase(Locale.ROOT)
    val normQuery = OnlineQueryAst.trimUnicode(query).toLowerCase(Locale.ROOT)
    val sig = if tagSignature == null then "" else tagSignature
    val effPage = if page < 1 then 1 else page
    val sb = new java.lang.StringBuilder(
      40 + normScope.length + normQuery.length + sig.length
    )
    sb.append("feed:")
      .append(normScope)
      .append("|q=")
      .append(normQuery)
      .append("|s=")
      .append(sortPrefValue(sort))
      .append("|l=")
      .append(feedLanguage.enumName)
      .append("|t=")
      .append(sig)
      .append("|tt=ALL3|p=")
      .append(effPage)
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
    val sig = if tagSignature == null then "" else tagSignature
    s"$RelatedExpandedPrefix${galleryId.raw}|l=${feedLanguage.enumName}|t=$sig"

  private inline def umulHigh(a: Long, b: Long): Long =
    val ha = a >>> 32
    val la = a & M32
    val hb = b >>> 32
    val lb = b & M32
    val rh = ha * hb
    val rm0 = ha * lb
    val rm1 = hb * la
    val rl = la * lb
    val t = rl + (rm0 << 32)
    var carry = if java.lang.Long.compareUnsigned(t, rl) < 0 then 1L else 0L
    val lo = t + (rm1 << 32)
    if java.lang.Long.compareUnsigned(lo, t) < 0 then carry += 1L
    rh + (rm0 >>> 32) + (rm1 >>> 32) + carry

  private inline def wymix(a: Long, b: Long): Long =
    (a * b) ^ umulHigh(a, b)

  private inline def pack4Chars(s: String, offset: Int): Long =
    (s.charAt(offset).toLong & 0xffffL) |
      ((s.charAt(offset + 1).toLong & 0xffffL) << 16) |
      ((s.charAt(offset + 2).toLong & 0xffffL) << 32) |
      ((s.charAt(offset + 3).toLong & 0xffffL) << 48)

  def wyHashString64(s: String, seedIn: Long): Long =
    val charLen = s.length
    var seed = seedIn ^ wymix(seedIn ^ P0, P1)
    var i = 0
    while i + 8 <= charLen do
      val w0 = pack4Chars(s, i)
      val w1 = pack4Chars(s, i + 4)
      seed = wymix(w0 ^ P1, w1 ^ seed)
      i += 8
    var tail0 = 0L
    var tail1 = 0L
    val rem = charLen - i
    var k = 0
    while k < rem do
      val c = s.charAt(i + k).toLong & 0xffffL
      if k < 4 then tail0 = tail0 | (c << (k * 16))
      else tail1 = tail1 | (c << ((k - 4) * 16))
      k += 1
    val a = tail0 ^ P1
    val b = tail1 ^ seed
    val lo = a * b
    val hi = umulHigh(a, b)
    wymix(lo ^ P0 ^ (charLen.toLong << 1), hi ^ P1)

  private def writeHex16(dst: Array[Char], start: Int, value: Long): Int =
    var i = 15
    while i >= 0 do
      dst(start + (15 - i)) = HexChars.charAt(((value >>> (i * 4)) & 0xfL).toInt)
      i -= 1
    start + 16

  def diskFileNameForKey(rawKey: String, prefix: String): String =
    val key = if rawKey == null then "" else rawKey
    val pref = if prefix == null then "" else prefix
    val h1 = wyHashString64(key, 0L)
    val h2 = wyHashString64(key, P2)
    val suffix = ".json"
    val sep = if pref.nonEmpty then 1 else 0
    val out = new Array[Char](pref.length + sep + 32 + suffix.length)
    var pos = 0
    var i = 0
    while i < pref.length do
      out(pos) = pref.charAt(i)
      pos += 1
      i += 1
    if sep != 0 then
      out(pos) = '_'
      pos += 1
    pos = writeHex16(out, pos, h1)
    pos = writeHex16(out, pos, h2)
    var j = 0
    while j < suffix.length do
      out(pos) = suffix.charAt(j)
      pos += 1
      j += 1
    new String(out)

  def legacySha256DiskFileNameForKey(rawKey: String, prefix: String): String =
    val key = if rawKey == null then "" else rawKey
    val pref = if prefix == null then "" else prefix
    val md = Sha256Digest.get()
    md.reset()
    val digest = md.digest(key.getBytes(StandardCharsets.UTF_8))
    val sb = new java.lang.StringBuilder(pref.length + 46)
    sb.append(pref).append('_')
    var i = 0
    while i < 20 do
      val b = digest(i).toInt & 0xff
      sb.append(HexChars.charAt(b >>> 4))
      sb.append(HexChars.charAt(b & 0x0f))
      i += 1
    sb.append(".json")
    sb.toString

  def isLegacy40HexFileName(fileName: String): Boolean =
    if fileName == null then false
    else
      val us = fileName.lastIndexOf('_')
      if us <= 0 || !fileName.endsWith(".json") then false
      else (fileName.length - (us + 1) - 5) == 40

  def selectEvictionIndices(
      sizes: IArray[Long],
      lastModifiedMs: IArray[Long],
      maxBytes: Long
  ): Array[Int] =
    val clampedMax = if maxBytes < 0L then 0L else maxBytes
    val target = (clampedMax / 100L) * 85L + ((clampedMax % 100L) * 85L) / 100L
    selectEvictionIndices(
      sizes = sizes,
      lastAccessedMs = lastModifiedMs,
      fileNames = IArray.empty,
      maxBytes = clampedMax,
      targetBytes = target
    )

  def selectEvictionIndices(
      sizes: IArray[Long],
      lastAccessedMs: IArray[Long],
      fileNames: IArray[String],
      maxBytes: Long,
      targetBytes: Long
  ): Array[Int] =
    val n = sizes.length
    if n == 0 then EmptyIntArr
    else
      val clampedMax = if maxBytes < 0L then 0L else maxBytes
      var total = 0L
      var i = 0
      while i < n do
        val sz = sizes(i)
        if sz > 0L then total += sz
        i += 1

      if total <= clampedMax then EmptyIntArr
      else
        val effectiveTarget =
          if targetBytes < 0L then 0L
          else if targetBytes > clampedMax then clampedMax
          else targetBytes
        val useFileNames = fileNames.length == n

        def isOlder(idxA: Int, idxB: Int): Boolean =
          val cmp = java.lang.Long.compare(lastAccessedMs(idxA), lastAccessedMs(idxB))
          if cmp != 0 then cmp < 0
          else if useFileNames then
            val fa = if fileNames(idxA) == null then "" else fileNames(idxA)
            val fb = if fileNames(idxB) == null then "" else fileNames(idxB)
            fa.compareTo(fb) < 0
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

        val evict = new ArrayBuffer[Int](16)
        var heapSize = n
        while total > effectiveTarget && heapSize > 0 do
          val oldestIdx = heap(0)
          evict += oldestIdx
          val sz = sizes(oldestIdx)
          if sz > 0L then total -= sz
          heapSize -= 1
          if heapSize > 0 then
            val moved = heap(heapSize)
            siftDownMin(heap, heapSize, 0, moved)

        evict.toArray
