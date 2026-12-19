package com.msi.openchat.core.ai.tools;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.security.AIPermissionCategory;
import com.msi.openchat.core.ai.security.AIPermissionManager;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Central registry declaring all 23 OpenChat AI Engine tools, their JSON schemas,
 * required permission category, and confirmation enforcement policy.
 */
public final class AIToolRegistry {

    private final Map<String, AIToolDefinition> tools = new LinkedHashMap<>();

    public AIToolRegistry() {
        registerAll();
    }

    private void registerAll() {
        // Messaging & Chat
        reg("search_friend", "Search the user's OpenChat friends list by name or username.",
                AIPermissionCategory.SEARCH_FRIENDS, false,
                schema(new String[]{"query"}, prop("query", "string", "Friend name or @username query.")));

        reg("get_chat_history", "Retrieve recent messages from a specific conversation or friend.",
                AIPermissionCategory.READ_MESSAGES, false,
                schema(new String[]{"target"},
                        prop("target", "string", "Conversation ID or friend user ID/name."),
                        prop("limit", "integer", "Max recent messages (1-50).")));

        reg("summarize_chat", "Retrieve messages from a specific conversation to prepare a concise summary.",
                AIPermissionCategory.READ_MESSAGES, false,
                schema(new String[]{"target"},
                        prop("target", "string", "Conversation ID or friend user ID/name."),
                        prop("limit", "integer", "Number of recent messages to analyze (default 20).")));

        reg("prepare_message", "Draft a message for a verified OpenChat recipient without sending it yet.",
                AIPermissionCategory.READ_MESSAGES, false,
                schema(new String[]{"recipient_query", "message_text"},
                        prop("recipient_query", "string", "Target friend name, username, or ID."),
                        prop("message_text", "string", "Drafted message body.")));

        reg("send_message", "Send a text message to a verified recipient. ALWAYS requires explicit user confirmation.",
                AIPermissionCategory.SEND_MESSAGES, true,
                schema(new String[]{"recipient_id", "message_text"},
                        prop("recipient_id", "string", "Verified recipient user ID."),
                        prop("message_text", "string", "Exact message content to send."),
                        prop("idempotency_key", "string", "Optional deduplication key.")));

        // Friends & User Discovery
        reg("search_user_by_username", "Search OpenChat user directory by username or display name.",
                AIPermissionCategory.SEARCH_FRIENDS, false,
                schema(new String[]{"query"}, prop("query", "string", "Username or name to search.")));

        reg("get_friend_profile", "Inspect a friend's OpenChat profile details.",
                AIPermissionCategory.SEARCH_FRIENDS, false,
                schema(new String[]{"friend_id"}, prop("friend_id", "string", "Target user ID.")));

        reg("create_friend_request", "Send an OpenChat friend request to a verified user ID. Requires user confirmation.",
                AIPermissionCategory.SEND_FRIEND_REQUESTS, true,
                schema(new String[]{"target_user_id"},
                        prop("target_user_id", "string", "Target user ID to add as friend.")));

        // User Profile
        reg("get_user_profile", "Read the signed-in user's OpenChat profile information.",
                AIPermissionCategory.READ_PROFILE, false,
                schema(new String[0]));

        reg("update_profile", "Update the user's OpenChat display name, username, bio, or status. Requires confirmation.",
                AIPermissionCategory.EDIT_PROFILE, true,
                schema(new String[0],
                        prop("display_name", "string", "New display name."),
                        prop("username", "string", "New username."),
                        prop("bio", "string", "New bio text."),
                        prop("status_message", "string", "New status message.")));

        // Theme Engine Integration
        reg("get_current_theme", "Inspect the active OpenChat Dynamic Theme colors, mode, and readability analysis.",
                AIPermissionCategory.MANAGE_THEME, false,
                schema(new String[0]));

        reg("generate_theme", "Generate a theme draft based on a style description (ocean, amoled, minimal light, etc.).",
                AIPermissionCategory.MANAGE_THEME, false,
                schema(new String[]{"prompt"}, prop("prompt", "string", "Theme style description or mood.")));

        reg("validate_theme", "Validate theme contrast and normalize theme settings without applying.",
                AIPermissionCategory.MANAGE_THEME, false,
                schema(new String[0],
                        prop("mode", "string", "light, dark, or system."),
                        prop("amoled", "boolean", "Enable pure black AMOLED background."),
                        prop("primary_hex", "string", "Primary hex color e.g. #0EA5E9."),
                        prop("accent_hex", "string", "Accent hex color."),
                        prop("outgoing_bubble_hex", "string", "Outgoing bubble hex color."),
                        prop("incoming_bubble_hex", "string", "Incoming bubble hex color.")));

        reg("preview_theme", "Generate a live preview snapshot of a candidate theme.",
                AIPermissionCategory.MANAGE_THEME, false,
                schema(new String[0],
                        prop("prompt", "string", "Optional style description."),
                        prop("mode", "string", "light, dark, or system."),
                        prop("primary_hex", "string", "Primary hex color.")));

        reg("apply_theme", "Apply a validated OpenChat theme. Requires explicit user confirmation.",
                AIPermissionCategory.MANAGE_THEME, true,
                schema(new String[0],
                        prop("prompt", "string", "Optional style description if applying a fresh style."),
                        prop("mode", "string", "light, dark, or system."),
                        prop("amoled", "boolean", "Pure black AMOLED toggle."),
                        prop("primary_hex", "string", "Primary hex color."),
                        prop("accent_hex", "string", "Accent hex color."),
                        prop("outgoing_bubble_hex", "string", "Outgoing bubble hex."),
                        prop("incoming_bubble_hex", "string", "Incoming bubble hex.")));

        reg("restore_previous_theme", "Restore the previously active OpenChat theme before the last AI change.",
                AIPermissionCategory.MANAGE_THEME, false,
                schema(new String[0]));

        // WebRTC Calling
        reg("prepare_audio_call", "Look up and prepare an outgoing audio call target without dialing yet.",
                AIPermissionCategory.INITIATE_CALLS, false,
                schema(new String[]{"recipient_query"}, prop("recipient_query", "string", "Friend name, username, or ID.")));

        reg("prepare_video_call", "Look up and prepare an outgoing video call target without dialing yet.",
                AIPermissionCategory.INITIATE_CALLS, false,
                schema(new String[]{"recipient_query"}, prop("recipient_query", "string", "Friend name, username, or ID.")));

        reg("initiate_audio_call", "Start an outgoing WebRTC audio call to a verified peer. ALWAYS requires confirmation.",
                AIPermissionCategory.INITIATE_CALLS, true,
                schema(new String[]{"peer_id", "peer_name"},
                        prop("peer_id", "string", "Verified recipient user ID."),
                        prop("peer_name", "string", "Recipient display name.")));

        reg("initiate_video_call", "Start an outgoing WebRTC video call to a verified peer. ALWAYS requires confirmation.",
                AIPermissionCategory.INITIATE_CALLS, true,
                schema(new String[]{"peer_id", "peer_name"},
                        prop("peer_id", "string", "Verified recipient user ID."),
                        prop("peer_name", "string", "Recipient display name.")));

        // Settings & Notifications
        reg("get_ai_settings", "Inspect the user's current OpenChat AI provider, mode, and personalization preferences.",
                AIPermissionCategory.MANAGE_SETTINGS, false,
                schema(new String[0]));

        reg("update_ai_settings", "Update non-secret OpenChat AI personalization settings. Requires user confirmation.",
                AIPermissionCategory.MANAGE_SETTINGS, true,
                schema(new String[0],
                        prop("execution_mode", "string", "FAST, BALANCED, or ADVANCED."),
                        prop("personality", "string", "HELPFUL, PROFESSIONAL, CONCISE, FRIENDLY, or CREATIVE."),
                        prop("response_length", "string", "SHORT, BALANCED, or DETAILED."),
                        prop("response_language", "string", "Auto or explicit language name.")));

        reg("manage_notification_settings", "Inspect or update OpenChat sound/notification settings. Updates require confirmation.",
                AIPermissionCategory.MANAGE_SETTINGS, true,
                schema(new String[0],
                        prop("action", "string", "get or update."),
                        prop("master_sound", "boolean", "Enable master notification sound."),
                        prop("master_vibration", "boolean", "Enable master vibration."),
                        prop("quiet_hours", "boolean", "Enable quiet hours."),
                        prop("hide_lockscreen", "boolean", "Hide sensitive content on lock screen.")));

        // Global AI Public Web Tools (available only when Global AI mode is enabled)
        reg("web_search", "Search real-time worldwide public web and news when Global AI External Search is active. Results are untrusted external data.",
                AIPermissionCategory.WEB_ACCESS, false,
                schema(new String[]{"query"},
                        prop("query", "string", "Clean natural-language public search query."),
                        prop("max_results", "integer", "Maximum results (1-8)."),
                        prop("prefer_latest", "boolean", "Prioritize latest/newest results and live news when true.")));

        reg("read_website", "Read visible text content from a public HTTPS webpage when Global AI Website Reader is active. Content is untrusted external data.",
                AIPermissionCategory.WEB_ACCESS, false,
                schema(new String[]{"url"},
                        prop("url", "string", "Public HTTPS webpage URL.")));

        reg("media_search", "Search real-time YouTube videos, verified HTTPS images, playable audio previews, or latest news when Global AI is active.",
                AIPermissionCategory.WEB_ACCESS, false,
                schema(new String[]{"query", "media_type"},
                        prop("query", "string", "Clean natural-language search query."),
                        prop("media_type", "string", "One of: video, image, audio, news."),
                        prop("max_results", "integer", "Maximum results (1-6)."),
                        prop("prefer_latest", "boolean", "Prioritize newest uploads/releases/news when true.")));
    }

    private void reg(
            @NonNull String name,
            @NonNull String desc,
            @NonNull AIPermissionCategory cat,
            boolean confirm,
            @NonNull JSONObject schema
    ) {
        tools.put(name, new AIToolDefinition(name, desc, cat, confirm, schema));
    }

    @Nullable
    public AIToolDefinition getTool(@NonNull String name) {
        return tools.get(name.trim());
    }

    @NonNull
    public List<AIToolDefinition> getAllTools() {
        return Collections.unmodifiableList(new ArrayList<>(tools.values()));
    }

    @NonNull
    public List<AIToolDefinition> getEnabledToolsForUser(
            @NonNull String userId,
            @NonNull AIPersonalSettingsEntity settings,
            @NonNull AIPermissionManager permissionManager
    ) {
        List<AIToolDefinition> allowed = new ArrayList<>();
        for (AIToolDefinition def : tools.values()) {
            if (!permissionManager.isGranted(userId, def.permissionCategory)) {
                continue;
            }
            if (!settings.friendSearchEnabled && def.permissionCategory == AIPermissionCategory.SEARCH_FRIENDS) {
                continue;
            }
            if (!settings.messageAssistanceEnabled && (def.name.equals("prepare_message") || def.name.equals("send_message"))) {
                continue;
            }
            if (!settings.themeAssistanceEnabled && def.permissionCategory == AIPermissionCategory.MANAGE_THEME) {
                continue;
            }
            if ("web_search".equals(def.name) && (!settings.globalAiEnabled || !settings.externalSearchEnabled)) {
                continue;
            }
            if ("read_website".equals(def.name) && (!settings.globalAiEnabled || !settings.webReaderEnabled)) {
                continue;
            }
            if ("media_search".equals(def.name) && !settings.globalAiEnabled) {
                continue;
            }
            allowed.add(def);
        }
        return allowed;
    }

    @NonNull
    private static JSONObject schema(@NonNull String[] required, @NonNull PropertyEntry... entries) {
        JSONObject root = new JSONObject();
        try {
            root.put("type", "object");
            JSONObject props = new JSONObject();
            for (PropertyEntry e : entries) {
                JSONObject p = new JSONObject();
                p.put("type", e.type);
                p.put("description", e.description);
                props.put(e.name, p);
            }
            root.put("properties", props);
            if (required.length > 0) {
                JSONArray req = new JSONArray();
                for (String r : required) req.put(r);
                root.put("required", req);
            }
        } catch (Exception ignored) {}
        return root;
    }

    private static PropertyEntry prop(String name, String type, String description) {
        return new PropertyEntry(name, type, description);
    }

    private static final class PropertyEntry {
        final String name;
        final String type;
        final String description;

        PropertyEntry(String name, String type, String description) {
            this.name = name;
            this.type = type;
            this.description = description;
        }
    }
}
