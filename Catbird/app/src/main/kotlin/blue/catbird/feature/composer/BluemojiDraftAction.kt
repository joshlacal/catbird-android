package blue.catbird.feature.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal const val BLUEMOJI_DRAFT_NOTICE =
    "Drafts keep Bluemoji names as plain text. Choose the emoji and stickers again when you reopen a draft."

internal data class BluemojiDraftAction(
    val label: String,
    val proceed: () -> Unit,
    val switching: Boolean = false,
)

@Composable
internal fun BluemojiDraftWarning(
    label: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    switching: Boolean = false,
    onDiscard: (() -> Unit)? = null,
    saving: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (switching) "Switch drafts?" else "Keep names only?") },
        text = {
            val message =
                if (switching) {
                    "You’ll lose any unsaved changes. Saved drafts keep only the names of your Bluemoji."
                } else {
                    BLUEMOJI_DRAFT_NOTICE
                }
            Text(message, modifier = Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // The first action can receive keyboard focus as the dialog opens.
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Keep editing") }
                if (onDiscard != null) {
                    TextButton(onClick = onDiscard, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Discard", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onConfirm, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (saving) "Saving…" else label)
                }
            }
        },
    )
}
