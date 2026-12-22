package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.SoaGuards
import scala.annotation.switch
import scala.beans.BeanProperty

/*
 * Java-flat immutable DTOs crossing the Kotlin/Scala boundary for Cluster 3
 * (network). Zero Scala types appear in any public signature.
 */

final class BypassPlanDto(
    @BeanProperty val planOrd: Int,
    @BeanProperty val proxyKindOrd: Int,
    @BeanProperty val effectiveStrategyOrd: Int,
    @BeanProperty val needsLocalGateway: Boolean,
    @BeanProperty val shouldOkHttpUseGateway: Boolean
)

final class CircuitTransitionDto(
    @BeanProperty val failureCount: Int,
    @BeanProperty val waveStartMs: Long,
    @BeanProperty val cooldownUntilMs: Long,
    @BeanProperty val decisionOrd: Int,
    @BeanProperty val nextStrategyOrd: Int
)

final class ConnectTargetDto(
    @BeanProperty val host: String,
    @BeanProperty val port: Int
)

final class DpiCircuitSuccessDto(
    @BeanProperty val shouldResetFailures: Boolean,
    @BeanProperty val nextConsecutiveFailures: Int
)

final class DpiCircuitFailureDto(
    @BeanProperty val actionOrd: Int,
    @BeanProperty val nextConsecutiveFailures: Int,
    @BeanProperty val nextLastFailureWaveElapsedMs: Long,
    @BeanProperty val nextLastSelfHealElapsedMs: Long
)

final class RateAcquireDto(
    @BeanProperty val decisionOrd: Int,
    @BeanProperty val permitTs: Long,
    @BeanProperty val nextTat: Long,
    @BeanProperty val waitMs: Long,
    @BeanProperty val retryAfterSec: Int,
    @BeanProperty val isLocalSynthetic: Boolean
)

final class Rate429ReplayParsedDto(
    @BeanProperty val backoffSeconds: Int,
    @BeanProperty val backoffMs: Long,
    @BeanProperty val canTransparentReplay: Boolean,
    @BeanProperty val blockedUntilElapsedMs: Long,
    @BeanProperty val errorWaitSeconds: Int
)

final class LiveDetailFieldDto(
    @BeanProperty val leafField: String,
    @BeanProperty val message: String
)

final class ClassifiedApiErrorDto(
    @BeanProperty val kindOrd: Int,
    @BeanProperty val statusCode: Int,
    @BeanProperty val userMessage: String,
    @BeanProperty val captchaPublicKey: String,
    @BeanProperty val retryAfterSeconds: Int,
    @BeanProperty val isLocalSynthetic: Boolean,
    @BeanProperty val fieldErrorKeys: Array[String],
    @BeanProperty val fieldErrorValues: Array[String],
    @BeanProperty val rawDetails: Array[String]
)

final class FormattedChangelogDto(
    @BeanProperty val summaryBullets: Array[String],
    @BeanProperty val fullLines: Array[String],
    @BeanProperty val hasMoreDetails: Boolean
)

final class PreDownloadPartDto(
    @BeanProperty val actionOrd: Int,
    @BeanProperty val resumeOffset: Long
)

final class DownloadResumeDto(
    @BeanProperty val decisionOrd: Int,
    @BeanProperty val resumeOffset: Long,
    @BeanProperty val expectedTotalBytes: Long,
    @BeanProperty val errorMessage: String,
    @BeanProperty val deletePartFile: Boolean
)

/*
 * Standalone Scala singleton facade (no companion class -> clean static JVM
 * forwarders callable directly from Kotlin without MODULE$).
 */
object NetworkFacade:

  import SoaGuards.{safeWrapBooleans, safeWrapLongs, safeWrapStrings}

  private def toRateAcquireDto(decision: RateDecision): RateAcquireDto =
    decision match
      case RateDecision.Allow(permitTs, nextTat) =>
        new RateAcquireDto(0, permitTs, nextTat, 0L, 0, false)
      case RateDecision.WaitAndAllow(waitMs) =>
        new RateAcquireDto(1, GcraRateLimiter.UnsetElapsedMs, GcraRateLimiter.UnsetElapsedMs, waitMs, 0, false)
      case RateDecision.RejectRateLimit(retryAfterSec, isLocalSynthetic) =>
        new RateAcquireDto(2, GcraRateLimiter.UnsetElapsedMs, GcraRateLimiter.UnsetElapsedMs, 0L, retryAfterSec, isLocalSynthetic)

  /* ==================== BypassRoutingFsm Facade ========================== */

  def autoStrategyOrderOrds(): Array[Int] =
    BypassStrategy.AutoStrategyOrderOrds.clone()

  def dohBootstrapHosts(): Array[String] =
    SoaGuards.copyStringSet(BypassRoutingFsm.DohBootstrapHosts)

  def resolveEffectiveBypassModeOrd(configuredModeOrd: Int, autoResolvedModeOrd: Int): Int =
    BypassRoutingFsm
      .resolveEffectiveMode(BypassStrategy.fromOrd(configuredModeOrd), BypassStrategy.fromOrd(autoResolvedModeOrd))
      .ordinal

  def resolveBypassPlan(
      enabled: Boolean, vpnActive: Boolean, proxyKindOrd: Int, proxyValid: Boolean,
      configuredStrategyOrd: Int, autoResolvedStrategyOrd: Int
  ): BypassPlanDto =
    val plan = BypassRoutingFsm.resolveBypassPlan(
      enabled, vpnActive, ProxyKind.fromOrd(proxyKindOrd), proxyValid,
      BypassStrategy.fromOrd(configuredStrategyOrd), BypassStrategy.fromOrd(autoResolvedStrategyOrd)
    )
    val needsGw = BypassRoutingFsm.needsLocalGateway(plan)
    val okHttpGw = BypassRoutingFsm.shouldOkHttpUseGateway(plan)
    plan match
      case BypassPlan.Direct =>
        new BypassPlanDto(0, ProxyKind.None.ordinal, BypassStrategy.Auto.ordinal, needsGw, okHttpGw)
      case BypassPlan.VpnPassthrough =>
        new BypassPlanDto(1, ProxyKind.None.ordinal, BypassStrategy.Auto.ordinal, needsGw, okHttpGw)
      case BypassPlan.UpstreamProxy(kind) =>
        new BypassPlanDto(2, kind.ordinal, BypassStrategy.Auto.ordinal, needsGw, okHttpGw)
      case BypassPlan.Desync(strategy) =>
        new BypassPlanDto(3, ProxyKind.None.ordinal, strategy.ordinal, needsGw, okHttpGw)

  def resolveDohProviderOrdFromEndpointUrl(url: String): Int =
    DohProviderKind.fromEndpointUrlOrd(url)

  /* eventKindOrd: 0=TransportSuccess, 1=TransportFailure, 2=VpnChanged, 3=Reset. */
  def evaluateCircuitBreakerTransition(
      enabled: Boolean, vpnActive: Boolean, proxyKindOrd: Int,
      configuredStrategyOrd: Int, effectiveStrategyOrd: Int, eventKindOrd: Int,
      isProtectedHost: Boolean, isTimeoutOrReset: Boolean, vpnChangedActive: Boolean,
      nowMs: Long, failureCount: Int, waveStartMs: Long, cooldownUntilMs: Long,
      isOnline: Boolean, isBenchmarkOrHealInFlight: Boolean
  ): CircuitTransitionDto =
    val event: CircuitEvent = (eventKindOrd: @switch) match
      case 0 => CircuitEvent.TransportSuccess
      case 1 => CircuitEvent.TransportFailure(isProtectedHost, isTimeoutOrReset, nowMs)
      case 2 => CircuitEvent.VpnChanged(vpnChangedActive)
      case _ => CircuitEvent.Reset
    val res = BypassRoutingFsm.evaluateCircuitBreakerTransition(
      enabled, vpnActive, ProxyKind.fromOrd(proxyKindOrd),
      BypassStrategy.fromOrd(configuredStrategyOrd), BypassStrategy.fromOrd(effectiveStrategyOrd),
      event, failureCount, waveStartMs, cooldownUntilMs, isOnline, isBenchmarkOrHealInFlight
    )
    res.decision match
      case CircuitDecision.Stay =>
        new CircuitTransitionDto(res.failureCount, res.waveStartMs, res.cooldownUntilMs, 0, -1)
      case CircuitDecision.SwitchStrategy(nextOrd) =>
        new CircuitTransitionDto(res.failureCount, res.waveStartMs, res.cooldownUntilMs, 1, nextOrd)
      case CircuitDecision.TripAndFallback =>
        new CircuitTransitionDto(res.failureCount, res.waveStartMs, res.cooldownUntilMs, 2, -1)
      case CircuitDecision.CooldownActive =>
        new CircuitTransitionDto(res.failureCount, res.waveStartMs, res.cooldownUntilMs, 3, -1)

  def clampDnsTtlSeconds(rawTtlSeconds: Long): Long =
    BypassRoutingFsm.clampDnsTtlSeconds(rawTtlSeconds)

  def normalizeHost(raw: String): String =
    BypassRoutingFsm.normalizeHost(raw)

  def parseStrictIpv6Bytes(text: String): Array[Byte] =
    BypassRoutingFsm.parseStrictIpv6Bytes(text)

  def isRfc6052Nat64Bytes(bytes: Array[Byte]): Boolean =
    BypassRoutingFsm.isRfc6052Nat64Bytes(bytes)

  def isGlobalUnicastIpv6Bytes(bytes: Array[Byte]): Boolean =
    BypassRoutingFsm.isGlobalUnicastIpv6Bytes(bytes)

  def isForbiddenIpv6Bytes(bytes: Array[Byte]): Boolean =
    BypassRoutingFsm.isForbiddenIpv6Bytes(bytes)

  def isLoopbackOrForbiddenTarget(rawHost: String): Boolean =
    BypassRoutingFsm.isLoopbackOrForbiddenTarget(rawHost)

  def isLoopbackProxyHost(rawHost: String): Boolean =
    BypassRoutingFsm.isLoopbackProxyHost(rawHost)

  def isDohBootstrapHost(rawHost: String): Boolean =
    BypassRoutingFsm.isDohBootstrapHost(rawHost)

  def isOtaOrExcludedHost(rawHost: String): Boolean =
    BypassRoutingFsm.isOtaOrExcludedHost(rawHost)

  def isAllowedProxyTargetHost(rawHost: String, configuredMirror: String, originalHost: String): Boolean =
    BypassRoutingFsm.isAllowedProxyTargetHost(rawHost, configuredMirror, originalHost)

  def shouldRouteOkHttpThroughProxy(rawHost: String, configuredMirror: String, originalHost: String): Boolean =
    BypassRoutingFsm.shouldRouteOkHttpThroughProxy(rawHost, configuredMirror, originalHost)

  def shouldApplyDpiDesync(rawHost: String, configuredMirror: String, originalHost: String): Boolean =
    BypassRoutingFsm.shouldApplyDpiDesync(rawHost, configuredMirror, originalHost)

  def validateCustomProxyConfig(
      proxyKindOrd: Int, host: String, port: Int, username: String, password: String, localGatewayPort: Int
  ): String =
    BypassRoutingFsm.validateCustomProxyConfig(
      ProxyKind.fromOrd(proxyKindOrd), host, port, username, password, localGatewayPort
    )

  def redactedCustomProxySummary(
      proxyKindOrd: Int, host: String, port: Int, hasCredentials: Boolean
  ): String =
    BypassRoutingFsm.redactedCustomProxySummary(ProxyKind.fromOrd(proxyKindOrd), host, port, hasCredentials)

  def isTlsHandshakeHeader(buf: Array[Byte], length: Int): Boolean =
    BypassRoutingFsm.isTlsHandshakeHeader(buf, length)

  def readTlsRecordLength(buf: Array[Byte]): Int =
    BypassRoutingFsm.readTlsRecordLength(buf)

  def isTlsClientHello(buf: Array[Byte], length: Int): Boolean =
    BypassRoutingFsm.isTlsClientHello(buf, length)

  def findSniRangePacked(buf: Array[Byte], length: Int): Long =
    BypassRoutingFsm.findSniRangePacked(buf, length)

  def findSecondLevelDomainRangePacked(buf: Array[Byte], start: Int, endExclusive: Int): Long =
    BypassRoutingFsm.findSecondLevelDomainRangePacked(buf, start, endExclusive)

  def computeSniSplitOffset(buf: Array[Byte], length: Int): Int =
    BypassRoutingFsm.computeSniSplitOffset(buf, length)

  def splitTlsRecordAt(buf: Array[Byte], length: Int, splitOffsetInRecord: Int): Array[Array[Byte]] =
    BypassRoutingFsm.splitTlsRecordAt(buf, length, splitOffsetInRecord)

  def parseConnectTarget(rawHeader: String): ConnectTargetDto =
    val target = BypassRoutingFsm.parseConnectTarget(rawHeader)
    if target == null then null else new ConnectTargetDto(target.host, target.port)

  def findHttpHeaderTerminatorEnd(bytes: Array[Byte], length: Int): Int =
    BypassRoutingFsm.findHttpHeaderTerminatorEnd(bytes, length)

  def parseHttpConnectStatusCode(headerText: String): Int =
    BypassRoutingFsm.parseHttpConnectStatusCode(headerText)

  def isSuccessfulHttpConnectStatus(statusCode: Int): Boolean =
    BypassRoutingFsm.isSuccessfulHttpConnectStatus(statusCode)

  def formatUpstreamHttpConnectAuthority(targetHost: String, targetPort: Int): String =
    BypassRoutingFsm.formatUpstreamHttpConnectAuthority(targetHost, targetPort)

  def shouldSelectLocalProxyForOkHttp(
      host: String, customProxyActive: Boolean, bypassActive: Boolean,
      effectiveModeOrd: Int, configuredMirror: String, originalHost: String
  ): Boolean =
    BypassRoutingFsm.shouldSelectLocalProxyForOkHttp(
      host, customProxyActive, bypassActive, BypassStrategy.fromOrd(effectiveModeOrd), configuredMirror, originalHost
    )

  def isAllowedConnectTunnelRequest(
      targetHost: String, targetPort: Int, configuredMirror: String, originalHost: String
  ): Boolean =
    BypassRoutingFsm.isAllowedConnectTunnelRequest(targetHost, targetPort, configuredMirror, originalHost)

  def shouldApplyTunnelDpiDesync(
      drainingDirect: Boolean, activeModeOrd: Int,
      targetHost: String, configuredMirror: String, originalHost: String
  ): Boolean =
    BypassRoutingFsm.shouldApplyTunnelDpiDesync(
      drainingDirect, BypassStrategy.fromOrd(activeModeOrd), targetHost, configuredMirror, originalHost
    )

  def isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs: Long, nowElapsedMs: Long): Boolean =
    BypassRoutingFsm.isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs, nowElapsedMs)

  def shouldNotifyAutoSwitchedStrategy(
      probeSucceeded: Boolean, hasSelectedMode: Boolean,
      selectedModeOrd: Int, previousEffectiveModeOrd: Int
  ): Boolean =
    BypassRoutingFsm.shouldNotifyAutoSwitchedStrategy(
      probeSucceeded, hasSelectedMode, selectedModeOrd, previousEffectiveModeOrd
    )

  def formatProbeSummary(
      hasWinner: Boolean, modeOrd: Int, cdnPassed: Boolean,
      latencyMs: Long, warmBurstMs: Long, targetCellular: Boolean, baseHost: String
  ): String =
    BypassRoutingFsm.formatProbeSummary(
      hasWinner, modeOrd, cdnPassed, latencyMs, warmBurstMs, targetCellular, baseHost
    )

  def evaluateCircuitSuccessCore(
      host: String, configuredMirror: String, originalHost: String, consecutiveFailures: Int
  ): DpiCircuitSuccessDto =
    val res = BypassRoutingFsm.evaluateCircuitSuccessCore(host, configuredMirror, originalHost, consecutiveFailures)
    new DpiCircuitSuccessDto(res.shouldResetFailures, res.nextConsecutiveFailures)

  def evaluateCircuitFailureCore(
      callCanceled: Boolean, isApiOrHttpStatusError: Boolean, isInterruptedNonTimeout: Boolean,
      isOnline: Boolean, isVpnActive: Boolean, isCustomProxyActive: Boolean,
      host: String, configuredMirror: String, originalHost: String,
      isQualifyingFailure: Boolean, ispBypassEnabled: Boolean, isBypassEffectivelyActive: Boolean,
      isProbeBenchmarkRunning: Boolean, isSelfHealingInFlight: Boolean, nowElapsedMs: Long,
      consecutiveFailures: Int, lastFailureWaveElapsedMs: Long, lastSelfHealElapsedMs: Long,
      failureBurstCoalesceMs: Long, selfHealFailureThreshold: Int, selfHealCooldownMs: Long
  ): DpiCircuitFailureDto =
    val res = BypassRoutingFsm.evaluateCircuitFailureCore(
      callCanceled, isApiOrHttpStatusError, isInterruptedNonTimeout,
      isOnline, isVpnActive, isCustomProxyActive,
      host, configuredMirror, originalHost,
      isQualifyingFailure, ispBypassEnabled, isBypassEffectivelyActive,
      isProbeBenchmarkRunning, isSelfHealingInFlight, nowElapsedMs,
      consecutiveFailures, lastFailureWaveElapsedMs, lastSelfHealElapsedMs,
      failureBurstCoalesceMs, selfHealFailureThreshold, selfHealCooldownMs
    )
    new DpiCircuitFailureDto(
      res.actionOrd, res.nextConsecutiveFailures, res.nextLastFailureWaveElapsedMs, res.nextLastSelfHealElapsedMs
    )

  def isValidNhentaiProbeBody(body: String): Boolean =
    BypassRoutingFsm.isValidNhentaiProbeBody(body)

  def shouldStopProbeEarly(succeeded: Boolean, cdnPassed: Boolean, warmBurstMs: Long): Boolean =
    BypassRoutingFsm.shouldStopProbeEarly(succeeded, cdnPassed, warmBurstMs)

  def selectBestProbeStepIndex(
      succeeded: Array[Boolean], cdnPassed: Array[Boolean],
      latencyMs: Array[Long], warmBurstMs: Array[Long]
  ): Int =
    val succ = safeWrapBooleans(succeeded)
    val cdn = safeWrapBooleans(cdnPassed)
    val lat = safeWrapLongs(latencyMs)
    val warm = safeWrapLongs(warmBurstMs)
    val n = succ.length
    SoaGuards.requireLength("cdnPassed", cdn.length, n)
    SoaGuards.requireLength("latencyMs", lat.length, n)
    SoaGuards.requireLength("warmBurstMs", warm.length, n)
    BypassRoutingFsm.selectBestProbeStepIndex(succ, cdn, lat, warm)

  def isQualifyingTransportErrorMessage(message: String): Boolean =
    BypassRoutingFsm.isQualifyingTransportErrorMessage(message)

  def isQualifyingRuntimeBlockErrorMessage(message: String): Boolean =
    BypassRoutingFsm.isQualifyingRuntimeBlockErrorMessage(message)

  def isValidCdnProbeResponse(
      finalHost: String, statusCode: Int, configuredMirror: String, originalHost: String
  ): Boolean =
    BypassRoutingFsm.isValidCdnProbeResponse(finalHost, statusCode, configuredMirror, originalHost)

  def isValidGeneralInternetProbeResponse(
      statusCode: Int, expectedCode: Int, requiredBodyToken: String, bodyText: String
  ): Boolean =
    BypassRoutingFsm.isValidGeneralInternetProbeResponse(statusCode, expectedCode, requiredBodyToken, bodyText)

  def isOffSiteRedirectHijack(
      requestHost: String, finalHost: String, configuredMirror: String, originalHost: String
  ): Boolean =
    BypassRoutingFsm.isOffSiteRedirectHijack(requestHost, finalHost, configuredMirror, originalHost)

  def orderUpstreamCandidateIndices(
      hostAddresses: Array[String], cooldownUntilMs: Array[Long], nowMs: Long
  ): Array[Int] =
    val hosts = safeWrapStrings(hostAddresses)
    val cools = safeWrapLongs(cooldownUntilMs)
    SoaGuards.requireLength("cooldownUntilMs", cools.length, hosts.length)
    BypassRoutingFsm.orderUpstreamCandidateIndices(hosts, cools, nowMs)

  def buildRoutingKey(
      prefEnabled: Boolean, vpnActive: Boolean, effectiveModeOrd: Int, port: Int,
      isCellular: Boolean, customProxyActive: Boolean, customProxyRedactedSummary: String,
      usernameHash: Int, passwordHash: Int
  ): String =
    BypassRoutingFsm.buildRoutingKey(
      prefEnabled, vpnActive, BypassStrategy.fromOrd(effectiveModeOrd), port,
      isCellular, customProxyActive, customProxyRedactedSummary, usernameHash, passwordHash
    )

  /* ==================== GcraRateLimiter Facade =========================== */

  def classifyRateLimitBucketOrd(method: String, encodedPath: String): Int =
    GcraRateLimiter.classifyEndpointOrd(method, encodedPath)

  def rateLimitMinSpacingMs(bucketOrd: Int, isAuthenticated: Boolean): Long =
    GcraRateLimiter.minSpacingMsFor(EndpointBucket.requireOrd(bucketOrd), isAuthenticated)

  def computeBurstAllowanceForBucket(bucketOrd: Int, isAuthenticated: Boolean): Int =
    GcraRateLimiter.computeBurstAllowance(EndpointBucket.requireOrd(bucketOrd), isAuthenticated)

  def hasSpeculativeHeadroomCounts(
      activeCount: Int, blockedUntilMs: Long, nowMs: Long, bucketOrd: Int, isAuthenticated: Boolean
  ): Boolean =
    GcraRateLimiter.hasSpeculativeHeadroomCounts(
      activeCount, blockedUntilMs, nowMs, EndpointBucket.requireOrd(bucketOrd), isAuthenticated
    )

  def evaluateRateAcquireCounts(
      activeCount: Int, oldestTimestampMs: Long, nextSlotMs: Long, blockedUntilMs: Long,
      nowMs: Long, totalWaitedMs: Long, bucketOrd: Int, isAuthenticated: Boolean, priorityOrd: Int
  ): RateAcquireDto =
    toRateAcquireDto(
      GcraRateLimiter.evaluateAcquireCounts(
        activeCount, oldestTimestampMs, nextSlotMs, blockedUntilMs, nowMs, totalWaitedMs,
        EndpointBucket.requireOrd(bucketOrd), isAuthenticated, PriorityLevel.fromOrd(priorityOrd)
      )
    )

  def evaluate429ReplayParsed(
      method: String, priorityOrd: Int, hasRetryAfter: Boolean,
      retryAfterSeconds: Int, nowElapsedMs: Long, currentBlockedUntilMs: Long
  ): Rate429ReplayParsedDto =
    val res = GcraRateLimiter.evaluate429ReplayParsed(
      method, PriorityLevel.fromOrd(priorityOrd), hasRetryAfter,
      retryAfterSeconds, nowElapsedMs, currentBlockedUntilMs
    )
    new Rate429ReplayParsedDto(
      res.backoffSeconds, res.backoffMs, res.canTransparentReplay,
      res.blockedUntilElapsedMs, res.errorWaitSeconds
    )

  def evaluateReplayAcquireCounts(
      activeCount: Int, oldestTimestampMs: Long, nextSlotMs: Long, blockedUntilMs: Long,
      nowMs: Long, bucketOrd: Int, isAuthenticated: Boolean
  ): RateAcquireDto =
    toRateAcquireDto(
      GcraRateLimiter.evaluateReplayAcquireCounts(
        activeCount, oldestTimestampMs, nextSlotMs, blockedUntilMs, nowMs,
        EndpointBucket.requireOrd(bucketOrd), isAuthenticated
      )
    )

  def computeRefundNextSlotExact(
      remainingActiveCount: Int, currentNextSlotMs: Long, minSpacingMs: Long
  ): Long =
    GcraRateLimiter.computeRefundNextSlotExact(remainingActiveCount, currentNextSlotMs, minSpacingMs)

  def formatRateLimitMessage(isAuthenticated: Boolean, waitSeconds: Int): String =
    GcraRateLimiter.formatRateLimitMessage(isAuthenticated, waitSeconds)

  /* ==================== ApiErrorClassifier Facade ======================== */

  def parseRetryAfterSeconds(header: String, nowEpochMs: Long): Int =
    ApiErrorClassifier.parseRetryAfterSeconds(header, nowEpochMs)

  def parseHttpDateEpochMs(raw: String): Long =
    ApiErrorClassifier.parseHttpDateEpochMs(raw)

  def parseLiveDetailField(detail: String): LiveDetailFieldDto =
    val field = ApiErrorClassifier.parseLiveDetailField(detail)
    if field == null then null else new LiveDetailFieldDto(field.leafField, field.message)

  def isCloudflareManagedChallenge(
      statusCode: Int, contentType: String, cfMitigatedHeader: String, bodyPreview: String
  ): Boolean =
    ApiErrorClassifier.isCloudflareManagedChallenge(statusCode, contentType, cfMitigatedHeader, bodyPreview)

  def formatWaitDuration(seconds: Int): String =
    ApiErrorClassifier.formatWaitDuration(seconds)

  def classifyHttpError(
      statusCode: Int, contentType: String, cfMitigatedHeader: String, retryAfterHeader: String,
      bodyPreview: String, hasJsonObject: Boolean, serverErrorText: String, captchaRequired: Boolean,
      captchaPublicKey: String, badRequestDetails: Array[String], fastApiDetailFields: Array[String],
      fastApiDetailMessages: Array[String], nowEpochMs: Long
  ): ClassifiedApiErrorDto =
    val fields = safeWrapStrings(fastApiDetailFields)
    val msgs = safeWrapStrings(fastApiDetailMessages)
    SoaGuards.requireLength("fastApiDetailMessages", msgs.length, fields.length)
    val res = ApiErrorClassifier.classifyHttpError(
      statusCode, contentType, cfMitigatedHeader, retryAfterHeader, bodyPreview,
      hasJsonObject, serverErrorText, captchaRequired, captchaPublicKey,
      safeWrapStrings(badRequestDetails), fields, msgs, nowEpochMs
    )
    new ClassifiedApiErrorDto(
      res.kind.ordinal, res.statusCode, res.userMessage, res.captchaPublicKey,
      res.retryAfterSeconds, res.isLocalSynthetic, res.fieldErrorKeys,
      res.fieldErrorValues, res.rawDetails
    )

  def isTurnstileFatalHttpError(url: String, isForMainFrame: Boolean, statusCode: Int): Boolean =
    TurnstileWebViewErrorCore.isFatalHttpError(url, isForMainFrame, statusCode)

  def isTurnstileFatalResourceError(url: String, isForMainFrame: Boolean): Boolean =
    TurnstileWebViewErrorCore.isFatalResourceError(url, isForMainFrame)

  /* ==================== OtaLifecycleEngine Facade ======================== */

  def baseCodeForVersion(versionName: String): Int =
    OtaLifecycleEngine.baseCodeForVersion(versionName)

  def extractBuildNumber(versionCode: Int): Int =
    OtaLifecycleEngine.extractBuildNumber(versionCode)

  def versionCodeForBuild(buildNumber: Int, versionName: String): Int =
    OtaLifecycleEngine.versionCodeForBuild(buildNumber, versionName)

  def isValidCommitSha(rawSha: String): Boolean =
    OtaLifecycleEngine.isValidCommitSha(rawSha)

  def shortCommitSha(rawSha: String): String =
    OtaLifecycleEngine.shortCommitSha(rawSha)

  def formatDisplayVersion(versionName: String, versionCode: Int): String =
    OtaLifecycleEngine.formatDisplayVersion(versionName, versionCode)

  def formatInstalledVersionLabel(versionName: String, versionCode: Int, isCelebi: Boolean): String =
    OtaLifecycleEngine.formatInstalledVersionLabel(versionName, versionCode, isCelebi)

  def formatApkFileName(versionName: String, versionCode: Int, commitSha: String): String =
    OtaLifecycleEngine.formatApkFileName(versionName, versionCode, commitSha, false)

  def formatApkFileName(versionName: String, versionCode: Int, commitSha: String, isCelebi: Boolean): String =
    OtaLifecycleEngine.formatApkFileName(versionName, versionCode, commitSha, isCelebi)

  def isStaleCachedApk(fileName: String, currentVersionCode: Int, currentCommitSha: String): Boolean =
    OtaLifecycleEngine.isStaleCachedApk(fileName, currentVersionCode, currentCommitSha)

  def selectOtaCandidateForVariantOrd(
      includeBeta: Boolean, isCelebi: Boolean,
      hasBeta: Boolean, betaVersionCode: Int, betaApkUrl: String, betaSha256: String,
      betaCelebiApkUrl: String, betaCelebiSha256: String,
      hasStable: Boolean, stableVersionCode: Int, stableApkUrl: String, stableSha256: String,
      stableCelebiApkUrl: String, stableCelebiSha256: String
  ): Int =
    OtaLifecycleEngine
      .selectCandidateForVariant(
        includeBeta, isCelebi, hasBeta, betaVersionCode, betaApkUrl, betaSha256,
        betaCelebiApkUrl, betaCelebiSha256, hasStable, stableVersionCode, stableApkUrl,
        stableSha256, stableCelebiApkUrl, stableCelebiSha256
      )
      .ordinal

  def isOtaUpdateAvailableForVariant(
      currentVersionCode: Int, deviceSdkInt: Int, manifestMinSdk: Int, manifestCelebiMinSdk: Int,
      hasCandidate: Boolean, candidateVersionCode: Int, candidateChannel: String,
      candidateApkUrl: String, candidateSha256: String,
      candidateCelebiApkUrl: String, candidateCelebiSha256: String,
      candidateCelebiMinSdk: Int, candidateCommitSha: String, currentCommitSha: String,
      isCelebi: Boolean
  ): Boolean =
    OtaLifecycleEngine.isUpdateAvailableForVariant(
      currentVersionCode, deviceSdkInt, manifestMinSdk, manifestCelebiMinSdk,
      hasCandidate, candidateVersionCode, candidateChannel,
      candidateApkUrl, candidateSha256, candidateCelebiApkUrl, candidateCelebiSha256,
      candidateCelebiMinSdk, candidateCommitSha, currentCommitSha, isCelebi
    )

  def isPackageCompatibleForInPlaceUpdate(installedApplicationId: String, manifestApplicationId: String): Boolean =
    OtaLifecycleEngine.isPackageCompatibleForInPlaceUpdate(installedApplicationId, manifestApplicationId)

  def isSafeApkDownloadUrl(rawUrl: String): Boolean =
    OtaLifecycleEngine.isSafeApkDownloadUrl(rawUrl)

  def isAllowedOtaHost(rawHost: String): Boolean =
    OtaLifecycleEngine.isAllowedOtaHost(rawHost)

  def isAcceptableApkContentType(rawContentType: String): Boolean =
    OtaLifecycleEngine.isAcceptableApkContentType(rawContentType)

  def hasApkZipMagic(bytes: Array[Byte], length: Int): Boolean =
    OtaLifecycleEngine.hasApkZipMagic(bytes, length)

  def isSha256Valid(expectedHex: String, actualHex: String): Boolean =
    OtaLifecycleEngine.isSha256Valid(expectedHex, actualHex)

  def formatOtaHttpErrorMessage(httpCode: Int, isManifest: Boolean): String =
    OtaLifecycleEngine.formatHttpErrorMessage(httpCode, isManifest)

  def stripOtaMarkdownLine(rawLine: String): String =
    OtaLifecycleEngine.stripMarkdownLine(rawLine)

  def formatChangelogForDisplay(rawChangelog: String, commitTitle: String): FormattedChangelogDto =
    val res = OtaLifecycleEngine.formatChangelogForDisplay(rawChangelog, commitTitle)
    new FormattedChangelogDto(res.summaryBullets, res.fullLines, res.hasMoreDetails)

  def evaluatePreDownloadPart(
      resumeFromPart: Boolean, forceRedownload: Boolean, partExists: Boolean,
      partLen: Long, expectedTotalBytes: Long, partHasValidZipMagic: Boolean, partSha256Matches: Boolean
  ): PreDownloadPartDto =
    OtaLifecycleEngine.evaluatePreDownloadPart(
      resumeFromPart, forceRedownload, partExists, partLen, expectedTotalBytes,
      partHasValidZipMagic, partSha256Matches
    ) match
      case PreDownloadPartAction.PromotePart         => new PreDownloadPartDto(0, 0L)
      case PreDownloadPartAction.ResumeFrom(offset)  => new PreDownloadPartDto(1, offset)
      case PreDownloadPartAction.DeleteAndStartFresh => new PreDownloadPartDto(2, 0L)

  def evaluateDownloadResumeResponse(
      httpCode: Int, resumeOffset: Long, retriedAfter416: Boolean,
      finalUrlIsHttps: Boolean, finalUrlScheme: String, finalUrlHost: String,
      contentTypeHeader: String, contentRangeHeader: String, responseContentLength: Long,
      partFileLen: Long, expectedTotalBytes: Long, partHasValidZipMagic: Boolean, partSha256Matches: Boolean
  ): DownloadResumeDto =
    OtaLifecycleEngine.evaluateDownloadResumeResponse(
      httpCode, resumeOffset, retriedAfter416, finalUrlIsHttps, finalUrlScheme, finalUrlHost,
      contentTypeHeader, contentRangeHeader, responseContentLength, partFileLen,
      expectedTotalBytes, partHasValidZipMagic, partSha256Matches
    ) match
      case DownloadResumeDecision.StartFresh(expectedTotal) =>
        new DownloadResumeDto(0, 0L, expectedTotal, "", false)
      case DownloadResumeDecision.ResumeAppend(offset, expectedTotal) =>
        new DownloadResumeDto(1, offset, expectedTotal, "", false)
      case DownloadResumeDecision.PromoteExistingPart =>
        new DownloadResumeDto(2, 0L, expectedTotalBytes, "", false)
      case DownloadResumeDecision.RestartFromZeroAfter416 =>
        new DownloadResumeDto(3, 0L, expectedTotalBytes, "", true)
      case DownloadResumeDecision.RejectError(msg, deletePart) =>
        new DownloadResumeDto(4, 0L, -1L, msg, deletePart)
