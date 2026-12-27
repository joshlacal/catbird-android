package blue.catbird.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.feature.chat.components.ParticipantPickerActionButton
import blue.catbird.feature.chat.components.ParticipantPickerError
import blue.catbird.feature.chat.components.ParticipantSearchField
import blue.catbird.feature.chat.components.ParticipantSearchResults
import blue.catbird.feature.chat.components.SelectedParticipantChips
import blue.catbird.ui.components.AvatarImage

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewConversationScreen(
    onBack: () -> Unit,
    onConversationCreated: (String) -> Unit,
    onBlueskyConversationCreated: (String) -> Unit = {},
    viewModel: NewConversationViewModel = hiltViewModel(),
    recipientDid: String? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(recipientDid) {
        recipientDid?.let(viewModel::preselectRecipient)
    }

    LaunchedEffect(uiState.createdConversationId) {
        uiState.createdConversationId?.let { id ->
            onConversationCreated(id)
        }
    }

    LaunchedEffect(uiState.createdBlueskyConvoId) {
        uiState.createdBlueskyConvoId?.let { id ->
            onBlueskyConversationCreated(id)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.chat_new_conversation), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Segmented control: Encrypted | Bluesky DM
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = uiState.kind == ChatKind.MLS,
                    onClick = { viewModel.setKind(ChatKind.MLS) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    enabled = uiState.encryptedAvailable || uiState.kind == ChatKind.MLS,
                ) {
                    Text(stringResource(R.string.chat_encrypted))
                }
                SegmentedButton(
                    selected = uiState.kind == ChatKind.BLUESKY,
                    onClick = { viewModel.setKind(ChatKind.BLUESKY) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                ) {
                    Text(stringResource(R.string.chat_bluesky_dm))
                }
            }
            if (!uiState.encryptedAvailable) {
                uiState.encryptedUnavailableMessage?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("new_chat_encrypted_unavailable_note"),
                    )
                }
            }

            ParticipantSearchField(query = uiState.query, onQueryChange = viewModel::updateQuery)

            ParticipantPickerError(uiState.error)

            SelectedParticipantChips(
                participants = uiState.selectedParticipants,
                onRemove = viewModel::removeParticipant,
            )

            if (uiState.kind == ChatKind.MLS) {
                // Group name (show when 2+ participants selected)
                if (uiState.selectedParticipants.size >= 2) {
                    OutlinedTextField(
                        value = uiState.groupName,
                        onValueChange = viewModel::updateGroupName,
                        label = { Text(stringResource(R.string.chat_group_name_optional)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )
                }

                if (uiState.selectedParticipants.isNotEmpty()) {
                    ParticipantPickerActionButton(
                        label = if (uiState.selectedParticipants.size == 1) "Start Chat" else "Create Group",
                        isLoading = uiState.isCreating,
                        onClick = viewModel::createConversation,
                    )
                }

                ParticipantSearchResults(
                    results = uiState.searchResults,
                    isSearching = uiState.isSearching,
                    onSelect = viewModel::selectParticipant,
                    modifier = Modifier.weight(1f),
                )
            } else {
                uiState.selectedParticipants.singleOrNull()?.let { recipient ->
                    ParticipantPickerActionButton(
                        label = "Start Chat",
                        isLoading = uiState.isCreating,
                        onClick = { viewModel.startBlueskyDm(recipient.did) },
                    )
                }

                // Bluesky DM Search results (1:1)
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (uiState.isSearching || uiState.isCreating) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                    items(uiState.bskySearchResults, key = { it.did }) { profile ->
                        BlueskySearchResultRow(
                            profile = profile,
                            onClick = {
                                if (!profile.chatDisabled) {
                                    viewModel.startBlueskyDm(profile.did)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BlueskySearchResultRow(
    profile: BlueskyProfile,
    onClick: () -> Unit,
) {
    val alpha = if (profile.chatDisabled) 0.5f else 1f

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .alpha(alpha)
                .clickable(enabled = !profile.chatDisabled, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.effectiveDisplayName,
            size = 40.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.effectiveDisplayName,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = if (profile.chatDisabled) stringResource(R.string.chat_can_t_be_messaged) else "@${profile.handle}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
