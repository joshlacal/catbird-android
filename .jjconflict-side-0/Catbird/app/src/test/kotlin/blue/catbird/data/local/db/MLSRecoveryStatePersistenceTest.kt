package blue.catbird.data.local.db

import android.os.Build
import androidx.room.Room
import blue.catbird.data.local.db.entity.ConversationEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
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

    // ── Graft item 2: the sync writer must not project the successor group ──

    @Test
    fun `sync keeps the predecessor mapping while a reset is pending`() = runTest {
        val predecessor = ByteArray(32) { 0x02 }
        val successor = ByteArray(32) { 0x09 }
        val dao = db.conversationDao()
        dao.insertConversation(conversation())

        // A server reset lands: authority is committed against the successor,
        // but the durable mapping still points at the predecessor group the
        // External Commit and the predecessor cleanup both need.
        assertEquals(
            1,
            dao.setResetPendingForUser(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                pendingNewGroupId = "09".repeat(32),
                pendingResetGeneration = 4,
                pendingResetNotifiedAtMs = 999L,
                updatedAt = Date(100L),
            ),
        )

        // The next sync page already names the successor. storage.rs:209 says
        // the mapping MUST survive, so sync takes the metadata-only branch.
        assertEquals(
            1,
            dao.updateConversationServerMetadata(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                title = "Refreshed title",
                avatarURL = "https://example.invalid/a.png",
                updatedAt = Date(200L),
                lastMessageAt = Date(200L),
                description = "Refreshed description",
            ),
        )

        var row = dao.getConversation("convo-1")!!
        assertArrayEquals("predecessor mapping must survive sync", predecessor, row.groupId)
        assertEquals(1L, row.epoch)
        assertEquals("Refreshed title", row.title)
        assertTrue(row.resetPending)

        // The authority CAS must refuse to run at all while reset is pending —
        // this is the write main used to perform unconditionally.
        assertEquals(
            0,
            dao.updateConversationServerFieldsIfAuthorityUnchanged(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                expectedGroupId = predecessor,
                serverGroupId = successor,
                expectedResetGeneration = 4,
                epoch = 12L,
                title = "Refreshed title",
                avatarURL = null,
                updatedAt = Date(300L),
                lastMessageAt = null,
                description = null,
            ),
        )
        assertArrayEquals(predecessor, dao.getConversation("convo-1")!!.groupId)

        // Completing the exact generation + target is what projects the
        // successor — and the landed epoch with it.
        assertEquals(
            1,
            dao.completeResetPendingForUser(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                expectedGeneration = 4,
                expectedNewGroupIdHex = "09".repeat(32),
                newGroupId = successor,
                landedEpoch = 12L,
                updatedAt = Date(400L),
            ),
        )
        row = dao.getConversation("convo-1")!!
        assertArrayEquals("completion projects the successor", successor, row.groupId)
        assertEquals(12L, row.epoch)
        assertFalse(row.resetPending)
    }

    @Test
    fun `the authority CAS refuses a generation that moved since the read`() = runTest {
        val predecessor = ByteArray(32) { 0x02 }
        val dao = db.conversationDao()
        dao.insertConversation(conversation())

        // Settled row, equal generation: the CAS is a verified no-op write.
        assertEquals(
            1,
            dao.updateConversationServerFieldsIfAuthorityUnchanged(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                expectedGroupId = predecessor,
                serverGroupId = predecessor,
                expectedResetGeneration = 0,
                epoch = 5L,
                title = "t",
                avatarURL = null,
                updatedAt = Date(100L),
                lastMessageAt = null,
                description = null,
            ),
        )
        assertEquals(5L, dao.getConversation("convo-1")!!.epoch)

        // A reset lands between the caller's read and its write: stale
        // expectation, 0 rows, caller downgrades to metadata-only.
        dao.setResetPendingForUser(
            conversationID = "convo-1",
            userDID = "did:plc:test",
            pendingNewGroupId = "09".repeat(32),
            pendingResetGeneration = 7,
            pendingResetNotifiedAtMs = 111L,
            updatedAt = Date(200L),
        )
        assertEquals(
            0,
            dao.updateConversationServerFieldsIfAuthorityUnchanged(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                expectedGroupId = predecessor,
                serverGroupId = predecessor,
                expectedResetGeneration = 0,
                epoch = 42L,
                title = "t",
                avatarURL = null,
                updatedAt = Date(300L),
                lastMessageAt = null,
                description = null,
            ),
        )
        assertEquals(5L, dao.getConversation("convo-1")!!.epoch)
    }

    @Test
    fun `metadata and authority writes are tenant scoped`() = runTest {
        val dao = db.conversationDao()
        dao.insertConversation(conversation())

        assertEquals(
            0,
            dao.updateConversationServerMetadata(
                conversationID = "convo-1",
                userDID = "did:plc:mallory",
                title = "hijacked",
                avatarURL = null,
                updatedAt = Date(100L),
                lastMessageAt = null,
                description = null,
            ),
        )
        assertEquals(
            0,
            dao.updateConversationServerFieldsIfAuthorityUnchanged(
                conversationID = "convo-1",
                userDID = "did:plc:mallory",
                expectedGroupId = ByteArray(32) { 0x02 },
                serverGroupId = ByteArray(32) { 0x02 },
                expectedResetGeneration = 0,
                epoch = 99L,
                title = "hijacked",
                avatarURL = null,
                updatedAt = Date(100L),
                lastMessageAt = null,
                description = null,
            ),
        )

        val row = dao.getConversation("convo-1")!!
        assertEquals(null, row.title)
        assertEquals(1L, row.epoch)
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
