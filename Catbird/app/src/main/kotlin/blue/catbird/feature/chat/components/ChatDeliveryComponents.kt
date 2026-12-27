package blue.catbird.feature.chat.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.MessageDeliveryStatus

@Composable
internal fun SystemMessage(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun FailedMessageRetryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Retry sending message",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun MessageDeliveryFooter(
    timestampMs: Long,
    deliveryStatus: MessageDeliveryStatus,
    isOwn: Boolean,
    modifier: Modifier = Modifier,
    onRetryClick: (() -> Unit)? = null,
) {
    val isFailed = deliveryStatus.isFailed
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.padding(horizontal = 4.dp),
    ) {
        Text(
            text = formatMessageTimestamp(timestampMs),
            style = MaterialTheme.typography.labelSmall,
            color =
                if (isFailed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                },
        )

        when (deliveryStatus) {
            MessageDeliveryStatus.PENDING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            MessageDeliveryStatus.FAILED_RETRYABLE,
            MessageDeliveryStatus.FAILED_TERMINAL,
            -> {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Failed to send",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = stringResource(R.string.chat_failed_tap_to_retry),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier =
                        Modifier
                            .clickable(enabled = onRetryClick != null, role = Role.Button) { onRetryClick?.invoke() }
                            .minimumInteractiveComponentSize(),
                )
            }
            MessageDeliveryStatus.DELIVERED -> {
                if (isOwn) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Delivered",
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}
