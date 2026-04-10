package blue.catbird.ui.composer

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.data.repository.ProfileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for creating new conversations
 *
 * Manages the state and business logic for the new conversation creation flow.
 * Handles member search, selection, validation, and conversation creation.
 *
 * Features:
 * - Member search with debouncing
 * - Member selection/deselection
 * - Optional title and description
 * - Validation
 * - Conversation creation with error handling
 * - Success event channel
 *
 * Usage:
 * ```
 * @HiltViewModel
 * class NewConversationViewModel @Inject constructor(...)
 *
 * // In Composable:
 * val viewModel: NewConversationViewModel = hiltViewModel()
 * val uiState by viewModel.uiState.collectAsState()
 *
 * // Handle conversation created
 * LaunchedEffect(Unit) {
 *     viewModel.conversationCreated.collect { conversationId ->
 *         navigateToConversation(conversationId)
 *     }
 * }
 * ```
 */
@HiltViewModel
class NewConversationViewModel @Inject constructor(
    private val messagingRepository: MessagingRepository,
    private val authRepository: AuthRepository,
    private val profileRepository: ProfileRepository,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val TAG = "NewConversationVM"
        private const val KEY_USER_DID = "user_did"
        private const val SEARCH_DEBOUNCE_MS = 300L
    }

    private val _uiState = MutableStateFlow(NewConversationUiState())
    val uiState: StateFlow<NewConversationUiState> = _uiState.asStateFlow()

    private val _conversationCreated = Channel<String>(Channel.BUFFERED)
    val conversationCreated = _conversationCreated.receiveAsFlow()

    private var searchJob: Job? = null
    private val userDID: String?
        get() = savedStateHandle.get<String>(KEY_USER_DID)
            ?: (authRepository.authState.value as? AuthState.Authenticated)?.did

    init {
        Log.d(TAG, "NewConversationViewModel initialized")
        // Auto-initialize from auth state
        (authRepository.authState.value as? AuthState.Authenticated)?.did?.let { did ->
            savedStateHandle[KEY_USER_DID] = did
            Log.d(TAG, "Auto-initialized for user: ${did.take(20)}")
        }
    }

    /**
     * Initialize the view model with user context
     *
     * @param userDID The current user's DID
     */
    fun initialize(userDID: String) {
        Log.d(TAG, "Initializing for user: ${userDID.take(20)}")
        savedStateHandle[KEY_USER_DID] = userDID
    }

    /**
     * Update the conversation title
     *
     * @param title The new title
     */
    fun updateTitle(title: String) {
        Log.v(TAG, "updateTitle: $title")

        if (title.length <= NewConversationUiState.MAX_TITLE_LENGTH) {
            _uiState.update { it.copy(title = title) }
        }
    }

    /**
     * Update the conversation description
     *
     * @param description The new description
     */
    fun updateDescription(description: String) {
        Log.v(TAG, "updateDescription: ${description.take(50)}")

        if (description.length <= NewConversationUiState.MAX_DESCRIPTION_LENGTH) {
            _uiState.update { it.copy(description = description) }
        }
    }

    /**
     * Update the search query
     *
     * Triggers a debounced search for users.
     *
     * @param query The search query
     */
    fun updateSearchQuery(query: String) {
        Log.v(TAG, "updateSearchQuery: $query")

        _uiState.update { it.copy(searchQuery = query) }

        // Cancel previous search
        searchJob?.cancel()

        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }

        // Debounced search
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true) }
            delay(SEARCH_DEBOUNCE_MS)
            performSearch(query)
        }
    }

    /**
     * Toggle member selection
     *
     * @param memberDID The DID of the member to toggle
     */
    fun toggleMember(memberDID: String) {
        Log.d(TAG, "toggleMember: $memberDID")

        val currentMembers = _uiState.value.selectedMembers
        val newMembers = if (currentMembers.contains(memberDID)) {
            currentMembers - memberDID
        } else {
            if (currentMembers.size >= NewConversationUiState.MAX_MEMBERS) {
                Log.w(TAG, "Cannot add more members - limit reached")
                _uiState.update {
                    it.copy(
                        error = ConversationError.ValidationError(
                            "Maximum ${NewConversationUiState.MAX_MEMBERS} members allowed"
                        )
                    )
                }
                return
            }
            currentMembers + memberDID
        }

        _uiState.update { it.copy(selectedMembers = newMembers, error = null) }
    }

    /**
     * Remove a selected member
     *
     * @param memberDID The DID of the member to remove
     */
    fun removeMember(memberDID: String) {
        Log.d(TAG, "removeMember: $memberDID")

        _uiState.update {
            it.copy(selectedMembers = it.selectedMembers - memberDID)
        }
    }

    /**
     * Create the conversation
     *
     * Validates inputs, creates the conversation via the repository,
     * and emits the conversation ID on success.
     */
    fun createConversation() {
        val currentState = _uiState.value
        val did = userDID

        Log.i(TAG, "createConversation - members: ${currentState.selectedMembers.size}, title: ${currentState.title}")

        // Validation
        if (did == null) {
            Log.e(TAG, "User DID not set")
            _uiState.update {
                it.copy(error = ConversationError.ValidationError("User not initialized"))
            }
            return
        }

        if (currentState.selectedMembers.size < NewConversationUiState.MIN_MEMBERS) {
            Log.w(TAG, "Not enough members selected")
            _uiState.update {
                it.copy(
                    error = ConversationError.ValidationError(
                        "Select at least ${NewConversationUiState.MIN_MEMBERS} member(s)"
                    )
                )
            }
            return
        }

        if (currentState.selectedMembers.size > NewConversationUiState.MAX_MEMBERS) {
            Log.w(TAG, "Too many members selected")
            _uiState.update {
                it.copy(
                    error = ConversationError.ValidationError(
                        "Maximum ${NewConversationUiState.MAX_MEMBERS} members allowed"
                    )
                )
            }
            return
        }

        if (!currentState.canCreate) {
            Log.w(TAG, "Cannot create conversation - validation failed")
            return
        }

        // Set creating state
        _uiState.update { it.copy(isCreating = true, error = null) }

        // Create conversation
        viewModelScope.launch {
            try {
                Log.d(TAG, "Creating conversation via repository")
                val result = messagingRepository.createConversation(
                    myDid = did,
                    memberDIDs = currentState.selectedMembers,
                    title = currentState.title.ifBlank { null },
                    description = currentState.description.ifBlank { null }
                )

                result.fold(
                    onSuccess = { conversationId ->
                        Log.i(TAG, "Conversation created successfully: $conversationId")

                        // Emit success event
                        _conversationCreated.send(conversationId)

                        // Reset state
                        _uiState.update { NewConversationUiState() }
                    },
                    onFailure = { error ->
                        Log.e(TAG, "Failed to create conversation", error)
                        _uiState.update {
                            it.copy(
                                isCreating = false,
                                error = ConversationError.CreateFailed(
                                    message = error.message ?: "Unknown error",
                                    canRetry = true
                                )
                            )
                        }
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Exception while creating conversation", e)
                _uiState.update {
                    it.copy(
                        isCreating = false,
                        error = ConversationError.UnknownError(e.message ?: "Unknown error")
                    )
                }
            }
        }
    }

    /**
     * Retry creating the conversation after a failure
     */
    fun retryCreate() {
        Log.i(TAG, "Retrying conversation creation")
        val error = _uiState.value.error

        if (error is ConversationError.CreateFailed && error.canRetry) {
            _uiState.update { it.copy(error = null) }
            createConversation()
        } else {
            Log.w(TAG, "Cannot retry - error not retryable")
        }
    }

    /**
     * Clear the current error
     */
    fun clearError() {
        Log.d(TAG, "clearError")
        _uiState.update { it.copy(error = null) }
    }

    /**
     * Perform user search
     *
     * Currently a placeholder that returns mock results.
     * Phase 3/4 will implement actual user directory search.
     *
     * @param query The search query
     */
    private suspend fun performSearch(query: String) {
        Log.d(TAG, "performSearch: $query")

        try {
            val trimmedQuery = query.trim()
            val currentUserDid = userDID
            val selectedMembers = _uiState.value.selectedMembers.toSet()
            val results = profileRepository.searchProfiles(
                query = trimmedQuery,
                limit = 20
            )
                .asSequence()
                .map { actor ->
                    val did = actor.did
                    UserSearchResult(
                        did = did,
                        handle = actor.handle,
                        displayName = actor.displayName,
                        avatarUrl = actor.avatarUrl,
                        isSelected = selectedMembers.contains(did)
                    )
                }
                .filter { result -> result.did != currentUserDid }
                .distinctBy { it.did }
                .toList()

            Log.d(TAG, "Search returned ${results.size} results")

            _uiState.update {
                it.copy(
                    searchResults = results,
                    isSearching = false,
                    error = null
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Search failed", e)
            _uiState.update {
                it.copy(
                    isSearching = false,
                    error = ConversationError.SearchFailed(e.message ?: "Unknown error")
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        Log.d(TAG, "ViewModel cleared")
        searchJob?.cancel()
        _conversationCreated.close()
    }
}
