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

    data class DecodedHeader(
        val format: Format,
        val declaredCount: Int,
        val coverUrl: String,
        val thumbnailUrl: String,
        val summaryJson: String? = null,
        val needsApiRefresh: Boolean = false
    )

    fun detectFormat(raw: String?): Format {
        if (raw.isNullOrBlank()) return Format.EMPTY
        if (raw.startsWith(FAVORITE_SUMMARY_PREFIX)) return Format.FAVORITE_SUMMARY_JSON
        val parts = raw.split(';')
        if (parts.size >= 2 && (parts[1].startsWith("http://") || parts[1].startsWith("https://"))) {
            return Format.LEGACY_ABSOLUTE_URL
        }
        if (raw.contains(';') && raw.contains('/')) {
            return Format.V2_RELATIVE
        }
        return Format.PRE_V2_COMPACT
    }

    fun encodeV2Relative(coverUrl: String, thumbnailUrl: String, pages: List<Page>): String {
        val sb = StringBuilder()
        sb.append(pages.size).append(';')
        sb.append(extractRelativeTail(coverUrl)).append(';')
        sb.append(extractRelativeTail(thumbnailUrl)).append(';')
        for (page in pages) {
            sb.append(extractRelativeTail(page.imageUrl)).append(';')
        }
        return sb.toString()
    }

    fun decodeHeaderOnly(raw: String?, mediaId: Int): DecodedHeader {
        if (raw.isNullOrBlank()) {
            return DecodedHeader(Format.EMPTY, 0, "", "", needsApiRefresh = true)
        }
        if (raw.startsWith(FAVORITE_SUMMARY_PREFIX)) {
            return DecodedHeader(
                format = Format.FAVORITE_SUMMARY_JSON,
                declaredCount = 0,
                coverUrl = "",
                thumbnailUrl = "",
                summaryJson = raw.removePrefix(FAVORITE_SUMMARY_PREFIX),
                needsApiRefresh = true
            )
        }
        val firstSep = raw.indexOf(';')
        if (firstSep < 0) {
            return DecodedHeader(Format.PRE_V2_COMPACT, 0, "", "", needsApiRefresh = true)
        }
        val declared = raw.substring(0, firstSep).toIntOrNull() ?: 0
        var start1 = firstSep + 1
        while (start1 < raw.length && raw[start1] == ';') start1++
        if (start1 >= raw.length) {
            return DecodedHeader(Format.PRE_V2_COMPACT, declared, "", "", needsApiRefresh = true)
        }
        val end1 = raw.indexOf(';', start1).let { if (it < 0) raw.length else it }
        val tok1 = raw.substring(start1, end1)
        val isLegacyAbs = tok1.startsWith("http://") || tok1.startsWith("https://")
        if (!isLegacyAbs && !raw.contains('/')) {
            return DecodedHeader(Format.PRE_V2_COMPACT, 0, "", "", needsApiRefresh = true)
        }
        val format = if (isLegacyAbs) Format.LEGACY_ABSOLUTE_URL else Format.V2_RELATIVE

        var start2 = if (end1 < raw.length) end1 + 1 else raw.length
        while (start2 < raw.length && raw[start2] == ';') start2++
        if (start2 >= raw.length) {
            return DecodedHeader(format, declared, "", "", needsApiRefresh = true)
        }
        val end2 = raw.indexOf(';', start2).let { if (it < 0) raw.length else it }
        val tok2 = raw.substring(start2, end2)

        return if (isLegacyAbs) {
            DecodedHeader(
                format = Format.LEGACY_ABSOLUTE_URL,
                declaredCount = declared,
                coverUrl = UrlUtils.normalizeImageHost(tok1),
                thumbnailUrl = UrlUtils.normalizeImageHost(tok2),
                needsApiRefresh = false
            )
        } else {
            val thumbBase = "https://${UrlUtils.thumbHost()}/galleries/$mediaId"
            DecodedHeader(
                format = Format.V2_RELATIVE,
                declaredCount = declared,
                coverUrl = "$thumbBase${ensureLeadingSlash(tok1)}",
                thumbnailUrl = "$thumbBase${ensureLeadingSlash(tok2)}",
                needsApiRefresh = false
            )
        }
    }

    fun decode(raw: String?, mediaId: Int): DecodedPages {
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
                summaryJson = raw.removePrefix(FAVORITE_SUMMARY_PREFIX),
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

        val parts = raw.split(';').filter { it.isNotEmpty() }
        val declared = parts.firstOrNull()?.toIntOrNull() ?: 0
        if (parts.size < 3) {
            return DecodedPages(format, declared, "", "", emptyList(), needsApiRefresh = true)
        }

        return if (format == Format.LEGACY_ABSOLUTE_URL) {
            val cover = UrlUtils.normalizeImageHost(parts[1])
            val thumb = UrlUtils.normalizeImageHost(parts[2])
            val pages = parts.drop(3).mapIndexed { idx, token ->
                val url = UrlUtils.normalizeImageHost(token)
                Page(index = idx, imageUrl = url, thumbUrl = url)
            }
            DecodedPages(
                format = Format.LEGACY_ABSOLUTE_URL,
                declaredCount = declared.coerceAtLeast(pages.size),
                coverUrl = cover,
                thumbnailUrl = thumb,
                pages = pages,
                needsApiRefresh = false
            )
        } else {
            val thumbBase = "https://${UrlUtils.thumbHost()}/galleries/$mediaId"
            val imgBase = "https://${UrlUtils.imageHost()}/galleries/$mediaId"
            val coverTail = ensureLeadingSlash(parts[1])
            val thumbTail = ensureLeadingSlash(parts[2])
            val cover = "$thumbBase$coverTail"
            val thumb = "$thumbBase$thumbTail"
            val pages = parts.drop(3).mapIndexed { idx, token ->
                val pageTail = ensureLeadingSlash(token)
                val fullUrl = "$imgBase$pageTail"
                val pageThumb = buildPageThumbUrl(thumbBase, pageTail, idx + 1)
                Page(index = idx, imageUrl = fullUrl, thumbUrl = pageThumb)
            }
            DecodedPages(
                format = Format.V2_RELATIVE,
                declaredCount = declared.coerceAtLeast(pages.size),
                coverUrl = cover,
                thumbnailUrl = thumb,
                pages = pages,
                needsApiRefresh = false
            )
        }
    }

    private fun extractRelativeTail(urlOrPath: String): String {
        val trimmed = urlOrPath.trim()
        if (trimmed.isEmpty()) return "/cover.jpg"
        val slash = trimmed.lastIndexOf('/')
        return if (slash >= 0) trimmed.substring(slash) else "/$trimmed"
    }

    private fun ensureLeadingSlash(token: String): String {
        val trimmed = token.trim()
        return if (trimmed.startsWith('/')) trimmed else "/$trimmed"
    }

    private fun buildPageThumbUrl(thumbBase: String, pageTail: String, oneBasedPage: Int): String {
        val dot = pageTail.indexOf('.')
        if (dot <= 1) return "$thumbBase/${oneBasedPage}t.jpg"
        val extSuffix = pageTail.substring(dot)
        val stem = pageTail.substring(1, dot)
        return "$thumbBase/${stem}t$extSuffix"
    }
}
