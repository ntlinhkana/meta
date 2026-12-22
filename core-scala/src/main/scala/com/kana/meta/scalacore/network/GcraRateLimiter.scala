package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, SoaGuards}
import DomainTypes.DurationMs
import scala.annotation.switch

/*
 * Closed JVM enum matching RateLimitBucket ordinals 0..14 and exact per-minute
 * anonymous/authenticated quotas in NhentaiRateLimitInterceptor.kt.
 */
enum EndpointBucket(val anonPerMin: Int, val authPerMin: Int) extends java.lang.Enum[EndpointBucket]:
  case Search extends EndpointBucket(10, 20)
  case GalleriesList extends EndpointBucket(15, 30)
  case GalleriesPopular extends EndpointBucket(8, 8)
  case GalleriesTagged extends EndpointBucket(15, 30)
  case GalleryDetail extends EndpointBucket(20, 45)
  case GalleryRelated extends EndpointBucket(12, 30)
  case GalleryRandom extends EndpointBucket(20, 30)
  case GalleryComments extends EndpointBucket(30, 60)
  case GalleryCommentCount extends EndpointBucket(12, 20)
  case FavoritesRead extends EndpointBucket(15, 15)
  case FavoriteWrite extends EndpointBucket(15, 15)
  case UserProfile extends EndpointBucket(5, 10)
  case TagsRead extends EndpointBucket(15, 30)
  case TagsIds extends EndpointBucket(15, 15)
  case TagsSearch extends EndpointBucket(30, 30)

object EndpointBucket:
  inline given CanEqual[EndpointBucket, EndpointBucket] = CanEqual.derived
  final val WindowMs: Long = 60_000L

  def requireOrd(ord: Int): EndpointBucket =
    (ord: @switch) match
      case 0  => EndpointBucket.Search
      case 1  => EndpointBucket.GalleriesList
      case 2  => EndpointBucket.GalleriesPopular
      case 3  => EndpointBucket.GalleriesTagged
      case 4  => EndpointBucket.GalleryDetail
      case 5  => EndpointBucket.GalleryRelated
      case 6  => EndpointBucket.GalleryRandom
      case 7  => EndpointBucket.GalleryComments
      case 8  => EndpointBucket.GalleryCommentCount
      case 9  => EndpointBucket.FavoritesRead
      case 10 => EndpointBucket.FavoriteWrite
      case 11 => EndpointBucket.UserProfile
      case 12 => EndpointBucket.TagsRead
      case 13 => EndpointBucket.TagsIds
      case 14 => EndpointBucket.TagsSearch
      case _  => throw new IllegalArgumentException(s"Unknown EndpointBucket ordinal: $ord")

/*
 * Closed JVM enum matching ApiRequestPriority ordinals 0..2.
 */
enum PriorityLevel extends java.lang.Enum[PriorityLevel]:
  case Foreground, BackgroundNormal, BackgroundSpeculative

object PriorityLevel:
  inline given CanEqual[PriorityLevel, PriorityLevel] = CanEqual.derived
  def fromOrd(ord: Int): PriorityLevel =
    (ord: @switch) match
      case 0 => PriorityLevel.Foreground
      case 1 => PriorityLevel.BackgroundNormal
      case 2 => PriorityLevel.BackgroundSpeculative
      case _ => PriorityLevel.Foreground

/*
 * Closed ADT representing the stateless outcome of a rate-limit acquire or
 * 429 replay acquire evaluation.
 */
enum RateDecision:
  case Allow(permitTs: Long, nextTat: Long)
  case WaitAndAllow(waitMs: Long)
  case RejectRateLimit(retryAfterSec: Int, isLocalSynthetic: Boolean)

final class Rate429ReplayParsed(
    val backoffSeconds: Int,
    val backoffMs: Long,
    val canTransparentReplay: Boolean,
    val blockedUntilElapsedMs: Long,
    val errorWaitSeconds: Int
)

/*
 * Pure stateless GCRA + sliding-window rate limiter matching
 * NhentaiRateLimitInterceptor.kt with 100% behavioral parity.
 * Zero clocks, zero threads, zero OkHttp, zero Regex, zero Predef.
 */
object GcraRateLimiter:

  final val MaxForegroundWaitMs: Long = 9_500L
  final val MaxBackgroundNormalWaitMs: Long = 12_000L
  final val Max429RetryForegroundMs: Long = 8_500L
  final val Max429RetryBackgroundMs: Long = 12_000L
  final val ForegroundReserveRatio: Double = 0.45
  final val UnsetElapsedMs: Long = Long.MinValue / 4L
  final val Default429BackoffSeconds: Int = 15
  final val Max429BackoffSeconds: Int = 120

  /* ==================== Endpoint Classification ========================== */

  def classifyEndpointOrd(method: String, encodedPath: String): Int =
    if encodedPath == null || encodedPath.isEmpty then return -1
    var end = encodedPath.length
    while end > 0 && encodedPath.charAt(end - 1) == '/' do end -= 1
    val clean = if end == encodedPath.length then encodedPath else encodedPath.substring(0, end)
    if !clean.startsWith("/api/v2/") then -1
    else
      clean.substring(8) match
        case "search"            => EndpointBucket.Search.ordinal
        case "galleries"         => EndpointBucket.GalleriesList.ordinal
        case "galleries/popular" => EndpointBucket.GalleriesPopular.ordinal
        case "galleries/tagged"  => EndpointBucket.GalleriesTagged.ordinal
        case "galleries/random"  => EndpointBucket.GalleryRandom.ordinal
        case "favorites"         => EndpointBucket.FavoritesRead.ordinal
        case "user"              => EndpointBucket.UserProfile.ordinal
        case "tags/search"       => EndpointBucket.TagsSearch.ordinal
        case "tags/ids"          => EndpointBucket.TagsIds.ordinal
        case "tags"              => EndpointBucket.TagsRead.ordinal
        case sub if sub.startsWith("users/")       => EndpointBucket.UserProfile.ordinal
        case sub if sub.startsWith("tags/search/") => EndpointBucket.TagsSearch.ordinal
        case sub if sub.startsWith("tags/ids/")    => EndpointBucket.TagsIds.ordinal
        case sub if sub.startsWith("tags/")        => EndpointBucket.TagsRead.ordinal
        case sub if sub.startsWith("galleries/")   => classifyGallerySubPathOrd(method, sub.substring(10))
        case _                                     => -1

  private def classifyGallerySubPathOrd(method: String, tail: String): Int =
    if tail.isEmpty then return -1
    val slash = tail.indexOf('/')
    if slash < 0 then
      if CharScan.isAllAsciiDigits(tail, 0, tail.length) then EndpointBucket.GalleryDetail.ordinal
      else -1
    else if !CharScan.isAllAsciiDigits(tail, 0, slash) then -1
    else
      tail.substring(slash + 1) match
        case "related"        => EndpointBucket.GalleryRelated.ordinal
        case "comments/count" => EndpointBucket.GalleryCommentCount.ordinal
        case "comments" if CharScan.equalsIgnoreCaseAscii(method, "GET") =>
          EndpointBucket.GalleryComments.ordinal
        case "favorite"
            if CharScan.equalsIgnoreCaseAscii(method, "POST") ||
              CharScan.equalsIgnoreCaseAscii(method, "DELETE") =>
          EndpointBucket.FavoriteWrite.ordinal
        case _ => -1

  /* ==================== Quota & Burst Helpers ============================ */

  inline def limitFor(bucket: EndpointBucket, isAuthenticated: Boolean): Int =
    if isAuthenticated then bucket.authPerMin else bucket.anonPerMin

  def minSpacingMsFor(bucket: EndpointBucket, isAuthenticated: Boolean): Long =
    val lim = java.lang.Math.max(1, limitFor(bucket, isAuthenticated))
    java.lang.Math.max(1L, EndpointBucket.WindowMs / lim.toLong)

  def computeBurstAllowance(bucket: EndpointBucket, isAuthenticated: Boolean): Int =
    val limit = java.lang.Math.max(1, limitFor(bucket, isAuthenticated))
    val desired = bucket match
      case EndpointBucket.GalleriesList | EndpointBucket.GalleriesTagged =>
        if isAuthenticated then 10 else 6
      case EndpointBucket.Search =>
        if isAuthenticated then 8 else 5
      case EndpointBucket.GalleriesPopular =>
        4
      case EndpointBucket.GalleryDetail | EndpointBucket.GalleryRelated | EndpointBucket.GalleryRandom |
          EndpointBucket.GalleryComments | EndpointBucket.GalleryCommentCount |
          EndpointBucket.FavoritesRead | EndpointBucket.FavoriteWrite | EndpointBucket.UserProfile |
          EndpointBucket.TagsRead | EndpointBucket.TagsIds | EndpointBucket.TagsSearch =>
        java.lang.Math.min(limit, java.lang.Math.max(4, limit / 2))
    SoaGuards.clampInt(desired, java.lang.Math.min(2, limit), limit)

  def hasSpeculativeHeadroomCounts(
      activeCount: Int, blockedUntilMs: Long, nowMs: Long,
      bucket: EndpointBucket, isAuthenticated: Boolean
  ): Boolean =
    val limit = limitFor(bucket, isAuthenticated)
    val reserve = java.lang.Math.ceil(limit.toDouble * ForegroundReserveRatio).toInt
    blockedUntilMs <= nowMs && (limit - activeCount) > reserve

  /* ==================== Core Stateless Transitions ======================= */

  private def waitOrReject(neededMs: Long, maxWaitMs: Long, totalWaitedMs: Long): RateDecision =
    if maxWaitMs <= 0L || neededMs > maxWaitMs - totalWaitedMs then
      RateDecision.RejectRateLimit(DurationMs(neededMs).toSecondsCeilAtLeastOne, isLocalSynthetic = true)
    else
      RateDecision.WaitAndAllow(neededMs)

  def evaluateAcquireCounts(
      activeCount: Int, oldestTimestampMs: Long, nextSlotMs: Long, blockedUntilMs: Long,
      nowMs: Long, totalWaitedMs: Long, bucket: EndpointBucket,
      isAuthenticated: Boolean, priority: PriorityLevel
  ): RateDecision =
    val limit = limitFor(bucket, isAuthenticated)
    val reserve = java.lang.Math.ceil(limit.toDouble * ForegroundReserveRatio).toInt
    val minSpacingMs = minSpacingMsFor(bucket, isAuthenticated)
    val burstToleranceMs =
      java.lang.Math.max(0, computeBurstAllowance(bucket, isAuthenticated) - 1).toLong * minSpacingMs
    val maxWaitMs = priority match
      case PriorityLevel.Foreground            => MaxForegroundWaitMs
      case PriorityLevel.BackgroundNormal      => MaxBackgroundNormalWaitMs
      case PriorityLevel.BackgroundSpeculative => 0L
    val isForeground = priority match
      case PriorityLevel.Foreground                                            => true
      case PriorityLevel.BackgroundNormal | PriorityLevel.BackgroundSpeculative => false
    val oldest = if oldestTimestampMs == UnsetElapsedMs then nowMs else oldestTimestampMs

    if !isForeground && (blockedUntilMs > nowMs || (limit - activeCount) <= reserve) then
      val remainMs =
        if blockedUntilMs > nowMs then blockedUntilMs - nowMs
        else java.lang.Math.max(1_000L, (oldest + EndpointBucket.WindowMs) - nowMs)
      waitOrReject(remainMs, maxWaitMs, totalWaitedMs)
    else if blockedUntilMs > nowMs then
      waitOrReject(blockedUntilMs - nowMs, maxWaitMs, totalWaitedMs)
    else if activeCount >= limit then
      waitOrReject(java.lang.Math.max(1L, (oldest + EndpointBucket.WindowMs) - nowMs), maxWaitMs, totalWaitedMs)
    else
      val effectiveTat = if nextSlotMs == UnsetElapsedMs || nextSlotMs < nowMs then nowMs else nextSlotMs
      val allowAt = effectiveTat - burstToleranceMs
      if allowAt > nowMs then
        waitOrReject(java.lang.Math.max(1L, allowAt - nowMs), maxWaitMs, totalWaitedMs)
      else
        RateDecision.Allow(permitTs = nowMs, nextTat = effectiveTat + minSpacingMs)

  def evaluate429ReplayParsed(
      method: String, priority: PriorityLevel, hasRetryAfter: Boolean,
      retryAfterSeconds: Int, nowElapsedMs: Long, currentBlockedUntilMs: Long
  ): Rate429ReplayParsed =
    val rawBackoff = if hasRetryAfter then retryAfterSeconds else Default429BackoffSeconds
    val backoffSecs = SoaGuards.clampInt(rawBackoff, 1, Max429BackoffSeconds)
    val backoffMs = backoffSecs.toLong * 1000L
    val isGet = CharScan.equalsIgnoreCaseAscii(method, "GET")
    val canTransparentReplay = priority match
      case PriorityLevel.Foreground            => isGet && backoffMs <= Max429RetryForegroundMs
      case PriorityLevel.BackgroundNormal      => isGet && backoffMs <= Max429RetryBackgroundMs
      case PriorityLevel.BackgroundSpeculative => false
    val nextBlockedUntil = java.lang.Math.max(nowElapsedMs + backoffMs, currentBlockedUntilMs)
    val errorWaitSeconds = if hasRetryAfter then retryAfterSeconds else backoffSecs
    new Rate429ReplayParsed(backoffSecs, backoffMs, canTransparentReplay, nextBlockedUntil, errorWaitSeconds)

  def evaluateReplayAcquireCounts(
      activeCount: Int, oldestTimestampMs: Long, nextSlotMs: Long, blockedUntilMs: Long,
      nowMs: Long, bucket: EndpointBucket, isAuthenticated: Boolean
  ): RateDecision =
    val limit = limitFor(bucket, isAuthenticated)
    val minSpacingMs = minSpacingMsFor(bucket, isAuthenticated)
    if blockedUntilMs > nowMs then
      RateDecision.RejectRateLimit(DurationMs(blockedUntilMs - nowMs).toSecondsCeilAtLeastOne, true)
    else if activeCount >= limit then
      val oldest = if oldestTimestampMs == UnsetElapsedMs then nowMs else oldestTimestampMs
      val remainMs = java.lang.Math.max(1_000L, (oldest + EndpointBucket.WindowMs) - nowMs)
      RateDecision.RejectRateLimit(DurationMs(remainMs).toSecondsCeilAtLeastOne, true)
    else
      val baseTat = if nextSlotMs == UnsetElapsedMs || nextSlotMs < nowMs then nowMs else nextSlotMs
      RateDecision.Allow(permitTs = nowMs, nextTat = baseTat + minSpacingMs)

  /*
   * Strictly for pre-wire cancel or OkHttp cache-hit refund (never network errors).
   */
  def computeRefundNextSlotExact(
      remainingActiveCount: Int, currentNextSlotMs: Long, minSpacingMs: Long
  ): Long =
    if remainingActiveCount <= 0 || currentNextSlotMs == UnsetElapsedMs then UnsetElapsedMs
    else currentNextSlotMs - minSpacingMs

  def formatRateLimitMessage(isAuthenticated: Boolean, waitSeconds: Int): String =
    if !isAuthenticated then
      if waitSeconds > 0 then
        s"Rate limited (anonymous IP quota). Sign in or add an API key in Settings for 2\u00D7 higher limits, or wait ${waitSeconds}s."
      else
        "Rate limited (anonymous IP quota). Sign in or add an API key in Settings for 2\u00D7 higher limits, or wait a moment."
    else if waitSeconds > 0 then
      s"Rate limited by nhentai \u2014 wait ${waitSeconds}s and try again."
    else
      "Rate limited by nhentai \u2014 wait a moment and try again."
