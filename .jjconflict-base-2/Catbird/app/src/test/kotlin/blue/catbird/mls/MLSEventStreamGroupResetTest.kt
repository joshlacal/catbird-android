package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.MlsChatGroupResetEvent
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.Date

/**
 * Spec §7 + Plan Task 5–7: when a `groupResetEvent` arrives over the realtime
 * stream, the handler MUST persist the server-announced `newGroupId` and
 * `resetGeneration` into the local conversation row so that
 * `MLSRecoveryManager.runDeferredRecovery` can drive an External Commit
 * against the *new* group_id rather than the now-tombstoned old one.
 *
 * Bug history: petrel-kotlin's `MlsChatGroupResetEvent` previously had
 * `newGroupId: String? = null` and omitted `resetGeneration` entirely, so the
 * dispatcher could only flip the boolean flag and the recovery loop ended up
 * passing the OLD `groupId` to `handleGroupReset` → External Commit failed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MLSEventStreamGroupResetTest {

    @Test
    fun `groupResetEvent persists newGroupId and resetGeneration via DAO`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        val stream = MLSEventStream(
            atProtoClient = mockk<ATProtoClient>(relaxed = true),
            conversationDao = convoDao,
            reactionDao = mockk<ReactionDao>(relaxed = true),
            syncEngine = mockk<MLSSyncEngine>(relaxed = true),
            mlsClient = mockk<MLSClient>(relaxed = true),
        )

        val event = MlsChatGroupResetEvent(
            cursor = "cursor-1",
            convoId = "test-convo-id",
            newGroupId = "new-group-id-hex",
            resetGeneration = 1,
            resetBy = "did:plc:test",
            cipherSuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519",
            reason = null,
        )

        stream.handleGroupResetEvent(event)

        coVerify {
            convoDao.setResetPending(
                conversationID = "test-convo-id",
                resetPending = true,
                pendingNewGroupId = "new-group-id-hex",
                pendingResetGeneration = 1,
                updatedAt = any<Date>(),
            )
        }
    }
}
