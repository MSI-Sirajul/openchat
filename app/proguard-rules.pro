# Add project specific ProGuard rules here.
# OpenChat R8 & ProGuard Optimization Configuration

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,Exceptions

# Moshi reflection & Kotlin Metadata
-keep class com.squareup.moshi.** { *; }
-dontwarn com.squareup.moshi.**
-keepclassmembers class kotlin.Metadata { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
    @com.squareup.moshi.Json <methods>;
}

# Keep all Enums and their fields/methods (required for reflection lookup of enum constants like "SYSTEM")
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    <fields>;
}
-keep class * extends java.Enum { *; }

# WebRTC native library & JNI preservation
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
-keep class com.msi.openchat.core.ai.security.NativeCredentialManager { *; }
-keepclassmembers class * {
    native <methods>;
}

# Firebase Auth, Firestore, Realtime Database, Storage & Messaging
-dontwarn com.google.firebase.**
-keep class com.google.firebase.messaging.** { *; }
-keep class com.msi.openchat.data.remote.firebase.** { *; }
-keep class com.msi.openchat.data.remote.storage.** { *; }
-keep class com.msi.openchat.data.model.** { *; }
-keepclassmembers class com.msi.openchat.data.model.** {
    <init>(...);
    <fields>;
}
-keep class com.msi.openchat.data.local.** { *; }
-keepclassmembers class com.msi.openchat.data.local.** { *; }

# Theme & UI models serialized via Gson / Moshi
-keep class com.msi.openchat.core.theme.** { *; }
-keepclassmembers class com.msi.openchat.core.theme.** { *; }
-keep class com.msi.openchat.core.ui.** { *; }
-keepclassmembers class com.msi.openchat.core.ui.** { *; }

# WorkManager & AndroidX Lifecycle
-keep class * extends androidx.work.CoroutineWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.Worker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# OkHttp, Retrofit, Coroutines & Kotlinx Serialization
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-keepattributes *Annotation*
-keepclassmembers class kotlinx.coroutines.android.** { *; }
-keepclassmembers class kotlinx.coroutines.internal.** { *; }

# Coil, Lottie, Markwon & PhotoView
-dontwarn coil.**
-keep class com.airbnb.lottie.** { *; }
-keep class io.noties.markwon.** { *; }

# AndroidX Biometric
-keep class androidx.biometric.** { *; }

# ViewBinding preservation for native list adapters
-keepclassmembers class * implements androidx.viewbinding.ViewBinding {
    public static *** inflate(...);
    public static *** bind(...);
}

# Preserve Manifest-registered components & custom BackupAgent if referenced
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider