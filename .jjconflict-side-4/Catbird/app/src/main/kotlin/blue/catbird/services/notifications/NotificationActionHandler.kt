package blue.catbird.services.notifications

import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.mls.MLSMessageProcessor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Core handler for notification actions (Mark as Read, Direct Reply).
 */
@Singleton
class NotificationActionHandler @Inject constructor(
    private val sessionManager: SessionManager,
    private val databaseProvider: DatabaseProvider,
    private val mlsMessageProcessor: MLSMessageProcessor,
    private val blueskyConversationRepository: BlueskyConversationRepository,
    private val currentConvoTracker: CurrentConvoTracker,
    private val directRequests: blue.catbird.mls.DirectRequestRepository,
    @blue.catbird.di.ApplicationScope private val applicationScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) {
    var coroutineDispatcher: CoroutineDispatcher = Dispatchers.IO

    fun isCurrentConvo(convoId: String): Boolean =
        currentConvoTracker.current.value == convoId

    fun handleAction(
        context: Context,
        intent: Intent?,
        onFinish: (() -> Unit)? = null
    ) {
        if (intent == null) {
            onFinish?.invoke()
            return
        }
        val action = intent.action
        if (action == null) {
            onFinish?.invoke()
            return
        }

        val conversationId = intent.getStringExtra(NotificationHelper.EXTRA_CONVERSATION_ID)
            ?: intent.getStringExtra("convo_id")
        val notificationId = intent.getIntExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, -1)
        val isBsky = intent.getBooleanExtra(NotificationHelper.EXTRA_IS_BSKY, false)
        val messageId = intent.getStringExtra(NotificationHelper.EXTRA_MESSAGE_ID)

        if (conversationId.isNullOrBlank()) {
            Timber.w("NotificationActionHandler: missing conversationId for action $action")
            onFinish?.invoke()
            return
        }

        applicationScope.launch(coroutineDispatcher) {
            try {
                val userDid = sessionManager.getGatewaySession()?.did ?: sessionManager.getSession()?.did
                if (userDid.isNullOrBlank()) {
                    Timber.w("NotificationActionHandler: cannot handle $action without active session")
                    return@launch
                }

                if (!isBsky) {
                    val retained = directRequests.hydrate().firstOrNull { it.conversationId == conversationId }
                    val allowed = if (retained != null) {
                        val current = directRequests.refresh(conversationId)
                        if (action == NotificationHelper.ACTION_MARK_AS_READ) current.capabilities.canEmitReceipts
                        else current.capabilities.canSend
                    } else directRequests.ordinarySendAllowed(conversationId)
                    if (!allowed || directRequests.owner() != userDid) return@launch
                }

                when (action) {
                    NotificationHelper.ACTION_MARK_AS_READ -> {
                        handleMarkAsRead(userDid, conversationId, isBsky, messageId)
                        if (notificationId != -1) {
                            NotificationManagerCompat.from(context).cancel(notificationId)
                        }
                    }

                    NotificationHelper.ACTION_DIRECT_REPLY -> {
                        val results = RemoteInput.getResultsFromIntent(intent)
                        val replyText = results?.getCharSequence(NotificationHelper.KEY_TEXT_REPLY)?.toString()
                        if (!replyText.isNullOrBlank()) {
                            handleDirectReply(conversationId, replyText, isBsky)
                            if (notificationId != -1) {
                                NotificationManagerCompat.from(context).cancel(notificationId)
                            }
                        } else {
                            Timber.w("NotificationActionHandler: empty reply text for direct reply")
                        }
                    }

                    else -> {
                        Timber.w("NotificationActionHandler: unhandled action $action")
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "NotificationActionHandler: failed executing action $action")
            } finally {
                onFinish?.invoke()
            }
        }
    }

    private suspend fun handleMarkAsRead(
        userDid: String,
        conversationId: String,
        isBsky: Boolean,
        messageId: String?
    ) {
        if (isBsky) {
            blueskyConversationRepository.updateRead(conversationId, messageId)
        } else {
            val db = databaseProvider.getDatabase(userDid)
            db.messageDao().markAllAsRead(conversationId)
        }
    }

    private suspend fun handleDirectReply(
        conversationId: String,
        text: String,
        isBsky: Boolean
    ) {
        if (isBsky) {
            blueskyConversationRepository.sendMessage(convoId = conversationId, text = text)
        } else {
            mlsMessageProcessor.sendMessage(conversationId = conversationId, text = text)
        }
    }
}
