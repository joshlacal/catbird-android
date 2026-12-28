package blue.catbird.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.R

/**
 * Shared floating/anchored `@handle` mention autocomplete strip used by the post composer,
 * Bluesky DM composer, and encrypted MLS chat composer.
 */
@Composable
fun MentionSuggestionsStrip(
    suggestions: List<MentionSuggestion>,
    isLoading: Boolean,
    onSelectMention: (MentionSuggestion) -> Unit,
    modifier: Modifier = Modifier,
    selectedIndex: Int = -1,
    showLocalBadge: Boolean = false,
    isLandscape: Boolean = false,
    maxHeight: Dp = 232.dp,
    maxItems: Int? = null,
    testTagPrefix: String = "mention_suggestions_strip",
) {
    val visibleSuggestions =
        if (maxItems != null && suggestions.size > maxItems) {
            suggestions.take(maxItems)
        } else {
            suggestions
        }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(testTagPrefix),
    ) {
        when {
            isLoading && visibleSuggestions.isEmpty() -> {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.feed_searching_handles),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            isLandscape -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(visibleSuggestions, key = { it.did }) { suggestion ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onSelectMention(suggestion) }
                                    .testTag("${testTagPrefix}_item_${suggestion.did}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AvatarImage(
                                    avatarUrl = suggestion.avatarUrl,
                                    displayName = suggestion.displayName ?: suggestion.handle,
                                    size = 24.dp,
                                )
                                Text(
                                    text = "@${suggestion.handle}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                val listState = rememberLazyListState()
                LaunchedEffect(selectedIndex, visibleSuggestions.size) {
                    if (selectedIndex in visibleSuggestions.indices) {
                        listState.animateScrollToItem(selectedIndex)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxHeight),
                ) {
                    itemsIndexed(visibleSuggestions, key = { _, item -> item.did }) { index, suggestion ->
                        val isHighlighted = selectedIndex == index
                        val rowBg =
                            if (isHighlighted) {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
                            } else {
                                Color.Transparent
                            }
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .background(rowBg)
                                    .clickable(role = Role.Button) { onSelectMention(suggestion) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .testTag("${testTagPrefix}_item_${suggestion.did}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AvatarImage(
                                avatarUrl = suggestion.avatarUrl,
                                displayName = suggestion.displayName ?: suggestion.handle,
                                size = 34.dp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                if (!suggestion.displayName.isNullOrBlank()) {
                                    Text(
                                        text = suggestion.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "@${suggestion.handle}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (showLocalBadge && suggestion.isLocalMember) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(R.string.feed_in_chat),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Hardware keyboard handler for mention popups attached to chat text fields.
 *
 * Intercepts Up/Down navigation, Enter/Tab acceptance (preventing newline insertion or send),
 * and Escape dismissal while the suggestion strip is visible.
 */
internal fun handleMentionKeyEvent(
    keyEvent: KeyEvent,
    mentionState: MentionSuggestionsState,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    onAccept: (MentionSuggestion) -> Unit,
    onDismiss: () -> Unit,
): Boolean =
    handleMentionKey(
        key = keyEvent.key,
        isKeyDown = keyEvent.type == KeyEventType.KeyDown,
        mentionState = mentionState,
        selectedIndex = selectedIndex,
        onSelectedIndexChange = onSelectedIndexChange,
        onAccept = onAccept,
        onDismiss = onDismiss,
    )

internal fun handleMentionKey(
    key: Key,
    isKeyDown: Boolean,
    mentionState: MentionSuggestionsState,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    onAccept: (MentionSuggestion) -> Unit,
    onDismiss: () -> Unit,
): Boolean {
    val suggestions = mentionState.suggestions
    return when {
        !mentionState.isVisible || !isKeyDown -> false
        key == Key.Escape -> {
            onDismiss()
            true
        }
        key == Key.DirectionDown && suggestions.isNotEmpty() -> {
            onSelectedIndexChange((selectedIndex + 1).mod(suggestions.size))
            true
        }
        key == Key.DirectionUp && suggestions.isNotEmpty() -> {
            onSelectedIndexChange((selectedIndex - 1).mod(suggestions.size))
            true
        }
        (key == Key.Enter || key == Key.NumPadEnter || key == Key.Tab) && suggestions.isNotEmpty() -> {
            onAccept(suggestions[selectedIndex.coerceIn(0, suggestions.lastIndex)])
            true
        }
        else -> false
    }
}
