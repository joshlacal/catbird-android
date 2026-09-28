package blue.catbird.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.ui.components.AvatarImage

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewConversationScreen(
    onBack: () -> Unit,
    onConversationCreated: (String) -> Unit,
    onBlueskyConversationCreated: (String) -> Unit = {},
    onInvitationNoteDraftCreated: (String) -> Unit = {},
    viewModel: NewConversationViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.createdConversationId) {
        uiState.createdConversationId?.let { id ->
            onConversationCreated(id)
        }
    }

    LaunchedEffect(uiState.invitationNoteDraftToOpen) {
        uiState.invitationNoteDraftToOpen?.let(onInvitationNoteDraftCreated)
    }

    LaunchedEffect(uiState.createdBlueskyConvoId) {
        uiState.createdBlueskyConvoId?.let { id ->
            onBlueskyConversationCreated(id)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New Conversation", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Segmented control: Encrypted (MLS) | Bluesky DM
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = uiState.kind == ChatKind.MLS,
                    enabled = uiState.createdGroupId == null && !uiState.invitationNote && !uiState.requestInputFrozen && !uiState.isCreating,
                    onClick = { viewModel.setKind(ChatKind.MLS) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                ) {
                    Text("Encrypted (MLS)")
                }
                SegmentedButton(
                    selected = uiState.kind == ChatKind.BLUESKY,
                    enabled = uiState.createdGroupId == null && !uiState.invitationNote && !uiState.requestInputFrozen && !uiState.isCreating,
                    onClick = { viewModel.setKind(ChatKind.BLUESKY) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                ) {
                    Text("Bluesky DM")
                }
            }

            // Search field
            OutlinedTextField(
                value = uiState.query,
                onValueChange = viewModel::updateQuery,
                label = { Text("Search people") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = uiState.createdGroupId == null && !uiState.invitationNote && !uiState.requestInputFrozen && !uiState.isCreating,
                shape = RoundedCornerShape(16.dp),
            )

            // Error
            uiState.error?.let { error ->
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            if (uiState.kind == ChatKind.MLS) {
                // Selected participants chips
                if (uiState.selectedParticipants.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        uiState.selectedParticipants.forEach { participant ->
                            InputChip(
                                selected = true,
                                onClick = { viewModel.removeParticipant(participant.did) },
                                label = { Text(participant.displayName ?: "@${participant.handle}") },
                                avatar = {
                                    AvatarImage(
                                        avatarUrl = participant.avatarUrl,
                                        displayName = participant.displayName,
                                        size = 24.dp,
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Remove",
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                colors = InputChipDefaults.inputChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                            )
                        }
                    }
                }

                // Group name (show when 2+ participants selected)
                if (uiState.selectedParticipants.size >= 2) {
                    OutlinedTextField(
                        value = uiState.groupName,
                        onValueChange = viewModel::updateGroupName,
                        label = { Text("Group name (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )
                }

                val directDraft = uiState.selectedParticipants.size == 1 ||
                    (uiState.selectedParticipants.isEmpty() && uiState.requestDraftId != null)
                if (directDraft) {
                    if (uiState.selectedParticipants.isEmpty()) {
                        uiState.requestRecipientDid?.let { Text("To: $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                    OutlinedTextField(
                        value = uiState.firstMessage,
                        onValueChange = viewModel::updateFirstMessage,
                        label = { Text("First message") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        readOnly = uiState.requestInputFrozen,
                        enabled = !uiState.isCreating,
                        supportingText = { Text("Your encrypted message will appear in their requests.") },
                    )
                }

                if (uiState.invitationNote) {
                    Text("Group invitation sent. This optional note is a separate encrypted message.", style = MaterialTheme.typography.bodySmall)
                }
                if (uiState.createdGroupId != null) {
                    Text("Group invitations sent", style = MaterialTheme.typography.titleMedium)
                    Text("You can send a separate encrypted note with each invitation.", style = MaterialTheme.typography.bodySmall)
                    uiState.selectedParticipants.forEach { participant ->
                        TextButton(onClick = { viewModel.writeCreatedGroupNote(participant.did) }, enabled = !uiState.isCreating) {
                            Text("Write note to ${participant.displayName ?: participant.handle}")
                        }
                    }
                    FilledTonalButton(onClick = viewModel::openCreatedGroup) { Text("Open group") }
                } else if (uiState.invitationNote && uiState.existingDirectId != null) {
                    FilledTonalButton(onClick = viewModel::sendInvitationNote,
                        enabled = !uiState.isCreating && !uiState.noteOutcomeUnknown) { Text("Send invitation note") }
                    TextButton(onClick = viewModel::openExistingDirect) { Text("Check conversation") }
                } else if (uiState.selectedParticipants.isNotEmpty() || directDraft) {
                    FilledTonalButton(
                        onClick = viewModel::createConversation,
                        enabled = !uiState.isCreating && !uiState.requestTerminal &&
                            (!directDraft || uiState.firstMessage.isNotBlank()),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        if (uiState.isCreating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(
                                if (directDraft && uiState.requestInputFrozen) "Check request"
                                else if (directDraft) "Send message request"
                                else "Create Group",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                    if (uiState.requestInputFrozen && !uiState.requestTerminal) {
                        TextButton(onClick = viewModel::cancelRequest, enabled = !uiState.isCreating) {
                            Text("Cancel request")
                        }
                    }
                    if (uiState.requestTerminal) {
                        TextButton(onClick = viewModel::newRequestAfterTerminal) { Text("Edit a new request") }
                    }
                }

                // MLS Search results
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (uiState.isSearching) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                    items(uiState.searchResults, key = { it.did }) { profile ->
                        MlsSearchResultRow(
                            profile = profile,
                            onClick = { viewModel.selectParticipant(profile) },
                        )
                    }
                }
            } else {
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
private fun MlsSearchResultRow(
    profile: TypeaheadProfile,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.displayName ?: profile.handle,
            size = 40.dp,
        )
        Column {
            profile.displayName?.let { name ->
                Text(name, style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "@${profile.handle}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
        modifier = Modifier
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
                text = if (profile.chatDisabled) "Can't be messaged" else "@${profile.handle}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
