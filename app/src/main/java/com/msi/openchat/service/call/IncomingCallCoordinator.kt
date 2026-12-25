package com.msi.openchat.service.call

import android.content.Context
import android.util.Log
import com.example.R
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.IncomingEvent
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.service.notification.OpenChatNotificationManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Centralized single source of truth for incoming Audio and Video call coordination.
 *
 * Shared by:
 * - FCM push delivery ([com.msi.openchat.service.notification.OpenChatFirebaseMessagingService]
 *   via [BackendManager.dispatchIncomingEvent])
 * - Firebase RTDB listeners ([OpenChatKeepAliveService] `incomingAudioCall`, `incomingVideoCall`,
 *   and `/notifications/{uid}`)
 *
 * Guarantees:
 * 1. **Instant Alerting**: Posts the full-screen `CallStyle` notification + ringtone/vibration
 *    immediately without blocking on RTDB round-trips, chat screens, or call-history sync.
 * 2. **Strict `callId` Deduplication**: Simultaneous FCM + RTDB arrivals for the same call ID
 *    (even with different FCM `messageId` / RTDB `notifKey` values) trigger exactly ONE
 *    notification, ONE ringtone, and ONE `"ringing"` acknowledgment.
 * 3. **Async Authoritative Verification**: Confirms call validity in the background right after
 *    claiming; automatically cancels ghost/stale/cancelled calls and shows missed-call alert once.
 * 4. **Safe `callId`-Scoped Cancellation**: A stale empty RTDB snapshot or old cancel event cannot
 *    dismiss a newer active FCM-delivered incoming call.
 * 5. **Strict Media Isolation**: Audio call handling never initializes video classes/resources;
 *    ordinary messages never touch call services.
 */
object IncomingCallCoordinator {
    private const val TAG = "IncomingCallCoord"
    private const val MAX_TRACKED_CALLS = 128
    private const val STATE_TTL_MS = 5 * 60 * 1000L // 5 minutes
    const val FCM_HYDRATION_GRACE_MS = 10_000L

    enum class MediaType {
        AUDIO,
        VIDEO
    }

    enum class CallClaimState {
        RINGING,
        ACCEPTED,
        DECLINED,
        BUSY,
        CANCELLED,
        ENDED,
        EXPIRED
    }

    enum class HandleResult {
        ALERTED_IMMEDIATELY,
        DUPLICATE_IGNORED,
        BUSY_DECLINED,
        EXPIRED_IGNORED,
        INVALID_IGNORED
    }

    data class IncomingCallRequest(
        val callId: String,
        val callerId: String,
        val callerName: String,
        val mediaType: MediaType,
        val source: String = IncomingEvent.SOURCE_FCM,
        val createdAtRaw: String? = null
    )

    private data class TrackedCall(
        val callId: String,
        val mediaType: MediaType,
        val source: String,
        var state: CallClaimState,
        var updatedAtMs: Long,
        var confirmedInRtdb: Boolean = source == IncomingEvent.SOURCE_RTDB
    )

    data class VerificationOutcome(
        val verdict: CallInvitationValidator.InvitationVerdict,
        val status: String = "",
        val connectedAt: String? = null
    )

    interface CallAlertDelegate {
        fun showIncomingAudio(context: Context, callId: String, callerId: String, callerName: String)
        fun showIncomingVideo(context: Context, callId: String, callerId: String, callerName: String)
        fun cancelIncomingAudio(context: Context)
        fun cancelIncomingVideo(context: Context)
        fun showMissedAudio(context: Context, callerName: String)
        fun showMissedVideo(context: Context, callerName: String)
    }

    interface RemoteCallVerifier {
        suspend fun verifyInvitation(
            context: Context,
            callId: String,
            mediaType: MediaType,
            createdAtRaw: String?
        ): VerificationOutcome

        suspend fun ackRinging(context: Context, callId: String, callerId: String, mediaType: MediaType)

        suspend fun respondBusy(context: Context, callId: String, callerId: String, mediaType: MediaType)

        suspend fun clearIncomingNode(context: Context, mediaType: MediaType)
    }

    private val defaultAlertDelegate = object : CallAlertDelegate {
        override fun showIncomingAudio(context: Context, callId: String, callerId: String, callerName: String) {
            OpenChatNotificationManager.showIncomingCallNotification(context, callId, callerId, callerName)
        }

        override fun showIncomingVideo(context: Context, callId: String, callerId: String, callerName: String) {
            OpenChatNotificationManager.showIncomingVideoCallNotification(context, callId, callerId, callerName)
        }

        override fun cancelIncomingAudio(context: Context) {
            OpenChatNotificationManager.cancelIncomingCallNotification(context)
        }

        override fun cancelIncomingVideo(context: Context) {
            OpenChatNotificationManager.cancelIncomingVideoCallNotification(context)
        }

        override fun showMissedAudio(context: Context, callerName: String) {
            OpenChatNotificationManager.showMissedCallNotification(context, callerName)
        }

        override fun showMissedVideo(context: Context, callerName: String) {
            OpenChatNotificationManager.showMissedVideoCallNotification(context, callerName)
        }
    }

    private val defaultRemoteVerifier = object : RemoteCallVerifier {
        override suspend fun verifyInvitation(
            context: Context,
            callId: String,
            mediaType: MediaType,
            createdAtRaw: String?
        ): VerificationOutcome {
            ServiceLocator.initialize(context)
            BackendManager.ensureAuthenticatedForBackgroundSync()
            return if (mediaType == MediaType.VIDEO) {
                val signaling = com.msi.openchat.feature.videocall.VideoCallSignaling(ServiceLocator.sessionManager)
                val check = signaling.verifyActiveVideoInvitation(callId, createdAtRaw)
                VerificationOutcome(check.verdict, check.status.orEmpty(), check.connectedAt)
            } else {
                val check = ServiceLocator.callRepository.verifyActiveAudioInvitation(callId, createdAtRaw)
                VerificationOutcome(check.verdict, check.status.orEmpty(), check.connectedAt)
            }
        }

        override suspend fun ackRinging(context: Context, callId: String, callerId: String, mediaType: MediaType) {
            ServiceLocator.initialize(context)
            if (mediaType == MediaType.VIDEO) {
                val signaling = com.msi.openchat.feature.videocall.VideoCallSignaling(ServiceLocator.sessionManager)
                signaling.updateCallStatus(callId, "ringing")
                if (callerId.isNotBlank()) {
                    signaling.sendSignaling(callId, callerId, "ringing", "{}")
                }
            } else {
                if (callerId.isNotBlank()) {
                    ServiceLocator.callRepository.sendSignaling(callId, callerId, "ringing", "{}")
                }
                ServiceLocator.callRepository.updateAudioCallStatus(callId, "ringing")
            }
        }

        override suspend fun respondBusy(context: Context, callId: String, callerId: String, mediaType: MediaType) {
            ServiceLocator.initialize(context)
            BackendManager.ensureAuthenticatedForBackgroundSync()
            val uid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId().orEmpty()
            if (mediaType == MediaType.VIDEO) {
                val signaling = com.msi.openchat.feature.videocall.VideoCallSignaling(ServiceLocator.sessionManager)
                if (callerId.isNotBlank()) {
                    signaling.notifyBusy(callId, callerId)
                }
                if (uid.isNotBlank()) {
                    signaling.clearIncomingVideoCall(uid)
                }
            } else {
                ServiceLocator.callRepository.updateAudioCallStatus(
                    callId = callId,
                    status = "busy",
                    endReason = context.getString(R.string.call_busy_on_another)
                )
                if (callerId.isNotBlank()) {
                    ServiceLocator.callRepository.sendSignaling(callId, callerId, "bye", "{\"reason\":\"busy\"}")
                }
                if (uid.isNotBlank()) {
                    ServiceLocator.callRepository.clearIncomingAudioCall(uid)
                }
            }
        }

        override suspend fun clearIncomingNode(context: Context, mediaType: MediaType) {
            ServiceLocator.initialize(context)
            val uid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId().orEmpty()
            if (uid.isBlank()) return
            if (mediaType == MediaType.VIDEO) {
                val signaling = com.msi.openchat.feature.videocall.VideoCallSignaling(ServiceLocator.sessionManager)
                signaling.clearIncomingVideoCall(uid)
            } else {
                ServiceLocator.callRepository.clearIncomingAudioCall(uid)
            }
        }
    }

    private val lock = Any()
    private val trackedCalls = object : LinkedHashMap<String, TrackedCall>(MAX_TRACKED_CALLS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackedCall>?): Boolean {
            return size > MAX_TRACKED_CALLS
        }
    }

    @Volatile
    private var currentlyRingingCallId: String? = null

    @Volatile
    private var currentlyRingingMediaType: MediaType? = null

    @Volatile
    private var alertDelegate: CallAlertDelegate = defaultAlertDelegate

    @Volatile
    private var remoteVerifier: RemoteCallVerifier = defaultRemoteVerifier

    @Volatile
    private var clockMs: () -> Long = { System.currentTimeMillis() }

    @Volatile
    private var isOtherCallActiveProvider: (String) -> Boolean = { incomingCallId ->
        val activeGuardId = CallSessionGuard.activeCallId.value
        val activeAudioId = CallSessionCoordinator.currentCallId.value
        val guardBusy = CallSessionGuard.isAnyCallActive() && activeGuardId != incomingCallId
        val audioBusy = CallSessionCoordinator.isActive() && activeAudioId != incomingCallId
        val videoBusy = isVideoSessionActiveForOtherCall(incomingCallId)
        guardBusy || audioBusy || videoBusy
    }

    @Volatile
    private var missedCallDedupe: (String) -> Boolean = { key ->
        BackendManager.shouldProcessMissedCallOnce(key)
    }

    @Volatile
    private var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    private var coordinatorScope = CoroutineScope(ioDispatcher + SupervisorJob())

    /**
     * Checks active video call state only when a video call ID is actually tracked in
     * [CallSessionGuard] or when querying busy state, avoiding eager video initialization
     * during unrelated audio/message paths.
     */
    private fun isVideoSessionActiveForOtherCall(incomingCallId: String): Boolean {
        if (!CallSessionGuard.isVideoCallActive()) return false
        val activeVideoId = CallSessionGuard.activeCallId.value
        return activeVideoId != incomingCallId
    }

    /**
     * Handles an incoming audio or video call from ANY source (FCM or RTDB).
     *
     * Fast-path: immediately validates freshness, claims `callId` atomically, and triggers
     * notification + ringtone/vibration without blocking on network round-trips.
     * Then verifies authoritative status asynchronously in the background.
     */
    fun handleIncomingCall(
        context: Context,
        request: IncomingCallRequest,
        skipAsyncVerification: Boolean = false
    ): HandleResult {
        val appCtx = context.applicationContext ?: context
        val callId = request.callId.trim()
        if (callId.isBlank()) return HandleResult.INVALID_IGNORED

        val mediaType = resolveAuthoritativeMediaType(callId, request.mediaType)
        val callerName = request.callerName.ifBlank {
            try {
                appCtx.getString(R.string.common_friend)
            } catch (_: Exception) {
                "Friend"
            }
        }
        val now = clockMs()

        // Local freshness check prevents obviously expired payloads (>45s old) from ringing
        if (!CallInvitationValidator.isInvitationFresh(request.createdAtRaw, nowMs = now)) {
            synchronized(lock) {
                pruneExpiredLocked(now)
                trackedCalls[callId] = TrackedCall(
                    callId = callId,
                    mediaType = mediaType,
                    source = request.source,
                    state = CallClaimState.EXPIRED,
                    updatedAtMs = now
                )
            }
            Log.i(TAG, "Ignored locally expired ${mediaType.name} call=$callId")
            return HandleResult.EXPIRED_IGNORED
        }

        val shouldSendBusy: Boolean
        synchronized(lock) {
            pruneExpiredLocked(now)

            // 1. Strict callId deduplication across FCM, /notifications, and /incoming*Call
            val existing = trackedCalls[callId]
            if (existing != null && (now - existing.updatedAtMs) < STATE_TTL_MS) {
                if (request.source == IncomingEvent.SOURCE_RTDB) {
                    existing.confirmedInRtdb = true
                }
                Log.d(
                    TAG,
                    "Deduped ${mediaType.name} call=$callId from=${request.source} (already ${existing.state})"
                )
                return HandleResult.DUPLICATE_IGNORED
            }

            // 2. Mutual exclusion: if another active call or ringing call exists, respond busy
            val ringingOther = currentlyRingingCallId != null && currentlyRingingCallId != callId
            val activeOther = isOtherCallActiveProvider(callId)
            if (ringingOther || activeOther) {
                trackedCalls[callId] = TrackedCall(
                    callId = callId,
                    mediaType = mediaType,
                    source = request.source,
                    state = CallClaimState.BUSY,
                    updatedAtMs = now
                )
                shouldSendBusy = true
            } else {
                // 3. Atomically claim callId as RINGING before posting notification or ringtone
                trackedCalls[callId] = TrackedCall(
                    callId = callId,
                    mediaType = mediaType,
                    source = request.source,
                    state = CallClaimState.RINGING,
                    updatedAtMs = now,
                    confirmedInRtdb = request.source == IncomingEvent.SOURCE_RTDB
                )
                currentlyRingingCallId = callId
                currentlyRingingMediaType = mediaType
                shouldSendBusy = false
            }
        }

        if (shouldSendBusy) {
            Log.w(TAG, "Another call is active/ringing; declining ${mediaType.name} call=$callId as busy")
            coordinatorScope.launch {
                try {
                    remoteVerifier.respondBusy(appCtx, callId, request.callerId, mediaType)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed sending busy response for call=$callId: ${e.message}")
                }
            }
            return HandleResult.BUSY_DECLINED
        }

        // 4. INSTANT alert path — zero network waits, zero UI/history sync waits
        Log.i(TAG, "Immediately alerting ${mediaType.name} call=$callId from=${request.source}")
        try {
            if (mediaType == MediaType.VIDEO) {
                alertDelegate.showIncomingVideo(appCtx, callId, request.callerId, callerName)
            } else {
                alertDelegate.showIncomingAudio(appCtx, callId, request.callerId, callerName)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed posting incoming call alert for $callId: ${e.message}", e)
        }

        // 5. Async verification & caller "ringing" ACK
        if (!skipAsyncVerification) {
            coordinatorScope.launch {
                verifyAndAckAsync(appCtx, callId, request.callerId, callerName, mediaType, request.createdAtRaw)
            }
        }

        return HandleResult.ALERTED_IMMEDIATELY
    }

    private suspend fun verifyAndAckAsync(
        appCtx: Context,
        callId: String,
        callerId: String,
        callerName: String,
        mediaType: MediaType,
        createdAtRaw: String?
    ) {
        try {
            val outcome = remoteVerifier.verifyInvitation(appCtx, callId, mediaType, createdAtRaw)

            // If user already accepted/declined/cancelled while RTDB check was in-flight, do nothing
            val stillRinging = synchronized(lock) {
                val tracked = trackedCalls[callId]
                tracked != null && tracked.state == CallClaimState.RINGING
            }
            if (!stillRinging) return

            if (outcome.verdict == CallInvitationValidator.InvitationVerdict.VALID_RING) {
                synchronized(lock) {
                    trackedCalls[callId]?.confirmedInRtdb = true
                }
                try {
                    remoteVerifier.ackRinging(appCtx, callId, callerId, mediaType)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed sending ringing ACK for $callId: ${e.message}")
                }
            } else {
                Log.i(
                    TAG,
                    "Async verification cancelled ghost/stale ${mediaType.name} call=$callId (verdict=${outcome.verdict}, status=${outcome.status})"
                )
                val cancelled = cancelIncomingCall(
                    context = appCtx,
                    callId = callId,
                    mediaType = mediaType,
                    newState = if (outcome.verdict == CallInvitationValidator.InvitationVerdict.STALE_EXPIRED) {
                        CallClaimState.EXPIRED
                    } else {
                        CallClaimState.CANCELLED
                    }
                )
                try {
                    remoteVerifier.clearIncomingNode(appCtx, mediaType)
                } catch (_: Exception) {}

                val shouldMissed = cancelled && CallInvitationValidator.shouldNotifyMissedCall(
                    status = outcome.status,
                    connectedAtRaw = outcome.connectedAt,
                    wasStaleExpired = outcome.verdict == CallInvitationValidator.InvitationVerdict.STALE_EXPIRED
                )
                val prefix = if (mediaType == MediaType.VIDEO) "video" else "audio"
                if (shouldMissed && missedCallDedupe("${prefix}_$callId")) {
                    if (mediaType == MediaType.VIDEO) {
                        alertDelegate.showMissedVideo(appCtx, callerName)
                    } else {
                        alertDelegate.showMissedAudio(appCtx, callerName)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Async call verification error for $callId: ${e.message}")
        }
    }

    /**
     * Safely cancels an incoming call notification & ringtone scoped strictly by [callId].
     * Also records [newState] so any delayed/retried payload for [callId] cannot re-ring.
     *
     * @return `true` if this call matched the currently ringing call and was dismissed.
     */
    fun cancelIncomingCall(
        context: Context,
        callId: String?,
        mediaType: MediaType? = null,
        newState: CallClaimState = CallClaimState.CANCELLED
    ): Boolean {
        val appCtx = context.applicationContext ?: context
        val normalizedId = callId?.trim().orEmpty()
        val now = clockMs()

        val dismissMediaType: MediaType?
        synchronized(lock) {
            pruneExpiredLocked(now)
            if (normalizedId.isNotBlank()) {
                val resolvedType = mediaType
                    ?: trackedCalls[normalizedId]?.mediaType
                    ?: if (CallSessionGuard.isVideoCall(normalizedId, null)) MediaType.VIDEO else MediaType.AUDIO
                val existing = trackedCalls[normalizedId]
                if (existing != null) {
                    existing.state = newState
                    existing.updatedAtMs = now
                } else {
                    trackedCalls[normalizedId] = TrackedCall(
                        callId = normalizedId,
                        mediaType = resolvedType,
                        source = IncomingEvent.SOURCE_RTDB,
                        state = newState,
                        updatedAtMs = now
                    )
                }

                if (currentlyRingingCallId == normalizedId) {
                    dismissMediaType = currentlyRingingMediaType ?: resolvedType
                    currentlyRingingCallId = null
                    currentlyRingingMediaType = null
                } else {
                    dismissMediaType = null
                }
            } else {
                // Blank callId cancel targets only the specified media type if currently ringing
                if (mediaType == null || currentlyRingingMediaType == mediaType) {
                    dismissMediaType = currentlyRingingMediaType ?: mediaType
                    currentlyRingingCallId?.let { id ->
                        trackedCalls[id]?.apply {
                            state = newState
                            updatedAtMs = now
                        }
                    }
                    currentlyRingingCallId = null
                    currentlyRingingMediaType = null
                } else {
                    dismissMediaType = null
                }
            }
        }

        if (dismissMediaType != null) {
            try {
                if (dismissMediaType == MediaType.VIDEO) {
                    alertDelegate.cancelIncomingVideo(appCtx)
                } else {
                    alertDelegate.cancelIncomingAudio(appCtx)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error cancelling incoming call notification: ${e.message}")
            }
            return true
        }
        return false
    }

    /**
     * Handles an empty snapshot on `/users/{uid}/incomingAudioCall` or `/incomingVideoCall`.
     * Protects freshly arrived FCM calls from being killed prematurely during RTDB hydration lag.
     */
    fun onIncomingNodeCleared(context: Context, mediaType: MediaType): Boolean {
        val appCtx = context.applicationContext ?: context
        val now = clockMs()
        val callIdToCancel: String?
        synchronized(lock) {
            val activeId = currentlyRingingCallId ?: return false
            val activeType = currentlyRingingMediaType ?: return false
            if (activeType != mediaType) return false

            val tracked = trackedCalls[activeId]
            if (tracked != null &&
                tracked.source == IncomingEvent.SOURCE_FCM &&
                !tracked.confirmedInRtdb &&
                (now - tracked.updatedAtMs) < FCM_HYDRATION_GRACE_MS
            ) {
                Log.d(
                    TAG,
                    "Preserving fresh FCM ${mediaType.name} call=$activeId during RTDB hydration grace window"
                )
                return false
            }
            callIdToCancel = activeId
        }
        return cancelIncomingCall(appCtx, callIdToCancel, mediaType, CallClaimState.CANCELLED)
    }

    fun markCallAccepted(context: Context, callId: String?, mediaType: MediaType? = null) {
        updateTerminalOrActiveState(context, callId, mediaType, CallClaimState.ACCEPTED, dismissAlert = true)
    }

    fun markCallDeclined(context: Context, callId: String?, mediaType: MediaType? = null) {
        updateTerminalOrActiveState(context, callId, mediaType, CallClaimState.DECLINED, dismissAlert = true)
    }

    fun markCallEnded(callId: String?) {
        val normalized = callId?.trim().orEmpty()
        if (normalized.isBlank()) return
        val now = clockMs()
        synchronized(lock) {
            val existing = trackedCalls[normalized]
            if (existing != null) {
                existing.state = CallClaimState.ENDED
                existing.updatedAtMs = now
            } else {
                trackedCalls[normalized] = TrackedCall(
                    callId = normalized,
                    mediaType = if (CallSessionGuard.isVideoCall(normalized, null)) MediaType.VIDEO else MediaType.AUDIO,
                    source = IncomingEvent.SOURCE_RTDB,
                    state = CallClaimState.ENDED,
                    updatedAtMs = now
                )
            }
            if (currentlyRingingCallId == normalized) {
                currentlyRingingCallId = null
                currentlyRingingMediaType = null
            }
        }
    }

    private fun updateTerminalOrActiveState(
        context: Context,
        callId: String?,
        mediaType: MediaType?,
        state: CallClaimState,
        dismissAlert: Boolean
    ) {
        val normalized = callId?.trim().orEmpty()
        val now = clockMs()
        val shouldDismissType: MediaType?
        synchronized(lock) {
            pruneExpiredLocked(now)
            val resolvedType = mediaType
                ?: if (normalized.isNotBlank() && CallSessionGuard.isVideoCall(normalized, null)) MediaType.VIDEO else MediaType.AUDIO
            if (normalized.isNotBlank()) {
                val existing = trackedCalls[normalized]
                if (existing != null) {
                    existing.state = state
                    existing.updatedAtMs = now
                } else {
                    trackedCalls[normalized] = TrackedCall(
                        callId = normalized,
                        mediaType = resolvedType,
                        source = IncomingEvent.SOURCE_RTDB,
                        state = state,
                        updatedAtMs = now
                    )
                }
            }
            if (dismissAlert && (normalized.isBlank() || currentlyRingingCallId == normalized)) {
                shouldDismissType = currentlyRingingMediaType ?: resolvedType
                currentlyRingingCallId = null
                currentlyRingingMediaType = null
            } else {
                shouldDismissType = null
            }
        }
        if (shouldDismissType != null) {
            val appCtx = context.applicationContext ?: context
            try {
                if (shouldDismissType == MediaType.VIDEO) {
                    alertDelegate.cancelIncomingVideo(appCtx)
                } else {
                    alertDelegate.cancelIncomingAudio(appCtx)
                }
            } catch (_: Exception) {}
        }
    }

    fun getCurrentlyRingingCallId(): String? = currentlyRingingCallId

    fun getCurrentlyRingingMediaType(): MediaType? = currentlyRingingMediaType

    fun isCallCurrentlyRinging(callId: String?): Boolean {
        val normalized = callId?.trim().orEmpty()
        if (normalized.isBlank()) return false
        return currentlyRingingCallId == normalized
    }

    fun clearAll() {
        synchronized(lock) {
            trackedCalls.clear()
            currentlyRingingCallId = null
            currentlyRingingMediaType = null
        }
    }

    private fun resolveAuthoritativeMediaType(callId: String, requested: MediaType): MediaType {
        return when {
            CallSessionGuard.isVideoCall(callId, null) -> MediaType.VIDEO
            CallSessionGuard.isAudioCallId(callId) -> MediaType.AUDIO
            else -> requested
        }
    }

    private fun pruneExpiredLocked(now: Long) {
        if (trackedCalls.size < MAX_TRACKED_CALLS / 2) return
        val it = trackedCalls.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value
            if ((now - entry.updatedAtMs) >= STATE_TTL_MS && entry.callId != currentlyRingingCallId) {
                it.remove()
            }
        }
    }

    // ---- Test Configuration Hooks ----

    fun configureForTests(
        alertDelegate: CallAlertDelegate = defaultAlertDelegate,
        remoteVerifier: RemoteCallVerifier = defaultRemoteVerifier,
        clockMs: () -> Long = { System.currentTimeMillis() },
        isOtherCallActiveProvider: (String) -> Boolean = { false },
        missedCallDedupe: (String) -> Boolean = { true },
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        synchronized(lock) {
            trackedCalls.clear()
            currentlyRingingCallId = null
            currentlyRingingMediaType = null
        }
        this.alertDelegate = alertDelegate
        this.remoteVerifier = remoteVerifier
        this.clockMs = clockMs
        this.isOtherCallActiveProvider = isOtherCallActiveProvider
        this.missedCallDedupe = missedCallDedupe
        this.ioDispatcher = ioDispatcher
        this.coordinatorScope = CoroutineScope(ioDispatcher + SupervisorJob())
    }

    fun resetDefaultsAfterTests() {
        synchronized(lock) {
            trackedCalls.clear()
            currentlyRingingCallId = null
            currentlyRingingMediaType = null
        }
        alertDelegate = defaultAlertDelegate
        remoteVerifier = defaultRemoteVerifier
        clockMs = { System.currentTimeMillis() }
        isOtherCallActiveProvider = { incomingCallId ->
            val activeGuardId = CallSessionGuard.activeCallId.value
            val activeAudioId = CallSessionCoordinator.currentCallId.value
            val guardBusy = CallSessionGuard.isAnyCallActive() && activeGuardId != incomingCallId
            val audioBusy = CallSessionCoordinator.isActive() && activeAudioId != incomingCallId
            val videoBusy = isVideoSessionActiveForOtherCall(incomingCallId)
            guardBusy || audioBusy || videoBusy
        }
        missedCallDedupe = { key -> BackendManager.shouldProcessMissedCallOnce(key) }
        ioDispatcher = Dispatchers.IO
        coordinatorScope = CoroutineScope(ioDispatcher + SupervisorJob())
    }
}
