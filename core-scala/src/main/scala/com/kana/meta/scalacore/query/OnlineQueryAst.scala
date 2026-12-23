package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.{CharScan, DomainTypes, MutExt, SoaGuards}
import DomainTypes.PackedState
import MutExt.*
import SoaGuards.EmptyStrings
import java.util.{ArrayList, HashSet, LinkedHashSet, Locale}
import scala.annotation.{switch, tailrec}

/*
 * Closed JVM enum matching com.kana.meta.core.model.Language ordinals,
 * enum names (for ApiCachePolicy keys), and display names (for LibraryShelfPolicy).
 */
enum QueryLanguage(
    val enumName: String,
    val displayName: String
) extends java.lang.Enum[QueryLanguage]:
  case English extends QueryLanguage("ENGLISH", "English")
  case Chinese extends QueryLanguage("CHINESE", "Chinese")
  case Japanese extends QueryLanguage("JAPANESE", "Japanese")
  case All extends QueryLanguage("ALL", "All Languages")
  case Unknown extends QueryLanguage("UNKNOWN", "Unknown")
  inline def ordinalCode: Int = this.ordinal

object QueryLanguage:
  inline given CanEqual[QueryLanguage, QueryLanguage] = CanEqual.derived
  def fromOrdinalSafe(ord: Int): QueryLanguage =
    (ord: @switch) match
      case 0 => English
      case 1 => Chinese
      case 2 => Japanese
      case 3 => All
      case _ => Unknown

final class SuggestionSpan(
    val term: String,
    val start: Int,
    val end: Int
)

final class ActiveSearchToken(
    val span: SuggestionSpan,
    val term: String,
    val explicitType: Option[TagNamespace],
    val excluded: Boolean,
    val trailingFallbackSpan: Option[SuggestionSpan]
)

final class RemovableClause(
    val rawClause: String,
    val displayLabel: String,
    val remainingQuery: String
)

final class ParsedQuerySegment(
    val text: String,
    val start: Int,
    val end: Int,
    val isStructured: Boolean,
    val excluded: Boolean,
    val tagType: Option[TagNamespace],
    val isRange: Boolean,
    val value: String,
    val isClosedQuoted: Boolean
)

final class ManageTagsQualifierResult(
    val tagTypeId: Int,
    val value: String
)

final class SingleTagClauseResult(
    val tagType: TagNamespace,
    val value: String
)

/*
 * Pure zero-regex, zero-Predef, zero-scala.collection query compiler,
 * tokenizer, and high-confidence fuzzy match selector matching
 * OnlineQueryCompiler.kt with 100% parity.
 */
object OnlineQueryAst:

  final val MinCombinedEntityScore: Int = 600_000
  final val MinSingleTokenCombinedScore: Int = 615_000

  final val LanguageJapaneseTagId: Int = 6346
  final val LanguageEnglishTagId: Int = 12227
  final val LanguageChineseTagId: Int = 29963

  /* Exact constants from HybridFuzzyCore.kt */
  final val TierExact: Int = 950_000
  final val TierTokenSetMax: Int = 715_000
  final val TierOsaTypoMax: Int = 655_000

  private val EmptyRawTokens: Array[RawToken] = new Array[RawToken](0)
  private val EmptySuggestionSpans: Array[SuggestionSpan] = new Array[SuggestionSpan](0)
  private val EmptyRemovableClauses: Array[RemovableClause] = new Array[RemovableClause](0)

  private val ExplicitLanguageNames: HashSet[String] =
    SoaGuards.setFromPipe("english|japanese|chinese|translated")

  private val WordSepLut: Array[Byte] =
    val arr = new Array[Byte](128)
    val seps = "\t\n\r (),-./:[]_|"
    var i = 0
    while i < seps.length do
      arr(seps.charAt(i).toInt) = 1.toByte
      i += 1
    arr

  private final class RawToken(val text: String, val start: Int, val end: Int)

  private final class StructuredSegment(
      val excluded: Boolean,
      val tagType: Option[TagNamespace],
      val isRange: Boolean,
      val value: String,
      val isClosedQuoted: Boolean
  )

  def tagNamespaceFromId(id: Int): TagNamespace =
    (id: @switch) match
      case 1 => TagNamespace.Parody
      case 2 => TagNamespace.Character
      case 3 => TagNamespace.Tag
      case 4 => TagNamespace.Artist
      case 5 => TagNamespace.Group
      case 6 => TagNamespace.Language
      case 7 => TagNamespace.Category
      case _ => TagNamespace.Unknown

  def namespaceSingleName(ns: TagNamespace): String =
    ns match
      case TagNamespace.Unknown   => ""
      case TagNamespace.Parody    => "parody"
      case TagNamespace.Character => "character"
      case TagNamespace.Tag       => "tag"
      case TagNamespace.Artist    => "artist"
      case TagNamespace.Group     => "group"
      case TagNamespace.Language  => "language"
      case TagNamespace.Category  => "category"

  def typeBadgeLabel(ns: TagNamespace): String =
    ns match
      case TagNamespace.Artist    => "Artist"
      case TagNamespace.Group     => "Group"
      case TagNamespace.Parody    => "Parody"
      case TagNamespace.Character => "Character"
      case TagNamespace.Category  => "Category"
      case TagNamespace.Language  => "Language"
      case TagNamespace.Tag       => "Tag"
      case TagNamespace.Unknown   => "Tag"

  private inline def isKnownTagOnlyCategory(lowerName: String): Boolean =
    lowerName == "artistcg" || lowerName == "western"

  private inline def isRangePrefix(lowerPrefix: String): Boolean =
    lowerPrefix == "pages" || lowerPrefix == "uploaded"

  private inline def removeSurroundingQuote(s: String): String =
    val len = s.length
    if len >= 2 && s.charAt(0) == '"' && s.charAt(len - 1) == '"' then
      s.substring(1, len - 1)
    else s

  private inline def removeSingleLeadingDash(s: String): String =
    if !s.isEmpty && s.charAt(0) == '-' then s.substring(1) else s

  /* Exact zero-regex equivalent of Regex("^#?\\d+$") */
  def isPureNumeric(s: String): Boolean =
    if s == null || s.isEmpty then false
    else
      val start = if s.charAt(0) == '#' then 1 else 0
      CharScan.isAllAsciiDigits(s, start, s.length)

  /* Exact zero-regex equivalent of Regex("^[a-z0-9]+$") */
  private def isSimpleSingleWord(s: String): Boolean =
    if s == null || s.isEmpty then false
    else CharScan.skipWhileMask(s, 0, s.length, CharScan.MaskLower | CharScan.MaskDigit) == s.length

  def resolveQualifierType(prefix: String): Option[TagNamespace] =
    if prefix == null then return None
    CharScan.trimLowerRoot(prefix) match
      case "a" | "artist"              => Some(TagNamespace.Artist)
      case "g" | "group" | "circle"    => Some(TagNamespace.Group)
      case "p" | "parody"              => Some(TagNamespace.Parody)
      case "ch" | "c" | "character"    => Some(TagNamespace.Character)
      case "cat" | "category" | "type" => Some(TagNamespace.Category)
      case "l" | "lang" | "language"   => Some(TagNamespace.Language)
      case "t" | "tag"                 => Some(TagNamespace.Tag)
      case _                           => None

  def formatCompactCount(count: Int): String =
    if count <= 0 then ""
    else if count >= 1_000_000 then
      val raw = String.format(Locale.US, "%.1fM", java.lang.Double.valueOf(count / 1_000_000.0))
      if raw.endsWith(".0M") then raw.substring(0, raw.length - 3) + "M" else raw
    else if count >= 10_000 then s"${count / 1_000}k"
    else if count >= 1_000 then
      val tenths = count / 100
      if tenths % 10 == 0 then s"${tenths / 10}k" else s"${tenths / 10}.${tenths % 10}k"
    else Integer.toString(count)

  def formatTagForApiV2(
      tagType: TagNamespace,
      tagName: String,
      tagCount: Int,
      excluded: Boolean
  ): String =
    val cleanName = CharScan.trim(tagName)
    val lowerName = cleanName.toLowerCase(Locale.ROOT)
    val effectiveType =
      if tagType == TagNamespace.Category && tagCount <= 0 && isKnownTagOnlyCategory(lowerName) then
        TagNamespace.Tag
      else tagType
    val single = namespaceSingleName(effectiveType)
    val needsQuotes = effectiveType match
      case TagNamespace.Category | TagNamespace.Language => !isSimpleSingleWord(lowerName)
      case TagNamespace.Unknown | TagNamespace.Parody | TagNamespace.Character |
          TagNamespace.Tag | TagNamespace.Artist | TagNamespace.Group =>
        true
    val sb = new java.lang.StringBuilder(single.length + cleanName.length + 4)
    if excluded then sb.putChar('-')
    if !single.isEmpty then
      sb.put(single)
      sb.putChar(':')
    if needsQuotes then
      sb.putChar('"')
      sb.put(cleanName)
      sb.putChar('"')
    else sb.put(cleanName)
    sb.toString

  def resolveKnownLanguageTagId(rawName: String): Int =
    if rawName == null then return 0
    CharScan.trimLowerRoot(rawName) match
      case "english"  => LanguageEnglishTagId
      case "japanese" => LanguageJapaneseTagId
      case "chinese"  => LanguageChineseTagId
      case _          => 0

  def parseManageTagsQualifier(rawQuery: String): ManageTagsQualifierResult =
    val trimmed = CharScan.trim(rawQuery)
    if trimmed.isEmpty then return new ManageTagsQualifierResult(-1, "")
    val colonIdx = trimmed.indexOf(':')
    if colonIdx <= 0 || hasWhitespaceBefore(trimmed, colonIdx) then
      return new ManageTagsQualifierResult(-1, trimmed)
    resolveQualifierType(trimmed.substring(0, colonIdx)) match
      case None => new ManageTagsQualifierResult(-1, trimmed)
      case Some(ns) =>
        val afterColon = CharScan.trim(trimmed.substring(colonIdx + 1))
        val value = CharScan.trim(removeSurroundingQuote(afterColon))
        new ManageTagsQualifierResult(ns.id, value)

  private def hasWhitespaceBefore(s: String, limit: Int): Boolean =
    var i = 0
    while i < limit do
      if CharScan.isWhitespace(s.charAt(i)) then return true
      i += 1
    false

  private def tokenizeSpans(raw: String, start: Int, end: Int): Array[RawToken] =
    val out = new ArrayList[RawToken](8)

    @tailrec
    def scanTokenEnd(pos: Int, inQuotes: Boolean): Int =
      if pos >= end then end
      else
        val c = raw.charAt(pos)
        if c == '"' then scanTokenEnd(pos + 1, !inQuotes)
        else if !inQuotes && CharScan.isWhitespace(c) then pos
        else scanTokenEnd(pos + 1, inQuotes)

    var pos = start
    while pos < end do
      val tokStart = CharScan.skipWhitespace(raw, pos, end)
      if tokStart >= end then pos = end
      else
        val tokEnd = scanTokenEnd(tokStart, inQuotes = false)
        out.addUnit(new RawToken(raw.substring(tokStart, tokEnd), tokStart, tokEnd))
        pos = tokEnd

    if out.isEmpty then EmptyRawTokens else out.toArray(new Array[RawToken](out.size()))

  private def parseStructuredSegment(token: String): Option[StructuredSegment] =
    if token.isEmpty then return None
    val excluded = token.charAt(0) == '-' && token.length > 1
    val idx = if excluded then 1 else 0
    val colonIdx = token.indexOf(':', idx)
    if colonIdx <= idx then return None

    val prefix = token.substring(idx, colonIdx).toLowerCase(Locale.ROOT)
    if isRangePrefix(prefix) then
      return Some(new StructuredSegment(excluded, None, isRange = true, token.substring(colonIdx + 1), false))

    resolveQualifierType(prefix) match
      case None => None
      case Some(ns) =>
        val rawVal = token.substring(colonIdx + 1)
        val closedQuoted =
          rawVal.length >= 2 && rawVal.charAt(0) == '"' && rawVal.charAt(rawVal.length - 1) == '"'
        val unquoted =
          if !rawVal.isEmpty && rawVal.charAt(0) == '"' then
            if closedQuoted then rawVal.substring(1, rawVal.length - 1) else rawVal.substring(1)
          else rawVal
        Some(new StructuredSegment(excluded, Some(ns), isRange = false, unquoted, closedQuoted))

  def tokenizeRawSpans(raw: String, start: Int, end: Int): Array[SuggestionSpan] =
    if raw == null then return EmptySuggestionSpans
    val s = java.lang.Math.max(0, start)
    val e = java.lang.Math.min(raw.length, end)
    if s >= e then return EmptySuggestionSpans
    val tokens = tokenizeSpans(raw, s, e)
    if tokens.length == 0 then return EmptySuggestionSpans
    val out = new Array[SuggestionSpan](tokens.length)
    var i = 0
    while i < tokens.length do
      val t = tokens(i)
      out(i) = new SuggestionSpan(t.text, t.start, t.end)
      i += 1
    out

  def parseSingleStructuredSegment(token: String): Option[ParsedQuerySegment] =
    if token == null || token.isEmpty then return None
    parseStructuredSegment(token) match
      case None => None
      case Some(seg) =>
        Some(
          new ParsedQuerySegment(
            text = token,
            start = 0,
            end = token.length,
            isStructured = true,
            excluded = seg.excluded,
            tagType = seg.tagType,
            isRange = seg.isRange,
            value = seg.value,
            isClosedQuoted = seg.isClosedQuoted
          )
        )

  private def buildDirectQualifiedActiveToken(
      last: RawToken,
      seg: StructuredSegment
  ): Option[ActiveSearchToken] =
    if seg.isRange || seg.isClosedQuoted then return None
    val term = CharScan.trim(seg.value)
    if term.length < 2 || isPureNumeric(term) then return None
    Some(
      new ActiveSearchToken(
        span = new SuggestionSpan(last.text, last.start, last.end),
        term = term,
        explicitType = seg.tagType,
        excluded = seg.excluded,
        trailingFallbackSpan = None
      )
    )

  private def findMultiTokenQualifiedActive(
      rawQuery: String,
      end: Int,
      tokens: Array[RawToken]
  ): Option[ActiveSearchToken] =
    if tokens.length < 2 then return None
    var i = tokens.length - 1
    while i >= 0 do
      parseStructuredSegment(tokens(i).text) match
        case Some(head) =>
          if head.isRange || head.isClosedQuoted || tokens(i).text.indexOf('"') >= 0 then return None
          head.tagType match
            case None => return None
            case Some(ns) =>
              val spanStart = tokens(i).start
              val rawCombined = rawQuery.substring(spanStart, end)
              val colonPos = rawCombined.indexOf(':')
              val combinedValue = CharScan.trim(rawCombined.substring(colonPos + 1))
              if combinedValue.length < 2 || isPureNumeric(combinedValue) then return None
              return Some(
                new ActiveSearchToken(
                  span = new SuggestionSpan(rawCombined, spanStart, end),
                  term = combinedValue,
                  explicitType = Some(ns),
                  excluded = head.excluded,
                  trailingFallbackSpan = None
                )
              )
        case None =>
          i -= 1
    None

  private def buildNegatedBareActiveToken(last: RawToken): Option[ActiveSearchToken] =
    if !last.text.startsWith("-") || last.text.length < 3 then return None
    val bare = CharScan.trim(last.text.substring(1))
    if bare.indexOf(':') >= 0 || bare.indexOf('"') >= 0 || isPureNumeric(bare) then return None
    Some(
      new ActiveSearchToken(
        span = new SuggestionSpan(last.text, last.start, last.end),
        term = bare,
        explicitType = None,
        excluded = true,
        trailingFallbackSpan = None
      )
    )

  private def buildFreeRunActiveToken(
      rawQuery: String,
      end: Int,
      tokens: Array[RawToken]
  ): Option[ActiveSearchToken] =
    val lastIdx = tokens.length - 1
    val last = tokens(lastIdx)
    var freeRunStartIdx = tokens.length
    var i = lastIdx
    while i >= 0 do
      val t = tokens(i).text
      if parseStructuredSegment(t).isDefined || t.indexOf('"') >= 0 || t.startsWith("-") then i = -1
      else
        freeRunStartIdx = i
        i -= 1
    if freeRunStartIdx >= tokens.length then return None

    val runStart = tokens(freeRunStartIdx).start
    val fullText = CharScan.trim(rawQuery.substring(runStart, end))
    if fullText.length < 2 || isPureNumeric(fullText) then return None
    val trailing =
      if freeRunStartIdx < lastIdx && last.text.length >= 2 && !isPureNumeric(last.text) then
        Some(new SuggestionSpan(last.text, last.start, last.end))
      else None
    Some(
      new ActiveSearchToken(
        span = new SuggestionSpan(fullText, runStart, end),
        term = fullText,
        explicitType = None,
        excluded = false,
        trailingFallbackSpan = trailing
      )
    )

  def parseActiveSearchToken(rawQuery: String): Option[ActiveSearchToken] =
    if rawQuery == null || rawQuery.isEmpty then return None
    val b = CharScan.trimmedBounds(rawQuery, 0, rawQuery.length)
    if b.start >= b.end then return None
    val trimmed = rawQuery.substring(b.start, b.end)
    if NavigationTargetEngine.parseJumpTargetPacked(trimmed) != PackedState.Absent || isPureNumeric(trimmed) then
      return None
    val tokens = tokenizeSpans(rawQuery, b.start, b.end)
    if tokens.length == 0 then return None

    val last = tokens(tokens.length - 1)
    parseStructuredSegment(last.text) match
      case Some(lastQualified) => buildDirectQualifiedActiveToken(last, lastQualified)
      case None =>
        val multi = findMultiTokenQualifiedActive(rawQuery, b.end, tokens)
        if multi.isDefined then return multi
        val negated = buildNegatedBareActiveToken(last)
        if negated.isDefined then return negated
        buildFreeRunActiveToken(rawQuery, b.end, tokens)

  private def normalizeSingleToken(tokText: String): String =
    parseStructuredSegment(tokText) match
      case None => tokText
      case Some(seg) =>
        if seg.isRange then return tokText
        seg.tagType match
          case None => tokText
          case Some(ns) =>
            val value = CharScan.trim(seg.value)
            if value.isEmpty then tokText
            else
              val effectiveType =
                if ns == TagNamespace.Category && isKnownTagOnlyCategory(value.toLowerCase(Locale.ROOT)) then
                  TagNamespace.Tag
                else ns
              formatTagForApiV2(effectiveType, value, tagCount = 1, excluded = seg.excluded)

  def normalizeExplicitQualifiers(rawQuery: String): String =
    val trimmed = CharScan.trim(rawQuery)
    if trimmed.isEmpty then return ""
    val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
    if tokens.length == 0 then return trimmed
    val sb = new java.lang.StringBuilder(trimmed.length + 16)
    var i = 0
    while i < tokens.length do
      if i > 0 then sb.putChar(' ')
      sb.put(normalizeSingleToken(tokens(i).text))
      i += 1
    sb.toString

  def extractSinglePositiveTagClause(
      rawQuery: String,
      hasExtraTags: Boolean,
      hasNonDefaultRanges: Boolean
  ): SingleTagClauseResult =
    if hasExtraTags || hasNonDefaultRanges then return null
    val trimmed = CharScan.trim(rawQuery)
    if trimmed.isEmpty then return null
    val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
    if tokens.length != 1 then return null
    val rawTok = tokens(0).text
    val seg = parseStructuredSegment(rawTok) match
      case Some(s) => s
      case None    => return null
    val ns = seg.tagType match
      case Some(t) => t
      case None    => return null
    if seg.excluded || seg.isRange || (rawTok.indexOf('"') >= 0 && !seg.isClosedQuoted) then return null
    val value = CharScan.trim(seg.value)
    if value.isEmpty then return null
    val effectiveType =
      if ns == TagNamespace.Category && isKnownTagOnlyCategory(value.toLowerCase(Locale.ROOT)) then
        TagNamespace.Tag
      else ns
    new SingleTagClauseResult(effectiveType, value)

  def hasExplicitLanguageClause(rawQuery: String): Boolean =
    val trimmed = CharScan.trim(rawQuery)
    if trimmed.isEmpty then return false
    val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
    var i = 0
    while i < tokens.length do
      val tokText = tokens(i).text
      parseStructuredSegment(tokText) match
        case Some(seg) =>
          seg.tagType match
            case Some(ns) =>
              if ns == TagNamespace.Language && !CharScan.isBlank(seg.value) then return true
            case None => ()
        case None => ()
      val bare = CharScan.trimLowerRoot(removeSurroundingQuote(removeSingleLeadingDash(tokText)))
      if ExplicitLanguageNames.contains(bare) then return true
      i += 1
    false

  def resolveEffectiveFeedLanguage(
      rawQuery: String,
      configuredFeedLanguage: QueryLanguage,
      applyGlobalFeedLanguage: Boolean
  ): QueryLanguage =
    if !applyGlobalFeedLanguage then QueryLanguage.All
    else
      configuredFeedLanguage match
        case QueryLanguage.All | QueryLanguage.Unknown => QueryLanguage.All
        case QueryLanguage.English | QueryLanguage.Chinese | QueryLanguage.Japanese =>
          if hasExplicitLanguageClause(rawQuery) then QueryLanguage.All else configuredFeedLanguage

  def extractPositiveExplicitTagNames(rawQuery: String): Array[String] =
    val trimmed = CharScan.trim(rawQuery)
    if trimmed.isEmpty then return EmptyStrings
    val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
    if tokens.length == 0 then return EmptyStrings

    val out = new LinkedHashSet[String](tokens.length + 2)
    val freeWords = new ArrayList[String](tokens.length)
    var i = 0
    while i < tokens.length do
      val tokText = tokens(i).text
      parseStructuredSegment(tokText) match
        case Some(seg) =>
          if !seg.excluded && !seg.isRange then
            val v = CharScan.trimLowerRoot(seg.value)
            if !v.isEmpty then out.addUnit(v)
        case None =>
          if !tokText.startsWith("-") then
            val cleaned = CharScan.trimLowerRoot(removeSurroundingQuote(tokText))
            if !cleaned.isEmpty then
              out.addUnit(cleaned)
              freeWords.addUnit(cleaned)
      i += 1

    if freeWords.size() >= 2 then
      val sb = new java.lang.StringBuilder()
      var j = 0
      while j < freeWords.size() do
        if j > 0 then sb.putChar(' ')
        sb.put(freeWords.get(j))
        j += 1
      out.addUnit(sb.toString)

    SoaGuards.copyStringSet(out)

  private def formatUnstructuredClauseLabel(tokText: String): String =
    if tokText.startsWith("-") then s"\u2212${removeSurroundingQuote(tokText.substring(1))}"
    else removeSurroundingQuote(tokText)

  private def formatClauseLabel(tokText: String): String =
    parseStructuredSegment(tokText) match
      case None => formatUnstructuredClauseLabel(tokText)
      case Some(seg) =>
        if seg.isRange then tokText
        else
          seg.tagType match
            case Some(ns) =>
              val sign = if seg.excluded then "\u2212" else ""
              s"$sign${typeBadgeLabel(ns)}: ${CharScan.trim(seg.value)}"
            case None => formatUnstructuredClauseLabel(tokText)

  private def joinTokensExcept(tokens: Array[RawToken], skipIdx: Int, cap: Int): String =
    val sb = new java.lang.StringBuilder(cap)
    var j = 0
    while j < tokens.length do
      if j != skipIdx then
        if sb.length() > 0 then sb.putChar(' ')
        sb.put(tokens(j).text)
      j += 1
    CharScan.trim(sb.toString)

  def splitRemovableQueryClauses(rawQuery: String): Array[RemovableClause] =
    val trimmed = CharScan.trim(rawQuery)
    if trimmed.isEmpty then return EmptyRemovableClauses
    val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
    if tokens.length < 2 then return EmptyRemovableClauses

    val out = new ArrayList[RemovableClause](tokens.length)
    var i = 0
    while i < tokens.length do
      val tokText = tokens(i).text
      val remaining = joinTokensExcept(tokens, i, trimmed.length)
      if !remaining.isEmpty then
        out.addUnit(new RemovableClause(tokText, formatClauseLabel(tokText), remaining))
      i += 1
    if out.isEmpty then EmptyRemovableClauses else out.toArray(new Array[RemovableClause](out.size()))

  private def countAlphaNumWords(text: String): Int =
    if text == null || text.isEmpty then return 0
    val len = text.length
    var count = 0
    var inWord = false
    var i = 0
    while i < len do
      val ch = text.charAt(i).toInt
      val sep = ch < 128 && WordSepLut(ch) != 0
      if sep then inWord = false
      else if !inWord then
        count += 1
        inWord = true
      i += 1
    count

  private def isCandidateEligible(
      candName: String,
      candWords: Int,
      score: Int,
      minScore: Int,
      phraseLen: Int,
      phraseWords: Int,
      allowLongerCanonical: Boolean
  ): Boolean =
    if score < minScore then false
    else if allowLongerCanonical then true
    else if score >= TierExact then true
    else if score >= 660_000 && score <= TierTokenSetMax && candWords == phraseWords then true
    else score >= 560_000 && score <= TierOsaTypoMax && java.lang.Math.abs(candName.length - phraseLen) <= 2

  def pickBestHighConfidenceMatch(
      phrase: String,
      candidateNames: IArray[String],
      candidateCounts: IArray[Int],
      candidateScores: IArray[Int],
      minScore: Int,
      requireMultiWordCandidate: Boolean,
      requireSingleWordOrExact: Boolean,
      allowLongerCanonical: Boolean
  ): Int =
    val n = candidateNames.length
    val trimmedPhrase = CharScan.trim(phrase)
    if n == 0 || trimmedPhrase.isEmpty then return -1

    val phraseWords = countAlphaNumWords(trimmedPhrase)
    val phraseLen = trimmedPhrase.length
    var bestIdx = -1
    var bestScore = 0
    var bestCount = -1
    var i = 0
    while i < n do
      val count = candidateCounts(i)
      val candName = CharScan.trim(candidateNames(i))
      if count > 0 && !candName.isEmpty then
        val candWords = countAlphaNumWords(candName)
        val wordOk =
          (!requireMultiWordCandidate || candWords >= 2) &&
            (!requireSingleWordOrExact || candWords <= 1 || candName.equalsIgnoreCase(trimmedPhrase))
        val score = candidateScores(i)
        if wordOk &&
          isCandidateEligible(candName, candWords, score, minScore, phraseLen, phraseWords, allowLongerCanonical)
        then
          val isBetter =
            bestIdx < 0 || score > bestScore || (score == bestScore && count > bestCount)
          if isBetter then
            bestIdx = i
            bestScore = score
            bestCount = count
      i += 1
    bestIdx
