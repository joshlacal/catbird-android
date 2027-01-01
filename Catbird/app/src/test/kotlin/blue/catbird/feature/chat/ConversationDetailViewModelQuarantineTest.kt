package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailViewModelQuarantineTest {
    private val testDispatcher = StandardTestDispatcher()

    private val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val messageProcessor: MLSMessageProcessor = mockk(relaxed = true)
    private val mlsClient: MLSClient = mockk(relaxed = true)
    private val mlsImageSender: MLSImageSender = mockk(relaxed = true)
    private val mlsImageCache: MLSImageCache = mockk(relaxed = true)
    private val blockCoordinator: MLSBlockCoordinator = mockk(relaxed = true)
    private val moderationRepository: ModerationRepository = mockk(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns
            mockk(relaxed = true) {
                every { did } returns "did:plc:me"
            }
        every { mlsSdkManager.observeMessages(any()) } returns emptyFlow()
        every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
        every { mlsSdkManager.observeMembers(any()) } returns emptyFlow()
        every { mlsSdkManager.observePeerRepinAlerts() } returns emptyFlow()
        every { mlsSdkManager.observeWitnessAnomaly() } returns emptyFlow()
        every { mlsSdkManager.observeConversationSecurityNotices(any()) } returns emptyFlow()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun member(
        did: String,
        displayName: String? = null,
        handle: String? = null,
        leafIndex: Int = 0,
    ): MemberEntity {
        val now = Date()
        return MemberEntity(
            memberID = "m-$did",
            conversationID = "convo-1",
            currentUserDID = "did:plc:me",
            did = did,
            handle = handle,
            displayName = displayName,
            leafIndex = leafIndex,
            addedAt = now,
            updatedAt = now,
        )
    }

    private fun quarantinedConversation(suspectedDids: String?): ConversationEntity {
        val now = Date()
        return ConversationEntity(
            conversationID = "convo-1",
            currentUserDID = "did:plc:me",
            groupId = byteArrayOf(1, 2, 3),
            epoch = 5L,
            title = "Maya Lin",
            createdAt = now,
            updatedAt = now,
            isQuarantined = true,
            quarantineReasonTag = "peer_bad_commit",
            quarantineSinceMs = 1_700_000_000_000L,
            quarantineSuspectedDids = suspectedDids,
        )
    }

    private fun createViewModel(): ConversationDetailViewModel =
        ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-1")),
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            messageProcessor = messageProcessor,
            mlsClient = mlsClient,
            mlsImageSender = mlsImageSender,
            mlsImageCache = mlsImageCache,
            blockCoordinator = blockCoordinator,
            moderationRepository = moderationRepository,
            ioDispatcher = testDispatcher,
            applicationScope = CoroutineScope(testDispatcher),
        )

    @Test
    fun `a missing initial snapshot does not hide a late title or later renames`() =
        runTest {
            val conversation = MutableStateFlow<ConversationEntity?>(null)
            every { mlsSdkManager.observeConversation("convo-1") } returns conversation
            every { mlsSdkManager.getActiveMembersSnapshot("convo-1") } returns emptyList()
            every { mlsSdkManager.getConversationSnapshot("convo-1") } returns null
            val vm = createViewModel()
            runCurrent()
            assertEquals("", vm.uiState.value.conversationName)

            conversation.value = quarantinedConversation(null)
            runCurrent()
            assertEquals("Maya Lin", vm.uiState.value.conversationName)

            conversation.value = conversation.value?.copy(title = "Weekend plans")
            runCurrent()
            assertEquals("Weekend plans", vm.uiState.value.conversationName)

            conversation.value = conversation.value?.copy(title = null)
            runCurrent()
            assertEquals("", vm.uiState.value.conversationName)
        }

    @Test
    fun `one-to-one chat resolves suspected peer DID with fragment to display name and handle`() =
        runTest {
            val convo = quarantinedConversation("did:plc:maya#device-1")
            val activeMembers =
                listOf(
                    member(did = "did:plc:me", displayName = "Me", handle = "me.bsky.social", leafIndex = 0),
                    member(did = "did:plc:maya", displayName = "Maya Lin", handle = "maya.bsky.social", leafIndex = 1),
                )
            every { mlsSdkManager.observeConversation("convo-1") } returns flowOf(convo)
            every { mlsSdkManager.getActiveMembersSnapshot("convo-1") } returns activeMembers
            every { mlsSdkManager.getConversationSnapshot("convo-1") } returns convo

            val vm = createViewModel()
            advanceUntilIdle()

            val quarantine = vm.uiState.value.quarantine
            assertNotNull(quarantine)
            assertEquals(listOf("did:plc:maya#device-1"), quarantine!!.suspectedDids)
            assertEquals(listOf("Maya Lin (@maya.bsky.social)"), quarantine.suspectedMemberLabels)
            assertFalse(quarantine.suspectedMemberLabels.any { it.contains("did:", ignoreCase = true) })
        }

    @Test
    fun `group chat resolves handle-only and unknown DIDs without leaking raw DIDs`() =
        runTest {
            val convo = quarantinedConversation("did:plc:sam, did:plc:departed, did:plc:blank")
            val activeMembers =
                listOf(
                    member(did = "did:plc:me", displayName = "Me", handle = "me.bsky.social", leafIndex = 0),
                    member(did = "did:plc:sam", displayName = null, handle = "sam.bsky.social", leafIndex = 1),
                    member(did = "did:plc:blank", displayName = "   ", handle = "", leafIndex = 2),
                )
            every { mlsSdkManager.observeConversation("convo-1") } returns flowOf(convo)
            every { mlsSdkManager.getActiveMembersSnapshot("convo-1") } returns activeMembers
            every { mlsSdkManager.getConversationSnapshot("convo-1") } returns convo

            val vm = createViewModel()
            advanceUntilIdle()

            val quarantine = vm.uiState.value.quarantine
            assertNotNull(quarantine)
            assertEquals(
                listOf("did:plc:sam", "did:plc:departed", "did:plc:blank"),
                quarantine!!.suspectedDids,
            )
            assertEquals(
                listOf("@sam.bsky.social", EncryptedChatCopy.QUARANTINE_UNRECOGNIZED_DEVICE_LABEL),
                quarantine.suspectedMemberLabels,
            )
            assertFalse(quarantine.suspectedMemberLabels.any { it.contains("did:", ignoreCase = true) })
        }

    @Test
    fun `quarantine labels refresh when members arrive after observeConversation emits`() =
        runTest {
            val convo = quarantinedConversation("did:plc:maya")
            val membersFlow = MutableStateFlow<List<MemberEntity>>(emptyList())

            every { mlsSdkManager.observeConversation("convo-1") } returns flowOf(convo)
            every { mlsSdkManager.getActiveMembersSnapshot("convo-1") } returns emptyList()
            every { mlsSdkManager.getConversationSnapshot("convo-1") } returns convo
            every { mlsSdkManager.observeMembers("convo-1") } returns membersFlow

            val vm = createViewModel()
            runCurrent()

            // Before members load, fallback label is shown — never a raw DID.
            val initialQuarantine = vm.uiState.value.quarantine
            assertNotNull(initialQuarantine)
            assertEquals(
                listOf(EncryptedChatCopy.QUARANTINE_UNRECOGNIZED_DEVICE_LABEL),
                initialQuarantine!!.suspectedMemberLabels,
            )

            // Once active members load, labels update automatically without reopening the chat.
            membersFlow.value =
                listOf(
                    member(did = "did:plc:me", displayName = "Me", handle = "me.bsky.social", leafIndex = 0),
                    member(did = "did:plc:maya", displayName = "Maya Lin", handle = "maya.bsky.social", leafIndex = 1),
                )
            advanceUntilIdle()

            val updatedQuarantine = vm.uiState.value.quarantine
            assertNotNull(updatedQuarantine)
            assertEquals(listOf("Maya Lin (@maya.bsky.social)"), updatedQuarantine!!.suspectedMemberLabels)
            assertEquals(listOf("did:plc:maya"), updatedQuarantine.suspectedDids)
        }
}
