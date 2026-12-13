package com.kana.meta.core.util

import kotlin.concurrent.Volatile

object UrlUtils {
    const val ORIGINAL_HOST: String = "nhentai.net"

    @Volatile
    var configuredMirror: String = ORIGINAL_HOST

    fun baseHost(): String = configuredMirror.ifBlank { ORIGINAL_HOST }

    fun baseUrl(): String = "https://${baseHost()}/"

    fun apiBaseUrl(): String = "${baseUrl()}api/v2/"

    fun imageHost(): String = "i.${baseHost()}"

    fun thumbHost(): String = "t.${baseHost()}"

    fun normalizeImageHost(url: String?): String {
        if (url.isNullOrBlank()) return url.orEmpty()
        var out = url.trim()
        val host = baseHost()
        for (i in 1..4) {
            out = out.replace("://i$i.$host", "://${imageHost()}")
            out = out.replace("://t$i.$host", "://${thumbHost()}")
            if (host != ORIGINAL_HOST) {
                out = out.replace("://i$i.$ORIGINAL_HOST", "://${imageHost()}")
                out = out.replace("://t$i.$ORIGINAL_HOST", "://${thumbHost()}")
            }
        }
        return out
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
        val cleanPath = trimmed.removePrefix("/")
        val host = if (isFullPage) imageHost() else thumbHost()
        return "https://$host/$cleanPath"
    }

    fun unescapeUnicode(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'u' -> {
                        if (i + 5 < raw.length) {
                            val hex = raw.substring(i + 2, i + 6)
                            val parsed = hex.toIntOrNull(16)
                            if (parsed != null) {
                                sb.append(parsed.toChar())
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
