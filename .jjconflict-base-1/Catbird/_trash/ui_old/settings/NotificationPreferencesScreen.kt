package blue.catbird.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Notification preferences sub-screen.
 *
 * Provides toggles for each notification type:
 * likes, reposts, follows, mentions, replies, quotes, direct messages.
 */
@Composable
fun NotificationPreferencesScreen(
  onNavigateBack: () -> Unit = {},
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  SettingsScreenScaffold(
    title = "Notifications",
    onNavigateBack = onNavigateBack,
  ) {
      SettingsSection(title = "Social") {
        SwitchPreference(
          title = "Likes",
          subtitle = "Notify when someone likes your post",
          checked = uiState.notifyLikes,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNotifyLikes(it)) },
          icon = CatbirdIcons.heart,
        )
        SwitchPreference(
          title = "Reposts",
          subtitle = "Notify when someone reposts your post",
          checked = uiState.notifyReposts,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNotifyReposts(it)) },
          icon = CatbirdIcons.repeat2,
        )
        SwitchPreference(
          title = "Follows",
          subtitle = "Notify when someone follows you",
          checked = uiState.notifyFollows,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNotifyFollows(it)) },
          icon = Icons.Default.PersonAdd,
        )
      }

      HorizontalDivider()

      SettingsSection(title = "Conversations") {
        SwitchPreference(
          title = "Mentions",
          subtitle = "Notify when someone mentions you",
          checked = uiState.notifyMentions,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNotifyMentions(it)) },
          icon = Icons.Default.AlternateEmail,
        )
        SwitchPreference(
          title = "Replies",
          subtitle = "Notify when someone replies to your post",
          checked = uiState.notifyReplies,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNotifyReplies(it)) },
          icon = CatbirdIcons.messageSquare,
        )
        SwitchPreference(
          title = "Quotes",
          subtitle = "Notify when someone quotes your post",
          checked = uiState.notifyQuotes,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNotifyQuotes(it)) },
          icon = Icons.Default.FormatQuote,
        )
      }

      HorizontalDivider()

      SettingsSection(title = "Messages") {
        SwitchPreference(
          title = "Direct Messages",
          subtitle = "Notify when you receive a direct message",
          checked = uiState.notifyDirectMessages,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetNotifyDirectMessages(it)) },
          icon = CatbirdIcons.messageSquare,
        )
      }
  }
}

@Preview(showBackground = true)
@Composable
private fun NotificationPreferencesPreview() {
  CatbirdTheme {
    SettingsScreenScaffold(title = "Notifications") {
      SettingsSection("Social") {
        SwitchPreference("Likes", "Notify when someone likes your post", true, {})
        SwitchPreference("Reposts", "Notify when someone reposts your post", true, {})
        SwitchPreference("Follows", "Notify when someone follows you", true, {})
      }
    }
  }
}
