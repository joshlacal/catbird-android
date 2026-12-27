package blue.catbird.feature.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.R

enum class HiddenReason {
    LABEL_HIDE,
    CREATOR_BLOCK,
}

@Composable
fun ListHiddenContent(
    reason: HiddenReason,
    isOwner: Boolean,
    canOverride: Boolean,
    isSaved: Boolean,
    isSubscribed: Boolean,
    onShowAnyway: () -> Unit,
    onRemoveFromSavedFeeds: () -> Unit,
    onUnsubscribe: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title =
        when (reason) {
            HiddenReason.CREATOR_BLOCK -> stringResource(R.string.lists_hidden_creator_blocked_title)
            HiddenReason.LABEL_HIDE -> stringResource(R.string.lists_hidden_label_title)
        }

    val description =
        when (reason) {
            HiddenReason.CREATOR_BLOCK -> stringResource(R.string.lists_hidden_creator_blocked_desc)
            HiddenReason.LABEL_HIDE -> stringResource(R.string.lists_hidden_label_desc)
        }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Default.VisibilityOff,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (isOwner && canOverride) {
                Button(
                    onClick = onShowAnyway,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.lists_show_anyway))
                }
            }

            if (isSaved) {
                OutlinedButton(
                    onClick = onRemoveFromSavedFeeds,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.lists_remove_from_saved_feeds))
                }
            }

            if (isSubscribed) {
                OutlinedButton(
                    onClick = onUnsubscribe,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.lists_unsubscribe))
                }
            }

            TextButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.common_go_back))
            }
        }
    }
}
