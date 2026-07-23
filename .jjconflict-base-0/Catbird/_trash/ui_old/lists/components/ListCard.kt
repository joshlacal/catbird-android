package blue.catbird.ui.lists.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun ListCard(
  list: AppList,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Card(
    modifier = modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
  ) {
    Column(
      modifier = Modifier.padding(spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.medium),
      ) {
        AvatarImage(
          avatarUrl = list.avatarUrl,
          displayName = list.name,
          size = 52.dp,
        )

        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
        ) {
          Text(
            text = list.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "by @${list.creator.handle}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        PurposeBadge(purpose = list.purpose)
      }

      if (!list.description.isNullOrBlank()) {
        Text(
          text = list.description,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ListMetadataChip(text = "${list.memberCount} member${if (list.memberCount != 1) "s" else ""}")
        ListMetadataChip(text = purposeSummary(list.purpose))
      }
    }
  }
}

@Composable
fun PurposeBadge(purpose: ListPurpose, modifier: Modifier = Modifier) {
  val spacing = CatbirdTheme.spacing
  val (text, color) = when (purpose) {
    ListPurpose.CURATE_LIST -> "Curation" to MaterialTheme.colorScheme.primary
    ListPurpose.MOD_LIST -> "Moderation" to MaterialTheme.colorScheme.error
    ListPurpose.REFERENCE_LIST -> "Reference" to MaterialTheme.colorScheme.tertiary
  }

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.large,
    color = color.copy(alpha = 0.14f),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium,
      color = color,
      modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.xSmall),
    )
  }
}

@Composable
private fun ListMetadataChip(text: String) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
  ) {
    Text(
      text = text,
      modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.xSmall),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

private fun purposeSummary(purpose: ListPurpose): String = when (purpose) {
  ListPurpose.CURATE_LIST -> "Shareable"
  ListPurpose.MOD_LIST -> "Private moderation"
  ListPurpose.REFERENCE_LIST -> "Reference"
}
