package blue.catbird.ui.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun MessageComposer(
    conversationId: String,
    userDID: String,
    modifier: Modifier = Modifier,
    viewModel: MessageComposerViewModel = hiltViewModel()
) {
    val spacing = CatbirdTheme.spacing
    LaunchedEffect(conversationId, userDID) {
        viewModel.initialize(conversationId, userDID)
    }

    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            val result = snackbarHostState.showSnackbar(
                message = error.displayMessage,
                actionLabel = if (error.canRetry) "Retry" else null,
                withDismissAction = true,
            )

            when (result) {
                SnackbarResult.ActionPerformed -> viewModel.retry()
                SnackbarResult.Dismissed -> viewModel.clearError()
            }
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
        AnimatedVisibility(
            visible = uiState.attachments.isNotEmpty(),
            enter = slideInVertically() + fadeIn(),
            exit = slideOutVertically() + fadeOut(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
                Text(
                    text = "Attachments",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AttachmentsRow(
                    attachments = uiState.attachments,
                    onRemove = { viewModel.removeAttachment(it) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        AnimatedVisibility(visible = uiState.isSending) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = CatbirdTheme.elevation.level2,
            shadowElevation = CatbirdTheme.elevation.level2,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.medium),
                verticalArrangement = Arrangement.spacedBy(spacing.small),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(spacing.small),
                ) {
                    AttachmentActionButton(
                        enabled = !uiState.isSending && uiState.canAddAttachment,
                        onClick = { /* TODO Phase 3/4: Show attachment picker */ },
                    )

                    CatbirdTextField(
                        value = uiState.text,
                        onValueChange = { viewModel.updateText(it) },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message") },
                        enabled = !uiState.isSending,
                        maxLines = 6,
                    )

                    SendActionButton(
                        isSending = uiState.isSending,
                        canSend = uiState.canSend,
                        onSend = viewModel::sendMessage,
                    )
                }

                ComposerSupportingRow(
                    isDraft = uiState.isDraft && !uiState.isSending,
                    count = uiState.characterCount,
                    maxCount = ComposerUiState.MAX_MESSAGE_LENGTH,
                    isOverLimit = uiState.isOverLimit,
                )
            }
        }

        SnackbarHost(hostState = snackbarHostState)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageComposerSheet(
    conversationId: String,
    userDID: String,
    onDismiss: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
) {
    val spacing = CatbirdTheme.spacing

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    bottom = spacing.large,
                ),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
                    Text(
                        text = "Compose message",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Draft a message without leaving your current conversation.",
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

            MessageComposer(
                conversationId = conversationId,
                userDID = userDID,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AttachmentActionButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = "Add attachment",
        )
    }
}

@Composable
private fun SendActionButton(
    isSending: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
) {
    CatbirdButton(
        text = if (isSending) "Sending…" else "Send",
        onClick = onSend,
        enabled = canSend,
        leadingIcon = {
            if (isSending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Send,
                    contentDescription = null,
                )
            }
        },
    )
}

@Composable
private fun ComposerSupportingRow(
    isDraft: Boolean,
    count: Int,
    maxCount: Int,
    isOverLimit: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isDraft) "Draft saved" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CharacterCounter(
            count = count,
            maxCount = maxCount,
            isOverLimit = isOverLimit,
        )
    }
}

@Composable
private fun CharacterCounter(
    count: Int,
    maxCount: Int,
    isOverLimit: Boolean,
) {
    val color = when {
        isOverLimit -> MaterialTheme.colorScheme.error
        count > maxCount * 0.9 -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Text(
        text = "$count / $maxCount",
        style = MaterialTheme.typography.labelSmall,
        color = color,
    )
}

@Composable
private fun AttachmentsRow(
    attachments: List<Attachment>,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing

    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
        items(attachments, key = { it.id }) { attachment ->
            AttachmentCard(
                attachment = attachment,
                onRemove = { onRemove(attachment.id) },
            )
        }
    }
}

@Composable
private fun AttachmentCard(
    attachment: Attachment,
    onRemove: () -> Unit,
) {
    val spacing = CatbirdTheme.spacing
    val detailLine = attachment.mimeType.ifBlank {
        attachment.type.name.lowercase().replaceFirstChar { it.titlecase() }
    }

    Surface(
        modifier = Modifier.width(168.dp),
        shape = MaterialTheme.shapes.large,
        color = if (attachment.hasError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Box(modifier = Modifier.padding(spacing.medium)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
            ) {
                Text(
                    text = attachment.fileName,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detailLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                when (attachment.uploadState) {
                    UploadState.Uploading -> {
                        LinearProgressIndicator(
                            progress = { attachment.uploadProgress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    UploadState.Failed -> {
                        Text(
                            text = "Upload failed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    else -> Unit
                }
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(24.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove attachment",
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
fun InlineMessageComposer(
    conversationId: String,
    userDID: String,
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
        MessageComposer(
            conversationId = conversationId,
            userDID = userDID,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(spacing.small),
        )
    }
}
