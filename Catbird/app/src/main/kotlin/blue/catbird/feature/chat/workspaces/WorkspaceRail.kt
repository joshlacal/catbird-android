package blue.catbird.feature.chat.workspaces

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceSummary
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.insets.CatbirdWindowInsets

/** Standard 64dp Material 3 Expressive Workspace Rail width (`Spec §4.1`). */
val WORKSPACE_RAIL_WIDTH = 64.dp

/**
 * Material 3 Expressive 64dp left Workspace Rail (`Spec §4.1`).
 *
 * - Top: Direct Messages & Private Groups inbox destination with aggregate unread badge.
 * - Middle: Scrollable list of joined Atmosphere Group workspaces (with shape-morphing active
 *   squircle indicator, leading selection pill, and unread badge).
 * - Bottom: Pinned `+` destination to create a Workspace, enable channels on joined external
 *   groups, or join an existing Workspace.
 *
 * Every interactive item reserves >= 48 x 48 dp touch space with >= 8 dp vertical separation
 * and honors Reduce Motion via [CatbirdMotion].
 */
@Composable
fun WorkspaceRail(
    workspaces: List<WorkspaceSummary>,
    selectedDestination: WorkspaceDestination,
    dmUnreadCount: Int,
    workspaceUnreadCount: (WorkspaceSummary) -> Int,
    onSelectDirectMessages: () -> Unit,
    onSelectWorkspace: (String) -> Unit,
    onAddWorkspaceClick: () -> Unit,
    modifier: Modifier = Modifier,
    actingAsUnlistedGroupDid: String? = null,
    actingAsGroupLabel: String? = null,
    windowInsets: WindowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier =
            modifier
                .width(WORKSPACE_RAIL_WIDTH)
                .fillMaxHeight()
                .testTag("workspace_rail"),
    ) {
        Row(modifier = Modifier.fillMaxHeight()) {
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .windowInsetsPadding(windowInsets)
                        .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val isDmSelected = selectedDestination is WorkspaceDestination.DirectMessages
                val dmLabel = stringResource(R.string.workspaces_rail_dms_label)
                val dmDescription =
                    if (dmUnreadCount > 0) {
                        stringResource(R.string.workspaces_rail_unread_cd, dmLabel, dmUnreadCount)
                    } else {
                        dmLabel
                    }

                WorkspaceRailItem(
                    isSelected = isDmSelected,
                    unreadCount = dmUnreadCount,
                    contentDescriptionText = dmDescription,
                    onClick = onSelectDirectMessages,
                    modifier = Modifier.testTag("workspace_rail_dms"),
                ) {
                    Icon(
                        imageVector =
                            if (isDmSelected) {
                                Icons.Filled.ChatBubble
                            } else {
                                Icons.Outlined.ChatBubbleOutline
                            },
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(
                    modifier = Modifier.width(32.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (actingAsUnlistedGroupDid != null &&
                        workspaces.none { MlsSdkManager.canonicalDidEquals(it.groupDid, actingAsUnlistedGroupDid) }
                    ) {
                        item(key = "acting_group_$actingAsUnlistedGroupDid") {
                            val isSelected =
                                (selectedDestination as? WorkspaceDestination.Workspace)?.let {
                                    MlsSdkManager.canonicalDidEquals(it.groupDid, actingAsUnlistedGroupDid)
                                } == true
                            val label = actingAsGroupLabel?.ifBlank { actingAsUnlistedGroupDid } ?: actingAsUnlistedGroupDid
                            WorkspaceRailItem(
                                isSelected = isSelected,
                                unreadCount = 0,
                                contentDescriptionText = label,
                                onClick = { onSelectWorkspace(actingAsUnlistedGroupDid) },
                                modifier = Modifier.testTag("workspace_rail_item_$actingAsUnlistedGroupDid"),
                            ) {
                                Text(
                                    text = workspaceMonogram(label, label),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Clip,
                                )
                            }
                        }
                    }

                    items(
                        items = workspaces,
                        key = { it.groupDid },
                    ) { workspace ->
                        val isSelected =
                            (selectedDestination as? WorkspaceDestination.Workspace)?.let {
                                MlsSdkManager.canonicalDidEquals(it.groupDid, workspace.groupDid)
                            } == true
                        val unread = workspaceUnreadCount(workspace)
                        val itemDescription =
                            if (unread > 0) {
                                stringResource(R.string.workspaces_rail_unread_cd, workspace.displayName, unread)
                            } else {
                                workspace.displayName
                            }
                        WorkspaceRailItem(
                            isSelected = isSelected,
                            unreadCount = unread,
                            contentDescriptionText = itemDescription,
                            onClick = { onSelectWorkspace(workspace.groupDid) },
                            modifier = Modifier.testTag("workspace_rail_item_${workspace.groupDid}"),
                        ) {
                            Text(
                                text = workspaceMonogram(workspace.displayName, workspace.handle),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(
                    modifier = Modifier.width(32.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Spacer(Modifier.height(8.dp))

                val addLabel = stringResource(R.string.workspaces_rail_add_label)
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable(role = Role.Button, onClick = onAddWorkspaceClick)
                            .semantics {
                                role = Role.Button
                                contentDescription = addLabel
                            }.testTag("workspace_rail_add_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            VerticalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

@Composable
private fun WorkspaceRailItem(
    isSelected: Boolean,
    unreadCount: Int,
    contentDescriptionText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val cornerRadius by animateDpAsState(
        targetValue = if (isSelected) 16.dp else 24.dp,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "railItemShape",
    )
    val indicatorHeight by animateDpAsState(
        targetValue =
            when {
                isSelected -> 28.dp
                unreadCount > 0 -> 8.dp
                else -> 0.dp
            },
        animationSpec = CatbirdMotion.spatialFast(),
        label = "railIndicatorHeight",
    )
    val containerColor by animateColorAsState(
        targetValue =
            if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "railContainerColor",
    )
    val contentColor by animateColorAsState(
        targetValue =
            if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "railContentColor",
    )

    Box(
        modifier =
            modifier
                .width(63.dp)
                .height(48.dp)
                .minimumInteractiveComponentSize()
                .clickable(role = Role.Tab, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    role = Role.Tab
                    selected = isSelected
                    contentDescription = contentDescriptionText
                },
        contentAlignment = Alignment.Center,
    ) {
        if (indicatorHeight > 0.dp) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(4.dp)
                        .height(indicatorHeight)
                        .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
                        .background(
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        ),
            )
        }

        BadgedBox(
            badge = {
                if (unreadCount > 0) {
                    Badge(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ) {
                        val badgeLabel = if (unreadCount > 99) "99+" else unreadCount.toString()
                        Text(text = badgeLabel)
                    }
                }
            },
        ) {
            Surface(
                shape = RoundedCornerShape(cornerRadius),
                color = containerColor,
                contentColor = contentColor,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    content()
                }
            }
        }
    }
}

@Preview(showBackground = true, heightDp = 640)
@Composable
private fun WorkspaceRailPreview() {
    val sampleWorkspaces =
        listOf(
            WorkspaceSummary(
                groupDid = "did:plc:catbirdteam000000000001",
                handle = "design.groups.catbird.blue",
                displayName = "Catbird Design",
                description = "Design systems",
                hostOrigin = "https://groups.catbird.blue",
                hostDid = "did:web:groups.catbird.blue",
                memberCount = 42uL,
                viewerRoles = listOf("admin"),
                viewerMlsRole = MemberRole.ADMIN,
                config =
                    WorkspaceConfigDto(
                        defaultSequencerDid = "did:web:chat.catbird.blue",
                        archiveIndexerDid = null,
                        defaultChannelSpace = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                        defaultChannelId = "ch-general",
                        defaultHistoryVisibility = "shared",
                        createdAt = "2026-12-28T00:00:00Z",
                    ),
                categories = emptyList(),
                channels = emptyList(),
            ),
            WorkspaceSummary(
                groupDid = "did:plc:tiddercomm00000000000002",
                handle = "rust.groups.tidder.online",
                displayName = "Rust ATProto",
                description = "Community",
                hostOrigin = "https://groups.tidder.online",
                hostDid = "did:web:groups.tidder.online",
                memberCount = 128uL,
                viewerRoles = listOf("member"),
                viewerMlsRole = MemberRole.MEMBER,
                config =
                    WorkspaceConfigDto(
                        defaultSequencerDid = "did:web:chat.catbird.blue",
                        archiveIndexerDid = null,
                        defaultChannelSpace = "at:space/did:plc:tiddercomm00000000000002/blue.catbird.chat.channels/default",
                        defaultChannelId = "ch-rust",
                        defaultHistoryVisibility = "shared",
                        createdAt = "2026-12-28T00:00:00Z",
                    ),
                categories = emptyList(),
                channels = emptyList(),
            ),
        )
    CatbirdTheme(dynamicColor = false) {
        WorkspaceRail(
            workspaces = sampleWorkspaces,
            selectedDestination = WorkspaceDestination.Workspace("did:plc:catbirdteam000000000001"),
            dmUnreadCount = 3,
            workspaceUnreadCount = { ws -> if (ws.groupDid.endsWith("2")) 5 else 0 },
            onSelectDirectMessages = {},
            onSelectWorkspace = {},
            onAddWorkspaceClick = {},
        )
    }
}
