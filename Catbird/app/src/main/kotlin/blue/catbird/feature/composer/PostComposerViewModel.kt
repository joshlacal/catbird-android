package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.repository.GifRepository
import blue.catbird.data.repository.LinkResolver
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.QuoteRef
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.getLists
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getProfile
import blue.catbird.services.posting.FacetDetector
import blue.catbird.services.posting.LinkCardSuggester
import blue.catbird.services.media.MediaCompressor
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.PublishStage
import blue.catbird.services.posting.ThreadPublishRequest
import blue.catbird.services.posting.VideoUploadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

data class MentionToken(
    val query: String,
    val startIndex: Int,
    val endIndex: Int,
)

internal fun detectMentionToken(text: String, cursor: Int): MentionToken? {
    if (cursor <= 0 || cursor > text.length) return null
    val lastAt = text.lastIndexOf('@', cursor - 1)
    if (lastAt == -1) return null
    if (lastAt > 0 && !text[lastAt - 1].isWhitespace()) return null

    val sub = text.substring(lastAt + 1, cursor)
    if (sub.contains(' ') || sub.contains('\n')) return null

    return MentionToken(query = sub, startIndex = lastAt, endIndex = cursor)
}

sealed interface ComposerEvent {
    data class ShowToast(val message: String) : ComposerEvent
    data class PostSuccess(val rootUri: String) : ComposerEvent
    data object CloseComposer : ComposerEvent
}

data class ComposerUiState(
    val threadState: ComposerThreadState = ComposerThreadState(),
    val isPosting: Boolean = false,
    val publishStage: PublishStage? = null,
    val publishQueued: Boolean = false,
    val error: String? = null,
    val postedUri: String? = null,
    val isLoadingTarget: Boolean = false,
    val targetAuthorHandle: String? = null,
    val targetText: String? = null,
    val isReplying: Boolean = false,
    val isQuoting: Boolean = false,
    val mentionSuggestions: List<TypeaheadProfile> = emptyList(),
    val mentionQueryActive: Boolean = false,
    val myLists: List<ListRef> = emptyList(),
    val suggestedLanguage: LanguageSuggester.Suggestion? = null,
    val requireAltText: Boolean = false,
    val openGalleryOnStart: Boolean = false,
    val userAvatarUrl: String? = null,
    val userHandle: String? = null,
) {
    val activePost: ComposerPostDraft get() = threadState.activePost

    val canPost: Boolean
        get() {
            if (isPosting || isLoadingTarget) return false
            val activePosts = threadState.posts.filterNot { it.isEmpty }
            if (activePosts.isEmpty()) return false

            for (post in activePosts) {
                if (FacetDetector.shortenedGraphemeLength(post.text) > 300) return false
                if (post.video is ComposerVideoState.Error) return false
                if (requireAltText) {
                    if (post.images.any { it.altText.isBlank() }) return false
                    if (post.gif != null && post.gif.alt.isBlank()) return false
                    if (post.video != null && post.video.altText.isBlank()) return false
                }
            }
            return true
        }

    val missingAltWarning: Boolean
        get() {
            if (!requireAltText) return false
            val active = activePost
            return (active.images.isNotEmpty() && active.images.any { it.altText.isBlank() }) ||
                (active.gif != null && active.gif.alt.isBlank()) ||
                (active.video != null && active.video.altText.isBlank())
        }
}

@HiltViewModel
class PostComposerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val postingService: PostingService,
    private val searchRepository: SearchRepository,
    private val linkResolver: LinkResolver,
    private val gifRepository: GifRepository,
    private val draftRepository: DraftRepository,
    private val settingsRepository: SettingsRepository,
    private val preferencesRepository: PreferencesRepository,
    private val languageSuggester: LanguageSuggester,
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val videoMetadataExtractor: VideoMetadataExtractor = VideoMetadataExtractor(context, ioDispatcher),
    private val videoUploadManager: VideoUploadManager = VideoUploadManager(
        MediaCompressor(context, videoMetadataExtractor, ioDispatcher),
        postingService
    ),
) : ViewModel() {

    private val replyToUri: String? = savedStateHandle["replyToUri"]
    private val quoteUri: String? = savedStateHandle["quoteUri"]
    private val mentionArg: String? = savedStateHandle["mention"]
    private val initialTextArg: String? = savedStateHandle["initialText"]
    private val openGalleryArg: Boolean = savedStateHandle["openGallery"] ?: false

    private var replyRef: ReplyRef? = null
    private var quoteRef: QuoteRef? = null

    private val linkSuggester = LinkCardSuggester()
    private val pastSuggested = ConcurrentHashMap.newKeySet<String>()
    private var prevLinks = emptyList<LinkCardSuggester.DetectedLink>()

    private val videoUploadJobs = ConcurrentHashMap<String, Job>()

    private val _events = MutableSharedFlow<ComposerEvent>()
    val events: SharedFlow<ComposerEvent> = _events.asSharedFlow()

    private val _uiState = MutableStateFlow(
        ComposerUiState(
            isReplying = replyToUri != null,
            isQuoting = quoteUri != null,
            openGalleryOnStart = openGalleryArg,
        )
    )
    val uiState: StateFlow<ComposerUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var activeMentionToken: MentionToken? = null

    private val json = Json { ignoreUnknownKeys = true }
    private var isRestored: Boolean = false

    init {
        restoreOrInitState()
        observePreferences()
    }

    private fun restoreOrInitState() {
        val savedJson: String? = savedStateHandle["composerState"]
        if (savedJson != null) {
            try {
                val state = json.decodeFromString<ComposerThreadState>(savedJson)
                _uiState.update { it.copy(threadState = state) }
                isRestored = true
            } catch (e: Exception) {
                Timber.w(e, "Failed to restore composerState from SavedStateHandle")
                initFromNavArgs()
                return
            }

            // Ensure target post replyRef & quoteRef are restored across process death
            val targetUri = replyToUri ?: quoteUri
            if (targetUri != null && replyRef == null && quoteRef == null) {
                fetchTargetPost(targetUri)
            }
        } else {
            initFromNavArgs()
        }
    }

    private fun initFromNavArgs() {
        val (initThreadgate, initQuotesDisabled) = threadgateSettingsFromPref(
            runCatching { preferencesRepository.preferences.value.postInteractionSettings }.getOrNull()
        )
        var state = ComposerThreadState(
            languages = listOf(settingsRepository.postLanguage.ifBlank { "en" }),
            threadgate = initThreadgate,
            quotesDisabled = initQuotesDisabled,
        )

        // Handle initial text & mention
        val initText = buildString {
            if (!mentionArg.isNullOrBlank()) {
                append("@$mentionArg ")
            }
            if (!initialTextArg.isNullOrBlank()) {
                append(initialTextArg)
            }
        }

        if (initText.isNotBlank()) {
            val activeId = state.posts[0].id
            state = composerReduce(state, ComposerAction.UpdateText(activeId, initText))

            // Run immediate link suggestion on initial text
            val detected = detectLinksInText(initText)
            val suggested = linkSuggester.suggest(immediate = true, next = detected, prev = emptyList(), pastSuggested = pastSuggested)
            if (suggested != null) {
                state = composerReduce(state, ComposerAction.AttachLink(activeId, suggested))
            }
        }

        _uiState.update { it.copy(threadState = state) }

        // Fetch target post for reply/quote
        val targetUri = replyToUri ?: quoteUri
        if (targetUri != null) {
            fetchTargetPost(targetUri)
        }
    }

    private fun observePreferences() {
        val shouldObserveLanguages = !isRestored || _uiState.value.threadState.languages.isEmpty()
        if (shouldObserveLanguages) {
            viewModelScope.launch {
                settingsRepository.observePostLanguage()
                    .drop(if (isRestored && _uiState.value.threadState.languages.isNotEmpty()) 1 else 0)
                    .collect { lang ->
                        if (!isRestored || _uiState.value.threadState.languages.isEmpty()) {
                            val codes = lang.split(",").filter { it.isNotBlank() }.take(3)
                            if (codes.isNotEmpty()) {
                                dispatch(ComposerAction.SetLanguages(codes))
                            }
                        }
                    }
            }
        }

        if (!isRestored) {
            viewModelScope.launch {
                preferencesRepository.preferences
                    .drop(if (isRestored) 1 else 0)
                    .map { it.postInteractionSettings }
                    .distinctUntilChanged()
                    .collect { pref ->
                        if (!isRestored) {
                            val (settings, quotesDisabled) = threadgateSettingsFromPref(pref)
                            dispatch(ComposerAction.SetThreadgate(settings))
                            dispatch(ComposerAction.SetQuotesDisabled(quotesDisabled))
                        }
                    }
            }
        }

        viewModelScope.launch {
            val session = sessionManager.getSession()
            val gatewaySession = sessionManager.getGatewaySession()
            val activeDid = gatewaySession?.did ?: session?.did ?: atProtoClient.getDid()
            if (activeDid != null) {
                val meta = runCatching { sessionManager.getAccountsMetadata()[activeDid] }.getOrNull()
                val cachedHandle = meta?.first ?: gatewaySession?.handle ?: session?.handle
                val cachedAvatar = meta?.second
                if (cachedHandle != null || cachedAvatar != null) {
                    _uiState.update {
                        it.copy(
                            userAvatarUrl = cachedAvatar ?: it.userAvatarUrl,
                            userHandle = cachedHandle ?: it.userHandle,
                        )
                    }
                }
                if (cachedAvatar == null) {
                    runCatching {
                        val resp = atProtoClient.app.bsky.actor.getProfile(
                            blue.catbird.petrel.generated.AppBskyActorGetProfileParameters(
                                actor = blue.catbird.petrel.core.types.ATIdentifier.parse(activeDid),
                            )
                        )
                        resp.data
                    }.onSuccess { profile ->
                        if (profile != null) {
                            val avatar = profile.avatar?.toString()
                            val handle = profile.handle.toString()
                            _uiState.update {
                                it.copy(
                                    userAvatarUrl = avatar ?: it.userAvatarUrl,
                                    userHandle = handle.ifBlank { it.userHandle },
                                )
                            }
                            runCatching { sessionManager.setAccountMetadata(activeDid, handle, avatar) }
                        }
                    }
                }

                // Curate lists for threadgate
                runCatching {
                    val resp = atProtoClient.app.bsky.graph.getLists(
                        blue.catbird.petrel.generated.AppBskyGraphGetListsParameters(
                            actor = blue.catbird.petrel.core.types.ATIdentifier.parse(activeDid),
                            limit = 50,
                        )
                    )
                    resp.data?.lists?.map { list ->
                        ListRef(
                            uri = list.uri.toString(),
                            name = list.name,
                            avatar = list.avatar?.toString(),
                        )
                    } ?: emptyList()
                }.onSuccess { lists ->
                    _uiState.update { it.copy(myLists = lists) }
                }
            }
        }
    }

    private fun persistState(state: ComposerThreadState) {
        try {
            val encoded = json.encodeToString(state)
            savedStateHandle["composerState"] = encoded
        } catch (e: Exception) {
            Timber.w(e, "Failed to serialize composer state into SavedStateHandle")
        }
    }

    fun dispatch(action: ComposerAction) {
        val next = composerReduce(_uiState.value.threadState, action)
        _uiState.update { it.copy(threadState = next) }
        persistState(next)
    }

    private fun fetchTargetPost(uri: String) {
        _uiState.update { it.copy(isLoadingTarget = true) }
        viewModelScope.launch {
            try {
                val resp = atProtoClient.app.bsky.feed.getPosts(
                    AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(uri)))
                )
                val targetPost = resp.data?.posts?.firstOrNull()
                    ?: throw Exception("Target post not found")

                // Check blocked author guard
                val viewer = targetPost.author.viewer
                if (viewer?.blocking != null || viewer?.blockedBy == true) {
                    _events.emit(ComposerEvent.ShowToast("Cannot interact with a blocked user"))
                    _events.emit(ComposerEvent.CloseComposer)
                    return@launch
                }

                val authorHandle = targetPost.author.handle.toString()
                val text = (targetPost.record as? kotlinx.serialization.json.JsonObject)
                    ?.get("text")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: ""

                if (replyToUri != null) {
                    val parentUri = targetPost.uri.toString()
                    val parentCid = targetPost.cid.toString()
                    replyRef = ReplyRef(
                        parentUri = parentUri,
                        parentCid = parentCid,
                        rootUri = parentUri,
                        rootCid = parentCid,
                        parentAuthorHandle = authorHandle,
                        parentAuthorDisplayName = targetPost.author.displayName,
                        parentText = text,
                    )
                } else if (quoteUri != null) {
                    quoteRef = QuoteRef(
                        uri = targetPost.uri.toString(),
                        cid = targetPost.cid.toString(),
                        authorHandle = authorHandle,
                        authorDisplayName = targetPost.author.displayName,
                        text = text,
                    )
                    dispatch(ComposerAction.AttachLink(_uiState.value.activePost.id, quoteUri))
                }

                _uiState.update {
                    it.copy(
                        isLoadingTarget = false,
                        targetAuthorHandle = authorHandle,
                        targetText = text,
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch target post")
                _uiState.update { it.copy(isLoadingTarget = false) }
            }
        }
    }

    fun onTextChanged(postId: String, text: String, cursorPos: Int) {
        dispatch(ComposerAction.UpdateText(postId, text))

        // Check mention token
        val token = detectMentionToken(text, cursorPos)
        activeMentionToken = token
        searchJob?.cancel()

        if (token != null && token.query.isNotEmpty()) {
            _uiState.update { it.copy(mentionQueryActive = true) }
            searchJob = viewModelScope.launch {
                delay(250)
                searchRepository.searchActorsTypeahead(token.query, limit = 6)
                    .onSuccess { list ->
                        _uiState.update {
                            it.copy(
                                mentionSuggestions = list,
                                mentionQueryActive = false,
                            )
                        }
                    }
                    .onFailure {
                        _uiState.update {
                            it.copy(mentionSuggestions = emptyList(), mentionQueryActive = false)
                        }
                    }
            }
        } else {
            _uiState.update { it.copy(mentionSuggestions = emptyList(), mentionQueryActive = false) }
        }

        // Link suggestions
        val nextLinks = detectLinksInText(text)
        val suggestedUrl = linkSuggester.suggest(
            immediate = false,
            next = nextLinks,
            prev = prevLinks,
            pastSuggested = pastSuggested,
        )
        prevLinks = nextLinks
        if (suggestedUrl != null) {
            dispatch(ComposerAction.AttachLink(postId, suggestedUrl))
        }

        // Language suggestion
        viewModelScope.launch {
            val deviceLocales = listOf(java.util.Locale.getDefault().language)
            val suggestion = languageSuggester.suggest(
                text = text,
                currentLanguages = _uiState.value.threadState.languages,
                deviceLocales = deviceLocales,
            )
            _uiState.update { it.copy(suggestedLanguage = suggestion) }
        }
    }

    private fun detectLinksInText(text: String): List<LinkCardSuggester.DetectedLink> {
        val urlRegex = Regex("""https?://[^\s<>\[\]()'"]*[^\s<>\[\]()'"\.,;:!?]""")
        return urlRegex.findAll(text).map { match ->
            val end = match.range.last + 1
            val textAfter = text.substring(end)
            LinkCardSuggester.DetectedLink(
                url = match.value,
                byteEnd = end,
                textAfter = textAfter,
            )
        }.toList()
    }

    fun acceptMention(handle: String) {
        val token = activeMentionToken ?: return
        val active = _uiState.value.activePost
        val originalText = active.text

        if (token.startIndex >= 0 && token.endIndex <= originalText.length && token.startIndex <= token.endIndex) {
            val replacement = "@$handle "
            val newText = originalText.substring(0, token.startIndex) + replacement + originalText.substring(token.endIndex)
            dispatch(ComposerAction.UpdateText(active.id, newText))
            _uiState.update {
                it.copy(
                    mentionSuggestions = emptyList(),
                    mentionQueryActive = false,
                )
            }
        }
        activeMentionToken = null
    }

    fun acceptSuggestedLanguage(langCode: String) {
        dispatch(ComposerAction.SetLanguages(listOf(langCode)))
        _uiState.update { it.copy(suggestedLanguage = null) }
    }

    fun dismissSuggestedLanguage() {
        _uiState.update { it.copy(suggestedLanguage = null) }
    }

    fun addImages(uris: List<Uri>, contentResolver: ContentResolver) {
        val activeId = _uiState.value.activePost.id
        val currentImages = _uiState.value.activePost.images

        val capResult = applyGalleryCap(currentImages.size, uris.size)
        when (capResult) {
            is AddImagesResult.Full -> {
                viewModelScope.launch {
                    _events.emit(ComposerEvent.ShowToast("You can only add up to 10 images per post"))
                }
                return
            }
            is AddImagesResult.Partial -> {
                viewModelScope.launch {
                    _events.emit(ComposerEvent.ShowToast("Only ${capResult.added} of ${uris.size} images added; limit is 10"))
                }
            }
            is AddImagesResult.Ok -> {}
        }

        viewModelScope.launch(ioDispatcher) {
            val toProcess = uris.take(10 - currentImages.size)
            val newRefs = mutableListOf<ComposerImageRef>()

            for (uri in toProcess) {
                try {
                    val (file, width, height) = processAndSaveImage(uri, contentResolver)
                    newRefs.add(
                        ComposerImageRef(
                            id = UUID.randomUUID().toString(),
                            uri = Uri.fromFile(file).toString(),
                            width = width,
                            height = height,
                        )
                    )
                } catch (e: Exception) {
                    Timber.e(e, "Failed to process image: $uri")
                }
            }

            withContext(Dispatchers.Main) {
                dispatch(ComposerAction.AddImages(activeId, newRefs))
            }
        }
    }

    private fun processAndSaveImage(uri: Uri, contentResolver: ContentResolver): Triple<File, Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }

        val srcWidth = options.outWidth
        val srcHeight = options.outHeight
        val longestEdge = maxOf(srcWidth, srcHeight)
        val maxEdge = 2048

        var sampleSize = 1
        while (longestEdge / sampleSize > maxEdge) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        } ?: throw Exception("Failed to decode bitmap from $uri")

        val currentWidth = bitmap.width
        val currentHeight = bitmap.height
        val scaled = if (currentWidth > maxEdge || currentHeight > maxEdge) {
            val ratio = currentWidth.toFloat() / currentHeight.toFloat()
            val (tw, th) = if (currentWidth > currentHeight) {
                maxEdge to (maxEdge / ratio).toInt().coerceAtLeast(1)
            } else {
                (maxEdge * ratio).toInt().coerceAtLeast(1) to maxEdge
            }
            Bitmap.createScaledBitmap(bitmap, tw, th, true).also {
                if (it != bitmap) bitmap.recycle()
            }
        } else {
            bitmap
        }

        val outFile = File(context.cacheDir, "img_${UUID.randomUUID()}.jpg")
        var quality = 90
        while (quality >= 10) {
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, bos)
            val bytes = bos.toByteArray()
            if (bytes.size <= 1_000_000 || quality == 10) {
                FileOutputStream(outFile).use { it.write(bytes) }
                break
            }
            quality -= 10
        }
        val outWidth = scaled.width
        val outHeight = scaled.height
        scaled.recycle()

        return Triple(outFile, outWidth, outHeight)
    }

    fun onImageCropped(imageId: String, croppedUri: Uri) {
        val activeId = _uiState.value.activePost.id
        viewModelScope.launch(ioDispatcher) {
            try {
                val (file, width, height) = processAndSaveImage(croppedUri, context.contentResolver)
                withContext(Dispatchers.Main) {
                    dispatch(
                        ComposerAction.SetImageCrop(
                            postId = activeId,
                            imageId = imageId,
                            newUri = Uri.fromFile(file).toString(),
                            width = width,
                            height = height,
                        )
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to process cropped image: $croppedUri")
            }
        }
    }

    fun addVideo(uri: Uri, contentResolver: ContentResolver) {
        val activeId = _uiState.value.activePost.id
        viewModelScope.launch {
            val metadata = videoMetadataExtractor.extract(uri, contentResolver)
            if (metadata == null) {
                _uiState.update { it.copy(error = "Failed to process video") }
                return@launch
            }

            if (metadata.durationMs > DraftPost.MAX_VIDEO_DURATION_MS) {
                _uiState.update { it.copy(error = "Videos must be 60 seconds or less.") }
                return@launch
            }

            if (metadata.sizeBytes > DraftPost.MAX_VIDEO_SIZE_BYTES) {
                _uiState.update { it.copy(error = "Video size exceeds 50MB limit") }
                return@launch
            }

            val idleState = ComposerVideoState.Idle(uri = uri.toString())
            dispatch(ComposerAction.SetVideo(activeId, idleState))

            // Start transcoding and upload pipeline
            startVideoUpload(activeId, uri)
        }
    }

    private fun startVideoUpload(postId: String, uri: Uri) {
        videoUploadJobs[postId]?.cancel()
        val job = viewModelScope.launch(ioDispatcher) {
            try {
                videoUploadManager.processAndUploadVideo(uri, postId).collect { state ->
                    dispatch(ComposerAction.SetVideoState(postId, state))

                    if (state is ComposerVideoState.Done) {
                        if (_uiState.value.publishQueued) {
                            checkAndPublishQueued()
                        }
                    } else if (state is ComposerVideoState.Error) {
                        _uiState.update { it.copy(publishQueued = false) }
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Video upload pipeline failed for $postId")
                val errorState = ComposerVideoState.Error(
                    uri = uri.toString(),
                    message = e.message ?: "Video processing failed",
                )
                dispatch(ComposerAction.SetVideoState(postId, errorState))
                _uiState.update { it.copy(publishQueued = false) }
            }
        }
        videoUploadJobs[postId] = job
    }

    fun removeVideo(postId: String) {
        videoUploadJobs[postId]?.cancel()
        videoUploadJobs.remove(postId)
        dispatch(ComposerAction.RemoveVideo(postId))
    }

    fun publish() {
        if (!_uiState.value.canPost) return

        // Check in-flight video transcoding or uploads
        val hasInFlightVideo = _uiState.value.threadState.posts.any {
            it.video is ComposerVideoState.Transcoding || it.video is ComposerVideoState.Uploading || it.video is ComposerVideoState.Processing || it.video is ComposerVideoState.Idle
        }
        if (hasInFlightVideo) {
            _uiState.update { it.copy(publishQueued = true) }
            return
        }

        executePublish()
    }

    private fun checkAndPublishQueued() {
        val hasInFlight = _uiState.value.threadState.posts.any {
            it.video is ComposerVideoState.Transcoding || it.video is ComposerVideoState.Uploading || it.video is ComposerVideoState.Processing || it.video is ComposerVideoState.Idle
        }
        if (!hasInFlight && _uiState.value.publishQueued) {
            _uiState.update { it.copy(publishQueued = false) }
            executePublish()
        }
    }

    private fun executePublish() {
        _uiState.update { it.copy(isPosting = true, error = null) }

        viewModelScope.launch {
            try {
                val nonTrailingPosts = _uiState.value.threadState.posts.filterNot { it.isEmpty }
                if (nonTrailingPosts.isEmpty()) {
                    _uiState.update { it.copy(isPosting = false) }
                    return@launch
                }

                val draftPosts = nonTrailingPosts.map { post ->
                    val resolvedExternal = post.linkUrl?.let { url ->
                        linkResolver.resolve(url).getOrNull() as? ResolvedLink.External
                    }
                    val postImages = post.images.map { img ->
                        PostImage(
                            uri = Uri.parse(img.uri),
                            altText = img.altText,
                            aspectRatio = if (img.width > 0 && img.height > 0) {
                                blue.catbird.domain.model.AspectRatio(img.width, img.height)
                            } else null,
                        )
                    }
                    val postVideo = (post.video as? ComposerVideoState.Done)?.let { vid ->
                        PostVideo(
                            uri = Uri.parse(vid.uri),
                            durationMs = 0L,
                            width = vid.width,
                            height = vid.height,
                            altText = vid.altText,
                            captions = vid.captions,
                        )
                    }

                    DraftPost(
                        text = post.text.trim(),
                        images = postImages,
                        video = postVideo,
                        gif = post.gif,
                        externalLink = resolvedExternal,
                        labels = post.labels,
                        languages = _uiState.value.threadState.languages,
                    )
                }

                val request = ThreadPublishRequest(
                    posts = draftPosts,
                    replyTo = replyRef,
                    threadgate = _uiState.value.threadState.threadgate,
                    quotesDisabled = _uiState.value.threadState.quotesDisabled,
                    languages = _uiState.value.threadState.languages,
                    onStage = { stage ->
                        _uiState.update { it.copy(publishStage = stage) }
                    },
                )

                val result = postingService.publishThread(request)
                if (result.isSuccess) {
                    val rootUri = result.getOrThrow().first()
                    settingsRepository.savePostLanguageToHistory()

                    // Cleanup draft if it was loaded
                    _uiState.value.threadState.draftId?.let { id ->
                        draftRepository.delete(id, emptySet())
                    }

                    savedStateHandle.remove<String>("composerState")
                    _uiState.update { it.copy(isPosting = false, postedUri = rootUri) }
                    _events.emit(ComposerEvent.PostSuccess(rootUri))
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Post failed to upload. Please check your Internet connection and try again."
                    _uiState.update { it.copy(isPosting = false, error = err) }
                }
            } catch (e: Exception) {
                Timber.e(e, "Publish thread failed")
                _uiState.update {
                    it.copy(
                        isPosting = false,
                        error = e.message ?: "Post failed to upload. Please check your Internet connection and try again.",
                    )
                }
            }
        }
    }

}
