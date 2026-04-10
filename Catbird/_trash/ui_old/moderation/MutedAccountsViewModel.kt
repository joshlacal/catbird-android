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
class MutedAccountsViewModel @Inject constructor(
    private val moderationRepository: ModerationRepository
) : ViewModel() {

    companion object {
        private const val TAG = "MutedAccountsVM"
    }

    private val _uiState = MutableStateFlow(MutedAccountsUiState())
    val uiState: StateFlow<MutedAccountsUiState> = _uiState.asStateFlow()

    init {
        loadMutedAccounts()
    }

    fun onEvent(event: MutedAccountsUiEvent) {
        when (event) {
            is MutedAccountsUiEvent.Load -> loadMutedAccounts()
            is MutedAccountsUiEvent.LoadMore -> loadMore()
            is MutedAccountsUiEvent.Unmute -> unmuteActor(event.did)
            is MutedAccountsUiEvent.DismissError -> dismissError()
        }
    }

    private fun loadMutedAccounts() {
        _uiState.update { it.copy(isLoading = true, error = null) }

        viewModelScope.launch {
            moderationRepository.getMutedAccounts()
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
                    Timber.e(e, "Failed to load muted accounts")
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load muted accounts"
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
            moderationRepository.getMutedAccounts(cursor)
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
                    Timber.e(e, "Failed to load more muted accounts")
                    _uiState.update { it.copy(isLoadingMore = false) }
                }
        }
    }

    private fun unmuteActor(did: String) {
        _uiState.update { it.copy(unmutingDid = did) }

        viewModelScope.launch {
            moderationRepository.unmuteActor(did)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            accounts = state.accounts.filter { it.did != did },
                            unmutingDid = null
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "Failed to unmute actor: $did")
                    _uiState.update {
                        it.copy(
                            unmutingDid = null,
                            error = "Failed to unmute account"
                        )
                    }
                }
        }
    }

    private fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }
}
