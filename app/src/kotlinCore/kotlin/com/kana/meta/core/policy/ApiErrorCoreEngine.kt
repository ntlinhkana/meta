package com.kana.meta.core.policy

import com.kana.meta.core.model.MetaApiError
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

object ApiErrorCoreEngine {
    private val LIVE_DETAIL_FIELD_REGEX = Regex("""^(?:body|query|path)\s*->\s*([^:]+):\s*(.+)$""")
    private const val TURNSTILE_BOOTSTRAP_SCRIPT = "challenges.cloudflare.com/turnstile/v0/api.js"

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

    fun parseLiveDetailField(entry: String): Pair<String, String>? {
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) return null
        val match = LIVE_DETAIL_FIELD_REGEX.matchEntire(trimmed) ?: return null
        val fieldPath = match.groupValues[1].trim()
        val leafField = fieldPath.substringAfterLast("->").trim()
        val msg = match.groupValues[2].trim()
        return if (leafField.isNotEmpty() && msg.isNotEmpty()) {
            leafField to msg
        } else {
            null
        }
    }

    fun formatWaitDuration(seconds: Int): String {
        val secsLong = seconds.toLong()
        return when {
            secsLong >= 3600L -> "${(secsLong + 1799L) / 3600L}h"
            secsLong >= 60L -> "${(secsLong + 29L) / 60L}m"
            else -> "${seconds}s"
        }
    }

    fun classifyHttpErrorPayload(
        statusCode: Int,
        contentType: String?,
        cfMitigatedHeader: String?,
        retryAfterHeader: String?,
        bodyPreview: String?,
        nowEpochMs: Long,
        hasJsonObject: Boolean,
        serverErrorText: String,
        badRequestDetailEntries: List<String> = emptyList(),
        captchaRequired: Boolean = false,
        captchaPublicKey: String = "",
        fastApiDetailFields: List<String> = emptyList(),
        fastApiDetailMessages: List<String> = emptyList()
    ): MetaApiError {
        if (isCloudflareManagedChallenge(statusCode, contentType, cfMitigatedHeader, bodyPreview)) {
            return MetaApiError.CloudflareChallenge()
        }

        val cleanServerError = serverErrorText.trim()

        return when (statusCode) {
            400 -> classifyBadRequest(cleanServerError, badRequestDetailEntries)
            401 -> MetaApiError.Unauthorized(
                cleanServerError.ifBlank { "Authentication required. Please sign in again." }
            )
            403 -> classifyForbidden(hasJsonObject, cleanServerError, captchaRequired, captchaPublicKey)
            409 -> MetaApiError.Conflict(
                cleanServerError.ifBlank { "This username or email is already registered." }
            )
            422 -> classifyFastApi422(cleanServerError, fastApiDetailFields, fastApiDetailMessages)
            429 -> {
                val secs = parseRetryAfterSeconds(retryAfterHeader, nowEpochMs)
                val baseMsg = cleanServerError.ifBlank { "Rate limit exceeded" }
                val userMsg = if (secs != null && secs > 0) {
                    "$baseMsg — please wait ${formatWaitDuration(secs)} and try again."
                } else {
                    "$baseMsg — please wait a moment and try again."
                }
                MetaApiError.RateLimited(userMessage = userMsg, retryAfterSeconds = secs)
            }
            503 -> {
                if (hasJsonObject && cleanServerError.isNotBlank()) {
                    MetaApiError.FeatureDisabled(cleanServerError)
                } else {
                    MetaApiError.ServerError(
                        statusCode = 503,
                        userMessage = "Service temporarily unavailable (HTTP 503)."
                    )
                }
            }
            else -> MetaApiError.ServerError(
                statusCode = statusCode,
                userMessage = cleanServerError.ifBlank { "Request failed with HTTP $statusCode." }
            )
        }
    }

    fun isFatalTurnstileHttpError(url: String?, isForMainFrame: Boolean, statusCode: Int): Boolean {
        if (statusCode < 400) return false
        val normalized = url?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (isIgnoredTurnstileSubresource(normalized)) return false
        if (isForMainFrame) return true
        return normalized.contains(TURNSTILE_BOOTSTRAP_SCRIPT)
    }

    fun isFatalTurnstileResourceError(url: String?, isForMainFrame: Boolean): Boolean {
        val normalized = url?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (isIgnoredTurnstileSubresource(normalized)) return false
        if (isForMainFrame) return true
        return normalized.contains(TURNSTILE_BOOTSTRAP_SCRIPT)
    }

    private fun classifyBadRequest(
        serverErrorText: String,
        badRequestDetailEntries: List<String>
    ): MetaApiError {
        if (badRequestDetailEntries.isNotEmpty()) {
            val rawDetails = ArrayList<String>(badRequestDetailEntries.size)
            val fieldErrors = LinkedHashMap<String, String>()
            for (rawEntry in badRequestDetailEntries) {
                val entry = rawEntry.trim()
                if (entry.isEmpty()) continue
                rawDetails.add(entry)
                val parsed = parseLiveDetailField(entry)
                if (parsed != null && !fieldErrors.containsKey(parsed.first)) {
                    fieldErrors[parsed.first] = parsed.second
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

    private fun classifyForbidden(
        hasJsonObject: Boolean,
        serverErrorText: String,
        captchaRequired: Boolean,
        captchaPublicKey: String
    ): MetaApiError {
        if (hasJsonObject) {
            val publicKey = captchaPublicKey.trim()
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

    private fun classifyFastApi422(
        serverErrorText: String,
        fastApiDetailFields: List<String>,
        fastApiDetailMessages: List<String>
    ): MetaApiError {
        val count = minOf(fastApiDetailFields.size, fastApiDetailMessages.size)
        val rawDetails = ArrayList<String>(count)
        val fieldErrors = LinkedHashMap<String, String>()
        for (i in 0 until count) {
            val fieldName = fastApiDetailFields[i].trim()
            val msg = fastApiDetailMessages[i].trim()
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

    private fun isIgnoredTurnstileSubresource(normalizedUrl: String): Boolean {
        return normalizedUrl.contains("/cdn-cgi/challenge-platform/") ||
            normalizedUrl.contains("/pat/") ||
            normalizedUrl.endsWith("/favicon.ico")
    }
}
