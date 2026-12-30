package blue.catbird.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import blue.catbird.R
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.ShareSubject
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.feature.thread.PostInteractionSettingsSheet
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.navigation.Routes
import blue.catbird.services.interactions.PostShareService
import blue.catbird.services.translation.TranslationService
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.adaptive.adaptiveSheetWidth
import blue.catbird.ui.richtext.HashtagUtils
import blue.catbird.ui.richtext.RichTextLinkHost
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PostMenuRequest(
    val target: PostMenuTarget,
    val onShowMore: (() -> Unit)? = null,
    val onShowLess: (() -> Unit)? = null,
    val onTranslateOverride: (() -> Unit)? = null,
    val onPostDeleted: (() -> Unit)? = null,
    val threadRootUri: String? = null,
)

data class PostShareRequest(
    val subject: ShareSubject,
    val target: PostMenuTarget? = null,
) {
    constructor(target: PostMenuTarget) : this(
        subject =
            ShareSubject.Post(
                uri = target.uri,
                authorHandleOrDid = target.authorHandle.ifBlank { target.authorDid },
                labels = target.labels,
            ),
        target = target,
    )
}

data class ChatPickerRequest(
    val postUri: String?,
    val shareUrl: String,
)

data class HashtagActionRequest(
    val tag: String,
    val authorHandle: String? = null,
)

internal fun buildBskyShareRoute(
    convoId: String,
    postUri: String?,
    shareUrl: String,
): String =
    if (postUri != null) {
        Routes.bskyConversation(convoId = convoId, pendingEmbedUri = postUri)
    } else {
        Routes.bskyConversation(convoId = convoId, pendingText = shareUrl)
    }

/**
 * Navigation-root post and entity action controller exposed via [LocalPostActionController].
 * Allows every [PostCard], [blue.catbird.feature.thread.ThreadScreen], profile, feed, and list
 * surface to open unified [PostMenuSheet] and [EntityShareSheet] sheets with live session DID,
 * moderation, author controls, inline translation, and Bluesky/MLS chat sharing.
 */
@Stable
class PostActionController(
    val translationService: TranslationService,
    private val onOpenMenu: (PostMenuRequest) -> Unit,
    private val onOpenShare: (PostShareRequest) -> Unit,
    private val onOpenReport: (ReportSubject.Post) -> Unit,
    private val onTranslateTarget: (PostMenuTarget) -> Unit,
    private val onOpenHashtag: (HashtagActionRequest) -> Unit = {},
) {
    fun openMenu(
        post: FeedPost,
        onShowMore: (() -> Unit)? = null,
        onShowLess: (() -> Unit)? = null,
        onPostDeleted: (() -> Unit)? = null,
    ) {
        onOpenMenu(
            PostMenuRequest(
                target = post.toPostMenuTarget(),
                onShowMore = onShowMore,
                onShowLess = onShowLess,
                onPostDeleted = onPostDeleted,
            ),
        )
    }

    fun openMenu(request: PostMenuRequest) = onOpenMenu(request)

    fun openShare(post: FeedPost) = onOpenShare(PostShareRequest(post.toPostMenuTarget()))

    fun openShare(target: PostMenuTarget) = onOpenShare(PostShareRequest(target))

    fun openShare(subject: ShareSubject) = onOpenShare(PostShareRequest(subject = subject))

    fun openReport(
        uri: String,
        cid: String,
    ) = onOpenReport(ReportSubject.Post(uri, cid))

    fun translate(target: PostMenuTarget) = onTranslateTarget(target)

    fun openHashtag(
        tag: String,
        authorHandle: String? = null,
    ) {
        if (HashtagUtils.displayTag(tag).isBlank()) return
        onOpenHashtag(
            HashtagActionRequest(
                tag = tag,
                authorHandle = HashtagUtils.normalizeAuthorHandle(authorHandle),
            ),
        )
    }
}

/**
 * Nullable by default so isolated Compose previews and unit tests without a [CatbirdNavHost]
 * degrade cleanly without crashing.
 */
val LocalPostActionController = staticCompositionLocalOf<PostActionController?> { null }

@HiltViewModel
class PostActionHostViewModel
    @Inject
    constructor(
        val coordinator: PostActionCoordinator,
        val sessionManager: SessionManager,
        val unifiedChatRepository: UnifiedChatRepository,
        val translationService: TranslationService,
        val postShareService: PostShareService,
        private val preferencesRepository: PreferencesRepository,
        threadgateRepository: ThreadgateRepository,
    ) : ViewModel() {
        val hiddenPosts: StateFlow<Set<String>> =
            preferencesRepository.preferences
                .map { it.moderationPrefs.hiddenPosts }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

        val mutedWords: StateFlow<List<MutedWord>> =
            preferencesRepository.preferences
                .map { it.moderationPrefs.mutedWords }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        val locallyHiddenReplies: StateFlow<Map<String, Set<String>>> =
            threadgateRepository.locallyHiddenReplies

        private val _feedback = MutableSharedFlow<PostActionFeedback>(extraBufferCapacity = 8)
        val feedback: SharedFlow<PostActionFeedback> = _feedback.asSharedFlow()

        fun isHashtagMuted(
            tag: String,
            words: List<MutedWord> = preferencesRepository.preferences.value.moderationPrefs.mutedWords,
        ): Boolean = HashtagUtils.isTagMuted(words, tag)

        fun copyHashtag(
            tag: String,
            clipLabel: String,
            successMessage: String,
        ) {
            val displayTag = HashtagUtils.displayTag(tag)
            if (displayTag.isBlank()) return
            postShareService.copyToClipboard(clipLabel, displayTag)
            _feedback.tryEmit(PostActionFeedback.Success(successMessage))
        }

        fun toggleMuteHashtag(
            tag: String,
            mutedMessage: String,
            unmutedMessage: String,
            errorMessage: String,
            currentlyMuted: Boolean? = null,
        ) {
            if (HashtagUtils.normalizeTagForMute(tag).isBlank()) return
            val targetMuted = !(currentlyMuted ?: isHashtagMuted(tag))
            executeAction {
                preferencesRepository.setHashtagMuted(tag, muted = targetMuted).fold(
                    onSuccess = {
                        PostActionFeedback.Success(if (targetMuted) mutedMessage else unmutedMessage)
                    },
                    onFailure = { PostActionFeedback.Error(errorMessage) },
                )
            }
        }

        fun copyPostText(target: PostMenuTarget) {
            val text =
                if (target.rawRecord != null) {
                    postShareService.copyPostText(target.rawRecord)
                } else {
                    target.copyableText
                }
            if (text.isNotBlank()) {
                postShareService.copyToClipboard("Post text", text)
                _feedback.tryEmit(PostActionFeedback.Success("Copied post text"))
            }
        }

        fun translatePost(target: PostMenuTarget) {
            if (target.text.isBlank()) return
            viewModelScope.launch {
                translationService.translate(
                    key = target.uri,
                    text = target.text,
                    sourceLangHints = target.langs,
                )
            }
        }

        fun executeAction(action: suspend () -> PostActionFeedback) {
            viewModelScope.launch {
                val result = action()
                val withRetry =
                    when (result) {
                        is PostActionFeedback.Success -> result
                        is PostActionFeedback.Error -> result.copy(retry = { executeAction(action) })
                    }
                _feedback.emit(withRetry)
            }
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostActionControllerHost(
    navController: NavHostController,
    viewModel: PostActionHostViewModel = hiltViewModel(),
    content: @Composable () -> Unit,
) {
    var activeMenuRequest by remember { mutableStateOf<PostMenuRequest?>(null) }
    var activeShareRequest by remember { mutableStateOf<PostShareRequest?>(null) }
    var activeChatPickerRequest by remember { mutableStateOf<ChatPickerRequest?>(null) }
    var activeInteractionSettingsUri by remember { mutableStateOf<String?>(null) }
    var activeReportSubject by remember { mutableStateOf<ReportSubject.Post?>(null) }
    var activeHashtagRequest by remember { mutableStateOf<HashtagActionRequest?>(null) }

    val hiddenPosts by viewModel.hiddenPosts.collectAsStateWithLifecycle()
    val mutedWords by viewModel.mutedWords.collectAsStateWithLifecycle()
    val locallyHiddenReplies by viewModel.locallyHiddenReplies.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { event ->
            when (event) {
                is PostActionFeedback.Success -> {
                    snackbarHostState.showSnackbar(
                        message = event.message,
                        duration = SnackbarDuration.Short,
                    )
                }
                is PostActionFeedback.Error -> {
                    val result =
                        snackbarHostState.showSnackbar(
                            message = event.message,
                            actionLabel = if (event.retry != null) "Retry" else null,
                            duration = SnackbarDuration.Long,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        event.retry?.invoke()
                    }
                }
            }
        }
    }

    val controller =
        remember(viewModel) {
            PostActionController(
                translationService = viewModel.translationService,
                onOpenMenu = { activeMenuRequest = it },
                onOpenShare = { activeShareRequest = it },
                onOpenReport = { activeReportSubject = it },
                onTranslateTarget = { viewModel.translatePost(it) },
                onOpenHashtag = { activeHashtagRequest = it },
            )
        }

    CompositionLocalProvider(LocalPostActionController provides controller) {
        Box(modifier = Modifier.fillMaxSize()) {
            // App-wide tap handler for mentions, hashtags and links in rich text.
            RichTextLinkHost(
                onNavigate = { route -> DeepLinkHandler.navigate(navController, route) },
                onHashtagMenu = { tag, authorHandle ->
                    controller.openHashtag(tag = tag, authorHandle = authorHandle)
                },
            ) {
                content()
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 16.dp),
            )
        }
    }

    activeMenuRequest?.let { req ->
        val target = req.target
        val rootUri = req.threadRootUri ?: target.rootUri
        val threadgateHidden = locallyHiddenReplies[rootUri].orEmpty()
        val visibility =
            remember(target, rootUri, hiddenPosts, threadgateHidden) {
                viewModel.coordinator.visibilityFor(
                    target = target,
                    threadRootUri = rootUri,
                    hiddenPostsOverride = hiddenPosts,
                    threadgateHiddenRepliesOverride = threadgateHidden,
                )
            }

        PostMenuSheet(
            target = target,
            visibility = visibility,
            actions =
                PostMenuActions(
                    onShowMore = req.onShowMore,
                    onShowLess = req.onShowLess,
                    onTranslate = {
                        val override = req.onTranslateOverride
                        if (override != null) override() else viewModel.translatePost(target)
                    },
                    onCopyText = { viewModel.copyPostText(target) },
                    onMuteThread = {
                        viewModel.executeAction {
                            viewModel.coordinator.toggleThreadMute(
                                rootUri = rootUri,
                                currentMuted = visibility.isThreadMuted,
                                rawPostView = target.rawPostView,
                                rawRecord = target.rawRecord,
                            )
                        }
                    },
                    onMuteWords = {
                        navController.navigate(Routes.SETTINGS_MODERATION)
                    },
                    onHideForMe = {
                        viewModel.executeAction {
                            viewModel.coordinator.hidePostForMe(target.uri)
                        }
                    },
                    onToggleReplyVisibility = {
                        val hide = !visibility.isReplyHiddenByThreadgate
                        viewModel.executeAction {
                            viewModel.coordinator.toggleReplyVisibility(
                                rootPostUri = rootUri,
                                replyUri = target.uri,
                                hide = hide,
                            )
                        }
                    },
                    onToggleQuoteDetach = {
                        val quotedUri = target.quoteEmbed?.quotedUri
                        if (quotedUri != null) {
                            val detach = !visibility.quoteDetached
                            viewModel.executeAction {
                                viewModel.coordinator.toggleQuoteDetach(
                                    quotingPostUri = target.uri,
                                    quotedPostUri = quotedUri,
                                    detach = detach,
                                )
                            }
                        }
                    },
                    onMuteAuthor = {
                        viewModel.executeAction {
                            viewModel.coordinator.toggleMuteAuthor(
                                did = target.authorDid,
                                currentlyMuted = visibility.isAuthorMuted,
                            )
                        }
                    },
                    onBlockAuthor = {
                        viewModel.executeAction {
                            viewModel.coordinator.blockAuthor(target.authorDid)
                        }
                    },
                    onReport = {
                        activeReportSubject = ReportSubject.Post(target.uri, target.cid)
                    },
                    onPin = {
                        val pin = !visibility.isPinned
                        viewModel.executeAction {
                            viewModel.coordinator.setPinnedPost(target.uri, target.cid, pin)
                        }
                    },
                    onEditInteractionSettings = {
                        activeInteractionSettingsUri = target.uri
                    },
                    onDelete = {
                        viewModel.executeAction {
                            viewModel.coordinator.deletePost(
                                uri = target.uri,
                                onDeleted = { req.onPostDeleted?.invoke() },
                            )
                        }
                    },
                ),
            onDismiss = { activeMenuRequest = null },
        )
    }

    activeShareRequest?.let { req ->
        val subject = req.subject
        val postUri = (subject as? ShareSubject.Post)?.uri
        EntityShareSheet(
            subject = subject,
            postShareService = viewModel.postShareService,
            sessionManager = viewModel.sessionManager,
            unifiedChatRepository = viewModel.unifiedChatRepository,
            onDismiss = { activeShareRequest = null },
            onSendInChat = { convoId, isMls, shareUrl ->
                if (isMls) {
                    viewModel.executeAction {
                        viewModel.coordinator.sendLinkToMlsChat(convoId, shareUrl)
                    }
                } else {
                    navController.navigate(
                        buildBskyShareRoute(
                            convoId = convoId,
                            postUri = postUri,
                            shareUrl = shareUrl,
                        ),
                    )
                }
            },
            onOpenChatPicker = { shareUrl ->
                activeChatPickerRequest =
                    ChatPickerRequest(
                        postUri = postUri,
                        shareUrl = shareUrl,
                    )
            },
        )
    }

    activeChatPickerRequest?.let { pickerReq ->
        ChatSharePickerSheet(
            sessionManager = viewModel.sessionManager,
            unifiedChatRepository = viewModel.unifiedChatRepository,
            onSelectConversation = { convoId, isMls ->
                activeChatPickerRequest = null
                if (isMls) {
                    viewModel.executeAction {
                        viewModel.coordinator.sendLinkToMlsChat(convoId, pickerReq.shareUrl)
                    }
                } else {
                    navController.navigate(
                        buildBskyShareRoute(
                            convoId = convoId,
                            postUri = pickerReq.postUri,
                            shareUrl = pickerReq.shareUrl,
                        ),
                    )
                }
            },
            onDismiss = { activeChatPickerRequest = null },
        )
    }

    activeInteractionSettingsUri?.let { uri ->
        PostInteractionSettingsSheet(
            postUri = uri,
            onDismiss = { activeInteractionSettingsUri = null },
        )
    }

    activeReportSubject?.let { subject ->
        ReportSheet(
            subject = subject,
            onDismiss = { activeReportSubject = null },
        )
    }

    activeHashtagRequest?.let { req ->
        val displayTag = HashtagUtils.displayTag(req.tag)
        val routeTag = HashtagUtils.routeTag(req.tag)
        val isMuted = viewModel.isHashtagMuted(req.tag, mutedWords)
        val clipLabel = stringResource(R.string.hashtag_clipboard_label)
        val copiedMessage = stringResource(R.string.hashtag_copied, displayTag)
        val mutedMessage = stringResource(R.string.hashtag_muted, displayTag)
        val unmutedMessage = stringResource(R.string.hashtag_unmuted, displayTag)
        val muteErrorMessage = stringResource(R.string.hashtag_mute_error, displayTag)

        HashtagActionSheet(
            tag = req.tag,
            authorHandle = req.authorHandle,
            isMuted = isMuted,
            onSeePosts = {
                navController.navigate(Routes.hashtag(routeTag))
            },
            onSeePostsByAuthor = {
                navController.navigate(Routes.hashtag(routeTag, author = req.authorHandle))
            },
            onPostWithTag = {
                navController.navigate(Routes.composer(initialText = HashtagUtils.composerInitialText(req.tag)))
            },
            onCopyTag = {
                viewModel.copyHashtag(
                    tag = req.tag,
                    clipLabel = clipLabel,
                    successMessage = copiedMessage,
                )
            },
            onToggleMute = {
                viewModel.toggleMuteHashtag(
                    tag = req.tag,
                    mutedMessage = mutedMessage,
                    unmutedMessage = unmutedMessage,
                    errorMessage = muteErrorMessage,
                    currentlyMuted = isMuted,
                )
            },
            onDismiss = { activeHashtagRequest = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatSharePickerSheet(
    sessionManager: SessionManager,
    unifiedChatRepository: UnifiedChatRepository,
    onSelectConversation: (convoId: String, isMls: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val currentDid = sessionManager.getSession()?.did
    val conversationsFlow =
        remember(currentDid, unifiedChatRepository) {
            if (currentDid != null) unifiedChatRepository.conversations(currentDid) else flowOf(emptyList())
        }
    val conversations by conversationsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var query by remember { mutableStateOf("") }
    val filtered =
        remember(conversations, query) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                conversations
            } else {
                conversations.filter { it.title.contains(trimmed, ignoreCase = true) }
            }
        }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .adaptiveSheetWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.feed_send_to_conversation),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.feed_search_conversations)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            if (filtered.isEmpty()) {
                Text(
                    text =
                        if (conversations.isEmpty()) {
                            stringResource(
                                R.string.feed_no_recent_conversations,
                            )
                        } else {
                            stringResource(R.string.feed_no_matching_conversations)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                ) {
                    items(filtered, key = { "${it is UnifiedConversation.Mls}:${it.id}" }) { convo ->
                        val isMls = convo is UnifiedConversation.Mls
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectConversation(convo.id, isMls) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AvatarImage(
                                avatarUrl = convo.avatarUrl,
                                displayName = convo.title,
                                contentDescription = convo.title,
                                size = 44.dp,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = convo.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text =
                                        if (isMls) {
                                            stringResource(
                                                R.string.feed_encrypted_chat,
                                            )
                                        } else {
                                            stringResource(R.string.feed_bluesky_chat)
                                        },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
