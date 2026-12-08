package com.msi.openchat.core.privacy;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Centralized controller for {@link WindowManager.LayoutParams#FLAG_SECURE} and Recent Apps
 * snapshot protection across OpenChat activities, dialogs, and overlays.
 *
 * <p><strong>Platform limitation:</strong> {@code FLAG_SECURE} instructs Android's SurfaceFlinger
 * to block software screenshots, screen recording, non-secure displays, and Recent Apps previews.
 * It cannot block external cameras, rooted/compromised OS frameworks, or custom ROM hooks.</p>
 */
public final class ScreenSecurityManager {

    public enum ScreenSurface {
        /** Ordinary app screens (Chats list, Friends, Settings, etc.). */
        STANDARD,
        /** An individual locked or hidden conversation. */
        PROTECTED_CHAT,
        /** Private media vault viewer or full-screen media preview of a protected chat. */
        PRIVATE_MEDIA_VIEWER,
        /** PIN/biometric authentication screens, Privacy &amp; Security dashboard, or Hidden/Locked lists. */
        LOCKED_SECTION
    }

    private ScreenSecurityManager() {}

    /**
     * Evaluates whether {@link WindowManager.LayoutParams#FLAG_SECURE} must be active
     * for the given surface according to current local {@link PrivacyConfig}.
     */
    public static boolean shouldApplyFlagSecure(
            @NonNull PrivacyConfig config,
            @NonNull ScreenSurface surface,
            boolean goingToBackground
    ) {
        if (config.isAnyGlobalWindowFlagSecureRequired()) {
            return true;
        }
        if (goingToBackground && config.recentAppsProtection) {
            return true;
        }
        switch (surface) {
            case PROTECTED_CHAT:
                return config.protectedChatScreenSecurity;
            case PRIVATE_MEDIA_VIEWER:
                return config.privateMediaViewerSecurity;
            case LOCKED_SECTION:
                return config.lockedSectionScreenSecurity;
            case STANDARD:
            default:
                return config.recentAppsProtection && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU;
        }
    }

    /**
     * Evaluates whether an activity requires {@code FLAG_SECURE} directly from current saved config.
     */
    public static boolean shouldSecureActivity(
            @NonNull Context context,
            @NonNull ScreenSurface surface
    ) {
        PrivacyConfig config = PrivacyRepository.getInstance(context).getConfig();
        return shouldApplyFlagSecure(config, surface, false);
    }

    /**
     * Applies or clears {@link WindowManager.LayoutParams#FLAG_SECURE} and Android 13+
     * {@code setRecentsScreenshotEnabled} on the given activity safely.
     */
    public static void applyToActivity(
            @Nullable Activity activity,
            @NonNull ScreenSurface surface
    ) {
        applyToActivity(activity, surface, false);
    }

    /**
     * Applies or clears {@link WindowManager.LayoutParams#FLAG_SECURE} and Android 13+
     * {@code setRecentsScreenshotEnabled} with explicit background transition awareness.
     */
    public static void applyToActivity(
            @Nullable Activity activity,
            @NonNull ScreenSurface surface,
            boolean goingToBackground
    ) {
        if (activity == null) return;
        PrivacyConfig config = PrivacyRepository.getInstance(activity).getConfig();
        boolean secure = shouldApplyFlagSecure(config, surface, goingToBackground);
        applyFlagToWindow(activity.getWindow(), secure);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            boolean blockRecents = secure
                    || config.recentAppsProtection
                    || (config.backgroundProtectionEnabled && config.appLockEnabled);
            try {
                activity.setRecentsScreenshotEnabled(!blockRecents);
            } catch (Exception ignored) {
                // Some OEM / Robolectric environments do not implement this API.
            }
        }
    }

    /**
     * Applies or clears {@code FLAG_SECURE} on a standalone {@link Window} (e.g., dialogs,
     * fullscreen media lightbox dialogs, or bottom sheets).
     */
    public static void applyToWindow(
            @NonNull Context context,
            @Nullable Window window,
            @NonNull ScreenSurface surface
    ) {
        if (window == null) return;
        PrivacyConfig config = PrivacyRepository.getInstance(context).getConfig();
        boolean secure = shouldApplyFlagSecure(config, surface, false);
        applyFlagToWindow(window, secure);
    }

    /**
     * Forces {@code FLAG_SECURE} on or off on a window without toggling unnecessary redraws.
     */
    public static void applyFlagToWindow(@Nullable Window window, boolean secure) {
        if (window == null) return;
        int currentFlags = window.getAttributes() != null ? window.getAttributes().flags : 0;
        boolean hasFlag = (currentFlags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
        if (secure && !hasFlag) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else if (!secure && hasFlag) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    /**
     * Returns {@code true} if {@link WindowManager.LayoutParams#FLAG_SECURE} is currently set.
     */
    public static boolean isWindowSecured(@Nullable Window window) {
        if (window == null || window.getAttributes() == null) return false;
        return (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }
}
