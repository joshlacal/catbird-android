package blue.catbird.ui.conversation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.domain.model.Member

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReactionDetailsSheet(
    reactions: List<ReactionEntity>,
    members: List<Member>,
    currentUserDid: String?,
    onRemoveReaction: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState()

    // Group reactions by emoji, sorted by count descending
    val grouped = reactions
        .groupBy { it.emoji }
        .entries
        .sortedByDescending { it.value.size }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = "Reactions",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                grouped.forEach { (emoji, emojiReactions) ->
                    item(key = "header_$emoji") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            Text(
                                text = emoji,
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "${emojiReactions.size}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    items(
                        items = emojiReactions,
                        key = { "${it.senderDid}_${it.emoji}" }
                    ) { reaction ->
                        val member = members.find { it.did == reaction.senderDid }
                        val isCurrentUser = reaction.senderDid == currentUserDid

                        ReactorRow(
                            displayName = member?.effectiveDisplayName,
                            handle = member?.handle,
                            did = reaction.senderDid,
                            isCurrentUser = isCurrentUser,
                            emoji = emoji,
                            onRemove = { onRemoveReaction(emoji) }
                        )
                    }

                    item(key = "divider_$emoji") {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReactorRow(
    displayName: String?,
    handle: String?,
    did: String,
    isCurrentUser: Boolean,
    emoji: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        // Avatar placeholder
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(36.dp)
        ) {
            // Placeholder circle
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            if (!displayName.isNullOrEmpty()) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
            Text(
                text = if (!handle.isNullOrEmpty()) "@$handle" else truncatedDid(did),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (isCurrentUser) {
            TextButton(onClick = onRemove) {
                Text(
                    text = "Remove",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

private fun truncatedDid(did: String): String {
    return if (did.length > 24) {
        did.take(12) + "..." + did.takeLast(8)
    } else {
        did
    }
}
