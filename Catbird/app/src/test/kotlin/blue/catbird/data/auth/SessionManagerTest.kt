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
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SessionManagerTest {

    private lateinit var appContext: Context
    private lateinit var backing: AndroidKeyStoreEncryptedStore.InMemoryBacking
    private lateinit var manager: SessionManager

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = AndroidKeyStoreEncryptedStore.inMemoryForTesting(
            storeName = SessionManager.PREFS_FILENAME_V2,
            wrappingKey = key,
            backing = backing,
        )
        manager = SessionManager { store }
    }

    @Test
    fun `clearSession keeps the saved accounts' metadata`() {
        manager.setAccountMetadata("did:plc:bob", "bob.test", "https://cdn/bob.jpg")
        manager.setAccountMetadata("did:plc:alice", "alice.test", null)
        manager.saveGatewaySession("did:plc:alice", "alice-session", "alice.test")

        // Verify values are encrypted at rest in backing storage
        val rawDump = backing.rawEntriesSnapshot().entries.joinToString("\n") { "${it.key}=${it.value}" }
        assertFalse("Session ID must never appear in plaintext", rawDump.contains("alice-session"))
        assertFalse("DID must never appear in plaintext", rawDump.contains("did:plc:alice"))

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
        appContext.deleteSharedPreferences(SessionManager.PREFS_FILENAME_V2)
        appContext.deleteSharedPreferences(SessionManager.LEGACY_PREFS_FILENAME)
        val productionManager = SessionManager(appContext)

        val err = runCatching {
            productionManager.saveGatewaySession("did:plc:alice", "secret-session-id", "alice.test")
        }.exceptionOrNull()
        assertTrue(
            "Production SessionManager must fail closed with EncryptedStoreException when AndroidKeyStore is unavailable",
            err is EncryptedStoreException,
        )

        val rawV2 = appContext.getSharedPreferences(SessionManager.PREFS_FILENAME_V2, Context.MODE_PRIVATE)
        val rawLegacy = appContext.getSharedPreferences(SessionManager.LEGACY_PREFS_FILENAME, Context.MODE_PRIVATE)
        assertTrue("No plaintext credentials may be written to v2 prefs", rawV2.all.isEmpty())
        assertTrue("No plaintext credentials may be written to legacy prefs", rawLegacy.all.isEmpty())
    }
}
