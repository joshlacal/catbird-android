package blue.catbird.ui.embed

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.util.embed.EmbedPlayerSource

@Composable
fun EmbedConsentDialog(
    source: EmbedPlayerSource,
    onEnableAll: () -> Unit,
    onEnableSource: () -> Unit,
    onHide: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        title = { Text("External Media") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "This content is hosted by ${source.label}. Do you want to enable external media?",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "External media may allow websites to collect information about you and your device. No information is sent or requested until you press the play button.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onEnableAll,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Enable external media")
                }
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = onEnableSource,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Enable ${source.label} only")
                }
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = onHide,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("No thanks")
                }
            }
        },
        dismissButton = null,
    )
}
