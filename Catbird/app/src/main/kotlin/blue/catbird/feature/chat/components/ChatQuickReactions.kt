package blue.catbird.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import blue.catbird.R

internal val CHAT_QUICK_REACTIONS = listOf("👍", "😆", "❤️", "😢", "😮", "🔥", "🎉")

@Composable
internal fun ChatQuickReactions(
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenEmojiPicker: (() -> Unit)? = null,
) {
    FlowRow(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CHAT_QUICK_REACTIONS.forEach { emoji ->
            FilledTonalIconButton(onClick = { onReact(emoji) }, modifier = Modifier.size(48.dp)) {
                Text(
                    text = emoji,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = "React with $emoji" },
                )
            }
        }
        if (onOpenEmojiPicker != null) {
            FilledTonalIconButton(
                onClick = onOpenEmojiPicker,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.chat_more_reactions),
                )
            }
        }
    }
}
