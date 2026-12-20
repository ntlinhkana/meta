package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable

enum class CustomProxyType(
    val storageKey: Int,
    val displayLabel: String
) {
    NONE(0, "Off"),
    HTTP(1, "HTTP"),
    SOCKS5(2, "SOCKS5");

    companion object {
        fun fromStorageKey(key: Int): CustomProxyType {
            return entries.firstOrNull { it.storageKey == key } ?: NONE
        }
    }
}

@Immutable
data class CustomUpstreamProxyConfig(
    val type: CustomProxyType = CustomProxyType.NONE,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = ""
) {
    val normalizedHost: String
        get() = IspBypassPolicy.normalizeHost(host)

    val hasCredentials: Boolean
        get() = username.isNotEmpty() || password.isNotEmpty()

    fun isConfiguredAndValid(localGatewayPort: Int = 0): Boolean {
        return type != CustomProxyType.NONE && validationError(localGatewayPort) == null
    }

    fun validationError(localGatewayPort: Int = 0): String? {
        return IspBypassPolicy.validateCustomProxy(
            type = type,
            host = host,
            port = port,
            username = username,
            password = password,
            localGatewayPort = localGatewayPort
        )
    }

    fun redactedSummary(): String {
        return IspBypassPolicy.formatCustomProxyRedactedSummary(
            type = type,
            host = host,
            port = port,
            hasCredentials = hasCredentials
        )
    }

    override fun toString(): String = "CustomUpstreamProxyConfig(${redactedSummary()})"

    companion object {
        fun isLoopbackHost(rawHost: String): Boolean {
            return IspBypassPolicy.isCustomProxyLoopbackHost(rawHost)
        }
    }
}

enum class IspBypassMode(
    val storageKey: Int,
    val displayLabel: String,
    val shortLabel: String
) {
    AUTO(0, "Auto", "Auto"),
    TLS_RECORD_SPLIT(1, "TLS Record Split", "TLS Record"),
    TCP_SNI_SPLIT(2, "TCP SNI Split", "TCP Split"),
    TLS_MULTI_FRAGMENT(5, "TLS Multi-Fragment", "Multi-Frag"),
    OOB_DESYNC(3, "OOB Desync", "OOB"),
    DOH_ONLY(4, "DoH Only", "DoH Only");

    companion object {
        fun fromStorageKey(key: Int): IspBypassMode {
            return entries.firstOrNull { it.storageKey == key } ?: AUTO
        }
    }
}

enum class DohProvider(
    val storageKey: Int,
    val displayLabel: String,
    val primaryUrl: String,
    val fallbackUrls: List<String>
) {
    CLOUDFLARE(
        storageKey = 0,
        displayLabel = "Cloudflare 1.1.1.1",
        primaryUrl = "https://1.1.1.1/dns-query",
        fallbackUrls = listOf(
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://94.140.14.141/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    ADGUARD(
        storageKey = 3,
        displayLabel = "AdGuard 94.140.14.140",
        primaryUrl = "https://94.140.14.140/dns-query",
        fallbackUrls = listOf(
            "https://94.140.14.141/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    QUAD9(
        storageKey = 2,
        displayLabel = "Quad9 9.9.9.9",
        primaryUrl = "https://9.9.9.9/dns-query",
        fallbackUrls = listOf(
            "https://149.112.112.112/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://94.140.14.141/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    GOOGLE(
        storageKey = 1,
        displayLabel = "Google 8.8.8.8",
        primaryUrl = "https://8.8.8.8/dns-query",
        fallbackUrls = listOf(
            "https://8.8.4.4/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    ALIDNS(
        storageKey = 4,
        displayLabel = "AliDNS 223.5.5.5",
        primaryUrl = "https://223.5.5.5/dns-query",
        fallbackUrls = listOf(
            "https://223.6.6.6/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://1.12.12.12/dns-query",
            "https://120.53.53.53/dns-query"
        )
    ),
    DNSPOD(
        storageKey = 5,
        displayLabel = "DNSPod 1.12.12.12",
        primaryUrl = "https://1.12.12.12/dns-query",
        fallbackUrls = listOf(
            "https://120.53.53.53/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://223.5.5.5/dns-query",
            "https://223.6.6.6/dns-query"
        )
    );

    fun orderedEndpoints(): List<String> = listOf(primaryUrl) + fallbackUrls

    companion object {
        fun fromStorageKey(key: Int): DohProvider {
            return entries.firstOrNull { it.storageKey == key } ?: CLOUDFLARE
        }

        fun fromEndpointUrl(url: String?): DohProvider? {
            return IspBypassPolicy.resolveDohProviderFromEndpointUrl(url)
        }
    }
}
