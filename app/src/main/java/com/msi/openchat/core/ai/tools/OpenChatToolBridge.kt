package com.msi.openchat.core.ai.tools

import android.content.Context
import android.graphics.Color
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.notification.NotificationRepository
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Synchronous Java-friendly bridge connecting OpenChat AI Engine tools and Theme Assistant
 * to OpenChat's Kotlin suspend repositories, WebRTC call launchers, NotificationRepository,
 * and Dynamic Theme Engine without modifying existing repository contracts.
 */
object OpenChatToolBridge {

    interface TestHook {
        fun searchFriends(query: String): JSONArray? = null
        fun searchUsersByUsername(query: String): JSONArray? = null
        fun getFriendProfile(friendId: String): JSONObject? = null
        fun getChatHistory(targetUserIdOrConversationId: String, limit: Int): JSONObject? = null
        fun sendMessage(recipientId: String, content: String): JSONObject? = null
        fun sendFriendRequest(targetUserId: String): JSONObject? = null
        fun getCurrentUserProfile(): JSONObject? = null
        fun updateProfile(displayName: String?, username: String?, bio: String?, statusMessage: String?): JSONObject? = null
        fun startAudioCall(context: Context, peerId: String, peerName: String): Boolean? = null
        fun startVideoCall(context: Context, peerId: String, peerName: String): Boolean? = null
    }

    @Volatile
    @JvmStatic
    var testHook: TestHook? = null

    private const val REPO_TIMEOUT_MS = 10_000L

    @JvmStatic
    fun getCurrentUserId(fallback: String = "guest"): String {
        return try {
            ServiceLocator.sessionManager.getUserId()?.takeIf { it.isNotBlank() } ?: fallback
        } catch (_: Throwable) {
            fallback
        }
    }

    @JvmStatic
    fun searchFriends(query: String): JSONArray {
        testHook?.searchFriends(query)?.let { return it }
        val results = JSONArray()
        val lower = query.trim().lowercase()
        try {
            val res = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) { ServiceLocator.friendsRepository.getFriends() }
            }
            if (res is Resource.Success) {
                for (friendship in res.data) {
                    val p = friendship.friendProfile ?: continue
                    val name = p.getResolvedName()
                    val uname = p.username.orEmpty()
                    if (lower.isEmpty() || name.lowercase().contains(lower) || uname.lowercase().contains(lower)) {
                        results.put(
                            JSONObject()
                                .put("user_id", p.id)
                                .put("display_name", name)
                                .put("username", uname)
                                .put("online_status", p.onlineStatus)
                                .put("bio", p.bio.orEmpty())
                        )
                    }
                }
            }
        } catch (_: Throwable) {}
        return results
    }

    @JvmStatic
    fun searchUsersByUsername(query: String): JSONArray {
        testHook?.searchUsersByUsername(query)?.let { return it }
        val results = JSONArray()
        try {
            val res = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) { ServiceLocator.userRepository.searchUsers(query.trim()) }
            }
            if (res is Resource.Success) {
                for (p in res.data) {
                    results.put(
                        JSONObject()
                            .put("user_id", p.id)
                            .put("display_name", p.getResolvedName())
                            .put("username", p.username.orEmpty())
                            .put("online_status", p.onlineStatus)
                    )
                }
            }
        } catch (_: Throwable) {}
        return results
    }

    @JvmStatic
    fun getFriendProfile(friendId: String): JSONObject? {
        testHook?.getFriendProfile(friendId)?.let { return it }
        return try {
            val res = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) {
                    ServiceLocator.userRepository.getUserProfile(friendId.trim(), false)
                }
            }
            if (res is Resource.Success) {
                val p = res.data
                JSONObject()
                    .put("user_id", p.id)
                    .put("display_name", p.getResolvedName())
                    .put("username", p.username.orEmpty())
                    .put("bio", p.bio.orEmpty())
                    .put("status_message", p.statusMessage.orEmpty())
                    .put("online_status", p.onlineStatus)
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun getChatHistory(conversationOrPeerId: String, limit: Int): JSONObject {
        testHook?.getChatHistory(conversationOrPeerId, limit)?.let { return it }
        val out = JSONObject()
        val messagesArr = JSONArray()
        try {
            val cleanTarget = conversationOrPeerId.trim()
            val bounded = limit.coerceIn(1, 50)
            var convId = cleanTarget
            var peerName = cleanTarget
            val convsRes = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) { ServiceLocator.chatRepository.getConversations() }
            }
            if (convsRes is Resource.Success) {
                val matched = convsRes.data.firstOrNull { c ->
                    c.id == cleanTarget || c.participant1Id == cleanTarget || c.participant2Id == cleanTarget ||
                        (c.otherUser?.getResolvedName()?.equals(cleanTarget, ignoreCase = true) == true) ||
                        (c.otherUser?.username?.equals(cleanTarget, ignoreCase = true) == true)
                }
                if (matched != null) {
                    convId = matched.id
                    peerName = matched.otherUser?.getResolvedName() ?: cleanTarget
                }
            }
            val msgRes = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) { ServiceLocator.chatRepository.getMessages(convId, bounded) }
            }
            if (msgRes is Resource.Success) {
                val tail = msgRes.data.takeLast(bounded)
                for (m in tail) {
                    messagesArr.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("sender_id", m.senderId)
                            .put("sender_name", m.senderName.orEmpty())
                            .put("type", m.type)
                            .put("content", m.content.orEmpty())
                            .put("created_at", m.createdAt.orEmpty())
                    )
                }
            }
            out.put("conversation_id", convId)
            out.put("peer_name", peerName)
            out.put("messages", messagesArr)
        } catch (e: Throwable) {
            out.put("error", e.message ?: "Unable to fetch conversation history")
            out.put("messages", messagesArr)
        }
        return out
    }

    @JvmStatic
    fun sendTextMessage(recipientId: String, content: String): JSONObject {
        testHook?.sendMessage(recipientId, content)?.let { return it }
        return try {
            val cleanRecipient = recipientId.trim()
            val convRes = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) {
                    ServiceLocator.chatRepository.getOrCreateConversation(cleanRecipient)
                }
            }
            if (convRes !is Resource.Success) {
                val err = (convRes as? Resource.Error)?.message ?: "Conversation lookup failed."
                return JSONObject().put("success", false).put("error", err)
            }
            val sendRes = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) {
                    ServiceLocator.chatRepository.sendTextMessage(
                        conversationId = convRes.data.id,
                        content = content,
                        recipientId = cleanRecipient
                    )
                }
            }
            if (sendRes is Resource.Success) {
                JSONObject()
                    .put("success", true)
                    .put("message_id", sendRes.data.id)
                    .put("conversation_id", convRes.data.id)
                    .put("recipient_id", cleanRecipient)
            } else {
                val err = (sendRes as? Resource.Error)?.message ?: "Send message failed."
                JSONObject().put("success", false).put("error", err)
            }
        } catch (e: Throwable) {
            JSONObject().put("success", false).put("error", e.message ?: "Send failed.")
        }
    }

    @JvmStatic
    fun sendFriendRequest(targetUserId: String): JSONObject {
        testHook?.sendFriendRequest(targetUserId)?.let { return it }
        return try {
            val res = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) {
                    ServiceLocator.friendsRepository.sendFriendRequest(targetUserId.trim())
                }
            }
            if (res is Resource.Success) {
                JSONObject()
                    .put("success", true)
                    .put("request_id", res.data.id)
                    .put("receiver_id", res.data.receiverId)
            } else {
                val err = (res as? Resource.Error)?.message ?: "Friend request failed."
                JSONObject().put("success", false).put("error", err)
            }
        } catch (e: Throwable) {
            JSONObject().put("success", false).put("error", e.message ?: "Friend request failed.")
        }
    }

    @JvmStatic
    fun getCurrentUserProfile(): JSONObject {
        testHook?.getCurrentUserProfile()?.let { return it }
        return try {
            val res = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) { ServiceLocator.userRepository.getCurrentUserProfile() }
            }
            if (res is Resource.Success) {
                val p = res.data
                JSONObject()
                    .put("success", true)
                    .put("user_id", p.id)
                    .put("display_name", p.getResolvedName())
                    .put("username", p.username.orEmpty())
                    .put("bio", p.bio.orEmpty())
                    .put("status_message", p.statusMessage.orEmpty())
            } else {
                val email = ServiceLocator.sessionManager.getUserEmail().orEmpty()
                JSONObject()
                    .put("success", true)
                    .put("user_id", getCurrentUserId())
                    .put("display_name", email.substringBefore("@").ifBlank { "OpenChat User" })
                    .put("username", "")
                    .put("bio", "")
                    .put("status_message", "Available")
            }
        } catch (e: Throwable) {
            JSONObject().put("success", false).put("error", e.message ?: "Profile unavailable")
        }
    }

    @JvmStatic
    fun updateProfile(
        displayName: String?,
        username: String?,
        bio: String?,
        statusMessage: String?
    ): JSONObject {
        testHook?.updateProfile(displayName, username, bio, statusMessage)?.let { return it }
        return try {
            val current = getCurrentUserProfile()
            val finalName = displayName?.takeIf { it.isNotBlank() } ?: current.optString("display_name", "OpenChat User")
            val finalUsername = username?.takeIf { it.isNotBlank() } ?: current.optString("username", "user")
            val finalBio = bio ?: current.optString("bio", "")
            val finalStatus = statusMessage?.takeIf { it.isNotBlank() } ?: current.optString("status_message", "Available")

            val res = runBlocking {
                withTimeoutOrNull(REPO_TIMEOUT_MS) {
                    ServiceLocator.userRepository.updateProfile(
                        displayName = finalName,
                        username = finalUsername,
                        bio = finalBio,
                        statusMessage = finalStatus
                    )
                }
            }
            if (res is Resource.Success) {
                JSONObject()
                    .put("success", true)
                    .put("display_name", res.data.getResolvedName())
                    .put("username", res.data.username.orEmpty())
                    .put("bio", res.data.bio.orEmpty())
            } else {
                val err = (res as? Resource.Error)?.message ?: "Profile update failed."
                JSONObject().put("success", false).put("error", err)
            }
        } catch (e: Throwable) {
            JSONObject().put("success", false).put("error", e.message ?: "Profile update failed.")
        }
    }

    @JvmStatic
    fun launchAudioCall(context: Context, peerId: String, peerName: String): Boolean {
        testHook?.startAudioCall(context, peerId, peerName)?.let { return it }
        return try {
            AudioCallActivity.startOutgoing(context, peerId, peerName)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun launchVideoCall(context: Context, peerId: String, peerName: String): Boolean {
        testHook?.startVideoCall(context, peerId, peerName)?.let { return it }
        return try {
            VideoCallActivity.startOutgoing(context, peerId, peerName)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun getNotificationConfigSummary(context: Context): JSONObject {
        val cfg = NotificationRepository.getInstance(context).getConfig()
        return JSONObject()
            .put("master_sound_enabled", cfg.masterNotificationSoundEnabled)
            .put("master_vibration_enabled", cfg.masterNotificationVibrationEnabled)
            .put("call_ringtone_enabled", cfg.callRingtoneEnabled)
            .put("quiet_hours_enabled", cfg.quietHoursEnabled)
            .put("hide_lockscreen_content", cfg.hideLockScreenContent)
            .put("badges_enabled", cfg.notificationBadgesEnabled)
    }

    @JvmStatic
    fun updateNotificationSettings(
        context: Context,
        masterSound: Boolean?,
        masterVibration: Boolean?,
        quietHours: Boolean?,
        hideLockscreen: Boolean?
    ): JSONObject {
        val next = NotificationRepository.getInstance(context).update { cur ->
            val b = cur.toBuilder()
            if (masterSound != null) b.setMasterNotificationSoundEnabled(masterSound)
            if (masterVibration != null) b.setMasterNotificationVibrationEnabled(masterVibration)
            if (quietHours != null) b.setQuietHoursEnabled(quietHours)
            if (hideLockscreen != null) b.setHideLockScreenContent(hideLockscreen)
            b.build()
        }
        return JSONObject()
            .put("success", true)
            .put("master_sound_enabled", next.masterNotificationSoundEnabled)
            .put("master_vibration_enabled", next.masterNotificationVibrationEnabled)
            .put("quiet_hours_enabled", next.quietHoursEnabled)
            .put("hide_lockscreen_content", next.hideLockScreenContent)
    }

    // ---- Theme Runtime Helpers for Java AIThemeAssistant ----

    @JvmStatic
    fun getActiveThemeConfig(): ThemeConfig = ServiceLocator.themeRuntime.config.value

    @JvmStatic
    fun getActiveResolvedTheme(): ResolvedTheme = ServiceLocator.themeRuntime.resolvedTheme.value

    @JvmStatic
    fun previewThemeConfig(context: Context, config: ThemeConfig): ResolvedTheme =
        ServiceLocator.themeRuntime.resolvePreview(config, context)

    @JvmStatic
    fun applyThemeConfig(config: ThemeConfig): ResolvedTheme =
        ServiceLocator.themeRuntime.applyConfig(config.normalized())

    @JvmStatic
    fun buildPresetOrCustomTheme(
        base: ThemeConfig,
        modeKey: String?,
        amoled: Boolean?,
        primaryHex: String?,
        accentHex: String?,
        bgHex: String?,
        surfaceHex: String?,
        incomingBubbleHex: String?,
        outgoingBubbleHex: String?,
        bubbleRadiusDp: Float?,
        bubbleStyleKey: String?,
        glassEnabled: Boolean?
    ): ThemeConfig {
        val nextMode = when (modeKey?.trim()?.lowercase()) {
            "light" -> AppThemeMode.LIGHT
            "dark" -> AppThemeMode.DARK
            "system" -> AppThemeMode.SYSTEM
            else -> base.mode
        }
        val nextGlobal = base.global.copy(
            amoledPureBlack = amoled ?: base.global.amoledPureBlack,
            primaryColor = parseHexOrNull(primaryHex) ?: base.global.primaryColor,
            accentColor = parseHexOrNull(accentHex) ?: base.global.accentColor,
            backgroundColor = parseHexOrNull(bgHex) ?: base.global.backgroundColor,
            surfaceColor = parseHexOrNull(surfaceHex) ?: base.global.surfaceColor,
            glassEffectEnabled = glassEnabled ?: base.global.glassEffectEnabled
        )
        val nextBubbles = base.bubbles.copy(
            incomingBgColor = parseHexOrNull(incomingBubbleHex) ?: base.bubbles.incomingBgColor,
            outgoingBgColor = parseHexOrNull(outgoingBubbleHex) ?: base.bubbles.outgoingBgColor,
            cornerRadiusDp = bubbleRadiusDp ?: base.bubbles.cornerRadiusDp,
            cornerStyle = bubbleStyleKey?.let { BubbleCornerStyle.fromKey(it) } ?: base.bubbles.cornerStyle
        )
        return base.copy(
            mode = nextMode,
            global = nextGlobal,
            bubbles = nextBubbles
        ).normalized()
    }

    private fun parseHexOrNull(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        return try {
            val normalized = if (raw.trim().startsWith("#")) raw.trim() else "#${raw.trim()}"
            Color.parseColor(normalized)
        } catch (_: Throwable) {
            null
        }
    }
}
