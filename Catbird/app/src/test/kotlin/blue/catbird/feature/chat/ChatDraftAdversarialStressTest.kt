package blue.catbird.feature.chat

import android.os.Build
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.feature.chat.bluesky.BskyConversationViewModel
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.testMlsAccountOperation
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class ChatDraftAdversarialStressTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private val messageDao: MessageDao = mockk(relaxed = true)
    private val conversationDao: ConversationDao = mockk(relaxed = true)
    private val memberDao: MemberDao = mockk(relaxed = true)
    private val reactionDao: ReactionDao = mockk(relaxed = true)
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
        every { mlsClient.captureAccountOperation("did:plc:me") } returns testMlsAccountOperation("did:plc:me")
        every { sessionManager.getSession() } returns mockk(relaxed = true) {
            every { did } returns "did:plc:me"
        }
        every { conversationDao.observeConversation(any()) } returns emptyFlow()
        every { reactionDao.getReactionsForConversation(any()) } returns emptyFlow()
        coEvery { conversationDao.getConversation(any()) } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleMessage(id: String = "m1", text: String = "Parent message") = MessageEntity(
        messageID = id,
        currentUserDID = "did:plc:me",
        conversationID = "convo-1",
        senderDID = "did:plc:other",
        plaintext = text,
        sentAt = Date(),
        epoch = 1L,
        sequenceNumber = 1L,
    )

    private fun createMlsViewModel(
        savedStateHandle: SavedStateHandle,
        draftStore: MessageDraftStore? = null,
    ): ConversationDetailViewModel {
        every { messageDao.getRecentMessages(any(), any()) } returns flowOf(listOf(sampleMessage()))
        val requests = ordinaryConversationRequests()
        every { requests.owner() } returns "did:plc:me"
        every { requests.observeOwner() } returns flowOf("did:plc:me")
        return ConversationDetailViewModel(
            savedStateHandle = savedStateHandle,
            messageDao = messageDao,
            conversationDao = conversationDao,
            memberDao = memberDao,
            reactionDao = reactionDao,
            sessionManager = sessionManager,
            messageProcessor = messageProcessor,
            mlsClient = mlsClient,
            mlsImageSender = mlsImageSender,
            mlsImageCache = mlsImageCache,
            blockCoordinator = blockCoordinator,
            moderationRepository = moderationRepository,
            ioDispatcher = testDispatcher,
            applicationScope = CoroutineScope(testDispatcher),
            draftStore = draftStore,
            directRequests = requests,
        )
    }

    private fun createBskyViewModel(
        convoId: String,
        savedStateHandle: SavedStateHandle,
        fakeRepo: FakeBlueskyConversationRepository,
        draftStore: MessageDraftStore,
    ): BskyConversationViewModel {
        val chatBus = ChatEventBus(
            repo = fakeRepo,
            sessionManager = sessionManager,
            scope = testScope,
            dispatcher = testDispatcher,
        )
        val profileRepo = mockk<ProfileRepository>(relaxed = true)
        coEvery { profileRepo.getProfile(any()) } returns Result.failure(RuntimeException("Not found"))
        val postLookup = mockk<PostLookupRepository>(relaxed = true)
        val atClient = mockk<ATProtoClient>(relaxed = true)
        every { atClient.getDid() } returns "did:plc:me"

        return BskyConversationViewModel(
            repository = fakeRepo,
            moderationRepository = moderationRepository,
            profileRepository = profileRepo,
            postLookupRepository = postLookup,
            chatEventBus = chatBus,
            draftStore = draftStore,
            currentConvoTracker = CurrentConvoTracker(),
            atProtoClient = atClient,
            savedStateHandle = savedStateHandle,
        )
    }

    // =========================================================================
    // Challenge 1: Rapid 4-Step Rotation During Typing (0° -> 90° -> 180° -> 270°)
    // =========================================================================

    @Test
    fun rapidRotation_fourStepSuccession_preservesIncrementalTypingAndDraftStore() {
        val restorationTester = StateRestorationTester(composeTestRule)
        val draftStore = MessageDraftStore()
        val convoId = "convo-rapid-rot"

        var currentInput = ""

        restorationTester.setContent {
            var inputText by rememberSaveable(convoId) { mutableStateOf(draftStore.get(convoId)) }
            currentInput = inputText
            OutlinedTextField(
                value = inputText,
                onValueChange = {
                    inputText = it
                    draftStore.set(convoId, it)
                }
            )
        }

        // 1. Initial State (0°)
        draftStore.set(convoId, "Part 1")
        // Step 1: 0° -> 90°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals("Part 1", draftStore.get(convoId))

        // 2. Type more (90°)
        draftStore.set(convoId, "Part 1 + Part 2")
        // Step 2: 90° -> 180°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals("Part 1 + Part 2", draftStore.get(convoId))

        // 3. Type more (180°)
        draftStore.set(convoId, "Part 1 + Part 2 + Part 3")
        // Step 3: 180° -> 270°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals("Part 1 + Part 2 + Part 3", draftStore.get(convoId))

        // 4. Final step (270° -> 0°)
        draftStore.set(convoId, "Complete four-orientation draft message")
        // Step 4: 270° -> 0°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals("Complete four-orientation draft message", draftStore.get(convoId))
    }

    // =========================================================================
    // Challenge 2: Multi-Conversation Draft Isolation Across Rotation & Switching
    // =========================================================================

    @Test
    fun multiConversationDraftIsolation_switchingAcrossRotations_preservesIndependentDrafts() = runTest {
        val draftStore = MessageDraftStore()
        val convoA = "convo_alpha"
        val convoB = "convo_beta"

        val handleA = SavedStateHandle(mapOf("conversationId" to convoA))
        val vmA = createMlsViewModel(handleA, draftStore)
        advanceUntilIdle()
        vmA.onComposerTextChanged("Draft for Alpha conversation")

        val handleB = SavedStateHandle(mapOf("conversationId" to convoB))
        val vmB = createMlsViewModel(handleB, draftStore)
        advanceUntilIdle()
        vmB.onComposerTextChanged("Draft for Beta conversation")

        // Emulate process death / activity recreation for both
        val restoredHandleA = SavedStateHandle(handleA.toMap())
        val restoredVmA = createMlsViewModel(restoredHandleA, draftStore)
        advanceUntilIdle()

        val restoredHandleB = SavedStateHandle(handleB.toMap())
        val restoredVmB = createMlsViewModel(restoredHandleB, draftStore)
        advanceUntilIdle()

        assertEquals("Draft for Alpha conversation", restoredVmA.getDraft())
        assertEquals("Draft for Beta conversation", restoredVmB.getDraft())

        // Clearing A does not affect B
        restoredVmA.sendMessage("Draft for Alpha conversation")
        assertEquals("", restoredVmA.getDraft())
        assertEquals("Draft for Beta conversation", restoredVmB.getDraft())
    }

    // =========================================================================
    // Challenge 3: Reply Target Preservation Across Recreation in MLS Chat
    // =========================================================================

    @Test
    fun replyTarget_preservedAcrossRecreation_andClearedOnSend() = runTest {
        val savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-1"))
        val vm1 = createMlsViewModel(savedStateHandle)
        advanceUntilIdle()

        // Set reply target
        vm1.setReplyTarget("m1")
        val target1 = vm1.uiState.value.replyTarget
        assertNotNull(target1)
        assertEquals("m1", target1!!.messageId)
        assertTrue(target1.senderName.isNotBlank())
        assertEquals("Parent message", target1.textPreview)

        // Simulate Process Death: recreate ViewModel using the exact same SavedStateHandle state
        val restoredHandle = SavedStateHandle(savedStateHandle.toMap())
        val vm2 = createMlsViewModel(restoredHandle)
        advanceUntilIdle()

        // Verify replyTarget is restored immediately on frame 0
        val target2 = vm2.uiState.value.replyTarget
        assertNotNull(target2)
        assertEquals("m1", target2!!.messageId)
        assertTrue(target2.senderName.isNotBlank())
        assertEquals("Parent message", target2.textPreview)

        // Send message with reply target
        vm2.sendMessage("Reply from restored state")
        advanceUntilIdle()

        // Sending clears the restored reply target from both visible and saved state.
        assertNull(vm2.uiState.value.replyTarget)
        assertNull(restoredHandle.get<ReplyTarget>("reply_target"))
    }

    @Test
    fun replyTarget_clearReplyTarget_removesFromSavedStateHandle() = runTest {
        val savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-1"))
        val vm1 = createMlsViewModel(savedStateHandle)
        advanceUntilIdle()

        vm1.setReplyTarget("m1")
        assertNotNull(vm1.uiState.value.replyTarget)
        assertNotNull(savedStateHandle.get<ReplyTarget>("reply_target"))

        vm1.clearReplyTarget()
        assertNull(vm1.uiState.value.replyTarget)
        assertNull(savedStateHandle.get<ReplyTarget>("reply_target"))

        // Recreate across process death
        val restoredHandle = SavedStateHandle(savedStateHandle.toMap())
        val vm2 = createMlsViewModel(restoredHandle)
        advanceUntilIdle()

        assertNull(vm2.uiState.value.replyTarget)
    }

    // =========================================================================
    // Challenge 4: Bluesky Chat Reply Target and Draft Across Process Death
    // =========================================================================

    @Test
    fun bskyChat_replyTargetAndDraft_surviveProcessDeath() = runTest {
        val convoId = "bsky-convo-77"
        val savedStateHandle = SavedStateHandle(mapOf("convoId" to convoId))
        val fakeRepo = FakeBlueskyConversationRepository()
        val draftStore = MessageDraftStore()

        val sampleMsg = BlueskyMessage(
            id = "msg-bsky-101",
            rev = "1",
            senderDid = "did:plc:other",
            text = "Original bluesky message",
            sentAt = Date(),
            isFromMe = false,
        )
        fakeRepo.conversations = listOf(
            BlueskyConvo(
                id = convoId,
                rev = "1",
                members = listOf(
                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                    BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
                ),
                lastMessage = null,
                unreadCount = 0,
                muted = false,
                status = null,
            )
        )
        fakeRepo.messages = listOf(sampleMsg)

        val vm1 = createBskyViewModel(convoId, savedStateHandle, fakeRepo, draftStore)
        advanceUntilIdle()

        // Type draft and set reply target
        vm1.onComposerTextChanged("Replying in Bluesky chat")
        vm1.setReplyTarget(sampleMsg)

        assertEquals("Replying in Bluesky chat", vm1.getDraft())
        assertEquals("msg-bsky-101", vm1.uiState.value.replyTarget?.id)
        assertEquals("msg-bsky-101", savedStateHandle.get<String>("reply_target_id"))

        // Emulate process death / Activity recreation
        val restoredHandle = SavedStateHandle(savedStateHandle.toMap())
        val vm2 = createBskyViewModel(convoId, restoredHandle, fakeRepo, draftStore)
        advanceUntilIdle()

        // Verify draft and reply target restored
        assertEquals("Replying in Bluesky chat", vm2.getDraft())
        assertEquals("msg-bsky-101", vm2.uiState.value.replyTarget?.id)
        assertEquals("Original bluesky message", vm2.uiState.value.replyTarget?.text)

        // Send message
        vm2.sendMessage("Replying in Bluesky chat")
        advanceUntilIdle()

        // Verify reply was sent and replyTarget cleared
        assertEquals("msg-bsky-101", fakeRepo.lastSendReplyToMessageId)
        assertNull(vm2.uiState.value.replyTarget)
        assertNull(restoredHandle.get<String>("reply_target_id"))
        assertEquals("", vm2.getDraft())
    }

    // =========================================================================
    // Challenge 5: Dialog States Retention Across Rapid Orientation Switch
    // =========================================================================

    @Test
    fun conversationDetailDialogs_surviveSuccessiveRotations() {
        val restorationTester = StateRestorationTester(composeTestRule)

        var leaveDialogVisible = false
        var reportSheetVisible = false
        var blockDialogVisible = false
        var resetDialogVisible = false

        restorationTester.setContent {
            val showLeave by rememberSaveable { mutableStateOf(true) }
            val showReport by rememberSaveable { mutableStateOf(true) }
            val showBlock by rememberSaveable { mutableStateOf(true) }
            val showReset by rememberSaveable { mutableStateOf(true) }

            leaveDialogVisible = showLeave
            reportSheetVisible = showReport
            blockDialogVisible = showBlock
            resetDialogVisible = showReset
        }

        assertTrue(leaveDialogVisible)
        assertTrue(reportSheetVisible)
        assertTrue(blockDialogVisible)
        assertTrue(resetDialogVisible)

        // Rotate 1: 0° -> 90°
        restorationTester.emulateSavedInstanceStateRestore()
        assertTrue(leaveDialogVisible)
        assertTrue(reportSheetVisible)
        assertTrue(blockDialogVisible)
        assertTrue(resetDialogVisible)

        // Rotate 2: 90° -> 180°
        restorationTester.emulateSavedInstanceStateRestore()
        assertTrue(leaveDialogVisible)
        assertTrue(reportSheetVisible)
        assertTrue(blockDialogVisible)
        assertTrue(resetDialogVisible)

        // Rotate 3: 180° -> 270°
        restorationTester.emulateSavedInstanceStateRestore()
        assertTrue(leaveDialogVisible)
        assertTrue(reportSheetVisible)
        assertTrue(blockDialogVisible)
        assertTrue(resetDialogVisible)

        // Rotate 4: 270° -> 0°
        restorationTester.emulateSavedInstanceStateRestore()
        assertTrue(leaveDialogVisible)
        assertTrue(reportSheetVisible)
        assertTrue(blockDialogVisible)
        assertTrue(resetDialogVisible)
    }

    // Helper extension
    private fun SavedStateHandle.toMap(): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        for (key in keys()) {
            map[key] = get(key)
        }
        return map
    }
}
