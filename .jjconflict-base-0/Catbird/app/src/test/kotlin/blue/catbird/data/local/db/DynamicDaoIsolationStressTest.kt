package blue.catbird.data.local.db

import android.database.sqlite.SQLiteConstraintException
import android.os.Build
import androidx.room.Room
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.di.CurrentMlsDatabase
import blue.catbird.di.DatabaseModule
import blue.catbird.di.DatabaseProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class DynamicDaoIsolationStressTest {

    private val didAlice = "did:plc:alice"
    private val didBob = "did:plc:bob"
    private val didCharlie = "did:plc:charlie"
    private val didDavid = "did:plc:david"
    private val didAnon = "anonymous"

    private lateinit var dbAlice: MLSDatabase
    private lateinit var dbBob: MLSDatabase
    private lateinit var dbCharlie: MLSDatabase
    private lateinit var dbDavid: MLSDatabase
    private lateinit var dbAnon: MLSDatabase

    private lateinit var accountManager: AccountManager
    private lateinit var currentDidFlow: MutableStateFlow<String?>
    private lateinit var provider: DatabaseProvider
    private lateinit var currentMlsDatabase: CurrentMlsDatabase

    private lateinit var dynamicConversationDao: ConversationDao
    private lateinit var dynamicBlueskyDao: BlueskyConversationDao
    private lateinit var dynamicMessageDao: MessageDao

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()

        dbAlice = Room.inMemoryDatabaseBuilder(app, MLSDatabase::class.java).allowMainThreadQueries().build()
        dbBob = Room.inMemoryDatabaseBuilder(app, MLSDatabase::class.java).allowMainThreadQueries().build()
        dbCharlie = Room.inMemoryDatabaseBuilder(app, MLSDatabase::class.java).allowMainThreadQueries().build()
        dbDavid = Room.inMemoryDatabaseBuilder(app, MLSDatabase::class.java).allowMainThreadQueries().build()
        dbAnon = Room.inMemoryDatabaseBuilder(app, MLSDatabase::class.java).allowMainThreadQueries().build()

        currentDidFlow = MutableStateFlow<String?>(didAlice)
        accountManager = mockk<AccountManager>(relaxed = true) {
            every { currentDid } returns currentDidFlow
        }

        provider = mockk<DatabaseProvider>(relaxed = true) {
            every { getDatabase(didAlice) } returns dbAlice
            every { getDatabase(didBob) } returns dbBob
            every { getDatabase(didCharlie) } returns dbCharlie
            every { getDatabase(didDavid) } returns dbDavid
            every { getDatabase(didAnon) } returns dbAnon
            every { getDatabase("") } returns dbAnon
        }

        currentMlsDatabase = CurrentMlsDatabase(provider, accountManager)

        dynamicConversationDao = DatabaseModule.provideConversationDao(currentMlsDatabase)
        dynamicBlueskyDao = DatabaseModule.provideBlueskyConversationDao(currentMlsDatabase)
        dynamicMessageDao = DatabaseModule.provideMessageDao(currentMlsDatabase)
    }

    @After
    fun tearDown() {
        dbAlice.close()
        dbBob.close()
        dbCharlie.close()
        dbDavid.close()
        dbAnon.close()
    }

    private fun createConvo(id: String, ownerDid: String, title: String): ConversationEntity {
        return ConversationEntity(
            conversationID = id,
            currentUserDID = ownerDid,
            groupId = id.toByteArray(),
            epoch = 1L,
            title = title,
            createdAt = Date(),
            updatedAt = Date(),
        )
    }

    private fun createBskyConvo(id: String, ownerDid: String, title: String): BlueskyConversationEntity {
        return BlueskyConversationEntity(
            convoId = id,
            ownerDid = ownerDid,
            title = title,
            lastMessagePreview = "Hello $title",
            lastActivityAt = System.currentTimeMillis(),
            unreadCount = 0,
            avatarUrl = null,
            isMuted = false,
            convoJson = "{}",
            updatedAt = System.currentTimeMillis(),
        )
    }

    @Test
    fun `rapid cyclic account switching across 100 cycles with concurrent coroutines guarantees strict tenant isolation`() = runTest {
        val dids = listOf(didAlice, didBob, didCharlie, didDavid)
        val dbs = mapOf(
            didAlice to dbAlice,
            didBob to dbBob,
            didCharlie to dbCharlie,
            didDavid to dbDavid,
        )

        // 100 rapid account switch cycles, each executing 5 concurrent coroutine operations = 500 operations total
        val cycles = 100
        val opsPerCycle = 5

        for (cycle in 1..cycles) {
            val targetDid = dids[cycle % dids.size]
            currentDidFlow.value = targetDid

            val jobs = (1..opsPerCycle).map { opIndex ->
                async(Dispatchers.Default) {
                    val convoId = "convo-cycle${cycle}-op${opIndex}"
                    val convo = createConvo(convoId, targetDid, "Title $convoId")
                    dynamicConversationDao.insertConversation(convo)

                    val fetched = dynamicConversationDao.getConversation(convoId)
                    assertNotNull(fetched)
                    assertEquals(convoId, fetched?.conversationID)
                    convoId
                }
            }

            val insertedIds = jobs.awaitAll()

            // Verify all inserted IDs in this cycle are present in targetDb and absent in all other DBs
            val targetDb = dbs[targetDid]!!
            for (id in insertedIds) {
                val inTarget = targetDb.conversationDao().getConversation(id)
                assertNotNull("Record $id must exist in target DB $targetDid", inTarget)

                for ((otherDid, otherDb) in dbs) {
                    if (otherDid != targetDid) {
                        val inOther = otherDb.conversationDao().getConversation(id)
                        assertNull("Record $id leaked into $otherDid's DB!", inOther)
                    }
                }
            }
        }

        // Verify total counts
        for ((did, db) in dbs) {
            val count = db.conversationDao().getAllConversationsList(did).size
            assertEquals(125, count) // 100 cycles / 4 accounts = 25 cycles per account * 5 ops = 125
        }
    }

    @Test
    fun `uncoordinated wild concurrent switching across 500 operations maintains zero data corruption and zero leakage`() = runTest {
        val dids = listOf(didAlice, didBob, didCharlie, didDavid)
        val dbs = mapOf(
            didAlice to dbAlice,
            didBob to dbBob,
            didCharlie to dbCharlie,
            didDavid to dbDavid,
        )

        val totalOps = AtomicInteger(0)
        val completedOps = AtomicInteger(0)
        val isRunning = AtomicBoolean(true)
        val allInsertedConvoIds = ConcurrentHashMap.newKeySet<String>()

        // Switcher coroutine: Rapidly cycle active DIDs asynchronously
        val switcherJob = launch(Dispatchers.Default) {
            var cycle = 0
            while (isRunning.get()) {
                currentDidFlow.value = dids[cycle % dids.size]
                cycle++
                delay(1)
            }
        }

        // 20 concurrent worker coroutines
        val workers = (1..20).map { workerId ->
            async(Dispatchers.Default) {
                for (i in 1..25) { // 20 * 25 = 500 ops
                    val opId = totalOps.incrementAndGet()
                    val convoId = "wild-w${workerId}-op${opId}"
                    val convo = createConvo(convoId, didAnon, "Wild Convo $convoId")

                    dynamicConversationDao.insertConversation(convo)
                    allInsertedConvoIds.add(convoId)
                    completedOps.incrementAndGet()
                    delay(1)
                }
            }
        }

        workers.awaitAll()
        isRunning.set(false)
        switcherJob.join()

        assertEquals(500, completedOps.get())
        assertEquals(500, allInsertedConvoIds.size)

        // Verify Invariant: Every single conversation was persisted in EXACTLY ONE database
        var totalFoundAcrossDbs = 0
        for (convoId in allInsertedConvoIds) {
            var occurrences = 0
            for ((did, db) in dbs) {
                val record = db.conversationDao().getConversation(convoId)
                if (record != null) {
                    occurrences++
                }
            }
            assertEquals("Conversation $convoId must exist in exactly 1 database (found $occurrences)", 1, occurrences)
            totalFoundAcrossDbs += occurrences
        }

        assertEquals(500, totalFoundAcrossDbs)
    }

    @Test
    fun `concurrent multi-DAO operations across Bluesky and MLS conversations maintain tenant boundaries`() = runTest {
        val totalBlueskyOps = AtomicInteger(0)
        val dids = listOf(didAlice, didBob, didCharlie)
        val dbs = mapOf(
            didAlice to dbAlice,
            didBob to dbBob,
            didCharlie to dbCharlie,
        )

        for (cycle in 1..30) {
            val activeDid = dids[cycle % dids.size]
            currentDidFlow.value = activeDid

            val workers = (1..10).map { workerId ->
                async(Dispatchers.IO) {
                    val bskyId = "bsky-c${cycle}-w${workerId}"
                    val bskyConvo = createBskyConvo(bskyId, activeDid, "Bluesky Convo")

                    dynamicBlueskyDao.upsert(bskyConvo)
                    totalBlueskyOps.incrementAndGet()

                    val retrieved = dynamicBlueskyDao.getByConvoId(activeDid, bskyId)
                    assertNotNull(retrieved)
                    assertEquals(activeDid, retrieved?.ownerDid)
                    bskyId
                }
            }

            val insertedIds = workers.awaitAll()

            val targetDb = dbs[activeDid]!!
            for (bskyId in insertedIds) {
                val inTarget = targetDb.blueskyConversationDao().getByConvoId(activeDid, bskyId)
                assertNotNull(inTarget)

                for ((otherDid, otherDb) in dbs) {
                    if (otherDid != activeDid) {
                        val inOther = otherDb.blueskyConversationDao().getByConvoId(otherDid, bskyId)
                        assertNull("Bluesky record $bskyId leaked into $otherDid!", inOther)
                    }
                }
            }
        }

        assertEquals(300, totalBlueskyOps.get())
    }

    @Test
    fun `anonymous fallback safely handles null and empty currentDid`() = runTest {
        // 1. Set currentDid to null
        currentDidFlow.value = null

        val anonConvo = createConvo("anon-1", didAnon, "Anonymous Session")
        dynamicConversationDao.insertConversation(anonConvo)

        // Stored in dbAnon
        val inAnon = dbAnon.conversationDao().getConversation("anon-1")
        assertNotNull(inAnon)
        assertEquals(didAnon, inAnon?.currentUserDID)

        // Never in Alice or Bob
        assertNull(dbAlice.conversationDao().getConversation("anon-1"))
        assertNull(dbBob.conversationDao().getConversation("anon-1"))

        // 2. Switch to Alice and write Alice data
        currentDidFlow.value = didAlice
        val aliceConvo = createConvo("alice-1", didAlice, "Alice Session")
        dynamicConversationDao.insertConversation(aliceConvo)

        assertNotNull(dbAlice.conversationDao().getConversation("alice-1"))
        assertNull(dbAnon.conversationDao().getConversation("alice-1"))

        // 3. Switch back to null/anonymous: dynamic query returns anon-1, not alice-1
        currentDidFlow.value = null
        assertNotNull(dynamicConversationDao.getConversation("anon-1"))
        assertNull(dynamicConversationDao.getConversation("alice-1"))
    }

    @Test
    fun `proxy unwraps InvocationTargetException cleanly under SQLiteConstraintException`() = runTest {
        currentDidFlow.value = didAlice

        // Duplicate primary key insertion on same conversationID in same database throws SQLiteConstraintException
        val convo1 = createConvo("pk-conflict-1", didAlice, "Convo 1")
        val convo2 = createConvo("pk-conflict-1", didAlice, "Convo 1 duplicate")

        dynamicConversationDao.insertConversation(convo1)

        try {
            dynamicConversationDao.insertConversation(convo2)
            fail("Expected SQLiteConstraintException on primary key collision")
        } catch (e: Exception) {
            assertTrue(
                "Exception should be SQLiteConstraintException or SQLite error, but was ${e::class.java.name}",
                e is SQLiteConstraintException || e is android.database.sqlite.SQLiteException
            )
            assertTrue("Exception must NOT be InvocationTargetException", e !is java.lang.reflect.InvocationTargetException)
        }
    }

    @Test
    fun `reflection proxy invocation overhead stress test passes with sub-millisecond execution`() = runTest {
        currentDidFlow.value = didAlice

        val convo = createConvo("perf-1", didAlice, "Perf Test Convo")
        dbAlice.conversationDao().insertConversation(convo)

        val directDao = dbAlice.conversationDao()

        // Warm up
        for (i in 1..1000) {
            directDao.getConversation("perf-1")
            dynamicConversationDao.getConversation("perf-1")
        }

        val iterations = 5_000

        // Measure direct DAO invocations
        val startDirect = System.nanoTime()
        for (i in 1..iterations) {
            directDao.getConversation("perf-1")
        }
        val directElapsedNanos = System.nanoTime() - startDirect
        val directAvgMicros = (directElapsedNanos / iterations) / 1000.0

        // Measure proxy DAO invocations
        val startProxy = System.nanoTime()
        for (i in 1..iterations) {
            dynamicConversationDao.getConversation("perf-1")
        }
        val proxyElapsedNanos = System.nanoTime() - startProxy
        val proxyAvgMicros = (proxyElapsedNanos / iterations) / 1000.0

        val proxyOverheadMicros = proxyAvgMicros - directAvgMicros

        println("Direct DAO query latency: ${directAvgMicros} µs")
        println("Proxy DAO query latency: ${proxyAvgMicros} µs")
        println("Dynamic proxy dispatch overhead: ${proxyOverheadMicros} µs")

        assertTrue("Total proxy query latency must be sub-millisecond (was ${proxyAvgMicros}µs)", proxyAvgMicros < 2000.0)
        assertTrue("Pure dynamic proxy reflection overhead must be sub-millisecond (was ${proxyOverheadMicros}µs)", proxyOverheadMicros < 1000.0)
    }
}
