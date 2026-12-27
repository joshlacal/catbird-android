package blue.catbird.feature.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.error.UiErrorMapper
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
        val isRefreshing: Boolean = false,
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

    init {
        loadLists()
    }

    fun loadLists() {
        viewModelScope.launch {
            val currentDid = sessionManager.getSession()?.did
            if (currentDid == null) {
                _uiState.value = ListsUiState.Error("No active session")
                return@launch
            }

            _uiState.value = ListsUiState.Loading
            listRepository.getAllUserLists(currentDid).fold(
                onSuccess = { lists ->
                    val curateOnly = lists.filter { it.purpose == ListPurpose.CURATE_LIST }
                    _uiState.value = ListsUiState.Success(curateLists = curateOnly)
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load lists")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't load lists",
                            fallbackMessage = "We couldn't load your lists right now. Please try again.",
                        )
                    _uiState.value = ListsUiState.Error(mapped.message)
                },
            )
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val currentDid = sessionManager.getSession()?.did ?: return@launch
            val currentState = _uiState.value as? ListsUiState.Success
            if (currentState != null) {
                _uiState.value = currentState.copy(isRefreshing = true)
            }

            listRepository.getAllUserLists(currentDid).fold(
                onSuccess = { lists ->
                    val curateOnly = lists.filter { it.purpose == ListPurpose.CURATE_LIST }
                    _uiState.value = ListsUiState.Success(
                        curateLists = curateOnly,
                        isRefreshing = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to refresh lists")
                    if (currentState != null) {
                        _uiState.value = currentState.copy(isRefreshing = false)
                    } else {
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Couldn't refresh lists",
                                fallbackMessage = "We couldn't refresh your lists right now. Please try again.",
                            )
                        _uiState.value = ListsUiState.Error(mapped.message)
                    }
                },
            )
        }
    }

    fun createList(
        name: String,
        purpose: ListPurpose,
        description: String?,
        avatar: ByteArray? = null,
        onSuccess: (String) -> Unit = {},
        onFailure: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            listRepository.createList(name, purpose, description, avatar).fold(
                onSuccess = { newUri ->
                    refresh()
                    onSuccess(newUri)
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to create list")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't create list",
                            fallbackMessage = "We couldn't create this list right now. Please try again.",
                        )
                    onFailure(mapped.message)
                },
            )
        }
    }

    fun updateList(
        listUri: String,
        name: String,
        description: String?,
        avatar: ByteArray? = null,
        clearAvatar: Boolean = false,
        onSuccess: () -> Unit = {},
        onFailure: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            listRepository.updateList(listUri, name, description, avatar, clearAvatar).fold(
                onSuccess = {
                    refresh()
                    onSuccess()
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to update list")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't update list",
                            fallbackMessage = "We couldn't update this list right now. Please try again.",
                        )
                    onFailure(mapped.message)
                },
            )
        }
    }

    fun deleteList(uri: String) {
        viewModelScope.launch {
            val currentState = _uiState.value as? ListsUiState.Success ?: return@launch
            val previousLists = currentState.curateLists
            _uiState.value = currentState.copy(
                curateLists = previousLists.filterNot { it.uri == uri }
            )

            listRepository.deleteList(uri).onFailure { e ->
                Timber.e(e, "Failed to delete list: $uri")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't delete list",
                        fallbackMessage = "We couldn't delete this list right now. Please try again.",
                    )
                _uiState.value = (_uiState.value as? ListsUiState.Success)?.copy(
                    curateLists = previousLists
                ) ?: ListsUiState.Error(mapped.message)
            }
        }
    }
}
