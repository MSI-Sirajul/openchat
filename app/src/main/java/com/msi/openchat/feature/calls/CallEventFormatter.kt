package com.msi.openchat.feature.calls

import android.content.Context
import com.example.R
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Message
import java.util.Locale

/**
 * Pure formatting, state classification, and mapping helpers for in-chat call history items.
 *
 * Uses existing Firebase RTDB `/audioCalls` and `/videoCalls` sessions as the single source of truth
 * and maps them deterministically into transient `Message(type = "call_event")` timeline entries
 * keyed by `call_${call.id}` so reconnects and repeated callbacks never produce duplicates.
 */
object CallEventFormatter {

    const val MESSAGE_TYPE_CALL_EVENT = "call_event"
    const val MESSAGE_ID_PREFIX = "call_"

    enum class CallEventState {
        ACTIVE_OUTGOING,
        ACTIVE_INCOMING,
        ONGOING,
        COMPLETED,
        MISSED,
        DECLINED,
        BUSY,
        CANCELLED,
        FAILED,
        ENDED
    }

    fun isVideo(call: CallSession): Boolean {
        return call.callType.equals("video", ignoreCase = true) || call.id.startsWith("vid_")
    }

    fun isOutgoing(call: CallSession, currentUserId: String?): Boolean {
        if (currentUserId.isNullOrBlank()) return false
        return call.callerId == currentUserId
    }

    fun isActiveStatus(status: String?): Boolean {
        return when (status?.trim()?.lowercase()) {
            "calling", "ringing", "accepted", "connecting", "connected" -> true
            else -> false
        }
    }

    fun isCancelledReason(reason: String?): Boolean {
        val r = reason?.lowercase().orEmpty()
        return r.contains("cancel")
    }

    fun isMissedReason(reason: String?): Boolean {
        val r = reason?.lowercase().orEmpty()
        return r.contains("no answer") || r.contains("timeout") || r.contains("missed") || r.contains("unanswered")
    }

    fun isDeclinedReason(reason: String?): Boolean {
        val r = reason?.lowercase().orEmpty()
        return r.contains("declin") || r.contains("reject")
    }

    fun isBusyReason(reason: String?): Boolean {
        val r = reason?.lowercase().orEmpty()
        return r.contains("busy")
    }

    const val STALE_RINGING_MS = 90_000L
    const val STALE_ONGOING_MS = 4 * 60 * 60 * 1000L

    fun isSessionLive(call: CallSession): Boolean {
        val cid = call.id.trim()
        if (cid.isEmpty()) return false
        return try {
            if (isVideo(call)) {
                val mgr = com.msi.openchat.feature.videocall.VideoCallManager
                mgr.isCallActive() && mgr.uiState.value.callId == cid
            } else {
                val coord = com.msi.openchat.service.call.CallSessionCoordinator
                coord.isActive() && coord.currentCallId.value == cid
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun extractReferenceTimestampMs(call: CallSession): Long {
        val raw = call.startedAt?.takeIf { it.isNotBlank() }
            ?: call.createdAt?.takeIf { it.isNotBlank() }
            ?: call.connectedAt?.takeIf { it.isNotBlank() }
            ?: return 0L
        return DateTimeUtils.parseTimestampEpochMsOrZero(raw)
    }

    fun classifyState(call: CallSession, currentUserId: String?): CallEventState {
        return classifyState(
            call = call,
            currentUserId = currentUserId,
            nowMs = System.currentTimeMillis(),
            isCurrentlyLive = isSessionLive(call)
        )
    }

    fun classifyState(
        call: CallSession,
        currentUserId: String?,
        nowMs: Long,
        isCurrentlyLive: Boolean
    ): CallEventState {
        val status = call.status.trim().lowercase()
        val outgoing = isOutgoing(call, currentUserId)
        val refTs = extractReferenceTimestampMs(call)
        val ageMs = if (refTs > 0L && nowMs > refTs) nowMs - refTs else 0L
        val isStaleRinging = !isCurrentlyLive && refTs > 0L && ageMs > STALE_RINGING_MS
        val isStaleOngoing = !isCurrentlyLive && refTs > 0L && ageMs > STALE_ONGOING_MS

        return when (status) {
            "connected", "accepted", "connecting" -> {
                if (isStaleOngoing) {
                    if (call.durationSeconds > 0 || !call.connectedAt.isNullOrBlank()) {
                        CallEventState.COMPLETED
                    } else {
                        CallEventState.ENDED
                    }
                } else if (!isCurrentlyLive && refTs > 0L && ageMs > STALE_RINGING_MS && status == "connecting") {
                    CallEventState.ENDED
                } else {
                    CallEventState.ONGOING
                }
            }
            "calling", "ringing" -> {
                if (isStaleRinging) {
                    if (outgoing) CallEventState.CANCELLED else CallEventState.MISSED
                } else if (outgoing) {
                    CallEventState.ACTIVE_OUTGOING
                } else {
                    CallEventState.ACTIVE_INCOMING
                }
            }
            "missed" -> CallEventState.MISSED
            "declined", "rejected" -> CallEventState.DECLINED
            "busy" -> CallEventState.BUSY
            "cancelled", "canceled" -> CallEventState.CANCELLED
            "failed" -> CallEventState.FAILED
            "ended" -> when {
                call.durationSeconds > 0 || !call.connectedAt.isNullOrBlank() -> CallEventState.COMPLETED
                isCancelledReason(call.endReason) -> CallEventState.CANCELLED
                isMissedReason(call.endReason) -> CallEventState.MISSED
                isDeclinedReason(call.endReason) -> CallEventState.DECLINED
                isBusyReason(call.endReason) -> CallEventState.BUSY
                else -> CallEventState.ENDED
            }
            else -> if (call.durationSeconds > 0) CallEventState.COMPLETED else CallEventState.ENDED
        }
    }

    fun isActive(call: CallSession, currentUserId: String? = null): Boolean {
        return isActive(call, currentUserId, System.currentTimeMillis(), isSessionLive(call))
    }

    fun isActive(
        call: CallSession,
        currentUserId: String?,
        nowMs: Long,
        isCurrentlyLive: Boolean
    ): Boolean {
        return when (classifyState(call, currentUserId, nowMs, isCurrentlyLive)) {
            CallEventState.ACTIVE_OUTGOING,
            CallEventState.ACTIVE_INCOMING,
            CallEventState.ONGOING -> true
            else -> false
        }
    }

    fun isErrorState(state: CallEventState): Boolean {
        return when (state) {
            CallEventState.MISSED,
            CallEventState.DECLINED,
            CallEventState.BUSY,
            CallEventState.FAILED -> true
            else -> false
        }
    }

    fun formatDurationCompact(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hrs = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return when {
            hrs > 0 -> String.format(Locale.US, "%dh %02dm %02ds", hrs, mins, secs)
            mins > 0 -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }

    fun formatDuration(context: Context, seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hrs = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return when {
            hrs > 0 -> context.getString(R.string.chat_call_duration_hrs_mins, hrs, mins, secs)
            mins > 0 -> context.getString(R.string.chat_call_duration_mins_secs, mins, secs)
            else -> context.getString(R.string.chat_call_duration_secs, secs)
        }
    }

    fun toCallMessage(call: CallSession, conversationId: String): Message {
        val rawTs = call.startedAt ?: call.createdAt ?: call.endedAt
        val epochMs = DateTimeUtils.parseTimestampEpochMsOrZero(rawTs)
        val normalizedCreatedAt = DateTimeUtils.normalizeIsoTimestampOrNull(rawTs)
            ?: if (epochMs > 0L) DateTimeUtils.formatIsoFromEpochMs(epochMs) else null
        return Message(
            id = "$MESSAGE_ID_PREFIX${call.id}",
            conversationId = conversationId,
            senderId = call.callerId,
            type = MESSAGE_TYPE_CALL_EVENT,
            content = call.endReason,
            mediaDurationSeconds = call.durationSeconds,
            status = call.status,
            createdAt = normalizedCreatedAt,
            serverTimestampMs = epochMs,
            outboxStatus = "sent",
            callSession = call
        )
    }

    fun buildTitle(context: Context, call: CallSession, currentUserId: String?): String {
        val state = classifyState(call, currentUserId)
        val video = isVideo(call)
        return when (state) {
            CallEventState.ACTIVE_OUTGOING -> context.getString(
                if (video) R.string.chat_call_outgoing_video else R.string.chat_call_outgoing_audio
            )
            CallEventState.ACTIVE_INCOMING -> context.getString(
                if (video) R.string.chat_call_incoming_video else R.string.chat_call_incoming_audio
            )
            CallEventState.ONGOING -> context.getString(
                if (video) R.string.chat_call_ongoing_video else R.string.chat_call_ongoing_audio
            )
            CallEventState.COMPLETED, CallEventState.ENDED -> context.getString(
                if (video) R.string.chat_call_video_ended else R.string.chat_call_audio_ended
            )
            CallEventState.MISSED -> context.getString(
                if (video) R.string.chat_call_missed_video else R.string.chat_call_missed_audio
            )
            CallEventState.DECLINED -> context.getString(
                if (video) R.string.chat_call_declined_video else R.string.chat_call_declined_audio
            )
            CallEventState.CANCELLED -> context.getString(
                if (video) R.string.chat_call_cancelled_video else R.string.chat_call_cancelled_audio
            )
            CallEventState.BUSY -> context.getString(
                if (video) R.string.chat_call_busy_video else R.string.chat_call_busy_audio
            )
            CallEventState.FAILED -> context.getString(
                if (video) R.string.chat_call_failed_video else R.string.chat_call_failed_audio
            )
        }
    }

    fun buildSubtitle(context: Context, call: CallSession, currentUserId: String?): String {
        val state = classifyState(call, currentUserId)
        val durationSec = call.durationSeconds
        return when (state) {
            CallEventState.ACTIVE_OUTGOING, CallEventState.ACTIVE_INCOMING -> {
                context.getString(R.string.chat_call_status_ringing)
            }
            CallEventState.ONGOING -> {
                if (call.status.equals("connecting", ignoreCase = true)) {
                    context.getString(R.string.chat_call_status_connecting)
                } else if (durationSec > 0) {
                    context.getString(
                        R.string.chat_call_status_ongoing_duration,
                        formatDuration(context, durationSec)
                    )
                } else {
                    context.getString(R.string.chat_call_status_ongoing)
                }
            }
            CallEventState.COMPLETED -> {
                if (durationSec > 0) {
                    formatDuration(context, durationSec)
                } else {
                    context.getString(R.string.chat_call_status_ended)
                }
            }
            CallEventState.MISSED -> context.getString(R.string.chat_call_status_missed)
            CallEventState.DECLINED -> context.getString(R.string.chat_call_status_declined)
            CallEventState.CANCELLED -> context.getString(R.string.chat_call_status_cancelled)
            CallEventState.BUSY -> context.getString(R.string.chat_call_status_busy)
            CallEventState.FAILED -> context.getString(R.string.chat_call_status_failed)
            CallEventState.ENDED -> {
                if (durationSec > 0) {
                    context.getString(
                        R.string.chat_call_status_completed_duration,
                        formatDuration(context, durationSec)
                    )
                } else {
                    context.getString(R.string.chat_call_status_not_connected)
                }
            }
        }
    }

    fun buildDetailsText(context: Context, call: CallSession, currentUserId: String?, timestampIso: String?): String {
        val typeLabel = context.getString(
            if (isVideo(call)) R.string.chat_call_type_video else R.string.chat_call_type_audio
        )
        val directionLabel = context.getString(
            if (isOutgoing(call, currentUserId)) R.string.chat_call_direction_outgoing
            else R.string.chat_call_direction_incoming
        )
        val statusLabel = buildSubtitle(context, call, currentUserId)
        val timeLabel = DateTimeUtils.formatMessageTime(context, timestampIso ?: call.startedAt ?: call.createdAt)
        val durationLabel = if (call.durationSeconds > 0) {
            formatDuration(context, call.durationSeconds)
        } else {
            context.getString(R.string.chat_call_status_not_connected)
        }
        val base = context.getString(
            R.string.chat_call_details_body,
            typeLabel,
            directionLabel,
            statusLabel,
            timeLabel,
            durationLabel
        )
        val reason = call.endReason?.trim()?.takeIf { it.isNotEmpty() }
        return if (reason != null) {
            base + context.getString(R.string.chat_call_details_reason_suffix, reason)
        } else {
            base
        }
    }

    fun buildCopySummary(context: Context, call: CallSession, currentUserId: String?, timestampIso: String?): String {
        val title = buildTitle(context, call, currentUserId)
        val timeLabel = DateTimeUtils.formatMessageTime(context, timestampIso ?: call.startedAt ?: call.createdAt)
        val sub = buildSubtitle(context, call, currentUserId)
        return "$title — $sub ($timeLabel)"
    }
}
