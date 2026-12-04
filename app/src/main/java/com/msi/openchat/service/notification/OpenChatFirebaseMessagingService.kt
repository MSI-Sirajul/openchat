package com.msi.openchat.service.notification

import android.util.Log
import com.example.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class OpenChatFirebaseMessagingService : FirebaseMessagingService() {
    private val tag = "OpenChatFCM"

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(tag, "Refreshed FCM token")
        val sessionManager = SessionManager(applicationContext)
        val userId = sessionManager.getUserId() ?: return

        CoroutineScope(Dispatchers.IO).launch {
            try {
                ServiceLocator.userRepository.updateFcmToken(userId, token)
            } catch (e: Exception) {
                Log.e(tag, "Failed to upload FCM token to Firebase: ${e.message}")
            }
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        Log.d(tag, "Received push message type: ${remoteMessage.data["type"]}")

        val type = remoteMessage.data["type"] ?: "new_message"
        val title = remoteMessage.notification?.title
            ?: remoteMessage.data["title"]
            ?: getString(R.string.app_name)
        val body = remoteMessage.notification?.body
            ?: remoteMessage.data["body"]
            ?: getString(R.string.notif_new_update)
        val senderId = remoteMessage.data["sender_id"]
        val conversationId = remoteMessage.data["conversation_id"]
        val callId = remoteMessage.data["call_id"]

        OpenChatNotificationManager.initChannels(applicationContext)

        when (type) {
            "incoming_video_call" -> {
                val callerName = remoteMessage.data["caller_name"] ?: title
                val id = callId.orEmpty()
                if (id.isNotBlank() &&
                    com.msi.openchat.service.call.CallSessionGuard.isVideoCall(id, "video") &&
                    !com.msi.openchat.service.call.CallSessionGuard.isAnyCallActive() &&
                    !com.msi.openchat.service.call.CallSessionCoordinator.isActive() &&
                    !com.msi.openchat.feature.videocall.VideoCallManager.isCallActive()
                ) {
                    OpenChatNotificationManager.showIncomingVideoCallNotification(
                        context = applicationContext,
                        callId = id,
                        callerId = senderId.orEmpty(),
                        callerName = callerName
                    )
                }
            }
            "incoming_audio_call" -> {
                val callerName = remoteMessage.data["caller_name"] ?: title
                val id = callId.orEmpty()
                if (id.isNotBlank() &&
                    !com.msi.openchat.service.call.CallSessionGuard.isVideoCall(id, null) &&
                    !com.msi.openchat.service.call.CallSessionGuard.isAnyCallActive() &&
                    !com.msi.openchat.feature.videocall.VideoCallManager.isCallActive() &&
                    !com.msi.openchat.service.call.CallSessionCoordinator.isActive()
                ) {
                    OpenChatNotificationManager.showIncomingCallNotification(
                        context = applicationContext,
                        callId = id,
                        callerId = senderId.orEmpty(),
                        callerName = callerName
                    )
                }
            }
            "incoming_call" -> {
                val callerName = remoteMessage.data["caller_name"] ?: title
                val callType = remoteMessage.data["call_type"] ?: "audio"
                val id = callId.orEmpty()
                if (id.isNotBlank() && com.msi.openchat.service.call.CallSessionGuard.isVideoCall(id, callType)) {
                    if (!com.msi.openchat.service.call.CallSessionGuard.isAnyCallActive() &&
                        !com.msi.openchat.service.call.CallSessionCoordinator.isActive() &&
                        !com.msi.openchat.feature.videocall.VideoCallManager.isCallActive()
                    ) {
                        OpenChatNotificationManager.showIncomingVideoCallNotification(
                            context = applicationContext,
                            callId = id,
                            callerId = senderId.orEmpty(),
                            callerName = callerName
                        )
                    }
                } else if (id.isNotBlank() && !com.msi.openchat.service.call.CallSessionGuard.isVideoCall(id, callType)) {
                    if (!com.msi.openchat.service.call.CallSessionGuard.isAnyCallActive() &&
                        !com.msi.openchat.feature.videocall.VideoCallManager.isCallActive() &&
                        !com.msi.openchat.service.call.CallSessionCoordinator.isActive()
                    ) {
                        OpenChatNotificationManager.showIncomingCallNotification(
                            context = applicationContext,
                            callId = id,
                            callerId = senderId.orEmpty(),
                            callerName = callerName
                        )
                    }
                }
            }
            "new_message", "group_message" -> {
                val convId = conversationId.orEmpty()
                val isGroup = type == "group_message" || remoteMessage.data["is_group"] == "true"
                if (convId.isNotBlank()) {
                    try {
                        ServiceLocator.initialize(applicationContext)
                        com.msi.openchat.core.backend.BackendManager.initialize(applicationContext)
                        kotlinx.coroutines.runBlocking {
                            kotlinx.coroutines.withTimeoutOrNull(4000L) {
                                com.msi.openchat.core.backend.BackendManager.ensureAuthenticatedForBackgroundSync()
                                if (com.msi.openchat.core.common.ActiveChatTracker.isActivelyViewing(convId)) {
                                    ServiceLocator.chatRepository.markMessagesAsRead(convId)
                                } else {
                                    ServiceLocator.chatRepository.markMessagesAsDelivered(convId)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(tag, "Failed background delivery ack for conv=$convId: ${e.message}")
                    }
                }
                if (!com.msi.openchat.core.common.ActiveChatTracker.isActivelyViewing(convId)) {
                    OpenChatNotificationManager.showMessageNotification(
                        context = applicationContext,
                        conversationId = convId,
                        senderId = senderId.orEmpty(),
                        senderName = title,
                        content = body,
                        messageType = remoteMessage.data["message_type"] ?: "text",
                        isGroupMessage = isGroup
                    )
                }
            }
            "friend_request" -> {
                val requestId = remoteMessage.data["request_id"] ?: remoteMessage.data["id"].orEmpty()
                val reqSenderId = remoteMessage.data["sender_id"].orEmpty()
                val reqSenderName = remoteMessage.data["sender_name"] ?: title
                OpenChatNotificationManager.showFriendRequestNotification(
                    context = applicationContext,
                    requestId = requestId,
                    senderId = reqSenderId,
                    senderName = reqSenderName
                )
            }
            "friend_accepted" -> {
                val convId = remoteMessage.data["conversation_id"].orEmpty()
                val accepterId = remoteMessage.data["accepter_id"] ?: remoteMessage.data["friend_id"].orEmpty()
                val accepterName = remoteMessage.data["accepter_name"] ?: remoteMessage.data["friend_name"] ?: title
                OpenChatNotificationManager.showFriendAcceptedNotification(
                    context = applicationContext,
                    conversationId = convId,
                    friendId = accepterId,
                    friendName = accepterName
                )
            }
            "new_friend" -> {
                val friendId = remoteMessage.data["friend_id"] ?: senderId.orEmpty()
                val friendName = remoteMessage.data["friend_name"] ?: title
                OpenChatNotificationManager.showNewFriendAddedNotification(
                    context = applicationContext,
                    friendId = friendId,
                    friendName = friendName,
                    conversationId = conversationId.orEmpty()
                )
            }
            "missed_audio_call" -> {
                val callerName = remoteMessage.data["caller_name"] ?: title
                OpenChatNotificationManager.showMissedCallNotification(applicationContext, callerName)
            }
            "missed_video_call" -> {
                val callerName = remoteMessage.data["caller_name"] ?: title
                OpenChatNotificationManager.showMissedVideoCallNotification(applicationContext, callerName)
            }
            "feature_announcement" -> {
                OpenChatNotificationManager.showAnnouncementNotification(applicationContext, title, body)
            }
            "app_update" -> {
                OpenChatNotificationManager.showAppUpdateNotification(applicationContext, title, body)
            }
            "security_alert" -> {
                OpenChatNotificationManager.showSecurityAlertNotification(applicationContext, title, body)
            }
            "account_important" -> {
                OpenChatNotificationManager.showImportantAccountNotification(applicationContext, title, body)
            }
            else -> {
                OpenChatNotificationManager.showMessageNotification(
                    context = applicationContext,
                    conversationId = conversationId.orEmpty(),
                    senderId = senderId.orEmpty(),
                    senderName = title,
                    content = body
                )
            }
        }
    }
}

