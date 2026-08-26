package blue.catbird.services.notifications

import blue.catbird.domain.model.NotificationReason
import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SocialNotificationRendererTest {

    @Test
    fun `like push routes to subject thread`() {
        val payload = SocialPushPayload(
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
        val payload = SocialPushPayload(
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
        val payload = SocialPushPayload(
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
    fun `fromData parses valid payload`() {
        val data = mapOf(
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
    fun `fromData returns null for unknown reason`() {
        val data = mapOf(
            "reason" to "unsupported_reason",
            "uri" to "at://did:plc:liker/like/3k",
        )
        assertNull(SocialPushPayload.fromData(data))
    }
}
