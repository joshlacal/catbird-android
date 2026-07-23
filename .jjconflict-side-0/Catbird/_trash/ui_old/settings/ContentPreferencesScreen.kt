package blue.catbird.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.settings.ContentLabelPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.ThreadSort
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Content preferences sub-screen.
 *
 * - Adult content toggle
 * - Content label preferences per category (Show / Warn / Hide)
 * - Thread sorting preference
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContentPreferencesScreen(
  onNavigateBack: () -> Unit = {},
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val spacing = CatbirdTheme.spacing

  SettingsScreenScaffold(
    title = "Content Preferences",
    onNavigateBack = onNavigateBack,
  ) {
      // -- Adult content ----------------------------------------------------
      SettingsSection(title = "Adult Content") {
        SwitchPreference(
          title = "Enable Adult Content",
          subtitle = "Show content that may not be suitable for all audiences",
          checked = uiState.adultContentEnabled,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetAdultContent(it)) },
          icon = Icons.Default.Settings,
        )
      }

      HorizontalDivider()

      // -- Content label preferences ----------------------------------------
      SettingsSection(title = "Content Labels") {
        Text(
          text = "Choose how to handle each type of labeled content.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.xSmall,
          ),
        )

        SettingsRepository.CONTENT_LABEL_CATEGORIES.forEach { (key, label) ->
          ContentLabelRow(
            label = label,
            selected = uiState.contentLabelPrefs[key] ?: ContentLabelPref.WARN,
            onSelected = { viewModel.onEvent(SettingsEvent.SetContentLabel(key, it)) },
          )
        }
      }

      HorizontalDivider()

      // -- Thread sorting ---------------------------------------------------
      SettingsSection(title = "Thread Sorting") {
        ThreadSort.entries.forEach { sort ->
          RadioPreference(
            title = sort.label,
            selected = uiState.threadSort == sort,
            onClick = { viewModel.onEvent(SettingsEvent.SetThreadSort(sort)) },
          )
        }
      }
  }
}

/**
 * Row for a single content label category with a segmented Show/Warn/Hide selector.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContentLabelRow(
  label: String,
  selected: ContentLabelPref,
  onSelected: (ContentLabelPref) -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(
        horizontal = spacing.screenHorizontal,
        vertical = spacing.small,
      ),
  ) {
    Text(text = label, style = MaterialTheme.typography.bodyLarge)
    Spacer(modifier = Modifier.height(spacing.xSmall))
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(spacing.small),
      verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
    ) {
      ContentLabelPref.entries.forEach { pref ->
        FilterChip(
          selected = selected == pref,
          onClick = { onSelected(pref) },
          label = { Text(pref.label) },
        )
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun ContentPreferencesPreview() {
  CatbirdTheme {
    SettingsScreenScaffold(title = "Content Preferences") {
      SettingsSection("Adult Content") {
        SwitchPreference(
          title = "Enable Adult Content",
          subtitle = "Show content that may not be suitable for all audiences",
          checked = false,
          onCheckedChange = {},
        )
      }
      HorizontalDivider()
      SettingsSection("Content Labels") {
        ContentLabelRow("NSFW Content", ContentLabelPref.WARN) {}
      }
    }
  }
}
