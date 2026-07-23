package blue.catbird.ui.conversation.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class MuteDuration(val label: String, val millis: Long?) {
    ONE_HOUR("1 hour", 1 * 60 * 60 * 1000L),
    EIGHT_HOURS("8 hours", 8 * 60 * 60 * 1000L),
    TWENTY_FOUR_HOURS("24 hours", 24 * 60 * 60 * 1000L),
    INDEFINITELY("Until I turn it back on", Long.MAX_VALUE),
    UNMUTE("Unmute", null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuteOptionsSheet(
    isMuted: Boolean,
    onSelectDuration: (MuteDuration) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.NotificationsOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "Mute Notifications",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            if (isMuted) {
                MuteOptionItem(
                    icon = Icons.Default.VolumeUp,
                    label = MuteDuration.UNMUTE.label,
                    onClick = {
                        onSelectDuration(MuteDuration.UNMUTE)
                        onDismiss()
                    }
                )
                HorizontalDivider()
            }

            MuteDuration.entries
                .filter { it != MuteDuration.UNMUTE }
                .forEach { duration ->
                    MuteOptionItem(
                        icon = Icons.Default.VolumeOff,
                        label = duration.label,
                        onClick = {
                            onSelectDuration(duration)
                            onDismiss()
                        }
                    )
                }
        }
    }
}

@Composable
private fun MuteOptionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}
