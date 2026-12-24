package blue.catbird.data.repository

import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyEmbedMediaThumbnail
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyMessageEmbed
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyReaction
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.ChatLogPage
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.MessagePage
import blue.catbird.domain.model.UnreadCounts
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.*
import blue.catbird.services.posting.FacetDetector
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for Bluesky native DMs (chat.bsky.convo.* namespace).
 *
 * All methods are safe to call from any dispatcher; IO work is dispatched
 * internally.
 */
interface BlueskyConversationRepository {
    suspend fun listConversations(
        cursor: String? = null,
        status: String? = null,
        readState: String? = null,
    ): Result<ConvoPage>

    suspend fun listConvoRequests(cursor: String? = null): Result<ConvoPage>

    suspend fun acceptConversation(convoId: String): Result<String?>

    suspend fun getConvoAvailability(memberDids: List<String>): Result<ConvoAvailability>

    suspend fun addReaction(
        convoId: String,
        messageId: String,
        value: String,
    ): Result<BlueskyMessage>

    suspend fun removeReaction(
        convoId: String,
        messageId: String,
        value: String,
    ): Result<BlueskyMessage>

    suspend fun getUnreadCounts(): Result<UnreadCounts>

    suspend fun updateAllRead(status: String): Result<Unit>

    suspend fun getLog(cursor: String?): Result<ChatLogPage>

    suspend fun getConversation(convoId: String): Result<BlueskyConvo>

    suspend fun getMessages(
        convoId: String,
        cursor: String? = null,
    ): Result<MessagePage>

    suspend fun sendMessage(
        convoId: String,
        text: String,
        replyToMessageId: String? = null,
        embed: BlueskyEmbedInput? = null,
    ): Result<BlueskyMessage>

    suspend fun sendMessage(
        convoId: String,
        text: String,
        replyToMessageId: String? = null,
        embed: BlueskyEmbedInput? = null,
        knownMentionDids: Map<String, String>,
    ): Result<BlueskyMessage> =
        sendMessage(
            convoId = convoId,
            text = text,
            replyToMessageId = replyToMessageId,
            embed = embed,
        )

    suspend fun deleteMessage(
        convoId: String,
        messageId: String,
    ): Result<Unit>

    suspend fun leaveConversation(convoId: String): Result<Unit>

    suspend fun muteConversation(convoId: String): Result<Unit>

    suspend fun unmuteConversation(convoId: String): Result<Unit>

    suspend fun updateRead(
        convoId: String,
        messageId: String? = null,
    ): Result<BlueskyConvo>

    suspend fun getOrCreateConversation(memberDids: List<String>): Result<BlueskyConvo>

    suspend fun searchUsers(
        query: String,
        limit: Int = 10,
    ): Result<List<BlueskyProfile>>
}

/** Pure helper to check if a user can be messaged based on chat declaration and relationship. */
fun canBeMessaged(
    allowIncoming: String?,
    followedByViewer: Boolean,
): Boolean =
    when (allowIncoming) {
        "none" -> false
        "all" -> true
        "following", null -> followedByViewer
        else -> false
    }

@Singleton
class BlueskyConversationRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val ioDispatcher: CoroutineDispatcher,
        private val facetDetector: FacetDetector? = null,
    ) : BlueskyConversationRepository {
        companion object {
            private const val TAG = "BlueskyConvoRepo"
            private const val DEFAULT_CONVO_LIMIT = 25
            private const val DEFAULT_MSG_LIMIT = 50
        }

        private val currentUserDid: String?
            get() = atProtoClient.getDid()

        // ── Read operations ──────────────────────────────────────────────────

        override suspend fun listConversations(
            cursor: String?,
            status: String?,
            readState: String?,
        ): Result<ConvoPage> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.listConvos(
                            ChatBskyConvoListConvosParameters(
                                limit = DEFAULT_CONVO_LIMIT,
                                cursor = cursor,
                                status = status,
                                readState = readState,
                            ),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")

                    ConvoPage(
                        conversations = output.convos.map { it.toDomain() },
                        cursor = output.cursor,
                    )
                }
            }.onFailure { Timber.e(it, "$TAG: listConversations failed") }

        override suspend fun listConvoRequests(cursor: String?): Result<ConvoPage> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.listConvoRequests(
                            ChatBskyConvoListConvoRequestsParameters(
                                limit = DEFAULT_CONVO_LIMIT,
                                cursor = cursor,
                            ),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")

                    val convos =
                        output.requests.mapNotNull { req ->
                            when (req) {
                                is ChatBskyConvoListConvoRequestsOutputRequestsUnion.ConvoView -> req.value.toDomain()
                                is ChatBskyConvoListConvoRequestsOutputRequestsUnion.JoinRequestConvoView,
                                is ChatBskyConvoListConvoRequestsOutputRequestsUnion.Unexpected,
                                -> null
                            }
                        }
                    ConvoPage(
                        conversations = convos,
                        cursor = output.cursor,
                    )
                }
            }.onFailure { Timber.e(it, "$TAG: listConvoRequests failed") }

        override suspend fun acceptConversation(convoId: String): Result<String?> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.acceptConvo(
                            ChatBskyConvoAcceptConvoInput(convoId = convoId),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    output.rev
                }
            }.onFailure { Timber.e(it, "$TAG: acceptConversation($convoId) failed") }

        override suspend fun getConvoAvailability(memberDids: List<String>): Result<ConvoAvailability> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.getConvoAvailability(
                            ChatBskyConvoGetConvoAvailabilityParameters(
                                members = memberDids.map { DID.parse(it) },
                            ),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    ConvoAvailability(
                        canChat = output.canChat,
                        existingConvo = output.convo?.toDomain(),
                    )
                }
            }.onFailure { Timber.e(it, "$TAG: getConvoAvailability failed") }

        override suspend fun addReaction(
            convoId: String,
            messageId: String,
            value: String,
        ): Result<BlueskyMessage> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.addReaction(
                            ChatBskyConvoAddReactionInput(
                                convoId = convoId,
                                messageId = messageId,
                                value = value,
                            ),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    mapMessageView(output.message, currentUserDid)
                }
            }.onFailure { Timber.e(it, "$TAG: addReaction($convoId, $messageId, $value) failed") }

        override suspend fun removeReaction(
            convoId: String,
            messageId: String,
            value: String,
        ): Result<BlueskyMessage> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.removeReaction(
                            ChatBskyConvoRemoveReactionInput(
                                convoId = convoId,
                                messageId = messageId,
                                value = value,
                            ),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    mapMessageView(output.message, currentUserDid)
                }
            }.onFailure { Timber.e(it, "$TAG: removeReaction($convoId, $messageId, $value) failed") }

        override suspend fun getUnreadCounts(): Result<UnreadCounts> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.getUnreadCounts(
                            ChatBskyConvoGetUnreadCountsParameters(includeGroupChats = false),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    UnreadCounts(
                        accepted = output.unreadAcceptedConvos.toDisplayCount(),
                        requests = output.unreadRequestConvos.toDisplayCount(),
                    )
                }
            }.onFailure { Timber.e(it, "$TAG: getUnreadCounts failed") }

        override suspend fun updateAllRead(status: String): Result<Unit> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.updateAllRead(
                            ChatBskyConvoUpdateAllReadInput(status = status),
                        )
                    if (response.data == null && response.responseCode !in 200..299) {
                        throw IllegalStateException("Failed to updateAllRead (HTTP ${response.responseCode})")
                    }
                    Unit
                }
            }.onFailure { Timber.e(it, "$TAG: updateAllRead($status) failed") }

        override suspend fun getLog(cursor: String?): Result<ChatLogPage> =
            runCatching {
                withContext(ioDispatcher) {
                    val myDid = currentUserDid
                    val response =
                        atProtoClient.chat.bsky.convo.getLog(
                            ChatBskyConvoGetLogParameters(cursor = cursor),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")

                    val entries =
                        output.logs.map { logUnion ->
                            when (logUnion) {
                                is ChatBskyConvoGetLogOutputLogsUnion.LogCreateMessage -> {
                                    val msg =
                                        when (val m = logUnion.value.message) {
                                            is ChatBskyConvoDefsLogCreateMessageMessageUnion.MessageView -> mapMessageView(m.value, myDid)
                                            is ChatBskyConvoDefsLogCreateMessageMessageUnion.DeletedMessageView ->
                                                mapDeletedMessageView(
                                                    m.value,
                                                    myDid,
                                                )
                                            is ChatBskyConvoDefsLogCreateMessageMessageUnion.Unexpected ->
                                                BlueskyMessage(
                                                    id = "",
                                                    rev = logUnion.value.rev,
                                                    senderDid = "",
                                                    text = "",
                                                    sentAt = Date(),
                                                )
                                        }
                                    ChatLogEntry.MessageCreated(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                        message = msg,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogDeleteMessage -> {
                                    val messageId =
                                        when (val m = logUnion.value.message) {
                                            is ChatBskyConvoDefsLogDeleteMessageMessageUnion.MessageView -> m.value.id
                                            is ChatBskyConvoDefsLogDeleteMessageMessageUnion.DeletedMessageView -> m.value.id
                                            is ChatBskyConvoDefsLogDeleteMessageMessageUnion.Unexpected -> ""
                                        }
                                    ChatLogEntry.MessageDeleted(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                        messageId = messageId,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogAddReaction -> {
                                    val msg =
                                        when (val m = logUnion.value.message) {
                                            is ChatBskyConvoDefsLogAddReactionMessageUnion.MessageView -> mapMessageView(m.value, myDid)
                                            is ChatBskyConvoDefsLogAddReactionMessageUnion.DeletedMessageView ->
                                                mapDeletedMessageView(
                                                    m.value,
                                                    myDid,
                                                )
                                            is ChatBskyConvoDefsLogAddReactionMessageUnion.Unexpected ->
                                                BlueskyMessage(
                                                    id = "",
                                                    rev = logUnion.value.rev,
                                                    senderDid = "",
                                                    text = "",
                                                    sentAt = Date(),
                                                )
                                        }
                                    ChatLogEntry.ReactionChanged(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                        message = msg,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogRemoveReaction -> {
                                    val msg =
                                        when (val m = logUnion.value.message) {
                                            is ChatBskyConvoDefsLogRemoveReactionMessageUnion.MessageView -> mapMessageView(m.value, myDid)
                                            is ChatBskyConvoDefsLogRemoveReactionMessageUnion.DeletedMessageView ->
                                                mapDeletedMessageView(
                                                    m.value,
                                                    myDid,
                                                )
                                            is ChatBskyConvoDefsLogRemoveReactionMessageUnion.Unexpected ->
                                                BlueskyMessage(
                                                    id = "",
                                                    rev = logUnion.value.rev,
                                                    senderDid = "",
                                                    text = "",
                                                    sentAt = Date(),
                                                )
                                        }
                                    ChatLogEntry.ReactionChanged(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                        message = msg,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogReadConvo -> {
                                    ChatLogEntry.ConvoRead(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogAcceptConvo -> {
                                    ChatLogEntry.ConvoAccepted(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogLeaveConvo -> {
                                    ChatLogEntry.ConvoLeft(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogMuteConvo -> {
                                    ChatLogEntry.ConvoMuteChanged(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                        muted = true,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogUnmuteConvo -> {
                                    ChatLogEntry.ConvoMuteChanged(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                        muted = false,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogBeginConvo -> {
                                    ChatLogEntry.ConvoBegan(
                                        rev = logUnion.value.rev,
                                        convoId = logUnion.value.convoId,
                                    )
                                }

                                is ChatBskyConvoGetLogOutputLogsUnion.LogReadMessage,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogAddMember,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogRemoveMember,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogMemberJoin,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogMemberLeave,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogLockConvo,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogUnlockConvo,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogLockConvoPermanently,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogEditGroup,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogCreateJoinLink,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogEditJoinLink,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogEnableJoinLink,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogDisableJoinLink,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogIncomingJoinRequest,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogApproveJoinRequest,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogRejectJoinRequest,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogOutgoingJoinRequest,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogWithdrawIncomingJoinRequest,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogWithdrawOutgoingJoinRequest,
                                is ChatBskyConvoGetLogOutputLogsUnion.LogReadJoinRequests,
                                is ChatBskyConvoGetLogOutputLogsUnion.Unexpected,
                                -> {
                                    ChatLogEntry.Ignored(
                                        rev = "",
                                        convoId = "",
                                    )
                                }
                            }
                        }
                    ChatLogPage(entries = entries, cursor = output.cursor)
                }
            }.onFailure { Timber.e(it, "$TAG: getLog failed") }

        override suspend fun getConversation(convoId: String): Result<BlueskyConvo> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.getConvo(
                            ChatBskyConvoGetConvoParameters(convoId = convoId),
                        )
                    response.data?.convo?.toDomain()
                        ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                }
            }.onFailure { Timber.e(it, "$TAG: getConversation($convoId) failed") }

        override suspend fun getMessages(
            convoId: String,
            cursor: String?,
        ): Result<MessagePage> =
            runCatching {
                withContext(ioDispatcher) {
                    val myDid = currentUserDid
                    val response =
                        atProtoClient.chat.bsky.convo.getMessages(
                            ChatBskyConvoGetMessagesParameters(
                                convoId = convoId,
                                limit = DEFAULT_MSG_LIMIT,
                                cursor = cursor,
                            ),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")

                    MessagePage(
                        messages = output.messages.mapNotNull { it.toDomain(myDid) },
                        cursor = output.cursor,
                    )
                }
            }.onFailure { Timber.e(it, "$TAG: getMessages($convoId) failed") }

        // ── Write operations ─────────────────────────────────────────────────

        override suspend fun sendMessage(
            convoId: String,
            text: String,
            replyToMessageId: String?,
            embed: BlueskyEmbedInput?,
        ): Result<BlueskyMessage> = sendMessage(convoId, text, replyToMessageId, embed, emptyMap())

        override suspend fun sendMessage(
            convoId: String,
            text: String,
            replyToMessageId: String?,
            embed: BlueskyEmbedInput?,
            knownMentionDids: Map<String, String>,
        ): Result<BlueskyMessage> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.sendMessage(
                            ChatBskyConvoSendMessageInput(
                                convoId = convoId,
                                message =
                                    ChatBskyConvoDefsMessageInput(
                                        text = text,
                                        facets = outgoingFacets(text, knownMentionDids),
                                        embed = embed?.toDmEmbedInput(),
                                        replyTo = replyToMessageId?.let { ChatBskyConvoDefsReplyRef(messageId = it) },
                                    ),
                            ),
                        )
                    val msg = response.data ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    mapMessageView(msg, currentUserDid, isFromMe = true)
                }
            }.onFailure { Timber.e(it, "$TAG: sendMessage($convoId) failed") }

        override suspend fun deleteMessage(
            convoId: String,
            messageId: String,
        ): Result<Unit> =
            runCatching {
                withContext(ioDispatcher) {
                    atProtoClient.chat.bsky.convo.deleteMessageForSelf(
                        ChatBskyConvoDeleteMessageForSelfInput(
                            convoId = convoId,
                            messageId = messageId,
                        ),
                    )
                    Unit
                }
            }.onFailure { Timber.e(it, "$TAG: deleteMessage($convoId, $messageId) failed") }

        override suspend fun leaveConversation(convoId: String): Result<Unit> =
            runCatching {
                withContext(ioDispatcher) {
                    atProtoClient.chat.bsky.convo.leaveConvo(
                        ChatBskyConvoLeaveConvoInput(convoId = convoId),
                    )
                    Unit
                }
            }.onFailure { Timber.e(it, "$TAG: leaveConversation($convoId) failed") }

        override suspend fun muteConversation(convoId: String): Result<Unit> =
            runCatching {
                withContext(ioDispatcher) {
                    atProtoClient.chat.bsky.convo.muteConvo(
                        ChatBskyConvoMuteConvoInput(convoId = convoId),
                    )
                    Unit
                }
            }.onFailure { Timber.e(it, "$TAG: muteConversation($convoId) failed") }

        override suspend fun unmuteConversation(convoId: String): Result<Unit> =
            runCatching {
                withContext(ioDispatcher) {
                    atProtoClient.chat.bsky.convo.unmuteConvo(
                        ChatBskyConvoUnmuteConvoInput(convoId = convoId),
                    )
                    Unit
                }
            }.onFailure { Timber.e(it, "$TAG: unmuteConversation($convoId) failed") }

        override suspend fun updateRead(
            convoId: String,
            messageId: String?,
        ): Result<BlueskyConvo> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.updateRead(
                            ChatBskyConvoUpdateReadInput(
                                convoId = convoId,
                                messageId = messageId,
                            ),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    output.convo.toDomain()
                }
            }.onFailure { Timber.e(it, "$TAG: updateRead($convoId) failed") }

        override suspend fun getOrCreateConversation(memberDids: List<String>): Result<BlueskyConvo> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.chat.bsky.convo.getConvoForMembers(
                            ChatBskyConvoGetConvoForMembersParameters(
                                members = memberDids.map { DID.parse(it) },
                            ),
                        )
                    response.data?.convo?.toDomain()
                        ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                }
            }.onFailure { Timber.e(it, "$TAG: getOrCreateConversation failed") }

        override suspend fun searchUsers(
            query: String,
            limit: Int,
        ): Result<List<BlueskyProfile>> =
            runCatching {
                withContext(ioDispatcher) {
                    val response =
                        atProtoClient.app.bsky.actor.searchActorsTypeahead(
                            AppBskyActorSearchActorsTypeaheadParameters(q = query, limit = limit),
                        )
                    val output =
                        response.data
                            ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
                    output.actors.map { actor ->
                        val canChat =
                            canBeMessaged(
                                allowIncoming = actor.associated?.chat?.allowIncoming,
                                followedByViewer = actor.viewer?.followedBy != null,
                            )
                        BlueskyProfile(
                            did = actor.did.toString(),
                            handle = actor.handle.toString(),
                            displayName = actor.displayName,
                            avatarUrl = actor.avatar?.toString(),
                            chatDisabled = !canChat,
                        )
                    }
                }
            }.onFailure { Timber.e(it, "$TAG: searchUsers($query) failed") }

        // ── Mappers ──────────────────────────────────────────────────────────

        private fun ChatBskyConvoDefsConvoView.toDomain(): BlueskyConvo {
            val myDid = currentUserDid
            return BlueskyConvo(
                id = id,
                rev = rev,
                members = members.map { it.toDomain() },
                lastMessage = lastMessage?.toDomainMessage(myDid),
                unreadCount = unreadCount.toDisplayCount(),
                muted = muted,
                status = status?.toDomainStatus(),
            )
        }

        private fun ChatBskyConvoDefsConvoStatus.toDomainStatus(): String = value

        private fun ChatBskyActorDefsProfileViewBasic.toDomain(): BlueskyProfile =
            BlueskyProfile(
                did = did.toString(),
                handle = handle.toString(),
                displayName = displayName,
                avatarUrl = avatar?.toString(),
                chatDisabled = chatDisabled ?: false,
            )

        private fun ChatBskyConvoDefsConvoViewLastMessageUnion.toDomainMessage(myDid: String?): BlueskyMessage? =
            when (this) {
                is ChatBskyConvoDefsConvoViewLastMessageUnion.MessageView ->
                    mapMessageView(value, myDid)

                is ChatBskyConvoDefsConvoViewLastMessageUnion.DeletedMessageView ->
                    mapDeletedMessageView(value, myDid)

                is ChatBskyConvoDefsConvoViewLastMessageUnion.SystemMessageView,
                is ChatBskyConvoDefsConvoViewLastMessageUnion.Unexpected,
                -> null
            }

        private fun ChatBskyConvoGetMessagesOutputMessagesUnion.toDomain(myDid: String?): BlueskyMessage? =
            when (this) {
                is ChatBskyConvoGetMessagesOutputMessagesUnion.MessageView ->
                    mapMessageView(value, myDid)

                is ChatBskyConvoGetMessagesOutputMessagesUnion.DeletedMessageView ->
                    mapDeletedMessageView(value, myDid)

                is ChatBskyConvoGetMessagesOutputMessagesUnion.SystemMessageView,
                is ChatBskyConvoGetMessagesOutputMessagesUnion.Unexpected,
                -> null
            }

        private fun mapMessageView(
            msg: blue.catbird.petrel.generated.ChatBskyConvoDefsMessageView,
            myDid: String?,
            isFromMe: Boolean? = null,
        ): BlueskyMessage =
            BlueskyMessage(
                id = msg.id,
                rev = msg.rev,
                senderDid = msg.sender.did.toString(),
                text = msg.text,
                sentAt = msg.sentAt.toString().parseIsoDate(),
                isFromMe = isFromMe ?: (msg.sender.did.toString() == myDid),
                repliedTo = msg.replyTo?.let { mapReplyToUnionToDomain(it) },
                reactions =
                    msg.reactions.orEmpty().map { rx ->
                        BlueskyReaction(
                            value = rx.value,
                            senderDid = rx.sender.did.toString(),
                            createdAt = rx.createdAt.toString().parseIsoDate(),
                        )
                    },
                embed = msg.embed?.let { mapEmbedUnionToDomain(it) },
                facets = msg.facets.orEmpty().mapNotNull { it.toDomainFacet() },
            )

        /** Facets for an outgoing DM; null (plain text) when none are found or detection fails. */
        private suspend fun outgoingFacets(
            text: String,
            knownMentionDids: Map<String, String> = emptyMap(),
        ) = facetDetector?.let { d ->
            detectOutgoingDmFacets(text, { d.detectFacets(it, knownMentionDids) }, { d.detectFacetsLocal(it, knownMentionDids) })
        }

        private fun mapDeletedMessageView(
            msg: blue.catbird.petrel.generated.ChatBskyConvoDefsDeletedMessageView,
            myDid: String?,
        ): BlueskyMessage =
            BlueskyMessage(
                id = msg.id,
                rev = msg.rev,
                senderDid = msg.sender.did.toString(),
                text = "",
                sentAt = msg.sentAt.toString().parseIsoDate(),
                isFromMe = msg.sender.did.toString() == myDid,
                isDeleted = true,
            )

        private fun mapEmbedUnionToDomain(embedUnion: ChatBskyConvoDefsMessageViewEmbedUnion): BlueskyMessageEmbed =
            mapDmEmbedUnionToDomain(embedUnion)

        @Suppress("TooGenericExceptionCaught")
        private fun String.parseIsoDate(): Date = parseDmIsoDate(this)
    }

private fun BlueskyEmbedInput.toDmEmbedInput(): ChatBskyConvoDefsMessageInputEmbedUnion =
    ChatBskyConvoDefsMessageInputEmbedUnion.Record(
        AppBskyEmbedRecord(
            record = ComAtprotoRepoStrongRef(uri = ATProtocolURI(postUri), cid = CID(postCid)),
        ),
    )

@Suppress("TooGenericExceptionCaught")
internal fun parseDmIsoDate(value: String): Date =
    try {
        Date.from(Instant.parse(value))
    } catch (_: Exception) {
        try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(value) ?: Date()
        } catch (_: Exception) {
            Date()
        }
    }

internal fun mapDmEmbedUnionToDomain(embedUnion: ChatBskyConvoDefsMessageViewEmbedUnion): BlueskyMessageEmbed =
    when (embedUnion) {
        is ChatBskyConvoDefsMessageViewEmbedUnion.View -> {
            when (val record = embedUnion.value.record) {
                is AppBskyEmbedRecordViewRecordUnion.ViewRecord -> {
                    val thumbnails = mutableListOf<BlueskyEmbedMediaThumbnail>()
                    var mediaCount = 0
                    record.value.embeds.orEmpty().forEach { embed ->
                        when (embed) {
                            is AppBskyEmbedRecordViewRecordEmbedsUnion.View -> {
                                mediaCount += embed.value.images.size
                                embed.value.images.forEach { img ->
                                    thumbnails +=
                                        BlueskyEmbedMediaThumbnail(
                                            thumbUrl = img.thumb.toString(),
                                            alt = img.alt.takeIf { it.isNotBlank() },
                                            isVideo = false,
                                        )
                                }
                            }
                            is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedVideoView -> {
                                mediaCount += 1
                                embed.value.thumbnail?.toString()?.takeIf { it.isNotBlank() }?.let { thumb ->
                                    thumbnails +=
                                        BlueskyEmbedMediaThumbnail(
                                            thumbUrl = thumb,
                                            alt = embed.value.alt?.takeIf { it.isNotBlank() },
                                            isVideo = true,
                                        )
                                }
                            }
                            is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedGalleryView -> {
                                mediaCount += embed.value.items.size
                                embed.value.items.forEach { item ->
                                    if (item is AppBskyEmbedGalleryViewItemsUnion.ViewImage) {
                                        thumbnails +=
                                            BlueskyEmbedMediaThumbnail(
                                                thumbUrl = item.value.thumbnail.toString(),
                                                alt = item.value.alt.takeIf { it.isNotBlank() },
                                                isVideo = false,
                                            )
                                    }
                                }
                            }
                            is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedRecordWithMediaView -> {
                                when (val media = embed.value.media) {
                                    is AppBskyEmbedRecordWithMediaViewMediaUnion.View -> {
                                        mediaCount += media.value.images.size
                                        media.value.images.forEach { img ->
                                            thumbnails +=
                                                BlueskyEmbedMediaThumbnail(
                                                    thumbUrl = img.thumb.toString(),
                                                    alt = img.alt.takeIf { it.isNotBlank() },
                                                    isVideo = false,
                                                )
                                        }
                                    }
                                    is AppBskyEmbedRecordWithMediaViewMediaUnion.AppBskyEmbedVideoView -> {
                                        mediaCount += 1
                                        media.value.thumbnail?.toString()?.takeIf { it.isNotBlank() }?.let { thumb ->
                                            thumbnails +=
                                                BlueskyEmbedMediaThumbnail(
                                                    thumbUrl = thumb,
                                                    alt = media.value.alt?.takeIf { it.isNotBlank() },
                                                    isVideo = true,
                                                )
                                        }
                                    }
                                    is AppBskyEmbedRecordWithMediaViewMediaUnion.AppBskyEmbedGalleryView -> {
                                        mediaCount += media.value.items.size
                                        media.value.items.forEach { item ->
                                            if (item is AppBskyEmbedGalleryViewItemsUnion.ViewImage) {
                                                thumbnails +=
                                                    BlueskyEmbedMediaThumbnail(
                                                        thumbUrl = item.value.thumbnail.toString(),
                                                        alt = item.value.alt.takeIf { it.isNotBlank() },
                                                        isVideo = false,
                                                    )
                                            }
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                            else -> Unit
                        }
                    }
                    val text =
                        (record.value.value as? JsonObject)
                            ?.get("text")
                            ?.jsonPrimitive
                            ?.contentOrNull
                            .orEmpty()
                    val labels =
                        record.value.labels
                            .orEmpty()
                            .map { it.`val` }
                    BlueskyMessageEmbed.Post(
                        uri = record.value.uri.toString(),
                        cid = record.value.cid.toString(),
                        authorDid =
                            record.value.author.did
                                .toString(),
                        authorHandle =
                            record.value.author.handle
                                .toString(),
                        authorDisplayName = record.value.author.displayName,
                        authorAvatarUrl =
                            record.value.author.avatar
                                ?.toString(),
                        text = text,
                        mediaCount = maxOf(mediaCount, thumbnails.size),
                        indexedAt = parseDmIsoDate(record.value.indexedAt.toString()),
                        labels = labels,
                        mediaThumbnails = thumbnails,
                    )
                }
                is AppBskyEmbedRecordViewRecordUnion.ViewNotFound -> BlueskyMessageEmbed.NotFound
                is AppBskyEmbedRecordViewRecordUnion.ViewBlocked -> BlueskyMessageEmbed.Blocked
                is AppBskyEmbedRecordViewRecordUnion.ViewDetached -> BlueskyMessageEmbed.NotFound
                is AppBskyEmbedRecordViewRecordUnion.GeneratorView -> {
                    val gen = record.value
                    BlueskyMessageEmbed.Feed(
                        uri = gen.uri.toString(),
                        cid = gen.cid.toString(),
                        displayName = gen.displayName,
                        creatorDid = gen.creator.did.toString(),
                        creatorHandle = gen.creator.handle.toString(),
                        description = gen.description,
                        avatarUrl = gen.avatar?.toString(),
                        likeCount = gen.likeCount?.toInt(),
                    )
                }
                is AppBskyEmbedRecordViewRecordUnion.ListView -> {
                    val list = record.value
                    BlueskyMessageEmbed.ListRecord(
                        uri = list.uri.toString(),
                        cid = list.cid.toString(),
                        name = list.name,
                        creatorDid = list.creator.did.toString(),
                        creatorHandle = list.creator.handle.toString(),
                        purpose = list.purpose.value,
                        description = list.description,
                        avatarUrl = list.avatar?.toString(),
                        listItemCount = list.listItemCount?.toInt(),
                    )
                }
                is AppBskyEmbedRecordViewRecordUnion.LabelerView -> {
                    val labeler = record.value
                    BlueskyMessageEmbed.Labeler(
                        uri = labeler.uri.toString(),
                        cid = labeler.cid.toString(),
                        creatorDid = labeler.creator.did.toString(),
                        creatorHandle = labeler.creator.handle.toString(),
                        creatorDisplayName = labeler.creator.displayName,
                        avatarUrl = labeler.creator.avatar?.toString(),
                        description = labeler.creator.description,
                        likeCount = labeler.likeCount?.toInt(),
                    )
                }
                is AppBskyEmbedRecordViewRecordUnion.StarterPackViewBasic -> {
                    val pack = record.value
                    val recordObj = pack.record as? JsonObject
                    val packName =
                        recordObj
                            ?.get("name")
                            ?.jsonPrimitive
                            ?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?: "Starter Pack"
                    val packDescription =
                        recordObj
                            ?.get("description")
                            ?.jsonPrimitive
                            ?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                    BlueskyMessageEmbed.StarterPack(
                        uri = pack.uri.toString(),
                        cid = pack.cid.toString(),
                        name = packName,
                        creatorDid = pack.creator.did.toString(),
                        creatorHandle = pack.creator.handle.toString(),
                        description = packDescription,
                        listItemCount = pack.listItemCount?.toInt(),
                        joinedAllTimeCount = pack.joinedAllTimeCount?.toInt(),
                    )
                }
                is AppBskyEmbedRecordViewRecordUnion.Unexpected -> BlueskyMessageEmbed.Unsupported
            }
        }
        is ChatBskyConvoDefsMessageViewEmbedUnion.ChatBskyEmbedJoinLinkView -> {
            when (val preview = embedUnion.value.joinLinkPreview) {
                is ChatBskyEmbedJoinLinkViewJoinLinkPreviewUnion.JoinLinkPreviewView -> {
                    val view = preview.value
                    BlueskyMessageEmbed.GroupInvite(
                        code = view.code,
                        name = view.name,
                        memberCount = view.memberCount.toInt(),
                        memberLimit = view.memberLimit.toInt(),
                        isAvailable = true,
                    )
                }
                is ChatBskyEmbedJoinLinkViewJoinLinkPreviewUnion.DisabledJoinLinkPreviewView -> {
                    BlueskyMessageEmbed.GroupInvite(
                        code = preview.value.code,
                        name = null,
                        memberCount = null,
                        memberLimit = null,
                        isAvailable = false,
                    )
                }
                is ChatBskyEmbedJoinLinkViewJoinLinkPreviewUnion.InvalidJoinLinkPreviewView -> {
                    BlueskyMessageEmbed.GroupInvite(
                        code = preview.value.code,
                        name = null,
                        memberCount = null,
                        memberLimit = null,
                        isAvailable = false,
                    )
                }
                is ChatBskyEmbedJoinLinkViewJoinLinkPreviewUnion.Unexpected -> {
                    BlueskyMessageEmbed.GroupInvite(
                        code = null,
                        name = null,
                        memberCount = null,
                        memberLimit = null,
                        isAvailable = false,
                    )
                }
            }
        }
        is ChatBskyConvoDefsMessageViewEmbedUnion.Unexpected -> BlueskyMessageEmbed.Unsupported
    }

/**
 * Maps the embedded single-level `replyTo` union from a `chat.bsky.convo.defs#messageView`
 * into the lightweight domain [BlueskyRepliedTo].
 *
 * The parent is marked [BlueskyRepliedTo.isUnavailable] when it was deleted, was sent before
 * the viewer joined the group, or is an unrecognized variant.
 */
internal fun mapReplyToUnionToDomain(union: ChatBskyConvoDefsMessageViewReplyToUnion): BlueskyRepliedTo =
    when (union) {
        is ChatBskyConvoDefsMessageViewReplyToUnion.MessageView ->
            BlueskyRepliedTo(
                id = union.value.id,
                senderDid =
                    union.value.sender.did
                        .toString(),
                textPreview = union.value.text,
            )

        is ChatBskyConvoDefsMessageViewReplyToUnion.DeletedMessageView ->
            BlueskyRepliedTo(
                id = union.value.id,
                senderDid =
                    union.value.sender.did
                        .toString(),
                textPreview = "",
                isUnavailable = true,
            )

        // Parent sent before the viewer joined the group: no data is carried.
        is ChatBskyConvoDefsMessageViewReplyToUnion.MessageBeforeUserJoinedGroupView ->
            BlueskyRepliedTo(id = "", senderDid = "", textPreview = "", isUnavailable = true)

        is ChatBskyConvoDefsMessageViewReplyToUnion.Unexpected ->
            BlueskyRepliedTo(id = "", senderDid = "", textPreview = "", isUnavailable = true)
    }
