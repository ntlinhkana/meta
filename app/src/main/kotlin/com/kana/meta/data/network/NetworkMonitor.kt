package com.kana.meta.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
        if (!started.compareAndSet(false, true)) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _transport.value = readCurrentTransport()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (cm.activeNetwork == network) {
                        _transport.value = mapCapabilities(networkCapabilities)
                    } else {
                        _transport.value = readCurrentTransport()
                    }
                }

                override fun onLost(network: Network) {
                    _transport.value = readCurrentTransport()
                }
            })
        }.onFailure {
            started.set(false)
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
