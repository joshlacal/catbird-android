package blue.catbird.ui.moderation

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.MutedWord
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MutedWordsScreen(
    onNavigateBack: () -> Unit,
    viewModel: MutedWordsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val spacing = CatbirdTheme.spacing
    val elevation = CatbirdTheme.elevation

    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.onEvent(MutedWordsUiEvent.DismissError)
        }
    }

    CatbirdScreenScaffold(
        title = "Muted Words",
        onNavigateBack = onNavigateBack,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize()
        ) {
            // Add word section
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = spacing.screenHorizontal,
                            vertical = spacing.large,
                        ),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    elevation = CardDefaults.cardElevation(
                        defaultElevation = elevation.level1
                    ),
                ) {
                    Column(modifier = Modifier.padding(spacing.cardPadding)) {
                        Text(
                            text = "Add Muted Word",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(spacing.small))
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CatbirdTextField(
                                value = uiState.newWordInput,
                                onValueChange = {
                                    viewModel.onEvent(MutedWordsUiEvent.UpdateInput(it))
                                },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Enter word or phrase") },
                                singleLine = true,
                            )
                            Spacer(Modifier.width(spacing.small))
                            IconButton(
                                onClick = { viewModel.onEvent(MutedWordsUiEvent.AddWord) },
                                enabled = uiState.canAdd
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Add")
                            }
                        }
                        Spacer(Modifier.height(spacing.small))
                        Text(
                            text = "Apply to:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(spacing.xSmall))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(spacing.small),
                            verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
                        ) {
                            FilterChip(
                                selected = MutedWord.TARGET_CONTENT in uiState.selectedTargets,
                                onClick = {
                                    viewModel.onEvent(
                                        MutedWordsUiEvent.ToggleTarget(MutedWord.TARGET_CONTENT)
                                    )
                                },
                                label = { Text("Text content") }
                            )
                            FilterChip(
                                selected = MutedWord.TARGET_TAG in uiState.selectedTargets,
                                onClick = {
                                    viewModel.onEvent(
                                        MutedWordsUiEvent.ToggleTarget(MutedWord.TARGET_TAG)
                                    )
                                },
                                label = { Text("Tags") }
                            )
                        }
                    }
                }
            }

            if (uiState.words.isEmpty()) {
                item {
                    EmptyModerationList(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        icon = Icons.Default.TextFields,
                        title = "No Muted Words",
                        subtitle = "Posts containing muted words will be hidden."
                    )
                }
            } else {
                item {
                    Text(
                        text = "Muted Words (${uiState.words.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(
                            horizontal = spacing.screenHorizontal,
                            vertical = spacing.small,
                        )
                    )
                }

                items(
                    items = uiState.words,
                    key = { it.value }
                ) { word ->
                    MutedWordRow(
                        word = word,
                        onDelete = {
                            viewModel.onEvent(MutedWordsUiEvent.DeleteWord(word.value))
                        }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun MutedWordRow(
    word: MutedWord,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = CatbirdTheme.spacing
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = spacing.screenHorizontal,
                vertical = spacing.medium,
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = word.value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = word.targets.joinToString(", ") { target ->
                    when (target) {
                        MutedWord.TARGET_CONTENT -> "Text"
                        MutedWord.TARGET_TAG -> "Tags"
                        else -> target
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Default.Close,
                contentDescription = "Remove",
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
