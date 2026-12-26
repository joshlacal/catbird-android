package blue.catbird.feature.composer

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal const val BLUEMOJI_DRAFT_NOTICE =
    "Drafts keep Bluemoji names as plain text. Choose the emoji and stickers again when you reopen a draft."

internal data class BluemojiDraftAction(
    val label: String,
    val proceed: () -> Unit,
)

@Composable
internal fun BluemojiDraftWarning(
    label: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Keep names only?") },
        text = { Text(BLUEMOJI_DRAFT_NOTICE) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Keep editing") }
        },
    )
}
