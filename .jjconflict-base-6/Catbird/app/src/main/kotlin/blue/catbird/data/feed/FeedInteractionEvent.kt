package blue.catbird.data.feed

enum class FeedInteractionEvent(val token: String) {
    SEEN("app.bsky.feed.defs#interactionSeen"),
    LIKE("app.bsky.feed.defs#interactionLike"),
    REPOST("app.bsky.feed.defs#interactionRepost"),
    REPLY("app.bsky.feed.defs#interactionReply"),
    QUOTE("app.bsky.feed.defs#interactionQuote"),
    SHARE("app.bsky.feed.defs#interactionShare"),
    CLICK_ITEM("app.bsky.feed.defs#clickthroughItem"),
    CLICK_AUTHOR("app.bsky.feed.defs#clickthroughAuthor"),
    CLICK_REPOSTER("app.bsky.feed.defs#clickthroughReposter"),
    CLICK_EMBED("app.bsky.feed.defs#clickthroughEmbed"),
    REQUEST_MORE("app.bsky.feed.defs#requestMore"),
    REQUEST_LESS("app.bsky.feed.defs#requestLess"),
}
