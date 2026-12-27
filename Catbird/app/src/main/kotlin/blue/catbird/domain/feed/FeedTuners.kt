package blue.catbird.domain.feed

import blue.catbird.data.prefs.model.FeedViewPrefs

object FeedTuners {
    fun forDescriptor(
        descriptor: FeedDescriptor,
        feedViewPrefs: FeedViewPrefs,
        userDid: String,
        contentLanguages: Set<String>,
    ): List<FeedTunerFn> {
        return when (descriptor) {
            is FeedDescriptor.Author -> {
                if (descriptor.filter == AuthorFilter.POSTS_WITH_REPLIES) {
                    listOf(FeedTuner.removeReposts)
                } else {
                    emptyList()
                }
            }
            is FeedDescriptor.Feedgen -> {
                val fns = mutableListOf<FeedTunerFn>()
                if (contentLanguages.isNotEmpty()) {
                    fns.add(FeedTuner.preferredLangOnly(contentLanguages.toList()))
                }
                fns.add(FeedTuner.removeMutedThreads)
                fns
            }
            is FeedDescriptor.Following -> {
                val fns = mutableListOf<FeedTunerFn>()
                fns.add(FeedTuner.removeOrphans)
                if (feedViewPrefs.hideReposts) {
                    fns.add(FeedTuner.removeReposts)
                }
                if (feedViewPrefs.hideReplies) {
                    fns.add(FeedTuner.removeReplies)
                } else {
                    if (feedViewPrefs.hideRepliesByUnfollowed) {
                        fns.add(FeedTuner.followedRepliesOnly(userDid))
                    }
                    val minLikes = feedViewPrefs.hideRepliesByLikeCount
                    if (minLikes != null && minLikes > 0L) {
                        fns.add(FeedTuner.repliesByLikeCount(minLikes, userDid))
                    }
                }
                if (feedViewPrefs.hideQuotePosts) {
                    fns.add(FeedTuner.removeQuotePosts)
                }
                fns.add(FeedTuner.dedupThreads)
                fns.add(FeedTuner.removeMutedThreads)
                fns
            }
            is FeedDescriptor.ListFeed -> {
                listOf(
                    FeedTuner.removeOrphans,
                    FeedTuner.dedupThreads,
                    FeedTuner.removeMutedThreads,
                )
            }
            else -> emptyList()
        }
    }
}
