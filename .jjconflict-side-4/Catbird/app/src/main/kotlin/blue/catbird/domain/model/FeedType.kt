package blue.catbird.domain.model

/**
 * Type-safe sealed class representing different feed sources.
 * Used as cache keys in FeedStateStore (scoped by account DID + feed type).
 */
sealed class FeedType {
  data object Timeline : FeedType()
  data class CustomFeed(val uri: String) : FeedType()
  data class AuthorFeed(val did: String) : FeedType()
  data class AuthorLikes(val did: String) : FeedType()
  data class ListFeed(val listUri: String) : FeedType()

  val identifier: String
    get() = when (this) {
      is Timeline -> "timeline"
      is CustomFeed -> "custom:$uri"
      is AuthorFeed -> "author:$did"
      is AuthorLikes -> "likes:$did"
      is ListFeed -> "list:$listUri"
    }
}
