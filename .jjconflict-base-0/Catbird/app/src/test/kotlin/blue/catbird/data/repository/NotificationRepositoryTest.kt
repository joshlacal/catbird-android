package blue.catbird.data.repository

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationType
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetPostsOutput
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.AppBskyNotificationListNotificationsNotification
import blue.catbird.petrel.generated.AppBskyNotificationListNotificationsOutput
import blue.catbird.petrel.generated.AppBskyNotificationListNotificationsParameters
import blue.catbird.petrel.generated.AppBskyNotificationUpdateSeenInput
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.listNotifications
import blue.catbird.petrel.generated.updateSeen
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationUi
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class NotificationRepositoryTest {

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val moderationEngine = mockk<ModerationEngine>(relaxed = true)
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)

    private lateinit var repository: NotificationRepositoryImpl

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationListNotificationsKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationUpdateSeenKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
        val safeDecision = ModerationDecision(causes = emptyList(), isMe = false)
        every { moderationEngine.moderateProfile(any()) } returns safeDecision
        every { moderationEngine.moderatePost(any()) } returns safeDecision
        every { preferencesRepository.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)

        repository = NotificationRepositoryImpl(
            atProtoClient = client,
            moderationEngine = moderationEngine,
            preferencesRepository = preferencesRepository,
        )
    }

    private fun sampleNotification(
        uri: String = "at://did:plc:author/app.bsky.feed.like/3k",
        reason: String = "like",
        subjectUri: String? = "at://did:plc:me/app.bsky.feed.post/3j",
    ): AppBskyNotificationListNotificationsNotification {
        val recordObj = JsonObject(
            mapOf(
                "\$type" to JsonPrimitive("app.bsky.feed.like"),
                "subject" to JsonObject(mapOf("uri" to JsonPrimitive(subjectUri ?: ""))),
                "createdAt" to JsonPrimitive("2026-08-24T12:00:00Z"),
            )
        )
        return AppBskyNotificationListNotificationsNotification(
            uri = ATProtocolURI(uri),
            cid = CID("bafyreiauthor"),
            author = AppBskyActorDefsProfileView(
                did = DID.parse("did:plc:author"),
                handle = Handle("author.bsky.social"),
                displayName = "Author",
                avatar = null,
                viewer = null,
                labels = null,
                createdAt = null,
                description = null,
                indexedAt = null,
            ),
            reason = reason,
            reasonSubject = subjectUri?.let { ATProtocolURI(it) },
            record = recordObj,
            starterPack = null,
            isRead = false,
            indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            labels = null,
        )
    }

    @Test
    fun `mentions filter sends reasons parameter`() = runTest {
        val paramsSlot = slot<AppBskyNotificationListNotificationsParameters>()
        coEvery {
            client.app.bsky.notification.listNotifications(capture(paramsSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyNotificationListNotificationsOutput(
                cursor = null,
                notifications = emptyList(),
                seenAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            )
        )

        val result = repository.getFeedPage(NotificationFilter.MENTIONS, limit = 30)
        assertTrue(result.isSuccess)
        assertEquals(listOf("mention", "reply", "quote"), paramsSlot.captured.reasons)
    }

    @Test
    fun `all filter sends null reasons parameter`() = runTest {
        val paramsSlot = slot<AppBskyNotificationListNotificationsParameters>()
        coEvery {
            client.app.bsky.notification.listNotifications(capture(paramsSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyNotificationListNotificationsOutput(
                cursor = null,
                notifications = emptyList(),
                seenAt = null,
            )
        )

        val result = repository.getFeedPage(NotificationFilter.ALL, limit = 30)
        assertTrue(result.isSuccess)
        assertEquals(null, paramsSlot.captured.reasons)
    }

    @Test
    fun `markAllSeen sends updateSeen with ISO string`() = runTest {
        val inputSlot = slot<AppBskyNotificationUpdateSeenInput>()
        coEvery {
            client.app.bsky.notification.updateSeen(capture(inputSlot))
        } returns ATProtoResponse(responseCode = 200, data = Unit)

        val time = Instant.parse("2026-08-24T15:30:00Z")
        val result = repository.markAllSeen(time)
        assertTrue(result.isSuccess)
        assertEquals("2026-08-24T15:30:00Z", inputSlot.captured.seenAt.value)
    }

    @Test
    fun `deleted subject post is dropped`() = runTest {
        val notif = sampleNotification(
            uri = "at://did:plc:author/app.bsky.feed.like/3k",
            reason = "like",
            subjectUri = "at://did:plc:me/app.bsky.feed.post/deletedPost",
        )
        coEvery {
            client.app.bsky.notification.listNotifications(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyNotificationListNotificationsOutput(
                cursor = null,
                notifications = listOf(notif),
                seenAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            )
        )

        // getPosts returns empty list (simulating post not found / deleted)
        coEvery {
            client.app.bsky.feed.getPosts(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyFeedGetPostsOutput(posts = emptyList()),
        )

        val result = repository.getFeedPage(NotificationFilter.ALL, limit = 30, hydrateSubjects = true)
        assertTrue(result.isSuccess)
        val page = result.getOrThrow()
        // Item is dropped because subject post was deleted
        assertTrue(page.items.isEmpty())
    }

    @Test
    fun `notification with primitive subject (like follow) does not throw IllegalArgumentException`() = runTest {
        val followRecord = JsonObject(
            mapOf(
                "\$type" to JsonPrimitive("app.bsky.graph.follow"),
                "subject" to JsonPrimitive("did:plc:targetUser123"),
                "createdAt" to JsonPrimitive("2026-08-24T12:00:00Z"),
            )
        )
        val followNotif = AppBskyNotificationListNotificationsNotification(
            uri = ATProtocolURI("at://did:plc:author/app.bsky.graph.follow/3k"),
            cid = CID("bafyreiauthor"),
            author = AppBskyActorDefsProfileView(
                did = DID.parse("did:plc:author"),
                handle = Handle("author.bsky.social"),
                displayName = "Author",
                avatar = null,
                viewer = null,
                labels = null,
                createdAt = null,
                description = null,
                indexedAt = null,
            ),
            reason = "follow",
            reasonSubject = null,
            record = followRecord,
            starterPack = null,
            isRead = false,
            indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            labels = null,
        )

        coEvery {
            client.app.bsky.notification.listNotifications(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyNotificationListNotificationsOutput(
                cursor = null,
                notifications = listOf(followNotif),
                seenAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            )
        )

        val result = repository.getFeedPage(NotificationFilter.ALL, limit = 30, hydrateSubjects = true)
        assertTrue("Expected getFeedPage to succeed but was failure: ${result.exceptionOrNull()}", result.isSuccess)
        val page = result.getOrThrow()
        assertEquals(1, page.items.size)
        assertEquals("did:plc:targetUser123", page.items[0].primary.recordSubjectUri)
    }
}

