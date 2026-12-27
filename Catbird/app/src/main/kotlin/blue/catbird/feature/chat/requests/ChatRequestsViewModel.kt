package blue.catbird.feature.chat.requests

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.ReportSubject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class ChatRequestsUiState(
    val requests: List<BlueskyConvo> = emptyList(),
    val currentUserDid: String? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val hasUnread: Boolean = false,
    val snackbarMessage: String? = null,
)

@HiltViewModel
class ChatRequestsViewModel
    @Inject
    constructor(
        private val repository: BlueskyConversationRepository,
        private val profileRepository: ProfileRepository,
        private val moderationRepository: ModerationRepository,
        private val unreadCountsHolder: UnreadCountsHolder,
        private val chatEventBus: ChatEventBus,
        private val sessionManager: SessionManager,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                ChatRequestsUiState(
                    currentUserDid = sessionManager.getSession()?.did,
                ),
            )
        val uiState: StateFlow<ChatRequestsUiState> = _uiState.asStateFlow()

        init {
            refresh()
            observeBus()
        }

        private fun observeBus() {
            viewModelScope.launch {
                chatEventBus.events.collect { event ->
                    if (event is ChatEventBus.BusEvent.Logs || event is ChatEventBus.BusEvent.Connected) {
                        refresh()
                    }
                }
            }
        }

        fun refresh() {
            viewModelScope.launch {
                val activeDid = sessionManager.getSession()?.did
                _uiState.update { it.copy(currentUserDid = activeDid, isRefreshing = true, error = null) }
                repository.listConvoRequests(cursor = null).fold(
                    onSuccess = { page ->
                        val hasUnread = page.conversations.any { it.unreadCount > 0 }
                        _uiState.update {
                            it.copy(
                                requests = page.conversations,
                                isLoading = false,
                                isRefreshing = false,
                                hasUnread = hasUnread,
                                error = null,
                            )
                        }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to load chat requests")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't load requests",
                                fallbackMessage = "We couldn't load your message requests right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                error = mapped.message,
                            )
                        }
                    },
                )
            }
        }

        fun accept(convoId: String) {
            val prior = _uiState.value.requests
            _uiState.update { it.copy(requests = it.requests.filter { c -> c.id != convoId }) }
            unreadCountsHolder.optimisticConvoRead("request")

            viewModelScope.launch {
                repository.acceptConversation(convoId).fold(
                    onSuccess = {
                        _uiState.update { it.copy(snackbarMessage = "Conversation accepted") }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to accept conversation $convoId")
                        _uiState.update {
                            it.copy(
                                requests = prior,
                                error = "Failed to accept conversation",
                            )
                        }
                    },
                )
            }
        }

        fun reject(convoId: String) {
            val prior = _uiState.value.requests
            _uiState.update { it.copy(requests = it.requests.filter { c -> c.id != convoId }) }
            unreadCountsHolder.optimisticConvoRead("request")

            viewModelScope.launch {
                repository.leaveConversation(convoId).fold(
                    onSuccess = {
                        _uiState.update { it.copy(snackbarMessage = "Request deleted") }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to delete request $convoId")
                        _uiState.update {
                            it.copy(
                                requests = prior,
                                error = "Failed to delete request",
                            )
                        }
                    },
                )
            }
        }

        fun rejectAndBlock(
            convoId: String,
            did: String,
        ) {
            val viewerDid = sessionManager.getSession()?.did ?: _uiState.value.currentUserDid
            if (did.isBlank() || (viewerDid != null && did == viewerDid)) {
                Timber.w("Refusing to block self or blank DID in chat request %s", convoId)
                _uiState.update { it.copy(error = "Cannot block your own account") }
                return
            }

            val prior = _uiState.value.requests
            _uiState.update { it.copy(requests = it.requests.filter { c -> c.id != convoId }) }
            unreadCountsHolder.optimisticConvoRead("request")

            viewModelScope.launch {
                profileRepository.blockUser(did).fold(
                    onSuccess = {
                        repository.leaveConversation(convoId)
                        _uiState.update { it.copy(snackbarMessage = "Account blocked and request removed") }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to block account $did")
                        _uiState.update {
                            it.copy(
                                requests = prior,
                                error = "Failed to block account",
                            )
                        }
                    },
                )
            }
        }

        fun report(
            convoId: String,
            otherDid: String,
            reasonType: String,
            details: String?,
        ) {
            val viewerDid = sessionManager.getSession()?.did ?: _uiState.value.currentUserDid
            if (otherDid.isBlank() || (viewerDid != null && otherDid == viewerDid)) {
                Timber.w("Refusing to report self or blank DID in chat request %s", convoId)
                _uiState.update { it.copy(error = "Cannot report your own account") }
                return
            }

            viewModelScope.launch {
                moderationRepository
                    .createReport(
                        reasonType = reasonType,
                        subject = ReportSubject.Account(did = otherDid),
                        reason = details,
                    ).fold(
                        onSuccess = {
                            _uiState.update { it.copy(snackbarMessage = "Report submitted") }
                        },
                        onFailure = { err ->
                            Timber.e(err, "Failed to submit report for $otherDid")
                            _uiState.update { it.copy(error = "Failed to submit report") }
                        },
                    )
            }
        }

        fun markAllRead() {
            _uiState.update {
                it.copy(
                    hasUnread = false,
                    requests = it.requests.map { c -> c.copy(unreadCount = 0) },
                )
            }
            viewModelScope.launch {
                repository.updateAllRead("request").onFailure { err ->
                    Timber.w(err, "Failed to updateAllRead for requests")
                }
            }
        }

        fun clearSnackbar() {
            _uiState.update { it.copy(snackbarMessage = null) }
        }
    }
