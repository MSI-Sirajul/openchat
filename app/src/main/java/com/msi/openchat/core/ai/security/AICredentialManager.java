package com.msi.openchat.core.ai.security;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.privacy.LocalCryptoManager;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Manages AI provider credentials securely on device:
 * <ul>
 *     <li>Default providers (Google Gemini, OpenRouter) resolve credentials via the C++ JNI
 *         {@link NativeCredentialManager} injection interface (never hardcoded or invented).</li>
 *     <li>Users may optionally supply encrypted local overrides for Custom OpenAI-compatible
 *         endpoints (or custom OpenRouter/Gemini keys if desired), encrypted with AES-256-GCM
 *         backed by {@code AndroidKeyStore} via {@link LocalCryptoManager}.</li>
 *     <li>Never stores plaintext credentials, never syncs credentials to Firebase, and never logs keys.</li>
 * </ul>
 */
public final class AICredentialManager {

    private static final String TAG = "OpenChat_AICreds";
    private static final String PREFS_NAME = "openchat_ai_encrypted_credentials";
    private static final String KEY_PREFIX_ENC = "enc_api_key_v1_";
    private static final String AAD_PREFIX = "openchat:ai_cred:";

    public enum CredentialSource {
        NONE,
        CPP_JNI_BRIDGE,
        ENCRYPTED_LOCAL_STORAGE
    }

    public static final class CredentialInspection {
        @NonNull public final AIProviderType providerType;
        public final boolean configured;
        @NonNull public final CredentialSource source;
        @NonNull public final String maskedPreview;
        @NonNull public final NativeCredentialManager.NativeBridgeStatus nativeBridgeStatus;

        public CredentialInspection(
                @NonNull AIProviderType providerType,
                boolean configured,
                @NonNull CredentialSource source,
                @NonNull String maskedPreview,
                @NonNull NativeCredentialManager.NativeBridgeStatus nativeBridgeStatus
        ) {
            this.providerType = providerType;
            this.configured = configured;
            this.source = source;
            this.maskedPreview = maskedPreview;
            this.nativeBridgeStatus = nativeBridgeStatus;
        }
    }

    private final Context appContext;
    private final SharedPreferences prefs;

    public AICredentialManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Encrypts and persists a user-supplied API key strictly inside local Android Keystore storage.
     */
    public boolean saveUserApiKey(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull String rawApiKey
    ) {
        String trimmed = rawApiKey.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        try {
            String prefKey = buildStorageKey(userId, providerType);
            byte[] encrypted = LocalCryptoManager.encryptUtf8(trimmed, AAD_PREFIX + prefKey);
            String encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP);
            prefs.edit().putString(prefKey, encoded).apply();
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Failed encrypting local AI credential for " + providerType.storageKey);
            return false;
        }
    }

    public boolean clearUserApiKey(@NonNull String userId, @NonNull AIProviderType providerType) {
        prefs.edit().remove(buildStorageKey(userId, providerType)).apply();
        return true;
    }

    public void clearAllUserApiKeys(@NonNull String userId) {
        String safeUser = sanitize(userId);
        SharedPreferences.Editor editor = prefs.edit();
        for (AIProviderType type : AIProviderType.values()) {
            editor.remove(KEY_PREFIX_ENC + safeUser + "_" + type.storageKey);
        }
        editor.apply();
    }

    public boolean hasEncryptedUserKey(@NonNull String userId, @NonNull AIProviderType providerType) {
        String encoded = prefs.getString(buildStorageKey(userId, providerType), null);
        return encoded != null && !encoded.trim().isEmpty();
    }

    @NonNull
    public CredentialInspection inspectCredential(
            @NonNull String userId,
            @NonNull AIProviderType providerType
    ) {
        NativeCredentialManager.NativeBridgeStatus bridgeStatus = NativeCredentialManager.getBridgeStatus();
        if (hasEncryptedUserKey(userId, providerType)) {
            char[] decrypted = readEncryptedUserKeyChars(userId, providerType);
            try {
                if (decrypted != null && decrypted.length > 0) {
                    return new CredentialInspection(
                            providerType,
                            true,
                            CredentialSource.ENCRYPTED_LOCAL_STORAGE,
                            maskChars(decrypted),
                            bridgeStatus
                    );
                }
            } finally {
                NativeCredentialManager.wipeChars(decrypted);
            }
        }
        if ((providerType == AIProviderType.GEMINI || providerType == AIProviderType.OPENROUTER)
                && NativeCredentialManager.hasProviderCredential(providerType.jniKey)) {
            return new CredentialInspection(
                    providerType,
                    true,
                    CredentialSource.CPP_JNI_BRIDGE,
                    "Built-in Key",
                    bridgeStatus
            );
        }
        return new CredentialInspection(
                providerType,
                false,
                CredentialSource.NONE,
                "Not Configured",
                bridgeStatus
        );
    }

    /**
     * Resolves a short-lived credential char[] for an outbound request without caching plaintext
     * inside long-lived objects. Callers MUST wipe the returned array via
     * {@link NativeCredentialManager#wipeChars(char[])} in a {@code finally} block.
     */
    @Nullable
    public char[] borrowCredentialChars(
            @NonNull String userId,
            @NonNull AIProviderType providerType
    ) {
        char[] local = readEncryptedUserKeyChars(userId, providerType);
        if (local != null && local.length > 0) {
            return local;
        }
        NativeCredentialManager.wipeChars(local);
        if (providerType == AIProviderType.GEMINI || providerType == AIProviderType.OPENROUTER) {
            return NativeCredentialManager.getProviderCredentialChars(providerType.jniKey);
        }
        return null;
    }

    public <T> T withCredential(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull CredentialConsumer<T> consumer
    ) {
        char[] chars = borrowCredentialChars(userId, providerType);
        try {
            String transientKey = chars != null && chars.length > 0 ? new String(chars) : null;
            return consumer.consume(transientKey);
        } finally {
            NativeCredentialManager.wipeChars(chars);
        }
    }

    /**
     * Reads ONLY a user-supplied Keystore-encrypted API key for user-scoped Cloud Sync backup,
     * never touching built-in C++ JNI bridge credentials.
     */
    public <T> T consumeEncryptedUserKey(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull CredentialConsumer<T> consumer
    ) {
        char[] chars = readEncryptedUserKeyChars(userId, providerType);
        try {
            String transientKey = chars != null && chars.length > 0 ? new String(chars) : null;
            return consumer.consume(transientKey);
        } finally {
            NativeCredentialManager.wipeChars(chars);
        }
    }

    public interface CredentialConsumer<T> {
        T consume(@Nullable String transientApiKey);
    }

    @Nullable
    private char[] readEncryptedUserKeyChars(@NonNull String userId, @NonNull AIProviderType providerType) {
        String prefKey = buildStorageKey(userId, providerType);
        String encoded = prefs.getString(prefKey, null);
        if (encoded == null || encoded.trim().isEmpty()) {
            return null;
        }
        try {
            byte[] envelope = Base64.decode(encoded, Base64.NO_WRAP);
            byte[] aad = (AAD_PREFIX + prefKey).getBytes(StandardCharsets.UTF_8);
            byte[] plainBytes = LocalCryptoManager.decryptBytes(envelope, aad);
            String plainStr = new String(plainBytes, StandardCharsets.UTF_8).trim();
            Arrays.fill(plainBytes, (byte) 0);
            return plainStr.isEmpty() ? null : plainStr.toCharArray();
        } catch (Exception e) {
            Log.w(TAG, "Unable to decrypt local AI credential for " + providerType.storageKey);
            return null;
        }
    }

    @NonNull
    private static String buildStorageKey(@NonNull String userId, @NonNull AIProviderType providerType) {
        return KEY_PREFIX_ENC + sanitize(userId) + "_" + providerType.storageKey;
    }

    @NonNull
    private static String sanitize(@NonNull String userId) {
        String clean = userId.trim().replaceAll("[^a-zA-Z0-9_]", "_");
        return clean.isEmpty() ? "guest" : clean;
    }

    @NonNull
    public static String maskChars(@Nullable char[] chars) {
        if (chars == null || chars.length == 0) return "Not Configured";
        if (chars.length <= 4) return "••••";
        if (chars.length <= 8) {
            return "" + chars[0] + chars[1] + "••••" + chars[chars.length - 2] + chars[chars.length - 1];
        }
        StringBuilder sb = new StringBuilder();
        sb.append(chars[0]).append(chars[1]).append(chars[2]).append(chars[3]);
        sb.append("••••");
        sb.append(chars[chars.length - 4])
                .append(chars[chars.length - 3])
                .append(chars[chars.length - 2])
                .append(chars[chars.length - 1]);
        return sb.toString();
    }
}
