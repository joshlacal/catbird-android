package blue.catbird.data.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TypingIndicatorManagerTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private val currentViewerDid = "did:plc:viewer123"
    private val convoId = "convo-xyz"

    private fun createManager(): TypingIndicatorManager {
        val manager = TypingIndicatorManager(
            scope = testScope,
            ioDispatcher = testDispatcher,
        )
        manager.timeProvider = { testScope.testScheduler.currentTime }
        return manager
    }

    @Test
    fun `onLocalUserTyping throttles broadcasts to 3000ms`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Boolean>()

        // First keystroke -> broadcast true
        manager.onLocalUserTyping(convoId, "H") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(1, broadcastEvents.size)
        assertTrue(broadcastEvents[0])

        // Subsequent keystroke within 3s -> throttled, not broadcasted
        advanceTimeBy(1000)
        manager.onLocalUserTyping(convoId, "He") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(1, broadcastEvents.size)

        // Advance past 3s throttle window -> next typing keystroke broadcasts true
        advanceTimeBy(2100) // Total 3100ms
        manager.onLocalUserTyping(convoId, "Hello") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(2, broadcastEvents.size)
        assertTrue(broadcastEvents[1])
    }

    @Test
    fun `onLocalUserTyping sends stop typing after 3500ms idle timeout`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Boolean>()

        manager.onLocalUserTyping(convoId, "Hello") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(1, broadcastEvents.size)
        assertTrue(broadcastEvents[0])

        // Advance 3400ms -> still within idle timeout
        advanceTimeBy(3400)
        runCurrent()
        assertEquals(1, broadcastEvents.size)

        // Advance past 3500ms -> idle timeout fires, broadcast false
        advanceTimeBy(200)
        runCurrent()
        assertEquals(2, broadcastEvents.size)
        assertFalse(broadcastEvents[1])
    }

    @Test
    fun `onLocalMessageSent immediately emits stop typing and cancels idle timer`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Boolean>()

        manager.onLocalUserTyping(convoId, "Hello") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(listOf(true), broadcastEvents)

        // Send message
        manager.onLocalMessageSent { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(listOf(true, false), broadcastEvents)

        // Advancing time should not fire another stop-typing event
        advanceTimeBy(5000)
        runCurrent()
        assertEquals(listOf(true, false), broadcastEvents)
    }

    @Test
    fun `onPeerTypingEvent adds peer and auto-expires after 4000ms`() = testScope.runTest {
        val manager = createManager()
        val peerDid = "did:plc:alice"

        manager.onPeerTypingEvent(
            convoId = convoId,
            senderDid = peerDid,
            isTyping = true,
            currentViewerDid = currentViewerDid,
        )
        runCurrent()

        var typingUsers = manager.observeTypingUsers(convoId).first()
        assertEquals(setOf(peerDid), typingUsers)

        // Advance 3900ms -> still present
        advanceTimeBy(3900)
        runCurrent()
        typingUsers = manager.observeTypingUsers(convoId).first()
        assertEquals(setOf(peerDid), typingUsers)

        // Advance past 4000ms -> auto-expired
        advanceTimeBy(200)
        runCurrent()
        typingUsers = manager.observeTypingUsers(convoId).first()
        assertTrue(typingUsers.isEmpty())
    }

    @Test
    fun `onPeerTypingEvent with isTyping false immediately removes peer`() = testScope.runTest {
        val manager = createManager()
        val peerDid = "did:plc:alice"

        manager.onPeerTypingEvent(convoId, peerDid, isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()
        assertEquals(setOf(peerDid), manager.observeTypingUsers(convoId).first())

        manager.onPeerTypingEvent(convoId, peerDid, isTyping = false, currentViewerDid = currentViewerDid)
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }

    @Test
    fun `onPeerTypingEvent ignores current viewer DID`() = testScope.runTest {
        val manager = createManager()

        manager.onPeerTypingEvent(convoId, currentViewerDid, isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }

    @Test
    fun `onPeerTypingEvent ignores own sibling device leaf DID and coalesces peer multi-device leaves`() = testScope.runTest {
        val manager = createManager()

        // Own sibling leaf DID (did:plc:viewer123#dev-tablet) must NOT show as peer typing
        manager.onPeerTypingEvent(
            convoId = convoId,
            senderDid = "$currentViewerDid#dev-tablet",
            isTyping = true,
            currentViewerDid = currentViewerDid,
        )
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())

        // Peer typing from two device leaves coalesces to bare canonical DID
        manager.onPeerTypingEvent(
            convoId = convoId,
            senderDid = "did:plc:alice#dev-phone",
            isTyping = true,
            currentViewerDid = currentViewerDid,
        )
        manager.onPeerTypingEvent(
            convoId = convoId,
            senderDid = "did:plc:alice#dev-desktop",
            isTyping = true,
            currentViewerDid = currentViewerDid,
        )
        runCurrent()
        assertEquals(setOf("did:plc:alice"), manager.observeTypingUsers(convoId).first())

        // Stopping typing from bare or leaf DID clears canonical entry
        manager.onPeerTypingEvent(
            convoId = convoId,
            senderDid = "did:plc:alice#dev-desktop",
            isTyping = false,
            currentViewerDid = currentViewerDid,
        )
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }

    @Test
    fun `formatTypingState correctly formats single and multiple users`() {
        val names = mapOf(
            "did:1" to "Alice",
            "did:2" to "Bob",
            "did:3" to "Charlie",
        )
        val resolver: (String) -> String = { names[it] ?: it }

        // Empty
        assertEquals(TypingIndicatorState.None, TypingIndicatorManager.formatTypingState(emptySet(), resolver))
        assertEquals("", TypingIndicatorManager.formatTypingText(TypingIndicatorState.None))

        // Single
        val single = TypingIndicatorManager.formatTypingState(setOf("did:1"), resolver)
        assertTrue(single is TypingIndicatorState.SingleUser)
        assertEquals("Alice is typing", TypingIndicatorManager.formatTypingText(single))

        // Two users
        val two = TypingIndicatorManager.formatTypingState(setOf("did:1", "did:2"), resolver)
        assertTrue(two is TypingIndicatorState.MultipleUsers)
        assertEquals("Alice and Bob are typing", TypingIndicatorManager.formatTypingText(two))

        // Three users
        val three = TypingIndicatorManager.formatTypingState(setOf("did:1", "did:2", "did:3"), resolver)
        assertTrue(three is TypingIndicatorState.MultipleUsers)
        assertEquals("Alice, Bob and 1 others are typing", TypingIndicatorManager.formatTypingText(three))
    }

    @Test
    fun `clearConversation clears all state and cancels timers`() = testScope.runTest {
        val manager = createManager()
        val peerDid = "did:plc:alice"

        manager.onLocalUserTyping(convoId, "draft") { }
        manager.onPeerTypingEvent(convoId, peerDid, isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        assertEquals(setOf(peerDid), manager.observeTypingUsers(convoId).first())

        manager.clearConversation(convoId)
        runCurrent()

        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }
}
