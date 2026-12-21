package com.msi.openchat.core.backend

import com.example.R
import com.msi.openchat.core.di.ServiceLocator

/**
 * Single source of truth for unified backend connectivity (Firebase + Network).
 */
sealed class ConnectionState {
    object Connected : ConnectionState()
    data class Reconnecting(
        val reason: String = ServiceLocator.getString(R.string.common_connecting),
        val attempt: Int = 0,
        val nextRetryDelayMs: Long = 0L
    ) : ConnectionState()
    object Offline : ConnectionState()

    val isConnected: Boolean get() = this is Connected
    val isOffline: Boolean get() = this is Offline
    val isReconnecting: Boolean get() = this is Reconnecting
}

/**
 * Lightweight, event-updated snapshot of backend connection health (updated only on transitions).
 */
data class ConnectionDiagnostics(
    val isNetworkAvailable: Boolean = false,
    val isFirebaseConnected: Boolean = false,
    val isAppForegrounded: Boolean = false,
    val networkTransport: String = "none",
    val reconnectAttempt: Int = 0,
    val lastConnectedAtMs: Long = 0L,
    val lastSyncAtMs: Long = 0L,
    val lastError: String? = null
)
