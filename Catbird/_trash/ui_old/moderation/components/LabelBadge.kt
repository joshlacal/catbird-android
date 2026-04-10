package blue.catbird.ui.moderation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class LabelSeverity(val background: Color, val foreground: Color) {
    ALERT(Color(0xFFDC2626), Color.White),
    WARNING(Color(0xFFF59E0B), Color.Black),
    INFO(Color(0xFF6B7280), Color.White)
}

@Composable
fun LabelBadge(
    label: String,
    severity: LabelSeverity = labelSeverityFor(label),
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(severity.background)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = labelDisplayName(label),
            color = severity.foreground,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1
        )
    }
}

private fun labelDisplayName(label: String): String = when (label) {
    "porn" -> "NSFW"
    "sexual" -> "Suggestive"
    "nudity" -> "Nudity"
    "nsfl" -> "NSFL"
    "gore" -> "Gore"
    "graphic-media" -> "Graphic"
    "spoiler" -> "Spoiler"
    "dmca-violation" -> "DMCA"
    "doxxing" -> "Doxxing"
    "!hide" -> "Hidden"
    "!warn" -> "Warning"
    else -> label.replaceFirstChar { it.uppercase() }
}

private fun labelSeverityFor(label: String): LabelSeverity = when (label) {
    "porn", "nsfl", "gore", "dmca-violation", "doxxing", "!hide" -> LabelSeverity.ALERT
    "sexual", "nudity", "graphic-media", "!warn" -> LabelSeverity.WARNING
    else -> LabelSeverity.INFO
}
