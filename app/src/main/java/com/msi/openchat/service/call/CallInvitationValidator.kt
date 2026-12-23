package com.msi.openchat.service.call

import com.msi.openchat.core.common.DateTimeUtils

/**
 * Pure-Kotlin validator for incoming audio/video call invitations.
 *
 * Eliminates "ghost calls" where a caller rang an offline peer, cancelled/hung up,
 * and a stale `/users/{uid}/incoming*Call` node or queued FCM push later tries to
 * ring when the peer comes back online.
 */
object CallInvitationValidator {
    const val INVITATION_TTL_MS = 45_000L

    val TERMINAL_STATUSES: Set<String> = setOf(
        "ended",
        "declined",
        "missed",
        "busy",
        "failed",
        "cancelled",
        "canceled"
    )

    val ACTIVE_INVITATION_STATUSES: Set<String> = setOf(
        "calling",
        "ringing"
    )

    enum class InvitationVerdict {
        VALID_RING,
        STALE_EXPIRED,
        TERMINAL_CANCELLED,
        INVALID
    }

    fun isTerminalStatus(status: String?): Boolean {
        val normalized = status?.trim()?.lowercase().orEmpty()
        return normalized in TERMINAL_STATUSES
    }

    fun isActiveInvitationStatus(status: String?): Boolean {
        val normalized = status?.trim()?.lowercase().orEmpty()
        return normalized in ACTIVE_INVITATION_STATUSES
    }

    /**
     * Returns true when a rejected/stale invitation should surface a "Missed a Call"
     * notification to the callee instead of being silently discarded.
     */
    fun shouldNotifyMissedCall(
        status: String?,
        connectedAtRaw: String? = null,
        wasStaleExpired: Boolean = false
    ): Boolean {
        val normalized = status?.trim()?.lowercase().orEmpty()
        val wasNeverConnected = connectedAtRaw.isNullOrBlank() || connectedAtRaw == "0"
        if (!wasNeverConnected) return false
        return when {
            normalized == "missed" || normalized == "cancelled" || normalized == "canceled" -> true
            normalized == "ended" && wasNeverConnected -> true
            wasStaleExpired && normalized in ACTIVE_INVITATION_STATUSES -> true
            else -> false
        }
    }

    fun parseTimestampMs(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return null
        text.toLongOrNull()?.let { numeric ->
            return when {
                numeric <= 0L -> null
                numeric < 10_000_000_000L -> numeric * 1000L // epoch seconds -> ms
                else -> numeric
            }
        }
        return DateTimeUtils.parseTimestampOrNull(text)?.time
    }

    fun isInvitationFresh(
        createdAtRaw: String?,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = INVITATION_TTL_MS
    ): Boolean {
        val createdAtMs = parseTimestampMs(createdAtRaw) ?: return true
        val ageMs = nowMs - createdAtMs
        // Allow up to 2 minutes of clock skew if device clock is slightly behind server clock.
        if (ageMs < -120_000L) return false
        return ageMs <= ttlMs
    }

    fun evaluate(
        callId: String?,
        status: String?,
        createdAtRaw: String?,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = INVITATION_TTL_MS,
        connectedAtRaw: String? = null
    ): InvitationVerdict {
        if (callId.isNullOrBlank()) return InvitationVerdict.INVALID
        val normalizedStatus = status?.trim()?.lowercase().orEmpty()
        if (normalizedStatus.isBlank()) return InvitationVerdict.INVALID
        if (normalizedStatus in TERMINAL_STATUSES) return InvitationVerdict.TERMINAL_CANCELLED
        if (normalizedStatus == "accepted" || normalizedStatus == "connecting" || normalizedStatus == "connected") {
            return InvitationVerdict.TERMINAL_CANCELLED
        }
        if (normalizedStatus !in ACTIVE_INVITATION_STATUSES) return InvitationVerdict.INVALID
        if (!connectedAtRaw.isNullOrBlank() && connectedAtRaw != "0") {
            return InvitationVerdict.TERMINAL_CANCELLED
        }
        if (!isInvitationFresh(createdAtRaw, nowMs = nowMs, ttlMs = ttlMs)) {
            return InvitationVerdict.STALE_EXPIRED
        }
        return InvitationVerdict.VALID_RING
    }
}
