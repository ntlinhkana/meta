package com.kana.meta.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet6Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class TransportKind {
    WIFI,
    CELLULAR,
    OFFLINE
}

class NetworkMonitor(
    private val appContext: Context,
    private val settingsStore: SettingsStore
) {
    private val started = AtomicBoolean(false)
    private val activeVpnNetworks = ConcurrentHashMap.newKeySet<Network>()
    private val _transport = MutableStateFlow(
        runCatching { readCurrentTransport() }.getOrDefault(TransportKind.WIFI)
    )
    val transport: StateFlow<TransportKind> = _transport.asStateFlow()

    private val _isVpnActive = MutableStateFlow(
        runCatching { readCurrentVpnActive() }.getOrDefault(false)
    )
    val isVpnActive: StateFlow<Boolean> = _isVpnActive.asStateFlow()

    val isOnline: Boolean
        get() = readCurrentTransport() != TransportKind.OFFLINE

    fun networkFingerprint(): String {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "${_transport.value.name}|vpn=${_isVpnActive.value}|none"
        val active = cm.activeNetwork
            ?: return "${_transport.value.name}|vpn=${_isVpnActive.value}|none"
        val handle = active.networkHandle
        val transportKind = readCurrentTransport()
        val vpn = readCurrentVpnActive()
        val lp = runCatching { cm.getLinkProperties(active) }.getOrNull()
        val iface = lp?.interfaceName.orEmpty()
        val dnsHash = lp?.dnsServers?.joinToString(",") { it.hostAddress.orEmpty() }?.hashCode() ?: 0
        return "${transportKind.name}|vpn=$vpn|net=$handle|if=$iface|dns=$dnsHash"
    }

    fun hasGlobalUnicastIpv6(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val lp = runCatching { cm.getLinkProperties(active) }.getOrNull() ?: return false
        val hasGlobalAddr = lp.linkAddresses.any { linkAddr ->
            val addr = linkAddr.address
            addr is Inet6Address && isGlobalUnicastIpv6(addr)
        }
        if (!hasGlobalAddr) return false
        return lp.routes.any { route ->
            route.isDefaultRoute && route.destination.address is Inet6Address
        }
    }

    fun currentDataUsagePolicy(): DataUsageType {
        val snap = settingsStore.current
        return when (_transport.value) {
            TransportKind.CELLULAR -> snap.mobileUsage
            TransportKind.WIFI, TransportKind.OFFLINE -> snap.wifiUsage
        }
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        var defaultRegistered = false
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshSnapshots()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (cm.activeNetwork == network) {
                        _transport.value = resolveTransportForCapabilities(cm, networkCapabilities)
                        _isVpnActive.value = readCurrentVpnActive()
                    } else {
                        refreshSnapshots()
                    }
                }

                override fun onLost(network: Network) {
                    refreshSnapshots()
                }
            })
            defaultRegistered = true
        }.onFailure {
            started.set(false)
        }
        if (!defaultRegistered) return

        runCatching {
            val vpnRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(vpnRequest, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    activeVpnNetworks.add(network)
                    refreshSnapshots()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        activeVpnNetworks.add(network)
                    } else {
                        activeVpnNetworks.remove(network)
                    }
                    refreshSnapshots()
                }

                override fun onLost(network: Network) {
                    activeVpnNetworks.remove(network)
                    refreshSnapshots()
                }
            })
        }
        refreshSnapshots()
    }

    private fun refreshSnapshots() {
        _isVpnActive.value = readCurrentVpnActive()
        _transport.value = readCurrentTransport()
    }

    @Suppress("DEPRECATION")
    private fun readCurrentVpnActive(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val activeCaps = runCatching { cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } }.getOrNull()
        if (activeCaps != null && activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return true
        }
        if (activeVpnNetworks.isNotEmpty()) {
            val iter = activeVpnNetworks.iterator()
            while (iter.hasNext()) {
                val net = iter.next()
                val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull()
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return true
                }
            }
        }
        val all = runCatching { cm.allNetworks }.getOrNull() ?: return false
        for (net in all) {
            val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull() ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    runCatching { cm.getLinkProperties(net)?.routes?.isNotEmpty() == true }.getOrDefault(false))
            ) {
                return true
            }
        }
        return false
    }

    private fun readCurrentTransport(): TransportKind {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return TransportKind.OFFLINE
        val active = cm.activeNetwork ?: return TransportKind.OFFLINE
        val caps = cm.getNetworkCapabilities(active) ?: return TransportKind.OFFLINE
        return resolveTransportForCapabilities(cm, caps)
    }

    @Suppress("DEPRECATION")
    private fun resolveTransportForCapabilities(cm: ConnectivityManager, caps: NetworkCapabilities): TransportKind {
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return TransportKind.OFFLINE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> TransportKind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> TransportKind.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> {
                var sawCellular = false
                val all = runCatching { cm.allNetworks }.getOrNull().orEmpty()
                for (net in all) {
                    val other = runCatching { cm.getNetworkCapabilities(net) }.getOrNull() ?: continue
                    if (other.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    if (!other.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                    if (other.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        other.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    ) {
                        return TransportKind.WIFI
                    }
                    if (other.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        sawCellular = true
                    }
                }
                if (sawCellular || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                    TransportKind.CELLULAR
                } else {
                    TransportKind.WIFI
                }
            }
            else -> TransportKind.WIFI
        }
    }

    companion object {
        fun isGlobalUnicastIpv6(addr: Inet6Address): Boolean {
            if (addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isMulticastAddress ||
                addr.isSiteLocalAddress
            ) {
                return false
            }
            val bytes = addr.address
            if (bytes.size != 16) return false
            val first = bytes[0].toInt() and 0xFF
            if ((first and 0xFE) == 0xFC) return false
            return (first and 0xE0) == 0x20
        }
    }
}
