package blue.catbird.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(
    onBack: () -> Unit,
    viewModel: NotificationSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notifications") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            item {
                Text(
                    text = "Notification Preferences",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Likes") },
                    supportingContent = { Text("Notify when someone likes your post") },
                    trailingContent = {
                        Switch(
                            checked = state.notifyLikes,
                            onCheckedChange = { viewModel.setNotifyLikes(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setNotifyLikes(!state.notifyLikes) }
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Reposts") },
                    supportingContent = { Text("Notify when someone reposts your post") },
                    trailingContent = {
                        Switch(
                            checked = state.notifyReposts,
                            onCheckedChange = { viewModel.setNotifyReposts(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setNotifyReposts(!state.notifyReposts) }
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Follows") },
                    supportingContent = { Text("Notify when someone follows you") },
                    trailingContent = {
                        Switch(
                            checked = state.notifyFollows,
                            onCheckedChange = { viewModel.setNotifyFollows(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setNotifyFollows(!state.notifyFollows) }
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Mentions") },
                    supportingContent = { Text("Notify when someone mentions you") },
                    trailingContent = {
                        Switch(
                            checked = state.notifyMentions,
                            onCheckedChange = { viewModel.setNotifyMentions(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setNotifyMentions(!state.notifyMentions) }
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Replies") },
                    supportingContent = { Text("Notify when someone replies to your post") },
                    trailingContent = {
                        Switch(
                            checked = state.notifyReplies,
                            onCheckedChange = { viewModel.setNotifyReplies(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setNotifyReplies(!state.notifyReplies) }
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Quotes") },
                    supportingContent = { Text("Notify when someone quotes your post") },
                    trailingContent = {
                        Switch(
                            checked = state.notifyQuotes,
                            onCheckedChange = { viewModel.setNotifyQuotes(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setNotifyQuotes(!state.notifyQuotes) }
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Chat Messages") },
                    supportingContent = { Text("Notify when you receive a direct message") },
                    trailingContent = {
                        Switch(
                            checked = state.notifyDirectMessages,
                            onCheckedChange = { viewModel.setNotifyDirectMessages(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setNotifyDirectMessages(!state.notifyDirectMessages) }
                )
            }

            item {
                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}
