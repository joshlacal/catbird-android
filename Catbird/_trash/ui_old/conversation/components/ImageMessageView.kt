package blue.catbird.ui.conversation.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import blue.catbird.services.mls.MLSImageCache
import blue.catbird.services.mls.MLSImageEmbed
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.request.ImageRequest

private enum class ImageLoadState {
    Loading, Loaded, Expired, Error
}

@Composable
fun ImageMessageView(
    embed: MLSImageEmbed,
    imageCache: MLSImageCache,
    onTap: (Bitmap) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isGif = embed.contentType == "image/gif"

    if (isGif) {
        GifImageView(embed = embed, imageCache = imageCache, modifier = modifier)
    } else {
        StaticImageView(embed = embed, imageCache = imageCache, onTap = onTap, modifier = modifier)
    }
}

@Composable
private fun GifImageView(
    embed: MLSImageEmbed,
    imageCache: MLSImageCache,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var loadState by remember { mutableStateOf(ImageLoadState.Loading) }
    var gifBytes by remember { mutableStateOf<ByteArray?>(null) }

    val aspectRatio = embed.width.toFloat() / embed.height.toFloat().coerceAtLeast(1f)

    LaunchedEffect(embed.blobId) {
        loadState = ImageLoadState.Loading
        val bytes = imageCache.getImageBytes(embed)
        if (bytes != null) {
            gifBytes = bytes
            loadState = ImageLoadState.Loaded
        } else {
            val expired = imageCache.isExpired(embed.blobId)
            loadState = if (expired) ImageLoadState.Expired else ImageLoadState.Error
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 300.dp)
            .clip(RoundedCornerShape(12.dp))
    ) {
        when (loadState) {
            ImageLoadState.Loading -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
            ImageLoadState.Loaded -> {
                gifBytes?.let { bytes ->
                    val gifImageLoader = remember(context) {
                        ImageLoader.Builder(context)
                            .components {
                                add(GifDecoder.Factory())
                            }
                            .build()
                    }

                    Box {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(bytes)
                                .build(),
                            imageLoader = gifImageLoader,
                            contentDescription = embed.altText ?: "GIF",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        // GIF badge
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.7f),
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(6.dp)
                        ) {
                            Text(
                                text = "GIF",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
            ImageLoadState.Expired -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                ) {
                    Icon(
                        imageVector = Icons.Default.HourglassEmpty,
                        contentDescription = "Image expired",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }
            ImageLoadState.Error -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                ) {
                    Icon(
                        imageVector = Icons.Default.BrokenImage,
                        contentDescription = "Failed to load image",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }
        }
    }
}

@Composable
private fun StaticImageView(
    embed: MLSImageEmbed,
    imageCache: MLSImageCache,
    onTap: (Bitmap) -> Unit,
    modifier: Modifier = Modifier
) {
    var loadState by remember { mutableStateOf(ImageLoadState.Loading) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }

    val aspectRatio = embed.width.toFloat() / embed.height.toFloat().coerceAtLeast(1f)

    LaunchedEffect(embed.blobId) {
        loadState = ImageLoadState.Loading
        val result = imageCache.getImage(embed)
        if (result != null) {
            bitmap = result
            loadState = ImageLoadState.Loaded
        } else {
            val expired = imageCache.isExpired(embed.blobId)
            loadState = if (expired) ImageLoadState.Expired else ImageLoadState.Error
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 300.dp)
            .clip(RoundedCornerShape(12.dp))
    ) {
        when (loadState) {
            ImageLoadState.Loading -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }

            ImageLoadState.Loaded -> {
                bitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = embed.altText ?: "Image",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onTap(bmp) }
                    )
                }
            }

            ImageLoadState.Expired -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                ) {
                    Icon(
                        imageVector = Icons.Default.HourglassEmpty,
                        contentDescription = "Image expired",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                    Text(
                        text = "Image no longer available",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }

            ImageLoadState.Error -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                ) {
                    Icon(
                        imageVector = Icons.Default.BrokenImage,
                        contentDescription = "Failed to load image",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }
        }
    }
}
