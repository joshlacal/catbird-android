package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.TypeaheadProfile
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NewConversationUiState(
    val query: String = "",
    val searchResults: List<TypeaheadProfile> = emptyList(),
    val selectedParticipants: List<TypeaheadProfile> = emptyList(),
    val groupName: String = "",
    val isSearching: Boolean = false,
    val isCreating: Boolean = false,
    val error: String? = null,
    val createdConversationId: String? = null,
)

@HiltViewModel
class NewConversationViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NewConversationUiState())
    val uiState: StateFlow<NewConversationUiState> = _uiState

    private var searchJob: Job? = null

    fun updateQuery(query: String) {
        _uiState.value = _uiState.value.copy(query = query)
        searchJob?.cancel()
        if (query.length < 2) {
            _uiState.value = _uiState.value.copy(searchResults = emptyList(), isSearching = false)
            return
        }
        searchJob = viewModelScope.launch {
            delay(300) // debounce
            _uiState.value = _uiState.value.copy(isSearching = true)
            searchRepository.searchActorsTypeahead(query, limit = 10)
                .onSuccess { results ->
                    val selectedDids = _uiState.value.selectedParticipants.map { it.did }.toSet()
                    _uiState.value = _uiState.value.copy(
                        searchResults = results.filter { it.did !in selectedDids },
                        isSearching = false,
                    )
                }
                .onFailure {
                    _uiState.value = _uiState.value.copy(isSearching = false)
                }
        }
    }

    fun selectParticipant(profile: TypeaheadProfile) {
        val current = _uiState.value
        if (current.selectedParticipants.any { it.did == profile.did }) return
        _uiState.value = current.copy(
            selectedParticipants = current.selectedParticipants + profile,
            searchResults = current.searchResults.filter { it.did != profile.did },
            query = "",
        )
    }

    fun removeParticipant(did: String) {
        val current = _uiState.value
        _uiState.value = current.copy(
            selectedParticipants = current.selectedParticipants.filter { it.did != did },
        )
    }

    fun updateGroupName(name: String) {
        _uiState.value = _uiState.value.copy(groupName = name)
    }

    fun createConversation() {
        val state = _uiState.value
        if (state.selectedParticipants.isEmpty() || state.isCreating) return

        // P0-1: bridge.createConversation() is a sync UniFFI call that
        // chains into MLSPlatformLayer's runBlocking callbacks (HTTP +
        // Room). Must dispatch off the Main thread.
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = state.copy(isCreating = true, error = null)
            try {
                val bridge = mlsClient.getClientBridge()
                val name = state.groupName.takeIf { it.isNotBlank() }
                val participantDids = state.selectedParticipants.map { it.did }
                val conversation = guardFfi("CatbirdClientBridge.createConversation") {
                    bridge.createConversation(name, participantDids)
                }
                _uiState.value = _uiState.value.copy(
                    isCreating = false,
                    createdConversationId = conversation.id,
                )
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    isCreating = false,
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isCreating = false,
                    error = e.message ?: "Failed to create conversation",
                )
            }
        }
    }
}
