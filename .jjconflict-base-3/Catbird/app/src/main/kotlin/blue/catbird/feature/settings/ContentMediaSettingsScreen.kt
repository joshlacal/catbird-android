package blue.catbird.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.settings.ContentLabelPref

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentMediaSettingsScreen(
    onBack: () -> Unit,
    viewModel: ContentMediaSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Content & Media") },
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
            // -- Master Switch Section ----------------------------------------------------
            item {
                Text(
                    text = "Sensitive Content",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Adult Content") },
                    supportingContent = { Text("Enable viewing of sensitive or mature media") },
                    trailingContent = {
                        Switch(
                            checked = state.adultContentEnabled,
                            onCheckedChange = { viewModel.setAdultContentEnabled(it) }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setAdultContentEnabled(!state.adultContentEnabled) }
                )
            }

            item {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
            }

            // -- Content Label Preferences Section -----------------------------------------
            item {
                Text(
                    text = "Content Filters",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            state.labels.forEach { labelItem ->
                item(key = labelItem.key) {
                    val isRowEnabled = !labelItem.isAdultContent || state.adultContentEnabled
                    val alpha = if (isRowEnabled) 1f else 0.4f
                    ListItem(
                        headlineContent = {
                            Text(
                                text = labelItem.label,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
                            )
                        },
                        supportingContent = if (labelItem.isAdultContent && !state.adultContentEnabled) {
                            {
                                Text(
                                    text = "Requires Adult Content enabled",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                                )
                            }
                        } else null,
                        trailingContent = {
                            SegmentedControl(
                                selectedOption = labelItem.pref,
                                options = ContentLabelPref.entries,
                                onOptionSelected = { pref ->
                                    viewModel.setContentLabelPref(labelItem.key, pref)
                                },
                                enabled = isRowEnabled,
                                modifier = Modifier.width(200.dp)
                            )
                        }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun SegmentedControl(
    selectedOption: ContentLabelPref,
    options: List<ContentLabelPref>,
    onOptionSelected: (ContentLabelPref) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (enabled) 0.6f else 0.2f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selectedOption
            val contentColor = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                isSelected -> MaterialTheme.colorScheme.onPrimary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val backgroundColor = when {
                isSelected && enabled -> MaterialTheme.colorScheme.primary
                isSelected && !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
                else -> Color.Transparent
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(backgroundColor)
                    .clickable(enabled = enabled) { onOptionSelected(option) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor
                )
            }
        }
    }
}
