package com.msi.openchat.core.notification;

import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.R;
import com.msi.openchat.core.common.Constants;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Single authoritative creator and maintainer of OpenChat's Android NotificationChannels.
 *
 * <p>All active channels use fresh {@code _v2} identifiers created with silent OS defaults
 * ({@code setSound(null, null)}, {@code enableVibration(false)}, {@code setVibrationPattern(null)})
 * so earlier installs with cached OS ringtone/notification sounds never cause double playback.
 * Legacy v1, duplicate, and Firebase fallback channels are explicitly removed.</p>
 *
 * <p>If a user later configures a custom sound or vibration directly inside Android OS
 * Notification Channel settings, {@link #hasSystemChannelSound(Context, String)} and
 * {@link #hasSystemChannelVibration(Context, String)} detect it so {@link SoundManager} and
 * {@link VibrationManager} stand down and only a single sound/vibration plays.</p>
 *
 * <p>For backend connection status, ONLY two channels exist:
 * <ul>
 *     <li>{@link Constants#CHANNEL_NETWORK} — Reconnecting (brief, auto-hiding)</li>
 *     <li>{@link Constants#CHANNEL_SYNC_PERSISTENT} — Syncing (brief, auto-hiding)</li>
 * </ul></p>
 */
public final class NotificationChannelHelper {

    private static final String TAG = "OpenChat_Channels";

    public static final String GROUP_CALLS = "openchat_group_calls";
    public static final String GROUP_MESSAGES = "openchat_group_messages";
    public static final String GROUP_SOCIAL = "openchat_group_social";
    public static final String GROUP_ACCOUNT = "openchat_group_account";
    public static final String GROUP_SYSTEM = "openchat_group_system";

    /** Authoritative set of active OpenChat NotificationChannel IDs. */
    public static final Set<String> ACTIVE_CHANNEL_IDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            Constants.CHANNEL_INCOMING_CALLS,
            Constants.CHANNEL_INCOMING_VIDEO_CALLS,
            Constants.CHANNEL_ACTIVE_CALLS,
            Constants.CHANNEL_ACTIVE_VIDEO_CALLS,
            Constants.CHANNEL_MISSED_CALLS,
            Constants.CHANNEL_MISSED_VIDEO_CALLS,
            Constants.CHANNEL_MESSAGES,
            Constants.CHANNEL_GROUP_MESSAGES,
            Constants.CHANNEL_FRIENDS,
            Constants.CHANNEL_FRIEND_REQUESTS,
            Constants.CHANNEL_FRIEND_ACCEPTED,
            Constants.CHANNEL_ANNOUNCEMENTS,
            Constants.CHANNEL_APP_UPDATES,
            Constants.CHANNEL_SECURITY_ALERTS,
            Constants.CHANNEL_IMPORTANT_ACCOUNT,
            Constants.CHANNEL_NETWORK,
            Constants.CHANNEL_SYNC_PERSISTENT
    )));

    /** Explicit legacy v1 and default fallback channel IDs to remove on startup/refresh. */
    private static final String[] LEGACY_CHANNEL_IDS = new String[]{
            "openchat_incoming_calls",
            "video_call_incoming",
            "openchat_active_calls",
            "video_call_ongoing",
            "openchat_missed_calls",
            "openchat_missed_video_calls",
            "openchat_messages",
            "openchat_group_messages",
            "openchat_calls",
            "openchat_calls_v2",
            "openchat_friends",
            "openchat_friend_requests",
            "openchat_friend_accepted",
            "openchat_announcements",
            "openchat_app_updates",
            "openchat_security_alerts",
            "openchat_important_account",
            "openchat_network",
            "openchat_sync_persistent",
            "openchat_sync",
            "openchat_connection",
            "openchat_keep_alive",
            "fcm_fallback_notification_channel"
    };

    private NotificationChannelHelper() {}

    public static void ensureAllChannels(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        removeLegacyAndStaleChannels(manager);
        ensureChannelGroups(context, manager);

        NotificationConfig config = NotificationRepository.getInstance(context).getConfig();
        boolean showBadges = config.notificationBadgesEnabled;
        int lockVis = config.hideLockScreenContent
                ? NotificationCompat.VISIBILITY_PRIVATE
                : NotificationCompat.VISIBILITY_PUBLIC;

        // 1. Incoming Audio Calls (High importance heads-up + full-screen intent; ringtone & vibration managed by SoundManager/VibrationManager)
        createOrUpdate(manager, Constants.CHANNEL_INCOMING_CALLS,
                GROUP_CALLS,
                context.getString(R.string.notif_channel_incoming_voice),
                context.getString(R.string.notif_channel_incoming_voice_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 2. Incoming Video Calls
        createOrUpdate(manager, Constants.CHANNEL_INCOMING_VIDEO_CALLS,
                GROUP_CALLS,
                context.getString(R.string.notif_channel_incoming_video),
                context.getString(R.string.notif_channel_incoming_video_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 3. Active Audio & Video Calls (Ongoing foreground notification, silent)
        createOrUpdate(manager, Constants.CHANNEL_ACTIVE_CALLS,
                GROUP_CALLS,
                context.getString(R.string.notif_channel_active_call),
                context.getString(R.string.notif_channel_active_call_desc),
                NotificationManager.IMPORTANCE_LOW,
                false,
                NotificationCompat.VISIBILITY_PUBLIC);

        createOrUpdate(manager, Constants.CHANNEL_ACTIVE_VIDEO_CALLS,
                GROUP_CALLS,
                context.getString(R.string.notif_channel_ongoing_video),
                context.getString(R.string.notif_channel_ongoing_video_desc),
                NotificationManager.IMPORTANCE_LOW,
                false,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 4. Direct Messages
        createOrUpdate(manager, Constants.CHANNEL_MESSAGES,
                GROUP_MESSAGES,
                context.getString(R.string.notif_channel_messages),
                context.getString(R.string.notif_channel_messages_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        // 5. Group Messages
        createOrUpdate(manager, Constants.CHANNEL_GROUP_MESSAGES,
                GROUP_MESSAGES,
                context.getString(R.string.notif_channel_group_messages),
                context.getString(R.string.notif_channel_group_messages_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        // 6. Friend Requests, Friend Accepted, New Friend Added
        createOrUpdate(manager, Constants.CHANNEL_FRIEND_REQUESTS,
                GROUP_SOCIAL,
                context.getString(R.string.notif_channel_friend_requests),
                context.getString(R.string.notif_channel_friend_requests_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_FRIEND_ACCEPTED,
                GROUP_SOCIAL,
                context.getString(R.string.notif_channel_friend_accepted),
                context.getString(R.string.notif_channel_friend_accepted_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_FRIENDS,
                GROUP_SOCIAL,
                context.getString(R.string.notif_channel_friend_updates),
                context.getString(R.string.notif_channel_friend_updates_desc),
                NotificationManager.IMPORTANCE_DEFAULT,
                showBadges,
                lockVis);

        // 7. Missed Audio & Video Calls
        createOrUpdate(manager, Constants.CHANNEL_MISSED_CALLS,
                GROUP_CALLS,
                context.getString(R.string.notif_channel_missed_calls),
                context.getString(R.string.notif_channel_missed_calls_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_MISSED_VIDEO_CALLS,
                GROUP_CALLS,
                context.getString(R.string.notif_channel_missed_video_calls),
                context.getString(R.string.notif_channel_missed_video_calls_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        // 8. Announcements & App Updates
        createOrUpdate(manager, Constants.CHANNEL_ANNOUNCEMENTS,
                GROUP_ACCOUNT,
                context.getString(R.string.notif_channel_announcements),
                context.getString(R.string.notif_channel_announcements_desc),
                NotificationManager.IMPORTANCE_DEFAULT,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_APP_UPDATES,
                GROUP_ACCOUNT,
                context.getString(R.string.notif_channel_app_updates),
                context.getString(R.string.notif_channel_app_updates_desc),
                NotificationManager.IMPORTANCE_DEFAULT,
                showBadges,
                lockVis);

        // 9. Critical Security & Account Alerts
        createOrUpdate(manager, Constants.CHANNEL_SECURITY_ALERTS,
                GROUP_ACCOUNT,
                context.getString(R.string.notif_channel_security_alerts),
                context.getString(R.string.notif_channel_security_alerts_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        createOrUpdate(manager, Constants.CHANNEL_IMPORTANT_ACCOUNT,
                GROUP_ACCOUNT,
                context.getString(R.string.notif_channel_important_account),
                context.getString(R.string.notif_channel_important_account_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 10. Backend Connection Status — strictly TWO silent auto-hiding channels: Reconnecting & Syncing
        createOrUpdate(manager, Constants.CHANNEL_NETWORK,
                GROUP_SYSTEM,
                context.getString(R.string.notif_channel_connection),
                context.getString(R.string.notif_channel_connection_desc),
                NotificationManager.IMPORTANCE_LOW,
                false,
                NotificationCompat.VISIBILITY_PUBLIC);

        createOrUpdate(manager, Constants.CHANNEL_SYNC_PERSISTENT,
                GROUP_SYSTEM,
                context.getString(R.string.notif_channel_sync_name),
                context.getString(R.string.notif_channel_sync_desc),
                NotificationManager.IMPORTANCE_LOW,
                false,
                NotificationCompat.VISIBILITY_PUBLIC);

        Log.d(TAG, "Ensured all OpenChat v2 silent notification channels.");
    }

    /**
     * Returns {@code true} if Android OS itself will play a sound for {@code channelId}
     * (e.g., because the user manually picked a ringtone/sound inside OS Notification Channel settings).
     * When {@code true}, {@link SoundManager} must skip playing a duplicate in-app sound.
     */
    public static boolean hasSystemChannelSound(@NonNull Context context, @Nullable String channelId) {
        if (channelId == null || channelId.trim().isEmpty()) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        try {
            NotificationManager manager = (NotificationManager) context.getApplicationContext()
                    .getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return false;
            NotificationChannel channel = manager.getNotificationChannel(channelId);
            if (channel == null) return false;
            if (channel.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return false;
            Uri sound = channel.getSound();
            return sound != null && !Uri.EMPTY.equals(sound) && !sound.toString().trim().isEmpty();
        } catch (Exception e) {
            Log.w(TAG, "Unable to inspect system channel sound for " + channelId + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Returns {@code true} if Android OS itself will vibrate for {@code channelId}
     * (e.g., because the user enabled vibration inside OS Notification Channel settings).
     * When {@code true}, {@link VibrationManager} must skip triggering a duplicate in-app vibration.
     */
    public static boolean hasSystemChannelVibration(@NonNull Context context, @Nullable String channelId) {
        if (channelId == null || channelId.trim().isEmpty()) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        try {
            NotificationManager manager = (NotificationManager) context.getApplicationContext()
                    .getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return false;
            NotificationChannel channel = manager.getNotificationChannel(channelId);
            if (channel == null) return false;
            if (channel.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return false;
            return channel.shouldVibrate();
        } catch (Exception e) {
            Log.w(TAG, "Unable to inspect system channel vibration for " + channelId + ": " + e.getMessage());
            return false;
        }
    }

    private static void removeLegacyAndStaleChannels(@NonNull NotificationManager manager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        for (String legacyId : LEGACY_CHANNEL_IDS) {
            try {
                if (manager.getNotificationChannel(legacyId) != null) {
                    manager.deleteNotificationChannel(legacyId);
                }
            } catch (Exception ignored) {
            }
        }
        try {
            List<NotificationChannel> existing = manager.getNotificationChannels();
            if (existing == null) return;
            for (NotificationChannel ch : existing) {
                if (ch == null || ch.getId() == null) continue;
                String id = ch.getId();
                if (ACTIVE_CHANNEL_IDS.contains(id)) continue;
                if (id.startsWith("openchat_")
                        || id.startsWith("video_call_")
                        || "fcm_fallback_notification_channel".equals(id)) {
                    try {
                        manager.deleteNotificationChannel(id);
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void ensureChannelGroups(
            @NonNull Context context,
            @NonNull NotificationManager manager
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            manager.createNotificationChannelGroups(Arrays.asList(
                    new NotificationChannelGroup(GROUP_CALLS, context.getString(R.string.notif_group_calls)),
                    new NotificationChannelGroup(GROUP_MESSAGES, context.getString(R.string.notif_group_messages)),
                    new NotificationChannelGroup(GROUP_SOCIAL, context.getString(R.string.notif_group_social)),
                    new NotificationChannelGroup(GROUP_ACCOUNT, context.getString(R.string.notif_group_account)),
                    new NotificationChannelGroup(GROUP_SYSTEM, context.getString(R.string.notif_group_system))
            ));
        } catch (Exception e) {
            Log.w(TAG, "Unable to create notification channel groups: " + e.getMessage());
        }
    }

    private static void createOrUpdate(
            @NonNull NotificationManager manager,
            @NonNull String channelId,
            @NonNull String groupId,
            @NonNull String name,
            @NonNull String description,
            int importance,
            boolean showBadge,
            int lockscreenVisibility
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(channelId, name, importance);
        channel.setGroup(groupId);
        channel.setDescription(description);
        channel.setShowBadge(showBadge);
        channel.setLockscreenVisibility(lockscreenVisibility);
        // Disable channel-owned sound/vibration so SoundManager & VibrationManager
        // own custom sound selection, in-app volume scaling, patterns, and quiet-hours suppression
        // without double playback.
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setVibrationPattern(null);
        manager.createNotificationChannel(channel);
    }
}
