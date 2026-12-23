package com.kana.meta.scalacore.common

import java.nio.charset.StandardCharsets
import java.util.Locale
import scala.annotation.tailrec

/*
 * Shared zero-regex, zero-Predef ASCII character classification table and
 * string/integer scanning primitives used across all :core-scala engines.
 */
object CharScan:

  final val MaskDigit: Int = 1
  final val MaskLower: Int = 2
  final val MaskUpper: Int = 4
  final val MaskHex: Int = 8
  final val MaskWord: Int = 16
  final val MaskAsciiWs: Int = 32
  final val MaskHost: Int = 64
  final val MaskUrlTerm: Int = 128

  private val AsciiLut: Array[Int] =
    val t = new Array[Int](128)
    var c = 0
    while c < 128 do
      var m = 0
      if c >= '0' && c <= '9' then m |= MaskDigit | MaskHex | MaskWord | MaskHost
      if c >= 'a' && c <= 'z' then
        m |= MaskLower | MaskWord | MaskHost
        if c <= 'f' then m |= MaskHex
      if c >= 'A' && c <= 'Z' then
        m |= MaskUpper | MaskWord | MaskHost
        if c <= 'F' then m |= MaskHex
      if c == '_' then m |= MaskWord
      if c == '.' || c == '-' then m |= MaskHost
      if c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f' then
        m |= MaskAsciiWs
      if c == ' ' || c == '\t' || c == '\r' || c == '\n' ||
        c == '<' || c == '>' || c == '"' || c == '\'' ||
        c == ')' || c == ']' || c == '}' || c == ',' || c == ';'
      then m |= MaskUrlTerm
      t(c) = m
      c += 1
    t

  inline def asciiHas(c: Char, mask: Int): Boolean =
    c < 128 && (AsciiLut(c.toInt) & mask) != 0

  inline def nonNull(s: String): String =
    if s == null then "" else s

  inline def isAsciiDigit(c: Char): Boolean = c >= '0' && c <= '9'
  inline def isAsciiLower(c: Char): Boolean = c >= 'a' && c <= 'z'
  inline def isAsciiUpper(c: Char): Boolean = c >= 'A' && c <= 'Z'
  inline def isAsciiAlpha(c: Char): Boolean = asciiHas(c, MaskLower | MaskUpper)
  inline def isAsciiAlphaNum(c: Char): Boolean = asciiHas(c, MaskDigit | MaskLower | MaskUpper)
  inline def isAsciiWordChar(c: Char): Boolean = asciiHas(c, MaskWord)
  inline def isAsciiHex(c: Char): Boolean = asciiHas(c, MaskHex)
  inline def isAsciiHostChar(c: Char): Boolean = asciiHas(c, MaskHost)
  inline def isAsciiWs(c: Char): Boolean = asciiHas(c, MaskAsciiWs)
  inline def isUrlTerminator(c: Char): Boolean = asciiHas(c, MaskUrlTerm)

  inline def toAsciiLower(c: Char): Char =
    if c >= 'A' && c <= 'Z' then (c + 32).toChar else c

  inline def asciiHexValue(c: Char): Int =
    if c >= '0' && c <= '9' then c - '0'
    else if c >= 'a' && c <= 'f' then 10 + (c - 'a')
    else if c >= 'A' && c <= 'F' then 10 + (c - 'A')
    else -1

  inline def isWhitespace(c: Char): Boolean =
    Character.isWhitespace(c) || Character.isSpaceChar(c)

  inline def pack3AsciiLower(c0: Char, c1: Char, c2: Char): Int =
    if ((c0.toInt | c1.toInt | c2.toInt) & ~0x7f) != 0 then -1
    else (toAsciiLower(c0).toInt << 16) | (toAsciiLower(c1).toInt << 8) | toAsciiLower(c2).toInt

  inline def pack3AsciiLowerAt(s: String, offset: Int): Int =
    pack3AsciiLower(s.charAt(offset), s.charAt(offset + 1), s.charAt(offset + 2))

  inline def takeStr(s: String, n: Int): String =
    if n <= 0 then "" else if n >= s.length then s else s.substring(0, n)

  inline def dropStr(s: String, n: Int): String =
    if n <= 0 then s else if n >= s.length then "" else s.substring(n)

  inline def stripPrefixStr(s: String, prefix: String): String =
    if s.startsWith(prefix) then s.substring(prefix.length) else s

  inline def stripSuffixStr(s: String, suffix: String): String =
    if s.endsWith(suffix) then s.substring(0, s.length - suffix.length) else s

  inline def containsChar(s: String, c: Char): Boolean =
    s.indexOf(c.toInt) >= 0

  def isBlank(s: String): Boolean =
    if s == null || s.isEmpty then true
    else
      val len = s.length
      var i = 0
      while i < len && isWhitespace(s.charAt(i)) do i += 1
      i == len

  inline def nonBlank(s: String): Boolean = !isBlank(s)

  def trimRangePacked(s: String, from: Int, to: Int): Long =
    var l = from
    var r = to
    while l < r && isWhitespace(s.charAt(l)) do l += 1
    while r > l && isWhitespace(s.charAt(r - 1)) do r -= 1
    (l.toLong << 32) | (r.toLong & 0xffffffffL)

  def trimmedBounds(s: String, from: Int, to: Int): (start: Int, end: Int) =
    val packed = trimRangePacked(s, from, to)
    (start = (packed >>> 32).toInt, end = (packed & 0xffffffffL).toInt)

  def trim(s: String): String =
    if s == null || s.isEmpty then ""
    else
      val len = s.length
      val packed = trimRangePacked(s, 0, len)
      val l = (packed >>> 32).toInt
      val r = (packed & 0xffffffffL).toInt
      if l >= r then ""
      else if l == 0 && r == len then s
      else s.substring(l, r)

  def trimEnd(s: String): String =
    if s == null || s.isEmpty then ""
    else
      var r = s.length
      while r > 0 && isWhitespace(s.charAt(r - 1)) do r -= 1
      if r == s.length then s else s.substring(0, r)

  def toAsciiLower(s: String): String =
    if s == null || s.isEmpty then ""
    else
      val len = s.length
      var firstUpper = -1
      var i = 0
      while i < len && firstUpper < 0 do
        if isAsciiUpper(s.charAt(i)) then firstUpper = i
        else i += 1
      if firstUpper < 0 then s
      else
        val sb = new java.lang.StringBuilder(len)
        val _ = sb.append(s, 0, firstUpper)
        var j = firstUpper
        while j < len do
          val _ = sb.append(toAsciiLower(s.charAt(j)))
          j += 1
        sb.toString

  def toAsciiLowerTrimmed(s: String): String =
    if s == null || s.isEmpty then ""
    else
      val packed = trimRangePacked(s, 0, s.length)
      val l = (packed >>> 32).toInt
      val r = (packed & 0xffffffffL).toInt
      val len = r - l
      if len <= 0 then ""
      else
        val sb = new java.lang.StringBuilder(len)
        var i = l
        while i < r do
          val _ = sb.append(toAsciiLower(s.charAt(i)))
          i += 1
        sb.toString

  def toLowerRoot(s: String): String =
    if s == null || s.isEmpty then "" else s.toLowerCase(Locale.ROOT)

  def trimLowerRoot(s: String): String =
    val t = trim(s)
    if t.isEmpty then "" else t.toLowerCase(Locale.ROOT)

  @tailrec
  def skipWhitespace(s: String, pos: Int, limit: Int): Int =
    if pos < limit && isWhitespace(s.charAt(pos)) then skipWhitespace(s, pos + 1, limit)
    else pos

  @tailrec
  def skipWhileMask(s: String, pos: Int, limit: Int, mask: Int): Int =
    if pos < limit && asciiHas(s.charAt(pos), mask) then skipWhileMask(s, pos + 1, limit, mask)
    else pos

  @tailrec
  def scanAsciiDigitsEnd(s: String, pos: Int, limit: Int): Int =
    if pos < limit && isAsciiDigit(s.charAt(pos)) then scanAsciiDigitsEnd(s, pos + 1, limit)
    else pos

  def indexOfChar(s: String, target: Char, from: Int, limit: Int): Int =
    var i = if from < 0 then 0 else from
    val hi = if limit > s.length then s.length else limit
    while i < hi do
      if s.charAt(i) == target then return i
      i += 1
    -1

  def regionEqualsIgnoreCase(s: String, offset: Int, literalLower: String): Boolean =
    val litLen = literalLower.length
    if offset < 0 || offset + litLen > s.length then false
    else
      var i = 0
      while i < litLen do
        if toAsciiLower(s.charAt(offset + i)) != literalLower.charAt(i) then return false
        i += 1
      true

  def equalsIgnoreCaseAscii(a: String, b: String): Boolean =
    if a == null || b == null then a == null && b == null
    else if a.length != b.length then false
    else
      val len = a.length
      var i = 0
      while i < len do
        if toAsciiLower(a.charAt(i)) != toAsciiLower(b.charAt(i)) then return false
        i += 1
      true

  inline def startsWithIgnoreCaseAscii(s: String, prefixLower: String): Boolean =
    regionEqualsIgnoreCase(s, 0, prefixLower)

  inline def endsWithIgnoreCaseAscii(s: String, suffixLower: String): Boolean =
    regionEqualsIgnoreCase(s, s.length - suffixLower.length, suffixLower)

  def indexOfIgnoreCase(s: String, needleLower: String, from: Int): Int =
    val nLen = needleLower.length
    val limit = s.length - nLen
    if nLen == 0 then from
    else if from > limit then -1
    else
      val first = needleLower.charAt(0)
      var i = if from < 0 then 0 else from
      while i <= limit do
        if toAsciiLower(s.charAt(i)) == first && regionEqualsIgnoreCase(s, i, needleLower) then
          return i
        i += 1
      -1

  inline def containsIgnoreCaseAscii(s: String, needleLower: String): Boolean =
    indexOfIgnoreCase(s, needleLower, 0) >= 0

  def isAllAsciiDigits(s: String, start: Int, end: Int): Boolean =
    if start < 0 || end > s.length || end <= start then false
    else
      var i = start
      while i < end do
        if !isAsciiDigit(s.charAt(i)) then return false
        i += 1
      true

  def isAllAsciiHex(s: String, start: Int, end: Int): Boolean =
    if start < 0 || end > s.length || end <= start then false
    else
      var i = start
      while i < end do
        if !isAsciiHex(s.charAt(i)) then return false
        i += 1
      true

  def parseUnsignedIntRange(s: String, start: Int, end: Int, minDigits: Int, maxDigits: Int): Int =
    val len = end - start
    if len < minDigits || len > maxDigits || start < 0 || end > s.length then -1
    else
      var acc = 0L
      var i = start
      while i < end do
        val c = s.charAt(i)
        if !isAsciiDigit(c) then return -1
        acc = acc * 10L + (c - '0').toLong
        i += 1
      if acc > Int.MaxValue.toLong then -1 else acc.toInt

  def parsePositiveAsciiInt(s: String, start: Int, end: Int, minDigits: Int, maxDigits: Int): Int =
    val parsed = parseUnsignedIntRange(s, start, end, minDigits, maxDigits)
    if parsed <= 0 then -1 else parsed

  def parseUnsignedLongRange(s: String, start: Int, end: Int): Long =
    if start < 0 || end > s.length || end <= start then -1L
    else
      var acc = 0L
      var i = start
      while i < end do
        val c = s.charAt(i)
        if !isAsciiDigit(c) then return -1L
        val d = (c - '0').toLong
        if acc > (Long.MaxValue - d) / 10L then return -1L
        acc = acc * 10L + d
        i += 1
      acc

  def allNonLetterOrDigit(s: String, start: Int, end: Int): Boolean =
    var i = start
    while i < end do
      if Character.isLetterOrDigit(s.charAt(i)) then return false
      i += 1
    true

  def belongsToSiteHost(hostLower: String, siteHostLower: String): Boolean =
    if hostLower.isEmpty || siteHostLower.isEmpty then false
    else if hostLower == siteHostLower then true
    else
      hostLower.length > siteHostLower.length &&
        hostLower.endsWith(siteHostLower) &&
        hostLower.charAt(hostLower.length - siteHostLower.length - 1) == '.'

  def percentDecodeUtf8(raw: String): String =
    val len = raw.length
    if raw.indexOf('%') < 0 && raw.indexOf('+') < 0 then raw
    else
      val bytes = new Array[Byte](len)
      var bi = 0
      var i = 0
      val sb = new java.lang.StringBuilder(len)
      def flushBytes(): Unit =
        if bi > 0 then
          val _ = sb.append(new String(bytes, 0, bi, StandardCharsets.UTF_8))
          bi = 0
      while i < len do
        val c = raw.charAt(i)
        if c == '+' then
          flushBytes()
          val _ = sb.append(' ')
          i += 1
        else if c == '%' && i + 2 < len then
          val hi = asciiHexValue(raw.charAt(i + 1))
          val lo = asciiHexValue(raw.charAt(i + 2))
          if hi >= 0 && lo >= 0 then
            bytes(bi) = ((hi << 4) | lo).toByte
            bi += 1
            i += 3
          else
            flushBytes()
            val _ = sb.append(c)
            i += 1
        else
          flushBytes()
          val _ = sb.append(c)
          i += 1
      flushBytes()
      sb.toString
