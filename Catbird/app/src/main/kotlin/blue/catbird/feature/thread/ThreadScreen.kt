package blue.catbird.feature.thread

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.mapper.toDomain
import blue.catbird.data.mapper.toDomainLiveStatus
import blue.catbird.data.repository.postEmbed
import blue.catbird.data.repository.postFacets
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.feature.profile.live.LiveStatusDialog
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.services.interactions.PostShareService
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.services.moderation.PostModeration
import blue.catbird.services.notifications.AutomatedFunnelLabelPolicy
import blue.catbird.services.translation.TranslationService
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.PostSpacing
import blue.catbird.theme.accentTextColor
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.components.ActionButton
import blue.catbird.ui.components.AuthorNameWithBadge
import blue.catbird.ui.components.BluemojiPostText
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.ChatSharePickerSheet
import blue.catbird.ui.components.ExpressiveConnectedButtonGroup
import blue.catbird.ui.components.InlinePostTranslation
import blue.catbird.ui.components.LiveAvatar
import blue.catbird.ui.components.LocalExternalUrlOpener
import blue.catbird.ui.components.LocalPostActionController
import blue.catbird.ui.components.PostActionFeedback
import blue.catbird.ui.components.PostActionRow
import blue.catbird.ui.components.PostEmbed
import blue.catbird.ui.components.PostMenuActions
import blue.catbird.ui.components.PostMenuRequest
import blue.catbird.ui.components.PostMenuSheet
import blue.catbird.ui.components.PostShareMenu
import blue.catbird.ui.components.authoredCaption
import blue.catbird.ui.components.computePostMenuVisibility
import blue.catbird.ui.components.isPubliclyVisibleForExternalTranslation
import blue.catbird.ui.components.rememberAvatarLiveStatus
import blue.catbird.ui.components.rememberHapticFeedbackController
import blue.catbird.ui.components.resolveGoogleTranslateSourceText
import blue.catbird.ui.components.toPostMenuTarget
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.moderation.ModeratedPostContent
import blue.catbird.ui.richtext.HashtagUtils
import blue.catbird.ui.richtext.LocalRichTextAuthorHandle
import blue.catbird.util.InAppBrowser
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val AVATAR_SIZE_ROOT = 48.dp
private val THREAD_RAIL_WIDTH = 1.5.dp

private val rootTimestampFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("h:mm a · MMM d, yyyy", Locale.getDefault())

private val threadPostJson: Json = Json { ignoreUnknownKeys = true }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyToPost: (String) -> Unit,
    onQuotePost: (String) -> Unit,
    onLikedByClick: (String) -> Unit = {},
    onRepostedByClick: (String) -> Unit = {},
    onQuotesClick: (String) -> Unit = {},
    onOpenBskyConversation: ((convoId: String, pendingEmbedUri: String) -> Unit)? = null,
    postUri: String? = null,
    showBackButton: Boolean = true,
    viewModel: ThreadViewModel = hiltViewModel(key = postUri),
) {
    LaunchedEffect(postUri) {
        if (postUri != null && postUri != viewModel.postUri) {
            viewModel.setPostUri(postUri)
        }
    }
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val view by viewModel.view.collectAsStateWithLifecycle()
    val hiddenPosts by viewModel.hiddenPosts.collectAsStateWithLifecycle()

    val listState = rememberSaveable(postUri, saver = LazyListState.Saver) { LazyListState() }
    val snackbarHostState = remember { SnackbarHostState() }
    val postShareService = remember(context) { PostShareService(context) }
    val translationService = viewModel.translationService
    val postActionController = LocalPostActionController.current

    var reportingPostSubject by rememberSaveable { mutableStateOf<ReportSubject.Post?>(null) }
    var menuPostUri by rememberSaveable { mutableStateOf<String?>(null) }
    var sharePostUri by rememberSaveable { mutableStateOf<String?>(null) }
    var chatPickerRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editInteractionSettingsPostUri by rememberSaveable { mutableStateOf<String?>(null) }

    val menuPost =
        remember(menuPostUri, uiState.displayItems) {
            if (menuPostUri == null) {
                null
            } else {
                uiState.displayItems
                    .filterIsInstance<ThreadDisplayItem.Post>()
                    .firstOrNull {
                        it.item.post
                            ?.uri
                            ?.value == menuPostUri
                    }?.item
                    ?.post
            }
        }
    val sharePost =
        remember(sharePostUri, uiState.displayItems) {
            if (sharePostUri == null) {
                null
            } else {
                uiState.displayItems
                    .filterIsInstance<ThreadDisplayItem.Post>()
                    .firstOrNull {
                        it.item.post
                            ?.uri
                            ?.value == sharePostUri
                    }?.item
                    ?.post
            }
        }

    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null) {
            snackbarHostState.showSnackbar(
                message = error,
                duration = SnackbarDuration.Short,
            )
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.actionFeedback.collect { feedback ->
            when (feedback) {
                is PostActionFeedback.Success -> {
                    snackbarHostState.showSnackbar(
                        message = feedback.message,
                        duration = SnackbarDuration.Short,
                    )
                }
                is PostActionFeedback.Error -> {
                    val result =
                        snackbarHostState.showSnackbar(
                            message = feedback.message,
                            actionLabel = if (feedback.retry != null) "Retry" else null,
                            duration = SnackbarDuration.Long,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        feedback.retry?.invoke()
                    }
                }
            }
        }
    }

    val openPostMenu: (AppBskyFeedDefsPostView) -> Unit = { targetPost ->
        if (postActionController != null) {
            val record = decodePostRecord(targetPost)
            val copyable = if (record != null) postShareService.copyPostText(record) else ""
            val target =
                targetPost.toPostMenuTarget(
                    record = record,
                    quoteEmbed = viewModel.quoteEmbedOf(targetPost),
                    copyableText = copyable,
                )
            postActionController.openMenu(
                PostMenuRequest(
                    target = target,
                    onTranslateOverride = {
                        if (record?.text?.isNotBlank() == true) {
                            viewModel.translatePost(
                                postUri = targetPost.uri.value,
                                text = record.text,
                                sourceLangHints = record.langs?.map { it.toString() }.orEmpty(),
                            )
                        }
                    },
                    onPostDeleted = {
                        if (targetPost.uri.value == viewModel.postUri) {
                            onBack()
                        }
                    },
                ),
            )
        } else {
            menuPostUri = targetPost.uri.value
        }
    }

    val openPostShare: (AppBskyFeedDefsPostView) -> Unit = { targetPost ->
        if (postActionController != null) {
            postActionController.openShare(targetPost.toPostMenuTarget())
        } else {
            sharePostUri = targetPost.uri.value
        }
    }

    Scaffold(
        contentWindowInsets =
            WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
            ),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.thread_mod_thread), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    ThreadOptionsMenu(
                        currentSort = sort,
                        currentView = view,
                        onSortChange = viewModel::setSort,
                        onViewChange = viewModel::setView,
                    )
                },
            )
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        ) {
            when {
                uiState.isLoading && uiState.displayItems.isEmpty() -> {
                    CircularWavyProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                uiState.error != null && uiState.displayItems.isEmpty() -> {
                    CatbirdErrorState(
                        title = uiState.errorTitle ?: stringResource(R.string.thread_mod_failed_to_load_thread),
                        message = uiState.error,
                        onRetry = viewModel::loadThread,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                else -> {
                    val itemPlacementSpec = CatbirdMotion.spatialDefault<IntOffset>()
                    val itemFadeSpec = CatbirdMotion.effectsFast<Float>()
                    LazyColumn(
                        state = listState,
                        modifier =
                            Modifier
                                .adaptiveContentWidth()
                                .testTag("thread_content"),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        items(
                            items = uiState.displayItems,
                            key = { it.key },
                            contentType = ::threadDisplayItemContentType,
                        ) { item ->
                            val itemAnimModifier =
                                Modifier.animateItem(
                                    fadeInSpec = itemFadeSpec,
                                    placementSpec = itemPlacementSpec,
                                    fadeOutSpec = itemFadeSpec,
                                )
                            when (item) {
                                is ThreadDisplayItem.Post -> {
                                    val postView = item.item.post
                                    if (postView != null) {
                                        ThreadPostItem(
                                            item = item,
                                            moderation = uiState.moderationByUri[item.item.uri],
                                            viewMode = view,
                                            translationService = translationService,
                                            onRetryTranslate = {
                                                val rec = decodePostRecord(postView)
                                                if (rec?.text?.isNotBlank() == true) {
                                                    viewModel.translatePost(
                                                        postUri = postView.uri.value,
                                                        text = rec.text,
                                                        sourceLangHints = rec.langs?.map { it.toString() }.orEmpty(),
                                                    )
                                                }
                                            },
                                            onPostClick = onPostClick,
                                            onToggleCollapse = { viewModel.toggleBranchCollapse(postView.uri.value) },
                                            onAuthorClick = { onAuthorClick(postView.author.did.toString()) },
                                            onReplyClick = { onReplyToPost(postView.uri.value) },
                                            onLikeClick = { viewModel.toggleLike(postView) },
                                            onRepostClick = { viewModel.toggleRepost(postView) },
                                            onQuoteClick = { onQuotePost(postView.uri.value) },
                                            onBookmarkClick = { viewModel.toggleBookmark(postView) },
                                            onShareClick = { openPostShare(postView) },
                                            onOverflowClick = { openPostMenu(postView) },
                                            onLikedByClick = { onLikedByClick(postView.uri.value) },
                                            onRepostedByClick = { onRepostedByClick(postView.uri.value) },
                                            onQuotesClick = { onQuotesClick(postView.uri.value) },
                                            modifier = itemAnimModifier,
                                        ) {
                                            ThreadControlsBar(
                                                currentSort = sort,
                                                currentView = view,
                                                isReloading = uiState.isLoading,
                                                onSortChange = viewModel::setSort,
                                                onViewChange = viewModel::setView,
                                            )
                                        }
                                    }
                                }
                                is ThreadDisplayItem.CollapsedBranchBadge -> {
                                    CollapsedBranchBadgeRow(
                                        badge = item,
                                        onExpandClick = { viewModel.expandBranch(item.rootUri) },
                                        modifier = itemAnimModifier,
                                    )
                                }
                                is ThreadDisplayItem.Tombstone -> {
                                    TombstoneItem(item.kind, modifier = itemAnimModifier)
                                }
                                is ThreadDisplayItem.ReplyComposerPrompt -> {
                                    ReplyComposerPromptRow(
                                        onClick = { onReplyToPost(viewModel.postUri) },
                                        modifier = itemAnimModifier,
                                    )
                                }
                                is ThreadDisplayItem.ShowOtherReplies -> {
                                    ShowOtherRepliesButton(
                                        onClick = viewModel::showOtherReplies,
                                        modifier = itemAnimModifier,
                                    )
                                }
                                is ThreadDisplayItem.AutomatedFunnelDisclosure -> {
                                    AutomatedFunnelDisclosureRow(
                                        hiddenCount = item.hiddenCount,
                                        isExpanded = item.isExpanded,
                                        onToggle = viewModel::toggleAutomatedFunnelReplies,
                                        modifier = itemAnimModifier,
                                    )
                                }
                                is ThreadDisplayItem.ReadMore -> {
                                    ReadMoreRow(
                                        count = item.moreCount,
                                        depth = if (view == ThreadViewOption.TREE) item.depth else 0,
                                        onClick = { onPostClick(item.targetUri) },
                                        modifier = itemAnimModifier,
                                    )
                                }
                                is ThreadDisplayItem.ReadMoreUp -> {
                                    ReadMoreUpRow(
                                        onClick = { onPostClick(item.targetUri) },
                                        modifier = itemAnimModifier,
                                    )
                                }
                                is ThreadDisplayItem.CollapsedCycle -> {
                                    CollapsedCycleNoticeItem(
                                        collapsedCount = item.collapsedCount,
                                        modifier = itemAnimModifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Fallback Overflows & Sheets (used only when ThreadScreen is mounted outside PostActionControllerHost)
    val threadCoroutineScope = rememberCoroutineScope()
    menuPost?.let { post ->
        val record = remember(post.record) { decodePostRecord(post) }
        val quoteEmbed = remember(post, uiState.viewerDid) { viewModel.quoteEmbedOf(post) }
        val visibility =
            remember(post, record, uiState.viewerDid, hiddenPosts, uiState.threadgateHiddenReplies, quoteEmbed) {
                computePostMenuVisibility(
                    post = post,
                    record = record,
                    viewerDid = uiState.viewerDid,
                    hiddenPosts = hiddenPosts,
                    threadgateHiddenReplies = uiState.threadgateHiddenReplies,
                    quoteEmbed = quoteEmbed,
                )
            }

        PostMenuSheet(
            post = post,
            record = record,
            visibility = visibility,
            actions =
                PostMenuActions(
                    onTranslate = {
                        if (record?.text?.isNotBlank() == true) {
                            viewModel.translatePost(
                                postUri = post.uri.value,
                                text = record.text,
                                sourceLangHints = record.langs?.map { it.toString() }.orEmpty(),
                            )
                        }
                    },
                    onCopyText = {
                        if (record != null) {
                            val text = postShareService.copyPostText(record)
                            postShareService.copyToClipboard("Post text", text)
                            threadCoroutineScope.launch {
                                snackbarHostState.showSnackbar("Copied post text", duration = SnackbarDuration.Short)
                            }
                        }
                    },
                    onMuteThread = {
                        viewModel.toggleThreadMute(post, record)
                    },
                    onMuteWords = {
                        threadCoroutineScope.launch {
                            snackbarHostState.showSnackbar("Muted words can be managed in Settings", duration = SnackbarDuration.Short)
                        }
                    },
                    onHideForMe = {
                        viewModel.hidePostForMe(post.uri.value)
                    },
                    onToggleReplyVisibility = {
                        val hide = !visibility.isReplyHiddenByThreadgate
                        val rootUri =
                            record
                                ?.reply
                                ?.root
                                ?.uri
                                ?.value
                                ?: uiState.threadRootUri.ifBlank { viewModel.postUri }
                        viewModel.toggleReplyVisibility(post.uri.value, hide, rootPostUri = rootUri)
                    },
                    onToggleQuoteDetach = {
                        val quotedUri = quoteEmbed?.quotedUri
                        if (quotedUri != null) {
                            val detach = !visibility.quoteDetached
                            viewModel.toggleQuoteDetach(quotingPostUri = post.uri.value, quotedPostUri = quotedUri, detach = detach)
                        }
                    },
                    onMuteAuthor = {
                        viewModel.muteAuthor(post.author.did.toString())
                    },
                    onBlockAuthor = {
                        viewModel.blockAuthor(post.author.did.toString())
                    },
                    onReport = {
                        reportingPostSubject = ReportSubject.Post(post.uri.value, post.cid.value)
                    },
                    onPin = {
                        val pin = !visibility.isPinned
                        viewModel.setPinnedPost(post.uri.value, post.cid.value, pin)
                    },
                    onEditInteractionSettings = {
                        editInteractionSettingsPostUri = post.uri.value
                    },
                    onDelete = {
                        viewModel.deletePost(post.uri.value) {
                            if (post.uri.value == viewModel.postUri) {
                                onBack()
                            }
                        }
                    },
                ),
            onDismiss = { menuPostUri = null },
        )
    }

    sharePost?.let { post ->
        val labels = post.labels?.map { it.`val` }.orEmpty()
        PostShareMenu(
            postUri = post.uri.value,
            authorHandleOrDid = post.author.handle.toString(),
            labels = labels,
            postShareService = postShareService,
            sessionManager = viewModel.sessionManager,
            unifiedChatRepository = viewModel.unifiedChatRepository,
            onDismiss = { sharePostUri = null },
            onSendInChat = { convoId, isMls, shareUrl ->
                if (isMls) {
                    viewModel.sendPostToMlsChat(convoId, shareUrl)
                } else {
                    onOpenBskyConversation?.invoke(convoId, post.uri.value)
                }
            },
            onOpenChatPicker = { shareUrl ->
                chatPickerRequest = post.uri.value to shareUrl
            },
        )
    }

    chatPickerRequest?.let { (pickerPostUri, pickerShareUrl) ->
        ChatSharePickerSheet(
            sessionManager = viewModel.sessionManager,
            unifiedChatRepository = viewModel.unifiedChatRepository,
            onSelectConversation = { convoId, isMls ->
                chatPickerRequest = null
                if (isMls) {
                    viewModel.sendPostToMlsChat(convoId, pickerShareUrl)
                } else {
                    onOpenBskyConversation?.invoke(convoId, pickerPostUri)
                }
            },
            onDismiss = { chatPickerRequest = null },
        )
    }

    editInteractionSettingsPostUri?.let { uri ->
        PostInteractionSettingsSheet(
            postUri = uri,
            onDismiss = { editInteractionSettingsPostUri = null },
        )
    }

    reportingPostSubject?.let { subject ->
        ReportSheet(
            subject = subject,
            onDismiss = { reportingPostSubject = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThreadControlsBar(
    currentSort: ThreadSortOption,
    currentView: ThreadViewOption,
    isReloading: Boolean,
    onSortChange: (ThreadSortOption) -> Unit,
    onViewChange: (ThreadViewOption) -> Unit,
) {
    val selectedSortChoice =
        when (currentSort) {
            ThreadSortOption.NEWEST -> ThreadSortOption.NEWEST
            ThreadSortOption.OLDEST -> ThreadSortOption.OLDEST
            else -> ThreadSortOption.HOTNESS
        }
    val viewOptions = remember { listOf(ThreadViewOption.TREE, ThreadViewOption.LINEAR) }
    val sortOptions = remember { listOf(ThreadSortOption.HOTNESS, ThreadSortOption.NEWEST, ThreadSortOption.OLDEST) }

    Column(modifier = Modifier.fillMaxWidth()) {
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("thread_controls_bar"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val threadedLabel = stringResource(R.string.thread_mod_threaded)
            val linearLabel = stringResource(R.string.thread_mod_linear)
            val newestLabel = stringResource(R.string.thread_mod_newest)
            val oldestLabel = stringResource(R.string.thread_mod_oldest)
            val topLabel = stringResource(R.string.thread_mod_top)
            ExpressiveConnectedButtonGroup(
                options = viewOptions,
                selected = currentView,
                label = { option ->
                    when (option) {
                        ThreadViewOption.TREE -> threadedLabel
                        ThreadViewOption.LINEAR -> linearLabel
                    }
                },
                onSelect = onViewChange,
                modifier = Modifier.testTag("thread_view_mode_group"),
            )
            ExpressiveConnectedButtonGroup(
                options = sortOptions,
                selected = selectedSortChoice,
                label = { option ->
                    when (option) {
                        ThreadSortOption.NEWEST -> newestLabel
                        ThreadSortOption.OLDEST -> oldestLabel
                        else -> topLabel
                    }
                },
                onSelect = onSortChange,
                modifier = Modifier.testTag("thread_sort_order_group"),
            )
        }
        if (isReloading) {
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        HorizontalDivider(thickness = PostSpacing.Divider, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}

@Composable
internal fun ThreadPostItem(
    item: ThreadDisplayItem.Post,
    viewMode: ThreadViewOption,
    translationService: TranslationService,
    onRetryTranslate: () -> Unit,
    onPostClick: (String) -> Unit,
    onToggleCollapse: () -> Unit,
    onAuthorClick: () -> Unit,
    onReplyClick: () -> Unit,
    onLikeClick: () -> Unit,
    onRepostClick: () -> Unit,
    onQuoteClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onShareClick: () -> Unit,
    onOverflowClick: () -> Unit,
    onLikedByClick: () -> Unit,
    onRepostedByClick: () -> Unit,
    onQuotesClick: () -> Unit,
    modifier: Modifier = Modifier,
    moderation: PostModeration? = null,
    rootControls: @Composable () -> Unit,
) {
    val post = item.item.post ?: return
    val contentUi = if (item.isAnchor) moderation?.view else moderation?.list
    val mediaUi = moderation?.media?.takeUnless { it == contentUi }
    Box(modifier = modifier.fillMaxWidth()) {
        ModeratedPostContent(post.uri.value, contentUi) {
            if (item.isAnchor) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    RootPostItem(
                        post = post,
                        mediaUi = mediaUi,
                        isFiltered = contentUi?.filter == true,
                        translationService = translationService,
                        onRetryTranslate = onRetryTranslate,
                        onPostClick = onPostClick,
                        onAuthorClick = onAuthorClick,
                        onReplyClick = onReplyClick,
                        onLikeClick = onLikeClick,
                        onRepostClick = onRepostClick,
                        onQuoteClick = onQuoteClick,
                        onBookmarkClick = onBookmarkClick,
                        onShareClick = onShareClick,
                        onOverflowClick = onOverflowClick,
                        onLikedByClick = onLikedByClick,
                        onRepostedByClick = onRepostedByClick,
                        onQuotesClick = onQuotesClick,
                    )
                    rootControls()
                }
            } else {
                ThreadRowItem(
                    item = item,
                    mediaUi = mediaUi,
                    isFiltered = contentUi?.filter == true,
                    viewMode = viewMode,
                    translationService = translationService,
                    onRetryTranslate = onRetryTranslate,
                    onPostClick = { onPostClick(post.uri.value) },
                    onQuotePostClick = onPostClick,
                    onToggleCollapse = onToggleCollapse,
                    onAuthorClick = onAuthorClick,
                    onReplyClick = onReplyClick,
                    onLikeClick = onLikeClick,
                    onRepostClick = onRepostClick,
                    onQuoteClick = onQuoteClick,
                    onBookmarkClick = onBookmarkClick,
                    onShareClick = onShareClick,
                    onOverflowClick = onOverflowClick,
                )
            }
        }
    }
}

@Composable
private fun RootPostItem(
    post: AppBskyFeedDefsPostView,
    mediaUi: ModerationUi?,
    isFiltered: Boolean = false,
    translationService: TranslationService,
    onRetryTranslate: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: () -> Unit,
    onReplyClick: () -> Unit,
    onLikeClick: () -> Unit,
    onRepostClick: () -> Unit,
    onQuoteClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onShareClick: () -> Unit,
    onOverflowClick: () -> Unit,
    onLikedByClick: () -> Unit,
    onRepostedByClick: () -> Unit,
    onQuotesClick: () -> Unit,
) {
    val record = remember(post.record) { decodePostRecord(post) }
    val text = record?.text ?: ((post.record as? JsonObject)?.get("text") as? JsonPrimitive)?.content.orEmpty()
    val facets = remember(post) { post.postFacets() }
    val embed = remember(post) { runCatching { post.postEmbed() }.getOrNull() }
    val caption = embed.authoredCaption(text, facets)
    val postUri = post.uri.value
    val translationFlow =
        remember(translationService, postUri) {
            translationService.observeState(postUri)
        }
    val translationState by translationFlow.collectAsStateWithLifecycle(
        initialValue = translationService.currentState(postUri),
    )

    val authorName = post.author.displayName ?: post.author.handle.toString()
    val authorHandle = post.author.handle.toString()
    val context = LocalContext.current
    val authorLiveStatus = remember(post.author.status) { post.author.status?.toDomainLiveStatus() }
    val resolvedLiveStatus =
        rememberAvatarLiveStatus(
            actorDid = post.author.did.toString(),
            status = authorLiveStatus,
            filtered = isFiltered,
        )
    var showLiveDialog by remember(postUri, authorLiveStatus) { mutableStateOf(false) }

    if (showLiveDialog && resolvedLiveStatus.isActive && resolvedLiveStatus.status != null) {
        LiveStatusDialog(
            displayName = authorName,
            handle = authorHandle,
            avatarUrl = post.author.avatar?.toString(),
            status = resolvedLiveStatus.status,
            onWatch = { streamUri ->
                showLiveDialog = false
                InAppBrowser.openUrl(context, streamUri)
            },
            onOpenProfile = {
                showLiveDialog = false
                onAuthorClick()
            },
            onDismiss = { showLiveDialog = false },
        )
    }

    val replyCount = post.replyCount?.toDisplayCount() ?: 0
    val repostCount = post.repostCount?.toDisplayCount() ?: 0
    val likeCount = post.likeCount?.toDisplayCount() ?: 0
    val isLiked = post.viewer?.like != null
    val isReposted = post.viewer?.repost != null

    val a11yDesc =
        remember(post, text) {
            buildString {
                append("Thread root post by $authorName, @$authorHandle. ")
                if (text.isNotBlank()) append("$text. ")
                append("$replyCount ${if (replyCount == 1) "reply" else "replies"}, ")
                append("$repostCount ${if (repostCount == 1) "repost" else "reposts"}, ")
                append("$likeCount ${if (likeCount == 1) "like" else "likes"}. ")
                if (isLiked) append("Liked. ")
                if (isReposted) append("Reposted. ")
            }.trim()
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = a11yDesc
                    customActions =
                        listOfNotNull(
                            if (post.viewer?.replyDisabled != true) {
                                CustomAccessibilityAction(
                                    label = "Reply to $authorName",
                                    action = {
                                        onReplyClick()
                                        true
                                    },
                                )
                            } else {
                                null
                            },
                            CustomAccessibilityAction(
                                label = if (isLiked) "Unlike post" else "Like post",
                                action = {
                                    onLikeClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = if (isReposted) "Undo repost" else "Repost",
                                action = {
                                    onRepostClick()
                                    true
                                },
                            ),
                            if (post.viewer?.embeddingDisabled != true) {
                                CustomAccessibilityAction(
                                    label = "Quote post",
                                    action = {
                                        onQuoteClick()
                                        true
                                    },
                                )
                            } else {
                                null
                            },
                            CustomAccessibilityAction(
                                label = "Bookmark post",
                                action = {
                                    onBookmarkClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = "Share post",
                                action = {
                                    onShareClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = "View profile of $authorName",
                                action = {
                                    onAuthorClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = "More post options",
                                action = {
                                    onOverflowClick()
                                    true
                                },
                            ),
                        )
                }.padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        val largeText = LocalDensity.current.fontScale > 1.3f
        Row(
            verticalAlignment = if (largeText) Alignment.Top else Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            LiveAvatar(
                avatarUrl = post.author.avatar?.toString(),
                sizeDp = AVATAR_SIZE_ROOT,
                isLive = resolvedLiveStatus.isActive,
                displayName = authorName,
                contentDescription = authorName,
                onClick = {
                    if (resolvedLiveStatus.isActive) {
                        showLiveDialog = true
                    } else {
                        onAuthorClick()
                    }
                },
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                val authorVerification = remember(post.author.verification) { post.author.verification?.toDomain() }
                AuthorNameWithBadge(
                    displayName = authorName,
                    verification = authorVerification,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = if (largeText) 3 else 1,
                    badgeSize = 16.dp,
                )
                Text(
                    text = "@$authorHandle",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (largeText) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onOverflowClick, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "More options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Post body
        if (caption.isNotEmpty()) {
            CompositionLocalProvider(
                LocalRichTextAuthorHandle provides HashtagUtils.normalizeAuthorHandle(authorHandle),
            ) {
                BluemojiPostText(
                    text = caption,
                    facets = facets,
                    postUri = post.uri.value,
                    mediaUi = mediaUi,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }

        // Inline translation result if available
        val externalUrlOpener = LocalExternalUrlOpener.current
        val translatableText =
            resolveGoogleTranslateSourceText(
                primaryText = record?.text,
                fallbackCaption = caption,
                isPubliclyVisible = post.isPubliclyVisibleForExternalTranslation(),
            )
        InlinePostTranslation(
            state = translationState,
            onHide = { translationService.clear(post.uri.value) },
            onRetry = onRetryTranslate,
            onOpenGoogleTranslate =
                translatableText?.let { sourceText ->
                    {
                        val url = translationService.googleTranslateUrl(sourceText)
                        if (externalUrlOpener != null) {
                            externalUrlOpener(url)
                        } else {
                            InAppBrowser.openUrl(context, url)
                        }
                    }
                },
        )

        ThreadPostEmbed(
            postUri = postUri,
            embed = embed,
            mediaUi = mediaUi,
            caption = caption,
            createdAt = record?.createdAt?.value,
            onPostClick = onPostClick,
            modifier = Modifier.padding(top = 12.dp),
        )

        // Full timestamp
        val timestamp = remember(record) { formatRootTimestamp(record) }
        if (timestamp != null) {
            Text(
                text = timestamp,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        // Engagement stats bar (Clickable stats)
        val repostCount = post.repostCount?.toDisplayCount() ?: 0
        val quoteCount = post.quoteCount?.toDisplayCount() ?: 0
        val likeCount = post.likeCount?.toDisplayCount() ?: 0

        val hasStats = repostCount > 0 || quoteCount > 0 || likeCount > 0
        if (hasStats) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            RootEngagementStatsRow(
                repostCount = repostCount,
                quoteCount = quoteCount,
                likeCount = likeCount,
                onRepostedByClick = onRepostedByClick,
                onQuotesClick = onQuotesClick,
                onLikedByClick = onLikedByClick,
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

        // Interaction bar
        PostActionRow(
            modifier = Modifier.fillMaxWidth(),
        ) {
            val isLiked = post.viewer?.like != null
            val isReposted = post.viewer?.repost != null
            val isBookmarked = post.viewer?.bookmarked == true

            ActionButton(
                icon = CatbirdIcons.messageSquare,
                count = replyCount,
                contentDescription = "Reply",
                enabled = post.viewer?.replyDisabled != true,
                onClick = onReplyClick,
            )

            val semanticColors = LocalCatbirdSemanticColors.current
            val feedback = rememberCatbirdFeedback()
            val view = LocalView.current
            var showRepostMenu by rememberSaveable { mutableStateOf(false) }
            val repostColor = if (isReposted) semanticColors.repost else MaterialTheme.colorScheme.onSurfaceVariant
            Box {
                ActionButton(
                    icon = CatbirdIcons.repeat2,
                    count = repostCount.adjustDisplayCount(quoteCount),
                    contentDescription = "Repost",
                    tint = repostColor,
                    activeContainerColor = semanticColors.repost.copy(alpha = 0.14f),
                    isActive = isReposted,
                    onClick = { showRepostMenu = true },
                )
                DropdownMenu(
                    expanded = showRepostMenu,
                    onDismissRequest = { showRepostMenu = false },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (isReposted) {
                                    stringResource(
                                        R.string.thread_mod_undo_repost,
                                    )
                                } else {
                                    stringResource(R.string.thread_mod_repost)
                                },
                                fontWeight = FontWeight.Medium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = CatbirdIcons.repeat2,
                                contentDescription = null,
                                tint = repostColor,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            showRepostMenu = false
                            feedback.play(
                                if (isReposted) FeedbackMoment.UNREPOST else FeedbackMoment.REPOST,
                                view = view,
                            )
                            onRepostClick()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.thread_mod_quote_post), fontWeight = FontWeight.Medium) },
                        leadingIcon = {
                            Icon(
                                imageVector = CatbirdIcons.messageSquare,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        enabled = post.viewer?.embeddingDisabled != true,
                        onClick = {
                            showRepostMenu = false
                            onQuoteClick()
                        },
                    )
                }
            }

            val (likeIcon, likeColor) =
                if (isLiked) {
                    Icons.Filled.Favorite to semanticColors.like
                } else {
                    CatbirdIcons.heart to MaterialTheme.colorScheme.onSurfaceVariant
                }
            ActionButton(
                icon = likeIcon,
                count = likeCount,
                contentDescription = "Like",
                tint = likeColor,
                activeContainerColor = semanticColors.like.copy(alpha = 0.14f),
                isActive = isLiked,
                onClick = {
                    feedback.play(
                        if (isLiked) FeedbackMoment.UNLIKE else FeedbackMoment.LIKE,
                        view = view,
                    )
                    onLikeClick()
                },
            )

            val (bookmarkIcon, bookmarkColor) =
                if (isBookmarked) {
                    Icons.Filled.Bookmark to MaterialTheme.colorScheme.primary
                } else {
                    Icons.Outlined.BookmarkBorder to MaterialTheme.colorScheme.onSurfaceVariant
                }
            ActionButton(
                icon = bookmarkIcon,
                count = 0,
                contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark",
                tint = bookmarkColor,
                activeContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                isActive = isBookmarked,
                onClick = onBookmarkClick,
            )

            ActionButton(
                icon = Icons.Outlined.Share,
                count = 0,
                contentDescription = "Share",
                onClick = onShareClick,
            )
        }
    }
}

@Composable
private fun ThreadRowItem(
    item: ThreadDisplayItem.Post,
    mediaUi: ModerationUi?,
    isFiltered: Boolean = false,
    viewMode: ThreadViewOption,
    translationService: TranslationService,
    onRetryTranslate: () -> Unit,
    onPostClick: () -> Unit,
    onQuotePostClick: (String) -> Unit = {},
    onToggleCollapse: () -> Unit,
    onAuthorClick: () -> Unit,
    onReplyClick: () -> Unit,
    onLikeClick: () -> Unit,
    onRepostClick: () -> Unit,
    onQuoteClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onShareClick: () -> Unit,
    onOverflowClick: () -> Unit,
) {
    val post = item.item.post ?: return
    val record = remember(post.record) { decodePostRecord(post) }
    val text = record?.text ?: ((post.record as? JsonObject)?.get("text") as? JsonPrimitive)?.content.orEmpty()
    val facets = remember(post) { post.postFacets() }
    val embed = remember(post) { runCatching { post.postEmbed() }.getOrNull() }
    val caption = embed.authoredCaption(text, facets)
    val postUri = post.uri.value
    val translationFlow =
        remember(translationService, postUri) {
            translationService.observeState(postUri)
        }
    val translationState by translationFlow.collectAsStateWithLifecycle(
        initialValue = translationService.currentState(postUri),
    )
    val depthIndent =
        if (viewMode == ThreadViewOption.TREE && item.depth > 0) {
            (item.depth.coerceAtMost(6) * 12).dp
        } else {
            0.dp
        }

    val authorName = post.author.displayName ?: post.author.handle.toString()
    val authorHandle = post.author.handle.toString()
    val context = LocalContext.current
    val authorLiveStatus = remember(post.author.status) { post.author.status?.toDomainLiveStatus() }
    val resolvedLiveStatus =
        rememberAvatarLiveStatus(
            actorDid = post.author.did.toString(),
            status = authorLiveStatus,
            filtered = isFiltered,
        )
    var showLiveDialog by remember(postUri, authorLiveStatus) { mutableStateOf(false) }

    if (showLiveDialog && resolvedLiveStatus.isActive && resolvedLiveStatus.status != null) {
        LiveStatusDialog(
            displayName = authorName,
            handle = authorHandle,
            avatarUrl = post.author.avatar?.toString(),
            status = resolvedLiveStatus.status,
            onWatch = { streamUri ->
                showLiveDialog = false
                InAppBrowser.openUrl(context, streamUri)
            },
            onOpenProfile = {
                showLiveDialog = false
                onAuthorClick()
            },
            onDismiss = { showLiveDialog = false },
        )
    }

    val replyCount = post.replyCount?.toDisplayCount() ?: 0
    val repostCount = post.repostCount?.toDisplayCount() ?: 0
    val likeCount = post.likeCount?.toDisplayCount() ?: 0
    val isLiked = post.viewer?.like != null
    val isReposted = post.viewer?.repost != null
    val canToggleBranch = item.hasChildren && viewMode == ThreadViewOption.TREE
    val collapseActionLabel =
        if (item.isBranchCollapsed) {
            "Expand thread replies"
        } else {
            "Collapse thread replies"
        }
    val hapticController = rememberHapticFeedbackController()
    val handleToggleCollapse: () -> Unit = {
        hapticController.performTap()
        onToggleCollapse()
    }

    val a11yDesc =
        remember(post, text) {
            buildString {
                append("Reply by $authorName, @$authorHandle. ")
                if (text.isNotBlank()) append("$text. ")
                append("$replyCount ${if (replyCount == 1) "reply" else "replies"}, ")
                append("$repostCount ${if (repostCount == 1) "repost" else "reposts"}, ")
                append("$likeCount ${if (likeCount == 1) "like" else "likes"}. ")
                if (isLiked) append("Liked. ")
                if (isReposted) append("Reposted. ")
            }.trim()
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = a11yDesc
                    customActions =
                        listOfNotNull(
                            if (post.viewer?.replyDisabled != true) {
                                CustomAccessibilityAction(
                                    label = "Reply to $authorName",
                                    action = {
                                        onReplyClick()
                                        true
                                    },
                                )
                            } else {
                                null
                            },
                            CustomAccessibilityAction(
                                label = if (isLiked) "Unlike post" else "Like post",
                                action = {
                                    onLikeClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = if (isReposted) "Undo repost" else "Repost",
                                action = {
                                    onRepostClick()
                                    true
                                },
                            ),
                            if (post.viewer?.embeddingDisabled != true) {
                                CustomAccessibilityAction(
                                    label = "Quote post",
                                    action = {
                                        onQuoteClick()
                                        true
                                    },
                                )
                            } else {
                                null
                            },
                            CustomAccessibilityAction(
                                label = "Bookmark post",
                                action = {
                                    onBookmarkClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = "Share post",
                                action = {
                                    onShareClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = "View profile of $authorName",
                                action = {
                                    onAuthorClick()
                                    true
                                },
                            ),
                            CustomAccessibilityAction(
                                label = "More post options",
                                action = {
                                    onOverflowClick()
                                    true
                                },
                            ),
                            if (canToggleBranch) {
                                CustomAccessibilityAction(
                                    label = collapseActionLabel,
                                    action = {
                                        handleToggleCollapse()
                                        true
                                    },
                                )
                            } else {
                                null
                            },
                        )
                }.clickable(onClick = onPostClick)
                .padding(horizontal = PostSpacing.Margin)
                .padding(top = PostSpacing.Top, bottom = PostSpacing.Bottom),
    ) {
        // Nest the reply body only. The actions need the full reading width.
        ThreadReplyBodyLayout(
            gutterWidth = PostSpacing.AvatarTarget,
            gap = PostSpacing.AvatarGap,
            minGutterHeight = if (canToggleBranch) PostSpacing.AvatarTarget * 2 else PostSpacing.AvatarTarget,
            modifier = Modifier.fillMaxWidth().padding(start = depthIndent),
            gutter = {
                ThreadGutterColumn(
                    avatarUrl = post.author.avatar?.toString(),
                    authorName = authorName,
                    isLive = resolvedLiveStatus.isActive,
                    postUri = postUri,
                    canToggleBranch = canToggleBranch,
                    showChildLine = item.showChildLine,
                    isBranchCollapsed = item.isBranchCollapsed,
                    collapseActionLabel = collapseActionLabel,
                    onAuthorClick = {
                        if (resolvedLiveStatus.isActive) {
                            showLiveDialog = true
                        } else {
                            onAuthorClick()
                        }
                    },
                    onToggleCollapse = handleToggleCollapse,
                )
            },
            content = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val largeText = LocalDensity.current.fontScale > 1.3f
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = if (largeText) Alignment.Top else Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val authorVerification = remember(post.author.verification) { post.author.verification?.toDomain() }
                            AuthorNameWithBadge(
                                displayName = authorName,
                                verification = authorVerification,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = if (largeText) 3 else 1,
                                badgeSize = 15.dp,
                            )
                            Text(
                                text = "@$authorHandle",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (largeText) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = onOverflowClick, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = "More",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (caption.isNotEmpty()) {
                        CompositionLocalProvider(
                            LocalRichTextAuthorHandle provides HashtagUtils.normalizeAuthorHandle(authorHandle),
                        ) {
                            BluemojiPostText(
                                text = caption,
                                facets = facets,
                                postUri = post.uri.value,
                                mediaUi = mediaUi,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }

                    val externalUrlOpener = LocalExternalUrlOpener.current
                    val translatableText =
                        resolveGoogleTranslateSourceText(
                            primaryText = record?.text,
                            fallbackCaption = caption,
                            isPubliclyVisible = post.isPubliclyVisibleForExternalTranslation(),
                        )
                    InlinePostTranslation(
                        state = translationState,
                        onHide = { translationService.clear(post.uri.value) },
                        onRetry = onRetryTranslate,
                        onOpenGoogleTranslate =
                            translatableText?.let { sourceText ->
                                {
                                    val url = translationService.googleTranslateUrl(sourceText)
                                    if (externalUrlOpener != null) {
                                        externalUrlOpener(url)
                                    } else {
                                        InAppBrowser.openUrl(context, url)
                                    }
                                }
                            },
                    )

                    ThreadPostEmbed(
                        postUri = postUri,
                        embed = embed,
                        mediaUi = mediaUi,
                        caption = caption,
                        createdAt = record?.createdAt?.value,
                        onPostClick = onQuotePostClick,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
        )
        PostActionRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = PostSpacing.ActionsGap),
        ) {
            val isLiked = post.viewer?.like != null
            val isReposted = post.viewer?.repost != null
            val isBookmarked = post.viewer?.bookmarked == true

            ActionButton(
                icon = CatbirdIcons.messageSquare,
                count = post.replyCount?.toDisplayCount() ?: 0,
                contentDescription = "Reply",
                enabled = post.viewer?.replyDisabled != true,
                onClick = onReplyClick,
            )

            val semanticColors = LocalCatbirdSemanticColors.current
            val feedback = rememberCatbirdFeedback()
            val view = LocalView.current
            var showRepostMenu by rememberSaveable { mutableStateOf(false) }
            val repostColor = if (isReposted) semanticColors.repost else MaterialTheme.colorScheme.onSurfaceVariant
            Box {
                ActionButton(
                    icon = CatbirdIcons.repeat2,
                    count = (post.repostCount?.toDisplayCount() ?: 0).adjustDisplayCount(post.quoteCount?.toDisplayCount() ?: 0),
                    contentDescription = "Repost",
                    tint = repostColor,
                    activeContainerColor = semanticColors.repost.copy(alpha = 0.14f),
                    isActive = isReposted,
                    onClick = { showRepostMenu = true },
                )
                DropdownMenu(
                    expanded = showRepostMenu,
                    onDismissRequest = { showRepostMenu = false },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (isReposted) {
                                    stringResource(
                                        R.string.thread_mod_undo_repost,
                                    )
                                } else {
                                    stringResource(R.string.thread_mod_repost)
                                },
                                fontWeight = FontWeight.Medium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = CatbirdIcons.repeat2,
                                contentDescription = null,
                                tint = repostColor,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            showRepostMenu = false
                            feedback.play(
                                if (isReposted) FeedbackMoment.UNREPOST else FeedbackMoment.REPOST,
                                view = view,
                            )
                            onRepostClick()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.thread_mod_quote_post), fontWeight = FontWeight.Medium) },
                        leadingIcon = {
                            Icon(
                                imageVector = CatbirdIcons.messageSquare,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        enabled = post.viewer?.embeddingDisabled != true,
                        onClick = {
                            showRepostMenu = false
                            onQuoteClick()
                        },
                    )
                }
            }

            val (likeIcon, likeColor) =
                if (isLiked) {
                    Icons.Filled.Favorite to semanticColors.like
                } else {
                    CatbirdIcons.heart to MaterialTheme.colorScheme.onSurfaceVariant
                }
            ActionButton(
                icon = likeIcon,
                count = post.likeCount?.toDisplayCount() ?: 0,
                contentDescription = "Like",
                tint = likeColor,
                activeContainerColor = semanticColors.like.copy(alpha = 0.14f),
                isActive = isLiked,
                onClick = {
                    feedback.play(
                        if (isLiked) FeedbackMoment.UNLIKE else FeedbackMoment.LIKE,
                        view = view,
                    )
                    onLikeClick()
                },
            )

            val (bookmarkIcon, bookmarkColor) =
                if (isBookmarked) {
                    Icons.Filled.Bookmark to MaterialTheme.colorScheme.primary
                } else {
                    Icons.Outlined.BookmarkBorder to MaterialTheme.colorScheme.onSurfaceVariant
                }
            ActionButton(
                icon = bookmarkIcon,
                count = 0,
                contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark",
                tint = bookmarkColor,
                activeContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                isActive = isBookmarked,
                onClick = onBookmarkClick,
            )

            ActionButton(
                icon = Icons.Outlined.Share,
                count = 0,
                contentDescription = "Share",
                onClick = onShareClick,
            )
        }
    }
    HorizontalDivider(thickness = PostSpacing.Divider, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

@Composable
private fun ThreadReplyBodyLayout(
    gutterWidth: Dp,
    gap: Dp,
    minGutterHeight: Dp,
    modifier: Modifier = Modifier,
    gutter: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Layout(
        contents = listOf(gutter, content),
        modifier = modifier,
    ) { (gutterMeasurables, contentMeasurables), constraints ->
        val gutterWidthPx = gutterWidth.roundToPx().coerceAtMost(constraints.maxWidth)
        val gapPx = gap.roundToPx()
        val contentMaxWidth = (constraints.maxWidth - gutterWidthPx - gapPx).coerceAtLeast(0)

        val contentPlaceable =
            contentMeasurables.first().measure(
                constraints.copy(
                    minWidth = contentMaxWidth,
                    maxWidth = contentMaxWidth,
                    minHeight = 0,
                ),
            )
        val targetGutterHeight = maxOf(contentPlaceable.height, minGutterHeight.roundToPx())
        val gutterPlaceable =
            gutterMeasurables.first().measure(
                Constraints.fixed(width = gutterWidthPx, height = targetGutterHeight),
            )
        val layoutHeight = maxOf(contentPlaceable.height, gutterPlaceable.height)
        layout(constraints.maxWidth, layoutHeight) {
            gutterPlaceable.placeRelative(0, 0)
            contentPlaceable.placeRelative(gutterWidthPx + gapPx, 0)
        }
    }
}

@Composable
private fun ThreadGutterColumn(
    avatarUrl: String?,
    authorName: String,
    isLive: Boolean,
    postUri: String,
    canToggleBranch: Boolean,
    showChildLine: Boolean,
    isBranchCollapsed: Boolean,
    collapseActionLabel: String,
    onAuthorClick: () -> Unit,
    onToggleCollapse: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
    ) {
        LiveAvatar(
            avatarUrl = avatarUrl,
            sizeDp = PostSpacing.Avatar,
            isLive = isLive,
            displayName = authorName,
            contentDescription = authorName,
            onClick = onAuthorClick,
        )
        if (canToggleBranch) {
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()
            val hairlineColor by animateColorAsState(
                targetValue =
                    when {
                        isPressed -> MaterialTheme.colorScheme.primary
                        isBranchCollapsed -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    },
                animationSpec = CatbirdMotion.effectsFast(),
                label = "thread_rail_hairline_color",
            )
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier =
                    Modifier
                        .width(PostSpacing.AvatarTarget)
                        .weight(1f)
                        .heightIn(min = PostSpacing.AvatarTarget)
                        .clip(RoundedCornerShape(8.dp))
                        .semantics {
                            role = Role.Button
                            contentDescription = collapseActionLabel
                            stateDescription = if (isBranchCollapsed) "Collapsed" else "Expanded"
                        }.clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, color = MaterialTheme.colorScheme.primary),
                            role = Role.Button,
                            onClickLabel = collapseActionLabel,
                            onClick = onToggleCollapse,
                        ).testTag("thread_gutter_rail_$postUri"),
            ) {
                Box(
                    modifier =
                        Modifier
                            .padding(top = 4.dp)
                            .width(THREAD_RAIL_WIDTH)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(hairlineColor)
                            .testTag("thread_gutter_hairline_$postUri"),
                )
            }
        } else if (showChildLine && !isBranchCollapsed) {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier =
                    Modifier
                        .width(PostSpacing.AvatarTarget)
                        .weight(1f),
            ) {
                Box(
                    modifier =
                        Modifier
                            .padding(top = 4.dp)
                            .width(THREAD_RAIL_WIDTH)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                            .testTag("thread_gutter_hairline_$postUri"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootEngagementStatsRow(
    repostCount: Int,
    quoteCount: Int,
    likeCount: Int,
    onRepostedByClick: () -> Unit,
    onQuotesClick: () -> Unit,
    onLikedByClick: () -> Unit,
) {
    FlowRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("root_engagement_stats_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (repostCount > 0) {
            EngagementStat(
                count = repostCount,
                label = if (repostCount == 1) "Repost" else "Reposts",
                onClick = onRepostedByClick,
            )
        }
        if (quoteCount > 0) {
            EngagementStat(
                count = quoteCount,
                label = if (quoteCount == 1) "Quote" else "Quotes",
                onClick = onQuotesClick,
            )
        }
        if (likeCount > 0) {
            EngagementStat(
                count = likeCount,
                label = if (likeCount == 1) "Like" else "Likes",
                onClick = onLikedByClick,
            )
        }
    }
}

@Composable
private fun EngagementStat(
    count: Int,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .minimumInteractiveComponentSize()
                .testTag("engagement_stat_$label"),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "$count",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun TombstoneItem(
    kind: TombstoneKind,
    modifier: Modifier = Modifier,
) {
    val message =
        when (kind) {
            TombstoneKind.BLOCKED -> "Post blocked"
            TombstoneKind.NOT_FOUND -> "Post not found"
            TombstoneKind.DELETED -> "Post deleted"
            TombstoneKind.NO_UNAUTHENTICATED -> "Sign in to view post"
        }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun ReplyComposerPromptRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClick)
                    .minimumInteractiveComponentSize(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = CatbirdIcons.messageSquare,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.thread_mod_write_your_reply),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ShowOtherRepliesButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier =
                Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClick)
                    .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = stringResource(R.string.thread_mod_show_other_replies),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun ReadMoreRow(
    count: Int,
    depth: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val depthIndent = (depth.coerceIn(0, 6) * 12).dp
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = depthIndent + PostSpacing.TextStart, end = 16.dp, top = 6.dp, bottom = 10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier =
                Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClick)
                    .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = pluralStringResource(R.plurals.thread_mod_read_more_replies, count, count),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = accentTextColor(),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ReadMoreUpRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = PostSpacing.TextStart, end = 16.dp, top = 6.dp, bottom = 10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier =
                Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClick)
                    .minimumInteractiveComponentSize(),
        ) {
            Text(
                text = stringResource(R.string.thread_mod_read_previous_replies),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = accentTextColor(),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ThreadPostEmbed(
    postUri: String,
    embed: FeedEmbed?,
    mediaUi: ModerationUi?,
    caption: String,
    createdAt: String?,
    modifier: Modifier = Modifier,
    onPostClick: (String) -> Unit = {},
) {
    if (embed != null) {
        ModeratedPostContent(postUri, mediaUi) {
            PostEmbed(
                embed = embed,
                caption = caption,
                postUri = postUri,
                createdAt = createdAt,
                onQuotePostClick = onPostClick,
                modifier = modifier,
            )
        }
    }
}

internal fun decodePostRecord(post: AppBskyFeedDefsPostView): AppBskyFeedPost? {
    return try {
        threadPostJson.decodeFromJsonElement(AppBskyFeedPost.serializer(), post.record)
    } catch (e: Exception) {
        null
    }
}

internal fun formatRootTimestamp(record: AppBskyFeedPost?): String? = formatRootTimestampString(record?.createdAt?.value)

internal fun formatRootTimestampString(createdAt: String?): String? {
    if (createdAt.isNullOrBlank()) return null
    return try {
        val parsed = OffsetDateTime.parse(createdAt)
        parsed.format(rootTimestampFormatter)
    } catch (e: Exception) {
        null
    }
}

@Composable
internal fun CollapsedBranchBadgeRow(
    badge: ThreadDisplayItem.CollapsedBranchBadge,
    onExpandClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val depthIndent = (badge.depth.coerceAtMost(6) * 12).dp + PostSpacing.TextStart
    val hapticController = rememberHapticFeedbackController()
    val label = pluralStringResource(R.plurals.thread_mod_collapsed_replies, badge.collapsedCount, badge.collapsedCount)

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = depthIndent, end = PostSpacing.Margin, top = 2.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier =
                Modifier
                    .clip(CircleShape)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = label
                        stateDescription = "Collapsed"
                    }.clickable(
                        role = Role.Button,
                        onClickLabel = "Expand thread replies",
                        onClick = {
                            hapticController.performTap()
                            onExpandClick()
                        },
                    ).minimumInteractiveComponentSize()
                    .testTag("collapsed_branch_badge_${badge.rootUri}"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(
                    imageVector = Icons.Filled.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun AutomatedFunnelDisclosureRow(
    hiddenCount: Int,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label =
        if (isExpanded) {
            AutomatedFunnelLabelPolicy.threadDisclosureExpandedCopy(hiddenCount)
        } else {
            AutomatedFunnelLabelPolicy.threadDisclosureCopy(hiddenCount)
        }
    val stateLabel = if (isExpanded) "Expanded" else "Collapsed"

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .semantics(mergeDescendants = true) {
                        stateDescription = stateLabel
                    }.clickable(role = Role.Button, onClick = onToggle)
                    .minimumInteractiveComponentSize()
                    .testTag("automated_funnel_disclosure_row"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CollapsedCycleNoticeItem(
    collapsedCount: Int,
    modifier: Modifier = Modifier,
) {
    val body =
        if (collapsedCount <= 1) {
            "A self-referential parent post was collapsed so this thread can be viewed safely."
        } else {
            "$collapsedCount circular parent posts were collapsed so this thread can be viewed safely."
        }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.thread_mod_circular_reply_chain_collapsed),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun threadDisplayItemContentType(item: ThreadDisplayItem): String =
    when (item) {
        is ThreadDisplayItem.Post -> if (item.isAnchor) "root_post" else "thread_row"
        is ThreadDisplayItem.CollapsedBranchBadge -> "collapsed_badge"
        is ThreadDisplayItem.Tombstone -> "tombstone"
        is ThreadDisplayItem.ReplyComposerPrompt -> "composer_prompt"
        is ThreadDisplayItem.ShowOtherReplies -> "show_other_replies"
        is ThreadDisplayItem.AutomatedFunnelDisclosure -> "automated_funnel_disclosure"
        is ThreadDisplayItem.ReadMore -> "read_more"
        is ThreadDisplayItem.ReadMoreUp -> "read_more_up"
        is ThreadDisplayItem.CollapsedCycle -> "collapsed_cycle"
    }
