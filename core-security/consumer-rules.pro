# Consumer ProGuard / R8 rules for :core-security
-keep class com.msi.openchat.core.privacy.LocalCryptoManager { *; }
-keep class com.msi.openchat.core.privacy.LocalCryptoManager$* { *; }
-keepclassmembers enum com.msi.openchat.core.privacy.LocalCryptoManager$BiometricKeyState {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-keep class com.msi.openchat.core.security.SecureStorageManager { *; }
-keep class com.msi.openchat.core.security.SecureStorageManager$PendingSignupDraft { *; }
-keep interface com.msi.openchat.core.security.SecureStorageManager$PinHashSyncDelegate { *; }

-keep class com.msi.openchat.core.security.BiometricAuthHelper { *; }
-keep class com.msi.openchat.core.security.BiometricAuthHelper$BiometricStatus { *; }
-keepclassmembers enum com.msi.openchat.core.security.BiometricAuthHelper$BiometricStatus {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep class androidx.biometric.** { *; }
