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
 * Future plug-in interface for bucket-only Nhost Storage.
 * Kept here as a clean placeholder for future bucket-only storage without auth/GraphQL.
 */
interface NhostStorageClient {
    suspend fun uploadFile(file: File, mimeType: String, bucket: String): Resource<String>
    suspend fun uploadBytes(bytes: ByteArray, fileName: String, mimeType: String, bucket: String): Resource<String>
    fun getFileUrl(fileIdOrPath: String, bucket: String? = null): String
}

/**
 * BackendManager
 *
 * WhatsApp/Telegram-Grade Unified Backend Layer for OpenChat:
 * - Firebase is the ONLY backend (Auth, Database/Firestore, FCM/push, and Realtime listeners).
 * - Safe, idempotent initialization with offline persistence enabled.
 * - Single source of truth: StateFlow<ConnectionState> (Connected, Reconnecting, Offline).
 * - Exposes high-level typed messaging, call session coordination, presence, and profile sync.
 * - Media uploads locked with "Media uploads are temporarily unavailable".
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
    private var heartbeatJob: Job? = null
    @Volatile
    private var isNetworkAvailable = false
    @Volatile
    private var isFirebaseConnected = false
    @Volatile
    private var lastReauthAttemptAtMs: Long = 0L
    @Volatile
    private var reauthCredentialsRejected: Boolean = false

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

            // 4. Setup Network & Firebase Connection Observers
            setupNetworkMonitoring(appCtx)
            setupFirebaseConnectionObserver()
            startHeartbeatMonitor()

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
                    val ctx = appContext
                    val uid = if (ctx != null) safeCurrentUid(ctx) else FirebaseManager.auth?.currentUser?.uid
                    if (!uid.isNullOrBlank() && !token.isNullOrBlank()) {
                        FirebaseManager.usersRef.child(uid).child("fcm_token").setValue(token)
                        Log.d(TAG, "FCM token updated successfully")
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "FCM token refresh notice: ${e.message}")
        }
    }

    fun onUserLoggedOut() {
        synchronized(this) {
            val listenersSnapshot = activeConversationListeners.values.toList()
            activeConversationListeners.clear()
            listenersSnapshot.forEach { (query, listener) ->
                try {
                    query.removeEventListener(listener)
                } catch (_: Exception) {}
            }
            heartbeatJob?.cancel()
            heartbeatJob = null
            outboxQueue?.clearAllQueues()
            outboxQueue = null
            inboxProcessor = null
            boundUserKey = null
            boundContext = null
            lastReauthAttemptAtMs = 0L
            reauthCredentialsRejected = false
            _connectionState.value = ConnectionState.Offline
            _currentFirebaseUser.value = null
            Log.i(TAG, "BackendManager listeners, outbox, and session cleared on user logout")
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
            bindSubsystemsLocked(appCtx, newUserId)
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                isNetworkAvailable = evaluateNetworkAvailability(cm)
            }
            if (heartbeatJob?.isActive != true) {
                startHeartbeatMonitor()
            }
            refreshFcmToken()
            recomputeConnectionState()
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

    private fun setupNetworkMonitoring(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        isNetworkAvailable = evaluateNetworkAvailability(cm)
        recomputeConnectionState()

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Log.d(TAG, "Network interface connected")
                val wasAvailable = isNetworkAvailable
                isNetworkAvailable = true
                recomputeConnectionState()
                if (!wasAvailable || !isFirebaseConnected) {
                    onNetworkRestored()
                }
            }

            override fun onLost(network: Network) {
                val stillAvailable = evaluateNetworkAvailability(cm)
                Log.d(TAG, "Network interface lost (stillAvailable=$stillAvailable)")
                isNetworkAvailable = stillAvailable
                recomputeConnectionState()
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val wasAvailable = isNetworkAvailable
                val nowAvailable = evaluateNetworkAvailability(cm)
                if (nowAvailable != wasAvailable) {
                    isNetworkAvailable = nowAvailable
                    recomputeConnectionState()
                    if (nowAvailable) {
                        onNetworkRestored()
                    }
                }
            }
        })
    }

    private fun setupFirebaseConnectionObserver() {
        try {
            val connectedRef = FirebaseManager.database.getReference(".info/connected")
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val connected = snapshot.getValue(Boolean::class.java) ?: false
                    isFirebaseConnected = connected
                    Log.d(TAG, "Firebase .info/connected updated: $connected")
                    recomputeConnectionState()
                    if (connected) {
                        onNetworkRestored()
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(TAG, "Firebase connection observer cancelled: ${error.message}")
                }
            }
            connectedRef.addValueEventListener(listener)
            firebaseConnectedListener = listener

            val offsetRef = FirebaseManager.database.getReference(".info/serverTimeOffset")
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
            Log.w(TAG, "Error attaching Firebase connection observer: ${e.message}")
        }
    }

    private fun recomputeConnectionState() {
        val newState = when {
            !isNetworkAvailable -> ConnectionState.Offline
            isFirebaseConnected -> ConnectionState.Connected
            else -> ConnectionState.Reconnecting(ServiceLocator.getString(R.string.common_reconnecting_backend))
        }
        _connectionState.value = newState
    }

    private fun startHeartbeatMonitor() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(25000L) // 25-second heartbeat
                if (isNetworkAvailable && !isFirebaseConnected) {
                    Log.d(TAG, "Heartbeat: Reconnecting Firebase socket...")
                    restoreSessionIfNeeded()
                }
            }
        }
    }

    private fun onNetworkRestored() {
        scope.launch {
            try {
                restoreSessionIfNeeded()
                // Drain any pending outbox messages across all conversations
                outboxQueue?.drainAll()
            } catch (e: Exception) {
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
        recipientId: String? = null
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
            recipientId = recipientId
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
        activeConversationListeners[conversationId] = listenerEntry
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
    // 3. Media Upload Lockdown (Disabled without UI removal)
    // =========================================================================

    /**
     * Media uploads locked: Returns clear "temporarily unavailable" state.
     * UI and feature code remain fully intact.
     */
    suspend fun uploadFile(
        file: File,
        mimeType: String,
        bucket: String = Constants.BUCKET_IMAGES,
        onProgress: (Float) -> Unit = {}
    ): Resource<String> = withContext(Dispatchers.IO) {
        Resource.Error(ServiceLocator.getString(R.string.common_media_uploads_unavailable))
    }

    private suspend fun uploadFileInternal(
        file: File,
        mimeType: String,
        bucket: String,
        onProgress: (Float) -> Unit
    ): String? {
        return null
    }

    suspend fun uploadBytes(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        bucket: String = Constants.BUCKET_IMAGES
    ): Resource<String> = withContext(Dispatchers.IO) {
        Resource.Error(ServiceLocator.getString(R.string.common_media_uploads_unavailable))
    }

    /**
     * Resolves a storage path or URL to a playable/downloadable URL.
     */
    fun getFileUrl(fileIdOrPath: String, bucket: String? = null): String {
        if (fileIdOrPath.startsWith("http://") || fileIdOrPath.startsWith("https://")) {
            return fileIdOrPath
        }
        val targetBucket = bucket ?: Constants.BUCKET_IMAGES
        return "https://firebasestorage.googleapis.com/v0/b/${FirebaseManager.STORAGE_BUCKET}/o/${targetBucket}%2F${fileIdOrPath}?alt=media"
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
            val nowIso = java.time.Instant.ofEpochMilli(estimatedNow).toString()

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
                                java.time.Instant.ofEpochMilli(confirmedServerTs).toString(),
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
        val id = snapshot.child("id").value?.toString()?.takeIf { it.isNotBlank() } ?: snapshot.key.orEmpty()
        val senderId = snapshot.child("sender_id").value?.toString().orEmpty()
        val type = snapshot.child("type").value?.toString()?.takeIf { it.isNotBlank() } ?: "text"
        val content = snapshot.child("content").value?.toString()
        val mediaUrl = snapshot.child("media_url").value?.toString()
        val mediaDuration = (snapshot.child("media_duration_seconds").value as? Number)?.toInt() ?: 0
        val mediaSize = (snapshot.child("media_file_size").value as? Number)?.toLong() ?: 0L
        val status = snapshot.child("status").value?.toString()?.takeIf { it.isNotBlank() } ?: "sent"
        val rawCreatedAt = snapshot.child("created_at").value?.toString()
        val createdAt = DateTimeUtils.normalizeIsoTimestampOrNull(rawCreatedAt) ?: rawCreatedAt
        val seq = (snapshot.child("seq").value as? Number)?.toLong() ?: 0L
        val serverTs = (snapshot.child("server_timestamp").value as? Number)?.toLong() ?: 0L

        return Message(
            id = id,
            conversationId = conversationId,
            senderId = senderId,
            type = type,
            content = content,
            mediaUrl = mediaUrl,
            mediaDurationSeconds = mediaDuration,
            mediaFileSize = mediaSize,
            status = status,
            createdAt = createdAt,
            seq = seq,
            serverTimestampMs = serverTs,
            outboxStatus = "sent"
        )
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
}
