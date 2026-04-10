package blue.catbird.ui.feed.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun ThreadSeparator(
  hiddenCount: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
    shape = MaterialTheme.shapes.medium,
  ) {
    Row(
      modifier = Modifier.padding(
        horizontal = spacing.medium,
        vertical = spacing.small,
      ),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Show $hiddenCount more ${if (hiddenCount == 1) "reply" else "replies"}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
      )
    }
  }
}
