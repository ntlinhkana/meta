package com.kana.meta.core.policy

import com.kana.meta.core.model.Page
import com.kana.meta.core.util.UrlUtils

object GalleryPagesCodec {
    const val FAVORITE_SUMMARY_PREFIX: String = "favorite-summary:"

    enum class Format {
        V2_RELATIVE,
        FAVORITE_SUMMARY_JSON,
        LEGACY_ABSOLUTE_URL,
        PRE_V2_COMPACT,
        EMPTY
    }

    data class DecodedPages(
        val format: Format,
        val declaredCount: Int,
        val coverUrl: String,
        val thumbnailUrl: String,
        val pages: List<Page>,
        val summaryJson: String? = null,
        val needsApiRefresh: Boolean = false
    )

    fun detectFormat(raw: String?): Format {
        if (raw.isNullOrBlank()) return Format.EMPTY
        if (raw.startsWith(FAVORITE_SUMMARY_PREFIX)) return Format.FAVORITE_SUMMARY_JSON
        val firstSemi = raw.indexOf(';')
        if (firstSemi >= 0) {
            val afterFirst = firstSemi + 1
            if (raw.startsWith("http://", afterFirst) || raw.startsWith("https://", afterFirst)) {
                return Format.LEGACY_ABSOLUTE_URL
            }
            if (raw.indexOf('/') >= 0) {
                return Format.V2_RELATIVE
            }
        }
        return Format.PRE_V2_COMPACT
    }

    fun encodeV2Relative(coverUrl: String, thumbnailUrl: String, pages: List<Page>): String {
        val sb = StringBuilder(48 + pages.size * 12)
        sb.append(pages.size).append(';')
        appendRelativeTail(sb, coverUrl)
        sb.append(';')
        appendRelativeTail(sb, thumbnailUrl)
        sb.append(';')
        for (i in pages.indices) {
            appendRelativeTail(sb, pages[i].imageUrl)
            sb.append(';')
        }
        return sb.toString()
    }

    fun decodeHeaderOnly(raw: String?, mediaId: Int): DecodedPages {
        return decodeInternal(raw = raw, mediaId = mediaId, includePages = false)
    }

    fun decode(raw: String?, mediaId: Int): DecodedPages {
        return decodeInternal(raw = raw, mediaId = mediaId, includePages = true)
    }

    private fun decodeInternal(raw: String?, mediaId: Int, includePages: Boolean): DecodedPages {
        val format = detectFormat(raw)
        if (raw.isNullOrBlank() || format == Format.EMPTY) {
            return DecodedPages(Format.EMPTY, 0, "", "", emptyList(), needsApiRefresh = true)
        }
        if (format == Format.FAVORITE_SUMMARY_JSON) {
            return DecodedPages(
                format = Format.FAVORITE_SUMMARY_JSON,
                declaredCount = 0,
                coverUrl = "",
                thumbnailUrl = "",
                pages = emptyList(),
                summaryJson = raw.substring(FAVORITE_SUMMARY_PREFIX.length),
                needsApiRefresh = true
            )
        }
        if (format == Format.PRE_V2_COMPACT) {
            return DecodedPages(
                format = Format.PRE_V2_COMPACT,
                declaredCount = 0,
                coverUrl = "",
                thumbnailUrl = "",
                pages = emptyList(),
                needsApiRefresh = true
            )
        }

        val len = raw.length
        var pos = 0
        var tokenIndex = 0
        var declared = 0
        var rawCover: String? = null
        var rawThumb: String? = null
        var pagesStartPos = len

        while (pos < len && tokenIndex < 3) {
            val nextSemi = raw.indexOf(';', pos)
            val end = if (nextSemi >= 0) nextSemi else len
            if (end > pos) {
                when (tokenIndex) {
                    0 -> declared = parseNonNegativeInt(raw, pos, end)
                    1 -> rawCover = raw.substring(pos, end)
                    2 -> rawThumb = raw.substring(pos, end)
                }
                tokenIndex++
                if (tokenIndex == 3) {
                    pagesStartPos = if (nextSemi >= 0) nextSemi + 1 else len
                    break
                }
            }
            if (nextSemi < 0) break
            pos = nextSemi + 1
        }

        if (tokenIndex < 3 || rawCover == null || rawThumb == null) {
            return DecodedPages(format, declared, "", "", emptyList(), needsApiRefresh = true)
        }

        if (format == Format.LEGACY_ABSOLUTE_URL) {
            val cover = UrlUtils.normalizeImageHost(rawCover)
            val thumb = UrlUtils.normalizeImageHost(rawThumb)
            if (!includePages) {
                val count = if (declared > 0) declared else countRemainingTokens(raw, pagesStartPos)
                return DecodedPages(
                    format = Format.LEGACY_ABSOLUTE_URL,
                    declaredCount = count,
                    coverUrl = cover,
                    thumbnailUrl = thumb,
                    pages = emptyList(),
                    needsApiRefresh = false
                )
            }
            val pages = ArrayList<Page>(declared.coerceAtLeast(8))
            var pPos = pagesStartPos
            var idx = 0
            while (pPos < len) {
                val nextSemi = raw.indexOf(';', pPos)
                val end = if (nextSemi >= 0) nextSemi else len
                if (end > pPos) {
                    val url = UrlUtils.normalizeImageHost(raw.substring(pPos, end))
                    pages.add(Page(index = idx, imageUrl = url, thumbUrl = url))
                    idx++
                }
                if (nextSemi < 0) break
                pPos = nextSemi + 1
            }
            return DecodedPages(
                format = Format.LEGACY_ABSOLUTE_URL,
                declaredCount = declared.coerceAtLeast(pages.size),
                coverUrl = cover,
                thumbnailUrl = thumb,
                pages = pages,
                needsApiRefresh = false
            )
        } else {
            val thumbBase = "https://${UrlUtils.thumbHost()}/galleries/$mediaId"
            val cover = appendBaseAndTail(thumbBase, rawCover)
            val thumb = appendBaseAndTail(thumbBase, rawThumb)
            if (!includePages) {
                val count = if (declared > 0) declared else countRemainingTokens(raw, pagesStartPos)
                return DecodedPages(
                    format = Format.V2_RELATIVE,
                    declaredCount = count,
                    coverUrl = cover,
                    thumbnailUrl = thumb,
                    pages = emptyList(),
                    needsApiRefresh = false
                )
            }
            val imgBase = "https://${UrlUtils.imageHost()}/galleries/$mediaId"
            val pages = ArrayList<Page>(declared.coerceAtLeast(8))
            var pPos = pagesStartPos
            var idx = 0
            while (pPos < len) {
                val nextSemi = raw.indexOf(';', pPos)
                val end = if (nextSemi >= 0) nextSemi else len
                if (end > pPos) {
                    var tStart = pPos
                    var tEnd = end
                    while (tStart < tEnd && raw[tStart] <= ' ') tStart++
                    while (tEnd > tStart && raw[tEnd - 1] <= ' ') tEnd--
                    if (tEnd > tStart) {
                        val normalizedTail = normalizeRelativePageTail(raw, tStart, tEnd)
                        val fullUrl = StringBuilder(imgBase.length + normalizedTail.length).apply {
                            append(imgBase)
                            append(normalizedTail)
                        }.toString()
                        val pageThumb = buildPageThumbUrl(
                            thumbBase = thumbBase,
                            raw = normalizedTail,
                            tStart = 0,
                            tEnd = normalizedTail.length,
                            hasLeadingSlash = true,
                            oneBasedPage = idx + 1
                        )
                        pages.add(Page(index = idx, imageUrl = fullUrl, thumbUrl = pageThumb))
                        idx++
                    }
                }
                if (nextSemi < 0) break
                pPos = nextSemi + 1
            }
            return DecodedPages(
                format = Format.V2_RELATIVE,
                declaredCount = declared.coerceAtLeast(pages.size),
                coverUrl = cover,
                thumbnailUrl = thumb,
                pages = pages,
                needsApiRefresh = false
            )
        }
    }

    private fun countRemainingTokens(raw: String, startPos: Int): Int {
        val len = raw.length
        var pos = startPos
        var count = 0
        while (pos < len) {
            val nextSemi = raw.indexOf(';', pos)
            val end = if (nextSemi >= 0) nextSemi else len
            if (end > pos) count++
            if (nextSemi < 0) break
            pos = nextSemi + 1
        }
        return count
    }

    private fun parseNonNegativeInt(raw: String, start: Int, end: Int): Int {
        var s = start
        var e = end
        while (s < e && raw[s] <= ' ') s++
        while (e > s && raw[e - 1] <= ' ') e--
        if (s >= e) return 0
        var acc = 0L
        for (i in s until e) {
            val d = raw[i] - '0'
            if (d !in 0..9) return 0
            acc = acc * 10L + d
            if (acc > Int.MAX_VALUE) return 0
        }
        return acc.toInt()
    }

    private fun appendRelativeTail(sb: StringBuilder, urlOrPath: String) {
        var s = 0
        var e = urlOrPath.length
        while (s < e && urlOrPath[s] <= ' ') s++
        while (e > s && urlOrPath[e - 1] <= ' ') e--
        if (s >= e) {
            sb.append("/cover.jpg")
            return
        }
        var slash = -1
        for (i in e - 1 downTo s) {
            if (urlOrPath[i] == '/' || urlOrPath[i] == '\\') {
                slash = i
                break
            }
        }
        val nameStart = if (slash >= s) slash + 1 else s
        sb.append(normalizeRelativePageTail(urlOrPath, nameStart, e))
    }

    private fun normalizeRelativePageTail(src: String, start: Int, end: Int): String {
        var s = start
        if (s < end && (src[s] == '/' || src[s] == '\\')) {
            s++
        }
        if (s >= end) return "/cover.jpg"
        var dot = -1
        for (i in end - 1 downTo s) {
            if (src[i] == '.') {
                dot = i
                break
            }
        }
        if (dot > s) {
            var allDigits = true
            for (i in s until dot) {
                if (src[i] !in '0'..'9') {
                    allDigits = false
                    break
                }
            }
            if (allDigits) {
                var trimmedStart = s
                while (trimmedStart < dot - 1 && src[trimmedStart] == '0') {
                    trimmedStart++
                }
                return buildString((end - trimmedStart) + 1) {
                    append('/')
                    append(src, trimmedStart, end)
                }
            }
        }
        return buildString((end - s) + 1) {
            append('/')
            append(src, s, end)
        }
    }

    private fun appendBaseAndTail(base: String, token: String): String {
        var s = 0
        var e = token.length
        while (s < e && token[s] <= ' ') s++
        while (e > s && token[e - 1] <= ' ') e--
        val hasSlash = s < e && token[s] == '/'
        return StringBuilder(base.length + (e - s) + if (hasSlash) 0 else 1).apply {
            append(base)
            if (!hasSlash) append('/')
            append(token, s, e)
        }.toString()
    }

    private fun buildPageThumbUrl(
        thumbBase: String,
        raw: String,
        tStart: Int,
        tEnd: Int,
        hasLeadingSlash: Boolean,
        oneBasedPage: Int
    ): String {
        val stemStart = if (hasLeadingSlash) tStart + 1 else tStart
        var dot = -1
        for (i in stemStart until tEnd) {
            if (raw[i] == '.') {
                dot = i
                break
            }
        }
        if (dot <= stemStart) {
            return StringBuilder(thumbBase.length + 14).apply {
                append(thumbBase).append('/').append(oneBasedPage).append("t.jpg")
            }.toString()
        }
        return StringBuilder(thumbBase.length + (tEnd - stemStart) + 2).apply {
            append(thumbBase)
            append('/')
            append(raw, stemStart, dot)
            append('t')
            append(raw, dot, tEnd)
        }.toString()
    }
}
