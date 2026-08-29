package blue.catbird.feature.chat

import blue.catbird.feature.chat.bluesky.MessageEmbedDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageEmbedDetectorTest {

  @Test
  fun `detects bsky app post url and builds record uri`() {
    val uri = MessageEmbedDetector.detectPostUri("look https://bsky.app/profile/alice.bsky.social/post/3kabc123 wow")
    assertEquals("at://alice.bsky.social/app.bsky.feed.post/3kabc123", uri)
  }

  @Test
  fun `detects bsky app post url with www prefix`() {
    val uri = MessageEmbedDetector.detectPostUri("https://www.bsky.app/profile/did:plc:123/post/3kxyz")
    assertEquals("at://did:plc:123/app.bsky.feed.post/3kxyz", uri)
  }

  @Test
  fun `returns null for non-post urls`() {
    assertNull(MessageEmbedDetector.detectPostUri("https://bsky.app/profile/alice.bsky.social/lists/xyz"))
    assertNull(MessageEmbedDetector.detectPostUri("https://google.com"))
    assertNull(MessageEmbedDetector.detectPostUri("just some normal message text"))
  }
}
