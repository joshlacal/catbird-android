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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun AltTextDialog(
    initialText: String,
    onSave: (String) -> Unit,
    onDismissRequest: () -> Unit,
    label: String = "Describe this image",
) {
    var text by rememberSaveable(initialText, label) { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.adaptiveDialogWidth(),
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(28.dp),
        containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.media_description_title),
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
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
                    shape =
                        androidx.compose.foundation.shape
                            .RoundedCornerShape(16.dp),
                    label = { Text(label) },
                    supportingText = {
                        Text(
                            text = "${text.length} / 2000",
                            modifier = Modifier.align(Alignment.End),
                        )
                    },
                    minLines = 3,
                    maxLines = 6,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text) },
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
