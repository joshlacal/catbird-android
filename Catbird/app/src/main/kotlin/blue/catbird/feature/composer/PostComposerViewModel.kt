package blue.catbird.feature.composer

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.QuoteRef
import blue.catbird.services.posting.PostingService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import javax.inject.Inject

data class ComposerUiState(
    val text: String = "",
    val isPosting: Boolean = false,
    val error: String? = null,
    val postedUri: String? = null,
    val isLoadingTarget: Boolean = false,
    val targetAuthorHandle: String? = null,
    val targetText: String? = null,
    val targetError: String? = null,
    val isReplying: Boolean = false,
    val isQuoting: Boolean = false,
) {
    val charCount: Int get() = text.graphemeLength()
    val canPost: Boolean get() = text.isNotBlank() && charCount <= 300 && !isPosting && !isLoadingTarget
}

@HiltViewModel
class PostComposerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val threadRepository: ThreadRepository,
    private val postingService: PostingService,
) : ViewModel() {

    private val replyToUri: String? = savedStateHandle["replyToUri"]
    private val quoteUri: String? = savedStateHandle["quoteUri"]

    private var replyRef: ReplyRef? = null
    private var quoteRef: QuoteRef? = null

    private val _uiState = MutableStateFlow(
        ComposerUiState(
            isReplying = replyToUri != null,
            isQuoting = quoteUri != null
        )
    )
    val uiState: StateFlow<ComposerUiState> = _uiState

    init {
        val targetUri = replyToUri ?: quoteUri
        if (targetUri != null) {
            fetchTargetPost(targetUri)
        }
    }

    private fun fetchTargetPost(uri: String) {
        // Set loading synchronously so canPost is false before the fetch coroutine runs.
        _uiState.value = _uiState.value.copy(isLoadingTarget = true, targetError = null)
        viewModelScope.launch {
            threadRepository.getThread(uri)
                .onSuccess { threadTree ->
                    val targetPost = threadTree.main.post
                    val authorHandle = targetPost.author.handle.value
                    val text = targetPost.record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""

                    if (replyToUri != null) {
                        val parentUri = targetPost.uri.value
                        val parentCid = targetPost.cid.value

                        val replyJson = targetPost.record.jsonObject["reply"]?.jsonObject
                        val rootJson = replyJson?.get("root")?.jsonObject
                        val rootUri = rootJson?.get("uri")?.jsonPrimitive?.contentOrNull
                        val rootCid = rootJson?.get("cid")?.jsonPrimitive?.contentOrNull

                        val finalRootUri = rootUri ?: parentUri
                        val finalRootCid = rootCid ?: parentCid

                        replyRef = ReplyRef(
                            parentUri = parentUri,
                            parentCid = parentCid,
                            rootUri = finalRootUri,
                            rootCid = finalRootCid,
                            parentAuthorHandle = authorHandle,
                            parentAuthorDisplayName = targetPost.author.displayName,
                            parentText = text,
                        )
                    }

                    if (quoteUri != null) {
                        quoteRef = QuoteRef(
                            uri = targetPost.uri.value,
                            cid = targetPost.cid.value,
                            authorHandle = authorHandle,
                            authorDisplayName = targetPost.author.displayName,
                            text = text,
                        )
                    }

                    _uiState.value = _uiState.value.copy(
                        isLoadingTarget = false,
                        targetAuthorHandle = authorHandle,
                        targetText = text,
                    )
                }
                .onFailure { e ->
                    _uiState.value = _uiState.value.copy(
                        isLoadingTarget = false,
                        targetError = e.message ?: "Failed to fetch post",
                    )
                }
        }
    }

    fun updateText(text: String) {
        _uiState.value = _uiState.value.copy(text = text, error = null)
    }

    fun post() {
        val state = _uiState.value
        if (!state.canPost) return

        viewModelScope.launch {
            _uiState.value = state.copy(isPosting = true, error = null)
            val draft = DraftPost(
                text = state.text,
                replyTo = replyRef,
                quoteTo = quoteRef
            )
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
