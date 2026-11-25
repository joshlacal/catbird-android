package blue.catbird

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.mls.MLSStorageGeneration
import blue.catbird.mls.MLSStorageInitializationException
import java.util.UUID
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the current Room/SQLCipher generation using a new isolated DID for every test. */
@RunWith(AndroidJUnit4::class)
class MLSDatabaseStorageSafetyTest {
    private lateinit var context: Context
    private lateinit var did: String
    private val kind = MLSStorageGeneration.KIND_ROOM_DB
    private val canary = "isolated-storage-roundtrip"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        did = "did:synthetic:room-safety-${UUID.randomUUID()}"
    }

    @After
    fun tearDown() {
        MLSDatabase.deleteDatabase(context, did)
    }

    private fun createDatabaseWithCanary(): MLSDatabase =
        MLSDatabase.create(context, did).also { database ->
            assertTrue(database.isOpen)
            database.openHelper.writableDatabase.execSQL(
                "INSERT INTO own_commits (commitHash, createdAt) VALUES (?, ?)",
                arrayOf(canary, 42L),
            )
        }

    private fun assertReadableCanary(database: MLSDatabase) {
        database.openHelper.readableDatabase.query(
            "SELECT createdAt FROM own_commits WHERE commitHash = ?", arrayOf(canary),
        ).use { cursor ->
            assertTrue("Original encrypted row is missing", cursor.moveToFirst())
            assertEquals(42L, cursor.getLong(0))
        }
    }

    @Test
    fun testRealSqlCipherSuccessfulRoundTrip() {
        assertReadableCanary(createDatabaseWithCanary())
        MLSDatabase.close(did)
        assertReadableCanary(MLSDatabase.create(context, did))
    }

    @Test
    fun testNonDestructiveOpenFailure_wrongKeyPreservesFileAndKey_permitsLaterReopen() {
        createDatabaseWithCanary()
        MLSDatabase.close(did)
        val marker = MLSStorageGeneration.markerFile(context, kind, did)
        val markerBefore = marker.readBytes()
        val file = MLSStorageGeneration.roomDatabaseFile(context, did)
        val bytesBefore = file.readBytes()
        val keyStore = object : KeyStoreManager(context) {
            fun roomKeyPrefs() = getSecurePreferencesFor(kind, did)
        }
        val prefs = keyStore.roomKeyPrefs()
        val keyName = MLSStorageGeneration.databaseKeyName(kind, did)
        val correctHex = requireNotNull(prefs.getString(keyName, null))
        val wrongHex = (if (correctHex.first() == '0') "1" else "0") + correctHex.substring(1)
        assertTrue(prefs.edit().putString(keyName, wrongHex).commit())

        repeat(2) {
            assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
                MLSDatabase.create(context, did)
            }
        }
        assertArrayEquals("Failed open changed encrypted database", bytesBefore, file.readBytes())
        assertArrayEquals("Failed open changed completion marker", markerBefore, marker.readBytes())
        assertTrue("Stored key was deleted or replaced", wrongHex == prefs.getString(keyName, null))

        assertTrue(prefs.edit().putString(keyName, correctHex).commit())
        assertReadableCanary(MLSDatabase.create(context, did))
    }

    @Test
    fun testMissingMigration_failsPreservingData() {
        val writable = createDatabaseWithCanary().openHelper.writableDatabase
        writable.version = 1
        MLSDatabase.close(did)

        val file = MLSStorageGeneration.roomDatabaseFile(context, did)
        val bytesBefore = file.readBytes()
        val key = requireNotNull(KeyStoreManager(context).getDatabaseKeyFor(kind, did))
        val error = assertThrows(MLSStorageInitializationException.CorruptDatabase::class.java) {
            MLSDatabase.create(context, did)
        }
        assertTrue("Expected stored schema version to be rejected", error.message.orEmpty().contains("schema version"))
        assertArrayEquals("Unsupported version was modified or recreated", bytesBefore, file.readBytes())

        SQLiteDatabase.openDatabase(file.absolutePath, key, null, SQLiteDatabase.OPEN_READONLY, null).use { raw ->
            assertEquals(1, raw.version)
            raw.rawQuery("SELECT createdAt FROM own_commits WHERE commitHash = ?", arrayOf(canary)).use { cursor ->
                assertTrue("Unsupported-version data was lost", cursor.moveToFirst())
                assertEquals(42L, cursor.getLong(0))
            }
        }
    }
}
