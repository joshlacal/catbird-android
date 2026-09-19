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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.AvatarImage
import blue.catbird.domain.model.TypeaheadProfile

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddMemberScreen(
    onBack: () -> Unit,
    onAdded: () -> Unit,
    onWriteNote: (String) -> Unit,
    viewModel: AddMemberViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.noteDraftID) {
        uiState.noteDraftID?.let(onWriteNote)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add Member", style = MaterialTheme.typography.titleLarge) },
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
            if (uiState.didAdd) {
                Text("Group invitation sent", style = MaterialTheme.typography.titleMedium)
                Text("You can add a separate encrypted note. The invitation is already sent.")
                uiState.selectedParticipants.forEach { participant ->
                    TextButton(onClick = { viewModel.writeInvitationNote(participant.did) }, enabled = !uiState.isAdding) {
                        Text("Write note to ${participant.displayName ?: participant.handle}")
                    }
                }
                TextButton(onClick = onAdded) { Text("Done") }
            } else if (uiState.selectedParticipants.isNotEmpty()) {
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

            OutlinedTextField(
                enabled = !uiState.didAdd && !uiState.isAdding,
                value = uiState.query,
                onValueChange = viewModel::updateQuery,
                label = { Text("Search people") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
            )

            uiState.error?.let { error ->
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            if (uiState.selectedParticipants.isNotEmpty() && !uiState.didAdd) {
                FilledTonalButton(
                    onClick = viewModel::addMembers,
                    enabled = !uiState.isAdding,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    if (uiState.isAdding) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(
                            if (uiState.selectedParticipants.size == 1) "Add Member"
                            else "Add ${uiState.selectedParticipants.size} Members",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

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
                    SearchResultRow(
                        profile = profile,
                        onClick = { viewModel.selectParticipant(profile) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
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
