package com.kana.meta.core.policy

import com.kana.meta.core.util.UrlUtils
import com.kana.meta.scalacore.network.NetworkFacade

object IspBypassPolicy {
    const val MIN_DNS_TTL_SECONDS: Long = 60L
    const val MAX_DNS_TTL_SECONDS: Long = 3600L
    const val MAX_CLIENT_HELLO_BUFFER_BYTES: Int = 16_640
    const val OOB_DUMMY_BYTE: Int = 0x61

    val DOH_BOOTSTRAP_HOSTS: Set<String> =
        CelebiMarshal.toHashSet(NetworkFacade.dohBootstrapHosts())

    val AUTO_STRATEGY_ORDER: List<IspBypassMode> =
        NetworkFacade.autoStrategyOrderOrds().map { IspBypassMode.fromStorageKey(it) }

    val AUTO_DETECT_ORDER: List<IspBypassMode> = AUTO_STRATEGY_ORDER

    fun normalizeHost(raw: String?): String = NetworkFacade.normalizeHost(raw)

    fun isLoopbackOrForbiddenTarget(rawHost: String?): Boolean =
        NetworkFacade.isLoopbackOrForbiddenTarget(rawHost)

    fun isAllowedProxyTargetHost(
        rawHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.isAllowedProxyTargetHost(rawHost, configuredMirror, UrlUtils.ORIGINAL_HOST)

    fun isDohBootstrapHost(rawHost: String?): Boolean = NetworkFacade.isDohBootstrapHost(rawHost)

    fun isOtaOrExcludedHost(rawHost: String?): Boolean = NetworkFacade.isOtaOrExcludedHost(rawHost)

    fun shouldRouteOkHttpThroughProxy(
        rawHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.shouldRouteOkHttpThroughProxy(rawHost, configuredMirror, UrlUtils.ORIGINAL_HOST)

    fun shouldApplyDpiDesync(
        rawHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.shouldApplyDpiDesync(rawHost, configuredMirror, UrlUtils.ORIGINAL_HOST)

    fun resolveEffectiveMode(
        configuredMode: IspBypassMode,
        autoResolvedMode: IspBypassMode
    ): IspBypassMode = IspBypassMode.fromStorageKey(
        NetworkFacade.resolveEffectiveBypassModeOrd(
            configuredMode.storageKey,
            autoResolvedMode.storageKey
        )
    )

    fun clampDnsTtlSeconds(rawTtlSeconds: Long): Long =
        NetworkFacade.clampDnsTtlSeconds(rawTtlSeconds)

    fun isCustomProxyLoopbackHost(rawHost: String): Boolean =
        NetworkFacade.isLoopbackProxyHost(rawHost)

    fun validateCustomProxy(
        type: CustomProxyType,
        host: String,
        port: Int,
        username: String,
        password: String,
        localGatewayPort: Int = 0
    ): String? = NetworkFacade.validateCustomProxyConfig(
        type.storageKey,
        host,
        port,
        username,
        password,
        localGatewayPort
    )

    fun formatCustomProxyRedactedSummary(
        type: CustomProxyType,
        host: String,
        port: Int,
        hasCredentials: Boolean
    ): String = NetworkFacade.redactedCustomProxySummary(
        type.storageKey,
        host,
        port,
        hasCredentials
    )

    fun resolveDohProviderFromEndpointUrl(url: String?): DohProvider? {
        val ord = NetworkFacade.resolveDohProviderOrdFromEndpointUrl(url)
        return if (ord < 0) null else DohProvider.fromStorageKey(ord)
    }
}

object TlsClientHelloDesync {
    fun isTlsHandshakeHeader(buf: ByteArray, length: Int): Boolean =
        NetworkFacade.isTlsHandshakeHeader(buf, length)

    fun readTlsRecordLength(buf: ByteArray): Int =
        NetworkFacade.readTlsRecordLength(buf)

    fun isTlsClientHello(buf: ByteArray, length: Int): Boolean =
        NetworkFacade.isTlsClientHello(buf, length)

    fun findSniRange(buf: ByteArray, length: Int): IntRange? =
        CelebiMarshal.unpackExclusiveRange(NetworkFacade.findSniRangePacked(buf, length))

    fun computeSniSplitOffset(buf: ByteArray, length: Int): Int =
        NetworkFacade.computeSniSplitOffset(buf, length)

    fun splitTlsRecordAt(
        buf: ByteArray,
        length: Int,
        splitOffsetInRecord: Int
    ): Pair<ByteArray, ByteArray>? {
        val parts = NetworkFacade.splitTlsRecordAt(buf, length, splitOffsetInRecord) ?: return null
        return parts[0] to parts[1]
    }

    internal fun findSecondLevelDomainRange(buf: ByteArray, start: Int, endExclusive: Int): IntRange? =
        CelebiMarshal.unpackExclusiveRange(NetworkFacade.findSecondLevelDomainRangePacked(buf, start, endExclusive))
}
