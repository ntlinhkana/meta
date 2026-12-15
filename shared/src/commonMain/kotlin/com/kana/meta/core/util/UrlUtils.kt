package com.kana.meta.core.util

import kotlin.concurrent.Volatile

object UrlUtils {
    const val ORIGINAL_HOST: String = "nhentai.net"

    private class HostCache(rawMirror: String) {
        val baseHost: String = rawMirror.ifBlank { ORIGINAL_HOST }
        val baseUrl: String = "https://$baseHost/"
        val apiBaseUrl: String = "${baseUrl}api/v2/"
        val imageHost: String = "i.$baseHost"
        val thumbHost: String = "t.$baseHost"
    }

    @Volatile
    private var hostCache: HostCache = HostCache(ORIGINAL_HOST)

    var configuredMirror: String
        get() = hostCache.baseHost
        set(value) {
            val normalized = value.ifBlank { ORIGINAL_HOST }
            if (hostCache.baseHost != normalized) {
                hostCache = HostCache(normalized)
            }
        }

    fun baseHost(): String = hostCache.baseHost

    fun baseUrl(): String = hostCache.baseUrl

    fun apiBaseUrl(): String = hostCache.apiBaseUrl

    fun imageHost(): String = hostCache.imageHost

    fun thumbHost(): String = hostCache.thumbHost

    fun normalizeImageHost(url: String?): String {
        if (url.isNullOrBlank()) return url.orEmpty()
        val out = url.trim()
        val cache = hostCache
        val host = cache.baseHost
        val checkOriginal = host != ORIGINAL_HOST
        val len = out.length
        var searchFrom = 0
        var sb: StringBuilder? = null
        var copyFrom = 0

        while (searchFrom < len) {
            val sep = out.indexOf("://", searchFrom)
            if (sep < 0) break
            val subIdx = sep + 3
            if (subIdx + 3 < len) {
                val kind = out[subIdx]
                val digit = out[subIdx + 1]
                if ((kind == 'i' || kind == 't') && digit in '1'..'4' && out[subIdx + 2] == '.') {
                    val hostStart = subIdx + 3
                    val matchedLen = when {
                        out.regionMatches(hostStart, host, 0, host.length) -> host.length
                        checkOriginal && out.regionMatches(hostStart, ORIGINAL_HOST, 0, ORIGINAL_HOST.length) -> ORIGINAL_HOST.length
                        else -> -1
                    }
                    if (matchedLen > 0) {
                        val replacement = if (kind == 'i') cache.imageHost else cache.thumbHost
                        if (sb == null) {
                            sb = StringBuilder(len)
                        }
                        sb.append(out, copyFrom, subIdx)
                        sb.append(replacement)
                        copyFrom = hostStart + matchedLen
                        searchFrom = copyFrom
                        continue
                    }
                }
            }
            searchFrom = subIdx
        }

        if (sb == null) return out
        sb.append(out, copyFrom, len)
        return sb.toString()
    }

    fun normalizeAvatarUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (trimmed.contains("blank.png", ignoreCase = true)) return null
        return when {
            trimmed.startsWith("https://") || trimmed.startsWith("http://") -> normalizeImageHost(trimmed)
            trimmed.startsWith("//") -> normalizeImageHost("https:$trimmed")
            trimmed.startsWith("/") -> normalizeImageHost("https://${imageHost()}$trimmed")
            else -> normalizeImageHost("https://${imageHost()}/$trimmed")
        }
    }

    fun resolveV2MediaUrl(path: String?, isFullPage: Boolean): String {
        if (path.isNullOrBlank()) return ""
        val trimmed = path.trim()
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            return normalizeImageHost(trimmed)
        }
        val cache = hostCache
        val host = if (isFullPage) cache.imageHost else cache.thumbHost
        val start = if (trimmed.startsWith('/')) 1 else 0
        return StringBuilder(9 + host.length + trimmed.length - start).apply {
            append("https://").append(host).append('/')
            append(trimmed, start, trimmed.length)
        }.toString()
    }

    fun unescapeUnicode(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val firstSlash = raw.indexOf('\\')
        if (firstSlash < 0) return raw
        val len = raw.length
        val sb = StringBuilder(len)
        sb.append(raw, 0, firstSlash)
        var i = firstSlash
        while (i < len) {
            val c = raw[i]
            if (c == '\\' && i + 1 < len) {
                when (val next = raw[i + 1]) {
                    'u' -> {
                        if (i + 5 < len) {
                            val h0 = hexVal(raw[i + 2])
                            val h1 = hexVal(raw[i + 3])
                            val h2 = hexVal(raw[i + 4])
                            val h3 = hexVal(raw[i + 5])
                            if (h0 >= 0 && h1 >= 0 && h2 >= 0 && h3 >= 0) {
                                sb.append(((h0 shl 12) or (h1 shl 8) or (h2 shl 4) or h3).toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append("\\u")
                        i += 2
                    }
                    'n' -> {
                        sb.append('\n')
                        i += 2
                    }
                    't' -> {
                        sb.append('\t')
                        i += 2
                    }
                    else -> {
                        sb.append(c).append(next)
                        i += 2
                    }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun hexVal(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    fun sanitizeFolderName(title: String, fallbackId: Int): String {
        val sb = StringBuilder(title.length.coerceAtMost(120))
        for (c in title) {
            val forbidden = c == '\\' || c == '/' || c == ':' || c == '*' || c == '?' ||
                c == '"' || c == '<' || c == '>' || c == '|' || c.code < 0x20 || c.code == 0x7F
            sb.append(if (forbidden) '_' else c)
        }
        val cleaned = sb.toString().trim().trimEnd('.').take(120)
        return cleaned.ifBlank { "gallery_$fallbackId" }
    }

    fun computePageCount(numPages: Int, total: Int, perPage: Int, currentPage: Int): Int {
        if (numPages > 0) return numPages
        if (total > 0 && perPage > 0) {
            return ((total + perPage - 1) / perPage).coerceAtLeast(currentPage.coerceAtLeast(1))
        }
        return currentPage.coerceAtLeast(1)
    }

    fun formatCompactNumber(count: Int): String = when {
        count >= 1_000_000 -> "${FormattingUtils.formatFixed1(count / 1_000_000.0)}M"
        count >= 100_000 -> "${count / 1_000}K"
        count >= 10_000 -> "${count / 1_000}k"
        count >= 1_000 -> "${FormattingUtils.formatFixed1(count / 1_000.0)}k"
        else -> count.coerceAtLeast(0).toString()
    }

    fun encodeQueryParam(value: String): String {
        val bytes = value.encodeToByteArray()
        val hex = "0123456789ABCDEF"
        val sb = StringBuilder(bytes.size + 16)
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            val unreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (unreserved) {
                sb.append(c.toChar())
            } else {
                sb.append('%')
                sb.append(hex[c ushr 4])
                sb.append(hex[c and 0x0F])
            }
        }
        return sb.toString()
    }
}
