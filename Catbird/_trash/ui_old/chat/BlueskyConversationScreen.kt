package blue.catbird.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.ui.chat.components.BlueskyMessageBubble
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun BlueskyConversationScreen(
  conversationId: String,
  onNavigateBack: () -> Unit,
  viewModel: BlueskyConversationViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val inputText by viewModel.inputText.collectAsStateWithLifecycle()
  val context = LocalContext.current

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> viewModel.startPolling()
        Lifecycle.Event.ON_PAUSE -> viewModel.stopPolling()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  when (val state = uiState) {
    is BlueskyConvoUiState.Loading -> {
      ConversationScaffold(
        title = "Loading…",
        subtitle = "Fetching the latest messages",
        onNavigateBack = onNavigateBack,
      ) { innerPadding ->
        CatbirdContentPane(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
        ) {
          LoadingView(message = "Loading conversation…")
        }
      }
    }

    is BlueskyConvoUiState.Error -> {
      ConversationScaffold(
        title = "Conversation",
        subtitle = "We couldn't load this thread",
        onNavigateBack = onNavigateBack,
      ) { innerPadding ->
        CatbirdContentPane(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
        ) {
          ErrorStateView(
            message = state.message,
            onRetry = viewModel::loadConversation,
          )
        }
      }
    }

    is BlueskyConvoUiState.Success -> {
      val userDid = viewModel.getUserDid()
      val otherParticipants = state.convo.members.filter { it.did != userDid }
      val title = state.convo.displayName(userDid)
      val avatarUrl = state.convo.otherAvatars(userDid).firstOrNull()

      ConversationContent(
        title = title,
        subtitle = conversationSubtitle(otherParticipants),
        avatarUrl = avatarUrl,
        messages = state.messages,
        hasMore = state.hasMoreMessages,
        isLoadingMore = state.isLoadingMore,
        inputText = inputText,
        convoMembers = state.convo.members.associate { it.did to it.avatarUrl },
        onNavigateBack = onNavigateBack,
        onInputChanged = viewModel::updateInputText,
        onSend = viewModel::sendMessage,
        onLoadMore = viewModel::loadMoreMessages,
        onDeleteMessage = viewModel::deleteMessage,
        onCopyMessage = { messageId ->
          viewModel.copyMessageText(messageId)?.let { text ->
            val clip = ClipData.newPlainText("message", text)
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
              .setPrimaryClip(clip)
          }
        },
      )
    }
  }
}

@Composable
private fun ConversationScaffold(
  title: String,
  subtitle: String,
  onNavigateBack: () -> Unit,
  content: @Composable (PaddingValues) -> Unit,
) {
  Scaffold(
    topBar = {
      ConversationTopBar(
        title = title,
        subtitle = subtitle,
        onNavigateBack = onNavigateBack,
        showAvatar = false,
      )
    },
    content = content,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationTopBar(
  title: String,
  subtitle: String,
  onNavigateBack: () -> Unit,
  avatarUrl: String? = null,
  showAvatar: Boolean = avatarUrl != null,
) {
  val spacing = CatbirdTheme.spacing

  TopAppBar(
    navigationIcon = {
      IconButton(onClick = onNavigateBack) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ArrowBack,
          contentDescription = "Back",
        )
      }
    },
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
      ) {
        if (showAvatar) {
          AvatarImage(
            avatarUrl = avatarUrl,
            displayName = title,
            size = 40.dp,
          )
        }

        Column {
          Text(
            text = title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium,
          )
          Text(
            text = subtitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    },
    colors = TopAppBarDefaults.topAppBarColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
      titleContentColor = MaterialTheme.colorScheme.onSurface,
      navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
    ),
  )
}

@Composable
private fun ConversationContent(
  title: String,
  subtitle: String,
  avatarUrl: String?,
  messages: List<BlueskyMessage>,
  hasMore: Boolean,
  isLoadingMore: Boolean,
  inputText: String,
  convoMembers: Map<String, String?>,
  onNavigateBack: () -> Unit,
  onInputChanged: (String) -> Unit,
  onSend: () -> Unit,
  onLoadMore: () -> Unit,
  onDeleteMessage: (String) -> Unit,
  onCopyMessage: (String) -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  val listState = rememberLazyListState()
  val messageCount = messages.size

  LaunchedEffect(messageCount) {
    if (messageCount > 0) {
      listState.animateScrollToItem(0)
    }
  }

  val shouldLoadMore by remember(listState, messages.size, hasMore, isLoadingMore) {
    derivedStateOf {
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      hasMore && !isLoadingMore && lastVisible >= messages.size - 5
    }
  }
  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) onLoadMore()
  }

  Scaffold(
    topBar = {
      ConversationTopBar(
        title = title,
        subtitle = subtitle,
        onNavigateBack = onNavigateBack,
        avatarUrl = avatarUrl,
        showAvatar = true,
      )
    },
    bottomBar = {
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level2,
        shadowElevation = CatbirdTheme.elevation.level2,
      ) {
        CatbirdContentPane(
          modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
        ) {
          MessageInputBar(
            text = inputText,
            onTextChanged = onInputChanged,
            onSend = onSend,
          )
        }
      }
    },
  ) { paddingValues ->
    CatbirdContentPane(
      modifier = Modifier
        .fillMaxSize()
        .padding(paddingValues),
    ) {
      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
        contentPadding = PaddingValues(
          start = spacing.small,
          end = spacing.small,
          top = spacing.large,
          bottom = spacing.large,
        ),
      ) {
        items(messages, key = { it.id }) { message ->
          MessageListItem(
            message = message,
            senderAvatarUrl = convoMembers[message.senderDid],
            onDeleteMessage = onDeleteMessage,
            onCopyMessage = onCopyMessage,
          )
        }

        if (isLoadingMore) {
          item(key = "conversation_loading_more") {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = spacing.small),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(24.dp))
            }
          }
        }

        item(key = "conversation_start") {
          ConversationStartCard(
            title = title,
            subtitle = subtitle,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageListItem(
  message: BlueskyMessage,
  senderAvatarUrl: String?,
  onDeleteMessage: (String) -> Unit,
  onCopyMessage: (String) -> Unit,
) {
  var showMenu by remember(message.id) { mutableStateOf(false) }

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .combinedClickable(
        onClick = {},
        onLongClick = {
          if (!message.isDeleted) {
            showMenu = true
          }
        },
      ),
  ) {
    BlueskyMessageBubble(
      message = message,
      senderAvatarUrl = senderAvatarUrl,
    )

    DropdownMenu(
      expanded = showMenu,
      onDismissRequest = { showMenu = false },
      modifier = Modifier.align(
        if (message.isFromMe) Alignment.TopEnd else Alignment.TopStart,
      ),
    ) {
      if (!message.isDeleted) {
        DropdownMenuItem(
          text = { Text("Copy") },
          onClick = {
            onCopyMessage(message.id)
            showMenu = false
          },
        )
        if (message.isFromMe) {
          DropdownMenuItem(
            text = { Text("Delete") },
            onClick = {
              onDeleteMessage(message.id)
              showMenu = false
            },
          )
        }
      }
    }
  }
}

@Composable
private fun ConversationStartCard(
  title: String,
  subtitle: String,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = spacing.medium, vertical = spacing.small),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level1,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
    ) {
      Text(
        text = "Start of conversation",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
      )
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun MessageInputBar(
  text: String,
  onTextChanged: (String) -> Unit,
  onSend: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(
        start = spacing.screenHorizontal,
        end = spacing.screenHorizontal,
        top = spacing.medium,
        bottom = spacing.medium,
      ),
    verticalAlignment = Alignment.Bottom,
    horizontalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    CatbirdTextField(
      value = text,
      onValueChange = onTextChanged,
      modifier = Modifier.weight(1f),
      placeholder = { Text("Write a message") },
      maxLines = 5,
    )

    CatbirdButton(
      text = "Send",
      onClick = onSend,
      enabled = text.isNotBlank(),
      modifier = Modifier.align(Alignment.Bottom),
      leadingIcon = {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.Send,
          contentDescription = null,
        )
      },
    )
  }
}

private fun conversationSubtitle(otherParticipants: List<BlueskyProfile>): String {
  return when (otherParticipants.size) {
    0 -> "Direct message"
    1 -> "@${otherParticipants.first().handle}"
    else -> "${otherParticipants.size} participants"
  }
}
