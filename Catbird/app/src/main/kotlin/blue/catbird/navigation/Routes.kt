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
    const val NEW_CONVERSATION = "new_conversation"
    const val GROUP_DETAIL = "group_detail/{conversationId}"
    const val ADD_MEMBER = "add_member/{conversationId}"
    const val MEMBER_HISTORY = "member_history/{conversationId}"
    const val POST_COMPOSER = "post_composer"
    const val FEED_PICKER = "feed_picker"
    const val DEVICE_MANAGEMENT = "settings/devices"

    // Builders
    fun thread(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}"
    fun profile(did: String) = "profile/$did"
    fun profileFollowers(did: String) = "profile/$did/followers"
    fun profileFollowing(did: String) = "profile/$did/following"
    fun profileKnownFollowers(did: String) = "profile/$did/known_followers"
    fun conversationDetail(conversationId: String) = "conversation/$conversationId"
    fun groupDetail(conversationId: String) = "group_detail/$conversationId"
    fun addMember(conversationId: String) = "add_member/$conversationId"
    fun memberHistory(conversationId: String) = "member_history/$conversationId"

    // Extractors
    fun decodePostUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")
}
