package blue.catbird.domain.feed

import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.ThreadSliceKind

typealias FeedTunerFn = (FeedTuner, List<FeedSlice>, Boolean) -> List<FeedSlice>

class FeedTuner(
    private val tunerFns: List<FeedTunerFn> = emptyList(),
) {
    private val seenKeys = mutableSetOf<String>()
    private val seenUris = mutableSetOf<String>()
    private val seenRootUris = mutableSetOf<String>()
    internal var hasMatchedPreferredLang: Boolean = false
        private set

    fun tune(
        page: List<FeedPost>,
        dryRun: Boolean = false,
    ): List<FeedSlice> {
        val initialSlices =
            page.map { post ->
                createSlice(post)
            }

        // Deduplication phase
        val dedupedSlices = mutableListOf<FeedSlice>()
        for (slice in initialSlices) {
            if (slice.isFallbackMarker) {
                dedupedSlices.add(slice)
                continue
            }

            // 1. Exact repeat slice
            if (slice.key in seenKeys) {
                continue
            }

            // Repost of a reply bypasses dedupe
            if (slice.isRepost && slice.isReply) {
                if (!dryRun) {
                    seenKeys.add(slice.key)
                    seenUris.addAll(slice.items.map { it.uri })
                }
                dedupedSlices.add(slice)
                continue
            }

            // If last item was seen, drop whole slice
            if (slice.post.uri in seenUris) {
                continue
            }

            // Splice off contiguous leading seen items
            var firstNewIndex = 0
            while (firstNewIndex < slice.items.size && slice.items[firstNewIndex].uri in seenUris) {
                firstNewIndex++
            }

            val remainingItems = slice.items.subList(firstNewIndex, slice.items.size)
            if (remainingItems.isEmpty()) {
                continue
            }

            val adjustedSlice =
                if (remainingItems.size != slice.items.size) {
                    slice.copy(
                        items = remainingItems,
                        isIncompleteThread = true,
                    )
                } else {
                    slice
                }

            if (!dryRun) {
                seenKeys.add(slice.key)
                seenUris.addAll(remainingItems.map { it.uri })
            }

            dedupedSlices.add(adjustedSlice)
        }

        // Run tuner functions in pipeline
        var currentSlices = dedupedSlices.toList()
        for (fn in tunerFns) {
            currentSlices = fn(this, currentSlices, dryRun)
        }

        return currentSlices
    }

    private fun createSlice(post: FeedPost): FeedSlice {
        if (post.uri == "fallback-marker-post") {
            return FeedSlice(
                key = "slice-fallback-marker",
                items = listOf(post),
                rootUri = post.uri,
                isIncompleteThread = false,
                isFallbackMarker = true,
                reason = null,
                feedContext = null,
                reqId = null,
            )
        }

        val key = "slice-${post.uri}-${post.indexedAt}"

        // Repost of a reply is elevated to a standalone slice (no root/parent stacking)
        if (post.reason is FeedReason.Repost && (post.reply != null || post.parentPost != null)) {
            return FeedSlice(
                key = key,
                items = listOf(post),
                rootUri = post.uri,
                isIncompleteThread = false,
                reason = post.reason,
                feedContext = post.feedContext,
                reqId = post.reqId,
            )
        }

        val items = mutableListOf<FeedPost>()
        if (post.rootPost != null &&
            (post.sliceKind == ThreadSliceKind.ROOT_PARENT_REPLY || post.sliceKind == ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY)
        ) {
            items.add(post.rootPost.toFeedPost())
        }
        if (post.parentPost != null && post.sliceKind != ThreadSliceKind.SINGLE) {
            items.add(post.parentPost.toFeedPost())
        }
        items.add(post)

        val rootUri = post.rootPost?.uri ?: post.parentPost?.uri ?: post.reply?.rootUri ?: post.uri
        val isIncompleteThread = post.sliceKind == ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY

        return FeedSlice(
            key = key,
            items = items,
            rootUri = rootUri,
            isIncompleteThread = isIncompleteThread,
            reason = post.reason,
            feedContext = post.feedContext,
            reqId = post.reqId,
        )
    }

    companion object {
        val removeReposts: FeedTunerFn = { _, slices, _ ->
            slices.filterNot { it.isRepost }
        }

        val removeReplies: FeedTunerFn = { _, slices, _ ->
            slices.filterNot { it.isReply && !it.isRepost }
        }

        val removeQuotePosts: FeedTunerFn = { _, slices, _ ->
            slices.filterNot { slice ->
                val embed = slice.post.embed
                embed is FeedEmbed.Record || embed is FeedEmbed.RecordWithMedia
            }
        }

        val removeOrphans: FeedTunerFn = { _, slices, _ ->
            slices.filterNot { it.post.isOrphan }
        }

        val removeMutedThreads: FeedTunerFn = { _, slices, _ ->
            slices.filterNot { it.post.threadMuted }
        }

        val dedupThreads: FeedTunerFn = { tuner, slices, dryRun ->
            slices.filter { slice ->
                if (slice.isRepost || slice.isFallbackMarker) {
                    true
                } else if (slice.rootUri in tuner.seenRootUris) {
                    false
                } else {
                    if (!dryRun) {
                        tuner.seenRootUris.add(slice.rootUri)
                    }
                    true
                }
            }
        }

        fun followedRepliesOnly(userDid: String): FeedTunerFn =
            { _, slices, _ ->
                slices.filterNot { s ->
                    s.isReply && !s.isRepost && !shouldShowReplyInFollowing(s, userDid)
                }
            }

        fun repliesByLikeCount(
            minLikes: Long,
            userDid: String,
        ): FeedTunerFn =
            { _, slices, _ ->
                if (minLikes <= 0L) {
                    slices
                } else {
                    slices.filterNot { s ->
                        s.isReply &&
                            !s.isRepost &&
                            s.post.author.did != userDid &&
                            s.post.likeCount.toLong() < minLikes
                    }
                }
            }

        fun preferredLangOnly(langs: List<String>): FeedTunerFn =
            { tuner, slices, dryRun ->
                if (langs.isEmpty()) {
                    slices
                } else {
                    val filtered =
                        slices.filter { slice ->
                            val postLangs = slice.post.langs
                            postLangs.isEmpty() || postLangs.any { it in langs }
                        }
                    if (filtered.isNotEmpty()) {
                        if (!dryRun) {
                            tuner.hasMatchedPreferredLang = true
                        }
                        filtered
                    } else if (slices.isNotEmpty() && !tuner.hasMatchedPreferredLang) {
                        // Return original slices only when no prior page has matched preferred languages
                        slices
                    } else {
                        emptyList()
                    }
                }
            }

        private fun shouldShowReplyInFollowing(
            slice: FeedSlice,
            userDid: String,
        ): Boolean {
            val author = slice.post.author
            // If the user authored the reply, always show it
            if (author.did == userDid) return true
            // Otherwise author must be followed
            if (!author.following) return false

            // Otherwise at least one parent/grandparent/root author (distinct from post author) is self or followed
            val otherAuthors = slice.items.dropLast(1).map { it.author }
            if (otherAuthors.isEmpty()) {
                val parentAuthor = slice.post.reply?.parentAuthor
                val rootAuthor = slice.post.reply?.rootAuthor
                return (parentAuthor != null && (parentAuthor.did == userDid || parentAuthor.following)) ||
                    (rootAuthor != null && (rootAuthor.did == userDid || rootAuthor.following))
            }
            return otherAuthors.any { it.did == userDid || it.following }
        }
    }
}

private fun blue.catbird.domain.model.ThreadContextPost.toFeedPost(): FeedPost =
    FeedPost(
        uri = uri,
        cid = cid,
        author = author,
        text = text,
        indexedAt = indexedAt,
        facets = facets,
        viewerReplyDisabled = viewerReplyDisabled,
        viewerEmbeddingDisabled = viewerEmbeddingDisabled,
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = false,
        likeUri = null,
        repostUri = null,
        embed = null,
        labels = moderation.labels,
        authorModeration = moderation.author,
        recordTags = moderation.recordTags,
        contextAltTexts = moderation.altTexts,
        reason = null,
        reply = null,
    )
