package blue.catbird.services.interactions

import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.domain.model.FeedPost

suspend fun PostInteractionService.toggleLikeWithFeedback(
    post: FeedPost,
    feedbackSession: FeedFeedbackSession?,
) {
    toggleLike(post)
    feedbackSession?.send(
        event = FeedInteractionEvent.LIKE,
        postUri = post.uri,
        feedContext = post.feedContext,
        reqId = post.reqId,
    )
}

suspend fun PostInteractionService.toggleRepostWithFeedback(
    post: FeedPost,
    feedbackSession: FeedFeedbackSession?,
) {
    toggleRepost(post)
    feedbackSession?.send(
        event = FeedInteractionEvent.REPOST,
        postUri = post.uri,
        feedContext = post.feedContext,
        reqId = post.reqId,
    )
}
