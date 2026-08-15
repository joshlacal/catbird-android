package blue.catbird.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlueskyNewMessageScreen(
  onNavigateBack: () -> Unit,
  onNavigateToConversation: (String) -> Unit,
  viewModel: BlueskyNewMessageViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val spacing = CatbirdTheme.spacing

  LaunchedEffect(uiState.error) {
    uiState.error?.let {
      snackbarHostState.showSnackbar(it)
      viewModel.clearError()
    }
  }

  CatbirdScreenScaffold(
    title = "New message",
    onNavigateBack = onNavigateBack,
    snackbarHost = { SnackbarHost(snackbarHostState) },
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .imePadding()
        .navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      NewMessageHeaderCard(
        query = uiState.searchQuery,
        selectedRecipient = uiState.selectedRecipient,
        isSearching = uiState.isSearching,
        onQueryChanged = viewModel::updateSearchQuery,
        onClearRecipient = viewModel::clearRecipient,
        modifier = Modifier
          .fillMaxWidth()
          .padding(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = spacing.medium,
          ),
      )

      when {
        uiState.selectedRecipient == null && uiState.isSearching -> {
          SearchLoadingState(modifier = Modifier.weight(1f))
        }

        uiState.selectedRecipient == null && uiState.searchResults.isNotEmpty() -> {
          SearchResultsList(
            searchResults = uiState.searchResults,
            onSelectRecipient = viewModel::selectRecipient,
            modifier = Modifier.weight(1f),
          )
        }

        uiState.selectedRecipient == null && uiState.searchQuery.length >= 2 -> {
          SearchEmptyState(modifier = Modifier.weight(1f))
        }

        uiState.selectedRecipient == null -> {
          SearchHintState(modifier = Modifier.weight(1f))
        }

        else -> {
          SelectedRecipientState(
            recipient = uiState.selectedRecipient,
            modifier = Modifier.weight(1f),
          )
        }
      }

      if (uiState.selectedRecipient != null) {
        FirstMessageComposerCard(
          messageText = uiState.messageText,
          isSending = uiState.isSending,
          onMessageChanged = viewModel::updateMessageText,
          onSend = { viewModel.sendFirstMessage(onNavigateToConversation) },
          modifier = Modifier
            .fillMaxWidth()
            .padding(
              start = spacing.screenHorizontal,
              end = spacing.screenHorizontal,
              bottom = spacing.medium,
            ),
        )
      }
    }
  }
}

@Composable
private fun NewMessageHeaderCard(
  query: String,
  selectedRecipient: BlueskyProfile?,
  isSearching: Boolean,
  onQueryChanged: (String) -> Unit,
  onClearRecipient: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.primaryContainer,
    tonalElevation = CatbirdTheme.elevation.level2,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
        Text(
          text = "Start a direct conversation",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Text(
          text = "Search by handle or display name, then send the first message to open the thread.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
        )
      }

      RecipientField(
        query = query,
        selectedRecipient = selectedRecipient,
        isSearching = isSearching,
        onQueryChanged = onQueryChanged,
        onClearRecipient = onClearRecipient,
      )
    }
  }
}

@Composable
private fun RecipientField(
  query: String,
  selectedRecipient: BlueskyProfile?,
  isSearching: Boolean,
  onQueryChanged: (String) -> Unit,
  onClearRecipient: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
    Text(
      text = "To",
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
    )

    if (selectedRecipient != null) {
      Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.medium, vertical = spacing.small),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          AvatarImage(
            avatarUrl = selectedRecipient.avatarUrl,
            displayName = selectedRecipient.effectiveDisplayName,
            size = 40.dp,
          )
          Spacer(modifier = Modifier.width(spacing.medium))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = selectedRecipient.effectiveDisplayName,
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "@${selectedRecipient.handle}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          IconButton(onClick = onClearRecipient) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = "Clear recipient",
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
          }
        }
      }
    } else {
      CatbirdTextField(
        value = query,
        onValueChange = onQueryChanged,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Search by handle or name") },
        singleLine = true,
        leadingIcon = {
          Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
          )
        },
        trailingIcon = {
          if (isSearching) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          }
        },
      )
    }
  }
}

@Composable
private fun SearchResultsList(
  searchResults: List<BlueskyProfile>,
  onSelectRecipient: (BlueskyProfile) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(spacing.small),
    contentPadding = androidx.compose.foundation.layout.PaddingValues(
      start = spacing.screenHorizontal,
      end = spacing.screenHorizontal,
      bottom = spacing.large,
    ),
  ) {
    items(searchResults, key = { it.did }) { profile ->
      UserResultRow(
        profile = profile,
        onClick = { onSelectRecipient(profile) },
      )
    }
  }
}

@Composable
private fun UserResultRow(
  profile: BlueskyProfile,
  onClick: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level1,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = spacing.large, vertical = spacing.medium),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AvatarImage(
        avatarUrl = profile.avatarUrl,
        displayName = profile.effectiveDisplayName,
        size = 48.dp,
      )
      Spacer(modifier = Modifier.width(spacing.large))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = profile.effectiveDisplayName,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(spacing.xSmall))
        Text(
          text = "@${profile.handle}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        text = "Select",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
      )
    }
  }
}

@Composable
private fun SearchLoadingState(
  modifier: Modifier = Modifier,
) {
  LoadingStateCard(
    title = "Finding people…",
    subtitle = "We’re checking handles and display names that can receive chats.",
    modifier = modifier,
  )
}

@Composable
private fun SearchEmptyState(
  modifier: Modifier = Modifier,
) {
  LoadingStateCard(
    title = "No people found",
    subtitle = "Try a different handle or display name.",
    modifier = modifier,
    showProgress = false,
  )
}

@Composable
private fun SearchHintState(
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = spacing.screenHorizontal),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level1,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = spacing.large, vertical = spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      Text(
        text = "Search for someone",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = "Type at least two characters to search Bluesky handles and display names.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun SelectedRecipientState(
  recipient: BlueskyProfile?,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val selectedRecipient = recipient ?: return

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = spacing.screenHorizontal),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level1,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = spacing.large, vertical = spacing.large),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      AvatarImage(
        avatarUrl = selectedRecipient.avatarUrl,
        displayName = selectedRecipient.effectiveDisplayName,
        size = 72.dp,
      )
      Text(
        text = selectedRecipient.effectiveDisplayName,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = "@${selectedRecipient.handle}",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = "Your first message will reopen an existing DM if you already have one.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun FirstMessageComposerCard(
  messageText: String,
  isSending: Boolean,
  onMessageChanged: (String) -> Unit,
  onSend: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level2,
    shadowElevation = CatbirdTheme.elevation.level2,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
        Text(
          text = "First message",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "Conversations are created when you send.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      CatbirdTextField(
        value = messageText,
        onValueChange = onMessageChanged,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Write a message") },
        maxLines = 6,
      )

      CatbirdButton(
        text = if (isSending) "Sending…" else "Send message",
        onClick = onSend,
        enabled = messageText.isNotBlank() && !isSending,
        modifier = Modifier.fillMaxWidth(),
        leadingIcon = {
          if (isSending) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
            )
          } else {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.Send,
              contentDescription = null,
            )
          }
        },
      )
    }
  }
}

@Composable
private fun LoadingStateCard(
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
  showProgress: Boolean = true,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = spacing.screenHorizontal),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level1,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = spacing.large, vertical = spacing.large),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      if (showProgress) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
      }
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
