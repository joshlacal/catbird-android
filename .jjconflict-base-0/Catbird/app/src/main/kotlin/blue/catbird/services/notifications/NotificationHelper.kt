package blue.catbird.services.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import blue.catbird.MainActivity

object NotificationHelper {
    private const val TAG = "NotificationHelper"
    private const val REDACTED_MESSAGE_TITLE = "Catbird"
    private const val REDACTED_MESSAGE_BODY = "New message"

    const val CHANNEL_ID_MESSAGES = "catbird_messages"
    const val CHANNEL_ID_SYSTEM = "catbird_system"

    private const val CHANNEL_NAME_MESSAGES = "Messages"
    private const val CHANNEL_NAME_SYSTEM = "System"

    const val ACTION_DIRECT_REPLY = "blue.catbird.ACTION_DIRECT_REPLY"
    const val ACTION_MARK_AS_READ = "blue.catbird.ACTION_MARK_AS_READ"
    const val KEY_TEXT_REPLY = "key_text_reply"
    const val EXTRA_CONVERSATION_ID = "conversationId"
    const val EXTRA_NOTIFICATION_ID = "notificationId"
    const val EXTRA_IS_BSKY = "is_bsky"
    const val EXTRA_MESSAGE_ID = "messageId"

    fun createNotificationChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)

        // Group for Bluesky social channels
        val bskyGroup = android.app.NotificationChannelGroup(
            "bluesky",
            "Bluesky activity"
        )
        manager.createNotificationChannelGroup(bskyGroup)

        val socialChannels = listOf(
            "like" to "Likes",
            "repost" to "Reposts",
            "reply" to "Replies",
            "mention" to "Mentions",
            "quote" to "Quotes",
            "follow" to "New followers",
            "like-via-repost" to "Likes of your reposts",
            "repost-via-repost" to "Reposts of your reposts",
            "subscribed-post" to "Activity from others",
        ).map { (id, name) ->
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                group = "bluesky"
                enableVibration(true)
            }
        }
        socialChannels.forEach { manager.createNotificationChannel(it) }

        val messagesChannel = NotificationChannel(
            CHANNEL_ID_MESSAGES,
            CHANNEL_NAME_MESSAGES,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "New message notifications"
            enableVibration(true)
        }

        val systemChannel = NotificationChannel(
            CHANNEL_ID_SYSTEM,
            CHANNEL_NAME_SYSTEM,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "System notifications (key package refresh, etc.)"
        }

        manager.createNotificationChannel(messagesChannel)
        manager.createNotificationChannel(systemChannel)
    }

    fun showMessageNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        conversationId: String? = null,
        isBsky: Boolean = false,
        messageId: String? = null,
        allowMessageActions: Boolean = true,
        recipientAccount: String? = null,
    ) {
        if (!canPostNotifications(context)) {
            Log.i(TAG, "Skipping message notification because notifications are disabled or not permitted")
            return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            recipientAccount?.let { putExtra(EncryptedRequestPush.ACCOUNT_EXTRA, it) }
            if (conversationId != null) {
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_IS_BSKY, isBsky)
            }
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID_MESSAGES)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(REDACTED_MESSAGE_TITLE)
            .setContentText(REDACTED_MESSAGE_BODY)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val userPerson = androidx.core.app.Person.Builder()
            .setName("You")
            .setKey("user_self")
            .build()

        val senderPerson = androidx.core.app.Person.Builder()
            .setName(title)
            .setKey(title)
            .build()

        val messagingStyle = NotificationCompat.MessagingStyle(userPerson)
            .setConversationTitle(title)
            .setGroupConversation(false)
            .addMessage(body, System.currentTimeMillis(), senderPerson)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_MESSAGES)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(messagingStyle)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (conversationId != null) {
            builder.addExtras(android.os.Bundle().apply {
                putString(EXTRA_CONVERSATION_ID, conversationId)
                recipientAccount?.let { putString(EncryptedRequestPush.ACCOUNT_EXTRA, it) }
            })
        }

        if (conversationId != null && allowMessageActions) {
            // 1. Direct Reply action with RemoteInput
            val remoteInput = androidx.core.app.RemoteInput.Builder(KEY_TEXT_REPLY)
                .setLabel("Reply...")
                .build()

            val replyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = ACTION_DIRECT_REPLY
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_IS_BSKY, isBsky)
                if (messageId != null) {
                    putExtra(EXTRA_MESSAGE_ID, messageId)
                }
            }

            val replyPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            val replyAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "Reply",
                replyPendingIntent
            )
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(true)
                .build()

            // 2. Mark as Read action
            val markReadIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = ACTION_MARK_AS_READ
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_IS_BSKY, isBsky)
                if (messageId != null) {
                    putExtra(EXTRA_MESSAGE_ID, messageId)
                }
            }

            val markReadPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId + 100_000,
                markReadIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val markReadAction = NotificationCompat.Action.Builder(
                android.R.drawable.checkbox_on_background,
                "Mark as Read",
                markReadPendingIntent
            )
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .build()

            builder.addAction(replyAction)
            builder.addAction(markReadAction)
        }

        val notification = builder.build()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(notificationId, notification)
    }

    fun showSystemNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String
    ) {
        if (!canPostNotifications(context)) {
            Log.i(TAG, "Skipping system notification because notifications are disabled or not permitted")
            return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_SYSTEM)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(notificationId, notification)
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return false
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }

        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
