package blue.catbird.services.notifications

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.domain.model.NotificationReason
import blue.catbird.navigation.Routes
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = Application::class)
class SocialNotificationRendererTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `like push routes to subject thread`() {
        val payload =
            SocialPushPayload(
                reason = NotificationReason.LIKE,
                uri = "at://did:plc:liker/app.bsky.feed.like/3k",
                subject = "at://did:plc:me/app.bsky.feed.post/3j",
                recipientDid = "did:plc:me",
                title = null,
                body = null,
            )
        assertEquals(
            Routes.thread("at://did:plc:me/app.bsky.feed.post/3j"),
            SocialNotificationRenderer.routeFor(payload),
        )
    }

    @Test
    fun `reply push routes to reply post thread`() {
        val payload =
            SocialPushPayload(
                reason = NotificationReason.REPLY,
                uri = "at://did:plc:replier/app.bsky.feed.post/3r",
                subject = null,
                recipientDid = "did:plc:me",
                title = null,
                body = null,
            )
        assertEquals(
            Routes.thread("at://did:plc:replier/app.bsky.feed.post/3r"),
            SocialNotificationRenderer.routeFor(payload),
        )
    }

    @Test
    fun `follow push routes to author profile`() {
        val payload =
            SocialPushPayload(
                reason = NotificationReason.FOLLOW,
                uri = "at://did:plc:follower/app.bsky.graph.follow/3f",
                subject = null,
                recipientDid = "did:plc:me",
                title = null,
                body = null,
            )
        assertEquals(
            Routes.profile("did:plc:follower"),
            SocialNotificationRenderer.routeFor(payload),
        )
    }

    @Test
    fun `fromData parses valid legacy payload`() {
        val data =
            mapOf(
                "reason" to "like",
                "uri" to "at://did:plc:liker/app.bsky.feed.like/3k",
                "subject" to "at://did:plc:me/app.bsky.feed.post/3j",
                "recipientDid" to "did:plc:me",
                "title" to "Alice liked your post",
                "body" to "Great post!",
            )
        val payload = SocialPushPayload.fromData(data)
        assertNotNull(payload)
        assertEquals(NotificationReason.LIKE, payload?.reason)
        assertEquals("at://did:plc:liker/app.bsky.feed.like/3k", payload?.uri)
        assertEquals("at://did:plc:me/app.bsky.feed.post/3j", payload?.subject)
        assertEquals("did:plc:me", payload?.recipientDid)
        assertEquals("Alice liked your post", payload?.title)
        assertEquals("Great post!", payload?.body)
    }

    @Test
    fun `fromData parses Nest FCM payload with snake_case reason, actorDid plus eventPath, subtitle, threadId, and collapseKey`() {
        val data =
            mapOf(
                "reason" to "via_like",
                "actorDid" to "did:plc:al",
                "actorLabel" to "big al",
                "eventPath" to "app.bsky.feed.like/3k",
                "subjectUri" to "at://did:plc:me/app.bsky.feed.post/3j",
                "recipientDid" to "did:plc:me",
                "title" to "big al liked your repost",
                "subtitle" to "Your repost",
                "body" to "\u201Chello\u201D",
                "threadId" to "via_likes:1111:2222",
                "collapseKey" to "vlike:1111:2222",
                "interruptionLevel" to "passive",
            )
        val payload = SocialPushPayload.fromData(data)
        assertNotNull(payload)
        assertEquals(NotificationReason.LIKE_VIA_REPOST, payload?.reason)
        assertEquals("at://did:plc:al/app.bsky.feed.like/3k", payload?.uri)
        assertEquals("at://did:plc:me/app.bsky.feed.post/3j", payload?.subject)
        assertEquals("did:plc:al", payload?.actorDid)
        assertEquals("big al", payload?.actorLabel)
        assertEquals("Your repost", payload?.subtitle)
        assertEquals("via_likes:1111:2222", payload?.threadId)
        assertEquals("vlike:1111:2222", payload?.collapseKey)
        assertEquals("passive", payload?.interruptionLevel)
    }

    @Test
    fun `fromData normalizes via_repost, activity_post, and activity_reply`() {
        assertEquals(
            NotificationReason.REPOST_VIA_REPOST,
            SocialPushPayload
                .fromData(
                    mapOf("reason" to "via_repost", "uri" to "at://did:plc:a/app.bsky.feed.repost/1"),
                )?.reason,
        )
        assertEquals(
            NotificationReason.SUBSCRIBED_POST,
            SocialPushPayload
                .fromData(
                    mapOf("reason" to "activity_post", "uri" to "at://did:plc:a/app.bsky.feed.post/1"),
                )?.reason,
        )
        assertEquals(
            NotificationReason.SUBSCRIBED_POST,
            SocialPushPayload
                .fromData(
                    mapOf("reason" to "activity_reply", "uri" to "at://did:plc:a/app.bsky.feed.post/2"),
                )?.reason,
        )
    }

    @Test
    fun `fromData returns null for unknown reason`() {
        val data =
            mapOf(
                "reason" to "unsupported_reason",
                "uri" to "at://did:plc:liker/like/3k",
            )
        assertNull(SocialPushPayload.fromData(data))
    }

    @Test
    fun `two likes on same post collapse into one passive v2 notification without MessagingStyle`() {
        NotificationHelper.createNotificationChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val shadowManager = Shadows.shadowOf(manager)

        val first =
            SocialPushPayload(
                reason = NotificationReason.LIKE,
                uri = "at://did:plc:al/app.bsky.feed.like/1",
                subject = "at://did:plc:me/app.bsky.feed.post/3j",
                recipientDid = "did:plc:me",
                title = "big al liked your post",
                body = "\u201Ccan you change your language?\u201D",
                subtitle = "Your post",
                actorDid = "did:plc:al",
                actorLabel = "big al",
                threadId = "likes:1111:2222",
                collapseKey = "like:1111:2222",
                interruptionLevel = "passive",
            )
        val second =
            first.copy(
                uri = "at://did:plc:robin/app.bsky.feed.like/2",
                title = "Robin and big al liked your post",
                actorDid = "did:plc:robin",
                actorLabel = "Robin",
            )

        SocialNotificationRenderer.show(context, first)
        SocialNotificationRenderer.show(context, second)

        val active = shadowManager.allNotifications
        assertEquals("Two likes with same collapseKey must collapse to 1 notification", 1, active.size)
        val notification = active[0]
        assertEquals("like_v2", notification.channelId)
        assertEquals(Notification.CATEGORY_SOCIAL, notification.category)
        assertEquals("likes:1111:2222", notification.group)
        assertEquals(
            "Robin and big al liked your post",
            notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            "Your post",
            notification.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT)?.toString(),
        )
        assertNull(
            "Reactions must never use MessagingStyle",
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification),
        )
    }

    @Test
    fun `two replies on same thread render distinct MessagingStyle notifications on reply channel`() {
        NotificationHelper.createNotificationChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val shadowManager = Shadows.shadowOf(manager)

        val reply1 =
            SocialPushPayload(
                reason = NotificationReason.REPLY,
                uri = "at://did:plc:robin/app.bsky.feed.post/r1",
                subject = "at://did:plc:me/app.bsky.feed.post/3j",
                recipientDid = "did:plc:me",
                title = "Robin replied",
                body = "Sounds good to me!",
                subtitle = "Replied to you",
                actorDid = "did:plc:robin",
                actorLabel = "Robin",
                threadId = "replies:1111:2222",
                collapseKey = null,
                interruptionLevel = "active",
            )
        val reply2 =
            reply1.copy(
                uri = "at://did:plc:sam/app.bsky.feed.post/r2",
                title = "Sam replied",
                body = "Count me in too",
                actorDid = "did:plc:sam",
                actorLabel = "Sam",
            )

        SocialNotificationRenderer.show(context, reply1)
        SocialNotificationRenderer.show(context, reply2)

        val active = shadowManager.allNotifications
        assertEquals("Two replies on same thread must stay distinct", 2, active.size)
        for (notification in active) {
            assertEquals("reply", notification.channelId)
            assertEquals(Notification.CATEGORY_MESSAGE, notification.category)
            assertEquals("replies:1111:2222", notification.group)
            assertEquals(
                "Replied to you",
                notification.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT)?.toString(),
            )
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            assertNotNull("Speech notification must use MessagingStyle", style)
            assertEquals(1, style?.messages?.size)
        }
        val speakers =
            active
                .mapNotNull {
                    NotificationCompat.MessagingStyle
                        .extractMessagingStyleFromNotification(it)
                        ?.messages
                        ?.firstOrNull()
                        ?.person
                        ?.name
                        ?.toString()
                }.toSet()
        assertEquals(setOf("Robin", "Sam"), speakers)
    }

    private fun buildSignedInNotificationHandler(): MLSNotificationHandler {
        Shadows.shadowOf(context as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationHelper.createNotificationChannels(context)
        val handler =
            Robolectric.buildService(MLSNotificationHandler::class.java).get().apply {
                keyStoreBridge = mockk(relaxed = true)
                sessionManager = mockk(relaxed = true)
                gatewaySessionStore = mockk(relaxed = true)
                settingsRepository = mockk(relaxed = true)
                unreadNotificationsManager = mockk(relaxed = true)
                notificationPrefsRepository = mockk(relaxed = true)
            }
        every { handler.gatewaySessionStore.peekSession(any()) } answers {
            if (firstArg<String?>() == "did:plc:signedin") "sess-1" else null
        }
        every { handler.sessionManager.getGatewaySession() } returns
            GatewaySessionData("did:plc:signedin", "sess-1", "me.bsky.social")
        every { handler.sessionManager.getSession() } returns null
        every { handler.settingsRepository.notifyDirectMessages } returns true
        every { handler.settingsRepository.notifyLikes } returns true
        coEvery { handler.notificationPrefsRepository.isPushEnabled(any()) } returns true
        return handler
    }

    @Test
    fun `MLSNotificationHandler suppresses signed-out recipient pushes`() =
        runTest {
            val handler = buildSignedInNotificationHandler()
            val shadowManager = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))

            handler.handleDataMessage(
                data =
                    mapOf(
                        "reason" to "like",
                        "uri" to "at://did:plc:al/app.bsky.feed.like/1",
                        "recipientDid" to "did:plc:signedout",
                        "title" to "big al liked your post",
                        "body" to "\u201Chello\u201D",
                    ),
                context = context,
                isForegroundedOverride = false,
            )
            assertTrue("Signed-out recipient social push must be suppressed", shadowManager.allNotifications.isEmpty())

            handler.handleDataMessage(
                data =
                    mapOf(
                        "type" to "chat_message",
                        "convoId" to "convo-1",
                        "messageId" to "msg-1",
                        "messageText" to "secret",
                        "senderDid" to "did:plc:robin",
                        "recipientDid" to "did:plc:signedout",
                        "title" to "Robin",
                    ),
                context = context,
                isForegroundedOverride = false,
            )
            assertTrue("Signed-out recipient chat_message must be suppressed", shadowManager.allNotifications.isEmpty())
        }

    @Test
    fun `MLSNotificationHandler renders signed-in chat_message with isBsky`() =
        runTest {
            val handler = buildSignedInNotificationHandler()
            val shadowManager = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))

            handler.handleDataMessage(
                data =
                    mapOf(
                        "type" to "chat_message",
                        "convoId" to "convo-bsky-1",
                        "messageId" to "msg-99",
                        "messageText" to "See you at 6",
                        "senderDid" to "did:plc:robin",
                        "recipientDid" to "did:plc:signedin",
                        "title" to "Robin",
                    ),
                context = context,
                isForegroundedOverride = false,
            )
            val posted = shadowManager.allNotifications
            assertEquals(1, posted.size)
            assertEquals(NotificationHelper.CHANNEL_ID_MESSAGES, posted[0].channelId)
            assertEquals(Notification.CATEGORY_MESSAGE, posted[0].category)
            assertNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted[0]))
        }
}
