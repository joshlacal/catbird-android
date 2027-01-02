package blue.catbird.feature.chat.workspaces

import androidx.compose.runtime.Immutable
import blue.catbird.mls.ChannelD1QuarantineRecord
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelRosterLeaf
import blue.catbird.mls.ChannelRosterParticipant
import blue.catbird.mls.ChannelVerificationProgress
import blue.catbird.mls.MlsChannelScalingBridge
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.MlsWorkspaceBridge
import blue.catbird.mls.PaginatedRosterPage

/** One logical channel member merged with their active/dormant MLS device leaves. */
@Immutable
data class ChannelRosterMemberRow(
    val userDid: String,
    val role: String,
    val status: String,
    val leafCount: Int,
    val dormantLeafCount: Int,
    val leaves: List<ChannelRosterLeaf>,
) {
    val hasDormantLeaves: Boolean
        get() = dormantLeafCount > 0
}

/** Paginated channel roster & dormant-leaf state for the Member Drawer (`Spec §6.4 #1–#2`). */
@Immutable
data class ChannelMemberDrawerState(
    val conversationId: String = "",
    val rosterVersion: Long? = null,
    val memberCount: Int = 0,
    val leafCount: Int = 0,
    val participants: List<ChannelRosterParticipant> = emptyList(),
    val leaves: List<ChannelRosterLeaf> = emptyList(),
    val nextCursor: String? = null,
    val isLoadingInitial: Boolean = false,
    val isLoadingMore: Boolean = false,
    val restartedFromSnapshotChange: Boolean = false,
    val isCleaningDormantLeaves: Boolean = false,
    val lastCleanedDormantCount: Int? = null,
    val errorMessage: String? = null,
) {
    val hasMore: Boolean
        get() = !nextCursor.isNullOrBlank()

    val dormantLeaves: List<ChannelRosterLeaf>
        get() = leaves.filter(::isLeafDormant)

    val dormantLeafCount: Int
        get() = dormantLeaves.size

    val memberRows: List<ChannelRosterMemberRow>
        get() {
            val leavesByDid = leaves.groupBy { MlsSdkManager.normalizeAccountDid(it.userDid) }
            return participants.map { participant ->
                val canonicalDid = MlsSdkManager.normalizeAccountDid(participant.userDid)
                val memberLeaves = leavesByDid[canonicalDid].orEmpty()
                val dormantCount = memberLeaves.count(::isLeafDormant)
                val effectiveLeafCount = maxOf(participant.leafCount.toInt(), memberLeaves.size)
                ChannelRosterMemberRow(
                    userDid = participant.userDid,
                    role = participant.role,
                    status = participant.status,
                    leafCount = effectiveLeafCount,
                    dormantLeafCount = dormantCount,
                    leaves = memberLeaves,
                )
            }
        }
}

/** Per-channel Wave 2 scaling state owned by [WorkspaceViewModel]. */
@Immutable
data class ChannelScalingUiState(
    val rosterByConversationId: Map<String, ChannelMemberDrawerState> = emptyMap(),
    val d1ProgressByConversationId: Map<String, ChannelVerificationProgress> = emptyMap(),
    val d1QuarantinedByConversationId: Map<String, List<ChannelD1QuarantineRecord>> = emptyMap(),
    val advancingD1ConversationIds: Set<String> = emptySet(),
    val notificationModeByConversationId: Map<String, ChannelNotificationMode> = emptyMap(),
    val updatingNotificationModeIds: Set<String> = emptySet(),
    val activeMemberDrawerConversationId: String? = null,
)

/** Outcome of one paginated roster fetch, noting if a `409 SnapshotChanged` restart occurred. */
internal data class RosterPageLoadResult(
    val page: PaginatedRosterPage,
    val restarted: Boolean,
)

internal fun isLeafDormant(leaf: ChannelRosterLeaf): Boolean = leaf.isDormant || leaf.deviceStatus.equals("dormant", ignoreCase = true)

internal fun effectiveChannelNotificationMode(
    explicitOrCached: ChannelNotificationMode?,
    memberCount: Int,
): ChannelNotificationMode = explicitOrCached ?: MlsChannelScalingBridge.defaultChannelNotificationMode(memberCount)

/** Normalized visual state for background `D-1` device-key verification badges and cards. */
internal enum class ChannelD1VisualState {
    NONE,
    VERIFYING,
    VERIFIED,
    WARNING,
}

internal fun resolveChannelD1VisualState(
    progress: ChannelVerificationProgress?,
    quarantinedCount: Int,
): ChannelD1VisualState {
    val hasFailed = (progress?.failedLeaves ?: 0u) > 0u || quarantinedCount > 0
    return when {
        hasFailed -> ChannelD1VisualState.WARNING
        progress == null -> ChannelD1VisualState.NONE
        progress.fullyVerified && progress.totalLeaves > 0u -> ChannelD1VisualState.VERIFIED
        progress.pendingLeaves > 0u -> ChannelD1VisualState.VERIFYING
        else -> ChannelD1VisualState.NONE
    }
}

/**
 * Merges a [PaginatedRosterPage] into [current]. When [append] is `false` (initial load,
 * manual refresh, or automatic `409 SnapshotChanged` restart), prior pages are replaced.
 */
internal fun mergeRosterPage(
    current: ChannelMemberDrawerState,
    page: PaginatedRosterPage,
    append: Boolean,
    restarted: Boolean,
): ChannelMemberDrawerState {
    val mergedParticipants =
        if (append) {
            val byDid = LinkedHashMap<String, ChannelRosterParticipant>()
            current.participants.forEach { byDid[MlsSdkManager.normalizeAccountDid(it.userDid)] = it }
            page.participants.forEach { byDid[MlsSdkManager.normalizeAccountDid(it.userDid)] = it }
            byDid.values.toList()
        } else {
            page.participants
        }
    val mergedLeaves =
        if (append) {
            val byKey = LinkedHashMap<Pair<String, String>, ChannelRosterLeaf>()
            current.leaves.forEach { byKey[MlsSdkManager.normalizeAccountDid(it.userDid) to it.deviceId] = it }
            page.leaves.forEach { byKey[MlsSdkManager.normalizeAccountDid(it.userDid) to it.deviceId] = it }
            byKey.values.toList()
        } else {
            page.leaves
        }
    return current.copy(
        conversationId = page.conversationId.ifBlank { current.conversationId },
        rosterVersion = page.rosterVersion,
        memberCount = maxOf(page.memberCount.toInt(), mergedParticipants.size),
        leafCount = maxOf(page.leafCount.toInt(), mergedLeaves.size),
        participants = mergedParticipants,
        leaves = mergedLeaves,
        nextCursor = page.nextCursor?.takeIf { it.isNotBlank() },
        isLoadingInitial = false,
        isLoadingMore = false,
        restartedFromSnapshotChange = restarted,
        errorMessage = null,
    )
}

/**
 * Fetches one page via [fetchPage], automatically restarting from `cursor = null, rosterVersion = null`
 * when `mls-ds` returns `409 SnapshotChanged` (`Spec §6.4 #1`, bounded by [maxRestarts]).
 */
internal suspend fun fetchRosterPageWithSnapshotRestart(
    initialCursor: String?,
    initialRosterVersion: Long?,
    maxRestarts: Int = MlsWorkspaceBridge.MAX_ROSTER_SNAPSHOT_RESTARTS,
    fetchPage: suspend (cursor: String?, rosterVersion: Long?) -> PaginatedRosterPage,
): RosterPageLoadResult {
    var cursor = initialCursor
    var rosterVersion = initialRosterVersion
    var restarted = false
    var attempt = 0
    while (true) {
        val result = runCatching { fetchPage(cursor, rosterVersion) }
        val page = result.getOrNull()
        if (page != null) {
            return RosterPageLoadResult(page = page, restarted = restarted)
        }
        val error = result.exceptionOrNull()!!
        if (!MlsChannelScalingBridge.isSnapshotChangedError(error) || attempt >= maxRestarts) {
            throw error
        }
        cursor = null
        rosterVersion = null
        restarted = true
        attempt += 1
    }
}
