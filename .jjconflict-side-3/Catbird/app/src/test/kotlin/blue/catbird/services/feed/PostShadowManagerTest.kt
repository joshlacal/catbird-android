package blue.catbird.services.feed

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostShadowManagerTest {

  private lateinit var manager: PostShadowManager

  @Before
  fun setup() {
    manager = PostShadowManager()
  }

  @Test
  fun `getShadow returns null for unknown post`() {
    assertNull(manager.getShadow("at://unknown"))
  }

  @Test
  fun `setLiked creates shadow and sets likeUri`() {
    manager.setLiked("at://post/1", "at://like/1")
    val shadow = manager.getShadow("at://post/1")
    assertNotNull(shadow)
    assertEquals("at://like/1", shadow!!.likeUri)
  }

  @Test
  fun `setLiked with null clears likeUri`() {
    manager.setLiked("at://post/1", "at://like/1")
    manager.setLiked("at://post/1", null)
    assertNull(manager.getShadow("at://post/1")!!.likeUri)
  }

  @Test
  fun `setReposted creates shadow and sets repostUri`() {
    manager.setReposted("at://post/1", "at://repost/1")
    assertEquals("at://repost/1", manager.getShadow("at://post/1")!!.repostUri)
  }

  @Test
  fun `setBookmarked updates bookmark state`() {
    manager.setBookmarked("at://post/1", true)
    assertTrue(manager.getShadow("at://post/1")!!.bookmarked)
    manager.setBookmarked("at://post/1", false)
    assertFalse(manager.getShadow("at://post/1")!!.bookmarked)
  }

  @Test
  fun `setLikeCount updates count`() {
    manager.setLikeCount("at://post/1", 42)
    assertEquals(42, manager.getShadow("at://post/1")!!.likeCount)
  }

  @Test
  fun `updateShadow applies transform`() {
    manager.setLiked("at://post/1", "at://like/1")
    manager.updateShadow("at://post/1") { it.copy(repostUri = "at://repost/1") }
    val shadow = manager.getShadow("at://post/1")!!
    assertEquals("at://like/1", shadow.likeUri)
    assertEquals("at://repost/1", shadow.repostUri)
  }

  @Test
  fun `shadowUpdates emits postUri on change`() = runTest {
    val emissions = mutableListOf<String>()
    val job = launch(UnconfinedTestDispatcher(testScheduler)) {
      manager.shadowUpdates.collect { emissions.add(it) }
    }
    manager.setLiked("at://post/1", "at://like/1")
    manager.setReposted("at://post/2", "at://repost/1")
    assertEquals(listOf("at://post/1", "at://post/2"), emissions)
    job.cancel()
  }

  @Test
  fun `clearAll removes all shadows`() {
    manager.setLiked("at://post/1", "at://like/1")
    manager.setReposted("at://post/2", "at://repost/1")
    manager.clearAll()
    assertNull(manager.getShadow("at://post/1"))
    assertNull(manager.getShadow("at://post/2"))
  }
}
