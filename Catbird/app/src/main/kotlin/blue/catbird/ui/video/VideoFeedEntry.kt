package blue.catbird.ui.video

import androidx.compose.runtime.staticCompositionLocalOf
import blue.catbird.domain.feed.AuthorFilter
import blue.catbird.navigation.Routes

/** Opens the vertical video feed starting at a post. Provided by CatbirdNavHost. */
fun interface VideoFeedLauncher {
    fun openAt(postUri: String)
}

/** Null outside a NavHost (previews, tests): the inline entry button is then hidden. */
val LocalVideoFeedLauncher = staticCompositionLocalOf<VideoFeedLauncher?> { null }

object VideoFeedEntry {
    /**
     * Route for opening the vertical feed from an inline video. The inline embed does not
     * know which feed it sits in, so the pager shows the author's video posts and starts on
     * the tapped one. Returns null for anything that is not an `at://did/...` post URI.
     */
    fun routeFor(postUri: String): String? {
        val authorDid = authorDidOf(postUri) ?: return null
        return Routes.videoFeed(
            authorDid = authorDid,
            filter = AuthorFilter.POSTS_WITH_VIDEO.wire,
            startPostUri = postUri,
        )
    }

    internal fun authorDidOf(postUri: String): String? {
        if (!postUri.startsWith("at://")) return null
        val did = postUri.removePrefix("at://").substringBefore('/')
        return did.takeIf { it.startsWith("did:") && it.length > 4 }
    }
}
