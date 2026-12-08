package com.msi.openchat.core.privacy;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.biometric.BiometricManager;

import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.security.SecureStorageManager;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Centralized local security automation engine for OpenChat.
 *
 * <p>Coordinates:
 * <ul>
 *     <li>App lifecycle tracking (internal navigation vs true backgrounding) via
 *         {@link Application.ActivityLifecycleCallbacks}.</li>
 *     <li>Immediate background lock when {@code lockOnBackground} is active.</li>
 *     <li>Dynamic {@link Intent#ACTION_SCREEN_OFF} receiver for screen-off lock &amp; chat re-lock.</li>
 *     <li>Lightweight foreground inactivity {@link Handler} cancelled immediately when backgrounded
 *         (zero background polling or wake locks).</li>
 *     <li>Automatic {@link ScreenSecurityManager} ({@code FLAG_SECURE} + Recent Apps shield).</li>
 *     <li>Protected chat session auto-relock on background / screen-off / logout.</li>
 *     <li>Cold restart lock honoring {@code lockOnRestart}.</li>
 *     <li>Biometric Android Keystore invalidation verification on foreground resume.</li>
 * </ul>
 * </p>
 */
public final class SecurityAutomationController implements Application.ActivityLifecycleCallbacks {

    public interface SecureSurfaceProvider {
        @NonNull
        ScreenSecurityManager.ScreenSurface getPrivacyScreenSurface();
    }

    public static final class SecurityReport {
        public final int enabledProtectionsCount;
        public final int totalTrackedProtections;
        public final boolean appLockEnabled;
        public final boolean pinConfigured;
        public final boolean biometricHardwareAvailable;
        public final boolean biometricEnrolled;
        public final boolean biometricEnabled;
        public final boolean biometricGuardKeyValid;
        public final boolean deviceKeyguardSecure;
        public final boolean keystoreAvailable;
        public final boolean hardwareBackedKeystore;
        public final boolean strongBoxSupported;
        public final boolean globalFlagSecureActive;
        public final boolean recentAppsProtected;
        public final int lockedChatsCount;
        public final int hiddenChatsCount;
        public final int vaultItemCount;
        public final long vaultBytes;
        public final long reclaimableCacheBytes;

        public SecurityReport(
                int enabledProtectionsCount,
                int totalTrackedProtections,
                boolean appLockEnabled,
                boolean pinConfigured,
                boolean biometricHardwareAvailable,
                boolean biometricEnrolled,
                boolean biometricEnabled,
                boolean biometricGuardKeyValid,
                boolean deviceKeyguardSecure,
                boolean keystoreAvailable,
                boolean hardwareBackedKeystore,
                boolean strongBoxSupported,
                boolean globalFlagSecureActive,
                boolean recentAppsProtected,
                int lockedChatsCount,
                int hiddenChatsCount,
                int vaultItemCount,
                long vaultBytes,
                long reclaimableCacheBytes
        ) {
            this.enabledProtectionsCount = enabledProtectionsCount;
            this.totalTrackedProtections = totalTrackedProtections;
            this.appLockEnabled = appLockEnabled;
            this.pinConfigured = pinConfigured;
            this.biometricHardwareAvailable = biometricHardwareAvailable;
            this.biometricEnrolled = biometricEnrolled;
            this.biometricEnabled = biometricEnabled;
            this.biometricGuardKeyValid = biometricGuardKeyValid;
            this.deviceKeyguardSecure = deviceKeyguardSecure;
            this.keystoreAvailable = keystoreAvailable;
            this.hardwareBackedKeystore = hardwareBackedKeystore;
            this.strongBoxSupported = strongBoxSupported;
            this.globalFlagSecureActive = globalFlagSecureActive;
            this.recentAppsProtected = recentAppsProtected;
            this.lockedChatsCount = lockedChatsCount;
            this.hiddenChatsCount = hiddenChatsCount;
            this.vaultItemCount = vaultItemCount;
            this.vaultBytes = vaultBytes;
            this.reclaimableCacheBytes = reclaimableCacheBytes;
        }
    }

    public static final int TOTAL_TRACKED_PROTECTIONS = 11;

    private static volatile SecurityAutomationController instance;

    private final Application application;
    private final Set<Integer> startedActivityIds = Collections.synchronizedSet(new HashSet<>());
    private final Handler inactivityHandler = new Handler(Looper.getMainLooper());
    private volatile boolean isChangingConfigurations = false;
    private volatile boolean screenOffReceiverRegistered = false;
    private volatile long lastInteractionMs = System.currentTimeMillis();
    private volatile WeakReference<Activity> currentResumedActivity = new WeakReference<>(null);

    private final Runnable inactivityLockRunnable = new Runnable() {
        @Override
        public void run() {
            handleInactivityTimeoutFired();
        }
    };

    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) return;
            handleScreenOff();
        }
    };

    private SecurityAutomationController(@NonNull Application application) {
        this.application = application;
    }

    /**
     * Initializes the singleton automation controller once from {@code Application.onCreate()}.
     */
    @NonNull
    public static SecurityAutomationController initialize(@NonNull Application application) {
        SecurityAutomationController existing = instance;
        if (existing != null && existing.application == application) {
            return existing;
        }
        synchronized (SecurityAutomationController.class) {
            if (instance == null || instance.application != application) {
                SecurityAutomationController ctrl = new SecurityAutomationController(application);
                ctrl.attach();
                instance = ctrl;
            }
            return instance;
        }
    }

    @Nullable
    public static SecurityAutomationController getInstanceOrNull() {
        return instance;
    }

    @VisibleForTesting
    public static void resetForTests() {
        synchronized (SecurityAutomationController.class) {
            if (instance != null) {
                instance.cancelInactivityTimer();
                instance.startedActivityIds.clear();
                instance = null;
            }
        }
    }

    private void attach() {
        application.registerActivityLifecycleCallbacks(this);
        registerScreenOffReceiver();
        applyColdRestartLockPolicy();
        PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
        if (cfg.autoCleanupEnabled) {
            LocalDataCleanupManager.syncScheduledCleanup(application, cfg);
        }
    }

    private void registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                application.registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                application.registerReceiver(screenOffReceiver, filter);
            }
            screenOffReceiverRegistered = true;
        } catch (Exception ignored) {
        }
    }

    /**
     * Enforces app lock on cold process restart when {@code lockOnRestart} is enabled.
     */
    public void applyColdRestartLockPolicy() {
        SecureStorageManager storage = getSecureStorageOrNull();
        if (storage == null) return;
        PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
        if (storage.isAppLockEnabled() && (!cfg.autoLockRulesEnabled || cfg.lockOnRestart)) {
            storage.setAppUnlocked(false);
        }
        ChatPrivacyManager.relockAllConversations();
    }

    /**
     * Immediately marks the app locked (if App Lock is enabled) and re-locks protected chats.
     */
    public void lockAppImmediatelyIfEnabled() {
        SecureStorageManager storage = getSecureStorageOrNull();
        if (storage != null && storage.isAppLockEnabled()) {
            storage.setAppUnlocked(false);
        }
        PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
        if (cfg.autoRelockChats) {
            ChatPrivacyManager.relockAllConversations();
        }
    }

    /**
     * Returns {@code true} if the user should be gated by the App Lock screen right now.
     */
    public boolean shouldEnforceAppLock() {
        SecureStorageManager storage = getSecureStorageOrNull();
        if (storage == null) return false;
        return storage.isAppLockEnabled() && !storage.isAppUnlocked();
    }

    /**
     * Records foreground user interaction and resets the optional inactivity auto-lock timer.
     */
    public static void onUserInteraction(@NonNull Context context) {
        SecurityAutomationController ctrl = instance;
        if (ctrl != null) {
            ctrl.recordUserInteraction();
        }
    }

    public void recordUserInteraction() {
        lastInteractionMs = System.currentTimeMillis();
        scheduleInactivityTimerIfNeeded();
    }

    /**
     * Re-evaluates security flags on the currently resumed activity immediately after a user
     * toggles a privacy setting.
     */
    public void refreshActiveWindowSecurity() {
        Activity resumed = currentResumedActivity.get();
        if (resumed != null && !resumed.isFinishing()) {
            ScreenSecurityManager.applyToActivity(resumed, resolveSurface(resumed), false);
        }
        scheduleInactivityTimerIfNeeded();
    }

    @VisibleForTesting
    public void handleScreenOff() {
        cancelInactivityTimer();
        PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
        if (cfg.autoRelockChats) {
            ChatPrivacyManager.relockAllConversations();
        }
        if (cfg.autoLockRulesEnabled && cfg.lockOnScreenOff) {
            SecureStorageManager storage = getSecureStorageOrNull();
            if (storage != null && storage.isAppLockEnabled()) {
                storage.setAppUnlocked(false);
            }
        }
    }

    private void handleInactivityTimeoutFired() {
        if (startedActivityIds.isEmpty()) return;
        PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
        if (!cfg.autoLockRulesEnabled || !cfg.inactivityProtectionEnabled || cfg.inactivityTimeoutSeconds <= 0) {
            return;
        }
        long elapsedMs = System.currentTimeMillis() - lastInteractionMs;
        long targetMs = cfg.inactivityTimeoutSeconds * 1000L;
        if (elapsedMs + 250L < targetMs) {
            inactivityHandler.postDelayed(inactivityLockRunnable, targetMs - elapsedMs);
            return;
        }
        SecureStorageManager storage = getSecureStorageOrNull();
        if (storage != null && storage.isAppLockEnabled() && storage.isAppUnlocked()) {
            storage.setAppUnlocked(false);
            if (cfg.autoRelockChats) {
                ChatPrivacyManager.relockAllConversations();
            }
            Activity resumed = currentResumedActivity.get();
            if (resumed != null && !resumed.isFinishing()) {
                // Ask host activity to enforce lock on next frame via broadcast-free hook
                if (resumed instanceof InactivityLockListener) {
                    ((InactivityLockListener) resumed).onInactivityLockTriggered();
                }
            }
        }
    }

    public interface InactivityLockListener {
        void onInactivityLockTriggered();
    }

    private void scheduleInactivityTimerIfNeeded() {
        cancelInactivityTimer();
        if (startedActivityIds.isEmpty()) return;
        PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
        SecureStorageManager storage = getSecureStorageOrNull();
        boolean lockActive = storage != null && storage.isAppLockEnabled() && storage.isAppUnlocked();
        if (!lockActive || !cfg.autoLockRulesEnabled || !cfg.inactivityProtectionEnabled || cfg.inactivityTimeoutSeconds <= 0) {
            return;
        }
        inactivityHandler.postDelayed(inactivityLockRunnable, cfg.inactivityTimeoutSeconds * 1000L);
    }

    private void cancelInactivityTimer() {
        inactivityHandler.removeCallbacks(inactivityLockRunnable);
    }

    @NonNull
    private static ScreenSecurityManager.ScreenSurface resolveSurface(@NonNull Activity activity) {
        if (activity instanceof SecureSurfaceProvider) {
            return ((SecureSurfaceProvider) activity).getPrivacyScreenSurface();
        }
        return ScreenSecurityManager.ScreenSurface.STANDARD;
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
        ScreenSecurityManager.applyToActivity(activity, resolveSurface(activity), false);
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
        isChangingConfigurations = false;
        startedActivityIds.add(System.identityHashCode(activity));
        ScreenSecurityManager.applyToActivity(activity, resolveSurface(activity), false);
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        currentResumedActivity = new WeakReference<>(activity);
        lastInteractionMs = System.currentTimeMillis();
        ScreenSecurityManager.applyToActivity(activity, resolveSurface(activity), false);
        PrivacyPinManager.handleBiometricInvalidationIfNeeded(application);
        scheduleInactivityTimerIfNeeded();
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
        PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
        if (cfg.recentAppsProtection && !activity.isChangingConfigurations()) {
            ScreenSecurityManager.applyToActivity(activity, resolveSurface(activity), true);
        }
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
        isChangingConfigurations = activity.isChangingConfigurations();
        startedActivityIds.remove(System.identityHashCode(activity));
        if (startedActivityIds.isEmpty() && !isChangingConfigurations) {
            cancelInactivityTimer();
            PrivacyConfig cfg = PrivacyRepository.getInstance(application).getConfig();
            if (cfg.backgroundProtectionEnabled && cfg.autoRelockChats) {
                ChatPrivacyManager.relockAllConversations();
            }
            if (cfg.autoLockRulesEnabled && cfg.backgroundProtectionEnabled && cfg.lockOnBackground) {
                lockAppImmediatelyIfEnabled();
            }
        }
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
        // No sensitive data persisted into savedInstanceState.
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
        startedActivityIds.remove(System.identityHashCode(activity));
        Activity resumed = currentResumedActivity.get();
        if (resumed == activity) {
            currentResumedActivity.clear();
        }
    }

    /**
     * Collects a live device &amp; configuration security snapshot for the Privacy &amp; Security
     * dashboard's Security Information section.
     */
    @NonNull
    public static SecurityReport collectSecurityReport(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        PrivacyConfig cfg = PrivacyRepository.getInstance(appCtx).getConfig();
        boolean pinConfigured = PrivacyPinManager.hasPinConfigured(appCtx);

        boolean bioHardware = false;
        boolean bioEnrolled = false;
        try {
            BiometricManager bm = BiometricManager.from(appCtx);
            int authMask = BiometricManager.Authenticators.BIOMETRIC_STRONG
                    | BiometricManager.Authenticators.BIOMETRIC_WEAK;
            int status = bm.canAuthenticate(authMask);
            bioHardware = status != BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
                    && status != BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED;
            bioEnrolled = status == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Exception ignored) {
        }

        boolean keyguardSecure = false;
        try {
            KeyguardManager km = (KeyguardManager) appCtx.getSystemService(Context.KEYGUARD_SERVICE);
            keyguardSecure = km != null && km.isDeviceSecure();
        } catch (Exception ignored) {
        }

        LocalCryptoManager.KeystoreCapabilities ks = LocalCryptoManager.inspectCapabilities(appCtx);
        int vaultCount = PrivateMediaVaultManager.getItemCount(appCtx);
        long vaultBytes = PrivateMediaVaultManager.getTotalVaultBytes(appCtx);
        long reclaimable = LocalDataCleanupManager.estimateReclaimableBytes(appCtx, cfg);

        return new SecurityReport(
                cfg.countEnabledProtections(),
                TOTAL_TRACKED_PROTECTIONS,
                cfg.appLockEnabled,
                pinConfigured,
                bioHardware,
                bioEnrolled,
                cfg.biometricEnabled,
                ks.biometricGuardKeyValid,
                keyguardSecure,
                ks.keystoreAvailable,
                ks.hardwareBacked,
                ks.strongBoxSupported,
                cfg.isAnyGlobalWindowFlagSecureRequired(),
                cfg.recentAppsProtection,
                cfg.lockedConversationIds.size(),
                cfg.hiddenConversationIds.size(),
                vaultCount,
                vaultBytes,
                reclaimable
        );
    }

    @Nullable
    private SecureStorageManager getSecureStorageOrNull() {
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                return ServiceLocator.INSTANCE.getSessionManager().getSecureStorage();
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
