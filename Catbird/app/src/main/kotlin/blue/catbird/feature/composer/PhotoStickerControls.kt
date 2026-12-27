package blue.catbird.feature.composer

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiItem
import coil3.compose.AsyncImage
import kotlin.math.roundToInt

@Composable
internal fun PhotoStickerPreview(
    editor: PhotoStickerSession,
    photo: Bitmap,
    enabled: Boolean,
    modifier: Modifier,
) {
    val layer = editor.layer
    Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(
                Modifier
                    .aspectRatio(photo.width.toFloat() / photo.height)
                    .testTag("sticker-photo")
                    .semantics {
                        contentDescription = layer?.label ?: "Original photo"
                        if (layer != null) {
                            stateDescription = "Position ${(layer.x * 100).roundToInt()}% across, ${(layer.y * 100).roundToInt()}% down. " +
                                "Size ${(layer.scale * 100).roundToInt()}%. Rotation ${layer.turns * 90} degrees."
                        }
                    }.pointerInput(layer?.bitmap, enabled) {
                        if (!enabled || layer == null) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown()
                            var checkpoint = true
                            do {
                                val event = awaitPointerEvent()
                                val current = editor.layer
                                if (current == null || size.width == 0 || size.height == 0) break
                                val pan = event.calculatePan()
                                val next = current.transform(photo, pan.x / size.width, pan.y / size.height, event.calculateZoom())
                                if (next != current) {
                                    editor.edit(next, checkpoint)
                                    checkpoint = false
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
            ) {
                val canvas = drawContext.canvas.nativeCanvas
                canvas.drawBitmap(photo, null, RectF(0f, 0f, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
                layer?.draw(canvas, size.width, size.height)
            }
        }
    }
}

@Composable
private fun StickerAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    action: () -> Unit,
) {
    FilledTonalIconButton(onClick = action, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(icon, contentDescription = label)
    }
}

@Composable
internal fun PhotoStickerTools(
    editor: PhotoStickerSession,
    photo: Bitmap,
    layer: PhotoStickerLayer,
    enabled: Boolean,
    modifier: Modifier,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StickerAction("Move sticker left", Icons.Default.ArrowBack, enabled) { editor.edit(layer.transform(photo, dx = -.05f)) }
            StickerAction("Move sticker up", Icons.Default.ArrowUpward, enabled) { editor.edit(layer.transform(photo, dy = -.05f)) }
            StickerAction("Move sticker down", Icons.Default.ArrowDownward, enabled) { editor.edit(layer.transform(photo, dy = .05f)) }
            StickerAction("Move sticker right", Icons.Default.ArrowForward, enabled) { editor.edit(layer.transform(photo, dx = .05f)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StickerAction("Shrink sticker", Icons.Default.ZoomOut, enabled && layer.scale > .1f) {
                editor.edit(layer.transform(photo, zoom = .8f))
            }
            StickerAction("Enlarge sticker", Icons.Default.ZoomIn, enabled && layer.scale < 1f) {
                editor.edit(layer.transform(photo, zoom = 1.25f))
            }
            StickerAction("Rotate sticker clockwise", Icons.Default.RotateRight, enabled) {
                editor.edit(layer.transform(photo, rotate = true))
            }
            StickerAction("Undo", Icons.AutoMirrored.Filled.Undo, enabled && editor.canUndo, editor::undo)
            StickerAction("Remove sticker", Icons.Default.DeleteOutline, enabled) { editor.edit(null) }
        }
        Text(stringResource(R.string.composer_drag_or_pinch_size, (layer.scale * 100).roundToInt()))
        Text(stringResource(R.string.composer_apply_saves_a_copy_review_the), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun PhotoStickerSearch(
    editor: PhotoStickerSession,
    busy: Boolean,
    modifier: Modifier,
    thumbnail: (BluemojiItem) -> Any,
    onSearch: (String) -> Unit,
    onSelect: (BluemojiItem) -> Unit,
) {
    val focus = LocalFocusManager.current
    val query = editor.query.trim()

    fun submit() {
        if (query.isNotEmpty() && !busy) {
            focus.clearFocus()
            onSearch(query)
        }
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = editor.query,
                    onValueChange = {
                        editor.query = it.take(100)
                        editor.results = null
                    },
                    modifier = Modifier.weight(1f).testTag("photo-sticker-query"),
                    label = { Text(stringResource(R.string.composer_bluemoji)) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                )
                StickerAction("Search Bluemoji", Icons.Default.Search, !busy && query.isNotEmpty(), ::submit)
            }
        }
        if (editor.canUndo) {
            item { StickerAction("Undo", Icons.AutoMirrored.Filled.Undo, !busy, editor::undo) }
        }
        val results = editor.results
        if (results == null) {
            item { Text(stringResource(R.string.composer_search_moji_blue_for_a_sticker)) }
        } else if (results.isEmpty()) {
            item { Text(stringResource(R.string.composer_no_stickers_found_try_another_name)) }
        } else {
            items(results, key = { it.uri }) { item ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = !busy, role = Role.Button) { onSelect(item) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(thumbnail(item), contentDescription = null, modifier = Modifier.size(48.dp))
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text(item.name, style = MaterialTheme.typography.titleMedium)
                        item.alt?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        if (results.count { it.name == item.name } > 1) {
                            Text(item.did, style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr))
                        }
                    }
                }
            }
        }
    }
}
