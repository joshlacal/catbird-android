package blue.catbird.ui.feed.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedImage
import coil.compose.AsyncImage
import coil.request.ImageRequest

/**
 * Adaptive image grid for post embeds.
 *
 * Layout rules:
 * - 1 image → full width
 * - 2 images → side-by-side
 * - 3 images → 1 large left + 2 stacked right
 * - 4 images → 2×2 grid
 */
@Composable
fun ImageGrid(
  images: List<FeedImage>,
  modifier: Modifier = Modifier,
  onImageClick: ((Int) -> Unit)? = null,
) {
  if (images.isEmpty()) return

  val shape = RoundedCornerShape(8.dp)

  when (images.size) {
    1 -> {
      val img = images[0]
      val ratio = img.aspectRatio?.let { (w, h) ->
        if (h > 0) w.toFloat() / h.toFloat() else 16f / 9f
      } ?: (16f / 9f)

      AsyncImage(
        model = imageRequest(img.thumb),
        contentDescription = img.alt.ifBlank { "Post image" },
        modifier = modifier
          .fillMaxWidth()
          .aspectRatio(ratio.coerceIn(0.5f, 3f))
          .clip(shape)
          .then(
            if (onImageClick != null) Modifier.clickable { onImageClick(0) } else Modifier
          ),
        contentScale = ContentScale.Crop,
      )
    }

    2 -> {
      Row(
        modifier = modifier
          .fillMaxWidth()
          .height(200.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        images.forEachIndexed { index, img ->
          AsyncImage(
            model = imageRequest(img.thumb),
            contentDescription = img.alt.ifBlank { "Post image ${index + 1}" },
            modifier = Modifier
              .weight(1f)
              .fillMaxSize()
              .clip(shape)
              .then(
                if (onImageClick != null) Modifier.clickable { onImageClick(index) } else Modifier
              ),
            contentScale = ContentScale.Crop,
          )
        }
      }
    }

    3 -> {
      Row(
        modifier = modifier
          .fillMaxWidth()
          .height(250.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        // Large image on left
        AsyncImage(
          model = imageRequest(images[0].thumb),
          contentDescription = images[0].alt.ifBlank { "Post image 1" },
          modifier = Modifier
            .weight(1f)
            .fillMaxSize()
            .clip(shape)
            .then(
              if (onImageClick != null) Modifier.clickable { onImageClick(0) } else Modifier
            ),
          contentScale = ContentScale.Crop,
        )

        // Two stacked images on right
        Column(
          modifier = Modifier
            .weight(1f)
            .fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          for (i in 1..2) {
            AsyncImage(
              model = imageRequest(images[i].thumb),
              contentDescription = images[i].alt.ifBlank { "Post image ${i + 1}" },
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(shape)
                .then(
                  if (onImageClick != null) Modifier.clickable { onImageClick(i) } else Modifier
                ),
              contentScale = ContentScale.Crop,
            )
          }
        }
      }
    }

    else -> {
      // 4+ images → 2×2 grid (show first 4)
      Column(
        modifier = modifier
          .fillMaxWidth()
          .height(300.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        for (row in 0..1) {
          Row(
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            for (col in 0..1) {
              val index = row * 2 + col
              if (index < images.size) {
                Box(
                  modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                ) {
                  AsyncImage(
                    model = imageRequest(images[index].thumb),
                    contentDescription = images[index].alt.ifBlank { "Post image ${index + 1}" },
                    modifier = Modifier
                      .fillMaxSize()
                      .clip(shape)
                      .then(
                        if (onImageClick != null) Modifier.clickable { onImageClick(index) } else Modifier
                      ),
                    contentScale = ContentScale.Crop,
                  )
                  // Show remaining count on last image
                  if (index == 3 && images.size > 4) {
                    Box(
                      modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .then(
                          if (onImageClick != null) Modifier.clickable { onImageClick(index) } else Modifier
                        ),
                      contentAlignment = Alignment.Center,
                    ) {
                      Text(
                        text = "+${images.size - 4}",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun imageRequest(url: String): ImageRequest {
  return ImageRequest.Builder(LocalContext.current)
    .data(url)
    .crossfade(true)
    .build()
}
