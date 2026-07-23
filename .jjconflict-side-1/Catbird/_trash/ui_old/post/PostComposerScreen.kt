package blue.catbird.ui.post

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.QuoteRef
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.domain.model.FacetFeature
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.post.components.ImageAttachmentRow
import blue.catbird.ui.post.components.MentionSuggestions
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostComposerScreen(
  onDismiss: () -> Unit,
  replyTo: ReplyRef? = null,
  quoteTo: QuoteRef? = null,
  viewModel: PostComposerViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsState()
  val snackbarHostState = remember { SnackbarHostState() }
  val focusRequester = remember { FocusRequester() }

  // Initialize context
  LaunchedEffect(replyTo, quoteTo) {
    viewModel.initialize(replyTo = replyTo, quoteTo = quoteTo)
  }

  // Request focus on text field
  LaunchedEffect(Unit) {
    focusRequester.requestFocus()
  }

  // Handle events
  LaunchedEffect(Unit) {
    viewModel.events.collect { event ->
      when (event) {
        is ComposerEvent.PostSuccess -> onDismiss()
        is ComposerEvent.PostError -> {
          snackbarHostState.showSnackbar(event.message)
        }
      }
    }
  }

  // Show error snackbar
  LaunchedEffect(uiState.error) {
    uiState.error?.let { error ->
      snackbarHostState.showSnackbar(error)
      viewModel.clearError()
    }
  }

  // Image picker
  val imagePickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickMultipleVisualMedia(
      maxItems = DraftPost.MAX_IMAGES - uiState.activeImages.size
    ),
  ) { uris ->
    uris.forEach { uri -> viewModel.addImage(uri) }
  }

  Scaffold(
    modifier = Modifier
      .fillMaxSize()
      .imePadding(),
    topBar = {
      ComposerTopBar(
        onCancel = onDismiss,
        onPost = viewModel::submitPost,
        canPost = uiState.canPost,
        isSending = uiState.isSending,
      )
    },
    snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(padding),
    ) {
      // Sending progress
      AnimatedVisibility(visible = uiState.isSending) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      }

      // Reply preview
      uiState.replyTo?.let { reply ->
        ReplyPreview(reply = reply)
      }

      // Scrollable content
      Column(
        modifier = Modifier
          .weight(1f)
          .verticalScroll(rememberScrollState()),
      ) {
        if (uiState.isThreadMode) {
          // Thread mode: show all posts
          uiState.threadPosts.forEachIndexed { index, post ->
            ThreadPostEditor(
              index = index,
              post = post,
              isActive = index == uiState.activePostIndex,
              onActivate = { viewModel.setActivePost(index) },
              onTextChange = { text ->
                viewModel.setActivePost(index)
                viewModel.updateText(text)
              },
              onRemove = if (uiState.threadPosts.size > 1) {
                { viewModel.removeThreadPost(index) }
              } else null,
              facets = post.facets,
              graphemeCount = countGraphemes(post.draft.text),
              focusRequester = if (index == uiState.activePostIndex) focusRequester else null,
            )

            if (index < uiState.threadPosts.lastIndex) {
              ThreadConnector()
            }
          }
        } else {
          // Single post mode
          PostTextEditor(
            text = uiState.activeText,
            onTextChange = viewModel::updateText,
            facets = uiState.activeFacets,
            focusRequester = focusRequester,
            placeholder = if (uiState.replyTo != null) "Write your reply..." else "What's up?",
          )
        }
      }

      // Mention suggestions
      AnimatedVisibility(
        visible = uiState.mentionSuggestions.isNotEmpty() || uiState.isMentionLoading,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
      ) {
        MentionSuggestions(
          suggestions = uiState.mentionSuggestions,
          isLoading = uiState.isMentionLoading,
          onSelect = viewModel::insertMention,
          modifier = Modifier.padding(horizontal = 16.dp),
        )
      }

      // Quote preview
      uiState.quoteTo?.let { quote ->
        QuotePreview(quote = quote)
      }

      // Images
      AnimatedVisibility(visible = uiState.activeImages.isNotEmpty() || uiState.canAddImage) {
        if (uiState.activeImages.isNotEmpty()) {
          ImageAttachmentRow(
            images = uiState.activeImages,
            canAddMore = uiState.canAddImage,
            onAddImage = {
              imagePickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
              )
            },
            onRemoveImage = viewModel::removeImage,
            onEditAltText = viewModel::startEditingAltText,
          )
        }
      }

      HorizontalDivider()

      // Bottom toolbar
      ComposerToolbar(
        graphemeCount = uiState.graphemeCount,
        maxGraphemes = DraftPost.MAX_TEXT_GRAPHEMES,
        isOverLimit = uiState.isOverLimit,
        canAddImage = uiState.canAddImage && uiState.activeImages.isEmpty(),
        onAddImage = {
          imagePickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
          )
        },
        onToggleLanguage = viewModel::toggleLanguagePicker,
        onToggleContentWarning = viewModel::toggleContentWarning,
        hasContentWarning = uiState.contentWarningLabels.isNotEmpty(),
        canAddToThread = uiState.canAddToThread,
        onAddThread = viewModel::addThreadPost,
        modifier = Modifier.navigationBarsPadding(),
      )
    }
  }

  // Alt text editor dialog
  uiState.editingAltTextImageIndex?.let { imageIndex ->
    val image = uiState.activeImages.getOrNull(imageIndex)
    if (image != null) {
      AltTextDialog(
        currentAltText = image.altText,
        onSave = { altText ->
          viewModel.updateAltText(imageIndex, altText)
          viewModel.dismissAltTextEditor()
        },
        onDismiss = viewModel::dismissAltTextEditor,
      )
    }
  }

  // Language picker
  if (uiState.showLanguagePicker) {
    LanguagePickerSheet(
      selected = uiState.selectedLanguages,
      onDismiss = viewModel::toggleLanguagePicker,
      onConfirm = viewModel::setLanguages,
    )
  }

  // Content warning picker
  if (uiState.showContentWarning) {
    ContentWarningSheet(
      selected = uiState.contentWarningLabels,
      onDismiss = viewModel::toggleContentWarning,
      onConfirm = viewModel::setContentWarningLabels,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposerTopBar(
  onCancel: () -> Unit,
  onPost: () -> Unit,
  canPost: Boolean,
  isSending: Boolean,
) {
  val spacing = CatbirdTheme.spacing

  TopAppBar(
    title = { },
    navigationIcon = {
      TextButton(onClick = onCancel, enabled = !isSending) {
        Text("Cancel")
      }
    },
    actions = {
      Button(
        onClick = onPost,
        enabled = canPost,
        modifier = Modifier.padding(end = spacing.small),
      ) {
        if (isSending) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            color = MaterialTheme.colorScheme.onPrimary,
            strokeWidth = 2.dp,
          )
          Spacer(modifier = Modifier.width(spacing.small))
        }
        Text(if (isSending) "Posting..." else "Post")
      }
    },
    colors = TopAppBarDefaults.topAppBarColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
  )
}

@Composable
private fun PostTextEditor(
  text: String,
  onTextChange: (String) -> Unit,
  facets: List<RichTextFacet>,
  focusRequester: FocusRequester,
  placeholder: String = "What's up?",
  modifier: Modifier = Modifier,
) {
  val highlightColor = MaterialTheme.colorScheme.primary

  Box(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp),
  ) {
    // Placeholder
    if (text.isEmpty()) {
      Text(
        text = placeholder,
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
      )
    }

    BasicTextField(
      value = text,
      onValueChange = onTextChange,
      modifier = Modifier
        .fillMaxWidth()
        .focusRequester(focusRequester),
      textStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 18.sp,
        color = MaterialTheme.colorScheme.onSurface,
      ),
      cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
      decorationBox = { innerTextField ->
        innerTextField()
      },
    )
  }
}

@Composable
private fun ThreadPostEditor(
  index: Int,
  post: blue.catbird.domain.model.ComposerThreadPost,
  isActive: Boolean,
  onActivate: () -> Unit,
  onTextChange: (String) -> Unit,
  onRemove: (() -> Unit)?,
  facets: List<RichTextFacet>,
  graphemeCount: Int,
  focusRequester: FocusRequester?,
) {
  val borderColor = if (isActive) {
    MaterialTheme.colorScheme.primary
  } else {
    MaterialTheme.colorScheme.outlineVariant
  }

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .clickable(onClick = onActivate),
    shape = RoundedCornerShape(12.dp),
    border = androidx.compose.foundation.BorderStroke(
      width = if (isActive) 2.dp else 1.dp,
      color = borderColor,
    ),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Post ${index + 1}",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
          CharacterCountIndicator(
            current = graphemeCount,
            max = DraftPost.MAX_TEXT_GRAPHEMES,
          )
          if (onRemove != null) {
            IconButton(
              onClick = onRemove,
              modifier = Modifier.size(32.dp),
            ) {
              Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Remove post",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(4.dp))

      BasicTextField(
        value = post.draft.text,
        onValueChange = onTextChange,
        modifier = Modifier
          .fillMaxWidth()
          .then(
            if (focusRequester != null) Modifier.focusRequester(focusRequester)
            else Modifier
          ),
        textStyle = MaterialTheme.typography.bodyLarge.copy(
          color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { innerTextField ->
          Box {
            if (post.draft.text.isEmpty()) {
              Text(
                text = if (index == 0) "What's up?" else "Continue thread...",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
              )
            }
            innerTextField()
          }
        },
      )
    }
  }
}

@Composable
private fun ThreadConnector() {
  Box(
    modifier = Modifier
      .padding(start = 32.dp)
      .width(2.dp)
      .height(16.dp)
      .background(MaterialTheme.colorScheme.outlineVariant),
  )
}

@Composable
private fun ReplyPreview(reply: ReplyRef) {
  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp),
    shape = RoundedCornerShape(8.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Text(
        text = "Replying to @${reply.parentAuthorHandle}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
      )
      if (reply.parentText.isNotBlank()) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = reply.parentText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun QuotePreview(quote: QuoteRef) {
  Card(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Text(
        text = buildAnnotatedString {
          withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(quote.authorDisplayName ?: quote.authorHandle)
          }
          append(" @${quote.authorHandle}")
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (quote.text.isNotBlank()) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = quote.text,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun ComposerToolbar(
  graphemeCount: Int,
  maxGraphemes: Int,
  isOverLimit: Boolean,
  canAddImage: Boolean,
  onAddImage: () -> Unit,
  onToggleLanguage: () -> Unit,
  onToggleContentWarning: () -> Unit,
  hasContentWarning: Boolean,
  canAddToThread: Boolean,
  onAddThread: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 8.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      // Add image
      IconButton(
        onClick = onAddImage,
        enabled = canAddImage,
      ) {
        Icon(
          imageVector = Icons.Default.Image,
          contentDescription = "Add image",
          tint = if (canAddImage) {
            MaterialTheme.colorScheme.primary
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
          },
        )
      }

      // Language
      IconButton(onClick = onToggleLanguage) {
        Icon(
          imageVector = Icons.Default.Language,
          contentDescription = "Language",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      // Content warning
      IconButton(onClick = onToggleContentWarning) {
        Icon(
          imageVector = Icons.Default.Warning,
          contentDescription = "Content warning",
          tint = if (hasContentWarning) {
            MaterialTheme.colorScheme.error
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
        )
      }

      // Add thread post
      if (canAddToThread) {
        IconButton(onClick = onAddThread) {
          Icon(
            imageVector = Icons.Default.Add,
            contentDescription = "Add to thread",
            tint = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }

    // Character count
    CharacterCountIndicator(
      current = graphemeCount,
      max = maxGraphemes,
    )
  }
}

@Composable
private fun CharacterCountIndicator(
  current: Int,
  max: Int,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val remaining = max - current
  val color = when {
    remaining < 0 -> MaterialTheme.colorScheme.error
    remaining < 20 -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
    remaining < 50 -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
  }

  Text(
    text = "$remaining",
    style = MaterialTheme.typography.labelMedium,
    color = color,
    modifier = modifier.padding(horizontal = spacing.small),
  )
}

@Composable
private fun AltTextDialog(
  currentAltText: String,
  onSave: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var text by remember { mutableStateOf(currentAltText) }
  val spacing = CatbirdTheme.spacing

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Image Description") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(spacing.medium)) {
        Text(
          text = "Describe this image for people who use screen readers.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CatbirdTextField(
          value = text,
          onValueChange = { text = it },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("Description") },
          placeholder = { Text("Describe the image...") },
          minLines = 3,
          maxLines = 6,
        )
      }
    },
    confirmButton = {
      Button(onClick = { onSave(text) }) {
        Text("Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel")
      }
    },
  )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LanguagePickerSheet(
  selected: List<String>,
  onDismiss: () -> Unit,
  onConfirm: (List<String>) -> Unit,
) {
  var selection by remember { mutableStateOf(selected.toSet()) }
  val spacing = CatbirdTheme.spacing

  val commonLanguages = listOf(
    "en" to "English",
    "es" to "Español",
    "pt" to "Português",
    "fr" to "Français",
    "de" to "Deutsch",
    "ja" to "日本語",
    "ko" to "한국어",
    "zh" to "中文",
    "it" to "Italiano",
    "nl" to "Nederlands",
    "ru" to "Русский",
    "ar" to "العربية",
    "hi" to "हिन्दी",
    "tr" to "Türkçe",
    "pl" to "Polski",
  )

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(
          start = spacing.large,
          end = spacing.large,
          top = spacing.medium,
          bottom = spacing.large,
        ),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Text(
        text = "Post Language",
        style = MaterialTheme.typography.titleMedium,
      )
      Text(
        text = "Select the language(s) of this post.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
        verticalArrangement = Arrangement.spacedBy(spacing.small),
      ) {
        commonLanguages.forEach { (code, name) ->
          FilterChip(
            selected = code in selection,
            onClick = {
              selection = if (code in selection) selection - code else selection + code
            },
            label = { Text("$name ($code)") },
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CatbirdButton(
          text = "Cancel",
          onClick = onDismiss,
          style = CatbirdButtonStyle.Text,
        )
        Spacer(modifier = Modifier.width(spacing.small))
        CatbirdButton(
          text = "Done",
          onClick = { onConfirm(selection.toList()) },
          style = CatbirdButtonStyle.Tonal,
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ContentWarningSheet(
  selected: List<String>,
  onDismiss: () -> Unit,
  onConfirm: (List<String>) -> Unit,
) {
  var selection by remember { mutableStateOf(selected.toSet()) }
  val spacing = CatbirdTheme.spacing

  val contentLabels = listOf(
    "sexual" to "Suggestive",
    "nudity" to "Nudity",
    "porn" to "Pornography",
    "gore" to "Violence / Gore",
  )

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(
          start = spacing.large,
          end = spacing.large,
          top = spacing.medium,
          bottom = spacing.large,
        ),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Text(
        text = "Content Warning",
        style = MaterialTheme.typography.titleMedium,
      )
      Text(
        text = "Add a content warning to this post.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
        verticalArrangement = Arrangement.spacedBy(spacing.small),
      ) {
        contentLabels.forEach { (value, label) ->
          FilterChip(
            selected = value in selection,
            onClick = {
              selection = if (value in selection) selection - value else selection + value
            },
            label = { Text(label) },
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CatbirdButton(
          text = "Remove Warning",
          onClick = { onConfirm(emptyList()) },
          style = CatbirdButtonStyle.Text,
        )
        Spacer(modifier = Modifier.width(spacing.small))
        CatbirdButton(
          text = "Apply",
          onClick = { onConfirm(selection.toList()) },
          enabled = selection.isNotEmpty(),
          style = CatbirdButtonStyle.Tonal,
        )
      }
    }
  }
}
