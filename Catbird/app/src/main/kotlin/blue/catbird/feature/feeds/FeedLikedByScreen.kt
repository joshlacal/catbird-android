package blue.catbird.feature.feeds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedGetLikesParameters
import blue.catbird.petrel.generated.getLikes
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.components.rememberHighlightedPostText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class FeedLikedByUiState(
    val profiles: List<AppBskyActorDefsProfileView> = emptyList(),
    val cursor: String? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: UiError? = null,
)

@HiltViewModel
class FeedLikedByViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val client: ATProtoClient,
    ) : ViewModel() {
        val feedUri: String = savedStateHandle.get<String>("feedUri") ?: ""

        private val _uiState = MutableStateFlow(FeedLikedByUiState())
        val uiState: StateFlow<FeedLikedByUiState> = _uiState.asStateFlow()

        private var initialLoadJob: Job? = null
        private var loadMoreJob: Job? = null

        init {
            if (feedUri.isNotBlank()) {
                loadLikes(initial = true)
            } else {
                _uiState.value =
                    FeedLikedByUiState(
                        isLoading = false,
                        error =
                            UiError(
                                title = "Couldn't load likes",
                                message = "This feed link isn't valid.",
                                isRetryable = false,
                                kind = UiError.Kind.UNKNOWN,
                            ),
                    )
            }
        }

        fun loadLikes(
            initial: Boolean,
            isRefresh: Boolean = false,
        ) {
            val current = _uiState.value
            if (!canStartLoad(initial = initial, current = current)) return
            beginLoadState(initial = initial, isRefresh = isRefresh, current = current)

            val requestCursor = if (initial) null else current.cursor
            val job =
                viewModelScope.launch {
                    try {
                        val response =
                            client.app.bsky.feed.getLikes(
                                AppBskyFeedGetLikesParameters(
                                    uri = ATProtocolURI(feedUri),
                                    limit = 30,
                                    cursor = requestCursor,
                                ),
                            )
                        ensureActive()
                        applyLikesSuccess(
                            initial = initial,
                            requestCursor = requestCursor,
                            newProfiles = (response.data?.likes ?: emptyList()).map { it.actor },
                            rawCursor = response.data?.cursor,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        applyLikesError(e)
                    }
                }
            if (initial) {
                initialLoadJob = job
            } else {
                loadMoreJob = job
            }
        }

        private fun canStartLoad(
            initial: Boolean,
            current: FeedLikedByUiState,
        ): Boolean =
            if (initial) {
                initialLoadJob?.isActive != true
            } else {
                val hasActiveJob = initialLoadJob?.isActive == true || loadMoreJob?.isActive == true
                val isStateBusy = current.isLoading || current.isRefreshing || current.isLoadingMore
                !hasActiveJob && !isStateBusy && current.cursor != null
            }

        private fun beginLoadState(
            initial: Boolean,
            isRefresh: Boolean,
            current: FeedLikedByUiState,
        ) {
            if (initial) {
                loadMoreJob?.cancel()
                loadMoreJob = null
                _uiState.value =
                    current.copy(
                        isLoading = !isRefresh,
                        isRefreshing = isRefresh,
                        isLoadingMore = false,
                        error = null,
                    )
            } else {
                _uiState.value = current.copy(isLoadingMore = true)
            }
        }

        private fun applyLikesSuccess(
            initial: Boolean,
            requestCursor: String?,
            newProfiles: List<AppBskyActorDefsProfileView>,
            rawCursor: String?,
        ) {
            val nextCursor = rawCursor?.takeUnless { !initial && it == requestCursor }
            val updatedProfiles =
                if (initial) {
                    newProfiles.distinctBy { it.did.toString() }
                } else {
                    (_uiState.value.profiles + newProfiles).distinctBy { it.did.toString() }
                }
            _uiState.value =
                _uiState.value.copy(
                    profiles = updatedProfiles,
                    cursor = nextCursor,
                    isLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                )
        }

        private fun applyLikesError(e: Exception) {
            Timber.w(e, "Failed to load feed likes")
            _uiState.value =
                _uiState.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    error =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't load likes",
                            fallbackMessage = "We couldn't load likes right now. Please try again.",
                        ),
                )
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedLikedByScreen(
    feedUri: String,
    onBack: () -> Unit,
    onProfileClick: (String) -> Unit,
    viewModel: FeedLikedByViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(listState) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            total > 0 && last >= total - 3
        }.collect { nearEnd ->
            val canLoadMore = !uiState.isLoading && !uiState.isRefreshing && !uiState.isLoadingMore
            if (nearEnd && canLoadMore && uiState.cursor != null) {
                viewModel.loadLikes(initial = false)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feed_liked_by), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        CatbirdPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            isInitialLoading = uiState.isLoading && uiState.profiles.isEmpty(),
            onRefresh = { viewModel.loadLikes(initial = true, isRefresh = true) },
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            FeedLikedByBody(
                uiState = uiState,
                listState = listState,
                onRetry = { viewModel.loadLikes(initial = true) },
                onProfileClick = onProfileClick,
            )
        }
    }
}

@Composable
private fun FeedLikedByBody(
    uiState: FeedLikedByUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onRetry: () -> Unit,
    onProfileClick: (String) -> Unit,
) {
    when {
        uiState.isLoading && uiState.profiles.isEmpty() -> {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        uiState.profiles.isEmpty() && !uiState.isRefreshing -> {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val error = uiState.error
                if (error != null) {
                    CatbirdErrorState(
                        error = error,
                        onRetry = onRetry,
                    )
                } else {
                    CatbirdEmptyState(
                        title = stringResource(R.string.engagement_empty_likes),
                        message = "When people like this feed, they'll appear here.",
                    )
                }
            }
        }
        else -> {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
                items(uiState.profiles, key = { it.did.toString() }) { profile ->
                    val label = profile.displayName?.takeIf { it.isNotBlank() } ?: profile.handle.toString()
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onProfileClick(profile.did.toString()) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AvatarImage(
                            avatarUrl = profile.avatar?.toString(),
                            contentDescription = label,
                            displayName = label,
                            size = 46.dp,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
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
                            profile.description?.let { desc ->
                                if (desc.isNotBlank()) {
                                    val highlightedDesc = rememberHighlightedPostText(desc)
                                    Text(
                                        text = highlightedDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }

                if (uiState.isLoadingMore) {
                    item(key = "loading-more") {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }
    }
}
