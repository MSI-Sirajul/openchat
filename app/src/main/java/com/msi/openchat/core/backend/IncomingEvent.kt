package com.msi.openchat.core.backend

/**
 * Unified typed incoming event model dispatched through [BackendManager].
 * Supports FCM push messages, RTDB listeners, and background sync triggers.
 */
data class IncomingEvent(
    val eventId: String,
    val type: Type,
    val recipientId: String? = null,
    val senderId: String = "",
    val senderName: String = "",
    val title: String = "",
    val body: String = "",
    val conversationId: String = "",
    val callId: String = "",
    val callType: String = "",
    val requestId: String = "",
    val messageType: String = "text",
    val isGroupMessage: Boolean = false,
    val isHighPriority: Boolean = false,
    val source: String = SOURCE_FCM,
    val timestampMs: Long = 0L,
    val createdAtRaw: String? = null
) {
    enum class Type {
        MESSAGE,
        AUDIO_CALL,
        VIDEO_CALL,
        CALL_CANCEL,
        MISSED_AUDIO_CALL,
        MISSED_VIDEO_CALL,
        FRIEND_REQUEST,
        FRIEND_ACCEPTED,
        NEW_FRIEND,
        ANNOUNCEMENT,
        APP_UPDATE,
        SECURITY_ALERT,
        ACCOUNT_IMPORTANT,
        SYNC,
        UNKNOWN
    }

    enum class DispatchResult {
        HANDLED,
        IGNORED_DUPLICATE,
        IGNORED_WRONG_RECIPIENT,
        IGNORED_UNAUTHENTICATED,
        IGNORED_INVALID_PAYLOAD,
        IGNORED_LOW_PRIORITY,
        IGNORED_BUSY
    }

    companion object {
        const val SOURCE_FCM = "fcm"
        const val SOURCE_RTDB = "rtdb"

        fun fromRawMap(
            data: Map<String, String>,
            fallbackEventId: String? = null,
            fallbackTitle: String? = null,
            fallbackBody: String? = null,
            isHighPriority: Boolean = false,
            source: String = SOURCE_FCM
        ): IncomingEvent {
            val rawType = data["type"]?.trim()?.lowercase().orEmpty()
            val callId = data["call_id"]?.trim().orEmpty()
            val rawCallType = data["call_type"]?.trim()?.lowercase().orEmpty()
            val convId = data["conversation_id"]?.trim().orEmpty()
            val senderId = data["sender_id"]?.trim()
                ?: data["caller_id"]?.trim()
                ?: data["accepter_id"]?.trim()
                ?: data["friend_id"]?.trim()
                ?: ""
            val recipientId = data["recipient_id"]?.trim()?.takeIf { it.isNotBlank() }
                ?: data["to_user_id"]?.trim()?.takeIf { it.isNotBlank() }
                ?: data["receiver_id"]?.trim()?.takeIf { it.isNotBlank() }
            val title = fallbackTitle?.takeIf { it.isNotBlank() }
                ?: data["title"]?.trim().orEmpty()
            val body = fallbackBody?.takeIf { it.isNotBlank() }
                ?: data["body"]?.trim().orEmpty()
            val senderName = data["caller_name"]?.trim()?.takeIf { it.isNotBlank() }
                ?: data["sender_name"]?.trim()?.takeIf { it.isNotBlank() }
                ?: data["accepter_name"]?.trim()?.takeIf { it.isNotBlank() }
                ?: data["friend_name"]?.trim()?.takeIf { it.isNotBlank() }
                ?: title
            val requestId = data["request_id"]?.trim()?.ifBlank { null }
                ?: data["id"]?.trim().orEmpty()
            val msgId = data["message_id"]?.trim()?.ifBlank { null }
                ?: data["event_id"]?.trim()?.ifBlank { null }
                ?: data["id"]?.trim()?.ifBlank { null }
                ?: fallbackEventId?.trim()?.ifBlank { null }
            val createdAtRaw = data["created_at"]?.trim()?.takeIf { it.isNotBlank() }
                ?: data["timestamp"]?.trim()?.takeIf { it.isNotBlank() }
            val tsMs = data["timestamp"]?.toLongOrNull()
                ?: createdAtRaw?.toLongOrNull()
                ?: 0L

            val resolvedType = when (rawType) {
                "incoming_video_call", "video_call" -> Type.VIDEO_CALL
                "incoming_audio_call", "audio_call" -> Type.AUDIO_CALL
                "incoming_call" -> {
                    val isVideo = rawCallType == "video" ||
                        callId.startsWith("video_") ||
                        callId.startsWith("vid_") ||
                        callId.contains("_video_") ||
                        callId.contains("video_call")
                    if (isVideo) Type.VIDEO_CALL else Type.AUDIO_CALL
                }
                "call_cancel", "call_cancelled", "call_canceled", "call_ended", "call_declined", "missed_call_dismiss" ->
                    Type.CALL_CANCEL
                "missed_audio_call" -> Type.MISSED_AUDIO_CALL
                "missed_video_call" -> Type.MISSED_VIDEO_CALL
                "new_message", "group_message", "message", "" -> Type.MESSAGE
                "friend_request" -> Type.FRIEND_REQUEST
                "friend_accepted" -> Type.FRIEND_ACCEPTED
                "new_friend" -> Type.NEW_FRIEND
                "feature_announcement" -> Type.ANNOUNCEMENT
                "app_update" -> Type.APP_UPDATE
                "security_alert" -> Type.SECURITY_ALERT
                "account_important" -> Type.ACCOUNT_IMPORTANT
                "sync", "background_sync", "data_sync" -> Type.SYNC
                else -> Type.UNKNOWN
            }

            // Build deterministic fallback ID for idempotency when sender omits event_id
            val resolvedEventId = when {
                !msgId.isNullOrBlank() -> "${resolvedType.name}:$msgId"
                resolvedType == Type.AUDIO_CALL || resolvedType == Type.VIDEO_CALL || resolvedType == Type.CALL_CANCEL -> {
                    if (callId.isNotBlank()) "${resolvedType.name}:$callId" else ""
                }
                resolvedType == Type.FRIEND_REQUEST && requestId.isNotBlank() -> "${resolvedType.name}:$requestId"
                resolvedType == Type.MESSAGE && convId.isNotBlank() && body.isNotBlank() -> {
                    if (tsMs > 0L) "MESSAGE:$convId:$senderId:$tsMs" else ""
                }
                else -> ""
            }

            return IncomingEvent(
                eventId = resolvedEventId,
                type = resolvedType,
                recipientId = recipientId,
                senderId = senderId,
                senderName = senderName,
                title = title,
                body = body,
                conversationId = convId,
                callId = callId,
                callType = rawCallType.ifBlank {
                    when (resolvedType) {
                        Type.VIDEO_CALL -> "video"
                        Type.AUDIO_CALL -> "audio"
                        else -> ""
                    }
                },
                requestId = requestId,
                messageType = data["message_type"]?.trim()?.ifBlank { null } ?: "text",
                isGroupMessage = rawType == "group_message" || data["is_group"] == "true",
                isHighPriority = isHighPriority,
                source = source,
                timestampMs = tsMs,
                createdAtRaw = createdAtRaw
            )
        }
    }
}
