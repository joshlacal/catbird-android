package blue.catbird.data.local.db

import android.content.Context
import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSDatabaseMigration15To16Test {
    private lateinit var context: Context
    private val databaseName = "migration-15-16.db"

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
    fun `real version upgrade preserves reset row and installs lossless tenant receipt schema`() {
        open(version = 15) { db ->
            db.execSQL(
                """
                CREATE TABLE conversations (
                    conversationID TEXT NOT NULL PRIMARY KEY,
                    resetPending INTEGER NOT NULL,
                    pendingNewGroupId TEXT,
                    pendingResetGeneration INTEGER,
                    needsRejoin INTEGER NOT NULL,
                    unrecoverableLocal INTEGER NOT NULL,
                    isQuarantined INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT INTO conversations VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>("convo-1", 1, "aabbcc", 17, 0, 0, 0, 123_456L),
            )
        }

        open(version = 16, migrate = true) { db ->
            db.query(
                "SELECT pendingNewGroupId, pendingResetGeneration, pendingResetNotifiedAtMs, orchestratorState FROM conversations WHERE conversationID = ?",
                arrayOf("convo-1"),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("aabbcc", cursor.getString(0))
                assertEquals(17, cursor.getInt(1))
                assertEquals(123_456L, cursor.getLong(2))
                assertEquals("reset_pending", cursor.getString(3))
            }

            db.execSQL(
                """
                INSERT INTO sequencer_receipts
                    (tenantKey, convoId, epoch, sequencerTerm, commitHash, sequencerDid, issuedAt, signature)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(
                    "tenant-a", "convo-1", 4, -1L,
                    byteArrayOf(1), "did:web:seq", 99L, byteArrayOf(2),
                ),
            )
            db.execSQL(
                """
                INSERT INTO sequencer_receipts
                    (tenantKey, convoId, epoch, sequencerTerm, commitHash, sequencerDid, issuedAt, signature)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(
                    "tenant-b", "convo-1", 4, -1L,
                    byteArrayOf(1), "did:web:seq", 99L, byteArrayOf(2),
                ),
            )
            db.query("SELECT COUNT(*) FROM sequencer_receipts").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
            }
            db.query(
                "SELECT sequencerTerm FROM sequencer_receipts WHERE tenantKey = ?",
                arrayOf("tenant-a"),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(ULong.MAX_VALUE, cursor.getLong(0).toULong())
            }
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

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                            if (migrate && oldVersion == 15 && newVersion == 16) {
                                MLSDatabase.MIGRATION_15_16.migrate(db)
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
}
