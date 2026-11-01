package blue.catbird.data.repository

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class MemberRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()
    private val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
    private val mlsClient: MLSClient = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val atProtoClient: ATProtoClient = mockk(relaxed = true)

    private lateinit var repository: MemberRepositoryImpl

    private val testSession = SessionData(
        did = "did:plc:alice",
        accessToken = "token",
        refreshToken = "refresh",
        gatewaySessionId = "gw1",
        email = "alice@test.com",
        handle = "alice.bsky.social",
    )

    private fun createMemberEntity(
        did: String,
        role: String = MemberEntity.ROLE_MEMBER,
        isActive: Boolean = true,
    ) = MemberEntity(
        memberID = "mem_$did",
        conversationID = "convo1",
        currentUserDID = "did:plc:alice",
        did = did,
        handle = "${did.takeLast(4)}.bsky.social",
        displayName = "User ${did.takeLast(4)}",
        avatar = "https://example.com/avatar.jpg",
        leafIndex = 0,
        addedAt = Date(),
        updatedAt = Date(),
        isActive = isActive,
        role = role,
    )

    @Before
    fun setUp() {
        every { sessionManager.getSession() } returns testSession
        repository = MemberRepositoryImpl(
            mlsSdkManager = mlsSdkManager,
            mlsClient = mlsClient,
            sessionManager = sessionManager,
            atProtoClient = atProtoClient,
            ioDispatcher = testDispatcher,
        )
    }

    @Test
    fun testObserveActiveMembers() = runTest(testDispatcher) {
        val entities = listOf(
            createMemberEntity("did:plc:alice", role = MemberEntity.ROLE_ADMIN),
            createMemberEntity("did:plc:bob", role = MemberEntity.ROLE_MEMBER),
        )
        every { mlsSdkManager.observeActiveMembers("convo1") } returns flowOf(entities)

        val members = repository.observeActiveMembers("convo1").first()
        assertEquals(2, members.size)
        assertEquals("did:plc:alice", members[0].did)
        assertEquals("admin", members[0].role)
        assertEquals("did:plc:bob", members[1].did)
    }

    @Test
    fun testPromoteToAdminSuccess() = runTest(testDispatcher) {
        val target = createMemberEntity("did:plc:bob", role = MemberEntity.ROLE_MEMBER)
        every { mlsSdkManager.getMemberSnapshot("convo1", "did:plc:bob") } returns target

        val result = repository.promoteToAdmin("convo1", "did:plc:bob")
        assertTrue(result.isSuccess)

        verify {
            mlsSdkManager.updateMemberRoleLocal(
                conversationId = "convo1",
                memberDid = "did:plc:bob",
                role = MemberEntity.ROLE_ADMIN,
                actorDid = "did:plc:alice",
                eventType = MembershipEventEntity.EVENT_PROMOTED,
            )
        }
    }

    @Test
    fun testDemoteFromAdminSuccess() = runTest(testDispatcher) {
        val admin1 = createMemberEntity("did:plc:alice", role = MemberEntity.ROLE_ADMIN)
        val admin2 = createMemberEntity("did:plc:bob", role = MemberEntity.ROLE_ADMIN)
        every { mlsSdkManager.getActiveMembersSnapshot("convo1") } returns listOf(admin1, admin2)

        val result = repository.demoteFromAdmin("convo1", "did:plc:bob")
        assertTrue(result.isSuccess)

        verify {
            mlsSdkManager.updateMemberRoleLocal(
                conversationId = "convo1",
                memberDid = "did:plc:bob",
                role = MemberEntity.ROLE_MEMBER,
                actorDid = "did:plc:alice",
                eventType = MembershipEventEntity.EVENT_DEMOTED,
            )
        }
    }

    @Test
    fun testDemoteFromAdminLastAdminFails() = runTest(testDispatcher) {
        val soleAdmin = createMemberEntity("did:plc:alice", role = MemberEntity.ROLE_ADMIN)
        val normalMember = createMemberEntity("did:plc:bob", role = MemberEntity.ROLE_MEMBER)
        every { mlsSdkManager.getActiveMembersSnapshot("convo1") } returns listOf(soleAdmin, normalMember)

        val result = repository.demoteFromAdmin("convo1", "did:plc:alice")
        assertTrue(result.isFailure)
        val exception = result.exceptionOrNull()
        assertNotNull(exception)
        assertTrue(exception is IllegalStateException)
        assertTrue(exception!!.message!!.contains("last remaining admin"))

        verify(exactly = 0) {
            mlsSdkManager.updateMemberRoleLocal("convo1", any(), MemberEntity.ROLE_MEMBER, any(), any())
        }
    }

    @Test
    fun testRemoveMemberSuccess() = runTest(testDispatcher) {
        coEvery { mlsClient.removeMembers("convo1", listOf("did:plc:charlie")) } returns Unit

        val result = repository.removeMember("convo1", "did:plc:charlie")
        assertTrue(result.isSuccess)

        coVerify { mlsClient.removeMembers("convo1", listOf("did:plc:charlie")) }
        verify {
            mlsSdkManager.deactivateMemberLocal(
                conversationId = "convo1",
                memberDid = "did:plc:charlie",
                actorDid = "did:plc:alice",
                eventType = MembershipEventEntity.EVENT_REMOVED,
            )
        }
    }

    @Test
    fun testRemoveMemberRosterGhostFallback() = runTest(testDispatcher) {
        coEvery { mlsClient.removeMembers("convo1", listOf("did:plc:ghost")) } throws RuntimeException(
            "No members found to remove from ratchet tree"
        )

        val result = repository.removeMember("convo1", "did:plc:ghost")
        assertTrue(result.isSuccess)

        verify {
            mlsSdkManager.deactivateMemberLocal(
                conversationId = "convo1",
                memberDid = "did:plc:ghost",
                actorDid = "did:plc:alice",
                eventType = MembershipEventEntity.EVENT_REMOVED,
            )
        }
    }

    @Test
    fun testLeaveGroupSuccess() = runTest(testDispatcher) {
        coEvery { mlsClient.leaveConversation("convo1") } returns Unit

        val result = repository.leaveGroup("convo1")
        assertTrue(result.isSuccess)

        coVerify { mlsClient.leaveConversation("convo1") }
        verify { mlsSdkManager.markConversationLeftLocal("convo1", "did:plc:alice") }
    }

    @Test
    fun testAddMembersSuccess() = runTest(testDispatcher) {
        val dids = listOf("did:plc:user1", "did:plc:user2")
        coEvery { mlsClient.addMembers("convo1", dids) } returns Unit

        val result = repository.addMembers("convo1", dids)
        assertTrue(result.isSuccess)

        coVerify { mlsClient.addMembers("convo1", dids) }
    }
}
