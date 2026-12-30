package blue.catbird.feature.composer

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddReaction
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiPlacement
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.services.posting.PublishStage
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.MediaOverlayIconButton
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PostComposerScreen(
    onClose: () -> Unit,
    onPosted: (String) -> Unit,
    replyToUri: String? = null,
    quoteUri: String? = null,
    viewModel: PostComposerViewModel = hiltViewModel(),
) {
    LocalPostComposerCompositionProbe.current?.let { probe ->
        SideEffect { probe(PostComposerCompositionProbe.SCREEN_ROOT) }
    }
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val feedback = rememberCatbirdFeedback()
    val snackbarHostState = remember { SnackbarHostState() }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    viewModel.flushPendingStatePersistence()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var showInteractionSettings by rememberSaveable { mutableStateOf(false) }
    var showBluemoji by rememberSaveable { mutableStateOf(false) }
    var showLanguageSheet by rememberSaveable { mutableStateOf(false) }
    var showSelfLabelSheet by rememberSaveable { mutableStateOf(false) }

    var editingAltTarget by rememberSaveable(stateSaver = AltTextTarget.Saver) { mutableStateOf(null) }
    var editingAltText by rememberSaveable { mutableStateOf("") }

    var showCancelPrompt by rememberSaveable { mutableStateOf(false) }
    var postToDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeVideoPostId by rememberSaveable { mutableStateOf<String?>(null) }

    ComposerVideoPlaybackGuard(
        viewModel = viewModel,
        activeVideoPostId = activeVideoPostId,
        onClearActiveVideo = { activeVideoPostId = null },
    )

    val addPhotoSticker = rememberPhotoSticker(viewModel)
    val cropImage = rememberCropImage(viewModel::onImageCropped, viewModel::reportCropFailure)

    val photoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickMultipleVisualMedia(10),
            onResult = viewModel::finishPhotoPicker,
        )

    var captionSheetPostId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCaptionLang by rememberSaveable { mutableStateOf<String?>(null) }
    val captionFileLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            val postId = captionSheetPostId
            val lang = pendingCaptionLang
            if (uri != null && postId != null && lang != null) {
                viewModel.addVideoCaption(postId, uri, lang, context.contentResolver)
            }
            pendingCaptionLang = null
        }

    val videoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) {
                viewModel.addVideo(uri, context.contentResolver)
            }
        }

    ComposerOpenGalleryEffect(
        viewModel = viewModel,
        onLaunchPhotoPicker = {
            photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
    )

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ComposerEvent.ShowToast -> {
                    snackbarHostState.showSnackbar(event.message)
                }
                is ComposerEvent.PostSuccess -> {
                    feedback.play(FeedbackMoment.POST_PUBLISHED, view = view)
                    onPosted(event.rootUri)
                }
                is ComposerEvent.CloseComposer -> {
                    onClose()
                }
            }
        }
    }

    var pendingDraftAction by remember { mutableStateOf<BluemojiDraftAction?>(null) }

    fun confirmDraftAction(
        label: String,
        action: () -> Unit,
        switching: Boolean = false,
    ) {
        if (viewModel.hasBluemojiNow()) {
            pendingDraftAction = BluemojiDraftAction(label, action, switching)
        } else {
            action()
        }
    }

    fun handleBackPress() {
        if (viewModel.requiresCloseConfirmationNow()) {
            showCancelPrompt = true
        } else {
            onClose()
        }
    }

    val predictiveProgress = remember { Animatable(0f) }
    val gestureReturnSpec = CatbirdMotion.spatialFast<Float>()

    ComposerBackHandlerHost(
        viewModel = viewModel,
        predictiveProgress = predictiveProgress,
        gestureReturnSpec = gestureReturnSpec,
        onShowCancelPrompt = { showCancelPrompt = true },
    )

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    val windowHeightDp = with(LocalDensity.current) { windowHeightPx.toDp() }
    // A compact-height window can have less than two control rows left above the IME.
    val inlineActions = isLandscape && windowHeightDp < 480.dp && WindowInsets.isImeVisible

    if (showCancelPrompt) {
        BackHandler { showCancelPrompt = false }
    }

    Scaffold(
        modifier =
            Modifier.graphicsLayer {
                val progress = predictiveProgress.value
                val scale = 1f - progress * 0.08f
                scaleX = scale
                scaleY = scale
                clip = progress > 0f
                if (clip) shape = RoundedCornerShape(20.dp * progress)
            },
        topBar = {
            if (!inlineActions) {
                ComposerTopBarHost(
                    viewModel = viewModel,
                    onRetrySaveDraft = { confirmDraftAction("Retry save", viewModel::retrySaveDraft) },
                    onClose = ::handleBackPress,
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {},
        contentWindowInsets =
            WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Top,
            ),
    ) { innerPadding ->
        val contextCards: @Composable () -> Unit = {
            ComposerContextCardsHost(
                viewModel = viewModel,
                onSaveDraftFromError = { confirmDraftAction("Save draft", viewModel::saveDraftFromError) },
            )
        }
        val mentionStrip: @Composable () -> Unit = {
            ComposerMentionStripHost(
                viewModel = viewModel,
                isLandscape = isLandscape,
            )
        }

        ComposerEditorPane(
            inlineActions = inlineActions,
            contextCards = contextCards,
            onClose = ::handleBackPress,
            trailingActions = {
                Box(Modifier.widthIn(max = 176.dp)) { mentionStrip() }
                val keyboard = LocalSoftwareKeyboardController.current
                IconButton(onClick = { keyboard?.hide() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.KeyboardHide, contentDescription = stringResource(R.string.composer_hide_keyboard))
                }
                ComposerInlinePublishButtonHost(viewModel = viewModel)
            },
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
        ) {
            ComposerPostList(
                viewModel = viewModel,
                isLandscape = isLandscape,
                activeVideoPostId = activeVideoPostId,
                onSetActiveVideoPostId = { activeVideoPostId = it },
                onRequestDeletePost = { postToDeleteId = it },
                onEditAlt = { target, initialAlt ->
                    editingAltTarget = target
                    if (initialAlt != null) editingAltText = initialAlt
                },
                onEditVideoCaptions = { postId ->
                    viewModel.clearCaptionError()
                    captionSheetPostId = postId
                },
                onCropImage = cropImage,
                onPhotoSticker = addPhotoSticker,
                modifier =
                    Modifier
                        .weight(1f)
                        .adaptiveContentWidth()
                        .imeNestedScroll(),
            )

            if (inlineActions) return@ComposerEditorPane
            mentionStrip()
            // Footer docked directly above soft keyboard
            ComposerFooterHost(
                viewModel = viewModel,
                isLandscape = isLandscape,
                onOpenPhotos = {
                    viewModel.beginPhotoPicker()
                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onOpenVideo = {
                    videoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                },
                onOpenBluemoji = { showBluemoji = true },
                onOpenInteractionSettings = { showInteractionSettings = true },
                onOpenLanguages = { showLanguageSheet = true },
                onOpenLabels = { showSelfLabelSheet = true },
                modifier = Modifier.navigationBarsPadding(),
            )
        }
    }

    ComposerOverlaysHost(
        viewModel = viewModel,
        captionSheetPostId = captionSheetPostId,
        onDismissCaptionSheet = { captionSheetPostId = null },
        onPickCaptionFile = { lang ->
            pendingCaptionLang = lang
            // Providers label .vtt inconsistently (text/vtt, text/plain, octet-stream);
            // the view model checks the name, type and WEBVTT header.
            captionFileLauncher.launch(arrayOf("*/*"))
        },
        editingAltTarget = editingAltTarget,
        editingAltText = editingAltText,
        onDismissAltTarget = { editingAltTarget = null },
        pendingDraftAction = pendingDraftAction,
        onClearPendingDraftAction = { pendingDraftAction = null },
        showCancelPrompt = showCancelPrompt,
        onDismissCancelPrompt = { showCancelPrompt = false },
        onClose = onClose,
        confirmDraftAction = ::confirmDraftAction,
        showBluemoji = showBluemoji,
        onDismissBluemoji = { showBluemoji = false },
        postToDeleteId = postToDeleteId,
        onDismissPostToDelete = { postToDeleteId = null },
        showInteractionSettings = showInteractionSettings,
        onDismissInteractionSettings = { showInteractionSettings = false },
        showLanguageSheet = showLanguageSheet,
        onDismissLanguageSheet = { showLanguageSheet = false },
        showSelfLabelSheet = showSelfLabelSheet,
        onDismissSelfLabelSheet = { showSelfLabelSheet = false },
    )
}

internal fun composerPostButtonLabel(uiState: ComposerUiState): String {
    val stage = uiState.publishStage
    return when {
        uiState.isPosting && stage != null ->
            when (stage) {
                PublishStage.PROCESSING -> "Processing..."
                PublishStage.UPLOADING_IMAGES -> "Uploading..."
                PublishStage.UPLOADING_THUMB -> "Uploading..."
                PublishStage.POSTING -> "Posting..."
            }
        uiState.publishQueued -> "Queued..."
        uiState.isPosting -> "Posting..."
        uiState.isReplying -> "Reply"
        uiState.threadState.isThread -> "Post All"
        else -> "Post"
    }
}

@Composable
private fun ComposerEditorPane(
    inlineActions: Boolean,
    contextCards: @Composable () -> Unit,
    onClose: () -> Unit,
    trailingActions: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    editor: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier = if (inlineActions) modifier.padding(horizontal = 8.dp) else modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (inlineActions) {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
            Column(Modifier.widthIn(max = 176.dp).verticalScroll(rememberScrollState())) { contextCards() }
        }
        // Keep the text field in the same composition slot as the keyboard opens and closes.
        Column(Modifier.weight(1f)) {
            if (!inlineActions) contextCards()
            editor()
        }
        if (inlineActions) trailingActions()
    }
}

@Composable
internal fun PublishButton(
    postLabel: String,
    canPost: Boolean,
    isPosting: Boolean,
    onPost: () -> Unit,
    grouped: Boolean = false,
) {
    Button(
        onClick = onPost,
        modifier = Modifier.heightIn(min = 48.dp),
        enabled = canPost && !isPosting,
        shape =
            if (!grouped) {
                CircleShape
            } else {
                RoundedCornerShape(topStart = 7.dp, bottomStart = 7.dp, topEnd = 24.dp, bottomEnd = 24.dp)
            },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (isPosting) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp).semantics { contentDescription = postLabel },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                strokeWidth = 2.dp,
            )
        } else {
            Text(text = postLabel, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComposerTopBar(
    title: String,
    postLabel: String,
    canPost: Boolean,
    isPosting: Boolean,
    onClose: () -> Unit,
    onDrafts: (() -> Unit)?,
    onPost: () -> Unit,
    draftSaveStatus: DraftSaveStatus = DraftSaveStatus.Idle,
    onRetrySaveDraft: (() -> Unit)? = null,
) {
    LocalPostComposerCompositionProbe.current?.let { probe ->
        SideEffect { probe(PostComposerCompositionProbe.TOP_BAR) }
    }
    val scheme = MaterialTheme.colorScheme
    Layout(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(scheme.surface)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        content = {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onDrafts != null) {
                    FilledTonalIconButton(
                        onClick = onDrafts,
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 7.dp, bottomEnd = 7.dp),
                        colors =
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = scheme.tertiaryContainer,
                                contentColor = scheme.onTertiaryContainer,
                            ),
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Drafts", modifier = Modifier.size(20.dp))
                    }
                }
                PublishButton(postLabel, canPost, isPosting, onPost, grouped = onDrafts != null)
            }
            Text(
                text = title,
                style = expressiveTopAppBarTitleStyle(),
                modifier = Modifier.semantics { heading() },
            )
            Box {
                if (onDrafts != null) {
                    when (draftSaveStatus) {
                        is DraftSaveStatus.Saving -> {
                            Text(
                                text = stringResource(R.string.live_saving),
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        is DraftSaveStatus.Saved -> {
                            Text(
                                text = stringResource(R.string.bookmarks_short_title),
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        is DraftSaveStatus.Error -> {
                            if (!draftSaveStatus.isLimitReached && onRetrySaveDraft != null) {
                                TextButton(
                                    onClick = onRetrySaveDraft,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.composer_retry_save),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.error,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        DraftSaveStatus.Idle -> {}
                    }
                }
            }
        },
        measurePolicy = composerTopBarMeasurePolicy,
    )
}

private val composerTopBarMeasurePolicy =
    MeasurePolicy { (close, actions, heading, status), constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val navigation = close.measure(loose)
        val buttons = actions.measure(loose.copy(maxWidth = (width - navigation.width - gap).coerceAtLeast(0)))
        // Keep the controls together. If the title needs more space, give it its own
        // line as in a medium app bar. Autosave must never displace the title.
        val label = heading.measure(loose.copy(maxWidth = (width - gap).coerceAtLeast(0)))
        val inlineSpace = width - navigation.width - buttons.width - 2 * gap
        val stacked = label.width > inlineSpace
        val lineWidth = if (stacked) width - gap else inlineSpace
        val save = status.measure(loose.copy(maxWidth = lineWidth.coerceAtLeast(0)))
        val wrapSave = save.width > 0 && label.width + gap + save.width > lineWidth
        val titleHeight = if (wrapSave) label.height + save.height else maxOf(label.height, save.height)
        val controlsHeight = maxOf(56.dp.roundToPx(), navigation.height, buttons.height)
        val height = if (stacked) controlsHeight + gap + titleHeight else maxOf(controlsHeight, titleHeight)
        layout(width, height) {
            val rowHeight = if (stacked) controlsHeight else height
            navigation.placeRelative(0, (rowHeight - navigation.height) / 2)
            buttons.placeRelative(width - buttons.width, (rowHeight - buttons.height) / 2)
            val start = if (stacked) gap else navigation.width + gap
            val top = if (stacked) controlsHeight + gap else (height - titleHeight) / 2
            if (wrapSave) {
                label.placeRelative(start, top)
                save.placeRelative(start, top + label.height)
            } else {
                label.placeRelative(start, top + (titleHeight - label.height) / 2)
                save.placeRelative(start + lineWidth - save.width, top + (titleHeight - save.height) / 2)
            }
        }
    }

@Composable
internal fun ComposerPostCard(
    post: ComposerPostDraft,
    userAvatarUrl: String? = null,
    userHandle: String? = null,
    isActive: Boolean,
    isThread: Boolean,
    onFocus: () -> Unit,
    onTextChange: (String, Int, Int) -> Unit,
    onRemoveSticker: () -> Unit,
    onRemoveBluemoji: (BluemojiPlacement) -> Unit = {},
    onRemovePost: () -> Unit,
    onRemoveImage: (String) -> Unit,
    onEditAlt: (String, String) -> Unit,
    onMoveImage: ((String, Int) -> Unit)? = null,
    onEditVideoAlt: (String) -> Unit,
    onEditVideoCaptions: () -> Unit,
    onEditGifAlt: (String) -> Unit,
    onCropImage: (CropTarget) -> Unit,
    onPhotoSticker: ((CropTarget) -> Unit)? = null,
    onRetryPhoto: (String) -> Unit = {},
    onRemoveVideo: () -> Unit,
    onRemoveGif: () -> Unit,
    onChangeLinkText: ((ComposerPostDraft) -> Unit)? = null,
    onRemoveLink: (String) -> Unit,
    onRemoveQuote: () -> Unit,
    modifier: Modifier = Modifier,
    isLandscape: Boolean = false,
    requireAltText: Boolean = false,
    resolvedLink: ResolvedLink.External? = null,
    isLinkLoading: Boolean = false,
    resolvedQuote: ComposerQuotePreview? = null,
    isQuoteLoading: Boolean = false,
    pendingCursorSelection: CursorSelectionRequest? = null,
    onConsumeCursorSelection: (Long) -> Unit = {},
    isVideoPlaybackActive: Boolean = false,
    onToggleVideoPlayback: () -> Unit = {},
    onStopVideoPlayback: () -> Unit = {},
) {
    if (!isActive) {
        LocalPostComposerCompositionProbe.current?.let { probe ->
            SideEffect { probe(PostComposerCompositionProbe.INACTIVE_POST_CARD) }
        }
    }
    val avatarSize = if (isLandscape) 32.dp else 44.dp
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .alpha(if (isActive || post.linkUrl != null || post.images.any { it.importSource != null }) 1f else 0.5f)
                .clickable(enabled = !isActive, onClick = onFocus)
                .padding(horizontal = if (isLandscape) 12.dp else 16.dp, vertical = if (isLandscape) 6.dp else 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 10.dp),
            ) {
                AvatarImage(
                    avatarUrl = userAvatarUrl,
                    displayName = userHandle,
                    size = avatarSize,
                    contentDescription = "Avatar",
                    modifier = Modifier.size(avatarSize),
                )
                if (isThread) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier =
                            Modifier
                                .width(2.dp)
                                .height(48.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape,
                                ),
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                var textFieldValue by rememberSaveable(post.id, stateSaver = TextFieldValue.Saver) {
                    mutableStateOf(TextFieldValue(text = post.text, selection = TextRange(post.text.length)))
                }

                LaunchedEffect(post.text, pendingCursorSelection) {
                    val requestedCursor = pendingCursorSelection?.cursorPosition?.coerceIn(0, post.text.length)
                    if (post.text != textFieldValue.text || requestedCursor != null) {
                        textFieldValue =
                            textFieldValue.copy(
                                text = post.text,
                                selection = TextRange(requestedCursor ?: post.text.length),
                            )
                        if (pendingCursorSelection != null) {
                            onConsumeCursorSelection(pendingCursorSelection.nonce)
                        }
                    }
                }

                TextField(
                    value = textFieldValue,
                    onValueChange = { newTfv ->
                        textFieldValue = newTfv
                        onTextChange(newTfv.text, newTfv.selection.start, newTfv.selection.end)
                    },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.composer_what_s_up),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    },
                    minLines = if (isLandscape) 1 else 3,
                    colors =
                        TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .onFocusChanged { if (it.isFocused && !isActive) onFocus() }
                            .testTag("composer_input"),
                )
            }

            if (isThread && isActive) {
                IconButton(onClick = onRemovePost) {
                    Icon(Icons.Default.Close, contentDescription = "Remove post")
                }
            }
        }

        if (post.hasBluemoji) {
            BluemojiDraftPreview(
                post = post,
                onRemoveSticker = onRemoveSticker,
                onRemoveBluemoji = onRemoveBluemoji,
            )
        }

        // Keep recovery visible even when the failed item is at the end of a long gallery.
        post.images.forEachIndexed { index, image ->
            if (image.importSource != null) {
                PhotoImportNotice(
                    position = index + 1,
                    loading = image.importing,
                    onRetry = { onRetryPhoto(image.id) },
                    onRemove = { onRemoveImage(image.id) },
                )
            }
        }
        if (post.images.any { it.importSource == null }) {
            Spacer(modifier = Modifier.height(8.dp))
            val photoScroll = rememberLazyListState()
            val movePhoto = rememberPhotoMover(post, photoScroll, onMoveImage)
            LazyRow(
                state = photoScroll,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(post.images, key = { _, image -> image.id }) { position, img ->
                    if (img.importSource != null) return@itemsIndexed
                    ComposerPhotoFrame(
                        post = post,
                        position = position,
                        onMove = movePhoto,
                        actions = {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AltBadgeChip(
                                    altText = img.altText,
                                    requireAltText = requireAltText,
                                    onClick = { onEditAlt(img.id, img.altText) },
                                    actionLabel =
                                        stringResource(
                                            if (img.altText.isBlank()) R.string.photo_description_add else R.string.photo_description_edit,
                                            position + 1,
                                            post.images.size,
                                        ),
                                )
                                IconButton(
                                    onClick = { onCropImage(CropTarget(post.id, img.id, img.uri)) },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Crop,
                                        contentDescription = "Crop",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                if (onPhotoSticker != null) {
                                    IconButton(
                                        onClick = { onPhotoSticker(CropTarget(post.id, img.id, img.uri)) },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.AddReaction,
                                            contentDescription = "Add sticker to photo ${position + 1}",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onRemoveImage(img.id) },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Remove",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        },
                    ) {
                        AsyncImage(
                            model = img.uri,
                            contentDescription = img.altText,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        // Video preview
        post.video?.let { vid ->
            Spacer(modifier = Modifier.height(8.dp))
            ComposerVideoPreviewCard(
                video = vid,
                requireAltText = requireAltText,
                isPlaybackActive = isVideoPlaybackActive,
                onTogglePlayback = onToggleVideoPlayback,
                onStopPlayback = onStopVideoPlayback,
                onEditAlt = onEditVideoAlt,
                onEditCaptions = onEditVideoCaptions,
                onRemove = onRemoveVideo,
            )
        }

        // GIF preview
        post.gif?.let { gif ->
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(16.dp)),
            ) {
                AsyncImage(
                    model = gif.previewUrl,
                    contentDescription = gif.alt.ifBlank { gif.title },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                MediaOverlayIconButton(
                    onClick = onRemoveGif,
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove GIF",
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                )
                AltBadgeChip(
                    altText = gif.alt,
                    requireAltText = requireAltText,
                    onClick = { onEditGifAlt(gif.alt) },
                    modifier =
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            .testTag("gif_alt_badge"),
                )
            }
        }

        // Rich OpenGraph link preview card
        post.linkUrl?.let { url ->
            Spacer(modifier = Modifier.height(8.dp))
            ComposerLinkPreviewCard(
                url = url,
                resolvedLink = resolvedLink,
                isLoading = isLinkLoading,
                onRemoveLink = { onRemoveLink(url) },
                linkPost = post,
                onChangeLinkText = onChangeLinkText,
            )
        }

        // Quote preview card
        post.quoteUri?.let { uri ->
            Spacer(modifier = Modifier.height(8.dp))
            ComposerQuotePreviewCard(
                quoteUri = uri,
                preview = resolvedQuote,
                isLoading = isQuoteLoading,
                onRemoveQuote = onRemoveQuote,
            )
        }
    }
}

@Composable
internal fun MentionSuggestionsStrip(
    suggestions: List<TypeaheadProfile>,
    isLoading: Boolean,
    isLandscape: Boolean,
    onSelectMention: (TypeaheadProfile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val profilesByDid = remember(suggestions) { suggestions.associateBy { it.did } }
    val mentionSuggestions =
        remember(suggestions) {
            suggestions.map {
                blue.catbird.ui.components.MentionSuggestion(
                    did = it.did,
                    handle = it.handle,
                    displayName = it.displayName,
                    avatarUrl = it.avatarUrl,
                    isLocalMember = false,
                )
            }
        }
    blue.catbird.ui.components.MentionSuggestionsStrip(
        suggestions = mentionSuggestions,
        isLoading = isLoading,
        onSelectMention = { selected ->
            profilesByDid[selected.did]?.let(onSelectMention)
        },
        modifier = modifier,
        showLocalBadge = false,
        isLandscape = isLandscape,
        maxHeight = 168.dp,
        maxItems = 6,
        testTagPrefix = "mention_suggestions_strip",
    )
}

@Composable
internal fun ComposerQuotePreviewCard(
    quoteUri: String,
    preview: ComposerQuotePreview?,
    onRemoveQuote: () -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("composer_quote_preview"),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (preview != null && preview.authorHandle.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarImage(
                            avatarUrl = preview.authorAvatarUrl,
                            displayName = preview.authorDisplayName ?: preview.authorHandle,
                            size = 22.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        if (!preview.authorDisplayName.isNullOrBlank()) {
                            Text(
                                text = preview.authorDisplayName,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = "@${preview.authorHandle}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (preview.text.isNotBlank()) {
                        Text(
                            text = preview.text,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                } else if (isLoading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 4.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = stringResource(R.string.composer_loading_quoted_post),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.composer_quoted_post),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = quoteUri,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            IconButton(onClick = onRemoveQuote) {
                Icon(Icons.Default.Close, contentDescription = "Remove quote")
            }
        }
    }
}

@Composable
internal fun AltBadgeChip(
    altText: String,
    requireAltText: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
) {
    val hasAlt = altText.isNotBlank()
    val containerColor =
        when {
            hasAlt -> MaterialTheme.colorScheme.primaryContainer
            requireAltText -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surfaceContainer
        }
    val contentColor =
        when {
            hasAlt -> MaterialTheme.colorScheme.onPrimaryContainer
            requireAltText -> MaterialTheme.colorScheme.onErrorContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    Box(
        modifier =
            modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = actionLabel ?: if (hasAlt) "Edit alt text: $altText" else "Add alt text",
                    onClick = onClick,
                ).minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = RoundedCornerShape(8.dp), color = containerColor, contentColor = contentColor) {
            Text(
                text = if (hasAlt) stringResource(R.string.composer_alt) else stringResource(R.string.composer_alt_2),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
internal fun ComposerLinkPreviewCard(
    url: String,
    resolvedLink: ResolvedLink.External?,
    isLoading: Boolean,
    onRemoveLink: () -> Unit,
    linkPost: ComposerPostDraft,
    onChangeLinkText: ((ComposerPostDraft) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val displayHost =
        remember(url) {
            runCatching { url.toUri().host?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { url }
        }
    val hasRichMetadata =
        resolvedLink != null &&
            (resolvedLink.title.isNotBlank() || resolvedLink.description.isNotBlank() || !resolvedLink.thumbUrl.isNullOrBlank())

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("composer_link_preview"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val thumbUrl = resolvedLink?.thumbUrl?.takeIf { it.isNotBlank() }
            if (thumbUrl != null) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(148.dp),
                ) {
                    AsyncImage(
                        model = thumbUrl,
                        contentDescription = resolvedLink.title.ifBlank { displayHost },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    MediaOverlayIconButton(
                        onClick = onRemoveLink,
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.link_remove_preview),
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp),
                    )
                }
            }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 10.dp, bottom = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayHost,
                        style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when {
                        hasRichMetadata && resolvedLink != null -> {
                            val title = resolvedLink.title
                            val desc = resolvedLink.description
                            if (title.isNotBlank()) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            if (desc.isNotBlank()) {
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }

                        isLoading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = stringResource(R.string.link_preview_loading),
                                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        else -> {
                            Text(
                                text = url,
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }

                if (resolvedLink?.thumbUrl.isNullOrBlank()) {
                    IconButton(onClick = onRemoveLink, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.link_remove_preview))
                    }
                }
            }
            LinkCaptionAction(linkPost, resolvedLink, isLoading, onChangeLinkText)
        }
    }
}

@Composable
private fun LinkCaptionAction(
    linkPost: ComposerPostDraft,
    resolvedLink: ResolvedLink.External?,
    isLoading: Boolean,
    onChangeLinkText: ((ComposerPostDraft) -> Unit)?,
) {
    val show = linkPost.cardOnlyLink
    if (!isLoading && linkPost.needsLinkRecovery(resolvedLink)) {
        Text(
            text = stringResource(R.string.link_card_recovery),
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
            modifier = Modifier.padding(horizontal = 14.dp),
        )
    }
    TextButton(
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp).heightIn(min = 48.dp),
        enabled = onChangeLinkText != null && linkPost.linkTextEdit(resolvedLink) != null,
        onClick = { onChangeLinkText?.invoke(linkPost) },
    ) {
        Text(stringResource(if (show) R.string.link_show_url else R.string.link_hide_url))
    }
}
