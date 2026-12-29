package blue.catbird.feature.profile.live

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.R
import blue.catbird.domain.model.LiveStatus
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.services.live.LiveStatusResolver
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import coil3.compose.AsyncImage
import java.net.URI

@Composable
fun LiveStatusDialog(
    profile: ProfileDetailed,
    status: LiveStatus,
    moderation: ModerationDecision,
    onWatch: (String) -> Unit,
    onOpenProfile: () -> Unit,
    onReport: () -> Unit,
    onDismiss: () -> Unit,
) {
    LiveStatusDialog(
        displayName = profile.displayName,
        handle = profile.handle,
        avatarUrl = profile.avatarUrl,
        status = status,
        onWatch = onWatch,
        onOpenProfile = onOpenProfile,
        onDismiss = onDismiss,
        onReport = onReport,
    )
}

@Composable
fun LiveStatusDialog(
    displayName: String?,
    handle: String,
    avatarUrl: String?,
    status: LiveStatus,
    onWatch: (String) -> Unit,
    onOpenProfile: () -> Unit,
    onDismiss: () -> Unit,
    onReport: (() -> Unit)? = null,
) {
    val external = status.external
    val streamUri = external?.uri ?: ""
    val host = runCatching { URI(streamUri).host.orEmpty() }.getOrNull() ?: ""
    val apex = LiveStatusResolver.apexDomain(host)
    val serviceName = LiveStatusResolver.liveServiceName(apex)

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.profile_live_stream),
                    fontWeight = FontWeight.Bold,
                )
                Box(
                    modifier =
                        Modifier
                            .background(MaterialTheme.colorScheme.error, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = stringResource(R.string.profile_live),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
            ) {
                if (external?.thumbUrl != null) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        AsyncImage(
                            model = external.thumbUrl,
                            contentDescription = "Stream thumbnail",
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                Text(
                    text = external?.title?.ifBlank { streamUri } ?: streamUri,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )

                if (serviceName.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.profile_streaming_on, serviceName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Profile snippet
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .clickable(role = Role.Button, onClick = onOpenProfile)
                            .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = handle,
                        modifier =
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayName?.ifBlank { null } ?: handle,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "@$handle",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.profile_live_streaming_feature_is_in_beta),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (onReport != null) {
                    Spacer(modifier = Modifier.height(4.dp))

                    TextButton(onClick = onReport) {
                        Text(
                            text = stringResource(R.string.profile_report_stream),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onWatch(streamUri) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Text(stringResource(R.string.profile_watch_now))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.entry_dismiss_notice))
            }
        },
    )
}
