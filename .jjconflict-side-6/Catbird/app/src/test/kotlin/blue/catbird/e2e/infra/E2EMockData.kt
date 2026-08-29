package blue.catbird.e2e.infra

import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.domain.model.*
import java.util.Date

/**
 * Fixture factory providing realistic ATProto, Bluesky, and MLS models
 * for deterministic E2E assertion across Tiers 1-4.
 */
object E2EMockData {

    const val ALICE_DID = "did:plc:alice7777777777777777"
    const val BOB_DID = "did:plc:bob8888888888888888"
    const val CHARLIE_DID = "did:plc:charlie999999999999"

    const val POST_URI_1 = "at://did:plc:alice7777777777777777/app.bsky.feed.post/3l7example1"
    const val POST_CID_1 = "bafyreiexamplecid11111111111111111111111111111111111111111"
    const val POST_URI_2 = "at://did:plc:bob8888888888888888/app.bsky.feed.post/3l7example2"
    const val POST_CID_2 = "bafyreiexamplecid22222222222222222222222222222222222222222"

    fun createDraftPost(
        text: String = "Hello Catbird E2E World #android @alice.bsky.social",
        replyTo: ReplyRef? = null,
        quoteTo: QuoteRef? = null,
    ) = DraftPost(
        text = text,
        replyTo = replyTo,
        quoteTo = quoteTo,
    )

    fun createFeedPost(
        uri: String = POST_URI_1,
        cid: String = POST_CID_1,
        authorDid: String = ALICE_DID,
        authorHandle: String = "alice.bsky.social",
        authorDisplayName: String = "Alice",
        text: String = "Test post content for E2E verification",
        likeCount: Int = 42,
        repostCount: Int = 7,
        replyCount: Int = 3,
        isLiked: Boolean = false,
        isReposted: Boolean = false,
        isBookmarked: Boolean = false,
    ): FeedPost {
        val author = FeedAuthor(
            did = authorDid,
            handle = authorHandle,
            displayName = authorDisplayName,
            avatarUrl = "https://cdn.catbird.blue/avatar/$authorDid.jpg"
        )
        return FeedPost(
            uri = uri,
            cid = cid,
            author = author,
            text = text,
            indexedAt = "2026-08-26T00:00:00Z",
            replyCount = replyCount,
            repostCount = repostCount,
            likeCount = likeCount,
            quoteCount = 1,
            isLiked = isLiked,
            isReposted = isReposted,
            isBookmarked = isBookmarked,
            likeUri = if (isLiked) "at://$ALICE_DID/app.bsky.feed.like/like1" else null,
            repostUri = if (isReposted) "at://$ALICE_DID/app.bsky.feed.repost/repost1" else null,
            embed = null,
            reason = null,
            reply = null,
        )
    }

    fun createMemberEntity(
        conversationId: String = "conv_group_101",
        did: String = ALICE_DID,
        handle: String = "alice.bsky.social",
        displayName: String = "Alice",
        avatar: String? = "https://cdn.catbird.blue/avatar/$did.jpg",
        role: String = MemberEntity.ROLE_ADMIN,
        isActive: Boolean = true,
    ) = MemberEntity(
        memberID = "member_${did}_$conversationId",
        conversationID = conversationId,
        currentUserDID = ALICE_DID,
        did = did,
        handle = handle,
        displayName = displayName,
        avatar = avatar,
        leafIndex = 0,
        addedAt = Date(),
        updatedAt = Date(),
        role = role,
        isActive = isActive,
    )

    fun createStarterPack(
        uri: String = "at://$ALICE_DID/app.bsky.graph.starterpack/sp1",
        name: String = "Android Devs Starter Pack",
        description: String = "Curated list of Android engineers and tools",
    ) = StarterPack(
        uri = uri,
        cid = "bafyreiblob12345",
        name = name,
        description = description,
        descriptionFacets = null,
        creator = ListCreator(ALICE_DID, "alice.bsky.social", "Alice", "https://cdn.catbird.blue/avatar/$ALICE_DID.jpg"),
        listUri = "at://$ALICE_DID/app.bsky.graph.list/list1",
        listItemCount = 10,
        feeds = listOf(
            StarterPackFeed("at://feed/1", "Android News", null, "android.bsky.social", 150)
        ),
        joinedAllTimeCount = 890,
        sampleMembers = emptyList(),
        createdAt = null,
        indexedAt = "2026-08-26T00:00:00Z"
    )

    fun createNotificationItem(
        id: String = "notif_1",
        type: NotificationType = NotificationType.POST_LIKE,
        authorDid: String = BOB_DID,
        authorHandle: String = "bob.bsky.social",
        authorDisplayName: String = "Bob",
        isRead: Boolean = false,
        post: FeedPost? = createFeedPost(),
    ): NotificationItem {
        val author = NotificationAuthor(
            did = authorDid,
            handle = authorHandle,
            displayName = authorDisplayName,
            avatarUrl = "https://cdn.catbird.blue/avatar/$authorDid.jpg"
        )
        val appNotification = AppNotification(
            uri = "at://$authorDid/app.bsky.notification/$id",
            cid = "cid_$id",
            author = author,
            reason = when (type) {
                NotificationType.POST_LIKE, NotificationType.FEEDGEN_LIKE, NotificationType.LIKE_VIA_REPOST -> NotificationReason.LIKE
                NotificationType.REPOST, NotificationType.REPOST_VIA_REPOST -> NotificationReason.REPOST
                NotificationType.FOLLOW -> NotificationReason.FOLLOW
                NotificationType.MENTION -> NotificationReason.MENTION
                NotificationType.REPLY -> NotificationReason.REPLY
                NotificationType.QUOTE -> NotificationReason.QUOTE
                NotificationType.STARTERPACK_JOINED -> NotificationReason.STARTERPACK_JOINED
                else -> NotificationReason.UNKNOWN
            },
            reasonSubject = null,
            record = null,
            isRead = isRead,
            indexedAt = "2026-08-26T00:00:00Z"
        )
        return NotificationItem(
            key = id,
            type = type,
            primary = appNotification,
            additional = emptyList(),
            subjectUri = null,
            subjectPost = post,
        )
    }
}
