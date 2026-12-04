package com.msi.openchat;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.app.NotificationCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.FragmentActivity;
import androidx.test.core.app.ApplicationProvider;

import com.example.R;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.msi.openchat.core.common.Constants;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.notification.AppNotificationController;
import com.msi.openchat.core.notification.ConversationMuteManager;
import com.msi.openchat.core.notification.NotificationCategory;
import com.msi.openchat.core.notification.NotificationChannelHelper;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.NotificationRepository;
import com.msi.openchat.core.notification.QuietHoursScheduler;
import com.msi.openchat.core.notification.SoundAssetOption;
import com.msi.openchat.core.notification.SoundManager;
import com.msi.openchat.core.notification.SoundSourceType;
import com.msi.openchat.core.notification.VibrationPattern;
import com.msi.openchat.core.theme.AppThemeMode;
import com.msi.openchat.feature.notifications.MaxHeightRecyclerView;
import com.msi.openchat.feature.notifications.SoundNotificationActivity;
import com.msi.openchat.feature.settings.SettingsFragment;
import com.msi.openchat.service.call.OpenChatKeepAliveService;
import com.msi.openchat.service.notification.OpenChatNotificationManager;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowNotificationManager;
import org.robolectric.shadows.ShadowService;

import java.time.Duration;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class NotificationSystemRobolectricTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                    context,
                    new FirebaseOptions.Builder()
                            .setApplicationId("1:123456789012:android:abcdef123456")
                            .setApiKey("AIzaSyDummyTestKeyForRobolectric000000")
                            .setProjectId("openchat-test-project")
                            .setDatabaseUrl("https://openchat-test-project-default-rtdb.firebaseio.com")
                            .build()
            );
        }
        ServiceLocator.INSTANCE.initialize(context);
        NotificationRepository.resetForTests();
        SharedPreferences prefs = context.getSharedPreferences(NotificationRepository.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        AppNotificationController.resetConnectionDebounceForTests();
        OpenChatNotificationManager.resetDedupeForTests();
        SoundManager.resetNotifCooldownForTests();
        SoundManager.clearFallbackNotice();
        AppNotificationController.initialize(context);
    }

    @After
    public void tearDown() {
        AppNotificationController.stopIncomingCallFeedback(context);
        SoundManager.stopPreview(context);
        SoundManager.clearFallbackNotice();
        SoundManager.resetNotifCooldownForTests();
        AppNotificationController.resetConnectionDebounceForTests();
        NotificationRepository.resetForTests();
        try {
            ServiceLocator.INSTANCE.getSessionManager().clearSession();
        } catch (Exception ignored) {
        }
    }

    @Test
    public void repository_savesLoadsAndRestoresDefaultsWithoutTouchingSession() {
        ServiceLocator.INSTANCE.getSessionManager().saveSession(
                "tok_123",
                "ref_456",
                "user_preserve_me",
                "user@openchat.test"
        );

        NotificationRepository repo = NotificationRepository.getInstance(context);
        NotificationConfig updated = repo.update(cfg -> cfg.toBuilder()
                .setCallRingtoneVolumePercent(45)
                .setNotificationVolumePercent(30)
                .setMasterNotificationSoundEnabled(false)
                .setCallRingtoneSource(SoundSourceType.BUILTIN)
                .setCallRingtoneId(SoundAssetOption.DEFAULT_RINGTONE_ID)
                .setHideLockScreenContent(true)
                .setQuietHoursEnabled(true)
                .setQuietHoursStartMinutes(22 * 60)
                .setQuietHoursEndMinutes(7 * 60)
                .putConversationMute("conv_1", NotificationConfig.PERMANENT_MUTE)
                .build());

        Assert.assertEquals(45, updated.callRingtoneVolumePercent);
        Assert.assertEquals(30, updated.notificationVolumePercent);
        Assert.assertFalse(updated.masterNotificationSoundEnabled);
        Assert.assertTrue(updated.hideLockScreenContent);
        Assert.assertTrue(updated.quietHoursEnabled);

        // Recreate singleton to validate true SharedPreferences JSON round-trip
        NotificationRepository.resetForTests();
        NotificationConfig reloaded = NotificationRepository.getInstance(context).getConfig();
        Assert.assertEquals(45, reloaded.callRingtoneVolumePercent);
        Assert.assertEquals(30, reloaded.notificationVolumePercent);
        Assert.assertFalse(reloaded.masterNotificationSoundEnabled);
        Assert.assertEquals(SoundSourceType.BUILTIN, reloaded.callRingtoneSource);
        Assert.assertTrue(reloaded.hideLockScreenContent);
        Assert.assertEquals(NotificationConfig.PERMANENT_MUTE,
                (long) reloaded.getConversationMutes().get("conv_1"));

        // Malformed JSON resilience check
        context.getSharedPreferences(NotificationRepository.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(NotificationRepository.KEY_CONFIG_JSON, "{not_valid_json")
                .commit();
        NotificationRepository.resetForTests();
        NotificationConfig fallback = NotificationRepository.getInstance(context).getConfig();
        Assert.assertEquals(NotificationConfig.CURRENT_SCHEMA_VERSION, fallback.schemaVersion);
        Assert.assertTrue(fallback.masterNotificationSoundEnabled);

        // Save customized state again, then restore defaults
        NotificationRepository.getInstance(context).update(cfg -> cfg.toBuilder()
                .setNotificationVolumePercent(15)
                .setBackgroundSyncNotificationVisible(false)
                .build());
        NotificationConfig restored = NotificationRepository.getInstance(context).restoreDefaults();
        Assert.assertEquals(80, restored.notificationVolumePercent);
        Assert.assertEquals(85, restored.callRingtoneVolumePercent);
        Assert.assertTrue(restored.backgroundSyncNotificationVisible);
        Assert.assertTrue(restored.getConversationMutes().isEmpty());

        // Verify user auth session remains intact
        Assert.assertEquals("user_preserve_me", ServiceLocator.INSTANCE.getSessionManager().getUserId());
        Assert.assertEquals("user@openchat.test", ServiceLocator.INSTANCE.getSessionManager().getUserEmail());
    }

    @Test
    public void mandatoryCallsAndCriticalAlerts_cannotBeSuppressed() {
        NotificationRepository repo = NotificationRepository.getInstance(context);
        repo.update(cfg -> {
            NotificationConfig.Builder b = cfg.toBuilder()
                    .setMasterNotificationSoundEnabled(false)
                    .setMasterNotificationVibrationEnabled(false)
                    .setQuietHoursEnabled(true)
                    .setQuietHoursStartMinutes(0)
                    .setQuietHoursEndMinutes(23 * 60 + 59);
            for (NotificationCategory cat : NotificationCategory.values()) {
                b.setCategoryPreference(cat, new NotificationConfig.CategoryPreference(false, false, false));
            }
            return b.build();
        });

        NotificationConfig enforced = repo.getConfig();
        Assert.assertTrue(enforced.getCategoryPreference(NotificationCategory.INCOMING_AUDIO_CALL).enabled);
        Assert.assertTrue(enforced.getCategoryPreference(NotificationCategory.INCOMING_VIDEO_CALL).enabled);
        Assert.assertTrue(enforced.getCategoryPreference(NotificationCategory.SECURITY_ALERTS).enabled);
        Assert.assertTrue(enforced.getCategoryPreference(NotificationCategory.IMPORTANT_ACCOUNT_NOTIFICATIONS).enabled);
        Assert.assertFalse(enforced.getCategoryPreference(NotificationCategory.INCOMING_MESSAGES).enabled);

        AppNotificationController.NotificationDecision audioCallDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_AUDIO_CALL, "conv_any");
        Assert.assertTrue(audioCallDecision.shouldShowNotification);
        Assert.assertTrue(audioCallDecision.shouldPlaySound);
        Assert.assertTrue(audioCallDecision.shouldVibrate);

        AppNotificationController.NotificationDecision videoCallDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_VIDEO_CALL, "conv_any");
        Assert.assertTrue(videoCallDecision.shouldShowNotification);
        Assert.assertTrue(videoCallDecision.shouldPlaySound);

        AppNotificationController.NotificationDecision secDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.SECURITY_ALERTS, null);
        Assert.assertTrue(secDecision.shouldShowNotification);

        AppNotificationController.NotificationDecision acctDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.IMPORTANT_ACCOUNT_NOTIFICATIONS, null);
        Assert.assertTrue(acctDecision.shouldShowNotification);
    }

    @Test
    public void conversationMuteManager_handlesTemporaryExpiryAndPermanentMute() {
        long t0 = 1_700_000_000_000L;
        ConversationMuteManager.muteConversationUntil(
                context,
                "conv_temp",
                ConversationMuteManager.MuteDuration.ONE_HOUR,
                t0
        );
        ConversationMuteManager.muteConversationUntil(
                context,
                "conv_perm",
                ConversationMuteManager.MuteDuration.ALWAYS,
                t0
        );

        Assert.assertTrue(ConversationMuteManager.isMutedAt(context, "conv_temp", t0 + 1000L));
        Assert.assertTrue(ConversationMuteManager.isMutedAt(context, "conv_perm", t0 + 10_000_000_000L));
        Assert.assertEquals(2, ConversationMuteManager.getActiveMutedCountAt(context, t0 + 1000L));

        // Suppressed policy check while muted
        ConversationMuteManager.muteConversation(context, "conv_live", ConversationMuteManager.MuteDuration.EIGHT_HOURS);
        AppNotificationController.NotificationDecision liveMuted = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_MESSAGES, "conv_live");
        Assert.assertFalse(liveMuted.shouldShowNotification);
        Assert.assertEquals("conversation_muted", liveMuted.suppressedReason);

        // Mandatory incoming call for the same muted peer still rings
        AppNotificationController.NotificationDecision callOnMuted = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_AUDIO_CALL, "conv_live");
        Assert.assertTrue(callOnMuted.shouldShowNotification);
        Assert.assertTrue(callOnMuted.shouldPlaySound);

        // Verify expiry cleanup on temp mute after 1 hour
        Assert.assertFalse(ConversationMuteManager.isMutedAt(
                context, "conv_temp", t0 + ConversationMuteManager.MuteDuration.ONE_HOUR.durationMs + 1L));
        Assert.assertNull(NotificationRepository.getInstance(context).getConfig().getConversationMutes().get("conv_temp"));

        ConversationMuteManager.unmuteAll(context);
        Assert.assertFalse(ConversationMuteManager.isMuted(context, "conv_perm"));
        Assert.assertEquals(0, ConversationMuteManager.getActiveMutedCount(context));
    }

    @Test
    public void quietHoursScheduler_handlesOvernightWrapAroundAndDnd() {
        // Overnight schedule: 22:00 (1320) to 07:00 (420)
        Assert.assertTrue(QuietHoursScheduler.isMinuteWithinWindow(22 * 60, 22 * 60, 7 * 60));
        Assert.assertTrue(QuietHoursScheduler.isMinuteWithinWindow(23 * 60 + 30, 22 * 60, 7 * 60));
        Assert.assertTrue(QuietHoursScheduler.isMinuteWithinWindow(0, 22 * 60, 7 * 60));
        Assert.assertTrue(QuietHoursScheduler.isMinuteWithinWindow(6 * 60 + 59, 22 * 60, 7 * 60));
        Assert.assertFalse(QuietHoursScheduler.isMinuteWithinWindow(7 * 60, 22 * 60, 7 * 60));
        Assert.assertFalse(QuietHoursScheduler.isMinuteWithinWindow(21 * 60 + 59, 22 * 60, 7 * 60));

        // Daytime schedule: 09:00 to 17:00
        Assert.assertTrue(QuietHoursScheduler.isMinuteWithinWindow(9 * 60, 9 * 60, 17 * 60));
        Assert.assertTrue(QuietHoursScheduler.isMinuteWithinWindow(13 * 60, 9 * 60, 17 * 60));
        Assert.assertFalse(QuietHoursScheduler.isMinuteWithinWindow(17 * 60, 9 * 60, 17 * 60));
        Assert.assertFalse(QuietHoursScheduler.isMinuteWithinWindow(8 * 60 + 59, 9 * 60, 17 * 60));

        // System DND check via NotificationManager interruption filter
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        shadowNm.setNotificationPolicyAccessGranted(true);
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);

        NotificationRepository.getInstance(context).update(cfg -> cfg.toBuilder()
                .setRespectSystemDnd(true)
                .setQuietHoursEnabled(false)
                .build());
        Assert.assertTrue(QuietHoursScheduler.isQuietOrDndActive(context));

        NotificationRepository.getInstance(context).update(cfg -> cfg.toBuilder()
                .setRespectSystemDnd(false)
                .build());
        Assert.assertFalse(QuietHoursScheduler.isQuietOrDndActive(context));
    }

    @Test
    public void soundManager_scalesInAppVolumeAndFallsBackOnMissingCustomUri() {
        Assert.assertEquals(0.0f, SoundManager.percentToGain(0), 0.0001f);
        Assert.assertEquals(1.0f, SoundManager.percentToGain(100), 0.0001f);
        float mid = SoundManager.percentToGain(50);
        Assert.assertTrue(mid > 0.2f && mid < 0.6f);
        Assert.assertTrue(SoundManager.percentToGain(75) > mid);

        List<SoundAssetOption> ringtones = SoundAssetOption.getBuiltinRingtones();
        List<SoundAssetOption> chimes = SoundAssetOption.getBuiltinNotifications();
        Assert.assertTrue(ringtones.size() >= 4);
        Assert.assertTrue(chimes.size() >= 5);

        SoundAssetOption resolvedRing = SoundAssetOption.findOrDefault("nonexistent_id", true);
        Assert.assertEquals(SoundAssetOption.DEFAULT_RINGTONE_ID, resolvedRing.id);

        // Missing/revoked SAF custom URI -> preview falls back cleanly and records fallback notice
        String missingUri = "content://com.example.revoked/audio/missing.mp3";
        Assert.assertFalse(NotificationRepository.getInstance(context).isUriReadable(missingUri));
        SoundManager.playPreview(context, SoundSourceType.CUSTOM_URI, SoundAssetOption.DEFAULT_RINGTONE_ID, missingUri, 70, true, null);
        Assert.assertTrue(SoundManager.didLastPlaybackFallback());

        // Vibration patterns integrity check
        Assert.assertTrue(VibrationPattern.callPatterns().length >= 4);
        Assert.assertTrue(VibrationPattern.notificationPatterns().length >= 5);

        // New sound sources: SILENT & DEVICE_PICKED round-trip and policy checks
        NotificationRepository repo = NotificationRepository.getInstance(context);
        NotificationConfig saved = repo.update(cfg -> cfg.toBuilder()
                .setNotificationSoundSource(SoundSourceType.SILENT)
                .setCallRingtoneSource(SoundSourceType.DEVICE_PICKED)
                .setCallRingtoneCustomUri("content://media/internal/audio/media/42")
                .setCallRingtoneCustomTitle("Pixel Ring")
                .setAscendingCallRingtone(false)
                .setRespectDeviceRingerMode(true)
                .setNotificationSoundCooldownEnabled(false)
                .build());
        Assert.assertEquals(SoundSourceType.SILENT, saved.notificationSoundSource);
        Assert.assertEquals(SoundSourceType.DEVICE_PICKED, saved.callRingtoneSource);
        Assert.assertFalse(saved.ascendingCallRingtone);
        Assert.assertFalse(saved.notificationSoundCooldownEnabled);

        NotificationRepository.resetForTests();
        repo = NotificationRepository.getInstance(context);
        NotificationConfig reloaded = repo.getConfig();
        Assert.assertEquals(SoundSourceType.SILENT, reloaded.notificationSoundSource);
        Assert.assertEquals(SoundSourceType.DEVICE_PICKED, reloaded.callRingtoneSource);
        Assert.assertEquals("Pixel Ring", reloaded.callRingtoneCustomTitle);
        Assert.assertFalse(reloaded.ascendingCallRingtone);
        Assert.assertFalse(reloaded.notificationSoundCooldownEnabled);

        // SILENT notification sound source mutes general sound even when master toggle is ON
        AppNotificationController.NotificationDecision silentDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_MESSAGES, null);
        Assert.assertTrue(silentDecision.shouldShowNotification);
        Assert.assertFalse(silentDecision.shouldPlaySound);
        Assert.assertTrue(silentDecision.shouldVibrate);

        // Respect device Vibrate / Silent ringer mode
        repo.update(cfg -> cfg.toBuilder()
                .setNotificationSoundSource(SoundSourceType.SYSTEM_DEFAULT)
                .setRespectSystemDnd(false)
                .setRespectDeviceRingerMode(true)
                .build());
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        am.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
        AppNotificationController.NotificationDecision vibModeDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_MESSAGES, null);
        Assert.assertFalse(vibModeDecision.shouldPlaySound);
        Assert.assertTrue(vibModeDecision.shouldVibrate);

        am.setRingerMode(AudioManager.RINGER_MODE_SILENT);
        AppNotificationController.NotificationDecision silentModeDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_MESSAGES, null);
        Assert.assertFalse(silentModeDecision.shouldPlaySound);
        Assert.assertFalse(silentModeDecision.shouldVibrate);

        // Disabling respectDeviceRingerMode lets sound & vibration play again
        repo.update(cfg -> cfg.toBuilder().setRespectDeviceRingerMode(false).build());
        AppNotificationController.NotificationDecision overrideDecision = AppNotificationController.evaluatePolicy(
                context, NotificationCategory.INCOMING_MESSAGES, null);
        Assert.assertTrue(overrideDecision.shouldPlaySound);
        Assert.assertTrue(overrideDecision.shouldVibrate);
        am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
    }

    @Test
    public void appNotificationController_debouncesConnectionAlertsAndRespectsPrivacyAndSync() {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);

        // First reconnecting transition -> posts network alert
        AppNotificationController.handleConnectionStateChange(context, false, true, "Reconnecting...");
        Assert.assertNotNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));

        // Clear and emit repeated reconnecting within 15s -> debounced/suppressed
        nm.cancel(Constants.NOTIFICATION_ID_NETWORK);
        AppNotificationController.handleConnectionStateChange(context, false, true, "Reconnecting again...");
        Assert.assertNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));

        // Recover to connected -> clears network alert & posts Connection Restored transient alert
        AppNotificationController.handleConnectionStateChange(context, true, false, "Connected");
        Assert.assertNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));
        Assert.assertNotNull(shadowNm.getNotification(AppNotificationController.NOTIFICATION_ID_CONNECTION_EVENT));

        // Background Sync Notification Visibility OFF -> suppresses transient reconnection banners without blocking sync config
        NotificationRepository.getInstance(context).update(cfg -> cfg.toBuilder()
                .setBackgroundSyncNotificationVisible(false)
                .setKeepBackgroundSyncActiveWhenHidden(true)
                .build());
        AppNotificationController.resetConnectionDebounceForTests();
        AppNotificationController.handleConnectionStateChange(context, false, true, "Silent Reconnecting");
        Assert.assertNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));

        // Test notification with lock-screen privacy & disabled badges
        NotificationRepository.getInstance(context).update(cfg -> cfg.toBuilder()
                .setHideLockScreenContent(true)
                .setNotificationBadgesEnabled(false)
                .build());
        AppNotificationController.TestNotificationResult testRes =
                AppNotificationController.dispatchTestNotification(context);
        Assert.assertTrue(testRes.posted);

        Notification postedTest = shadowNm.getNotification(AppNotificationController.NOTIFICATION_ID_TEST);
        Assert.assertNotNull(postedTest);
        Assert.assertEquals(Notification.VISIBILITY_PRIVATE, postedTest.visibility);
        Assert.assertNotNull(postedTest.publicVersion);
        Assert.assertEquals(0, postedTest.number);
    }

    @Test
    public void openChatNotificationManager_initializesAllChannelsAndGroupsMessages() {
        NotificationChannelHelper.ensureAllChannels(context);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_INCOMING_CALLS));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_INCOMING_VIDEO_CALLS));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_MESSAGES));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_GROUP_MESSAGES));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_MISSED_CALLS));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_MISSED_VIDEO_CALLS));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_ANNOUNCEMENTS));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_APP_UPDATES));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_SECURITY_ALERTS));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_IMPORTANT_ACCOUNT));
        Assert.assertNotNull(nm.getNotificationChannel(Constants.CHANNEL_SYNC_PERSISTENT));

        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        nm.cancelAll();

        NotificationRepository.getInstance(context).update(cfg -> cfg.toBuilder()
                .setNotificationGroupingEnabled(true)
                .setHideLockScreenContent(false)
                .build());

        OpenChatNotificationManager.INSTANCE.showMessageNotification(
                context,
                "direct_user1_user2",
                "user2",
                "Alice",
                "Hello from OpenChat!",
                "text",
                false
        );

        int convNotifId = Math.max(100, "direct_user1_user2".hashCode() & 0x7FFFFFFF);
        Notification directMsgNotif = shadowNm.getNotification(convNotifId);
        Notification summaryNotif = shadowNm.getNotification(AppNotificationController.SUMMARY_ID_MESSAGES);
        Assert.assertNotNull(directMsgNotif);
        Assert.assertNotNull(summaryNotif);
        Assert.assertEquals(AppNotificationController.GROUP_KEY_MESSAGES, directMsgNotif.getGroup());

        // Muted conversation suppresses message notification
        ConversationMuteManager.muteConversation(
                context, "direct_muted_chat", ConversationMuteManager.MuteDuration.TWENTY_FOUR_HOURS);
        OpenChatNotificationManager.INSTANCE.showMessageNotification(
                context,
                "direct_muted_chat",
                "user3",
                "Bob",
                "Should be muted",
                "text",
                false
        );
        int mutedNotifId = Math.max(100, "direct_muted_chat".hashCode() & 0x7FFFFFFF);
        Assert.assertNull(shadowNm.getNotification(mutedNotifId));
    }

    @Test
    public void soundNotificationActivity_launchesBindsPersistsAndReactsToLiveThemeChange() {
        ActivityController<SoundNotificationActivity> controller =
                Robolectric.buildActivity(SoundNotificationActivity.class).setup();
        try {
            SoundNotificationActivity activity = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            MaterialSwitch mandatoryCalls = activity.findViewById(R.id.switch_mandatory_incoming_calls);
            MaterialSwitch masterSound = activity.findViewById(R.id.switch_master_sound);
            MaterialSwitch bgSyncVisible = activity.findViewById(R.id.switch_bg_sync_visible);
            MaterialSwitch ascendingSwitch = activity.findViewById(R.id.switch_ascending_ringtone);
            MaterialSwitch respectRingerSwitch = activity.findViewById(R.id.switch_respect_device_ringer);
            MaterialSwitch cooldownSwitch = activity.findViewById(R.id.switch_notif_sound_cooldown);
            Slider callVolumeSlider = activity.findViewById(R.id.slider_call_ringtone_volume);
            Slider generalVolumeSlider = activity.findViewById(R.id.slider_general_volume);
            View root = activity.findViewById(R.id.sound_notif_root);
            View headerContainer = activity.findViewById(R.id.layout_sound_notif_header);
            View toolbar = activity.findViewById(R.id.toolbar_sound_notification);
            TextView mandatoryTitle = activity.findViewById(R.id.text_mandatory_calls_title);
            TextView mandatoryBadge = activity.findViewById(R.id.badge_mandatory_calls);

            Assert.assertNotNull(mandatoryCalls);
            Assert.assertTrue(mandatoryCalls.isChecked());
            Assert.assertFalse(mandatoryCalls.isEnabled());
            Assert.assertNotNull(headerContainer);
            Assert.assertNotNull(toolbar);
            Assert.assertNotNull(ascendingSwitch);
            Assert.assertNotNull(respectRingerSwitch);
            Assert.assertNotNull(cooldownSwitch);

            // Verify top display-cutout inset applies to header wrapper, keeping 56dp toolbar aligned
            WindowInsetsCompat testInsets = new WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 72, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 120, 0, 0))
                    .build();
            ViewCompat.dispatchApplyWindowInsets(root, testInsets);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            float density = activity.getResources().getDisplayMetrics().density;
            int expectedToolbarPx = Math.round(56f * density);
            Assert.assertEquals(120, headerContainer.getPaddingTop());
            Assert.assertEquals(0, toolbar.getPaddingTop());
            Assert.assertEquals(expectedToolbarPx, toolbar.getLayoutParams().height);

            // Verify Protected badge sits inside the vertical column below its title (never squished beside it)
            Assert.assertSame(mandatoryTitle.getParent(), mandatoryBadge.getParent());
            ViewGroup badgeParent = (ViewGroup) mandatoryBadge.getParent();
            Assert.assertTrue(badgeParent.indexOfChild(mandatoryBadge) > badgeParent.indexOfChild(mandatoryTitle));
            Assert.assertEquals(1, mandatoryBadge.getMaxLines());

            // Toggle new ringtone & ringer switches and verify persistence
            ascendingSwitch.setChecked(false);
            respectRingerSwitch.setChecked(false);
            cooldownSwitch.setChecked(false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertFalse(NotificationRepository.getInstance(context).getConfig().ascendingCallRingtone);
            Assert.assertFalse(NotificationRepository.getInstance(context).getConfig().respectDeviceRingerMode);
            Assert.assertFalse(NotificationRepository.getInstance(context).getConfig().notificationSoundCooldownEnabled);

            // Toggle master sound switch and verify persistence + visual dim hierarchy
            Assert.assertTrue(masterSound.isChecked());
            masterSound.setChecked(false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertFalse(NotificationRepository.getInstance(context).getConfig().masterNotificationSoundEnabled);
            Assert.assertFalse(generalVolumeSlider.isEnabled());

            // Toggle background sync visibility switch off
            bgSyncVisible.setChecked(false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertFalse(NotificationRepository.getInstance(context).getConfig().backgroundSyncNotificationVisible);
            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().keepBackgroundSyncActiveWhenHidden);

            // Adjust sliders and verify labels
            callVolumeSlider.setValue(60f);
            generalVolumeSlider.setValue(40f);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            TextView callVolLabel = activity.findViewById(R.id.text_call_ringtone_volume_value);
            TextView genVolLabel = activity.findViewById(R.id.text_general_volume_value);
            Assert.assertEquals("60%", callVolLabel.getText().toString());
            Assert.assertEquals("40%", genVolLabel.getText().toString());

            // Live Dynamic Theme switch must preserve notification preferences
            ServiceLocator.INSTANCE.getThemeManager().setThemeMode(AppThemeMode.DARK, null);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertFalse(NotificationRepository.getInstance(context).getConfig().masterNotificationSoundEnabled);

            // Click Restore Defaults -> confirm AlertDialog -> resets config
            activity.findViewById(R.id.btn_restore_notification_defaults).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            AlertDialog restoreDialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            Assert.assertNotNull(restoreDialog);
            restoreDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().masterNotificationSoundEnabled);
            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().backgroundSyncNotificationVisible);
            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().ascendingCallRingtone);
            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().respectDeviceRingerMode);
            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().notificationSoundCooldownEnabled);

            // Click Send Test Notification -> dispatches notification without error
            activity.findViewById(R.id.btn_test_notification).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            Assert.assertNotNull(Shadows.shadowOf(nm).getNotification(AppNotificationController.NOTIFICATION_ID_TEST));
        } finally {
            controller.pause().stop().destroy();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    public void settingsFragment_opensSoundNotificationActivity() {
        ActivityController<FragmentActivity> controller = Robolectric.buildActivity(FragmentActivity.class).setup();
        try {
            FragmentActivity host = controller.get();
            SettingsFragment fragment = new SettingsFragment();
            host.getSupportFragmentManager()
                    .beginTransaction()
                    .replace(android.R.id.content, fragment)
                    .commitNow();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            View card = fragment.requireView().findViewById(R.id.card_sounds_notifications);
            Assert.assertNotNull(card);
            Assert.assertEquals(View.VISIBLE, card.getVisibility());

            card.performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            Intent next = Shadows.shadowOf(host).getNextStartedActivity();
            Assert.assertNotNull(next);
            Assert.assertEquals(SoundNotificationActivity.class.getName(), next.getComponent().getClassName());
        } finally {
            controller.pause().stop().destroy();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    public void livePolicySync_clearsSuppressedNotificationsAndControlsKeepAliveService() {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        nm.cancelAll();

        NotificationRepository repo = NotificationRepository.getInstance(context);

        // 1. Disabling notificationGroupingEnabled immediately cancels active message summary
        OpenChatNotificationManager.INSTANCE.showMessageNotification(
                context, "direct_u1_u2", "u2", "Dana", "Ping!", "text", false
        );
        Assert.assertNotNull(shadowNm.getNotification(AppNotificationController.SUMMARY_ID_MESSAGES));
        repo.update(cfg -> cfg.toBuilder().setNotificationGroupingEnabled(false).build());
        Assert.assertNull(shadowNm.getNotification(AppNotificationController.SUMMARY_ID_MESSAGES));

        // 2. Disabling MISSED_AUDIO_CALLS immediately cancels active missed call notification (ID 201)
        Notification missedCall = new NotificationCompat.Builder(context, Constants.CHANNEL_MISSED_CALLS)
                .setSmallIcon(R.drawable.ic_notifications_24)
                .setContentTitle("Missed audio call")
                .build();
        nm.notify(201, missedCall);
        Assert.assertNotNull(shadowNm.getNotification(201));
        repo.update(cfg -> cfg.toBuilder()
                .setCategoryPreference(
                        NotificationCategory.MISSED_AUDIO_CALLS,
                        new NotificationConfig.CategoryPreference(false, true, true)
                )
                .build());
        Assert.assertNull(shadowNm.getNotification(201));

        // 3. Disabling backgroundSyncNotificationVisible immediately cancels network & connection alerts
        nm.notify(Constants.NOTIFICATION_ID_NETWORK, missedCall);
        nm.notify(AppNotificationController.NOTIFICATION_ID_CONNECTION_EVENT, missedCall);
        repo.update(cfg -> cfg.toBuilder()
                .setBackgroundSyncNotificationVisible(false)
                .setKeepBackgroundSyncActiveWhenHidden(true)
                .build());
        Assert.assertNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));
        Assert.assertNull(shadowNm.getNotification(AppNotificationController.NOTIFICATION_ID_CONNECTION_EVENT));
        Assert.assertTrue(OpenChatKeepAliveService.shouldRunService(context));

        // 4. Disabling BOTH backgroundSyncNotificationVisible and keepBackgroundSyncActiveWhenHidden stops keep-alive service
        while (Shadows.shadowOf((Application) context).getNextStoppedService() != null) {
            // drain
        }
        repo.update(cfg -> cfg.toBuilder().setKeepBackgroundSyncActiveWhenHidden(false).build());
        Assert.assertFalse(OpenChatKeepAliveService.shouldRunService(context));
        Intent stopped = Shadows.shadowOf((Application) context).getNextStoppedService();
        Assert.assertNotNull(stopped);
        Assert.assertEquals(OpenChatKeepAliveService.class.getName(), stopped.getComponent().getClassName());

        // 5. Turning OFF suppressRepeatedReconnectionAlerts clears debounce for immediate next alert
        repo.update(cfg -> cfg.toBuilder()
                .setBackgroundSyncNotificationVisible(true)
                .setSuppressRepeatedReconnectionAlerts(true)
                .build());
        AppNotificationController.resetConnectionDebounceForTests();
        AppNotificationController.handleConnectionStateChange(context, false, true, "Reconnecting 1");
        Assert.assertNotNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));
        nm.cancel(Constants.NOTIFICATION_ID_NETWORK);

        repo.update(cfg -> cfg.toBuilder().setSuppressRepeatedReconnectionAlerts(false).build());
        AppNotificationController.handleConnectionStateChange(context, false, true, "Reconnecting 2");
        Assert.assertNotNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));
    }

    @Test
    public void soundNotificationActivity_liveSubtitlesRowClickAndSystemBroadcasts() {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        shadowNm.setNotificationPolicyAccessGranted(true);
        am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);

        ActivityController<SoundNotificationActivity> controller =
                Robolectric.buildActivity(SoundNotificationActivity.class).setup();
        try {
            SoundNotificationActivity activity = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            // Full-row click toggles Lock Screen Privacy and updates live subtitle
            View rowLockscreen = activity.findViewById(R.id.row_hide_lockscreen);
            MaterialSwitch switchLockscreen = activity.findViewById(R.id.switch_hide_lockscreen);
            TextView descLockscreen = activity.findViewById(R.id.text_lockscreen_privacy_desc);
            Assert.assertFalse(switchLockscreen.isChecked());
            Assert.assertEquals(
                    activity.getString(R.string.sound_notif_live_lockscreen_off),
                    descLockscreen.getText().toString()
            );
            rowLockscreen.performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertTrue(switchLockscreen.isChecked());
            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().hideLockScreenContent);
            Assert.assertEquals(
                    activity.getString(R.string.sound_notif_live_lockscreen_on),
                    descLockscreen.getText().toString()
            );

            // Full-row click toggles Background Sync Visibility OFF -> disables dependent sub-toggles
            View rowBgVisible = activity.findViewById(R.id.row_bg_sync_visible);
            MaterialSwitch switchReconnecting = activity.findViewById(R.id.switch_reconnecting_notif);
            MaterialSwitch switchReconnSound = activity.findViewById(R.id.switch_reconnection_sound);
            MaterialSwitch switchRestored = activity.findViewById(R.id.switch_connection_restored);
            MaterialSwitch switchLost = activity.findViewById(R.id.switch_connection_lost);
            TextView descReconnecting = activity.findViewById(R.id.text_reconnecting_desc);
            TextView descKeepActive = activity.findViewById(R.id.text_bg_sync_keep_active_desc);

            Assert.assertTrue(switchReconnecting.isEnabled());
            rowBgVisible.performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertFalse(switchReconnecting.isEnabled());
            Assert.assertFalse(switchReconnSound.isEnabled());
            Assert.assertFalse(switchRestored.isEnabled());
            Assert.assertFalse(switchLost.isEnabled());
            Assert.assertEquals(
                    activity.getString(R.string.sound_notif_live_bg_sub_hidden),
                    descReconnecting.getText().toString()
            );
            Assert.assertEquals(
                    activity.getString(R.string.sound_notif_live_bg_keep_active_running),
                    descKeepActive.getText().toString()
            );

            // Tap keep-active row OFF -> subtitle flips to Paused
            activity.findViewById(R.id.row_bg_sync_keep_active).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertEquals(
                    activity.getString(R.string.sound_notif_live_bg_keep_active_paused),
                    descKeepActive.getText().toString()
            );

            // Live Ringer mode & DND system broadcasts refresh subtitles immediately
            am.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
            activity.sendBroadcast(new Intent(AudioManager.RINGER_MODE_CHANGED_ACTION).setPackage(context.getPackageName()));
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);
            activity.sendBroadcast(new Intent(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED).setPackage(context.getPackageName()));
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            TextView descRinger = activity.findViewById(R.id.text_respect_ringer_desc);
            TextView descDnd = activity.findViewById(R.id.text_respect_dnd_desc);
            Assert.assertTrue(descRinger.getText().toString().contains(
                    activity.getString(R.string.sound_notif_ringer_mode_vibrate)
            ));
            Assert.assertEquals(
                    activity.getString(R.string.sound_notif_live_dnd_on_active),
                    descDnd.getText().toString()
            );
        } finally {
            am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
            controller.pause().stop().destroy();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    public void pickerDialogs_areCompactScrollableAndUpdateLiveState() {
        ActivityController<SoundNotificationActivity> controller =
                Robolectric.buildActivity(SoundNotificationActivity.class).setup();
        try {
            SoundNotificationActivity activity = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            // 1. Call Ringtone Picker dialog: MaxHeightRecyclerView + visible side-by-side shortcut buttons + Save/Cancel
            activity.findViewById(R.id.row_call_ringtone_picker).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            AlertDialog soundDialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            Assert.assertNotNull(soundDialog);
            MaxHeightRecyclerView soundList = soundDialog.findViewById(R.id.recycler_sound_options);
            View btnBrowse = soundDialog.findViewById(R.id.btn_browse_device_sounds);
            View btnCustom = soundDialog.findViewById(R.id.btn_choose_custom_audio);
            Assert.assertNotNull(soundList);
            Assert.assertTrue(soundList.getMaxHeightPx() > 0);
            Assert.assertNotNull(btnBrowse);
            Assert.assertEquals(View.VISIBLE, btnBrowse.getVisibility());
            Assert.assertNotNull(btnCustom);
            Assert.assertEquals(View.VISIBLE, btnCustom.getVisibility());
            Assert.assertNotNull(soundDialog.getButton(DialogInterface.BUTTON_POSITIVE));
            Assert.assertNotNull(soundDialog.getButton(DialogInterface.BUTTON_NEGATIVE));
            soundDialog.dismiss();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            // 2. Call Vibration Pattern Picker dialog: MaxHeightRecyclerView + Save/Cancel
            activity.findViewById(R.id.row_call_vibration_pattern).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            AlertDialog vibDialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            Assert.assertNotNull(vibDialog);
            MaxHeightRecyclerView vibList = vibDialog.findViewById(R.id.recycler_vibration_patterns);
            Assert.assertNotNull(vibList);
            Assert.assertTrue(vibList.getMaxHeightPx() > 0);
            Assert.assertNotNull(vibDialog.getButton(DialogInterface.BUTTON_POSITIVE));
            vibDialog.dismiss();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            // 3. Quiet Hours dialog: NestedScrollView + live status pill updating on row tap + Save persists
            activity.findViewById(R.id.row_quiet_hours).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            AlertDialog quietDialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            Assert.assertNotNull(quietDialog);
            NestedScrollView scroll = quietDialog.findViewById(R.id.scroll_quiet_hours_dialog);
            TextView statusPill = quietDialog.findViewById(R.id.text_quiet_dialog_status);
            View enableRow = quietDialog.findViewById(R.id.row_dialog_quiet_enable);
            MaterialSwitch quietSwitch = quietDialog.findViewById(R.id.switch_dialog_quiet_enabled);
            Assert.assertNotNull(scroll);
            Assert.assertEquals(activity.getString(R.string.sound_notif_quiet_status_off), statusPill.getText().toString());

            enableRow.performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertTrue(quietSwitch.isChecked());
            String pillAfter = statusPill.getText().toString();
            Assert.assertTrue(
                    pillAfter.equals(activity.getString(R.string.sound_notif_quiet_status_active))
                            || pillAfter.equals(activity.getString(R.string.sound_notif_quiet_status_scheduled))
            );
            quietDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertTrue(NotificationRepository.getInstance(context).getConfig().quietHoursEnabled);
        } finally {
            controller.pause().stop().destroy();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    public void notificationChannelHelper_migratesToSilentV2DeletesLegacyAndKeepsOnlyTwoBackendChannels() {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);

        // Simulate noisy legacy v1 + Firebase fallback channels from an earlier app install
        String[] legacyIds = new String[]{
                "openchat_messages",
                "openchat_incoming_calls",
                "video_call_incoming",
                "openchat_network",
                "openchat_sync_persistent",
                "openchat_calls",
                "fcm_fallback_notification_channel"
        };
        for (String id : legacyIds) {
            NotificationChannel legacy = new NotificationChannel(id, "Legacy " + id, NotificationManager.IMPORTANCE_HIGH);
            legacy.enableVibration(true);
            nm.createNotificationChannel(legacy);
            Assert.assertNotNull(nm.getNotificationChannel(id));
        }

        // Re-run ensureAllChannels -> deletes every legacy/fallback channel and keeps only silent v2 channels
        NotificationChannelHelper.ensureAllChannels(context);

        for (String id : legacyIds) {
            Assert.assertNull("Legacy channel should be removed: " + id, nm.getNotificationChannel(id));
        }

        int backendStatusChannelCount = 0;
        for (NotificationChannel ch : nm.getNotificationChannels()) {
            Assert.assertTrue("Unexpected stale channel: " + ch.getId(),
                    NotificationChannelHelper.ACTIVE_CHANNEL_IDS.contains(ch.getId()));
            Assert.assertNull("Channel must be silent by default: " + ch.getId(), ch.getSound());
            Assert.assertFalse("Channel must disable OS vibration by default: " + ch.getId(), ch.shouldVibrate());

            if (Constants.CHANNEL_NETWORK.equals(ch.getId())
                    || Constants.CHANNEL_SYNC_PERSISTENT.equals(ch.getId())) {
                backendStatusChannelCount++;
            }
        }
        Assert.assertEquals(2, backendStatusChannelCount);

        NotificationChannel reconnecting = nm.getNotificationChannel(Constants.CHANNEL_NETWORK);
        NotificationChannel syncing = nm.getNotificationChannel(Constants.CHANNEL_SYNC_PERSISTENT);
        Assert.assertNotNull(reconnecting);
        Assert.assertNotNull(syncing);
        Assert.assertEquals("Reconnecting", reconnecting.getName().toString());
        Assert.assertEquals("Syncing", syncing.getName().toString());
    }

    @Test
    public void osChannelSoundAndVibration_suppressesInAppDuplicateFeedback() {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannelHelper.ensureAllChannels(context);

        // Default v2 channel has no OS sound/vibration -> in-app SoundManager/VibrationManager own feedback
        Assert.assertFalse(NotificationChannelHelper.hasSystemChannelSound(context, Constants.CHANNEL_MESSAGES));
        Assert.assertFalse(NotificationChannelHelper.hasSystemChannelVibration(context, Constants.CHANNEL_MESSAGES));

        AppNotificationController.TestNotificationResult defaultRes =
                AppNotificationController.dispatchTestNotification(context);
        Assert.assertTrue(defaultRes.posted);
        Assert.assertTrue(defaultRes.playedSound);
        Assert.assertTrue(defaultRes.vibrated);

        // Simulate user assigning a custom sound & enabling vibration directly in Android OS channel settings
        NotificationChannel msgChannel = nm.getNotificationChannel(Constants.CHANNEL_MESSAGES);
        Assert.assertNotNull(msgChannel);
        msgChannel.setSound(
                Uri.parse("content://settings/system/notification_sound"),
                new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .build()
        );
        msgChannel.enableVibration(true);

        Assert.assertTrue(NotificationChannelHelper.hasSystemChannelSound(context, Constants.CHANNEL_MESSAGES));
        Assert.assertTrue(NotificationChannelHelper.hasSystemChannelVibration(context, Constants.CHANNEL_MESSAGES));

        // When OS channel already plays sound & vibration, in-app feedback stands down so no double playback occurs
        AppNotificationController.TestNotificationResult osOwnedRes =
                AppNotificationController.dispatchTestNotification(context);
        Assert.assertTrue(osOwnedRes.posted);
        Assert.assertFalse(osOwnedRes.playedSound);
        Assert.assertFalse(osOwnedRes.vibrated);

        // Restore silent v2 state for subsequent tests
        msgChannel.setSound(null, null);
        msgChannel.enableVibration(false);
    }

    @Test
    public void connectionNotifications_routeToReconnectingAndSyncingAndAutoHide() {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        nm.cancelAll();
        AppNotificationController.resetConnectionDebounceForTests();

        // 1. Disconnected / Reconnecting -> uses Reconnecting channel with 7s auto-hide
        AppNotificationController.handleConnectionStateChange(context, false, true, "Reconnecting to server...");
        Notification reconnectNotif = shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK);
        Assert.assertNotNull(reconnectNotif);
        Assert.assertEquals(Constants.CHANNEL_NETWORK, reconnectNotif.getChannelId());
        Assert.assertEquals(AppNotificationController.RECONNECTING_AUTO_HIDE_MS, reconnectNotif.getTimeoutAfter());
        Assert.assertTrue(AppNotificationController.RECONNECTING_AUTO_HIDE_MS >= 5_000L
                && AppNotificationController.RECONNECTING_AUTO_HIDE_MS <= 10_000L);

        // Advance main looper past 7s -> automatically removed without user interaction
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AppNotificationController.RECONNECTING_AUTO_HIDE_MS));
        Assert.assertNull(shadowNm.getNotification(Constants.NOTIFICATION_ID_NETWORK));

        // 2. Reconnected -> uses Syncing channel with 6s auto-hide
        AppNotificationController.handleConnectionStateChange(context, true, false, "Connected");
        Notification syncNotif = shadowNm.getNotification(AppNotificationController.NOTIFICATION_ID_CONNECTION_EVENT);
        Assert.assertNotNull(syncNotif);
        Assert.assertEquals(Constants.CHANNEL_SYNC_PERSISTENT, syncNotif.getChannelId());
        Assert.assertEquals(AppNotificationController.SYNCING_AUTO_HIDE_MS, syncNotif.getTimeoutAfter());
        Assert.assertTrue(AppNotificationController.SYNCING_AUTO_HIDE_MS >= 5_000L
                && AppNotificationController.SYNCING_AUTO_HIDE_MS <= 10_000L);

        // Advance main looper past 6s -> automatically removed without user interaction
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AppNotificationController.SYNCING_AUTO_HIDE_MS));
        Assert.assertNull(shadowNm.getNotification(AppNotificationController.NOTIFICATION_ID_CONNECTION_EVENT));

        // 3. Duplicate message delivery suppression within 2.5s window
        nm.cancelAll();
        OpenChatNotificationManager.resetDedupeForTests();
        OpenChatNotificationManager.INSTANCE.showMessageNotification(
                context, "direct_a_b", "user_b", "Bob", "Ping", "text", false);
        int convNotifId = Math.max(100, "direct_a_b".hashCode() & 0x7FFFFFFF);
        Assert.assertNotNull(shadowNm.getNotification(convNotifId));
        nm.cancel(convNotifId);
        // Immediate duplicate (e.g. FCM + RTDB delivering same message) is skipped
        OpenChatNotificationManager.INSTANCE.showMessageNotification(
                context, "direct_a_b", "user_b", "Bob", "Ping", "text", false);
        Assert.assertNull(shadowNm.getNotification(convNotifId));
    }

    @Test
    public void keepAliveService_usesSyncingChannelAndAutoHidesForegroundNotification() {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        nm.cancelAll();

        ServiceController<OpenChatKeepAliveService> controller =
                Robolectric.buildService(OpenChatKeepAliveService.class).create().startCommand(0, 0);
        try {
            OpenChatKeepAliveService service = controller.get();
            ShadowService shadowService = Shadows.shadowOf(service);

            Notification fgNotif = shadowService.getLastForegroundNotification();
            Assert.assertNotNull(fgNotif);
            Assert.assertEquals(Constants.CHANNEL_SYNC_PERSISTENT, fgNotif.getChannelId());
            Assert.assertEquals(AppNotificationController.SYNCING_AUTO_HIDE_MS, fgNotif.getTimeoutAfter());
            Assert.assertFalse(shadowService.isForegroundStopped());

            // Advance main looper by 6s -> detaches foreground notification automatically while keeping service alive
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AppNotificationController.SYNCING_AUTO_HIDE_MS));
            Assert.assertTrue(shadowService.isForegroundStopped());
            Assert.assertNull(shadowNm.getNotification(OpenChatKeepAliveService.NOTIFICATION_ID_KEEP_ALIVE));
            Assert.assertTrue(OpenChatKeepAliveService.isRunning());
        } finally {
            controller.destroy();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }
}
