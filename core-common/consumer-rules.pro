# Consumer ProGuard / R8 rules for :core-common
-keep class com.msi.openchat.core.common.Resource { *; }
-keep class com.msi.openchat.core.common.Resource$* { *; }
-keep class com.msi.openchat.core.common.NetworkStatus { *; }
-keep class com.msi.openchat.core.common.ConnectionType { *; }
-keepclassmembers enum com.msi.openchat.core.common.ConnectionType {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
