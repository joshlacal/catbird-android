package blue.catbird.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.theme.expressiveTopAppBarTitleStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentMediaSettingsScreen(
    onBack: () -> Unit,
    onSmartFiltersClick: () -> Unit,
    onExternalMediaClick: () -> Unit = {},
    onFollowingFeedPrefsClick: () -> Unit = {},
    onThreadPrefsClick: () -> Unit = {},
    viewModel: ContentMediaSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Content and Media", style = expressiveTopAppBarTitleStyle()) },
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
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            // Preferences links
            item {
                SettingsSectionHeader(
                    title = "Feed & Thread Preferences",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Smart filters") },
                    supportingContent = { Text("Choose which posts to collapse or hide in Home") },
                    modifier = Modifier.clickable(onClick = onSmartFiltersClick),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text("Following feed preferences") },
                    supportingContent = { Text("Replies, reposts, and quote posts in Following feed") },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.clickable { onFollowingFeedPrefsClick() },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Thread preferences") },
                    supportingContent = { Text("Sort order and tree view for replies") },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.clickable { onThreadPrefsClick() },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("External media") },
                    supportingContent = { Text("Manage embed permissions for YouTube, Spotify, etc.") },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.clickable { onExternalMediaClick() },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // General Media & Browsing Toggles
            item {
                SettingsSectionHeader(
                    title = "Media & Links",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Use in-app browser to open links") },
                    supportingContent = { Text("Open web links inside Catbird using Chrome Custom Tabs") },
                    trailingContent = {
                        Switch(
                            checked = uiState.useInAppBrowser,
                            onCheckedChange = { viewModel.setUseInAppBrowser(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Autoplay videos and GIFs") },
                    supportingContent = { Text("Play video content automatically as you scroll") },
                    trailingContent = {
                        Switch(
                            checked = uiState.autoplayEnabled,
                            onCheckedChange = { viewModel.setAutoplayEnabled(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Enable trending topics") },
                    supportingContent = { Text("Show trending topics and tags in search") },
                    trailingContent = {
                        Switch(
                            checked = uiState.trendingTopicsEnabled,
                            onCheckedChange = { viewModel.setTrendingTopicsEnabled(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            // No trending-videos surface renders yet (FeedPageList draws no interstitial for
            // TRENDING_VIDEOS), so the switch would control nothing. Shown once one exists.
            if (TRENDING_VIDEOS_SURFACE_AVAILABLE) {
                item {
                    ListItem(
                        headlineContent = { Text("Enable trending videos") },
                        supportingContent = { Text("Show popular videos in your Discover feed") },
                        trailingContent = {
                            Switch(
                                checked = uiState.trendingVideosEnabled,
                                onCheckedChange = { viewModel.setTrendingVideosEnabled(it) },
                                modifier = Modifier.semantics { role = Role.Switch },
                            )
                        },
                    )
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Content Filtering (Moderation Labels)
            item {
                SettingsSectionHeader(
                    title = "Content Filtering",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Enable Adult Content") },
                    supportingContent = {
                        Text(
                            text =
                                if (uiState.adultContentEnabled) {
                                    "Adult content is visible. Individual categories can be configured below."
                                } else {
                                    "All adult content categories are hidden."
                                },
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = uiState.adultContentEnabled,
                            onCheckedChange = { viewModel.setAdultContentEnabled(it) },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            item {
                SettingsSectionHeader(
                    title = "Content Labels",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            items(
                count = uiState.labels.size,
                key = { uiState.labels[it].key },
            ) { index ->
                val item = uiState.labels[index]
                val isCategoryEnabled = !item.isAdultContent || uiState.adultContentEnabled

                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color =
                            if (isCategoryEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = 0.38f,
                                )
                            },
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    SegmentedControl(
                        selectedOption = item.pref,
                        options = listOf(LabelPreference.IGNORE, LabelPreference.WARN, LabelPreference.HIDE),
                        onOptionSelected = { pref -> viewModel.setContentLabelPref(item.key, pref) },
                        enabled = isCategoryEnabled,
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentedControl(
    selectedOption: LabelPreference,
    options: List<LabelPreference>,
    onOptionSelected: (LabelPreference) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val labels =
        mapOf(
            LabelPreference.IGNORE to "Show",
            LabelPreference.WARN to "Warn",
            LabelPreference.HIDE to "Hide",
        )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            val isSelected = selectedOption == option
            val backgroundColor =
                if (isSelected) {
                    if (enabled) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                } else {
                    Color.Transparent
                }
            val contentColor =
                if (isSelected) {
                    if (enabled) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    }
                } else {
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    }
                }

            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(backgroundColor)
                        .clickable(enabled = enabled) { onOptionSelected(option) }
                        .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labels[option] ?: option.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = contentColor,
                )
            }
        }
    }
}

/** Flip when a Discover trending-videos module reads `trendingVideosDisabled`. */
internal const val TRENDING_VIDEOS_SURFACE_AVAILABLE = false
