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
        db.conversationDao().setResetPending(
            conversationID = "convo-1",
            resetPending = true,
            pendingNewGroupId = "deadbeef".repeat(8),
            pendingResetGeneration = 7,
            updatedAt = Date(300L),
        )
        db.conversationDao().setRejoinAttempts("convo-1", 2, Date(400L))

        reopenDb()

        val restored = db.conversationDao().getConversation("convo-1")!!
        assertTrue(restored.needsRejoin)
        assertTrue(restored.unrecoverableLocal)
        assertTrue(restored.resetPending)
        assertEquals("deadbeef".repeat(8), restored.pendingNewGroupId)
        assertEquals(7, restored.pendingResetGeneration)
        assertEquals(2, restored.rejoinAttempts)
    }

    @Test
    fun `markHealthy clears durable recovery flags`() = runTest {
        db.conversationDao().insertConversation(
            conversation(
                needsRejoin = true,
                resetPending = true,
                unrecoverableLocal = true,
                rejoinAttempts = 3,
                pendingNewGroupId = "cafebabe".repeat(8),
                pendingResetGeneration = 4,
            ),
        )

        db.conversationDao().markHealthy("convo-1", Date(500L))

        val restored = db.conversationDao().getConversation("convo-1")!!
        assertFalse(restored.needsRejoin)
        assertFalse(restored.unrecoverableLocal)
        assertFalse(restored.resetPending)
        assertEquals(null, restored.pendingNewGroupId)
        assertEquals(null, restored.pendingResetGeneration)
        assertEquals(0, restored.rejoinAttempts)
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
