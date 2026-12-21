package com.msi.openchat.service.notification

import android.util.Log
import com.example.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.IncomingEvent
import com.msi.openchat.core.di.ServiceLocator
import kotlinx.coroutines.launch

/**
 * Primary wake-up entry point for incoming push messages and call invitations.
 *
 * Delegates validation (authenticated session, recipient UID, priority, idempotent event ID)
 * and isolated routing directly to [BackendManager.dispatchIncomingEvent].
 * Never starts a foreground service for ordinary messages or wakes the screen unnecessarily.
 */
class OpenChatFirebaseMessagingService : FirebaseMessagingService() {
    private val tag = "OpenChatFCM"

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(tag, "Refreshed FCM token")
        ServiceLocator.initialize(applicationContext)
        BackendManager.initialize(applicationContext)
        val userId = ServiceLocator.sessionManager.getUserId() ?: return

        ServiceLocator.applicationScope.launch {
            try {
                BackendManager.updateFcmToken(token)
                ServiceLocator.userRepository.updateFcmToken(userId, token)
            } catch (e: Exception) {
                Log.e(tag, "Failed to upload FCM token to Firebase: ${e.message}")
            }
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val rawType = remoteMessage.data["type"] ?: "new_message"
        val isHighPriority = isEffectiveHighPriority(remoteMessage)
        Log.d(
            tag,
            "Received FCM type=$rawType priority=${remoteMessage.priority} originalPriority=${remoteMessage.originalPriority}"
        )

        ServiceLocator.initialize(applicationContext)
        BackendManager.initialize(applicationContext)
        OpenChatNotificationManager.initChannels(applicationContext)

        val fallbackTitle = remoteMessage.notification?.title
            ?: remoteMessage.data["title"]
            ?: getString(R.string.app_name)
        val fallbackBody = remoteMessage.notification?.body
            ?: remoteMessage.data["body"]
            ?: getString(R.string.notif_new_update)

        val event = IncomingEvent.fromRawMap(
            data = remoteMessage.data,
            fallbackEventId = remoteMessage.messageId,
            fallbackTitle = fallbackTitle,
            fallbackBody = fallbackBody,
            isHighPriority = isHighPriority,
            source = IncomingEvent.SOURCE_FCM
        )

        val result = BackendManager.dispatchIncomingEvent(
            context = applicationContext,
            event = event
        )
        Log.d(tag, "FCM event ${event.type} (id=${event.eventId}) -> $result")
    }

    private fun isEffectiveHighPriority(remoteMessage: RemoteMessage): Boolean {
        return remoteMessage.priority == RemoteMessage.PRIORITY_HIGH ||
            remoteMessage.originalPriority == RemoteMessage.PRIORITY_HIGH
    }
}
