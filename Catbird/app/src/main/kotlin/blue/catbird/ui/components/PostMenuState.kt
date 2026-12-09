package blue.catbird.ui.components

import blue.catbird.data.repository.QuoteEmbedInfo
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost

/**
 * Surface-agnostic post representation used by [computePostMenuVisibility], [PostMenuSheet],
 * [PostShareMenu], and [PostActionController] across feeds, threads, profiles, search,
 * bookmarks, lists, and notifications.
 */
data class PostMenuTarget(
    val uri: String,
    val cid: String,
    val authorDid: String,
    val authorHandle: String,
    val text: String,
    val copyableText: String = text,
    val isReply: Boolean = false,
    val rootUri: String = uri,
    val rootAuthorDid: String = extractDidFromAtUri(rootUri),
    val labels: List<String> = emptyList(),
    val langs: List<String> = emptyList(),
    val isThreadMuted: Boolean = false,
    val isAuthorMuted: Boolean = false,
    val isAuthorBlocked: Boolean = false,
    val isPinned: Boolean = false,
    val quoteEmbed: QuoteEmbedInfo? = null,
    val rawPostView: AppBskyFeedDefsPostView? = null,
    val rawRecord: AppBskyFeedPost? = null,
)

private fun extractDidFromAtUri(atUri: String): String =
    atUri.substringAfter("at://", missingDelimiterValue = "").substringBefore("/")

private fun extractQuoteEmbedInfo(embed: FeedEmbed?, viewerDid: String?): QuoteEmbedInfo? {
    val quotePost = when (embed) {
        is FeedEmbed.Record -> embed.post
        is FeedEmbed.RecordWithMedia -> embed.post
        else -> null
    } ?: return null
    if (quotePost.uri.isBlank()) return null
    val quotedDid = extractDidFromAtUri(quotePost.uri)
    return QuoteEmbedInfo(
        quotedUri = quotePost.uri,
        isOwnedByViewer = viewerDid != null && quotedDid == viewerDid,
        isDetached = quotePost.isDetached,
    )
}

fun FeedPost.toPostMenuTarget(viewerDid: String? = null): PostMenuTarget {
    val resolvedRootUri = reply?.rootUri ?: rootPost?.uri ?: uri
    val resolvedRootAuthorDid = reply?.rootAuthor?.did
        ?: rootPost?.author?.did
        ?: extractDidFromAtUri(resolvedRootUri)
    return PostMenuTarget(
        uri = uri,
        cid = cid,
        authorDid = author.did,
        authorHandle = author.handle,
        text = text,
        copyableText = text,
        isReply = reply != null || parentPost != null,
        rootUri = resolvedRootUri,
        rootAuthorDid = resolvedRootAuthorDid,
        labels = labels.map { it.value },
        langs = langs,
        isThreadMuted = threadMuted,
        isAuthorMuted = authorModeration.muted || authorModeration.mutedByListUri != null,
        isAuthorBlocked = authorModeration.blockingUri != null || authorModeration.blockingByListUri != null,
        isPinned = isPinned,
        quoteEmbed = extractQuoteEmbedInfo(embed, viewerDid),
    )
}

fun PostCardData.toPostMenuTarget(viewerDid: String? = null): PostMenuTarget {
    return PostMenuTarget(
        uri = postUri,
        cid = cid,
        authorDid = authorDid.ifBlank { extractDidFromAtUri(postUri) },
        authorHandle = authorHandle,
        text = text,
        copyableText = text,
        isReply = false,
        rootUri = postUri,
        rootAuthorDid = extractDidFromAtUri(postUri),
        quoteEmbed = extractQuoteEmbedInfo(embed, viewerDid),
    )
}

fun AppBskyFeedDefsPostView.toPostMenuTarget(
    record: AppBskyFeedPost? = null,
    quoteEmbed: QuoteEmbedInfo? = null,
    copyableText: String? = null,
): PostMenuTarget {
    val postUri = uri.value
    val rootUri = record?.reply?.root?.uri?.value ?: postUri
    val rootAuthorDid = extractDidFromAtUri(rootUri)
    val bodyText = record?.text.orEmpty()
    return PostMenuTarget(
        uri = postUri,
        cid = cid.value,
        authorDid = author.did.toString(),
        authorHandle = author.handle.value,
        text = bodyText,
        copyableText = copyableText ?: bodyText,
        isReply = record?.reply != null,
        rootUri = rootUri,
        rootAuthorDid = rootAuthorDid,
        labels = labels?.map { it.`val` }.orEmpty(),
        langs = record?.langs?.map { it.toString() }.orEmpty(),
        isThreadMuted = viewer?.threadMuted == true,
        isAuthorMuted = author.viewer?.muted == true,
        isAuthorBlocked = author.viewer?.blocking != null || author.viewer?.blockingByList != null,
        isPinned = viewer?.pinned == true,
        quoteEmbed = quoteEmbed,
        rawPostView = this,
        rawRecord = record,
    )
}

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
    target: PostMenuTarget,
    viewerDid: String?,
    hiddenPosts: Set<String> = emptySet(),
    threadgateHiddenReplies: Set<String> = emptySet(),
): PostMenuVisibility {
    val isAuthor = viewerDid != null && target.authorDid == viewerDid
    val isReply = target.isReply
    val isRootPostAuthor = viewerDid != null && target.rootAuthorDid == viewerDid

    val hiddenForMe = target.uri in hiddenPosts
    val isReplyHiddenByThreadgate = target.uri in threadgateHiddenReplies

    val canPin = isAuthor
    val canDelete = isAuthor
    val canEditInteractionSettings = isAuthor
    val canHideForMe = !isAuthor && !hiddenForMe
    val canHideReplyForEveryone = !isAuthor && isRootPostAuthor && isReply && !hiddenForMe
    val canDetachQuote = target.quoteEmbed?.isOwnedByViewer == true
    val quoteDetached = target.quoteEmbed?.isDetached == true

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
        isThreadMuted = target.isThreadMuted,
        isAuthorMuted = target.isAuthorMuted,
        isAuthorBlocked = target.isAuthorBlocked,
        isPinned = target.isPinned,
    )
}

fun computePostMenuVisibility(
    post: FeedPost,
    viewerDid: String?,
    hiddenPosts: Set<String> = emptySet(),
    threadgateHiddenReplies: Set<String> = emptySet(),
): PostMenuVisibility = computePostMenuVisibility(
    target = post.toPostMenuTarget(viewerDid),
    viewerDid = viewerDid,
    hiddenPosts = hiddenPosts,
    threadgateHiddenReplies = threadgateHiddenReplies,
)

fun computePostMenuVisibility(
    post: AppBskyFeedDefsPostView,
    record: AppBskyFeedPost?,
    viewerDid: String?,
    hiddenPosts: Set<String> = emptySet(),
    threadgateHiddenReplies: Set<String> = emptySet(),
    quoteEmbed: QuoteEmbedInfo? = null,
): PostMenuVisibility = computePostMenuVisibility(
    target = post.toPostMenuTarget(record = record, quoteEmbed = quoteEmbed),
    viewerDid = viewerDid,
    hiddenPosts = hiddenPosts,
    threadgateHiddenReplies = threadgateHiddenReplies,
)
