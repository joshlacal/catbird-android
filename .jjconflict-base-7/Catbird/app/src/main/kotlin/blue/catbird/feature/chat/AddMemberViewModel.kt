package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MLSClient
import blue.catbird.mls.DirectRequestRepository
import kotlinx.coroutines.CancellationException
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

data class AddMemberUiState(
    val query: String = "",
    val searchResults: List<TypeaheadProfile> = emptyList(),
    val selectedParticipants: List<TypeaheadProfile> = emptyList(),
    val isSearching: Boolean = false,
    val isAdding: Boolean = false,
    val error: String? = null,
    val didAdd: Boolean = false,
    val noteDraftID: String? = null,
)

@HiltViewModel
class AddMemberViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val searchRepository: SearchRepository,
    private val memberDao: MemberDao,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val directRequests: DirectRequestRepository,
) : ViewModel() {

    private val owner = directRequests.owner()
    private val conversationId: String = savedStateHandle["conversationId"] ?: ""

    private val _uiState = MutableStateFlow(AddMemberUiState())
    val uiState: StateFlow<AddMemberUiState> = _uiState

    private var searchJob: Job? = null
    private var existingMemberDids: Set<String> = emptySet()

    init {
        loadExistingMembers()
    }

    private fun loadExistingMembers() {
        viewModelScope.launch {
            existingMemberDids = memberDao.getActiveMembersList(conversationId)
                .map { it.did }
                .toSet()
        }
    }

    fun updateQuery(query: String) {
        if (_uiState.value.isAdding || _uiState.value.didAdd) return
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
                        searchResults = results.filter {
                            it.did !in selectedDids && it.did !in existingMemberDids
                        },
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
        if (current.isAdding || current.didAdd) return
        if (current.selectedParticipants.any { it.did == profile.did }) return
        _uiState.value = current.copy(
            selectedParticipants = current.selectedParticipants + profile,
            searchResults = current.searchResults.filter { it.did != profile.did },
            query = "",
        )
    }

    fun removeParticipant(did: String) {
        val current = _uiState.value
        if (current.isAdding || current.didAdd) return
        _uiState.value = current.copy(
            selectedParticipants = current.selectedParticipants.filter { it.did != did },
        )
    }

    fun writeInvitationNote(recipientDID: String) {
        if (!_uiState.value.didAdd || _uiState.value.isAdding ||
            _uiState.value.selectedParticipants.none { it.did == recipientDID }) return
        _uiState.value = _uiState.value.copy(isAdding = true)
        viewModelScope.launch(ioDispatcher) {
            try {
                val draft = directRequests.createInvitationDraft(conversationId, recipientDID, expectedOwner = owner)
                _uiState.value = _uiState.value.copy(noteDraftID = draft.draftID)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                _uiState.value = _uiState.value.copy(error = "The invitation is sent, but its note could not be prepared. Try again.")
            } finally { _uiState.value = _uiState.value.copy(isAdding = false) }
        }
    }

    fun addMembers() {
        val state = _uiState.value
        if (state.selectedParticipants.isEmpty() || state.isAdding || state.didAdd) return
        _uiState.value = state.copy(isAdding = true, error = null)

        // P0-1: bridge.addParticipants() is a sync UniFFI call that chains
        // into MLSPlatformLayer's runBlocking callbacks (HTTP). Off the Main thread.
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = state.copy(isAdding = true, error = null)
            try {
                val bridge = mlsClient.requestBridgeFor(owner)
                val dids = state.selectedParticipants.map { it.did }
                guardFfi("CatbirdClientBridge.addParticipants") {
                    bridge.addParticipants(conversationId, dids)
                }
                _uiState.value = _uiState.value.copy(isAdding = false, didAdd = true)
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    isAdding = false,
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isAdding = false,
                    error = e.message ?: "Failed to add members",
                )
            }
        }
    }
}
