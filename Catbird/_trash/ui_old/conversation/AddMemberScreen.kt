package blue.catbird.ui.conversation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun AddMemberScreen(
    conversationId: String,
    onNavigateBack: () -> Unit,
    viewModel: AddMemberViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val spacing = CatbirdTheme.spacing

    LaunchedEffect(uiState.addSuccess) {
        if (uiState.addSuccess) {
            onNavigateBack()
        }
    }

    CatbirdScreenScaffold(
        title = "Add Members",
        onNavigateBack = onNavigateBack,
        centerAlignedTopBar = false,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            CatbirdTextField(
                value = uiState.searchQuery,
                onValueChange = viewModel::onSearchQueryChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal),
                placeholder = { Text("Search by name or handle") },
                leadingIcon = { androidx.compose.material3.Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                supportingText = if (uiState.error != null) {
                    {
                        Text(
                            text = uiState.error ?: "",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    null
                },
            )

            Spacer(modifier = Modifier.height(spacing.medium))

            if (uiState.isAdding) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.screenHorizontal),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    tonalElevation = CatbirdTheme.elevation.level1,
                ) {
                    androidx.compose.foundation.layout.Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.medium),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(spacing.large),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Spacer(modifier = Modifier.width(spacing.medium))
                        Text(
                            text = "Adding member…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(spacing.medium))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    uiState.searchQuery.isBlank() -> {
                        EmptyStateView(
                            title = "Search for people",
                            subtitle = "Find members by name or handle to add them to this conversation.",
                            icon = Icons.Default.Search,
                        )
                    }
                    uiState.isSearching -> {
                        LoadingView(message = "Searching people…")
                    }
                    uiState.searchResults.isEmpty() -> {
                        EmptyStateView(
                            title = "No matches found",
                            subtitle = "Try a different name, handle, or DID.",
                            icon = Icons.Default.Search,
                        )
                    }
                    else -> {
                        androidx.compose.foundation.lazy.LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.small),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                start = spacing.screenHorizontal,
                                end = spacing.screenHorizontal,
                                bottom = spacing.xxxLarge,
                            ),
                        ) {
                            items(
                                items = uiState.searchResults,
                                key = { it.did },
                            ) { result ->
                                SearchResultCard(
                                    result = result,
                                    onClick = {
                                        if (!result.isAlreadyMember && !uiState.isAdding) {
                                            viewModel.addMember(result.did)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    result: SearchResultUiModel,
    onClick: () -> Unit,
) {
    val spacing = CatbirdTheme.spacing
    val isAlreadyMember = result.isAlreadyMember
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (isAlreadyMember) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        UserRow(
            displayName = result.displayName ?: result.handle,
            handle = "@${result.handle}",
            avatarUrl = result.avatarUrl,
            onClick = onClick,
            trailing = {
                SearchResultBadge(
                    label = if (isAlreadyMember) "In group" else "Add",
                    containerColor = if (isAlreadyMember) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = if (isAlreadyMember) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                )
            },
            modifier = Modifier.padding(horizontal = spacing.small, vertical = spacing.xSmall),
        )
    }
}

@Composable
private fun SearchResultBadge(
    label: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = containerColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(
                horizontal = CatbirdTheme.spacing.medium,
                vertical = CatbirdTheme.spacing.xSmall,
            ),
        )
    }
}
