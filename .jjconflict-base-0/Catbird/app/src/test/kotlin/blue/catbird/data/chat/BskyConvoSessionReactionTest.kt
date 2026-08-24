package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyReaction
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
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
  private val testDispatcher = StandardTestDispatcher()
  private val testScope = TestScope(testDispatcher)
  private lateinit var bus: ChatEventBus
  private lateinit var session: BskyConvoSession

  private val myDid = "did:plc:me"
  private val convoId = "c1"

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
    session = BskyConvoSession(
      convoId = convoId,
      myDid = myDid,
      repo = fakeRepo,
      bus = bus,
      scope = testScope,
    )
  }

  @Test
  fun `adding reaction updates message optimistically and confirms with server`() = testScope.runTest {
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
    advanceUntilIdle()

    session.addReaction("m1", "👍")
    val optimisticMsg = session.state.value.items.first { it.id == "m1" }
    assertEquals(1, optimisticMsg.reactions.size)
    assertEquals("👍", optimisticMsg.reactions[0].value)

    advanceUntilIdle()

    val finalMsg = session.state.value.items.first { it.id == "m1" }
    assertEquals(1, finalMsg.reactions.size)
  }

  @Test
  fun `sixth own reaction is blocked client-side with snackbar`() = testScope.runTest {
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
    advanceUntilIdle()

    session.addReaction("m1", "🔥")
    advanceUntilIdle()

    val msg = session.state.value.items.first { it.id == "m1" }
    assertEquals(5, msg.reactions.size)
    assertNotNull(session.state.value.snackbarMessage)
    assertEquals("Maximum of 5 reactions", session.state.value.snackbarMessage)
  }

  @Test
  fun `toggle reaction removes existing reaction`() = testScope.runTest {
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
    advanceUntilIdle()

    session.toggleReaction("m1", "❤️")
    advanceUntilIdle()

    val msg = session.state.value.items.first { it.id == "m1" }
    assertTrue(msg.reactions.none { it.value == "❤️" && it.senderDid == myDid })
  }
}
