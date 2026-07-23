package blue.catbird.services.feed

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PostShadowManager @Inject constructor() {

  data class PostShadow(
    val likeUri: String? = null,
    val repostUri: String? = null,
    val bookmarked: Boolean = false,
    val likeCount: Int? = null,
    val repostCount: Int? = null,
    val replyCount: Int? = null,
  )

  private val shadows = ConcurrentHashMap<String, PostShadow>()

  private val _shadowUpdates = MutableSharedFlow<String>(extraBufferCapacity = 64)
  val shadowUpdates: SharedFlow<String> = _shadowUpdates.asSharedFlow()

  fun getShadow(postUri: String): PostShadow? = shadows[postUri]

  fun updateShadow(postUri: String, transform: (PostShadow) -> PostShadow) {
    shadows.compute(postUri) { _, existing ->
      transform(existing ?: PostShadow())
    }
    _shadowUpdates.tryEmit(postUri)
  }

  fun setLiked(postUri: String, likeUri: String?) {
    updateShadow(postUri) { it.copy(likeUri = likeUri) }
  }

  fun setReposted(postUri: String, repostUri: String?) {
    updateShadow(postUri) { it.copy(repostUri = repostUri) }
  }

  fun setBookmarked(postUri: String, bookmarked: Boolean) {
    updateShadow(postUri) { it.copy(bookmarked = bookmarked) }
  }

  fun setLikeCount(postUri: String, count: Int) {
    updateShadow(postUri) { it.copy(likeCount = count) }
  }

  fun setRepostCount(postUri: String, count: Int) {
    updateShadow(postUri) { it.copy(repostCount = count) }
  }

  fun setReplyCount(postUri: String, count: Int) {
    updateShadow(postUri) { it.copy(replyCount = count) }
  }

  fun clearAll() {
    shadows.clear()
  }
}
