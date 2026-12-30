package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.guardFfi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

data class AddMemberUiState(
    val query: String = "",
    val searchResults: List<TypeaheadProfile> = emptyList(),
    val selectedParticipants: List<TypeaheadProfile> = emptyList(),
    val isSearching: Boolean = false,
    val isAdding: Boolean = false,
    val error: String? = null,
    val didAdd: Boolean = false,
)

@HiltViewModel
class AddMemberViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val searchRepository: SearchRepository,
        private val mlsSdkManager: MlsSdkManager,
        private val mlsClient: MLSClient,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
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
                existingMemberDids =
                    withContext(ioDispatcher) {
                        mlsSdkManager
                            .getActiveMembersSnapshot(conversationId)
                            .map { it.did }
                            .toSet()
                    }
            }
        }

        fun updateQuery(query: String) {
            _uiState.value = _uiState.value.copy(query = query)
            searchJob?.cancel()
            if (query.length < 2) {
                _uiState.value = _uiState.value.copy(searchResults = emptyList(), isSearching = false)
                return
            }
            searchJob =
                viewModelScope.launch {
                    delay(300) // debounce
                    _uiState.value = _uiState.value.copy(isSearching = true)
                    searchRepository
                        .searchActorsTypeahead(query, limit = 10)
                        .onSuccess { results ->
                            val selectedDids =
                                _uiState.value.selectedParticipants
                                    .map { it.did }
                                    .toSet()
                            _uiState.value =
                                _uiState.value.copy(
                                    searchResults =
                                        results.filter {
                                            it.did !in selectedDids && it.did !in existingMemberDids
                                        },
                                    isSearching = false,
                                )
                        }.onFailure {
                            _uiState.value = _uiState.value.copy(isSearching = false)
                        }
                }
        }

        fun selectParticipant(profile: TypeaheadProfile) {
            val current = _uiState.value
            if (current.selectedParticipants.any { it.did == profile.did }) return
            _uiState.value =
                current.copy(
                    selectedParticipants = current.selectedParticipants + profile,
                    searchResults = current.searchResults.filter { it.did != profile.did },
                    query = "",
                )
        }

        fun removeParticipant(did: String) {
            val current = _uiState.value
            _uiState.value =
                current.copy(
                    selectedParticipants = current.selectedParticipants.filter { it.did != did },
                )
        }

        fun addMembers() {
            val state = _uiState.value
            if (state.selectedParticipants.isEmpty() || state.isAdding) return

            viewModelScope.launch(ioDispatcher) {
                _uiState.value = state.copy(isAdding = true, error = null)
                try {
                    val dids = state.selectedParticipants.map { it.did }
                    guardFfi("MLSClient.addMembers") {
                        mlsClient.addMembers(conversationId, dids)
                    }
                    _uiState.value = _uiState.value.copy(isAdding = false, didAdd = true)
                } catch (e: MlsFfiPanicException) {
                    _uiState.value =
                        _uiState.value.copy(
                            isAdding = false,
                            error = "Secure messaging engine error",
                        )
                } catch (e: Exception) {
                    Timber.e(e, "Failed to add members to conversation $conversationId")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't add members",
                            fallbackMessage = "We couldn't add those members right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            isAdding = false,
                            error = mapped.message,
                        )
                }
            }
        }
    }
