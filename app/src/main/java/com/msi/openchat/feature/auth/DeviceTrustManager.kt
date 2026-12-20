package com.msi.openchat.feature.auth

import android.content.Context
import java.security.MessageDigest
import java.util.UUID

/**
 * Generates and persists a Play-Policy-compliant, app-scoped trusted device ID.
 * Uses a random UUID stored in private app SharedPreferences and hashed with SHA-256
 * so it never collects hardware identifiers (IMEI, MAC, serial, etc.) and always
 * remains a safe Firebase Realtime Database key.
 */
object DeviceTrustManager {

    private const val PREFS_NAME = "openchat_device_trust"
    private const val KEY_APP_DEVICE_ID = "app_scoped_device_id"
    private const val DEVICE_ID_LENGTH = 32

    @Volatile
    private var cachedDeviceId: String? = null

    fun getDeviceId(context: Context): String {
        cachedDeviceId?.takeIf { it.isNotBlank() }?.let { return it }
        synchronized(this) {
            cachedDeviceId?.takeIf { it.isNotBlank() }?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_APP_DEVICE_ID, null)?.trim()
            if (!existing.isNullOrBlank() && isValidKey(existing)) {
                cachedDeviceId = existing
                return existing
            }
            val generated = hashToSafeKey(UUID.randomUUID().toString())
            prefs.edit().putString(KEY_APP_DEVICE_ID, generated).apply()
            cachedDeviceId = generated
            return generated
        }
    }

    internal fun hashToSafeKey(rawSeed: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(rawSeed.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (b in digest) {
                val i = b.toInt() and 0xFF
                append(HEX_CHARS[i ushr 4])
                append(HEX_CHARS[i and 0x0F])
            }
        }
        return "dev_${hex.take(DEVICE_ID_LENGTH)}"
    }

    internal fun isValidKey(key: String): Boolean {
        return key.isNotBlank() &&
            key.length <= 64 &&
            key.all { it.isLetterOrDigit() || it == '_' || it == '-' }
    }

    internal fun clearCacheForTesting() {
        cachedDeviceId = null
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
