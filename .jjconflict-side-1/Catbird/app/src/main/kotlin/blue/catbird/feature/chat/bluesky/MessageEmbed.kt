package blue.catbird.feature.chat.bluesky

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.BlueskyMessageEmbed
import blue.catbird.ui.components.AvatarImage
import java.util.Date

/**
 * Detects bsky.app post links and extracts the at:// record URI.
 */
object MessageEmbedDetector {
  private val POST_URL = Regex("""https?://(?:www\.)?bsky\.app/profile/([^/]+)/post/([A-Za-z0-9]+)""")

  fun detectPostUri(text: String): String? {
    val match = POST_URL.find(text) ?: return null
    val user = match.groupValues[1]
    val rkey = match.groupValues[2]
    return "at://$user/app.bsky.feed.post/$rkey"
  }
}

data class EmbeddedPostPreview(
  val uri: String,
  val cid: String,
  val authorDid: String,
  val authorHandle: String,
  val authorDisplayName: String?,
  val authorAvatarUrl: String?,
  val text: String,
  val mediaCount: Int,
  val indexedAt: Date,
  val labels: List<String>,
)

/**
 * Preview card shown above the composer when an embed is staged.
 */
@Composable
fun StagedEmbedPreview(
  preview: EmbeddedPostPreview,
  onRemove: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .fillMaxWidth()
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .padding(horizontal = 12.dp, vertical = 8.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      AvatarImage(
        avatarUrl = preview.authorAvatarUrl,
        displayName = preview.authorDisplayName ?: preview.authorHandle,
        size = 36.dp,
      )

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = preview.authorDisplayName ?: "@${preview.authorHandle}",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
        )
        if (preview.text.isNotBlank()) {
          Text(
            text = preview.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (preview.mediaCount > 0) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(top = 2.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Image,
              contentDescription = null,
              modifier = Modifier.size(12.dp),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "${preview.mediaCount} media attachment${if (preview.mediaCount > 1) "s" else ""}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = "Remove attachment",
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

/**
 * Card rendered inside message bubbles for post embeds.
 */
@Composable
fun MessageEmbedCard(
  embed: BlueskyMessageEmbed,
  onPostClick: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  when (embed) {
    is BlueskyMessageEmbed.Post -> {
      Box(
        modifier = modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f))
          .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
          .clickable { onPostClick(embed.uri) }
          .padding(10.dp),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            AvatarImage(
              avatarUrl = embed.authorAvatarUrl,
              displayName = embed.authorDisplayName ?: embed.authorHandle,
              size = 24.dp,
            )
            Column {
              Text(
                text = embed.authorDisplayName ?: "@${embed.authorHandle}",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "@${embed.authorHandle}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
              )
            }
          }

          if (embed.text.isNotBlank()) {
            Text(
              text = embed.text,
              style = MaterialTheme.typography.bodyMedium,
              maxLines = 4,
              overflow = TextOverflow.Ellipsis,
            )
          }

          if (embed.mediaCount > 0) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Icon(
                imageVector = Icons.Default.Image,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = "${embed.mediaCount} media attachment${if (embed.mediaCount > 1) "s" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
        }
      }
    }

    is BlueskyMessageEmbed.NotFound -> {
      StubCard(
        icon = Icons.Default.RemoveCircleOutline,
        text = "Deleted post",
        modifier = modifier,
      )
    }

    is BlueskyMessageEmbed.Blocked -> {
      StubCard(
        icon = Icons.Default.Lock,
        text = "Blocked post",
        modifier = modifier,
      )
    }

    is BlueskyMessageEmbed.Unsupported -> {
      StubCard(
        icon = Icons.Default.RemoveCircleOutline,
        text = "Unsupported attachment",
        modifier = modifier,
      )
    }
  }
}

@Composable
private fun StubCard(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  text: String,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.4f))
      .padding(horizontal = 10.dp, vertical = 8.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
