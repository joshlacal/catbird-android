package blue.catbird.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentMediaSettingsScreen(
    onBack: () -> Unit,
    onSmartFiltersClick: () -> Unit,
    onExternalMediaClick: () -> Unit = {},
    onFollowingFeedPrefsClick: () -> Unit = {},
    onThreadPrefsClick: () -> Unit = {},
    showBackButton: Boolean = true,
    viewModel: ContentMediaSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text(stringResource(R.string.settings_detail_content_and_media), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues),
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
                    headlineContent = { Text(stringResource(R.string.settings_detail_smart_filters)) },
                    supportingContent = { Text(stringResource(R.string.settings_detail_choose_which_posts_to_collapse_or)) },
                    modifier = Modifier.clickable(onClick = onSmartFiltersClick),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_detail_following_feed_preferences)) },
                    supportingContent = { Text(stringResource(R.string.settings_detail_replies_reposts_and_quote_posts_in)) },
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
                    headlineContent = { Text(stringResource(R.string.settings_detail_thread_preferences)) },
                    supportingContent = { Text(stringResource(R.string.settings_detail_sort_order_and_tree_view_for)) },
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
                    headlineContent = { Text(stringResource(R.string.settings_detail_external_media)) },
                    supportingContent = { Text(stringResource(R.string.settings_detail_manage_embed_permissions_for_youtube_spotify)) },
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

            item { HorizontalDivider() }

            // General Media & Browsing Toggles
            item {
                SettingsSectionHeader(
                    title = "Media & Links",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Use in-app browser to open links",
                    description = "Open web links inside Catbird using Chrome Custom Tabs",
                    checked = uiState.useInAppBrowser,
                    onCheckedChange = viewModel::setUseInAppBrowser,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Autoplay videos and GIFs",
                    description = "Play video content automatically as you scroll",
                    checked = uiState.autoplayEnabled,
                    onCheckedChange = viewModel::setAutoplayEnabled,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Enable trending topics",
                    description = "Show trending topics and tags in Search and feeds",
                    checked = uiState.trendingTopicsEnabled,
                    onCheckedChange = viewModel::setTrendingTopicsEnabled,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Show trending videos",
                    description = "Show popular videos in Search and feeds",
                    checked = uiState.trendingVideosEnabled,
                    onCheckedChange = viewModel::setTrendingVideosEnabled,
                )
            }

            item { HorizontalDivider() }

            // Content Filtering (Moderation Labels)
            item {
                SettingsSectionHeader(
                    title = "Content Filtering",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Enable Adult Content",
                    description =
                        if (uiState.adultContentEnabled) {
                            "Adult content is visible. Individual categories can be configured below."
                        } else {
                            "All adult content categories are hidden."
                        },
                    checked = uiState.adultContentEnabled,
                    onCheckedChange = viewModel::setAdultContentEnabled,
                )
            }

            item { HorizontalDivider() }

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
                .selectableGroup()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton) { onOptionSelected(option) }
                        .heightIn(min = 48.dp)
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
