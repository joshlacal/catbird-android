package blue.catbird.ui.components

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R

@Composable
fun DeletePostConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(stringResource(R.string.feed_delete_this_post), fontWeight = FontWeight.SemiBold) },
        text = { Text(stringResource(R.string.feed_if_you_remove_this_post_you)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                shape = CircleShape,
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
            ) {
                Text(stringResource(R.string.common_delete), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
fun HidePostConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(stringResource(R.string.feed_hide_post), fontWeight = FontWeight.SemiBold) },
        text = { Text(stringResource(R.string.feed_this_post_will_be_hidden_from)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.feed_hide_for_me), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
fun HideReplyConfirmDialog(
    isCurrentlyHidden: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                if (isCurrentlyHidden) {
                    stringResource(
                        R.string.feed_show_reply_for_everyone,
                    )
                } else {
                    stringResource(R.string.feed_hide_reply_for_everyone)
                },
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Text(
                if (isCurrentlyHidden) {
                    stringResource(R.string.feed_this_will_unhide_the_reply_for)
                } else {
                    stringResource(R.string.feed_this_will_hide_the_reply_for)
                },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                shape = CircleShape,
                colors =
                    if (!isCurrentlyHidden) {
                        ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.textButtonColors()
                    },
            ) {
                Text(
                    if (isCurrentlyHidden) stringResource(R.string.feed_show_reply) else stringResource(R.string.feed_hide_reply),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
fun DetachQuoteConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(stringResource(R.string.feed_detach_quote), fontWeight = FontWeight.SemiBold) },
        text = { Text(stringResource(R.string.feed_this_will_remove_the_quote_from)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                shape = CircleShape,
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
            ) {
                Text(stringResource(R.string.feed_detach), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
