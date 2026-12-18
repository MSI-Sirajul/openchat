package com.msi.openchat.core.common

import android.content.Context
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * API-25+ safe, thread-safe ISO-8601 date/time utilities without java.time.* dependencies.
 */
object DateTimeUtils {

    private val UTC_TZ: TimeZone = TimeZone.getTimeZone("UTC")

    private val ISO_REGEX = Regex(
        """^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:?\d{2}|[+-]\d{2})?$""",
        RegexOption.IGNORE_CASE
    )

    private val isoUtcFormat: ThreadLocal<SimpleDateFormat> = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = UTC_TZ
            }
    }

    /**
     * Formats the current moment in ISO-8601 UTC format.
     */
    fun formatIsoCurrent(): String = formatIsoFromEpochMs(System.currentTimeMillis())

    /**
     * Formats an explicit epoch millisecond timestamp in canonical ISO-8601 UTC format.
     */
    fun formatIsoFromEpochMs(epochMs: Long): String {
        val formatter = isoUtcFormat.get() ?: SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = UTC_TZ
        }
        return formatter.format(Date(epochMs))
    }

    /**
     * Parses ISO-8601 / RFC-3339 / numeric epoch strings into java.util.Date,
     * returning null instead of current time when blank or unparseable so sorting
     * never treats missing timestamps as "just now".
     */
    fun parseTimestampOrNull(isoString: String?): Date? {
        if (isoString.isNullOrBlank()) return null
        val cleaned = isoString.trim()

        val numericValue = cleaned.toLongOrNull() ?: cleaned.toDoubleOrNull()?.toLong()
        if (numericValue != null) {
            if (numericValue <= 0L) return null
            val millis = if (numericValue < 100_000_000_000L) {
                numericValue * 1000L
            } else {
                numericValue
            }
            return Date(millis)
        }

        val match = ISO_REGEX.matchEntire(cleaned) ?: return null
        return try {
            val year = match.groupValues[1].toInt()
            val month = match.groupValues[2].toInt()
            val day = match.groupValues[3].toInt()
            val hour = match.groupValues[4].toInt()
            val minute = match.groupValues[5].toInt()
            val second = match.groupValues[6].toInt()
            val fracRaw = match.groupValues[7]
            val millis = if (fracRaw.isEmpty()) {
                0
            } else {
                fracRaw.padEnd(3, '0').substring(0, 3).toInt()
            }
            val tzToken = match.groupValues[8]
            val offsetMs = parseOffsetMillis(tzToken) ?: return null

            val cal = Calendar.getInstance(UTC_TZ, Locale.US).apply {
                clear()
                isLenient = false
                set(year, month - 1, day, hour, minute, second)
                set(Calendar.MILLISECOND, millis)
            }
            val utcMs = cal.timeInMillis - offsetMs
            Date(utcMs)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseOffsetMillis(tzToken: String): Long? {
        if (tzToken.isEmpty() || tzToken.equals("Z", ignoreCase = true)) return 0L
        val sign = when (tzToken[0]) {
            '+' -> 1L
            '-' -> -1L
            else -> return null
        }
        val digits = tzToken.substring(1).replace(":", "")
        val hours: Int
        val minutes: Int
        when (digits.length) {
            2 -> {
                hours = digits.toIntOrNull() ?: return null
                minutes = 0
            }
            4 -> {
                hours = digits.substring(0, 2).toIntOrNull() ?: return null
                minutes = digits.substring(2, 4).toIntOrNull() ?: return null
            }
            else -> return null
        }
        if (hours > 23 || minutes > 59) return null
        return sign * ((hours * 60L + minutes) * 60_000L)
    }

    /**
     * Parses ISO-8601 / RFC-3339 / PostgreSQL timestamp strings into Date safely.
     */
    fun parseTimestamp(isoString: String?): Date {
        return parseTimestampOrNull(isoString) ?: Date(System.currentTimeMillis())
    }

    /**
     * Returns epoch milliseconds or 0L if timestamp is missing/unparseable.
     */
    fun parseTimestampEpochMsOrZero(isoString: String?): Long {
        return parseTimestampOrNull(isoString)?.time ?: 0L
    }

    /**
     * Normalizes any supported timestamp string/epoch representation to canonical UTC ISO-8601.
     */
    fun normalizeIsoTimestampOrNull(raw: String?): String? {
        val date = parseTimestampOrNull(raw) ?: return null
        return formatIsoFromEpochMs(date.time)
    }

    /**
     * Deterministic sort key (epoch millis) for conversations using the newest of
     * lastMessageAt and createdAt. Missing timestamps resolve to 0L (bottom).
     */
    fun conversationSortKeyMs(lastMessageAt: String?, createdAt: String?): Long {
        return maxOf(
            parseTimestampEpochMsOrZero(lastMessageAt),
            parseTimestampEpochMsOrZero(createdAt)
        )
    }

    /**
     * Formats message timestamp respecting the device's system setting (24-hour vs 12-hour AM/PM).
     */
    fun formatMessageTime(context: Context, isoString: String?): String {
        val date = parseTimestampOrNull(isoString) ?: return ""
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
        val formatter = SimpleDateFormat(pattern, Locale.getDefault())
        return formatter.format(date)
    }

    /**
     * Formats date separator for chat messages.
     */
    fun formatDateSeparator(isoString: String?): String {
        val date = parseTimestampOrNull(isoString)
            ?: return CoreAppContext.getStringOrFallback("Today", R.string.common_today)
        val msgCal = Calendar.getInstance().apply { time = date }
        val todayCal = Calendar.getInstance()
        val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }

        return when {
            isSameCalendarDay(msgCal, todayCal) ->
                CoreAppContext.getStringOrFallback("Today", R.string.common_today)
            isSameCalendarDay(msgCal, yesterdayCal) ->
                CoreAppContext.getStringOrFallback("Yesterday", R.string.common_yesterday)
            msgCal.get(Calendar.YEAR) == todayCal.get(Calendar.YEAR) ->
                SimpleDateFormat("MMMM d", Locale.getDefault()).format(date)
            else ->
                SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()).format(date)
        }
    }

    /**
     * Checks if two consecutive ISO timestamps belong to different calendar days in the local timezone.
     */
    fun isDifferentDay(isoString1: String?, isoString2: String?): Boolean {
        val date1 = parseTimestampOrNull(isoString1) ?: return true
        val date2 = parseTimestampOrNull(isoString2) ?: return true
        val cal1 = Calendar.getInstance().apply { time = date1 }
        val cal2 = Calendar.getInstance().apply { time = date2 }
        return !isSameCalendarDay(cal1, cal2)
    }

    /**
     * Formats conversation item timestamp for the conversation list on HomeScreen.
     */
    fun formatConversationTime(context: Context, isoString: String?): String {
        val date = parseTimestampOrNull(isoString) ?: return ""
        val msgCal = Calendar.getInstance().apply { time = date }
        val todayCal = Calendar.getInstance()
        val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }

        return when {
            isSameCalendarDay(msgCal, todayCal) -> {
                val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
                SimpleDateFormat(pattern, Locale.getDefault()).format(date)
            }
            isSameCalendarDay(msgCal, yesterdayCal) -> context.getString(R.string.common_yesterday)
            msgCal.get(Calendar.YEAR) == todayCal.get(Calendar.YEAR) ->
                SimpleDateFormat("MMM d", Locale.getDefault()).format(date)
            else ->
                SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(date)
        }
    }

    /**
     * Formats relative timestamp for friend requests or user activities.
     */
    fun formatRelativeTime(isoString: String?): String {
        val date = parseTimestampOrNull(isoString)
            ?: return CoreAppContext.getStringOrFallback("Recently", R.string.common_recently)
        return try {
            val diffSec = (System.currentTimeMillis() - date.time) / 1000L
            when {
                diffSec < 60L -> CoreAppContext.getStringOrFallback("Just now", R.string.common_just_now)
                diffSec < 3600L -> CoreAppContext.getStringOrFallback(
                    "${diffSec / 60L}m ago",
                    R.string.common_minutes_ago,
                    diffSec / 60L
                )
                diffSec < 86400L -> CoreAppContext.getStringOrFallback(
                    "${diffSec / 3600L}h ago",
                    R.string.common_hours_ago,
                    diffSec / 3600L
                )
                diffSec < 172800L -> CoreAppContext.getStringOrFallback("Yesterday", R.string.common_yesterday)
                else -> CoreAppContext.getStringOrFallback(
                    "${diffSec / 86400L}d ago",
                    R.string.common_days_ago,
                    diffSec / 86400L
                )
            }
        } catch (_: Exception) {
            CoreAppContext.getStringOrFallback("Recently", R.string.common_recently)
        }
    }

    private fun isSameCalendarDay(a: Calendar, b: Calendar): Boolean {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }
}
