package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.{CharScan, MutExt, SoaGuards}
import MutExt.*
import SoaGuards.EmptyStrings
import java.util.ArrayList
import scala.annotation.{switch, tailrec}

/*
 * Closed JVM enum matching GalleryPagesCodec.Format ordinals:
 * 0=V2Relative, 1=FavoriteSummaryJson, 2=LegacyAbsoluteUrl, 3=PreV2Compact, 4=Empty.
 */
enum GalleryPagesFormat extends java.lang.Enum[GalleryPagesFormat]:
  case V2Relative, FavoriteSummaryJson, LegacyAbsoluteUrl, PreV2Compact, Empty
  inline def code: Int = this.ordinal

object GalleryPagesFormat:
  inline given CanEqual[GalleryPagesFormat, GalleryPagesFormat] = CanEqual.derived

final class DecodedGalleryPages(
    val format: GalleryPagesFormat,
    val declaredCount: Int,
    val coverUrl: String,
    val thumbnailUrl: String,
    val pageImageUrls: Array[String],
    val pageThumbUrls: Array[String],
    val summaryJson: String,
    val needsApiRefresh: Boolean
)

/*
 * Pure zero-regex, zero-Predef codec for V2 relative gallery page strings,
 * legacy absolute URL lists, and favorite summary payloads. CDN/mirror hosts
 * are passed explicitly as pure parameters for complete referential transparency.
 */
object GalleryPagesCodecEngine:

  final val FavoriteSummaryPrefix: String = "favorite-summary:"
  final val DefaultOriginalHost: String = "nhentai.net"

  private final class ParsedHeader(
      val declared: Int,
      val rawCover: String,
      val rawThumb: String,
      val pagesStartPos: Int
  )

  private inline def effectiveHost(raw: String, fallback: String): String =
    if CharScan.isBlank(raw) then fallback else raw

  private def toStringArray(list: ArrayList[String]): Array[String] =
    if list.isEmpty then EmptyStrings
    else list.toArray(new Array[String](list.size()))

  private def emptyResult(
      format: GalleryPagesFormat,
      declaredCount: Int = 0,
      summaryJson: String = null
  ): DecodedGalleryPages =
    new DecodedGalleryPages(
      format = format,
      declaredCount = declaredCount,
      coverUrl = "",
      thumbnailUrl = "",
      pageImageUrls = EmptyStrings,
      pageThumbUrls = EmptyStrings,
      summaryJson = summaryJson,
      needsApiRefresh = true
    )

  private def resolvedResult(
      format: GalleryPagesFormat,
      declaredCount: Int,
      coverUrl: String,
      thumbnailUrl: String,
      pageImageUrls: Array[String],
      pageThumbUrls: Array[String]
  ): DecodedGalleryPages =
    new DecodedGalleryPages(
      format = format,
      declaredCount = declaredCount,
      coverUrl = coverUrl,
      thumbnailUrl = thumbnailUrl,
      pageImageUrls = pageImageUrls,
      pageThumbUrls = pageThumbUrls,
      summaryJson = null,
      needsApiRefresh = false
    )

  def detectFormat(raw: String): GalleryPagesFormat =
    if CharScan.isBlank(raw) then GalleryPagesFormat.Empty
    else if raw.startsWith(FavoriteSummaryPrefix) then GalleryPagesFormat.FavoriteSummaryJson
    else
      val firstSemi = raw.indexOf(';')
      if firstSemi < 0 then GalleryPagesFormat.PreV2Compact
      else
        val afterFirst = firstSemi + 1
        if raw.startsWith("http://", afterFirst) || raw.startsWith("https://", afterFirst) then
          GalleryPagesFormat.LegacyAbsoluteUrl
        else if raw.indexOf('/') >= 0 then GalleryPagesFormat.V2Relative
        else GalleryPagesFormat.PreV2Compact

  private def matchLegacyCdnHostEnd(
      out: String,
      subIdx: Int,
      host: String,
      orig: String,
      checkOriginal: Boolean
  ): Int =
    if subIdx + 3 >= out.length then return -1
    val kind = out.charAt(subIdx)
    val digit = out.charAt(subIdx + 1)
    if (kind != 'i' && kind != 't') || digit < '1' || digit > '4' || out.charAt(subIdx + 2) != '.' then
      return -1
    val hostStart = subIdx + 3
    if !host.isEmpty && out.regionMatches(false, hostStart, host, 0, host.length) then
      hostStart + host.length
    else if checkOriginal && !orig.isEmpty && out.regionMatches(false, hostStart, orig, 0, orig.length) then
      hostStart + orig.length
    else -1

  def normalizeImageHost(
      url: String,
      baseHost: String,
      originalHost: String,
      imageHost: String,
      thumbHost: String
  ): String =
    if url == null then return ""
    if CharScan.isBlank(url) then return url
    val out = CharScan.trim(url)
    val orig = effectiveHost(originalHost, DefaultOriginalHost)
    val host = effectiveHost(baseHost, orig)
    val imgHost = effectiveHost(imageHost, "i." + host)
    val thmHost = effectiveHost(thumbHost, "t." + host)
    val checkOriginal = host != orig
    val len = out.length

    var searchFrom = 0
    var copyFrom = 0
    var sb: java.lang.StringBuilder = null
    while searchFrom < len do
      val sep = out.indexOf("://", searchFrom)
      if sep < 0 then searchFrom = len
      else
        val subIdx = sep + 3
        val matchedEnd = matchLegacyCdnHostEnd(out, subIdx, host, orig, checkOriginal)
        if matchedEnd > 0 then
          if sb == null then sb = new java.lang.StringBuilder(len)
          sb.putSub(out, copyFrom, subIdx)
          sb.put(if out.charAt(subIdx) == 'i' then imgHost else thmHost)
          copyFrom = matchedEnd
          searchFrom = matchedEnd
        else
          searchFrom = subIdx

    if sb == null then out
    else
      sb.putSub(out, copyFrom, len)
      sb.toString

  def encodeV2Relative(
      coverUrl: String,
      thumbnailUrl: String,
      pageImageUrls: IArray[String]
  ): String =
    val n = pageImageUrls.length
    val sb = new java.lang.StringBuilder(48 + n * 12)
    sb.putInt(n)
    sb.putChar(';')
    appendRelativeTail(sb, CharScan.nonNull(coverUrl))
    sb.putChar(';')
    appendRelativeTail(sb, CharScan.nonNull(thumbnailUrl))
    sb.putChar(';')
    var i = 0
    while i < n do
      appendRelativeTail(sb, CharScan.nonNull(pageImageUrls(i)))
      sb.putChar(';')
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
    decodeInternal(raw, mediaId, includePages = false, imageHost, thumbHost, baseHost, originalHost)

  def decode(
      raw: String,
      mediaId: Int,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedGalleryPages =
    decodeInternal(raw, mediaId, includePages = true, imageHost, thumbHost, baseHost, originalHost)

  private def parseHeader(raw: String): ParsedHeader =
    val len = raw.length
    var pos = 0
    var tokenIndex = 0
    var declared = 0
    var rawCover: String = null
    var rawThumb: String = null
    while pos < len do
      val nextSemi = raw.indexOf(';', pos)
      val end = if nextSemi >= 0 then nextSemi else len
      if end > pos then
        (tokenIndex: @switch) match
          case 0 => declared = parseNonNegativeInt(raw, pos, end)
          case 1 => rawCover = raw.substring(pos, end)
          case 2 =>
            rawThumb = raw.substring(pos, end)
            val pagesStart = if nextSemi >= 0 then nextSemi + 1 else len
            return new ParsedHeader(declared, rawCover, rawThumb, pagesStart)
          case _ => ()
        tokenIndex += 1
      if nextSemi < 0 then return new ParsedHeader(declared, rawCover, rawThumb, len)
      pos = nextSemi + 1
    new ParsedHeader(declared, rawCover, rawThumb, len)

  private def decodeInternal(
      raw: String,
      mediaId: Int,
      includePages: Boolean,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedGalleryPages =
    detectFormat(raw) match
      case GalleryPagesFormat.Empty =>
        emptyResult(GalleryPagesFormat.Empty)
      case GalleryPagesFormat.FavoriteSummaryJson =>
        emptyResult(
          GalleryPagesFormat.FavoriteSummaryJson,
          summaryJson = raw.substring(FavoriteSummaryPrefix.length)
        )
      case GalleryPagesFormat.PreV2Compact =>
        emptyResult(GalleryPagesFormat.PreV2Compact)
      case GalleryPagesFormat.LegacyAbsoluteUrl =>
        decodeStructured(
          raw, mediaId, isLegacy = true, includePages,
          imageHost, thumbHost, baseHost, originalHost
        )
      case GalleryPagesFormat.V2Relative =>
        decodeStructured(
          raw, mediaId, isLegacy = false, includePages,
          imageHost, thumbHost, baseHost, originalHost
        )

  private def decodeStructured(
      raw: String,
      mediaId: Int,
      isLegacy: Boolean,
      includePages: Boolean,
      imageHost: String,
      thumbHost: String,
      baseHost: String,
      originalHost: String
  ): DecodedGalleryPages =
    val format = if isLegacy then GalleryPagesFormat.LegacyAbsoluteUrl else GalleryPagesFormat.V2Relative
    val hdr = parseHeader(raw)
    if hdr.rawCover == null || hdr.rawThumb == null then return emptyResult(format, hdr.declared)

    val orig = effectiveHost(originalHost, DefaultOriginalHost)
    val host = effectiveHost(baseHost, orig)
    val effImgHost = effectiveHost(imageHost, "i." + host)
    val effThumbHost = effectiveHost(thumbHost, "t." + host)

    if isLegacy then decodeLegacy(raw, hdr, includePages, host, orig, effImgHost, effThumbHost)
    else decodeV2(raw, mediaId, hdr, includePages, effImgHost, effThumbHost)

  private def decodeLegacy(
      raw: String,
      hdr: ParsedHeader,
      includePages: Boolean,
      host: String,
      orig: String,
      effImgHost: String,
      effThumbHost: String
  ): DecodedGalleryPages =
    val cover = normalizeImageHost(hdr.rawCover, host, orig, effImgHost, effThumbHost)
    val thumb = normalizeImageHost(hdr.rawThumb, host, orig, effImgHost, effThumbHost)
    if !includePages then
      val count = if hdr.declared > 0 then hdr.declared else countRemainingTokens(raw, hdr.pagesStartPos)
      return resolvedResult(GalleryPagesFormat.LegacyAbsoluteUrl, count, cover, thumb, EmptyStrings, EmptyStrings)

    val cap = java.lang.Math.max(hdr.declared, 8)
    val imgs = new ArrayList[String](cap)
    val thumbs = new ArrayList[String](cap)
    val len = raw.length
    var pos = hdr.pagesStartPos
    while pos < len do
      val nextSemi = raw.indexOf(';', pos)
      val end = if nextSemi >= 0 then nextSemi else len
      if end > pos then
        val url = normalizeImageHost(raw.substring(pos, end), host, orig, effImgHost, effThumbHost)
        imgs.addUnit(url)
        thumbs.addUnit(url)
      pos = if nextSemi >= 0 then nextSemi + 1 else len

    val imgArr = toStringArray(imgs)
    val thumbArr = toStringArray(thumbs)
    val count = java.lang.Math.max(hdr.declared, imgArr.length)
    resolvedResult(GalleryPagesFormat.LegacyAbsoluteUrl, count, cover, thumb, imgArr, thumbArr)

  private def decodeV2(
      raw: String,
      mediaId: Int,
      hdr: ParsedHeader,
      includePages: Boolean,
      effImgHost: String,
      effThumbHost: String
  ): DecodedGalleryPages =
    val thumbBase = s"https://$effThumbHost/galleries/$mediaId"
    val cover = appendBaseAndTail(thumbBase, hdr.rawCover)
    val thumb = appendBaseAndTail(thumbBase, hdr.rawThumb)
    if !includePages then
      val count = if hdr.declared > 0 then hdr.declared else countRemainingTokens(raw, hdr.pagesStartPos)
      return resolvedResult(GalleryPagesFormat.V2Relative, count, cover, thumb, EmptyStrings, EmptyStrings)

    val imgBase = s"https://$effImgHost/galleries/$mediaId"
    val cap = java.lang.Math.max(hdr.declared, 8)
    val imgs = new ArrayList[String](cap)
    val thumbs = new ArrayList[String](cap)
    val len = raw.length
    var pos = hdr.pagesStartPos
    var idx = 0
    while pos < len do
      val nextSemi = raw.indexOf(';', pos)
      val end = if nextSemi >= 0 then nextSemi else len
      if end > pos then
        val tStart = trimAsciiStart(raw, pos, end)
        val tEnd = trimAsciiEnd(raw, tStart, end)
        if tEnd > tStart then
          val normalizedTail = normalizeRelativePageTail(raw, tStart, tEnd)
          imgs.addUnit(imgBase + normalizedTail)
          thumbs.addUnit(buildPageThumbUrl(thumbBase, normalizedTail, idx + 1))
          idx += 1
      pos = if nextSemi >= 0 then nextSemi + 1 else len

    val imgArr = toStringArray(imgs)
    val thumbArr = toStringArray(thumbs)
    val count = java.lang.Math.max(hdr.declared, imgArr.length)
    resolvedResult(GalleryPagesFormat.V2Relative, count, cover, thumb, imgArr, thumbArr)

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
    var pos = startPos
    var count = 0
    while pos < len do
      val nextSemi = raw.indexOf(';', pos)
      val end = if nextSemi >= 0 then nextSemi else len
      if end > pos then count += 1
      pos = if nextSemi >= 0 then nextSemi + 1 else len
    count

  private def parseNonNegativeInt(raw: String, start: Int, end: Int): Int =
    val s = trimAsciiStart(raw, start, end)
    val e = trimAsciiEnd(raw, s, end)
    val parsed = CharScan.parseUnsignedLongRange(raw, s, e)
    if parsed < 0L || parsed > Int.MaxValue.toLong then 0 else parsed.toInt

  private def appendRelativeTail(sb: java.lang.StringBuilder, urlOrPath: String): Unit =
    val s = trimAsciiStart(urlOrPath, 0, urlOrPath.length)
    val e = trimAsciiEnd(urlOrPath, s, urlOrPath.length)
    if s >= e then sb.put("/cover.jpg")
    else
      val slash = java.lang.Math.max(urlOrPath.lastIndexOf('/', e - 1), urlOrPath.lastIndexOf('\\', e - 1))
      val nameStart = if slash >= s then slash + 1 else s
      sb.put(normalizeRelativePageTail(urlOrPath, nameStart, e))

  private def normalizeRelativePageTail(src: String, start: Int, end: Int): String =
    val s =
      if start < end && (src.charAt(start) == '/' || src.charAt(start) == '\\') then start + 1
      else start
    if s >= end then return "/cover.jpg"
    val dot = src.lastIndexOf('.', end - 1)
    var copyFrom = s
    if dot > s && CharScan.isAllAsciiDigits(src, s, dot) then
      while copyFrom < dot - 1 && src.charAt(copyFrom) == '0' do copyFrom += 1
    val sb = new java.lang.StringBuilder((end - copyFrom) + 1)
    sb.putChar('/')
    sb.putSub(src, copyFrom, end)
    sb.toString

  private def appendBaseAndTail(base: String, token: String): String =
    val s = trimAsciiStart(token, 0, token.length)
    val e = trimAsciiEnd(token, s, token.length)
    val hasSlash = s < e && token.charAt(s) == '/'
    val sb = new java.lang.StringBuilder(base.length + (e - s) + (if hasSlash then 0 else 1))
    sb.put(base)
    if !hasSlash then sb.putChar('/')
    sb.putSub(token, s, e)
    sb.toString

  private def buildPageThumbUrl(thumbBase: String, normalizedTail: String, oneBasedPage: Int): String =
    val tEnd = normalizedTail.length
    val dot = CharScan.indexOfChar(normalizedTail, '.', 1, tEnd)
    if dot <= 1 then
      val sb = new java.lang.StringBuilder(thumbBase.length + 14)
      sb.put(thumbBase)
      sb.putChar('/')
      sb.putInt(oneBasedPage)
      sb.put("t.jpg")
      sb.toString
    else
      val sb = new java.lang.StringBuilder(thumbBase.length + tEnd + 2)
      sb.put(thumbBase)
      sb.putChar('/')
      sb.putSub(normalizedTail, 1, dot)
      sb.putChar('t')
      sb.putSub(normalizedTail, dot, tEnd)
      sb.toString
