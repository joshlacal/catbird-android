package blue.catbird.mls

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import blue.catbird.crypto.KeyStoreManager
import org.junit.Assert.assertArrayEquals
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
        val rootDir = tempFolder.newFolder("catbird_test_root")
        mockContext = TestContext(rootDir)
        keyStoreManager = TestKeyStoreManager(mockContext)
    }

    @Test
    fun `testExactGenerationIdentifiersContainSuffixedTokens`() {
        assertEquals("mls-state-clean-v2-openmls-v09", MLSStorageGeneration.TOKEN)
        assertEquals("clean-v2-openmls-v09", MLSStorageGeneration.KEY_SUFFIX)
        assertEquals("mls-state-clean-v2-openmls-v09", MLSStorageGeneration.RUST_STORAGE_DIR)
        assertEquals("mls_database_clean_v2_openmls_v09", MLSStorageGeneration.ROOM_DB_PREFIX)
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
        val completeRecord = MLSInitializationRecord(
            generationToken = MLSStorageGeneration.TOKEN,
            attemptUuid = "attempt-uuid-1234",
            userDid = testDid,
            databaseKind = MLSStorageGeneration.KIND_RUST_STATE,
            databasePathHash = MLSStorageGeneration.databasePathHash(rustDbFile),
            state = "complete",
            createdAtMs = System.currentTimeMillis() - 1000,
            completedAtMs = System.currentTimeMillis(),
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
        val prefs = mockContext.getSharedPreferences(MLSStorageGeneration.SECURE_PREFS_FILE, Context.MODE_PRIVATE)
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
        val prefs = mockContext.getSharedPreferences(MLSStorageGeneration.SECURE_PREFS_FILE, Context.MODE_PRIVATE)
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

    // Mock Context for testing filesystem and SharedPreferences
    private open class TestContext(private val rootDir: File) : android.content.ContextWrapper(null) {
        private val prefsMap = mutableMapOf<String, SharedPreferences>()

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

    private class TestKeyStoreManager(private val ctx: Context) : KeyStoreManager(ctx) {
        override fun getSecurePreferences(): SharedPreferences =
            ctx.getSharedPreferences(MLSStorageGeneration.SECURE_PREFS_FILE, Context.MODE_PRIVATE)

        override fun openContentRootPrefs(userDid: String): SharedPreferences =
            ctx.getSharedPreferences(MLSStorageGeneration.contentRootPrefsName(userDid), Context.MODE_PRIVATE)
    }

    private class TestSharedPreferences : SharedPreferences {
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
}
