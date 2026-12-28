@file:Suppress("MatchingDeclarationName")

package blue.catbird.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.AvatarImage

/**
 * Protocol-neutral reaction item rendered inside [ChatReactionsDetailSheet] for both
 * Bluesky DM and MLS encrypted conversations.
 */
data class ChatReactionDetailItem(
    val emoji: String,
    val senderDid: String,
    val displayName: String,
    val handle: String?,
    val avatarUrl: String?,
)

/**
 * Shared bottom sheet displaying each emoji reaction and the participant who added it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatReactionsDetailSheet(
    reactions: List<ChatReactionDetailItem>,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
                    .testTag("chat_reactions_detail_sheet"),
        ) {
            Text(
                text = stringResource(R.string.chat_reactions),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            reactions.forEach { rx ->
                val secondaryLabel =
                    rx.handle
                        ?.trim()
                        ?.removePrefix("@")
                        ?.takeIf { it.isNotBlank() }
                        ?.let { "@$it" }
                        ?: rx.senderDid.takeLast(12)

                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        AvatarImage(
                            avatarUrl = rx.avatarUrl,
                            displayName = rx.displayName,
                            size = 40.dp,
                        )
                        Column {
                            Text(
                                text = rx.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = secondaryLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Text(
                        text = rx.emoji,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
            }
        }
    }
}
