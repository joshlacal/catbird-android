package blue.catbird.ui.moderation

import blue.catbird.domain.model.ModerationProfile

data class BlockedAccountsUiState(
    val accounts: List<ModerationProfile> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val error: String? = null,
    val unblockingDid: String? = null
) {
    val hasMore: Boolean get() = cursor != null
}

sealed class BlockedAccountsUiEvent {
    data object Load : BlockedAccountsUiEvent()
    data object LoadMore : BlockedAccountsUiEvent()
    data class Unblock(val did: String) : BlockedAccountsUiEvent()
    data object DismissError : BlockedAccountsUiEvent()
}
