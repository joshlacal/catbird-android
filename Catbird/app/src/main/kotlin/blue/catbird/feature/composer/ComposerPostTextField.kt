package blue.catbird.feature.composer

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import blue.catbird.R
import java.util.Locale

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

private const val IMAGE_MIME_PREFIX = "image/"
private const val IMAGE_MIME_WILDCARD = "image/*"
private val SUPPORTED_IMAGE_URI_SCHEMES =
    setOf(
        ContentResolver.SCHEME_CONTENT,
        ContentResolver.SCHEME_FILE,
        ContentResolver.SCHEME_ANDROID_RESOURCE,
    )

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberComposerReceiveContentListener(onPasteImages: (List<Uri>) -> Unit): ReceiveContentListener {
    val latestOnPasteImages by rememberUpdatedState(onPasteImages)
    val contentResolver = LocalContext.current.contentResolver
    return remember(contentResolver) {
        ReceiveContentListener { transferableContent ->
            handleComposerReceiveContent(
                transferableContent = transferableContent,
                contentResolver = contentResolver,
                onPasteImages = { uris -> latestOnPasteImages(uris) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
internal fun handleComposerReceiveContent(
    transferableContent: TransferableContent,
    contentResolver: ContentResolver,
    onPasteImages: (List<Uri>) -> Unit,
): TransferableContent? =
    if (!transferableContent.hasMediaType(MediaType.Image)) {
        transferableContent
    } else {
        val allowUnknownContentUriFallback =
            isUnambiguousImageOnlyContentClip(
                clipData = transferableContent.clipEntry.clipData,
                clipDescription = transferableContent.clipMetadata.clipDescription,
            )
        val imageUris = mutableListOf<Uri>()
        val remaining =
            transferableContent.consume { item ->
                val uri = item.uri
                if (uri != null && isImageContentUri(uri, contentResolver, allowUnknownContentUriFallback)) {
                    imageUris += uri
                    true
                } else {
                    false
                }
            }
        if (imageUris.isNotEmpty()) {
            onPasteImages(imageUris)
        }
        remaining
    }

private fun isImageContentUri(
    uri: Uri,
    contentResolver: ContentResolver,
    allowUnknownContentUriFallback: Boolean,
): Boolean {
    val scheme = uri.scheme?.lowercase(Locale.US)
    return if (scheme == null || scheme !in SUPPORTED_IMAGE_URI_SCHEMES) {
        false
    } else {
        val explicitMimeType =
            resolveContentResolverMimeType(uri, scheme, contentResolver)
                ?: resolveExtensionMimeType(uri)
        when {
            explicitMimeType != null -> explicitMimeType.startsWith(IMAGE_MIME_PREFIX, ignoreCase = true)
            scheme == ContentResolver.SCHEME_CONTENT && allowUnknownContentUriFallback -> true
            else -> false
        }
    }
}

private fun resolveContentResolverMimeType(
    uri: Uri,
    scheme: String,
    contentResolver: ContentResolver,
): String? =
    if (scheme != ContentResolver.SCHEME_CONTENT && scheme != ContentResolver.SCHEME_ANDROID_RESOURCE) {
        null
    } else {
        queryContentResolverType(uri, contentResolver) ?: queryImageStreamType(uri, contentResolver)
    }

private fun queryContentResolverType(
    uri: Uri,
    contentResolver: ContentResolver,
): String? =
    try {
        contentResolver.getType(uri)
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private fun queryImageStreamType(
    uri: Uri,
    contentResolver: ContentResolver,
): String? =
    try {
        contentResolver
            .getStreamTypes(uri, IMAGE_MIME_WILDCARD)
            ?.firstOrNull { it.startsWith(IMAGE_MIME_PREFIX, ignoreCase = true) }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private fun resolveExtensionMimeType(uri: Uri): String? {
    val extension =
        MimeTypeMap
            .getFileExtensionFromUrl(uri.toString())
            .ifBlank { uri.lastPathSegment?.substringAfterLast('.', missingDelimiterValue = "").orEmpty() }
            .lowercase(Locale.US)
    return extension.takeIf { it.isNotBlank() }?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
}

private fun isUnambiguousImageOnlyContentClip(
    clipData: ClipData,
    clipDescription: ClipDescription,
): Boolean {
    val uriItemCount = (0 until clipData.itemCount).count { clipData.getItemAt(it).uri != null }
    return uriItemCount == 1 &&
        (0 until clipDescription.mimeTypeCount).all { index ->
            val mimeType = clipDescription.getMimeType(index)
            mimeType.startsWith(IMAGE_MIME_PREFIX, ignoreCase = true) ||
                mimeType.equals(ClipDescription.MIMETYPE_TEXT_PLAIN, ignoreCase = true) ||
                mimeType.equals(ClipDescription.MIMETYPE_TEXT_HTML, ignoreCase = true)
        }
}
