package blue.catbird.feature.chat.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import blue.catbird.mls.ChannelD1QuarantineRecord
import blue.catbird.mls.ChannelEraStateDto
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelRosterLeaf
import blue.catbird.mls.ChannelRosterParticipant
import blue.catbird.mls.ChannelVerificationProgress
import blue.catbird.mls.MlsSdkManager
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

/**
 * Material 3 Expressive modal bottom sheet for Wave 2 Scalable MLS Channels (`Spec §6.4–§6.5`):
 * - Paginated Member Drawer (`getConversationRoster` cursor pagination, Load More / Refresh,
 *   automatic `409 SnapshotChanged` restart notice, member/device counts, 60-day dormant leaf badges)
 * - Non-blocking background `D-1` verification status card (verified / verifying / `O12` warning)
 * - Per-channel push notification mode picker (`All | Mentions | Muted`, `>50` member default `Mentions`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelMemberDrawerSheet(
    channelName: String,
    canManageRoster: Boolean,
    rosterState: ChannelMemberDrawerState,
    d1Progress: ChannelVerificationProgress?,
    d1QuarantinedEntries: List<ChannelD1QuarantineRecord>,
    isAdvancingD1: Boolean,
    notificationMode: ChannelNotificationMode,
    isUpdatingNotificationMode: Boolean,
    onRefreshRoster: () -> Unit,
    onLoadMoreRoster: () -> Unit,
    onAdvanceD1Verification: () -> Unit,
    onSelectNotificationMode: (ChannelNotificationMode) -> Unit,
    onCleanupDormantLeaves: () -> Unit,
    onDismiss: () -> Unit,
    historyVisibility: ChannelHistoryVisibilityDto = ChannelHistoryVisibilityDto.Shared,
    isUpdatingHistoryVisibility: Boolean = false,
    eraState: ChannelEraStateDto? = null,
    isRollingEra: Boolean = false,
    isBindingChannel: Boolean = false,
    onSelectHistoryVisibility: ((ChannelHistoryVisibilityDto) -> Unit)? = null,
    onRequestEraRoll: (() -> Unit)? = null,
    onSetWorkspaceBinding: (() -> Unit)? = null,
    memberNames: Map<String, ChannelMemberName> = emptyMap(),
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        ChannelMemberDrawerContent(
            channelName = channelName,
            canManageRoster = canManageRoster,
            rosterState = rosterState,
            d1Progress = d1Progress,
            d1QuarantinedEntries = d1QuarantinedEntries,
            isAdvancingD1 = isAdvancingD1,
            notificationMode = notificationMode,
            isUpdatingNotificationMode = isUpdatingNotificationMode,
            onRefreshRoster = onRefreshRoster,
            onLoadMoreRoster = onLoadMoreRoster,
            onAdvanceD1Verification = onAdvanceD1Verification,
            onSelectNotificationMode = onSelectNotificationMode,
            onCleanupDormantLeaves = onCleanupDormantLeaves,
            historyVisibility = historyVisibility,
            isUpdatingHistoryVisibility = isUpdatingHistoryVisibility,
            eraState = eraState,
            isRollingEra = isRollingEra,
            isBindingChannel = isBindingChannel,
            onSelectHistoryVisibility = onSelectHistoryVisibility,
            onRequestEraRoll = onRequestEraRoll,
            onSetWorkspaceBinding = onSetWorkspaceBinding,
            memberNames = memberNames,
        )
    }
}

@Composable
internal fun ChannelMemberDrawerContent(
    channelName: String,
    canManageRoster: Boolean,
    rosterState: ChannelMemberDrawerState,
    d1Progress: ChannelVerificationProgress?,
    d1QuarantinedEntries: List<ChannelD1QuarantineRecord>,
    isAdvancingD1: Boolean,
    notificationMode: ChannelNotificationMode,
    isUpdatingNotificationMode: Boolean,
    onRefreshRoster: () -> Unit,
    onLoadMoreRoster: () -> Unit,
    onAdvanceD1Verification: () -> Unit,
    onSelectNotificationMode: (ChannelNotificationMode) -> Unit,
    onCleanupDormantLeaves: () -> Unit,
    modifier: Modifier = Modifier,
    historyVisibility: ChannelHistoryVisibilityDto = ChannelHistoryVisibilityDto.Shared,
    isUpdatingHistoryVisibility: Boolean = false,
    eraState: ChannelEraStateDto? = null,
    isRollingEra: Boolean = false,
    isBindingChannel: Boolean = false,
    onSelectHistoryVisibility: ((ChannelHistoryVisibilityDto) -> Unit)? = null,
    onRequestEraRoll: (() -> Unit)? = null,
    onSetWorkspaceBinding: (() -> Unit)? = null,
    memberNames: Map<String, ChannelMemberName> = emptyMap(),
) {
    val rows = rosterState.memberRows
    val refreshCd = stringResource(R.string.workspaces_channel_members_refresh)
    var pendingVisibility by remember(historyVisibility) { mutableStateOf(historyVisibility) }

    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag("channel_member_drawer"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            ChannelMemberDrawerHeader(
                channelName = channelName,
                memberCount = rosterState.memberCount,
                leafCount = rosterState.leafCount,
                isLoading = rosterState.isLoadingInitial,
                refreshCd = refreshCd,
                onRefreshRoster = onRefreshRoster,
            )
        }

        item(key = "d1_status") {
            if (d1Progress != null || d1QuarantinedEntries.isNotEmpty()) {
                ChannelD1VerificationCard(
                    progress = d1Progress,
                    quarantinedCount = d1QuarantinedEntries.size,
                    isAdvancing = isAdvancingD1,
                    onAdvance = onAdvanceD1Verification,
                )
            }
        }

        item(key = "notification_mode") {
            ChannelNotificationModePicker(
                selectedMode = notificationMode,
                memberCount = rosterState.memberCount,
                isUpdating = isUpdatingNotificationMode,
                onSelectMode = onSelectNotificationMode,
            )
        }

        if (onSelectHistoryVisibility != null) {
            channelMemberArchiveAndBindingItems(
                ChannelMemberArchiveSectionConfig(
                    pendingVisibility = pendingVisibility,
                    canManageRoster = canManageRoster,
                    isUpdatingHistoryVisibility = isUpdatingHistoryVisibility,
                    eraState = eraState,
                    isRollingEra = isRollingEra,
                    isBindingChannel = isBindingChannel,
                    onPendingVisibilityChange = { pendingVisibility = it },
                    onApplyHistoryVisibility = { onSelectHistoryVisibility(pendingVisibility) },
                    onRequestEraRoll = onRequestEraRoll,
                    onSetWorkspaceBinding = onSetWorkspaceBinding,
                ),
            )
        }

        if (rosterState.dormantLeafCount > 0) {
            item(key = "dormant_summary") {
                DormantLeavesSummaryCard(
                    dormantCount = rosterState.dormantLeafCount,
                    canManageRoster = canManageRoster,
                    isCleaning = rosterState.isCleaningDormantLeaves,
                    onCleanup = onCleanupDormantLeaves,
                )
            }
        }

        item(key = "roster_section_divider") {
            HorizontalDivider()
        }

        if (rosterState.restartedFromSnapshotChange) {
            item(key = "snapshot_restarted_notice") {
                val tone = channelToneColors(ChannelTone.NEUTRAL)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tone.container,
                    contentColor = tone.content,
                    modifier = Modifier.fillMaxWidth().testTag("channel_roster_restarted_notice"),
                ) {
                    Text(
                        text = stringResource(R.string.workspaces_channel_members_restarted_notice),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        if (!rosterState.errorMessage.isNullOrBlank()) {
            item(key = "roster_error") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth().testTag("channel_roster_error"),
                ) {
                    Text(
                        text = rosterState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }

        if (rosterState.isLoadingInitial && rows.isEmpty()) {
            item(key = "roster_loading") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.workspaces_channel_members_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (rows.isEmpty()) {
            item(key = "roster_empty") {
                Text(
                    text = stringResource(R.string.workspaces_channel_members_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        } else {
            items(
                items = rows,
                key = { it.userDid },
                contentType = { "channel_member" },
            ) { member ->
                ChannelRosterMemberListItem(
                    member = member,
                    label = memberNames[MlsSdkManager.normalizeAccountDid(member.userDid)]?.fullLabel ?: member.userDid,
                )
            }
        }

        item(key = "roster_footer") {
            ChannelRosterFooterControls(
                hasMore = rosterState.hasMore,
                isLoadingMore = rosterState.isLoadingMore,
                isLoadingInitial = rosterState.isLoadingInitial,
                onLoadMore = onLoadMoreRoster,
                onRefresh = onRefreshRoster,
            )
        }
    }
}

private data class ChannelMemberArchiveSectionConfig(
    val pendingVisibility: ChannelHistoryVisibilityDto,
    val canManageRoster: Boolean,
    val isUpdatingHistoryVisibility: Boolean,
    val eraState: ChannelEraStateDto?,
    val isRollingEra: Boolean,
    val isBindingChannel: Boolean,
    val onPendingVisibilityChange: (ChannelHistoryVisibilityDto) -> Unit,
    val onApplyHistoryVisibility: () -> Unit,
    val onRequestEraRoll: (() -> Unit)?,
    val onSetWorkspaceBinding: (() -> Unit)?,
)

private fun LazyListScope.channelMemberArchiveAndBindingItems(config: ChannelMemberArchiveSectionConfig) {
    item(key = "history_visibility") {
        ChannelHistoryVisibilityPicker(
            selectedVisibility = config.pendingVisibility,
            onSelectVisibility = config.onPendingVisibilityChange,
            enabled = config.canManageRoster,
            isUpdating = config.isUpdatingHistoryVisibility,
            onApply = if (config.canManageRoster) config.onApplyHistoryVisibility else null,
        )
    }
    if (config.eraState?.eraArchiveUnavailable == true && config.onRequestEraRoll != null) {
        item(key = "era_unavailable") {
            ChannelEraUnavailableCard(
                canRollEra = config.canManageRoster,
                isRolling = config.isRollingEra,
                onRequestEraRoll = config.onRequestEraRoll,
            )
        }
    }
    if (config.canManageRoster && config.onSetWorkspaceBinding != null) {
        item(key = "od1c_workspace_binding") {
            ChannelDrawerBindWorkspaceButton(
                isBindingChannel = config.isBindingChannel,
                onSetWorkspaceBinding = config.onSetWorkspaceBinding,
            )
        }
    }
}

@Composable
private fun ChannelDrawerBindWorkspaceButton(
    isBindingChannel: Boolean,
    onSetWorkspaceBinding: () -> Unit,
) {
    OutlinedButton(
        onClick = onSetWorkspaceBinding,
        enabled = !isBindingChannel,
        shape = CircleShape,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("drawer_bind_channel_cta"),
    ) {
        if (isBindingChannel) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(text = stringResource(R.string.workspaces_od1c_binding_channel))
        } else {
            Text(text = stringResource(R.string.workspaces_od1c_bind_channel_cta))
        }
    }
}

@Composable
private fun ChannelMemberDrawerHeader(
    channelName: String,
    memberCount: Int,
    leafCount: Int,
    isLoading: Boolean,
    refreshCd: String,
    onRefreshRoster: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Groups,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "#$channelName",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text =
                    stringResource(
                        R.string.workspaces_channel_members_count_summary,
                        memberCount,
                        leafCount,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("channel_roster_count_summary"),
            )
        }
        IconButton(
            onClick = onRefreshRoster,
            enabled = !isLoading,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("channel_roster_refresh_icon"),
        ) {
            Icon(imageVector = Icons.Filled.Refresh, contentDescription = refreshCd)
        }
    }
}

@Composable
private fun ChannelRosterMemberListItem(
    member: ChannelRosterMemberRow,
    label: String,
) {
    val roleLabel =
        when (member.role.lowercase()) {
            "admin" -> stringResource(R.string.workspaces_channel_member_role_admin)
            "moderator" -> stringResource(R.string.workspaces_channel_member_role_moderator)
            else -> stringResource(R.string.workspaces_channel_member_role_member)
        }
    val roleTone =
        when (member.role.lowercase()) {
            "admin", "moderator" -> channelToneColors(ChannelTone.ACCENT)
            else -> channelToneColors(ChannelTone.NEUTRAL)
        }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("channel_roster_member_${member.userDid}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = roleTone.container,
                        contentColor = roleTone.content,
                    ) {
                        Text(
                            text = roleLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = pluralStringResource(R.plurals.workspaces_channel_member_devices_count, member.leafCount, member.leafCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (member.hasDormantLeaves) {
                        val dormantTone = channelToneColors(ChannelTone.NEUTRAL)
                        Surface(
                            shape = CircleShape,
                            color = dormantTone.container,
                            contentColor = dormantTone.content,
                            modifier = Modifier.testTag("channel_member_dormant_badge_${member.userDid}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = stringResource(R.string.workspaces_channel_dormant_badge, member.dormantLeafCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelRosterFooterControls(
    hasMore: Boolean,
    isLoadingMore: Boolean,
    isLoadingInitial: Boolean,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasMore) {
            Button(
                onClick = onLoadMore,
                enabled = !isLoadingMore && !isLoadingInitial,
                shape = CircleShape,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("channel_roster_load_more_cta"),
            ) {
                if (isLoadingMore) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(text = stringResource(R.string.workspaces_channel_members_load_more))
                }
            }
        }
        OutlinedButton(
            onClick = onRefresh,
            enabled = !isLoadingInitial && !isLoadingMore,
            shape = CircleShape,
            modifier =
                Modifier
                    .then(if (hasMore) Modifier else Modifier.fillMaxWidth())
                    .heightIn(min = 48.dp)
                    .testTag("channel_roster_refresh_cta"),
        ) {
            Text(text = stringResource(R.string.workspaces_channel_members_refresh))
        }
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 820)
@Composable
private fun ChannelMemberDrawerPreview() {
    val sampleState =
        ChannelMemberDrawerState(
            conversationId = "convo-large-channel",
            rosterVersion = 12L,
            memberCount = 420,
            leafCount = 612,
            participants =
                listOf(
                    ChannelRosterParticipant("did:plc:alice0000000000000000001", "admin", "active", 2u, null, null, null),
                    ChannelRosterParticipant("did:plc:bob000000000000000000002", "moderator", "active", 2u, null, null, null),
                    ChannelRosterParticipant("did:plc:carol0000000000000000003", "member", "active", 1u, null, null, null),
                ),
            leaves =
                listOf(
                    ChannelRosterLeaf("did:plc:alice0000000000000000001", "dev-1", "member", "k1", "active", false),
                    ChannelRosterLeaf("did:plc:bob000000000000000000002", "dev-old", "member", "k2", "dormant", true),
                ),
            nextCursor = "cursor-page-2",
        )
    val progress =
        ChannelVerificationProgress(
            conversationId = "convo-large-channel",
            totalLeaves = 612u,
            verifiedLeaves = 480u,
            pendingLeaves = 132u,
            failedLeaves = 0u,
            fullyVerified = false,
            quarantinedLeafIdentities = emptyList(),
        )
    CatbirdTheme(dynamicColor = false) {
        Surface {
            ChannelMemberDrawerContent(
                channelName = "engineering",
                canManageRoster = true,
                rosterState = sampleState,
                d1Progress = progress,
                d1QuarantinedEntries = emptyList(),
                isAdvancingD1 = false,
                notificationMode = ChannelNotificationMode.MENTIONS,
                isUpdatingNotificationMode = false,
                onRefreshRoster = {},
                onLoadMoreRoster = {},
                onAdvanceD1Verification = {},
                onSelectNotificationMode = {},
                onCleanupDormantLeaves = {},
            )
        }
    }
}
