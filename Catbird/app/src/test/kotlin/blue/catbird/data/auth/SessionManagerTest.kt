package blue.catbird.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SessionManagerTest {

    private val manager = SessionManager(RuntimeEnvironment.getApplication())

    @Test
    fun `clearSession keeps the saved accounts' metadata`() {
        manager.setAccountMetadata("did:plc:bob", "bob.test", "https://cdn/bob.jpg")
        manager.setAccountMetadata("did:plc:alice", "alice.test", null)
        manager.saveGatewaySession("did:plc:alice", "alice-session", "alice.test")

        manager.clearSession()

        assertNull(manager.getGatewaySession())
        assertEquals(
            "Signing one account out must not blank the other saved accounts in the switcher",
            "bob.test" to "https://cdn/bob.jpg",
            manager.getAccountsMetadata()["did:plc:bob"],
        )
        assertEquals("alice.test" to null, manager.getAccountsMetadata()["did:plc:alice"])
    }

    @Test
    fun `clearSession removes every session key`() {
        manager.saveSession(
            did = "did:plc:alice",
            accessToken = "access",
            refreshToken = "refresh",
            email = "alice@example.com",
            handle = "alice.test",
            gatewaySessionId = "alice-session",
        )

        manager.clearSession()

        assertNull(manager.getSession())
        assertNull(manager.getGatewaySession())
        assertNull(manager.getAccessToken())
        assertNull(manager.getRefreshToken())
        assertFalse(manager.hasLegacyTokenSession())
    }

    @Test
    fun `removing an account's metadata still works after a sign-out`() {
        manager.setAccountMetadata("did:plc:bob", "bob.test", null)
        manager.clearSession()

        manager.removeAccountMetadata("did:plc:bob")

        assertNull(manager.getAccountsMetadata()["did:plc:bob"])
    }
}
