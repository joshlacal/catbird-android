package blue.catbird.data.local.db

import android.os.Build
import androidx.room.Room
import blue.catbird.data.local.db.entity.ConversationEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
    fun `authoritative winner adoption preserves reset authority across reopen`() = runTest {
        val predecessorGroup = ByteArray(32) { 0x02 }
        db.conversationDao().insertConversation(conversation())
        assertEquals(
            1,
            db.conversationDao().setResetPendingForUser(
                "convo-1", "did:plc:test", "aabb", 7, 300L, Date(300L),
            ),
        )
        val before = db.conversationDao().getConversation("convo-1")!!

        assertEquals(
            1,
            db.conversationDao().adoptResetPendingTargetForUser(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                expectedGeneration = 7,
                expectedOldTarget = "aabb",
                authoritativeNewTarget = "ccdd",
            ),
        )

        reopenDb()
        val restored = db.conversationDao().getConversation("convo-1")!!
        assertEquals("ccdd", restored.pendingNewGroupId)
        assertEquals(7, restored.pendingResetGeneration)
        assertEquals(300L, restored.pendingResetNotifiedAtMs)
        assertEquals(7, restored.lastKnownResetGeneration)
        assertTrue(restored.resetPending)
        assertTrue(restored.needsRejoin)
        assertEquals("reset_pending", restored.orchestratorState)
        assertTrue(restored.groupId.contentEquals(predecessorGroup))
        assertEquals(before.epoch, restored.epoch)
        assertEquals(before.updatedAt, restored.updatedAt)
    }

    @Test
    fun `authoritative winner adoption is idempotent for the exact target`() = runTest {
        db.conversationDao().insertConversation(conversation())
        db.conversationDao().setResetPendingForUser(
            "convo-1", "did:plc:test", "aabb", 7, 300L, Date(300L),
        )

        assertEquals(
            1,
            db.conversationDao().adoptResetPendingTargetForUser(
                "convo-1", "did:plc:test", 7, "aabb", "aabb",
            ),
        )
    }

    @Test
    fun `competing authoritative winners admit exactly one durable target`() = runTest {
        db.conversationDao().insertConversation(conversation())
        db.conversationDao().setResetPendingForUser(
            "convo-1", "did:plc:test", "aabb", 7, 300L, Date(300L),
        )
        val candidates = listOf("ccdd", "eeff")

        val results = candidates.map { candidate ->
            async(Dispatchers.IO) {
                db.conversationDao().adoptResetPendingTargetForUser(
                    "convo-1", "did:plc:test", 7, "aabb", candidate,
                )
            }
        }.awaitAll()

        assertEquals(1, results.count { it == 1 })
        assertEquals(1, results.count { it == 0 })
        val winner = candidates[results.indexOf(1)]
        assertEquals(winner, db.conversationDao().getConversation("convo-1")!!.pendingNewGroupId)
        assertEquals(
            0,
            db.conversationDao().adoptResetPendingTargetForUser(
                "convo-1", "did:plc:test", 7, "aabb", "0011",
            ),
        )

        reopenDb()
        assertEquals(winner, db.conversationDao().getConversation("convo-1")!!.pendingNewGroupId)
    }

    @Test
    fun `authoritative winner adoption rejects stale incomplete and cross tenant authority`() = runTest {
        db.conversationDao().insertConversation(conversation())
        db.conversationDao().setResetPendingForUser(
            "convo-1", "did:plc:test", "aabb", 7, 300L, Date(300L),
        )

        listOf(
            db.conversationDao().adoptResetPendingTargetForUser(
                "convo-1", "did:plc:test", 6, "aabb", "ccdd",
            ),
            db.conversationDao().adoptResetPendingTargetForUser(
                "convo-1", "did:plc:test", 7, "eeff", "ccdd",
            ),
            db.conversationDao().adoptResetPendingTargetForUser(
                "convo-1", "did:plc:mallory", 7, "aabb", "ccdd",
            ),
        ).forEach { assertEquals(0, it) }

        val committed = db.conversationDao().getConversation("convo-1")!!
        assertEquals("aabb", committed.pendingNewGroupId)
        assertEquals(7, committed.pendingResetGeneration)
        assertEquals(300L, committed.pendingResetNotifiedAtMs)

        db.conversationDao().insertConversation(
            conversation(
                resetPending = true,
                pendingNewGroupId = "aabb",
                pendingResetGeneration = 7,
            ),
        )
        assertEquals(
            0,
            db.conversationDao().adoptResetPendingTargetForUser(
                "convo-1", "did:plc:test", 7, "aabb", "ccdd",
            ),
        )
        assertEquals("aabb", db.conversationDao().getConversation("convo-1")!!.pendingNewGroupId)

        db.conversationDao().insertConversation(
            conversation(
                resetPending = true,
                pendingNewGroupId = "aabb",
                pendingResetGeneration = 7,
            ).copy(
                pendingResetNotifiedAtMs = 300L,
                lastKnownResetGeneration = 7,
                orchestratorState = "reset_pending",
                needsRejoin = false,
            ),
        )
        assertEquals(
            0,
            db.conversationDao().adoptResetPendingTargetForUser(
                "convo-1", "did:plc:test", 7, "aabb", "ccdd",
            ),
        )
        assertEquals("aabb", db.conversationDao().getConversation("convo-1")!!.pendingNewGroupId)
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
                "convo-1", "did:plc:test", 1, "1111", byteArrayOf(0x11), 3L, Date(300L),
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

    @Test
    fun `exact reset completion atomically projects group and both epochs`() = runTest {
        db.conversationDao().insertConversation(
            conversation().copy(
                epoch = 741L,
                joinEpoch = 742L,
                needsRejoin = true,
                rejoinRequestedAt = Date(800L),
                rejoinAttempts = 4,
                unrecoverableLocal = true,
                orchestratorState = "needs_rejoin",
            ),
        )
        assertEquals(
            1,
            db.conversationDao().setResetPendingForUser(
                "convo-1", "did:plc:test", "aabb", 9, 900L, Date(900L),
            ),
        )

        assertEquals(
            1,
            db.conversationDao().completeResetPendingForUser(
                "convo-1",
                "did:plc:test",
                9,
                "aabb",
                byteArrayOf(0xaa.toByte(), 0xbb.toByte()),
                3L,
                Date(1_000L),
            ),
        )

        val completed = db.conversationDao().getConversation("convo-1")!!
        assertTrue(completed.groupId.contentEquals(byteArrayOf(0xaa.toByte(), 0xbb.toByte())))
        assertEquals(3L, completed.epoch)
        assertEquals(3L, completed.joinEpoch)
        assertFalse(completed.resetPending)
        assertEquals("active", completed.orchestratorState)
        assertFalse(completed.needsRejoin)
        assertEquals(null, completed.rejoinRequestedAt)
        assertEquals(0, completed.rejoinAttempts)
        assertEquals(null, completed.pendingNewGroupId)
        assertEquals(null, completed.pendingResetGeneration)
        assertEquals(null, completed.pendingResetNotifiedAtMs)
    }

    @Test
    fun `reset completion mismatch missing row and stale generation preserve all authority`() = runTest {
        db.conversationDao().insertConversation(
            conversation().copy(
                epoch = 741L,
                joinEpoch = 742L,
                needsRejoin = true,
                rejoinRequestedAt = Date(800L),
                rejoinAttempts = 4,
                orchestratorState = "needs_rejoin",
            ),
        )
        assertEquals(
            1,
            db.conversationDao().setResetPendingForUser(
                "convo-1", "did:plc:test", "aabb", 9, 900L, Date(900L),
            ),
        )
        val before = db.conversationDao().getConversation("convo-1")!!

        suspend fun attempt(
            conversationId: String = "convo-1",
            generation: Int = 9,
            target: String = "aabb",
        ): Int = db.conversationDao().completeResetPendingForUser(
            conversationId,
            "did:plc:test",
            generation,
            target,
            byteArrayOf(0xcc.toByte(), 0xdd.toByte()),
            3L,
            Date(1_000L),
        )

        assertEquals(0, attempt(target = "ccdd"))
        assertEquals(0, attempt(generation = 8))
        assertEquals(0, attempt(conversationId = "missing"))

        val after = db.conversationDao().getConversation("convo-1")!!
        assertTrue(after.groupId.contentEquals(before.groupId))
        assertEquals(before.epoch, after.epoch)
        assertEquals(before.joinEpoch, after.joinEpoch)
        assertEquals(before.resetPending, after.resetPending)
        assertEquals(before.orchestratorState, after.orchestratorState)
        assertEquals(before.needsRejoin, after.needsRejoin)
        assertEquals(before.rejoinRequestedAt, after.rejoinRequestedAt)
        assertEquals(before.rejoinAttempts, after.rejoinAttempts)
        assertEquals(before.pendingNewGroupId, after.pendingNewGroupId)
        assertEquals(before.pendingResetGeneration, after.pendingResetGeneration)
        assertEquals(before.pendingResetNotifiedAtMs, after.pendingResetNotifiedAtMs)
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
