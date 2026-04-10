package blue.catbird.ui.conversation.components

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.services.mls.ReactionSummary

private val QUICK_EMOJIS = listOf("\uD83D\uDC4D", "\u2764\uFE0F", "\uD83D\uDE02", "\uD83D\uDE2E", "\uD83D\uDE22", "\uD83D\uDD25")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionBar(
    reactions: List<ReactionSummary>,
    onToggleReaction: (String) -> Unit,
    onLongPressReaction: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showPicker by remember { mutableStateOf(false) }

    if (reactions.isEmpty() && !showPicker) return

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.padding(top = 4.dp)
    ) {
        reactions.forEach { reaction ->
            ReactionPill(
                emoji = reaction.emoji,
                count = reaction.count,
                isReactedByCurrentUser = reaction.didCurrentUserReact,
                onClick = { onToggleReaction(reaction.emoji) },
                onLongClick = onLongPressReaction
            )
        }

        // Add reaction button
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier
                .size(width = 32.dp, height = 26.dp)
                .clickable { showPicker = !showPicker }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "+",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showPicker) {
        QuickEmojiPicker(
            currentReactions = reactions,
            onSelectEmoji = { emoji ->
                onToggleReaction(emoji)
                showPicker = false
            },
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun ReactionPill(
    emoji: String,
    count: Int,
    isReactedByCurrentUser: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    val borderModifier = if (isReactedByCurrentUser) {
        Modifier.border(1.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
        Modifier
    }

    Surface(
        shape = shape,
        color = if (isReactedByCurrentUser) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        modifier = modifier
            .then(borderModifier)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = emoji,
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (isReactedByCurrentUser) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
private fun QuickEmojiPicker(
    currentReactions: List<ReactionSummary>,
    onSelectEmoji: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val reactedEmojis = currentReactions
        .filter { it.didCurrentUserReact }
        .map { it.emoji }
        .toSet()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 4.dp,
        modifier = modifier
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(6.dp)
        ) {
            QUICK_EMOJIS.forEach { emoji ->
                val isReacted = emoji in reactedEmojis
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isReacted) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .clickable { onSelectEmoji(emoji) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = emoji,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
            }
        }
    }
}
