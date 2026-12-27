package blue.catbird.feature.composer.drafts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.repository.DraftSummary
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import kotlinx.coroutines.launch

data class DraftsPanelState(
    val drafts: List<DraftSummary> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val deletingDraftId: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftsSheet(
    state: DraftsPanelState,
    onRetry: () -> Unit,
    onDraftSelected: (DraftSummary) -> Unit,
    onDeleteDraft: (DraftSummary) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    hasUnsavedEdits: Boolean = false,
    pendingDraftSelection: DraftSummary? = null,
    isSavingDraft: Boolean = false,
    onSaveAndSwitch: () -> Unit = {},
    onDiscardAndSwitch: () -> Unit = {},
    onCancelSwitch: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var draftToDelete by remember { mutableStateOf<DraftSummary?>(null) }

    CatbirdModalBottomSheet(
        onDismissRequest = { if (!isSavingDraft) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
        ) {
            Text(
                text = stringResource(R.string.composer_drafts),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            when {
                state.isLoading && state.drafts.isEmpty() -> {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                state.errorMessage != null && state.drafts.isEmpty() -> {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = state.errorMessage,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(onClick = onRetry, shape = CircleShape) {
                            Text(stringResource(R.string.composer_try_again))
                        }
                    }
                }

                state.drafts.isEmpty() -> {
                    CatbirdEmptyState(
                        title = "No drafts saved yet",
                        message = "Unfinished posts you save will stay here until you are ready.",
                        companionSlot = {
                            CatbirdBirdCompanion(
                                size = 56.dp,
                                role = BirdRole.COMPANION,
                                mood = BirdMood.NEUTRAL,
                            )
                        },
                    )
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(420.dp),
                    ) {
                        items(state.drafts, key = { it.id }) { summary ->
                            DraftCard(
                                summary = summary,
                                isDeleting = state.deletingDraftId == summary.id,
                                onClick = {
                                    if (hasUnsavedEdits) {
                                        onDraftSelected(summary)
                                    } else {
                                        scope.launch {
                                            sheetState.hide()
                                            onDraftSelected(summary)
                                        }
                                    }
                                },
                                onDelete = { draftToDelete = summary },
                            )
                        }
                    }
                }
            }
        }
    }

    draftToDelete?.let { draft ->
        AlertDialog(
            onDismissRequest = { draftToDelete = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.composer_delete_draft), fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.composer_this_action_cannot_be_undone)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteDraft(draft)
                        draftToDelete = null
                    },
                    shape = CircleShape,
                ) {
                    Text(
                        text = stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { draftToDelete = null },
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (pendingDraftSelection != null) {
        ReplaceCurrentPostDialog(
            isSavingDraft = isSavingDraft,
            onSaveAndSwitch = onSaveAndSwitch,
            onDiscardAndSwitch = onDiscardAndSwitch,
            onCancel = onCancelSwitch,
        )
    }
}

@Composable
internal fun ReplaceCurrentPostDialog(
    isSavingDraft: Boolean,
    onSaveAndSwitch: () -> Unit,
    onDiscardAndSwitch: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!isSavingDraft) onCancel() },
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.composer_replace_current_post_title),
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.composer_replace_current_post_body),
            )
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSaveAndSwitch,
                    enabled = !isSavingDraft,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                ) {
                    Text(
                        text =
                            if (isSavingDraft) {
                                stringResource(R.string.composer_saving)
                            } else {
                                stringResource(R.string.composer_save_and_switch)
                            },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                TextButton(
                    onClick = onDiscardAndSwitch,
                    enabled = !isSavingDraft,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.composer_discard_and_switch),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                TextButton(
                    onClick = onCancel,
                    enabled = !isSavingDraft,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.common_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
private fun DraftCard(
    summary: DraftSummary,
    isDeleting: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(enabled = !isDeleting, onClick = onClick),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (summary.postCount > 1) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.composer_posts, summary.postCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }

                    if (summary.mediaCount > 0) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.composer_media, summary.mediaCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onDelete,
                    enabled = !isDeleting,
                ) {
                    if (isDeleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete draft",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = summary.previewText.ifBlank { stringResource(R.string.composer_no_text) },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            if (summary.hasMissingMedia) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.incomplete_draft_title),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
