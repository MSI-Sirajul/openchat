package com.msi.openchat.core.ai.storage;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

/**
 * Lightweight per-user preferences for extended AI Studio options (Global AI media search toggles
 * and AI Animation controls) without altering Room schema migrations.
 */
public final class AIStudioPrefs {

    private static final String PREFS_NAME = "openchat_ai_studio_prefs";

    private final SharedPreferences prefs;

    public AIStudioPrefs(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @NonNull
    private static String userPrefix(@NonNull String userId) {
        String clean = userId.trim().replaceAll("[^a-zA-Z0-9_]", "_");
        return (clean.isEmpty() ? "guest" : clean) + "_";
    }

    public boolean isVideoSearchEnabled(@NonNull String userId) {
        return prefs.getBoolean(userPrefix(userId) + "video_search", true);
    }

    public void setVideoSearchEnabled(@NonNull String userId, boolean enabled) {
        prefs.edit().putBoolean(userPrefix(userId) + "video_search", enabled).apply();
    }

    public boolean isImageSearchEnabled(@NonNull String userId) {
        return prefs.getBoolean(userPrefix(userId) + "image_search", true);
    }

    public void setImageSearchEnabled(@NonNull String userId, boolean enabled) {
        prefs.edit().putBoolean(userPrefix(userId) + "image_search", enabled).apply();
    }

    public boolean isAudioSearchEnabled(@NonNull String userId) {
        return prefs.getBoolean(userPrefix(userId) + "audio_search", true);
    }

    public void setAudioSearchEnabled(@NonNull String userId, boolean enabled) {
        prefs.edit().putBoolean(userPrefix(userId) + "audio_search", enabled).apply();
    }

    @NonNull
    public String getAnimationStyle(@NonNull String userId) {
        return prefs.getString(userPrefix(userId) + "anim_style", "smooth");
    }

    public void setAnimationStyle(@NonNull String userId, @NonNull String style) {
        prefs.edit().putString(userPrefix(userId) + "anim_style", style).apply();
    }

    public boolean isTypingAnimationEnabled(@NonNull String userId) {
        return prefs.getBoolean(userPrefix(userId) + "anim_typing", true);
    }

    public void setTypingAnimationEnabled(@NonNull String userId, boolean enabled) {
        prefs.edit().putBoolean(userPrefix(userId) + "anim_typing", enabled).apply();
    }

    public boolean isMessageTransitionEnabled(@NonNull String userId) {
        return prefs.getBoolean(userPrefix(userId) + "anim_msg_transition", true);
    }

    public void setMessageTransitionEnabled(@NonNull String userId, boolean enabled) {
        prefs.edit().putBoolean(userPrefix(userId) + "anim_msg_transition", enabled).apply();
    }
}
