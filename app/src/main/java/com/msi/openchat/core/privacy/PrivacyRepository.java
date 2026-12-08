package com.msi.openchat.core.privacy;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.NotificationRepository;
import com.msi.openchat.core.security.SecureStorageManager;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Local-only SharedPreferences repository for {@link PrivacyConfig}.
 * Synchronizes shared flags cleanly with existing {@link SecureStorageManager}
 * (app lock &amp; biometric toggle) and {@link NotificationRepository} (lock-screen privacy)
 * without duplicating storage or introducing any database.
 */
public final class PrivacyRepository {

    public static final String PREFS_NAME = "openchat_privacy_prefs";

    private static final String K_LOCK_ON_BG = "lock_on_background";
    private static final String K_LOCK_ON_SCREEN_OFF = "lock_on_screen_off";
    private static final String K_LOCK_ON_RESTART = "lock_on_restart";
    private static final String K_INACTIVITY_TIMEOUT = "inactivity_timeout_sec";
    private static final String K_AUTH_PROTECTED_SECTIONS = "auth_protected_sections";

    private static final String K_GLOBAL_SCREEN_PROT = "global_screen_protection";
    private static final String K_SCREEN_RECORDING_PROT = "screen_recording_protection";
    private static final String K_PROTECTED_CHAT_SCREEN_SEC = "protected_chat_screen_security";
    private static final String K_PRIVATE_MEDIA_SCREEN_SEC = "private_media_viewer_security";
    private static final String K_LOCKED_SECTION_SCREEN_SEC = "locked_section_screen_security";
    private static final String K_RECENT_APPS_PROT = "recent_apps_protection";

    private static final String K_HIDE_LOCKED_PREVIEWS = "hide_locked_chat_previews";
    private static final String K_AUTO_RELOCK_CHATS = "auto_relock_chats";
    private static final String K_CHAT_ACCESS_AUTH = "chat_access_auth_enabled";
    private static final String K_LOCKED_CONV_IDS = "locked_conversation_ids";
    private static final String K_HIDDEN_CONV_IDS = "hidden_conversation_ids";

    private static final String K_LOCAL_ENCRYPTION = "local_encryption_enabled";
    private static final String K_AUTO_CLEANUP = "auto_cleanup_enabled";
    private static final String K_CLEANUP_RETENTION_DAYS = "cleanup_retention_days";
    private static final String K_CLEANUP_TEMP = "cleanup_temp_files";
    private static final String K_CLEANUP_THUMBS = "cleanup_thumbnails";
    private static final String K_CLEANUP_MEDIA = "cleanup_cached_media";
    private static final String K_CLEANUP_DOWNLOADS = "cleanup_downloads";
    private static final String K_CLEANUP_SECURITY = "cleanup_security_caches";
    private static final String K_CLEANUP_ON_LOGOUT = "cleanup_on_logout";
    private static final String K_LAST_CLEANUP_MS = "last_cleanup_at_ms";

    private static final String K_MSG_PRIVACY_MODE = "notif_msg_privacy_mode";
    private static final String K_GROUP_PRIVACY_MODE = "notif_group_privacy_mode";
    private static final String K_SOCIAL_PRIVACY_MODE = "notif_social_privacy_mode";
    private static final String K_MISSED_CALL_PRIVACY_MODE = "notif_missed_call_privacy_mode";
    private static final String K_HIDE_MSG_PREVIEW = "notif_hide_message_preview";
    private static final String K_HIDE_SENDER_INFO = "notif_hide_sender_info";
    private static final String K_HIDE_LOCK_SCREEN = "notif_hide_lock_screen";
    private static final String K_DISABLE_SENSITIVE_PREVIEWS = "notif_disable_sensitive_previews";
    private static final String K_REDACT_LOCKED_CHAT_NOTIFS = "notif_redact_locked_chats";

    private static final String K_AUTO_LOCK_RULES = "auto_lock_rules_enabled";
    private static final String K_BG_PROTECTION = "background_protection_enabled";
    private static final String K_INACTIVITY_PROTECTION = "inactivity_protection_enabled";
    private static final String K_PROTECTED_TRANSITIONS = "protected_screen_transitions_enabled";

    public interface ConfigListener {
        void onPrivacyConfigChanged(@NonNull PrivacyConfig config);
    }

    public interface ConfigMutator {
        void mutate(@NonNull PrivacyConfig.Builder builder);
    }

    private static volatile PrivacyRepository instance;
    private static volatile Context boundAppContext;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final CopyOnWriteArraySet<ConfigListener> listeners = new CopyOnWriteArraySet<>();
    private final Object lock = new Object();
    private volatile PrivacyConfig cached;

    private PrivacyRepository(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.cached = readFromPrefs();
    }

    @NonNull
    public static PrivacyRepository getInstance(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        PrivacyRepository current = instance;
        if (current != null && boundAppContext == appCtx) {
            return current;
        }
        synchronized (PrivacyRepository.class) {
            if (instance == null || boundAppContext != appCtx) {
                boundAppContext = appCtx;
                instance = new PrivacyRepository(appCtx);
            }
            return instance;
        }
    }

    @VisibleForTesting
    public static void resetInstanceForTests() {
        synchronized (PrivacyRepository.class) {
            instance = null;
            boundAppContext = null;
        }
    }

    @NonNull
    public PrivacyConfig getConfig() {
        PrivacyConfig base = cached;
        // Keep app lock / biometric flags fresh against SecureStorageManager
        boolean appLock = readSecureAppLockEnabled();
        boolean biometric = readSecureBiometricEnabled();
        if (base.appLockEnabled != appLock || base.biometricEnabled != biometric) {
            synchronized (lock) {
                PrivacyConfig updated = cached.toBuilder()
                        .build();
                PrivacyConfig.Builder b = updated.toBuilder();
                b.appLockEnabled = appLock;
                b.biometricEnabled = biometric;
                cached = b.build();
                return cached;
            }
        }
        return base;
    }

    @NonNull
    public PrivacyConfig update(@NonNull ConfigMutator mutator) {
        PrivacyConfig previous;
        PrivacyConfig next;
        synchronized (lock) {
            previous = getConfig();
            PrivacyConfig.Builder builder = previous.toBuilder();
            mutator.mutate(builder);
            next = builder.build();
            writeToPrefs(next);
            cached = next;
        }

        if (previous.appLockEnabled != next.appLockEnabled
                || previous.biometricEnabled != next.biometricEnabled) {
            syncSecureLockFlags(next.appLockEnabled, next.biometricEnabled);
        }

        // Sync lock-screen privacy flag with existing NotificationRepository so channels update immediately
        if (previous.hideLockScreenContent != next.hideLockScreenContent) {
            try {
                NotificationRepository notifRepo = NotificationRepository.getInstance(appContext);
                NotificationConfig nCfg = notifRepo.getConfig();
                if (nCfg.hideLockScreenContent != next.hideLockScreenContent) {
                    notifRepo.update(cfg -> cfg.toBuilder()
                            .setHideLockScreenContent(next.hideLockScreenContent)
                            .build());
                }
            } catch (Exception ignored) {
            }
        }

        // Reschedule periodic WorkManager cleanup if cleanup schedule changed
        if (previous.autoCleanupEnabled != next.autoCleanupEnabled
                || previous.cleanupRetentionDays != next.cleanupRetentionDays) {
            LocalDataCleanupManager.syncScheduledCleanup(appContext, next);
        }

        notifyListeners(next);
        return next;
    }

    /**
     * Resets local privacy preferences to safe defaults without deleting user files,
     * Firebase data, or private vault media. Optionally preserves App Lock PIN unless cleared explicitly.
     */
    @NonNull
    public PrivacyConfig resetPreferencesToDefaults(boolean keepAppLockState) {
        boolean prevAppLock = readSecureAppLockEnabled();
        boolean prevBio = readSecureBiometricEnabled();
        PrivacyConfig next = update(b -> {
            PrivacyConfig d = PrivacyConfig.defaults();
            b.appLockEnabled = keepAppLockState && prevAppLock;
            b.biometricEnabled = keepAppLockState && prevBio;
            b.lockOnBackground = d.lockOnBackground;
            b.lockOnScreenOff = d.lockOnScreenOff;
            b.lockOnRestart = d.lockOnRestart;
            b.inactivityTimeoutSeconds = d.inactivityTimeoutSeconds;
            b.authenticateProtectedSections = d.authenticateProtectedSections;

            b.globalScreenProtection = d.globalScreenProtection;
            b.screenRecordingProtection = d.screenRecordingProtection;
            b.protectedChatScreenSecurity = d.protectedChatScreenSecurity;
            b.privateMediaViewerSecurity = d.privateMediaViewerSecurity;
            b.lockedSectionScreenSecurity = d.lockedSectionScreenSecurity;
            b.recentAppsProtection = d.recentAppsProtection;

            b.hideLockedChatPreviews = d.hideLockedChatPreviews;
            b.autoRelockChats = d.autoRelockChats;
            b.chatAccessAuthEnabled = d.chatAccessAuthEnabled;
            b.lockedConversationIds = new LinkedHashSet<>();
            b.hiddenConversationIds = new LinkedHashSet<>();

            b.localEncryptionEnabled = d.localEncryptionEnabled;
            b.autoCleanupEnabled = d.autoCleanupEnabled;
            b.cleanupRetentionDays = d.cleanupRetentionDays;
            b.cleanupTempFiles = d.cleanupTempFiles;
            b.cleanupThumbnails = d.cleanupThumbnails;
            b.cleanupCachedMedia = d.cleanupCachedMedia;
            b.cleanupDownloads = d.cleanupDownloads;
            b.cleanupSecurityCaches = d.cleanupSecurityCaches;
            b.cleanupOnLogout = d.cleanupOnLogout;

            b.messagePrivacyMode = d.messagePrivacyMode;
            b.groupPrivacyMode = d.groupPrivacyMode;
            b.socialPrivacyMode = d.socialPrivacyMode;
            b.missedCallPrivacyMode = d.missedCallPrivacyMode;
            b.hideMessagePreview = d.hideMessagePreview;
            b.hideSenderInfo = d.hideSenderInfo;
            b.hideLockScreenContent = d.hideLockScreenContent;
            b.disableSensitivePreviews = d.disableSensitivePreviews;
            b.redactLockedChatNotifications = d.redactLockedChatNotifications;

            b.autoLockRulesEnabled = d.autoLockRulesEnabled;
            b.backgroundProtectionEnabled = d.backgroundProtectionEnabled;
            b.inactivityProtectionEnabled = d.inactivityProtectionEnabled;
            b.protectedScreenTransitionsEnabled = d.protectedScreenTransitionsEnabled;
        });
        if (!keepAppLockState) {
            syncSecureLockFlags(false, false);
        }
        return next;
    }

    public void syncFromSecureStorage() {
        PrivacyConfig current = getConfig();
        notifyListeners(current);
    }

    public void addListener(@NonNull ConfigListener listener, boolean emitImmediately) {
        listeners.add(listener);
        if (emitImmediately) {
            listener.onPrivacyConfigChanged(getConfig());
        }
    }

    public void removeListener(@NonNull ConfigListener listener) {
        listeners.remove(listener);
    }

    private void notifyListeners(@NonNull PrivacyConfig config) {
        for (ConfigListener listener : listeners) {
            try {
                listener.onPrivacyConfigChanged(config);
            } catch (Exception ignored) {
            }
        }
    }

    @NonNull
    private PrivacyConfig readFromPrefs() {
        PrivacyConfig.Builder b = new PrivacyConfig.Builder();
        b.appLockEnabled = readSecureAppLockEnabled();
        b.biometricEnabled = readSecureBiometricEnabled();

        b.lockOnBackground = prefs.getBoolean(K_LOCK_ON_BG, true);
        b.lockOnScreenOff = prefs.getBoolean(K_LOCK_ON_SCREEN_OFF, true);
        b.lockOnRestart = prefs.getBoolean(K_LOCK_ON_RESTART, true);
        b.inactivityTimeoutSeconds = prefs.getInt(K_INACTIVITY_TIMEOUT, 0);
        b.authenticateProtectedSections = prefs.getBoolean(K_AUTH_PROTECTED_SECTIONS, true);

        b.globalScreenProtection = prefs.getBoolean(K_GLOBAL_SCREEN_PROT, false);
        b.screenRecordingProtection = prefs.getBoolean(K_SCREEN_RECORDING_PROT, false);
        b.protectedChatScreenSecurity = prefs.getBoolean(K_PROTECTED_CHAT_SCREEN_SEC, true);
        b.privateMediaViewerSecurity = prefs.getBoolean(K_PRIVATE_MEDIA_SCREEN_SEC, true);
        b.lockedSectionScreenSecurity = prefs.getBoolean(K_LOCKED_SECTION_SCREEN_SEC, true);
        b.recentAppsProtection = prefs.getBoolean(K_RECENT_APPS_PROT, false);

        b.hideLockedChatPreviews = prefs.getBoolean(K_HIDE_LOCKED_PREVIEWS, true);
        b.autoRelockChats = prefs.getBoolean(K_AUTO_RELOCK_CHATS, true);
        b.chatAccessAuthEnabled = prefs.getBoolean(K_CHAT_ACCESS_AUTH, true);
        Set<String> locked = prefs.getStringSet(K_LOCKED_CONV_IDS, null);
        if (locked != null) {
            b.lockedConversationIds = new LinkedHashSet<>(locked);
        }
        Set<String> hidden = prefs.getStringSet(K_HIDDEN_CONV_IDS, null);
        if (hidden != null) {
            b.hiddenConversationIds = new LinkedHashSet<>(hidden);
        }

        b.localEncryptionEnabled = prefs.getBoolean(K_LOCAL_ENCRYPTION, true);
        b.autoCleanupEnabled = prefs.getBoolean(K_AUTO_CLEANUP, false);
        b.cleanupRetentionDays = prefs.getInt(K_CLEANUP_RETENTION_DAYS, 7);
        b.cleanupTempFiles = prefs.getBoolean(K_CLEANUP_TEMP, true);
        b.cleanupThumbnails = prefs.getBoolean(K_CLEANUP_THUMBS, true);
        b.cleanupCachedMedia = prefs.getBoolean(K_CLEANUP_MEDIA, false);
        b.cleanupDownloads = prefs.getBoolean(K_CLEANUP_DOWNLOADS, false);
        b.cleanupSecurityCaches = prefs.getBoolean(K_CLEANUP_SECURITY, false);
        b.cleanupOnLogout = prefs.getBoolean(K_CLEANUP_ON_LOGOUT, false);
        b.lastCleanupAtMs = prefs.getLong(K_LAST_CLEANUP_MS, 0L);

        b.messagePrivacyMode = PrivacyConfig.NotificationPrivacyMode.fromKey(
                prefs.getString(K_MSG_PRIVACY_MODE, PrivacyConfig.NotificationPrivacyMode.SHOW_FULL.key));
        b.groupPrivacyMode = PrivacyConfig.NotificationPrivacyMode.fromKey(
                prefs.getString(K_GROUP_PRIVACY_MODE, PrivacyConfig.NotificationPrivacyMode.SHOW_FULL.key));
        b.socialPrivacyMode = PrivacyConfig.NotificationPrivacyMode.fromKey(
                prefs.getString(K_SOCIAL_PRIVACY_MODE, PrivacyConfig.NotificationPrivacyMode.SHOW_FULL.key));
        b.missedCallPrivacyMode = PrivacyConfig.NotificationPrivacyMode.fromKey(
                prefs.getString(K_MISSED_CALL_PRIVACY_MODE, PrivacyConfig.NotificationPrivacyMode.SHOW_FULL.key));
        b.hideMessagePreview = prefs.getBoolean(K_HIDE_MSG_PREVIEW, false);
        b.hideSenderInfo = prefs.getBoolean(K_HIDE_SENDER_INFO, false);
        boolean notifHideLock = false;
        try {
            notifHideLock = NotificationRepository.getInstance(appContext).getConfig().hideLockScreenContent;
        } catch (Exception ignored) {
        }
        b.hideLockScreenContent = prefs.contains(K_HIDE_LOCK_SCREEN)
                ? prefs.getBoolean(K_HIDE_LOCK_SCREEN, notifHideLock)
                : notifHideLock;
        b.disableSensitivePreviews = prefs.getBoolean(K_DISABLE_SENSITIVE_PREVIEWS, false);
        b.redactLockedChatNotifications = prefs.getBoolean(K_REDACT_LOCKED_CHAT_NOTIFS, true);

        b.autoLockRulesEnabled = prefs.getBoolean(K_AUTO_LOCK_RULES, true);
        b.backgroundProtectionEnabled = prefs.getBoolean(K_BG_PROTECTION, true);
        b.inactivityProtectionEnabled = prefs.getBoolean(K_INACTIVITY_PROTECTION, false);
        b.protectedScreenTransitionsEnabled = prefs.getBoolean(K_PROTECTED_TRANSITIONS, true);
        return b.build();
    }

    private void writeToPrefs(@NonNull PrivacyConfig c) {
        prefs.edit()
                .putBoolean(K_LOCK_ON_BG, c.lockOnBackground)
                .putBoolean(K_LOCK_ON_SCREEN_OFF, c.lockOnScreenOff)
                .putBoolean(K_LOCK_ON_RESTART, c.lockOnRestart)
                .putInt(K_INACTIVITY_TIMEOUT, c.inactivityTimeoutSeconds)
                .putBoolean(K_AUTH_PROTECTED_SECTIONS, c.authenticateProtectedSections)

                .putBoolean(K_GLOBAL_SCREEN_PROT, c.globalScreenProtection)
                .putBoolean(K_SCREEN_RECORDING_PROT, c.screenRecordingProtection)
                .putBoolean(K_PROTECTED_CHAT_SCREEN_SEC, c.protectedChatScreenSecurity)
                .putBoolean(K_PRIVATE_MEDIA_SCREEN_SEC, c.privateMediaViewerSecurity)
                .putBoolean(K_LOCKED_SECTION_SCREEN_SEC, c.lockedSectionScreenSecurity)
                .putBoolean(K_RECENT_APPS_PROT, c.recentAppsProtection)

                .putBoolean(K_HIDE_LOCKED_PREVIEWS, c.hideLockedChatPreviews)
                .putBoolean(K_AUTO_RELOCK_CHATS, c.autoRelockChats)
                .putBoolean(K_CHAT_ACCESS_AUTH, c.chatAccessAuthEnabled)
                .putStringSet(K_LOCKED_CONV_IDS, new HashSet<>(c.lockedConversationIds))
                .putStringSet(K_HIDDEN_CONV_IDS, new HashSet<>(c.hiddenConversationIds))

                .putBoolean(K_LOCAL_ENCRYPTION, c.localEncryptionEnabled)
                .putBoolean(K_AUTO_CLEANUP, c.autoCleanupEnabled)
                .putInt(K_CLEANUP_RETENTION_DAYS, c.cleanupRetentionDays)
                .putBoolean(K_CLEANUP_TEMP, c.cleanupTempFiles)
                .putBoolean(K_CLEANUP_THUMBS, c.cleanupThumbnails)
                .putBoolean(K_CLEANUP_MEDIA, c.cleanupCachedMedia)
                .putBoolean(K_CLEANUP_DOWNLOADS, c.cleanupDownloads)
                .putBoolean(K_CLEANUP_SECURITY, c.cleanupSecurityCaches)
                .putBoolean(K_CLEANUP_ON_LOGOUT, c.cleanupOnLogout)
                .putLong(K_LAST_CLEANUP_MS, c.lastCleanupAtMs)

                .putString(K_MSG_PRIVACY_MODE, c.messagePrivacyMode.key)
                .putString(K_GROUP_PRIVACY_MODE, c.groupPrivacyMode.key)
                .putString(K_SOCIAL_PRIVACY_MODE, c.socialPrivacyMode.key)
                .putString(K_MISSED_CALL_PRIVACY_MODE, c.missedCallPrivacyMode.key)
                .putBoolean(K_HIDE_MSG_PREVIEW, c.hideMessagePreview)
                .putBoolean(K_HIDE_SENDER_INFO, c.hideSenderInfo)
                .putBoolean(K_HIDE_LOCK_SCREEN, c.hideLockScreenContent)
                .putBoolean(K_DISABLE_SENSITIVE_PREVIEWS, c.disableSensitivePreviews)
                .putBoolean(K_REDACT_LOCKED_CHAT_NOTIFS, c.redactLockedChatNotifications)

                .putBoolean(K_AUTO_LOCK_RULES, c.autoLockRulesEnabled)
                .putBoolean(K_BG_PROTECTION, c.backgroundProtectionEnabled)
                .putBoolean(K_INACTIVITY_PROTECTION, c.inactivityProtectionEnabled)
                .putBoolean(K_PROTECTED_TRANSITIONS, c.protectedScreenTransitionsEnabled)
                .apply();
    }

    private boolean readSecureAppLockEnabled() {
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                return ServiceLocator.INSTANCE.getSessionManager().getSecureStorage().isAppLockEnabled();
            }
        } catch (Exception ignored) {
        }
        return appContext.getSharedPreferences("openchat_vault_secure_prefs", Context.MODE_PRIVATE)
                .getBoolean("app_lock_enabled", false);
    }

    private boolean readSecureBiometricEnabled() {
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                return ServiceLocator.INSTANCE.getSessionManager().getSecureStorage().isBiometricEnabled();
            }
        } catch (Exception ignored) {
        }
        return appContext.getSharedPreferences("openchat_vault_secure_prefs", Context.MODE_PRIVATE)
                .getBoolean("biometric_enabled", false);
    }

    private void syncSecureLockFlags(boolean appLock, boolean biometric) {
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                SecureStorageManager s = ServiceLocator.INSTANCE.getSessionManager().getSecureStorage();
                s.setAppLockEnabled(appLock);
                s.setBiometricEnabled(biometric);
                return;
            }
        } catch (Exception ignored) {
        }
        appContext.getSharedPreferences("openchat_vault_secure_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("app_lock_enabled", appLock)
                .putBoolean("biometric_enabled", biometric)
                .apply();
    }
}
