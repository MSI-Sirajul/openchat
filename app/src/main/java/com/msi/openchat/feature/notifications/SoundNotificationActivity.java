package com.msi.openchat.feature.notifications;

import android.content.Intent;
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
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.R;
import com.example.databinding.ActivitySoundNotificationBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.notification.NotificationChannelHelper;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.NotificationRepository;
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
 * Full-screen edge-to-edge Sound & Notification Management screen implemented with Java + XML
 * and integrated with OpenChat's Dynamic Theme Engine.
 * Provides Call Sound & Vibration, Notification Sound & Vibration, a single Sync & Reconnecting
 * notification visibility toggle (keeping background sync & reconnect active at all times),
 * Notification Settings deep-link, and Reset all defaults.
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

    private boolean isBindingUi = false;
    private boolean pendingCustomAudioIsRingtone = true;
    private boolean isPreviewingCallRingtone = false;
    private boolean isPreviewingGeneralSound = false;

    private final NotificationRepository.ConfigListener configListener =
            config -> runOnUiThread(() -> renderConfig(config));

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
        setupCallSectionListeners();
        setupGeneralSectionListeners();
        setupSyncReconnectingListener();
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
    }

    private void setupEdgeToEdgeInsets() {
        final int contentPadHPx = getResources().getDimensionPixelSize(R.dimen.oc_page_padding_h);
        final int contentPadVPx = Math.round(16 * getResources().getDisplayMetrics().density);

        ViewCompat.setOnApplyWindowInsetsListener(binding.soundNotifRoot, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            binding.layoutSoundNotifHeader.setPadding(bars.left, bars.top, bars.right, 0);
            binding.layoutSoundNotifContent.setPadding(
                    contentPadHPx + bars.left,
                    contentPadVPx,
                    contentPadHPx + bars.right,
                    contentPadVPx + bars.bottom
            );
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.soundNotifRoot);
    }

    private void setupToolbar() {
        binding.toolbarSoundNotification.setNavigationOnClickListener(v -> finish());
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
    }

    private void setupSyncReconnectingListener() {
        bindRowToggle(binding.rowSyncReconnectingNotif, binding.switchSyncReconnectingNotif);
        binding.switchSyncReconnectingNotif.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isBindingUi) return;
            buttonView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            // Toggle only controls notification alerts; background sync & auto-reconnect remain always active.
            repository.update(cfg -> cfg.toBuilder()
                    .setBackgroundSyncNotificationVisible(isChecked)
                    .setKeepBackgroundSyncActiveWhenHidden(true)
                    .setReconnectingNotificationEnabled(isChecked)
                    .setConnectionRestoredNotificationEnabled(isChecked)
                    .setConnectionLostNotificationEnabled(isChecked)
                    .build());
        });
    }

    private void setupActionButtons() {
        binding.btnNotificationSettings.setOnClickListener(v -> openOsNotificationSettings());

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

            // Section 2: Notification Sound & Vibration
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

            boolean genAudioActive = cfg.masterNotificationSoundEnabled;
            boolean genHasTone = genAudioActive && cfg.notificationSoundSource != SoundSourceType.SILENT;
            binding.rowGeneralSoundPicker.setEnabled(genAudioActive);
            binding.rowGeneralSoundPicker.setAlpha(genAudioActive ? ALPHA_ENABLED : ALPHA_DISABLED);
            binding.layoutGeneralVolumeSection.setAlpha(genHasTone ? ALPHA_ENABLED : ALPHA_DISABLED);
            binding.sliderGeneralVolume.setEnabled(genHasTone);
            binding.btnPreviewGeneralSound.setEnabled(genHasTone && cfg.notificationVolumePercent > 0);

            boolean genVibActive = cfg.masterNotificationVibrationEnabled;
            binding.rowGeneralVibrationPattern.setEnabled(genVibActive);
            binding.rowGeneralVibrationPattern.setAlpha(genVibActive ? ALPHA_ENABLED : ALPHA_DISABLED);

            // Section 3: Sync & Reconnecting notification visibility toggle
            setCheckedSilently(binding.switchSyncReconnectingNotif, cfg.backgroundSyncNotificationVisible);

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
