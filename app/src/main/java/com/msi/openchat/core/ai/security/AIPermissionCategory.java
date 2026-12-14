package com.msi.openchat.core.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 10 granular user-controlled AI permission categories.
 * The AI engine may NEVER self-grant or escalate any of these categories.
 */
public enum AIPermissionCategory {
    READ_PROFILE("read_profile", "Read User Profile", "Allow AI to view your display name, handle, bio, and status.", true, false),
    EDIT_PROFILE("edit_profile", "Edit User Profile", "Allow AI to propose/apply updates to your profile info (requires confirmation).", false, true),
    SEARCH_FRIENDS("search_friends", "Search Friends & Users", "Allow AI to look up friends or search OpenChat users.", true, false),
    SEND_FRIEND_REQUESTS("send_friend_requests", "Send Friend Requests", "Allow AI to send friend requests on your behalf (requires confirmation).", false, true),
    READ_MESSAGES("read_messages", "Read Chat History", "Allow AI to read specific requested chats for summaries or replies.", true, false),
    SEND_MESSAGES("send_messages", "Send Chat Messages", "Allow AI to send chat messages after explicit recipient confirmation.", false, true),
    INITIATE_CALLS("initiate_calls", "Initiate Audio/Video Calls", "Allow AI to start voice or video calls after confirmation.", false, true),
    MANAGE_THEME("manage_theme", "Customize App Theme", "Allow AI to analyze, preview, or apply OpenChat theme changes.", true, true),
    MANAGE_SETTINGS("manage_settings", "Manage AI & Notification Settings", "Allow AI to inspect or update app/AI settings (requires confirmation).", false, true),
    RUN_AUTOMATIONS("run_automations", "Run AI Automations", "Allow authorized rule-based AI workflows to run.", false, true),
    WEB_ACCESS("web_access", "Global Web Search & Reader", "Allow Global AI to search the public web and read public webpages when Global AI mode is active.", true, false);

    @NonNull public final String storageKey;
    @NonNull public final String title;
    @NonNull public final String description;
    public final boolean defaultGranted;
    public final boolean defaultRequireConfirmation;

    AIPermissionCategory(
            @NonNull String storageKey,
            @NonNull String title,
            @NonNull String description,
            boolean defaultGranted,
            boolean defaultRequireConfirmation
    ) {
        this.storageKey = storageKey;
        this.title = title;
        this.description = description;
        this.defaultGranted = defaultGranted;
        this.defaultRequireConfirmation = defaultRequireConfirmation;
    }

    @Nullable
    public static AIPermissionCategory fromKey(@Nullable String key) {
        if (key == null) return null;
        for (AIPermissionCategory cat : values()) {
            if (cat.storageKey.equalsIgnoreCase(key.trim())) {
                return cat;
            }
        }
        return null;
    }
}
