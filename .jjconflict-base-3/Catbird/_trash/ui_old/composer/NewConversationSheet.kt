package blue.catbird.ui.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewConversationSheet(
    onDismiss: () -> Unit,
    onConversationCreated: (String) -> Unit,
    userDID: String? = null,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
    viewModel: NewConversationViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val spacing = CatbirdTheme.spacing

    LaunchedEffect(userDID) {
        userDID?.let { viewModel.initialize(it) }
    }

    LaunchedEffect(Unit) {
        viewModel.conversationCreated.collect { conversationId ->
            onConversationCreated(conversationId)
            onDismiss()
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            val result = snackbarHostState.showSnackbar(
                message = error.displayMessage,
                actionLabel = if (error.canRetry) "Retry" else null,
                withDismissAction = true,
            )

            when (result) {
                SnackbarResult.ActionPerformed -> viewModel.retryCreate()
                SnackbarResult.Dismissed -> viewModel.clearError()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            SheetHeader(
                onDismiss = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal),
            )

            AnimatedVisibility(visible = uiState.isCreating) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.medium),
                contentPadding = PaddingValues(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    bottom = spacing.medium,
                ),
            ) {
                item {
                    ConversationDetailsCard(
                        title = uiState.title,
                        description = uiState.description,
                        isCreating = uiState.isCreating,
                        onTitleChanged = viewModel::updateTitle,
                        onDescriptionChanged = viewModel::updateDescription,
                    )
                }

                item {
                    MemberHeaderCard(
                        memberCountDisplay = uiState.memberCountDisplay,
                        canAddMembers = uiState.canAddMembers,
                    )
                }

                if (uiState.selectedMembers.isNotEmpty()) {
                    item {
                        SelectedMembersRow(
                            selectedMembers = uiState.selectedMembers,
                            searchResults = uiState.searchResults,
                            onRemove = { viewModel.removeMember(it) },
                        )
                    }
                }

                item {
                    SearchFieldCard(
                        query = uiState.searchQuery,
                        isSearching = uiState.isSearching,
                        enabled = !uiState.isCreating,
                        onQueryChanged = viewModel::updateSearchQuery,
                    )
                }

                if (uiState.isSearching && uiState.searchResults.isEmpty()) {
                    item {
                        LoadingView(
                            message = "Searching Bluesky users…",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else if (uiState.searchResults.isNotEmpty()) {
                    items(uiState.searchResults, key = { it.did }) { user ->
                        UserSearchResultItem(
                            user = user,
                            isSelected = uiState.selectedMembers.contains(user.did),
                            onToggle = { viewModel.toggleMember(user.did) },
                            enabled = !uiState.isCreating &&
                                (uiState.canAddMembers || uiState.selectedMembers.contains(user.did)),
                        )
                    }
                } else if (uiState.searchQuery.isBlank()) {
                    item {
                        SearchHintCard()
                    }
                } else {
                    item {
                        EmptyStateView(
                            title = "No people found",
                            subtitle = "Try another handle or display name.",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            CatbirdButton(
                text = if (uiState.isCreating) "Creating…" else "Create conversation",
                onClick = viewModel::createConversation,
                enabled = uiState.canCreate,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal),
                leadingIcon = {
                    if (uiState.isCreating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                        )
                    }
                },
            )

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(horizontal = spacing.screenHorizontal),
            )
        }
    }
}

@Composable
private fun SheetHeader(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
            Text(
                text = "New conversation",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Pick people, add an optional title, and create a fresh MLS thread.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        IconButton(onClick = onDismiss) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
            )
        }
    }
}

@Composable
private fun ConversationDetailsCard(
    title: String,
    description: String,
    isCreating: Boolean,
    onTitleChanged: (String) -> Unit,
    onDescriptionChanged: (String) -> Unit,
) {
    val spacing = CatbirdTheme.spacing

    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
                Text(
                    text = "Conversation details",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Titles and descriptions are optional, but helpful for shared groups.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            CatbirdTextField(
                value = title,
                onValueChange = onTitleChanged,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Title") },
                placeholder = { Text("Give your conversation a name") },
                supportingText = {
                    Text("${title.length} / ${NewConversationUiState.MAX_TITLE_LENGTH}")
                },
                singleLine = true,
                enabled = !isCreating,
                isError = title.length > NewConversationUiState.MAX_TITLE_LENGTH,
            )

            CatbirdTextField(
                value = description,
                onValueChange = onDescriptionChanged,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Description") },
                placeholder = { Text("What’s this conversation about?") },
                supportingText = {
                    Text("${description.length} / ${NewConversationUiState.MAX_DESCRIPTION_LENGTH}")
                },
                enabled = !isCreating,
                maxLines = 4,
                isError = description.length > NewConversationUiState.MAX_DESCRIPTION_LENGTH,
            )
        }
    }
}

@Composable
private fun MemberHeaderCard(
    memberCountDisplay: String,
    canAddMembers: Boolean,
) {
    val spacing = CatbirdTheme.spacing

    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
        ) {
            Text(
                text = "Members",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = memberCountDisplay,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.84f),
            )
            Text(
                text = if (canAddMembers) {
                    "Add at least ${NewConversationUiState.MIN_MEMBERS} person to create the conversation."
                } else {
                    "Member limit reached. Remove someone before adding another person."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.84f),
            )
        }
    }
}

@Composable
private fun SearchFieldCard(
    query: String,
    isSearching: Boolean,
    enabled: Boolean,
    onQueryChanged: (String) -> Unit,
) {
    val spacing = CatbirdTheme.spacing

    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
            Text(
                text = "Invite people",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            CatbirdTextField(
                value = query,
                onValueChange = onQueryChanged,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search users by handle or name") },
                singleLine = true,
                enabled = enabled,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = {
                    if (isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun SearchHintCard() {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(CatbirdTheme.spacing.large),
            verticalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.xSmall),
        ) {
            Text(
                text = "Search for members",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Type a handle or display name to find people to invite.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SelectedMembersRow(
    selectedMembers: List<String>,
    searchResults: List<UserSearchResult>,
    onRemove: (String) -> Unit,
) {
    val spacing = CatbirdTheme.spacing

    Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
        Text(
            text = "Selected members",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(spacing.small)) {
            items(selectedMembers, key = { it }) { did ->
                val user = searchResults.firstOrNull { it.did == did }
                SelectedMemberChip(
                    user = user,
                    did = did,
                    onRemove = { onRemove(did) },
                )
            }
        }
    }
}

@Composable
private fun SelectedMemberChip(
    user: UserSearchResult?,
    did: String,
    onRemove: () -> Unit,
) {
    val label = user?.effectiveDisplayName ?: did.take(12)
    val handle = user?.handle?.let { "@$it" } ?: did.take(18)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = CatbirdTheme.spacing.medium,
                vertical = CatbirdTheme.spacing.small,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = handle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(CatbirdTheme.spacing.small))
            IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove member",
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun UserSearchResultItem(
    user: UserSearchResult,
    isSelected: Boolean,
    onToggle: () -> Unit,
    enabled: Boolean = true,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        UserRow(
            displayName = user.effectiveDisplayName,
            handle = user.handle?.let { "@$it" } ?: user.did.take(18),
            avatarUrl = user.avatarUrl,
            onClick = onToggle,
            trailing = {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = if (enabled) { { onToggle() } } else null,
                    enabled = enabled,
                )
            },
            modifier = Modifier.clickable(enabled = enabled, onClick = onToggle),
        )
    }
}
