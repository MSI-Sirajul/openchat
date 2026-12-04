package com.msi.openchat.core.notification;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import com.example.R;
import com.msi.openchat.core.common.Constants;

/**
 * Single authoritative creator and maintainer of OpenChat's Android NotificationChannels.
 *
 * Channels are configured without hardcoded competing system sounds/vibrations where OpenChat's
 * SoundManager & VibrationManager deliver custom-volume and pattern-selected alerts so there is
 * zero double playback, while respecting OS importance, badges, and lock-screen privacy.
 */
public final class NotificationChannelHelper {

    private static final String TAG = "OpenChat_Channels";

    private NotificationChannelHelper() {}

    public static void ensureAllChannels(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        NotificationConfig config = NotificationRepository.getInstance(context).getConfig();
        boolean showBadges = config.notificationBadgesEnabled;
        int lockVis = config.hideLockScreenContent
                ? NotificationCompat.VISIBILITY_PRIVATE
                : NotificationCompat.VISIBILITY_PUBLIC;

        // 1. Incoming Audio Calls (High importance heads-up + full-screen intent; ringtone & vibration managed by SoundManager/VibrationManager)
        createOrUpdate(manager, Constants.CHANNEL_INCOMING_CALLS,
                context.getString(R.string.notif_channel_incoming_voice),
                context.getString(R.string.notif_channel_incoming_voice_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 2. Incoming Video Calls
        createOrUpdate(manager, Constants.CHANNEL_INCOMING_VIDEO_CALLS,
                context.getString(R.string.notif_channel_incoming_video),
                context.getString(R.string.notif_channel_incoming_video_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 3. Active Audio & Video Calls (Ongoing foreground notification, silent)
        createOrUpdate(manager, Constants.CHANNEL_ACTIVE_CALLS,
                context.getString(R.string.notif_channel_active_call),
                context.getString(R.string.notif_channel_active_call_desc),
                NotificationManager.IMPORTANCE_LOW,
                false,
                NotificationCompat.VISIBILITY_PUBLIC);

        createOrUpdate(manager, Constants.CHANNEL_ACTIVE_VIDEO_CALLS,
                context.getString(R.string.notif_channel_ongoing_video),
                context.getString(R.string.notif_channel_ongoing_video_desc),
                NotificationManager.IMPORTANCE_LOW,
                false,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 4. Direct Messages
        createOrUpdate(manager, Constants.CHANNEL_MESSAGES,
                context.getString(R.string.notif_channel_messages),
                context.getString(R.string.notif_channel_messages_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        // 5. Group Messages
        createOrUpdate(manager, Constants.CHANNEL_GROUP_MESSAGES,
                context.getString(R.string.notif_channel_group_messages),
                context.getString(R.string.notif_channel_group_messages_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        // 6. Friend Requests, Friend Accepted, New Friend Added
        createOrUpdate(manager, Constants.CHANNEL_FRIEND_REQUESTS,
                context.getString(R.string.notif_channel_friend_requests),
                context.getString(R.string.notif_channel_friend_requests_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_FRIEND_ACCEPTED,
                context.getString(R.string.notif_channel_friend_accepted),
                context.getString(R.string.notif_channel_friend_accepted_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_FRIENDS,
                context.getString(R.string.notif_channel_friend_updates),
                context.getString(R.string.notif_channel_friend_updates_desc),
                NotificationManager.IMPORTANCE_DEFAULT,
                showBadges,
                lockVis);

        // 7. Missed Audio & Video Calls
        createOrUpdate(manager, Constants.CHANNEL_MISSED_CALLS,
                context.getString(R.string.notif_channel_missed_calls),
                context.getString(R.string.notif_channel_missed_calls_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_MISSED_VIDEO_CALLS,
                context.getString(R.string.notif_channel_missed_video_calls),
                context.getString(R.string.notif_channel_missed_video_calls_desc),
                NotificationManager.IMPORTANCE_HIGH,
                showBadges,
                lockVis);

        // 8. Announcements & App Updates
        createOrUpdate(manager, Constants.CHANNEL_ANNOUNCEMENTS,
                context.getString(R.string.notif_channel_announcements),
                context.getString(R.string.notif_channel_announcements_desc),
                NotificationManager.IMPORTANCE_DEFAULT,
                showBadges,
                lockVis);

        createOrUpdate(manager, Constants.CHANNEL_APP_UPDATES,
                context.getString(R.string.notif_channel_app_updates),
                context.getString(R.string.notif_channel_app_updates_desc),
                NotificationManager.IMPORTANCE_DEFAULT,
                showBadges,
                lockVis);

        // 9. Critical Security & Account Alerts
        createOrUpdate(manager, Constants.CHANNEL_SECURITY_ALERTS,
                context.getString(R.string.notif_channel_security_alerts),
                context.getString(R.string.notif_channel_security_alerts_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        createOrUpdate(manager, Constants.CHANNEL_IMPORTANT_ACCOUNT,
                context.getString(R.string.notif_channel_important_account),
                context.getString(R.string.notif_channel_important_account_desc),
                NotificationManager.IMPORTANCE_HIGH,
                true,
                NotificationCompat.VISIBILITY_PUBLIC);

        // 10. Network Stability & Background Sync
        createOrUpdate(manager, Constants.CHANNEL_NETWORK,
                context.getString(R.string.notif_channel_connection),
                context.getString(R.string.notif_channel_connection_desc),
                NotificationManager.IMPORTANCE_LOW,
                false,
                NotificationCompat.VISIBILITY_PUBLIC);

        createOrUpdate(manager, Constants.CHANNEL_SYNC_PERSISTENT,
                context.getString(R.string.notif_channel_sync_name),
                context.getString(R.string.notif_channel_sync_desc),
                NotificationManager.IMPORTANCE_MIN,
                false,
                NotificationCompat.VISIBILITY_SECRET);

        Log.d(TAG, "Ensured all OpenChat notification channels.");
    }

    private static void createOrUpdate(
            @NonNull NotificationManager manager,
            @NonNull String channelId,
            @NonNull String name,
            @NonNull String description,
            int importance,
            boolean showBadge,
            int lockscreenVisibility
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(channelId, name, importance);
        channel.setDescription(description);
        channel.setShowBadge(showBadge);
        channel.setLockscreenVisibility(lockscreenVisibility);
        // Disable channel-owned sound/vibration so SoundManager & VibrationManager
        // own custom sound selection, in-app volume scaling, patterns, and quiet-hours suppression
        // without double playback.
        channel.setSound(null, null);
        channel.enableVibration(false);
        manager.createNotificationChannel(channel);
    }
}
