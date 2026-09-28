package blue.catbird.mls

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.generated.BlueCatbirdChatDefsCanonicalDatetime
import blue.catbird.petrel.generated.BlueCatbirdChatDefsEventEnvelope
import blue.catbird.petrel.generated.BlueCatbirdChatDefsMessageAvailableEvent
import blue.catbird.petrel.generated.BlueCatbirdChatDefsProtocolEventPayload
import blue.catbird.petrel.generated.BlueCatbirdChatDefsResetRequestedEvent
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import blue.catbird.petrel.generated.BlueCatbirdChatDefsWelcomeAvailableEvent
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MLSEventStreamTest {

    private val userDid = "did:plc:testuser123456789012"

    private fun mkStream(
        credentialStore: MLSCredentialStore,
        subscriptionClient: CanonicalSubscriptionClient,
        syncEngine: MLSSyncEngine = mockk(relaxed = true),
        sessionDid: String? = userDid,
    ): MLSEventStream {
        val sessionManager = mockk<SessionManager>().also {
            every { it.getSession() } returns sessionDid?.let { did ->
                SessionData(did = did, email = null, handle = "test.bsky.social")
            }
        }
        return MLSEventStream(
            syncEngine = syncEngine,
            sessionManager = sessionManager,
            subscriptionClient = subscriptionClient,
            credentialStore = credentialStore,
        )
    }

    @Test
    fun `loads initial cursor from credential store and persists updated cursor on event envelope`() = runTest {
        val cursors = mutableMapOf(userDid to "initial-cursor-100")
        val credentialStore = mockk<MLSCredentialStore>(relaxed = true).also {
            every { it.getEventStreamCursor(userDid) } answers { cursors[userDid] }
            every { it.saveEventStreamCursor(userDid, any()) } answers {
                cursors[userDid] = secondArg()
            }
            every { it.clearEventStreamCursor(userDid) } answers {
                cursors.remove(userDid)
            }
        }

        val subscriptionClient = mockk<CanonicalSubscriptionClient>(relaxed = true)
        val ticket = SubscriptionTicket(
            ticket = "ticket-1",
            endpoint = "wss://ds.example/xrpc/blue.catbird.chat.subscribeEvents",
            expiresAt = "2026-08-23T12:00:00.000Z",
            cursor = "initial-cursor-100",
        )
        coEvery { subscriptionClient.fetchTicket("initial-cursor-100") } returns ticket

        val envelopeMessage = BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope(
            BlueCatbirdChatDefsEventEnvelope(
                previousCursor = "initial-cursor-100",
                cursor = "updated-cursor-101",
                createdAt = BlueCatbirdChatDefsCanonicalDatetime("2026-08-23T12:00:01.000Z"),
                payload = BlueCatbirdChatDefsProtocolEventPayload.MessageAvailableEvent(
                    BlueCatbirdChatDefsMessageAvailableEvent(
                        conversationId = "convo-1",
                        seq = 10,
                    ),
                ),
            ),
        )

        every { subscriptionClient.subscribe(ticket) } returns flowOf(envelopeMessage)

        val syncEngine = mockk<MLSSyncEngine>(relaxed = true)
        val stream = mkStream(credentialStore, subscriptionClient, syncEngine)

        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        stream.start(testScope)
        testScope.runCurrent()
        stream.stop()
        testScope.advanceUntilIdle()

        // Verify initial fetch used stored cursor
        coVerify { subscriptionClient.fetchTicket("initial-cursor-100") }
        // Verify syncEngine was triggered
        coVerify { syncEngine.syncWithServer(requiredOwner = userDid) }
        // Verify updated cursor was persisted to store
        assertEquals("updated-cursor-101", cursors[userDid])
    }

    @Test
    fun `handleSocketError on 4401 invalidates inventory session and clears persisted cursor`() = runTest {
        val cursors = mutableMapOf(userDid to "persisted-cursor-1")
        val credentialStore = mockk<MLSCredentialStore>(relaxed = true).also {
            every { it.getEventStreamCursor(userDid) } answers { cursors[userDid] }
            every { it.saveEventStreamCursor(userDid, any()) } answers {
                cursors[userDid] = secondArg()
            }
            every { it.clearEventStreamCursor(userDid) } answers {
                cursors.remove(userDid)
            }
        }
        val subscriptionClient = mockk<CanonicalSubscriptionClient>(relaxed = true)
        val stream = mkStream(credentialStore, subscriptionClient)

        stream.handleSocketError(4401, "TicketExpired")

        verify { subscriptionClient.invalidateInventorySession() }
        assertNull(cursors[userDid])
        verify { credentialStore.clearEventStreamCursor(userDid) }
    }

    @Test
    fun `handleSocketError on expired reason invalidates inventory session and clears persisted cursor`() = runTest {
        val cursors = mutableMapOf(userDid to "persisted-cursor-2")
        val credentialStore = mockk<MLSCredentialStore>(relaxed = true).also {
            every { it.getEventStreamCursor(userDid) } answers { cursors[userDid] }
            every { it.saveEventStreamCursor(userDid, any()) } answers {
                cursors[userDid] = secondArg()
            }
            every { it.clearEventStreamCursor(userDid) } answers {
                cursors.remove(userDid)
            }
        }
        val subscriptionClient = mockk<CanonicalSubscriptionClient>(relaxed = true)
        val stream = mkStream(credentialStore, subscriptionClient)

        stream.handleSocketError(null, "CursorExpired")

        verify { subscriptionClient.invalidateInventorySession() }
        assertNull(cursors[userDid])
        verify { credentialStore.clearEventStreamCursor(userDid) }
    }

    @Test
    fun `dispatches welcome and reset events and triggers sync`() = runTest {
        val cursors = mutableMapOf<String, String>()
        val credentialStore = mockk<MLSCredentialStore>(relaxed = true).also {
            every { it.getEventStreamCursor(userDid) } answers { cursors[userDid] }
            every { it.saveEventStreamCursor(userDid, any()) } answers {
                cursors[userDid] = secondArg()
            }
            every { it.clearEventStreamCursor(userDid) } answers {
                cursors.remove(userDid)
            }
        }
        val subscriptionClient = mockk<CanonicalSubscriptionClient>(relaxed = true)
        val ticket = SubscriptionTicket(
            ticket = "ticket-2",
            endpoint = "wss://ds.example/xrpc/blue.catbird.chat.subscribeEvents",
            expiresAt = "2026-08-23T12:00:00.000Z",
            cursor = "cursor-0",
        )
        coEvery { subscriptionClient.fetchTicket(any()) } returns ticket

        val welcomeMsg = BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope(
            BlueCatbirdChatDefsEventEnvelope(
                previousCursor = "cursor-0",
                cursor = "cursor-1",
                createdAt = BlueCatbirdChatDefsCanonicalDatetime("2026-08-23T12:00:01.000Z"),
                payload = BlueCatbirdChatDefsProtocolEventPayload.WelcomeAvailableEvent(
                    BlueCatbirdChatDefsWelcomeAvailableEvent(
                        conversationId = "convo-2",
                        welcomeId = "welcome-1",
                    ),
                ),
            ),
        )

        val resetMsg = BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope(
            BlueCatbirdChatDefsEventEnvelope(
                previousCursor = "cursor-1",
                cursor = "cursor-2",
                createdAt = BlueCatbirdChatDefsCanonicalDatetime("2026-08-23T12:00:02.000Z"),
                payload = BlueCatbirdChatDefsProtocolEventPayload.ResetRequestedEvent(
                    BlueCatbirdChatDefsResetRequestedEvent(
                        conversationId = "convo-2",
                        resetRequestId = "reset-req-1",
                    ),
                ),
            ),
        )

        every { subscriptionClient.subscribe(ticket) } returns flowOf(welcomeMsg, resetMsg)

        val syncEngine = mockk<MLSSyncEngine>(relaxed = true)
        val stream = mkStream(credentialStore, subscriptionClient, syncEngine)

        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        stream.start(testScope)
        testScope.runCurrent()
        stream.stop()
        testScope.advanceUntilIdle()

        coVerify(exactly = 3) { syncEngine.syncWithServer(requiredOwner = userDid) }
        assertEquals("cursor-2", cursors[userDid])
    }
    @Test fun `failed reconciliation does not persist event cursor`() = runTest {
        val credentialStore = mockk<MLSCredentialStore>(relaxed = true) {
            every { getEventStreamCursor(userDid) } returns "before"
        }
        val ticket = SubscriptionTicket("ticket", "wss://ds.example/events", "2026-09-20T00:00:00.000Z", "before")
        val subscriptions = mockk<CanonicalSubscriptionClient>(relaxed = true) {
            coEvery { fetchTicket(any()) } returns ticket
            every { subscribe(ticket) } returns flowOf(BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope(
                BlueCatbirdChatDefsEventEnvelope("before", "after",
                    BlueCatbirdChatDefsProtocolEventPayload.MessageAvailableEvent(BlueCatbirdChatDefsMessageAvailableEvent("convo", 1)),
                    BlueCatbirdChatDefsCanonicalDatetime("2026-09-19T00:00:00.000Z"))))
        }
        var syncs = 0
        val sync = mockk<MLSSyncEngine> {
            coEvery { syncWithServer(requiredOwner = userDid) } answers {
                syncs++
                if (syncs > 1) throw IllegalStateException("Verification failed")
            }
        }
        val stream = mkStream(credentialStore, subscriptions, sync)
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        stream.start(scope); scope.runCurrent(); stream.stop(); scope.advanceUntilIdle()
        verify(exactly = 0) { credentialStore.saveEventStreamCursor(any(), "after") }
        verify { credentialStore.saveEventStreamCursor(userDid, "before") }
    }

    @Test fun `account switch during event reconciliation cannot store cursor for either account`() = runTest {
        var active = userDid
        val session = mockk<SessionManager> {
            every { getSession() } answers { SessionData(did = active, email = null, handle = "test.bsky.social") }
        }
        val credentialStore = mockk<MLSCredentialStore>(relaxed = true) {
            every { getEventStreamCursor(userDid) } returns "before"
        }
        val ticket = SubscriptionTicket("ticket", "wss://ds.example/events", "2026-09-20T00:00:00.000Z", "before")
        val subscriptions = mockk<CanonicalSubscriptionClient>(relaxed = true) {
            coEvery { fetchTicket(any()) } returns ticket
            every { subscribe(ticket) } returns flowOf(BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope(
                BlueCatbirdChatDefsEventEnvelope("before", "after",
                    BlueCatbirdChatDefsProtocolEventPayload.MessageAvailableEvent(BlueCatbirdChatDefsMessageAvailableEvent("convo", 1)),
                    BlueCatbirdChatDefsCanonicalDatetime("2026-09-19T00:00:00.000Z"))))
        }
        var syncs = 0
        val sync = mockk<MLSSyncEngine> {
            coEvery { syncWithServer(requiredOwner = userDid) } answers {
                syncs++
                if (syncs > 1) active = "did:plc:other"
            }
        }
        val stream = MLSEventStream(sync, session, subscriptions, credentialStore)
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        stream.start(scope); scope.runCurrent(); stream.stop(); scope.advanceUntilIdle()
        verify(exactly = 0) { credentialStore.saveEventStreamCursor(any(), "after") }
        verify(exactly = 0) { credentialStore.saveEventStreamCursor("did:plc:other", any()) }
    }

}
