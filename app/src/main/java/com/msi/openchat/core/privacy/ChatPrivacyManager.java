package com.msi.openchat.core.privacy;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local-only Chat Lock and Hidden Chats coordinator.
 *
 * <p><strong>Scope:</strong> Operates strictly on this device's UI, chat list filtering, search,
 * notification redaction, and local {@code SharedPreferences}. Never writes to or alters remote
 * Firebase Realtime Database nodes or deletes remote messages.</p>
 */
public final class ChatPrivacyManager {

    /**
     * In-memory set of conversation IDs that the user has authenticated for during the current
     * foreground session. Cleared automatically on backgrounding, screen-off, chat exit (when
     * {@code autoRelockChats} is enabled), logout, or process restart.
     */
    private static final Set<String> unlockedConversationIds = ConcurrentHashMap.newKeySet();

    private ChatPrivacyManager() {}

    public static boolean isLocked(@NonNull Context context, @Nullable String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return false;
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        return cfg.lockedConversationIds.contains(conversationId);
    }

    public static boolean isHidden(@NonNull Context context, @Nullable String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return false;
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        return cfg.hiddenConversationIds.contains(conversationId);
    }

    public static boolean isProtected(@NonNull Context context, @Nullable String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return false;
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        return cfg.lockedConversationIds.contains(conversationId)
                || cfg.hiddenConversationIds.contains(conversationId);
    }

    @NonNull
    public static Set<String> getLockedConversationIds(@NonNull Context context) {
        return PrivacyRepository.getInstance(context).getConfig().lockedConversationIds;
    }

    @NonNull
    public static Set<String> getHiddenConversationIds(@NonNull Context context) {
        return PrivacyRepository.getInstance(context).getConfig().hiddenConversationIds;
    }

    public static int getLockedCount(@NonNull Context context) {
        return PrivacyRepository.getInstance(context).getConfig().lockedConversationIds.size();
    }

    public static int getHiddenCount(@NonNull Context context) {
        return PrivacyRepository.getInstance(context).getConfig().hiddenConversationIds.size();
    }

    public static void setLocked(@NonNull Context context, @NonNull String conversationId, boolean locked) {
        if (conversationId.trim().isEmpty()) return;
        PrivacyRepository.getInstance(context).update(b -> {
            Set<String> next = new LinkedHashSet<>(b.lockedConversationIds);
            if (locked) {
                next.add(conversationId);
            } else {
                next.remove(conversationId);
            }
            b.lockedConversationIds = next;
        });
        if (locked) {
            unlockedConversationIds.remove(conversationId);
        }
    }

    public static boolean toggleLocked(@NonNull Context context, @NonNull String conversationId) {
        boolean nextState = !isLocked(context, conversationId);
        setLocked(context, conversationId, nextState);
        return nextState;
    }

    public static void setHidden(@NonNull Context context, @NonNull String conversationId, boolean hidden) {
        if (conversationId.trim().isEmpty()) return;
        PrivacyRepository.getInstance(context).update(b -> {
            Set<String> next = new LinkedHashSet<>(b.hiddenConversationIds);
            if (hidden) {
                next.add(conversationId);
            } else {
                next.remove(conversationId);
            }
            b.hiddenConversationIds = next;
        });
        if (hidden) {
            unlockedConversationIds.remove(conversationId);
        }
    }

    public static boolean toggleHidden(@NonNull Context context, @NonNull String conversationId) {
        boolean nextState = !isHidden(context, conversationId);
        setHidden(context, conversationId, nextState);
        return nextState;
    }

    /**
     * Returns {@code true} when opening {@code conversationId} must first prompt for local PIN
     * or biometric authentication.
     */
    public static boolean requiresAuthToOpen(@NonNull Context context, @Nullable String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return false;
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        boolean isProtected = cfg.lockedConversationIds.contains(conversationId)
                || cfg.hiddenConversationIds.contains(conversationId);
        if (!isProtected) return false;
        if (!cfg.chatAccessAuthEnabled) return false;
        if (!PrivacyPinManager.hasPinConfigured(context)) return false;
        return !unlockedConversationIds.contains(conversationId);
    }

    /**
     * Returns {@code true} when a conversation's snippet in the chat list should be redacted.
     */
    public static boolean shouldRedactPreview(@NonNull Context context, @Nullable String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return false;
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        if (!cfg.hideLockedChatPreviews) return false;
        boolean isProtected = cfg.lockedConversationIds.contains(conversationId)
                || cfg.hiddenConversationIds.contains(conversationId);
        return isProtected && !unlockedConversationIds.contains(conversationId);
    }

    /**
     * Marks a protected conversation temporarily unlocked in memory for the active foreground session.
     */
    public static void markUnlocked(@Nullable String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return;
        unlockedConversationIds.add(conversationId);
    }

    public static boolean isTemporarilyUnlocked(@Nullable String conversationId) {
        if (conversationId == null) return false;
        return unlockedConversationIds.contains(conversationId);
    }

    /**
     * Called when leaving a chat screen; re-locks the conversation immediately when
     * {@code autoRelockChats} is enabled.
     */
    public static void onChatClosed(@NonNull Context context, @Nullable String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return;
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        if (cfg.autoRelockChats) {
            unlockedConversationIds.remove(conversationId);
        }
    }

    public static void relockConversation(@Nullable String conversationId) {
        if (conversationId == null) return;
        unlockedConversationIds.remove(conversationId);
    }

    /**
     * Clears all temporarily unlocked conversation sessions immediately (e.g., on backgrounding,
     * screen-off, manual re-lock, security cache cleanup, or user logout).
     */
    public static void relockAllConversations() {
        unlockedConversationIds.clear();
    }

    @NonNull
    public static Set<String> getUnlockedSnapshot() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(unlockedConversationIds));
    }

    public static void clearAllProtectedChats(@NonNull Context context) {
        unlockedConversationIds.clear();
        PrivacyRepository.getInstance(context).update(b -> {
            b.lockedConversationIds = new LinkedHashSet<>();
            b.hiddenConversationIds = new LinkedHashSet<>();
        });
    }
}
