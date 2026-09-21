package blue.catbird.feature.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun AltTextDialog(
    initialText: String,
    onSave: (String) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.adaptiveDialogWidth(),
        title = { Text("Alt Text") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        if (it.length <= 2000) {
                            text = it
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Describe this image") },
                    supportingText = {
                        Text(
                            text = "${text.length} / 2000",
                            modifier = Modifier.align(Alignment.End)
                        )
                    },
                    minLines = 3,
                    maxLines = 6,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text) }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("Cancel")
            }
        }
    )
}
