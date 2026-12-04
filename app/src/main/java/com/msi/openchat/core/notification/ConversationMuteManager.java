package com.msi.openchat.core.notification;

import android.content.Context;

import androidx.annotation.NonNull;

import com.example.R;

import java.util.Map;

/**
 * Manages temporary and permanent per-conversation mute states stored locally
 * without altering chat history or remote Firebase conversation documents.
 */
public final class ConversationMuteManager {

    public enum MuteDuration {
        ONE_HOUR(60L * 60L * 1000L, R.string.notif_mute_1_hour),
        EIGHT_HOURS(8L * 60L * 60L * 1000L, R.string.notif_mute_8_hours),
        TWENTY_FOUR_HOURS(24L * 60L * 60L * 1000L, R.string.notif_mute_24_hours),
        SEVEN_DAYS(7L * 24L * 60L * 60L * 1000L, R.string.notif_mute_7_days),
        ALWAYS(NotificationConfig.PERMANENT_MUTE, R.string.notif_mute_always);

        public final long durationMs;
        public final int labelRes;

        MuteDuration(long durationMs, int labelRes) {
            this.durationMs = durationMs;
            this.labelRes = labelRes;
        }
    }

    private ConversationMuteManager() {}

    public static void muteConversation(
            @NonNull Context context,
            @NonNull String conversationId,
            @NonNull MuteDuration duration
    ) {
        muteConversationUntil(context, conversationId, duration, System.currentTimeMillis());
    }

    public static void muteConversationUntil(
            @NonNull Context context,
            @NonNull String conversationId,
            @NonNull MuteDuration duration,
            long nowMs
    ) {
        if (conversationId.trim().isEmpty()) return;
        long target = (duration == MuteDuration.ALWAYS)
                ? NotificationConfig.PERMANENT_MUTE
                : nowMs + duration.durationMs;
        NotificationRepository.getInstance(context).update(cfg ->
                cfg.toBuilder().putConversationMute(conversationId, target).build()
        );
    }

    public static void unmuteConversation(@NonNull Context context, @NonNull String conversationId) {
        if (conversationId.trim().isEmpty()) return;
        NotificationRepository.getInstance(context).update(cfg ->
                cfg.toBuilder().removeConversationMute(conversationId).build()
        );
    }

    public static boolean isMuted(@NonNull Context context, @NonNull String conversationId) {
        return isMutedAt(context, conversationId, System.currentTimeMillis());
    }

    public static boolean isMutedAt(@NonNull Context context, @NonNull String conversationId, long nowMs) {
        if (conversationId.trim().isEmpty()) return false;
        NotificationConfig config = NotificationRepository.getInstance(context).getConfig();
        Long muteUntil = config.getConversationMutes().get(conversationId);
        if (muteUntil == null || muteUntil == 0L) {
            return false;
        }
        if (muteUntil == NotificationConfig.PERMANENT_MUTE) {
            return true;
        }
        if (nowMs >= muteUntil) {
            // Expired temporary mute — purge cleanly
            NotificationRepository.getInstance(context).update(cfg -> {
                Long latest = cfg.getConversationMutes().get(conversationId);
                if (latest != null && latest > 0L && nowMs >= latest) {
                    return cfg.toBuilder().removeConversationMute(conversationId).build();
                }
                return cfg;
            });
            return false;
        }
        return true;
    }

    public static long getMuteUntilEpochMs(@NonNull Context context, @NonNull String conversationId) {
        if (conversationId.trim().isEmpty()) return 0L;
        if (!isMuted(context, conversationId)) return 0L;
        Long val = NotificationRepository.getInstance(context).getConfig().getConversationMutes().get(conversationId);
        return val != null ? val : 0L;
    }

    public static int getActiveMutedCount(@NonNull Context context) {
        return getActiveMutedCountAt(context, System.currentTimeMillis());
    }

    public static int getActiveMutedCountAt(@NonNull Context context, long nowMs) {
        Map<String, Long> mutes = NotificationRepository.getInstance(context).getConfig().getConversationMutes();
        int count = 0;
        for (Long val : mutes.values()) {
            if (val != null && (val == NotificationConfig.PERMANENT_MUTE || val > nowMs)) {
                count++;
            }
        }
        return count;
    }

    public static void unmuteAll(@NonNull Context context) {
        NotificationRepository.getInstance(context).update(cfg ->
                cfg.toBuilder().clearAllConversationMutes().build()
        );
    }
}
