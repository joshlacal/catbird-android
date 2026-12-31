package blue.catbird.feature.chat.components

import android.text.format.DateFormat
import androidx.compose.ui.graphics.Color
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

internal val ChatSenderColors: List<Color> =
    listOf(
        0xFF6366F1, // Indigo
        0xFF14B8A6, // Teal
        0xFFF97316, // Orange
        0xFFEC4899, // Pink
        0xFF8B5CF6, // Violet
        0xFF06B6D4, // Cyan
        0xFFEAB308, // Yellow
        0xFFEF4444, // Red
    ).map { Color(it) }

internal fun senderColorForDid(senderDid: String): Color {
    val size = ChatSenderColors.size
    val index = ((senderDid.hashCode() % size) + size) % size
    return ChatSenderColors[index]
}

private val SAME_DAY_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
private val WITHIN_WEEK_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE h:mm a")
private val OLDER_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a")

internal fun formatMessageTimestamp(
    epochMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    locale: Locale = Locale.getDefault(),
): String {
    val diff = (nowMs - epochMs).coerceAtLeast(0L)
    val formatter =
        when {
            diff < 86_400_000L -> SAME_DAY_TIME_FORMATTER
            diff < 604_800_000L -> WITHIN_WEEK_TIME_FORMATTER
            else -> OLDER_TIME_FORMATTER
        }
    return formatter
        .withLocale(locale)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(epochMs))
}

/** Local calendar day of a message, used to group a transcript by day. */
internal fun messageDay(
    epochMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

/**
 * Whether a centered day label belongs above a message. Every bubble already shows its own time,
 * so the transcript only marks where a new day starts.
 */
internal fun startsNewMessageDay(
    previousMs: Long?,
    currentMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): Boolean = previousMs == null || messageDay(previousMs, zone) != messageDay(currentMs, zone)

/** Day label without a time: today, yesterday, the weekday for the past week, then the date. */
internal fun formatMessageDay(
    day: LocalDate,
    today: LocalDate,
    todayLabel: String,
    yesterdayLabel: String,
    locale: Locale = Locale.getDefault(),
): String {
    val daysAgo = ChronoUnit.DAYS.between(day, today)
    return when {
        daysAgo <= 0L -> todayLabel
        daysAgo == 1L -> yesterdayLabel
        daysAgo < 7L -> day.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        else -> {
            val skeleton = if (day.year == today.year) "MMMd" else "yMMMd"
            DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(day)
        }
    }
}
