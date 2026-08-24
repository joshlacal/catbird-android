package blue.catbird.navigation

import android.content.Intent
import android.net.Uri
import androidx.navigation.NavHostController
import timber.log.Timber

/**
 * Handles deep links from:
 * - OAuth callbacks: https://catbird.blue/oauth/callback, blue.catbird://oauth/callback
 * - Bluesky URLs: https://bsky.app/profile/{handle}, https://bsky.app/profile/{handle}/post/{rkey}
 * - AT URIs: at://did/app.bsky.feed.post/rkey
 * - Custom scheme: blue.catbird://conversation/{id}, blue.catbird://profile/{did}
 * - Share intents: ACTION_SEND text/images
 */
object DeepLinkHandler {

    data class DeepLinkResult(
        val route: String? = null,
        val oauthCallbackUrl: String? = null,
        val shareText: String? = null,
    )

    /**
     * Parse an intent into a navigation route or special action.
     */
    fun parse(intent: Intent?): DeepLinkResult {
        if (intent == null) return DeepLinkResult()

        // Notification / Direct conversation routing via Intent extras
        val conversationId = intent.getStringExtra("conversationId")
            ?: intent.getStringExtra("convo_id")
        if (!conversationId.isNullOrBlank()) {
            val isBsky = intent.getBooleanExtra("is_bsky", false) ||
                intent.getBooleanExtra("isBsky", false)
            val route = if (isBsky) {
                Routes.bskyConversation(conversationId)
            } else {
                Routes.conversationDetail(conversationId)
            }
            return DeepLinkResult(route = route)
        }

        // Share intents
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (text != null) {
                return DeepLinkResult(route = Routes.POST_COMPOSER, shareText = text)
            }
            return DeepLinkResult()
        }

        val uri = intent.data ?: return DeepLinkResult()
        return parseUri(uri)
    }

    fun parseUri(uri: Uri): DeepLinkResult {
        val scheme = uri.scheme ?: return DeepLinkResult()
        val host = uri.host ?: return DeepLinkResult()

        // Never log the full URI: OAuth query/fragment data is credential-like.
        Timber.d("DeepLink received (scheme=$scheme, host=$host)")

        return when {
            // OAuth callbacks
            isRegisteredGatewayCallback(uri) && hasSingleExchangeCode(uri) -> {
                DeepLinkResult(oauthCallbackUrl = uri.toString())
            }

            // bsky.app URLs
            scheme == "https" && host == "bsky.app" -> parseBskyUrl(uri)

            // AT URIs: at://did/collection/rkey
            scheme == "at" -> parseAtUri(uri)

            // Custom scheme: blue.catbird://
            scheme == "blue.catbird" -> parseCatbirdUri(host, uri)

            else -> DeepLinkResult()
        }
    }

    fun navigate(navController: NavHostController, route: String) {
        try {
            navController.navigate(route) {
                launchSingleTop = true
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to navigate to deep link route: $route")
        }
    }

    private fun isRegisteredGatewayCallback(uri: Uri): Boolean =
        uri.scheme == "https" &&
            uri.encodedAuthority == "catbird.blue" &&
            uri.encodedPath == "/oauth/callback" &&
            uri.fragment == null

    /**
     * Gateway callbacks carry only ADR-014's short-lived exchange code.
     * A live session credential in the fragment is never accepted by Android.
     */
    private fun hasSingleExchangeCode(uri: Uri): Boolean {
        val rawQuery = uri.encodedQuery ?: return false
        if (!rawQuery.startsWith("code=") || rawQuery.length != 48) return false
        return rawQuery.substring(5).all { char ->
            char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char == '-' || char == '_'
        }
    }

    private fun parseBskyUrl(uri: Uri): DeepLinkResult {
        val pathSegments = uri.pathSegments
        if (pathSegments.isEmpty()) return DeepLinkResult()

        return when (pathSegments[0]) {
            "profile" -> {
                if (pathSegments.size < 2) return DeepLinkResult()
                val handleOrDid = pathSegments[1]

                if (pathSegments.size >= 4 && pathSegments[2] == "post") {
                    // https://bsky.app/profile/{handle}/post/{rkey}
                    val rkey = pathSegments[3]
                    val atUri = "at://$handleOrDid/app.bsky.feed.post/$rkey"
                    DeepLinkResult(route = Routes.thread(atUri))
                } else {
                    // https://bsky.app/profile/{handle}
                    DeepLinkResult(route = Routes.profile(handleOrDid))
                }
            }
            "notifications" -> DeepLinkResult(route = Routes.NOTIFICATIONS)
            "messages" -> DeepLinkResult(route = Routes.CHATS)
            "search" -> DeepLinkResult(route = Routes.SEARCH)
            "hashtag" -> DeepLinkResult(route = Routes.SEARCH)
            else -> DeepLinkResult()
        }
    }

    private fun parseAtUri(uri: Uri): DeepLinkResult {
        // at://did:plc:xxx/app.bsky.feed.post/rkey
        val atUri = uri.toString()
        return if (atUri.contains("app.bsky.feed.post")) {
            DeepLinkResult(route = Routes.thread(atUri))
        } else {
            // Could be a profile or other record — try as profile
            val did = uri.host ?: return DeepLinkResult()
            DeepLinkResult(route = Routes.profile(did))
        }
    }

    private fun parseCatbirdUri(host: String, uri: Uri): DeepLinkResult {
        val pathSegments = uri.pathSegments
        return when (host) {
            "conversation" -> {
                val id = pathSegments.firstOrNull() ?: return DeepLinkResult()
                DeepLinkResult(route = Routes.conversationDetail(id))
            }
            "profile" -> {
                val did = pathSegments.firstOrNull() ?: return DeepLinkResult()
                DeepLinkResult(route = Routes.profile(did))
            }
            else -> DeepLinkResult()
        }
    }
}
