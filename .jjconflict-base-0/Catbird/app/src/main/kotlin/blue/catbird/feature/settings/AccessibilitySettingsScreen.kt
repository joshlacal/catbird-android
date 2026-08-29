package blue.catbird.feature.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessibilitySettingsScreen(
    onBack: () -> Unit,
    viewModel: AccessibilitySettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Accessibility") },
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
                SectionHeader("Media")
            }

            // Require alt text before posting
            item {
                ListItem(
                    headlineContent = { Text("Require alt text before posting") },
                    supportingContent = {
                        Text("Warn or block posting images and videos without descriptive alternative text.")
                    },
                    trailingContent = {
                        Switch(
                            checked = uiState.requireAltText,
                            onCheckedChange = { viewModel.setRequireAltText(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            // Display larger alt text badges
            item {
                ListItem(
                    headlineContent = { Text("Display larger alt text badges") },
                    supportingContent = {
                        Text("Enlarge the ALT badge indicator displayed on media items.")
                    },
                    trailingContent = {
                        Switch(
                            checked = uiState.largeAltBadgeEnabled,
                            onCheckedChange = { viewModel.setLargeAltBadgeEnabled(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            item {
                SectionHeader("Haptics")
            }

            // Disable haptic feedback
            item {
                ListItem(
                    headlineContent = { Text("Disable haptic feedback") },
                    supportingContent = {
                        Text("Turn off vibration feedback for likes, reposts, and navigation actions.")
                    },
                    trailingContent = {
                        Switch(
                            checked = uiState.hapticsDisabled,
                            onCheckedChange = { viewModel.setHapticsDisabled(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
