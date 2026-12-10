package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.lifecycle.AppForegroundState
import blue.catbird.data.lifecycle.MutableAppForegroundState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.ChatLogPage
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ChatEventBusTest {
    private lateinit var fakeRepo: FakeBlueskyConversationRepository
    private lateinit var sessionManager: SessionManager

    @Before
    fun setUp() {
        fakeRepo = FakeBlueskyConversationRepository()
        sessionManager = mockk(relaxed = true)
    }

    private fun createBus(
        scope: kotlinx.coroutines.CoroutineScope,
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
    ): ChatEventBus =
        ChatEventBus(
            repo = fakeRepo,
            sessionManager = sessionManager,
            scope = scope,
            dispatcher = StandardTestDispatcher(scheduler),
        )

    @Test
    fun `start seeds cursor without emitting seed batch`() =
        runTest {
            val bus = createBus(backgroundScope, testScheduler)
            val seedEntry =
                ChatLogEntry.MessageCreated(
                    rev = "3a",
                    convoId = "c1",
                    message = makeMessage("m1"),
                )
            fakeRepo.logEntries = listOf(seedEntry)

            val collected = mutableListOf<ChatEventBus.BusEvent>()
            val job = launch { bus.events.toList(collected) }

            bus.start()
            runCurrent()

            assertEquals("3a", bus.latestRev)
            // Connected event emitted, but no Logs event for seed
            assertTrue(collected.any { it is ChatEventBus.BusEvent.Connected })
            assertEquals(0, collected.filterIsInstance<ChatEventBus.BusEvent.Logs>().size)

            job.cancel()
        }

    @Test
    fun `tick emits new logs and advances latestRev monotonically`() =
        runTest {
            val bus = createBus(backgroundScope, testScheduler)
            bus.setLatestRevForTest("3a")

            val newEntry =
                ChatLogEntry.MessageCreated(
                    rev = "3b",
                    convoId = "c1",
                    message = makeMessage("m2"),
                )
            fakeRepo.logEntries = listOf(newEntry)

            val collected = mutableListOf<ChatEventBus.BusEvent>()
            val job = launch { bus.events.toList(collected) }

            bus.start()
            advanceTimeBy(ChatEventBus.DEFAULT_POLL_MS + 10)
            runCurrent()

            assertEquals("3b", bus.latestRev)
            val logs = collected.filterIsInstance<ChatEventBus.BusEvent.Logs>()
            assertTrue(logs.isNotEmpty())
            assertEquals(1, logs[0].entries.size)
            assertEquals("3b", logs[0].entries[0].rev)

            job.cancel()
        }

    @Test
    fun `requestPollInterval adjusts effective interval and restores on close`() =
        runTest {
            val bus = createBus(backgroundScope, testScheduler)
            assertEquals(ChatEventBus.DEFAULT_POLL_MS, bus.computeEffectiveInterval())

            val handle = bus.requestPollInterval(ChatEventBus.ACTIVE_POLL_MS)
            assertEquals(ChatEventBus.ACTIVE_POLL_MS, bus.computeEffectiveInterval())

            handle.close()
            assertEquals(ChatEventBus.DEFAULT_POLL_MS, bus.computeEffectiveInterval())
        }

    @Test
    fun `eventsFor filters logs by convoId`() =
        runTest {
            val bus = createBus(backgroundScope, testScheduler)
            bus.setLatestRevForTest("3a")

            val entryC1 = ChatLogEntry.MessageCreated(rev = "3b", convoId = "c1", message = makeMessage("m1"))
            val entryC2 = ChatLogEntry.MessageCreated(rev = "3c", convoId = "c2", message = makeMessage("m2"))
            fakeRepo.logEntries = listOf(entryC1, entryC2)

            val c1Collected = mutableListOf<ChatEventBus.BusEvent>()
            val job = launch { bus.eventsFor("c1").toList(c1Collected) }

            bus.start()
            advanceTimeBy(ChatEventBus.DEFAULT_POLL_MS + 10)
            runCurrent()

            val c1Logs = c1Collected.filterIsInstance<ChatEventBus.BusEvent.Logs>()
            assertTrue(c1Logs.isNotEmpty())
            assertEquals(1, c1Logs[0].entries.size)
            assertEquals("c1", c1Logs[0].entries[0].convoId)

            job.cancel()
        }

    @Test
    fun `stop resets latestRev and cancels polling`() =
        runTest {
            val bus = createBus(backgroundScope, testScheduler)
            bus.setLatestRevForTest("3a")
            bus.start()
            runCurrent()

            bus.stop()
            assertNull(bus.latestRev)
        }

    /** Counts getLog calls and in-flight overlap; [gate] (when set) holds every call open. */
    private class GatedLogRepo(
        private val base: FakeBlueskyConversationRepository,
    ) : BlueskyConversationRepository by base {
        var calls = 0
        var inFlight = 0
        var maxInFlight = 0
        var gate: CompletableDeferred<Unit>? = null
        var responder: (String?) -> Result<ChatLogPage> = {
            Result.success(ChatLogPage(entries = base.logEntries, cursor = base.nextCursor))
        }

        override suspend fun getLog(cursor: String?): Result<ChatLogPage> {
            calls++
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                // NonCancellable models a blocking HTTP call that returns after its caller was cancelled.
                gate?.let { g -> withContext(NonCancellable) { g.await() } }
                return responder(cursor)
            } finally {
                inFlight--
            }
        }
    }

    private fun createBus(
        scope: kotlinx.coroutines.CoroutineScope,
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        repo: BlueskyConversationRepository,
        foreground: AppForegroundState,
    ) = ChatEventBus(
        repo = repo,
        sessionManager = sessionManager,
        scope = scope,
        dispatcher = StandardTestDispatcher(scheduler),
        foregroundState = foreground,
    )

    @Test
    fun `backgrounded app polls at BACKGROUND_POLL_MS - 12 polls per hour instead of 60`() =
        runTest {
            val repo = GatedLogRepo(fakeRepo)
            val foreground = MutableAppForegroundState(initial = false)
            val bus = createBus(backgroundScope, testScheduler, repo, foreground)
            bus.setLatestRevForTest("3a")

            bus.start()
            runCurrent()
            advanceTimeBy(60 * 60_000L)
            runCurrent()

            assertEquals(12, repo.calls)
            assertEquals(ChatEventBus.BACKGROUND_POLL_MS, bus.computeEffectiveInterval())
        }

    @Test
    fun `foregrounded app polls at DEFAULT_POLL_MS - 60 polls per hour`() =
        runTest {
            val repo = GatedLogRepo(fakeRepo)
            val bus = createBus(backgroundScope, testScheduler, repo, MutableAppForegroundState(initial = true))
            bus.setLatestRevForTest("3a")

            bus.start()
            runCurrent()
            advanceTimeBy(60 * 60_000L)
            runCurrent()

            assertEquals(60, repo.calls)
        }

    @Test
    fun `returning to foreground ticks immediately`() =
        runTest {
            val repo = GatedLogRepo(fakeRepo)
            val foreground = MutableAppForegroundState(initial = false)
            val bus = createBus(backgroundScope, testScheduler, repo, foreground)
            bus.setLatestRevForTest("3a")
            bus.start()
            runCurrent()
            advanceTimeBy(10_000L)
            assertEquals(0, repo.calls)

            foreground.set(true)
            runCurrent()

            assertEquals(1, repo.calls)
            assertEquals(ChatEventBus.DEFAULT_POLL_MS, bus.computeEffectiveInterval())
        }

    @Test
    fun `burst of retries during an in-flight getLog never overlaps and coalesces to one follow-up tick`() =
        runTest {
            val repo = GatedLogRepo(fakeRepo)
            val bus = createBus(backgroundScope, testScheduler, repo, MutableAppForegroundState())
            bus.setLatestRevForTest("3a")
            fakeRepo.logEntries =
                listOf(
                    ChatLogEntry.MessageCreated(rev = "3b", convoId = "c1", message = makeMessage("m1")),
                )
            val collected = mutableListOf<ChatEventBus.BusEvent>()
            val job = launch { bus.events.toList(collected) }

            bus.start()
            runCurrent()
            val gate = CompletableDeferred<Unit>()
            repo.gate = gate
            bus.retry() // wakes the loop: tick 1 blocks in getLog
            runCurrent()
            assertEquals(1, repo.calls)
            repeat(5) { bus.retry() }
            runCurrent()
            assertEquals("retries must not start a second getLog while one is in flight", 1, repo.calls)

            repo.gate = null
            gate.complete(Unit)
            runCurrent()

            assertEquals(1, repo.maxInFlight)
            assertEquals("five retries collapse into exactly one follow-up tick", 2, repo.calls)
            assertEquals("3b", bus.latestRev)
            assertTrue(collected.filterIsInstance<ChatEventBus.BusEvent.Logs>().isNotEmpty())
            job.cancel()
        }

    @Test
    fun `account reset drops a getLog result that lands after the reset`() =
        runTest {
            val repo = GatedLogRepo(fakeRepo)
            val bus = createBus(backgroundScope, testScheduler, repo, MutableAppForegroundState())
            bus.setLatestRevForTest("old-3a")
            val collected = mutableListOf<ChatEventBus.BusEvent>()
            val job = launch { bus.events.toList(collected) }
            bus.start()
            runCurrent()

            val gate = CompletableDeferred<Unit>()
            repo.gate = gate
            repo.responder = { cursor ->
                if (cursor == null) {
                    Result.success(ChatLogPage(entries = emptyList(), cursor = "new-1"))
                } else {
                    Result.success(
                        ChatLogPage(
                            entries =
                                listOf(
                                    ChatLogEntry.MessageCreated(rev = "old-9z", convoId = "old", message = makeMessage("x")),
                                ),
                            cursor = null,
                        ),
                    )
                }
            }
            bus.retry()
            runCurrent()
            assertEquals(1, repo.inFlight)

            bus.resetForAccountChange()
            assertNull(bus.latestRev)
            repo.gate = null
            gate.complete(Unit) // the old account response arrives late
            runCurrent()

            assertEquals("new seed wins; the late old-account response never writes the cursor", "new-1", bus.latestRev)
            assertTrue(collected.filterIsInstance<ChatEventBus.BusEvent.Logs>().isEmpty())
            job.cancel()
        }

    private fun makeMessage(id: String) =
        BlueskyMessage(
            id = id,
            rev = "rev-$id",
            senderDid = "did:plc:test",
            text = "text",
            sentAt = Date(),
        )
}
