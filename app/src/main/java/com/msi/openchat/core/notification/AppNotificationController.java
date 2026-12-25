package com.msi.openchat.core.notification;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.MainActivity;
import com.example.R;
import com.msi.openchat.core.common.Constants;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.service.call.OpenChatKeepAliveService;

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

    /** Auto-hide duration for Reconnecting / Connection Lost notifications (5–10s window). */
    public static final long RECONNECTING_AUTO_HIDE_MS = 7_000L;
    /** Auto-hide duration for Syncing / Connection Restored notifications (5–10s window). */
    public static final long SYNCING_AUTO_HIDE_MS = 6_000L;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Object CONN_LOCK = new Object();
    private static final Object CALL_FEEDBACK_LOCK = new Object();
    private static final String ANONYMOUS_CALL_KEY = "__active_call__";

    private static long lastReconnectAlertAtMs = 0L;
    private static long lastLostAlertAtMs = 0L;
    private static boolean hasObservedDisconnectedState = false;
    private static boolean initializedConnectionObserver = false;
    @Nullable private static Runnable pendingReconnectCancelRunnable = null;
    @Nullable private static Runnable pendingSyncCancelRunnable = null;
    @Nullable private static String systemSoundOwnedCallId = null;
    @Nullable private static String systemVibrationOwnedCallId = null;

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

    /**
     * Immediately applies real-time runtime effects whenever a sound or notification toggle
     * changes: cancels suppressed active notifications, resets debounce/cooldown timers when
     * disabled, starts/stops the keep-alive sync service, stops suppressed ringing/vibration,
     * and refreshes channels/schedules.
     */
    public static void applyLivePolicyChanges(
            @NonNull Context context,
            @Nullable NotificationConfig previous,
            @NonNull NotificationConfig next
    ) {
        Context appCtx = context.getApplicationContext();
        NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);

        // 1. Call feedback live controls
        if (previous == null || (previous.callRingtoneEnabled && !next.callRingtoneEnabled)
                || next.callRingtoneVolumePercent <= 0) {
            if (!next.callRingtoneEnabled || next.callRingtoneVolumePercent <= 0) {
                SoundManager.stopCallRinging(appCtx);
            }
        }
        if (previous == null || (previous.callVibrationEnabled && !next.callVibrationEnabled)) {
            if (!next.callVibrationEnabled) {
                VibrationManager.stopCallVibration(appCtx);
            }
        }

        // 2. Notification sound cooldown disabled -> clear timer so next alert plays immediately
        if (!next.notificationSoundCooldownEnabled) {
            SoundManager.resetNotificationCooldown();
        }

        // 3. Background sync visibility & keep-active foreground service control
        if (!next.backgroundSyncNotificationVisible && nm != null) {
            cancelReconnectingNotification(nm);
            cancelSyncingNotification(nm);
            nm.cancel(OpenChatKeepAliveService.NOTIFICATION_ID_KEEP_ALIVE);
        }

        boolean shouldRun = next.backgroundSyncNotificationVisible || next.keepBackgroundSyncActiveWhenHidden;
        boolean wasRunningAllowed = previous == null
                || previous.backgroundSyncNotificationVisible
                || previous.keepBackgroundSyncActiveWhenHidden;
        if (!shouldRun) {
            OpenChatKeepAliveService.stop(appCtx);
        } else if (!wasRunningAllowed) {
            try {
                if (ServiceLocator.INSTANCE.getSessionManager().isAuthenticated()) {
                    OpenChatKeepAliveService.start(appCtx);
                }
            } catch (Exception e) {
                Log.w(TAG, "Unable to restart keep-alive service: " + e.getMessage());
            }
        }

        // 4. Connection sub-toggles live cleanup
        if (nm != null) {
            if (!next.reconnectingNotificationEnabled && !next.connectionLostNotificationEnabled) {
                cancelReconnectingNotification(nm);
            } else if (previous != null && ((previous.reconnectingNotificationEnabled && !next.reconnectingNotificationEnabled)
                    || (previous.connectionLostNotificationEnabled && !next.connectionLostNotificationEnabled))) {
                cancelReconnectingNotification(nm);
            }
            if (!next.connectionRestoredNotificationEnabled) {
                cancelSyncingNotification(nm);
            }
        }
        if (!next.suppressRepeatedReconnectionAlerts) {
            synchronized (CONN_LOCK) {
                lastReconnectAlertAtMs = 0L;
                lastLostAlertAtMs = 0L;
            }
        }

        // 5. Per-category disable -> cancel currently active notifications in that category
        if (nm != null) {
            for (NotificationCategory cat : NotificationCategory.values()) {
                if (cat.isMandatoryCall || cat.isCritical) continue;
                boolean nowEnabled = next.getCategoryPreference(cat).enabled;
                boolean prevEnabled = previous == null || previous.getCategoryPreference(cat).enabled;
                if (!nowEnabled && prevEnabled) {
                    cancelActiveNotificationsForCategory(nm, cat);
                }
            }
        }

        // 6. Grouping disabled -> immediately remove bundled summary notification
        if (!next.notificationGroupingEnabled && nm != null) {
            nm.cancel(SUMMARY_ID_MESSAGES);
        }

        // 7. Lock-screen privacy or badge changes -> update channels immediately
        if (previous == null
                || previous.hideLockScreenContent != next.hideLockScreenContent
                || previous.notificationBadgesEnabled != next.notificationBadgesEnabled) {
            NotificationChannelHelper.ensureAllChannels(appCtx);
        }

        // 8. Quiet Hours schedule changes -> reschedule boundary alarm immediately
        if (previous == null
                || previous.quietHoursEnabled != next.quietHoursEnabled
                || previous.quietHoursStartMinutes != next.quietHoursStartMinutes
                || previous.quietHoursEndMinutes != next.quietHoursEndMinutes) {
            QuietHoursScheduler.scheduleNextTransition(appCtx);
        }
    }

    private static void cancelActiveNotificationsForCategory(
            @NonNull NotificationManager nm,
            @NonNull NotificationCategory category
    ) {
        switch (category) {
            case MISSED_AUDIO_CALLS:
                nm.cancel(201);
                break;
            case MISSED_VIDEO_CALLS:
                nm.cancel(202);
                break;
            case NEW_FEATURE_ANNOUNCEMENTS:
                nm.cancel(6001);
                break;
            case APP_UPDATES:
                nm.cancel(6002);
                break;
            case INCOMING_MESSAGES:
            case GROUP_MESSAGES:
                nm.cancel(SUMMARY_ID_MESSAGES);
                break;
            default:
                break;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            String targetChannel = channelIdForCategory(category);
            if (targetChannel == null) return;
            try {
                StatusBarNotification[] active = nm.getActiveNotifications();
                if (active == null) return;
                for (StatusBarNotification sbn : active) {
                    if (sbn == null || sbn.getNotification() == null) continue;
                    if (targetChannel.equals(sbn.getNotification().getChannelId())
                            && sbn.getId() != NOTIFICATION_ID_TEST) {
                        nm.cancel(sbn.getTag(), sbn.getId());
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    @NonNull
    public static String channelIdForCategory(@NonNull NotificationCategory category) {
        return category.channelId;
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
     * Triggers sound and vibration for a non-call notification when allowed by policy,
     * skipping in-app playback whenever the user configured Android OS Notification Channel
     * sound/vibration directly so only a single sound/vibration ever plays.
     */
    public static void playNotificationFeedbackIfAllowed(
            @NonNull Context context,
            @NonNull NotificationCategory category,
            @NonNull NotificationDecision decision
    ) {
        if (!decision.shouldShowNotification) return;
        Context appCtx = context.getApplicationContext();
        String channelId = channelIdForCategory(category);
        boolean osOwnsSound = NotificationChannelHelper.hasSystemChannelSound(appCtx, channelId);
        boolean osOwnsVib = NotificationChannelHelper.hasSystemChannelVibration(appCtx, channelId);

        if (decision.shouldPlaySound && !osOwnsSound) {
            SoundManager.playNotificationSound(appCtx, category);
        }
        if (decision.shouldVibrate && !osOwnsVib) {
            VibrationManager.vibrateNotification(appCtx);
        }
    }

    /**
     * Starts call ringing & vibration safely for a validated incoming audio/video call.
     */
    public static void startIncomingCallFeedback(@NonNull Context context, @Nullable String callId) {
        startIncomingCallFeedback(context, callId, null, false);
    }

    /**
     * Starts call ringing & vibration when posting an incoming call notification on {@code channelId}.
     */
    public static void startIncomingCallFeedback(
            @NonNull Context context,
            @Nullable String callId,
            @Nullable String channelId
    ) {
        startIncomingCallFeedback(context, callId, channelId, true);
    }

    /**
     * Starts call ringing & vibration without duplicating Android OS channel sound/vibration.
     *
     * <p>When {@code fromNotification} is {@code true} and the target NotificationChannel has a
     * user-selected OS sound/vibration, Android plays that channel alert immediately on
     * {@code notify()}, so in-app playback is skipped and tracked by call ID so launching the
     * full-screen call Activity does not start a second simultaneous ringtone.</p>
     */
    public static void startIncomingCallFeedback(
            @NonNull Context context,
            @Nullable String callId,
            @Nullable String channelId,
            boolean fromNotification
    ) {
        Context appCtx = context.getApplicationContext();
        String normalizedCallKey = (callId != null && !callId.trim().isEmpty()) ? callId.trim() : ANONYMOUS_CALL_KEY;

        boolean osOwnsSound = channelId != null
                && NotificationChannelHelper.hasSystemChannelSound(appCtx, channelId);
        boolean osOwnsVib = channelId != null
                && NotificationChannelHelper.hasSystemChannelVibration(appCtx, channelId);

        boolean skipInAppSound;
        boolean skipInAppVib;
        synchronized (CALL_FEEDBACK_LOCK) {
            if (fromNotification) {
                systemSoundOwnedCallId = osOwnsSound ? normalizedCallKey : null;
                systemVibrationOwnedCallId = osOwnsVib ? normalizedCallKey : null;
                skipInAppSound = osOwnsSound;
                skipInAppVib = osOwnsVib;
            } else {
                boolean hasActiveNotif = channelId != null && isIncomingCallNotificationActive(appCtx, channelId);
                skipInAppSound = osOwnsSound
                        && (isMatchingOwnedCall(systemSoundOwnedCallId, normalizedCallKey) || hasActiveNotif);
                skipInAppVib = osOwnsVib
                        && (isMatchingOwnedCall(systemVibrationOwnedCallId, normalizedCallKey) || hasActiveNotif);
            }
        }

        long nowMs = System.currentTimeMillis();
        long elapsedMs = android.os.SystemClock.elapsedRealtime();
        if (!skipInAppSound) {
            SoundManager.startCallRinging(appCtx, callId);
            Log.i(TAG, "Ringtone started callId=" + normalizedCallKey + " channel=" + channelId + " mode=in_app ts=" + nowMs + " elapsed=" + elapsedMs);
        } else {
            Log.i(TAG, "Ringtone started callId=" + normalizedCallKey + " channel=" + channelId + " mode=os_channel ts=" + nowMs + " elapsed=" + elapsedMs);
        }
        if (!skipInAppVib) {
            VibrationManager.startCallVibration(appCtx);
        } else {
            Log.d(TAG, "Skipping in-app call vibration because OS channel owns vibration: " + channelId);
        }
    }

    private static boolean isMatchingOwnedCall(@Nullable String ownedKey, @NonNull String incomingKey) {
        if (ownedKey == null) return false;
        return ownedKey.equals(incomingKey) || ANONYMOUS_CALL_KEY.equals(incomingKey);
    }

    private static boolean isIncomingCallNotificationActive(@NonNull Context appCtx, @NonNull String channelId) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        try {
            NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            int targetId = Constants.CHANNEL_INCOMING_VIDEO_CALLS.equals(channelId)
                    ? Constants.NOTIFICATION_ID_VIDEO_CALL
                    : Constants.NOTIFICATION_ID_CALL;
            StatusBarNotification[] active = nm.getActiveNotifications();
            if (active == null) return false;
            for (StatusBarNotification sbn : active) {
                if (sbn != null && sbn.getId() == targetId) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * Stops incoming call ringing & vibration immediately on answer, decline, remote cancel, or destroy.
     */
    public static void stopIncomingCallFeedback(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        synchronized (CALL_FEEDBACK_LOCK) {
            systemSoundOwnedCallId = null;
            systemVibrationOwnedCallId = null;
        }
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
                cancelReconnectingNotification(nm);
                if (initializedConnectionObserver && hasObservedDisconnectedState) {
                    hasObservedDisconnectedState = false;
                    if (config.backgroundSyncNotificationVisible && config.connectionRestoredNotificationEnabled) {
                        postConnectionAlert(
                                appCtx,
                                nm,
                                config,
                                appCtx.getString(R.string.notif_syncing_title),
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
                cancelReconnectingNotification(nm);
                return;
            }

            if (isReconnecting) {
                if (!config.reconnectingNotificationEnabled) {
                    cancelReconnectingNotification(nm);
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
                        appCtx.getString(R.string.notif_reconnecting_title),
                        body,
                        false
                );
            } else {
                // Disconnected / Connection Lost -> routed to the single Reconnecting channel with auto-hide
                if (!config.connectionLostNotificationEnabled) {
                    cancelReconnectingNotification(nm);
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

    public static void cancelAllConnectionNotifications(@NonNull Context context) {
        NotificationManager nm = (NotificationManager) context.getApplicationContext()
                .getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        cancelReconnectingNotification(nm);
        cancelSyncingNotification(nm);
        nm.cancel(OpenChatKeepAliveService.NOTIFICATION_ID_KEEP_ALIVE);
    }

    private static void cancelReconnectingNotification(@NonNull NotificationManager nm) {
        synchronized (CONN_LOCK) {
            if (pendingReconnectCancelRunnable != null) {
                MAIN_HANDLER.removeCallbacks(pendingReconnectCancelRunnable);
                pendingReconnectCancelRunnable = null;
            }
        }
        nm.cancel(Constants.NOTIFICATION_ID_NETWORK);
    }

    private static void cancelSyncingNotification(@NonNull NotificationManager nm) {
        synchronized (CONN_LOCK) {
            if (pendingSyncCancelRunnable != null) {
                MAIN_HANDLER.removeCallbacks(pendingSyncCancelRunnable);
                pendingSyncCancelRunnable = null;
            }
        }
        nm.cancel(NOTIFICATION_ID_CONNECTION_EVENT);
    }

    public static void resetConnectionDebounceForTests() {
        synchronized (CONN_LOCK) {
            lastReconnectAlertAtMs = 0L;
            lastLostAlertAtMs = 0L;
            hasObservedDisconnectedState = false;
            initializedConnectionObserver = false;
            if (pendingReconnectCancelRunnable != null) {
                MAIN_HANDLER.removeCallbacks(pendingReconnectCancelRunnable);
                pendingReconnectCancelRunnable = null;
            }
            if (pendingSyncCancelRunnable != null) {
                MAIN_HANDLER.removeCallbacks(pendingSyncCancelRunnable);
                pendingSyncCancelRunnable = null;
            }
        }
        synchronized (CALL_FEEDBACK_LOCK) {
            systemSoundOwnedCallId = null;
            systemVibrationOwnedCallId = null;
        }
    }

    private static void postConnectionAlert(
            @NonNull Context appCtx,
            @NonNull NotificationManager nm,
            @NonNull NotificationConfig config,
            @NonNull String title,
            @NonNull String body,
            boolean isSyncing
    ) {
        final String channelId = isSyncing ? Constants.CHANNEL_SYNC_PERSISTENT : Constants.CHANNEL_NETWORK;
        final int notifId = isSyncing ? NOTIFICATION_ID_CONNECTION_EVENT : Constants.NOTIFICATION_ID_NETWORK;
        final long autoHideMs = isSyncing ? SYNCING_AUTO_HIDE_MS : RECONNECTING_AUTO_HIDE_MS;

        // Ensure the opposite status banner is cleared immediately so only one status shows at a time
        if (isSyncing) {
            cancelReconnectingNotification(nm);
            nm.cancel(OpenChatKeepAliveService.NOTIFICATION_ID_KEEP_ALIVE);
            if (pendingSyncCancelRunnable != null) {
                MAIN_HANDLER.removeCallbacks(pendingSyncCancelRunnable);
                pendingSyncCancelRunnable = null;
            }
        } else {
            cancelSyncingNotification(nm);
            if (pendingReconnectCancelRunnable != null) {
                MAIN_HANDLER.removeCallbacks(pendingReconnectCancelRunnable);
                pendingReconnectCancelRunnable = null;
            }
        }

        Intent intent = new Intent(appCtx, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                appCtx,
                notifId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appCtx, channelId)
                .setContentTitle(title)
                .setContentText(body)
                .setSmallIcon(R.drawable.ic_chat_24)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(pi)
                .setOngoing(false)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setSound(null)
                .setVibrate(new long[]{0L})
                .setDefaults(0)
                .setTimeoutAfter(autoHideMs);

        nm.notify(notifId, builder.build());

        // Handler fallback ensures automatic dismissal after autoHideMs even on OEMs ignoring setTimeoutAfter
        Runnable cancelTask = () -> {
            NotificationManager mgr = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (mgr != null) {
                mgr.cancel(notifId);
            }
            synchronized (CONN_LOCK) {
                if (isSyncing) {
                    pendingSyncCancelRunnable = null;
                } else {
                    pendingReconnectCancelRunnable = null;
                }
            }
        };
        if (isSyncing) {
            pendingSyncCancelRunnable = cancelTask;
        } else {
            pendingReconnectCancelRunnable = cancelTask;
        }
        MAIN_HANDLER.postDelayed(cancelTask, autoHideMs);

        boolean quietOrDnd = QuietHoursScheduler.isQuietOrDndActive(appCtx);
        boolean ringerBlocksSound = config.respectDeviceRingerMode
                && SoundManager.isDeviceRingerSilentOrVibrate(appCtx);
        boolean ringerBlocksVib = config.respectDeviceRingerMode
                && SoundManager.isDeviceRingerSilentOnly(appCtx);
        boolean osOwnsSound = NotificationChannelHelper.hasSystemChannelSound(appCtx, channelId);
        boolean osOwnsVib = NotificationChannelHelper.hasSystemChannelVibration(appCtx, channelId);
        if (!quietOrDnd) {
            if (config.reconnectionSoundEnabled
                    && config.masterNotificationSoundEnabled
                    && config.notificationVolumePercent > 0
                    && config.notificationSoundSource != SoundSourceType.SILENT
                    && !ringerBlocksSound
                    && !osOwnsSound) {
                SoundManager.playNotificationSound(appCtx, NotificationCategory.APP_UPDATES);
            }
            if (config.reconnectionVibrationEnabled
                    && config.masterNotificationVibrationEnabled
                    && !ringerBlocksVib
                    && !osOwnsVib) {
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
                .setSound(null)
                .setVibrate(new long[]{0L})
                .setDefaults(0)
                .setVisibility(decision.hideLockScreenContent
                        ? NotificationCompat.VISIBILITY_PRIVATE
                        : NotificationCompat.VISIBILITY_PUBLIC);

        if (decision.hideLockScreenContent) {
            NotificationCompat.Builder publicVersion = new NotificationCompat.Builder(appCtx, Constants.CHANNEL_MESSAGES)
                    .setSmallIcon(R.drawable.ic_notifications_24)
                    .setContentTitle(appCtx.getString(R.string.app_name))
                    .setContentText(appCtx.getString(R.string.notif_private_hidden_content))
                    .setSound(null)
                    .setVibrate(new long[]{0L})
                    .setDefaults(0)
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
        // general master sound/vibration unless Quiet Hours / DND / Silent / Ringer mode blocks it
        if (!decision.shouldShowNotification) {
            boolean quietOrDnd = QuietHoursScheduler.isQuietOrDndActive(appCtx);
            boolean ringerBlocksSound = config.respectDeviceRingerMode
                    && SoundManager.isDeviceRingerSilentOrVibrate(appCtx);
            boolean ringerBlocksVib = config.respectDeviceRingerMode
                    && SoundManager.isDeviceRingerSilentOnly(appCtx);
            playAudio = config.masterNotificationSoundEnabled
                    && config.notificationVolumePercent > 0
                    && config.notificationSoundSource != SoundSourceType.SILENT
                    && !quietOrDnd
                    && !ringerBlocksSound;
            vibrate = config.masterNotificationVibrationEnabled
                    && !quietOrDnd
                    && !ringerBlocksVib;
        }

        // Prevent double playback if the user set a custom sound/vibration directly on the OS channel
        boolean osOwnsSound = NotificationChannelHelper.hasSystemChannelSound(appCtx, Constants.CHANNEL_MESSAGES);
        boolean osOwnsVib = NotificationChannelHelper.hasSystemChannelVibration(appCtx, Constants.CHANNEL_MESSAGES);
        if (osOwnsSound) {
            playAudio = false;
        }
        if (osOwnsVib) {
            vibrate = false;
        }

        if (playAudio) {
            // Manual test taps always bypass burst cooldown so the user hears instant feedback
            SoundManager.resetNotificationCooldown();
            SoundManager.playNotificationSound(appCtx, NotificationCategory.INCOMING_MESSAGES);
        }
        if (vibrate) {
            VibrationManager.vibrateNotification(appCtx);
        }

        return new TestNotificationResult(true, playAudio, vibrate, decision.suppressedReason);
    }
}
