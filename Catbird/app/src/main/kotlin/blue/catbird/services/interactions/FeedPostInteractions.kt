package blue.catbird.services.interactions

import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.domain.model.FeedPost

suspend fun PostInteractionService.toggleLikeWithFeedback(
    post: FeedPost,
    feedbackSession: FeedFeedbackSession?,
    feedContext: String? = post.feedContext,
    reqId: String? = post.reqId,
): Result<Unit> {
    val wasLiked = post.isLiked || post.likeUri != null
    val result = toggleLike(post)
    if (result.isSuccess && !wasLiked) {
        feedbackSession?.send(
            event = FeedInteractionEvent.LIKE,
            postUri = post.uri,
            feedContext = feedContext,
            reqId = reqId,
        )
    }
    return result
}

suspend fun PostInteractionService.toggleRepostWithFeedback(
    post: FeedPost,
    feedbackSession: FeedFeedbackSession?,
    feedContext: String? = post.feedContext,
    reqId: String? = post.reqId,
): Result<Unit> {
    val wasReposted = post.isReposted || post.repostUri != null
    val result = toggleRepost(post)
    if (result.isSuccess && !wasReposted) {
        feedbackSession?.send(
            event = FeedInteractionEvent.REPOST,
            postUri = post.uri,
            feedContext = feedContext,
            reqId = reqId,
        )
    }
    return result
}
