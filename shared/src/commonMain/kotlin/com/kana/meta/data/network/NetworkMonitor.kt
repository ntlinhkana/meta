package com.kana.meta.data.network

import com.kana.meta.core.model.DataUsageType
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.PlatformNetworkMonitor
import com.kana.meta.platform.TransportKind
import com.kana.meta.platform.resolveDataUsage
import kotlinx.coroutines.flow.StateFlow

class NetworkMonitor(
    private val settingsStore: SettingsStore,
    private val platformMonitor: PlatformNetworkMonitor = PlatformNetworkMonitor()
) {
    val transport: StateFlow<TransportKind>
        get() = platformMonitor.transport

    val isVpnActive: StateFlow<Boolean>
        get() = platformMonitor.isVpnActive

    val isOnline: Boolean
        get() = !isOffline()

    fun currentTransport(): TransportKind = platformMonitor.transport.value

    fun currentDataUsagePolicy(): DataUsageType {
        val snap = settingsStore.current
        return currentTransport().resolveDataUsage(snap.wifiUsage, snap.mobileUsage)
    }

    fun isOffline(): Boolean = currentTransport() == TransportKind.OFFLINE

    fun isCellular(): Boolean = currentTransport() == TransportKind.CELLULAR

    fun hasGlobalUnicastIpv6(): Boolean = platformMonitor.hasGlobalUnicastIpv6()

    fun isIpv6OnlyNetwork(): Boolean = platformMonitor.isIpv6OnlyNetwork()

    fun networkFingerprint(): String = platformMonitor.networkFingerprint()

    fun stop() {
        platformMonitor.stop()
    }
}
