package blue.catbird.mls

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import io.ktor.websocket.Frame
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CanonicalSubscriptionCursorBoundaryTest {
    @Test
    fun `rejected wire frame cannot advance beyond reconciled ticket cursor or trigger additional sync`() = runTest {
        val did = "did:plc:abcdefghijklmnopqrstuvwx"
        val initialCursor = "persisted-before-invalid-frame"
        val cursors = mutableMapOf(did to initialCursor)
        val credentialStore = mockk<MLSCredentialStore>(relaxed = true).also {
            every { it.getEventStreamCursor(did) } answers { cursors[did] }
            every { it.saveEventStreamCursor(did, any()) } answers { cursors[did] = secondArg() }
            every { it.clearEventStreamCursor(did) } answers { cursors.remove(did) }
        }
        val sessionManager = mockk<SessionManager>().also {
            every { it.getSession() } returns SessionData(did = did, email = null, handle = "fixture.test")
        }
        val subscriptionClient = mockk<CanonicalSubscriptionClient>(relaxed = true)
        val ticket = SubscriptionTicket("fixture-ticket", "wss://fixture.invalid/xrpc/blue.catbird.chat.subscribeEvents", "2026-09-05T21:00:00.000Z", initialCursor)
        coEvery { subscriptionClient.fetchTicket(initialCursor) } returns ticket
        every { subscriptionClient.isStaleTicketError(any()) } returns false

        val valid = fixture("event-envelope.cbor")
        var failure: Throwable? = null
        every { subscriptionClient.subscribe(ticket) } returns decodeSubscriptionFrames(flowOf(
            Frame.Binary(true, valid + 0x00),
            // If the invalid frame is silently skipped, this valid successor
            // would reach real MLSEventStream.dispatch and mutate the cursor.
            Frame.Binary(true, valid),
        )).onCompletion { failure = it }

        val syncEngine = mockk<MLSSyncEngine>(relaxed = true)
        val stream = MLSEventStream(syncEngine, sessionManager, subscriptionClient, credentialStore)
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        stream.start(scope)
        scope.runCurrent()
        stream.stop()
        scope.advanceUntilIdle()

        assertTrue(failure is CanonicalSubscriptionProtocolException)
        assertEquals(initialCursor, cursors[did])
        verify(exactly = 1) { credentialStore.saveEventStreamCursor(did, initialCursor) }
        coVerify(exactly = 1) { syncEngine.syncWithServer(requiredOwner = did) }
        verify(exactly = 0) { credentialStore.clearEventStreamCursor(any()) }
        coVerify(exactly = 0) { syncEngine.triggerSync(any()) }
    }
}
