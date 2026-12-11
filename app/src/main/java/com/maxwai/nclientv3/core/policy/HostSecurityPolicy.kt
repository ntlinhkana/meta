package com.maxwai.nclientv3.core.policy

import com.maxwai.nclientv3.core.util.UrlUtils
import java.util.Locale

object HostSecurityPolicy {
    fun belongsToSite(host: String?, site: String?): Boolean {
        if (host.isNullOrBlank() || site.isNullOrBlank()) return false
        val normalizedHost = host.trim().lowercase(Locale.ROOT)
        val normalizedSite = site.trim().lowercase(Locale.ROOT)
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
        val uri = runCatching { java.net.URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return isKnownNhentaiDomain(host) ||
            belongsToSite(host, "cloudflare.com") ||
            belongsToSite(host, "hcaptcha.com") ||
            belongsToSite(host, "recaptcha.net") ||
            belongsToSite(host, "google.com") ||
            belongsToSite(host, "gstatic.com")
    }
}
