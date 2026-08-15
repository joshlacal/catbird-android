package blue.catbird.ui.media.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.decode.GifDecoder
import coil.request.ImageRequest

@Composable
fun GifImage(
  data: Any?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  maxHeight: Dp = 300.dp,
  showBadge: Boolean = true,
) {
  val context = LocalContext.current

  val gifImageLoader = remember(context) {
    ImageLoader.Builder(context)
      .components { add(GifDecoder.Factory()) }
      .build()
  }

  Box(modifier = modifier) {
    SubcomposeAsyncImage(
      model = ImageRequest.Builder(context)
        .data(data)
        .crossfade(true)
        .build(),
      imageLoader = gifImageLoader,
      contentDescription = contentDescription,
      contentScale = ContentScale.Fit,
      loading = {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 100.dp),
        ) {
          CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
      },
      error = {
        // Fall back to static rendering on error
        coil.compose.AsyncImage(
          model = data,
          contentDescription = contentDescription,
          contentScale = ContentScale.Fit,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .clip(RoundedCornerShape(12.dp)),
        )
      },
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = maxHeight)
        .clip(RoundedCornerShape(12.dp)),
    )

    if (showBadge) {
      Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.7f),
        modifier = Modifier
          .align(Alignment.BottomStart)
          .padding(6.dp),
      ) {
        Text(
          text = "GIF",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.inverseOnSurface,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
      }
    }
  }
}
