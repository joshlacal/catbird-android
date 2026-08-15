package blue.catbird.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Appearance settings sub-screen.
 *
 * Allows the user to select:
 * - Theme mode (System / Light / Dark)
 * - Text size (Small / Default / Large / Extra Large) with live preview
 */
@Composable
fun AppearanceSettingsScreen(
  onNavigateBack: () -> Unit = {},
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val spacing = CatbirdTheme.spacing
  val elevation = CatbirdTheme.elevation

  SettingsScreenScaffold(
    title = "Appearance",
    onNavigateBack = onNavigateBack,
  ) {
      // -- Theme selector ---------------------------------------------------
      SettingsSection(title = "Theme") {
        ThemeMode.entries.forEach { mode ->
          RadioPreference(
            title = when (mode) {
              ThemeMode.SYSTEM -> "System Default"
              ThemeMode.LIGHT -> "Light"
              ThemeMode.DARK -> "Dark"
            },
            subtitle = when (mode) {
              ThemeMode.SYSTEM -> "Follow your device settings"
              ThemeMode.LIGHT -> "Always use light theme"
              ThemeMode.DARK -> "Always use dark theme"
            },
            selected = uiState.themeMode == mode,
            onClick = { viewModel.onEvent(SettingsEvent.SetTheme(mode)) },
          )
        }
      }

      HorizontalDivider()

      // -- Text size selector -----------------------------------------------
      SettingsSection(title = "Text Size") {
        TextSize.entries.forEach { size ->
          RadioPreference(
            title = size.label,
            selected = uiState.textSize == size,
            onClick = { viewModel.onEvent(SettingsEvent.SetTextSize(size)) },
          )
        }
      }

      HorizontalDivider()

      // -- Preview ----------------------------------------------------------
      SettingsSection(title = "Preview") {
        Surface(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.screenHorizontal),
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          tonalElevation = elevation.level1,
        ) {
          Column(modifier = Modifier.padding(spacing.cardPadding)) {
            Text(
              text = "Preview Text",
              style = MaterialTheme.typography.titleMedium.copy(
                fontSize = MaterialTheme.typography.titleMedium.fontSize * uiState.textSize.scale,
              ),
            )
            Spacer(modifier = Modifier.height(spacing.xSmall))
            Text(
              text = "This is how text will appear at the ${uiState.textSize.label} size setting.",
              style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = MaterialTheme.typography.bodyMedium.fontSize * uiState.textSize.scale,
              ),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
  }
}

@Preview(showBackground = true)
@Composable
private fun AppearanceSettingsPreview() {
  CatbirdTheme {
    SettingsScreenScaffold(title = "Appearance") {
      SettingsSection("Theme") {
        RadioPreference(
          title = "System Default",
          subtitle = "Follow your device settings",
          selected = true,
          onClick = {},
        )
      }
    }
  }
}
