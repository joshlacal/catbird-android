package blue.catbird.ui.conversation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.conversation.GroupMemberUiModel
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun MemberListItem(
    member: GroupMemberUiModel,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (member.isCurrentUser) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        UserRow(
            displayName = buildString {
                append(member.displayName)
                if (member.isCurrentUser) append(" (You)")
            },
            handle = member.handle?.let { "@$it" } ?: member.did,
            avatarUrl = member.avatarUrl,
            onClick = onClick,
            modifier = Modifier.padding(horizontal = spacing.small, vertical = spacing.xSmall),
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.small)) {
                    if (member.isAdmin) {
                        MemberRoleBadge(
                            label = "Admin",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    } else if (member.role.isNotBlank()) {
                        MemberRoleBadge(
                            label = member.role,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun MemberRoleBadge(
    label: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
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
