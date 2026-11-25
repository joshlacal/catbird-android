package blue.catbird.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.ProfileView
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.ProfileRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class FollowListKind(val title: String) {
    FOLLOWERS("Followers"),
    FOLLOWING("Following"),
    KNOWN_FOLLOWERS("Known Followers"),
}

data class FollowListUiState(
    val profiles: List<ProfileView> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class FollowListViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val profileRepository: ProfileRepository,
    private val profileShadowManager: ProfileShadowManager,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val did: String = savedStateHandle["did"] ?: ""
    private var currentKind: FollowListKind = FollowListKind.FOLLOWERS

    private val _rawState = MutableStateFlow(FollowListUiState())
    private val rawProfiles = MutableStateFlow<List<ProfileView>>(emptyList())
    private var loadJob: Job? = null

    val currentDid: String? get() = sessionManager.getSession()?.did

    val uiState: StateFlow<FollowListUiState> =
        combine(_rawState, rawProfiles, profileShadowManager.revision) { state, profiles, _ ->
            val merged = profiles.map { p ->
                val shadow = profileShadowManager.shadow(p.did) ?: return@map p
                val updatedFollowing = when (val f = shadow.followingUri) {
                    null -> p.isFollowing
                    is ShadowUri.Pending -> true
                    is ShadowUri.Set -> true
                    ShadowUri.Cleared -> false
                }
                val updatedFollowUri = when (val f = shadow.followingUri) {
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
        if (currentKind == kind && (rawProfiles.value.isNotEmpty() || !_rawState.value.isLoading)) return
        currentKind = kind
        load(reset = true)
    }

    fun loadMore() {
        if (_rawState.value.isLoading || _rawState.value.isLoadingMore || !_rawState.value.hasMore) return
        load(reset = false)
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
                profileRepository.followUser(profileDid).onSuccess { newUri ->
                    profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Set(newUri)) }
                }.onFailure {
                    profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Cleared) }
                }
            }
        }
    }

    private fun load(reset: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (reset) {
                _rawState.update { it.copy(isLoading = true, error = null) }
            } else {
                _rawState.update { it.copy(isLoadingMore = true, error = null) }
            }

            val cursor = if (reset) null else _rawState.value.cursor
            val result = when (currentKind) {
                FollowListKind.FOLLOWERS -> profileRepository.getFollowers(did, cursor)
                FollowListKind.FOLLOWING -> profileRepository.getFollowing(did, cursor)
                FollowListKind.KNOWN_FOLLOWERS -> profileRepository.getKnownFollowers(did, cursor)
            }

            result.onSuccess { page ->
                val current = if (reset) emptyList() else rawProfiles.value
                rawProfiles.value = current + page.profiles
                _rawState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        cursor = page.cursor,
                        hasMore = page.hasMore,
                    )
                }
            }.onFailure { error ->
                _rawState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        error = error.message ?: "Failed to load ${currentKind.title.lowercase()}",
                    )
                }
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

    LaunchedEffect(listState) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - 5
        }.collect { nearEnd ->
            if (nearEnd && state.hasMore && !state.isLoading && !state.isLoadingMore) {
                viewModel.loadMore()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(kind.title, style = expressiveTopAppBarTitleStyle()) },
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
    ) { padding ->
        when {
            state.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            state.error != null && state.profiles.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = state.error ?: "An error occurred",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                    FilledTonalButton(
                        onClick = { viewModel.initialize(kind) },
                        shape = CircleShape,
                        modifier = Modifier.padding(top = 16.dp),
                    ) {
                        Text("Retry")
                    }
                }
            }

            state.profiles.isEmpty() -> {
                val emptyMessage = when (kind) {
                    FollowListKind.FOLLOWERS -> "This user doesn't have any followers."
                    FollowListKind.FOLLOWING -> "This user isn't following anyone."
                    FollowListKind.KNOWN_FOLLOWERS -> "No known followers."
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Text(
                            text = emptyMessage,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        )
                    }
                }
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(
                        items = state.profiles,
                        key = { it.did },
                    ) { profile ->
                        ProfileRow(
                            profile = profile,
                            showFollowButton = profile.did != viewModel.currentDid,
                            onClick = { onProfileClick(profile.did) },
                            onToggleFollow = { viewModel.toggleFollow(profile) },
                        )
                    }

                    if (state.isLoadingMore) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}
