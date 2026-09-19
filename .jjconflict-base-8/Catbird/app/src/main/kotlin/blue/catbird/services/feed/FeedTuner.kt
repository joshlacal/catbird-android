package blue.catbird.services.feed

import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedReason

class FeedTuner {

  data class FeedSlice(
    val id: String,
    val items: List<FeedSliceItem>,
    val isIncompleteThread: Boolean,
    val rootUri: String?,
    val reason: FeedReason?,
    val displayMode: ThreadDisplayMode,
  )

  data class FeedSliceItem(
    val post: FeedPost,
    val parentAuthor: FeedAuthor?,
  )

  enum class ThreadDisplayMode {
    STANDARD,
    EXPANDED,
    COLLAPSED,
  }

  data class TunerSettings(
    val hideReplies: Boolean = false,
    val hideRepliesByUnfollowed: Boolean = false,
    val hideReposts: Boolean = false,
    val hideQuotePosts: Boolean = false,
    val hideNonPreferredLanguages: Boolean = false,
    val preferredLanguages: Set<String> = emptySet(),
    val blockedUsers: Set<String> = emptySet(),
    val mutedUsers: Set<String> = emptySet(),
    val hiddenPosts: Set<String> = emptySet(),
  )

  private val seenUris = mutableSetOf<String>()

  fun tune(posts: List<FeedPost>, settings: TunerSettings): List<FeedSlice> {
    val filtered = posts.filter { shouldShow(it, settings) }

    val groups = LinkedHashMap<String, MutableList<FeedPost>>()
    for (post in filtered) {
      val groupKey = post.reply?.rootUri ?: post.uri
      if (post.uri in seenUris) continue
      seenUris.add(post.uri)
      groups.getOrPut(groupKey) { mutableListOf() }.add(post)
    }

    return groups.map { (rootUri, groupPosts) ->
      val items = groupPosts.map { post ->
        FeedSliceItem(
          post = post,
          parentAuthor = post.reply?.parentAuthor,
        )
      }
      val displayMode = when {
        items.size <= 2 -> ThreadDisplayMode.STANDARD
        items.size <= 4 -> ThreadDisplayMode.EXPANDED
        else -> ThreadDisplayMode.COLLAPSED
      }
      FeedSlice(
        id = groupPosts.first().uri,
        items = items,
        isIncompleteThread = items.size > 1 && groupPosts.first().uri != rootUri,
        rootUri = rootUri,
        reason = groupPosts.first().reason,
        displayMode = displayMode,
      )
    }
  }

  fun resetDeduplication() {
    seenUris.clear()
  }

  private fun shouldShow(post: FeedPost, settings: TunerSettings): Boolean {
    if (post.uri in settings.hiddenPosts) return false
    if (post.author.did in settings.blockedUsers) return false
    if (post.author.did in settings.mutedUsers) return false
    if (settings.hideReplies && post.reply != null && post.reason == null) return false
    if (settings.hideReposts && post.reason is FeedReason.Repost) return false
    return true
  }
}
