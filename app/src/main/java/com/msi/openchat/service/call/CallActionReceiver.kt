package com.msi.openchat.service.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.service.AppServiceManager
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.service.notification.OpenChatNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * BroadcastReceiver for handling call notification actions:
 * - Answer incoming call
 * - Decline incoming call
 * - End active ongoing call
 * - Toggle speakerphone during active call
 */
class CallActionReceiver : BroadcastReceiver() {
    private val tag = "OpenChat_CallAction"

    companion object {
        const val ACTION_ACCEPT_CALL = "com.msi.openchat.action.ACCEPT_CALL"
        const val ACTION_DECLINE_CALL = "com.msi.openchat.action.DECLINE_CALL"
        const val ACTION_END_CALL = "com.msi.openchat.action.END_CALL"
        const val ACTION_TOGGLE_SPEAKER = "com.msi.openchat.action.TOGGLE_SPEAKER"
        const val ACTION_TOGGLE_MUTE = "com.msi.openchat.action.TOGGLE_MUTE"
        const val ACTION_DISMISS_INCOMING_UI = "com.msi.openchat.action.DISMISS_INCOMING_UI"

        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_CALLER_ID = "extra_caller_id"
        const val EXTRA_CALLER_NAME = "extra_caller_name"
        const val EXTRA_DISMISS_REASON = "extra_dismiss_reason"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
        val callerId = intent.getStringExtra(EXTRA_CALLER_ID).orEmpty()
        val callerName = intent.getStringExtra(EXTRA_CALLER_NAME)
            ?: context.getString(R.string.call_caller_fallback)

        Log.i(tag, "Received call action: $action for callId=$callId")

        when (action) {
            ACTION_DECLINE_CALL -> {
                if (CallSessionGuard.isVideoCall(callId, null)) {
                    Log.w(tag, "Audio receiver ignored video callId=$callId")
                    return
                }
                IncomingCallCoordinator.markCallDeclined(context, callId, IncomingCallCoordinator.MediaType.AUDIO)
                AppServiceManager.stopCallRinging(context)
                OpenChatNotificationManager.cancelIncomingCallNotification(context)
                context.sendBroadcast(Intent(ACTION_DISMISS_INCOMING_UI).apply {
                    setPackage(context.packageName)
                    putExtra(EXTRA_CALL_ID, callId)
                    putExtra(EXTRA_DISMISS_REASON, "declined")
                })

                if (callId.isNotBlank()) {
                    val appContext = context.applicationContext
                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                                ServiceLocator.initialize(appContext)
                                com.msi.openchat.core.backend.BackendManager.initialize(appContext)
                                com.msi.openchat.core.backend.BackendManager.ensureAuthenticatedForBackgroundSync()
                                val currentUid = FirebaseManager.auth.currentUser?.uid
                                    ?: ServiceLocator.sessionManager.getUserId()
                                if (!currentUid.isNullOrBlank()) {
                                    ServiceLocator.callRepository.clearIncomingAudioCall(currentUid)
                                }
                                ServiceLocator.callRepository.updateAudioCallStatus(
                                    callId = callId,
                                    status = "declined",
                                    endReason = appContext.getString(R.string.call_declined_from_notif)
                                )
                                if (callerId.isNotBlank()) {
                                    ServiceLocator.callRepository.sendSignaling(
                                        callId = callId,
                                        receiverId = callerId,
                                        type = "bye",
                                        payload = "{\"reason\":\"declined\"}"
                                    )
                                }
                                Log.i(tag, "Successfully declined audio call $callId from notification action")
                            }
                        } catch (e: Exception) {
                            Log.e(tag, "Error declining audio call from receiver: ${e.message}")
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }

            ACTION_ACCEPT_CALL -> {
                if (CallSessionGuard.isVideoCall(callId, null)) {
                    Log.w(tag, "Audio receiver ignored video accept callId=$callId")
                    return
                }
                IncomingCallCoordinator.markCallAccepted(context, callId, IncomingCallCoordinator.MediaType.AUDIO)
                AppServiceManager.stopCallRinging(context)
                OpenChatNotificationManager.cancelIncomingCallNotification(context)
                context.sendBroadcast(Intent(ACTION_DISMISS_INCOMING_UI).apply {
                    setPackage(context.packageName)
                    putExtra(EXTRA_CALL_ID, callId)
                    putExtra(EXTRA_DISMISS_REASON, "accepted")
                })

                // Connect audio immediately inside OpenChatCallService in background — NO Activity start
                OpenChatCallService.acceptCallService(
                    context = context.applicationContext,
                    callId = callId,
                    contactId = callerId,
                    contactName = callerName
                )
            }

            ACTION_END_CALL -> {
                Log.i(tag, "Ending active call via CallSessionCoordinator")
                val wasActive = CallSessionCoordinator.isActive()
                CallSessionCoordinator.endCall()
                if (!wasActive) {
                    OpenChatCallService.stopCallService(context)
                }
            }

            ACTION_TOGGLE_SPEAKER -> {
                Log.i(tag, "Toggling speakerphone via CallSessionCoordinator")
                CallSessionCoordinator.toggleSpeaker()
            }

            ACTION_TOGGLE_MUTE -> {
                Log.i(tag, "Toggling mute via CallSessionCoordinator")
                CallSessionCoordinator.toggleMute()
            }
        }
    }
}
