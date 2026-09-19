package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.mls.MLSClient
import blue.catbird.mls.DirectRequestOutcome
import blue.catbird.mls.DirectRequestRepository
import blue.catbird.mls.parseInvitationReference
import kotlinx.serialization.json.Json
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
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
    val firstMessage: String = "",
    val requestDraftId: String? = null,
    val requestRecipientDid: String? = null,
    val requestInputFrozen: Boolean = false,
    val requestOutcomeUnknown: Boolean = false,
    val requestTerminal: Boolean = false,
    val invitationNote: Boolean = false,
    val existingDirectId: String? = null,
    val noteOutcomeUnknown: Boolean = false,
    val createdGroupId: String? = null,
    val invitationNoteDraftToOpen: String? = null,
)

@HiltViewModel
class NewConversationViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val blueskyRepository: BlueskyConversationRepository,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val directRequests: DirectRequestRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NewConversationUiState())
    val uiState: StateFlow<NewConversationUiState> = _uiState.asStateFlow()

    private val draftOwner = directRequests.owner()
    private var searchJob: Job? = null
    private val draftWrites = Mutex()

    init {
        viewModelScope.launch {
            directRequests.observeOwner().collect { owner ->
                if (owner != draftOwner) {
                    searchJob?.cancel()
                    _uiState.value = NewConversationUiState(requestInputFrozen = true,
                        error = "Your account changed. Open Chats again to start a message.")
                    savedStateHandle.remove<String>("directRequestDraftId")
                    savedStateHandle.remove<String>("directRequestRecipientDid")
                }
            }
        }
        val retainedId = savedStateHandle.get<String>("directRequestDraftId")
        if (retainedId != null) viewModelScope.launch(ioDispatcher) {
            try {
                directRequests.draft(retainedId, expectedOwner = draftOwner)?.let { draft ->
                    if (directRequests.owner() != draftOwner) return@launch
                    _uiState.update { it.copy(firstMessage = draft.text, requestDraftId = draft.draftID, requestRecipientDid = draft.recipientDID,
                        requestInputFrozen = draft.phase != "draft", requestOutcomeUnknown = draft.phase == "unknown",
                        requestTerminal = draft.phase == "terminal", invitationNote = draft.invitationJSON != null,
                    existingDirectId = draft.conversationID?.takeIf { draft.phase in setOf("existing", "noteUnknown") },
                    noteOutcomeUnknown = draft.phase == "noteUnknown") }
                    savedStateHandle["directRequestRecipientDid"] = draft.recipientDID
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update { it.copy(requestInputFrozen = true, error = "Your saved message could not be restored. Open Chats and try again.") }
            }
        }
    }

    fun updateFirstMessage(text: String) {
        if (_uiState.value.requestInputFrozen || text.toByteArray().size > 16_384) return
        _uiState.update { it.copy(firstMessage = text) }
        persistDraft(text)
    }

    private fun persistDraft(text: String) {
        val recipient = _uiState.value.selectedParticipants.singleOrNull()?.did
            ?: savedStateHandle.get<String>("directRequestRecipientDid") ?: return
        val id = _uiState.value.requestDraftId ?: UUID.randomUUID().toString().also { id ->
            savedStateHandle["directRequestDraftId"] = id
            savedStateHandle["directRequestRecipientDid"] = recipient
            _uiState.update { it.copy(requestDraftId = id, requestRecipientDid = recipient) }
        }
        viewModelScope.launch(ioDispatcher) {
            draftWrites.withLock {
                try {
                    directRequests.createDraft(recipient, id, expectedOwner = draftOwner)
                    directRequests.editDraft(id, text, expectedOwner = draftOwner)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update { it.copy(error = "Could not save your message draft") }
                }
            }
        }
    }

    fun setKind(kind: ChatKind) {
        if (_uiState.value.createdGroupId != null || _uiState.value.invitationNote || _uiState.value.requestInputFrozen || _uiState.value.isCreating || _uiState.value.kind == kind) return
        savedStateHandle.remove<String>("directRequestDraftId")
        savedStateHandle.remove<String>("directRequestRecipientDid")
        _uiState.update {
            it.copy(
                kind = kind,
                requestDraftId = null, requestRecipientDid = null, firstMessage = "",
                query = "",
                searchResults = emptyList(),
                bskySearchResults = emptyList(),
                selectedParticipants = emptyList(),
                error = null,
            )
        }
    }

    fun updateQuery(query: String) {
        if (_uiState.value.createdGroupId != null || _uiState.value.invitationNote || _uiState.value.requestInputFrozen) return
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
        if (current.createdGroupId != null || current.invitationNote || current.requestInputFrozen || current.isCreating) return
        if (current.selectedParticipants.any { it.did == profile.did }) return
        if (current.selectedParticipants.isEmpty() && current.requestRecipientDid != null &&
            current.requestRecipientDid != profile.did) {
            savedStateHandle.remove<String>("directRequestDraftId")
            savedStateHandle.remove<String>("directRequestRecipientDid")
            _uiState.update { it.copy(requestDraftId = null, requestRecipientDid = null) }
        }
        _uiState.update {
            it.copy(
                selectedParticipants = current.selectedParticipants + profile,
                searchResults = current.searchResults.filter { it.did != profile.did },
                query = "",
            )
        }
    }

    fun removeParticipant(did: String) {
        val current = _uiState.value
        if (current.createdGroupId != null || current.invitationNote || current.requestInputFrozen || current.isCreating) return
        _uiState.update {
            current.copy(
                selectedParticipants = current.selectedParticipants.filter { it.did != did },
            )
        }
        savedStateHandle.remove<String>("directRequestDraftId")
        savedStateHandle.remove<String>("directRequestRecipientDid")
        _uiState.update { it.copy(requestDraftId = null, requestRecipientDid = null) }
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
        val recipient = state.selectedParticipants.singleOrNull()?.did
            ?: savedStateHandle.get<String>("directRequestRecipientDid")
        if ((state.selectedParticipants.isEmpty() && recipient == null) || state.isCreating || state.createdGroupId != null) return
        if (state.selectedParticipants.size <= 1 && recipient != null) {
            sendDirectRequest(recipient)
            return
        }

        _uiState.update { it.copy(isCreating = true, error = null) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val bridge = mlsClient.requestBridgeFor(draftOwner)
                val name = state.groupName.takeIf { it.isNotBlank() }
                val participantDids = state.selectedParticipants.map { it.did }
                val conversation = guardFfi("CatbirdClientBridge.createConversation") {
                    bridge.createConversation(name, participantDids)
                }
                _uiState.update {
                    it.copy(
                        isCreating = false,
                        createdGroupId = conversation.id,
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

    fun openCreatedGroup() {
        _uiState.value.createdGroupId?.let { id -> _uiState.update { it.copy(createdConversationId = id) } }
    }

    fun writeCreatedGroupNote(recipientDID: String) {
        val state = _uiState.value
        val groupID = state.createdGroupId ?: return
        if (state.isCreating || state.selectedParticipants.none { it.did == recipientDID }) return
        _uiState.update { it.copy(isCreating = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val draft = directRequests.createInvitationDraft(groupID, recipientDID, expectedOwner = draftOwner)
                _uiState.update { it.copy(invitationNoteDraftToOpen = draft.draftID) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _uiState.update { it.copy(error = "The group is created, but its invitation note could not be prepared. Try again.") } }
            finally { _uiState.update { it.copy(isCreating = false) } }
        }
    }

    private fun sendDirectRequest(recipient: String) {
        val state = _uiState.value
        if (state.firstMessage.isBlank() || state.requestTerminal) return
        val draftId = state.requestDraftId ?: UUID.randomUUID().toString()
        savedStateHandle["directRequestDraftId"] = draftId
        savedStateHandle["directRequestRecipientDid"] = recipient
        _uiState.update { it.copy(isCreating = true, requestDraftId = draftId, error = null) }
        viewModelScope.launch(ioDispatcher) {
            try {
                draftWrites.withLock {
                    val draft = directRequests.createDraft(recipient, draftId, expectedOwner = draftOwner)
                    if (draft.phase == "draft") directRequests.editDraft(draftId, state.firstMessage, expectedOwner = draftOwner)
                }
                _uiState.update { it.copy(requestInputFrozen = true) }
                when (val outcome = directRequests.send(draftId, expectedOwner = draftOwner)) {
                    is DirectRequestOutcome.RequestSent -> _uiState.update { it.copy(createdConversationId = outcome.conversationId) }
                    is DirectRequestOutcome.ExistingDirect -> {
                        val note = directRequests.draft(draftId, expectedOwner = draftOwner)?.invitationJSON != null
                        _uiState.update { it.copy(createdConversationId = outcome.conversationId.takeUnless { note },
                            invitationNote = note, existingDirectId = outcome.conversationId,
                            error = if (note) "Your group invitation is sent. Send its note separately once this direct chat is accepted."
                            else "Opened your existing conversation. Your draft has been kept.") }
                    }
                    is DirectRequestOutcome.OutcomeUnknown -> _uiState.update { it.copy(requestOutcomeUnknown = true,
                        error = "Checking whether your request was sent. Retry safely to check again.") }
                    is DirectRequestOutcome.Retryable -> _uiState.update { it.copy(error = "Your request can be retried: ${outcome.code}") }
                    is DirectRequestOutcome.TerminalNotPublished -> _uiState.update { it.copy(requestTerminal = true,
                        requestOutcomeUnknown = false, error = "Your request was not sent: ${outcome.code}") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(requestOutcomeUnknown = it.requestInputFrozen,
                    error = "Could not confirm the request. Your message is saved; retry to check its status.") }
            } finally {
                _uiState.update { it.copy(isCreating = false) }
            }
        }
    }

    fun sendInvitationNote() {
        val state = _uiState.value
        val draftID = state.requestDraftId ?: return
        if (!state.invitationNote || state.existingDirectId == null || state.noteOutcomeUnknown || state.isCreating) return
        _uiState.update { it.copy(isCreating = true, error = null) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val cid = directRequests.sendInvitationNote(draftID, expectedOwner = draftOwner)
                _uiState.update { it.copy(createdConversationId = cid) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                val unknown = runCatching { directRequests.draft(draftID, expectedOwner = draftOwner)?.phase == "noteUnknown" }.getOrDefault(true)
                _uiState.update { it.copy(noteOutcomeUnknown = unknown,
                    error = if (unknown) "The note may have been sent. Check the conversation; this attempt will not be sent again."
                    else "The note cannot be sent yet. Your group invitation and note draft are kept.") }
            } finally { _uiState.update { it.copy(isCreating = false) } }
        }
    }

    fun openExistingDirect() {
        _uiState.value.existingDirectId?.let { cid -> _uiState.update { it.copy(createdConversationId = cid) } }
    }

    fun cancelRequest() {
        val draftID = _uiState.value.requestDraftId ?: return
        if (_uiState.value.isCreating) return
        _uiState.update { it.copy(isCreating = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                when (val outcome = directRequests.cancel(draftID, expectedOwner = draftOwner)) {
                    is DirectRequestOutcome.TerminalNotPublished -> _uiState.update { it.copy(requestTerminal = true,
                        requestOutcomeUnknown = false, error = "Request cancelled. Your message draft is kept.") }
                    is DirectRequestOutcome.RequestSent -> _uiState.update { it.copy(createdConversationId = outcome.conversationId) }
                    else -> _uiState.update { it.copy(error = "Cancellation is not confirmed yet. Check again.") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Cancellation is not confirmed yet. Check again.") }
            } finally { _uiState.update { it.copy(isCreating = false) } }
        }
    }

    fun newRequestAfterTerminal() {
        if (!_uiState.value.requestTerminal) return
        val state = _uiState.value
        if (state.isCreating) return
        if (state.invitationNote) {
            val oldID = state.requestDraftId ?: return
            _uiState.update { it.copy(isCreating = true) }
            viewModelScope.launch(ioDispatcher) {
                try {
                    val prior = requireNotNull(directRequests.draft(oldID, expectedOwner = draftOwner))
                    val reference = parseInvitationReference(Json.parseToJsonElement(requireNotNull(prior.invitationJSON)))
                    val fresh = directRequests.createInvitationDraft(reference.conversationId, prior.recipientDID, expectedOwner = draftOwner)
                    directRequests.editDraft(fresh.draftID, state.firstMessage, expectedOwner = draftOwner)
                    savedStateHandle["directRequestDraftId"] = fresh.draftID
                    _uiState.update { it.copy(requestDraftId = fresh.draftID, requestInputFrozen = false,
                        requestOutcomeUnknown = false, requestTerminal = false, error = null) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { _uiState.update { it.copy(error = "The group invitation could not be verified. Your note is kept.") } }
                finally { _uiState.update { it.copy(isCreating = false) } }
            }
        } else {
            savedStateHandle.remove<String>("directRequestDraftId")
            _uiState.update { it.copy(requestDraftId = null, requestInputFrozen = false,
                requestOutcomeUnknown = false, requestTerminal = false, error = null) }
            persistDraft(_uiState.value.firstMessage)
        }
    }
}
