package com.kana.meta.core

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.ApiErrorParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketException

class ApiErrorParserTest {

    @Test
    fun parsesLive400ValidationErrorWithFieldMapping() {
        val body = """
            {
              "error": "Validation error",
              "details": [
                "body -> pow_challenge: Field required",
                "body -> pow_nonce: Field required",
                "body -> captcha_response: Field required",
                "body -> username: Field required",
                "body -> password: Field required"
              ]
            }
        """.trimIndent()
        val parsed = ApiErrorParser.parseHttpError(
            statusCode = 400,
            contentType = "application/json",
            cfMitigatedHeader = null,
            retryAfterHeader = null,
            body = body
        )
        assertTrue(parsed is MetaApiError.ValidationError)
        val ve = parsed as MetaApiError.ValidationError
        assertEquals(5, ve.rawDetails.size)
        assertEquals("Field required", ve.fieldErrors["username"])
        assertEquals("Field required", ve.fieldErrors["password"])
        assertEquals("Field required", ve.fieldErrors["captcha_response"])
        assertEquals("Field required", ve.fieldErrors["pow_challenge"])
    }

    @Test
    fun parsesLive400PowExpiredAsBadRequestNotNetworkError() {
        val body = """{"error":"Challenge expired or already used"}"""
        val parsed = ApiErrorParser.parseHttpError(400, "application/json", null, null, body)
        assertTrue(parsed is MetaApiError.BadRequest)
        assertEquals("Challenge expired or already used", parsed.userMessage)
    }

    @Test
    fun parses422FastApiFallbackCleanly() {
        val body = """{"detail":[{"loc":["body","email"],"msg":"value is not a valid email address","type":"value_error"}]}"""
        val parsed = ApiErrorParser.parseHttpError(422, "application/json", null, null, body)
        assertTrue(parsed is MetaApiError.ValidationError)
        val ve = parsed as MetaApiError.ValidationError
        assertEquals("value is not a valid email address", ve.fieldErrors["email"])
    }

    @Test
    fun distinguishes403ForbiddenBusinessFromCloudflareChallengeAnd403Captcha() {
        val bizBody = """{"error":"Your account must be at least 7 days old to post comments."}"""
        val biz = ApiErrorParser.parseHttpError(403, "application/json", null, null, bizBody)
        assertTrue(biz is MetaApiError.ForbiddenBusiness)
        assertEquals("Your account must be at least 7 days old to post comments.", biz.userMessage)
        assertFalse(ApiErrorParser.isCloudflareManagedChallenge(403, "application/json", null, bizBody))

        val capBody = """{"error":"CAPTCHA required","captcha_required":true,"captcha_public_key":"0x4AAAAAABmfxjJLaRcDE3KW"}"""
        val cap = ApiErrorParser.parseHttpError(403, "application/json", null, null, capBody)
        assertTrue(cap is MetaApiError.ForbiddenCaptcha)
        assertEquals("0x4AAAAAABmfxjJLaRcDE3KW", (cap as MetaApiError.ForbiddenCaptcha).captchaPublicKey)

        val cfHtml = "<!DOCTYPE html><html><head><title>Just a moment...</title></head></html>"
        val cf = ApiErrorParser.parseHttpError(403, "text/html; charset=UTF-8", "challenge", null, cfHtml)
        assertTrue(cf is MetaApiError.CloudflareChallenge)
        assertTrue(ApiErrorParser.isCloudflareManagedChallenge(403, "text/html", "challenge", cfHtml))
    }

    @Test
    fun parsesJson503AsFeatureDisabledNeverCloudflareChallenge() {
        val body = """{"error":"Registration is currently disabled."}"""
        assertFalse(ApiErrorParser.isCloudflareManagedChallenge(503, "application/json", null, body))
        val parsed = ApiErrorParser.parseHttpError(503, "application/json", null, null, body)
        assertTrue(parsed is MetaApiError.FeatureDisabled)
        assertEquals("Registration is currently disabled.", parsed.userMessage)
    }

    @Test
    fun parsesLive429RegisterRateLimitAnd401And409() {
        val rl = ApiErrorParser.parseHttpError(429, "application/json", null, "3600", """{"error":"Rate limit exceeded"}""")
        assertTrue(rl is MetaApiError.RateLimited)
        assertEquals(3600, (rl as MetaApiError.RateLimited).retryAfterSeconds)
        assertTrue(rl.userMessage.contains("1h"))

        val unauth = ApiErrorParser.parseHttpError(401, "application/json", null, null, """{"error":"Invalid or expired refresh token"}""")
        assertTrue(unauth is MetaApiError.Unauthorized)
        assertEquals("Invalid or expired refresh token", unauth.userMessage)

        val conflict = ApiErrorParser.parseHttpError(409, "application/json", null, null, """{"error":"Username already taken"}""")
        assertTrue(conflict is MetaApiError.Conflict)
        assertEquals("Username already taken", conflict.userMessage)
    }

    @Test
    fun parsesBareIntegerAndObjectCommentCounts() {
        assertEquals(8, ApiErrorParser.parseCommentCount("8"))
        assertEquals(0, ApiErrorParser.parseCommentCount(" 0 \n"))
        assertEquals(14, ApiErrorParser.parseCommentCount("""{"count": 14}"""))
        assertEquals(22, ApiErrorParser.parseCommentCount("""{"total": 22}"""))
        assertEquals(0, ApiErrorParser.parseCommentCount(""))
    }

    @Test
    fun businessExceptionsNeverCollapseIntoNetworkTransport() {
        val bizEx = MetaApiException(MetaApiError.ForbiddenBusiness("Account too new"), statusCode = 403)
        val classified = ApiErrorParser.classifyThrowable(bizEx, "Unable to connect")
        assertTrue(classified is MetaApiError.ForbiddenBusiness)
        assertEquals("Account too new", ApiErrorParser.friendlyMessage(bizEx, "Unable to connect"))

        val net = ApiErrorParser.classifyThrowable(SocketException("Connection reset"), "Fallback")
        assertTrue(net is MetaApiError.NetworkTransport)
    }
}

