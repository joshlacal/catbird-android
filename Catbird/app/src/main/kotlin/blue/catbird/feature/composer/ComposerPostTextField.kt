package blue.catbird.feature.composer

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import blue.catbird.R

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ComposerPostTextField(
    postId: String,
    postText: String,
    isActive: Boolean,
    isLandscape: Boolean,
    pendingCursorSelection: CursorSelectionRequest?,
    onFocus: () -> Unit,
    onTextChange: (String, Int, Int) -> Unit,
    onConsumeCursorSelection: (Long) -> Unit,
    onPasteImages: (List<Uri>) -> Unit,
) {
    val textFieldState =
        key(postId) {
            rememberTextFieldState(
                initialText = postText,
                initialSelection = TextRange(postText.length),
            )
        }
    val latestOnTextChange by rememberUpdatedState(onTextChange)
    val latestOnConsumeCursorSelection by rememberUpdatedState(onConsumeCursorSelection)
    val syncedTextAndSelection =
        remember(postId) {
            mutableStateOf(textFieldState.text.toString() to textFieldState.selection)
        }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() to textFieldState.selection }
            .collect { (text, selection) ->
                if (syncedTextAndSelection.value != (text to selection)) {
                    syncedTextAndSelection.value = text to selection
                    latestOnTextChange(text, selection.start, selection.end)
                }
            }
    }

    LaunchedEffect(postText, pendingCursorSelection) {
        val requestedCursor = pendingCursorSelection?.cursorPosition?.coerceIn(0, postText.length)
        if (textFieldState.text.toString() != postText || requestedCursor != null) {
            val targetSelection = TextRange(requestedCursor ?: postText.length)
            syncedTextAndSelection.value = postText to targetSelection
            textFieldState.edit {
                if (toString() != postText) {
                    replace(0, length, postText)
                }
                selection = targetSelection
            }
            pendingCursorSelection?.let { latestOnConsumeCursorSelection(it.nonce) }
        }
    }

    val receiveContentListener = rememberComposerReceiveContentListener(onPasteImages)

    TextField(
        state = textFieldState,
        textStyle = MaterialTheme.typography.bodyLarge,
        placeholder = {
            Text(
                text = stringResource(R.string.composer_what_s_up),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        },
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = if (isLandscape) 1 else 3),
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        modifier =
            Modifier
                .fillMaxWidth()
                .contentReceiver(receiveContentListener)
                .onFocusChanged { if (it.isFocused && !isActive) onFocus() }
                .testTag("composer_input"),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberComposerReceiveContentListener(onPasteImages: (List<Uri>) -> Unit): ReceiveContentListener {
    val latestOnPasteImages by rememberUpdatedState(onPasteImages)
    return remember {
        ReceiveContentListener { transferableContent ->
            if (!transferableContent.hasMediaType(MediaType.Image)) {
                transferableContent
            } else {
                val imageUris = mutableListOf<Uri>()
                val remaining =
                    transferableContent.consume { item ->
                        val uri = item.uri
                        if (uri != null) {
                            imageUris += uri
                            true
                        } else {
                            false
                        }
                    }
                if (imageUris.isNotEmpty()) {
                    latestOnPasteImages(imageUris)
                }
                remaining
            }
        }
    }
}
