package blue.catbird.ui.conversation

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.services.mls.MLSAPIClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchResultUiModel(
    val did: String,
    val displayName: String?,
    val handle: String,
    val avatarUrl: String?,
    val isAlreadyMember: Boolean
)

data class AddMemberUiState(
    val searchQuery: String = "",
    val searchResults: List<SearchResultUiModel> = emptyList(),
    val isSearching: Boolean = false,
    val isAdding: Boolean = false,
    val error: String? = null,
    val addSuccess: Boolean = false
)

@OptIn(FlowPreview::class)
@HiltViewModel
class AddMemberViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val profileRepository: ProfileRepository,
    private val messagingRepository: MessagingRepository,
    private val mlsAPIClient: MLSAPIClient,
    private val authRepository: AuthRepository
) : ViewModel() {

    companion object {
        private const val TAG = "AddMemberVM"
    }

    private val conversationId: String = savedStateHandle.get<String>("conversationId")
        ?: throw IllegalArgumentException("conversationId is required")

    private val currentUserDid: String?
        get() = (authRepository.authState.value as? AuthState.Authenticated)?.did

    private val _uiState = MutableStateFlow(AddMemberUiState())
    val uiState: StateFlow<AddMemberUiState> = _uiState.asStateFlow()

    private val _searchQuery = MutableStateFlow("")

    private var existingMemberDids: Set<String> = emptySet()

    init {
        loadExistingMembers()
        observeSearchQuery()
    }

    private fun loadExistingMembers() {
        viewModelScope.launch {
            val did = currentUserDid ?: return@launch
            messagingRepository.getMembersFlow(did, conversationId)
                .collectLatest { members ->
                    existingMemberDids = members
                        .filter { it.isActive }
                        .map { it.did }
                        .toSet()
                }
        }
    }

    private fun observeSearchQuery() {
        viewModelScope.launch {
            _searchQuery
                .debounce(300)
                .distinctUntilChanged()
                .filter { it.isNotBlank() }
                .collectLatest { query ->
                    performSearch(query)
                }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        _searchQuery.value = query
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
        }
    }

    private suspend fun performSearch(query: String) {
        _uiState.update { it.copy(isSearching = true, error = null) }
        try {
            val actors = profileRepository.searchProfiles(
                query = query.trim(),
                limit = 20
            )

            val results = actors.map { actor ->
                SearchResultUiModel(
                    did = actor.did,
                    displayName = actor.displayName,
                    handle = actor.handle,
                    avatarUrl = actor.avatarUrl,
                    isAlreadyMember = existingMemberDids.contains(actor.did)
                )
            }

            _uiState.update {
                it.copy(searchResults = results, isSearching = false)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Search failed", e)
            _uiState.update {
                it.copy(isSearching = false, error = "Search failed: ${e.message}")
            }
        }
    }

    fun addMember(did: String) {
        val myDid = currentUserDid ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isAdding = true, error = null) }
            try {
                val result = messagingRepository.addMembers(myDid, conversationId, listOf(did))
                if (result.isSuccess) {
                    _uiState.update { it.copy(isAdding = false, addSuccess = true) }
                } else {
                    val errorMsg = result.exceptionOrNull()?.message ?: "Failed to add member"
                    _uiState.update { it.copy(isAdding = false, error = errorMsg) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to add member", e)
                _uiState.update { it.copy(isAdding = false, error = e.message) }
            }
        }
    }
}
