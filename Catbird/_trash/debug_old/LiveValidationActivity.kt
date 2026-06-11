package blue.catbird.debug

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.services.mls.MLSAPIClient
import blue.catbird.services.mls.MLSClient
import blue.catbird.services.mls.MLSSyncEngine
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@AndroidEntryPoint
class LiveValidationActivity : ComponentActivity() {

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var messagingRepository: MessagingRepository

    @Inject
    lateinit var atProtoClient: ATProtoClient

    @Inject
    lateinit var profileRepository: ProfileRepository

    @Inject
    lateinit var mlsClient: MLSClient

    @Inject
    lateinit var mlsApiClient: MLSAPIClient

    @Inject
    lateinit var syncEngine: MLSSyncEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        lifecycleScope.launch {
            val result = runCatching { executeValidation(intent) }
                .getOrElse { error ->
                    Log.e(TAG, "Live validation failed", error)
                    failureResult(
                        action = intent.getStringExtra(EXTRA_ACTION) ?: "unknown",
                        message = error.message ?: "Unknown failure"
                    ).apply {
                        put("exceptionType", error.javaClass.name)
                    }
                }

            writeResult(result)
            finish()
        }
    }

    private suspend fun executeValidation(intent: Intent): JSONObject {
        val action = intent.getStringExtra(EXTRA_ACTION)
            ?: return failureResult("unknown", "Missing action extra")

        val session = sessionManager.getGatewaySession()
            ?: return failureResult(action, "No gateway session stored on device")

        val callbackUrl = "https://catbird.blue/oauth/callback#session_id=${session.gatewaySessionId}"
        val authCallbackError = runCatching { authRepository.completeGatewayLogin(callbackUrl) }
            .exceptionOrNull()

        if (authRepository.authState.value !is AuthState.Authenticated) {
            atProtoClient.restoreGatewaySession(
                sessionId = session.gatewaySessionId,
                did = session.did,
                handle = session.handle
            )
        }
        mlsClient.configure(mlsApiClient, atProtoClient)

        val result = when (action) {
            ACTION_SEND -> validateSend(
                userDid = session.did,
                text = intent.getStringExtra(EXTRA_TEXT)
                    ?: "live-send-${System.currentTimeMillis()}",
                conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID),
                conversationTitle = intent.getStringExtra(EXTRA_CONVERSATION_TITLE)
            )
            ACTION_SEARCH_CREATE -> validateSearchAndCreate(
                userDid = session.did,
                query = intent.getStringExtra(EXTRA_QUERY) ?: "catbirdbot",
                title = intent.getStringExtra(EXTRA_TITLE)
                    ?: "Live Validation ${System.currentTimeMillis()}"
            )
            ACTION_CREATE_EXISTING_MEMBER -> validateCreateFromExistingMember(
                userDid = session.did,
                title = intent.getStringExtra(EXTRA_TITLE)
                    ?: "Live Validation ${System.currentTimeMillis()}"
            )
            ACTION_REJOIN -> validateExternalCommitRejoin(
                userDid = session.did,
                conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID),
                conversationTitle = intent.getStringExtra(EXTRA_CONVERSATION_TITLE)
            )
            else -> failureResult(action, "Unknown action: $action")
        }

        result.put("authState", authRepository.authState.value.javaClass.simpleName)
        result.put("authCallbackError", authCallbackError?.message ?: JSONObject.NULL)
        result.put("userDid", session.did)
        return result
    }

    private suspend fun validateSend(
        userDid: String,
        text: String,
        conversationId: String?,
        conversationTitle: String?
    ): JSONObject {
        val database = DatabaseProvider(this).getDatabase(userDid)
        val allConversations = database.conversationDao().getAllConversationsList(userDid)
        val conversations = selectConversationsForSend(
            conversations = allConversations,
            conversationId = conversationId,
            conversationTitle = conversationTitle
        )
        if (conversations.isEmpty()) {
            val error = if (conversationId != null || conversationTitle != null) {
                "Requested conversation not found for send probe"
            } else {
                "No healthy conversation available"
            }
            return failureResult(ACTION_SEND, error).apply {
                put("requestedConversationId", conversationId ?: JSONObject.NULL)
                put("requestedConversationTitle", conversationTitle ?: JSONObject.NULL)
            }
        }

        val attempts = JSONArray()
        for (conversation in conversations) {
            if (!conversation.isActive || conversation.needsRejoin) {
                attempts.put(
                    JSONObject().apply {
                        put("conversationId", conversation.conversationID)
                        put("conversationTitle", conversation.title ?: JSONObject.NULL)
                        put(
                            "error",
                            if (!conversation.isActive) {
                                "Selected conversation is inactive"
                            } else {
                                "Selected conversation still requires rejoin"
                            }
                        )
                        put("needsRejoin", conversation.needsRejoin)
                        put("isActive", conversation.isActive)
                    }
                )
                continue
            }

            val sendResult = messagingRepository.sendMessage(
                userDID = userDid,
                conversationId = conversation.conversationID,
                text = text
            )

            if (sendResult.isFailure) {
                attempts.put(
                    JSONObject().apply {
                        put("conversationId", conversation.conversationID)
                        put("conversationTitle", conversation.title ?: JSONObject.NULL)
                        put("error", sendResult.exceptionOrNull()?.message ?: "sendMessage failed")
                    }
                )
                continue
            }

            val latest = waitForLatestMessage(
                userDid = userDid,
                conversationId = conversation.conversationID,
                expectedPlaintext = text,
                timeoutMs = 30_000
            )
            if (latest == null) {
                attempts.put(
                    JSONObject().apply {
                        put("conversationId", conversation.conversationID)
                        put("conversationTitle", conversation.title ?: JSONObject.NULL)
                        put("error", "Sent message did not persist in Room")
                    }
                )
                continue
            }

            return successResult(ACTION_SEND).apply {
                put("conversationId", conversation.conversationID)
                put("conversationTitle", conversation.title ?: JSONObject.NULL)
                put("requestedConversationId", conversationId ?: JSONObject.NULL)
                put("requestedConversationTitle", conversationTitle ?: JSONObject.NULL)
                put("messageId", latest.messageID)
                put("plaintext", latest.plaintext)
                put("sequenceNumber", latest.sequenceNumber)
                put("epoch", latest.epoch)
                put("isSent", latest.isSent)
                put("isDelivered", latest.isDelivered)
                put("attempts", attempts)
            }
        }

        return failureResult(ACTION_SEND, "sendMessage failed for all healthy conversations")
            .apply {
                put("message", text)
                put("requestedConversationId", conversationId ?: JSONObject.NULL)
                put("requestedConversationTitle", conversationTitle ?: JSONObject.NULL)
                put("attempts", attempts)
                put(
                    "candidateConversationIds",
                    JSONArray(conversations.map { it.conversationID })
                )
                put(
                    "candidateConversationTitles",
                    JSONArray(conversations.map { it.title ?: JSONObject.NULL })
                )
            }
    }

    private suspend fun validateSearchAndCreate(
        userDid: String,
        query: String,
        title: String
    ): JSONObject {
        val database = DatabaseProvider(this).getDatabase(userDid)
        val existingConversationIds = database.conversationDao()
            .getAllConversationsList(userDid)
            .map { it.conversationID }
            .toSet()

        val actors = profileRepository.searchProfiles(
            query = query,
            limit = 20
        )
        val actor = actors
            .firstOrNull { it.did != userDid }
            ?: return failureResult(ACTION_SEARCH_CREATE, "Search returned no selectable users")
                .apply {
                    put("query", query)
                    put("rawResultCount", actors.size)
                    put(
                        "handles",
                        JSONArray(
                            actors.map { actorView -> actorView.handle }
                        )
                    )
                }

        val createResult = messagingRepository.createConversation(
            myDid = userDid,
            memberDIDs = listOf(actor.did),
            title = title
        )

        if (createResult.isFailure) {
            return failureResult(
                ACTION_SEARCH_CREATE,
                createResult.exceptionOrNull()?.message ?: "createConversation failed"
            ).apply {
                put("query", query)
                put("selectedDid", actor.did)
                put("selectedHandle", actor.handle)
                put("title", title)
            }
        }

        val created = waitForCreatedConversation(
            userDid = userDid,
            existingConversationIds = existingConversationIds,
            title = title,
            timeoutMs = 30_000
        ) ?: return failureResult(ACTION_SEARCH_CREATE, "Created conversation did not persist in Room")
            .apply {
                put("query", query)
                put("selectedDid", actor.did)
                put("selectedHandle", actor.handle)
                put("title", title)
            }

        return successResult(ACTION_SEARCH_CREATE).apply {
            put("query", query)
            put("selectedDid", actor.did)
            put("selectedHandle", actor.handle)
            put("title", created.title)
            put("conversationId", created.conversationID)
            put("needsRejoin", created.needsRejoin)
        }
    }

    private suspend fun validateCreateFromExistingMember(
        userDid: String,
        title: String
    ): JSONObject {
        val database = DatabaseProvider(this).getDatabase(userDid)
        val conversations = database.conversationDao().getAllConversationsList(userDid)
        val sourceConversation = conversations.firstOrNull { it.title == "Cat" }
            ?: conversations.firstOrNull()
            ?: return failureResult(ACTION_CREATE_EXISTING_MEMBER, "No conversations available")

        val member = database.memberDao()
            .getActiveMembersList(sourceConversation.conversationID)
            .firstOrNull { it.did != userDid }
            ?: return failureResult(
                ACTION_CREATE_EXISTING_MEMBER,
                "No other active member found in ${sourceConversation.title ?: sourceConversation.conversationID}"
            ).apply {
                put("sourceConversationId", sourceConversation.conversationID)
                put("sourceConversationTitle", sourceConversation.title)
            }

        val existingConversationIds = conversations.map { it.conversationID }.toSet()
        val createResult = messagingRepository.createConversation(
            myDid = userDid,
            memberDIDs = listOf(member.did),
            title = title
        )

        if (createResult.isFailure) {
            return failureResult(
                ACTION_CREATE_EXISTING_MEMBER,
                createResult.exceptionOrNull()?.message ?: "createConversation failed"
            ).apply {
                put("sourceConversationId", sourceConversation.conversationID)
                put("sourceConversationTitle", sourceConversation.title)
                put("selectedDid", member.did)
                put("selectedHandle", member.handle)
                put("title", title)
            }
        }

        val created = waitForCreatedConversation(
            userDid = userDid,
            existingConversationIds = existingConversationIds,
            title = title,
            timeoutMs = 30_000
        ) ?: return failureResult(
            ACTION_CREATE_EXISTING_MEMBER,
            "Created conversation did not persist in Room"
        ).apply {
            put("sourceConversationId", sourceConversation.conversationID)
            put("sourceConversationTitle", sourceConversation.title)
            put("selectedDid", member.did)
            put("selectedHandle", member.handle)
            put("title", title)
        }

        return successResult(ACTION_CREATE_EXISTING_MEMBER).apply {
            put("sourceConversationId", sourceConversation.conversationID)
            put("sourceConversationTitle", sourceConversation.title)
            put("selectedDid", member.did)
            put("selectedHandle", member.handle)
            put("title", created.title)
            put("conversationId", created.conversationID)
            put("needsRejoin", created.needsRejoin)
        }
    }

    private suspend fun validateExternalCommitRejoin(
        userDid: String,
        conversationId: String?,
        conversationTitle: String?
    ): JSONObject {
        val database = DatabaseProvider(this).getDatabase(userDid)
        val conversationDao = database.conversationDao()
        val conversations = conversationDao.getAllConversationsList(userDid)
        val conversation = selectConversationForRejoin(
            conversations = conversations,
            conversationId = conversationId,
            conversationTitle = conversationTitle
        ) ?: return failureResult(ACTION_REJOIN, "No conversation available for rejoin probe")

        val result = successResult(ACTION_REJOIN).apply {
            put("conversationId", conversation.conversationID)
            put("conversationTitle", conversation.title ?: JSONObject.NULL)
            put("requestedConversationId", conversationId ?: JSONObject.NULL)
            put("requestedConversationTitle", conversationTitle ?: JSONObject.NULL)
            put("needsRejoinBefore", conversation.needsRejoin)
            put("isActiveBefore", conversation.isActive)
            put("epochBefore", conversation.epoch)
        }

        val initialGroupState = runCatching { mlsApiClient.getGroupInfo(conversation.conversationID) }
        initialGroupState.onSuccess { groupState ->
            result.put("initialGroupInfoBytes", groupState.groupInfo.size)
            result.put("initialGroupInfoEpoch", groupState.epoch ?: JSONObject.NULL)
            result.put("initialGroupInfoExpiresAt", groupState.expiresAt ?: JSONObject.NULL)
        }.onFailure { error ->
            result.put("initialGroupInfoError", error.message ?: error.javaClass.name)
        }

        val groupStateReady = if (initialGroupState.isSuccess) {
            true
        } else {
            val refreshResult = runCatching { mlsApiClient.refreshGroupInfo(conversation.conversationID) }
            refreshResult.onSuccess { refreshed ->
                result.put("refreshGroupInfoSuccess", refreshed)
            }.onFailure { error ->
                result.put("refreshGroupInfoError", error.message ?: error.javaClass.name)
            }

            val refreshedGroupState = runCatching { mlsApiClient.getGroupInfo(conversation.conversationID) }
            refreshedGroupState.onSuccess { groupState ->
                result.put("refetchedGroupInfoBytes", groupState.groupInfo.size)
                result.put("refetchedGroupInfoEpoch", groupState.epoch ?: JSONObject.NULL)
                result.put("refetchedGroupInfoExpiresAt", groupState.expiresAt ?: JSONObject.NULL)
            }.onFailure { error ->
                result.put("refetchedGroupInfoError", error.message ?: error.javaClass.name)
            }
            refreshedGroupState.isSuccess
        }

        result.put("groupInfoProbeReady", groupStateReady)
        if (!groupStateReady) {
            result.put(
                "groupInfoProbeWarning",
                "GroupInfo unavailable after immediate refresh probe; continuing so MLSClient retry/backoff can attempt recovery"
            )
        }

        val joinResult = runCatching {
            syncEngine.rejoinConversationByExternalCommit(
                conversationId = conversation.conversationID,
                existingGroupId = conversation.groupId
            )
        }

        joinResult.onSuccess { mergedEpoch ->
            val updated = conversationDao.getConversation(conversation.conversationID)
            result.put("mergedEpoch", mergedEpoch)
            result.put("needsRejoinAfter", updated?.needsRejoin ?: JSONObject.NULL)
            result.put("isActiveAfter", updated?.isActive ?: JSONObject.NULL)
            result.put("epochAfter", updated?.epoch ?: JSONObject.NULL)
        }.onFailure { error ->
            result.put("success", false)
            result.put("error", error.message ?: "joinByExternalCommit failed")
            result.put("joinExceptionType", error.javaClass.name)
        }

        return result
    }

    private suspend fun waitForLatestMessage(
        userDid: String,
        conversationId: String,
        expectedPlaintext: String,
        timeoutMs: Long
    ): MessageEntity? {
        val messageDao = DatabaseProvider(this).getDatabase(userDid).messageDao()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val latest = messageDao.getLatestMessage(conversationId)
            if (latest?.plaintext == expectedPlaintext) {
                return latest
            }
            delay(500)
        }
        return null
    }

    private suspend fun waitForCreatedConversation(
        userDid: String,
        existingConversationIds: Set<String>,
        title: String,
        timeoutMs: Long
    ): ConversationEntity? {
        val conversationDao = DatabaseProvider(this).getDatabase(userDid).conversationDao()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val created = conversationDao.getAllConversationsList(userDid)
                .firstOrNull { it.conversationID !in existingConversationIds && it.title == title }
            if (created != null) {
                return created
            }
            delay(500)
        }
        return null
    }

    private fun selectConversationForRejoin(
        conversations: List<ConversationEntity>,
        conversationId: String?,
        conversationTitle: String?
    ): ConversationEntity? {
        return conversationId?.let { requestedId ->
            conversations.firstOrNull { it.conversationID == requestedId }
        } ?: conversationTitle?.let { requestedTitle ->
            conversations.firstOrNull { it.title == requestedTitle }
        } ?: conversations.firstOrNull { it.needsRejoin }
            ?: conversations.firstOrNull { it.title == "Cat" }
            ?: conversations.firstOrNull()
    }

    private fun selectConversationsForSend(
        conversations: List<ConversationEntity>,
        conversationId: String?,
        conversationTitle: String?
    ): List<ConversationEntity> {
        return when {
            conversationId != null -> conversations.filter { it.conversationID == conversationId }
            conversationTitle != null -> conversations.filter { it.title == conversationTitle }
            else -> conversations.filter { it.isActive && !it.needsRejoin }
        }
    }

    private fun successResult(action: String): JSONObject =
        baseResult(action).put("success", true)

    private fun failureResult(action: String, message: String): JSONObject =
        baseResult(action)
            .put("success", false)
            .put("error", message)

    private fun baseResult(action: String): JSONObject =
        JSONObject()
            .put("action", action)
            .put("timestampMs", System.currentTimeMillis())

    private fun writeResult(result: JSONObject) {
        val output = File(filesDir, RESULT_FILE_NAME)
        output.writeText(result.toString(2))
        Log.i(TAG, "Wrote live validation result to ${output.absolutePath}")
    }

    companion object {
        private const val TAG = "LiveValidationActivity"

        const val ACTION_SEND = "send"
        const val ACTION_SEARCH_CREATE = "search_create"
        const val ACTION_CREATE_EXISTING_MEMBER = "create_existing_member"
        const val ACTION_REJOIN = "rejoin"

        const val EXTRA_ACTION = "action"
        const val EXTRA_TEXT = "text"
        const val EXTRA_QUERY = "query"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        const val EXTRA_CONVERSATION_TITLE = "conversation_title"

        const val RESULT_FILE_NAME = "live-validation-result.json"
    }
}
