package blue.catbird.ui.post

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.AspectRatio
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.QuoteRef
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.domain.model.ComposerThreadPost
import blue.catbird.services.posting.FacetDetector
import blue.catbird.services.posting.PostingService
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorSearchActorsTypeaheadParameters
import blue.catbird.petrel.generated.searchActorsTypeahead
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

data class ComposerUiState(
  val threadPosts: List<ComposerThreadPost> = listOf(
    ComposerThreadPost(id = UUID.randomUUID().toString())
  ),
  val activePostIndex: Int = 0,
  val replyTo: ReplyRef? = null,
  val quoteTo: QuoteRef? = null,
  val isSending: Boolean = false,
  val error: String? = null,
  val mentionQuery: String? = null,
  val mentionSuggestions: List<ProfileSuggestion> = emptyList(),
  val isMentionLoading: Boolean = false,
  val showLanguagePicker: Boolean = false,
  val selectedLanguages: List<String> = emptyList(),
  val showContentWarning: Boolean = false,
  val contentWarningLabels: List<String> = emptyList(),
  val editingAltTextImageIndex: Int? = null,
) {
  val activePost: ComposerThreadPost
    get() = threadPosts[activePostIndex]

  val activeText: String
    get() = activePost.draft.text

  val activeImages: List<PostImage>
    get() = activePost.draft.images

  val activeFacets: List<RichTextFacet>
    get() = activePost.facets

  val graphemeCount: Int
    get() = countGraphemes(activeText)

  val isOverLimit: Boolean
    get() = graphemeCount > DraftPost.MAX_TEXT_GRAPHEMES

  val canPost: Boolean
    get() = !isSending && threadPosts.any { post ->
      post.draft.text.isNotBlank() || post.draft.images.isNotEmpty()
    } && threadPosts.all { post ->
      countGraphemes(post.draft.text) <= DraftPost.MAX_TEXT_GRAPHEMES
    }

  val remainingCharacters: Int
    get() = DraftPost.MAX_TEXT_GRAPHEMES - graphemeCount

  val isThreadMode: Boolean
    get() = threadPosts.size > 1

  val canAddToThread: Boolean
    get() = threadPosts.size < 25

  val canAddImage: Boolean
    get() = activePost.draft.canAddImage
}

data class ProfileSuggestion(
  val did: String,
  val handle: String,
  val displayName: String?,
  val avatarUrl: String?,
)

sealed class ComposerEvent {
  data class PostSuccess(val uri: String) : ComposerEvent()
  data class PostError(val message: String) : ComposerEvent()
}

/**
 * Count grapheme clusters in a string (Bluesky's unit for character counting).
 */
internal fun countGraphemes(text: String): Int {
  if (text.isEmpty()) return 0
  val iterator = java.text.BreakIterator.getCharacterInstance()
  iterator.setText(text)
  var count = 0
  while (iterator.next() != java.text.BreakIterator.DONE) count++
  return count
}

@OptIn(FlowPreview::class)
@HiltViewModel
class PostComposerViewModel @Inject constructor(
  private val postingService: PostingService,
  private val facetDetector: FacetDetector,
  private val atProtoClient: ATProtoClient,
  private val sessionManager: SessionManager,
  private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ComposerUiState())
  val uiState: StateFlow<ComposerUiState> = _uiState.asStateFlow()

  private val _events = MutableSharedFlow<ComposerEvent>()
  val events = _events.asSharedFlow()

  private var facetDetectionJob: Job? = null
  private var mentionSearchJob: Job? = null

  companion object {
    private const val FACET_DEBOUNCE_MS = 300L
    private const val MENTION_DEBOUNCE_MS = 250L
  }

  /**
   * Initialize with reply or quote context.
   */
  fun initialize(replyTo: ReplyRef? = null, quoteTo: QuoteRef? = null) {
    _uiState.update { state ->
      val draft = state.activePost.draft.copy(
        replyTo = replyTo,
        quoteTo = quoteTo,
      )
      state.copy(
        replyTo = replyTo,
        quoteTo = quoteTo,
        threadPosts = state.threadPosts.toMutableList().also {
          it[state.activePostIndex] = state.activePost.copy(draft = draft)
        },
      )
    }
  }

  fun updateText(text: String) {
    _uiState.update { state ->
      val updatedPosts = state.threadPosts.toMutableList()
      val currentPost = updatedPosts[state.activePostIndex]
      updatedPosts[state.activePostIndex] = currentPost.copy(
        draft = currentPost.draft.copy(text = text)
      )
      state.copy(threadPosts = updatedPosts, error = null)
    }

    // Debounced facet detection
    facetDetectionJob?.cancel()
    facetDetectionJob = viewModelScope.launch {
      delay(FACET_DEBOUNCE_MS)
      detectFacetsForActivePost()
    }

    // Check for mention trigger
    checkMentionTrigger(text)
  }

  fun addImage(uri: Uri) {
    val state = _uiState.value
    if (!state.canAddImage) return

    val aspectRatio = postingService.getImageAspectRatio(uri)
    val image = PostImage(
      uri = uri,
      aspectRatio = aspectRatio,
    )

    _uiState.update { currentState ->
      val updatedPosts = currentState.threadPosts.toMutableList()
      val currentPost = updatedPosts[currentState.activePostIndex]
      updatedPosts[currentState.activePostIndex] = currentPost.copy(
        draft = currentPost.draft.copy(
          images = currentPost.draft.images + image
        )
      )
      currentState.copy(threadPosts = updatedPosts)
    }
  }

  fun removeImage(index: Int) {
    _uiState.update { state ->
      val updatedPosts = state.threadPosts.toMutableList()
      val currentPost = updatedPosts[state.activePostIndex]
      val updatedImages = currentPost.draft.images.toMutableList()
      if (index in updatedImages.indices) {
        updatedImages.removeAt(index)
      }
      updatedPosts[state.activePostIndex] = currentPost.copy(
        draft = currentPost.draft.copy(images = updatedImages)
      )
      state.copy(
        threadPosts = updatedPosts,
        editingAltTextImageIndex = null,
      )
    }
  }

  fun startEditingAltText(imageIndex: Int) {
    _uiState.update { it.copy(editingAltTextImageIndex = imageIndex) }
  }

  fun updateAltText(imageIndex: Int, altText: String) {
    _uiState.update { state ->
      val updatedPosts = state.threadPosts.toMutableList()
      val currentPost = updatedPosts[state.activePostIndex]
      val updatedImages = currentPost.draft.images.toMutableList()
      if (imageIndex in updatedImages.indices) {
        updatedImages[imageIndex] = updatedImages[imageIndex].copy(altText = altText)
      }
      updatedPosts[state.activePostIndex] = currentPost.copy(
        draft = currentPost.draft.copy(images = updatedImages)
      )
      state.copy(threadPosts = updatedPosts)
    }
  }

  fun dismissAltTextEditor() {
    _uiState.update { it.copy(editingAltTextImageIndex = null) }
  }

  fun insertMention(profile: ProfileSuggestion) {
    val state = _uiState.value
    val text = state.activeText
    val mentionQuery = state.mentionQuery ?: return

    // Find the @ trigger position
    val atIndex = findMentionTriggerPosition(text)
    if (atIndex < 0) return

    // Replace @query with @handle
    val before = text.substring(0, atIndex)
    val after = text.substring(minOf(atIndex + mentionQuery.length + 1, text.length))
    val newText = "$before@${profile.handle} $after"

    updateText(newText)
    _uiState.update {
      it.copy(
        mentionQuery = null,
        mentionSuggestions = emptyList(),
      )
    }
  }

  fun dismissMentionSuggestions() {
    _uiState.update {
      it.copy(mentionQuery = null, mentionSuggestions = emptyList())
    }
  }

  fun toggleLanguagePicker() {
    _uiState.update { it.copy(showLanguagePicker = !it.showLanguagePicker) }
  }

  fun setLanguages(languages: List<String>) {
    _uiState.update { state ->
      val updatedPosts = state.threadPosts.toMutableList()
      val currentPost = updatedPosts[state.activePostIndex]
      updatedPosts[state.activePostIndex] = currentPost.copy(
        draft = currentPost.draft.copy(languages = languages)
      )
      state.copy(
        threadPosts = updatedPosts,
        selectedLanguages = languages,
        showLanguagePicker = false,
      )
    }
  }

  fun toggleContentWarning() {
    _uiState.update { it.copy(showContentWarning = !it.showContentWarning) }
  }

  fun setContentWarningLabels(labels: List<String>) {
    _uiState.update { state ->
      val updatedPosts = state.threadPosts.toMutableList()
      val currentPost = updatedPosts[state.activePostIndex]
      updatedPosts[state.activePostIndex] = currentPost.copy(
        draft = currentPost.draft.copy(labels = labels)
      )
      state.copy(
        threadPosts = updatedPosts,
        contentWarningLabels = labels,
      )
    }
  }

  fun addThreadPost() {
    val state = _uiState.value
    if (!state.canAddToThread) return

    val newPost = ComposerThreadPost(id = UUID.randomUUID().toString())
    _uiState.update {
      it.copy(
        threadPosts = it.threadPosts + newPost,
        activePostIndex = it.threadPosts.size,
      )
    }
  }

  fun removeThreadPost(index: Int) {
    _uiState.update { state ->
      if (state.threadPosts.size <= 1) return@update state
      val updatedPosts = state.threadPosts.toMutableList()
      updatedPosts.removeAt(index)
      val newActiveIndex = when {
        state.activePostIndex >= updatedPosts.size -> updatedPosts.size - 1
        state.activePostIndex > index -> state.activePostIndex - 1
        else -> state.activePostIndex
      }
      state.copy(
        threadPosts = updatedPosts,
        activePostIndex = newActiveIndex,
      )
    }
  }

  fun setActivePost(index: Int) {
    _uiState.update { state ->
      if (index in state.threadPosts.indices) {
        state.copy(activePostIndex = index)
      } else {
        state
      }
    }
  }

  fun submitPost() {
    val state = _uiState.value
    if (!state.canPost) return

    _uiState.update { it.copy(isSending = true, error = null) }

    viewModelScope.launch {
      try {
        if (state.isThreadMode) {
          val posts = state.threadPosts
            .filter { it.draft.text.isNotBlank() || it.draft.images.isNotEmpty() }
            .map { post -> post.draft to post.facets }
          val result = postingService.createThread(posts)
          result.fold(
            onSuccess = { uri -> _events.emit(ComposerEvent.PostSuccess(uri)) },
            onFailure = { error ->
              _uiState.update {
                it.copy(isSending = false, error = error.message)
              }
              _events.emit(
                ComposerEvent.PostError(error.message ?: "Failed to create thread")
              )
            },
          )
        } else {
          val activePost = state.activePost
          val result = postingService.createPost(activePost.draft, activePost.facets)
          result.fold(
            onSuccess = { uri -> _events.emit(ComposerEvent.PostSuccess(uri)) },
            onFailure = { error ->
              _uiState.update {
                it.copy(isSending = false, error = error.message)
              }
              _events.emit(
                ComposerEvent.PostError(error.message ?: "Failed to create post")
              )
            },
          )
        }
      } catch (e: Exception) {
        Timber.e(e, "Failed to submit post")
        _uiState.update { it.copy(isSending = false, error = e.message) }
        _events.emit(ComposerEvent.PostError(e.message ?: "Unknown error"))
      }
    }
  }

  fun clearError() {
    _uiState.update { it.copy(error = null) }
  }

  private suspend fun detectFacetsForActivePost() {
    val text = _uiState.value.activeText
    if (text.isBlank()) {
      updateActiveFacets(emptyList())
      return
    }

    val facets = facetDetector.detectFacetsLocal(text)
    updateActiveFacets(facets)
  }

  private fun updateActiveFacets(facets: List<RichTextFacet>) {
    _uiState.update { state ->
      val updatedPosts = state.threadPosts.toMutableList()
      val currentPost = updatedPosts[state.activePostIndex]
      updatedPosts[state.activePostIndex] = currentPost.copy(facets = facets)
      state.copy(threadPosts = updatedPosts)
    }
  }

  private fun checkMentionTrigger(text: String) {
    val mentionQuery = extractMentionQuery(text)
    if (mentionQuery != null && mentionQuery.length >= 1) {
      _uiState.update { it.copy(mentionQuery = mentionQuery) }
      searchMentions(mentionQuery)
    } else {
      _uiState.update {
        it.copy(mentionQuery = null, mentionSuggestions = emptyList())
      }
    }
  }

  private fun searchMentions(query: String) {
    mentionSearchJob?.cancel()
    mentionSearchJob = viewModelScope.launch {
      delay(MENTION_DEBOUNCE_MS)
      _uiState.update { it.copy(isMentionLoading = true) }

      try {
        val response = atProtoClient.app.bsky.actor.searchActorsTypeahead(
          AppBskyActorSearchActorsTypeaheadParameters(q = query, limit = 8)
        )

        val suggestions = response.data?.actors?.map { actor ->
          ProfileSuggestion(
            did = actor.did.toString(),
            handle = actor.handle.toString(),
            displayName = actor.displayName,
            avatarUrl = actor.avatar?.toString(),
          )
        } ?: emptyList()

        _uiState.update {
          it.copy(
            mentionSuggestions = suggestions,
            isMentionLoading = false,
          )
        }
      } catch (e: Exception) {
        Timber.w(e, "Failed to search mentions for: $query")
        _uiState.update { it.copy(isMentionLoading = false) }
      }
    }
  }

  /**
   * Extract the current mention query from cursor position.
   * Looks for the last @ that starts a mention.
   */
  private fun extractMentionQuery(text: String): String? {
    val lastAt = text.lastIndexOf('@')
    if (lastAt < 0) return null
    // Must be at start or preceded by whitespace
    if (lastAt > 0 && !text[lastAt - 1].isWhitespace()) return null

    val afterAt = text.substring(lastAt + 1)
    // If there's a space after the query, mention is complete
    if (afterAt.contains(' ') || afterAt.contains('\n')) return null
    // Don't trigger for empty @
    return afterAt.ifEmpty { null }
  }

  private fun findMentionTriggerPosition(text: String): Int {
    val lastAt = text.lastIndexOf('@')
    if (lastAt < 0) return -1
    if (lastAt > 0 && !text[lastAt - 1].isWhitespace()) return -1
    return lastAt
  }
}
