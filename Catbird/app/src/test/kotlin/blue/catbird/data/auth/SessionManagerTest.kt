package blue.catbird.data.auth

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SessionManagerTest {

    private lateinit var appContext: Context
    private lateinit var manager: SessionManager

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        val testPrefs = appContext.getSharedPreferences("test_session_manager_prefs", Context.MODE_PRIVATE)
        testPrefs.edit().clear().commit()
        manager = SessionManager { testPrefs }
    }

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

    @Test
    fun `production SessionManager constructor fails closed without writing plaintext XML when AndroidKeyStore is unavailable`() {
        appContext.deleteSharedPreferences(SessionManager.PREFS_FILENAME)
        val productionManager = SessionManager(appContext)

        val err = runCatching {
            productionManager.saveGatewaySession("did:plc:alice", "secret-session-id", "alice.test")
        }.exceptionOrNull()
        assertTrue(
            "Production SessionManager must throw instead of silently falling back to plaintext",
            err != null,
        )

        val rawPlaintextPrefs = appContext.getSharedPreferences(SessionManager.PREFS_FILENAME, Context.MODE_PRIVATE)
        assertTrue(
            "No plaintext credentials may be written when AndroidKeyStore fails",
            rawPlaintextPrefs.all.isEmpty(),
        )
    }
}
