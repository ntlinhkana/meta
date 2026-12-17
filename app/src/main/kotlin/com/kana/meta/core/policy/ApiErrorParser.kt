package com.kana.meta.core.policy

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.net.ssl.SSLException
import kotlin.math.ceil

object ApiErrorParser {

    private val LIVE_DETAIL_FIELD_REGEX = Regex("""^(?:body|query|path)\s*->\s*([^:]+):\s*(.+)$""")

    fun parseRetryAfterSeconds(header: String?): Int? {
        return parseRetryAfterSeconds(header, System.currentTimeMillis())
    }

    fun parseRetryAfterSeconds(header: String?, nowEpochMs: Long): Int? {
        val trimmed = header?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        trimmed.toIntOrNull()?.let { secs ->
            return secs.takeIf { it > 0 }
        }
        trimmed.toDoubleOrNull()?.let { secs ->
            if (!secs.isFinite() || secs <= 0.0) return null
            val rounded = ceil(secs)
            if (rounded > Int.MAX_VALUE.toDouble()) return Int.MAX_VALUE
            return rounded.toInt().coerceAtLeast(1)
        }
        val targetMillis = runCatching {
            ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        val deltaMs = targetMillis - nowEpochMs
        if (deltaMs <= 0L) return null
        val deltaSeconds = (deltaMs + 999L) / 1000L
        return deltaSeconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
    }

    fun parseCommentCount(rawBody: String): Int {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return 0
        trimmed.toIntOrNull()?.let { return it.coerceAtLeast(0) }
        return runCatching {
            val obj = JSONObject(trimmed)
            val parsed = if (obj.has("count")) obj.optInt("count", 0) else obj.optInt("total", 0)
            parsed.coerceAtLeast(0)
        }.getOrDefault(0)
    }

    fun isCloudflareManagedChallenge(
        statusCode: Int,
        contentType: String?,
        cfMitigatedHeader: String?,
        bodyPreview: String?
    ): Boolean {
        if (cfMitigatedHeader?.trim()?.equals("challenge", ignoreCase = true) == true) {
            return true
        }
        if (statusCode != 403 && statusCode != 503) return false
        if (contentType != null && contentType.contains("application/json", ignoreCase = true)) {
            return false
        }
        val preview = bodyPreview.orEmpty()
        var firstNonWs = 0
        while (firstNonWs < preview.length && preview[firstNonWs].isWhitespace()) {
            firstNonWs++
        }
        if (firstNonWs < preview.length && (preview[firstNonWs] == '{' || preview[firstNonWs] == '[')) {
            return false
        }
        val lower = preview.take(4096).lowercase(Locale.ROOT)
        return lower.contains("just a moment") ||
            lower.contains("cf-challenge") ||
            lower.contains("/cdn-cgi/challenge-platform/") ||
            lower.contains("attention required! | cloudflare")
    }

    fun parseHttpError(
        statusCode: Int,
        contentType: String?,
        cfMitigatedHeader: String?,
        retryAfterHeader: String?,
        body: String?
    ): MetaApiError {
        val rawBody = body.orEmpty()
        if (isCloudflareManagedChallenge(statusCode, contentType, cfMitigatedHeader, rawBody)) {
            return MetaApiError.CloudflareChallenge()
        }

        val json = tryParseJsonObject(rawBody)
        val serverErrorText = json?.optString("error")?.trim().orEmpty()

        return when (statusCode) {
            400 -> parseBadRequestOrValidation(json, serverErrorText)
            401 -> MetaApiError.Unauthorized(
                serverErrorText.ifBlank { "Authentication required. Please sign in again." }
            )
            403 -> parseForbidden(json, serverErrorText)
            409 -> MetaApiError.Conflict(
                serverErrorText.ifBlank { "This username or email is already registered." }
            )
            422 -> parseFastApi422(json, serverErrorText)
            429 -> {
                val secs = parseRetryAfterSeconds(retryAfterHeader)
                val baseMsg = serverErrorText.ifBlank { "Rate limit exceeded" }
                val userMsg = if (secs != null && secs > 0) {
                    "$baseMsg — please wait ${formatWaitDuration(secs)} and try again."
                } else {
                    "$baseMsg — please wait a moment and try again."
                }
                MetaApiError.RateLimited(userMessage = userMsg, retryAfterSeconds = secs)
            }
            503 -> {
                if (json != null && serverErrorText.isNotBlank()) {
                    MetaApiError.FeatureDisabled(serverErrorText)
                } else {
                    MetaApiError.ServerError(
                        statusCode = 503,
                        userMessage = "Service temporarily unavailable (HTTP 503)."
                    )
                }
            }
            else -> MetaApiError.ServerError(
                statusCode = statusCode,
                userMessage = serverErrorText.ifBlank { "Request failed with HTTP $statusCode." }
            )
        }
    }

    fun classifyThrowable(error: Throwable, fallback: String): MetaApiError {
        if (error is MetaApiException) {
            return error.apiError
        }
        val root = unwrapCause(error)
        return when (root) {
            is UnknownHostException -> MetaApiError.NetworkTransport(
                "Unable to resolve nhentai.net. Check your internet connection or DNS."
            )
            is SocketTimeoutException -> MetaApiError.NetworkTransport(
                "Connection to nhentai timed out. Please try again."
            )
            is SSLException -> MetaApiError.NetworkTransport(
                "Secure connection to nhentai failed. Check your network or VPN."
            )
            is ConnectException, is SocketException -> MetaApiError.NetworkTransport(
                "Unable to reach nhentai (connection reset or refused). Check your connection or VPN."
            )
            is IOException -> MetaApiError.NetworkTransport(
                root.message?.takeIf { it.isNotBlank() } ?: fallback
            )
            else -> MetaApiError.NetworkTransport(
                error.message?.takeIf { it.isNotBlank() } ?: fallback
            )
        }
    }

    fun friendlyMessage(error: Throwable, fallback: String): String {
        if (error is MetaApiException) {
            return error.apiError.userMessage
        }
        return error.message?.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun parseBadRequestOrValidation(json: JSONObject?, serverErrorText: String): MetaApiError {
        val detailsArr = json?.optJSONArray("details")
        if (detailsArr != null && detailsArr.length() > 0) {
            val rawDetails = ArrayList<String>(detailsArr.length())
            val fieldErrors = LinkedHashMap<String, String>()
            for (i in 0 until detailsArr.length()) {
                val entry = detailsArr.optString(i).trim()
                if (entry.isEmpty()) continue
                rawDetails.add(entry)
                val match = LIVE_DETAIL_FIELD_REGEX.matchEntire(entry)
                if (match != null) {
                    val fieldPath = match.groupValues[1].trim()
                    val leafField = fieldPath.substringAfterLast("->").trim()
                    val msg = match.groupValues[2].trim()
                    if (leafField.isNotEmpty() && msg.isNotEmpty() && !fieldErrors.containsKey(leafField)) {
                        fieldErrors[leafField] = msg
                    }
                }
            }
            val summary = if (rawDetails.size == 1) {
                fieldErrors.values.firstOrNull() ?: rawDetails.first()
            } else {
                serverErrorText.ifBlank { "Please check the highlighted fields." }
            }
            return MetaApiError.ValidationError(
                userMessage = summary,
                fieldErrors = fieldErrors,
                rawDetails = rawDetails
            )
        }
        return MetaApiError.BadRequest(
            serverErrorText.ifBlank { "Invalid request (HTTP 400)." }
        )
    }

    private fun parseForbidden(json: JSONObject?, serverErrorText: String): MetaApiError {
        if (json != null) {
            val captchaRequired = json.optBoolean("captcha_required", false)
            val publicKey = json.optString("captcha_public_key").trim()
            if (captchaRequired && publicKey.isNotEmpty()) {
                return MetaApiError.ForbiddenCaptcha(
                    userMessage = serverErrorText.ifBlank { "Verification required to complete this action." },
                    captchaPublicKey = publicKey
                )
            }
        }
        return MetaApiError.ForbiddenBusiness(
            serverErrorText.ifBlank { "This action is not permitted for your account (HTTP 403)." }
        )
    }

    private fun parseFastApi422(json: JSONObject?, serverErrorText: String): MetaApiError {
        val detailArr = json?.optJSONArray("detail") ?: JSONArray()
        val rawDetails = ArrayList<String>(detailArr.length())
        val fieldErrors = LinkedHashMap<String, String>()
        for (i in 0 until detailArr.length()) {
            val item = detailArr.optJSONObject(i) ?: continue
            val msg = item.optString("msg").trim()
            val locArr = item.optJSONArray("loc")
            var fieldName = ""
            if (locArr != null && locArr.length() > 0) {
                fieldName = locArr.opt(locArr.length() - 1)?.toString()?.trim().orEmpty()
            }
            if (fieldName.isNotEmpty() && msg.isNotEmpty()) {
                rawDetails.add("$fieldName: $msg")
                if (!fieldErrors.containsKey(fieldName)) {
                    fieldErrors[fieldName] = msg
                }
            } else if (msg.isNotEmpty()) {
                rawDetails.add(msg)
            }
        }
        val summary = fieldErrors.values.firstOrNull()
            ?: rawDetails.firstOrNull()
            ?: serverErrorText.ifBlank { "Validation failed (HTTP 422)." }
        return MetaApiError.ValidationError(
            userMessage = summary,
            fieldErrors = fieldErrors,
            rawDetails = rawDetails
        )
    }

    private fun tryParseJsonObject(rawBody: String): JSONObject? {
        val trimmed = rawBody.trim()
        if (!trimmed.startsWith("{")) return null
        return runCatching { JSONObject(trimmed) }.getOrNull()
    }

    private fun formatWaitDuration(seconds: Int): String {
        return when {
            seconds >= 3600 -> "${(seconds + 1799) / 3600}h"
            seconds >= 60 -> "${(seconds + 29) / 60}m"
            else -> "${seconds}s"
        }
    }

    private fun unwrapCause(error: Throwable): Throwable {
        var cur = error
        var depth = 0
        while (cur.cause != null && cur.cause !== cur && depth < 6) {
            if (cur is UnknownHostException || cur is SocketTimeoutException || cur is SSLException ||
                cur is ConnectException || cur is SocketException
            ) {
                return cur
            }
            cur = cur.cause!!
            depth++
        }
        return cur
    }
}

object TurnstileWebViewErrorPolicy {
    private const val TURNSTILE_BOOTSTRAP_SCRIPT = "challenges.cloudflare.com/turnstile/v0/api.js"

    fun isFatalHttpError(url: String?, isForMainFrame: Boolean, statusCode: Int): Boolean {
        if (statusCode < 400) return false
        val normalized = url?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (isIgnoredTurnstileSubresource(normalized)) return false
        if (isForMainFrame) return true
        return normalized.contains(TURNSTILE_BOOTSTRAP_SCRIPT)
    }

    fun isFatalResourceError(url: String?, isForMainFrame: Boolean): Boolean {
        val normalized = url?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (isIgnoredTurnstileSubresource(normalized)) return false
        if (isForMainFrame) return true
        return normalized.contains(TURNSTILE_BOOTSTRAP_SCRIPT)
    }

    private fun isIgnoredTurnstileSubresource(normalizedUrl: String): Boolean {
        return normalizedUrl.contains("/cdn-cgi/challenge-platform/") ||
            normalizedUrl.contains("/pat/") ||
            normalizedUrl.endsWith("/favicon.ico")
    }
}
