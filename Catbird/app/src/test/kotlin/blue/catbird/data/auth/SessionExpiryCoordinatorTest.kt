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
}
