package com.msi.openchat.core.common

import android.content.Context
import android.text.format.DateFormat
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object DateTimeUtils {

    /**
     * Formats the current moment in ISO-8601 UTC format.
     */
    fun formatIsoCurrent(): String = Instant.now().toString()

    /**
     * Parses ISO-8601 / RFC-3339 / numeric epoch strings into java.time.Instant,
     * returning null instead of Instant.now() when blank or unparseable so sorting
     * never treats missing timestamps as "just now".
     */
    fun parseTimestampOrNull(isoString: String?): Instant? {
        if (isoString.isNullOrBlank()) return null
        val cleaned = isoString.trim()

        val numericValue = cleaned.toLongOrNull() ?: cleaned.toDoubleOrNull()?.toLong()
        if (numericValue != null && numericValue > 0L) {
            return try {
                if (numericValue < 100_000_000_000L) {
                    Instant.ofEpochSecond(numericValue)
                } else {
                    Instant.ofEpochMilli(numericValue)
                }
            } catch (_: Exception) {
                null
            }
        }

        return try {
            Instant.parse(cleaned)
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(cleaned).toInstant()
            } catch (_: Exception) {
                try {
                    val normalized = cleaned.replace(' ', 'T')
                    OffsetDateTime.parse(normalized).toInstant()
                } catch (_: Exception) {
                    try {
                        val normalized = cleaned.replace(' ', 'T')
                        val withZ = if (!normalized.contains('+') && !normalized.endsWith('Z') && !normalized.endsWith('z')) {
                            normalized + "Z"
                        } else {
                            normalized
                        }
                        Instant.parse(withZ)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }
    }

    /**
     * Parses ISO-8601 / RFC-3339 / PostgreSQL timestamp strings into java.time.Instant safely.
     */
    fun parseTimestamp(isoString: String?): Instant {
        return parseTimestampOrNull(isoString) ?: Instant.now()
    }

    /**
     * Returns epoch milliseconds or 0L if timestamp is missing/unparseable.
     */
    fun parseTimestampEpochMsOrZero(isoString: String?): Long {
        return parseTimestampOrNull(isoString)?.toEpochMilli() ?: 0L
    }

    /**
     * Normalizes any supported timestamp string/epoch representation to canonical UTC ISO-8601.
     */
    fun normalizeIsoTimestampOrNull(raw: String?): String? {
        return parseTimestampOrNull(raw)?.toString()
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
     * Sorts conversations newest-first deterministically by parsed timestamp, with id tie-breaker.
     */
    fun sortConversationsDescending(conversations: List<com.msi.openchat.data.model.Conversation>): List<com.msi.openchat.data.model.Conversation> {
        return conversations.sortedWith(
            compareByDescending<com.msi.openchat.data.model.Conversation> {
                conversationSortKeyMs(it.lastMessageAt, it.createdAt)
            }.thenBy { it.id }
        )
    }

    /**
     * Formats message timestamp respecting the device's system setting (24-hour vs 12-hour AM/PM).
     */
    fun formatMessageTime(context: Context, isoString: String?): String {
        val instant = parseTimestampOrNull(isoString) ?: return ""
        val zone = ZoneId.systemDefault()
        val zonedDateTime = instant.atZone(zone)

        val is24Hour = DateFormat.is24HourFormat(context)
        val pattern = if (is24Hour) "HH:mm" else "h:mm a"
        val formatter = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
        return zonedDateTime.format(formatter)
    }

    /**
     * Formats date separator for chat messages.
     */
    fun formatDateSeparator(isoString: String?): String {
        val instant = parseTimestampOrNull(isoString)
            ?: return ServiceLocator.getString(R.string.common_today)
        val zone = ZoneId.systemDefault()
        val messageDate = instant.atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)

        return when {
            messageDate.isEqual(today) -> ServiceLocator.getString(R.string.common_today)
            messageDate.isEqual(today.minusDays(1)) -> ServiceLocator.getString(R.string.common_yesterday)
            messageDate.year == today.year -> {
                val formatter = DateTimeFormatter.ofPattern("MMMM d", Locale.getDefault())
                messageDate.format(formatter)
            }
            else -> {
                val formatter = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.getDefault())
                messageDate.format(formatter)
            }
        }
    }

    /**
     * Checks if two consecutive ISO timestamps belong to different calendar days in the local timezone.
     */
    fun isDifferentDay(isoString1: String?, isoString2: String?): Boolean {
        val instant1 = parseTimestampOrNull(isoString1) ?: return true
        val instant2 = parseTimestampOrNull(isoString2) ?: return true
        val zone = ZoneId.systemDefault()
        val date1 = instant1.atZone(zone).toLocalDate()
        val date2 = instant2.atZone(zone).toLocalDate()
        return !date1.isEqual(date2)
    }

    /**
     * Formats conversation item timestamp for the conversation list on HomeScreen.
     */
    fun formatConversationTime(context: Context, isoString: String?): String {
        val instant = parseTimestampOrNull(isoString) ?: return ""
        val zone = ZoneId.systemDefault()
        val messageDateTime = instant.atZone(zone)
        val messageDate = messageDateTime.toLocalDate()
        val today = LocalDate.now(zone)

        return when {
            messageDate.isEqual(today) -> {
                val is24Hour = DateFormat.is24HourFormat(context)
                val pattern = if (is24Hour) "HH:mm" else "h:mm a"
                val formatter = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
                messageDateTime.format(formatter)
            }
            messageDate.isEqual(today.minusDays(1)) -> context.getString(R.string.common_yesterday)
            messageDate.year == today.year -> {
                val formatter = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
                messageDate.format(formatter)
            }
            else -> {
                val formatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
                messageDate.format(formatter)
            }
        }
    }

    /**
     * Formats relative timestamp for friend requests or user activities.
     */
    fun formatRelativeTime(isoString: String?): String {
        val instant = parseTimestampOrNull(isoString)
            ?: return ServiceLocator.getString(R.string.common_recently)
        return try {
            val now = Instant.now()
            val diffSec = java.time.Duration.between(instant, now).seconds
            when {
                diffSec < 60 -> ServiceLocator.getString(R.string.common_just_now)
                diffSec < 3600 -> ServiceLocator.getString(R.string.common_minutes_ago, diffSec / 60)
                diffSec < 86400 -> ServiceLocator.getString(R.string.common_hours_ago, diffSec / 3600)
                diffSec < 172800 -> ServiceLocator.getString(R.string.common_yesterday)
                else -> ServiceLocator.getString(R.string.common_days_ago, diffSec / 86400)
            }
        } catch (_: Exception) {
            ServiceLocator.getString(R.string.common_recently)
        }
    }
}
