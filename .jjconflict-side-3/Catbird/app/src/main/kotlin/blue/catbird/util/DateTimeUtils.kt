package blue.catbird.util

import java.text.SimpleDateFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Utilities for formatting timestamps and dates throughout the Catbird app.
 *
 * Provides:
 * - Relative time formatting (e.g., "Just now", "5m ago", "Yesterday")
 * - Absolute date/time formatting for various contexts
 * - Date grouping for message lists
 * - Conversation timestamp formatting
 */
object DateTimeUtils {

    /**
     * Formats a timestamp as relative time for recent messages,
     * or absolute date for older messages.
     *
     * Examples:
     * - Now: "Just now"
     * - < 1 minute: "Just now"
     * - < 1 hour: "5m ago", "45m ago"
     * - < 24 hours: "2h ago", "23h ago"
     * - Yesterday: "Yesterday"
     * - This week: "Monday", "Tuesday"
     * - This year: "Mar 15", "Dec 25"
     * - Older: "Jan 15, 2023", "Dec 1, 2022"
     *
     * @param timestamp The timestamp in milliseconds since epoch
     * @return Formatted relative or absolute time string
     */
    fun formatRelativeTime(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - timestamp

        // Handle future timestamps (shouldn't happen, but be defensive)
        if (diff < 0) {
            return "Just now"
        }

        val seconds = diff / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        val days = hours / 24

        return when {
            // Just now (< 1 minute)
            seconds < 60 -> "Just now"

            // Minutes ago (< 1 hour)
            minutes < 60 -> "${minutes}m ago"

            // Hours ago (< 24 hours)
            hours < 24 -> "${hours}h ago"

            // Yesterday
            isYesterday(timestamp) -> "Yesterday"

            // This week (Monday, Tuesday, etc.)
            days < 7 -> formatDayOfWeek(timestamp)

            // This year (Mar 15, Dec 25)
            isSameYear(timestamp, now) -> formatMonthDay(timestamp)

            // Older (Jan 15, 2023)
            else -> formatFullDate(timestamp)
        }
    }

    /**
     * Formats a timestamp for conversation list previews.
     * More compact than formatRelativeTime.
     *
     * Examples:
     * - < 1 hour: "5m", "45m"
     * - < 24 hours: "2h", "23h"
     * - Yesterday: "Yesterday"
     * - This week: "Mon", "Tue"
     * - This year: "Mar 15"
     * - Older: "1/15/23"
     *
     * @param timestamp The timestamp in milliseconds since epoch
     * @return Compact formatted time string
     */
    fun formatConversationTime(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - timestamp

        if (diff < 0) return "Now"

        val seconds = diff / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        val days = hours / 24

        return when {
            minutes < 60 -> "${minutes}m"
            hours < 24 -> "${hours}h"
            isYesterday(timestamp) -> "Yesterday"
            days < 7 -> formatDayOfWeekShort(timestamp)
            isSameYear(timestamp, now) -> formatMonthDay(timestamp)
            else -> formatShortDate(timestamp)
        }
    }

    /**
     * Formats a full date and time for message details.
     *
     * Format: "Monday, March 15, 2024 at 2:30 PM"
     *
     * @param timestamp The timestamp in milliseconds since epoch
     * @return Formatted date and time string
     */
    fun formatFullDateTime(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("EEEE, MMMM d, yyyy 'at' h:mm a", Locale.getDefault())
        return formatter.format(date)
    }

    /**
     * Formats just the time portion of a timestamp.
     *
     * Format: "2:30 PM" or "14:30" depending on locale
     *
     * @param timestamp The timestamp in milliseconds since epoch
     * @return Formatted time string
     */
    fun formatTime(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("h:mm a", Locale.getDefault())
        return formatter.format(date)
    }

    /**
     * Returns a section header for grouping messages by date.
     *
     * Examples:
     * - Today: "Today"
     * - Yesterday: "Yesterday"
     * - This week: "Monday"
     * - This year: "March 15"
     * - Older: "January 15, 2023"
     *
     * @param timestamp The timestamp in milliseconds since epoch
     * @return Date section header string
     */
    fun formatDateSectionHeader(timestamp: Long): String {
        val now = System.currentTimeMillis()

        return when {
            isToday(timestamp) -> "Today"
            isYesterday(timestamp) -> "Yesterday"
            isThisWeek(timestamp) -> formatDayOfWeek(timestamp)
            isSameYear(timestamp, now) -> formatMonthDayFull(timestamp)
            else -> formatFullDateLong(timestamp)
        }
    }

    /**
     * Determines if two timestamps should be grouped under the same date section.
     *
     * @param timestamp1 First timestamp in milliseconds
     * @param timestamp2 Second timestamp in milliseconds
     * @return true if timestamps are on the same calendar day
     */
    fun isSameDay(timestamp1: Long, timestamp2: Long): Boolean {
        val cal1 = Calendar.getInstance().apply { timeInMillis = timestamp1 }
        val cal2 = Calendar.getInstance().apply { timeInMillis = timestamp2 }

        return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) &&
                cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR)
    }

    // Private helper functions

    private fun isToday(timestamp: Long): Boolean {
        return isSameDay(timestamp, System.currentTimeMillis())
    }

    private fun isYesterday(timestamp: Long): Boolean {
        val yesterday = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -1)
        }.timeInMillis
        return isSameDay(timestamp, yesterday)
    }

    private fun isThisWeek(timestamp: Long): Boolean {
        val now = System.currentTimeMillis()
        val diff = now - timestamp
        val days = diff / (1000 * 60 * 60 * 24)
        return days < 7
    }

    private fun isSameYear(timestamp1: Long, timestamp2: Long): Boolean {
        val cal1 = Calendar.getInstance().apply { timeInMillis = timestamp1 }
        val cal2 = Calendar.getInstance().apply { timeInMillis = timestamp2 }
        return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR)
    }

    private fun formatDayOfWeek(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("EEEE", Locale.getDefault())
        return formatter.format(date)
    }

    private fun formatDayOfWeekShort(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("EEE", Locale.getDefault())
        return formatter.format(date)
    }

    private fun formatMonthDay(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("MMM d", Locale.getDefault())
        return formatter.format(date)
    }

    private fun formatMonthDayFull(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("MMMM d", Locale.getDefault())
        return formatter.format(date)
    }

    private fun formatFullDate(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        return formatter.format(date)
    }

    private fun formatFullDateLong(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("MMMM d, yyyy", Locale.getDefault())
        return formatter.format(date)
    }

    private fun formatShortDate(timestamp: Long): String {
        val date = Date(timestamp)
        val formatter = SimpleDateFormat("M/d/yy", Locale.getDefault())
        return formatter.format(date)
    }
}

/**
 * Parses an ISO-8601 timestamp string and formats it as compact relative time.
 *
 * Examples: "now", "5m", "2h", "3d", "1/15/24"
 */
fun DateTimeUtils.relativeTimestamp(iso: String): String {
    if (iso.isBlank()) return ""
    return try {
        val instant = java.time.Instant.parse(iso)
        val now = java.time.Instant.now()
        val diff = java.time.Duration.between(instant, now)
        when {
            diff.toMinutes() < 1 -> "now"
            diff.toHours() < 1 -> "${diff.toMinutes()}m"
            diff.toDays() < 1 -> "${diff.toHours()}h"
            diff.toDays() < 7 -> "${diff.toDays()}d"
            else -> {
                val date = java.time.LocalDate.ofInstant(instant, java.time.ZoneId.systemDefault())
                "${date.monthValue}/${date.dayOfMonth}/${date.year % 100}"
            }
        }
    } catch (_: Exception) {
        iso.take(10)
    }
}

/**
 * Extension function to format a Long timestamp as relative time.
 */
fun Long.toRelativeTime(): String = DateTimeUtils.formatRelativeTime(this)

/**
 * Extension function to format a Long timestamp as conversation time.
 */
fun Long.toConversationTime(): String = DateTimeUtils.formatConversationTime(this)

/**
 * Extension function to format a Long timestamp as full date and time.
 */
fun Long.toFullDateTime(): String = DateTimeUtils.formatFullDateTime(this)

/**
 * Extension function to format a Long timestamp as time only.
 */
fun Long.toTimeString(): String = DateTimeUtils.formatTime(this)

/**
 * Extension function to format a Long timestamp as a date section header.
 */
fun Long.toDateSectionHeader(): String = DateTimeUtils.formatDateSectionHeader(this)
