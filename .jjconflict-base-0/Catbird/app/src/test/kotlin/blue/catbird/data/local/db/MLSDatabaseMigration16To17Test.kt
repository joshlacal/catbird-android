package blue.catbird.data.local.db

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSDatabaseMigration16To17Test {
    private lateinit var context: Context
    private val databaseName = "migration-16-17.db"

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    @Test
    fun `migration installs owner scoped aliases and preserves message crypto binding fallback`() {
        val groupId = byteArrayOf(0x01, 0x02, 0x03)
        open(version = 16) { db ->
            db.execSQL(
                """
                CREATE TABLE conversations (
                    conversationID TEXT NOT NULL PRIMARY KEY,
                    currentUserDID TEXT NOT NULL,
                    groupId BLOB NOT NULL,
                    epoch INTEGER NOT NULL,
                    lastKnownResetGeneration INTEGER NOT NULL DEFAULT 0,
                    pendingResetGeneration INTEGER,
                    pendingNewGroupId TEXT
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE UNIQUE INDEX index_conversations_groupId ON conversations(groupId)",
            )
            db.execSQL(
                """
                CREATE TABLE messages (
                    messageID TEXT NOT NULL PRIMARY KEY,
                    currentUserDID TEXT NOT NULL,
                    conversationID TEXT NOT NULL,
                    payload_encrypted BLOB
                )
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO conversations VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(CANONICAL_ID, OWNER_A, groupId, 7L, 5, 6, "040506"),
            )
            db.execSQL(
                "INSERT INTO conversations VALUES (?, ?, ?, ?, ?, NULL, NULL)",
                arrayOf<Any?>(FOURTH_ID, OWNER_B, byteArrayOf(4, 5, 6), 3L, 0),
            )
            db.execSQL(
                "INSERT INTO messages VALUES (?, ?, ?, ?)",
                arrayOf<Any?>("message-1", OWNER_A, CANONICAL_ID, byteArrayOf(9, 8, 7)),
            )
            db.execSQL(
                """
                CREATE TABLE recovery_backoff (
                    conversationId TEXT NOT NULL PRIMARY KEY,
                    failedRejoinCount INTEGER NOT NULL,
                    lastAttemptAtMs INTEGER NOT NULL,
                    quarantinedUntilMs INTEGER
                )
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO recovery_backoff VALUES (?, ?, ?, ?), (?, ?, ?, NULL)",
                arrayOf<Any?>(CANONICAL_ID, 2, 40L, 50L, "orphan", 3, 60L),
            )
            db.execSQL(
                """
                CREATE TABLE recovery_global_state (
                    id INTEGER NOT NULL PRIMARY KEY,
                    lastGlobalRejoinAttemptAtMs INTEGER
                )
                """.trimIndent(),
            )
            db.execSQL("INSERT INTO recovery_global_state VALUES (0, 70)")
            db.execSQL(
                """
                CREATE TABLE pending_local_deletes (
                    conversationId TEXT NOT NULL PRIMARY KEY,
                    groupIdHex TEXT,
                    markedAtMs INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO pending_local_deletes VALUES (?, ?, ?), (?, ?, ?)",
                arrayOf<Any?>(CANONICAL_ID, "010203", 80L, "orphan", "0a0b0c", 90L),
            )
        }

        open(version = 17, migrate = true) { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query(
                """
                SELECT resetGeneration, resetPendingGeneration, resetPendingTargetGroupId
                FROM conversations
                WHERE conversationID = ? AND currentUserDID = ?
                """.trimIndent(),
                arrayOf(CANONICAL_ID, OWNER_A),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(5, cursor.getInt(0))
                assertEquals(6, cursor.getInt(1))
                assertEquals("040506", cursor.getString(2))
            }
            db.query(
                "SELECT conversationID, cryptoBindingConversationID, payload_encrypted FROM messages",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(CANONICAL_ID, cursor.getString(0))
                assertNull(cursor.getString(1))
                assertArrayEquals(byteArrayOf(9, 8, 7), cursor.getBlob(2))
            }
            db.query(
                """
                SELECT failedRejoinCount, lastAttemptAtMs, quarantinedUntilMs
                FROM recovery_backoff
                WHERE ownerUserDID = ? AND conversationId = ?
                """.trimIndent(),
                arrayOf(OWNER_A, CANONICAL_ID),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
                assertEquals(40L, cursor.getLong(1))
                assertEquals(50L, cursor.getLong(2))
            }
            assertEquals(
                1,
                countRows(
                    db,
                    "recovery_backoff",
                    MLSDatabase.QUARANTINED_LEGACY_OWNER,
                ),
            )
            db.query(
                """
                SELECT groupIdHex, markedAtMs
                FROM pending_local_deletes
                WHERE ownerUserDID = ? AND conversationId = ?
                """.trimIndent(),
                arrayOf(OWNER_A, CANONICAL_ID),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("010203", cursor.getString(0))
                assertEquals(80L, cursor.getLong(1))
            }
            assertEquals(
                1,
                countRows(
                    db,
                    "pending_local_deletes",
                    MLSDatabase.QUARANTINED_LEGACY_OWNER,
                ),
            )
            // Two distinct authenticated owners existed in v16, so the global
            // singleton cannot be attributed safely and remains quarantined.
            assertEquals(
                1,
                countRows(
                    db,
                    "recovery_global_state",
                    MLSDatabase.QUARANTINED_LEGACY_OWNER,
                ),
            )
            assertEquals(0, countRows(db, "recovery_global_state", OWNER_A))
            assertEquals(0, countRows(db, "recovery_global_state", OWNER_B))

            db.execSQL(
                """
                INSERT INTO conversation_aliases (
                    ownerUserDID, aliasKind, aliasID, canonicalConversationID,
                    groupId, incarnationEpoch, resetGeneration, retiredAt
                ) VALUES (?, 'raw', ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(
                    OWNER_A,
                    "010203",
                    CANONICAL_ID,
                    groupId,
                    7L,
                    0,
                    1234L,
                ),
            )
            db.query(
                """
                SELECT canonicalConversationID, groupId, incarnationEpoch, resetGeneration, retiredAt
                FROM conversation_aliases
                WHERE ownerUserDID = ? AND aliasKind = 'raw' AND aliasID = ?
                """.trimIndent(),
                arrayOf(OWNER_A, "010203"),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(CANONICAL_ID, cursor.getString(0))
                assertArrayEquals(groupId, cursor.getBlob(1))
                assertEquals(7L, cursor.getLong(2))
                assertEquals(0, cursor.getInt(3))
                assertEquals(1234L, cursor.getLong(4))
            }

            assertThrows(SQLiteConstraintException::class.java) {
                db.execSQL(
                    """
                    INSERT INTO conversation_aliases (
                        ownerUserDID, aliasKind, aliasID, canonicalConversationID,
                        groupId, incarnationEpoch, resetGeneration, retiredAt
                    ) VALUES (?, 'raw', ?, ?, ?, ?, ?, NULL)
                    """.trimIndent(),
                    arrayOf<Any?>(OWNER_B, "wrong-owner", CANONICAL_ID, groupId, 7L, 0),
                )
            }

            // The same cryptographic group can exist in another authenticated
            // tenant's projection, but never twice for one tenant.
            db.execSQL(
                """
                INSERT INTO conversations (
                    conversationID, currentUserDID, groupId, epoch,
                    resetGeneration, resetPendingGeneration, resetPendingTargetGroupId
                ) VALUES (?, ?, ?, ?, ?, NULL, NULL)
                """.trimIndent(),
                arrayOf<Any?>(SECOND_ID, OWNER_B, groupId, 7L, 0),
            )
            assertThrows(SQLiteConstraintException::class.java) {
                db.execSQL(
                    """
                    INSERT INTO conversations (
                        conversationID, currentUserDID, groupId, epoch,
                        resetGeneration, resetPendingGeneration, resetPendingTargetGroupId
                    ) VALUES (?, ?, ?, ?, ?, NULL, NULL)
                    """.trimIndent(),
                    arrayOf<Any?>(THIRD_ID, OWNER_A, groupId, 7L, 0),
                )
            }
        }
    }

    @Test
    fun `migration attributes global recovery singleton only to one proven owner`() {
        open(version = 16) { db ->
            db.execSQL(
                """
                CREATE TABLE conversations (
                    conversationID TEXT NOT NULL PRIMARY KEY,
                    currentUserDID TEXT NOT NULL,
                    groupId BLOB NOT NULL,
                    epoch INTEGER NOT NULL,
                    lastKnownResetGeneration INTEGER NOT NULL DEFAULT 0,
                    pendingResetGeneration INTEGER,
                    pendingNewGroupId TEXT
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE UNIQUE INDEX index_conversations_groupId ON conversations(groupId)",
            )
            db.execSQL(
                """
                CREATE TABLE messages (
                    messageID TEXT NOT NULL PRIMARY KEY,
                    currentUserDID TEXT NOT NULL,
                    conversationID TEXT NOT NULL,
                    payload_encrypted BLOB
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE recovery_backoff (
                    conversationId TEXT NOT NULL PRIMARY KEY,
                    failedRejoinCount INTEGER NOT NULL,
                    lastAttemptAtMs INTEGER NOT NULL,
                    quarantinedUntilMs INTEGER
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE recovery_global_state (
                    id INTEGER NOT NULL PRIMARY KEY,
                    lastGlobalRejoinAttemptAtMs INTEGER
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE pending_local_deletes (
                    conversationId TEXT NOT NULL PRIMARY KEY,
                    groupIdHex TEXT,
                    markedAtMs INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO conversations VALUES (?, ?, ?, ?, ?, NULL, NULL)",
                arrayOf<Any?>(CANONICAL_ID, OWNER_A, byteArrayOf(1, 2, 3), 7L, 5),
            )
            db.execSQL("INSERT INTO recovery_global_state VALUES (0, 70)")
        }

        open(version = 17, migrate = true) { db ->
            db.query(
                """
                SELECT lastGlobalRejoinAttemptAtMs
                FROM recovery_global_state
                WHERE ownerUserDID = ? AND id = 0
                """.trimIndent(),
                arrayOf(OWNER_A),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(70L, cursor.getLong(0))
            }
            assertEquals(
                0,
                countRows(
                    db,
                    "recovery_global_state",
                    MLSDatabase.QUARANTINED_LEGACY_OWNER,
                ),
            )
        }
    }

    private fun open(
        version: Int,
        migrate: Boolean = false,
        block: (SupportSQLiteDatabase) -> Unit,
    ) {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(version) {
                        override fun onCreate(db: SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) {
                            if (migrate && oldVersion == 16 && newVersion == 17) {
                                MLSDatabase.MIGRATION_16_17.migrate(db)
                            }
                        }
                    },
                )
                .build(),
        )
        try {
            block(helper.writableDatabase)
        } finally {
            helper.close()
        }
    }

    private fun countRows(
        db: SupportSQLiteDatabase,
        table: String,
        ownerUserDID: String,
    ): Int = db.query(
        "SELECT COUNT(*) FROM $table WHERE ownerUserDID = ?",
        arrayOf(ownerUserDID),
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    private companion object {
        const val OWNER_A = "did:plc:alice"
        const val OWNER_B = "did:plc:bob"
        const val CANONICAL_ID = "11111111-1111-4111-8111-111111111111"
        const val SECOND_ID = "22222222-2222-4222-8222-222222222222"
        const val THIRD_ID = "33333333-3333-4333-8333-333333333333"
        const val FOURTH_ID = "44444444-4444-4444-8444-444444444444"
    }
}
