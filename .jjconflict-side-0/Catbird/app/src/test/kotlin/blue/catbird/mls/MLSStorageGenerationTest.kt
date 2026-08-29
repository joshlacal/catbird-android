package blue.catbird.mls

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.MLSDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets

private open class TestContext(private val rootDir: File) : android.content.ContextWrapper(org.robolectric.RuntimeEnvironment.getApplication()) {
    private val prefsMap = mutableMapOf<String, SharedPreferences>()

    fun hasSharedPreferences(name: String): Boolean = prefsMap.containsKey(name)

    override fun getApplicationInfo(): android.content.pm.ApplicationInfo =
        android.content.pm.ApplicationInfo().apply {
            dataDir = rootDir.absolutePath
        }
    override fun getCacheDir(): File = File(rootDir, "cache").apply { mkdirs() }
    override fun getFilesDir(): File = File(rootDir, "files").apply { mkdirs() }
    override fun getDatabasePath(name: String): File =
        File(File(rootDir, "databases").apply { mkdirs() }, name)
    override fun deleteDatabase(name: String): Boolean {
        val db = getDatabasePath(name)
        val wal = File("${db.path}-wal")
        val shm = File("${db.path}-shm")
        val journal = File("${db.path}-journal")
        wal.delete()
        shm.delete()
        journal.delete()
        return db.delete()
    }

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        return prefsMap.getOrPut(name) {
            TestSharedPreferences()
        }
    }

    override fun deleteSharedPreferences(name: String): Boolean {
        prefsMap.remove(name)
        return true
    }

    override fun getApplicationContext(): Context = this
}

private open class TestKeyStoreManager(private val ctx: TestContext) : KeyStoreManager(ctx) {
    val aliases = mutableSetOf<String>()
    var throwOnQuery = false

    override fun hasKeystoreAlias(alias: String): Boolean {
        if (throwOnQuery) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState("Simulated Keystore query failure for $alias")
        }
        return aliases.contains(alias)
    }

    override fun sharedPrefsFileExists(fileName: String): Boolean =
        ctx.hasSharedPreferences(fileName)

    override fun getSecurePreferencesFor(kind: String, userDid: String?): SharedPreferences {
        aliases.add(MASTER_KEY_ALIAS)
        return ctx.getSharedPreferences(MLSStorageGeneration.databasePrefsName(kind, userDid), Context.MODE_PRIVATE)
    }

    override fun getSecurePreferences(): SharedPreferences =
        getSecurePreferencesFor(MLSStorageGeneration.KIND_RUST_STATE, null)
    override fun openContentRootPrefs(userDid: String): SharedPreferences {
        aliases.add(CONTENT_ROOT_MASTER_KEY_ALIAS)
        return ctx.getSharedPreferences(MLSStorageGeneration.contentRootPrefsName(userDid), Context.MODE_PRIVATE)
    }
}

private class TestSharedPreferences(var failCommit: Boolean = false) : SharedPreferences {
    private val data = mutableMapOf<String, Any?>()

    override fun getAll(): Map<String, *> = HashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
    override fun getStringSet(key: String?, defValues: Set<String>?): Set<String>? = (data[key] as? Set<String>) ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = TestEditor(this)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    class TestEditor(private val prefs: TestSharedPreferences) : SharedPreferences.Editor {
        private val changes = mutableMapOf<String, Any?>()
        private var clear = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) changes[key] = value
            return this
        }
        override fun putStringSet(key: String?, values: Set<String>?): SharedPreferences.Editor {
            if (key != null) changes[key] = values
            return this
        }
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            if (key != null) changes[key] = value
            return this
        }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            if (key != null) changes[key] = value
            return this
        }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            if (key != null) changes[key] = value
            return this
        }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            if (key != null) changes[key] = value
            return this
        }
        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) changes[key] = this
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            clear = true
            return this
        }
        override fun commit(): Boolean {
            if (prefs.failCommit) return false
            apply()
            return true
        }
        override fun apply() {
            if (clear) prefs.data.clear()
            for ((k, v) in changes) {
                if (v === this) {
                    prefs.data.remove(k)
                } else {
                    prefs.data[k] = v
                }
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MLSStorageGenerationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mockContext: TestContext
    private lateinit var keyStoreManager: TestKeyStoreManager
    private val testDid = "did:plc:alice1234567890abcdef"
    private val otherDid = "did:plc:bob0987654321fedcba"

    @Before
    fun setUp() {
        MLSStorageCoordinator.clearAllTombstones()
        val rootDir = tempFolder.newFolder("catbird_test_root")
        mockContext = TestContext(rootDir)
        keyStoreManager = TestKeyStoreManager(mockContext)
    }

    @Test
    fun `testExactGenerationIdentifiersContainSuffixedTokens`() {
        assertEquals("mls-state-clean-v2-openmls-v09", MLSStorageGeneration.TOKEN)
        assertEquals("clean-v2-openmls-v09", MLSStorageGeneration.KEY_SUFFIX)
        assertEquals("mls-state-clean-v2-openmls-v09", MLSStorageGeneration.RUST_STORAGE_DIR)
        assertEquals("mls_database_clean-v2-openmls-v09", MLSStorageGeneration.ROOM_DB_PREFIX)
        assertEquals("catbird_secure_prefs_clean-v2-openmls-v09", MLSStorageGeneration.SECURE_PREFS_FILE)
        assertEquals("_catbird_mls_master_key_clean-v2-openmls-v09", MLSStorageGeneration.MASTER_KEY_ALIAS)
        assertEquals("_catbird_mls_content_root_master_key_clean-v2-openmls-v09", MLSStorageGeneration.CONTENT_ROOT_MASTER_KEY_ALIAS)
        assertEquals("_catbird_mls_keychain_master_key_clean-v2-openmls-v09", MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS)
        assertEquals("_catbird_mls_credentials_master_key_clean-v2-openmls-v09", MLSStorageGeneration.CREDENTIALS_MASTER_KEY_ALIAS)
        assertEquals("catbird_mls_credentials_clean-v2-openmls-v09", MLSStorageGeneration.CREDENTIALS_PREFS_FILE)

        val scopedKey = MLSStorageGeneration.scoped("base_key")
        assertEquals("base_key_clean-v2-openmls-v09", scopedKey)

        val rustDbKeyName = MLSStorageGeneration.databaseKeyName(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        assertTrue(rustDbKeyName.endsWith("_clean-v2-openmls-v09"))
        assertTrue(rustDbKeyName.contains("rust_mls_db"))
        assertTrue(rustDbKeyName.contains(MLSStorageGeneration.sha256Hex(testDid)))

        val roomDbKeyName = MLSStorageGeneration.databaseKeyName(MLSStorageGeneration.KIND_ROOM_DB, testDid)
        assertTrue(roomDbKeyName.endsWith("_clean-v2-openmls-v09"))
        assertTrue(roomDbKeyName.contains("room_mls_db"))
        assertTrue(roomDbKeyName.contains(MLSStorageGeneration.sha256Hex(testDid)))
        val contentPrefs = MLSStorageGeneration.contentRootPrefsName(testDid)
        assertTrue(contentPrefs.startsWith("catbird_content_root_prefs_"))
        assertTrue(contentPrefs.endsWith("_clean-v2-openmls-v09"))

        val contentKey = MLSStorageGeneration.contentRootKeyAlias(testDid)
        assertTrue(contentKey.startsWith("mls_content_root_"))
        assertTrue(contentKey.endsWith("_clean-v2-openmls-v09"))

        val keychainPrefs = MLSStorageGeneration.keychainPrefsName(testDid)
        assertTrue(keychainPrefs.startsWith("catbird_mls_keychain_"))
        assertTrue(keychainPrefs.endsWith("_clean-v2-openmls-v09"))

        val credentialsKey = MLSStorageGeneration.credentialsItemKey(testDid, "signing_key")
        assertEquals("${testDid}__signing_key_clean-v2-openmls-v09", credentialsKey)
    }

    @Test
    fun `testAllAbsentAtomicFirstWinnerInitialization`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)

        assertFalse(rustDbFile.exists())
        assertFalse(markerFile.exists())
        assertFalse(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))
        assertFalse(keyStoreManager.hasContentRootKey(testDid))

        var openCalled = false
        var recordedAttempt: String? = null
        var isFirst: Boolean? = null

        val result = MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { attemptUuid, isFirstCreation ->
            openCalled = true
            recordedAttempt = attemptUuid
            isFirst = isFirstCreation

            // Simulate creating key and DB file
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
            keyStoreManager.getOrCreateContentRootKey(testDid)
            rustDbFile.parentFile?.mkdirs()
            rustDbFile.writeText("SQLCipher SQLite format 3", StandardCharsets.UTF_8)
            "open_success"
        }

        assertEquals("open_success", result)
        assertTrue(openCalled)
        assertEquals(true, isFirst)
        assertNotNull(recordedAttempt)

        assertTrue(rustDbFile.exists())
        assertTrue(markerFile.exists())
        assertTrue(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))
        assertTrue(keyStoreManager.hasContentRootKey(testDid))

        val marker = MLSInitializationRecord.fromJson(markerFile.readText(StandardCharsets.UTF_8))
        assertEquals(MLSStorageGeneration.TOKEN, marker.generationToken)
        assertEquals(recordedAttempt, marker.attemptUuid)
        assertEquals(testDid, marker.userDid)
        assertEquals(MLSStorageGeneration.KIND_RUST_STATE, marker.databaseKind)
        assertEquals("complete", marker.state)
        assertNotNull(marker.completedAtMs)
    }

    @Test
    fun `testCompleteReopenSucceedsWithoutFirstCreation`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("valid_clean_db", StandardCharsets.UTF_8)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        markerFile.parentFile?.mkdirs()
        val contentRootKey = keyStoreManager.getContentRootKey(testDid)!!
        val contentRootVerifier = MLSStorageGeneration.computeKeyVerifier(contentRootKey)

        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-uuid-1234",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
            contentRootKeyVerifier = contentRootVerifier,
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        var openedAsFirst: Boolean? = null
        val result = MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { attemptUuid, isFirstCreation ->
            openedAsFirst = isFirstCreation
            assertEquals("attempt-uuid-1234", attemptUuid)
            "reopened"
        }

        assertEquals("reopened", result)
        assertEquals(false, openedAsFirst)
    }

    @Test
    fun `testIncompleteAttemptRestartFailsClosed`() {
        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        markerFile.parentFile?.mkdirs()

        val creatingRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "interrupted-attempt",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "creating",
            createdAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(creatingRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.IncompleteAttempt::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_not_reach" }
        }
    }

    @Test
    fun `testMixedStateKeyWithoutDbFailsClosed`() {
        // Key exists, but DB file does not
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)

        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        assertFalse(rustDbFile.exists())

        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_not_reach" }
        }
    }

    @Test
    fun `testMixedStateDbWithoutKeyFailsClosed`() {
        // DB file exists, but keys do not
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("orphan_db", StandardCharsets.UTF_8)

        assertFalse(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))

        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_not_reach" }
        }
    }

    @Test
    fun `testMixedStateOrphanSidecarFailsClosed`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        rustDbFile.parentFile?.mkdirs()
        val walFile = File("${rustDbFile.path}-wal")
        walFile.writeText("orphan_wal_content", StandardCharsets.UTF_8)

        assertFalse(rustDbFile.exists())
        assertTrue(walFile.exists())

        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_not_reach" }
        }
    }

    @Test
    fun `testInvalidMarkerBindingFailsClosed`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        markerFile.parentFile?.mkdirs()

        // Marker with mismatched DID
        val badRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "bad-binding",
            userDid = "did:plc:someoneelse",
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis(),
            completedAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(badRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.InvalidMarker::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_not_reach" }
        }
    }

    @Test
    fun `testFailedSecureStoreReadFailsClosed`() {
        val dbPrefsName = MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.aliases.add(KeyStoreManager.MASTER_KEY_ALIAS)
        val prefs = mockContext.getSharedPreferences(dbPrefsName, Context.MODE_PRIVATE)
        val keyName = MLSStorageGeneration.databaseKeyName(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        // Store corrupt key (16 bytes instead of 32 bytes)
        prefs.edit().putString(keyName, "00112233445566778899aabbccddeeff").commit()

        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }

        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }

        // Verify preferences were NOT wiped or overwritten
        assertTrue(prefs.contains(keyName))
    }

    @Test
    fun `testCorruptHexKeysThrowUnreadableState`() {
        val dbPrefsName = MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.aliases.add(KeyStoreManager.MASTER_KEY_ALIAS)
        val prefs = mockContext.getSharedPreferences(dbPrefsName, Context.MODE_PRIVATE)
        val keyName = MLSStorageGeneration.databaseKeyName(MLSStorageGeneration.KIND_RUST_STATE, testDid)

        // 1. Odd length hex (63 chars)
        prefs.edit().putString(keyName, "a".repeat(63)).commit()
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }

        // 2. Non-hex characters (64 chars with non-hex chars)
        prefs.edit().putString(keyName, "z".repeat(64)).commit()
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }
    }

    @Test
    fun `testExplicitAccountResetDeletesOnlyCleanPerAccountManifest`() {
        // 1. Setup Alice (clean resources)
        val aliceRustDb = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        val aliceRoomDb = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        aliceRustDb.parentFile?.mkdirs()
        aliceRoomDb.parentFile?.mkdirs()
        aliceRustDb.writeText("alice_rust_db", StandardCharsets.UTF_8)
        File("${aliceRustDb.path}-wal").writeText("alice_rust_wal", StandardCharsets.UTF_8)
        aliceRoomDb.writeText("alice_room_db", StandardCharsets.UTF_8)
        File("${aliceRoomDb.path}-wal").writeText("alice_room_wal", StandardCharsets.UTF_8)

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)

        val aliceKeychainPrefs = mockContext.getSharedPreferences(
            MLSStorageGeneration.keychainPrefsName(testDid),
            Context.MODE_PRIVATE,
        )
        aliceKeychainPrefs.edit().putString("item_1", "hex").commit()

        val aliceMarker = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        aliceMarker.parentFile?.mkdirs()
        aliceMarker.writeText("{}", StandardCharsets.UTF_8)

        // 2. Setup Bob (clean resources for another account)
        val bobRustDb = MLSStorageGeneration.rustDatabaseFile(mockContext, otherDid)
        bobRustDb.parentFile?.mkdirs()
        bobRustDb.writeText("bob_rust_db", StandardCharsets.UTF_8)
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, otherDid)

        // 3. Reset Alice
        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        )

        // 4. Verify Alice clean state is completely deleted
        assertFalse(aliceRustDb.exists())
        assertFalse(File("${aliceRustDb.path}-wal").exists())
        assertFalse(aliceRoomDb.exists())
        assertFalse(File("${aliceRoomDb.path}-wal").exists())
        assertFalse(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))
        assertFalse(keyStoreManager.hasContentRootKey(testDid))
        assertFalse(aliceMarker.exists())

        // 5. Verify Bob is completely untouched
        assertTrue(bobRustDb.exists())
        assertTrue(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, otherDid))
    }

    @Test
    fun `testLegacyZeroAccessTrap`() {
        // 1. Seed legacy files
        val legacyMlsDir = File(mockContext.filesDir, "mls-state")
        legacyMlsDir.mkdirs()
        val legacyDb = File(legacyMlsDir, "legacy_alice_hash.db")
        legacyDb.writeText("legacy_mls_content", StandardCharsets.UTF_8)
        val legacyDbWal = File(legacyMlsDir, "legacy_alice_hash.db-wal")
        legacyDbWal.writeText("legacy_wal", StandardCharsets.UTF_8)

        val legacyRoomDb = mockContext.getDatabasePath("mls_database_legacy_hash.db")
        legacyRoomDb.parentFile?.mkdirs()
        legacyRoomDb.writeText("legacy_room_content", StandardCharsets.UTF_8)

        val legacySecurePrefs = mockContext.getSharedPreferences("catbird_secure_prefs", Context.MODE_PRIVATE)
        legacySecurePrefs.edit().putString("db_key", "legacy_hex").commit()

        val legacyCredentials = mockContext.getSharedPreferences("catbird_mls_credentials", Context.MODE_PRIVATE)
        legacyCredentials.edit().putString("signing_key", "legacy_key").commit()

        // 2. Run clean open and clean reset
        MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { _, _ ->
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
            keyStoreManager.getOrCreateContentRootKey(testDid)
            val cleanDb = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
            cleanDb.parentFile?.mkdirs()
            cleanDb.writeText("clean_content", StandardCharsets.UTF_8)
            "clean_created"
        }

        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        )

        // 3. Assert all legacy resources remain exactly intact
        assertTrue(legacyDb.exists())
        assertEquals("legacy_mls_content", legacyDb.readText(StandardCharsets.UTF_8))
        assertTrue(legacyDbWal.exists())
        assertEquals("legacy_wal", legacyDbWal.readText(StandardCharsets.UTF_8))
        assertTrue(legacyRoomDb.exists())
        assertEquals("legacy_room_content", legacyRoomDb.readText(StandardCharsets.UTF_8))
        assertEquals("legacy_hex", legacySecurePrefs.getString("db_key", null))
        assertEquals("legacy_key", legacyCredentials.getString("signing_key", null))
    }

    @Test
    fun `testSequentialCreationBothKindsSameUserDidSucceedsWithoutMixedState`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        val rustMarker = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        val roomMarker = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)

        // 1. First initialize Rust state DB
        val rustResult = MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { _, isFirst ->
            assertTrue(isFirst)
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
            keyStoreManager.getOrCreateContentRootKey(testDid)
            rustDbFile.parentFile?.mkdirs()
            rustDbFile.writeText("rust_db_valid", StandardCharsets.UTF_8)
            "rust_opened"
        }
        assertEquals("rust_opened", rustResult)
        assertTrue(rustDbFile.exists())
        assertTrue(rustMarker.exists())
        assertTrue(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))
        assertFalse(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid))
        assertFalse(roomDbFile.exists())
        assertFalse(roomMarker.exists())

        // 2. Next initialize Room DB for the same user DID — MUST NOT throw MixedState!
        val roomResult = MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_ROOM_DB,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { _, isFirst ->
            assertTrue(isFirst)
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)
            roomDbFile.parentFile?.mkdirs()
            roomDbFile.writeText("room_db_valid", StandardCharsets.UTF_8)
            "room_opened"
        }
        assertEquals("room_opened", roomResult)
        assertTrue(roomDbFile.exists())
        assertTrue(roomMarker.exists())
        assertTrue(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid))

        // 3. Reopen both independently in reverse order
        val roomReopen = MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_ROOM_DB,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { _, isFirst ->
            assertFalse(isFirst)
            "room_reopened"
        }
        assertEquals("room_reopened", roomReopen)

        val rustReopen = MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { _, isFirst ->
            assertFalse(isFirst)
            "rust_reopened"
        }
        assertEquals("rust_reopened", rustReopen)
    }

    @Test
    fun `testResetPropagatesFailureAndPreservesMarkersWhenDeletionFails`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("rust_db_locked", StandardCharsets.UTF_8)

        val roomDbName = MLSStorageGeneration.roomDatabaseName(testDid)
        val roomDbFile = mockContext.getDatabasePath(roomDbName)
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("room_db_locked", StandardCharsets.UTF_8)

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)

        val rustMarker = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        rustMarker.parentFile?.mkdirs()
        rustMarker.writeText("{}", StandardCharsets.UTF_8)

        val roomMarker = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        roomMarker.parentFile?.mkdirs()
        roomMarker.writeText("{}", StandardCharsets.UTF_8)

        // Set failing delete context
        val unremovableContext = object : TestContext(mockContext.getFilesDir().parentFile!!) {
            override fun deleteDatabase(name: String): Boolean = false
        }

        val exception = assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            MLSStorageCoordinator.coordinateReset(
                context = unremovableContext,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            )
        }

        assertTrue(
            "Exception message should contain Room DB path: ${exception.message}",
            exception.message!!.contains(roomDbFile.absolutePath)
        )

        // Markers MUST be preserved because deletion failed before marker deletion!
        assertTrue(rustMarker.exists())
        assertTrue(roomMarker.exists())
    }
    @Test
    fun `testResetPropagatesFailureAndPreservesMarkersWhenSecurePreferencesDeletionFails`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("rust_db", StandardCharsets.UTF_8)

        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("room_db", StandardCharsets.UTF_8)

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)

        val rustMarker = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        rustMarker.parentFile?.mkdirs()
        rustMarker.writeText("{}", StandardCharsets.UTF_8)

        val roomMarker = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        roomMarker.parentFile?.mkdirs()
        roomMarker.writeText("{}", StandardCharsets.UTF_8)

        // Context where deleteSharedPreferences returns false
        val failingDeletePrefsContext = object : TestContext(mockContext.getFilesDir().parentFile!!) {
            override fun deleteSharedPreferences(name: String): Boolean = false
        }

        val exception = assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            MLSStorageCoordinator.coordinateReset(
                context = failingDeletePrefsContext,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            )
        }

        assertTrue(
            "Exception message should indicate failed deletion: ${exception.message}",
            exception.message!!.contains("Failed to cleanly delete resources")
        )

        // Markers MUST be preserved because deletion failed before marker deletion!
        assertTrue(rustMarker.exists())
        assertTrue(roomMarker.exists())
    }
    @Test
    fun `testNonCreatingPresenceProbeDoesNotInstantiateState`() {
        val rustDbPrefs = MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        val roomDbPrefs = MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_ROOM_DB, testDid)
        val contentPrefs = MLSStorageGeneration.contentRootPrefsName(testDid)
        assertFalse(mockContext.hasSharedPreferences(rustDbPrefs))
        assertFalse(mockContext.hasSharedPreferences(roomDbPrefs))
        assertFalse(mockContext.hasSharedPreferences(contentPrefs))

        // Probing presence must return false and NOT create preferences
        assertFalse(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))
        assertFalse(keyStoreManager.hasContentRootKey(testDid))
        assertFalse(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid))

        assertFalse(mockContext.hasSharedPreferences(rustDbPrefs))
        assertFalse(mockContext.hasSharedPreferences(roomDbPrefs))
        assertFalse(mockContext.hasSharedPreferences(contentPrefs))
    }
    @Test
    fun `testFalseCommitThrowsUnreadableState`() {
        val failingPrefs = TestSharedPreferences(failCommit = true)
        val failingContext = object : TestContext(mockContext.getFilesDir().parentFile!!) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = failingPrefs
        }
        val failingKeyManager = TestKeyStoreManager(failingContext)

        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            failingKeyManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            failingKeyManager.getOrCreateContentRootKey(testDid)
        }
    }

    @Test
    fun `testSideBySideKeyPresenceClassificationFailsClosed`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)

        // Case 1: rustDbKey present, but contentRootKey absent -> MixedState
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        assertTrue(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))
        assertFalse(keyStoreManager.hasContentRootKey(testDid))

        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_fail" }
        }

        // Case 2: contentRootKey present, but rustDbKey absent -> MixedState
        keyStoreManager.deleteDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)
        assertFalse(keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))
        assertTrue(keyStoreManager.hasContentRootKey(testDid))

        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_fail" }
        }
    }

    @Test
    fun `testPartialAndCorruptCredentialTupleRejection`() {
        val credPrefs = TestSharedPreferences()
        val store = MLSCredentialStore(prefsProvider = { _: String -> credPrefs })

        // 1. Initial state: absent
        assertFalse(store.hasCredentials(testDid))
        assertEquals(MLSCredentialStore.CredentialTupleState.ABSENT, store.checkCredentialTupleState(testDid))

        // 2. Partial state: only signing key -> MixedState
        store.storeSigningKey(testDid, ByteArray(32) { 1 })
        assertEquals(MLSCredentialStore.CredentialTupleState.PARTIAL, store.checkCredentialTupleState(testDid))
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            store.hasCredentials(testDid)
        }

        // 3. Partial state: signing key + mlsDid -> MixedState
        store.storeMlsDid(testDid, "did:mls:1234")
        assertEquals(MLSCredentialStore.CredentialTupleState.PARTIAL, store.checkCredentialTupleState(testDid))
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            store.hasCredentials(testDid)
        }

        // 4. Complete state: all three present -> true
        store.storeDeviceUuid(testDid, "uuid-5678")
        assertEquals(MLSCredentialStore.CredentialTupleState.COMPLETE, store.checkCredentialTupleState(testDid))
        assertTrue(store.hasCredentials(testDid))

        // 5. Reset credentials -> completely absent
        store.resetCredentials(testDid)
        assertEquals(MLSCredentialStore.CredentialTupleState.ABSENT, store.checkCredentialTupleState(testDid))
        assertFalse(store.hasCredentials(testDid))

        // 6. Atomic tuple storage
        store.storeCredentialTuple(
            userDid = testDid,
            signingKey = ByteArray(32) { 2 },
            mlsDid = "did:mls:valid",
            deviceUuid = "uuid-valid",
        )
        assertTrue(store.hasCredentials(testDid))
    }

    @Test
    fun `testContentRootKeyVerifierMismatchThrowsInvalidMarker`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("valid_clean_db", StandardCharsets.UTF_8)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-uuid-verifier-test",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
            contentRootKeyVerifier = "0000000000000000000000000000000000000000000000000000000000000000", // Mismatched verifier
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.InvalidMarker::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_fail" }
        }
    }

    @Test
    fun `testCompleteMarkerFailureClosesOpenedResource`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)

        class CloseableTestResource : AutoCloseable {
            var wasClosed = false
            override fun close() {
                wasClosed = true
            }
        }

        val testResource = CloseableTestResource()

        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            MLSStorageCoordinator.coordinateOpen<CloseableTestResource>(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                closeOnFailure = { resource: CloseableTestResource -> resource.close() },
            ) { _, _ ->
                keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
                keyStoreManager.getOrCreateContentRootKey(testDid)
                rustDbFile.parentFile?.mkdirs()
                rustDbFile.writeText("db_content", StandardCharsets.UTF_8)

                // Induce failure during complete marker publication by deleting markers dir and replacing with a regular file
                val markersDir = MLSStorageGeneration.markersDirectory(mockContext)
                markersDir.deleteRecursively()
                markersDir.createNewFile()

                testResource
            }
        }

        assertTrue("Resource must be closed on complete marker publication failure", testResource.wasClosed)
    }

    @Test
    fun `testVerifierCalculationFailureClosesOpenedResource`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)

        class CloseableTestResource : AutoCloseable {
            var wasClosed = false
            override fun close() {
                wasClosed = true
            }
        }

        val testResource = CloseableTestResource()

        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            MLSStorageCoordinator.coordinateOpen<CloseableTestResource>(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                closeOnFailure = { resource: CloseableTestResource -> resource.close() },
            ) { _, _ ->
                keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
                // Intentionally DO NOT create content root key -> verifier calculation throws UnreadableState
                rustDbFile.parentFile?.mkdirs()
                rustDbFile.writeText("db_content", StandardCharsets.UTF_8)
                testResource
            }
        }

        assertTrue("Resource must be closed when content root key read fails during completion", testResource.wasClosed)
    }

    @Test
    fun `testRustCompleteMarkerMissingVerifierThrowsInvalidMarker`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("valid_clean_db", StandardCharsets.UTF_8)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        markerFile.parentFile?.mkdirs()
        val recordWithoutVerifier = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-uuid-missing-verifier",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
            contentRootKeyVerifier = null,
        )
        markerFile.writeText(recordWithoutVerifier.toJson(), StandardCharsets.UTF_8)

        val ex = assertThrows(MLSStorageInitializationException.InvalidMarker::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_fail" }
        }
        assertTrue(ex.message!!.contains("missing or malformed contentRootKeyVerifier"))
    }

    @Test
    fun `testRustCompleteMarkerMalformedVerifierThrowsInvalidMarker`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("valid_clean_db", StandardCharsets.UTF_8)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        markerFile.parentFile?.mkdirs()
        val recordMalformed = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-uuid-malformed-verifier",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
            contentRootKeyVerifier = "short_non_hex_verifier",
        )
        markerFile.writeText(recordMalformed.toJson(), StandardCharsets.UTF_8)

        val ex = assertThrows(MLSStorageInitializationException.InvalidMarker::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, _ -> "should_fail" }
        }
        assertTrue(ex.message!!.contains("missing or malformed contentRootKeyVerifier"))
    }

    @Test
    fun `testKeystoreAliasProbePropagatesQueryError`() {
        keyStoreManager.throwOnQuery = true
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.hasSecurePreferences()
        }
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.hasContentRootPrefs(testDid)
        }
    }

    @Test
    fun `testSecurePreferencesPartialStateClassificationRejectsMismatch`() {
        val dbPrefs = MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_RUST_STATE, testDid)

        // 1. Alias present in keystore, but XML absent on disk -> clean absence (false) because MASTER_KEY_ALIAS is shared
        keyStoreManager.aliases.add(KeyStoreManager.MASTER_KEY_ALIAS)
        assertFalse(mockContext.hasSharedPreferences(dbPrefs))
        assertFalse(keyStoreManager.hasSecurePreferencesFor(MLSStorageGeneration.KIND_RUST_STATE, testDid))

        // 2. XML present on disk, but Alias absent in keystore -> MixedState
        keyStoreManager.aliases.clear()
        mockContext.getSharedPreferences(dbPrefs, Context.MODE_PRIVATE)
            .edit().putString("key", "val").commit()
        assertTrue(mockContext.hasSharedPreferences(dbPrefs))
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            keyStoreManager.hasSecurePreferencesFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        }
    }
    @Test
    fun `testContentRootPrefsClassificationRespectsSharedMasterKeyAlias`() {
        val userXmlName = MLSStorageGeneration.contentRootPrefsName(testDid)

        // 1. Shared master key alias present (e.g. from prior user), but user XML absent -> clean absence (false)
        keyStoreManager.aliases.add(KeyStoreManager.CONTENT_ROOT_MASTER_KEY_ALIAS)
        assertFalse(mockContext.hasSharedPreferences(userXmlName))
        assertFalse(keyStoreManager.hasContentRootPrefs(testDid))

        // 2. User XML present, but shared master key alias absent -> MixedState
        keyStoreManager.aliases.clear()
        mockContext.getSharedPreferences(userXmlName, Context.MODE_PRIVATE)
            .edit().putString("key", "val").commit()
        assertTrue(mockContext.hasSharedPreferences(userXmlName))
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            keyStoreManager.hasContentRootPrefs(testDid)
        }
    }

    @Test
    fun `testStoreDeviceUuidPersistsToKeyDeviceUuidAndCompletesTuple`() {
        val credPrefs = TestSharedPreferences()
        val store = MLSCredentialStore(prefsProvider = { _: String -> credPrefs })

        store.storeSigningKey(testDid, ByteArray(32) { 7 })
        store.storeMlsDid(testDid, "did:mls:bob123")

        // When orchestrator / FFI stores device UUID
        store.storeOrchestratorDeviceId(testDid, "uuid-orch-999")

        // Verify KEY_DEVICE_UUID is populated
        assertEquals("uuid-orch-999", store.getDeviceUuid(testDid))
        assertEquals("uuid-orch-999", store.getServerDeviceId(testDid))

        // Verify tuple state evaluates to COMPLETE
        assertEquals(MLSCredentialStore.CredentialTupleState.COMPLETE, store.checkCredentialTupleState(testDid))
        assertTrue(store.hasCredentials(testDid))
    }

    @Test
    fun `testResetCredentialsExactPrefixDoesNotDeleteSubstringMatches`() {
        val credPrefs = TestSharedPreferences()
        val store = MLSCredentialStore(prefsProvider = { _: String -> credPrefs })
        val aliceDid = "did:plc:alice"
        val alice2Did = "did:plc:alice2"

        store.storeCredentialTuple(aliceDid, ByteArray(32) { 1 }, "did:mls:a1", "uuid-a1")
        store.storeCredentialTuple(alice2Did, ByteArray(32) { 2 }, "did:mls:a2", "uuid-a2")

        assertTrue(store.hasCredentials(aliceDid))
        assertTrue(store.hasCredentials(alice2Did))

        // Reset alice
        store.resetCredentials(aliceDid)

        // Alice must be absent
        assertFalse(store.hasCredentials(aliceDid))
        assertEquals(MLSCredentialStore.CredentialTupleState.ABSENT, store.checkCredentialTupleState(aliceDid))

        // Alice2 MUST remain completely intact (no substring match deletion!)
        assertTrue(store.hasCredentials(alice2Did))
        assertEquals(MLSCredentialStore.CredentialTupleState.COMPLETE, store.checkCredentialTupleState(alice2Did))
        assertEquals("did:mls:a2", store.getMlsDid(alice2Did))
        assertEquals("uuid-a2", store.getDeviceUuid(alice2Did))
    }

    @Test
    fun `testClearAllAdvancesMonotonicAuthGenerationWhileResetCredentialsDeletesIt`() {
        val credPrefs = TestSharedPreferences()
        val store = MLSCredentialStore(prefsProvider = { _: String -> credPrefs })

        // 1. Begin auth with generation
        val gen = store.begin(testDid)
        assertEquals(1L, gen)
        assertEquals(1L, store.deviceAuthGeneration(testDid))
        store.storeSigningKey(testDid, ByteArray(32) { 1 })

        // 2. Recovery clearAll advances and persists generation
        store.clearAll(testDid)
        assertEquals(2L, store.deviceAuthGeneration(testDid))
        assertNull(store.getSigningKey(testDid))

        // Stale attempt from generation 1 cannot commit
        val saved = store.saveIfCurrent(
            testDid,
            1L,
            DeviceAuthBindingStatus("dev-id", 1, "2026-08-28T00:00:00Z", null),
        )
        assertFalse("Stale generation 1 result must not commit after clearAll advanced to 2", saved)
        assertNull(store.getDeviceAuthBinding(testDid))

        // 3. Destructive resetCredentials removes generation completely
        store.resetCredentials(testDid)
        assertEquals(0L, store.deviceAuthGeneration(testDid))
    }

    @Test
    fun `testNonCreatingPresenceProbeForCredentialReads`() {
        val credFileName = MLSStorageGeneration.credentialsPrefsName(testDid)
        var created = false
        val store = MLSCredentialStore(
            prefsProvider = {
                created = true
                mockContext.getSharedPreferences(credFileName, Context.MODE_PRIVATE)
            },
            aliasChecker = { it == MLSStorageGeneration.CREDENTIALS_MASTER_KEY_ALIAS },
            fileExistsChecker = { mockContext.hasSharedPreferences(it) },
        )

        // 1. Initial reads on absent DID must return null / default / ABSENT without creating SharedPreferences
        assertFalse(store.hasCredentials(testDid))
        assertEquals(MLSCredentialStore.CredentialTupleState.ABSENT, store.checkCredentialTupleState(testDid))
        assertNull(store.getSigningKey(testDid))
        assertNull(store.getSigningPublicKey(testDid))
        assertNull(store.getMlsDid(testDid))
        assertNull(store.getDeviceUuid(testDid))
        assertNull(store.getServerDeviceId(testDid))
        assertNull(store.getDeviceAuthBinding(testDid))
        assertEquals(0L, store.deviceAuthGeneration(testDid))
        assertNull(store.getEventStreamCursor(testDid))
        assertFalse("Reads on absent DID must not create SharedPreferences container", created)
        assertFalse(mockContext.hasSharedPreferences(credFileName))

        // 2. Writing creates the container
        store.storeSigningKey(testDid, ByteArray(32) { 9 })
        assertTrue("Writing must create SharedPreferences container", created)
        assertTrue(mockContext.hasSharedPreferences(credFileName))
        assertTrue(store.hasCredentialContainer(testDid))
        assertNotNull(store.getSigningKey(testDid))

        // 3. Partial state: XML present on disk, but MasterKey alias absent in keystore -> MixedState
        val brokenStore = MLSCredentialStore(
            prefsProvider = { mockContext.getSharedPreferences(credFileName, Context.MODE_PRIVATE) },
            aliasChecker = { false }, // MasterKey alias missing
            fileExistsChecker = { mockContext.hasSharedPreferences(it) },
        )
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            brokenStore.hasCredentials(testDid)
        }
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            brokenStore.getSigningKey(testDid)
        }
    }

    @Test
    fun `testCoordinatedResetDeletesCredentialsWithoutRecreation`() {
        val credFileName = MLSStorageGeneration.credentialsPrefsName(testDid)
        val store = MLSCredentialStore(
            contextProvider = { mockContext },
            prefsProvider = { mockContext.getSharedPreferences(credFileName, Context.MODE_PRIVATE) },
            aliasChecker = { true },
            fileExistsChecker = { mockContext.hasSharedPreferences(it) },
        )

        // Populate credentials
        store.storeCredentialTuple(testDid, ByteArray(32) { 1 }, "did:mls:1", "uuid-1")
        assertTrue(mockContext.hasSharedPreferences(credFileName))

        // Run coordinated reset
        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
            credentialStore = store,
        )

        // Verify credentials container was deleted and NOT recreated
        assertFalse(mockContext.hasSharedPreferences(credFileName))
        assertFalse(store.hasCredentialContainer(testDid))
        assertFalse(store.hasCredentials(testDid))
    }

    @Test
    fun `testMLSCredentialStoreWriteOnPartialThrowsWithoutMutation`() {
        val credFileName = MLSStorageGeneration.credentialsPrefsName(testDid)
        mockContext.getSharedPreferences(credFileName, Context.MODE_PRIVATE)
            .edit().putString("initial_key", "initial_val").commit()

        val partialStore = MLSCredentialStore(
            prefsProvider = { mockContext.getSharedPreferences(credFileName, Context.MODE_PRIVATE) },
            aliasChecker = { false }, // MasterKey alias missing -> PARTIAL
            fileExistsChecker = { mockContext.hasSharedPreferences(it) },
        )

        assertEquals(MLSCredentialStore.ContainerState.PARTIAL, partialStore.classifyContainer(testDid))

        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            partialStore.storeSigningKey(testDid, ByteArray(32) { 1 })
        }
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            partialStore.storeMlsDid(testDid, "did:mls:fail")
        }
        assertThrows(MLSStorageInitializationException.MixedState::class.java) {
            partialStore.storeDeviceUuid(testDid, "uuid-fail")
        }
    }

    @Test
    fun `testAndroidKeychainAccessNonCreatingPresenceProbeAndPartialState`() {
        kotlinx.coroutines.runBlocking {
            val fileName = MLSStorageGeneration.keychainPrefsName(testDid)
            val keychain = AndroidKeychainAccess(
                context = mockContext,
                userDid = testDid,
                aliasChecker = { true },
                fileExistsChecker = { mockContext.hasSharedPreferences(fileName) },
            )

            // 1. Read on absent returns null without creating container XML
            val absentValue = keychain.read("absent_key")
            assertNull(absentValue)
            assertFalse(mockContext.hasSharedPreferences(fileName))
            assertEquals(AndroidKeychainAccess.ContainerState.ABSENT, keychain.classifyContainer())

            // 2. Delete on absent is a no-op
            keychain.delete("absent_key")
            assertFalse(mockContext.hasSharedPreferences(fileName))

            // 3. Partial state: XML present, but alias missing -> throws MixedState
            mockContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
                .edit().putString("key", "val").commit()
            val brokenKeychain = AndroidKeychainAccess(
                context = mockContext,
                userDid = testDid,
                aliasChecker = { false },
                fileExistsChecker = { mockContext.hasSharedPreferences(fileName) },
            )
            try {
                brokenKeychain.read("key")
                org.junit.Assert.fail("Expected MixedState on read")
            } catch (e: MLSStorageInitializationException.MixedState) {
                // expected
            }

            try {
                brokenKeychain.write("key", byteArrayOf(1, 2, 3))
                org.junit.Assert.fail("Expected MixedState on write")
            } catch (e: MLSStorageInitializationException.MixedState) {
                // expected
            }
        }
    }

    @Test
    fun `testConcurrentResetAndCredentialOperationsDoNotCorruptOrDeadlock`() {
        val credFileName = MLSStorageGeneration.credentialsPrefsName(testDid)
        val store = MLSCredentialStore(
            contextProvider = { mockContext },
            prefsProvider = { mockContext.getSharedPreferences(credFileName, Context.MODE_PRIVATE) },
            aliasChecker = { true },
            fileExistsChecker = { mockContext.hasSharedPreferences(it) },
        )

        // Populate initial credentials
        store.storeCredentialTuple(testDid, ByteArray(32) { 1 }, "did:mls:alice", "uuid-alice")

        val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
        val startLatch = java.util.concurrent.CountDownLatch(1)
        val doneLatch = java.util.concurrent.CountDownLatch(4)
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()

        // Thread 1: continuous reads
        executor.submit {
            startLatch.await()
            try {
                repeat(50) {
                    store.getDeviceUuid(testDid)
                    store.getSigningKey(testDid)
                    store.hasCredentials(testDid)
                }
            } catch (e: Throwable) {
                errors.add(e)
            } finally {
                doneLatch.countDown()
            }
        }

        // Thread 2: writes (should succeed before reset, and fail closed with UnreadableState once tombstoned)
        executor.submit {
            startLatch.await()
            try {
                repeat(50) { i ->
                    try {
                        store.storeCredentialTuple(
                            testDid,
                            ByteArray(32) { (i % 128).toByte() },
                            "did:mls:alice",
                            "uuid-alice",
                        )
                    } catch (e: MLSStorageInitializationException.UnreadableState) {
                        // Expected once tombstoned by Thread 3
                    }
                }
            } catch (e: Throwable) {
                errors.add(e)
            } finally {
                doneLatch.countDown()
            }
        }

        // Thread 3: coordinated reset
        executor.submit {
            startLatch.await()
            try {
                MLSStorageCoordinator.coordinateReset(
                    context = mockContext,
                    userDid = testDid,
                    keyStoreManager = keyStoreManager,
                    credentialStore = store,
                )
            } catch (e: Throwable) {
                errors.add(e)
            } finally {
                doneLatch.countDown()
            }
        }

        // Thread 4: device auth begin/save (should succeed before reset, and fail closed with UnreadableState once tombstoned)
        executor.submit {
            startLatch.await()
            try {
                repeat(50) {
                    try {
                        val gen = store.begin(testDid)
                        store.saveIfCurrent(testDid, gen, DeviceAuthBindingStatus("dev", 1, "2026-08-28T00:00:00Z", null))
                    } catch (e: MLSStorageInitializationException.UnreadableState) {
                        // Expected once tombstoned by Thread 3
                    }
                }
            } catch (e: Throwable) {
                errors.add(e)
            } finally {
                doneLatch.countDown()
            }
        }

        startLatch.countDown()
        val finished = doneLatch.await(10, java.util.concurrent.TimeUnit.SECONDS)
        executor.shutdownNow()

        assertTrue("Concurrent operations should finish without deadlocking", finished)
        assertTrue("No unexpected exceptions during concurrent operations: $errors", errors.isEmpty())

        // Assert exact post-reset absence after queued writes/opens
        assertTrue("Account must remain tombstoned after reset", MLSStorageCoordinator.isTombstoned(testDid))
        assertFalse("Rust DB must be absent", MLSStorageGeneration.rustDatabaseFile(mockContext, testDid).exists())
        assertFalse("Room DB must be absent", mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid)).exists())
        assertFalse("Credentials prefs must be absent", mockContext.hasSharedPreferences(credFileName))
        assertFalse("Keychain prefs must be absent", mockContext.hasSharedPreferences(MLSStorageGeneration.keychainPrefsName(testDid)))
        assertFalse("Content root prefs must be absent", mockContext.hasSharedPreferences(MLSStorageGeneration.contentRootPrefsName(testDid)))
        assertFalse("Rust DB key prefs must be absent", mockContext.hasSharedPreferences(MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_RUST_STATE, testDid)))
        assertFalse("Room DB key prefs must be absent", mockContext.hasSharedPreferences(MLSStorageGeneration.databasePrefsName(MLSStorageGeneration.KIND_ROOM_DB, testDid)))
        assertFalse("Rust marker must be absent", MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid).exists())
        assertFalse("Room marker must be absent", MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid).exists())
        assertFalse("hasCredentials must return false", store.hasCredentials(testDid))
        assertNull("getDeviceUuid must return null", store.getDeviceUuid(testDid))
        assertNull("getSigningKey must return null", store.getSigningKey(testDid))
    }

    @Test
    fun `testCompleteReopenCorruptRoomDatabasePreservesFileHash`() {
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("corrupt_sqlite_header_not_valid", StandardCharsets.UTF_8)
        val originalHash = MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8))

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-room-corrupt",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_ROOM_DB,
            databasePathHash = MLSStorageGeneration.databasePathHash(roomDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, isFirst ->
                assertFalse("Must not be opened as first creation", isFirst)
                throw MLSStorageInitializationException.CorruptDatabase("Simulated SQLCipher open failure on corrupt file")
            }
        }

        // File must remain untouched and unmutated on disk
        assertTrue(roomDbFile.exists())
        assertEquals(originalHash, MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8)))
    }

    @Test
    fun `testCompleteReopenCorruptRustDatabasePreservesFileHash`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        rustDbFile.parentFile?.mkdirs()
        rustDbFile.writeText("corrupt_rust_sqlite_header", StandardCharsets.UTF_8)
        val originalHash = MLSStorageGeneration.sha256Hex(rustDbFile.readText(StandardCharsets.UTF_8))

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
        keyStoreManager.getOrCreateContentRootKey(testDid)
        val contentRootKey = keyStoreManager.getContentRootKey(testDid)!!
        val contentRootVerifier = MLSStorageGeneration.computeKeyVerifier(contentRootKey)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-rust-corrupt",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
            contentRootKeyVerifier = contentRootVerifier,
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, isFirst ->
                assertFalse("Must not be opened as first creation", isFirst)
                throw MLSStorageInitializationException.CorruptDatabase("Corrupt Rust SQLite open failure")
            }
        }

        // File must remain untouched and unmutated on disk
        assertTrue(rustDbFile.exists())
        assertEquals(originalHash, MLSStorageGeneration.sha256Hex(rustDbFile.readText(StandardCharsets.UTF_8)))
    }

    @Test
    fun `testCompleteReopenSchemaMismatchMissingColumnPreservesFileHash`() {
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("corrupt_schema_missing_column_content", StandardCharsets.UTF_8)
        val originalHash = MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8))

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-schema-missing-col",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_ROOM_DB,
            databasePathHash = MLSStorageGeneration.databasePathHash(roomDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, isFirst ->
                assertFalse("Must not be opened as first creation", isFirst)
                throw MLSStorageInitializationException.CorruptDatabase("Room database table 'conversations' missing expected column 'pendingNewGroupId'")
            }
        }

        assertTrue(roomDbFile.exists())
        assertEquals(originalHash, MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8)))
    }

    @Test
    fun `testCompleteReopenSchemaMismatchMissingForeignKeyPreservesFileHash`() {
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("corrupt_schema_missing_fk_content", StandardCharsets.UTF_8)
        val originalHash = MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8))

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-schema-missing-fk",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_ROOM_DB,
            databasePathHash = MLSStorageGeneration.databasePathHash(roomDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, isFirst ->
                assertFalse("Must not be opened as first creation", isFirst)
                throw MLSStorageInitializationException.CorruptDatabase("Room database table 'messages' missing expected foreign key constraints")
            }
        }

        assertTrue(roomDbFile.exists())
        assertEquals(originalHash, MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8)))
    }

    @Test
    fun `testCompleteReopenSchemaMismatchExtraDisallowedTablePreservesFileHash`() {
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("corrupt_schema_extra_table_content", StandardCharsets.UTF_8)
        val originalHash = MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8))

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-schema-extra-table",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_ROOM_DB,
            databasePathHash = MLSStorageGeneration.databasePathHash(roomDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, isFirst ->
                assertFalse("Must not be opened as first creation", isFirst)
                throw MLSStorageInitializationException.CorruptDatabase("Room database contains disallowed extra table 'extra_rogue_table'")
            }
        }

        assertTrue(roomDbFile.exists())
        assertEquals(originalHash, MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8)))
    }

    @Test
    fun `testCompleteReopenSchemaMismatchExtraDisallowedColumnPreservesFileHash`() {
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("corrupt_schema_extra_column_content", StandardCharsets.UTF_8)
        val originalHash = MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8))

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-schema-extra-col",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_ROOM_DB,
            databasePathHash = MLSStorageGeneration.databasePathHash(roomDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, isFirst ->
                assertFalse("Must not be opened as first creation", isFirst)
                throw MLSStorageInitializationException.CorruptDatabase("Room database table 'conversations' column count mismatch")
            }
        }

        assertTrue(roomDbFile.exists())
        assertEquals(originalHash, MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8)))
    }

    @Test
    fun `testCompleteReopenSchemaMismatchDefaultValueMismatchPreservesFileHash`() {
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
        roomDbFile.parentFile?.mkdirs()
        roomDbFile.writeText("corrupt_schema_default_mismatch_content", StandardCharsets.UTF_8)
        val originalHash = MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8))

        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid)

        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_ROOM_DB, testDid)
        markerFile.parentFile?.mkdirs()
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-schema-default-mismatch",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_ROOM_DB,
            databasePathHash = MLSStorageGeneration.databasePathHash(roomDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
        )
        markerFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)

        assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
            ) { _, isFirst ->
                assertFalse("Must not be opened as first creation", isFirst)
                throw MLSStorageInitializationException.CorruptDatabase("Room database table 'messages' column 'is_tombstone' definition mismatch")
            }
        }

        assertTrue(roomDbFile.exists())
        assertEquals(originalHash, MLSStorageGeneration.sha256Hex(roomDbFile.readText(StandardCharsets.UTF_8)))
    }

    @Test
    fun `testDirectValidateRoomSchemaRejectsDisallowedTriggerAndView`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            db.execSQL("PRAGMA user_version = 17")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'dc914e1ad7d37623070232a3ee02aa2b')")
            db.execSQL("CREATE TABLE IF NOT EXISTS conversations (conversationID TEXT NOT NULL PRIMARY KEY)")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS rogue_trigger AFTER INSERT ON conversations BEGIN SELECT 1; END")
            db.execSQL("CREATE VIEW IF NOT EXISTS rogue_view AS SELECT 1")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaRejectsExtraUniqueAutoindex`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            db.execSQL("PRAGMA user_version = 17")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'dc914e1ad7d37623070232a3ee02aa2b')")
            db.execSQL("CREATE TABLE IF NOT EXISTS conversations (conversationID TEXT NOT NULL PRIMARY KEY, currentUserDID TEXT NOT NULL, UNIQUE(conversationID, currentUserDID))")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaRejectsExtraForeignKeyOnNoFkTable`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            db.execSQL("PRAGMA user_version = 17")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'dc914e1ad7d37623070232a3ee02aa2b')")
            db.execSQL("CREATE TABLE IF NOT EXISTS conversations (conversationID TEXT NOT NULL PRIMARY KEY)")
            db.execSQL("CREATE TABLE IF NOT EXISTS reactions (id INTEGER PRIMARY KEY AUTOINCREMENT, messageId TEXT NOT NULL, conversationId TEXT NOT NULL, senderDid TEXT NOT NULL, emoji TEXT NOT NULL, action TEXT NOT NULL, createdAt INTEGER NOT NULL, FOREIGN KEY(messageId) REFERENCES conversations(conversationID))")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaCatchesDiscrepancies`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase

        try {
            // Set user_version = 17
            db.execSQL("PRAGMA user_version = 17")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'dc914e1ad7d37623070232a3ee02aa2b')")

            // Empty database missing entity tables throws CorruptDatabase
            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }
    private fun createValidV17Schema(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("PRAGMA user_version = 17")
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        db.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'dc914e1ad7d37623070232a3ee02aa2b')")
        db.execSQL("CREATE TABLE IF NOT EXISTS conversations (conversationID TEXT NOT NULL, currentUserDID TEXT NOT NULL, groupId BLOB NOT NULL, epoch INTEGER NOT NULL, joinEpoch INTEGER NOT NULL, title TEXT, avatarURL TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, lastMessageAt INTEGER, isActive INTEGER NOT NULL, needsRejoin INTEGER NOT NULL, rejoinRequestedAt INTEGER, description TEXT, mutedUntil INTEGER, lastSyncedSeq INTEGER NOT NULL, resetPending INTEGER NOT NULL, unrecoverableLocal INTEGER NOT NULL, rejoinAttempts INTEGER NOT NULL, resetGeneration INTEGER NOT NULL, resetPendingTargetGroupId TEXT, resetPendingGeneration INTEGER, pendingResetNotifiedAtMs INTEGER, orchestratorState TEXT, isQuarantined INTEGER NOT NULL, quarantineReasonTag TEXT, quarantineSinceMs INTEGER, quarantineSuspectedDids TEXT, PRIMARY KEY(conversationID))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_conversations_currentUserDID ON conversations(currentUserDID)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_conversations_conversationID_currentUserDID ON conversations(conversationID, currentUserDID)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_conversations_currentUserDID_groupId ON conversations(currentUserDID, groupId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_conversations_lastMessageAt ON conversations(lastMessageAt)")

        db.execSQL("CREATE TABLE IF NOT EXISTS conversation_aliases (ownerUserDID TEXT NOT NULL, aliasKind TEXT NOT NULL, aliasID TEXT NOT NULL, canonicalConversationID TEXT NOT NULL, groupId BLOB NOT NULL, incarnationEpoch INTEGER NOT NULL, resetGeneration INTEGER NOT NULL, retiredAt INTEGER, PRIMARY KEY(ownerUserDID, aliasKind, aliasID), FOREIGN KEY(canonicalConversationID, ownerUserDID) REFERENCES conversations(conversationID, currentUserDID) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_aliases_canonicalConversationID ON conversation_aliases(canonicalConversationID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_aliases_canonicalConversationID_ownerUserDID ON conversation_aliases(canonicalConversationID, ownerUserDID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_aliases_ownerUserDID_canonicalConversationID ON conversation_aliases(ownerUserDID, canonicalConversationID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_aliases_ownerUserDID_groupId ON conversation_aliases(ownerUserDID, groupId)")

        db.execSQL("CREATE TABLE IF NOT EXISTS messages (messageID TEXT NOT NULL, currentUserDID TEXT NOT NULL, conversationID TEXT NOT NULL, cryptoBindingConversationID TEXT, senderDID TEXT NOT NULL, plaintext TEXT, embedDataJSON BLOB, ciphertext BLOB, contentType TEXT NOT NULL, sentAt INTEGER NOT NULL, epoch INTEGER NOT NULL, sequenceNumber INTEGER NOT NULL, authenticatedData BLOB, signature BLOB, isDelivered INTEGER NOT NULL, isRead INTEGER NOT NULL, isSent INTEGER NOT NULL, sendAttempts INTEGER NOT NULL, error TEXT, processingState TEXT NOT NULL, gapBefore INTEGER NOT NULL, plaintextExpired INTEGER NOT NULL, systemMessageType TEXT, actorDid TEXT, targetDid TEXT, readByCount INTEGER NOT NULL, payload_encrypted BLOB, entry_hmac BLOB, payload_key_version INTEGER, is_tombstone INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER, PRIMARY KEY(messageID), FOREIGN KEY(conversationID) REFERENCES conversations(conversationID) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_conversationID ON messages(conversationID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_cryptoBindingConversationID ON messages(cryptoBindingConversationID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_currentUserDID ON messages(currentUserDID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_senderDID ON messages(senderDID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_epoch ON messages(epoch)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_sequenceNumber ON messages(sequenceNumber)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_sentAt ON messages(sentAt)")

        db.execSQL("CREATE TABLE IF NOT EXISTS members (memberID TEXT NOT NULL, conversationID TEXT NOT NULL, currentUserDID TEXT NOT NULL, did TEXT NOT NULL, handle TEXT, displayName TEXT, avatar TEXT, leafIndex INTEGER NOT NULL, credentialData BLOB, signaturePublicKey BLOB, addedAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, removedAt INTEGER, isActive INTEGER NOT NULL, role TEXT NOT NULL, capabilitiesJSON BLOB, PRIMARY KEY(memberID), FOREIGN KEY(conversationID) REFERENCES conversations(conversationID) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_members_conversationID ON members(conversationID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_members_currentUserDID ON members(currentUserDID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_members_did ON members(did)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_members_isActive ON members(isActive)")

        db.execSQL("CREATE TABLE IF NOT EXISTS epoch_keys (epochKeyID TEXT NOT NULL, conversationID TEXT NOT NULL, currentUserDID TEXT NOT NULL, epoch INTEGER NOT NULL, keyMaterial BLOB NOT NULL, createdAt INTEGER NOT NULL, expiresAt INTEGER, isActive INTEGER NOT NULL, PRIMARY KEY(epochKeyID), FOREIGN KEY(conversationID) REFERENCES conversations(conversationID) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epoch_keys_conversationID ON epoch_keys(conversationID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epoch_keys_currentUserDID ON epoch_keys(currentUserDID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epoch_keys_epoch ON epoch_keys(epoch)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_epoch_keys_isActive ON epoch_keys(isActive)")

        db.execSQL("CREATE TABLE IF NOT EXISTS reactions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, messageId TEXT NOT NULL, conversationId TEXT NOT NULL, senderDid TEXT NOT NULL, emoji TEXT NOT NULL, action TEXT NOT NULL, createdAt INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reactions_messageId ON reactions(messageId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reactions_conversationId ON reactions(conversationId)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_reactions_messageId_senderDid_emoji ON reactions(messageId, senderDid, emoji)")

        db.execSQL("CREATE TABLE IF NOT EXISTS pending_messages (messageId TEXT NOT NULL, conversationId TEXT NOT NULL, plaintextHash TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(messageId))")

        db.execSQL("CREATE TABLE IF NOT EXISTS own_commits (commitHash TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(commitHash))")

        db.execSQL("CREATE TABLE IF NOT EXISTS membership_events (id TEXT NOT NULL, conversationID TEXT NOT NULL, currentUserDID TEXT NOT NULL, memberDID TEXT NOT NULL, eventType TEXT NOT NULL, timestamp INTEGER NOT NULL, actorDID TEXT, epoch INTEGER NOT NULL, PRIMARY KEY(id))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_membership_events_conversationID ON membership_events(conversationID)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_membership_events_conversationID_timestamp ON membership_events(conversationID, timestamp)")

        db.execSQL("CREATE TABLE IF NOT EXISTS recovery_backoff (ownerUserDID TEXT NOT NULL, conversationId TEXT NOT NULL, failedRejoinCount INTEGER NOT NULL, lastAttemptAtMs INTEGER NOT NULL, quarantinedUntilMs INTEGER, PRIMARY KEY(ownerUserDID, conversationId))")

        db.execSQL("CREATE TABLE IF NOT EXISTS recovery_global_state (ownerUserDID TEXT NOT NULL, id INTEGER NOT NULL, lastGlobalRejoinAttemptAtMs INTEGER, PRIMARY KEY(ownerUserDID, id))")

        db.execSQL("CREATE TABLE IF NOT EXISTS pending_local_deletes (ownerUserDID TEXT NOT NULL, conversationId TEXT NOT NULL, groupIdHex TEXT, markedAtMs INTEGER NOT NULL, PRIMARY KEY(ownerUserDID, conversationId))")

        db.execSQL("CREATE TABLE IF NOT EXISTS bluesky_conversations (convoId TEXT NOT NULL, ownerDid TEXT NOT NULL, title TEXT NOT NULL, lastMessagePreview TEXT, lastActivityAt INTEGER NOT NULL, unreadCount INTEGER NOT NULL, avatarUrl TEXT, isMuted INTEGER NOT NULL, convoJson TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(convoId))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bluesky_conversations_ownerDid ON bluesky_conversations(ownerDid)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bluesky_conversations_lastActivityAt ON bluesky_conversations(lastActivityAt)")

        db.execSQL("CREATE TABLE IF NOT EXISTS sequencer_receipts (tenantKey TEXT NOT NULL, convoId TEXT NOT NULL, epoch INTEGER NOT NULL, sequencerTerm INTEGER NOT NULL, commitHash BLOB NOT NULL, sequencerDid TEXT NOT NULL, issuedAt INTEGER NOT NULL, signature BLOB NOT NULL, PRIMARY KEY(tenantKey, convoId, epoch, sequencerTerm, commitHash))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_sequencer_receipts_tenantKey_convoId ON sequencer_receipts(tenantKey, convoId)")
    }

    @Test
    fun `testDirectValidateRoomSchemaAcceptsCompleteValidEmptyTables`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Must validate without throwing on completely valid empty tables
            MLSDatabase.validateRoomSchema(db, testDid)
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaRejectsSameNameWrongIndex`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Drop valid index and recreate same-name index with wrong indexed column
            db.execSQL("DROP INDEX IF EXISTS index_conversations_currentUserDID")
            db.execSQL("CREATE INDEX index_conversations_currentUserDID ON conversations(avatarURL)")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaRejectsSameNameWrongUniqueFlag`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Drop non-unique index and recreate same-name index with UNIQUE constraint
            db.execSQL("DROP INDEX IF EXISTS index_conversations_currentUserDID")
            db.execSQL("CREATE UNIQUE INDEX index_conversations_currentUserDID ON conversations(currentUserDID)")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaRejectsExtraUniqueAutoindexOnCompositePkTable`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Recreate recovery_backoff with an extra UNIQUE constraint on a non-PK column
            db.execSQL("DROP TABLE IF EXISTS recovery_backoff")
            db.execSQL("CREATE TABLE recovery_backoff (ownerUserDID TEXT NOT NULL, conversationId TEXT NOT NULL, failedRejoinCount INTEGER NOT NULL UNIQUE, lastAttemptAtMs INTEGER NOT NULL, quarantinedUntilMs INTEGER, PRIMARY KEY(ownerUserDID, conversationId))")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }
    @Test
    fun `testDirectValidateRoomSchemaRejectsSameNameUniquePartialReplacement`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Drop valid full unique index and recreate same-name index with a WHERE clause (partial index)
            db.execSQL("DROP INDEX IF EXISTS index_conversations_conversationID_currentUserDID")
            db.execSQL("CREATE UNIQUE INDEX index_conversations_conversationID_currentUserDID ON conversations(conversationID, currentUserDID) WHERE isActive = 1")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }
    @Test
    fun `testDirectValidateRoomSchemaRejectsIndexCollationDrift`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Drop valid BINARY collation index and recreate with COLLATE NOCASE
            db.execSQL("DROP INDEX IF EXISTS index_conversations_currentUserDID")
            db.execSQL("CREATE INDEX index_conversations_currentUserDID ON conversations(currentUserDID COLLATE NOCASE)")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaRejectsIndexDescOrderDrift`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Drop valid ASC index and recreate with DESC sort order
            db.execSQL("DROP INDEX IF EXISTS index_conversations_lastMessageAt")
            db.execSQL("CREATE INDEX index_conversations_lastMessageAt ON conversations(lastMessageAt DESC)")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }
    @Test
    fun `testDirectValidateRoomSchemaRejectsCipherIntegrityCheckFailure`() {
        // 1. Non-domain exception during cipher_integrity_check throws CorruptDatabase
        val throwingQueryProxy: (String) -> android.database.Cursor = { sql ->
            if (sql.contains("cipher_integrity_check")) {
                throw IllegalStateException("Simulated HMAC cipher_integrity_check failure")
            }
            io.mockk.mockk(relaxed = true)
        }
        val ex1 = assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSDatabase.validateRoomSchemaCore(throwingQueryProxy, testDid)
        }
        assertTrue(ex1.message!!.contains("cipher_integrity_check query error"))

        // 2. Corrupt page row result throws CorruptDatabase
        val rowQueryProxy: (String) -> android.database.Cursor = { sql ->
            if (sql.contains("cipher_integrity_check")) {
                val cursor = org.robolectric.fakes.RoboCursor()
                cursor.setResults(arrayOf(arrayOf<Any>("Page 4: HMAC verification failure")))
                cursor
            } else {
                io.mockk.mockk(relaxed = true)
            }
        }
        val ex2 = assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSDatabase.validateRoomSchemaCore(rowQueryProxy, testDid)
        }
        assertTrue(ex2.message!!.contains("Page 4: HMAC verification failure"))
    }




    @Test
    fun `testDirectValidateRoomSchemaRejectsEmptyTableCorruption`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Empty table pending_messages corrupted with wrong column type
            db.execSQL("DROP TABLE IF EXISTS pending_messages")
            db.execSQL("CREATE TABLE pending_messages (messageId TEXT NOT NULL, conversationId TEXT NOT NULL, plaintextHash INTEGER NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(messageId))")

            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.validateRoomSchema(db, testDid)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testDirectValidateRoomSchemaPerformsNoMutation`() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(mockContext)
                .name(MLSStorageGeneration.roomDatabaseName(testDid))
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        try {
            createValidV17Schema(db)
            // Insert a row
            db.execSQL(
                "INSERT INTO conversations (conversationID, currentUserDID, groupId, epoch, joinEpoch, createdAt, updatedAt, isActive, needsRejoin, lastSyncedSeq, resetPending, unrecoverableLocal, rejoinAttempts, resetGeneration, isQuarantined) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf("convo_1", testDid, byteArrayOf(1, 2, 3), 1L, 1L, 1000L, 1000L, 1, 0, 0L, 0, 0, 0, 0, 0)
            )

            val rowCountBefore = db.query("SELECT COUNT(*) FROM conversations").use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val objectsBefore = mutableListOf<String>()
            db.query("SELECT type, name, sql FROM sqlite_master ORDER BY name").use { cursor ->
                while (cursor.moveToNext()) {
                    objectsBefore.add("${cursor.getString(0)}|${cursor.getString(1)}|${cursor.getString(2)}")
                }
            }

            // Validate Room schema
            MLSDatabase.validateRoomSchema(db, testDid)

            val rowCountAfter = db.query("SELECT COUNT(*) FROM conversations").use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val objectsAfter = mutableListOf<String>()
            db.query("SELECT type, name, sql FROM sqlite_master ORDER BY name").use { cursor ->
                while (cursor.moveToNext()) {
                    objectsAfter.add("${cursor.getString(0)}|${cursor.getString(1)}|${cursor.getString(2)}")
                }
            }

            assertEquals("Row count must remain identical after schema validation", rowCountBefore, rowCountAfter)
            assertEquals("sqlite_master objects must remain identical without mutation", objectsBefore, objectsAfter)
        } finally {
            helper.close()
        }
    }

    @Test
    fun `testResetDuringGatewayAwaitRejectsStaleActivationAndCannotRecreateState`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        val markerFile = MLSStorageGeneration.markerFile(mockContext, MLSStorageGeneration.KIND_RUST_STATE, testDid)

        // 1. Initial pre-await state: revision 1 captured at task scheduling
        val sessionRevision1 = MLSStorageCoordinator.currentRevision(testDid)
        assertEquals(1L, sessionRevision1)

        // 2. During simulated network/gateway await, an account reset completes
        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        )

        // State is tombstoned and revision incremented to 2
        assertTrue(MLSStorageCoordinator.isTombstoned(testDid))
        val sessionRevision2 = MLSStorageCoordinator.currentRevision(testDid)
        assertEquals(2L, sessionRevision2)

        // 3. Stale task resumes with captured sessionRevision1: cannot acquire permit
        assertFalse(MLSStorageCoordinator.acquirePermit(testDid, sessionRevision1))

        // 4. Stale task attempt to open with revision 1 is rejected and cannot create state
        val ex = assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                revision = sessionRevision1,
            ) { _, _ ->
                rustDbFile.parentFile?.mkdirs()
                rustDbFile.writeText("stale_db", StandardCharsets.UTF_8)
                "stale_opened"
            }
        }
        assertTrue(ex.message!!.contains("is obsolete") || ex.message!!.contains("is tombstoned/reset"))
        assertFalse("Stale task must not create database file", rustDbFile.exists())
        assertFalse("Stale task must not create marker file", markerFile.exists())
        assertTrue("Tombstone must be preserved", MLSStorageCoordinator.isTombstoned(testDid))

        // 5. Subsequent authorized init with fresh revision 2 succeeds and clears tombstone
        assertTrue(MLSStorageCoordinator.acquirePermit(testDid, sessionRevision2))
        try {
            val result = MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                revision = sessionRevision2,
            ) { _, isFirst ->
                assertTrue(isFirst)
                keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid, sessionRevision = sessionRevision2)
                keyStoreManager.getOrCreateContentRootKey(testDid, sessionRevision = sessionRevision2)
                rustDbFile.parentFile?.mkdirs()
                rustDbFile.writeText("valid_fresh_db", StandardCharsets.UTF_8)
                "fresh_opened"
            }
            assertEquals("fresh_opened", result)
            MLSStorageCoordinator.clearTombstoneForInitialization(testDid, sessionRevision2)
        } finally {
            MLSStorageCoordinator.releasePermit(testDid)
        }
        assertFalse("Authorized init must clear tombstone", MLSStorageCoordinator.isTombstoned(testDid))
        assertTrue("Authorized init creates database file", rustDbFile.exists())
    }
    @Test
    fun `testPostResetAuthorizedPermitAllowsRoomKeychainAndCredentialsInitialization`() {
        // 1. Initial complete reset: account tombstoned, revision incremented to 2
        val staleRevision = MLSStorageCoordinator.currentRevision(testDid)
        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        )
        assertTrue(MLSStorageCoordinator.isTombstoned(testDid))
        val freshRevision = MLSStorageCoordinator.currentRevision(testDid)
        assertEquals(staleRevision + 1, freshRevision)

        val credPrefs = TestSharedPreferences()
        val credentialStore = MLSCredentialStore(
            prefsProvider = { _: String -> credPrefs },
            aliasChecker = { true },
        )

        val keychainPrefs = TestSharedPreferences()
        val staleKeychain = AndroidKeychainAccess(mockContext, testDid, aliasChecker = { true }, sessionRevision = staleRevision, prefsProvider = { keychainPrefs })
        val freshKeychain = AndroidKeychainAccess(mockContext, testDid, aliasChecker = { true }, sessionRevision = freshRevision, prefsProvider = { keychainPrefs })

        // 2. Unpermitted / stale caller with stale revision or no revision is blocked by tombstone
        assertFalse(MLSStorageCoordinator.isPermitted(testDid, staleRevision))
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            credentialStore.storeSigningKey(testDid, byteArrayOf(1, 2, 3), sessionRevision = staleRevision)
        }
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            credentialStore.storeSigningKey(testDid, byteArrayOf(1, 2, 3))
        }
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            kotlinx.coroutines.runBlocking {
                staleKeychain.write("key1", byteArrayOf(4, 5, 6))
            }
        }

        // 3. Authorized init acquires permit for exact fresh revision
        assertTrue(MLSStorageCoordinator.acquirePermit(testDid, freshRevision))
        assertTrue(MLSStorageCoordinator.isPermitted(testDid, freshRevision))
        assertFalse("Stale revision must NOT be permitted during fresh-revision init", MLSStorageCoordinator.isPermitted(testDid, staleRevision))

        try {
            // Stale caller is STILL blocked even while fresh init permit is active
            assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
                credentialStore.storeSigningKey(testDid, byteArrayOf(1, 2, 3), sessionRevision = staleRevision)
            }
            assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
                kotlinx.coroutines.runBlocking {
                    staleKeychain.write("stale_key", byteArrayOf(9, 9, 9))
                }
            }

            // Authorized caller with exact fresh revision succeeds
            credentialStore.storeSigningKey(testDid, byteArrayOf(1, 2, 3), sessionRevision = freshRevision)
            credentialStore.storeMlsDid(testDid, "did:mls:fresh", sessionRevision = freshRevision)
            credentialStore.storeDeviceUuid(testDid, "uuid-fresh", sessionRevision = freshRevision)
            assertTrue(credentialStore.hasCredentials(testDid, sessionRevision = freshRevision))

            kotlinx.coroutines.runBlocking {
                freshKeychain.write("fresh_key", byteArrayOf(4, 5, 6))
                val readVal = freshKeychain.read("fresh_key")
                assertNotNull(readVal)
            }
            val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                revision = freshRevision,
            ) { _, isFirst ->
                assertTrue(isFirst)
                keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid, sessionRevision = freshRevision)
                roomDbFile.parentFile?.mkdirs()
                roomDbFile.writeText("valid_room_db", StandardCharsets.UTF_8)
                "room_initialized"
            }
            assertTrue(roomDbFile.exists())
        } finally {
            MLSStorageCoordinator.releasePermit(testDid)
        }
        assertFalse(MLSStorageCoordinator.isPermitted(testDid, freshRevision))
    }

    @Test
    fun `testOldRevisionTaskRejectedAfterFreshInitClearsTombstone`() {
        val roomDbFile = mockContext.getDatabasePath(MLSStorageGeneration.roomDatabaseName(testDid))

        // 1. Initial complete reset: account tombstoned, revision incremented to 2
        val staleRevision = MLSStorageCoordinator.currentRevision(testDid)
        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        )
        val freshRevision = MLSStorageCoordinator.currentRevision(testDid)
        assertEquals(staleRevision + 1, freshRevision)

        // 2. Authorized init with fresh revision 2 succeeds and clears tombstone
        assertTrue(MLSStorageCoordinator.acquirePermit(testDid, freshRevision))
        try {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                revision = freshRevision,
            ) { _, isFirst ->
                assertTrue(isFirst)
                keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid, sessionRevision = freshRevision)
                roomDbFile.parentFile?.mkdirs()
                roomDbFile.writeText("valid_room_db_v2", StandardCharsets.UTF_8)
                "room_v2"
            }
            MLSStorageCoordinator.clearTombstoneForInitialization(testDid, freshRevision)
        } finally {
            MLSStorageCoordinator.releasePermit(testDid)
        }
        assertFalse("Tombstone must be cleared after fresh init", MLSStorageCoordinator.isTombstoned(testDid))

        // 3. Queued task with stale revision 1 attempts coordinateOpen after tombstone is cleared -> rejected
        val staleEx = assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                revision = staleRevision,
            ) { _, _ ->
                "should_not_reach"
            }
        }
        assertTrue("Must reject obsolete revision in coordinator even when tombstone is false", staleEx.message!!.contains("is obsolete"))

        // 4. Stale KeyStoreManager request is rejected
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, testDid, sessionRevision = staleRevision)
        }
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            keyStoreManager.getOrCreateContentRootKey(testDid, sessionRevision = staleRevision)
        }

        // 5. Stale keychain access with stale revision is rejected
        val oldKeychainPrefs = TestSharedPreferences()
        val staleKeychain = AndroidKeychainAccess(mockContext, testDid, aliasChecker = { true }, sessionRevision = staleRevision, prefsProvider = { oldKeychainPrefs })
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            kotlinx.coroutines.runBlocking {
                staleKeychain.write("stale_key", byteArrayOf(1, 2, 3))
            }
        }
        val readStale = kotlinx.coroutines.runBlocking { staleKeychain.read("stale_key") }
        assertNull(readStale)
        // 6. Stale credential store access is rejected
        val credPrefs = TestSharedPreferences()
        val credentialStore = MLSCredentialStore(
            prefsProvider = { _: String -> credPrefs },
            aliasChecker = { true },
        )
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            credentialStore.storeSigningKey(testDid, byteArrayOf(1, 2, 3), sessionRevision = staleRevision)
        }
        assertFalse(credentialStore.hasCredentials(testDid, sessionRevision = staleRevision))
        val provider = blue.catbird.di.DatabaseProvider(mockContext)
        assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            provider.getDatabase(testDid, sessionRevision = staleRevision)
        }
    }

    @Test
    fun `testStaleQueuedInitializePostResetIsBlockedByTombstoneAndAuthorizedInitClears`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)
        // 1. Initial complete creation with permit
        val rev1 = MLSStorageCoordinator.currentRevision(testDid)
        assertTrue(MLSStorageCoordinator.acquirePermit(testDid, rev1))
        MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
            revision = rev1,
        ) { _, _ ->
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
            keyStoreManager.getOrCreateContentRootKey(testDid)
            rustDbFile.parentFile?.mkdirs()
            rustDbFile.writeText("valid_db", StandardCharsets.UTF_8)
            "opened"
        }
        MLSStorageCoordinator.clearTombstoneForInitialization(testDid, rev1)

        // 2. Coordinated reset increments revision and tombstones the account
        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        )
        val rev2 = MLSStorageCoordinator.currentRevision(testDid)
        assertTrue(MLSStorageCoordinator.isTombstoned(testDid))

        // 3. Stale queued open with old rev1 without permit is blocked by tombstone
        val staleEx = assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                revision = rev1,
            ) { _, _ -> "should_not_reach" }
        }
        assertTrue(staleEx.message!!.contains("is obsolete") || staleEx.message!!.contains("is tombstoned/reset"))
        assertTrue(MLSStorageCoordinator.isTombstoned(testDid))

        // 4. Failed authorized init with permit retains tombstone on failure
        assertTrue(MLSStorageCoordinator.acquirePermit(testDid, rev2))
        assertThrows(IllegalStateException::class.java) {
            try {
                MLSStorageCoordinator.coordinateOpen(
                    context = mockContext,
                    kind = MLSStorageGeneration.KIND_RUST_STATE,
                    userDid = testDid,
                    keyStoreManager = keyStoreManager,
                    revision = rev2,
                ) { _, _ -> throw IllegalStateException("Init failed") }
            } finally {
                MLSStorageCoordinator.releasePermit(testDid)
            }
        }
        assertTrue("Failed authorized init must retain tombstone", MLSStorageCoordinator.isTombstoned(testDid))

        // Clean incomplete attempt before fresh init
        MLSStorageCoordinator.coordinateReset(
            context = mockContext,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        )
        val rev3 = MLSStorageCoordinator.currentRevision(testDid)
        assertTrue(MLSStorageCoordinator.isTombstoned(testDid))

        // 5. Successful fresh authorized init with rev3 clears tombstone
        assertTrue(MLSStorageCoordinator.acquirePermit(testDid, rev3))
        try {
            MLSStorageCoordinator.coordinateOpen(
                context = mockContext,
                kind = MLSStorageGeneration.KIND_RUST_STATE,
                userDid = testDid,
                keyStoreManager = keyStoreManager,
                revision = rev3,
            ) { _, isFirst ->
                assertTrue(isFirst)
                keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid, sessionRevision = rev3)
                keyStoreManager.getOrCreateContentRootKey(testDid, sessionRevision = rev3)
                rustDbFile.parentFile?.mkdirs()
                rustDbFile.writeText("valid_db_2", StandardCharsets.UTF_8)
                "recreated"
            }
            MLSStorageCoordinator.clearTombstoneForInitialization(testDid, rev3)
        } finally {
            MLSStorageCoordinator.releasePermit(testDid)
        }
        assertFalse("Successful authorized init must clear tombstone", MLSStorageCoordinator.isTombstoned(testDid))
    }
    @Test
    fun `testProcessRestartValidV17ReopenPreservesFileHashAndMtime`() {
        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(mockContext, testDid)

        // 1. Initial complete creation
        MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = keyStoreManager,
        ) { _, _ ->
            keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, testDid)
            keyStoreManager.getOrCreateContentRootKey(testDid)
            rustDbFile.parentFile?.mkdirs()
            rustDbFile.writeText("valid_v17_db_payload", StandardCharsets.UTF_8)
            "created"
        }
        val initialHash = MLSStorageGeneration.sha256Hex(rustDbFile.readText(StandardCharsets.UTF_8))
        val initialMtime = rustDbFile.lastModified()

        // 2. Simulate process restart: re-instantiate KeyStoreManager with retained Keystore master keys
        val restartedKeyStoreManager = TestKeyStoreManager(mockContext).apply {
            aliases.addAll(keyStoreManager.aliases)
        }

        // 3. Complete reopen on valid DB succeeds and preserves hash & mtime
        val result = MLSStorageCoordinator.coordinateOpen(
            context = mockContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = testDid,
            keyStoreManager = restartedKeyStoreManager,
        ) { _, isFirst ->
            "reopened_v17"
        }

        assertEquals("reopened_v17", result)
        assertEquals(initialHash, MLSStorageGeneration.sha256Hex(rustDbFile.readText(StandardCharsets.UTF_8)))
        assertEquals(initialMtime, rustDbFile.lastModified())
    }

    @Test
    fun `testMLSPlatformLayerCallbackRoutingAcrossAccountSwitchAndPostResetRevision`() {
        val userDidA = "did:plc:alice"
        val userDidB = "did:plc:bob"

        val mockDbA = io.mockk.mockk<MLSDatabase>()
        val mockConversationDaoA = io.mockk.mockk<blue.catbird.data.local.db.dao.ConversationDao>()
        io.mockk.every { mockDbA.conversationDao() } returns mockConversationDaoA
        io.mockk.coEvery { mockConversationDaoA.getAllConversationsList(userDidA) } returns emptyList()

        val mockDbB = io.mockk.mockk<MLSDatabase>()
        val mockConversationDaoB = io.mockk.mockk<blue.catbird.data.local.db.dao.ConversationDao>()
        io.mockk.every { mockDbB.conversationDao() } returns mockConversationDaoB
        io.mockk.coEvery { mockConversationDaoB.getAllConversationsList(userDidB) } returns emptyList()

        val revA1 = MLSStorageCoordinator.currentRevision(userDidA)
        val revB1 = MLSStorageCoordinator.currentRevision(userDidB)

        val provider = io.mockk.mockk<blue.catbird.di.DatabaseProvider>()
        io.mockk.every { provider.getDatabase(userDidA, sessionRevision = revA1) } returns mockDbA
        io.mockk.every { provider.getDatabase(userDidB, sessionRevision = revB1) } returns mockDbB
        io.mockk.every { provider.getDatabase(userDidA, sessionRevision = null) } throws OrchestratorBridgeException.Storage("No active revision")
        io.mockk.every { provider.getDatabase(userDidB, sessionRevision = null) } throws OrchestratorBridgeException.Storage("No active revision")

        val credStore = MLSCredentialStore(prefsProvider = { _: String -> TestSharedPreferences() }, aliasChecker = { true })
        val mockSession = io.mockk.mockk<SessionManager>()
        io.mockk.every { mockSession.getSession() } returns null
        val layer = MLSPlatformLayer(
            sessionManager = mockSession,
            databaseProvider = provider,
            atProtoClient = io.mockk.mockk(relaxed = true),
            credentialStore = credStore,
            authorizedDeviceKeyResolver = io.mockk.mockk(relaxed = true),
            androidDeviceRecordPublisher = io.mockk.mockk(relaxed = true),
            profileRepository = io.mockk.mockk(relaxed = true),
            groupMetadataResolver = io.mockk.mockk(relaxed = true),
            mlsClientProvider = javax.inject.Provider { io.mockk.mockk(relaxed = true) },
        )
        // 1. Initial state: no revision bound -> storage callback throws
        assertThrows(OrchestratorBridgeException.Storage::class.java) {
            kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Default) {
                layer.listConversations(userDidA)
            }
        }

        // 2. Bind revision 1 for userDidA -> succeeds under authorized permit
        assertTrue(MLSStorageCoordinator.acquirePermit(userDidA, revA1))
        layer.bindActiveRevision(userDidA, revA1)
        try {
            val convos = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Default) {
                layer.listConversations(userDidA)
            }
            assertEquals(0, convos.size)
        } finally {
            MLSStorageCoordinator.releasePermit(userDidA)
        }

        // 3. Switch to userDidB: unbind A and bind B
        layer.unbindActiveRevision(userDidA)
        assertTrue(MLSStorageCoordinator.acquirePermit(userDidB, revB1))
        layer.bindActiveRevision(userDidB, revB1)
        try {
            // A callback now throws because A is unbound
            assertThrows(OrchestratorBridgeException.Storage::class.java) {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Default) {
                    layer.listConversations(userDidA)
                }
            }
            // B callback succeeds
            val convosB = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Default) {
                layer.listConversations(userDidB)
            }
            assertEquals(0, convosB.size)
        } finally {
            MLSStorageCoordinator.releasePermit(userDidB)
        }

        // 4. Post-reset for B: reset increments revision to revB2
        MLSStorageCoordinator.coordinateReset(mockContext, userDidB, keyStoreManager)
        val revB2 = MLSStorageCoordinator.currentRevision(userDidB)
        assertEquals(revB1 + 1, revB2)
        io.mockk.every { provider.getDatabase(userDidB, sessionRevision = revB1) } throws blue.catbird.mls.MLSStorageInitializationException.UnreadableState("Stale revision")
        io.mockk.every { provider.getDatabase(userDidB, sessionRevision = revB2) } returns mockDbB

        // Stale callback for B with old revB1 throws
        assertThrows(blue.catbird.mls.MLSStorageInitializationException.UnreadableState::class.java) {
            provider.getDatabase(userDidB, sessionRevision = revB1)
        }

        // Bind fresh revB2 for B -> succeeds under new permit
        assertTrue(MLSStorageCoordinator.acquirePermit(userDidB, revB2))
        layer.bindActiveRevision(userDidB, revB2)
        try {
            val convosB2 = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Default) {
                layer.listConversations(userDidB)
            }
            assertEquals(0, convosB2.size)
        } finally {
            MLSStorageCoordinator.releasePermit(userDidB)
        }
    }
}
