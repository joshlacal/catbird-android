package blue.catbird.feature.profile

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.ProfileView
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.ProfileRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class FollowListKind(
    @StringRes val title: Int,
    @StringRes val emptyMessage: Int,
) {
    FOLLOWERS(R.string.follow_list_followers, R.string.follow_list_no_followers),
    FOLLOWING(R.string.follow_list_following, R.string.follow_list_no_following),
    KNOWN_FOLLOWERS(R.string.follow_list_known, R.string.follow_list_no_known),
}

enum class FollowListRequest(
    @StringRes val message: Int,
) {
    INITIAL(R.string.follow_list_load_failed),
    REFRESH(R.string.follow_list_refresh_failed),
    MORE(R.string.follow_list_more_failed),
}

data class FollowListUiState(
    val profiles: List<ProfileView> = emptyList(),
    val request: FollowListRequest? = FollowListRequest.INITIAL,
    val failedRequest: FollowListRequest? = null,
    val cursor: String? = null,
    val manualPaging: Boolean = false,
)

@HiltViewModel
class FollowListViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val profileRepository: ProfileRepository,
        private val profileShadowManager: ProfileShadowManager,
        private val sessionManager: SessionManager,
    ) : ViewModel() {
        private val did: String = savedStateHandle["did"] ?: ""
        private var currentKind: FollowListKind? = null
        private val visited = mutableSetOf<String>()

        private val _rawState = MutableStateFlow(FollowListUiState())
        private var loadJob: Job? = null

        val currentDid: String? get() = sessionManager.getSession()?.did

        val uiState: StateFlow<FollowListUiState> =
            combine(_rawState, profileShadowManager.revision) { state, _ ->
                val merged =
                    state.profiles.map { p ->
                        val shadow = profileShadowManager.shadow(p.did) ?: return@map p
                        val updatedFollowing =
                            when (val f = shadow.followingUri) {
                                null -> p.isFollowing
                                is ShadowUri.Pending -> true
                                is ShadowUri.Set -> true
                                ShadowUri.Cleared -> false
                            }
                        val updatedFollowUri =
                            when (val f = shadow.followingUri) {
                                null -> p.followUri
                                is ShadowUri.Pending -> p.followUri ?: "pending"
                                is ShadowUri.Set -> f.uri
                                ShadowUri.Cleared -> null
                            }
                        p.copy(
                            isFollowing = updatedFollowing,
                            followUri = updatedFollowUri,
                        )
                    }
                state.copy(profiles = merged)
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FollowListUiState())

        fun initialize(kind: FollowListKind) {
            if (kind == currentKind) return
            currentKind = kind
            visited.clear()
            _rawState.value = FollowListUiState()
            load(FollowListRequest.INITIAL)
        }

        fun retry() {
            _rawState.value.failedRequest?.let(::load)
        }

        fun refresh() {
            val request = _rawState.value.request
            if (request != null && request != FollowListRequest.MORE) return
            load(FollowListRequest.REFRESH)
        }

        fun loadMore() {
            val state = _rawState.value
            if (state.request != null || state.failedRequest != null || state.cursor == null) return
            load(FollowListRequest.MORE)
        }

        fun toggleFollow(profile: ProfileView) {
            val wasFollowing = profile.isFollowing
            val followUri = profile.followUri
            val profileDid = profile.did

            if (wasFollowing) {
                profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Cleared) }
                viewModelScope.launch {
                    if (followUri != null && followUri != "pending") {
                        profileRepository.unfollowUser(followUri).onFailure {
                            profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Set(followUri)) }
                        }
                    }
                }
            } else {
                profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Pending) }
                viewModelScope.launch {
                    profileRepository
                        .followUser(profileDid)
                        .onSuccess { newUri ->
                            profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Set(newUri)) }
                        }.onFailure {
                            profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Cleared) }
                        }
                }
            }
        }

        private fun load(request: FollowListRequest) {
            val kind = currentKind ?: return
            val previous = _rawState.value
            val append = request == FollowListRequest.MORE
            val cursor = if (append) previous.cursor else null
            loadJob?.cancel()
            _rawState.value = previous.copy(request = request, failedRequest = null)
            loadJob =
                viewModelScope.launch {
                    val result =
                        when (kind) {
                            FollowListKind.FOLLOWERS -> profileRepository.getFollowers(did, cursor)
                            FollowListKind.FOLLOWING -> profileRepository.getFollowing(did, cursor)
                            FollowListKind.KNOWN_FOLLOWERS -> profileRepository.getKnownFollowers(did, cursor)
                        }
                    // Repository calls use runCatching. Never apply a superseded page, even on cancellation.
                    ensureActive()
                    result
                        .onSuccess { page ->
                            if (!append) visited.clear()
                            if (cursor != null) visited.add(cursor)
                            val next = page.cursor?.takeIf { page.hasMore && it.isNotBlank() && it !in visited }
                            val retained = if (append) previous.profiles else emptyList()
                            val profiles = (retained + page.profiles).distinctBy { it.did }
                            _rawState.value =
                                FollowListUiState(
                                    profiles = profiles,
                                    request = null,
                                    cursor = next,
                                    // One explicit action instead of chasing sparse or duplicate pages on its own.
                                    manualPaging = next != null && profiles.size == retained.size,
                                )
                        }.onFailure {
                            _rawState.value = previous.copy(request = null, failedRequest = request)
                        }
                }
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowListScreen(
    kind: FollowListKind,
    onBack: () -> Unit,
    onProfileClick: (String) -> Unit,
    viewModel: FollowListViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(kind) {
        viewModel.initialize(kind)
    }

    val scope = rememberCoroutineScope()
    val refreshing = state.request == FollowListRequest.REFRESH
    FollowListPaging(state, listState, viewModel::loadMore)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(kind.title), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.follow_list_back))
                    }
                },
                actions = {
                    if (state.request != FollowListRequest.INITIAL && state.failedRequest != FollowListRequest.INITIAL) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    listState.scrollToItem(0)
                                    viewModel.refresh()
                                }
                            },
                            enabled = !refreshing,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.follow_list_refresh))
                        }
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("follow_list"),
                verticalArrangement = if (state.profiles.isEmpty()) Arrangement.Center else Arrangement.Top,
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (state.failedRequest == FollowListRequest.REFRESH) {
                    item(key = "refresh") { FollowListStatus(state, kind, viewModel::retry, viewModel::loadMore) }
                }
                items(items = state.profiles, key = { it.did }) { profile ->
                    ProfileRow(
                        profile = profile,
                        showFollowButton = profile.did != viewModel.currentDid,
                        onClick = { onProfileClick(profile.did) },
                        onToggleFollow = { viewModel.toggleFollow(profile) },
                    )
                }
                if (state.failedRequest != FollowListRequest.REFRESH) {
                    item(key = "status") { FollowListStatus(state, kind, viewModel::retry, viewModel::loadMore) }
                }
            }
        }
    }
}

@Composable
private fun FollowListPaging(
    state: FollowListUiState,
    listState: LazyListState,
    loadMore: () -> Unit,
) {
    LaunchedEffect(state.failedRequest) {
        if (state.failedRequest == FollowListRequest.REFRESH && listState.firstVisibleItemIndex <= 1) {
            // A keyed profile can otherwise anchor the list below the newly inserted retry.
            listState.scrollToItem(0)
        }
    }
    val ready = state.request == null && state.failedRequest == null && !state.manualPaging
    LaunchedEffect(listState, state.cursor, state.profiles.size, ready) {
        if (!ready || state.cursor == null) return@LaunchedEffect
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo
                .lastOrNull()
                ?.index
        }.first { last -> last != null && last >= state.profiles.size - 5 }
        loadMore()
    }
}

@Composable
private fun FollowListStatus(
    state: FollowListUiState,
    kind: FollowListKind,
    retry: () -> Unit,
    loadMore: () -> Unit,
) {
    val failure = state.failedRequest
    val idle = state.request == null && failure == null
    if (state.request == FollowListRequest.REFRESH) return
    if (state.profiles.isNotEmpty() && idle && !state.manualPaging) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            state.request != null -> CircularProgressIndicator()
            failure != null -> {
                Text(
                    text = stringResource(failure.message),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                )
                FilledTonalButton(onClick = retry, modifier = Modifier.heightIn(min = 48.dp), shape = CircleShape) {
                    Text(stringResource(R.string.follow_list_retry))
                }
            }
            state.manualPaging -> {
                FilledTonalButton(onClick = loadMore, modifier = Modifier.heightIn(min = 48.dp), shape = CircleShape) {
                    Text(stringResource(R.string.follow_list_more))
                }
            }
            else ->
                Text(
                    text = stringResource(kind.emptyMessage),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
    }
}
