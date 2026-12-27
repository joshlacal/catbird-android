package blue.catbird.feature.composer

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiItem
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException

@Composable
internal fun BluemojiTile(
    item: BluemojiItem,
    matches: List<BluemojiItem>?,
    allowSticker: Boolean,
    stickers: Boolean,
    imageModel: Any,
    loadPreview: (suspend (BluemojiItem, Boolean) -> ByteArray)?,
    onSelect: (BluemojiItem, Boolean) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val canAttach = allowSticker && item.stickerUrl != null
    // Keep the grid and its loaded pages mounted while reviewing either rendition.
    var preview by remember(item, allowSticker, stickers) { mutableStateOf(false) }
    if (preview && loadPreview != null) {
        BluemojiPreview(
            item = item,
            canAttach = canAttach,
            initialSticker = stickers,
            load = loadPreview,
            onDismiss = { preview = false },
            onConfirm = { asSticker ->
                preview = false
                onSelect(item, asSticker)
            },
        )
    }
    val review = loadPreview != null && (matches != null || canAttach)
    val canPreviewOnHold = loadPreview != null && !review
    val previewLabel = stringResource(R.string.bluemoji_picker_preview)
    val showPreview = {
        focusManager.clearFocus()
        preview = true
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            Modifier
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel =
                        when {
                            review -> previewLabel
                            loadPreview == null -> stringResource(R.string.bluemoji_choose)
                            else -> stringResource(R.string.bluemoji_picker_insert)
                        },
                    onLongClickLabel = if (canPreviewOnHold) previewLabel else null,
                    onLongClick = if (canPreviewOnHold) showPreview else null,
                    onClick = {
                        if (review) {
                            showPreview()
                        } else {
                            focusManager.clearFocus()
                            onSelect(item, stickers)
                        }
                    },
                ).padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AsyncImage(
                model = imageModel,
                contentDescription = item.alt,
                modifier = Modifier.size(56.dp),
            )
            Text(item.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            matches?.let { BluemojiCreator(item, it) }
        }
    }
}

@Composable
private fun BluemojiPreview(
    item: BluemojiItem,
    canAttach: Boolean,
    initialSticker: Boolean,
    load: suspend (BluemojiItem, Boolean) -> ByteArray,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    var sticker by remember(item, canAttach) { mutableStateOf(initialSticker && canAttach) }
    // A sticker is only attachable once the artwork currently on screen has been drawn.
    var artworkShown by remember(item, sticker) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(item.name, style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Ltr))
                key(item, sticker) { PreviewArtwork(item, sticker, load) { artworkShown = true } }
                item.alt?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(
                    stringResource(R.string.bluemoji_picker_creator, item.did),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                )
                if (canAttach) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BluemojiScopeChip(stringResource(R.string.bluemoji_picker_inline), !sticker) { sticker = false }
                        BluemojiScopeChip(stringResource(R.string.bluemoji_picker_sticker), sticker) { sticker = true }
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                        Text(stringResource(R.string.bluemoji_picker_back))
                    }
                    Button(
                        onClick = { onConfirm(sticker) },
                        enabled = !sticker || artworkShown,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(if (sticker) R.string.bluemoji_picker_attach else R.string.bluemoji_picker_insert))
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewArtwork(
    item: BluemojiItem,
    sticker: Boolean,
    load: suspend (BluemojiItem, Boolean) -> ByteArray,
    onShown: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<Result<ByteArray>?>(null, item, sticker, attempt) {
        value = null
        value =
            runCatching { load(item, sticker) }
                .onFailure { if (it is CancellationException || it !is Exception) throw it }
    }
    var decodeFailed by remember(attempt) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = 144.dp), contentAlignment = Alignment.Center) {
        when {
            decodeFailed || result?.isFailure == true ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.bluemoji_picker_unavailable))
                    TextButton(onClick = { attempt++ }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                        Text(stringResource(R.string.bluemoji_picker_retry))
                    }
                }
            result == null -> CircularProgressIndicator()
            else ->
                key(attempt) {
                    AsyncImage(
                        model = result?.getOrNull(),
                        contentDescription = null,
                        onSuccess = { onShown() },
                        onError = { decodeFailed = true },
                        modifier = Modifier.size(144.dp),
                    )
                }
        }
    }
}

@Composable
private fun BluemojiCreator(
    item: BluemojiItem,
    matches: List<BluemojiItem>,
) {
    val creator = stringResource(R.string.bluemoji_picker_creator, item.did)
    val suffix = item.did.takeLast(6)
    val ambiguous = matches.any { it.did != item.did && it.did.endsWith(suffix) }
    Text(
        if (ambiguous) "#${matches.indexOf(item) + 1} …$suffix" else "…$suffix",
        style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clearAndSetSemantics { contentDescription = creator },
    )
}
