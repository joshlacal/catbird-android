package blue.catbird.mls

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.data.local.db.MLSDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets

@RunWith(AndroidJUnit4::class)
class MLSStorageCutoverInstrumentedTest {

    private lateinit var context: Context
    private lateinit var keyStoreManager: KeyStoreManager
    private val testDid = "did:plc:instrumentedtestuser123456"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        keyStoreManager = KeyStoreManager(context)
        // Clean up test account state before running
        MLSDatabase.deleteDatabase(context, testDid)
    }

    @Test
    fun testCleanGenerationRoomDatabase_SQLCipherEncrypted_ColdRestart_and_Reset() {
        val normalizedDid = MLSStorageGeneration.normalizeDid(testDid)
        val expectedDbName = MLSStorageGeneration.roomDatabaseName(normalizedDid)
        val dbFile = context.getDatabasePath(expectedDbName)

        // 1. Build and open database under clean generation
        val db = MLSDatabase.create(context, testDid)
        assertNotNull(db)

        // Verify database file exists
        assertTrue("Database file should exist after create()", dbFile.exists())

        // 2. Validate SQLCipher header is encrypted (not plaintext "SQLite format 3")
        val headerBytes = ByteArray(16)
        FileInputStream(dbFile).use { fis ->
            fis.read(headerBytes)
        }
        val headerString = String(headerBytes, StandardCharsets.US_ASCII)
        assertFalse("SQLCipher database should be encrypted, not plaintext SQLite", headerString.startsWith("SQLite format 3"))

        // 3. Validate PRAGMA cipher_version is queryable
        val sdb = db.openHelper.writableDatabase
        var cipherVersion: String? = null
        sdb.query("PRAGMA cipher_version").use { cursor ->
            if (cursor.moveToFirst()) {
                cipherVersion = cursor.getString(0)
            }
        }
        assertNotNull("PRAGMA cipher_version should return SQLCipher version", cipherVersion)
        assertTrue("cipher_version should not be blank", cipherVersion!!.isNotBlank())

        // 4. Verify initialization marker is complete
        val markerFile = MLSStorageGeneration.markerFile(context, MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)
        assertTrue("Marker file must exist", markerFile.exists())
        val marker = MLSInitializationRecord.fromJson(markerFile.readText(StandardCharsets.UTF_8))
        assertEquals(MLSStorageGeneration.TOKEN, marker.generationToken)
        assertEquals("complete", marker.state)
        assertEquals(MLSStorageGeneration.KIND_ROOM_DB, marker.databaseKind)
        assertEquals(normalizedDid, marker.userDid)

        // 5. Cold restart: close and reopen database
        MLSDatabase.close(testDid)
        val reopenedDb = MLSDatabase.create(context, testDid)
        assertNotNull(reopenedDb)
        val reopenedSdb = reopenedDb.openHelper.writableDatabase
        reopenedSdb.query("SELECT count(*) FROM sqlite_master").use { cursor ->
            assertTrue(cursor.moveToFirst())
        }

        // 6. Explicit reset: deletes clean database, sidecars, keys, and marker
        MLSDatabase.deleteDatabase(context, testDid)
        assertFalse("Database file should be deleted after reset", dbFile.exists())
        assertFalse("WAL sidecar should be deleted after reset", File("${dbFile.path}-wal").exists())
        assertFalse("SHM sidecar should be deleted after reset", File("${dbFile.path}-shm").exists())
        assertFalse("Marker file should be deleted after reset", markerFile.exists())
        assertFalse("Database key should be deleted after reset", keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, normalizedDid))
    }
}
