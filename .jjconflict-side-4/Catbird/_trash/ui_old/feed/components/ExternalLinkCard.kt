package blue.catbird.ui.feed.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ExternalLink
import blue.catbird.ui.theme.CatbirdTextStyles
import coil.compose.AsyncImage
import coil.request.ImageRequest

/**
 * Card for external link embeds (URL previews).
 *
 * Displays a thumbnail, title, description, and domain.
 * Tapping opens the link in an external browser.
 */
@Composable
fun ExternalLinkCard(
  link: ExternalLink,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val shape = RoundedCornerShape(8.dp)

  Card(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape)
      .clickable {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link.uri))
        context.startActivity(intent)
      },
    shape = shape,
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ),
  ) {
    Column {
      // Thumbnail
      link.thumb?.let { thumbUrl ->
        AsyncImage(
          model = ImageRequest.Builder(LocalContext.current)
            .data(thumbUrl)
            .crossfade(true)
            .build(),
          contentDescription = link.title.ifBlank { "Link preview" },
          modifier = Modifier
            .fillMaxWidth()
            .height(180.dp),
          contentScale = ContentScale.Crop,
        )
      }

      // Text content
      Column(modifier = Modifier.padding(12.dp)) {
        // Domain
        val domain = try {
          Uri.parse(link.uri).host?.removePrefix("www.") ?: link.uri
        } catch (_: Exception) {
          link.uri
        }
        Text(
          text = domain,
          style = CatbirdTextStyles.Timestamp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )

        if (link.title.isNotBlank()) {
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = link.title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }

        if (link.description.isNotBlank()) {
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = link.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}
