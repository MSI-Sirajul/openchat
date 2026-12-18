package com.msi.openchat.core.privacy;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;

/**
 * First-party Android Keystore cryptographic engine for OpenChat's local Privacy &amp; Security subsystem.
 *
 * <ul>
 *     <li>Authenticated encryption: {@code AES/GCM/NoPadding} (256-bit key, 96-bit IV, 128-bit auth tag).</li>
 *     <li>Keys are generated and held strictly inside {@code AndroidKeyStore}; never hardcoded or placed in SharedPreferences.</li>
 *     <li>PIN key derivation: {@code PBKDF2WithHmacSHA256} (120,000 iterations, random 128-bit salt) with constant-time compare.</li>
 *     <li>Biometric guard key: {@code setUserAuthenticationRequired(true)} + {@code setInvalidatedByBiometricEnrollment(true)}
 *         to detect fingerprint/biometric enrollment changes via {@link KeyPermanentlyInvalidatedException}.</li>
 * </ul>
 */
public final class LocalCryptoManager {

    private static final String TAG = "OpenChat_LocalCrypto";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String MASTER_KEY_ALIAS = "openchat_privacy_master_v1";
    private static final String BIOMETRIC_KEY_ALIAS = "openchat_biometric_guard_v1";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int AES_KEY_BITS = 256;
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final byte[] ENVELOPE_MAGIC = new byte[]{'O', 'C', 'V', '1'};
    private static final byte ENVELOPE_VERSION = 1;
    private static final int HEADER_LEN = ENVELOPE_MAGIC.length + 1 + GCM_IV_LENGTH;

    private static final String PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256";
    public static final int PBKDF2_ITERATIONS = 120_000;
    public static final int PBKDF2_SALT_BYTES = 16;
    public static final int PBKDF2_HASH_BITS = 256;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Nullable
    private static volatile SecretKey testMasterKeyOverride = null;

    public static final class KeystoreCapabilities {
        public final boolean keystoreAvailable;
        public final boolean masterKeyPresent;
        public final boolean hardwareBacked;
        public final boolean strongBoxSupported;
        public final boolean biometricGuardKeyValid;

        public KeystoreCapabilities(
                boolean keystoreAvailable,
                boolean masterKeyPresent,
                boolean hardwareBacked,
                boolean strongBoxSupported,
                boolean biometricGuardKeyValid
        ) {
            this.keystoreAvailable = keystoreAvailable;
            this.masterKeyPresent = masterKeyPresent;
            this.hardwareBacked = hardwareBacked;
            this.strongBoxSupported = strongBoxSupported;
            this.biometricGuardKeyValid = biometricGuardKeyValid;
        }
    }

    public enum BiometricKeyState {
        VALID,
        NOT_CREATED,
        INVALIDATED_BY_ENROLLMENT,
        UNAVAILABLE
    }

    private LocalCryptoManager() {}

    /**
     * Unit-test-only hook for JVM environments (such as Robolectric) where the AndroidKeyStore
     * security provider is not installed. Production builds always leave this {@code null}.
     */
    @VisibleForTesting
    public static void setTestMasterKeyOverride(@Nullable SecretKey key) {
        testMasterKeyOverride = key;
    }

    @VisibleForTesting
    @NonNull
    public static SecretKey generateEphemeralTestAesKey() throws GeneralSecurityException {
        KeyGenerator kg = KeyGenerator.getInstance("AES");
        kg.init(AES_KEY_BITS, SECURE_RANDOM);
        return kg.generateKey();
    }

    @NonNull
    public static byte[] generateRandomBytes(int length) {
        byte[] out = new byte[length];
        SECURE_RANDOM.nextBytes(out);
        return out;
    }

    /**
     * Derives a 256-bit PBKDF2-HMAC-SHA256 digest for local PIN verification.
     * Clears the temporary {@code char[]} after derivation.
     */
    @NonNull
    public static byte[] derivePinHash(@NonNull String pin, @NonNull byte[] salt, int iterations)
            throws GeneralSecurityException {
        char[] chars = pin.toCharArray();
        try {
            KeySpec spec = new PBEKeySpec(chars, salt, iterations, PBKDF2_HASH_BITS);
            SecretKeyFactory factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM);
            return factory.generateSecret(spec).getEncoded();
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    /**
     * Constant-time byte array equality check to avoid timing side channels during PIN verification.
     */
    public static boolean constantTimeEquals(@Nullable byte[] a, @Nullable byte[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return false;
        }
        return MessageDigest.isEqual(a, b);
    }

    /**
     * Checks whether the Android Keystore master AES-256-GCM key can be accessed or provisioned.
     */
    public static boolean isMasterKeyAvailable() {
        try {
            return getOrCreateMasterKey() != null;
        } catch (Exception e) {
            return false;
        }
    }

    @Nullable
    private static SecretKey getOrCreateMasterKey() throws GeneralSecurityException, IOException {
        SecretKey override = testMasterKeyOverride;
        if (override != null) {
            return override;
        }
        KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
        ks.load(null);
        if (ks.containsAlias(MASTER_KEY_ALIAS)) {
            KeyStore.Entry entry = ks.getEntry(MASTER_KEY_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }
        KeyGenerator keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(AES_KEY_BITS)
                .setRandomizedEncryptionRequired(true);
        keyGen.init(spec.build());
        return keyGen.generateKey();
    }

    /**
     * Encrypts plaintext bytes using authenticated AES-256-GCM with an optional associated data tag.
     * Envelope format: {@code [magic:4="OCV1"][ver:1=1][iv:12][ciphertext+16B GCM tag]}.
     */
    @NonNull
    public static byte[] encryptBytes(@NonNull byte[] plainBytes, @Nullable byte[] associatedData)
            throws GeneralSecurityException, IOException {
        SecretKey key = getOrCreateMasterKey();
        if (key == null) {
            throw new GeneralSecurityException("Android Keystore master key unavailable");
        }
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        if (testMasterKeyOverride != null) {
            byte[] iv = generateRandomBytes(GCM_IV_LENGTH);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        } else {
            cipher.init(Cipher.ENCRYPT_MODE, key);
        }
        if (associatedData != null && associatedData.length > 0) {
            cipher.updateAAD(associatedData);
        }
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != GCM_IV_LENGTH) {
            throw new GeneralSecurityException("Unexpected GCM IV length");
        }
        byte[] cipherText = cipher.doFinal(plainBytes);

        ByteArrayOutputStream baos = new ByteArrayOutputStream(HEADER_LEN + cipherText.length);
        baos.write(ENVELOPE_MAGIC);
        baos.write(ENVELOPE_VERSION);
        baos.write(iv);
        baos.write(cipherText);
        return baos.toByteArray();
    }

    /**
     * Decrypts and authenticates an envelope produced by {@link #encryptBytes(byte[], byte[])}.
     * Throws {@link javax.crypto.AEADBadTagException} if ciphertext, IV, header, or AAD was tampered with.
     */
    @NonNull
    public static byte[] decryptBytes(@NonNull byte[] envelope, @Nullable byte[] associatedData)
            throws GeneralSecurityException, IOException {
        if (envelope.length <= HEADER_LEN + (GCM_TAG_BITS / 8) - 1) {
            throw new GeneralSecurityException("Invalid encrypted envelope size");
        }
        for (int i = 0; i < ENVELOPE_MAGIC.length; i++) {
            if (envelope[i] != ENVELOPE_MAGIC[i]) {
                throw new GeneralSecurityException("Invalid encrypted envelope header");
            }
        }
        if (envelope[ENVELOPE_MAGIC.length] != ENVELOPE_VERSION) {
            throw new GeneralSecurityException("Unsupported encrypted envelope version");
        }

        SecretKey key = getOrCreateMasterKey();
        if (key == null) {
            throw new GeneralSecurityException("Android Keystore master key unavailable");
        }

        byte[] iv = Arrays.copyOfRange(envelope, ENVELOPE_MAGIC.length + 1, HEADER_LEN);
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        if (associatedData != null && associatedData.length > 0) {
            cipher.updateAAD(associatedData);
        }
        return cipher.doFinal(envelope, HEADER_LEN, envelope.length - HEADER_LEN);
    }

    @NonNull
    public static byte[] encryptUtf8(@NonNull String text, @Nullable String aadContext)
            throws GeneralSecurityException, IOException {
        byte[] aad = aadContext != null ? aadContext.getBytes(StandardCharsets.UTF_8) : null;
        return encryptBytes(text.getBytes(StandardCharsets.UTF_8), aad);
    }

    @NonNull
    public static String decryptUtf8(@NonNull byte[] envelope, @Nullable String aadContext)
            throws GeneralSecurityException, IOException {
        byte[] aad = aadContext != null ? aadContext.getBytes(StandardCharsets.UTF_8) : null;
        byte[] plain = decryptBytes(envelope, aad);
        return new String(plain, StandardCharsets.UTF_8);
    }

    /**
     * Provisions a biometric-bound AES-256-GCM key in Android Keystore configured to invalidate
     * automatically if the user adds or removes biometric credentials on the device.
     */
    public static boolean provisionBiometricGuardKey() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(BIOMETRIC_KEY_ALIAS)) {
                ks.deleteEntry(BIOMETRIC_KEY_ALIAS);
            }
            KeyGenerator keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
            KeyGenParameterSpec.Builder builder = new KeyGenParameterSpec.Builder(
                    BIOMETRIC_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
            )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(AES_KEY_BITS)
                    .setUserAuthenticationRequired(true)
                    .setInvalidatedByBiometricEnrollment(true);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
            }
            keyGen.init(builder.build());
            keyGen.generateKey();
            return true;
        } catch (Exception e) {
            // Some devices only support BIOMETRIC_WEAK or have no strong keystore auth binding.
            Log.d(TAG, "Biometric guard key provisioning skipped on this device");
            return false;
        }
    }

    /**
     * Checks whether the biometric guard key is still valid or was permanently invalidated
     * by a change in enrolled device biometrics.
     */
    @NonNull
    public static BiometricKeyState checkBiometricGuardKeyState() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (!ks.containsAlias(BIOMETRIC_KEY_ALIAS)) {
                return BiometricKeyState.NOT_CREATED;
            }
            SecretKey key = (SecretKey) ks.getKey(BIOMETRIC_KEY_ALIAS, null);
            if (key == null) {
                return BiometricKeyState.NOT_CREATED;
            }
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            return BiometricKeyState.VALID;
        } catch (KeyPermanentlyInvalidatedException e) {
            clearBiometricGuardKey();
            return BiometricKeyState.INVALIDATED_BY_ENROLLMENT;
        } catch (Exception e) {
            return BiometricKeyState.UNAVAILABLE;
        }
    }

    /**
     * Creates a ready {@link Cipher} bound to the biometric guard key for {@code BiometricPrompt.CryptoObject},
     * returning {@code null} if unavailable or permanently invalidated.
     */
    @Nullable
    public static Cipher createBiometricGuardCipher() throws KeyPermanentlyInvalidatedException {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (!ks.containsAlias(BIOMETRIC_KEY_ALIAS)) {
                return null;
            }
            SecretKey key = (SecretKey) ks.getKey(BIOMETRIC_KEY_ALIAS, null);
            if (key == null) return null;
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            return cipher;
        } catch (KeyPermanentlyInvalidatedException e) {
            clearBiometricGuardKey();
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    public static void clearBiometricGuardKey() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(BIOMETRIC_KEY_ALIAS)) {
                ks.deleteEntry(BIOMETRIC_KEY_ALIAS);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Probes local Android Keystore &amp; hardware-backing capabilities without exposing key material.
     */
    @NonNull
    public static KeystoreCapabilities inspectCapabilities(@NonNull Context context) {
        boolean strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE);
        boolean ksAvailable = false;
        boolean masterPresent = false;
        boolean hwBacked = false;
        try {
            SecretKey key = getOrCreateMasterKey();
            if (key != null) {
                ksAvailable = true;
                masterPresent = true;
                if (testMasterKeyOverride == null) {
                    SecretKeyFactory factory = SecretKeyFactory.getInstance(key.getAlgorithm(), KEYSTORE_PROVIDER);
                    KeyInfo info = (KeyInfo) factory.getKeySpec(key, KeyInfo.class);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        int level = info.getSecurityLevel();
                        hwBacked = level == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT
                                || level == KeyProperties.SECURITY_LEVEL_STRONGBOX;
                    } else {
                        @SuppressWarnings("deprecation")
                        boolean insideSecureHw = info.isInsideSecureHardware();
                        hwBacked = insideSecureHw;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        BiometricKeyState bioState = checkBiometricGuardKeyState();
        return new KeystoreCapabilities(
                ksAvailable,
                masterPresent,
                hwBacked,
                strongBox,
                bioState == BiometricKeyState.VALID
        );
    }
}
