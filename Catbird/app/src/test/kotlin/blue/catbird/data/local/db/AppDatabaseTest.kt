package blue.catbird.data.local.db

import android.content.Context
import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.data.local.db.migration.AppDatabaseMigrations
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class AppDatabaseTest {
    private lateinit var db: AppDatabase

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.buildInMemoryDatabase(context)
    }

    @After
    @Throws(IOException::class)
    fun closeDb() {
        db.close()
    }

    @Test
    fun databaseCreationProvidesCachedPostDao() {
        val dao = db.cachedPostDao()
        assertNotNull(dao)
    }

    @Test
    fun databaseCreationProvidesFeedCursorDao() {
        val dao = db.feedCursorDao()
        assertNotNull(dao)
    }

    @Test
    fun databaseIsOpen() {
        db.openHelper.writableDatabase
        assertTrue(db.isOpen)
    }

    @Test
    fun getConversationsUsesCompositeIndexWithoutTempBTreeSortAndAppliesLimit() =
        runTest {
            val ownerDid = "did:plc:indexcheck"
            val dao = db.blueskyConversationDao()
            val entities =
                (1..260).map { idx ->
                    BlueskyConversationEntity(
                        convoId = "c$idx",
                        ownerDid = ownerDid,
                        title = "Chat $idx",
                        lastMessagePreview = "hi $idx",
                        lastActivityAt = idx.toLong() * 1000L,
                        unreadCount = 0,
                        avatarUrl = null,
                        isMuted = false,
                        convoJson = "{}",
                        updatedAt = idx.toLong(),
                    )
                }
            dao.applyLogBatch(ownerDid = ownerDid, upserts = entities, deleteConvoIds = emptyList())

            val capped = dao.getConversations(ownerDid).first()
            assertEquals(250, capped.size)
            assertEquals("c260", capped.first().convoId)

            val planLines = mutableListOf<String>()
            db.openHelper.readableDatabase
                .query(
                    "EXPLAIN QUERY PLAN SELECT * FROM bluesky_conversations WHERE ownerDid = ? ORDER BY lastActivityAt DESC LIMIT 250",
                    arrayOf(ownerDid),
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        planLines +=
                            (0 until cursor.columnCount).joinToString(" | ") { col ->
                                cursor.getString(col).orEmpty()
                            }
                    }
                }
            val plan = planLines.joinToString("\n")
            assertTrue(
                "Query plan must use composite index index_bluesky_conversations_ownerDid_lastActivityAt:\n$plan",
                plan.contains("index_bluesky_conversations_ownerDid_lastActivityAt", ignoreCase = true),
            )
            assertFalse(
                "Query plan must not require USE TEMP B-TREE FOR ORDER BY:\n$plan",
                plan.contains("TEMP B-TREE", ignoreCase = true),
            )
        }

    @Test
    fun migration5To6IsIdempotentAndProducesCompositeIndexQueryPlan() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(context)
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(4) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            // Schema created explicitly via migration under test
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) {
                            // Schema upgraded explicitly via migration under test
                        }
                    },
                ).build()
        val sqliteDb = FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
        try {
            AppDatabaseMigrations.MIGRATION_4_5.migrate(sqliteDb)
            AppDatabaseMigrations.MIGRATION_5_6.migrate(sqliteDb)
            // Idempotent replay
            AppDatabaseMigrations.MIGRATION_5_6.migrate(sqliteDb)

            val planLines = mutableListOf<String>()
            sqliteDb
                .query(
                    "EXPLAIN QUERY PLAN SELECT * FROM bluesky_conversations WHERE ownerDid = ? ORDER BY lastActivityAt DESC LIMIT 250",
                    arrayOf("did:plc:alice"),
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        planLines +=
                            (0 until cursor.columnCount).joinToString(" | ") { col ->
                                cursor.getString(col).orEmpty()
                            }
                    }
                }
            val plan = planLines.joinToString("\n")
            assertTrue(plan.contains("index_bluesky_conversations_ownerDid_lastActivityAt", ignoreCase = true))
            assertFalse(plan.contains("TEMP B-TREE", ignoreCase = true))
        } finally {
            sqliteDb.close()
        }
    }

    @Test
    fun migrate7To8PreservesPreviouslyCachedPostsAndScopesSavedSearchNames() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(context)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(7) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE cached_posts (uri TEXT PRIMARY KEY NOT NULL)")
                            db.execSQL("INSERT INTO cached_posts VALUES ('at://post')")
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val sqlite = helper.writableDatabase
            AppDatabaseMigrations.MIGRATION_7_8.migrate(sqlite)
            val cached = "SELECT createdAt, viewerReplyDisabled, viewerEmbeddingDisabled FROM cached_posts WHERE uri = 'at://post'"
            sqlite.query(cached).use { row ->
                assertTrue(row.moveToFirst())
                assertTrue(row.isNull(0))
                assertEquals(0, row.getInt(1))
                assertEquals(0, row.getInt(2))
            }
            for (owner in listOf("alice", "bob")) {
                sqlite.execSQL(
                    "INSERT INTO saved_searches(ownerDid, name, query, filters, tab, createdAt, lastUsed) " +
                        "VALUES (?, 'Birds', 'robin', '', 'posts', 1, 2)",
                    arrayOf(owner),
                )
            }
            sqlite.query("SELECT COUNT(*) FROM saved_searches").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(2, row.getInt(0))
            }
        }
    }
}
