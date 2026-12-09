package blue.catbird.feature.chat.components

import androidx.compose.ui.graphics.Color
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val ChatSenderColors: List<Color> = listOf(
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

internal fun formatMessageTimestamp(
    epochMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    locale: Locale = Locale.getDefault(),
): String {
    val diff = (nowMs - epochMs).coerceAtLeast(0L)
    val pattern = when {
        diff < 86_400_000L -> "h:mm a"
        diff < 604_800_000L -> "EEE h:mm a"
        else -> "MMM d, h:mm a"
    }
    return SimpleDateFormat(pattern, locale).format(Date(epochMs))
}
