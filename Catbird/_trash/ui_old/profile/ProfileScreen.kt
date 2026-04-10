package blue.catbird.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.FeedPost
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.feed.components.FeedPostCard
import blue.catbird.ui.profile.components.ProfileActionButtons
import blue.catbird.ui.profile.components.ProfileHeader
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Full profile screen with banner, avatar, bio, stats, action buttons,
 * tabbed author feed, and (for own profile) MLS device info.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onNavigateToSettings: () -> Unit = {},
    onNavigateToEditProfile: () -> Unit = {},
    onNavigateToFollowers: (String) -> Unit = {},
    onNavigateToFollowing: (String) -> Unit = {},
    onNavigateToMessage: (String) -> Unit = {},
    onNavigateToProfile: (String) -> Unit = {},
    onNavigateToLists: () -> Unit = {},
    onNavigateBack: (() -> Unit)? = null,
    onLogout: () -> Unit = {},
    userDid: String? = null,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()

    LaunchedEffect(userDid) {
        viewModel.setUserDid(userDid)
    }

    val topBarTitle = when (val state = uiState) {
        is ProfileUiState.Success -> state.profile.displayName ?: state.profile.handle
        else -> "Profile"
    }

    CatbirdScreenScaffold(
        title = topBarTitle,
        onNavigateBack = onNavigateBack,
        centerAlignedTopBar = false,
        actions = {
            val successState = uiState as? ProfileUiState.Success
            if (successState?.isOwnProfile == true) {
                IconButton(onClick = onNavigateToEditProfile) {
                    Icon(Icons.Default.Edit, "Edit profile")
                }
                IconButton(onClick = onNavigateToSettings) {
                    Icon(Icons.Default.Settings, "Settings")
                }
            }
        },
    ) {
        when (val state = uiState) {
            is ProfileUiState.Loading -> {
                LoadingView(message = "Loading profile…")
            }
            is ProfileUiState.Error -> {
                ErrorContent(
                    message = state.message,
                    onRetry = { viewModel.onEvent(ProfileUiEvent.LoadProfile) },
                )
            }
            is ProfileUiState.Success -> {
                ProfileSuccessContent(
                    state = state,
                    onEvent = viewModel::onEvent,
                    onFollowersClick = { onNavigateToFollowers(state.profile.did) },
                    onFollowingClick = { onNavigateToFollowing(state.profile.did) },
                    onMessageClick = { onNavigateToMessage(state.profile.did) },
                    onShareClick = { /* TODO: share intent */ },
                    onPostClick = { /* TODO: navigate to post detail */ },
                    onAuthorClick = onNavigateToProfile,
                    onListsClick = onNavigateToLists,
                    onLogout = onLogout,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun ProfileSuccessContent(
    state: ProfileUiState.Success,
    onEvent: (ProfileUiEvent) -> Unit,
    onFollowersClick: () -> Unit,
    onFollowingClick: () -> Unit,
    onMessageClick: () -> Unit,
    onShareClick: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onListsClick: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val spacing = CatbirdTheme.spacing

    // Pagination trigger
    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItems = listState.layoutInfo.totalItemsCount
            lastVisible >= totalItems - 5 && state.feedHasMore && !state.isFeedLoading
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onEvent(ProfileUiEvent.LoadMoreFeed)
    }

    PullToRefreshContainer(
        isRefreshing = state.isRefreshing,
        onRefresh = { onEvent(ProfileUiEvent.RefreshProfile) },
        modifier = modifier,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = spacing.large),
        ) {
            // Profile header
            item(key = "header") {
                ProfileHeader(
                    profile = state.profile,
                    isOwnProfile = state.isOwnProfile,
                    onFollowersClick = onFollowersClick,
                    onFollowingClick = onFollowingClick,
                )
            }

            // Action buttons (for other users)
            if (!state.isOwnProfile) {
                item(key = "actions") {
                    ProfileActionButtons(
                        isFollowing = state.profile.isFollowing,
                        isMuted = state.profile.isMuted,
                        isBlocked = state.profile.isBlocked,
                        did = state.profile.did,
                        onFollowToggle = { onEvent(ProfileUiEvent.ToggleFollow) },
                        onMessage = onMessageClick,
                        onMuteToggle = { onEvent(ProfileUiEvent.ToggleMute) },
                        onBlockToggle = { onEvent(ProfileUiEvent.ToggleBlock) },
                        onShare = onShareClick,
                        modifier = Modifier.padding(horizontal = spacing.large),
                    )
                }
            }

            // Feed tab row
            item(key = "tabs") {
                Spacer(modifier = Modifier.height(spacing.large))
                FeedTabRow(
                    selectedTab = state.selectedTab,
                    onTabSelected = { onEvent(ProfileUiEvent.SelectTab(it)) },
                )
            }

            // Feed posts
            if (state.feedPosts.isEmpty() && !state.isFeedLoading) {
                item(key = "empty_feed") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No posts yet",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            items(items = state.feedPosts, key = { it.uri }) { post ->
                FeedPostItem(
                    post = post,
                    onPostClick = { onPostClick(post.uri) },
                    onAuthorClick = { onAuthorClick(post.author.did) },
                )
            }

            // Feed loading indicator
            if (state.isFeedLoading) {
                item(key = "feed_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.large),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }
            }

            // MLS sections (own profile only)
            if (state.isOwnProfile) {
                item(key = "mls_divider") {
                    HorizontalDivider(modifier = Modifier.padding(vertical = spacing.large))
                }

                state.deviceInfo?.let { deviceInfo ->
                    item(key = "device_info") {
                        DeviceInfoSection(deviceInfo = deviceInfo)
                        Spacer(modifier = Modifier.height(spacing.large))
                    }
                }

                state.keyPackageStats?.let { stats ->
                    item(key = "kp_stats") {
                        KeyPackageStatsSection(
                            stats = stats,
                            onRefresh = { onEvent(ProfileUiEvent.RefreshKeyPackages) },
                            onReplenish = { onEvent(ProfileUiEvent.ReplenishKeyPackages) },
                            onRecover = { onEvent(ProfileUiEvent.RecoverFromDesync) },
                        )
                        Spacer(modifier = Modifier.height(spacing.large))
                    }
                }

                item(key = "actions_section") {
                    ActionsSection(
                        onSettings = { onEvent(ProfileUiEvent.NavigateToSettings) },
                        onLists = onListsClick,
                        onLogout = onLogout,
                    )
                    Spacer(modifier = Modifier.height(spacing.large))
                }
            }

            // Bottom spacer for navigation bar
            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(80.dp))
            }
        }
    }
}

// ── Feed tab row ─────────────────────────────────────────────────────────

@Composable
private fun FeedTabRow(
    selectedTab: FeedTab,
    onTabSelected: (FeedTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.large),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        PrimaryTabRow(
            selectedTabIndex = FeedTab.entries.indexOf(selectedTab),
            modifier = Modifier.fillMaxWidth(),
            containerColor = Color.Transparent,
            divider = {},
        ) {
            FeedTab.entries.forEach { tab ->
                Tab(
                    selected = tab == selectedTab,
                    onClick = { onTabSelected(tab) },
                    text = {
                        Text(
                            text = tab.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}

// ── Feed post item ───────────────────────────────────────────────────────

@Composable
private fun FeedPostItem(
    post: FeedPost,
    onPostClick: () -> Unit,
    onAuthorClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FeedPostCard(
        post = post,
        onPostClick = onPostClick,
        onAuthorClick = onAuthorClick,
        onReply = {},
        onRepost = {},
        onLike = {},
        onShare = {},
        modifier = modifier,
    )
}

// ── Error content ────────────────────────────────────────────────────────

@Composable
private fun ErrorContent(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
            CatbirdButton(
                text = "Retry",
                onClick = onRetry,
            )
        }
    }
}

// ── MLS / Own-profile sections (preserved from original) ─────────────────

@Composable
private fun DeviceInfoSection(deviceInfo: DeviceInfoUiState) {
    val spacing = CatbirdTheme.spacing

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.large),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.cardPadding),
        ) {
            Text(
                text = "MLS Device Information",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(spacing.large))
            InfoRow(label = "Device Name", value = deviceInfo.deviceName, icon = Icons.Default.Phone)
            InfoRow(label = "Device ID", value = deviceInfo.shortDeviceId, icon = Icons.Default.Info)
            InfoRow(label = "MLS DID", value = deviceInfo.shortMlsDid, icon = Icons.Default.AccountCircle)
            InfoRow(label = "Registered", value = deviceInfo.registeredAtFormatted, icon = Icons.Default.DateRange)
        }
    }
}

@Composable
private fun KeyPackageStatsSection(
    stats: KeyPackageStatsUiState,
    onRefresh: () -> Unit,
    onReplenish: () -> Unit,
    onRecover: () -> Unit,
) {
    val spacing = CatbirdTheme.spacing

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.large),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.cardPadding),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Key Package Statistics",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onRefresh) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }

            Spacer(modifier = Modifier.height(spacing.large))
            HealthIndicator(healthStatus = stats.healthStatus)
            Spacer(modifier = Modifier.height(spacing.large))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                KpStatItem(label = "Total", value = stats.totalCount)
                KpStatItem(label = "Available", value = stats.availableCount)
                KpStatItem(label = "Consumed", value = stats.consumedCount)
                KpStatItem(label = "Expired", value = stats.expiredCount)
            }

            Spacer(modifier = Modifier.height(spacing.small))
            Text(
                text = "Last checked: ${stats.lastCheckedFormatted}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (stats.needsReplenishment) {
                Spacer(modifier = Modifier.height(spacing.large))
                CatbirdButton(
                    text = "Replenish Key Packages",
                    onClick = onReplenish,
                    modifier = Modifier.fillMaxWidth(),
                    style = CatbirdButtonStyle.Tonal,
                    leadingIcon = {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    },
                )
            }
            if (stats.healthStatus == KeyPackageStatsUiState.HealthStatus.CRITICAL) {
                Spacer(modifier = Modifier.height(spacing.small))
                CatbirdButton(
                    text = "Recover from Desync",
                    onClick = onRecover,
                    modifier = Modifier.fillMaxWidth(),
                    style = CatbirdButtonStyle.Secondary,
                    leadingIcon = {
                        Icon(Icons.Default.Warning, null, modifier = Modifier.size(18.dp))
                    },
                )
            }
        }
    }
}

@Composable
private fun HealthIndicator(healthStatus: KeyPackageStatsUiState.HealthStatus) {
    val (color, text) = when (healthStatus) {
        KeyPackageStatsUiState.HealthStatus.HEALTHY -> MaterialTheme.colorScheme.tertiary to "Healthy"
        KeyPackageStatsUiState.HealthStatus.MODERATE -> MaterialTheme.colorScheme.primary to "Moderate"
        KeyPackageStatsUiState.HealthStatus.LOW -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f) to "Low"
        KeyPackageStatsUiState.HealthStatus.CRITICAL -> MaterialTheme.colorScheme.error to "Critical"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(text = "Status: $text", style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun KpStatItem(label: String, value: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = "$value", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InfoRow(label: String, value: String, icon: ImageVector) {
    val spacing = CatbirdTheme.spacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.width(spacing.medium))
        Column {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ActionsSection(onSettings: () -> Unit, onLists: () -> Unit, onLogout: () -> Unit) {
    var showLogoutDialog by remember { mutableStateOf(false) }
    val spacing = CatbirdTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.large),
        verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
        CatbirdButton(
            text = "Lists",
            onClick = onLists,
            modifier = Modifier.fillMaxWidth(),
            style = CatbirdButtonStyle.Secondary,
            leadingIcon = {
                Icon(Icons.Default.List, null, modifier = Modifier.size(18.dp))
            },
        )
        CatbirdButton(
            text = "Settings",
            onClick = onSettings,
            modifier = Modifier.fillMaxWidth(),
            style = CatbirdButtonStyle.Secondary,
            leadingIcon = {
                Icon(Icons.Default.Settings, null, modifier = Modifier.size(18.dp))
            },
        )
        FilledTonalButton(
            onClick = { showLogoutDialog = true },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
        ) {
            Icon(Icons.AutoMirrored.Filled.ExitToApp, null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Logout")
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Logout") },
            text = { Text("Are you sure you want to logout?") },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutDialog = false
                    onLogout()
                }) { Text("Logout") }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("Cancel") }
            },
        )
    }
}
