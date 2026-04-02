package blue.catbird.ui.post.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.PostImage
import coil.compose.AsyncImage
import coil.request.ImageRequest

/**
 * Horizontal row of attached images with add/remove controls.
 */
@Composable
fun ImageAttachmentRow(
  images: List<PostImage>,
  canAddMore: Boolean,
  onAddImage: () -> Unit,
  onRemoveImage: (Int) -> Unit,
  onEditAltText: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    images.forEachIndexed { index, image ->
      ImageAttachmentItem(
        image = image,
        onRemove = { onRemoveImage(index) },
        onEditAltText = { onEditAltText(index) },
      )
    }

    if (canAddMore) {
      AddImageButton(onClick = onAddImage)
    }
  }
}

@Composable
private fun ImageAttachmentItem(
  image: PostImage,
  onRemove: () -> Unit,
  onEditAltText: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .size(80.dp)
      .clip(RoundedCornerShape(8.dp)),
  ) {
    AsyncImage(
      model = ImageRequest.Builder(LocalContext.current)
        .data(image.uri)
        .crossfade(true)
        .build(),
      contentDescription = image.altText.ifBlank { "Attached image" },
      modifier = Modifier
        .matchParentSize()
        .clickable(onClick = onEditAltText),
      contentScale = ContentScale.Crop,
    )

    // Remove button
    IconButton(
      onClick = onRemove,
      modifier = Modifier
        .align(Alignment.TopEnd)
        .size(24.dp)
        .background(
          color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
          shape = CircleShape,
        ),
    ) {
      Icon(
        imageVector = Icons.Default.Close,
        contentDescription = "Remove image",
        modifier = Modifier.size(14.dp),
        tint = MaterialTheme.colorScheme.onSurface,
      )
    }

    // ALT badge
    Surface(
      modifier = Modifier
        .align(Alignment.BottomStart)
        .padding(4.dp)
        .clickable(onClick = onEditAltText),
      shape = RoundedCornerShape(4.dp),
      color = if (image.hasAltText) {
        MaterialTheme.colorScheme.primary
      } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
      },
    ) {
      Text(
        text = "ALT",
        style = MaterialTheme.typography.labelSmall,
        color = if (image.hasAltText) {
          MaterialTheme.colorScheme.onPrimary
        } else {
          MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
      )
    }
  }
}

@Composable
private fun AddImageButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    modifier = modifier.size(80.dp),
    shape = RoundedCornerShape(8.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
  ) {
    Box(contentAlignment = Alignment.Center) {
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
          imageVector = Icons.Default.Add,
          contentDescription = "Add image",
          modifier = Modifier.size(24.dp),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = "Photo",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
