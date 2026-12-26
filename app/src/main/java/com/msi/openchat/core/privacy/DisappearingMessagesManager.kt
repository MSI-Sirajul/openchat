package com.msi.openchat.core.privacy

import android.content.Context
import com.example.R
import com.msi.openchat.data.model.Message

/**
 * Manages per-conversation disappearing message timers locally and provides pure
 * helpers for expiration timestamps, labels, and active-message filtering.
 */
object DisappearingMessagesManager {

    private const val PREFS_NAME = "openchat_disappearing_timers"
    private const val KEY_PREFIX = "timer_sec_"

    const val TIMER_OFF = 0L
    const val TIMER_24_HOURS = 86_400L
    const val TIMER_7_DAYS = 604_800L
    const val TIMER_90_DAYS = 7_776_000L

    val SUPPORTED_TIMERS: List<Long> = listOf(
        TIMER_OFF,
        TIMER_24_HOURS,
        TIMER_7_DAYS,
        TIMER_90_DAYS
    )

    fun normalizeTimerSeconds(seconds: Long): Long {
        return if (seconds in SUPPORTED_TIMERS) seconds else TIMER_OFF
    }

    fun getTimerSeconds(context: Context, conversationId: String): Long {
        if (conversationId.isBlank()) return TIMER_OFF
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return normalizeTimerSeconds(prefs.getLong(KEY_PREFIX + conversationId, TIMER_OFF))
    }

    fun setTimerSecondsLocal(context: Context, conversationId: String, seconds: Long) {
        if (conversationId.isBlank()) return
        val normalized = normalizeTimerSeconds(seconds)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            if (normalized <= 0L) {
                remove(KEY_PREFIX + conversationId)
            } else {
                putLong(KEY_PREFIX + conversationId, normalized)
            }
        }.apply()
    }

    fun clearAllForTests(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun computeExpiresAtMs(timerSeconds: Long, baseTimestampMs: Long): Long {
        val normalized = normalizeTimerSeconds(timerSeconds)
        if (normalized <= 0L || baseTimestampMs <= 0L) return 0L
        return baseTimestampMs + (normalized * 1_000L)
    }

    fun isExpired(expiresAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        return expiresAtMs > 0L && expiresAtMs <= nowMs
    }

    fun filterActive(messages: List<Message>, nowMs: Long = System.currentTimeMillis()): List<Message> {
        return messages.filterNot { isExpired(it.expiresAtMs, nowMs) }
    }

    fun formatShortLabel(seconds: Long): String {
        return when (normalizeTimerSeconds(seconds)) {
            TIMER_24_HOURS -> "24h"
            TIMER_7_DAYS -> "7d"
            TIMER_90_DAYS -> "90d"
            else -> ""
        }
    }

    fun formatDurationLabel(context: Context, seconds: Long): String {
        return when (normalizeTimerSeconds(seconds)) {
            TIMER_24_HOURS -> context.getString(R.string.disappearing_timer_24h)
            TIMER_7_DAYS -> context.getString(R.string.disappearing_timer_7d)
            TIMER_90_DAYS -> context.getString(R.string.disappearing_timer_90d)
            else -> context.getString(R.string.disappearing_timer_off)
        }
    }
}
