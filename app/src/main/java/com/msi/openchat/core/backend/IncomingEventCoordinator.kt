package com.msi.openchat.core.backend

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.R
import com.google.firebase.database.ServerValue
import com.msi.openchat.core.common.ActiveChatTracker
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.CallSessionGuard
import com.msi.openchat.service.call.IncomingCallCoordinator
import com.msi.openchat.service.notification.OpenChatNotificationManager
import com.msi.openchat.service.sync.DataSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lightweight, standalone central dispatcher for incoming FCM and RTDB events.
 *
 * Intentionally avoids calling [BackendManager.initialize] or opening RTDB sockets so
 * incoming pushes can execute immediately in a cold process and initialize ONLY the
 * specific handler required by each event type.
 */
object IncomingEventCoordinator {

    private const val TAG = "IncomingEventCoord"
    const val PRIORITY_HIGH = "high"
    const val PRIORITY_NORMAL = "normal"

    private val eventDeduplicator = EventDeduplicator()
    private val lightweightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastUploadedFcmTokenKey: String? = null

    fun resetForTests() {
        eventDeduplicator.clear()
        lastUploadedFcmTokenKey = null
        IncomingCallCoordinator.clearAll()
    }

    fun shouldProcessOnce(key: String): Boolean {
        if (key.isBlank()) return true
        return eventDeduplicator.shouldProcess(key)
    }

    /**
     * Resolves the recommended FCM delivery priority for a raw notification type.
     * Urgent incoming calls and call cancellations use high priority; ordinary messages
     * and non-urgent events use normal priority.
     */
    fun resolvePushPriority(rawType: String?): String {
        val normalized = rawType?.trim()?.lowercase().orEmpty()
        return when (normalized) {
            "incoming_audio_call",
            "audio_call",
            "incoming_video_call",
            "video_call",
            "incoming_call",
            "call_cancel",
            "call_cancelled",
            "call_canceled",
            "call_ended",
            "call_declined",
            "missed_call_dismiss" -> PRIORITY_HIGH
            else -> PRIORITY_NORMAL
        }
    }

    fun isCallEventType(rawType: String?): Boolean {
        val normalized = rawType?.trim()?.lowercase().orEmpty()
        return normalized == "incoming_audio_call" ||
            normalized == "audio_call" ||
            normalized == "incoming_video_call" ||
            normalized == "video_call" ||
            normalized == "incoming_call"
    }

    /**
     * Resolves the authenticated UID using lightweight session lookup without starting
     * [BackendConnectionManager] or persistent RTDB listeners.
     */
    fun resolveAuthenticatedUid(context: Context): String? {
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
            SessionManager(context.applicationContext ?: context).getUserId()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
        if (sessionUid != null) return sessionUid

        return try {
            FirebaseManager.auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Synchronizes a refreshed FCM token directly to the owner-only
     * `/user_fcm_tokens/{uid}` node (never exposed under `/users/{uid}`) and removes
     * any legacy `/users/{uid}/fcm_token` entry without starting permanent background sockets.
     */
    fun syncFcmToken(context: Context?, token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return false
        val uid = if (context != null) {
            resolveAuthenticatedUid(context)
        } else {
            try {
                FirebaseManager.auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
        }
        if (uid.isNullOrBlank()) {
            Log.d(
                TAG,
                "Skipped FCM token sync (no authenticated session) ts=${System.currentTimeMillis()} elapsed=${SystemClock.elapsedRealtime()}"
            )
            return false
        }
        val cacheKey = "$uid:$trimmed"
        if (lastUploadedFcmTokenKey == cacheKey) {
            return true
        }
        return try {
            val updates = mapOf<String, Any>(
                "fcm_token" to trimmed,
                "fcm_token_updated_at" to ServerValue.TIMESTAMP
            )
            FirebaseManager.getUserFcmTokensRef().child(uid).updateChildren(updates)
                .addOnSuccessListener {
                    lastUploadedFcmTokenKey = cacheKey
                    // Best-effort removal of legacy world-readable token path
                    try {
                        FirebaseManager.getUsersRef().child(uid).child("fcm_token").removeValue()
                    } catch (_: Exception) {}
                    Log.i(
                        TAG,
                        "FCM token synced to owner-only node for uid=$uid ts=${System.currentTimeMillis()} elapsed=${SystemClock.elapsedRealtime()}"
                    )
                }
                .addOnFailureListener { e ->
                    Log.w(
                        TAG,
                        "FCM token sync failed for uid=$uid: ${e.message} ts=${System.currentTimeMillis()}"
                    )
                }
            true
        } catch (e: Exception) {
            Log.w(TAG, "FCM token sync error: ${e.message} ts=${System.currentTimeMillis()}")
            false
        }
    }

    fun clearTokenSyncCache() {
        lastUploadedFcmTokenKey = null
    }

    /**
     * Validates authentication, recipient UID, payload completeness, priority, and idempotency
     * before dispatching to the isolated handler for [event].
     */
    fun dispatch(
        context: Context,
        event: IncomingEvent,
        authenticatedUidOverride: String? = null,
        isCallBusyOverride: Boolean? = null,
        handler: BackendManager.IncomingEventHandler = DefaultIncomingEventHandler(context.applicationContext ?: context)
    ): IncomingEvent.DispatchResult {
        val nowMs = System.currentTimeMillis()
        val elapsedMs = SystemClock.elapsedRealtime()
        val currentUid = authenticatedUidOverride ?: resolveAuthenticatedUid(context)
        if (currentUid.isNullOrBlank()) {
            Log.d(
                TAG,
                "Event ignored (unauthenticated) type=${event.type} id=${event.eventId} source=${event.source} ts=$nowMs elapsed=$elapsedMs"
            )
            return IncomingEvent.DispatchResult.IGNORED_UNAUTHENTICATED
        }

        // Strict recipient check when sender supplies a target UID
        val targetUid = event.recipientId
        if (!targetUid.isNullOrBlank() && targetUid != currentUid) {
            Log.w(
                TAG,
                "Event rejected (recipient mismatch) type=${event.type} id=${event.eventId} source=${event.source} ts=$nowMs elapsed=$elapsedMs"
            )
            return IncomingEvent.DispatchResult.IGNORED_WRONG_RECIPIENT
        }

        // Validate required call identifiers before routing to call handlers
        if ((event.type == IncomingEvent.Type.AUDIO_CALL || event.type == IncomingEvent.Type.VIDEO_CALL) &&
            event.callId.isBlank()
        ) {
            Log.w(
                TAG,
                "Event ignored (missing callId) type=${event.type} id=${event.eventId} source=${event.source} ts=$nowMs elapsed=$elapsedMs"
            )
            return IncomingEvent.DispatchResult.IGNORED_INVALID_PAYLOAD
        }

        // Require high priority for time-sensitive FCM call alerts (RTDB active listeners are already live)
        if (event.source == IncomingEvent.SOURCE_FCM &&
            (event.type == IncomingEvent.Type.AUDIO_CALL || event.type == IncomingEvent.Type.VIDEO_CALL) &&
            !event.isHighPriority
        ) {
            Log.w(
                TAG,
                "Event deferred (low priority FCM call) callId=${event.callId} id=${event.eventId} ts=$nowMs elapsed=$elapsedMs"
            )
            handler.onSync(event)
            return IncomingEvent.DispatchResult.IGNORED_LOW_PRIORITY
        }

        // Idempotency check across FCM, RTDB, and retries
        if (event.eventId.isNotBlank() && !eventDeduplicator.shouldProcess(event.eventId)) {
            Log.d(
                TAG,
                "Event skipped (duplicate) type=${event.type} id=${event.eventId} source=${event.source} ts=$nowMs elapsed=$elapsedMs"
            )
            return IncomingEvent.DispatchResult.IGNORED_DUPLICATE
        }

        val isBusy = isCallBusyOverride ?: run {
            val activeGuardId = CallSessionGuard.activeCallId.value
            val activeAudioId = CallSessionCoordinator.currentCallId.value
            val guardBusy = CallSessionGuard.isAnyCallActive() &&
                (event.callId.isBlank() || activeGuardId != event.callId)
            val audioBusy = CallSessionCoordinator.isActive() &&
                (event.callId.isBlank() || activeAudioId != event.callId)
            val videoBusy = CallSessionGuard.isVideoCallActive() &&
                (event.callId.isBlank() || activeGuardId != event.callId)
            guardBusy || audioBusy || videoBusy
        }

        Log.i(
            TAG,
            "Event dispatched type=${event.type} id=${event.eventId} callId=${event.callId} source=${event.source} highPriority=${event.isHighPriority} ts=$nowMs elapsed=$elapsedMs"
        )

        when (event.type) {
            IncomingEvent.Type.VIDEO_CALL -> {
                if (!CallSessionGuard.isVideoCall(event.callId, event.callType)) {
                    if (isBusy) return IncomingEvent.DispatchResult.IGNORED_BUSY
                    handler.onAudioCall(event)
                } else {
                    if (isBusy) return IncomingEvent.DispatchResult.IGNORED_BUSY
                    handler.onVideoCall(event)
                }
            }
            IncomingEvent.Type.AUDIO_CALL -> {
                if (CallSessionGuard.isVideoCall(event.callId, event.callType)) {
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
                Log.w(TAG, "Event ignored (unknown type) id=${event.eventId} ts=$nowMs elapsed=$elapsedMs")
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

    private class DefaultIncomingEventHandler(
        private val appContext: Context
    ) : BackendManager.IncomingEventHandler {

        override fun onMessage(event: IncomingEvent) {
            val convId = event.conversationId
            val isViewingNow = convId.isNotBlank() &&
                ActiveChatTracker.isActivelyViewing(convId)

            // Post notification immediately without blocking on DB/sync round-trips
            if (!isViewingNow) {
                OpenChatNotificationManager.showMessageNotification(
                    context = appContext,
                    conversationId = convId,
                    senderId = event.senderId,
                    senderName = event.title.ifBlank { appContext.getString(R.string.app_name) },
                    content = event.body.ifBlank { appContext.getString(R.string.notif_new_update) },
                    messageType = event.messageType,
                    isGroupMessage = event.isGroupMessage
                )
            }

            // Lightweight delivery/read ack off the FCM critical path (never initializes call services or sockets)
            if (convId.isNotBlank() && event.source == IncomingEvent.SOURCE_FCM) {
                lightweightScope.launch {
                    try {
                        ServiceLocator.initialize(appContext)
                        withTimeoutOrNull(4_000L) {
                            if (FirebaseManager.auth?.currentUser == null) {
                                return@withTimeoutOrNull
                            }
                            if (ActiveChatTracker.isActivelyViewing(convId)) {
                                ServiceLocator.chatRepository.markMessagesAsRead(convId)
                            } else {
                                ServiceLocator.chatRepository.markMessagesAsDelivered(convId)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Background delivery ack skipped for conv=$convId: ${e.message}")
                    }
                }
            }
        }

        override fun onAudioCall(event: IncomingEvent) {
            val callerName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            IncomingCallCoordinator.handleIncomingCall(
                context = appContext,
                request = IncomingCallCoordinator.IncomingCallRequest(
                    callId = event.callId,
                    callerId = event.senderId,
                    callerName = callerName,
                    mediaType = IncomingCallCoordinator.MediaType.AUDIO,
                    source = event.source,
                    createdAtRaw = event.createdAtRaw ?: event.timestampMs.takeIf { it > 0L }?.toString()
                )
            )
        }

        override fun onVideoCall(event: IncomingEvent) {
            val callerName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            IncomingCallCoordinator.handleIncomingCall(
                context = appContext,
                request = IncomingCallCoordinator.IncomingCallRequest(
                    callId = event.callId,
                    callerId = event.senderId,
                    callerName = callerName,
                    mediaType = IncomingCallCoordinator.MediaType.VIDEO,
                    source = event.source,
                    createdAtRaw = event.createdAtRaw ?: event.timestampMs.takeIf { it > 0L }?.toString()
                )
            )
        }

        override fun onCallCancel(event: IncomingEvent) {
            val mediaType = when {
                CallSessionGuard.isVideoCall(event.callId, event.callType) ->
                    IncomingCallCoordinator.MediaType.VIDEO
                CallSessionGuard.isAudioCallId(event.callId) ->
                    IncomingCallCoordinator.MediaType.AUDIO
                else -> null
            }
            IncomingCallCoordinator.cancelIncomingCall(
                context = appContext,
                callId = event.callId,
                mediaType = mediaType
            )
        }

        override fun onMissedAudioCall(event: IncomingEvent) {
            OpenChatNotificationManager.showMissedCallNotification(
                appContext,
                event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            )
        }

        override fun onMissedVideoCall(event: IncomingEvent) {
            OpenChatNotificationManager.showMissedVideoCallNotification(
                appContext,
                event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            )
        }

        override fun onFriendRequest(event: IncomingEvent) {
            OpenChatNotificationManager.showFriendRequestNotification(
                context = appContext,
                requestId = event.requestId,
                senderId = event.senderId,
                senderName = event.senderName.ifBlank { appContext.getString(R.string.common_someone) }
            )
        }

        override fun onFriendAccepted(event: IncomingEvent) {
            OpenChatNotificationManager.showFriendAcceptedNotification(
                context = appContext,
                conversationId = event.conversationId,
                friendId = event.senderId,
                friendName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) }
            )
        }

        override fun onNewFriend(event: IncomingEvent) {
            OpenChatNotificationManager.showNewFriendAddedNotification(
                context = appContext,
                friendId = event.senderId,
                friendName = event.senderName.ifBlank { appContext.getString(R.string.common_friend) },
                conversationId = event.conversationId
            )
        }

        override fun onAnnouncement(event: IncomingEvent) {
            OpenChatNotificationManager.showAnnouncementNotification(
                appContext, event.title, event.body
            )
        }

        override fun onAppUpdate(event: IncomingEvent) {
            OpenChatNotificationManager.showAppUpdateNotification(
                appContext, event.title, event.body
            )
        }

        override fun onSecurityAlert(event: IncomingEvent) {
            OpenChatNotificationManager.showSecurityAlertNotification(
                appContext, event.title, event.body
            )
        }

        override fun onAccountImportant(event: IncomingEvent) {
            OpenChatNotificationManager.showImportantAccountNotification(
                appContext, event.title, event.body
            )
        }

        override fun onSync(event: IncomingEvent) {
            try {
                DataSyncWorker.triggerImmediateSync(appContext)
            } catch (e: Exception) {
                Log.w(TAG, "Failed enqueueing WorkManager sync from event dispatch: ${e.message}")
            }
        }
    }
}
