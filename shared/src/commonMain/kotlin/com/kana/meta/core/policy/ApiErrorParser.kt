package com.kana.meta.core.policy

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.hasKey
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.platform.NetworkErrorKind
import com.kana.meta.platform.classifyPlatformNetworkError
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object ApiErrorParser {

    private val LIVE_DETAIL_FIELD_REGEX = Regex("""^(?:body|query|path)\s*->\s*([^:]+):\s*(.+)$""")

    fun parseRetryAfterSeconds(header: String?): Int? {
        val trimmed = header?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return trimmed.toIntOrNull()?.takeIf { it > 0 }
    }

    fun parseCommentCount(rawBody: String): Int {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return 0
        trimmed.toIntOrNull()?.let { return it.coerceAtLeast(0) }
        val obj = MetaJson.parseObjectOrNull(trimmed) ?: return 0
        val parsed = if (obj.hasKey("count")) obj.optInt("count", 0) else obj.optInt("total", 0)
        return parsed.coerceAtLeast(0)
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
        val ct = contentType?.lowercase().orEmpty()
        val preview = bodyPreview.orEmpty()
        val trimmed = preview.trimStart()
        if (ct.contains("application/json") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return false
        }
        val lower = preview.take(4096).lowercase()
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

        val json = MetaJson.parseObjectOrNull(rawBody)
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
        return when (classifyPlatformNetworkError(error)) {
            NetworkErrorKind.DNS_FAILURE -> MetaApiError.NetworkTransport(
                "Unable to resolve nhentai.net. Check your internet connection or DNS."
            )
            NetworkErrorKind.TIMEOUT -> MetaApiError.NetworkTransport(
                "Connection to nhentai timed out. Please try again."
            )
            NetworkErrorKind.TLS_ERROR -> MetaApiError.NetworkTransport(
                "Secure connection to nhentai failed. Check your network or VPN."
            )
            NetworkErrorKind.CONNECTION_RESET -> MetaApiError.NetworkTransport(
                "Unable to reach nhentai (connection reset or refused). Check your connection or VPN."
            )
            NetworkErrorKind.IO_GENERIC, NetworkErrorKind.OTHER -> MetaApiError.NetworkTransport(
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

    private fun parseBadRequestOrValidation(json: JsonObject?, serverErrorText: String): MetaApiError {
        val detailsArr = json?.optArray("details")
        if (detailsArr != null && detailsArr.isNotEmpty()) {
            val rawDetails = ArrayList<String>(detailsArr.size)
            val fieldErrors = LinkedHashMap<String, String>()
            for (i in detailsArr.indices) {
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

    private fun parseForbidden(json: JsonObject?, serverErrorText: String): MetaApiError {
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

    private fun parseFastApi422(json: JsonObject?, serverErrorText: String): MetaApiError {
        val detailArr = json?.optArray("detail") ?: JsonArray(emptyList())
        val rawDetails = ArrayList<String>(detailArr.size)
        val fieldErrors = LinkedHashMap<String, String>()
        for (i in detailArr.indices) {
            val item = detailArr.optObject(i) ?: continue
            val msg = item.optString("msg").trim()
            val locArr = item.optArray("loc")
            var fieldName = ""
            if (locArr != null && locArr.isNotEmpty()) {
                val tail = locArr[locArr.size - 1]
                fieldName = (tail as? JsonPrimitive)?.content?.trim().orEmpty()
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

    private fun formatWaitDuration(seconds: Int): String {
        return when {
            seconds >= 3600 -> "${(seconds + 1799) / 3600}h"
            seconds >= 60 -> "${(seconds + 29) / 60}m"
            else -> "${seconds}s"
        }
    }
}

object TurnstileWebViewErrorPolicy {
    private const val TURNSTILE_BOOTSTRAP_SCRIPT = "challenges.cloudflare.com/turnstile/v0/api.js"

    fun isFatalHttpError(url: String?, isForMainFrame: Boolean, statusCode: Int): Boolean {
        if (statusCode < 400) return false
        val normalized = url?.trim()?.lowercase().orEmpty()
        if (isIgnoredTurnstileSubresource(normalized)) return false
        if (isForMainFrame) return true
        return normalized.contains(TURNSTILE_BOOTSTRAP_SCRIPT)
    }

    fun isFatalResourceError(url: String?, isForMainFrame: Boolean): Boolean {
        val normalized = url?.trim()?.lowercase().orEmpty()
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
