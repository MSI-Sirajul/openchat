package com.msi.openchat;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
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
import com.msi.openchat.feature.notifications.SoundNotificationActivity;
import com.msi.openchat.feature.settings.SettingsFragment;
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
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowNotificationManager;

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
        SoundManager.clearFallbackNotice();
        AppNotificationController.initialize(context);
    }

    @After
    public void tearDown() {
        AppNotificationController.stopIncomingCallFeedback(context);
        SoundManager.stopPreview(context);
        SoundManager.clearFallbackNotice();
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
            Slider callVolumeSlider = activity.findViewById(R.id.slider_call_ringtone_volume);
            Slider generalVolumeSlider = activity.findViewById(R.id.slider_general_volume);
            View toolbar = activity.findViewById(R.id.toolbar_sound_notification);

            Assert.assertNotNull(mandatoryCalls);
            Assert.assertTrue(mandatoryCalls.isChecked());
            Assert.assertFalse(mandatoryCalls.isEnabled());
            Assert.assertNotNull(toolbar);

            // Toggle master sound switch and verify persistence
            Assert.assertTrue(masterSound.isChecked());
            masterSound.setChecked(false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Assert.assertFalse(NotificationRepository.getInstance(context).getConfig().masterNotificationSoundEnabled);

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
}
