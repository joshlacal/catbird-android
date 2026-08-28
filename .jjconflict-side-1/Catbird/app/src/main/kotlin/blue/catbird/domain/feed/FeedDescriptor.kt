package blue.catbird.domain.feed

sealed interface FeedDescriptor {
    data object Following : FeedDescriptor {
        override val key: String = "timeline"
    }

    data class Feedgen(val uri: String) : FeedDescriptor {
        override val key: String = "custom_$uri"
    }

    data class ListFeed(val uri: String) : FeedDescriptor {
        override val key: String = "list_$uri"
    }

    data class Author(val did: String, val filter: AuthorFilter) : FeedDescriptor {
        override val key: String = "author_${did}_${filter.wire}"
    }

    data class Likes(val did: String) : FeedDescriptor {
        override val key: String = "likes_$did"
    }

    data class PostList(val uris: List<String>) : FeedDescriptor {
        override val key: String = "posts_${uris.sorted().hashCode()}"
    }

    /** Room cache key + poll identity. Stable across process restarts. */
    val key: String
}

enum class AuthorFilter(val wire: String) {
    POSTS_WITH_REPLIES("posts_with_replies"),
    POSTS_NO_REPLIES("posts_no_replies"),
    POSTS_AND_AUTHOR_THREADS("posts_and_author_threads"),
    POSTS_WITH_MEDIA("posts_with_media"),
    POSTS_WITH_VIDEO("posts_with_video");

    companion object {
        fun fromWire(value: String): AuthorFilter =
            entries.firstOrNull { it.wire == value } ?: POSTS_AND_AUTHOR_THREADS
    }
}
