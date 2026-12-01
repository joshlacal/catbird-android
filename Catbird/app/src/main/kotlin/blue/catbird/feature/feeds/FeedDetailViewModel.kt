package blue.catbird.feature.feeds

import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.domain.model.toDisplayCount
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedLike
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import javax.inject.Inject

data class FeedDetailUiState(
    val generator: AppBskyFeedDefsGeneratorView? = null,
    val likeUri: String? = null,
    val likeCount: Int = 0,
    val isSaved: Boolean = false,
    val isPinned: Boolean = false,
    val isMutationPending: Boolean = false,
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class FeedDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val client: ATProtoClient,
    private val feedRepository: FeedRepository,
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    val feedUri: String = savedStateHandle.get<String>("feedUri") ?: ""

    private val _uiState = MutableStateFlow(FeedDetailUiState())
    val uiState: StateFlow<FeedDetailUiState> = _uiState.asStateFlow()

    init {
        if (feedUri.isNotBlank()) {
            loadGenerator()
            observeSavedStatus()
        } else {
            _uiState.value = FeedDetailUiState(error = "No feed URI provided", isLoading = false)
        }
    }

    private fun loadGenerator() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            feedRepository.getFeedGenerator(feedUri)
                .onSuccess { view ->
                    _uiState.value = _uiState.value.copy(
                        generator = view,
                        likeUri = view.viewer?.like?.value,
                        likeCount = view.likeCount?.toDisplayCount() ?: 0,
                        isLoading = false,
                    )
                }
                .onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        error = err.message ?: "Failed to load feed generator",
                        isLoading = false,
                    )
                }
        }
    }

    private fun observeSavedStatus() {
        viewModelScope.launch {
            preferencesRepository.preferences.collectLatest { prefs ->
                val savedFeed = prefs.savedFeeds.firstOrNull { it.value == feedUri }
                _uiState.value = _uiState.value.copy(
                    isSaved = savedFeed != null,
                    isPinned = savedFeed?.pinned == true,
                )
            }
        }
    }

    fun toggleLike() {
        val gen = _uiState.value.generator ?: return
        val currentLikeUri = _uiState.value.likeUri
        val currentLikeCount = _uiState.value.likeCount
        val myDid = client.getDid() ?: return

        viewModelScope.launch {
            if (currentLikeUri != null) {
                // Optimistic unlike
                _uiState.value = _uiState.value.copy(likeUri = null, likeCount = (currentLikeCount - 1).coerceAtLeast(0))
                try {
                    val rkey = currentLikeUri.substringAfterLast('/')
                    client.com.atproto.repo.deleteRecord(
                        ComAtprotoRepoDeleteRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse("app.bsky.feed.like"),
                            rkey = rkey,
                        )
                    )
                } catch (e: Exception) {
                    Timber.w(e, "Failed to delete generator like")
                    // Rollback
                    _uiState.value = _uiState.value.copy(likeUri = currentLikeUri, likeCount = currentLikeCount)
                }
            } else {
                // Optimistic like
                val tempLikeUri = "pending"
                _uiState.value = _uiState.value.copy(likeUri = tempLikeUri, likeCount = currentLikeCount.adjustDisplayCount(1))
                try {
                    val record = buildJsonObject {
                        put("\$type", "app.bsky.feed.like")
                        put("subject", buildJsonObject {
                            put("uri", gen.uri.value)
                            put("cid", gen.cid.value)
                        })
                        put("createdAt", java.time.Instant.now().toString())
                    }
                    val response = client.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse("app.bsky.feed.like"),
                            record = record,
                        )
                    )
                    val newUri = response.data?.uri?.value
                    _uiState.value = _uiState.value.copy(likeUri = newUri)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to create generator like")
                    // Rollback
                    _uiState.value = _uiState.value.copy(likeUri = null, likeCount = currentLikeCount)
                }
            }
        }
    }

    fun togglePinned() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isMutationPending = true)
            val prefs = preferencesRepository.preferences.value
            val existing = prefs.savedFeeds.firstOrNull { it.value == feedUri }
            if (existing != null) {
                preferencesRepository.updateSavedFeeds(listOf(existing.copy(pinned = !existing.pinned)))
            } else {
                preferencesRepository.addSavedFeeds(
                    listOf(
                        SavedFeed(
                            id = Tid.next(),
                            type = SavedFeedType.FEED,
                            value = feedUri,
                            pinned = true,
                        )
                    )
                )
            }
            _uiState.value = _uiState.value.copy(isMutationPending = false)
        }
    }

    fun toggleSaved() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isMutationPending = true)
            val prefs = preferencesRepository.preferences.value
            val existing = prefs.savedFeeds.firstOrNull { it.value == feedUri }
            if (existing != null) {
                preferencesRepository.removeSavedFeeds(listOf(existing.id))
            } else {
                preferencesRepository.addSavedFeeds(
                    listOf(
                        SavedFeed(
                            id = Tid.next(),
                            type = SavedFeedType.FEED,
                            value = feedUri,
                            pinned = false,
                        )
                    )
                )
            }
            _uiState.value = _uiState.value.copy(isMutationPending = false)
        }
    }

    fun getShareUrl(): String {
        val gen = _uiState.value.generator ?: return ""
        val rkey = gen.uri.value.substringAfterLast('/')
        return "https://bsky.app/profile/${gen.creator.handle}/feed/$rkey"
    }
}
