package blue.catbird.data.repository

import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.MessagePage
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.text.SimpleDateFormat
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
  suspend fun listConversations(cursor: String? = null): Result<ConvoPage>
  suspend fun getConversation(convoId: String): Result<BlueskyConvo>
  suspend fun getMessages(convoId: String, cursor: String? = null): Result<MessagePage>
  suspend fun sendMessage(
    convoId: String,
    text: String,
    replyToMessageId: String? = null,
  ): Result<BlueskyMessage>
  suspend fun deleteMessage(convoId: String, messageId: String): Result<Unit>
  suspend fun leaveConversation(convoId: String): Result<Unit>
  suspend fun muteConversation(convoId: String): Result<Unit>
  suspend fun unmuteConversation(convoId: String): Result<Unit>
  suspend fun updateRead(convoId: String, messageId: String? = null): Result<BlueskyConvo>
  suspend fun getOrCreateConversation(memberDids: List<String>): Result<BlueskyConvo>
  suspend fun searchUsers(query: String, limit: Int = 10): Result<List<BlueskyProfile>>
}

@Singleton
class BlueskyConversationRepositoryImpl @Inject constructor(
  private val atProtoClient: ATProtoClient,
  private val ioDispatcher: CoroutineDispatcher,
) : BlueskyConversationRepository {

  companion object {
    private const val TAG = "BlueskyConvoRepo"
    private const val DEFAULT_CONVO_LIMIT = 25
    private const val DEFAULT_MSG_LIMIT = 50
  }

  private val currentUserDid: String?
    get() = atProtoClient.getDid()

  // ── Read operations ──────────────────────────────────────────────────

  override suspend fun listConversations(cursor: String?): Result<ConvoPage> =
    runCatching {
      withContext(ioDispatcher) {
        val response = atProtoClient.chat.bsky.convo.listConvos(
          ChatBskyConvoListConvosParameters(
            limit = DEFAULT_CONVO_LIMIT,
            cursor = cursor,
          )
        )
        val output = response.data
          ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")

        ConvoPage(
          conversations = output.convos.map { it.toDomain() },
          cursor = output.cursor,
        )
      }
    }.onFailure { Timber.e(it, "$TAG: listConversations failed") }

  override suspend fun getConversation(convoId: String): Result<BlueskyConvo> =
    runCatching {
      withContext(ioDispatcher) {
        val response = atProtoClient.chat.bsky.convo.getConvo(
          ChatBskyConvoGetConvoParameters(convoId = convoId)
        )
        response.data?.convo?.toDomain()
          ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
      }
    }.onFailure { Timber.e(it, "$TAG: getConversation($convoId) failed") }

  override suspend fun getMessages(convoId: String, cursor: String?): Result<MessagePage> =
    runCatching {
      withContext(ioDispatcher) {
        val myDid = currentUserDid
        val response = atProtoClient.chat.bsky.convo.getMessages(
          ChatBskyConvoGetMessagesParameters(
            convoId = convoId,
            limit = DEFAULT_MSG_LIMIT,
            cursor = cursor,
          )
        )
        val output = response.data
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
  ): Result<BlueskyMessage> =
    runCatching {
      withContext(ioDispatcher) {
        val response = atProtoClient.chat.bsky.convo.sendMessage(
          ChatBskyConvoSendMessageInput(
            convoId = convoId,
            message = ChatBskyConvoDefsMessageInput(
              text = text,
              facets = null,
              embed = null,
              replyTo = replyToMessageId?.let {
                ChatBskyConvoDefsReplyRef(messageId = it)
              },
            ),
          )
        )
        val msg = response.data
          ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
        mapMessageView(msg, currentUserDid, isFromMe = true)
      }
    }.onFailure { Timber.e(it, "$TAG: sendMessage($convoId) failed") }

  override suspend fun deleteMessage(convoId: String, messageId: String): Result<Unit> =
    runCatching {
      withContext(ioDispatcher) {
        atProtoClient.chat.bsky.convo.deleteMessageForSelf(
          ChatBskyConvoDeleteMessageForSelfInput(
            convoId = convoId,
            messageId = messageId,
          )
        )
        Unit
      }
    }.onFailure { Timber.e(it, "$TAG: deleteMessage($convoId, $messageId) failed") }

  override suspend fun leaveConversation(convoId: String): Result<Unit> =
    runCatching {
      withContext(ioDispatcher) {
        atProtoClient.chat.bsky.convo.leaveConvo(
          ChatBskyConvoLeaveConvoInput(convoId = convoId)
        )
        Unit
      }
    }.onFailure { Timber.e(it, "$TAG: leaveConversation($convoId) failed") }

  override suspend fun muteConversation(convoId: String): Result<Unit> =
    runCatching {
      withContext(ioDispatcher) {
        atProtoClient.chat.bsky.convo.muteConvo(
          ChatBskyConvoMuteConvoInput(convoId = convoId)
        )
        Unit
      }
    }.onFailure { Timber.e(it, "$TAG: muteConversation($convoId) failed") }

  override suspend fun unmuteConversation(convoId: String): Result<Unit> =
    runCatching {
      withContext(ioDispatcher) {
        atProtoClient.chat.bsky.convo.unmuteConvo(
          ChatBskyConvoUnmuteConvoInput(convoId = convoId)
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
        val response = atProtoClient.chat.bsky.convo.updateRead(
          ChatBskyConvoUpdateReadInput(
            convoId = convoId,
            messageId = messageId,
          )
        )
        val output = response.data
          ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
        output.convo.toDomain()
      }
    }.onFailure { Timber.e(it, "$TAG: updateRead($convoId) failed") }

  override suspend fun getOrCreateConversation(memberDids: List<String>): Result<BlueskyConvo> =
    runCatching {
      withContext(ioDispatcher) {
        val response = atProtoClient.chat.bsky.convo.getConvoForMembers(
          ChatBskyConvoGetConvoForMembersParameters(
            members = memberDids.map { DID.parse(it) },
          )
        )
        response.data?.convo?.toDomain()
          ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
      }
    }.onFailure { Timber.e(it, "$TAG: getOrCreateConversation failed") }

  override suspend fun searchUsers(query: String, limit: Int): Result<List<BlueskyProfile>> =
    runCatching {
      withContext(ioDispatcher) {
        val response = atProtoClient.app.bsky.actor.searchActorsTypeahead(
          AppBskyActorSearchActorsTypeaheadParameters(q = query, limit = limit)
        )
        val output = response.data
          ?: throw IllegalStateException("Empty response (HTTP ${response.responseCode})")
        output.actors.map { actor ->
          BlueskyProfile(
            did = actor.did.toString(),
            handle = actor.handle.toString(),
            displayName = actor.displayName,
            avatarUrl = actor.avatar?.toString(),
            chatDisabled = false,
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
      unreadCount = unreadCount,
      muted = muted,
      status = status?.toDomainStatus(),
    )
  }

  private fun ChatBskyConvoDefsConvoStatus.toDomainStatus(): String =
    when (this) {
      ChatBskyConvoDefsConvoStatus.REQUEST -> "request"
      ChatBskyConvoDefsConvoStatus.ACCEPTED -> "accepted"
    }

  private fun ChatBskyActorDefsProfileViewBasic.toDomain(): BlueskyProfile =
    BlueskyProfile(
      did = did.toString(),
      handle = handle.toString(),
      displayName = displayName,
      avatarUrl = avatar?.toString(),
      chatDisabled = chatDisabled ?: false,
    )

  private fun ChatBskyConvoDefsConvoViewLastMessageUnion.toDomainMessage(
    myDid: String?,
  ): BlueskyMessage? = when (this) {
    is ChatBskyConvoDefsConvoViewLastMessageUnion.MessageView ->
      mapMessageView(value, myDid)

    is ChatBskyConvoDefsConvoViewLastMessageUnion.DeletedMessageView ->
      mapDeletedMessageView(
        value,
        myDid,
      )

    is ChatBskyConvoDefsConvoViewLastMessageUnion.SystemMessageView -> null

    is ChatBskyConvoDefsConvoViewLastMessageUnion.Unexpected -> null
  }

  private fun ChatBskyConvoGetMessagesOutputMessagesUnion.toDomain(
    myDid: String?,
  ): BlueskyMessage? = when (this) {
    is ChatBskyConvoGetMessagesOutputMessagesUnion.MessageView ->
      mapMessageView(value, myDid)

    is ChatBskyConvoGetMessagesOutputMessagesUnion.DeletedMessageView ->
      mapDeletedMessageView(
        value,
        myDid,
      )

    is ChatBskyConvoGetMessagesOutputMessagesUnion.SystemMessageView -> null

    is ChatBskyConvoGetMessagesOutputMessagesUnion.Unexpected -> null
  }

  private fun mapMessageView(
    msg: blue.catbird.petrel.generated.ChatBskyConvoDefsMessageView,
    myDid: String?,
    isFromMe: Boolean? = null,
  ): BlueskyMessage = BlueskyMessage(
    id = msg.id,
    rev = msg.rev,
    senderDid = msg.sender.did.toString(),
    text = msg.text,
    sentAt = msg.sentAt.toString().parseIsoDate(),
    isFromMe = isFromMe ?: (msg.sender.did.toString() == myDid),
    repliedTo = msg.replyTo?.let { mapReplyToUnionToDomain(it) },
  )

  private fun mapDeletedMessageView(
    msg: blue.catbird.petrel.generated.ChatBskyConvoDefsDeletedMessageView,
    myDid: String?,
  ): BlueskyMessage = BlueskyMessage(
    id = msg.id,
    rev = msg.rev,
    senderDid = msg.sender.did.toString(),
    text = "",
    sentAt = msg.sentAt.toString().parseIsoDate(),
    isFromMe = msg.sender.did.toString() == myDid,
    isDeleted = true,
  )

  @Suppress("TooGenericExceptionCaught")
  private fun String.parseIsoDate(): Date = try {
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
      .apply { timeZone = TimeZone.getTimeZone("UTC") }
      .parse(this) ?: Date()
  } catch (_: Exception) {
    Date()
  }
}

/**
 * Maps the embedded single-level `replyTo` union from a `chat.bsky.convo.defs#messageView`
 * into the lightweight domain [BlueskyRepliedTo].
 *
 * The parent is marked [BlueskyRepliedTo.isUnavailable] when it was deleted, was sent before
 * the viewer joined the group, or is an unrecognized variant.
 */
internal fun mapReplyToUnionToDomain(
  union: ChatBskyConvoDefsMessageViewReplyToUnion,
): BlueskyRepliedTo = when (union) {
  is ChatBskyConvoDefsMessageViewReplyToUnion.MessageView ->
    BlueskyRepliedTo(
      id = union.value.id,
      senderDid = union.value.sender.did.toString(),
      textPreview = union.value.text,
    )

  is ChatBskyConvoDefsMessageViewReplyToUnion.DeletedMessageView ->
    BlueskyRepliedTo(
      id = union.value.id,
      senderDid = union.value.sender.did.toString(),
      textPreview = "",
      isUnavailable = true,
    )

  // Parent sent before the viewer joined the group: no data is carried.
  is ChatBskyConvoDefsMessageViewReplyToUnion.MessageBeforeUserJoinedGroupView ->
    BlueskyRepliedTo(id = "", senderDid = "", textPreview = "", isUnavailable = true)

  is ChatBskyConvoDefsMessageViewReplyToUnion.Unexpected ->
    BlueskyRepliedTo(id = "", senderDid = "", textPreview = "", isUnavailable = true)
}
