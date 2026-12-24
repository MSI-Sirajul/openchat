package com.msi.openchat.feature.home

import android.content.Context
import android.content.SharedPreferences
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.common.sortConversationsDescending
import com.msi.openchat.data.model.Conversation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Filter chips shown at the top of the Home Chats tab.
 */
enum class ChatListFilter {
    ALL,
    UNREAD,
    PINNED,
    MUTED
}

/**
 * Local per-user persistence for Home chat list organization:
 * - Pinned conversation IDs with pin timestamps (newest pin displayed first)
 * - Manually marked-unread conversation IDs (clears automatically when opened/read)
 *
 * Strictly device-local (mirrors [com.msi.openchat.feature.chat.interaction.MessageLocalStateStore])
 * and never mutates remote Firebase documents.
 */
class ConversationLocalStateStore(
    context: Context,
    userId: String
) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        "openchat_conv_local_state_${sanitize(userId)}",
        Context.MODE_PRIVATE
    )

    private val _stateVersion = MutableStateFlow(0)
    val stateVersion: StateFlow<Int> = _stateVersion.asStateFlow()

    private fun sanitize(raw: String): String =
        raw.ifBlank { "default" }.replace("[^a-zA-Z0-9._-]".toRegex(), "_")

    private fun bumpVersion() {
        _stateVersion.value = _stateVersion.value + 1
    }

    // ---- Pinned Conversations ----

    fun getPinnedMap(): Map<String, Long> {
        val raw = prefs.getString(KEY_PINNED_MAP_JSON, null) ?: return emptyMap()
        return try {
            val json = JSONObject(raw)
            val result = LinkedHashMap<String, Long>(json.length())
            val keys = json.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                if (id.isNotBlank()) {
                    result[id] = json.optLong(id, 0L)
                }
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun getPinnedIds(): Set<String> = getPinnedMap().keys

    fun isPinned(conversationId: String): Boolean {
        if (conversationId.isBlank()) return false
        return getPinnedMap().containsKey(conversationId)
    }

    fun setPinned(conversationId: String, pinned: Boolean, timestampMs: Long = System.currentTimeMillis()) {
        if (conversationId.isBlank()) return
        val map = getPinnedMap().toMutableMap()
        if (pinned) {
            map[conversationId] = timestampMs
        } else {
            map.remove(conversationId)
        }
        savePinnedMap(map)
        bumpVersion()
    }

    fun setPinnedBatch(conversationIds: Collection<String>, pinned: Boolean, timestampMs: Long = System.currentTimeMillis()) {
        if (conversationIds.isEmpty()) return
        val map = getPinnedMap().toMutableMap()
        var offset = 0L
        for (id in conversationIds) {
            if (id.isBlank()) continue
            if (pinned) {
                map[id] = timestampMs + offset++
            } else {
                map.remove(id)
            }
        }
        savePinnedMap(map)
        bumpVersion()
    }

    fun togglePinned(conversationId: String, timestampMs: Long = System.currentTimeMillis()): Boolean {
        val next = !isPinned(conversationId)
        setPinned(conversationId, next, timestampMs)
        return next
    }

    private fun savePinnedMap(map: Map<String, Long>) {
        val json = JSONObject()
        for ((id, ts) in map) {
            json.put(id, ts)
        }
        prefs.edit().putString(KEY_PINNED_MAP_JSON, json.toString()).apply()
    }

    // ---- Manually Marked Unread ----

    fun getMarkedUnreadIds(): Set<String> {
        return prefs.getStringSet(KEY_MARKED_UNREAD_IDS, emptySet())?.toSet() ?: emptySet()
    }

    fun isMarkedUnread(conversationId: String): Boolean {
        if (conversationId.isBlank()) return false
        return getMarkedUnreadIds().contains(conversationId)
    }

    fun setMarkedUnread(conversationId: String, unread: Boolean) {
        if (conversationId.isBlank()) return
        val current = getMarkedUnreadIds().toMutableSet()
        val changed = if (unread) current.add(conversationId) else current.remove(conversationId)
        if (changed) {
            prefs.edit().putStringSet(KEY_MARKED_UNREAD_IDS, current).apply()
            bumpVersion()
        }
    }

    fun setMarkedUnreadBatch(conversationIds: Collection<String>, unread: Boolean) {
        if (conversationIds.isEmpty()) return
        val current = getMarkedUnreadIds().toMutableSet()
        val validIds = conversationIds.filter { it.isNotBlank() }.toSet()
        val changed = if (unread) current.addAll(validIds) else current.removeAll(validIds)
        if (changed) {
            prefs.edit().putStringSet(KEY_MARKED_UNREAD_IDS, current).apply()
            bumpVersion()
        }
    }

    companion object {
        private const val KEY_PINNED_MAP_JSON = "pinned_conversations_json"
        private const val KEY_MARKED_UNREAD_IDS = "marked_unread_conversation_ids"

        @Volatile
        private var cachedUserId: String? = null

        @Volatile
        private var cachedStore: ConversationLocalStateStore? = null

        fun forUser(context: Context, userId: String?): ConversationLocalStateStore {
            val resolvedUid = userId?.takeIf { it.isNotBlank() } ?: "default"
            val existing = cachedStore
            if (existing != null && cachedUserId == resolvedUid) {
                return existing
            }
            return synchronized(this) {
                val again = cachedStore
                if (again != null && cachedUserId == resolvedUid) {
                    again
                } else {
                    ConversationLocalStateStore(context.applicationContext, resolvedUid).also {
                        cachedUserId = resolvedUid
                        cachedStore = it
                    }
                }
            }
        }

        internal fun resetCacheForTests() {
            synchronized(this) {
                cachedStore = null
                cachedUserId = null
            }
        }

        /**
         * Applies search query, active [ChatListFilter], and pinned-first ordering
         * (newest-pinned first, then remaining chats by descending last-message time).
         */
        fun filterAndSortConversations(
            conversations: List<Conversation>,
            pinnedMap: Map<String, Long>,
            markedUnreadIds: Set<String>,
            mutedIds: Set<String>,
            filter: ChatListFilter,
            searchQuery: String,
            isPreviewRedacted: (String) -> Boolean = { false }
        ): List<Conversation> {
            val query = searchQuery.trim().lowercase()
            val byFilter = when (filter) {
                ChatListFilter.ALL -> conversations
                ChatListFilter.UNREAD -> conversations.filter { conv ->
                    conv.unreadCount > 0 || markedUnreadIds.contains(conv.id)
                }
                ChatListFilter.PINNED -> conversations.filter { conv ->
                    pinnedMap.containsKey(conv.id)
                }
                ChatListFilter.MUTED -> conversations.filter { conv ->
                    mutedIds.contains(conv.id)
                }
            }
            val byQuery = if (query.isBlank()) {
                byFilter
            } else {
                byFilter.filter { conv ->
                    val resolved = conv.otherUser?.getResolvedName().orEmpty().lowercase()
                    val displayName = conv.otherUser?.displayName.orEmpty().lowercase()
                    val name = conv.otherUser?.name.orEmpty().lowercase()
                    val user = conv.otherUser?.username.orEmpty().lowercase()
                    val text = if (isPreviewRedacted(conv.id)) "" else conv.lastMessageText.orEmpty().lowercase()
                    resolved.contains(query) ||
                        displayName.contains(query) ||
                        name.contains(query) ||
                        user.contains(query) ||
                        text.contains(query)
                }
            }

            if (pinnedMap.isEmpty()) {
                return DateTimeUtils.sortConversationsDescending(byQuery)
            }
            val pinned = byQuery
                .filter { pinnedMap.containsKey(it.id) }
                .sortedWith(
                    compareByDescending<Conversation> { pinnedMap[it.id] ?: 0L }
                        .thenByDescending { conv ->
                            DateTimeUtils.parseTimestampOrNull(conv.lastMessageAt)?.time ?: 0L
                        }
                )
            val unpinned = DateTimeUtils.sortConversationsDescending(
                byQuery.filterNot { pinnedMap.containsKey(it.id) }
            )
            return pinned + unpinned
        }
    }
}
