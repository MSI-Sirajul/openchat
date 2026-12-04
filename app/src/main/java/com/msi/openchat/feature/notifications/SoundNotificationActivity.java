package com.msi.openchat.feature.notifications;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.databinding.ActivitySoundNotificationBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.notification.AppNotificationController;
import com.msi.openchat.core.notification.ConversationMuteManager;
import com.msi.openchat.core.notification.NotificationChannelHelper;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.NotificationRepository;
import com.msi.openchat.core.notification.QuietHoursScheduler;
import com.msi.openchat.core.notification.SoundAssetOption;
import com.msi.openchat.core.notification.SoundManager;
import com.msi.openchat.core.notification.SoundSourceType;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemedActivity;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Full-screen edge-to-edge Sound & Notification Management screen implemented strictly
 * with Java + XML and integrated with OpenChat's Dynamic Theme Engine.
 * Syncs live system state (Ringer mode, Android DND, Quiet Hours clock tick) and applies
 * immediate real-time notification policy updates on every toggle.
 */
public class SoundNotificationActivity extends ThemedActivity {

    private static final float ALPHA_ENABLED = 1.0f;
    private static final float ALPHA_DISABLED = 0.48f;

    private static final Set<ThemeDomain> DOMAINS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            ThemeDomain.GLOBAL,
            ThemeDomain.COMPONENTS,
            ThemeDomain.SYSTEM_BARS
    )));

    private ActivitySoundNotificationBinding binding;
    private NotificationRepository repository;
    private NotificationCategoryAdapter categoryAdapter;

    private boolean isBindingUi = false;
    private boolean pendingCustomAudioIsRingtone = true;
    private boolean isPreviewingCallRingtone = false;
    private boolean isPreviewingGeneralSound = false;
    private boolean systemReceiverRegistered = false;

    private final NotificationRepository.ConfigListener configListener =
            config -> runOnUiThread(() -> renderConfig(config));

    private final BroadcastReceiver systemStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (binding != null && repository != null) {
                renderConfig(repository.getConfig());
            }
        }
    };

    private final ActivityResultLauncher<String[]> customAudioPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            this::handleCustomAudioPicked
    );

    private final ActivityResultLauncher<Intent> deviceSoundPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                Intent data = result.getData();
                Uri pickedUri;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pickedUri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri.class);
                } else {
                    @SuppressWarnings("deprecation")
                    Uri legacyUri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
                    pickedUri = legacyUri;
                }
                handleDeviceSoundPicked(pickedUri, pendingCustomAudioIsRingtone);
            }
    );

    @NonNull
    @Override
    public Set<ThemeDomain> getThemeDomains() {
        return DOMAINS;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        binding = ActivitySoundNotificationBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        repository = NotificationRepository.getInstance(this);
        NotificationChannelHelper.ensureAllChannels(this);

        setupEdgeToEdgeInsets();
        setupToolbar();
        setupCategoryList();
        setupCallSectionListeners();
        setupGeneralSectionListeners();
        setupBackgroundSyncListeners();
        setupAdvancedListeners();
        setupActionButtons();

        ResolvedTheme currentTheme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
        onThemeChanged(currentTheme, DOMAINS);

        repository.addListener(configListener, true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerSystemStateReceiver();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderConfig(repository.getConfig());
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterSystemStateReceiver();
        stopActivePreview();
    }

    @Override
    protected void onDestroy() {
        unregisterSystemStateReceiver();
        if (repository != null) {
            repository.removeListener(configListener);
        }
        stopActivePreview();
        super.onDestroy();
    }

    private void registerSystemStateReceiver() {
        if (systemReceiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
        filter.addAction(Intent.ACTION_TIME_TICK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            filter.addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED);
        }
        try {
            ContextCompat.registerReceiver(this, systemStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
            systemReceiverRegistered = true;
        } catch (Exception ignored) {
            systemReceiverRegistered = false;
        }
    }

    private void unregisterSystemStateReceiver() {
        if (!systemReceiverRegistered) return;
        try {
            unregisterReceiver(systemStateReceiver);
        } catch (Exception ignored) {
        } finally {
            systemReceiverRegistered = false;
        }
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolvedTheme, @NonNull Set<? extends ThemeDomain> changedDomains) {
        if (binding == null) return;
        SoundNotificationThemeApplier.apply(this, binding, resolvedTheme);
        if (categoryAdapter != null) {
            categoryAdapter.updateTheme(resolvedTheme);
        }
    }

    private void setupEdgeToEdgeInsets() {
        final float density = getResources().getDisplayMetrics().density;
        final int contentPadPx = (int) (16 * density);

        ViewCompat.setOnApplyWindowInsetsListener(binding.soundNotifRoot, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            binding.layoutSoundNotifHeader.setPadding(bars.left, bars.top, bars.right, 0);
            binding.layoutSoundNotifContent.setPadding(
                    contentPadPx + bars.left,
                    contentPadPx,
                    contentPadPx + bars.right,
                    contentPadPx + bars.bottom
            );
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.soundNotifRoot);
    }

    private void setupToolbar() {
        binding.toolbarSoundNotification.setNavigationOnClickListener(v -> finish());
    }

    private void setupCategoryList() {
        categoryAdapter = new NotificationCategoryAdapter(
                repository.getConfig(),
                (category, updatedPref) -> repository.update(cfg ->
                        cfg.toBuilder().setCategoryPreference(category, updatedPref).build()
                )
        );
        binding.recyclerNotificationCategories.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerNotificationCategories.setAdapter(categoryAdapter);
        binding.recyclerNotificationCategories.setItemAnimator(null);
    }

    private void setupCallSectionListeners() {
        bindRowToggle(binding.rowCallRingtoneToggle, binding.switchCallRingtone);
        binding.switchCallRingtone.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setCallRingtoneEnabled(isChecked).build());
        });

        binding.rowCallRingtonePicker.setOnClickListener(v -> {
            stopActivePreview();
            ResolvedTheme theme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
            SoundPickerDialogHelper.show(
                    this,
                    repository.getConfig(),
                    theme,
                    true,
                    new SoundPickerDialogHelper.OnSoundSelectedListener() {
                        @Override
                        public void onSoundSelected(@NonNull SoundSourceType sourceType, @NonNull String soundId) {
                            repository.update(cfg -> cfg.toBuilder()
                                    .setCallRingtoneSource(sourceType)
                                    .setCallRingtoneId(soundId)
                                    .build());
                        }

                        @Override
                        public void onBrowseDeviceSoundsRequested() {
                            pendingCustomAudioIsRingtone = true;
                            launchDeviceRingtonePicker(true);
                        }

                        @Override
                        public void onChooseCustomAudioRequested() {
                            pendingCustomAudioIsRingtone = true;
                            customAudioPickerLauncher.launch(new String[]{"audio/*"});
                        }
                    }
            );
        });

        binding.btnPreviewCallRingtone.setOnClickListener(v -> togglePreview(true));

        binding.sliderCallRingtoneVolume.addOnChangeListener((slider, value, fromUser) -> {
            int pct = Math.round(value);
            binding.textCallRingtoneVolumeValue.setText(getString(R.string.sound_notif_volume_value, pct));
            if (fromUser && isPreviewingCallRingtone) {
                SoundManager.updatePreviewVolume(pct);
            }
        });
        binding.sliderCallRingtoneVolume.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {}

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                int pct = Math.round(slider.getValue());
                repository.update(cfg -> cfg.toBuilder().setCallRingtoneVolumePercent(pct).build());
            }
        });

        bindRowToggle(binding.rowAscendingRingtone, binding.switchAscendingRingtone);
        binding.switchAscendingRingtone.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setAscendingCallRingtone(isChecked).build());
        });

        bindRowToggle(binding.rowCallVibration, binding.switchCallVibration);
        binding.switchCallVibration.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setCallVibrationEnabled(isChecked).build());
        });

        binding.rowCallVibrationPattern.setOnClickListener(v -> {
            ResolvedTheme theme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
            VibrationPatternDialogHelper.show(
                    this,
                    repository.getConfig().callVibrationPattern,
                    theme,
                    true,
                    pattern -> repository.update(cfg -> cfg.toBuilder().setCallVibrationPattern(pattern).build())
            );
        });
    }

    private void setupGeneralSectionListeners() {
        bindRowToggle(binding.rowMasterSound, binding.switchMasterSound);
        binding.switchMasterSound.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setMasterNotificationSoundEnabled(isChecked).build());
        });

        bindRowToggle(binding.rowMasterVibration, binding.switchMasterVibration);
        binding.switchMasterVibration.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setMasterNotificationVibrationEnabled(isChecked).build());
        });

        binding.rowGeneralSoundPicker.setOnClickListener(v -> {
            stopActivePreview();
            ResolvedTheme theme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
            SoundPickerDialogHelper.show(
                    this,
                    repository.getConfig(),
                    theme,
                    false,
                    new SoundPickerDialogHelper.OnSoundSelectedListener() {
                        @Override
                        public void onSoundSelected(@NonNull SoundSourceType sourceType, @NonNull String soundId) {
                            repository.update(cfg -> cfg.toBuilder()
                                    .setNotificationSoundSource(sourceType)
                                    .setNotificationSoundId(soundId)
                                    .build());
                        }

                        @Override
                        public void onBrowseDeviceSoundsRequested() {
                            pendingCustomAudioIsRingtone = false;
                            launchDeviceRingtonePicker(false);
                        }

                        @Override
                        public void onChooseCustomAudioRequested() {
                            pendingCustomAudioIsRingtone = false;
                            customAudioPickerLauncher.launch(new String[]{"audio/*"});
                        }
                    }
            );
        });

        binding.btnPreviewGeneralSound.setOnClickListener(v -> togglePreview(false));

        binding.sliderGeneralVolume.addOnChangeListener((slider, value, fromUser) -> {
            int pct = Math.round(value);
            binding.textGeneralVolumeValue.setText(getString(R.string.sound_notif_volume_value, pct));
            if (fromUser && isPreviewingGeneralSound) {
                SoundManager.updatePreviewVolume(pct);
            }
        });
        binding.sliderGeneralVolume.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {}

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                int pct = Math.round(slider.getValue());
                repository.update(cfg -> cfg.toBuilder().setNotificationVolumePercent(pct).build());
            }
        });

        binding.rowGeneralVibrationPattern.setOnClickListener(v -> {
            ResolvedTheme theme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
            VibrationPatternDialogHelper.show(
                    this,
                    repository.getConfig().notificationVibrationPattern,
                    theme,
                    false,
                    pattern -> repository.update(cfg -> cfg.toBuilder().setNotificationVibrationPattern(pattern).build())
            );
        });

        bindRowToggle(binding.rowRespectDeviceRinger, binding.switchRespectDeviceRinger);
        binding.switchRespectDeviceRinger.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setRespectDeviceRingerMode(isChecked).build());
        });

        bindRowToggle(binding.rowNotifSoundCooldown, binding.switchNotifSoundCooldown);
        binding.switchNotifSoundCooldown.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setNotificationSoundCooldownEnabled(isChecked).build());
        });
    }

    private void setupBackgroundSyncListeners() {
        bindRowToggle(binding.rowBgSyncVisible, binding.switchBgSyncVisible);
        binding.switchBgSyncVisible.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setBackgroundSyncNotificationVisible(isChecked).build());
        });

        bindRowToggle(binding.rowBgSyncKeepActive, binding.switchBgSyncKeepActive);
        binding.switchBgSyncKeepActive.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setKeepBackgroundSyncActiveWhenHidden(isChecked).build());
        });

        bindRowToggle(binding.rowReconnectingNotif, binding.switchReconnectingNotif);
        binding.switchReconnectingNotif.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setReconnectingNotificationEnabled(isChecked).build());
        });

        bindRowToggle(binding.rowReconnectionSound, binding.switchReconnectionSound);
        binding.switchReconnectionSound.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setReconnectionSoundEnabled(isChecked).build());
        });

        bindRowToggle(binding.rowReconnectionVibration, binding.switchReconnectionVibration);
        binding.switchReconnectionVibration.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setReconnectionVibrationEnabled(isChecked).build());
        });

        bindRowToggle(binding.rowConnectionRestored, binding.switchConnectionRestored);
        binding.switchConnectionRestored.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setConnectionRestoredNotificationEnabled(isChecked).build());
        });

        bindRowToggle(binding.rowConnectionLost, binding.switchConnectionLost);
        binding.switchConnectionLost.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setConnectionLostNotificationEnabled(isChecked).build());
        });

        bindRowToggle(binding.rowSuppressRepeatedReconnect, binding.switchSuppressRepeatedReconnect);
        binding.switchSuppressRepeatedReconnect.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setSuppressRepeatedReconnectionAlerts(isChecked).build());
        });
    }

    private void setupAdvancedListeners() {
        binding.rowQuietHours.setOnClickListener(v -> {
            ResolvedTheme theme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
            QuietHoursDialogHelper.show(
                    this,
                    repository.getConfig(),
                    theme,
                    (enabled, startMinutes, endMinutes) -> repository.update(cfg -> cfg.toBuilder()
                            .setQuietHoursEnabled(enabled)
                            .setQuietHoursStartMinutes(startMinutes)
                            .setQuietHoursEndMinutes(endMinutes)
                            .build())
            );
        });

        bindRowToggle(binding.rowRespectDnd, binding.switchRespectDnd);
        binding.switchRespectDnd.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setRespectSystemDnd(isChecked).build());
        });

        bindRowToggle(binding.rowHideLockscreen, binding.switchHideLockscreen);
        binding.switchHideLockscreen.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setHideLockScreenContent(isChecked).build());
        });

        bindRowToggle(binding.rowBadgesEnabled, binding.switchBadgesEnabled);
        binding.switchBadgesEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setNotificationBadgesEnabled(isChecked).build());
        });

        bindRowToggle(binding.rowGroupingEnabled, binding.switchGroupingEnabled);
        binding.switchGroupingEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            repository.update(cfg -> cfg.toBuilder().setNotificationGroupingEnabled(isChecked).build());
        });

        binding.rowMutedConversations.setOnClickListener(v -> {
            int mutedCount = ConversationMuteManager.getActiveMutedCount(this);
            if (mutedCount <= 0) {
                Toast.makeText(this, R.string.sound_notif_muted_chats_none, Toast.LENGTH_SHORT).show();
                return;
            }
            ResolvedTheme theme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
            AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.sound_notif_unmute_all_title)
                    .setMessage(getString(R.string.sound_notif_unmute_all_msg, mutedCount))
                    .setPositiveButton(R.string.sound_notif_unmute_all_action, (d, w) -> {
                        ConversationMuteManager.unmuteAll(this);
                        Toast.makeText(this, R.string.sound_notif_unmute_all_done, Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.common_cancel, null)
                    .create();
            dialog.show();
            NotificationDialogStyler.styleShownDialog(this, dialog, theme);
        });
    }

    private void setupActionButtons() {
        binding.btnTestNotification.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            stopActivePreview();
            AppNotificationController.TestNotificationResult res = AppNotificationController.dispatchTestNotification(this);
            if (res.posted) {
                Toast.makeText(
                        this,
                        (res.playedSound || res.vibrated)
                                ? R.string.sound_notif_test_sent_full
                                : R.string.sound_notif_test_sent_silent,
                        Toast.LENGTH_SHORT
                ).show();
            }
        });

        binding.btnOsNotificationSettings.setOnClickListener(v -> openOsNotificationSettings());

        binding.btnRestoreNotificationDefaults.setOnClickListener(v -> {
            ResolvedTheme theme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
            AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.sound_notif_restore_title)
                    .setMessage(R.string.sound_notif_restore_message)
                    .setPositiveButton(R.string.sound_notif_restore_button, (d, which) -> {
                        stopActivePreview();
                        SoundManager.clearFallbackNotice();
                        repository.restoreDefaults();
                        NotificationChannelHelper.ensureAllChannels(this);
                        Toast.makeText(this, R.string.sound_notif_restore_done, Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.common_cancel, null)
                    .create();
            dialog.show();
            NotificationDialogStyler.styleShownDialog(this, dialog, theme);
        });
    }

    private void bindRowToggle(@NonNull View row, @NonNull MaterialSwitch sw) {
        row.setOnClickListener(v -> {
            if (!sw.isEnabled()) return;
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            sw.toggle();
        });
    }

    private void setCheckedSilently(@NonNull MaterialSwitch sw, boolean checked) {
        if (sw.isChecked() != checked) {
            sw.setChecked(checked);
        }
    }

    private void setRowSwitchEnabled(@NonNull View row, @NonNull MaterialSwitch sw, boolean enabled) {
        row.setEnabled(enabled);
        row.setClickable(enabled);
        row.setAlpha(enabled ? ALPHA_ENABLED : ALPHA_DISABLED);
        sw.setEnabled(enabled);
    }

    private void launchDeviceRingtonePicker(boolean isRingtone) {
        NotificationConfig cfg = repository.getConfig();
        int ringtoneType = isRingtone ? RingtoneManager.TYPE_RINGTONE : RingtoneManager.TYPE_NOTIFICATION;
        Intent intent = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, ringtoneType);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(isRingtone
                ? R.string.sound_notif_dialog_sound_title_call
                : R.string.sound_notif_dialog_sound_title_general));
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, !isRingtone);

        SoundSourceType currentSource = isRingtone ? cfg.callRingtoneSource : cfg.notificationSoundSource;
        String currentCustomUri = isRingtone ? cfg.callRingtoneCustomUri : cfg.notificationCustomUri;
        Uri existingUri = null;
        if ((currentSource == SoundSourceType.DEVICE_PICKED || currentSource == SoundSourceType.CUSTOM_URI)
                && currentCustomUri != null && !currentCustomUri.trim().isEmpty()) {
            existingUri = Uri.parse(currentCustomUri);
        } else if (currentSource == SoundSourceType.SYSTEM_DEFAULT) {
            existingUri = SoundManager.getActualSystemDefaultUri(this, isRingtone);
        }
        if (existingUri != null) {
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existingUri);
        }

        try {
            deviceSoundPickerLauncher.launch(intent);
        } catch (Exception e) {
            customAudioPickerLauncher.launch(new String[]{"audio/*"});
        }
    }

    private void handleDeviceSoundPicked(@Nullable Uri pickedUri, boolean isRingtone) {
        SoundManager.clearFallbackNotice();
        if (pickedUri == null) {
            if (isRingtone) {
                repository.update(cfg -> cfg.toBuilder()
                        .setCallRingtoneSource(SoundSourceType.SYSTEM_DEFAULT)
                        .build());
                return;
            }
            repository.update(cfg -> cfg.toBuilder()
                    .setNotificationSoundSource(SoundSourceType.SILENT)
                    .build());
            Toast.makeText(
                    this,
                    getString(R.string.sound_notif_custom_pick_success, getString(R.string.sound_notif_silent_tone)),
                    Toast.LENGTH_SHORT
            ).show();
            return;
        }

        String title = SoundManager.resolveRingtoneTitle(this, pickedUri);
        if (title == null || title.trim().isEmpty()) {
            title = repository.resolveDisplayName(pickedUri);
        }
        final String resolvedTitle = title;
        final String uriStr = pickedUri.toString();
        if (isRingtone) {
            repository.update(cfg -> cfg.toBuilder()
                    .setCallRingtoneSource(SoundSourceType.DEVICE_PICKED)
                    .setCallRingtoneCustomUri(uriStr)
                    .setCallRingtoneCustomTitle(resolvedTitle)
                    .build());
        } else {
            repository.update(cfg -> cfg.toBuilder()
                    .setNotificationSoundSource(SoundSourceType.DEVICE_PICKED)
                    .setNotificationCustomUri(uriStr)
                    .setNotificationCustomTitle(resolvedTitle)
                    .build());
        }
        Toast.makeText(this, getString(R.string.sound_notif_custom_pick_success, resolvedTitle), Toast.LENGTH_SHORT).show();
    }

    private void handleCustomAudioPicked(@Nullable Uri uri) {
        if (uri == null) return;
        NotificationRepository.CustomAudioPickResult result = repository.persistAndValidateCustomAudioUri(uri);
        if (!result.valid || result.uriString == null) {
            Toast.makeText(this, R.string.sound_notif_custom_pick_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        SoundManager.clearFallbackNotice();
        if (pendingCustomAudioIsRingtone) {
            repository.update(cfg -> cfg.toBuilder()
                    .setCallRingtoneSource(SoundSourceType.CUSTOM_URI)
                    .setCallRingtoneCustomUri(result.uriString)
                    .setCallRingtoneCustomTitle(result.title)
                    .build());
        } else {
            repository.update(cfg -> cfg.toBuilder()
                    .setNotificationSoundSource(SoundSourceType.CUSTOM_URI)
                    .setNotificationCustomUri(result.uriString)
                    .setNotificationCustomTitle(result.title)
                    .build());
        }
        String label = result.title != null ? result.title : "Audio";
        Toast.makeText(this, getString(R.string.sound_notif_custom_pick_success, label), Toast.LENGTH_SHORT).show();
    }

    private void togglePreview(boolean isRingtone) {
        NotificationConfig cfg = repository.getConfig();
        if (isRingtone && isPreviewingCallRingtone) {
            stopActivePreview();
            return;
        }
        if (!isRingtone && isPreviewingGeneralSound) {
            stopActivePreview();
            return;
        }

        stopActivePreview();
        isPreviewingCallRingtone = isRingtone;
        isPreviewingGeneralSound = !isRingtone;
        updatePreviewButtons();

        boolean started = SoundManager.playPreview(
                this,
                isRingtone ? cfg.callRingtoneSource : cfg.notificationSoundSource,
                isRingtone ? cfg.callRingtoneId : cfg.notificationSoundId,
                isRingtone ? cfg.callRingtoneCustomUri : cfg.notificationCustomUri,
                isRingtone ? cfg.callRingtoneVolumePercent : cfg.notificationVolumePercent,
                isRingtone,
                () -> runOnUiThread(() -> {
                    isPreviewingCallRingtone = false;
                    isPreviewingGeneralSound = false;
                    updatePreviewButtons();
                    updateCustomAudioWarningBanner(repository.getConfig());
                })
        );
        if (!started) {
            isPreviewingCallRingtone = false;
            isPreviewingGeneralSound = false;
            updatePreviewButtons();
        }
    }

    private void stopActivePreview() {
        isPreviewingCallRingtone = false;
        isPreviewingGeneralSound = false;
        SoundManager.stopPreview(this);
        if (binding != null) {
            updatePreviewButtons();
        }
    }

    private void updatePreviewButtons() {
        binding.btnPreviewCallRingtone.setText(isPreviewingCallRingtone
                ? R.string.sound_notif_preview_stop
                : R.string.sound_notif_preview_play);
        binding.btnPreviewCallRingtone.setIconResource(isPreviewingCallRingtone
                ? R.drawable.ic_pause_24
                : R.drawable.ic_play_24);

        binding.btnPreviewGeneralSound.setText(isPreviewingGeneralSound
                ? R.string.sound_notif_preview_stop
                : R.string.sound_notif_preview_play);
        binding.btnPreviewGeneralSound.setIconResource(isPreviewingGeneralSound
                ? R.drawable.ic_pause_24
                : R.drawable.ic_play_24);
    }

    private void renderConfig(@NonNull NotificationConfig cfg) {
        if (binding == null) return;
        isBindingUi = true;
        try {
            // Section 1: Call Sound & Vibration
            setCheckedSilently(binding.switchCallRingtone, cfg.callRingtoneEnabled);
            binding.textCallRingtoneValue.setText(formatSoundLabel(
                    cfg.callRingtoneSource,
                    cfg.callRingtoneId,
                    cfg.callRingtoneCustomTitle,
                    true
            ));
            float callVolSnapped = snapStep5(cfg.callRingtoneVolumePercent);
            if (binding.sliderCallRingtoneVolume.getValue() != callVolSnapped) {
                binding.sliderCallRingtoneVolume.setValue(callVolSnapped);
            }
            binding.textCallRingtoneVolumeValue.setText(getString(R.string.sound_notif_volume_value, cfg.callRingtoneVolumePercent));
            setCheckedSilently(binding.switchAscendingRingtone, cfg.ascendingCallRingtone);
            binding.textAscendingRingDesc.setText(cfg.ascendingCallRingtone
                    ? R.string.sound_notif_live_ascending_on
                    : R.string.sound_notif_live_ascending_off);
            setCheckedSilently(binding.switchCallVibration, cfg.callVibrationEnabled);
            binding.textCallVibPatternValue.setText(cfg.callVibrationPattern.titleRes);
            setCheckedSilently(binding.switchMandatoryIncomingCalls, true);
            binding.switchMandatoryIncomingCalls.setEnabled(false);

            boolean callAudioActive = cfg.callRingtoneEnabled;
            binding.rowCallRingtonePicker.setEnabled(callAudioActive);
            binding.rowCallRingtonePicker.setAlpha(callAudioActive ? ALPHA_ENABLED : ALPHA_DISABLED);
            binding.layoutCallVolumeSection.setAlpha(callAudioActive ? ALPHA_ENABLED : ALPHA_DISABLED);
            binding.sliderCallRingtoneVolume.setEnabled(callAudioActive);
            binding.btnPreviewCallRingtone.setEnabled(callAudioActive && cfg.callRingtoneVolumePercent > 0);
            setRowSwitchEnabled(binding.rowAscendingRingtone, binding.switchAscendingRingtone, callAudioActive);

            boolean callVibActive = cfg.callVibrationEnabled;
            binding.rowCallVibrationPattern.setEnabled(callVibActive);
            binding.rowCallVibrationPattern.setAlpha(callVibActive ? ALPHA_ENABLED : ALPHA_DISABLED);

            // Section 2: General Sound & Vibration
            setCheckedSilently(binding.switchMasterSound, cfg.masterNotificationSoundEnabled);
            setCheckedSilently(binding.switchMasterVibration, cfg.masterNotificationVibrationEnabled);
            binding.textGeneralSoundValue.setText(formatSoundLabel(
                    cfg.notificationSoundSource,
                    cfg.notificationSoundId,
                    cfg.notificationCustomTitle,
                    false
            ));
            float genVolSnapped = snapStep5(cfg.notificationVolumePercent);
            if (binding.sliderGeneralVolume.getValue() != genVolSnapped) {
                binding.sliderGeneralVolume.setValue(genVolSnapped);
            }
            binding.textGeneralVolumeValue.setText(getString(R.string.sound_notif_volume_value, cfg.notificationVolumePercent));
            binding.textGeneralVibPatternValue.setText(cfg.notificationVibrationPattern.titleRes);

            setCheckedSilently(binding.switchRespectDeviceRinger, cfg.respectDeviceRingerMode);
            String ringerModeLabel = formatDeviceRingerModeLabel();
            binding.textRespectRingerDesc.setText(getString(
                    cfg.respectDeviceRingerMode
                            ? R.string.sound_notif_live_ringer_on
                            : R.string.sound_notif_live_ringer_off,
                    ringerModeLabel
            ));

            setCheckedSilently(binding.switchNotifSoundCooldown, cfg.notificationSoundCooldownEnabled);
            binding.textSoundCooldownDesc.setText(cfg.notificationSoundCooldownEnabled
                    ? R.string.sound_notif_live_cooldown_on
                    : R.string.sound_notif_live_cooldown_off);

            boolean genAudioActive = cfg.masterNotificationSoundEnabled;
            boolean genHasTone = genAudioActive && cfg.notificationSoundSource != SoundSourceType.SILENT;
            binding.rowGeneralSoundPicker.setEnabled(genAudioActive);
            binding.rowGeneralSoundPicker.setAlpha(genAudioActive ? ALPHA_ENABLED : ALPHA_DISABLED);
            binding.layoutGeneralVolumeSection.setAlpha(genHasTone ? ALPHA_ENABLED : ALPHA_DISABLED);
            binding.sliderGeneralVolume.setEnabled(genHasTone);
            binding.btnPreviewGeneralSound.setEnabled(genHasTone && cfg.notificationVolumePercent > 0);
            setRowSwitchEnabled(binding.rowNotifSoundCooldown, binding.switchNotifSoundCooldown, genHasTone);

            boolean genVibActive = cfg.masterNotificationVibrationEnabled;
            binding.rowGeneralVibrationPattern.setEnabled(genVibActive);
            binding.rowGeneralVibrationPattern.setAlpha(genVibActive ? ALPHA_ENABLED : ALPHA_DISABLED);

            // Section 3: Categories (payload-diffed — preserves MaterialSwitch animations)
            categoryAdapter.updateConfig(cfg);

            // Section 4: Background Services & Connection
            boolean bgSyncVisible = cfg.backgroundSyncNotificationVisible;
            setCheckedSilently(binding.switchBgSyncVisible, bgSyncVisible);
            binding.textBgSyncVisibleDesc.setText(bgSyncVisible
                    ? R.string.sound_notif_live_bg_sync_visible_on
                    : R.string.sound_notif_live_bg_sync_visible_off);

            setCheckedSilently(binding.switchBgSyncKeepActive, cfg.keepBackgroundSyncActiveWhenHidden);
            if (!cfg.keepBackgroundSyncActiveWhenHidden) {
                binding.textBgSyncKeepActiveDesc.setText(R.string.sound_notif_live_bg_keep_active_paused);
            } else if (!bgSyncVisible) {
                binding.textBgSyncKeepActiveDesc.setText(R.string.sound_notif_live_bg_keep_active_running);
            } else {
                binding.textBgSyncKeepActiveDesc.setText(R.string.sound_notif_live_bg_keep_active_standby);
            }

            setCheckedSilently(binding.switchReconnectingNotif, cfg.reconnectingNotificationEnabled);
            setRowSwitchEnabled(binding.rowReconnectingNotif, binding.switchReconnectingNotif, bgSyncVisible);
            binding.textReconnectingDesc.setText(!bgSyncVisible
                    ? R.string.sound_notif_live_bg_sub_hidden
                    : (cfg.reconnectingNotificationEnabled
                            ? R.string.sound_notif_live_reconn_on
                            : R.string.sound_notif_live_reconn_off));

            setCheckedSilently(binding.switchConnectionRestored, cfg.connectionRestoredNotificationEnabled);
            setRowSwitchEnabled(binding.rowConnectionRestored, binding.switchConnectionRestored, bgSyncVisible);
            binding.textConnectionRestoredDesc.setText(!bgSyncVisible
                    ? R.string.sound_notif_live_bg_sub_hidden
                    : (cfg.connectionRestoredNotificationEnabled
                            ? R.string.sound_notif_live_restored_on
                            : R.string.sound_notif_live_restored_off));

            setCheckedSilently(binding.switchConnectionLost, cfg.connectionLostNotificationEnabled);
            setRowSwitchEnabled(binding.rowConnectionLost, binding.switchConnectionLost, bgSyncVisible);
            binding.textConnectionLostDesc.setText(!bgSyncVisible
                    ? R.string.sound_notif_live_bg_sub_hidden
                    : (cfg.connectionLostNotificationEnabled
                            ? R.string.sound_notif_live_lost_on
                            : R.string.sound_notif_live_lost_off));

            boolean anyConnAlert = cfg.reconnectingNotificationEnabled
                    || cfg.connectionRestoredNotificationEnabled
                    || cfg.connectionLostNotificationEnabled;

            boolean reconnSoundAllowed = bgSyncVisible && anyConnAlert && genHasTone;
            setCheckedSilently(binding.switchReconnectionSound, cfg.reconnectionSoundEnabled);
            setRowSwitchEnabled(binding.rowReconnectionSound, binding.switchReconnectionSound, reconnSoundAllowed);
            if (!bgSyncVisible) {
                binding.textReconnectionSoundDesc.setText(R.string.sound_notif_live_bg_sub_hidden);
            } else if (!anyConnAlert) {
                binding.textReconnectionSoundDesc.setText(R.string.sound_notif_live_reconn_alerts_off);
            } else if (!genHasTone) {
                binding.textReconnectionSoundDesc.setText(R.string.sound_notif_live_reconn_sound_blocked);
            } else {
                binding.textReconnectionSoundDesc.setText(cfg.reconnectionSoundEnabled
                        ? R.string.sound_notif_live_reconn_sound_on
                        : R.string.sound_notif_live_reconn_sound_off);
            }

            boolean reconnVibAllowed = bgSyncVisible && anyConnAlert && genVibActive;
            setCheckedSilently(binding.switchReconnectionVibration, cfg.reconnectionVibrationEnabled);
            setRowSwitchEnabled(binding.rowReconnectionVibration, binding.switchReconnectionVibration, reconnVibAllowed);
            if (!bgSyncVisible) {
                binding.textReconnectionVibDesc.setText(R.string.sound_notif_live_bg_sub_hidden);
            } else if (!anyConnAlert) {
                binding.textReconnectionVibDesc.setText(R.string.sound_notif_live_reconn_alerts_off);
            } else if (!genVibActive) {
                binding.textReconnectionVibDesc.setText(R.string.sound_notif_live_reconn_vib_blocked);
            } else {
                binding.textReconnectionVibDesc.setText(cfg.reconnectionVibrationEnabled
                        ? R.string.sound_notif_live_reconn_vib_on
                        : R.string.sound_notif_live_reconn_vib_off);
            }

            boolean suppressAllowed = bgSyncVisible
                    && (cfg.reconnectingNotificationEnabled || cfg.connectionLostNotificationEnabled);
            setCheckedSilently(binding.switchSuppressRepeatedReconnect, cfg.suppressRepeatedReconnectionAlerts);
            setRowSwitchEnabled(binding.rowSuppressRepeatedReconnect, binding.switchSuppressRepeatedReconnect, suppressAllowed);
            if (!bgSyncVisible) {
                binding.textSuppressReconnectDesc.setText(R.string.sound_notif_live_bg_sub_hidden);
            } else if (!suppressAllowed) {
                binding.textSuppressReconnectDesc.setText(R.string.sound_notif_live_reconn_alerts_off);
            } else {
                binding.textSuppressReconnectDesc.setText(cfg.suppressRepeatedReconnectionAlerts
                        ? R.string.sound_notif_live_suppress_on
                        : R.string.sound_notif_live_suppress_off);
            }

            // Section 5: Advanced
            if (cfg.quietHoursEnabled) {
                String startFmt = QuietHoursScheduler.formatMinutesOfDay(cfg.quietHoursStartMinutes);
                String endFmt = QuietHoursScheduler.formatMinutesOfDay(cfg.quietHoursEndMinutes);
                String activeTag = getString(QuietHoursScheduler.isQuietHoursActiveNow(this)
                        ? R.string.sound_notif_quiet_hours_yes
                        : R.string.sound_notif_quiet_hours_no);
                binding.textQuietHoursSummary.setText(getString(
                        R.string.sound_notif_quiet_hours_on,
                        startFmt,
                        endFmt,
                        activeTag
                ));
            } else {
                binding.textQuietHoursSummary.setText(R.string.sound_notif_quiet_hours_off);
            }

            setCheckedSilently(binding.switchRespectDnd, cfg.respectSystemDnd);
            boolean systemDndActive = QuietHoursScheduler.isSystemDndActive(this);
            if (!cfg.respectSystemDnd) {
                binding.textRespectDndDesc.setText(R.string.sound_notif_live_dnd_off);
            } else {
                binding.textRespectDndDesc.setText(systemDndActive
                        ? R.string.sound_notif_live_dnd_on_active
                        : R.string.sound_notif_live_dnd_on_idle);
            }

            setCheckedSilently(binding.switchHideLockscreen, cfg.hideLockScreenContent);
            binding.textLockscreenPrivacyDesc.setText(cfg.hideLockScreenContent
                    ? R.string.sound_notif_live_lockscreen_on
                    : R.string.sound_notif_live_lockscreen_off);

            setCheckedSilently(binding.switchBadgesEnabled, cfg.notificationBadgesEnabled);
            binding.textBadgesDesc.setText(cfg.notificationBadgesEnabled
                    ? R.string.sound_notif_live_badges_on
                    : R.string.sound_notif_live_badges_off);

            setCheckedSilently(binding.switchGroupingEnabled, cfg.notificationGroupingEnabled);
            binding.textGroupingDesc.setText(cfg.notificationGroupingEnabled
                    ? R.string.sound_notif_live_grouping_on
                    : R.string.sound_notif_live_grouping_off);

            int mutedCount = ConversationMuteManager.getActiveMutedCount(this);
            binding.textMutedConversationsSummary.setText(mutedCount > 0
                    ? getString(R.string.sound_notif_muted_chats_count, mutedCount)
                    : getString(R.string.sound_notif_muted_chats_none));

            updateCustomAudioWarningBanner(cfg);
            updatePreviewButtons();
        } finally {
            isBindingUi = false;
        }
    }

    @NonNull
    private String formatDeviceRingerModeLabel() {
        int mode = SoundManager.getDeviceRingerMode(this);
        if (mode == AudioManager.RINGER_MODE_SILENT) {
            return getString(R.string.sound_notif_ringer_mode_silent);
        }
        if (mode == AudioManager.RINGER_MODE_VIBRATE) {
            return getString(R.string.sound_notif_ringer_mode_vibrate);
        }
        return getString(R.string.sound_notif_ringer_mode_normal);
    }

    private void updateCustomAudioWarningBanner(@NonNull NotificationConfig cfg) {
        boolean customCallBroken = cfg.callRingtoneSource == SoundSourceType.CUSTOM_URI
                && !repository.isUriReadable(cfg.callRingtoneCustomUri);
        boolean customNotifBroken = cfg.notificationSoundSource == SoundSourceType.CUSTOM_URI
                && !repository.isUriReadable(cfg.notificationCustomUri);
        boolean showWarning = customCallBroken || customNotifBroken || SoundManager.didLastPlaybackFallback();
        binding.cardCustomAudioWarning.setVisibility(showWarning ? View.VISIBLE : View.GONE);
    }

    private float snapStep5(int value) {
        int clamped = Math.max(0, Math.min(100, value));
        return Math.round(clamped / 5f) * 5f;
    }

    @NonNull
    private String formatSoundLabel(
            @NonNull SoundSourceType source,
            @NonNull String soundId,
            @Nullable String customTitle,
            boolean isRingtone
    ) {
        if (source == SoundSourceType.SILENT) {
            return getString(R.string.sound_notif_silent_tone);
        }
        if (source == SoundSourceType.DEVICE_PICKED) {
            String title = (customTitle != null && !customTitle.trim().isEmpty()) ? customTitle : "Device Tone";
            return getString(R.string.sound_notif_device_prefix, title);
        }
        if (source == SoundSourceType.CUSTOM_URI) {
            String title = (customTitle != null && !customTitle.trim().isEmpty()) ? customTitle : "Custom Audio";
            return getString(R.string.sound_notif_custom_prefix, title);
        }
        if (source == SoundSourceType.BUILTIN) {
            SoundAssetOption opt = SoundAssetOption.findOrDefault(soundId, isRingtone);
            return getString(opt.titleRes);
        }
        String sysTitle = SoundManager.resolveSystemDefaultTitle(this, isRingtone);
        if (sysTitle != null && !sysTitle.trim().isEmpty()) {
            return getString(R.string.sound_notif_system_default_named, sysTitle);
        }
        return getString(R.string.sound_notif_system_default);
    }

    private void openOsNotificationSettings() {
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", getPackageName(), null));
            }
            startActivity(intent);
        } catch (Exception e) {
            Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(fallback);
        }
    }
}
