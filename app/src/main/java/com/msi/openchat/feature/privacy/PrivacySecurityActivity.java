package com.msi.openchat.feature.privacy;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.R;
import com.example.databinding.ActivityPrivacySecurityBinding;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.privacy.ChatPrivacyManager;
import com.msi.openchat.core.privacy.LocalCryptoManager;
import com.msi.openchat.core.privacy.LocalDataCleanupManager;
import com.msi.openchat.core.privacy.PrivacyConfig;
import com.msi.openchat.core.privacy.PrivacyPinManager;
import com.msi.openchat.core.privacy.PrivacyRepository;
import com.msi.openchat.core.privacy.PrivateMediaVaultManager;
import com.msi.openchat.core.privacy.ScreenSecurityManager;
import com.msi.openchat.core.privacy.SecurityAutomationController;
import com.msi.openchat.core.security.SecureStorageManager;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemedActivity;

import java.util.Date;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen edge-to-edge Privacy &amp; Security dashboard implemented in native Java + XML.
 *
 * <p>Covers all 7 local-device privacy sections:
 * <ol>
 *     <li>App Protection</li>
 *     <li>Screen Privacy</li>
 *     <li>Chat Privacy</li>
 *     <li>Local Data Protection</li>
 *     <li>Notification Privacy</li>
 *     <li>Security Automation</li>
 *     <li>Security Information</li>
 * </ol>
 * Every control persists immediately to local {@code SharedPreferences} via {@link PrivacyRepository}
 * and adapts dynamically to OpenChat's Custom Theme Engine.</p>
 */
public final class PrivacySecurityActivity extends ThemedActivity
        implements SecurityAutomationController.SecureSurfaceProvider, PrivacyRepository.ConfigListener {

    private static final String REQ_DISABLE_LOCK = "disable_lock";
    private static final String REQ_OPEN_VAULT = "open_vault";
    private static final String REQ_OPEN_LOCKED_CHATS = "open_locked_chats";
    private static final String REQ_OPEN_HIDDEN_CHATS = "open_hidden_chats";
    private static final String REQ_WIPE_VAULT = "wipe_vault";

    private ActivityPrivacySecurityBinding binding;
    private PrivacyRepository repository;
    private ResolvedTheme currentResolved;
    private boolean bindingUi = false;
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<Intent> authLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK) {
                    renderAll(repository.getConfig());
                    return;
                }
                Intent data = result.getData();
                String key = data != null ? data.getStringExtra(PrivacyAuthActivity.EXTRA_REQUEST_KEY) : null;
                if (REQ_DISABLE_LOCK.equals(key)) {
                    PrivacyPinManager.disableAppLock(this, false);
                    renderAll(repository.getConfig());
                } else if (REQ_OPEN_VAULT.equals(key)) {
                    startActivity(new Intent(this, PrivateVaultActivity.class));
                } else if (REQ_OPEN_LOCKED_CHATS.equals(key)) {
                    startActivity(ProtectedChatsActivity.createIntent(this, ProtectedChatsActivity.TAB_LOCKED));
                } else if (REQ_OPEN_HIDDEN_CHATS.equals(key)) {
                    startActivity(ProtectedChatsActivity.createIntent(this, ProtectedChatsActivity.TAB_HIDDEN));
                } else if (REQ_WIPE_VAULT.equals(key)) {
                    showWipeVaultConfirmDialog();
                } else {
                    renderAll(repository.getConfig());
                }
            });

    @NonNull
    @Override
    public ScreenSecurityManager.ScreenSurface getPrivacyScreenSurface() {
        return ScreenSecurityManager.ScreenSurface.LOCKED_SECTION;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);

        repository = PrivacyRepository.getInstance(this);
        binding = ActivityPrivacySecurityBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setupInsets();
        binding.toolbarPrivacySecurity.setNavigationOnClickListener(v -> finish());

        currentResolved = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
        PrivacySecurityThemeApplier.applyDashboard(this, binding, currentResolved);

        wireControls();
        repository.addListener(this, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (PrivacyPinManager.handleBiometricInvalidationIfNeeded(this)
                || PrivacyPinManager.consumeBiometricInvalidatedNotice(this)) {
            binding.bannerBiometricInvalidated.setVisibility(View.VISIBLE);
        }
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
        renderAll(repository.getConfig());
    }

    @Override
    protected void onDestroy() {
        if (repository != null) {
            repository.removeListener(this);
        }
        bgExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolved, @NonNull Set<? extends ThemeDomain> changed) {
        currentResolved = resolved;
        if (binding != null) {
            PrivacySecurityThemeApplier.applyDashboard(this, binding, resolved);
        }
    }

    @Override
    public void onPrivacyConfigChanged(@NonNull PrivacyConfig config) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed() && binding != null) {
                renderAll(config);
            }
        });
    }

    private void setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.privacySecurityRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            binding.layoutPrivacyHeader.setPadding(0, sys.top, 0, 0);
            binding.scrollPrivacySecurity.setPadding(0, 0, 0, sys.bottom);
            return insets;
        });
    }

    private void wireControls() {
        // Section 1: App Protection
        binding.rowAppLock.setOnClickListener(v -> binding.switchPrivacyAppLock.toggle());
        binding.switchPrivacyAppLock.setOnCheckedChangeListener((btn, isChecked) -> {
            if (bindingUi) return;
            btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            handleAppLockToggle(isChecked);
        });

        binding.rowPinCode.setOnClickListener(v -> {
            if (PrivacyPinManager.hasPinConfigured(this)) {
                authLauncher.launch(PrivacyAuthActivity.createChangePinIntent(this));
            } else {
                authLauncher.launch(PrivacyAuthActivity.createCreatePinIntent(this));
            }
        });

        binding.rowBiometric.setOnClickListener(v -> {
            if (binding.switchPrivacyBiometric.isEnabled()) {
                binding.switchPrivacyBiometric.toggle();
            }
        });
        binding.switchPrivacyBiometric.setOnCheckedChangeListener((btn, isChecked) -> {
            if (bindingUi) return;
            btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            handleBiometricToggle(isChecked);
        });

        bindSimpleSwitch(binding.rowLockBackground, binding.switchLockBackground,
                checked -> repository.update(b -> b.lockOnBackground = checked));
        bindSimpleSwitch(binding.rowLockScreenOff, binding.switchLockScreenOff,
                checked -> repository.update(b -> b.lockOnScreenOff = checked));
        bindSimpleSwitch(binding.rowLockRestart, binding.switchLockRestart,
                checked -> repository.update(b -> b.lockOnRestart = checked));

        binding.rowInactivityTimeout.setOnClickListener(v -> {
            PrivacyConfig cfg = repository.getConfig();
            PrivacyDialogHelper.showTimeoutPicker(this, cfg.inactivityTimeoutSeconds, currentResolved, sec -> {
                repository.update(b -> {
                    b.inactivityTimeoutSeconds = sec;
                    b.inactivityProtectionEnabled = sec > 0;
                });
                refreshWindowSecurity();
            });
        });

        bindSimpleSwitch(binding.rowAuthSections, binding.switchAuthSections,
                checked -> repository.update(b -> b.authenticateProtectedSections = checked));

        // Section 2: Screen Privacy
        bindSimpleSwitch(binding.rowGlobalScreenshot, binding.switchGlobalScreenshot, checked -> {
            repository.update(b -> b.globalScreenProtection = checked);
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowScreenRecording, binding.switchScreenRecording, checked -> {
            repository.update(b -> b.screenRecordingProtection = checked);
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowProtectedChatScreen, binding.switchProtectedChatScreen, checked -> {
            repository.update(b -> b.protectedChatScreenSecurity = checked);
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowMediaViewerScreen, binding.switchMediaViewerScreen, checked -> {
            repository.update(b -> b.privateMediaViewerSecurity = checked);
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowLockedSectionScreen, binding.switchLockedSectionScreen, checked -> {
            repository.update(b -> b.lockedSectionScreenSecurity = checked);
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowRecentApps, binding.switchRecentApps, checked -> {
            repository.update(b -> b.recentAppsProtection = checked);
            refreshWindowSecurity();
        });

        // Section 3: Chat Privacy
        binding.rowLockedChats.setOnClickListener(v ->
                openProtectedSection(
                        REQ_OPEN_LOCKED_CHATS,
                        getString(R.string.privacy_auth_chat_subtitle),
                        () -> startActivity(ProtectedChatsActivity.createIntent(this, ProtectedChatsActivity.TAB_LOCKED))
                ));
        binding.rowHiddenChats.setOnClickListener(v ->
                openProtectedSection(
                        REQ_OPEN_HIDDEN_CHATS,
                        getString(R.string.privacy_auth_hidden_subtitle),
                        () -> startActivity(ProtectedChatsActivity.createIntent(this, ProtectedChatsActivity.TAB_HIDDEN))
                ));
        bindSimpleSwitch(binding.rowChatAuth, binding.switchChatAuth,
                checked -> repository.update(b -> b.chatAccessAuthEnabled = checked));
        bindSimpleSwitch(binding.rowHideChatPreviews, binding.switchHideChatPreviews,
                checked -> repository.update(b -> b.hideLockedChatPreviews = checked));
        bindSimpleSwitch(binding.rowAutoRelockChats, binding.switchAutoRelockChats,
                checked -> {
                    repository.update(b -> b.autoRelockChats = checked);
                    if (checked) ChatPrivacyManager.relockAllConversations();
                });

        // Section 4: Local Data Protection
        binding.rowLocalEncryption.setOnClickListener(v -> PrivacyDialogHelper.showInfoDialog(
                this,
                getString(R.string.privacy_local_encryption_dialog_title),
                getString(R.string.privacy_local_encryption_dialog_body),
                currentResolved
        ));
        binding.rowPrivateVault.setOnClickListener(v ->
                openProtectedSection(
                        REQ_OPEN_VAULT,
                        getString(R.string.privacy_auth_vault_subtitle),
                        () -> startActivity(new Intent(this, PrivateVaultActivity.class))
                ));
        bindSimpleSwitch(binding.rowAutoCleanup, binding.switchAutoCleanup,
                checked -> repository.update(b -> b.autoCleanupEnabled = checked));

        binding.rowCleanupRetention.setOnClickListener(v -> {
            PrivacyConfig cfg = repository.getConfig();
            PrivacyDialogHelper.showRetentionPicker(this, cfg.cleanupRetentionDays, currentResolved,
                    days -> repository.update(b -> b.cleanupRetentionDays = days));
        });

        binding.rowCleanupCategories.setOnClickListener(v -> {
            PrivacyConfig cfg = repository.getConfig();
            PrivacyDialogHelper.showCleanupCategoriesDialog(this, cfg, currentResolved,
                    (temp, thumbs, media, downloads, security) -> repository.update(b -> {
                        b.cleanupTempFiles = temp;
                        b.cleanupThumbnails = thumbs;
                        b.cleanupCachedMedia = media;
                        b.cleanupDownloads = downloads;
                        b.cleanupSecurityCaches = security;
                    }));
        });

        bindSimpleSwitch(binding.rowCleanupLogout, binding.switchCleanupLogout,
                checked -> repository.update(b -> b.cleanupOnLogout = checked));

        binding.rowCleanupNow.setOnClickListener(v -> PrivacyDialogHelper.showConfirmDialog(
                this,
                getString(R.string.privacy_cleanup_confirm_title),
                getString(R.string.privacy_cleanup_confirm_body),
                getString(R.string.privacy_cleanup_confirm_action),
                false,
                currentResolved,
                this::executeManualCleanup
        ));

        binding.rowWipeVault.setOnClickListener(v ->
                openProtectedSection(
                        REQ_WIPE_VAULT,
                        getString(R.string.privacy_auth_vault_subtitle),
                        this::showWipeVaultConfirmDialog
                ));

        // Section 5: Notification Privacy
        binding.rowNotifMode.setOnClickListener(v -> {
            PrivacyConfig cfg = repository.getConfig();
            PrivacyDialogHelper.showNotificationModePicker(
                    this,
                    getString(R.string.privacy_notif_mode_title),
                    cfg.messagePrivacyMode,
                    currentResolved,
                    mode -> repository.update(b -> b.messagePrivacyMode = mode)
            );
        });

        binding.rowNotifCategories.setOnClickListener(v -> openCategoryPrivacyHub());

        bindSimpleSwitch(binding.rowHideMsgPreview, binding.switchHideMsgPreview,
                checked -> repository.update(b -> b.hideMessagePreview = checked));
        bindSimpleSwitch(binding.rowHideSender, binding.switchHideSender,
                checked -> repository.update(b -> b.hideSenderInfo = checked));
        bindSimpleSwitch(binding.rowHideLockscreen, binding.switchHideLockscreen,
                checked -> repository.update(b -> b.hideLockScreenContent = checked));
        bindSimpleSwitch(binding.rowDisableSensitive, binding.switchDisableSensitive,
                checked -> repository.update(b -> b.disableSensitivePreviews = checked));
        bindSimpleSwitch(binding.rowRedactLockedNotifs, binding.switchRedactLockedNotifs,
                checked -> repository.update(b -> b.redactLockedChatNotifications = checked));

        binding.rowNotifFcmNote.setOnClickListener(v -> PrivacyDialogHelper.showInfoDialog(
                this,
                getString(R.string.privacy_notif_fcm_note_title),
                getString(R.string.privacy_notif_fcm_dialog_body),
                currentResolved
        ));

        // Section 6: Security Automation
        bindSimpleSwitch(binding.rowAutoRules, binding.switchAutoRules, checked -> {
            repository.update(b -> b.autoLockRulesEnabled = checked);
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowBgProtection, binding.switchBgProtection, checked -> {
            repository.update(b -> b.backgroundProtectionEnabled = checked);
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowInactivityProtection, binding.switchInactivityProtection, checked -> {
            repository.update(b -> {
                b.inactivityProtectionEnabled = checked;
                if (checked && b.inactivityTimeoutSeconds <= 0) {
                    b.inactivityTimeoutSeconds = 60;
                }
            });
            refreshWindowSecurity();
        });
        bindSimpleSwitch(binding.rowProtectedTransitions, binding.switchProtectedTransitions,
                checked -> repository.update(b -> b.protectedScreenTransitionsEnabled = checked));

        // Section 7: Reset Defaults
        binding.btnResetPrivacyDefaults.setOnClickListener(v -> PrivacyDialogHelper.showConfirmDialog(
                this,
                getString(R.string.privacy_reset_confirm_title),
                getString(R.string.privacy_reset_confirm_body),
                getString(R.string.privacy_reset_defaults_btn),
                true,
                currentResolved,
                () -> {
                    ChatPrivacyManager.relockAllConversations();
                    repository.resetPreferencesToDefaults(true);
                    refreshWindowSecurity();
                    Toast.makeText(this, R.string.privacy_reset_done_toast, Toast.LENGTH_SHORT).show();
                }
        ));
    }

    private interface BooleanConsumer {
        void accept(boolean value);
    }

    private void bindSimpleSwitch(
            @NonNull View row,
            @NonNull MaterialSwitch sw,
            @NonNull BooleanConsumer onChange
    ) {
        row.setOnClickListener(v -> {
            if (sw.isEnabled()) sw.toggle();
        });
        sw.setOnCheckedChangeListener((btn, checked) -> {
            if (bindingUi) return;
            btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onChange.accept(checked);
        });
    }

    private void handleAppLockToggle(boolean enable) {
        if (enable) {
            if (PrivacyPinManager.hasPinConfigured(this)) {
                try {
                    SecureStorageManager s = ServiceLocator.INSTANCE.getSessionManager().getSecureStorage();
                    s.setAppLockEnabled(true);
                    s.setAppUnlocked(true);
                } catch (Exception ignored) {
                }
                repository.syncFromSecureStorage();
                refreshWindowSecurity();
            } else {
                // Revert switch until user completes creating a 4-digit PIN
                setSwitchSilently(binding.switchPrivacyAppLock, false);
                authLauncher.launch(PrivacyAuthActivity.createCreatePinIntent(this));
            }
        } else {
            PrivacyConfig cfg = repository.getConfig();
            if (cfg.authenticateProtectedSections && PrivacyPinManager.hasPinConfigured(this)) {
                setSwitchSilently(binding.switchPrivacyAppLock, true);
                authLauncher.launch(PrivacyAuthActivity.createVerifyIntent(
                        this,
                        getString(R.string.privacy_auth_disable_subtitle),
                        REQ_DISABLE_LOCK,
                        null
                ));
            } else {
                PrivacyPinManager.disableAppLock(this, false);
                refreshWindowSecurity();
            }
        }
    }

    private void handleBiometricToggle(boolean enable) {
        SecureStorageManager storage;
        try {
            storage = ServiceLocator.INSTANCE.getSessionManager().getSecureStorage();
        } catch (Exception e) {
            setSwitchSilently(binding.switchPrivacyBiometric, false);
            return;
        }
        if (!enable) {
            storage.setBiometricEnabled(false);
            LocalCryptoManager.clearBiometricGuardKey();
            repository.syncFromSecureStorage();
            return;
        }
        if (!storage.isAppLockEnabled() || !PrivacyPinManager.hasPinConfigured(this)) {
            setSwitchSilently(binding.switchPrivacyBiometric, false);
            Toast.makeText(this, R.string.privacy_biometric_need_lock_desc, Toast.LENGTH_SHORT).show();
            return;
        }
        int status = queryBiometricStatus();
        if (status != BiometricManager.BIOMETRIC_SUCCESS) {
            setSwitchSilently(binding.switchPrivacyBiometric, false);
            int msg = (status == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
                    ? R.string.privacy_biometric_not_enrolled_desc
                    : R.string.privacy_biometric_unavailable_desc;
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            return;
        }

        // Confirm live biometric once before enabling and provision Keystore biometric guard key
        setSwitchSilently(binding.switchPrivacyBiometric, false);
        BiometricPrompt prompt = new BiometricPrompt(
                this,
                ContextCompat.getMainExecutor(this),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                        LocalCryptoManager.provisionBiometricGuardKey();
                        storage.setBiometricEnabled(true);
                        binding.bannerBiometricInvalidated.setVisibility(View.GONE);
                        repository.syncFromSecureStorage();
                    }

                    @Override
                    public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                        setSwitchSilently(binding.switchPrivacyBiometric, false);
                    }
                }
        );
        try {
            BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
                    .setTitle(getString(R.string.privacy_biometric_title))
                    .setSubtitle(getString(R.string.privacy_biometric_desc))
                    .setNegativeButtonText(getString(android.R.string.cancel))
                    .setAllowedAuthenticators(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG
                                    | BiometricManager.Authenticators.BIOMETRIC_WEAK
                    )
                    .build();
            prompt.authenticate(info);
        } catch (Exception e) {
            setSwitchSilently(binding.switchPrivacyBiometric, false);
        }
    }

    private void openProtectedSection(
            @NonNull String requestKey,
            @NonNull String subtitle,
            @NonNull Runnable directAction
    ) {
        PrivacyConfig cfg = repository.getConfig();
        if (cfg.authenticateProtectedSections && PrivacyPinManager.hasPinConfigured(this)) {
            authLauncher.launch(PrivacyAuthActivity.createVerifyIntent(this, subtitle, requestKey, null));
        } else {
            directAction.run();
        }
    }

    private void openCategoryPrivacyHub() {
        PrivacyConfig cfg = repository.getConfig();
        PrivacyDialogHelper.showCategoryPrivacyHubDialog(this, cfg, currentResolved, idx -> {
            switch (idx) {
                case 0:
                    PrivacyDialogHelper.showNotificationModePicker(
                            this, getString(R.string.privacy_notif_cat_direct),
                            cfg.messagePrivacyMode, currentResolved,
                            m -> repository.update(b -> b.messagePrivacyMode = m));
                    break;
                case 1:
                    PrivacyDialogHelper.showNotificationModePicker(
                            this, getString(R.string.privacy_notif_cat_group),
                            cfg.groupPrivacyMode, currentResolved,
                            m -> repository.update(b -> b.groupPrivacyMode = m));
                    break;
                case 2:
                    PrivacyDialogHelper.showNotificationModePicker(
                            this, getString(R.string.privacy_notif_cat_social),
                            cfg.socialPrivacyMode, currentResolved,
                            m -> repository.update(b -> b.socialPrivacyMode = m));
                    break;
                case 3:
                default:
                    PrivacyDialogHelper.showNotificationModePicker(
                            this, getString(R.string.privacy_notif_cat_missed_call),
                            cfg.missedCallPrivacyMode, currentResolved,
                            m -> repository.update(b -> b.missedCallPrivacyMode = m));
                    break;
            }
        });
    }

    private void executeManualCleanup() {
        bgExecutor.execute(() -> {
            LocalDataCleanupManager.CleanupResult res = LocalDataCleanupManager.runManualCleanup(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (res.deletedFiles == 0 && res.clearedSessionCaches) {
                    Toast.makeText(this, R.string.privacy_cleanup_session_only_toast, Toast.LENGTH_SHORT).show();
                } else {
                    String freed = LocalDataCleanupManager.formatSize(this, res.freedBytes);
                    Toast.makeText(
                            this,
                            getString(R.string.privacy_cleanup_done_toast, res.deletedFiles, freed),
                            Toast.LENGTH_SHORT
                    ).show();
                }
                renderAll(repository.getConfig());
            });
        });
    }

    private void showWipeVaultConfirmDialog() {
        int count = PrivateMediaVaultManager.getItemCount(this);
        String size = LocalDataCleanupManager.formatSize(this, PrivateMediaVaultManager.getTotalVaultBytes(this));
        PrivacyDialogHelper.showConfirmDialog(
                this,
                getString(R.string.privacy_vault_wipe_confirm_title),
                getString(R.string.privacy_vault_wipe_confirm_body, count, size),
                getString(R.string.privacy_vault_wipe_action),
                true,
                currentResolved,
                () -> bgExecutor.execute(() -> {
                    PrivateMediaVaultManager.wipeAllVaultContent(getApplicationContext());
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, R.string.privacy_vault_wiped_toast, Toast.LENGTH_SHORT).show();
                        renderAll(repository.getConfig());
                    });
                })
        );
    }

    private void renderAll(@NonNull PrivacyConfig cfg) {
        bindingUi = true;
        try {
            boolean hasPin = PrivacyPinManager.hasPinConfigured(this);

            // Status strip
            int enabledCount = cfg.countEnabledProtections();
            int total = SecurityAutomationController.TOTAL_TRACKED_PROTECTIONS;
            if (enabledCount >= 7) {
                binding.textStatusTitle.setText(R.string.privacy_status_strong);
            } else if (enabledCount >= 4) {
                binding.textStatusTitle.setText(R.string.privacy_status_moderate);
            } else {
                binding.textStatusTitle.setText(R.string.privacy_status_basic);
            }
            binding.textStatusSubtitle.setText(getString(R.string.privacy_status_summary, enabledCount, total));

            // Section 1: App Protection
            binding.switchPrivacyAppLock.setChecked(cfg.appLockEnabled);
            binding.descPinCode.setText(hasPin
                    ? R.string.privacy_change_pin_configured
                    : R.string.privacy_change_pin_set);

            int bioStatus = queryBiometricStatus();
            boolean bioReady = bioStatus == BiometricManager.BIOMETRIC_SUCCESS;
            binding.switchPrivacyBiometric.setChecked(cfg.biometricEnabled && cfg.appLockEnabled);
            binding.switchPrivacyBiometric.setEnabled(cfg.appLockEnabled && bioReady);
            binding.rowBiometric.setAlpha((cfg.appLockEnabled && bioReady) ? 1f : 0.6f);
            if (!cfg.appLockEnabled) {
                binding.descBiometric.setText(R.string.privacy_biometric_need_lock_desc);
            } else if (bioStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) {
                binding.descBiometric.setText(R.string.privacy_biometric_not_enrolled_desc);
            } else if (!bioReady) {
                binding.descBiometric.setText(R.string.privacy_biometric_unavailable_desc);
            } else {
                binding.descBiometric.setText(R.string.privacy_biometric_desc);
            }

            binding.switchLockBackground.setChecked(cfg.lockOnBackground);
            binding.switchLockScreenOff.setChecked(cfg.lockOnScreenOff);
            binding.switchLockRestart.setChecked(cfg.lockOnRestart);
            binding.descInactivityTimeout.setText(PrivacyDialogHelper.formatTimeout(this, cfg.inactivityTimeoutSeconds));
            binding.switchAuthSections.setChecked(cfg.authenticateProtectedSections);

            // Section 2: Screen Privacy
            binding.switchGlobalScreenshot.setChecked(cfg.globalScreenProtection);
            binding.switchScreenRecording.setChecked(cfg.screenRecordingProtection);
            binding.switchProtectedChatScreen.setChecked(cfg.protectedChatScreenSecurity);
            binding.switchMediaViewerScreen.setChecked(cfg.privateMediaViewerSecurity);
            binding.switchLockedSectionScreen.setChecked(cfg.lockedSectionScreenSecurity);
            binding.switchRecentApps.setChecked(cfg.recentAppsProtection);

            // Section 3: Chat Privacy
            binding.descLockedChats.setText(getString(R.string.privacy_locked_chats_count, cfg.lockedConversationIds.size()));
            binding.descHiddenChats.setText(getString(R.string.privacy_hidden_chats_count, cfg.hiddenConversationIds.size()));
            binding.switchChatAuth.setChecked(cfg.chatAccessAuthEnabled);
            binding.switchHideChatPreviews.setChecked(cfg.hideLockedChatPreviews);
            binding.switchAutoRelockChats.setChecked(cfg.autoRelockChats);

            // Section 4: Local Data Protection
            binding.switchAutoCleanup.setChecked(cfg.autoCleanupEnabled);
            binding.descCleanupRetention.setText(PrivacyDialogHelper.formatRetentionDays(this, cfg.cleanupRetentionDays));
            int catCount = (cfg.cleanupTempFiles ? 1 : 0)
                    + (cfg.cleanupThumbnails ? 1 : 0)
                    + (cfg.cleanupCachedMedia ? 1 : 0)
                    + (cfg.cleanupDownloads ? 1 : 0)
                    + (cfg.cleanupSecurityCaches ? 1 : 0);
            binding.descCleanupCategories.setText(getString(R.string.privacy_cleanup_cat_summary, catCount));
            binding.switchCleanupLogout.setChecked(cfg.cleanupOnLogout);

            // Section 5: Notification Privacy
            binding.descNotifMode.setText(PrivacyDialogHelper.formatNotificationMode(this, cfg.messagePrivacyMode));
            binding.switchHideMsgPreview.setChecked(cfg.hideMessagePreview);
            binding.switchHideSender.setChecked(cfg.hideSenderInfo);
            binding.switchHideLockscreen.setChecked(cfg.hideLockScreenContent);
            binding.switchDisableSensitive.setChecked(cfg.disableSensitivePreviews);
            binding.switchRedactLockedNotifs.setChecked(cfg.redactLockedChatNotifications);

            // Section 6: Security Automation
            binding.switchAutoRules.setChecked(cfg.autoLockRulesEnabled);
            binding.switchBgProtection.setChecked(cfg.backgroundProtectionEnabled);
            binding.switchInactivityProtection.setChecked(cfg.inactivityProtectionEnabled);
            binding.switchProtectedTransitions.setChecked(cfg.protectedScreenTransitionsEnabled);

            // Async-safe lightweight diagnostics for Vault size, reclaimable cache, and Keystore info
            refreshAsyncDiagnostics(cfg);
        } finally {
            bindingUi = false;
        }
    }

    private void refreshAsyncDiagnostics(@NonNull PrivacyConfig cfg) {
        SecurityAutomationController.SecurityReport r = SecurityAutomationController.collectSecurityReport(this);
        if (r.vaultItemCount == 0) {
            binding.descPrivateVault.setText(R.string.privacy_vault_empty_summary);
        } else {
            binding.descPrivateVault.setText(getString(
                    R.string.privacy_vault_summary,
                    r.vaultItemCount,
                    LocalDataCleanupManager.formatSize(this, r.vaultBytes)
            ));
        }

        String reclaimable = LocalDataCleanupManager.formatSize(this, r.reclaimableCacheBytes);
        String lastRun = cfg.lastCleanupAtMs > 0L
                ? DateFormat.getMediumDateFormat(this).format(new Date(cfg.lastCleanupAtMs))
                : getString(R.string.privacy_cleanup_never);
        binding.descCleanupNow.setText(getString(R.string.privacy_cleanup_now_summary, reclaimable, lastRun));

        // Section 7: Security Information
        binding.valueInfoEnabled.setText(
                getString(R.string.privacy_status_summary, r.enabledProtectionsCount, r.totalTrackedProtections)
        );
        if (r.biometricEnrolled) {
            binding.valueInfoBiometric.setText(r.biometricGuardKeyValid
                    ? R.string.privacy_info_bio_ready_key_valid
                    : R.string.privacy_info_bio_ready);
        } else if (r.biometricHardwareAvailable) {
            binding.valueInfoBiometric.setText(R.string.privacy_info_bio_not_enrolled);
        } else {
            binding.valueInfoBiometric.setText(R.string.privacy_info_bio_none);
        }

        String ksLabel;
        if (!r.keystoreAvailable) {
            ksLabel = getString(R.string.privacy_info_ks_unavailable);
        } else if (r.strongBoxSupported) {
            ksLabel = getString(R.string.privacy_info_ks_strongbox);
        } else if (r.hardwareBackedKeystore) {
            ksLabel = getString(R.string.privacy_info_ks_hw);
        } else {
            ksLabel = getString(R.string.privacy_info_ks_sw);
        }
        String kgLabel = getString(r.deviceKeyguardSecure ? R.string.privacy_info_yes : R.string.privacy_info_no);
        binding.valueInfoDevice.setText(getString(
                R.string.privacy_info_device_summary,
                Build.VERSION.RELEASE,
                kgLabel,
                ksLabel
        ));
        String pinShort = getString(r.pinConfigured ? R.string.privacy_pin_set_short : R.string.privacy_pin_not_set_short);
        binding.valueInfoStatus.setText(getString(
                R.string.privacy_info_local_status_detail,
                r.lockedChatsCount,
                r.hiddenChatsCount,
                r.vaultItemCount,
                pinShort
        ));
    }

    private int queryBiometricStatus() {
        try {
            int mask = BiometricManager.Authenticators.BIOMETRIC_STRONG
                    | BiometricManager.Authenticators.BIOMETRIC_WEAK;
            return BiometricManager.from(this).canAuthenticate(mask);
        } catch (Exception e) {
            return BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE;
        }
    }

    private void setSwitchSilently(@NonNull MaterialSwitch sw, boolean checked) {
        boolean prev = bindingUi;
        bindingUi = true;
        sw.setChecked(checked);
        bindingUi = prev;
    }

    private void refreshWindowSecurity() {
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
        SecurityAutomationController ctrl = SecurityAutomationController.getInstanceOrNull();
        if (ctrl != null) {
            ctrl.refreshActiveWindowSecurity();
        }
    }
}
