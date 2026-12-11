package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.mls.EncryptedChatCopy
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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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
    /** Whether this account can start an encrypted (MLS) chat right now. */
    val encryptedAvailable: Boolean = true,
    /** Plain-language reason shown under the chat-type picker when [encryptedAvailable] is false. */
    val encryptedUnavailableMessage: String? = null,
)

internal const val ENCRYPTED_CHAT_OFF_MESSAGE =
    "Encrypted chat is off. Turn it on in Settings to start an encrypted conversation. Bluesky DMs work now."
internal const val CREATE_ENCRYPTED_FAILED_MESSAGE =
    "Couldn't start the encrypted chat. Check your connection and try again, or start a Bluesky DM instead."
internal const val START_DM_FAILED_MESSAGE = "Couldn't start the chat. Check your connection and try again."
internal const val CHECK_DM_AVAILABILITY_FAILED_MESSAGE =
    "Couldn't check whether this person can receive messages. Check your connection and try again."

@HiltViewModel
class NewConversationViewModel
    @Inject
    constructor(
        private val searchRepository: SearchRepository,
        private val blueskyRepository: BlueskyConversationRepository,
        private val mlsClient: MLSClient,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        private val mlsSdkManager: MlsSdkManager? = null,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(NewConversationUiState())
        val uiState: StateFlow<NewConversationUiState> = _uiState.asStateFlow()

        private var searchJob: Job? = null
        private var initialRecipientDid: String? = null

        fun preselectRecipient(did: String) {
            if (did.isBlank() || did == initialRecipientDid) return
            initialRecipientDid = did
            val fallback = TypeaheadProfile(did = did, handle = "", displayName = did, avatarUrl = null)
            _uiState.update { it.copy(selectedParticipants = listOf(fallback)) }
            viewModelScope.launch {
                val profile = searchRepository.getProfiles(listOf(did)).getOrNull()?.firstOrNull { it.did == did } ?: return@launch
                val participant = TypeaheadProfile(profile.did, profile.handle, profile.displayName, profile.avatarUrl)
                _uiState.update { state ->
                    state.copy(selectedParticipants = state.selectedParticipants.map { if (it.did == did) participant else it })
                }
            }
        }

        /**
         * Set once the user picks a chat type, searches or selects someone. Until then the chat
         * type follows encrypted-chat availability; after it, nothing changes the type under them.
         */
        private var userCommitted = false

        init {
            mlsSdkManager?.let { manager ->
                viewModelScope.launch {
                    combine(manager.mlsEnabledFlow, manager.spacesStatusFlow) { enabled, status ->
                        when {
                            !enabled -> false to ENCRYPTED_CHAT_OFF_MESSAGE
                            !status.eligible -> false to EncryptedChatCopy.eligibilityMessage(status)
                            else -> true to null
                        }
                    }.collect { (available, message) -> applyEncryptedAvailability(available, message) }
                }
            }
        }

        private fun applyEncryptedAvailability(
            available: Boolean,
            message: String?,
        ) {
            _uiState.update {
                it.copy(encryptedAvailable = available, encryptedUnavailableMessage = message)
            }
            if (!userCommitted) {
                val defaultKind = if (available) ChatKind.MLS else ChatKind.BLUESKY
                if (_uiState.value.kind != defaultKind) resetForKind(defaultKind)
            }
        }

        fun setKind(kind: ChatKind) {
            userCommitted = true
            resetForKind(kind)
        }

        private fun resetForKind(kind: ChatKind) {
            if (_uiState.value.kind == kind) return
            searchJob?.cancel()
            _uiState.update {
                it.copy(
                    kind = kind,
                    query = "",
                    searchResults = emptyList(),
                    bskySearchResults = emptyList(),
                    selectedParticipants = it.selectedParticipants.filter { person -> person.did == initialRecipientDid },
                    groupName = "",
                    isSearching = false,
                    error = null,
                )
            }
        }

        fun updateQuery(query: String) {
            if (query.isNotEmpty()) userCommitted = true
            _uiState.update { it.copy(query = query) }
            searchJob?.cancel()
            if (query.length < 2) {
                _uiState.update { it.copy(searchResults = emptyList(), bskySearchResults = emptyList(), isSearching = false) }
                return
            }
            searchJob =
                viewModelScope.launch {
                    delay(300) // debounce
                    _uiState.update { it.copy(isSearching = true) }
                    if (_uiState.value.kind == ChatKind.BLUESKY) {
                        blueskyRepository
                            .searchUsers(query, limit = 15)
                            .onSuccess { results ->
                                _uiState.update {
                                    it.copy(
                                        bskySearchResults = results,
                                        isSearching = false,
                                    )
                                }
                            }.onFailure {
                                _uiState.update { it.copy(isSearching = false) }
                            }
                    } else {
                        searchRepository
                            .searchActorsTypeahead(query, limit = 10)
                            .onSuccess { results ->
                                val selectedDids =
                                    _uiState.value.selectedParticipants
                                        .map { it.did }
                                        .toSet()
                                _uiState.update {
                                    it.copy(
                                        searchResults = results.filter { r -> r.did !in selectedDids },
                                        isSearching = false,
                                    )
                                }
                            }.onFailure {
                                _uiState.update { it.copy(isSearching = false) }
                            }
                    }
                }
        }

        fun selectParticipant(profile: TypeaheadProfile) {
            userCommitted = true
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
                                            error = START_DM_FAILED_MESSAGE,
                                        )
                                    }
                                },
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
                                error = CHECK_DM_AVAILABILITY_FAILED_MESSAGE,
                            )
                        }
                    },
                )
            }
        }

        fun createConversation() {
            val state = _uiState.value
            if (state.selectedParticipants.isEmpty() || state.isCreating) return
            if (!state.encryptedAvailable) {
                _uiState.update {
                    it.copy(error = state.encryptedUnavailableMessage ?: ENCRYPTED_CHAT_OFF_MESSAGE)
                }
                return
            }

            _uiState.update { it.copy(isCreating = true, error = null) }
            viewModelScope.launch(ioDispatcher) {
                try {
                    val name = state.groupName.takeIf { it.isNotBlank() }
                    val participantDids = state.selectedParticipants.map { it.did }
                    val conversation =
                        guardFfi("MLSClient.createConversation") {
                            mlsClient.createConversation(memberDids = participantDids, title = name)
                        }
                    _uiState.update {
                        it.copy(
                            isCreating = false,
                            createdConversationId = conversation.conversationID,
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
                    Timber.e(e, "Failed to create encrypted conversation")
                    _uiState.update {
                        it.copy(
                            isCreating = false,
                            error = CREATE_ENCRYPTED_FAILED_MESSAGE,
                        )
                    }
                }
            }
        }
    }
