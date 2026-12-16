package com.msi.openchat.core.performance

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import java.io.File

/**
 * Lightweight, once-per-process hardware tier detector tailored so OpenChat stays responsive
 * on budget <2.0 GHz MediaTek / Snapdragon devices (LOW tier) while taking full advantage of
 * standard and flagship hardware (STANDARD / HIGH).
 *
 * Results are computed lazily once and cached in memory with zero subsequent disk or IPC overhead.
 */
object DevicePerformanceTier {

    enum class Tier {
        LOW,
        STANDARD,
        HIGH
    }

    private const val TWO_GHZ_KHZ = 2_000_000L
    private const val THREE_GB_BYTES = 3L * 1024L * 1024L * 1024L
    private const val SIX_GB_BYTES = 6L * 1024L * 1024L * 1024L

    @Volatile
    private var cachedTier: Tier? = null

    @JvmStatic
    fun getTier(context: Context?): Tier {
        cachedTier?.let { return it }
        val detected = detect(context)
        cachedTier = detected
        return detected
    }

    @JvmStatic
    fun isLowEnd(context: Context?): Boolean = getTier(context) == Tier.LOW

    @JvmStatic
    fun isRobolectric(): Boolean = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

    @JvmStatic
    fun isEmulator(): Boolean {
        if (isRobolectric()) return false
        return (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic"))
            || Build.FINGERPRINT.startsWith("generic")
            || Build.FINGERPRINT.startsWith("unknown")
            || Build.HARDWARE.contains("goldfish")
            || Build.HARDWARE.contains("ranchu")
            || Build.HARDWARE.contains("vsoc")
            || Build.HARDWARE.contains("cutf")
            || Build.DEVICE.contains("vsoc")
            || Build.DEVICE.contains("emu64")
            || Build.MODEL.contains("google_sdk")
            || Build.MODEL.contains("Emulator")
            || Build.MODEL.contains("Cuttlefish")
            || Build.MODEL.contains("Android SDK built for")
            || Build.MANUFACTURER.contains("Genymotion")
            || Build.PRODUCT.contains("sdk")
            || Build.PRODUCT.contains("vbox86p")
            || Build.PRODUCT.contains("cf_")
            || Build.PRODUCT.contains("emu64")
            || Build.PRODUCT.contains("emulator")
            || Build.PRODUCT.contains("simulator")
    }

    @JvmStatic
    fun recommendedViewCacheSize(context: Context?): Int {
        return when (getTier(context)) {
            Tier.LOW -> 4
            Tier.STANDARD -> 8
            Tier.HIGH -> 12
        }
    }

    @JvmStatic
    fun coilMemoryPercent(context: Context?): Double {
        return when (getTier(context)) {
            Tier.LOW -> 0.10
            Tier.STANDARD -> 0.14
            Tier.HIGH -> 0.18
        }
    }

    @JvmStatic
    fun coilDiskCacheBytes(context: Context?): Long {
        return when (getTier(context)) {
            Tier.LOW -> 32L * 1024L * 1024L
            Tier.STANDARD -> 50L * 1024L * 1024L
            Tier.HIGH -> 75L * 1024L * 1024L
        }
    }

    @JvmStatic
    fun useRgb565(context: Context?): Boolean {
        return isLowEnd(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.O
    }

    /**
     * Applies zero-jank RecyclerView defaults: disables double-ViewHolder change animations
     * (stopping blink/re-layout spikes on read-receipt and presence updates) and sizes the
     * offscreen view cache for the current device tier.
     */
    @JvmStatic
    @JvmOverloads
    fun optimizeRecyclerView(recyclerView: RecyclerView?, hasFixedSize: Boolean = true) {
        if (recyclerView == null) return
        if (hasFixedSize) {
            recyclerView.setHasFixedSize(true)
        }
        recyclerView.setItemViewCacheSize(recommendedViewCacheSize(recyclerView.context))
        (recyclerView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
    }

    /** Test-only hook to reset cached tier between JVM test cases. */
    @JvmStatic
    internal fun resetForTesting(overrideTier: Tier? = null) {
        cachedTier = overrideTier
    }

    private fun detect(context: Context?): Tier {
        val cores = Runtime.getRuntime().availableProcessors()
        val maxCpuFreqKhz = readMaxCpuFreqKhz()
        var isLowRamFlag = false
        var totalMemBytes = 0L

        if (context != null) {
            try {
                val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                if (am != null) {
                    isLowRamFlag = am.isLowRamDevice
                    val memInfo = ActivityManager.MemoryInfo()
                    am.getMemoryInfo(memInfo)
                    totalMemBytes = memInfo.totalMem
                }
            } catch (_: Throwable) {
                // Ignore under Robolectric or restricted environments
            }
        }

        if (isLowRamFlag) return Tier.LOW
        if (totalMemBytes in 1L..THREE_GB_BYTES) return Tier.LOW
        if (cores <= 4) return Tier.LOW
        if (maxCpuFreqKhz in 1L until TWO_GHZ_KHZ) return Tier.LOW

        if (totalMemBytes >= SIX_GB_BYTES && cores >= 8 && (maxCpuFreqKhz == 0L || maxCpuFreqKhz >= 2_400_000L)) {
            return Tier.HIGH
        }
        return Tier.STANDARD
    }

    private fun readMaxCpuFreqKhz(): Long {
        var highest = 0L
        // Check cpu0 and big cluster roots without looping aggressively
        val candidates = intArrayOf(0, 4, 6, 7)
        for (idx in candidates) {
            try {
                val file = File("/sys/devices/system/cpu/cpu$idx/cpufreq/cpuinfo_max_freq")
                if (!file.canRead()) continue
                val value = file.readText().trim().toLongOrNull() ?: 0L
                if (value > highest) highest = value
            } catch (_: Throwable) {
                // Restricted SELinux / JVM environment — safely ignored
            }
        }
        return highest
    }
}
