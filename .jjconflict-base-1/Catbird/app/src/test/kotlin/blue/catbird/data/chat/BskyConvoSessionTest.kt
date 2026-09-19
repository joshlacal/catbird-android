package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.domain.model.ChatLogEntry
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class BskyConvoSessionTest {

  private lateinit var fakeRepo: FakeBlueskyConversationRepository
  private lateinit var sessionManager: SessionManager

  private val myDid = "did:plc:me"
  private val convoId = "c1"

  @Before
  fun setUp() {
    fakeRepo = FakeBlueskyConversationRepository()
    fakeRepo.conversations = listOf(
      BlueskyConvo(
        id = convoId,
        rev = "1",
        members = emptyList(),
        lastMessage = null,
        unreadCount = 0,
        muted = false,
        status = "accepted",
      )
    )
    sessionManager = mockk(relaxed = true)
  }

  private fun createSession(scope: kotlinx.coroutines.CoroutineScope, scheduler: kotlinx.coroutines.test.TestCoroutineScheduler): BskyConvoSession {
    val bus = ChatEventBus(
      repo = fakeRepo,
      sessionManager = sessionManager,
      scope = scope,
      dispatcher = StandardTestDispatcher(scheduler),
    )
    return BskyConvoSession(
      convoId = convoId,
      myDid = myDid,
      repo = fakeRepo,
      bus = bus,
      scope = scope,
    )
  }

  @Test
  fun `init loads conversation and messages into chronological items`() = runTest {
    val session = createSession(backgroundScope, testScheduler)
    fakeRepo.conversations = listOf(
      BlueskyConvo(
        id = convoId,
        rev = "1",
        members = emptyList(),
        lastMessage = null,
        unreadCount = 0,
        muted = false,
        status = "accepted",
      )
    )
    fakeRepo.messages = listOf(
      makeMessage("m2", "second"),
      makeMessage("m1", "first"),
    )

    session.init()
    runCurrent()

    val state = session.state.value
    assertFalse(state.isLoading)
    assertEquals(2, state.items.size)
    assertEquals("m1", state.items[0].id)
    assertEquals("m2", state.items[1].id)
  }

  @Test
  fun `send enqueues message and replaces with server result on success`() = runTest {
    val session = createSession(backgroundScope, testScheduler)
    session.init()
    runCurrent()

    session.send("Hello world")
    // Optimistic pending item visible immediately
    val optimisticItems = session.state.value.items
    assertEquals(1, optimisticItems.size)
    assertTrue(optimisticItems[0].isPending)

    runCurrent()

    val finalItems = session.state.value.items
    assertEquals(1, finalItems.size)
    assertFalse(finalItems[0].isPending)
    assertEquals("Hello world", finalItems[0].text)
  }

  @Test
  fun `delete message tombstones parent reply`() = runTest {
    val session = createSession(backgroundScope, testScheduler)
    fakeRepo.messages = listOf(
      makeMessage("m2", "reply", repliedTo = BlueskyRepliedTo("m1", "did:plc:other", "parent text")),
      makeMessage("m1", "parent text"),
    )

    session.init()
    runCurrent()

    session.deleteForSelf("m1")
    runCurrent()

    val items = session.state.value.items
    assertEquals(1, items.size)
    assertEquals("m2", items[0].id)
    val replyTo = items[0].repliedTo
    assertTrue(replyTo != null && replyTo.isUnavailable)
  }

  private fun makeMessage(
    id: String,
    text: String,
    repliedTo: BlueskyRepliedTo? = null,
  ) = BlueskyMessage(
    id = id,
    rev = "rev-$id",
    senderDid = "did:plc:other",
    text = text,
    sentAt = Date(),
    repliedTo = repliedTo,
  )
}
