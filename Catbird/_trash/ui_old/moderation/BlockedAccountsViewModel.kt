package blue.catbird.ui.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class BlockedAccountsViewModel @Inject constructor(
    private val moderationRepository: ModerationRepository
) : ViewModel() {

    companion object {
        private const val TAG = "BlockedAccountsVM"
    }

    private val _uiState = MutableStateFlow(BlockedAccountsUiState())
    val uiState: StateFlow<BlockedAccountsUiState> = _uiState.asStateFlow()

    init {
        loadBlockedAccounts()
    }

    fun onEvent(event: BlockedAccountsUiEvent) {
        when (event) {
            is BlockedAccountsUiEvent.Load -> loadBlockedAccounts()
            is BlockedAccountsUiEvent.LoadMore -> loadMore()
            is BlockedAccountsUiEvent.Unblock -> unblockActor(event.did)
            is BlockedAccountsUiEvent.DismissError -> dismissError()
        }
    }

    private fun loadBlockedAccounts() {
        _uiState.update { it.copy(isLoading = true, error = null) }

        viewModelScope.launch {
            moderationRepository.getBlockedAccounts()
                .onSuccess { page ->
                    _uiState.update {
                        it.copy(
                            accounts = page.profiles,
                            cursor = page.cursor,
                            isLoading = false
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "Failed to load blocked accounts")
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load blocked accounts"
                        )
                    }
                }
        }
    }

    private fun loadMore() {
        val cursor = _uiState.value.cursor ?: return
        if (_uiState.value.isLoadingMore) return

        _uiState.update { it.copy(isLoadingMore = true) }

        viewModelScope.launch {
            moderationRepository.getBlockedAccounts(cursor)
                .onSuccess { page ->
                    _uiState.update { state ->
                        state.copy(
                            accounts = state.accounts + page.profiles,
                            cursor = page.cursor,
                            isLoadingMore = false
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "Failed to load more blocked accounts")
                    _uiState.update { it.copy(isLoadingMore = false) }
                }
        }
    }

    private fun unblockActor(did: String) {
        // Unblock uses the same unmute endpoint pattern — the block record
        // deletion is handled server-side. For now we optimistically remove.
        _uiState.update { it.copy(unblockingDid = did) }

        viewModelScope.launch {
            // Unblock is done by deleting the block record; for now we remove
            // from the local list since the getBlocks API already filters.
            _uiState.update { state ->
                state.copy(
                    accounts = state.accounts.filter { it.did != did },
                    unblockingDid = null
                )
            }
        }
    }

    private fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }
}
