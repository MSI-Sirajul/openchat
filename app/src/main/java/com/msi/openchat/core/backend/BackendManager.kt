package com.msi.openchat.core.backend

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.example.R
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.storage.FirebaseStorage
import com.msi.openchat.core.backend.inbox.ConversationInboxProcessor
import com.msi.openchat.core.backend.outbox.ConversationOutboxQueue
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Message
import com.msi.openchat.data.model.Profile
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * BackendManager
 *
 * WhatsApp/Telegram-Grade Unified Backend Layer for OpenChat:
 * - Firebase is the ONLY backend (Auth, Database/Firestore, FCM/push, and Realtime listeners).
 * - Safe, idempotent initialization with offline persistence enabled.
 * - Single source of truth: StateFlow<ConnectionState> (Connected, Reconnecting, Offline).
 * - Exposes high-level typed messaging, call session coordination, presence, and profile sync.
 * - Media uploads backed by Firebase Storage aligned with storage.rules.
 * - WhatsApp-grade outbox/inbox processing with strict (serverTimestamp, seq) deterministic ordering.
 * - Manages persistent connection heartbeat, token refresh, and automatic listener re-subscription.
 */
object BackendManager {
    private const val TAG = "BackendManager"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var appContext: Context? = null
    private var isInitialized = false

    // Single unified connection state observable across the entire app
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Offline)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    // Lightweight event-updated diagnostics (zero polling)
    private val _connectionDiagnostics = MutableStateFlow(ConnectionDiagnostics())
    val connectionDiagnostics: StateFlow<ConnectionDiagnostics> = _connectionDiagnostics.asStateFlow()

    // Auth State observable
    private val _currentFirebaseUser = MutableStateFlow<FirebaseUser?>(null)
    val currentFirebaseUser: StateFlow<FirebaseUser?> = _currentFirebaseUser.asStateFlow()

    // Subsystems
    @Volatile
    private var boundUserKey: String? = null
    @Volatile
    private var boundContext: Context? = null
    private var outboxQueue: ConversationOutboxQueue? = null
    private var inboxProcessor: ConversationInboxProcessor? = null

    // Active conversation listeners cache for seamless re-subscription upon reconnect/logout
    private val activeConversationListeners =
        ConcurrentHashMap<String, Pair<com.google.firebase.database.Query, ChildEventListener>>()
    private var firebaseConnectedListener: ValueEventListener? = null
    private var serverTimeOffsetListener: ValueEventListener? = null
    private var authStateListener: FirebaseAuth.AuthStateListener? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var reconnectJob: Job? = null
    private val reconnectBackoff = ReconnectBackoffPolicy()
    private val eventDeduplicator = EventDeduplicator()
    @Volatile
    private var isNetworkAvailable = false
    @Volatile
    private var isFirebaseConnected = false
    @Volatile
    private var isAppForegrounded = false
    @Volatile
    private var networkTransportLabel = "none"
    @Volatile
    private var lastConnectedAtMs: Long = 0L
    @Volatile
    private var lastSyncAtMs: Long = 0L
    @Volatile
    private var lastErrorMessage: String? = null
    @Volatile
    private var lastReauthAttemptAtMs: Long = 0L
    @Volatile
    private var reauthCredentialsRejected: Boolean = false
    @Volatile
    private var lastUploadedFcmTokenKey: String? = null

    @Volatile
    var serverTimeOffsetMs: Long = 0L
        private set

    fun estimatedServerTimeMs(): Long = System.currentTimeMillis() + serverTimeOffsetMs

    // Facade access to underlying Firebase subsystems
    val auth: FirebaseAuth get() = FirebaseManager.auth
    val database: FirebaseDatabase get() = FirebaseManager.database
    val storage: FirebaseStorage get() = FirebaseManager.storage

    private fun safeCurrentUid(context: Context): String? {
        val serviceUid = try {
            if (ServiceLocator.contextOrNull() != null) {
                ServiceLocator.sessionManager.getUserId()?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
        if (serviceUid != null) return serviceUid

        val sessionUid = try {
            SessionManager(context).getUserId()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
        if (sessionUid != null) return sessionUid

        return try {
            FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun bindSubsystemsLocked(context: Context, userId: String?) {
        val ctx = context.applicationContext ?: context
        val resolvedUid = userId?.takeIf { it.isNotBlank() }
        val key = if (resolvedUid == null) "default" else OpenChatDatabase.sanitizeUserId(resolvedUid)
        if (boundUserKey == key && boundContext === ctx && outboxQueue != null && inboxProcessor != null) {
            return
        }
        outboxQueue?.clearAllQueues()
        val localDb = OpenChatDatabase.getInstance(ctx, resolvedUid)
        inboxProcessor = ConversationInboxProcessor(
            context = ctx,
            messageDao = localDb.messageDao(),
            conversationDao = localDb.conversationDao(),
            currentUserIdProvider = { safeCurrentUid(ctx) },
            clearedAtMsProvider = { convId -> localDb.userEnvironmentStore().getClearedAtMs(convId) },
            serverTimeOffsetProvider = { serverTimeOffsetMs }
        )
        outboxQueue = ConversationOutboxQueue(
            context = ctx,
            messageDao = localDb.messageDao(),
            currentUserIdProvider = { safeCurrentUid(ctx) },
            clearedAtMsProvider = { convId -> localDb.userEnvironmentStore().getClearedAtMs(convId) },
            serverTimeOffsetProvider = { serverTimeOffsetMs },
            fileUploader = { file, mimeType, bucket, onProgress ->
                uploadFileInternal(file, mimeType, bucket, onProgress)
            },
            serverDispatcher = { messageEntity ->
                dispatchMessageToServer(messageEntity)
            }
        )
        boundUserKey = key
        boundContext = ctx
    }

    fun ensureBoundForUser(context: Context, userId: String? = null) {
        val ctx = context.applicationContext ?: context
        if (!isInitialized) {
            initialize(ctx)
        }
        synchronized(this) {
            appContext = ctx
            val targetUid = userId?.takeIf { it.isNotBlank() } ?: safeCurrentUid(ctx)
            bindSubsystemsLocked(ctx, targetUid)
        }
    }

    private fun ensureBoundForCurrentUser() {
        val ctx = ServiceLocator.contextOrNull() ?: appContext ?: return
        ensureBoundForUser(ctx, null)
    }

    /**
     * Initialize Firebase & BackendManager once (safe, idempotent).
     * Safe to invoke from Application, Activity, or Service.
     */
    fun initialize(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (isInitialized) {
            synchronized(this) {
                appContext = appCtx
                bindSubsystemsLocked(appCtx, safeCurrentUid(appCtx))
            }
            return
        }
        synchronized(this) {
            if (isInitialized) return
            appContext = appCtx
            isInitialized = true

            // 1. Ensure FirebaseManager singleton is initialized with persistence
            FirebaseManager.init()

            // 2. Bind Inbox Processor & Per-Conversation Outbox Queue to current user's store
            bindSubsystemsLocked(appCtx, safeCurrentUid(appCtx))

            // 3. Setup Auth State Observer
            setupAuthStateObserver()

            // 4. Setup Network & Firebase Connection Observers (event-driven; no continuous polling)
            setupNetworkMonitoring(appCtx)
            setupFirebaseConnectionObserver()

            // 5. Refresh FCM Token in background
            refreshFcmToken()

            Log.i(TAG, "BackendManager initialized successfully with Firebase")
        }
    }

    private fun setupAuthStateObserver() {
        try {
            val listener = FirebaseAuth.AuthStateListener { fbAuth ->
                val user = fbAuth.currentUser
                _currentFirebaseUser.value = user
                Log.d(TAG, "Firebase AuthState changed: uid=${user?.uid}")
                if (user != null) {
                    reauthCredentialsRejected = false
                    refreshFcmToken()
                    scope.launch {
                        try {
                            outboxQueue?.drainAll()
                        } catch (e: Exception) {
                            Log.w(TAG, "Outbox drain on auth restored notice: ${e.message}")
                        }
                    }
                }
            }
            FirebaseManager.auth?.addAuthStateListener(listener)
            authStateListener = listener
            _currentFirebaseUser.value = FirebaseManager.auth?.currentUser
        } catch (e: Exception) {
            Log.w(TAG, "Error attaching AuthStateListener: ${e.message}")
        }
    }

    fun refreshFcmToken() {
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val token = task.result
                    if (!token.isNullOrBlank()) {
                        updateFcmToken(token)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "FCM token refresh notice: ${e.message}")
        }
    }

    /**
     * Uploads [token] to `/users/{uid}/fcm_token` only if it differs from the last uploaded token
     * for the authenticated user, avoiding redundant database writes.
     */
    fun updateFcmToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return
        val ctx = appContext
        val uid = if (ctx != null) safeCurrentUid(ctx) else FirebaseManager.auth?.currentUser?.uid
        if (uid.isNullOrBlank()) return
        val cacheKey = "$uid:$trimmed"
        if (lastUploadedFcmTokenKey == cacheKey) {
            return
        }
        try {
            FirebaseManager.usersRef.child(uid).child("fcm_token").setValue(trimmed)
                .addOnSuccessListener {
                    lastUploadedFcmTokenKey = cacheKey
                    Log.d(TAG, "FCM token updated successfully")
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "FCM token upload failed: ${e.message}")
                }
        } catch (e: Exception) {
            Log.w(TAG, "FCM token update notice: ${e.message}")
        }
    }

    /**
     * Validates the current Firebase Auth session and optionally forces an ID token refresh.
     */
    suspend fun validateAndRefreshAuthToken(forceRefresh: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            val user = try {
                FirebaseManager.auth?.currentUser
            } catch (_: Exception) {
                null
            } ?: return@withContext restoreSessionIfNeeded()
            return@withContext try {
                kotlinx.coroutines.withTimeoutOrNull(6_000L) {
                    suspendCancellableCoroutine { cont ->
                        user.getIdToken(forceRefresh).addOnCompleteListener { task ->
                            if (cont.isActive) {
                                cont.resume(task.isSuccessful)
                            }
                        }
                    }
                } ?: false
            } catch (e: Exception) {
                lastErrorMessage = e.message
                publishDiagnostics()
                false
            }
        }

    fun onAppForegrounded(context: Context? = null) {
        context?.let {
            if (!isInitialized) initialize(it) else appContext = it.applicationContext ?: it
        }
        isAppForegrounded = true
        reconnectBackoff.reset()
        val ctx = appContext
        if (ctx != null) {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                isNetworkAvailable = evaluateNetworkAvailability(cm)
                networkTransportLabel = evaluateTransportLabel(cm)
            }
        }
        recomputeConnectionState()
        if (isNetworkAvailable && !isFirebaseConnected) {
            scheduleReconnectAttempt(immediate = true)
        }
    }

    fun onAppBackgrounded() {
        isAppForegrounded = false
        reconnectJob?.cancel()
        reconnectJob = null
        publishDiagnostics()
        // When idle in background with no active call, avoid keeping extra reconnect timers alive;
        // FCM push and WorkManager DataSyncWorker handle background wake-up & deferrable sync.
    }

    fun recordSyncCompleted() {
        lastSyncAtMs = System.currentTimeMillis()
        lastErrorMessage = null
        publishDiagnostics()
    }

    fun recordSyncError(error: String?) {
        lastErrorMessage = error?.take(200)
        publishDiagnostics()
    }

    fun onUserLoggedOut() {
        val ctxForWorkCancel = appContext
        synchronized(this) {
            val listenersSnapshot = activeConversationListeners.values.toList()
            activeConversationListeners.clear()
            listenersSnapshot.forEach { (query, listener) ->
                try {
                    query.removeEventListener(listener)
                } catch (_: Exception) {}
            }
            reconnectJob?.cancel()
            reconnectJob = null
            reconnectBackoff.reset()
            eventDeduplicator.clear()
            lastUploadedFcmTokenKey = null
            lastErrorMessage = null
            outboxQueue?.clearAllQueues()
            outboxQueue = null
            inboxProcessor = null
            boundUserKey = null
            boundContext = null
            lastReauthAttemptAtMs = 0L
            reauthCredentialsRejected = false
            _connectionState.value = ConnectionState.Offline
            _currentFirebaseUser.value = null
            publishDiagnostics()
            Log.i(TAG, "BackendManager listeners, outbox, and session cleared on user logout")
        }
        if (ctxForWorkCancel != null) {
            try {
                com.msi.openchat.service.sync.DataSyncWorker.cancelAllWork(ctxForWorkCancel)
            } catch (_: Exception) {}
        }
    }

    fun onUserLoggedIn(context: Context, newUserId: String) {
        val appCtx = context.applicationContext
        if (!isInitialized) {
            initialize(appCtx)
        }
        synchronized(this) {
            appContext = appCtx
            lastReauthAttemptAtMs = 0L
            reauthCredentialsRejected = false
            lastUploadedFcmTokenKey = null
            reconnectBackoff.reset()
            eventDeduplicator.clear()
            bindSubsystemsLocked(appCtx, newUserId)
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                isNetworkAvailable = evaluateNetworkAvailability(cm)
                networkTransportLabel = evaluateTransportLabel(cm)
            }
            refreshFcmToken()
            recomputeConnectionState()
            if (isNetworkAvailable && !isFirebaseConnected && isAppForegrounded) {
                scheduleReconnectAttempt(immediate = true)
            }
            Log.i(TAG, "BackendManager re-bound to user: $newUserId")
        }
    }

    fun cancelAllSync() {
        onUserLoggedOut()
    }

    val outbox: ConversationOutboxQueue
        get() {
            ensureBoundForCurrentUser()
            return outboxQueue ?: throw IllegalStateException("BackendManager not initialized. Call initialize(context) first.")
        }

    val inbox: ConversationInboxProcessor
        get() {
            ensureBoundForCurrentUser()
            return inboxProcessor ?: throw IllegalStateException("BackendManager not initialized. Call initialize(context) first.")
        }

    // =========================================================================
    // 1. Unified Connectivity & Heartbeat
    // =========================================================================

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
                Log.d(TAG, "Network interface connected")
                val wasAvailable = isNetworkAvailable
                isNetworkAvailable = true
                networkTransportLabel = evaluateTransportLabel(cm)
                reconnectBackoff.reset()
                recomputeConnectionState()
                if (!wasAvailable || !isFirebaseConnected) {
                    onNetworkRestored()
                }
            }

            override fun onLost(network: Network) {
                val stillAvailable = evaluateNetworkAvailability(cm)
                Log.d(TAG, "Network interface lost (stillAvailable=$stillAvailable)")
                isNetworkAvailable = stillAvailable
                networkTransportLabel = evaluateTransportLabel(cm)
                if (!stillAvailable) {
                    reconnectJob?.cancel()
                    reconnectJob = null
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
                        onNetworkRestored()
                    }
                }
            }
        }
        try {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            lastErrorMessage = e.message
            Log.w(TAG, "Failed registering network callback: ${e.message}")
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
                    }
                    Log.d(TAG, "Firebase .info/connected updated: $connected")
                    recomputeConnectionState()
                    if (connected) {
                        onNetworkRestored()
                    } else if (isNetworkAvailable && isAppForegrounded) {
                        scheduleReconnectAttempt(immediate = false)
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    lastErrorMessage = error.message
                    Log.w(TAG, "Firebase connection observer cancelled: ${error.message}")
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
                    Log.d(TAG, "Firebase .info/serverTimeOffset updated: ${offset}ms")
                }

                override fun onCancelled(error: DatabaseError) {}
            }
            offsetRef.addValueEventListener(offsetListener)
            serverTimeOffsetListener = offsetListener
        } catch (e: Exception) {
            lastErrorMessage = e.message
            Log.w(TAG, "Error attaching Firebase connection observer: ${e.message}")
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
    }

    /**
     * Schedules a single cancellation-safe reconnect attempt using exponential backoff + jitter.
     * Runs only while the app is foregrounded and network is available — never polls in background.
     */
    private fun scheduleReconnectAttempt(immediate: Boolean) {
        if (!isNetworkAvailable || isFirebaseConnected) return
        if (!immediate && !isAppForegrounded) return
        if (reconnectJob?.isActive == true && !immediate) return

        reconnectJob?.cancel()
        val delayMs = if (immediate) {
            0L
        } else {
            reconnectBackoff.nextDelayMs() ?: run {
                Log.w(TAG, "Reconnect backoff exhausted (${reconnectBackoff.attemptCount} attempts); awaiting network change or foreground")
                return
            }
        }
        recomputeConnectionState(nextRetryDelayMs = delayMs)
        reconnectJob = scope.launch {
            if (delayMs > 0L) {
                Log.d(TAG, "Scheduling reconnect attempt #${reconnectBackoff.attemptCount} in ${delayMs}ms")
                delay(delayMs)
            }
            if (!isActive || !isNetworkAvailable || isFirebaseConnected || !isAppForegrounded) {
                return@launch
            }
            val ok = try {
                restoreSessionIfNeeded()
            } catch (e: Exception) {
                lastErrorMessage = e.message
                false
            }
            if (ok && isFirebaseConnected) {
                reconnectBackoff.reset()
                recomputeConnectionState()
            } else if (isActive && isNetworkAvailable && !isFirebaseConnected && isAppForegrounded) {
                scheduleReconnectAttempt(immediate = false)
            }
        }
    }

    private fun onNetworkRestored() {
        scope.launch {
            try {
                restoreSessionIfNeeded()
                // Drain any pending outbox messages across all conversations
                outboxQueue?.drainAll()
                lastSyncAtMs = System.currentTimeMillis()
                publishDiagnostics()
            } catch (e: Exception) {
                lastErrorMessage = e.message
                publishDiagnostics()
                Log.w(TAG, "Error in onNetworkRestored: ${e.message}")
            }
        }
    }

    suspend fun ensureAuthenticatedForBackgroundSync(): Boolean = withContext(Dispatchers.IO) {
        val ctx = appContext ?: ServiceLocator.contextOrNull()
        if (!isInitialized && ctx != null) {
            initialize(ctx)
        }
        restoreSessionIfNeeded()
    }

    private suspend fun restoreSessionIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        val ctx = appContext ?: ServiceLocator.contextOrNull() ?: return@withContext false
        val sessionManager = SessionManager(ctx)
        val uid = sessionManager.getUserId()
        if (uid.isNullOrBlank()) return@withContext false

        try {
            FirebaseManager.database.goOnline()
        } catch (_: Exception) {}

        val existingUser = try {
            FirebaseManager.auth?.currentUser
        } catch (_: Exception) {
            null
        }
        if (existingUser != null) {
            _currentFirebaseUser.value = existingUser
            return@withContext true
        }

        if (reauthCredentialsRejected) {
            return@withContext false
        }

        val cachedEmail = sessionManager.getUserEmail()?.takeIf { it.isNotBlank() }
            ?: sessionManager.secureStorage.getCachedEmail()?.takeIf { it.isNotBlank() }
        val cachedPass = sessionManager.secureStorage.getCachedPassword()?.takeIf { it.isNotEmpty() }
        if (cachedEmail.isNullOrBlank() || cachedPass.isNullOrEmpty()) {
            return@withContext false
        }

        val now = System.currentTimeMillis()
        if (now - lastReauthAttemptAtMs < 10_000L) {
            return@withContext false
        }
        lastReauthAttemptAtMs = now

        return@withContext try {
            val authInstance = FirebaseManager.getAuth()
            val signedInUser = suspendCancellableCoroutine<FirebaseUser?> { cont ->
                authInstance.signInWithEmailAndPassword(cachedEmail, cachedPass)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            reauthCredentialsRejected = false
                            cont.resume(task.result?.user)
                        } else {
                            if (task.exception is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException ||
                                task.exception is com.google.firebase.auth.FirebaseAuthInvalidUserException
                            ) {
                                reauthCredentialsRejected = true
                            }
                            Log.w(TAG, "Silent FirebaseAuth restore notice: ${task.exception?.message}")
                            cont.resume(null)
                        }
                    }
            }
            if (signedInUser != null) {
                _currentFirebaseUser.value = signedInUser
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "restoreSessionIfNeeded error: ${e.message}")
            false
        }
    }

    // =========================================================================
    // 2. High-Level Typed Messaging API (WhatsApp/Telegram-Grade)
    // =========================================================================

    /**
     * Optimistically sends a message or media attachment with strict per-conversation
     * monotonic ordering.
     */
    suspend fun sendMessage(
        conversationId: String,
        type: String = "text",
        content: String? = null,
        mediaUrl: String? = null,
        localFilePath: String? = null,
        mediaDurationSeconds: Int = 0,
        mediaFileSize: Long = 0L,
        mediaMimeType: String? = null,
        recipientId: String? = null,
        replyToId: String? = null,
        replyToSenderId: String? = null,
        replyToSenderName: String? = null,
        replyToText: String? = null,
        replyToType: String? = null,
        isForwarded: Boolean = false,
        forwardedFromName: String? = null
    ): MessageEntity {
        return outbox.enqueueMessage(
            conversationId = conversationId,
            type = type,
            content = content,
            mediaUrl = mediaUrl,
            localFilePath = localFilePath,
            mediaDurationSeconds = mediaDurationSeconds,
            mediaFileSize = mediaFileSize,
            mediaMimeType = mediaMimeType,
            recipientId = recipientId,
            replyToId = replyToId,
            replyToSenderId = replyToSenderId,
            replyToSenderName = replyToSenderName,
            replyToText = replyToText,
            replyToType = replyToType,
            isForwarded = isForwarded,
            forwardedFromName = forwardedFromName
        )
    }

    /**
     * Subscribes to real-time incoming messages for a conversation.
     * Routes automatically through ConversationInboxProcessor for deduplication and strict ordering.
     */
    fun subscribeConversation(conversationId: String): Flow<Message> = callbackFlow {
        ensureBoundForCurrentUser()
        val convMessagesRef = FirebaseManager.messagesRef.child(conversationId)
        try {
            convMessagesRef.keepSynced(true)
        } catch (_: Exception) {}
        val messagesQuery = convMessagesRef
            .orderByChild("server_timestamp")
            .limitToLast(150)

        val incomingChannel = Channel<Message>(Channel.UNLIMITED)
        val processorJob = launch {
            for (msg in incomingChannel) {
                try {
                    val accepted = inbox.processIncomingMessage(conversationId, msg)
                    if (accepted) {
                        trySend(msg)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Sequential inbox processing notice: ${e.message}")
                }
            }
        }

        var needsReattachOnAuth = false

        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val msg = parseMessageSnapshot(snapshot, conversationId)
                incomingChannel.trySend(msg)
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                val msg = parseMessageSnapshot(snapshot, conversationId)
                incomingChannel.trySend(msg)
            }

            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "Conversation subscription cancelled ($conversationId) code=${error.code}: ${error.message}")
                needsReattachOnAuth = true
                if (error.code == DatabaseError.PERMISSION_DENIED) {
                    launch { restoreSessionIfNeeded() }
                }
            }
        }

        val listenerEntry = messagesQuery to listener
        activeConversationListeners.put(conversationId, listenerEntry)?.let { (oldQuery, oldListener) ->
            try {
                oldQuery.removeEventListener(oldListener)
            } catch (_: Exception) {}
        }
        messagesQuery.addChildEventListener(listener)

        val authRecoveryJob = launch {
            var hadUser = FirebaseManager.auth?.currentUser != null
            currentFirebaseUser.collect { fbUser ->
                if (fbUser != null && (needsReattachOnAuth || !hadUser)) {
                    needsReattachOnAuth = false
                    hadUser = true
                    try {
                        messagesQuery.removeEventListener(listener)
                    } catch (_: Exception) {}
                    try {
                        messagesQuery.addChildEventListener(listener)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to reattach conversation listener: ${e.message}")
                    }
                } else if (fbUser == null) {
                    hadUser = false
                }
            }
        }

        awaitClose {
            authRecoveryJob.cancel()
            try {
                messagesQuery.removeEventListener(listener)
            } catch (_: Exception) {}
            try {
                convMessagesRef.keepSynced(false)
            } catch (_: Exception) {}
            activeConversationListeners.remove(conversationId, listenerEntry)
            incomingChannel.close()
            processorJob.cancel()
        }
    }

    // =========================================================================
    // 3. Firebase Storage Media Uploads (aligned with storage.rules)
    // =========================================================================

    private fun resolveStorageFolder(bucket: String): Pair<String, Long> {
        return when (bucket) {
            Constants.BUCKET_AVATARS -> "avatars" to 25L * 1024L * 1024L
            Constants.BUCKET_IMAGES -> "chat_images" to 50L * 1024L * 1024L
            Constants.BUCKET_AUDIO,
            Constants.BUCKET_VOICE_CHAT,
            Constants.BUCKET_VOICE_MESSAGES -> "chat_audio" to 50L * 1024L * 1024L
            Constants.BUCKET_VIDEOS -> "chat_videos" to 100L * 1024L * 1024L
            else -> "chat_attachments" to 100L * 1024L * 1024L
        }
    }

    private fun resolveExtensionForMime(fileName: String, mimeType: String): String {
        val fromName = fileName.substringAfterLast('.', "").lowercase()
        if (fromName.isNotBlank() && fromName.length <= 5 && fromName.all { it.isLetterOrDigit() }) {
            return fromName
        }
        return when (mimeType.lowercase()) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/jpeg", "image/jpg" -> "jpg"
            "audio/aac" -> "aac"
            "audio/ogg" -> "ogg"
            "audio/wav" -> "wav"
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/mp4", "audio/m4a" -> "m4a"
            "video/webm" -> "webm"
            "video/3gpp" -> "3gp"
            "video/mp4" -> "mp4"
            else -> "bin"
        }
    }

    private fun formatStorageUploadError(error: Throwable?): String {
        if (error is com.google.firebase.storage.StorageException) {
            return when (error.errorCode) {
                com.google.firebase.storage.StorageException.ERROR_BUCKET_NOT_FOUND,
                com.google.firebase.storage.StorageException.ERROR_PROJECT_NOT_FOUND ->
                    "Cloud storage is not configured for this project yet."
                com.google.firebase.storage.StorageException.ERROR_NOT_AUTHENTICATED,
                com.google.firebase.storage.StorageException.ERROR_NOT_AUTHORIZED ->
                    "Permission denied while uploading media. Please sign in again."
                com.google.firebase.storage.StorageException.ERROR_QUOTA_EXCEEDED ->
                    "Storage quota exceeded. Please try again later."
                com.google.firebase.storage.StorageException.ERROR_RETRY_LIMIT_EXCEEDED ->
                    "Upload timed out. Check your connection and retry."
                else -> error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: ServiceLocator.getString(R.string.common_media_uploads_unavailable)
            }
        }
        return error?.localizedMessage?.takeIf { it.isNotBlank() }
            ?: ServiceLocator.getString(R.string.common_media_uploads_unavailable)
    }

    suspend fun uploadFile(
        file: File,
        mimeType: String,
        bucket: String = Constants.BUCKET_IMAGES,
        onProgress: (Float) -> Unit = {}
    ): Resource<String> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) {
            return@withContext Resource.Error("Selected file is missing or empty.")
        }
        val uid = FirebaseManager.auth?.currentUser?.uid
            ?: ServiceLocator.sessionManager.getUserId()
            ?: return@withContext Resource.Error("Please sign in to upload media.")
        val (folder, maxBytes) = resolveStorageFolder(bucket)
        if (file.length() > maxBytes) {
            val maxMb = maxBytes / (1024L * 1024L)
            return@withContext Resource.Error("File exceeds the ${maxMb} MB limit.")
        }
        val storageInstance = FirebaseManager.getStorage()
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_media_uploads_unavailable))
        val ext = resolveExtensionForMime(file.name, mimeType)
        val remotePath = "$folder/$uid/${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.$ext"
        val ref = storageInstance.reference.child(remotePath)
        val metadata = com.google.firebase.storage.StorageMetadata.Builder()
            .setContentType(mimeType.ifBlank { "application/octet-stream" })
            .build()

        suspendCancellableCoroutine<Resource<String>> { cont ->
            try {
                val task = ref.putFile(android.net.Uri.fromFile(file), metadata)
                task.addOnProgressListener { snap ->
                    val total = snap.totalByteCount
                    if (total > 0L) {
                        onProgress((snap.bytesTransferred.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    }
                }.addOnSuccessListener {
                    ref.downloadUrl
                        .addOnSuccessListener { uri ->
                            onProgress(1f)
                            if (cont.isActive) cont.resume(Resource.Success(uri.toString()))
                        }
                        .addOnFailureListener { urlErr ->
                            Log.w(TAG, "Failed to resolve download URL for $remotePath: ${urlErr.message}")
                            if (cont.isActive) cont.resume(Resource.Error(formatStorageUploadError(urlErr), urlErr))
                        }
                }.addOnFailureListener { uploadErr ->
                    Log.w(TAG, "Firebase Storage upload failed for $remotePath: ${uploadErr.message}")
                    if (cont.isActive) cont.resume(Resource.Error(formatStorageUploadError(uploadErr), uploadErr))
                }
                cont.invokeOnCancellation {
                    try {
                        task.cancel()
                    } catch (_: Throwable) {}
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Unable to start upload for $remotePath: ${t.message}")
                if (cont.isActive) cont.resume(Resource.Error(formatStorageUploadError(t), t))
            }
        }
    }

    private suspend fun uploadFileInternal(
        file: File,
        mimeType: String,
        bucket: String,
        onProgress: (Float) -> Unit
    ): String? {
        return when (val res = uploadFile(file, mimeType, bucket, onProgress)) {
            is Resource.Success -> res.data
            else -> null
        }
    }

    suspend fun uploadBytes(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        bucket: String = Constants.BUCKET_IMAGES
    ): Resource<String> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) {
            return@withContext Resource.Error("File data is empty.")
        }
        val uid = FirebaseManager.auth?.currentUser?.uid
            ?: ServiceLocator.sessionManager.getUserId()
            ?: return@withContext Resource.Error("Please sign in to upload media.")
        val (folder, maxBytes) = resolveStorageFolder(bucket)
        if (bytes.size.toLong() > maxBytes) {
            val maxMb = maxBytes / (1024L * 1024L)
            return@withContext Resource.Error("File exceeds the ${maxMb} MB limit.")
        }
        val storageInstance = FirebaseManager.getStorage()
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_media_uploads_unavailable))
        val ext = resolveExtensionForMime(fileName, mimeType)
        val remotePath = "$folder/$uid/${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.$ext"
        val ref = storageInstance.reference.child(remotePath)
        val metadata = com.google.firebase.storage.StorageMetadata.Builder()
            .setContentType(mimeType.ifBlank { "application/octet-stream" })
            .build()

        suspendCancellableCoroutine<Resource<String>> { cont ->
            try {
                val task = ref.putBytes(bytes, metadata)
                task.addOnSuccessListener {
                    ref.downloadUrl
                        .addOnSuccessListener { uri ->
                            if (cont.isActive) cont.resume(Resource.Success(uri.toString()))
                        }
                        .addOnFailureListener { urlErr ->
                            if (cont.isActive) cont.resume(Resource.Error(formatStorageUploadError(urlErr), urlErr))
                        }
                }.addOnFailureListener { uploadErr ->
                    Log.w(TAG, "Firebase Storage byte upload failed for $remotePath: ${uploadErr.message}")
                    if (cont.isActive) cont.resume(Resource.Error(formatStorageUploadError(uploadErr), uploadErr))
                }
                cont.invokeOnCancellation {
                    try {
                        task.cancel()
                    } catch (_: Throwable) {}
                }
            } catch (t: Throwable) {
                if (cont.isActive) cont.resume(Resource.Error(formatStorageUploadError(t), t))
            }
        }
    }

    /**
     * Resolves a storage path or URL to a playable/downloadable URL.
     */
    fun getFileUrl(fileIdOrPath: String, bucket: String? = null): String {
        if (fileIdOrPath.startsWith("http://") || fileIdOrPath.startsWith("https://")) {
            return fileIdOrPath
        }
        val folder = resolveStorageFolder(bucket ?: Constants.BUCKET_IMAGES).first
        val encodedPath = java.net.URLEncoder.encode("$folder/$fileIdOrPath", "UTF-8").replace("+", "%20")
        return "https://firebasestorage.googleapis.com/v0/b/${FirebaseManager.STORAGE_BUCKET}/o/$encodedPath?alt=media"
    }

    // =========================================================================
    // 4. Low-Level Server Dispatch & Acks
    // =========================================================================

    private suspend fun dispatchMessageToServer(message: MessageEntity): ConversationOutboxQueue.ServerAck? =
        withContext(Dispatchers.IO) {
            if (FirebaseManager.auth?.currentUser == null) {
                restoreSessionIfNeeded()
            }
            val conversationId = message.conversationId
            val messageId = message.id
            val fbUid = FirebaseManager.auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
            val senderId = fbUid ?: message.senderId
            val estimatedNow = estimatedServerTimeMs()
            val nowIso = DateTimeUtils.formatIsoFromEpochMs(estimatedNow)

            val targetRecipientId = extractRecipientId(conversationId, senderId)

            val displaySummary = when (message.type) {
                "image" -> "📷 Photo"
                "audio" -> "🎤 Voice message"
                "video" -> "📹 Video"
                "file" -> "📎 Document"
                else -> message.content ?: "Message"
            }

            val bucketId = when (message.type) {
                "image" -> Constants.BUCKET_IMAGES
                "audio" -> Constants.BUCKET_AUDIO
                "video" -> Constants.BUCKET_VIDEOS
                else -> Constants.BUCKET_ATTACHMENTS
            }

            val msgData = HashMap<String, Any?>()
            msgData["id"] = messageId
            msgData["conversation_id"] = conversationId
            msgData["sender_id"] = senderId
            msgData["type"] = message.type
            msgData["content"] = message.content ?: displaySummary
            msgData["media_url"] = message.mediaUrl
            msgData["media_bucket"] = bucketId
            msgData["media_duration_seconds"] = message.mediaDurationSeconds
            msgData["media_file_size"] = message.mediaFileSize
            msgData["seq"] = message.seq
            msgData["status"] = "sent"
            msgData["created_at"] = nowIso
            msgData["server_timestamp"] = ServerValue.TIMESTAMP
            if (message.isForwarded) {
                msgData["is_forwarded"] = true
                message.forwardedFromName?.takeIf { it.isNotBlank() }?.let {
                    msgData["forwarded_from_name"] = it
                }
            }
            if (!message.replyToId.isNullOrBlank()) {
                msgData["reply_to_id"] = message.replyToId
                message.replyToSenderId?.takeIf { it.isNotBlank() }?.let {
                    msgData["reply_to_sender_id"] = it
                }
                message.replyToSenderName?.takeIf { it.isNotBlank() }?.let {
                    msgData["reply_to_sender_name"] = it
                }
                message.replyToText?.let {
                    msgData["reply_to_text"] = it
                }
                message.replyToType?.takeIf { it.isNotBlank() }?.let {
                    msgData["reply_to_type"] = it
                }
            }

            val updates = HashMap<String, Any?>()
            updates["/messages/$conversationId/$messageId"] = msgData

            if (targetRecipientId.isNotBlank() && targetRecipientId != conversationId) {
                // Ensure sender conversation node exists and unhides any prior deletion without resetting clear watermark
                updates["/conversations/$senderId/$targetRecipientId/id"] = conversationId
                updates["/conversations/$senderId/$targetRecipientId/type"] = "direct"
                updates["/conversations/$senderId/$targetRecipientId/participant1_id"] = senderId
                updates["/conversations/$senderId/$targetRecipientId/participant2_id"] = targetRecipientId
                updates["/conversations/$senderId/$targetRecipientId/other_user_id"] = targetRecipientId
                updates["/conversations/$senderId/$targetRecipientId/last_message_text"] = displaySummary
                updates["/conversations/$senderId/$targetRecipientId/last_message_at"] = nowIso
                updates["/conversations/$senderId/$targetRecipientId/last_message_sender_id"] = senderId
                updates["/conversations/$senderId/$targetRecipientId/unread_count"] = 0
                updates["/conversations/$senderId/$targetRecipientId/is_deleted_for_user"] = false

                updates["/conversations/$targetRecipientId/$senderId/id"] = conversationId
                updates["/conversations/$targetRecipientId/$senderId/type"] = "direct"
                updates["/conversations/$targetRecipientId/$senderId/participant1_id"] = targetRecipientId
                updates["/conversations/$targetRecipientId/$senderId/participant2_id"] = senderId
                updates["/conversations/$targetRecipientId/$senderId/other_user_id"] = senderId
                updates["/conversations/$targetRecipientId/$senderId/last_message_text"] = displaySummary
                updates["/conversations/$targetRecipientId/$senderId/last_message_at"] = nowIso
                updates["/conversations/$targetRecipientId/$senderId/last_message_sender_id"] = senderId
                updates["/conversations/$targetRecipientId/$senderId/unread_count"] = ServerValue.increment(1)
                updates["/conversations/$targetRecipientId/$senderId/is_deleted_for_user"] = false
            }

            val success = updateChildrenSuspend(FirebaseManager.database.reference, updates)
            if (success) {
                val confirmedServerTs = fetchConfirmedServerTimestamp(conversationId, messageId) ?: estimatedNow
                try {
                    val uid = appContext?.let { SessionManager(it).getUserId() } ?: senderId
                    appContext?.let { ctx ->
                        OpenChatDatabase.getInstance(ctx, uid).conversationDao()
                            .updateLastMessage(
                                conversationId,
                                displaySummary,
                                DateTimeUtils.formatIsoFromEpochMs(confirmedServerTs),
                                senderId
                            )
                    }
                } catch (_: Exception) {}
                ConversationOutboxQueue.ServerAck(
                    messageId = messageId,
                    serverTimestampMs = confirmedServerTs,
                    mediaUrl = message.mediaUrl
                )
            } else {
                null
            }
        }

    private suspend fun fetchConfirmedServerTimestamp(conversationId: String, messageId: String): Long? {
        return try {
            kotlinx.coroutines.withTimeoutOrNull(1500L) {
                suspendCancellableCoroutine { cont ->
                    FirebaseManager.messagesRef.child(conversationId).child(messageId).child("server_timestamp")
                        .addListenerForSingleValueEvent(object : ValueEventListener {
                            override fun onDataChange(snapshot: DataSnapshot) {
                                if (cont.isActive) {
                                    cont.resume((snapshot.value as? Number)?.toLong())
                                }
                            }
                            override fun onCancelled(error: DatabaseError) {
                                if (cont.isActive) cont.resume(null)
                            }
                        })
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun updateChildrenSuspend(ref: DatabaseReference, updates: Map<String, Any?>): Boolean =
        suspendCancellableCoroutine { cont ->
            ref.updateChildren(updates) { error, _ ->
                if (error != null) {
                    Log.w(TAG, "updateChildren failed code=${error.code}: ${error.message}")
                }
                if (cont.isActive) {
                    cont.resume(error == null)
                }
            }
        }

    private fun extractRecipientId(conversationId: String, currentUserId: String): String {
        return if (conversationId.startsWith("direct_")) {
            val parts = conversationId.removePrefix("direct_").split("_")
            parts.firstOrNull { it != currentUserId } ?: conversationId
        } else {
            conversationId
        }
    }

    private fun parseMessageSnapshot(snapshot: DataSnapshot, conversationId: String): Message {
        return MessageSnapshotParser.parse(snapshot, conversationId, outboxStatus = "sent")
    }

    /**
     * Send push notification via Firebase Realtime Database notifications queue.
     * Triggers recipient's FirebaseMessaging / Notification listener even when offline/closed.
     */
    suspend fun sendPushNotification(
        recipientId: String,
        title: String,
        body: String,
        data: Map<String, String> = emptyMap()
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val senderUid = FirebaseManager.auth?.currentUser?.uid
                ?: appContext?.let { safeCurrentUid(it) }
                ?: data["sender_id"]
                ?: data["accepter_id"]
            val notifId = UUID.randomUUID().toString()
            val notifData = HashMap<String, Any?>()
            data.forEach { (key, value) ->
                if (key.isNotBlank()) {
                    notifData[key] = value
                }
            }
            notifData["id"] = notifId
            if (!senderUid.isNullOrBlank()) {
                notifData["sender_id"] = senderUid
            }
            notifData["title"] = title
            notifData["body"] = body
            notifData["data"] = data
            notifData["timestamp"] = ServerValue.TIMESTAMP

            val updates = mapOf<String, Any?>("/notifications/$recipientId/$notifId" to notifData)
            updateChildrenSuspend(FirebaseManager.database.reference, updates)
        } catch (e: Exception) {
            Log.w(TAG, "Push notification dispatch notice: ${e.message}")
            false
        }
    }

    /**
     * Typed facade API to initiate or update a WebRTC call session.
     */
    suspend fun startCall(
        receiverId: String,
        callType: String = "audio"
    ): Resource<CallSession> {
        return if (callType == "video") {
            com.msi.openchat.feature.videocall.VideoCallSignaling(
                ServiceLocator.sessionManager
            ).createVideoCall(receiverId, ServiceLocator.getString(R.string.home_openchat_contact))
        } else {
            ServiceLocator.callRepository.initiateAudioCall(receiverId)
        }
    }

    /**
     * Resolves avatar URL for a profile or user, returning null if missing so UI falls back to initials.
     */
    fun getAvatarUrl(profile: Profile?): String? {
        if (profile?.isDeleted == true) return null
        return profile?.avatarUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: profile?.avatar?.trim()?.takeIf { it.isNotBlank() }
    }

    // =========================================================================
    // 5. Centralized Event-Driven Dispatch & Idempotency
    // =========================================================================

    /**
     * Callback boundary used by [dispatchIncomingEvent] so routing, deduplication,
     * and validation can be unit-tested cleanly without triggering live Firebase calls.
     */
    interface IncomingEventHandler {
        fun onMessage(event: IncomingEvent)
        fun onAudioCall(event: IncomingEvent)
        fun onVideoCall(event: IncomingEvent)
        fun onCallCancel(event: IncomingEvent)
        fun onMissedAudioCall(event: IncomingEvent)
        fun onMissedVideoCall(event: IncomingEvent)
        fun onFriendRequest(event: IncomingEvent)
        fun onFriendAccepted(event: IncomingEvent)
        fun onNewFriend(event: IncomingEvent)
        fun onAnnouncement(event: IncomingEvent)
        fun onAppUpdate(event: IncomingEvent)
        fun onSecurityAlert(event: IncomingEvent)
        fun onAccountImportant(event: IncomingEvent)
        fun onSync(event: IncomingEvent)
    }

    fun resetEventDeduplicationForTests() {
        eventDeduplicator.clear()
    }

    /**
     * Single centralized dispatcher for incoming push (FCM) and realtime (RTDB) events.
     * Validates authentication, recipient UID, payload completeness, priority, and idempotency
     * before routing to the appropriate isolated handler.
     */
    fun dispatchIncomingEvent(
        context: Context,
        event: IncomingEvent,
        authenticatedUidOverride: String? = null,
        isCallBusyOverride: Boolean? = null,
        handler: IncomingEventHandler = DefaultIncomingEventHandler(context.applicationContext)
    ): IncomingEvent.DispatchResult {
        val currentUid = authenticatedUidOverride ?: safeCurrentUid(context)
        if (currentUid.isNullOrBlank()) {
            Log.d(TAG, "Ignored incoming event ${event.type} (unauthenticated session)")
            return IncomingEvent.DispatchResult.IGNORED_UNAUTHENTICATED
        }

        // Strict recipient check when sender supplies a target UID
        val targetUid = event.recipientId
        if (!targetUid.isNullOrBlank() && targetUid != currentUid) {
            Log.w(TAG, "Rejected incoming event ${event.type}: recipient mismatch")
            return IncomingEvent.DispatchResult.IGNORED_WRONG_RECIPIENT
        }

        // Validate required call identifiers before routing to call handlers
        if ((event.type == IncomingEvent.Type.AUDIO_CALL || event.type == IncomingEvent.Type.VIDEO_CALL) &&
            event.callId.isBlank()
        ) {
            return IncomingEvent.DispatchResult.IGNORED_INVALID_PAYLOAD
        }

        // Require high priority for time-sensitive FCM call alerts (RTDB active listeners are already live)
        if (event.source == IncomingEvent.SOURCE_FCM &&
            (event.type == IncomingEvent.Type.AUDIO_CALL || event.type == IncomingEvent.Type.VIDEO_CALL) &&
            !event.isHighPriority
        ) {
            Log.w(TAG, "Deferred non-high-priority FCM call event ${event.callId} to WorkManager sync")
            handler.onSync(event)
            return IncomingEvent.DispatchResult.IGNORED_LOW_PRIORITY
        }

        // Idempotency check across FCM/RTDB/retries
        if (event.eventId.isNotBlank() && !eventDeduplicator.shouldProcess(event.eventId)) {
            Log.d(TAG, "Skipped duplicate incoming event id=${event.eventId}")
            return IncomingEvent.DispatchResult.IGNORED_DUPLICATE
        }

        val isBusy = isCallBusyOverride ?: (
            com.msi.openchat.service.call.CallSessionGuard.isAnyCallActive() ||
                com.msi.openchat.service.call.CallSessionCoordinator.isActive() ||
                com.msi.openchat.feature.videocall.VideoCallManager.isCallActive()
            )

        when (event.type) {
            IncomingEvent.Type.VIDEO_CALL -> {
                if (!com.msi.openchat.service.call.CallSessionGuard.isVideoCall(event.callId, event.callType)) {
                    if (isBusy) return IncomingEvent.DispatchResult.IGNORED_BUSY
                    handler.onAudioCall(event)
                } else {
                    if (isBusy) return IncomingEvent.DispatchResult.IGNORED_BUSY
                    handler.onVideoCall(event)
                }
            }
            IncomingEvent.Type.AUDIO_CALL -> {
                if (com.msi.openchat.service.call.CallSessionGuard.isVideoCall(event.callId, event.callType)) {
                    if (isBusy) return IncomingEvent.DispatchResult.IGNORED_BUSY
                    handler.onVideoCall(event)
                } else {
                    if (isBusy) return IncomingEvent.DispatchResult.IGNORED_BUSY
                    handler.onAudioCall(event)
                }
            }
            IncomingEvent.Type.CALL_CANCEL -> handler.onCallCancel(event)
            IncomingEvent.Type.MISSED_AUDIO_CALL -> handler.onMissedAudioCall(event)
            IncomingEvent.Type.MISSED_VIDEO_CALL -> handler.onMissedVideoCall(event)
            IncomingEvent.Type.MESSAGE -> handler.onMessage(event)
            IncomingEvent.Type.UNKNOWN -> {
                Log.w(TAG, "Ignored unknown incoming event type")
                return IncomingEvent.DispatchResult.IGNORED_INVALID_PAYLOAD
            }
            IncomingEvent.Type.FRIEND_REQUEST -> handler.onFriendRequest(event)
            IncomingEvent.Type.FRIEND_ACCEPTED -> handler.onFriendAccepted(event)
            IncomingEvent.Type.NEW_FRIEND -> handler.onNewFriend(event)
            IncomingEvent.Type.ANNOUNCEMENT -> handler.onAnnouncement(event)
            IncomingEvent.Type.APP_UPDATE -> handler.onAppUpdate(event)
            IncomingEvent.Type.SECURITY_ALERT -> handler.onSecurityAlert(event)
            IncomingEvent.Type.ACCOUNT_IMPORTANT -> handler.onAccountImportant(event)
            IncomingEvent.Type.SYNC -> handler.onSync(event)
        }
        return IncomingEvent.DispatchResult.HANDLED
    }

    fun shouldProcessMissedCallOnce(key: String): Boolean {
        if (key.isBlank()) return true
        return eventDeduplicator.shouldProcess("MISSED_CALL:$key")
    }

    private class DefaultIncomingEventHandler(
        private val appContext: Context
    ) : IncomingEventHandler {

        override fun onMessage(event: IncomingEvent) {
            val convId = event.conversationId
            if (convId.isNotBlank() && event.source == IncomingEvent.SOURCE_FCM) {
                try {
                    ServiceLocator.initialize(appContext)
                    kotlinx.coroutines.runBlocking {
                        kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                            ensureAuthenticatedForBackgroundSync()
                            if (com.msi.openchat.core.common.ActiveChatTracker.isActivelyViewing(convId)) {
                                ServiceLocator.chatRepository.markMessagesAsRead(convId)
                            } else {
                                ServiceLocator.chatRepository.markMessagesAsDelivered(convId)
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Background delivery ack failed for conv=$convId: ${e.message}")
                }
            }
            if (!com.msi.openchat.core.common.ActiveChatTracker.isActivelyViewing(convId)) {
                com.msi.openchat.service.notification.OpenChatNotificationManager.showMessageNotification(
                    context = appContext,
                    conversationId = convId,
                    senderId = event.senderId,
                    senderName = event.title.ifBlank { appContext.getString(R.string.app_name) },
                    content = event.body.ifBlank { appContext.getString(R.string.notif_new_update) },
                    messageType = event.messageType,
                    isGroupMessage = event.isGroupMessage
                )
            }
        }

        override fun onAudioCall(event: IncomingEvent) {
            val callerName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            if (event.source == IncomingEvent.SOURCE_FCM && event.callId.isNotBlank()) {
                val shouldRing = try {
                    ServiceLocator.initialize(appContext)
                    kotlinx.coroutines.runBlocking {
                        kotlinx.coroutines.withTimeoutOrNull(4_500L) {
                            ensureAuthenticatedForBackgroundSync()
                            val check = ServiceLocator.callRepository.verifyActiveAudioInvitation(event.callId)
                            if (check.verdict != com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.VALID_RING) {
                                val myUid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId().orEmpty()
                                if (myUid.isNotBlank()) ServiceLocator.callRepository.clearIncomingAudioCall(myUid)
                                val notifyMissed = com.msi.openchat.service.call.CallInvitationValidator.shouldNotifyMissedCall(
                                    status = check.status,
                                    connectedAtRaw = check.connectedAt,
                                    wasStaleExpired = check.verdict == com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.STALE_EXPIRED
                                )
                                if (notifyMissed && shouldProcessMissedCallOnce("audio_${event.callId}")) {
                                    com.msi.openchat.service.notification.OpenChatNotificationManager.showMissedCallNotification(appContext, callerName)
                                }
                                false
                            } else {
                                true
                            }
                        } ?: false
                    }
                } catch (_: Exception) {
                    false
                }
                if (!shouldRing) {
                    Log.i(TAG, "Suppressed ghost/stale FCM AUDIO call=${event.callId}")
                    return
                }
            }
            com.msi.openchat.service.notification.OpenChatNotificationManager.showIncomingCallNotification(
                context = appContext,
                callId = event.callId,
                callerId = event.senderId,
                callerName = callerName
            )
        }

        override fun onVideoCall(event: IncomingEvent) {
            val callerName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            if (event.source == IncomingEvent.SOURCE_FCM && event.callId.isNotBlank()) {
                val shouldRing = try {
                    ServiceLocator.initialize(appContext)
                    kotlinx.coroutines.runBlocking {
                        kotlinx.coroutines.withTimeoutOrNull(4_500L) {
                            ensureAuthenticatedForBackgroundSync()
                            val signaling = com.msi.openchat.feature.videocall.VideoCallSignaling(ServiceLocator.sessionManager)
                            val check = signaling.verifyActiveVideoInvitation(event.callId)
                            if (check.verdict != com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.VALID_RING) {
                                val myUid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId().orEmpty()
                                if (myUid.isNotBlank()) signaling.clearIncomingVideoCall(myUid)
                                val notifyMissed = com.msi.openchat.service.call.CallInvitationValidator.shouldNotifyMissedCall(
                                    status = check.status,
                                    connectedAtRaw = check.connectedAt,
                                    wasStaleExpired = check.verdict == com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.STALE_EXPIRED
                                )
                                if (notifyMissed && shouldProcessMissedCallOnce("video_${event.callId}")) {
                                    com.msi.openchat.service.notification.OpenChatNotificationManager.showMissedVideoCallNotification(appContext, callerName)
                                }
                                false
                            } else {
                                true
                            }
                        } ?: false
                    }
                } catch (_: Exception) {
                    false
                }
                if (!shouldRing) {
                    Log.i(TAG, "Suppressed ghost/stale FCM VIDEO call=${event.callId}")
                    return
                }
            }
            com.msi.openchat.service.notification.OpenChatNotificationManager.showIncomingVideoCallNotification(
                context = appContext,
                callId = event.callId,
                callerId = event.senderId,
                callerName = callerName
            )
        }

        override fun onCallCancel(event: IncomingEvent) {
            if (com.msi.openchat.service.call.CallSessionGuard.isVideoCall(event.callId, event.callType)) {
                com.msi.openchat.service.notification.OpenChatNotificationManager.cancelIncomingVideoCallNotification(appContext)
            } else if (com.msi.openchat.service.call.CallSessionGuard.isAudioCallId(event.callId)) {
                com.msi.openchat.service.notification.OpenChatNotificationManager.cancelIncomingCallNotification(appContext)
            } else {
                com.msi.openchat.service.notification.OpenChatNotificationManager.cancelIncomingCallNotification(appContext)
                com.msi.openchat.service.notification.OpenChatNotificationManager.cancelIncomingVideoCallNotification(appContext)
            }
        }

        override fun onMissedAudioCall(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showMissedCallNotification(
                appContext,
                event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            )
        }

        override fun onMissedVideoCall(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showMissedVideoCallNotification(
                appContext,
                event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            )
        }

        override fun onFriendRequest(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showFriendRequestNotification(
                context = appContext,
                requestId = event.requestId,
                senderId = event.senderId,
                senderName = event.senderName.ifBlank { appContext.getString(R.string.common_someone) }
            )
        }

        override fun onFriendAccepted(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showFriendAcceptedNotification(
                context = appContext,
                conversationId = event.conversationId,
                friendId = event.senderId,
                friendName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            )
        }

        override fun onNewFriend(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showNewFriendAddedNotification(
                context = appContext,
                friendId = event.senderId,
                friendName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) },
                conversationId = event.conversationId
            )
        }

        override fun onAnnouncement(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showAnnouncementNotification(
                appContext, event.title, event.body
            )
        }

        override fun onAppUpdate(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showAppUpdateNotification(
                appContext, event.title, event.body
            )
        }

        override fun onSecurityAlert(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showSecurityAlertNotification(
                appContext, event.title, event.body
            )
        }

        override fun onAccountImportant(event: IncomingEvent) {
            com.msi.openchat.service.notification.OpenChatNotificationManager.showImportantAccountNotification(
                appContext, event.title, event.body
            )
        }

        override fun onSync(event: IncomingEvent) {
            try {
                com.msi.openchat.service.sync.DataSyncWorker.triggerImmediateSync(appContext)
            } catch (e: Exception) {
                Log.w(TAG, "Failed enqueueing WorkManager sync from event dispatch: ${e.message}")
            }
        }
    }
}
