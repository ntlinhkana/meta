package com.kana.meta.scalacore.network

import com.kana.meta.scalacore.common.CharScan
import java.util.Locale
import scala.annotation.switch
import scala.collection.mutable.{ArrayBuffer, HashSet}

/*
 * Closed ADT matching every subtype of MetaApiError (plus NotFound).
 * 0=Network, 1=CloudflareChallenge, 2=Unauthorized, 3=ForbiddenCaptcha,
 * 4=ForbiddenBusiness, 5=ValidationError, 6=BadRequest, 7=Conflict,
 * 8=RateLimited, 9=FeatureDisabled, 10=ServerError, 11=NotFound.
 */
enum ApiErrorKind(val ord: Int) derives CanEqual:
  case Network extends ApiErrorKind(0)
  case CloudflareChallenge extends ApiErrorKind(1)
  case Unauthorized extends ApiErrorKind(2)
  case ForbiddenCaptcha extends ApiErrorKind(3)
  case ForbiddenBusiness extends ApiErrorKind(4)
  case ValidationError extends ApiErrorKind(5)
  case BadRequest extends ApiErrorKind(6)
  case Conflict extends ApiErrorKind(7)
  case RateLimited extends ApiErrorKind(8)
  case FeatureDisabled extends ApiErrorKind(9)
  case ServerError extends ApiErrorKind(10)
  case NotFound extends ApiErrorKind(11)

object ApiErrorKind:
  def fromOrd(ord: Int): ApiErrorKind =
    (ord: @switch) match
      case 0  => ApiErrorKind.Network
      case 1  => ApiErrorKind.CloudflareChallenge
      case 2  => ApiErrorKind.Unauthorized
      case 3  => ApiErrorKind.ForbiddenCaptcha
      case 4  => ApiErrorKind.ForbiddenBusiness
      case 5  => ApiErrorKind.ValidationError
      case 6  => ApiErrorKind.BadRequest
      case 7  => ApiErrorKind.Conflict
      case 8  => ApiErrorKind.RateLimited
      case 9  => ApiErrorKind.FeatureDisabled
      case 10 => ApiErrorKind.ServerError
      case 11 => ApiErrorKind.NotFound
      case _  => ApiErrorKind.ServerError

/*
 * Closed ADT for JVM/OkHttp transport exception categories classified by
 * ApiErrorParser.classifyThrowable.
 */
enum TransportErrorKind(val ord: Int) derives CanEqual:
  case UnknownHost extends TransportErrorKind(0)
  case SocketTimeout extends TransportErrorKind(1)
  case Ssl extends TransportErrorKind(2)
  case ConnectOrSocket extends TransportErrorKind(3)
  case Io extends TransportErrorKind(4)
  case Other extends TransportErrorKind(5)

object TransportErrorKind:
  def fromOrd(ord: Int): TransportErrorKind =
    (ord: @switch) match
      case 0 => TransportErrorKind.UnknownHost
      case 1 => TransportErrorKind.SocketTimeout
      case 2 => TransportErrorKind.Ssl
      case 3 => TransportErrorKind.ConnectOrSocket
      case 4 => TransportErrorKind.Io
      case _ => TransportErrorKind.Other

final case class LiveDetailField(leafField: String, message: String)

final case class ClassifiedApiError(
    kind: ApiErrorKind,
    statusCode: Int,
    userMessage: String,
    captchaPublicKey: String,
    retryAfterSeconds: Int,
    isLocalSynthetic: Boolean,
    fieldErrorKeys: Array[String],
    fieldErrorValues: Array[String],
    rawDetails: Array[String]
)

/*
 * Pure zero-regex, zero-org.json HTTP/API error classifier, RFC 9110 HTTP-date
 * and decimal Retry-After parser, Cloudflare challenge detector, and comment
 * count extractor matching ApiErrorParser.kt with 100% parity.
 */
object ApiErrorClassifier:

  val DefaultCloudflareMessage: String =
    "Security check required. Complete verification to continue."

  private val EmptyStrings: Array[String] = new Array[String](0)

  private[network] inline def isRegexWhitespace(c: Char): Boolean =
    c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r'

  /* ==================== RFC 9110 Retry-After Parser ====================== */

  def parseRetryAfterSeconds(header: String, nowEpochMs: Long): Option[Int] =
    val trimmed = BypassRoutingFsm.trimKotlin(header)
    if trimmed.isEmpty then Option.empty
    else
      parseStrictSignedInt(trimmed) match
        case Some(secs) =>
          if secs > 0 then Some(secs) else Option.empty
        case None =>
          parseStrictKotlinDouble(trimmed) match
            case Some(secs) =>
              if !java.lang.Double.isFinite(secs) || secs <= 0.0 then Option.empty
              else
                val rounded = math.ceil(secs)
                if rounded > Int.MaxValue.toDouble then Some(Int.MaxValue)
                else Some(math.max(1, rounded.toInt))
            case None =>
              parseHttpDateEpochMs(trimmed) match
                case Some(targetMillis) =>
                  val deltaMs = targetMillis - nowEpochMs
                  if deltaMs <= 0L then Option.empty
                  else if deltaMs >= Long.MaxValue - 999L then Some(Int.MaxValue)
                  else
                    val deltaSeconds = (deltaMs + 999L) / 1000L
                    val clamped =
                      if deltaSeconds >= Int.MaxValue.toLong then Int.MaxValue
                      else if deltaSeconds <= 1L then 1
                      else deltaSeconds.toInt
                    Some(clamped)
                case None =>
                  Option.empty

  private def parseStrictSignedInt(s: String): Option[Int] =
    val len = s.length
    if len == 0 || len > 11 then Option.empty
    else
      var i = 0
      var neg = false
      val first = s.charAt(0)
      if first == '-' then
        neg = true
        i = 1
      else if first == '+' then
        i = 1
      if i >= len then Option.empty
      else
        var acc = 0L
        var ok = true
        while i < len && ok do
          val c = s.charAt(i)
          if !CharScan.isAsciiDigit(c) then ok = false
          else
            acc = acc * 10L + (c - '0').toLong
            if acc > 2147483648L then ok = false
          i += 1
        if !ok then Option.empty
        else if neg then
          val v = -acc
          if v < Int.MinValue.toLong then Option.empty else Some(v.toInt)
        else if acc > Int.MaxValue.toLong then Option.empty
        else Some(acc.toInt)

  private def isKotlinDecimalFloatSyntax(s: String): Boolean =
    val len = s.length
    if len == 0 then false
    else
      var i = 0
      val first = s.charAt(0)
      if first == '+' || first == '-' then i = 1
      var intDigits = 0
      while i < len && CharScan.isAsciiDigit(s.charAt(i)) do
        intDigits += 1
        i += 1
      var fracDigits = 0
      if i < len && s.charAt(i) == '.' then
        i += 1
        while i < len && CharScan.isAsciiDigit(s.charAt(i)) do
          fracDigits += 1
          i += 1
      if intDigits == 0 && fracDigits == 0 then false
      else if i < len then
        val expCh = s.charAt(i)
        if expCh != 'e' && expCh != 'E' then false
        else
          i += 1
          if i < len && (s.charAt(i) == '+' || s.charAt(i) == '-') then i += 1
          var expDigits = 0
          while i < len && CharScan.isAsciiDigit(s.charAt(i)) do
            expDigits += 1
            i += 1
          expDigits > 0 && i == len
      else true

  private def parseStrictKotlinDouble(s: String): Option[Double] =
    if !isKotlinDecimalFloatSyntax(s) then Option.empty
    else
      try Some(java.lang.Double.parseDouble(s))
      catch case _: NumberFormatException => Option.empty

  private def parseWeekdayShort(s: String, offset: Int): Int =
    if offset + 3 > s.length then -1
    else
      val c0 = s.charAt(offset)
      val c1 = s.charAt(offset + 1)
      val c2 = s.charAt(offset + 2)
      if c0 == 'S' && c1 == 'u' && c2 == 'n' then 0
      else if c0 == 'M' && c1 == 'o' && c2 == 'n' then 1
      else if c0 == 'T' && c1 == 'u' && c2 == 'e' then 2
      else if c0 == 'W' && c1 == 'e' && c2 == 'd' then 3
      else if c0 == 'T' && c1 == 'h' && c2 == 'u' then 4
      else if c0 == 'F' && c1 == 'r' && c2 == 'i' then 5
      else if c0 == 'S' && c1 == 'a' && c2 == 't' then 6
      else -1

  private def parseWeekdayLong(s: String, start: Int, end: Int): Int =
    val sub = s.substring(start, end)
    sub match
      case "Sunday"    => 0
      case "Monday"    => 1
      case "Tuesday"   => 2
      case "Wednesday" => 3
      case "Thursday"  => 4
      case "Friday"    => 5
      case "Saturday"  => 6
      case _           => -1

  private def parseMonthShort(s: String, offset: Int): Int =
    if offset + 3 > s.length then -1
    else
      val c0 = s.charAt(offset)
      val c1 = s.charAt(offset + 1)
      val c2 = s.charAt(offset + 2)
      if c0 == 'J' && c1 == 'a' && c2 == 'n' then 1
      else if c0 == 'F' && c1 == 'e' && c2 == 'b' then 2
      else if c0 == 'M' && c1 == 'a' && c2 == 'r' then 3
      else if c0 == 'A' && c1 == 'p' && c2 == 'r' then 4
      else if c0 == 'M' && c1 == 'a' && c2 == 'y' then 5
      else if c0 == 'J' && c1 == 'u' && c2 == 'n' then 6
      else if c0 == 'J' && c1 == 'u' && c2 == 'l' then 7
      else if c0 == 'A' && c1 == 'u' && c2 == 'g' then 8
      else if c0 == 'S' && c1 == 'e' && c2 == 'p' then 9
      else if c0 == 'O' && c1 == 'c' && c2 == 't' then 10
      else if c0 == 'N' && c1 == 'o' && c2 == 'v' then 11
      else if c0 == 'D' && c1 == 'e' && c2 == 'c' then 12
      else -1

  private def parseFixedAsciiDigits(s: String, start: Int, count: Int): Int =
    if start < 0 || start + count > s.length then -1
    else
      var acc = 0
      var i = 0
      var ok = true
      while i < count && ok do
        val c = s.charAt(start + i)
        if !CharScan.isAsciiDigit(c) then ok = false
        else acc = acc * 10 + (c - '0')
        i += 1
      if ok then acc else -1

  private def isLeapYear(year: Int): Boolean =
    (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

  private def daysInMonth(year: Int, month: Int): Int =
    (month: @switch) match
      case 1 | 3 | 5 | 7 | 8 | 10 | 12 => 31
      case 4 | 6 | 9 | 11              => 30
      case 2                           => if isLeapYear(year) then 29 else 28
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

  private def parseRfc1123ZoneOffsetSeconds(zone: String): Option[Long] =
    zone match
      case "GMT" | "UT" | "UTC" => Some(0L)
      case "EST"                => Some(-5L * 3600L)
      case "EDT"                => Some(-4L * 3600L)
      case "CST"                => Some(-6L * 3600L)
      case "CDT"                => Some(-5L * 3600L)
      case "MST"                => Some(-7L * 3600L)
      case "MDT"                => Some(-6L * 3600L)
      case "PST"                => Some(-8L * 3600L)
      case "PDT"                => Some(-7L * 3600L)
      case _ =>
        if zone.length == 5 && (zone.charAt(0) == '+' || zone.charAt(0) == '-') then
          val hh = parseFixedAsciiDigits(zone, 1, 2)
          val mm = parseFixedAsciiDigits(zone, 3, 2)
          if hh >= 0 && hh <= 18 && mm >= 0 && mm <= 59 && !(hh == 18 && mm > 0) then
            val sign = if zone.charAt(0) == '-' then -1L else 1L
            Some(sign * (hh.toLong * 3600L + mm.toLong * 60L))
          else Option.empty
        else Option.empty

  private def assembleEpochMs(
      expectedDow: Int,
      year: Int,
      month: Int,
      day: Int,
      hour: Int,
      minute: Int,
      second: Int,
      zoneOffsetSec: Long
  ): Option[Long] =
    if month < 1 || month > 12 then Option.empty
    else
      val maxDay = daysInMonth(year, month)
      if day < 1 || day > maxDay then Option.empty
      else if hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59 then
        Option.empty
      else
        val epochDays = daysFromCivil(year, month, day)
        val actualDow = (((epochDays + 4L) % 7L) + 7L) % 7L
        if expectedDow >= 0 && actualDow.toInt != expectedDow then Option.empty
        else
          val totalSec =
            epochDays * 86400L + hour.toLong * 3600L + minute.toLong * 60L + second.toLong - zoneOffsetSec
          Some(totalSec * 1000L)

  /*
   * Parses RFC 1123 / IMF-fixdate (primary), RFC 850, and ANSI C asctime()
   * HTTP-date strings per RFC 9110 §5.6.7 with zero Regex and zero exceptions.
   */
  def parseHttpDateEpochMs(raw: String): Option[Long] =
    val s = BypassRoutingFsm.trimKotlin(raw)
    if s.length < 18 then Option.empty
    else
      parseRfc1123Date(s)
        .orElse(parseRfc850Date(s))
        .orElse(parseAsctimeDate(s))

  private def parseRfc1123Date(s: String): Option[Long] =
    val len = s.length
    var pos = 0
    var expectedDow = -1
    val commaIdx = s.indexOf(',')
    if commaIdx >= 0 then
      if commaIdx != 3 || commaIdx + 2 > len || s.charAt(commaIdx + 1) != ' ' then
        return Option.empty
      expectedDow = parseWeekdayShort(s, 0)
      if expectedDow < 0 then return Option.empty
      pos = 5

    val dayStart = pos
    while pos < len && pos - dayStart < 2 && CharScan.isAsciiDigit(s.charAt(pos)) do pos += 1
    val dayLen = pos - dayStart
    if dayLen < 1 || dayLen > 2 || pos >= len || s.charAt(pos) != ' ' then Option.empty
    else
      val day = parseFixedAsciiDigits(s, dayStart, dayLen)
      pos += 1
      val month = parseMonthShort(s, pos)
      if month < 0 || pos + 4 > len || s.charAt(pos + 3) != ' ' then Option.empty
      else
        pos += 4
        val year = parseFixedAsciiDigits(s, pos, 4)
        if year < 0 || pos + 5 > len || s.charAt(pos + 4) != ' ' then Option.empty
        else
          pos += 5
          val hour = parseFixedAsciiDigits(s, pos, 2)
          if hour < 0 || pos + 5 > len || s.charAt(pos + 2) != ':' then Option.empty
          else
            val minute = parseFixedAsciiDigits(s, pos + 3, 2)
            if minute < 0 then Option.empty
            else
              pos += 5
              var second = 0
              if pos < len && s.charAt(pos) == ':' then
                second = parseFixedAsciiDigits(s, pos + 1, 2)
                if second < 0 then return Option.empty
                pos += 3
              if pos >= len || s.charAt(pos) != ' ' then Option.empty
              else
                val zoneStr = s.substring(pos + 1)
                parseRfc1123ZoneOffsetSeconds(zoneStr) match
                  case Some(offsetSec) =>
                    assembleEpochMs(expectedDow, year, month, day, hour, minute, second, offsetSec)
                  case None => Option.empty

  private def parseRfc850Date(s: String): Option[Long] =
    val len = s.length
    val commaIdx = s.indexOf(',')
    if commaIdx < 6 || commaIdx + 2 >= len || s.charAt(commaIdx + 1) != ' ' then Option.empty
    else
      val expectedDow = parseWeekdayLong(s, 0, commaIdx)
      if expectedDow < 0 then Option.empty
      else
        val p = commaIdx + 2
        if p + 22 != len then Option.empty
        else if s.charAt(p + 2) != '-' ||
          s.charAt(p + 6) != '-' ||
          s.charAt(p + 9) != ' ' ||
          s.charAt(p + 12) != ':' ||
          s.charAt(p + 15) != ':' ||
          s.charAt(p + 18) != ' '
        then Option.empty
        else if s.substring(p + 19) != "GMT" then Option.empty
        else
          val day = parseFixedAsciiDigits(s, p, 2)
          val month = parseMonthShort(s, p + 3)
          val yy = parseFixedAsciiDigits(s, p + 7, 2)
          val hour = parseFixedAsciiDigits(s, p + 10, 2)
          val minute = parseFixedAsciiDigits(s, p + 13, 2)
          val second = parseFixedAsciiDigits(s, p + 16, 2)
          if day < 0 || month < 0 || yy < 0 || hour < 0 || minute < 0 || second < 0 then Option.empty
          else
            val year = if yy >= 70 then 1900 + yy else 2000 + yy
            assembleEpochMs(expectedDow, year, month, day, hour, minute, second, 0L)

  private def parseAsctimeDate(s: String): Option[Long] =
    if s.length != 24 then Option.empty
    else if s.charAt(3) != ' ' ||
      s.charAt(7) != ' ' ||
      s.charAt(10) != ' ' ||
      s.charAt(13) != ':' ||
      s.charAt(16) != ':' ||
      s.charAt(19) != ' '
    then Option.empty
    else
      val expectedDow = parseWeekdayShort(s, 0)
      val month = parseMonthShort(s, 4)
      val day =
        if s.charAt(8) == ' ' then parseFixedAsciiDigits(s, 9, 1)
        else parseFixedAsciiDigits(s, 8, 2)
      val hour = parseFixedAsciiDigits(s, 11, 2)
      val minute = parseFixedAsciiDigits(s, 14, 2)
      val second = parseFixedAsciiDigits(s, 17, 2)
      val year = parseFixedAsciiDigits(s, 20, 4)
      if expectedDow < 0 || month < 0 || day < 0 || hour < 0 || minute < 0 || second < 0 || year < 0 then
        Option.empty
      else assembleEpochMs(expectedDow, year, month, day, hour, minute, second, 0L)

  /* ==================== Live Detail Field Scanner ======================== */

  /*
   * Zero-regex replacement for:
   * LIVE_DETAIL_FIELD_REGEX = Regex("^(?:body|query|path)\\s*->\\s*([^:]+):\\s*(.+)$")
   */
  def parseLiveDetailField(detail: String): Option[LiveDetailField] =
    if detail == null || detail.isEmpty then Option.empty
    else
      val entry = BypassRoutingFsm.trimKotlin(detail)
      val len = entry.length
      val prefixLen =
        if entry.startsWith("body") then 4
        else if entry.startsWith("query") then 5
        else if entry.startsWith("path") then 4
        else -1
      if prefixLen < 0 then Option.empty
      else
        var pos = prefixLen
        while pos < len && isRegexWhitespace(entry.charAt(pos)) do pos += 1
        if pos + 2 > len || entry.charAt(pos) != '-' || entry.charAt(pos + 1) != '>' then
          Option.empty
        else
          pos += 2
          while pos < len && isRegexWhitespace(entry.charAt(pos)) do pos += 1
          val colonIdx = entry.indexOf(':', pos)
          if colonIdx <= pos then Option.empty
          else
            var msgStart = colonIdx + 1
            while msgStart < len && isRegexWhitespace(entry.charAt(msgStart)) do msgStart += 1
            if msgStart >= len then Option.empty
            else
              var hasLineBreak = false
              var k = msgStart
              while k < len && !hasLineBreak do
                val ch = entry.charAt(k)
                if ch == '\n' || ch == '\r' then hasLineBreak = true
                k += 1
              if hasLineBreak then Option.empty
              else
                val fieldPath = BypassRoutingFsm.trimKotlin(entry.substring(pos, colonIdx))
                val lastArrow = fieldPath.lastIndexOf("->")
                val leafField =
                  if lastArrow >= 0 then BypassRoutingFsm.trimKotlin(fieldPath.substring(lastArrow + 2))
                  else fieldPath
                val msg = BypassRoutingFsm.trimKotlin(entry.substring(msgStart))
                if leafField.nonEmpty && msg.nonEmpty then Some(LiveDetailField(leafField, msg))
                else Option.empty

  /* ==================== Comment Count Extractor ========================== */

  def parseCommentCountExtracted(rawCount: Int, hasCount: Boolean, rawTotal: Int): Int =
    val chosen = if hasCount then rawCount else rawTotal
    if chosen < 0 then 0 else chosen

  /*
   * Zero-org.json, zero-regex comment count parser matching
   * ApiErrorParser.parseCommentCount(rawBody) 100%.
   */
  def parseCommentCount(rawBody: String): Int =
    val trimmed = BypassRoutingFsm.trimKotlin(rawBody)
    if trimmed.isEmpty then 0
    else
      parseStrictSignedInt(trimmed) match
        case Some(v) => if v < 0 then 0 else v
        case None =>
          if trimmed.charAt(0) != '{' then 0
          else extractTopLevelCountOrTotalFromJson(trimmed)

  private def skipJsonWs(s: String, start: Int, len: Int): Int =
    var i = start
    while i < len do
      val c = s.charAt(i)
      if c == ' ' || c == '\t' || c == '\n' || c == '\r' then i += 1
      else return i
    i

  private def readJsonString(s: String, quoteStart: Int, len: Int): (nextPos: Int, value: String) =
    if quoteStart >= len || s.charAt(quoteStart) != '"' then (-1, "")
    else
      val sb = new java.lang.StringBuilder(16)
      var i = quoteStart + 1
      while i < len do
        val c = s.charAt(i)
        if c == '"' then return (i + 1, sb.toString)
        else if c == '\\' then
          if i + 1 >= len then return (-1, "")
          val esc = s.charAt(i + 1)
          esc match
            case '"' | '\\' | '/' =>
              val _ = sb.append(esc)
              i += 2
            case 'b' =>
              val _ = sb.append('\b')
              i += 2
            case 'f' =>
              val _ = sb.append('\f')
              i += 2
            case 'n' =>
              val _ = sb.append('\n')
              i += 2
            case 'r' =>
              val _ = sb.append('\r')
              i += 2
            case 't' =>
              val _ = sb.append('\t')
              i += 2
            case 'u' =>
              if i + 5 >= len then return (-1, "")
              val h0 = CharScan.asciiHexValue(s.charAt(i + 2))
              val h1 = CharScan.asciiHexValue(s.charAt(i + 3))
              val h2 = CharScan.asciiHexValue(s.charAt(i + 4))
              val h3 = CharScan.asciiHexValue(s.charAt(i + 5))
              if h0 < 0 || h1 < 0 || h2 < 0 || h3 < 0 then return (-1, "")
              val _ = sb.append(((h0 << 12) | (h1 << 8) | (h2 << 4) | h3).toChar)
              i += 6
            case _ => return (-1, "")
        else if c < 0x20 then return (-1, "")
        else
          val _ = sb.append(c)
          i += 1
      (-1, "")

  private def skipJsonValue(s: String, start: Int, len: Int): Int =
    val pos = skipJsonWs(s, start, len)
    if pos >= len then -1
    else
      val c = s.charAt(pos)
      if c == '"' then readJsonString(s, pos, len).nextPos
      else if c == '{' || c == '[' then
        var depth = 0
        var inStr = false
        var i = pos
        while i < len do
          val ch = s.charAt(i)
          if inStr then
            if ch == '\\' then i += 2
            else if ch == '"' then
              inStr = false
              i += 1
            else i += 1
          else if ch == '"' then
            inStr = true
            i += 1
          else if ch == '{' || ch == '[' then
            depth += 1
            i += 1
          else if ch == '}' || ch == ']' then
            depth -= 1
            i += 1
            if depth == 0 then return i
          else i += 1
        -1
      else
        var i = pos
        while i < len do
          val ch = s.charAt(i)
          if ch == ',' || ch == '}' || ch == ']' || ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' then
            return i
          i += 1
        i

  private def parseOptIntFromJsonValue(s: String, start: Int, len: Int): (nextPos: Int, value: Int) =
    val pos = skipJsonWs(s, start, len)
    if pos >= len then (-1, 0)
    else if s.charAt(pos) == '"' then
      val strRes = readJsonString(s, pos, len)
      if strRes.nextPos < 0 then (-1, 0)
      else
        val parsed = parseStrictSignedInt(strRes.value) match
          case Some(v) => v
          case None =>
            parseStrictKotlinDouble(strRes.value) match
              case Some(d) => if java.lang.Double.isFinite(d) then d.toInt else 0
              case None    => 0
        (strRes.nextPos, parsed)
    else
      val end = skipJsonValue(s, pos, len)
      if end <= pos then (-1, 0)
      else
        val token = s.substring(pos, end)
        val parsed = parseStrictSignedInt(token) match
          case Some(v) => v
          case None =>
            parseStrictKotlinDouble(token) match
              case Some(d) => if java.lang.Double.isFinite(d) then d.toInt else 0
              case None    => 0
        (end, parsed)

  private def extractTopLevelCountOrTotalFromJson(s: String): Int =
    val len = s.length
    var pos = skipJsonWs(s, 1, len)
    if pos < len && s.charAt(pos) == '}' then 0
    else
      var hasCount = false
      var countVal = 0
      var totalVal = 0
      var ok = true
      var closed = false
      while pos < len && ok && !closed do
        val keyRes = readJsonString(s, pos, len)
        if keyRes.nextPos < 0 then ok = false
        else
          pos = skipJsonWs(s, keyRes.nextPos, len)
          if pos >= len || s.charAt(pos) != ':' then ok = false
          else
            pos += 1
            if keyRes.value == "count" then
              val vRes = parseOptIntFromJsonValue(s, pos, len)
              if vRes.nextPos < 0 then ok = false
              else
                hasCount = true
                countVal = vRes.value
                pos = vRes.nextPos
            else if keyRes.value == "total" then
              val vRes = parseOptIntFromJsonValue(s, pos, len)
              if vRes.nextPos < 0 then ok = false
              else
                totalVal = vRes.value
                pos = vRes.nextPos
            else
              val nextPos = skipJsonValue(s, pos, len)
              if nextPos < 0 then ok = false
              else pos = nextPos
            if ok then
              pos = skipJsonWs(s, pos, len)
              if pos >= len then ok = false
              else if s.charAt(pos) == ',' then
                pos = skipJsonWs(s, pos + 1, len)
              else if s.charAt(pos) == '}' then
                pos = skipJsonWs(s, pos + 1, len)
                closed = true
              else ok = false
      if !ok || !closed || pos != len then 0
      else parseCommentCountExtracted(countVal, hasCount, totalVal)

  /* ==================== Cloudflare Challenge Detector ==================== */

  def isCloudflareManagedChallenge(
      statusCode: Int,
      contentType: String,
      cfMitigatedHeader: String,
      bodyPreview: String
  ): Boolean =
    val mitigatedTrim = BypassRoutingFsm.trimKotlin(cfMitigatedHeader)
    if BypassRoutingFsm.equalsIgnoreCaseAscii(mitigatedTrim, "challenge") then true
    else if statusCode != 403 && statusCode != 503 then false
    else if contentType != null && CharScan.indexOfIgnoreCase(contentType, "application/json", 0) >= 0 then
      false
    else
      val preview = if bodyPreview == null then "" else bodyPreview
      var firstNonWs = 0
      val previewLen = preview.length
      while firstNonWs < previewLen && BypassRoutingFsm.isKotlinWhitespace(preview.charAt(firstNonWs)) do
        firstNonWs += 1
      if firstNonWs < previewLen && (preview.charAt(firstNonWs) == '{' || preview.charAt(firstNonWs) == '[') then
        false
      else
        val sliceEnd = math.min(previewLen, 4096)
        val snippet = if sliceEnd == previewLen then preview else preview.substring(0, sliceEnd)
        CharScan.indexOfIgnoreCase(snippet, "just a moment", 0) >= 0 ||
          CharScan.indexOfIgnoreCase(snippet, "cf-challenge", 0) >= 0 ||
          CharScan.indexOfIgnoreCase(snippet, "/cdn-cgi/challenge-platform/", 0) >= 0 ||
          CharScan.indexOfIgnoreCase(snippet, "attention required! | cloudflare", 0) >= 0

  /* ==================== HTTP & Transport Error Classifier ================ */

  def formatWaitDuration(seconds: Int): String =
    val secsLong = seconds.toLong
    if secsLong >= 3600L then s"${(secsLong + 1799L) / 3600L}h"
    else if secsLong >= 60L then s"${(secsLong + 29L) / 60L}m"
    else s"${seconds}s"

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
      badRequestDetails: IArray[String],
      fastApiDetailFields: IArray[String],
      fastApiDetailMessages: IArray[String],
      nowEpochMs: Long
  ): ClassifiedApiError =
    if isCloudflareManagedChallenge(statusCode, contentType, cfMitigatedHeader, bodyPreview) then
      ClassifiedApiError(
        kind = ApiErrorKind.CloudflareChallenge,
        statusCode = statusCode,
        userMessage = DefaultCloudflareMessage,
        captchaPublicKey = "",
        retryAfterSeconds = -1,
        isLocalSynthetic = false,
        fieldErrorKeys = EmptyStrings,
        fieldErrorValues = EmptyStrings,
        rawDetails = EmptyStrings
      )
    else
      val cleanServerErr = BypassRoutingFsm.trimKotlin(serverErrorText)
      (statusCode: @switch) match
        case 400 =>
          classifyBadRequestOrValidation(badRequestDetails, cleanServerErr)
        case 401 =>
          val msg =
            if cleanServerErr.nonEmpty then cleanServerErr
            else "Authentication required. Please sign in again."
          simpleError(ApiErrorKind.Unauthorized, 401, msg)
        case 403 =>
          classifyForbidden(hasJsonObject, captchaRequired, captchaPublicKey, cleanServerErr)
        case 409 =>
          val msg =
            if cleanServerErr.nonEmpty then cleanServerErr
            else "This username or email is already registered."
          simpleError(ApiErrorKind.Conflict, 409, msg)
        case 422 =>
          classifyFastApi422(fastApiDetailFields, fastApiDetailMessages, cleanServerErr)
        case 429 =>
          val secsOpt = parseRetryAfterSeconds(retryAfterHeader, nowEpochMs)
          val secs = secsOpt.getOrElse(-1)
          val baseMsg = if cleanServerErr.nonEmpty then cleanServerErr else "Rate limit exceeded"
          val userMsg =
            if secs > 0 then s"$baseMsg \u2014 please wait ${formatWaitDuration(secs)} and try again."
            else s"$baseMsg \u2014 please wait a moment and try again."
          ClassifiedApiError(
            kind = ApiErrorKind.RateLimited,
            statusCode = 429,
            userMessage = userMsg,
            captchaPublicKey = "",
            retryAfterSeconds = secs,
            isLocalSynthetic = false,
            fieldErrorKeys = EmptyStrings,
            fieldErrorValues = EmptyStrings,
            rawDetails = EmptyStrings
          )
        case 503 =>
          if hasJsonObject && cleanServerErr.nonEmpty then
            simpleError(ApiErrorKind.FeatureDisabled, 503, cleanServerErr)
          else
            simpleError(ApiErrorKind.ServerError, 503, "Service temporarily unavailable (HTTP 503).")
        case _ =>
          val msg =
            if cleanServerErr.nonEmpty then cleanServerErr
            else s"Request failed with HTTP $statusCode."
          simpleError(ApiErrorKind.ServerError, statusCode, msg)

  private def simpleError(kind: ApiErrorKind, statusCode: Int, msg: String): ClassifiedApiError =
    ClassifiedApiError(
      kind = kind,
      statusCode = statusCode,
      userMessage = msg,
      captchaPublicKey = "",
      retryAfterSeconds = -1,
      isLocalSynthetic = false,
      fieldErrorKeys = EmptyStrings,
      fieldErrorValues = EmptyStrings,
      rawDetails = EmptyStrings
    )

  private def classifyBadRequestOrValidation(
      details: IArray[String],
      serverErrorText: String
  ): ClassifiedApiError =
    if details.length > 0 then
      val rawDetailsBuf = new ArrayBuffer[String](details.length)
      val keysBuf = new ArrayBuffer[String](details.length)
      val valsBuf = new ArrayBuffer[String](details.length)
      val seenKeys = new HashSet[String]()
      var i = 0
      while i < details.length do
        val entry = BypassRoutingFsm.trimKotlin(details(i))
        if entry.nonEmpty then
          rawDetailsBuf += entry
          parseLiveDetailField(entry) match
            case Some(parsed) =>
              if seenKeys.add(parsed.leafField) then
                keysBuf += parsed.leafField
                valsBuf += parsed.message
            case None => ()
        i += 1
      val summary =
        if rawDetailsBuf.length == 1 then
          if valsBuf.nonEmpty then valsBuf(0) else rawDetailsBuf(0)
        else if serverErrorText.nonEmpty then serverErrorText
        else "Please check the highlighted fields."
      ClassifiedApiError(
        kind = ApiErrorKind.ValidationError,
        statusCode = 400,
        userMessage = summary,
        captchaPublicKey = "",
        retryAfterSeconds = -1,
        isLocalSynthetic = false,
        fieldErrorKeys = keysBuf.toArray,
        fieldErrorValues = valsBuf.toArray,
        rawDetails = rawDetailsBuf.toArray
      )
    else
      val msg = if serverErrorText.nonEmpty then serverErrorText else "Invalid request (HTTP 400)."
      simpleError(ApiErrorKind.BadRequest, 400, msg)

  private def classifyForbidden(
      hasJsonObject: Boolean,
      captchaRequired: Boolean,
      captchaPublicKey: String,
      serverErrorText: String
  ): ClassifiedApiError =
    val cleanKey = BypassRoutingFsm.trimKotlin(captchaPublicKey)
    if hasJsonObject && captchaRequired && cleanKey.nonEmpty then
      val msg =
        if serverErrorText.nonEmpty then serverErrorText
        else "Verification required to complete this action."
      ClassifiedApiError(
        kind = ApiErrorKind.ForbiddenCaptcha,
        statusCode = 403,
        userMessage = msg,
        captchaPublicKey = cleanKey,
        retryAfterSeconds = -1,
        isLocalSynthetic = false,
        fieldErrorKeys = EmptyStrings,
        fieldErrorValues = EmptyStrings,
        rawDetails = EmptyStrings
      )
    else
      val msg =
        if serverErrorText.nonEmpty then serverErrorText
        else "This action is not permitted for your account (HTTP 403)."
      simpleError(ApiErrorKind.ForbiddenBusiness, 403, msg)

  private def classifyFastApi422(
      fields: IArray[String],
      messages: IArray[String],
      serverErrorText: String
  ): ClassifiedApiError =
    val n = math.min(fields.length, messages.length)
    val rawDetailsBuf = new ArrayBuffer[String](n)
    val keysBuf = new ArrayBuffer[String](n)
    val valsBuf = new ArrayBuffer[String](n)
    val seenKeys = new HashSet[String]()
    var i = 0
    while i < n do
      val fieldName = BypassRoutingFsm.trimKotlin(fields(i))
      val msg = BypassRoutingFsm.trimKotlin(messages(i))
      if fieldName.nonEmpty && msg.nonEmpty then
        rawDetailsBuf += s"$fieldName: $msg"
        if seenKeys.add(fieldName) then
          keysBuf += fieldName
          valsBuf += msg
      else if msg.nonEmpty then
        rawDetailsBuf += msg
      i += 1
    val summary =
      if valsBuf.nonEmpty then valsBuf(0)
      else if rawDetailsBuf.nonEmpty then rawDetailsBuf(0)
      else if serverErrorText.nonEmpty then serverErrorText
      else "Validation failed (HTTP 422)."
    ClassifiedApiError(
      kind = ApiErrorKind.ValidationError,
      statusCode = 422,
      userMessage = summary,
      captchaPublicKey = "",
      retryAfterSeconds = -1,
      isLocalSynthetic = false,
      fieldErrorKeys = keysBuf.toArray,
      fieldErrorValues = valsBuf.toArray,
      rawDetails = rawDetailsBuf.toArray
    )

  def classifyTransportMessage(
      kind: TransportErrorKind,
      rootMessage: String,
      errorMessage: String,
      fallback: String
  ): String =
    val safeFallback = if fallback == null then "" else fallback
    kind match
      case TransportErrorKind.UnknownHost =>
        "Unable to resolve nhentai.net. Check your internet connection or DNS."
      case TransportErrorKind.SocketTimeout =>
        "Connection to nhentai timed out. Please try again."
      case TransportErrorKind.Ssl =>
        "Secure connection to nhentai failed. Check your network or VPN."
      case TransportErrorKind.ConnectOrSocket =>
        "Unable to reach nhentai (connection reset or refused). Check your connection or VPN."
      case TransportErrorKind.Io =>
        if !BypassRoutingFsm.isBlankKotlin(rootMessage) then rootMessage else safeFallback
      case TransportErrorKind.Other =>
        if !BypassRoutingFsm.isBlankKotlin(errorMessage) then errorMessage else safeFallback

/*
 * Pure Turnstile WebView error policy matching TurnstileWebViewErrorPolicy in
 * ApiErrorParser.kt.
 */
object TurnstileWebViewErrorCore:
  private val TurnstileBootstrapScript: String =
    "challenges.cloudflare.com/turnstile/v0/api.js"

  private def isIgnoredTurnstileSubresource(normalizedUrl: String): Boolean =
    normalizedUrl.contains("/cdn-cgi/challenge-platform/") ||
      normalizedUrl.contains("/pat/") ||
      normalizedUrl.endsWith("/favicon.ico")

  def isFatalHttpError(url: String, isForMainFrame: Boolean, statusCode: Int): Boolean =
    if statusCode < 400 then false
    else
      val normalized = BypassRoutingFsm.trimKotlin(url).toLowerCase(Locale.ROOT)
      if isIgnoredTurnstileSubresource(normalized) then false
      else if isForMainFrame then true
      else normalized.contains(TurnstileBootstrapScript)

  def isFatalResourceError(url: String, isForMainFrame: Boolean): Boolean =
    val normalized = BypassRoutingFsm.trimKotlin(url).toLowerCase(Locale.ROOT)
    if isIgnoredTurnstileSubresource(normalized) then false
    else if isForMainFrame then true
    else normalized.contains(TurnstileBootstrapScript)
