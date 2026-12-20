package com.kana.meta.scalacore.query

import scala.annotation.{switch, tailrec}
import scala.collection.mutable.ArrayBuffer
import scala.util.boundary, boundary.break

/*
 * Closed format ADT matching GalleryPagesCodec.Format ordinals:
 * 0=V2Relative, 1=FavoriteSummaryJson, 2=LegacyAbsoluteUrl, 3=PreV2Compact, 4=Empty.
 */
enum GalleryPagesFormat(val code: Int) derives CanEqual:
  case V2Relative extends GalleryPagesFormat(0)
  case FavoriteSummaryJson extends GalleryPagesFormat(1)
  case LegacyAbsoluteUrl extends GalleryPagesFormat(2)
  case PreV2Compact extends GalleryPagesFormat(3)
  case Empty extends GalleryPagesFormat(4)

object GalleryPagesFormat:
  def fromCode(code: Int): GalleryPagesFormat =
    (code: @switch) match
      case 0 => V2Relative
      case 1 => FavoriteSummaryJson
      case 2 => LegacyAbsoluteUrl
      case 3 => PreV2Compact
      case _ => Empty

final case class DecodedGalleryPages(
    format: GalleryPagesFormat,
    declaredCount: Int,
    coverUrl: String,
    thumbnailUrl: String,
    pageImageUrls: Array[String],
    pageThumbUrls: Array[String],
    summaryJson: Option[String],
    needsApiRefresh: Boolean
)

/*
 * Pure zero-regex codec for V2 relative gallery page strings, legacy absolute
 * URL lists, and favorite summary payloads. CDN/mirror hosts are passed
 * explicitly as pure parameters for complete referential transparency.
 */
object GalleryPagesCodecEngine:

  val FavoriteSummaryPrefix: String = "favorite-summary:"
  val DefaultOriginalHost: String = "nhentai.net"
  private val EmptyStrArr: Array[String] = new Array[String](0)

  private inline def effectiveHost(raw: String, fallback: String): String =
    if raw == null || OnlineQueryAst.isUnicodeBlank(raw) then fallback else raw

  def detectFormat(raw: String): GalleryPagesFormat =
    if raw == null || OnlineQueryAst.isUnicodeBlank(raw) then GalleryPagesFormat.Empty
    else if raw.startsWith(FavoriteSummaryPrefix) then GalleryPagesFormat.FavoriteSummaryJson
    else
      val firstSemi = raw.indexOf(';')
      if firstSemi >= 0 then
        val afterFirst = firstSemi + 1
        if raw.startsWith("http://", afterFirst) || raw.startsWith("https://", afterFirst) then
          GalleryPagesFormat.LegacyAbsoluteUrl
        else if raw.indexOf('/') >= 0 then
          GalleryPagesFormat.V2Relative
        else
          GalleryPagesFormat.PreV2Compact
      else
        GalleryPagesFormat.PreV2Compact

  def normalizeImageHost(
      url: String,
      baseHost: String,
      originalHost: String,
      imageHost: String,
      thumbHost: String
  ): String =
    if url == null then ""
    else if OnlineQueryAst.isUnicodeBlank(url) then url
    else
      val out = OnlineQueryAst.trimUnicode(url)
      val orig = effectiveHost(originalHost, DefaultOriginalHost)
      val host = effectiveHost(baseHost, orig)
      val imgHost = effectiveHost(imageHost, "i." + host)
      val thmHost = effectiveHost(thumbHost, "t." + host)
      val checkOriginal = host != orig
      val len = out.length

      @tailrec
      def loop(searchFrom: Int, copyFrom: Int, sb: java.lang.StringBuilder): String =
        if searchFrom >= len then
          if sb == null then out
          else
            sb.append(out, copyFrom, len)
            sb.toString
        else
          val sep = out.indexOf("://", searchFrom)
          if sep < 0 then
            if sb == null then out
            else
              sb.append(out, copyFrom, len)
              sb.toString
          else
            val subIdx = sep + 3
            var matched = false
            var nextSearch = subIdx
            var nextCopy = copyFrom
            var nextSb = sb
            if subIdx + 3 < len then
              val kind = out.charAt(subIdx)
              val digit = out.charAt(subIdx + 1)
              if (kind == 'i' || kind == 't') && digit >= '1' && digit <= '4' && out.charAt(subIdx + 2) == '.' then
                val hostStart = subIdx + 3
                val matchedLen =
                  if host.nonEmpty && out.regionMatches(false, hostStart, host, 0, host.length) then host.length
                  else if checkOriginal && orig.nonEmpty && out.regionMatches(false, hostStart, orig, 0, orig.length) then orig.length
                  else -1
                if matchedLen > 0 then
                  val replacement = if kind == 'i' then imgHost else thmHost
                  if nextSb == null then nextSb = new java.lang.StringBuilder(len)
                  nextSb.append(out, copyFrom, subIdx)
                  nextSb.append(replacement)
                  nextCopy = hostStart + matchedLen
                  nextSearch = nextCopy
                  matched = true
            if matched then loop(nextSearch, nextCopy, nextSb)
            else loop(subIdx, copyFrom, sb)

      loop(0, 0, null)

  def encodeV2Relative(
      coverUrl: String,
      thumbnailUrl: String,
      pageImageUrls: IArray[String]
  ): String =
    val n = pageImageUrls.length
    val sb = new java.lang.StringBuilder(48 + n * 12)
    sb.append(n).append(';')
    appendRelativeTail(sb, if coverUrl == null then "" else coverUrl)
    sb.append(';')
    appendRelativeTail(sb, if thumbnailUrl == null then "" else thumbnailUrl)
    sb.append(';')
    var i = 0
    while i < n do
      val u = pageImageUrls(i)
      appendRelativeTail(sb, if u == null then "" else u)
      sb.append(';')
      i += 1
    sb.toString

  def decodeHeaderOnly(
      raw: String,
      mediaId: Int,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedGalleryPages =
    decodeInternal(
      raw = raw,
      mediaId = mediaId,
      includePages = false,
      imageHost = imageHost,
      thumbHost = thumbHost,
      baseHost = baseHost,
      originalHost = originalHost
    )

  def decode(
      raw: String,
      mediaId: Int,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedGalleryPages =
    decodeInternal(
      raw = raw,
      mediaId = mediaId,
      includePages = true,
      imageHost = imageHost,
      thumbHost = thumbHost,
      baseHost = baseHost,
      originalHost = originalHost
    )

  private def decodeInternal(
      raw: String,
      mediaId: Int,
      includePages: Boolean,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedGalleryPages =
    val format = detectFormat(raw)
    format match
      case GalleryPagesFormat.Empty =>
        DecodedGalleryPages(
          format = GalleryPagesFormat.Empty,
          declaredCount = 0,
          coverUrl = "",
          thumbnailUrl = "",
          pageImageUrls = EmptyStrArr,
          pageThumbUrls = EmptyStrArr,
          summaryJson = None,
          needsApiRefresh = true
        )
      case GalleryPagesFormat.FavoriteSummaryJson =>
        DecodedGalleryPages(
          format = GalleryPagesFormat.FavoriteSummaryJson,
          declaredCount = 0,
          coverUrl = "",
          thumbnailUrl = "",
          pageImageUrls = EmptyStrArr,
          pageThumbUrls = EmptyStrArr,
          summaryJson = Some(raw.substring(FavoriteSummaryPrefix.length)),
          needsApiRefresh = true
        )
      case GalleryPagesFormat.PreV2Compact =>
        DecodedGalleryPages(
          format = GalleryPagesFormat.PreV2Compact,
          declaredCount = 0,
          coverUrl = "",
          thumbnailUrl = "",
          pageImageUrls = EmptyStrArr,
          pageThumbUrls = EmptyStrArr,
          summaryJson = None,
          needsApiRefresh = true
        )
      case GalleryPagesFormat.LegacyAbsoluteUrl | GalleryPagesFormat.V2Relative =>
        val len = raw.length
        var pos = 0
        var tokenIndex = 0
        var declared = 0
        var rawCover: String = null
        var rawThumb: String = null
        var pagesStartPos = len

        boundary:
          while pos < len && tokenIndex < 3 do
            val nextSemi = raw.indexOf(';', pos)
            val end = if nextSemi >= 0 then nextSemi else len
            if end > pos then
              (tokenIndex: @switch) match
                case 0 => declared = parseNonNegativeInt(raw, pos, end)
                case 1 => rawCover = raw.substring(pos, end)
                case 2 => rawThumb = raw.substring(pos, end)
                case _ => ()
              tokenIndex += 1
              if tokenIndex == 3 then
                pagesStartPos = if nextSemi >= 0 then nextSemi + 1 else len
                break(())
            if nextSemi < 0 then break(())
            pos = nextSemi + 1

        if tokenIndex < 3 || rawCover == null || rawThumb == null then
          DecodedGalleryPages(
            format = format,
            declaredCount = declared,
            coverUrl = "",
            thumbnailUrl = "",
            pageImageUrls = EmptyStrArr,
            pageThumbUrls = EmptyStrArr,
            summaryJson = None,
            needsApiRefresh = true
          )
        else
          val orig = effectiveHost(originalHost, DefaultOriginalHost)
          val host = effectiveHost(baseHost, orig)
          val effImgHost = effectiveHost(imageHost, "i." + host)
          val effThumbHost = effectiveHost(thumbHost, "t." + host)

          format match
            case GalleryPagesFormat.LegacyAbsoluteUrl =>
              val cover = normalizeImageHost(rawCover, host, orig, effImgHost, effThumbHost)
              val thumb = normalizeImageHost(rawThumb, host, orig, effImgHost, effThumbHost)
              if !includePages then
                val count = if declared > 0 then declared else countRemainingTokens(raw, pagesStartPos)
                DecodedGalleryPages(
                  format = GalleryPagesFormat.LegacyAbsoluteUrl,
                  declaredCount = count,
                  coverUrl = cover,
                  thumbnailUrl = thumb,
                  pageImageUrls = EmptyStrArr,
                  pageThumbUrls = EmptyStrArr,
                  summaryJson = None,
                  needsApiRefresh = false
                )
              else
                val cap = if declared > 8 then declared else 8
                val imgs = new ArrayBuffer[String](cap)
                val thumbs = new ArrayBuffer[String](cap)

                @tailrec
                def scanLegacy(pPos: Int): Unit =
                  if pPos < len then
                    val nextSemi = raw.indexOf(';', pPos)
                    val end = if nextSemi >= 0 then nextSemi else len
                    if end > pPos then
                      val url = normalizeImageHost(raw.substring(pPos, end), host, orig, effImgHost, effThumbHost)
                      imgs += url
                      thumbs += url
                    if nextSemi >= 0 then scanLegacy(nextSemi + 1)

                scanLegacy(pagesStartPos)
                val imgArr = imgs.toArray
                val thumbArr = thumbs.toArray
                DecodedGalleryPages(
                  format = GalleryPagesFormat.LegacyAbsoluteUrl,
                  declaredCount = if declared >= imgArr.length then declared else imgArr.length,
                  coverUrl = cover,
                  thumbnailUrl = thumb,
                  pageImageUrls = imgArr,
                  pageThumbUrls = thumbArr,
                  summaryJson = None,
                  needsApiRefresh = false
                )

            case GalleryPagesFormat.V2Relative =>
              val thumbBase = s"https://$effThumbHost/galleries/$mediaId"
              val cover = appendBaseAndTail(thumbBase, rawCover)
              val thumb = appendBaseAndTail(thumbBase, rawThumb)
              if !includePages then
                val count = if declared > 0 then declared else countRemainingTokens(raw, pagesStartPos)
                DecodedGalleryPages(
                  format = GalleryPagesFormat.V2Relative,
                  declaredCount = count,
                  coverUrl = cover,
                  thumbnailUrl = thumb,
                  pageImageUrls = EmptyStrArr,
                  pageThumbUrls = EmptyStrArr,
                  summaryJson = None,
                  needsApiRefresh = false
                )
              else
                val imgBase = s"https://$effImgHost/galleries/$mediaId"
                val cap = if declared > 8 then declared else 8
                val imgs = new ArrayBuffer[String](cap)
                val thumbs = new ArrayBuffer[String](cap)

                @tailrec
                def scanV2(pPos: Int, idx: Int): Unit =
                  if pPos < len then
                    val nextSemi = raw.indexOf(';', pPos)
                    val end = if nextSemi >= 0 then nextSemi else len
                    var nextIdx = idx
                    if end > pPos then
                      val tStart = trimAsciiStart(raw, pPos, end)
                      val tEnd = trimAsciiEnd(raw, tStart, end)
                      if tEnd > tStart then
                        val normalizedTail = normalizeRelativePageTail(raw, tStart, tEnd)
                        val fullSb = new java.lang.StringBuilder(imgBase.length + normalizedTail.length)
                        fullSb.append(imgBase).append(normalizedTail)
                        val pageThumb = buildPageThumbUrl(
                          thumbBase = thumbBase,
                          raw = normalizedTail,
                          tStart = 0,
                          tEnd = normalizedTail.length,
                          hasLeadingSlash = true,
                          oneBasedPage = idx + 1
                        )
                        imgs += fullSb.toString
                        thumbs += pageThumb
                        nextIdx = idx + 1
                    if nextSemi >= 0 then scanV2(nextSemi + 1, nextIdx)

                scanV2(pagesStartPos, 0)
                val imgArr = imgs.toArray
                val thumbArr = thumbs.toArray
                DecodedGalleryPages(
                  format = GalleryPagesFormat.V2Relative,
                  declaredCount = if declared >= imgArr.length then declared else imgArr.length,
                  coverUrl = cover,
                  thumbnailUrl = thumb,
                  pageImageUrls = imgArr,
                  pageThumbUrls = thumbArr,
                  summaryJson = None,
                  needsApiRefresh = false
                )

            case GalleryPagesFormat.Empty | GalleryPagesFormat.FavoriteSummaryJson | GalleryPagesFormat.PreV2Compact =>
              DecodedGalleryPages(
                format = format,
                declaredCount = 0,
                coverUrl = "",
                thumbnailUrl = "",
                pageImageUrls = EmptyStrArr,
                pageThumbUrls = EmptyStrArr,
                summaryJson = None,
                needsApiRefresh = true
              )

  @tailrec
  private def trimAsciiStart(s: String, pos: Int, end: Int): Int =
    if pos < end && s.charAt(pos) <= ' ' then trimAsciiStart(s, pos + 1, end)
    else pos

  @tailrec
  private def trimAsciiEnd(s: String, start: Int, pos: Int): Int =
    if pos > start && s.charAt(pos - 1) <= ' ' then trimAsciiEnd(s, start, pos - 1)
    else pos

  private def countRemainingTokens(raw: String, startPos: Int): Int =
    val len = raw.length
    @tailrec
    def loop(pos: Int, count: Int): Int =
      if pos >= len then count
      else
        val nextSemi = raw.indexOf(';', pos)
        val end = if nextSemi >= 0 then nextSemi else len
        val nextCount = if end > pos then count + 1 else count
        if nextSemi < 0 then nextCount
        else loop(nextSemi + 1, nextCount)
    loop(startPos, 0)

  private def parseNonNegativeInt(raw: String, start: Int, end: Int): Int =
    val s = trimAsciiStart(raw, start, end)
    val e = trimAsciiEnd(raw, s, end)
    if s >= e then 0
    else
      @tailrec
      def loop(i: Int, acc: Long): Int =
        if i >= e then acc.toInt
        else
          val d = raw.charAt(i) - '0'
          if d < 0 || d > 9 then 0
          else
            val next = acc * 10L + d.toLong
            if next > Int.MaxValue.toLong then 0
            else loop(i + 1, next)
      loop(s, 0L)

  private def appendRelativeTail(sb: java.lang.StringBuilder, urlOrPath: String): Unit =
    val s = trimAsciiStart(urlOrPath, 0, urlOrPath.length)
    val e = trimAsciiEnd(urlOrPath, s, urlOrPath.length)
    if s >= e then
      val _ = sb.append("/cover.jpg")
    else
      @tailrec
      def findLastSlash(i: Int): Int =
        if i < s then -1
        else
          val c = urlOrPath.charAt(i)
          if c == '/' || c == '\\' then i
          else findLastSlash(i - 1)

      val slash = findLastSlash(e - 1)
      val nameStart = if slash >= s then slash + 1 else s
      val _ = sb.append(normalizeRelativePageTail(urlOrPath, nameStart, e))

  private def normalizeRelativePageTail(src: String, start: Int, end: Int): String =
    val s =
      if start < end && (src.charAt(start) == '/' || src.charAt(start) == '\\') then start + 1
      else start
    if s >= end then "/cover.jpg"
    else
      @tailrec
      def findLastDot(i: Int): Int =
        if i < s then -1
        else if src.charAt(i) == '.' then i
        else findLastDot(i - 1)

      val dot = findLastDot(end - 1)
      val copyFrom =
        if dot > s then
          @tailrec
          def isAllDigits(i: Int): Boolean =
            if i >= dot then true
            else
              val c = src.charAt(i)
              if c < '0' || c > '9' then false
              else isAllDigits(i + 1)

          if isAllDigits(s) then
            @tailrec
            def skipLeadingZeros(i: Int): Int =
              if i < dot - 1 && src.charAt(i) == '0' then skipLeadingZeros(i + 1)
              else i
            skipLeadingZeros(s)
          else s
        else s

      val sb = new java.lang.StringBuilder((end - copyFrom) + 1)
      sb.append('/').append(src, copyFrom, end)
      sb.toString

  private def appendBaseAndTail(base: String, token: String): String =
    val s = trimAsciiStart(token, 0, token.length)
    val e = trimAsciiEnd(token, s, token.length)
    val hasSlash = s < e && token.charAt(s) == '/'
    val sb = new java.lang.StringBuilder(base.length + (e - s) + (if hasSlash then 0 else 1))
    sb.append(base)
    if !hasSlash then
      val _ = sb.append('/')
    sb.append(token, s, e)
    sb.toString

  private def buildPageThumbUrl(
      thumbBase: String,
      raw: String,
      tStart: Int,
      tEnd: Int,
      hasLeadingSlash: Boolean,
      oneBasedPage: Int
  ): String =
    val stemStart = if hasLeadingSlash then tStart + 1 else tStart

    @tailrec
    def findFirstDot(i: Int): Int =
      if i >= tEnd then -1
      else if raw.charAt(i) == '.' then i
      else findFirstDot(i + 1)

    val dot = findFirstDot(stemStart)
    if dot <= stemStart then
      val sb = new java.lang.StringBuilder(thumbBase.length + 14)
      sb.append(thumbBase).append('/').append(oneBasedPage).append("t.jpg")
      sb.toString
    else
      val sb = new java.lang.StringBuilder(thumbBase.length + (tEnd - stemStart) + 2)
      sb.append(thumbBase)
        .append('/')
        .append(raw, stemStart, dot)
        .append('t')
        .append(raw, dot, tEnd)
      sb.toString
