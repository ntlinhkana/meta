package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.CharScan
import java.util.{LinkedHashSet, Locale}
import scala.annotation.{switch, tailrec}
import scala.collection.mutable.ArrayBuffer
import scala.util.boundary, boundary.break

/*
 * Closed language ADT matching com.kana.meta.core.model.Language ordinals,
 * enum names (for ApiCachePolicy keys), and display names (for LibraryShelfPolicy).
 */
enum QueryLanguage(
    val ordinalCode: Int,
    val enumName: String,
    val displayName: String
) derives CanEqual:
  case English extends QueryLanguage(0, "ENGLISH", "English")
  case Chinese extends QueryLanguage(1, "CHINESE", "Chinese")
  case Japanese extends QueryLanguage(2, "JAPANESE", "Japanese")
  case All extends QueryLanguage(3, "ALL", "All Languages")
  case Unknown extends QueryLanguage(4, "UNKNOWN", "Unknown")

object QueryLanguage:
  def fromOrdinalSafe(ord: Int): QueryLanguage =
    (ord: @switch) match
      case 0 => English
      case 1 => Chinese
      case 2 => Japanese
      case 3 => All
      case _ => Unknown

/*
 * Closed AST nodes for nhentai v2 online search queries.
 */
enum QueryNode derives CanEqual:
  case Term(text: String, negated: Boolean)
  case QuotedPhrase(value: String, negated: Boolean)
  case Qualifier(negated: Boolean, ns: TagNamespace, value: String)
  case RangeClause(negated: Boolean, prefix: String, value: String)

/*
 * Closed matching mode replacing the 3-boolean parameter matrix in
 * OnlineQueryCompiler.pickBestHighConfidenceMatch.
 */
enum MatchPickMode(val code: Int) derives CanEqual:
  case Standard extends MatchPickMode(0)
  case MultiWord extends MatchPickMode(1)
  case SingleWordOrExact extends MatchPickMode(2)
  case AllowLonger extends MatchPickMode(3)

object MatchPickMode:
  def fromCode(code: Int): MatchPickMode =
    (code: @switch) match
      case 1 => MultiWord
      case 2 => SingleWordOrExact
      case 3 => AllowLonger
      case _ => Standard

/*
 * Typeclass encoding structured query atoms into nhentai API v2 syntax.
 */
trait QueryAtomEncoder[A]:
  def encode(atom: A): String

object QueryAtomEncoder:
  given queryNodeEncoder: QueryAtomEncoder[QueryNode] with
    def encode(atom: QueryNode): String =
      atom match
        case QueryNode.Term(text, negated) =>
          if negated then "-" + text else text
        case QueryNode.QuotedPhrase(value, negated) =>
          val sign = if negated then "-" else ""
          val sb = new java.lang.StringBuilder(sign.length + value.length + 2)
          sb.append(sign).append('"').append(value).append('"')
          sb.toString
        case QueryNode.Qualifier(negated, ns, value) =>
          val cleanName = OnlineQueryAst.trimUnicode(value)
          val lowerName = cleanName.toLowerCase(Locale.ROOT)
          val sign = if negated then "-" else ""
          val single = OnlineQueryAst.namespaceSingleName(ns)
          val qualifier = if single.nonEmpty then single + ":" else ""
          val needsQuotes = ns match
            case TagNamespace.Category | TagNamespace.Language =>
              !OnlineQueryAst.isSimpleSingleWord(lowerName)
            case TagNamespace.Unknown | TagNamespace.Parody | TagNamespace.Character |
                TagNamespace.Tag | TagNamespace.Artist | TagNamespace.Group =>
              true
          val sb = new java.lang.StringBuilder(sign.length + qualifier.length + cleanName.length + 2)
          sb.append(sign).append(qualifier)
          if needsQuotes then sb.append('"').append(cleanName).append('"')
          else sb.append(cleanName)
          sb.toString
        case QueryNode.RangeClause(negated, prefix, value) =>
          val sign = if negated then "-" else ""
          val sb = new java.lang.StringBuilder(sign.length + prefix.length + 1 + value.length)
          sb.append(sign).append(prefix).append(':').append(value)
          sb.toString

final case class SuggestionSpan(
    term: String,
    start: Int,
    end: Int
) derives CanEqual

final case class ActiveSearchToken(
    span: SuggestionSpan,
    term: String,
    explicitType: Option[TagNamespace],
    excluded: Boolean,
    trailingFallbackSpan: Option[SuggestionSpan]
) derives CanEqual

final case class RemovableClause(
    rawClause: String,
    displayLabel: String,
    remainingQuery: String
) derives CanEqual

final case class ParsedQuerySegment(
    text: String,
    start: Int,
    end: Int,
    isStructured: Boolean,
    excluded: Boolean,
    tagType: Option[TagNamespace],
    isRange: Boolean,
    value: String,
    isClosedQuoted: Boolean
) derives CanEqual

/*
 * Pure zero-regex query compiler, tokenizer, AST encoder, and high-confidence
 * fuzzy match selector matching OnlineQueryCompiler.kt with 100% parity.
 */
object OnlineQueryAst:

  val MinCombinedEntityScore: Int = 600_000
  val MinSingleTokenCombinedScore: Int = 615_000

  val LanguageJapaneseTagId: Int = 6346
  val LanguageEnglishTagId: Int = 12227
  val LanguageChineseTagId: Int = 29963

  /* Exact constants from HybridFuzzyCore.kt */
  val TierExact: Int = 950_000
  val TierTokenSetMax: Int = 715_000
  val TierOsaTypoMax: Int = 655_000

  private val WordSepLut: IArray[Byte] =
    val arr = new Array[Byte](256)
    arr(9) = 1.toByte
    arr(10) = 1.toByte
    arr(13) = 1.toByte
    arr(32) = 1.toByte
    arr(40) = 1.toByte
    arr(41) = 1.toByte
    arr(44) = 1.toByte
    arr(45) = 1.toByte
    arr(46) = 1.toByte
    arr(47) = 1.toByte
    arr(58) = 1.toByte
    arr(91) = 1.toByte
    arr(93) = 1.toByte
    arr(95) = 1.toByte
    arr(124) = 1.toByte
    IArray.unsafeFromArray(arr)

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

  def tagNamespaceOptionFromId(id: Int): Option[TagNamespace] =
    (id: @switch) match
      case 0 => Some(TagNamespace.Unknown)
      case 1 => Some(TagNamespace.Parody)
      case 2 => Some(TagNamespace.Character)
      case 3 => Some(TagNamespace.Tag)
      case 4 => Some(TagNamespace.Artist)
      case 5 => Some(TagNamespace.Group)
      case 6 => Some(TagNamespace.Language)
      case 7 => Some(TagNamespace.Category)
      case _ => None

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

  private[query] def trimUnicode(s: String): String =
    if s == null || s.isEmpty then ""
    else
      val b = CharScan.trimmedBounds(s, 0, s.length)
      if b.start == 0 && b.end == s.length then s
      else if b.start >= b.end then ""
      else s.substring(b.start, b.end)

  private[query] def isUnicodeBlank(s: String): Boolean =
    if s == null || s.isEmpty then true
    else
      val b = CharScan.trimmedBounds(s, 0, s.length)
      b.start >= b.end

  private inline def isKnownTagOnlyCategory(lowerName: String): Boolean =
    lowerName == "artistcg" || lowerName == "western"

  private inline def isRangePrefix(lowerPrefix: String): Boolean =
    lowerPrefix == "pages" || lowerPrefix == "uploaded"

  private inline def isExplicitLanguageName(lowerName: String): Boolean =
    lowerName == "english" ||
      lowerName == "japanese" ||
      lowerName == "chinese" ||
      lowerName == "translated"

  private inline def removeSurroundingQuote(s: String): String =
    val len = s.length
    if len >= 2 && s.charAt(0) == '"' && s.charAt(len - 1) == '"' then
      s.substring(1, len - 1)
    else s

  private inline def removeSingleLeadingDash(s: String): String =
    if s.nonEmpty && s.charAt(0) == '-' then s.substring(1) else s

  /* Exact zero-regex equivalent of Regex("^#?\\d+$") */
  def isPureNumeric(s: String): Boolean =
    if s == null || s.isEmpty then false
    else
      val len = s.length
      val start = if s.charAt(0) == '#' then 1 else 0
      if start >= len then false
      else
        @tailrec
        def loop(i: Int): Boolean =
          if i >= len then true
          else if CharScan.isAsciiDigit(s.charAt(i)) then loop(i + 1)
          else false
        loop(start)

  /* Exact zero-regex equivalent of Regex("^[a-z0-9]+$") */
  def isSimpleSingleWord(s: String): Boolean =
    if s == null || s.isEmpty then false
    else
      val len = s.length
      @tailrec
      def loop(i: Int): Boolean =
        if i >= len then true
        else
          val c = s.charAt(i)
          if CharScan.isAsciiLower(c) || CharScan.isAsciiDigit(c) then loop(i + 1)
          else false
      loop(0)

  def resolveQualifierType(prefix: String): Option[TagNamespace] =
    if prefix == null then None
    else
      val norm = trimUnicode(prefix).toLowerCase(Locale.ROOT)
      norm match
        case "a" | "artist"          => Some(TagNamespace.Artist)
        case "g" | "group" | "circle" => Some(TagNamespace.Group)
        case "p" | "parody"          => Some(TagNamespace.Parody)
        case "ch" | "c" | "character" => Some(TagNamespace.Character)
        case "cat" | "category" | "type" => Some(TagNamespace.Category)
        case "l" | "lang" | "language" => Some(TagNamespace.Language)
        case "t" | "tag"             => Some(TagNamespace.Tag)
        case _                       => None

  def formatCompactCount(count: Int): String =
    if count <= 0 then ""
    else if count >= 1_000_000 then
      val raw = String.format(Locale.US, "%.1fM", java.lang.Double.valueOf(count / 1_000_000.0))
      if raw.endsWith(".0M") then raw.substring(0, raw.length - 3) + "M"
      else raw
    else if count >= 10_000 then
      s"${count / 1_000}k"
    else if count >= 1_000 then
      val tenths = count / 100
      if tenths % 10 == 0 then s"${tenths / 10}k"
      else s"${tenths / 10}.${tenths % 10}k"
    else
      Integer.toString(count)

  def encodeNode(node: QueryNode)(using enc: QueryAtomEncoder[QueryNode]): String =
    enc.encode(node)

  def formatTagForApiV2(
      tagType: TagNamespace,
      tagName: String,
      tagCount: Int,
      excluded: Boolean
  ): String =
    val cleanName = trimUnicode(tagName)
    val lowerName = cleanName.toLowerCase(Locale.ROOT)
    val effectiveType =
      if tagType == TagNamespace.Category && tagCount <= 0 && isKnownTagOnlyCategory(lowerName) then
        TagNamespace.Tag
      else tagType
    encodeNode(QueryNode.Qualifier(excluded, effectiveType, cleanName))

  def resolveKnownLanguageTagId(rawName: String): Int =
    if rawName == null then 0
    else
      trimUnicode(rawName).toLowerCase(Locale.ROOT) match
        case "english"  => LanguageEnglishTagId
        case "japanese" => LanguageJapaneseTagId
        case "chinese"  => LanguageChineseTagId
        case _          => 0

  def parseManageTagsQualifier(rawQuery: String): (tagType: Option[TagNamespace], value: String) =
    val trimmed = trimUnicode(rawQuery)
    if trimmed.isEmpty then (tagType = None, value = "")
    else
      val colonIdx = trimmed.indexOf(':')
      if colonIdx <= 0 then (tagType = None, value = trimmed)
      else
        @tailrec
        def hasWs(i: Int): Boolean =
          if i >= colonIdx then false
          else if CharScan.isWhitespace(trimmed.charAt(i)) then true
          else hasWs(i + 1)

        if hasWs(0) then (tagType = None, value = trimmed)
        else
          val prefix = trimmed.substring(0, colonIdx)
          resolveQualifierType(prefix) match
            case None => (tagType = None, value = trimmed)
            case Some(ns) =>
              val afterColon = trimUnicode(trimmed.substring(colonIdx + 1))
              val value = trimUnicode(removeSurroundingQuote(afterColon))
              (tagType = Some(ns), value = value)

  private def tokenizeSpans(raw: String, start: Int, end: Int): IArray[RawToken] =
    val out = new ArrayBuffer[RawToken](8)

    @tailrec
    def scanTokenEnd(pos: Int, inQuotes: Boolean): Int =
      if pos >= end then end
      else
        val c = raw.charAt(pos)
        if c == '"' then scanTokenEnd(pos + 1, !inQuotes)
        else if !inQuotes && CharScan.isWhitespace(c) then pos
        else scanTokenEnd(pos + 1, inQuotes)

    @tailrec
    def loop(pos: Int): Unit =
      val tokStart = CharScan.skipWhitespace(raw, pos, end)
      if tokStart < end then
        val tokEnd = scanTokenEnd(tokStart, inQuotes = false)
        out += new RawToken(raw.substring(tokStart, tokEnd), tokStart, tokEnd)
        loop(tokEnd)

    loop(start)
    IArray.unsafeFromArray(out.toArray)

  private def parseStructuredSegment(token: String): Option[StructuredSegment] =
    if token.isEmpty then None
    else
      val (idx, excluded) =
        if token.charAt(0) == '-' && token.length > 1 then (1, true)
        else (0, false)
      val colonIdx = token.indexOf(':', idx)
      if colonIdx <= idx then None
      else
        val prefix = token.substring(idx, colonIdx).toLowerCase(Locale.ROOT)
        if isRangePrefix(prefix) then
          Some(
            new StructuredSegment(
              excluded = excluded,
              tagType = None,
              isRange = true,
              value = token.substring(colonIdx + 1),
              isClosedQuoted = false
            )
          )
        else
          resolveQualifierType(prefix).map { ns =>
            val rawVal = token.substring(colonIdx + 1)
            val closedQuoted =
              rawVal.length >= 2 && rawVal.charAt(0) == '"' && rawVal.charAt(rawVal.length - 1) == '"'
            val unquoted =
              if rawVal.nonEmpty && rawVal.charAt(0) == '"' then
                if closedQuoted then rawVal.substring(1, rawVal.length - 1)
                else rawVal.substring(1)
              else rawVal
            new StructuredSegment(
              excluded = excluded,
              tagType = Some(ns),
              isRange = false,
              value = unquoted,
              isClosedQuoted = closedQuoted
            )
          }

  def tokenizeRawSpans(raw: String, start: Int, end: Int): IArray[SuggestionSpan] =
    if raw == null then IArray.empty
    else
      val s = if start < 0 then 0 else start
      val e = if end > raw.length then raw.length else end
      if s >= e then IArray.empty
      else
        val tokens = tokenizeSpans(raw, s, e)
        val out = new Array[SuggestionSpan](tokens.length)
        var i = 0
        while i < tokens.length do
          val t = tokens(i)
          out(i) = SuggestionSpan(t.text, t.start, t.end)
          i += 1
        IArray.unsafeFromArray(out)

  def parseSingleStructuredSegment(token: String): Option[ParsedQuerySegment] =
    if token == null || token.isEmpty then None
    else
      parseStructuredSegment(token).map { seg =>
        ParsedQuerySegment(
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
      }

  def tokenizeStructuredQuery(rawQuery: String): IArray[ParsedQuerySegment] =
    val trimmed = trimUnicode(rawQuery)
    if trimmed.isEmpty then IArray.empty
    else
      val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
      val out = new Array[ParsedQuerySegment](tokens.length)
      var i = 0
      while i < tokens.length do
        val tok = tokens(i)
        parseStructuredSegment(tok.text) match
          case Some(seg) =>
            out(i) = ParsedQuerySegment(
              text = tok.text,
              start = tok.start,
              end = tok.end,
              isStructured = true,
              excluded = seg.excluded,
              tagType = seg.tagType,
              isRange = seg.isRange,
              value = seg.value,
              isClosedQuoted = seg.isClosedQuoted
            )
          case None =>
            out(i) = ParsedQuerySegment(
              text = tok.text,
              start = tok.start,
              end = tok.end,
              isStructured = false,
              excluded = false,
              tagType = None,
              isRange = false,
              value = "",
              isClosedQuoted = false
            )
        i += 1
      IArray.unsafeFromArray(out)

  def parseActiveSearchToken(rawQuery: String): Option[ActiveSearchToken] =
    if rawQuery == null || rawQuery.isEmpty then None
    else
      val b = CharScan.trimmedBounds(rawQuery, 0, rawQuery.length)
      if b.start >= b.end then None
      else
        val start = b.start
        val end = b.end
        val trimmed = rawQuery.substring(start, end)
        if NavigationTargetEngine.parseJumpTarget(trimmed).isDefined then None
        else if isPureNumeric(trimmed) then None
        else
          val tokens = tokenizeSpans(rawQuery, start, end)
          if tokens.isEmpty then None
          else
            val lastIdx = tokens.length - 1
            val last = tokens(lastIdx)
            parseStructuredSegment(last.text) match
              case Some(lastQualified) =>
                if lastQualified.isRange || lastQualified.isClosedQuoted then None
                else
                  val term = trimUnicode(lastQualified.value)
                  if term.length < 2 || isPureNumeric(term) then None
                  else
                    Some(
                      ActiveSearchToken(
                        span = SuggestionSpan(last.text, last.start, last.end),
                        term = term,
                        explicitType = lastQualified.tagType,
                        excluded = lastQualified.excluded,
                        trailingFallbackSpan = None
                      )
                    )
              case None =>
                boundary:
                  if tokens.length >= 2 then
                    @tailrec
                    def findQualifierBack(i: Int): Int =
                      if i < 0 then -1
                      else
                        parseStructuredSegment(tokens(i).text) match
                          case Some(seg) =>
                            if !seg.isRange && !seg.isClosedQuoted && tokens(i).text.indexOf('"') < 0 then i
                            else -1
                          case None => findQualifierBack(i - 1)

                    val qualIdx = findQualifierBack(lastIdx)
                    if qualIdx >= 0 then
                      parseStructuredSegment(tokens(qualIdx).text) match
                        case Some(head) =>
                          head.tagType match
                            case Some(ns) =>
                              val spanStart = tokens(qualIdx).start
                              val rawCombined = rawQuery.substring(spanStart, end)
                              val colonPos = rawCombined.indexOf(':')
                              val combinedValue = trimUnicode(rawCombined.substring(colonPos + 1))
                              if combinedValue.length >= 2 && !isPureNumeric(combinedValue) then
                                break(
                                  Some(
                                    ActiveSearchToken(
                                      span = SuggestionSpan(rawCombined, spanStart, end),
                                      term = combinedValue,
                                      explicitType = Some(ns),
                                      excluded = head.excluded,
                                      trailingFallbackSpan = None
                                    )
                                  )
                                )
                            case None => ()
                        case None => ()

                  if last.text.startsWith("-") && last.text.length >= 3 then
                    val bare = trimUnicode(last.text.substring(1))
                    if bare.indexOf(':') < 0 && bare.indexOf('"') < 0 && !isPureNumeric(bare) then
                      break(
                        Some(
                          ActiveSearchToken(
                            span = SuggestionSpan(last.text, last.start, last.end),
                            term = bare,
                            explicitType = None,
                            excluded = true,
                            trailingFallbackSpan = None
                          )
                        )
                      )

                  @tailrec
                  def findFreeRunStart(i: Int, currentStart: Int): Int =
                    if i < 0 then currentStart
                    else
                      val t = tokens(i).text
                      if parseStructuredSegment(t).isDefined || t.indexOf('"') >= 0 || t.startsWith("-") then
                        currentStart
                      else
                        findFreeRunStart(i - 1, i)

                  val freeRunStartIdx = findFreeRunStart(lastIdx, tokens.length)
                  if freeRunStartIdx >= tokens.length then None
                  else
                    val runStart = tokens(freeRunStartIdx).start
                    val fullText = trimUnicode(rawQuery.substring(runStart, end))
                    if fullText.length < 2 || isPureNumeric(fullText) then None
                    else
                      val trailing =
                        if freeRunStartIdx < lastIdx && last.text.length >= 2 && !isPureNumeric(last.text) then
                          Some(SuggestionSpan(last.text, last.start, last.end))
                        else None
                      Some(
                        ActiveSearchToken(
                          span = SuggestionSpan(fullText, runStart, end),
                          term = fullText,
                          explicitType = None,
                          excluded = false,
                          trailingFallbackSpan = trailing
                        )
                      )

  def normalizeExplicitQualifiers(rawQuery: String): String =
    val trimmed = trimUnicode(rawQuery)
    if trimmed.isEmpty then ""
    else
      val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
      if tokens.isEmpty then trimmed
      else
        val sb = new java.lang.StringBuilder(trimmed.length + 16)
        var i = 0
        while i < tokens.length do
          if i > 0 then
            val _ = sb.append(' ')
          val tok = tokens(i)
          parseStructuredSegment(tok.text) match
            case Some(seg) =>
              if seg.isRange then sb.append(tok.text)
              else
                seg.tagType match
                  case None => sb.append(tok.text)
                  case Some(ns) =>
                    val value = trimUnicode(seg.value)
                    if value.isEmpty then sb.append(tok.text)
                    else
                      val lower = value.toLowerCase(Locale.ROOT)
                      val effectiveType =
                        if ns == TagNamespace.Category && isKnownTagOnlyCategory(lower) then TagNamespace.Tag
                        else ns
                      sb.append(formatTagForApiV2(effectiveType, value, tagCount = 1, excluded = seg.excluded))
            case None =>
              sb.append(tok.text)
          i += 1
        sb.toString

  def extractSinglePositiveTagClause(
      rawQuery: String,
      hasExtraTags: Boolean,
      hasNonDefaultRanges: Boolean
  ): Option[(tagType: TagNamespace, value: String)] =
    if hasExtraTags || hasNonDefaultRanges then None
    else
      val trimmed = trimUnicode(rawQuery)
      if trimmed.isEmpty then None
      else
        val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
        if tokens.length != 1 then None
        else
          val rawTok = tokens(0).text
          parseStructuredSegment(rawTok) match
            case None => None
            case Some(seg) =>
              seg.tagType match
                case None => None
                case Some(ns) =>
                  if seg.excluded || seg.isRange then None
                  else if rawTok.indexOf('"') >= 0 && !seg.isClosedQuoted then None
                  else
                    val value = trimUnicode(seg.value)
                    if value.isEmpty then None
                    else
                      val lower = value.toLowerCase(Locale.ROOT)
                      val effectiveType =
                        if ns == TagNamespace.Category && isKnownTagOnlyCategory(lower) then TagNamespace.Tag
                        else ns
                      Some((tagType = effectiveType, value = value))

  def hasExplicitLanguageClause(rawQuery: String): Boolean =
    val trimmed = trimUnicode(rawQuery)
    if trimmed.isEmpty then false
    else
      val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
      boundary:
        var i = 0
        while i < tokens.length do
          val tok = tokens(i)
          parseStructuredSegment(tok.text) match
            case Some(seg) =>
              if seg.tagType.contains(TagNamespace.Language) && !isUnicodeBlank(seg.value) then
                break(true)
            case None => ()
          val bare = trimUnicode(removeSurroundingQuote(removeSingleLeadingDash(tok.text)))
            .toLowerCase(Locale.ROOT)
          if isExplicitLanguageName(bare) then break(true)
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
        case QueryLanguage.All | QueryLanguage.Unknown =>
          QueryLanguage.All
        case QueryLanguage.English | QueryLanguage.Chinese | QueryLanguage.Japanese =>
          if hasExplicitLanguageClause(rawQuery) then QueryLanguage.All
          else configuredFeedLanguage

  def extractPositiveExplicitTagNames(rawQuery: String): Array[String] =
    val trimmed = trimUnicode(rawQuery)
    if trimmed.isEmpty then new Array[String](0)
    else
      val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
      if tokens.isEmpty then new Array[String](0)
      else
        val out = new LinkedHashSet[String](tokens.length + 2)
        val freeWords = new ArrayBuffer[String](tokens.length)
        var i = 0
        while i < tokens.length do
          val tok = tokens(i)
          parseStructuredSegment(tok.text) match
            case Some(seg) =>
              if !seg.excluded && !seg.isRange then
                val v = trimUnicode(seg.value).toLowerCase(Locale.ROOT)
                if v.nonEmpty then
                  val _ = out.add(v)
            case None =>
              if !tok.text.startsWith("-") then
                val cleaned = trimUnicode(removeSurroundingQuote(tok.text)).toLowerCase(Locale.ROOT)
                if cleaned.nonEmpty then
                  val _ = out.add(cleaned)
                  freeWords += cleaned
          i += 1
        if freeWords.length >= 2 then
          val sb = new java.lang.StringBuilder()
          var j = 0
          while j < freeWords.length do
            if j > 0 then
              val _ = sb.append(' ')
            sb.append(freeWords(j))
            j += 1
          val _ = out.add(sb.toString)
        val result = new Array[String](out.size())
        val iter = out.iterator()
        var idx = 0
        while iter.hasNext do
          result(idx) = iter.next()
          idx += 1
        result

  def splitRemovableQueryClauses(rawQuery: String): IArray[RemovableClause] =
    val trimmed = trimUnicode(rawQuery)
    if trimmed.isEmpty then IArray.empty
    else
      val tokens = tokenizeSpans(trimmed, 0, trimmed.length)
      if tokens.length < 2 then IArray.empty
      else
        val out = new ArrayBuffer[RemovableClause](tokens.length)
        var i = 0
        while i < tokens.length do
          val tok = tokens(i)
          val remSb = new java.lang.StringBuilder(trimmed.length)
          var j = 0
          while j < tokens.length do
            if j != i then
              if remSb.length() > 0 then
                val _ = remSb.append(' ')
              val _ = remSb.append(tokens(j).text)
            j += 1
          val remaining = trimUnicode(remSb.toString)
          if remaining.nonEmpty then
            val label = parseStructuredSegment(tok.text) match
              case Some(seg) =>
                if seg.isRange then tok.text
                else
                  seg.tagType match
                    case Some(ns) =>
                      val sign = if seg.excluded then "\u2212" else ""
                      s"$sign${typeBadgeLabel(ns)}: ${trimUnicode(seg.value)}"
                    case None =>
                      if tok.text.startsWith("-") then
                        s"\u2212${removeSurroundingQuote(tok.text.substring(1))}"
                      else
                        removeSurroundingQuote(tok.text)
              case None =>
                if tok.text.startsWith("-") then
                  s"\u2212${removeSurroundingQuote(tok.text.substring(1))}"
                else
                  removeSurroundingQuote(tok.text)
            out += RemovableClause(
              rawClause = tok.text,
              displayLabel = label,
              remainingQuery = remaining
            )
          i += 1
        IArray.unsafeFromArray(out.toArray)

  def countAlphaNumWords(text: String): Int =
    if text == null || text.isEmpty then 0
    else
      val len = text.length
      @tailrec
      def loop(i: Int, count: Int, inWord: Boolean): Int =
        if i >= len then count
        else
          val ch = text.charAt(i).toInt
          val sep = ch < 256 && WordSepLut(ch) != 0
          if sep then loop(i + 1, count, inWord = false)
          else if !inWord then loop(i + 1, count + 1, inWord = true)
          else loop(i + 1, count, inWord = true)
      loop(0, 0, inWord = false)

  def pickBestHighConfidenceMatch(
      phrase: String,
      candidateNames: IArray[String],
      candidateCounts: IArray[Int],
      candidateScores: IArray[Int],
      minScore: Int,
      mode: MatchPickMode
  ): Int =
    mode match
      case MatchPickMode.Standard =>
        pickBestHighConfidenceMatch(
          phrase,
          candidateNames,
          candidateCounts,
          candidateScores,
          minScore,
          requireMultiWordCandidate = false,
          requireSingleWordOrExact = false,
          allowLongerCanonical = false
        )
      case MatchPickMode.MultiWord =>
        pickBestHighConfidenceMatch(
          phrase,
          candidateNames,
          candidateCounts,
          candidateScores,
          minScore,
          requireMultiWordCandidate = true,
          requireSingleWordOrExact = false,
          allowLongerCanonical = false
        )
      case MatchPickMode.SingleWordOrExact =>
        pickBestHighConfidenceMatch(
          phrase,
          candidateNames,
          candidateCounts,
          candidateScores,
          minScore,
          requireMultiWordCandidate = false,
          requireSingleWordOrExact = true,
          allowLongerCanonical = false
        )
      case MatchPickMode.AllowLonger =>
        pickBestHighConfidenceMatch(
          phrase,
          candidateNames,
          candidateCounts,
          candidateScores,
          minScore,
          requireMultiWordCandidate = false,
          requireSingleWordOrExact = false,
          allowLongerCanonical = true
        )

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
    if n == 0 || phrase == null then -1
    else
      val trimmedPhrase = trimUnicode(phrase)
      if trimmedPhrase.isEmpty then -1
      else
        val phraseWords = countAlphaNumWords(trimmedPhrase)
        val phraseLen = trimmedPhrase.length

        @tailrec
        def loop(i: Int, bestIdx: Int, bestScore: Int, bestCount: Int): Int =
          if i >= n then bestIdx
          else
            val count = candidateCounts(i)
            val rawName = candidateNames(i)
            val candName = if rawName == null then "" else trimUnicode(rawName)
            if count <= 0 || candName.isEmpty then
              loop(i + 1, bestIdx, bestScore, bestCount)
            else
              val candWords = countAlphaNumWords(candName)
              val wordOk =
                (!requireMultiWordCandidate || candWords >= 2) &&
                  (!requireSingleWordOrExact || candWords <= 1 || candName.equalsIgnoreCase(trimmedPhrase))

              if !wordOk then
                loop(i + 1, bestIdx, bestScore, bestCount)
              else
                val score = candidateScores(i)
                val isEligible =
                  if allowLongerCanonical then score >= minScore
                  else
                    val lenDiff =
                      val d = candName.length - phraseLen
                      if d < 0 then -d else d
                    score >= TierExact ||
                      (score >= 660_000 && score <= TierTokenSetMax && candWords == phraseWords) ||
                      (score >= 560_000 && score <= TierOsaTypoMax && lenDiff <= 2)

                if !isEligible || score < minScore then
                  loop(i + 1, bestIdx, bestScore, bestCount)
                else
                  val isBetter =
                    if bestIdx < 0 then true
                    else if score != bestScore then score > bestScore
                    else count > bestCount
                  if isBetter then loop(i + 1, i, score, count)
                  else loop(i + 1, bestIdx, bestScore, bestCount)

        loop(0, -1, 0, -1)
