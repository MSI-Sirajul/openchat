package com.msi.openchat.core.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.util.Arrays;

/**
 * JNI interface to OpenChat's native C++ Credential Manager ({@code libopenchat_credentials.so}).
 *
 * <p>Handles graceful degradation when the native library is not yet compiled into the APK
 * or when a build was produced without injected native provider credentials. Never fabricates
 * fallback keys or logs raw secret material.</p>
 *
 * <p><strong>Security Warning:</strong> Native C++ libraries and obfuscation cannot guarantee
 * confidentiality of embedded client credentials against static or dynamic reverse engineering.
 * For production deployments using shared API keys, route requests through a server-side
 * authenticated proxy instead of embedding keys in client binaries.</p>
 */
public final class NativeCredentialManager {

    public enum NativeBridgeStatus {
        READY_WITH_NATIVE_LIB,
        READY_WITH_CUSTOM_BRIDGE,
        NATIVE_LIB_NOT_LOADED
    }

    public interface NativeCredentialDelegate {
        boolean isAvailable();
        boolean hasCredential(@NonNull String providerId);
        @Nullable char[] getCredentialChars(@NonNull String providerId);
    }

    private static final String LIB_NAME = "openchat_credentials";
    private static volatile boolean nativeLibraryLoaded = false;
    private static volatile boolean loadAttempted = false;
    @Nullable
    private static volatile NativeCredentialDelegate delegateOverride = null;

    private NativeCredentialManager() {}

    private static void ensureLibraryLoaded() {
        if (loadAttempted) return;
        synchronized (NativeCredentialManager.class) {
            if (loadAttempted) return;
            loadAttempted = true;
            try {
                System.loadLibrary(LIB_NAME);
                nativeLibraryLoaded = nativeIsAvailable();
            } catch (UnsatisfiedLinkError | SecurityException ignored) {
                nativeLibraryLoaded = false;
            }
        }
    }

    /**
     * Registers a custom or runtime-injected native credential delegate (e.g., for NDK-less
     * JVM tests or host-provided runtime credential injection).
     */
    @VisibleForTesting
    public static void setDelegateOverride(@Nullable NativeCredentialDelegate delegate) {
        delegateOverride = delegate;
    }

    @NonNull
    public static NativeBridgeStatus getBridgeStatus() {
        NativeCredentialDelegate override = delegateOverride;
        if (override != null && override.isAvailable()) {
            return NativeBridgeStatus.READY_WITH_CUSTOM_BRIDGE;
        }
        ensureLibraryLoaded();
        return nativeLibraryLoaded
                ? NativeBridgeStatus.READY_WITH_NATIVE_LIB
                : NativeBridgeStatus.NATIVE_LIB_NOT_LOADED;
    }

    public static boolean isNativeBridgeAvailable() {
        return getBridgeStatus() != NativeBridgeStatus.NATIVE_LIB_NOT_LOADED;
    }

    public static boolean hasProviderCredential(@NonNull String providerId) {
        NativeCredentialDelegate override = delegateOverride;
        if (override != null) {
            return override.isAvailable() && override.hasCredential(providerId);
        }
        ensureLibraryLoaded();
        if (!nativeLibraryLoaded) return false;
        try {
            return nativeHasCredential(providerId);
        } catch (UnsatisfiedLinkError ignored) {
            return false;
        }
    }

    /**
     * Fetches a short-lived character array copy of the credential from native memory.
     * Callers MUST overwrite the returned array via {@link #wipeChars(char[])} immediately after use.
     */
    @Nullable
    public static char[] getProviderCredentialChars(@NonNull String providerId) {
        NativeCredentialDelegate override = delegateOverride;
        if (override != null) {
            return override.isAvailable() ? override.getCredentialChars(providerId) : null;
        }
        ensureLibraryLoaded();
        if (!nativeLibraryLoaded) return null;
        try {
            return nativeGetCredentialChars(providerId);
        } catch (UnsatisfiedLinkError ignored) {
            return null;
        }
    }

    public static void wipeChars(@Nullable char[] buffer) {
        if (buffer != null) {
            Arrays.fill(buffer, '\0');
        }
    }

    private static native boolean nativeIsAvailable();

    private static native boolean nativeHasCredential(@NonNull String providerId);

    @Nullable
    private static native char[] nativeGetCredentialChars(@NonNull String providerId);
}
