package blue.catbird.ui.components

import blue.catbird.data.repository.QuoteEmbedInfo
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost

data class PostMenuVisibility(
    val isAuthor: Boolean,
    val isReply: Boolean,
    val isRootPostAuthor: Boolean,
    val canPin: Boolean,
    val canDelete: Boolean,
    val canEditInteractionSettings: Boolean,
    val canHideForMe: Boolean,
    val canHideReplyForEveryone: Boolean,
    val isReplyHiddenByThreadgate: Boolean,
    val canDetachQuote: Boolean,
    val quoteDetached: Boolean,
    val isThreadMuted: Boolean,
    val isAuthorMuted: Boolean,
    val isAuthorBlocked: Boolean,
    val isPinned: Boolean,
)

fun computePostMenuVisibility(
    post: AppBskyFeedDefsPostView,
    record: AppBskyFeedPost?,
    viewerDid: String?,
    hiddenPosts: Set<String> = emptySet(),
    threadgateHiddenReplies: Set<String> = emptySet(),
    quoteEmbed: QuoteEmbedInfo? = null,
): PostMenuVisibility {
    val postUri = post.uri.value
    val authorDid = post.author.did.toString()
    val isAuthor = viewerDid != null && authorDid == viewerDid
    val isReply = record?.reply != null
    val rootAuthorDid = record?.reply?.root?.uri?.value?.substringAfter("at://")?.substringBefore("/")
        ?: postUri.substringAfter("at://").substringBefore("/")
    val isRootPostAuthor = viewerDid != null && rootAuthorDid == viewerDid

    val hiddenForMe = postUri in hiddenPosts
    val isReplyHiddenByThreadgate = postUri in threadgateHiddenReplies

    val canPin = isAuthor
    val canDelete = isAuthor
    val canEditInteractionSettings = isAuthor
    val canHideForMe = !isAuthor && !hiddenForMe
    val canHideReplyForEveryone = !isAuthor && isRootPostAuthor && isReply && !hiddenForMe
    val canDetachQuote = quoteEmbed?.isOwnedByViewer == true
    val quoteDetached = quoteEmbed?.isDetached == true

    val isThreadMuted = post.viewer?.threadMuted == true
    val isAuthorMuted = post.author.viewer?.muted == true
    val isAuthorBlocked = post.author.viewer?.blocking != null || post.author.viewer?.blockingByList != null
    val isPinned = post.viewer?.pinned == true

    return PostMenuVisibility(
        isAuthor = isAuthor,
        isReply = isReply,
        isRootPostAuthor = isRootPostAuthor,
        canPin = canPin,
        canDelete = canDelete,
        canEditInteractionSettings = canEditInteractionSettings,
        canHideForMe = canHideForMe,
        canHideReplyForEveryone = canHideReplyForEveryone,
        isReplyHiddenByThreadgate = isReplyHiddenByThreadgate,
        canDetachQuote = canDetachQuote,
        quoteDetached = quoteDetached,
        isThreadMuted = isThreadMuted,
        isAuthorMuted = isAuthorMuted,
        isAuthorBlocked = isAuthorBlocked,
        isPinned = isPinned,
    )
}
