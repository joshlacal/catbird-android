package blue.catbird.data.auth

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class AndroidKeyStoreEncryptedStoreTest {
    private fun testAes256Key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `encrypts keys and values with randomized IVs and per-entry AAD`() {
        val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
        val key = testAes256Key()
        val store =
            AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                storeName = "test_auth_store",
                wrappingKey = key,
                backing = backing,
            )

        store.putString("session_did:plc:alice", "gw-secret-uuid-1")
        val rawFirst = backing.rawEntriesSnapshot().values.single()
        assertFalse(backing.rawEntriesSnapshot().keys.any { it.contains("alice") })
        assertFalse(rawFirst.contains("gw-secret-uuid-1"))

        // Re-writing the exact same value produces a distinct ciphertext (randomized GCM IV)
        store.putString("session_did:plc:alice", "gw-secret-uuid-1")
        val rawSecond = backing.rawEntriesSnapshot().values.single()
        assertNotEquals("Randomized GCM IV must produce distinct ciphertexts", rawFirst, rawSecond)
        assertEquals("gw-secret-uuid-1", store.getString("session_did:plc:alice"))

        // Tampering with ciphertext fails GCM authentication (fail closed)
        val storageKey = backing.rawEntriesSnapshot().keys.single()
        val rawBytes = Base64.getDecoder().decode(rawSecond)
        rawBytes[rawBytes.size - 1] = (rawBytes[rawBytes.size - 1].toInt() xor 0xFF).toByte()
        backing.putString(storageKey, Base64.getEncoder().encodeToString(rawBytes))
        assertTrue(
            runCatching { store.getString("session_did:plc:alice") }.exceptionOrNull() is EncryptedStoreException,
        )

        // Copying valid ciphertext from key A to key B fails AAD verification
        store.putString("session_did:plc:alice", "gw-secret-uuid-1")
        val validAliceCiphertext =
            backing.getString(
                "${AndroidKeyStoreEncryptedStore.ENTRY_PREFIX}${AndroidKeyStoreEncryptedStore.hashKey("session_did:plc:alice")}",
            )!!
        val bobStorageKey = "${AndroidKeyStoreEncryptedStore.ENTRY_PREFIX}${AndroidKeyStoreEncryptedStore.hashKey("session_did:plc:bob")}"
        backing.putString(bobStorageKey, validAliceCiphertext)
        assertTrue(
            "Cross-key ciphertext copy must fail per-entry AAD check",
            runCatching { store.getString("session_did:plc:bob") }.exceptionOrNull() is EncryptedStoreException,
        )

        // Opening the same backing store with a different Keystore key fails closed
        val wrongKeyStore =
            AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                storeName = "test_auth_store",
                wrappingKey = testAes256Key(),
                backing = backing,
            )
        assertTrue(
            runCatching { wrongKeyStore.getString("session_did:plc:alice") }.exceptionOrNull() is EncryptedStoreException,
        )
    }

    @Test
    fun `AndroidGatewaySessionStore one-shot upgrade migrates current_did and per-DID sessions and deletes legacy file`() =
        runTest {
            val key = testAes256Key()
            val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
            var legacyExists = true
            var legacyReadCount = 0
            var legacyDeleted = false
            val legacyData =
                mapOf(
                    "current_did" to "did:plc:alice",
                    "session_did:plc:alice" to "sess-alice-123",
                    "session_did:plc:bob" to "sess-bob-456",
                )

            val migrator =
                AndroidKeyStoreEncryptedStore.LegacyMigrationSpec(
                    legacyFileName = AndroidGatewaySessionStore.LEGACY_PREFS_FILE,
                    legacyExists = { legacyExists },
                    readLegacyEntries = {
                        legacyReadCount += 1
                        legacyData
                    },
                    deleteLegacyFile = {
                        legacyDeleted = true
                        legacyExists = false
                    },
                )
            val encryptedStore =
                AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                    storeName = AndroidGatewaySessionStore.PREFS_FILE_V2,
                    wrappingKey = key,
                    backing = backing,
                    legacyMigrator = migrator,
                )
            val gatewayStore = AndroidGatewaySessionStore { encryptedStore }

            // First access triggers one-shot migration
            assertEquals("did:plc:alice", gatewayStore.getCurrentDid())
            assertEquals("sess-alice-123", gatewayStore.getSession("did:plc:alice"))
            assertEquals("sess-bob-456", gatewayStore.getSession("did:plc:bob"))
            assertEquals("sess-alice-123", gatewayStore.peekSession(null))
            assertEquals("sess-bob-456", gatewayStore.peekSession("did:plc:bob"))
            assertEquals(setOf("did:plc:alice", "did:plc:bob"), gatewayStore.getAllDids().toSet())
            assertEquals(1, legacyReadCount)
            assertTrue("Legacy file must be deleted after migration commits", legacyDeleted)
            assertEquals(
                AndroidKeyStoreEncryptedStore.MIGRATION_DONE_VALUE,
                backing.getString(AndroidKeyStoreEncryptedStore.MIGRATION_DONE_KEY),
            )

            // New instance on same backing does NOT re-read legacy store (migration marker committed)
            val restartedStore =
                AndroidGatewaySessionStore {
                    AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                        storeName = AndroidGatewaySessionStore.PREFS_FILE_V2,
                        wrappingKey = key,
                        backing = backing,
                        legacyMigrator = migrator,
                    )
                }
            assertEquals("did:plc:alice", restartedStore.getCurrentDid())
            assertEquals("sess-bob-456", restartedStore.getSession("did:plc:bob"))
            assertEquals(1, legacyReadCount)

            // Delete session and clear current_did preserve isolation
            restartedStore.deleteSession("did:plc:bob")
            assertNull(restartedStore.getSession("did:plc:bob"))
            assertEquals(listOf("did:plc:alice"), restartedStore.getAllDids())
            restartedStore.setCurrentDid(null)
            assertNull(restartedStore.getCurrentDid())
            assertNull(restartedStore.peekSession(null))
        }

    @Test
    fun `SessionManager one-shot upgrade migrates session and accounts_v2 metadata`() {
        val key = testAes256Key()
        val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
        var legacyDeleted = false
        val legacyEntries =
            mapOf(
                "user_did" to "did:plc:alice",
                "gateway_session_id" to "gw-alice-999",
                "handle" to "alice.bsky.social",
                "accounts_v2" to
                    """[{"did":"did:plc:alice","handle":"alice.bsky.social","avatarUrl":"https://cdn/a.jpg"},""" +
                    """{"did":"did:plc:bob","handle":"bob.bsky.social"}]""",
            )

        val migrator =
            AndroidKeyStoreEncryptedStore.LegacyMigrationSpec(
                legacyFileName = SessionManager.LEGACY_PREFS_FILENAME,
                legacyExists = { !legacyDeleted },
                readLegacyEntries = { legacyEntries },
                deleteLegacyFile = { legacyDeleted = true },
            )
        val sessionManager =
            SessionManager {
                AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                    storeName = SessionManager.PREFS_FILENAME_V2,
                    wrappingKey = key,
                    backing = backing,
                    legacyMigrator = migrator,
                )
            }

        val gw = sessionManager.getGatewaySession()
        assertEquals("did:plc:alice", gw?.did)
        assertEquals("gw-alice-999", gw?.gatewaySessionId)
        assertEquals("alice.bsky.social", gw?.handle)
        assertEquals("alice.bsky.social" to "https://cdn/a.jpg", sessionManager.getAccountsMetadata()["did:plc:alice"])
        assertEquals("bob.bsky.social" to null, sessionManager.getAccountsMetadata()["did:plc:bob"])
        assertTrue(legacyDeleted)
    }

    @Test
    fun `Keystore failure during migration fails closed without deleting legacy file or writing plaintext`() {
        val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
        var legacyDeleted = false
        val migrator =
            AndroidKeyStoreEncryptedStore.LegacyMigrationSpec(
                legacyFileName = AndroidGatewaySessionStore.LEGACY_PREFS_FILE,
                legacyExists = { true },
                readLegacyEntries = { mapOf("current_did" to "did:plc:alice") },
                deleteLegacyFile = { legacyDeleted = true },
            )
        val failingStore =
            AndroidKeyStoreEncryptedStore(
                storeName = AndroidGatewaySessionStore.PREFS_FILE_V2,
                backing = backing,
                wrappingKeyProvider = { throw GeneralSecurityException("Hardware Keystore locked") },
                legacyMigrator = migrator,
            )

        val err = runCatching { failingStore.getString("current_did") }.exceptionOrNull()
        assertTrue(err is EncryptedStoreException)
        assertFalse("Legacy file must NOT be deleted when new Keystore is unavailable", legacyDeleted)
        assertTrue("Nothing may be written to backing store on Keystore error", backing.rawEntriesSnapshot().isEmpty())
    }

    @Test
    fun `corrupted legacy EncryptedSharedPreferences wipes unreadable legacy file and allows clean sign-in`() {
        val key = testAes256Key()
        val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
        var legacyDeleted = false
        val migrator =
            AndroidKeyStoreEncryptedStore.LegacyMigrationSpec(
                legacyFileName = SessionManager.LEGACY_PREFS_FILENAME,
                legacyExists = { !legacyDeleted },
                readLegacyEntries = { throw GeneralSecurityException("Corrupt legacy Tink keyset") },
                deleteLegacyFile = { legacyDeleted = true },
            )
        val store =
            AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                storeName = SessionManager.PREFS_FILENAME_V2,
                wrappingKey = key,
                backing = backing,
                legacyMigrator = migrator,
            )

        // First read recovers cleanly to null, deletes corrupted legacy file, and records migration done
        assertNull(store.getString("user_did"))
        assertTrue(legacyDeleted)
        assertEquals(
            AndroidKeyStoreEncryptedStore.MIGRATION_DONE_VALUE,
            backing.getString(AndroidKeyStoreEncryptedStore.MIGRATION_DONE_KEY),
        )

        // Subsequent sign-in persists cleanly under direct Android Keystore AES-GCM
        store.putString("user_did", "did:plc:fresh")
        assertEquals("did:plc:fresh", store.getString("user_did"))
    }

    @Test
    fun `legacy plaintext fallback throwing IllegalArgumentException or SecurityException wipes legacy file and recovers`() {
        for (err in listOf(
            IllegalArgumentException("bad base-64"),
            SecurityException("unreadable legacy keyset"),
        )) {
            val key = testAes256Key()
            val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
            var legacyDeleted = false
            val migrator =
                AndroidKeyStoreEncryptedStore.LegacyMigrationSpec(
                    legacyFileName = SessionManager.LEGACY_PREFS_FILENAME,
                    legacyExists = { !legacyDeleted },
                    readLegacyEntries = { throw err },
                    deleteLegacyFile = { legacyDeleted = true },
                )
            val store =
                AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                    storeName = SessionManager.PREFS_FILENAME_V2,
                    wrappingKey = key,
                    backing = backing,
                    legacyMigrator = migrator,
                )

            assertNull("Legacy error ${err::class.simpleName} must recover cleanly to null", store.getString("user_did"))
            assertTrue("Legacy file must be deleted on ${err::class.simpleName}", legacyDeleted)
            assertEquals(
                AndroidKeyStoreEncryptedStore.MIGRATION_DONE_VALUE,
                backing.getString(AndroidKeyStoreEncryptedStore.MIGRATION_DONE_KEY),
            )

            store.putString("user_did", "did:plc:recovered")
            assertEquals("did:plc:recovered", store.getString("user_did"))
        }
    }

    @Test
    fun `leftover legacy file after prior completed migration is deleted opportunistically without re-reading`() {
        val key = testAes256Key()
        val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
        backing.putString(
            AndroidKeyStoreEncryptedStore.MIGRATION_DONE_KEY,
            AndroidKeyStoreEncryptedStore.MIGRATION_DONE_VALUE,
        )
        var legacyExists = true
        var legacyReadCount = 0
        var legacyDeleted = false
        val migrator =
            AndroidKeyStoreEncryptedStore.LegacyMigrationSpec(
                legacyFileName = AndroidGatewaySessionStore.LEGACY_PREFS_FILE,
                legacyExists = { legacyExists },
                readLegacyEntries = {
                    legacyReadCount += 1
                    mapOf("current_did" to "should-not-read")
                },
                deleteLegacyFile = {
                    legacyDeleted = true
                    legacyExists = false
                },
            )
        val store =
            AndroidKeyStoreEncryptedStore.inMemoryForTesting(
                storeName = AndroidGatewaySessionStore.PREFS_FILE_V2,
                wrappingKey = key,
                backing = backing,
                legacyMigrator = migrator,
            )

        assertNull(store.getString("current_did"))
        assertEquals("Completed migration must never re-read legacy file", 0, legacyReadCount)
        assertTrue("Leftover legacy file must be opportunistically deleted", legacyDeleted)
    }

    // -- Cached wrapping key (Stitch insight 3773cf44) --------------------------------

    /**
     * Stands in for an Android Keystore key handle that can go stale. When [invalid] is
     * set, the JCE rejects it at Cipher.init with InvalidKeyException, which is what a
     * KeyPermanentlyInvalidatedException (an InvalidKeyException subclass) looks like.
     */
    private class RevocableKey(
        private val delegate: SecretKey,
    ) : SecretKey {
        @Volatile
        var invalid = false

        override fun getAlgorithm(): String = if (invalid) "DES" else delegate.algorithm

        override fun getFormat(): String = delegate.format

        override fun getEncoded(): ByteArray? = if (invalid) null else delegate.encoded
    }

    @Test
    fun `wrapping key is resolved once across repeated reads and writes`() {
        val key = testAes256Key()
        var providerCalls = 0
        val store =
            AndroidKeyStoreEncryptedStore(
                storeName = "test_auth_store",
                backing = AndroidKeyStoreEncryptedStore.InMemoryBacking(),
                wrappingKeyProvider = {
                    providerCalls++
                    key
                },
            )
        repeat(20) { i ->
            store.putString("k$i", "v$i")
            assertEquals("v$i", store.getString("k$i"))
        }
        store.putStrings(mapOf("a" to "1", "b" to null))
        store.allKeys()
        assertEquals(1, providerCalls)
    }

    @Test
    fun `invalidated cached key is dropped and reloaded once, then the read succeeds`() {
        val raw = testAes256Key()
        val stale = RevocableKey(raw)
        val handles = ArrayDeque(listOf<SecretKey>(stale, raw))
        var providerCalls = 0
        val store =
            AndroidKeyStoreEncryptedStore(
                storeName = "test_auth_store",
                backing = AndroidKeyStoreEncryptedStore.InMemoryBacking(),
                wrappingKeyProvider = {
                    providerCalls++
                    handles.removeFirst()
                },
            )
        store.putString("did", "did:plc:alice")
        assertEquals(1, providerCalls)

        stale.invalid = true
        assertEquals("did:plc:alice", store.getString("did"))
        assertEquals("Exactly one reload after the key error", 2, providerCalls)

        store.putString("did", "did:plc:bob")
        assertEquals("did:plc:bob", store.getString("did"))
        assertEquals("Reloaded key is cached again", 2, providerCalls)
    }

    @Test
    fun `a key that stays invalid after one reload surfaces EncryptedStoreException`() {
        val raw = testAes256Key()
        val first = RevocableKey(raw)
        val reloaded = RevocableKey(raw).apply { invalid = true }
        val handles = ArrayDeque(listOf<SecretKey>(first, reloaded, raw))
        var providerCalls = 0
        val store =
            AndroidKeyStoreEncryptedStore(
                storeName = "test_auth_store",
                backing = AndroidKeyStoreEncryptedStore.InMemoryBacking(),
                wrappingKeyProvider = {
                    providerCalls++
                    handles.removeFirst()
                },
            )
        store.putString("did", "did:plc:alice")
        first.invalid = true

        val err = runCatching { store.getString("did") }.exceptionOrNull()
        assertTrue("Expected EncryptedStoreException, got $err", err is EncryptedStoreException)
        assertEquals("One retry only", 2, providerCalls)

        // The bad handle is not kept: the next call reloads and recovers.
        assertEquals("did:plc:alice", store.getString("did"))
        assertEquals(3, providerCalls)
    }

    @Test
    fun `tampered ciphertext is not retried as a key error`() {
        val backing = AndroidKeyStoreEncryptedStore.InMemoryBacking()
        val key = testAes256Key()
        var providerCalls = 0
        val store =
            AndroidKeyStoreEncryptedStore(
                storeName = "test_auth_store",
                backing = backing,
                wrappingKeyProvider = {
                    providerCalls++
                    key
                },
            )
        store.putString("did", "did:plc:alice")
        val (storageKey, value) = backing.rawEntriesSnapshot().entries.single { it.key.startsWith("e:") }
        val bytes = Base64.getDecoder().decode(value)
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x01).toByte()
        backing.putString(storageKey, Base64.getEncoder().encodeToString(bytes))

        val err = runCatching { store.getString("did") }.exceptionOrNull()
        assertTrue(err is EncryptedStoreException)
        assertEquals("Tamper must not trigger a key reload", 1, providerCalls)
    }
}
