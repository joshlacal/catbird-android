package blue.catbird.feature.profile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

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

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.profile_keep_me_posted),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.profile_get_notified_about_new_activity_from, handle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    // Posts Switch
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .toggleable(
                                    value = postEnabled,
                                    role = Role.Switch,
                                    onValueChange = { checked ->
                                        postEnabled = checked
                                        if (!checked) {
                                            replyEnabled = false
                                        }
                                    },
                                ).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.starter_packs_tab_posts),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .clearAndSetSemantics { contentDescription = "Posts by @$handle" },
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = postEnabled,
                            onCheckedChange = null,
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                    )

                    // Replies Switch
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .toggleable(
                                    value = replyEnabled,
                                    role = Role.Switch,
                                    onValueChange = { checked ->
                                        replyEnabled = checked
                                        if (checked) {
                                            postEnabled = true
                                        }
                                    },
                                ).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.profile_replies),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .clearAndSetSemantics { contentDescription = "Replies by @$handle" },
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = replyEnabled,
                            onCheckedChange = null,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (isDirty) {
                Button(
                    onClick = {
                        onSave(ActivitySubscription(post = postEnabled, reply = replyEnabled))
                    },
                    shape = CircleShape,
                    colors =
                        if (isUnsubscribing) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                ) {
                    Text(if (isUnsubscribing) stringResource(R.string.profile_unsubscribe) else stringResource(R.string.common_save))
                }
            } else {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
