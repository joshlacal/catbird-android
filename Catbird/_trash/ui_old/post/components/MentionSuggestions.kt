package blue.catbird.ui.post.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.post.ProfileSuggestion

/**
 * Dropdown list of mention suggestions shown when typing @.
 */
@Composable
fun MentionSuggestions(
  suggestions: List<ProfileSuggestion>,
  isLoading: Boolean,
  onSelect: (ProfileSuggestion) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (suggestions.isEmpty() && !isLoading) return

  Surface(
    modifier = modifier.fillMaxWidth(),
    shadowElevation = 8.dp,
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Column {
      if (isLoading && suggestions.isEmpty()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          horizontalArrangement = Arrangement.Center,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
      }

      LazyColumn(
        modifier = Modifier.height(
          minOf(suggestions.size * 56, 224).dp
        ),
      ) {
        items(suggestions) { profile ->
          MentionSuggestionItem(
            profile = profile,
            onClick = { onSelect(profile) },
          )
        }
      }
    }
  }
}

@Composable
private fun MentionSuggestionItem(
  profile: ProfileSuggestion,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AvatarImage(
        avatarUrl = profile.avatarUrl,
        displayName = profile.displayName ?: profile.handle,
        size = 36.dp,
      )

      Spacer(modifier = Modifier.width(12.dp))

      Column(modifier = Modifier.weight(1f)) {
        if (!profile.displayName.isNullOrBlank()) {
          Text(
            text = profile.displayName,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = "@${profile.handle}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
