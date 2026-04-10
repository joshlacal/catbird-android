package blue.catbird.feature.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.domain.model.DraftPost
import blue.catbird.services.posting.PostingService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ComposerUiState(
    val text: String = "",
    val isPosting: Boolean = false,
    val error: String? = null,
    val postedUri: String? = null,
) {
    val charCount: Int get() = text.graphemeLength()
    val canPost: Boolean get() = text.isNotBlank() && charCount <= 300 && !isPosting
}

@HiltViewModel
class PostComposerViewModel @Inject constructor(
    private val postingService: PostingService,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ComposerUiState())
    val uiState: StateFlow<ComposerUiState> = _uiState

    fun updateText(text: String) {
        _uiState.value = _uiState.value.copy(text = text, error = null)
    }

    fun post() {
        val state = _uiState.value
        if (!state.canPost) return

        viewModelScope.launch {
            _uiState.value = state.copy(isPosting = true, error = null)
            val draft = DraftPost(text = state.text)
            postingService.createPost(draft)
                .onSuccess { uri ->
                    _uiState.value = _uiState.value.copy(
                        isPosting = false,
                        postedUri = uri,
                    )
                }
                .onFailure { e ->
                    _uiState.value = _uiState.value.copy(
                        isPosting = false,
                        error = e.message ?: "Failed to post",
                    )
                }
        }
    }
}

private fun String.graphemeLength(): Int {
    // Bluesky counts grapheme clusters; for a close approximation use code point count
    return codePointCount(0, length)
}
