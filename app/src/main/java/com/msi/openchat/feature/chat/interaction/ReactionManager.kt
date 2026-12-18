package com.msi.openchat.feature.chat.interaction

import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.msi.openchat.core.common.MessageReactionKeys
import com.msi.openchat.core.emoji.EmojiRepository
import com.msi.openchat.data.local.dao.MessageDao
import com.msi.openchat.data.model.Message
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Single source of truth for OpenChat's message reaction engine.
 *
 * STRICT RULE: **ONE USER = ONE REACTION PER MESSAGE**.
 * - Selecting a different emoji completely replaces the user's previous reaction.
 * - Selecting the same emoji again removes the user's reaction.
 * - Duplicate reactions from the same user are never allowed.
 * - Different users react independently.
 * - Enforced atomically on Firebase Realtime Database via `runTransaction` on
 *   `/messages/{conversationId}/{messageId}/user_reactions/{uid}` (with mirror sync
 *   to legacy `/messages/{conversationId}/{messageId}/reactions/{emojiKey}/{uid}`).
 */
class ReactionManager(
    private val emojiRepositoryProvider: () -> EmojiRepository? = { null }
) {
    private val tag = "ReactionManager"

    data class ReactionUpdateResult(
        val updatedMap: Map<String, Map<String, Boolean>>,
        val activeEmoji: String?,
        val previousEmoji: String?,
        val action: ReactionAction,
        val syncedRemotely: Boolean
    )

    enum class ReactionAction {
        ADDED,
        REPLACED,
        REMOVED,
        NO_OP
    }

    data class ReactionChipUi(
        val emoji: String,
        val count: Int,
        val reactedByCurrentUser: Boolean
    )

    /**
     * Canonicalizes [rawEmoji] using Unicode 18.0 metadata when loaded.
     */
    fun normalizeEmoji(rawEmoji: String): String {
        val trimmed = rawEmoji.trim()
        if (trimmed.isEmpty()) return ""
        return emojiRepositoryProvider()?.canonicalize(trimmed) ?: trimmed
    }

    /**
     * Applies the reaction locally AND commits it atomically to Firebase RTDB via transaction.
     * On remote failure, rolls back local cache to the previous normalized state.
     */
    suspend fun toggleReaction(
        conversationId: String,
        messageId: String,
        userId: String,
        rawEmoji: String,
        currentReactions: Map<String, Map<String, Boolean>>,
        messageDao: MessageDao? = null,
        messagesRefOverride: DatabaseReference? = null
    ): ReactionUpdateResult = withContext(Dispatchers.IO) {
        val canonicalEmoji = normalizeEmoji(rawEmoji)
        val normalizedCurrent = normalizeSingleReactionPerUser(currentReactions)
        if (canonicalEmoji.isEmpty() || userId.isBlank()) {
            return@withContext ReactionUpdateResult(
                updatedMap = normalizedCurrent,
                activeEmoji = getUserActiveEmoji(normalizedCurrent, userId),
                previousEmoji = getUserActiveEmoji(normalizedCurrent, userId),
                action = ReactionAction.NO_OP,
                syncedRemotely = false
            )
        }

        val previousEmoji = getUserActiveEmoji(normalizedCurrent, userId)
        val localResult = applyOneReactionPerUser(normalizedCurrent, canonicalEmoji, userId)
        val optimisticMap = localResult.reactions

        // Optimistically persist in local cache
        messageDao?.updateMessageReactions(messageId, optimisticMap)

        // Track emoji as recently used when adding or replacing
        if (localResult.activeEmoji != null) {
            emojiRepositoryProvider()?.recordRecentEmoji(localResult.activeEmoji)
        }

        val messagesRef = messagesRefOverride ?: runCatching { FirebaseManager.messagesRef }.getOrNull()
            ?: return@withContext ReactionUpdateResult(
                updatedMap = optimisticMap,
                activeEmoji = localResult.activeEmoji,
                previousEmoji = previousEmoji,
                action = localResult.action,
                syncedRemotely = false
            )

        val messageRef = messagesRef.child(conversationId).child(messageId)
        val targetEncoded = MessageReactionKeys.encodeKey(canonicalEmoji)
        if (targetEncoded.isEmpty()) {
            return@withContext ReactionUpdateResult(
                updatedMap = optimisticMap,
                activeEmoji = localResult.activeEmoji,
                previousEmoji = previousEmoji,
                action = localResult.action,
                syncedRemotely = false
            )
        }

        // Gather all legacy keys this user currently appears under so they are removed on replace/remove
        val legacyKeysForUser = currentReactions.entries
            .filter { it.value[userId] == true }
            .map { MessageReactionKeys.encodeKey(it.key) }
            .filter { it.isNotEmpty() }
            .toMutableSet()

        val userReactionRef = messageRef.child(NODE_USER_REACTIONS).child(userId)
        val reactionsRef = messageRef.child(NODE_REACTIONS)

        // Check whether this user only had a legacy-format reaction (no user_reactions slot yet)
        val isLegacyOnlyToggleOff = if (previousEmoji == canonicalEmoji) {
            val serverUserSlot = readStringOnce(userReactionRef)
            serverUserSlot == null
        } else {
            false
        }

        val txResult = if (isLegacyOnlyToggleOff) {
            // Atomically clear legacy slot without creating a duplicate in user_reactions
            clearUserReactionTransaction(userReactionRef)
        } else {
            runUserReactionTransaction(userReactionRef, targetEncoded)
        }

        if (!txResult.committed) {
            Log.w(tag, "Reaction transaction aborted/failed for $messageId: ${txResult.errorMessage}")
            // Roll back local cache to match authoritative state before the failed write
            messageDao?.updateMessageReactions(messageId, normalizedCurrent)
            return@withContext ReactionUpdateResult(
                updatedMap = normalizedCurrent,
                activeEmoji = previousEmoji,
                previousEmoji = previousEmoji,
                action = ReactionAction.NO_OP,
                syncedRemotely = false
            )
        }

        val committedEncoded = txResult.committedEncodedEmoji
        val committedDecoded = committedEncoded?.let { MessageReactionKeys.decodeKey(it) }?.let { normalizeEmoji(it) }

        // Sync legacy /reactions mirror: clear every previous key owned by this user, set only the winning key
        txResult.previousEncodedEmoji?.let { if (it.isNotEmpty()) legacyKeysForUser.add(it) }
        for (oldKey in legacyKeysForUser) {
            if (oldKey != committedEncoded) {
                reactionsRef.child(oldKey).child(userId).removeValue()
            }
        }
        if (committedEncoded != null && committedEncoded.isNotEmpty()) {
            reactionsRef.child(committedEncoded).child(userId).setValue(true)
        }

        // Reconcile final local map with the server-committed emoji (handles cross-device races)
        val reconciledMap = setUserReactionExact(normalizedCurrent, userId, committedDecoded)
        if (reconciledMap != optimisticMap) {
            messageDao?.updateMessageReactions(messageId, reconciledMap)
        }

        val finalAction = when {
            previousEmoji == null && committedDecoded != null -> ReactionAction.ADDED
            previousEmoji != null && committedDecoded == null -> ReactionAction.REMOVED
            previousEmoji != null && committedDecoded != null && previousEmoji != committedDecoded -> ReactionAction.REPLACED
            else -> ReactionAction.NO_OP
        }

        ReactionUpdateResult(
            updatedMap = reconciledMap,
            activeEmoji = committedDecoded,
            previousEmoji = previousEmoji,
            action = finalAction,
            syncedRemotely = true
        )
    }

    /**
     * Removes a user's reaction completely (used when needed by moderation/cleanup).
     */
    suspend fun clearReaction(
        conversationId: String,
        messageId: String,
        userId: String,
        currentReactions: Map<String, Map<String, Boolean>>,
        messageDao: MessageDao? = null,
        messagesRefOverride: DatabaseReference? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext false
        val stripped = setUserReactionExact(currentReactions, userId, null)
        messageDao?.updateMessageReactions(messageId, stripped)

        val messagesRef = messagesRefOverride ?: runCatching { FirebaseManager.messagesRef }.getOrNull()
            ?: return@withContext false
        val messageRef = messagesRef.child(conversationId).child(messageId)
        val userReactionRef = messageRef.child(NODE_USER_REACTIONS).child(userId)
        val tx = clearUserReactionTransaction(userReactionRef)
        if (tx.committed) {
            val reactionsRef = messageRef.child(NODE_REACTIONS)
            val keysToClean = currentReactions.entries
                .filter { it.value[userId] == true }
                .map { MessageReactionKeys.encodeKey(it.key) }
                .toMutableSet()
            tx.previousEncodedEmoji?.let { if (it.isNotEmpty()) keysToClean.add(it) }
            keysToClean.forEach { key ->
                if (key.isNotEmpty()) reactionsRef.child(key).child(userId).removeValue()
            }
        }
        tx.committed
    }

    private data class TxOutcome(
        val committed: Boolean,
        val previousEncodedEmoji: String?,
        val committedEncodedEmoji: String?,
        val errorMessage: String? = null
    )

    private suspend fun readStringOnce(ref: DatabaseReference): String? =
        suspendCancellableCoroutine { cont ->
            ref.get().addOnCompleteListener { task ->
                if (!cont.isActive) return@addOnCompleteListener
                val value = if (task.isSuccessful) {
                    task.result?.getValue(String::class.java)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                cont.resume(value)
            }
        }

    private suspend fun runUserReactionTransaction(
        userReactionRef: DatabaseReference,
        targetEncodedEmoji: String
    ): TxOutcome = suspendCancellableCoroutine { cont ->
        var lastSeenPrevious: String? = null
        userReactionRef.runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                val currentEncoded = currentData.getValue(String::class.java)?.takeIf { it.isNotBlank() }
                lastSeenPrevious = currentEncoded
                val nextValue: String? = if (currentEncoded == targetEncodedEmoji) {
                    null // Same emoji selected -> remove completely
                } else {
                    targetEncodedEmoji // Different emoji (or none) -> replace atomically
                }
                currentData.value = nextValue
                return Transaction.success(currentData)
            }

            override fun onComplete(
                error: DatabaseError?,
                committed: Boolean,
                currentData: DataSnapshot?
            ) {
                if (!cont.isActive) return
                val finalValue = currentData?.getValue(String::class.java)?.takeIf { it.isNotBlank() }
                cont.resume(
                    TxOutcome(
                        committed = error == null && committed,
                        previousEncodedEmoji = lastSeenPrevious,
                        committedEncodedEmoji = finalValue,
                        errorMessage = error?.message
                    )
                )
            }
        }, false)
    }

    private suspend fun clearUserReactionTransaction(
        userReactionRef: DatabaseReference
    ): TxOutcome = suspendCancellableCoroutine { cont ->
        var lastSeenPrevious: String? = null
        userReactionRef.runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                lastSeenPrevious = currentData.getValue(String::class.java)?.takeIf { it.isNotBlank() }
                currentData.value = null
                return Transaction.success(currentData)
            }

            override fun onComplete(
                error: DatabaseError?,
                committed: Boolean,
                currentData: DataSnapshot?
            ) {
                if (!cont.isActive) return
                cont.resume(
                    TxOutcome(
                        committed = error == null && committed,
                        previousEncodedEmoji = lastSeenPrevious,
                        committedEncodedEmoji = null,
                        errorMessage = error?.message
                    )
                )
            }
        }, false)
    }

    companion object {
        const val NODE_USER_REACTIONS = "user_reactions"
        const val NODE_REACTIONS = "reactions"

        data class LocalToggleOutcome(
            val reactions: Map<String, Map<String, Boolean>>,
            val activeEmoji: String?,
            val previousEmoji: String?,
            val added: Boolean,
            val action: ReactionAction
        )

        /**
         * Pure, deterministic strict ONE-USER = ONE-REACTION transition.
         *
         * - Removes ALL previous reactions by [userId] across every emoji bucket.
         * - If [userId] already reacted with [emoji], leaves them with NO reaction (toggle off).
         * - Otherwise sets ONLY [emoji] for [userId].
         * - Empty emoji buckets are always pruned.
         * - Other users' reactions are never touched.
         */
        fun applyOneReactionPerUser(
            current: Map<String, Map<String, Boolean>>,
            emoji: String,
            userId: String
        ): LocalToggleOutcome {
            val trimmed = emoji.trim()
            val normalized = normalizeSingleReactionPerUser(current)
            if (trimmed.isEmpty() || userId.isBlank()) {
                val active = getUserActiveEmoji(normalized, userId)
                return LocalToggleOutcome(
                    reactions = normalized,
                    activeEmoji = active,
                    previousEmoji = active,
                    added = false,
                    action = ReactionAction.NO_OP
                )
            }

            val previousEmoji = getUserActiveEmoji(normalized, userId)
            val togglingOff = previousEmoji == trimmed
            val nextEmoji: String? = if (togglingOff) null else trimmed

            val updated = setUserReactionExact(normalized, userId, nextEmoji)
            val action = when {
                togglingOff -> ReactionAction.REMOVED
                previousEmoji == null -> ReactionAction.ADDED
                else -> ReactionAction.REPLACED
            }

            return LocalToggleOutcome(
                reactions = updated,
                activeEmoji = nextEmoji,
                previousEmoji = previousEmoji,
                added = nextEmoji != null,
                action = action
            )
        }

        /**
         * Sets [userId]'s reaction to EXACTLY [emoji] (or removes it when [emoji] is null),
         * guaranteeing no duplicate entries for [userId] anywhere in the map.
         */
        fun setUserReactionExact(
            current: Map<String, Map<String, Boolean>>,
            userId: String,
            emoji: String?
        ): Map<String, Map<String, Boolean>> {
            val mutable = linkedMapOf<String, LinkedHashMap<String, Boolean>>()
            current.forEach { (key, users) ->
                val cleanKey = key.trim()
                if (cleanKey.isEmpty()) return@forEach
                users.forEach { (uid, active) ->
                    if (active && uid.isNotBlank() && uid != userId) {
                        mutable.getOrPut(cleanKey) { linkedMapOf() }[uid] = true
                    }
                }
            }
            val targetEmoji = emoji?.trim()?.takeIf { it.isNotEmpty() }
            if (targetEmoji != null && userId.isNotBlank()) {
                mutable.getOrPut(targetEmoji) { linkedMapOf() }[userId] = true
            }
            return mutable.mapValues { it.value.toMap() }
        }

        /**
         * Deduplicates any legacy multi-reaction data so every user has at most ONE active reaction.
         */
        fun normalizeSingleReactionPerUser(
            raw: Map<String, Map<String, Boolean>>
        ): Map<String, Map<String, Boolean>> {
            if (raw.isEmpty()) return emptyMap()
            val userToEmoji = linkedMapOf<String, String>()
            raw.forEach { (emoji, users) ->
                val cleanEmoji = emoji.trim()
                if (cleanEmoji.isEmpty()) return@forEach
                users.forEach { (uid, active) ->
                    if (active && uid.isNotBlank()) {
                        // Last entry wins deterministically if legacy DB ever had duplicates
                        userToEmoji[uid] = cleanEmoji
                    }
                }
            }
            if (userToEmoji.isEmpty()) return emptyMap()
            val normalized = linkedMapOf<String, LinkedHashMap<String, Boolean>>()
            userToEmoji.forEach { (uid, emoji) ->
                normalized.getOrPut(emoji) { linkedMapOf() }[uid] = true
            }
            return normalized.mapValues { it.value.toMap() }
        }

        /**
         * Returns the single active reaction emoji for [userId], or `null` if none.
         */
        fun getUserActiveEmoji(
            reactions: Map<String, Map<String, Boolean>>,
            userId: String?
        ): String? {
            if (userId.isNullOrBlank()) return null
            return reactions.entries.firstOrNull { it.value[userId] == true }?.key
        }

        /**
         * Builds sorted UI chip models with accurate counts and current-user highlighting.
         */
        fun buildReactionChips(
            reactions: Map<String, Map<String, Boolean>>,
            currentUserId: String?
        ): List<ReactionChipUi> {
            val normalized = normalizeSingleReactionPerUser(reactions)
            if (normalized.isEmpty()) return emptyList()
            return normalized.entries
                .mapNotNull { (emoji, users) ->
                    val count = users.count { it.value }
                    if (count > 0 && emoji.isNotBlank()) {
                        ReactionChipUi(
                            emoji = emoji,
                            count = count,
                            reactedByCurrentUser = !currentUserId.isNullOrBlank() && users[currentUserId] == true
                        )
                    } else null
                }
                .sortedWith(
                    compareByDescending<ReactionChipUi> { it.count }
                        .thenByDescending { it.reactedByCurrentUser }
                )
        }

        /**
         * Parses a Firebase RTDB message snapshot into the canonical `emoji -> (uid -> true)` map.
         * Prefers authoritative `user_reactions/{uid} = encodedEmojiKey`, falling back to
         * deduplicated legacy `reactions/{encodedEmojiKey}/{uid} = true`.
         */
        fun parseReactionsSnapshot(
            messageSnapshot: DataSnapshot,
            canonicalize: (String) -> String = { it }
        ): Map<String, Map<String, Boolean>> {
            val userToEmoji = linkedMapOf<String, String>()

            // 1. Legacy fallback first (so authoritative user_reactions always overrides)
            val legacySnap = messageSnapshot.child(NODE_REACTIONS)
            if (legacySnap.exists()) {
                for (emojiSnap in legacySnap.children) {
                    val rawKey = emojiSnap.key ?: continue
                    val emoji = canonicalize(MessageReactionKeys.decodeKey(rawKey).trim())
                    if (emoji.isBlank()) continue
                    for (userSnap in emojiSnap.children) {
                        val uid = userSnap.key ?: continue
                        val value = userSnap.value
                        val active = when (value) {
                            is Boolean -> value
                            is Number -> value.toLong() > 0L
                            else -> false
                        }
                        if (active && uid.isNotBlank()) {
                            userToEmoji[uid] = emoji
                        }
                    }
                }
            }

            // 2. Authoritative one-user-one-reaction map
            val userReactionsSnap = messageSnapshot.child(NODE_USER_REACTIONS)
            if (userReactionsSnap.exists()) {
                for (userSnap in userReactionsSnap.children) {
                    val uid = userSnap.key ?: continue
                    if (uid.isBlank()) continue
                    val rawEncoded = userSnap.getValue(String::class.java)?.trim()
                    if (rawEncoded.isNullOrEmpty()) {
                        userToEmoji.remove(uid)
                    } else {
                        val decoded = canonicalize(MessageReactionKeys.decodeKey(rawEncoded).trim())
                        if (decoded.isNotEmpty()) {
                            userToEmoji[uid] = decoded
                        }
                    }
                }
            }

            if (userToEmoji.isEmpty()) return emptyMap()
            val result = linkedMapOf<String, LinkedHashMap<String, Boolean>>()
            userToEmoji.forEach { (uid, emoji) ->
                result.getOrPut(emoji) { linkedMapOf() }[uid] = true
            }
            return result.mapValues { it.value.toMap() }
        }

        /** Convenience helper to retrieve the active reaction emoji on a [Message]. */
        fun activeEmojiForUser(message: Message, userId: String?): String? =
            getUserActiveEmoji(normalizeSingleReactionPerUser(message.reactions), userId)
    }
}
