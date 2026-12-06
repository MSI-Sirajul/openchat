# Add project specific ProGuard rules here.
# OpenChat R8 & ProGuard Optimization Configuration

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# Moshi reflection & JSON models
-keep class com.squareup.moshi.** { *; }
-dontwarn com.squareup.moshi.**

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
-keepclassmembers class * {
    native <methods>;
}

# Firebase Realtime Database & Storage
-keep class com.msi.openchat.data.remote.firebase.** { *; }
-keep class com.msi.openchat.data.remote.storage.** { *; }
-keepclassmembers class com.msi.openchat.data.model.** {
    <init>(...);
    <fields>;
}

# Moshi & JSON models
-keepclassmembers class kotlin.Metadata { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
    @com.squareup.moshi.Json <methods>;
}
-keep class com.msi.openchat.data.model.** { *; }
-keepclassmembers class com.msi.openchat.data.model.** { *; }
-keep class com.msi.openchat.data.local.** { *; }
-keepclassmembers class com.msi.openchat.data.local.** { *; }
-keep class com.msi.openchat.core.theme.** { *; }
-keepclassmembers class com.msi.openchat.core.theme.** { *; }
-keep class com.msi.openchat.core.ui.** { *; }
-keepclassmembers class com.msi.openchat.core.ui.** { *; }

# OkHttp & Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# AndroidX Biometric
-keep class androidx.biometric.** { *; }

# ViewBinding preservation for native list adapters
-keepclassmembers class * implements androidx.viewbinding.ViewBinding {
    public static *** inflate(...);
    public static *** bind(...);
}

# ViewModel preservation
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# Firebase Messaging
-dontwarn com.google.firebase.**
-keep class com.google.firebase.messaging.** { *; }