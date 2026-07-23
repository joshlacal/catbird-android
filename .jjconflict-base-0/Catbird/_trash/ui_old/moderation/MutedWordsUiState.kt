package blue.catbird.ui.moderation

import blue.catbird.domain.model.MutedWord

data class MutedWordsUiState(
    val words: List<MutedWord> = emptyList(),
    val newWordInput: String = "",
    val selectedTargets: Set<String> = setOf(MutedWord.TARGET_CONTENT, MutedWord.TARGET_TAG),
    val isLoading: Boolean = false,
    val error: String? = null
) {
    val canAdd: Boolean get() = newWordInput.isNotBlank()
}

sealed class MutedWordsUiEvent {
    data class UpdateInput(val text: String) : MutedWordsUiEvent()
    data class ToggleTarget(val target: String) : MutedWordsUiEvent()
    data object AddWord : MutedWordsUiEvent()
    data class DeleteWord(val value: String) : MutedWordsUiEvent()
    data object DismissError : MutedWordsUiEvent()
}
