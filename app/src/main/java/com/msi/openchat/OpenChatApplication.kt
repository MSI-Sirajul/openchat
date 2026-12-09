package com.msi.openchat

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.MainActivity
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * OpenChatApplication
 * Central Application class with optimized memory footprint, bounded Coil image caching,
 * lightweight deferred dependency initialization, and immediate App Lock lifecycle enforcement.
 */
class OpenChatApplication : Application(), ImageLoaderFactory {

    private val startedActivityIds = LinkedHashSet<Int>()

    override fun onCreate() {
        super.onCreate()
        // Apply saved theme mode (System / Light / Dark) app-wide before UI inflation
        com.msi.openchat.core.theme.ThemeManager.applySavedTheme(this)
        try {
            if (com.google.firebase.FirebaseApp.getApps(this).isEmpty()) {
                val options = com.google.firebase.FirebaseOptions.Builder()
                    .setApplicationId("1:610942504921:android:79c60acb8ad7a63f81d3c8")
                    .setApiKey("AIzaSyAs5oHilVqw6a8K2bRk3l7tJZHEPZ-sZr4")
                    .setProjectId("msi-dev-2705a")
                    .setDatabaseUrl("https://msi-dev-2705a-default-rtdb.asia-southeast1.firebasedatabase.app/")
                    .setStorageBucket("msi-dev-2705a.firebasestorage.app")
                    .build()
                com.google.firebase.FirebaseApp.initializeApp(this, options)
            }
        } catch (_: Exception) {
            try {
                com.google.firebase.FirebaseApp.initializeApp(this)
            } catch (_: Exception) {}
        }
        // Initialize lightweight app context reference in ServiceLocator & BackendManager
        ServiceLocator.initialize(this)
        com.msi.openchat.core.backend.BackendManager.initialize(this)
        com.msi.openchat.core.notification.AppNotificationController.initialize(this)
        com.msi.openchat.core.privacy.SecurityAutomationController.initialize(this)
        com.msi.openchat.core.performance.DevicePerformanceTier.getTier(this)
        com.msi.openchat.core.motion.AppMotion.registerGlobalActivityTransitions(this)
        registerAppLockLifecycleCallbacks()

        // Start keep-alive service immediately if authenticated; schedule periodic WorkManager off UI thread
        try {
            if (ServiceLocator.sessionManager.isAuthenticated()) {
                com.msi.openchat.service.call.OpenChatKeepAliveService.start(this)
            }
        } catch (_: Exception) {}

        // Migrate legacy local media files and register periodic sync off the main thread
        CoroutineScope(Dispatchers.IO).launch {
            try {
                com.msi.openchat.service.sync.DataSyncWorker.schedulePeriodicSync(this@OpenChatApplication)
            } catch (_: Exception) {}
            try {
                com.msi.openchat.core.media.PersistableUriManager.migrateLegacyMediaToUris(
                    this@OpenChatApplication,
                    ServiceLocator.messageDao
                )
            } catch (_: Exception) {}
        }
    }

    private fun registerAppLockLifecycleCallbacks() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityStarted(activity: Activity) {
                val wasInBackground: Boolean
                synchronized(startedActivityIds) {
                    wasInBackground = startedActivityIds.isEmpty()
                    startedActivityIds.add(System.identityHashCode(activity))
                }
                if (wasInBackground &&
                    activity !is MainActivity &&
                    activity !is AudioCallActivity &&
                    activity !is VideoCallActivity &&
                    shouldEnforceAppLock()
                ) {
                    activity.startActivity(
                        Intent(activity, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                    )
                }
            }

            override fun onActivityResumed(activity: Activity) {}

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivityStopped(activity: Activity) {
                val nowBackground: Boolean
                synchronized(startedActivityIds) {
                    startedActivityIds.remove(System.identityHashCode(activity))
                    nowBackground = startedActivityIds.isEmpty()
                }
                if (!activity.isChangingConfigurations &&
                    (nowBackground || (activity is MainActivity && activity.isFinishing))
                ) {
                    val cfg = com.msi.openchat.core.privacy.PrivacyRepository.getInstance(this@OpenChatApplication).config
                    if (cfg.autoRelockChats) {
                        com.msi.openchat.core.privacy.ChatPrivacyManager.relockAllConversations()
                    }
                    if (!cfg.autoLockRulesEnabled || (cfg.backgroundProtectionEnabled && cfg.lockOnBackground)) {
                        lockAppImmediatelyIfEnabled()
                    }
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {
                val emptyNow: Boolean
                synchronized(startedActivityIds) {
                    startedActivityIds.remove(System.identityHashCode(activity))
                    emptyNow = startedActivityIds.isEmpty()
                }
                if (!activity.isChangingConfigurations &&
                    (emptyNow || (activity is MainActivity && activity.isFinishing))
                ) {
                    lockAppImmediatelyIfEnabled()
                }
            }
        })
    }

    companion object {
        @JvmStatic
        fun shouldEnforceAppLock(): Boolean {
            return try {
                ServiceLocator.sessionManager.isAuthenticated() &&
                    ServiceLocator.sessionManager.secureStorage.isAppLockRequired() &&
                    !ServiceLocator.sessionManager.secureStorage.isAppUnlocked()
            } catch (_: Exception) {
                false
            }
        }

        @JvmStatic
        fun lockAppImmediatelyIfEnabled() {
            try {
                com.msi.openchat.core.privacy.ChatPrivacyManager.relockAllConversations()
                if (ServiceLocator.sessionManager.isAuthenticated() &&
                    ServiceLocator.sessionManager.secureStorage.isAppLockRequired()
                ) {
                    ServiceLocator.sessionManager.secureStorage.setAppUnlocked(false)
                }
            } catch (_: Exception) {}
        }
    }

    private fun isEmulatorDevice(): Boolean {
        return (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic")) ||
            Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.HARDWARE.contains("vsoc") ||
            Build.HARDWARE.contains("cutf") ||
            Build.DEVICE.contains("vsoc") ||
            Build.DEVICE.contains("emu64") ||
            Build.MODEL.contains("google_sdk") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Cuttlefish") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.MANUFACTURER.contains("Genymotion") ||
            Build.PRODUCT.contains("sdk") ||
            Build.PRODUCT.contains("emulator") ||
            Build.PRODUCT.contains("simulator")
    }

    override fun newImageLoader(): ImageLoader {
        val isLowEnd = com.msi.openchat.core.performance.DevicePerformanceTier.isLowEnd(this)
        val memPercent = com.msi.openchat.core.performance.DevicePerformanceTier.coilMemoryPercent(this)
        val diskBytes = com.msi.openchat.core.performance.DevicePerformanceTier.coilDiskCacheBytes(this)
        val useRgb565 = com.msi.openchat.core.performance.DevicePerformanceTier.useRgb565(this)
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(memPercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("openchat_image_cache"))
                    .maxSizeBytes(diskBytes)
                    .build()
            }
            .respectCacheHeaders(false)
            .allowHardware(!isEmulatorDevice())
            .allowRgb565(useRgb565)
            .crossfade(if (isLowEnd) 0 else 140)
            .build()
    }
}
