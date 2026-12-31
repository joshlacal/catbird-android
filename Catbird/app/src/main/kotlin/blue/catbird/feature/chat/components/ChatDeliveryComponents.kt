package blue.catbird.feature.chat.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.theme.LocalAccessibilityPreferences
import java.time.LocalDate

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

/** Centered label that marks where a new day starts in a transcript. */
@Composable
internal fun ChatDaySeparator(
    timestampMs: Long,
    modifier: Modifier = Modifier,
) {
    val today = LocalDate.now()
    val todayLabel = stringResource(R.string.chat_day_today)
    val yesterdayLabel = stringResource(R.string.chat_day_yesterday)
    val locale = LocalConfiguration.current.locales[0]
    val label =
        remember(timestampMs, today, todayLabel, yesterdayLabel, locale) {
            formatMessageDay(messageDay(timestampMs), today, todayLabel, yesterdayLabel, locale)
        }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
                .semantics { heading() }
                .testTag("chat_day_separator"),
    )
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
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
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
                if (reduceMotion) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = stringResource(R.string.chat_sending),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier =
                            Modifier
                                .size(12.dp)
                                .testTag("delivery_pending_static_indicator"),
                    )
                } else {
                    CircularProgressIndicator(
                        modifier =
                            Modifier
                                .size(10.dp)
                                .testTag("delivery_pending_spinner"),
                        strokeWidth = 1.2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            MessageDeliveryStatus.FAILED_RETRYABLE -> {
                val retryLabel = stringResource(R.string.chat_failed_tap_to_retry)
                val retryModifier =
                    if (onRetryClick != null) {
                        Modifier
                            .minimumInteractiveComponentSize()
                            .semantics(mergeDescendants = true) {
                                contentDescription = retryLabel
                            }.clickable(role = Role.Button, onClick = onRetryClick)
                            .testTag("delivery_retry_button")
                    } else {
                        Modifier.semantics(mergeDescendants = true) {
                            contentDescription = retryLabel
                        }
                    }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = retryModifier,
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = retryLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            MessageDeliveryStatus.FAILED_TERMINAL -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.testTag("delivery_failed_terminal_status"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = stringResource(R.string.chat_could_not_send),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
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
