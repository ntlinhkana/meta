package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.{CharScan, DomainTypes}
import DomainTypes.{GalleryId, PackedState, PageIndex}
import scala.annotation.{switch, tailrec}
import scala.collection.mutable.ArrayBuffer
import scala.util.boundary, boundary.break

/*
 * Unified zero-regex navigation target parser for both GalleryCodeJumpPolicy
 * (#177013, #177013/12, messy prefixes, wrapped codes, inline comment spans)
 * and DeepLinkParser (nhentai URLs -> typed NavigationTarget ADT).
 */
enum SortKind(val ordinalCode: Int, val urlAddition: String) derives CanEqual:
  case RecentAllTime extends SortKind(0, "")
  case PopularAllTime extends SortKind(1, "popular")
  case PopularWeekly extends SortKind(2, "popular-week")
  case PopularDaily extends SortKind(3, "popular-today")
  case PopularMonth extends SortKind(4, "popular-month")

object SortKind:
  private val SearchOrder: IArray[SortKind] = IArray(
    PopularDaily,
    PopularMonth,
    PopularWeekly,
    PopularAllTime
  )

  def findFromAddition(addition: String): SortKind =
    if addition == null then RecentAllTime
    else
      val b = CharScan.trimmedBounds(addition, 0, addition.length)
      if b.start >= b.end then RecentAllTime
      else
        val normalized = addition.substring(b.start, b.end)
        boundary:
          var i = 0
          while i < SearchOrder.length do
            val s = SearchOrder(i)
            if normalized.contains(s.urlAddition) then break(s)
            i += 1
          RecentAllTime

enum TagNamespace(val id: Int) derives CanEqual:
  case Unknown extends TagNamespace(0)
  case Parody extends TagNamespace(1)
  case Character extends TagNamespace(2)
  case Tag extends TagNamespace(3)
  case Artist extends TagNamespace(4)
  case Group extends TagNamespace(5)
  case Language extends TagNamespace(6)
  case Category extends TagNamespace(7)

enum NavigationTarget derives CanEqual:
  case Home
  case Favorites
  case Random
  case Search(query: String, sort: SortKind)
  case TagFeed(tagType: TagNamespace, tagSlug: String, sort: SortKind)
  case GalleryDetail(galleryId: GalleryId)
  case ReaderPage(galleryId: GalleryId, page: PageIndex)
  case ManageTags(initialTabIndex: Int)

type JumpMatch = (id: GalleryId, page: Option[PageIndex])
type UrlScanHit = (start: Int, endExclusive: Int, id: GalleryId, page: Option[PageIndex])
type InlineSpan = (start: Int, endExclusive: Int, id: GalleryId, page: Option[PageIndex])

object NavigationTargetEngine:

  private val MaxJumpInputLength: Int = 320
  private val MaxClipboardLength: Int = 280
  private val MaxInlineCommentLength: Int = 16_000
  private val MaxBareInlineId: Int = 1_999_999

  private val MessyPrefixesLower: IArray[String] = IArray(
    "nhentai",
    "sauce",
    "magic",
    "code",
    "id",
    "nh"
  )

  private val AllowedTldsLower: IArray[String] = IArray("net", "to", "xxx")

  private inline def sanitizeGalleryId(
      raw: String,
      start: Int,
      end: Int,
      allowFourDigitsOrLess: Boolean
  ): Option[GalleryId] =
    val parsed = CharScan.parsePositiveAsciiInt(raw, start, end, 1, 7)
    if parsed <= 0 || parsed > 9_999_999 then None
    else if !allowFourDigitsOrLess && ((parsed >= 1900 && parsed <= 2099) || parsed < 10_000) then None
    else GalleryId.fromValidCode(parsed)

  private inline def parseOptionalPageStrict(
      s: String,
      slashPos: Int,
      end: Int
  ): Option[Option[PageIndex]] =
    if slashPos >= end then Some(None)
    else if s.charAt(slashPos) != '/' then None
    else
      val pStart = slashPos + 1
      val pEnd = CharScan.scanAsciiDigitsEnd(s, pStart, end)
      val pLen = pEnd - pStart
      if pEnd != end || pLen < 1 || pLen > 4 then None
      else
        val parsed = CharScan.parsePositiveAsciiInt(s, pStart, pEnd, 1, 4)
        PageIndex.validJumpPage(parsed).map(Some(_))

  private def matchOptionalUrlPrefixStart(s: String, domainStart: Int): Int =
    var start = domainStart
    if start >= 4 && CharScan.regionEqualsIgnoreCase(s, start - 4, "www.") then
      start -= 4
    if start >= 8 && CharScan.regionEqualsIgnoreCase(s, start - 8, "https://") then
      start -= 8
    else if start >= 7 && CharScan.regionEqualsIgnoreCase(s, start - 7, "http://") then
      start -= 7
    start

  private def matchNhentaiTldSlash(s: String, afterDot: Int): Int =
    boundary:
      var i = 0
      while i < AllowedTldsLower.length do
        val tld = AllowedTldsLower(i)
        if CharScan.regionEqualsIgnoreCase(s, afterDot, tld) then
          val slashPos = afterDot + tld.length
          if slashPos < s.length && s.charAt(slashPos) == '/' then
            break(slashPos)
        i += 1
      -1

  private def containsNonGalleryNhentaiUrl(s: String): Boolean =
    val len = s.length
    boundary:
      var cursor = 0
      while cursor < len do
        val dom = CharScan.indexOfIgnoreCase(s, "nhentai.", cursor)
        if dom < 0 then break(false)
        val slash = matchNhentaiTldSlash(s, dom + 8)
        if slash >= 0 then
          val isGalleryPath =
            slash + 3 < len &&
              CharScan.toAsciiLower(s.charAt(slash + 1)) == 'g' &&
              s.charAt(slash + 2) == '/' &&
              CharScan.isAsciiDigit(s.charAt(slash + 3))
          if !isGalleryPath then break(true)
        cursor = dom + 8
      false

  private def findFirstNhentaiGalleryUrl(s: String, from: Int, requireBoundary: Boolean): Option[UrlScanHit] =
    val len = s.length
    boundary:
      var cursor = from
      while cursor < len do
        val dom = CharScan.indexOfIgnoreCase(s, "nhentai.", cursor)
        if dom < 0 then break(None)
        val slash = matchNhentaiTldSlash(s, dom + 8)
        if slash >= 0 &&
          slash + 3 < len &&
          CharScan.toAsciiLower(s.charAt(slash + 1)) == 'g' &&
          s.charAt(slash + 2) == '/'
        then
          val idStart = slash + 3
          val idEndRaw = CharScan.scanAsciiDigitsEnd(s, idStart, len)
          val idEnd = if idEndRaw - idStart > 7 then idStart + 7 else idEndRaw
          if idEnd > idStart then
            var endPos = idEnd
            var pageOpt: Option[PageIndex] = None
            if endPos < len && s.charAt(endPos) == '/' then
              val pStart = endPos + 1
              val pEndRaw = CharScan.scanAsciiDigitsEnd(s, pStart, len)
              val pEnd = if pEndRaw - pStart > 4 then pStart + 4 else pEndRaw
              if pEnd > pStart then
                val parsedPage = CharScan.parsePositiveAsciiInt(s, pStart, pEnd, 1, 4)
                pageOpt = PageIndex.validJumpPage(parsedPage)
                endPos = pEnd
            val boundaryOk =
              if !requireBoundary then true
              else if endPos >= len then true
              else
                val nxt = s.charAt(endPos)
                nxt == '/' || nxt == '?' || nxt == '#' || !CharScan.isAsciiWordChar(nxt)
            if boundaryOk then
              val fullEnd =
                if !requireBoundary && endPos < len && s.charAt(endPos) == '/' then endPos + 1
                else if requireBoundary && endPos < len && (s.charAt(endPos) == '/' || s.charAt(endPos) == '?' || s.charAt(endPos) == '#') then endPos + 1
                else endPos
              sanitizeGalleryId(s, idStart, idEnd, allowFourDigitsOrLess = true) match
                case Some(gid) =>
                  val fullStart = matchOptionalUrlPrefixStart(s, dom)
                  break(Some((start = fullStart, endExclusive = fullEnd, id = gid, page = pageOpt)))
                case None => ()
        cursor = dom + 8
      None

  /* Custom zero-regex extractors for parseJumpTarget dispatch */
  private object StandaloneNhentaiUrl:
    def unapply(s: String): Option[JumpMatch] =
      for
        hit <- findFirstNhentaiGalleryUrl(s, 0, requireBoundary = true)
        prefixOk = CharScan.allNonLetterOrDigit(s, 0, hit.start)
        suffixOk = CharScan.allNonLetterOrDigit(s, hit.endExclusive, s.length)
        if prefixOk && suffixOk
      yield (id = hit.id, page = hit.page)

  private object BareDigitsJump:
    def unapply(s: String): Option[JumpMatch] =
      val len = s.length
      if len < 5 || len > 7 then None
      else if CharScan.scanAsciiDigitsEnd(s, 0, len) != len then None
      else
        sanitizeGalleryId(s, 0, len, allowFourDigitsOrLess = false).map(gid => (id = gid, page = None))

  private object HashPrefixedJump:
    def unapply(s: String): Option[JumpMatch] =
      val len = s.length
      if len < 2 || s.charAt(0) != '#' then None
      else
        val idEnd = CharScan.scanAsciiDigitsEnd(s, 1, len)
        val idLen = idEnd - 1
        if idLen < 1 || idLen > 7 then None
        else
          for
            gid <- sanitizeGalleryId(s, 1, idEnd, allowFourDigitsOrLess = true)
            pg <- parseOptionalPageStrict(s, idEnd, len)
          yield (id = gid, page = pg)

  private object WrappedOrGPathJump:
    def unapply(s: String): Option[JumpMatch] =
      parseWrappedOrGPathRange(s, 0, s.length, strictPage = false)

  private def parseWrappedOrGPathRange(
      s: String,
      start: Int,
      end: Int,
      strictPage: Boolean
  ): Option[JumpMatch] =
    val len = end - start
    if len < 2 then None
    else
      val first = s.charAt(start)
      val last = s.charAt(end - 1)
      val isMatchingPair =
        (first == '(' && last == ')') ||
          (first == '[' && last == ']') ||
          (first == '{' && last == '}')
      if isMatchingPair then
        val inner = CharScan.trimmedBounds(s, start + 1, end - 1)
        val dLen = inner.end - inner.start
        if dLen >= 5 && dLen <= 7 && CharScan.scanAsciiDigitsEnd(s, inner.start, inner.end) == inner.end then
          sanitizeGalleryId(s, inner.start, inner.end, allowFourDigitsOrLess = false)
            .map(gid => (id = gid, page = None))
        else None
      else if CharScan.toAsciiLower(first) == 'g' && s.charAt(start + 1) == '/' then
        val trimmedEnd = if end > start + 2 && s.charAt(end - 1) == '/' then end - 1 else end
        val idStart = start + 2
        val idEnd = CharScan.scanAsciiDigitsEnd(s, idStart, trimmedEnd)
        val idLen = idEnd - idStart
        if idLen < 1 || idLen > 7 then None
        else
          sanitizeGalleryId(s, idStart, idEnd, allowFourDigitsOrLess = true).flatMap { gid =>
            if idEnd == trimmedEnd then Some((id = gid, page = None))
            else if s.charAt(idEnd) != '/' then None
            else
              val pStart = idEnd + 1
              val pEnd = CharScan.scanAsciiDigitsEnd(s, pStart, trimmedEnd)
              val pLen = pEnd - pStart
              if pEnd != trimmedEnd || pLen < 1 || pLen > 4 then None
              else
                val parsedPage = CharScan.parsePositiveAsciiInt(s, pStart, pEnd, 1, 4)
                PageIndex.validJumpPage(parsedPage) match
                  case Some(pi) => Some((id = gid, page = Some(pi)))
                  case None     => if strictPage then None else Some((id = gid, page = None))
          }
      else None

  private object PrefixedMessyJump:
    def unapply(s: String): Option[JumpMatch] =
      val len = s.length
      boundary:
        var i = 0
        while i < MessyPrefixesLower.length do
          val pref = MessyPrefixesLower(i)
          val pLen = pref.length
          if len > pLen && CharScan.regionEqualsIgnoreCase(s, 0, pref) then
            var baseEnd = pLen
            if pref == "magic" then
              val afterMagicWs = CharScan.skipWhitespace(s, pLen, len)
              if afterMagicWs > pLen then
                if CharScan.regionEqualsIgnoreCase(s, afterMagicWs, "numbers") then
                  baseEnd = afterMagicWs + 7
                else if CharScan.regionEqualsIgnoreCase(s, afterMagicWs, "number") then
                  baseEnd = afterMagicWs + 6
            val afterWs = CharScan.skipWhitespace(s, baseEnd, len)
            val hadLeadingSpace = afterWs > baseEnd
            val sepIsSpacedHash = afterWs < len && s.charAt(afterWs) == '#' && hadLeadingSpace
            val payloadStart =
              if afterWs < len then
                val sep = s.charAt(afterWs)
                if sep == ':' || sep == '=' || sep == '#' || sep == '-' then
                  if sepIsSpacedHash then afterWs
                  else CharScan.skipWhitespace(s, afterWs + 1, len)
                else if hadLeadingSpace then afterWs
                else -1
              else -1
            if payloadStart >= 0 && payloadStart < len then
              val payload = s.substring(payloadStart, len)
              val primary = payload match
                case HashPrefixedJump(m) => Some(m)
                case BareDigitsJump(m)   => Some(m)
                case _ => parseWrappedOrGPathRange(s, payloadStart, len, strictPage = true)
              if primary.isDefined then break(primary)
              if sepIsSpacedHash then
                val fallbackStart = CharScan.skipWhitespace(s, afterWs + 1, len)
                if fallbackStart > payloadStart && fallbackStart < len then
                  val fallbackPayload = s.substring(fallbackStart, len)
                  val fallback = fallbackPayload match
                    case HashPrefixedJump(m) => Some(m)
                    case BareDigitsJump(m)   => Some(m)
                    case _ => parseWrappedOrGPathRange(s, fallbackStart, len, strictPage = true)
                  if fallback.isDefined then break(fallback)
          i += 1
        None

  def parseJumpTarget(rawInput: String): Option[JumpMatch] =
    if rawInput == null then None
    else
      val b = CharScan.trimmedBounds(rawInput, 0, rawInput.length)
      val len = b.end - b.start
      if len == 0 || len > MaxJumpInputLength then None
      else
        val trimmed = rawInput.substring(b.start, b.end)
        if containsNonGalleryNhentaiUrl(trimmed) then None
        else
          trimmed match
            case StandaloneNhentaiUrl(m) => Some(m)
            case BareDigitsJump(m)       => Some(m)
            case HashPrefixedJump(m)     => Some(m)
            case PrefixedMessyJump(m)    => Some(m)
            case WrappedOrGPathJump(m)   => Some(m)
            case _                       => None

  def packJumpTarget(opt: Option[JumpMatch]): PackedState =
    opt match
      case None => PackedState.Absent
      case Some(m) =>
        val pageRaw = m.page.map(_.raw).getOrElse(0)
        PackedState.packTwoInts(m.id.raw, pageRaw)

  def formatHistoryToken(id: GalleryId, page: Option[PageIndex]): String =
    page match
      case Some(p) if p.isAfterFirst => s"#${id.raw}/${p.raw}"
      case _                         => s"#${id.raw}"

  def extractClipboardJumpTarget(rawClipboardText: String): Option[JumpMatch] =
    if rawClipboardText == null then None
    else
      val b = CharScan.trimmedBounds(rawClipboardText, 0, rawClipboardText.length)
      val len = b.end - b.start
      if len == 0 || len > MaxClipboardLength then None
      else
        val sample = rawClipboardText.substring(b.start, b.end)
        parseJumpTarget(sample).orElse {
          if containsNonGalleryNhentaiUrl(sample) then None
          else
            findFirstNhentaiGalleryUrl(sample, 0, requireBoundary = true)
              .map(h => (id = h.id, page = h.page))
        }

  private inline def isInlineHashPrefixForbidden(c: Char): Boolean =
    CharScan.isAsciiWordChar(c) || c == '/' || c == '#'

  private inline def isInlineBarePrefixForbidden(c: Char): Boolean =
    CharScan.isAsciiWordChar(c) || c == '/' || c == '#' || c == '.'

  private inline def isInlineBareSuffixForbidden(c: Char): Boolean =
    CharScan.isAsciiWordChar(c) || c == '.'

  /* Single-pass O(N) @tailrec scanner with zero regex backtracking */
  def findInlineJumpSpans(text: String): Array[Int] =
    if text == null || text.isEmpty || text.length > MaxInlineCommentLength then
      Array.emptyIntArray
    else
      val out = new ArrayBuffer[Int](16)
      val len = text.length

      @tailrec
      def scan(pos: Int): Unit =
        if pos >= len then ()
        else
          val c = text.charAt(pos)
          val cl = CharScan.toAsciiLower(c)
          val tryUrl =
            if cl == 'h' || cl == 'w' || cl == 'n' then
              matchInlineUrlAt(text, pos)
            else None
          tryUrl match
            case Some(hit) =>
              out += hit.start
              out += hit.endExclusive
              out += hit.id.raw
              out += hit.page.map(_.raw).getOrElse(0)
              scan(hit.endExclusive)
            case None =>
              if c == '#' then
                val prevOk = pos == 0 || !isInlineHashPrefixForbidden(text.charAt(pos - 1))
                val dStart = pos + 1
                val dEnd = CharScan.scanAsciiDigitsEnd(text, dStart, len)
                val dLen = dEnd - dStart
                val nextOk = dEnd >= len || !CharScan.isAsciiWordChar(text.charAt(dEnd))
                if prevOk && dLen >= 1 && dLen <= 7 && nextOk then
                  sanitizeGalleryId(text, dStart, dEnd, allowFourDigitsOrLess = true) match
                    case Some(gid) =>
                      out += pos
                      out += dEnd
                      out += gid.raw
                      out += 0
                      scan(dEnd)
                    case None =>
                      scan(dEnd)
                else
                  scan(pos + 1)
              else if CharScan.isAsciiDigit(c) then
                val prevOk = pos == 0 || !isInlineBarePrefixForbidden(text.charAt(pos - 1))
                val dEnd = CharScan.scanAsciiDigitsEnd(text, pos, len)
                val dLen = dEnd - pos
                val nextOk = dEnd >= len || !isInlineBareSuffixForbidden(text.charAt(dEnd))
                if prevOk && dLen >= 5 && dLen <= 7 && nextOk then
                  sanitizeGalleryId(text, pos, dEnd, allowFourDigitsOrLess = false) match
                    case Some(gid) if gid.raw <= MaxBareInlineId =>
                      out += pos
                      out += dEnd
                      out += gid.raw
                      out += 0
                      scan(dEnd)
                    case _ =>
                      scan(dEnd)
                else
                  scan(dEnd)
              else
                scan(pos + 1)

      scan(0)
      out.toArray

  private def matchInlineUrlAt(s: String, start: Int): Option[UrlScanHit] =
    val len = s.length
    var cursor = start
    if CharScan.regionEqualsIgnoreCase(s, cursor, "https://") then cursor += 8
    else if CharScan.regionEqualsIgnoreCase(s, cursor, "http://") then cursor += 7
    if CharScan.regionEqualsIgnoreCase(s, cursor, "www.") then cursor += 4
    if !CharScan.regionEqualsIgnoreCase(s, cursor, "nhentai.") then None
    else
      val slash = matchNhentaiTldSlash(s, cursor + 8)
      if slash < 0 || slash + 3 >= len then None
      else if CharScan.toAsciiLower(s.charAt(slash + 1)) != 'g' || s.charAt(slash + 2) != '/' then None
      else
        val idStart = slash + 3
        val idEndRaw = CharScan.scanAsciiDigitsEnd(s, idStart, len)
        val idEnd = if idEndRaw - idStart > 7 then idStart + 7 else idEndRaw
        if idEnd <= idStart then None
        else
          sanitizeGalleryId(s, idStart, idEnd, allowFourDigitsOrLess = true).map { gid =>
            var endPos = idEnd
            var pageOpt: Option[PageIndex] = None
            if endPos < len && s.charAt(endPos) == '/' then
              val pStart = endPos + 1
              val pEndRaw = CharScan.scanAsciiDigitsEnd(s, pStart, len)
              val pEnd = if pEndRaw - pStart > 4 then pStart + 4 else pEndRaw
              if pEnd > pStart then
                val parsedPage = CharScan.parsePositiveAsciiInt(s, pStart, pEnd, 1, 4)
                pageOpt = PageIndex.validJumpPage(parsedPage)
                endPos = pEnd
            if endPos < len && s.charAt(endPos) == '/' then endPos += 1
            (start = start, endExclusive = endPos, id = gid, page = pageOpt)
          }

  private def belongsToSite(hostLower: String, siteRaw: String): Boolean =
    if hostLower.isEmpty || siteRaw == null || siteRaw.isEmpty then false
    else
      val siteLower = CharScan.toAsciiLowerTrimmed(siteRaw)
      siteLower.nonEmpty && (
        hostLower == siteLower ||
          (hostLower.length > siteLower.length + 1 &&
            hostLower.charAt(hostLower.length - siteLower.length - 1) == '.' &&
            hostLower.endsWith(siteLower))
      )

  private def splitRawUrlParts(rawUrl: String): Option[(hostLower: String, rawPath: String, rawQuery: String)] =
    val b = CharScan.trimmedBounds(rawUrl, 0, rawUrl.length)
    if b.start >= b.end then None
    else
      val trimmed = rawUrl.substring(b.start, b.end)
      val tLen = trimmed.length
      var hasBadChar = false
      var ci = 0
      while ci < tLen && !hasBadChar do
        val ch = trimmed.charAt(ci)
        if ch <= ' ' || ch == '<' || ch == '>' || ch == '"' then hasBadChar = true
        ci += 1
      if hasBadChar then None
      else
        val schemeIdx = trimmed.indexOf("://")
        if schemeIdx <= 0 || !CharScan.isAsciiAlpha(trimmed.charAt(0)) then None
        else
          var schemeOk = true
          var si = 1
          while si < schemeIdx && schemeOk do
            val sc = trimmed.charAt(si)
            if !CharScan.isAsciiAlphaNum(sc) && sc != '+' && sc != '-' && sc != '.' then
              schemeOk = false
            si += 1
          if !schemeOk then None
          else
            val authStart = schemeIdx + 3
            var authEnd = authStart
            while authEnd < tLen &&
              trimmed.charAt(authEnd) != '/' &&
              trimmed.charAt(authEnd) != '?' &&
              trimmed.charAt(authEnd) != '#'
            do authEnd += 1
            if authEnd <= authStart then None
            else
              val authority = trimmed.substring(authStart, authEnd)
              val atIdx = authority.lastIndexOf('@')
              val hostPort = if atIdx >= 0 then authority.substring(atIdx + 1) else authority
              var portOk = true
              val hostOnly =
                if hostPort.startsWith("[") then
                  val closeIdx = hostPort.indexOf(']')
                  if closeIdx > 0 then
                    if closeIdx + 1 < hostPort.length then
                      if hostPort.charAt(closeIdx + 1) != ':' then portOk = false
                      else
                        val pStart = closeIdx + 2
                        if pStart < hostPort.length &&
                          CharScan.scanAsciiDigitsEnd(hostPort, pStart, hostPort.length) != hostPort.length
                        then portOk = false
                    hostPort.substring(0, closeIdx + 1)
                  else
                    portOk = false
                    ""
                else
                  val colonIdx = hostPort.indexOf(':')
                  if colonIdx >= 0 then
                    val pStart = colonIdx + 1
                    if pStart < hostPort.length &&
                      CharScan.scanAsciiDigitsEnd(hostPort, pStart, hostPort.length) != hostPort.length
                    then portOk = false
                    hostPort.substring(0, colonIdx)
                  else hostPort
              val hostLower = if portOk then CharScan.toAsciiLowerTrimmed(hostOnly) else ""
              if hostLower.isEmpty then None
              else
                val fragIdx = trimmed.indexOf('#', authEnd)
                val beforeFrag = if fragIdx >= 0 then fragIdx else tLen
                val qIdx = trimmed.indexOf('?', authEnd)
                val (rawPath, rawQuery) =
                  if qIdx >= 0 && qIdx < beforeFrag then
                    (trimmed.substring(authEnd, qIdx), trimmed.substring(qIdx + 1, beforeFrag))
                  else
                    (trimmed.substring(authEnd, beforeFrag), "")
                Some((hostLower = hostLower, rawPath = rawPath, rawQuery = rawQuery))

  private def splitNonBlankDecodedSegments(rawPath: String): IArray[String] =
    if rawPath.isEmpty then IArray.empty
    else
      val buf = new ArrayBuffer[String](4)
      val len = rawPath.length
      @tailrec
      def loop(start: Int): Unit =
        if start >= len then ()
        else
          val slash = rawPath.indexOf('/', start)
          val end = if slash < 0 then len else slash
          val b = CharScan.trimmedBounds(rawPath, start, end)
          if b.end > b.start then
            buf += CharScan.percentDecodeUtf8(rawPath.substring(start, end))
          if slash >= 0 then loop(slash + 1)
      loop(0)
      IArray.unsafeFromArray(buf.toArray)

  private def parseQueryParams(rawQuery: String): Map[String, String] =
    if rawQuery.isEmpty then Map.empty
    else
      val b = Map.newBuilder[String, String]
      val len = rawQuery.length
      @tailrec
      def loop(start: Int): Unit =
        if start >= len then ()
        else
          val amp = rawQuery.indexOf('&', start)
          val end = if amp < 0 then len else amp
          val trim = CharScan.trimmedBounds(rawQuery, start, end)
          if trim.end > trim.start then
            val eq = rawQuery.indexOf('=', start)
            val (kRaw, vRaw) =
              if eq >= start && eq < end then
                (rawQuery.substring(start, eq), rawQuery.substring(eq + 1, end))
              else
                (rawQuery.substring(start, end), "")
            val k = CharScan.percentDecodeUtf8(kRaw)
            if k.nonEmpty then b += (k -> CharScan.percentDecodeUtf8(vRaw))
          if amp >= 0 then loop(amp + 1)
      loop(0)
      b.result()

  private def parseTagFeed(
      tagType: TagNamespace,
      segments: IArray[String],
      querySort: SortKind
  ): Option[NavigationTarget] =
    if segments.length < 2 then None
    else
      val rawSlug = segments(1)
      val tb = CharScan.trimmedBounds(rawSlug, 0, rawSlug.length)
      if tb.end <= tb.start then None
      else
        val slug = rawSlug.substring(tb.start, tb.end).replace('-', ' ')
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
    if rawUrl == null then None
    else
      for
        parts <- splitRawUrlParts(rawUrl)
        if belongsToSite(parts.hostLower, configuredMirror) || belongsToSite(parts.hostLower, originalHost)
        segments = splitNonBlankDecodedSegments(parts.rawPath)
        queryParams = parseQueryParams(parts.rawQuery)
        sortFromQuery = SortKind.findFromAddition(queryParams.getOrElse("sort", ""))
        target <- routeSegments(segments, queryParams, sortFromQuery)
      yield target

  private def routeSegments(
      segments: IArray[String],
      queryParams: Map[String, String],
      sortFromQuery: SortKind
  ): Option[NavigationTarget] =
    if segments.isEmpty then Some(NavigationTarget.Home)
    else
      CharScan.toAsciiLowerTrimmed(segments(0)) match
        case "favorites" => Some(NavigationTarget.Favorites)
        case "random"    => Some(NavigationTarget.Random)
        case "search" =>
          val rawQ = queryParams.get("q").orElse(queryParams.get("query")).getOrElse("")
          val b = CharScan.trimmedBounds(rawQ, 0, rawQ.length)
          Some(NavigationTarget.Search(rawQ.substring(b.start, b.end), sortFromQuery))
        case "g" =>
          if segments.length < 2 then None
          else
            val idStr = segments(1)
            val idInt = CharScan.parsePositiveAsciiInt(idStr, 0, idStr.length, 1, 9)
            GalleryId.fromPositive(idInt).map { gid =>
              val pageOpt =
                if segments.length >= 3 then
                  val pStr = segments(2)
                  val pInt = CharScan.parsePositiveAsciiInt(pStr, 0, pStr.length, 1, 6)
                  if pInt >= 1 then Some(PageIndex(pInt)) else None
                else None
              pageOpt match
                case Some(pi) => NavigationTarget.ReaderPage(gid, pi)
                case None     => NavigationTarget.GalleryDetail(gid)
            }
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

  @inline
  def encodeNavigationTargetKind(target: NavigationTarget): Int =
    target match
      case NavigationTarget.Home                => 0
      case NavigationTarget.Favorites           => 1
      case NavigationTarget.Random              => 2
      case NavigationTarget.Search(_, _)        => 3
      case NavigationTarget.TagFeed(_, _, _)    => 4
      case NavigationTarget.GalleryDetail(_)    => 5
      case NavigationTarget.ReaderPage(_, _)    => 6
      case NavigationTarget.ManageTags(_)       => 7

  def sortKindFromOrdinal(ord: Int): SortKind =
    (ord: @switch) match
      case 0 => SortKind.RecentAllTime
      case 1 => SortKind.PopularAllTime
      case 2 => SortKind.PopularWeekly
      case 3 => SortKind.PopularDaily
      case 4 => SortKind.PopularMonth
      case _ => SortKind.RecentAllTime
