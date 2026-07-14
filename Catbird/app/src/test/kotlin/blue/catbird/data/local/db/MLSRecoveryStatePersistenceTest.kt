package blue.catbird.data.local.db

import android.os.Build
import androidx.room.Room
import blue.catbird.data.local.db.entity.ConversationEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSRecoveryStatePersistenceTest {

    private lateinit var dbFile: File
    private lateinit var db: MLSDatabase

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        dbFile = File(context.cacheDir, "c6-recovery-state-${System.nanoTime()}.db")
        db = openDb()
    }

    @After
    fun tearDown() {
        db.close()
        dbFile.delete()
    }

    @Test
    fun `c6 durable recovery states survive Room reopen`() = runTest {
        db.conversationDao().insertConversation(conversation())
        db.conversationDao().markNeedsRejoin("convo-1", true, Date(100L))
        db.conversationDao().setUnrecoverableLocal("convo-1", true, Date(200L))
        db.conversationDao().setResetPendingForUser(
            conversationID = "convo-1",
            userDID = "did:plc:test",
            pendingNewGroupId = "deadbeef".repeat(8),
            pendingResetGeneration = 7,
            pendingResetNotifiedAtMs = 300L,
            updatedAt = Date(300L),
        )
        db.conversationDao().setRejoinAttempts("convo-1", 2, Date(400L))

        reopenDb()

        val restored = db.conversationDao().getConversation("convo-1")!!
        assertTrue(restored.needsRejoin)
        assertFalse(restored.unrecoverableLocal)
        assertTrue(restored.resetPending)
        assertEquals("deadbeef".repeat(8), restored.pendingNewGroupId)
        assertEquals(7, restored.pendingResetGeneration)
        assertEquals(2, restored.rejoinAttempts)
    }

    @Test
    fun `out of order reset authority cannot overwrite newer generation across reopen`() = runTest {
        db.conversationDao().insertConversation(conversation())
        assertEquals(
            1,
            db.conversationDao().setResetPendingForUser(
                "convo-1", "did:plc:test", "2222", 2, 200L, Date(200L),
            ),
        )
        assertEquals(
            0,
            db.conversationDao().setResetPendingForUser(
                "convo-1", "did:plc:test", "1111", 1, 100L, Date(300L),
            ),
        )

        reopenDb()
        val restored = db.conversationDao().getConversation("convo-1")!!
        assertEquals(2, restored.pendingResetGeneration)
        assertEquals(2, restored.lastKnownResetGeneration)
        assertEquals("2222", restored.pendingNewGroupId)
        assertTrue(restored.resetPending)
        assertTrue(restored.needsRejoin)
        assertEquals("reset_pending", restored.orchestratorState)
    }

    @Test
    fun `server mapping CAS cannot cross a concurrent reset or equal generation conflict`() = runTest {
        db.conversationDao().insertConversation(conversation())
        val snapshot = db.conversationDao().getConversation("convo-1")!!
        assertEquals(
            1,
            db.conversationDao().setResetPendingForUser(
                "convo-1", "did:plc:test", "1111", 1, 100L, Date(100L),
            ),
        )

        assertEquals(
            0,
            db.conversationDao().updateConversationServerFieldsIfAuthorityUnchanged(
                "convo-1", "did:plc:test", snapshot.groupId, byteArrayOf(0x11), 0,
                9, null, null, Date(200L), null, null,
            ),
        )
        assertTrue(db.conversationDao().getConversation("convo-1")!!.groupId.contentEquals(snapshot.groupId))

        assertEquals(
            1,
            db.conversationDao().completeResetPendingForUser(
                "convo-1", "did:plc:test", 1, "1111", byteArrayOf(0x11), Date(300L),
            ),
        )
        val completed = db.conversationDao().getConversation("convo-1")!!
        assertEquals(
            0,
            db.conversationDao().updateConversationServerFieldsIfAuthorityUnchanged(
                "convo-1", "did:plc:test", completed.groupId, byteArrayOf(0x22), 1,
                10, null, null, Date(400L), null, null,
            ),
        )
        assertTrue(db.conversationDao().getConversation("convo-1")!!.groupId.contentEquals(byteArrayOf(0x11)))
    }

    private fun reopenDb() {
        db.close()
        db = openDb()
    }

    private fun openDb(): MLSDatabase =
        Room.databaseBuilder(
            RuntimeEnvironment.getApplication(),
            MLSDatabase::class.java,
            dbFile.absolutePath,
        )
            .allowMainThreadQueries()
            .build()

    private fun conversation(
        needsRejoin: Boolean = false,
        resetPending: Boolean = false,
        unrecoverableLocal: Boolean = false,
        rejoinAttempts: Int = 0,
        pendingNewGroupId: String? = null,
        pendingResetGeneration: Int? = null,
    ): ConversationEntity =
        ConversationEntity(
            conversationID = "convo-1",
            currentUserDID = "did:plc:test",
            groupId = ByteArray(32) { 0x02 },
            epoch = 1L,
            createdAt = Date(0L),
            updatedAt = Date(0L),
            needsRejoin = needsRejoin,
            resetPending = resetPending,
            unrecoverableLocal = unrecoverableLocal,
            rejoinAttempts = rejoinAttempts,
            pendingNewGroupId = pendingNewGroupId,
            pendingResetGeneration = pendingResetGeneration,
        )
}
