package blue.catbird.feature.composer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import blue.catbird.ui.components.AvatarImage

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
    val focusRequester = FocusRequester()
    val context = LocalContext.current

    var editingImageId by remember { mutableStateOf<String?>(null) }
    var editingAltText by remember { mutableStateOf("") }
    var editingVideoAlt by rememberSaveable { mutableStateOf(false) }
    var showLanguageSheet by rememberSaveable { mutableStateOf(false) }
    var showSelfLabelSheet by rememberSaveable { mutableStateOf(false) }
    var showThreadgateSheet by rememberSaveable { mutableStateOf(false) }

    var textFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = uiState.text,
                selection = TextRange(uiState.selectionStart, uiState.selectionEnd)
            )
        )
    }

    LaunchedEffect(uiState.text, uiState.selectionStart, uiState.selectionEnd) {
        val currentSelection = TextRange(uiState.selectionStart, uiState.selectionEnd)
        if (uiState.text != textFieldValue.text || currentSelection != textFieldValue.selection) {
            textFieldValue = TextFieldValue(
                text = uiState.text,
                selection = currentSelection
            )
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(4)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addImages(uris, context.contentResolver)
        }
    }

    val videoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.addVideo(uri, context.contentResolver)
        }
    }

    LaunchedEffect(uiState.postedUri) {
        uiState.postedUri?.let { uri -> onPosted(uri) }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    androidx.compose.material3.Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val titleText = when {
                        uiState.isReplying -> "Reply"
                        uiState.isQuoting -> "Quote"
                        else -> ""
                    }
                    if (titleText.isNotEmpty()) {
                        Text(titleText)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                },
                actions = {
                    Button(
                        onClick = viewModel::post,
                        enabled = uiState.canPost,
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        if (uiState.isPosting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("Post")
                        }
                    }
                },
            )
        },
        modifier = Modifier.imePadding(),
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if ((uiState.isReplying || uiState.isQuoting) && (uiState.isLoadingTarget || uiState.targetAuthorHandle != null || uiState.targetError != null)) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        if (uiState.isLoadingTarget) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(24.dp)
                                    .align(Alignment.CenterHorizontally),
                                strokeWidth = 2.dp
                            )
                        } else if (uiState.targetError != null) {
                            Text(
                                text = uiState.targetError ?: "Error loading target post",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else {
                            Text(
                                text = "@${uiState.targetAuthorHandle}",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            Text(
                                text = uiState.targetText.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            TextField(
                value = textFieldValue,
                onValueChange = { newValue ->
                    textFieldValue = newValue
                    viewModel.onTextChanged(newValue.text, newValue.selection.start)
                },
                placeholder = {
                    val hint = when {
                        uiState.isReplying -> "Write your reply..."
                        uiState.isQuoting -> "Write your quote..."
                        else -> "What's up?"
                    }
                    Text(hint)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .focusRequester(focusRequester),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                textStyle = MaterialTheme.typography.bodyLarge,
            )

            if (uiState.mentionSuggestions.isNotEmpty()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    elevation = CardDefaults.cardElevation(
                        defaultElevation = 2.dp
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        uiState.mentionSuggestions.take(6).forEach { suggestion ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.acceptMention(suggestion.handle)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AvatarImage(
                                    avatarUrl = suggestion.avatarUrl,
                                    displayName = suggestion.displayName,
                                    size = 32.dp
                                )
                                Column(
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (!suggestion.displayName.isNullOrBlank()) {
                                        Text(
                                            text = suggestion.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "@${suggestion.handle}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Video preview
            if (uiState.video != null) {
                val video = uiState.video!!
                val aspect = if (video.width > 0 && video.height > 0) {
                    video.width.toFloat() / video.height.toFloat()
                } else {
                    16f / 9f
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .aspectRatio(aspect)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                ) {
                    blue.catbird.ui.components.CatbirdVideoPlayer(
                        mediaUri = video.uri.toString(),
                        thumbnailUrl = video.thumbnailUri?.toString(),
                        contentDescription = video.altText.ifBlank { null },
                        aspectRatio = aspect,
                        modifier = Modifier.fillMaxSize(),
                        autoPlay = false,
                    )

                    // Remove button (top-right overlay)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .minimumInteractiveComponentSize()
                            .semantics { role = Role.Button }
                            .clickable { viewModel.removeVideo() }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.65f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove video",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    // Duration badge (top-left)
                    val durationSec = (video.durationMs / 1000).toInt()
                    val durationText = String.format("%d:%02d", durationSec / 60, durationSec % 60)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = durationText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // ALT badge (bottom-left)
                    val badgeBgColor = if (video.altText.isNotEmpty()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Black.copy(alpha = 0.65f)
                    }
                    val badgeTextColor = if (video.altText.isNotEmpty()) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        Color.White
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .minimumInteractiveComponentSize()
                            .semantics {
                                role = Role.Button
                                contentDescription = if (video.altText.isNotEmpty()) "Edit video alt text: ${video.altText}" else "Add video alt text"
                            }
                            .clickable { editingVideoAlt = true }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(badgeBgColor)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "ALT",
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeTextColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Upload progress overlay
                    if (uiState.uploadProgress != null || uiState.isPosting) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(16.dp)
                            ) {
                                CircularProgressIndicator(
                                    progress = { uiState.uploadProgress ?: 0f },
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                val percent = ((uiState.uploadProgress ?: 0f) * 100).toInt()
                                Text(
                                    text = if (percent > 0) "Uploading video... $percent%" else "Processing video...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }

            // LazyRow of 80.dp thumbnails
            if (uiState.images.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.images, key = { it.id }) { image ->
                        Box(
                            modifier = Modifier.size(80.dp)
                        ) {
                            AsyncImage(
                                model = image.previewUri ?: image.bytes,
                                contentDescription = image.altText.ifBlank { "Image preview" },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )

                            // Remove button (top-right overlay)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .minimumInteractiveComponentSize()
                                    .semantics { role = Role.Button }
                                    .clickable { viewModel.removeImage(image.id) }
                                    .padding(4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.6f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove image",
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }

                            // ALT badge (bottom-left; filled style when altText.isNotEmpty())
                            val badgeBgColor = if (image.altText.isNotEmpty()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Black.copy(alpha = 0.6f)
                            }
                            val badgeTextColor = if (image.altText.isNotEmpty()) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                Color.White
                            }

                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .minimumInteractiveComponentSize()
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = if (image.altText.isNotEmpty()) "Edit image alt text: ${image.altText}" else "Add image alt text"
                                    }
                                    .clickable {
                                        editingImageId = image.id
                                        editingAltText = image.altText
                                    }
                                    .padding(4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(badgeBgColor)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "ALT",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = badgeTextColor,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom bar with image-picker, video-picker, options, and char count
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Image picker button
                    IconButton(
                        onClick = {
                            launcher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        },
                        enabled = uiState.images.size < 4 && uiState.video == null
                    ) {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = "Add image"
                        )
                    }

                    // Video picker button
                    IconButton(
                        onClick = {
                            videoLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly
                                )
                            )
                        },
                        enabled = uiState.video == null && uiState.images.isEmpty()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = "Add video"
                        )
                    }

                    // Globe (Language) button
                    val defaultLang = listOf(java.util.Locale.getDefault().language)
                    val langDesc = if (uiState.languages != defaultLang) {
                        "Language: active (${uiState.languages.joinToString()})"
                    } else "Language"
                    IconButton(onClick = { showLanguageSheet = true }) {
                        Box {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = langDesc
                            )
                            if (uiState.languages != defaultLang) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .align(Alignment.TopEnd)
                                        .background(MaterialTheme.colorScheme.primary, shape = CircleShape)
                                )
                            }
                        }
                    }

                    // Shield/Warning (SelfLabel) button
                    val labelDesc = if (uiState.labels.isNotEmpty()) {
                        "Content Warning: active (${uiState.labels.joinToString()})"
                    } else "Content Warning"
                    IconButton(onClick = { showSelfLabelSheet = true }) {
                        Box {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = labelDesc
                            )
                            if (uiState.labels.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .align(Alignment.TopEnd)
                                        .background(MaterialTheme.colorScheme.primary, shape = CircleShape)
                                )
                            }
                        }
                    }

                    // Lock (Threadgate) button
                    val gateDesc = if (uiState.threadgate != null) {
                        "Reply Restriction: active"
                    } else "Reply Restriction"
                    IconButton(onClick = { showThreadgateSheet = true }) {
                        Box {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = gateDesc
                            )
                            if (uiState.threadgate != null) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .align(Alignment.TopEnd)
                                        .background(MaterialTheme.colorScheme.primary, shape = CircleShape)
                                )
                            }
                        }
                    }
                }

                val charCount = uiState.charCount
                val isOverLimit = charCount > 300
                Text(
                    "$charCount / 300",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isOverLimit) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Error
            uiState.error?.let { error ->
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }

    // AltTextDialog display
    editingImageId?.let { id ->
        AltTextDialog(
            initialText = editingAltText,
            onSave = { text ->
                viewModel.setAltText(id, text)
                editingImageId = null
            },
            onDismissRequest = {
                editingImageId = null
            }
        )
    }

    if (editingVideoAlt) {
        AltTextDialog(
            initialText = uiState.video?.altText.orEmpty(),
            onSave = { text ->
                viewModel.updateVideoAltText(text)
                editingVideoAlt = false
            },
            onDismissRequest = {
                editingVideoAlt = false
            }
        )
    }

    if (showLanguageSheet) {
        LanguageSheet(
            current = uiState.languages,
            onSave = { selectedLangs ->
                viewModel.setLanguages(selectedLangs)
                showLanguageSheet = false
            },
            onDismiss = { showLanguageSheet = false }
        )
    }

    if (showSelfLabelSheet) {
        SelfLabelSheet(
            current = uiState.labels,
            onSave = { selectedLabels ->
                viewModel.setLabels(selectedLabels)
                showSelfLabelSheet = false
            },
            onDismiss = { showSelfLabelSheet = false }
        )
    }

    if (showThreadgateSheet) {
        ThreadgateSheet(
            current = uiState.threadgate,
            onSave = { selectedThreadgate ->
                viewModel.setThreadgate(selectedThreadgate)
                showThreadgateSheet = false
            },
            onDismiss = { showThreadgateSheet = false }
        )
    }
}
