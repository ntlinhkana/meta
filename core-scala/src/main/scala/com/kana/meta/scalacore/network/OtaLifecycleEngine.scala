package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.{CharScan, MutExt, SoaGuards}
import MutExt.*
import SoaGuards.EmptyStrings
import java.util.{ArrayList, HashSet, Locale}

/*
 * Closed JVM enum for OTA release channel candidate selection.
 * Ordinals: 0=None, 1=Stable, 2=Beta.
 */
enum OtaCandidateChoice extends java.lang.Enum[OtaCandidateChoice]:
  case None, Stable, Beta

/*
 * Closed ADT for HTTP 200 / 206 / 416 APK download resume/restart transitions
 * matching AppUpdateManager.kt.
 */
enum DownloadResumeDecision:
  case StartFresh(expectedTotalBytes: Long)
  case ResumeAppend(resumeOffset: Long, expectedTotalBytes: Long)
  case PromoteExistingPart
  case RestartFromZeroAfter416
  case RejectError(errorMessage: String, deletePartFile: Boolean)

object DownloadResumeDecision:
  inline given CanEqual[DownloadResumeDecision, DownloadResumeDecision] = CanEqual.derived

/*
 * Closed ADT for pre-request inspection of an existing `.resume.part` file.
 */
enum PreDownloadPartAction:
  case PromotePart
  case ResumeFrom(resumeOffset: Long)
  case DeleteAndStartFresh

object PreDownloadPartAction:
  inline given CanEqual[PreDownloadPartAction, PreDownloadPartAction] = CanEqual.derived

final class FormattedChangelog(
    val summaryBullets: Array[String],
    val fullLines: Array[String],
    val hasMoreDetails: Boolean
)

/*
 * Pure zero-regex, zero-Predef, zero-org.json OTA update policy and download
 * resume engine matching OtaUpdatePolicy.kt and AppUpdateManager.kt with 100%
 * behavioral parity.
 */
object OtaLifecycleEngine:

  final val VersionCodeBase: Int = 100_000
  final val VersionCodeMinorStep: Int = 10_000
  final val MinPromotableApkBytes: Long = 100_000L
  final val MaxSummaryBullets: Int = 5
  final val MaxSummaryBulletChars: Int = 150
  final val CelebiMinSdk: Int = 34

  private val AllowedOtaHosts: HashSet[String] = SoaGuards.setFromPipe(
    "github.com|raw.githubusercontent.com|objects.githubusercontent.com|release-assets.githubusercontent.com"
  )

  private val RejectedApkContentTypes: Array[String] = SoaGuards.arrayFromPipe(
    "text/html|text/plain|text/xml|application/json|application/xml|application/xhtml+xml"
  )

  private val ConventionalPrefixesLower: Array[String] = SoaGuards.arrayFromPipe(
    "feat|fix|perf|refactor|docs|chore|ci|build|style|test"
  )

  private def substringBeforeChar(s: String, ch: Char): String =
    val idx = s.indexOf(ch)
    if idx < 0 then s else s.substring(0, idx)

  private def parseUnsignedIntOrDefault(s: String, start: Int, end: Int, defaultVal: Int): Int =
    val parsed = CharScan.parseUnsignedIntRange(s, start, end, 1, 10)
    if parsed < 0 then defaultVal else parsed

  /* ==================== Version Code & Label Rules ======================= */

  def baseCodeForVersion(versionName: String): Int =
    if versionName == null then return VersionCodeBase
    val clean = CharScan.trim(substringBeforeChar(substringBeforeChar(versionName, '('), '-'))
    val len = clean.length
    val majorEnd = CharScan.scanAsciiDigitsEnd(clean, 0, len)
    if majorEnd <= 0 || majorEnd >= len || clean.charAt(majorEnd) != '.' then return VersionCodeBase
    val minorStart = majorEnd + 1
    val minorEnd = CharScan.scanAsciiDigitsEnd(clean, minorStart, len)
    if minorEnd <= minorStart then return VersionCodeBase
    val major = parseUnsignedIntOrDefault(clean, 0, majorEnd, 1)
    val minor = parseUnsignedIntOrDefault(clean, minorStart, minorEnd, 0)
    (major * VersionCodeBase) + (minor * VersionCodeMinorStep)

  def extractBuildNumber(versionCode: Int): Int =
    if versionCode >= VersionCodeBase then versionCode % VersionCodeMinorStep
    else versionCode

  def versionCodeForBuild(buildNumber: Int, versionName: String = "1.0"): Int =
    if buildNumber >= VersionCodeBase then buildNumber
    else baseCodeForVersion(versionName) + buildNumber

  def isValidCommitSha(rawSha: String): Boolean =
    val trimmed = CharScan.trim(rawSha)
    val len = trimmed.length
    len >= 7 && len <= 40 && CharScan.isAllAsciiHex(trimmed, 0, len)

  def shortCommitSha(rawSha: String): String =
    val trimmed = CharScan.trim(rawSha)
    if isValidCommitSha(trimmed) then trimmed.substring(0, 7).toLowerCase(Locale.ROOT)
    else ""

  private def stripBetaSuffixes(s: String): String =
    var clean = s
    while CharScan.endsWithIgnoreCaseAscii(clean, " beta") do
      clean = CharScan.trimEnd(clean.substring(0, clean.length - 5))
    clean

  private def stripVersionDecorators(versionName: String): String =
    var clean = stripBetaSuffixes(CharScan.trim(versionName))
    clean = CharScan.trim(substringBeforeChar(substringBeforeChar(clean, '('), '-'))
    clean = stripBetaSuffixes(clean)
    if clean.isEmpty then "1.0" else clean

  def formatDisplayVersion(versionName: String, versionCode: Int): String =
    val cleanBase = stripVersionDecorators(versionName)
    val displayBuild = extractBuildNumber(versionCode)
    if displayBuild == 0 then cleanBase else s"$cleanBase($displayBuild)"

  def formatInstalledVersionLabel(versionName: String, versionCode: Int, isCelebi: Boolean): String =
    val cleanBase = stripVersionDecorators(versionName)
    val buildNumber = extractBuildNumber(versionCode)
    val baseLabel = if buildNumber == 0 then cleanBase else s"$cleanBase($buildNumber) Beta"
    if isCelebi then s"$baseLabel \u00B7 Celebi" else baseLabel

  def formatApkFileName(
      versionName: String, versionCode: Int, commitSha: String, isCelebi: Boolean = false
  ): String =
    val safeName = CharScan.nonNull(versionName)
    val rawBase = CharScan.trim(substringBeforeChar(substringBeforeChar(safeName, '('), '-'))
    val sb = new java.lang.StringBuilder(rawBase.length)
    var i = 0
    val len = rawBase.length
    while i < len do
      val c = rawBase.charAt(i)
      if CharScan.isAsciiAlphaNum(c) || c == '.' || c == '_' || c == '-' then sb.putChar(c)
      i += 1
    val cleanBase = if sb.length == 0 then "1.0" else sb.toString
    val displayBuild = extractBuildNumber(versionCode)
    val shortSha = shortCommitSha(commitSha)
    val suffix = if isCelebi then "_Celebi" else ""
    if !shortSha.isEmpty && displayBuild == 0 then s"Meta_${cleanBase}_${shortSha}$suffix.apk"
    else if !shortSha.isEmpty then s"Meta_${cleanBase}_${displayBuild}_${shortSha}$suffix.apk"
    else if displayBuild == 0 then s"Meta_${cleanBase}$suffix.apk"
    else s"Meta_${cleanBase}_${displayBuild}$suffix.apk"

  /* ==================== Host, URL, Content-Type & Integrity ============== */

  def isAllowedOtaHost(rawHost: String): Boolean =
    val host = CharScan.trimLowerRoot(rawHost)
    !host.isEmpty && AllowedOtaHosts.contains(host)

  def isSafeApkDownloadUrl(rawUrl: String): Boolean =
    val trimmed = CharScan.trim(rawUrl)
    if !trimmed.startsWith("https://") then return false
    var i = 0
    val len = trimmed.length
    while i < len do
      val c = trimmed.charAt(i)
      if CharScan.isWhitespace(c) || c == '(' || c == ')' then return false
      i += 1
    val afterScheme = trimmed.substring(8)
    val slashIdx = afterScheme.indexOf('/')
    if slashIdx <= 0 || slashIdx >= afterScheme.length - 1 then return false
    val host = afterScheme.substring(0, slashIdx).toLowerCase(Locale.ROOT)
    if !isAllowedOtaHost(host) then return false
    val cleanPath = substringBeforeChar(substringBeforeChar(afterScheme.substring(slashIdx), '?'), '#')
    CharScan.endsWithIgnoreCaseAscii(cleanPath, ".apk")

  def isAcceptableApkContentType(rawContentType: String): Boolean =
    if rawContentType == null then return true
    val normalized = CharScan.trimLowerRoot(substringBeforeChar(rawContentType, ';'))
    if normalized.isEmpty then return true
    var i = 0
    while i < RejectedApkContentTypes.length do
      val rej = RejectedApkContentTypes(i)
      if normalized == rej ||
        (normalized.length > rej.length &&
          normalized.startsWith(rej) &&
          normalized.charAt(rej.length) == '+')
      then return false
      i += 1
    true

  def hasApkZipMagic(bytes: Array[Byte], length: Int): Boolean =
    bytes != null && length >= 4 && length <= bytes.length &&
      bytes(0) == 0x50.toByte && bytes(1) == 0x4b.toByte &&
      bytes(2) == 0x03.toByte && bytes(3) == 0x04.toByte

  def formatHttpErrorMessage(httpCode: Int, isManifest: Boolean): String =
    if isManifest && httpCode == 404 then "Update manifest not found (HTTP 404)"
    else if isManifest then s"Manifest request failed (HTTP $httpCode)"
    else if httpCode == 404 then "Update APK not found on server (HTTP 404)"
    else s"Download failed (HTTP $httpCode)"

  /* Constant-time 64-hex-char SHA-256 comparison (no early exit inside loop). */
  def isSha256Valid(expectedHex: String, actualHex: String): Boolean =
    val expected = CharScan.trim(expectedHex)
    val actual = CharScan.trim(actualHex)
    if expected.length != 64 || actual.length != 64 then return false
    var invalid = 0
    var diff = 0
    var i = 0
    while i < 64 do
      val e = CharScan.asciiHexValue(expected.charAt(i))
      val a = CharScan.asciiHexValue(actual.charAt(i))
      if e < 0 || a < 0 then invalid = 1
      diff = diff | (e ^ a)
      i += 1
    invalid == 0 && diff == 0

  /* ==================== Stale APK & Release Selection ==================== */

  private def isValidApkVersionSegment(s: String, start: Int, end: Int): Boolean =
    if end - start == 4 && s.regionMatches(start, "beta", 0, 4) then return true
    val d1 = CharScan.scanAsciiDigitsEnd(s, start, end)
    if d1 <= start || d1 >= end || s.charAt(d1) != '.' then return false
    val d2 = CharScan.scanAsciiDigitsEnd(s, d1 + 1, end)
    if d2 <= d1 + 1 then return false
    if d2 == end then return true
    if s.charAt(d2) != '.' then return false
    val d3 = CharScan.scanAsciiDigitsEnd(s, d2 + 1, end)
    d3 > d2 + 1 && d3 == end

  private def splitApkInnerSegments(
      s: String, innerStart: Int, innerEnd: Int, starts: Array[Int], ends: Array[Int]
  ): Int =
    var count = 0
    var cur = innerStart
    while cur <= innerEnd do
      val us = s.indexOf('_', cur)
      val segEnd = if us < 0 || us >= innerEnd then innerEnd else us
      if segEnd <= cur || count >= 3 then return -1
      starts(count) = cur
      ends(count) = segEnd
      count += 1
      cur = if us < 0 || us >= innerEnd then innerEnd + 1 else us + 1
    count

  private def isApkShaToken(s: String, start: Int, end: Int): Boolean =
    val len = end - start
    len >= 6 && len <= 12 && CharScan.isAllAsciiHex(s, start, end)

  /*
   * Zero-regex replacement for APK_VERSION_AND_SHA_REGEX:
   * ^Meta_(\d+\.\d+(?:\.\d+)?|beta)(?:_(\d+))?(?:_([0-9a-fA-F]{6,12}))?(?:_Celebi)?\.apk$
   */
  def isStaleCachedApk(
      fileName: String, currentVersionCode: Int, currentCommitSha: String
  ): Boolean =
    if fileName == null || !fileName.startsWith("Meta_") || !fileName.endsWith(".apk") then
      return false
    val innerStart = 5
    val innerEnd =
      if fileName.endsWith("_Celebi.apk") then fileName.length - 11 else fileName.length - 4
    if innerEnd <= innerStart then return false
    val starts = new Array[Int](3)
    val ends = new Array[Int](3)
    val partCount = splitApkInnerSegments(fileName, innerStart, innerEnd, starts, ends)
    if partCount < 1 || !isValidApkVersionSegment(fileName, starts(0), ends(0)) then return false

    var rawGroup2 = ""
    var rawGroup3 = ""
    if partCount == 2 then
      if CharScan.isAllAsciiDigits(fileName, starts(1), ends(1)) then
        rawGroup2 = fileName.substring(starts(1), ends(1))
      else if isApkShaToken(fileName, starts(1), ends(1)) then
        rawGroup3 = fileName.substring(starts(1), ends(1))
      else return false
    else if partCount == 3 then
      if !CharScan.isAllAsciiDigits(fileName, starts(1), ends(1)) ||
        !isApkShaToken(fileName, starts(2), ends(2))
      then return false
      rawGroup2 = fileName.substring(starts(1), ends(1))
      rawGroup3 = fileName.substring(starts(2), ends(2))

    val versionPart = fileName.substring(starts(0), ends(0))
    val group2IsCommitSha = rawGroup2.length >= 6 && rawGroup3.isEmpty
    val buildPart =
      if group2IsCommitSha then 0
      else parseUnsignedIntOrDefault(rawGroup2, 0, rawGroup2.length, 0)
    val fileVersionCode =
      if CharScan.equalsIgnoreCaseAscii(versionPart, "beta") then versionCodeForBuild(buildPart, "1.0")
      else versionCodeForBuild(buildPart, versionPart)
    if fileVersionCode != currentVersionCode then fileVersionCode < currentVersionCode
    else
      val fileSha = if group2IsCommitSha then rawGroup2 else rawGroup3
      val installedShort = shortCommitSha(currentCommitSha)
      if fileSha.isEmpty || installedShort.isEmpty then true
      else CharScan.equalsIgnoreCaseAscii(CharScan.takeStr(fileSha, 7), installedShort)

  def hasArtifactFor(
      isCelebi: Boolean, apkUrl: String, sha256: String,
      celebiApkUrl: String, celebiSha256: String
  ): Boolean =
    val effectiveUrl = if isCelebi then celebiApkUrl else apkUrl
    val effectiveSha = if isCelebi then celebiSha256 else sha256
    if CharScan.trim(effectiveUrl).isEmpty then false
    else if isCelebi then CharScan.trim(effectiveSha).length == 64
    else true

  def selectCandidateForVariant(
      includeBeta: Boolean, isCelebi: Boolean,
      hasBeta: Boolean, betaVersionCode: Int, betaApkUrl: String, betaSha256: String,
      betaCelebiApkUrl: String, betaCelebiSha256: String,
      hasStable: Boolean, stableVersionCode: Int, stableApkUrl: String, stableSha256: String,
      stableCelebiApkUrl: String, stableCelebiSha256: String
  ): OtaCandidateChoice =
    val betaOk =
      hasBeta && hasArtifactFor(isCelebi, betaApkUrl, betaSha256, betaCelebiApkUrl, betaCelebiSha256)
    val stableOk =
      hasStable && hasArtifactFor(isCelebi, stableApkUrl, stableSha256, stableCelebiApkUrl, stableCelebiSha256)
    if includeBeta && betaOk then
      if !stableOk || betaVersionCode >= stableVersionCode then OtaCandidateChoice.Beta
      else OtaCandidateChoice.Stable
    else if stableOk then OtaCandidateChoice.Stable
    else OtaCandidateChoice.None

  def isUpdateAvailableForVariant(
      currentVersionCode: Int, deviceSdkInt: Int, manifestMinSdk: Int, manifestCelebiMinSdk: Int,
      hasCandidate: Boolean, candidateVersionCode: Int, candidateChannel: String,
      candidateApkUrl: String, candidateSha256: String,
      candidateCelebiApkUrl: String, candidateCelebiSha256: String,
      candidateCelebiMinSdk: Int, candidateCommitSha: String, currentCommitSha: String,
      isCelebi: Boolean
  ): Boolean =
    if !hasCandidate then return false
    if !hasArtifactFor(isCelebi, candidateApkUrl, candidateSha256, candidateCelebiApkUrl, candidateCelebiSha256) then
      return false
    val effectiveUrl = if isCelebi then candidateCelebiApkUrl else candidateApkUrl
    if !isSafeApkDownloadUrl(effectiveUrl) then return false
    val requiredMinSdk =
      if isCelebi then
        java.lang.Math.max(java.lang.Math.max(manifestCelebiMinSdk, candidateCelebiMinSdk), CelebiMinSdk)
      else manifestMinSdk
    if requiredMinSdk > 0 && deviceSdkInt < requiredMinSdk then return false
    val candShort = shortCommitSha(candidateCommitSha)
    val curShort = shortCommitSha(currentCommitSha)
    val isBeta = CharScan.equalsIgnoreCaseAscii(candidateChannel, "beta")
    if isBeta && !candShort.isEmpty && !curShort.isEmpty && candShort == curShort then false
    else if candidateVersionCode > currentVersionCode then true
    else
      isBeta && candidateVersionCode == currentVersionCode &&
        !candShort.isEmpty && !curShort.isEmpty && candShort != curShort

  def isPackageCompatibleForInPlaceUpdate(
      installedApplicationId: String, manifestApplicationId: String
  ): Boolean =
    if CharScan.isBlank(manifestApplicationId) then true
    else installedApplicationId == manifestApplicationId

  /* ==================== Zero-Regex Changelog Formatter =================== */

  private def commitShaPrefixEnd(s: String): Int =
    val len = s.length
    if len < 8 || s.charAt(0) != '[' then return 0
    val closeIdx = s.indexOf(']', 1)
    val hexLen = closeIdx - 1
    if closeIdx < 0 || hexLen < 6 || hexLen > 12 || !CharScan.isAllAsciiHex(s, 1, closeIdx) then 0
    else CharScan.skipWhileMask(s, closeIdx + 1, len, CharScan.MaskAsciiWs)

  private def headingPrefixEnd(s: String): Int =
    val len = s.length
    var count = 0
    while count < len && count < 6 && s.charAt(count) == '#' do count += 1
    if count == 0 then 0
    else CharScan.skipWhileMask(s, count, len, CharScan.MaskAsciiWs)

  private def bulletPrefixEnd(s: String): Int =
    val len = s.length
    var pos = 0
    while pos < len do
      val c = s.charAt(pos)
      if c != '\u2022' && c != '-' && c != '*' && c != '+' then return pos
      val wsEnd = CharScan.skipWhileMask(s, pos + 1, len, CharScan.MaskAsciiWs)
      if wsEnd <= pos + 1 then return pos
      pos = wsEnd
    pos

  private def conventionalPrefixEnd(s: String): Int =
    val len = s.length
    var matchedKwLen = -1
    var k = 0
    while k < ConventionalPrefixesLower.length && matchedKwLen < 0 do
      val kw = ConventionalPrefixesLower(k)
      if len > kw.length && CharScan.regionEqualsIgnoreCase(s, 0, kw) then matchedKwLen = kw.length
      k += 1
    if matchedKwLen < 0 then return 0
    var pos = matchedKwLen
    if pos < len && s.charAt(pos) == '(' then
      val closeParen = s.indexOf(')', pos + 1)
      if closeParen < 0 then return 0
      pos = closeParen + 1
    if pos < len && s.charAt(pos) == '!' then pos += 1
    if pos >= len || s.charAt(pos) != ':' then 0
    else CharScan.skipWhileMask(s, pos + 1, len, CharScan.MaskAsciiWs)

  private def isTechnicalDetailPrefix(s: String): Boolean =
    val len = s.length
    val baseEnd =
      if len >= 7 && CharScan.regionEqualsIgnoreCase(s, 0, "before") then 6
      else if len >= 6 && CharScan.regionEqualsIgnoreCase(s, 0, "after") then 5
      else -1
    if baseEnd < 0 then false
    else
      val pos = CharScan.skipWhileMask(s, baseEnd, len, CharScan.MaskAsciiWs)
      pos < len && s.charAt(pos) == ':'

  def stripMarkdownLine(rawLine: String): String =
    var text = CharScan.trim(rawLine)
    if text.isEmpty then return ""
    val shaEnd = commitShaPrefixEnd(text)
    if shaEnd > 0 then text = text.substring(shaEnd)
    val headEnd = headingPrefixEnd(text)
    if headEnd > 0 then text = text.substring(headEnd)
    val bulEnd = bulletPrefixEnd(text)
    if bulEnd > 0 then text = text.substring(bulEnd)
    val convEnd = conventionalPrefixEnd(text)
    if convEnd > 0 then text = text.substring(convEnd)

    val len = text.length
    val sb = new java.lang.StringBuilder(len)
    var i = 0
    var inSpace = false
    while i < len do
      val c = text.charAt(i)
      if c == '`' || c == '*' then
        i += 1
      else if c == '_' && i + 1 < len && text.charAt(i + 1) == '_' then
        i += 2
      else if CharScan.isAsciiWs(c) then
        if !inSpace then
          sb.putChar(' ')
          inSpace = true
        i += 1
      else
        sb.putChar(c)
        inSpace = false
        i += 1
    CharScan.trim(sb.toString)

  private def addChangelogLine(
      trimmed: String,
      fullLinesBuf: ArrayList[String],
      seenFull: HashSet[String],
      summaryCandidates: ArrayList[String],
      seenSummary: HashSet[String]
  ): Unit =
    if trimmed.isEmpty || trimmed == "---" then return
    val cleaned = stripMarkdownLine(trimmed)
    if cleaned.isEmpty then return
    val lowerKey = cleaned.toLowerCase(Locale.ROOT)
    if seenFull.add(lowerKey) then fullLinesBuf.addUnit(cleaned)
    val isExplicitSummary =
      trimmed.charAt(0) == '\u2022' || commitShaPrefixEnd(trimmed) > 0 || headingPrefixEnd(trimmed) > 0
    if isExplicitSummary && !isTechnicalDetailPrefix(cleaned) && seenSummary.add(lowerKey) then
      summaryCandidates.addUnit(cleaned)

  def formatChangelogForDisplay(rawChangelog: String, commitTitle: String): FormattedChangelog =
    val safeLog = CharScan.nonNull(rawChangelog)
    val fullLinesBuf = new ArrayList[String](16)
    val seenFull = new HashSet[String]()
    val summaryCandidates = new ArrayList[String](MaxSummaryBullets + 2)
    val seenSummary = new HashSet[String]()

    val len = safeLog.length
    var lineStart = 0
    while lineStart <= len do
      val nl = safeLog.indexOf('\n', lineStart)
      val rawEnd = if nl < 0 then len else nl
      val lineEnd = if rawEnd > lineStart && safeLog.charAt(rawEnd - 1) == '\r' then rawEnd - 1 else rawEnd
      addChangelogLine(CharScan.trim(safeLog.substring(lineStart, lineEnd)), fullLinesBuf, seenFull, summaryCandidates, seenSummary)
      lineStart = if nl < 0 then len + 1 else nl + 1

    if summaryCandidates.isEmpty then
      var idx = 0
      while idx < fullLinesBuf.size() && summaryCandidates.size() < MaxSummaryBullets do
        val line = fullLinesBuf.get(idx)
        if !isTechnicalDetailPrefix(line) && seenSummary.add(line.toLowerCase(Locale.ROOT)) then
          summaryCandidates.addUnit(line)
        idx += 1

    if summaryCandidates.isEmpty then
      val fallbackTitle = stripMarkdownLine(commitTitle)
      if !fallbackTitle.isEmpty then
        summaryCandidates.addUnit(fallbackTitle)
        if fullLinesBuf.isEmpty then fullLinesBuf.addUnit(fallbackTitle)

    var truncatedAny = false
    val summaryCount = java.lang.Math.min(summaryCandidates.size(), MaxSummaryBullets)
    val summaryBullets = if summaryCount == 0 then EmptyStrings else new Array[String](summaryCount)
    var si = 0
    while si < summaryCount do
      val line = summaryCandidates.get(si)
      if line.length > MaxSummaryBulletChars then
        truncatedAny = true
        summaryBullets(si) = CharScan.trimEnd(line.substring(0, MaxSummaryBulletChars - 1)) + "\u2026"
      else summaryBullets(si) = line
      si += 1

    val fullLines =
      if fullLinesBuf.isEmpty then EmptyStrings
      else fullLinesBuf.toArray(new Array[String](fullLinesBuf.size()))
    new FormattedChangelog(summaryBullets, fullLines, fullLines.length > summaryBullets.length || truncatedAny)

  /* ==================== Download Resume State Machine ==================== */

  def evaluatePreDownloadPart(
      resumeFromPart: Boolean, forceRedownload: Boolean, partExists: Boolean,
      partLen: Long, expectedTotalBytes: Long,
      partHasValidZipMagic: Boolean, partSha256Matches: Boolean
  ): PreDownloadPartAction =
    if !resumeFromPart || forceRedownload || !partExists || !partHasValidZipMagic then
      PreDownloadPartAction.DeleteAndStartFresh
    else if expectedTotalBytes > 0L && partLen == expectedTotalBytes && partLen >= MinPromotableApkBytes then
      if partSha256Matches then PreDownloadPartAction.PromotePart
      else PreDownloadPartAction.DeleteAndStartFresh
    else
      val withinRange =
        if expectedTotalBytes > 4L then partLen >= 4L && partLen < expectedTotalBytes
        else partLen >= 4L
      if withinRange then PreDownloadPartAction.ResumeFrom(partLen)
      else PreDownloadPartAction.DeleteAndStartFresh

  def evaluateDownloadResumeResponse(
      httpCode: Int, resumeOffset: Long, retriedAfter416: Boolean,
      finalUrlIsHttps: Boolean, finalUrlScheme: String, finalUrlHost: String,
      contentTypeHeader: String, contentRangeHeader: String, responseContentLength: Long,
      partFileLen: Long, expectedTotalBytes: Long,
      partHasValidZipMagic: Boolean, partSha256Matches: Boolean
  ): DownloadResumeDecision =
    if !finalUrlIsHttps || !isAllowedOtaHost(finalUrlHost) then
      return DownloadResumeDecision.RejectError(
        s"Blocked insecure or untrusted APK redirect (${CharScan.nonNull(finalUrlScheme)}://${CharScan.nonNull(finalUrlHost)})",
        deletePartFile = false
      )
    if httpCode == 416 && resumeOffset > 0L && !retriedAfter416 then
      val sizeMatches = expectedTotalBytes <= 0L || partFileLen == expectedTotalBytes
      if partFileLen >= MinPromotableApkBytes && sizeMatches && partHasValidZipMagic && partSha256Matches then
        return DownloadResumeDecision.PromoteExistingPart
      return DownloadResumeDecision.RestartFromZeroAfter416
    if httpCode < 200 || httpCode >= 300 then
      return DownloadResumeDecision.RejectError(formatHttpErrorMessage(httpCode, false), false)
    if !isAcceptableApkContentType(contentTypeHeader) then
      val ctLabel = if CharScan.isBlank(contentTypeHeader) then "unknown" else contentTypeHeader
      return DownloadResumeDecision.RejectError(s"Unexpected response type ($ctLabel)", false)
    if resumeOffset > 0L && httpCode == 206 then
      val cr = CharScan.trim(contentRangeHeader)
      val expectedPrefix = s"bytes $resumeOffset-"
      if !cr.isEmpty && !CharScan.startsWithIgnoreCaseAscii(cr, expectedPrefix) then
        return DownloadResumeDecision.RejectError(s"Server returned unexpected partial range ($cr)", true)
      val total = if responseContentLength > 0L then resumeOffset + responseContentLength else -1L
      DownloadResumeDecision.ResumeAppend(resumeOffset, total)
    else
      DownloadResumeDecision.StartFresh(responseContentLength)
