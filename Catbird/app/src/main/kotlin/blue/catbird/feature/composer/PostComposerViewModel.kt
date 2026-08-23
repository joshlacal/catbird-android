package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.QuoteRef
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.PostImage
import blue.catbird.services.posting.PostingService
import blue.catbird.di.IoDispatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.ProfileView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.util.UUID
import javax.inject.Inject

data class ComposerImage(
    val id: String,
    val bytes: ByteArray,
    val altText: String = "",
    val previewUri: Uri? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as ComposerImage
        if (id != other.id) return false
        if (!bytes.contentEquals(other.bytes)) return false
        if (altText != other.altText) return false
        if (previewUri != other.previewUri) return false
        return true
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + altText.hashCode()
        result = 31 * result + (previewUri?.hashCode() ?: 0)
        return result
    }
}

data class ComposerUiState(
    val text: String = "",
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val images: List<ComposerImage> = emptyList(),
    val video: PostVideo? = null,
    val uploadProgress: Float? = null,
    val isPosting: Boolean = false,
    val error: String? = null,
    val postedUri: String? = null,
    val isLoadingTarget: Boolean = false,
    val targetAuthorHandle: String? = null,
    val targetText: String? = null,
    val targetError: String? = null,
    val isReplying: Boolean = false,
    val isQuoting: Boolean = false,
    val mentionSuggestions: List<ProfileView> = emptyList(),
    val mentionQueryActive: Boolean = false,
    val threadgate: List<String>? = null,
    val languages: List<String> = listOf(java.util.Locale.getDefault().language),
    val labels: List<String> = emptyList(),
) {
    val charCount: Int get() = text.graphemeLength()
    val canPost: Boolean get() = (text.isNotBlank() || images.isNotEmpty() || video != null) && charCount <= 300 && !isPosting && !isLoadingTarget
}

@HiltViewModel
class PostComposerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val threadRepository: ThreadRepository,
    private val postingService: PostingService,
    private val searchRepository: SearchRepository,
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val videoMetadataExtractor: VideoMetadataExtractor = VideoMetadataExtractor(context, ioDispatcher),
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

    private var searchJob: Job? = null
    private var activeMentionToken: MentionToken? = null

    init {
        val targetUri = replyToUri ?: quoteUri
        if (targetUri != null) {
            fetchTargetPost(targetUri)
        }
    }

    private fun fetchTargetPost(uri: String) {
        // Set loading synchronously so canPost is false before the fetch coroutine runs.
        _uiState.update { it.copy(isLoadingTarget = true, targetError = null) }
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

                    _uiState.update {
                        it.copy(
                            isLoadingTarget = false,
                            targetAuthorHandle = authorHandle,
                            targetText = text,
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoadingTarget = false,
                            targetError = e.message ?: "Failed to fetch post",
                        )
                    }
                }
        }
    }

    fun updateText(text: String) {
        onTextChanged(text, text.length)
    }

    fun onTextChanged(text: String, cursorPos: Int) {
        _uiState.update {
            it.copy(
                text = text,
                selectionStart = cursorPos,
                selectionEnd = cursorPos,
                error = null
            )
        }

        val token = detectMentionToken(text, cursorPos)
        activeMentionToken = token

        searchJob?.cancel()

        if (token != null && token.query.isNotEmpty()) {
            _uiState.update { it.copy(mentionQueryActive = true) }
            searchJob = viewModelScope.launch {
                delay(250)
                searchRepository.searchActorsTypeahead(token.query, limit = 6)
                    .onSuccess { list ->
                        val mappedList = list.map { typeahead ->
                            ProfileView(
                                did = typeahead.did,
                                handle = typeahead.handle,
                                displayName = typeahead.displayName,
                                avatarUrl = typeahead.avatarUrl,
                                description = null,
                                isFollowing = false,
                                followUri = null,
                                isFollowedBy = false
                            )
                        }
                        _uiState.update {
                            it.copy(
                                mentionSuggestions = mappedList,
                                mentionQueryActive = false
                            )
                        }
                    }
                    .onFailure { e ->
                        Timber.e(e, "Failed to search actors typeahead for query: ${token.query}")
                        _uiState.update {
                            it.copy(
                                mentionSuggestions = emptyList(),
                                mentionQueryActive = false
                            )
                        }
                    }
            }
        } else {
            _uiState.update {
                it.copy(
                    mentionSuggestions = emptyList(),
                    mentionQueryActive = false
                )
            }
        }
    }

    fun acceptMention(handle: String) {
        val token = activeMentionToken ?: return
        val originalText = _uiState.value.text

        if (token.startIndex >= 0 && token.endIndex <= originalText.length && token.startIndex <= token.endIndex) {
            val replacement = "@$handle "
            val newText = originalText.substring(0, token.startIndex) + replacement + originalText.substring(token.endIndex)
            val newCursorPos = token.startIndex + replacement.length

            _uiState.update {
                it.copy(
                    text = newText,
                    selectionStart = newCursorPos,
                    selectionEnd = newCursorPos,
                    mentionSuggestions = emptyList(),
                    mentionQueryActive = false
                )
            }
        }
        activeMentionToken = null
    }

    fun addImages(uris: List<Uri>, contentResolver: ContentResolver) {
        viewModelScope.launch(Dispatchers.Default) {
            for (uri in uris) {
                if (_uiState.value.images.size >= 4) {
                    break
                }
                try {
                    val options = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }

                    val srcWidth = options.outWidth
                    val srcHeight = options.outHeight
                    if (srcWidth <= 0 || srcHeight <= 0) continue

                    val longestEdge = maxOf(srcWidth, srcHeight)
                    val maxEdge = 2048
                    var sampleSize = 1
                    while (longestEdge / sampleSize > maxEdge) {
                        sampleSize *= 2
                    }

                    val decodeOptions = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                    }
                    val bitmap = contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, decodeOptions)
                    } ?: continue

                    val currentWidth = bitmap.width
                    val currentHeight = bitmap.height
                    val scaledBitmap = if (currentWidth > maxEdge || currentHeight > maxEdge) {
                        val ratio = currentWidth.toFloat() / currentHeight.toFloat()
                        val (targetWidth, targetHeight) = if (currentWidth > currentHeight) {
                            maxEdge to (maxEdge / ratio).toInt().coerceAtLeast(1)
                        } else {
                            (maxEdge * ratio).toInt().coerceAtLeast(1) to maxEdge
                        }
                        Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true).also {
                            if (it != bitmap) {
                                bitmap.recycle()
                            }
                        }
                    } else {
                        bitmap
                    }

                    var quality = 90
                    var compressedBytes: ByteArray? = null
                    while (quality >= 0) {
                        val bos = ByteArrayOutputStream()
                        scaledBitmap.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                        val bytes = bos.toByteArray()
                        if (bytes.size <= 1_000_000) {
                            compressedBytes = bytes
                            break
                        }
                        quality -= 10
                    }
                    scaledBitmap.recycle()

                    if (compressedBytes != null) {
                        val newImage = ComposerImage(
                            id = UUID.randomUUID().toString(),
                            bytes = compressedBytes,
                            previewUri = uri
                        )
                        _uiState.update { state ->
                            if (state.images.size < 4) {
                                state.copy(images = state.images + newImage, video = null)
                            } else {
                                state
                            }
                        }
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Failed to process image: $uri")
                }
            }
        }
    }

    fun removeImage(id: String) {
        _uiState.update { state ->
            state.copy(images = state.images.filterNot { it.id == id })
        }
    }

    fun setAltText(id: String, text: String) {
        _uiState.update { state ->
            state.copy(images = state.images.map { img ->
                if (img.id == id) img.copy(altText = text) else img
            })
        }
    }

    fun addVideo(uri: Uri, contentResolver: ContentResolver) {
        viewModelScope.launch {
            val metadata = videoMetadataExtractor.extract(uri, contentResolver)
            if (metadata == null) {
                _uiState.update { it.copy(error = "Failed to process video") }
                return@launch
            }

            val mime = metadata.mimeType.lowercase()
            if (!mime.startsWith("video/")) {
                _uiState.update { it.copy(error = "Selected file is not a supported video format") }
                return@launch
            }

            val maxSizeBytes = DraftPost.MAX_VIDEO_SIZE_BYTES
            if (metadata.sizeBytes > maxSizeBytes) {
                _uiState.update { it.copy(error = "Video size exceeds 100MB limit") }
                return@launch
            }

            val maxDurationMs = DraftPost.MAX_VIDEO_DURATION_MS
            if (metadata.durationMs > maxDurationMs) {
                _uiState.update { it.copy(error = "Video duration exceeds 60 second limit") }
                return@launch
            }

            val postVideo = PostVideo(
                uri = uri,
                durationMs = metadata.durationMs,
                width = metadata.width,
                height = metadata.height,
                altText = "",
                thumbnailUri = metadata.thumbnailUri,
                sizeBytes = metadata.sizeBytes,
            )

            // Mutual exclusivity: selecting video clears images
            _uiState.update { state ->
                state.copy(
                    video = postVideo,
                    images = emptyList(),
                    error = null,
                )
            }
        }
    }

    fun removeVideo() {
        _uiState.update { it.copy(video = null) }
    }

    fun updateVideoAltText(alt: String) {
        _uiState.update { state ->
            state.copy(video = state.video?.copy(altText = alt))
        }
    }

    fun setThreadgate(threadgate: List<String>?) {
        _uiState.update { it.copy(threadgate = threadgate) }
    }

    fun setLanguages(languages: List<String>) {
        _uiState.update { it.copy(languages = languages) }
    }

    fun setLabels(labels: List<String>) {
        _uiState.update { it.copy(labels = labels) }
    }

    fun post() {
        val state = _uiState.value
        if (!state.canPost) return

        viewModelScope.launch {
            _uiState.update { it.copy(isPosting = true, uploadProgress = null, error = null) }
            
            // Map attachments to PostImages using cached files (offloaded to ioDispatcher)
            val postImages = if (state.images.isEmpty()) {
                emptyList()
            } else {
                withContext(ioDispatcher) {
                    state.images.map { composerImage ->
                        val file = File(context.cacheDir, "compressed_image_${composerImage.id}.jpg")
                        try {
                            file.writeBytes(composerImage.bytes)
                        } catch (e: Exception) {
                            Timber.e(e, "Failed to write compressed image bytes to cache file")
                        }
                        PostImage(
                            uri = Uri.fromFile(file),
                            altText = composerImage.altText
                        )
                    }
                }
            }

            val draft = DraftPost(
                text = state.text,
                images = postImages,
                video = state.video,
                replyTo = replyRef,
                quoteTo = quoteRef,
                languages = state.languages,
                labels = state.labels,
                threadgate = state.threadgate
            )
            val result = if (state.video != null) {
                postingService.createPost(draft, onProgress = { progress ->
                    _uiState.update { it.copy(uploadProgress = progress) }
                })
            } else {
                postingService.createPost(draft)
            }
            result
                .onSuccess { uri ->
                    _uiState.update {
                        it.copy(
                            isPosting = false,
                            uploadProgress = null,
                            postedUri = uri,
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isPosting = false,
                            uploadProgress = null,
                            error = e.message ?: "Failed to post",
                        )
                    }
                }
        }
    }
}

private fun String.graphemeLength(): Int {
    // Bluesky counts grapheme clusters; for a close approximation use code point count
    return codePointCount(0, length)
}

internal data class MentionToken(
    val query: String,
    val startIndex: Int,
    val endIndex: Int
)

internal fun detectMentionToken(text: String, cursor: Int): MentionToken? {
    if (cursor < 0 || cursor > text.length) return null
    val atIndex = text.lastIndexOf('@', startIndex = cursor - 1)
    if (atIndex == -1) return null

    val isValidStart = atIndex == 0 || text[atIndex - 1].isWhitespace()
    if (!isValidStart) return null

    val query = text.substring(atIndex + 1, cursor)
    val isValidChar: (Char) -> Boolean = { char ->
        char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '.' || char == '-'
    }
    if (!query.all(isValidChar)) return null

    return MentionToken(query, atIndex, cursor)
}
