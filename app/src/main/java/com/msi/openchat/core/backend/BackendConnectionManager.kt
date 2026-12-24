package com.msi.openchat.core.backend

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.example.R
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * BackendConnectionManager
 *
 * Dedicated, event-driven connection & server-backed presence engine for OpenChat:
 * - Single source of truth for network transport, Firebase RTDB `.info/connected`,
 *   `.info/serverTimeOffset`, and exponential-backoff reconnection.
 * - Keeps the user shown as ONLINE while connected to Firebase AND within the
 *   active grace window ([PRESENCE_IDLE_TIMEOUT_MS] = 12 minutes after last app entry).
 * - Immediately transitions to OFFLINE on:
 *   1. Server / network disconnect (via Firebase `onDisconnect()` on the server + network loss).
 *   2. Explicit user logout.
 *   3. Exceeding the 12-minute background idle window without reopening the app.
 * - Zero busy polling: uses `ConnectivityManager.NetworkCallback`, RTDB listeners,
 *   a low-frequency 3-minute foreground refresh, and a single delayed idle-cutoff timer
 *   while backgrounded.
 */
class BackendConnectionManager(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val onConnectionRestored: () -> Unit = {},
    private val onSessionRestoreRequested: suspend () -> Boolean = { false },
    private val onPresenceWriteRequested: suspend (online: Boolean) -> Unit = {},
    private val onStateDiagnosticsChanged: () -> Unit = {}
) {
    private val tag = "BackendConnectionMgr"

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Offline)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _connectionDiagnostics = MutableStateFlow(ConnectionDiagnostics())
    val connectionDiagnostics: StateFlow<ConnectionDiagnostics> = _connectionDiagnostics.asStateFlow()

    private val reconnectBackoff = ReconnectBackoffPolicy()

    private var appContext: Context? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var firebaseConnectedListener: ValueEventListener? = null
    private var serverTimeOffsetListener: ValueEventListener? = null

    private var reconnectJob: Job? = null
    private var foregroundPresenceJob: Job? = null
    private var backgroundIdleCutoffJob: Job? = null

    @Volatile var isNetworkAvailable: Boolean = false
        private set
    @Volatile var isFirebaseConnected: Boolean = false
        private set
    @Volatile var isAppForegrounded: Boolean = false
        private set
    @Volatile var networkTransportLabel: String = "none"
        private set
    @Volatile var lastConnectedAtMs: Long = 0L
        private set
    @Volatile var lastSyncAtMs: Long = 0L
        private set
    @Volatile var lastErrorMessage: String? = null
        private set
    @Volatile var serverTimeOffsetMs: Long = 0L
        private set
    @Volatile var lastAppEntryAtMs: Long = 0L
        private set
    @Volatile private var lastPublishedOnlineState: Boolean? = null
    @Volatile private var lastPresenceWriteAtMs: Long = 0L

    fun estimatedServerTimeMs(): Long = System.currentTimeMillis() + serverTimeOffsetMs

    fun startMonitoring(context: Context) {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        loadPersistedLastAppEntry(ctx)
        setupNetworkMonitoring(ctx)
        setupFirebaseConnectionObserver()
    }

    fun onAppForegrounded(context: Context? = null, nowMs: Long = System.currentTimeMillis()) {
        context?.let {
            val ctx = it.applicationContext ?: it
            appContext = ctx
        }
        isAppForegrounded = true
        recordAppEntry(nowMs)
        cancelBackgroundIdleCutoff()
        reconnectBackoff.reset()

        appContext?.let { ctx ->
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                isNetworkAvailable = evaluateNetworkAvailability(cm)
                networkTransportLabel = evaluateTransportLabel(cm)
            }
        }

        recomputeConnectionState()
        if (isNetworkAvailable && !isFirebaseConnected) {
            scheduleReconnectAttempt(immediate = true)
        } else if (isFirebaseConnected) {
            requestPresenceWrite(online = true, force = true)
        }
        startForegroundPresenceRefresh()
    }

    /**
     * Called when the app truly moves to background (all Activities stopped, or screen off).
     * Intentionally does NOT mark the user offline immediately: keeps the server connection
     * and `onDisconnect()` hook alive, and schedules a single idle-cutoff transition after
     * [PRESENCE_IDLE_TIMEOUT_MS] (12 minutes from last app entry) if the user doesn't return.
     */
    fun onAppBackgrounded(nowMs: Long = System.currentTimeMillis()) {
        isAppForegrounded = false
        stopForegroundPresenceRefresh()

        if (lastAppEntryAtMs <= 0L) {
            recordAppEntry(nowMs)
        }

        val elapsed = (nowMs - lastAppEntryAtMs).coerceAtLeast(0L)
        val remainingMs = PRESENCE_IDLE_TIMEOUT_MS - elapsed
        if (remainingMs <= 0L) {
            cancelBackgroundIdleCutoff()
            requestPresenceWrite(online = false, force = true)
        } else {
            // Confirm online + server onDisconnect() once when entering background if connected
            if (isNetworkAvailable && isFirebaseConnected) {
                requestPresenceWrite(online = true, force = false)
            }
            scheduleBackgroundIdleCutoff(remainingMs)
        }
        publishDiagnostics()
    }

    /**
     * Ensures presence matches current connectivity & idle window (safe to call from
     * WorkManager, AlarmManager recall, or network restoration).
     */
    fun reconcilePresence(nowMs: Long = System.currentTimeMillis()) {
        val ctx = appContext
        if (ctx != null) {
            loadPersistedLastAppEntry(ctx)
        }
        val shouldOnline = shouldBeOnlineNow(
            isNetworkAvailable = isNetworkAvailable,
            isFirebaseConnected = isFirebaseConnected,
            isAppForegrounded = isAppForegrounded,
            lastAppEntryAtMs = lastAppEntryAtMs,
            nowMs = nowMs
        )
        if (shouldOnline) {
            requestPresenceWrite(online = true, force = lastPublishedOnlineState != true)
            if (!isAppForegrounded) {
                val remaining = (PRESENCE_IDLE_TIMEOUT_MS - (nowMs - lastAppEntryAtMs)).coerceAtLeast(0L)
                if (remaining > 0L) {
                    scheduleBackgroundIdleCutoff(remaining)
                }
            }
        } else {
            if (lastPublishedOnlineState != false && isNetworkAvailable && isFirebaseConnected) {
                requestPresenceWrite(online = false, force = true)
            }
        }
    }

    fun onUserLoggedIn(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        lastPublishedOnlineState = null
        lastPresenceWriteAtMs = 0L
        recordAppEntry(nowMs)
        reconnectBackoff.reset()

        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            isNetworkAvailable = evaluateNetworkAvailability(cm)
            networkTransportLabel = evaluateTransportLabel(cm)
        }
        recomputeConnectionState()
        if (isNetworkAvailable && !isFirebaseConnected) {
            scheduleReconnectAttempt(immediate = true)
        } else if (isFirebaseConnected) {
            requestPresenceWrite(online = true, force = true)
        }
        if (isAppForegrounded) {
            startForegroundPresenceRefresh()
        }
    }

    fun onUserLoggedOut() {
        stopForegroundPresenceRefresh()
        cancelBackgroundIdleCutoff()
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectBackoff.reset()
        lastErrorMessage = null
        lastPublishedOnlineState = false
        lastPresenceWriteAtMs = 0L
        clearPersistedLastAppEntry()
        _connectionState.value = ConnectionState.Offline
        publishDiagnostics()
    }

    fun recordSyncCompleted(nowMs: Long = System.currentTimeMillis()) {
        lastSyncAtMs = nowMs
        lastErrorMessage = null
        publishDiagnostics()
    }

    fun recordSyncError(error: String?) {
        lastErrorMessage = error?.take(200)
        publishDiagnostics()
    }

    fun refreshNetworkSnapshot(context: Context? = null) {
        val ctx = context?.applicationContext ?: appContext ?: return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        isNetworkAvailable = evaluateNetworkAvailability(cm)
        networkTransportLabel = evaluateTransportLabel(cm)
        recomputeConnectionState()
    }

    fun isWithinPresenceGraceWindow(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (isAppForegrounded) return true
        val lastEntry = lastAppEntryAtMs
        if (lastEntry <= 0L) return false
        val elapsed = nowMs - lastEntry
        return elapsed in -60_000L until PRESENCE_IDLE_TIMEOUT_MS
    }

    private fun recordAppEntry(nowMs: Long) {
        lastAppEntryAtMs = nowMs
        val ctx = appContext ?: return
        try {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_APP_ENTRY_MS, nowMs)
                .apply()
        } catch (_: Exception) {}
    }

    private fun loadPersistedLastAppEntry(context: Context) {
        if (lastAppEntryAtMs > 0L) return
        try {
            val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_APP_ENTRY_MS, 0L)
            if (saved > 0L) {
                lastAppEntryAtMs = saved
            }
        } catch (_: Exception) {}
    }

    private fun clearPersistedLastAppEntry() {
        lastAppEntryAtMs = 0L
        val ctx = appContext ?: return
        try {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_APP_ENTRY_MS)
                .apply()
        } catch (_: Exception) {}
    }

    private fun startForegroundPresenceRefresh() {
        foregroundPresenceJob?.cancel()
        foregroundPresenceJob = scope.launch {
            while (isActive && isAppForegrounded) {
                delay(PRESENCE_HEARTBEAT_INTERVAL_MS)
                if (!isActive || !isAppForegrounded) break
                if (isNetworkAvailable && isFirebaseConnected) {
                    // Refresh timestamp so other devices always see a fresh last_seen
                    recordAppEntry(System.currentTimeMillis())
                    requestPresenceWrite(online = true, force = true)
                }
            }
        }
    }

    private fun stopForegroundPresenceRefresh() {
        foregroundPresenceJob?.cancel()
        foregroundPresenceJob = null
    }

    private fun scheduleBackgroundIdleCutoff(delayMs: Long) {
        backgroundIdleCutoffJob?.cancel()
        backgroundIdleCutoffJob = scope.launch {
            delay(delayMs.coerceAtLeast(1_000L))
            if (!isActive || isAppForegrounded) return@launch
            val now = System.currentTimeMillis()
            val elapsed = now - lastAppEntryAtMs
            if (elapsed >= PRESENCE_IDLE_TIMEOUT_MS) {
                Log.i(tag, "Presence idle window (${PRESENCE_IDLE_TIMEOUT_MS / 60_000L}m) expired; marking offline")
                requestPresenceWrite(online = false, force = true)
                reconnectJob?.cancel()
                reconnectJob = null
                publishDiagnostics()
            } else {
                scheduleBackgroundIdleCutoff(PRESENCE_IDLE_TIMEOUT_MS - elapsed)
            }
        }
    }

    private fun cancelBackgroundIdleCutoff() {
        backgroundIdleCutoffJob?.cancel()
        backgroundIdleCutoffJob = null
    }

    private fun requestPresenceWrite(online: Boolean, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && lastPublishedOnlineState == online && (now - lastPresenceWriteAtMs) < MIN_PRESENCE_WRITE_GAP_MS) {
            return
        }
        lastPublishedOnlineState = online
        lastPresenceWriteAtMs = now
        scope.launch {
            try {
                onPresenceWriteRequested(online)
            } catch (e: Exception) {
                Log.w(tag, "Presence write notice (online=$online): ${e.message}")
            }
        }
    }

    private fun evaluateNetworkAvailability(cm: ConnectivityManager): Boolean {
        return try {
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    private fun evaluateTransportLabel(cm: ConnectivityManager): String {
        return try {
            val active = cm.activeNetwork ?: return "none"
            val caps = cm.getNetworkCapabilities(active) ?: return "none"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                else -> "other"
            }
        } catch (_: Exception) {
            "none"
        }
    }

    private fun setupNetworkMonitoring(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkCallback?.let { existing ->
            try {
                cm.unregisterNetworkCallback(existing)
            } catch (_: Exception) {}
        }
        isNetworkAvailable = evaluateNetworkAvailability(cm)
        networkTransportLabel = evaluateTransportLabel(cm)
        recomputeConnectionState()

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Log.d(tag, "Network interface connected")
                val wasAvailable = isNetworkAvailable
                isNetworkAvailable = true
                networkTransportLabel = evaluateTransportLabel(cm)
                reconnectBackoff.reset()
                recomputeConnectionState()
                if (!wasAvailable || !isFirebaseConnected) {
                    onConnectionRestored()
                    if (!isFirebaseConnected) {
                        scheduleReconnectAttempt(immediate = true)
                    }
                }
            }

            override fun onLost(network: Network) {
                val stillAvailable = evaluateNetworkAvailability(cm)
                Log.d(tag, "Network interface lost (stillAvailable=$stillAvailable)")
                isNetworkAvailable = stillAvailable
                networkTransportLabel = evaluateTransportLabel(cm)
                if (!stillAvailable) {
                    reconnectJob?.cancel()
                    reconnectJob = null
                    lastPublishedOnlineState = false
                }
                recomputeConnectionState()
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val wasAvailable = isNetworkAvailable
                val nowAvailable = evaluateNetworkAvailability(cm)
                val newTransport = evaluateTransportLabel(cm)
                val transportChanged = newTransport != networkTransportLabel
                networkTransportLabel = newTransport
                if (nowAvailable != wasAvailable || transportChanged) {
                    isNetworkAvailable = nowAvailable
                    if (nowAvailable) {
                        reconnectBackoff.reset()
                    }
                    recomputeConnectionState()
                    if (nowAvailable && (!wasAvailable || !isFirebaseConnected)) {
                        onConnectionRestored()
                        if (!isFirebaseConnected) {
                            scheduleReconnectAttempt(immediate = true)
                        }
                    }
                }
            }
        }
        try {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            lastErrorMessage = e.message
            Log.w(tag, "Failed registering network callback: ${e.message}")
            publishDiagnostics()
        }
    }

    private fun setupFirebaseConnectionObserver() {
        try {
            val connectedRef = FirebaseManager.database.getReference(".info/connected")
            firebaseConnectedListener?.let { old ->
                try { connectedRef.removeEventListener(old) } catch (_: Exception) {}
            }
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val connected = snapshot.getValue(Boolean::class.java) ?: false
                    isFirebaseConnected = connected
                    if (connected) {
                        lastConnectedAtMs = System.currentTimeMillis()
                        lastErrorMessage = null
                        reconnectBackoff.reset()
                        reconnectJob?.cancel()
                        reconnectJob = null
                    } else {
                        lastPublishedOnlineState = false
                    }
                    Log.d(tag, "Firebase .info/connected updated: $connected")
                    recomputeConnectionState()
                    if (connected) {
                        reconcilePresence()
                        onConnectionRestored()
                    } else if (isNetworkAvailable && (isAppForegrounded || isWithinPresenceGraceWindow())) {
                        scheduleReconnectAttempt(immediate = false)
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    lastErrorMessage = error.message
                    Log.w(tag, "Firebase connection observer cancelled: ${error.message}")
                    publishDiagnostics()
                }
            }
            connectedRef.addValueEventListener(listener)
            firebaseConnectedListener = listener

            val offsetRef = FirebaseManager.database.getReference(".info/serverTimeOffset")
            serverTimeOffsetListener?.let { old ->
                try { offsetRef.removeEventListener(old) } catch (_: Exception) {}
            }
            val offsetListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val offset = (snapshot.value as? Number)?.toLong() ?: 0L
                    serverTimeOffsetMs = offset
                    Log.d(tag, "Firebase .info/serverTimeOffset updated: ${offset}ms")
                }

                override fun onCancelled(error: DatabaseError) {}
            }
            offsetRef.addValueEventListener(offsetListener)
            serverTimeOffsetListener = offsetListener
        } catch (e: Exception) {
            lastErrorMessage = e.message
            Log.w(tag, "Error attaching Firebase connection observer: ${e.message}")
            publishDiagnostics()
        }
    }

    private fun recomputeConnectionState(nextRetryDelayMs: Long = 0L) {
        val newState = when {
            !isNetworkAvailable -> ConnectionState.Offline
            isFirebaseConnected -> ConnectionState.Connected
            else -> ConnectionState.Reconnecting(
                reason = try {
                    ServiceLocator.getString(R.string.common_reconnecting_backend)
                } catch (_: Exception) {
                    "Reconnecting..."
                },
                attempt = reconnectBackoff.attemptCount,
                nextRetryDelayMs = nextRetryDelayMs
            )
        }
        _connectionState.value = newState
        publishDiagnostics()
    }

    private fun publishDiagnostics() {
        _connectionDiagnostics.value = ConnectionDiagnostics(
            isNetworkAvailable = isNetworkAvailable,
            isFirebaseConnected = isFirebaseConnected,
            isAppForegrounded = isAppForegrounded,
            networkTransport = networkTransportLabel,
            reconnectAttempt = reconnectBackoff.attemptCount,
            lastConnectedAtMs = lastConnectedAtMs,
            lastSyncAtMs = lastSyncAtMs,
            lastError = lastErrorMessage
        )
        onStateDiagnosticsChanged()
    }

    /**
     * Schedules a single cancellation-safe reconnect attempt using exponential backoff + jitter.
     * Runs while foregrounded OR while inside the 12-minute active presence grace window;
     * never polls indefinitely in deep background.
     */
    fun scheduleReconnectAttempt(immediate: Boolean) {
        if (!isNetworkAvailable || isFirebaseConnected) return
        val allowRetry = isAppForegrounded || isWithinPresenceGraceWindow()
        if (!immediate && !allowRetry) return
        if (reconnectJob?.isActive == true && !immediate) return

        reconnectJob?.cancel()
        val delayMs = if (immediate) {
            0L
        } else {
            reconnectBackoff.nextDelayMs() ?: run {
                Log.w(tag, "Reconnect backoff exhausted (${reconnectBackoff.attemptCount} attempts); awaiting network change or foreground")
                return
            }
        }
        recomputeConnectionState(nextRetryDelayMs = delayMs)
        reconnectJob = scope.launch {
            if (delayMs > 0L) {
                Log.d(tag, "Scheduling reconnect attempt #${reconnectBackoff.attemptCount} in ${delayMs}ms")
                delay(delayMs)
            }
            if (!isActive || !isNetworkAvailable || isFirebaseConnected) {
                return@launch
            }
            if (!isAppForegrounded && !isWithinPresenceGraceWindow()) {
                return@launch
            }
            val ok = try {
                onSessionRestoreRequested()
            } catch (e: Exception) {
                lastErrorMessage = e.message
                false
            }
            if (ok && isFirebaseConnected) {
                reconnectBackoff.reset()
                recomputeConnectionState()
                reconcilePresence()
            } else if (isActive && isNetworkAvailable && !isFirebaseConnected &&
                (isAppForegrounded || isWithinPresenceGraceWindow())
            ) {
                scheduleReconnectAttempt(immediate = false)
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "openchat_presence_state"
        private const val KEY_LAST_APP_ENTRY_MS = "last_app_entry_ms"

        /**
         * Active background grace window: 12 minutes (inside the 10–15 minute requirement).
         * Users stay shown as Online while connected to the server until either the server
         * disconnects (`onDisconnect()`) OR 12 minutes pass without entering the app.
         */
        const val PRESENCE_IDLE_TIMEOUT_MS: Long = 12L * 60L * 1000L

        /**
         * Low-frequency foreground presence refresh (every 3 minutes) to minimize battery
         * and database writes while keeping `last_seen` comfortably fresh inside the 15-min window.
         */
        const val PRESENCE_HEARTBEAT_INTERVAL_MS: Long = 3L * 60L * 1000L

        /**
         * Minimum gap between non-forced presence writes to prevent redundant RTDB writes.
         */
        const val MIN_PRESENCE_WRITE_GAP_MS: Long = 15_000L

        /**
         * Pure evaluation rule for whether this client should advertise itself as "online".
         */
        @JvmStatic
        fun shouldBeOnlineNow(
            isNetworkAvailable: Boolean,
            isFirebaseConnected: Boolean,
            isAppForegrounded: Boolean,
            lastAppEntryAtMs: Long,
            nowMs: Long
        ): Boolean {
            if (!isNetworkAvailable || !isFirebaseConnected) return false
            if (isAppForegrounded) return true
            if (lastAppEntryAtMs <= 0L) return false
            val elapsed = nowMs - lastAppEntryAtMs
            return elapsed in -60_000L until PRESENCE_IDLE_TIMEOUT_MS
        }
    }
}
