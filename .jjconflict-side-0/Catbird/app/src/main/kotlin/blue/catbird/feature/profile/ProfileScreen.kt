package blue.catbird.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.components.ThreadSliceCard
import coil.compose.AsyncImage

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFollowersClick: (String) -> Unit,
    onFollowingClick: (String) -> Unit,
    onKnownFollowersClick: (String) -> Unit,
    onReplyToPost: (String) -> Unit,
    onQuotePost: (String) -> Unit,
    onEditProfile: () -> Unit = {},
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showReportSheet by remember { mutableStateOf(false) }

    if (uiState.isLoading && uiState.profile == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val profile = uiState.profile

    if (profile == null && uiState.error != null) {
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(uiState.error ?: "Unknown error", color = MaterialTheme.colorScheme.error)
        }
        return
    }

    if (profile == null) return

    val tabs = uiState.tabs

    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val tabsArePinned by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex >= 2 }
    }

    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null) {
            snackbarHostState.showSnackbar(
                message = error,
                duration = androidx.compose.material3.SnackbarDuration.Short,
            )
            viewModel.clearError()
        }
    }

    // Infinite scroll
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { lastIndex ->
                if (lastIndex != null && lastIndex >= listState.layoutInfo.totalItemsCount - 3) {
                    viewModel.loadMore()
                }
            }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { paddingValues ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
        // Compact profile hero: one distinctive banner moment with a restrained
        // avatar overlap, leaving more room for the profile and its posts.
        item(key = "header") {
            Box {
                // Banner
                if (profile.bannerUrl != null) {
                    AsyncImage(
                        model = profile.bannerUrl,
                        contentDescription = "Profile banner",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .height(136.dp)
                            .clip(MaterialTheme.shapes.extraLarge),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .height(136.dp)
                            .clip(MaterialTheme.shapes.extraLarge)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primaryContainer,
                                        MaterialTheme.colorScheme.secondaryContainer,
                                    ),
                                ),
                            ),
                    )
                }

                // Floating back button
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(start = 12.dp, top = 8.dp)
                        .align(Alignment.TopStart),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                            alpha = 0.88f,
                        ),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }

                // Avatar overlapping banner bottom
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset { IntOffset(x = (16.dp).roundToPx(), y = (28.dp).roundToPx()) },
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface, CircleShape)
                            .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        AvatarImage(
                            avatarUrl = profile.avatarUrl,
                            displayName = profile.displayName ?: profile.handle,
                            size = 68.dp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(32.dp))
        }

        // Profile info + follow/edit button
        item(key = "info") {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            profile.displayName ?: profile.handle,
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            profile.displayHandle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (uiState.isOwnProfile) {
                            FilledTonalButton(onClick = onEditProfile) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.size(4.dp))
                                Text("Edit Profile")
                            }
                        } else {
                            if (profile.isFollowing) {
                                FilledTonalButton(onClick = viewModel::toggleFollow) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.size(4.dp))
                                    Text("Following")
                                }
                            } else {
                                Button(onClick = viewModel::toggleFollow) {
                                    Text("Follow")
                                }
                            }

                            OverflowMenu(
                                isMuted = profile.isMuted,
                                isBlocked = profile.isBlocked,
                                onMuteClick = viewModel::toggleMute,
                                onBlockClick = viewModel::toggleBlock,
                                onReportClick = { showReportSheet = true },
                            )
                        }
                    }
                }

                // Bio
                profile.description?.let { bio ->
                    Text(
                        bio,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                // Stats row
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    StatItem(
                        count = profile.postsCount,
                        label = "posts",
                    )
                    StatItem(
                        count = profile.followersCount,
                        label = "followers",
                        onClick = { onFollowersClick(profile.did) },
                    )
                    StatItem(
                        count = profile.followsCount,
                        label = "following",
                        onClick = { onFollowingClick(profile.did) },
                    )
                }

                if (uiState.knownFollowers.isNotEmpty()) {
                    KnownFollowersRow(
                        profiles = uiState.knownFollowers,
                        onClick = { onKnownFollowersClick(profile.did) },
                    )
                }

                Spacer(Modifier.height(12.dp))
            }
        }

        // Sticky tabs
        stickyHeader(key = "tabs") {
            val selectedIndex = tabs.indexOf(uiState.selectedTab)
            SecondaryTabRow(
                selectedTabIndex = selectedIndex,
                modifier = Modifier.fillMaxWidth(),
                containerColor = if (tabsArePinned) {
                    MaterialTheme.colorScheme.surfaceContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
            ) {
                tabs.forEach { tab ->
                    Tab(
                        selected = tab == uiState.selectedTab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.label) },
                    )
                }
            }
        }

        // Pager content — render current tab's posts inline
        items(
            uiState.currentPosts,
            key = { it.uri },
            contentType = { it.embed?.javaClass?.simpleName ?: "text" },
        ) { post ->
            val cardData = remember(
                post.uri,
                post.likeCount,
                post.repostCount,
                post.replyCount,
                post.embed,
                post.cid,
                post.likeUri,
                post.repostUri,
            ) {
                PostCardData(
                    authorName = post.author.displayName ?: post.author.handle,
                    authorHandle = post.author.handle,
                    authorAvatarUrl = post.author.avatarUrl,
                    authorDid = post.author.did,
                    text = post.text,
                    likeCount = post.likeCount,
                    repostCount = post.repostCount,
                    replyCount = post.replyCount,
                    timeAgo = post.indexedAt,
                    postUri = post.uri,
                    embed = post.embed,
                    cid = post.cid,
                    likeUri = post.likeUri,
                    repostUri = post.repostUri,
                )
            }
            val handlePostClick = remember(post.uri) { { onPostClick(post.uri) } }
            val handleAuthorClick = remember(post.author.did) { { onAuthorClick(post.author.did) } }
            val handleLikeClick = remember(post.uri) { { viewModel.toggleLike(post.uri) } }
            val handleRepostClick = remember(post.uri) { { viewModel.toggleRepost(post.uri) } }
            val handleReplyClick = remember(post.uri) { { onReplyToPost(post.uri) } }
            val handleQuoteClick = remember(post.uri) { { onQuotePost(post.uri) } }
            // ThreadSliceCard (not bare PostCard) so reposts get their
            // "Reposted by …" header and replies keep their thread context —
            // same rendering path as the home feed.
            ThreadSliceCard(
                post = post,
                cardData = cardData,
                onPostClick = handlePostClick,
                onAuthorClick = handleAuthorClick,
                onLikeClick = handleLikeClick,
                onRepostClick = handleRepostClick,
                onReplyClick = handleReplyClick,
                onQuoteClick = handleQuoteClick,
                onContextPostClick = onPostClick,
                onViewFullThread = onPostClick,
                onQuotePostClick = onPostClick,
            )
        }

        // Empty state for any selected tab
        if (uiState.currentPosts.isEmpty() && !uiState.isLoadingMore) {
            item(key = "empty_state", contentType = "empty") {
                Box(
                    Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (uiState.selectedTab == ProfileTab.LIKES) "No likes yet" else "No posts yet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Loading more indicator
        if (uiState.isLoadingMore) {
            item(key = "loading_more", contentType = "loading") {
                Box(
                    Modifier.fillMaxWidth().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        }
    }

    if (showReportSheet) {
        ReportSheet(
            subject = ReportSubject.Account(profile.did),
            onDismiss = { showReportSheet = false }
        )
    }
}
}

@Composable
private fun OverflowMenu(
    isMuted: Boolean,
    isBlocked: Boolean,
    onMuteClick: () -> Unit,
    onBlockClick: () -> Unit,
    onReportClick: () -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More options")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text("Share") },
                onClick = { expanded = false },
            )
            DropdownMenuItem(
                text = { Text(if (isMuted) "Unmute" else "Mute") },
                onClick = {
                    expanded = false
                    onMuteClick()
                },
            )
            DropdownMenuItem(
                text = { Text(if (isBlocked) "Unblock" else "Block") },
                onClick = {
                    expanded = false
                    onBlockClick()
                },
            )
            DropdownMenuItem(
                text = { Text("Report") },
                onClick = {
                    expanded = false
                    onReportClick()
                },
            )
        }
    }
}

@Composable
private fun KnownFollowersRow(
    profiles: List<ProfileView>,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(PaddingValues(vertical = 8.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            profiles.take(3).forEach { profile ->
                AvatarImage(
                    avatarUrl = profile.avatarUrl,
                    displayName = profile.displayName ?: profile.handle,
                    size = 28.dp,
                    modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
                )
            }
        }

        Text(
            text = knownFollowersText(profiles),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatItem(
    count: Int,
    label: String,
    onClick: (() -> Unit)? = null,
) {
    val countFormatted = formatCount(count)
    val description = "$countFormatted $label"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = if (onClick != null) {
            Modifier
                .minimumInteractiveComponentSize()
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = description
                }
                .clickable(onClick = onClick)
                .padding(vertical = 4.dp, horizontal = 2.dp)
        } else {
            Modifier.semantics(mergeDescendants = true) {
                contentDescription = description
            }
        },
    ) {
        Text(
            countFormatted,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            ),
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatCount(count: Int): String = when {
    count >= 1_000_000 -> "${count / 1_000_000}M"
    count >= 1_000 -> "${count / 1_000}K"
    else -> count.toString()
}

private fun knownFollowersText(profiles: List<ProfileView>): String {
    val names = profiles.take(3).map { it.displayName ?: it.handle }
    return when (names.size) {
        0 -> ""
        1 -> "Followed by ${names[0]}"
        2 -> "Followed by ${names[0]} and ${names[1]}"
        else -> "Followed by ${names[0]}, ${names[1]}, and ${names[2]}"
    }
}
