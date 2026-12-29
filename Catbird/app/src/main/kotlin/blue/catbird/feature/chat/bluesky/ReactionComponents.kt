package blue.catbird.feature.chat.bluesky

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyReaction
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.AvatarImage

/**
 * Renders the emoji reactions grouped by value under a message bubble.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ReactionChipsRow(
    message: BlueskyMessage,
    myDid: String,
    onToggle: (String) -> Unit,
    onShowDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (message.reactions.isEmpty()) return

    val groupedReactions =
        remember(message.reactions) {
            message.reactions.groupBy { it.value }
        }

    FlowRow(
        modifier = modifier.padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        groupedReactions.forEach { (emoji, reactions) ->
            val hasOwn = reactions.any { it.senderDid == myDid }
            val count = reactions.size

            val bgColor =
                if (hasOwn) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }

            val borderColor =
                if (hasOwn) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }

            val a11yDesc =
                buildString {
                    append("$emoji reaction, $count ")
                    append(if (count == 1) "reaction" else "reactions")
                    if (hasOwn) {
                        append(", including you")
                    }
                }

            Box(
                modifier =
                    Modifier
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = a11yDesc
                        }.combinedClickable(
                            onClick = { onToggle(emoji) },
                            onLongClick = onShowDetail,
                        ).minimumInteractiveComponentSize()
                        .heightIn(min = 28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(bgColor)
                        .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(text = emoji, style = MaterialTheme.typography.labelMedium)
                    if (count > 1) {
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color =
                                if (hasOwn) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Bottom sheet displaying each reaction and its sender profile.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReactionsDetailSheet(
    reactions: List<BlueskyReaction>,
    members: List<BlueskyProfile>,
    onDismiss: () -> Unit,
    onMemberClick: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val membersByDid = remember(members) { members.associateBy { it.did } }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.chat_reactions),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag("reactions_detail_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                itemsIndexed(
                    items = reactions,
                    key = { index, rx -> "${rx.senderDid}_${rx.value}_$index" },
                ) { _, rx ->
                    val profile = membersByDid[rx.senderDid]
                    val name = profile?.effectiveDisplayName ?: rx.senderDid.takeLast(12)
                    val handle = profile?.handle ?: rx.senderDid.takeLast(12)
                    val rowModifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .then(
                                if (onMemberClick != null) {
                                    Modifier
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Button
                                        }.clickable {
                                            onDismiss()
                                            onMemberClick(rx.senderDid)
                                        }
                                } else {
                                    Modifier
                                },
                            ).padding(horizontal = 24.dp, vertical = 8.dp)

                    Row(
                        modifier = rowModifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AvatarImage(
                            avatarUrl = profile?.avatarUrl,
                            displayName = name,
                            size = 40.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "@$handle",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Text(
                            text = rx.value,
                            style = MaterialTheme.typography.headlineSmall,
                        )
                    }
                }
            }
        }
    }
}
