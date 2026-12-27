package blue.catbird.data.repository

import blue.catbird.data.mapper.toDomain
import blue.catbird.data.notifications.SubjectHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationPage
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.AppBskyGraphGetStarterPacksParameters
import blue.catbird.petrel.generated.AppBskyNotificationGetUnreadCountParameters
import blue.catbird.petrel.generated.AppBskyNotificationListNotificationsNotification
import blue.catbird.petrel.generated.AppBskyNotificationListNotificationsParameters
import blue.catbird.petrel.generated.AppBskyNotificationUpdateSeenInput
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getStarterPacks
import blue.catbird.petrel.generated.getUnreadCount
import blue.catbird.petrel.generated.listNotifications
import blue.catbird.petrel.generated.updateSeen
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectProfile
import blue.catbird.services.moderation.MutedWordMatcher
import blue.catbird.services.moderation.ViewerRelation
import blue.catbird.services.moderation.toModerationSubject
import blue.catbird.services.notifications.NotificationSpamShield
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

interface NotificationRepository {
    suspend fun getFeedPage(
        filter: NotificationFilter,
        cursor: String? = null,
        limit: Int = 30,
        hydrateSubjects: Boolean = true,
        priority: Boolean? = null,
    ): Result<NotificationFeedPage>

    suspend fun markAllSeen(seenAt: Instant): Result<Unit>

    // Legacy helpers
    suspend fun getNotifications(
        cursor: String? = null,
        limit: Int = 50,
    ): Result<NotificationPage>

    suspend fun getUnreadCount(priority: Boolean? = null): Result<Int>

    suspend fun markAllSeen(): Result<Unit>
}

@Singleton
class NotificationRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val moderationEngine: ModerationEngine,
        private val preferencesRepository: PreferencesRepository,
    ) : NotificationRepository {
        /** Posts by URI; deduped, parallel (4 in flight), cached briefly across chained pages. */
        private val postHydrator =
            SubjectHydrator { chunk ->
                atProtoClient.app.bsky.feed
                    .getPosts(
                        AppBskyFeedGetPostsParameters(uris = chunk.map { ATProtocolURI(it) }),
                    ).data
                    ?.posts
                    ?.mapNotNull { postView -> postView.toFeedPost(includeAuthorModeration = true)?.let { postView.uri.value to it } }
                    ?.toMap()
            }

        /** Starter-pack names by URI; same policy as [postHydrator]. */
        private val starterPackHydrator =
            SubjectHydrator { chunk ->
                atProtoClient.app.bsky.graph
                    .getStarterPacks(
                        AppBskyGraphGetStarterPacksParameters(uris = chunk.map { ATProtocolURI(it) }),
                    ).data
                    ?.starterPacks
                    ?.mapNotNull { sp ->
                        ((sp.record as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.let { sp.uri.value to it }
                    }?.toMap()
            }

        override suspend fun getFeedPage(
            filter: NotificationFilter,
            cursor: String?,
            limit: Int,
            hydrateSubjects: Boolean,
            priority: Boolean?,
        ): Result<NotificationFeedPage> =
            runCatching {
                val reasons =
                    if (filter == NotificationFilter.MENTIONS) {
                        listOf("mention", "reply", "quote")
                    } else {
                        null
                    }

                val params =
                    AppBskyNotificationListNotificationsParameters(
                        reasons = reasons,
                        limit = limit.coerceIn(1, 100),
                        cursor = cursor,
                        priority = priority,
                    )

                val response =
                    atProtoClient.app.bsky.notification
                        .listNotifications(params)
                val data =
                    response.data
                        ?: throw IllegalStateException("Failed to list notifications (HTTP ${response.responseCode})")

                val seenAtInstant =
                    data.seenAt?.value?.let {
                        runCatching { Instant.parse(it) }.getOrNull()
                    } ?: Instant.now()

                val rawNotifications = data.notifications.map { mapNotification(it) }

                // Filter notifications via zero-latency spam/cloak shield, moderation, and muted words
                val viewerDid = atProtoClient.getDid()
                val filtered = rawNotifications.filterNot { shouldDrop(it, viewerDid) }

                // Group notifications
                val grouped = NotificationGrouping.group(filtered)

                // Hydrate subjects
                val hydratedItems =
                    if (hydrateSubjects) {
                        // First page (refresh) reads fresh; older pages may reuse subjects from the last minute.
                        hydrateSubjects(grouped, useCache = cursor != null)
                    } else {
                        grouped
                    }

                // Compute unread state from seenAt
                val finalItems =
                    hydratedItems.map { item ->
                        val isRead = seenAtInstant.isAfter(item.primary.indexedAtInstant)
                        val updatedAdditional =
                            item.additional.map { add ->
                                add.copy(isRead = seenAtInstant.isAfter(add.indexedAtInstant))
                            }
                        item.copy(
                            primary = item.primary.copy(isRead = isRead),
                            additional = updatedAdditional,
                        )
                    }

                val unreadCount =
                    finalItems.count { !it.primary.isRead } +
                        finalItems.sumOf { it.additional.count { add -> !add.isRead } }

                NotificationFeedPage(
                    items = finalItems,
                    cursor = data.cursor,
                    seenAt = seenAtInstant,
                    unreadCountOnPage = unreadCount,
                )
            }.onFailure { Timber.e(it, "Failed to fetch notification feed page") }

        override suspend fun markAllSeen(seenAt: Instant): Result<Unit> =
            runCatching {
                val iso = DateTimeFormatter.ISO_INSTANT.format(seenAt)
                val input = AppBskyNotificationUpdateSeenInput(seenAt = ATProtocolDate(iso))
                val response =
                    atProtoClient.app.bsky.notification
                        .updateSeen(input)
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("Failed to update seen timestamp (HTTP ${response.responseCode})")
                }
            }.onFailure { Timber.e(it, "Failed to mark notifications as seen") }

        override suspend fun getNotifications(
            cursor: String?,
            limit: Int,
        ): Result<NotificationPage> =
            getFeedPage(NotificationFilter.ALL, cursor, limit, false).map { page ->
                NotificationPage(
                    notifications = page.items.flatMap { listOf(it.primary) + it.additional },
                    cursor = page.cursor,
                    hasMore = page.cursor != null,
                )
            }

        override suspend fun getUnreadCount(priority: Boolean?): Result<Int> =
            runCatching {
                val params = AppBskyNotificationGetUnreadCountParameters(priority = priority)
                val response =
                    atProtoClient.app.bsky.notification
                        .getUnreadCount(params)
                response.data?.count?.toDisplayCount()
                    ?: throw IllegalStateException("Empty unread count response (HTTP ${response.responseCode})")
            }.onFailure { Timber.e(it, "Failed to get unread count") }

        override suspend fun markAllSeen(): Result<Unit> = markAllSeen(Instant.now())

        private fun mapNotification(notif: AppBskyNotificationListNotificationsNotification): AppNotification {
            val recordObj = notif.record as? JsonObject
            val subjectElem = recordObj?.get("subject")
            val recordSubjectUri =
                ((subjectElem as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull
                    ?: (subjectElem as? JsonPrimitive)?.contentOrNull
            val recordCreatedAt = (recordObj?.get("createdAt") as? JsonPrimitive)?.contentOrNull

            val starterPackObj = notif.starterPack?.record as? JsonObject
            val starterPackName = (starterPackObj?.get("name") as? JsonPrimitive)?.contentOrNull

            val authorViewer = notif.author.viewer
            val isFollowed = authorViewer?.following != null
            val followingUri = authorViewer?.following?.value

            return AppNotification(
                uri = notif.uri.value,
                cid = notif.cid.value,
                author =
                    NotificationAuthor(
                        did = notif.author.did.toString(),
                        handle = notif.author.handle.toString(),
                        displayName = notif.author.displayName,
                        avatarUrl = notif.author.avatar?.toString(),
                        isFollowedByViewer = isFollowed,
                        followingUri = followingUri,
                        labels =
                            notif.author.labels
                                ?.map { it.toDomainModel() }
                                .orEmpty(),
                        verification = notif.author.verification?.toDomain(),
                    ),
                reason = NotificationReason.fromString(notif.reason),
                reasonSubject = notif.reasonSubject?.value,
                record = notif.record,
                isRead = notif.isRead,
                indexedAt = notif.indexedAt.value,
                starterPackUri = notif.starterPack?.uri?.value,
                starterPackName = starterPackName,
                recordSubjectUri = recordSubjectUri,
                recordCreatedAt = recordCreatedAt,
                labels = notif.labels?.map { it.toDomainModel() }.orEmpty(),
            )
        }

        private fun shouldDrop(
            notif: AppNotification,
            viewerDid: String? = null,
        ): Boolean {
            val moderationPrefs = preferencesRepository.preferences.value.moderationPrefs

            // (0) Zero-latency spam label & structural reply-cloak shield (V1 self-URI + V2 own-repo cold mention)
            if (
                NotificationSpamShield
                    .evaluateNotification(
                        notification = notif,
                        viewerDid = viewerDid,
                        moderationPrefs = moderationPrefs,
                    ).isSuppressed
            ) {
                return true
            }

            // (a) Drops hideable-offense author labels
            // (b) For subscribed-post: check muted words
            if (notif.reason == NotificationReason.SUBSCRIBED_POST) {
                val mutedWords = moderationPrefs.mutedWords
                val recordObj = notif.record as? JsonObject
                val text = (recordObj?.get("text") as? JsonPrimitive)?.contentOrNull ?: ""
                val match =
                    MutedWordMatcher.match(
                        postText = text,
                        tags = emptyList(),
                        altTexts = emptyList(),
                        authorDid = notif.author.did,
                        isFollowingAuthor = notif.author.isFollowedByViewer,
                        mutedWords = mutedWords,
                    )
                if (match != null) return true
            }

            // (c) Followed authors bypass general moderation filter
            if (notif.author.isFollowedByViewer) return false

            // (d) Moderate profile using actual author labels
            val subject =
                ModerationSubjectProfile(
                    did = notif.author.did,
                    handle = notif.author.handle,
                    displayName = notif.author.displayName,
                    labels = notif.author.labels.mapNotNull { runCatching { it.toAtprotoLabel() }.getOrNull() },
                    viewer = ViewerRelation(following = notif.author.followingUri),
                )
            val decision = moderationEngine.moderateProfile(subject)
            return decision.ui(ModerationContext.CONTENT_LIST).filter
        }

        private suspend fun hydrateSubjects(
            items: List<NotificationItem>,
            useCache: Boolean,
        ): List<NotificationItem> {
            val postUris =
                items.mapNotNull { item ->
                    val uri = item.subjectUri ?: return@mapNotNull null
                    if (uri.contains("app.bsky.feed.post")) uri else null
                }

            val starterPackUris =
                items.mapNotNull { item ->
                    if (item.type == NotificationType.STARTERPACK_JOINED && item.subjectStarterPackName == null) {
                        item.primary.reasonSubject?.takeIf { it.contains("app.bsky.graph.starterpack") }
                    } else {
                        null
                    }
                }

            val accountScope = atProtoClient.getDid().orEmpty()
            val (posts, starterPacks) =
                coroutineScope {
                    val posts = async { postHydrator.hydrate(postUris, accountScope, useCache) }
                    val packs = async { starterPackHydrator.hydrate(starterPackUris, accountScope, useCache) }
                    posts.await() to packs.await()
                }
            val postMap = posts.found
            val hydratedChunksSucceeded = posts.fetched
            val starterPackMap = starterPacks.found

            return items.mapNotNull { item ->
                val hydratedPost = item.subjectUri?.let { postMap[it] }
                val hydratedSpName =
                    item.subjectStarterPackName
                        ?: item.primary.reasonSubject?.let { starterPackMap[it] }

                // Deleted subject check: if an item has a post subjectUri (for post-dependent types)
                // and the chunk succeeded without returning the post, drop it (except FEEDGEN_LIKE).
                val requiresPost =
                    when (item.type) {
                        NotificationType.POST_LIKE,
                        NotificationType.REPOST,
                        NotificationType.LIKE_VIA_REPOST,
                        NotificationType.REPOST_VIA_REPOST,
                        NotificationType.REPLY,
                        NotificationType.QUOTE,
                        NotificationType.MENTION,
                        NotificationType.SUBSCRIBED_POST,
                        -> true
                        else -> false
                    }

                if (
                    requiresPost &&
                    item.subjectUri != null &&
                    item.subjectUri.contains("app.bsky.feed.post") &&
                    item.subjectUri in hydratedChunksSucceeded &&
                    hydratedPost == null
                ) {
                    // Deleted subject: skip
                    return@mapNotNull null
                }

                // For reply/mention/quote with hydrated post, check spam shield and moderation
                if (hydratedPost != null &&
                    (item.type == NotificationType.REPLY || item.type == NotificationType.MENTION || item.type == NotificationType.QUOTE)
                ) {
                    if (
                        NotificationSpamShield
                            .evaluateNotification(
                                notification = item.primary,
                                subjectPost = hydratedPost,
                                viewerDid = accountScope.ifEmpty { null },
                                moderationPrefs = preferencesRepository.preferences.value.moderationPrefs,
                            ).isSuppressed
                    ) {
                        return@mapNotNull null
                    }
                    val decision = moderationEngine.moderatePost(hydratedPost.toModerationSubject())
                    if (decision.ui(ModerationContext.CONTENT_LIST).filter) {
                        return@mapNotNull null
                    }
                }

                item.copy(
                    subjectPost = hydratedPost,
                    subjectStarterPackName = hydratedSpName,
                )
            }
        }
    }
