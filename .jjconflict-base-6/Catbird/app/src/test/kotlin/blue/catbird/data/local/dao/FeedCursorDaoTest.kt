package blue.catbird.data.local.dao

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.FeedCursorEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class FeedCursorDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: FeedCursorDao

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.buildInMemoryDatabase(context)
        dao = db.feedCursorDao()
    }

    @After
    @Throws(IOException::class)
    fun closeDb() {
        db.close()
    }

    @Test
    fun testSetAndGetCursor() = runBlocking {
        val cursor = FeedCursorEntity(
            feedKey = "timeline",
            ownerDid = "did:plc:alice",
            cursor = "cursor_12345",
            hasMore = true
        )
        dao.setCursor(cursor)

        val retrieved = dao.getCursor("timeline", "did:plc:alice")
        assertNotNull(retrieved)
        assertEquals("cursor_12345", retrieved?.cursor)
        assertTrue(retrieved?.hasMore == true)
    }

    @Test
    fun testCursorIsolation() = runBlocking {
        dao.setCursor(FeedCursorEntity("timeline", "did:plc:alice", "cursor_alice"))
        dao.setCursor(FeedCursorEntity("custom_feed_1", "did:plc:alice", "cursor_custom"))
        dao.setCursor(FeedCursorEntity("timeline", "did:plc:bob", "cursor_bob"))

        assertEquals("cursor_alice", dao.getCursor("timeline", "did:plc:alice")?.cursor)
        assertEquals("cursor_custom", dao.getCursor("custom_feed_1", "did:plc:alice")?.cursor)
        assertEquals("cursor_bob", dao.getCursor("timeline", "did:plc:bob")?.cursor)
    }

    @Test
    fun testDeleteCursor() = runBlocking {
        dao.setCursor(FeedCursorEntity("timeline", "did:plc:alice", "cursor_1"))
        dao.deleteCursor("timeline", "did:plc:alice")
        assertNull(dao.getCursor("timeline", "did:plc:alice"))
    }

    @Test
    fun testDeleteAllForOwner() = runBlocking {
        dao.setCursor(FeedCursorEntity("timeline", "did:plc:alice", "cursor_1"))
        dao.setCursor(FeedCursorEntity("custom_1", "did:plc:alice", "cursor_2"))
        dao.setCursor(FeedCursorEntity("timeline", "did:plc:bob", "cursor_3"))

        dao.deleteAllForOwner("did:plc:alice")
        assertNull(dao.getCursor("timeline", "did:plc:alice"))
        assertNull(dao.getCursor("custom_1", "did:plc:alice"))
        assertNotNull(dao.getCursor("timeline", "did:plc:bob"))
    }
}
