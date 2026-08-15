package blue.catbird.ui.feed.components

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.QuotePost
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.theme.CatbirdTextStyles

/**
 * Compact card for quoted/embedded posts.
 *
 * Renders a smaller version of a post with author info, text, and
 * optional nested embeds (images only). Handles not-found and
 * blocked states.
 */
@Composable
fun QuotePostCard(
  quotePost: QuotePost,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(8.dp)

  Card(
    modifier = modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    shape = shape,
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
    ),
  ) {
    when {
      quotePost.isNotFound -> {
        Text(
          text = "Post not found",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(12.dp),
        )
      }

      quotePost.isBlocked -> {
        Text(
          text = "Blocked post",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(12.dp),
        )
      }

      else -> {
        Column(modifier = Modifier.padding(12.dp)) {
          // Author row
          Row(modifier = Modifier.fillMaxWidth()) {
            AvatarImage(
              avatarUrl = quotePost.author.avatarUrl,
              displayName = quotePost.author.displayName ?: quotePost.author.handle,
              size = 20.dp,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = quotePost.author.displayName ?: quotePost.author.handle,
              style = CatbirdTextStyles.DisplayName.copy(
                fontSize = CatbirdTextStyles.Handle.fontSize,
              ),
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "@${quotePost.author.handle}",
              style = CatbirdTextStyles.Timestamp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          // Post text
          if (quotePost.text.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = quotePost.text,
              style = CatbirdTextStyles.PostBody,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 4,
              overflow = TextOverflow.Ellipsis,
            )
          }

          // Nested images
          quotePost.embed?.let { embed ->
            if (embed is FeedEmbed.Images) {
              Spacer(modifier = Modifier.height(8.dp))
              ImageGrid(images = embed.images)
            }
          }
        }
      }
    }
  }
}
