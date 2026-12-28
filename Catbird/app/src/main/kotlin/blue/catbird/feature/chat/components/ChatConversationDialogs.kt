package blue.catbird.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.R

/**
 * Shared Accept / Reject action row with a 3-item reject menu (Delete for me, Block account,
 * Report) used by both chat request list rows and the Bluesky conversation request footer.
 */
@Composable
internal fun ChatRequestActionRow(
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onBlock: () -> Unit,
    onReport: (() -> Unit)?,
    modifier: Modifier = Modifier.fillMaxWidth(),
    horizontalSpacing: Dp = 8.dp,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
) {
    var showRejectMenu by remember { mutableStateOf(false) }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
        verticalAlignment = verticalAlignment,
    ) {
        Button(
            onClick = onAccept,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.chat_accept))
        }

        Box(modifier = Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { showRejectMenu = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.chat_reject))
            }

            DropdownMenu(
                expanded = showRejectMenu,
                onDismissRequest = { showRejectMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_delete_for_me)) },
                    onClick = {
                        showRejectMenu = false
                        onReject()
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(R.string.chat_block_account),
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    onClick = {
                        showRejectMenu = false
                        onBlock()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_report)) },
                    enabled = onReport != null,
                    onClick = {
                        showRejectMenu = false
                        onReport?.invoke()
                    },
                )
            }
        }
    }
}

/**
 * Shared confirmation dialog for leaving a DM conversation or group chat.
 *
 * Invokes [onDismiss] before [onConfirmLeave] when confirmed so callers clear dialog state
 * prior to starting the leave action.
 */
@Composable
internal fun LeaveConversationDialog(
    isGroup: Boolean,
    bodyText: String,
    onDismiss: () -> Unit,
    onConfirmLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                if (isGroup) {
                    stringResource(R.string.chat_leave_group_2)
                } else {
                    stringResource(R.string.chat_leave_conversation_2)
                },
            )
        },
        text = { Text(bodyText) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirmLeave()
                },
            ) {
                Text(stringResource(R.string.chat_leave), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
