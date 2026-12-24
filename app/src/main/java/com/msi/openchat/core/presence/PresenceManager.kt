package com.msi.openchat.core.presence

import android.util.Log
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.common.NetworkMonitor
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.repository.UserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * PresenceManager delegates real-time online/offline state to [BackendManager.connectionManager]:
 * - Keeps the user ONLINE while connected to Firebase AND within the 12-minute grace window
 *   after the user last entered the app (does NOT mark offline immediately on minimize/screen-off).
 * - Relies on Firebase `onDisconnect()` for immediate offline transition if the server connection drops.
 * - Immediately writes OFFLINE on explicit logout.
 * - Eliminates the old redundant 30-second polling loop for lower battery & database usage.
 */
class PresenceManager(
    private val userRepository: UserRepository,
    private val sessionManager: SessionManager,
    private val networkMonitor: NetworkMonitor
) {
    private val tag = "OpenChat_Presence"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    init {
        observeNetwork()
    }

    private fun observeNetwork() {
        scope.launch {
            networkMonitor.status.collect { status ->
                if (status.isConnected && sessionManager.isAuthenticated()) {
                    BackendManager.reconcilePresence()
                }
            }
        }
    }

    /**
     * Call when app enters the foreground. Delegates to BackendConnectionManager so
     * presence stays synced with server connectivity and resets the 12-minute idle timer.
     */
    fun onAppForegrounded() {
        if (sessionManager.isAuthenticated()) {
            BackendManager.connectionManager.onAppForegrounded(sessionManager.context)
        }
    }

    /**
     * Call when the entire app moves to background. Intentionally does NOT mark offline
     * immediately — BackendConnectionManager keeps `onDisconnect()` armed and switches
     * offline only after the 12-minute idle window or on server disconnect.
     */
    fun onAppBackgrounded() {
        BackendManager.connectionManager.onAppBackgrounded()
    }

    /**
     * Call on explicit user logout to mark offline immediately and cancel pending timers.
     */
    fun onUserLoggedOut() {
        BackendManager.connectionManager.onUserLoggedOut()
        scope.launch {
            try {
                userRepository.updateOnlineStatus("offline")
                Log.d(tag, "Marked user offline on logout")
            } catch (e: Exception) {
                Log.w(tag, "Failed to send offline presence on logout: ${e.message}")
            }
        }
    }
}
