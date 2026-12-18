package com.msi.openchat.core.common

import com.msi.openchat.data.model.Conversation

/**
 * Sorts conversations newest-first deterministically by parsed timestamp, with id tie-breaker.
 */
fun DateTimeUtils.sortConversationsDescending(conversations: List<Conversation>): List<Conversation> {
    return conversations.sortedWith(
        compareByDescending<Conversation> {
            conversationSortKeyMs(it.lastMessageAt, it.createdAt)
        }.thenBy { it.id }
    )
}
