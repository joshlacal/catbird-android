package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.MlsChatGroupResetEvent
import io.mockk.coVerify
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.every
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.Assert.assertTrue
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
    fun `group reset event cannot mutate another cached tenant`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        coEvery { convoDao.getConversationForUser("victim-convo", "did:plc:attacker") } returns null
        val stream = MLSEventStream(
            atProtoClient = mockk(relaxed = true),
            conversationDao = convoDao,
            reactionDao = mockk(relaxed = true),
            syncEngine = mockk(relaxed = true),
            mlsClient = mockk(relaxed = true),
            sessionManager = mockk {
                every { getSession() } returns SessionData(
                    "did:plc:attacker", "access", "refresh", null, null, null,
                )
            },
        )
        val event = MlsChatGroupResetEvent(
            "cursor", "victim-convo", "aabb", 2, "did:plc:victim",
            "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519", null,
        )

        val error = runCatching { stream.handleGroupResetEvent(event) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        coVerify(exactly = 0) { convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `groupResetEvent persists newGroupId and resetGeneration via DAO`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        coEvery { convoDao.getConversationForUser("test-convo-id", "did:plc:test") } returns ConversationEntity(
            conversationID = "test-convo-id",
            currentUserDID = "did:plc:test",
            groupId = byteArrayOf(1),
            epoch = 1,
            createdAt = Date(0),
            updatedAt = Date(0),
        )
        coEvery { convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any()) } returns 1
        val stream = MLSEventStream(
            atProtoClient = mockk<ATProtoClient>(relaxed = true),
            conversationDao = convoDao,
            reactionDao = mockk<ReactionDao>(relaxed = true),
            syncEngine = mockk<MLSSyncEngine>(relaxed = true),
            mlsClient = mockk<MLSClient>(relaxed = true),
            sessionManager = mockk<SessionManager> {
                every { getSession() } returns SessionData(
                    "did:plc:test", "access", "refresh", null, null, null,
                )
            },
        )

        val event = MlsChatGroupResetEvent(
            cursor = "cursor-1",
            convoId = "test-convo-id",
            newGroupId = "aabbccdd",
            resetGeneration = 1,
            resetBy = "did:plc:test",
            cipherSuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519",
            reason = null,
        )

        stream.handleGroupResetEvent(event)

        coVerify {
            convoDao.setResetPendingForUser(
                conversationID = "test-convo-id",
                userDID = "did:plc:test",
                pendingNewGroupId = "aabbccdd",
                pendingResetGeneration = 1,
                pendingResetNotifiedAtMs = any(),
                updatedAt = any<Date>(),
            )
        }
    }
}
