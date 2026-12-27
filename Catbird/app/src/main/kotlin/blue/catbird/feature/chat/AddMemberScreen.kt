package blue.catbird.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.chat.components.ParticipantPickerActionButton
import blue.catbird.feature.chat.components.ParticipantPickerError
import blue.catbird.feature.chat.components.ParticipantSearchField
import blue.catbird.feature.chat.components.ParticipantSearchResults
import blue.catbird.feature.chat.components.SelectedParticipantChips
import blue.catbird.ui.insets.nestedScaffoldImePadding

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddMemberScreen(
    onBack: () -> Unit,
    onAdded: () -> Unit,
    viewModel: AddMemberViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.didAdd) {
        if (uiState.didAdd) onAdded()
    }

    Scaffold(
        modifier = Modifier.nestedScaffoldImePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.chat_add_member), style = MaterialTheme.typography.titleLarge) },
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
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SelectedParticipantChips(
                participants = uiState.selectedParticipants,
                onRemove = viewModel::removeParticipant,
            )

            ParticipantSearchField(query = uiState.query, onQueryChange = viewModel::updateQuery)

            ParticipantPickerError(uiState.error)

            if (uiState.selectedParticipants.isNotEmpty()) {
                ParticipantPickerActionButton(
                    label =
                        if (uiState.selectedParticipants.size == 1) {
                            "Add Member"
                        } else {
                            "Add ${uiState.selectedParticipants.size} Members"
                        },
                    isLoading = uiState.isAdding,
                    onClick = viewModel::addMembers,
                )
            }

            ParticipantSearchResults(
                results = uiState.searchResults,
                isSearching = uiState.isSearching,
                onSelect = viewModel::selectParticipant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
