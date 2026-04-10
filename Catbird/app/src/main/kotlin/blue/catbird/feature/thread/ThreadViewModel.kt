package blue.catbird.feature.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.ThreadItemV2
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.net.URLDecoder
import javax.inject.Inject

data class ReplySlice(
    val replies: List<ThreadItemV2>,
    val hasMoreReplies: Boolean = false,
    val moreRepliesCount: Int = 0,
    val continueThreadUri: String? = null,
)

data class ThreadUiState(
    val parents: List<ThreadItemV2> = emptyList(),
    val root: ThreadItemV2? = null,
    val replySlices: List<ReplySlice> = emptyList(),
    val hasOtherReplies: Boolean = false,
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ThreadViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val threadRepository: ThreadRepository,
) : ViewModel() {

    private val postUri: String = URLDecoder.decode(
        savedStateHandle["postUri"] ?: "",
        "UTF-8",
    )

    private val _uiState = MutableStateFlow(ThreadUiState())
    val uiState: StateFlow<ThreadUiState> = _uiState

    init {
        loadThread()
    }

    private fun loadThread() {
        viewModelScope.launch {
            _uiState.value = ThreadUiState(isLoading = true)
            threadRepository.getThreadV2(postUri, above = true, below = 10)
                .onSuccess { thread ->
                    val anchorIdx = thread.items.indexOfFirst { it.uri == postUri }
                        .takeIf { it >= 0 } ?: thread.items.indexOfFirst { it.depth == 0 }
                            .takeIf { it >= 0 } ?: 0

                    val parents = thread.items.subList(0, anchorIdx)
                    val root = thread.items.getOrNull(anchorIdx)
                    val rawReplies = if (anchorIdx < thread.items.lastIndex) {
                        thread.items.subList(anchorIdx + 1, thread.items.size)
                    } else {
                        emptyList()
                    }

                    _uiState.value = ThreadUiState(
                        parents = parents,
                        root = root,
                        replySlices = buildReplySlices(rawReplies),
                        hasOtherReplies = thread.hasOtherReplies,
                        isLoading = false,
                    )
                }
                .onFailure { e ->
                    _uiState.value = ThreadUiState(
                        isLoading = false,
                        error = e.message ?: "Failed to load thread",
                    )
                }
        }
    }

    fun loadOtherReplies() {
        viewModelScope.launch {
            threadRepository.getThreadOtherV2(postUri)
                .onSuccess { otherItems ->
                    val current = _uiState.value
                    _uiState.value = current.copy(
                        replySlices = current.replySlices + buildReplySlices(otherItems),
                        hasOtherReplies = false,
                    )
                }
        }
    }

    companion object {
        private const val MAX_CONNECTED_REPLIES = 2

        fun buildReplySlices(replies: List<ThreadItemV2>): List<ReplySlice> {
            if (replies.isEmpty()) return emptyList()

            val slices = mutableListOf<ReplySlice>()
            var i = 0
            while (i < replies.size) {
                val topReply = replies[i]
                // A top-level reply starts a slice; collect connected deeper replies
                val connected = mutableListOf(topReply)
                var j = i + 1
                while (j < replies.size && replies[j].depth > topReply.depth) {
                    connected.add(replies[j])
                    j++
                }

                if (connected.size <= MAX_CONNECTED_REPLIES + 1) {
                    // Small sub-thread — show all
                    slices.add(ReplySlice(replies = connected))
                } else {
                    // Show first MAX_CONNECTED_REPLIES+1 items, then "Continue thread"
                    val shown = connected.take(MAX_CONNECTED_REPLIES + 1)
                    val remaining = connected.size - shown.size
                    slices.add(
                        ReplySlice(
                            replies = shown,
                            hasMoreReplies = true,
                            moreRepliesCount = remaining,
                            continueThreadUri = connected[1].uri,
                        )
                    )
                }
                i = j
            }
            return slices
        }
    }
}
