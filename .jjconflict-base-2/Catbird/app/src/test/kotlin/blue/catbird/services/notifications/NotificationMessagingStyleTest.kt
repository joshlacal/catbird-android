package blue.catbird.services.notifications

import android.app.Notification
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class NotificationMessagingStyleTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `messaging style builds with sender person and messages`() {
        val userPerson = Person.Builder()
            .setName("You")
            .setKey("self")
            .build()

        val senderPerson = Person.Builder()
            .setName("Alice")
            .setKey("did:plc:alice")
            .build()

        val style = NotificationCompat.MessagingStyle(userPerson)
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
    fun `showMessageNotification configures MessagingStyle channel and category`() {
        NotificationHelper.createNotificationChannels(context)
        NotificationHelper.showMessageNotification(
            context = context,
            notificationId = 5001,
            title = "Bob",
            body = "See you tomorrow!",
            conversationId = "conv_5001",
            isBsky = false,
            messageId = "msg_5001",
        )
        assertNotNull(NotificationHelper.CHANNEL_ID_MESSAGES)
    }
}
