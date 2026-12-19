package com.msi.openchat.core.ai.tools;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.provider.AIProviderManager;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.security.AIAuditLogger;
import com.msi.openchat.core.ai.security.AIPermissionCategory;
import com.msi.openchat.core.ai.security.AIPermissionManager;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;
import com.msi.openchat.core.ai.storage.AISettingsDao;
import com.msi.openchat.core.ai.theme.AIThemeAssistant;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Safely validates, authorizes, rate-limits, confirms, and executes OpenChat AI tools
 * against real OpenChat repositories, Theme Engine, WebRTC call launchers, and local settings.
 */
public final class AIToolExecutor {

    private final Context appContext;
    private final AIToolRegistry registry;
    private final AIPermissionManager permissionManager;
    private final AISettingsDao settingsDao;
    private final AIProviderManager providerManager;
    private final AIThemeAssistant themeAssistant;
    private final AIAuditLogger auditLogger;

    public AIToolExecutor(
            @NonNull Context context,
            @NonNull AIToolRegistry registry,
            @NonNull AIPermissionManager permissionManager,
            @NonNull AISettingsDao settingsDao,
            @NonNull AIProviderManager providerManager,
            @NonNull AIThemeAssistant themeAssistant,
            @NonNull AIAuditLogger auditLogger
    ) {
        this.appContext = context.getApplicationContext();
        this.registry = registry;
        this.permissionManager = permissionManager;
        this.settingsDao = settingsDao;
        this.providerManager = providerManager;
        this.themeAssistant = themeAssistant;
        this.auditLogger = auditLogger;
    }

    @NonNull
    public AIToolResult execute(
            @NonNull String userId,
            @NonNull AIToolCall call,
            boolean userConfirmed
    ) {
        String name = call.toolName.trim();
        AIToolDefinition def = registry.getTool(name);
        if (def == null) {
            auditLogger.log(userId, "TOOL_UNKNOWN", name, null, AIAuditLogger.OUTCOME_DENIED, "Unknown tool requested: " + name, null);
            return AIToolResult.validationError(name, "Tool '" + name + "' is not registered.");
        }

        // Prompt-injection scan on serialized arguments
        String rawArgs = call.arguments.toString();
        if (permissionManager.containsPromptInjection(rawArgs)) {
            permissionManager.auditBlockedInjection(userId, name, "tool_arguments");
            return AIToolResult.denied(name, "Blocked suspected prompt-injection instructions in tool arguments.");
        }

        // Permission enforcement
        if (!permissionManager.isGranted(userId, def.permissionCategory)) {
            auditLogger.log(
                    userId,
                    "TOOL_PERMISSION_DENIED",
                    name,
                    def.permissionCategory.storageKey,
                    AIAuditLogger.OUTCOME_DENIED,
                    "Permission denied for " + def.permissionCategory.title,
                    null
            );
            return AIToolResult.denied(name, "Permission '" + def.permissionCategory.title + "' is disabled in AI Permissions.");
        }

        // Rate limit check
        if (!permissionManager.allowToolExecution(userId)) {
            return AIToolResult.validationError(name, "Tool rate limit reached. Please wait a moment before trying again.");
        }

        // Global AI scope enforcement for external public web tools
        if ("web_search".equals(name) || "read_website".equals(name) || "media_search".equals(name)) {
            AIPersonalSettingsEntity ps = providerManager.getOrCreatePersonalSettings(userId);
            if (!ps.globalAiEnabled) {
                auditLogger.log(userId, "GLOBAL_AI_SCOPE_DENIED", name, AIPermissionCategory.WEB_ACCESS.storageKey,
                        AIAuditLogger.OUTCOME_DENIED, "Blocked external web tool while Global AI is OFF", null);
                return AIToolResult.denied(name, "Global AI is turned off (In-App mode active). Enable Global AI in OpenChat AI Studio to access the web.");
            }
            if ("web_search".equals(name) && !ps.externalSearchEnabled) {
                auditLogger.log(userId, "GLOBAL_AI_SEARCH_DENIED", name, AIPermissionCategory.WEB_ACCESS.storageKey,
                        AIAuditLogger.OUTCOME_DENIED, "Blocked web_search while External Search is OFF", null);
                return AIToolResult.denied(name, "External Web Search is disabled in Global AI settings.");
            }
            if ("read_website".equals(name) && !ps.webReaderEnabled) {
                auditLogger.log(userId, "GLOBAL_AI_READER_DENIED", name, AIPermissionCategory.WEB_ACCESS.storageKey,
                        AIAuditLogger.OUTCOME_DENIED, "Blocked read_website while Website Reader is OFF", null);
                return AIToolResult.denied(name, "Website Reader is disabled in Global AI settings.");
            }
            if ("media_search".equals(name)) {
                com.msi.openchat.core.ai.storage.AIStudioPrefs prefs =
                        new com.msi.openchat.core.ai.storage.AIStudioPrefs(appContext);
                String mType = call.arguments.optString("media_type", "").trim().toLowerCase(java.util.Locale.US);
                if ("video".equals(mType) && !prefs.isVideoSearchEnabled(userId)) {
                    return AIToolResult.denied(name, "Video Search is disabled in Global AI settings.");
                }
                if ("image".equals(mType) && !prefs.isImageSearchEnabled(userId)) {
                    return AIToolResult.denied(name, "Image Search is disabled in Global AI settings.");
                }
                if ("audio".equals(mType) && !prefs.isAudioSearchEnabled(userId)) {
                    return AIToolResult.denied(name, "Audio Search is disabled in Global AI settings.");
                }
                if ("news".equals(mType) && !ps.externalSearchEnabled) {
                    return AIToolResult.denied(name, "External Web Search is disabled in Global AI settings.");
                }
            }
        }

        // Inspect notification read-only mode & differentiate read-only/draft tools from side-effect mutations
        boolean isNotificationRead = "manage_notification_settings".equals(name)
                && "get".equalsIgnoreCase(call.arguments.optString("action", "get"));
        boolean isSideEffectTool = !isNotificationRead
                && (def.requiresUserConfirmation || "restore_previous_theme".equals(name));

        boolean needsConfirm = isSideEffectTool
                && (def.requiresUserConfirmation || permissionManager.requiresConfirmation(userId, def.permissionCategory));

        if (needsConfirm && !userConfirmed) {
            String prompt = buildConfirmationPrompt(name, call.arguments);
            auditLogger.log(
                    userId,
                    "TOOL_AWAITING_CONFIRMATION",
                    name,
                    def.permissionCategory.storageKey,
                    AIAuditLogger.OUTCOME_CANCELLED,
                    "Awaiting user confirmation: " + prompt,
                    null
            );
            return AIToolResult.needsConfirmation(name, prompt, call.arguments);
        }

        // Idempotency guard for confirmed side-effect calls
        if (needsConfirm) {
            String idemKey = call.arguments.optString("idempotency_key", "");
            if (!idemKey.isEmpty() && !permissionManager.checkAndRegisterIdempotency(userId, idemKey)) {
                return AIToolResult.validationError(name, "Duplicate action blocked by idempotency protection.");
            }
        }

        return dispatch(userId, name, call.arguments, userConfirmed);
    }

    @NonNull
    private AIToolResult dispatch(
            @NonNull String userId,
            @NonNull String name,
            @NonNull JSONObject args,
            boolean userConfirmed
    ) {
        try {
            switch (name) {
                case "search_friend": {
                    String q = args.optString("query", "").trim();
                    JSONArray matches = OpenChatToolBridge.searchFriends(q);
                    JSONObject data = new JSONObject().put("matches", matches).put("count", matches.length());
                    auditAllowed(userId, name, AIPermissionCategory.SEARCH_FRIENDS, "Searched friends (" + matches.length() + ")");
                    return AIToolResult.success(name, "Found " + matches.length() + " matching friend(s).", data);
                }

                case "search_user_by_username": {
                    String q = args.optString("query", "").trim();
                    if (q.isEmpty()) return AIToolResult.validationError(name, "Search query is required.");
                    JSONArray matches = OpenChatToolBridge.searchUsersByUsername(q);
                    JSONObject data = new JSONObject().put("users", matches).put("count", matches.length());
                    auditAllowed(userId, name, AIPermissionCategory.SEARCH_FRIENDS, "Searched users (" + matches.length() + ")");
                    return AIToolResult.success(name, "Found " + matches.length() + " user(s).", data);
                }

                case "get_friend_profile": {
                    String fid = args.optString("friend_id", "").trim();
                    if (fid.isEmpty()) return AIToolResult.validationError(name, "friend_id is required.");
                    JSONObject profile = OpenChatToolBridge.getFriendProfile(fid);
                    if (profile == null) return AIToolResult.executionError(name, "Friend profile not found.");
                    auditAllowed(userId, name, AIPermissionCategory.SEARCH_FRIENDS, "Read friend profile " + fid);
                    return AIToolResult.success(name, "Loaded friend profile.", profile);
                }

                case "create_friend_request": {
                    String targetId = args.optString("target_user_id", "").trim();
                    if (targetId.isEmpty()) return AIToolResult.validationError(name, "target_user_id is required.");
                    JSONObject verified = OpenChatToolBridge.getFriendProfile(targetId);
                    if (verified == null) {
                        return AIToolResult.validationError(name, "Target user '" + targetId + "' could not be verified.");
                    }
                    JSONObject res = OpenChatToolBridge.sendFriendRequest(targetId);
                    boolean ok = res.optBoolean("success", false);
                    auditLogger.log(userId, "FRIEND_REQUEST_SENT", name, AIPermissionCategory.SEND_FRIEND_REQUESTS.storageKey,
                            ok ? AIAuditLogger.OUTCOME_CONFIRMED : AIAuditLogger.OUTCOME_FAILED,
                            "Friend request to " + targetId, null);
                    return ok ? AIToolResult.success(name, "Friend request sent.", res)
                            : AIToolResult.executionError(name, res.optString("error", "Friend request failed."));
                }

                case "get_chat_history":
                case "summarize_chat": {
                    String target = args.optString("target", "").trim();
                    if (target.isEmpty()) return AIToolResult.validationError(name, "Conversation or peer target is required.");
                    int limit = args.optInt("limit", "summarize_chat".equals(name) ? 20 : 12);
                    JSONObject data = OpenChatToolBridge.getChatHistory(target, limit);
                    auditAllowed(userId, name, AIPermissionCategory.READ_MESSAGES, "Read chat history for " + target);
                    return AIToolResult.success(name, "Retrieved chat messages.", data);
                }

                case "prepare_message": {
                    String q = args.optString("recipient_query", "").trim();
                    String text = args.optString("message_text", "").trim();
                    if (q.isEmpty() || text.isEmpty()) {
                        return AIToolResult.validationError(name, "recipient_query and message_text are required.");
                    }
                    JSONArray matches = OpenChatToolBridge.searchFriends(q);
                    if (matches.length() == 0) {
                        return AIToolResult.validationError(name, "No matching friend found for '" + q + "'.");
                    }
                    JSONObject recipient = matches.getJSONObject(0);
                    JSONObject draft = new JSONObject()
                            .put("recipient_id", recipient.optString("user_id"))
                            .put("recipient_name", recipient.optString("display_name"))
                            .put("message_text", text)
                            .put("requires_confirmation", true);
                    auditAllowed(userId, name, AIPermissionCategory.READ_MESSAGES, "Prepared draft for " + recipient.optString("display_name"));
                    return AIToolResult.success(name, "Draft message prepared; awaiting send confirmation.", draft);
                }

                case "send_message": {
                    String recipientId = args.optString("recipient_id", "").trim();
                    String body = args.optString("message_text", "").trim();
                    if (recipientId.isEmpty() || body.isEmpty()) {
                        return AIToolResult.validationError(name, "recipient_id and message_text are required.");
                    }
                    if (!verifyKnownRecipient(recipientId)) {
                        return AIToolResult.validationError(name, "Recipient ID '" + recipientId + "' could not be verified in your contacts.");
                    }
                    JSONObject res = OpenChatToolBridge.sendTextMessage(recipientId, body);
                    boolean ok = res.optBoolean("success", false);
                    auditLogger.log(userId, "MESSAGE_SENT", name, AIPermissionCategory.SEND_MESSAGES.storageKey,
                            ok ? AIAuditLogger.OUTCOME_CONFIRMED : AIAuditLogger.OUTCOME_FAILED,
                            "Sent message to " + recipientId, null);
                    return ok ? AIToolResult.success(name, "Message sent successfully.", res)
                            : AIToolResult.executionError(name, res.optString("error", "Message send failed."));
                }

                case "get_user_profile": {
                    JSONObject profile = OpenChatToolBridge.getCurrentUserProfile();
                    auditAllowed(userId, name, AIPermissionCategory.READ_PROFILE, "Read own profile");
                    return AIToolResult.success(name, "Loaded user profile.", profile);
                }

                case "update_profile": {
                    String dName = optNullIfEmpty(args, "display_name");
                    String uname = optNullIfEmpty(args, "username");
                    String bio = args.has("bio") ? args.optString("bio", "") : null;
                    String status = optNullIfEmpty(args, "status_message");
                    JSONObject res = OpenChatToolBridge.updateProfile(dName, uname, bio, status);
                    boolean ok = res.optBoolean("success", false);
                    auditLogger.log(userId, "PROFILE_UPDATED", name, AIPermissionCategory.EDIT_PROFILE.storageKey,
                            ok ? AIAuditLogger.OUTCOME_CONFIRMED : AIAuditLogger.OUTCOME_FAILED,
                            "Updated user profile", null);
                    return ok ? AIToolResult.success(name, "Profile updated.", res)
                            : AIToolResult.executionError(name, res.optString("error", "Profile update failed."));
                }

                case "get_current_theme": {
                    ResolvedTheme resolved = themeAssistant.getCurrentResolvedTheme();
                    AIThemeAssistant.ThemeAnalysis analysis = themeAssistant.analyzeResolvedTheme(resolved);
                    JSONObject data = new JSONObject()
                            .put("mode", resolved.getMode().name())
                            .put("amoled", resolved.isAmoled())
                            .put("primary", AIThemeAssistant.colorToHex(resolved.getGlobal().getPrimary()))
                            .put("accent", AIThemeAssistant.colorToHex(resolved.getGlobal().getAccent()))
                            .put("background", AIThemeAssistant.colorToHex(resolved.getGlobal().getBackground()))
                            .put("outgoing_bubble", AIThemeAssistant.colorToHex(resolved.getBubbles().getOutgoingBg()))
                            .put("incoming_bubble", AIThemeAssistant.colorToHex(resolved.getBubbles().getIncomingBg()))
                            .put("contrast_pass", analysis.contrastPass)
                            .put("analysis", analysis.summary);
                    auditAllowed(userId, name, AIPermissionCategory.MANAGE_THEME, "Read current theme & contrast analysis");
                    return AIToolResult.success(name, analysis.summary, data);
                }

                case "generate_theme": {
                    String prompt = args.optString("prompt", "modern dark ocean").trim();
                    ThemeConfig draft = themeAssistant.generateThemeFromPrompt(prompt);
                    AIThemeAssistant.ThemeValidationResult validation = themeAssistant.validateAndPreview(draft);
                    JSONObject data = themeSnapshotToJson(validation);
                    auditAllowed(userId, name, AIPermissionCategory.MANAGE_THEME, "Generated theme draft from prompt");
                    return AIToolResult.success(name, validation.message, data);
                }

                case "validate_theme":
                case "preview_theme": {
                    ThemeConfig draft = buildCandidateThemeFromArgs(args);
                    AIThemeAssistant.ThemeValidationResult validation = themeAssistant.validateAndPreview(draft);
                    auditAllowed(userId, name, AIPermissionCategory.MANAGE_THEME, "Validated/previewed theme");
                    return AIToolResult.success(name, validation.message, themeSnapshotToJson(validation));
                }

                case "apply_theme": {
                    ThemeConfig draft = buildCandidateThemeFromArgs(args);
                    AIThemeAssistant.ThemeValidationResult validation = themeAssistant.validateAndPreview(draft);
                    if (!validation.valid) {
                        return AIToolResult.validationError(name, validation.message);
                    }
                    ResolvedTheme applied = themeAssistant.applyValidatedTheme(userId, validation.normalizedConfig, userConfirmed);
                    JSONObject data = new JSONObject()
                            .put("mode", applied.getMode().name())
                            .put("primary", AIThemeAssistant.colorToHex(applied.getGlobal().getPrimary()))
                            .put("can_restore_previous", themeAssistant.canRestorePrevious());
                    return AIToolResult.success(name, "Applied new OpenChat theme.", data);
                }

                case "restore_previous_theme": {
                    ResolvedTheme restored = themeAssistant.restorePreviousTheme(userId);
                    if (restored == null) {
                        return AIToolResult.validationError(name, "No previous AI theme snapshot is available to restore.");
                    }
                    JSONObject data = new JSONObject().put("mode", restored.getMode().name());
                    return AIToolResult.success(name, "Restored previous theme.", data);
                }

                case "prepare_audio_call":
                case "prepare_video_call": {
                    String q = args.optString("recipient_query", "").trim();
                    if (q.isEmpty()) return AIToolResult.validationError(name, "recipient_query is required.");
                    JSONArray matches = OpenChatToolBridge.searchFriends(q);
                    if (matches.length() == 0) {
                        return AIToolResult.validationError(name, "No matching contact found for '" + q + "'.");
                    }
                    JSONObject peer = matches.getJSONObject(0);
                    JSONObject out = new JSONObject()
                            .put("peer_id", peer.optString("user_id"))
                            .put("peer_name", peer.optString("display_name"))
                            .put("call_type", "prepare_video_call".equals(name) ? "video" : "audio")
                            .put("requires_confirmation", true);
                    auditAllowed(userId, name, AIPermissionCategory.INITIATE_CALLS, "Prepared call target " + peer.optString("display_name"));
                    return AIToolResult.success(name, "Call target prepared; confirmation required before dialing.", out);
                }

                case "initiate_audio_call":
                case "initiate_video_call": {
                    String peerId = args.optString("peer_id", "").trim();
                    String peerName = args.optString("peer_name", "Friend").trim();
                    if (peerId.isEmpty() || !verifyKnownRecipient(peerId)) {
                        return AIToolResult.validationError(name, "Call target '" + peerId + "' could not be verified.");
                    }
                    boolean isVideo = "initiate_video_call".equals(name);
                    boolean started = isVideo
                            ? OpenChatToolBridge.launchVideoCall(appContext, peerId, peerName)
                            : OpenChatToolBridge.launchAudioCall(appContext, peerId, peerName);
                    auditLogger.log(userId, isVideo ? "VIDEO_CALL_STARTED" : "AUDIO_CALL_STARTED",
                            name, AIPermissionCategory.INITIATE_CALLS.storageKey,
                            started ? AIAuditLogger.OUTCOME_CONFIRMED : AIAuditLogger.OUTCOME_FAILED,
                            "Started " + (isVideo ? "video" : "audio") + " call with " + peerName, null);
                    return started
                            ? AIToolResult.success(name, "Started " + (isVideo ? "video" : "audio") + " call with " + peerName + ".",
                            new JSONObject().put("peer_id", peerId).put("peer_name", peerName))
                            : AIToolResult.executionError(name, "Unable to launch call screen.");
                }

                case "get_ai_settings": {
                    AIPersonalSettingsEntity s = providerManager.getOrCreatePersonalSettings(userId);
                    JSONObject data = new JSONObject()
                            .put("active_provider", s.activeProvider)
                            .put("execution_mode", s.executionMode)
                            .put("personality", s.personality)
                            .put("response_length", s.responseLength)
                            .put("response_language", s.responseLanguage)
                            .put("memory_enabled", s.memoryEnabled)
                            .put("streaming_enabled", s.streamingEnabled)
                            .put("allow_fallback", s.allowFallback);
                    auditAllowed(userId, name, AIPermissionCategory.MANAGE_SETTINGS, "Read AI settings");
                    return AIToolResult.success(name, "Loaded AI settings.", data);
                }

                case "update_ai_settings": {
                    AIPersonalSettingsEntity s = providerManager.getOrCreatePersonalSettings(userId);
                    if (args.has("execution_mode")) {
                        s.executionMode = AIExecutionMode.fromKey(args.optString("execution_mode")).name();
                    }
                    if (args.has("personality")) {
                        s.personality = args.optString("personality", s.personality).toUpperCase(java.util.Locale.ROOT);
                    }
                    if (args.has("response_length")) {
                        s.responseLength = args.optString("response_length", s.responseLength).toUpperCase(java.util.Locale.ROOT);
                    }
                    if (args.has("response_language")) {
                        s.responseLanguage = args.optString("response_language", s.responseLanguage);
                    }
                    s.updatedAtMs = System.currentTimeMillis();
                    settingsDao.upsertPersonalSettings(s);
                    auditLogger.log(userId, "AI_SETTINGS_UPDATED", name, AIPermissionCategory.MANAGE_SETTINGS.storageKey,
                            AIAuditLogger.OUTCOME_CONFIRMED, "Updated personal AI settings", null);
                    return AIToolResult.success(name, "AI preferences updated.", new JSONObject().put("execution_mode", s.executionMode));
                }

                case "manage_notification_settings": {
                    String action = args.optString("action", "get").trim();
                    if ("get".equalsIgnoreCase(action)) {
                        JSONObject summary = OpenChatToolBridge.getNotificationConfigSummary(appContext);
                        auditAllowed(userId, name, AIPermissionCategory.MANAGE_SETTINGS, "Read notification settings");
                        return AIToolResult.success(name, "Loaded notification settings.", summary);
                    } else {
                        Boolean sound = args.has("master_sound") ? args.optBoolean("master_sound") : null;
                        Boolean vib = args.has("master_vibration") ? args.optBoolean("master_vibration") : null;
                        Boolean quiet = args.has("quiet_hours") ? args.optBoolean("quiet_hours") : null;
                        Boolean hideLock = args.has("hide_lockscreen") ? args.optBoolean("hide_lockscreen") : null;
                        JSONObject res = OpenChatToolBridge.updateNotificationSettings(appContext, sound, vib, quiet, hideLock);
                        auditLogger.log(userId, "NOTIF_SETTINGS_UPDATED", name, AIPermissionCategory.MANAGE_SETTINGS.storageKey,
                                AIAuditLogger.OUTCOME_CONFIRMED, "Updated notification settings via AI", null);
                        return AIToolResult.success(name, "Notification settings updated.", res);
                    }
                }

                case "web_search": {
                    String query = args.optString("query", "").trim();
                    if (query.isEmpty()) {
                        return AIToolResult.validationError(name, "Search query is required.");
                    }
                    int maxResults = args.optInt("max_results", 5);
                    boolean preferLatest = args.optBoolean("prefer_latest", true);
                    boolean isBn = false;
                    for (int i = 0; i < query.length(); i++) {
                        char c = query.charAt(i);
                        if (c >= '\u0980' && c <= '\u09FF') {
                            isBn = true;
                            break;
                        }
                    }
                    JSONObject data = AIWebToolsHelper.searchWeb(query, maxResults, preferLatest, isBn ? "bn" : "en", isBn ? "BD" : "US");
                    int count = data.optInt("count", 0);
                    auditAllowed(userId, name, AIPermissionCategory.WEB_ACCESS, "Global AI web search (" + count + " results)");
                    return AIToolResult.success(name, "Found " + count + " public web result(s).", data);
                }

                case "read_website": {
                    String url = args.optString("url", "").trim();
                    if (url.isEmpty()) {
                        return AIToolResult.validationError(name, "Public HTTPS webpage URL is required.");
                    }
                    JSONObject data = AIWebToolsHelper.readWebsite(url);
                    auditAllowed(userId, name, AIPermissionCategory.WEB_ACCESS, "Global AI read website: " + data.optString("final_url", url));
                    return AIToolResult.success(name, "Read public webpage content.", data);
                }

                case "media_search": {
                    String query = args.optString("query", "").trim();
                    String mediaType = args.optString("media_type", "video").trim();
                    if (query.isEmpty()) {
                        return AIToolResult.validationError(name, "Search query is required.");
                    }
                    int maxResults = args.optInt("max_results", 4);
                    boolean preferLatest = args.optBoolean("prefer_latest", true);
                    JSONObject data = AIWebToolsHelper.searchMedia(query, mediaType, maxResults, preferLatest);
                    int count = data.optInt("count", 0);
                    auditAllowed(userId, name, AIPermissionCategory.WEB_ACCESS,
                            "Global AI " + mediaType + " search (" + count + " results)");
                    return AIToolResult.success(name, "Found " + count + " " + mediaType + " result(s).", data);
                }

                default:
                    return AIToolResult.validationError(name, "Unhandled tool: " + name);
            }
        } catch (Exception e) {
            auditLogger.log(userId, "TOOL_ERROR", name, null, AIAuditLogger.OUTCOME_FAILED, e.getMessage() != null ? e.getMessage() : "error", null);
            return AIToolResult.executionError(name, e.getMessage() != null ? e.getMessage() : "Tool execution failed.");
        }
    }

    private boolean verifyKnownRecipient(@NonNull String userId) {
        if (OpenChatToolBridge.getFriendProfile(userId) != null) {
            return true;
        }
        JSONArray friends = OpenChatToolBridge.searchFriends("");
        for (int i = 0; i < friends.length(); i++) {
            JSONObject obj = friends.optJSONObject(i);
            if (obj != null && userId.equals(obj.optString("user_id"))) {
                return true;
            }
        }
        return false;
    }

    @NonNull
    private ThemeConfig buildCandidateThemeFromArgs(@NonNull JSONObject args) {
        String prompt = args.optString("prompt", "").trim();
        ThemeConfig base = !prompt.isEmpty()
                ? themeAssistant.generateThemeFromPrompt(prompt)
                : (themeAssistant.getLastGeneratedDraft() != null
                ? themeAssistant.getLastGeneratedDraft()
                : themeAssistant.getCurrentThemeConfig());
        return OpenChatToolBridge.buildPresetOrCustomTheme(
                base,
                optNullIfEmpty(args, "mode"),
                args.has("amoled") ? args.optBoolean("amoled") : null,
                optNullIfEmpty(args, "primary_hex"),
                optNullIfEmpty(args, "accent_hex"),
                optNullIfEmpty(args, "bg_hex"),
                optNullIfEmpty(args, "surface_hex"),
                optNullIfEmpty(args, "incoming_bubble_hex"),
                optNullIfEmpty(args, "outgoing_bubble_hex"),
                args.has("bubble_radius_dp") ? (float) args.optDouble("bubble_radius_dp") : null,
                optNullIfEmpty(args, "bubble_style"),
                args.has("glass_enabled") ? args.optBoolean("glass_enabled") : null
        );
    }

    @NonNull
    private static JSONObject themeSnapshotToJson(@NonNull AIThemeAssistant.ThemeValidationResult v) {
        JSONObject data = new JSONObject();
        try {
            data.put("valid", v.valid);
            data.put("min_contrast", v.minContrast);
            data.put("mode", v.preview.getMode().name());
            data.put("primary", AIThemeAssistant.colorToHex(v.preview.getGlobal().getPrimary()));
            data.put("accent", AIThemeAssistant.colorToHex(v.preview.getGlobal().getAccent()));
            data.put("background", AIThemeAssistant.colorToHex(v.preview.getGlobal().getBackground()));
            data.put("outgoing_bubble", AIThemeAssistant.colorToHex(v.preview.getBubbles().getOutgoingBg()));
            data.put("incoming_bubble", AIThemeAssistant.colorToHex(v.preview.getBubbles().getIncomingBg()));
        } catch (Exception ignored) {}
        return data;
    }

    @NonNull
    private static String buildConfirmationPrompt(@NonNull String toolName, @NonNull JSONObject args) {
        switch (toolName) {
            case "send_message":
                return "Send message to " + args.optString("recipient_id", "recipient")
                        + ": \"" + args.optString("message_text", "") + "\"?";
            case "create_friend_request":
                return "Send a friend request to user " + args.optString("target_user_id", "") + "?";
            case "initiate_audio_call":
                return "Start audio call with " + args.optString("peer_name", args.optString("peer_id", "contact")) + "?";
            case "initiate_video_call":
                return "Start video call with " + args.optString("peer_name", args.optString("peer_id", "contact")) + "?";
            case "apply_theme":
                return "Apply the previewed OpenChat theme to your app?";
            case "update_profile":
                return "Save profile changes to your OpenChat account?";
            case "update_ai_settings":
                return "Apply changes to your OpenChat AI settings?";
            case "manage_notification_settings":
                return "Update your OpenChat notification settings?";
            default:
                return "Confirm executing action '" + toolName + "'?";
        }
    }

    private void auditAllowed(
            @NonNull String userId,
            @NonNull String toolName,
            @NonNull AIPermissionCategory cat,
            @NonNull String summary
    ) {
        auditLogger.log(userId, "TOOL_EXECUTED", toolName, cat.storageKey, AIAuditLogger.OUTCOME_ALLOWED, summary, null);
    }

    @Nullable
    private static String optNullIfEmpty(@NonNull JSONObject obj, @NonNull String key) {
        if (!obj.has(key)) return null;
        String val = obj.optString(key, "").trim();
        return val.isEmpty() ? null : val;
    }
}
