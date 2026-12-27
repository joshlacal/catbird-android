package blue.catbird.feature.composer

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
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
    var includeSticker by rememberSaveable { mutableStateOf(false) }
    var insertSticker by rememberSaveable(allowSticker) { mutableStateOf(false) }
    val asSticker = allowSticker && insertSticker
    // Placing a sticker requires its large artwork. Switching back restores the explicit opt-in.
    val publishSticker = includeSticker || asSticker
    var error by remember { mutableStateOf<Int?>(null) }
    var confirming by remember { mutableStateOf(false) }
    ProtectBluemojiUpload(guard, image, name, alt, publishSticker, onCancel)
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
        UploadMessage(stringResource(R.string.bluemoji_upload_notice))
        BluemojiImageChoice(image, enabled = !uploading) { image = it }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            isError = name.isNotEmpty() && alias == null,
            enabled = !uploading,
            singleLine = true,
            label = { Text(stringResource(R.string.bluemoji_upload_shortcode)) },
            supportingText = { UploadMessage(stringResource(R.string.bluemoji_upload_shortcode_hint)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = alt,
            onValueChange = { alt = it },
            enabled = !uploading,
            label = { Text(stringResource(R.string.bluemoji_upload_alt)) },
            modifier = Modifier.fillMaxWidth(),
        )
        BluemojiArtworkOptions(
            allowSticker = allowSticker,
            publishSticker = publishSticker,
            asSticker = asSticker,
            uploading = uploading,
            onInclude = { includeSticker = it },
            onPlacement = { insertSticker = it },
        )
        error?.let { UploadMessage(stringResource(it), color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !uploading && image != null && alias != null && alt.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = { confirming = true },
        ) {
            Text(stringResource(if (uploading) R.string.bluemoji_upload_busy else R.string.bluemoji_upload_submit))
        }
        TextButton(
            enabled = !uploading,
            onClick = { if (guard.mayLeave()) onCancel() },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.bluemoji_upload_cancel))
        }
    }
    if (confirming && alias != null) {
        ConfirmBluemojiPublication(
            alias,
            publishSticker = publishSticker,
            insertSticker = asSticker,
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
                                onPublished(publish(alias, alt, data, publishSticker), asSticker)
                            }
                    } finally {
                        onUploading(false)
                    }
                }
            },
        )
    }
}

// Mirror the alignment with the sheet, but keep punctuation with the language of each message.
@Composable
private fun UploadMessage(
    text: String,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
) {
    Text(
        text = text,
        style = style.copy(textDirection = TextDirection.Content),
        textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left,
        color = color,
    )
}

@Composable
private fun BluemojiArtworkOptions(
    allowSticker: Boolean,
    publishSticker: Boolean,
    asSticker: Boolean,
    uploading: Boolean,
    onInclude: (Boolean) -> Unit,
    onPlacement: (Boolean) -> Unit,
) {
    UploadOption(
        label = stringResource(R.string.bluemoji_upload_full),
        checked = publishSticker,
        enabled = !uploading && !asSticker,
        onChange = onInclude,
    )
    if (allowSticker) {
        UploadOption(
            label = stringResource(R.string.bluemoji_upload_insert),
            checked = asSticker,
            enabled = !uploading,
            onChange = onPlacement,
        )
    } else {
        UploadMessage(
            stringResource(R.string.bluemoji_upload_inline_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun UploadOption(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label)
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
            contentDescription = stringResource(R.string.bluemoji_upload_selected),
            modifier = Modifier.size(96.dp),
        )
    }
    OutlinedButton(
        enabled = enabled,
        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(stringResource(if (image == null) R.string.bluemoji_upload_choose else R.string.bluemoji_upload_change))
    }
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
    publishSticker: Boolean = false,
    insertSticker: Boolean = false,
) {
    val details =
        when {
            insertSticker -> R.string.bluemoji_upload_confirm_sticker
            publishSticker -> R.string.bluemoji_upload_confirm_both
            else -> R.string.bluemoji_upload_confirm_emoji
        }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { UploadMessage(stringResource(R.string.bluemoji_upload_confirm_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UploadMessage(stringResource(details, alias))
                UploadMessage(stringResource(R.string.bluemoji_upload_permission))
            }
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.bluemoji_upload_cancel))
                }
                Button(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.bluemoji_upload_publish))
                }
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
