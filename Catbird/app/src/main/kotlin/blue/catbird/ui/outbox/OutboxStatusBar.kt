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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.LocalRequestReauthentication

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
    onEditAction: (String) -> Unit = {},
    onSignInAgain: (() -> Unit)? = LocalRequestReauthentication.current,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasRetryableFailures =
        uiState.items.any {
            (it.status == OutboxStatus.FAILED_TERMINAL || it.status == OutboxStatus.FAILED_RETRYABLE) && !it.isAuthError
        }

    CatbirdModalBottomSheet(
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
                if (hasRetryableFailures && uiState.isOnline) {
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
                            onEdit = { onEditAction(item.id) },
                            onRetry = { onRetryAction(item.id) },
                            onSignInAgain =
                                onSignInAgain?.let { signIn ->
                                    {
                                        onDismiss()
                                        signIn()
                                    }
                                },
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
    onEdit: () -> Unit,
    onRetry: () -> Unit,
    onSignInAgain: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val isTerminal = item.status == OutboxStatus.FAILED_TERMINAL
    val isFailed = isTerminal || item.status == OutboxStatus.FAILED_RETRYABLE
    Card(
        shape = RoundedCornerShape(18.dp),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (isTerminal) {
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
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutboxQueueItemHeader(item = item, isTerminal = isTerminal, onRemove = onRemove)

            if (!item.preview.isNullOrBlank()) {
                Text(
                    text = item.preview,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!item.errorMessage.isNullOrBlank() && isFailed) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (isTerminal) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (isFailed || item.canEdit) {
                OutboxQueueItemActions(
                    itemId = item.id,
                    showRetry = isFailed,
                    isAuthError = item.isAuthError,
                    showEdit = item.canEdit,
                    onRetry = onRetry,
                    onSignInAgain = onSignInAgain,
                    onEdit = onEdit,
                )
            }
        }
    }
}

@Composable
private fun OutboxQueueItemHeader(
    item: OutboxQueueItemUi,
    isTerminal: Boolean,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = outboxStatusLabel(item.status, item.retryCount),
                style = MaterialTheme.typography.labelMedium,
                color =
                    if (isTerminal) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }

        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Remove queued item",
                tint =
                    if (isTerminal) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

private fun outboxStatusLabel(
    status: OutboxStatus,
    retryCount: Int,
): String =
    when (status) {
        OutboxStatus.PENDING -> "Waiting to send"
        OutboxStatus.IN_FLIGHT -> "Sending..."
        OutboxStatus.FAILED_RETRYABLE -> "Retrying automatically (attempt $retryCount)"
        OutboxStatus.FAILED_TERMINAL -> "Failed to send"
        OutboxStatus.COMPLETED -> "Sent"
    }

@Composable
private fun OutboxQueueItemActions(
    itemId: String,
    showRetry: Boolean,
    isAuthError: Boolean,
    showEdit: Boolean,
    onRetry: () -> Unit,
    onSignInAgain: (() -> Unit)?,
    onEdit: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showRetry) {
            OutboxItemRecoveryButton(
                itemId = itemId,
                isAuthError = isAuthError,
                onRetry = onRetry,
                onSignInAgain = onSignInAgain,
            )
        }
        if (showEdit) {
            Button(
                onClick = onEdit,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .testTag("outbox_edit_$itemId"),
            ) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.common_edit), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun OutboxItemRecoveryButton(
    itemId: String,
    isAuthError: Boolean,
    onRetry: () -> Unit,
    onSignInAgain: (() -> Unit)?,
) {
    if (isAuthError) {
        if (onSignInAgain != null) {
            FilledTonalButton(
                onClick = onSignInAgain,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.misc_sign_in_again), style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        FilledTonalButton(
            onClick = onRetry,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier =
                Modifier
                    .heightIn(min = 48.dp)
                    .testTag("outbox_retry_$itemId"),
        ) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.common_retry), style = MaterialTheme.typography.labelLarge)
        }
    }
}
