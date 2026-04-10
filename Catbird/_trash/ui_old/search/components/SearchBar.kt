package blue.catbird.ui.search.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.theme.CatbirdThemePreview

@Composable
fun SearchBar(
  query: String,
  onQueryChanged: (String) -> Unit,
  onSearch: () -> Unit,
  onClear: () -> Unit,
  isActive: Boolean,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val keyboardController = LocalSoftwareKeyboardController.current

  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    AnimatedVisibility(
      visible = isActive,
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      IconButton(onClick = onClear) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ArrowBack,
          contentDescription = "Clear search",
        )
      }
    }

    CatbirdTextField(
      value = query,
      onValueChange = onQueryChanged,
      modifier = Modifier.weight(1f),
      placeholder = {
        Text(
          text = "Search people, posts, and feeds",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      leadingIcon = if (isActive) {
        null
      } else {
        {
          Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      trailingIcon = if (query.isNotEmpty()) {
        {
          IconButton(onClick = { onQueryChanged("") }) {
            Icon(
              imageVector = Icons.Default.Clear,
              contentDescription = "Clear query",
            )
          }
        }
      } else {
        null
      },
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(
        onSearch = {
          onSearch()
          keyboardController?.hide()
        },
      ),
      singleLine = true,
    )
  }
}

@Composable
fun RecentSearchesList(
  searches: List<String>,
  onSearchClick: (String) -> Unit,
  onRemove: (String) -> Unit,
  onClearAll: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (searches.isEmpty()) return

  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
        Text(
          text = "Recent searches",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "Jump back into people, tags, and feeds you searched for recently.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      TextButton(onClick = onClearAll) {
        Text(text = "Clear all")
      }
    }

    searches.forEach { query ->
      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { onSearchClick(query) },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.large, vertical = spacing.medium),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
          Icon(
            imageVector = Icons.Default.History,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Text(
            text = query,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )

          IconButton(onClick = { onRemove(query) }) {
            Icon(
              imageVector = Icons.Default.Clear,
              contentDescription = "Remove recent search",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun SearchBarPreview() {
  CatbirdThemePreview {
    SearchBar(
      query = "",
      onQueryChanged = {},
      onSearch = {},
      onClear = {},
      isActive = false,
    )
  }
}
