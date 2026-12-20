package com.kana.meta.core.policy

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.scalacore.network.NetworkFacade

object ApiErrorCoreEngine {

    fun parseRetryAfterSeconds(header: String?, nowEpochMs: Long): Int? {
        val secs = NetworkFacade.parseRetryAfterSeconds(header, nowEpochMs)
        return if (secs > 0) secs else null
    }

    fun isCloudflareManagedChallenge(
        statusCode: Int,
        contentType: String?,
        cfMitigatedHeader: String?,
        bodyPreview: String?
    ): Boolean = NetworkFacade.isCloudflareManagedChallenge(
        statusCode,
        contentType,
        cfMitigatedHeader,
        bodyPreview
    )

    fun parseLiveDetailField(entry: String): Pair<String, String>? {
        val dto = NetworkFacade.parseLiveDetailField(entry) ?: return null
        return dto.leafField to dto.message
    }

    fun formatWaitDuration(seconds: Int): String = NetworkFacade.formatWaitDuration(seconds)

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
        val badDetailsArr = if (badRequestDetailEntries.isEmpty()) {
            emptyArray()
        } else {
            Array(badRequestDetailEntries.size) { badRequestDetailEntries[it] }
        }
        val pairCount = minOf(fastApiDetailFields.size, fastApiDetailMessages.size)
        val fieldsArr = if (pairCount == 0) emptyArray() else Array(pairCount) { fastApiDetailFields[it] }
        val msgsArr = if (pairCount == 0) emptyArray() else Array(pairCount) { fastApiDetailMessages[it] }
        val dto = NetworkFacade.classifyHttpError(
            statusCode,
            contentType,
            cfMitigatedHeader,
            retryAfterHeader,
            bodyPreview,
            hasJsonObject,
            serverErrorText,
            captchaRequired,
            captchaPublicKey,
            badDetailsArr,
            fieldsArr,
            msgsArr,
            nowEpochMs
        )
        return when (dto.kindOrd) {
            0 -> MetaApiError.NetworkTransport(dto.userMessage)
            1 -> MetaApiError.CloudflareChallenge(dto.userMessage)
            2 -> MetaApiError.Unauthorized(dto.userMessage)
            3 -> MetaApiError.ForbiddenCaptcha(dto.userMessage, dto.captchaPublicKey)
            4 -> MetaApiError.ForbiddenBusiness(dto.userMessage)
            5 -> {
                val keys = dto.fieldErrorKeys
                val vals = dto.fieldErrorValues
                val fieldErrors = LinkedHashMap<String, String>(keys.size.coerceAtLeast(4))
                val n = minOf(keys.size, vals.size)
                for (i in 0 until n) {
                    fieldErrors[keys[i]] = vals[i]
                }
                MetaApiError.ValidationError(
                    userMessage = dto.userMessage,
                    fieldErrors = fieldErrors,
                    rawDetails = dto.rawDetails.asList()
                )
            }
            6 -> MetaApiError.BadRequest(dto.userMessage)
            7 -> MetaApiError.Conflict(dto.userMessage)
            8 -> MetaApiError.RateLimited(
                userMessage = dto.userMessage,
                retryAfterSeconds = if (dto.retryAfterSeconds > 0) dto.retryAfterSeconds else null,
                isLocalSynthetic = dto.isLocalSynthetic()
            )
            9 -> MetaApiError.FeatureDisabled(dto.userMessage)
            else -> MetaApiError.ServerError(
                statusCode = dto.statusCode,
                userMessage = dto.userMessage
            )
        }
    }

    fun isFatalTurnstileHttpError(url: String?, isForMainFrame: Boolean, statusCode: Int): Boolean =
        NetworkFacade.isTurnstileFatalHttpError(url, isForMainFrame, statusCode)

    fun isFatalTurnstileResourceError(url: String?, isForMainFrame: Boolean): Boolean =
        NetworkFacade.isTurnstileFatalResourceError(url, isForMainFrame)
}
