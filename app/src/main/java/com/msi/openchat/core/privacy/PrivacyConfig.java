package com.msi.openchat.core.privacy;

import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Immutable local-only Privacy & Security configuration snapshot.
 * Every control maps to an independently manageable on-device preference stored in
 * {@code SharedPreferences} ({@code openchat_privacy_prefs}). No remote or Firebase nodes are used.
 */
public final class PrivacyConfig {

    public enum NotificationPrivacyMode {
        SHOW_FULL("show_full"),
        SENDER_ONLY("sender_only"),
        HIDE_CONTENT("hide_content"),
        GENERIC_PRIVATE("generic_private");

        public final String key;

        NotificationPrivacyMode(@NonNull String key) {
            this.key = key;
        }

        @NonNull
        public static NotificationPrivacyMode fromKey(String key) {
            if (key == null) return SHOW_FULL;
            for (NotificationPrivacyMode mode : values()) {
                if (mode.key.equals(key)) return mode;
            }
            return SHOW_FULL;
        }
    }

    // Supported inactivity timeout options in seconds (0 = Off / Immediate on background)
    public static final int[] INACTIVITY_TIMEOUT_OPTIONS_SEC = new int[]{0, 15, 30, 60, 300, 900};

    // Supported retention periods in days for automatic cache cleanup
    public static final int[] CLEANUP_RETENTION_DAYS_OPTIONS = new int[]{1, 3, 7, 14, 30};

    // 1. App Protection
    public final boolean appLockEnabled;
    public final boolean biometricEnabled;
    public final boolean lockOnBackground;
    public final boolean lockOnScreenOff;
    public final boolean lockOnRestart;
    public final int inactivityTimeoutSeconds;
    public final boolean authenticateProtectedSections;

    // 2. Screen Privacy
    public final boolean globalScreenProtection;
    public final boolean screenRecordingProtection;
    public final boolean protectedChatScreenSecurity;
    public final boolean privateMediaViewerSecurity;
    public final boolean lockedSectionScreenSecurity;
    public final boolean recentAppsProtection;

    // 3. Chat Privacy (local device UI protection only)
    public final boolean hideLockedChatPreviews;
    public final boolean autoRelockChats;
    public final boolean chatAccessAuthEnabled;
    @NonNull public final Set<String> lockedConversationIds;
    @NonNull public final Set<String> hiddenConversationIds;

    // 4. Local Data Protection
    public final boolean localEncryptionEnabled;
    public final boolean autoCleanupEnabled;
    public final int cleanupRetentionDays;
    public final boolean cleanupTempFiles;
    public final boolean cleanupThumbnails;
    public final boolean cleanupCachedMedia;
    public final boolean cleanupDownloads;
    public final boolean cleanupSecurityCaches;
    public final boolean cleanupOnLogout;
    public final long lastCleanupAtMs;

    // 5. Notification Privacy
    @NonNull public final NotificationPrivacyMode messagePrivacyMode;
    @NonNull public final NotificationPrivacyMode groupPrivacyMode;
    @NonNull public final NotificationPrivacyMode socialPrivacyMode;
    @NonNull public final NotificationPrivacyMode missedCallPrivacyMode;
    public final boolean hideMessagePreview;
    public final boolean hideSenderInfo;
    public final boolean hideLockScreenContent;
    public final boolean disableSensitivePreviews;
    public final boolean redactLockedChatNotifications;

    // 6. Security Automation
    public final boolean autoLockRulesEnabled;
    public final boolean backgroundProtectionEnabled;
    public final boolean inactivityProtectionEnabled;
    public final boolean protectedScreenTransitionsEnabled;

    private PrivacyConfig(@NonNull Builder b) {
        this.appLockEnabled = b.appLockEnabled;
        this.biometricEnabled = b.biometricEnabled;
        this.lockOnBackground = b.lockOnBackground;
        this.lockOnScreenOff = b.lockOnScreenOff;
        this.lockOnRestart = b.lockOnRestart;
        this.inactivityTimeoutSeconds = Math.max(0, b.inactivityTimeoutSeconds);
        this.authenticateProtectedSections = b.authenticateProtectedSections;

        this.globalScreenProtection = b.globalScreenProtection;
        this.screenRecordingProtection = b.screenRecordingProtection;
        this.protectedChatScreenSecurity = b.protectedChatScreenSecurity;
        this.privateMediaViewerSecurity = b.privateMediaViewerSecurity;
        this.lockedSectionScreenSecurity = b.lockedSectionScreenSecurity;
        this.recentAppsProtection = b.recentAppsProtection;

        this.hideLockedChatPreviews = b.hideLockedChatPreviews;
        this.autoRelockChats = b.autoRelockChats;
        this.chatAccessAuthEnabled = b.chatAccessAuthEnabled;
        this.lockedConversationIds = Collections.unmodifiableSet(new LinkedHashSet<>(b.lockedConversationIds));
        this.hiddenConversationIds = Collections.unmodifiableSet(new LinkedHashSet<>(b.hiddenConversationIds));

        this.localEncryptionEnabled = b.localEncryptionEnabled;
        this.autoCleanupEnabled = b.autoCleanupEnabled;
        this.cleanupRetentionDays = Math.max(1, b.cleanupRetentionDays);
        this.cleanupTempFiles = b.cleanupTempFiles;
        this.cleanupThumbnails = b.cleanupThumbnails;
        this.cleanupCachedMedia = b.cleanupCachedMedia;
        this.cleanupDownloads = b.cleanupDownloads;
        this.cleanupSecurityCaches = b.cleanupSecurityCaches;
        this.cleanupOnLogout = b.cleanupOnLogout;
        this.lastCleanupAtMs = Math.max(0L, b.lastCleanupAtMs);

        this.messagePrivacyMode = b.messagePrivacyMode;
        this.groupPrivacyMode = b.groupPrivacyMode;
        this.socialPrivacyMode = b.socialPrivacyMode;
        this.missedCallPrivacyMode = b.missedCallPrivacyMode;
        this.hideMessagePreview = b.hideMessagePreview;
        this.hideSenderInfo = b.hideSenderInfo;
        this.hideLockScreenContent = b.hideLockScreenContent;
        this.disableSensitivePreviews = b.disableSensitivePreviews;
        this.redactLockedChatNotifications = b.redactLockedChatNotifications;

        this.autoLockRulesEnabled = b.autoLockRulesEnabled;
        this.backgroundProtectionEnabled = b.backgroundProtectionEnabled;
        this.inactivityProtectionEnabled = b.inactivityProtectionEnabled;
        this.protectedScreenTransitionsEnabled = b.protectedScreenTransitionsEnabled;
    }

    @NonNull
    public static PrivacyConfig defaults() {
        return new Builder().build();
    }

    @NonNull
    public Builder toBuilder() {
        return new Builder(this);
    }

    /**
     * Counts actively enabled protection controls for dashboard status summaries.
     */
    public int countEnabledProtections() {
        int count = 0;
        if (appLockEnabled) count++;
        if (biometricEnabled) count++;
        if (globalScreenProtection || screenRecordingProtection) count++;
        if (recentAppsProtection) count++;
        if (protectedChatScreenSecurity || privateMediaViewerSecurity || lockedSectionScreenSecurity) count++;
        if (!lockedConversationIds.isEmpty() || !hiddenConversationIds.isEmpty()) count++;
        if (localEncryptionEnabled) count++;
        if (autoCleanupEnabled || cleanupOnLogout) count++;
        if (hideMessagePreview || hideSenderInfo || hideLockScreenContent || disableSensitivePreviews
                || messagePrivacyMode != NotificationPrivacyMode.SHOW_FULL) {
            count++;
        }
        if (autoLockRulesEnabled && (lockOnBackground || lockOnScreenOff || lockOnRestart)) count++;
        if (inactivityProtectionEnabled && inactivityTimeoutSeconds > 0) count++;
        return count;
    }

    public boolean isAnyGlobalWindowFlagSecureRequired() {
        return globalScreenProtection || screenRecordingProtection;
    }

    public static final class Builder {
        public boolean appLockEnabled = false;
        public boolean biometricEnabled = false;
        public boolean lockOnBackground = true;
        public boolean lockOnScreenOff = true;
        public boolean lockOnRestart = true;
        public int inactivityTimeoutSeconds = 0;
        public boolean authenticateProtectedSections = true;

        public boolean globalScreenProtection = false;
        public boolean screenRecordingProtection = false;
        public boolean protectedChatScreenSecurity = true;
        public boolean privateMediaViewerSecurity = true;
        public boolean lockedSectionScreenSecurity = true;
        public boolean recentAppsProtection = false;

        public boolean hideLockedChatPreviews = true;
        public boolean autoRelockChats = true;
        public boolean chatAccessAuthEnabled = true;
        @NonNull public Set<String> lockedConversationIds = new LinkedHashSet<>();
        @NonNull public Set<String> hiddenConversationIds = new LinkedHashSet<>();

        public boolean localEncryptionEnabled = true;
        public boolean autoCleanupEnabled = false;
        public int cleanupRetentionDays = 7;
        public boolean cleanupTempFiles = true;
        public boolean cleanupThumbnails = true;
        public boolean cleanupCachedMedia = false;
        public boolean cleanupDownloads = false;
        public boolean cleanupSecurityCaches = false;
        public boolean cleanupOnLogout = false;
        public long lastCleanupAtMs = 0L;

        @NonNull public NotificationPrivacyMode messagePrivacyMode = NotificationPrivacyMode.SHOW_FULL;
        @NonNull public NotificationPrivacyMode groupPrivacyMode = NotificationPrivacyMode.SHOW_FULL;
        @NonNull public NotificationPrivacyMode socialPrivacyMode = NotificationPrivacyMode.SHOW_FULL;
        @NonNull public NotificationPrivacyMode missedCallPrivacyMode = NotificationPrivacyMode.SHOW_FULL;
        public boolean hideMessagePreview = false;
        public boolean hideSenderInfo = false;
        public boolean hideLockScreenContent = false;
        public boolean disableSensitivePreviews = false;
        public boolean redactLockedChatNotifications = true;

        public boolean autoLockRulesEnabled = true;
        public boolean backgroundProtectionEnabled = true;
        public boolean inactivityProtectionEnabled = false;
        public boolean protectedScreenTransitionsEnabled = true;

        public Builder() {}

        public Builder(@NonNull PrivacyConfig src) {
            this.appLockEnabled = src.appLockEnabled;
            this.biometricEnabled = src.biometricEnabled;
            this.lockOnBackground = src.lockOnBackground;
            this.lockOnScreenOff = src.lockOnScreenOff;
            this.lockOnRestart = src.lockOnRestart;
            this.inactivityTimeoutSeconds = src.inactivityTimeoutSeconds;
            this.authenticateProtectedSections = src.authenticateProtectedSections;

            this.globalScreenProtection = src.globalScreenProtection;
            this.screenRecordingProtection = src.screenRecordingProtection;
            this.protectedChatScreenSecurity = src.protectedChatScreenSecurity;
            this.privateMediaViewerSecurity = src.privateMediaViewerSecurity;
            this.lockedSectionScreenSecurity = src.lockedSectionScreenSecurity;
            this.recentAppsProtection = src.recentAppsProtection;

            this.hideLockedChatPreviews = src.hideLockedChatPreviews;
            this.autoRelockChats = src.autoRelockChats;
            this.chatAccessAuthEnabled = src.chatAccessAuthEnabled;
            this.lockedConversationIds = new LinkedHashSet<>(src.lockedConversationIds);
            this.hiddenConversationIds = new LinkedHashSet<>(src.hiddenConversationIds);

            this.localEncryptionEnabled = src.localEncryptionEnabled;
            this.autoCleanupEnabled = src.autoCleanupEnabled;
            this.cleanupRetentionDays = src.cleanupRetentionDays;
            this.cleanupTempFiles = src.cleanupTempFiles;
            this.cleanupThumbnails = src.cleanupThumbnails;
            this.cleanupCachedMedia = src.cleanupCachedMedia;
            this.cleanupDownloads = src.cleanupDownloads;
            this.cleanupSecurityCaches = src.cleanupSecurityCaches;
            this.cleanupOnLogout = src.cleanupOnLogout;
            this.lastCleanupAtMs = src.lastCleanupAtMs;

            this.messagePrivacyMode = src.messagePrivacyMode;
            this.groupPrivacyMode = src.groupPrivacyMode;
            this.socialPrivacyMode = src.socialPrivacyMode;
            this.missedCallPrivacyMode = src.missedCallPrivacyMode;
            this.hideMessagePreview = src.hideMessagePreview;
            this.hideSenderInfo = src.hideSenderInfo;
            this.hideLockScreenContent = src.hideLockScreenContent;
            this.disableSensitivePreviews = src.disableSensitivePreviews;
            this.redactLockedChatNotifications = src.redactLockedChatNotifications;

            this.autoLockRulesEnabled = src.autoLockRulesEnabled;
            this.backgroundProtectionEnabled = src.backgroundProtectionEnabled;
            this.inactivityProtectionEnabled = src.inactivityProtectionEnabled;
            this.protectedScreenTransitionsEnabled = src.protectedScreenTransitionsEnabled;
        }

        @NonNull
        public PrivacyConfig build() {
            return new PrivacyConfig(this);
        }
    }
}
