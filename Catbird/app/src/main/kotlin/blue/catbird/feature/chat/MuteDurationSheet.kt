package blue.catbird.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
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
import androidx.compose.ui.unit.dp
import blue.catbird.ui.adaptive.AdaptiveDimensions
import blue.catbird.ui.adaptive.adaptiveSheetWidth

/**
 * Sentinel for "muted indefinitely" — used when the user picks "Until I unmute".
 * `Long.MAX_VALUE` is unambiguous: no future timestamp can exceed it.
 */
const val MUTE_UNTIL_FOREVER: Long = Long.MAX_VALUE

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuteDurationSheet(
    isCurrentlyMuted: Boolean,
    onDismiss: () -> Unit,
    onSelect: (mutedUntil: Long?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = AdaptiveDimensions.MaxSheetWidth,
    ) {
        MuteDurationContent(
            isCurrentlyMuted = isCurrentlyMuted,
            onSelect = onSelect,
        )
    }
}

@Composable
fun MuteDurationContent(
    isCurrentlyMuted: Boolean,
    onSelect: (mutedUntil: Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .adaptiveSheetWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
                Icon(
                    Icons.Default.NotificationsOff,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Mute notifications",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            HorizontalDivider()

            DurationRow("For 1 hour") { onSelect(System.currentTimeMillis() + 3_600_000L) }
            DurationRow("For 8 hours") { onSelect(System.currentTimeMillis() + 8 * 3_600_000L) }
            DurationRow("For 24 hours") { onSelect(System.currentTimeMillis() + 24 * 3_600_000L) }
            DurationRow("Until I unmute") { onSelect(MUTE_UNTIL_FOREVER) }

            if (isCurrentlyMuted) {
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(null) }
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        Icons.Default.Notifications,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Unmute",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }

@Composable
private fun DurationRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/**
 * Returns true if `mutedUntil` represents an active mute as of `nowMs`.
 * Centralized here so list rows, chat header, and group info all agree.
 */
fun isMutedNow(mutedUntil: Long?, nowMs: Long = System.currentTimeMillis()): Boolean =
    mutedUntil != null && mutedUntil > nowMs
