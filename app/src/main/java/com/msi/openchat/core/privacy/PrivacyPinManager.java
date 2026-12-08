package com.msi.openchat.core.privacy;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.security.SecureStorageManager;

import java.security.GeneralSecurityException;

/**
 * Manages local App Lock PIN hashing, constant-time verification, secure PIN rotation,
 * and escalating local rate limiting without ever storing plaintext PINs in SharedPreferences.
 *
 * <p>Uses {@code PBKDF2WithHmacSHA256} (120,000 iterations, random 16-byte salt) with optional
 * Android Keystore AES-256-GCM envelope wrapping of the stored digest.</p>
 */
public final class PrivacyPinManager {

    public static final String PIN_PREFS_NAME = "openchat_privacy_pin_prefs";
    public static final int PIN_LENGTH = 4;
    public static final int MAX_ATTEMPTS_BEFORE_LOCKOUT = SecureStorageManager.MAX_FAILED_ATTEMPTS;

    private static final String K_PIN_SALT_B64 = "pin_salt_b64";
    private static final String K_PIN_HASH_B64 = "pin_hash_b64";
    private static final String K_PIN_HASH_WRAPPED = "pin_hash_wrapped";
    private static final String K_PIN_ITERATIONS = "pin_iterations";
    private static final String K_PIN_FAILED_ATTEMPTS = "pin_failed_attempts";
    private static final String K_LOCKOUT_UNTIL_MS = "pin_lockout_until_ms";
    private static final String K_LOCKOUT_STAGE = "pin_lockout_stage";
    private static final String K_BIOMETRIC_INVALIDATED_NOTICE = "biometric_invalidated_notice";

    private static final String AAD_PIN_DIGEST = "openchat.privacy.pin.v1";
    private static final long[] LOCKOUT_BACKOFF_MS = new long[]{30_000L, 60_000L, 120_000L, 300_000L};

    public static final class VerifyResult {
        public final boolean matched;
        public final boolean lockedOut;
        public final int failedAttempts;
        public final long remainingLockoutMs;

        public VerifyResult(boolean matched, boolean lockedOut, int failedAttempts, long remainingLockoutMs) {
            this.matched = matched;
            this.lockedOut = lockedOut;
            this.failedAttempts = failedAttempts;
            this.remainingLockoutMs = remainingLockoutMs;
        }
    }

    private PrivacyPinManager() {}

    @NonNull
    private static SharedPreferences prefs(@NonNull Context context) {
        return context.getApplicationContext().getSharedPreferences(PIN_PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isValidPinFormat(@Nullable String pin) {
        if (pin == null || pin.length() != PIN_LENGTH) return false;
        for (int i = 0; i < pin.length(); i++) {
            if (!Character.isDigit(pin.charAt(i))) return false;
        }
        return true;
    }

    public static boolean hasPinConfigured(@NonNull Context context) {
        SharedPreferences p = prefs(context);
        if (p.contains(K_PIN_HASH_B64) && p.contains(K_PIN_SALT_B64)) {
            return true;
        }
        // Seamless one-time migration check from legacy SecureStorageManager
        String legacy = readLegacyEncryptedPin(context);
        if (isValidPinFormat(legacy)) {
            storePinHashOnly(context, legacy);
            return true;
        }
        return false;
    }

    /**
     * Stores only the salted PBKDF2-HMAC-SHA256 hash locally (wrapped with Android Keystore AES-256-GCM
     * when available). Never stores plaintext PIN in {@code openchat_privacy_pin_prefs}.
     */
    public static boolean storePinHashOnly(@NonNull Context context, @NonNull String pin) {
        if (!isValidPinFormat(pin)) return false;
        try {
            byte[] salt = LocalCryptoManager.generateRandomBytes(LocalCryptoManager.PBKDF2_SALT_BYTES);
            byte[] derived = LocalCryptoManager.derivePinHash(pin, salt, LocalCryptoManager.PBKDF2_ITERATIONS);
            String storedHashB64;
            boolean wrapped = false;
            try {
                byte[] envelope = LocalCryptoManager.encryptBytes(derived, AAD_PIN_DIGEST.getBytes());
                storedHashB64 = Base64.encodeToString(envelope, Base64.NO_WRAP);
                wrapped = true;
            } catch (Exception ignored) {
                // On devices/JVMs without AndroidKeyStore, store salted PBKDF2 digest directly (still non-reversible)
                storedHashB64 = Base64.encodeToString(derived, Base64.NO_WRAP);
            }
            prefs(context).edit()
                    .putString(K_PIN_SALT_B64, Base64.encodeToString(salt, Base64.NO_WRAP))
                    .putString(K_PIN_HASH_B64, storedHashB64)
                    .putBoolean(K_PIN_HASH_WRAPPED, wrapped)
                    .putInt(K_PIN_ITERATIONS, LocalCryptoManager.PBKDF2_ITERATIONS)
                    .putInt(K_PIN_FAILED_ATTEMPTS, 0)
                    .putLong(K_LOCKOUT_UNTIL_MS, 0L)
                    .putInt(K_LOCKOUT_STAGE, 0)
                    .apply();
            return true;
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /**
     * Sets a new App Lock PIN, updates the salted PBKDF2 hash, synchronizes {@link SecureStorageManager},
     * enables App Lock, and notifies {@link PrivacyRepository}.
     */
    public static boolean setNewPinAndEnableLock(@NonNull Context context, @NonNull String newPin) {
        if (!isValidPinFormat(newPin)) return false;
        boolean saved = storePinHashOnly(context, newPin);
        if (!saved) return false;
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                SecureStorageManager s = ServiceLocator.INSTANCE.getSessionManager().getSecureStorage();
                s.setAppPin(newPin);
                s.setAppLockEnabled(true);
                s.setAppUnlocked(true);
            }
        } catch (Exception ignored) {
        }
        PrivacyRepository.getInstance(context).syncFromSecureStorage();
        return true;
    }

    /**
     * Securely changes the App Lock PIN after verifying the existing PIN in constant time.
     */
    public static boolean changePin(@NonNull Context context, @NonNull String currentPin, @NonNull String newPin) {
        if (!isValidPinFormat(newPin)) return false;
        VerifyResult check = verifyPin(context, currentPin);
        if (!check.matched) return false;
        return setNewPinAndEnableLock(context, newPin);
    }

    /**
     * Disables App Lock and biometric unlock cleanly and clears rate-limiting counters.
     */
    public static void disableAppLock(@NonNull Context context, boolean clearStoredPinHash) {
        if (clearStoredPinHash) {
            clearPinHash(context);
        } else {
            resetRateLimit(context);
        }
        LocalCryptoManager.clearBiometricGuardKey();
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                SecureStorageManager s = ServiceLocator.INSTANCE.getSessionManager().getSecureStorage();
                s.setAppLockEnabled(false);
                s.setBiometricEnabled(false);
                if (clearStoredPinHash) {
                    s.setAppPin(null);
                }
                s.resetFailedAttempts();
            }
        } catch (Exception ignored) {
        }
        PrivacyRepository.getInstance(context).syncFromSecureStorage();
    }

    public static void clearPinHash(@NonNull Context context) {
        prefs(context).edit()
                .remove(K_PIN_SALT_B64)
                .remove(K_PIN_HASH_B64)
                .remove(K_PIN_HASH_WRAPPED)
                .remove(K_PIN_ITERATIONS)
                .putInt(K_PIN_FAILED_ATTEMPTS, 0)
                .putLong(K_LOCKOUT_UNTIL_MS, 0L)
                .putInt(K_LOCKOUT_STAGE, 0)
                .apply();
    }

    /**
     * Verifies a candidate PIN using constant-time PBKDF2-HMAC-SHA256 comparison with local rate limiting.
     */
    @NonNull
    public static VerifyResult verifyPin(@NonNull Context context, @Nullable String candidatePin) {
        long now = System.currentTimeMillis();
        long remaining = getRemainingLockoutMs(context, now);
        if (remaining > 0L) {
            return new VerifyResult(false, true, getFailedAttempts(context), remaining);
        }
        // Ensure legacy PIN migrated if present
        if (!hasPinConfigured(context)) {
            return new VerifyResult(false, false, getFailedAttempts(context), 0L);
        }
        if (!isValidPinFormat(candidatePin)) {
            return recordFailedAttempt(context, now);
        }

        SharedPreferences p = prefs(context);
        String saltB64 = p.getString(K_PIN_SALT_B64, null);
        String hashB64 = p.getString(K_PIN_HASH_B64, null);
        boolean wrapped = p.getBoolean(K_PIN_HASH_WRAPPED, false);
        int iterations = p.getInt(K_PIN_ITERATIONS, LocalCryptoManager.PBKDF2_ITERATIONS);

        if (saltB64 == null || hashB64 == null) {
            return recordFailedAttempt(context, now);
        }

        try {
            byte[] salt = Base64.decode(saltB64, Base64.NO_WRAP);
            byte[] storedBytes = Base64.decode(hashB64, Base64.NO_WRAP);
            byte[] expectedHash = wrapped
                    ? LocalCryptoManager.decryptBytes(storedBytes, AAD_PIN_DIGEST.getBytes())
                    : storedBytes;
            byte[] candidateHash = LocalCryptoManager.derivePinHash(candidatePin, salt, iterations);

            if (LocalCryptoManager.constantTimeEquals(expectedHash, candidateHash)) {
                resetRateLimit(context);
                return new VerifyResult(true, false, 0, 0L);
            }
        } catch (Exception e) {
            // If Keystore key was reset/corrupted externally, fall back to legacy SecureStorage check once
            String legacy = readLegacyEncryptedPin(context);
            if (legacy != null && LocalCryptoManager.constantTimeEquals(
                    legacy.getBytes(), candidatePin.getBytes())) {
                storePinHashOnly(context, candidatePin);
                resetRateLimit(context);
                return new VerifyResult(true, false, 0, 0L);
            }
        }
        return recordFailedAttempt(context, now);
    }

    @NonNull
    public static VerifyResult recordFailedAttempt(@NonNull Context context) {
        return recordFailedAttempt(context, System.currentTimeMillis());
    }

    @NonNull
    private static VerifyResult recordFailedAttempt(@NonNull Context context, long nowMs) {
        SharedPreferences p = prefs(context);
        int attempts = p.getInt(K_PIN_FAILED_ATTEMPTS, 0) + 1;
        int stage = p.getInt(K_LOCKOUT_STAGE, 0);
        long lockoutUntil = p.getLong(K_LOCKOUT_UNTIL_MS, 0L);
        boolean lockedOut = false;
        long remainingMs = 0L;

        if (attempts >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
            int backoffIdx = Math.min(stage, LOCKOUT_BACKOFF_MS.length - 1);
            remainingMs = LOCKOUT_BACKOFF_MS[backoffIdx];
            lockoutUntil = nowMs + remainingMs;
            stage = Math.min(stage + 1, LOCKOUT_BACKOFF_MS.length - 1);
            lockedOut = true;
        }

        p.edit()
                .putInt(K_PIN_FAILED_ATTEMPTS, attempts)
                .putLong(K_LOCKOUT_UNTIL_MS, lockoutUntil)
                .putInt(K_LOCKOUT_STAGE, stage)
                .apply();

        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                SecureStorageManager s = ServiceLocator.INSTANCE.getSessionManager().getSecureStorage();
                while (s.getFailedAttempts() < attempts) {
                    s.incrementFailedAttempts();
                }
            }
        } catch (Exception ignored) {
        }
        return new VerifyResult(false, lockedOut, attempts, remainingMs);
    }

    public static void resetRateLimit(@NonNull Context context) {
        prefs(context).edit()
                .putInt(K_PIN_FAILED_ATTEMPTS, 0)
                .putLong(K_LOCKOUT_UNTIL_MS, 0L)
                .putInt(K_LOCKOUT_STAGE, 0)
                .apply();
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                ServiceLocator.INSTANCE.getSessionManager().getSecureStorage().resetFailedAttempts();
            }
        } catch (Exception ignored) {
        }
    }

    public static int getFailedAttempts(@NonNull Context context) {
        return prefs(context).getInt(K_PIN_FAILED_ATTEMPTS, 0);
    }

    public static long getRemainingLockoutMs(@NonNull Context context) {
        return getRemainingLockoutMs(context, System.currentTimeMillis());
    }

    public static long getRemainingLockoutMs(@NonNull Context context, long nowMs) {
        SharedPreferences p = prefs(context);
        long until = p.getLong(K_LOCKOUT_UNTIL_MS, 0L);
        if (until <= 0L) return 0L;
        long diff = until - nowMs;
        if (diff <= 0L) {
            // Lockout window elapsed: allow fresh attempts while preserving backoff stage until success
            p.edit()
                    .putLong(K_LOCKOUT_UNTIL_MS, 0L)
                    .putInt(K_PIN_FAILED_ATTEMPTS, 0)
                    .apply();
            try {
                if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                    ServiceLocator.INSTANCE.getSessionManager().getSecureStorage().resetFailedAttempts();
                }
            } catch (Exception ignored) {
            }
            return 0L;
        }
        return diff;
    }

    public static boolean isLockedOut(@NonNull Context context) {
        return getRemainingLockoutMs(context) > 0L
                || getFailedAttempts(context) >= MAX_ATTEMPTS_BEFORE_LOCKOUT;
    }

    /**
     * Checks if enrolled device biometrics changed and invalidated our Android Keystore guard key.
     * When invalidated, biometric unlock is safely disabled until the user re-authenticates via PIN.
     */
    public static boolean handleBiometricInvalidationIfNeeded(@NonNull Context context) {
        boolean bioEnabled = false;
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                bioEnabled = ServiceLocator.INSTANCE.getSessionManager().getSecureStorage().isBiometricEnabled();
            }
        } catch (Exception ignored) {
        }
        if (!bioEnabled) return false;

        LocalCryptoManager.BiometricKeyState state = LocalCryptoManager.checkBiometricGuardKeyState();
        if (state == LocalCryptoManager.BiometricKeyState.INVALIDATED_BY_ENROLLMENT) {
            try {
                ServiceLocator.INSTANCE.getSessionManager().getSecureStorage().setBiometricEnabled(false);
            } catch (Exception ignored) {
            }
            prefs(context).edit().putBoolean(K_BIOMETRIC_INVALIDATED_NOTICE, true).apply();
            PrivacyRepository.getInstance(context).syncFromSecureStorage();
            return true;
        }
        return false;
    }

    public static boolean consumeBiometricInvalidatedNotice(@NonNull Context context) {
        SharedPreferences p = prefs(context);
        boolean had = p.getBoolean(K_BIOMETRIC_INVALIDATED_NOTICE, false);
        if (had) {
            p.edit().putBoolean(K_BIOMETRIC_INVALIDATED_NOTICE, false).apply();
        }
        return had;
    }

    @Nullable
    private static String readLegacyEncryptedPin(@NonNull Context context) {
        try {
            if (ServiceLocator.INSTANCE.contextOrNull() != null) {
                return ServiceLocator.INSTANCE.getSessionManager().getSecureStorage().getAppPin();
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
