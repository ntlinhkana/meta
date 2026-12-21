package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, SoaGuards}
import DomainTypes.{NormalizedStem, PageCount, PartNum, UnitScore}
import java.util.Locale
import scala.annotation.{switch, tailrec}
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.util.boundary, boundary.break

/*
 * Closed ADT describing how a work's part number was determined from its title.
 * ordinalCode matches com.kana.meta.core.policy.PartResolutionKind ordinals:
 * 0=NONE (Unmarked), 1=EXPLICIT_NUMBER, 2=SECOND_OR_THIRD.
 */
enum PartResolutionKind(val ordinalCode: Int) derives CanEqual:
  case Unmarked extends PartResolutionKind(0)
  case ExplicitNumber extends PartResolutionKind(1)
  case SecondOrThird extends PartResolutionKind(2)

object PartResolutionKind:
  def fromOrdinalCode(code: Int): PartResolutionKind =
    (code: @switch) match
      case 1 => ExplicitNumber
      case 2 => SecondOrThird
      case _ => Unmarked

final case class VersionKey(
    queryStem: String,
    normalizedKey: NormalizedStem,
    cjkCount: Int,
    alnumCount: Int,
    partNumber: Option[PartNum],
    partKind: PartResolutionKind,
    isMiddleKanjiMarker: Boolean,
    stemWithoutPart: NormalizedStem
) derives CanEqual

final case class ParsedSeriesTitle(
    seriesStem: NormalizedStem,
    queryStem: String,
    partNumber: Option[PartNum],
    cjkCount: Int,
    alnumCount: Int,
    partKind: PartResolutionKind,
    isMiddleKanjiMarker: Boolean,
    baseStemBeforeSubtitle: NormalizedStem
) derives CanEqual:
  def resolvePartNumber(clusterHasThreePartSignal: Boolean): Option[PartNum] =
    partKind match
      case PartResolutionKind.Unmarked       => None
      case PartResolutionKind.ExplicitNumber => partNumber
      case PartResolutionKind.SecondOrThird  => Some(PartNum(if clusterHasThreePartSignal then 3 else 2))

final case class SeriesMatchResult(
    isSeries: Boolean,
    anchorPart: Option[PartNum] = None,
    candidatePart: Option[PartNum] = None,
    confidence: UnitScore = UnitScore.Zero,
    anchorPartKind: PartResolutionKind = PartResolutionKind.Unmarked,
    candidatePartKind: PartResolutionKind = PartResolutionKind.Unmarked
) derives CanEqual

/*
 * Zero-regex Scala 3.9.0 engine with 100% behavioral parity with
 * com.kana.meta.core.policy.SeriesStemPolicy (including all 1.4 fixes:
 * pipe Romaji extraction, mid-title CJK counter boundary guard, intra-word
 * hyphen preservation, CJK title quotes, prologue Part 0, context-aware
 * SecondOrThird resolution, OSA similarity, and exact series stem thresholds).
 */
object SeriesStemEngine:

  private final case class CjkPartSpec(
      token: String,
      rawPart: PartNum,
      kind: PartResolutionKind,
      isMiddleKanji: Boolean = false
  )

  private final case class ExtractedPartMatch(
      prefixRaw: String,
      rawPart: PartNum,
      kind: PartResolutionKind,
      isMiddleKanji: Boolean = false
  )

  private type CharCounts = (cjk: Int, alnum: Int)
  private type NumberRead = (value: Int, nextIndex: Int)
  private type RawToken = (text: String, startOff: Int, endOff: Int)
  type CreatorParodyOverlap = (sameCreator: Boolean, sameParody: Boolean)
  type PreferredSeriesStems = (jp: Option[ParsedSeriesTitle], en: Option[ParsedSeriesTitle])

  private val EmptyVersionKey: VersionKey = VersionKey(
    queryStem = "",
    normalizedKey = NormalizedStem.Empty,
    cjkCount = 0,
    alnumCount = 0,
    partNumber = None,
    partKind = PartResolutionKind.Unmarked,
    isMiddleKanjiMarker = false,
    stemWithoutPart = NormalizedStem.Empty
  )

  private val EmptyParsedSeriesTitle: ParsedSeriesTitle = ParsedSeriesTitle(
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
  private val ReleaseMarkersCjk: IArray[String] = IArray(
    "完全無修正",
    "デジタル修正版",
    "中国語翻訳",
    "中国翻訳",
    "中文翻訳",
    "中文翻译",
    "韓国翻訳",
    "個人漢化",
    "个人汉化",
    "デジタル版",
    "同人誌版",
    "フルカラー",
    "カラー版",
    "無修正版",
    "无修正版",
    "無修正",
    "无修正",
    "無修版",
    "无修版",
    "無修",
    "无修",
    "修正版",
    "完全版",
    "電子版",
    "电子版",
    "fanza版",
    "dlsite版",
    "中国語",
    "デジタル",
    "漢化",
    "汉化",
    "英訳",
    "中文",
    "dl版",
    "修正"
  )

  private val ReleaseMarkersLatin: Set[String] = Set(
    "decensored",
    "uncensored",
    "censored",
    "rewrite",
    "english",
    "chinese",
    "japanese",
    "korean",
    "translated",
    "scanlation",
    "mtl",
    "cleaned",
    "typeset",
    "redraw",
    "digital",
    "ongoing",
    "colorized",
    "colored",
    "anthology",
    "comic",
    "ver",
    "version",
    "edition",
    "fanza",
    "dlsite",
    "fakku",
    "irodori",
    "raw",
    "dl"
  )

  private val LatinPartPrefixArray: IArray[String] = IArray(
    "part",
    "pt",
    "ch",
    "chap",
    "chapter",
    "vol",
    "volume",
    "ep",
    "episode",
    "no",
    "book",
    "act",
    "stage",
    "round",
    "story",
    "case",
    "issue",
    "file"
  )

  private val LatinPartPrefixSet: Set[String] = LatinPartPrefixArray.toSet

  private val JpSeriesWords: IArray[CjkPartSpec] = IArray(
    CjkPartSpec("プロローグ", PartNum.Prologue, PartResolutionKind.ExplicitNumber),
    CjkPartSpec("導入編", PartNum.Prologue, PartResolutionKind.ExplicitNumber),
    CjkPartSpec("序章", PartNum.Prologue, PartResolutionKind.ExplicitNumber),
    CjkPartSpec("序幕", PartNum.Prologue, PartResolutionKind.ExplicitNumber),
    CjkPartSpec("完結編", PartNum(4), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("完結篇", PartNum(4), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("完结篇", PartNum(4), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("完结编", PartNum(4), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("最終話", PartNum(4), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("最终话", PartNum(4), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("番外編", PartNum.Extra, PartResolutionKind.ExplicitNumber),
    CjkPartSpec("番外篇", PartNum.Extra, PartResolutionKind.ExplicitNumber),
    CjkPartSpec("前編", PartNum(1), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("前篇", PartNum(1), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("上巻", PartNum(1), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("上卷", PartNum(1), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("上篇", PartNum(1), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("上冊", PartNum(1), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("上册", PartNum(1), PartResolutionKind.ExplicitNumber),
    CjkPartSpec("中編", PartNum(2), PartResolutionKind.ExplicitNumber, isMiddleKanji = true),
    CjkPartSpec("中篇", PartNum(2), PartResolutionKind.ExplicitNumber, isMiddleKanji = true),
    CjkPartSpec("中巻", PartNum(2), PartResolutionKind.ExplicitNumber, isMiddleKanji = true),
    CjkPartSpec("中卷", PartNum(2), PartResolutionKind.ExplicitNumber, isMiddleKanji = true),
    CjkPartSpec("中冊", PartNum(2), PartResolutionKind.ExplicitNumber, isMiddleKanji = true),
    CjkPartSpec("中册", PartNum(2), PartResolutionKind.ExplicitNumber, isMiddleKanji = true),
    CjkPartSpec("後編", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("後篇", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("后篇", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("后编", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("下巻", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("下卷", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("下篇", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("下冊", PartNum(2), PartResolutionKind.SecondOrThird),
    CjkPartSpec("下册", PartNum(2), PartResolutionKind.SecondOrThird)
  )

  /* Symmetric OSA similarity typeclass instance for NormalizedStem */
  given normalizedStemOsaScorer: SymmetricScorer[NormalizedStem] with
    def similarity(a: NormalizedStem, b: NormalizedStem): Double =
      osaSimilarity(a.raw, b.raw)

  private[discovery] inline def nonNull(s: String): String =
    if s == null then "" else s

  /* Matches Kotlin Char.isWhitespace() including Unicode space separators */
  private[discovery] inline def isTitleWhitespace(c: Char): Boolean =
    Character.isWhitespace(c) || Character.isSpaceChar(c)

  private[discovery] def isTitleBlank(s: String): Boolean =
    if s == null || s.isEmpty then true
    else
      boundary:
        var i = 0
        while i < s.length do
          if !isTitleWhitespace(s.charAt(i)) then break(false)
          i += 1
        true

  private[discovery] def trimTitleWhitespace(s: String): String =
    if s == null || s.isEmpty then ""
    else
      val len = s.length
      var l = 0
      var r = len
      while l < r && isTitleWhitespace(s.charAt(l)) do l += 1
      while r > l && isTitleWhitespace(s.charAt(r - 1)) do r -= 1
      if l == 0 && r == len then s else s.substring(l, r)

  private[discovery] def trimLowerRoot(s: String): String =
    val t = trimTitleWhitespace(s)
    if t.isEmpty then "" else t.toLowerCase(Locale.ROOT)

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
    if isTitleWhitespace(c) || isTitleQuoteChar(c) then true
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

  /* Zero-allocation ASCII integer parser matching Kotlin toIntOrNull() semantics */
  private def parseAsciiIntOpt(s: String, start: Int, end: Int): Option[Int] =
    if start < 0 || end > s.length || start >= end then None
    else
      var i = start
      var neg = false
      val first = s.charAt(i)
      if first == '+' then i += 1
      else if first == '-' then
        neg = true
        i += 1
      if i >= end then None
      else
        boundary:
          var acc = 0L
          while i < end do
            val c = s.charAt(i)
            if !CharScan.isAsciiDigit(c) then break(None)
            acc = acc * 10L + (c - '0').toLong
            if !neg && acc > Int.MaxValue.toLong then break(None)
            if neg && -acc < Int.MinValue.toLong then break(None)
            i += 1
          Some(if neg then (-acc).toInt else acc.toInt)

  /* Custom zero-regex extractor matching a balanced bracket pair at index */
  private object BracketedSpan:
    def unapply(input: (raw: String, index: Int)): Option[(inner: String, nextIndex: Int)] =
      val raw = input.raw
      val i = input.index
      val len = raw.length
      if i >= len then None
      else
        val openCh = raw.charAt(i)
        val closeCh = matchingCloseBracket(openCh)
        if closeCh == '\u0000' then None
        else
          var depth = 1
          var j = i + 1
          while j < len && depth > 0 do
            val cj = raw.charAt(j)
            if cj == openCh then depth += 1
            else if cj == closeCh then depth -= 1
            j += 1
          if depth == 0 then Some((inner = raw.substring(i + 1, j - 1), nextIndex = j))
          else None

  /* Custom zero-regex extractor splitting a cleaned title on ASCII pipe '|' */
  private object PipeSplit:
    def unapply(cleaned: String): Option[IArray[String]] =
      if cleaned.isEmpty then None
      else
        val segs = new ArrayBuffer[String](4)
        val len = cleaned.length
        @tailrec
        def loop(start: Int): Unit =
          val pipeIdx = cleaned.indexOf('|', start)
          val end = if pipeIdx >= 0 then pipeIdx else len
          if end > start then segs += cleaned.substring(start, end)
          if pipeIdx >= 0 && pipeIdx + 1 <= len then loop(pipeIdx + 1)
        loop(0)
        if segs.isEmpty then None else Some(IArray.unsafeFromArray(segs.toArray))

  def stripAllBracketPairs(raw: String): String =
    val src = nonNull(raw)
    if src.isEmpty then ""
    else
      val len = src.length
      val sb = new java.lang.StringBuilder(len)
      @tailrec
      def scan(i: Int): Unit =
        if i >= len then ()
        else
          (raw = src, index = i) match
            case BracketedSpan(inner, nextIndex) =>
              if sb.length > 0 && hasEnoughPrefix(sb.toString) && isPureBracketPartMarker(inner) then
                val _ = sb.append(' ').append(trimTitleWhitespace(inner)).append(' ')
              else
                val _ = sb.append(' ')
              scan(nextIndex)
            case _ =>
              val _ = sb.append(src.charAt(i))
              scan(i + 1)
      scan(0)
      sb.toString

  private def isPureBracketPartMarker(rawInner: String): Boolean =
    val folded = foldAndTrimBracketInner(rawInner)
    if folded.isEmpty || folded.length > 24 then false
    else
      boundary:
        var sIdx = 0
        while sIdx < JpSeriesWords.length do
          if folded == JpSeriesWords(sIdx).token then break(true)
          sIdx += 1
        if folded == "上" || folded == "中" || folded == "下" then break(true)

        val f0 = folded.charAt(0)
        val fLen = folded.length
        if f0 == '第' then
          readNumberAt(folded, 1, allowKanji = true) match
            case Some(parsed) =>
              if parsed.value >= 1 && parsed.value <= 199 &&
                parsed.nextIndex == fLen - 1 &&
                isJpCounterSuffix(folded.charAt(parsed.nextIndex))
              then break(true)
            case None => ()
        if (f0 == 'そ' || f0 == '其') && fLen >= 3 && folded.charAt(1) == 'の' then
          readNumberAt(folded, 2, allowKanji = true) match
            case Some(parsed) =>
              if parsed.value >= 1 && parsed.value <= 199 && parsed.nextIndex == fLen then break(true)
            case None => ()
        if CharScan.isAsciiDigit(f0) then
          readNumberAt(folded, 0, allowKanji = false) match
            case Some(parsed) =>
              if parsed.value >= 1 && parsed.value <= 199 &&
                parsed.nextIndex == fLen - 1 &&
                isJpCounterSuffix(folded.charAt(parsed.nextIndex))
              then break(true)
            case None => ()

        val low = folded.toLowerCase(Locale.ROOT)
        if parsePrefixedPartToken(low).isDefined then break(true)
        if low.startsWith("#") && low.length >= 2 && low.length <= 4 then
          parseAsciiIntOpt(low, 1, low.length) match
            case Some(n) if n >= 1 && n <= 199 => break(true)
            case _                             => ()

        val slashIdx = low.indexOf('/')
        val rightLen = low.length - slashIdx - 1
        if slashIdx >= 1 && slashIdx <= 3 && rightLen >= 1 && rightLen <= 3 then
          parseAsciiIntOpt(low, 0, slashIdx) match
            case Some(leftNum) if leftNum >= 1 && leftNum <= 99 =>
              parseAsciiIntOpt(low, slashIdx + 1, low.length) match
                case Some(rightNum) if rightNum >= leftNum && rightNum <= 99 => break(true)
                case _                                                       => ()
            case _ => ()

        val parts = splitWhitespace(low)
        if parts.length == 2 then
          val head = trimEndPartPunct(parts(0))
          if LatinPartPrefixSet.contains(head) && parseSimplePartValue(parts(1)).isDefined then
            break(true)
        if parts.length == 1 then
          val single = trimEdgePunctuation(folded)
          if parseAsciiIntOpt(single, 0, single.length).exists(n => n >= 1 && n <= 99) then
            break(true)
        false

  private def foldAndTrimBracketInner(raw: String): String =
    val len = raw.length
    val sb = new java.lang.StringBuilder(len)
    var i = 0
    while i < len do
      val ch = raw.charAt(i)
      val circled = circledNumeralValue(ch)
      if circled > 0 then
        if sb.length > 0 && sb.charAt(sb.length - 1) != ' ' then
          val _ = sb.append(' ')
        val _ = sb.append(circled)
      else
        val _ = sb.append(foldFullwidthChar(ch))
      i += 1
    trimEdgePunctuation(collapseSpaces(sb.toString))

  private def cleanRawTitleText(raw: String): String =
    if isTitleBlank(raw) then ""
    else
      val withoutBrackets = stripAllBracketPairs(raw)
      val len = withoutBrackets.length
      val sb = new java.lang.StringBuilder(len + 8)
      var i = 0
      while i < len do
        val ch = withoutBrackets.charAt(i)
        val circled = circledNumeralValue(ch)
        if circled > 0 then
          if sb.length > 0 && sb.charAt(sb.length - 1) != ' ' then
            val _ = sb.append(' ')
          val _ = sb.append(circled).append(' ')
        else
          val folded = foldFullwidthChar(ch)
          if folded == '"' || folded == '\\' || isTitleQuoteChar(folded) then
            val _ = sb.append(' ')
          else
            val _ = sb.append(folded)
        i += 1
      val collapsed = collapseSpaces(sb.toString)
      val stripped = stripReleaseMarkers(collapsed)
      trimEdgePunctuation(stripped)

  private def stripReleaseMarkers(input: String): String =
    if input.isEmpty then ""
    else
      var cur = input
      var mIdx = 0
      while mIdx < ReleaseMarkersCjk.length do
        cur = removeCaseInsensitiveToken(cur, ReleaseMarkersCjk(mIdx))
        mIdx += 1
      val words = splitWhitespace(cur)
      if words.isEmpty then ""
      else
        val kept = new ArrayBuffer[String](words.length)
        var wIdx = 0
        while wIdx < words.length do
          val w = words(wIdx)
          val low = trimEdgePunctuation(w).toLowerCase(Locale.ROOT)
          if low.isEmpty then
            if containsSubtitleSeparator(w) then kept += w
          else if !ReleaseMarkersLatin.contains(low) then
            kept += w
          wIdx += 1
        var end = kept.length
        while end >= 2 &&
          kept(end - 2).toLowerCase(Locale.ROOT) == "full" &&
          kept(end - 1).toLowerCase(Locale.ROOT) == "color"
        do end -= 2
        while end >= 1 && ReleaseMarkersLatin.contains(kept(end - 1).toLowerCase(Locale.ROOT)) do
          end -= 1
        if end <= 0 then ""
        else joinWithSpace(kept, end)

  private def containsSubtitleSeparator(s: String): Boolean =
    boundary:
      var i = 0
      while i < s.length do
        if isSubtitleSeparator(s.charAt(i)) then break(true)
        i += 1
      false

  private def joinWithSpace(buf: ArrayBuffer[String], count: Int): String =
    if count <= 0 then ""
    else if count == 1 then buf(0)
    else
      var totalLen = count - 1
      var i = 0
      while i < count do
        totalLen += buf(i).length
        i += 1
      val sb = new java.lang.StringBuilder(totalLen)
      i = 0
      while i < count do
        if i > 0 then
          val _ = sb.append(' ')
        val _ = sb.append(buf(i))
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
          val _ = sb.append(text, start, idx).append(' ')
          start = idx + nLen
          idx = CharScan.indexOfIgnoreCase(text, needleLower, start)
        val _ = sb.append(text, start, text.length)
        collapseSpaces(sb.toString)

  private def collapseSpaces(raw: String): String =
    val len = raw.length
    val sb = new java.lang.StringBuilder(len)
    var prevSpace = true
    var i = 0
    while i < len do
      val c = raw.charAt(i)
      if isTitleWhitespace(c) then
        if !prevSpace then
          val _ = sb.append(' ')
          prevSpace = true
      else
        val _ = sb.append(c)
        prevSpace = false
      i += 1
    if sb.length > 0 && sb.charAt(sb.length - 1) == ' ' then
      sb.setLength(sb.length - 1)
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
            val _ = sb.append(' ')
            prevSpace = true
        else
          val _ = sb.append(CharScan.toAsciiLower(ch))
          prevSpace = false
        i += 1
      if sb.length > 0 && sb.charAt(sb.length - 1) == ' ' then
        sb.setLength(sb.length - 1)
      NormalizedStem(sb.toString)

  private def countCjkAndAlnum(text: String): CharCounts =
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
    (cjk = cjk, alnum = alnum)

  private def splitWhitespace(text: String): IArray[String] =
    val len = text.length
    val out = new ArrayBuffer[String](8)
    @tailrec
    def loop(pos: Int): Unit =
      var i = pos
      while i < len && isTitleWhitespace(text.charAt(i)) do i += 1
      if i < len then
        val start = i
        while i < len && !isTitleWhitespace(text.charAt(i)) do i += 1
        out += text.substring(start, i)
        loop(i)
    loop(0)
    IArray.unsafeFromArray(out.toArray)

  private def tokenizeWithOffsets(text: String): IArray[RawToken] =
    val len = text.length
    val out = new ArrayBuffer[RawToken](12)
    @tailrec
    def loop(pos: Int): Unit =
      var i = pos
      while i < len && isTitleWhitespace(text.charAt(i)) do i += 1
      if i < len then
        val start = i
        while i < len && !isTitleWhitespace(text.charAt(i)) do i += 1
        val tok: RawToken = (text = text.substring(start, i), startOff = start, endOff = i)
        out += tok
        loop(i)
    loop(0)
    IArray.unsafeFromArray(out.toArray)

  private def hasEnoughPrefix(prefixRaw: String): Boolean =
    val clean = trimEdgePunctuation(prefixRaw)
    val counts = countCjkAndAlnum(clean)
    counts.cjk >= 2 || counts.alnum >= 3

  private def extractBaseStemBeforeSubtitle(clean: String): Option[String] =
    val n = clean.length
    boundary:
      var i = 1
      while i < n do
        val ch = clean.charAt(i)
        val isSep =
          if ch == '-' then
            isTitleWhitespace(clean.charAt(i - 1)) || (i + 1 < n && isTitleWhitespace(clean.charAt(i + 1)))
          else
            (ch: @switch) match
              case '–' | '—' | '~' | '～' | ':' | '：' | '|' | '｜' => true
              case _                                           => false
        if isSep then
          val left = trimEdgePunctuation(clean.substring(0, i))
          val right = trimEdgePunctuation(clean.substring(i + 1))
          if left.nonEmpty && right.length >= 2 then
            val counts = countCjkAndAlnum(left)
            if counts.cjk >= 2 || counts.alnum >= 4 then break(Some(left))
        i += 1
      None

  private def isAfterCounterBoundary(clean: String, afterCounter: Int): Boolean =
    if afterCounter >= clean.length then true
    else
      val ch = clean.charAt(afterCounter)
      if isTitleWhitespace(ch) || isSubtitleSeparator(ch) then true
      else
        (ch: @switch) match
          case '「' | '『' | '(' | '[' | '【' | '!' | '！' | '?' | '？' | ',' | '、' | '.' | '。' =>
            true
          case _ =>
            false

  private def readNumberAt(text: String, startIdx: Int, allowKanji: Boolean): Option[NumberRead] =
    val n = text.length
    var idx = startIdx
    while idx < n && isTitleWhitespace(text.charAt(idx)) do idx += 1
    if idx >= n then None
    else if CharScan.isAsciiDigit(text.charAt(idx)) then
      var num = 0
      var digits = 0
      while idx < n && CharScan.isAsciiDigit(text.charAt(idx)) && digits < 4 do
        num = num * 10 + (text.charAt(idx) - '0')
        idx += 1
        digits += 1
      if digits > 0 && idx < n && CharScan.isAsciiDigit(text.charAt(idx)) then None
      else if digits > 0 then Some((value = num, nextIndex = idx))
      else None
    else if allowKanji then
      val k = kanjiDigitValue(text.charAt(idx))
      if k > 0 then
        idx += 1
        if k == 10 && idx < n then
          val nextK = kanjiDigitValue(text.charAt(idx))
          if nextK >= 1 && nextK <= 9 then Some((value = 10 + nextK, nextIndex = idx + 1))
          else Some((value = k, nextIndex = idx))
        else Some((value = k, nextIndex = idx))
      else None
    else None

  /* Custom zero-regex extractor for Japanese narrative words and CJK counters */
  private object CjkNarrativePart:
    def unapply(clean: String): Option[ExtractedPartMatch] =
      val n = clean.length
      boundary:
        var sIdx = 0
        while sIdx < JpSeriesWords.length do
          val spec = JpSeriesWords(sIdx)
          val idx = clean.indexOf(spec.token)
          if idx > 0 then
            val prefix = clean.substring(0, idx)
            val afterIdx = idx + spec.token.length
            val afterOk =
              afterIdx == n ||
                isTitleWhitespace(clean.charAt(afterIdx)) ||
                isSubtitleSeparator(clean.charAt(afterIdx))
            if afterOk && hasEnoughPrefix(prefix) then
              break(
                Some(
                  ExtractedPartMatch(
                    prefixRaw = prefix,
                    rawPart = spec.rawPart,
                    kind = spec.kind,
                    isMiddleKanji = spec.isMiddleKanji
                  )
                )
              )
          sIdx += 1

        if n >= 3 then
          val last = clean.charAt(n - 1)
          val prev = clean.charAt(n - 2)
          if isTitleWhitespace(prev) || isSubtitleSeparator(prev) then
            val singleSpecOpt =
              (last: @switch) match
                case '上' =>
                  Some(ExtractedPartMatch(clean.substring(0, n - 1), PartNum(1), PartResolutionKind.ExplicitNumber))
                case '中' =>
                  Some(
                    ExtractedPartMatch(
                      clean.substring(0, n - 1),
                      PartNum(2),
                      PartResolutionKind.ExplicitNumber,
                      isMiddleKanji = true
                    )
                  )
                case '下' =>
                  Some(ExtractedPartMatch(clean.substring(0, n - 1), PartNum(2), PartResolutionKind.SecondOrThird))
                case _ =>
                  None
            singleSpecOpt match
              case Some(spec) =>
                if hasEnoughPrefix(spec.prefixRaw) then break(Some(spec))
              case None => ()

        var i = 0
        while i < n do
          val c = clean.charAt(i)
          if c == '第' && i > 0 then
            readNumberAt(clean, i + 1, allowKanji = true) match
              case Some(parsed) =>
                if parsed.value >= 1 && parsed.value <= 199 &&
                  parsed.nextIndex < n &&
                  isJpCounterSuffix(clean.charAt(parsed.nextIndex)) &&
                  isAfterCounterBoundary(clean, parsed.nextIndex + 1)
                then
                  val prefix = clean.substring(0, i)
                  if hasEnoughPrefix(prefix) then
                    break(Some(ExtractedPartMatch(prefix, PartNum(parsed.value), PartResolutionKind.ExplicitNumber)))
              case None => ()
          else if (c == 'そ' || c == '其') && i + 2 < n && clean.charAt(i + 1) == 'の' && i > 0 then
            readNumberAt(clean, i + 2, allowKanji = true) match
              case Some(parsed) =>
                if parsed.value >= 1 && parsed.value <= 199 then
                  val endNum = parsed.nextIndex
                  val boundaryOk =
                    endNum == n ||
                      isTitleWhitespace(clean.charAt(endNum)) ||
                      isSubtitleSeparator(clean.charAt(endNum))
                  val prefix = clean.substring(0, i)
                  if boundaryOk && hasEnoughPrefix(prefix) then
                    break(Some(ExtractedPartMatch(prefix, PartNum(parsed.value), PartResolutionKind.ExplicitNumber)))
              case None => ()
          else if CharScan.isAsciiDigit(c) && i > 0 && !CharScan.isAsciiDigit(clean.charAt(i - 1)) then
            readNumberAt(clean, i, allowKanji = false) match
              case Some(parsed) =>
                if parsed.value >= 1 && parsed.value <= 199 &&
                  parsed.nextIndex < n &&
                  isJpCounterSuffix(clean.charAt(parsed.nextIndex)) &&
                  isAfterCounterBoundary(clean, parsed.nextIndex + 1)
                then
                  val prefix = clean.substring(0, i)
                  if hasEnoughPrefix(prefix) then
                    break(Some(ExtractedPartMatch(prefix, PartNum(parsed.value), PartResolutionKind.ExplicitNumber)))
              case None => ()
          i += 1
        None

  /* Custom zero-regex extractor for Latin/digit part numbers, prologues, and attached trailing digits */
  private object LatinPartMarker:
    def unapply(clean: String): Option[(prefix: String, part: PartNum)] =
      val tokens = tokenizeWithOffsets(clean)
      if tokens.isEmpty then None
      else
        boundary:
          val tLen = tokens.length
          var tIdx = 0
          while tIdx < tLen do
            val tok = tokens(tIdx)
            val low = tok.text.toLowerCase(Locale.ROOT)
            val edgeTrimmedLow = trimEdgePunctuation(low)

            if tIdx > 0 && edgeTrimmedLow == "prologue" then
              val prefix = clean.substring(0, tok.startOff)
              if hasEnoughPrefix(prefix) then break(Some((prefix = prefix, part = PartNum.Prologue)))

            parsePrefixedPartToken(low) match
              case Some(num) =>
                val prefix = clean.substring(0, tok.startOff)
                if hasEnoughPrefix(prefix) then break(Some((prefix = prefix, part = PartNum(num))))
              case None => ()

            val strippedLow = trimEndPartPunct(low)
            if LatinPartPrefixSet.contains(strippedLow) && tIdx + 1 < tLen then
              val nextTok = tokens(tIdx + 1).text.toLowerCase(Locale.ROOT)
              parseSimplePartValue(nextTok) match
                case Some(nextNum) =>
                  val prefix = clean.substring(0, tok.startOff)
                  if hasEnoughPrefix(prefix) then break(Some((prefix = prefix, part = PartNum(nextNum))))
                case None => ()

            if low.startsWith("#") && low.length >= 2 && low.length <= 4 then
              parseAsciiIntOpt(low, 1, low.length) match
                case Some(num) if num >= 1 && num <= 199 =>
                  val prefix = clean.substring(0, tok.startOff)
                  if hasEnoughPrefix(prefix) then break(Some((prefix = prefix, part = PartNum(num))))
                case _ => ()

            val slashIdx = low.indexOf('/')
            val rightLen = low.length - slashIdx - 1
            if slashIdx >= 1 && slashIdx <= 3 && rightLen >= 1 && rightLen <= 3 then
              parseAsciiIntOpt(low, 0, slashIdx) match
                case Some(leftNum) if leftNum >= 1 && leftNum <= 99 =>
                  parseAsciiIntOpt(low, slashIdx + 1, low.length) match
                    case Some(rightNum) if rightNum >= leftNum && rightNum <= 99 =>
                      val prefix = clean.substring(0, tok.startOff)
                      if hasEnoughPrefix(prefix) then break(Some((prefix = prefix, part = PartNum(leftNum))))
                    case _ => ()
                case _ => ()

            tIdx += 1

          tIdx = 1
          while tIdx < tLen do
            val tok = tokens(tIdx)
            val nextTok = if tIdx + 1 < tLen then tokens(tIdx + 1).text else null
            val followedBySubSep =
              nextTok != null && (
                (nextTok.nonEmpty && isSubtitleSeparator(nextTok.charAt(0))) ||
                  (tok.text.nonEmpty && isSubtitleSeparator(tok.text.charAt(tok.text.length - 1)))
              )
            val isLast = tIdx == tLen - 1
            if isLast || followedBySubSep then
              val core = trimEdgePunctuation(tok.text)
              parseStandalonePartNumber(core, allowRoman = true) match
                case Some(num) =>
                  val prefix = clean.substring(0, tok.startOff)
                  if hasEnoughPrefix(prefix) then break(Some((prefix = prefix, part = PartNum(num))))
                case None => ()
            tIdx += 1

          val lastTok = tokens(tLen - 1)
          val rawLast = trimEdgePunctuation(lastTok.text)
          if rawLast.length >= 2 then
            var digitStart = rawLast.length
            while digitStart > 0 && CharScan.isAsciiDigit(rawLast.charAt(digitStart - 1)) do
              digitStart -= 1
            val digitLen = rawLast.length - digitStart
            if digitStart > 0 && digitLen >= 1 && digitLen <= 3 then
              val prevCh = rawLast.charAt(digitStart - 1)
              val attachedOk = isCjkOrKana(prevCh) || isSubtitleSeparator(prevCh) || prevCh == '.'
              if attachedOk then
                parseAsciiIntOpt(rawLast, digitStart, rawLast.length) match
                  case Some(num) if num >= 1 && num <= 199 =>
                    val cutPos = math.min(lastTok.startOff + digitStart, clean.length)
                    val prefix = clean.substring(0, cutPos)
                    if hasEnoughPrefix(prefix) then break(Some((prefix = prefix, part = PartNum(num))))
                  case _ => ()
          None

  private def parsePrefixedPartToken(low: String): Option[Int] =
    val lowLen = low.length
    boundary:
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
              parseAsciiIntOpt(low, restStart, endDigits) match
                case Some(num) if num >= 1 && num <= 199 => break(Some(num))
                case _                                   => ()
        i += 1
      None

  private def parseSimplePartValue(rawLow: String): Option[Int] =
    val core = trimEdgePunctuation(rawLow)
    if core.isEmpty then None
    else
      parseAsciiIntOpt(core, 0, core.length) match
        case Some(n) if n >= 1 && n <= 199 => Some(n)
        case Some(_) | None =>
          val r = romanValue(core)
          if r > 0 then Some(r) else None

  private def parseStandalonePartNumber(core: String, allowRoman: Boolean): Option[Int] =
    if core.isEmpty then None
    else
      parseAsciiIntOpt(core, 0, core.length) match
        case Some(asInt) =>
          if asInt >= 1900 && asInt <= 2099 then None
          else if asInt >= 1 && asInt <= 199 then Some(asInt)
          else None
        case None =>
          if !allowRoman then None
          else if !allRomanChars(core) then None
          else
            val low = core.toLowerCase(Locale.ROOT)
            val r = romanValue(low)
            if r <= 0 then None
            else if low == "i" && core != "I" then None
            else Some(r)

  private def allRomanChars(s: String): Boolean =
    boundary:
      var i = 0
      while i < s.length do
        val c = s.charAt(i)
        val ok =
          (c: @switch) match
            case 'I' | 'V' | 'X' | 'i' | 'v' | 'x' => true
            case _                                 => false
        if !ok then break(false)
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
            if i > 0 then
              val _ = sb.append(' ')
            val _ = sb.append(words(i))
            i += 1
          sb.toString
      if joined.length <= maxChars then joined
      else trimTitleWhitespace(joined.substring(0, maxChars))

  private def finalizeParsedSeries(
      rawStem: String,
      part: PartNum,
      partKind: PartResolutionKind,
      isMiddleKanji: Boolean
  ): ParsedSeriesTitle =
    val trimmed = trimEdgePunctuation(rawStem)
    val norm = normalizeKey(trimmed)
    val counts = countCjkAndAlnum(norm.raw)
    val baseSubRawOpt = extractBaseStemBeforeSubtitle(trimmed)
    val baseSubNorm = baseSubRawOpt.map(normalizeKey).getOrElse(NormalizedStem.Empty)
    val queryBase = baseSubRawOpt.getOrElse(trimmed)
    ParsedSeriesTitle(
      seriesStem = norm,
      queryStem = buildSafeQueryStem(queryBase, maxWords = 6, maxChars = 48),
      partNumber = Some(part),
      cjkCount = counts.cjk,
      alnumCount = counts.alnum,
      partKind = partKind,
      isMiddleKanjiMarker = isMiddleKanji,
      baseStemBeforeSubtitle = baseSubNorm
    )

  private def extractSeriesStemAndPartClean(clean: String): ParsedSeriesTitle =
    if clean.isEmpty then EmptyParsedSeriesTitle
    else
      clean match
        case CjkNarrativePart(m) =>
          finalizeParsedSeries(m.prefixRaw, m.rawPart, m.kind, m.isMiddleKanji)
        case LatinPartMarker(stemRaw, part) =>
          finalizeParsedSeries(stemRaw, part, PartResolutionKind.ExplicitNumber, isMiddleKanji = false)
        case _ =>
          val norm = normalizeKey(clean)
          val counts = countCjkAndAlnum(norm.raw)
          val baseSubRawOpt = extractBaseStemBeforeSubtitle(clean)
          val baseSubNorm = baseSubRawOpt.map(normalizeKey).getOrElse(NormalizedStem.Empty)
          val queryBase = baseSubRawOpt.getOrElse(clean)
          ParsedSeriesTitle(
            seriesStem = norm,
            queryStem = buildSafeQueryStem(queryBase, maxWords = 6, maxChars = 48),
            partNumber = None,
            cjkCount = counts.cjk,
            alnumCount = counts.alnum,
            partKind = PartResolutionKind.Unmarked,
            isMiddleKanjiMarker = false,
            baseStemBeforeSubtitle = baseSubNorm
          )

  def extractVersionKey(rawTitle: String): VersionKey =
    val clean = cleanRawTitleText(rawTitle)
    if clean.isEmpty then EmptyVersionKey
    else
      val norm = normalizeKey(clean)
      val counts = countCjkAndAlnum(norm.raw)
      val parsedSeries = extractSeriesStemAndPartClean(clean)
      val query = buildSafeQueryStem(clean, maxWords = 8, maxChars = 64)
      VersionKey(
        queryStem = query,
        normalizedKey = norm,
        cjkCount = counts.cjk,
        alnumCount = counts.alnum,
        partNumber = parsedSeries.partNumber,
        partKind = parsedSeries.partKind,
        isMiddleKanjiMarker = parsedSeries.isMiddleKanjiMarker,
        stemWithoutPart = parsedSeries.seriesStem
      )

  def extractSeriesStemAndPart(rawTitle: String): ParsedSeriesTitle =
    extractSeriesStemAndPartClean(cleanRawTitleText(rawTitle))

  def osaDistance(a: String, b: String, maxDist: Int = 64): Int =
    val effMax = if maxDist < 0 then 0 else maxDist
    val n = math.min(a.length, 96)
    val m = math.min(b.length, 96)
    if math.abs(n - m) > effMax then effMax + 1
    else if n == 0 then m
    else if m == 0 then n
    else
      boundary:
        var prev2 = new Array[Int](m + 1)
        var prev1 = Array.tabulate(m + 1)(identity)
        var curr = new Array[Int](m + 1)
        var i = 1
        while i <= n do
          curr(0) = i
          var rowMin = i
          val ca = a.charAt(i - 1)
          var j = 1
          while j <= m do
            val cb = b.charAt(j - 1)
            val cost = if ca == cb then 0 else 1
            var best = math.min(math.min(prev1(j) + 1, curr(j - 1) + 1), prev1(j - 1) + cost)
            if i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb then
              best = math.min(best, prev2(j - 2) + 1)
            curr(j) = best
            if best < rowMin then rowMin = best
            j += 1
          if rowMin > effMax then break(effMax + 1)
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
      val maxLen = math.max(math.min(a.length, 96), math.min(b.length, 96))
      if maxLen <= 0 then 0.0
      else
        val dist = osaDistance(a, b, maxLen)
        SoaGuards.clampDouble(1.0 - dist.toDouble / maxLen.toDouble, 0.0, 1.0)

  def extractLatinTitleCandidates(
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = ""
  ): IArray[String] =
    val sources = IArray(nonNull(titleEnglish), nonNull(titlePretty), nonNull(fallbackTitle))
    val out = new ArrayBuffer[String](4)
    val seenKeys = new mutable.HashSet[String]()
    boundary:
      var srcIdx = 0
      while srcIdx < sources.length do
        val raw = sources(srcIdx)
        if !isTitleBlank(raw) then
          cleanRawTitleText(raw) match
            case PipeSplit(segments) =>
              var segIdx = 0
              while segIdx < segments.length do
                val seg = trimEdgePunctuation(stripReleaseMarkers(segments(segIdx)))
                if seg.nonEmpty then
                  val key = normalizeKey(seg)
                  if key.nonEmpty && seenKeys.add(key.raw) then
                    out += seg
                    if out.length >= 4 then break(IArray.unsafeFromArray(out.toArray))
                segIdx += 1
            case _ => ()
        srcIdx += 1
      IArray.unsafeFromArray(out.toArray)

  def extractPreferredRomajiQueryStem(
      titleEnglish: String,
      titlePretty: String
  ): String =
    val candidates = extractLatinTitleCandidates(
      titlePretty = titlePretty,
      titleEnglish = titleEnglish
    )
    boundary:
      var i = 0
      while i < candidates.length do
        val cand = candidates(i)
        val counts = countCjkAndAlnum(cand)
        if counts.alnum >= 4 then
          val series = extractSeriesStemAndPart(cand)
          if series.alnumCount >= 4 && !isTitleBlank(series.queryStem) then
            break(series.queryStem)
          val version = extractVersionKey(cand)
          if !isTitleBlank(version.queryStem) then
            break(version.queryStem)
        i += 1
      ""

  def extractBestParsedPart(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = ""
  ): Option[ParsedSeriesTitle] =
    boundary:
      var secondOrThirdFallback: Option[ParsedSeriesTitle] = None
      if !isTitleBlank(titleJapanese) then
        val jpParsed = extractSeriesStemAndPart(titleJapanese)
        jpParsed.partKind match
          case PartResolutionKind.ExplicitNumber if jpParsed.partNumber.isDefined =>
            break(Some(jpParsed))
          case PartResolutionKind.SecondOrThird =>
            secondOrThirdFallback = Some(jpParsed)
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
            break(Some(parsed))
          case PartResolutionKind.SecondOrThird if secondOrThirdFallback.isEmpty =>
            secondOrThirdFallback = Some(parsed)
          case PartResolutionKind.ExplicitNumber | PartResolutionKind.SecondOrThird | PartResolutionKind.Unmarked =>
            ()
        i += 1
      secondOrThirdFallback

  def extractBestPartNumber(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = "",
      clusterHasThreePartSignal: Boolean = false
  ): Option[PartNum] =
    extractBestParsedPart(titleJapanese, titlePretty, titleEnglish, fallbackTitle)
      .flatMap(_.resolvePartNumber(clusterHasThreePartSignal))

  def clusterHasThreePartSignal(parsedTitles: IArray[ParsedSeriesTitle]): Boolean =
    boundary:
      var i = 0
      while i < parsedTitles.length do
        val p = parsedTitles(i)
        if p.isMiddleKanjiMarker then break(true)
        p.partKind match
          case PartResolutionKind.ExplicitNumber =>
            if p.partNumber.exists(n => n.raw >= 3 && n.raw <= 90) then break(true)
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
    (aOpt, cOpt) match
      case (Some(a), Some(c)) =>
        UnitScore.clamped(scoreStemPairRaw(a, c, sameCreator, sameParody))
      case (Some(_), None) | (None, Some(_)) | (None, None) =>
        UnitScore.Zero

  private def scoreStemPairRaw(
      a: ParsedSeriesTitle,
      c: ParsedSeriesTitle,
      sameCreator: Boolean,
      sameParody: Boolean
  ): Double =
    val sa = a.seriesStem.raw
    val sc = c.seriesStem.raw
    val minCjk = math.min(a.cjkCount, c.cjkCount)
    val minAlnum = math.min(a.alnumCount, c.alnumCount)
    if minCjk < 2 && minAlnum < 4 then 0.0
    else
      boundary:
        val allowWithoutCreator = sameParody && (minCjk >= 4 || minAlnum >= 8)
        if !sameCreator && !allowWithoutCreator then
          if sa == sc && (minCjk >= 6 || minAlnum >= 12) &&
            a.partNumber.isDefined && c.partNumber.isDefined && a.partNumber != c.partNumber
          then break(0.78)
          else break(0.0)

        if sa == sc then
          if sameCreator then break(0.92)
          else if a.partNumber.isDefined || c.partNumber.isDefined then break(0.80)
          else break(0.0)

        val baseA = if a.baseStemBeforeSubtitle.nonEmpty then a.baseStemBeforeSubtitle.raw else sa
        val baseC = if c.baseStemBeforeSubtitle.nonEmpty then c.baseStemBeforeSubtitle.raw else sc
        if baseA.nonEmpty && baseA == baseC then
          val bCounts = countCjkAndAlnum(baseA)
          if sameCreator then
            if bCounts.cjk >= 2 || bCounts.alnum >= 4 then break(0.88)
          else if sameParody && (bCounts.cjk >= 5 || bCounts.alnum >= 10) then
            break(0.76)

        val minLen = math.min(sa.length, sc.length)
        val maxLen = math.max(sa.length, sc.length)
        val prefixAllowedCreator = sameCreator || (sameParody && (minCjk >= 5 || minAlnum >= 10))
        val prefixEnough =
          (sameCreator && (minCjk >= 3 || minAlnum >= 7)) || minCjk >= 5 || minAlnum >= 10
        val maxPrefixDelta = if sameCreator then 28 else 14
        if prefixAllowedCreator &&
          prefixEnough &&
          (maxLen - minLen) <= maxPrefixDelta &&
          (sa.startsWith(sc) || sc.startsWith(sa))
        then
          val longer = if sa.length >= sc.length then sa else sc
          val boundaryOk = minCjk >= 3 || (minLen < longer.length && longer.charAt(minLen) == ' ')
          val ratioOk =
            (a.partNumber.isDefined || c.partNumber.isDefined) ||
              (maxLen > 0 && minLen.toDouble / maxLen.toDouble >= 0.65)
          if boundaryOk && ratioOk then
            break(if sameCreator then 0.84 else 0.72)

        if math.abs(sa.length - sc.length) <= 2 && (minCjk >= 4 || minLen >= 6) then
          val allowedDist = if minLen >= 10 then 2 else 1
          val dist = osaDistance(sa, sc, allowedDist)
          if dist <= allowedDist then
            break(if sameCreator then 0.82 - dist * 0.06 else 0.70 - dist * 0.06)

        0.0

  def extractPreferredSeriesQueryStems(
      titleJapanese: String,
      titlePretty: String,
      titleEnglish: String,
      fallbackTitle: String = ""
  ): PreferredSeriesStems =
    val jp =
      if !isTitleBlank(titleJapanese) then
        val parsed = extractSeriesStemAndPart(titleJapanese)
        if parsed.cjkCount >= 2 || parsed.alnumCount >= 4 then Some(parsed) else None
      else None
    val latinCandidates = extractLatinTitleCandidates(
      titlePretty = titlePretty,
      titleEnglish = titleEnglish,
      fallbackTitle = fallbackTitle
    )
    val en =
      boundary:
        var i = 0
        while i < latinCandidates.length do
          val parsed = extractSeriesStemAndPart(latinCandidates(i))
          if parsed.cjkCount >= 2 || parsed.alnumCount >= 4 then break(Some(parsed))
          i += 1
        None
    (jp = jp, en = en)

  private def buildCombinedLower(t1: String, t2: String, t3: String): String =
    val s1 = nonNull(t1)
    val s2 = nonNull(t2)
    val s3 = nonNull(t3)
    val sb = new java.lang.StringBuilder(s1.length + s2.length + s3.length + 2)
    val _ = sb.append(s1).append(' ').append(s2).append(' ').append(s3)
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
    boundary:
      var i = tagStart
      while i < tagEnd do
        if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeTag && trimLowerRoot(tagNames(i)) == "full color" then
          break(true)
        i += 1
      val combined = buildCombinedLower(titleJapanese, titleEnglish, fallbackTitle)
      combined.contains("full color") ||
        combined.contains("colorized") ||
        combined.contains("フルカラー") ||
        combined.contains("カラー版")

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
    boundary:
      var i = tagStart
      while i < tagEnd do
        if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeTag then
          val low = trimLowerRoot(tagNames(i))
          if low == "uncensored" || low == "decensored" then break(true)
        i += 1
      val combined = buildCombinedLower(titleJapanese, titleEnglish, fallbackTitle)
      combined.contains("無修正") ||
        combined.contains("无修正") ||
        combined.contains("uncensored") ||
        combined.contains("decensored")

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
    if extractBestPartNumber(titleJapanese, titlePretty, titleEnglish).isDefined then true
    else
      boundary:
        var i = tagStart
        while i < tagEnd do
          if tagTypeIds(i).toInt == DiscoveryTagConstants.TagTypeTag then
            val low = trimLowerRoot(tagNames(i))
            if low == "multi-work series" || low == "story arc" then break(true)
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
    val oneSidedPartConflict =
      (anchorPart.exists(p => p.raw >= 2 || p.isPrologue) && candPart.isEmpty) ||
        (candPart.exists(p => p.raw >= 2 || p.isPrologue) && anchorPart.isEmpty)
    if partConflict || oneSidedPartConflict then false
    else
      val pagesCompatible =
        if anchorPages.raw <= 0 || candPages.raw <= 0 then true
        else
          val delta = anchorPages.absDiff(candPages)
          val refPages = anchorPages.maxWith(candPages).raw
          delta <= math.max(8, (refPages * 20) / 100)

      val aJpVer = extractVersionKey(anchorJp)
      val cJpVer = extractVersionKey(candJp)
      val jpExact =
        aJpVer.normalizedKey.nonEmpty &&
          aJpVer.normalizedKey == cJpVer.normalizedKey &&
          (math.min(aJpVer.cjkCount, cJpVer.cjkCount) >= 2 ||
            math.min(aJpVer.alnumCount, cJpVer.alnumCount) >= 4)
      if jpExact && pagesCompatible then true
      else if !sameCreator then false
      else
        val aLatin = extractLatinTitleCandidates(titlePretty = anchorPretty, titleEnglish = anchorEng)
        val cLatin = extractLatinTitleCandidates(titlePretty = candPretty, titleEnglish = candEng)
        val latinExact =
          boundary:
            var ai = 0
            while ai < aLatin.length do
              val aVer = extractVersionKey(aLatin(ai))
              if aVer.normalizedKey.nonEmpty && (aVer.alnumCount >= 4 || aVer.cjkCount >= 2) then
                var ci = 0
                while ci < cLatin.length do
                  val cVer = extractVersionKey(cLatin(ci))
                  if cVer.normalizedKey.nonEmpty && (cVer.alnumCount >= 4 || cVer.cjkCount >= 2) then
                    val fullExact = aVer.normalizedKey == cVer.normalizedKey
                    val stemExact =
                      aVer.stemWithoutPart.nonEmpty &&
                        aVer.stemWithoutPart == cVer.stemWithoutPart &&
                        anchorPart == candPart &&
                        (math.min(aVer.alnumCount, cVer.alnumCount) >= 5 ||
                          math.min(aVer.cjkCount, cVer.cjkCount) >= 2)
                    if fullExact || stemExact then break(true)
                  ci += 1
              ai += 1
            false
        latinExact && pagesCompatible

  def checkCreatorAndParodyOverlap(
      tagTypeIdsA: IArray[Byte],
      tagNamesA: IArray[String],
      startA: Int,
      endA: Int,
      tagTypeIdsB: IArray[Byte],
      tagNamesB: IArray[String],
      startB: Int,
      endB: Int
  ): CreatorParodyOverlap =
    if startA >= endA || startB >= endB then (sameCreator = false, sameParody = false)
    else
      val aCreators = new mutable.HashSet[String]()
      val aParodies = new mutable.HashSet[String]()
      var i = startA
      while i < endA do
        val low = trimLowerRoot(tagNamesA(i))
        if low.nonEmpty then
          (tagTypeIdsA(i).toInt: @switch) match
            case DiscoveryTagConstants.TagTypeArtist | DiscoveryTagConstants.TagTypeGroup =>
              val _ = aCreators.add(low)
            case DiscoveryTagConstants.TagTypeParody =>
              if low != "original" then
                val _ = aParodies.add(low)
            case _ => ()
        i += 1
      if aCreators.isEmpty && aParodies.isEmpty then (sameCreator = false, sameParody = false)
      else
        var sameCreator = false
        var sameParody = false
        var j = startB
        while j < endB && !(sameCreator && sameParody) do
          val low = trimLowerRoot(tagNamesB(j))
          if low.nonEmpty then
            (tagTypeIdsB(j).toInt: @switch) match
              case DiscoveryTagConstants.TagTypeArtist | DiscoveryTagConstants.TagTypeGroup =>
                if aCreators.contains(low) then sameCreator = true
              case DiscoveryTagConstants.TagTypeParody =>
                if aParodies.contains(low) then sameParody = true
              case _ => ()
          j += 1
        (sameCreator = sameCreator, sameParody = sameParody)

  def checkCreatorAndParodyOverlapAt(
      batch: GalleryBatch,
      idxA: Int,
      idxB: Int
  ): CreatorParodyOverlap =
    checkCreatorAndParodyOverlap(
      tagTypeIdsA = batch.tagTypeIds,
      tagNamesA = batch.tagNames,
      startA = batch.tagStart(idxA),
      endA = batch.tagEnd(idxA),
      tagTypeIdsB = batch.tagTypeIds,
      tagNamesB = batch.tagNames,
      startB = batch.tagStart(idxB),
      endB = batch.tagEnd(idxB)
    )

  def isSameEditionTranslationAt(
      batch: GalleryBatch,
      anchorIdx: Int,
      candIdx: Int
  ): Boolean =
    val overlap = checkCreatorAndParodyOverlapAt(batch, anchorIdx, candIdx)
    val anchorPart = extractBestPartNumber(
      titleJapanese = batch.titleJp(anchorIdx),
      titlePretty = batch.titlePretty(anchorIdx),
      titleEnglish = batch.titleEn(anchorIdx)
    )
    val candPart = extractBestPartNumber(
      titleJapanese = batch.titleJp(candIdx),
      titlePretty = batch.titlePretty(candIdx),
      titleEnglish = batch.titleEn(candIdx),
      fallbackTitle = batch.fallbackTitle(candIdx)
    )
    val candPrettyRaw = batch.titlePretty(candIdx)
    val effectiveCandPretty =
      if isTitleBlank(candPrettyRaw) then batch.fallbackTitle(candIdx) else candPrettyRaw
    isSameEditionTranslation(
      anchorJp = batch.titleJp(anchorIdx),
      anchorPretty = batch.titlePretty(anchorIdx),
      anchorEng = batch.titleEn(anchorIdx),
      anchorPages = batch.pageCountAt(anchorIdx),
      anchorPart = anchorPart,
      candJp = batch.titleJp(candIdx),
      candPretty = effectiveCandPretty,
      candEng = batch.titleEn(candIdx),
      candPages = batch.pageCountAt(candIdx),
      candPart = candPart,
      sameCreator = overlap.sameCreator
    )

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
    val aJp = if !isTitleBlank(anchorTitleJp) then Some(extractSeriesStemAndPart(anchorTitleJp)) else None
    val aLatinRaw = extractLatinTitleCandidates(titlePretty = anchorTitlePretty, titleEnglish = anchorTitleEng)
    val aLatin = IArray.tabulate(aLatinRaw.length)(i => extractSeriesStemAndPart(aLatinRaw(i)))

    val cJp = if !isTitleBlank(candTitleJp) then Some(extractSeriesStemAndPart(candTitleJp)) else None
    val cLatinRaw = extractLatinTitleCandidates(
      titlePretty = candTitlePretty,
      titleEnglish = candTitleEng,
      fallbackTitle = candFallbackTitle
    )
    val cLatin = IArray.tabulate(cLatinRaw.length)(i => extractSeriesStemAndPart(cLatinRaw(i)))

    val aBestPart = extractBestParsedPart(anchorTitleJp, anchorTitlePretty, anchorTitleEng)
    val cBestPart = extractBestParsedPart(candTitleJp, candTitlePretty, candTitleEng, candFallbackTitle)
    val anchorPart = aBestPart.flatMap(_.partNumber)
    val candPart = cBestPart.flatMap(_.partNumber)
    val anchorPartKind = aBestPart.map(_.partKind).getOrElse(PartResolutionKind.Unmarked)
    val candPartKind = cBestPart.map(_.partKind).getOrElse(PartResolutionKind.Unmarked)

    val noMatch = SeriesMatchResult(
      isSeries = false,
      anchorPart = anchorPart,
      candidatePart = candPart,
      confidence = UnitScore.Zero,
      anchorPartKind = anchorPartKind,
      candidatePartKind = candPartKind
    )

    val effectiveCandEng = if isTitleBlank(candTitleEng) then candFallbackTitle else candTitleEng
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
    then noMatch
    else
      val jpStemScore = scoreSeriesStemPair(aJp, cJp, sameCreator, sameParody).raw
      var enStemScore = 0.0
      var ai = 0
      while ai < aLatin.length do
        var ci = 0
        while ci < cLatin.length do
          val sc = scoreStemPairRaw(aLatin(ai), cLatin(ci), sameCreator, sameParody)
          if sc > enStemScore then enStemScore = sc
          ci += 1
        ai += 1
      val bestStemScore = math.max(jpStemScore, enStemScore)
      if bestStemScore <= 0.0 then noMatch
      else
        val differentParts =
          (anchorPart.isDefined && candPart.isDefined && anchorPart != candPart) ||
            (anchorPart.isEmpty && candPart.isDefined) ||
            (anchorPart.isDefined && candPart.isEmpty)
        val refPages = anchorPages.maxWith(candPages).raw
        val distinctPageCount =
          anchorPages.raw > 0 && candPages.raw > 0 &&
            anchorPages.absDiff(candPages) > math.max(3, (refPages * 8) / 100)
        if !differentParts && !distinctPageCount then noMatch
        else
          val bonus = if differentParts then 0.15 else 0.0
          SeriesMatchResult(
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
    val overlap = checkCreatorAndParodyOverlapAt(batch, anchorIdx, candIdx)
    matchSeriesSibling(
      anchorTitleJp = batch.titleJp(anchorIdx),
      anchorTitlePretty = batch.titlePretty(anchorIdx),
      anchorTitleEng = batch.titleEn(anchorIdx),
      anchorPages = batch.pageCountAt(anchorIdx),
      sameCreator = overlap.sameCreator,
      sameParody = overlap.sameParody,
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
    val overlap = checkCreatorAndParodyOverlap(
      tagTypeIdsA = anchorTagTypeIds,
      tagNamesA = anchorTagNames,
      startA = 0,
      endA = math.min(anchorTagTypeIds.length, anchorTagNames.length),
      tagTypeIdsB = candidateTagTypeIds,
      tagNamesB = candidateTagNames,
      startB = 0,
      endB = math.min(candidateTagTypeIds.length, candidateTagNames.length)
    )
    matchSeriesSibling(
      anchorTitleJp = "",
      anchorTitlePretty = anchorTitle,
      anchorTitleEng = "",
      anchorPages = PageCount(0),
      sameCreator = overlap.sameCreator,
      sameParody = overlap.sameParody,
      candTitleJp = "",
      candTitlePretty = candidateTitle,
      candTitleEng = "",
      candFallbackTitle = candidateTitle,
      candPages = PageCount(0)
    )
