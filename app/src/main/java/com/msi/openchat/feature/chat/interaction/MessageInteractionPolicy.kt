package com.msi.openchat.feature.chat.interaction

import com.msi.openchat.data.model.Message

/**
 * Available actions in the unified OpenChat Message Interaction & Action System.
 */
enum class MessageAction {
    REPLY,
    FORWARD,
    COPY,
    SMART_COPY,
    TRANSLATE,
    PIN,
    UNPIN,
    STAR,
    UNSTAR,
    EDIT,
    SELECT,
    SPEAK,
    REACTIONS_INFO,
    DELETE_FOR_ME,
    DELETE_FOR_EVERYONE,
    DELETE,
    MORE,
    CALL_BACK,
    VIDEO_CALL,
    CALL_DETAILS
}

/**
 * Enforces Incoming vs. Outgoing permission rules for all message actions.
 *
 * Incoming & Outgoing:
 *  - Reaction, Reply, Forward, Copy, Pin, Star, Translate, Select, Speak (TTS), Delete for Me.
 * Outgoing only (or explicitly allowed permission):
 *  - Edit (text only, not deleted), Delete for Everyone.
 */
object MessageInteractionPolicy {

    fun isOutgoing(message: Message, currentUserId: String?): Boolean {
        if (currentUserId.isNullOrBlank()) return false
        return message.senderId == currentUserId
    }

    private fun isCallEvent(message: Message): Boolean =
        message.type == com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT

    fun canReact(message: Message): Boolean =
        !message.isDeletedForEveryone && message.type != "system" && !isCallEvent(message)

    fun canReply(message: Message): Boolean =
        !message.isDeletedForEveryone && message.type != "system" && !isCallEvent(message)

    fun canForward(message: Message): Boolean =
        !message.isDeletedForEveryone && message.type != "system" && !isCallEvent(message)

    fun canCopy(message: Message): Boolean {
        if (message.isDeletedForEveryone || message.type == "system") return false
        if (isCallEvent(message)) return true
        return !message.content.isNullOrBlank() || !message.mediaUrl.isNullOrBlank()
    }

    fun canSmartCopy(message: Message): Boolean {
        if (!canCopy(message) || isCallEvent(message)) return false
        val hasText = !message.content.isNullOrBlank() && message.type == "text"
        val hasLink = hasText && MessageLinkPreviewEngine.extractUrls(message.content.orEmpty()).isNotEmpty()
        val hasMedia = !message.mediaUrl.isNullOrBlank() && message.type != "text"
        val options = (if (hasText) 1 else 0) + (if (hasLink) 1 else 0) + (if (hasMedia) 1 else 0)
        return options > 1
    }

    fun canEdit(message: Message, currentUserId: String?): Boolean {
        if (message.isDeletedForEveryone || isCallEvent(message)) return false
        if (message.type != "text") return false
        if (message.content.isNullOrBlank()) return false
        return isOutgoing(message, currentUserId)
    }

    fun canDeleteForEveryone(
        message: Message,
        currentUserId: String?,
        hasModeratorDeletePermission: Boolean = false
    ): Boolean {
        if (message.isDeletedForEveryone || message.type == "system" || isCallEvent(message)) return false
        return isOutgoing(message, currentUserId) || hasModeratorDeletePermission
    }

    fun canPin(message: Message): Boolean =
        !message.isDeletedForEveryone && message.type != "system" && !isCallEvent(message)

    fun canStar(message: Message): Boolean =
        !message.isDeletedForEveryone && message.type != "system" && !isCallEvent(message)

    fun canTranslate(message: Message): Boolean =
        !message.isDeletedForEveryone && !isCallEvent(message) && message.type == "text" && !message.content.isNullOrBlank()

    fun canSpeak(message: Message): Boolean =
        !message.isDeletedForEveryone && !isCallEvent(message) && message.type == "text" && !message.content.isNullOrBlank()

    /**
     * Compact primary menu shown on Long Press (inspired by clean M3/WhatsApp/Telegram sheets).
     * Users tap "More..." to see the complete action menu.
     */
    fun primaryActions(
        message: Message,
        currentUserId: String?,
        isStarred: Boolean,
        hasModeratorDeletePermission: Boolean = false
    ): List<MessageAction> {
        if (message.isDeletedForEveryone) {
            return listOf(MessageAction.SELECT, MessageAction.DELETE_FOR_ME)
        }
        if (isCallEvent(message)) {
            return listOf(
                MessageAction.CALL_BACK,
                MessageAction.VIDEO_CALL,
                MessageAction.CALL_DETAILS,
                MessageAction.COPY,
                MessageAction.DELETE_FOR_ME
            )
        }
        val list = mutableListOf<MessageAction>()
        if (canReply(message)) list.add(MessageAction.REPLY)
        if (canCopy(message)) list.add(if (canSmartCopy(message)) MessageAction.SMART_COPY else MessageAction.COPY)
        if (canForward(message)) list.add(MessageAction.FORWARD)
        if (canPin(message)) list.add(if (message.isPinned) MessageAction.UNPIN else MessageAction.PIN)
        if (canEdit(message, currentUserId)) list.add(MessageAction.EDIT)
        if (canTranslate(message)) list.add(MessageAction.TRANSLATE)
        list.add(MessageAction.DELETE)
        list.add(MessageAction.MORE)
        return list
    }

    /**
     * Complete action list shown when tapping the 3-dot ("More...") action menu.
     */
    fun completeActions(
        message: Message,
        currentUserId: String?,
        isStarred: Boolean,
        hasModeratorDeletePermission: Boolean = false
    ): List<MessageAction> {
        if (message.isDeletedForEveryone) {
            return listOf(MessageAction.SELECT, MessageAction.DELETE_FOR_ME)
        }
        if (isCallEvent(message)) {
            return listOf(
                MessageAction.CALL_BACK,
                MessageAction.VIDEO_CALL,
                MessageAction.CALL_DETAILS,
                MessageAction.COPY,
                MessageAction.DELETE_FOR_ME
            )
        }
        val list = mutableListOf<MessageAction>()
        if (canReply(message)) list.add(MessageAction.REPLY)
        if (canForward(message)) list.add(MessageAction.FORWARD)
        if (canCopy(message)) list.add(if (canSmartCopy(message)) MessageAction.SMART_COPY else MessageAction.COPY)
        if (canEdit(message, currentUserId)) list.add(MessageAction.EDIT)
        if (canPin(message)) list.add(if (message.isPinned) MessageAction.UNPIN else MessageAction.PIN)
        if (canStar(message)) list.add(if (isStarred) MessageAction.UNSTAR else MessageAction.STAR)
        if (canTranslate(message)) list.add(MessageAction.TRANSLATE)
        if (canSpeak(message)) list.add(MessageAction.SPEAK)
        list.add(MessageAction.SELECT)
        if (message.totalReactions() > 0) list.add(MessageAction.REACTIONS_INFO)
        if (canDeleteForEveryone(message, currentUserId, hasModeratorDeletePermission)) {
            list.add(MessageAction.DELETE)
        } else {
            list.add(MessageAction.DELETE_FOR_ME)
        }
        return list
    }
}
