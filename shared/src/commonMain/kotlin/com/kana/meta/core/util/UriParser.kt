package com.kana.meta.core.util

data class ParsedUri(
    val scheme: String?,
    val host: String?,
    val port: Int?,
    val rawPath: String?,
    val rawQuery: String?,
    val rawFragment: String?
)

object UriParser {
    fun parse(raw: String?): ParsedUri? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        for (c in trimmed) {
            if (c <= ' ' || c == '<' || c == '>' || c == '"' || c == '{' || c == '}' || c == '|' || c == '\\' || c == '^' || c == '`') {
                return null
            }
        }
        var rest = trimmed
        var fragment: String? = null
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) {
            fragment = rest.substring(hashIdx + 1)
            rest = rest.substring(0, hashIdx)
        }
        var query: String? = null
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) {
            query = rest.substring(qIdx + 1)
            rest = rest.substring(0, qIdx)
        }
        var scheme: String? = null
        val colonIdx = rest.indexOf(':')
        val slashIdx = rest.indexOf('/')
        if (colonIdx > 0 && (slashIdx < 0 || colonIdx < slashIdx)) {
            val candidate = rest.substring(0, colonIdx)
            if (isValidScheme(candidate)) {
                scheme = candidate
                rest = rest.substring(colonIdx + 1)
            } else {
                return null
            }
        }
        var host: String? = null
        var port: Int? = null
        val rawPath: String?
        if (rest.startsWith("//")) {
            val afterSlashes = rest.substring(2)
            val pathStart = afterSlashes.indexOf('/')
            val authority = if (pathStart >= 0) afterSlashes.substring(0, pathStart) else afterSlashes
            rawPath = if (pathStart >= 0) afterSlashes.substring(pathStart) else ""
            val atIdx = authority.lastIndexOf('@')
            val hostPort = if (atIdx >= 0) authority.substring(atIdx + 1) else authority
            if (hostPort.isEmpty()) {
                host = null
            } else if (hostPort.startsWith("[")) {
                val close = hostPort.indexOf(']')
                if (close < 0) return null
                host = hostPort.substring(0, close + 1)
                if (close + 1 < hostPort.length) {
                    if (hostPort[close + 1] != ':') return null
                    port = hostPort.substring(close + 2).toIntOrNull() ?: return null
                }
            } else {
                val portColon = hostPort.lastIndexOf(':')
                if (portColon >= 0) {
                    host = hostPort.substring(0, portColon).ifEmpty { null }
                    val portStr = hostPort.substring(portColon + 1)
                    if (portStr.isNotEmpty()) {
                        port = portStr.toIntOrNull() ?: return null
                    }
                } else {
                    host = hostPort
                }
            }
            if (host != null && !isValidHost(host)) {
                return null
            }
        } else {
            rawPath = rest
        }
        return ParsedUri(
            scheme = scheme,
            host = host,
            port = port,
            rawPath = rawPath,
            rawQuery = query,
            rawFragment = fragment
        )
    }

    fun decodeUrlComponent(raw: String, plusAsSpace: Boolean = true): String {
        val out = ByteArray(raw.length * 3)
        var outLen = 0
        var i = 0
        val n = raw.length
        while (i < n) {
            val c = raw[i]
            if (plusAsSpace && c == '+') {
                out[outLen++] = ' '.code.toByte()
                i++
            } else if (c == '%' && i + 2 < n) {
                val hi = hexVal(raw[i + 1])
                val lo = hexVal(raw[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out[outLen++] = ((hi shl 4) or lo).toByte()
                    i += 3
                } else {
                    out[outLen++] = '%'.code.toByte()
                    i++
                }
            } else if (c.code < 0x80) {
                out[outLen++] = c.code.toByte()
                i++
            } else {
                val bytes = c.toString().encodeToByteArray()
                for (b in bytes) {
                    out[outLen++] = b
                }
                i++
            }
        }
        return out.copyOf(outLen).decodeToString()
    }

    private fun isValidScheme(scheme: String): Boolean {
        if (scheme.isEmpty() || !scheme[0].isLetter()) return false
        for (i in 1 until scheme.length) {
            val c = scheme[i]
            if (!c.isLetterOrDigit() && c != '+' && c != '-' && c != '.') return false
        }
        return true
    }

    private fun isValidHost(host: String): Boolean {
        if (host.startsWith("[") && host.endsWith("]")) return host.length > 2
        if (host.startsWith(".") || host.endsWith(".") || host.contains("..")) return false
        for (c in host) {
            if (!c.isLetterOrDigit() && c != '-' && c != '.' && c != '_') return false
        }
        return true
    }

    private fun hexVal(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}
