package com.kana.meta.core.util

import java.util.Locale

object UrlUtils {
    const val ORIGINAL_HOST: String = "nhentai.net"

    private fun isUnsafeFolderChar(c: Char): Boolean {
        val code = c.code
        return code in 0x00..0x1F ||
            code == 0x7F ||
            c == '\\' || c == '/' || c == ':' || c == '*' ||
            c == '?' || c == '"' || c == '<' || c == '>' || c == '|'
    }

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
            val trimmed = value.trim()
            val valid = trimmed.isNotEmpty() &&
                trimmed.length <= 253 &&
                !trimmed.startsWith('.') &&
                !trimmed.endsWith('.') &&
                trimmed.all { ch ->
                    (ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '.' || ch == '-'
                }
            val normalized = if (valid) trimmed.lowercase(Locale.ROOT) else ORIGINAL_HOST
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

    private val RESERVED_DEVICE_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )

    private const val MAX_FOLDER_UTF8_BYTES: Int = 160

    fun sanitizeFolderName(title: String, fallbackId: Int): String {
        val len = title.length
        val sb = StringBuilder(len)
        for (i in 0 until len) {
            val c = title[i]
            sb.append(if (isUnsafeFolderChar(c)) '_' else c)
        }
        val stripped = sb.toString()
            .trimStart { it <= ' ' || it == '.' }
            .trimEnd { it <= ' ' || it == '.' }
        if (stripped.isEmpty()) return "gallery_$fallbackId"

        val bounded = StringBuilder(stripped.length.coerceAtMost(MAX_FOLDER_UTF8_BYTES))
        var utf8Bytes = 0
        var i = 0
        while (i < stripped.length) {
            val cp = stripped.codePointAt(i)
            val charCount = Character.charCount(cp)
            val cpBytes = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (utf8Bytes + cpBytes > MAX_FOLDER_UTF8_BYTES) break
            bounded.appendCodePoint(cp)
            utf8Bytes += cpBytes
            i += charCount
        }
        val cleaned = bounded.toString()
            .trimStart { it <= ' ' || it == '.' }
            .trimEnd { it <= ' ' || it == '.' }
        if (cleaned.isBlank()) return "gallery_$fallbackId"
        val baseUpper = cleaned.substringBefore('.').uppercase(Locale.ROOT)
        if (baseUpper in RESERVED_DEVICE_NAMES) {
            return "${cleaned}_$fallbackId"
        }
        return cleaned
    }

    fun computePageCount(numPages: Int, total: Int, perPage: Int, currentPage: Int): Int {
        if (numPages > 0) return numPages
        if (total > 0 && perPage > 0) {
            return ((total + perPage - 1) / perPage).coerceAtLeast(currentPage.coerceAtLeast(1))
        }
        return currentPage.coerceAtLeast(1)
    }

    fun formatCompactNumber(count: Int): String = when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000f)
        count >= 100_000 -> String.format(Locale.US, "%dK", count / 1_000)
        count >= 10_000 -> String.format(Locale.US, "%dk", count / 1_000)
        count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000f)
        else -> count.coerceAtLeast(0).toString()
    }
}
