package blue.catbird.feature.chat.workspaces

import androidx.compose.runtime.Immutable
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelAuthOutageState
import blue.catbird.mls.ChannelD1QuarantineRecord
import blue.catbird.mls.ChannelEraStateDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.ChannelVerificationProgress
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsChannelArchiveBridge
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.MlsWorkspaceBridge
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceDriftReport
import blue.catbird.mls.WorkspaceSummary

/** Active left-rail selection in the Chats tab. */
@Immutable
sealed interface WorkspaceDestination {
    data object DirectMessages : WorkspaceDestination

    data class Workspace(
        val groupDid: String,
    ) : WorkspaceDestination
}

/** Active OAuth session identity state for Workspaces & MLS Chat (`Spec §9.2`). */
@Immutable
sealed interface WorkspaceSessionState {
    data class Personal(
        val actorDid: String,
        val handle: String? = null,
    ) : WorkspaceSessionState

    /**
     * `"Acting as @group via @member"` where `@member` is signed in on this device.
     * The Workspace rail auto-selects [groupDid] while all MLS device/key/mailbox ops
     * run strictly under [memberDid].
     */
    data class ActingAsGroupRouted(
        val groupDid: String,
        val groupHandle: String?,
        val memberDid: String,
        val memberHandle: String?,
    ) : WorkspaceSessionState

    /**
     * `"Acting as @group via @member"` where `@member` is NOT signed in on this device.
     * Chat displays a sign-in prompt naming `@member` and never enrolls [groupDid].
     */
    data class ActingAsGroupMemberSignInRequired(
        val groupDid: String,
        val groupHandle: String?,
        val memberDid: String,
        val memberHandle: String?,
    ) : WorkspaceSessionState

    val isGroupSession: Boolean
        get() = this is ActingAsGroupRouted || this is ActingAsGroupMemberSignInRequired

    val activeGroupDid: String?
        get() =
            when (this) {
                is Personal -> null
                is ActingAsGroupRouted -> groupDid
                is ActingAsGroupMemberSignInRequired -> groupDid
            }
}

/** Tabs inside the `+` Workspaces bottom sheet (`Spec §4.2`). */
enum class CreateJoinWorkspaceTab {
    CREATE,
    YOUR_GROUPS,
    JOIN,
}

/** Workspace-channel metadata projected into [blue.catbird.feature.chat.ConversationDetailScreen]. */
@Immutable
data class ChannelTranscriptContext(
    val conversationId: String,
    val workspaceGroupDid: String,
    val workspaceHandle: String,
    val workspaceDisplayName: String,
    val hostOrigin: String,
    val hostDid: String,
    val channelName: String,
    val channelTopic: String?,
    val channelSpaceUri: String,
    val channelRkey: String,
    val postPolicy: ChannelPostPolicy,
    val viewerMlsRole: MemberRole,
    val bindingStatus: WorkspaceBindingStatus,
    val archived: Boolean = false,
    val driftReport: WorkspaceDriftReport? = null,
    val isReconcilingDrift: Boolean = false,
    val hostUnreachableReason: String? = null,
    val actingAsGroupHandle: String? = null,
    val actingAsMemberHandle: String? = null,
    val requiresApprovingMemberSignIn: String? = null,
    val postPolicyRejectionCount: Int = 0,
    val channelMemberCount: Int? = null,
    val channelLeafCount: Int? = null,
    val d1Progress: ChannelVerificationProgress? = null,
    val d1QuarantinedEntries: List<ChannelD1QuarantineRecord> = emptyList(),
    val isAdvancingD1: Boolean = false,
    val notificationMode: ChannelNotificationMode? = null,
    val isUpdatingNotificationMode: Boolean = false,
    val eraState: ChannelEraStateDto? = null,
    val historyVisibility: ChannelHistoryVisibilityDto? = null,
    val scrollbackState: ChannelArchiveScrollbackState? = null,
    val authOutageState: ChannelAuthOutageState? = null,
    val od1cEnabled: Boolean = false,
    val spacesUnsupportedError: String? = null,
    val memberNames: Map<String, ChannelMemberName> = emptyMap(),
) {
    val effectiveNotificationMode: ChannelNotificationMode
        get() = effectiveChannelNotificationMode(notificationMode, channelMemberCount ?: 0)

    val effectiveHistoryVisibility: ChannelHistoryVisibilityDto
        get() =
            historyVisibility
                ?: scrollbackState?.effectiveHistoryVisibility
                ?: eraState?.historyVisibility
                ?: ChannelHistoryVisibilityDto.Shared

    val hasActiveAuthOutage: Boolean
        get() = hasActiveChannelAuthOutage(authOutageState)

    val authRateLimitRetryAfterSeconds: Int?
        get() = activeRateLimitRetryAfterSeconds(authOutageState)

    val hasD1Warning: Boolean
        get() = (d1Progress?.failedLeaves ?: 0u) > 0u || d1QuarantinedEntries.isNotEmpty()

    val isD1Verifying: Boolean
        get() {
            val progress = d1Progress ?: return false
            return !progress.fullyVerified && progress.pendingLeaves > 0u && !hasD1Warning
        }
    val isPrivateSpace: Boolean
        get() = !channelSpaceUri.endsWith("/${MlsWorkspaceBridge.DEFAULT_CHANNELS_SKEY}")

    val isRestrictedPostPolicy: Boolean
        get() = postPolicy != ChannelPostPolicy.ALL_MEMBERS

    val canManageRoster: Boolean
        get() = viewerMlsRole == MemberRole.ADMIN || viewerMlsRole == MemberRole.MODERATOR

    val hasActionableDrift: Boolean
        get() {
            val report = driftReport ?: return false
            return canManageRoster &&
                (
                    report.membersToRemove.isNotEmpty() ||
                        report.roleUpdates.isNotEmpty() ||
                        report.inviteLinkRotationNeeded ||
                        report.affectedUnjoinedChannels.isNotEmpty()
                )
        }

    val canViewerPost: Boolean
        get() {
            if (archived) return false
            if (requiresApprovingMemberSignIn != null) return false
            if (bindingStatus is WorkspaceBindingStatus.UnverifiedWorkspaceBinding) return false
            return when (postPolicy) {
                ChannelPostPolicy.ALL_MEMBERS -> true
                ChannelPostPolicy.MODERATORS_AND_ADMINS ->
                    viewerMlsRole == MemberRole.ADMIN || viewerMlsRole == MemberRole.MODERATOR
                ChannelPostPolicy.ADMINS_ONLY -> viewerMlsRole == MemberRole.ADMIN
            }
        }
}

/** Channel grouped under an optional category for sidebar rendering. */
@Immutable
data class WorkspaceCategorySection(
    val category: CategoryRecordDto?,
    val channels: List<ChannelRecordDto>,
    val isCollapsed: Boolean,
)

/** Top-level UI state owned by [WorkspaceViewModel]. */
@Immutable
data class WorkspaceUiState(
    val isOptedIn: Boolean = false,
    val workspaces: List<WorkspaceSummary> = emptyList(),
    val joinedGroupsWithoutChannels: List<JoinedGroupWithoutChannels> = emptyList(),
    val selectedDestination: WorkspaceDestination = WorkspaceDestination.DirectMessages,
    val sessionState: WorkspaceSessionState = WorkspaceSessionState.Personal(actorDid = ""),
    val collapsedCategoryRkeys: Set<String> = emptySet(),
    val unreadCountByConversationId: Map<String, Int> = emptyMap(),
    val joinedConversationIds: Set<String> = emptySet(),
    val driftReportsByConversationId: Map<String, WorkspaceDriftReport> = emptyMap(),
    val reconcilingConversationIds: Set<String> = emptySet(),
    val hostErrorByGroupDid: Map<String, String> = emptyMap(),
    val isLoadingWorkspaces: Boolean = false,
    val needsPermissions: Boolean = false,
    val isRequestingPermissions: Boolean = false,
    val permissionPageUrl: String? = null,
    val isDiscoveringExternalGroups: Boolean = false,
    val isCreatingWorkspace: Boolean = false,
    val enablingChannelsGroupDid: String? = null,
    val isJoiningWorkspace: Boolean = false,
    val isMutatingChannel: Boolean = false,
    val showCreateJoinSheet: Boolean = false,
    val activeCreateJoinTab: CreateJoinWorkspaceTab = CreateJoinWorkspaceTab.CREATE,
    val showWorkspaceSettingsSheet: Boolean = false,
    val scaling: ChannelScalingUiState = ChannelScalingUiState(),
    val archiveAndOd1c: ChannelArchiveAndOd1cUiState = ChannelArchiveAndOd1cUiState(),
    val memberNamesByDid: Map<String, ChannelMemberName> = emptyMap(),
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
) {
    /**
     * Phone Option A auto-hide rule (`Spec §4.1`, `ctl #2`):
     * Hidden when the user has NOT opted into Workspaces AND has 0 chat-enabled workspaces
     * AND is not in an active `"Acting as @group via @member"` session.
     */
    val shouldShowWorkspaceRail: Boolean
        get() = isOptedIn || workspaces.isNotEmpty() || sessionState.isGroupSession

    val selectedWorkspace: WorkspaceSummary?
        get() {
            val targetDid = (selectedDestination as? WorkspaceDestination.Workspace)?.groupDid ?: return null
            return workspaces.firstOrNull { MlsSdkManager.canonicalDidEquals(it.groupDid, targetDid) }
        }

    val selectedUnenabledGroup: JoinedGroupWithoutChannels?
        get() {
            val targetDid = (selectedDestination as? WorkspaceDestination.Workspace)?.groupDid ?: return null
            if (selectedWorkspace != null) return null
            return joinedGroupsWithoutChannels.firstOrNull { MlsSdkManager.canonicalDidEquals(it.groupDid, targetDid) }
        }

    fun workspaceUnreadCount(workspace: WorkspaceSummary): Int =
        workspace.channels.sumOf { channel -> unreadCountByConversationId[channel.conversationId] ?: 0 }
}

/** Input form values for creating a Workspace in [CreateJoinWorkspaceSheet]. */
@Immutable
data class CreateWorkspaceForm(
    val displayName: String,
    val handle: String,
    val description: String? = null,
    val joinPolicy: String = "open",
    val useCatbirdHost: Boolean = true,
    val customHostOrigin: String = "",
    val customHostDid: String = "",
    val defaultHistoryVisibility: ChannelHistoryPolicy = ChannelHistoryPolicy.SHARED,
)

/** Input form values for creating a channel in [WorkspaceSettingsSheet]. */
@Immutable
data class CreateChannelForm(
    val name: String,
    val topic: String? = null,
    val categoryRkey: String? = null,
    val postPolicy: ChannelPostPolicy = ChannelPostPolicy.ALL_MEMBERS,
    val historyPolicy: ChannelHistoryPolicy = ChannelHistoryPolicy.SHARED,
    val historyVisibility: ChannelHistoryVisibilityDto? = null,
    val unlisted: Boolean = false,
    val allowedRoles: List<String> = emptyList(),
    val approvalRequired: Boolean? = null,
) {
    fun effectiveHistoryVisibility(): ChannelHistoryVisibilityDto =
        historyVisibility
            ?: MlsChannelArchiveBridge.fromChannelHistoryPolicy(historyPolicy, rollingDays = null)
}

/** Partitions [workspace] channels into ordered category sections plus an uncategorized tail. */
fun groupChannelsByCategory(
    workspace: WorkspaceSummary,
    collapsedCategoryRkeys: Set<String>,
): List<WorkspaceCategorySection> {
    val orderedCategories = workspace.categories.sortedBy { it.order }
    val validCategoryKeys = orderedCategories.mapTo(HashSet()) { it.rkey }
    val channelsByCategory = workspace.channels.sortedBy { it.order }.groupBy { it.categoryRkey }

    val sections = mutableListOf<WorkspaceCategorySection>()
    for (category in orderedCategories) {
        val channels = channelsByCategory[category.rkey].orEmpty()
        sections +=
            WorkspaceCategorySection(
                category = category,
                channels = channels,
                isCollapsed = category.rkey in collapsedCategoryRkeys,
            )
    }

    val uncategorized =
        workspace.channels
            .filter { ch -> ch.categoryRkey == null || ch.categoryRkey !in validCategoryKeys }
            .sortedBy { it.order }
    if (uncategorized.isNotEmpty() || sections.isEmpty()) {
        sections +=
            WorkspaceCategorySection(
                category = null,
                channels = uncategorized,
                isCollapsed = false,
            )
    }
    return sections
}

/** Formats a compact host badge label for non-Catbird BYO hosts, or `null` for `groups.catbird.blue`. */
fun formatByoHostBadge(hostOrigin: String): String? =
    hostOrigin
        .trim()
        .trimEnd('/')
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .lowercase()
        .takeIf { it.isNotEmpty() && it != "groups.catbird.blue" }

/** Formats a display host label, falling back to `groups.catbird.blue` for the default Catbird host. */
fun formatWorkspaceHostLabel(hostOrigin: String): String = formatByoHostBadge(hostOrigin) ?: "groups.catbird.blue"

/** Extracts a 1-2 character monogram for Workspace avatars in [WorkspaceRail]. */
fun workspaceMonogram(
    displayName: String,
    handle: String,
): String {
    val words =
        displayName
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
    if (words.size >= 2) {
        return "${words[0].first().uppercaseChar()}${words[1].first().uppercaseChar()}"
    }
    val source = words.firstOrNull() ?: handle.removePrefix("@").trim()
    return source.take(2).uppercase().ifEmpty { "W" }
}
