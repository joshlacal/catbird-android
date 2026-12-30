package blue.catbird.feature.composer

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.feature.composer.state.ComposerAction
import kotlinx.coroutines.CancellationException

@Composable
internal fun ComposerVideoPlaybackGuard(
    viewModel: PostComposerViewModel,
    activeVideoPostId: String?,
    onClearActiveVideo: () -> Unit,
) {
    val guard by viewModel.videoGuardState.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.toVideoGuardState(),
    )
    LaunchedEffect(guard.isPosting, guard.videoPostIds, activeVideoPostId) {
        if (guard.isPosting) {
            onClearActiveVideo()
        } else if (activeVideoPostId != null && activeVideoPostId !in guard.videoPostIds) {
            onClearActiveVideo()
        }
    }
}

@Composable
internal fun ComposerOpenGalleryEffect(
    viewModel: PostComposerViewModel,
    onLaunchPhotoPicker: () -> Unit,
) {
    val openGallery by viewModel.openGalleryOnStart.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.openGalleryOnStart,
    )
    LaunchedEffect(openGallery) {
        if (openGallery) {
            viewModel.beginPhotoPicker()
            onLaunchPhotoPicker()
        }
    }
}

@Composable
internal fun ComposerBackHandlerHost(
    viewModel: PostComposerViewModel,
    predictiveProgress: Animatable<Float, *>,
    gestureReturnSpec: AnimationSpec<Float>,
    onShowCancelPrompt: () -> Unit,
) {
    val requiresConfirmation by viewModel.requiresCloseConfirmation.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.requiresCloseConfirmation(),
    )
    PredictiveBackHandler(enabled = requiresConfirmation) { progress ->
        try {
            progress.collect { backEvent ->
                predictiveProgress.snapTo(backEvent.progress)
            }
            predictiveProgress.animateTo(0f, gestureReturnSpec)
            onShowCancelPrompt()
        } catch (_: CancellationException) {
            predictiveProgress.animateTo(0f, gestureReturnSpec)
        }
    }
}

@Composable
internal fun ComposerTopBarHost(
    viewModel: PostComposerViewModel,
    onRetrySaveDraft: () -> Unit,
    onClose: () -> Unit,
) {
    val topBar by viewModel.topBarState.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.toTopBarState(),
    )
    ComposerTopBar(
        title = topBar.title,
        postLabel = topBar.postLabel,
        canPost = topBar.canPost,
        isPosting = topBar.isPosting,
        draftSaveStatus = topBar.draftSaveStatus,
        onRetrySaveDraft = onRetrySaveDraft,
        onClose = onClose,
        onDrafts = if (topBar.showDraftsButton) viewModel::openDrafts else null,
        onPost = viewModel::publish,
    )
}

@Composable
internal fun ComposerInlinePublishButtonHost(viewModel: PostComposerViewModel) {
    val topBar by viewModel.topBarState.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.toTopBarState(),
    )
    PublishButton(topBar.postLabel, topBar.canPost, topBar.isPosting, viewModel::publish)
}

@Composable
internal fun ComposerMentionStripHost(
    viewModel: PostComposerViewModel,
    isLandscape: Boolean,
) {
    val mention by viewModel.mentionState.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.toMentionState(),
    )
    if (mention.suggestions.isNotEmpty() || mention.queryActive) {
        MentionSuggestionsStrip(
            suggestions = mention.suggestions,
            isLoading = mention.queryActive,
            isLandscape = isLandscape,
            onSelectMention = { profile -> viewModel.acceptMention(profile.handle) },
        )
    }
}

@Composable
internal fun ComposerPostList(
    viewModel: PostComposerViewModel,
    isLandscape: Boolean,
    activeVideoPostId: String?,
    onSetActiveVideoPostId: (String?) -> Unit,
    onRequestDeletePost: (String) -> Unit,
    onEditAlt: (AltTextTarget, String?) -> Unit,
    onEditVideoCaptions: (String) -> Unit,
    onCropImage: (CropTarget) -> Unit,
    onPhotoSticker: (CropTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val postIds by viewModel.postIds.collectAsStateWithLifecycle()
    LazyColumn(modifier = modifier) {
        items(postIds, key = { it }) { postId ->
            ComposerPostCardSlot(
                postId = postId,
                viewModel = viewModel,
                isLandscape = isLandscape,
                isVideoPlaybackActive = activeVideoPostId == postId,
                onToggleVideoPlayback = {
                    onSetActiveVideoPostId(if (activeVideoPostId == postId) null else postId)
                },
                onStopVideoPlayback = {
                    if (activeVideoPostId == postId) onSetActiveVideoPostId(null)
                },
                onRequestDeletePost = onRequestDeletePost,
                onEditAlt = onEditAlt,
                onEditVideoCaptions = onEditVideoCaptions,
                onCropImage = onCropImage,
                onPhotoSticker = onPhotoSticker,
            )
        }
    }
}

@Composable
private fun ComposerPostCardSlot(
    postId: String,
    viewModel: PostComposerViewModel,
    isLandscape: Boolean,
    isVideoPlaybackActive: Boolean,
    onToggleVideoPlayback: () -> Unit,
    onStopVideoPlayback: () -> Unit,
    onRequestDeletePost: (String) -> Unit,
    onEditAlt: (AltTextTarget, String?) -> Unit,
    onEditVideoCaptions: (String) -> Unit,
    onCropImage: (CropTarget) -> Unit,
    onPhotoSticker: (CropTarget) -> Unit,
) {
    val cardStateFlow = remember(viewModel, postId) { viewModel.observePostCardState(postId) }
    val cardState by cardStateFlow.collectAsStateWithLifecycle(
        initialValue = viewModel.currentPostCardState(postId),
    )
    val state = cardState ?: return
    val post = state.post
    ComposerPostCard(
        post = post,
        userAvatarUrl = state.userAvatarUrl,
        userHandle = state.userHandle,
        isActive = state.isActive,
        isThread = state.isThread,
        isLandscape = isLandscape,
        requireAltText = state.requireAltText,
        resolvedLink = state.resolvedLink,
        isLinkLoading = state.isLinkLoading,
        resolvedQuote = state.resolvedQuote,
        isQuoteLoading = state.isQuoteLoading,
        pendingCursorSelection = state.pendingCursorSelection,
        onConsumeCursorSelection = viewModel::consumeCursorSelection,
        onFocus = { viewModel.dispatch(ComposerAction.FocusPost(post.id)) },
        onTextChange = { text, start, end -> viewModel.onTextChanged(post.id, text, end, start) },
        onRemoveSticker = { viewModel.dispatch(ComposerAction.SetSticker(post.id, null)) },
        onRemoveBluemoji = { placement -> viewModel.removeBluemoji(post.id, placement) },
        onRemovePost = {
            if (!post.isEmpty) {
                onRequestDeletePost(post.id)
            } else {
                viewModel.dispatch(ComposerAction.RemovePost(post.id))
            }
        },
        onRemoveImage = { imgId -> viewModel.dispatch(ComposerAction.RemoveImage(post.id, imgId)) },
        onEditAlt = { imgId, _ -> onEditAlt(AltTextTarget.Image(post.id, imgId), null) },
        onMoveImage =
            if (state.isPosting) {
                null
            } else {
                { id, offset -> viewModel.dispatch(ComposerAction.MoveImage(post.id, id, offset)) }
            },
        onEditVideoAlt = { alt -> onEditAlt(AltTextTarget.Video(post.id), alt) },
        onEditVideoCaptions = { onEditVideoCaptions(post.id) },
        onEditGifAlt = { alt -> onEditAlt(AltTextTarget.Gif(post.id), alt) },
        onCropImage = onCropImage,
        onPhotoSticker = onPhotoSticker,
        onRetryPhoto = { viewModel.retryPhoto(post.id, it) },
        isVideoPlaybackActive = isVideoPlaybackActive,
        onToggleVideoPlayback = onToggleVideoPlayback,
        onStopVideoPlayback = onStopVideoPlayback,
        onRemoveVideo = {
            onStopVideoPlayback()
            viewModel.removeVideo(post.id)
        },
        onRemoveGif = { viewModel.dispatch(ComposerAction.RemoveGif(post.id)) },
        onChangeLinkText = if (state.isPosting || state.publishQueued) null else viewModel::changeLinkText,
        onRemoveLink = { url -> viewModel.dispatch(ComposerAction.DismissLink(post.id, url)) },
        onRemoveQuote = { viewModel.dispatch(ComposerAction.RemoveQuote(post.id)) },
    )
}

@Composable
internal fun ComposerFooterHost(
    viewModel: PostComposerViewModel,
    isLandscape: Boolean,
    onOpenPhotos: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenBluemoji: () -> Unit,
    onOpenInteractionSettings: () -> Unit,
    onOpenLanguages: () -> Unit,
    onOpenLabels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val footer by viewModel.footerState.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.toFooterState(),
    )
    ComposerFooter(
        activePost = footer.activePostMeta,
        threadState = footer.threadStateMeta,
        requireAltText = footer.requireAltText,
        suggestedLanguage = footer.suggestedLanguage,
        isLandscape = isLandscape,
        onPublish = null,
        canPost = footer.canPost,
        isPosting = footer.isPosting,
        postButtonText = footer.postButtonText,
        onAddPost = { viewModel.dispatch(ComposerAction.AddPost) },
        onOpenPhotos = onOpenPhotos,
        onOpenVideo = onOpenVideo,
        onOpenGif = viewModel::openGifPicker,
        onOpenBluemoji = onOpenBluemoji,
        onOpenInteractionSettings = onOpenInteractionSettings,
        onOpenLanguages = onOpenLanguages,
        onOpenLabels = onOpenLabels,
        onAcceptLanguage = viewModel::acceptSuggestedLanguage,
        onDismissLanguage = viewModel::dismissSuggestedLanguage,
        charCountFlow = viewModel.activeCharCount,
        modifier = modifier,
    )
}
