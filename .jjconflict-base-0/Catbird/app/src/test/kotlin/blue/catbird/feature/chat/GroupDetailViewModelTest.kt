package blue.catbird.feature.chat

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.repository.MemberRepository
import blue.catbird.domain.model.Member
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.OrchestratorBridge
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.media.ImageCompressor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
class GroupDetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var appScope: CoroutineScope

    private val memberRepository: MemberRepository = mockk(relaxed = true)
    private val memberDao: MemberDao = mockk(relaxed = true)
    private val conversationDao: ConversationDao = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val mlsClient: MLSClient = mockk(relaxed = true)
    private val orchestratorBridge: OrchestratorBridge = mockk(relaxed = true)
    private val atProtoClient: ATProtoClient = mockk(relaxed = true)
    private val blockCoordinator: MLSBlockCoordinator = mockk(relaxed = true)
    private val imageCompressor: ImageCompressor = mockk(relaxed = true)

    private lateinit var context: Application
    private lateinit var viewModel: GroupDetailViewModel

    private val testSession = SessionData(
        did = "did:plc:alice",
        accessToken = "token",
        refreshToken = "refresh",
        gatewaySessionId = "gw1",
        email = "alice@test.com",
        handle = "alice.bsky.social",
    )

    private fun createConversationEntity(
        convoId: String = "convo1",
        title: String = "Test Group",
        description: String = "Test Description",
        avatarUrl: String? = null,
    ) = ConversationEntity(
        conversationID = convoId,
        currentUserDID = "did:plc:alice",
        groupId = byteArrayOf(1, 2, 3),
        epoch = 1L,
        title = title,
        description = description,
        avatarURL = avatarUrl,
        createdAt = Date(),
        updatedAt = Date(),
        isActive = true,
    )

    private fun createDomainMember(
        did: String,
        role: String = Member.ROLE_MEMBER,
    ) = Member(
        memberID = "mem_$did",
        conversationID = "convo1",
        did = did,
        handle = "${did.takeLast(4)}.bsky.social",
        displayName = "User ${did.takeLast(4)}",
        avatarURL = null,
        leafIndex = 0,
        credentialData = null,
        signaturePublicKey = null,
        role = role,
        addedAt = Date(),
        updatedAt = Date(),
        isActive = true,
        removedAt = null,
        capabilitiesJSON = null,
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        appScope = CoroutineScope(SupervisorJob() + testDispatcher)

        every { sessionManager.getSession() } returns testSession
        every { mlsClient.getOrchestrator() } returns orchestratorBridge
        every { conversationDao.observeConversation("convo1") } returns flowOf(createConversationEntity())
        every { memberRepository.observeActiveMembers("convo1") } returns flowOf(
            listOf(
                createDomainMember("did:plc:alice", role = Member.ROLE_ADMIN),
                createDomainMember("did:plc:bob", role = Member.ROLE_MEMBER),
            )
        )

        viewModel = GroupDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo1")),
            appContext = context,
            memberRepository = memberRepository,
            memberDao = memberDao,
            conversationDao = conversationDao,
            sessionManager = sessionManager,
            mlsClient = mlsClient,
            atProtoClient = atProtoClient,
            blockCoordinator = blockCoordinator,
            imageCompressor = imageCompressor,
            ioDispatcher = testDispatcher,
            applicationScope = appScope,
        )
    }

    @Test
    fun testInitialUiStateObserved() = runTest(testDispatcher) {
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("Test Group", state.conversationName)
        assertEquals("Test Description", state.description)
        assertEquals(2, state.members.size)
        assertTrue(state.isCurrentUserAdmin)
        assertFalse(state.isLoading)
        assertNull(state.error)
    }

    @Test
    fun testUpdateGroupInfoAdminSuccess() = runTest(testDispatcher) {
        advanceUntilIdle()
        val adminMember = MemberEntity(
            memberID = "mem_alice",
            conversationID = "convo1",
            currentUserDID = "did:plc:alice",
            did = "did:plc:alice",
            leafIndex = 0,
            addedAt = Date(),
            updatedAt = Date(),
            role = MemberEntity.ROLE_ADMIN,
        )
        coEvery { memberDao.getMemberByDID("convo1", "did:plc:alice") } returns adminMember
        coEvery { conversationDao.getConversation("convo1") } returns createConversationEntity()

        viewModel.updateGroupInfo("New Title", "New Description")
        advanceUntilIdle()

        coVerify {
            orchestratorBridge.updateGroupMetadataEncrypted(
                conversationId = "convo1",
                title = "New Title",
                description = "New Description",
                avatarBlobLocator = null,
                avatarContentType = null,
                avatarBytes = null,
            )
        }
        coVerify {
            conversationDao.updateConversationServerMetadata(
                conversationID = "convo1",
                userDID = "did:plc:alice",
                title = "New Title",
                avatarURL = null,
                updatedAt = any(),
                lastMessageAt = any(),
                description = "New Description",
            )
        }

        val state = viewModel.uiState.value
        assertEquals("New Title", state.conversationName)
        assertEquals("New Description", state.description)
        assertFalse(state.isSavingMetadata)
        assertNull(state.error)
    }

    @Test
    fun testUpdateGroupInfoNonAdminFails() = runTest(testDispatcher) {
        advanceUntilIdle()
        val nonAdminMember = MemberEntity(
            memberID = "mem_alice",
            conversationID = "convo1",
            currentUserDID = "did:plc:alice",
            did = "did:plc:alice",
            leafIndex = 0,
            addedAt = Date(),
            updatedAt = Date(),
            role = MemberEntity.ROLE_MEMBER,
        )
        coEvery { memberDao.getMemberByDID("convo1", "did:plc:alice") } returns nonAdminMember

        viewModel.updateGroupInfo("New Title", "New Description")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("Only group admins can update group info", state.error)
        coVerify(exactly = 0) { orchestratorBridge.updateGroupMetadataEncrypted(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun testUpdateGroupAvatarAdminSuccess() = runTest(testDispatcher) {
        advanceUntilIdle()
        val adminMember = MemberEntity(
            memberID = "mem_alice",
            conversationID = "convo1",
            currentUserDID = "did:plc:alice",
            did = "did:plc:alice",
            leafIndex = 0,
            addedAt = Date(),
            updatedAt = Date(),
            role = MemberEntity.ROLE_ADMIN,
        )
        coEvery { memberDao.getMemberByDID("convo1", "did:plc:alice") } returns adminMember
        coEvery { conversationDao.getConversation("convo1") } returns createConversationEntity()

        val dummyBytes = byteArrayOf(10, 20, 30)
        val dummyUri = Uri.parse("content://media/test.jpg")
        coEvery { imageCompressor.compressAvatar(dummyUri) } returns Result.success(dummyBytes)

        viewModel.updateGroupAvatar(dummyUri)
        advanceUntilIdle()

        coVerify {
            orchestratorBridge.updateGroupMetadataEncrypted(
                conversationId = "convo1",
                title = "Test Group",
                description = "Test Description",
                avatarBlobLocator = any(),
                avatarContentType = "image/jpeg",
                avatarBytes = dummyBytes,
            )
        }

        val state = viewModel.uiState.value
        assertFalse(state.isUploadingAvatar)
        assertNotNull(state.avatarUrl)
        assertNull(state.error)
    }

    @Test
    fun testRemoveMemberDelegatesToRepository() = runTest(testDispatcher) {
        advanceUntilIdle()
        coEvery { memberRepository.removeMember("convo1", "did:plc:bob") } returns Result.success(Unit)

        viewModel.removeMember("did:plc:bob")
        advanceUntilIdle()

        coVerify { memberRepository.removeMember("convo1", "did:plc:bob") }
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun testLeaveGroupDelegatesToRepository() = runTest(testDispatcher) {
        advanceUntilIdle()
        coEvery { memberRepository.leaveGroup("convo1") } returns Result.success(Unit)

        viewModel.leaveGroup()
        advanceUntilIdle()

        coVerify { memberRepository.leaveGroup("convo1") }
        assertTrue(viewModel.uiState.value.didLeave)
    }

    @Test
    fun testPromoteAdminDelegatesToRepository() = runTest(testDispatcher) {
        advanceUntilIdle()
        coEvery { memberRepository.promoteToAdmin("convo1", "did:plc:bob") } returns Result.success(Unit)

        viewModel.promoteAdmin("did:plc:bob")
        advanceUntilIdle()

        coVerify { memberRepository.promoteToAdmin("convo1", "did:plc:bob") }
    }

    @Test
    fun testDemoteAdminDelegatesToRepository() = runTest(testDispatcher) {
        advanceUntilIdle()
        coEvery { memberRepository.demoteFromAdmin("convo1", "did:plc:bob") } returns Result.success(Unit)

        viewModel.demoteAdmin("did:plc:bob")
        advanceUntilIdle()

        coVerify { memberRepository.demoteFromAdmin("convo1", "did:plc:bob") }
    }

    @Test
    fun testBlockMemberCallsBlockCoordinator() = runTest(testDispatcher) {
        advanceUntilIdle()
        coEvery { blockCoordinator.block("did:plc:bob") } returns Unit

        viewModel.blockMember("did:plc:bob")
        advanceUntilIdle()

        coVerify { blockCoordinator.block("did:plc:bob") }
        assertTrue(viewModel.uiState.value.blockSuccess)
    }
}
