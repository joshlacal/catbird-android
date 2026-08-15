package blue.catbird.ui.feed

import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.PostShadowManager

/**
 * Per-post interaction state that survives list recycling.
 *
 * Reads interaction state from [PostShadowManager] when a shadow exists,
 * falling back to the [FeedPost] data from the server. Created and cached
 * by [FeedStateManager] — keyed by post URI.
 */
class FeedPostViewModel(
  initialPost: FeedPost,
  private val shadowManager: PostShadowManager,
) {
  var post: FeedPost = initialPost
    private set

  val isLiked: Boolean
    get() {
      val shadow = shadowManager.getShadow(post.uri)
      return if (shadow != null) shadow.likeUri != null else post.isLiked
    }

  val isReposted: Boolean
    get() {
      val shadow = shadowManager.getShadow(post.uri)
      return if (shadow != null) shadow.repostUri != null else post.isReposted
    }

  val isBookmarked: Boolean
    get() = shadowManager.getShadow(post.uri)?.bookmarked ?: post.isBookmarked

  val likeCount: Int
    get() = shadowManager.getShadow(post.uri)?.likeCount ?: post.likeCount

  val repostCount: Int
    get() = shadowManager.getShadow(post.uri)?.repostCount ?: post.repostCount

  val replyCount: Int
    get() = shadowManager.getShadow(post.uri)?.replyCount ?: post.replyCount

  fun initializeShadow() {
    shadowManager.updateShadow(post.uri) { existing ->
      existing.copy(
        likeUri = existing.likeUri ?: post.likeUri,
        repostUri = existing.repostUri ?: post.repostUri,
        bookmarked = existing.bookmarked || post.isBookmarked,
        likeCount = existing.likeCount ?: post.likeCount,
        repostCount = existing.repostCount ?: post.repostCount,
        replyCount = existing.replyCount ?: post.replyCount,
      )
    }
  }

  fun updatePost(newPost: FeedPost) {
    post = newPost
  }

  fun optimisticToggleLike(): Boolean {
    val wasLiked = isLiked
    val currentCount = likeCount
    if (wasLiked) {
      shadowManager.setLiked(post.uri, null)
      shadowManager.setLikeCount(post.uri, (currentCount - 1).coerceAtLeast(0))
    } else {
      shadowManager.setLiked(post.uri, "pending")
      shadowManager.setLikeCount(post.uri, currentCount + 1)
    }
    return !wasLiked
  }

  fun optimisticToggleRepost(): Boolean {
    val wasReposted = isReposted
    val currentCount = repostCount
    if (wasReposted) {
      shadowManager.setReposted(post.uri, null)
      shadowManager.setRepostCount(post.uri, (currentCount - 1).coerceAtLeast(0))
    } else {
      shadowManager.setReposted(post.uri, "pending")
      shadowManager.setRepostCount(post.uri, currentCount + 1)
    }
    return !wasReposted
  }

  fun optimisticToggleBookmark(): Boolean {
    val wasBookmarked = isBookmarked
    shadowManager.setBookmarked(post.uri, !wasBookmarked)
    return !wasBookmarked
  }

  fun revertLike(wasLiked: Boolean, originalCount: Int, originalUri: String?) {
    shadowManager.setLiked(post.uri, originalUri)
    shadowManager.setLikeCount(post.uri, originalCount)
  }

  fun revertRepost(wasReposted: Boolean, originalCount: Int, originalUri: String?) {
    shadowManager.setReposted(post.uri, originalUri)
    shadowManager.setRepostCount(post.uri, originalCount)
  }

  fun revertBookmark(wasBookmarked: Boolean) {
    shadowManager.setBookmarked(post.uri, wasBookmarked)
  }

  fun confirmLike(likeUri: String) {
    shadowManager.setLiked(post.uri, likeUri)
  }

  fun confirmRepost(repostUri: String) {
    shadowManager.setReposted(post.uri, repostUri)
  }
}
