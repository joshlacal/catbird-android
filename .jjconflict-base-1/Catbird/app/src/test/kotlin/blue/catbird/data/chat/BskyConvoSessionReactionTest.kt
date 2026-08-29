package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyReaction
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class BskyConvoSessionReactionTest {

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
  fun `adding reaction updates message optimistically and confirms with server`() = runTest {
    val session = createSession(backgroundScope, testScheduler)
    fakeRepo.messages = listOf(
      BlueskyMessage(
        id = "m1",
        rev = "1",
        senderDid = "did:plc:other",
        text = "Hello",
        sentAt = Date(),
      )
    )

    session.init()
    runCurrent()

    session.addReaction("m1", "👍")
    val optimisticMsg = session.state.value.items.first { it.id == "m1" }
    assertEquals(1, optimisticMsg.reactions.size)
    assertEquals("👍", optimisticMsg.reactions[0].value)

    runCurrent()

    val finalMsg = session.state.value.items.first { it.id == "m1" }
    assertEquals(1, finalMsg.reactions.size)
  }

  @Test
  fun `sixth own reaction is blocked client-side with snackbar`() = runTest {
    val session = createSession(backgroundScope, testScheduler)
    val existingReactions = (1..5).map {
      BlueskyReaction(value = "emoji$it", senderDid = myDid, createdAt = Date())
    }
    fakeRepo.messages = listOf(
      BlueskyMessage(
        id = "m1",
        rev = "1",
        senderDid = "did:plc:other",
        text = "Hello",
        sentAt = Date(),
        reactions = existingReactions,
      )
    )

    session.init()
    runCurrent()

    session.addReaction("m1", "🔥")
    runCurrent()

    val msg = session.state.value.items.first { it.id == "m1" }
    assertEquals(5, msg.reactions.size)
    assertNotNull(session.state.value.snackbarMessage)
    assertEquals("Maximum of 5 reactions", session.state.value.snackbarMessage)
  }

  @Test
  fun `toggle reaction removes existing reaction`() = runTest {
    val session = createSession(backgroundScope, testScheduler)
    val existingReactions = listOf(
      BlueskyReaction(value = "❤️", senderDid = myDid, createdAt = Date())
    )
    fakeRepo.messages = listOf(
      BlueskyMessage(
        id = "m1",
        rev = "1",
        senderDid = "did:plc:other",
        text = "Hello",
        sentAt = Date(),
        reactions = existingReactions,
      )
    )

    session.init()
    runCurrent()

    session.toggleReaction("m1", "❤️")
    runCurrent()

    val msg = session.state.value.items.first { it.id == "m1" }
    assertTrue(msg.reactions.none { it.value == "❤️" && it.senderDid == myDid })
  }
}
