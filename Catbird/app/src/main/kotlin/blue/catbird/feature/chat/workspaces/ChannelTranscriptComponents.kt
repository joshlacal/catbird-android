package blue.catbird.feature.chat.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.MemberRole
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceDriftReport
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.LocalCatbirdSemanticColors

/**
 * Compact megaphone / lock / archived / `"Acting as @group via @member"` badge strip shown in
 * a workspace channel's transcript header (`Spec §4.1`, `§5.4`, `§9.2`).
 */
@Composable
fun ChannelHeaderBadgesRow(
    context: ChannelTranscriptContext,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.testTag("channel_header_badges"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (context.isRestrictedPostPolicy) {
            val label =
                if (context.postPolicy == ChannelPostPolicy.ADMINS_ONLY) {
                    stringResource(R.string.workspaces_channel_admins_only_badge)
                } else {
                    stringResource(R.string.workspaces_channel_mods_and_admins_badge)
                }
            val tone = channelToneColors(ChannelTone.NEUTRAL)
            Surface(
                shape = CircleShape,
                color = tone.container,
                contentColor = tone.content,
                modifier = Modifier.testTag("channel_post_policy_badge"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Campaign,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        if (context.isPrivateSpace) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = stringResource(R.string.workspaces_channel_private_badge),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        if (context.archived) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Archive,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = stringResource(R.string.workspaces_channel_archived_badge),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        ChannelD1HeaderStatusBadge(context = context)
        ChannelNotificationModeBadge(context = context)
    }
}

@Composable
private fun ChannelD1HeaderStatusBadge(context: ChannelTranscriptContext) {
    val visualState = resolveChannelD1VisualState(context.d1Progress, context.d1QuarantinedEntries.size)
    if (visualState == ChannelD1VisualState.NONE) return

    val badge = resolveD1HeaderBadgePresentation(visualState, context)
    Surface(
        shape = CircleShape,
        color = badge.bg,
        contentColor = badge.fg,
        modifier = Modifier.testTag("channel_d1_status_badge"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(imageVector = badge.icon, contentDescription = null, tint = badge.iconTint, modifier = Modifier.size(12.dp))
            Text(text = badge.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

private data class D1HeaderBadgePresentation(
    val bg: androidx.compose.ui.graphics.Color,
    val fg: androidx.compose.ui.graphics.Color,
    val iconTint: androidx.compose.ui.graphics.Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val label: String,
)

@Composable
private fun resolveD1HeaderBadgePresentation(
    visualState: ChannelD1VisualState,
    context: ChannelTranscriptContext,
): D1HeaderBadgePresentation {
    val progress = context.d1Progress
    return when (visualState) {
        ChannelD1VisualState.WARNING ->
            D1HeaderBadgePresentation(
                bg = MaterialTheme.colorScheme.errorContainer,
                fg = MaterialTheme.colorScheme.onErrorContainer,
                iconTint = MaterialTheme.colorScheme.onErrorContainer,
                icon = Icons.Filled.Warning,
                label =
                    stringResource(
                        R.string.workspaces_channel_d1_failed_badge,
                        maxOf(progress?.failedLeaves?.toInt() ?: 0, context.d1QuarantinedEntries.size),
                    ),
            )
        ChannelD1VisualState.VERIFIED ->
            channelToneColors(ChannelTone.SUCCESS).let { tone ->
                D1HeaderBadgePresentation(
                    bg = tone.container,
                    fg = tone.content,
                    iconTint = tone.icon,
                    icon = Icons.Filled.VerifiedUser,
                    label = stringResource(R.string.workspaces_channel_d1_verified_badge),
                )
            }
        ChannelD1VisualState.VERIFYING,
        ChannelD1VisualState.NONE,
        ->
            D1HeaderBadgePresentation(
                bg = MaterialTheme.colorScheme.surfaceContainerHigh,
                fg = MaterialTheme.colorScheme.onSurfaceVariant,
                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                icon = Icons.Filled.Security,
                label =
                    stringResource(
                        R.string.workspaces_channel_d1_verifying_badge,
                        progress?.verifiedLeaves?.toInt() ?: 0,
                        progress?.totalLeaves?.toInt() ?: 0,
                    ),
            )
    }
}

@Composable
private fun ChannelNotificationModeBadge(context: ChannelTranscriptContext) {
    val mode =
        context.notificationMode
            ?: context.effectiveNotificationMode.takeIf { it != ChannelNotificationMode.ALL }
            ?: return
    if (mode == ChannelNotificationMode.ALL) return
    val icon =
        if (mode == ChannelNotificationMode.MUTED) Icons.Filled.NotificationsOff else Icons.Filled.Notifications
    val label =
        if (mode == ChannelNotificationMode.MUTED) {
            stringResource(R.string.workspaces_channel_notif_badge_muted)
        } else {
            stringResource(R.string.workspaces_channel_notif_badge_mentions)
        }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("channel_notif_mode_badge"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(12.dp))
            Text(text = label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun WorkspaceDriftReport.driftSummary(): String {
    val removed = membersToRemove.size
    val changed = roleUpdates.size
    val extra = affectedUnjoinedChannels.size
    return stringResource(
        R.string.workspaces_drift_banner_summary,
        pluralStringResource(R.plurals.workspaces_drift_members_removed, removed, removed),
        pluralStringResource(R.plurals.workspaces_drift_role_changes, changed, changed),
        pluralStringResource(R.plurals.workspaces_drift_extra_channels, extra, extra),
    )
}

/**
 * Non-blocking and fail-closed channel status banners stacked below the channel top bar:
 * - `"Acting as @group via @member"` routing attribution or `@member` sign-in prompt (`Spec §9.2`)
 * - `Workspace host unreachable` (non-blocking, with Retry) (`Spec §5.3`)
 * - `Channel unlinked` (non-blocking) (`Spec §5.3`)
 * - `UnverifiedWorkspaceBinding` (fail-closed warning) (`Spec §5.3`)
 * - Admin / Moderator `GroupRosterReconciler` drift action banner (`Spec §5.5`, `§9.4`).
 */
@Composable
fun ChannelTranscriptBanners(
    context: ChannelTranscriptContext,
    onRetryHostSync: () -> Unit,
    onReconcileDrift: () -> Unit,
    modifier: Modifier = Modifier,
    onSignInApprovingMember: ((String) -> Unit)? = null,
    onOpenChannelMembers: (() -> Unit)? = null,
    onRefreshAuthOutage: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (context.requiresApprovingMemberSignIn != null) {
            val tone = channelToneColors(ChannelTone.ACCENT)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = tone.container,
                contentColor = tone.content,
                modifier = Modifier.fillMaxWidth().testTag("channel_member_signin_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text =
                            stringResource(
                                R.string.workspaces_acting_as_group_signin_title,
                                context.requiresApprovingMemberSignIn,
                            ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Button(
                        onClick = { onSignInApprovingMember?.invoke(context.requiresApprovingMemberSignIn) },
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text =
                                stringResource(
                                    R.string.workspaces_acting_as_group_signin_cta,
                                    context.requiresApprovingMemberSignIn,
                                ),
                        )
                    }
                }
            }
        } else if (context.actingAsGroupHandle != null && context.actingAsMemberHandle != null) {
            val tone = channelToneColors(ChannelTone.ACCENT)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = tone.container,
                contentColor = tone.content,
                modifier = Modifier.fillMaxWidth().testTag("channel_acting_as_banner"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Groups, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        text =
                            stringResource(
                                R.string.workspaces_acting_as_group_badge,
                                context.actingAsGroupHandle,
                                context.actingAsMemberHandle,
                            ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        ChannelOd1cStatusBanners(
            context = context,
            onRefreshAuthOutage = onRefreshAuthOutage,
        )

        when (context.bindingStatus) {
            is WorkspaceBindingStatus.HostUnreachable -> {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().testTag("channel_host_unreachable_banner"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudOff,
                            contentDescription = null,
                            tint = LocalCatbirdSemanticColors.current.warning,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.workspaces_host_unreachable_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text =
                                    stringResource(
                                        R.string.workspaces_host_unreachable_body,
                                        formatWorkspaceHostLabel(context.hostOrigin),
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onRetryHostSync,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(text = stringResource(R.string.workspaces_retry_action))
                        }
                    }
                }
            }

            is WorkspaceBindingStatus.ChannelUnlinked -> {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().testTag("channel_unlinked_banner"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LinkOff,
                            contentDescription = null,
                            tint = LocalCatbirdSemanticColors.current.warning,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.workspaces_channel_unlinked_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.workspaces_channel_unlinked_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            is WorkspaceBindingStatus.UnverifiedWorkspaceBinding -> {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth().testTag("channel_unverified_binding_banner"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.workspaces_unverified_binding_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.workspaces_unverified_binding_body),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            WorkspaceBindingStatus.Verified -> Unit
        }

        if (context.hasD1Warning) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth().testTag("channel_d1_quarantine_banner"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(imageVector = Icons.Filled.Warning, contentDescription = null)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.workspaces_channel_d1_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text =
                                stringResource(
                                    R.string.workspaces_channel_d1_failed_detail,
                                    context.d1Progress?.failedLeaves?.toInt() ?: 0,
                                    context.d1QuarantinedEntries.size,
                                ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (onOpenChannelMembers != null) {
                        OutlinedButton(
                            onClick = onOpenChannelMembers,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("channel_d1_inspect_cta"),
                        ) {
                            Text(text = stringResource(R.string.workspaces_channel_members_action))
                        }
                    }
                }
            }
        }

        if (context.hasActionableDrift) {
            val report = context.driftReport ?: return@Column
            val tone = channelToneColors(ChannelTone.WARNING)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = tone.container,
                contentColor = tone.content,
                border = tone.noticeBorder(),
                modifier = Modifier.fillMaxWidth().testTag("channel_roster_drift_banner"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Sync,
                        contentDescription = null,
                        tint = tone.icon,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.workspaces_drift_banner_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = report.driftSummary(),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = onReconcileDrift,
                        enabled = !context.isReconcilingDrift,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("channel_roster_drift_sync_cta"),
                    ) {
                        if (context.isReconcilingDrift) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(text = stringResource(R.string.workspaces_drift_sync_cta))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelOd1cStatusBanners(
    context: ChannelTranscriptContext,
    onRefreshAuthOutage: (() -> Unit)?,
) {
    if (context.hasActiveAuthOutage) {
        context.authOutageState?.let { outage ->
            ChannelAuthOutageBanner(
                outageState = outage,
                onRefreshStatus = onRefreshAuthOutage,
            )
        }
    } else {
        context.authRateLimitRetryAfterSeconds?.let { retrySecs ->
            ChannelAuthRateLimitedBanner(retryAfterSeconds = retrySecs)
        }
    }
    if (!context.spacesUnsupportedError.isNullOrBlank()) {
        SpacesUnsupportedByPdsBanner(detailMessage = context.spacesUnsupportedError)
    }
}

/**
 * Local Bluesky block placeholder in a workspace `#channel` transcript (`Spec §6.1`).
 * Never triggers server-side pairwise `getRelationships` calls; offers an accessible >=48dp
 * `"Show hidden message"` toggle to reveal or re-collapse locally.
 */
@Composable
fun CollapsedBlockedChannelMessageRow(
    messageId: String,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    modifier: Modifier = Modifier,
    revealedContent: @Composable () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag("blocked_channel_message_$messageId"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.workspaces_blocked_message_notice),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onToggleReveal,
                    modifier =
                        Modifier
                            .heightIn(min = 48.dp)
                            .testTag("blocked_channel_message_toggle_$messageId"),
                ) {
                    Text(
                        text =
                            if (isRevealed) {
                                stringResource(R.string.workspaces_blocked_message_hide)
                            } else {
                                stringResource(R.string.workspaces_blocked_message_show)
                            },
                    )
                }
            }
        }
        if (isRevealed) {
            revealedContent()
        }
    }
}

/**
 * Replaces the message composer when posting is gated by `postPolicy`, `archived`,
 * `UnverifiedWorkspaceBinding`, or missing `@member` sign-in (`Spec §5.3`, `§5.4`, `§9.2`).
 */
@Composable
fun ReadOnlyChannelComposerNotice(
    context: ChannelTranscriptContext,
    modifier: Modifier = Modifier,
) {
    val icon =
        when {
            context.bindingStatus is WorkspaceBindingStatus.UnverifiedWorkspaceBinding -> Icons.Filled.Warning
            context.archived -> Icons.Filled.Archive
            else -> Icons.Filled.Campaign
        }
    val text =
        when {
            context.requiresApprovingMemberSignIn != null ->
                stringResource(
                    R.string.workspaces_acting_as_group_signin_title,
                    context.requiresApprovingMemberSignIn,
                )
            context.bindingStatus is WorkspaceBindingStatus.UnverifiedWorkspaceBinding ->
                stringResource(R.string.workspaces_composer_unverified_binding)
            context.archived -> stringResource(R.string.workspaces_composer_archived)
            context.postPolicy == ChannelPostPolicy.ADMINS_ONLY ->
                stringResource(R.string.workspaces_composer_admins_only)
            else -> stringResource(R.string.workspaces_composer_mods_only)
        }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("channel_readonly_composer_notice"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun ChannelTranscriptComponentsPreview() {
    val ctx =
        ChannelTranscriptContext(
            conversationId = "convo-announcements",
            workspaceGroupDid = "did:plc:catbirdteam000000000001",
            workspaceHandle = "design.groups.catbird.blue",
            workspaceDisplayName = "Catbird Design",
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            channelName = "announcements",
            channelTopic = "Release announcements",
            channelSpaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
            channelRkey = "ch-announcements",
            postPolicy = ChannelPostPolicy.ADMINS_ONLY,
            viewerMlsRole = MemberRole.ADMIN,
            bindingStatus = WorkspaceBindingStatus.Verified,
            driftReport =
                WorkspaceDriftReport(
                    groupDid = "did:plc:catbirdteam000000000001",
                    conversationId = "convo-announcements",
                    channelSpaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                    channelRkey = "ch-announcements",
                    bindingStatus = WorkspaceBindingStatus.Verified,
                    membersToRemove = listOf("did:plc:ejected000000000000001"),
                    roleUpdates = emptyList(),
                    inviteLinkRotationNeeded = true,
                    affectedUnjoinedChannels = listOf("convo-eng"),
                ),
            actingAsGroupHandle = "@design.groups.catbird.blue",
            actingAsMemberHandle = "@alice.bsky.social",
        )
    CatbirdTheme(dynamicColor = false) {
        Surface {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ChannelHeaderBadgesRow(context = ctx)
                ChannelTranscriptBanners(
                    context = ctx,
                    onRetryHostSync = {},
                    onReconcileDrift = {},
                )
                CollapsedBlockedChannelMessageRow(
                    messageId = "msg-blocked",
                    isRevealed = false,
                    onToggleReveal = {},
                ) {}
                ReadOnlyChannelComposerNotice(
                    context = ctx.copy(viewerMlsRole = MemberRole.MEMBER),
                )
            }
        }
    }
}
