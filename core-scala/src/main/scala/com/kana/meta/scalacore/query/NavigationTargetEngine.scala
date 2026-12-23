package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, MutExt, SoaGuards}
import DomainTypes.{GalleryId, PackedState, PageIndex}
import MutExt.*
import SoaGuards.{EmptyInts, EmptyStrings}
import java.util.{ArrayList, Arrays, HashMap}
import scala.annotation.switch

/*
 * Unified zero-regex, zero-Predef navigation target parser for both
 * GalleryCodeJumpPolicy (#177013, #177013/12, messy prefixes, wrapped codes,
 * inline comment spans) and DeepLinkParser (nhentai URLs -> NavigationTarget).
 */
enum SortKind(val urlAddition: String) extends java.lang.Enum[SortKind]:
  case RecentAllTime extends SortKind("")
  case PopularAllTime extends SortKind("popular")
  case PopularWeekly extends SortKind("popular-week")
  case PopularDaily extends SortKind("popular-today")
  case PopularMonth extends SortKind("popular-month")
  inline def ordinalCode: Int = this.ordinal

object SortKind:
  inline given CanEqual[SortKind, SortKind] = CanEqual.derived

  private val SearchOrder: Array[SortKind] =
    val arr = new Array[SortKind](4)
    arr(0) = PopularDaily
    arr(1) = PopularMonth
    arr(2) = PopularWeekly
    arr(3) = PopularAllTime
    arr

  def findFromAddition(addition: String): SortKind =
    val normalized = CharScan.trim(addition)
    if normalized.isEmpty then return RecentAllTime
    var i = 0
    while i < SearchOrder.length do
      val s = SearchOrder(i)
      if normalized.contains(s.urlAddition) then return s
      i += 1
    RecentAllTime

enum TagNamespace extends java.lang.Enum[TagNamespace]:
  case Unknown, Parody, Character, Tag, Artist, Group, Language, Category
  inline def id: Int = this.ordinal

object TagNamespace:
  inline given CanEqual[TagNamespace, TagNamespace] = CanEqual.derived

enum NavigationTarget:
  case Home
  case Favorites
  case Random
  case Search(query: String, sort: SortKind)
  case TagFeed(tagType: TagNamespace, tagSlug: String, sort: SortKind)
  case GalleryDetail(galleryId: GalleryId)
  case ReaderPage(galleryId: GalleryId, page: PageIndex)
  case ManageTags(initialTabIndex: Int)

object NavigationTarget:
  inline given CanEqual[NavigationTarget, NavigationTarget] = CanEqual.derived

object NavigationTargetEngine:

  private final val MaxJumpInputLength: Int = 320
  private final val MaxClipboardLength: Int = 280
  private final val MaxInlineCommentLength: Int = 16_000
  private final val MaxBareInlineId: Int = 1_999_999

  private final val MaskMessySep: Int = 1
  private final val MaskPathDelim: Int = 2
  private final val MaskBadUrlChar: Int = 4
  private final val MaskSchemeChar: Int = 8
  private final val MaskInlineHashPre: Int = 16
  private final val MaskInlineBarePre: Int = 32
  private final val MaskInlineBareSuf: Int = 64
  private final val MaskUrlLead: Int = 128

  private val NavCharLut: Array[Int] =
    val t = new Array[Int](128)
    var c = 0
    while c < 128 do
      var m = 0
      val ch = c.toChar
      if ch == ':' || ch == '=' || ch == '#' || ch == '-' then m |= MaskMessySep
      if ch == '/' || ch == '?' || ch == '#' then m |= MaskPathDelim
      if ch <= ' ' || ch == '<' || ch == '>' || ch == '"' then m |= MaskBadUrlChar
      if CharScan.isAsciiAlphaNum(ch) || ch == '+' || ch == '-' || ch == '.' then m |= MaskSchemeChar
      if CharScan.isAsciiWordChar(ch) || ch == '/' || ch == '#' then m |= MaskInlineHashPre
      if CharScan.isAsciiWordChar(ch) || ch == '/' || ch == '#' || ch == '.' then m |= MaskInlineBarePre
      if CharScan.isAsciiWordChar(ch) || ch == '.' then m |= MaskInlineBareSuf
      val cl = CharScan.toAsciiLower(ch)
      if cl == 'h' || cl == 'w' || cl == 'n' then m |= MaskUrlLead
      t(c) = m
      c += 1
    t

  private inline def navHas(c: Char, mask: Int): Boolean =
    c < 128 && (NavCharLut(c.toInt) & mask) != 0

  private val MessyPrefixesLower: Array[String] =
    SoaGuards.arrayFromPipe("nhentai|sauce|magic|code|id|nh")

  private val AllowedTldsLower: Array[String] =
    SoaGuards.arrayFromPipe("net|to|xxx")

  private final class UrlScanHit(
      val start: Int,
      val endExclusive: Int,
      val id: Int,
      val page: Int
  )

  private final class RawUrlParts(
      val hostLower: String,
      val rawPath: String,
      val rawQuery: String
  )

  private inline def sanitizeGalleryIdRaw(
      raw: String,
      start: Int,
      end: Int,
      allowFourDigitsOrLess: Boolean
  ): Int =
    val parsed = CharScan.parsePositiveAsciiInt(raw, start, end, 1, 7)
    if parsed <= 0 || parsed > 9_999_999 then -1
    else if !allowFourDigitsOrLess && ((parsed >= 1900 && parsed <= 2099) || parsed < 10_000) then -1
    else parsed

  private inline def validJumpPageRaw(parsed: Int): Int =
    if parsed >= 1 && parsed <= 5000 then parsed else 0

  /* Returns 0 when absent, 1..5000 when valid, -1 when malformed */
  private def parseOptionalPageStrict(s: String, slashPos: Int, end: Int): Int =
    if slashPos >= end then 0
    else if s.charAt(slashPos) != '/' then -1
    else
      val pStart = slashPos + 1
      val pEnd = CharScan.scanAsciiDigitsEnd(s, pStart, end)
      val pLen = pEnd - pStart
      if pEnd != end || pLen < 1 || pLen > 4 then -1
      else
        val page = validJumpPageRaw(CharScan.parsePositiveAsciiInt(s, pStart, pEnd, 1, 4))
        if page > 0 then page else -1

  private def matchOptionalUrlPrefixStart(s: String, domainStart: Int): Int =
    var start = domainStart
    if start >= 4 && CharScan.regionEqualsIgnoreCase(s, start - 4, "www.") then start -= 4
    if start >= 8 && CharScan.regionEqualsIgnoreCase(s, start - 8, "https://") then start -= 8
    else if start >= 7 && CharScan.regionEqualsIgnoreCase(s, start - 7, "http://") then start -= 7
    start

  private def matchNhentaiTldSlash(s: String, afterDot: Int): Int =
    var i = 0
    while i < AllowedTldsLower.length do
      val tld = AllowedTldsLower(i)
      if CharScan.regionEqualsIgnoreCase(s, afterDot, tld) then
        val slashPos = afterDot + tld.length
        if slashPos < s.length && s.charAt(slashPos) == '/' then return slashPos
      i += 1
    -1

  private def containsNonGalleryNhentaiUrl(s: String): Boolean =
    val len = s.length
    var cursor = 0
    while cursor < len do
      val dom = CharScan.indexOfIgnoreCase(s, "nhentai.", cursor)
      if dom < 0 then return false
      val slash = matchNhentaiTldSlash(s, dom + 8)
      if slash >= 0 then
        val isGalleryPath =
          slash + 3 < len &&
            CharScan.toAsciiLower(s.charAt(slash + 1)) == 'g' &&
            s.charAt(slash + 2) == '/' &&
            CharScan.isAsciiDigit(s.charAt(slash + 3))
        if !isGalleryPath then return true
      cursor = dom + 8
    false

  /* Shared gallery URL matcher at a known "nhentai." domain offset */
  private def matchGalleryUrlAtDomain(
      s: String,
      dom: Int,
      fullStart: Int,
      requireBoundary: Boolean
  ): UrlScanHit =
    val len = s.length
    val slash = matchNhentaiTldSlash(s, dom + 8)
    if slash < 0 || slash + 3 >= len then return null
    if CharScan.toAsciiLower(s.charAt(slash + 1)) != 'g' || s.charAt(slash + 2) != '/' then return null
    val idStart = slash + 3
    val idEnd = java.lang.Math.min(CharScan.scanAsciiDigitsEnd(s, idStart, len), idStart + 7)
    if idEnd <= idStart then return null
    val gid = sanitizeGalleryIdRaw(s, idStart, idEnd, allowFourDigitsOrLess = true)
    if gid <= 0 then return null

    var endPos = idEnd
    var page = 0
    if endPos < len && s.charAt(endPos) == '/' then
      val pStart = endPos + 1
      val pEnd = java.lang.Math.min(CharScan.scanAsciiDigitsEnd(s, pStart, len), pStart + 4)
      if pEnd > pStart then
        page = validJumpPageRaw(CharScan.parsePositiveAsciiInt(s, pStart, pEnd, 1, 4))
        endPos = pEnd

    val fullEnd =
      if endPos >= len then endPos
      else
        val nxt = s.charAt(endPos)
        if requireBoundary then
          if navHas(nxt, MaskPathDelim) then endPos + 1
          else if !CharScan.isAsciiWordChar(nxt) then endPos
          else return null
        else if nxt == '/' then endPos + 1
        else endPos
    new UrlScanHit(fullStart, fullEnd, gid, page)

  private def findFirstNhentaiGalleryUrl(s: String): UrlScanHit =
    val len = s.length
    var cursor = 0
    while cursor < len do
      val dom = CharScan.indexOfIgnoreCase(s, "nhentai.", cursor)
      if dom < 0 then return null
      val hit = matchGalleryUrlAtDomain(s, dom, matchOptionalUrlPrefixStart(s, dom), requireBoundary = true)
      if hit != null then return hit
      cursor = dom + 8
    null

  private def matchInlineUrlAt(s: String, start: Int): UrlScanHit =
    var cursor = start
    if CharScan.regionEqualsIgnoreCase(s, cursor, "https://") then cursor += 8
    else if CharScan.regionEqualsIgnoreCase(s, cursor, "http://") then cursor += 7
    if CharScan.regionEqualsIgnoreCase(s, cursor, "www.") then cursor += 4
    if !CharScan.regionEqualsIgnoreCase(s, cursor, "nhentai.") then null
    else matchGalleryUrlAtDomain(s, cursor, start, requireBoundary = false)

  /* ==================== Jump Target Parsers ============================== */

  private def parseStandaloneNhentaiUrl(s: String): PackedState =
    val hit = findFirstNhentaiGalleryUrl(s)
    if hit != null &&
      CharScan.allNonLetterOrDigit(s, 0, hit.start) &&
      CharScan.allNonLetterOrDigit(s, hit.endExclusive, s.length)
    then PackedState.packTwoInts(hit.id, hit.page)
    else PackedState.Absent

  private def parseBareDigitsJump(s: String): PackedState =
    val len = s.length
    if len < 5 || len > 7 || CharScan.scanAsciiDigitsEnd(s, 0, len) != len then return PackedState.Absent
    val gid = sanitizeGalleryIdRaw(s, 0, len, allowFourDigitsOrLess = false)
    if gid > 0 then PackedState.packTwoInts(gid, 0) else PackedState.Absent

  private def parseHashPrefixedJump(s: String): PackedState =
    val len = s.length
    if len < 2 || s.charAt(0) != '#' then return PackedState.Absent
    val idEnd = CharScan.scanAsciiDigitsEnd(s, 1, len)
    val idLen = idEnd - 1
    if idLen < 1 || idLen > 7 then return PackedState.Absent
    val gid = sanitizeGalleryIdRaw(s, 1, idEnd, allowFourDigitsOrLess = true)
    if gid <= 0 then return PackedState.Absent
    val pg = parseOptionalPageStrict(s, idEnd, len)
    if pg < 0 then PackedState.Absent else PackedState.packTwoInts(gid, pg)

  private def parseWrappedOrGPathRange(
      s: String,
      start: Int,
      end: Int,
      strictPage: Boolean
  ): PackedState =
    if end - start < 2 then return PackedState.Absent
    val first = s.charAt(start)
    val last = s.charAt(end - 1)
    val isPair =
      (first == '(' && last == ')') || (first == '[' && last == ']') || (first == '{' && last == '}')
    if isPair then
      val inner = CharScan.trimmedBounds(s, start + 1, end - 1)
      val dLen = inner.end - inner.start
      if dLen < 5 || dLen > 7 || CharScan.scanAsciiDigitsEnd(s, inner.start, inner.end) != inner.end then
        return PackedState.Absent
      val gid = sanitizeGalleryIdRaw(s, inner.start, inner.end, allowFourDigitsOrLess = false)
      return if gid > 0 then PackedState.packTwoInts(gid, 0) else PackedState.Absent

    if CharScan.toAsciiLower(first) != 'g' || s.charAt(start + 1) != '/' then return PackedState.Absent
    val trimmedEnd = if end > start + 2 && s.charAt(end - 1) == '/' then end - 1 else end
    val idStart = start + 2
    val idEnd = CharScan.scanAsciiDigitsEnd(s, idStart, trimmedEnd)
    val idLen = idEnd - idStart
    if idLen < 1 || idLen > 7 then return PackedState.Absent
    val gid = sanitizeGalleryIdRaw(s, idStart, idEnd, allowFourDigitsOrLess = true)
    if gid <= 0 then return PackedState.Absent
    if idEnd == trimmedEnd then return PackedState.packTwoInts(gid, 0)
    if s.charAt(idEnd) != '/' then return PackedState.Absent

    val pStart = idEnd + 1
    val pEnd = CharScan.scanAsciiDigitsEnd(s, pStart, trimmedEnd)
    val pLen = pEnd - pStart
    if pEnd != trimmedEnd || pLen < 1 || pLen > 4 then return PackedState.Absent
    val page = validJumpPageRaw(CharScan.parsePositiveAsciiInt(s, pStart, pEnd, 1, 4))
    if page > 0 then PackedState.packTwoInts(gid, page)
    else if strictPage then PackedState.Absent
    else PackedState.packTwoInts(gid, 0)

  private def parseMessyPayload(s: String, start: Int, len: Int): PackedState =
    val payload = s.substring(start, len)
    val hashHit = parseHashPrefixedJump(payload)
    if hashHit != PackedState.Absent then return hashHit
    val bareHit = parseBareDigitsJump(payload)
    if bareHit != PackedState.Absent then return bareHit
    parseWrappedOrGPathRange(s, start, len, strictPage = true)

  private def advanceMessyPrefixEnd(s: String, pref: String, pLen: Int, len: Int): Int =
    if pref != "magic" then return pLen
    val afterMagicWs = CharScan.skipWhitespace(s, pLen, len)
    if afterMagicWs <= pLen then pLen
    else if CharScan.regionEqualsIgnoreCase(s, afterMagicWs, "numbers") then afterMagicWs + 7
    else if CharScan.regionEqualsIgnoreCase(s, afterMagicWs, "number") then afterMagicWs + 6
    else pLen

  private def parsePrefixedMessyJump(s: String): PackedState =
    val len = s.length
    var i = 0
    while i < MessyPrefixesLower.length do
      val pref = MessyPrefixesLower(i)
      val pLen = pref.length
      if len > pLen && CharScan.regionEqualsIgnoreCase(s, 0, pref) then
        val baseEnd = advanceMessyPrefixEnd(s, pref, pLen, len)
        val afterWs = CharScan.skipWhitespace(s, baseEnd, len)
        val hadLeadingSpace = afterWs > baseEnd
        val sepIsSpacedHash = afterWs < len && s.charAt(afterWs) == '#' && hadLeadingSpace
        val payloadStart =
          if afterWs >= len then -1
          else if navHas(s.charAt(afterWs), MaskMessySep) then
            if sepIsSpacedHash then afterWs else CharScan.skipWhitespace(s, afterWs + 1, len)
          else if hadLeadingSpace then afterWs
          else -1
        if payloadStart >= 0 && payloadStart < len then
          val primary = parseMessyPayload(s, payloadStart, len)
          if primary != PackedState.Absent then return primary
          if sepIsSpacedHash then
            val fallbackStart = CharScan.skipWhitespace(s, afterWs + 1, len)
            if fallbackStart > payloadStart && fallbackStart < len then
              val fallback = parseMessyPayload(s, fallbackStart, len)
              if fallback != PackedState.Absent then return fallback
      i += 1
    PackedState.Absent

  def parseJumpTargetPacked(rawInput: String): PackedState =
    if rawInput == null then return PackedState.Absent
    val b = CharScan.trimmedBounds(rawInput, 0, rawInput.length)
    val len = b.end - b.start
    if len == 0 || len > MaxJumpInputLength then return PackedState.Absent
    val trimmed = rawInput.substring(b.start, b.end)
    if containsNonGalleryNhentaiUrl(trimmed) then return PackedState.Absent

    val urlHit = parseStandaloneNhentaiUrl(trimmed)
    if urlHit != PackedState.Absent then return urlHit
    val bareHit = parseBareDigitsJump(trimmed)
    if bareHit != PackedState.Absent then return bareHit
    val hashHit = parseHashPrefixedJump(trimmed)
    if hashHit != PackedState.Absent then return hashHit
    val messyHit = parsePrefixedMessyJump(trimmed)
    if messyHit != PackedState.Absent then return messyHit
    parseWrappedOrGPathRange(trimmed, 0, trimmed.length, strictPage = false)

  def formatHistoryToken(id: GalleryId, pageOneBased: Int): String =
    if pageOneBased > 1 then s"#${id.raw}/$pageOneBased" else s"#${id.raw}"

  def extractClipboardJumpTargetPacked(rawClipboardText: String): PackedState =
    if rawClipboardText == null then return PackedState.Absent
    val b = CharScan.trimmedBounds(rawClipboardText, 0, rawClipboardText.length)
    val len = b.end - b.start
    if len == 0 || len > MaxClipboardLength then return PackedState.Absent
    val sample = rawClipboardText.substring(b.start, b.end)
    val direct = parseJumpTargetPacked(sample)
    if direct != PackedState.Absent then return direct
    if containsNonGalleryNhentaiUrl(sample) then return PackedState.Absent
    val hit = findFirstNhentaiGalleryUrl(sample)
    if hit != null then PackedState.packTwoInts(hit.id, hit.page) else PackedState.Absent

  /* Single-pass O(N) inline comment span scanner with zero regex backtracking */
  def findInlineJumpSpans(text: String): Array[Int] =
    if text == null || text.isEmpty || text.length > MaxInlineCommentLength then return EmptyInts
    val len = text.length
    var buf = new Array[Int](16)
    var size = 0

    def emit(s0: Int, e0: Int, id0: Int, p0: Int): Unit =
      if size + 4 > buf.length then buf = Arrays.copyOf(buf, buf.length << 1)
      buf(size) = s0
      buf(size + 1) = e0
      buf(size + 2) = id0
      buf(size + 3) = p0
      size += 4

    var pos = 0
    while pos < len do
      val c = text.charAt(pos)
      val urlHit = if navHas(c, MaskUrlLead) then matchInlineUrlAt(text, pos) else null
      if urlHit != null then
        emit(urlHit.start, urlHit.endExclusive, urlHit.id, urlHit.page)
        pos = urlHit.endExclusive
      else if c == '#' then
        val dStart = pos + 1
        val dEnd = CharScan.scanAsciiDigitsEnd(text, dStart, len)
        val dLen = dEnd - dStart
        val prevOk = pos == 0 || !navHas(text.charAt(pos - 1), MaskInlineHashPre)
        val nextOk = dEnd >= len || !CharScan.isAsciiWordChar(text.charAt(dEnd))
        if prevOk && dLen >= 1 && dLen <= 7 && nextOk then
          val gid = sanitizeGalleryIdRaw(text, dStart, dEnd, allowFourDigitsOrLess = true)
          if gid > 0 then emit(pos, dEnd, gid, 0)
          pos = dEnd
        else pos += 1
      else if CharScan.isAsciiDigit(c) then
        val dEnd = CharScan.scanAsciiDigitsEnd(text, pos, len)
        val dLen = dEnd - pos
        val prevOk = pos == 0 || !navHas(text.charAt(pos - 1), MaskInlineBarePre)
        val nextOk = dEnd >= len || !navHas(text.charAt(dEnd), MaskInlineBareSuf)
        if prevOk && dLen >= 5 && dLen <= 7 && nextOk then
          val gid = sanitizeGalleryIdRaw(text, pos, dEnd, allowFourDigitsOrLess = false)
          if gid > 0 && gid <= MaxBareInlineId then emit(pos, dEnd, gid, 0)
        pos = dEnd
      else pos += 1

    if size == 0 then EmptyInts
    else if size == buf.length then buf
    else Arrays.copyOf(buf, size)

  /* ==================== Deep Link Parser ================================= */

  private def belongsToSite(hostLower: String, siteRaw: String): Boolean =
    val siteLower = CharScan.toAsciiLowerTrimmed(siteRaw)
    if hostLower.isEmpty || siteLower.isEmpty then false
    else if hostLower == siteLower then true
    else hostLower.length > siteLower.length + 1 && CharScan.belongsToSiteHost(hostLower, siteLower)

  private def isValidUrlScheme(s: String, schemeEnd: Int): Boolean =
    if schemeEnd <= 0 || !CharScan.isAsciiAlpha(s.charAt(0)) then return false
    var i = 1
    while i < schemeEnd do
      if !navHas(s.charAt(i), MaskSchemeChar) then return false
      i += 1
    true

  private def isValidOptionalPort(hostPort: String, colonIdx: Int): Boolean =
    val pStart = colonIdx + 1
    pStart >= hostPort.length ||
      CharScan.scanAsciiDigitsEnd(hostPort, pStart, hostPort.length) == hostPort.length

  private def extractValidatedHostLower(authority: String): String =
    val atIdx = authority.lastIndexOf('@')
    val hostPort = if atIdx >= 0 then authority.substring(atIdx + 1) else authority
    val hostOnly =
      if hostPort.startsWith("[") then
        val closeIdx = hostPort.indexOf(']')
        if closeIdx <= 0 then return ""
        if closeIdx + 1 < hostPort.length &&
          (hostPort.charAt(closeIdx + 1) != ':' || !isValidOptionalPort(hostPort, closeIdx + 1))
        then return ""
        hostPort.substring(0, closeIdx + 1)
      else
        val colonIdx = hostPort.indexOf(':')
        if colonIdx < 0 then hostPort
        else if !isValidOptionalPort(hostPort, colonIdx) then return ""
        else hostPort.substring(0, colonIdx)
    CharScan.toAsciiLowerTrimmed(hostOnly)

  private def splitRawUrlParts(rawUrl: String): RawUrlParts =
    val trimmed = CharScan.trim(rawUrl)
    val tLen = trimmed.length
    if tLen == 0 then return null
    var ci = 0
    while ci < tLen do
      if navHas(trimmed.charAt(ci), MaskBadUrlChar) then return null
      ci += 1
    val schemeIdx = trimmed.indexOf("://")
    if !isValidUrlScheme(trimmed, schemeIdx) then return null

    val authStart = schemeIdx + 3
    var authEnd = authStart
    while authEnd < tLen && !navHas(trimmed.charAt(authEnd), MaskPathDelim) do authEnd += 1
    if authEnd <= authStart then return null

    val hostLower = extractValidatedHostLower(trimmed.substring(authStart, authEnd))
    if hostLower.isEmpty then return null

    val fragIdx = trimmed.indexOf('#', authEnd)
    val beforeFrag = if fragIdx >= 0 then fragIdx else tLen
    val qIdx = trimmed.indexOf('?', authEnd)
    if qIdx >= 0 && qIdx < beforeFrag then
      new RawUrlParts(hostLower, trimmed.substring(authEnd, qIdx), trimmed.substring(qIdx + 1, beforeFrag))
    else
      new RawUrlParts(hostLower, trimmed.substring(authEnd, beforeFrag), "")

  private def splitNonBlankDecodedSegments(rawPath: String): Array[String] =
    val len = rawPath.length
    if len == 0 then return EmptyStrings
    val list = new ArrayList[String](4)
    var start = 0
    while start < len do
      val slash = rawPath.indexOf('/', start)
      val end = if slash < 0 then len else slash
      val b = CharScan.trimmedBounds(rawPath, start, end)
      if b.end > b.start then list.addUnit(CharScan.percentDecodeUtf8(rawPath.substring(start, end)))
      start = if slash < 0 then len else slash + 1
    if list.isEmpty then EmptyStrings else list.toArray(new Array[String](list.size()))

  private def parseQueryParams(rawQuery: String): HashMap[String, String] =
    val map = new HashMap[String, String]()
    val len = rawQuery.length
    var start = 0
    while start < len do
      val amp = rawQuery.indexOf('&', start)
      val end = if amp < 0 then len else amp
      val trim = CharScan.trimmedBounds(rawQuery, start, end)
      if trim.end > trim.start then
        val eq = rawQuery.indexOf('=', start)
        val hasEq = eq >= start && eq < end
        val kRaw = if hasEq then rawQuery.substring(start, eq) else rawQuery.substring(start, end)
        val vRaw = if hasEq then rawQuery.substring(eq + 1, end) else ""
        val k = CharScan.percentDecodeUtf8(kRaw)
        if !k.isEmpty then map.putUnit(k, CharScan.percentDecodeUtf8(vRaw))
      start = if amp < 0 then len else amp + 1
    map

  private def parseTagFeed(
      tagType: TagNamespace,
      segments: Array[String],
      querySort: SortKind
  ): Option[NavigationTarget] =
    if segments.length < 2 then return None
    val slugTrimmed = CharScan.trim(segments(1))
    if slugTrimmed.isEmpty then return None
    val slug = slugTrimmed.replace('-', ' ')
    val sort =
      if querySort != SortKind.RecentAllTime then querySort
      else if segments.length >= 3 then SortKind.findFromAddition(segments(2))
      else SortKind.RecentAllTime
    Some(NavigationTarget.TagFeed(tagType, slug, sort))

  def parseDeepLink(
      rawUrl: String,
      configuredMirror: String,
      originalHost: String
  ): Option[NavigationTarget] =
    if rawUrl == null then return None
    val parts = splitRawUrlParts(rawUrl)
    if parts == null then return None
    if !belongsToSite(parts.hostLower, configuredMirror) && !belongsToSite(parts.hostLower, originalHost) then
      return None
    val segments = splitNonBlankDecodedSegments(parts.rawPath)
    val queryParams = parseQueryParams(parts.rawQuery)
    val sortParam = queryParams.get("sort")
    val sortFromQuery = SortKind.findFromAddition(if sortParam == null then "" else sortParam)
    routeSegments(segments, queryParams, sortFromQuery)

  private def routeSegments(
      segments: Array[String],
      queryParams: HashMap[String, String],
      sortFromQuery: SortKind
  ): Option[NavigationTarget] =
    if segments.length == 0 then return Some(NavigationTarget.Home)
    CharScan.toAsciiLowerTrimmed(segments(0)) match
      case "favorites" => Some(NavigationTarget.Favorites)
      case "random"    => Some(NavigationTarget.Random)
      case "search" =>
        val q1 = queryParams.get("q")
        val rawQ =
          if q1 != null then q1
          else
            val q2 = queryParams.get("query")
            if q2 != null then q2 else ""
        Some(NavigationTarget.Search(CharScan.trim(rawQ), sortFromQuery))
      case "g" =>
        if segments.length < 2 then return None
        val idStr = segments(1)
        val idInt = CharScan.parsePositiveAsciiInt(idStr, 0, idStr.length, 1, 9)
        if idInt <= 0 then return None
        val gid = GalleryId(idInt)
        val pInt =
          if segments.length >= 3 then
            val pStr = segments(2)
            CharScan.parsePositiveAsciiInt(pStr, 0, pStr.length, 1, 6)
          else 0
        if pInt >= 1 then Some(NavigationTarget.ReaderPage(gid, PageIndex(pInt)))
        else Some(NavigationTarget.GalleryDetail(gid))
      case "tag"        => parseTagFeed(TagNamespace.Tag, segments, sortFromQuery)
      case "artist"     => parseTagFeed(TagNamespace.Artist, segments, sortFromQuery)
      case "character"  => parseTagFeed(TagNamespace.Character, segments, sortFromQuery)
      case "parody"     => parseTagFeed(TagNamespace.Parody, segments, sortFromQuery)
      case "group"      => parseTagFeed(TagNamespace.Group, segments, sortFromQuery)
      case "language"   => parseTagFeed(TagNamespace.Language, segments, sortFromQuery)
      case "category"   => parseTagFeed(TagNamespace.Category, segments, sortFromQuery)
      case "tags"       => Some(NavigationTarget.ManageTags(1))
      case "artists"    => Some(NavigationTarget.ManageTags(2))
      case "characters" => Some(NavigationTarget.ManageTags(3))
      case "parodies"   => Some(NavigationTarget.ManageTags(4))
      case "groups"     => Some(NavigationTarget.ManageTags(5))
      case _            => Some(NavigationTarget.Home)

  def sortKindFromOrdinal(ord: Int): SortKind =
    (ord: @switch) match
      case 0 => SortKind.RecentAllTime
      case 1 => SortKind.PopularAllTime
      case 2 => SortKind.PopularWeekly
      case 3 => SortKind.PopularDaily
      case 4 => SortKind.PopularMonth
      case _ => SortKind.RecentAllTime
