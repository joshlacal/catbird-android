package blue.catbird.services.deeplink

import android.net.Uri
import blue.catbird.ui.navigation.CatbirdNavigation

/**
 * Result of resolving a deep link URI.
 */
sealed class DeepLinkResult {
  /** Navigate to an in-app destination. */
  data class Navigate(val destination: NavigationDestination) : DeepLinkResult()

  /** OAuth callback — forwarded to the auth system. */
  data class OAuthCallback(val uri: Uri) : DeepLinkResult()

  /** E2E test command — forwarded to the test harness. */
  data class E2ECommand(val command: String, val params: Map<String, String>) : DeepLinkResult()

  /** URI was not recognized. */
  data class Unknown(val uri: Uri) : DeepLinkResult()
}

/**
 * Describes which in-app screen a deep link maps to, along with the
 * Compose Navigation route string ready to pass to [NavHostController.navigate].
 */
sealed class NavigationDestination {
  /** Lazily built route string ready to pass to NavHostController.navigate. */
  open val route: String get() = ""

  data class PostDetail(val atUri: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.PostDetail.createRoute(atUri)
  }

  data class ThreadView(val atUri: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.ThreadView.createRoute(atUri)
  }

  data class ProfileDetail(val handleOrDid: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.ProfileDetail.createRoute(handleOrDid)
  }

  data class ListFeed(val atUri: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.ListFeed.createRoute(atUri)
  }

  data class ListDetail(val atUri: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.ListDetail.createRoute(atUri)
  }

  data class HashtagView(val tag: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.HashtagView.createRoute(tag)
  }

  data class SearchQuery(val query: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.Search.route
  }

  data object NotificationsTab : NavigationDestination() {
    override val route get() = CatbirdNavigation.Notifications.route
  }

  data object ChatTab : NavigationDestination() {
    override val route get() = CatbirdNavigation.ConversationList.route
  }

  data class ConversationDetail(val conversationId: String) : NavigationDestination() {
    override val route get() = CatbirdNavigation.ConversationDetail.createRoute(conversationId)
  }
}

/**
 * Parses incoming URIs into [DeepLinkResult] for type-safe routing.
 *
 * Supported patterns:
 *
 * **AT Protocol URIs**
 * - `at://did:plc:xxx/app.bsky.feed.post/rkey` → PostDetail
 * - `at://handle/app.bsky.feed.post/rkey`      → PostDetail (handle-based)
 * - `at://did/app.bsky.graph.list/rkey`         → ListFeed
 * - `at://did/app.bsky.feed.generator/rkey`     → ListFeed (custom feed)
 *
 * **Bluesky web URLs (bsky.app)**
 * - `/profile/{handle}`                → ProfileDetail
 * - `/profile/{handle}/post/{rkey}`    → ThreadView
 * - `/profile/{handle}/feed/{rkey}`    → ListFeed
 * - `/profile/{handle}/lists/{rkey}`   → ListDetail
 * - `/hashtag/{tag}`                   → HashtagView
 * - `/search?q={query}`               → Search
 * - `/notifications`                  → Notifications tab
 * - `/messages`                        → Chat tab
 *
 * **Custom scheme (blue.catbird://)**
 * - `oauth/callback`         → OAuthCallback
 * - `conversation/{id}`      → ConversationDetail
 * - `profile/{did}`          → ProfileDetail
 * - `e2e/{command}?params`   → E2ECommand
 */
object DeepLinkResolver {

  fun resolve(uri: Uri): DeepLinkResult {
    val scheme = uri.scheme ?: return DeepLinkResult.Unknown(uri)

    return when {
      scheme == "at" -> resolveAtUri(uri)
      scheme == "https" || scheme == "http" -> resolveHttpUri(uri)
      scheme == "blue.catbird" -> resolveCustomScheme(uri)
      else -> DeepLinkResult.Unknown(uri)
    }
  }

  // -- AT Protocol URIs ---------------------------------------------------

  private fun resolveAtUri(uri: Uri): DeepLinkResult {
    val raw = uri.toString()
    // AT URIs: at://authority/collection/rkey
    return when {
      raw.contains("app.bsky.feed.post") -> {
        DeepLinkResult.Navigate(NavigationDestination.PostDetail(raw))
      }
      raw.contains("app.bsky.graph.list") -> {
        DeepLinkResult.Navigate(NavigationDestination.ListFeed(raw))
      }
      raw.contains("app.bsky.feed.generator") -> {
        DeepLinkResult.Navigate(NavigationDestination.ListFeed(raw))
      }
      else -> DeepLinkResult.Unknown(uri)
    }
  }

  // -- HTTPS (bsky.app) ---------------------------------------------------

  private fun resolveHttpUri(uri: Uri): DeepLinkResult {
    val host = uri.host ?: return DeepLinkResult.Unknown(uri)

    // OAuth callbacks via https://catbird.blue/oauth/callback
    if (host == "catbird.blue" && uri.path?.startsWith("/oauth") == true) {
      return DeepLinkResult.OAuthCallback(uri)
    }

    if (host != "bsky.app") return DeepLinkResult.Unknown(uri)

    val segments = uri.pathSegments
    if (segments.isEmpty()) return DeepLinkResult.Unknown(uri)

    return when (segments[0]) {
      "profile" -> resolveProfilePath(segments, uri)
      "hashtag" -> resolveHashtag(segments, uri)
      "search" -> resolveSearch(uri)
      "notifications" -> DeepLinkResult.Navigate(NavigationDestination.NotificationsTab)
      "messages" -> DeepLinkResult.Navigate(NavigationDestination.ChatTab)
      else -> DeepLinkResult.Unknown(uri)
    }
  }

  private fun resolveProfilePath(segments: List<String>, uri: Uri): DeepLinkResult {
    if (segments.size < 2) return DeepLinkResult.Unknown(uri)
    val handle = segments[1]

    return when {
      // /profile/{handle}/post/{rkey}
      segments.size >= 4 && segments[2] == "post" -> {
        val atUri = "at://$handle/app.bsky.feed.post/${segments[3]}"
        DeepLinkResult.Navigate(NavigationDestination.ThreadView(atUri))
      }
      // /profile/{handle}/feed/{rkey}
      segments.size >= 4 && segments[2] == "feed" -> {
        val atUri = "at://$handle/app.bsky.feed.generator/${segments[3]}"
        DeepLinkResult.Navigate(NavigationDestination.ListFeed(atUri))
      }
      // /profile/{handle}/lists/{rkey}
      segments.size >= 4 && segments[2] == "lists" -> {
        val atUri = "at://$handle/app.bsky.graph.list/${segments[3]}"
        DeepLinkResult.Navigate(NavigationDestination.ListDetail(atUri))
      }
      // /profile/{handle}
      else -> {
        DeepLinkResult.Navigate(NavigationDestination.ProfileDetail(handle))
      }
    }
  }

  private fun resolveHashtag(segments: List<String>, uri: Uri): DeepLinkResult {
    if (segments.size < 2) return DeepLinkResult.Unknown(uri)
    val tag = segments[1]
    return DeepLinkResult.Navigate(NavigationDestination.HashtagView(tag))
  }

  private fun resolveSearch(uri: Uri): DeepLinkResult {
    val query = uri.getQueryParameter("q") ?: ""
    return DeepLinkResult.Navigate(NavigationDestination.SearchQuery(query))
  }

  // -- Custom scheme (blue.catbird://) ------------------------------------

  private fun resolveCustomScheme(uri: Uri): DeepLinkResult {
    val host = uri.host ?: return DeepLinkResult.Unknown(uri)
    val segments = uri.pathSegments

    return when (host) {
      "oauth" -> DeepLinkResult.OAuthCallback(uri)

      "conversation" -> {
        if (segments.isNotEmpty()) {
          DeepLinkResult.Navigate(NavigationDestination.ConversationDetail(segments[0]))
        } else {
          DeepLinkResult.Navigate(NavigationDestination.ChatTab)
        }
      }

      // blue.catbird://chat/{convoId} → route to correct sub-tab
      "chat" -> {
        if (segments.isNotEmpty()) {
          DeepLinkResult.Navigate(NavigationDestination.ConversationDetail(segments[0]))
        } else {
          DeepLinkResult.Navigate(NavigationDestination.ChatTab)
        }
      }

      "profile" -> {
        if (segments.isNotEmpty()) {
          DeepLinkResult.Navigate(NavigationDestination.ProfileDetail(segments[0]))
        } else {
          DeepLinkResult.Unknown(uri)
        }
      }

      "e2e" -> {
        val command = segments.joinToString("/").ifEmpty { "unknown" }
        val params = uri.queryParameterNames.associateWith { key ->
          uri.getQueryParameter(key) ?: ""
        }
        DeepLinkResult.E2ECommand(command, params)
      }

      else -> DeepLinkResult.Unknown(uri)
    }
  }
}
