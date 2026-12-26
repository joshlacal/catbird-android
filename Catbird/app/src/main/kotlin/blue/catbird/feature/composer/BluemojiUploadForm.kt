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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import blue.catbird.data.bluemoji.BluemojiItem
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
internal fun BluemojiUploadForm(
    publish: suspend (String, String, ByteArray, Boolean) -> BluemojiItem,
    uploading: Boolean,
    onUploading: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onPublished: (BluemojiItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var image by remember { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var alt by rememberSaveable { mutableStateOf("") }
    var sticker by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) image = uri
        }

    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("New Bluemoji", style = MaterialTheme.typography.titleLarge)
        Text("Publishing adds this image to your public collection immediately, even if you discard the post.")
        image?.let {
            AsyncImage(model = it, contentDescription = "Selected image", modifier = Modifier.size(96.dp))
        }
        OutlinedButton(
            enabled = !uploading,
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(if (image == null) "Choose image" else "Change image") }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(64) },
            enabled = !uploading,
            singleLine = true,
            label = { Text("Shortcode") },
            supportingText = { Text("Use letters, numbers, dots, underscores or hyphens.") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = alt,
            onValueChange = { alt = it },
            enabled = !uploading,
            label = { Text("Image description") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = sticker, enabled = !uploading, role = Role.Checkbox, onValueChange = { sticker = it }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = sticker, onCheckedChange = null)
            Text("Also make available as a sticker")
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !uploading && image != null && name.isNotBlank() && alt.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = {
                val chosen = image ?: return@Button
                onUploading(true)
                error = null
                scope.launch {
                    try {
                        val data = withContext(Dispatchers.IO) { readImage(resolver, chosen) }
                        onPublished(publish(name, alt, data, sticker))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: IllegalArgumentException) {
                        error = "Check the shortcode and description or choose a smaller image."
                    } catch (_: IllegalStateException) {
                        error = "Check your account permission or choose another shortcode."
                    } catch (_: Exception) {
                        error = "Couldn’t publish Bluemoji. Try again."
                    } finally {
                        onUploading(false)
                    }
                }
            },
        ) { Text(if (uploading) "Publishing…" else "Publish and insert") }
        TextButton(enabled = !uploading, onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Cancel")
        }
    }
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
    return output.toByteArray()
}
