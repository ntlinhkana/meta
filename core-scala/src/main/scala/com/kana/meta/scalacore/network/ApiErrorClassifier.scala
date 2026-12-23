package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, MutExt, SoaGuards}
import DomainTypes.DurationMs
import MutExt.*
import SoaGuards.EmptyStrings
import java.util.{ArrayList, HashSet}
import scala.annotation.switch

/*
 * Closed JVM enum matching every subtype of MetaApiError (plus NotFound).
 * Ordinals: 0=Network, 1=CloudflareChallenge, 2=Unauthorized, 3=ForbiddenCaptcha,
 * 4=ForbiddenBusiness, 5=ValidationError, 6=BadRequest, 7=Conflict,
 * 8=RateLimited, 9=FeatureDisabled, 10=ServerError, 11=NotFound.
 */
enum ApiErrorKind extends java.lang.Enum[ApiErrorKind]:
  case Network, CloudflareChallenge, Unauthorized, ForbiddenCaptcha,
    ForbiddenBusiness, ValidationError, BadRequest, Conflict,
    RateLimited, FeatureDisabled, ServerError, NotFound

final class LiveDetailField(val leafField: String, val message: String)

final class ClassifiedApiError(
    val kind: ApiErrorKind,
    val statusCode: Int,
    val userMessage: String,
    val captchaPublicKey: String = "",
    val retryAfterSeconds: Int = -1,
    val isLocalSynthetic: Boolean = false,
    val fieldErrorKeys: Array[String] = EmptyStrings,
    val fieldErrorValues: Array[String] = EmptyStrings,
    val rawDetails: Array[String] = EmptyStrings
)

/*
 * Pure zero-regex, zero-Predef HTTP/API error classifier, RFC 9110 HTTP-date
 * and decimal Retry-After parser, and Cloudflare challenge detector matching
 * ApiErrorParser.kt with 100% parity.
 */
object ApiErrorClassifier:

  val DefaultCloudflareMessage: String =
    "Security check required. Complete verification to continue."

  private inline def parseFixedDigits(s: String, start: Int, count: Int): Int =
    CharScan.parseUnsignedIntRange(s, start, start + count, count, count)

  private def toStringArray(list: ArrayList[String]): Array[String] =
    if list.isEmpty then EmptyStrings
    else list.toArray(new Array[String](list.size()))

  /* ==================== RFC 9110 Retry-After Parser ====================== */

  def parseRetryAfterSeconds(header: String, nowEpochMs: Long): Int =
    val trimmed = CharScan.trim(header)
    if trimmed.isEmpty then return -1
    val asInt = parseStrictSignedInt(trimmed)
    if asInt != Long.MinValue then
      return if asInt > 0L then asInt.toInt else -1
    val asDouble = parseRetryAfterDouble(trimmed)
    if asDouble > 0 then return asDouble
    val targetMillis = parseHttpDateEpochMsTrimmed(trimmed)
    if targetMillis == Long.MinValue then -1
    else
      val deltaMs = targetMillis - nowEpochMs
      if deltaMs <= 0L then -1
      else DurationMs(deltaMs).toSecondsCeilAtLeastOne

  private def parseRetryAfterDouble(s: String): Int =
    if !isKotlinDecimalFloatSyntax(s) then -1
    else
      try
        val secs = java.lang.Double.parseDouble(s)
        if !java.lang.Double.isFinite(secs) || secs <= 0.0 then -1
        else
          val rounded = java.lang.Math.ceil(secs)
          if rounded > Int.MaxValue.toDouble then Int.MaxValue
          else java.lang.Math.max(1, rounded.toInt)
      catch case _: NumberFormatException => -1

  private def parseStrictSignedInt(s: String): Long =
    val len = s.length
    if len == 0 || len > 11 then return Long.MinValue
    val first = s.charAt(0)
    val neg = first == '-'
    val start = if neg || first == '+' then 1 else 0
    val mag = CharScan.parseUnsignedLongRange(s, start, len)
    if mag < 0L then Long.MinValue
    else if neg then
      val v = -mag
      if v < Int.MinValue.toLong then Long.MinValue else v
    else if mag > Int.MaxValue.toLong then Long.MinValue
    else mag

  private def isKotlinDecimalFloatSyntax(s: String): Boolean =
    val len = s.length
    if len == 0 then return false
    val first = s.charAt(0)
    var i = if first == '+' || first == '-' then 1 else 0
    val intStart = i
    i = CharScan.scanAsciiDigitsEnd(s, i, len)
    val intDigits = i - intStart
    var fracDigits = 0
    if i < len && s.charAt(i) == '.' then
      val fracStart = i + 1
      i = CharScan.scanAsciiDigitsEnd(s, fracStart, len)
      fracDigits = i - fracStart
    if intDigits == 0 && fracDigits == 0 then false
    else if i == len then true
    else
      val expCh = s.charAt(i)
      if expCh != 'e' && expCh != 'E' then false
      else
        i += 1
        if i < len && (s.charAt(i) == '+' || s.charAt(i) == '-') then i += 1
        val expStart = i
        i = CharScan.scanAsciiDigitsEnd(s, i, len)
        i > expStart && i == len

  private final val WdaySun = ('s'.toInt << 16) | ('u'.toInt << 8) | 'n'.toInt
  private final val WdayMon = ('m'.toInt << 16) | ('o'.toInt << 8) | 'n'.toInt
  private final val WdayTue = ('t'.toInt << 16) | ('u'.toInt << 8) | 'e'.toInt
  private final val WdayWed = ('w'.toInt << 16) | ('e'.toInt << 8) | 'd'.toInt
  private final val WdayThu = ('t'.toInt << 16) | ('h'.toInt << 8) | 'u'.toInt
  private final val WdayFri = ('f'.toInt << 16) | ('r'.toInt << 8) | 'i'.toInt
  private final val WdaySat = ('s'.toInt << 16) | ('a'.toInt << 8) | 't'.toInt

  private final val MonJan = ('j'.toInt << 16) | ('a'.toInt << 8) | 'n'.toInt
  private final val MonFeb = ('f'.toInt << 16) | ('e'.toInt << 8) | 'b'.toInt
  private final val MonMar = ('m'.toInt << 16) | ('a'.toInt << 8) | 'r'.toInt
  private final val MonApr = ('a'.toInt << 16) | ('p'.toInt << 8) | 'r'.toInt
  private final val MonMay = ('m'.toInt << 16) | ('a'.toInt << 8) | 'y'.toInt
  private final val MonJun = ('j'.toInt << 16) | ('u'.toInt << 8) | 'n'.toInt
  private final val MonJul = ('j'.toInt << 16) | ('u'.toInt << 8) | 'l'.toInt
  private final val MonAug = ('a'.toInt << 16) | ('u'.toInt << 8) | 'g'.toInt
  private final val MonSep = ('s'.toInt << 16) | ('e'.toInt << 8) | 'p'.toInt
  private final val MonOct = ('o'.toInt << 16) | ('c'.toInt << 8) | 't'.toInt
  private final val MonNov = ('n'.toInt << 16) | ('o'.toInt << 8) | 'v'.toInt
  private final val MonDec = ('d'.toInt << 16) | ('e'.toInt << 8) | 'c'.toInt

  private def parseWeekdayShort(s: String, offset: Int): Int =
    (CharScan.pack3AsciiLowerAt(s, offset): @switch) match
      case WdaySun => 0
      case WdayMon => 1
      case WdayTue => 2
      case WdayWed => 3
      case WdayThu => 4
      case WdayFri => 5
      case WdaySat => 6
      case _       => -1

  private def parseWeekdayLong(s: String, start: Int, end: Int): Int =
    s.substring(start, end) match
      case "Sunday"    => 0
      case "Monday"    => 1
      case "Tuesday"   => 2
      case "Wednesday" => 3
      case "Thursday"  => 4
      case "Friday"    => 5
      case "Saturday"  => 6
      case _           => -1

  private def parseMonthShort(s: String, offset: Int): Int =
    (CharScan.pack3AsciiLowerAt(s, offset): @switch) match
      case MonJan => 1
      case MonFeb => 2
      case MonMar => 3
      case MonApr => 4
      case MonMay => 5
      case MonJun => 6
      case MonJul => 7
      case MonAug => 8
      case MonSep => 9
      case MonOct => 10
      case MonNov => 11
      case MonDec => 12
      case _      => -1

  private def daysInMonth(year: Int, month: Int): Int =
    (month: @switch) match
      case 1 | 3 | 5 | 7 | 8 | 10 | 12 => 31
      case 4 | 6 | 9 | 11              => 30
      case 2                           => if (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0) then 29 else 28
      case _                           => 0

  /* Howard Hinnant civil-date -> days since 1970-01-01 */
  private def daysFromCivil(year: Int, month: Int, day: Int): Long =
    val yr = if month <= 2 then year - 1 else year
    val era = if yr >= 0 then yr / 400 else (yr - 399) / 400
    val yoe = yr - era * 400
    val mAdj = if month > 2 then month - 3 else month + 9
    val doy = (153 * mAdj + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    era.toLong * 146097L + doe.toLong - 719468L

  private def parseRfc1123ZoneOffsetSeconds(zone: String): Long =
    zone match
      case "GMT" | "UT" | "UTC" => 0L
      case "EST" | "CDT"        => -5L * 3600L
      case "EDT"                => -4L * 3600L
      case "CST" | "MDT"        => -6L * 3600L
      case "MST" | "PDT"        => -7L * 3600L
      case "PST"                => -8L * 3600L
      case _ =>
        if zone.length != 5 then return Long.MinValue
        val signChar = zone.charAt(0)
        if signChar != '+' && signChar != '-' then return Long.MinValue
        val hh = parseFixedDigits(zone, 1, 2)
        val mm = parseFixedDigits(zone, 3, 2)
        if hh < 0 || hh > 18 || mm < 0 || mm > 59 || (hh == 18 && mm > 0) then Long.MinValue
        else
          val sign = if signChar == '-' then -1L else 1L
          sign * (hh.toLong * 3600L + mm.toLong * 60L)

  private def toEpochMs(
      expectedDow: Int, year: Int, month: Int, day: Int,
      hour: Int, minute: Int, second: Int, zoneOffsetSec: Long
  ): Long =
    if month < 1 || month > 12 || day < 1 || day > daysInMonth(year, month) then return Long.MinValue
    if hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59 then
      return Long.MinValue
    val epochDays = daysFromCivil(year, month, day)
    val actualDow = (((epochDays + 4L) % 7L) + 7L) % 7L
    if expectedDow >= 0 && actualDow.toInt != expectedDow then return Long.MinValue
    val totalSec =
      epochDays * 86400L + hour.toLong * 3600L + minute.toLong * 60L + second.toLong - zoneOffsetSec
    totalSec * 1000L

  private def parseHmsPacked(s: String, pos: Int): Int =
    if s.charAt(pos + 2) != ':' || s.charAt(pos + 5) != ':' then return -1
    val hour = parseFixedDigits(s, pos, 2)
    val minute = parseFixedDigits(s, pos + 3, 2)
    val second = parseFixedDigits(s, pos + 6, 2)
    if (hour | minute | second) < 0 then -1
    else (hour << 16) | (minute << 8) | second

  /*
   * Parses RFC 1123 / IMF-fixdate (primary), RFC 850, and ANSI C asctime()
   * HTTP-date strings per RFC 9110 §5.6.7 with zero Regex and zero exceptions.
   * Returns Long.MinValue when unparseable.
   */
  def parseHttpDateEpochMs(raw: String): Long =
    parseHttpDateEpochMsTrimmed(CharScan.trim(raw))

  private def parseHttpDateEpochMsTrimmed(s: String): Long =
    if s.length < 18 then return Long.MinValue
    val rfc1123 = parseRfc1123Date(s)
    if rfc1123 != Long.MinValue then return rfc1123
    val rfc850 = parseRfc850Date(s)
    if rfc850 != Long.MinValue then return rfc850
    parseAsctimeDate(s)

  private def parseRfc1123Date(s: String): Long =
    val len = s.length
    var pos = 0
    var expectedDow = -1
    val commaIdx = s.indexOf(',')
    if commaIdx >= 0 then
      if commaIdx != 3 || commaIdx + 2 > len || s.charAt(4) != ' ' then return Long.MinValue
      expectedDow = parseWeekdayShort(s, 0)
      if expectedDow < 0 then return Long.MinValue
      pos = 5

    val dayEnd = CharScan.scanAsciiDigitsEnd(s, pos, java.lang.Math.min(pos + 2, len))
    val dayLen = dayEnd - pos
    if dayLen < 1 || dayEnd >= len || s.charAt(dayEnd) != ' ' then return Long.MinValue
    val day = parseFixedDigits(s, pos, dayLen)
    pos = dayEnd + 1

    if pos + 4 > len || s.charAt(pos + 3) != ' ' then return Long.MinValue
    val month = parseMonthShort(s, pos)
    if month < 0 then return Long.MinValue
    pos += 4

    if pos + 5 > len || s.charAt(pos + 4) != ' ' then return Long.MinValue
    val year = parseFixedDigits(s, pos, 4)
    if year < 0 then return Long.MinValue
    pos += 5

    if pos + 5 > len || s.charAt(pos + 2) != ':' then return Long.MinValue
    val hour = parseFixedDigits(s, pos, 2)
    val minute = parseFixedDigits(s, pos + 3, 2)
    if (hour | minute) < 0 then return Long.MinValue
    pos += 5

    var second = 0
    if pos < len && s.charAt(pos) == ':' then
      second = parseFixedDigits(s, pos + 1, 2)
      if second < 0 then return Long.MinValue
      pos += 3

    if pos >= len || s.charAt(pos) != ' ' then return Long.MinValue
    val offsetSec = parseRfc1123ZoneOffsetSeconds(s.substring(pos + 1))
    if offsetSec == Long.MinValue then Long.MinValue
    else toEpochMs(expectedDow, year, month, day, hour, minute, second, offsetSec)

  private def parseRfc850Date(s: String): Long =
    val len = s.length
    val commaIdx = s.indexOf(',')
    if commaIdx < 6 || commaIdx + 24 != len || s.charAt(commaIdx + 1) != ' ' then
      return Long.MinValue
    val expectedDow = parseWeekdayLong(s, 0, commaIdx)
    if expectedDow < 0 then return Long.MinValue
    val p = commaIdx + 2
    if s.charAt(p + 2) != '-' || s.charAt(p + 6) != '-' ||
      s.charAt(p + 9) != ' ' || s.charAt(p + 18) != ' ' ||
      !s.regionMatches(p + 19, "GMT", 0, 3)
    then return Long.MinValue
    val day = parseFixedDigits(s, p, 2)
    val month = parseMonthShort(s, p + 3)
    val yy = parseFixedDigits(s, p + 7, 2)
    val hms = parseHmsPacked(s, p + 10)
    if (day | month | yy | hms) < 0 then return Long.MinValue
    val year = if yy >= 70 then 1900 + yy else 2000 + yy
    toEpochMs(expectedDow, year, month, day, (hms >>> 16) & 0xff, (hms >>> 8) & 0xff, hms & 0xff, 0L)

  private def parseAsctimeDate(s: String): Long =
    if s.length != 24 || s.charAt(3) != ' ' || s.charAt(7) != ' ' ||
      s.charAt(10) != ' ' || s.charAt(19) != ' '
    then return Long.MinValue
    val expectedDow = parseWeekdayShort(s, 0)
    val month = parseMonthShort(s, 4)
    val day =
      if s.charAt(8) == ' ' then parseFixedDigits(s, 9, 1)
      else parseFixedDigits(s, 8, 2)
    val hms = parseHmsPacked(s, 11)
    val year = parseFixedDigits(s, 20, 4)
    if (expectedDow | month | day | hms | year) < 0 then Long.MinValue
    else toEpochMs(expectedDow, year, month, day, (hms >>> 16) & 0xff, (hms >>> 8) & 0xff, hms & 0xff, 0L)

  /* ==================== Live Detail Field Scanner ======================== */

  /*
   * Zero-regex replacement for:
   * LIVE_DETAIL_FIELD_REGEX = Regex("^(?:body|query|path)\\s*->\\s*([^:]+):\\s*(.+)$")
   */
  def parseLiveDetailField(detail: String): LiveDetailField =
    if detail == null || detail.isEmpty then return null
    val entry = CharScan.trim(detail)
    val len = entry.length
    val prefixLen =
      if entry.startsWith("body") then 4
      else if entry.startsWith("query") then 5
      else if entry.startsWith("path") then 4
      else -1
    if prefixLen < 0 then return null
    var pos = CharScan.skipWhileMask(entry, prefixLen, len, CharScan.MaskAsciiWs)
    if pos + 2 > len || entry.charAt(pos) != '-' || entry.charAt(pos + 1) != '>' then return null
    pos = CharScan.skipWhileMask(entry, pos + 2, len, CharScan.MaskAsciiWs)
    val colonIdx = entry.indexOf(':', pos)
    if colonIdx <= pos then return null
    val msgStart = CharScan.skipWhileMask(entry, colonIdx + 1, len, CharScan.MaskAsciiWs)
    if msgStart >= len || entry.indexOf('\n', msgStart) >= 0 || entry.indexOf('\r', msgStart) >= 0 then
      return null
    val fieldPath = CharScan.trim(entry.substring(pos, colonIdx))
    val lastArrow = fieldPath.lastIndexOf("->")
    val leafField =
      if lastArrow >= 0 then CharScan.trim(fieldPath.substring(lastArrow + 2))
      else fieldPath
    val msg = CharScan.trim(entry.substring(msgStart))
    if !leafField.isEmpty && !msg.isEmpty then new LiveDetailField(leafField, msg)
    else null

  /* ==================== Cloudflare Challenge Detector ==================== */

  def isCloudflareManagedChallenge(
      statusCode: Int, contentType: String, cfMitigatedHeader: String, bodyPreview: String
  ): Boolean =
    if CharScan.equalsIgnoreCaseAscii(CharScan.trim(cfMitigatedHeader), "challenge") then true
    else if statusCode != 403 && statusCode != 503 then false
    else if contentType != null && CharScan.containsIgnoreCaseAscii(contentType, "application/json") then false
    else
      val preview = CharScan.nonNull(bodyPreview)
      val firstNonWs = CharScan.skipWhitespace(preview, 0, preview.length)
      if firstNonWs < preview.length &&
        (preview.charAt(firstNonWs) == '{' || preview.charAt(firstNonWs) == '[')
      then false
      else
        val snippet = CharScan.takeStr(preview, 4096)
        CharScan.containsIgnoreCaseAscii(snippet, "just a moment") ||
          CharScan.containsIgnoreCaseAscii(snippet, "cf-challenge") ||
          CharScan.containsIgnoreCaseAscii(snippet, "/cdn-cgi/challenge-platform/") ||
          CharScan.containsIgnoreCaseAscii(snippet, "attention required! | cloudflare")

  /* ==================== HTTP Error Classifier ============================ */

  def formatWaitDuration(seconds: Int): String =
    val secsLong = seconds.toLong
    if secsLong >= 3600L then s"${(secsLong + 1799L) / 3600L}h"
    else if secsLong >= 60L then s"${(secsLong + 29L) / 60L}m"
    else s"${seconds}s"

  def classifyHttpError(
      statusCode: Int, contentType: String, cfMitigatedHeader: String, retryAfterHeader: String,
      bodyPreview: String, hasJsonObject: Boolean, serverErrorText: String, captchaRequired: Boolean,
      captchaPublicKey: String, badRequestDetails: IArray[String], fastApiDetailFields: IArray[String],
      fastApiDetailMessages: IArray[String], nowEpochMs: Long
  ): ClassifiedApiError =
    if isCloudflareManagedChallenge(statusCode, contentType, cfMitigatedHeader, bodyPreview) then
      return new ClassifiedApiError(ApiErrorKind.CloudflareChallenge, statusCode, DefaultCloudflareMessage)
    val cleanErr = CharScan.trim(serverErrorText)
    (statusCode: @switch) match
      case 400 =>
        classifyBadRequestOrValidation(badRequestDetails, cleanErr)
      case 401 =>
        val msg = if !cleanErr.isEmpty then cleanErr else "Authentication required. Please sign in again."
        new ClassifiedApiError(ApiErrorKind.Unauthorized, 401, msg)
      case 403 =>
        classifyForbidden(hasJsonObject, captchaRequired, captchaPublicKey, cleanErr)
      case 409 =>
        val msg = if !cleanErr.isEmpty then cleanErr else "This username or email is already registered."
        new ClassifiedApiError(ApiErrorKind.Conflict, 409, msg)
      case 422 =>
        classifyFastApi422(fastApiDetailFields, fastApiDetailMessages, cleanErr)
      case 429 =>
        val secs = parseRetryAfterSeconds(retryAfterHeader, nowEpochMs)
        val baseMsg = if !cleanErr.isEmpty then cleanErr else "Rate limit exceeded"
        val userMsg =
          if secs > 0 then s"$baseMsg \u2014 please wait ${formatWaitDuration(secs)} and try again."
          else s"$baseMsg \u2014 please wait a moment and try again."
        new ClassifiedApiError(ApiErrorKind.RateLimited, 429, userMsg, retryAfterSeconds = secs)
      case 503 =>
        if hasJsonObject && !cleanErr.isEmpty then
          new ClassifiedApiError(ApiErrorKind.FeatureDisabled, 503, cleanErr)
        else
          new ClassifiedApiError(ApiErrorKind.ServerError, 503, "Service temporarily unavailable (HTTP 503).")
      case _ =>
        val msg = if !cleanErr.isEmpty then cleanErr else s"Request failed with HTTP $statusCode."
        new ClassifiedApiError(ApiErrorKind.ServerError, statusCode, msg)

  private def classifyBadRequestOrValidation(
      details: IArray[String], serverErrorText: String
  ): ClassifiedApiError =
    if details.length == 0 then
      val msg = if !serverErrorText.isEmpty then serverErrorText else "Invalid request (HTTP 400)."
      return new ClassifiedApiError(ApiErrorKind.BadRequest, 400, msg)
    val rawDetailsBuf = new ArrayList[String](details.length)
    val keysBuf = new ArrayList[String](details.length)
    val valsBuf = new ArrayList[String](details.length)
    val seenKeys = new HashSet[String]()
    var i = 0
    while i < details.length do
      val entry = CharScan.trim(details(i))
      if !entry.isEmpty then
        rawDetailsBuf.addUnit(entry)
        val parsed = parseLiveDetailField(entry)
        if parsed != null && seenKeys.add(parsed.leafField) then
          keysBuf.addUnit(parsed.leafField)
          valsBuf.addUnit(parsed.message)
      i += 1
    val summary =
      if rawDetailsBuf.size() == 1 then
        if !valsBuf.isEmpty then valsBuf.get(0) else rawDetailsBuf.get(0)
      else if !serverErrorText.isEmpty then serverErrorText
      else "Please check the highlighted fields."
    new ClassifiedApiError(
      kind = ApiErrorKind.ValidationError,
      statusCode = 400,
      userMessage = summary,
      fieldErrorKeys = toStringArray(keysBuf),
      fieldErrorValues = toStringArray(valsBuf),
      rawDetails = toStringArray(rawDetailsBuf)
    )

  private def classifyForbidden(
      hasJsonObject: Boolean, captchaRequired: Boolean, captchaPublicKey: String, serverErrorText: String
  ): ClassifiedApiError =
    val cleanKey = CharScan.trim(captchaPublicKey)
    if hasJsonObject && captchaRequired && !cleanKey.isEmpty then
      val msg =
        if !serverErrorText.isEmpty then serverErrorText
        else "Verification required to complete this action."
      new ClassifiedApiError(ApiErrorKind.ForbiddenCaptcha, 403, msg, captchaPublicKey = cleanKey)
    else
      val msg =
        if !serverErrorText.isEmpty then serverErrorText
        else "This action is not permitted for your account (HTTP 403)."
      new ClassifiedApiError(ApiErrorKind.ForbiddenBusiness, 403, msg)

  private def classifyFastApi422(
      fields: IArray[String], messages: IArray[String], serverErrorText: String
  ): ClassifiedApiError =
    val n = java.lang.Math.min(fields.length, messages.length)
    val rawDetailsBuf = new ArrayList[String](n)
    val keysBuf = new ArrayList[String](n)
    val valsBuf = new ArrayList[String](n)
    val seenKeys = new HashSet[String]()
    var i = 0
    while i < n do
      val fieldName = CharScan.trim(fields(i))
      val msg = CharScan.trim(messages(i))
      if !fieldName.isEmpty && !msg.isEmpty then
        rawDetailsBuf.addUnit(s"$fieldName: $msg")
        if seenKeys.add(fieldName) then
          keysBuf.addUnit(fieldName)
          valsBuf.addUnit(msg)
      else if !msg.isEmpty then
        rawDetailsBuf.addUnit(msg)
      i += 1
    val summary =
      if !valsBuf.isEmpty then valsBuf.get(0)
      else if !rawDetailsBuf.isEmpty then rawDetailsBuf.get(0)
      else if !serverErrorText.isEmpty then serverErrorText
      else "Validation failed (HTTP 422)."
    new ClassifiedApiError(
      kind = ApiErrorKind.ValidationError,
      statusCode = 422,
      userMessage = summary,
      fieldErrorKeys = toStringArray(keysBuf),
      fieldErrorValues = toStringArray(valsBuf),
      rawDetails = toStringArray(rawDetailsBuf)
    )

/*
 * Pure Turnstile WebView error policy matching TurnstileWebViewErrorPolicy in
 * ApiErrorParser.kt.
 */
object TurnstileWebViewErrorCore:
  private val TurnstileBootstrapScript: String =
    "challenges.cloudflare.com/turnstile/v0/api.js"

  def isFatalHttpError(url: String, isForMainFrame: Boolean, statusCode: Int): Boolean =
    statusCode >= 400 && isFatalResourceError(url, isForMainFrame)

  def isFatalResourceError(url: String, isForMainFrame: Boolean): Boolean =
    val normalized = CharScan.trimLowerRoot(url)
    if normalized.contains("/cdn-cgi/challenge-platform/") ||
      normalized.contains("/pat/") ||
      normalized.endsWith("/favicon.ico")
    then false
    else isForMainFrame || normalized.contains(TurnstileBootstrapScript)
