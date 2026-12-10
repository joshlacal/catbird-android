package blue.catbird.feature.feeds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SavedFeedsEditorUiState(
    val pinned: List<FeedSourceInfo> = emptyList(),
    val saved: List<FeedSourceInfo> = emptyList(),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val hasUnsavedChanges: Boolean = false,
    val error: String? = null,
)

sealed interface SavedFeedsEditorEvent {
    data class Success(
        val message: String,
    ) : SavedFeedsEditorEvent

    data class Error(
        val message: String,
    ) : SavedFeedsEditorEvent
}

@HiltViewModel
class SavedFeedsEditorViewModel
    @Inject
    constructor(
        private val preferencesRepository: PreferencesRepository,
        private val hydrator: SavedFeedsHydrator,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(SavedFeedsEditorUiState())
        val uiState: StateFlow<SavedFeedsEditorUiState> = _uiState.asStateFlow()

        private val _events = MutableSharedFlow<SavedFeedsEditorEvent>()
        val events: SharedFlow<SavedFeedsEditorEvent> = _events.asSharedFlow()

        private var initialFeedIds: List<Pair<String, Boolean>> = emptyList()

        init {
            loadFeeds()
        }

        fun loadFeeds() {
            viewModelScope.launch {
                _uiState.value = _uiState.value.copy(isLoading = true, error = null)
                val prefs = preferencesRepository.preferences.first()
                val allSaved = prefs.savedFeeds
                initialFeedIds = allSaved.map { it.id to it.pinned }

                val pinnedRaw = allSaved.filter { it.pinned }
                val savedRaw = allSaved.filter { !it.pinned }

                // Hydrate both sections concurrently; each keeps its own preference order.
                val (pinnedInfos, savedInfos) =
                    coroutineScope {
                        val pinned = async { hydrator.hydrate(pinnedRaw).getOrDefault(emptyList()) }
                        val saved = async { hydrator.hydrate(savedRaw).getOrDefault(emptyList()) }
                        pinned.await() to saved.await()
                    }

                _uiState.value =
                    _uiState.value.copy(
                        pinned = pinnedInfos,
                        saved = savedInfos,
                        isLoading = false,
                        hasUnsavedChanges = false,
                    )
            }
        }

        fun movePinned(
            fromIndex: Int,
            toIndex: Int,
        ) {
            val currentPinned = _uiState.value.pinned.toMutableList()
            if (fromIndex !in currentPinned.indices || toIndex !in currentPinned.indices) return
            val item = currentPinned.removeAt(fromIndex)
            currentPinned.add(toIndex, item)
            _uiState.value =
                _uiState.value.copy(
                    pinned = currentPinned,
                    hasUnsavedChanges = checkHasChanges(currentPinned, _uiState.value.saved),
                )
        }

        fun unpinFeed(feed: FeedSourceInfo) {
            val currentPinned = _uiState.value.pinned.toMutableList()
            val currentSaved = _uiState.value.saved.toMutableList()
            currentPinned.removeAll { it.uri == feed.uri && it.savedFeed?.id == feed.savedFeed?.id }
            currentSaved.add(feed)
            _uiState.value =
                _uiState.value.copy(
                    pinned = currentPinned,
                    saved = currentSaved,
                    hasUnsavedChanges = checkHasChanges(currentPinned, currentSaved),
                )
        }

        fun pinFeed(feed: FeedSourceInfo) {
            val currentPinned = _uiState.value.pinned.toMutableList()
            val currentSaved = _uiState.value.saved.toMutableList()
            currentSaved.removeAll { it.uri == feed.uri && it.savedFeed?.id == feed.savedFeed?.id }
            currentPinned.add(feed)
            _uiState.value =
                _uiState.value.copy(
                    pinned = currentPinned,
                    saved = currentSaved,
                    hasUnsavedChanges = checkHasChanges(currentPinned, currentSaved),
                )
        }

        fun removeFeed(feed: FeedSourceInfo) {
            val currentSaved = _uiState.value.saved.toMutableList()
            currentSaved.removeAll { it.uri == feed.uri && it.savedFeed?.id == feed.savedFeed?.id }
            _uiState.value =
                _uiState.value.copy(
                    saved = currentSaved,
                    hasUnsavedChanges = checkHasChanges(_uiState.value.pinned, currentSaved),
                )
        }

        fun addRecommendedFeeds() {
            viewModelScope.launch {
                val recommended =
                    listOf(
                        SavedFeed(
                            id = Tid.next(),
                            type = SavedFeedType.TIMELINE,
                            value = "following",
                            pinned = true,
                        ),
                        SavedFeed(
                            id = Tid.next(),
                            type = SavedFeedType.FEED,
                            value = FeedConstants.DISCOVER_FEED_URI,
                            pinned = true,
                        ),
                    )
                preferencesRepository
                    .addSavedFeeds(recommended)
                    .onSuccess {
                        _events.emit(SavedFeedsEditorEvent.Success("Recommended feeds added"))
                        loadFeeds()
                    }.onFailure {
                        _events.emit(SavedFeedsEditorEvent.Error(it.message ?: "Failed to add feeds"))
                    }
            }
        }

        fun addFollowingFeed() {
            viewModelScope.launch {
                val following =
                    SavedFeed(
                        id = Tid.next(),
                        type = SavedFeedType.TIMELINE,
                        value = "following",
                        pinned = true,
                    )
                preferencesRepository
                    .addSavedFeeds(listOf(following))
                    .onSuccess {
                        _events.emit(SavedFeedsEditorEvent.Success("Following feed added"))
                        loadFeeds()
                    }.onFailure {
                        _events.emit(SavedFeedsEditorEvent.Error(it.message ?: "Failed to add feed"))
                    }
            }
        }

        fun save() {
            if (_uiState.value.isSaving) return
            viewModelScope.launch {
                _uiState.value = _uiState.value.copy(isSaving = true)

                val committed =
                    _uiState.value.pinned.mapNotNull {
                        it.savedFeed?.copy(pinned = true)
                    } +
                        _uiState.value.saved.mapNotNull {
                            it.savedFeed?.copy(pinned = false)
                        }

                preferencesRepository
                    .overwriteSavedFeeds(committed)
                    .onSuccess {
                        _uiState.value =
                            _uiState.value.copy(
                                isSaving = false,
                                hasUnsavedChanges = false,
                            )
                        initialFeedIds = committed.map { it.id to it.pinned }
                        _events.emit(SavedFeedsEditorEvent.Success("Feeds updated!"))
                    }.onFailure {
                        _uiState.value = _uiState.value.copy(isSaving = false)
                        _events.emit(SavedFeedsEditorEvent.Error(it.message ?: "Failed to update feeds"))
                    }
            }
        }

        private fun checkHasChanges(
            pinned: List<FeedSourceInfo>,
            saved: List<FeedSourceInfo>,
        ): Boolean {
            val currentIds =
                pinned.mapNotNull { it.savedFeed?.id to true } +
                    saved.mapNotNull { it.savedFeed?.id to false }
            return currentIds != initialFeedIds
        }
    }
