package com.msi.openchat.core.notification;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.MainActivity;
import com.example.R;
import com.msi.openchat.core.common.Constants;

/**
 * Central Notification Policy & Dispatch Coordinator for OpenChat.
 *
 * Enforces:
 * - Mandatory incoming call protection (cannot be silenced by categories or mutes)
 * - Critical alert protection (Security Alerts & Important Account Notifications bypass
 *   non-critical category/quiet-hours suppression)
 * - Per-conversation mute suppression
 * - Master + per-category sound & vibration controls
 * - Quiet Hours & System Do Not Disturb
 * - Lock screen privacy content redaction
 * - Connection alert debouncing & silent background sync visibility toggling
 */
public final class AppNotificationController {

    private static final String TAG = "OpenChat_NotifCtrl";

    public static final String GROUP_KEY_MESSAGES = "com.msi.openchat.GROUP_MESSAGES";
    public static final int SUMMARY_ID_MESSAGES = 1099;
    public static final int NOTIFICATION_ID_TEST = 9001;
    public static final int NOTIFICATION_ID_CONNECTION_EVENT = 2005;

    private static final Object CONN_LOCK = new Object();
    private static long lastReconnectAlertAtMs = 0L;
    private static long lastLostAlertAtMs = 0L;
    private static boolean hasObservedDisconnectedState = false;
    private static boolean initializedConnectionObserver = false;

    public static final class NotificationDecision {
        public final boolean shouldShowNotification;
        public final boolean shouldPlaySound;
        public final boolean shouldVibrate;
        public final boolean hideLockScreenContent;
        public final boolean showBadge;
        public final boolean useGrouping;
        @Nullable public final String suppressedReason;

        public NotificationDecision(
                boolean shouldShowNotification,
                boolean shouldPlaySound,
                boolean shouldVibrate,
                boolean hideLockScreenContent,
                boolean showBadge,
                boolean useGrouping,
                @Nullable String suppressedReason
        ) {
            this.shouldShowNotification = shouldShowNotification;
            this.shouldPlaySound = shouldPlaySound;
            this.shouldVibrate = shouldVibrate;
            this.hideLockScreenContent = hideLockScreenContent;
            this.showBadge = showBadge;
            this.useGrouping = useGrouping;
            this.suppressedReason = suppressedReason;
        }
    }

    public static final class TestNotificationResult {
        public final boolean posted;
        public final boolean playedSound;
        public final boolean vibrated;
        @Nullable public final String note;

        public TestNotificationResult(boolean posted, boolean playedSound, boolean vibrated, @Nullable String note) {
            this.posted = posted;
            this.playedSound = playedSound;
            this.vibrated = vibrated;
            this.note = note;
        }
    }

    private AppNotificationController() {}

    public static void initialize(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        NotificationRepository.getInstance(appCtx);
        NotificationChannelHelper.ensureAllChannels(appCtx);
        QuietHoursScheduler.scheduleNextTransition(appCtx);
    }

    @NonNull
    public static NotificationDecision evaluatePolicy(
            @NonNull Context context,
            @NonNull NotificationCategory category,
            @Nullable String conversationId
    ) {
        Context appCtx = context.getApplicationContext();
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();
        NotificationConfig.CategoryPreference pref = config.getCategoryPreference(category);

        // 1. Incoming Calls are ALWAYS mandatory and protected
        if (category.isMandatoryCall) {
            boolean ringerBlocksCallSound = config.respectDeviceRingerMode
                    && SoundManager.isDeviceRingerSilentOrVibrate(appCtx);
            return new NotificationDecision(
                    true,
                    config.callRingtoneEnabled && config.callRingtoneVolumePercent > 0 && !ringerBlocksCallSound,
                    config.callVibrationEnabled && !(config.respectDeviceRingerMode && SoundManager.isDeviceRingerSilentOnly(appCtx)),
                    false,
                    true,
                    false,
                    null
            );
        }

        // 2. Security Alerts & Important Account Notifications are critical
        if (category.isCritical) {
            boolean allowCriticalSound = pref.soundEnabled
                    && config.notificationVolumePercent > 0
                    && config.notificationSoundSource != SoundSourceType.SILENT;
            return new NotificationDecision(
                    true,
                    allowCriticalSound,
                    pref.vibrationEnabled,
                    false,
                    true,
                    false,
                    null
            );
        }

        // 3. Per-conversation mute suppression for direct/group messages
        if ((category == NotificationCategory.INCOMING_MESSAGES || category == NotificationCategory.GROUP_MESSAGES)
                && conversationId != null && !conversationId.trim().isEmpty()
                && ConversationMuteManager.isMuted(appCtx, conversationId)) {
            return new NotificationDecision(
                    false,
                    false,
                    false,
                    config.hideLockScreenContent,
                    config.notificationBadgesEnabled,
                    config.notificationGroupingEnabled,
                    "conversation_muted"
            );
        }

        // 4. Category master enable check
        if (!pref.enabled) {
            return new NotificationDecision(
                    false,
                    false,
                    false,
                    config.hideLockScreenContent,
                    config.notificationBadgesEnabled,
                    config.notificationGroupingEnabled,
                    "category_disabled"
            );
        }

        // 5. Quiet Hours, System DND & Physical Ringer Mode check
        boolean quietOrDnd = QuietHoursScheduler.isQuietOrDndActive(appCtx);
        boolean ringerBlocksNotifSound = config.respectDeviceRingerMode
                && SoundManager.isDeviceRingerSilentOrVibrate(appCtx);
        boolean ringerBlocksNotifVibrate = config.respectDeviceRingerMode
                && SoundManager.isDeviceRingerSilentOnly(appCtx);

        boolean allowSound = config.masterNotificationSoundEnabled
                && pref.soundEnabled
                && config.notificationVolumePercent > 0
                && config.notificationSoundSource != SoundSourceType.SILENT
                && !quietOrDnd
                && !ringerBlocksNotifSound;

        boolean allowVibrate = config.masterNotificationVibrationEnabled
                && pref.vibrationEnabled
                && !quietOrDnd
                && !ringerBlocksNotifVibrate;

        String reason = quietOrDnd ? "quiet_hours_or_dnd"
                : (ringerBlocksNotifSound ? "device_ringer_mode" : null);
        return new NotificationDecision(
                true,
                allowSound,
                allowVibrate,
                config.hideLockScreenContent,
                config.notificationBadgesEnabled,
                config.notificationGroupingEnabled,
                reason
        );
    }

    /**
     * Triggers sound and vibration for a non-call notification when allowed by policy.
     */
    public static void playNotificationFeedbackIfAllowed(
            @NonNull Context context,
            @NonNull NotificationCategory category,
            @NonNull NotificationDecision decision
    ) {
        if (!decision.shouldShowNotification) return;
        if (decision.shouldPlaySound) {
            SoundManager.playNotificationSound(context, category);
        }
        if (decision.shouldVibrate) {
            VibrationManager.vibrateNotification(context);
        }
    }

    /**
     * Starts call ringing & vibration safely for a validated incoming audio/video call.
     */
    public static void startIncomingCallFeedback(@NonNull Context context, @Nullable String callId) {
        Context appCtx = context.getApplicationContext();
        SoundManager.startCallRinging(appCtx, callId);
        VibrationManager.startCallVibration(appCtx);
    }

    /**
     * Stops incoming call ringing & vibration immediately on answer, decline, remote cancel, or destroy.
     */
    public static void stopIncomingCallFeedback(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        SoundManager.stopCallRinging(appCtx);
        VibrationManager.stopCallVibration(appCtx);
    }

    /**
     * Evaluates and handles connection state changes for OpenChatKeepAliveService with debouncing,
     * keeping background sync alive regardless of notification visibility setting.
     */
    public static void handleConnectionStateChange(
            @NonNull Context context,
            boolean isConnected,
            boolean isReconnecting,
            @Nullable String statusMessage
    ) {
        Context appCtx = context.getApplicationContext();
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();
        NotificationChannelHelper.ensureAllChannels(appCtx);
        NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        long now = System.currentTimeMillis();

        synchronized (CONN_LOCK) {
            if (isConnected) {
                nm.cancel(Constants.NOTIFICATION_ID_NETWORK);
                if (initializedConnectionObserver && hasObservedDisconnectedState) {
                    hasObservedDisconnectedState = false;
                    if (config.connectionRestoredNotificationEnabled) {
                        postConnectionAlert(
                                appCtx,
                                nm,
                                config,
                                appCtx.getString(R.string.notif_connection_restored_title),
                                appCtx.getString(R.string.notif_connection_restored_body),
                                true
                        );
                    }
                } else {
                    hasObservedDisconnectedState = false;
                }
                initializedConnectionObserver = true;
                return;
            }

            initializedConnectionObserver = true;
            hasObservedDisconnectedState = true;

            // Background Sync Notification Visibility OFF -> do not show noisy network alert,
            // while OpenChatKeepAliveService & RTDB listeners remain active.
            if (!config.backgroundSyncNotificationVisible) {
                nm.cancel(Constants.NOTIFICATION_ID_NETWORK);
                return;
            }

            if (isReconnecting) {
                if (!config.reconnectingNotificationEnabled) {
                    nm.cancel(Constants.NOTIFICATION_ID_NETWORK);
                    return;
                }
                if (config.suppressRepeatedReconnectionAlerts
                        && (now - lastReconnectAlertAtMs) < NotificationConfig.DEFAULT_RECONNECT_COOLDOWN_MS) {
                    return;
                }
                lastReconnectAlertAtMs = now;
                String body = (statusMessage != null && !statusMessage.trim().isEmpty())
                        ? statusMessage
                        : appCtx.getString(R.string.common_reconnecting);
                postConnectionAlert(
                        appCtx,
                        nm,
                        config,
                        appCtx.getString(R.string.app_name),
                        body,
                        false
                );
            } else {
                // Disconnected / Connection Lost
                if (!config.connectionLostNotificationEnabled) {
                    nm.cancel(Constants.NOTIFICATION_ID_NETWORK);
                    return;
                }
                if (config.suppressRepeatedReconnectionAlerts
                        && (now - lastLostAlertAtMs) < NotificationConfig.DEFAULT_RECONNECT_COOLDOWN_MS) {
                    return;
                }
                lastLostAlertAtMs = now;
                String body = (statusMessage != null && !statusMessage.trim().isEmpty())
                        ? statusMessage
                        : appCtx.getString(R.string.notif_connection_lost_body);
                postConnectionAlert(
                        appCtx,
                        nm,
                        config,
                        appCtx.getString(R.string.notif_connection_lost_title),
                        body,
                        false
                );
            }
        }
    }

    public static void resetConnectionDebounceForTests() {
        synchronized (CONN_LOCK) {
            lastReconnectAlertAtMs = 0L;
            lastLostAlertAtMs = 0L;
            hasObservedDisconnectedState = false;
            initializedConnectionObserver = false;
        }
    }

    private static void postConnectionAlert(
            @NonNull Context appCtx,
            @NonNull NotificationManager nm,
            @NonNull NotificationConfig config,
            @NonNull String title,
            @NonNull String body,
            boolean isRestored
    ) {
        Intent intent = new Intent(appCtx, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                appCtx,
                Constants.NOTIFICATION_ID_NETWORK,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appCtx, Constants.CHANNEL_NETWORK)
                .setContentTitle(title)
                .setContentText(body)
                .setSmallIcon(R.drawable.ic_chat_24)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(pi)
                .setOngoing(false)
                .setAutoCancel(true);

        if (isRestored) {
            builder.setTimeoutAfter(4000L);
        }

        nm.notify(isRestored ? NOTIFICATION_ID_CONNECTION_EVENT : Constants.NOTIFICATION_ID_NETWORK, builder.build());

        boolean quietOrDnd = QuietHoursScheduler.isQuietOrDndActive(appCtx);
        if (!quietOrDnd) {
            if (config.reconnectionSoundEnabled && config.masterNotificationSoundEnabled) {
                SoundManager.playNotificationSound(appCtx, NotificationCategory.APP_UPDATES);
            }
            if (config.reconnectionVibrationEnabled && config.masterNotificationVibrationEnabled) {
                VibrationManager.vibrateNotification(appCtx);
            }
        }
    }

    /**
     * Dispatches a safe, local test notification that strictly obeys active policy settings
     * (master sound/vibration, volume slider, vibration pattern, quiet hours/DND, lock-screen privacy).
     */
    @NonNull
    public static TestNotificationResult dispatchTestNotification(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        NotificationChannelHelper.ensureAllChannels(appCtx);
        NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return new TestNotificationResult(false, false, false, "NotificationManager unavailable");
        }

        NotificationDecision decision = evaluatePolicy(appCtx, NotificationCategory.INCOMING_MESSAGES, null);
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();

        Intent intent = new Intent(appCtx, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                appCtx,
                NOTIFICATION_ID_TEST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String title = appCtx.getString(R.string.notif_test_title);
        String body = decision.hideLockScreenContent
                ? appCtx.getString(R.string.notif_private_hidden_content)
                : appCtx.getString(R.string.notif_test_body);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appCtx, Constants.CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notifications_24)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setVisibility(decision.hideLockScreenContent
                        ? NotificationCompat.VISIBILITY_PRIVATE
                        : NotificationCompat.VISIBILITY_PUBLIC);

        if (decision.hideLockScreenContent) {
            NotificationCompat.Builder publicVersion = new NotificationCompat.Builder(appCtx, Constants.CHANNEL_MESSAGES)
                    .setSmallIcon(R.drawable.ic_notifications_24)
                    .setContentTitle(appCtx.getString(R.string.app_name))
                    .setContentText(appCtx.getString(R.string.notif_private_hidden_content))
                    .setAutoCancel(true);
            builder.setPublicVersion(publicVersion.build());
        }

        if (!decision.showBadge) {
            builder.setNumber(0);
        }

        try {
            nm.notify(NOTIFICATION_ID_TEST, builder.build());
        } catch (Exception e) {
            Log.e(TAG, "Failed posting test notification: " + e.getMessage());
            return new TestNotificationResult(false, false, false, e.getMessage());
        }

        // Play audio & vibration feedback using configured volume & pattern if allowed by policy
        boolean playAudio = decision.shouldPlaySound;
        boolean vibrate = decision.shouldVibrate;

        // If the user explicitly muted the Incoming Messages category, test notification still previews
        // general master sound/vibration unless Quiet Hours / DND / Master mute blocks it
        if (!decision.shouldShowNotification) {
            boolean quietOrDnd = QuietHoursScheduler.isQuietOrDndActive(appCtx);
            playAudio = config.masterNotificationSoundEnabled && config.notificationVolumePercent > 0 && !quietOrDnd;
            vibrate = config.masterNotificationVibrationEnabled && !quietOrDnd;
        }

        if (playAudio) {
            SoundManager.playNotificationSound(appCtx, NotificationCategory.INCOMING_MESSAGES);
        }
        if (vibrate) {
            VibrationManager.vibrateNotification(appCtx);
        }

        return new TestNotificationResult(true, playAudio, vibrate, decision.suppressedReason);
    }
}
