package com.msi.openchat.core.common

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ConnectionType {
    WIFI, CELLULAR, ETHERNET, NONE
}

data class NetworkStatus(
    val isConnected: Boolean = true,
    val connectionType: ConnectionType = ConnectionType.WIFI,
    val isMetered: Boolean = false,
    val isUnstable: Boolean = false
)

class NetworkMonitor(context: Context) {
    private val tag = "NetworkMonitor"

    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _status = MutableStateFlow(checkCurrentNetwork())
    val status: StateFlow<NetworkStatus> = _status.asStateFlow()

    private fun updateNetworkState(newStatus: NetworkStatus) {
        _status.value = newStatus
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            super.onAvailable(network)
            Log.d(tag, "Network available: $network")
            updateNetworkState(checkCurrentNetwork())
        }

        override fun onLost(network: Network) {
            super.onLost(network)
            Log.w(tag, "Network lost: $network")
            updateNetworkState(checkCurrentNetwork())
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            super.onCapabilitiesChanged(network, capabilities)
            val active = connectivityManager?.activeNetwork
            if (active != null && active != network) {
                updateNetworkState(checkCurrentNetwork())
                return
            }
            val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val isValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val isCell = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

            val type = when {
                isWifi -> ConnectionType.WIFI
                isCell -> ConnectionType.CELLULAR
                else -> ConnectionType.ETHERNET
            }

            updateNetworkState(
                NetworkStatus(
                    isConnected = hasInternet,
                    connectionType = if (hasInternet) type else ConnectionType.NONE,
                    isMetered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                    isUnstable = !hasInternet || !isValidated
                )
            )
        }
    }

    init {
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager?.registerNetworkCallback(request, networkCallback)
        } catch (e: Exception) {
            Log.e(tag, "Failed to register network callback: ${e.message}")
        }
    }

    private fun checkCurrentNetwork(): NetworkStatus {
        val cm = connectivityManager ?: return NetworkStatus(isConnected = true)
        val activeNetwork = cm.activeNetwork ?: return NetworkStatus(
            isConnected = false,
            connectionType = ConnectionType.NONE,
            isUnstable = true
        )
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkStatus(
            isConnected = false,
            connectionType = ConnectionType.NONE,
            isUnstable = true
        )

        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isCell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

        return NetworkStatus(
            isConnected = hasInternet,
            connectionType = when {
                !hasInternet -> ConnectionType.NONE
                isWifi -> ConnectionType.WIFI
                isCell -> ConnectionType.CELLULAR
                else -> ConnectionType.ETHERNET
            },
            isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            isUnstable = !hasInternet || !isValidated
        )
    }
}
