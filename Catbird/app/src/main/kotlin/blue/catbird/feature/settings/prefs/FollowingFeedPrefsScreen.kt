package blue.catbird.feature.settings.prefs

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.settings.SettingsSwitchRow
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.insets.CatbirdWindowInsets

private val ReplyLikeThresholdOptions: List<Pair<Long?, String>> =
    listOf(
        null to "Off",
        2L to "2+",
        5L to "5+",
        10L to "10+",
        25L to "25+",
    )

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FollowingFeedPrefsScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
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
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.settings_detail_following_feed_preferences_2),
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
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
            item {
                Card(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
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
                            stringResource(R.string.settings_detail_these_preferences_apply_specifically_to_your),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                SettingsSwitchRow(
                    title = "Show replies",
                    description = "Include replies to other users in your feed",
                    checked = uiState.showReplies,
                    onCheckedChange = { viewModel.setShowReplies(it) },
                )
            }

            if (uiState.showReplies) {
                item {
                    NestedReplyFiltersCard(
                        hideRepliesByUnfollowed = uiState.hideRepliesByUnfollowed,
                        hideRepliesByLikeCount = uiState.hideRepliesByLikeCount,
                        onHideRepliesByUnfollowedChange = { viewModel.setHideRepliesByUnfollowed(it) },
                        onHideRepliesByLikeCountChange = { viewModel.setHideRepliesByLikeCount(it) },
                    )
                }
            }

            item {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Show reposts",
                    description = "Include reposted content from people you follow",
                    checked = uiState.showReposts,
                    onCheckedChange = { viewModel.setShowReposts(it) },
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Show quote posts",
                    description = "Include posts that quote other posts",
                    checked = uiState.showQuotePosts,
                    onCheckedChange = { viewModel.setShowQuotePosts(it) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NestedReplyFiltersCard(
    hideRepliesByUnfollowed: Boolean,
    hideRepliesByLikeCount: Long?,
    onHideRepliesByUnfollowedChange: (Boolean) -> Unit,
    onHideRepliesByLikeCountChange: (Long?) -> Unit,
) {
    val activeThreshold = hideRepliesByLikeCount?.takeIf { it > 0L }

    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 32.dp, end = 16.dp, bottom = 4.dp),
        shape = RoundedCornerShape(12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSwitchRow(
                title = "Followed users only",
                description = "Only show replies between people you follow",
                checked = hideRepliesByUnfollowed,
                onCheckedChange = onHideRepliesByUnfollowedChange,
                containerColor = Color.Transparent,
            )

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_detail_min_likes_on_replies),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_detail_min_likes_on_replies_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReplyLikeThresholdOptions.forEach { (threshold, label) ->
                        val selected = activeThreshold == threshold
                        FilterChip(
                            selected = selected,
                            onClick = { onHideRepliesByLikeCountChange(threshold) },
                            label = { Text(label) },
                            shape = CircleShape,
                            leadingIcon =
                                if (selected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                                        )
                                    }
                                } else {
                                    null
                                },
                        )
                    }
                }
            }
        }
    }
}
