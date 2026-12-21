package com.kana.meta.scalacore.common

import scala.annotation.tailrec

/*
 * Zero-cost opaque domain primitives, strict-equality givens, immutable IArray
 * helpers, and zero-regex ASCII character scanner utilities shared across all
 * :core-scala engines.
 */
object DomainTypes:

  opaque type GalleryId = Int
  object GalleryId:
    inline def apply(value: Int): GalleryId = value
    inline def fromPositive(value: Int): Option[GalleryId] =
      if value > 0 then Some(value) else None
    inline def fromValidCode(value: Int): Option[GalleryId] =
      if value >= 1 && value <= 9_999_999 then Some(value) else None
    given CanEqual[GalleryId, GalleryId] = CanEqual.derived
    extension (id: GalleryId)
      inline def raw: Int = id
      inline def isPositive: Boolean = id > 0

  opaque type TagId = Int
  object TagId:
    inline def apply(value: Int): TagId = value
    given CanEqual[TagId, TagId] = CanEqual.derived
    extension (id: TagId)
      inline def raw: Int = id
      inline def isPositive: Boolean = id > 0

  opaque type PageCount = Int
  object PageCount:
    inline def apply(value: Int): PageCount = if value < 0 then 0 else value
    given CanEqual[PageCount, PageCount] = CanEqual.derived
    extension (p: PageCount)
      inline def raw: Int = p
      inline def maxWith(other: PageCount): PageCount =
        if p >= other then p else other
      inline def absDiff(other: PageCount): Int =
        val d = p - other
        if d < 0 then -d else d

  opaque type PageIndex = Int
  object PageIndex:
    inline def apply(value: Int): PageIndex = value
    inline def validJumpPage(value: Int): Option[PageIndex] =
      if value >= 1 && value <= 5000 then Some(value) else None
    given CanEqual[PageIndex, PageIndex] = CanEqual.derived
    extension (p: PageIndex)
      inline def raw: Int = p
      inline def isAfterFirst: Boolean = p > 1

  opaque type EpochMs = Long
  object EpochMs:
    inline def apply(value: Long): EpochMs = value
    given CanEqual[EpochMs, EpochMs] = CanEqual.derived
    extension (t: EpochMs)
      inline def raw: Long = t
      inline def plus(delta: DurationMs): EpochMs = t + delta.raw
      inline def elapsedSince(earlier: EpochMs): DurationMs =
        DurationMs.clampNonNegative(t - earlier)
      inline def isBefore(other: EpochMs): Boolean = t < other
      inline def isAfter(other: EpochMs): Boolean = t > other

  opaque type DurationMs = Long
  object DurationMs:
    inline def apply(value: Long): DurationMs = value
    inline def clampNonNegative(value: Long): DurationMs =
      if value < 0L then 0L else value
    given CanEqual[DurationMs, DurationMs] = CanEqual.derived
    extension (d: DurationMs)
      inline def raw: Long = d
      inline def toSecondsCeilAtLeastOne: Int =
        if d <= 0L then 1
        else if d >= Long.MaxValue - 999L then Int.MaxValue
        else
          val s = (d + 999L) / 1000L
          if s <= 1L then 1
          else if s >= Int.MaxValue.toLong then Int.MaxValue
          else s.toInt

  opaque type NormalizedStem = String
  object NormalizedStem:
    inline def apply(value: String): NormalizedStem = value
    val Empty: NormalizedStem = ""
    given CanEqual[NormalizedStem, NormalizedStem] = CanEqual.derived
    extension (s: NormalizedStem)
      inline def raw: String = s
      inline def isEmpty: Boolean = (s: String).isEmpty
      inline def nonEmpty: Boolean = !(s: String).isEmpty
      inline def length: Int = (s: String).length

  opaque type UnitScore = Double
  object UnitScore:
    val Zero: UnitScore = 0.0
    val One: UnitScore = 1.0
    inline def clamped(value: Double): UnitScore =
      if java.lang.Double.isNaN(value) || value <= 0.0 then 0.0
      else if value >= 1.0 then 1.0
      else value
    given CanEqual[UnitScore, UnitScore] = CanEqual.derived
    extension (u: UnitScore)
      inline def raw: Double = u
      inline def maxWith(other: UnitScore): UnitScore =
        if u >= other then u else other

  opaque type PartNum = Int
  object PartNum:
    inline def apply(value: Int): PartNum = value
    val Prologue: PartNum = 0
    val Extra: PartNum = 99
    given CanEqual[PartNum, PartNum] = CanEqual.derived
    extension (p: PartNum)
      inline def raw: Int = p
      inline def isPrologue: Boolean = p == 0
      inline def isExtra: Boolean = p == 99

  opaque type PackedState = Long
  object PackedState:
    inline def apply(value: Long): PackedState = value
    val Absent: PackedState = -1L
    inline def packTwoInts(hi: Int, lo: Int): PackedState =
      (hi.toLong << 32) | (lo.toLong & 0xffffffffL)
    given CanEqual[PackedState, PackedState] = CanEqual.derived
    extension (p: PackedState)
      inline def raw: Long = p
      inline def highInt: Int = (p >>> 32).toInt
      inline def lowInt: Int = (p & 0xffffffffL).toInt

trait TextNormalizer[A]:
  def normalize(input: A): String

object TextNormalizer:
  given asciiLowerNormalizer: TextNormalizer[String] with
    def normalize(input: String): String =
      if input == null || input.isEmpty then ""
      else CharScan.toAsciiLowerTrimmed(input)

object SoaGuards:
  inline def wrapReadOnly[A](arr: Array[A]): IArray[A] =
    IArray.unsafeFromArray(arr)

  inline def requireLength(name: String, actual: Int, expected: Int): Unit =
    if actual != expected then
      throw new IllegalArgumentException(s"SoA array '$name' length $actual != expected $expected")

  inline def clampInt(v: Int, minVal: Int, maxVal: Int): Int =
    if v < minVal then minVal else if v > maxVal then maxVal else v

  inline def clampDouble(v: Double, minVal: Double, maxVal: Double): Double =
    if java.lang.Double.isNaN(v) || v < minVal then minVal
    else if v > maxVal then maxVal
    else v

  inline def clampFloat(v: Float, minVal: Float, maxVal: Float): Float =
    if java.lang.Float.isNaN(v) || v < minVal then minVal
    else if v > maxVal then maxVal
    else v

object CharScan:
  inline def isAsciiDigit(c: Char): Boolean = c >= '0' && c <= '9'
  inline def isAsciiLower(c: Char): Boolean = c >= 'a' && c <= 'z'
  inline def isAsciiUpper(c: Char): Boolean = c >= 'A' && c <= 'Z'
  inline def isAsciiAlpha(c: Char): Boolean = isAsciiLower(c) || isAsciiUpper(c)
  inline def isAsciiAlphaNum(c: Char): Boolean = isAsciiAlpha(c) || isAsciiDigit(c)
  inline def isAsciiWordChar(c: Char): Boolean = isAsciiAlphaNum(c) || c == '_'
  inline def isAsciiHex(c: Char): Boolean =
    isAsciiDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')

  inline def toAsciiLower(c: Char): Char =
    if c >= 'A' && c <= 'Z' then (c + 32).toChar else c

  inline def asciiHexValue(c: Char): Int =
    if c >= '0' && c <= '9' then c - '0'
    else if c >= 'a' && c <= 'f' then 10 + (c - 'a')
    else if c >= 'A' && c <= 'F' then 10 + (c - 'A')
    else -1

  inline def isWhitespace(c: Char): Boolean =
    Character.isWhitespace(c) || Character.isSpaceChar(c)

  def toAsciiLowerTrimmed(s: String): String =
    val bounds = trimmedBounds(s, 0, s.length)
    val len = bounds.end - bounds.start
    if len <= 0 then ""
    else
      val sb = new java.lang.StringBuilder(len)
      var i = bounds.start
      while i < bounds.end do
        sb.append(toAsciiLower(s.charAt(i)))
        i += 1
      sb.toString

  def trimmedBounds(s: String, from: Int, to: Int): (start: Int, end: Int) =
    var l = from
    var r = to
    while l < r && isWhitespace(s.charAt(l)) do l += 1
    while r > l && isWhitespace(s.charAt(r - 1)) do r -= 1
    (start = l, end = r)

  @tailrec
  def skipWhitespace(s: String, pos: Int, limit: Int): Int =
    if pos < limit && isWhitespace(s.charAt(pos)) then skipWhitespace(s, pos + 1, limit)
    else pos

  @tailrec
  def scanAsciiDigitsEnd(s: String, pos: Int, limit: Int): Int =
    if pos < limit && isAsciiDigit(s.charAt(pos)) then scanAsciiDigitsEnd(s, pos + 1, limit)
    else pos

  def regionEqualsIgnoreCase(s: String, offset: Int, literalLower: String): Boolean =
    val litLen = literalLower.length
    if offset < 0 || offset + litLen > s.length then false
    else
      var i = 0
      var eq = true
      while i < litLen && eq do
        if toAsciiLower(s.charAt(offset + i)) != literalLower.charAt(i) then eq = false
        i += 1
      eq

  def parsePositiveAsciiInt(s: String, start: Int, end: Int, minDigits: Int, maxDigits: Int): Int =
    val len = end - start
    if len < minDigits || len > maxDigits || start < 0 || end > s.length then -1
    else
      var acc = 0L
      var i = start
      var ok = true
      while i < end && ok do
        val c = s.charAt(i)
        if !isAsciiDigit(c) then ok = false
        else acc = acc * 10L + (c - '0').toLong
        i += 1
      if !ok || acc <= 0L || acc > Int.MaxValue.toLong then -1
      else acc.toInt

  def allNonLetterOrDigit(s: String, start: Int, end: Int): Boolean =
    var i = start
    var ok = true
    while i < end && ok do
      if Character.isLetterOrDigit(s.charAt(i)) then ok = false
      i += 1
    ok

  def indexOfIgnoreCase(s: String, needleLower: String, from: Int): Int =
    val nLen = needleLower.length
    val limit = s.length - nLen
    if nLen == 0 then from
    else if from > limit then -1
    else
      val first = needleLower.charAt(0)
      var i = if from < 0 then 0 else from
      var found = -1
      while i <= limit && found < 0 do
        if toAsciiLower(s.charAt(i)) == first && regionEqualsIgnoreCase(s, i, needleLower) then
          found = i
        else i += 1
      found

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
          sb.append(new String(bytes, 0, bi, java.nio.charset.StandardCharsets.UTF_8))
          bi = 0
      while i < len do
        val c = raw.charAt(i)
        if c == '+' then
          flushBytes()
          sb.append(' ')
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
            sb.append(c)
            i += 1
        else
          flushBytes()
          sb.append(c)
          i += 1
      flushBytes()
      sb.toString
