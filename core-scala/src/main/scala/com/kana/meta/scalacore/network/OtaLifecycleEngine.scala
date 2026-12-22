package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.CharScan
import java.util.Locale
import scala.collection.mutable.{ArrayBuffer, HashSet}

/*
 * Closed ADT for OTA release channel candidate selection.
 * 0=None, 1=Stable, 2=Beta.
 */
enum OtaCandidateChoice(val ord: Int) derives CanEqual:
  case None extends OtaCandidateChoice(0)
  case Stable extends OtaCandidateChoice(1)
  case Beta extends OtaCandidateChoice(2)

/*
 * Closed ADT for HTTP 200 / 206 / 416 APK download resume/restart transitions
 * matching AppUpdateManager.kt.
 * 0=StartFresh, 1=ResumeAppend, 2=PromoteExistingPart,
 * 3=RestartFromZeroAfter416, 4=RejectError.
 */
enum DownloadResumeDecision(val ord: Int) derives CanEqual:
  case StartFresh(expectedTotalBytes: Long) extends DownloadResumeDecision(0)
  case ResumeAppend(resumeOffset: Long, expectedTotalBytes: Long) extends DownloadResumeDecision(1)
  case PromoteExistingPart extends DownloadResumeDecision(2)
  case RestartFromZeroAfter416 extends DownloadResumeDecision(3)
  case RejectError(errorMessage: String, deletePartFile: Boolean) extends DownloadResumeDecision(4)

/*
 * Closed ADT for pre-request inspection of an existing `.resume.part` file.
 * 0=PromotePart, 1=ResumeFrom, 2=DeleteAndStartFresh.
 */
enum PreDownloadPartAction(val ord: Int) derives CanEqual:
  case PromotePart extends PreDownloadPartAction(0)
  case ResumeFrom(resumeOffset: Long) extends PreDownloadPartAction(1)
  case DeleteAndStartFresh extends PreDownloadPartAction(2)

final case class FormattedChangelog(
    summaryBullets: Array[String],
    fullLines: Array[String],
    hasMoreDetails: Boolean
)

/*
 * Pure zero-regex, zero-org.json OTA update policy and download resume engine
 * matching OtaUpdatePolicy.kt and AppUpdateManager.kt with 100% behavioral parity.
 */
object OtaLifecycleEngine:

  val DefaultManifestUrl: String =
    "https://raw.githubusercontent.com/ntlinhkana/meta/main/update.json"
  val VersionCodeBase: Int = 100_000
  val VersionCodeMinorStep: Int = 10_000
  val MinPromotableApkBytes: Long = 100_000L
  val MaxSummaryBullets: Int = 5
  val MaxSummaryBulletChars: Int = 150
  final val CelebiMinSdk: Int = 34

  private val AllowedOtaHosts: Set[String] = Set(
    "github.com",
    "raw.githubusercontent.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com"
  )

  private val RejectedApkContentTypes: IArray[String] = IArray(
    "text/html",
    "text/plain",
    "text/xml",
    "application/json",
    "application/xml",
    "application/xhtml+xml"
  )

  private val ConventionalPrefixesLower: IArray[String] = IArray(
    "feat",
    "fix",
    "perf",
    "refactor",
    "docs",
    "chore",
    "ci",
    "build",
    "style",
    "test"
  )

  private def substringBeforeChar(s: String, ch: Char): String =
    val idx = s.indexOf(ch)
    if idx < 0 then s else s.substring(0, idx)

  private def trimEndKotlin(s: String): String =
    var end = s.length
    while end > 0 && BypassRoutingFsm.isKotlinWhitespace(s.charAt(end - 1)) do end -= 1
    if end == s.length then s else s.substring(0, end)

  private def endsWithIgnoreCaseAscii(s: String, suffix: String): Boolean =
    val sLen = s.length
    val sufLen = suffix.length
    if sLen < sufLen then false
    else
      val offset = sLen - sufLen
      var i = 0
      var eq = true
      while i < sufLen && eq do
        if CharScan.toAsciiLower(s.charAt(offset + i)) != CharScan.toAsciiLower(suffix.charAt(i)) then
          eq = false
        i += 1
      eq

  private def startsWithIgnoreCaseAscii(s: String, prefix: String): Boolean =
    val pLen = prefix.length
    if s.length < pLen then false
    else
      var i = 0
      var eq = true
      while i < pLen && eq do
        if CharScan.toAsciiLower(s.charAt(i)) != CharScan.toAsciiLower(prefix.charAt(i)) then
          eq = false
        i += 1
      eq

  private def parseUnsignedIntOrDefault(s: String, start: Int, end: Int, defaultVal: Int): Int =
    val len = end - start
    if len <= 0 || len > 10 then defaultVal
    else
      var acc = 0L
      var i = start
      var ok = true
      while i < end && ok do
        val c = s.charAt(i)
        if !CharScan.isAsciiDigit(c) then ok = false
        else
          acc = acc * 10L + (c - '0').toLong
          if acc > Int.MaxValue.toLong then ok = false
        i += 1
      if ok then acc.toInt else defaultVal

  private def isAllAsciiDigits(s: String, start: Int, end: Int): Boolean =
    if end <= start then false
    else
      var i = start
      var ok = true
      while i < end && ok do
        if !CharScan.isAsciiDigit(s.charAt(i)) then ok = false
        i += 1
      ok

  private def isAllAsciiHex(s: String, start: Int, end: Int): Boolean =
    if end <= start then false
    else
      var i = start
      var ok = true
      while i < end && ok do
        if !CharScan.isAsciiHex(s.charAt(i)) then ok = false
        i += 1
      ok

  /* ==================== Version Code & Label Rules ======================= */

  def baseCodeForVersion(versionName: String): Int =
    if versionName == null then VersionCodeBase
    else
      val clean = BypassRoutingFsm.trimKotlin(
        substringBeforeChar(substringBeforeChar(versionName, '('), '-')
      )
      val len = clean.length
      val majorEnd = CharScan.scanAsciiDigitsEnd(clean, 0, len)
      if majorEnd <= 0 || majorEnd >= len || clean.charAt(majorEnd) != '.' then VersionCodeBase
      else
        val minorStart = majorEnd + 1
        val minorEnd = CharScan.scanAsciiDigitsEnd(clean, minorStart, len)
        if minorEnd <= minorStart then VersionCodeBase
        else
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
    val trimmed = BypassRoutingFsm.trimKotlin(rawSha)
    val len = trimmed.length
    len >= 7 && len <= 40 && isAllAsciiHex(trimmed, 0, len)

  def shortCommitSha(rawSha: String): String =
    val trimmed = BypassRoutingFsm.trimKotlin(rawSha)
    if isValidCommitSha(trimmed) then trimmed.substring(0, 7).toLowerCase(Locale.ROOT)
    else ""

  private def stripVersionDecorators(versionName: String): String =
    val safe = if versionName == null then "" else versionName
    var clean = BypassRoutingFsm.trimKotlin(safe)
    while endsWithIgnoreCaseAscii(clean, " Beta") do
      clean = trimEndKotlin(clean.substring(0, clean.length - 5))
    clean = BypassRoutingFsm.trimKotlin(
      substringBeforeChar(substringBeforeChar(clean, '('), '-')
    )
    while endsWithIgnoreCaseAscii(clean, " Beta") do
      clean = trimEndKotlin(clean.substring(0, clean.length - 5))
    if clean.isEmpty then "1.0" else clean

  def formatDisplayVersion(versionName: String, versionCode: Int): String =
    val cleanBase = stripVersionDecorators(versionName)
    val displayBuild = extractBuildNumber(versionCode)
    if displayBuild == 0 then cleanBase else s"$cleanBase($displayBuild)"

  def formatInstalledVersionLabel(
      versionName: String,
      versionCode: Int,
      isCelebi: Boolean
  ): String =
    val cleanBase = stripVersionDecorators(versionName)
    val buildNumber = extractBuildNumber(versionCode)
    val baseLabel = if buildNumber == 0 then cleanBase else s"$cleanBase($buildNumber) Beta"
    if isCelebi then s"$baseLabel \u00B7 Celebi" else baseLabel

  def formatApkFileName(
      versionName: String,
      versionCode: Int,
      commitSha: String,
      isCelebi: Boolean = false
  ): String =
    val safeName = if versionName == null then "" else versionName
    val rawBase = BypassRoutingFsm.trimKotlin(
      substringBeforeChar(substringBeforeChar(safeName, '('), '-')
    )
    val sb = new java.lang.StringBuilder(rawBase.length)
    var i = 0
    val len = rawBase.length
    while i < len do
      val c = rawBase.charAt(i)
      if CharScan.isAsciiAlphaNum(c) || c == '.' || c == '_' || c == '-' then
        val _ = sb.append(c)
      i += 1
    val cleanBase = if sb.length == 0 then "1.0" else sb.toString
    val displayBuild = extractBuildNumber(versionCode)
    val shortSha = shortCommitSha(commitSha)
    val suffix = if isCelebi then "_Celebi" else ""
    if shortSha.nonEmpty && displayBuild == 0 then s"Meta_${cleanBase}_${shortSha}$suffix.apk"
    else if shortSha.nonEmpty then s"Meta_${cleanBase}_${displayBuild}_${shortSha}$suffix.apk"
    else if displayBuild == 0 then s"Meta_${cleanBase}$suffix.apk"
    else s"Meta_${cleanBase}_${displayBuild}$suffix.apk"

  /* ==================== Host, URL, Content-Type & Integrity ============== */

  def isAllowedOtaHost(rawHost: String): Boolean =
    val host = BypassRoutingFsm.trimKotlin(rawHost).toLowerCase(Locale.ROOT)
    host.nonEmpty && AllowedOtaHosts.contains(host)

  def isSafeApkDownloadUrl(rawUrl: String): Boolean =
    val trimmed = BypassRoutingFsm.trimKotlin(rawUrl)
    if !trimmed.startsWith("https://") then false
    else
      var i = 0
      val len = trimmed.length
      var hasInvalidChar = false
      while i < len && !hasInvalidChar do
        val c = trimmed.charAt(i)
        if BypassRoutingFsm.isKotlinWhitespace(c) || c == '(' || c == ')' then
          hasInvalidChar = true
        i += 1
      if hasInvalidChar then false
      else
        val afterScheme = trimmed.substring(8)
        val slashIdx = afterScheme.indexOf('/')
        if slashIdx <= 0 || slashIdx >= afterScheme.length - 1 then false
        else
          val host = afterScheme.substring(0, slashIdx).toLowerCase(Locale.ROOT)
          val path = afterScheme.substring(slashIdx)
          if !isAllowedOtaHost(host) then false
          else
            val cleanPath = substringBeforeChar(substringBeforeChar(path, '?'), '#')
            endsWithIgnoreCaseAscii(cleanPath, ".apk")

  def isAcceptableApkContentType(rawContentType: String): Boolean =
    if rawContentType == null then true
    else
      val normalized =
        BypassRoutingFsm.trimKotlin(substringBeforeChar(rawContentType, ';')).toLowerCase(Locale.ROOT)
      if normalized.isEmpty then true
      else
        var i = 0
        var ok = true
        while i < RejectedApkContentTypes.length && ok do
          val rej = RejectedApkContentTypes(i)
          if normalized == rej ||
            (normalized.length > rej.length &&
              normalized.startsWith(rej) &&
              normalized.charAt(rej.length) == '+')
          then ok = false
          i += 1
        ok

  def hasApkZipMagic(bytes: Array[Byte], length: Int): Boolean =
    if bytes == null || length < 4 || length > bytes.length then false
    else
      bytes(0) == 0x50.toByte &&
        bytes(1) == 0x4b.toByte &&
        bytes(2) == 0x03.toByte &&
        bytes(3) == 0x04.toByte

  def formatHttpErrorMessage(httpCode: Int, isManifest: Boolean): String =
    if isManifest && httpCode == 404 then "Update manifest not found (HTTP 404)"
    else if isManifest then s"Manifest request failed (HTTP $httpCode)"
    else if httpCode == 404 then "Update APK not found on server (HTTP 404)"
    else s"Download failed (HTTP $httpCode)"

  /* Constant-time 64-hex-char SHA-256 comparison (no early exit inside loop). */
  def isSha256Valid(expectedHex: String, actualHex: String): Boolean =
    val expected = BypassRoutingFsm.trimKotlin(expectedHex)
    val actual = BypassRoutingFsm.trimKotlin(actualHex)
    if expected.length != 64 || actual.length != 64 then false
    else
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
    val len = end - start
    if len == 4 && s.regionMatches(start, "beta", 0, 4) then true
    else
      val d1 = CharScan.scanAsciiDigitsEnd(s, start, end)
      if d1 <= start || d1 >= end || s.charAt(d1) != '.' then false
      else
        val d2 = CharScan.scanAsciiDigitsEnd(s, d1 + 1, end)
        if d2 <= d1 + 1 then false
        else if d2 == end then true
        else if s.charAt(d2) != '.' then false
        else
          val d3 = CharScan.scanAsciiDigitsEnd(s, d2 + 1, end)
          d3 > d2 + 1 && d3 == end

  /*
   * Zero-regex replacement for APK_VERSION_AND_SHA_REGEX:
   * ^Meta_(\d+\.\d+(?:\.\d+)?|beta)(?:_(\d+))?(?:_([0-9a-fA-F]{6,12}))?(?:_Celebi)?\.apk$
   */
  def isStaleCachedApk(
      fileName: String,
      currentVersionCode: Int,
      currentCommitSha: String
  ): Boolean =
    if fileName == null || !fileName.startsWith("Meta_") || !fileName.endsWith(".apk") then false
    else
      val innerStart = 5
      val innerEnd =
        if fileName.endsWith("_Celebi.apk") then fileName.length - 11
        else fileName.length - 4
      if innerEnd <= innerStart then false
      else
        val partStarts = new Array[Int](4)
        val partEnds = new Array[Int](4)
        var partCount = 0
        var cur = innerStart
        var validSplit = true
        while cur <= innerEnd && validSplit do
          val us = fileName.indexOf('_', cur)
          val segEnd = if us < 0 || us >= innerEnd then innerEnd else us
          if segEnd <= cur || partCount >= 3 then validSplit = false
          else
            partStarts(partCount) = cur
            partEnds(partCount) = segEnd
            partCount += 1
          cur = if us < 0 || us >= innerEnd then innerEnd + 1 else us + 1

        if !validSplit || partCount < 1 then false
        else if !isValidApkVersionSegment(fileName, partStarts(0), partEnds(0)) then false
        else
          var rawGroup2 = ""
          var rawGroup3 = ""
          var matched = true
          if partCount == 2 then
            val s1 = partStarts(1)
            val e1 = partEnds(1)
            val l1 = e1 - s1
            if isAllAsciiDigits(fileName, s1, e1) then
              rawGroup2 = fileName.substring(s1, e1)
            else if l1 >= 6 && l1 <= 12 && isAllAsciiHex(fileName, s1, e1) then
              rawGroup3 = fileName.substring(s1, e1)
            else matched = false
          else if partCount == 3 then
            val s1 = partStarts(1)
            val e1 = partEnds(1)
            val s2 = partStarts(2)
            val e2 = partEnds(2)
            val l2 = e2 - s2
            if isAllAsciiDigits(fileName, s1, e1) &&
              l2 >= 6 && l2 <= 12 && isAllAsciiHex(fileName, s2, e2)
            then
              rawGroup2 = fileName.substring(s1, e1)
              rawGroup3 = fileName.substring(s2, e2)
            else matched = false

          if !matched then false
          else
            val versionPart = fileName.substring(partStarts(0), partEnds(0))
            val group2IsCommitSha = rawGroup2.length >= 6 && rawGroup3.isEmpty
            val buildPart =
              if group2IsCommitSha then 0
              else parseUnsignedIntOrDefault(rawGroup2, 0, rawGroup2.length, 0)
            val fileVersionCode =
              if BypassRoutingFsm.equalsIgnoreCaseAscii(versionPart, "beta") then
                versionCodeForBuild(buildPart, "1.0")
              else versionCodeForBuild(buildPart, versionPart)
            if fileVersionCode < currentVersionCode then true
            else if fileVersionCode > currentVersionCode then false
            else
              val fileSha = if group2IsCommitSha then rawGroup2 else rawGroup3
              if fileSha.isEmpty then true
              else
                val installedShort = shortCommitSha(currentCommitSha)
                if installedShort.isEmpty then true
                else
                  val filePrefix = if fileSha.length <= 7 then fileSha else fileSha.substring(0, 7)
                  BypassRoutingFsm.equalsIgnoreCaseAscii(filePrefix, installedShort)

  def hasArtifactFor(
      isCelebi: Boolean,
      apkUrl: String,
      sha256: String,
      celebiApkUrl: String,
      celebiSha256: String
  ): Boolean =
    val effectiveUrl = if isCelebi then celebiApkUrl else apkUrl
    val effectiveSha = if isCelebi then celebiSha256 else sha256
    if BypassRoutingFsm.trimKotlin(effectiveUrl).isEmpty then false
    else if isCelebi then BypassRoutingFsm.trimKotlin(effectiveSha).length == 64
    else true

  def selectCandidate(
      includeBeta: Boolean,
      hasBeta: Boolean,
      betaVersionCode: Int,
      hasStable: Boolean,
      stableVersionCode: Int
  ): OtaCandidateChoice =
    (includeBeta, hasBeta, hasStable) match
      case (false, false | true, true)  => OtaCandidateChoice.Stable
      case (false, false | true, false) => OtaCandidateChoice.None
      case (true, false, true)          => OtaCandidateChoice.Stable
      case (true, false, false)         => OtaCandidateChoice.None
      case (true, true, false)          => OtaCandidateChoice.Beta
      case (true, true, true) =>
        if betaVersionCode >= stableVersionCode then OtaCandidateChoice.Beta
        else OtaCandidateChoice.Stable

  def selectCandidateForVariant(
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
  ): OtaCandidateChoice =
    val betaEligible =
      hasBeta && hasArtifactFor(
        isCelebi = isCelebi,
        apkUrl = betaApkUrl,
        sha256 = betaSha256,
        celebiApkUrl = betaCelebiApkUrl,
        celebiSha256 = betaCelebiSha256
      )
    val stableEligible =
      hasStable && hasArtifactFor(
        isCelebi = isCelebi,
        apkUrl = stableApkUrl,
        sha256 = stableSha256,
        celebiApkUrl = stableCelebiApkUrl,
        celebiSha256 = stableCelebiSha256
      )
    selectCandidate(
      includeBeta = includeBeta,
      hasBeta = betaEligible,
      betaVersionCode = betaVersionCode,
      hasStable = stableEligible,
      stableVersionCode = stableVersionCode
    )

  def isUpdateAvailable(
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
    if !hasCandidate then false
    else if !isSafeApkDownloadUrl(candidateApkUrl) then false
    else if manifestMinSdk > 0 && deviceSdkInt < manifestMinSdk then false
    else
      val candShort = shortCommitSha(candidateCommitSha)
      val curShort = shortCommitSha(currentCommitSha)
      val isBeta = BypassRoutingFsm.equalsIgnoreCaseAscii(candidateChannel, "beta")
      if isBeta && candShort.nonEmpty && curShort.nonEmpty && candShort == curShort then false
      else if candidateVersionCode > currentVersionCode then true
      else if isBeta &&
        candidateVersionCode == currentVersionCode &&
        candShort.nonEmpty && curShort.nonEmpty && candShort != curShort
      then true
      else false

  def isUpdateAvailableForVariant(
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
    if !hasCandidate then false
    else if !hasArtifactFor(
        isCelebi = isCelebi,
        apkUrl = candidateApkUrl,
        sha256 = candidateSha256,
        celebiApkUrl = candidateCelebiApkUrl,
        celebiSha256 = candidateCelebiSha256
      )
    then false
    else
      val effectiveUrl = if isCelebi then candidateCelebiApkUrl else candidateApkUrl
      val requiredMinSdk =
        if isCelebi then
          math.max(math.max(manifestCelebiMinSdk, candidateCelebiMinSdk), CelebiMinSdk)
        else manifestMinSdk
      isUpdateAvailable(
        currentVersionCode = currentVersionCode,
        deviceSdkInt = deviceSdkInt,
        manifestMinSdk = requiredMinSdk,
        hasCandidate = true,
        candidateVersionCode = candidateVersionCode,
        candidateChannel = candidateChannel,
        candidateApkUrl = effectiveUrl,
        candidateCommitSha = candidateCommitSha,
        currentCommitSha = currentCommitSha
      )

  def isPackageCompatibleForInPlaceUpdate(
      installedApplicationId: String,
      manifestApplicationId: String
  ): Boolean =
    if BypassRoutingFsm.isBlankKotlin(manifestApplicationId) then true
    else installedApplicationId == manifestApplicationId

  /* ==================== Zero-Regex Changelog Formatter =================== */

  private def skipRegexWs(s: String, start: Int, len: Int): Int =
    var i = start
    while i < len && ApiErrorClassifier.isRegexWhitespace(s.charAt(i)) do i += 1
    i

  private def commitShaPrefixEnd(s: String): Int =
    val len = s.length
    if len < 8 || s.charAt(0) != '[' then 0
    else
      val closeIdx = s.indexOf(']', 1)
      val hexLen = closeIdx - 1
      if closeIdx < 0 || hexLen < 6 || hexLen > 12 then 0
      else if !isAllAsciiHex(s, 1, closeIdx) then 0
      else skipRegexWs(s, closeIdx + 1, len)

  private def headingPrefixEnd(s: String): Int =
    val len = s.length
    var count = 0
    while count < len && count < 6 && s.charAt(count) == '#' do count += 1
    if count == 0 then 0
    else skipRegexWs(s, count, len)

  private def bulletPrefixEnd(s: String): Int =
    val len = s.length
    var pos = 0
    var advancing = true
    while pos < len && advancing do
      val c = s.charAt(pos)
      if c == '\u2022' || c == '-' || c == '*' || c == '+' then
        val wsEnd = skipRegexWs(s, pos + 1, len)
        if wsEnd > pos + 1 then pos = wsEnd
        else advancing = false
      else advancing = false
    pos

  private def conventionalPrefixEnd(s: String): Int =
    val len = s.length
    var matchedKwLen = -1
    var k = 0
    while k < ConventionalPrefixesLower.length && matchedKwLen < 0 do
      val kw = ConventionalPrefixesLower(k)
      if len > kw.length && CharScan.regionEqualsIgnoreCase(s, 0, kw) then
        matchedKwLen = kw.length
      k += 1
    if matchedKwLen < 0 then 0
    else
      var pos = matchedKwLen
      if pos < len && s.charAt(pos) == '(' then
        val closeParen = s.indexOf(')', pos + 1)
        if closeParen < 0 then return 0
        pos = closeParen + 1
      if pos < len && s.charAt(pos) == '!' then pos += 1
      if pos >= len || s.charAt(pos) != ':' then 0
      else skipRegexWs(s, pos + 1, len)

  private def isTechnicalDetailPrefix(s: String): Boolean =
    val len = s.length
    val baseEnd =
      if len >= 7 && CharScan.regionEqualsIgnoreCase(s, 0, "before") then 6
      else if len >= 6 && CharScan.regionEqualsIgnoreCase(s, 0, "after") then 5
      else -1
    if baseEnd < 0 then false
    else
      val pos = skipRegexWs(s, baseEnd, len)
      pos < len && s.charAt(pos) == ':'

  def stripMarkdownLine(rawLine: String): String =
    var text = BypassRoutingFsm.trimKotlin(rawLine)
    if text.isEmpty then ""
    else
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
        else if ApiErrorClassifier.isRegexWhitespace(c) then
          if !inSpace then
            val _ = sb.append(' ')
            inSpace = true
          i += 1
        else
          val _ = sb.append(c)
          inSpace = false
          i += 1
      BypassRoutingFsm.trimKotlin(sb.toString)

  def formatChangelogForDisplay(
      rawChangelog: String,
      commitTitle: String
  ): FormattedChangelog =
    val safeLog = if rawChangelog == null then "" else rawChangelog
    val fullLinesBuf = new ArrayBuffer[String](16)
    val seenFull = new HashSet[String]()
    val summaryCandidates = new ArrayBuffer[String](MaxSummaryBullets + 2)
    val seenSummary = new HashSet[String]()

    val len = safeLog.length
    var lineStart = 0
    while lineStart <= len do
      val nl = safeLog.indexOf('\n', lineStart)
      val rawLineEnd = if nl < 0 then len else nl
      val lineEnd =
        if rawLineEnd > lineStart && safeLog.charAt(rawLineEnd - 1) == '\r' then rawLineEnd - 1
        else rawLineEnd
      val trimmed = BypassRoutingFsm.trimKotlin(safeLog.substring(lineStart, lineEnd))
      if trimmed.nonEmpty && trimmed != "---" then
        val cleaned = stripMarkdownLine(trimmed)
        if cleaned.nonEmpty then
          val lowerKey = cleaned.toLowerCase(Locale.ROOT)
          if seenFull.add(lowerKey) then
            fullLinesBuf += cleaned
          val isExplicitSummaryLine =
            trimmed.charAt(0) == '\u2022' ||
              commitShaPrefixEnd(trimmed) > 0 ||
              headingPrefixEnd(trimmed) > 0
          val isTechnical = isTechnicalDetailPrefix(cleaned)
          if isExplicitSummaryLine && !isTechnical && seenSummary.add(lowerKey) then
            summaryCandidates += cleaned
      lineStart = if nl < 0 then len + 1 else nl + 1

    if summaryCandidates.isEmpty then
      var idx = 0
      while idx < fullLinesBuf.length && summaryCandidates.length < MaxSummaryBullets do
        val line = fullLinesBuf(idx)
        if !isTechnicalDetailPrefix(line) && seenSummary.add(line.toLowerCase(Locale.ROOT)) then
          summaryCandidates += line
        idx += 1

    if summaryCandidates.isEmpty then
      val fallbackTitle = stripMarkdownLine(commitTitle)
      if fallbackTitle.nonEmpty then
        summaryCandidates += fallbackTitle
        if fullLinesBuf.isEmpty then
          fullLinesBuf += fallbackTitle

    var truncatedAny = false
    val summaryCount = math.min(summaryCandidates.length, MaxSummaryBullets)
    val summaryBullets = new Array[String](summaryCount)
    var si = 0
    while si < summaryCount do
      val line = summaryCandidates(si)
      if line.length > MaxSummaryBulletChars then
        truncatedAny = true
        summaryBullets(si) = trimEndKotlin(line.substring(0, MaxSummaryBulletChars - 1)) + "\u2026"
      else
        summaryBullets(si) = line
      si += 1

    val fullLines = fullLinesBuf.toArray
    val hasMoreDetails = fullLines.length > summaryBullets.length || truncatedAny
    FormattedChangelog(
      summaryBullets = summaryBullets,
      fullLines = fullLines,
      hasMoreDetails = hasMoreDetails
    )

  /* ==================== Download Resume State Machine ==================== */

  def evaluatePreDownloadPart(
      resumeFromPart: Boolean,
      forceRedownload: Boolean,
      partExists: Boolean,
      partLen: Long,
      expectedTotalBytes: Long,
      partHasValidZipMagic: Boolean,
      partSha256Matches: Boolean
  ): PreDownloadPartAction =
    if !resumeFromPart || forceRedownload || !partExists then
      PreDownloadPartAction.DeleteAndStartFresh
    else if expectedTotalBytes > 0L &&
      partLen == expectedTotalBytes &&
      partLen >= MinPromotableApkBytes &&
      partHasValidZipMagic
    then
      if partSha256Matches then PreDownloadPartAction.PromotePart
      else PreDownloadPartAction.DeleteAndStartFresh
    else
      val withinRange =
        if expectedTotalBytes > 4L then partLen >= 4L && partLen < expectedTotalBytes
        else partLen >= 4L
      if withinRange && partHasValidZipMagic then PreDownloadPartAction.ResumeFrom(partLen)
      else PreDownloadPartAction.DeleteAndStartFresh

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
  ): DownloadResumeDecision =
    if !finalUrlIsHttps || !isAllowedOtaHost(finalUrlHost) then
      val scheme = if finalUrlScheme == null then "" else finalUrlScheme
      val host = if finalUrlHost == null then "" else finalUrlHost
      DownloadResumeDecision.RejectError(
        s"Blocked insecure or untrusted APK redirect ($scheme://$host)",
        deletePartFile = false
      )
    else if httpCode == 416 && resumeOffset > 0L && !retriedAfter416 then
      val sizeMatches = expectedTotalBytes <= 0L || partFileLen == expectedTotalBytes
      if partFileLen >= MinPromotableApkBytes && sizeMatches && partHasValidZipMagic && partSha256Matches then
        DownloadResumeDecision.PromoteExistingPart
      else
        DownloadResumeDecision.RestartFromZeroAfter416
    else if httpCode < 200 || httpCode >= 300 then
      DownloadResumeDecision.RejectError(
        formatHttpErrorMessage(httpCode, isManifest = false),
        deletePartFile = false
      )
    else if !isAcceptableApkContentType(contentTypeHeader) then
      val ctLabel =
        if BypassRoutingFsm.isBlankKotlin(contentTypeHeader) then "unknown" else contentTypeHeader
      DownloadResumeDecision.RejectError(
        s"Unexpected response type ($ctLabel)",
        deletePartFile = false
      )
    else if resumeOffset > 0L && httpCode == 206 then
      val cr = BypassRoutingFsm.trimKotlin(contentRangeHeader)
      val expectedPrefix = s"bytes $resumeOffset-"
      if cr.nonEmpty && !startsWithIgnoreCaseAscii(cr, expectedPrefix) then
        DownloadResumeDecision.RejectError(
          s"Server returned unexpected partial range ($cr)",
          deletePartFile = true
        )
      else
        val total = if responseContentLength > 0L then resumeOffset + responseContentLength else -1L
        DownloadResumeDecision.ResumeAppend(resumeOffset, total)
    else
      DownloadResumeDecision.StartFresh(responseContentLength)
