package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPlacement
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.outbox.AlwaysOnlineNetworkMonitor
import blue.catbird.data.outbox.NoOpOutboxManager
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.repository.DraftSummary
import blue.catbird.data.repository.GifRepository
import blue.catbird.data.repository.LinkResolver
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.QuoteRef
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.domain.model.postLanguageTags
import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.drafts.DraftRecovery
import blue.catbird.feature.composer.drafts.DraftsPanelState
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.composer.state.VideoCaptionRules
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.feature.composer.state.insertBluemoji
import blue.catbird.feature.composer.state.removeBluemojiPlacement
import blue.catbird.navigation.ShareIntentParser
import blue.catbird.network.NetworkMonitor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.getLists
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getProfile
import blue.catbird.services.media.MediaCompressor
import blue.catbird.services.posting.FacetDetector
import blue.catbird.services.posting.LinkCardSuggester
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.PublishStage
import blue.catbird.services.posting.ThreadPublishRequest
import blue.catbird.services.posting.VideoBlobCodec
import blue.catbird.services.posting.VideoUploadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

typealias MentionToken = blue.catbird.ui.components.MentionToken

internal fun detectMentionToken(
    text: String,
    cursor: Int,
): MentionToken? =
    blue.catbird.ui.components
        .detectMentionToken(text, cursor)

sealed interface DraftSaveStatus {
    data object Idle : DraftSaveStatus

    data object Saving : DraftSaveStatus

    data object Saved : DraftSaveStatus

    data class Error(
        val message: String,
        val isLimitReached: Boolean = false,
    ) : DraftSaveStatus
}

enum class ComposerPanel {
    NONE,
    DRAFTS,
    GIF,
}

data class CursorSelectionRequest(
    val postId: String,
    val cursorPosition: Int,
    val nonce: Long,
)

sealed interface ComposerEvent {
    data class ShowToast(
        val message: String,
    ) : ComposerEvent

    data class ShowToastRes(
        @StringRes val messageRes: Int,
    ) : ComposerEvent

    data class PostSuccess(
        val rootUri: String,
    ) : ComposerEvent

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
    val targetFetchFailed: Boolean = false,
    val targetFetchError: String? = null,
    val hasResolvedReplyTarget: Boolean = false,
    val hasResolvedQuoteTarget: Boolean = false,
    val isReplying: Boolean = false,
    val isQuoting: Boolean = false,
    val isOnline: Boolean = true,
    val canQueueOffline: Boolean = false,
    val errorIsTransient: Boolean = false,
    val mentionSuggestions: List<TypeaheadProfile> = emptyList(),
    val mentionQueryActive: Boolean = false,
    val myLists: List<ListRef> = emptyList(),
    val postLanguageHistory: List<String> = emptyList(),
    val savedDefaultThreadgate: List<ThreadgateSetting> = listOf(ThreadgateSetting.Everybody),
    val savedDefaultQuotesDisabled: Boolean = false,
    val suggestedLanguage: LanguageSuggester.Suggestion? = null,
    val requireAltText: Boolean = false,
    val openGalleryOnStart: Boolean = false,
    val userAvatarUrl: String? = null,
    val userDid: String? = null,
    val userHandle: String? = null,
    val draftSaveStatus: DraftSaveStatus = DraftSaveStatus.Idle,
    val activePanel: ComposerPanel = ComposerPanel.NONE,
    val incompleteDraft: DraftSummary? = null,
    val pendingDraftSelection: DraftSummary? = null,
    val draftsPanelState: DraftsPanelState = DraftsPanelState(),
    val gifPanelState: GifPanelState = GifPanelState(),
    val autosaveDisabledForLimit: Boolean = false,
    val pendingCursorSelection: CursorSelectionRequest? = null,
    val resolvedLinks: Map<String, ResolvedLink.External> = emptyMap(),
    val resolvedQuotes: Map<String, ComposerQuotePreview> = emptyMap(),
    val loadingPreviewUrls: Set<String> = emptySet(),
    /** Inline error for the video captions sheet; null when the last attach succeeded. */
    val captionError: String? = null,
) {
    val activePost: ComposerPostDraft get() = threadState.activePost
    val isSavingDraft: Boolean get() = draftSaveStatus is DraftSaveStatus.Saving
    val hasUnsavedDraftEdits: Boolean get() = threadState.isDirty && threadState.posts.any { !it.isEmpty }
    val showDraftsSheet: Boolean get() = activePanel == ComposerPanel.DRAFTS
    val showGifPicker: Boolean get() = activePanel == ComposerPanel.GIF
    val isInteractionSettingsDirty: Boolean
        get() =
            (!isReplying && threadState.threadgate.toSet() != savedDefaultThreadgate.toSet()) ||
                threadState.quotesDisabled != savedDefaultQuotesDisabled

    val canPost: Boolean
        get() {
            if (isPosting || isLoadingTarget || targetFetchFailed) return false
            if (threadState.hasUnresolvedPhotos) return false
            if (isReplying && !hasResolvedReplyTarget) return false
            if (isQuoting && !hasResolvedQuoteTarget) return false
            val activePosts = threadState.posts.filterNot { it.isEmpty }
            if (activePosts.isEmpty()) return false

            for (post in activePosts) {
                if (FacetDetector.shortenedGraphemeLength(post.text) > 300) return false
                if (post.video is ComposerVideoState.Error) return false
                if (post.needsLinkRecovery(resolvedLinks[post.linkUrl])) return false
                if (requireAltText) {
                    if (post.images.any { it.importSource == null && it.altText.isBlank() }) return false
                    if (post.gif != null && post.gif.alt.isBlank()) return false
                    if (post.video != null && post.video.altText.isBlank()) return false
                }
            }
            return true
        }

    val missingAltWarning: Boolean
        get() {
            if (!requireAltText) return false
            return threadState.posts.filterNot { it.isEmpty }.any { post ->
                (post.images.isNotEmpty() && post.images.any { it.importSource == null && it.altText.isBlank() }) ||
                    (post.gif != null && post.gif.alt.isBlank()) ||
                    (post.video != null && post.video.altText.isBlank())
            }
        }
}

@HiltViewModel
class PostComposerViewModel
    @Inject
    constructor(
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
        private val videoUploadManager: VideoUploadManager =
            VideoUploadManager(
                MediaCompressor(context, videoMetadataExtractor, ioDispatcher),
                postingService,
            ),
        private val outboxManager: OutboxManager = NoOpOutboxManager,
        private val networkMonitor: NetworkMonitor = AlwaysOnlineNetworkMonitor,
    ) : ViewModel() {
        private val replyToUri: String? = savedStateHandle["replyToUri"]
        private val quoteUri: String? = savedStateHandle["quoteUri"]
        private val mentionArg: String? = savedStateHandle["mention"]
        private val initialTextArg: String? = savedStateHandle["initialText"]
        private val openGalleryArg: Boolean = savedStateHandle["openGallery"] ?: false
        private val sharedImageUrisArg: String? = savedStateHandle["sharedImageUris"]
        private val sharedVideoUriArg: String? = savedStateHandle["sharedVideoUri"]
        private val outboxIdArg: String? = savedStateHandle["outboxId"]

        private var editingOutboxId: String? = outboxIdArg
        private var hasEditedInteractionSettings: Boolean = false
        private var replyRef: ReplyRef? = null
        private var quoteRef: QuoteRef? = null

        private val linkSuggester = LinkCardSuggester()
        private val pastSuggested = ConcurrentHashMap.newKeySet<String>()
        private var prevLinks = emptyList<LinkCardSuggester.DetectedLink>()

        private val videoUploadJobs = ConcurrentHashMap<String, Job>()
        private val videoMetadataBackfillJobs = ConcurrentHashMap<String, Job>()

        private val _events = MutableSharedFlow<ComposerEvent>()
        val events: SharedFlow<ComposerEvent> = _events.asSharedFlow()

        private val _uiState =
            MutableStateFlow(
                ComposerUiState(
                    isReplying = replyToUri != null,
                    isQuoting = quoteUri != null,
                    openGalleryOnStart = openGalleryArg && savedStateHandle.get<String>("composerState") == null,
                    isOnline = networkMonitor.isCurrentlyOnline(),
                ),
            )
        val uiState: StateFlow<ComposerUiState> = _uiState.asStateFlow()

        private val _canPost = MutableStateFlow(_uiState.value.canPost)
        val canPost: StateFlow<Boolean> = _canPost.asStateFlow()

        private val _activeCharCount = MutableStateFlow(_uiState.value.activeShortenedCharCount())
        val activeCharCount: StateFlow<Int> = _activeCharCount.asStateFlow()

        private val _postIds =
            MutableStateFlow(
                _uiState.value.threadState.posts
                    .map { it.id },
            )
        val postIds: StateFlow<List<String>> = _postIds.asStateFlow()

        private val _topBarState = MutableStateFlow(_uiState.value.toTopBarState())
        internal val topBarState: StateFlow<ComposerTopBarState> = _topBarState.asStateFlow()

        private val _bannersState = MutableStateFlow(_uiState.value.toBannersState())
        internal val bannersState: StateFlow<ComposerBannersState> = _bannersState.asStateFlow()

        private val _mentionState = MutableStateFlow(_uiState.value.toMentionState())
        internal val mentionState: StateFlow<ComposerMentionState> = _mentionState.asStateFlow()

        private val _footerState = MutableStateFlow(_uiState.value.toFooterState())
        internal val footerState: StateFlow<ComposerFooterState> = _footerState.asStateFlow()

        private val _requiresCloseConfirmation = MutableStateFlow(_uiState.value.requiresCloseConfirmation())
        internal val requiresCloseConfirmation: StateFlow<Boolean> = _requiresCloseConfirmation.asStateFlow()

        private val _openGalleryOnStart = MutableStateFlow(_uiState.value.openGalleryOnStart)
        internal val openGalleryOnStart: StateFlow<Boolean> = _openGalleryOnStart.asStateFlow()

        private val _videoGuardState = MutableStateFlow(_uiState.value.toVideoGuardState())
        internal val videoGuardState: StateFlow<ComposerVideoGuardState> = _videoGuardState.asStateFlow()

        private val _overlayTriggerState = MutableStateFlow(_uiState.value.toOverlayTriggerState())
        internal val overlayTriggerState: StateFlow<ComposerOverlayTriggerState> = _overlayTriggerState.asStateFlow()

        fun observePostText(postId: String): Flow<String> =
            uiState
                .map { ui ->
                    ui.threadState.posts
                        .firstOrNull { it.id == postId }
                        ?.text
                        .orEmpty()
                }.distinctUntilChanged()

        internal fun observePostCardState(postId: String): Flow<ComposerPostCardState?> =
            uiState.map { it.toPostCardState(postId) }.distinctUntilChanged()

        internal fun currentPostCardState(postId: String): ComposerPostCardState? = _uiState.value.toPostCardState(postId)

        internal fun requiresCloseConfirmationNow(): Boolean = _uiState.value.requiresCloseConfirmation()

        internal fun hasBluemojiNow(): Boolean =
            _uiState.value.threadState.posts
                .any { it.hasBluemoji }

        private inline fun updateUiState(transform: (ComposerUiState) -> ComposerUiState) {
            val updated = _uiState.updateAndGet(transform)
            syncDerivedFlows(updated)
        }

        private fun syncDerivedFlows(state: ComposerUiState) {
            _canPost.value = state.canPost
            _activeCharCount.value = state.activeShortenedCharCount()
            val ids = state.threadState.posts.map { it.id }
            if (_postIds.value != ids) {
                _postIds.value = ids
            }
            _topBarState.value = state.toTopBarState()
            _bannersState.value = state.toBannersState()
            _mentionState.value = state.toMentionState()
            _footerState.value = state.toFooterState()
            _requiresCloseConfirmation.value = state.requiresCloseConfirmation()
            _openGalleryOnStart.value = state.openGalleryOnStart
            _videoGuardState.value = state.toVideoGuardState()
            _overlayTriggerState.value = state.toOverlayTriggerState()
        }

        private var searchJob: Job? = null
        private var languageSuggestionJob: Job? = null
        private var persistStateJob: Job? = null
        private var hasPendingStatePersistence: Boolean = false
        private var activeMentionToken: MentionToken? = null
        private var draftLoadJob: Job? = null
        private var autosaveJob: Job? = null
        private var activeSaveJob: Job? = null
        private var gifSearchJob: Job? = null
        private var targetFetchJob: Job? = null
        private var nextCursorNonce: Long = 1L

        private val json = Json { ignoreUnknownKeys = true }
        private var isRestored: Boolean = false

        companion object {
            internal const val AUTOSAVE_DEBOUNCE_MS = 3_000L
            internal const val GIF_SEARCH_DEBOUNCE_MS = 300L
            internal const val LANGUAGE_SUGGESTION_DEBOUNCE_MS = 400L
            internal const val PERSIST_STATE_DEBOUNCE_MS = 300L
            private const val CAPTION_STAGING_DIR = "composer-captions"
            internal const val KEY_CAMERA_CAPTURE_OWNER = "cameraCaptureOwner"
            internal const val KEY_CAMERA_CAPTURE_URI = "cameraCaptureUri"
            internal const val KEY_CAMERA_CAPTURE_PATH = "cameraCapturePath"
            internal val URL_REGEX: Regex = composerLinkPattern

            internal fun detectLinksInText(text: String): List<LinkCardSuggester.DetectedLink> {
                if (!text.contains("http://") && !text.contains("https://")) {
                    return emptyList()
                }
                return URL_REGEX
                    .findAll(text)
                    .map { match ->
                        val end = match.range.last + 1
                        val textAfter = text.substring(end)
                        LinkCardSuggester.DetectedLink(
                            url = match.value,
                            byteEnd = end,
                            textAfter = textAfter,
                        )
                    }.toList()
            }

            /**
             * Pre-upload check against the shared limits in [DraftPost]; null when the video fits.
             * Oversize videos are rejected rather than compressed down.
             */
            internal fun videoLimitError(
                durationMs: Long,
                sizeBytes: Long,
            ): String? =
                when {
                    durationMs > DraftPost.MAX_VIDEO_DURATION_MS ->
                        "Videos must be ${DraftPost.maxVideoDurationLabel} or shorter."
                    sizeBytes > DraftPost.MAX_VIDEO_SIZE_BYTES ->
                        "Videos must be ${DraftPost.MAX_VIDEO_SIZE_MB} MB or smaller."
                    else -> null
                }
        }

        private val selections = mutableMapOf<String, IntRange>()

        init {
            restoreOrInitState()
            observePreferences()
        }

        private fun restoreOrInitState() {
            val savedJson: String? = savedStateHandle["composerState"]
            if (savedJson != null) {
                try {
                    val state = json.decodeFromString<ComposerThreadState>(savedJson)
                    updateUiState { it.copy(threadState = state) }
                    isRestored = true
                } catch (e: Exception) {
                    Timber.w(e, "Failed to restore composerState from SavedStateHandle")
                    initFromNavArgs()
                    return
                }

                // Ensure target post replyRef & quoteRef are restored across process death
                val restoredQuote =
                    _uiState.value.threadState.posts
                        .firstOrNull { it.quotePreview != null }
                        ?.quotePreview
                if (quoteUri != null && quoteRef == null && restoredQuote != null && restoredQuote.cid.isNotBlank()) {
                    quoteRef =
                        QuoteRef(
                            uri = restoredQuote.uri,
                            cid = restoredQuote.cid,
                            authorHandle = restoredQuote.authorHandle,
                            authorDisplayName = restoredQuote.authorDisplayName,
                            text = restoredQuote.text,
                        )
                    updateUiState { it.copy(hasResolvedQuoteTarget = true) }
                }
                val targetUri = replyToUri ?: quoteUri
                if (targetUri != null && replyRef == null && quoteRef == null) {
                    fetchTargetPost(targetUri)
                } else if (!outboxIdArg.isNullOrBlank() && replyRef == null && quoteRef == null) {
                    restoreOutboxRefs(outboxIdArg)
                }

                // Video jobs do not survive process death; restart any upload left mid-pipeline.
                reconcileVideoUploads()

                // Hydrate any restored quote or link previews
                _uiState.value.threadState.posts.forEach { post ->
                    val uri = post.quoteUri
                    if (uri != null && post.quotePreview?.authorHandle.isNullOrBlank()) {
                        resolveQuoteMetadata(post.id, uri)
                    }
                    val link = post.linkUrl
                    if (link != null) {
                        resolveLinkPreview(link)
                    }
                }
            } else {
                initFromNavArgs()
            }
        }

        private fun initFromNavArgs() {
            val (initThreadgate, initQuotesDisabled) =
                threadgateSettingsFromPref(
                    runCatching { preferencesRepository.preferences.value.postInteractionSettings }.getOrNull(),
                )
            var state =
                ComposerThreadState(
                    languages = postLanguageTags(listOf(settingsRepository.postLanguage)).ifEmpty { listOf("en") },
                    threadgate = initThreadgate,
                    quotesDisabled = initQuotesDisabled,
                )

            // Handle initial text & mention
            val initText =
                buildString {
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

            updateUiState {
                it.copy(
                    threadState = state,
                    savedDefaultThreadgate = initThreadgate,
                    savedDefaultQuotesDisabled = initQuotesDisabled,
                )
            }

            if (!outboxIdArg.isNullOrBlank()) {
                hydrateFromOutbox(outboxIdArg)
                return
            }

            state.posts.firstOrNull()?.let { firstPost ->
                val attachedQuote = firstPost.quoteUri
                if (attachedQuote != null && firstPost.quotePreview == null) {
                    resolveQuoteMetadata(firstPost.id, attachedQuote)
                }
                val attachedLink = firstPost.linkUrl
                if (attachedLink != null) {
                    resolveLinkPreview(attachedLink)
                }
            }

            // Fetch target post for reply/quote
            val targetUri = replyToUri ?: quoteUri
            if (targetUri != null) {
                fetchTargetPost(targetUri)
            }

            // Attach shared media URIs from Android share intents (only on fresh init, never duplicated on restore)
            attachSharedMediaFromNavArgs()
        }

        private fun attachSharedMediaFromNavArgs() {
            val sharedVideo = ShareIntentParser.decodeSingleUri(sharedVideoUriArg)
            if (sharedVideo != null) {
                addVideo(sharedVideo.toUri(), context.contentResolver)
                return
            }
            val sharedImages = ShareIntentParser.decodeUriList(sharedImageUrisArg)
            if (sharedImages.isNotEmpty()) {
                addImages(sharedImages.map { it.toUri() }, context.contentResolver)
            }
        }

        private fun hydrateFromOutbox(outboxId: String) {
            viewModelScope.launch {
                val payload =
                    loadEditableOutboxPayload(outboxId) ?: run {
                        editingOutboxId = null
                        return@launch
                    }

                val hydratedReplyRef = buildOutboxReplyRef(payload)
                val hydratedQuoteRef = buildOutboxQuoteRef(payload)
                replyRef = hydratedReplyRef
                quoteRef = hydratedQuoteRef

                val payloadLanguages = postLanguageTags(payload.languages)
                val currentThread = _uiState.value.threadState
                val hydratedPost = buildHydratedOutboxPost(payload, hydratedQuoteRef)
                val hydratedThread =
                    currentThread.copy(
                        posts = listOf(hydratedPost),
                        activePostIndex = 0,
                        languages = payloadLanguages.ifEmpty { currentThread.languages },
                        hasExplicitLanguages = payloadLanguages.isNotEmpty(),
                        draftId = null,
                        isDirty = false,
                    )

                updateUiState {
                    it.copy(
                        threadState = hydratedThread,
                        isReplying = hydratedReplyRef != null,
                        hasResolvedReplyTarget = hydratedReplyRef != null,
                        isQuoting = hydratedQuoteRef != null,
                        hasResolvedQuoteTarget = hydratedQuoteRef != null,
                        targetFetchFailed = false,
                        targetFetchError = null,
                    )
                }
                persistState(hydratedThread)
                hydrateOutboxSideEffects(hydratedPost, hydratedReplyRef, hydratedQuoteRef, payload.needsReplyRootHealing)
            }
        }

        private suspend fun loadEditableOutboxPayload(outboxId: String): PostOutboxPayload? {
            val entity =
                runCatching { outboxManager.getActionById(outboxId) }
                    .onFailure {
                        if (it is CancellationException) throw it
                        Timber.w(it, "Failed to load outbox action %s", outboxId)
                    }.getOrNull()
            val activeDid = sessionManager.getGatewaySession()?.did ?: sessionManager.getSession()?.did
            val ownerDid = entity?.ownerDid
            val belongsToAnotherAccount =
                !activeDid.isNullOrBlank() &&
                    !ownerDid.isNullOrBlank() &&
                    !ownerDid.equals(activeDid, ignoreCase = true)
            if (entity == null || entity.actionType != OutboxActionType.CREATE_POST || belongsToAnotherAccount) {
                Timber.w("Outbox action %s not found, not editable, or belongs to another account", outboxId)
                return null
            }
            return runCatching { json.decodeFromString<PostOutboxPayload>(entity.payloadJson) }
                .onFailure { Timber.w(it, "Failed to decode PostOutboxPayload for %s", outboxId) }
                .getOrNull()
        }

        private fun buildOutboxReplyRef(payload: PostOutboxPayload): ReplyRef? {
            val parentUri = payload.replyParentUri
            val parentCid = payload.replyParentCid
            val rootUri = payload.replyRootUri
            val rootCid = payload.replyRootCid
            val hasParent = parentUri != null && parentCid != null
            val hasRoot = rootUri != null && rootCid != null
            return if (hasParent && hasRoot) {
                ReplyRef(
                    parentUri = parentUri,
                    parentCid = parentCid,
                    rootUri = rootUri,
                    rootCid = rootCid,
                )
            } else {
                null
            }
        }

        private fun buildOutboxQuoteRef(payload: PostOutboxPayload): QuoteRef? {
            val uri = payload.quoteUri
            val cid = payload.quoteCid
            return if (uri != null && cid != null) {
                QuoteRef(uri = uri, cid = cid)
            } else {
                null
            }
        }

        private fun buildHydratedOutboxPost(
            payload: PostOutboxPayload,
            hydratedQuoteRef: QuoteRef?,
        ): ComposerPostDraft {
            val images =
                payload.imageUris.mapIndexed { index, uriStr ->
                    ComposerImageRef(
                        id = UUID.randomUUID().toString(),
                        uri = uriStr,
                        altText = payload.imageAltTexts.getOrElse(index) { "" },
                        width = payload.imageAspectWidths.getOrElse(index) { 0 },
                        height = payload.imageAspectHeights.getOrElse(index) { 0 },
                    )
                }
            val videoState =
                payload.videoUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                    ComposerVideoState.Idle(
                        uri = uriStr,
                        altText = payload.videoAltText,
                    )
                }
            val quotePreview =
                hydratedQuoteRef?.let {
                    ComposerQuotePreview(uri = it.uri, cid = it.cid)
                }
            return ComposerPostDraft(
                text = payload.text,
                labels = payload.labels,
                images = images,
                video = videoState,
                quoteUri = hydratedQuoteRef?.uri,
                quotePreview = quotePreview,
                bluemojiSticker = payload.bluemojiSticker,
                bluemojiPlacements = payload.bluemojiPlacements,
            )
        }

        private fun hydrateOutboxSideEffects(
            hydratedPost: ComposerPostDraft,
            hydratedReplyRef: ReplyRef?,
            hydratedQuoteRef: QuoteRef?,
            needsReplyRootHealing: Boolean,
        ) {
            if (hydratedReplyRef != null) {
                fetchOutboxReplyMetadata(hydratedReplyRef.parentUri, needsReplyRootHealing)
            }
            if (hydratedQuoteRef != null) {
                resolveQuoteMetadata(hydratedPost.id, hydratedQuoteRef.uri)
            }
            if (hydratedPost.video != null) {
                reconcileVideoUploads()
            }
        }

        private fun restoreOutboxRefs(outboxId: String) {
            viewModelScope.launch {
                val payload = loadEditableOutboxPayload(outboxId) ?: return@launch

                val restoredReplyRef = buildOutboxReplyRef(payload)
                if (restoredReplyRef != null) {
                    replyRef = restoredReplyRef
                    updateUiState {
                        it.copy(
                            isReplying = true,
                            hasResolvedReplyTarget = true,
                        )
                    }
                    fetchOutboxReplyMetadata(restoredReplyRef.parentUri, payload.needsReplyRootHealing)
                }

                val hasRestoredQuote =
                    _uiState.value.threadState.posts
                        .any { it.quoteUri != null }
                if (hasRestoredQuote && payload.quoteUri != null && payload.quoteCid != null) {
                    quoteRef = QuoteRef(uri = payload.quoteUri, cid = payload.quoteCid)
                    updateUiState {
                        it.copy(
                            isQuoting = true,
                            hasResolvedQuoteTarget = true,
                        )
                    }
                }
            }
        }

        private fun fetchOutboxReplyMetadata(
            parentUri: String,
            needsRootHealing: Boolean,
        ) {
            viewModelScope.launch {
                val targetPost =
                    runCatching {
                        atProtoClient.app.bsky.feed
                            .getPosts(AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(parentUri))))
                            .data
                            ?.posts
                            ?.firstOrNull()
                    }.onFailure {
                        if (it is CancellationException) throw it
                    }.getOrNull() ?: return@launch

                val authorHandle = targetPost.author.handle.toString()
                val text =
                    (targetPost.record as? kotlinx.serialization.json.JsonObject)
                        ?.get("text")
                        ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: ""

                val existing = replyRef ?: return@launch
                replyRef =
                    if (needsRootHealing) {
                        blue.catbird.services.posting.ReplyRootResolver.replyRefFor(
                            parentUri = targetPost.uri.toString(),
                            parentCid = targetPost.cid.toString(),
                            parentRecord = targetPost.record,
                            parentAuthorHandle = authorHandle,
                            parentAuthorDisplayName = targetPost.author.displayName,
                            parentText = text,
                        )
                    } else {
                        existing.copy(
                            parentAuthorHandle = authorHandle,
                            parentAuthorDisplayName = targetPost.author.displayName,
                            parentText = text,
                        )
                    }

                updateUiState {
                    it.copy(
                        targetAuthorHandle = authorHandle,
                        targetText = text,
                    )
                }
            }
        }

        private suspend fun removeSupersededOutboxAction() {
            val outboxId = editingOutboxId ?: return
            runCatching { outboxManager.removeAction(outboxId) }
                .onFailure {
                    if (it is CancellationException) throw it
                    Timber.w(it, "Failed to remove superseded outbox action %s", outboxId)
                }
            editingOutboxId = null
            savedStateHandle.remove<String>("outboxId")
        }

        private fun observePreferences() {
            updateUiState {
                it.copy(
                    requireAltText = settingsRepository.requireAltText,
                    postLanguageHistory = settingsRepository.postLanguageHistory,
                    isOnline = networkMonitor.isCurrentlyOnline(),
                )
            }
            viewModelScope.launch {
                settingsRepository
                    .observePostLanguageHistory()
                    .distinctUntilChanged()
                    .collect { history ->
                        updateUiState { it.copy(postLanguageHistory = history) }
                    }
            }
            viewModelScope.launch {
                networkMonitor.isOnline
                    .distinctUntilChanged()
                    .collect { online ->
                        updateUiState { it.copy(isOnline = online) }
                    }
            }
            viewModelScope.launch {
                settingsRepository
                    .observeRequireAltText()
                    .distinctUntilChanged()
                    .collect { required ->
                        updateUiState { it.copy(requireAltText = required) }
                    }
            }

            // Defaults only seed a new composer or a legacy restoration with no recorded choice.
            val initial = _uiState.value.threadState
            if (!initial.hasExplicitLanguages && (!isRestored || initial.languages.isEmpty())) {
                viewModelScope.launch {
                    settingsRepository.observePostLanguage().take(1).collect { language ->
                        val codes = postLanguageTags(listOf(language))
                        updateUiState { ui ->
                            val thread = ui.threadState
                            val hasLockedLanguages =
                                thread.hasExplicitLanguages || thread.draftId != null || editingOutboxId != null
                            if (codes.isEmpty() || hasLockedLanguages) {
                                ui
                            } else {
                                ui.copy(threadState = thread.copy(languages = codes))
                            }
                        }
                    }
                }
            }

            viewModelScope.launch {
                preferencesRepository.preferences
                    .map { it.postInteractionSettings }
                    .distinctUntilChanged()
                    .collect { pref ->
                        val (settings, quotesDisabled) = threadgateSettingsFromPref(pref)
                        updateUiState { ui ->
                            val shouldSeedThread =
                                !isRestored &&
                                    !hasEditedInteractionSettings &&
                                    ui.threadState.draftId == null &&
                                    editingOutboxId == null
                            ui.copy(
                                savedDefaultThreadgate = settings,
                                savedDefaultQuotesDisabled = quotesDisabled,
                                threadState =
                                    if (shouldSeedThread) {
                                        ui.threadState.copy(
                                            threadgate = settings,
                                            quotesDisabled = quotesDisabled,
                                        )
                                    } else {
                                        ui.threadState
                                    },
                            )
                        }
                    }
            }

            viewModelScope.launch {
                val session = sessionManager.getSession()
                val gatewaySession = sessionManager.getGatewaySession()
                val activeDid = gatewaySession?.did ?: session?.did ?: atProtoClient.getDid()
                if (activeDid != null) {
                    updateUiState { it.copy(userDid = activeDid) }
                    val meta = runCatching { sessionManager.getAccountsMetadata()[activeDid] }.getOrNull()
                    val cachedHandle = meta?.first ?: gatewaySession?.handle ?: session?.handle
                    val cachedAvatar = meta?.second
                    if (cachedHandle != null || cachedAvatar != null) {
                        updateUiState {
                            it.copy(
                                userAvatarUrl = cachedAvatar ?: it.userAvatarUrl,
                                userHandle = cachedHandle ?: it.userHandle,
                            )
                        }
                    }
                    if (cachedAvatar == null) {
                        runCatching {
                            val resp =
                                atProtoClient.app.bsky.actor.getProfile(
                                    blue.catbird.petrel.generated.AppBskyActorGetProfileParameters(
                                        actor =
                                            blue.catbird.petrel.core.types.ATIdentifier
                                                .parse(activeDid),
                                    ),
                                )
                            resp.data
                        }.onSuccess { profile ->
                            if (profile != null) {
                                val avatar = profile.avatar?.toString()
                                val handle = profile.handle.toString()
                                updateUiState {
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
                        val resp =
                            atProtoClient.app.bsky.graph.getLists(
                                blue.catbird.petrel.generated.AppBskyGraphGetListsParameters(
                                    actor =
                                        blue.catbird.petrel.core.types.ATIdentifier
                                            .parse(activeDid),
                                    limit = 50,
                                ),
                            )
                        resp.data?.lists?.map { list ->
                            ListRef(
                                uri = list.uri.toString(),
                                name = list.name,
                                avatar = list.avatar?.toString(),
                            )
                        } ?: emptyList()
                    }.onSuccess { lists ->
                        updateUiState { it.copy(myLists = lists) }
                    }
                }
            }
        }

        private fun persistState(state: ComposerThreadState) {
            persistStateJob?.cancel()
            persistStateJob = null
            hasPendingStatePersistence = false
            try {
                val encoded = json.encodeToString(state)
                savedStateHandle["composerState"] = encoded
            } catch (e: Exception) {
                Timber.w(e, "Failed to serialize composer state into SavedStateHandle")
            }
        }

        private fun scheduleDebouncedPersistState() {
            hasPendingStatePersistence = true
            persistStateJob?.cancel()
            persistStateJob =
                viewModelScope.launch {
                    delay(PERSIST_STATE_DEBOUNCE_MS)
                    flushPendingStatePersistence()
                }
        }

        fun flushPendingStatePersistence() {
            persistStateJob?.cancel()
            persistStateJob = null
            if (!hasPendingStatePersistence) return
            persistState(_uiState.value.threadState)
        }

        override fun onCleared() {
            cancelLanguageSuggestion()
            flushPendingStatePersistence()
        }

        private fun cancelLanguageSuggestion() {
            languageSuggestionJob?.cancel()
            languageSuggestionJob = null
        }

        private fun prepareAction(action: ComposerAction): Boolean =
            when (action) {
                is ComposerAction.SetThreadgate,
                is ComposerAction.SetQuotesDisabled,
                -> {
                    hasEditedInteractionSettings = true
                    false
                }
                is ComposerAction.RestoreFromDraft -> {
                    selections.clear()
                    cancelLanguageSuggestion()
                    hasEditedInteractionSettings = true
                    true
                }
                is ComposerAction.Clear -> {
                    selections.clear()
                    cancelLanguageSuggestion()
                    hasEditedInteractionSettings = false
                    true
                }
                else -> false
            }

        fun dispatch(action: ComposerAction) {
            val resetsDraft = prepareAction(action)
            val previousState = _uiState.value.threadState
            val next = composerReduce(previousState, action)
            updateUiState {
                it.copy(
                    threadState = next,
                    suggestedLanguage = if (resetsDraft) null else it.suggestedLanguage,
                )
            }
            if (action is ComposerAction.UpdateText) {
                scheduleDebouncedPersistState()
            } else {
                persistState(next)
            }

            if (action is ComposerAction.AttachLink) {
                val updatedPost = next.posts.firstOrNull { it.id == action.postId }
                if (updatedPost?.quoteUri == action.url && updatedPost.quotePreview == null) {
                    resolveQuoteMetadata(action.postId, action.url)
                } else if (updatedPost?.linkUrl == action.url) {
                    resolveLinkPreview(action.url)
                }
            } else if (action is ComposerAction.RemoveQuote && _uiState.value.isQuoting) {
                quoteRef = null
                updateUiState {
                    it.copy(
                        isQuoting = false,
                        hasResolvedQuoteTarget = false,
                        targetFetchFailed = false,
                        targetFetchError = null,
                    )
                }
            }

            if (shouldScheduleAutosave(action, next)) {
                scheduleAutosave()
            }
        }

        private fun shouldScheduleAutosave(
            action: ComposerAction,
            state: ComposerThreadState,
        ): Boolean {
            val ui = _uiState.value
            if (ui.isReplying || ui.autosaveDisabledForLimit || ui.isPosting) return false
            if (state.hasUnresolvedPhotos || !state.isDirty || state.posts.all { it.isEmpty }) return false
            return when (action) {
                is ComposerAction.MarkSaved,
                is ComposerAction.RestoreFromDraft,
                is ComposerAction.Clear,
                is ComposerAction.FocusPost,
                is ComposerAction.SetVideoState,
                is ComposerAction.UpdateQuotePreview,
                -> false
                else -> true
            }
        }

        private fun scheduleAutosave() {
            autosaveJob?.cancel()
            autosaveJob =
                viewModelScope.launch {
                    delay(AUTOSAVE_DEBOUNCE_MS)
                    performDraftSave(isAutosave = true, closeOnSuccess = false)
                }
        }

        fun saveDraft(closeOnSuccess: Boolean = true) {
            flushPendingStatePersistence()
            if (!canInitiateDraftSave(closeOnSuccess)) return
            autosaveJob?.cancel()
            viewModelScope.launch {
                // Wait for any in-flight autosave to settle before running explicit save
                activeSaveJob?.join()
                val latest = _uiState.value
                if (latest.isReplying) return@launch
                if (closeOnSuccess && !latest.threadState.isDirty && latest.threadState.draftId != null) {
                    _events.emit(ComposerEvent.CloseComposer)
                    return@launch
                }
                performDraftSave(isAutosave = false, closeOnSuccess = closeOnSuccess)
            }
        }

        private fun canInitiateDraftSave(closeOnSuccess: Boolean): Boolean {
            val ui = _uiState.value
            val blockedByState = ui.isReplying || ui.threadState.hasUnresolvedPhotos
            val blockedByInFlightSave = ui.isSavingDraft && !closeOnSuccess
            return !blockedByState && !blockedByInFlightSave
        }

        fun retrySaveDraft() {
            saveDraft(closeOnSuccess = false)
        }

        private fun canPerformDraftSave(
            currentUi: ComposerUiState,
            isAutosave: Boolean,
        ): Boolean {
            if (currentUi.isReplying) return false
            val blockedForAutosave = isAutosave && (currentUi.autosaveDisabledForLimit || currentUi.isPosting)
            val emptyOrUnresolved = currentUi.threadState.hasUnresolvedPhotos || currentUi.threadState.posts.all { it.isEmpty }
            val deleting = currentUi.draftsPanelState.deletingDraftId
            val deletingCurrent = deleting != null && deleting == currentUi.threadState.draftId
            return !blockedForAutosave && !emptyOrUnresolved && !currentUi.isSavingDraft && !deletingCurrent
        }

        private suspend fun performDraftSave(
            isAutosave: Boolean,
            closeOnSuccess: Boolean,
        ): Boolean {
            if (!canPerformDraftSave(_uiState.value, isAutosave)) return false
            // Pin media keys in state so this and later autosaves reuse the same DraftMediaStore files.
            updateUiState { it.copy(threadState = DraftMapper.withStableLocalRefs(it.threadState)) }
            val stateSnapshot = _uiState.value.threadState
            var succeeded = false

            val saveJob =
                viewModelScope.launch {
                    updateUiState { it.copy(draftSaveStatus = DraftSaveStatus.Saving) }
                    val result = executeDraftSave(stateSnapshot) ?: return@launch
                    result.fold(
                        onSuccess = { savedId ->
                            succeeded = true
                            handleDraftSaveSuccess(savedId, stateSnapshot, closeOnSuccess)
                        },
                        onFailure = { err ->
                            handleDraftSaveFailure(err, isAutosave)
                        },
                    )
                }
            activeSaveJob = saveJob
            saveJob.join()
            return succeeded
        }

        @Suppress("UNCHECKED_CAST")
        private suspend fun executeDraftSave(stateSnapshot: ComposerThreadState): Result<String>? =
            try {
                val raw = draftRepository.save(stateSnapshot, existingId = stateSnapshot.draftId)
                if (raw.isSuccess) {
                    val savedId = (raw as Result<Any?>).getOrNull() as? String
                    if (savedId.isNullOrBlank()) {
                        // Guard against unstubbed relaxed mocks in unrelated unit tests
                        updateUiState { it.copy(draftSaveStatus = DraftSaveStatus.Idle) }
                        null
                    } else {
                        Result.success(savedId)
                    }
                } else {
                    Result.failure(raw.exceptionOrNull() ?: Exception("Failed to save draft"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }

        private suspend fun handleDraftSaveSuccess(
            savedId: String,
            stateSnapshot: ComposerThreadState,
            closeOnSuccess: Boolean,
        ) {
            // Preserve any edits made while the save network call was in flight
            val latestThread = _uiState.value.threadState
            val stillDirty = latestThread != stateSnapshot
            val updatedThread =
                if (stillDirty) {
                    latestThread.copy(draftId = savedId, isDirty = true)
                } else {
                    composerReduce(latestThread, ComposerAction.MarkSaved(savedId))
                }
            updateUiState {
                it.copy(
                    threadState = updatedThread,
                    draftSaveStatus = DraftSaveStatus.Saved,
                    autosaveDisabledForLimit = false,
                )
            }
            persistState(updatedThread)
            if (closeOnSuccess && !stillDirty) {
                _events.emit(ComposerEvent.CloseComposer)
            } else if (stillDirty && !latestThread.hasUnresolvedPhotos) {
                scheduleAutosave()
            }
        }

        private suspend fun handleDraftSaveFailure(
            err: Throwable,
            isAutosave: Boolean,
        ) {
            val isLimit = err is DraftRepository.DraftLimitReachedException
            val message =
                if (isLimit) {
                    "You've reached the draft limit. Delete an existing draft to save a new one."
                } else {
                    UiErrorMapper
                        .map(
                            throwable = err,
                            fallbackTitle = "Couldn't save draft",
                            fallbackMessage = "We couldn't save your draft right now. Please try again.",
                        ).message
                }
            Timber.w(err, "Draft save failed (autosave=$isAutosave)")
            updateUiState {
                it.copy(
                    draftSaveStatus = DraftSaveStatus.Error(message = message, isLimitReached = isLimit),
                    autosaveDisabledForLimit = it.autosaveDisabledForLimit || isLimit,
                )
            }
            if (!isAutosave) {
                _events.emit(ComposerEvent.ShowToast(message))
            }
        }

        fun openDrafts() {
            updateUiState { it.copy(activePanel = ComposerPanel.DRAFTS) }
            loadDrafts()
        }

        fun closeDrafts() {
            updateUiState {
                if (it.activePanel == ComposerPanel.DRAFTS) {
                    it.copy(activePanel = ComposerPanel.NONE, pendingDraftSelection = null)
                } else {
                    it
                }
            }
        }

        fun loadDrafts() {
            viewModelScope.launch {
                updateUiState {
                    it.copy(
                        draftsPanelState = it.draftsPanelState.copy(isLoading = true, errorMessage = null),
                    )
                }
                draftRepository
                    .list()
                    .onSuccess { page ->
                        updateUiState {
                            it.copy(
                                draftsPanelState =
                                    it.draftsPanelState.copy(
                                        drafts = page.drafts,
                                        isLoading = false,
                                        errorMessage = null,
                                    ),
                            )
                        }
                    }.onFailure { err ->
                        Timber.e(err, "Failed to load drafts")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't load drafts",
                                fallbackMessage = "We couldn't load your drafts right now. Please try again.",
                            )
                        updateUiState {
                            it.copy(
                                draftsPanelState =
                                    it.draftsPanelState.copy(
                                        isLoading = false,
                                        errorMessage = mapped.message,
                                    ),
                            )
                        }
                    }
            }
        }

        fun selectDraft(summary: DraftSummary) {
            val current = _uiState.value
            if (current.threadState.hasUnresolvedPhotos) return
            if (current.hasUnsavedDraftEdits) {
                updateUiState { it.copy(pendingDraftSelection = summary) }
                return
            }
            loadAndReplaceDraft(summary)
        }

        fun saveAndSwitchDraft() {
            val current = _uiState.value
            val pending = current.pendingDraftSelection
            val blocked =
                pending == null ||
                    current.isSavingDraft ||
                    draftLoadJob?.isActive == true ||
                    current.threadState.hasUnresolvedPhotos
            if (blocked) return
            autosaveJob?.cancel()
            draftLoadJob =
                viewModelScope.launch {
                    activeSaveJob?.join()
                    val saved =
                        if (!_uiState.value.hasUnsavedDraftEdits) {
                            true
                        } else {
                            performDraftSave(isAutosave = false, closeOnSuccess = false)
                        }
                    if (!saved) {
                        updateUiState {
                            it.copy(
                                pendingDraftSelection = null,
                                activePanel = ComposerPanel.NONE,
                            )
                        }
                        return@launch
                    }
                    updateUiState { it.copy(pendingDraftSelection = null) }
                    val restored =
                        try {
                            draftRepository.loadDraftState(pending)
                        } catch (_: DraftRepository.MissingDraftMediaException) {
                            updateUiState { it.copy(activePanel = ComposerPanel.NONE, incompleteDraft = pending) }
                            return@launch
                        }
                    replaceDraft(restored)
                }
        }

        fun discardAndSwitchDraft() {
            val current = _uiState.value
            val pending = current.pendingDraftSelection ?: return
            if (current.isSavingDraft) return
            autosaveJob?.cancel()
            videoUploadJobs.values.forEach { it.cancel() }
            videoUploadJobs.clear()
            updateUiState { it.copy(pendingDraftSelection = null) }
            loadAndReplaceDraft(pending)
        }

        fun cancelPendingDraftSwitch() {
            if (_uiState.value.isSavingDraft) return
            updateUiState { it.copy(pendingDraftSelection = null) }
        }

        private fun loadAndReplaceDraft(summary: DraftSummary) {
            draftLoadJob?.cancel()
            draftLoadJob =
                viewModelScope.launch {
                    val restored =
                        try {
                            draftRepository.loadDraftState(summary)
                        } catch (_: DraftRepository.MissingDraftMediaException) {
                            updateUiState { it.copy(activePanel = ComposerPanel.NONE, incompleteDraft = summary) }
                            return@launch
                        }
                    replaceDraft(restored)
                }
        }

        fun dismissIncompleteDraft() {
            updateUiState { it.copy(incompleteDraft = null) }
        }

        fun copyIncompleteDraftText() {
            val summary = _uiState.value.incompleteDraft ?: return
            val copy = DraftRecovery.textCopy(summary.draft) ?: return
            dismissIncompleteDraft()
            draftLoadJob = viewModelScope.launch { replaceDraft(copy, preserveDirty = true) }
        }

        private suspend fun replaceDraft(
            restored: ComposerThreadState,
            preserveDirty: Boolean = false,
        ) {
            // Let a save of the previous composer finish before it can assign its id to a copy.
            activeSaveJob?.join()
            if (_uiState.value.threadState.hasUnresolvedPhotos) return
            autosaveJob?.cancel()
            // A different draft replaces every post: drop jobs that belong to the old ones.
            videoUploadJobs.values.forEach { it.cancel() }
            videoUploadJobs.clear()
            videoMetadataBackfillJobs.values.forEach { it.cancel() }
            videoMetadataBackfillJobs.clear()
            selections.clear()
            activeMentionToken = null
            languageSuggestionJob?.cancel()
            languageSuggestionJob = null
            val nextThread =
                if (preserveDirty) {
                    restored
                } else {
                    composerReduce(_uiState.value.threadState, ComposerAction.RestoreFromDraft(restored))
                }
            updateUiState {
                it.copy(
                    threadState = nextThread,
                    pendingCursorSelection = null,
                    suggestedLanguage = null,
                )
            }
            persistState(nextThread)
            // Restored videos come back Idle with no job; without this Post waits forever.
            reconcileVideoUploads()
            updateUiState {
                it.copy(
                    activePanel = ComposerPanel.NONE,
                    pendingDraftSelection = null,
                    draftSaveStatus = if (nextThread.isDirty) DraftSaveStatus.Idle else DraftSaveStatus.Saved,
                    mentionSuggestions = emptyList(),
                    mentionQueryActive = false,
                )
            }
            if (nextThread.isDirty) scheduleAutosave()
            nextThread.posts.forEach { post ->
                val uri = post.quoteUri
                if (uri != null && post.quotePreview?.authorHandle.isNullOrBlank()) {
                    resolveQuoteMetadata(post.id, uri)
                }
                val link = post.linkUrl
                if (link != null) {
                    resolveLinkPreview(link)
                }
            }
        }

        fun deleteDraft(summary: DraftSummary) {
            viewModelScope.launch {
                if (_uiState.value.draftsPanelState.deletingDraftId != null) return@launch
                updateUiState {
                    it.copy(draftsPanelState = it.draftsPanelState.copy(deletingDraftId = summary.id))
                }
                try {
                    // Finish an update already on the wire before removing its server draft.
                    if (_uiState.value.threadState.draftId == summary.id) activeSaveJob?.join()
                    val ui = _uiState.value
                    val shared =
                        ui.draftsPanelState.drafts
                            .filterNot { it.id == summary.id }
                            .flatMapTo(mutableSetOf()) { it.localRefs }
                    val unused = summary.localRefs - DraftMapper.localRefs(ui.threadState) - shared
                    draftRepository
                        .delete(summary.id, unused)
                        .onSuccess { detachDeletedDraft(summary.id) }
                        .onFailure { err ->
                            Timber.e(err, "Failed to delete draft ${summary.id}")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = err,
                                    fallbackTitle = "Couldn't delete draft",
                                    fallbackMessage = "We couldn't delete that draft right now. Please try again.",
                                )
                            _events.emit(ComposerEvent.ShowToast(mapped.message))
                        }
                } finally {
                    updateUiState { it.copy(draftsPanelState = it.draftsPanelState.copy(deletingDraftId = null)) }
                }
            }
        }

        private fun detachDeletedDraft(id: String) {
            val active = _uiState.value.threadState.draftId == id
            if (active) autosaveJob?.cancel()
            updateUiState { ui ->
                ui.copy(
                    threadState = if (active) ui.threadState.copy(draftId = null, isDirty = true) else ui.threadState,
                    draftSaveStatus = if (active) DraftSaveStatus.Idle else ui.draftSaveStatus,
                    autosaveDisabledForLimit = false,
                    draftsPanelState = ui.draftsPanelState.copy(drafts = ui.draftsPanelState.drafts.filterNot { it.id == id }),
                )
            }
            if (active) persistState(_uiState.value.threadState)
        }

        fun openGifPicker() {
            updateUiState { it.copy(activePanel = ComposerPanel.GIF) }
            val gifState = _uiState.value.gifPanelState
            if (gifState.gifs.isEmpty() && !gifState.isLoading) {
                loadGifs(query = gifState.query, isNewSearch = true)
            }
        }

        fun closeGifPicker() {
            updateUiState {
                if (it.activePanel == ComposerPanel.GIF) it.copy(activePanel = ComposerPanel.NONE) else it
            }
        }

        fun onGifQueryChanged(query: String) {
            updateUiState { it.copy(gifPanelState = it.gifPanelState.copy(query = query)) }
            gifSearchJob?.cancel()
            gifSearchJob =
                viewModelScope.launch {
                    delay(GIF_SEARCH_DEBOUNCE_MS)
                    loadGifs(query = query, isNewSearch = true)
                }
        }

        fun loadMoreGifs() {
            val state = _uiState.value.gifPanelState
            if (state.isLoading || state.isPaging || state.nextCursor == null) return
            loadGifs(query = state.query, isNewSearch = false)
        }

        fun retryGifs() {
            loadGifs(query = _uiState.value.gifPanelState.query, isNewSearch = true)
        }

        fun selectGif(gif: ComposerGif) {
            if (_uiState.value.activePost.cardOnlyLink) return
            val activeId = _uiState.value.activePost.id
            dispatch(ComposerAction.SetGif(activeId, gif))
            updateUiState { it.copy(activePanel = ComposerPanel.NONE) }
        }

        private fun loadGifs(
            query: String,
            isNewSearch: Boolean,
        ) {
            viewModelScope.launch {
                val cursor = if (isNewSearch) null else _uiState.value.gifPanelState.nextCursor
                updateUiState { ui ->
                    ui.copy(
                        gifPanelState =
                            if (isNewSearch) {
                                ui.gifPanelState.copy(isLoading = true, errorMessage = null, nextCursor = null)
                            } else {
                                ui.gifPanelState.copy(isPaging = true)
                            },
                    )
                }
                val result =
                    if (query.isBlank()) {
                        gifRepository.featured(cursor)
                    } else {
                        gifRepository.search(query, cursor)
                    }
                result
                    .onSuccess { page ->
                        updateUiState { ui ->
                            ui.copy(
                                gifPanelState =
                                    ui.gifPanelState.copy(
                                        gifs = if (isNewSearch) page.gifs else ui.gifPanelState.gifs + page.gifs,
                                        nextCursor = page.next,
                                        isLoading = false,
                                        isPaging = false,
                                        errorMessage = null,
                                    ),
                            )
                        }
                    }.onFailure { err ->
                        Timber.e(err, "Failed to load GIFs")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't load GIFs",
                                fallbackMessage = "We couldn't load GIFs right now. Please try again.",
                            )
                        updateUiState { ui ->
                            ui.copy(
                                gifPanelState =
                                    ui.gifPanelState.copy(
                                        isLoading = false,
                                        isPaging = false,
                                        errorMessage = mapped.message,
                                    ),
                            )
                        }
                    }
            }
        }

        @Suppress("UNCHECKED_CAST")
        private suspend fun safeResolveLink(url: String): Result<ResolvedLink> {
            return try {
                val raw = linkResolver.resolve(url)
                if (raw.isSuccess) {
                    val value: Any? = (raw as Result<Any?>).getOrNull()
                    val link = value as? ResolvedLink
                    if (link != null) {
                        Result.success(link)
                    } else {
                        Result.failure(IllegalStateException("Unresolved link"))
                    }
                } else {
                    Result.failure(raw.exceptionOrNull() ?: Exception("Link resolution failed"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

        private fun resolveLinkPreview(url: String) {
            val currentUi = _uiState.value
            if (url in currentUi.resolvedLinks || url in currentUi.loadingPreviewUrls) return
            viewModelScope.launch {
                updateUiState { it.copy(loadingPreviewUrls = it.loadingPreviewUrls + url) }
                try {
                    val resolved = safeResolveLink(url).getOrNull()
                    if (resolved is ResolvedLink.External) {
                        updateUiState { ui ->
                            ui.copy(resolvedLinks = ui.resolvedLinks + (url to resolved))
                        }
                    }
                } finally {
                    updateUiState { it.copy(loadingPreviewUrls = it.loadingPreviewUrls - url) }
                }
            }
        }

        private fun resolveQuoteMetadata(
            postId: String,
            quoteUrlOrUri: String,
        ) {
            if (quoteUrlOrUri in _uiState.value.loadingPreviewUrls) return
            viewModelScope.launch {
                updateUiState { it.copy(loadingPreviewUrls = it.loadingPreviewUrls + quoteUrlOrUri) }
                try {
                    val resolvedResult = safeResolveLink(quoteUrlOrUri)
                    if (resolvedResult.isFailure) {
                        if (resolvedResult.exceptionOrNull() is LinkResolver.EmbeddingDisabledException) {
                            dispatch(ComposerAction.RemoveQuote(postId))
                            _events.emit(ComposerEvent.ShowToast("Embedding is disabled for this post"))
                            return@launch
                        }
                    }

                    val record = resolvedResult.getOrNull() as? ResolvedLink.Record
                    if (record != null && !record.authorHandle.isNullOrBlank()) {
                        val preview =
                            ComposerQuotePreview(
                                uri = record.uri,
                                cid = record.cid,
                                authorHandle = record.authorHandle,
                                authorDisplayName = record.authorDisplayName,
                                authorAvatarUrl = record.authorAvatarUrl,
                                text = record.text.orEmpty(),
                            )
                        updateUiState { ui ->
                            ui.copy(
                                resolvedQuotes =
                                    ui.resolvedQuotes +
                                        (quoteUrlOrUri to preview) +
                                        (record.uri to preview),
                            )
                        }
                        dispatch(ComposerAction.UpdateQuotePreview(postId, preview))
                        return@launch
                    }

                    val atUri =
                        record?.uri
                            ?: quoteUrlOrUri.takeIf { it.startsWith("at://", ignoreCase = true) }
                            ?: return@launch

                    val resp =
                        atProtoClient.app.bsky.feed.getPosts(
                            AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(atUri))),
                        )
                    val postView = resp.data?.posts?.firstOrNull() ?: return@launch
                    if (postView.viewer?.embeddingDisabled == true) {
                        dispatch(ComposerAction.RemoveQuote(postId))
                        _events.emit(ComposerEvent.ShowToast("Embedding is disabled for this post"))
                        return@launch
                    }

                    val text =
                        (postView.record as? kotlinx.serialization.json.JsonObject)
                            ?.get("text")
                            ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: ""
                    val preview =
                        ComposerQuotePreview(
                            uri = postView.uri.toString(),
                            cid = postView.cid.toString(),
                            authorHandle = postView.author.handle.toString(),
                            authorDisplayName = postView.author.displayName,
                            authorAvatarUrl = postView.author.avatar?.toString(),
                            text = text,
                        )
                    updateUiState { ui ->
                        ui.copy(
                            resolvedQuotes =
                                ui.resolvedQuotes +
                                    (quoteUrlOrUri to preview) +
                                    (preview.uri to preview),
                        )
                    }
                    dispatch(ComposerAction.UpdateQuotePreview(postId, preview))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Failed to resolve quote metadata for $quoteUrlOrUri")
                } finally {
                    updateUiState { it.copy(loadingPreviewUrls = it.loadingPreviewUrls - quoteUrlOrUri) }
                }
            }
        }

        private fun fetchTargetPost(uri: String) {
            updateUiState {
                it.copy(
                    isLoadingTarget = true,
                    targetFetchFailed = false,
                    targetFetchError = null,
                )
            }
            targetFetchJob?.cancel()
            targetFetchJob =
                viewModelScope.launch {
                    try {
                        val resp =
                            atProtoClient.app.bsky.feed.getPosts(
                                AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(uri))),
                            )
                        val targetPost =
                            resp.data?.posts?.firstOrNull()
                                ?: throw Exception("Target post not found")

                        // Check blocked author guard
                        val viewer = targetPost.author.viewer
                        if (viewer?.blocking != null || viewer?.blockedBy == true) {
                            _events.emit(ComposerEvent.ShowToast("Cannot interact with a blocked user"))
                            _events.emit(ComposerEvent.CloseComposer)
                            return@launch
                        }

                        val authorHandle = targetPost.author.handle.toString()
                        val text =
                            (targetPost.record as? kotlinx.serialization.json.JsonObject)
                                ?.get("text")
                                ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: ""

                        if (replyToUri != null) {
                            // root = target's own reply.root when the target is a reply, else the target.
                            replyRef =
                                blue.catbird.services.posting.ReplyRootResolver.replyRefFor(
                                    parentUri = targetPost.uri.toString(),
                                    parentCid = targetPost.cid.toString(),
                                    parentRecord = targetPost.record,
                                    parentAuthorHandle = authorHandle,
                                    parentAuthorDisplayName = targetPost.author.displayName,
                                    parentText = text,
                                )
                        } else if (quoteUri != null) {
                            val resolvedQuoteUri = targetPost.uri.toString()
                            val resolvedQuoteCid = targetPost.cid.toString()
                            quoteRef =
                                QuoteRef(
                                    uri = resolvedQuoteUri,
                                    cid = resolvedQuoteCid,
                                    authorHandle = authorHandle,
                                    authorDisplayName = targetPost.author.displayName,
                                    text = text,
                                )
                            val preview =
                                ComposerQuotePreview(
                                    uri = resolvedQuoteUri,
                                    cid = resolvedQuoteCid,
                                    authorHandle = authorHandle,
                                    authorDisplayName = targetPost.author.displayName,
                                    authorAvatarUrl = targetPost.author.avatar?.toString(),
                                    text = text,
                                )
                            dispatch(ComposerAction.SetQuote(_uiState.value.activePost.id, resolvedQuoteUri, preview))
                        }

                        updateUiState {
                            it.copy(
                                isLoadingTarget = false,
                                targetFetchFailed = false,
                                targetFetchError = null,
                                hasResolvedReplyTarget = if (it.isReplying) replyRef != null else it.hasResolvedReplyTarget,
                                hasResolvedQuoteTarget = if (it.isQuoting) quoteRef != null else it.hasResolvedQuoteTarget,
                                targetAuthorHandle = authorHandle,
                                targetText = text,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to fetch target post")
                        val ui = _uiState.value
                        updateUiState {
                            it.copy(
                                isLoadingTarget = false,
                                targetFetchFailed = true,
                                targetFetchError =
                                    ComposerErrorCopy.targetLoadMessage(
                                        error = e,
                                        isReplying = ui.isReplying,
                                        isOnline = networkMonitor.isCurrentlyOnline(),
                                    ),
                            )
                        }
                    }
                }
        }

        fun retryTargetFetch() {
            val targetUri =
                when {
                    _uiState.value.isReplying -> replyToUri
                    _uiState.value.isQuoting -> quoteUri
                    else -> null
                } ?: return
            fetchTargetPost(targetUri)
        }

        fun detachUnavailableTarget() {
            targetFetchJob?.cancel()
            targetFetchJob = null
            val previousQuoteUri = quoteUri
            replyRef = null
            quoteRef = null
            if (previousQuoteUri != null) {
                val firstPost =
                    _uiState.value.threadState.posts
                        .firstOrNull()
                if (firstPost != null && firstPost.quoteUri == previousQuoteUri) {
                    dispatch(ComposerAction.RemoveQuote(firstPost.id))
                }
            }
            updateUiState {
                it.copy(
                    isReplying = false,
                    isQuoting = false,
                    isLoadingTarget = false,
                    targetFetchFailed = false,
                    targetFetchError = null,
                    hasResolvedReplyTarget = false,
                    hasResolvedQuoteTarget = false,
                    targetAuthorHandle = null,
                    targetText = null,
                )
            }
        }

        fun dismissError() {
            updateUiState {
                it.copy(
                    error = null,
                    canQueueOffline = false,
                    errorIsTransient = false,
                )
            }
        }

        fun saveDraftFromError() {
            dismissError()
            saveDraft(closeOnSuccess = false)
        }

        fun selectBluemoji(
            item: BluemojiItem,
            sticker: Boolean,
        ) {
            if (_uiState.value.isPosting) return
            val post = _uiState.value.activePost
            if (sticker) {
                dispatch(ComposerAction.SetSticker(post.id, item))
                return
            }
            val selection = selections[post.id] ?: (post.text.length..post.text.length)
            val (updated, cursor) = post.insertBluemoji(item, selection.first, selection.last)
            dispatch(ComposerAction.InsertBluemoji(updated))
            selections[post.id] = cursor..cursor
            activeMentionToken = null
            searchJob?.cancel()
            updateUiState {
                it.copy(
                    mentionSuggestions = emptyList(),
                    mentionQueryActive = false,
                    pendingCursorSelection = CursorSelectionRequest(post.id, cursor, nextCursorNonce++),
                )
            }
        }

        fun removeBluemoji(
            postId: String,
            placement: BluemojiPlacement,
        ) {
            if (_uiState.value.isPosting) return
            val post =
                _uiState.value.threadState.posts
                    .firstOrNull { it.id == postId } ?: return
            val (_, cursor) = post.removeBluemojiPlacement(placement)
            dispatch(ComposerAction.RemoveBluemoji(postId, placement))
            selections[postId] = cursor..cursor
            if (_uiState.value.activePost.id == postId) {
                activeMentionToken = null
                searchJob?.cancel()
                updateUiState {
                    it.copy(
                        mentionSuggestions = emptyList(),
                        mentionQueryActive = false,
                        pendingCursorSelection = CursorSelectionRequest(postId, cursor, nextCursorNonce++),
                    )
                }
            }
        }

        internal fun changeLinkText(original: ComposerPostDraft) {
            val ui = _uiState.value
            if (ui.isPosting || ui.publishQueued || original !in ui.threadState.posts) return
            val edit = original.linkTextEdit(ui.resolvedLinks[original.linkUrl]) ?: return
            // Do not run link suggestion or focus another thread entry during a programmatic edit.
            dispatch(ComposerAction.UpdateText(original.id, edit.text, edit.cursor))
            selections[original.id] = edit.cursor..edit.cursor
            if (ui.activePost.id == original.id) {
                activeMentionToken = null
                searchJob?.cancel()
                prevLinks = detectLinksInText(_uiState.value.activePost.linkDetectionText())
                updateUiState {
                    it.copy(
                        mentionSuggestions = emptyList(),
                        mentionQueryActive = false,
                        pendingCursorSelection = CursorSelectionRequest(original.id, edit.cursor, nextCursorNonce++),
                    )
                }
            }
        }

        fun onTextChanged(
            postId: String,
            text: String,
            cursorPos: Int,
            selectionStart: Int = cursorPos,
        ) {
            selections[postId] = minOf(selectionStart, cursorPos)..maxOf(selectionStart, cursorPos)
            dispatch(ComposerAction.UpdateText(postId, text, cursorPos))

            // Check mention token
            val token = detectMentionToken(text, cursorPos)
            activeMentionToken = token
            searchJob?.cancel()

            if (token != null && token.query.isNotEmpty()) {
                updateUiState { it.copy(mentionQueryActive = true) }
                searchJob =
                    viewModelScope.launch {
                        delay(250)
                        searchRepository
                            .searchActorsTypeahead(token.query, limit = 6)
                            .onSuccess { list ->
                                updateUiState {
                                    it.copy(
                                        mentionSuggestions = list,
                                        mentionQueryActive = false,
                                    )
                                }
                            }.onFailure {
                                updateUiState {
                                    it.copy(mentionSuggestions = emptyList(), mentionQueryActive = false)
                                }
                            }
                    }
            } else {
                updateUiState { it.copy(mentionSuggestions = emptyList(), mentionQueryActive = false) }
            }

            // Link suggestions
            val editedPost =
                _uiState.value.threadState.posts
                    .firstOrNull { it.id == postId }
            val nextLinks = detectLinksInText(editedPost?.linkDetectionText() ?: text)
            val suggestedUrl =
                linkSuggester.suggest(
                    immediate = false,
                    next = nextLinks,
                    prev = prevLinks,
                    pastSuggested = pastSuggested,
                )
            prevLinks = nextLinks
            if (suggestedUrl != null) {
                dispatch(ComposerAction.AttachLink(postId, suggestedUrl))
            }

            // Language suggestion (debounced and cancellable)
            scheduleLanguageSuggestion(postId = postId, text = text)
        }

        private fun scheduleLanguageSuggestion(
            postId: String,
            text: String,
        ) {
            languageSuggestionJob?.cancel()
            languageSuggestionJob =
                viewModelScope.launch {
                    val currentJob = coroutineContext[Job]
                    delay(LANGUAGE_SUGGESTION_DEBOUNCE_MS)
                    ensureActive()
                    if (languageSuggestionJob !== currentJob) return@launch
                    val activeBeforeInference = _uiState.value.activePost
                    if (activeBeforeInference.id != postId || activeBeforeInference.text != text) {
                        return@launch
                    }
                    val deviceLocales =
                        listOf(
                            java.util.Locale
                                .getDefault()
                                .language,
                        )
                    val suggestion =
                        languageSuggester.suggest(
                            text = text,
                            currentLanguages = _uiState.value.threadState.languages,
                            deviceLocales = deviceLocales,
                        )
                    ensureActive()
                    if (!isActive || languageSuggestionJob !== currentJob) return@launch
                    val activeAfterInference = _uiState.value.activePost
                    if (activeAfterInference.id != postId || activeAfterInference.text != text) {
                        return@launch
                    }
                    updateUiState { it.copy(suggestedLanguage = suggestion) }
                }
        }

        fun acceptMention(handle: String) {
            val token = activeMentionToken ?: return
            val active = _uiState.value.activePost
            val originalText = active.text

            if (token.startIndex >= 0 && token.endIndex <= originalText.length && token.startIndex <= token.endIndex) {
                val replacement = "@$handle "
                val newCursor = token.startIndex + replacement.length
                val newText = originalText.substring(0, token.startIndex) + replacement + originalText.substring(token.endIndex)
                selections[active.id] = newCursor..newCursor
                dispatch(ComposerAction.UpdateText(active.id, newText, newCursor))
                updateUiState {
                    it.copy(
                        mentionSuggestions = emptyList(),
                        mentionQueryActive = false,
                        pendingCursorSelection =
                            CursorSelectionRequest(
                                postId = active.id,
                                cursorPosition = newCursor,
                                nonce = nextCursorNonce++,
                            ),
                    )
                }
            }
            activeMentionToken = null
        }

        fun consumeCursorSelection(nonce: Long) {
            updateUiState { ui ->
                if (ui.pendingCursorSelection?.nonce == nonce) {
                    ui.copy(pendingCursorSelection = null)
                } else {
                    ui
                }
            }
        }

        fun saveInteractionSettings(persistAsDefault: Boolean) {
            if (!persistAsDefault) return
            val state = _uiState.value.threadState
            val threadgate = state.threadgate
            val quotesDisabled = state.quotesDisabled
            viewModelScope.launch {
                try {
                    val threadgateAllow = threadgate.toActorDefsAllowUnion()
                    val postgateRules =
                        if (quotesDisabled) {
                            listOf(
                                AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion.DisableRule(
                                    AppBskyFeedPostgateDisableRule(),
                                ),
                            )
                        } else {
                            emptyList()
                        }
                    val result = preferencesRepository.setPostInteractionSettings(threadgateAllow, postgateRules)
                    if (result.isSuccess) {
                        updateUiState {
                            it.copy(
                                savedDefaultThreadgate = threadgate,
                                savedDefaultQuotesDisabled = quotesDisabled,
                            )
                        }
                    } else {
                        Timber.w(result.exceptionOrNull(), "Failed to persist post interaction defaults")
                        _events.emit(ComposerEvent.ShowToast("Failed to save interaction defaults"))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to persist post interaction defaults")
                    _events.emit(ComposerEvent.ShowToast("Failed to save interaction defaults"))
                }
            }
        }

        val postLanguageHistory: List<String>
            get() = _uiState.value.postLanguageHistory.ifEmpty { settingsRepository.postLanguageHistory }

        fun applyLanguages(
            languages: List<String>,
            useForNewPosts: Boolean,
        ) {
            val codes = postLanguageTags(languages)
            val thread = _uiState.value.threadState
            if (codes != thread.languages || !thread.hasExplicitLanguages) dispatch(ComposerAction.SetLanguages(codes))
            if (useForNewPosts && codes.isNotEmpty()) {
                settingsRepository.postLanguage = codes.joinToString(",")
                settingsRepository.savePostLanguageToHistory(codes)
            }
            dismissSuggestedLanguage()
        }

        fun acceptSuggestedLanguage(langCode: String) {
            languageSuggestionJob?.cancel()
            languageSuggestionJob = null
            dispatch(ComposerAction.SetLanguages(listOf(langCode)))
            updateUiState { it.copy(suggestedLanguage = null) }
        }

        fun dismissSuggestedLanguage() {
            languageSuggestionJob?.cancel()
            languageSuggestionJob = null
            updateUiState { it.copy(suggestedLanguage = null) }
        }

        internal fun beginPhotoPicker() {
            // Pin the owner before leaving the activity. A video in another post may finish while away.
            flushPendingStatePersistence()
            val thread = _uiState.value.threadState
            persistState(thread)
            savedStateHandle["photoPickerOwner"] = thread.activePost.id
            updateUiState { it.copy(openGalleryOnStart = false, publishQueued = false) }
        }

        internal fun finishPhotoPicker(uris: List<Uri>) {
            val owner = savedStateHandle.remove<String>("photoPickerOwner") ?: return
            if (uris.isNotEmpty()) addImages(uris, context.contentResolver, owner)
        }

        internal fun beginCameraCapture(
            uri: Uri,
            filePath: String,
        ) {
            flushPendingStatePersistence()
            val thread = _uiState.value.threadState
            persistState(thread)
            savedStateHandle[KEY_CAMERA_CAPTURE_OWNER] = thread.activePost.id
            savedStateHandle[KEY_CAMERA_CAPTURE_URI] = uri.toString()
            savedStateHandle[KEY_CAMERA_CAPTURE_PATH] = filePath
            updateUiState { it.copy(openGalleryOnStart = false, publishQueued = false) }
        }

        internal fun cancelCameraCapture() {
            savedStateHandle.remove<String>(KEY_CAMERA_CAPTURE_OWNER)
            savedStateHandle.remove<String>(KEY_CAMERA_CAPTURE_URI)
            val path = savedStateHandle.remove<String>(KEY_CAMERA_CAPTURE_PATH)
            deleteCameraCaptureFile(path)
        }

        internal fun finishCameraCapture(success: Boolean) {
            val owner = savedStateHandle.remove<String>(KEY_CAMERA_CAPTURE_OWNER)
            val uriString = savedStateHandle.remove<String>(KEY_CAMERA_CAPTURE_URI)
            val path = savedStateHandle.remove<String>(KEY_CAMERA_CAPTURE_PATH)
            if (!success) {
                deleteCameraCaptureFile(path)
                return
            }
            val file = path?.let(::File)
            val hasCapturedFile = file != null && file.exists() && file.length() > 0L
            if (owner == null || uriString.isNullOrBlank() || !hasCapturedFile) {
                deleteCameraCaptureFile(path)
                emitCameraToast(R.string.composer_camera_capture_failed)
                return
            }
            addImages(
                uris = listOf(uriString.toUri()),
                contentResolver = context.contentResolver,
                activeId = owner,
                cleanupStagingPath = path,
            )
        }

        internal fun onCameraPermissionDenied() {
            emitCameraToast(R.string.composer_camera_permission_denied)
        }

        internal fun onCameraUnavailable() {
            emitCameraToast(R.string.composer_camera_unavailable)
        }

        private fun emitCameraToast(messageResId: Int) {
            viewModelScope.launch {
                _events.emit(ComposerEvent.ShowToast(context.getString(messageResId)))
            }
        }

        private fun photoSelectionTarget(
            postId: String,
            uris: List<Uri>,
        ): ComposerPostDraft? {
            val ui = _uiState.value
            if (uris.isEmpty() || ui.isPosting) return null
            return ui.threadState.posts
                .firstOrNull { it.id == postId }
                ?.takeIf { it.video == null && it.gif == null && it.bluemojiSticker == null }
        }

        fun pasteImages(
            uris: List<Uri>,
            contentResolver: ContentResolver,
            postId: String = _uiState.value.activePost.id,
        ) {
            val contentUris = uris.filter { it.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) }
            val ui = _uiState.value
            val post =
                if (contentUris.isEmpty() || ui.isPosting) {
                    null
                } else {
                    ui.threadState.posts.firstOrNull { it.id == postId }
                } ?: return
            val blockedMessageRes =
                when {
                    post.video != null -> R.string.composer_paste_images_blocked_video
                    post.gif != null -> R.string.composer_paste_images_blocked_gif
                    post.bluemojiSticker != null -> R.string.composer_paste_images_blocked_sticker
                    else -> null
                }
            if (blockedMessageRes != null) {
                viewModelScope.launch {
                    _events.emit(ComposerEvent.ShowToastRes(blockedMessageRes))
                }
            } else {
                addImages(contentUris, contentResolver, postId)
            }
        }

        fun addImages(
            uris: List<Uri>,
            contentResolver: ContentResolver,
            activeId: String = _uiState.value.activePost.id,
            cleanupStagingPath: String? = null,
        ) {
            val currentImages = photoSelectionTarget(activeId, uris)?.images
            if (currentImages == null) {
                deleteCameraCaptureFile(cleanupStagingPath)
                return
            }

            val capResult = applyGalleryCap(currentImages.size, uris.size)
            when (capResult) {
                is AddImagesResult.Full -> {
                    deleteCameraCaptureFile(cleanupStagingPath)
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

            // Reserve the complete selection synchronously, before dispatching any decoding work.
            val slots =
                uris.take(MAX_GALLERY_IMAGES - currentImages.size).map { uri ->
                    ComposerImageRef(id = UUID.randomUUID().toString(), uri = "", importSource = uri.toString(), importing = true)
                }
            updateUiState { it.copy(publishQueued = false) }
            dispatch(ComposerAction.AddImages(activeId, slots))
            viewModelScope.launch {
                for (slot in slots) importPhoto(activeId, slot, contentResolver, cleanupStagingPath)
            }
        }

        internal fun retryPhoto(
            postId: String,
            imageId: String,
        ) {
            val post =
                _uiState.value.threadState.posts
                    .firstOrNull { it.id == postId } ?: return
            val slot = post.images.firstOrNull { it.id == imageId && it.importSource != null && !it.importing } ?: return
            val retry = slot.copy(importing = true)
            dispatch(ComposerAction.UpdateImport(postId, slot, retry))
            viewModelScope.launch { importPhoto(postId, retry, context.contentResolver) }
        }

        private suspend fun importPhoto(
            postId: String,
            slot: ComposerImageRef,
            resolver: ContentResolver,
            cleanupStagingPath: String? = null,
        ) {
            fun ownsSlot() =
                _uiState.value.threadState.posts
                    .any { post -> post.id == postId && post.images.any { it === slot } }
            if (!ownsSlot()) {
                deleteCameraCaptureFile(cleanupStagingPath)
                return
            }
            var staged: File? = null
            try {
                val (file, width, height) =
                    withContext(ioDispatcher) {
                        context.processAndSaveImage(requireNotNull(slot.importSource).toUri(), resolver).also { staged = it.first }
                    }
                if (!ownsSlot()) return
                val image = ComposerImageRef(slot.id, Uri.fromFile(file).toString(), width = width, height = height)
                dispatch(ComposerAction.UpdateImport(postId, slot, image))
                staged = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("Photo import failed: %s", e.javaClass.simpleName)
                if (ownsSlot()) dispatch(ComposerAction.UpdateImport(postId, slot, slot.copy(importing = false)))
            } finally {
                // A removed slot must never attach to the next editor or leak its unclaimed output.
                staged?.delete()
                deleteCameraCaptureFile(cleanupStagingPath)
            }
        }

        internal fun reportCropFailure() {
            viewModelScope.launch { _events.emit(ComposerEvent.ShowToast("Couldn’t apply the crop. Try cropping the photo again.")) }
        }

        internal fun onImageCropped(crop: PendingCrop) {
            // Enter the cleanup scope even if this ViewModel has just been cancelled.
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (!crop.applyTo(context, ioDispatcher, { _uiState.value.threadState }, ::dispatch)) {
                        reportCropFailure()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w("Failed to process cropped image: %s", e.javaClass.simpleName)
                    reportCropFailure()
                }
            }
        }

        fun addVideo(
            uri: Uri,
            contentResolver: ContentResolver,
        ) {
            val original = _uiState.value.activePost
            val activeId = original.id
            if (original.images.any { it.importSource != null }) return
            viewModelScope.launch {
                val metadata =
                    try {
                        videoMetadataExtractor.extract(uri, contentResolver)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SecurityException) {
                        Timber.w(e, "Permission denied reading video URI: $uri")
                        _events.emit(ComposerEvent.ShowToast("Couldn't read shared video"))
                        return@launch
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to extract video metadata for $uri")
                        null
                    }
                if (metadata == null) {
                    updateUiState { it.copy(error = "Failed to process video") }
                    return@launch
                }

                videoLimitError(metadata.durationMs, metadata.sizeBytes)?.let { message ->
                    updateUiState { it.copy(error = message) }
                    return@launch
                }

                // The picker can finish after the author has selected photos or switched drafts.
                val post =
                    _uiState.value.threadState.posts
                        .firstOrNull { it.id == activeId } ?: return@launch
                if (post.images != original.images || post.bluemojiSticker != null || _uiState.value.isPosting) return@launch
                val idleState =
                    ComposerVideoState.Idle(
                        uri = uri.toString(),
                        thumbnailUri = metadata.thumbnailUri?.toString(),
                        durationMs = metadata.durationMs,
                        width = metadata.width,
                        height = metadata.height,
                    )
                dispatch(ComposerAction.SetVideo(activeId, idleState))

                // Start transcoding and upload pipeline
                startVideoUpload(activeId, uri)
            }
        }

        /**
         * Starts the upload pipeline for every post whose video is not finished (Idle, Transcoding,
         * Uploading, Processing) and has no live job. Restored drafts and process-restored
         * composers otherwise leave such videos idle, and a queued publish never fires.
         */
        private fun reconcileVideoUploads() {
            _uiState.value.threadState.posts.forEach { post ->
                val video = post.video ?: return@forEach
                val unfinished =
                    video is ComposerVideoState.Idle ||
                        video is ComposerVideoState.Transcoding ||
                        video is ComposerVideoState.Uploading ||
                        video is ComposerVideoState.Processing
                if (unfinished && videoUploadJobs[post.id]?.isActive != true) {
                    startVideoUpload(post.id, video.uri.toUri())
                }
                if (needsVideoMetadataBackfill(video) && videoMetadataBackfillJobs[post.id]?.isActive != true) {
                    backfillVideoMetadata(post.id, video.uri)
                }
            }
        }

        private fun needsVideoMetadataBackfill(video: ComposerVideoState): Boolean {
            val thumb = video.thumbnailUri
            val thumbMissing =
                thumb.isNullOrBlank() ||
                    (
                        thumb.startsWith("file:") &&
                            runCatching { thumb.toUri().path?.let { !File(it).exists() } ?: true }.getOrDefault(true)
                    )
            return thumbMissing || video.durationMs <= 0L
        }

        private fun backfillVideoMetadata(
            postId: String,
            videoUri: String,
        ) {
            videoMetadataBackfillJobs[postId]?.cancel()
            val job =
                viewModelScope.launch {
                    try {
                        val metadata = videoMetadataExtractor.extract(videoUri.toUri(), context.contentResolver) ?: return@launch
                        dispatch(
                            ComposerAction.UpdateVideoMetadata(
                                postId = postId,
                                uri = videoUri,
                                thumbnailUri = metadata.thumbnailUri?.toString(),
                                durationMs = metadata.durationMs,
                                width = metadata.width,
                                height = metadata.height,
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to backfill video metadata for post %s", postId)
                    } finally {
                        videoMetadataBackfillJobs.remove(postId)
                    }
                }
            videoMetadataBackfillJobs[postId] = job
        }

        private fun startVideoUpload(
            postId: String,
            uri: Uri,
        ) {
            videoUploadJobs[postId]?.cancel()
            val job =
                viewModelScope.launch {
                    try {
                        // Keep video decoding on IO, but serialize state and queued sends with photo imports.
                        videoUploadManager.processAndUploadVideo(uri, postId).flowOn(ioDispatcher).collect { state ->
                            dispatch(ComposerAction.SetVideoState(postId, state))

                            if (state is ComposerVideoState.Done) {
                                if (_uiState.value.publishQueued) {
                                    checkAndPublishQueued()
                                }
                            } else if (state is ComposerVideoState.Error) {
                                updateUiState { it.copy(publishQueued = false) }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "Video upload pipeline failed for $postId")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Video processing failed",
                                fallbackMessage = "We couldn't process your video right now. Please try again.",
                            )
                        val errorState =
                            ComposerVideoState.Error(
                                uri = uri.toString(),
                                message = mapped.message,
                            )
                        dispatch(ComposerAction.SetVideoState(postId, errorState))
                        updateUiState { it.copy(publishQueued = false) }
                    }
                }
            videoUploadJobs[postId] = job
        }

        /**
         * Validates a picked WebVTT file, copies it into app storage (SAF grants do not outlive the
         * picker, and drafts need a stable file) and adds it to the post's video as [lang] captions.
         */
        fun addVideoCaption(
            postId: String,
            uri: Uri,
            lang: String,
            contentResolver: ContentResolver,
        ) {
            viewModelScope.launch {
                val video =
                    _uiState.value.threadState.posts
                        .firstOrNull { it.id == postId }
                        ?.video ?: return@launch
                val (caption, validationError) =
                    withContext(ioDispatcher) {
                        runCatching {
                            val displayName = queryDisplayName(contentResolver, uri)
                            val mimeType = runCatching { contentResolver.getType(uri) }.getOrNull()
                            val bytes =
                                contentResolver.openInputStream(uri)?.use(VideoCaptionRules::readCapped)
                                    ?: return@runCatching null to "Couldn't read the caption file"
                            when (val result = VideoCaptionRules.validate(video.captions, lang, displayName, mimeType, bytes)) {
                                is VideoCaptionRules.Result.Invalid ->
                                    null to result.reason.message
                                is VideoCaptionRules.Result.Valid -> {
                                    val dir = File(context.filesDir, CAPTION_STAGING_DIR).apply { mkdirs() }
                                    val file = File(dir, "${UUID.randomUUID()}.vtt")
                                    file.writeBytes(bytes)
                                    VideoCaption(lang = result.lang, vttUri = Uri.fromFile(file).toString()) to null
                                }
                            }
                        }.getOrElse { e ->
                            if (e is CancellationException) throw e
                            Timber.w(e, "Failed to read caption file")
                            null to "Couldn't read the caption file"
                        }
                    }
                if (caption != null) {
                    val current =
                        _uiState.value.threadState.posts
                            .firstOrNull { it.id == postId }
                            ?.video
                            ?: return@launch
                    dispatch(ComposerAction.SetVideoCaptions(postId, current.captions + caption))
                    updateUiState { it.copy(captionError = null) }
                } else {
                    updateUiState { it.copy(captionError = validationError ?: "Couldn't read the caption file") }
                }
            }
        }

        fun removeVideoCaption(
            postId: String,
            lang: String,
        ) {
            val video =
                _uiState.value.threadState.posts
                    .firstOrNull { it.id == postId }
                    ?.video ?: return
            dispatch(ComposerAction.SetVideoCaptions(postId, video.captions.filterNot { it.lang == lang }))
            updateUiState { it.copy(captionError = null) }
        }

        fun clearCaptionError() {
            updateUiState { it.copy(captionError = null) }
        }

        private fun queryDisplayName(
            contentResolver: ContentResolver,
            uri: Uri,
        ): String? {
            val fromProvider =
                runCatching {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                }.getOrNull()
            return fromProvider ?: uri.lastPathSegment
        }

        fun removeVideo(postId: String) {
            videoUploadJobs[postId]?.cancel()
            videoUploadJobs.remove(postId)
            videoMetadataBackfillJobs[postId]?.cancel()
            videoMetadataBackfillJobs.remove(postId)
            dispatch(ComposerAction.RemoveVideo(postId))
        }

        fun publish() {
            flushPendingStatePersistence()
            if (!_uiState.value.canPost) return
            autosaveJob?.cancel()

            // If device is offline, immediately surface actionable recovery (Queue Offline or Save Draft)
            if (!networkMonitor.isCurrentlyOnline()) {
                val eligibleForOutbox = isEligibleForSinglePostOutbox()
                updateUiState {
                    it.copy(
                        isOnline = false,
                        error =
                            ComposerErrorCopy.publishErrorMessage(
                                error = null,
                                isOnline = false,
                                canQueueOffline = eligibleForOutbox,
                            ),
                        canQueueOffline = eligibleForOutbox,
                        errorIsTransient = true,
                    )
                }
                return
            }

            // Check in-flight video transcoding or uploads
            val hasInFlightVideo =
                _uiState.value.threadState.posts.any {
                    it.video is ComposerVideoState.Transcoding ||
                        it.video is ComposerVideoState.Uploading ||
                        it.video is ComposerVideoState.Processing ||
                        it.video is ComposerVideoState.Idle
                }
            if (hasInFlightVideo) {
                reconcileVideoUploads()
                updateUiState { it.copy(publishQueued = true) }
                return
            }

            executePublish()
        }

        private fun isEligibleForSinglePostOutbox(): Boolean {
            if (outboxManager === NoOpOutboxManager) return false
            val thread = _uiState.value.threadState
            val nonTrailing = thread.posts.filterNot { it.isEmpty }
            if (nonTrailing.size != 1) return false
            val post = nonTrailing.first()
            if (post.video != null || post.gif != null || post.linkUrl != null) return false
            val postQuoteUri = post.quoteUri
            if (postQuoteUri != null) {
                val hasResolvedQuoteCid =
                    (post.quotePreview?.let { it.uri.startsWith("at://") && it.cid.isNotBlank() } == true) ||
                        (_uiState.value.resolvedQuotes[postQuoteUri]?.let { it.uri.startsWith("at://") && it.cid.isNotBlank() } == true) ||
                        (
                            quoteRef?.let {
                                it.uri.startsWith(
                                    "at://",
                                ) &&
                                    it.cid.isNotBlank() &&
                                    (it.uri == postQuoteUri || postQuoteUri == quoteUri)
                            } ==
                                true
                        )
                if (!hasResolvedQuoteCid) return false
            }
            if (thread.quotesDisabled) return false
            if (thread.threadgate.any { it !is ThreadgateSetting.Everybody }) return false
            return true
        }

        fun queuePostOffline() {
            flushPendingStatePersistence()
            if (!_uiState.value.canPost || !isEligibleForSinglePostOutbox()) return
            autosaveJob?.cancel()
            updateUiState { it.copy(isPosting = true, error = null, canQueueOffline = false) }

            viewModelScope.launch {
                try {
                    val post =
                        _uiState.value.threadState.posts
                            .firstOrNull { !it.isEmpty } ?: run {
                            updateUiState { it.copy(isPosting = false) }
                            return@launch
                        }
                    val draftPost = buildDraftPost(post).copy(replyTo = replyRef)
                    outboxManager.enqueuePost(draftPost)
                    removeSupersededOutboxAction()

                    _uiState.value.threadState.draftId?.let { id ->
                        // Preserve local DraftMediaStore files when images are queued in OutboxManager;
                        // PostOutboxPayload stores their URIs for upload once back online.
                        val localRefs =
                            if (draftPost.images.isNotEmpty()) {
                                emptySet()
                            } else {
                                _uiState.value.threadState.posts
                                    .flatMap { it.images }
                                    .mapNotNull { it.localRefPath }
                                    .toSet()
                            }
                        runCatching { draftRepository.delete(id, localRefs) }
                    }
                    savedStateHandle.remove<String>("composerState")
                    updateUiState { it.copy(isPosting = false) }
                    _events.emit(ComposerEvent.ShowToast("Post queued — will send when back online"))
                    _events.emit(ComposerEvent.CloseComposer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to enqueue post in outbox")
                    updateUiState {
                        it.copy(
                            isPosting = false,
                            error = "Couldn't queue this post offline. Try saving a draft instead.",
                            canQueueOffline = false,
                        )
                    }
                }
            }
        }

        private suspend fun buildDraftPost(post: ComposerPostDraft): DraftPost {
            val resolvedExternal =
                post.linkUrl?.let { url ->
                    val preview =
                        _uiState.value.resolvedLinks[url]
                            ?: (safeResolveLink(url).getOrNull() as? ResolvedLink.External)
                    // A redirect from the metadata provider must not replace the author's only URL.
                    if (post.cardOnlyLink) checkNotNull(preview).copy(uri = url) else preview
                }
            val postImages =
                post.images.map { img ->
                    PostImage(
                        uri = img.uri.toUri(),
                        altText = img.altText,
                        aspectRatio =
                            if (img.width > 0 && img.height > 0) {
                                blue.catbird.domain.model
                                    .AspectRatio(img.width, img.height)
                            } else {
                                null
                            },
                    )
                }
            val postVideo =
                (post.video as? ComposerVideoState.Done)?.let { vid ->
                    PostVideo(
                        uri = vid.uri.toUri(),
                        durationMs = 0L,
                        width = vid.width,
                        height = vid.height,
                        altText = vid.altText,
                        captions = vid.captions,
                        preUploadedBlob = VideoBlobCodec.decode(vid.blobJson),
                    )
                }
            val leading = post.text.length - post.text.trimStart().length
            val postQuote = resolveQuoteRefForPublish(post)

            return DraftPost(
                text = post.text.trim().ifBlank { post.bluemojiSticker?.name.orEmpty() },
                bluemojiPlacements =
                    post.bluemojiPlacements.map {
                        it.copy(start = it.start - leading, end = it.end - leading)
                    },
                bluemojiSticker = post.bluemojiSticker,
                images = postImages,
                video = postVideo,
                gif = post.gif,
                externalLink = resolvedExternal,
                quoteTo = postQuote,
                labels = post.labels,
                languages = _uiState.value.threadState.languages,
            )
        }

        private fun checkAndPublishQueued() {
            val hasInFlight =
                _uiState.value.threadState.posts.any {
                    it.video is ComposerVideoState.Transcoding ||
                        it.video is ComposerVideoState.Uploading ||
                        it.video is ComposerVideoState.Processing ||
                        it.video is ComposerVideoState.Idle
                }
            if (!hasInFlight && _uiState.value.publishQueued) {
                updateUiState { it.copy(publishQueued = false) }
                executePublish()
            }
        }

        private fun executePublish() {
            if (!_uiState.value.canPost) return
            updateUiState {
                it.copy(
                    isPosting = true,
                    publishStage = null,
                    error = null,
                    canQueueOffline = false,
                    errorIsTransient = false,
                )
            }

            viewModelScope.launch {
                try {
                    val nonTrailingPosts =
                        _uiState.value.threadState.posts
                            .filterNot { it.isEmpty }
                    if (nonTrailingPosts.isEmpty()) {
                        updateUiState { it.copy(isPosting = false, publishStage = null) }
                        return@launch
                    }

                    val draftPosts = nonTrailingPosts.map { post -> buildDraftPost(post) }

                    val request =
                        ThreadPublishRequest(
                            posts = draftPosts,
                            replyTo = replyRef,
                            threadgate = _uiState.value.threadState.threadgate,
                            quotesDisabled = _uiState.value.threadState.quotesDisabled,
                            languages = _uiState.value.threadState.languages,
                            onStage = { stage ->
                                updateUiState { it.copy(publishStage = stage) }
                            },
                        )

                    val result = postingService.publishThread(request)
                    if (result.isSuccess) {
                        val rootUri = result.getOrThrow().first()
                        settingsRepository.savePostLanguageToHistory(request.languages)
                        removeSupersededOutboxAction()

                        // Cleanup draft and any local draft media refs if it was loaded/autosaved
                        _uiState.value.threadState.draftId?.let { id ->
                            draftRepository.delete(id, DraftMapper.localRefs(_uiState.value.threadState))
                        }

                        savedStateHandle.remove<String>("composerState")
                        updateUiState { it.copy(isPosting = false, publishStage = null, postedUri = rootUri) }
                        _events.emit(ComposerEvent.PostSuccess(rootUri))
                    } else {
                        val failure = result.exceptionOrNull()
                        val online = networkMonitor.isCurrentlyOnline()
                        val transient = !online || ComposerErrorCopy.isTransientNetworkError(failure)
                        val eligibleForOutbox = transient && isEligibleForSinglePostOutbox()
                        val err =
                            ComposerErrorCopy.publishErrorMessage(
                                error = failure,
                                isOnline = online,
                                canQueueOffline = eligibleForOutbox,
                            )
                        updateUiState {
                            it.copy(
                                isPosting = false,
                                publishStage = null,
                                isOnline = online,
                                error = err,
                                canQueueOffline = eligibleForOutbox,
                                errorIsTransient = transient,
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Publish thread failed")
                    val online = networkMonitor.isCurrentlyOnline()
                    val transient = !online || ComposerErrorCopy.isTransientNetworkError(e)
                    val eligibleForOutbox = transient && isEligibleForSinglePostOutbox()
                    updateUiState {
                        it.copy(
                            isPosting = false,
                            publishStage = null,
                            isOnline = online,
                            error =
                                ComposerErrorCopy.publishErrorMessage(
                                    error = e,
                                    isOnline = online,
                                    canQueueOffline = eligibleForOutbox,
                                ),
                            canQueueOffline = eligibleForOutbox,
                            errorIsTransient = transient,
                        )
                    }
                } finally {
                    updateUiState { it.copy(publishStage = null) }
                }
            }
        }

        private suspend fun resolveQuoteRefForPublish(post: ComposerPostDraft): QuoteRef? {
            val preview = post.quotePreview
            if (preview != null && preview.uri.startsWith("at://") && preview.cid.isNotBlank()) {
                return QuoteRef(
                    uri = preview.uri,
                    cid = preview.cid,
                    authorHandle = preview.authorHandle,
                    authorDisplayName = preview.authorDisplayName,
                    text = preview.text,
                )
            }

            val uri = post.quoteUri ?: return null
            val cachedResolved = _uiState.value.resolvedQuotes[uri]
            if (cachedResolved != null && cachedResolved.uri.startsWith("at://") && cachedResolved.cid.isNotBlank()) {
                return QuoteRef(
                    uri = cachedResolved.uri,
                    cid = cachedResolved.cid,
                    authorHandle = cachedResolved.authorHandle,
                    authorDisplayName = cachedResolved.authorDisplayName,
                    text = cachedResolved.text,
                )
            }
            val cachedQuote = quoteRef
            if (cachedQuote != null && (cachedQuote.uri == uri || uri == quoteUri)) {
                return cachedQuote
            }

            val resolved = safeResolveLink(uri).getOrNull() as? ResolvedLink.Record
            if (resolved != null) {
                return QuoteRef(
                    uri = resolved.uri,
                    cid = resolved.cid,
                    authorHandle = resolved.authorHandle.orEmpty(),
                    authorDisplayName = resolved.authorDisplayName,
                    text = resolved.text.orEmpty(),
                )
            }

            if (uri.startsWith("at://", ignoreCase = true)) {
                val postView =
                    runCatching {
                        atProtoClient.app.bsky.feed
                            .getPosts(
                                AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(uri))),
                            ).data
                            ?.posts
                            ?.firstOrNull()
                    }.getOrNull()
                if (postView != null) {
                    val text =
                        (postView.record as? kotlinx.serialization.json.JsonObject)
                            ?.get("text")
                            ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: ""
                    return QuoteRef(
                        uri = postView.uri.toString(),
                        cid = postView.cid.toString(),
                        authorHandle = postView.author.handle.toString(),
                        authorDisplayName = postView.author.displayName,
                        text = text,
                    )
                }
            }

            return null
        }
    }
