package blue.catbird.data.local.dao

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import kotlinx.coroutines.flow.first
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
class OutboxDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: OutboxDao

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.buildInMemoryDatabase(context)
        dao = db.outboxDao()
    }

    @After
    @Throws(IOException::class)
    fun closeDb() {
        db.close()
    }

    private fun createDummyAction(
        id: String,
        ownerDid: String = "did:plc:alice",
        actionType: OutboxActionType = OutboxActionType.CREATE_POST,
        payloadJson: String = "{}",
        createdAt: Long = System.currentTimeMillis(),
        scheduledAt: Long = System.currentTimeMillis(),
        status: OutboxStatus = OutboxStatus.PENDING,
        retryCount: Int = 0,
        idempotencyKey: String = "key_$id",
    ): OutboxEntity {
        return OutboxEntity(
            id = id,
            ownerDid = ownerDid,
            actionType = actionType,
            payloadJson = payloadJson,
            createdAt = createdAt,
            scheduledAt = scheduledAt,
            status = status,
            retryCount = retryCount,
            idempotencyKey = idempotencyKey,
        )
    }

    @Test
    fun testInsertAndGetPendingActionsFifo() = runBlocking {
        val now = 1000L
        val action1 = createDummyAction("a1", createdAt = 100L, scheduledAt = 100L)
        val action2 = createDummyAction("a2", createdAt = 200L, scheduledAt = 200L)
        val action3 = createDummyAction("a3", createdAt = 300L, scheduledAt = 2000L) // Future scheduled

        dao.insertAction(action2)
        dao.insertAction(action1)
        dao.insertAction(action3)

        val pending = dao.getPendingActions("did:plc:alice", now = now)
        assertEquals(2, pending.size)
        assertEquals("a1", pending[0].id)
        assertEquals("a2", pending[1].id)
    }

    @Test
    fun testStatusFilteringForPendingActions() = runBlocking {
        val now = 1000L
        val pendingAction = createDummyAction("p1", status = OutboxStatus.PENDING, scheduledAt = 100L)
        val retryableAction = createDummyAction("r1", status = OutboxStatus.FAILED_RETRYABLE, scheduledAt = 200L)
        val terminalAction = createDummyAction("t1", status = OutboxStatus.FAILED_TERMINAL, scheduledAt = 100L)
        val inFlightAction = createDummyAction("f1", status = OutboxStatus.IN_FLIGHT, scheduledAt = 100L)
        val completedAction = createDummyAction("c1", status = OutboxStatus.COMPLETED, scheduledAt = 100L)

        dao.insertActions(listOf(pendingAction, retryableAction, terminalAction, inFlightAction, completedAction))

        val ready = dao.getPendingActions("did:plc:alice", now = now)
        assertEquals(2, ready.size)
        assertEquals(setOf("p1", "r1"), ready.map { it.id }.toSet())
    }

    @Test
    fun testObservePendingCount() = runBlocking {
        dao.insertAction(createDummyAction("a1", status = OutboxStatus.PENDING))
        dao.insertAction(createDummyAction("a2", status = OutboxStatus.FAILED_RETRYABLE))
        dao.insertAction(createDummyAction("a3", status = OutboxStatus.IN_FLIGHT))
        dao.insertAction(createDummyAction("a4", status = OutboxStatus.FAILED_TERMINAL))

        val count = dao.observePendingCount("did:plc:alice").first()
        assertEquals(3, count) // a1, a2, a3
    }

    @Test
    fun testUpdateStatusAndRetry() = runBlocking {
        val action = createDummyAction("a1", status = OutboxStatus.PENDING)
        dao.insertAction(action)

        dao.updateStatus("a1", OutboxStatus.IN_FLIGHT, lastAttemptAt = 5000L)
        val inFlight = dao.getActionById("a1")
        assertNotNull(inFlight)
        assertEquals(OutboxStatus.IN_FLIGHT, inFlight!!.status)
        assertEquals(5000L, inFlight.lastAttemptAt)

        dao.updateRetry(
            id = "a1",
            status = OutboxStatus.FAILED_RETRYABLE,
            retryCount = 2,
            scheduledAt = 10_000L,
            errorMessage = "HTTP 503",
            lastAttemptAt = 6000L
        )

        val updated = dao.getActionById("a1")
        assertNotNull(updated)
        assertEquals(OutboxStatus.FAILED_RETRYABLE, updated!!.status)
        assertEquals(2, updated.retryCount)
        assertEquals(10_000L, updated.scheduledAt)
        assertEquals("HTTP 503", updated.errorMessage)
        assertEquals(6000L, updated.lastAttemptAt)
    }

    @Test
    fun testFindByIdempotencyKey() = runBlocking {
        val action = createDummyAction("a1", idempotencyKey = "unique_key_123")
        dao.insertAction(action)

        val found = dao.findByIdempotencyKey("unique_key_123")
        assertNotNull(found)
        assertEquals("a1", found!!.id)

        val notFound = dao.findByIdempotencyKey("non_existent")
        assertNull(notFound)
    }

    @Test
    fun testDeleteAndClearOutbox() = runBlocking {
        dao.insertAction(createDummyAction("a1", ownerDid = "did:plc:alice", status = OutboxStatus.COMPLETED))
        dao.insertAction(createDummyAction("a2", ownerDid = "did:plc:alice", status = OutboxStatus.PENDING))
        dao.insertAction(createDummyAction("b1", ownerDid = "did:plc:bob", status = OutboxStatus.PENDING))

        dao.deleteCompleted("did:plc:alice")
        assertNull(dao.getActionById("a1"))
        assertNotNull(dao.getActionById("a2"))

        dao.clearOutbox("did:plc:alice")
        assertNull(dao.getActionById("a2"))
        assertNotNull(dao.getActionById("b1"))
    }
}
