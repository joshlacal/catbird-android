package blue.catbird.services.notifications

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = Application::class)
class NotificationMessagingStyleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `messaging style builds with sender person and messages`() {
        val userPerson =
            Person
                .Builder()
                .setName("You")
                .setKey("self")
                .build()

        val senderPerson =
            Person
                .Builder()
                .setName("Alice")
                .setKey("did:plc:alice")
                .build()

        val style =
            NotificationCompat
                .MessagingStyle(userPerson)
                .setConversationTitle("Project Chat")
                .setGroupConversation(true)
                .addMessage("Hello everyone!", System.currentTimeMillis(), senderPerson)

        assertEquals("Project Chat", style.conversationTitle)
        assertTrue(style.isGroupConversation)
        assertEquals(1, style.messages.size)
        assertEquals("Hello everyone!", style.messages[0].text)
        assertEquals(senderPerson, style.messages[0].person)
    }

    @Test
    fun `application registration splits passive v2 reaction channels, deletes v1 reaction channels, and keeps speech high`() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("like", "Likes (Legacy)", NotificationManager.IMPORTANCE_HIGH),
        )
        manager.createNotificationChannel(
            NotificationChannel("repost", "Reposts (Legacy)", NotificationManager.IMPORTANCE_HIGH),
        )

        NotificationHelper.createNotificationChannels(context)

        val passiveIds =
            setOf(
                "like_v2",
                "repost_v2",
                "follow_v2",
                "like-via-repost_v2",
                "repost-via-repost_v2",
            )
        val activeSocialIds = setOf("reply", "mention", "quote", "subscribed-post")

        assertEquals("Bluesky activity", manager.getNotificationChannelGroup("bluesky").name)
        val social = manager.notificationChannels.filter { it.group == "bluesky" }
        assertEquals(passiveIds + activeSocialIds, social.map { it.id }.toSet())

        for (id in passiveIds) {
            val channel = manager.getNotificationChannel(id)
            assertNotNull("Expected passive channel $id", channel)
            assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
            assertFalse("Passive channel $id must not vibrate", channel.shouldVibrate())
        }

        for (id in activeSocialIds) {
            val channel = manager.getNotificationChannel(id)
            assertNotNull("Expected active channel $id", channel)
            assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
            assertTrue("Active channel $id should vibrate", channel.shouldVibrate())
        }

        assertNull(manager.getNotificationChannel("like"))
        assertNull(manager.getNotificationChannel("repost"))
        assertNull(manager.getNotificationChannel("follow"))
        assertNull(manager.getNotificationChannel("like-via-repost"))
        assertNull(manager.getNotificationChannel("repost-via-repost"))

        val messages = manager.getNotificationChannel(NotificationHelper.CHANNEL_ID_MESSAGES)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, messages.importance)
        assertTrue(messages.shouldVibrate())
        val system = manager.getNotificationChannel(NotificationHelper.CHANNEL_ID_SYSTEM)
        assertEquals(NotificationManager.IMPORTANCE_LOW, system.importance)
    }

    @Test
    fun `showMessageNotification configures MessagingStyle channel and category`() {
        Shadows.shadowOf(context as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationHelper.createNotificationChannels(context)
        NotificationHelper.showMessageNotification(
            context = context,
            notificationId = 5001,
            title = "Bob",
            body = "See you tomorrow!",
            conversationId = "conv_5001",
            isBsky = true,
            messageId = "msg_5001",
        )

        val manager = context.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(manager).allNotifications
        assertEquals(1, posted.size)
        val notification = posted[0]
        assertEquals(NotificationHelper.CHANNEL_ID_MESSAGES, notification.channelId)
        assertEquals(Notification.CATEGORY_MESSAGE, notification.category)
        assertNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification))
    }
}
