package com.msi.openchat.data.repository

import android.util.Log
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.example.R
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.UserEnvironmentJsonStore
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.CallSignalingMessage
import com.msi.openchat.data.model.IceServerConfig
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.resume

/**
 * CallRepository
 * Isolated 1-to-1 AUDIO WebRTC calling session coordination and signaling
 * using dedicated Firebase Realtime Database paths:
 * - /audioCalls/{callId}
 * - /audioCallSignaling/{callId}
 * - /users/{receiverId}/incomingAudioCall
 *
 * Video calls are handled strictly by VideoCallSignaling on /videoCalls and /videoCallSignaling.
 */
class CallRepository(
    private val sessionManager: SessionManager,
    private val userRepository: UserRepository
) {
    private val tag = "OpenChat_AudioCallRepo"
    private val audioCallsRef get() = FirebaseManager.audioCallsRef
    private val audioCallSignalingRef get() = FirebaseManager.audioCallSignalingRef
    private val remoteSyncScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun getUserEnvStore(userId: String? = sessionManager.getUserId()): UserEnvironmentJsonStore? {
        val uid = userId?.takeIf { it.isNotBlank() } ?: return null
        val ctx = ServiceLocator.contextOrNull() ?: return null
        return try {
            OpenChatDatabase.getInstance(ctx, uid).userEnvironmentStore()
        } catch (_: Exception) {
            null
        }
    }

    suspend fun initiateAudioCall(receiverId: String): Resource<CallSession> =
        initiateCall(receiverId = receiverId, callType = "audio")

    suspend fun initiateCall(receiverId: String, callType: String = "audio"): Resource<CallSession> =
        withContext(Dispatchers.IO) {
            if (callType != "audio") {
                Log.e(tag, "Blocked non-audio call ($callType) in audio CallRepository")
                return@withContext Resource.Error("CallRepository handles audio calls only")
            }

            val callerId = FirebaseManager.auth.currentUser?.uid ?: sessionManager.getUserId()
                ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

            try {
                val callId = com.msi.openchat.service.call.CallSessionGuard.generateAudioCallId()
                val nowTime = System.currentTimeMillis().toString()

                val callData = HashMap<String, Any?>()
                callData["id"] = callId
                callData["caller_id"] = callerId
                callData["receiver_id"] = receiverId
                callData["call_type"] = "audio"
                callData["status"] = "calling"
                callData["created_at"] = nowTime
                callData["started_at"] = nowTime

                val callerProfile = when (val p = userRepository.getCurrentUserProfile()) {
                    is Resource.Success -> p.data
                    else -> null
                }
                val callerName = callerProfile?.displayName?.ifBlank { callerProfile.username } ?: ServiceLocator.getString(R.string.app_name)

                val incomingAudioData = HashMap<String, Any?>()
                incomingAudioData["call_id"] = callId
                incomingAudioData["caller_id"] = callerId
                incomingAudioData["caller_name"] = callerName
                incomingAudioData["call_type"] = "audio"
                incomingAudioData["created_at"] = nowTime

                val updates = HashMap<String, Any?>()
                updates["/audioCalls/$callId"] = callData
                updates["/users/$receiverId/incomingAudioCall"] = incomingAudioData

                val receiverProfile = when (val p = userRepository.getUserProfile(receiverId)) {
                    is Resource.Success -> p.data
                    else -> null
                }

                suspendCancellableCoroutine<Resource<CallSession>> { continuation ->
                    FirebaseManager.database.reference.updateChildren(updates).addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            try {
                                audioCallsRef.child(callId).child("status").onDisconnect().setValue("missed")
                            } catch (_: Exception) {}
                            FirebaseManager.usersRef.child(receiverId).child("incomingAudioCall")
                                .onDisconnect().removeValue()
                            continuation.resume(
                                Resource.Success(
                                    CallSession(
                                        id = callId,
                                        callerId = callerId,
                                        receiverId = receiverId,
                                        callType = "audio",
                                        status = "calling",
                                        startedAt = nowTime,
                                        callerProfile = callerProfile,
                                        receiverProfile = receiverProfile
                                    )
                                )
                            )
                        } else {
                            continuation.resume(Resource.Error(task.exception?.message ?: ServiceLocator.getString(R.string.call_voice_initiate_failed)))
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(tag, "initiateAudioCall error: ${e.message}", e)
                Resource.Error(e.message ?: ServiceLocator.getString(R.string.call_voice_initiate_failed), e)
            }
        }

    suspend fun updateAudioCallStatus(
        callId: String,
        status: String,
        durationSeconds: Int = 0,
        endReason: String? = null
    ) = updateCallStatus(callId, status, durationSeconds, endReason)

    suspend fun updateCallStatus(
        callId: String,
        status: String,
        durationSeconds: Int = 0,
        endReason: String? = null
    ) = withContext(Dispatchers.IO) {
        if (callId.isBlank() || com.msi.openchat.service.call.CallSessionGuard.isVideoCall(callId, null)) {
            Log.w(tag, "Ignoring updateCallStatus for non-audio callId=$callId")
            return@withContext
        }

        val updates = HashMap<String, Any?>()
        updates["status"] = status
        if (durationSeconds > 0) {
            updates["duration_seconds"] = durationSeconds
        }
        if (!endReason.isNullOrBlank()) {
            updates["end_reason"] = endReason
        }
        if (status == "connected") {
            updates["connected_at"] = System.currentTimeMillis().toString()
            try {
                audioCallsRef.child(callId).child("status").onDisconnect().cancel()
            } catch (_: Exception) {}
        }
        val isTerminal = status in listOf("declined", "missed", "ended", "failed", "busy", "cancelled", "canceled")
        if (isTerminal) {
            updates["ended_at"] = System.currentTimeMillis().toString()
            try {
                audioCallsRef.child(callId).child("status").onDisconnect().cancel()
            } catch (_: Exception) {}
        }

        audioCallsRef.child(callId).updateChildren(updates)

        if (isTerminal) {
            audioCallsRef.child(callId).addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val receiverId = snapshot.child("receiver_id").getValue(String::class.java)
                    if (!receiverId.isNullOrBlank()) {
                        clearIncomingAudioCall(receiverId)
                    }
                }
                override fun onCancelled(error: DatabaseError) {}
            })
        }
    }

    data class CallInvitationCheck(
        val verdict: com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict,
        val status: String? = null,
        val createdAt: String? = null,
        val connectedAt: String? = null,
        val callerId: String? = null
    )

    suspend fun verifyActiveAudioInvitation(
        callId: String,
        fallbackCreatedAt: String? = null
    ): CallInvitationCheck = withContext(Dispatchers.IO) {
        if (callId.isBlank() || com.msi.openchat.service.call.CallSessionGuard.isVideoCall(callId, null)) {
            return@withContext CallInvitationCheck(
                verdict = com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.INVALID
            )
        }
        try {
            kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                suspendCancellableCoroutine<CallInvitationCheck> { continuation ->
                    audioCallsRef.child(callId).addListenerForSingleValueEvent(object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            if (!snapshot.exists()) {
                                val fallbackFresh = com.msi.openchat.service.call.CallInvitationValidator.isInvitationFresh(fallbackCreatedAt)
                                continuation.resume(
                                    CallInvitationCheck(
                                        verdict = if (fallbackFresh) {
                                            com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.TERMINAL_CANCELLED
                                        } else {
                                            com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.STALE_EXPIRED
                                        },
                                        status = "missed",
                                        createdAt = fallbackCreatedAt
                                    )
                                )
                                return
                            }
                            val status = snapshot.child("status").getValue(String::class.java)
                            val createdAt = snapshot.child("created_at").getValue(String::class.java) ?: fallbackCreatedAt
                            val connectedAt = snapshot.child("connected_at").getValue(String::class.java)
                            val callerId = snapshot.child("caller_id").getValue(String::class.java)
                            val verdict = com.msi.openchat.service.call.CallInvitationValidator.evaluate(
                                callId = callId,
                                status = status,
                                createdAtRaw = createdAt,
                                connectedAtRaw = connectedAt
                            )
                            continuation.resume(
                                CallInvitationCheck(
                                    verdict = verdict,
                                    status = status,
                                    createdAt = createdAt,
                                    connectedAt = connectedAt,
                                    callerId = callerId
                                )
                            )
                        }

                        override fun onCancelled(error: DatabaseError) {
                            val fresh = com.msi.openchat.service.call.CallInvitationValidator.isInvitationFresh(fallbackCreatedAt)
                            continuation.resume(
                                CallInvitationCheck(
                                    verdict = if (fresh) {
                                        com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.VALID_RING
                                    } else {
                                        com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.STALE_EXPIRED
                                    },
                                    createdAt = fallbackCreatedAt
                                )
                            )
                        }
                    })
                }
            } ?: CallInvitationCheck(
                verdict = if (com.msi.openchat.service.call.CallInvitationValidator.isInvitationFresh(fallbackCreatedAt)) {
                    com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.STALE_EXPIRED
                } else {
                    com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.STALE_EXPIRED
                },
                status = "missed",
                createdAt = fallbackCreatedAt
            )
        } catch (_: Exception) {
            CallInvitationCheck(
                verdict = com.msi.openchat.service.call.CallInvitationValidator.InvitationVerdict.STALE_EXPIRED,
                status = "missed",
                createdAt = fallbackCreatedAt
            )
        }
    }

    fun writeMissedCallNotification(
        receiverId: String,
        callId: String,
        callerId: String,
        callerName: String
    ) {
        if (receiverId.isBlank() || callId.isBlank()) return
        try {
            val notifId = "${callId}_missed"
            val payload = hashMapOf<String, Any?>(
                "id" to notifId,
                "type" to "missed_audio_call",
                "call_id" to callId,
                "sender_id" to callerId,
                "sender_name" to callerName.ifBlank { ServiceLocator.getString(R.string.common_friend) },
                "title" to ServiceLocator.getString(R.string.chat_call_missed_audio),
                "body" to callerName.ifBlank { ServiceLocator.getString(R.string.common_friend) },
                "created_at" to System.currentTimeMillis().toString(),
                "is_read" to false
            )
            FirebaseManager.database.reference
                .child("notifications")
                .child(receiverId)
                .child(notifId)
                .setValue(payload)
        } catch (e: Exception) {
            Log.w(tag, "writeMissedCallNotification warning: ${e.message}")
        }
    }

    fun clearIncomingAudioCall(userId: String) {
        if (userId.isNotBlank()) {
            val node = FirebaseManager.usersRef.child(userId).child("incomingAudioCall")
            try {
                node.onDisconnect().cancel()
            } catch (_: Exception) {}
            node.removeValue()
        }
    }

    suspend fun sendSignaling(
        callId: String,
        receiverId: String,
        type: String,
        payload: String
    ): Resource<Unit> = sendSignalingMessage(callId, receiverId, type, payload)

    suspend fun sendSignalingMessage(
        callId: String,
        receiverId: String,
        type: String,
        payload: String
    ): Resource<Unit> = withContext(Dispatchers.IO) {
        if (callId.isBlank() || com.msi.openchat.service.call.CallSessionGuard.isVideoCall(callId, null)) {
            return@withContext Resource.Error("Invalid audio callId: $callId")
        }

        val senderId = FirebaseManager.auth.currentUser?.uid ?: sessionManager.getUserId()
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

        val messageId = audioCallSignalingRef.child(callId).push().key ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis().toString()

        val data = HashMap<String, Any?>()
        data["id"] = messageId
        data["call_id"] = callId
        data["sender_id"] = senderId
        data["receiver_id"] = receiverId
        data["type"] = type
        data["payload"] = payload
        data["created_at"] = now

        suspendCancellableCoroutine<Resource<Unit>> { continuation ->
            audioCallSignalingRef.child(callId).child(messageId).setValue(data).addOnCompleteListener { task ->
                if (task.isSuccessful) continuation.resume(Resource.Success(Unit))
                else continuation.resume(Resource.Error(task.exception?.message ?: ServiceLocator.getString(R.string.call_signaling_send_failed)))
            }
        }
    }

    suspend fun getSignalingMessages(
        callId: String,
        sinceTimestamp: String? = null
    ): Resource<List<CallSignalingMessage>> = withContext(Dispatchers.IO) {
        if (callId.isBlank() || com.msi.openchat.service.call.CallSessionGuard.isVideoCall(callId, null)) {
            return@withContext Resource.Success(emptyList())
        }
        suspendCancellableCoroutine<Resource<List<CallSignalingMessage>>> { continuation ->
            audioCallSignalingRef.child(callId).addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val list = mutableListOf<CallSignalingMessage>()
                    for (child in snapshot.children) {
                        val id = child.child("id").getValue(String::class.java) ?: child.key.orEmpty()
                        val senderId = child.child("sender_id").getValue(String::class.java).orEmpty()
                        val receiverId = child.child("receiver_id").getValue(String::class.java).orEmpty()
                        val type = child.child("type").getValue(String::class.java).orEmpty()
                        val payload = child.child("payload").getValue(String::class.java).orEmpty()
                        val createdAt = child.child("created_at").getValue(String::class.java)

                        list.add(
                            CallSignalingMessage(
                                id = id,
                                callId = callId,
                                senderId = senderId,
                                receiverId = receiverId,
                                type = type,
                                payload = payload,
                                createdAt = createdAt
                            )
                        )
                    }
                    continuation.resume(Resource.Success(list))
                }

                override fun onCancelled(error: DatabaseError) {
                    continuation.resume(Resource.Error(error.message))
                }
            })
        }
    }

    fun observeSignalingMessages(callId: String): Flow<CallSignalingMessage> = callbackFlow {
        if (callId.isBlank() || com.msi.openchat.service.call.CallSessionGuard.isVideoCall(callId, null)) {
            close()
            return@callbackFlow
        }

        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val id = snapshot.child("id").getValue(String::class.java) ?: snapshot.key.orEmpty()
                val senderId = snapshot.child("sender_id").getValue(String::class.java).orEmpty()
                val receiverId = snapshot.child("receiver_id").getValue(String::class.java).orEmpty()
                val type = snapshot.child("type").getValue(String::class.java).orEmpty()
                val payload = snapshot.child("payload").getValue(String::class.java).orEmpty()
                val createdAt = snapshot.child("created_at").getValue(String::class.java)

                trySend(
                    CallSignalingMessage(
                        id = id,
                        callId = callId,
                        senderId = senderId,
                        receiverId = receiverId,
                        type = type,
                        payload = payload,
                        createdAt = createdAt
                    )
                )
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(tag, "observeSignalingMessages cancelled for $callId: ${error.message}")
            }
        }

        val ref = audioCallSignalingRef.child(callId)
        ref.addChildEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    fun observeCallSession(callId: String): Flow<CallSession> = callbackFlow {
        if (callId.isBlank() || com.msi.openchat.service.call.CallSessionGuard.isVideoCall(callId, null)) {
            close()
            return@callbackFlow
        }

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.exists()) {
                    val id = snapshot.child("id").getValue(String::class.java) ?: callId
                    val callerId = snapshot.child("caller_id").getValue(String::class.java).orEmpty()
                    val receiverId = snapshot.child("receiver_id").getValue(String::class.java).orEmpty()
                    val callType = snapshot.child("call_type").getValue(String::class.java) ?: "audio"
                    val status = snapshot.child("status").getValue(String::class.java) ?: "calling"
                    val startedAt = snapshot.child("started_at").getValue(String::class.java)
                    val endedAt = snapshot.child("ended_at").getValue(String::class.java)

                    trySend(
                        CallSession(
                            id = id,
                            callerId = callerId,
                            receiverId = receiverId,
                            callType = callType,
                            status = status,
                            startedAt = startedAt,
                            endedAt = endedAt
                        )
                    )
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(tag, "observeCallSession cancelled for $callId: ${error.message}")
            }
        }

        val ref = audioCallsRef.child(callId)
        try {
            ref.addValueEventListener(listener)
        } catch (e: Exception) {
            close(e)
        }
        awaitClose { ref.removeEventListener(listener) }
    }

    /**
     * Real-time observer of all audio & video call sessions between the current user and [peerId].
     * Reuses the existing indexed RTDB `/audioCalls` and `/videoCalls` nodes so both participants
     * receive live status updates without violating owner-only `/messages` security rules.
     */
    fun observeConversationCalls(peerId: String, limitPerQuery: Int = 40): Flow<List<CallSession>> = callbackFlow {
        val currentUserId = FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: sessionManager.getUserId()?.takeIf { it.isNotBlank() }
        if (currentUserId.isNullOrBlank() || peerId.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }

        val audioCallerMap = LinkedHashMap<String, CallSession>()
        val audioReceiverMap = LinkedHashMap<String, CallSession>()
        val videoCallerMap = LinkedHashMap<String, CallSession>()
        val videoReceiverMap = LinkedHashMap<String, CallSession>()

        fun emitMerged() {
            val merged = LinkedHashMap<String, CallSession>()
            audioCallerMap.forEach { (k, v) -> merged[k] = v }
            audioReceiverMap.forEach { (k, v) -> merged[k] = v }
            videoCallerMap.forEach { (k, v) -> merged[k] = v }
            videoReceiverMap.forEach { (k, v) -> merged[k] = v }
            val sorted = merged.values.sortedBy {
                DateTimeUtils.parseTimestampEpochMsOrZero(it.startedAt ?: it.createdAt)
            }
            trySend(sorted)
        }

        fun parseCall(child: DataSnapshot, defaultType: String): CallSession? {
            val callerId = child.child("caller_id").getValue(String::class.java).orEmpty()
            val receiverId = child.child("receiver_id").getValue(String::class.java).orEmpty()
            val matchesPair = (callerId == currentUserId && receiverId == peerId) ||
                (callerId == peerId && receiverId == currentUserId)
            if (!matchesPair) return null
            val id = child.child("id").getValue(String::class.java) ?: child.key.orEmpty()
            if (id.isBlank()) return null
            val callType = child.child("call_type").getValue(String::class.java) ?: defaultType
            val status = child.child("status").getValue(String::class.java) ?: "ended"
            val startedAt = child.child("started_at").getValue(String::class.java)
            val connectedAt = child.child("connected_at").getValue(String::class.java)
            val createdAt = child.child("created_at").getValue(String::class.java)
            val endedAt = child.child("ended_at").getValue(String::class.java)
            val duration = (child.child("duration_seconds").value as? Number)?.toInt() ?: 0
            val endReason = child.child("end_reason").getValue(String::class.java)
            return CallSession(
                id = id,
                callerId = callerId,
                receiverId = receiverId,
                callType = callType,
                status = status,
                startedAt = startedAt,
                connectedAt = connectedAt,
                endedAt = endedAt,
                durationSeconds = duration,
                endReason = endReason,
                createdAt = createdAt
            )
        }

        fun attachQuery(
            query: com.google.firebase.database.Query,
            targetMap: LinkedHashMap<String, CallSession>,
            defaultType: String
        ): ValueEventListener {
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    targetMap.clear()
                    for (child in snapshot.children) {
                        val session = parseCall(child, defaultType)
                        if (session != null) {
                            targetMap[session.id] = session
                        }
                    }
                    emitMerged()
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(tag, "observeConversationCalls cancelled ($defaultType): ${error.message}")
                }
            }
            query.addValueEventListener(listener)
            return listener
        }

        val audioCallerQuery = audioCallsRef.orderByChild("caller_id").equalTo(currentUserId).limitToLast(limitPerQuery)
        val audioReceiverQuery = audioCallsRef.orderByChild("receiver_id").equalTo(currentUserId).limitToLast(limitPerQuery)
        val videoCallerQuery = FirebaseManager.videoCallsRef.orderByChild("caller_id").equalTo(currentUserId).limitToLast(limitPerQuery)
        val videoReceiverQuery = FirebaseManager.videoCallsRef.orderByChild("receiver_id").equalTo(currentUserId).limitToLast(limitPerQuery)

        val l1 = try { attachQuery(audioCallerQuery, audioCallerMap, "audio") } catch (_: Exception) { null }
        val l2 = try { attachQuery(audioReceiverQuery, audioReceiverMap, "audio") } catch (_: Exception) { null }
        val l3 = try { attachQuery(videoCallerQuery, videoCallerMap, "video") } catch (_: Exception) { null }
        val l4 = try { attachQuery(videoReceiverQuery, videoReceiverMap, "video") } catch (_: Exception) { null }

        awaitClose {
            l1?.let { runCatching { audioCallerQuery.removeEventListener(it) } }
            l2?.let { runCatching { audioReceiverQuery.removeEventListener(it) } }
            l3?.let { runCatching { videoCallerQuery.removeEventListener(it) } }
            l4?.let { runCatching { videoReceiverQuery.removeEventListener(it) } }
        }
    }

    private suspend fun fetchQuerySnapshot(
        query: com.google.firebase.database.Query
    ): DataSnapshot? {
        return withTimeoutOrNull(4000L) {
            suspendCancellableCoroutine<DataSnapshot?> { continuation ->
                val listener = object : ValueEventListener {
                    override fun onDataChange(snap: DataSnapshot) {
                        if (continuation.isActive) continuation.resume(snap)
                    }
                    override fun onCancelled(error: DatabaseError) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
                query.addListenerForSingleValueEvent(listener)
                continuation.invokeOnCancellation {
                    query.removeEventListener(listener)
                }
            }
        }
    }

    private suspend fun fetchUserCallsSnapshots(
        ref: com.google.firebase.database.DatabaseReference,
        userId: String,
        limit: Int
    ): List<DataSnapshot> = coroutineScope {
        val asCaller = async {
            fetchQuerySnapshot(ref.orderByChild("caller_id").equalTo(userId).limitToLast(limit))
        }
        val asReceiver = async {
            fetchQuerySnapshot(ref.orderByChild("receiver_id").equalTo(userId).limitToLast(limit))
        }
        listOfNotNull(asCaller.await(), asReceiver.await())
    }

    private suspend fun fetchCallClearWatermarks(currentUserId: String): Pair<Long, Long> {
        val envStore = getUserEnvStore(currentUserId)
        var audioCleared = envStore?.getAudioCallsClearedAtMs() ?: 0L
        var videoCleared = envStore?.getVideoCallsClearedAtMs() ?: 0L
        try {
            val snap = withTimeoutOrNull(2000L) {
                suspendCancellableCoroutine<DataSnapshot?> { continuation ->
                    val ref = FirebaseManager.userChatStatesRef.child(currentUserId).child("_call_history")
                    val listener = object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            if (continuation.isActive) continuation.resume(snapshot)
                        }
                        override fun onCancelled(error: DatabaseError) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                    ref.addListenerForSingleValueEvent(listener)
                    continuation.invokeOnCancellation {
                        ref.removeEventListener(listener)
                    }
                }
            }
            if (snap != null && snap.exists()) {
                val remoteAudio = (snap.child("audio_cleared_at_ms").value as? Number)?.toLong() ?: 0L
                val remoteVideo = (snap.child("video_cleared_at_ms").value as? Number)?.toLong() ?: 0L
                audioCleared = maxOf(audioCleared, remoteAudio)
                videoCleared = maxOf(videoCleared, remoteVideo)
                envStore?.mergeCallClearedWatermarks(audioCleared, videoCleared)
            }
        } catch (_: Exception) {}
        return audioCleared to videoCleared
    }

    suspend fun clearCallHistory(isVideo: Boolean): Resource<Unit> = withContext(Dispatchers.IO) {
        val currentUserId = FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: sessionManager.getUserId()?.takeIf { it.isNotBlank() }
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

        try {
            val envStore = getUserEnvStore(currentUserId)
            val existingCalls = envStore?.getCachedSnapshot()?.callHistory.orEmpty()
            val maxExistingTs = existingCalls
                .filter { (it.callType == "video" || it.id.startsWith("vid_")) == isVideo }
                .maxOfOrNull { DateTimeUtils.parseTimestampEpochMsOrZero(it.startedAt ?: it.createdAt) }
                ?: 0L

            val serverNow = com.msi.openchat.core.backend.BackendManager.estimatedServerTimeMs()
            val clearTs = maxOf(serverNow, System.currentTimeMillis(), maxExistingTs, 1L)

            envStore?.clearCallHistoryByType(isVideo = isVideo, clearedAtMs = clearTs)

            remoteSyncScope.launch {
                try {
                    val updates = HashMap<String, Any?>()
                    if (isVideo) {
                        updates["video_cleared_at_ms"] = clearTs
                    } else {
                        updates["audio_cleared_at_ms"] = clearTs
                    }
                    updates["updated_at_ms"] = clearTs
                    withTimeoutOrNull(2500L) {
                        suspendCancellableCoroutine<Boolean> { continuation ->
                            FirebaseManager.userChatStatesRef
                                .child(currentUserId)
                                .child("_call_history")
                                .updateChildren(updates) { error, _ ->
                                    if (continuation.isActive) {
                                        continuation.resume(error == null)
                                    }
                                }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(tag, "clearCallHistory remote sync notice: ${e.message}")
                }
            }

            Resource.Success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "clearCallHistory error: ${e.message}", e)
            Resource.Error(
                e.message ?: ServiceLocator.getString(com.msi.openchat.core.common.R.string.common_something_went_wrong),
                e
            )
        }
    }

    suspend fun getCallHistory(): Resource<List<CallSession>> = withContext(Dispatchers.IO) {
        val currentUserId = FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: sessionManager.getUserId()?.takeIf { it.isNotBlank() }
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

        val (audioClearedAtMs, videoClearedAtMs) = fetchCallClearWatermarks(currentUserId)

        val (audioSnaps, videoSnaps, legacySnaps) = coroutineScope {
            val audioDef = async { fetchUserCallsSnapshots(audioCallsRef, currentUserId, 40) }
            val videoDef = async { fetchUserCallsSnapshots(FirebaseManager.videoCallsRef, currentUserId, 40) }
            val legacyDef = async { fetchUserCallsSnapshots(FirebaseManager.callsRef, currentUserId, 20) }
            Triple(audioDef.await(), videoDef.await(), legacyDef.await())
        }

        if (audioSnaps.isEmpty() && videoSnaps.isEmpty() && legacySnaps.isEmpty()) {
            val cachedCalls = getUserEnvStore(currentUserId)?.getCachedSnapshot()?.callHistory.orEmpty()
            val filteredCached = cachedCalls.filter { call ->
                val isVideo = call.callType == "video" || call.id.startsWith("vid_")
                val watermark = if (isVideo) videoClearedAtMs else audioClearedAtMs
                if (watermark <= 0L) true else DateTimeUtils.parseTimestampEpochMsOrZero(call.startedAt ?: call.createdAt) > watermark
            }
            return@withContext Resource.Success(filteredCached)
        }

        val callsById = LinkedHashMap<String, CallSession>()
        val userIdsToFetch = mutableSetOf<String>()

        fun collectFrom(snap: DataSnapshot?, defaultType: String) {
            if (snap == null) return
            for (child in snap.children) {
                val callerId = child.child("caller_id").getValue(String::class.java).orEmpty()
                val receiverId = child.child("receiver_id").getValue(String::class.java).orEmpty()
                if (callerId == currentUserId || receiverId == currentUserId) {
                    val id = child.child("id").getValue(String::class.java) ?: child.key.orEmpty()
                    val callType = child.child("call_type").getValue(String::class.java) ?: defaultType
                    val status = child.child("status").getValue(String::class.java) ?: "ended"
                    val startedAt = child.child("started_at").getValue(String::class.java)
                    val connectedAt = child.child("connected_at").getValue(String::class.java)
                    val createdAt = child.child("created_at").getValue(String::class.java)
                    val endedAt = child.child("ended_at").getValue(String::class.java)
                    val duration = (child.child("duration_seconds").value as? Number)?.toInt() ?: 0
                    val endReason = child.child("end_reason").getValue(String::class.java)

                    val isVideo = callType == "video" || id.startsWith("vid_")
                    val watermark = if (isVideo) videoClearedAtMs else audioClearedAtMs
                    val callTs = DateTimeUtils.parseTimestampEpochMsOrZero(startedAt ?: createdAt)
                    if (watermark > 0L && (callTs <= 0L || callTs <= watermark)) {
                        continue
                    }

                    callsById[id] = CallSession(
                        id = id,
                        callerId = callerId,
                        receiverId = receiverId,
                        callType = callType,
                        status = status,
                        createdAt = createdAt,
                        startedAt = startedAt,
                        connectedAt = connectedAt,
                        endedAt = endedAt,
                        durationSeconds = duration,
                        endReason = endReason
                    )
                    userIdsToFetch.add(if (callerId == currentUserId) receiverId else callerId)
                }
            }
        }

        audioSnaps.forEach { collectFrom(it, "audio") }
        videoSnaps.forEach { collectFrom(it, "video") }
        legacySnaps.forEach { collectFrom(it, "audio") }

        val profiles = if (userIdsToFetch.isNotEmpty()) {
            withTimeoutOrNull(3500L) {
                userRepository.getUserProfiles(userIdsToFetch.toList())
            } ?: userIdsToFetch.mapNotNull { uid ->
                userRepository.getCachedProfile(uid)?.let { uid to it }
            }.toMap()
        } else {
            emptyMap()
        }

        val populated = callsById.values
            .sortedByDescending { DateTimeUtils.parseTimestampEpochMsOrZero(it.startedAt ?: it.createdAt) }
            .map { call ->
                val otherId = if (call.callerId == currentUserId) call.receiverId else call.callerId
                call.copy(
                    callerProfile = if (call.callerId == currentUserId) null else profiles[otherId],
                    receiverProfile = if (call.callerId == currentUserId) profiles[otherId] else null
                )
            }

        Resource.Success(populated)
    }

    suspend fun getIceServers(): List<IceServerConfig> = listOf(
        IceServerConfig(urls = listOf("stun:stun.l.google.com:19302")),
        IceServerConfig(urls = listOf("stun:stun1.l.google.com:19302")),
        IceServerConfig(urls = listOf("stun:stun2.l.google.com:19302")),
        IceServerConfig(urls = listOf("stun:stun3.l.google.com:19302")),
        IceServerConfig(urls = listOf("stun:stun4.l.google.com:19302"))
    )
}
