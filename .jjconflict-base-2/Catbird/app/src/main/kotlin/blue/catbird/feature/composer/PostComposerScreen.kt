package blue.catbird.feature.composer

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.repository.GifRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.drafts.DraftsSheet
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.ComposerThreadState
import java.util.UUID
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.services.posting.FacetDetector
import blue.catbird.services.posting.PublishStage
import blue.catbird.ui.components.AvatarImage
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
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
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showDraftsSheet by rememberSaveable { mutableStateOf(false) }
    var showGifPicker by rememberSaveable { mutableStateOf(false) }
    var showInteractionSettings by rememberSaveable { mutableStateOf(false) }
    var showLanguageSheet by rememberSaveable { mutableStateOf(false) }
    var showSelfLabelSheet by rememberSaveable { mutableStateOf(false) }

    var editingAltImageId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingAltText by rememberSaveable { mutableStateOf("") }
    var croppingImageId by rememberSaveable { mutableStateOf<String?>(null) }

    var showCancelPrompt by rememberSaveable { mutableStateOf(false) }
    var postToDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

    val cropLauncher = rememberLauncherForActivityResult(
        contract = CropImageContract()
    ) { croppedUri ->
        val imgId = croppingImageId
        if (croppedUri != null && imgId != null) {
            viewModel.onImageCropped(imgId, croppedUri)
        }
        croppingImageId = null
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addImages(uris, context.contentResolver)
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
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

    BackHandler(onBack = { handleBackPress() })

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val title = when {
                        uiState.isReplying -> "Reply"
                        uiState.isQuoting -> "Quote"
                        uiState.threadState.isThread -> "Thread"
                        else -> "New Post"
                    }
                    Text(title)
                },
                navigationIcon = {
                    IconButton(onClick = { handleBackPress() }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                },
                actions = {
                    if (!uiState.isReplying) {
                        IconButton(onClick = { showDraftsSheet = true }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Drafts")
                        }
                    }

                    val stage = uiState.publishStage
                    val postButtonText = when {
                        stage != null -> when (stage) {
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

                    Button(
                        onClick = viewModel::publish,
                        enabled = uiState.canPost && !uiState.isPosting,
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        if (uiState.isPosting) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                        } else {
                            Text(postButtonText)
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            ComposerFooter(
                activePost = uiState.activePost,
                threadState = uiState.threadState,
                requireAltText = uiState.requireAltText,
                suggestedLanguage = uiState.suggestedLanguage,
                onAddPost = { viewModel.dispatch(ComposerAction.AddPost) },
                onOpenPhotos = {
                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onOpenVideo = {
                    videoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                },
                onOpenGif = { showGifPicker = true },
                onOpenInteractionSettings = { showInteractionSettings = true },
                onOpenLanguages = { showLanguageSheet = true },
                onOpenLabels = { showSelfLabelSheet = true },
                onAcceptLanguage = viewModel::acceptSuggestedLanguage,
                onDismissLanguage = viewModel::dismissSuggestedLanguage,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            if (uiState.error != null) {
                Card(
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = uiState.error!!,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            if (uiState.missingAltWarning) {
                Card(
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier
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
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Replying to @${uiState.targetAuthorHandle}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (!uiState.targetText.isNullOrBlank()) {
                            Text(
                                text = uiState.targetText!!,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                itemsIndexed(uiState.threadState.posts, key = { _, post -> post.id }) { index, post ->
                    val isActive = index == uiState.threadState.activePostIndex
                    ComposerPostCard(
                        post = post,
                        isActive = isActive,
                        isThread = uiState.threadState.isThread,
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
                            editingAltImageId = imgId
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
        }
    }

    // Alt text dialog
    editingAltImageId?.let { imgId ->
        AltTextDialog(
            initialText = editingAltText,
            onSave = { alt ->
                viewModel.dispatch(ComposerAction.SetAlt(uiState.activePost.id, imgId, alt))
                editingAltImageId = null
            },
            onDismissRequest = { editingAltImageId = null },
        )
    }

    // Cancel prompt
    if (showCancelPrompt) {
        AlertDialog(
            onDismissRequest = { showCancelPrompt = false },
            title = { Text(if (uiState.threadState.draftId != null) "Save changes?" else "Save draft?") },
            text = { Text("You can save this post as a draft to continue later, or discard your changes.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            viewModel.dispatch(ComposerAction.MarkSaved(UUID.randomUUID().toString()))
                            onClose()
                        }
                        showCancelPrompt = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCancelPrompt = false
                        onClose()
                    }
                ) {
                    Text("Discard", color = MaterialTheme.colorScheme.error)
                }
            }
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
                    }
                ) {
                    Text("Discard", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { postToDeleteId = null }) {
                    Text("Keep editing")
                }
            }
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

@Composable
private fun ComposerPostCard(
    post: ComposerPostDraft,
    isActive: Boolean,
    isThread: Boolean,
    onFocus: () -> Unit,
    onTextChange: (String, Int) -> Unit,
    onRemovePost: () -> Unit,
    onRemoveImage: (String) -> Unit,
    onEditAlt: (String, String) -> Unit,
    onCropImage: (String, String) -> Unit,
    onRemoveVideo: () -> Unit,
    onRemoveGif: () -> Unit,
    onRemoveLink: (String) -> Unit,
    onRemoveQuote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (isActive) 1f else 0.5f)
            .clickable(enabled = !isActive, onClick = onFocus)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            AvatarImage(
                avatarUrl = null,
                contentDescription = "Avatar",
                modifier = Modifier.size(40.dp),
            )

            if (isThread && isActive) {
                IconButton(onClick = onRemovePost) {
                    Icon(Icons.Default.Close, contentDescription = "Remove post")
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        var textFieldValue by rememberSaveable(post.id, stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(text = post.text, selection = TextRange(post.text.length)))
        }

        LaunchedEffect(post.text) {
            if (post.text != textFieldValue.text) {
                textFieldValue = textFieldValue.copy(
                    text = post.text,
                    selection = TextRange(post.text.length),
                )
            }
        }

        TextField(
            value = textFieldValue,
            onValueChange = { newTfv ->
                textFieldValue = newTfv
                onTextChange(newTfv.text, newTfv.selection.end)
            },
            placeholder = { Text("What's up?") },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("composer_input"),
        )

        // Images preview
        if (post.images.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(post.images, key = { it.id }) { img ->
                    Box(
                        modifier = Modifier
                            .size(100.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    ) {
                        AsyncImage(
                            model = img.uri,
                            contentDescription = img.altText,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(24.dp)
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
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(24.dp)
                                    .clickable(role = Role.Button, onClickLabel = "Remove image") { onRemoveImage(img.id) },
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove",
                                    modifier = Modifier.padding(4.dp),
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (img.altText.isNotBlank()) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(4.dp)
                                .minimumInteractiveComponentSize()
                                .clickable(role = Role.Button, onClickLabel = if (img.altText.isNotBlank()) "Edit alt text: ${img.altText}" else "Add alt text") { onEditAlt(img.id, img.altText) },
                        ) {
                            Text(
                                text = "ALT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        // Video preview
        post.video?.let { vid ->
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Videocam, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when (vid) {
                                    is ComposerVideoState.Idle -> "Video attached"
                                    is ComposerVideoState.Transcoding -> "Transcoding (${(vid.progress * 100).toInt()}%)"
                                    is ComposerVideoState.Uploading -> "Uploading (${(vid.progress * 100).toInt()}%)"
                                    is ComposerVideoState.Processing -> "Processing..."
                                    is ComposerVideoState.Done -> "Video ready"
                                    is ComposerVideoState.Error -> "Video error: ${vid.message}"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        IconButton(onClick = onRemoveVideo) {
                            Icon(Icons.Default.Close, contentDescription = "Remove video")
                        }
                    }
                }
            }
        }

        // GIF preview
        post.gif?.let { gif ->
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .clip(RoundedCornerShape(8.dp)),
            ) {
                AsyncImage(
                    model = gif.previewUrl,
                    contentDescription = gif.alt.ifBlank { gif.title },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                IconButton(
                    onClick = onRemoveGif,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                ) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)) {
                        Icon(Icons.Default.Close, contentDescription = "Remove GIF", modifier = Modifier.padding(4.dp))
                    }
                }
            }
        }

        // Link URL preview
        post.linkUrl?.let { url ->
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onRemoveLink(url) }) {
                        Icon(Icons.Default.Close, contentDescription = "Remove link")
                    }
                }
            }
        }

        // Quote URI preview
        post.quoteUri?.let { uri ->
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Quoting post: $uri",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onRemoveQuote) {
                        Icon(Icons.Default.Close, contentDescription = "Remove quote")
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerFooter(
    activePost: ComposerPostDraft,
    threadState: ComposerThreadState,
    requireAltText: Boolean,
    suggestedLanguage: LanguageSuggester.Suggestion?,
    onAddPost: () -> Unit,
    onOpenPhotos: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenGif: () -> Unit,
    onOpenInteractionSettings: () -> Unit,
    onOpenLanguages: () -> Unit,
    onOpenLabels: () -> Unit,
    onAcceptLanguage: (String) -> Unit,
    onDismissLanguage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        suggestedLanguage?.let { suggestion ->
            val langName = java.util.Locale(suggestion.languageCode).displayLanguage.ifBlank { suggestion.languageCode }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Are you writing in $langName?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Row {
                        TextButton(onClick = { onAcceptLanguage(suggestion.languageCode) }) {
                            Text("Yes")
                        }
                        TextButton(onClick = onDismissLanguage) {
                            Text("Dismiss")
                        }
                    }
                }
            }
        }

        HorizontalDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val hasMedia = activePost.hasMedia
                IconButton(
                    onClick = onOpenPhotos,
                    enabled = activePost.video == null && activePost.gif == null && activePost.images.size < 10,
                ) {
                    Icon(Icons.Default.Image, contentDescription = "Add image")
                }

                IconButton(
                    onClick = onOpenVideo,
                    enabled = activePost.images.isEmpty() && activePost.video == null && activePost.gif == null,
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = "Add video")
                }

                IconButton(
                    onClick = onOpenGif,
                    enabled = !hasMedia,
                ) {
                    Icon(Icons.Default.Gif, contentDescription = "Add GIF")
                }

                if (activePost.hasMediaOrLink) {
                    IconButton(onClick = onOpenLabels) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = "Content warnings",
                            tint = if (activePost.labels.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                IconButton(onClick = onOpenLanguages) {
                    Icon(Icons.Default.Language, contentDescription = "Languages")
                }

                IconButton(onClick = onOpenInteractionSettings) {
                    val isLimited = threadState.threadgate.any { it !is ThreadgateSetting.Everybody } || threadState.quotesDisabled
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = "Interaction settings",
                        tint = if (isLimited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val charCount = FacetDetector.shortenedGraphemeLength(activePost.text)
                val remaining = 300 - charCount
                Text(
                    text = "$remaining",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (remaining < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val canAddPost = !activePost.isEmpty
                if (canAddPost) {
                    FilledTonalButton(
                        onClick = onAddPost,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add post", modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add")
                    }
                }
            }
        }
    }
}
