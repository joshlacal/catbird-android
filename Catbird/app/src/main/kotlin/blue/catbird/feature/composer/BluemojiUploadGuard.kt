package blue.catbird.feature.composer

import android.net.Uri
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R

internal class BluemojiUploadGuard {
    var dirty = false
    var confirmingDiscard by mutableStateOf(false)

    fun mayLeave(): Boolean {
        if (dirty) confirmingDiscard = true
        return !dirty
    }
}

@Composable
private fun ConfirmDiscardBluemoji(
    guard: BluemojiUploadGuard,
    onDiscard: () -> Unit,
) {
    val keepEditing = { guard.confirmingDiscard = false }
    AlertDialog(
        onDismissRequest = keepEditing,
        title = { Text(stringResource(R.string.composer_discard_new_bluemoji)) },
        text = {
            Text(
                stringResource(R.string.composer_you_ll_lose_the_image_and),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = keepEditing,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.photo_import_edit)) }
                TextButton(onClick = onDiscard, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.photo_import_discard), color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )
}

@Composable
internal fun ProtectBluemojiUpload(
    guard: BluemojiUploadGuard,
    image: Uri?,
    name: String,
    alt: String,
    sticker: Boolean,
    onCancel: () -> Unit,
) {
    val dirty = image != null || name.isNotEmpty() || alt.isNotEmpty() || sticker
    DisposableEffect(guard, dirty) {
        guard.dirty = dirty
        onDispose {
            guard.dirty = false
            guard.confirmingDiscard = false
        }
    }
    if (guard.confirmingDiscard) ConfirmDiscardBluemoji(guard, onCancel)
}
