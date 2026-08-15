package blue.catbird.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.navArgument

/**
 * Top-level tab destinations shown in the bottom navigation bar.
 *
 * Each destination defines its selected/unselected icons, label, and
 * the route of the tab's root screen.
 */
enum class TopLevelDestination(
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val label: String,
    val rootRoute: String,
) {
    HOME(
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        label = "Home",
        rootRoute = "home_feed",
    ),
    SEARCH(
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search,
        label = "Search",
        rootRoute = "search",
    ),
    NOTIFICATIONS(
        selectedIcon = Icons.Filled.Notifications,
        unselectedIcon = Icons.Outlined.Notifications,
        label = "Notifications",
        rootRoute = "notifications",
    ),
    CHAT(
        selectedIcon = Icons.AutoMirrored.Filled.Chat,
        unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
        label = "Chat",
        rootRoute = "conversation_list",
    ),
    PROFILE(
        selectedIcon = Icons.Filled.Person,
        unselectedIcon = Icons.Outlined.Person,
        label = "Profile",
        rootRoute = "my_profile",
    ),
}

/**
 * Sealed class representing all navigation destinations in the Catbird app.
 *
 * Each destination defines its route pattern, required arguments, and optional arguments.
 * This provides type-safe navigation throughout the app.
 *
 * Routes are organized into:
 * - **Tab roots** – top-level screens shown in the bottom bar
 * - **Detail routes** – screens pushed onto the navigation stack
 * - **MLS routes** – MLS-encrypted conversation screens
 * - **Utility routes** – auth, settings, etc.
 */
sealed class CatbirdNavigation(
    val route: String,
    val arguments: List<NamedNavArgument> = emptyList()
) {
    // -----------------------------------------------------------------------
    // Tab root destinations
    // -----------------------------------------------------------------------

    /** Home feed – the main timeline. */
    data object HomeFeed : CatbirdNavigation(route = "home_feed")

    /** Search / Explore screen. */
    data object Search : CatbirdNavigation(route = "search")

    /** Notifications screen. */
    data object Notifications : CatbirdNavigation(route = "notifications")

    /** Current user's own profile (tab root). */
    data object MyProfile : CatbirdNavigation(route = "my_profile")

    // -----------------------------------------------------------------------
    // MLS conversation routes (existing)
    // -----------------------------------------------------------------------

    /** MLS conversation list – root of the Chat tab. */
    data object ConversationList : CatbirdNavigation(route = "conversation_list")

    /** MLS conversation detail – messages in a specific conversation. */
    data object ConversationDetail : CatbirdNavigation(
        route = "conversation/{conversationId}",
        arguments = listOf(
            navArgument("conversationId") { type = NavType.StringType }
        )
    ) {
        fun createRoute(conversationId: String): String = "conversation/$conversationId"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("conversationId")
                ?: throw IllegalArgumentException("conversationId is required")
    }

    /** New MLS conversation screen. */
    data object NewConversation : CatbirdNavigation(
        route = "new_conversation?recipientDid={recipientDid}",
        arguments = listOf(
            navArgument("recipientDid") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            }
        )
    ) {
        fun createRoute(recipientDid: String? = null): String =
            if (recipientDid != null) "new_conversation?recipientDid=$recipientDid"
            else "new_conversation"
        fun fromEntry(entry: NavBackStackEntry): String? =
            entry.arguments?.getString("recipientDid")
    }

    /** Group detail – group info and member list. */
    data object GroupDetail : CatbirdNavigation(
        route = "group_detail/{conversationId}",
        arguments = listOf(
            navArgument("conversationId") { type = NavType.StringType }
        )
    ) {
        fun createRoute(conversationId: String): String = "group_detail/$conversationId"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("conversationId")
                ?: throw IllegalArgumentException("conversationId is required")
    }

    /** Add member to a group conversation. */
    data object AddMember : CatbirdNavigation(
        route = "add_member/{conversationId}",
        arguments = listOf(
            navArgument("conversationId") { type = NavType.StringType }
        )
    ) {
        fun createRoute(conversationId: String): String = "add_member/$conversationId"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("conversationId")
                ?: throw IllegalArgumentException("conversationId is required")
    }

    /** Admin dashboard for a group conversation. */
    data object AdminDashboard : CatbirdNavigation(
        route = "admin_dashboard/{conversationId}",
        arguments = listOf(
            navArgument("conversationId") { type = NavType.StringType }
        )
    ) {
        fun createRoute(conversationId: String): String = "admin_dashboard/$conversationId"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("conversationId")
                ?: throw IllegalArgumentException("conversationId is required")
    }

    /** Pending MLS chat invitations. */
    data object ChatRequests : CatbirdNavigation(route = "chat_requests")

    // -----------------------------------------------------------------------
    // Bluesky DM routes (AT Protocol chat.bsky.*)
    // -----------------------------------------------------------------------

    /** Bluesky DM conversation detail. */
    data object BlueskyConversation : CatbirdNavigation(
        route = "bsky_conversation/{conversationId}",
        arguments = listOf(
            navArgument("conversationId") { type = NavType.StringType }
        )
    ) {
        fun createRoute(conversationId: String): String = "bsky_conversation/$conversationId"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("conversationId")
                ?: throw IllegalArgumentException("conversationId is required")
    }

    /** Create a new Bluesky DM. */
    data object BlueskyNewMessage : CatbirdNavigation(route = "bsky_new_message")

    // -----------------------------------------------------------------------
    // Feed / post detail routes
    // -----------------------------------------------------------------------

    /** Single post detail screen. */
    data object PostDetail : CatbirdNavigation(
        route = "post_detail/{uri}",
        arguments = listOf(
            navArgument("uri") { type = NavType.StringType }
        )
    ) {
        fun createRoute(uri: String): String = "post_detail/${uri.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("uri")?.decodeRouteParam()
                ?: throw IllegalArgumentException("uri is required")
    }

    /** Thread view – a post and its replies. */
    data object ThreadView : CatbirdNavigation(
        route = "thread/{uri}",
        arguments = listOf(
            navArgument("uri") { type = NavType.StringType }
        )
    ) {
        fun createRoute(uri: String): String = "thread/${uri.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("uri")?.decodeRouteParam()
                ?: throw IllegalArgumentException("uri is required")
    }

    // -----------------------------------------------------------------------
    // Profile detail routes
    // -----------------------------------------------------------------------

    /** View another user's profile. */
    data object ProfileDetail : CatbirdNavigation(
        route = "profile_detail/{did}",
        arguments = listOf(
            navArgument("did") { type = NavType.StringType }
        )
    ) {
        fun createRoute(did: String): String = "profile_detail/${did.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("did")?.decodeRouteParam()
                ?: throw IllegalArgumentException("did is required")
    }

    /** Edit current user's profile. */
    data object EditProfile : CatbirdNavigation(route = "edit_profile")

    /** Followers list for a user. */
    data object Followers : CatbirdNavigation(
        route = "followers/{did}",
        arguments = listOf(
            navArgument("did") { type = NavType.StringType }
        )
    ) {
        fun createRoute(did: String): String = "followers/${did.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("did")?.decodeRouteParam()
                ?: throw IllegalArgumentException("did is required")
    }

    /** Following list for a user. */
    data object Following : CatbirdNavigation(
        route = "following/{did}",
        arguments = listOf(
            navArgument("did") { type = NavType.StringType }
        )
    ) {
        fun createRoute(did: String): String = "following/${did.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("did")?.decodeRouteParam()
                ?: throw IllegalArgumentException("did is required")
    }

    // -----------------------------------------------------------------------
    // Discovery / feed routes
    // -----------------------------------------------------------------------

    /** Posts for a specific hashtag. */
    data object HashtagView : CatbirdNavigation(
        route = "hashtag/{tag}",
        arguments = listOf(
            navArgument("tag") { type = NavType.StringType }
        )
    ) {
        fun createRoute(tag: String): String = "hashtag/$tag"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("tag")
                ?: throw IllegalArgumentException("tag is required")
    }

    /** User's lists overview screen. */
    data object Lists : CatbirdNavigation(route = "lists")

    /** List detail – metadata about a list. */
    data object ListDetail : CatbirdNavigation(
        route = "list_detail/{uri}",
        arguments = listOf(
            navArgument("uri") { type = NavType.StringType }
        )
    ) {
        fun createRoute(uri: String): String = "list_detail/${uri.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("uri")?.decodeRouteParam()
                ?: throw IllegalArgumentException("uri is required")
    }

    /** List feed – posts in a list. */
    data object ListFeed : CatbirdNavigation(
        route = "list_feed/{uri}",
        arguments = listOf(
            navArgument("uri") { type = NavType.StringType }
        )
    ) {
        fun createRoute(uri: String): String = "list_feed/${uri.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("uri")?.decodeRouteParam()
                ?: throw IllegalArgumentException("uri is required")
    }

    /** Create a new list. */
    data object CreateList : CatbirdNavigation(route = "create_list")

    /** Edit an existing list. */
    data object EditList : CatbirdNavigation(
        route = "edit_list/{editUri}",
        arguments = listOf(
            navArgument("editUri") { type = NavType.StringType }
        )
    ) {
        fun createRoute(editUri: String): String = "edit_list/${editUri.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("editUri")?.decodeRouteParam()
                ?: throw IllegalArgumentException("editUri is required")
    }

    /** Add a member to a list (search + select). */
    data object AddMemberToList : CatbirdNavigation(
        route = "add_member_to_list/{listUri}",
        arguments = listOf(
            navArgument("listUri") { type = NavType.StringType }
        )
    ) {
        fun createRoute(listUri: String): String = "add_member_to_list/${listUri.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("listUri")?.decodeRouteParam()
                ?: throw IllegalArgumentException("listUri is required")
    }

    // -----------------------------------------------------------------------
    // Moderation routes
    // -----------------------------------------------------------------------

    /** Report a post or account. */
    data object Report : CatbirdNavigation(
        route = "report?subjectType={subjectType}&subjectUri={subjectUri}&subjectCid={subjectCid}&subjectDid={subjectDid}&previewTitle={previewTitle}&previewSubtitle={previewSubtitle}&previewAvatar={previewAvatar}",
        arguments = listOf(
            navArgument("subjectType") { type = NavType.StringType },
            navArgument("subjectUri") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("subjectCid") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("subjectDid") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("previewTitle") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("previewSubtitle") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("previewAvatar") { type = NavType.StringType; nullable = true; defaultValue = null },
        )
    ) {
        fun createRouteForPost(uri: String, cid: String, title: String? = null, subtitle: String? = null): String =
            buildString {
                append("report?subjectType=post&subjectUri=${uri.encodeRouteParam()}&subjectCid=${cid.encodeRouteParam()}")
                title?.let { append("&previewTitle=${it.encodeRouteParam()}") }
                subtitle?.let { append("&previewSubtitle=${it.encodeRouteParam()}") }
            }

        fun createRouteForAccount(did: String, title: String? = null, avatarUrl: String? = null): String =
            buildString {
                append("report?subjectType=account&subjectDid=${did.encodeRouteParam()}")
                title?.let { append("&previewTitle=${it.encodeRouteParam()}") }
                avatarUrl?.let { append("&previewAvatar=${it.encodeRouteParam()}") }
            }
    }

    /** List of muted accounts. */
    data object MutedAccounts : CatbirdNavigation(route = "muted_accounts")

    /** List of blocked accounts. */
    data object BlockedAccounts : CatbirdNavigation(route = "blocked_accounts")

    /** Muted words management. */
    data object MutedWords : CatbirdNavigation(route = "muted_words")

    // -----------------------------------------------------------------------
    // Utility routes
    // -----------------------------------------------------------------------

    /** Authentication / login screen. */
    data object Authentication : CatbirdNavigation(route = "auth")

    /** App settings screen. */
    data object Settings : CatbirdNavigation(route = "settings")

    /** Appearance settings (theme, text size). */
    data object AppearanceSettings : CatbirdNavigation(route = "settings/appearance")

    /** Content preferences (filters, thread sort). */
    data object ContentPreferences : CatbirdNavigation(route = "settings/content")

    /** Notification preferences. */
    data object NotificationPreferences : CatbirdNavigation(route = "settings/notifications")

    /** Account settings (handle, email, 2FA, export). */
    data object AccountSettings : CatbirdNavigation(route = "settings/account")

    // -----------------------------------------------------------------------
    // Post composer routes
    // -----------------------------------------------------------------------

    /** Post composer — new post, reply, or quote. */
    data object PostComposer : CatbirdNavigation(
        route = "post_composer?replyUri={replyUri}&replyCid={replyCid}&replyRootUri={replyRootUri}&replyRootCid={replyRootCid}&replyAuthor={replyAuthor}&replyText={replyText}&quoteUri={quoteUri}&quoteCid={quoteCid}&quoteAuthor={quoteAuthor}&quoteText={quoteText}",
        arguments = listOf(
            navArgument("replyUri") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("replyCid") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("replyRootUri") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("replyRootCid") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("replyAuthor") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("replyText") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("quoteUri") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("quoteCid") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("quoteAuthor") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("quoteText") { type = NavType.StringType; nullable = true; defaultValue = null },
        )
    ) {
        /** New post (no context). */
        fun createRoute(): String = "post_composer"

        /** Reply to a post. */
        fun createReplyRoute(
            parentUri: String,
            parentCid: String,
            rootUri: String,
            rootCid: String,
            authorHandle: String,
            parentText: String = "",
        ): String = buildString {
            append("post_composer")
            append("?replyUri=${parentUri.encodeRouteParam()}")
            append("&replyCid=${parentCid.encodeRouteParam()}")
            append("&replyRootUri=${rootUri.encodeRouteParam()}")
            append("&replyRootCid=${rootCid.encodeRouteParam()}")
            append("&replyAuthor=${authorHandle.encodeRouteParam()}")
            if (parentText.isNotBlank()) append("&replyText=${parentText.encodeRouteParam()}")
        }

        /** Quote a post. */
        fun createQuoteRoute(
            uri: String,
            cid: String,
            authorHandle: String,
            text: String = "",
        ): String = buildString {
            append("post_composer")
            append("?quoteUri=${uri.encodeRouteParam()}")
            append("&quoteCid=${cid.encodeRouteParam()}")
            append("&quoteAuthor=${authorHandle.encodeRouteParam()}")
            if (text.isNotBlank()) append("&quoteText=${text.encodeRouteParam()}")
        }
    }

    // -----------------------------------------------------------------------
    // Media viewer routes
    // -----------------------------------------------------------------------

    /** Fullscreen image viewer with gallery support. */
    data object FullscreenImageViewer : CatbirdNavigation(
        route = "fullscreen_image/{imageIndex}",
        arguments = listOf(
            navArgument("imageIndex") {
                type = NavType.IntType
                defaultValue = 0
            }
        )
    ) {
        fun createRoute(imageIndex: Int = 0): String = "fullscreen_image/$imageIndex"
        fun fromEntry(entry: NavBackStackEntry): Int =
            entry.arguments?.getInt("imageIndex") ?: 0
    }

    /** Fullscreen video player. */
    data object VideoPlayer : CatbirdNavigation(
        route = "video_player/{videoUrl}",
        arguments = listOf(
            navArgument("videoUrl") { type = NavType.StringType }
        )
    ) {
        fun createRoute(videoUrl: String): String = "video_player/${videoUrl.encodeRouteParam()}"
        fun fromEntry(entry: NavBackStackEntry): String =
            entry.arguments?.getString("videoUrl")?.decodeRouteParam()
                ?: throw IllegalArgumentException("videoUrl is required")
    }

    /**
     * Legacy profile route kept for backward compatibility.
     * New code should use [MyProfile] (own) or [ProfileDetail] (other user).
     */
    data object Profile : CatbirdNavigation(
        route = "profile?did={did}",
        arguments = listOf(
            navArgument("did") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            }
        )
    ) {
        fun createRoute(did: String? = null): String =
            if (did != null) "profile?did=$did" else "profile"
        fun fromEntry(entry: NavBackStackEntry): String? =
            entry.arguments?.getString("did")
    }

    companion object {
        /** Start destination for authenticated users. */
        const val START_DESTINATION = "home_feed"

        /** All routes that are tab roots (bottom bar stays visible). */
        val TAB_ROOT_ROUTES: Set<String> = TopLevelDestination.entries
            .map { it.rootRoute }
            .toSet()

        /** Detail routes where the bottom bar should be hidden. */
        val DETAIL_ROUTES: Set<String> = setOf(
            ConversationDetail.route,
            GroupDetail.route,
            AddMember.route,
            AdminDashboard.route,
            NewConversation.route,
            ChatRequests.route,
            PostDetail.route,
            ThreadView.route,
            ProfileDetail.route,
            EditProfile.route,
            Followers.route,
            Following.route,
            BlueskyConversation.route,
            BlueskyNewMessage.route,
            Lists.route,
            ListDetail.route,
            ListFeed.route,
            CreateList.route,
            EditList.route,
            AddMemberToList.route,
            Settings.route,
            AppearanceSettings.route,
            ContentPreferences.route,
            NotificationPreferences.route,
            AccountSettings.route,
            FullscreenImageViewer.route,
            VideoPlayer.route,
            Report.route,
            MutedAccounts.route,
            BlockedAccounts.route,
            MutedWords.route,
            HashtagView.route,
            PostComposer.route,
        )

        /** Routes that should opt into FLAG_SECURE because they expose private message content. */
        val SECURE_ROUTES: Set<String> = setOf(
            ConversationList.route,
            ConversationDetail.route,
            NewConversation.route,
            GroupDetail.route,
            AddMember.route,
            AdminDashboard.route,
            ChatRequests.route,
            BlueskyConversation.route,
            BlueskyNewMessage.route,
        )

        fun requiresSecureWindow(route: String?): Boolean =
            route != null && route in SECURE_ROUTES
    }
}

// ---------------------------------------------------------------------------
// Route parameter encoding helpers
// ---------------------------------------------------------------------------

/**
 * Encodes a route parameter value so that `/` and other special characters
 * survive Navigation's URL-based route matching.
 */
internal fun String.encodeRouteParam(): String =
    java.net.URLEncoder.encode(this, "UTF-8")

/**
 * Decodes a previously encoded route parameter.
 */
internal fun String.decodeRouteParam(): String =
    java.net.URLDecoder.decode(this, "UTF-8")

// ---------------------------------------------------------------------------
// NavBackStackEntry argument extractors
// ---------------------------------------------------------------------------

/** Extracts a required String argument; throws if missing. */
fun NavBackStackEntry.getRequiredStringArg(key: String): String =
    arguments?.getString(key)
        ?: throw IllegalArgumentException("Required argument $key is missing")

/** Extracts an optional String argument. */
fun NavBackStackEntry.getOptionalStringArg(key: String): String? =
    arguments?.getString(key)

/** Extracts a required Int argument; throws if missing. */
fun NavBackStackEntry.getRequiredIntArg(key: String): Int {
    val value = arguments?.getInt(key)
    if (value == null || value == 0) {
        throw IllegalArgumentException("Required argument $key is missing")
    }
    return value
}

/** Extracts an optional Int argument. */
fun NavBackStackEntry.getOptionalIntArg(key: String): Int? {
    val value = arguments?.getInt(key)
    return if (value == 0) null else value
}

/** Extracts a required Boolean argument; defaults to false. */
fun NavBackStackEntry.getBooleanArg(key: String): Boolean =
    arguments?.getBoolean(key) ?: false
