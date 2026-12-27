package blue.catbird.feature.chat.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.ui.components.AvatarImage

// Shared participant-picker building blocks for AddMemberScreen and the MLS branch of
// NewConversationScreen. Each screen keeps its own vertical ordering of these blocks.

/** Removable chips for the participants picked so far; renders nothing when [participants] is empty. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectedParticipantChips(
    participants: List<TypeaheadProfile>,
    onRemove: (did: String) -> Unit,
) {
    if (participants.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        participants.forEach { participant ->
            InputChip(
                selected = true,
                onClick = { onRemove(participant.did) },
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
                colors =
                    InputChipDefaults.inputChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
            )
        }
    }
}

@Composable
internal fun ParticipantSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text(stringResource(R.string.chat_search_people)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
    )
}

/** Error line under the search field; renders nothing when [error] is null. */
@Composable
internal fun ParticipantPickerError(error: String?) {
    error ?: return
    Text(
        error,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

/** Full-width confirm button that swaps its label for a spinner (and disables) while [isLoading]. */
@Composable
internal fun ParticipantPickerActionButton(
    label: String,
    isLoading: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = !isLoading,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        } else {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Search results with a leading spinner while [isSearching]. Callers pass `Modifier.weight(1f)`. */
@Composable
internal fun ParticipantSearchResults(
    results: List<TypeaheadProfile>,
    isSearching: Boolean,
    onSelect: (TypeaheadProfile) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (isSearching) {
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        }
        items(results, key = { it.did }) { profile ->
            ParticipantResultRow(
                profile = profile,
                onClick = { onSelect(profile) },
            )
        }
    }
}

@Composable
internal fun ParticipantResultRow(
    profile: TypeaheadProfile,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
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
