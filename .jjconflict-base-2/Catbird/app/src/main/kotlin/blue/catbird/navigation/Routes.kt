package blue.catbird.navigation

import java.net.URLDecoder
import java.net.URLEncoder

object Routes {
    const val LOGIN = "login"

    // Tab roots
    const val HOME = "home"
    const val SEARCH = "search"
    const val NOTIFICATIONS = "notifications"
    const val CHATS = "chats"

    // Detail screens
    const val THREAD = "thread/{postUri}"
    const val PROFILE = "profile/{did}"
    const val PROFILE_FOLLOWERS = "profile/{did}/followers"
    const val PROFILE_FOLLOWING = "profile/{did}/following"
    const val PROFILE_KNOWN_FOLLOWERS = "profile/{did}/known_followers"
    const val CONVERSATION_DETAIL = "conversation/{conversationId}"
    const val BSKY_CONVERSATION = "bsky_conversation/{convoId}"
    const val NEW_CONVERSATION = "new_conversation"
    const val GROUP_DETAIL = "group_detail/{conversationId}"
    const val ADD_MEMBER = "add_member/{conversationId}"
    const val MEMBER_HISTORY = "member_history/{conversationId}"
    const val POST_COMPOSER = "post_composer?replyToUri={replyToUri}&quoteUri={quoteUri}"
    const val FEED_PICKER = "feed_picker"
    const val FEED_DETAIL = "feed/{feedUri}"
    const val FEED_DISCOVERY = "feeds/discover"
    const val EDIT_PROFILE = "profile_edit"
    const val LISTS = "lists"
    const val LIST_DETAIL = "lists/{listUri}"
    const val BOOKMARKS = "bookmarks"
    const val DEVICE_MANAGEMENT = "settings/devices"
    const val SETTINGS = "settings"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val SETTINGS_MODERATION = "settings/moderation"
    const val SETTINGS_CONTENT = "settings/content"
    const val SETTINGS_NOTIFICATIONS = "settings/notifications"
    const val SETTINGS_ACCOUNT = "settings/account"
    const val SETTINGS_ABOUT = "settings/about"

    // Builders
    fun thread(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}"
    fun feedDetail(feedUri: String) = "feed/${URLEncoder.encode(feedUri, "UTF-8")}"
    fun listDetail(listUri: String) = "lists/${URLEncoder.encode(listUri, "UTF-8")}"
    fun profile(did: String) = "profile/$did"
    fun profileFollowers(did: String) = "profile/$did/followers"
    fun profileFollowing(did: String) = "profile/$did/following"
    fun profileKnownFollowers(did: String) = "profile/$did/known_followers"
    fun conversationDetail(conversationId: String) = "conversation/$conversationId"
    fun bskyConversation(convoId: String) = "bsky_conversation/$convoId"
    fun groupDetail(conversationId: String) = "group_detail/$conversationId"
    fun addMember(conversationId: String) = "add_member/$conversationId"
    fun memberHistory(conversationId: String) = "member_history/$conversationId"

    fun composer(replyToUri: String? = null, quoteUri: String? = null): String {
        val params = mutableListOf<String>()
        if (replyToUri != null) {
            params.add("replyToUri=${URLEncoder.encode(replyToUri, "UTF-8")}")
        }
        if (quoteUri != null) {
            params.add("quoteUri=${URLEncoder.encode(quoteUri, "UTF-8")}")
        }
        return if (params.isEmpty()) {
            "post_composer"
        } else {
            "post_composer?${params.joinToString("&")}"
        }
    }

    // Extractors
    fun decodePostUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")
    fun decodeFeedUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")
    fun decodeListUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")
}
