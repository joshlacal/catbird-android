package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import blue.catbird.R
import blue.catbird.domain.model.FeedImage
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.adaptive.rememberResponsiveSingleImageMaxHeight
import blue.catbird.ui.lightbox.LightboxImage
import blue.catbird.ui.lightbox.LightboxRequest
import blue.catbird.ui.lightbox.LocalLightboxController
import blue.catbird.ui.lightbox.lightboxSharedBounds
import blue.catbird.ui.lightbox.lightboxSharedElementKey
import coil3.compose.AsyncImage

@Composable
internal fun GalleryImageStrip(
    images: List<FeedImage>,
    lightboxImages: List<LightboxImage>,
    modifier: Modifier = Modifier,
    sourceKey: String? = null,
) {
    val lightbox = LocalLightboxController.current
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val expanded = currentWindowAdaptiveInfo().windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    val height = rememberResponsiveSingleImageMaxHeight(if (expanded) 300.dp else 200.dp)
    LazyRow(
        modifier = modifier.testTag("gallery_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A post may intentionally include the same image more than once.
        itemsIndexed(images, key = { index, image -> "$index:${image.fullsize}" }) { index, image ->
            val aspect = image.aspectRatio?.let { (width, height) -> width.toFloat() / height } ?: 1f
            val sharedKey = lightboxSharedElementKey(sourceKey, image.fullsize, index)
            Box(
                Modifier
                    .width(height * aspect.coerceIn(2f / 3f, 3f / 2f))
                    .height(height)
                    .lightboxSharedBounds(key = sharedKey, reduceMotion = reduceMotion)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(role = Role.Button) {
                        lightbox.open(LightboxRequest(lightboxImages, index, sourceKey = sourceKey))
                    },
            ) {
                AsyncImage(
                    model = image.thumb,
                    contentDescription = image.alt.ifBlank { stringResource(R.string.gallery_image_position, index + 1, images.size) },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (image.alt.isNotBlank()) {
                    AltBadge(
                        text = image.alt,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    )
                }
            }
        }
    }
}
