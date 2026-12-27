package blue.catbird.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun BlockConfirmDialog(
    isBlocked: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.adaptiveDialogWidth(),
        title = {
            Text(
                if (isBlocked) stringResource(R.string.feed_unblock_account) else stringResource(R.string.feed_block_account),
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    if (isBlocked) {
                        stringResource(R.string.feed_the_account_will_be_able_to)
                    } else {
                        stringResource(R.string.feed_blocked_accounts_cannot_reply_to_your)
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                shape = CircleShape,
            ) {
                Text(
                    text = if (isBlocked) stringResource(R.string.lists_unblock) else stringResource(R.string.lists_block),
                    fontWeight = FontWeight.SemiBold,
                    color = if (!isBlocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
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
