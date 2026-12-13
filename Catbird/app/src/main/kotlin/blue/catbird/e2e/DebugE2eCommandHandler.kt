package blue.catbird.e2e

import android.content.Context
import android.net.Uri
import blue.catbird.BuildConfig
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.InviteLinkModeDto
import blue.catbird.mls.MlsSdkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * `DEBUG`-only deep-link receiver for `blue.catbird://e2e/<command>?...` used by automated
 * cross-platform MLS / Labyrinth / Invite-Link E2E interop harnesses.
 *
 * Completely inert when [BuildConfig.DEBUG] is false.
 */
@Singleton
class DebugE2eCommandHandler
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val authRepository: AuthRepository,
        private val gatewaySessionStore: AndroidGatewaySessionStore,
        private val mlsSdkManager: MlsSdkManager,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        @param:ApplicationScope private val appScope: CoroutineScope,
    ) {
        fun handle(uri: Uri) {
            if (!BuildConfig.DEBUG) return
            val command =
                uri.pathSegments
                    .firstOrNull()
                    ?.trim()
                    ?.lowercase()
                    .orEmpty()
            if (command.isEmpty()) return
            appScope.launch(ioDispatcher) {
                val payload =
                    runCatching {
                        dispatchCommand(command, uri)
                    }.fold(
                        onSuccess = { data -> buildEnvelope(command = command, success = true, data = data, error = null) },
                        onFailure = { err ->
                            buildEnvelope(
                                command = command,
                                success = false,
                                data = null,
                                error = err.message ?: err::class.simpleName ?: "Unknown E2E error",
                            )
                        },
                    )
                emitResult(payload)
            }
        }

        private suspend fun dispatchCommand(
            command: String,
            uri: Uri,
        ): JsonObject =
            when (command) {
                "dump-state" -> executeDumpState()
                "login" -> executeLogin(uri)
                "enroll" -> executeEnroll()
                "start-direct-chat", "create-group" -> executeCreateConversation(command, uri)
                "accept-conversation" -> executeAcceptConversation(uri)
                "send-message" -> executeSendMessage(uri)
                "get-messages", "sync", "create-invite-link", "redeem-invite-link", "labyrinth-restore" ->
                    DebugE2eExtendedOps.execute(command, uri, authRepository, mlsSdkManager)
                else -> error("Unsupported E2E command: $command")
            }

        private fun executeDumpState(): JsonObject {
            val activeDid = (authRepository.authState.value as? AuthState.Authenticated)?.did
            val spaces = mlsSdkManager.spacesStatusFlow.value
            val backup = mlsSdkManager.labyrinthStatusFlow.value
            return buildJsonObject {
                put("authenticated", activeDid != null)
                activeDid?.let { put("did", it) }
                put("mlsEnabled", mlsSdkManager.isMlsChatEnabled())
                put("spacesEligible", spaces.eligible)
                put("clientOpen", mlsSdkManager.clientOrNull() != null)
                mlsSdkManager.peekCurrentDeviceId()?.let { put("deviceId", it) }
                put("backupEnabled", backup.backupEnabled)
                put("conversationCount", mlsSdkManager.conversationsFlow.value.size)
            }
        }

        private suspend fun executeLogin(uri: Uri): JsonObject {
            val did = uri.param("did", "accountDid")
            val sessionId = uri.param("sessionId", "session_id", "token")
            val callbackUrl = uri.param("callbackUrl", "callback_url")
            val identifier = uri.param("identifier", "handle")
            return when {
                !did.isNullOrBlank() && !sessionId.isNullOrBlank() -> {
                    gatewaySessionStore.saveSession(did, sessionId)
                    gatewaySessionStore.setCurrentDid(did)
                    authRepository.restoreSession()
                    val authedDid = (authRepository.authState.value as? AuthState.Authenticated)?.did
                    check(authedDid != null) { "Session restore did not authenticate $did" }
                    buildJsonObject { put("did", authedDid) }
                }
                !callbackUrl.isNullOrBlank() -> {
                    authRepository.completeGatewayLogin(callbackUrl)
                    val authedDid = checkNotNull((authRepository.authState.value as? AuthState.Authenticated)?.did)
                    buildJsonObject { put("did", authedDid) }
                }
                !identifier.isNullOrBlank() -> {
                    val authUrl = authRepository.beginGatewayLogin(identifier)
                    buildJsonObject { put("authUrl", authUrl) }
                }
                else -> error("login requires (did + sessionId), callbackUrl, or identifier")
            }
        }

        private suspend fun executeEnroll(): JsonObject {
            val did =
                (authRepository.authState.value as? AuthState.Authenticated)?.did
                    ?: error("Must be signed in before enroll")
            mlsSdkManager.setMlsChatEnabled(true)
            authRepository.refreshMLSEligibility(did)
            check(mlsSdkManager.clientOrNull() != null) {
                mlsSdkManager.spacesStatusFlow.value.userMessage
            }
            return buildJsonObject {
                put("did", did)
                mlsSdkManager.peekCurrentDeviceId()?.let { put("deviceId", it) }
                put("eligible", mlsSdkManager.spacesStatusFlow.value.eligible)
            }
        }

        private fun executeCreateConversation(
            command: String,
            uri: Uri,
        ): JsonObject {
            val rawMembers =
                if (command == "start-direct-chat") {
                    uri.param("targetDid", "targetDID", "did").orEmpty()
                } else {
                    uri.param("memberDids", "memberDIDs", "members", "dids").orEmpty()
                }
            val dids = rawMembers.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            require(dids.isNotEmpty()) { "$command requires targetDid/memberDids" }
            val title = uri.param("title", "name")
            val convo = mlsSdkManager.createConversation(memberDids = dids, title = title)
            return buildJsonObject {
                put("conversationId", convo.conversationID)
                convo.title?.let { put("title", it) }
            }
        }

        private fun executeAcceptConversation(uri: Uri): JsonObject {
            val convoId = requireNotNull(uri.param("convoId", "conversationId", "requestId")) { "convoId required" }
            mlsSdkManager.acceptInvitationByConvoOrRequestId(convoId)
            return buildJsonObject { put("conversationId", convoId) }
        }

        private fun executeSendMessage(uri: Uri): JsonObject {
            val convoId = requireNotNull(uri.param("convoId", "conversationId")) { "convoId required" }
            val text = requireNotNull(uri.param("text", "message")) { "text required" }
            val msg = mlsSdkManager.sendTextMessage(conversationId = convoId, text = text)
            return buildJsonObject {
                put("conversationId", convoId)
                put("messageId", msg.messageID)
            }
        }

        private fun buildEnvelope(
            command: String,
            success: Boolean,
            data: JsonObject?,
            error: String?,
        ): String =
            buildJsonObject {
                put("command", command)
                put("status", if (success) "ok" else "error")
                put("success", success)
                if (data != null) put("data", data)
                if (error != null) put("error", error)
                put("timestampMs", System.currentTimeMillis())
            }.toString()

        private fun emitResult(jsonLine: String) {
            Timber.tag(LOG_TAG).i("E2E_RESULT %s", jsonLine)
            runCatching {
                val dir = File(context.filesDir, "e2e").apply { mkdirs() }
                File(dir, "last_result.json").writeText(jsonLine)
            }
        }

        companion object {
            const val LOG_TAG = "CatbirdE2E"
        }
    }

private object DebugE2eExtendedOps {
    fun execute(
        command: String,
        uri: Uri,
        authRepository: AuthRepository,
        mlsSdkManager: MlsSdkManager,
    ): JsonObject =
        when (command) {
            "get-messages" -> getMessages(uri, mlsSdkManager)
            "sync" -> sync(mlsSdkManager)
            "create-invite-link" -> createInviteLink(uri, mlsSdkManager)
            "redeem-invite-link" -> redeemInviteLink(uri, mlsSdkManager)
            "labyrinth-restore" -> labyrinthRestore(uri, authRepository, mlsSdkManager)
            else -> error("Unsupported extended E2E command: $command")
        }

    private fun getMessages(
        uri: Uri,
        mlsSdkManager: MlsSdkManager,
    ): JsonObject {
        val convoId = requireNotNull(uri.param("convoId", "conversationId")) { "convoId required" }
        val limit = uri.param("limit")?.toIntOrNull()?.coerceIn(1, 200) ?: 50
        val messages = mlsSdkManager.getMessagesSnapshot(convoId).takeLast(limit)
        return buildJsonObject {
            put("conversationId", convoId)
            put("count", messages.size)
            put(
                "messages",
                buildJsonArray {
                    messages.forEach { m ->
                        add(
                            buildJsonObject {
                                put("messageId", m.messageID)
                                put("senderDid", m.senderDID)
                                put("text", m.plaintext)
                            },
                        )
                    }
                },
            )
        }
    }

    private fun sync(mlsSdkManager: MlsSdkManager): JsonObject {
        val processed = mlsSdkManager.sync(refreshState = true)
        return buildJsonObject {
            put("processedEvents", processed.toLong())
            put("conversationCount", mlsSdkManager.conversationsFlow.value.size)
        }
    }

    private fun createInviteLink(
        uri: Uri,
        mlsSdkManager: MlsSdkManager,
    ): JsonObject {
        val convoId = requireNotNull(uri.param("convoId", "conversationId")) { "convoId required" }
        val modeRaw = uri.param("mode")?.lowercase()
        val mode =
            if (modeRaw == "approvalrequired" || modeRaw == "approval_required") {
                InviteLinkModeDto.APPROVAL_REQUIRED
            } else {
                InviteLinkModeDto.OPEN
            }
        val created = mlsSdkManager.createInviteLink(conversationId = convoId, mode = mode)
        return buildJsonObject {
            put("inviteLinkId", created.inviteLinkId)
            put("conversationId", created.conversationId)
            created.inviteUrl?.let { put("inviteUrl", it) }
        }
    }

    private fun redeemInviteLink(
        uri: Uri,
        mlsSdkManager: MlsSdkManager,
    ): JsonObject {
        val rawUrl = requireNotNull(uri.param("url", "inviteUrl", "fragment")) { "url required" }
        val result = mlsSdkManager.joinViaInviteLink(rawUrl)
        return buildJsonObject {
            put("conversationId", result.conversationId)
            put("inviteLinkId", result.inviteLinkId)
            put("outcome", result.outcome.name)
        }
    }

    private fun labyrinthRestore(
        uri: Uri,
        authRepository: AuthRepository,
        mlsSdkManager: MlsSdkManager,
    ): JsonObject {
        val did =
            (authRepository.authState.value as? AuthState.Authenticated)?.did
                ?: error("Must be signed in before labyrinth-restore")
        val code = requireNotNull(uri.param("code", "recoveryCode")) { "code required" }
        mlsSdkManager.restoreWithRecoveryCode(code.trim(), did)
        return buildJsonObject {
            put("did", did)
            put("restored", true)
            put("conversationCount", mlsSdkManager.conversationsFlow.value.size)
        }
    }
}

private fun Uri.param(vararg names: String): String? =
    names.firstNotNullOfOrNull { key -> getQueryParameter(key)?.takeIf { it.isNotBlank() } }
