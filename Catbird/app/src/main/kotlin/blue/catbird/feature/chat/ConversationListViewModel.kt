package blue.catbird.feature.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.OwnDeviceLifecycleState
import blue.catbird.mls.OwnDeviceSecurityAlert
import blue.catbird.mls.SpacesEligibilityStatus
import blue.catbird.mls.SpacesUnavailableReason
import blue.catbird.mls.guardFfi
import blue.catbird.util.InAppBrowser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class ConversationListUiState(
    val conversations: List<UnifiedConversation> = emptyList(),
    val currentUserDid: String = "",
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val errorTitle: String? = null,
    val requestCount: Int = 0,
    val requestAvatars: List<String?> = emptyList(),
    val mlsEnabled: Boolean = false,
    val isSpacesBannerDismissed: Boolean = false,
    val ownDeviceSecurityAlerts: List<OwnDeviceSecurityAlert> = emptyList(),
    val witnessAnomaly: String? = null,
    val isCurrentDevicePendingApproval: Boolean = false,
    val blockedByMeUris: Map<String, String> = emptyMap(),
    val snackbarMessage: String? = null,
    val spacesStatus: SpacesEligibilityStatus =
        SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            userMessage = "Encrypted chat is not yet available on your account server. Standard Bluesky DMs remain active.",
        ),
)

@HiltViewModel
class ConversationListViewModel private constructor(
    private val unifiedChatRepository: UnifiedChatRepository,
    private val blueskyConversationRepository: BlueskyConversationRepository,
    private val mlsSdkManager: MlsSdkManager,
    private val sessionManager: SessionManager,
    private val unreadCountsHolder: UnreadCountsHolder,
    private val chatEventBus: ChatEventBus,
    private val mlsClient: MLSClient,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository?,
    private val profileRepository: ProfileRepository?,
    private val ioDispatcher: CoroutineDispatcher,
    private val applicationScope: CoroutineScope,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : ViewModel() {
    @Inject
    constructor(
        unifiedChatRepository: UnifiedChatRepository,
        blueskyConversationRepository: BlueskyConversationRepository,
        mlsSdkManager: MlsSdkManager,
        sessionManager: SessionManager,
        unreadCountsHolder: UnreadCountsHolder,
        chatEventBus: ChatEventBus,
        mlsClient: MLSClient,
        settingsRepository: SettingsRepository,
        authRepository: AuthRepository,
        profileRepository: ProfileRepository,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
        @ApplicationScope applicationScope: CoroutineScope,
    ) : this(
        unifiedChatRepository = unifiedChatRepository,
        blueskyConversationRepository = blueskyConversationRepository,
        mlsSdkManager = mlsSdkManager,
        sessionManager = sessionManager,
        unreadCountsHolder = unreadCountsHolder,
        chatEventBus = chatEventBus,
        mlsClient = mlsClient,
        settingsRepository = settingsRepository,
        authRepository = authRepository,
        profileRepository = profileRepository,
        ioDispatcher = ioDispatcher,
        applicationScope = applicationScope,
        marker = Unit,
    )

    internal constructor(
        unifiedChatRepository: UnifiedChatRepository,
        blueskyConversationRepository: BlueskyConversationRepository,
        mlsSdkManager: MlsSdkManager,
        sessionManager: SessionManager,
        unreadCountsHolder: UnreadCountsHolder,
        chatEventBus: ChatEventBus,
        mlsClient: MLSClient,
        settingsRepository: SettingsRepository,
        ioDispatcher: CoroutineDispatcher,
        applicationScope: CoroutineScope,
        authRepository: AuthRepository? = null,
        profileRepository: ProfileRepository? = null,
    ) : this(
        unifiedChatRepository = unifiedChatRepository,
        blueskyConversationRepository = blueskyConversationRepository,
        mlsSdkManager = mlsSdkManager,
        sessionManager = sessionManager,
        unreadCountsHolder = unreadCountsHolder,
        chatEventBus = chatEventBus,
        mlsClient = mlsClient,
        settingsRepository = settingsRepository,
        authRepository = authRepository,
        profileRepository = profileRepository,
        ioDispatcher = ioDispatcher,
        applicationScope = applicationScope,
        marker = Unit,
    )

    private fun effectiveMlsActorDid(): String? {
        val session = sessionManager.getSession() ?: return null
        return session.approvingMemberDid?.takeIf { it.isNotBlank() } ?: session.did.takeIf { it.isNotBlank() }
    }

    private val _uiState =
        MutableStateFlow(
            ConversationListUiState(
                currentUserDid = effectiveMlsActorDid().orEmpty(),
            ),
        )
    val uiState: StateFlow<ConversationListUiState> = _uiState

    private var pollHandle: AutoCloseable? = null
    private var conversationJob: Job? = null
    private var observerError: String? = null
    private var observerErrorTitle: String? = null
    private var refreshError: String? = null
    private var refreshErrorTitle: String? = null

    companion object {
        const val GENERIC_CHAT_LOAD_ERROR = "Unable to load conversations. Tap to retry."
    }

    init {
        observeSpacesState()
        observeOwnDeviceSecurity()
        observeConversations()
        observeRequests()
        refresh()
    }

    private fun observeOwnDeviceSecurity() {
        viewModelScope.launch {
            mlsSdkManager.observeOwnDeviceSecurityAlerts().collect { alerts ->
                _uiState.update { it.copy(ownDeviceSecurityAlerts = alerts) }
            }
        }
        viewModelScope.launch {
            mlsSdkManager.observeWitnessAnomaly().collect { anomaly ->
                _uiState.update { it.copy(witnessAnomaly = anomaly) }
            }
        }
        viewModelScope.launch {
            mlsSdkManager.observeOwnDeviceInventory().collect { devices ->
                val pendingSelf =
                    devices.any {
                        it.isCurrentDevice && it.status == OwnDeviceLifecycleState.PENDING_APPROVAL
                    }
                _uiState.update { it.copy(isCurrentDevicePendingApproval = pendingSelf) }
            }
        }
    }

    fun requestSpacesScopeUpgrade(activityContext: Context) {
        val repo = authRepository ?: return
        val missing =
            (_uiState.value.spacesStatus.reason as? SpacesUnavailableReason.MissingOAuthScopes)?.missingScopes
                ?: MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES
        viewModelScope.launch {
            repo
                .requestPartridgeSpacesScopeUpgrade(missing)
                .onSuccess { authUrl ->
                    InAppBrowser.openUrl(activityContext, authUrl, useInApp = true)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    Timber.e(err, "Failed to start Spaces scope upgrade")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't start permission upgrade",
                            fallbackMessage = "We couldn't start the permission upgrade right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(error = mapped.message, errorTitle = mapped.title)
                    }
                }
        }
    }

    private fun refreshOwnDeviceInventoryIfEligible() {
        if (!_uiState.value.mlsEnabled || !_uiState.value.spacesStatus.eligible) return
        viewModelScope.launch(ioDispatcher) {
            runCatching { mlsSdkManager.fetchOwnDeviceInventory() }
        }
    }

    private fun observeSpacesState() {
        viewModelScope.launch {
            mlsSdkManager.mlsEnabledFlow.collect { enabled ->
                _uiState.update { it.copy(mlsEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            combine(
                mlsSdkManager.spacesStatusFlow,
                settingsRepository.observeEncryptedChatBannerDismissedKey(),
            ) { status, dismissedKey ->
                val fingerprint = EncryptedChatCopy.eligibilityFingerprint(status)
                if (status.eligible && dismissedKey != null) {
                    settingsRepository.encryptedChatBannerDismissedKey = null
                }
                status to (!status.eligible && dismissedKey == fingerprint)
            }.collect { (status, dismissed) ->
                _uiState.update {
                    it.copy(
                        spacesStatus = status,
                        isSpacesBannerDismissed = dismissed,
                    )
                }
            }
        }
    }

    fun dismissSpacesBanner() {
        val status = _uiState.value.spacesStatus
        if (status.eligible) return
        val fingerprint = EncryptedChatCopy.eligibilityFingerprint(status)
        settingsRepository.encryptedChatBannerDismissedKey = fingerprint
        _uiState.update { it.copy(isSpacesBannerDismissed = true) }
    }

    fun onResume() {
        pollHandle?.close()
        pollHandle = chatEventBus.requestPollInterval(ChatEventBus.LIST_SCREEN_POLL_MS)
        refreshOwnDeviceInventoryIfEligible()
    }

    fun onPause() {
        pollHandle?.close()
        pollHandle = null
    }

    private fun observeConversations() {
        val userDid = effectiveMlsActorDid()
        _uiState.update { it.copy(currentUserDid = userDid.orEmpty()) }
        if (conversationJob?.isActive == true) return
        if (userDid == null) {
            _uiState.update { it.copy(isLoading = false) }
            return
        }
        conversationJob =
            viewModelScope.launch {
                try {
                    unifiedChatRepository
                        .conversations(userDid)
                        .collect { unifiedList ->
                            observerError = null
                            observerErrorTitle = null
                            _uiState.update {
                                it.copy(
                                    conversations = unifiedList,
                                    isLoading = false,
                                    error = refreshError,
                                    errorTitle = refreshErrorTitle,
                                )
                            }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to observe conversations")
                    observerError = GENERIC_CHAT_LOAD_ERROR
                    observerErrorTitle = "Couldn't load conversations"
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = GENERIC_CHAT_LOAD_ERROR,
                            errorTitle = observerErrorTitle,
                        )
                    }
                }
            }
    }

    private fun observeRequests() {
        viewModelScope.launch {
            unreadCountsHolder.counts.collect { counts ->
                _uiState.update { it.copy(requestCount = counts.requests) }
                if (counts.requests > 0) {
                    loadRequestAvatars()
                } else {
                    _uiState.update { it.copy(requestAvatars = emptyList()) }
                }
            }
        }
    }

    private fun loadRequestAvatars() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            blueskyConversationRepository.listConvoRequests(cursor = null).onSuccess { page ->
                val avatars = page.conversations.take(3).flatMap { it.otherAvatars(userDid) }
                _uiState.update { it.copy(requestAvatars = avatars) }
            }
        }
    }

    fun refresh() {
        observeConversations()
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            try {
                val blueskyResult = unifiedChatRepository.refreshBluesky(fullPagination = true)
                unreadCountsHolder.refresh()
                if (blueskyResult.isFailure) {
                    val failure = blueskyResult.exceptionOrNull()
                    Timber.e(failure, "Failed to refresh Bluesky DMs")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = failure ?: IllegalStateException("Failed to refresh Bluesky DMs"),
                            fallbackTitle = "Couldn't refresh conversations",
                            fallbackMessage = "We couldn't refresh your conversations right now. Please try again.",
                        )
                    refreshError = mapped.message
                    refreshErrorTitle = mapped.title
                    _uiState.update {
                        it.copy(
                            error = observerError ?: mapped.message,
                            errorTitle = observerErrorTitle ?: mapped.title,
                        )
                    }
                } else {
                    refreshError = null
                    refreshErrorTitle = null
                    _uiState.update {
                        it.copy(
                            error = observerError,
                            errorTitle = observerErrorTitle,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Bluesky refresh failed")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't refresh conversations",
                        fallbackMessage = "We couldn't refresh your conversations right now. Please try again.",
                    )
                refreshError = mapped.message
                refreshErrorTitle = mapped.title
                _uiState.update {
                    it.copy(
                        error = observerError ?: mapped.message,
                        errorTitle = observerErrorTitle ?: mapped.title,
                    )
                }
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
        triggerMlsSync()
        refreshOwnDeviceInventoryIfEligible()
    }

    private fun triggerMlsSync() {
        if (!mlsClient.isInitialized) return
        viewModelScope.launch(ioDispatcher) {
            try {
                mlsClient.syncNow()
            } catch (e: MlsFfiPanicException) {
                _uiState.update { it.copy(error = "Secure messaging engine error") }
            } catch (e: Exception) {
                Timber.e(e, "MLS sync failed")
            }
        }
    }

    fun leaveConversation(conversationId: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.update { it.copy(error = null, errorTitle = null) }
            try {
                guardFfi("MLSClient.leaveConversation") {
                    mlsClient.leaveConversation(conversationId)
                }
            } catch (e: MlsFfiPanicException) {
                Timber.e(e, "MLS panic leaving conversation $conversationId")
                _uiState.update {
                    it.copy(
                        error = "Secure messaging engine error",
                        errorTitle = "Couldn't leave conversation",
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to leave conversation $conversationId")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't leave conversation",
                        fallbackMessage = "We couldn't leave this conversation right now. Please try again.",
                    )
                _uiState.update {
                    it.copy(
                        error = mapped.message,
                        errorTitle = mapped.title,
                    )
                }
            }
        }
    }

    fun setMuted(
        conversationId: String,
        mutedUntil: Long?,
    ) {
        applicationScope.launch(ioDispatcher) {
            try {
                mlsSdkManager.updateMutedUntil(conversationId, mutedUntil)
            } catch (e: Exception) {
                Timber.e(e, "Failed to update mute state for $conversationId")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't update mute setting",
                        fallbackMessage = "We couldn't update mute settings right now. Please try again.",
                    )
                _uiState.update {
                    it.copy(
                        error = mapped.message,
                        errorTitle = mapped.title,
                    )
                }
            }
        }
    }

    fun markAllRead(conversationId: String) {
        applicationScope.launch(ioDispatcher) {
            try {
                mlsSdkManager.markConversationRead(conversationId)
            } catch (e: Exception) {
                Timber.e(e, "Failed to mark conversation read $conversationId")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't mark as read",
                        fallbackMessage = "We couldn't mark this conversation as read right now. Please try again.",
                    )
                _uiState.update {
                    it.copy(
                        error = mapped.message,
                        errorTitle = mapped.title,
                    )
                }
            }
        }
    }

    // Bluesky conversation operations
    fun markBlueskyRead(convoId: String) {
        viewModelScope.launch {
            unifiedChatRepository.setConvoRead(convoId)
        }
    }

    fun setBlueskyMuted(
        convoId: String,
        muted: Boolean,
    ) {
        viewModelScope.launch {
            unifiedChatRepository.setBlueskyMuted(convoId, muted)
        }
    }

    fun leaveBlueskyConvo(convoId: String) {
        viewModelScope.launch {
            unifiedChatRepository.leaveBlueskyConvo(convoId)
        }
    }

    /**
     * Resolves the other participant's DID for a direct (non-group) Bluesky conversation,
     * excluding the signed-in user. Returns `null` for group conversations or when no
     * single other participant can be resolved safely.
     */
    fun resolveOtherMemberDid(conversation: UnifiedConversation.Bluesky): String? {
        val currentDid = sessionManager.getSession()?.did
        val members = conversation.convo.members
        return if (currentDid == null || members.size > 2) {
            null
        } else {
            members.filter { it.did != currentDid }.singleOrNull()?.did
        }
    }

    fun loadBlockStateForDid(otherDid: String) {
        val repo = profileRepository ?: return
        val currentDid = sessionManager.getSession()?.did
        if (otherDid == currentDid) return
        viewModelScope.launch {
            repo.getProfile(otherDid).onSuccess { profile ->
                _uiState.update { state ->
                    val updated = state.blockedByMeUris.toMutableMap()
                    val blockUri = profile.blockUri
                    if (profile.isBlocked && blockUri != null) {
                        updated[otherDid] = blockUri
                    } else {
                        updated.remove(otherDid)
                    }
                    state.copy(blockedByMeUris = updated)
                }
            }
        }
    }

    fun blockUser(did: String) {
        val repo = profileRepository ?: return
        val currentDid = sessionManager.getSession()?.did
        if (did == currentDid) return
        viewModelScope.launch {
            repo.blockUser(did).fold(
                onSuccess = { blockUri ->
                    _uiState.update { state ->
                        state.copy(
                            blockedByMeUris = state.blockedByMeUris + (did to blockUri),
                            snackbarMessage = "Account blocked",
                        )
                    }
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to block user $did")
                    _uiState.update { it.copy(snackbarMessage = "Failed to block account") }
                },
            )
        }
    }

    fun unblockUser(did: String) {
        val repo = profileRepository
        val currentDid = sessionManager.getSession()?.did
        val blockUri = _uiState.value.blockedByMeUris[did]
        if (repo == null || did == currentDid || blockUri == null) return
        viewModelScope.launch {
            repo.unblockUser(blockUri).fold(
                onSuccess = {
                    _uiState.update { state ->
                        state.copy(
                            blockedByMeUris = state.blockedByMeUris - did,
                            snackbarMessage = "Account unblocked",
                        )
                    }
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to unblock user $did")
                    _uiState.update { it.copy(snackbarMessage = "Failed to unblock account") }
                },
            )
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        pollHandle?.close()
    }
}
