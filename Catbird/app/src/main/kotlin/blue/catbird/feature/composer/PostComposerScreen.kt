package blue.catbird.feature.composer

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.composer.drafts.DraftsSheet
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.services.posting.PublishStage
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

private sealed interface AltTextTarget {
    val postId: String
    val label: String

    data class Image(
        override val postId: String,
        val imageId: String,
    ) : AltTextTarget {
        override val label: String = "Describe this image"
    }

    data class Video(
        override val postId: String,
    ) : AltTextTarget {
        override val label: String = "Describe this video"
    }

    data class Gif(
        override val postId: String,
    ) : AltTextTarget {
        override val label: String = "Describe this GIF"
    }

    companion object {
        val Saver =
            listSaver<AltTextTarget?, String>(
                save = { target ->
                    when (target) {
                        null -> emptyList()
                        is Image -> listOf("image", target.postId, target.imageId)
                        is Video -> listOf("video", target.postId)
                        is Gif -> listOf("gif", target.postId)
                    }
                },
                restore = { list ->
                    when (list.firstOrNull()) {
                        "image" -> if (list.size >= 3) Image(list[1], list[2]) else null
                        "video" -> if (list.size >= 2) Video(list[1]) else null
                        "gif" -> if (list.size >= 2) Gif(list[1]) else null
                        else -> null
                    }
                },
            )
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PostComposerScreen(
    onClose: () -> Unit,
    onPosted: (String) -> Unit,
    replyToUri: String? = null,
    quoteUri: String? = null,
    viewModel: PostComposerViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val feedback = rememberCatbirdFeedback()
    val snackbarHostState = remember { SnackbarHostState() }

    var showInteractionSettings by rememberSaveable { mutableStateOf(false) }
    var showLanguageSheet by rememberSaveable { mutableStateOf(false) }
    var showSelfLabelSheet by rememberSaveable { mutableStateOf(false) }

    var editingAltTarget by rememberSaveable(stateSaver = AltTextTarget.Saver) { mutableStateOf(null) }
    var editingAltText by rememberSaveable { mutableStateOf("") }
    var croppingImageId by rememberSaveable { mutableStateOf<String?>(null) }

    var showCancelPrompt by rememberSaveable { mutableStateOf(false) }
    var postToDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

    val cropLauncher =
        rememberLauncherForActivityResult(
            contract = CropImageContract(),
        ) { croppedUri ->
            val imgId = croppingImageId
            if (croppedUri != null && imgId != null) {
                viewModel.onImageCropped(imgId, croppedUri)
            }
            croppingImageId = null
        }

    val photoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickMultipleVisualMedia(10),
        ) { uris ->
            if (uris.isNotEmpty()) {
                viewModel.addImages(uris, context.contentResolver)
            }
        }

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

    LaunchedEffect(uiState.openGalleryOnStart) {
        if (uiState.openGalleryOnStart) {
            photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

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

    fun handleBackPress() {
        val hasContent = uiState.threadState.posts.any { !it.isEmpty }
        if (hasContent && uiState.threadState.isDirty) {
            showCancelPrompt = true
        } else {
            onClose()
        }
    }

    val hasContent = uiState.threadState.posts.any { !it.isEmpty }
    val isDirty = uiState.threadState.isDirty
    val requiresConfirmation = hasContent && isDirty

    val predictiveProgress = remember { Animatable(0f) }

    PredictiveBackHandler(enabled = requiresConfirmation) { progress ->
        try {
            progress.collect { backEvent ->
                predictiveProgress.snapTo(backEvent.progress)
            }
            predictiveProgress.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 600f))
            showCancelPrompt = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            predictiveProgress.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 600f))
        }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val stage = uiState.publishStage
    val postButtonText =
        when {
            stage != null ->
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
            ComposerTopBar(
                title =
                    when {
                        uiState.isReplying -> "Reply"
                        uiState.isQuoting -> "Quote"
                        uiState.threadState.isThread -> "Thread"
                        else -> "New Post"
                    },
                postLabel = postButtonText,
                canPost = uiState.canPost,
                isPosting = uiState.isPosting,
                draftSaveStatus = uiState.draftSaveStatus,
                onRetrySaveDraft = viewModel::retrySaveDraft,
                onClose = ::handleBackPress,
                onDrafts = if (uiState.isReplying) null else viewModel::openDrafts,
                onPost = viewModel::publish,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {},
        contentWindowInsets =
            WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Top,
            ),
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
        ) {
            uiState.error?.let { errorMessage ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("composer_error_banner"),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = errorMessage,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (uiState.canPost) {
                                FilledTonalButton(
                                    onClick = viewModel::publish,
                                    enabled = !uiState.isPosting,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text("Try Again", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (uiState.canQueueOffline && uiState.canPost) {
                                Button(
                                    onClick = viewModel::queuePostOffline,
                                    enabled = !uiState.isPosting,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text("Queue Offline", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (!uiState.isReplying && uiState.threadState.posts.any { !it.isEmpty }) {
                                OutlinedButton(
                                    onClick = viewModel::saveDraftFromError,
                                    enabled = !uiState.isSavingDraft && !uiState.isPosting,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text("Save Draft")
                                }
                            }
                            TextButton(
                                onClick = viewModel::dismissError,
                                shape = CircleShape,
                            ) {
                                Text(
                                    text = "Dismiss",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }
            }

            if (uiState.targetFetchFailed) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("composer_target_error_card"),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = uiState.targetFetchError ?: "Couldn't load the original post.",
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilledTonalButton(
                                onClick = viewModel::retryTargetFetch,
                                enabled = !uiState.isLoadingTarget,
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Try Again", fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = viewModel::detachUnavailableTarget,
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Post as New Post")
                            }
                        }
                    }
                }
            }

            if (uiState.autosaveDisabledForLimit) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Draft limit reached. Autosave paused.",
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = viewModel::openDrafts) {
                            Text("Manage drafts", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (uiState.missingAltWarning) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Alt text is required for all media.",
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            if (uiState.targetAuthorHandle != null && uiState.isReplying) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Replying to @${uiState.targetAuthorHandle}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (!uiState.targetText.isNullOrBlank()) {
                            Text(
                                text = uiState.targetText!!,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .imeNestedScroll(),
            ) {
                itemsIndexed(uiState.threadState.posts, key = { _, post -> post.id }) { index, post ->
                    val isActive = index == uiState.threadState.activePostIndex
                    ComposerPostCard(
                        post = post,
                        userAvatarUrl = uiState.userAvatarUrl,
                        userHandle = uiState.userHandle,
                        isActive = isActive,
                        isThread = uiState.threadState.isThread,
                        isLandscape = isLandscape,
                        requireAltText = uiState.requireAltText,
                        resolvedLink = post.linkUrl?.let { uiState.resolvedLinks[it] },
                        isLinkLoading = post.linkUrl != null && post.linkUrl in uiState.loadingPreviewUrls,
                        resolvedQuote = post.quotePreview ?: post.quoteUri?.let { uiState.resolvedQuotes[it] },
                        isQuoteLoading = post.quoteUri != null && post.quoteUri in uiState.loadingPreviewUrls,
                        pendingCursorSelection = uiState.pendingCursorSelection?.takeIf { it.postId == post.id },
                        onConsumeCursorSelection = viewModel::consumeCursorSelection,
                        onFocus = { viewModel.dispatch(ComposerAction.FocusPost(post.id)) },
                        onTextChange = { text, cursor -> viewModel.onTextChanged(post.id, text, cursor) },
                        onRemovePost = {
                            if (!post.isEmpty) {
                                postToDeleteId = post.id
                            } else {
                                viewModel.dispatch(ComposerAction.RemovePost(post.id))
                            }
                        },
                        onRemoveImage = { imgId -> viewModel.dispatch(ComposerAction.RemoveImage(post.id, imgId)) },
                        onEditAlt = { imgId, alt ->
                            editingAltTarget = AltTextTarget.Image(post.id, imgId)
                            editingAltText = alt
                        },
                        onEditVideoAlt = { alt ->
                            editingAltTarget = AltTextTarget.Video(post.id)
                            editingAltText = alt
                        },
                        onEditVideoCaptions = {
                            viewModel.clearCaptionError()
                            captionSheetPostId = post.id
                        },
                        onEditGifAlt = { alt ->
                            editingAltTarget = AltTextTarget.Gif(post.id)
                            editingAltText = alt
                        },
                        onCropImage = { imgId, uriStr ->
                            croppingImageId = imgId
                            val destUri = createCropDestinationUri(context)
                            cropLauncher.launch(CropImageInput(sourceUri = Uri.parse(uriStr), destinationUri = destUri))
                        },
                        onRemoveVideo = { viewModel.removeVideo(post.id) },
                        onRemoveGif = { viewModel.dispatch(ComposerAction.RemoveGif(post.id)) },
                        onRemoveLink = { url -> viewModel.dispatch(ComposerAction.DismissLink(post.id, url)) },
                        onRemoveQuote = { viewModel.dispatch(ComposerAction.RemoveQuote(post.id)) },
                    )
                }
            }

            // Mention autocomplete strip docked directly above ComposerFooter
            if (uiState.mentionSuggestions.isNotEmpty() || uiState.mentionQueryActive) {
                MentionSuggestionsStrip(
                    suggestions = uiState.mentionSuggestions,
                    isLoading = uiState.mentionQueryActive,
                    isLandscape = isLandscape,
                    onSelectMention = { profile -> viewModel.acceptMention(profile.handle) },
                )
            }

            // Footer docked directly above soft keyboard
            ComposerFooter(
                activePost = uiState.activePost,
                threadState = uiState.threadState,
                requireAltText = uiState.requireAltText,
                suggestedLanguage = uiState.suggestedLanguage,
                isLandscape = isLandscape,
                onPublish = if (isLandscape) viewModel::publish else null,
                canPost = uiState.canPost,
                isPosting = uiState.isPosting,
                postButtonText = postButtonText,
                onAddPost = { viewModel.dispatch(ComposerAction.AddPost) },
                onOpenPhotos = {
                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onOpenVideo = {
                    videoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                },
                onOpenGif = viewModel::openGifPicker,
                onOpenInteractionSettings = { showInteractionSettings = true },
                onOpenLanguages = { showLanguageSheet = true },
                onOpenLabels = { showSelfLabelSheet = true },
                onAcceptLanguage = viewModel::acceptSuggestedLanguage,
                onDismissLanguage = viewModel::dismissSuggestedLanguage,
                modifier = Modifier.navigationBarsPadding(),
            )
        }
    }

    captionSheetPostId?.let { postId ->
        // Rendered only while the post still has a video; removing the video hides the sheet.
        val captionVideo =
            uiState.threadState.posts
                .firstOrNull { it.id == postId }
                ?.video
        if (captionVideo != null) {
            VideoCaptionsSheet(
                captions = captionVideo.captions,
                defaultLanguage =
                    uiState.threadState.languages.firstOrNull()
                        ?: configuration.locales[0].language.ifBlank { "en" },
                error = uiState.captionError,
                onPickFile = { lang ->
                    pendingCaptionLang = lang
                    // Providers label .vtt inconsistently (text/vtt, text/plain, octet-stream);
                    // the view model checks the name, type and WEBVTT header.
                    captionFileLauncher.launch(arrayOf("*/*"))
                },
                onRemove = { lang -> viewModel.removeVideoCaption(postId, lang) },
                onDismiss = { captionSheetPostId = null },
            )
        }
    }

    // Alt text dialog (supports image, video, and GIF)
    editingAltTarget?.let { target ->
        AltTextDialog(
            initialText = editingAltText,
            label = target.label,
            onSave = { alt ->
                when (target) {
                    is AltTextTarget.Image -> viewModel.dispatch(ComposerAction.SetAlt(target.postId, target.imageId, alt))
                    is AltTextTarget.Video -> viewModel.dispatch(ComposerAction.SetVideoAlt(target.postId, alt))
                    is AltTextTarget.Gif -> viewModel.dispatch(ComposerAction.SetGifAlt(target.postId, alt))
                }
                editingAltTarget = null
            },
            onDismissRequest = { editingAltTarget = null },
        )
    }

    // Cancel prompt
    if (showCancelPrompt) {
        AlertDialog(
            onDismissRequest = { if (!uiState.isSavingDraft) showCancelPrompt = false },
            title = { Text(if (uiState.threadState.draftId != null) "Save changes?" else "Save draft?") },
            text = { Text("You can save this post as a draft to continue later, or discard your changes.") },
            confirmButton = {
                TextButton(
                    enabled = !uiState.isSavingDraft,
                    onClick = {
                        showCancelPrompt = false
                        viewModel.saveDraft(closeOnSuccess = true)
                    },
                ) {
                    Text(if (uiState.isSavingDraft) "Saving..." else "Save")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !uiState.isSavingDraft,
                    onClick = {
                        showCancelPrompt = false
                        onClose()
                    },
                ) {
                    Text("Discard", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }

    if (uiState.showDraftsSheet) {
        DraftsSheet(
            state = uiState.draftsPanelState,
            onRetry = viewModel::loadDrafts,
            onDraftSelected = viewModel::selectDraft,
            onDeleteDraft = viewModel::deleteDraft,
            onDismiss = viewModel::closeDrafts,
        )
    }

    if (uiState.showGifPicker) {
        GifPickerSheet(
            state = uiState.gifPanelState,
            onQueryChange = viewModel::onGifQueryChanged,
            onLoadMore = viewModel::loadMoreGifs,
            onRetry = viewModel::retryGifs,
            onGifSelected = viewModel::selectGif,
            onDismiss = viewModel::closeGifPicker,
        )
    }

    // Discard single post prompt
    postToDeleteId?.let { postId ->
        AlertDialog(
            onDismissRequest = { postToDeleteId = null },
            title = { Text("Discard post?") },
            text = { Text("This post has content that will be lost.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dispatch(ComposerAction.RemovePost(postId))
                        postToDeleteId = null
                    },
                ) {
                    Text("Discard", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { postToDeleteId = null }) {
                    Text("Keep editing")
                }
            },
        )
    }

    if (showInteractionSettings) {
        PostInteractionSettingsSheet(
            settings = uiState.threadState.threadgate,
            quotesDisabled = uiState.threadState.quotesDisabled,
            myLists = uiState.myLists,
            isDirty = true,
            replySettingsDisabled = uiState.isReplying,
            onChange = { tg, qd ->
                viewModel.dispatch(ComposerAction.SetThreadgate(tg))
                viewModel.dispatch(ComposerAction.SetQuotesDisabled(qd))
            },
            onSave = { _ -> showInteractionSettings = false },
            onDismiss = { showInteractionSettings = false },
        )
    }

    if (showLanguageSheet) {
        LanguageSheet(
            current = uiState.threadState.languages,
            onSave = { langs ->
                viewModel.dispatch(ComposerAction.SetLanguages(langs))
                showLanguageSheet = false
            },
            onDismiss = { showLanguageSheet = false },
        )
    }

    if (showSelfLabelSheet) {
        SelfLabelSheet(
            current = uiState.activePost.labels,
            onSave = { labels ->
                viewModel.dispatch(ComposerAction.SetLabels(uiState.activePost.id, labels))
                showSelfLabelSheet = false
            },
            onDismiss = { showSelfLabelSheet = false },
        )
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
    val scheme = MaterialTheme.colorScheme
    TopAppBar(
        title = {
            Text(
                text = title,
                style = expressiveTopAppBarTitleStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
        },
        actions = {
            Row(
                modifier = Modifier.padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onDrafts != null) {
                    when (draftSaveStatus) {
                        is DraftSaveStatus.Saving -> {
                            Text(
                                text = "Saving...",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 4.dp),
                            )
                        }
                        is DraftSaveStatus.Saved -> {
                            Text(
                                text = "Saved",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 4.dp),
                            )
                        }
                        is DraftSaveStatus.Error -> {
                            if (!draftSaveStatus.isLimitReached && onRetrySaveDraft != null) {
                                TextButton(
                                    onClick = onRetrySaveDraft,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) {
                                    Text(
                                        text = "Retry save",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.error,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        DraftSaveStatus.Idle -> {}
                    }
                    FilledTonalIconButton(
                        onClick = onDrafts,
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
                Button(
                    onClick = onPost,
                    enabled = canPost && !isPosting,
                    shape =
                        if (onDrafts == null) {
                            CircleShape
                        } else {
                            RoundedCornerShape(topStart = 7.dp, bottomStart = 7.dp, topEnd = 24.dp, bottomEnd = 24.dp)
                        },
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    if (isPosting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp).semantics { contentDescription = postLabel },
                            color = scheme.onSurfaceVariant,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(text = postLabel, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        modifier = Modifier.displayCutoutPadding(),
    )
}

@Composable
private fun ComposerPostCard(
    post: ComposerPostDraft,
    userAvatarUrl: String? = null,
    userHandle: String? = null,
    isActive: Boolean,
    isThread: Boolean,
    onFocus: () -> Unit,
    onTextChange: (String, Int) -> Unit,
    onRemovePost: () -> Unit,
    onRemoveImage: (String) -> Unit,
    onEditAlt: (String, String) -> Unit,
    onEditVideoAlt: (String) -> Unit,
    onEditVideoCaptions: () -> Unit,
    onEditGifAlt: (String) -> Unit,
    onCropImage: (String, String) -> Unit,
    onRemoveVideo: () -> Unit,
    onRemoveGif: () -> Unit,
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
) {
    val avatarSize = if (isLandscape) 32.dp else 44.dp
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .alpha(if (isActive) 1f else 0.5f)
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
                        onTextChange(newTfv.text, newTfv.selection.end)
                    },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    placeholder = {
                        Text(
                            text = "What's up?",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    },
                    minLines = 3,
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
                            .testTag("composer_input"),
                )
            }

            if (isThread && isActive) {
                IconButton(onClick = onRemovePost) {
                    Icon(Icons.Default.Close, contentDescription = "Remove post")
                }
            }
        }

        // Images preview
        if (post.images.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(post.images, key = { it.id }) { img ->
                    Box(
                        modifier =
                            Modifier
                                .size(112.dp)
                                .clip(RoundedCornerShape(16.dp)),
                    ) {
                        AsyncImage(
                            model = img.uri,
                            contentDescription = img.altText,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Row(
                            modifier =
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                modifier =
                                    Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(26.dp)
                                        .clickable(role = Role.Button, onClickLabel = "Crop image") { onCropImage(img.id, img.uri) },
                            ) {
                                Icon(
                                    Icons.Default.Crop,
                                    contentDescription = "Crop",
                                    modifier = Modifier.padding(4.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                modifier =
                                    Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(26.dp)
                                        .clickable(role = Role.Button, onClickLabel = "Remove image") { onRemoveImage(img.id) },
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove",
                                    modifier = Modifier.padding(4.dp),
                                )
                            }
                        }
                        AltBadgeChip(
                            altText = img.altText,
                            requireAltText = requireAltText,
                            onClick = { onEditAlt(img.id, img.altText) },
                            modifier =
                                Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(6.dp),
                        )
                    }
                }
            }
        }

        // Video preview
        post.video?.let { vid ->
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Videocam, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text =
                                    when (vid) {
                                        is ComposerVideoState.Idle -> "Video attached"
                                        is ComposerVideoState.Transcoding -> "Transcoding (${(vid.progress * 100).toInt()}%)"
                                        is ComposerVideoState.Uploading -> "Uploading (${(vid.progress * 100).toInt()}%)"
                                        is ComposerVideoState.Processing -> "Processing..."
                                        is ComposerVideoState.Done -> "Video ready"
                                        is ComposerVideoState.Error -> "Video error: ${vid.message}"
                                    },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AltBadgeChip(
                                altText = vid.altText,
                                requireAltText = requireAltText,
                                onClick = { onEditVideoAlt(vid.altText) },
                                modifier = Modifier.testTag("video_alt_badge"),
                            )
                            CaptionBadgeChip(
                                captionCount = vid.captions.size,
                                onClick = onEditVideoCaptions,
                                modifier = Modifier.testTag("video_caption_badge"),
                            )
                            IconButton(onClick = onRemoveVideo) {
                                Icon(Icons.Default.Close, contentDescription = "Remove video")
                            }
                        }
                    }
                }
            }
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
                IconButton(
                    onClick = onRemoveGif,
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                ) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                        Icon(Icons.Default.Close, contentDescription = "Remove GIF", modifier = Modifier.padding(4.dp))
                    }
                }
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
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("mention_suggestions_strip"),
    ) {
        when {
            isLoading && suggestions.isEmpty() -> {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "Searching handles...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            isLandscape -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(suggestions.take(6), key = { it.did }) { profile ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onSelectMention(profile) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AvatarImage(
                                    avatarUrl = profile.avatarUrl,
                                    displayName = profile.displayName ?: profile.handle,
                                    size = 24.dp,
                                )
                                Text(
                                    text = "@${profile.handle}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 168.dp),
                ) {
                    items(suggestions.take(6), key = { it.did }) { profile ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clickable(role = Role.Button) { onSelectMention(profile) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AvatarImage(
                                avatarUrl = profile.avatarUrl,
                                displayName = profile.displayName ?: profile.handle,
                                size = 34.dp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                if (!profile.displayName.isNullOrBlank()) {
                                    Text(
                                        text = profile.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "@${profile.handle}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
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
                            text = "Loading quoted post...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        text = "Quoted post",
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
) {
    val hasAlt = altText.isNotBlank()
    val containerColor =
        when {
            hasAlt -> MaterialTheme.colorScheme.primaryContainer
            requireAltText -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val contentColor =
        when {
            hasAlt -> MaterialTheme.colorScheme.onPrimaryContainer
            requireAltText -> MaterialTheme.colorScheme.onErrorContainer
            else -> MaterialTheme.colorScheme.onSurface
        }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier =
            modifier
                .minimumInteractiveComponentSize()
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (hasAlt) "Edit alt text: $altText" else "Add alt text",
                    onClick = onClick,
                ),
    ) {
        Text(
            text = if (hasAlt) "ALT ✓" else "+ ALT",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun ComposerLinkPreviewCard(
    url: String,
    resolvedLink: ResolvedLink.External?,
    isLoading: Boolean,
    onRemoveLink: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayHost =
        remember(url, resolvedLink) {
            val raw = resolvedLink?.uri?.ifBlank { url } ?: url
            runCatching { raw.toUri().host?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { raw }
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
                    IconButton(
                        onClick = onRemoveLink,
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove link",
                                modifier = Modifier.padding(4.dp),
                            )
                        }
                    }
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
                        style = MaterialTheme.typography.labelSmall,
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
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            if (desc.isNotBlank()) {
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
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
                                    text = "Loading link preview...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        else -> {
                            Text(
                                text = url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }

                if (resolvedLink?.thumbUrl.isNullOrBlank()) {
                    IconButton(onClick = onRemoveLink) {
                        Icon(Icons.Default.Close, contentDescription = "Remove link")
                    }
                }
            }
        }
    }
}
