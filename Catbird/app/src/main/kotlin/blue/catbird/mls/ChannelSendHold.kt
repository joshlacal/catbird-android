package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/** Why a message to a workspace channel was not sent. The message is shown to the person sending. */
class ChannelSendHeldException(
    val reason: Reason,
) : IllegalStateException(reason.text) {
    enum class Reason(
        val text: String,
    ) {
        /** Someone who left or was removed from the workspace can still read the channel. */
        DEPARTED_MEMBER(
            "Not sent. Someone who is no longer in this workspace can still read this channel. " +
                "Try again after an admin or moderator’s app removes them.",
        ),

        /** The workspace's member list could not be checked recently enough. */
        UNCHECKED("Not sent. Catbird couldn’t check who is still in this workspace. Try again in a moment."),
    }
}

/**
 * Keeps new channel messages away from people who have left the workspace.
 *
 * The delivery service does not know workspace membership, so a removed member can read new
 * channel messages until they are also removed from the encrypted group.
 */
internal class ChannelSendHold(
    private val host: Host,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    interface Host {
        fun actorDid(): String?

        /** Loads the workspace list first when it does not hold this channel. Null when it still doesn't. */
        fun workspaceChannel(conversationId: String): Pair<WorkspaceSummary, ChannelRecordDto>?

        fun inspect(
            workspace: WorkspaceSummary,
            channel: ChannelRecordDto,
        ): WorkspaceDriftReport

        fun removeDeparted(
            workspace: WorkspaceSummary,
            channel: ChannelRecordDto,
        )
    }

    private sealed interface Check {
        data class Members(
            val departed: List<String>,
        ) : Check

        /** The workspace host did not answer. An earlier clean check can still count. */
        data object Unreachable : Check

        /** The channel is not verifiably part of a workspace, so nothing says who may read it. */
        data object Unverified : Check
    }

    private class LastClean {
        var atMs: Long? = null
    }

    private val lastCleanByActorAndConversation = ConcurrentHashMap<Pair<String, String>, LastClean>()

    /** Throws [ChannelSendHeldException] when a message to this workspace channel must not be sent yet. */
    fun requireNoDepartedMembers(conversationId: String) {
        val key = host.actorDid().orEmpty() to conversationId
        val lastClean = lastCleanByActorAndConversation.getOrPut(key) { LastClean() }
        // Held during the check, so that messages sent together share one.
        synchronized(lastClean) {
            val now = nowMs()
            val ageMs = lastClean.atMs?.let { now - it }?.takeIf { it >= 0 } ?: Long.MAX_VALUE
            if (ageMs < REUSABLE_MS) return
            when (val check = check(conversationId)) {
                is Check.Members -> {
                    lastClean.atMs = now.takeIf { check.departed.isEmpty() }
                    if (check.departed.isNotEmpty()) hold(ChannelSendHeldException.Reason.DEPARTED_MEMBER)
                }
                Check.Unreachable -> if (ageMs >= OUTAGE_GRACE_MS) hold(ChannelSendHeldException.Reason.UNCHECKED)
                Check.Unverified -> {
                    lastClean.atMs = null
                    hold(ChannelSendHeldException.Reason.UNCHECKED)
                }
            }
        }
    }

    private fun hold(reason: ChannelSendHeldException.Reason): Nothing = throw ChannelSendHeldException(reason)

    /** People still in the channel who have left, after this device removes those it may remove. */
    private fun check(conversationId: String): Check =
        runCatching { host.workspaceChannel(conversationId) }.fold(
            onSuccess = { found -> found?.let { (workspace, channel) -> check(workspace, channel) } ?: Check.Unverified },
            onFailure = { Check.Unreachable },
        )

    private fun check(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ): Check {
        val first = inspect(workspace, channel)
        val departed = (first as? Check.Members)?.departed.orEmpty()
        val actorDid = host.actorDid()
        // A member list that leaves out the admin reading it is wrong, so nobody is removed on its word.
        val mayRemove =
            departed.isNotEmpty() &&
                actorDid != null &&
                departed.none { MlsSdkManager.canonicalDidEquals(it, actorDid) } &&
                workspace.viewerMlsRole != MemberRole.MEMBER
        if (!mayRemove) return first
        runCatching { host.removeDeparted(workspace, channel) }
            .onFailure { Timber.w(it, "Removing departed channel members failed") }
        return inspect(workspace, channel) as? Check.Members ?: first
    }

    private fun inspect(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ): Check {
        val report =
            runCatching { host.inspect(workspace, channel) }
                .getOrElse { error ->
                    val isUnverified = error.message.orEmpty().contains("UnverifiedWorkspaceBinding")
                    return if (isUnverified) Check.Unverified else Check.Unreachable
                }
        return when (report.bindingStatus) {
            is WorkspaceBindingStatus.Verified -> Check.Members(report.membersToRemove)
            is WorkspaceBindingStatus.HostUnreachable -> Check.Unreachable
            // Such a channel also reports nobody to remove, which proves nothing.
            is WorkspaceBindingStatus.ChannelUnlinked,
            is WorkspaceBindingStatus.UnverifiedWorkspaceBinding,
            -> Check.Unverified
        }
    }

    companion object {
        /** A clean check this recent is used as is, so a burst of messages makes one request. */
        const val REUSABLE_MS = 30_000L

        /** While the workspace host can't be reached, a clean check this recent still allows sending. */
        const val OUTAGE_GRACE_MS = 15 * 60_000L

        /** Whether the encrypted group settings link this conversation to a workspace. */
        fun isLinkedToWorkspace(metadataJson: String): Boolean =
            runCatching {
                val metadata = Json.parseToJsonElement(metadataJson).jsonObject
                listOf("workspaceBinding", "workspace_binding").any { metadata[it] is JsonObject }
            }.getOrDefault(false)
    }
}
