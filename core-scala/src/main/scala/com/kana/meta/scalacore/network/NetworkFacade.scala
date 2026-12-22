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

final class ProbeWinnerDto(
    @BeanProperty val succeeded: Boolean,
    @BeanProperty val winnerIndex: Int,
    @BeanProperty val winningLatencyMs: Long,
    @BeanProperty val summary: String
)

final class RateAcquireDto(
    @BeanProperty val decisionOrd: Int,
    @BeanProperty val permitTs: Long,
    @BeanProperty val nextTat: Long,
    @BeanProperty val waitMs: Long,
    @BeanProperty val retryAfterSec: Int,
    @BeanProperty val isLocalSynthetic: Boolean
)

final class Rate429ReplayDto(
    @BeanProperty val bucketOrd: Int,
    @BeanProperty val canTransparentReplay: Boolean,
    @BeanProperty val parsedRetryAfterSec: Int,
    @BeanProperty val backoffSec: Int,
    @BeanProperty val reportedWaitSec: Int,
    @BeanProperty val blockedUntilMs: Long,
    @BeanProperty val sleepMs: Long,
    @BeanProperty val errorMessage: String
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

  import SoaGuards.{safeWrapBooleans, safeWrapInts, safeWrapLongs, safeWrapStrings}

  private def requireBucket(bucketOrd: Int): EndpointBucket =
    EndpointBucket.fromOrd(bucketOrd) match
      case Some(b) => b
      case None =>
        throw new IllegalArgumentException(s"Unknown EndpointBucket ordinal: $bucketOrd")

  private def toRateAcquireDto(decision: RateDecision): RateAcquireDto =
    decision match
      case RateDecision.Allow(permitTs, nextTat) =>
        new RateAcquireDto(
          decisionOrd = 0,
          permitTs = permitTs,
          nextTat = nextTat,
          waitMs = 0L,
          retryAfterSec = 0,
          isLocalSynthetic = false
        )
      case RateDecision.WaitAndAllow(waitMs) =>
        new RateAcquireDto(
          decisionOrd = 1,
          permitTs = GcraRateLimiter.UnsetElapsedMs,
          nextTat = GcraRateLimiter.UnsetElapsedMs,
          waitMs = waitMs,
          retryAfterSec = 0,
          isLocalSynthetic = false
        )
      case RateDecision.RejectRateLimit(retryAfterSec, isLocalSynthetic) =>
        new RateAcquireDto(
          decisionOrd = 2,
          permitTs = GcraRateLimiter.UnsetElapsedMs,
          nextTat = GcraRateLimiter.UnsetElapsedMs,
          waitMs = 0L,
          retryAfterSec = retryAfterSec,
          isLocalSynthetic = isLocalSynthetic
        )

  /* ==================== BypassRoutingFsm Facade ========================== */

  def autoStrategyOrderOrds(): Array[Int] =
    BypassStrategy.AutoStrategyOrderOrds.clone()

  def dohBootstrapHosts(): Array[String] =
    val src = BypassRoutingFsm.DohBootstrapHosts
    val out = new Array[String](src.size)
    val it = src.iterator
    var i = 0
    while it.hasNext do
      out(i) = it.next()
      i += 1
    out

  def resolveEffectiveBypassModeOrd(configuredModeOrd: Int, autoResolvedModeOrd: Int): Int =
    BypassRoutingFsm
      .resolveEffectiveMode(
        BypassStrategy.fromOrd(configuredModeOrd),
        BypassStrategy.fromOrd(autoResolvedModeOrd)
      )
      .ord

  def resolveBypassPlan(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKindOrd: Int,
      proxyValid: Boolean,
      configuredStrategyOrd: Int,
      autoResolvedStrategyOrd: Int
  ): BypassPlanDto =
    val plan = BypassRoutingFsm.resolveBypassPlan(
      enabled = enabled,
      vpnActive = vpnActive,
      proxyKind = ProxyKind.fromOrd(proxyKindOrd),
      proxyValid = proxyValid,
      configuredStrategy = BypassStrategy.fromOrd(configuredStrategyOrd),
      autoResolvedStrategy = BypassStrategy.fromOrd(autoResolvedStrategyOrd)
    )
    val needsGw = BypassRoutingFsm.needsLocalGateway(plan)
    val okHttpGw = BypassRoutingFsm.shouldOkHttpUseGateway(plan)
    plan match
      case BypassPlan.Direct =>
        new BypassPlanDto(0, ProxyKind.None.ord, BypassStrategy.Auto.ord, needsGw, okHttpGw)
      case BypassPlan.VpnPassthrough =>
        new BypassPlanDto(1, ProxyKind.None.ord, BypassStrategy.Auto.ord, needsGw, okHttpGw)
      case BypassPlan.UpstreamProxy(kind) =>
        new BypassPlanDto(2, kind.ord, BypassStrategy.Auto.ord, needsGw, okHttpGw)
      case BypassPlan.Desync(strategy) =>
        new BypassPlanDto(3, ProxyKind.None.ord, strategy.ord, needsGw, okHttpGw)

  def resolveDohProviderOrdFromEndpointUrl(url: String): Int =
    DohProviderKind.fromEndpointUrl(url) match
      case Some(p) => p.ord
      case None    => -1

  /*
   * eventKindOrd: 0=TransportSuccess, 1=TransportFailure, 2=VpnChanged, 3=Reset.
   */
  def evaluateCircuitBreakerTransition(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKindOrd: Int,
      configuredStrategyOrd: Int,
      effectiveStrategyOrd: Int,
      eventKindOrd: Int,
      isProtectedHost: Boolean,
      isTimeoutOrReset: Boolean,
      vpnChangedActive: Boolean,
      nowMs: Long,
      failureCount: Int,
      waveStartMs: Long,
      cooldownUntilMs: Long,
      isOnline: Boolean,
      isBenchmarkOrHealInFlight: Boolean
  ): CircuitTransitionDto =
    val event: CircuitEvent = (eventKindOrd: @switch) match
      case 0 => CircuitEvent.TransportSuccess
      case 1 => CircuitEvent.TransportFailure(isProtectedHost, isTimeoutOrReset, nowMs)
      case 2 => CircuitEvent.VpnChanged(vpnChangedActive)
      case _ => CircuitEvent.Reset
    val res = BypassRoutingFsm.evaluateCircuitBreakerTransition(
      enabled = enabled,
      vpnActive = vpnActive,
      proxyKind = ProxyKind.fromOrd(proxyKindOrd),
      configuredStrategy = BypassStrategy.fromOrd(configuredStrategyOrd),
      effectiveStrategy = BypassStrategy.fromOrd(effectiveStrategyOrd),
      event = event,
      failureCount = failureCount,
      waveStartMs = waveStartMs,
      cooldownUntilMs = cooldownUntilMs,
      isOnline = isOnline,
      isBenchmarkOrHealInFlight = isBenchmarkOrHealInFlight
    )
    val nextStratOrd = res.decision match
      case CircuitDecision.Stay                  => -1
      case CircuitDecision.SwitchStrategy(nextO) => nextO
      case CircuitDecision.TripAndFallback       => -1
      case CircuitDecision.CooldownActive        => -1
    new CircuitTransitionDto(
      failureCount = res.failureCount,
      waveStartMs = res.waveStartMs,
      cooldownUntilMs = res.cooldownUntilMs,
      decisionOrd = res.decision.ord,
      nextStrategyOrd = nextStratOrd
    )

  def evaluateCircuitBreakerTransitionWithConfig(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKindOrd: Int,
      configuredStrategyOrd: Int,
      effectiveStrategyOrd: Int,
      eventKindOrd: Int,
      isProtectedHost: Boolean,
      isTimeoutOrReset: Boolean,
      vpnChangedActive: Boolean,
      nowMs: Long,
      failureCount: Int,
      waveStartMs: Long,
      cooldownUntilMs: Long,
      isOnline: Boolean,
      isBenchmarkOrHealInFlight: Boolean,
      failureBurstCoalesceMs: Long,
      selfHealFailureThreshold: Int,
      selfHealCooldownMs: Long
  ): CircuitTransitionDto =
    val event: CircuitEvent = (eventKindOrd: @switch) match
      case 0 => CircuitEvent.TransportSuccess
      case 1 => CircuitEvent.TransportFailure(isProtectedHost, isTimeoutOrReset, nowMs)
      case 2 => CircuitEvent.VpnChanged(vpnChangedActive)
      case _ => CircuitEvent.Reset
    val res = BypassRoutingFsm.evaluateCircuitBreakerTransition(
      enabled = enabled,
      vpnActive = vpnActive,
      proxyKind = ProxyKind.fromOrd(proxyKindOrd),
      configuredStrategy = BypassStrategy.fromOrd(configuredStrategyOrd),
      effectiveStrategy = BypassStrategy.fromOrd(effectiveStrategyOrd),
      event = event,
      failureCount = failureCount,
      waveStartMs = waveStartMs,
      cooldownUntilMs = cooldownUntilMs,
      isOnline = isOnline,
      isBenchmarkOrHealInFlight = isBenchmarkOrHealInFlight,
      failureBurstCoalesceMs = failureBurstCoalesceMs,
      selfHealFailureThreshold = selfHealFailureThreshold,
      selfHealCooldownMs = selfHealCooldownMs
    )
    val nextStratOrd = res.decision match
      case CircuitDecision.Stay                  => -1
      case CircuitDecision.SwitchStrategy(nextO) => nextO
      case CircuitDecision.TripAndFallback       => -1
      case CircuitDecision.CooldownActive        => -1
    new CircuitTransitionDto(
      failureCount = res.failureCount,
      waveStartMs = res.waveStartMs,
      cooldownUntilMs = res.cooldownUntilMs,
      decisionOrd = res.decision.ord,
      nextStrategyOrd = nextStratOrd
    )

  def isRuntimeAutoEnableEligible(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKindOrd: Int,
      isOnline: Boolean,
      isProtectedHost: Boolean,
      isQualifyingFailure: Boolean
  ): Boolean =
    BypassRoutingFsm.isRuntimeAutoEnableEligible(
      enabled = enabled,
      vpnActive = vpnActive,
      proxyKind = ProxyKind.fromOrd(proxyKindOrd),
      isOnline = isOnline,
      isProtectedHost = isProtectedHost,
      isQualifyingFailure = isQualifyingFailure
    )

  def clampDnsTtlSeconds(rawTtlSeconds: Long): Long =
    BypassRoutingFsm.clampDnsTtlSeconds(rawTtlSeconds)

  def normalizeHost(raw: String): String =
    BypassRoutingFsm.normalizeHost(raw)

  def belongsToSite(host: String, site: String): Boolean =
    BypassRoutingFsm.belongsToSite(host, site)

  def isSiteHost(host: String, configuredMirror: String, originalHost: String): Boolean =
    BypassRoutingFsm.isSiteHost(host, configuredMirror, originalHost)

  def isAllowedChallengeNavigationUrl(
      rawUrl: String,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.isAllowedChallengeNavigationUrl(rawUrl, configuredMirror, originalHost)

  def parseStrictIpv4Bytes(text: String): Array[Byte] =
    BypassRoutingFsm.parseStrictIpv4Bytes(text)

  def isForbiddenIpv4Bytes(bytes: Array[Byte]): Boolean =
    BypassRoutingFsm.isForbiddenIpv4Bytes(bytes)

  def parseStrictIpv6Bytes(text: String): Array[Byte] =
    BypassRoutingFsm.parseStrictIpv6Bytes(text)

  def isStrictIpv6Literal(text: String): Boolean =
    BypassRoutingFsm.isStrictIpv6Literal(text)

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

  def isAllowedProxyTargetHost(
      rawHost: String,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.isAllowedProxyTargetHost(rawHost, configuredMirror, originalHost)

  def shouldRouteOkHttpThroughProxy(
      rawHost: String,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.shouldRouteOkHttpThroughProxy(rawHost, configuredMirror, originalHost)

  def shouldApplyDpiDesync(
      rawHost: String,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.shouldApplyDpiDesync(rawHost, configuredMirror, originalHost)

  def validateCustomProxyConfig(
      proxyKindOrd: Int,
      host: String,
      port: Int,
      username: String,
      password: String,
      localGatewayPort: Int
  ): String =
    BypassRoutingFsm.validateCustomProxyConfig(
      kind = ProxyKind.fromOrd(proxyKindOrd),
      host = host,
      port = port,
      username = username,
      password = password,
      localGatewayPort = localGatewayPort
    )

  def redactedCustomProxySummary(
      proxyKindOrd: Int,
      host: String,
      port: Int,
      hasCredentials: Boolean
  ): String =
    BypassRoutingFsm.redactedCustomProxySummary(
      kind = ProxyKind.fromOrd(proxyKindOrd),
      host = host,
      port = port,
      hasCredentials = hasCredentials
    )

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

  def splitTlsRecordAt(
      buf: Array[Byte],
      length: Int,
      splitOffsetInRecord: Int
  ): Array[Array[Byte]] =
    BypassRoutingFsm.splitTlsRecordAt(buf, length, splitOffsetInRecord)

  def parseConnectTarget(rawHeader: String): ConnectTargetDto =
    BypassRoutingFsm.parseConnectTarget(rawHeader) match
      case None    => null
      case Some(t) => new ConnectTargetDto(t.host, t.port)

  def findHttpHeaderTerminatorEnd(bytes: Array[Byte], length: Int): Int =
    BypassRoutingFsm.findHttpHeaderTerminatorEnd(bytes, length)

  def parseHttpConnectStatusCode(headerText: String): Int =
    BypassRoutingFsm.parseHttpConnectStatusCode(headerText)

  def isSuccessfulHttpConnectStatus(statusCode: Int): Boolean =
    BypassRoutingFsm.isSuccessfulHttpConnectStatus(statusCode)

  def formatUpstreamHttpConnectAuthority(targetHost: String, targetPort: Int): String =
    BypassRoutingFsm.formatUpstreamHttpConnectAuthority(targetHost, targetPort)

  def shouldSelectLocalProxyForOkHttp(
      host: String,
      customProxyActive: Boolean,
      bypassActive: Boolean,
      effectiveModeOrd: Int,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.shouldSelectLocalProxyForOkHttp(
      host = host,
      customProxyActive = customProxyActive,
      bypassActive = bypassActive,
      effectiveMode = BypassStrategy.fromOrd(effectiveModeOrd),
      configuredMirror = configuredMirror,
      originalHost = originalHost
    )

  def isAllowedConnectTunnelRequest(
      targetHost: String,
      targetPort: Int,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.isAllowedConnectTunnelRequest(
      targetHost = targetHost,
      targetPort = targetPort,
      configuredMirror = configuredMirror,
      originalHost = originalHost
    )

  def shouldApplyTunnelDpiDesync(
      drainingDirect: Boolean,
      activeModeOrd: Int,
      targetHost: String,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.shouldApplyTunnelDpiDesync(
      drainingDirect = drainingDirect,
      activeMode = BypassStrategy.fromOrd(activeModeOrd),
      targetHost = targetHost,
      configuredMirror = configuredMirror,
      originalHost = originalHost
    )

  def isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs: Long, nowElapsedMs: Long): Boolean =
    BypassRoutingFsm.isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs, nowElapsedMs)

  def shouldNotifyAutoSwitchedStrategy(
      probeSucceeded: Boolean,
      hasSelectedMode: Boolean,
      selectedModeOrd: Int,
      previousEffectiveModeOrd: Int
  ): Boolean =
    BypassRoutingFsm.shouldNotifyAutoSwitchedStrategy(
      probeSucceeded = probeSucceeded,
      hasSelectedMode = hasSelectedMode,
      selectedModeOrd = selectedModeOrd,
      previousEffectiveModeOrd = previousEffectiveModeOrd
    )

  def formatProbeSummary(
      hasWinner: Boolean,
      modeOrd: Int,
      cdnPassed: Boolean,
      latencyMs: Long,
      warmBurstMs: Long,
      targetCellular: Boolean,
      baseHost: String
  ): String =
    BypassRoutingFsm.formatProbeSummary(
      hasWinner = hasWinner,
      modeOrd = modeOrd,
      cdnPassed = cdnPassed,
      latencyMs = latencyMs,
      warmBurstMs = warmBurstMs,
      targetCellular = targetCellular,
      baseHost = baseHost
    )

  def evaluateCircuitSuccessCore(
      host: String,
      configuredMirror: String,
      originalHost: String,
      consecutiveFailures: Int
  ): DpiCircuitSuccessDto =
    val res = BypassRoutingFsm.evaluateCircuitSuccessCore(
      host = host,
      configuredMirror = configuredMirror,
      originalHost = originalHost,
      consecutiveFailures = consecutiveFailures
    )
    new DpiCircuitSuccessDto(res.shouldResetFailures, res.nextConsecutiveFailures)

  def evaluateCircuitFailureCore(
      callCanceled: Boolean,
      isApiOrHttpStatusError: Boolean,
      isInterruptedNonTimeout: Boolean,
      isOnline: Boolean,
      isVpnActive: Boolean,
      isCustomProxyActive: Boolean,
      host: String,
      configuredMirror: String,
      originalHost: String,
      isQualifyingFailure: Boolean,
      ispBypassEnabled: Boolean,
      isBypassEffectivelyActive: Boolean,
      isProbeBenchmarkRunning: Boolean,
      isSelfHealingInFlight: Boolean,
      nowElapsedMs: Long,
      consecutiveFailures: Int,
      lastFailureWaveElapsedMs: Long,
      lastSelfHealElapsedMs: Long,
      failureBurstCoalesceMs: Long,
      selfHealFailureThreshold: Int,
      selfHealCooldownMs: Long
  ): DpiCircuitFailureDto =
    val res = BypassRoutingFsm.evaluateCircuitFailureCore(
      callCanceled = callCanceled,
      isApiOrHttpStatusError = isApiOrHttpStatusError,
      isInterruptedNonTimeout = isInterruptedNonTimeout,
      isOnline = isOnline,
      isVpnActive = isVpnActive,
      isCustomProxyActive = isCustomProxyActive,
      host = host,
      configuredMirror = configuredMirror,
      originalHost = originalHost,
      isQualifyingFailure = isQualifyingFailure,
      ispBypassEnabled = ispBypassEnabled,
      isBypassEffectivelyActive = isBypassEffectivelyActive,
      isProbeBenchmarkRunning = isProbeBenchmarkRunning,
      isSelfHealingInFlight = isSelfHealingInFlight,
      nowElapsedMs = nowElapsedMs,
      consecutiveFailures = consecutiveFailures,
      lastFailureWaveElapsedMs = lastFailureWaveElapsedMs,
      lastSelfHealElapsedMs = lastSelfHealElapsedMs,
      failureBurstCoalesceMs = failureBurstCoalesceMs,
      selfHealFailureThreshold = selfHealFailureThreshold,
      selfHealCooldownMs = selfHealCooldownMs
    )
    new DpiCircuitFailureDto(
      res.actionOrd,
      res.nextConsecutiveFailures,
      res.nextLastFailureWaveElapsedMs,
      res.nextLastSelfHealElapsedMs
    )

  def buildHttpConnectRequest(
      targetHost: String,
      targetPort: Int,
      hasCredentials: Boolean,
      username: String,
      password: String
  ): Array[Byte] =
    BypassRoutingFsm.buildHttpConnectRequest(targetHost, targetPort, hasCredentials, username, password)

  def buildSocks5Greeting(hasCredentials: Boolean): Array[Byte] =
    BypassRoutingFsm.buildSocks5Greeting(hasCredentials)

  def buildSocks5UserPassAuth(username: String, password: String): Array[Byte] =
    BypassRoutingFsm.buildSocks5UserPassAuth(username, password)

  def buildSocks5ConnectRequest(targetHost: String, targetPort: Int): Array[Byte] =
    BypassRoutingFsm.buildSocks5ConnectRequest(targetHost, targetPort)

  def isValidNhentaiProbeBody(body: String): Boolean =
    BypassRoutingFsm.isValidNhentaiProbeBody(body)

  def shouldStopProbeEarly(succeeded: Boolean, cdnPassed: Boolean, warmBurstMs: Long): Boolean =
    BypassRoutingFsm.shouldStopProbeEarly(succeeded, cdnPassed, warmBurstMs)

  def selectBestProbeStepIndex(
      succeeded: Array[Boolean],
      cdnPassed: Array[Boolean],
      latencyMs: Array[Long],
      warmBurstMs: Array[Long]
  ): Int =
    val succ = safeWrapBooleans(succeeded)
    val cdn = safeWrapBooleans(cdnPassed)
    val lat = safeWrapLongs(latencyMs)
    val warm = safeWrapLongs(warmBurstMs)
    val n = succ.length
    SoaGuards.requireLength("cdnPassed", cdn.length, n)
    SoaGuards.requireLength("latencyMs", lat.length, n)
    SoaGuards.requireLength("warmBurstMs", warm.length, n)
    var bestFullIdx = -1
    var bestApiOnlyIdx = -1
    var i = 0
    while i < n do
      if succ(i) then
        if cdn(i) then
          if bestFullIdx < 0 || warm(i) < warm(bestFullIdx) then
            bestFullIdx = i
        else if bestApiOnlyIdx < 0 || lat(i) < lat(bestApiOnlyIdx) then
          bestApiOnlyIdx = i
      i += 1
    if bestFullIdx >= 0 then bestFullIdx else bestApiOnlyIdx

  def selectProbeWinner(
      modeOrds: Array[Int],
      succeeded: Array[Boolean],
      cdnPassed: Array[Boolean],
      latencyMs: Array[Long],
      warmBurstMs: Array[Long],
      targetCellular: Boolean,
      baseHost: String
  ): ProbeWinnerDto =
    val modes = safeWrapInts(modeOrds)
    val succ = safeWrapBooleans(succeeded)
    val cdn = safeWrapBooleans(cdnPassed)
    val lat = safeWrapLongs(latencyMs)
    val warm = safeWrapLongs(warmBurstMs)
    val n = modes.length
    SoaGuards.requireLength("succeeded", succ.length, n)
    SoaGuards.requireLength("cdnPassed", cdn.length, n)
    SoaGuards.requireLength("latencyMs", lat.length, n)
    SoaGuards.requireLength("warmBurstMs", warm.length, n)
    val sel = BypassRoutingFsm.selectProbeWinner(modes, succ, cdn, lat, warm, targetCellular, baseHost)
    new ProbeWinnerDto(sel.succeeded, sel.winnerIndex, sel.winningLatencyMs, sel.summary)

  def isQualifyingTransportErrorMessage(message: String): Boolean =
    BypassRoutingFsm.isQualifyingTransportErrorMessage(message)

  def isQualifyingRuntimeBlockErrorMessage(message: String): Boolean =
    BypassRoutingFsm.isQualifyingRuntimeBlockErrorMessage(message)

  def isValidCdnProbeResponse(
      finalHost: String,
      statusCode: Int,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.isValidCdnProbeResponse(finalHost, statusCode, configuredMirror, originalHost)

  def isValidGeneralInternetProbeResponse(
      statusCode: Int,
      expectedCode: Int,
      requiredBodyToken: String,
      bodyText: String
  ): Boolean =
    BypassRoutingFsm.isValidGeneralInternetProbeResponse(
      statusCode,
      expectedCode,
      requiredBodyToken,
      bodyText
    )

  def isOffSiteRedirectHijack(
      requestHost: String,
      finalHost: String,
      configuredMirror: String,
      originalHost: String
  ): Boolean =
    BypassRoutingFsm.isOffSiteRedirectHijack(requestHost, finalHost, configuredMirror, originalHost)

  def orderUpstreamCandidateIndices(
      hostAddresses: Array[String],
      cooldownUntilMs: Array[Long],
      nowMs: Long
  ): Array[Int] =
    val hosts = safeWrapStrings(hostAddresses)
    val cools = safeWrapLongs(cooldownUntilMs)
    SoaGuards.requireLength("cooldownUntilMs", cools.length, hosts.length)
    BypassRoutingFsm.orderUpstreamCandidateIndices(hosts, cools, nowMs)

  def buildRoutingKey(
      prefEnabled: Boolean,
      vpnActive: Boolean,
      effectiveModeOrd: Int,
      port: Int,
      isCellular: Boolean,
      customProxyActive: Boolean,
      customProxyRedactedSummary: String,
      usernameHash: Int,
      passwordHash: Int
  ): String =
    BypassRoutingFsm.buildRoutingKey(
      prefEnabled = prefEnabled,
      vpnActive = vpnActive,
      effectiveMode = BypassStrategy.fromOrd(effectiveModeOrd),
      port = port,
      isCellular = isCellular,
      customProxyActive = customProxyActive,
      customProxyRedactedSummary = customProxyRedactedSummary,
      usernameHash = usernameHash,
      passwordHash = passwordHash
    )

  /* ==================== GcraRateLimiter Facade =========================== */

  def classifyRateLimitBucketOrd(method: String, encodedPath: String): Int =
    GcraRateLimiter.classifyEndpoint(method, encodedPath) match
      case Some(b) => b.ord
      case None    => -1

  def rateLimitForBucket(bucketOrd: Int, isAuthenticated: Boolean): Int =
    GcraRateLimiter.limitFor(requireBucket(bucketOrd), isAuthenticated)

  def rateLimitMinSpacingMs(bucketOrd: Int, isAuthenticated: Boolean): Long =
    GcraRateLimiter.minSpacingMsFor(requireBucket(bucketOrd), isAuthenticated)

  def computeBurstAllowanceForBucket(bucketOrd: Int, isAuthenticated: Boolean): Int =
    GcraRateLimiter.computeBurstAllowance(requireBucket(bucketOrd), isAuthenticated)

  def computeDefaultBurstAllowance(limit: Int): Int =
    GcraRateLimiter.computeDefaultBurstAllowance(limit)

  def countActiveWindowTimestamps(
      windowTimestamps: Array[Long],
      nowMs: Long,
      bucketOrd: Int
  ): Int =
    GcraRateLimiter.countActiveInWindow(
      safeWrapLongs(windowTimestamps),
      nowMs,
      requireBucket(bucketOrd)
    )

  def hasSpeculativeHeadroomCounts(
      activeCount: Int,
      blockedUntilMs: Long,
      nowMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean
  ): Boolean =
    GcraRateLimiter.hasSpeculativeHeadroomCounts(
      activeCount = activeCount,
      blockedUntilMs = blockedUntilMs,
      nowMs = nowMs,
      bucket = requireBucket(bucketOrd),
      isAuthenticated = isAuthenticated
    )

  def hasSpeculativeHeadroom(
      windowTimestamps: Array[Long],
      blockedUntilMs: Long,
      nowMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean
  ): Boolean =
    GcraRateLimiter.hasSpeculativeHeadroom(
      windowTimestamps = safeWrapLongs(windowTimestamps),
      blockedUntilMs = blockedUntilMs,
      nowMs = nowMs,
      bucket = requireBucket(bucketOrd),
      isAuthenticated = isAuthenticated
    )

  def evaluateRateAcquireCounts(
      activeCount: Int,
      oldestTimestampMs: Long,
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      totalWaitedMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean,
      priorityOrd: Int
  ): RateAcquireDto =
    toRateAcquireDto(
      GcraRateLimiter.evaluateAcquireCounts(
        activeCount = activeCount,
        oldestTimestampMs = oldestTimestampMs,
        nextSlotMs = nextSlotMs,
        blockedUntilMs = blockedUntilMs,
        nowMs = nowMs,
        totalWaitedMs = totalWaitedMs,
        bucket = requireBucket(bucketOrd),
        isAuthenticated = isAuthenticated,
        priority = PriorityLevel.fromOrd(priorityOrd)
      )
    )

  def evaluateRateAcquire(
      windowTimestamps: Array[Long],
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      totalWaitedMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean,
      priorityOrd: Int
  ): RateAcquireDto =
    toRateAcquireDto(
      GcraRateLimiter.evaluateAcquire(
        windowTimestamps = safeWrapLongs(windowTimestamps),
        nextSlotMs = nextSlotMs,
        blockedUntilMs = blockedUntilMs,
        nowMs = nowMs,
        totalWaitedMs = totalWaitedMs,
        bucket = requireBucket(bucketOrd),
        isAuthenticated = isAuthenticated,
        priority = PriorityLevel.fromOrd(priorityOrd)
      )
    )

  def evaluate429ReplayParsed(
      method: String,
      priorityOrd: Int,
      hasRetryAfter: Boolean,
      retryAfterSeconds: Int,
      nowElapsedMs: Long,
      currentBlockedUntilMs: Long
  ): Rate429ReplayParsedDto =
    val res = GcraRateLimiter.evaluate429ReplayParsed(
      method = method,
      priority = PriorityLevel.fromOrd(priorityOrd),
      hasRetryAfter = hasRetryAfter,
      retryAfterSeconds = retryAfterSeconds,
      nowElapsedMs = nowElapsedMs,
      currentBlockedUntilMs = currentBlockedUntilMs
    )
    new Rate429ReplayParsedDto(
      res.backoffSeconds,
      res.backoffMs,
      res.canTransparentReplay,
      res.blockedUntilElapsedMs,
      res.errorWaitSeconds
    )

  def evaluate429Replay(
      retryAfterHeader: String,
      nowElapsedMs: Long,
      nowEpochMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean,
      priorityOrd: Int,
      isGet: Boolean,
      jitterMs: Long
  ): Rate429ReplayDto =
    evaluate429ReplayWithCooldown(
      retryAfterHeader = retryAfterHeader,
      nowElapsedMs = nowElapsedMs,
      nowEpochMs = nowEpochMs,
      currentBlockedUntilMs = GcraRateLimiter.UnsetElapsedMs,
      bucketOrd = bucketOrd,
      isAuthenticated = isAuthenticated,
      priorityOrd = priorityOrd,
      isGet = isGet,
      jitterMs = jitterMs
    )

  def evaluate429ReplayWithCooldown(
      retryAfterHeader: String,
      nowElapsedMs: Long,
      nowEpochMs: Long,
      currentBlockedUntilMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean,
      priorityOrd: Int,
      isGet: Boolean,
      jitterMs: Long
  ): Rate429ReplayDto =
    val res = GcraRateLimiter.evaluate429ReplayWithCooldown(
      retryAfterHeader = retryAfterHeader,
      nowElapsedMs = nowElapsedMs,
      nowEpochMs = nowEpochMs,
      currentBlockedUntilMs = currentBlockedUntilMs,
      bucket = requireBucket(bucketOrd),
      isAuthenticated = isAuthenticated,
      priority = PriorityLevel.fromOrd(priorityOrd),
      isGet = isGet,
      jitterMs = jitterMs
    )
    new Rate429ReplayDto(
      bucketOrd = res.bucket.ord,
      canTransparentReplay = res.canTransparentReplay,
      parsedRetryAfterSec = res.parsedRetryAfterSec,
      backoffSec = res.backoffSec,
      reportedWaitSec = res.reportedWaitSec,
      blockedUntilMs = res.blockedUntilMs,
      sleepMs = res.sleepMs,
      errorMessage = res.errorMessage
    )

  def evaluateReplayAcquireCounts(
      activeCount: Int,
      oldestTimestampMs: Long,
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean
  ): RateAcquireDto =
    toRateAcquireDto(
      GcraRateLimiter.evaluateReplayAcquireCounts(
        activeCount = activeCount,
        oldestTimestampMs = oldestTimestampMs,
        nextSlotMs = nextSlotMs,
        blockedUntilMs = blockedUntilMs,
        nowMs = nowMs,
        bucket = requireBucket(bucketOrd),
        isAuthenticated = isAuthenticated
      )
    )

  def evaluateReplayAcquire(
      windowTimestamps: Array[Long],
      nextSlotMs: Long,
      blockedUntilMs: Long,
      nowMs: Long,
      bucketOrd: Int,
      isAuthenticated: Boolean
  ): RateAcquireDto =
    toRateAcquireDto(
      GcraRateLimiter.evaluateReplayAcquire(
        windowTimestamps = safeWrapLongs(windowTimestamps),
        nextSlotMs = nextSlotMs,
        blockedUntilMs = blockedUntilMs,
        nowMs = nowMs,
        bucket = requireBucket(bucketOrd),
        isAuthenticated = isAuthenticated
      )
    )

  def computeRefundNextSlot(
      currentNextSlotMs: Long,
      minSpacingMs: Long,
      nowMs: Long
  ): Long =
    GcraRateLimiter.computeRefundNextSlot(currentNextSlotMs, minSpacingMs, nowMs)

  def computeRefundNextSlotExact(
      remainingActiveCount: Int,
      currentNextSlotMs: Long,
      minSpacingMs: Long
  ): Long =
    GcraRateLimiter.computeRefundNextSlotExact(
      remainingActiveCount,
      currentNextSlotMs,
      minSpacingMs
    )

  def formatRateLimitMessage(isAuthenticated: Boolean, waitSeconds: Int): String =
    GcraRateLimiter.formatRateLimitMessage(isAuthenticated, waitSeconds)

  /* ==================== ApiErrorClassifier Facade ======================== */

  def parseRetryAfterSeconds(header: String, nowEpochMs: Long): Int =
    ApiErrorClassifier.parseRetryAfterSeconds(header, nowEpochMs) match
      case Some(v) => v
      case None    => -1

  def parseHttpDateEpochMs(raw: String): Long =
    ApiErrorClassifier.parseHttpDateEpochMs(raw) match
      case Some(ms) => ms
      case None     => Long.MinValue

  def parseLiveDetailField(detail: String): LiveDetailFieldDto =
    ApiErrorClassifier.parseLiveDetailField(detail) match
      case None    => null
      case Some(f) => new LiveDetailFieldDto(f.leafField, f.message)

  def parseCommentCount(rawBody: String): Int =
    ApiErrorClassifier.parseCommentCount(rawBody)

  def parseCommentCountExtracted(rawCount: Int, hasCount: Boolean, rawTotal: Int): Int =
    ApiErrorClassifier.parseCommentCountExtracted(rawCount, hasCount, rawTotal)

  def isCloudflareManagedChallenge(
      statusCode: Int,
      contentType: String,
      cfMitigatedHeader: String,
      bodyPreview: String
  ): Boolean =
    ApiErrorClassifier.isCloudflareManagedChallenge(
      statusCode,
      contentType,
      cfMitigatedHeader,
      bodyPreview
    )

  def formatWaitDuration(seconds: Int): String =
    ApiErrorClassifier.formatWaitDuration(seconds)

  def classifyHttpError(
      statusCode: Int,
      contentType: String,
      cfMitigatedHeader: String,
      retryAfterHeader: String,
      bodyPreview: String,
      hasJsonObject: Boolean,
      serverErrorText: String,
      captchaRequired: Boolean,
      captchaPublicKey: String,
      badRequestDetails: Array[String],
      fastApiDetailFields: Array[String],
      fastApiDetailMessages: Array[String],
      nowEpochMs: Long
  ): ClassifiedApiErrorDto =
    val fields = safeWrapStrings(fastApiDetailFields)
    val msgs = safeWrapStrings(fastApiDetailMessages)
    SoaGuards.requireLength("fastApiDetailMessages", msgs.length, fields.length)
    val res = ApiErrorClassifier.classifyHttpError(
      statusCode = statusCode,
      contentType = contentType,
      cfMitigatedHeader = cfMitigatedHeader,
      retryAfterHeader = retryAfterHeader,
      bodyPreview = bodyPreview,
      hasJsonObject = hasJsonObject,
      serverErrorText = serverErrorText,
      captchaRequired = captchaRequired,
      captchaPublicKey = captchaPublicKey,
      badRequestDetails = safeWrapStrings(badRequestDetails),
      fastApiDetailFields = fields,
      fastApiDetailMessages = msgs,
      nowEpochMs = nowEpochMs
    )
    new ClassifiedApiErrorDto(
      kindOrd = res.kind.ord,
      statusCode = res.statusCode,
      userMessage = res.userMessage,
      captchaPublicKey = res.captchaPublicKey,
      retryAfterSeconds = res.retryAfterSeconds,
      isLocalSynthetic = res.isLocalSynthetic,
      fieldErrorKeys = res.fieldErrorKeys,
      fieldErrorValues = res.fieldErrorValues,
      rawDetails = res.rawDetails
    )

  def classifyTransportMessage(
      transportKindOrd: Int,
      rootMessage: String,
      errorMessage: String,
      fallback: String
  ): String =
    ApiErrorClassifier.classifyTransportMessage(
      TransportErrorKind.fromOrd(transportKindOrd),
      rootMessage,
      errorMessage,
      fallback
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

  def formatInstalledVersionLabel(
      versionName: String,
      versionCode: Int,
      isCelebi: Boolean
  ): String =
    OtaLifecycleEngine.formatInstalledVersionLabel(versionName, versionCode, isCelebi)

  def formatApkFileName(
      versionName: String,
      versionCode: Int,
      commitSha: String
  ): String =
    OtaLifecycleEngine.formatApkFileName(versionName, versionCode, commitSha, false)

  def formatApkFileName(
      versionName: String,
      versionCode: Int,
      commitSha: String,
      isCelebi: Boolean
  ): String =
    OtaLifecycleEngine.formatApkFileName(versionName, versionCode, commitSha, isCelebi)

  def isStaleCachedApk(
      fileName: String,
      currentVersionCode: Int,
      currentCommitSha: String
  ): Boolean =
    OtaLifecycleEngine.isStaleCachedApk(fileName, currentVersionCode, currentCommitSha)

  def selectOtaCandidateOrd(
      includeBeta: Boolean,
      hasBeta: Boolean,
      betaVersionCode: Int,
      hasStable: Boolean,
      stableVersionCode: Int
  ): Int =
    OtaLifecycleEngine
      .selectCandidate(includeBeta, hasBeta, betaVersionCode, hasStable, stableVersionCode)
      .ord

  def selectOtaCandidateForVariantOrd(
      includeBeta: Boolean,
      isCelebi: Boolean,
      hasBeta: Boolean,
      betaVersionCode: Int,
      betaApkUrl: String,
      betaSha256: String,
      betaCelebiApkUrl: String,
      betaCelebiSha256: String,
      hasStable: Boolean,
      stableVersionCode: Int,
      stableApkUrl: String,
      stableSha256: String,
      stableCelebiApkUrl: String,
      stableCelebiSha256: String
  ): Int =
    OtaLifecycleEngine
      .selectCandidateForVariant(
        includeBeta = includeBeta,
        isCelebi = isCelebi,
        hasBeta = hasBeta,
        betaVersionCode = betaVersionCode,
        betaApkUrl = betaApkUrl,
        betaSha256 = betaSha256,
        betaCelebiApkUrl = betaCelebiApkUrl,
        betaCelebiSha256 = betaCelebiSha256,
        hasStable = hasStable,
        stableVersionCode = stableVersionCode,
        stableApkUrl = stableApkUrl,
        stableSha256 = stableSha256,
        stableCelebiApkUrl = stableCelebiApkUrl,
        stableCelebiSha256 = stableCelebiSha256
      )
      .ord

  def isOtaUpdateAvailable(
      currentVersionCode: Int,
      deviceSdkInt: Int,
      manifestMinSdk: Int,
      hasCandidate: Boolean,
      candidateVersionCode: Int,
      candidateChannel: String,
      candidateApkUrl: String,
      candidateCommitSha: String,
      currentCommitSha: String
  ): Boolean =
    OtaLifecycleEngine.isUpdateAvailable(
      currentVersionCode = currentVersionCode,
      deviceSdkInt = deviceSdkInt,
      manifestMinSdk = manifestMinSdk,
      hasCandidate = hasCandidate,
      candidateVersionCode = candidateVersionCode,
      candidateChannel = candidateChannel,
      candidateApkUrl = candidateApkUrl,
      candidateCommitSha = candidateCommitSha,
      currentCommitSha = currentCommitSha
    )

  def isOtaUpdateAvailableForVariant(
      currentVersionCode: Int,
      deviceSdkInt: Int,
      manifestMinSdk: Int,
      manifestCelebiMinSdk: Int,
      hasCandidate: Boolean,
      candidateVersionCode: Int,
      candidateChannel: String,
      candidateApkUrl: String,
      candidateSha256: String,
      candidateCelebiApkUrl: String,
      candidateCelebiSha256: String,
      candidateCelebiMinSdk: Int,
      candidateCommitSha: String,
      currentCommitSha: String,
      isCelebi: Boolean
  ): Boolean =
    OtaLifecycleEngine.isUpdateAvailableForVariant(
      currentVersionCode = currentVersionCode,
      deviceSdkInt = deviceSdkInt,
      manifestMinSdk = manifestMinSdk,
      manifestCelebiMinSdk = manifestCelebiMinSdk,
      hasCandidate = hasCandidate,
      candidateVersionCode = candidateVersionCode,
      candidateChannel = candidateChannel,
      candidateApkUrl = candidateApkUrl,
      candidateSha256 = candidateSha256,
      candidateCelebiApkUrl = candidateCelebiApkUrl,
      candidateCelebiSha256 = candidateCelebiSha256,
      candidateCelebiMinSdk = candidateCelebiMinSdk,
      candidateCommitSha = candidateCommitSha,
      currentCommitSha = currentCommitSha,
      isCelebi = isCelebi
    )

  def isPackageCompatibleForInPlaceUpdate(
      installedApplicationId: String,
      manifestApplicationId: String
  ): Boolean =
    OtaLifecycleEngine.isPackageCompatibleForInPlaceUpdate(
      installedApplicationId,
      manifestApplicationId
    )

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

  def formatChangelogForDisplay(
      rawChangelog: String,
      commitTitle: String
  ): FormattedChangelogDto =
    val res = OtaLifecycleEngine.formatChangelogForDisplay(rawChangelog, commitTitle)
    new FormattedChangelogDto(
      summaryBullets = res.summaryBullets,
      fullLines = res.fullLines,
      hasMoreDetails = res.hasMoreDetails
    )

  def evaluatePreDownloadPart(
      resumeFromPart: Boolean,
      forceRedownload: Boolean,
      partExists: Boolean,
      partLen: Long,
      expectedTotalBytes: Long,
      partHasValidZipMagic: Boolean,
      partSha256Matches: Boolean
  ): PreDownloadPartDto =
    OtaLifecycleEngine.evaluatePreDownloadPart(
      resumeFromPart = resumeFromPart,
      forceRedownload = forceRedownload,
      partExists = partExists,
      partLen = partLen,
      expectedTotalBytes = expectedTotalBytes,
      partHasValidZipMagic = partHasValidZipMagic,
      partSha256Matches = partSha256Matches
    ) match
      case PreDownloadPartAction.PromotePart =>
        new PreDownloadPartDto(0, 0L)
      case PreDownloadPartAction.ResumeFrom(offset) =>
        new PreDownloadPartDto(1, offset)
      case PreDownloadPartAction.DeleteAndStartFresh =>
        new PreDownloadPartDto(2, 0L)

  def evaluateDownloadResumeResponse(
      httpCode: Int,
      resumeOffset: Long,
      retriedAfter416: Boolean,
      finalUrlIsHttps: Boolean,
      finalUrlScheme: String,
      finalUrlHost: String,
      contentTypeHeader: String,
      contentRangeHeader: String,
      responseContentLength: Long,
      partFileLen: Long,
      expectedTotalBytes: Long,
      partHasValidZipMagic: Boolean,
      partSha256Matches: Boolean
  ): DownloadResumeDto =
    OtaLifecycleEngine.evaluateDownloadResumeResponse(
      httpCode = httpCode,
      resumeOffset = resumeOffset,
      retriedAfter416 = retriedAfter416,
      finalUrlIsHttps = finalUrlIsHttps,
      finalUrlScheme = finalUrlScheme,
      finalUrlHost = finalUrlHost,
      contentTypeHeader = contentTypeHeader,
      contentRangeHeader = contentRangeHeader,
      responseContentLength = responseContentLength,
      partFileLen = partFileLen,
      expectedTotalBytes = expectedTotalBytes,
      partHasValidZipMagic = partHasValidZipMagic,
      partSha256Matches = partSha256Matches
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
