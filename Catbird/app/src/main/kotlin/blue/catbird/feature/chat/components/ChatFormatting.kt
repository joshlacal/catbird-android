package blue.catbird.feature.chat.components

import androidx.compose.ui.graphics.Color
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
