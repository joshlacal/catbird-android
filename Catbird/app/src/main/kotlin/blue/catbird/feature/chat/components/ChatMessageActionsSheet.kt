package blue.catbird.feature.chat.components

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import kotlinx.coroutines.launch

/**
 * Shared Material 3 bottom sheet shown on long-pressing a chat message in both
 * Bluesky DMs and Encrypted Spaces (MLS).
 *
 * Provides quick emoji reactions, a full emoji picker, Reply, Copy text, and
 * optional destructive actions (Delete for me, Report message).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMessageActionsSheet(
    copyableText: String?,
    canReact: Boolean,
    canReply: Boolean,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onDeleteForSelf: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
    onTranslate: ((String) -> Unit)? = null,
    emojiPickerContent: @Composable (onEmojiSelected: (String) -> Unit) -> Unit = { onEmojiSelected ->
        ChatEmojiPicker(onEmojiSelected = onEmojiSelected)
    },
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val textToCopy = copyableText?.takeIf { it.isNotBlank() }
    var showEmojiPicker by remember { mutableStateOf(false) }
    val isShowingPicker = showEmojiPicker && canReact

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !isShowingPicker,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        BackHandler(enabled = isShowingPicker) {
            showEmojiPicker = false
        }

        if (isShowingPicker) {
            EmojiPickerSheetContent(
                onBack = { showEmojiPicker = false },
                onEmojiSelected = { emoji ->
                    onReact(emoji)
                    onDismiss()
                },
                emojiPickerContent = emojiPickerContent,
            )
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (canReact) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        ChatQuickReactions(
                            modifier = Modifier.fillMaxWidth(),
                            onReact = { emoji ->
                                onReact(emoji)
                                onDismiss()
                            },
                            onOpenEmojiPicker = { showEmojiPicker = true },
                        )
                    }
                }

                if (canReply || textToCopy != null) {
                    NormalActionsCard(
                        canReply = canReply,
                        textToCopy = textToCopy,
                        onReply = {
                            onReply()
                            onDismiss()
                        },
                        onCopy = { text ->
                            coroutineScope.launch {
                                clipboard.setClipEntry(
                                    ClipEntry(ClipData.newPlainText("Message", text)),
                                )
                                onDismiss()
                            }
                        },
                        onTranslate =
                            onTranslate?.let { callback ->
                                { text ->
                                    callback(text)
                                    onDismiss()
                                }
                            },
                    )
                }

                if (onDeleteForSelf != null || onReport != null) {
                    DestructiveActionsCard(
                        onDeleteForSelf =
                            onDeleteForSelf?.let { callback ->
                                {
                                    callback()
                                    onDismiss()
                                }
                            },
                        onReport =
                            onReport?.let { callback ->
                                {
                                    callback()
                                    onDismiss()
                                }
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun EmojiPickerSheetContent(
    onBack: () -> Unit,
    onEmojiSelected: (String) -> Unit,
    emojiPickerContent: @Composable (onEmojiSelected: (String) -> Unit) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                )
            }
            Text(
                text = stringResource(R.string.chat_reactions),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        emojiPickerContent(onEmojiSelected)
    }
}

@Composable
private fun NormalActionsCard(
    canReply: Boolean,
    textToCopy: String?,
    onReply: () -> Unit,
    onCopy: (String) -> Unit,
    onTranslate: ((String) -> Unit)? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            if (canReply) {
                ChatActionRow(
                    icon = Icons.AutoMirrored.Filled.Reply,
                    title = stringResource(R.string.circle_reply_button),
                    onClick = onReply,
                )
                if (textToCopy != null) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                }
            }

            if (textToCopy != null) {
                ChatActionRow(
                    icon = Icons.Default.ContentCopy,
                    title = stringResource(R.string.chat_copy_text),
                    onClick = { onCopy(textToCopy) },
                )
                if (onTranslate != null) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                    ChatActionRow(
                        icon = Icons.Outlined.Translate,
                        title = stringResource(R.string.chat_translate),
                        onClick = { onTranslate(textToCopy) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DestructiveActionsCard(
    onDeleteForSelf: (() -> Unit)?,
    onReport: (() -> Unit)?,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
    ) {
        Column {
            if (onDeleteForSelf != null) {
                ChatActionRow(
                    icon = Icons.Default.Delete,
                    title = stringResource(R.string.chat_delete_for_me),
                    onClick = onDeleteForSelf,
                    isDestructive = true,
                )
            }

            if (onDeleteForSelf != null && onReport != null) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.2f),
                )
            }

            if (onReport != null) {
                ChatActionRow(
                    icon = Icons.Default.Flag,
                    title = stringResource(R.string.chat_report_message),
                    onClick = onReport,
                    isDestructive = true,
                )
            }
        }
    }
}

@Composable
private fun ChatActionRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    isDestructive: Boolean = false,
) {
    val tint = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val badgeBg =
        if (isDestructive) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        }
    val badgeTint =
        if (isDestructive) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = badgeBg,
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = tint,
        )
    }
}
