package com.msi.openchat.service.notification

import android.os.SystemClock
import android.util.Log
import com.example.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.msi.openchat.core.backend.IncomingEvent
import com.msi.openchat.core.backend.IncomingEventCoordinator
import com.msi.openchat.core.di.ServiceLocator

/**
 * Primary wake-up entry point for incoming push messages and call invitations.
 *
 * Uses a lightweight [IncomingEventCoordinator] directly so incoming FCM events work in a
 * cold process without initializing [com.msi.openchat.core.backend.BackendManager],
 * ConnectionManager, permanent sockets, or continuously running services.
 */
class OpenChatFirebaseMessagingService : FirebaseMessagingService() {
    private val tag = "OpenChatFCM"

    override fun onCreate() {
        super.onCreate()
        Log.i(
            tag,
            "Service initialized [OpenChatFirebaseMessagingService] ts=${System.currentTimeMillis()} elapsed=${SystemClock.elapsedRealtime()}"
        )
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.i(
            tag,
            "FCM token refreshed ts=${System.currentTimeMillis()} elapsed=${SystemClock.elapsedRealtime()}"
        )
        ServiceLocator.initialize(applicationContext)
        IncomingEventCoordinator.syncFcmToken(applicationContext, token)
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val receivedTs = System.currentTimeMillis()
        val receivedElapsed = SystemClock.elapsedRealtime()
        val rawType = remoteMessage.data["type"] ?: "new_message"
        val isHighPriority = isEffectiveHighPriority(remoteMessage)
        Log.i(
            tag,
            "FCM received type=$rawType priority=${remoteMessage.priority} originalPriority=${remoteMessage.originalPriority} high=$isHighPriority msgId=${remoteMessage.messageId} ts=$receivedTs elapsed=$receivedElapsed"
        )

        ServiceLocator.initialize(applicationContext)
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

        val result = IncomingEventCoordinator.dispatch(
            context = applicationContext,
            event = event
        )
        Log.i(
            tag,
            "FCM dispatch complete type=${event.type} id=${event.eventId} result=$result ts=${System.currentTimeMillis()} elapsed=${SystemClock.elapsedRealtime()}"
        )
    }

    private fun isEffectiveHighPriority(remoteMessage: RemoteMessage): Boolean {
        return remoteMessage.priority == RemoteMessage.PRIORITY_HIGH ||
            remoteMessage.originalPriority == RemoteMessage.PRIORITY_HIGH
    }
}
