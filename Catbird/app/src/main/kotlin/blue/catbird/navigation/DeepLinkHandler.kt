package blue.catbird.navigation

import android.content.Intent
import android.net.Uri
import androidx.navigation.NavHostController
import blue.catbird.BuildConfig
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
        val oauthPermissionCallbackUrl: String? = null,
        val circleAppViewCallbackUri: Uri? = null,
        val inviteLinkUrl: String? = null,
        val debugE2eUri: Uri? = null,
        val shareText: String? = null,
        val requiredDid: String? = null,
    )

    private val VALID_DID_REGEX = Regex("^did:[a-z0-9]+:[A-Za-z0-9._:%-]+$")

    /**
     * Parse an intent into a navigation route or special action.
     *
     * Internal notification extras (`notification_route`, `notification_recipient_did`,
     * `conversationId`, `convo_id`) are accepted ONLY when the intent carries the
     * per-process token attached by non-exported `NotificationTrampolineActivity`.
     */
    fun parse(intent: Intent?): DeepLinkResult {
        if (intent == null) return DeepLinkResult()

        if (InternalNotificationIntentAuth.isAuthenticated(intent)) {
            // Notification route via authenticated internal Intent extras
            val notificationRoute = intent.getStringExtra("notification_route")
            if (!notificationRoute.isNullOrBlank()) {
                val safeRoute = validateNotificationRoute(notificationRoute) ?: return DeepLinkResult()
                val rawRecipientDid = intent.getStringExtra("notification_recipient_did")?.trim()
                val safeRecipientDid =
                    when {
                        rawRecipientDid.isNullOrEmpty() -> null
                        VALID_DID_REGEX.matches(rawRecipientDid) -> rawRecipientDid
                        else -> return DeepLinkResult()
                    }
                return DeepLinkResult(route = safeRoute, requiredDid = safeRecipientDid)
            }

            // Notification / Direct conversation routing via authenticated internal Intent extras
            val conversationId =
                intent.getStringExtra("conversationId")
                    ?: intent.getStringExtra("convo_id")
            if (!conversationId.isNullOrBlank()) {
                val isBsky =
                    intent.getBooleanExtra("is_bsky", false) ||
                        intent.getBooleanExtra("isBsky", false)
                val route =
                    if (isBsky) {
                        Routes.bskyConversation(conversationId)
                    } else {
                        Routes.conversationDetail(conversationId)
                    }
                return DeepLinkResult(route = route)
            }
        }

        // Share intents (ACTION_SEND and ACTION_SEND_MULTIPLE)
        if (intent.action == Intent.ACTION_SEND) {
            // Direct share shortcuts set blue.catbird://conversation/{id} or blue.catbird://bsky_conversation/{id}
            val directShareUri = intent.data
            if (directShareUri != null && directShareUri.scheme.equals("blue.catbird", ignoreCase = true)) {
                val host = directShareUri.host?.lowercase()
                if (host == "conversation" || host == "bsky_conversation") {
                    return parseCatbirdUri(host, directShareUri)
                }
            }
        }
        if (ShareIntentParser.isShareAction(intent)) {
            ShareIntentParser.toComposerRoute(intent)?.let { route ->
                return DeepLinkResult(
                    route = route,
                    shareText = ShareIntentParser.parse(intent)?.text,
                )
            }
        }

        val uri = intent.data ?: return DeepLinkResult()
        return parseUri(uri)
    }

    /**
     * Explicit allowlist for notification routes emitted by `SocialNotificationRenderer`
     * and conversation notifications:
     * - `notifications`
     * - `thread/{postUri}`
     * - `profile/{didOrHandle}`
     * - `conversation/{id}`
     * - `bsky_conversation/{id}`
     *
     * Rejects arbitrary internal destinations (e.g. `settings/account`, `post_composer`),
     * extra path segments, query/fragment smuggling, and dot-segment traversal.
     */
    internal fun validateNotificationRoute(rawRoute: String): String? {
        val trimmed = rawRoute.trim()
        if (trimmed.isEmpty() || trimmed.contains('?') || trimmed.contains('#') || trimmed.contains('\\')) {
            return null
        }
        if (trimmed == Routes.NOTIFICATIONS) {
            return Routes.NOTIFICATIONS
        }
        if (trimmed == Routes.DEVICE_MANAGEMENT) {
            return Routes.DEVICE_MANAGEMENT
        }
        val parts = trimmed.split('/')
        if (parts.size != 2) return null
        val prefix = parts[0]
        val rawSegment = parts[1]
        if (rawSegment.isBlank() || rawSegment == "." || rawSegment == "..") {
            return null
        }
        val decoded = runCatching { Routes.decodeRouteParam(rawSegment) }.getOrNull()?.trim() ?: return null
        if (decoded.isEmpty() || decoded == "." || decoded == "..") {
            return null
        }
        return when (prefix) {
            "thread" -> {
                if (!decoded.startsWith("at://") || decoded.contains("..")) return null
                Routes.thread(decoded)
            }
            "profile" -> {
                if (decoded == "me" || decoded.contains('/') || decoded.contains("..")) return null
                Routes.profile(decoded)
            }
            "conversation" -> {
                Routes.conversationDetail(decoded)
            }
            "bsky_conversation" -> {
                Routes.bskyConversation(decoded)
            }
            else -> null
        }
    }

    fun parseUri(uri: Uri): DeepLinkResult {
        val scheme = uri.scheme?.lowercase() ?: return DeepLinkResult()
        val host = uri.host?.lowercase().orEmpty()
        val isCustomBskyScheme = scheme == "bsky" || scheme == "bluesky"
        val hasCustomBskyPath = isCustomBskyScheme && uri.pathSegments.isNotEmpty()
        if (host.isBlank() && !hasCustomBskyPath) return DeepLinkResult()

        // Never log the full URI: OAuth query/fragment data is credential-like.
        Timber.d("DeepLink received (scheme=$scheme, host=$host)")

        return DeepLinkUrlPredicates.matchSpecialCallbackOrInvite(uri)
            ?: when {
                (scheme == "https" && (host == "bsky.app" || host == "catbird.blue")) ||
                    isCustomBskyScheme -> parseBskyUrl(uri)
                scheme == "at" -> parseAtUri(uri)
                scheme == "blue.catbird" -> parseCatbirdUri(host, uri)
                else -> DeepLinkResult()
            }
    }

    fun navigate(
        navController: NavHostController,
        route: String,
    ) {
        try {
            navController.navigate(route) {
                launchSingleTop = true
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to navigate to deep link route: $route")
        }
    }

    private fun normalizeBskySegments(uri: Uri): List<String> {
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        val rawPathSegments = uri.pathSegments
        val isCustomScheme = scheme == "bsky" || scheme == "bluesky"
        val isRouteHost = !host.isNullOrBlank() && host != "bsky.app" && host != "catbird.blue"
        return if (isCustomScheme && isRouteHost) {
            listOf(host) + rawPathSegments
        } else {
            rawPathSegments
        }
    }

    private fun parseBskyUrl(uri: Uri): DeepLinkResult {
        val segments = normalizeBskySegments(uri)
        val firstSegment = segments.firstOrNull()

        return when (firstSegment) {
            "profile" -> {
                if (segments.size < 2) return DeepLinkResult()
                val handleOrDid = segments[1]

                if (segments.size >= 4 && segments[2] == "post") {
                    // https://bsky.app/profile/{handle}/post/{rkey}
                    val rkey = segments[3]
                    val atUri = "at://$handleOrDid/app.bsky.feed.post/$rkey"
                    DeepLinkResult(route = Routes.thread(atUri))
                } else if (segments.size >= 4 && segments[2] == "feed") {
                    val rkey = segments[3]
                    val atUri = "at://$handleOrDid/app.bsky.feed.generator/$rkey"
                    DeepLinkResult(route = Routes.feedDetail(atUri))
                } else if (segments.size >= 4 && segments[2] == "lists") {
                    val rkey = segments[3]
                    val atUri = "at://$handleOrDid/app.bsky.graph.list/$rkey"
                    DeepLinkResult(route = Routes.listDetail(atUri))
                } else if (segments.size >= 3 && segments[2] == "followers") {
                    DeepLinkResult(route = Routes.profileFollowers(handleOrDid))
                } else if (segments.size >= 3 && segments[2] == "following") {
                    DeepLinkResult(route = Routes.profileFollowing(handleOrDid))
                } else if (segments.size >= 3 && segments[2] == "known-followers") {
                    DeepLinkResult(route = Routes.profileKnownFollowers(handleOrDid))
                } else if (segments.size >= 3 && segments[2] == "search") {
                    DeepLinkResult(route = Routes.profileSearch(handleOrDid))
                } else {
                    // https://bsky.app/profile/{handle}
                    DeepLinkResult(route = Routes.profile(handleOrDid))
                }
            }
            "notifications" -> {
                if (segments.size >= 2 && segments[1] == "activity") {
                    DeepLinkResult(route = Routes.NOTIFICATIONS_ACTIVITY)
                } else {
                    DeepLinkResult(route = Routes.NOTIFICATIONS)
                }
            }
            "messages" -> {
                if (segments.size >= 2) {
                    DeepLinkResult(route = Routes.bskyConversation(segments[1]))
                } else {
                    DeepLinkResult(route = Routes.CHATS)
                }
            }
            "search" -> {
                val q = uri.getQueryParameter("q")
                val tab = uri.getQueryParameter("tab")
                DeepLinkResult(route = Routes.search(q = q, tab = tab))
            }
            "hashtag" -> {
                if (segments.size >= 2) {
                    val tag = segments[1]
                    val author = uri.getQueryParameter("author")
                    DeepLinkResult(route = Routes.hashtag(tag = tag, author = author))
                } else {
                    DeepLinkResult(route = Routes.SEARCH)
                }
            }
            "topic" -> {
                if (segments.size >= 2) {
                    DeepLinkResult(route = Routes.topic(topic = segments[1]))
                } else {
                    DeepLinkResult(route = Routes.SEARCH)
                }
            }
            "starter-pack-short" -> {
                if (segments.size >= 3) {
                    val handleOrDid = segments[1]
                    val rkey = segments[2]
                    val atUri = "at://$handleOrDid/app.bsky.graph.starterpack/$rkey"
                    DeepLinkResult(route = Routes.starterPack(atUri))
                } else if (segments.size >= 2 && segments[1].isNotBlank()) {
                    DeepLinkResult(route = Routes.starterPackShort(segments[1]))
                } else {
                    DeepLinkResult()
                }
            }
            "starter-pack", "start" -> {
                if (segments.size >= 3) {
                    val handleOrDid = segments[1]
                    val rkey = segments[2]
                    val atUri = "at://$handleOrDid/app.bsky.graph.starterpack/$rkey"
                    DeepLinkResult(route = Routes.starterPack(atUri))
                } else {
                    DeepLinkResult()
                }
            }
            "feeds" -> {
                DeepLinkResult(route = Routes.FEED_DISCOVERY)
            }
            "lists" -> {
                DeepLinkResult(route = Routes.LISTS)
            }
            "bookmarks", "saved" -> {
                DeepLinkResult(route = Routes.BOOKMARKS)
            }
            "video-feed" -> {
                DeepLinkResult(route = Routes.videoFeed())
            }
            "settings" -> {
                DeepLinkResult(route = Routes.SETTINGS)
            }
            "intent" -> {
                val intentAction = segments.getOrNull(1)
                when (intentAction) {
                    "compose" -> {
                        val text = uri.getQueryParameter("text") ?: uri.getQueryParameter("initialText")
                        DeepLinkResult(route = Routes.composer(initialText = text))
                    }
                    "verify-email" -> {
                        DeepLinkResult(route = Routes.SETTINGS_ACCOUNT)
                    }
                    else -> DeepLinkResult()
                }
            }
            else -> DeepLinkResult()
        }
    }

    private fun parseAtUri(uri: Uri): DeepLinkResult {
        val atUri = uri.toString()
        return when {
            atUri.contains("app.bsky.feed.post") -> DeepLinkResult(route = Routes.thread(atUri))
            atUri.contains("app.bsky.feed.generator") -> DeepLinkResult(route = Routes.feedDetail(atUri))
            atUri.contains("app.bsky.graph.list") -> DeepLinkResult(route = Routes.listDetail(atUri))
            atUri.contains("app.bsky.graph.starterpack") -> DeepLinkResult(route = Routes.starterPack(atUri))
            else -> {
                val did = uri.host ?: return DeepLinkResult()
                DeepLinkResult(route = Routes.profile(did))
            }
        }
    }

    private fun parseCatbirdUri(
        host: String,
        uri: Uri,
    ): DeepLinkResult {
        val pathSegments = uri.pathSegments
        return when (host) {
            "composer" -> {
                val text = uri.getQueryParameter("text") ?: uri.getQueryParameter("initialText")
                DeepLinkResult(route = Routes.composer(initialText = text))
            }
            "conversation" -> {
                val id = pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return DeepLinkResult()
                DeepLinkResult(route = Routes.conversationDetail(id))
            }
            "bsky_conversation" -> {
                val id = pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return DeepLinkResult()
                DeepLinkResult(route = Routes.bskyConversation(id))
            }
            "profile" -> {
                val did = pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return DeepLinkResult()
                DeepLinkResult(route = Routes.profile(did))
            }
            "e2e" -> {
                if (BuildConfig.DEBUG && pathSegments.isNotEmpty()) {
                    DeepLinkResult(debugE2eUri = uri)
                } else {
                    DeepLinkResult()
                }
            }
            else -> DeepLinkResult()
        }
    }
}

private object DeepLinkUrlPredicates {
    fun matchSpecialCallbackOrInvite(uri: Uri): DeepLinkHandler.DeepLinkResult? =
        when {
            isRegisteredGatewayCallback(uri) && hasSingleExchangeCode(uri) ->
                DeepLinkHandler.DeepLinkResult(oauthCallbackUrl = uri.toString())
            isRegisteredGatewayPermissionCallback(uri) ->
                DeepLinkHandler.DeepLinkResult(oauthPermissionCallbackUrl = uri.toString())
            isCircleAppViewCallback(uri) ->
                DeepLinkHandler.DeepLinkResult(circleAppViewCallbackUri = uri)
            isEncryptedInviteLinkUrl(uri) ->
                DeepLinkHandler.DeepLinkResult(inviteLinkUrl = uri.toString())
            else -> null
        }

    fun isRegisteredGatewayCallback(uri: Uri): Boolean =
        uri.scheme == "https" &&
            uri.encodedAuthority == "catbird.blue" &&
            uri.encodedPath == "/oauth/callback" &&
            uri.fragment == null

    fun isRegisteredGatewayPermissionCallback(uri: Uri): Boolean {
        val isUniversal =
            uri.scheme == "https" &&
                uri.encodedAuthority == "catbird.blue" &&
                uri.encodedPath == "/oauth/permission-callback" &&
                uri.fragment == null
        val isCustomScheme =
            uri.scheme == "blue.catbird" &&
                uri.encodedAuthority == "oauth" &&
                uri.encodedPath == "/permission-callback" &&
                uri.fragment == null
        return (isUniversal || isCustomScheme) && !uri.encodedQuery.isNullOrBlank()
    }

    fun isCircleAppViewCallback(uri: Uri): Boolean =
        uri.scheme == "blue.catbird" &&
            uri.encodedAuthority == "oauth" &&
            uri.encodedPath == "/circle-appview"

    fun isEncryptedInviteLinkUrl(uri: Uri): Boolean =
        uri.scheme == "https" &&
            uri.encodedAuthority == "catbird.blue" &&
            (uri.encodedPath == "/join" || uri.encodedPath == "/chat/join") &&
            !uri.encodedFragment.isNullOrBlank()

    fun hasSingleExchangeCode(uri: Uri): Boolean {
        val rawQuery = uri.encodedQuery
        return rawQuery != null &&
            rawQuery.startsWith("code=") &&
            rawQuery.length == 48 &&
            rawQuery.substring(5).all { char ->
                char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char == '-' || char == '_'
            }
    }
}
