package blue.catbird.crypto

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.mls.MLSStorageGeneration
import blue.catbird.mls.MLSStorageInitializationException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException
import java.util.UUID

/**
 * Keystore storage safety tests.
 *
 * Verifies:
 * 1. Invalid stored key material (truncated, odd-length, non-hex, too-long) in preferences is rejected
 *    with an exception and NOT silently replaced with a newly generated key.
 * 2. Unreadable encrypted preferences do NOT trigger automatic file deletion
 *    (preventing catastrophic key wipe).
 *
 * Uses isolated context and preferences to avoid modifying global application secure prefs.
 * Never performs real account or master-key deletion.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class KeyStoreStorageSafetyTest {

    private lateinit var baseContext: Context
    private val testPrefsToClean = mutableListOf<String>()

    @Before
    fun setUp() {
        baseContext = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        for (prefName in testPrefsToClean) {
            try {
                baseContext.deleteSharedPreferences(prefName)
            } catch (_: Exception) {
                // Ignore cleanup errors
            }
        }
        testPrefsToClean.clear()
    }

    private fun createIsolatedPrefs(prefix: String): SharedPreferences {
        val prefName = "${prefix}_${UUID.randomUUID()}"
        testPrefsToClean.add(prefName)
        val prefs = baseContext.getSharedPreferences(prefName, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        return prefs
    }

    private fun withDatabasePrefs(prefs: SharedPreferences): KeyStoreManager =
        object : KeyStoreManager(baseContext) {
            override fun hasSecurePreferencesFor(kind: String, userDid: String?) = true
            override fun getSecurePreferencesFor(kind: String, userDid: String?) = prefs
        }

    // --- Database Key Safety Tests ---

    @Test
    fun testInvalidStoredDatabaseKeyMaterial_rejectedWithoutReplacement() {
        val syntheticDid = "did:synthetic:test-corrupt-db-key-${UUID.randomUUID()}"
        val isolatedPrefs = createIsolatedPrefs("test_isolated_db_prefs")

        val keyStoreManager = withDatabasePrefs(isolatedPrefs)

        // Initialize key once to discover exact preference key name for this synthetic DID
        keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        val keyName = isolatedPrefs.all.keys.first()

        // Overwrite key entry with corrupted / truncated key material (only 16 hex chars = 8 bytes instead of 32 bytes)
        val corruptedKeyHex = "deadbeef01020304"
        isolatedPrefs.edit().putString(keyName, corruptedKeyHex).commit()

        // Contract: Invalid key material MUST be rejected with an exception and MUST NOT be silently replaced
        assertThrows(
            "Invalid database key material must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        }

        assertEquals(
            "Corrupted key material must remain untouched in preferences and not replaced with a fresh key",
            corruptedKeyHex,
            isolatedPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testStoredDatabaseKey_oddLengthHex_rejectedWithoutOverwrite() {
        val syntheticDid = "did:synthetic:test-odd-hex-db-key-${UUID.randomUUID()}"
        val isolatedPrefs = createIsolatedPrefs("test_isolated_db_prefs")

        val keyStoreManager = withDatabasePrefs(isolatedPrefs)

        keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        val keyName = isolatedPrefs.all.keys.first()

        // 63 hex chars (odd length, cannot decode into whole bytes)
        val oddLengthHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcde"
        isolatedPrefs.edit().putString(keyName, oddLengthHex).commit()

        assertThrows(
            "Odd-length hex database key must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        }

        assertEquals(
            "Odd-length hex key must remain in preferences without being overwritten",
            oddLengthHex,
            isolatedPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testStoredDatabaseKey_nonHexCharacters_rejectedWithoutOverwrite() {
        val syntheticDid = "did:synthetic:test-non-hex-db-key-${UUID.randomUUID()}"
        val isolatedPrefs = createIsolatedPrefs("test_isolated_db_prefs")

        val keyStoreManager = withDatabasePrefs(isolatedPrefs)

        keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        val keyName = isolatedPrefs.all.keys.first()

        // 64 characters (correct byte count if valid), but containing non-hex characters
        val nonHexKey = "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
        isolatedPrefs.edit().putString(keyName, nonHexKey).commit()

        assertThrows(
            "Database key with non-hex characters must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        }

        assertEquals(
            "Non-hex key must remain in preferences without being overwritten",
            nonHexKey,
            isolatedPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testStoredDatabaseKey_wrongLengthTooLong_rejectedWithoutOverwrite() {
        val syntheticDid = "did:synthetic:test-too-long-db-key-${UUID.randomUUID()}"
        val isolatedPrefs = createIsolatedPrefs("test_isolated_db_prefs")

        val keyStoreManager = withDatabasePrefs(isolatedPrefs)

        keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        val keyName = isolatedPrefs.all.keys.first()

        // 96 hex chars = 48 bytes (wrong length: must be exactly 32 bytes = 64 hex chars)
        val tooLongHex = "01".repeat(48)
        isolatedPrefs.edit().putString(keyName, tooLongHex).commit()

        assertThrows(
            "Too-long hex database key must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        }

        assertEquals(
            "Too-long hex key must remain in preferences without being overwritten",
            tooLongHex,
            isolatedPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testAbsentDatabaseKey_generatesOnlyWhenAbsent_returnsConsistentKey() {
        val syntheticDid = "did:synthetic:test-absent-db-key-${UUID.randomUUID()}"
        val isolatedPrefs = createIsolatedPrefs("test_isolated_db_prefs")

        val keyStoreManager = withDatabasePrefs(isolatedPrefs)

        assertTrue("Preferences must initially be empty", isolatedPrefs.all.isEmpty())
        val generatedKey = keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        assertEquals("Generated key must be 32 bytes", 32, generatedKey.size)
        assertEquals("Preferences must now have 1 entry", 1, isolatedPrefs.all.size)

        val retrievedKey = keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        assertArrayEquals("Subsequent call must return identical key without re-generation", generatedKey, retrievedKey)
    }

    // --- Content Root Key Safety Tests ---

    @Test
    fun testInvalidStoredContentRootKeyMaterial_rejectedWithoutReplacement() {
        val syntheticDid = "did:synthetic:test-corrupt-content-key-${UUID.randomUUID()}"
        val isolatedContentPrefs = createIsolatedPrefs("test_isolated_content_prefs")

        val keyStoreManager = object : KeyStoreManager(baseContext) {
            override fun openContentRootPrefs(userDid: String): SharedPreferences = isolatedContentPrefs
        }

        // Initialize content key once to discover exact preference key name
        keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        val keyName = isolatedContentPrefs.all.keys.first()

        // Overwrite with wrong-length key string (16 hex chars = 8 bytes instead of 32 bytes)
        val corruptedContentHex = "deadbeef01020304"
        isolatedContentPrefs.edit().putString(keyName, corruptedContentHex).commit()

        // Contract: Invalid content root key must throw and must NOT be silently replaced
        assertThrows(
            "Invalid content root key material must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        }

        assertEquals(
            "Corrupted content root key material must not be replaced with a fresh key",
            corruptedContentHex,
            isolatedContentPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testStoredContentRootKey_oddLengthHex_rejectedWithoutOverwrite() {
        val syntheticDid = "did:synthetic:test-odd-hex-content-key-${UUID.randomUUID()}"
        val isolatedContentPrefs = createIsolatedPrefs("test_isolated_content_prefs")

        val keyStoreManager = object : KeyStoreManager(baseContext) {
            override fun openContentRootPrefs(userDid: String): SharedPreferences = isolatedContentPrefs
        }

        keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        val keyName = isolatedContentPrefs.all.keys.first()

        // 63 hex chars (odd length)
        val oddLengthHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcde"
        isolatedContentPrefs.edit().putString(keyName, oddLengthHex).commit()

        assertThrows(
            "Odd-length hex content root key must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        }

        assertEquals(
            "Odd-length hex content root key must remain in preferences without being overwritten",
            oddLengthHex,
            isolatedContentPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testStoredContentRootKey_nonHexCharacters_rejectedWithoutOverwrite() {
        val syntheticDid = "did:synthetic:test-non-hex-content-key-${UUID.randomUUID()}"
        val isolatedContentPrefs = createIsolatedPrefs("test_isolated_content_prefs")

        val keyStoreManager = object : KeyStoreManager(baseContext) {
            override fun openContentRootPrefs(userDid: String): SharedPreferences = isolatedContentPrefs
        }

        keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        val keyName = isolatedContentPrefs.all.keys.first()

        // 64 characters with non-hex content
        val nonHexKey = "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
        isolatedContentPrefs.edit().putString(keyName, nonHexKey).commit()

        assertThrows(
            "Content root key with non-hex characters must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        }

        assertEquals(
            "Non-hex content root key must remain in preferences without being overwritten",
            nonHexKey,
            isolatedContentPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testStoredContentRootKey_wrongLengthTooLong_rejectedWithoutOverwrite() {
        val syntheticDid = "did:synthetic:test-too-long-content-key-${UUID.randomUUID()}"
        val isolatedContentPrefs = createIsolatedPrefs("test_isolated_content_prefs")

        val keyStoreManager = object : KeyStoreManager(baseContext) {
            override fun openContentRootPrefs(userDid: String): SharedPreferences = isolatedContentPrefs
        }

        keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        val keyName = isolatedContentPrefs.all.keys.first()

        // 96 hex chars = 48 bytes (must be exactly 32 bytes = 64 hex chars)
        val tooLongHex = "01".repeat(48)
        isolatedContentPrefs.edit().putString(keyName, tooLongHex).commit()

        assertThrows(
            "Too-long hex content root key must throw an exception on retrieval",
            MLSStorageInitializationException.UnreadableState::class.java
        ) {
            keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        }

        assertEquals(
            "Too-long hex content root key must remain in preferences without being overwritten",
            tooLongHex,
            isolatedContentPrefs.getString(keyName, null)
        )
    }

    @Test
    fun testAbsentContentRootKey_generatesOnlyWhenAbsent_returnsConsistentKey() {
        val syntheticDid = "did:synthetic:test-absent-content-key-${UUID.randomUUID()}"
        val isolatedContentPrefs = createIsolatedPrefs("test_isolated_content_prefs")

        val keyStoreManager = object : KeyStoreManager(baseContext) {
            override fun openContentRootPrefs(userDid: String): SharedPreferences = isolatedContentPrefs
        }

        assertTrue("Preferences must initially be empty", isolatedContentPrefs.all.isEmpty())
        val generatedKey = keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        assertEquals("Generated content root key must be 32 bytes", 32, generatedKey.size)
        assertEquals("Preferences must now have 1 entry", 1, isolatedContentPrefs.all.size)

        val retrievedKey = keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        assertArrayEquals("Subsequent call must return identical key without re-generation", generatedKey, retrievedKey)
    }

    // --- Unreadable Preferences Safety Tests ---

    @Test
    fun testUnreadableSecurePreferences_notAutoDeleted() {
        val syntheticDid = "did:synthetic:test-unreadable-prefs-${UUID.randomUUID()}"
        val deletedPrefs = mutableListOf<String>()

        val isolatedContext = object : ContextWrapper(baseContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                if (name == MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_RUST_STATE, syntheticDid)) {
                    throw GeneralSecurityException("Simulated corrupted keyset or unreadable encrypted preferences")
                }
                return super.getSharedPreferences("isolated_test_$name", mode)
            }

            override fun deleteSharedPreferences(name: String): Boolean {
                deletedPrefs.add(name)
                return super.deleteSharedPreferences("isolated_test_$name")
            }
        }

        var attemptedOpen = false
        val keyStoreManager = object : KeyStoreManager(isolatedContext) {
            override fun hasSecurePreferencesFor(kind: String, userDid: String?) = true
            override fun getSecurePreferencesFor(kind: String, userDid: String?): SharedPreferences {
                attemptedOpen = true
                return super.getSecurePreferencesFor(kind, userDid)
            }
        }

        // When secure preferences are unreadable, the failure must be thrown/propagated,
        // and deleteSharedPreferences must NOT be invoked (no auto-wipe of secure prefs file).
        assertThrows(
            "Unreadable secure preferences must throw an error",
            Exception::class.java
        ) {
            keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        }

        assertTrue("The encrypted preferences open must actually be attempted", attemptedOpen)
        assertTrue(
            "Secure preferences file must not be auto-deleted when unreadable (deletedPrefs was $deletedPrefs)",
            deletedPrefs.isEmpty()
        )
    }

    @Test
    fun testUnreadableContentRootPrefs_notAutoDeleted() {
        val syntheticDid = "did:synthetic:test-unreadable-content-prefs-${UUID.randomUUID()}"
        val deletedPrefs = mutableListOf<String>()

        val isolatedContext = object : ContextWrapper(baseContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                if (name == MLSStorageGeneration.contentRootPrefsName(syntheticDid)) {
                    throw GeneralSecurityException("Simulated unreadable content root preferences")
                }
                return super.getSharedPreferences("isolated_test_$name", mode)
            }

            override fun deleteSharedPreferences(name: String): Boolean {
                deletedPrefs.add(name)
                return super.deleteSharedPreferences("isolated_test_$name")
            }
        }

        var attemptedOpen = false
        val keyStoreManager = object : KeyStoreManager(isolatedContext) {
            override fun openContentRootPrefs(userDid: String): SharedPreferences {
                attemptedOpen = true
                return super.openContentRootPrefs(userDid)
            }
        }

        // When content root preferences are unreadable, failure must throw and file must NOT be auto-deleted
        assertThrows(
            "Unreadable content root preferences must throw an error",
            Exception::class.java
        ) {
            keyStoreManager.getOrCreateContentRootKey(syntheticDid)
        }

        assertTrue("The encrypted content-root preferences open must actually be attempted", attemptedOpen)
        assertTrue(
            "Content root preferences file must not be auto-deleted when unreadable (deletedPrefs was $deletedPrefs)",
            deletedPrefs.isEmpty()
        )
    }
}
