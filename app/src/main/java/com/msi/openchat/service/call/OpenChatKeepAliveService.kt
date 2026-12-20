package com.msi.openchat.service.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.ConnectionState
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.notification.AppNotificationController
import com.msi.openchat.core.notification.NotificationChannelHelper
import com.msi.openchat.core.notification.NotificationRepository
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.service.notification.OpenChatNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * OpenChat WhatsApp-Grade Always-On Foreground Keep-Alive & Data Sync Service.
 *
 * Capabilities:
 * - Runs as a foreground service with FOREGROUND_SERVICE_TYPE_DATA_SYNC (Android 14+ compatible).
 * - START_STICKY with stopWithTask = false to prevent OS termination when cleared from recents.
 * - Maintains active WebSocket and Firebase Realtime Database connections for instant message and call delivery.
 * - Integrates directly with BackendManager to ensure outbox synchronization and inbox processing.
 */
class OpenChatKeepAliveService : Service() {
    private val tag = "OpenChat_KeepAlive"
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var audioCallListener: ValueEventListener? = null
    private var videoCallListener: ValueEventListener? = null
    private var convListener: ChildEventListener? = null
    private var notifListener: ChildEventListener? = null
    private var currentUserId: String? = null
    private var lastForegroundStatusText: String = ""
    private var isInForeground: Boolean = false
    @Volatile private var stoppedExplicitly: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoHideForegroundRunnable = Runnable {
        detachForegroundNotification()
    }
    private val notifConfigListener = NotificationRepository.ConfigListener { cfg ->
        if (!cfg.backgroundSyncNotificationVisible && !cfg.keepBackgroundSyncActiveWhenHidden) {
            Log.i(tag, "Background sync notification hidden & keep-active disabled; stopping keep-alive service")
            detachForegroundNotification()
            stopSelf()
            return@ConfigListener
        }
        if (!cfg.backgroundSyncNotificationVisible) {
            detachForegroundNotification()
            return@ConfigListener
        }
        if (isInForeground) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return@ConfigListener
            val text = lastForegroundStatusText.ifBlank { getString(R.string.notif_keepalive_active) }
            nm.notify(NOTIFICATION_ID_KEEP_ALIVE, buildPersistentNotification(text))
            scheduleForegroundAutoHide(visible = true)
        }
    }

    companion object {
        const val ACTION_START = "com.msi.openchat.action.START_KEEP_ALIVE"
        const val ACTION_STOP = "com.msi.openchat.action.STOP_KEEP_ALIVE"
        const val NOTIFICATION_ID_KEEP_ALIVE = 2026
        const val CHANNEL_SYNC = Constants.CHANNEL_SYNC_PERSISTENT
        private const val HIDDEN_DETACH_DELAY_MS = 150L

        @Volatile
        private var serviceRunning: Boolean = false

        @JvmStatic
        fun isRunning(): Boolean = serviceRunning

        @JvmStatic
        fun shouldRunService(context: Context): Boolean {
            return try {
                val cfg = NotificationRepository.getInstance(context.applicationContext).getConfig()
                cfg.backgroundSyncNotificationVisible || cfg.keepBackgroundSyncActiveWhenHidden
            } catch (_: Exception) {
                true
            }
        }

        @JvmStatic
        fun start(context: Context) {
            if (!shouldRunService(context)) {
                Log.i("OpenChat_KeepAlive", "Skipping keep-alive start (hidden and keep-active disabled)")
                return
            }
            if (serviceRunning) {
                return
            }
            val intent = Intent(context, OpenChatKeepAliveService::class.java).apply {
                action = ACTION_START
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w("OpenChat_KeepAlive", "Failed to start keep alive service: ${e.message}")
            }
        }

        @JvmStatic
        fun stop(context: Context) {
            val intent = Intent(context, OpenChatKeepAliveService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.stopService(intent)
            } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        serviceRunning = true
        ServiceLocator.initialize(applicationContext)
        Log.i(tag, "OpenChatKeepAliveService created")
        createNotificationChannel()
        lastForegroundStatusText = getString(R.string.notif_keepalive_connecting)
        promoteToForeground(lastForegroundStatusText)
        NotificationRepository.getInstance(applicationContext).addListener(notifConfigListener, false)
        BackendManager.initialize(applicationContext)
        observeConnectionState()
        observeAuthState()
    }

    private fun observeAuthState() {
        serviceScope.launch {
            BackendManager.currentFirebaseUser.collectLatest { fbUser ->
                if (fbUser != null) {
                    if (currentUserId != fbUser.uid ||
                        audioCallListener == null ||
                        videoCallListener == null ||
                        convListener == null ||
                        notifListener == null
                    ) {
                        observeSignalingAndIncoming()
                    }
                } else {
                    removeListeners()
                    currentUserId = null
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceLocator.initialize(applicationContext)
        if (!shouldRunService(applicationContext)) {
            Log.i(tag, "Keep-alive disabled by user preference; stopping")
            detachForegroundNotification()
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stoppedExplicitly = true
                Log.i(tag, "Received stop action")
                detachForegroundNotification()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                stoppedExplicitly = false
                promoteToForeground(getString(R.string.notif_keepalive_active))
                BackendManager.initialize(applicationContext)
                observeSignalingAndIncoming()
            }
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int) {
        handleForegroundTimeout(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout(startId)
    }

    private fun handleForegroundTimeout(startId: Int) {
        Log.w(tag, "Foreground dataSync timeout reached (startId=$startId); handing off to WorkManager")
        try {
            com.msi.openchat.service.sync.DataSyncWorker.schedulePeriodicSync(applicationContext)
            com.msi.openchat.service.sync.DataSyncWorker.triggerImmediateSync(applicationContext)
        } catch (e: Exception) {
            Log.w(tag, "Failed scheduling fallback sync on FGS timeout: ${e.message}")
        }
        detachForegroundNotification()
        stopSelf(startId)
    }

    private fun createNotificationChannel() {
        NotificationChannelHelper.ensureAllChannels(applicationContext)
    }

    private fun buildPersistentNotification(statusText: String): Notification {
        lastForegroundStatusText = statusText
        val visible = NotificationRepository.getInstance(applicationContext).getConfig().backgroundSyncNotificationVisible
        val effectiveText = if (visible) {
            statusText
        } else {
            getString(R.string.notif_keepalive_silent)
        }

        val tapIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_SYNC)
            .setSmallIcon(R.drawable.ic_chat_24)
            .setContentTitle(getString(R.string.notif_syncing_title))
            .setContentText(effectiveText)
            .setOngoing(false)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSound(null)
            .setVibrate(longArrayOf(0L))
            .setDefaults(0)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setTimeoutAfter(AppNotificationController.SYNCING_AUTO_HIDE_MS)

        if (!visible) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
        }

        return builder.build()
    }

    private fun promoteToForeground(statusText: String) {
        val visible = NotificationRepository.getInstance(applicationContext).getConfig().backgroundSyncNotificationVisible
        val notification = buildPersistentNotification(statusText)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID_KEEP_ALIVE,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID_KEEP_ALIVE, notification)
            }
            isInForeground = true
            scheduleForegroundAutoHide(visible)
        } catch (e: Exception) {
            Log.w(tag, "Failed to startForeground: ${e.message}")
        }
    }

    private fun scheduleForegroundAutoHide(visible: Boolean) {
        mainHandler.removeCallbacks(autoHideForegroundRunnable)
        val delayMs = if (visible) AppNotificationController.SYNCING_AUTO_HIDE_MS else HIDDEN_DETACH_DELAY_MS
        mainHandler.postDelayed(autoHideForegroundRunnable, delayMs)
    }

    private fun detachForegroundNotification() {
        mainHandler.removeCallbacks(autoHideForegroundRunnable)
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            Log.w(tag, "stopForeground warning: ${e.message}")
        }
        isInForeground = false
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(NOTIFICATION_ID_KEEP_ALIVE)
    }

    private fun observeConnectionState() {
        serviceScope.launch {
            BackendManager.connectionState.collectLatest { state ->
                when (state) {
                    is ConnectionState.Connected -> {
                        AppNotificationController.handleConnectionStateChange(
                            applicationContext,
                            true,
                            false,
                            getString(R.string.call_active_title)
                        )
                    }
                    is ConnectionState.Reconnecting -> {
                        AppNotificationController.handleConnectionStateChange(
                            applicationContext,
                            false,
                            true,
                            state.reason
                        )
                    }
                    is ConnectionState.Offline -> {
                        AppNotificationController.handleConnectionStateChange(
                            applicationContext,
                            false,
                            false,
                            getString(R.string.notif_connection_lost_body)
                        )
                    }
                }
            }
        }
    }

    private fun observeSignalingAndIncoming() {
        val fbUid = FirebaseManager.auth.currentUser?.uid
        val uid = fbUid ?: ServiceLocator.sessionManager.getUserId()
        if (uid.isNullOrBlank()) {
            return
        }
        if (fbUid == null) {
            serviceScope.launch {
                if (BackendManager.ensureAuthenticatedForBackgroundSync()) {
                    observeSignalingAndIncoming()
                }
            }
            return
        }

        if (currentUserId == uid &&
            audioCallListener != null &&
            videoCallListener != null &&
            convListener != null &&
            notifListener != null
        ) return
        currentUserId = uid

        removeListeners()
        Log.i(tag, "Listening to isolated background events for user: $uid")

        // 1a. Isolated Incoming AUDIO Call listener on /users/{uid}/incomingAudioCall
        val incomingAudioCallNode = FirebaseManager.usersRef.child(uid).child("incomingAudioCall")
        val aListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.exists()) {
                    val callId = snapshot.child("call_id").getValue(String::class.java).orEmpty()
                    val callerId = snapshot.child("caller_id").getValue(String::class.java).orEmpty()
                    val callerName = snapshot.child("caller_name").getValue(String::class.java)
                        ?: getString(R.string.common_friend)
                    val callType = snapshot.child("call_type").getValue(String::class.java) ?: "audio"

                    if (callId.isBlank() || callType != "audio" || CallSessionGuard.isVideoCall(callId, callType)) {
                        Log.w(tag, "Audio listener ignored non-audio payload: callId=$callId, type=$callType")
                        return
                    }

                    // Do not treat re-delivered snapshots for the currently active call as a new busy call
                    if (CallSessionCoordinator.currentCallId.value == callId ||
                        CallSessionGuard.activeCallId.value == callId
                    ) {
                        Log.d(tag, "Audio listener ignored snapshot for already-active callId=$callId")
                        return
                    }

                    Log.i(tag, "Incoming background AUDIO call: $callId from $callerId")
                    serviceScope.launch {
                        // Mutual exclusion: block if a video or different audio call is already active
                        if (CallSessionGuard.isAnyCallActive() ||
                            com.msi.openchat.feature.videocall.VideoCallManager.isCallActive() ||
                            CallSessionCoordinator.isActive()
                        ) {
                            Log.w(tag, "Another call is active, declining incoming audio call as busy: $callId")
                            try {
                                ServiceLocator.callRepository.updateAudioCallStatus(
                                    callId = callId,
                                    status = "busy",
                                    endReason = getString(R.string.call_busy_on_another)
                                )
                                ServiceLocator.callRepository.sendSignaling(callId, callerId, "bye", "{\"reason\":\"busy\"}")
                                ServiceLocator.callRepository.clearIncomingAudioCall(uid)
                            } catch (_: Exception) {}
                            return@launch
                        }

                        try {
                            ServiceLocator.callRepository.sendSignaling(callId, callerId, "ringing", "{}")
                            ServiceLocator.callRepository.updateAudioCallStatus(callId, "ringing")
                        } catch (_: Exception) {}

                        OpenChatNotificationManager.showIncomingCallNotification(
                            context = applicationContext,
                            callId = callId,
                            callerId = callerId,
                            callerName = callerName
                        )
                    }
                } else {
                    OpenChatNotificationManager.cancelIncomingCallNotification(applicationContext)
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(tag, "incomingAudioCall listener cancelled: ${error.message}")
                audioCallListener = null
                if (error.code == DatabaseError.PERMISSION_DENIED) {
                    serviceScope.launch { BackendManager.ensureAuthenticatedForBackgroundSync() }
                }
            }
        }
        try {
            incomingAudioCallNode.addValueEventListener(aListener)
            audioCallListener = aListener
        } catch (e: Exception) {
            Log.w(tag, "Failed to add incomingAudioCall listener: ${e.message}")
        }

        // 1b. Isolated Incoming VIDEO Call listener on /users/{uid}/incomingVideoCall
        val incomingVideoCallNode = FirebaseManager.usersRef.child(uid).child("incomingVideoCall")
        val vListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.exists()) {
                    val callId = snapshot.child("call_id").getValue(String::class.java).orEmpty()
                    val callerId = snapshot.child("caller_id").getValue(String::class.java).orEmpty()
                    val callerName = snapshot.child("caller_name").getValue(String::class.java)
                        ?: getString(R.string.common_friend)
                    val callType = snapshot.child("call_type").getValue(String::class.java) ?: "video"

                    if (callId.isBlank() || callType != "video" || !CallSessionGuard.isVideoCall(callId, callType)) {
                        Log.w(tag, "Video listener ignored non-video payload: callId=$callId, type=$callType")
                        return
                    }

                    if (CallSessionGuard.activeCallId.value == callId ||
                        com.msi.openchat.feature.videocall.VideoCallManager.uiState.value.callId == callId
                    ) {
                        return
                    }

                    Log.i(tag, "Incoming background VIDEO call: $callId from $callerId")
                    serviceScope.launch {
                        // Mutual exclusion: block if an audio or video call is already active
                        if (CallSessionGuard.isAnyCallActive() ||
                            CallSessionCoordinator.isActive() ||
                            com.msi.openchat.feature.videocall.VideoCallManager.isCallActive()
                        ) {
                            Log.w(tag, "Another call is active, declining incoming video call as busy: $callId")
                            try {
                                val signaling = com.msi.openchat.feature.videocall.VideoCallSignaling(ServiceLocator.sessionManager)
                                signaling.notifyBusy(callId, callerId)
                                signaling.clearIncomingVideoCall(uid)
                            } catch (_: Exception) {}
                            return@launch
                        }

                        try {
                            val signaling = com.msi.openchat.feature.videocall.VideoCallSignaling(ServiceLocator.sessionManager)
                            signaling.updateCallStatus(callId, "ringing")
                            signaling.sendSignaling(callId, callerId, "ringing", "{}")
                        } catch (_: Exception) {}

                        OpenChatNotificationManager.showIncomingVideoCallNotification(
                            context = applicationContext,
                            callId = callId,
                            callerId = callerId,
                            callerName = callerName
                        )
                    }
                } else {
                    OpenChatNotificationManager.cancelIncomingVideoCallNotification(applicationContext)
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(tag, "incomingVideoCall listener cancelled: ${error.message}")
                videoCallListener = null
                if (error.code == DatabaseError.PERMISSION_DENIED) {
                    serviceScope.launch { BackendManager.ensureAuthenticatedForBackgroundSync() }
                }
            }
        }
        try {
            incomingVideoCallNode.addValueEventListener(vListener)
            videoCallListener = vListener
        } catch (e: Exception) {
            Log.w(tag, "Failed to add incomingVideoCall listener: ${e.message}")
        }

        // 2. Incoming Messages listener on /conversations/{uid}
        val convNode = FirebaseManager.conversationsRef.child(uid)
        val keepAliveAttachedAtMs = System.currentTimeMillis()
        val cnListener = object : ChildEventListener {
            private fun handleConversationEvent(snapshot: DataSnapshot, isInitialAdd: Boolean) {
                val isDeletedForUser = snapshot.child("is_deleted_for_user").getValue(Boolean::class.java) == true
                if (isDeletedForUser) return

                val lastSenderId = snapshot.child("last_message_sender_id").getValue(String::class.java)
                val unreadCount = (snapshot.child("unread_count").value as? Number)?.toInt() ?: 0
                val otherUserId = snapshot.child("other_user_id").getValue(String::class.java)
                    ?.takeIf { it.isNotBlank() }
                    ?: snapshot.key.orEmpty()
                val canonicalId = if (otherUserId.isNotBlank()) {
                    if (uid < otherUserId) "direct_${uid}_${otherUserId}" else "direct_${otherUserId}_${uid}"
                } else {
                    ""
                }
                val convId = snapshot.child("id").getValue(String::class.java)
                    ?.takeIf { it.isNotBlank() }
                    ?: canonicalId
                val rawLastText = snapshot.child("last_message_text").getValue(String::class.java).orEmpty()
                if (convId.isBlank() || rawLastText.isBlank()) return

                val lastAtIso = snapshot.child("last_message_at").getValue(String::class.java)
                val lastAtMs = com.msi.openchat.core.common.DateTimeUtils.parseTimestampEpochMsOrZero(lastAtIso)
                val clearedAt = (snapshot.child("cleared_at_ms").value as? Number)?.toLong() ?: 0L
                val deletedAt = (snapshot.child("deleted_at_ms").value as? Number)?.toLong() ?: 0L
                val watermark = maxOf(clearedAt, deletedAt)
                if (watermark > 0L && lastAtMs > 0L && lastAtMs <= watermark) return

                if (!lastSenderId.isNullOrBlank() && lastSenderId != uid && unreadCount > 0) {
                    serviceScope.launch {
                        if (com.msi.openchat.core.common.ActiveChatTracker.isActivelyViewing(convId)) {
                            ServiceLocator.chatRepository.markMessagesAsRead(convId)
                            return@launch
                        }

                        // Phone received the incoming message / notification -> mark delivered immediately
                        ServiceLocator.chatRepository.markMessagesAsDelivered(convId)

                        val shouldNotify = !isInitialAdd || lastAtMs == 0L || lastAtMs >= (keepAliveAttachedAtMs - 10_000L)
                        if (shouldNotify) {
                            val senderProfile = when (val p = ServiceLocator.userRepository.getUserProfile(lastSenderId)) {
                                is com.msi.openchat.core.common.Resource.Success -> p.data
                                else -> null
                            }
                            val senderName = senderProfile?.displayName ?: getString(R.string.common_friend)

                            OpenChatNotificationManager.showMessageNotification(
                                context = applicationContext,
                                conversationId = convId,
                                senderId = lastSenderId,
                                senderName = senderName,
                                content = rawLastText,
                                messageType = "text"
                            )
                        }
                    }
                }
            }

            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                handleConversationEvent(snapshot, isInitialAdd = true)
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                handleConversationEvent(snapshot, isInitialAdd = false)
            }

            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(tag, "conversations listener cancelled: ${error.message}")
                convListener = null
                if (error.code == DatabaseError.PERMISSION_DENIED) {
                    serviceScope.launch { BackendManager.ensureAuthenticatedForBackgroundSync() }
                }
            }
        }
        convNode.addChildEventListener(cnListener)
        convListener = cnListener

        // 3. Incoming Notifications listener on /notifications/{uid}
        val notifNode = FirebaseManager.database.reference.child("notifications").child(uid)
        val nListener = object : ChildEventListener {
            private fun readField(snapshot: DataSnapshot, key: String): String {
                return snapshot.child(key).getValue(String::class.java)
                    ?.takeIf { it.isNotBlank() }
                    ?: snapshot.child("data").child(key).getValue(String::class.java).orEmpty()
            }

            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val notifKey = snapshot.key.orEmpty()
                val type = readField(snapshot, "type")
                when (type) {
                    "friend_request" -> {
                        val requestId = readField(snapshot, "request_id")
                        val senderId = readField(snapshot, "sender_id")
                        val senderName = readField(snapshot, "sender_name")
                            .ifBlank { getString(R.string.common_someone) }
                        OpenChatNotificationManager.showFriendRequestNotification(
                            context = applicationContext,
                            requestId = requestId,
                            senderId = senderId,
                            senderName = senderName
                        )
                    }
                    "friend_accepted" -> {
                        val conversationId = readField(snapshot, "conversation_id")
                        val accepterId = readField(snapshot, "accepter_id")
                        val accepterName = readField(snapshot, "accepter_name")
                            .ifBlank { getString(R.string.common_friend) }
                        OpenChatNotificationManager.showFriendAcceptedNotification(
                            context = applicationContext,
                            conversationId = conversationId,
                            friendId = accepterId,
                            friendName = accepterName
                        )
                    }
                    "new_friend" -> {
                        val friendId = readField(snapshot, "friend_id").ifBlank { readField(snapshot, "sender_id") }
                        val friendName = readField(snapshot, "friend_name").ifBlank { getString(R.string.common_friend) }
                        OpenChatNotificationManager.showNewFriendAddedNotification(
                            context = applicationContext,
                            friendId = friendId,
                            friendName = friendName,
                            conversationId = readField(snapshot, "conversation_id")
                        )
                    }
                    "missed_audio_call" -> {
                        val callerName = readField(snapshot, "caller_name").ifBlank { getString(R.string.common_friend) }
                        OpenChatNotificationManager.showMissedCallNotification(applicationContext, callerName)
                    }
                    "missed_video_call" -> {
                        val callerName = readField(snapshot, "caller_name").ifBlank { getString(R.string.common_friend) }
                        OpenChatNotificationManager.showMissedVideoCallNotification(applicationContext, callerName)
                    }
                    "feature_announcement" -> {
                        OpenChatNotificationManager.showAnnouncementNotification(
                            applicationContext,
                            readField(snapshot, "title"),
                            readField(snapshot, "body")
                        )
                    }
                    "app_update" -> {
                        OpenChatNotificationManager.showAppUpdateNotification(
                            applicationContext,
                            readField(snapshot, "title"),
                            readField(snapshot, "body")
                        )
                    }
                    "security_alert" -> {
                        OpenChatNotificationManager.showSecurityAlertNotification(
                            applicationContext,
                            readField(snapshot, "title"),
                            readField(snapshot, "body")
                        )
                    }
                    "account_important" -> {
                        OpenChatNotificationManager.showImportantAccountNotification(
                            applicationContext,
                            readField(snapshot, "title"),
                            readField(snapshot, "body")
                        )
                    }
                }
                if (notifKey.isNotBlank()) {
                    snapshot.ref.removeValue()
                }
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(tag, "notifications listener cancelled: ${error.message}")
                notifListener = null
                if (error.code == DatabaseError.PERMISSION_DENIED) {
                    serviceScope.launch { BackendManager.ensureAuthenticatedForBackgroundSync() }
                }
            }
        }
        notifNode.addChildEventListener(nListener)
        notifListener = nListener
    }

    private fun removeListeners() {
        val uid = currentUserId ?: return
        audioCallListener?.let { l: ValueEventListener ->
            FirebaseManager.usersRef.child(uid).child("incomingAudioCall").removeEventListener(l)
        }
        videoCallListener?.let { l: ValueEventListener ->
            FirebaseManager.usersRef.child(uid).child("incomingVideoCall").removeEventListener(l)
        }
        convListener?.let { l: ChildEventListener ->
            FirebaseManager.conversationsRef.child(uid).removeEventListener(l)
        }
        notifListener?.let { l: ChildEventListener ->
            FirebaseManager.database.reference.child("notifications").child(uid).removeEventListener(l)
        }
        audioCallListener = null
        videoCallListener = null
        convListener = null
        notifListener = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        com.msi.openchat.OpenChatApplication.lockAppImmediatelyIfEnabled()
        if (!shouldRunService(applicationContext)) {
            Log.i(tag, "App cleared from recents - keep-alive disabled by user preference")
            return
        }
        Log.i(tag, "App cleared from recent apps - scheduling WorkManager sync fallback")
        try {
            com.msi.openchat.service.sync.DataSyncWorker.schedulePeriodicSync(applicationContext)
            com.msi.openchat.service.sync.DataSyncWorker.triggerImmediateSync(applicationContext)
        } catch (e: Exception) {
            Log.w(tag, "Failed to schedule fallback sync on task removal: ${e.message}")
        }
    }

    override fun onDestroy() {
        serviceRunning = false
        detachForegroundNotification()
        val shouldReschedule = !stoppedExplicitly && shouldRunService(applicationContext)
        super.onDestroy()
        NotificationRepository.getInstance(applicationContext).removeListener(notifConfigListener)
        removeListeners()
        serviceScope.cancel()
        if (shouldReschedule) {
            try {
                com.msi.openchat.service.sync.DataSyncWorker.schedulePeriodicSync(applicationContext)
            } catch (e: Exception) {
                Log.w(tag, "Failed to reschedule sync in onDestroy: ${e.message}")
            }
        }
        Log.i(tag, "OpenChatKeepAliveService destroyed (rescheduled=$shouldReschedule)")
    }
}
