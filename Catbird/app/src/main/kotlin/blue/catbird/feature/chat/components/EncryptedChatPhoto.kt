package blue.catbird.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import blue.catbird.R
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.ui.adaptive.ConfigureDialogWindowForEdgeToEdge
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable

internal class EncryptedChatPhoto(
    val bytes: ByteArray,
    val description: String,
)

private sealed interface PhotoLoad {
    data object Loading : PhotoLoad

    data object Failed : PhotoLoad

    class Ready(
        val bytes: ByteArray,
    ) : PhotoLoad
}

@Composable
private fun privatePhotoRequest(bytes: ByteArray): ImageRequest {
    val context = LocalContext.current
    return remember(context, bytes) {
        // The MLS media cache already scopes decrypted bytes by DID, key, IV and digest.
        ImageRequest
            .Builder(context)
            .data(bytes)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .build()
    }
}

@Composable
internal fun DecryptedImageBubble(
    embed: MLSImageEmbedData,
    caption: String,
    captionColor: Color,
    onImageClick: (EncryptedChatPhoto) -> Unit,
    loadImageBytes: suspend (MLSImageEmbedData) -> ByteArray,
    modifier: Modifier = Modifier,
) {
    var attempt by remember(embed) { mutableIntStateOf(0) }
    var load by remember(embed, attempt) { mutableStateOf<PhotoLoad>(PhotoLoad.Loading) }
    LaunchedEffect(embed, attempt) {
        // FFI, transport and decryption errors all leave this attachment available for an explicit retry.
        @Suppress("TooGenericExceptionCaught")
        load =
            try {
                PhotoLoad.Ready(loadImageBytes(embed))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                PhotoLoad.Failed
            }
    }
    val aspect = if (embed.width > 0 && embed.height > 0) (embed.width.toFloat() / embed.height).coerceIn(0.5f, 2.5f) else 1f
    Column(modifier = modifier) {
        Box(
            modifier =
                Modifier
                    .sizeIn(maxWidth = 260.dp, maxHeight = 360.dp)
                    .aspectRatio(aspect)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            when (val current = load) {
                PhotoLoad.Loading -> CircularWavyProgressIndicator(modifier = Modifier.size(40.dp))
                PhotoLoad.Failed ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.secure_photo_unavailable), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.secure_photo_retry)) }
                    }
                is PhotoLoad.Ready -> {
                    val description = embed.altText?.takeIf { it.isNotBlank() } ?: stringResource(R.string.secure_photo_description)
                    var decoded by remember(current) { mutableStateOf(false) }
                    AsyncImage(
                        model = privatePhotoRequest(current.bytes),
                        contentDescription = description,
                        contentScale = ContentScale.Crop,
                        onSuccess = { decoded = true },
                        onError = { load = PhotoLoad.Failed },
                        modifier =
                            Modifier.fillMaxSize().clickable(enabled = decoded, role = Role.Button) {
                                onImageClick(EncryptedChatPhoto(current.bytes, description))
                            },
                    )
                }
            }
        }
        if (caption.isNotEmpty()) {
            Text(
                caption,
                Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                color = captionColor,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
internal fun EncryptedChatPhotoViewer(
    photo: EncryptedChatPhoto,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ConfigureDialogWindowForEdgeToEdge()
        val zoom = rememberZoomableState()
        val scope = rememberCoroutineScope()
        val zoomed = (zoom.zoomFraction ?: 0f) > 0f
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(
                model = privatePhotoRequest(photo.bytes),
                contentDescription = photo.description,
                contentScale = ContentScale.Fit,
                onSuccess = { image ->
                    zoom.setContentLocation(ZoomableContentLocation.scaledToFitAndCenterAligned(image.painter.intrinsicSize))
                },
                modifier = Modifier.fillMaxSize().zoomable(zoom),
            )
            Row(
                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalIconButton(
                    onClick = { scope.launch { if (zoomed) zoom.resetZoom() else zoom.zoomBy(2f) } },
                    modifier = Modifier.size(48.dp),
                    enabled = zoom.zoomFraction != null,
                ) {
                    Icon(
                        if (zoomed) Icons.Default.ZoomOut else Icons.Default.ZoomIn,
                        stringResource(if (zoomed) R.string.secure_photo_reset else R.string.secure_photo_zoom),
                    )
                }
                FilledTonalIconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.secure_photo_close))
                }
            }
        }
    }
}
