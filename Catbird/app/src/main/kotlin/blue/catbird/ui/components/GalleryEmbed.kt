package blue.catbird.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import blue.catbird.domain.model.FeedImage
import coil.compose.AsyncImage
import coil.request.ImageRequest

/** Fixed row height of the 5+ image free-scrolling carousel. */
private val CarouselHeight = 200.dp

/**
 * Renders an `app.bsky.embed.gallery` photo set.
 *
 * Mirrors the official app's count-based layout: 1-4 images delegate to the
 * same grid rendering as the images embed; 5+ images render as a horizontal
 * free-scrolling carousel with a fixed row height, aspect-ratio-driven item
 * widths (clamped to [2/3, 3/2]), and a per-item "n/m" counter badge.
 */
@Composable
fun GalleryEmbed(
    images: List<FeedImage>,
    modifier: Modifier = Modifier,
) {
    if (images.isEmpty()) return
    if (images.size <= 4) {
        // Count parity with the images embed: single image / 2-column grid.
        ImageEmbed(images = images, modifier = modifier)
        return
    }

    val shape = RoundedCornerShape(12.dp)
    val ctx = LocalContext.current
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(images) { index, img ->
            val ratio = (img.aspectRatio?.let { (w, h) -> w.toFloat() / h.toFloat() } ?: 1f)
                .coerceIn(2f / 3f, 3f / 2f)
            // Per-request RGB_565: carousel items are crop-clipped thumbnails — alpha
            // not needed. Same rationale as ImageEmbed in PostCard.kt.
            val request = remember(img.thumb) {
                ImageRequest.Builder(ctx)
                    .data(img.thumb)
                    .bitmapConfig(Bitmap.Config.RGB_565)
                    .build()
            }
            Box(
                modifier = Modifier
                    .height(CarouselHeight)
                    .width(CarouselHeight * ratio)
                    .clip(shape),
            ) {
                AsyncImage(
                    model = request,
                    contentDescription = img.alt.ifBlank { null },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (images.size > 1) {
                    Text(
                        text = "${index + 1}/${images.size}",
                        color = Color.White,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = (-6).dp, y = 6.dp)
                            .background(
                                color = Color.Black.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(8.dp),
                            )
                            .padding(4.dp),
                    )
                }
            }
        }
    }
}
