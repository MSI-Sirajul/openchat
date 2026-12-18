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
 * A user is never assumed to be online purely by a database flag;
 * they must possess a fresh heartbeat within the last 75 seconds.
 */
object PresenceHelper {
    // Heartbeat threshold: user must have pinged within 75 seconds to be considered active
    const val ONLINE_TIMEOUT_SECONDS = 75L

    /**
     * Determines whether the user is actively connected and online.
     */
    fun isUserOnline(profile: Profile?): Boolean {
        if (profile == null || profile.isDeleted) return false
        if (profile.onlineStatus != "online") return false
        val lastSeenIso = profile.lastSeen ?: return false

        val lastSeenMs = DateTimeUtils.parseTimestampEpochMsOrZero(lastSeenIso)
        if (lastSeenMs <= 0L) return false
        val durationSeconds = (System.currentTimeMillis() - lastSeenMs) / 1000L

        // Account for small clock drift (e.g. -10 to +75s)
        return durationSeconds in -10L..ONLINE_TIMEOUT_SECONDS
    }

    /**
     * Generates a user-friendly presence label ("Online", "Last seen 5m ago", "Offline", or "Unavailable").
     */
    fun formatPresenceStatus(profile: Profile?): String {
        if (profile == null) return ServiceLocator.getString(R.string.chat_status_offline)
        if (profile.isDeleted) return ServiceLocator.getString(R.string.common_unavailable)

        if (isUserOnline(profile)) {
            return ServiceLocator.getString(R.string.chat_status_online)
        }

        if (!profile.showLastSeen) {
            return ServiceLocator.getString(R.string.chat_status_offline)
        }

        val lastSeenIso = profile.lastSeen ?: return ServiceLocator.getString(R.string.chat_status_offline)
        val lastSeenMs = DateTimeUtils.parseTimestampEpochMsOrZero(lastSeenIso)
        if (lastSeenMs <= 0L) return ServiceLocator.getString(R.string.chat_status_offline)

        val diffSeconds = (System.currentTimeMillis() - lastSeenMs) / 1000L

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
