package blue.catbird.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.chat.ChatPhotoSelection
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import coil3.compose.AsyncImage

@Composable
internal fun PhotoReviewDialog(
    selection: ChatPhotoSelection,
    isSending: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSend: (caption: String, alt: String) -> Unit,
) {
    val model =
        when (selection) {
            is ChatPhotoSelection.Gallery -> selection.uri
            is ChatPhotoSelection.Bluemoji -> selection.png
        }
    val bluemoji = selection as? ChatPhotoSelection.Bluemoji
    var caption by rememberSaveable(selection) { mutableStateOf("") }
    var alt by rememberSaveable(selection) { mutableStateOf(bluemoji?.alt.orEmpty()) }
    AlertDialog(
        modifier = Modifier.adaptiveDialogWidth(),
        onDismissRequest = { if (!isSending) onDismiss() },
        title = { Text(if (bluemoji != null) stringResource(R.string.chat_send_bluemoji) else stringResource(R.string.chat_send_photo)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AsyncImage(
                    model = model,
                    contentDescription = bluemoji?.alt ?: "Selected photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 160.dp),
                )
                OutlinedTextField(
                    value = caption,
                    onValueChange = { caption = it },
                    label = { Text(stringResource(R.string.chat_caption)) },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    enabled = !isSending,
                )
                OutlinedTextField(
                    value = alt,
                    onValueChange = { alt = it },
                    label = { Text(stringResource(R.string.photo_description_field)) },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    enabled = !isSending,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = { onSend(caption, alt) }, enabled = !isSending, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (isSending) stringResource(R.string.chat_sending) else stringResource(R.string.chat_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSending, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
