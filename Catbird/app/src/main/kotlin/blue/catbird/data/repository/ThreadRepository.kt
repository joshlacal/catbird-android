package blue.catbird.data.repository

import blue.catbird.domain.model.*
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.*
// The generated Petrel union wrappers have a `value` property whose type resolves to
// the wrapper itself (name collision), so we cast through this alias to reach the actual
// standalone ThreadViewPost data class.
import blue.catbird.petrel.generated.AppBskyFeedDefsThreadViewPost as StandaloneThreadViewPost
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for fetching post threads, likes, reposts, and quotes
 * from the Bluesky network via the Petrel SDK.
 */
interface ThreadRepository {
    suspend fun getThread(
        uri: String,
        depth: Int = 6,
        parentHeight: Int = 80,
    ): Result<ThreadTree>

    suspend fun getThreadV2(
        anchor: String,
        above: Boolean = true,
        below: Int = 10,
        branchingFactor: Int? = null,
        sort: String? = null,
    ): Result<ThreadV2>

    suspend fun getThreadOtherV2(anchor: String): Result<List<ThreadItemV2>>

    suspend fun getPostLikes(
        uri: String,
        cursor: String? = null,
        limit: Int = 50,
    ): Result<LikesList>

    suspend fun getPostReposts(
        uri: String,
        cursor: String? = null,
        limit: Int = 50,
    ): Result<RepostsList>

    suspend fun getPostQuotes(
        uri: String,
        cursor: String? = null,
        limit: Int = 50,
    ): Result<QuotesList>
}

@Singleton
class ThreadRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
    ) : ThreadRepository {
        override suspend fun getThread(
            uri: String,
            depth: Int,
            parentHeight: Int,
        ): Result<ThreadTree> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getPostThread(
                        AppBskyFeedGetPostThreadParameters(
                            uri = ATProtocolURI(uri),
                            depth = depth,
                            parentHeight = parentHeight,
                        ),
                    )

                val data =
                    response.data
                        ?: throw IllegalStateException("No data in getPostThread response (code ${response.responseCode})")

                when (val thread = data.thread) {
                    is AppBskyFeedGetPostThreadOutputThreadUnion.ThreadViewPost -> {
                        flattenThread(thread.value as StandaloneThreadViewPost)
                    }
                    is AppBskyFeedGetPostThreadOutputThreadUnion.NotFoundPost -> {
                        throw ThreadNotFoundException(uri)
                    }
                    is AppBskyFeedGetPostThreadOutputThreadUnion.BlockedPost -> {
                        throw ThreadBlockedException(uri)
                    }
                    is AppBskyFeedGetPostThreadOutputThreadUnion.Unexpected -> {
                        throw IllegalStateException("Unexpected thread type")
                    }
                }
            }.onFailure { Timber.e(it, "Failed to load thread: $uri") }

        override suspend fun getThreadV2(
            anchor: String,
            above: Boolean,
            below: Int,
            branchingFactor: Int?,
            sort: String?,
        ): Result<ThreadV2> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getPostThreadV2(
                        AppBskyUnspeccedGetPostThreadV2Parameters(
                            anchor = ATProtocolURI(anchor),
                            above = above,
                            below = below,
                            branchingFactor = branchingFactor,
                            sort = sort,
                        ),
                    )
                val data =
                    response.data
                        ?: throw IllegalStateException("No data in getPostThreadV2 response (code ${response.responseCode})")

                ThreadV2(
                    items = data.thread.map { it.toThreadItemV2() },
                    hasOtherReplies = data.hasOtherReplies,
                )
            }.onFailure { Timber.e(it, "Failed to load V2 thread: $anchor") }

        override suspend fun getThreadOtherV2(anchor: String): Result<List<ThreadItemV2>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getPostThreadOtherV2(
                        AppBskyUnspeccedGetPostThreadOtherV2Parameters(
                            anchor = ATProtocolURI(anchor),
                        ),
                    )
                val data =
                    response.data
                        ?: throw IllegalStateException("No data in getPostThreadOtherV2 response (code ${response.responseCode})")

                data.thread.map { item ->
                    when (val v = item.value) {
                        is AppBskyUnspeccedGetPostThreadOtherV2ThreadItemValueUnion.ThreadItemPost ->
                            ThreadItemV2(
                                uri = item.uri.value,
                                depth = item.depth.toThreadDepth(),
                                post = v.value.post,
                            )
                        is AppBskyUnspeccedGetPostThreadOtherV2ThreadItemValueUnion.Unexpected ->
                            ThreadItemV2(uri = item.uri.value, depth = item.depth.toThreadDepth(), post = null)
                    }
                }
            }.onFailure { Timber.e(it, "Failed to load V2 other thread: $anchor") }

        override suspend fun getPostLikes(
            uri: String,
            cursor: String?,
            limit: Int,
        ): Result<LikesList> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getLikes(
                        AppBskyFeedGetLikesParameters(
                            uri = ATProtocolURI(uri),
                            limit = limit,
                            cursor = cursor,
                        ),
                    )
                val data =
                    response.data
                        ?: throw IllegalStateException("No data in getLikes response (code ${response.responseCode})")
                LikesList(
                    users =
                        data.likes.map { like ->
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

        override suspend fun getPostReposts(
            uri: String,
            cursor: String?,
            limit: Int,
        ): Result<RepostsList> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getRepostedBy(
                        AppBskyFeedGetRepostedByParameters(
                            uri = ATProtocolURI(uri),
                            limit = limit,
                            cursor = cursor,
                        ),
                    )
                val data =
                    response.data
                        ?: throw IllegalStateException("No data in getRepostedBy response (code ${response.responseCode})")
                RepostsList(
                    users =
                        data.repostedBy.map { profile ->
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

        override suspend fun getPostQuotes(
            uri: String,
            cursor: String?,
            limit: Int,
        ): Result<QuotesList> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getQuotes(
                        AppBskyFeedGetQuotesParameters(
                            uri = ATProtocolURI(uri),
                            limit = limit,
                            cursor = cursor,
                        ),
                    )
                val data =
                    response.data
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
                val visitedUris = mutableSetOf(root.post.uri.value)

                // Collect ancestors by walking up the parent chain with cycle protection
                val ancestors = mutableListOf<ThreadPost>()
                collectAncestors(root.parent, ancestors, visitedUris)
                ancestors.reverse() // root-first order

                // Assign depth values: ancestors get 0..n, main gets 0
                val indexedAncestors =
                    ancestors.mapIndexed { _, post ->
                        post.copy(depth = 0) // ancestors displayed as a flat chain
                    }

                val main =
                    ThreadPost(
                        post = root.post,
                        depth = 0,
                        isHighlighted = true,
                    )

                // Flatten replies depth-first with cycle protection
                val replies = mutableListOf<ThreadPost>()
                root.replies?.forEach { reply ->
                    collectReplies(reply, depth = 1, replies, visitedUris)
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
                visitedUris: MutableSet<String>,
            ) {
                var current = parent
                while (current is AppBskyFeedDefsThreadViewPostParentUnion.ThreadViewPost) {
                    val parentView = current.value as StandaloneThreadViewPost
                    val uri = parentView.post.uri.value
                    if (!visitedUris.add(uri)) {
                        break
                    }
                    ancestors.add(
                        ThreadPost(
                            post = parentView.post,
                            depth = 0,
                            isHighlighted = false,
                        ),
                    )
                    current = parentView.parent
                }
            }

            private fun collectReplies(
                reply: AppBskyFeedDefsThreadViewPostRepliesUnion,
                depth: Int,
                replies: MutableList<ThreadPost>,
                visitedUris: MutableSet<String>,
            ) {
                when (reply) {
                    is AppBskyFeedDefsThreadViewPostRepliesUnion.ThreadViewPost -> {
                        val replyView = reply.value as StandaloneThreadViewPost
                        val uri = replyView.post.uri.value
                        if (!visitedUris.add(uri)) return
                        replies.add(
                            ThreadPost(
                                post = replyView.post,
                                depth = depth,
                                isHighlighted = false,
                            ),
                        )
                        replyView.replies?.forEach { child ->
                            collectReplies(child, depth + 1, replies, visitedUris)
                        }
                    }
                    // Skip not-found / blocked / unexpected replies
                    else -> return
                }
            }
        }
    }

private fun AppBskyUnspeccedGetPostThreadV2ThreadItem.toThreadItemV2(): ThreadItemV2 =
    when (val v = value) {
        is AppBskyUnspeccedGetPostThreadV2ThreadItemValueUnion.ThreadItemPost ->
            ThreadItemV2(
                uri = uri.value,
                depth = depth.toThreadDepth(),
                post = v.value.post,
                mutedByViewer = v.value.mutedByViewer,
                hiddenByThreadgate = v.value.hiddenByThreadgate,
                moreReplies =
                    v.value.moreReplies
                        .coerceIn(0L, Int.MAX_VALUE.toLong())
                        .toInt(),
                moreParents = v.value.moreParents,
            )
        is AppBskyUnspeccedGetPostThreadV2ThreadItemValueUnion.ThreadItemBlocked ->
            ThreadItemV2(uri = uri.value, depth = depth.toThreadDepth(), post = null, isBlocked = true)
        is AppBskyUnspeccedGetPostThreadV2ThreadItemValueUnion.ThreadItemNotFound ->
            ThreadItemV2(uri = uri.value, depth = depth.toThreadDepth(), post = null, isNotFound = true)
        is AppBskyUnspeccedGetPostThreadV2ThreadItemValueUnion.ThreadItemNoUnauthenticated ->
            ThreadItemV2(uri = uri.value, depth = depth.toThreadDepth(), post = null, isNoUnauthenticated = true)
        is AppBskyUnspeccedGetPostThreadV2ThreadItemValueUnion.Unexpected ->
            ThreadItemV2(uri = uri.value, depth = depth.toThreadDepth(), post = null)
    }

class ThreadNotFoundException(
    uri: String,
) : Exception("Thread not found: $uri")

class ThreadBlockedException(
    uri: String,
) : Exception("Thread blocked: $uri")

// Thread ancestors have negative depth. Preserve its sign for tree traversal.
private fun Long.toThreadDepth(): Int = coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
