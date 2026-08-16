package blue.catbird.mls

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.petrel.client.MlsChatGroupResetEvent
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotNull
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

    private fun mkStream(convoDao: ConversationDao, sessionDid: String? = "did:plc:test") =
        MLSEventStream(
            conversationDao = convoDao,
            reactionDao = mockk<ReactionDao>(relaxed = true),
            syncEngine = mockk<MLSSyncEngine>(relaxed = true),
            mlsClient = mockk<MLSClient>(relaxed = true),
            sessionManager = mockk<SessionManager>().also {
                every { it.getSession() } returns sessionDid?.let { did ->
                    SessionData(did = did, email = null, handle = null)
                }
            },
            subscriptionClient = mockk<CanonicalSubscriptionClient>(relaxed = true),
        )

    private fun event(newGroupId: String = "aabbcc", generation: Int = 1) =
        MlsChatGroupResetEvent(
            cursor = "cursor-1",
            convoId = "test-convo-id",
            newGroupId = newGroupId,
            resetGeneration = generation,
            resetBy = "did:plc:test",
            cipherSuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519",
            reason = null,
        )

    private fun ownedConversation(owner: String = "did:plc:test") = ConversationEntity(
        conversationID = "test-convo-id",
        currentUserDID = owner,
        groupId = ByteArray(32),
        epoch = 1,
        createdAt = Date(0),
        updatedAt = Date(0),
    )

    @Test
    fun `groupResetEvent persists the full tenant-bound reset tuple`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        coEvery {
            convoDao.getConversationForUser("test-convo-id", "did:plc:test")
        } returns ownedConversation()
        coEvery {
            convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any())
        } returns 1

        mkStream(convoDao).handleGroupResetEvent(event())

        // Graft item 5: the unbound setResetPending overload is gone. The
        // event path and the UniFFI callback now commit the same shape through
        // the same monotonic, tenant-bound writer.
        coVerify {
            convoDao.setResetPendingForUser(
                conversationID = "test-convo-id",
                userDID = "did:plc:test",
                pendingNewGroupId = "aabbcc",
                pendingResetGeneration = 1,
                pendingResetNotifiedAtMs = any(),
                updatedAt = any<Date>(),
            )
        }
    }

    @Test
    fun `groupResetEvent for another tenant's conversation writes nothing`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        // The row exists, but not for the authenticated DID — the tenant-bound
        // lookup returns null and the handler refuses before any write.
        coEvery { convoDao.getConversationForUser("test-convo-id", "did:plc:test") } returns null

        val error = runCatching { mkStream(convoDao).handleGroupResetEvent(event()) }
            .exceptionOrNull()
        assertNotNull("stale cross-tenant event must not be silently accepted", error)

        coVerify(exactly = 0) {
            convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `groupResetEvent with no authenticated session writes nothing`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)

        val error = runCatching {
            mkStream(convoDao, sessionDid = null).handleGroupResetEvent(event())
        }.exceptionOrNull()
        assertNotNull("an unauthenticated event must not publish reset authority", error)

        coVerify(exactly = 0) {
            convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `groupResetEvent rejects a non-canonical group id before touching Room`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        coEvery {
            convoDao.getConversationForUser("test-convo-id", "did:plc:test")
        } returns ownedConversation()

        // Uppercase hex is not the canonical FFI representation; an odd length
        // is not hex at all. Both must fail before the write.
        assertNotNull(
            runCatching { mkStream(convoDao).handleGroupResetEvent(event("AABBCC")) }
                .exceptionOrNull(),
        )
        assertNotNull(
            runCatching { mkStream(convoDao).handleGroupResetEvent(event("aabbc")) }
                .exceptionOrNull(),
        )

        coVerify(exactly = 0) {
            convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any())
        }
    }
}
