package com.msi.openchat.service.notification

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import com.example.MainActivity
import com.example.R
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.notification.AppNotificationController
import com.msi.openchat.core.notification.NotificationCategory
import com.msi.openchat.core.notification.NotificationChannelHelper
import com.msi.openchat.core.privacy.NotificationPrivacyController
import com.msi.openchat.core.service.AppServiceManager
import com.msi.openchat.service.call.CallActionReceiver

object OpenChatNotificationManager {
    private const val TAG = "OpenChatNotification"

    const val ACTION_ACCEPT_CALL = "com.msi.openchat.action.ACCEPT_CALL"
    const val ACTION_DECLINE_CALL = "com.msi.openchat.action.DECLINE_CALL"
    const val EXTRA_CALL_ID = "incoming_call_id"
    const val EXTRA_CALLER_ID = "incoming_caller_id"
    const val EXTRA_CALLER_NAME = "incoming_caller_name"
    const val EXTRA_CONVERSATION_ID = "navigate_conversation_id"
    const val EXTRA_CONTACT_NAME = "contact_name"
    const val EXTRA_CONTACT_ID = "contact_id"
    const val EXTRA_AUTO_SEND_HI = "extra_auto_send_hi"
    const val EXTRA_NAVIGATE_FRIEND_REQUESTS = "navigate_friend_requests"

    private const val MESSAGE_DEDUPE_WINDOW_MS = 2_500L
    private val recentMessageTimestamps = HashMap<String, Long>()

    @JvmStatic
    fun resetDedupeForTests() {
        synchronized(recentMessageTimestamps) {
            recentMessageTimestamps.clear()
        }
    }

    private fun isDuplicateRecentMessage(conversationId: String, senderId: String, content: String): Boolean {
        val key = "$conversationId|$senderId|$content"
        val now = System.currentTimeMillis()
        synchronized(recentMessageTimestamps) {
            val prev = recentMessageTimestamps[key]
            if (prev != null && (now - prev) < MESSAGE_DEDUPE_WINDOW_MS) {
                return true
            }
            if (recentMessageTimestamps.size > 32) {
                val it = recentMessageTimestamps.entries.iterator()
                while (it.hasNext()) {
                    if ((now - it.next().value) >= MESSAGE_DEDUPE_WINDOW_MS) {
                        it.remove()
                    }
                }
            }
            recentMessageTimestamps[key] = now
            return false
        }
    }

    /**
     * Clears builder-level sound/vibration/defaults so SoundManager & VibrationManager
     * deliver a single alert without double playback (avoids setSilent(true) which can
     * move ungrouped IMPORTANCE_HIGH/CallStyle notifications into GROUP_KEY_SILENT).
     */
    private fun silenceBuilderDefaults(builder: NotificationCompat.Builder): NotificationCompat.Builder {
        return builder
            .setSound(null)
            .setVibrate(longArrayOf(0L))
            .setDefaults(0)
    }

    fun initChannels(context: Context) {
        NotificationChannelHelper.ensureAllChannels(context)
    }

    fun showIncomingCallNotification(
        context: Context,
        callId: String,
        callerId: String,
        callerName: String
    ) {
        // Safety guard: If call is actually video, divert immediately to video notification
        if (com.msi.openchat.service.call.CallSessionGuard.isVideoCall(callId, null)) {
            Log.w(TAG, "Diverting video call from showIncomingCallNotification to showIncomingVideoCallNotification: $callId")
            showIncomingVideoCallNotification(context, callId, callerId, callerName)
            return
        }

        // Mutual exclusion guard: Never show incoming audio call notification if user is already on a video call
        if (com.msi.openchat.feature.videocall.VideoCallManager.isCallActive() ||
            com.msi.openchat.service.call.CallSessionGuard.isVideoCallActive()) {
            Log.w(TAG, "Active video call in progress, suppressing incoming audio notification: $callId")
            return
        }

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        // 1. Full-screen intent pointing to unified AudioCallActivity (IncomingRinging)
        val fullScreenIntent = com.msi.openchat.feature.calls.AudioCallActivity.createIncomingIntent(
            context = context,
            callId = callId,
            callerId = callerId,
            callerName = callerName
        )
        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            Constants.audioFullScreenRequestCode(callId),
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 2. Accept Call Action -> starts OpenChatCallService foreground service directly (no Activity start)
        val acceptIntent = com.msi.openchat.service.call.OpenChatCallService.createAcceptIntent(
            context = context,
            callId = callId,
            contactId = callerId,
            contactName = callerName
        )
        val acceptPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context,
                Constants.audioAcceptRequestCode(callId),
                acceptIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                context,
                Constants.audioAcceptRequestCode(callId),
                acceptIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        // 3. Decline Call Action (via CallActionReceiver with isolated request code)
        val declineIntent = Intent(context, CallActionReceiver::class.java).apply {
            action = CallActionReceiver.ACTION_DECLINE_CALL
            putExtra(CallActionReceiver.EXTRA_CALL_ID, callId)
            putExtra(CallActionReceiver.EXTRA_CALLER_ID, callerId)
        }
        val declinePendingIntent = PendingIntent.getBroadcast(
            context,
            Constants.audioDeclineRequestCode(callId),
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val callerPerson = Person.Builder()
            .setName(callerName)
            .setImportant(true)
            .build()

        // Channel sound/vibration is managed centrally by SoundManager & VibrationManager
        // to honor user-selected ringtone, scaled in-app volume, and vibration pattern.
        val builder = silenceBuilderDefaults(
            NotificationCompat.Builder(context, Constants.CHANNEL_INCOMING_CALLS)
                .setContentTitle(context.getString(R.string.call_incoming_title))
                .setContentText(context.getString(R.string.notif_incoming_voice_body, callerName))
                .setSmallIcon(android.R.drawable.stat_sys_phone_call)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .setContentIntent(fullScreenPendingIntent)
                .setAutoCancel(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(com.msi.openchat.service.call.CallInvitationValidator.INVITATION_TTL_MS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        )

        // Use Android 12+ CallStyle when available
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    callerPerson,
                    declinePendingIntent,
                    acceptPendingIntent
                )
            )
        } else {
            builder.addAction(
                android.R.drawable.ic_menu_call,
                context.getString(R.string.call_answer_action),
                acceptPendingIntent
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.friends_decline_button),
                declinePendingIntent
            )
        }

        manager.notify(Constants.NOTIFICATION_ID_CALL, builder.build())
        Log.i(
            TAG,
            "Notification posted [AUDIO_CALL] callId=$callId from=$callerName ts=${System.currentTimeMillis()} elapsed=${android.os.SystemClock.elapsedRealtime()}"
        )
        AppNotificationController.startIncomingCallFeedback(
            context,
            callId,
            Constants.CHANNEL_INCOMING_CALLS,
            true
        )

        // If screen is off or device is locked, launch full-screen incoming call activity directly
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isScreenOff = powerManager?.isInteractive == false
        val isLocked = keyguardManager?.isKeyguardLocked == true

        val canFullScreen = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            manager.canUseFullScreenIntent()
        if ((isScreenOff || isLocked) && canFullScreen) {
            try {
                context.startActivity(fullScreenIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to directly launch AudioCallActivity: ${e.message}")
            }
        }
    }

    fun showMissedCallNotification(context: Context, callerName: String) {
        val decision = AppNotificationController.evaluatePolicy(
            context,
            NotificationCategory.MISSED_AUDIO_CALLS,
            null
        )
        if (!decision.shouldShowNotification) return

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            201,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rawTitle = context.getString(R.string.notif_missed_call_title)
        val rawBody = context.getString(R.string.notif_missed_call_body, callerName)
        val redacted = NotificationPrivacyController.resolve(
            context,
            NotificationPrivacyController.Category.MISSED_CALL,
            null,
            rawTitle,
            rawBody
        )

        val builder = NotificationCompat.Builder(context, Constants.CHANNEL_MISSED_CALLS)
            .setContentTitle(redacted.title)
            .setContentText(redacted.body)
            .setSmallIcon(android.R.drawable.stat_notify_missed_call)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        applyRedactedPrivacyAndBadge(
            context,
            builder,
            Constants.CHANNEL_MISSED_CALLS,
            android.R.drawable.stat_notify_missed_call,
            decision,
            redacted
        )

        manager.notify(201, builder.build())
        AppNotificationController.playNotificationFeedbackIfAllowed(
            context,
            NotificationCategory.MISSED_AUDIO_CALLS,
            decision
        )
    }

    fun showMissedVideoCallNotification(context: Context, callerName: String) {
        val decision = AppNotificationController.evaluatePolicy(
            context,
            NotificationCategory.MISSED_VIDEO_CALLS,
            null
        )
        if (!decision.shouldShowNotification) return

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            202,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rawTitle = context.getString(R.string.notif_missed_video_call_title)
        val rawBody = context.getString(R.string.notif_missed_video_call_body, callerName)
        val redacted = NotificationPrivacyController.resolve(
            context,
            NotificationPrivacyController.Category.MISSED_CALL,
            null,
            rawTitle,
            rawBody
        )

        val builder = NotificationCompat.Builder(context, Constants.CHANNEL_MISSED_VIDEO_CALLS)
            .setContentTitle(redacted.title)
            .setContentText(redacted.body)
            .setSmallIcon(android.R.drawable.stat_notify_missed_call)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        applyRedactedPrivacyAndBadge(
            context,
            builder,
            Constants.CHANNEL_MISSED_VIDEO_CALLS,
            android.R.drawable.stat_notify_missed_call,
            decision,
            redacted
        )

        manager.notify(202, builder.build())
        AppNotificationController.playNotificationFeedbackIfAllowed(
            context,
            NotificationCategory.MISSED_VIDEO_CALLS,
            decision
        )
    }

    fun cancelIncomingCallNotification(context: Context) {
        AppServiceManager.stopCallRinging(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.cancel(Constants.NOTIFICATION_ID_CALL)
    }

    fun showIncomingVideoCallNotification(
        context: Context,
        callId: String,
        callerId: String,
        callerName: String
    ) {
        // Safety guard: If call is actually audio, divert immediately to audio notification
        if (com.msi.openchat.service.call.CallSessionGuard.isAudioCallId(callId) && !callId.startsWith("video_")) {
            Log.w(TAG, "Diverting audio call from showIncomingVideoCallNotification to showIncomingCallNotification: $callId")
            showIncomingCallNotification(context, callId, callerId, callerName)
            return
        }

        // Mutual exclusion guard: Never show incoming video call notification if user is already on an audio call
        if (com.msi.openchat.service.call.CallSessionCoordinator.isActive() ||
            com.msi.openchat.service.call.CallSessionGuard.isAudioCallActive()) {
            Log.w(TAG, "Active audio call in progress, suppressing incoming video notification: $callId")
            return
        }

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val fullScreenIntent = com.msi.openchat.feature.videocall.VideoCallActivity.createIncomingIntent(
            context = context,
            callId = callId,
            callerId = callerId,
            callerName = callerName
        )
        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            Constants.videoFullScreenRequestCode(callId),
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Accept Action -> PendingIntent.getActivity launching VideoCallActivity directly with autoAccept=true (UNIQUE request code)
        val acceptIntent = com.msi.openchat.feature.videocall.VideoCallActivity.createAutoAcceptIntent(
            context = context,
            callId = callId,
            peerUserId = callerId,
            peerName = callerName
        )
        val acceptPendingIntent = PendingIntent.getActivity(
            context,
            Constants.videoAcceptRequestCode(callId),
            acceptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Decline Action via VideoCallActionReceiver (strictly isolated from audio)
        val declineIntent = Intent(context, com.msi.openchat.feature.videocall.VideoCallActionReceiver::class.java).apply {
            action = com.msi.openchat.feature.videocall.VideoCallActionReceiver.ACTION_DECLINE_VIDEO_CALL
            putExtra(com.msi.openchat.feature.videocall.VideoCallActionReceiver.EXTRA_CALL_ID, callId)
            putExtra(com.msi.openchat.feature.videocall.VideoCallActionReceiver.EXTRA_CALLER_ID, callerId)
        }
        val declinePendingIntent = PendingIntent.getBroadcast(
            context,
            Constants.videoDeclineRequestCode(callId),
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val callerPerson = Person.Builder()
            .setName(callerName)
            .setImportant(true)
            .build()

        val builder = silenceBuilderDefaults(
            NotificationCompat.Builder(context, Constants.CHANNEL_INCOMING_VIDEO_CALLS)
                .setContentTitle(context.getString(R.string.call_video_incoming_title))
                .setContentText(context.getString(R.string.notif_incoming_video_body, callerName))
                .setSmallIcon(R.drawable.baseline_videocam_24)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .setContentIntent(fullScreenPendingIntent)
                .setAutoCancel(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(com.msi.openchat.service.call.CallInvitationValidator.INVITATION_TTL_MS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    callerPerson,
                    declinePendingIntent,
                    acceptPendingIntent
                )
            )
        } else {
            builder.addAction(
                R.drawable.baseline_videocam_24,
                context.getString(R.string.friends_accept_button),
                acceptPendingIntent
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.friends_decline_button),
                declinePendingIntent
            )
        }

        manager.notify(Constants.NOTIFICATION_ID_VIDEO_CALL, builder.build())
        Log.i(
            TAG,
            "Notification posted [VIDEO_CALL] callId=$callId from=$callerName ts=${System.currentTimeMillis()} elapsed=${android.os.SystemClock.elapsedRealtime()}"
        )
        AppNotificationController.startIncomingCallFeedback(
            context,
            callId,
            Constants.CHANNEL_INCOMING_VIDEO_CALLS,
            true
        )

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isScreenOff = powerManager?.isInteractive == false
        val isLocked = keyguardManager?.isKeyguardLocked == true

        val canFullScreen = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            manager.canUseFullScreenIntent()
        if ((isScreenOff || isLocked) && canFullScreen) {
            try {
                context.startActivity(fullScreenIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to directly launch VideoCallActivity: ${e.message}")
            }
        }
    }

    fun cancelIncomingVideoCallNotification(context: Context) {
        AppServiceManager.stopCallRinging(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.cancel(Constants.NOTIFICATION_ID_VIDEO_CALL)
    }

    @JvmOverloads
    fun showMessageNotification(
        context: Context,
        conversationId: String,
        senderId: String,
        senderName: String,
        content: String,
        messageType: String = "text",
        isGroupMessage: Boolean = false
    ) {
        val category = if (isGroupMessage) {
            NotificationCategory.GROUP_MESSAGES
        } else {
            NotificationCategory.INCOMING_MESSAGES
        }
        val decision = AppNotificationController.evaluatePolicy(context, category, conversationId)
        if (!decision.shouldShowNotification) {
            Log.d(TAG, "Suppressed message notification for conv=$conversationId reason=${decision.suppressedReason}")
            return
        }
        if (isDuplicateRecentMessage(conversationId, senderId, content)) {
            Log.d(TAG, "Skipped duplicate message notification within ${MESSAGE_DEDUPE_WINDOW_MS}ms for conv=$conversationId")
            return
        }

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val rawDisplayBody = when (messageType) {
            "audio" -> context.getString(R.string.notif_voice_preview)
            "image" -> context.getString(R.string.notif_photo_preview)
            "file" -> context.getString(
                R.string.notif_attachment_preview,
                content.ifBlank { context.getString(R.string.common_file_cap) }
            )
            else -> content
        }
        val privacyCategory = if (isGroupMessage) {
            NotificationPrivacyController.Category.GROUP_MESSAGE
        } else {
            NotificationPrivacyController.Category.DIRECT_MESSAGE
        }
        val redacted = NotificationPrivacyController.resolve(
            context,
            privacyCategory,
            conversationId,
            senderName,
            rawDisplayBody
        )
        val visibleTitle = if (decision.hideLockScreenContent && !redacted.redacted) {
            context.getString(R.string.app_name)
        } else {
            redacted.title
        }
        val visibleBody = if (decision.hideLockScreenContent && !redacted.redacted) {
            context.getString(R.string.notif_private_hidden_content)
        } else {
            redacted.body
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
            putExtra(EXTRA_CONTACT_NAME, senderName)
            putExtra(EXTRA_CONTACT_ID, senderId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            conversationId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notifId = (conversationId.hashCode() and 0x7FFFFFFF).coerceAtLeast(100)
        val channelId = if (isGroupMessage) Constants.CHANNEL_GROUP_MESSAGES else Constants.CHANNEL_MESSAGES

        val builder = NotificationCompat.Builder(context, channelId)
            .setContentTitle(visibleTitle)
            .setContentText(visibleBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(visibleBody))
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        if (!decision.hideLockScreenContent && redacted.allowDirectReply) {
            val replyInput = androidx.core.app.RemoteInput.Builder(NotificationReplyReceiver.KEY_TEXT_REPLY)
                .setLabel(context.getString(R.string.notif_reply_hint, senderName))
                .build()

            val replyIntent = Intent(context, NotificationReplyReceiver::class.java).apply {
                action = NotificationReplyReceiver.ACTION_REPLY_MESSAGE
                putExtra(NotificationReplyReceiver.EXTRA_CONVERSATION_ID, conversationId)
                putExtra(NotificationReplyReceiver.EXTRA_RECIPIENT_ID, senderId)
                putExtra(NotificationReplyReceiver.EXTRA_RECIPIENT_NAME, senderName)
                putExtra(NotificationReplyReceiver.EXTRA_NOTIFICATION_ID, notifId)
            }
            val replyPendingIntent = PendingIntent.getBroadcast(
                context,
                notifId,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            val replyAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                context.getString(R.string.notif_reply_action),
                replyPendingIntent
            ).addRemoteInput(replyInput)
                .setAllowGeneratedReplies(true)
                .build()
            builder.addAction(replyAction)
        }

        applyRedactedPrivacyAndBadge(
            context,
            builder,
            channelId,
            android.R.drawable.stat_notify_chat,
            decision,
            redacted
        )

        if (decision.useGrouping) {
            builder.setGroup(AppNotificationController.GROUP_KEY_MESSAGES)
        }

        manager.notify(notifId, builder.build())

        if (decision.useGrouping) {
            val summary = NotificationCompat.Builder(context, channelId)
                .setContentTitle(context.getString(R.string.notif_group_summary_title))
                .setContentText(context.getString(R.string.notif_group_summary_body))
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setGroup(AppNotificationController.GROUP_KEY_MESSAGES)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
            applyPrivacyAndBadge(context, summary, channelId, android.R.drawable.stat_notify_chat, decision)
            manager.notify(AppNotificationController.SUMMARY_ID_MESSAGES, summary.build())
        }

        AppNotificationController.playNotificationFeedbackIfAllowed(context, category, decision)
        Log.i(
            TAG,
            "Notification posted [MESSAGE] conv=$conversationId from=$senderName ts=${System.currentTimeMillis()} elapsed=${android.os.SystemClock.elapsedRealtime()}"
        )
    }

    /**
     * Channel A "Friend Requests":
     * When someone sends a request -> notification "X sent you a friend request"
     * with Accept and Cancel action buttons, handled directly from notification
     * (via FriendActionReceiver, no app open required). On Accept -> accepted; on Cancel -> cancelled (no notif).
     */
    fun showFriendRequestNotification(
        context: Context,
        requestId: String,
        senderId: String,
        senderName: String
    ) {
        val decision = AppNotificationController.evaluatePolicy(
            context,
            NotificationCategory.INCOMING_FRIEND_REQUESTS,
            null
        )
        if (!decision.shouldShowNotification) return

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val notifId = (if (requestId.isNotBlank()) requestId.hashCode() else senderId.hashCode())
            .let { (it and 0x7FFFFFFF).coerceAtLeast(3000) }

        val contentIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NAVIGATE_FRIEND_REQUESTS, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Accept Action via FriendActionReceiver (BroadcastReceiver, no app open required)
        val acceptIntent = Intent(context, FriendActionReceiver::class.java).apply {
            action = FriendActionReceiver.ACTION_ACCEPT_FRIEND_REQUEST
            putExtra(FriendActionReceiver.EXTRA_REQUEST_ID, requestId)
            putExtra(FriendActionReceiver.EXTRA_SENDER_ID, senderId)
            putExtra(FriendActionReceiver.EXTRA_SENDER_NAME, senderName)
            putExtra(FriendActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
        }
        val acceptPendingIntent = PendingIntent.getBroadcast(
            context,
            notifId * 3 + 1,
            acceptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Cancel Action via FriendActionReceiver (BroadcastReceiver, no app open required)
        val cancelIntent = Intent(context, FriendActionReceiver::class.java).apply {
            action = FriendActionReceiver.ACTION_CANCEL_FRIEND_REQUEST
            putExtra(FriendActionReceiver.EXTRA_REQUEST_ID, requestId)
            putExtra(FriendActionReceiver.EXTRA_SENDER_ID, senderId)
            putExtra(FriendActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
        }
        val cancelPendingIntent = PendingIntent.getBroadcast(
            context,
            notifId * 3 + 2,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rawTitle = context.getString(R.string.notif_friend_request_title)
        val rawBody = context.getString(R.string.notif_friend_request_body, senderName)
        val redacted = NotificationPrivacyController.resolve(
            context,
            NotificationPrivacyController.Category.SOCIAL,
            null,
            rawTitle,
            rawBody
        )

        val builder = NotificationCompat.Builder(context, Constants.CHANNEL_FRIEND_REQUESTS)
            .setContentTitle(redacted.title)
            .setContentText(
                if (decision.hideLockScreenContent && !redacted.redacted) {
                    context.getString(R.string.notif_private_hidden_content)
                } else {
                    redacted.body
                }
            )
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)

        if (!decision.hideLockScreenContent && redacted.allowQuickActions) {
            builder.addAction(
                android.R.drawable.ic_input_add,
                context.getString(R.string.friends_accept_button),
                acceptPendingIntent
            )
            builder.addAction(
                android.R.drawable.ic_delete,
                context.getString(R.string.common_cancel),
                cancelPendingIntent
            )
        }

        applyRedactedPrivacyAndBadge(
            context,
            builder,
            Constants.CHANNEL_FRIEND_REQUESTS,
            android.R.drawable.stat_notify_more,
            decision,
            redacted
        )

        manager.notify(notifId, builder.build())
        AppNotificationController.playNotificationFeedbackIfAllowed(
            context,
            NotificationCategory.INCOMING_FRIEND_REQUESTS,
            decision
        )
        Log.i(
            TAG,
            "Notification posted [FRIEND_REQUEST] requestId=$requestId from=$senderName ts=${System.currentTimeMillis()} elapsed=${android.os.SystemClock.elapsedRealtime()}"
        )
    }

    fun showFriendRequestNotification(
        context: Context,
        senderName: String
    ) {
        showFriendRequestNotification(context, requestId = "", senderId = "", senderName = senderName)
    }

    /**
     * Channel B "Friend Accepted":
     * When a request is accepted, notify original sender "X accepted your friend request"
     * with a "Say Hi" action button; tapping it opens chat and sends an initial "Hi" message.
     */
    fun showFriendAcceptedNotification(
        context: Context,
        conversationId: String,
        friendId: String,
        friendName: String
    ) {
        val decision = AppNotificationController.evaluatePolicy(
            context,
            NotificationCategory.FRIEND_REQUEST_ACCEPTED,
            null
        )
        if (!decision.shouldShowNotification) return

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val notifId = (conversationId.hashCode() and 0x7FFFFFFF).coerceAtLeast(4000)

        val contentIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
            putExtra(EXTRA_CONTACT_NAME, friendName)
            putExtra(EXTRA_CONTACT_ID, friendId)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // "Say Hi" Action button: opens chat with autoSendHi = true
        val sayHiIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
            putExtra(EXTRA_CONTACT_NAME, friendName)
            putExtra(EXTRA_CONTACT_ID, friendId)
            putExtra(EXTRA_AUTO_SEND_HI, true)
        }
        val sayHiPendingIntent = PendingIntent.getActivity(
            context,
            notifId * 3 + 1,
            sayHiIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rawTitle = context.getString(R.string.notif_friend_accepted_title)
        val rawBody = context.getString(R.string.notif_friend_accepted_body, friendName)
        val redacted = NotificationPrivacyController.resolve(
            context,
            NotificationPrivacyController.Category.SOCIAL,
            conversationId.ifBlank { null },
            rawTitle,
            rawBody
        )

        val builder = NotificationCompat.Builder(context, Constants.CHANNEL_FRIEND_ACCEPTED)
            .setContentTitle(redacted.title)
            .setContentText(
                if (decision.hideLockScreenContent && !redacted.redacted) {
                    context.getString(R.string.notif_private_hidden_content)
                } else {
                    redacted.body
                }
            )
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)

        if (!decision.hideLockScreenContent && redacted.allowQuickActions) {
            builder.addAction(
                android.R.drawable.ic_menu_send,
                context.getString(R.string.notif_say_hi),
                sayHiPendingIntent
            )
        }

        applyRedactedPrivacyAndBadge(
            context,
            builder,
            Constants.CHANNEL_FRIEND_ACCEPTED,
            android.R.drawable.stat_notify_more,
            decision,
            redacted
        )

        manager.notify(notifId, builder.build())
        AppNotificationController.playNotificationFeedbackIfAllowed(
            context,
            NotificationCategory.FRIEND_REQUEST_ACCEPTED,
            decision
        )
        Log.d(TAG, "Dispatched friend accepted notification (Channel B) for friend $friendName (conv=$conversationId)")
    }

    fun showNewFriendAddedNotification(
        context: Context,
        friendId: String,
        friendName: String,
        conversationId: String = ""
    ) {
        val decision = AppNotificationController.evaluatePolicy(
            context,
            NotificationCategory.NEW_FRIEND_ADDED,
            null
        )
        if (!decision.shouldShowNotification) return

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notifId = (friendId.hashCode() and 0x7FFFFFFF).coerceAtLeast(5000)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (conversationId.isNotBlank()) {
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_CONTACT_NAME, friendName)
                putExtra(EXTRA_CONTACT_ID, friendId)
            }
        }
        val pi = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rawTitle = context.getString(R.string.notif_new_friend_added_title)
        val rawBody = context.getString(R.string.notif_new_friend_added_body, friendName)
        val redacted = NotificationPrivacyController.resolve(
            context,
            NotificationPrivacyController.Category.SOCIAL,
            conversationId.ifBlank { null },
            rawTitle,
            rawBody
        )

        val builder = NotificationCompat.Builder(context, Constants.CHANNEL_FRIENDS)
            .setContentTitle(redacted.title)
            .setContentText(redacted.body)
            .setSmallIcon(R.drawable.ic_notifications_24)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setContentIntent(pi)
            .setAutoCancel(true)

        applyRedactedPrivacyAndBadge(
            context,
            builder,
            Constants.CHANNEL_FRIENDS,
            R.drawable.ic_notifications_24,
            decision,
            redacted
        )
        manager.notify(notifId, builder.build())
        AppNotificationController.playNotificationFeedbackIfAllowed(context, NotificationCategory.NEW_FRIEND_ADDED, decision)
    }

    fun showAnnouncementNotification(context: Context, title: String, body: String) {
        dispatchInformationalNotification(
            context = context,
            category = NotificationCategory.NEW_FEATURE_ANNOUNCEMENTS,
            channelId = Constants.CHANNEL_ANNOUNCEMENTS,
            notifId = 6001,
            title = title.ifBlank { context.getString(R.string.notif_cat_announcements) },
            body = body,
            priority = NotificationCompat.PRIORITY_DEFAULT
        )
    }

    fun showAppUpdateNotification(context: Context, title: String, body: String) {
        dispatchInformationalNotification(
            context = context,
            category = NotificationCategory.APP_UPDATES,
            channelId = Constants.CHANNEL_APP_UPDATES,
            notifId = 6002,
            title = title.ifBlank { context.getString(R.string.notif_cat_app_updates) },
            body = body,
            priority = NotificationCompat.PRIORITY_DEFAULT
        )
    }

    fun showSecurityAlertNotification(context: Context, title: String, body: String) {
        dispatchInformationalNotification(
            context = context,
            category = NotificationCategory.SECURITY_ALERTS,
            channelId = Constants.CHANNEL_SECURITY_ALERTS,
            notifId = (7000 + ((title.hashCode() and 0x7FFF) % 500)),
            title = title.ifBlank { context.getString(R.string.notif_cat_security_alerts) },
            body = body,
            priority = NotificationCompat.PRIORITY_HIGH
        )
    }

    fun showImportantAccountNotification(context: Context, title: String, body: String) {
        dispatchInformationalNotification(
            context = context,
            category = NotificationCategory.IMPORTANT_ACCOUNT_NOTIFICATIONS,
            channelId = Constants.CHANNEL_IMPORTANT_ACCOUNT,
            notifId = (7500 + ((title.hashCode() and 0x7FFF) % 500)),
            title = title.ifBlank { context.getString(R.string.notif_cat_important_account) },
            body = body,
            priority = NotificationCompat.PRIORITY_HIGH
        )
    }

    private fun dispatchInformationalNotification(
        context: Context,
        category: NotificationCategory,
        channelId: String,
        notifId: Int,
        title: String,
        body: String,
        priority: Int
    ) {
        val decision = AppNotificationController.evaluatePolicy(context, category, null)
        if (!decision.shouldShowNotification) return

        initChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSmallIcon(R.drawable.ic_notifications_24)
            .setPriority(priority)
            .setContentIntent(pi)
            .setAutoCancel(true)

        applyPrivacyAndBadge(context, builder, channelId, R.drawable.ic_notifications_24, decision)
        manager.notify(notifId, builder.build())
        AppNotificationController.playNotificationFeedbackIfAllowed(context, category, decision)
    }

    private fun applyPrivacyAndBadge(
        context: Context,
        builder: NotificationCompat.Builder,
        channelId: String,
        smallIcon: Int,
        decision: AppNotificationController.NotificationDecision
    ) {
        silenceBuilderDefaults(builder)
        if (decision.hideLockScreenContent) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            val publicNotification = silenceBuilderDefaults(
                NotificationCompat.Builder(context, channelId)
                    .setSmallIcon(smallIcon)
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText(context.getString(R.string.notif_private_hidden_content))
                    .setAutoCancel(true)
            ).build()
            builder.setPublicVersion(publicNotification)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }
        if (!decision.showBadge) {
            builder.setNumber(0)
        }
    }

    private fun applyRedactedPrivacyAndBadge(
        context: Context,
        builder: NotificationCompat.Builder,
        channelId: String,
        smallIcon: Int,
        decision: AppNotificationController.NotificationDecision,
        redacted: NotificationPrivacyController.RedactedNotification
    ) {
        silenceBuilderDefaults(builder)
        val isPrivate = decision.hideLockScreenContent ||
            redacted.visibility == NotificationCompat.VISIBILITY_PRIVATE
        if (isPrivate) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            val publicNotification = silenceBuilderDefaults(
                NotificationCompat.Builder(context, channelId)
                    .setSmallIcon(smallIcon)
                    .setContentTitle(redacted.publicTitle)
                    .setContentText(redacted.publicBody)
                    .setAutoCancel(true)
            ).build()
            builder.setPublicVersion(publicNotification)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }
        if (!decision.showBadge) {
            builder.setNumber(0)
        }
    }

    /**
     * Contextual connection notification handling routed through AppNotificationController
     * to honor background sync visibility, reconnection alerts, debounce protection, and sound/vibration settings.
     */
    fun updateConnectionNotification(context: Context, status: String, isConnected: Boolean) {
        AppNotificationController.handleConnectionStateChange(
            context,
            isConnected,
            !isConnected,
            status
        )
    }

    fun cancelConnectionNotification(context: Context) {
        AppNotificationController.cancelAllConnectionNotifications(context)
    }
}
