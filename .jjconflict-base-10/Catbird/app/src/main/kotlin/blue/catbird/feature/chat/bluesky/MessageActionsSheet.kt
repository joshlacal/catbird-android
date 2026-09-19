package blue.catbird.feature.chat.bluesky

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.BlueskyMessage

private val DefaultEmojis = listOf("👍", "😆", "❤️", "😢", "😮", "🔥", "🎉")

/**
 * Bottom sheet shown on long-pressing a message.
 * Provides quick emoji reactions and actions (Reply, Copy, Delete for me, Report).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsSheet(
  message: BlueskyMessage,
  isRequest: Boolean,
  onDismiss: () -> Unit,
  onReact: (String) -> Unit,
  onReply: () -> Unit,
  onDeleteForSelf: () -> Unit,
  onReport: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val clipboardManager = LocalClipboardManager.current

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 32.dp),
    ) {
      // Reactions row (hidden for chat requests)
      if (!isRequest && !message.isDeleted && !message.isPending) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          DefaultEmojis.forEach { emoji ->
            Box(
              modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable {
                  onReact(emoji)
                  onDismiss()
                },
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = emoji,
                style = MaterialTheme.typography.titleLarge,
              )
            }
          }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
      }

      if (!message.isDeleted && !message.isPending) {
        ActionRow(
          icon = Icons.AutoMirrored.Filled.Reply,
          title = "Reply",
          onClick = {
            onReply()
            onDismiss()
          },
        )
      }

      if (message.text.isNotBlank()) {
        ActionRow(
          icon = Icons.Default.ContentCopy,
          title = "Copy text",
          onClick = {
            clipboardManager.setText(AnnotatedString(message.text))
            onDismiss()
          },
        )
      }

      if (!message.isPending) {
        ActionRow(
          icon = Icons.Default.Delete,
          title = "Delete for me",
          onClick = {
            onDeleteForSelf()
            onDismiss()
          },
          isDestructive = true,
        )
      }

      if (!message.isFromMe && !message.isPending) {
        ActionRow(
          icon = Icons.Default.Flag,
          title = "Report message",
          onClick = {
            onReport()
            onDismiss()
          },
          isDestructive = true,
        )
      }
    }
  }
}

@Composable
private fun ActionRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  onClick: () -> Unit,
  isDestructive: Boolean = false,
) {
  val tint = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = 24.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = tint,
      modifier = Modifier.size(24.dp),
    )
    Text(
      text = title,
      style = MaterialTheme.typography.bodyLarge,
      color = tint,
    )
  }
}
