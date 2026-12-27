package blue.catbird.feature.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import blue.catbird.R
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerThreadState
import coil3.compose.AsyncImage

@Composable
internal fun PhotoDescriptionDialog(
    thread: ComposerThreadState,
    postId: String,
    imageId: String,
    onSave: (ComposerAction.SetAlt) -> Unit,
    onDismiss: () -> Unit,
) {
    val photo = thread.descriptionPhoto(postId, imageId)
    if (photo == null) {
        LaunchedEffect(postId, imageId) { onDismiss() }
        return
    }
    key(postId, imageId) {
        var text by rememberSaveable { mutableStateOf(photo.image.altText) }
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            BoxWithConstraints(
                modifier = Modifier.safeDrawingPadding().padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val compact = maxHeight < 420.dp || (maxHeight < 520.dp && LocalDensity.current.fontScale > 1.3f)
                Surface(
                    modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(
                            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PhotoDescriptionHeader(photo, compact)
                            OutlinedTextField(
                                value = text,
                                onValueChange = { if (it.length <= 2000 || it.length < text.length) text = it },
                                label = { Text(stringResource(R.string.photo_description_field)) },
                                supportingText = {
                                    Text("${text.length} / 2000", Modifier.fillMaxWidth(), textAlign = TextAlign.End)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                minLines = if (compact) 1 else 3,
                                maxLines = if (compact) 2 else 6,
                            )
                        }
                        PhotoDescriptionActions(onDismiss) {
                            onSave(ComposerAction.SetAlt(postId, imageId, text))
                            onDismiss()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoDescriptionActions(
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val available = maxWidth - gap
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            // Measure Cancel first so a long label can borrow space without crowding out Save.
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.widthIn(min = available / 2, max = available - 48.dp).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(stringResource(R.string.photo_description_cancel))
            }
            Button(
                onClick = onSave,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(stringResource(R.string.photo_description_save))
            }
        }
    }
}

@Composable
private fun PhotoDescriptionHeader(
    photo: DescriptionPhoto,
    compact: Boolean,
) {
    var unavailable by remember(photo.image.uri) { mutableStateOf(false) }
    val title = stringResource(R.string.photo_description_heading, photo.number, photo.count)
    val position = stringResource(R.string.photo_description_title, photo.number, photo.count)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (compact && !unavailable) {
            PhotoDescriptionPreview(photo.image.uri, Modifier.size(64.dp)) { unavailable = true }
        }
        Text(
            text = title,
            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            modifier =
                Modifier.semantics {
                    heading()
                    if (title != position) contentDescription = position
                },
        )
    }
    if (unavailable) {
        Text(
            stringResource(R.string.photo_description_missing),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else if (!compact) {
        PhotoDescriptionPreview(photo.image.uri, Modifier.fillMaxWidth().height(168.dp)) { unavailable = true }
    }
}

@Composable
private fun PhotoDescriptionPreview(
    uri: String,
    modifier: Modifier,
    onError: () -> Unit,
) {
    var ready by remember(uri) { mutableStateOf(false) }
    Box(
        modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = uri,
            contentDescription = if (ready) stringResource(R.string.photo_description_preview) else null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.matchParentSize(),
            onSuccess = { ready = true },
            onError = { onError() },
        )
    }
}
