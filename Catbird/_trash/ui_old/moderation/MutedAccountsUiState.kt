package blue.catbird.ui.moderation

import blue.catbird.domain.model.ModerationProfile

data class MutedAccountsUiState(
    val accounts: List<ModerationProfile> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val error: String? = null,
    val unmutingDid: String? = null
) {
    val hasMore: Boolean get() = cursor != null
}

sealed class MutedAccountsUiEvent {
    data object Load : MutedAccountsUiEvent()
    data object LoadMore : MutedAccountsUiEvent()
    data class Unmute(val did: String) : MutedAccountsUiEvent()
    data object DismissError : MutedAccountsUiEvent()
}
