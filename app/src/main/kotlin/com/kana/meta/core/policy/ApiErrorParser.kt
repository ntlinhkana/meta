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
import javax.net.ssl.SSLException

object ApiErrorParser {

    fun parseRetryAfterSeconds(header: String?): Int? {
        return ApiErrorCoreEngine.parseRetryAfterSeconds(header, System.currentTimeMillis())
    }

    fun parseRetryAfterSeconds(header: String?, nowEpochMs: Long): Int? {
        return ApiErrorCoreEngine.parseRetryAfterSeconds(header, nowEpochMs)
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
        return ApiErrorCoreEngine.isCloudflareManagedChallenge(
            statusCode = statusCode,
            contentType = contentType,
            cfMitigatedHeader = cfMitigatedHeader,
            bodyPreview = bodyPreview
        )
    }

    fun parseHttpError(
        statusCode: Int,
        contentType: String?,
        cfMitigatedHeader: String?,
        retryAfterHeader: String?,
        body: String?
    ): MetaApiError {
        val rawBody = body.orEmpty()
        if (ApiErrorCoreEngine.isCloudflareManagedChallenge(statusCode, contentType, cfMitigatedHeader, rawBody)) {
            return MetaApiError.CloudflareChallenge()
        }

        val json = tryParseJsonObject(rawBody)
        val serverErrorText = json?.optString("error")?.trim().orEmpty()

        val badRequestDetails = if (statusCode == 400) {
            extractBadRequestDetailEntries(json)
        } else {
            emptyList()
        }

        val captchaRequired = if (statusCode == 403 && json != null) {
            json.optBoolean("captcha_required", false)
        } else {
            false
        }
        val captchaPublicKey = if (statusCode == 403 && json != null) {
            json.optString("captcha_public_key").trim()
        } else {
            ""
        }

        val (fastApiFields, fastApiMessages) = if (statusCode == 422) {
            extractFastApi422Items(json)
        } else {
            emptyList<String>() to emptyList()
        }

        return ApiErrorCoreEngine.classifyHttpErrorPayload(
            statusCode = statusCode,
            contentType = contentType,
            cfMitigatedHeader = cfMitigatedHeader,
            retryAfterHeader = retryAfterHeader,
            bodyPreview = rawBody,
            nowEpochMs = System.currentTimeMillis(),
            hasJsonObject = json != null,
            serverErrorText = serverErrorText,
            badRequestDetailEntries = badRequestDetails,
            captchaRequired = captchaRequired,
            captchaPublicKey = captchaPublicKey,
            fastApiDetailFields = fastApiFields,
            fastApiDetailMessages = fastApiMessages
        )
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

    private fun extractBadRequestDetailEntries(json: JSONObject?): List<String> {
        val detailsArr = json?.optJSONArray("details") ?: return emptyList()
        val len = detailsArr.length()
        if (len <= 0) return emptyList()
        val out = ArrayList<String>(len)
        for (i in 0 until len) {
            out.add(detailsArr.optString(i))
        }
        return out
    }

    private fun extractFastApi422Items(json: JSONObject?): Pair<List<String>, List<String>> {
        val detailArr = json?.optJSONArray("detail") ?: JSONArray()
        val len = detailArr.length()
        if (len <= 0) return emptyList<String>() to emptyList()
        val fields = ArrayList<String>(len)
        val messages = ArrayList<String>(len)
        for (i in 0 until len) {
            val item = detailArr.optJSONObject(i) ?: continue
            val msg = item.optString("msg").trim()
            val locArr = item.optJSONArray("loc")
            var fieldName = ""
            if (locArr != null && locArr.length() > 0) {
                fieldName = locArr.opt(locArr.length() - 1)?.toString()?.trim().orEmpty()
            }
            fields.add(fieldName)
            messages.add(msg)
        }
        return fields to messages
    }

    private fun tryParseJsonObject(rawBody: String): JSONObject? {
        val trimmed = rawBody.trim()
        if (!trimmed.startsWith("{")) return null
        return runCatching { JSONObject(trimmed) }.getOrNull()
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
    fun isFatalHttpError(url: String?, isForMainFrame: Boolean, statusCode: Int): Boolean {
        return ApiErrorCoreEngine.isFatalTurnstileHttpError(url, isForMainFrame, statusCode)
    }

    fun isFatalResourceError(url: String?, isForMainFrame: Boolean): Boolean {
        return ApiErrorCoreEngine.isFatalTurnstileResourceError(url, isForMainFrame)
    }
}
