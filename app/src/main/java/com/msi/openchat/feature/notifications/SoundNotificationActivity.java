package com.msi.openchat.feature.notifications;

import android.content.Intent;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.databinding.ActivitySoundNotificationBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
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
 */
public class SoundNotificationActivity extends ThemedActivity {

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

    private final NotificationRepository.ConfigListener configListener = config -> runOnUiThread(() -> renderConfig(config));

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
    protected void onResume() {
        super.onResume();
        renderConfig(repository.getConfig());
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopActivePreview();
    }

    @Override
    protected void onDestroy() {
        if (repository != null) {
            repository.removeListener(configListener);
        }
        stopActivePreview();
        super.onDestroy();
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
        binding.switchCallRingtone.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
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

        binding.switchAscendingRingtone.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setAscendingCallRingtone(isChecked).build());
        });

        binding.switchCallVibration.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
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
        binding.switchMasterSound.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setMasterNotificationSoundEnabled(isChecked).build());
        });

        binding.switchMasterVibration.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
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

        binding.switchRespectDeviceRinger.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setRespectDeviceRingerMode(isChecked).build());
        });

        binding.switchNotifSoundCooldown.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setNotificationSoundCooldownEnabled(isChecked).build());
        });
    }

    private void setupBackgroundSyncListeners() {
        binding.switchBgSyncVisible.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setBackgroundSyncNotificationVisible(isChecked).build());
        });

        binding.switchBgSyncKeepActive.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setKeepBackgroundSyncActiveWhenHidden(isChecked).build());
        });

        binding.switchReconnectingNotif.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setReconnectingNotificationEnabled(isChecked).build());
        });

        binding.switchReconnectionSound.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setReconnectionSoundEnabled(isChecked).build());
        });

        binding.switchReconnectionVibration.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setReconnectionVibrationEnabled(isChecked).build());
        });

        binding.switchConnectionRestored.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setConnectionRestoredNotificationEnabled(isChecked).build());
        });

        binding.switchConnectionLost.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setConnectionLostNotificationEnabled(isChecked).build());
        });

        binding.switchSuppressRepeatedReconnect.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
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
                    (enabled, startMinutes, endMinutes) -> {
                        repository.update(cfg -> cfg.toBuilder()
                                .setQuietHoursEnabled(enabled)
                                .setQuietHoursStartMinutes(startMinutes)
                                .setQuietHoursEndMinutes(endMinutes)
                                .build());
                        QuietHoursScheduler.scheduleNextTransition(this);
                    }
            );
        });

        binding.switchRespectDnd.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setRespectSystemDnd(isChecked).build());
        });

        binding.switchHideLockscreen.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setHideLockScreenContent(isChecked).build());
            NotificationChannelHelper.ensureAllChannels(this);
        });

        binding.switchBadgesEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setNotificationBadgesEnabled(isChecked).build());
            NotificationChannelHelper.ensureAllChannels(this);
        });

        binding.switchGroupingEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            repository.update(cfg -> cfg.toBuilder().setNotificationGroupingEnabled(isChecked).build());
        });

        binding.rowMutedConversations.setOnClickListener(v -> {
            int mutedCount = ConversationMuteManager.getActiveMutedCount(this);
            if (mutedCount <= 0) {
                Toast.makeText(this, R.string.sound_notif_muted_chats_none, Toast.LENGTH_SHORT).show();
                return;
            }
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.sound_notif_unmute_all_title)
                    .setMessage(getString(R.string.sound_notif_unmute_all_msg, mutedCount))
                    .setPositiveButton(R.string.sound_notif_unmute_all_action, (d, w) -> {
                        ConversationMuteManager.unmuteAll(this);
                        Toast.makeText(this, R.string.sound_notif_unmute_all_done, Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.common_cancel, null)
                    .show();
        });
    }

    private void setupActionButtons() {
        binding.btnTestNotification.setOnClickListener(v -> {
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

        binding.btnRestoreNotificationDefaults.setOnClickListener(v ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.sound_notif_restore_title)
                        .setMessage(R.string.sound_notif_restore_message)
                        .setPositiveButton(R.string.sound_notif_restore_button, (d, which) -> {
                            stopActivePreview();
                            SoundManager.clearFallbackNotice();
                            repository.restoreDefaults();
                            NotificationChannelHelper.ensureAllChannels(this);
                            QuietHoursScheduler.scheduleNextTransition(this);
                            Toast.makeText(this, R.string.sound_notif_restore_done, Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton(R.string.common_cancel, null)
                        .show()
        );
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
            binding.switchCallRingtone.setChecked(cfg.callRingtoneEnabled);
            binding.textCallRingtoneValue.setText(formatSoundLabel(
                    cfg.callRingtoneSource,
                    cfg.callRingtoneId,
                    cfg.callRingtoneCustomTitle,
                    true
            ));
            binding.sliderCallRingtoneVolume.setValue(snapStep5(cfg.callRingtoneVolumePercent));
            binding.textCallRingtoneVolumeValue.setText(getString(R.string.sound_notif_volume_value, cfg.callRingtoneVolumePercent));
            binding.switchAscendingRingtone.setChecked(cfg.ascendingCallRingtone);
            binding.switchCallVibration.setChecked(cfg.callVibrationEnabled);
            binding.textCallVibPatternValue.setText(cfg.callVibrationPattern.titleRes);
            binding.switchMandatoryIncomingCalls.setChecked(true);
            binding.switchMandatoryIncomingCalls.setEnabled(false);

            boolean callAudioActive = cfg.callRingtoneEnabled;
            binding.rowCallRingtonePicker.setEnabled(callAudioActive);
            binding.rowCallRingtonePicker.setAlpha(callAudioActive ? 1.0f : 0.48f);
            binding.layoutCallVolumeSection.setAlpha(callAudioActive ? 1.0f : 0.48f);
            binding.sliderCallRingtoneVolume.setEnabled(callAudioActive);
            binding.btnPreviewCallRingtone.setEnabled(callAudioActive && cfg.callRingtoneVolumePercent > 0);
            binding.switchAscendingRingtone.setEnabled(callAudioActive);

            boolean callVibActive = cfg.callVibrationEnabled;
            binding.rowCallVibrationPattern.setEnabled(callVibActive);
            binding.rowCallVibrationPattern.setAlpha(callVibActive ? 1.0f : 0.48f);

            // Section 2: General Sound & Vibration
            binding.switchMasterSound.setChecked(cfg.masterNotificationSoundEnabled);
            binding.switchMasterVibration.setChecked(cfg.masterNotificationVibrationEnabled);
            binding.textGeneralSoundValue.setText(formatSoundLabel(
                    cfg.notificationSoundSource,
                    cfg.notificationSoundId,
                    cfg.notificationCustomTitle,
                    false
            ));
            binding.sliderGeneralVolume.setValue(snapStep5(cfg.notificationVolumePercent));
            binding.textGeneralVolumeValue.setText(getString(R.string.sound_notif_volume_value, cfg.notificationVolumePercent));
            binding.textGeneralVibPatternValue.setText(cfg.notificationVibrationPattern.titleRes);
            binding.switchRespectDeviceRinger.setChecked(cfg.respectDeviceRingerMode);
            binding.switchNotifSoundCooldown.setChecked(cfg.notificationSoundCooldownEnabled);

            boolean genAudioActive = cfg.masterNotificationSoundEnabled;
            boolean genHasTone = genAudioActive && cfg.notificationSoundSource != SoundSourceType.SILENT;
            binding.rowGeneralSoundPicker.setEnabled(genAudioActive);
            binding.rowGeneralSoundPicker.setAlpha(genAudioActive ? 1.0f : 0.48f);
            binding.layoutGeneralVolumeSection.setAlpha(genHasTone ? 1.0f : 0.48f);
            binding.sliderGeneralVolume.setEnabled(genHasTone);
            binding.btnPreviewGeneralSound.setEnabled(genHasTone && cfg.notificationVolumePercent > 0);
            binding.switchNotifSoundCooldown.setEnabled(genHasTone);

            boolean genVibActive = cfg.masterNotificationVibrationEnabled;
            binding.rowGeneralVibrationPattern.setEnabled(genVibActive);
            binding.rowGeneralVibrationPattern.setAlpha(genVibActive ? 1.0f : 0.48f);

            // Section 3: Categories
            categoryAdapter.updateConfig(cfg);

            // Section 4: Background Services & Connection
            binding.switchBgSyncVisible.setChecked(cfg.backgroundSyncNotificationVisible);
            binding.switchBgSyncKeepActive.setChecked(cfg.keepBackgroundSyncActiveWhenHidden);
            binding.switchReconnectingNotif.setChecked(cfg.reconnectingNotificationEnabled);
            binding.switchReconnectionSound.setChecked(cfg.reconnectionSoundEnabled);
            binding.switchReconnectionVibration.setChecked(cfg.reconnectionVibrationEnabled);
            binding.switchConnectionRestored.setChecked(cfg.connectionRestoredNotificationEnabled);
            binding.switchConnectionLost.setChecked(cfg.connectionLostNotificationEnabled);
            binding.switchSuppressRepeatedReconnect.setChecked(cfg.suppressRepeatedReconnectionAlerts);

            float syncRowAlpha = cfg.backgroundSyncNotificationVisible ? 1.0f : 0.55f;
            binding.rowReconnectingNotif.setAlpha(syncRowAlpha);
            binding.rowReconnectionSound.setAlpha(syncRowAlpha);
            binding.rowReconnectionVibration.setAlpha(syncRowAlpha);
            binding.rowConnectionLost.setAlpha(syncRowAlpha);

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

            binding.switchRespectDnd.setChecked(cfg.respectSystemDnd);
            binding.switchHideLockscreen.setChecked(cfg.hideLockScreenContent);
            binding.switchBadgesEnabled.setChecked(cfg.notificationBadgesEnabled);
            binding.switchGroupingEnabled.setChecked(cfg.notificationGroupingEnabled);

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
