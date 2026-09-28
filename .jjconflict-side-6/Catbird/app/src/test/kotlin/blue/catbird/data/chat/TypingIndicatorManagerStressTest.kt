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
class TypingIndicatorManagerStressTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private val currentViewerDid = "did:plc:viewer123"
    private val convoId = "convo-stress-test"

    private fun createManager(): TypingIndicatorManager {
        val manager = TypingIndicatorManager(
            scope = testScope,
            ioDispatcher = testDispatcher,
        )
        manager.timeProvider = { testScope.testScheduler.currentTime }
        return manager
    }

    @Test
    fun `rapid burst of 100 keystrokes in 1 second emits exactly 1 broadcast`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Boolean>()

        // Simulate 100 keystrokes, 1 every 10ms (total 1000ms = 1s)
        for (i in 1..100) {
            manager.onLocalUserTyping(convoId, "Typing letter $i") { broadcastEvents.add(it) }
            runCurrent()
            advanceTimeBy(10)
        }

        // During the entire 1 second burst, only 1 outgoing broadcast (true) should have been emitted
        assertEquals(1, broadcastEvents.size)
        assertTrue(broadcastEvents[0])

        // After typing ceases, waiting 3500ms triggers the idle stop-typing broadcast
        advanceTimeBy(3500)
        runCurrent()
        assertEquals(2, broadcastEvents.size)
        assertFalse(broadcastEvents[1])
    }

    @Test
    fun `sustained typing over 10 seconds emits throttled broadcasts at 3000ms intervals`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Pair<Long, Boolean>>()

        // Type every 100ms for 10,000ms (100 keystrokes across 10s: index 0 at 0ms, index 99 at 9900ms)
        for (i in 0 until 100) {
            val text = "Continuous typing $i"
            manager.onLocalUserTyping(convoId, text) { isTyping ->
                broadcastEvents.add(testScope.testScheduler.currentTime to isTyping)
            }
            runCurrent()
            advanceTimeBy(100)
        }

        // Expected broadcasts at t=0ms, t=3000ms, t=6000ms, t=9000ms (4 total)
        assertEquals(4, broadcastEvents.size)
        assertEquals(0L, broadcastEvents[0].first)
        assertTrue(broadcastEvents[0].second)

        assertEquals(3000L, broadcastEvents[1].first)
        assertTrue(broadcastEvents[1].second)

        assertEquals(6000L, broadcastEvents[2].first)
        assertTrue(broadcastEvents[2].second)

        assertEquals(9000L, broadcastEvents[3].first)
        assertTrue(broadcastEvents[3].second)

        // After last keystroke at t=9900ms, idle timeout fires at t=9900ms + 3500ms = 13400ms
        advanceTimeBy(3500)
        runCurrent()
        assertEquals(5, broadcastEvents.size)
        assertEquals(13400L, broadcastEvents[4].first)
        assertFalse(broadcastEvents[4].second)
    }

    @Test
    fun `idle timeout reset on keystroke before 3500ms postpones stop typing broadcast`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Pair<Long, Boolean>>()

        manager.onLocalUserTyping(convoId, "A") { broadcastEvents.add(testScope.testScheduler.currentTime to it) }
        runCurrent()
        assertEquals(1, broadcastEvents.size)
        assertEquals(0L, broadcastEvents[0].first)
        assertTrue(broadcastEvents[0].second)

        // Advance 3400ms (100ms before idle fires)
        advanceTimeBy(3400)
        runCurrent()
        assertEquals(1, broadcastEvents.size)

        // Keystroke at 3400ms resets idle timeout
        manager.onLocalUserTyping(convoId, "AB") { broadcastEvents.add(testScope.testScheduler.currentTime to it) }
        runCurrent()

        // Advance 3400ms more (total 6800ms) -> idle timer has not fired yet
        advanceTimeBy(3400)
        runCurrent()
        assertEquals(2, broadcastEvents.size) // Broadcast true was emitted at t=3400ms due to throttle window passed
        assertTrue(broadcastEvents[1].second)

        // Advance 200ms more (total 7000ms > 3400 + 3500 = 6900ms) -> idle timer fires
        advanceTimeBy(200)
        runCurrent()
        assertEquals(3, broadcastEvents.size)
        assertEquals(6900L, broadcastEvents[2].first)
        assertFalse(broadcastEvents[2].second)
    }

    @Test
    fun `onLocalMessageSent immediately emits false and suppresses subsequent idle timeout`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Boolean>()

        manager.onLocalUserTyping(convoId, "Ready to send") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(listOf(true), broadcastEvents)

        // Send message at t=1000ms
        advanceTimeBy(1000)
        manager.onLocalMessageSent { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(listOf(true, false), broadcastEvents)

        // Advance past idle timeout
        advanceTimeBy(10000)
        runCurrent()
        // No duplicate false event emitted
        assertEquals(listOf(true, false), broadcastEvents)
    }

    @Test
    fun `clearing composer text to blank immediately emits false and cancels idle timer`() = testScope.runTest {
        val manager = createManager()
        val broadcastEvents = mutableListOf<Boolean>()

        manager.onLocalUserTyping(convoId, "Will clear") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(listOf(true), broadcastEvents)

        // User clears text at t=500ms
        advanceTimeBy(500)
        manager.onLocalUserTyping(convoId, "") { broadcastEvents.add(it) }
        runCurrent()
        assertEquals(listOf(true, false), broadcastEvents)

        // Advance time -> no spurious extra broadcasts
        advanceTimeBy(10000)
        runCurrent()
        assertEquals(listOf(true, false), broadcastEvents)
    }

    @Test
    fun `concurrent burst of 20 peers with auto-expiry at 4000ms`() = testScope.runTest {
        val manager = createManager()

        // 20 peers start typing at t=0
        val peerDids = (1..20).map { "did:plc:peer_$it" }
        peerDids.forEach { did ->
            manager.onPeerTypingEvent(convoId = convoId, senderDid = did, isTyping = true, currentViewerDid = currentViewerDid)
        }
        runCurrent()

        var currentUsers = manager.observeTypingUsers(convoId).first()
        assertEquals(20, currentUsers.size)
        assertEquals(peerDids.toSet(), currentUsers)

        // Advance to 3999ms -> all 20 still present
        advanceTimeBy(3999)
        runCurrent()
        currentUsers = manager.observeTypingUsers(convoId).first()
        assertEquals(20, currentUsers.size)

        // Advance 2ms (total 4001ms) -> all 20 expired
        advanceTimeBy(2)
        runCurrent()
        currentUsers = manager.observeTypingUsers(convoId).first()
        assertTrue(currentUsers.isEmpty())
    }

    @Test
    fun `staggered peer typing arrivals expire independently at 4000ms each`() = testScope.runTest {
        val manager = createManager()

        // Peer 1 at t=0
        manager.onPeerTypingEvent(convoId, "did:plc:p1", isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        // Peer 2 at t=1000ms
        advanceTimeBy(1000)
        manager.onPeerTypingEvent(convoId, "did:plc:p2", isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        // Peer 3 at t=2000ms
        advanceTimeBy(1000)
        manager.onPeerTypingEvent(convoId, "did:plc:p3", isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        assertEquals(setOf("did:plc:p1", "did:plc:p2", "did:plc:p3"), manager.observeTypingUsers(convoId).first())

        // At t=4001ms -> Peer 1 expired, Peer 2 and Peer 3 remain
        advanceTimeBy(2001) // current time 4001ms
        runCurrent()
        assertEquals(setOf("did:plc:p2", "did:plc:p3"), manager.observeTypingUsers(convoId).first())

        // At t=5001ms -> Peer 2 expired, Peer 3 remains
        advanceTimeBy(1000) // current time 5001ms
        runCurrent()
        assertEquals(setOf("did:plc:p3"), manager.observeTypingUsers(convoId).first())

        // At t=6001ms -> Peer 3 expired, none remain
        advanceTimeBy(1000) // current time 6001ms
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }

    @Test
    fun `peer typing refresh resets 4000ms expiry countdown`() = testScope.runTest {
        val manager = createManager()
        val peerDid = "did:plc:alice"

        manager.onPeerTypingEvent(convoId, peerDid, isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        // At t=3000ms, peer sends another typing packet
        advanceTimeBy(3000)
        manager.onPeerTypingEvent(convoId, peerDid, isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        // At t=4500ms (1500ms after refresh), peer is still active
        advanceTimeBy(1500)
        runCurrent()
        assertEquals(setOf(peerDid), manager.observeTypingUsers(convoId).first())

        // At t=7001ms (4001ms after refresh), peer expires
        advanceTimeBy(2501)
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }

    @Test
    fun `peer explicit stop typing removes immediately at any point`() = testScope.runTest {
        val manager = createManager()
        val peerDid = "did:plc:bob"

        manager.onPeerTypingEvent(convoId, peerDid, isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()
        assertEquals(setOf(peerDid), manager.observeTypingUsers(convoId).first())

        // Peer stops at t=1200ms
        advanceTimeBy(1200)
        manager.onPeerTypingEvent(convoId, peerDid, isTyping = false, currentViewerDid = currentViewerDid)
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())

        // Advancing past original 4000ms does not throw or mutate state
        advanceTimeBy(5000)
        runCurrent()
        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }

    @Test
    fun `self-DID and blank sender DID are ignored`() = testScope.runTest {
        val manager = createManager()

        manager.onPeerTypingEvent(convoId, currentViewerDid, isTyping = true, currentViewerDid = currentViewerDid)
        manager.onPeerTypingEvent(convoId, "", isTyping = true, currentViewerDid = currentViewerDid)
        manager.onPeerTypingEvent(convoId, "   ", isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        assertTrue(manager.observeTypingUsers(convoId).first().isEmpty())
    }

    @Test
    fun `multi-user display text formatting across 0 to 10 concurrent peers`() {
        val names = (1..10).associate { "did:plc:user$it" to "User$it" }
        val resolver: (String) -> String = { names[it] ?: it }

        // 0 users
        val state0 = TypingIndicatorManager.formatTypingState(emptySet(), resolver)
        assertEquals(TypingIndicatorState.None, state0)
        assertEquals("", TypingIndicatorManager.formatTypingText(state0))

        // 1 user
        val state1 = TypingIndicatorManager.formatTypingState(setOf("did:plc:user1"), resolver)
        assertTrue(state1 is TypingIndicatorState.SingleUser)
        assertEquals("User1 is typing", TypingIndicatorManager.formatTypingText(state1))

        // 2 users
        val state2 = TypingIndicatorManager.formatTypingState(setOf("did:plc:user1", "did:plc:user2"), resolver)
        assertTrue(state2 is TypingIndicatorState.MultipleUsers)
        assertEquals("User1 and User2 are typing", TypingIndicatorManager.formatTypingText(state2))

        // 3 users
        val state3 = TypingIndicatorManager.formatTypingState(setOf("did:plc:user1", "did:plc:user2", "did:plc:user3"), resolver)
        assertTrue(state3 is TypingIndicatorState.MultipleUsers)
        assertEquals("User1, User2 and 1 others are typing", TypingIndicatorManager.formatTypingText(state3))

        // 4 users
        val state4 = TypingIndicatorManager.formatTypingState(setOf("did:plc:user1", "did:plc:user2", "did:plc:user3", "did:plc:user4"), resolver)
        assertTrue(state4 is TypingIndicatorState.MultipleUsers)
        assertEquals("User1, User2 and 2 others are typing", TypingIndicatorManager.formatTypingText(state4))

        // 10 users
        val state10 = TypingIndicatorManager.formatTypingState((1..10).map { "did:plc:user$it" }.toSet(), resolver)
        assertTrue(state10 is TypingIndicatorState.MultipleUsers)
        assertEquals("User1, User2 and 8 others are typing", TypingIndicatorManager.formatTypingText(state10))

        // Fallback to DID when resolver has no display name
        val fallbackState = TypingIndicatorManager.formatTypingState(setOf("did:plc:unknown"), { it })
        assertEquals("did:plc:unknown is typing", TypingIndicatorManager.formatTypingText(fallbackState))
    }

    @Test
    fun `clearConversation isolates per-conversation state`() = testScope.runTest {
        val manager = createManager()
        val convo1 = "convo-1"
        val convo2 = "convo-2"

        manager.onPeerTypingEvent(convo1, "did:plc:userA", isTyping = true, currentViewerDid = currentViewerDid)
        manager.onPeerTypingEvent(convo2, "did:plc:userB", isTyping = true, currentViewerDid = currentViewerDid)
        runCurrent()

        assertEquals(setOf("did:plc:userA"), manager.observeTypingUsers(convo1).first())
        assertEquals(setOf("did:plc:userB"), manager.observeTypingUsers(convo2).first())

        // Clearing convo1 leaves convo2 intact
        manager.clearConversation(convo1)
        runCurrent()

        assertTrue(manager.observeTypingUsers(convo1).first().isEmpty())
        assertEquals(setOf("did:plc:userB"), manager.observeTypingUsers(convo2).first())
    }
}
