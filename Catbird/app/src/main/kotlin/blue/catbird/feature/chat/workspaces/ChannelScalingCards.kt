package blue.catbird.feature.chat.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelVerificationProgress
import blue.catbird.mls.MlsWorkspaceBridge
import blue.catbird.theme.CatbirdMotionTransitions

/**
 * Material 3 Expressive cards embedded in [ChannelMemberDrawerSheet]:
 * - Non-blocking background `D-1` verification status card (verified / verifying / `O12` warning)
 * - Per-channel push notification mode picker (`All | Mentions | Muted`, `>50` member default `Mentions`)
 * - 60-day dormant channel leaves summary & admin/moderator cleanup trigger.
 */
@Composable
internal fun ChannelD1VerificationCard(
    progress: ChannelVerificationProgress?,
    quarantinedCount: Int,
    isAdvancing: Boolean,
    onAdvance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visualState = resolveChannelD1VisualState(progress, quarantinedCount)
    val failedLeaves = progress?.failedLeaves?.toInt() ?: 0
    val pendingLeaves = progress?.pendingLeaves?.toInt() ?: 0
    val verifiedLeaves = progress?.verifiedLeaves?.toInt() ?: 0
    val totalLeaves = progress?.totalLeaves?.toInt() ?: 0
    val style = d1CardStyle(visualState)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = style.containerColor,
        contentColor = style.contentColor,
        modifier = modifier.fillMaxWidth().testTag("channel_d1_verification_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = style.icon,
                    contentDescription = null,
                    tint = style.iconTint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.workspaces_channel_d1_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = d1DetailText(visualState, verifiedLeaves, totalLeaves, pendingLeaves, failedLeaves, quarantinedCount),
                style = MaterialTheme.typography.bodySmall,
            )
            AnimatedVisibility(
                visible = pendingLeaves > 0,
                enter = CatbirdMotionTransitions.expandVerticallyEnter(),
                exit = CatbirdMotionTransitions.shrinkVerticallyExit(),
            ) {
                D1VerifyMoreButton(isAdvancing = isAdvancing, onAdvance = onAdvance)
            }
        }
    }
}

private data class D1CardStyle(
    val containerColor: Color,
    val contentColor: Color,
    val iconTint: Color,
    val icon: ImageVector,
)

@Composable
private fun d1CardStyle(state: ChannelD1VisualState): D1CardStyle =
    when (state) {
        ChannelD1VisualState.WARNING ->
            D1CardStyle(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                iconTint = MaterialTheme.colorScheme.onErrorContainer,
                icon = Icons.Filled.Warning,
            )
        ChannelD1VisualState.VERIFIED ->
            channelToneColors(ChannelTone.SUCCESS).let { tone ->
                D1CardStyle(
                    containerColor = tone.container,
                    contentColor = tone.content,
                    iconTint = tone.icon,
                    icon = Icons.Filled.VerifiedUser,
                )
            }
        ChannelD1VisualState.VERIFYING,
        ChannelD1VisualState.NONE,
        ->
            D1CardStyle(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                iconTint = MaterialTheme.colorScheme.onSurface,
                icon = Icons.Filled.Security,
            )
    }

@Composable
private fun d1DetailText(
    state: ChannelD1VisualState,
    verifiedLeaves: Int,
    totalLeaves: Int,
    pendingLeaves: Int,
    failedLeaves: Int,
    quarantinedCount: Int,
): String =
    when (state) {
        ChannelD1VisualState.WARNING ->
            stringResource(R.string.workspaces_channel_d1_failed_detail, failedLeaves, quarantinedCount)
        ChannelD1VisualState.VERIFIED ->
            stringResource(R.string.workspaces_channel_d1_verified_detail, totalLeaves)
        ChannelD1VisualState.VERIFYING,
        ChannelD1VisualState.NONE,
        ->
            stringResource(R.string.workspaces_channel_d1_progress_detail, verifiedLeaves, totalLeaves, pendingLeaves)
    }

@Composable
private fun D1VerifyMoreButton(
    isAdvancing: Boolean,
    onAdvance: () -> Unit,
) {
    OutlinedButton(
        onClick = onAdvance,
        enabled = !isAdvancing,
        shape = CircleShape,
        modifier = Modifier.heightIn(min = 48.dp).testTag("channel_d1_verify_more_cta"),
    ) {
        if (isAdvancing) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(text = stringResource(R.string.workspaces_channel_d1_verifying_cta))
        } else {
            Text(text = stringResource(R.string.workspaces_channel_d1_verify_more_cta))
        }
    }
}

@Composable
internal fun ChannelNotificationModePicker(
    selectedMode: ChannelNotificationMode,
    memberCount: Int,
    isUpdating: Boolean,
    onSelectMode: (ChannelNotificationMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("channel_notification_mode_picker"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.workspaces_channel_notif_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (memberCount > MlsWorkspaceBridge.CHANNEL_DEFAULT_MENTIONS_MEMBER_THRESHOLD) {
                Text(
                    text = stringResource(R.string.workspaces_channel_notif_large_default_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("channel_notif_large_default_hint"),
                )
            }
            Spacer(Modifier.height(2.dp))
            NotificationModeChoiceRow(
                icon = Icons.Filled.NotificationsActive,
                title = stringResource(R.string.workspaces_channel_notif_all_title),
                subtitle = stringResource(R.string.workspaces_channel_notif_all_subtitle),
                selected = selectedMode == ChannelNotificationMode.ALL,
                enabled = !isUpdating,
                testTag = "channel_notif_option_all",
                onClick = { onSelectMode(ChannelNotificationMode.ALL) },
            )
            NotificationModeChoiceRow(
                icon = Icons.Filled.Notifications,
                title = stringResource(R.string.workspaces_channel_notif_mentions_title),
                subtitle = stringResource(R.string.workspaces_channel_notif_mentions_subtitle),
                selected = selectedMode == ChannelNotificationMode.MENTIONS,
                enabled = !isUpdating,
                testTag = "channel_notif_option_mentions",
                onClick = { onSelectMode(ChannelNotificationMode.MENTIONS) },
            )
            NotificationModeChoiceRow(
                icon = Icons.Filled.NotificationsOff,
                title = stringResource(R.string.workspaces_channel_notif_muted_title),
                subtitle = stringResource(R.string.workspaces_channel_notif_muted_subtitle),
                selected = selectedMode == ChannelNotificationMode.MUTED,
                enabled = !isUpdating,
                testTag = "channel_notif_option_muted",
                onClick = { onSelectMode(ChannelNotificationMode.MUTED) },
            )
        }
    }
}

@Composable
private fun NotificationModeChoiceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val bgColor =
        if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLowest
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .heightIn(min = 56.dp)
                .selectable(
                    selected = selected,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onClick,
                ).testTag(testTag),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            RadioButton(selected = selected, onClick = null)
        }
    }
}

@Composable
internal fun DormantLeavesSummaryCard(
    dormantCount: Int,
    canManageRoster: Boolean,
    isCleaning: Boolean,
    onCleanup: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().testTag("channel_dormant_leaves_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(imageVector = Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = pluralStringResource(R.plurals.workspaces_channel_dormant_summary_title, dormantCount, dormantCount),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(R.string.workspaces_channel_dormant_summary_body),
                style = MaterialTheme.typography.bodySmall,
            )
            if (canManageRoster) {
                Button(
                    onClick = onCleanup,
                    enabled = !isCleaning,
                    shape = CircleShape,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("channel_dormant_cleanup_cta"),
                ) {
                    if (isCleaning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.workspaces_channel_dormant_cleaning))
                    } else {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.workspaces_channel_dormant_cleanup_cta))
                    }
                }
            }
        }
    }
}
