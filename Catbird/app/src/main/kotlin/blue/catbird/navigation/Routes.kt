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
    const val CONVERSATION_DETAIL = "conversation/{conversationId}"
    const val NEW_CONVERSATION = "new_conversation"
    const val GROUP_DETAIL = "group_detail/{conversationId}"
    const val POST_COMPOSER = "post_composer"
    const val FEED_PICKER = "feed_picker"

    // Builders
    fun thread(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}"
    fun profile(did: String) = "profile/$did"
    fun conversationDetail(conversationId: String) = "conversation/$conversationId"
    fun groupDetail(conversationId: String) = "group_detail/$conversationId"

    // Extractors
    fun decodePostUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")
}
