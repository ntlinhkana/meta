package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.CharScan
import scala.annotation.switch

/*
 * Closed ADT matching RateLimitBucket ordinals 0..14 and exact per-minute
 * anonymous/authenticated quotas in NhentaiRateLimitInterceptor.kt.
 */
enum EndpointBucket(
    val ord: Int,
    val anonPerMin: Int,
    val authPerMin: Int,
    val windowMs: Long
) derives CanEqual:
  case Search extends EndpointBucket(0, 10, 20, 60_000L)
  case GalleriesList extends EndpointBucket(1, 15, 30, 60_000L)
  case GalleriesPopular extends EndpointBucket(2, 8, 8, 60_000L)
  case GalleriesTagged extends EndpointBucket(3, 15, 30, 60_000L)
  case GalleryDetail extends EndpointBucket(4, 20, 45, 60_000L)
  case GalleryRelated extends EndpointBucket(5, 12, 30, 60_000L)
  case GalleryRandom extends EndpointBucket(6, 20, 30, 60_000L)
  case GalleryComments extends EndpointBucket(7, 30, 60, 60_000L)
  case GalleryCommentCount extends EndpointBucket(8, 12, 20, 60_000L)
  case FavoritesRead extends EndpointBucket(9, 15, 15, 60_000L)
  case FavoriteWrite extends EndpointBucket(10, 15, 15, 60_000L)
  case UserProfile extends EndpointBucket(11, 5, 10, 60_000L)
  case TagsRead extends EndpointBucket(12, 15, 30, 60_000L)
  case TagsIds extends EndpointBucket(13, 15, 15, 60_000L)
  case TagsSearch extends EndpointBucket(14, 30, 30, 60_000L)

object EndpointBucket:
  def fromOrd(ord: Int): Option[EndpointBucket] =
    (ord: @switch) match
      case 0  => Some(EndpointBucket.Search)
      case 1  => Some(EndpointBucket.GalleriesList)
      case 2  => Some(EndpointBucket.GalleriesPopular)
      case 3  => Some(EndpointBucket.GalleriesTagged)
      case 4  => Some(EndpointBucket.GalleryDetail)
      case 5  => Some(EndpointBucket.GalleryRelated)
      case 6  => Some(EndpointBucket.GalleryRandom)
      case 7  => Some(EndpointBucket.GalleryComments)
      case 8  => Some(EndpointBucket.GalleryCommentCount)
      case 9  => Some(EndpointBucket.FavoritesRead)
      case 10 => Some(EndpointBucket.FavoriteWrite)
      case 11 => Some(EndpointBucket.UserProfile)
      case 12 => Some(EndpointBucket.TagsRead)
      case 13 => Some(EndpointBucket.TagsIds)
      case 14 => Some(EndpointBucket.TagsSearch)
      case _  => Option.empty

/*
 * Closed ADT matching ApiRequestPriority ordinals 0..2.
 */
enum PriorityLevel(val ord: Int) derives CanEqual:
  case Foreground extends PriorityLevel(0)
  case BackgroundNormal extends PriorityLevel(1)
  case BackgroundSpeculative extends PriorityLevel(2)

object PriorityLevel:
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
enum RateDecision(val ord: Int) derives CanEqual:
  case Allow(permitTs: Long, nextTat: Long) extends RateDecision(0)
  case WaitAndAllow(waitMs: Long) extends RateDecision(1)
  case RejectRateLimit(retryAfterSec: Int, isLocalSynthetic: Boolean) extends RateDecision(2)

final case class Rate429ReplayDecision(
    bucket: EndpointBucket,
    canTransparentReplay: Boolean,
    parsedRetryAfterSec: Int,
    backoffSec: Int,
    reportedWaitSec: Int,
    blockedUntilMs: Long,
    sleepMs: Long,
    errorMessage: String
)

final case class Rate429ReplayParsed(
    backoffSeconds: Int,
    backoffMs: Long,
    canTransparentReplay: Boolean,
    blockedUntilElapsedMs: Long,
    errorWaitSeconds: Int
)

/*
 * Pure stateless GCRA + sliding-window rate limiter matching
 * NhentaiRateLimitInterceptor.kt with 100% behavioral parity.
 * Zero clocks, zero threads, zero OkHttp, zero Regex.
 */
object GcraRateLimiter:

  val MaxForegroundWaitMs: Long = 9_500L
  val MaxBackgroundNormalWaitMs: Long = 12_000L
  val Max429RetryForegroundMs: Long = 8_500L
  val Max429RetryBackgroundMs: Long = 12_000L
  val ForegroundReserveRatio: Double = 0.45
  val WaitSliceMs: Long = 200L
  val UnsetElapsedMs: Long = Long.MinValue / 4L
  val Default429BackoffSeconds: Int = 15
  val Max429BackoffSeconds: Int = 120
  val MinRetryJitterMs: Long = 150L
  val MaxRetryJitterMs: Long = 400L

  private inline def ceilSecondsAtLeastOne(ms: Long): Int =
    if ms <= 0L then 1
    else if ms >= Long.MaxValue - 999L then Int.MaxValue
    else
      val s = (ms + 999L) / 1000L
      if s <= 1L then 1
      else if s >= Int.MaxValue.toLong then Int.MaxValue
      else s.toInt

  private def isAllAsciiDigits(value: String): Boolean =
    if value == null || value.isEmpty then false
    else
      var i = 0
      val len = value.length
      var ok = true
      while i < len && ok do
        if !CharScan.isAsciiDigit(value.charAt(i)) then ok = false
        i += 1
      ok

  /* ==================== Endpoint Classification ========================== */

  def classifyEndpoint(method: String, encodedPath: String): Option[EndpointBucket] =
    if encodedPath == null || encodedPath.isEmpty then Option.empty
    else
      var end = encodedPath.length
      while end > 0 && encodedPath.charAt(end - 1) == '/' do end -= 1
      val clean = if end == encodedPath.length then encodedPath else encodedPath.substring(0, end)
      if !clean.startsWith("/api/v2/") then Option.empty
      else
        val sub = clean.substring(8)
        if sub == "search" then Some(EndpointBucket.Search)
        else if sub == "galleries" then Some(EndpointBucket.GalleriesList)
        else if sub == "galleries/popular" then Some(EndpointBucket.GalleriesPopular)
        else if sub == "galleries/tagged" then Some(EndpointBucket.GalleriesTagged)
        else if sub == "galleries/random" then Some(EndpointBucket.GalleryRandom)
        else if sub == "favorites" then Some(EndpointBucket.FavoritesRead)
        else if sub == "user" || sub.startsWith("users/") then Some(EndpointBucket.UserProfile)
        else if sub == "tags/search" || sub.startsWith("tags/search/") then
          Some(EndpointBucket.TagsSearch)
        else if sub == "tags/ids" || sub.startsWith("tags/ids/") then Some(EndpointBucket.TagsIds)
        else if sub == "tags" || sub.startsWith("tags/") then Some(EndpointBucket.TagsRead)
        else if sub.startsWith("galleries/") then
          classifyGallerySubPath(method, sub.substring(10))
        else Option.empty

  private def classifyGallerySubPath(method: String, tail: String): Option[EndpointBucket] =
    if tail.isEmpty then Option.empty
    else
      val slash = tail.indexOf('/')
      if slash < 0 then
        if isAllAsciiDigits(tail) then Some(EndpointBucket.GalleryDetail) else Option.empty
      else
        val idPart = tail.substring(0, slash)
        if !isAllAsciiDigits(idPart) then Option.empty
        else
          val rest = tail.substring(slash + 1)
          if rest == "related" then Some(EndpointBucket.GalleryRelated)
          else if rest == "comments/count" then Some(EndpointBucket.GalleryCommentCount)
          else if rest == "comments" then
            if BypassRoutingFsm.equalsIgnoreCaseAscii(method, "GET") then
              Some(EndpointBucket.GalleryComments)
            else Option.empty
          else if rest == "favorite" then
            if BypassRoutingFsm.equalsIgnoreCaseAscii(method, "POST") ||
              BypassRoutingFsm.equalsIgnoreCaseAscii(method, "DELETE")
            then Some(EndpointBucket.FavoriteWrite)
            else Option.empty
          else Option.empty

  /* ==================== Quota & Burst Helpers ============================ */

  def limitFor(bucket: EndpointBucket, isAuthenticated: Boolean): Int =
    if isAuthenticated then bucket.authPerMin else bucket.anonPerMin

  def minSpacingMsFor(bucket: EndpointBucket, isAuthenticated: Boolean): Long =
    val lim = math.max(1, limitFor(bucket, isAuthenticated))
    math.max(1L, bucket.windowMs / lim.toLong)

  def computeDefaultBurstAllowance(limit: Int): Int =
    val safeLim = math.max(1, limit)
    val desired = math.min(safeLim, math.max(4, safeLim / 2))
    val lo = math.min(2, safeLim)
    if desired < lo then lo else if desired > safeLim then safeLim else desired

  def computeBurstAllowance(bucket: EndpointBucket, isAuthenticated: Boolean): Int =
    val limit = math.max(1, limitFor(bucket, isAuthenticated))
    val desired = bucket match
      case EndpointBucket.GalleriesList | EndpointBucket.GalleriesTagged =>
        if isAuthenticated then 10 else 6
      case EndpointBucket.Search =>
        if isAuthenticated then 8 else 5
      case EndpointBucket.GalleriesPopular =>
        4
      case EndpointBucket.GalleryDetail |
          EndpointBucket.GalleryRelated |
          EndpointBucket.GalleryRandom |
          EndpointBucket.GalleryComments |
          EndpointBucket.GalleryCommentCount |
          EndpointBucket.FavoritesRead |
          EndpointBucket.FavoriteWrite |
          EndpointBucket.UserProfile |
          EndpointBucket.TagsRead |
          EndpointBucket.TagsIds |
          EndpointBucket.TagsSearch =>
        math.min(limit, math.max(4, limit / 2))
    val lo = math.min(2, limit)
    if desired < lo then lo else if desired > limit then limit else desired

  /*
   * Mirrors ArrayDeque front-pruning (nowMs - oldest >= windowMs) without
   * mutating the caller's window snapshot.
   */
  private def inspectActiveWindow(
      windowTimestamps: IArray[Long],
      windowMs: Long,
      nowMs: Long
  ): (activeCount: Int, oldestActive: Long) =
    val len = windowTimestamps.length
    var firstActive = 0
    while firstActive < len && (nowMs - windowTimestamps(firstActive)) >= windowMs do
      firstActive += 1
    val activeCount = len - firstActive
    val oldest = if activeCount > 0 then windowTimestamps(firstActive) else nowMs
    (activeCount = activeCount, oldestActive = oldest)

  def countActiveInWindow(
      windowTimestamps: IArray[Long],
      nowMs: Long,
      bucket: EndpointBucket
  ): Int =
    inspectActiveWindow(windowTimestamps, bucket.windowMs, nowMs).activeCount

  def hasSpeculativeHeadroomCounts(
      activeCount: Int,
      blockedUntilMs: Long,
      nowMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean
  ): Boolean =
    val limit = limitFor(bucket, isAuthenticated)
    val reserve = math.ceil(limit.toDouble * ForegroundReserveRatio).toInt
    blockedUntilMs <= nowMs && (limit - activeCount) > reserve

  def hasSpeculativeHeadroom(
      windowTimestamps: IArray[Long],
      blockedUntilMs: Long,
      nowMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean
  ): Boolean =
    val active = inspectActiveWindow(windowTimestamps, bucket.windowMs, nowMs).activeCount
    hasSpeculativeHeadroomCounts(active, blockedUntilMs, nowMs, bucket, isAuthenticated)

  /* ==================== Core Stateless Transitions ======================= */

  def evaluateAcquireCounts(
      activeCount: Int,
      oldestTimestampMs: Long,
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      totalWaitedMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean,
      priority: PriorityLevel
  ): RateDecision =
    val limit = limitFor(bucket, isAuthenticated)
    val reserve = math.ceil(limit.toDouble * ForegroundReserveRatio).toInt
    val burstAllowance = computeBurstAllowance(bucket, isAuthenticated)
    val minSpacingMs = minSpacingMsFor(bucket, isAuthenticated)
    val burstToleranceMs = math.max(0, burstAllowance - 1).toLong * minSpacingMs
    val maxWaitMs = priority match
      case PriorityLevel.Foreground            => MaxForegroundWaitMs
      case PriorityLevel.BackgroundNormal      => MaxBackgroundNormalWaitMs
      case PriorityLevel.BackgroundSpeculative => 0L

    val oldest = if oldestTimestampMs == UnsetElapsedMs then nowMs else oldestTimestampMs

    val isForeground = priority match
      case PriorityLevel.Foreground                                            => true
      case PriorityLevel.BackgroundNormal | PriorityLevel.BackgroundSpeculative => false

    val isSpeculative = priority match
      case PriorityLevel.BackgroundSpeculative                    => true
      case PriorityLevel.Foreground | PriorityLevel.BackgroundNormal => false

    if !isForeground && (blockedUntilMs > nowMs || (limit - activeCount) <= reserve) then
      val remainMs =
        if blockedUntilMs > nowMs then blockedUntilMs - nowMs
        else math.max(1_000L, (oldest + bucket.windowMs) - nowMs)
      if isSpeculative || maxWaitMs <= 0L || totalWaitedMs + remainMs > maxWaitMs then
        RateDecision.RejectRateLimit(ceilSecondsAtLeastOne(remainMs), isLocalSynthetic = true)
      else
        RateDecision.WaitAndAllow(remainMs)
    else if blockedUntilMs > nowMs then
      val remainMs = blockedUntilMs - nowMs
      if maxWaitMs <= 0L || totalWaitedMs + remainMs > maxWaitMs then
        RateDecision.RejectRateLimit(ceilSecondsAtLeastOne(remainMs), isLocalSynthetic = true)
      else
        RateDecision.WaitAndAllow(remainMs)
    else if activeCount >= limit then
      val neededMs = math.max(1L, (oldest + bucket.windowMs) - nowMs)
      if maxWaitMs <= 0L || totalWaitedMs + neededMs > maxWaitMs then
        RateDecision.RejectRateLimit(ceilSecondsAtLeastOne(neededMs), isLocalSynthetic = true)
      else
        RateDecision.WaitAndAllow(neededMs)
    else
      val effectiveTat =
        if nextSlotMs == UnsetElapsedMs || nextSlotMs < nowMs then nowMs
        else nextSlotMs
      val allowAt = effectiveTat - burstToleranceMs
      if allowAt > nowMs then
        val pacingMs = math.max(1L, allowAt - nowMs)
        if maxWaitMs <= 0L || totalWaitedMs + pacingMs > maxWaitMs then
          RateDecision.RejectRateLimit(ceilSecondsAtLeastOne(pacingMs), isLocalSynthetic = true)
        else
          RateDecision.WaitAndAllow(pacingMs)
      else
        RateDecision.Allow(permitTs = nowMs, nextTat = effectiveTat + minSpacingMs)

  def evaluateAcquire(
      windowTimestamps: IArray[Long],
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      totalWaitedMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean,
      priority: PriorityLevel
  ): RateDecision =
    val win = inspectActiveWindow(windowTimestamps, bucket.windowMs, nowMs)
    evaluateAcquireCounts(
      activeCount = win.activeCount,
      oldestTimestampMs = win.oldestActive,
      nextSlotMs = nextSlotMs,
      blockedUntilMs = blockedUntilMs,
      nowMs = nowMs,
      totalWaitedMs = totalWaitedMs,
      bucket = bucket,
      isAuthenticated = isAuthenticated,
      priority = priority
    )

  def evaluate429ReplayParsed(
      method: String,
      priority: PriorityLevel,
      hasRetryAfter: Boolean,
      retryAfterSeconds: Int,
      nowElapsedMs: Long,
      currentBlockedUntilMs: Long
  ): Rate429ReplayParsed =
    val rawBackoff = if hasRetryAfter then retryAfterSeconds else Default429BackoffSeconds
    val backoffSecs =
      if rawBackoff < 1 then 1
      else if rawBackoff > Max429BackoffSeconds then Max429BackoffSeconds
      else rawBackoff
    val backoffMs = backoffSecs.toLong * 1000L
    val maxReplayWaitMs = priority match
      case PriorityLevel.Foreground                                            => Max429RetryForegroundMs
      case PriorityLevel.BackgroundNormal | PriorityLevel.BackgroundSpeculative => Max429RetryBackgroundMs
    val isGet = BypassRoutingFsm.equalsIgnoreCaseAscii(method, "GET")
    val canTransparentReplay = priority match
      case PriorityLevel.BackgroundSpeculative                       => false
      case PriorityLevel.Foreground | PriorityLevel.BackgroundNormal =>
        isGet && backoffMs <= maxReplayWaitMs
    val candidateUntil = nowElapsedMs + backoffMs
    val nextBlockedUntil =
      if candidateUntil > currentBlockedUntilMs then candidateUntil
      else currentBlockedUntilMs
    val errorWaitSeconds = if hasRetryAfter then retryAfterSeconds else backoffSecs
    Rate429ReplayParsed(
      backoffSeconds = backoffSecs,
      backoffMs = backoffMs,
      canTransparentReplay = canTransparentReplay,
      blockedUntilElapsedMs = nextBlockedUntil,
      errorWaitSeconds = errorWaitSeconds
    )

  def evaluate429Replay(
      retryAfterHeader: String,
      nowElapsedMs: Long,
      nowEpochMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean,
      priority: PriorityLevel,
      isGet: Boolean,
      jitterMs: Long
  ): Rate429ReplayDecision =
    evaluate429ReplayWithCooldown(
      retryAfterHeader = retryAfterHeader,
      nowElapsedMs = nowElapsedMs,
      nowEpochMs = nowEpochMs,
      currentBlockedUntilMs = UnsetElapsedMs,
      bucket = bucket,
      isAuthenticated = isAuthenticated,
      priority = priority,
      isGet = isGet,
      jitterMs = jitterMs
    )

  def evaluate429ReplayWithCooldown(
      retryAfterHeader: String,
      nowElapsedMs: Long,
      nowEpochMs: Long,
      currentBlockedUntilMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean,
      priority: PriorityLevel,
      isGet: Boolean,
      jitterMs: Long
  ): Rate429ReplayDecision =
    val parsedOpt = ApiErrorClassifier.parseRetryAfterSeconds(retryAfterHeader, nowEpochMs)
    val rawBackoff = parsedOpt.getOrElse(Default429BackoffSeconds)
    val backoffSec =
      if rawBackoff < 1 then 1
      else if rawBackoff > Max429BackoffSeconds then Max429BackoffSeconds
      else rawBackoff
    val backoffMs = backoffSec.toLong * 1000L
    val maxReplayWaitMs = priority match
      case PriorityLevel.Foreground                                            => Max429RetryForegroundMs
      case PriorityLevel.BackgroundNormal | PriorityLevel.BackgroundSpeculative => Max429RetryBackgroundMs
    val canTransparentReplay = priority match
      case PriorityLevel.BackgroundSpeculative                       => false
      case PriorityLevel.Foreground | PriorityLevel.BackgroundNormal =>
        isGet && backoffMs <= maxReplayWaitMs
    val clampedJitter =
      if jitterMs < MinRetryJitterMs then MinRetryJitterMs
      else if jitterMs > MaxRetryJitterMs then MaxRetryJitterMs
      else jitterMs
    val candidateUntil = nowElapsedMs + backoffMs
    val blockedUntilMs =
      if candidateUntil > currentBlockedUntilMs then candidateUntil
      else currentBlockedUntilMs
    val sleepMs = if canTransparentReplay then backoffMs + clampedJitter else 0L
    val reportedWaitSec = parsedOpt.getOrElse(backoffSec)
    val parsedRetryAfterSec = parsedOpt.getOrElse(-1)
    val msg = formatRateLimitMessage(isAuthenticated, reportedWaitSec)
    Rate429ReplayDecision(
      bucket = bucket,
      canTransparentReplay = canTransparentReplay,
      parsedRetryAfterSec = parsedRetryAfterSec,
      backoffSec = backoffSec,
      reportedWaitSec = reportedWaitSec,
      blockedUntilMs = blockedUntilMs,
      sleepMs = sleepMs,
      errorMessage = msg
    )

  def evaluateReplayAcquireCounts(
      activeCount: Int,
      oldestTimestampMs: Long,
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean
  ): RateDecision =
    val limit = limitFor(bucket, isAuthenticated)
    val minSpacingMs = minSpacingMsFor(bucket, isAuthenticated)
    if blockedUntilMs > nowMs then
      val remainMs = blockedUntilMs - nowMs
      RateDecision.RejectRateLimit(ceilSecondsAtLeastOne(remainMs), isLocalSynthetic = true)
    else if activeCount >= limit then
      val oldest = if oldestTimestampMs == UnsetElapsedMs then nowMs else oldestTimestampMs
      val remainMs = math.max(1_000L, (oldest + bucket.windowMs) - nowMs)
      RateDecision.RejectRateLimit(ceilSecondsAtLeastOne(remainMs), isLocalSynthetic = true)
    else
      val baseTat =
        if nextSlotMs == UnsetElapsedMs || nextSlotMs < nowMs then nowMs
        else nextSlotMs
      RateDecision.Allow(permitTs = nowMs, nextTat = baseTat + minSpacingMs)

  def evaluateReplayAcquire(
      windowTimestamps: IArray[Long],
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      bucket: EndpointBucket,
      isAuthenticated: Boolean
  ): RateDecision =
    val win = inspectActiveWindow(windowTimestamps, bucket.windowMs, nowMs)
    evaluateReplayAcquireCounts(
      activeCount = win.activeCount,
      oldestTimestampMs = win.oldestActive,
      nextSlotMs = nextSlotMs,
      blockedUntilMs = blockedUntilMs,
      nowMs = nowMs,
      bucket = bucket,
      isAuthenticated = isAuthenticated
    )

  /*
   * Strictly for pre-wire cancel or OkHttp cache-hit refund (never network errors).
   */
  def computeRefundNextSlot(
      currentNextSlotMs: Long,
      minSpacingMs: Long,
      nowMs: Long
  ): Long =
    if currentNextSlotMs == UnsetElapsedMs then UnsetElapsedMs
    else
      val shifted = currentNextSlotMs - minSpacingMs
      if shifted <= nowMs then UnsetElapsedMs else shifted

  def computeRefundNextSlotExact(
      remainingActiveCount: Int,
      currentNextSlotMs: Long,
      minSpacingMs: Long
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
