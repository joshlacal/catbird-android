package blue.catbird.feature.feeds

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
class FeedDetailViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val client: ATProtoClient,
        private val feedRepository: FeedRepository,
        private val preferencesRepository: PreferencesRepository,
    ) : ViewModel() {
        val feedUri: String = savedStateHandle.get<String>("feedUri") ?: ""

        private val _uiState = MutableStateFlow(FeedDetailUiState())
        val uiState: StateFlow<FeedDetailUiState> = _uiState.asStateFlow()

        /** User-facing feedback for header mutations (like, save, pin, remove); shown as a snackbar. */
        private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val messages: SharedFlow<String> = _messages.asSharedFlow()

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
                feedRepository
                    .getFeedGenerator(feedUri)
                    .onSuccess { view ->
                        _uiState.value =
                            _uiState.value.copy(
                                generator = view,
                                likeUri = view.viewer?.like?.value,
                                likeCount = view.likeCount?.toDisplayCount() ?: 0,
                                isLoading = false,
                            )
                    }.onFailure { err ->
                        Timber.e(err, "Failed to load feed generator $feedUri")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't load feed",
                                fallbackMessage = "We couldn't load this feed right now. Please try again.",
                            )
                        _uiState.value =
                            _uiState.value.copy(
                                error = mapped.message,
                                isLoading = false,
                            )
                    }
            }
        }

        private fun observeSavedStatus() {
            viewModelScope.launch {
                preferencesRepository.preferences.collectLatest { prefs ->
                    val savedFeed = prefs.savedFeeds.firstOrNull { it.value == feedUri }
                    _uiState.value =
                        _uiState.value.copy(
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
                        val response =
                            client.com.atproto.repo.deleteRecord(
                                ComAtprotoRepoDeleteRecordInput(
                                    repo = ATIdentifier.parse(myDid),
                                    collection = NSID.parse("app.bsky.feed.like"),
                                    rkey = rkey,
                                ),
                            )
                        if (response.responseCode !in 200..299) {
                            error("deleteRecord failed: HTTP ${response.responseCode}")
                        }
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to delete generator like")
                        // Rollback
                        _uiState.value = _uiState.value.copy(likeUri = currentLikeUri, likeCount = currentLikeCount)
                        _messages.tryEmit("Couldn't unlike this feed")
                    }
                } else {
                    // Optimistic like
                    val tempLikeUri = "pending"
                    _uiState.value = _uiState.value.copy(likeUri = tempLikeUri, likeCount = currentLikeCount.adjustDisplayCount(1))
                    try {
                        val record =
                            buildJsonObject {
                                put("\$type", "app.bsky.feed.like")
                                put(
                                    "subject",
                                    buildJsonObject {
                                        put("uri", gen.uri.value)
                                        put("cid", gen.cid.value)
                                    },
                                )
                                put(
                                    "createdAt",
                                    java.time.Instant
                                        .now()
                                        .toString(),
                                )
                            }
                        val response =
                            client.com.atproto.repo.createRecord(
                                ComAtprotoRepoCreateRecordInput(
                                    repo = ATIdentifier.parse(myDid),
                                    collection = NSID.parse("app.bsky.feed.like"),
                                    record = record,
                                ),
                            )
                        // A non-2xx response has no body: treat it as a failure instead of leaving the
                        // optimistic count in place with no like record.
                        val newUri =
                            response.data?.uri?.value
                                ?: error("createRecord failed: HTTP ${response.responseCode}")
                        _uiState.value = _uiState.value.copy(likeUri = newUri)
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to create generator like")
                        // Rollback
                        _uiState.value = _uiState.value.copy(likeUri = null, likeCount = currentLikeCount)
                        _messages.tryEmit("Couldn't like this feed")
                    }
                }
            }
        }

        fun togglePinned() {
            mutateSavedFeeds(failureMessage = "Couldn't update pinned feeds") {
                val existing =
                    preferencesRepository.preferences.value.savedFeeds
                        .firstOrNull { it.value == feedUri }
                if (existing != null) {
                    preferencesRepository.updateSavedFeeds(listOf(existing.copy(pinned = !existing.pinned)))
                } else {
                    preferencesRepository.addSavedFeeds(listOf(newSavedFeed(pinned = true)))
                }
            }
        }

        fun toggleSaved() {
            mutateSavedFeeds(failureMessage = "Couldn't update saved feeds") {
                val existing =
                    preferencesRepository.preferences.value.savedFeeds
                        .firstOrNull { it.value == feedUri }
                if (existing != null) {
                    preferencesRepository.removeSavedFeeds(listOf(existing.id))
                } else {
                    preferencesRepository.addSavedFeeds(listOf(newSavedFeed(pinned = false)))
                }
            }
        }

        /** "Remove feed" on the feed-unavailable error state: drop it from saved feeds if present. */
        fun removeFromSavedFeeds() {
            val existing =
                preferencesRepository.preferences.value.savedFeeds
                    .firstOrNull { it.value == feedUri }
            if (existing == null) {
                _messages.tryEmit("This feed isn't in your saved feeds")
                return
            }
            mutateSavedFeeds(
                failureMessage = "Couldn't remove this feed",
                successMessage = "Removed from your feeds",
            ) {
                preferencesRepository.removeSavedFeeds(listOf(existing.id))
            }
        }

        private fun newSavedFeed(pinned: Boolean) =
            SavedFeed(
                id = Tid.next(),
                type = SavedFeedType.FEED,
                value = feedUri,
                pinned = pinned,
            )

        private fun mutateSavedFeeds(
            failureMessage: String,
            successMessage: String? = null,
            block: suspend () -> Result<Unit>,
        ) {
            if (_uiState.value.isMutationPending) return
            _uiState.value = _uiState.value.copy(isMutationPending = true)
            viewModelScope.launch {
                block()
                    .onSuccess { successMessage?.let { _messages.tryEmit(it) } }
                    .onFailure { e ->
                        Timber.w(e, failureMessage)
                        _messages.tryEmit(failureMessage)
                    }
                _uiState.value = _uiState.value.copy(isMutationPending = false)
            }
        }

        fun getShareUrl(): String {
            val gen = _uiState.value.generator ?: return ""
            return blue.catbird.util.ShareUtils.feedShareUrl(
                creatorHandle = gen.creator.handle.toString(),
                creatorDid = gen.creator.did.toString(),
                feedUri = gen.uri.value,
            )
        }
    }
