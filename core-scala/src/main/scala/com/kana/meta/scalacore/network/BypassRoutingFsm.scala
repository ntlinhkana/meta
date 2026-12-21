package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.{CharScan, DomainTypes}
import DomainTypes.PackedState
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.{Base64, Locale}
import scala.annotation.switch

/*
 * Closed ADT matching IspBypassMode (ord == IspBypassMode.storageKey).
 * 0=Auto, 1=TlsRecordSplit, 2=TcpSniSplit, 3=OobDesync, 4=DohOnly,
 * 5=TlsMultiFragment.
 */
enum BypassStrategy(
    val ord: Int,
    val displayLabel: String,
    val shortLabel: String
) derives CanEqual:
  case Auto extends BypassStrategy(0, "Auto", "Auto")
  case TlsRecordSplit extends BypassStrategy(1, "TLS Record Split", "TLS Record")
  case TcpSniSplit extends BypassStrategy(2, "TCP SNI Split", "TCP Split")
  case OobDesync extends BypassStrategy(3, "OOB Desync", "OOB")
  case DohOnly extends BypassStrategy(4, "DoH Only", "DoH Only")
  case TlsMultiFragment extends BypassStrategy(5, "TLS Multi-Fragment", "Multi-Frag")

object BypassStrategy:
  val AutoStrategyOrder: IArray[BypassStrategy] = IArray(
    BypassStrategy.DohOnly,
    BypassStrategy.TlsRecordSplit,
    BypassStrategy.TcpSniSplit,
    BypassStrategy.TlsMultiFragment,
    BypassStrategy.OobDesync
  )

  val AutoStrategyOrderOrds: Array[Int] = Array(4, 1, 2, 5, 3)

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
 * Closed ADT matching CustomProxyType (ord == CustomProxyType.storageKey).
 * 0=None, 1=Http, 2=Socks5.
 */
enum ProxyKind(val ord: Int, val displayLabel: String) derives CanEqual:
  case None extends ProxyKind(0, "Off")
  case Http extends ProxyKind(1, "HTTP")
  case Socks5 extends ProxyKind(2, "SOCKS5")

object ProxyKind:
  def fromOrd(ord: Int): ProxyKind =
    (ord: @switch) match
      case 0 => ProxyKind.None
      case 1 => ProxyKind.Http
      case 2 => ProxyKind.Socks5
      case _ => ProxyKind.None

/*
 * Closed ADT matching DohProvider (ord == DohProvider.storageKey).
 */
enum DohProviderKind(val ord: Int) derives CanEqual:
  case Cloudflare extends DohProviderKind(0)
  case Google extends DohProviderKind(1)
  case Quad9 extends DohProviderKind(2)
  case AdGuard extends DohProviderKind(3)
  case AliDns extends DohProviderKind(4)
  case DnsPod extends DohProviderKind(5)

object DohProviderKind:
  def fromOrd(ord: Int): DohProviderKind =
    (ord: @switch) match
      case 0 => DohProviderKind.Cloudflare
      case 1 => DohProviderKind.Google
      case 2 => DohProviderKind.Quad9
      case 3 => DohProviderKind.AdGuard
      case 4 => DohProviderKind.AliDns
      case 5 => DohProviderKind.DnsPod
      case _ => DohProviderKind.Cloudflare

  def fromEndpointUrl(url: String): Option[DohProviderKind] =
    if url == null then Option.empty
    else
      val trimmed = BypassRoutingFsm.trimKotlin(url)
      if trimmed.isEmpty then Option.empty
      else
        val lower = trimmed.toLowerCase(Locale.ROOT)
        if lower.contains("1.1.1.1") || lower.contains("1.0.0.1") then
          Some(DohProviderKind.Cloudflare)
        else if lower.contains("94.140.14.140") || lower.contains("94.140.14.141") then
          Some(DohProviderKind.AdGuard)
        else if lower.contains("9.9.9.9") || lower.contains("149.112.112.112") then
          Some(DohProviderKind.Quad9)
        else if lower.contains("8.8.8.8") || lower.contains("8.8.4.4") then
          Some(DohProviderKind.Google)
        else if lower.contains("223.5.5.5") || lower.contains("223.6.6.6") then
          Some(DohProviderKind.AliDns)
        else if lower.contains("1.12.12.12") || lower.contains("120.53.53.53") then
          Some(DohProviderKind.DnsPod)
        else Option.empty

/*
 * Closed ADT for resolved gateway/desync routing plans.
 */
enum BypassPlan(val ord: Int) derives CanEqual:
  case Direct extends BypassPlan(0)
  case VpnPassthrough extends BypassPlan(1)
  case UpstreamProxy(kind: ProxyKind) extends BypassPlan(2)
  case Desync(strategy: BypassStrategy) extends BypassPlan(3)

/*
 * Closed ADT for circuit-breaker input events.
 */
enum CircuitEvent derives CanEqual:
  case TransportSuccess
  case TransportFailure(isProtectedHost: Boolean, isTimeoutOrReset: Boolean, nowMs: Long)
  case VpnChanged(active: Boolean)
  case Reset

/*
 * Closed ADT for circuit-breaker state-transition decisions.
 */
enum CircuitDecision(val ord: Int) derives CanEqual:
  case Stay extends CircuitDecision(0)
  case SwitchStrategy(nextStrategyOrd: Int) extends CircuitDecision(1)
  case TripAndFallback extends CircuitDecision(2)
  case CooldownActive extends CircuitDecision(3)

final case class CircuitTransitionResult(
    failureCount: Int,
    waveStartMs: Long,
    cooldownUntilMs: Long,
    decision: CircuitDecision
)

final case class ConnectTarget(host: String, port: Int)

final case class DpiCircuitSuccessResult(
    shouldResetFailures: Boolean,
    nextConsecutiveFailures: Int
)

final case class DpiCircuitFailureResult(
    actionOrd: Int,
    nextConsecutiveFailures: Int,
    nextLastFailureWaveElapsedMs: Long,
    nextLastSelfHealElapsedMs: Long
)

final case class ProbeWinnerSelection(
    succeeded: Boolean,
    winnerIndex: Int,
    winningLatencyMs: Long,
    summary: String
)

/*
 * Pure zero-regex ISP bypass routing FSM, RFC 4291 / IPv4 / IPv6 / NAT64 / SSRF
 * guard, custom proxy validator, TLS ClientHello SNI splitter, HTTP CONNECT /
 * SOCKS5 request codec, and circuit-breaker state machine with 100% parity to
 * IspBypassPolicy.kt, HostSecurityPolicy.kt, MetaDohDns.kt, and MetaDpiBypassManager.kt.
 */
object BypassRoutingFsm:

  val OriginalHost: String = "nhentai.net"
  val MinDnsTtlSeconds: Long = 60L
  val MaxDnsTtlSeconds: Long = 3600L
  val MaxClientHelloBufferBytes: Int = 16_640
  val OobDummyByte: Int = 0x61
  val FailureBurstCoalesceMs: Long = 250L
  val SelfHealFailureThreshold: Int = 3
  val SelfHealCooldownMs: Long = 60_000L
  val FastPassBurstThresholdMs: Long = 800L

  val DohBootstrapHosts: Set[String] = Set(
    "1.1.1.1",
    "1.0.0.1",
    "8.8.8.8",
    "8.8.4.4",
    "9.9.9.9",
    "149.112.112.112",
    "94.140.14.140",
    "94.140.14.141",
    "223.5.5.5",
    "223.6.6.6",
    "1.12.12.12",
    "120.53.53.53",
    "cloudflare-dns.com",
    "one.one.one.one",
    "dns.google",
    "dns.quad9.net",
    "dns.adguard-dns.com",
    "dns.adguard.com",
    "dns.alidns.com",
    "doh.pub"
  )

  private val CompoundTlds: Set[String] = Set(
    "co.uk",
    "or.id",
    "com.tr",
    "com.br",
    "ne.jp",
    "co.jp",
    "com.cn"
  )

  private val Socks5GreetingWithAuth: Array[Byte] = Array(0x05.toByte, 0x02.toByte, 0x00.toByte, 0x02.toByte)
  private val Socks5GreetingNoAuth: Array[Byte] = Array(0x05.toByte, 0x01.toByte, 0x00.toByte)

  private[network] inline def isKotlinWhitespace(c: Char): Boolean =
    Character.isWhitespace(c) || Character.isSpaceChar(c)

  private[network] def trimKotlin(s: String): String =
    if s == null || s.isEmpty then ""
    else
      var start = 0
      var end = s.length
      while start < end && isKotlinWhitespace(s.charAt(start)) do start += 1
      while end > start && isKotlinWhitespace(s.charAt(end - 1)) do end -= 1
      if start == 0 && end == s.length then s
      else if start >= end then ""
      else s.substring(start, end)

  private[network] def isBlankKotlin(s: String): Boolean =
    if s == null || s.isEmpty then true
    else
      var i = 0
      val len = s.length
      var blank = true
      while i < len && blank do
        if !isKotlinWhitespace(s.charAt(i)) then blank = false
        i += 1
      blank

  private[network] def equalsIgnoreCaseAscii(a: String, b: String): Boolean =
    if a == null || b == null then false
    else if a.length != b.length then false
    else
      var i = 0
      val len = a.length
      var eq = true
      while i < len && eq do
        if CharScan.toAsciiLower(a.charAt(i)) != CharScan.toAsciiLower(b.charAt(i)) then eq = false
        i += 1
      eq

  /* ==================== Effective Mode & Routing Plan ==================== */

  def resolveEffectiveMode(
      configuredMode: BypassStrategy,
      autoResolvedMode: BypassStrategy
  ): BypassStrategy =
    configuredMode match
      case BypassStrategy.Auto =>
        autoResolvedMode match
          case BypassStrategy.Auto             => BypassStrategy.TlsRecordSplit
          case BypassStrategy.TlsRecordSplit   => BypassStrategy.TlsRecordSplit
          case BypassStrategy.TcpSniSplit      => BypassStrategy.TcpSniSplit
          case BypassStrategy.OobDesync        => BypassStrategy.OobDesync
          case BypassStrategy.DohOnly          => BypassStrategy.DohOnly
          case BypassStrategy.TlsMultiFragment => BypassStrategy.TlsMultiFragment
      case BypassStrategy.TlsRecordSplit   => BypassStrategy.TlsRecordSplit
      case BypassStrategy.TcpSniSplit      => BypassStrategy.TcpSniSplit
      case BypassStrategy.OobDesync        => BypassStrategy.OobDesync
      case BypassStrategy.DohOnly          => BypassStrategy.DohOnly
      case BypassStrategy.TlsMultiFragment => BypassStrategy.TlsMultiFragment

  def resolveBypassPlan(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKind: ProxyKind,
      proxyValid: Boolean,
      configuredStrategy: BypassStrategy,
      autoResolvedStrategy: BypassStrategy
  ): BypassPlan =
    (enabled, vpnActive, proxyKind, proxyValid) match
      case (false | true, false | true, ProxyKind.Http, true) =>
        BypassPlan.UpstreamProxy(ProxyKind.Http)
      case (false | true, false | true, ProxyKind.Socks5, true) =>
        BypassPlan.UpstreamProxy(ProxyKind.Socks5)
      case (false, false | true, ProxyKind.None, false | true) =>
        BypassPlan.Direct
      case (false, false | true, ProxyKind.Http | ProxyKind.Socks5, false) =>
        BypassPlan.Direct
      case (true, true, ProxyKind.None, false | true) =>
        BypassPlan.VpnPassthrough
      case (true, true, ProxyKind.Http | ProxyKind.Socks5, false) =>
        BypassPlan.VpnPassthrough
      case (true, false, ProxyKind.None, false | true) =>
        BypassPlan.Desync(resolveEffectiveMode(configuredStrategy, autoResolvedStrategy))
      case (true, false, ProxyKind.Http | ProxyKind.Socks5, false) =>
        BypassPlan.Desync(resolveEffectiveMode(configuredStrategy, autoResolvedStrategy))

  def needsLocalGateway(plan: BypassPlan): Boolean =
    plan match
      case BypassPlan.Direct           => false
      case BypassPlan.VpnPassthrough   => false
      case BypassPlan.UpstreamProxy(_) => true
      case BypassPlan.Desync(_)        => true

  def shouldOkHttpUseGateway(plan: BypassPlan): Boolean =
    plan match
      case BypassPlan.Direct           => false
      case BypassPlan.VpnPassthrough   => false
      case BypassPlan.UpstreamProxy(_) => true
      case BypassPlan.Desync(strategy) =>
        strategy match
          case BypassStrategy.DohOnly => false
          case BypassStrategy.Auto |
              BypassStrategy.TlsRecordSplit |
              BypassStrategy.TcpSniSplit |
              BypassStrategy.OobDesync |
              BypassStrategy.TlsMultiFragment =>
            true

  /* ==================== Circuit-Breaker State Machine ==================== */

  def evaluateCircuitBreakerTransition(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKind: ProxyKind,
      configuredStrategy: BypassStrategy,
      effectiveStrategy: BypassStrategy,
      event: CircuitEvent,
      failureCount: Int,
      waveStartMs: Long,
      cooldownUntilMs: Long,
      isOnline: Boolean,
      isBenchmarkOrHealInFlight: Boolean
  ): CircuitTransitionResult =
    evaluateCircuitBreakerTransition(
      enabled = enabled,
      vpnActive = vpnActive,
      proxyKind = proxyKind,
      configuredStrategy = configuredStrategy,
      effectiveStrategy = effectiveStrategy,
      event = event,
      failureCount = failureCount,
      waveStartMs = waveStartMs,
      cooldownUntilMs = cooldownUntilMs,
      isOnline = isOnline,
      isBenchmarkOrHealInFlight = isBenchmarkOrHealInFlight,
      failureBurstCoalesceMs = FailureBurstCoalesceMs,
      selfHealFailureThreshold = SelfHealFailureThreshold,
      selfHealCooldownMs = SelfHealCooldownMs
    )

  def evaluateCircuitBreakerTransition(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKind: ProxyKind,
      configuredStrategy: BypassStrategy,
      effectiveStrategy: BypassStrategy,
      event: CircuitEvent,
      failureCount: Int,
      waveStartMs: Long,
      cooldownUntilMs: Long,
      isOnline: Boolean,
      isBenchmarkOrHealInFlight: Boolean,
      failureBurstCoalesceMs: Long,
      selfHealFailureThreshold: Int,
      selfHealCooldownMs: Long
  ): CircuitTransitionResult =
    (enabled, vpnActive, proxyKind, configuredStrategy, event) match
      case (
            false | true,
            false | true,
            ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5,
            BypassStrategy.Auto | BypassStrategy.TlsRecordSplit | BypassStrategy.TcpSniSplit |
            BypassStrategy.OobDesync | BypassStrategy.DohOnly | BypassStrategy.TlsMultiFragment,
            CircuitEvent.Reset
          ) =>
        CircuitTransitionResult(0, 0L, 0L, CircuitDecision.Stay)

      case (
            false | true,
            false | true,
            ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5,
            BypassStrategy.Auto | BypassStrategy.TlsRecordSplit | BypassStrategy.TcpSniSplit |
            BypassStrategy.OobDesync | BypassStrategy.DohOnly | BypassStrategy.TlsMultiFragment,
            CircuitEvent.VpnChanged(_)
          ) =>
        CircuitTransitionResult(0, 0L, cooldownUntilMs, CircuitDecision.Stay)

      case (
            false | true,
            false | true,
            ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5,
            BypassStrategy.Auto | BypassStrategy.TlsRecordSplit | BypassStrategy.TcpSniSplit |
            BypassStrategy.OobDesync | BypassStrategy.DohOnly | BypassStrategy.TlsMultiFragment,
            CircuitEvent.TransportSuccess
          ) =>
        CircuitTransitionResult(0, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)

      case (
            false,
            false | true,
            ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5,
            BypassStrategy.Auto | BypassStrategy.TlsRecordSplit | BypassStrategy.TcpSniSplit |
            BypassStrategy.OobDesync | BypassStrategy.DohOnly | BypassStrategy.TlsMultiFragment,
            CircuitEvent.TransportFailure(_, _, _)
          ) =>
        CircuitTransitionResult(failureCount, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)

      case (
            true,
            true,
            ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5,
            BypassStrategy.Auto | BypassStrategy.TlsRecordSplit | BypassStrategy.TcpSniSplit |
            BypassStrategy.OobDesync | BypassStrategy.DohOnly | BypassStrategy.TlsMultiFragment,
            CircuitEvent.TransportFailure(_, _, _)
          ) =>
        CircuitTransitionResult(failureCount, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)

      case (
            true,
            false,
            ProxyKind.Http | ProxyKind.Socks5,
            BypassStrategy.Auto | BypassStrategy.TlsRecordSplit | BypassStrategy.TcpSniSplit |
            BypassStrategy.OobDesync | BypassStrategy.DohOnly | BypassStrategy.TlsMultiFragment,
            CircuitEvent.TransportFailure(_, _, _)
          ) =>
        CircuitTransitionResult(failureCount, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)

      case (
            true,
            false,
            ProxyKind.None,
            strategy @ (
              BypassStrategy.Auto | BypassStrategy.TlsRecordSplit | BypassStrategy.TcpSniSplit |
              BypassStrategy.OobDesync | BypassStrategy.DohOnly | BypassStrategy.TlsMultiFragment
            ),
            CircuitEvent.TransportFailure(isProtectedHost, isTimeoutOrReset, nowMs)
          ) =>
        if !isOnline || isBenchmarkOrHealInFlight || !isProtectedHost || !isTimeoutOrReset then
          CircuitTransitionResult(failureCount, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)
        else if waveStartMs > 0L && (nowMs - waveStartMs) < failureBurstCoalesceMs then
          CircuitTransitionResult(failureCount, waveStartMs, cooldownUntilMs, CircuitDecision.Stay)
        else
          val nextCount = failureCount + 1
          if nextCount < selfHealFailureThreshold then
            CircuitTransitionResult(nextCount, nowMs, cooldownUntilMs, CircuitDecision.Stay)
          else if cooldownUntilMs > 0L && nowMs < cooldownUntilMs then
            CircuitTransitionResult(nextCount, nowMs, cooldownUntilMs, CircuitDecision.CooldownActive)
          else
            val nextCooldownUntil = nowMs + selfHealCooldownMs
            strategy match
              case BypassStrategy.Auto =>
                val nextStrat = BypassStrategy.nextInAutoOrder(effectiveStrategy)
                CircuitTransitionResult(
                  0,
                  nowMs,
                  nextCooldownUntil,
                  CircuitDecision.SwitchStrategy(nextStrat.ord)
                )
              case BypassStrategy.TlsRecordSplit |
                  BypassStrategy.TcpSniSplit |
                  BypassStrategy.OobDesync |
                  BypassStrategy.DohOnly |
                  BypassStrategy.TlsMultiFragment =>
                CircuitTransitionResult(
                  0,
                  nowMs,
                  nextCooldownUntil,
                  CircuitDecision.TripAndFallback
                )

  def isRuntimeAutoEnableEligible(
      enabled: Boolean,
      vpnActive: Boolean,
      proxyKind: ProxyKind,
      isOnline: Boolean,
      isProtectedHost: Boolean,
      isQualifyingFailure: Boolean
  ): Boolean =
    (enabled, vpnActive, proxyKind) match
      case (false, false, ProxyKind.None) =>
        isOnline && isProtectedHost && isQualifyingFailure
      case (false, false, ProxyKind.Http | ProxyKind.Socks5) => false
      case (false, true, ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5) => false
      case (true, false | true, ProxyKind.None | ProxyKind.Http | ProxyKind.Socks5) => false

  /* ==================== Host Security & SSRF / IP Guards ================= */

  def clampDnsTtlSeconds(rawTtlSeconds: Long): Long =
    if rawTtlSeconds < MinDnsTtlSeconds then MinDnsTtlSeconds
    else if rawTtlSeconds > MaxDnsTtlSeconds then MaxDnsTtlSeconds
    else rawTtlSeconds

  def normalizeHost(raw: String): String =
    if raw == null then ""
    else
      var trimmed = trimKotlin(raw)
      if trimmed.isEmpty then ""
      else
        if trimmed.charAt(0) == '[' then
          trimmed = trimmed.substring(1)
        if trimmed.nonEmpty && trimmed.charAt(trimmed.length - 1) == ']' then
          trimmed = trimmed.substring(0, trimmed.length - 1)
        var end = trimmed.length
        while end > 0 && trimmed.charAt(end - 1) == '.' do end -= 1
        if end <= 0 then ""
        else trimmed.substring(0, end).toLowerCase(Locale.ROOT)

  def belongsToSite(host: String, site: String): Boolean =
    if host == null || site == null then false
    else
      val nh = trimKotlin(host).toLowerCase(Locale.ROOT)
      val ns = trimKotlin(site).toLowerCase(Locale.ROOT)
      if nh.isEmpty || ns.isEmpty then false
      else
        nh == ns || (
          nh.length >= ns.length + 1 &&
            nh.charAt(nh.length - ns.length - 1) == '.' &&
            nh.endsWith(ns)
        )

  def isSiteHost(
      host: String,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    if isBlankKotlin(host) then false
    else belongsToSite(host, configuredMirror) || belongsToSite(host, originalHost)

  def isAllowedChallengeNavigationUrl(
      rawUrl: String,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    if isBlankKotlin(rawUrl) then false
    else
      try
        val uri = new URI(trimKotlin(rawUrl))
        val rawScheme = uri.getScheme
        val rawHost = uri.getHost
        if rawScheme == null || rawHost == null then false
        else
          val scheme = rawScheme.toLowerCase(Locale.ROOT)
          if scheme != "https" && scheme != "http" then false
          else
            val host = rawHost.toLowerCase(Locale.ROOT)
            isSiteHost(host, configuredMirror, originalHost) ||
              belongsToSite(host, "cloudflare.com") ||
              belongsToSite(host, "hcaptcha.com") ||
              belongsToSite(host, "recaptcha.net") ||
              belongsToSite(host, "google.com") ||
              belongsToSite(host, "gstatic.com")
      catch
        case _: Exception => false

  def parseStrictIpv4Bytes(text: String): Array[Byte] =
    if text == null then null
    else parseStrictIpv4BytesRange(text, 0, text.length)

  private def parseStrictIpv4BytesRange(text: String, start: Int, end: Int): Array[Byte] =
    val len = end - start
    if len < 7 || len > 15 then null
    else
      val out = new Array[Byte](4)
      var partIdx = 0
      var pos = start
      var ok = true
      while partIdx < 4 && ok do
        val dot = if partIdx < 3 then text.indexOf('.', pos) else end
        val segEnd = if partIdx < 3 then dot else end
        if segEnd < 0 || segEnd > end then ok = false
        else
          val segLen = segEnd - pos
          if segLen < 1 || segLen > 3 then ok = false
          else if segLen > 1 && text.charAt(pos) == '0' then ok = false
          else
            var num = 0
            var k = pos
            while k < segEnd && ok do
              val ch = text.charAt(k)
              if !CharScan.isAsciiDigit(ch) then ok = false
              else num = num * 10 + (ch - '0')
              k += 1
            if ok && num <= 255 then
              out(partIdx) = num.toByte
              pos = segEnd + 1
            else ok = false
        partIdx += 1
      if ok && partIdx == 4 then out else null

  def isForbiddenIpv4Bytes(b: Array[Byte]): Boolean =
    if b == null || b.length != 4 then true
    else
      val b0 = b(0).toInt & 0xff
      val b1 = b(1).toInt & 0xff
      if b0 == 0 || b0 == 10 || b0 == 127 then true
      else if b0 == 100 && b1 >= 64 && b1 <= 127 then true
      else if b0 == 169 && b1 == 254 then true
      else if b0 == 172 && b1 >= 16 && b1 <= 31 then true
      else if b0 == 192 && b1 == 168 then true
      else b0 >= 224

  /*
   * Pure RFC 4291 IPv6 literal parser -> 16 raw bytes (or null if invalid).
   * Zero DNS lookup, zero Regex, supports :: compression and trailing IPv4.
   */
  def parseStrictIpv6Bytes(text: String): Array[Byte] =
    if text == null then null
    else
      val len = text.length
      if len < 2 || len > 45 then null
      else if text.indexOf(":::") >= 0 then null
      else if text.charAt(0) == ':' && !text.startsWith("::") then null
      else if text.charAt(len - 1) == ':' && !text.endsWith("::") then null
      else
        val doubleColonIdx = text.indexOf("::")
        if doubleColonIdx >= 0 then
          if text.indexOf("::", doubleColonIdx + 2) >= 0 then null
          else
            val leftBuf = new Array[Int](8)
            val rightBuf = new Array[Int](8)
            val leftCount =
              if doubleColonIdx == 0 then 0
              else parseIpv6SideGroups(text, 0, doubleColonIdx, allowTrailingIpv4 = false, leftBuf)
            if leftCount < 0 then null
            else
              val rightStart = doubleColonIdx + 2
              val rightCount =
                if rightStart >= len then 0
                else parseIpv6SideGroups(text, rightStart, len, allowTrailingIpv4 = true, rightBuf)
              if rightCount < 0 || leftCount + rightCount > 7 then null
              else
                val out = new Array[Byte](16)
                var i = 0
                while i < leftCount do
                  val g = leftBuf(i)
                  out(i * 2) = ((g >>> 8) & 0xff).toByte
                  out(i * 2 + 1) = (g & 0xff).toByte
                  i += 1
                val rightBase = 8 - rightCount
                var j = 0
                while j < rightCount do
                  val g = rightBuf(j)
                  val idx = (rightBase + j) * 2
                  out(idx) = ((g >>> 8) & 0xff).toByte
                  out(idx + 1) = (g & 0xff).toByte
                  j += 1
                out
        else
          val groups = new Array[Int](8)
          val count = parseIpv6SideGroups(text, 0, len, allowTrailingIpv4 = true, groups)
          if count != 8 then null
          else
            val out = new Array[Byte](16)
            var i = 0
            while i < 8 do
              val g = groups(i)
              out(i * 2) = ((g >>> 8) & 0xff).toByte
              out(i * 2 + 1) = (g & 0xff).toByte
              i += 1
            out

  private def parseIpv6SideGroups(
      text: String,
      start: Int,
      end: Int,
      allowTrailingIpv4: Boolean,
      dst: Array[Int]
  ): Int =
    var pos = start
    var groupCount = 0
    var ok = true
    while pos < end && ok do
      val nextColon = text.indexOf(':', pos)
      val segEnd = if nextColon < 0 || nextColon >= end then end else nextColon
      val isLast = segEnd == end
      val segLen = segEnd - pos
      if segLen <= 0 then ok = false
      else
        var hasDot = false
        var dIdx = pos
        while dIdx < segEnd && !hasDot do
          if text.charAt(dIdx) == '.' then hasDot = true
          dIdx += 1
        if hasDot then
          if !allowTrailingIpv4 || !isLast || groupCount + 2 > 8 then ok = false
          else
            val v4 = parseStrictIpv4BytesRange(text, pos, segEnd)
            if v4 == null then ok = false
            else
              dst(groupCount) = ((v4(0).toInt & 0xff) << 8) | (v4(1).toInt & 0xff)
              dst(groupCount + 1) = ((v4(2).toInt & 0xff) << 8) | (v4(3).toInt & 0xff)
              groupCount += 2
        else if segLen > 4 || groupCount >= 8 then ok = false
        else
          var value = 0
          var k = pos
          while k < segEnd && ok do
            val h = CharScan.asciiHexValue(text.charAt(k))
            if h < 0 then ok = false
            else value = (value << 4) | h
            k += 1
          if ok then
            dst(groupCount) = value
            groupCount += 1
      pos = if isLast then end else segEnd + 1
    if ok then groupCount else -1

  def isStrictIpv6Literal(text: String): Boolean =
    parseStrictIpv6Bytes(text) != null

  def isRfc6052Nat64Bytes(b: Array[Byte]): Boolean =
    if b == null || b.length != 16 then false
    else
      val prefixMatch =
        (b(0).toInt & 0xff) == 0x00 &&
          (b(1).toInt & 0xff) == 0x64 &&
          (b(2).toInt & 0xff) == 0xff &&
          (b(3).toInt & 0xff) == 0x9b
      if !prefixMatch then false
      else if (b(4).toInt & 0xff) == 0x00 && (b(5).toInt & 0xff) == 0x01 then true
      else
        var allZero = true
        var i = 4
        while i < 12 && allZero do
          if b(i).toInt != 0 then allZero = false
          i += 1
        allZero

  def isGlobalUnicastIpv6Bytes(b: Array[Byte]): Boolean =
    if b == null || b.length != 16 then false
    else
      val first = b(0).toInt & 0xff
      if (first & 0xfe) == 0xfc then false
      else (first & 0xe0) == 0x20

  def isForbiddenIpv6Bytes(b: Array[Byte]): Boolean =
    if b == null || b.length != 16 then true
    else
      var allZero15 = true
      var i = 0
      while i < 15 && allZero15 do
        if b(i).toInt != 0 then allZero15 = false
        i += 1
      val last = b(15).toInt & 0xff
      if allZero15 && (last == 0 || last == 1) then true
      else
        val first = b(0).toInt & 0xff
        val second = b(1).toInt & 0xff
        if (first & 0xfe) == 0xfc then true
        else if first == 0xfe && (second & 0xc0) == 0x80 then true
        else if first == 0xff then true
        else
          var isV4Mapped = true
          var j = 0
          while j < 10 && isV4Mapped do
            if b(j).toInt != 0 then isV4Mapped = false
            j += 1
          if isV4Mapped && (b(10).toInt & 0xff) == 0xff && (b(11).toInt & 0xff) == 0xff then
            val v4 = Array(b(12), b(13), b(14), b(15))
            isForbiddenIpv4Bytes(v4)
          else false

  def isLoopbackOrForbiddenTarget(rawHost: String): Boolean =
    val host = normalizeHost(rawHost)
    if host.isEmpty then true
    else if host == "localhost" || host.endsWith(".localhost") then true
    else
      val v4 = parseStrictIpv4Bytes(host)
      if v4 != null then isForbiddenIpv4Bytes(v4)
      else if host.indexOf(':') >= 0 then
        val zoneIdx = host.indexOf('%')
        val cleanV6 = if zoneIdx >= 0 then host.substring(0, zoneIdx) else host
        val v6Bytes = parseStrictIpv6Bytes(cleanV6)
        if v6Bytes == null then true
        else if cleanV6 == "::1" || cleanV6 == "::" || cleanV6 == "0:0:0:0:0:0:0:1" || cleanV6 == "0:0:0:0:0:0:0:0" then true
        else if cleanV6.startsWith("fe80:") || cleanV6.startsWith("fe9") || cleanV6.startsWith("fea") || cleanV6.startsWith("feb") then true
        else if cleanV6.startsWith("fc") || cleanV6.startsWith("fd") || cleanV6.startsWith("ff") then true
        else if cleanV6.startsWith("::ffff:") then
          val tail = cleanV6.substring(7)
          val mappedV4 = parseStrictIpv4Bytes(tail)
          if mappedV4 != null then isForbiddenIpv4Bytes(mappedV4) else true
        else isForbiddenIpv6Bytes(v6Bytes)
      else false

  def isLoopbackProxyHost(rawHost: String): Boolean =
    val h = normalizeHost(rawHost)
    h == "127.0.0.1" || h == "localhost" || h == "::1" || h == "0:0:0:0:0:0:0:1"

  def isDohBootstrapHost(rawHost: String): Boolean =
    val host = normalizeHost(rawHost)
    host.nonEmpty && DohBootstrapHosts.contains(host)

  def isOtaOrExcludedHost(rawHost: String): Boolean =
    val host = normalizeHost(rawHost)
    if host.isEmpty then false
    else
      belongsToSite(host, "github.com") ||
        belongsToSite(host, "githubusercontent.com") ||
        belongsToSite(host, "githubassets.com")

  def isAllowedProxyTargetHost(
      rawHost: String,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    val host = normalizeHost(rawHost)
    if host.isEmpty then false
    else if isLoopbackOrForbiddenTarget(host) || isDohBootstrapHost(host) || isOtaOrExcludedHost(host) then false
    else if isSiteHost(host, configuredMirror, originalHost) then true
    else
      belongsToSite(host, "cloudflare.com") ||
        belongsToSite(host, "cloudflareinsights.com") ||
        belongsToSite(host, "hcaptcha.com") ||
        belongsToSite(host, "recaptcha.net") ||
        belongsToSite(host, "google.com") ||
        belongsToSite(host, "gstatic.com")

  def shouldRouteOkHttpThroughProxy(
      rawHost: String,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    val host = normalizeHost(rawHost)
    if host.isEmpty then false
    else if isLoopbackOrForbiddenTarget(host) || isDohBootstrapHost(host) || isOtaOrExcludedHost(host) then false
    else isSiteHost(host, configuredMirror, originalHost)

  def shouldApplyDpiDesync(
      rawHost: String,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    shouldRouteOkHttpThroughProxy(rawHost, configuredMirror, originalHost)

  /* ==================== Custom Proxy Config Validation =================== */

  def validateCustomProxyConfig(
      kind: ProxyKind,
      host: String,
      port: Int,
      username: String,
      password: String,
      localGatewayPort: Int
  ): String =
    kind match
      case ProxyKind.None => null
      case ProxyKind.Http | ProxyKind.Socks5 =>
        val cleanHost = normalizeHost(host)
        if cleanHost.isEmpty then "Proxy host is required."
        else if cleanHost.length > 253 then "Proxy host is too long."
        else
          var badChar = false
          var i = 0
          val len = cleanHost.length
          while i < len && !badChar do
            val ch = cleanHost.charAt(i)
            if isKotlinWhitespace(ch) ||
              ch == '/' ||
              ch == '@' ||
              ch == '?' ||
              ch == '#' ||
              ch == '\\' ||
              ch == '\r' ||
              ch == '\n'
            then badChar = true
            i += 1
          if badChar then "Proxy host contains invalid characters."
          else if port < 1 || port > 65535 then "Proxy port must be between 1 and 65535."
          else if isLoopbackProxyHost(cleanHost) && localGatewayPort > 0 && port == localGatewayPort then
            "Proxy port cannot point back to Meta's local gateway port."
          else
            val safeUser = if username == null then "" else username
            val safePass = if password == null then "" else password
            if safeUser.getBytes(StandardCharsets.UTF_8).length > 255 ||
              safePass.getBytes(StandardCharsets.UTF_8).length > 255
            then "Proxy credentials exceed 255 bytes."
            else null

  def redactedCustomProxySummary(
      kind: ProxyKind,
      host: String,
      port: Int,
      hasCredentials: Boolean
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
      val contentType = buf(0).toInt & 0xff
      val major = buf(1).toInt & 0xff
      val minor = buf(2).toInt & 0xff
      contentType == 0x16 && major == 0x03 && minor >= 0x00 && minor <= 0x04

  def readTlsRecordLength(buf: Array[Byte]): Int =
    if buf == null || buf.length < 5 then -1
    else readU16(buf, 3)

  def isTlsClientHello(buf: Array[Byte], length: Int): Boolean =
    if !isTlsHandshakeHeader(buf, length) || length < 44 then false
    else (buf(5).toInt & 0xff) == 0x01

  def findSniRangePacked(buf: Array[Byte], length: Int): Long =
    if !isTlsClientHello(buf, length) then PackedState.Absent.raw
    else
      val recPayloadLen = readTlsRecordLength(buf)
      val recordEnd = math.min(5 + recPayloadLen, length)
      if recordEnd < 44 then PackedState.Absent.raw
      else
        var offset = 43
        val sessionIdLen = buf(offset).toInt & 0xff
        offset += 1 + sessionIdLen
        if offset + 2 > recordEnd then PackedState.Absent.raw
        else
          val cipherSuitesLen = readU16(buf, offset)
          offset += 2 + cipherSuitesLen
          if offset + 1 > recordEnd then PackedState.Absent.raw
          else
            val compMethodsLen = buf(offset).toInt & 0xff
            offset += 1 + compMethodsLen
            if offset + 2 > recordEnd then PackedState.Absent.raw
            else
              val extTotalLen = readU16(buf, offset)
              offset += 2
              val extEnd = math.min(offset + extTotalLen, recordEnd)
              var result = PackedState.Absent.raw
              var done = false
              while offset + 4 <= extEnd && !done do
                val extType = readU16(buf, offset)
                val extLen = readU16(buf, offset + 2)
                offset += 4
                if offset + extLen > extEnd then done = true
                else if extType == 0x0000 then
                  done = true
                  if extLen >= 5 then
                    var sniOffset = offset + 2
                    val listEnd = math.min(offset + 2 + readU16(buf, offset), offset + extLen)
                    var sniDone = false
                    while sniOffset + 3 <= listEnd && !sniDone do
                      val nameType = buf(sniOffset).toInt & 0xff
                      val nameLen = readU16(buf, sniOffset + 1)
                      val hostStart = sniOffset + 3
                      val hostEnd = hostStart + nameLen
                      if hostEnd > listEnd then sniDone = true
                      else if nameType == 0x00 && nameLen > 0 then
                        result = PackedState.packTwoInts(hostStart, hostEnd).raw
                        sniDone = true
                      else sniOffset = hostEnd
                else offset += extLen
              result

  def findSecondLevelDomainRangePacked(buf: Array[Byte], start: Int, endExclusive: Int): Long =
    if buf == null || start < 0 || endExclusive > buf.length || endExclusive - start < 3 then
      PackedState.Absent.raw
    else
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
      if labelCount < 2 then PackedState.Absent.raw
      else
        var sldIndex = labelCount - 2
        if labelCount >= 3 then
          val secondLast = asciiLowerSlice(buf, labelStarts(labelCount - 2), labelEnds(labelCount - 2))
          val last = asciiLowerSlice(buf, labelStarts(labelCount - 1), labelEnds(labelCount - 1))
          if CompoundTlds.contains(s"$secondLast.$last") then
            sldIndex = labelCount - 3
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
        val raw = (buf(start + i).toInt & 0xff).toChar
        chars(i) = CharScan.toAsciiLower(raw)
        i += 1
      new String(chars)

  def computeSniSplitOffset(buf: Array[Byte], length: Int): Int =
    if !isTlsClientHello(buf, length) then -1
    else
      val recPayloadLen = readTlsRecordLength(buf)
      val recordEnd = math.min(5 + recPayloadLen, length)
      if recPayloadLen < 2 || recordEnd <= 6 then -1
      else
        val sniPacked = findSniRangePacked(buf, length)
        if sniPacked >= 0L then
          val hostStart = (sniPacked >>> 32).toInt
          val hostEndExclusive = (sniPacked & 0xffffffffL).toInt
          val sldPacked = findSecondLevelDomainRangePacked(buf, hostStart, hostEndExclusive)
          val splitPos =
            if sldPacked >= 0L then
              val sldStart = (sldPacked >>> 32).toInt
              val sldEndExcl = (sldPacked & 0xffffffffL).toInt
              val sldLen = sldEndExcl - sldStart
              if sldLen <= 1 then sldStart + 1 else sldStart + (sldLen / 2)
            else
              val hostLen = hostEndExclusive - hostStart
              hostStart + math.max(1, hostLen / 2)
          if splitPos > 5 && splitPos < recordEnd then splitPos
          else math.min(6, recordEnd - 1)
        else math.min(6, recordEnd - 1)

  def splitTlsRecordAt(
      buf: Array[Byte],
      length: Int,
      splitOffsetInRecord: Int
  ): Array[Array[Byte]] =
    if !isTlsHandshakeHeader(buf, length) then null
    else
      val origRecLen = readTlsRecordLength(buf)
      val recordEnd = 5 + origRecLen
      if origRecLen < 2 || recordEnd > length then null
      else if splitOffsetInRecord <= 5 || splitOffsetInRecord >= recordEnd then null
      else
        val firstPayloadLen = splitOffsetInRecord - 5
        val secondPayloadLen = origRecLen - firstPayloadLen
        if firstPayloadLen <= 0 || secondPayloadLen <= 0 then null
        else
          val rec1 = new Array[Byte](5 + firstPayloadLen)
          rec1(0) = buf(0)
          rec1(1) = buf(1)
          rec1(2) = buf(2)
          rec1(3) = ((firstPayloadLen >>> 8) & 0xff).toByte
          rec1(4) = (firstPayloadLen & 0xff).toByte
          System.arraycopy(buf, 5, rec1, 5, firstPayloadLen)

          val trailingLen = math.max(0, length - recordEnd)
          val rec2 = new Array[Byte](5 + secondPayloadLen + trailingLen)
          rec2(0) = buf(0)
          rec2(1) = buf(1)
          rec2(2) = buf(2)
          rec2(3) = ((secondPayloadLen >>> 8) & 0xff).toByte
          rec2(4) = (secondPayloadLen & 0xff).toByte
          System.arraycopy(buf, splitOffsetInRecord, rec2, 5, secondPayloadLen)
          if trailingLen > 0 then
            System.arraycopy(buf, recordEnd, rec2, 5 + secondPayloadLen, trailingLen)
          Array(rec1, rec2)

  /* ==================== MetaDpiBypassManager Pure Helpers ================ */

  private def extractFirstLine(raw: String): String =
    if raw == null || raw.isEmpty then ""
    else
      var end = 0
      val len = raw.length
      while end < len && raw.charAt(end) != '\r' && raw.charAt(end) != '\n' do end += 1
      trimKotlin(raw.substring(0, end))

  private def isValidConnectHostChars(host: String, allowColon: Boolean): Boolean =
    var i = 0
    val len = host.length
    var ok = true
    while i < len && ok do
      val ch = host.charAt(i)
      if isKotlinWhitespace(ch) || ch == '/' || ch == '@' || ch == '?' || ch == '#' || ch == '\\' then
        ok = false
      else if !allowColon && ch == ':' then
        ok = false
      i += 1
    ok

  private def parseStrictPort(s: String): Int =
    if s == null || s.isEmpty || s.length > 5 then -1
    else
      var acc = 0
      var i = 0
      val len = s.length
      var ok = true
      while i < len && ok do
        val ch = s.charAt(i)
        if !CharScan.isAsciiDigit(ch) then ok = false
        else acc = acc * 10 + (ch - '0')
        i += 1
      if ok && acc >= 1 && acc <= 65535 then acc else -1

  def parseConnectTarget(rawHeader: String): Option[ConnectTarget] =
    val firstLine = extractFirstLine(rawHeader)
    if firstLine.length < 15 || !CharScan.regionEqualsIgnoreCase(firstLine, 0, "connect ") then
      Option.empty
    else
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
      if tokCount != 3 then Option.empty
      else if !CharScan.regionEqualsIgnoreCase(tokens(2), 0, "http/1.") then Option.empty
      else
        val authority = trimKotlin(tokens(1))
        if authority.isEmpty then Option.empty
        else if authority.charAt(0) == '[' then
          val closeIdx = authority.indexOf(']')
          if closeIdx <= 1 then Option.empty
          else
            val host = authority.substring(1, closeIdx)
            if !isValidConnectHostChars(host, allowColon = true) then Option.empty
            else
              val portPart = authority.substring(closeIdx + 1)
              val port =
                if portPart.isEmpty then 443
                else if portPart.charAt(0) == ':' then parseStrictPort(portPart.substring(1))
                else -1
              if port >= 1 && port <= 65535 then Some(ConnectTarget(host, port))
              else Option.empty
        else
          val firstColon = authority.indexOf(':')
          val lastColon = authority.lastIndexOf(':')
          if firstColon != lastColon || firstColon == 0 then Option.empty
          else
            val (host, port) =
              if firstColon < 0 then (authority, 443)
              else (authority.substring(0, firstColon), parseStrictPort(authority.substring(firstColon + 1)))
            if host.isEmpty || port < 1 || port > 65535 || !isValidConnectHostChars(host, allowColon = false) then
              Option.empty
            else Some(ConnectTarget(host, port))

  def findHttpHeaderTerminatorEnd(bytes: Array[Byte], length: Int): Int =
    if bytes == null then -1
    else
      val effectiveLen = math.min(length, bytes.length)
      if effectiveLen < 4 then -1
      else
        val limit = effectiveLen - 4
        var i = 0
        var found = -1
        while i <= limit && found < 0 do
          if bytes(i) == '\r'.toByte &&
            bytes(i + 1) == '\n'.toByte &&
            bytes(i + 2) == '\r'.toByte &&
            bytes(i + 3) == '\n'.toByte
          then found = i + 4
          else i += 1
        found

  def parseHttpConnectStatusCode(headerText: String): Int =
    val firstLine = extractFirstLine(headerText)
    if firstLine.isEmpty then 0
    else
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
    val host = if targetHost == null then "" else targetHost
    if host.indexOf(':') >= 0 then s"[$host]:$targetPort"
    else s"$host:$targetPort"

  def shouldSelectLocalProxyForOkHttp(
      host: String,
      customProxyActive: Boolean,
      bypassActive: Boolean,
      effectiveMode: BypassStrategy,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    if isBlankKotlin(host) then false
    else
      val plan = resolveBypassPlan(
        enabled = bypassActive,
        vpnActive = false,
        proxyKind = if customProxyActive then ProxyKind.Http else ProxyKind.None,
        proxyValid = customProxyActive,
        configuredStrategy = effectiveMode,
        autoResolvedStrategy = effectiveMode
      )
      shouldOkHttpUseGateway(plan) && shouldRouteOkHttpThroughProxy(host, configuredMirror, originalHost)

  def isAllowedConnectTunnelRequest(
      targetHost: String,
      targetPort: Int,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    (targetPort == 443 || targetPort == 80) &&
      isAllowedProxyTargetHost(targetHost, configuredMirror, originalHost)

  def shouldApplyTunnelDpiDesync(
      drainingDirect: Boolean,
      activeMode: BypassStrategy,
      targetHost: String,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    !drainingDirect &&
      activeMode != BypassStrategy.DohOnly &&
      shouldApplyDpiDesync(targetHost, configuredMirror, originalHost)

  def isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs: Long, nowElapsedMs: Long): Boolean =
    cooldownUntilMs <= nowElapsedMs

  def shouldNotifyAutoSwitchedStrategy(
      probeSucceeded: Boolean,
      hasSelectedMode: Boolean,
      selectedModeOrd: Int,
      previousEffectiveModeOrd: Int
  ): Boolean =
    probeSucceeded && hasSelectedMode && selectedModeOrd != previousEffectiveModeOrd

  def formatProbeSummary(
      hasWinner: Boolean,
      modeOrd: Int,
      cdnPassed: Boolean,
      latencyMs: Long,
      warmBurstMs: Long,
      targetCellular: Boolean,
      baseHost: String
  ): String =
    val profileLabel = if targetCellular then "Cellular" else "Wi-Fi"
    if hasWinner then
      val mode = BypassStrategy.fromOrd(modeOrd)
      if cdnPassed then s"$profileLabel: ${mode.displayLabel} \u00B7 API+CDN OK ($warmBurstMs ms warm)"
      else s"$profileLabel: ${mode.displayLabel} \u00B7 API OK ($latencyMs ms)"
    else
      val safeBase = if baseHost == null then "" else baseHost
      s"No bypass strategy reached $safeBase ($profileLabel). Try another DoH provider."

  def evaluateCircuitSuccessCore(
      host: String,
      configuredMirror: String,
      originalHost: String,
      consecutiveFailures: Int
  ): DpiCircuitSuccessResult =
    if !shouldRouteOkHttpThroughProxy(host, configuredMirror, originalHost) then
      DpiCircuitSuccessResult(shouldResetFailures = false, nextConsecutiveFailures = consecutiveFailures)
    else if consecutiveFailures != 0 then
      DpiCircuitSuccessResult(shouldResetFailures = true, nextConsecutiveFailures = 0)
    else
      DpiCircuitSuccessResult(shouldResetFailures = false, nextConsecutiveFailures = 0)

  /*
   * actionOrd: 0=IGNORE, 1=MAYBE_AUTO_ENABLE, 2=RECORD_FAILURE, 3=TRIGGER_SELF_HEAL.
   */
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
  ): DpiCircuitFailureResult =
    val unchanged = DpiCircuitFailureResult(
      actionOrd = 0,
      nextConsecutiveFailures = consecutiveFailures,
      nextLastFailureWaveElapsedMs = lastFailureWaveElapsedMs,
      nextLastSelfHealElapsedMs = lastSelfHealElapsedMs
    )
    if callCanceled || isApiOrHttpStatusError || isInterruptedNonTimeout then unchanged
    else if !isOnline || isVpnActive || isCustomProxyActive then unchanged
    else if !shouldRouteOkHttpThroughProxy(host, configuredMirror, originalHost) then unchanged
    else if !isQualifyingFailure then unchanged
    else if isRuntimeAutoEnableEligible(
        enabled = ispBypassEnabled,
        vpnActive = isVpnActive,
        proxyKind = ProxyKind.None,
        isOnline = isOnline,
        isProtectedHost = true,
        isQualifyingFailure = true
      )
    then
      unchanged.copy(actionOrd = 1)
    else if !isBypassEffectivelyActive then unchanged
    else if isProbeBenchmarkRunning || isSelfHealingInFlight then unchanged
    else if (nowElapsedMs - lastFailureWaveElapsedMs) < failureBurstCoalesceMs then unchanged
    else
      val nextStreak = consecutiveFailures + 1
      if nextStreak < selfHealFailureThreshold then
        DpiCircuitFailureResult(
          actionOrd = 2,
          nextConsecutiveFailures = nextStreak,
          nextLastFailureWaveElapsedMs = nowElapsedMs,
          nextLastSelfHealElapsedMs = lastSelfHealElapsedMs
        )
      else if lastSelfHealElapsedMs > 0L && (nowElapsedMs - lastSelfHealElapsedMs) < selfHealCooldownMs then
        DpiCircuitFailureResult(
          actionOrd = 2,
          nextConsecutiveFailures = nextStreak,
          nextLastFailureWaveElapsedMs = nowElapsedMs,
          nextLastSelfHealElapsedMs = lastSelfHealElapsedMs
        )
      else
        DpiCircuitFailureResult(
          actionOrd = 3,
          nextConsecutiveFailures = 0,
          nextLastFailureWaveElapsedMs = nowElapsedMs,
          nextLastSelfHealElapsedMs = nowElapsedMs
        )

  def buildHttpConnectRequest(
      targetHost: String,
      targetPort: Int,
      hasCredentials: Boolean,
      username: String,
      password: String
  ): Array[Byte] =
    val authority = formatUpstreamHttpConnectAuthority(targetHost, targetPort)
    val sb = new java.lang.StringBuilder(192)
    val _ = sb
      .append("CONNECT ")
      .append(authority)
      .append(" HTTP/1.1\r\nHost: ")
      .append(authority)
      .append("\r\nProxy-Connection: Keep-Alive\r\n")
    if hasCredentials then
      val u = if username == null then "" else username
      val p = if password == null then "" else password
      val rawCreds = s"$u:$p".getBytes(StandardCharsets.UTF_8)
      val encoded = Base64.getEncoder.encodeToString(rawCreds)
      val _ = sb.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
    val _ = sb.append("\r\n")
    sb.toString.getBytes(StandardCharsets.ISO_8859_1)

  def buildSocks5Greeting(hasCredentials: Boolean): Array[Byte] =
    if hasCredentials then Socks5GreetingWithAuth.clone()
    else Socks5GreetingNoAuth.clone()

  def buildSocks5UserPassAuth(username: String, password: String): Array[Byte] =
    val u = if username == null then "" else username
    val p = if password == null then "" else password
    val uBytes = u.getBytes(StandardCharsets.UTF_8)
    val pBytes = p.getBytes(StandardCharsets.UTF_8)
    if uBytes.length > 255 || pBytes.length > 255 then null
    else
      val packet = new Array[Byte](3 + uBytes.length + pBytes.length)
      packet(0) = 0x01.toByte
      packet(1) = uBytes.length.toByte
      System.arraycopy(uBytes, 0, packet, 2, uBytes.length)
      packet(2 + uBytes.length) = pBytes.length.toByte
      System.arraycopy(pBytes, 0, packet, 3 + uBytes.length, pBytes.length)
      packet

  def buildSocks5ConnectRequest(targetHost: String, targetPort: Int): Array[Byte] =
    if targetHost == null || targetPort < 1 || targetPort > 65535 then null
    else
      val hostBytes = targetHost.getBytes(StandardCharsets.UTF_8)
      if hostBytes.isEmpty || hostBytes.length > 255 then null
      else
        val req = new Array[Byte](7 + hostBytes.length)
        req(0) = 0x05.toByte
        req(1) = 0x01.toByte
        req(2) = 0x00.toByte
        req(3) = 0x03.toByte
        req(4) = hostBytes.length.toByte
        System.arraycopy(hostBytes, 0, req, 5, hostBytes.length)
        req(5 + hostBytes.length) = ((targetPort >>> 8) & 0xff).toByte
        req(6 + hostBytes.length) = (targetPort & 0xff).toByte
        req

  def isValidNhentaiProbeBody(body: String): Boolean =
    if body == null || body.isEmpty then false
    else
      var i = 0
      val len = body.length
      while i < len && isKotlinWhitespace(body.charAt(i)) do i += 1
      if i >= len || body.charAt(i) != '{' then false
      else body.indexOf("image_servers", i) >= 0 || body.indexOf("\"result\"", i) >= 0

  def shouldStopProbeEarly(succeeded: Boolean, cdnPassed: Boolean, warmBurstMs: Long): Boolean =
    succeeded && cdnPassed && warmBurstMs >= 1L && warmBurstMs <= FastPassBurstThresholdMs

  def selectProbeWinner(
      modeOrds: IArray[Int],
      succeeded: IArray[Boolean],
      cdnPassed: IArray[Boolean],
      latencyMs: IArray[Long],
      warmBurstMs: IArray[Long],
      targetCellular: Boolean,
      baseHost: String
  ): ProbeWinnerSelection =
    val n = modeOrds.length
    var bestFullIdx = -1
    var bestApiOnlyIdx = -1
    var i = 0
    while i < n do
      if succeeded(i) then
        if cdnPassed(i) then
          if bestFullIdx < 0 || warmBurstMs(i) < warmBurstMs(bestFullIdx) then
            bestFullIdx = i
        else if bestApiOnlyIdx < 0 || latencyMs(i) < latencyMs(bestApiOnlyIdx) then
          bestApiOnlyIdx = i
      i += 1
    val winnerIdx = if bestFullIdx >= 0 then bestFullIdx else bestApiOnlyIdx
    val profileLabel = if targetCellular then "Cellular" else "Wi-Fi"
    if winnerIdx >= 0 then
      val mode = BypassStrategy.fromOrd(modeOrds(winnerIdx))
      val winCdn = cdnPassed(winnerIdx)
      val winLat = latencyMs(winnerIdx)
      val winWarm = warmBurstMs(winnerIdx)
      val summary =
        if winCdn then s"$profileLabel: ${mode.displayLabel} \u00B7 API+CDN OK ($winWarm ms warm)"
        else s"$profileLabel: ${mode.displayLabel} \u00B7 API OK ($winLat ms)"
      val effectiveLatency = if winWarm > 0L then winWarm else winLat
      ProbeWinnerSelection(
        succeeded = true,
        winnerIndex = winnerIdx,
        winningLatencyMs = effectiveLatency,
        summary = summary
      )
    else
      val safeBase = if baseHost == null || baseHost.isEmpty then OriginalHost else baseHost
      ProbeWinnerSelection(
        succeeded = false,
        winnerIndex = -1,
        winningLatencyMs = 0L,
        summary = s"No bypass strategy reached $safeBase ($profileLabel). Try another DoH provider."
      )

  def isQualifyingTransportErrorMessage(message: String): Boolean =
    if message == null || message.isEmpty then false
    else
      CharScan.indexOfIgnoreCase(message, "connect: 502", 0) >= 0 ||
        CharScan.indexOfIgnoreCase(message, "connection reset", 0) >= 0 ||
        CharScan.indexOfIgnoreCase(message, "broken pipe", 0) >= 0 ||
        CharScan.indexOfIgnoreCase(message, "off-site redirect detected", 0) >= 0

  def isQualifyingRuntimeBlockErrorMessage(message: String): Boolean =
    if message == null || message.isEmpty then false
    else
      isQualifyingTransportErrorMessage(message) ||
        CharScan.indexOfIgnoreCase(message, "unable to resolve host", 0) >= 0 ||
        CharScan.indexOfIgnoreCase(message, "failed to connect", 0) >= 0

  def isValidCdnProbeResponse(
      finalHost: String,
      statusCode: Int,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    isSiteHost(finalHost, configuredMirror, originalHost) &&
      statusCode >= 200 && statusCode <= 499 &&
      (statusCode < 300 || statusCode > 399)

  def isValidGeneralInternetProbeResponse(
      statusCode: Int,
      expectedCode: Int,
      requiredBodyToken: String,
      bodyText: String
  ): Boolean =
    if statusCode != expectedCode then false
    else if requiredBodyToken == null then true
    else bodyText != null && bodyText.contains(requiredBodyToken)

  def isOffSiteRedirectHijack(
      requestHost: String,
      finalHost: String,
      configuredMirror: String,
      originalHost: String = OriginalHost
  ): Boolean =
    isSiteHost(requestHost, configuredMirror, originalHost) &&
      !isSiteHost(finalHost, configuredMirror, originalHost)

  def orderUpstreamCandidateIndices(
      hostAddresses: IArray[String],
      cooldownUntilMs: IArray[Long],
      nowMs: Long
  ): Array[Int] =
    val count = math.min(hostAddresses.length, cooldownUntilMs.length)
    val healthy = new Array[Int](count)
    val cooled = new Array[Int](count)
    var hCount = 0
    var cCount = 0
    var i = 0
    while i < count do
      val hostStr = hostAddresses(i)
      if hostStr != null && hostStr.nonEmpty && !isLoopbackOrForbiddenTarget(hostStr) then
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
      prefEnabled: Boolean,
      vpnActive: Boolean,
      effectiveMode: BypassStrategy,
      port: Int,
      isCellular: Boolean,
      customProxyActive: Boolean,
      customProxyRedactedSummary: String,
      usernameHash: Int,
      passwordHash: Int
  ): String =
    val summary = if customProxyRedactedSummary == null then "" else customProxyRedactedSummary
    val customSig = s"$customProxyActive|$summary|$usernameHash|$passwordHash"
    s"$prefEnabled|$vpnActive|${effectiveMode.ord}|$port|$isCellular|$customSig"
