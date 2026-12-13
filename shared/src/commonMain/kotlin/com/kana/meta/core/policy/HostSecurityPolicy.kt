package com.kana.meta.core.policy

import com.kana.meta.core.util.UriParser
import com.kana.meta.core.util.UrlUtils

object HostSecurityPolicy {
    fun belongsToSite(host: String?, site: String?): Boolean {
        if (host.isNullOrBlank() || site.isNullOrBlank()) return false
        val normalizedHost = host.trim().lowercase()
        val normalizedSite = site.trim().lowercase()
        return normalizedHost == normalizedSite || normalizedHost.endsWith(".$normalizedSite")
    }

    fun isSiteHost(host: String?, configuredMirror: String = UrlUtils.baseHost()): Boolean {
        if (host.isNullOrBlank()) return false
        return belongsToSite(host, configuredMirror) || belongsToSite(host, UrlUtils.ORIGINAL_HOST)
    }

    fun isKnownNhentaiDomain(host: String?): Boolean {
        return isSiteHost(host, UrlUtils.baseHost())
    }

    fun isAllowedChallengeNavigationUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = UriParser.parse(rawUrl) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase() ?: return false
        return isKnownNhentaiDomain(host) ||
            belongsToSite(host, "cloudflare.com") ||
            belongsToSite(host, "hcaptcha.com") ||
            belongsToSite(host, "recaptcha.net") ||
            belongsToSite(host, "google.com") ||
            belongsToSite(host, "gstatic.com")
    }
}
