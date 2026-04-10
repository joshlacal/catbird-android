package blue.catbird.ui.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.theme.CatbirdCustomShapes
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BlueskyMessageBubble(
    message: BlueskyMessage,
    senderAvatarUrl: String?,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val maxBubbleWidth = when {
        screenWidthDp >= 840 -> 440.dp
        screenWidthDp >= 600 -> 380.dp
        else -> 320.dp
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.medium, vertical = spacing.xSmall),
        horizontalArrangement = if (message.isFromMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!message.isFromMe) {
            AvatarImage(
                avatarUrl = senderAvatarUrl,
                displayName = message.senderDid,
                size = 30.dp,
            )
            Spacer(modifier = Modifier.width(spacing.small))
        }

        Column(
            modifier = Modifier.widthIn(max = maxBubbleWidth),
            horizontalAlignment = if (message.isFromMe) Alignment.End else Alignment.Start,
        ) {
            Surface(
                shape = if (message.isFromMe) {
                    CatbirdCustomShapes.MessageBubbleSent
                } else {
                    CatbirdCustomShapes.MessageBubbleReceived
                },
                color = if (message.isFromMe) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                tonalElevation = CatbirdTheme.elevation.level1,
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = spacing.large,
                        vertical = spacing.medium,
                    ),
                ) {
                    Text(
                        text = if (message.isDeleted) "Message deleted" else message.text,
                        style = CatbirdTextStyles.MessageText,
                        color = if (message.isFromMe) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(
                                alpha = if (message.isDeleted) 0.7f else 1f,
                            )
                        } else {
                            if (message.isDeleted) {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.padding(
                    horizontal = spacing.small,
                    vertical = spacing.xSmall,
                ),
                horizontalArrangement = Arrangement.spacedBy(spacing.xSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatTimestamp(message.sentAt),
                    style = CatbirdTextStyles.Timestamp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (message.isPending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.5.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun formatTimestamp(date: Date): String {
    val now = System.currentTimeMillis()
    val diff = now - date.time
    return when {
        diff < 60_000 -> "now"
        diff < 3_600_000 -> "${diff / 60_000}m"
        diff < 86_400_000 -> SimpleDateFormat("h:mm a", Locale.getDefault()).format(date)
        diff < 604_800_000 -> SimpleDateFormat("EEE", Locale.getDefault()).format(date)
        else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(date)
    }
}

@Preview(showBackground = true)
@Composable
private fun SentBubblePreview() {
    BlueskyMessageBubble(
        message = BlueskyMessage(
            id = "1", rev = "1", senderDid = "did:plc:me",
            text = "Hello there! This is a sent message.",
            sentAt = Date(), isFromMe = true,
        ),
        senderAvatarUrl = null,
    )
}

@Preview(showBackground = true)
@Composable
private fun ReceivedBubblePreview() {
    BlueskyMessageBubble(
        message = BlueskyMessage(
            id = "2", rev = "1", senderDid = "did:plc:other",
            text = "Hey! Got your message.",
            sentAt = Date(), isFromMe = false,
        ),
        senderAvatarUrl = null,
    )
}
