package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, SoaGuards}
import DomainTypes.PackedState
import java.nio.charset.StandardCharsets
import java.util.{HashSet, Locale}
import scala.annotation.switch

/*
 * Closed JVM enum matching IspBypassMode (ordinal == IspBypassMode.storageKey).
 * 0=Auto, 1=TlsRecordSplit, 2=TcpSniSplit, 3=OobDesync, 4=DohOnly,
 * 5=TlsMultiFragment.
 */
enum BypassStrategy(val displayLabel: String) extends java.lang.Enum[BypassStrategy]:
  case Auto extends BypassStrategy("Auto")
  case TlsRecordSplit extends BypassStrategy("TLS Record Split")
  case TcpSniSplit extends BypassStrategy("TCP SNI Split")
  case OobDesync extends BypassStrategy("OOB Desync")
  case DohOnly extends BypassStrategy("DoH Only")
  case TlsMultiFragment extends BypassStrategy("TLS Multi-Fragment")

object BypassStrategy:
  inline given CanEqual[BypassStrategy, BypassStrategy] = CanEqual.derived

  val AutoStrategyOrderOrds: Array[Int] =
    val out = new Array[Int](5)
    out(0) = 4
    out(1) = 1
    out(2) = 2
    out(3) = 5
    out(4) = 3
    out

  def fromOrd(ord: Int): BypassStrategy =
    (ord: @switch) match
      case 0 => BypassStrategy.Auto
      case 1 => BypassStrategy.TlsRecordSplit
      case 2 => BypassStrategy.TcpSniSplit
      case 3 => BypassStrategy.OobDesync
      case 4 => BypassStrategy.DohOnly
      case 5 => BypassStrategy.TlsMultiFragment
      case _ => BypassStrategy.Auto

  def nextInAutoOrder(current: BypassStrategy): BypassStrategy =
    current match
      case BypassStrategy.DohOnly          => BypassStrategy.TlsRecordSplit
      case BypassStrategy.TlsRecordSplit   => BypassStrategy.TcpSniSplit
      case BypassStrategy.TcpSniSplit      => BypassStrategy.TlsMultiFragment
      case BypassStrategy.TlsMultiFragment => BypassStrategy.OobDesync
      case BypassStrategy.OobDesync        => BypassStrategy.DohOnly
      case BypassStrategy.Auto             => BypassStrategy.TlsRecordSplit

/*
 * Closed JVM enum matching CustomProxyType (ordinal == CustomProxyType.storageKey).
 * 0=None, 1=Http, 2=Socks5.
 */
enum ProxyKind(val displayLabel: String) extends java.lang.Enum[ProxyKind]:
  case None extends ProxyKind("Off")
  case Http extends ProxyKind("HTTP")
  case Socks5 extends ProxyKind("SOCKS5")

object ProxyKind:
  inline given CanEqual[ProxyKind, ProxyKind] = CanEqual.derived

  def fromOrd(ord: Int): ProxyKind =
    (ord: @switch) match
      case 0 => ProxyKind.None
      case 1 => ProxyKind.Http
      case 2 => ProxyKind.Socks5
      case _ => ProxyKind.None

/*
 * Closed JVM enum matching DohProvider (ordinal == DohProvider.storageKey).
 */
enum DohProviderKind extends java.lang.Enum[DohProviderKind]:
  case Cloudflare, Google, Quad9, AdGuard, AliDns, DnsPod

object DohProviderKind:
  def fromEndpointUrlOrd(url: String): Int =
    val lower = CharScan.trimLowerRoot(url)
    if lower.isEmpty then -1
    else if lower.contains("1.1.1.1") || lower.contains("1.0.0.1") then Cloudflare.ordinal
    else if lower.contains("94.140.14.140") || lower.contains("94.140.14.141") then AdGuard.ordinal
    else if lower.contains("9.9.9.9") || lower.contains("149.112.112.112") then Quad9.ordinal
    else if lower.contains("8.8.8.8") || lower.contains("8.8.4.4") then Google.ordinal
    else if lower.contains("223.5.5.5") || lower.contains("223.6.6.6") then AliDns.ordinal
    else if lower.contains("1.12.12.12") || lower.contains("120.53.53.53") then DnsPod.ordinal
    else -1

/* Closed ADTs for resolved routing plans and circuit-breaker FSM transitions. */
enum BypassPlan:
  case Direct
  case VpnPassthrough
  case UpstreamProxy(kind: ProxyKind)
  case Desync(strategy: BypassStrategy)

object BypassPlan:
  inline given CanEqual[BypassPlan, BypassPlan] = CanEqual.derived

enum CircuitEvent:
  case TransportSuccess
  case TransportFailure(isProtectedHost: Boolean, isTimeoutOrReset: Boolean, nowMs: Long)
  case VpnChanged(active: Boolean)
  case Reset

object CircuitEvent:
  inline given CanEqual[CircuitEvent, CircuitEvent] = CanEqual.derived

enum CircuitDecision:
  case Stay
  case SwitchStrategy(nextStrategyOrd: Int)
  case TripAndFallback
  case CooldownActive

object CircuitDecision:
  inline given CanEqual[CircuitDecision, CircuitDecision] = CanEqual.derived

final class CircuitTransitionResult(
    val failureCount: Int,
    val waveStartMs: Long,
    val cooldownUntilMs: Long,
    val decision: CircuitDecision
)

final class ConnectTarget(val host: String, val port: Int)

final class DpiCircuitSuccessResult(
    val shouldResetFailures: Boolean,
    val nextConsecutiveFailures: Int
)

final class DpiCircuitFailureResult(
    val actionOrd: Int,
    val nextConsecutiveFailures: Int,
    val nextLastFailureWaveElapsedMs: Long,
    val nextLastSelfHealElapsedMs: Long
)

/*
 * Pure zero-regex, zero-Predef ISP bypass routing FSM, RFC 4291 / IPv4 / IPv6
 * / NAT64 / SSRF guard, custom proxy validator, TLS ClientHello SNI splitter,
 * and circuit-breaker state machine with 100% parity to IspBypassPolicy.kt,
 * HostSecurityPolicy.kt, MetaDohDns.kt, and MetaDpiBypassManager.kt.
 */
object BypassRoutingFsm:

  final val OriginalHost: String = "nhentai.net"
  final val MinDnsTtlSeconds: Long = 60L
  final val MaxDnsTtlSeconds: Long = 3600L
  final val FailureBurstCoalesceMs: Long = 250L
  final val SelfHealFailureThreshold: Int = 3
  final val SelfHealCooldownMs: Long = 60_000L
  final val FastPassBurstThresholdMs: Long = 800L

  val DohBootstrapHosts: HashSet[String] = SoaGuards.setFromPipe(
    "1.1.1.1|1.0.0.1|8.8.8.8|8.8.4.4|9.9.9.9|149.112.112.112|94.140.14.140|94.140.14.141|" +
      "223.5.5.5|223.6.6.6|1.12.12.12|120.53.53.53|cloudflare-dns.com|one.one.one.one|" +
      "dns.google|dns.quad9.net|dns.adguard-dns.com|dns.adguard.com|dns.alidns.com|doh.pub"
  )

  private val CompoundTlds: HashSet[String] = SoaGuards.setFromPipe(
    "co.uk|or.id|com.tr|com.br|ne.jp|co.jp|com.cn"
  )

  /* ==================== Effective Mode & Routing Plan ==================== */

  def resolveEffectiveMode(
      configuredMode: BypassStrategy, autoResolvedMode: BypassStrategy
  ): BypassStrategy =
    if configuredMode != BypassStrategy.Auto then configuredMode
    else if autoResolvedMode == BypassStrategy.Auto then BypassStrategy.TlsRecordSplit
    else autoResolvedMode

  def resolveBypassPlan(
      enabled: Boolean, vpnActive: Boolean, proxyKind: ProxyKind, proxyValid: Boolean,
      configuredStrategy: BypassStrategy, autoResolvedStrategy: BypassStrategy
  ): BypassPlan =
    proxyKind match
      case kind @ (ProxyKind.Http | ProxyKind.Socks5) if proxyValid =>
        BypassPlan.UpstreamProxy(kind)
      case ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5 =>
        if !enabled then BypassPlan.Direct
        else if vpnActive then BypassPlan.VpnPassthrough
        else BypassPlan.Desync(resolveEffectiveMode(configuredStrategy, autoResolvedStrategy))

  def needsLocalGateway(plan: BypassPlan): Boolean =
    plan match
      case BypassPlan.Direct | BypassPlan.VpnPassthrough            => false
      case BypassPlan.UpstreamProxy(_) | BypassPlan.Desync(_)       => true

  def shouldOkHttpUseGateway(plan: BypassPlan): Boolean =
    plan match
      case BypassPlan.Direct | BypassPlan.VpnPassthrough => false
      case BypassPlan.UpstreamProxy(_)                   => true
      case BypassPlan.Desync(strategy)                   => strategy != BypassStrategy.DohOnly

  /* ==================== Unified Circuit-Breaker Core ===================== */

  /*
   * Shared failure-wave streak & cooldown evaluator:
   *   0 = coalesced (ignore), 1 = streak below threshold,
   *   2 = threshold reached during cooldown, 3 = trigger self-heal.
   */
  private def evaluateFailureWaveStep(
      nowMs: Long, consecutiveFailures: Int, waveStartMs: Long,
      requirePositiveWaveForCoalesce: Boolean, burstCoalesceMs: Long,
      failureThreshold: Int, inCooldown: Boolean
  ): Int =
    if (!requirePositiveWaveForCoalesce || waveStartMs > 0L) && (nowMs - waveStartMs) < burstCoalesceMs then 0
    else if consecutiveFailures + 1 < failureThreshold then 1
    else if inCooldown then 2
    else 3

  def evaluateCircuitBreakerTransition(
      enabled: Boolean, vpnActive: Boolean, proxyKind: ProxyKind,
      configuredStrategy: BypassStrategy, effectiveStrategy: BypassStrategy,
      event: CircuitEvent, failureCount: Int, waveStartMs: Long, cooldownUntilMs: Long,
      isOnline: Boolean, isBenchmarkOrHealInFlight: Boolean
  ): CircuitTransitionResult =
    event match
      case CircuitEvent.Reset =>
        new CircuitTransitionResult(0, 0L, 0L, CircuitDecision.Stay)
      case CircuitEvent.VpnChanged(_) =>
        new CircuitTransitionResult(0, 0L, cooldownUntilMs, CircuitDecision.Stay)
      case CircuitEvent.TransportSuccess =>
        new CircuitTransitionResult(0, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)
      case CircuitEvent.TransportFailure(isProtectedHost, isTimeoutOrReset, nowMs) =>
        evaluateTransportFailure(
          enabled, vpnActive, proxyKind, configuredStrategy, effectiveStrategy,
          isProtectedHost, isTimeoutOrReset, nowMs, failureCount, waveStartMs,
          cooldownUntilMs, isOnline, isBenchmarkOrHealInFlight
        )

  private def evaluateTransportFailure(
      enabled: Boolean, vpnActive: Boolean, proxyKind: ProxyKind,
      configuredStrategy: BypassStrategy, effectiveStrategy: BypassStrategy,
      isProtectedHost: Boolean, isTimeoutOrReset: Boolean, nowMs: Long,
      failureCount: Int, waveStartMs: Long, cooldownUntilMs: Long,
      isOnline: Boolean, isBenchmarkOrHealInFlight: Boolean
  ): CircuitTransitionResult =
    if !enabled || vpnActive || proxyKind != ProxyKind.None ||
      !isOnline || isBenchmarkOrHealInFlight || !isProtectedHost || !isTimeoutOrReset
    then
      return new CircuitTransitionResult(failureCount, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)
    val step = evaluateFailureWaveStep(
      nowMs, failureCount, waveStartMs, true, FailureBurstCoalesceMs,
      SelfHealFailureThreshold, cooldownUntilMs > 0L && nowMs < cooldownUntilMs
    )
    (step: @switch) match
      case 0 => new CircuitTransitionResult(failureCount, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)
      case 1 => new CircuitTransitionResult(failureCount + 1, nowMs, cooldownUntilMs, CircuitDecision.Stay)
      case 2 => new CircuitTransitionResult(failureCount + 1, nowMs, cooldownUntilMs, CircuitDecision.CooldownActive)
      case _ =>
        val decision =
          if configuredStrategy == BypassStrategy.Auto then
            CircuitDecision.SwitchStrategy(BypassStrategy.nextInAutoOrder(effectiveStrategy).ordinal)
          else CircuitDecision.TripAndFallback
        new CircuitTransitionResult(0, nowMs, nowMs + SelfHealCooldownMs, decision)

  def evaluateCircuitSuccessCore(
      host: String, configuredMirror: String, originalHost: String, consecutiveFailures: Int
  ): DpiCircuitSuccessResult =
    if !shouldRouteOkHttpThroughProxy(host, configuredMirror, originalHost) then
      new DpiCircuitSuccessResult(false, consecutiveFailures)
    else
      new DpiCircuitSuccessResult(consecutiveFailures != 0, 0)

  /*
   * actionOrd: 0=IGNORE, 1=MAYBE_AUTO_ENABLE, 2=RECORD_FAILURE, 3=TRIGGER_SELF_HEAL.
   */
  def evaluateCircuitFailureCore(
      callCanceled: Boolean, isApiOrHttpStatusError: Boolean, isInterruptedNonTimeout: Boolean,
      isOnline: Boolean, isVpnActive: Boolean, isCustomProxyActive: Boolean,
      host: String, configuredMirror: String, originalHost: String,
      isQualifyingFailure: Boolean, ispBypassEnabled: Boolean, isBypassEffectivelyActive: Boolean,
      isProbeBenchmarkRunning: Boolean, isSelfHealingInFlight: Boolean, nowElapsedMs: Long,
      consecutiveFailures: Int, lastFailureWaveElapsedMs: Long, lastSelfHealElapsedMs: Long,
      failureBurstCoalesceMs: Long, selfHealFailureThreshold: Int, selfHealCooldownMs: Long
  ): DpiCircuitFailureResult =
    val unchanged = new DpiCircuitFailureResult(0, consecutiveFailures, lastFailureWaveElapsedMs, lastSelfHealElapsedMs)
    if callCanceled || isApiOrHttpStatusError || isInterruptedNonTimeout ||
      !isOnline || isVpnActive || isCustomProxyActive || !isQualifyingFailure ||
      !shouldRouteOkHttpThroughProxy(host, configuredMirror, originalHost)
    then return unchanged
    if !ispBypassEnabled then
      return new DpiCircuitFailureResult(1, consecutiveFailures, lastFailureWaveElapsedMs, lastSelfHealElapsedMs)
    if !isBypassEffectivelyActive || isProbeBenchmarkRunning || isSelfHealingInFlight then
      return unchanged
    val step = evaluateFailureWaveStep(
      nowElapsedMs, consecutiveFailures, lastFailureWaveElapsedMs, false, failureBurstCoalesceMs,
      selfHealFailureThreshold, lastSelfHealElapsedMs > 0L && (nowElapsedMs - lastSelfHealElapsedMs) < selfHealCooldownMs
    )
    (step: @switch) match
      case 0     => unchanged
      case 1 | 2 => new DpiCircuitFailureResult(2, consecutiveFailures + 1, nowElapsedMs, lastSelfHealElapsedMs)
      case _     => new DpiCircuitFailureResult(3, 0, nowElapsedMs, nowElapsedMs)

  /* ==================== Host Security & SSRF / IP Guards ================= */

  def clampDnsTtlSeconds(rawTtlSeconds: Long): Long =
    if rawTtlSeconds < MinDnsTtlSeconds then MinDnsTtlSeconds
    else if rawTtlSeconds > MaxDnsTtlSeconds then MaxDnsTtlSeconds
    else rawTtlSeconds

  def normalizeHost(raw: String): String =
    if raw == null then return ""
    var trimmed = CharScan.trim(raw)
    if trimmed.isEmpty then return ""
    if trimmed.charAt(0) == '[' then trimmed = trimmed.substring(1)
    if !trimmed.isEmpty && trimmed.charAt(trimmed.length - 1) == ']' then
      trimmed = trimmed.substring(0, trimmed.length - 1)
    var end = trimmed.length
    while end > 0 && trimmed.charAt(end - 1) == '.' do end -= 1
    if end <= 0 then ""
    else trimmed.substring(0, end).toLowerCase(Locale.ROOT)

  private def isSiteHost(host: String, configuredMirror: String, originalHost: String): Boolean =
    val nh = CharScan.trimLowerRoot(host)
    if nh.isEmpty then false
    else
      CharScan.belongsToSiteHost(nh, CharScan.trimLowerRoot(configuredMirror)) ||
        CharScan.belongsToSiteHost(nh, CharScan.trimLowerRoot(originalHost))

  private def hasOnlyValidHostChars(host: String, allowColon: Boolean): Boolean =
    var i = 0
    val len = host.length
    while i < len do
      val ch = host.charAt(i)
      if !CharScan.isAsciiHostChar(ch) then
        if CharScan.isWhitespace(ch) ||
          ch == '/' || ch == '@' || ch == '?' || ch == '#' || ch == '\\' ||
          (!allowColon && ch == ':')
        then return false
      i += 1
    true

  private def parseStrictIpv4BytesRange(text: String, start: Int, end: Int): Array[Byte] =
    val len = end - start
    if len < 7 || len > 15 then return null
    val out = new Array[Byte](4)
    var partIdx = 0
    var pos = start
    while partIdx < 4 do
      val segEnd = if partIdx < 3 then text.indexOf('.', pos) else end
      if segEnd < 0 || segEnd > end then return null
      val segLen = segEnd - pos
      if segLen < 1 || segLen > 3 || (segLen > 1 && text.charAt(pos) == '0') then return null
      val num = CharScan.parseUnsignedIntRange(text, pos, segEnd, 1, 3)
      if num < 0 || num > 255 then return null
      out(partIdx) = num.toByte
      pos = segEnd + 1
      partIdx += 1
    out

  private def isForbiddenIpv4Octets(b0: Int, b1: Int): Boolean =
    if b0 == 0 || b0 == 10 || b0 == 127 || b0 >= 224 then true
    else if b0 == 100 then b1 >= 64 && b1 <= 127
    else if b0 == 169 then b1 == 254
    else if b0 == 172 then b1 >= 16 && b1 <= 31
    else if b0 == 192 then b1 == 168
    else false

  private def allZeroBytes(b: Array[Byte], from: Int, until: Int): Boolean =
    var i = from
    while i < until do
      if b(i).toInt != 0 then return false
      i += 1
    true

  private def writeGroupsToBytes(groups: Array[Int], count: Int, out: Array[Byte], baseGroup: Int): Unit =
    var i = 0
    while i < count do
      val g = groups(i)
      val idx = (baseGroup + i) * 2
      out(idx) = ((g >>> 8) & 0xff).toByte
      out(idx + 1) = (g & 0xff).toByte
      i += 1

  /*
   * Pure RFC 4291 IPv6 literal parser -> 16 raw bytes (or null if invalid).
   * Zero DNS lookup, zero Regex, supports :: compression and trailing IPv4.
   */
  def parseStrictIpv6Bytes(text: String): Array[Byte] =
    if text == null then return null
    val len = text.length
    if len < 2 || len > 45 || text.indexOf(":::") >= 0 then return null
    if text.charAt(0) == ':' && !text.startsWith("::") then return null
    if text.charAt(len - 1) == ':' && !text.endsWith("::") then return null
    val doubleColonIdx = text.indexOf("::")
    if doubleColonIdx >= 0 then
      if text.indexOf("::", doubleColonIdx + 2) >= 0 then return null
      val leftBuf = new Array[Int](8)
      val rightBuf = new Array[Int](8)
      val leftCount =
        if doubleColonIdx == 0 then 0
        else parseIpv6SideGroups(text, 0, doubleColonIdx, false, leftBuf)
      if leftCount < 0 then return null
      val rightStart = doubleColonIdx + 2
      val rightCount =
        if rightStart >= len then 0
        else parseIpv6SideGroups(text, rightStart, len, true, rightBuf)
      if rightCount < 0 || leftCount + rightCount > 7 then return null
      val out = new Array[Byte](16)
      writeGroupsToBytes(leftBuf, leftCount, out, 0)
      writeGroupsToBytes(rightBuf, rightCount, out, 8 - rightCount)
      out
    else
      val groups = new Array[Int](8)
      if parseIpv6SideGroups(text, 0, len, true, groups) != 8 then return null
      val out = new Array[Byte](16)
      writeGroupsToBytes(groups, 8, out, 0)
      out

  private def parseIpv6SideGroups(
      text: String, start: Int, end: Int, allowTrailingIpv4: Boolean, dst: Array[Int]
  ): Int =
    var pos = start
    var groupCount = 0
    while pos < end do
      val nextColon = text.indexOf(':', pos)
      val segEnd = if nextColon < 0 || nextColon >= end then end else nextColon
      val isLast = segEnd == end
      val segLen = segEnd - pos
      if segLen <= 0 then return -1
      if CharScan.indexOfChar(text, '.', pos, segEnd) >= 0 then
        if !allowTrailingIpv4 || !isLast || groupCount + 2 > 8 then return -1
        val v4 = parseStrictIpv4BytesRange(text, pos, segEnd)
        if v4 == null then return -1
        dst(groupCount) = ((v4(0).toInt & 0xff) << 8) | (v4(1).toInt & 0xff)
        dst(groupCount + 1) = ((v4(2).toInt & 0xff) << 8) | (v4(3).toInt & 0xff)
        groupCount += 2
      else
        if segLen > 4 || groupCount >= 8 then return -1
        var value = 0
        var k = pos
        while k < segEnd do
          val h = CharScan.asciiHexValue(text.charAt(k))
          if h < 0 then return -1
          value = (value << 4) | h
          k += 1
        dst(groupCount) = value
        groupCount += 1
      pos = if isLast then end else segEnd + 1
    groupCount

  def isRfc6052Nat64Bytes(b: Array[Byte]): Boolean =
    if b == null || b.length != 16 then false
    else if (b(0).toInt & 0xff) != 0x00 || (b(1).toInt & 0xff) != 0x64 ||
      (b(2).toInt & 0xff) != 0xff || (b(3).toInt & 0xff) != 0x9b
    then false
    else if (b(4).toInt & 0xff) == 0x00 && (b(5).toInt & 0xff) == 0x01 then true
    else allZeroBytes(b, 4, 12)

  def isGlobalUnicastIpv6Bytes(b: Array[Byte]): Boolean =
    if b == null || b.length != 16 then false
    else
      val first = b(0).toInt & 0xff
      (first & 0xfe) != 0xfc && (first & 0xe0) == 0x20

  def isForbiddenIpv6Bytes(b: Array[Byte]): Boolean =
    if b == null || b.length != 16 then return true
    val last = b(15).toInt & 0xff
    if allZeroBytes(b, 0, 15) && (last == 0 || last == 1) then return true
    val first = b(0).toInt & 0xff
    val second = b(1).toInt & 0xff
    if (first & 0xfe) == 0xfc || (first == 0xfe && (second & 0xc0) == 0x80) || first == 0xff then
      return true
    if allZeroBytes(b, 0, 10) && (b(10).toInt & 0xff) == 0xff && (b(11).toInt & 0xff) == 0xff then
      isForbiddenIpv4Octets(b(12).toInt & 0xff, b(13).toInt & 0xff)
    else false

  def isLoopbackOrForbiddenTarget(rawHost: String): Boolean =
    val host = normalizeHost(rawHost)
    if host.isEmpty || host == "localhost" || host.endsWith(".localhost") then return true
    val v4 = parseStrictIpv4BytesRange(host, 0, host.length)
    if v4 != null then return isForbiddenIpv4Octets(v4(0).toInt & 0xff, v4(1).toInt & 0xff)
    if host.indexOf(':') < 0 then return false
    val zoneIdx = host.indexOf('%')
    val cleanV6 = if zoneIdx >= 0 then host.substring(0, zoneIdx) else host
    val v6Bytes = parseStrictIpv6Bytes(cleanV6)
    if v6Bytes == null then return true
    if cleanV6.startsWith("::ffff:") then
      val tailV4 = parseStrictIpv4BytesRange(cleanV6, 7, cleanV6.length)
      return tailV4 == null || isForbiddenIpv4Octets(tailV4(0).toInt & 0xff, tailV4(1).toInt & 0xff)
    isForbiddenIpv6Bytes(v6Bytes)

  def isLoopbackProxyHost(rawHost: String): Boolean =
    val h = normalizeHost(rawHost)
    h == "127.0.0.1" || h == "localhost" || h == "::1" || h == "0:0:0:0:0:0:0:1"

  def isDohBootstrapHost(rawHost: String): Boolean =
    val host = normalizeHost(rawHost)
    !host.isEmpty && DohBootstrapHosts.contains(host)

  def isOtaOrExcludedHost(rawHost: String): Boolean =
    val host = normalizeHost(rawHost)
    !host.isEmpty && (
      CharScan.belongsToSiteHost(host, "github.com") ||
        CharScan.belongsToSiteHost(host, "githubusercontent.com") ||
        CharScan.belongsToSiteHost(host, "githubassets.com")
    )

  def isAllowedProxyTargetHost(
      rawHost: String, configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    val host = normalizeHost(rawHost)
    if host.isEmpty || isLoopbackOrForbiddenTarget(host) || isDohBootstrapHost(host) || isOtaOrExcludedHost(host) then
      false
    else if isSiteHost(host, configuredMirror, originalHost) then true
    else
      CharScan.belongsToSiteHost(host, "cloudflare.com") ||
        CharScan.belongsToSiteHost(host, "cloudflareinsights.com") ||
        CharScan.belongsToSiteHost(host, "hcaptcha.com") ||
        CharScan.belongsToSiteHost(host, "recaptcha.net") ||
        CharScan.belongsToSiteHost(host, "google.com") ||
        CharScan.belongsToSiteHost(host, "gstatic.com")

  def shouldRouteOkHttpThroughProxy(
      rawHost: String, configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    val host = normalizeHost(rawHost)
    if host.isEmpty || isLoopbackOrForbiddenTarget(host) || isDohBootstrapHost(host) || isOtaOrExcludedHost(host) then
      false
    else isSiteHost(host, configuredMirror, originalHost)

  def shouldApplyDpiDesync(
      rawHost: String, configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    shouldRouteOkHttpThroughProxy(rawHost, configuredMirror, originalHost)

  /* ==================== Custom Proxy Config Validation =================== */

  def validateCustomProxyConfig(
      kind: ProxyKind, host: String, port: Int, username: String, password: String, localGatewayPort: Int
  ): String =
    kind match
      case ProxyKind.None => null
      case ProxyKind.Http | ProxyKind.Socks5 =>
        val cleanHost = normalizeHost(host)
        if cleanHost.isEmpty then "Proxy host is required."
        else if cleanHost.length > 253 then "Proxy host is too long."
        else if !hasOnlyValidHostChars(cleanHost, allowColon = true) then "Proxy host contains invalid characters."
        else if port < 1 || port > 65535 then "Proxy port must be between 1 and 65535."
        else if isLoopbackProxyHost(cleanHost) && localGatewayPort > 0 && port == localGatewayPort then
          "Proxy port cannot point back to Meta's local gateway port."
        else if CharScan.nonNull(username).getBytes(StandardCharsets.UTF_8).length > 255 ||
          CharScan.nonNull(password).getBytes(StandardCharsets.UTF_8).length > 255
        then "Proxy credentials exceed 255 bytes."
        else null

  def redactedCustomProxySummary(
      kind: ProxyKind, host: String, port: Int, hasCredentials: Boolean
  ): String =
    kind match
      case ProxyKind.None => "Off"
      case ProxyKind.Http | ProxyKind.Socks5 =>
        val normalized = normalizeHost(host)
        val displayHost = if normalized.isEmpty then "<unset>" else normalized
        val displayPort = if port >= 1 && port <= 65535 then port.toString else "?"
        val authSuffix = if hasCredentials then " (auth)" else ""
        s"${kind.displayLabel} $displayHost:$displayPort$authSuffix"

  /* ==================== TLS ClientHello Desync Core ====================== */

  private inline def readU16(buf: Array[Byte], offset: Int): Int =
    ((buf(offset).toInt & 0xff) << 8) | (buf(offset + 1).toInt & 0xff)

  def isTlsHandshakeHeader(buf: Array[Byte], length: Int): Boolean =
    if buf == null || length < 5 || length > buf.length then false
    else
      val minor = buf(2).toInt & 0xff
      (buf(0).toInt & 0xff) == 0x16 && (buf(1).toInt & 0xff) == 0x03 && minor >= 0x00 && minor <= 0x04

  def readTlsRecordLength(buf: Array[Byte]): Int =
    if buf == null || buf.length < 5 then -1 else readU16(buf, 3)

  def isTlsClientHello(buf: Array[Byte], length: Int): Boolean =
    isTlsHandshakeHeader(buf, length) && length >= 44 && (buf(5).toInt & 0xff) == 0x01

  def findSniRangePacked(buf: Array[Byte], length: Int): Long =
    if !isTlsClientHello(buf, length) then return PackedState.Absent.raw
    val recordEnd = java.lang.Math.min(5 + readTlsRecordLength(buf), length)
    if recordEnd < 44 then return PackedState.Absent.raw
    var offset = 43
    offset += 1 + (buf(offset).toInt & 0xff)
    if offset + 2 > recordEnd then return PackedState.Absent.raw
    offset += 2 + readU16(buf, offset)
    if offset + 1 > recordEnd then return PackedState.Absent.raw
    offset += 1 + (buf(offset).toInt & 0xff)
    if offset + 2 > recordEnd then return PackedState.Absent.raw
    val extTotalLen = readU16(buf, offset)
    offset += 2
    val extEnd = java.lang.Math.min(offset + extTotalLen, recordEnd)
    scanTlsExtensionsForSni(buf, offset, extEnd)

  private def scanTlsExtensionsForSni(buf: Array[Byte], startOffset: Int, extEnd: Int): Long =
    var offset = startOffset
    while offset + 4 <= extEnd do
      val extType = readU16(buf, offset)
      val extLen = readU16(buf, offset + 2)
      offset += 4
      if offset + extLen > extEnd then return PackedState.Absent.raw
      if extType == 0x0000 then return parseSniExtensionBody(buf, offset, extLen)
      offset += extLen
    PackedState.Absent.raw

  private def parseSniExtensionBody(buf: Array[Byte], offset: Int, extLen: Int): Long =
    if extLen < 5 then return PackedState.Absent.raw
    var sniOffset = offset + 2
    val listEnd = java.lang.Math.min(offset + 2 + readU16(buf, offset), offset + extLen)
    while sniOffset + 3 <= listEnd do
      val nameType = buf(sniOffset).toInt & 0xff
      val nameLen = readU16(buf, sniOffset + 1)
      val hostStart = sniOffset + 3
      val hostEnd = hostStart + nameLen
      if hostEnd > listEnd then return PackedState.Absent.raw
      if nameType == 0x00 && nameLen > 0 then
        return PackedState.packTwoInts(hostStart, hostEnd).raw
      sniOffset = hostEnd
    PackedState.Absent.raw

  def findSecondLevelDomainRangePacked(buf: Array[Byte], start: Int, endExclusive: Int): Long =
    if buf == null || start < 0 || endExclusive > buf.length || endExclusive - start < 3 then
      return PackedState.Absent.raw
    val labelStarts = new Array[Int](16)
    val labelEnds = new Array[Int](16)
    var labelCount = 0
    var curStart = start
    var i = start
    while i < endExclusive do
      if buf(i) == '.'.toByte then
        if i > curStart && labelCount < 16 then
          labelStarts(labelCount) = curStart
          labelEnds(labelCount) = i
          labelCount += 1
        curStart = i + 1
      i += 1
    if endExclusive > curStart && labelCount < 16 then
      labelStarts(labelCount) = curStart
      labelEnds(labelCount) = endExclusive
      labelCount += 1
    if labelCount < 2 then return PackedState.Absent.raw
    var sldIndex = labelCount - 2
    if labelCount >= 3 then
      val secondLast = asciiLowerSlice(buf, labelStarts(labelCount - 2), labelEnds(labelCount - 2))
      val last = asciiLowerSlice(buf, labelStarts(labelCount - 1), labelEnds(labelCount - 1))
      if CompoundTlds.contains(s"$secondLast.$last") then sldIndex = labelCount - 3
    val sldStart = labelStarts(sldIndex)
    val sldEnd = labelEnds(sldIndex)
    if sldStart < sldEnd then PackedState.packTwoInts(sldStart, sldEnd).raw
    else PackedState.Absent.raw

  private def asciiLowerSlice(buf: Array[Byte], start: Int, endExclusive: Int): String =
    val len = endExclusive - start
    if len <= 0 then ""
    else
      val chars = new Array[Char](len)
      var i = 0
      while i < len do
        chars(i) = CharScan.toAsciiLower((buf(start + i).toInt & 0xff).toChar)
        i += 1
      new String(chars)

  def computeSniSplitOffset(buf: Array[Byte], length: Int): Int =
    if !isTlsClientHello(buf, length) then return -1
    val recPayloadLen = readTlsRecordLength(buf)
    val recordEnd = java.lang.Math.min(5 + recPayloadLen, length)
    if recPayloadLen < 2 || recordEnd <= 6 then return -1
    val sniPacked = findSniRangePacked(buf, length)
    if sniPacked < 0L then return java.lang.Math.min(6, recordEnd - 1)
    val hostStart = (sniPacked >>> 32).toInt
    val hostEndExclusive = (sniPacked & 0xffffffffL).toInt
    val sldPacked = findSecondLevelDomainRangePacked(buf, hostStart, hostEndExclusive)
    val splitPos =
      if sldPacked >= 0L then
        val sldStart = (sldPacked >>> 32).toInt
        val sldLen = (sldPacked & 0xffffffffL).toInt - sldStart
        if sldLen <= 1 then sldStart + 1 else sldStart + (sldLen / 2)
      else
        hostStart + java.lang.Math.max(1, (hostEndExclusive - hostStart) / 2)
    if splitPos > 5 && splitPos < recordEnd then splitPos
    else java.lang.Math.min(6, recordEnd - 1)

  private def buildTlsRecord(
      buf: Array[Byte], srcOffset: Int, payloadLen: Int, trailingOffset: Int, trailingLen: Int
  ): Array[Byte] =
    val rec = new Array[Byte](5 + payloadLen + trailingLen)
    rec(0) = buf(0)
    rec(1) = buf(1)
    rec(2) = buf(2)
    rec(3) = ((payloadLen >>> 8) & 0xff).toByte
    rec(4) = (payloadLen & 0xff).toByte
    System.arraycopy(buf, srcOffset, rec, 5, payloadLen)
    if trailingLen > 0 then System.arraycopy(buf, trailingOffset, rec, 5 + payloadLen, trailingLen)
    rec

  def splitTlsRecordAt(buf: Array[Byte], length: Int, splitOffsetInRecord: Int): Array[Array[Byte]] =
    if !isTlsHandshakeHeader(buf, length) then return null
    val origRecLen = readTlsRecordLength(buf)
    val recordEnd = 5 + origRecLen
    if origRecLen < 2 || recordEnd > length || splitOffsetInRecord <= 5 || splitOffsetInRecord >= recordEnd then
      return null
    val firstPayloadLen = splitOffsetInRecord - 5
    val secondPayloadLen = origRecLen - firstPayloadLen
    if firstPayloadLen <= 0 || secondPayloadLen <= 0 then return null
    val trailingLen = java.lang.Math.max(0, length - recordEnd)
    val out = new Array[Array[Byte]](2)
    out(0) = buildTlsRecord(buf, 5, firstPayloadLen, 0, 0)
    out(1) = buildTlsRecord(buf, splitOffsetInRecord, secondPayloadLen, recordEnd, trailingLen)
    out

  /* ==================== MetaDpiBypassManager Pure Helpers ================ */

  private def extractFirstLine(raw: String): String =
    if raw == null || raw.isEmpty then ""
    else
      var end = 0
      val len = raw.length
      while end < len && raw.charAt(end) != '\r' && raw.charAt(end) != '\n' do end += 1
      CharScan.trim(raw.substring(0, end))

  private def parseStrictPort(s: String): Int =
    if s == null then -1
    else
      val parsed = CharScan.parseUnsignedIntRange(s, 0, s.length, 1, 5)
      if parsed >= 1 && parsed <= 65535 then parsed else -1

  def parseConnectTarget(rawHeader: String): ConnectTarget =
    val firstLine = extractFirstLine(rawHeader)
    if firstLine.length < 15 || !CharScan.regionEqualsIgnoreCase(firstLine, 0, "connect ") then
      return null
    val tokens = new Array[String](4)
    var tokCount = 0
    var pos = 0
    val len = firstLine.length
    while pos < len && tokCount < 4 do
      while pos < len && firstLine.charAt(pos) == ' ' do pos += 1
      if pos < len then
        val start = pos
        while pos < len && firstLine.charAt(pos) != ' ' do pos += 1
        tokens(tokCount) = firstLine.substring(start, pos)
        tokCount += 1
    if tokCount != 3 || !CharScan.regionEqualsIgnoreCase(tokens(2), 0, "http/1.") then return null
    val authority = CharScan.trim(tokens(1))
    if authority.isEmpty then return null
    if authority.charAt(0) == '[' then
      val closeIdx = authority.indexOf(']')
      if closeIdx <= 1 then return null
      val host = authority.substring(1, closeIdx)
      if !hasOnlyValidHostChars(host, allowColon = true) then return null
      val portPart = authority.substring(closeIdx + 1)
      val port =
        if portPart.isEmpty then 443
        else if portPart.charAt(0) == ':' then parseStrictPort(portPart.substring(1))
        else -1
      if port >= 1 && port <= 65535 then new ConnectTarget(host, port) else null
    else
      val firstColon = authority.indexOf(':')
      val lastColon = authority.lastIndexOf(':')
      if firstColon != lastColon || firstColon == 0 then return null
      val host = if firstColon < 0 then authority else authority.substring(0, firstColon)
      val port = if firstColon < 0 then 443 else parseStrictPort(authority.substring(firstColon + 1))
      if host.isEmpty || port < 1 || port > 65535 || !hasOnlyValidHostChars(host, allowColon = false) then null
      else new ConnectTarget(host, port)

  def findHttpHeaderTerminatorEnd(bytes: Array[Byte], length: Int): Int =
    if bytes == null then return -1
    val effectiveLen = java.lang.Math.min(length, bytes.length)
    if effectiveLen < 4 then return -1
    val limit = effectiveLen - 4
    var i = 0
    while i <= limit do
      if bytes(i) == '\r'.toByte && bytes(i + 1) == '\n'.toByte &&
        bytes(i + 2) == '\r'.toByte && bytes(i + 3) == '\n'.toByte
      then return i + 4
      i += 1
    -1

  def parseHttpConnectStatusCode(headerText: String): Int =
    val firstLine = extractFirstLine(headerText)
    if firstLine.isEmpty then return 0
    var pos = 0
    val len = firstLine.length
    while pos < len && firstLine.charAt(pos) == ' ' do pos += 1
    while pos < len && firstLine.charAt(pos) != ' ' do pos += 1
    while pos < len && firstLine.charAt(pos) == ' ' do pos += 1
    val start = pos
    while pos < len && firstLine.charAt(pos) != ' ' do pos += 1
    if pos <= start || pos - start > 5 then 0
    else
      val parsed = CharScan.parsePositiveAsciiInt(firstLine, start, pos, 1, 5)
      if parsed > 0 then parsed else 0

  def isSuccessfulHttpConnectStatus(statusCode: Int): Boolean =
    statusCode >= 200 && statusCode <= 299

  def formatUpstreamHttpConnectAuthority(targetHost: String, targetPort: Int): String =
    val host = CharScan.nonNull(targetHost)
    if host.indexOf(':') >= 0 then s"[$host]:$targetPort" else s"$host:$targetPort"

  def shouldSelectLocalProxyForOkHttp(
      host: String, customProxyActive: Boolean, bypassActive: Boolean,
      effectiveMode: BypassStrategy, configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    if CharScan.isBlank(host) then false
    else
      val plan = resolveBypassPlan(
        bypassActive, false, if customProxyActive then ProxyKind.Http else ProxyKind.None,
        customProxyActive, effectiveMode, effectiveMode
      )
      shouldOkHttpUseGateway(plan) && shouldRouteOkHttpThroughProxy(host, configuredMirror, originalHost)

  def isAllowedConnectTunnelRequest(
      targetHost: String, targetPort: Int,
      configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    (targetPort == 443 || targetPort == 80) &&
      isAllowedProxyTargetHost(targetHost, configuredMirror, originalHost)

  def shouldApplyTunnelDpiDesync(
      drainingDirect: Boolean, activeMode: BypassStrategy,
      targetHost: String, configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    !drainingDirect && activeMode != BypassStrategy.DohOnly &&
      shouldApplyDpiDesync(targetHost, configuredMirror, originalHost)

  def isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs: Long, nowElapsedMs: Long): Boolean =
    cooldownUntilMs <= nowElapsedMs

  def shouldNotifyAutoSwitchedStrategy(
      probeSucceeded: Boolean, hasSelectedMode: Boolean,
      selectedModeOrd: Int, previousEffectiveModeOrd: Int
  ): Boolean =
    probeSucceeded && hasSelectedMode && selectedModeOrd != previousEffectiveModeOrd

  def formatProbeSummary(
      hasWinner: Boolean, modeOrd: Int, cdnPassed: Boolean,
      latencyMs: Long, warmBurstMs: Long, targetCellular: Boolean, baseHost: String
  ): String =
    val profileLabel = if targetCellular then "Cellular" else "Wi-Fi"
    if hasWinner then
      val mode = BypassStrategy.fromOrd(modeOrd)
      if cdnPassed then s"$profileLabel: ${mode.displayLabel} \u00B7 API+CDN OK ($warmBurstMs ms warm)"
      else s"$profileLabel: ${mode.displayLabel} \u00B7 API OK ($latencyMs ms)"
    else
      s"No bypass strategy reached ${CharScan.nonNull(baseHost)} ($profileLabel). Try another DoH provider."

  def isValidNhentaiProbeBody(body: String): Boolean =
    if body == null || body.isEmpty then false
    else
      val i = CharScan.skipWhitespace(body, 0, body.length)
      i < body.length && body.charAt(i) == '{' &&
        (body.indexOf("image_servers", i) >= 0 || body.indexOf("\"result\"", i) >= 0)

  def shouldStopProbeEarly(succeeded: Boolean, cdnPassed: Boolean, warmBurstMs: Long): Boolean =
    succeeded && cdnPassed && warmBurstMs >= 1L && warmBurstMs <= FastPassBurstThresholdMs

  def selectBestProbeStepIndex(
      succeeded: IArray[Boolean], cdnPassed: IArray[Boolean],
      latencyMs: IArray[Long], warmBurstMs: IArray[Long]
  ): Int =
    val n = succeeded.length
    var bestFullIdx = -1
    var bestApiOnlyIdx = -1
    var i = 0
    while i < n do
      if succeeded(i) then
        if cdnPassed(i) then
          if bestFullIdx < 0 || warmBurstMs(i) < warmBurstMs(bestFullIdx) then bestFullIdx = i
        else if bestApiOnlyIdx < 0 || latencyMs(i) < latencyMs(bestApiOnlyIdx) then bestApiOnlyIdx = i
      i += 1
    if bestFullIdx >= 0 then bestFullIdx else bestApiOnlyIdx

  def isQualifyingTransportErrorMessage(message: String): Boolean =
    if message == null || message.isEmpty then false
    else
      CharScan.containsIgnoreCaseAscii(message, "connect: 502") ||
        CharScan.containsIgnoreCaseAscii(message, "connection reset") ||
        CharScan.containsIgnoreCaseAscii(message, "broken pipe") ||
        CharScan.containsIgnoreCaseAscii(message, "off-site redirect detected")

  def isQualifyingRuntimeBlockErrorMessage(message: String): Boolean =
    if message == null || message.isEmpty then false
    else
      isQualifyingTransportErrorMessage(message) ||
        CharScan.containsIgnoreCaseAscii(message, "unable to resolve host") ||
        CharScan.containsIgnoreCaseAscii(message, "failed to connect")

  def isValidCdnProbeResponse(
      finalHost: String, statusCode: Int,
      configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    isSiteHost(finalHost, configuredMirror, originalHost) &&
      statusCode >= 200 && statusCode <= 499 && (statusCode < 300 || statusCode > 399)

  def isValidGeneralInternetProbeResponse(
      statusCode: Int, expectedCode: Int, requiredBodyToken: String, bodyText: String
  ): Boolean =
    if statusCode != expectedCode then false
    else if requiredBodyToken == null then true
    else bodyText != null && bodyText.contains(requiredBodyToken)

  def isOffSiteRedirectHijack(
      requestHost: String, finalHost: String,
      configuredMirror: String, originalHost: String = OriginalHost
  ): Boolean =
    isSiteHost(requestHost, configuredMirror, originalHost) &&
      !isSiteHost(finalHost, configuredMirror, originalHost)

  def orderUpstreamCandidateIndices(
      hostAddresses: IArray[String], cooldownUntilMs: IArray[Long], nowMs: Long
  ): Array[Int] =
    val count = java.lang.Math.min(hostAddresses.length, cooldownUntilMs.length)
    val healthy = new Array[Int](count)
    val cooled = new Array[Int](count)
    var hCount = 0
    var cCount = 0
    var i = 0
    while i < count do
      val hostStr = hostAddresses(i)
      if hostStr != null && !hostStr.isEmpty && !isLoopbackOrForbiddenTarget(hostStr) then
        if cooldownUntilMs(i) > nowMs then
          cooled(cCount) = i
          cCount += 1
        else
          healthy(hCount) = i
          hCount += 1
      i += 1
    val out = new Array[Int](hCount + cCount)
    System.arraycopy(healthy, 0, out, 0, hCount)
    System.arraycopy(cooled, 0, out, hCount, cCount)
    out

  def buildRoutingKey(
      prefEnabled: Boolean, vpnActive: Boolean, effectiveMode: BypassStrategy, port: Int,
      isCellular: Boolean, customProxyActive: Boolean, customProxyRedactedSummary: String,
      usernameHash: Int, passwordHash: Int
  ): String =
    val summary = CharScan.nonNull(customProxyRedactedSummary)
    s"$prefEnabled|$vpnActive|${effectiveMode.ordinal}|$port|$isCellular|$customProxyActive|$summary|$usernameHash|$passwordHash"
