package com.maxwai.nclientv3.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.maxwai.nclientv3.core.model.DataUsageType
import com.maxwai.nclientv3.data.prefs.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TransportKind {
    WIFI,
    CELLULAR,
    OFFLINE
}

class NetworkMonitor(
    private val appContext: Context,
    private val settingsStore: SettingsStore
) {
    private val _transport = MutableStateFlow(readCurrentTransport())
    val transport: StateFlow<TransportKind> = _transport.asStateFlow()

    val isOnline: Boolean
        get() = readCurrentTransport() != TransportKind.OFFLINE

    fun currentDataUsagePolicy(): DataUsageType {
        val snap = settingsStore.current
        return when (_transport.value) {
            TransportKind.CELLULAR -> snap.mobileUsage
            TransportKind.WIFI, TransportKind.OFFLINE -> snap.wifiUsage
        }
    }

    fun start() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _transport.value = readCurrentTransport()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    _transport.value = mapCapabilities(networkCapabilities)
                }

                override fun onLost(network: Network) {
                    _transport.value = readCurrentTransport()
                }
            })
        }
    }

    private fun readCurrentTransport(): TransportKind {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return TransportKind.OFFLINE
        val active = cm.activeNetwork ?: return TransportKind.OFFLINE
        val caps = cm.getNetworkCapabilities(active) ?: return TransportKind.OFFLINE
        return mapCapabilities(caps)
    }

    private fun mapCapabilities(caps: NetworkCapabilities): TransportKind {
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return TransportKind.OFFLINE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> TransportKind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> TransportKind.CELLULAR
            else -> TransportKind.WIFI
        }
    }
}
