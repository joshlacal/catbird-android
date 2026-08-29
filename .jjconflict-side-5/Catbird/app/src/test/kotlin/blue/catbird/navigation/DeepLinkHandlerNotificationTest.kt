package blue.catbird.navigation

import android.content.Intent
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkHandlerNotificationTest {

    @Test
    fun `parses notification_route and recipient_did from intent`() {
        val intent = mockk<Intent>(relaxed = true)
        every { intent.getStringExtra("notification_route") } returns "thread/at%3A%2F%2Fdid%3Aplc%3A123%2Fapp.bsky.feed.post%2F456"
        every { intent.getStringExtra("notification_recipient_did") } returns "did:plc:recipient"
        every { intent.getStringExtra("conversationId") } returns null
        every { intent.getStringExtra("convo_id") } returns null
        every { intent.action } returns null
        every { intent.data } returns null

        val result = DeepLinkHandler.parse(intent)
        assertEquals("thread/at%3A%2F%2Fdid%3Aplc%3A123%2Fapp.bsky.feed.post%2F456", result.route)
        assertEquals("did:plc:recipient", result.requiredDid)
    }

    @Test
    fun `conversation intent takes precedence when notification_route is absent`() {
        val intent = mockk<Intent>(relaxed = true)
        every { intent.getStringExtra("notification_route") } returns null
        every { intent.getStringExtra("conversationId") } returns "convo-123"
        every { intent.getBooleanExtra("is_bsky", false) } returns false
        every { intent.getBooleanExtra("isBsky", false) } returns false
        every { intent.action } returns null
        every { intent.data } returns null

        val result = DeepLinkHandler.parse(intent)
        assertEquals(Routes.conversationDetail("convo-123"), result.route)
        assertNull(result.requiredDid)
    }
}
