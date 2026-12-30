package blue.catbird.data.auth

import blue.catbird.petrel.auth.gateway.GatewayException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SessionExpiryCoordinatorTest {
    private lateinit var coordinator: SessionExpiryCoordinator

    @Before
    fun setUp() {
        coordinator = SessionExpiryCoordinator()
        coordinator.activeDidProvider = { "did:plc:active" }
    }

    @Test
    fun `http 401 on authenticated request emits sessionExpired for active did`() {
        val emitted =
            coordinator.observeHttpStatus(
                statusCode = 401,
                hasAuthorizationHeader = true,
                requestDid = "did:plc:active",
            )

        assertTrue(emitted)
        val event = coordinator.sessionExpired.value
        assertNotNull(event)
        assertEquals("did:plc:active", event!!.did)
    }

    @Test
    fun `http 403 is explicitly ignored for global session expiry`() {
        val emitted =
            coordinator.observeHttpStatus(
                statusCode = 403,
                hasAuthorizationHeader = true,
                requestDid = "did:plc:active",
            )

        assertFalse(emitted)
        assertNull(coordinator.sessionExpired.value)
    }

    @Test
    fun `http 401 without authorization header is ignored`() {
        val emitted =
            coordinator.observeHttpStatus(
                statusCode = 401,
                hasAuthorizationHeader = false,
                requestDid = "did:plc:active",
            )

        assertFalse(emitted)
        assertNull(coordinator.sessionExpired.value)
    }

    @Test
    fun `non-active did is ignored during multi-account background work`() {
        assertFalse(
            coordinator.observeHttpStatus(
                statusCode = 401,
                hasAuthorizationHeader = true,
                requestDid = "did:plc:other",
            ),
        )
        assertNull(coordinator.sessionExpired.value)

        assertFalse(
            coordinator.observeThrowable(
                throwable = GatewayException.SessionExpired(),
                requestDid = "did:plc:other",
            ),
        )
        assertNull(coordinator.sessionExpired.value)
    }

    @Test
    fun `GatewayException SessionExpired emits sessionExpired for active did`() {
        val emitted =
            coordinator.observeThrowable(
                throwable = GatewayException.SessionExpired(),
                requestDid = "did:plc:active",
            )

        assertTrue(emitted)
        val event = coordinator.sessionExpired.value
        assertNotNull(event)
        assertEquals("did:plc:active", event!!.did)
    }

    @Test
    fun `dismiss and clearForDid clear the active prompt`() {
        coordinator.requestReauthentication()
        assertNotNull(coordinator.sessionExpired.value)

        coordinator.dismiss()
        assertNull(coordinator.sessionExpired.value)

        coordinator.requestReauthentication()
        coordinator.clearForDid("did:plc:other")
        assertNotNull(coordinator.sessionExpired.value)

        coordinator.clearForDid("did:plc:active")
        assertNull(coordinator.sessionExpired.value)
    }

    @Test
    fun `reauth completion and error transitions are scoped to active event`() {
        // No-op when no session-expiry event is active
        coordinator.startReauthCompletion()
        coordinator.recordReauthFailure("Ignored error")
        coordinator.clearReauthError()
        coordinator.finishReauthCompletion()
        assertNull(coordinator.sessionExpired.value)

        coordinator.requestReauthentication()
        val initial = coordinator.sessionExpired.value
        assertNotNull(initial)
        assertFalse(initial!!.isCompletingReauth)
        assertNull(initial.reauthErrorMessage)

        coordinator.startReauthCompletion()
        assertTrue(coordinator.sessionExpired.value!!.isCompletingReauth)
        assertNull(coordinator.sessionExpired.value!!.reauthErrorMessage)

        // Recording a failure clears in-progress state and stores plain-language message
        coordinator.recordReauthFailure("Sign-in didn't finish. Try signing in again.")
        val failed = coordinator.sessionExpired.value!!
        assertFalse(failed.isCompletingReauth)
        assertEquals("Sign-in didn't finish. Try signing in again.", failed.reauthErrorMessage)

        // Additional 401s for the same active DID do not clobber the error message
        assertTrue(
            coordinator.observeHttpStatus(
                statusCode = 401,
                hasAuthorizationHeader = true,
                requestDid = "did:plc:active",
            ),
        )
        assertEquals("Sign-in didn't finish. Try signing in again.", coordinator.sessionExpired.value!!.reauthErrorMessage)

        // Starting another completion clears the previous error
        coordinator.startReauthCompletion()
        assertTrue(coordinator.sessionExpired.value!!.isCompletingReauth)
        assertNull(coordinator.sessionExpired.value!!.reauthErrorMessage)

        // finishReauthCompletion clears in-progress state without clearing an error
        coordinator.finishReauthCompletion()
        assertFalse(coordinator.sessionExpired.value!!.isCompletingReauth)

        coordinator.recordReauthFailure("Sign-in was canceled. Try signing in again.")
        coordinator.clearReauthError()
        assertNull(coordinator.sessionExpired.value!!.reauthErrorMessage)
    }

    @Test
    fun `expectedEvent scoping ignores stale updates for replaced prompts`() {
        var activeDid = "did:plc:alice"
        coordinator.activeDidProvider = { activeDid }

        coordinator.requestReauthentication()
        val aliceEvent = coordinator.sessionExpired.value!!

        // Switch to Bob and emit a newer prompt with an error and busy state
        coordinator.dismiss()
        activeDid = "did:plc:bob"
        coordinator.requestReauthentication()
        coordinator.recordReauthFailure("Bob's error")
        val bobWithError = coordinator.sessionExpired.value!!

        // Stale updates scoped to Alice's event must not overwrite Bob's message or busy state
        coordinator.startReauthCompletion(expectedEvent = aliceEvent)
        coordinator.recordReauthFailure("Alice's late error", expectedEvent = aliceEvent)
        coordinator.clearReauthError(expectedEvent = aliceEvent)
        coordinator.finishReauthCompletion(expectedEvent = aliceEvent)
        assertEquals(bobWithError, coordinator.sessionExpired.value)

        // Busy state on Bob's prompt must not be cleared by Alice's stale event
        coordinator.startReauthCompletion(expectedEvent = bobWithError)
        val bobBusy = coordinator.sessionExpired.value!!
        assertTrue(bobBusy.isCompletingReauth)

        coordinator.recordReauthFailure("Alice's late error", expectedEvent = aliceEvent)
        coordinator.finishReauthCompletion(expectedEvent = aliceEvent)
        assertEquals(bobBusy, coordinator.sessionExpired.value)

        // Re-emitting a prompt for the same DID after dismiss produces a distinct eventId
        coordinator.dismiss()
        activeDid = "did:plc:alice"
        coordinator.requestReauthentication()
        val newerAliceEvent = coordinator.sessionExpired.value!!
        coordinator.startReauthCompletion(expectedEvent = newerAliceEvent)
        val newerAliceBusy = coordinator.sessionExpired.value!!

        coordinator.recordReauthFailure("Stale Alice error", expectedEvent = aliceEvent)
        coordinator.finishReauthCompletion(expectedEvent = aliceEvent)
        assertEquals(newerAliceBusy, coordinator.sessionExpired.value)
    }
}
