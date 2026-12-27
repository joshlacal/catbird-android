package blue.catbird.ui.outbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.local.entities.OutboxStatus

@Composable
fun OutboxStatusBar(
    uiState: OutboxStatusUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!uiState.shouldShowBar) return

    val hasFailed = uiState.failedCount > 0
    val containerColor =
        when {
            hasFailed -> MaterialTheme.colorScheme.errorContainer
            !uiState.isOnline -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.tertiaryContainer
        }
    val contentColor =
        when {
            hasFailed -> MaterialTheme.colorScheme.onErrorContainer
            !uiState.isOnline -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onTertiaryContainer
        }
    val icon =
        when {
            hasFailed -> Icons.Default.Warning
            !uiState.isOnline -> Icons.Default.CloudOff
            else -> Icons.Default.Sync
        }
    val statusText =
        when {
            !uiState.isOnline && uiState.pendingCount > 0 -> "Offline · ${uiState.pendingCount} pending"
            !uiState.isOnline && hasFailed -> "Offline · ${uiState.failedCount} failed"
            !uiState.isOnline -> "You're offline"
            hasFailed -> "${uiState.failedCount} queued ${if (uiState.failedCount == 1) "action" else "actions"} failed · Tap to review"
            else -> "Sending ${uiState.pendingCount} queued ${if (uiState.pendingCount == 1) "item" else "items"}..."
        }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = "Open offline outbox", onClick = onClick)
                .testTag("outbox_status_bar"),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (uiState.items.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.misc_view),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutboxQueueSheet(
    uiState: OutboxStatusUiState,
    onRetryAction: (String) -> Unit,
    onRemoveAction: (String) -> Unit,
    onRetryAll: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.misc_outbox),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text =
                            if (uiState.isOnline) {
                                stringResource(R.string.misc_queued_actions_retry_automatically)
                            } else {
                                stringResource(R.string.misc_offline_items_will_send_automatically_once)
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (uiState.failedCount > 0 && uiState.isOnline) {
                    Button(
                        onClick = onRetryAll,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(stringResource(R.string.misc_retry_all))
                    }
                }
            }

            if (uiState.items.isEmpty()) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text =
                            if (uiState.isOnline) {
                                stringResource(
                                    R.string.misc_all_queued_actions_have_been_sent,
                                )
                            } else {
                                stringResource(R.string.misc_no_queued_items_yet)
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                ) {
                    items(uiState.items, key = { it.id }) { item ->
                        OutboxQueueItemCard(
                            item = item,
                            onRetry = { onRetryAction(item.id) },
                            onRemove = { onRemoveAction(item.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OutboxQueueItemCard(
    item: OutboxQueueItemUi,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    val isFailed = item.status == OutboxStatus.FAILED_TERMINAL || item.status == OutboxStatus.FAILED_RETRYABLE
    Card(
        shape = RoundedCornerShape(18.dp),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (item.status == OutboxStatus.FAILED_TERMINAL) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
            ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text =
                            when (item.status) {
                                OutboxStatus.PENDING -> stringResource(R.string.misc_waiting_to_send)
                                OutboxStatus.IN_FLIGHT -> stringResource(R.string.misc_sending)
                                OutboxStatus.FAILED_RETRYABLE ->
                                    stringResource(
                                        R.string.misc_retrying_automatically_attempt,
                                        item.retryCount,
                                    )
                                OutboxStatus.FAILED_TERMINAL -> stringResource(R.string.misc_failed_to_send)
                                OutboxStatus.COMPLETED -> stringResource(R.string.misc_sent)
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color =
                            if (item.status == OutboxStatus.FAILED_TERMINAL) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isFailed) {
                        FilledTonalButton(
                            onClick = onRetry,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.common_retry), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    IconButton(onClick = onRemove) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Remove queued item",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            if (!item.preview.isNullOrBlank()) {
                Text(
                    text = item.preview,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            if (!item.errorMessage.isNullOrBlank() && isFailed) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
