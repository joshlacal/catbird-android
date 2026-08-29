package blue.catbird.feature.settings.prefs

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowingFeedPrefsScreen(
    onBack: () -> Unit,
    viewModel: FollowingFeedPrefsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Following Feed Preferences") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "These preferences apply specifically to your Following feed. Custom algorithmic feeds control their own content.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            item {
                ListItem(
                    headlineContent = { Text("Show replies") },
                    supportingContent = { Text("Include replies to other users in your feed") },
                    trailingContent = {
                        Switch(
                            checked = uiState.showReplies,
                            onCheckedChange = { viewModel.setShowReplies(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Show reposts") },
                    supportingContent = { Text("Include reposted content from people you follow") },
                    trailingContent = {
                        Switch(
                            checked = uiState.showReposts,
                            onCheckedChange = { viewModel.setShowReposts(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Show quote posts") },
                    supportingContent = { Text("Include posts that quote other posts") },
                    trailingContent = {
                        Switch(
                            checked = uiState.showQuotePosts,
                            onCheckedChange = { viewModel.setShowQuotePosts(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }
        }
    }
}
