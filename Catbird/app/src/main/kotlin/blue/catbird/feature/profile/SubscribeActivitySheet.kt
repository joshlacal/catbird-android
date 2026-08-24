package blue.catbird.feature.profile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ActivitySubscription

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscribeActivitySheet(
    handle: String,
    currentSubscription: ActivitySubscription?,
    onDismiss: () -> Unit,
    onSave: (ActivitySubscription) -> Unit,
) {
    val initialPost = currentSubscription?.post == true
    val initialReply = currentSubscription?.reply == true

    var postEnabled by remember { mutableStateOf(initialPost) }
    var replyEnabled by remember { mutableStateOf(initialReply) }

    val isDirty = postEnabled != initialPost || replyEnabled != initialReply
    val isUnsubscribing = !postEnabled && !replyEnabled && (initialPost || initialReply)

    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Text(
                text = "Keep me posted",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Get notified about new activity from @$handle",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )

            // Posts Switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Posts", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "Notify when @$handle publishes a post",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = postEnabled,
                    onCheckedChange = { checked ->
                        postEnabled = checked
                        if (!checked) {
                            replyEnabled = false
                        }
                    },
                )
            }

            // Replies Switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Replies", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "Notify when @$handle replies in threads",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = replyEnabled,
                    onCheckedChange = { checked ->
                        replyEnabled = checked
                        if (checked) {
                            postEnabled = true
                        }
                    },
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (isDirty) {
                Button(
                    onClick = {
                        onSave(ActivitySubscription(post = postEnabled, reply = replyEnabled))
                    },
                    colors = if (isUnsubscribing) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                ) {
                    Text(if (isUnsubscribing) "Unsubscribe" else "Save")
                }
            } else {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
