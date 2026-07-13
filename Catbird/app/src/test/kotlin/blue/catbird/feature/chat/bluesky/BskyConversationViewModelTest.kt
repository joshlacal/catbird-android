package blue.catbird.feature.chat.bluesky

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.MessagePage
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class BskyConversationViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val repository: BlueskyConversationRepository = mockk(relaxed = true)
    private val atProtoClient: ATProtoClient = mockk(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { atProtoClient.getDid() } returns "did:plc:me"
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(convoId: String = "convo-1"): BskyConversationViewModel {
        val savedState = SavedStateHandle(mapOf("convoId" to convoId))
        return BskyConversationViewModel(repository, atProtoClient, savedState)
    }

    @Test
    fun `init loads messages`() = runTest {
        val convo = makeConvo("convo-1")
        val messages = listOf(
            makeMessage("m2", "Hi there", isFromMe = true),
            makeMessage("m1", "Hello", isFromMe = false),
        )
        coEvery { repository.getConversation("convo-1") } returns Result.success(convo)
        coEvery { repository.getMessages("convo-1", null) } returns Result.success(
            MessagePage(messages = messages, cursor = "cursor1")
        )

        val vm = createViewModel()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals("convo-1", state.conversationId)
        assertEquals(2, state.messages.size)
        // Since we reverse the reverse-chronological list:
        assertEquals("m1", state.messages[0].id)
        assertEquals("m2", state.messages[1].id)
    }

    @Test
    fun `sendMessage success appends the real message and removes the pending one`() = runTest {
        val convo = makeConvo("convo-1")
        coEvery { repository.getConversation("convo-1") } returns Result.success(convo)
        coEvery { repository.getMessages("convo-1", null) } returns Result.success(
            MessagePage(messages = emptyList(), cursor = null)
        )

        val confirmed = makeMessage("confirmed-id", "Test message", isFromMe = true)
        coEvery { repository.sendMessage("convo-1", "Test message") } returns Result.success(confirmed)

        val vm = createViewModel()
        advanceUntilIdle()

        vm.sendMessage("Test message")
        
        // Optimistic pending message should be added
        val stateAfterSend = vm.uiState.value
        assertEquals(1, stateAfterSend.messages.size)
        val pendingMsg = stateAfterSend.messages.first()
        assertTrue(pendingMsg.isPending)
        assertEquals("Test message", pendingMsg.text)

        advanceUntilIdle()

        // Confirmed message should replace pending
        val stateAfterConfirm = vm.uiState.value
        assertEquals(1, stateAfterConfirm.messages.size)
        val confirmedMsg = stateAfterConfirm.messages.first()
        assertEquals("confirmed-id", confirmedMsg.id)
        assertTrue(!confirmedMsg.isPending)
    }

    @Test
    fun `sendMessage failure marks the pending message failed and sets error`() = runTest {
        val convo = makeConvo("convo-1")
        coEvery { repository.getConversation("convo-1") } returns Result.success(convo)
        coEvery { repository.getMessages("convo-1", null) } returns Result.success(
            MessagePage(messages = emptyList(), cursor = null)
        )

        coEvery { repository.sendMessage("convo-1", "Failed message") } returns Result.failure(
            Exception("Network Error")
        )

        val vm = createViewModel()
        advanceUntilIdle()

        vm.sendMessage("Failed message")
        val pendingId = vm.uiState.value.messages.first().id

        advanceUntilIdle()

        val stateAfterFailure = vm.uiState.value
        assertEquals(1, stateAfterFailure.messages.size)
        assertTrue(stateAfterFailure.failedMessageIds.contains(pendingId))
        assertNotNull(stateAfterFailure.error)
    }

    @Test
    fun `sendMessage with a reply target passes replyTo and clears the target`() = runTest {
        val convo = makeConvo("convo-1")
        val parent = makeMessage("m1", "Original", isFromMe = false)
        coEvery { repository.getConversation("convo-1") } returns Result.success(convo)
        coEvery { repository.getMessages("convo-1", null) } returns Result.success(
            MessagePage(messages = listOf(parent), cursor = null)
        )
        val confirmed = makeMessage("confirmed-id", "My reply", isFromMe = true)
        coEvery {
            repository.sendMessage("convo-1", "My reply", "m1")
        } returns Result.success(confirmed)

        val vm = createViewModel()
        advanceUntilIdle()

        val loadedParent = vm.uiState.value.messages.first { it.id == "m1" }
        vm.setReplyTarget(loadedParent)
        assertEquals("m1", vm.uiState.value.replyTarget?.id)

        vm.sendMessage("My reply")

        // Reply target cleared immediately, and the optimistic message carries the parent.
        val optimistic = vm.uiState.value
        assertEquals(null, optimistic.replyTarget)
        val pending = optimistic.messages.last()
        assertEquals("m1", pending.repliedTo?.id)

        advanceUntilIdle()

        coVerify(exactly = 1) { repository.sendMessage("convo-1", "My reply", "m1") }
    }

    @Test
    fun `clearReplyTarget removes an active reply target`() = runTest {
        val convo = makeConvo("convo-1")
        val parent = makeMessage("m1", "Original", isFromMe = false)
        coEvery { repository.getConversation("convo-1") } returns Result.success(convo)
        coEvery { repository.getMessages("convo-1", null) } returns Result.success(
            MessagePage(messages = listOf(parent), cursor = null)
        )

        val vm = createViewModel()
        advanceUntilIdle()

        vm.setReplyTarget(vm.uiState.value.messages.first { it.id == "m1" })
        assertNotNull(vm.uiState.value.replyTarget)

        vm.clearReplyTarget()
        assertEquals(null, vm.uiState.value.replyTarget)
    }

    @Test
    fun `loadMore appends the older page`() = runTest {
        val convo = makeConvo("convo-1")
        val page1 = listOf(makeMessage("m2", "Newest", isFromMe = true))
        val page2 = listOf(makeMessage("m1", "Oldest", isFromMe = false))

        coEvery { repository.getConversation("convo-1") } returns Result.success(convo)
        coEvery { repository.getMessages("convo-1", null) } returns Result.success(
            MessagePage(messages = page1, cursor = "cursor1")
        )
        coEvery { repository.getMessages("convo-1", "cursor1") } returns Result.success(
            MessagePage(messages = page2, cursor = null)
        )

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.messages.size)

        vm.loadMore()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(2, state.messages.size)
        assertEquals("m1", state.messages[0].id)
        assertEquals("m2", state.messages[1].id)
    }

    private fun makeConvo(id: String) = BlueskyConvo(
        id = id,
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

    private fun makeMessage(id: String, text: String = "", isFromMe: Boolean = false) = BlueskyMessage(
        id = id,
        rev = "1",
        senderDid = if (isFromMe) {
            "did:plc:me"
        } else {
            "did:plc:other"
        },
        text = text,
        sentAt = Date(),
        isFromMe = isFromMe,
    )
}
