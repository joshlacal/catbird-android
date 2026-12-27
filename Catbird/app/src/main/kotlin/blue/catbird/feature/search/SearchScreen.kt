package blue.catbird.feature.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.domain.search.SearchFilters
import blue.catbird.feature.search.explore.ExploreContent
import blue.catbird.feature.search.explore.ExploreViewModel
import blue.catbird.feature.video.TrendingVideosViewModel
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.SectionTabs
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onVideoClick: (String?) -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFeedClick: (String) -> Unit = {},
    onStarterPackClick: (String) -> Unit = {},
    onHashtagClick: (String) -> Unit = {},
    onTopicClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = onPostClick,
    onQuotePost: (String) -> Unit = onPostClick,
    onBack: (() -> Unit)? = null,
    viewModel: SearchViewModel = hiltViewModel(),
    exploreViewModel: ExploreViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val exploreUiState by exploreViewModel.uiState.collectAsStateWithLifecycle()
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var showSaveSearch by rememberSaveable { mutableStateOf(false) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }
    val saveableStateHolder = rememberSaveableStateHolder()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val placeholderText =
        when {
            uiState.fixedAuthor != null -> "Search this account's posts"
            searchActive && !uiState.showResults && uiState.selectedTab == SearchTab.FEEDS -> "Search feeds"
            searchActive && !uiState.showResults && uiState.selectedTab == SearchTab.PEOPLE -> "Search people"
            else -> "Search posts, people, feeds"
        }

    if (showSaveSearch) {
        SaveSearchDialog(
            query = uiState.query,
            onDismiss = { showSaveSearch = false },
            onSave = { name ->
                viewModel.saveSearch(name)
                showSaveSearch = false
            },
        )
    }

    if (showFilterSheet) {
        AdvancedSearchSheet(
            q = uiState.query,
            filters = uiState.filters,
            onSubmit = { newQ, newFilters ->
                viewModel.submitSearch(newQ, newFilters)
                showFilterSheet = false
            },
            onDismiss = { showFilterSheet = false },
            typeahead = { viewModel.searchActorsTypeahead(it) },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!searchActive && uiState.fixedAuthor == null) {
                    TopAppBar(
                        title = {
                            Text(
                                text =
                                    if (uiState.showResults) {
                                        stringResource(
                                            R.string.nav_search,
                                        )
                                    } else {
                                        stringResource(R.string.search_explore)
                                    },
                                style =
                                    if (uiState.showResults) {
                                        topBarInlineTitleStyle()
                                    } else {
                                        expressiveTopAppBarTitleStyle()
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            if (uiState.showResults) {
                                IconButton(onClick = { showSaveSearch = true }) {
                                    Icon(Icons.Default.BookmarkAdd, contentDescription = "Save search")
                                }
                            }
                        },
                        colors =
                            TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                    )
                }
                SearchBar(
                    windowInsets =
                        if (!searchActive && uiState.fixedAuthor == null) {
                            WindowInsets(0, 0, 0, 0)
                        } else {
                            SearchBarDefaults.windowInsets
                        },
                    inputField = {
                        SearchBarDefaults.InputField(
                            query = uiState.inputText,
                            onQueryChange = { viewModel.updateInput(it) },
                            onSearch = {
                                viewModel.submitSearch(it)
                                searchActive = false
                            },
                            expanded = searchActive,
                            onExpandedChange = { searchActive = it },
                            placeholder = { Text(placeholderText) },
                            leadingIcon = {
                                if (searchActive) {
                                    IconButton(
                                        onClick = {
                                            searchActive = false
                                            if (uiState.inputText != uiState.query) {
                                                viewModel.updateInput(uiState.query)
                                            }
                                        },
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                    }
                                } else if (uiState.fixedAuthor != null && onBack != null) {
                                    IconButton(onClick = onBack) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                    }
                                } else {
                                    Icon(Icons.Default.Search, contentDescription = null)
                                }
                            },
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (uiState.inputText.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                if (searchActive) {
                                                    viewModel.updateInput("")
                                                } else {
                                                    viewModel.clearQuery()
                                                }
                                            },
                                        ) {
                                            Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                        }
                                    }

                                    if (!searchActive && uiState.showResults) {
                                        val isFilterDisabled = uiState.selectedTab > SearchTab.LATEST
                                        val activeFiltersCount = uiState.filters.activeCount

                                        Box {
                                            IconButton(
                                                onClick = { showFilterSheet = true },
                                                enabled = !isFilterDisabled,
                                            ) {
                                                Icon(Icons.Default.FilterList, contentDescription = "Advanced search filters")
                                            }
                                            if (activeFiltersCount > 0) {
                                                Badge(
                                                    modifier =
                                                        Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(top = 4.dp, end = 4.dp),
                                                ) {
                                                    Text("$activeFiltersCount")
                                                }
                                            }
                                        }

                                        IconButton(
                                            onClick = {
                                                val shareUrl = viewModel.buildShareUrl()
                                                val clipboard =
                                                    context.getSystemService(
                                                        Context.CLIPBOARD_SERVICE,
                                                    ) as ClipboardManager
                                                val clip = ClipData.newPlainText("Bluesky Search", shareUrl)
                                                clipboard.setPrimaryClip(clip)
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("Copied link to clipboard")
                                                }
                                            },
                                        ) {
                                            Icon(Icons.Default.Share, contentDescription = "Share search")
                                        }
                                    }
                                }
                            },
                        )
                    },
                    expanded = searchActive,
                    onExpandedChange = { searchActive = it },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (searchActive) 0.dp else 16.dp),
                ) {
                    // Search Overlay Content
                    if (uiState.inputText.isBlank()) {
                        SearchHistoryList(
                            saved = uiState.savedSearches,
                            onSavedClick = { search ->
                                viewModel.openSavedSearch(search)
                                searchActive = false
                            },
                            onSavedRemove = viewModel::deleteSavedSearch,
                            terms = uiState.termHistory,
                            profiles = uiState.recentProfiles,
                            onTermClick = { entry ->
                                viewModel.onHistoryTermClick(entry)
                                searchActive = false
                            },
                            onTermRemove = { viewModel.removeHistoryTerm(it) },
                            onProfileClick = { profile ->
                                viewModel.onProfileVisited(profile.did)
                                onAuthorClick(profile.did)
                                searchActive = false
                            },
                            onProfileRemove = { viewModel.removeRecentProfile(it.did) },
                        )
                    } else {
                        LazyColumn(modifier = Modifier.adaptiveContentWidth()) {
                            // "Search for 'query'" action row
                            item {
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                viewModel.submitSearch(uiState.inputText)
                                                searchActive = false
                                            }.padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Text(
                                        text = stringResource(R.string.search_search_for, uiState.inputText),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                HorizontalDivider()
                            }

                            if (uiState.isTypeaheadLoading && uiState.typeahead.isEmpty()) {
                                item {
                                    Box(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(24.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                    }
                                }
                            } else {
                                items(uiState.typeahead, key = { it.did }) { profile ->
                                    TypeaheadProfileRow(
                                        profile = profile,
                                        onClick = {
                                            viewModel.onProfileVisited(profile.did)
                                            onAuthorClick(profile.did)
                                            searchActive = false
                                        },
                                    )
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            if (uiState.showResults) {
                Column(modifier = Modifier.adaptiveContentWidth()) {
                    // Detected languages admonition (shown on Top & Latest tabs)
                    if (uiState.selectedTab in listOf(SearchTab.TOP, SearchTab.LATEST)) {
                        DetectedLanguagesBanner(
                            languageCodes = uiState.detectedLanguages,
                            currentLangFilter = uiState.filters.lang,
                            onSelectLanguage = { code -> viewModel.setLanguageFilter(code) },
                        )
                    }

                    SearchResultTabs(uiState.visibleTabs, uiState.selectedTab, viewModel::selectTab)
                    if (uiState.filters.activeCount > 0) {
                        ActiveSearchFiltersStrip(
                            filters = uiState.filters,
                            fixedAuthor = uiState.fixedAuthor,
                            onUpdateFilters = viewModel::applyFilters,
                            onClearFilters = viewModel::clearFilters,
                        )
                    }
                    if (uiState.selectedTab in listOf(SearchTab.PEOPLE, SearchTab.FEEDS, SearchTab.STARTER_PACKS)) {
                        PostFiltersUnavailableHint()
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )

                    // Tab Content
                    val hasFilters = !uiState.filters.isEmpty()
                    saveableStateHolder.SaveableStateProvider(key = uiState.selectedTab) {
                        when (uiState.selectedTab) {
                            SearchTab.TOP -> {
                                PostResultsList(
                                    page = uiState.topPosts,
                                    query = uiState.query,
                                    hasFilters = hasFilters,
                                    onPostClick = onPostClick,
                                    onAuthorClick = onAuthorClick,
                                    onHashtagClick = onHashtagClick,
                                    onLoadMore = { viewModel.loadMore() },
                                    onRefresh = { viewModel.refresh() },
                                    isRefreshing = uiState.topPosts.isRefreshing,
                                    onLikePost = { viewModel.toggleLike(it) },
                                    onRepostPost = { viewModel.toggleRepost(it) },
                                    onBookmarkPost = { viewModel.toggleBookmark(it) },
                                    onReplyToPost = onReplyToPost,
                                    onQuotePost = onQuotePost,
                                )
                            }
                            SearchTab.LATEST -> {
                                PostResultsList(
                                    page = uiState.latestPosts,
                                    query = uiState.query,
                                    hasFilters = hasFilters,
                                    onPostClick = onPostClick,
                                    onAuthorClick = onAuthorClick,
                                    onHashtagClick = onHashtagClick,
                                    onLoadMore = { viewModel.loadMore() },
                                    onRefresh = { viewModel.refresh() },
                                    isRefreshing = uiState.latestPosts.isRefreshing,
                                    onLikePost = { viewModel.toggleLike(it) },
                                    onRepostPost = { viewModel.toggleRepost(it) },
                                    onBookmarkPost = { viewModel.toggleBookmark(it) },
                                    onReplyToPost = onReplyToPost,
                                    onQuotePost = onQuotePost,
                                )
                            }
                            SearchTab.PEOPLE -> {
                                PeopleResultsList(
                                    page = uiState.people,
                                    query = uiState.query,
                                    onAuthorClick = onAuthorClick,
                                    onFollowClick = { viewModel.toggleFollow(it) },
                                    onLoadMore = { viewModel.loadMore() },
                                    onRefresh = { viewModel.refresh() },
                                    isRefreshing = uiState.people.isRefreshing,
                                )
                            }
                            SearchTab.FEEDS -> {
                                FeedResultsList(
                                    page = uiState.feeds,
                                    query = uiState.query,
                                    onFeedClick = onFeedClick,
                                    onLoadMore = { viewModel.loadMore() },
                                    onRefresh = { viewModel.refresh() },
                                    isRefreshing = uiState.feeds.isRefreshing,
                                )
                            }
                            SearchTab.STARTER_PACKS -> {
                                StarterPackResultsList(
                                    page = uiState.starterPacks,
                                    query = uiState.query,
                                    onStarterPackClick = onStarterPackClick,
                                    onLoadMore = { viewModel.loadMore() },
                                    onRefresh = { viewModel.refresh() },
                                    isRefreshing = uiState.starterPacks.isRefreshing,
                                )
                            }
                        }
                    }
                }
            } else {
                // Explore Page Content
                val videosHidden by exploreViewModel.videoVisibilityChanges.collectAsStateWithLifecycle(
                    initialValue = exploreViewModel.videosHidden,
                )
                val videos = if (videosHidden) null else hiltViewModel<TrendingVideosViewModel>()
                val videoState = videos?.uiState?.collectAsStateWithLifecycle()?.value
                ExploreContent(
                    videos = videoState,
                    onVideoClick = { uri -> if (videos?.selectPreview(uri) == true) onVideoClick(uri) },
                    onRetryVideos = { videos?.retry() },
                    uiState = exploreUiState,
                    savedSearches = uiState.savedSearches,
                    onSavedSearchClick = viewModel::openSavedSearch,
                    onSavedSearchRemove = viewModel::deleteSavedSearch,
                    onRefresh = {
                        exploreViewModel.refresh()
                        videos?.retry()
                    },
                    onTopicClick = { topic ->
                        val link = topic.link
                        when {
                            link.startsWith("/hashtag/") -> onHashtagClick(link.removePrefix("/hashtag/"))
                            link.startsWith("/topic/") -> onTopicClick(link.removePrefix("/topic/"))
                            else -> viewModel.submitSearch(topic.topic)
                        }
                    },
                    onHideTrending = { exploreViewModel.hideTrending() },
                    onSearchFeedsClick = {
                        viewModel.beginScopedSearch(SearchTab.FEEDS)
                        searchActive = true
                    },
                    onFeedClick = onFeedClick,
                    onExpandFeeds = { exploreViewModel.expandFeeds() },
                    onSearchUsersClick = {
                        viewModel.beginScopedSearch(SearchTab.PEOPLE)
                        searchActive = true
                    },
                    onSelectInterest = { exploreViewModel.selectInterest(it) },
                    onAuthorClick = onAuthorClick,
                    onFollowClick = { exploreViewModel.onFollowClick(it) },
                    onStarterPackClick = onStarterPackClick,
                )
            }
        }
    }
}

@Composable
internal fun SearchResultTabs(
    tabs: List<SearchTab>,
    selected: SearchTab,
    onSelect: (SearchTab) -> Unit,
) {
    SectionTabs(
        tabs = tabs,
        selected = selected,
        label = { tab ->
            when (tab) {
                SearchTab.TOP -> "Top"
                SearchTab.LATEST -> "Latest"
                SearchTab.PEOPLE -> "People"
                SearchTab.FEEDS -> "Feeds"
                SearchTab.STARTER_PACKS -> "Starter packs"
            }
        },
        onSelect = onSelect,
    )
}

internal data class ActiveFilterChip(
    val key: String,
    val label: String,
    val onRemove: () -> SearchFilters,
)

internal fun activeSearchFilterChips(
    filters: SearchFilters,
    fixedAuthor: String? = null,
): List<ActiveFilterChip> =
    buildList {
        addPostScopeFilterChips(filters)
        addAccountFilterChips(filters, fixedAuthor)
        addContentFilterChips(filters)
    }

private fun MutableList<ActiveFilterChip>.addPostScopeFilterChips(filters: SearchFilters) {
    when (filters.replies) {
        "none" -> add(ActiveFilterChip("replies", "No replies") { filters.copy(replies = null) })
        "only" -> add(ActiveFilterChip("replies", "Replies only") { filters.copy(replies = null) })
    }
    if (filters.media) {
        add(ActiveFilterChip("media", "Has media") { filters.copy(media = false) })
    }
    if (filters.video) {
        add(ActiveFilterChip("video", "Has video") { filters.copy(video = false) })
    }
    if (filters.following) {
        add(ActiveFilterChip("following", "Following") { filters.copy(following = false) })
    }
    if (filters.fromMe) {
        add(ActiveFilterChip("fromMe", "From: me") { filters.copy(fromMe = false) })
    }
}

private fun MutableList<ActiveFilterChip>.addAccountFilterChips(
    filters: SearchFilters,
    fixedAuthor: String?,
) {
    filters.author?.takeIf { it.isNotBlank() && it != fixedAuthor }?.let { author ->
        add(ActiveFilterChip("author", "From: @${author.removePrefix("@")}") { filters.copy(author = null) })
    }
    filters.excludeAuthor?.takeIf { it.isNotBlank() }?.let { author ->
        add(
            ActiveFilterChip("excludeAuthor", "Exclude: @${author.removePrefix("@")}") {
                filters.copy(excludeAuthor = null)
            },
        )
    }
    filters.mentions?.takeIf { it.isNotBlank() }?.let { mentions ->
        add(ActiveFilterChip("mentions", "Mentions: @${mentions.removePrefix("@")}") { filters.copy(mentions = null) })
    }
    filters.excludeMentions?.takeIf { it.isNotBlank() }?.let { mentions ->
        add(
            ActiveFilterChip("excludeMentions", "No mentions: @${mentions.removePrefix("@")}") {
                filters.copy(excludeMentions = null)
            },
        )
    }
}

private fun MutableList<ActiveFilterChip>.addContentFilterChips(filters: SearchFilters) {
    addOptionalChip(filters.domain, "domain", { "Domain: $it" }) { filters.copy(domain = null) }
    addOptionalChip(filters.excludeDomain, "excludeDomain", { "No domain: $it" }) { filters.copy(excludeDomain = null) }
    addOptionalChip(filters.url, "url", { "URL: $it" }) { filters.copy(url = null) }
    addOptionalChip(filters.excludeUrl, "excludeUrl", { "No URL: $it" }) { filters.copy(excludeUrl = null) }
    addOptionalChip(filters.tag, "tag", { "#${it.removePrefix("#")}" }) { filters.copy(tag = null) }
    addOptionalChip(filters.excludeTag, "excludeTag", { "Exclude #${it.removePrefix("#")}" }) { filters.copy(excludeTag = null) }
    addOptionalChip(filters.lang, "lang", { "Lang: $it" }) { filters.copy(lang = null) }
    addOptionalChip(filters.since, "since", { "Since: $it" }) { filters.copy(since = null) }
    addOptionalChip(filters.until, "until", { "Until: $it" }) { filters.copy(until = null) }
}

private fun MutableList<ActiveFilterChip>.addOptionalChip(
    value: String?,
    key: String,
    label: (String) -> String,
    onRemove: () -> SearchFilters,
) {
    value?.takeIf { it.isNotBlank() }?.let { nonBlank ->
        add(ActiveFilterChip(key = key, label = label(nonBlank), onRemove = onRemove))
    }
}

@Composable
internal fun ActiveSearchFiltersStrip(
    filters: SearchFilters,
    fixedAuthor: String?,
    onUpdateFilters: (SearchFilters) -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chips = remember(filters, fixedAuthor) { activeSearchFilterChips(filters, fixedAuthor) }
    if (chips.isEmpty()) return

    LazyRow(
        modifier = modifier.fillMaxWidth().testTag("active_search_filters_strip"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(chips, key = { it.key }) { chip ->
            InputChip(
                selected = true,
                onClick = { onUpdateFilters(chip.onRemove()) },
                label = { Text(chip.label) },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove ${chip.label} filter",
                        modifier = Modifier.size(16.dp),
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
        item(key = "clear_filters") {
            TextButton(
                onClick = onClearFilters,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.search_clear_filters))
            }
        }
    }
}

@Composable
internal fun PostFiltersUnavailableHint(modifier: Modifier = Modifier) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .testTag("post_filters_unavailable_hint"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.search_post_filters_unavailable_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TypeaheadProfileRow(
    profile: TypeaheadProfile,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.displayName ?: profile.handle,
            contentDescription = profile.displayName ?: profile.handle,
            size = 40.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.displayName ?: profile.handle,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "@${profile.handle}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
