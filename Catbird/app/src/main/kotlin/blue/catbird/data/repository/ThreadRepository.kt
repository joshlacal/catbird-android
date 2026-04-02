package blue.catbird.data.repository

import blue.catbird.domain.model.*
import com.atproto.client.ATProtoClient
import com.atproto.core.types.ATProtocolURI
import com.atproto.generated.*
// The generated Petrel union wrappers have a `value` property whose type resolves to
// the wrapper itself (name collision), so we cast through this alias to reach the actual
// standalone ThreadViewPost data class.
import com.atproto.generated.AppBskyFeedDefsThreadViewPost as StandaloneThreadViewPost
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for fetching post threads, likes, reposts, and quotes
 * from the Bluesky network via the Petrel SDK.
 */
interface ThreadRepository {
  suspend fun getThread(uri: String, depth: Int = 6, parentHeight: Int = 80): Result<ThreadTree>
  suspend fun getPostLikes(uri: String, cursor: String? = null, limit: Int = 50): Result<LikesList>
  suspend fun getPostReposts(uri: String, cursor: String? = null, limit: Int = 50): Result<RepostsList>
  suspend fun getPostQuotes(uri: String, cursor: String? = null, limit: Int = 50): Result<QuotesList>
}

@Singleton
class ThreadRepositoryImpl @Inject constructor(
  private val atProtoClient: ATProtoClient,
) : ThreadRepository {

  override suspend fun getThread(uri: String, depth: Int, parentHeight: Int): Result<ThreadTree> =
    runCatching {
      val response = atProtoClient.app.bsky.feed.getPostThread(
        AppBskyFeedGetPostThreadParameters(
          uri = ATProtocolURI(uri),
          depth = depth,
          parentHeight = parentHeight,
        )
      )

      val data = response.data
        ?: throw IllegalStateException("No data in getPostThread response (code ${response.responseCode})")

      when (val thread = data.thread) {
        is AppBskyFeedGetPostThreadOutputThreadUnion.AppBskyFeedDefsThreadViewPost -> {
          flattenThread(thread.value as StandaloneThreadViewPost)
        }
        is AppBskyFeedGetPostThreadOutputThreadUnion.AppBskyFeedDefsNotFoundPost -> {
          throw ThreadNotFoundException(uri)
        }
        is AppBskyFeedGetPostThreadOutputThreadUnion.AppBskyFeedDefsBlockedPost -> {
          throw ThreadBlockedException(uri)
        }
        is AppBskyFeedGetPostThreadOutputThreadUnion.Unexpected -> {
          throw IllegalStateException("Unexpected thread type")
        }
      }
    }.onFailure { Timber.e(it, "Failed to load thread: $uri") }

  override suspend fun getPostLikes(uri: String, cursor: String?, limit: Int): Result<LikesList> =
    runCatching {
      val response = atProtoClient.app.bsky.feed.getLikes(
        AppBskyFeedGetLikesParameters(
          uri = ATProtocolURI(uri),
          limit = limit,
          cursor = cursor,
        )
      )
      val data = response.data
        ?: throw IllegalStateException("No data in getLikes response (code ${response.responseCode})")
      LikesList(
        users = data.likes.map { like ->
          LikeUser(
            did = like.actor.did.toString(),
            handle = like.actor.handle.value,
            displayName = like.actor.displayName,
            avatarUrl = like.actor.avatar?.toString(),
            indexedAt = like.indexedAt.value,
          )
        },
        cursor = data.cursor,
      )
    }.onFailure { Timber.e(it, "Failed to load likes: $uri") }

  override suspend fun getPostReposts(uri: String, cursor: String?, limit: Int): Result<RepostsList> =
    runCatching {
      val response = atProtoClient.app.bsky.feed.getRepostedBy(
        AppBskyFeedGetRepostedByParameters(
          uri = ATProtocolURI(uri),
          limit = limit,
          cursor = cursor,
        )
      )
      val data = response.data
        ?: throw IllegalStateException("No data in getRepostedBy response (code ${response.responseCode})")
      RepostsList(
        users = data.repostedBy.map { profile ->
          RepostUser(
            did = profile.did.toString(),
            handle = profile.handle.value,
            displayName = profile.displayName,
            avatarUrl = profile.avatar?.toString(),
          )
        },
        cursor = data.cursor,
      )
    }.onFailure { Timber.e(it, "Failed to load reposts: $uri") }

  override suspend fun getPostQuotes(uri: String, cursor: String?, limit: Int): Result<QuotesList> =
    runCatching {
      val response = atProtoClient.app.bsky.feed.getQuotes(
        AppBskyFeedGetQuotesParameters(
          uri = ATProtocolURI(uri),
          limit = limit,
          cursor = cursor,
        )
      )
      val data = response.data
        ?: throw IllegalStateException("No data in getQuotes response (code ${response.responseCode})")
      QuotesList(
        posts = data.posts,
        cursor = data.cursor,
      )
    }.onFailure { Timber.e(it, "Failed to load quotes: $uri") }

  companion object {
    /**
     * Flattens the recursive [AppBskyFeedDefsThreadViewPost] tree into a
     * linear [ThreadTree] suitable for display in a LazyColumn.
     */
    fun flattenThread(root: StandaloneThreadViewPost): ThreadTree {
      // Collect ancestors by walking up the parent chain
      val ancestors = mutableListOf<ThreadPost>()
      collectAncestors(root.parent, ancestors)
      ancestors.reverse() // root-first order

      // Assign depth values: ancestors get 0..n, main gets 0
      val indexedAncestors = ancestors.mapIndexed { _, post ->
        post.copy(depth = 0) // ancestors displayed as a flat chain
      }

      val main = ThreadPost(
        post = root.post,
        depth = 0,
        isHighlighted = true,
      )

      // Flatten replies depth-first
      val replies = mutableListOf<ThreadPost>()
      root.replies?.forEach { reply ->
        collectReplies(reply, depth = 1, replies)
      }

      return ThreadTree(
        ancestors = indexedAncestors,
        main = main,
        replies = replies,
      )
    }

    private fun collectAncestors(
      parent: AppBskyFeedDefsThreadViewPostParentUnion?,
      ancestors: MutableList<ThreadPost>,
    ) {
      when (parent) {
        is AppBskyFeedDefsThreadViewPostParentUnion.ThreadViewPost -> {
          val parentView = parent.value as StandaloneThreadViewPost
          ancestors.add(
            ThreadPost(
              post = parentView.post,
              depth = 0,
              isHighlighted = false,
            )
          )
          collectAncestors(parentView.parent, ancestors)
        }
        // Skip not-found / blocked / unexpected parents
        else -> return
      }
    }

    private fun collectReplies(
      reply: AppBskyFeedDefsThreadViewPostRepliesUnion,
      depth: Int,
      replies: MutableList<ThreadPost>,
    ) {
      when (reply) {
        is AppBskyFeedDefsThreadViewPostRepliesUnion.ThreadViewPost -> {
          val replyView = reply.value as StandaloneThreadViewPost
          replies.add(
            ThreadPost(
              post = replyView.post,
              depth = depth,
              isHighlighted = false,
            )
          )
          replyView.replies?.forEach { child ->
            collectReplies(child, depth + 1, replies)
          }
        }
        // Skip not-found / blocked / unexpected replies
        else -> return
      }
    }
  }
}

class ThreadNotFoundException(uri: String) : Exception("Thread not found: $uri")
class ThreadBlockedException(uri: String) : Exception("Thread blocked: $uri")
