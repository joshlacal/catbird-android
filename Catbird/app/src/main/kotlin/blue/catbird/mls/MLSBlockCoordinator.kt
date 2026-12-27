package blue.catbird.mls

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Outcome of attempting to leave a single MLS conversation after a block. */
enum class ConversationLeaveStatus {
    LEFT,
    LEAVE_REQUESTED,
    BLOCKED_BY_LAST_ADMIN,
    FAILED,
}

data class ConversationLeaveResult(
    val conversationId: String,
    val status: ConversationLeaveStatus,
    val message: String? = null,
)

/**
 * Structured result of blocking an account and leaving shared encrypted conversations.
 * Distinguishes immediate leaves, leave requests awaiting peer fulfillment, last-admin
 * refusals, and transient failures so the UI never claims a user left chats they are still in.
 */
data class BlockOutcome(
    val blockedDid: String,
    val left: List<String> = emptyList(),
    val leaveRequested: List<String> = emptyList(),
    val blockedByLastAdmin: List<String> = emptyList(),
    val failed: List<ConversationLeaveResult> = emptyList(),
) {
    val hasPendingOrFailedLeaves: Boolean
        get() = blockedByLastAdmin.isNotEmpty() || failed.isNotEmpty()

    fun summaryMessage(): String {
        val parts = mutableListOf<String>()
        if (left.isNotEmpty()) {
            parts += "left ${left.size} shared chat${if (left.size == 1) "" else "s"}"
        }
        if (leaveRequested.isNotEmpty()) {
            val plural = if (leaveRequested.size == 1) "" else "s"
            parts += "requested to leave ${leaveRequested.size} chat$plural (awaiting group completion)"
        }
        if (blockedByLastAdmin.isNotEmpty()) {
            parts +=
                "could not leave ${blockedByLastAdmin.size} chat${if (blockedByLastAdmin.size == 1) "" else "s"} " +
                "because you are the last admin — assign another admin or remove the blocked member first"
        }
        if (failed.isNotEmpty()) {
            parts += "failed to leave ${failed.size} chat${if (failed.size == 1) "" else "s"} (will retry on sync)"
        }
        return if (parts.isEmpty()) {
            "Account blocked"
        } else {
            "Account blocked; ${parts.joinToString("; ")}"
        }
    }
}

@Serializable
data class PendingBlockLeave(
    val conversationId: String,
    val blockedDid: String,
    val reason: String = "pending",
)

interface PendingBlockLeaveStore {
    fun loadAll(): List<PendingBlockLeave>

    fun upsert(entry: PendingBlockLeave)

    fun remove(conversationId: String)
}

class InMemoryPendingBlockLeaveStore : PendingBlockLeaveStore {
    private val lock = Any()
    private val entries = LinkedHashMap<String, PendingBlockLeave>()

    override fun loadAll(): List<PendingBlockLeave> = synchronized(lock) { entries.values.toList() }

    override fun upsert(entry: PendingBlockLeave) {
        synchronized(lock) {
            entries[entry.conversationId] = entry
        }
    }

    override fun remove(conversationId: String) {
        synchronized(lock) {
            entries.remove(conversationId)
        }
    }
}

class FilePendingBlockLeaveStore(
    private val file: File,
) : PendingBlockLeaveStore {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    override fun loadAll(): List<PendingBlockLeave> =
        synchronized(lock) {
            if (!file.exists()) return emptyList()
            runCatching {
                json.decodeFromString<List<PendingBlockLeave>>(file.readText(Charsets.UTF_8))
            }.getOrDefault(emptyList())
        }

    override fun upsert(entry: PendingBlockLeave) {
        synchronized(lock) {
            val map = loadAll().associateByTo(LinkedHashMap()) { it.conversationId }
            map[entry.conversationId] = entry
            writeAll(map.values.toList())
        }
    }

    override fun remove(conversationId: String) {
        synchronized(lock) {
            val map = loadAll().associateByTo(LinkedHashMap()) { it.conversationId }
            if (map.remove(conversationId) != null) {
                writeAll(map.values.toList())
            }
        }
    }

    private fun writeAll(entries: List<PendingBlockLeave>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(entries), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(json.encodeToString(entries), Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { Timber.w(it, "Failed to persist pending block leaves") }
    }
}

/**
 * Bridges ATProto blocks and MLS group membership.
 *
 * When the current user blocks another user, we want to:
 *   1. Publish the app.bsky.graph.block record (so everywhere honours it).
 *   2. Leave every MLS conversation that still has the blocked user as a
 *      member — 1:1 DMs and shared groups alike.
 *   3. Persist any unfinished leaves (failures or last-admin refusals) and
 *      retry them automatically via [reconcile] at MLS startup and after sync.
 *
 * Unblocking is deliberately asymmetric: it removes the block record but
 * does not try to rejoin anything.
 */
@Singleton
class MLSBlockCoordinator
    @Inject
    constructor(
        private val mls: MLSGroupEnumerator,
        private val graph: MLSGraphBlockPublisher,
    ) {
        internal var pendingLeaveStore: PendingBlockLeaveStore = InMemoryPendingBlockLeaveStore()
        internal var leaveOutcomeProvider: ((String) -> LeaveConversationOutcome?)? = null
        internal var lastAdminErrorMatcher: (Throwable) -> Boolean = MlsSdkManager::isLastAdminLeaveError

        private val reconcileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val reconcileInFlight = AtomicBoolean(false)

        @Inject
        internal fun wireRuntimeHooks(sdkManager: MlsSdkManager) {
            pendingLeaveStore =
                FilePendingBlockLeaveStore(
                    File(sdkManager.storageRootPath(), "pending-block-leaves.json"),
                )
            leaveOutcomeProvider = { convoId -> sdkManager.lastLeaveOutcome(convoId) }
            sdkManager.setOnBlockReconcileNeeded {
                if (reconcileInFlight.compareAndSet(false, true)) {
                    reconcileScope.launch {
                        try {
                            reconcileDetailed()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: IllegalStateException) {
                            Timber.w(e, "$TAG: background reconcile failed")
                        } catch (e: java.io.IOException) {
                            Timber.w(e, "$TAG: background reconcile failed")
                        } finally {
                            reconcileInFlight.set(false)
                        }
                    }
                }
            }
        }

        /** Conversations where [did] is currently a member. */
        suspend fun affectedConversations(did: String): List<ConvoSnapshot> =
            mls.listConversationSnapshots().filter { did in it.memberDids }

        /**
         * Publish the block record, persist pending leaves, then attempt to leave every
         * affected conversation. Returns a structured [BlockOutcome] distinguishing immediate
         * leaves, pending leave requests, last-admin refusals, and failures.
         */
        suspend fun block(did: String): BlockOutcome {
            val affected = affectedConversations(did)
            graph.blockUser(did)
            if (affected.isEmpty()) {
                return BlockOutcome(blockedDid = did)
            }
            for (convo in affected) {
                pendingLeaveStore.upsert(
                    PendingBlockLeave(
                        conversationId = convo.id,
                        blockedDid = did,
                        reason = "pending",
                    ),
                )
            }
            val outcome = attemptLeaves(blockedDid = did, conversationIds = affected.map { it.id })
            Timber.i(
                "$TAG: blocked $did — left=${outcome.left.size}, requested=${outcome.leaveRequested.size}, " +
                    "lastAdmin=${outcome.blockedByLastAdmin.size}, failed=${outcome.failed.size}",
            )
            return outcome
        }

        /** Unblock [did]. Does NOT rejoin any previously-left MLS groups. */
        suspend fun unblock(did: String) {
            graph.unblockUser(did)
        }

        /**
         * One-shot reconciliation. Pulls the set of DIDs the user has blocked plus any
         * persisted unfinished leaves and attempts to leave each matching MLS conversation.
         * Returns the conversation IDs that completed or requested leave (preserving legacy
         * contract for existing callers).
         */
        suspend fun reconcile(): List<String> {
            val outcome = reconcileDetailed()
            return outcome.left + outcome.leaveRequested
        }

        /**
         * Structured variant of [reconcile] distinguishing immediate leaves, leave requests,
         * last-admin refusals, and failures.
         */
        suspend fun reconcileDetailed(): BlockOutcome {
            val blocked = graph.listOwnBlocks()
            val pending = pendingLeaveStore.loadAll()
            val convos = mls.listConversationSnapshots()
            val convoIds = LinkedHashSet<String>()
            val existingIds = convos.map { it.id }.toSet()

            for (entry in pending) {
                if (entry.conversationId in existingIds) {
                    convoIds += entry.conversationId
                } else {
                    // Conversation is no longer present locally; clear stale entry.
                    pendingLeaveStore.remove(entry.conversationId)
                }
            }
            if (blocked.isNotEmpty()) {
                for (convo in convos) {
                    if (convo.memberDids.any(blocked::contains)) {
                        convoIds += convo.id
                        val matchedDid = convo.memberDids.firstOrNull(blocked::contains).orEmpty()
                        pendingLeaveStore.upsert(
                            PendingBlockLeave(
                                conversationId = convo.id,
                                blockedDid = matchedDid,
                                reason = "pending",
                            ),
                        )
                    }
                }
            }
            if (convoIds.isEmpty()) {
                return BlockOutcome(blockedDid = "")
            }
            val outcome = attemptLeaves(blockedDid = "", conversationIds = convoIds.toList())
            if (outcome.left.isNotEmpty() || outcome.leaveRequested.isNotEmpty()) {
                Timber.i(
                    "$TAG: reconcile — left=${outcome.left.size}, requested=${outcome.leaveRequested.size}, " +
                        "lastAdmin=${outcome.blockedByLastAdmin.size}, failed=${outcome.failed.size}",
                )
            }
            return outcome
        }

        private suspend fun attemptLeaves(
            blockedDid: String,
            conversationIds: List<String>,
        ): BlockOutcome {
            val left = mutableListOf<String>()
            val leaveRequested = mutableListOf<String>()
            val blockedByLastAdmin = mutableListOf<String>()
            val failed = mutableListOf<ConversationLeaveResult>()

            for (convoId in conversationIds) {
                val attempt = runCatching { mls.leaveConversation(convoId) }
                attempt
                    .onSuccess {
                        val leaveOutcome = leaveOutcomeProvider?.invoke(convoId)
                        if (leaveOutcome != null && !leaveOutcome.leftImmediately) {
                            leaveRequested += convoId
                        } else {
                            left += convoId
                        }
                        pendingLeaveStore.remove(convoId)
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        if (lastAdminErrorMatcher(e)) {
                            blockedByLastAdmin += convoId
                            pendingLeaveStore.upsert(
                                PendingBlockLeave(
                                    conversationId = convoId,
                                    blockedDid = blockedDid,
                                    reason = "last_admin",
                                ),
                            )
                            Timber.w(e, "$TAG: cannot leave $convoId — last active admin")
                        } else {
                            failed +=
                                ConversationLeaveResult(
                                    conversationId = convoId,
                                    status = ConversationLeaveStatus.FAILED,
                                    message = e.message,
                                )
                            pendingLeaveStore.upsert(
                                PendingBlockLeave(
                                    conversationId = convoId,
                                    blockedDid = blockedDid,
                                    reason = "failed",
                                ),
                            )
                            Timber.w(e, "$TAG: leave $convoId failed")
                        }
                    }
            }
            return BlockOutcome(
                blockedDid = blockedDid,
                left = left,
                leaveRequested = leaveRequested,
                blockedByLastAdmin = blockedByLastAdmin,
                failed = failed,
            )
        }

        companion object {
            private const val TAG = "MLSBlockCoord"
        }
    }
