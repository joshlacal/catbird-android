package blue.catbird.feature.composer

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R

@Composable
internal fun DiscardReplyDialog(
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.composer_discard_reply_title),
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Text(stringResource(R.string.composer_discard_reply_body))
        },
        confirmButton = {
            TextButton(
                onClick = onDiscard,
                shape = CircleShape,
            ) {
                Text(
                    text = stringResource(R.string.photo_import_discard),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onKeepEditing,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.photo_import_edit))
            }
        },
    )
}
