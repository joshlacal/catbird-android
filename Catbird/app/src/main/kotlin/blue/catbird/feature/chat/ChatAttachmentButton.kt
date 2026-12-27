package blue.catbird.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPage
import blue.catbird.feature.composer.BluemojiPickerContent
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChatAttachmentButton(
    enabled: Boolean,
    onPhoto: () -> Unit,
    bluemojiSheet: @Composable (dismiss: () -> Unit) -> Unit,
) {
    var menu by remember(enabled) { mutableStateOf(false) }
    var picker by remember(enabled) { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { menu = true },
            enabled = enabled,
            modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
        ) {
            Icon(Icons.Default.AttachFile, contentDescription = stringResource(R.string.chat_attach))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_attach_photo)) },
                leadingIcon = { Icon(Icons.Outlined.Image, contentDescription = null) },
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    menu = false
                    onPhoto()
                },
            )
            Spacer(Modifier.height(8.dp))
            DropdownMenuItem(
                text = { Text(stringResource(R.string.bluemoji_title)) },
                leadingIcon = { Icon(Icons.Outlined.Mood, contentDescription = null) },
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    menu = false
                    picker = true
                },
            )
        }
    }
    if (picker) bluemojiSheet { picker = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatBluemojiSheet(
    ownerDid: String,
    search: suspend (String, String?, String?) -> BluemojiPage,
    imageData: suspend (BluemojiItem, Boolean) -> ByteArray,
    onReview: (ChatPhotoSelection.Bluemoji) -> Unit,
    onDismiss: () -> Unit,
    imageModel: (BluemojiItem) -> Any = { it.imageUrl },
) {
    val browseState = key(ownerDid) { rememberSaveableStateHolder() }
    var item by remember(ownerDid) { mutableStateOf<BluemojiItem?>(null) }
    var failed by remember(ownerDid) { mutableStateOf(false) }
    LaunchedEffect(ownerDid, item) {
        val selected = item ?: return@LaunchedEffect
        val prepared =
            try {
                withContext(Dispatchers.IO) {
                    val bytes = imageData(selected, selected.stickerUrl != null)
                    prepareChatBluemoji(ownerDid, selected, bytes)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                item = null
                return@LaunchedEffect
            }
        onReview(prepared)
        onDismiss()
    }
    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { BottomSheetDefaults.DragHandle(width = 48.dp) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        if (item == null) {
            if (failed) {
                Text(
                    stringResource(R.string.chat_bluemoji_load_error),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            // A chat attachment can only read from the catalog, never publish.
            browseState.SaveableStateProvider("browse") {
                BluemojiPickerContent(
                    did = ownerDid,
                    allowSticker = false,
                    search = search,
                    onSelect = { selected, _ ->
                        failed = false
                        item = selected
                    },
                    onDismiss = onDismiss,
                    onAdd = null,
                    imageModel = imageModel,
                )
            }
        } else {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.chat_bluemoji_preparing))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.bluemoji_cancel))
                }
            }
        }
    }
}
