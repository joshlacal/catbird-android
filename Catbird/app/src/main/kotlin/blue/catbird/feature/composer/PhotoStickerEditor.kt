package blue.catbird.feature.composer

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberPhotoSticker(
    composer: PostComposerViewModel,
    host: PhotoStickerHost = viewModel(),
): (CropTarget) -> Unit {
    host.editor?.let { editor ->
        val catalog = hiltViewModel<BluemojiPickerViewModel>().catalog
        Dialog(
            onDismissRequest = { if (!editor.applying) host.editor = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            PhotoStickerEditor(
                editor = editor,
                search = { catalog.search(it).items },
                load = { catalog.photoSticker(it) },
                apply = { uri, width, height ->
                    val state = composer.uiState.value
                    val action = editor.target.cropAction(state.threadState, uri, width, height)
                    val busy = state.isPosting || state.isSavingDraft
                    if (host.editor !== editor || action == null || busy) {
                        false
                    } else {
                        composer.dispatch(action)
                        true
                    }
                },
                dismiss = { host.editor = null },
            )
        }
    }
    return { target -> host.editor = PhotoStickerSession(target) }
}

@Composable
internal fun PhotoStickerEditor(
    editor: PhotoStickerSession,
    search: suspend (String) -> List<BluemojiItem>,
    load: suspend (BluemojiItem) -> PhotoStickerLayer,
    apply: (Uri, Int, Int) -> Boolean,
    dismiss: () -> Unit,
    thumbnail: (BluemojiItem) -> Any = { it.imageUrl },
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var source by remember(editor) { mutableStateOf<Bitmap?>(null) }
    var error by remember(editor) { mutableStateOf<String?>(null) }
    var working by remember(editor) { mutableStateOf(false) }
    val busy = working || editor.applying
    LaunchedEffect(editor) {
        error = null
        try {
            source = withContext(Dispatchers.IO) { context.contentResolver.decodeComposerPhoto(editor.target.sourceUri.toUri()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Couldn’t open this photo. Cancel and choose another."
        }
    }
    val photo = source
    val layer = editor.layer

    fun runEdit(
        message: String,
        action: suspend () -> Unit,
    ) {
        if (busy) return
        working = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = message
            } finally {
                working = false
            }
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StickerHeader(photo, layer, busy, dismiss) { photo, layer ->
                runEdit("Couldn’t save this photo. Try again.") {
                    if (editor.save(context, photo, layer, apply)) {
                        dismiss()
                    } else {
                        error = "The photo changed or the draft is busy. Cancel and reopen the editor."
                    }
                }
            }
            error?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
            if (photo != null) {
                val panel: @Composable (Modifier) -> Unit = { modifier ->
                    if (layer == null) {
                        PhotoStickerSearch(
                            editor,
                            busy,
                            modifier,
                            thumbnail,
                            onSearch = { query ->
                                runEdit("Couldn’t search Bluemoji. Try again.") { editor.results = search(query) }
                            },
                            onSelect = { item ->
                                runEdit("Couldn’t load this sticker. Try again or choose another.") {
                                    editor.edit(withContext(Dispatchers.IO) { load(item) })
                                }
                            },
                        )
                    } else {
                        PhotoStickerTools(editor, photo, layer, !busy, modifier)
                    }
                }
                StickerLayout(editor, photo, busy, Modifier.weight(1f), panel)
            } else if (error == null) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }
}

@Composable
private fun StickerHeader(
    photo: Bitmap?,
    layer: PhotoStickerLayer?,
    busy: Boolean,
    dismiss: () -> Unit,
    save: (Bitmap, PhotoStickerLayer) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = dismiss, enabled = !busy || layer == null, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.common_cancel))
        }
        if (busy) CircularProgressIndicator()
        Button(
            enabled = photo != null && layer != null && !busy,
            modifier = Modifier.heightIn(min = 48.dp),
            onClick = { if (photo != null && layer != null) save(photo, layer) },
        ) { Text(stringResource(R.string.composer_apply)) }
    }
}

@Composable
private fun StickerLayout(
    editor: PhotoStickerSession,
    photo: Bitmap,
    busy: Boolean,
    modifier: Modifier,
    panel: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier) {
        if (maxWidth > maxHeight && maxWidth >= 560.dp) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhotoStickerPreview(editor, photo, !busy, Modifier.weight(1f).fillMaxSize())
                panel(Modifier.weight(1f).fillMaxSize())
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PhotoStickerPreview(editor, photo, !busy, Modifier.weight(.8f).fillMaxWidth())
                panel(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}
