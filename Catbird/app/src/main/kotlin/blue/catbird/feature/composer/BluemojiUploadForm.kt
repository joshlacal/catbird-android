package blue.catbird.feature.composer

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiUploadException
import blue.catbird.data.bluemoji.BluemojiUploadFailure
import blue.catbird.data.bluemoji.checkedBluemojiBounds
import blue.catbird.data.bluemoji.uploadAlias
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
internal fun BluemojiUploadForm(
    guard: BluemojiUploadGuard,
    allowSticker: Boolean,
    authorize: suspend () -> Boolean,
    publish: suspend (String, String, ByteArray, Boolean) -> BluemojiItem,
    uploading: Boolean,
    onUploading: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onPublished: (BluemojiItem, Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var image by rememberSaveable { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var alt by rememberSaveable { mutableStateOf("") }
    var sticker by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var confirming by remember { mutableStateOf(false) }
    ProtectBluemojiUpload(guard, image, name, alt, sticker, onCancel)
    val alias = remember(name) { runCatching { uploadAlias(name) }.getOrNull() }

    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.bluemoji_upload_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.bluemoji_upload_notice))
        BluemojiImageChoice(image, enabled = !uploading) { image = it }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            isError = name.isNotEmpty() && alias == null,
            enabled = !uploading,
            singleLine = true,
            label = { Text(stringResource(R.string.bluemoji_upload_shortcode)) },
            supportingText = { Text(stringResource(R.string.bluemoji_upload_shortcode_help)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = alt,
            onValueChange = { alt = it },
            enabled = !uploading,
            label = { Text(stringResource(R.string.bluemoji_upload_alt)) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (allowSticker) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = sticker, enabled = !uploading, role = Role.Checkbox, onValueChange = { sticker = it }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(checked = sticker, onCheckedChange = null)
                Text(stringResource(R.string.bluemoji_upload_sticker))
            }
        }
        error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !uploading && image != null && alias != null && alt.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = { confirming = true },
        ) { Text(stringResource(if (uploading) R.string.bluemoji_upload_publishing else R.string.bluemoji_upload_submit)) }
        TextButton(
            enabled = !uploading,
            onClick = { if (guard.mayLeave()) onCancel() },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.bluemoji_cancel))
        }
    }
    if (confirming && alias != null) {
        ConfirmBluemojiPublication(
            alias,
            onCancel = { confirming = false },
            onConfirm = {
                if (!confirming) return@ConfirmBluemojiPublication
                confirming = false
                val chosen = image ?: return@ConfirmBluemojiPublication
                onUploading(true)
                error = null
                scope.launch {
                    try {
                        error =
                            publishConfirmedBluemoji(
                                authorize = authorize,
                                prepare = { withContext(Dispatchers.IO) { readImage(resolver, chosen) } },
                            ) { data ->
                                val asSticker = allowSticker && sticker
                                onPublished(publish(alias, alt, data, asSticker), asSticker)
                            }
                    } finally {
                        onUploading(false)
                    }
                }
            },
        )
    }
}

@Composable
private fun BluemojiImageChoice(
    image: Uri?,
    enabled: Boolean,
    onImage: (Uri) -> Unit,
) {
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) onImage(uri)
        }

    image?.let {
        AsyncImage(
            model = it,
            contentDescription = stringResource(R.string.bluemoji_upload_selected_image),
            modifier = Modifier.size(96.dp),
        )
    }
    OutlinedButton(
        enabled = enabled,
        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        modifier = Modifier.heightIn(min = 48.dp),
    ) { Text(stringResource(if (image == null) R.string.bluemoji_upload_choose_image else R.string.bluemoji_upload_change_image)) }
}

/** Starting a permission request never implicitly publishes when its callback returns. */
internal suspend fun publishConfirmedBluemoji(
    authorize: suspend () -> Boolean,
    prepare: suspend () -> ByteArray,
    publish: suspend (ByteArray) -> Unit,
): Int? =
    try {
        val data = prepare()
        if (authorize()) {
            publish(data)
            null
        } else {
            R.string.bluemoji_upload_error_approve
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: BluemojiUploadException) {
        when (failure.reason) {
            BluemojiUploadFailure.PERMISSION -> R.string.bluemoji_upload_error_permission
            BluemojiUploadFailure.IMAGE_TOO_LARGE -> R.string.bluemoji_upload_error_image_too_large
            BluemojiUploadFailure.INVALID_RESPONSE -> R.string.bluemoji_upload_error_invalid_response
            BluemojiUploadFailure.CREATE_FAILED -> R.string.bluemoji_upload_error_create_failed
        }
    } catch (_: IllegalArgumentException) {
        R.string.bluemoji_upload_error_unreadable_image
    } catch (_: Exception) {
        R.string.bluemoji_upload_error_generic
    }

@Composable
internal fun ConfirmBluemojiPublication(
    alias: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.bluemoji_publish_confirm_title, alias)) },
        text = {
            Text(stringResource(R.string.bluemoji_publish_confirm_body))
        },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.bluemoji_publish_confirm_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.bluemoji_cancel))
            }
        },
    )
}

private fun readImage(
    resolver: ContentResolver,
    uri: Uri,
): ByteArray {
    val output = ByteArrayOutputStream()
    requireNotNull(resolver.openInputStream(uri)).use { input ->
        val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) break
            require(output.size() + count <= 32_000_000)
            output.write(bytes, 0, count)
        }
    }
    return output.toByteArray().also { checkedBluemojiBounds(it) }
}
