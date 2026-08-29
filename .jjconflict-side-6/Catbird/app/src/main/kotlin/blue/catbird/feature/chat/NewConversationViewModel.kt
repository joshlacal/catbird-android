package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

enum class ChatKind { MLS, BLUESKY }

data class NewConversationUiState(
    val kind: ChatKind = ChatKind.MLS,
    val query: String = "",
    val searchResults: List<TypeaheadProfile> = emptyList(),
    val bskySearchResults: List<BlueskyProfile> = emptyList(),
    val selectedParticipants: List<TypeaheadProfile> = emptyList(),
    val groupName: String = "",
    val isSearching: Boolean = false,
    val isCreating: Boolean = false,
    val error: String? = null,
    val createdConversationId: String? = null,
    val createdBlueskyConvoId: String? = null,
)

@HiltViewModel
class NewConversationViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val blueskyRepository: BlueskyConversationRepository,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NewConversationUiState())
    val uiState: StateFlow<NewConversationUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    fun setKind(kind: ChatKind) {
        _uiState.update {
            it.copy(
                kind = kind,
                query = "",
                searchResults = emptyList(),
                bskySearchResults = emptyList(),
                selectedParticipants = emptyList(),
                error = null,
            )
        }
    }

    fun updateQuery(query: String) {
        _uiState.update { it.copy(query = query) }
        searchJob?.cancel()
        if (query.length < 2) {
            _uiState.update { it.copy(searchResults = emptyList(), bskySearchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(300) // debounce
            _uiState.update { it.copy(isSearching = true) }
            if (_uiState.value.kind == ChatKind.BLUESKY) {
                blueskyRepository.searchUsers(query, limit = 15)
                    .onSuccess { results ->
                        _uiState.update {
                            it.copy(
                                bskySearchResults = results,
                                isSearching = false,
                            )
                        }
                    }
                    .onFailure {
                        _uiState.update { it.copy(isSearching = false) }
                    }
            } else {
                searchRepository.searchActorsTypeahead(query, limit = 10)
                    .onSuccess { results ->
                        val selectedDids = _uiState.value.selectedParticipants.map { it.did }.toSet()
                        _uiState.update {
                            it.copy(
                                searchResults = results.filter { r -> r.did !in selectedDids },
                                isSearching = false,
                            )
                        }
                    }
                    .onFailure {
                        _uiState.update { it.copy(isSearching = false) }
                    }
            }
        }
    }

    fun selectParticipant(profile: TypeaheadProfile) {
        val current = _uiState.value
        if (current.selectedParticipants.any { it.did == profile.did }) return
        _uiState.update {
            current.copy(
                selectedParticipants = current.selectedParticipants + profile,
                searchResults = current.searchResults.filter { it.did != profile.did },
                query = "",
            )
        }
    }

    fun removeParticipant(did: String) {
        val current = _uiState.value
        _uiState.update {
            current.copy(
                selectedParticipants = current.selectedParticipants.filter { it.did != did },
            )
        }
    }

    fun updateGroupName(name: String) {
        _uiState.update { it.copy(groupName = name) }
    }

    fun startBlueskyDm(did: String) {
        if (_uiState.value.isCreating) return
        _uiState.update { it.copy(isCreating = true, error = null) }

        viewModelScope.launch {
            blueskyRepository.getConvoAvailability(listOf(did)).fold(
                onSuccess = { availability ->
                    if (availability.existingConvo != null) {
                        _uiState.update {
                            it.copy(
                                isCreating = false,
                                createdBlueskyConvoId = availability.existingConvo.id,
                            )
                        }
                    } else if (availability.canChat) {
                        blueskyRepository.getOrCreateConversation(listOf(did)).fold(
                            onSuccess = { convo ->
                                _uiState.update {
                                    it.copy(
                                        isCreating = false,
                                        createdBlueskyConvoId = convo.id,
                                    )
                                }
                            },
                            onFailure = { err ->
                                Timber.e(err, "Failed to create conversation with $did")
                                _uiState.update {
                                    it.copy(
                                        isCreating = false,
                                        error = err.message ?: "Failed to start chat",
                                    )
                                }
                            }
                        )
                    } else {
                        _uiState.update {
                            it.copy(
                                isCreating = false,
                                error = "This account can't receive your messages",
                            )
                        }
                    }
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to check availability for $did")
                    _uiState.update {
                        it.copy(
                            isCreating = false,
                            error = err.message ?: "Failed to check chat availability",
                        )
                    }
                }
            )
        }
    }

    fun createConversation() {
        val state = _uiState.value
        if (state.selectedParticipants.isEmpty() || state.isCreating) return

        viewModelScope.launch(ioDispatcher) {
            _uiState.update { it.copy(isCreating = true, error = null) }
            try {
                val bridge = mlsClient.getClientBridge()
                val name = state.groupName.takeIf { it.isNotBlank() }
                val participantDids = state.selectedParticipants.map { it.did }
                val conversation = guardFfi("CatbirdClientBridge.createConversation") {
                    bridge.createConversation(name, participantDids)
                }
                _uiState.update {
                    it.copy(
                        isCreating = false,
                        createdConversationId = conversation.id,
                    )
                }
            } catch (e: MlsFfiPanicException) {
                _uiState.update {
                    it.copy(
                        isCreating = false,
                        error = "Secure messaging engine error",
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isCreating = false,
                        error = e.message ?: "Failed to create conversation",
                    )
                }
            }
        }
    }
}
