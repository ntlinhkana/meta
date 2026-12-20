package com.kana.meta.core.model

import androidx.compose.runtime.Immutable
import java.io.IOException

sealed interface MetaApiError {
    val userMessage: String

    data class NetworkTransport(
        override val userMessage: String
    ) : MetaApiError

    data class CloudflareChallenge(
        override val userMessage: String = "Security check required. Complete verification to continue."
    ) : MetaApiError

    data class Unauthorized(
        override val userMessage: String
    ) : MetaApiError

    data class ForbiddenCaptcha(
        override val userMessage: String,
        val captchaPublicKey: String
    ) : MetaApiError

    data class ForbiddenBusiness(
        override val userMessage: String
    ) : MetaApiError

    data class ValidationError(
        override val userMessage: String,
        val fieldErrors: Map<String, String>,
        val rawDetails: List<String>
    ) : MetaApiError

    data class BadRequest(
        override val userMessage: String
    ) : MetaApiError

    data class Conflict(
        override val userMessage: String
    ) : MetaApiError

    data class RateLimited(
        override val userMessage: String,
        val retryAfterSeconds: Int?,
        val isLocalSynthetic: Boolean = false
    ) : MetaApiError

    data class FeatureDisabled(
        override val userMessage: String
    ) : MetaApiError

    data class ServerError(
        val statusCode: Int,
        override val userMessage: String
    ) : MetaApiError
}

open class MetaApiException(
    val apiError: MetaApiError,
    val statusCode: Int? = null,
    cause: Throwable? = null
) : IOException(apiError.userMessage, cause)

@Immutable
data class CaptchaInfo(
    val provider: String,
    val siteKey: String
)

@Immutable
data class PowChallenge(
    val challenge: String,
    val difficulty: Int
)

@Immutable
data class AuthUserInfo(
    val id: Int,
    val username: String,
    val slug: String,
    val avatarUrl: String?,
    val theme: String = "black",
    val isStaff: Boolean = false,
    val isSuperuser: Boolean = false,
    val about: String = "",
    val favoriteTags: String = "",
    val email: String? = null,
    val roles: List<String> = emptyList(),
    val permissions: List<String> = emptyList()
)

@Immutable
data class AuthSessionPayload(
    val accessToken: String,
    val refreshToken: String,
    val user: AuthUserInfo
)

@Immutable
data class ActiveSessionItem(
    val id: String,
    val createdAtSeconds: Long,
    val expiresAtSeconds: Long,
    val ipAddress: String?,
    val userAgent: String?,
    val current: Boolean
)
