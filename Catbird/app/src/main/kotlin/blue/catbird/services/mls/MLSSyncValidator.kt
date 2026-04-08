package blue.catbird.services.mls

import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton

data class SyncIssue(
    val conversationId: String,
    val type: SyncIssueType,
    val detail: String
)

enum class SyncIssueType {
    EPOCH_MISMATCH,
    SEQUENCE_GAP,
    ORPHANED_LOCAL,
    ORPHANED_SERVER,
    HEALTH_DEGRADED
}

data class SyncValidationReport(
    val issues: List<SyncIssue>,
    val checkedConversations: Int,
    val healthyConversations: Int
) {
    val hasIssues: Boolean get() = issues.isNotEmpty()
}

@Singleton
class MLSSyncValidator @Inject constructor(
    private val mlsAPIClient: MLSAPIClient,
    private val recoveryManager: MLSRecoveryManager
) {
    companion object {
        private const val TAG = "MLSSyncValidator"
    }

    suspend fun validateSyncState(
        conversationId: String,
        localEpoch: Long,
        localGroupId: String
    ): List<SyncIssue> {
        val issues = mutableListOf<SyncIssue>()

        // Compare local epoch vs server epoch
        try {
            val serverEpoch = mlsAPIClient.getEpoch(conversationId)
            if (serverEpoch.toLong() != localEpoch) {
                val delta = serverEpoch.toLong() - localEpoch
                Log.w(TAG, "Epoch mismatch for $conversationId: local=$localEpoch, server=$serverEpoch (delta=$delta)")
                issues.add(
                    SyncIssue(
                        conversationId,
                        SyncIssueType.EPOCH_MISMATCH,
                        "Local epoch $localEpoch != server epoch $serverEpoch (delta=$delta)"
                    )
                )
                // Epoch mismatch will be handled by auto-recovery during sync
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch server epoch for $conversationId: ${e.message}")
        }

        // Check if auto-recovery is in progress
        if (recoveryManager.isRecovering(conversationId)) {
            issues.add(
                SyncIssue(
                    conversationId,
                    SyncIssueType.HEALTH_DEGRADED,
                    "Auto-recovery in progress"
                )
            )
        }

        return issues
    }

    suspend fun detectDivergence(
        localConversations: Map<String, ConvoView>,
        serverConversations: List<ConvoView>
    ): List<SyncIssue> {
        val issues = mutableListOf<SyncIssue>()

        val localIds = localConversations.keys
        val serverIds = serverConversations.map { it.convoId }.toSet()

        // Conversations that exist only locally (orphaned local)
        val orphanedLocal = localIds - serverIds
        for (id in orphanedLocal) {
            Log.w(TAG, "Orphaned local conversation: $id")
            issues.add(
                SyncIssue(id, SyncIssueType.ORPHANED_LOCAL, "Conversation exists locally but not on server")
            )
        }

        // Conversations that exist only on server (orphaned server)
        val orphanedServer = serverIds - localIds
        for (id in orphanedServer) {
            Log.w(TAG, "Orphaned server conversation: $id")
            issues.add(
                SyncIssue(id, SyncIssueType.ORPHANED_SERVER, "Conversation exists on server but not locally")
            )
        }

        return issues
    }

    suspend fun fullValidation(
        localConversations: Map<String, ConvoView>
    ): SyncValidationReport {
        val allIssues = mutableListOf<SyncIssue>()
        var healthyCount = 0

        // Per-conversation epoch checks
        for ((convoId, convo) in localConversations) {
            val issues = validateSyncState(convoId, convo.epoch, convo.groupId)
            if (issues.isEmpty()) {
                healthyCount++
            } else {
                allIssues.addAll(issues)
            }
        }

        // Divergence check against server
        try {
            val (serverConvos, _) = mlsAPIClient.getConversations(limit = 100)
            val serverViews = serverConvos.map { sc ->
                ConvoView(
                    convoId = sc.conversationId,
                    groupId = sc.groupId,
                    title = "Conversation",
                    description = null,
                    epoch = sc.epoch.toLong(),
                    members = sc.members.map { MemberView(it.did.toString(), false) }
                )
            }
            allIssues.addAll(detectDivergence(localConversations, serverViews))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch server conversations for divergence check: ${e.message}")
        }

        val report = SyncValidationReport(
            issues = allIssues,
            checkedConversations = localConversations.size,
            healthyConversations = healthyCount
        )

        if (report.hasIssues) {
            Log.w(TAG, "Sync validation found ${allIssues.size} issues across ${localConversations.size} conversations")
        } else {
            Log.i(TAG, "Sync validation passed: ${localConversations.size} conversations healthy")
        }

        return report
    }
}
