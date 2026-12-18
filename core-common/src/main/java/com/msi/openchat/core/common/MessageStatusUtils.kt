package com.msi.openchat.core.common

/**
 * Deterministic message status ordering and active-chat tracking.
 *
 * Monotonic progression:
 * failed (0) < sending (1) < sent (2) < delivered (3) < read (4)
 */
object MessageStatusUtils {
    const val STATUS_FAILED = "failed"
    const val STATUS_SENDING = "sending"
    const val STATUS_SENT = "sent"
    const val STATUS_DELIVERED = "delivered"
    const val STATUS_READ = "read"

    fun rank(status: String?): Int = when (status?.lowercase()) {
        STATUS_READ -> 4
        STATUS_DELIVERED -> 3
        STATUS_SENT -> 2
        STATUS_SENDING -> 1
        STATUS_FAILED -> 0
        else -> 0
    }

    fun mergeMonotonic(current: String?, incoming: String?): String {
        val c = current?.trim()?.takeIf { it.isNotEmpty() }
        val i = incoming?.trim()?.takeIf { it.isNotEmpty() }
        if (c == null && i == null) return STATUS_SENT
        if (c == null) return i!!
        if (i == null) return c
        return if (rank(i) >= rank(c)) i else c
    }

    fun isPendingDelivery(status: String?): Boolean {
        val r = rank(status)
        return r in 1..2 || status.isNullOrBlank()
    }
}

/**
 * Tracks the conversation currently visible to the user in foreground ChatFragment,
 * avoiding duplicate notifications for the active chat and gating read vs delivered receipts.
 */
object ActiveChatTracker {
    @Volatile
    var activeConversationId: String? = null
        private set

    fun setActiveConversation(conversationId: String?) {
        activeConversationId = conversationId?.takeIf { it.isNotBlank() }
    }

    fun clearActiveConversation(conversationId: String?) {
        if (conversationId == null || activeConversationId == conversationId) {
            activeConversationId = null
        }
    }

    fun isActivelyViewing(conversationId: String?): Boolean {
        return !conversationId.isNullOrBlank() && activeConversationId == conversationId
    }
}
