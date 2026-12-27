package blue.catbird.feature.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ListSubscriptionRepository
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

sealed interface ModerationListsUiState {
    data object Loading : ModerationListsUiState
    data class Success(
        val ownModLists: List<AppList>,
        val subscribedModLists: List<AppList>,
        val isRefreshing: Boolean = false,
    ) : ModerationListsUiState
    data class Error(val message: String) : ModerationListsUiState
}

@HiltViewModel
class ModerationListsViewModel @Inject constructor(
    private val listRepository: ListRepository,
    private val listSubscriptionRepository: ListSubscriptionRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ModerationListsUiState>(ModerationListsUiState.Loading)
    val uiState: StateFlow<ModerationListsUiState> = _uiState.asStateFlow()

    init {
        loadLists()
    }

    fun loadLists() {
        viewModelScope.launch {
            val currentDid = sessionManager.getSession()?.did
            if (currentDid == null) {
                _uiState.value = ModerationListsUiState.Error("No active session")
                return@launch
            }

            _uiState.value = ModerationListsUiState.Loading

            val ownListsResult = listRepository.getAllUserLists(currentDid)
            val subscribedResult = listSubscriptionRepository.getSubscribedModLists()

            if (ownListsResult.isSuccess && subscribedResult.isSuccess) {
                val own = ownListsResult.getOrDefault(emptyList())
                    .filter { it.purpose == ListPurpose.MOD_LIST }
                val ownUris = own.map { it.uri }.toSet()
                val subscribed = subscribedResult.getOrDefault(emptyList())
                    .filterNot { it.uri in ownUris }

                _uiState.value = ModerationListsUiState.Success(
                    ownModLists = own,
                    subscribedModLists = subscribed,
                )
            } else {
                val err = ownListsResult.exceptionOrNull() ?: subscribedResult.exceptionOrNull()
                Timber.e(err, "Failed to load moderation lists")
                val mapped =
                    UiErrorMapper.map(
                        throwable = err ?: IllegalStateException("Failed to load moderation lists"),
                        fallbackTitle = "Couldn't load moderation lists",
                        fallbackMessage = "We couldn't load your moderation lists right now. Please try again.",
                    )
                _uiState.value = ModerationListsUiState.Error(mapped.message)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val currentDid = sessionManager.getSession()?.did ?: return@launch
            val currentState = _uiState.value as? ModerationListsUiState.Success
            if (currentState != null) {
                _uiState.value = currentState.copy(isRefreshing = true)
            }

            val ownListsResult = listRepository.getAllUserLists(currentDid)
            val subscribedResult = listSubscriptionRepository.getSubscribedModLists()

            if (ownListsResult.isSuccess && subscribedResult.isSuccess) {
                val own = ownListsResult.getOrDefault(emptyList())
                    .filter { it.purpose == ListPurpose.MOD_LIST }
                val ownUris = own.map { it.uri }.toSet()
                val subscribed = subscribedResult.getOrDefault(emptyList())
                    .filterNot { it.uri in ownUris }

                _uiState.value = ModerationListsUiState.Success(
                    ownModLists = own,
                    subscribedModLists = subscribed,
                    isRefreshing = false,
                )
            } else {
                if (currentState != null) {
                    _uiState.value = currentState.copy(isRefreshing = false)
                }
            }
        }
    }

    fun createList(
        name: String,
        description: String?,
        avatar: ByteArray? = null,
        onSuccess: (String) -> Unit = {},
        onFailure: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            listRepository.createList(
                name = name,
                purpose = ListPurpose.MOD_LIST,
                description = description,
                avatar = avatar,
            ).fold(
                onSuccess = { uri ->
                    refresh()
                    onSuccess(uri)
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to create mod list")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't create moderation list",
                            fallbackMessage = "We couldn't create this moderation list right now. Please try again.",
                        )
                    onFailure(mapped.message)
                },
            )
        }
    }

    fun muteList(listUri: String) {
        viewModelScope.launch {
            listSubscriptionRepository.muteList(listUri).onSuccess { refresh() }
        }
    }

    fun unmuteList(listUri: String) {
        viewModelScope.launch {
            listSubscriptionRepository.unmuteList(listUri).onSuccess { refresh() }
        }
    }

    fun blockList(listUri: String) {
        viewModelScope.launch {
            listSubscriptionRepository.blockList(listUri).onSuccess { refresh() }
        }
    }

    fun unblockList(blockedUri: String) {
        viewModelScope.launch {
            listSubscriptionRepository.unblockList(blockedUri).onSuccess { refresh() }
        }
    }
}
