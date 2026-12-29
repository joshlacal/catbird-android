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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
        val store =
            AndroidKeyStoreEncryptedStore.inMemoryForTesting(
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
    fun `setAccountMetadata persists displayName and preserves it when omitted on later updates`() {
        manager.setAccountMetadata(
            did = "did:plc:alice",
            handle = "alice.test",
            avatarUrl = "https://cdn/alice.jpg",
            displayName = "Alice Lin",
        )
        assertEquals("Alice Lin", manager.getAccountDisplayNames()["did:plc:alice"])

        // Partial update without displayName must keep the existing displayName
        manager.setAccountMetadata(
            did = "did:plc:alice",
            handle = "alice.new",
            avatarUrl = "https://cdn/alice2.jpg",
        )
        assertEquals("alice.new" to "https://cdn/alice2.jpg", manager.getAccountsMetadata()["did:plc:alice"])
        assertEquals("Alice Lin", manager.getAccountDisplayNames()["did:plc:alice"])

        // Persisted across cache invalidation
        manager.invalidateCache()
        assertEquals("Alice Lin", manager.getAccountDisplayNames()["did:plc:alice"])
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

        val err =
            runCatching {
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

    // -- In-memory snapshot (Stitch insight 3773cf44) ---------------------------------

    /** Counts backing reads so tests can prove warm reads never touch the encrypted store. */
    private class CountingBacking(
        private val delegate: AndroidKeyStoreEncryptedStore.InMemoryBacking =
            AndroidKeyStoreEncryptedStore.InMemoryBacking(),
    ) : AndroidKeyStoreEncryptedStore.KeyValueBacking by delegate {
        val reads = AtomicInteger(0)

        @Volatile
        var failWrites = false

        override fun getString(key: String): String? {
            reads.incrementAndGet()
            return delegate.getString(key)
        }

        override fun putString(
            key: String,
            value: String,
        ): Boolean = !failWrites && delegate.putString(key, value)

        override fun applyChanges(
            puts: Map<String, String>,
            removes: Collection<String>,
        ): Boolean = !failWrites && delegate.applyChanges(puts, removes)

        override fun removeAll(keys: Collection<String>): Boolean = !failWrites && delegate.removeAll(keys)
    }

    private fun countingManager(
        backing: CountingBacking,
        providerCalls: AtomicInteger = AtomicInteger(0),
    ): SessionManager {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store =
            AndroidKeyStoreEncryptedStore(
                storeName = SessionManager.PREFS_FILENAME_V2,
                backing = backing,
                wrappingKeyProvider = {
                    providerCalls.incrementAndGet()
                    key
                },
            )
        return SessionManager { store }
    }

    @Test
    fun `warm reads are served from memory without touching the store or Keystore`() {
        val backing = CountingBacking()
        val providerCalls = AtomicInteger(0)
        val writer = countingManager(backing, providerCalls)
        writer.saveGatewaySession("did:plc:alice", "alice-session", "alice.test")
        writer.setAccountMetadata("did:plc:alice", "alice.test", null)
        writer.getSession() // warm-up

        val readsAfterWarmUp = backing.reads.get()
        val providerAfterWarmUp = providerCalls.get()
        repeat(100) {
            writer.getSession()
            writer.getGatewaySession()
            writer.getAccountsMetadata()
            writer.getAccessToken()
            writer.hasLegacyTokenSession()
        }
        assertEquals("Warm reads must not touch the backing store", readsAfterWarmUp, backing.reads.get())
        assertEquals("Warm reads must not reload the Keystore key", providerAfterWarmUp, providerCalls.get())
        assertEquals("alice-session", writer.getGatewaySession()?.gatewaySessionId)
        assertEquals("alice.test" to null, writer.getAccountsMetadata()["did:plc:alice"])
    }

    @Test
    fun `a cold manager loads once and then serves every read from memory`() {
        val backing = CountingBacking()
        val providerCalls = AtomicInteger(0)
        val manager = countingManager(backing, providerCalls)
        manager.saveGatewaySession("did:plc:alice", "alice-session", "alice.test")
        manager.invalidateCache()

        assertEquals("did:plc:alice", manager.getSession()?.did)
        val readsAfterLoad = backing.reads.get()
        repeat(100) {
            assertEquals("did:plc:alice", manager.getSession()?.did)
            manager.getAccountsMetadata()
        }
        assertEquals(readsAfterLoad, backing.reads.get())
        assertEquals("Keystore key resolved exactly once", 1, providerCalls.get())
    }

    @Test
    fun `every write is visible to the next read immediately`() {
        val manager = countingManager(CountingBacking())
        manager.getSession() // warm the snapshot so writes go through the write-through path

        manager.saveSession("did:plc:alice", "access", "refresh", "a@x.test", "alice.test", null)
        assertEquals("access", manager.getAccessToken())
        assertTrue(manager.hasLegacyTokenSession())
        assertEquals("did:plc:alice", manager.getSession()?.did)

        manager.saveGatewaySession("did:plc:bob", "bob-session", "bob.test")
        assertEquals("did:plc:bob", manager.getSession()?.did)
        assertEquals("bob-session", manager.getGatewaySession()?.gatewaySessionId)
        assertNull("saveSession clears legacy tokens", manager.getAccessToken())

        manager.saveOAuthSession("did:plc:carol", "carol.test")
        val oauth = manager.getGatewaySession()
        assertEquals("did:plc:carol", oauth?.did)
        assertEquals("carol.test", oauth?.handle)
        // Matches on-disk semantics: OAuth save rewrites only did + handle.
        assertEquals("bob-session", oauth?.gatewaySessionId)

        manager.setAccountMetadata("did:plc:carol", "carol.test", "https://cdn/c.jpg")
        assertEquals("carol.test" to "https://cdn/c.jpg", manager.getAccountsMetadata()["did:plc:carol"])
        manager.removeAccountMetadata("did:plc:carol")
        assertNull(manager.getAccountsMetadata()["did:plc:carol"])

        // The snapshot must equal what a cold load from disk produces.
        val inMemory = manager.getGatewaySession()
        manager.invalidateCache()
        assertEquals(inMemory, manager.getGatewaySession())
    }

    @Test
    fun `logout clears every token from the snapshot but keeps account metadata`() {
        val manager = countingManager(CountingBacking())
        manager.setAccountMetadata("did:plc:alice", "alice.test", null)
        manager.saveSession("did:plc:alice", "access", "refresh", null, "alice.test", "alice-session")
        assertEquals("alice-session", manager.getGatewaySession()?.gatewaySessionId)

        manager.clearSession()

        assertNull(manager.getSession())
        assertNull(manager.getGatewaySession())
        assertNull(manager.getAccessToken())
        assertNull(manager.getRefreshToken())
        assertFalse(manager.hasLegacyTokenSession())
        assertEquals("alice.test" to null, manager.getAccountsMetadata()["did:plc:alice"])
    }

    @Test
    fun `a failed write drops the snapshot and never serves the unpersisted value`() {
        val backing = CountingBacking()
        val manager = countingManager(backing)
        manager.saveGatewaySession("did:plc:alice", "alice-session", "alice.test")
        assertEquals("did:plc:alice", manager.getSession()?.did)

        backing.failWrites = true
        val saveErr =
            runCatching { manager.saveGatewaySession("did:plc:bob", "bob-session", null) }
                .exceptionOrNull()
        assertTrue(saveErr is EncryptedStoreException)
        val clearErr = runCatching { manager.clearSession() }.exceptionOrNull()
        assertTrue(clearErr is EncryptedStoreException)
        backing.failWrites = false

        val readsBefore = backing.reads.get()
        assertEquals("Disk still holds alice; bob was never persisted", "did:plc:alice", manager.getSession()?.did)
        assertTrue("Snapshot was dropped, so the read went to the store", backing.reads.get() > readsBefore)
    }

    @Test
    fun `a failed cold load is not cached as an empty session`() {
        val backing = CountingBacking()
        val providerCalls = AtomicInteger(0)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var keystoreUp = false
        val store =
            AndroidKeyStoreEncryptedStore(
                storeName = SessionManager.PREFS_FILENAME_V2,
                backing = backing,
                wrappingKeyProvider = {
                    providerCalls.incrementAndGet()
                    if (!keystoreUp) throw IllegalStateException("keystore down")
                    key
                },
            )
        val manager = SessionManager { store }

        val err = runCatching { manager.getSession() }.exceptionOrNull()
        assertTrue(err is EncryptedStoreException)

        keystoreUp = true
        manager.saveGatewaySession("did:plc:alice", "alice-session", null)
        assertEquals("did:plc:alice", manager.getSession()?.did)
    }

    @Test
    fun `concurrent reads never see a mismatched did and session id`() {
        val manager = countingManager(CountingBacking())
        manager.saveGatewaySession("did:plc:a", "session-a", null)
        val pairs = mapOf("did:plc:a" to "session-a", "did:plc:b" to "session-b")
        val stop = AtomicBoolean(false)
        val failures = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(6)
        val readers =
            (1..4).map {
                pool.submit {
                    while (!stop.get()) {
                        val s = manager.getGatewaySession() ?: continue
                        if (pairs[s.did] != s.gatewaySessionId) failures.incrementAndGet()
                    }
                }
            }
        val writer =
            pool.submit {
                repeat(300) { i ->
                    if (i % 3 == 2) {
                        manager.clearSession()
                    } else {
                        val did = if (i % 2 == 0) "did:plc:a" else "did:plc:b"
                        manager.saveGatewaySession(did, pairs.getValue(did), null)
                    }
                }
            }
        writer.get(30, TimeUnit.SECONDS)
        stop.set(true)
        readers.forEach { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals("Readers observed a torn did/session pair", 0, failures.get())
    }
}
