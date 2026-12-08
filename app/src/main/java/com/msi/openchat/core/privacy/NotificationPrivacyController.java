package com.msi.openchat.core.privacy;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.R;

/**
 * Controls local notification content redaction, lock-screen visibility, and inline reply gating
 * without modifying any notification channel IDs, sounds, ringtones, vibrations, or mandatory
 * incoming call alerts.
 *
 * <p><strong>Android FCM background limitation:</strong> OpenChat can redact notifications generated
 * locally or received inside {@code FirebaseMessagingService.onMessageReceived()} via FCM
 * {@code data}-only payloads. If a remote backend sends an FCM {@code notification} payload while
 * the app is backgrounded or terminated, Android's system tray renders {@code notification.title}
 * and {@code notification.body} directly without invoking app code; client-side redaction cannot
 * intercept those background display payloads unless the sender switches to {@code data}-only messages.</p>
 */
public final class NotificationPrivacyController {

    public enum Category {
        DIRECT_MESSAGE,
        GROUP_MESSAGE,
        SOCIAL,
        MISSED_CALL,
        /** Mandatory real-time incoming calls: alerting is never suppressed or downgraded. */
        INCOMING_CALL
    }

    /**
     * Immutable output produced by {@link #resolve} for building a notification and its optional
     * lock-screen {@code publicVersion}.
     */
    public static final class RedactedNotification {
        @NonNull public final String title;
        @NonNull public final String body;
        @NonNull public final String publicTitle;
        @NonNull public final String publicBody;
        public final int visibility;
        public final boolean allowDirectReply;
        public final boolean allowQuickActions;
        public final boolean redacted;
        @NonNull public final PrivacyConfig.NotificationPrivacyMode effectiveMode;

        public RedactedNotification(
                @NonNull String title,
                @NonNull String body,
                @NonNull String publicTitle,
                @NonNull String publicBody,
                int visibility,
                boolean allowDirectReply,
                boolean allowQuickActions,
                boolean redacted,
                @NonNull PrivacyConfig.NotificationPrivacyMode effectiveMode
        ) {
            this.title = title;
            this.body = body;
            this.publicTitle = publicTitle;
            this.publicBody = publicBody;
            this.visibility = visibility;
            this.allowDirectReply = allowDirectReply;
            this.allowQuickActions = allowQuickActions;
            this.redacted = redacted;
            this.effectiveMode = effectiveMode;
        }
    }

    private NotificationPrivacyController() {}

    /**
     * Resolves display strings, lock-screen visibility, and quick-action permissions using the
     * persisted local {@link PrivacyConfig}.
     */
    @NonNull
    public static RedactedNotification resolve(
            @NonNull Context context,
            @NonNull Category category,
            @Nullable String conversationId,
            @NonNull String rawTitle,
            @NonNull String rawBody
    ) {
        PrivacyConfig config = PrivacyRepository.getInstance(context).getConfig();
        return resolve(context, config, category, conversationId, rawTitle, rawBody);
    }

    /**
     * Pure deterministic redaction resolver suitable for direct unit testing.
     */
    @NonNull
    public static RedactedNotification resolve(
            @NonNull Context context,
            @NonNull PrivacyConfig config,
            @NonNull Category category,
            @Nullable String conversationId,
            @NonNull String rawTitle,
            @NonNull String rawBody
    ) {
        String appName = safeString(context, R.string.app_name, "OpenChat");
        String genericTitle = safeString(context, R.string.privacy_notif_generic_title, "OpenChat");
        String genericBody = safeString(context, R.string.privacy_notif_generic_body, "New notification");
        String hiddenMessageBody = safeString(context, R.string.privacy_notif_new_message_hidden, "New message");
        String lockedChatBody = safeString(context, R.string.privacy_notif_locked_chat_body, "New private message");
        String groupHiddenBody = safeString(context, R.string.privacy_notif_group_hidden, "New group message");
        String socialHiddenBody = safeString(context, R.string.privacy_notif_social_hidden, "New activity");
        String missedCallHiddenBody = safeString(context, R.string.privacy_notif_missed_call_hidden, "Missed call");

        // Mandatory incoming call alert: preserve alertability and answer/decline actions always.
        if (category == Category.INCOMING_CALL) {
            String callPublicBody = safeString(context, R.string.privacy_notif_incoming_call_private, "Incoming call");
            int callVisibility = config.hideLockScreenContent
                    ? NotificationCompat.VISIBILITY_PRIVATE
                    : NotificationCompat.VISIBILITY_PUBLIC;
            return new RedactedNotification(
                    rawTitle,
                    rawBody,
                    appName,
                    callPublicBody,
                    callVisibility,
                    false,
                    true,
                    false,
                    PrivacyConfig.NotificationPrivacyMode.SHOW_FULL
            );
        }

        boolean isProtectedChat = conversationId != null
                && !conversationId.trim().isEmpty()
                && (config.lockedConversationIds.contains(conversationId)
                || config.hiddenConversationIds.contains(conversationId));

        // 1. Start from per-category configured mode
        PrivacyConfig.NotificationPrivacyMode mode = modeForCategory(config, category);

        // 2. Apply stricter global privacy toggles
        if (config.hideSenderInfo && config.hideMessagePreview) {
            mode = strictest(mode, PrivacyConfig.NotificationPrivacyMode.GENERIC_PRIVATE);
        } else if (config.hideSenderInfo) {
            mode = strictest(mode, PrivacyConfig.NotificationPrivacyMode.HIDE_CONTENT);
        } else if (config.hideMessagePreview || config.disableSensitivePreviews) {
            mode = strictest(mode, PrivacyConfig.NotificationPrivacyMode.SENDER_ONLY);
        }

        // 3. Enforce mandatory redaction for locally locked/hidden conversations when enabled
        if (isProtectedChat && config.redactLockedChatNotifications) {
            boolean isHidden = config.hiddenConversationIds.contains(conversationId);
            mode = strictest(mode, isHidden
                    ? PrivacyConfig.NotificationPrivacyMode.GENERIC_PRIVATE
                    : PrivacyConfig.NotificationPrivacyMode.HIDE_CONTENT);
        }

        String categoryHiddenBody;
        switch (category) {
            case GROUP_MESSAGE:
                categoryHiddenBody = isProtectedChat ? lockedChatBody : groupHiddenBody;
                break;
            case SOCIAL:
                categoryHiddenBody = socialHiddenBody;
                break;
            case MISSED_CALL:
                categoryHiddenBody = missedCallHiddenBody;
                break;
            case DIRECT_MESSAGE:
            default:
                categoryHiddenBody = isProtectedChat ? lockedChatBody : hiddenMessageBody;
                break;
        }

        String resolvedTitle;
        String resolvedBody;
        boolean redacted;
        switch (mode) {
            case SHOW_FULL:
                resolvedTitle = rawTitle;
                resolvedBody = rawBody;
                redacted = false;
                break;
            case SENDER_ONLY:
                resolvedTitle = rawTitle;
                resolvedBody = categoryHiddenBody;
                redacted = true;
                break;
            case HIDE_CONTENT:
                resolvedTitle = appName;
                resolvedBody = categoryHiddenBody;
                redacted = true;
                break;
            case GENERIC_PRIVATE:
            default:
                resolvedTitle = genericTitle;
                resolvedBody = genericBody;
                redacted = true;
                break;
        }

        String publicTitle = genericTitle;
        String publicBody = (mode == PrivacyConfig.NotificationPrivacyMode.GENERIC_PRIVATE)
                ? genericBody
                : categoryHiddenBody;

        boolean privateOnLockScreen = config.hideLockScreenContent
                || config.disableSensitivePreviews
                || (isProtectedChat && config.redactLockedChatNotifications)
                || redacted;

        int visibility = privateOnLockScreen
                ? NotificationCompat.VISIBILITY_PRIVATE
                : NotificationCompat.VISIBILITY_PUBLIC;

        // Suppress inline Direct Reply whenever content/sender is redacted or chat is locked/hidden
        boolean allowDirectReply = !redacted && !isProtectedChat && !config.disableSensitivePreviews;
        boolean allowQuickActions = !redacted && !isProtectedChat;

        return new RedactedNotification(
                resolvedTitle,
                resolvedBody,
                publicTitle,
                publicBody,
                visibility,
                allowDirectReply,
                allowQuickActions,
                redacted,
                mode
        );
    }

    @NonNull
    public static PrivacyConfig.NotificationPrivacyMode modeForCategory(
            @NonNull PrivacyConfig config,
            @NonNull Category category
    ) {
        switch (category) {
            case GROUP_MESSAGE:
                return config.groupPrivacyMode;
            case SOCIAL:
                return config.socialPrivacyMode;
            case MISSED_CALL:
                return config.missedCallPrivacyMode;
            case DIRECT_MESSAGE:
            default:
                return config.messagePrivacyMode;
        }
    }

    @NonNull
    private static PrivacyConfig.NotificationPrivacyMode strictest(
            @NonNull PrivacyConfig.NotificationPrivacyMode a,
            @NonNull PrivacyConfig.NotificationPrivacyMode b
    ) {
        return rank(b) > rank(a) ? b : a;
    }

    private static int rank(@NonNull PrivacyConfig.NotificationPrivacyMode mode) {
        switch (mode) {
            case SHOW_FULL:
                return 0;
            case SENDER_ONLY:
                return 1;
            case HIDE_CONTENT:
                return 2;
            case GENERIC_PRIVATE:
            default:
                return 3;
        }
    }

    @NonNull
    private static String safeString(@NonNull Context context, int resId, @NonNull String fallback) {
        try {
            return context.getString(resId);
        } catch (Exception e) {
            return fallback;
        }
    }
}
