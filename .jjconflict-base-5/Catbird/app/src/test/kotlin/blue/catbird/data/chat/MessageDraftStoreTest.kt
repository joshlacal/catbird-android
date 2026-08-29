package blue.catbird.data.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class MessageDraftStoreTest {

  private lateinit var store: MessageDraftStore
  private lateinit var tracker: CurrentConvoTracker

  @Before
  fun setUp() {
    store = MessageDraftStore()
    tracker = CurrentConvoTracker()
  }

  @Test
  fun `set get and clear draft`() {
    assertEquals("", store.get("c1"))

    store.set("c1", "draft text")
    assertEquals("draft text", store.get("c1"))

    store.clear("c1")
    assertEquals("", store.get("c1"))
  }

  @Test
  fun `setting blank draft clears it`() {
    store.set("c1", "hello")
    store.set("c1", "   ")
    assertEquals("", store.get("c1"))
  }

  @Test
  fun `current convo tracker enter and leave`() {
    assertNull(tracker.current.value)

    tracker.enter("c1")
    assertEquals("c1", tracker.current.value)

    // Leaving another convo does not clear c1
    tracker.leave("c2")
    assertEquals("c1", tracker.current.value)

    tracker.leave("c1")
    assertNull(tracker.current.value)
  }
}
