package blue.catbird.navigation

import java.net.URLDecoder
import java.net.URLEncoder

object Routes {
    const val LOGIN = "login"
    const val ADD_ACCOUNT = "auth/add_account"
    const val ONBOARDING = "onboarding"

    // Tab roots
    const val HOME = "home"
    const val SEARCH = "search"
    const val SEARCH_ROUTE = "search?q={q}&tab={tab}"
    const val HASHTAG = "hashtag/{tag}?author={author}"
    const val TOPIC = "topic/{topic}"
    const val STARTER_PACK = "starterpack/{did}/{rkey}?new={new}"
    const val STARTER_PACK_SHORT = "starterpack/short/{code}"
    const val STARTER_PACK_LANDING = "starterpack_landing?uri={uri}&shortCode={shortCode}"
    const val STARTER_PACK_WIZARD = "starterpack/wizard?editRkey={editRkey}&targetDid={targetDid}"
    const val PROFILE_SEARCH = "profile/{did}/search"
    const val NOTIFICATIONS = "notifications"
    const val NOTIFICATIONS_ACTIVITY = "notifications/activity?posts={posts}"
    const val CHATS = "chats"
    const val CHAT_REQUESTS = "chat_requests"
    const val MY_PROFILE = "profile/me"
    const val INVITE_FRIENDS = "invite_friends"

    // Detail screens
    const val THREAD = "thread/{postUri}"
    const val POST_LIKED_BY = "thread/{postUri}/liked_by"
    const val POST_REPOSTED_BY = "thread/{postUri}/reposted_by"
    const val POST_QUOTES = "thread/{postUri}/quotes"
    const val PROFILE = "profile/{did}"
    const val PROFILE_FOLLOWERS = "profile/{did}/followers"
    const val PROFILE_FOLLOWING = "profile/{did}/following"
    const val PROFILE_KNOWN_FOLLOWERS = "profile/{did}/known_followers"
    const val CONVERSATION_DETAIL = "conversation/{conversationId}"
    const val BSKY_CONVERSATION = "bsky_conversation/{convoId}?pendingEmbedUri={pendingEmbedUri}&pendingText={pendingText}"
    const val NEW_CONVERSATION = "new_conversation"
    const val NEW_CONVERSATION_ROUTE = "new_conversation?recipientDid={recipientDid}"
    const val GROUP_DETAIL = "group_detail/{conversationId}"
    const val ADD_MEMBER = "add_member/{conversationId}"
    const val MEMBER_HISTORY = "member_history/{conversationId}"
    const val POST_COMPOSER =
        "post_composer?replyToUri={replyToUri}&quoteUri={quoteUri}&mention={mention}" +
            "&initialText={initialText}&openGallery={openGallery}&sharedImageUris={sharedImageUris}" +
            "&sharedVideoUri={sharedVideoUri}&outboxId={outboxId}"
    const val FEED_PICKER = "feed_picker"
    const val FEED_DETAIL = "feed/{feedUri}"
    const val CIRCLES = "circles"
    const val CIRCLE_FEED = "circles/{space}"
    const val CIRCLE_THREAD = "circles/{space}/thread/{postUri}"
    const val FEED_DISCOVERY = "feeds/discover"
    const val COMMUNITIES = "feeds/communities"
    const val SAVED_FEEDS_EDITOR = "feeds/edit"
    const val FEED_LIKED_BY = "feed/{feedUri}/liked_by"
    const val VIDEO_FEED = "video_feed?feedUri={feedUri}&authorDid={authorDid}&filter={filter}&startPostUri={startPostUri}"
    const val EDIT_PROFILE = "profile_edit"
    const val LISTS = "lists"
    const val LIST_DETAIL = "lists/{listUri}"
    const val BOOKMARKS = "bookmarks"
    const val DEVICE_MANAGEMENT = "settings/devices"
    const val SETTINGS = "settings"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val MODERATION = "moderation"
    const val SETTINGS_MODERATION = "settings/moderation"
    const val MODERATION_INBOX = "moderation/inbox"
    const val MODERATION_MUTED = "moderation/muted"
    const val MODERATION_BLOCKED = "moderation/blocked"
    const val MODERATION_LISTS = "moderation/modlists"
    const val PROFILE_LABELER_LIKED_BY = "profile/{did}/labeler/liked-by"
    const val SETTINGS_NOTIFICATIONS_ACTIVITY = "settings/notifications/activity"
    const val SETTINGS_CONTENT = "settings/content"
    const val SETTINGS_NOTIFICATIONS = "settings/notifications"
    const val SETTINGS_CHAT = "settings/chat"
    const val SETTINGS_LABYRINTH = "settings/labyrinth"
    const val SETTINGS_ACCOUNT = "settings/account"
    const val SMART_FILTERS = "settings/content/smart-filters"
    const val REPOSITORY_BROWSER = "settings/account/repository-browser"
    const val SETTINGS_ABOUT = "settings/about"
    const val SETTINGS_EXTERNAL_MEDIA = "settings/external_media"
    const val SETTINGS_PRIVACY = "settings/privacy"
    const val SETTINGS_PRIVACY_ACTIVITY = "settings/privacy/activity"
    const val SETTINGS_ACCESSIBILITY = "settings/accessibility"
    const val SETTINGS_LANGUAGES = "settings/languages"
    const val SETTINGS_FOLLOWING_FEED_PREFS = "settings/following-feed"
    const val SETTINGS_THREAD_PREFS = "settings/thread-preferences"
    const val SETTINGS_INTERESTS = "settings/interests"
    const val SETTINGS_AUTOMATION_LABEL = "settings/automation-label"
    const val SETTINGS_APP_ICON = "settings/app-icon"
    const val SETTINGS_BETA_FEATURES = "settings/beta-features"
    const val MODERATION_INTERACTION_SETTINGS = "moderation/interaction-settings"
    const val MODERATION_VERIFICATION_SETTINGS = "moderation/verification-settings"

    // Builders
    fun newConversation(recipientDid: String) = "$NEW_CONVERSATION?recipientDid=${encodePathSegment(recipientDid)}"

    fun notificationsActivity(uris: List<String>): String =
        "notifications/activity?posts=" + URLEncoder.encode(uris.joinToString(","), "UTF-8")

    fun thread(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}"

    fun postLikedBy(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}/liked_by"

    fun postRepostedBy(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}/reposted_by"

    fun postQuotes(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}/quotes"

    fun circleFeed(space: String) = "circles/${encodePathSegment(space)}"

    fun circleThread(
        space: String,
        postUri: String,
    ) = "${circleFeed(space)}/thread/${encodePathSegment(postUri)}"

    fun feedDetail(feedUri: String) = "feed/${URLEncoder.encode(feedUri, "UTF-8")}"

    fun feedLikedBy(feedUri: String) = "feed/${URLEncoder.encode(feedUri, "UTF-8")}/liked_by"

    fun videoFeed(
        feedUri: String? = null,
        authorDid: String? = null,
        filter: String? = null,
        startPostUri: String? = null,
    ): String {
        val params = mutableListOf<String>()
        feedUri?.let { params.add("feedUri=${URLEncoder.encode(it, "UTF-8")}") }
        authorDid?.let { params.add("authorDid=${URLEncoder.encode(it, "UTF-8")}") }
        filter?.let { params.add("filter=${URLEncoder.encode(it, "UTF-8")}") }
        startPostUri?.let { params.add("startPostUri=${URLEncoder.encode(it, "UTF-8")}") }
        return if (params.isEmpty()) "video_feed" else "video_feed?${params.joinToString("&")}"
    }

    fun listDetail(listUri: String) = "lists/${URLEncoder.encode(listUri, "UTF-8")}"

    fun profile(did: String) = "profile/${encodePathSegment(did)}"

    fun profileFollowers(did: String) = "profile/${encodePathSegment(did)}/followers"

    fun profileFollowing(did: String) = "profile/${encodePathSegment(did)}/following"

    fun profileKnownFollowers(did: String) = "profile/${encodePathSegment(did)}/known_followers"

    fun conversationDetail(conversationId: String) = "conversation/${encodePathSegment(conversationId)}"

    fun labelerLikedBy(did: String) = "profile/${encodePathSegment(did)}/labeler/liked-by"

    fun bskyConversation(
        convoId: String,
        pendingEmbedUri: String? = null,
        pendingText: String? = null,
    ): String {
        val encodedConvoId = encodePathSegment(convoId)
        val params = mutableListOf<String>()
        if (pendingEmbedUri != null) {
            params.add("pendingEmbedUri=${URLEncoder.encode(pendingEmbedUri, "UTF-8")}")
        }
        if (pendingText != null) {
            params.add("pendingText=${URLEncoder.encode(pendingText, "UTF-8")}")
        }
        return if (params.isEmpty()) {
            "bsky_conversation/$encodedConvoId"
        } else {
            "bsky_conversation/$encodedConvoId?${params.joinToString("&")}"
        }
    }

    fun groupDetail(conversationId: String) = "group_detail/${encodePathSegment(conversationId)}"

    fun addMember(conversationId: String) = "add_member/${encodePathSegment(conversationId)}"

    fun memberHistory(conversationId: String) = "member_history/${encodePathSegment(conversationId)}"

    fun search(
        q: String? = null,
        tab: String? = null,
    ): String {
        val params = mutableListOf<String>()
        if (q != null) params.add("q=${URLEncoder.encode(q, "UTF-8")}")
        if (tab != null) params.add("tab=${URLEncoder.encode(tab, "UTF-8")}")
        return if (params.isEmpty()) SEARCH else "search?${params.joinToString("&")}"
    }

    fun hashtag(
        tag: String,
        author: String? = null,
    ): String {
        val encodedTag = URLEncoder.encode(tag, "UTF-8")
        return if (author != null) {
            "hashtag/$encodedTag?author=${URLEncoder.encode(author, "UTF-8")}"
        } else {
            "hashtag/$encodedTag"
        }
    }

    // Navigation consumes one layer, leaving an encoded SavedStateHandle argument as on older builds.
    fun topic(topic: String): String = "topic/${encodePathSegment(encodePathSegment(topic))}"

    fun topicShareUrl(topic: String): String = "https://bsky.app/topic/${encodePathSegment(topic)}"

    fun starterPack(
        did: String,
        rkey: String,
        isNew: Boolean = false,
    ): String {
        val encodedDid = URLEncoder.encode(did, "UTF-8")
        val encodedRkey = URLEncoder.encode(rkey, "UTF-8")
        return "starterpack/$encodedDid/$encodedRkey?new=$isNew"
    }

    fun starterPack(uri: String): String {
        if (uri.startsWith("at://")) {
            val trimmed = uri.removePrefix("at://")
            val parts = trimmed.split("/")
            if (parts.size >= 3) {
                return starterPack(parts[0], parts[2])
            }
        }
        val parts = uri.removePrefix("/").split("/")
        return if (parts.size >= 2) {
            starterPack(parts[0], parts[1])
        } else {
            "starterpack/${URLEncoder.encode(uri, "UTF-8")}/main?new=false"
        }
    }

    fun starterPackShort(code: String): String = "starterpack/short/${URLEncoder.encode(code, "UTF-8")}"

    fun starterPackLanding(
        uri: String? = null,
        shortCode: String? = null,
    ): String {
        val params = mutableListOf<String>()
        if (!uri.isNullOrBlank()) params.add("uri=${URLEncoder.encode(uri, "UTF-8")}")
        if (!shortCode.isNullOrBlank()) params.add("shortCode=${URLEncoder.encode(shortCode, "UTF-8")}")
        return if (params.isEmpty()) "starterpack_landing" else "starterpack_landing?${params.joinToString("&")}"
    }

    fun starterPackWizard(
        editRkey: String? = null,
        targetDid: String? = null,
    ): String {
        val params = mutableListOf<String>()
        if (editRkey != null) params.add("editRkey=${URLEncoder.encode(editRkey, "UTF-8")}")
        if (targetDid != null) params.add("targetDid=${URLEncoder.encode(targetDid, "UTF-8")}")
        return if (params.isEmpty()) "starterpack/wizard" else "starterpack/wizard?${params.joinToString("&")}"
    }

    fun profileSearch(did: String): String = "profile/${encodePathSegment(did)}/search"

    fun composer(
        replyToUri: String? = null,
        quoteUri: String? = null,
        mention: String? = null,
        initialText: String? = null,
        openGallery: Boolean = false,
        sharedImageUris: List<String>? = null,
        sharedVideoUri: String? = null,
        outboxId: String? = null,
    ): String {
        val params = mutableListOf<String>()
        if (replyToUri != null) {
            params.add("replyToUri=${URLEncoder.encode(replyToUri, "UTF-8")}")
        }
        if (quoteUri != null) {
            params.add("quoteUri=${URLEncoder.encode(quoteUri, "UTF-8")}")
        }
        if (mention != null) {
            params.add("mention=${URLEncoder.encode(mention, "UTF-8")}")
        }
        if (initialText != null) {
            params.add("initialText=${URLEncoder.encode(initialText, "UTF-8")}")
        }
        if (openGallery) {
            params.add("openGallery=true")
        }
        if (!sharedImageUris.isNullOrEmpty()) {
            params.add("sharedImageUris=${ShareIntentParser.encodeUriList(sharedImageUris)}")
        }
        if (!sharedVideoUri.isNullOrBlank()) {
            params.add("sharedVideoUri=${ShareIntentParser.encodeSingleUri(sharedVideoUri)}")
        }
        if (!outboxId.isNullOrBlank()) {
            params.add("outboxId=${URLEncoder.encode(outboxId, "UTF-8")}")
        }
        return if (params.isEmpty()) {
            "post_composer"
        } else {
            "post_composer?${params.joinToString("&")}"
        }
    }

    internal fun encodePathSegment(value: String): String {
        val encoded = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        return when (encoded) {
            "." -> "%2E"
            ".." -> "%2E%2E"
            else -> encoded
        }
    }

    // Extractors
    fun decodeRouteParam(encoded: String): String = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)

    fun decodePostUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")

    fun decodeFeedUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")

    fun decodeListUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")
}
