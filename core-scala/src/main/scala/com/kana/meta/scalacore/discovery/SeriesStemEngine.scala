package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, MutExt, SoaGuards}
import DomainTypes.{NormalizedStem, PageCount, PartNum, UnitScore}
import MutExt.*
import java.util.{ArrayList, HashSet, Locale}
import scala.annotation.switch

/*
 * Closed ADT describing how a work's part number was determined from its title.
 * ordinalCode matches com.kana.meta.core.policy.PartResolutionKind ordinals:
 * 0=NONE (Unmarked), 1=EXPLICIT_NUMBER, 2=SECOND_OR_THIRD.
 */
enum PartResolutionKind extends java.lang.Enum[PartResolutionKind]:
  case Unmarked, ExplicitNumber, SecondOrThird
  inline def ordinalCode: Int = this.ordinal

object PartResolutionKind:
  inline given CanEqual[PartResolutionKind, PartResolutionKind] = CanEqual.derived

  def fromOrdinalCode(code: Int): PartResolutionKind =
    (code: @switch) match
      case 1 => ExplicitNumber
      case 2 => SecondOrThird
      case _ => Unmarked

final class VersionKey(
    val queryStem: String,
    val normalizedKey: NormalizedStem,
    val cjkCount: Int,
    val alnumCount: Int,
    val partNumber: Option[PartNum],
    val partKind: PartResolutionKind,
    val isMiddleKanjiMarker: Boolean,
    val stemWithoutPart: NormalizedStem
)

final class ParsedSeriesTitle(
    val seriesStem: NormalizedStem,
    val queryStem: String,
    val partNumber: Option[PartNum],
    val cjkCount: Int,
    val alnumCount: Int,
    val partKind: PartResolutionKind,
    val isMiddleKanjiMarker: Boolean,
    val baseStemBeforeSubtitle: NormalizedStem
):
  def resolvePartNumber(clusterHasThreePartSignal: Boolean): Option[PartNum] =
    partKind match
      case PartResolutionKind.Unmarked       => None
      case PartResolutionKind.ExplicitNumber => partNumber
      case PartResolutionKind.SecondOrThird  => Some(PartNum(if clusterHasThreePartSignal then 3 else 2))

final class SeriesMatchResult(
    val isSeries: Boolean,
    val anchorPart: Option[PartNum] = None,
    val candidatePart: Option[PartNum] = None,
    val confidence: UnitScore = UnitScore.Zero,
    val anchorPartKind: PartResolutionKind = PartResolutionKind.Unmarked,
    val candidatePartKind: PartResolutionKind = PartResolutionKind.Unmarked
)

final class PreferredSeriesStems(
    val jp: ParsedSeriesTitle,
    val en: ParsedSeriesTitle
)

/*
 * Zero-regex, zero-scala.collection, zero-Predef Scala 3.9.0 engine with 100%
 * behavioral parity with com.kana.meta.core.policy.SeriesStemPolicy (including
 * pipe Romaji extraction, mid-title CJK counter boundary guard, intra-word
 * hyphen preservation, CJK title quotes, prologue Part 0, context-aware
 * SecondOrThird resolution, OSA similarity, and exact series stem thresholds).
 */
object SeriesStemEngine:

  private final class CjkPartSpec(
      val token: String,
      val rawPart: PartNum,
      val kind: PartResolutionKind,
      val isMiddleKanji: Boolean
  )

  private final class ExtractedPartMatch(
      val prefixRaw: String,
      val rawPart: PartNum,
      val kind: PartResolutionKind,
      val isMiddleKanji: Boolean
  )

  private final class RawToken(
      val text: String,
      val startOff: Int
  )

  private[discovery] val EmptyVersionKey: VersionKey = new VersionKey(
    queryStem = "",
    normalizedKey = NormalizedStem.Empty,
    cjkCount = 0,
    alnumCount = 0,
    partNumber = None,
    partKind = PartResolutionKind.Unmarked,
    isMiddleKanjiMarker = false,
    stemWithoutPart = NormalizedStem.Empty
  )

  private val EmptyParsedSeriesTitle: ParsedSeriesTitle = new ParsedSeriesTitle(
    seriesStem = NormalizedStem.Empty,
    queryStem = "",
    partNumber = None,
    cjkCount = 0,
    alnumCount = 0,
    partKind = PartResolutionKind.Unmarked,
    isMiddleKanjiMarker = false,
    baseStemBeforeSubtitle = NormalizedStem.Empty
  )

  /* Ordered longest-first so compound markers strip before shorter substrings */
  private val ReleaseMarkersCjk: Array[String] = SoaGuards.arrayFromPipe(
    "完全無修正|デジタル修正版|中国語翻訳|中国翻訳|中文翻訳|中文翻译|韓国翻訳|個人漢化|个人汉化|" +
      "デジタル版|同人誌版|フルカラー|カラー版|無修正版|无修正版|無修正|无修正|無修版|无修版|" +
      "無修|无修|修正版|完全版|電子版|电子版|fanza版|dlsite版|中国語|デジタル|漢化|汉化|英訳|中文|dl版|修正"
  )

  private val ReleaseMarkersLatin: HashSet[String] = SoaGuards.setFromPipe(
    "decensored|uncensored|censored|rewrite|english|chinese|japanese|korean|translated|scanlation|" +
      "mtl|cleaned|typeset|redraw|digital|ongoing|colorized|colored|anthology|comic|ver|version|" +
      "edition|fanza|dlsite|fakku|irodori|raw|dl"
  )

  private val LatinPartPrefixPipe: String =
    "part|pt|ch|chap|chapter|vol|volume|ep|episode|no|book|act|stage|round|story|case|issue|file"

  private val LatinPartPrefixArray: Array[String] = SoaGuards.arrayFromPipe(LatinPartPrefixPipe)
  private val LatinPartPrefixSet: HashSet[String] = SoaGuards.setFromPipe(LatinPartPrefixPipe)

  private[discovery] val ColorizedTitleMarkers: Array[String] =
    SoaGuards.arrayFromPipe("full color|colorized|フルカラー|カラー版")

  private[discovery] val UncensoredTitleMarkers: Array[String] =
    SoaGuards.arrayFromPipe("無修正|无修正|uncensored|decensored")

  private[discovery] val UncensoredProfileTitleMarkers: Array[String] =
    SoaGuards.arrayFromPipe("無修正|无修正|無修|无修|uncensored|decensored")

  private[discovery] val DigitalTitleMarkers: Array[String] =
    SoaGuards.arrayFromPipe("digital|デジタル|dl版|電子版")

  private val JpSeriesWords: Array[CjkPartSpec] =
    val list = new ArrayList[CjkPartSpec](34)
    val exp = PartResolutionKind.ExplicitNumber
    val s23 = PartResolutionKind.SecondOrThird
    def add(token: String, part: Int, kind: PartResolutionKind, middle: Boolean = false): Unit =
      list.addUnit(new CjkPartSpec(token, PartNum(part), kind, middle))
    add("プロローグ", 0, exp)
    add("導入編", 0, exp)
    add("序章", 0, exp)
    add("序幕", 0, exp)
    add("完結編", 4, exp)
    add("完結篇", 4, exp)
    add("完结篇", 4, exp)
    add("完结编", 4, exp)
    add("最終話", 4, exp)
    add("最终话", 4, exp)
    add("番外編", 99, exp)
    add("番外篇", 99, exp)
    add("前編", 1, exp)
    add("前篇", 1, exp)
    add("上巻", 1, exp)
    add("上卷", 1, exp)
    add("上篇", 1, exp)
    add("上冊", 1, exp)
    add("上册", 1, exp)
    add("中編", 2, exp, middle = true)
    add("中篇", 2, exp, middle = true)
    add("中巻", 2, exp, middle = true)
    add("中卷", 2, exp, middle = true)
    add("中冊", 2, exp, middle = true)
    add("中册", 2, exp, middle = true)
    add("後編", 2, s23)
    add("後篇", 2, s23)
    add("后篇", 2, s23)
    add("后编", 2, s23)
    add("下巻", 2, s23)
    add("下卷", 2, s23)
    add("下篇", 2, s23)
    add("下冊", 2, s23)
    add("下册", 2, s23)
    list.toArray(new Array[CjkPartSpec](list.size()))

  /* Symmetric OSA similarity typeclass instance for NormalizedStem */
  given normalizedStemOsaScorer: SymmetricScorer[NormalizedStem] with
    def similarity(a: NormalizedStem, b: NormalizedStem): Double =
      osaSimilarity(a.raw, b.raw)

  private[discovery] def containsAnySubstring(text: String, needles: Array[String]): Boolean =
    var i = 0
    while i < needles.length do
      if text.contains(needles(i)) then return true
      i += 1
    false

  def isCjkOrKana(ch: Char): Boolean =
    val c = ch.toInt
    (c >= 0x3040 && c <= 0x309f) ||
      (c >= 0x30a0 && c <= 0x30ff) ||
      (c >= 0x3400 && c <= 0x4dbf) ||
      (c >= 0x4e00 && c <= 0x9fff) ||
      (c >= 0xf900 && c <= 0xfaff) ||
      (c >= 0xac00 && c <= 0xd7af)

  def foldFullwidthChar(ch: Char): Char =
    val c = ch.toInt
    if c == 0x3000 then ' '
    else if c >= 0xff01 && c <= 0xff5e then (c - 0xfee0).toChar
    else ch

  def circledNumeralValue(ch: Char): Int =
    val c = ch.toInt
    if c >= 0x2460 && c <= 0x2473 then (c - 0x2460) + 1
    else if c >= 0x2474 && c <= 0x2487 then (c - 0x2474) + 1
    else if c >= 0x2488 && c <= 0x249b then (c - 0x2488) + 1
    else if c >= 0x2776 && c <= 0x277f then (c - 0x2776) + 1
    else if c >= 0x3251 && c <= 0x325f then (c - 0x3251) + 21
    else -1

  private def kanjiDigitValue(ch: Char): Int =
    (ch: @switch) match
      case '一' | '壱' => 1
      case '二' | '弐' => 2
      case '三' | '参' => 3
      case '四'       => 4
      case '五'       => 5
      case '六'       => 6
      case '七'       => 7
      case '八'       => 8
      case '九'       => 9
      case '十'       => 10
      case _          => -1

  private def isJpCounterSuffix(ch: Char): Boolean =
    (ch: @switch) match
      case '話' | '话' | '章' | '巻' | '卷' | '部' | '回' | '幕' | '集' | '弾' | '篇' | '冊' | '册' | '節' | '节' =>
        true
      case _ =>
        false

  private def isSubtitleSeparator(ch: Char): Boolean =
    (ch: @switch) match
      case '-' | '–' | '—' | '~' | '～' | ':' | '：' | '/' | '|' | '·' | '・' => true
      case _                                                               => false

  private def matchingCloseBracket(ch: Char): Char =
    (ch: @switch) match
      case '[' => ']'
      case '(' => ')'
      case '{' => '}'
      case '【' => '】'
      case '［' => '］'
      case '（' => '）'
      case _   => '\u0000'

  private def isTitleQuoteChar(ch: Char): Boolean =
    (ch: @switch) match
      case '「' | '」' | '『' | '』' | '〈' | '〉' | '《' | '》' => true
      case _                                           => false

  private def isTrimPunct(c: Char): Boolean =
    if CharScan.isWhitespace(c) || isTitleQuoteChar(c) then true
    else
      (c: @switch) match
        case '-' | '–' | '—' | '_' | ':' | '：' | '~' | '～' | '.' | ',' | '|' | '/' | '·' | '・' |
            '!' | '?' | '！' | '？' | '#' | '☆' | '★' | '♡' | '♥' | '♪' =>
          true
        case _ =>
          false

  private inline def isNormalizedSeparator(c: Char): Boolean =
    isTrimPunct(c) || c == '\'' || c == '’' || c == '`' || c == '&' || c == '+'

  private def romanValue(lower: String): Int =
    lower match
      case "i"    => 1
      case "ii"   => 2
      case "iii"  => 3
      case "iv"   => 4
      case "v"    => 5
      case "vi"   => 6
      case "vii"  => 7
      case "viii" => 8
      case "ix"   => 9
      case "x"    => 10
      case "xi"   => 11
      case "xii"  => 12
      case _      => -1

  /* Zero-allocation bounded positive integer parser matching Kotlin toIntOrNull() */
  private def parseBoundedInt(s: String, start: Int, end: Int, minVal: Int, maxVal: Int): Int =
    if start < 0 || end > s.length || start >= end then -1
    else
      var i = if s.charAt(start) == '+' then start + 1 else start
      if i >= end then -1
      else
        var acc = 0L
        while i < end do
          val c = s.charAt(i)
          if !CharScan.isAsciiDigit(c) then return -1
          acc = acc * 10L + (c - '0').toLong
          if acc > maxVal.toLong then return -1
          i += 1
        val v = acc.toInt
        if v >= minVal then v else -1

  private def findClosingBracketEnd(raw: String, openIdx: Int): Int =
    val closeCh = matchingCloseBracket(raw.charAt(openIdx))
    if closeCh == '\u0000' then -1
    else
      val openCh = raw.charAt(openIdx)
      val len = raw.length
      var depth = 1
      var j = openIdx + 1
      while j < len && depth > 0 do
        val cj = raw.charAt(j)
        if cj == openCh then depth += 1
        else if cj == closeCh then depth -= 1
        j += 1
      if depth == 0 then j else -1

  def stripAllBracketPairs(raw: String): String =
    val src = CharScan.nonNull(raw)
    if src.isEmpty then ""
    else
      val len = src.length
      val sb = new java.lang.StringBuilder(len)
      var i = 0
      while i < len do
        val nextIndex = findClosingBracketEnd(src, i)
        if nextIndex > 0 then
          val inner = src.substring(i + 1, nextIndex - 1)
          if sb.length() > 0 && hasEnoughPrefix(sb.toString) && isPureBracketPartMarker(inner) then
            sb.putChar(' ')
            sb.put(CharScan.trim(inner))
            sb.putChar(' ')
          else
            sb.putChar(' ')
          i = nextIndex
        else
          sb.putChar(src.charAt(i))
          i += 1
      sb.toString

  private def matchCjkSeriesWordExact(folded: String): Boolean =
    var i = 0
    while i < JpSeriesWords.length do
      if folded == JpSeriesWords(i).token then return true
      i += 1
    folded == "上" || folded == "中" || folded == "下"

  private def matchCounterWithSuffix(
      text: String,
      numStart: Int,
      allowKanji: Boolean,
      requireExactEnd: Boolean
  ): Int =
    val packed = readNumberPacked(text, numStart, allowKanji)
    if packed < 0L then -1
    else
      val value = (packed >>> 32).toInt
      val nextIdx = (packed & 0xffffffffL).toInt
      val n = text.length
      if value < 1 || value > 199 || nextIdx >= n || !isJpCounterSuffix(text.charAt(nextIdx)) then -1
      else if requireExactEnd then
        if nextIdx == n - 1 then value else -1
      else if isAfterCounterBoundary(text, nextIdx + 1) then value
      else -1

  private def matchCjkCounterAt(text: String, pos: Int, requireExactEnd: Boolean): Int =
    val n = text.length
    val c = text.charAt(pos)
    if c == '第' then
      matchCounterWithSuffix(text, pos + 1, allowKanji = true, requireExactEnd)
    else if (c == 'そ' || c == '其') && pos + 2 < n && text.charAt(pos + 1) == 'の' then
      val packed = readNumberPacked(text, pos + 2, allowKanji = true)
      if packed < 0L then -1
      else
        val value = (packed >>> 32).toInt
        val endIdx = (packed & 0xffffffffL).toInt
        val endOk =
          if requireExactEnd then endIdx == n
          else endIdx == n || CharScan.isWhitespace(text.charAt(endIdx)) || isSubtitleSeparator(text.charAt(endIdx))
        if value >= 1 && value <= 199 && endOk then value else -1
    else if CharScan.isAsciiDigit(c) && (pos == 0 || !CharScan.isAsciiDigit(text.charAt(pos - 1))) then
      matchCounterWithSuffix(text, pos, allowKanji = false, requireExactEnd)
    else -1

  private def parseHashPartToken(low: String): Int =
    if low.length >= 2 && low.length <= 4 && low.charAt(0) == '#' then
      parseBoundedInt(low, 1, low.length, 1, 199)
    else -1

  private def parseSlashPartToken(low: String): Int =
    val slashIdx = low.indexOf('/')
    val rightLen = low.length - slashIdx - 1
    if slashIdx < 1 || slashIdx > 3 || rightLen < 1 || rightLen > 3 then -1
    else
      val leftNum = parseBoundedInt(low, 0, slashIdx, 1, 99)
      if leftNum < 0 then -1
      else if parseBoundedInt(low, slashIdx + 1, low.length, leftNum, 99) >= 0 then leftNum
      else -1

  private def isPureBracketPartMarker(rawInner: String): Boolean =
    val folded = foldAndTrimBracketInner(rawInner)
    if folded.isEmpty || folded.length > 24 then return false
    if matchCjkSeriesWordExact(folded) then return true
    if matchCjkCounterAt(folded, 0, requireExactEnd = true) > 0 then return true
    val low = folded.toLowerCase(Locale.ROOT)
    if parsePrefixedPartToken(low) > 0 || parseHashPartToken(low) > 0 || parseSlashPartToken(low) > 0 then
      return true
    val parts = splitWhitespace(low)
    if parts.length == 2 then
      val head = trimEndPartPunct(parts(0))
      LatinPartPrefixSet.contains(head) && parseSimplePartValue(parts(1)) > 0
    else if parts.length == 1 then
      val single = trimEdgePunctuation(folded)
      parseBoundedInt(single, 0, single.length, 1, 99) > 0
    else false

  private def foldAndTrimBracketInner(raw: String): String =
    val len = raw.length
    val sb = new java.lang.StringBuilder(len)
    var i = 0
    while i < len do
      val ch = raw.charAt(i)
      val circled = circledNumeralValue(ch)
      if circled > 0 then
        if sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ' then sb.putChar(' ')
        sb.putInt(circled)
      else
        sb.putChar(foldFullwidthChar(ch))
      i += 1
    trimEdgePunctuation(collapseSpaces(sb.toString))

  private def cleanRawTitleText(raw: String): String =
    if CharScan.isBlank(raw) then ""
    else
      val withoutBrackets = stripAllBracketPairs(raw)
      val len = withoutBrackets.length
      val sb = new java.lang.StringBuilder(len + 8)
      var i = 0
      while i < len do
        val ch = withoutBrackets.charAt(i)
        val circled = circledNumeralValue(ch)
        if circled > 0 then
          if sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ' then sb.putChar(' ')
          sb.putInt(circled)
          sb.putChar(' ')
        else
          val folded = foldFullwidthChar(ch)
          if folded == '"' || folded == '\\' || isTitleQuoteChar(folded) then sb.putChar(' ')
          else sb.putChar(folded)
        i += 1
      val collapsed = collapseSpaces(sb.toString)
      trimEdgePunctuation(stripReleaseMarkers(collapsed))

  private def stripReleaseMarkers(input: String): String =
    if input.isEmpty then ""
    else
      var cur = input
      var mIdx = 0
      while mIdx < ReleaseMarkersCjk.length do
        cur = removeCaseInsensitiveToken(cur, ReleaseMarkersCjk(mIdx))
        mIdx += 1
      val words = splitWhitespace(cur)
      if words.length == 0 then ""
      else
        val kept = new ArrayList[String](words.length)
        var wIdx = 0
        while wIdx < words.length do
          val w = words(wIdx)
          val low = trimEdgePunctuation(w).toLowerCase(Locale.ROOT)
          if low.isEmpty then
            if containsSubtitleSeparator(w) then kept.addUnit(w)
          else if !ReleaseMarkersLatin.contains(low) then
            kept.addUnit(w)
          wIdx += 1
        var end = kept.size()
        while end >= 2 &&
          kept.get(end - 2).toLowerCase(Locale.ROOT) == "full" &&
          kept.get(end - 1).toLowerCase(Locale.ROOT) == "color"
        do end -= 2
        while end >= 1 && ReleaseMarkersLatin.contains(kept.get(end - 1).toLowerCase(Locale.ROOT)) do
          end -= 1
        if end <= 0 then ""
        else joinWithSpace(kept, end)

  private def containsSubtitleSeparator(s: String): Boolean =
    var i = 0
    val len = s.length
    while i < len do
      if isSubtitleSeparator(s.charAt(i)) then return true
      i += 1
    false

  private def joinWithSpace(buf: ArrayList[String], count: Int): String =
    if count <= 0 then ""
    else if count == 1 then buf.get(0)
    else
      var totalLen = count - 1
      var i = 0
      while i < count do
        totalLen += buf.get(i).length
        i += 1
      val sb = new java.lang.StringBuilder(totalLen)
      i = 0
      while i < count do
        if i > 0 then sb.putChar(' ')
        sb.put(buf.get(i))
        i += 1
      sb.toString

  /* Needle entries in ReleaseMarkersCjk are strictly CJK/Kana + lowercase ASCII */
  private def removeCaseInsensitiveToken(text: String, needleLower: String): String =
    val nLen = needleLower.length
    if text.length < nLen then text
    else
      var idx = CharScan.indexOfIgnoreCase(text, needleLower, 0)
      if idx < 0 then text
      else
        val sb = new java.lang.StringBuilder(text.length)
        var start = 0
        while idx >= 0 do
          sb.putSub(text, start, idx)
          sb.putChar(' ')
          start = idx + nLen
          idx = CharScan.indexOfIgnoreCase(text, needleLower, start)
        sb.putSub(text, start, text.length)
        collapseSpaces(sb.toString)

  private def collapseSpaces(raw: String): String =
    val len = raw.length
    val sb = new java.lang.StringBuilder(len)
    var prevSpace = true
    var i = 0
    while i < len do
      val c = raw.charAt(i)
      if CharScan.isWhitespace(c) then
        if !prevSpace then
          sb.putChar(' ')
          prevSpace = true
      else
        sb.putChar(c)
        prevSpace = false
      i += 1
    if sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ' then
      sb.setLength(sb.length() - 1)
    sb.toString

  private def trimEdgePunctuation(raw: String): String =
    var s = 0
    var e = raw.length
    while s < e && isTrimPunct(raw.charAt(s)) do s += 1
    while e > s && isTrimPunct(raw.charAt(e - 1)) do e -= 1
    if s == 0 && e == raw.length then raw else raw.substring(s, e)

  private def trimEndPartPunct(s: String): String =
    var e = s.length
    while e > 0 && {
      val c = s.charAt(e - 1)
      c == '.' || c == ':' || c == '-' || c == '#'
    } do e -= 1
    if e == s.length then s else s.substring(0, e)

  private def normalizeKey(cleanText: String): NormalizedStem =
    if cleanText.isEmpty then NormalizedStem.Empty
    else
      val len = cleanText.length
      val sb = new java.lang.StringBuilder(len)
      var prevSpace = true
      var i = 0
      while i < len do
        val ch = foldFullwidthChar(cleanText.charAt(i))
        if isNormalizedSeparator(ch) then
          if !prevSpace then
            sb.putChar(' ')
            prevSpace = true
        else
          sb.putChar(CharScan.toAsciiLower(ch))
          prevSpace = false
        i += 1
      if sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ' then
        sb.setLength(sb.length() - 1)
      NormalizedStem(sb.toString)

  private def countCjkAndAlnumPacked(text: String): Long =
    var cjk = 0
    var alnum = 0
    var i = 0
    val len = text.length
    while i < len do
      val c = text.charAt(i)
      if isCjkOrKana(c) then
        cjk += 1
        alnum += 1
      else if Character.isLetterOrDigit(c) then
        alnum += 1
      i += 1
    (cjk.toLong << 32) | (alnum.toLong & 0xffffffffL)

  private def splitWhitespace(text: String): Array[String] =
    val len = text.length
    val out = new ArrayList[String](8)
    var i = 0
    while i < len do
      i = CharScan.skipWhitespace(text, i, len)
      if i < len then
        val start = i
        while i < len && !CharScan.isWhitespace(text.charAt(i)) do i += 1
        out.addUnit(text.substring(start, i))
    if out.isEmpty() then SoaGuards.EmptyStrings
    else out.toArray(new Array[String](out.size()))

  private def tokenizeWithOffsets(text: String): Array[RawToken] =
    val len = text.length
    val out = new ArrayList[RawToken](12)
    var i = 0
    while i < len do
      i = CharScan.skipWhitespace(text, i, len)
      if i < len then
        val start = i
        while i < len && !CharScan.isWhitespace(text.charAt(i)) do i += 1
        out.addUnit(new RawToken(text.substring(start, i), start))
    out.toArray(new Array[RawToken](out.size()))

  private def hasEnoughPrefix(prefixRaw: String): Boolean =
    val packed = countCjkAndAlnumPacked(trimEdgePunctuation(prefixRaw))
    val cjk = (packed >>> 32).toInt
    val alnum = (packed & 0xffffffffL).toInt
    cjk >= 2 || alnum >= 3

  private def isSubtitleSplitSepAt(clean: String, i: Int, n: Int): Boolean =
    val ch = clean.charAt(i)
    if ch == '-' then
      CharScan.isWhitespace(clean.charAt(i - 1)) || (i + 1 < n && CharScan.isWhitespace(clean.charAt(i + 1)))
    else
      (ch: @switch) match
        case '–' | '—' | '~' | '～' | ':' | '：' | '|' | '｜' => true
        case _                                           => false

  private def extractBaseStemBeforeSubtitle(clean: String): String =
    val n = clean.length
    var i = 1
    while i < n do
      if isSubtitleSplitSepAt(clean, i, n) then
        val left = trimEdgePunctuation(clean.substring(0, i))
        val right = trimEdgePunctuation(clean.substring(i + 1))
        if !left.isEmpty && right.length >= 2 then
          val packed = countCjkAndAlnumPacked(left)
          if (packed >>> 32).toInt >= 2 || (packed & 0xffffffffL).toInt >= 4 then return left
      i += 1
    null

  private def isAfterCounterBoundary(clean: String, afterCounter: Int): Boolean =
    if afterCounter >= clean.length then true
    else
      val ch = clean.charAt(afterCounter)
      if CharScan.isWhitespace(ch) || isSubtitleSeparator(ch) then true
      else
        (ch: @switch) match
          case '「' | '『' | '(' | '[' | '【' | '!' | '！' | '?' | '？' | ',' | '、' | '.' | '。' =>
            true
          case _ =>
            false

  /* Packs (value << 32 | nextIndex), or returns -1L when absent */
  private def readNumberPacked(text: String, startIdx: Int, allowKanji: Boolean): Long =
    val n = text.length
    var idx = CharScan.skipWhitespace(text, startIdx, n)
    if idx >= n then -1L
    else if CharScan.isAsciiDigit(text.charAt(idx)) then
      var num = 0
      var digits = 0
      while idx < n && CharScan.isAsciiDigit(text.charAt(idx)) && digits < 4 do
        num = num * 10 + (text.charAt(idx) - '0')
        idx += 1
        digits += 1
      if digits > 0 && (idx >= n || !CharScan.isAsciiDigit(text.charAt(idx))) then
        (num.toLong << 32) | (idx.toLong & 0xffffffffL)
      else -1L
    else if allowKanji then
      val k = kanjiDigitValue(text.charAt(idx))
      if k <= 0 then -1L
      else
        idx += 1
        if k == 10 && idx < n then
          val nextK = kanjiDigitValue(text.charAt(idx))
          if nextK >= 1 && nextK <= 9 then
            ((10 + nextK).toLong << 32) | ((idx + 1).toLong & 0xffffffffL)
          else (k.toLong << 32) | (idx.toLong & 0xffffffffL)
        else (k.toLong << 32) | (idx.toLong & 0xffffffffL)
    else -1L

  private def findCjkSeriesWord(clean: String): ExtractedPartMatch =
    val n = clean.length
    var sIdx = 0
    while sIdx < JpSeriesWords.length do
      val spec = JpSeriesWords(sIdx)
      val idx = clean.indexOf(spec.token)
      if idx > 0 then
        val afterIdx = idx + spec.token.length
        val afterOk =
          afterIdx == n ||
            CharScan.isWhitespace(clean.charAt(afterIdx)) ||
            isSubtitleSeparator(clean.charAt(afterIdx))
        if afterOk then
          val prefix = clean.substring(0, idx)
          if hasEnoughPrefix(prefix) then
            return new ExtractedPartMatch(prefix, spec.rawPart, spec.kind, spec.isMiddleKanji)
      sIdx += 1
    null

  private def findTrailingSingleKanjiPart(clean: String): ExtractedPartMatch =
    val n = clean.length
    if n < 3 then return null
    val prev = clean.charAt(n - 2)
    if !CharScan.isWhitespace(prev) && !isSubtitleSeparator(prev) then return null
    val prefix = clean.substring(0, n - 1)
    if !hasEnoughPrefix(prefix) then return null
    (clean.charAt(n - 1): @switch) match
      case '上' => new ExtractedPartMatch(prefix, PartNum(1), PartResolutionKind.ExplicitNumber, false)
      case '中' => new ExtractedPartMatch(prefix, PartNum(2), PartResolutionKind.ExplicitNumber, true)
      case '下' => new ExtractedPartMatch(prefix, PartNum(2), PartResolutionKind.SecondOrThird, false)
      case _   => null

  private def findCjkNarrativePart(clean: String): ExtractedPartMatch =
    val wordHit = findCjkSeriesWord(clean)
    if wordHit != null then return wordHit
    val singleHit = findTrailingSingleKanjiPart(clean)
    if singleHit != null then return singleHit
    val n = clean.length
    var i = 1
    while i < n do
      val part = matchCjkCounterAt(clean, i, requireExactEnd = false)
      if part > 0 then
        val prefix = clean.substring(0, i)
        if hasEnoughPrefix(prefix) then
          return new ExtractedPartMatch(prefix, PartNum(part), PartResolutionKind.ExplicitNumber, false)
      i += 1
    null

  private def matchExplicitLatinToken(
      clean: String,
      tokens: Array[RawToken],
      tIdx: Int
  ): ExtractedPartMatch =
    val tok = tokens(tIdx)
    val low = tok.text.toLowerCase(Locale.ROOT)
    val part =
      if tIdx > 0 && trimEdgePunctuation(low) == "prologue" then 0
      else
        val pref = parsePrefixedPartToken(low)
        if pref > 0 then pref
        else if tIdx + 1 < tokens.length && LatinPartPrefixSet.contains(trimEndPartPunct(low)) then
          parseSimplePartValue(tokens(tIdx + 1).text.toLowerCase(Locale.ROOT))
        else
          val hashNum = parseHashPartToken(low)
          if hashNum > 0 then hashNum else parseSlashPartToken(low)
    if part < 0 then null
    else
      val prefix = clean.substring(0, tok.startOff)
      if hasEnoughPrefix(prefix) then
        new ExtractedPartMatch(prefix, PartNum(part), PartResolutionKind.ExplicitNumber, false)
      else null

  private def findStandaloneLatinPart(clean: String, tokens: Array[RawToken]): ExtractedPartMatch =
    val tLen = tokens.length
    var tIdx = 1
    while tIdx < tLen do
      val tok = tokens(tIdx)
      val nextTok = if tIdx + 1 < tLen then tokens(tIdx + 1).text else null
      val followedBySubSep =
        nextTok != null && (
          (!nextTok.isEmpty && isSubtitleSeparator(nextTok.charAt(0))) ||
            (!tok.text.isEmpty && isSubtitleSeparator(tok.text.charAt(tok.text.length - 1)))
        )
      if tIdx == tLen - 1 || followedBySubSep then
        val num = parseStandalonePartNumber(trimEdgePunctuation(tok.text), allowRoman = true)
        if num > 0 then
          val prefix = clean.substring(0, tok.startOff)
          if hasEnoughPrefix(prefix) then
            return new ExtractedPartMatch(prefix, PartNum(num), PartResolutionKind.ExplicitNumber, false)
      tIdx += 1
    null

  private def findAttachedTrailingDigit(clean: String, lastTok: RawToken): ExtractedPartMatch =
    val rawLast = trimEdgePunctuation(lastTok.text)
    if rawLast.length < 2 then return null
    var digitStart = rawLast.length
    while digitStart > 0 && CharScan.isAsciiDigit(rawLast.charAt(digitStart - 1)) do
      digitStart -= 1
    val digitLen = rawLast.length - digitStart
    if digitStart <= 0 || digitLen < 1 || digitLen > 3 then return null
    val prevCh = rawLast.charAt(digitStart - 1)
    if !isCjkOrKana(prevCh) && !isSubtitleSeparator(prevCh) && prevCh != '.' then return null
    val num = parseBoundedInt(rawLast, digitStart, rawLast.length, 1, 199)
    if num < 0 then return null
    val cutPos = Math.min(lastTok.startOff + digitStart, clean.length)
    val prefix = clean.substring(0, cutPos)
    if hasEnoughPrefix(prefix) then
      new ExtractedPartMatch(prefix, PartNum(num), PartResolutionKind.ExplicitNumber, false)
    else null

  private def findLatinPartMarker(clean: String): ExtractedPartMatch =
    val tokens = tokenizeWithOffsets(clean)
    val tLen = tokens.length
    if tLen == 0 then return null
    var tIdx = 0
    while tIdx < tLen do
      val hit = matchExplicitLatinToken(clean, tokens, tIdx)
      if hit != null then return hit
      tIdx += 1
    val standaloneHit = findStandaloneLatinPart(clean, tokens)
    if standaloneHit != null then return standaloneHit
    findAttachedTrailingDigit(clean, tokens(tLen - 1))

  private def parsePrefixedPartToken(low: String): Int =
    val lowLen = low.length
    var i = 0
    while i < LatinPartPrefixArray.length do
      val prefix = LatinPartPrefixArray(i)
      val pLen = prefix.length
      if lowLen > pLen && low.startsWith(prefix) then
        var restStart = pLen
        val sepCh = low.charAt(restStart)
        if sepCh == '.' || sepCh == '-' || sepCh == '#' || sepCh == ':' then restStart += 1
        if restStart < lowLen && CharScan.isAsciiDigit(low.charAt(restStart)) then
          val endDigits = CharScan.scanAsciiDigitsEnd(low, restStart, lowLen)
          if endDigits == lowLen || isSubtitleSeparator(low.charAt(endDigits)) then
            val num = parseBoundedInt(low, restStart, endDigits, 1, 199)
            if num > 0 then return num
      i += 1
    -1

  private def parseSimplePartValue(rawLow: String): Int =
    val core = trimEdgePunctuation(rawLow)
    if core.isEmpty then -1
    else
      val n = parseBoundedInt(core, 0, core.length, 1, 199)
      if n > 0 then n else romanValue(core)

  private def parseStandalonePartNumber(core: String, allowRoman: Boolean): Int =
    if core.isEmpty then -1
    else
      val asInt = parseBoundedInt(core, 0, core.length, 1, 199)
      if asInt > 0 then asInt
      else if !allowRoman || !allRomanChars(core) then -1
      else
        val low = core.toLowerCase(Locale.ROOT)
        val r = romanValue(low)
        if r <= 0 || (low == "i" && core != "I") then -1 else r

  private def allRomanChars(s: String): Boolean =
    var i = 0
    val len = s.length
    while i < len do
      val ok =
        (s.charAt(i): @switch) match
          case 'I' | 'V' | 'X' | 'i' | 'v' | 'x' => true
          case _                                 => false
      if !ok then return false
      i += 1
    true

  private def buildSafeQueryStem(clean: String, maxWords: Int, maxChars: Int): String =
    val trimmed = trimEdgePunctuation(clean)
    if trimmed.isEmpty then ""
    else
      val words = splitWhitespace(trimmed)
      val joined =
        if words.length <= maxWords then trimmed
        else
          val sb = new java.lang.StringBuilder(maxChars)
          var i = 0
          while i < maxWords do
            if i > 0 then sb.putChar(' ')
            sb.put(words(i))
            i += 1
          sb.toString
      if joined.length <= maxChars then joined
      else CharScan.trim(joined.substring(0, maxChars))

  private def finalizeParsedSeries(
      rawStem: String,
      partOpt: Option[PartNum],
      partKind: PartResolutionKind,
      isMiddleKanji: Boolean
  ): ParsedSeriesTitle =
    val trimmed = trimEdgePunctuation(rawStem)
    val norm = normalizeKey(trimmed)
    val packed = countCjkAndAlnumPacked(norm.raw)
    val baseSubRaw = extractBaseStemBeforeSubtitle(trimmed)
    val baseSubNorm = if baseSubRaw != null then normalizeKey(baseSubRaw) else NormalizedStem.Empty
    val queryBase = if baseSubRaw != null then baseSubRaw else trimmed
    new ParsedSeriesTitle(
      seriesStem = norm,
      queryStem = buildSafeQueryStem(queryBase, maxWords = 6, maxChars = 48),
      partNumber = partOpt,
      cjkCount = (packed >>> 32).toInt,
      alnumCount = (packed & 0xffffffffL).toInt,
      partKind = partKind,
      isMiddleKanjiMarker = isMiddleKanji,
      baseStemBeforeSubtitle = baseSubNorm
    )

  private def extractSeriesStemAndPartClean(clean: String): ParsedSeriesTitle =
    if clean.isEmpty then EmptyParsedSeriesTitle
    else
      val cjkHit = findCjkNarrativePart(clean)
      if cjkHit != null then
        finalizeParsedSeries(cjkHit.prefixRaw, Some(cjkHit.rawPart), cjkHit.kind, cjkHit.isMiddleKanji)
      else
        val latinHit = findLatinPartMarker(clean)
        if latinHit != null then
          finalizeParsedSeries(latinHit.prefixRaw, Some(latinHit.rawPart), latinHit.kind, false)
        else
          finalizeParsedSeries(clean, None, PartResolutionKind.Unmarked, false)

  def extractVersionKey(rawTitle: String): VersionKey =
    val clean = cleanRawTitleText(rawTitle)
    if clean.isEmpty then EmptyVersionKey
    else
      val norm = normalizeKey(clean)
      val packed = countCjkAndAlnumPacked(norm.raw)
      val parsedSeries = extractSeriesStemAndPartClean(clean)
      val query = buildSafeQueryStem(clean, maxWords = 8, maxChars = 64)
      new VersionKey(
        queryStem = query,
        normalizedKey = norm,
        cjkCount = (packed >>> 32).toInt,
        alnumCount = (packed & 0xffffffffL).toInt,
        partNumber = parsedSeries.partNumber,
        partKind = parsedSeries.partKind,
        isMiddleKanjiMarker = parsedSeries.isMiddleKanjiMarker,
        stemWithoutPart = parsedSeries.seriesStem
      )

  def extractSeriesStemAndPart(rawTitle: String): ParsedSeriesTitle =
    extractSeriesStemAndPartClean(cleanRawTitleText(rawTitle))

  def osaDistance(a: String, b: String, maxDist: Int = 64): Int =
    val effMax = if maxDist < 0 then 0 else maxDist
    val n = Math.min(a.length, 96)
    val m = Math.min(b.length, 96)
    if Math.abs(n - m) > effMax then return effMax + 1
    if n == 0 then return m
    if m == 0 then return n
    var prev2 = new Array[Int](m + 1)
    var prev1 = new Array[Int](m + 1)
    var curr = new Array[Int](m + 1)
    var k = 0
    while k <= m do
      prev1(k) = k
      k += 1
    var i = 1
    while i <= n do
      curr(0) = i
      var rowMin = i
      val ca = a.charAt(i - 1)
      var j = 1
      while j <= m do
        val cb = b.charAt(j - 1)
        val cost = if ca == cb then 0 else 1
        var best = Math.min(Math.min(prev1(j) + 1, curr(j - 1) + 1), prev1(j - 1) + cost)
        if i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb then
          best = Math.min(best, prev2(j - 2) + 1)
        curr(j) = best
        if best < rowMin then rowMin = best
        j += 1
      if rowMin > effMax then return effMax + 1
      val tmp = prev2
      prev2 = prev1
      prev1 = curr
      curr = tmp
      i += 1
    prev1(m)

  def osaSimilarity(a: String, b: String): Double =
    if a == null || b == null || a.isEmpty || b.isEmpty then 0.0
    else if a == b then 1.0
    else
      val maxLen = Math.max(Math.min(a.length, 96), Math.min(b.length, 96))
      if maxLen <= 0 then 0.0
      else
        val dist = osaDistance(a, b, maxLen)
        SoaGuards.clampDouble(1.0 - dist.toDouble / maxLen.toDouble, 0.0, 1.0)

  private def collectLatinFromSource(
      raw: String,
      seenKeys: HashSet[String],
      out: ArrayList[String]
  ): Unit =
    if out.size() >= 4 || CharScan.isBlank(raw) then return
    val cleaned = cleanRawTitleText(raw)
    if cleaned.isEmpty then return
    val len = cleaned.length
    var start = 0
    while start <= len && out.size() < 4 do
      val pipeIdx = cleaned.indexOf('|', start)
      val end = if pipeIdx >= 0 then pipeIdx else len
      if end > start then
        val seg = trimEdgePunctuation(stripReleaseMarkers(cleaned.substring(start, end)))
        if !seg.isEmpty then
          val key = normalizeKey(seg)
          if key.nonEmpty && seenKeys.add(key.raw) then out.addUnit(seg)
      start = if pipeIdx >= 0 then pipeIdx + 1 else len + 1

  def extractLatinTitleCandidates(
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = ""
  ): IArray[String] =
    val out = new ArrayList[String](4)
    val seenKeys = new HashSet[String]()
    collectLatinFromSource(CharScan.nonNull(titleEnglish), seenKeys, out)
    collectLatinFromSource(CharScan.nonNull(titlePretty), seenKeys, out)
    collectLatinFromSource(CharScan.nonNull(fallbackTitle), seenKeys, out)
    if out.isEmpty() then SoaGuards.EmptyIStrings
    else IArray.unsafeFromArray(out.toArray(new Array[String](out.size())))

  def extractPreferredRomajiQueryStem(
      titleEnglish: String,
      titlePretty: String
  ): String =
    val candidates = extractLatinTitleCandidates(titlePretty = titlePretty, titleEnglish = titleEnglish)
    var i = 0
    while i < candidates.length do
      val cand = candidates(i)
      val alnum = (countCjkAndAlnumPacked(cand) & 0xffffffffL).toInt
      if alnum >= 4 then
        val series = extractSeriesStemAndPart(cand)
        if series.alnumCount >= 4 && !CharScan.isBlank(series.queryStem) then return series.queryStem
        val version = extractVersionKey(cand)
        if !CharScan.isBlank(version.queryStem) then return version.queryStem
      i += 1
    ""

  def extractBestParsedPart(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = ""
  ): Option[ParsedSeriesTitle] =
    var secondOrThirdFallback: ParsedSeriesTitle = null
    if !CharScan.isBlank(titleJapanese) then
      val jpParsed = extractSeriesStemAndPart(titleJapanese)
      jpParsed.partKind match
        case PartResolutionKind.ExplicitNumber if jpParsed.partNumber.isDefined =>
          return Some(jpParsed)
        case PartResolutionKind.SecondOrThird =>
          secondOrThirdFallback = jpParsed
        case PartResolutionKind.ExplicitNumber | PartResolutionKind.Unmarked =>
          ()
    val latinCandidates = extractLatinTitleCandidates(
      titlePretty = titlePretty,
      titleEnglish = titleEnglish,
      fallbackTitle = fallbackTitle
    )
    var i = 0
    while i < latinCandidates.length do
      val parsed = extractSeriesStemAndPart(latinCandidates(i))
      parsed.partKind match
        case PartResolutionKind.ExplicitNumber if parsed.partNumber.isDefined =>
          return Some(parsed)
        case PartResolutionKind.SecondOrThird if secondOrThirdFallback == null =>
          secondOrThirdFallback = parsed
        case PartResolutionKind.ExplicitNumber | PartResolutionKind.SecondOrThird | PartResolutionKind.Unmarked =>
          ()
      i += 1
    if secondOrThirdFallback != null then Some(secondOrThirdFallback) else None

  def extractBestPartNumber(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = "",
      clusterHasThreePartSignal: Boolean = false
  ): Option[PartNum] =
    extractBestParsedPart(titleJapanese, titlePretty, titleEnglish, fallbackTitle) match
      case Some(p) => p.resolvePartNumber(clusterHasThreePartSignal)
      case None    => None

  def clusterHasThreePartSignal(parsedTitles: IArray[ParsedSeriesTitle]): Boolean =
    var i = 0
    while i < parsedTitles.length do
      val p = parsedTitles(i)
      if p.isMiddleKanjiMarker then return true
      p.partKind match
        case PartResolutionKind.ExplicitNumber =>
          p.partNumber match
            case Some(n) if n.raw >= 3 && n.raw <= 90 => return true
            case Some(_) | None                       => ()
        case PartResolutionKind.Unmarked | PartResolutionKind.SecondOrThird =>
          ()
      i += 1
    false

  def scoreSeriesStemPair(
      aOpt: Option[ParsedSeriesTitle],
      cOpt: Option[ParsedSeriesTitle],
      sameCreator: Boolean,
      sameParody: Boolean
  ): UnitScore =
    aOpt match
      case None => UnitScore.Zero
      case Some(a) =>
        cOpt match
          case None    => UnitScore.Zero
          case Some(c) => UnitScore.clamped(scoreStemPairRaw(a, c, sameCreator, sameParody))

  private def scoreStemPairRaw(
      a: ParsedSeriesTitle,
      c: ParsedSeriesTitle,
      sameCreator: Boolean,
      sameParody: Boolean
  ): Double =
    val sa = a.seriesStem.raw
    val sc = c.seriesStem.raw
    val minCjk = Math.min(a.cjkCount, c.cjkCount)
    val minAlnum = Math.min(a.alnumCount, c.alnumCount)
    if minCjk < 2 && minAlnum < 4 then return 0.0

    val allowWithoutCreator = sameParody && (minCjk >= 4 || minAlnum >= 8)
    if !sameCreator && !allowWithoutCreator then
      val strongNoCreator =
        sa == sc && (minCjk >= 6 || minAlnum >= 12) &&
          a.partNumber.isDefined && c.partNumber.isDefined && a.partNumber != c.partNumber
      return if strongNoCreator then 0.78 else 0.0

    if sa == sc then
      return
        if sameCreator then 0.92
        else if a.partNumber.isDefined || c.partNumber.isDefined then 0.80
        else 0.0

    val baseA = if a.baseStemBeforeSubtitle.nonEmpty then a.baseStemBeforeSubtitle.raw else sa
    val baseC = if c.baseStemBeforeSubtitle.nonEmpty then c.baseStemBeforeSubtitle.raw else sc
    if !baseA.isEmpty && baseA == baseC then
      val bPacked = countCjkAndAlnumPacked(baseA)
      val bCjk = (bPacked >>> 32).toInt
      val bAlnum = (bPacked & 0xffffffffL).toInt
      if sameCreator && (bCjk >= 2 || bAlnum >= 4) then return 0.88
      if !sameCreator && sameParody && (bCjk >= 5 || bAlnum >= 10) then return 0.76

    val minLen = Math.min(sa.length, sc.length)
    val maxLen = Math.max(sa.length, sc.length)
    val prefixAllowedCreator = sameCreator || (sameParody && (minCjk >= 5 || minAlnum >= 10))
    val prefixEnough =
      (sameCreator && (minCjk >= 3 || minAlnum >= 7)) || minCjk >= 5 || minAlnum >= 10
    val maxPrefixDelta = if sameCreator then 28 else 14
    if prefixAllowedCreator && prefixEnough && (maxLen - minLen) <= maxPrefixDelta &&
      (sa.startsWith(sc) || sc.startsWith(sa))
    then
      val longer = if sa.length >= sc.length then sa else sc
      val boundaryOk = minCjk >= 3 || (minLen < longer.length && longer.charAt(minLen) == ' ')
      val ratioOk =
        (a.partNumber.isDefined || c.partNumber.isDefined) ||
          (maxLen > 0 && minLen.toDouble / maxLen.toDouble >= 0.65)
      if boundaryOk && ratioOk then return if sameCreator then 0.84 else 0.72

    if Math.abs(sa.length - sc.length) <= 2 && (minCjk >= 4 || minLen >= 6) then
      val allowedDist = if minLen >= 10 then 2 else 1
      val dist = osaDistance(sa, sc, allowedDist)
      if dist <= allowedDist then
        return if sameCreator then 0.82 - dist * 0.06 else 0.70 - dist * 0.06

    0.0

  def extractPreferredSeriesQueryStems(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = ""
  ): PreferredSeriesStems =
    var jp: ParsedSeriesTitle = null
    if !CharScan.isBlank(titleJapanese) then
      val parsed = extractSeriesStemAndPart(titleJapanese)
      if parsed.cjkCount >= 2 || parsed.alnumCount >= 4 then jp = parsed
    val latinCandidates = extractLatinTitleCandidates(
      titlePretty = titlePretty,
      titleEnglish = titleEnglish,
      fallbackTitle = fallbackTitle
    )
    var en: ParsedSeriesTitle = null
    var i = 0
    while i < latinCandidates.length && en == null do
      val parsed = extractSeriesStemAndPart(latinCandidates(i))
      if parsed.cjkCount >= 2 || parsed.alnumCount >= 4 then en = parsed
      i += 1
    new PreferredSeriesStems(jp, en)

  private def buildCombinedLower(t1: String, t2: String, t3: String): String =
    val s1 = CharScan.nonNull(t1)
    val s2 = CharScan.nonNull(t2)
    val s3 = CharScan.nonNull(t3)
    val sb = new java.lang.StringBuilder(s1.length + s2.length + s3.length + 2)
    sb.put(s1)
    sb.putChar(' ')
    sb.put(s2)
    sb.putChar(' ')
    sb.put(s3)
    sb.toString.toLowerCase(Locale.ROOT)

  def hasColorizedMarker(
      titleJapanese: String,
      titleEnglish: String,
      fallbackTitle: String,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagStart: Int,
      tagEnd: Int
  ): Boolean =
    var i = tagStart
    while i < tagEnd do
      if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeTag &&
        CharScan.trimLowerRoot(tagNames(i)) == "full color"
      then return true
      i += 1
    containsAnySubstring(buildCombinedLower(titleJapanese, titleEnglish, fallbackTitle), ColorizedTitleMarkers)

  def hasColorizedMarkerAt(batch: GalleryBatch, idx: Int): Boolean =
    hasColorizedMarker(
      titleJapanese = batch.titleJp(idx),
      titleEnglish = batch.titleEn(idx),
      fallbackTitle = batch.fallbackTitle(idx),
      tagTypeIds = batch.tagTypeIds,
      tagNames = batch.tagNames,
      tagStart = batch.tagStart(idx),
      tagEnd = batch.tagEnd(idx)
    )

  def hasUncensoredMarker(
      titleJapanese: String,
      titleEnglish: String,
      fallbackTitle: String,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagStart: Int,
      tagEnd: Int
  ): Boolean =
    var i = tagStart
    while i < tagEnd do
      if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeTag then
        val low = CharScan.trimLowerRoot(tagNames(i))
        if low == "uncensored" || low == "decensored" then return true
      i += 1
    containsAnySubstring(buildCombinedLower(titleJapanese, titleEnglish, fallbackTitle), UncensoredTitleMarkers)

  def hasUncensoredMarkerAt(batch: GalleryBatch, idx: Int): Boolean =
    hasUncensoredMarker(
      titleJapanese = batch.titleJp(idx),
      titleEnglish = batch.titleEn(idx),
      fallbackTitle = batch.fallbackTitle(idx),
      tagTypeIds = batch.tagTypeIds,
      tagNames = batch.tagNames,
      tagStart = batch.tagStart(idx),
      tagEnd = batch.tagEnd(idx)
    )

  def looksLikeNumberedSeriesWork(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      tagTypeIds: IArray[Byte],
      tagNames: IArray[String],
      tagStart: Int,
      tagEnd: Int
  ): Boolean =
    if extractBestPartNumber(titleJapanese, titlePretty, titleEnglish).isDefined then return true
    var i = tagStart
    while i < tagEnd do
      if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeTag then
        val low = CharScan.trimLowerRoot(tagNames(i))
        if low == "multi-work series" || low == "story arc" then return true
      i += 1
    false

  def looksLikeNumberedSeriesWorkAt(batch: GalleryBatch, idx: Int): Boolean =
    looksLikeNumberedSeriesWork(
      titleJapanese = batch.titleJp(idx),
      titlePretty = batch.titlePretty(idx),
      titleEnglish = batch.titleEn(idx),
      tagTypeIds = batch.tagTypeIds,
      tagNames = batch.tagNames,
      tagStart = batch.tagStart(idx),
      tagEnd = batch.tagEnd(idx)
    )

  private[discovery] def hasNonFirstPart(opt: Option[PartNum]): Boolean =
    opt match
      case Some(p) => p.raw >= 2 || p.isPrologue
      case None    => false

  private[discovery] inline def isOneSidedPartConflict(a: Option[PartNum], b: Option[PartNum]): Boolean =
    (hasNonFirstPart(a) && b.isEmpty) || (hasNonFirstPart(b) && a.isEmpty)

  private def isLatinVersionPairMatch(
      aVer: VersionKey,
      cVer: VersionKey,
      anchorPart: Option[PartNum],
      candPart: Option[PartNum]
  ): Boolean =
    if aVer.normalizedKey == cVer.normalizedKey then true
    else
      aVer.stemWithoutPart.nonEmpty &&
        aVer.stemWithoutPart == cVer.stemWithoutPart &&
        anchorPart == candPart &&
        (Math.min(aVer.alnumCount, cVer.alnumCount) >= 5 || Math.min(aVer.cjkCount, cVer.cjkCount) >= 2)

  private def hasMatchingLatinVersion(
      aLatin: IArray[String],
      cLatin: IArray[String],
      anchorPart: Option[PartNum],
      candPart: Option[PartNum]
  ): Boolean =
    var ai = 0
    while ai < aLatin.length do
      val aVer = extractVersionKey(aLatin(ai))
      if aVer.normalizedKey.nonEmpty && (aVer.alnumCount >= 4 || aVer.cjkCount >= 2) then
        var ci = 0
        while ci < cLatin.length do
          val cVer = extractVersionKey(cLatin(ci))
          if cVer.normalizedKey.nonEmpty && (cVer.alnumCount >= 4 || cVer.cjkCount >= 2) &&
            isLatinVersionPairMatch(aVer, cVer, anchorPart, candPart)
          then return true
          ci += 1
      ai += 1
    false

  def isSameEditionTranslation(
      anchorJp: String,
      anchorPretty: String,
      anchorEng: String,
      anchorPages: PageCount,
      anchorPart: Option[PartNum],
      candJp: String,
      candPretty: String,
      candEng: String,
      candPages: PageCount,
      candPart: Option[PartNum],
      sameCreator: Boolean
  ): Boolean =
    val partConflict = anchorPart.isDefined && candPart.isDefined && anchorPart != candPart
    if partConflict || isOneSidedPartConflict(anchorPart, candPart) then return false

    val pagesCompatible =
      if anchorPages.raw <= 0 || candPages.raw <= 0 then true
      else
        val delta = anchorPages.absDiff(candPages)
        val refPages = anchorPages.maxWith(candPages).raw
        delta <= Math.max(8, (refPages * 20) / 100)

    val aJpVer = extractVersionKey(anchorJp)
    val cJpVer = extractVersionKey(candJp)
    val jpExact =
      aJpVer.normalizedKey.nonEmpty &&
        aJpVer.normalizedKey == cJpVer.normalizedKey &&
        (Math.min(aJpVer.cjkCount, cJpVer.cjkCount) >= 2 ||
          Math.min(aJpVer.alnumCount, cJpVer.alnumCount) >= 4)
    if jpExact && pagesCompatible then return true
    if !sameCreator || !pagesCompatible then return false
    val aLatin = extractLatinTitleCandidates(titlePretty = anchorPretty, titleEnglish = anchorEng)
    val cLatin = extractLatinTitleCandidates(titlePretty = candPretty, titleEnglish = candEng)
    hasMatchingLatinVersion(aLatin, cLatin, anchorPart, candPart)

  /* Returns bitmask: bit 0 = sameCreator, bit 1 = sameParody */
  def checkCreatorAndParodyOverlapPacked(
      tagTypeIdsA: IArray[Byte],
      tagNamesA: IArray[String],
      startA: Int,
      endA: Int,
      tagTypeIdsB: IArray[Byte],
      tagNamesB: IArray[String],
      startB: Int,
      endB: Int
  ): Int =
    if startA >= endA || startB >= endB then return 0
    val aCreators = new HashSet[String]()
    val aParodies = new HashSet[String]()
    var i = startA
    while i < endA do
      val low = CharScan.trimLowerRoot(tagNamesA(i))
      if !low.isEmpty then
        (tagTypeIdsA(i).toInt: @switch) match
          case DiscoveryTagConstants.TagTypeArtist | DiscoveryTagConstants.TagTypeGroup =>
            aCreators.addUnit(low)
          case DiscoveryTagConstants.TagTypeParody =>
            if low != "original" then aParodies.addUnit(low)
          case _ => ()
      i += 1
    if aCreators.isEmpty() && aParodies.isEmpty() then return 0
    var mask = 0
    var j = startB
    while j < endB && mask != 3 do
      val low = CharScan.trimLowerRoot(tagNamesB(j))
      if !low.isEmpty then
        (tagTypeIdsB(j).toInt: @switch) match
          case DiscoveryTagConstants.TagTypeArtist | DiscoveryTagConstants.TagTypeGroup =>
            if aCreators.contains(low) then mask |= 1
          case DiscoveryTagConstants.TagTypeParody =>
            if aParodies.contains(low) then mask |= 2
          case _ => ()
      j += 1
    mask

  private def parseLatinSeriesArray(rawCandidates: IArray[String]): Array[ParsedSeriesTitle] =
    val n = rawCandidates.length
    val out = new Array[ParsedSeriesTitle](n)
    var i = 0
    while i < n do
      out(i) = extractSeriesStemAndPart(rawCandidates(i))
      i += 1
    out

  private def bestLatinSeriesScore(
      aLatin: Array[ParsedSeriesTitle],
      cLatin: Array[ParsedSeriesTitle],
      sameCreator: Boolean,
      sameParody: Boolean
  ): Double =
    var best = 0.0
    var ai = 0
    while ai < aLatin.length do
      var ci = 0
      while ci < cLatin.length do
        val sc = scoreStemPairRaw(aLatin(ai), cLatin(ci), sameCreator, sameParody)
        if sc > best then best = sc
        ci += 1
      ai += 1
    best

  def matchSeriesSibling(
      anchorTitleJp: String,
      anchorTitlePretty: String,
      anchorTitleEng: String,
      anchorPages: PageCount,
      sameCreator: Boolean,
      sameParody: Boolean,
      candTitleJp: String,
      candTitlePretty: String,
      candTitleEng: String,
      candFallbackTitle: String,
      candPages: PageCount
  ): SeriesMatchResult =
    val aJp = if !CharScan.isBlank(anchorTitleJp) then Some(extractSeriesStemAndPart(anchorTitleJp)) else None
    val aLatin = parseLatinSeriesArray(
      extractLatinTitleCandidates(titlePretty = anchorTitlePretty, titleEnglish = anchorTitleEng)
    )
    val cJp = if !CharScan.isBlank(candTitleJp) then Some(extractSeriesStemAndPart(candTitleJp)) else None
    val cLatin = parseLatinSeriesArray(
      extractLatinTitleCandidates(
        titlePretty = candTitlePretty,
        titleEnglish = candTitleEng,
        fallbackTitle = candFallbackTitle
      )
    )
    val aBestPart = extractBestParsedPart(anchorTitleJp, anchorTitlePretty, anchorTitleEng)
    val cBestPart = extractBestParsedPart(candTitleJp, candTitlePretty, candTitleEng, candFallbackTitle)
    val anchorPart = aBestPart match
      case Some(p) => p.partNumber
      case None    => None
    val candPart = cBestPart match
      case Some(p) => p.partNumber
      case None    => None
    val anchorPartKind = aBestPart match
      case Some(p) => p.partKind
      case None    => PartResolutionKind.Unmarked
    val candPartKind = cBestPart match
      case Some(p) => p.partKind
      case None    => PartResolutionKind.Unmarked

    val noMatch = new SeriesMatchResult(
      isSeries = false,
      anchorPart = anchorPart,
      candidatePart = candPart,
      confidence = UnitScore.Zero,
      anchorPartKind = anchorPartKind,
      candidatePartKind = candPartKind
    )

    val effectiveCandEng = if CharScan.isBlank(candTitleEng) then candFallbackTitle else candTitleEng
    if isSameEditionTranslation(
        anchorJp = anchorTitleJp,
        anchorPretty = anchorTitlePretty,
        anchorEng = anchorTitleEng,
        anchorPages = anchorPages,
        anchorPart = anchorPart,
        candJp = candTitleJp,
        candPretty = candTitlePretty,
        candEng = effectiveCandEng,
        candPages = candPages,
        candPart = candPart,
        sameCreator = sameCreator
      )
    then return noMatch

    val jpStemScore = scoreSeriesStemPair(aJp, cJp, sameCreator, sameParody).raw
    val enStemScore = bestLatinSeriesScore(aLatin, cLatin, sameCreator, sameParody)
    val bestStemScore = Math.max(jpStemScore, enStemScore)
    if bestStemScore <= 0.0 then return noMatch

    val differentParts =
      (anchorPart.isDefined && candPart.isDefined && anchorPart != candPart) ||
        (anchorPart.isEmpty && candPart.isDefined) ||
        (anchorPart.isDefined && candPart.isEmpty)
    val refPages = anchorPages.maxWith(candPages).raw
    val distinctPageCount =
      anchorPages.raw > 0 && candPages.raw > 0 &&
        anchorPages.absDiff(candPages) > Math.max(3, (refPages * 8) / 100)
    if !differentParts && !distinctPageCount then return noMatch

    val bonus = if differentParts then 0.15 else 0.0
    new SeriesMatchResult(
      isSeries = true,
      anchorPart = anchorPart,
      candidatePart = candPart,
      confidence = UnitScore.clamped(bestStemScore + bonus),
      anchorPartKind = anchorPartKind,
      candidatePartKind = candPartKind
    )

  def matchSeriesSiblingAt(
      batch: GalleryBatch,
      anchorIdx: Int,
      candIdx: Int
  ): SeriesMatchResult =
    val mask = checkCreatorAndParodyOverlapPacked(
      tagTypeIdsA = batch.tagTypeIds,
      tagNamesA = batch.tagNames,
      startA = batch.tagStart(anchorIdx),
      endA = batch.tagEnd(anchorIdx),
      tagTypeIdsB = batch.tagTypeIds,
      tagNamesB = batch.tagNames,
      startB = batch.tagStart(candIdx),
      endB = batch.tagEnd(candIdx)
    )
    matchSeriesSibling(
      anchorTitleJp = batch.titleJp(anchorIdx),
      anchorTitlePretty = batch.titlePretty(anchorIdx),
      anchorTitleEng = batch.titleEn(anchorIdx),
      anchorPages = batch.pageCountAt(anchorIdx),
      sameCreator = (mask & 1) != 0,
      sameParody = (mask & 2) != 0,
      candTitleJp = batch.titleJp(candIdx),
      candTitlePretty = batch.titlePretty(candIdx),
      candTitleEng = batch.titleEn(candIdx),
      candFallbackTitle = batch.fallbackTitle(candIdx),
      candPages = batch.pageCountAt(candIdx)
    )

  def matchSeriesSiblingTitles(
      anchorTitle: String,
      anchorTagTypeIds: IArray[Byte],
      anchorTagNames: IArray[String],
      candidateTitle: String,
      candidateTagTypeIds: IArray[Byte],
      candidateTagNames: IArray[String]
  ): SeriesMatchResult =
    val mask = checkCreatorAndParodyOverlapPacked(
      tagTypeIdsA = anchorTagTypeIds,
      tagNamesA = anchorTagNames,
      startA = 0,
      endA = Math.min(anchorTagTypeIds.length, anchorTagNames.length),
      tagTypeIdsB = candidateTagTypeIds,
      tagNamesB = candidateTagNames,
      startB = 0,
      endB = Math.min(candidateTagTypeIds.length, candidateTagNames.length)
    )
    matchSeriesSibling(
      anchorTitleJp = "",
      anchorTitlePretty = anchorTitle,
      anchorTitleEng = "",
      anchorPages = PageCount(0),
      sameCreator = (mask & 1) != 0,
      sameParody = (mask & 2) != 0,
      candTitleJp = "",
      candTitlePretty = candidateTitle,
      candTitleEng = "",
      candFallbackTitle = candidateTitle,
      candPages = PageCount(0)
    )
