package blue.catbird.feature.feeds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.FeedLibraryChanged
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.SavedFeedLibrary
import blue.catbird.data.prefs.UnsupportedFeedLibrary
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

internal const val INCOMPLETE_FEEDS_MESSAGE = "Some feeds or lists didn’t load. Your library is unchanged."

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
        val closeEditor: Boolean,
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

        private var library: SavedFeedLibrary? = null
        private val canEdit: Boolean get() = library != null && !_uiState.value.isSaving

        init {
            loadFeeds()
        }

        fun loadFeeds() {
            library = null
            _uiState.value = SavedFeedsEditorUiState()
            viewModelScope.launch {
                val result = preferencesRepository.loadFeedLibrary()
                val snapshot = result.getOrNull()
                ensureActive()
                if (snapshot == null) {
                    pauseEditing(result.exceptionOrNull())
                    return@launch
                }
                val (pinned, saved) = snapshot.feeds.partition { it.pinned }
                val (pinnedInfos, savedInfos) =
                    coroutineScope {
                        val first = async { hydrator.completeSection(pinned) }
                        val second = async { hydrator.completeSection(saved) }
                        first.await() to second.await()
                    }
                if (pinnedInfos == null || savedInfos == null) {
                    _uiState.value =
                        SavedFeedsEditorUiState(
                            isLoading = false,
                            error = INCOMPLETE_FEEDS_MESSAGE,
                        )
                    return@launch
                }
                library = snapshot
                _uiState.value = SavedFeedsEditorUiState(pinned = pinnedInfos, saved = savedInfos, isLoading = false)
            }
        }

        fun movePinned(
            fromIndex: Int,
            toIndex: Int,
        ) {
            if (!canEdit) return
            val currentPinned = _uiState.value.pinned.toMutableList()
            if (fromIndex !in currentPinned.indices || toIndex !in currentPinned.indices) return
            val item = currentPinned.removeAt(fromIndex)
            currentPinned.add(toIndex, item)
            _uiState.value =
                _uiState.value.copy(
                    pinned = currentPinned,
                    hasUnsavedChanges = library.hasChanges(currentPinned, _uiState.value.saved),
                )
        }

        fun unpinFeed(feed: FeedSourceInfo) {
            if (!canEdit) return
            val currentPinned = _uiState.value.pinned.toMutableList()
            val currentSaved = _uiState.value.saved.toMutableList()
            currentPinned.removeAll { it.uri == feed.uri && it.savedFeed?.id == feed.savedFeed?.id }
            currentSaved.add(feed)
            _uiState.value =
                _uiState.value.copy(
                    pinned = currentPinned,
                    saved = currentSaved,
                    hasUnsavedChanges = library.hasChanges(currentPinned, currentSaved),
                )
        }

        fun pinFeed(feed: FeedSourceInfo) {
            if (!canEdit) return
            val currentPinned = _uiState.value.pinned.toMutableList()
            val currentSaved = _uiState.value.saved.toMutableList()
            currentSaved.removeAll { it.uri == feed.uri && it.savedFeed?.id == feed.savedFeed?.id }
            currentPinned.add(feed)
            _uiState.value =
                _uiState.value.copy(
                    pinned = currentPinned,
                    saved = currentSaved,
                    hasUnsavedChanges = library.hasChanges(currentPinned, currentSaved),
                )
        }

        fun removeFeed(feed: FeedSourceInfo) {
            if (!canEdit) return
            val currentSaved = _uiState.value.saved.toMutableList()
            currentSaved.removeAll { it.uri == feed.uri && it.savedFeed?.id == feed.savedFeed?.id }
            _uiState.value =
                _uiState.value.copy(
                    saved = currentSaved,
                    hasUnsavedChanges = library.hasChanges(_uiState.value.pinned, currentSaved),
                )
        }

        fun addRecommendedFeeds() {
            val recommended =
                listOf(
                    SavedFeed(Tid.next(), SavedFeedType.TIMELINE, "following", true),
                    SavedFeed(Tid.next(), SavedFeedType.FEED, FeedConstants.DISCOVER_FEED_URI, true),
                )
            addFeeds(recommended, "Recommended feeds added")
        }

        fun addFollowingFeed() {
            addFeeds(listOf(SavedFeed(Tid.next(), SavedFeedType.TIMELINE, "following", true)), "Following feed added")
        }

        private fun addFeeds(
            additions: List<SavedFeed>,
            message: String,
        ) {
            val snapshot = library ?: return
            if (_uiState.value.hasUnsavedChanges) return
            commit(snapshot.feeds + additions, message, closeEditor = false)
        }

        fun save() {
            val state = _uiState.value
            if (!state.hasUnsavedChanges) return
            val edits =
                state.pinned.map { checkNotNull(it.savedFeed).copy(pinned = true) } +
                    state.saved.map { checkNotNull(it.savedFeed).copy(pinned = false) }
            commit(edits, "Feeds updated!", closeEditor = true)
        }

        private fun commit(
            feeds: List<SavedFeed>,
            message: String,
            closeEditor: Boolean,
        ) {
            val snapshot = library ?: return
            if (!canEdit) return
            _uiState.value = _uiState.value.copy(isSaving = true)
            viewModelScope.launch {
                val result = preferencesRepository.overwriteSavedFeeds(snapshot, feeds)
                ensureActive()
                when (val failure = result.exceptionOrNull()) {
                    null -> {
                        library = snapshot.copy(feeds = feeds)
                        _uiState.value = _uiState.value.copy(isSaving = false, hasUnsavedChanges = false)
                        if (!closeEditor) loadFeeds()
                        _events.emit(SavedFeedsEditorEvent.Success(message, closeEditor))
                    }
                    is FeedLibraryChanged, is UnsupportedFeedLibrary -> pauseEditing(failure)
                    else -> {
                        _uiState.value = _uiState.value.copy(isSaving = false)
                        _events.emit(SavedFeedsEditorEvent.Error("Couldn’t update feeds. Try again."))
                    }
                }
            }
        }

        private fun pauseEditing(failure: Throwable?) {
            library = null
            val reason =
                when (failure) {
                    is UnsupportedFeedLibrary -> "This version of Catbird can’t edit every item in your library. Your feeds are unchanged."
                    is FeedLibraryChanged -> "Your account or feed library changed. Reload it before editing."
                    else -> "Couldn’t load your feed library. Try again before editing."
                }
            _uiState.value = SavedFeedsEditorUiState(isLoading = false, error = reason)
        }
    }

// The hydrator can return success while omitting an unavailable list.
private suspend fun SavedFeedsHydrator.completeSection(feeds: List<SavedFeed>): List<FeedSourceInfo>? =
    hydrate(feeds).getOrNull()?.takeIf { rows -> rows.map { it.savedFeed } == feeds }

private fun SavedFeedLibrary?.hasChanges(
    pinned: List<FeedSourceInfo>,
    saved: List<FeedSourceInfo>,
): Boolean {
    val (wasPinned, wasSaved) = this?.feeds?.partition { it.pinned } ?: return false
    return pinned.map { it.savedFeed?.id } != wasPinned.map { it.id } ||
        saved.map { it.savedFeed?.id } != wasSaved.map { it.id }
}
