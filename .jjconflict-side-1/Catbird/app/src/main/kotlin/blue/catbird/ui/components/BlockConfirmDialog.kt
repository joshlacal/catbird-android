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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
                if (isBlocked) "Unblock Account?" else "Block Account?",
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    if (isBlocked) {
                        "The account will be able to interact with you after unblocking."
                    } else {
                        "Blocked accounts cannot reply to your posts, mention you, or view your profile."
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
                    text = if (isBlocked) "Unblock" else "Block",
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
                Text("Cancel")
            }
        },
    )
}
