package blue.catbird.ui.conversation.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.conversation.GroupMemberUiModel
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberActionsSheet(
    member: GroupMemberUiModel,
    isCurrentUserAdmin: Boolean,
    onDismiss: () -> Unit,
    onViewProfile: () -> Unit,
    onPromote: () -> Unit,
    onDemote: () -> Unit,
    onRemove: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    var showRemoveConfirmation by remember { mutableStateOf(false) }
    val spacing = CatbirdTheme.spacing

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.large)
                .padding(bottom = spacing.xxxLarge),
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = CatbirdTheme.elevation.level1,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.large, vertical = spacing.large),
                ) {
                    AvatarImage(
                        avatarUrl = member.avatarUrl,
                        displayName = member.displayName,
                        size = 52.dp,
                    )

                    Spacer(modifier = Modifier.width(spacing.large))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = member.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (member.isAdmin) {
                                Spacer(modifier = Modifier.width(spacing.small))
                                InlineRoleBadge(
                                    label = "Admin",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        Text(
                            text = member.handle?.let { "@$it" } ?: member.did,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.large))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(spacing.medium))

            SheetActionRow(
                icon = Icons.Default.Person,
                label = "View Profile",
                onClick = {
                    onViewProfile()
                    onDismiss()
                },
            )

            if (isCurrentUserAdmin && !member.isCurrentUser) {
                if (!member.isAdmin) {
                    SheetActionRow(
                        icon = Icons.Default.ArrowUpward,
                        label = "Promote to Admin",
                        onClick = {
                            onPromote()
                            onDismiss()
                        },
                    )
                }

                if (member.isAdmin) {
                    SheetActionRow(
                        icon = Icons.Default.ArrowDownward,
                        label = "Demote from Admin",
                        onClick = {
                            onDemote()
                            onDismiss()
                        },
                    )
                }

                SheetActionRow(
                    icon = Icons.Default.PersonRemove,
                    label = "Remove from Group",
                    isDestructive = true,
                    onClick = { showRemoveConfirmation = true },
                )
            }
        }
    }

    if (showRemoveConfirmation) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirmation = false },
            title = { Text("Remove Member") },
            text = {
                Text("Are you sure you want to remove ${member.displayName} from this conversation?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveConfirmation = false
                        onRemove()
                        onDismiss()
                    },
                ) {
                    Text(
                        "Remove",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirmation = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun InlineRoleBadge(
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

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    val spacing = CatbirdTheme.spacing
    val contentColor = if (isDestructive) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = spacing.xSmall),
        shape = MaterialTheme.shapes.large,
        color = if (isDestructive) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = spacing.large, vertical = spacing.large),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(spacing.large))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = contentColor,
            )
        }
    }
}
