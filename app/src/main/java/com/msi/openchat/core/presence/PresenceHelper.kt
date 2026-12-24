package com.msi.openchat.core.presence

import com.example.R
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.Profile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * PresenceHelper evaluates accurate real-time user presence (API 25+ compatible).
 * A user stays shown as online while their server connection is active and their
 * last server-confirmed activity is within the 15-minute presence window.
 * If the server disconnects (Firebase `onDisconnect()` flips `online_status` to `"offline"`)
 * or 15 minutes elapse without activity, they are shown as offline.
 */
object PresenceHelper {
    // Presence freshness window: 15 minutes (900 seconds), matching the 10–15 min idle rule
    const val ONLINE_TIMEOUT_SECONDS = 15L * 60L

    /**
     * Determines whether the user is actively connected and online.
     */
    @JvmOverloads
    fun isUserOnline(
        profile: Profile?,
        nowMs: Long = com.msi.openchat.core.backend.BackendManager.estimatedServerTimeMs()
    ): Boolean {
        if (profile == null || profile.isDeleted) return false
        if (profile.onlineStatus != "online") return false
        val lastSeenIso = profile.lastSeen ?: return false

        val lastSeenMs = DateTimeUtils.parseTimestampEpochMsOrZero(lastSeenIso)
        if (lastSeenMs <= 0L) return false
        val durationSeconds = (nowMs - lastSeenMs) / 1000L

        // Account for minor clock drift (e.g. -60s to +15m)
        return durationSeconds in -60L..ONLINE_TIMEOUT_SECONDS
    }

    /**
     * Generates a user-friendly presence label ("Online", "Last seen 5m ago", "Offline", or "Unavailable").
     */
    @JvmOverloads
    fun formatPresenceStatus(
        profile: Profile?,
        nowMs: Long = com.msi.openchat.core.backend.BackendManager.estimatedServerTimeMs()
    ): String {
        if (profile == null) return ServiceLocator.getString(R.string.chat_status_offline)
        if (profile.isDeleted) return ServiceLocator.getString(R.string.common_unavailable)

        if (isUserOnline(profile, nowMs)) {
            return ServiceLocator.getString(R.string.chat_status_online)
        }

        if (!profile.showLastSeen) {
            return ServiceLocator.getString(R.string.chat_status_offline)
        }

        val lastSeenIso = profile.lastSeen ?: return ServiceLocator.getString(R.string.chat_status_offline)
        val lastSeenMs = DateTimeUtils.parseTimestampEpochMsOrZero(lastSeenIso)
        if (lastSeenMs <= 0L) return ServiceLocator.getString(R.string.chat_status_offline)

        val diffSeconds = ((nowMs - lastSeenMs) / 1000L).coerceAtLeast(0L)

        return when {
            diffSeconds < 60L -> ServiceLocator.getString(R.string.chat_last_seen_just_now)
            diffSeconds < 3600L -> {
                val mins = (diffSeconds / 60L).coerceAtLeast(1L)
                ServiceLocator.getString(R.string.chat_last_seen_mins_ago, mins)
            }
            diffSeconds < 86400L -> {
                val hours = (diffSeconds / 3600L).coerceAtLeast(1L)
                ServiceLocator.getString(R.string.chat_last_seen_hours_ago, hours)
            }
            diffSeconds < 172800L -> ServiceLocator.getString(R.string.chat_last_seen_yesterday)
            else -> {
                val formatted = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(lastSeenMs))
                ServiceLocator.getString(R.string.chat_last_seen_date, formatted)
            }
        }
    }
}
