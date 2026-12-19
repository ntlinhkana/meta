package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class PartResolutionKind {
    NONE,
    EXPLICIT_NUMBER,
    SECOND_OR_THIRD
}

data class VersionKey(
    val queryStem: String,
    val normalizedKey: String,
    val cjkCount: Int,
    val alnumCount: Int,
    val partNumber: Int?,
    val partKind: PartResolutionKind = if (partNumber != null) PartResolutionKind.EXPLICIT_NUMBER else PartResolutionKind.NONE,
    val isMiddleKanjiMarker: Boolean = false,
    val stemWithoutPart: String = normalizedKey
)

data class ParsedSeriesTitle(
    val seriesStem: String,
    val queryStem: String,
    val partNumber: Int?,
    val cjkCount: Int,
    val alnumCount: Int,
    val partKind: PartResolutionKind = if (partNumber != null) PartResolutionKind.EXPLICIT_NUMBER else PartResolutionKind.NONE,
    val isMiddleKanjiMarker: Boolean = false,
    val baseStemBeforeSubtitle: String = ""
) {
    fun resolvePartNumber(clusterHasThreePartSignal: Boolean): Int? {
        return when (partKind) {
            PartResolutionKind.NONE -> null
            PartResolutionKind.EXPLICIT_NUMBER -> partNumber
            PartResolutionKind.SECOND_OR_THIRD -> if (clusterHasThreePartSignal) 3 else 2
        }
    }
}

data class SeriesMatchResult(
    val isSeries: Boolean,
    val anchorPart: Int? = null,
    val candidatePart: Int? = null,
    val confidence: Double = 0.0,
    val anchorPartKind: PartResolutionKind = PartResolutionKind.NONE,
    val candidatePartKind: PartResolutionKind = PartResolutionKind.NONE
)

object SeriesStemPolicy {
    private data class CjkPartSpec(
        val token: String,
        val rawPart: Int,
        val kind: PartResolutionKind,
        val isMiddleKanji: Boolean = false
    )

    private data class ExtractedPartMatch(
        val prefixRaw: String,
        val rawPart: Int,
        val kind: PartResolutionKind,
        val isMiddleKanji: Boolean = false
    )

    private val RELEASE_MARKERS_CJK: Array<String> = arrayOf(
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

    private val RELEASE_MARKERS_LATIN: Set<String> = hashSetOf(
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

    private val LATIN_PART_PREFIXES: Set<String> = hashSetOf(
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

    private val ROMAN_MAP: Map<String, Int> = hashMapOf(
        "i" to 1,
        "ii" to 2,
        "iii" to 3,
        "iv" to 4,
        "v" to 5,
        "vi" to 6,
        "vii" to 7,
        "viii" to 8,
        "ix" to 9,
        "x" to 10,
        "xi" to 11,
        "xii" to 12
    )

    private val JP_SERIES_WORDS: Array<CjkPartSpec> = arrayOf(
        CjkPartSpec("プロローグ", 0, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("導入編", 0, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("序章", 0, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("序幕", 0, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("完結編", 4, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("完結篇", 4, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("完结篇", 4, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("完结编", 4, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("最終話", 4, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("最终话", 4, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("番外編", 99, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("番外篇", 99, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("前編", 1, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("前篇", 1, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("上巻", 1, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("上卷", 1, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("上篇", 1, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("上冊", 1, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("上册", 1, PartResolutionKind.EXPLICIT_NUMBER),
        CjkPartSpec("中編", 2, PartResolutionKind.EXPLICIT_NUMBER, isMiddleKanji = true),
        CjkPartSpec("中篇", 2, PartResolutionKind.EXPLICIT_NUMBER, isMiddleKanji = true),
        CjkPartSpec("中巻", 2, PartResolutionKind.EXPLICIT_NUMBER, isMiddleKanji = true),
        CjkPartSpec("中卷", 2, PartResolutionKind.EXPLICIT_NUMBER, isMiddleKanji = true),
        CjkPartSpec("中冊", 2, PartResolutionKind.EXPLICIT_NUMBER, isMiddleKanji = true),
        CjkPartSpec("中册", 2, PartResolutionKind.EXPLICIT_NUMBER, isMiddleKanji = true),
        CjkPartSpec("後編", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("後篇", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("后篇", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("后编", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("下巻", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("下卷", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("下篇", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("下冊", 2, PartResolutionKind.SECOND_OR_THIRD),
        CjkPartSpec("下册", 2, PartResolutionKind.SECOND_OR_THIRD)
    )

    private val JP_COUNTER_SUFFIXES: CharArray = charArrayOf(
        '話', '话', '章', '巻', '卷', '部', '回', '幕', '集', '弾', '篇', '冊', '册', '節', '节'
    )

    private val SUBTITLE_SEPARATORS: CharArray = charArrayOf('-', '–', '—', '~', '～', ':', '：', '/', '|', '·', '・')

    fun isCjkOrKana(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x3040..0x309F) ||
            (c in 0x30A0..0x30FF) ||
            (c in 0x3400..0x4DBF) ||
            (c in 0x4E00..0x9FFF) ||
            (c in 0xF900..0xFAFF) ||
            (c in 0xAC00..0xD7AF)
    }

    fun foldFullwidthChar(ch: Char): Char {
        val c = ch.code
        return when {
            c == 0x3000 -> ' '
            c in 0xFF01..0xFF5E -> (c - 0xFEE0).toChar()
            c == 0xFF5E -> '~'
            else -> ch
        }
    }

    fun circledNumeralValue(ch: Char): Int {
        val c = ch.code
        return when {
            c in 0x2460..0x2473 -> (c - 0x2460) + 1
            c in 0x2474..0x2487 -> (c - 0x2474) + 1
            c in 0x2488..0x249B -> (c - 0x2488) + 1
            c in 0x2776..0x277F -> (c - 0x2776) + 1
            c in 0x3251..0x325F -> (c - 0x3251) + 21
            else -> -1
        }
    }

    private fun kanjiDigitValue(ch: Char): Int = when (ch) {
        '一', '壱' -> 1
        '二', '弐' -> 2
        '三', '参' -> 3
        '四' -> 4
        '五' -> 5
        '六' -> 6
        '七' -> 7
        '八' -> 8
        '九' -> 9
        '十' -> 10
        else -> -1
    }

    fun stripAllBracketPairs(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var i = 0
        val len = raw.length
        while (i < len) {
            val openCh = raw[i]
            val closeCh = matchingCloseBracket(openCh)
            if (closeCh != '\u0000') {
                var depth = 1
                var j = i + 1
                while (j < len && depth > 0) {
                    val cj = raw[j]
                    if (cj == openCh) {
                        depth++
                    } else if (cj == closeCh) {
                        depth--
                    }
                    j++
                }
                if (depth == 0) {
                    val inner = raw.substring(i + 1, j - 1)
                    if (sb.isNotEmpty() && hasEnoughPrefix(sb.toString()) && isPureBracketPartMarker(inner)) {
                        sb.append(' ')
                        sb.append(inner.trim())
                        sb.append(' ')
                    } else {
                        sb.append(' ')
                    }
                    i = j
                    continue
                }
            }
            sb.append(openCh)
            i++
        }
        return sb.toString()
    }

    private fun isPureBracketPartMarker(rawInner: String): Boolean {
        val folded = foldAndTrimBracketInner(rawInner)
        if (folded.isEmpty() || folded.length > 24) return false
        for (spec in JP_SERIES_WORDS) {
            if (folded == spec.token) return true
        }
        if (folded == "上" || folded == "中" || folded == "下") return true
        if (folded[0] == '第') {
            val parsed = readNumberAt(folded, 1, allowKanji = true)
            if (parsed != null && parsed.first in 1..199 &&
                parsed.second == folded.length - 1 && folded[parsed.second] in JP_COUNTER_SUFFIXES
            ) {
                return true
            }
        }
        if ((folded[0] == 'そ' || folded[0] == '其') && folded.length >= 3 && folded[1] == 'の') {
            val parsed = readNumberAt(folded, 2, allowKanji = true)
            if (parsed != null && parsed.first in 1..199 && parsed.second == folded.length) {
                return true
            }
        }
        if (folded[0] in '0'..'9') {
            val parsed = readNumberAt(folded, 0, allowKanji = false)
            if (parsed != null && parsed.first in 1..199 &&
                parsed.second == folded.length - 1 && folded[parsed.second] in JP_COUNTER_SUFFIXES
            ) {
                return true
            }
        }
        val low = folded.lowercase(Locale.ROOT)
        if (parsePrefixedPartToken(low) != null) return true
        if (low.startsWith("#") && low.length in 2..4 && low.substring(1).toIntOrNull() in 1..199) {
            return true
        }
        val slashIdx = low.indexOf('/')
        if (slashIdx in 1..3 && low.length - slashIdx - 1 in 1..3) {
            val leftNum = low.substring(0, slashIdx).toIntOrNull()
            val rightNum = low.substring(slashIdx + 1).toIntOrNull()
            if (leftNum != null && rightNum != null && leftNum in 1..99 && rightNum in leftNum..99) {
                return true
            }
        }
        val parts = splitWhitespace(low)
        if (parts.size == 2) {
            val head = parts[0].trimEnd('.', ':', '-', '#')
            if (head in LATIN_PART_PREFIXES && parseSimplePartValue(parts[1]) != null) {
                return true
            }
        }
        if (parts.size == 1) {
            val single = trimEdgePunctuation(folded)
            val num = single.toIntOrNull()
            if (num != null && num in 1..99) return true
        }
        return false
    }

    private fun foldAndTrimBracketInner(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (i in raw.indices) {
            val ch = raw[i]
            val circled = circledNumeralValue(ch)
            if (circled > 0) {
                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
                sb.append(circled)
            } else {
                sb.append(foldFullwidthChar(ch))
            }
        }
        return trimEdgePunctuation(collapseSpaces(sb.toString()))
    }

    private fun matchingCloseBracket(ch: Char): Char = when (ch) {
        '[' -> ']'
        '(' -> ')'
        '{' -> '}'
        '【' -> '】'
        '［' -> '］'
        '（' -> '）'
        else -> '\u0000'
    }

    private fun isTitleQuoteChar(ch: Char): Boolean {
        return ch == '「' || ch == '」' || ch == '『' || ch == '』' ||
            ch == '〈' || ch == '〉' || ch == '《' || ch == '》'
    }

    private fun cleanRawTitleText(raw: String): String {
        if (raw.isBlank()) return ""
        val withoutBrackets = stripAllBracketPairs(raw)
        val sb = StringBuilder(withoutBrackets.length + 8)
        for (i in withoutBrackets.indices) {
            val ch = withoutBrackets[i]
            val circled = circledNumeralValue(ch)
            if (circled > 0) {
                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
                sb.append(circled)
                sb.append(' ')
            } else {
                val folded = foldFullwidthChar(ch)
                if (folded == '"' || folded == '\\' || isTitleQuoteChar(folded)) {
                    sb.append(' ')
                } else {
                    sb.append(folded)
                }
            }
        }
        var text = collapseSpaces(sb.toString())
        text = stripReleaseMarkers(text)
        return trimEdgePunctuation(text)
    }

    private fun stripReleaseMarkers(input: String): String {
        if (input.isEmpty()) return ""
        var cur = input
        for (marker in RELEASE_MARKERS_CJK) {
            cur = removeCaseInsensitiveToken(cur, marker)
        }
        val words = splitWhitespace(cur)
        if (words.isEmpty()) return ""
        val kept = ArrayList<String>(words.size)
        for (w in words) {
            val low = trimEdgePunctuation(w).lowercase(Locale.ROOT)
            if (low.isEmpty()) {
                if (w.any { it in SUBTITLE_SEPARATORS }) {
                    kept.add(w)
                }
                continue
            }
            if (low in RELEASE_MARKERS_LATIN) continue
            if (low == "full" && kept.isEmpty()) {
                kept.add(w)
                continue
            }
            kept.add(w)
        }
        var end = kept.size
        while (end >= 2 &&
            kept[end - 2].lowercase(Locale.ROOT) == "full" &&
            kept[end - 1].lowercase(Locale.ROOT) == "color"
        ) {
            end -= 2
        }
        while (end >= 1 && kept[end - 1].lowercase(Locale.ROOT) in RELEASE_MARKERS_LATIN) {
            end--
        }
        return if (end <= 0) "" else kept.subList(0, end).joinToString(" ")
    }

    private fun removeCaseInsensitiveToken(text: String, needle: String): String {
        if (text.length < needle.length) return text
        val lowerText = text.lowercase(Locale.ROOT)
        val lowerNeedle = needle.lowercase(Locale.ROOT)
        var start = 0
        var idx = lowerText.indexOf(lowerNeedle, start)
        if (idx < 0) return text
        val sb = StringBuilder(text.length)
        while (idx >= 0) {
            sb.append(text, start, idx)
            sb.append(' ')
            start = idx + needle.length
            idx = lowerText.indexOf(lowerNeedle, start)
        }
        sb.append(text, start, text.length)
        return collapseSpaces(sb.toString())
    }

    private fun collapseSpaces(raw: String): String {
        val sb = StringBuilder(raw.length)
        var prevSpace = true
        for (i in raw.indices) {
            val c = raw[i]
            if (c.isWhitespace()) {
                if (!prevSpace) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else {
                sb.append(c)
                prevSpace = false
            }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    private fun trimEdgePunctuation(raw: String): String {
        var s = 0
        var e = raw.length
        while (s < e && isTrimPunct(raw[s])) s++
        while (e > s && isTrimPunct(raw[e - 1])) e--
        return if (s == 0 && e == raw.length) raw else raw.substring(s, e)
    }

    private fun isTrimPunct(c: Char): Boolean {
        return c.isWhitespace() ||
            isTitleQuoteChar(c) ||
            c == '-' || c == '–' || c == '—' || c == '_' || c == ':' || c == '：' ||
            c == '~' || c == '～' || c == '.' || c == ',' || c == '|' || c == '/' ||
            c == '·' || c == '・' || c == '!' || c == '?' || c == '！' || c == '？' ||
            c == '#' || c == '☆' || c == '★' || c == '♡' || c == '♥' || c == '♪'
    }

    private fun isNormalizedSeparator(c: Char): Boolean {
        return c.isWhitespace() || isTrimPunct(c) || c == '\'' || c == '’' || c == '`' || c == '&' || c == '+'
    }

    private fun normalizeKey(cleanText: String): String {
        if (cleanText.isEmpty()) return ""
        val sb = StringBuilder(cleanText.length)
        var prevSpace = true
        for (i in cleanText.indices) {
            val ch = foldFullwidthChar(cleanText[i])
            if (isNormalizedSeparator(ch)) {
                if (!prevSpace) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else {
                val low = if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch
                sb.append(low)
                prevSpace = false
            }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    private fun countCjkAndAlnum(text: String): Pair<Int, Int> {
        var cjk = 0
        var alnum = 0
        for (i in text.indices) {
            val c = text[i]
            if (isCjkOrKana(c)) {
                cjk++
                alnum++
            } else if (c.isLetterOrDigit()) {
                alnum++
            }
        }
        return cjk to alnum
    }

    private fun splitWhitespace(text: String): List<String> {
        val out = ArrayList<String>(8)
        var i = 0
        val n = text.length
        while (i < n) {
            while (i < n && text[i].isWhitespace()) i++
            if (i >= n) break
            val start = i
            while (i < n && !text[i].isWhitespace()) i++
            out.add(text.substring(start, i))
        }
        return out
    }

    fun extractVersionKey(rawTitle: String): VersionKey {
        val clean = cleanRawTitleText(rawTitle)
        if (clean.isEmpty()) {
            return VersionKey("", "", 0, 0, null, PartResolutionKind.NONE, false, "")
        }
        val norm = normalizeKey(clean)
        val (cjk, alnum) = countCjkAndAlnum(norm)
        val parsedSeries = extractSeriesStemAndPart(rawTitle)
        val query = buildSafeQueryStem(clean, maxWords = 8, maxChars = 64)
        return VersionKey(
            queryStem = query,
            normalizedKey = norm,
            cjkCount = cjk,
            alnumCount = alnum,
            partNumber = parsedSeries.partNumber,
            partKind = parsedSeries.partKind,
            isMiddleKanjiMarker = parsedSeries.isMiddleKanjiMarker,
            stemWithoutPart = parsedSeries.seriesStem
        )
    }

    fun extractSeriesStemAndPart(rawTitle: String): ParsedSeriesTitle {
        val clean = cleanRawTitleText(rawTitle)
        if (clean.isEmpty()) {
            return ParsedSeriesTitle("", "", null, 0, 0, PartResolutionKind.NONE, false, "")
        }

        parseJapaneseNarrativeOrCounter(clean)?.let { match ->
            return finalizeParsedSeries(match.prefixRaw, match.rawPart, match.kind, match.isMiddleKanji)
        }

        parseLatinOrDigitPart(clean)?.let { (stemRaw, part) ->
            return finalizeParsedSeries(stemRaw, part, PartResolutionKind.EXPLICIT_NUMBER, isMiddleKanji = false)
        }

        val norm = normalizeKey(clean)
        val (cjk, alnum) = countCjkAndAlnum(norm)
        val baseSubRaw = extractBaseStemBeforeSubtitle(clean)
        val baseSubNorm = if (baseSubRaw != null) normalizeKey(baseSubRaw) else ""
        val queryBase = baseSubRaw ?: clean
        return ParsedSeriesTitle(
            seriesStem = norm,
            queryStem = buildSafeQueryStem(queryBase, maxWords = 6, maxChars = 48),
            partNumber = null,
            cjkCount = cjk,
            alnumCount = alnum,
            partKind = PartResolutionKind.NONE,
            isMiddleKanjiMarker = false,
            baseStemBeforeSubtitle = baseSubNorm
        )
    }

    private fun extractBaseStemBeforeSubtitle(clean: String): String? {
        val n = clean.length
        for (i in 1 until n) {
            val ch = clean[i]
            val isSeparator = when (ch) {
                '-' -> clean[i - 1].isWhitespace() || (i + 1 < n && clean[i + 1].isWhitespace())
                '–', '—', '~', '～', ':', '：', '|', '｜' -> true
                else -> false
            }
            if (isSeparator) {
                val left = trimEdgePunctuation(clean.substring(0, i))
                val right = trimEdgePunctuation(clean.substring(i + 1))
                if (left.isEmpty() || right.length < 2) continue
                val (cjk, alnum) = countCjkAndAlnum(left)
                if (cjk >= 2 || alnum >= 4) {
                    return left
                }
            }
        }
        return null
    }

    private fun finalizeParsedSeries(
        rawStem: String,
        part: Int,
        partKind: PartResolutionKind,
        isMiddleKanji: Boolean
    ): ParsedSeriesTitle {
        val trimmed = trimEdgePunctuation(rawStem)
        val norm = normalizeKey(trimmed)
        val (cjk, alnum) = countCjkAndAlnum(norm)
        val baseSubRaw = extractBaseStemBeforeSubtitle(trimmed)
        val baseSubNorm = if (baseSubRaw != null) normalizeKey(baseSubRaw) else ""
        val queryBase = baseSubRaw ?: trimmed
        return ParsedSeriesTitle(
            seriesStem = norm,
            queryStem = buildSafeQueryStem(queryBase, maxWords = 6, maxChars = 48),
            partNumber = part,
            cjkCount = cjk,
            alnumCount = alnum,
            partKind = partKind,
            isMiddleKanjiMarker = isMiddleKanji,
            baseStemBeforeSubtitle = baseSubNorm
        )
    }

    private fun hasEnoughPrefix(prefixRaw: String): Boolean {
        val clean = trimEdgePunctuation(prefixRaw)
        val (cjk, alnum) = countCjkAndAlnum(clean)
        return cjk >= 2 || alnum >= 3
    }

    private fun parseJapaneseNarrativeOrCounter(clean: String): ExtractedPartMatch? {
        val n = clean.length

        for (spec in JP_SERIES_WORDS) {
            val idx = clean.indexOf(spec.token)
            if (idx > 0) {
                val prefix = clean.substring(0, idx)
                val afterIdx = idx + spec.token.length
                val afterOk = afterIdx == n || clean[afterIdx].isWhitespace() || clean[afterIdx] in SUBTITLE_SEPARATORS
                if (afterOk && hasEnoughPrefix(prefix)) {
                    return ExtractedPartMatch(
                        prefixRaw = prefix,
                        rawPart = spec.rawPart,
                        kind = spec.kind,
                        isMiddleKanji = spec.isMiddleKanji
                    )
                }
            }
        }

        if (n >= 3) {
            val last = clean[n - 1]
            val singleSpec = when (last) {
                '上' -> ExtractedPartMatch(clean.substring(0, n - 1), 1, PartResolutionKind.EXPLICIT_NUMBER, false)
                '中' -> ExtractedPartMatch(clean.substring(0, n - 1), 2, PartResolutionKind.EXPLICIT_NUMBER, true)
                '下' -> ExtractedPartMatch(clean.substring(0, n - 1), 2, PartResolutionKind.SECOND_OR_THIRD, false)
                else -> null
            }
            if (singleSpec != null) {
                val prev = clean[n - 2]
                if ((prev.isWhitespace() || prev in SUBTITLE_SEPARATORS) && hasEnoughPrefix(singleSpec.prefixRaw)) {
                    return singleSpec
                }
            }
        }

        var i = 0
        while (i < n) {
            val c = clean[i]
            if (c == '第' && i > 0) {
                val parsed = readNumberAt(clean, i + 1, allowKanji = true)
                if (parsed != null && parsed.first in 1..199) {
                    val endNum = parsed.second
                    if (endNum < n && clean[endNum] in JP_COUNTER_SUFFIXES &&
                        isAfterCounterBoundary(clean, endNum + 1)
                    ) {
                        val prefix = clean.substring(0, i)
                        if (hasEnoughPrefix(prefix)) {
                            return ExtractedPartMatch(prefix, parsed.first, PartResolutionKind.EXPLICIT_NUMBER, false)
                        }
                    }
                }
            } else if ((c == 'そ' || c == '其') && i + 2 < n && clean[i + 1] == 'の' && i > 0) {
                val parsed = readNumberAt(clean, i + 2, allowKanji = true)
                if (parsed != null && parsed.first in 1..199) {
                    val endNum = parsed.second
                    val boundaryOk = endNum == n || clean[endNum].isWhitespace() || clean[endNum] in SUBTITLE_SEPARATORS
                    val prefix = clean.substring(0, i)
                    if (boundaryOk && hasEnoughPrefix(prefix)) {
                        return ExtractedPartMatch(prefix, parsed.first, PartResolutionKind.EXPLICIT_NUMBER, false)
                    }
                }
            } else if (c in '0'..'9' && i > 0 && clean[i - 1] !in '0'..'9') {
                val parsed = readNumberAt(clean, i, allowKanji = false)
                if (parsed != null && parsed.first in 1..199) {
                    val endNum = parsed.second
                    if (endNum < n && clean[endNum] in JP_COUNTER_SUFFIXES &&
                        isAfterCounterBoundary(clean, endNum + 1)
                    ) {
                        val prefix = clean.substring(0, i)
                        if (hasEnoughPrefix(prefix)) {
                            return ExtractedPartMatch(prefix, parsed.first, PartResolutionKind.EXPLICIT_NUMBER, false)
                        }
                    }
                }
            }
            i++
        }
        return null
    }

    private fun isAfterCounterBoundary(clean: String, afterCounter: Int): Boolean {
        if (afterCounter >= clean.length) return true
        val ch = clean[afterCounter]
        return ch.isWhitespace() ||
            ch in SUBTITLE_SEPARATORS ||
            ch == '「' || ch == '『' ||
            ch == '(' || ch == '[' || ch == '【' ||
            ch == '!' || ch == '！' ||
            ch == '?' || ch == '？' ||
            ch == ',' || ch == '、' ||
            ch == '.' || ch == '。'
    }

    private fun readNumberAt(text: String, startIdx: Int, allowKanji: Boolean): Pair<Int, Int>? {
        val n = text.length
        var idx = startIdx
        while (idx < n && text[idx].isWhitespace()) idx++
        if (idx >= n) return null
        if (text[idx] in '0'..'9') {
            var num = 0
            var digits = 0
            while (idx < n && text[idx] in '0'..'9' && digits < 4) {
                num = num * 10 + (text[idx] - '0')
                idx++
                digits++
            }
            if (digits > 0 && idx < n && text[idx] in '0'..'9') return null
            return if (digits > 0) num to idx else null
        }
        if (allowKanji) {
            val k = kanjiDigitValue(text[idx])
            if (k > 0) {
                idx++
                if (k == 10 && idx < n) {
                    val nextK = kanjiDigitValue(text[idx])
                    if (nextK in 1..9) {
                        return (10 + nextK) to (idx + 1)
                    }
                }
                return k to idx
            }
        }
        return null
    }

    private fun parseLatinOrDigitPart(clean: String): Pair<String, Int>? {
        val n = clean.length
        val tokens = ArrayList<Triple<String, Int, Int>>(12)
        var i = 0
        while (i < n) {
            while (i < n && clean[i].isWhitespace()) i++
            if (i >= n) break
            val s = i
            while (i < n && !clean[i].isWhitespace()) i++
            tokens.add(Triple(clean.substring(s, i), s, i))
        }
        if (tokens.isEmpty()) return null

        for (tIdx in tokens.indices) {
            val (tok, startOff, _) = tokens[tIdx]
            val low = tok.lowercase(Locale.ROOT)
            val edgeTrimmedLow = trimEdgePunctuation(low)

            if (tIdx > 0 && edgeTrimmedLow == "prologue") {
                val prefix = clean.substring(0, startOff)
                if (hasEnoughPrefix(prefix)) {
                    return prefix to 0
                }
            }

            parsePrefixedPartToken(low)?.let { num ->
                val prefix = clean.substring(0, startOff)
                if (hasEnoughPrefix(prefix)) {
                    return prefix to num
                }
            }

            val strippedLow = low.trimEnd('.', ':', '-', '#')
            if (strippedLow in LATIN_PART_PREFIXES && tIdx + 1 < tokens.size) {
                val nextTok = tokens[tIdx + 1].first.lowercase(Locale.ROOT)
                val nextNum = parseSimplePartValue(nextTok)
                if (nextNum != null) {
                    val prefix = clean.substring(0, startOff)
                    if (hasEnoughPrefix(prefix)) {
                        return prefix to nextNum
                    }
                }
            }

            if (low.startsWith("#") && low.length in 2..4) {
                val num = low.substring(1).toIntOrNull()
                if (num != null && num in 1..199) {
                    val prefix = clean.substring(0, startOff)
                    if (hasEnoughPrefix(prefix)) {
                        return prefix to num
                    }
                }
            }

            val slashIdx = low.indexOf('/')
            if (slashIdx in 1..3 && low.length - slashIdx - 1 in 1..3) {
                val leftNum = low.substring(0, slashIdx).toIntOrNull()
                val rightNum = low.substring(slashIdx + 1).toIntOrNull()
                if (leftNum != null && rightNum != null && leftNum in 1..99 && rightNum in leftNum..99) {
                    val prefix = clean.substring(0, startOff)
                    if (hasEnoughPrefix(prefix)) {
                        return prefix to leftNum
                    }
                }
            }
        }

        for (tIdx in 1 until tokens.size) {
            val (tok, startOff, _) = tokens[tIdx]
            val nextTok = tokens.getOrNull(tIdx + 1)?.first
            val followedBySubSep = nextTok != null && (
                (nextTok.isNotEmpty() && nextTok[0] in SUBTITLE_SEPARATORS) ||
                    (tok.isNotEmpty() && tok[tok.lastIndex] in SUBTITLE_SEPARATORS)
                )
            val isLast = tIdx == tokens.lastIndex
            if (isLast || followedBySubSep) {
                val core = trimEdgePunctuation(tok)
                val num = parseStandalonePartNumber(core, allowRoman = true)
                if (num != null) {
                    val prefix = clean.substring(0, startOff)
                    if (hasEnoughPrefix(prefix)) {
                        return prefix to num
                    }
                }
            }
        }

        val lastTok = tokens.last()
        val rawLast = trimEdgePunctuation(lastTok.first)
        if (rawLast.length >= 2) {
            var digitStart = rawLast.length
            while (digitStart > 0 && rawLast[digitStart - 1] in '0'..'9') {
                digitStart--
            }
            val digitLen = rawLast.length - digitStart
            if (digitStart > 0 && digitLen in 1..3) {
                val num = rawLast.substring(digitStart).toIntOrNull()
                val prevCh = rawLast[digitStart - 1]
                val attachedOk = isCjkOrKana(prevCh) || prevCh in SUBTITLE_SEPARATORS || prevCh == '.'
                if (num != null && num in 1..199 && attachedOk) {
                    val cutPos = lastTok.second + digitStart
                    val prefix = clean.substring(0, cutPos.coerceAtMost(clean.length))
                    if (hasEnoughPrefix(prefix)) {
                        return prefix to num
                    }
                }
            }
        }

        return null
    }

    private fun parsePrefixedPartToken(low: String): Int? {
        for (prefix in LATIN_PART_PREFIXES) {
            if (low.length > prefix.length && low.startsWith(prefix)) {
                var rest = low.substring(prefix.length)
                if (rest.startsWith(".") || rest.startsWith("-") || rest.startsWith("#") || rest.startsWith(":")) {
                    rest = rest.substring(1)
                }
                if (rest.isNotEmpty() && rest[0] in '0'..'9') {
                    val endDigits = rest.takeWhile { it in '0'..'9' }
                    if (endDigits.length == rest.length || rest[endDigits.length] in SUBTITLE_SEPARATORS) {
                        val num = endDigits.toIntOrNull()
                        if (num != null && num in 1..199) return num
                    }
                }
            }
        }
        return null
    }

    private fun parseSimplePartValue(rawLow: String): Int? {
        val core = trimEdgePunctuation(rawLow)
        if (core.isEmpty()) return null
        val asInt = core.toIntOrNull()
        if (asInt != null && asInt in 1..199) return asInt
        return ROMAN_MAP[core]
    }

    private fun parseStandalonePartNumber(core: String, allowRoman: Boolean): Int? {
        if (core.isEmpty()) return null
        val asInt = core.toIntOrNull()
        if (asInt != null) {
            if (asInt in 1900..2099) return null
            if (asInt in 1..199) return asInt
            return null
        }
        if (allowRoman) {
            val isUpperOrMixedRoman = core.all { it in "IVXivx" }
            if (isUpperOrMixedRoman) {
                val low = core.lowercase(Locale.ROOT)
                val roman = ROMAN_MAP[low]
                if (roman != null) {
                    if (low == "i" && core != "I") return null
                    return roman
                }
            }
        }
        return null
    }

    private fun buildSafeQueryStem(clean: String, maxWords: Int, maxChars: Int): String {
        val trimmed = trimEdgePunctuation(clean)
        if (trimmed.isEmpty()) return ""
        val words = splitWhitespace(trimmed)
        val joined = if (words.size <= maxWords) trimmed else words.take(maxWords).joinToString(" ")
        return if (joined.length <= maxChars) joined else joined.substring(0, maxChars).trim()
    }

    fun osaDistance(a: String, b: String, maxDist: Int = 64): Int {
        val n = min(a.length, 96)
        val m = min(b.length, 96)
        if (abs(n - m) > maxDist) return maxDist + 1
        if (n == 0) return m
        if (m == 0) return n

        var prev2 = IntArray(m + 1)
        var prev1 = IntArray(m + 1) { it }
        var curr = IntArray(m + 1)

        for (i in 1..n) {
            curr[0] = i
            var rowMin = i
            val ca = a[i - 1]
            for (j in 1..m) {
                val cb = b[j - 1]
                val cost = if (ca == cb) 0 else 1
                var best = min(min(prev1[j] + 1, curr[j - 1] + 1), prev1[j - 1] + cost)
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                    best = min(best, prev2[j - 2] + 1)
                }
                curr[j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }
        return prev1[m]
    }

    fun osaSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val maxLen = max(min(a.length, 96), min(b.length, 96))
        if (maxLen <= 0) return 0.0
        val dist = osaDistance(a, b, maxDist = maxLen)
        return (1.0 - dist.toDouble() / maxLen.toDouble()).coerceIn(0.0, 1.0)
    }

    fun extractLatinTitleCandidates(
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = ""
    ): List<String> {
        val sources = arrayOf(titleEnglish, titlePretty, fallbackTitle)
        val out = ArrayList<String>(4)
        val seenKeys = HashSet<String>(6)
        for (raw in sources) {
            if (raw.isBlank()) continue
            val cleaned = cleanRawTitleText(raw)
            if (cleaned.isEmpty()) continue
            var start = 0
            val len = cleaned.length
            while (start <= len) {
                val pipeIdx = cleaned.indexOf('|', start)
                val end = if (pipeIdx >= 0) pipeIdx else len
                if (end > start) {
                    val rawSeg = cleaned.substring(start, end)
                    val seg = trimEdgePunctuation(stripReleaseMarkers(rawSeg))
                    if (seg.isNotEmpty()) {
                        val key = normalizeKey(seg)
                        if (key.isNotEmpty() && seenKeys.add(key)) {
                            out.add(seg)
                            if (out.size >= 4) return out
                        }
                    }
                }
                if (pipeIdx < 0) break
                start = pipeIdx + 1
            }
        }
        return out
    }

    fun extractPreferredRomajiQueryStem(
        titleEnglish: String,
        titlePretty: String
    ): String {
        val candidates = extractLatinTitleCandidates(
            titlePretty = titlePretty,
            titleEnglish = titleEnglish
        )
        for (cand in candidates) {
            val (_, alnum) = countCjkAndAlnum(cand)
            if (alnum < 4) continue
            val series = extractSeriesStemAndPart(cand)
            if (series.alnumCount >= 4 && series.queryStem.isNotBlank()) {
                return series.queryStem
            }
            val version = extractVersionKey(cand)
            if (version.queryStem.isNotBlank()) {
                return version.queryStem
            }
        }
        return ""
    }

    fun extractBestParsedPart(
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = ""
    ): ParsedSeriesTitle? {
        var secondOrThirdFallback: ParsedSeriesTitle? = null
        if (titleJapanese.isNotBlank()) {
            val jpParsed = extractSeriesStemAndPart(titleJapanese)
            if (jpParsed.partKind == PartResolutionKind.EXPLICIT_NUMBER && jpParsed.partNumber != null) {
                return jpParsed
            }
            if (jpParsed.partKind == PartResolutionKind.SECOND_OR_THIRD) {
                secondOrThirdFallback = jpParsed
            }
        }
        val latinCandidates = extractLatinTitleCandidates(
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            fallbackTitle = fallbackTitle
        )
        for (cand in latinCandidates) {
            val parsed = extractSeriesStemAndPart(cand)
            if (parsed.partKind == PartResolutionKind.EXPLICIT_NUMBER && parsed.partNumber != null) {
                return parsed
            }
            if (parsed.partKind == PartResolutionKind.SECOND_OR_THIRD && secondOrThirdFallback == null) {
                secondOrThirdFallback = parsed
            }
        }
        return secondOrThirdFallback
    }

    fun extractBestPartNumber(
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = "",
        clusterHasThreePartSignal: Boolean = false
    ): Int? {
        val parsed = extractBestParsedPart(titleJapanese, titlePretty, titleEnglish, fallbackTitle)
            ?: return null
        return parsed.resolvePartNumber(clusterHasThreePartSignal)
    }

    fun clusterHasThreePartSignal(parsedTitles: Iterable<ParsedSeriesTitle>): Boolean {
        for (p in parsedTitles) {
            if (p.isMiddleKanjiMarker) return true
            if (p.partKind == PartResolutionKind.EXPLICIT_NUMBER) {
                val num = p.partNumber
                if (num != null && num in 3..90) return true
            }
        }
        return false
    }

    fun scoreSeriesStemPair(
        a: ParsedSeriesTitle?,
        c: ParsedSeriesTitle?,
        sameCreator: Boolean,
        sameParody: Boolean
    ): Double = scoreStemPair(a, c, sameCreator, sameParody)

    fun hasColorizedMarker(summary: GallerySummary): Boolean {
        for (t in summary.tags.forType(TagType.TAG)) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low == "full color") return true
        }
        val combined = "${summary.titleJapanese} ${summary.titleEnglish} ${summary.title}".lowercase(Locale.ROOT)
        return combined.contains("full color") ||
            combined.contains("colorized") ||
            combined.contains("フルカラー") ||
            combined.contains("カラー版")
    }

    fun extractPreferredSeriesQueryStems(
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String = ""
    ): Pair<ParsedSeriesTitle?, ParsedSeriesTitle?> {
        val jp = if (titleJapanese.isNotBlank()) {
            extractSeriesStemAndPart(titleJapanese).takeIf { it.cjkCount >= 2 || it.alnumCount >= 4 }
        } else null
        val latinCandidates = extractLatinTitleCandidates(
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            fallbackTitle = fallbackTitle
        )
        var en: ParsedSeriesTitle? = null
        for (cand in latinCandidates) {
            val parsed = extractSeriesStemAndPart(cand)
            if (parsed.cjkCount >= 2 || parsed.alnumCount >= 4) {
                en = parsed
                break
            }
        }
        return jp to en
    }

    fun looksLikeNumberedSeriesWork(detail: GalleryDetail): Boolean {
        if (extractBestPartNumber(detail.titleJapanese, detail.titlePretty, detail.titleEnglish) != null) {
            return true
        }
        for (t in detail.tags.forType(TagType.TAG)) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low == "multi-work series" || low == "story arc") {
                return true
            }
        }
        return false
    }

    fun isSameEditionTranslation(
        anchorJp: String,
        anchorPretty: String,
        anchorEng: String,
        anchorPages: Int,
        anchorPart: Int?,
        candJp: String,
        candPretty: String,
        candEng: String,
        candPages: Int,
        candPart: Int?,
        sameCreator: Boolean
    ): Boolean {
        if (anchorPart != null && candPart != null && anchorPart != candPart) {
            return false
        }
        val oneSidedPartConflict =
            (anchorPart != null && (anchorPart >= 2 || anchorPart == 0) && candPart == null) ||
                (candPart != null && (candPart >= 2 || candPart == 0) && anchorPart == null)
        if (oneSidedPartConflict) {
            return false
        }
        val aJpVer = extractVersionKey(anchorJp)
        val cJpVer = extractVersionKey(candJp)
        val jpExact = aJpVer.normalizedKey.isNotEmpty() &&
            aJpVer.normalizedKey == cJpVer.normalizedKey &&
            (min(aJpVer.cjkCount, cJpVer.cjkCount) >= 2 || min(aJpVer.alnumCount, cJpVer.alnumCount) >= 4)
        if (jpExact) {
            if (anchorPages <= 0 || candPages <= 0) return true
            val delta = abs(candPages - anchorPages)
            val refPages = max(anchorPages, candPages)
            if (delta <= max(8, refPages * 20 / 100)) return true
        }
        if (sameCreator) {
            val aLatin = extractLatinTitleCandidates(titlePretty = anchorPretty, titleEnglish = anchorEng)
            val cLatin = extractLatinTitleCandidates(titlePretty = candPretty, titleEnglish = candEng)
            var latinExact = false
            for (aRaw in aLatin) {
                val aVer = extractVersionKey(aRaw)
                if (aVer.normalizedKey.isEmpty() || (aVer.alnumCount < 4 && aVer.cjkCount < 2)) continue
                for (cRaw in cLatin) {
                    val cVer = extractVersionKey(cRaw)
                    if (cVer.normalizedKey.isEmpty() || (cVer.alnumCount < 4 && cVer.cjkCount < 2)) continue
                    val fullExact = aVer.normalizedKey == cVer.normalizedKey
                    val stemExact = aVer.stemWithoutPart.isNotEmpty() &&
                        aVer.stemWithoutPart == cVer.stemWithoutPart &&
                        anchorPart == candPart &&
                        (min(aVer.alnumCount, cVer.alnumCount) >= 5 || min(aVer.cjkCount, cVer.cjkCount) >= 2)
                    if (fullExact || stemExact) {
                        latinExact = true
                        break
                    }
                }
                if (latinExact) break
            }
            if (latinExact) {
                if (anchorPages <= 0 || candPages <= 0) return true
                val delta = abs(candPages - anchorPages)
                val refPages = max(anchorPages, candPages)
                if (delta <= max(8, refPages * 20 / 100)) return true
            }
        }
        return false
    }

    fun matchSeriesSibling(
        anchorTitleJp: String,
        anchorTitlePretty: String,
        anchorTitleEng: String,
        anchorPages: Int,
        anchorTags: Collection<Tag>?,
        candTitleJp: String,
        candTitlePretty: String,
        candTitleEng: String,
        candFallbackTitle: String,
        candPages: Int,
        candTags: Collection<Tag>?
    ): SeriesMatchResult {
        val (sameCreator, sameParody) = checkCreatorAndParodyOverlap(anchorTags, candTags)

        val aJp = if (anchorTitleJp.isNotBlank()) extractSeriesStemAndPart(anchorTitleJp) else null
        val aLatin = extractLatinTitleCandidates(
            titlePretty = anchorTitlePretty,
            titleEnglish = anchorTitleEng
        ).map { extractSeriesStemAndPart(it) }
        val cJp = if (candTitleJp.isNotBlank()) extractSeriesStemAndPart(candTitleJp) else null
        val cLatin = extractLatinTitleCandidates(
            titlePretty = candTitlePretty,
            titleEnglish = candTitleEng,
            fallbackTitle = candFallbackTitle
        ).map { extractSeriesStemAndPart(it) }

        val aBestPart = extractBestParsedPart(anchorTitleJp, anchorTitlePretty, anchorTitleEng)
        val cBestPart = extractBestParsedPart(candTitleJp, candTitlePretty, candTitleEng, candFallbackTitle)
        val anchorPart = aBestPart?.partNumber
        val candPart = cBestPart?.partNumber
        val anchorPartKind = aBestPart?.partKind ?: PartResolutionKind.NONE
        val candPartKind = cBestPart?.partKind ?: PartResolutionKind.NONE

        if (isSameEditionTranslation(
                anchorJp = anchorTitleJp,
                anchorPretty = anchorTitlePretty,
                anchorEng = anchorTitleEng,
                anchorPages = anchorPages,
                anchorPart = anchorPart,
                candJp = candTitleJp,
                candPretty = candTitlePretty,
                candEng = candTitleEng.ifBlank { candFallbackTitle },
                candPages = candPages,
                candPart = candPart,
                sameCreator = sameCreator
            )
        ) {
            return SeriesMatchResult(
                isSeries = false,
                anchorPart = anchorPart,
                candidatePart = candPart,
                anchorPartKind = anchorPartKind,
                candidatePartKind = candPartKind
            )
        }

        val jpStemScore = scoreStemPair(aJp, cJp, sameCreator, sameParody)
        var enStemScore = 0.0
        for (aEn in aLatin) {
            for (cEn in cLatin) {
                val sc = scoreStemPair(aEn, cEn, sameCreator, sameParody)
                if (sc > enStemScore) enStemScore = sc
            }
        }
        val bestStemScore = max(jpStemScore, enStemScore)
        if (bestStemScore <= 0.0) {
            return SeriesMatchResult(
                isSeries = false,
                anchorPart = anchorPart,
                candidatePart = candPart,
                anchorPartKind = anchorPartKind,
                candidatePartKind = candPartKind
            )
        }

        val differentParts = (anchorPart != null && candPart != null && anchorPart != candPart) ||
            (anchorPart == null && candPart != null) ||
            (anchorPart != null && candPart == null)
        val refPages = max(anchorPages, candPages)
        val distinctPageCount = anchorPages > 0 && candPages > 0 &&
            abs(candPages - anchorPages) > max(3, refPages * 8 / 100)

        if (!differentParts && !distinctPageCount) {
            return SeriesMatchResult(
                isSeries = false,
                anchorPart = anchorPart,
                candidatePart = candPart,
                anchorPartKind = anchorPartKind,
                candidatePartKind = candPartKind
            )
        }

        val bonus = if (differentParts) 0.15 else 0.0
        return SeriesMatchResult(
            isSeries = true,
            anchorPart = anchorPart,
            candidatePart = candPart,
            confidence = (bestStemScore + bonus).coerceAtMost(1.0),
            anchorPartKind = anchorPartKind,
            candidatePartKind = candPartKind
        )
    }

    private fun scoreStemPair(
        a: ParsedSeriesTitle?,
        c: ParsedSeriesTitle?,
        sameCreator: Boolean,
        sameParody: Boolean
    ): Double {
        if (a == null || c == null) return 0.0
        val sa = a.seriesStem
        val sc = c.seriesStem
        val minCjk = min(a.cjkCount, c.cjkCount)
        val minAlnum = min(a.alnumCount, c.alnumCount)
        val validMin = minCjk >= 2 || minAlnum >= 4
        if (!validMin) return 0.0

        val allowWithoutCreator = sameParody && (minCjk >= 4 || minAlnum >= 8)
        if (!sameCreator && !allowWithoutCreator) {
            if (sa == sc && (minCjk >= 6 || minAlnum >= 12) &&
                a.partNumber != null && c.partNumber != null && a.partNumber != c.partNumber
            ) {
                return 0.78
            }
            return 0.0
        }

        if (sa == sc) {
            if (sameCreator) return 0.92
            if (a.partNumber != null || c.partNumber != null) return 0.80
            return 0.0
        }

        val baseA = a.baseStemBeforeSubtitle.ifEmpty { sa }
        val baseC = c.baseStemBeforeSubtitle.ifEmpty { sc }
        if (baseA.isNotEmpty() && baseA == baseC) {
            val (bCjk, bAlnum) = countCjkAndAlnum(baseA)
            if (sameCreator) {
                if (bCjk >= 2 || bAlnum >= 4) {
                    return 0.88
                }
            } else if (sameParody && (bCjk >= 5 || bAlnum >= 10)) {
                return 0.76
            }
        }

        val minLen = min(sa.length, sc.length)
        val maxLen = max(sa.length, sc.length)
        val prefixAllowedCreator = sameCreator || (sameParody && (minCjk >= 5 || minAlnum >= 10))
        val prefixEnough = (sameCreator && (minCjk >= 3 || minAlnum >= 7)) || minCjk >= 5 || minAlnum >= 10
        val maxPrefixDelta = if (sameCreator) 28 else 14
        if (prefixAllowedCreator && prefixEnough && maxLen - minLen <= maxPrefixDelta && (sa.startsWith(sc) || sc.startsWith(sa))) {
            val longer = if (sa.length >= sc.length) sa else sc
            val boundaryOk = minCjk >= 3 || (minLen < longer.length && longer[minLen] == ' ')
            val ratioOk = (a.partNumber != null || c.partNumber != null) ||
                (maxLen > 0 && minLen.toDouble() / maxLen.toDouble() >= 0.65)
            if (boundaryOk && ratioOk) {
                return if (sameCreator) 0.84 else 0.72
            }
        }

        if (abs(sa.length - sc.length) <= 2 && (minCjk >= 4 || minLen >= 6)) {
            val allowedDist = if (minLen >= 10) 2 else 1
            val dist = osaDistance(sa, sc, maxDist = allowedDist)
            if (dist <= allowedDist) {
                return if (sameCreator) 0.82 - dist * 0.06 else 0.70 - dist * 0.06
            }
        }

        return 0.0
    }

    fun checkCreatorAndParodyOverlap(
        anchorTags: Collection<Tag>?,
        candTags: Collection<Tag>?
    ): Pair<Boolean, Boolean> {
        if (anchorTags.isNullOrEmpty() || candTags.isNullOrEmpty()) return false to false
        val aCreators = HashSet<String>(4)
        val aParodies = HashSet<String>(4)
        for (t in anchorTags) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low.isEmpty()) continue
            when (t.type) {
                TagType.ARTIST, TagType.GROUP -> aCreators.add(low)
                TagType.PARODY -> if (low != "original") aParodies.add(low)
                else -> Unit
            }
        }
        var sameCreator = false
        var sameParody = false
        for (t in candTags) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low.isEmpty()) continue
            when (t.type) {
                TagType.ARTIST, TagType.GROUP -> if (low in aCreators) sameCreator = true
                TagType.PARODY -> if (low in aParodies) sameParody = true
                else -> Unit
            }
            if (sameCreator && sameParody) break
        }
        return sameCreator to sameParody
    }

    fun isSameEditionTranslation(
        anchor: GalleryDetail,
        candidate: GallerySummary
    ): Boolean {
        val (sameCreator, _) = checkCreatorAndParodyOverlap(anchor.tags.allTags, candidate.tags.allTags)
        val anchorPart = extractBestPartNumber(anchor.titleJapanese, anchor.titlePretty, anchor.titleEnglish)
        val candPart = extractBestPartNumber(
            candidate.titleJapanese,
            candidate.titlePretty,
            candidate.titleEnglish,
            candidate.title
        )
        return isSameEditionTranslation(
            anchorJp = anchor.titleJapanese,
            anchorPretty = anchor.titlePretty,
            anchorEng = anchor.titleEnglish,
            anchorPages = anchor.pageCount.coerceAtLeast(anchor.pages.size),
            anchorPart = anchorPart,
            candJp = candidate.titleJapanese,
            candPretty = candidate.titlePretty.ifBlank { candidate.title },
            candEng = candidate.titleEnglish,
            candPages = candidate.pageCount,
            candPart = candPart,
            sameCreator = sameCreator
        )
    }

    fun matchSeriesSibling(
        anchor: GalleryDetail,
        candidate: GallerySummary
    ): SeriesMatchResult = matchSeriesSibling(
        anchorTitleJp = anchor.titleJapanese,
        anchorTitlePretty = anchor.titlePretty,
        anchorTitleEng = anchor.titleEnglish,
        anchorPages = anchor.pageCount.coerceAtLeast(anchor.pages.size),
        anchorTags = anchor.tags.allTags,
        candTitleJp = candidate.titleJapanese,
        candTitlePretty = candidate.titlePretty,
        candTitleEng = candidate.titleEnglish,
        candFallbackTitle = candidate.title,
        candPages = candidate.pageCount,
        candTags = candidate.tags.allTags
    )

    fun matchSeriesSiblingTitles(
        anchorTitle: String,
        anchorTags: Collection<Tag>?,
        candidateTitle: String,
        candidateTags: Collection<Tag>?
    ): SeriesMatchResult = matchSeriesSibling(
        anchorTitleJp = "",
        anchorTitlePretty = anchorTitle,
        anchorTitleEng = "",
        anchorPages = 0,
        anchorTags = anchorTags,
        candTitleJp = "",
        candTitlePretty = candidateTitle,
        candTitleEng = "",
        candFallbackTitle = candidateTitle,
        candPages = 0,
        candTags = candidateTags
    )

    fun hasUncensoredMarker(summary: GallerySummary): Boolean {
        for (t in summary.tags.forType(TagType.TAG)) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low == "uncensored" || low == "decensored") return true
        }
        val combined = "${summary.titleJapanese} ${summary.titleEnglish} ${summary.title}".lowercase(Locale.ROOT)
        return combined.contains("無修正") ||
            combined.contains("无修正") ||
            combined.contains("uncensored") ||
            combined.contains("decensored")
    }
}
