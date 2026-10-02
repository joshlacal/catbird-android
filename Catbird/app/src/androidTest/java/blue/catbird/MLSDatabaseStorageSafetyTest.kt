package blue.catbird

import android.content.Context
import android.util.Base64
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.data.local.db.MLSDatabase
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Storage safety regression tests for MLSDatabase with SQLCipher encryption.
 *
 * Verifies:
 * 1. Real SQLCipher encryption successful write and read round-trip across reopen.
 * 2. Non-destructive open failure: opening a database with an invalid/mismatched encryption key
 *    must throw an error without wiping/deleting the existing database file, without deleting
 *    the stored keystore key, and without caching a corrupt/failed instance.
 * 3. Preservation of existing data: when the correct key is provided later, the database can
 *    be successfully opened and its pre-existing data is intact.
 * 4. Missing migration failure: missing migration must throw IllegalStateException without
 *    destructive fallback, preserving existing database file and data.
 *
 * SAFETY INVARIANT: Uses ONLY dedicated synthetic DIDs (`did:synthetic:...`). Never accesses,
 * modifies, or deletes real user accounts, real databases, or Android Keystore master keys.
 */
@RunWith(AndroidJUnit4::class)
class MLSDatabaseStorageSafetyTest {

    private lateinit var context: Context
    private val testDidsToClean = mutableListOf<String>()

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        // Clean up only the dedicated synthetic DIDs created during testing
        for (did in testDidsToClean) {
            try {
                MLSDatabase.close(did)
                val userHash = Base64.encodeToString(
                    did.toByteArray(),
                    Base64.URL_SAFE or Base64.NO_WRAP
                ).replace("/", "_").replace("+", "-").replace("=", "").take(64)
                val dbName = "mls_database_${userHash}.db"
                context.deleteDatabase(dbName)
                KeyStoreManager(context).deleteDatabaseKey(did)
            } catch (_: Exception) {
                // Ignore cleanup errors for synthetic test data
            }
        }
        testDidsToClean.clear()
    }

    private fun registerSyntheticDid(did: String): String {
        testDidsToClean.add(did)
        return did
    }

    @Test
    fun testRealSqlCipherSuccessfulRoundTrip() {
        val syntheticDid = registerSyntheticDid("did:synthetic:test-roundtrip-${UUID.randomUUID()}")

        // 1. Create database instance via MLSDatabase.create
        val db = MLSDatabase.create(context, syntheticDid)
        assertTrue("Database should be open after creation", db.isOpen)

        // 2. Perform write operation on encrypted database
        val writableDb = db.openHelper.writableDatabase
        writableDb.execSQL("CREATE TABLE IF NOT EXISTS test_roundtrip (id INTEGER PRIMARY KEY, payload TEXT)")
        writableDb.execSQL("INSERT INTO test_roundtrip (id, payload) VALUES (1, 'roundtrip_payload_verified')")

        val cursor = writableDb.query("SELECT payload FROM test_roundtrip WHERE id = 1")
        assertTrue("Cursor should return written record", cursor.moveToFirst())
        assertEquals("roundtrip_payload_verified", cursor.getString(0))
        cursor.close()

        // 3. Close database cleanly
        MLSDatabase.close(syntheticDid)

        // 4. Reopen database via MLSDatabase.create and verify data survived
        val reopenedDb = MLSDatabase.create(context, syntheticDid)
        assertTrue("Reopened database should be open", reopenedDb.isOpen)

        val reopenedCursor = reopenedDb.openHelper.readableDatabase.query("SELECT payload FROM test_roundtrip WHERE id = 1")
        assertTrue("Persisted data must be readable after reopening", reopenedCursor.moveToFirst())
        assertEquals("roundtrip_payload_verified", reopenedCursor.getString(0))
        reopenedCursor.close()

        MLSDatabase.close(syntheticDid)
    }

    @Test
    fun testNonDestructiveOpenFailure_wrongKeyPreservesFileAndKey_permitsLaterReopen() {
        val syntheticDid = registerSyntheticDid("did:synthetic:safety-wrongkey-${UUID.randomUUID()}")

        val userHash = Base64.encodeToString(
            syntheticDid.toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP
        ).replace("/", "_").replace("+", "-").replace("=", "").take(64)
        val dbName = "mls_database_${userHash}.db"
        val dbFile = context.getDatabasePath(dbName)

        // Ensure clean initial state for this synthetic DID
        MLSDatabase.close(syntheticDid)
        context.deleteDatabase(dbName)
        val keyStoreManager = KeyStoreManager(context)
        keyStoreManager.deleteDatabaseKey(syntheticDid)

        // 1. Create an isolated encrypted SQLCipher database directly with a known test key.
        // Use defensive copy: SupportOpenHelperFactory may zero/wipe key buffers on open.
        val correctKey = ByteArray(32) { (it + 1).toByte() }
        System.loadLibrary("sqlcipher")
        val initialFactory = SupportOpenHelperFactory(correctKey.clone())
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE test_canary (id INTEGER PRIMARY KEY, canary TEXT)")
                    db.execSQL("INSERT INTO test_canary (id, canary) VALUES (1, 'canary_data_must_survive')")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()
        val initialHelper = initialFactory.create(helperConfig)
        val initialDb = initialHelper.writableDatabase
        initialDb.close()
        initialHelper.close()

        assertTrue("Pre-encrypted database file must exist", dbFile.exists())
        val originalFileLength = dbFile.length()
        assertTrue("Pre-encrypted database file must not be empty", originalFileLength > 0)

        // 2. Establish a mismatched (wrong) key in KeyStoreManager for syntheticDid
        val wrongKey = keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        assertFalse("Wrong key in Keystore must not match correct key", wrongKey.contentEquals(correctKey))

        // 3a. Attempt to open via MLSDatabase.create with the wrong key.
        // Under safety contract: MUST fail and throw an exception.
        // (Production currently catches Exception, wipes the file and key, and creates a fresh empty DB).
        assertThrows(
            "MLSDatabase.create must throw when opened with mismatched encryption key",
            SQLiteNotADatabaseException::class.java
        ) {
            MLSDatabase.create(context, syntheticDid)
        }
        // 3b. Prove failed MLSDatabase handle is NOT cached: open AGAIN via MLSDatabase.create and fail AGAIN.
        // (Testing directly through MLSDatabase.create, not direct factory reopen alone, to ensure no
        // unverified or broken handle is retained in MLSDatabase.instances).
        assertThrows(
            "MLSDatabase.create must throw again on second call, proving failed handle is not cached in instances map",
            SQLiteNotADatabaseException::class.java
        ) {
            MLSDatabase.create(context, syntheticDid)
        }
        // 4. File must be preserved (NOT deleted and NOT truncated)
        assertTrue("Database file must still exist after failed open", dbFile.exists())
        assertTrue("Database file must retain content and not be truncated to 0", dbFile.length() > 0)

        // 5. Stored key in KeyStoreManager must NOT be deleted
        val keyAfterFailure = keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        assertArrayEquals("Key in KeyStoreManager must not be deleted or replaced", wrongKey, keyAfterFailure)

        // 6. Existing data must survive: reopening with fresh factory and correct key copy must succeed and read canary.
        // Constructs a fresh factory with a defensive copy of correctKey (not reusing previous factory whose key buffer was wiped on open).
        // Uses real canary read proving preservation, rather than relying solely on file length or an empty/no-op Room migration callback.
        val reopenFactory = SupportOpenHelperFactory(correctKey.clone())
        val reopenHelper = reopenFactory.create(helperConfig)
        val reopenedDb = reopenHelper.writableDatabase
        val cursor = reopenedDb.query("SELECT canary FROM test_canary WHERE id = 1")
        assertTrue("Original canary record must survive non-destructive open failure", cursor.moveToFirst())
        assertEquals("canary_data_must_survive", cursor.getString(0))
        cursor.close()
        reopenedDb.close()
        reopenHelper.close()
    }

    @Test
    fun testMissingMigration_failsPreservingData() {
        val syntheticDid = registerSyntheticDid("did:synthetic:safety-migration-${UUID.randomUUID()}")

        val userHash = Base64.encodeToString(
            syntheticDid.toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP
        ).replace("/", "_").replace("+", "-").replace("=", "").take(64)
        val dbName = "mls_database_${userHash}.db"
        val dbFile = context.getDatabasePath(dbName)

        MLSDatabase.close(syntheticDid)
        context.deleteDatabase(dbName)
        val keyStoreManager = KeyStoreManager(context)
        keyStoreManager.deleteDatabaseKey(syntheticDid)

        val key = keyStoreManager.getOrCreateDatabaseKey(syntheticDid)
        System.loadLibrary("sqlcipher")
        val factory = SupportOpenHelperFactory(key.clone())

        // 1. Create a database file at schema version 1 with canary data
        val helperConfigV1 = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE test_migration_canary (id INTEGER PRIMARY KEY, canary TEXT)")
                    db.execSQL("INSERT INTO test_migration_canary (id, canary) VALUES (1, 'migration_canary_intact')")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()
        val helperV1 = factory.create(helperConfigV1)
        val dbV1 = helperV1.writableDatabase
        dbV1.close()
        helperV1.close()

        assertTrue("Database file must exist at version 1", dbFile.exists())

        // 2. Attempt to open via Room database builder targeting version 17 without migration from 1 to 2.
        // Because fallbackToDestructiveMigration was removed, Room must throw IllegalStateException and NOT wipe data.
        assertThrows(
            "Missing migration must throw IllegalStateException when destructive fallback is disabled",
            IllegalStateException::class.java
        ) {
            MLSDatabase.create(context, syntheticDid)
        }

        // 3. Verify file still exists and canary data is preserved
        assertTrue("Database file must still exist after migration failure", dbFile.exists())

        val reopenFactory = SupportOpenHelperFactory(key.clone())
        val reopenHelper = reopenFactory.create(helperConfigV1)
        val reopenedDb = reopenHelper.writableDatabase
        val cursor = reopenedDb.query("SELECT canary FROM test_migration_canary WHERE id = 1")
        assertTrue("Canary data must survive missing migration failure", cursor.moveToFirst())
        assertEquals("migration_canary_intact", cursor.getString(0))
        cursor.close()
        reopenedDb.close()
        reopenHelper.close()
    }
}
