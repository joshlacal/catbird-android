package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.ChatLogEntry
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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
  private val testDispatcher = StandardTestDispatcher()
  private val testScope = TestScope(testDispatcher)
  private lateinit var bus: ChatEventBus

  @Before
  fun setUp() {
    fakeRepo = FakeBlueskyConversationRepository()
    sessionManager = mockk(relaxed = true)
    bus = ChatEventBus(
      repo = fakeRepo,
      sessionManager = sessionManager,
      scope = testScope,
      dispatcher = testDispatcher,
    )
  }

  @Test
  fun `start seeds cursor without emitting seed batch`() = testScope.runTest {
    val seedEntry = ChatLogEntry.MessageCreated(
      rev = "3a",
      convoId = "c1",
      message = makeMessage("m1"),
    )
    fakeRepo.logEntries = listOf(seedEntry)

    val collected = mutableListOf<ChatEventBus.BusEvent>()
    val job = launch { bus.events.toList(collected) }

    bus.start()
    advanceUntilIdle()

    assertEquals("3a", bus.latestRev)
    // Connected event emitted, but no Logs event for seed
    assertTrue(collected.any { it is ChatEventBus.BusEvent.Connected })
    assertEquals(0, collected.filterIsInstance<ChatEventBus.BusEvent.Logs>().size)

    job.cancel()
  }

  @Test
  fun `tick emits new logs and advances latestRev monotonically`() = testScope.runTest {
    bus.setLatestRevForTest("3a")

    val newEntry = ChatLogEntry.MessageCreated(
      rev = "3b",
      convoId = "c1",
      message = makeMessage("m2"),
    )
    fakeRepo.logEntries = listOf(newEntry)

    val collected = mutableListOf<ChatEventBus.BusEvent>()
    val job = launch { bus.events.toList(collected) }

    bus.start()
    advanceTimeBy(ChatEventBus.DEFAULT_POLL_MS + 10)

    assertEquals("3b", bus.latestRev)
    val logs = collected.filterIsInstance<ChatEventBus.BusEvent.Logs>()
    assertTrue(logs.isNotEmpty())
    assertEquals(1, logs[0].entries.size)
    assertEquals("3b", logs[0].entries[0].rev)

    job.cancel()
  }

  @Test
  fun `requestPollInterval adjusts effective interval and restores on close`() {
    assertEquals(ChatEventBus.DEFAULT_POLL_MS, bus.computeEffectiveInterval())

    val handle = bus.requestPollInterval(ChatEventBus.ACTIVE_POLL_MS)
    assertEquals(ChatEventBus.ACTIVE_POLL_MS, bus.computeEffectiveInterval())

    handle.close()
    assertEquals(ChatEventBus.DEFAULT_POLL_MS, bus.computeEffectiveInterval())
  }

  @Test
  fun `eventsFor filters logs by convoId`() = testScope.runTest {
    bus.setLatestRevForTest("3a")

    val entryC1 = ChatLogEntry.MessageCreated(rev = "3b", convoId = "c1", message = makeMessage("m1"))
    val entryC2 = ChatLogEntry.MessageCreated(rev = "3c", convoId = "c2", message = makeMessage("m2"))
    fakeRepo.logEntries = listOf(entryC1, entryC2)

    val c1Collected = mutableListOf<ChatEventBus.BusEvent>()
    val job = launch { bus.eventsFor("c1").toList(c1Collected) }

    bus.start()
    advanceTimeBy(ChatEventBus.DEFAULT_POLL_MS + 10)

    val c1Logs = c1Collected.filterIsInstance<ChatEventBus.BusEvent.Logs>()
    assertTrue(c1Logs.isNotEmpty())
    assertEquals(1, c1Logs[0].entries.size)
    assertEquals("c1", c1Logs[0].entries[0].convoId)

    job.cancel()
  }

  @Test
  fun `stop resets latestRev and cancels polling`() = testScope.runTest {
    bus.setLatestRevForTest("3a")
    bus.start()
    advanceUntilIdle()

    bus.stop()
    assertNull(bus.latestRev)
  }

  private fun makeMessage(id: String) = BlueskyMessage(
    id = id,
    rev = "rev-$id",
    senderDid = "did:plc:test",
    text = "text",
    sentAt = Date(),
  )
}
