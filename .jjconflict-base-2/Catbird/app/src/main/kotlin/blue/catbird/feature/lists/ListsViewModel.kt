package blue.catbird.feature.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

sealed interface ListsUiState {
    data object Loading : ListsUiState
    data class Success(
        val curateLists: List<AppList>,
        val modLists: List<AppList>,
        val referenceLists: List<AppList>,
        val isRefreshing: Boolean = false,
        val cursor: String? = null,
        val hasMore: Boolean = false,
    ) : ListsUiState
    data class Error(val message: String) : ListsUiState
}

@HiltViewModel
class ListsViewModel @Inject constructor(
    private val listRepository: ListRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ListsUiState>(ListsUiState.Loading)
    val uiState: StateFlow<ListsUiState> = _uiState.asStateFlow()

    private var allLists = mutableListOf<AppList>()

    init {
        loadLists()
    }

    fun loadLists() {
        viewModelScope.launch {
            _uiState.value = ListsUiState.Loading
            val actor = sessionManager.getSession()?.did
            if (actor == null) {
                _uiState.value = ListsUiState.Error("Not logged in")
                return@launch
            }
            listRepository.getUserLists(actor).fold(
                onSuccess = { page ->
                    allLists.clear()
                    allLists.addAll(page.lists)
                    _uiState.value = groupLists(
                        cursor = page.cursor,
                        hasMore = page.hasMore,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load lists")
                    _uiState.value = ListsUiState.Error(e.message ?: "Failed to load lists")
                },
            )
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val current = _uiState.value
            if (current is ListsUiState.Success) {
                _uiState.value = current.copy(isRefreshing = true)
            }
            val actor = sessionManager.getSession()?.did ?: return@launch
            listRepository.getUserLists(actor).fold(
                onSuccess = { page ->
                    allLists.clear()
                    allLists.addAll(page.lists)
                    _uiState.value = groupLists(
                        cursor = page.cursor,
                        hasMore = page.hasMore,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to refresh lists")
                    if (current is ListsUiState.Success) {
                        _uiState.value = current.copy(isRefreshing = false)
                    }
                },
            )
        }
    }

    fun loadMore() {
        val current = _uiState.value as? ListsUiState.Success ?: return
        if (!current.hasMore || current.cursor == null) return

        viewModelScope.launch {
            val actor = sessionManager.getSession()?.did ?: return@launch
            listRepository.getUserLists(actor, current.cursor).fold(
                onSuccess = { page ->
                    allLists.addAll(page.lists)
                    _uiState.value = groupLists(
                        cursor = page.cursor,
                        hasMore = page.hasMore,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load more lists")
                },
            )
        }
    }

    fun createList(
        name: String,
        purpose: ListPurpose,
        description: String?,
        onSuccess: () -> Unit = {},
        onFailure: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            listRepository.createList(name, purpose, description).fold(
                onSuccess = {
                    refresh()
                    onSuccess()
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to create list")
                    onFailure(e.message ?: "Failed to create list")
                },
            )
        }
    }

    fun updateList(
        listUri: String,
        name: String,
        description: String?,
        onSuccess: () -> Unit = {},
        onFailure: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            listRepository.updateList(listUri, name, description).fold(
                onSuccess = {
                    refresh()
                    onSuccess()
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to update list")
                    onFailure(e.message ?: "Failed to update list")
                },
            )
        }
    }

    fun deleteList(uri: String) {
        val current = _uiState.value
        if (current !is ListsUiState.Success) return

        // Capture previous state
        val backupLists = allLists.toList()
        
        // Optimistic delete
        allLists.removeAll { it.uri == uri }
        _uiState.value = groupLists(
            cursor = current.cursor,
            hasMore = current.hasMore,
        )

        viewModelScope.launch {
            listRepository.deleteList(uri).fold(
                onSuccess = {
                    // Confirmed, no need to revert
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to delete list, reverting")
                    allLists.clear()
                    allLists.addAll(backupLists)
                    _uiState.value = groupLists(
                        cursor = current.cursor,
                        hasMore = current.hasMore,
                    )
                },
            )
        }
    }

    private fun groupLists(
        cursor: String?,
        hasMore: Boolean,
    ): ListsUiState.Success {
        return ListsUiState.Success(
            curateLists = allLists.filter { it.purpose == ListPurpose.CURATE_LIST },
            modLists = allLists.filter { it.purpose == ListPurpose.MOD_LIST },
            referenceLists = allLists.filter { it.purpose == ListPurpose.REFERENCE_LIST },
            cursor = cursor,
            hasMore = hasMore,
        )
    }
}
