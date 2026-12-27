package blue.catbird.feature.chat.bluesky

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
@Config(application = android.app.Application::class)
class BskyConversationDestructiveDialogsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val testDispatcher = StandardTestDispatcher()
    private val uiBusScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private lateinit var fakeRepository: FakeBlueskyConversationRepository
    private lateinit var spyRepository: RecordingDestructiveRepo
    private lateinit var moderationRepository: ModerationRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var postLookupRepository: PostLookupRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var draftStore: MessageDraftStore
    private lateinit var currentConvoTracker: CurrentConvoTracker
    private lateinit var atProtoClient: ATProtoClient

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeBlueskyConversationRepository()
        spyRepository = RecordingDestructiveRepo(fakeRepository)
        moderationRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)
        postLookupRepository = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
        draftStore = MessageDraftStore()
        currentConvoTracker = CurrentConvoTracker()
        atProtoClient = mockk(relaxed = true)
        every { atProtoClient.getDid() } returns "did:plc:me"
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(RuntimeException("n/a"))
        coEvery { profileRepository.blockUser(any()) } returns Result.success("at://did:plc:me/app.bsky.graph.block/1")
        coEvery { profileRepository.unblockUser(any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        uiBusScope.cancel()
        Dispatchers.resetMain()
    }

    private fun mountScreen(
        status: String? = null,
        messages: List<BlueskyMessage> = emptyList(),
        onBack: () -> Unit = {},
    ): BskyConversationViewModel {
        fakeRepository.conversations =
            listOf(
                BlueskyConvo(
                    id = "convo-1",
                    rev = "1",
                    members =
                        listOf(
                            BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                            BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
                        ),
                    lastMessage = null,
                    unreadCount = 0,
                    muted = false,
                    status = status,
                ),
            )
        fakeRepository.messages = messages

        val vm =
            BskyConversationViewModel(
                repository = spyRepository,
                moderationRepository = moderationRepository,
                profileRepository = profileRepository,
                postLookupRepository = postLookupRepository,
                chatEventBus = ChatEventBus(spyRepository, sessionManager, uiBusScope, Dispatchers.Unconfined),
                draftStore = draftStore,
                currentConvoTracker = currentConvoTracker,
                atProtoClient = atProtoClient,
                savedStateHandle = SavedStateHandle(mapOf("convoId" to "convo-1")),
            )

        composeRule.setContent {
            MaterialTheme {
                BskyConversationScreen(
                    convoId = "convo-1",
                    onBack = onBack,
                    viewModel = vm,
                )
            }
        }
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        return vm
    }

    @Test
    fun `BlockedFooter Leave Chat requires confirmation before leaving`() {
        val blockedProfile =
            mockk<ProfileDetailed>(relaxed = true) {
                every { isBlocked } returns true
                every { blockUri } returns "at://did:plc:me/app.bsky.graph.block/existing"
            }
        coEvery { profileRepository.getProfile("did:plc:other") } returns Result.success(blockedProfile)
        var backCalled = false
        mountScreen(onBack = { backCalled = true })

        composeRule.onNodeWithText("Leave Chat").performClick()
        composeRule.waitForIdle()

        // No repository call before confirmation
        assertTrue(spyRepository.leftConvoIds.isEmpty())
        assertFalse(backCalled)
        composeRule.onNodeWithText("Leave Conversation?").assertIsDisplayed()

        // Cancel preserves chat
        composeRule.onNodeWithText("Cancel").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertTrue(spyRepository.leftConvoIds.isEmpty())
        assertFalse(backCalled)
        composeRule.onNodeWithText("Leave Conversation?").assertDoesNotExist()

        // Re-open and confirm
        composeRule.onNodeWithText("Leave Chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertEquals(listOf("convo-1"), spyRepository.leftConvoIds)
        assertTrue(backCalled)
    }

    @Test
    fun `RequestFooter Delete for me requires confirmation before rejecting`() {
        var backCalled = false
        mountScreen(status = "request", onBack = { backCalled = true })

        composeRule.onNodeWithText("Reject").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete for me").performClick()
        composeRule.waitForIdle()

        assertTrue(spyRepository.leftConvoIds.isEmpty())
        assertFalse(backCalled)
        composeRule.onNodeWithText("Delete request?").assertIsDisplayed()

        // Cancel triggers no repository call
        composeRule.onNodeWithText("Cancel").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertTrue(spyRepository.leftConvoIds.isEmpty())
        assertFalse(backCalled)

        // Confirm calls reject() -> leaveConversation
        composeRule.onNodeWithText("Reject").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete for me").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertEquals(listOf("convo-1"), spyRepository.leftConvoIds)
        assertTrue(backCalled)
    }

    @Test
    fun `RequestFooter Block account requires confirmation and sequences block before leave`() {
        val callOrder = mutableListOf<String>()
        coEvery { profileRepository.blockUser("did:plc:other") } coAnswers {
            callOrder.add("blockUser")
            Result.success("at://did:plc:me/app.bsky.graph.block/1")
        }
        spyRepository.onLeave = { callOrder.add("leaveConversation") }

        var backCalled = false
        mountScreen(status = "request", onBack = { backCalled = true })

        composeRule.onNodeWithText("Reject").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Block account").performClick()
        composeRule.waitForIdle()

        assertTrue(callOrder.isEmpty())
        assertFalse(backCalled)
        composeRule.onNodeWithText("Block account?").assertIsDisplayed()

        // Cancel triggers neither block nor leave
        composeRule.onNodeWithText("Cancel").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertTrue(callOrder.isEmpty())
        coVerify(exactly = 0) { profileRepository.blockUser(any()) }

        // Confirm runs block then leave
        composeRule.onNodeWithText("Reject").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Block account").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Block").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertEquals(listOf("blockUser", "leaveConversation"), callOrder)
        assertTrue(backCalled)
    }

    @Test
    fun `MessageActionsSheet Delete for me closes sheet and requires confirmation before deleting`() {
        val message =
            BlueskyMessage(
                id = "msg-42",
                rev = "rev-1",
                senderDid = "did:plc:me",
                text = "Delete me carefully",
                sentAt = Date(1_700_000_000_000L),
                isFromMe = true,
            )
        mountScreen(messages = listOf(message))

        composeRule.onNodeWithText("Delete me carefully").performTouchInput { longClick() }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Delete for me").performClick()
        composeRule.waitForIdle()

        // Sheet is closed and confirmation dialog is shown without deleting yet
        composeRule.onNodeWithText("Delete for me").assertDoesNotExist()
        composeRule.onNodeWithText("Delete message?").assertIsDisplayed()
        composeRule
            .onNodeWithText("This message will be deleted for you, but other participants will still see it.")
            .assertIsDisplayed()
        assertTrue(spyRepository.deletedMessageIds.isEmpty())

        // Cancel preserves the message
        composeRule.onNodeWithText("Cancel").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertTrue(spyRepository.deletedMessageIds.isEmpty())
        composeRule.onNodeWithText("Delete me carefully").assertIsDisplayed()

        // Re-open and confirm deletion
        composeRule.onNodeWithText("Delete me carefully").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete for me").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertEquals(listOf("msg-42"), spyRepository.deletedMessageIds)
    }

    @Test
    fun `non-destructive Accept remains single-tap without confirmation dialog`() {
        mountScreen(status = "request")

        composeRule.onNodeWithText("Accept").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertEquals(listOf("convo-1"), spyRepository.acceptedConvoIds)
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test
    fun `non-destructive Unblock remains single-tap without confirmation dialog`() {
        val blockedProfile =
            mockk<ProfileDetailed>(relaxed = true) {
                every { isBlocked } returns true
                every { blockUri } returns "at://did:plc:me/app.bsky.graph.block/existing"
            }
        coEvery { profileRepository.getProfile("did:plc:other") } returns Result.success(blockedProfile)
        mountScreen()

        composeRule.onNodeWithText("Unblock").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        coVerify(exactly = 1) { profileRepository.unblockUser("at://did:plc:me/app.bsky.graph.block/existing") }
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test
    fun `PendingDestructiveAction survives configuration change via rememberSaveable`() {
        val restorationTester = StateRestorationTester(composeRule)
        var restoredAction: PendingDestructiveAction? = null

        restorationTester.setContent {
            var pending by rememberSaveable {
                mutableStateOf<PendingDestructiveAction?>(PendingDestructiveAction.DeleteMessage("msg-99"))
            }
            restoredAction = pending
            MaterialTheme {
                pending?.let { action ->
                    DestructiveActionConfirmationDialog(
                        action = action,
                        isGroup = false,
                        onDismiss = { pending = null },
                        onConfirm = { pending = null },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Delete message?").assertIsDisplayed()
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertEquals(PendingDestructiveAction.DeleteMessage("msg-99"), restoredAction)
        composeRule.onNodeWithText("Delete message?").assertIsDisplayed()
    }

    private class RecordingDestructiveRepo(
        private val delegate: FakeBlueskyConversationRepository,
    ) : BlueskyConversationRepository by delegate {
        val leftConvoIds = mutableListOf<String>()
        val deletedMessageIds = mutableListOf<String>()
        val acceptedConvoIds = mutableListOf<String>()
        var onLeave: (() -> Unit)? = null

        override suspend fun leaveConversation(convoId: String): Result<Unit> {
            onLeave?.invoke()
            leftConvoIds.add(convoId)
            return delegate.leaveConversation(convoId)
        }

        override suspend fun deleteMessage(
            convoId: String,
            messageId: String,
        ): Result<Unit> {
            deletedMessageIds.add(messageId)
            return delegate.deleteMessage(convoId, messageId)
        }

        override suspend fun acceptConversation(convoId: String): Result<String?> {
            acceptedConvoIds.add(convoId)
            return delegate.acceptConversation(convoId)
        }
    }
}
