package blue.catbird.data.repository

import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyMessageEmbed
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyReaction
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.ChatLogPage
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.MessagePage
import blue.catbird.domain.model.UnreadCounts
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.ChatBskyConvoDefsDeletedMessageView
import blue.catbird.petrel.generated.ChatBskyConvoDefsMessageBeforeUserJoinedGroupView
import blue.catbird.petrel.generated.ChatBskyConvoDefsMessageView
import blue.catbird.petrel.generated.ChatBskyConvoDefsMessageViewReplyToUnion
import blue.catbird.petrel.generated.ChatBskyConvoDefsMessageViewSender
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

/**
 * Tests for [BlueskyConversationRepository] using a fake implementation.
 *
 * Validates the repository contract: pagination, error propagation,
 * message operations, and domain model correctness.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BlueskyConversationRepositoryTest {

  private lateinit var repository: FakeBlueskyConversationRepository

  @Before
  fun setUp() {
    repository = FakeBlueskyConversationRepository()
  }

  // ── List conversations ────────────────────────────────────────────────

  @Test
  fun `listConversations returns page with conversations`() = runTest {
    repository.conversations = listOf(
      makeConvo("c1", unreadCount = 2),
      makeConvo("c2", unreadCount = 0),
    )

    val result = repository.listConversations()
    assertTrue(result.isSuccess)
    val page = result.getOrThrow()
    assertEquals(2, page.conversations.size)
    assertEquals("c1", page.conversations[0].id)
    assertEquals(2, page.conversations[0].unreadCount)
  }

  @Test
  fun `listConversations returns cursor for pagination`() = runTest {
    repository.conversations = List(25) { makeConvo("c$it") }
    repository.nextCursor = "cursor_page2"

    val result = repository.listConversations()
    assertTrue(result.isSuccess)
    assertEquals("cursor_page2", result.getOrThrow().cursor)
  }

  @Test
  fun `listConversations with cursor returns next page`() = runTest {
    repository.conversations = listOf(makeConvo("c26"))
    repository.nextCursor = null

    val result = repository.listConversations(cursor = "cursor_page2")
    assertTrue(result.isSuccess)
    assertNull(result.getOrThrow().cursor)
    assertEquals(1, result.getOrThrow().conversations.size)
  }

  @Test
  fun `listConversations returns failure on error`() = runTest {
    repository.shouldFail = true

    val result = repository.listConversations()
    assertTrue(result.isFailure)
    assertTrue(result.exceptionOrNull() is RuntimeException)
  }

  // ── List requests & accept ────────────────────────────────────────────

  @Test
  fun `listConvoRequests returns request convos`() = runTest {
    repository.requests = listOf(makeConvo("r1", status = "request"))
    val result = repository.listConvoRequests()
    assertTrue(result.isSuccess)
    assertEquals(1, result.getOrThrow().conversations.size)
  }

  @Test
  fun `acceptConversation returns rev`() = runTest {
    val result = repository.acceptConversation("r1")
    assertTrue(result.isSuccess)
    assertEquals("rev-accepted", result.getOrThrow())
  }

  // ── Availability & Reactions ──────────────────────────────────────────

  @Test
  fun `getConvoAvailability returns availability and existing convo`() = runTest {
    repository.availability = ConvoAvailability(canChat = true, existingConvo = makeConvo("c1"))
    val result = repository.getConvoAvailability(listOf("did:plc:other"))
    assertTrue(result.isSuccess)
    assertTrue(result.getOrThrow().canChat)
    assertEquals("c1", result.getOrThrow().existingConvo?.id)
  }

  @Test
  fun `addReaction and removeReaction return message with reaction`() = runTest {
    val addResult = repository.addReaction("c1", "m1", "👍")
    assertTrue(addResult.isSuccess)
    assertEquals(1, addResult.getOrThrow().reactions.size)

    val removeResult = repository.removeReaction("c1", "m1", "👍")
    assertTrue(removeResult.isSuccess)
    assertEquals(0, removeResult.getOrThrow().reactions.size)
  }

  @Test
  fun `getUnreadCounts returns unread counts`() = runTest {
    repository.unreadCounts = UnreadCounts(accepted = 5, requests = 2)
    val result = repository.getUnreadCounts()
    assertTrue(result.isSuccess)
    assertEquals(5, result.getOrThrow().accepted)
    assertEquals(2, result.getOrThrow().requests)
  }

  @Test
  fun `updateAllRead returns success`() = runTest {
    val result = repository.updateAllRead("request")
    assertTrue(result.isSuccess)
  }

  @Test
  fun `getLog returns log entries`() = runTest {
    repository.logEntries = listOf(
      ChatLogEntry.MessageCreated(
        rev = "3a",
        convoId = "c1",
        message = makeMessage("m1"),
      ),
      ChatLogEntry.ConvoRead(
        rev = "3b",
        convoId = "c1",
      ),
      ChatLogEntry.Ignored(
        rev = "3c",
        convoId = "c1",
      ),
    )
    val result = repository.getLog(null)
    assertTrue(result.isSuccess)
    val page = result.getOrThrow()
    assertEquals(3, page.entries.size)
    assertTrue(page.entries[0] is ChatLogEntry.MessageCreated)
    assertTrue(page.entries[1] is ChatLogEntry.ConvoRead)
    assertTrue(page.entries[2] is ChatLogEntry.Ignored)
  }

  // ── canBeMessaged helper test ──────────────────────────────────────────

  @Test
  fun `canBeMessaged truth table`() {
    assertFalse(canBeMessaged(allowIncoming = "none", followedByViewer = true))
    assertFalse(canBeMessaged(allowIncoming = "none", followedByViewer = false))

    assertTrue(canBeMessaged(allowIncoming = "all", followedByViewer = true))
    assertTrue(canBeMessaged(allowIncoming = "all", followedByViewer = false))

    assertTrue(canBeMessaged(allowIncoming = "following", followedByViewer = true))
    assertFalse(canBeMessaged(allowIncoming = "following", followedByViewer = false))

    assertTrue(canBeMessaged(allowIncoming = null, followedByViewer = true))
    assertFalse(canBeMessaged(allowIncoming = null, followedByViewer = false))

    assertFalse(canBeMessaged(allowIncoming = "unknown", followedByViewer = true))
  }

  // ── Get conversation ──────────────────────────────────────────────────

  @Test
  fun `getConversation returns matching conversation`() = runTest {
    repository.conversations = listOf(
      makeConvo("target", members = listOf(makeProfile("did:plc:alice")))
    )

    val result = repository.getConversation("target")
    assertTrue(result.isSuccess)
    assertEquals("target", result.getOrThrow().id)
    assertEquals(1, result.getOrThrow().members.size)
  }

  @Test
  fun `getConversation returns failure for unknown ID`() = runTest {
    repository.conversations = emptyList()

    val result = repository.getConversation("nonexistent")
    assertTrue(result.isFailure)
  }

  // ── Send message ──────────────────────────────────────────────────────

  @Test
  fun `sendMessage returns created message on success`() = runTest {
    val result = repository.sendMessage("c1", "Hello, world!")
    assertTrue(result.isSuccess)
    val msg = result.getOrThrow()
    assertEquals("Hello, world!", msg.text)
    assertTrue(msg.isFromMe)
    assertFalse(msg.isDeleted)
  }

  @Test
  fun `sendMessage returns failure on error`() = runTest {
    repository.shouldFail = true

    val result = repository.sendMessage("c1", "Hello")
    assertTrue(result.isFailure)
  }

  // ── Delete message ────────────────────────────────────────────────────

  @Test
  fun `deleteMessage returns success`() = runTest {
    val result = repository.deleteMessage("c1", "msg1")
    assertTrue(result.isSuccess)
  }

  @Test
  fun `deleteMessage returns failure on error`() = runTest {
    repository.shouldFail = true

    val result = repository.deleteMessage("c1", "msg1")
    assertTrue(result.isFailure)
  }

  // ── Mute / unmute ─────────────────────────────────────────────────────

  @Test
  fun `muteConversation returns success`() = runTest {
    val result = repository.muteConversation("c1")
    assertTrue(result.isSuccess)
  }

  @Test
  fun `unmuteConversation returns success`() = runTest {
    val result = repository.unmuteConversation("c1")
    assertTrue(result.isSuccess)
  }

  // ── Leave conversation ────────────────────────────────────────────────

  @Test
  fun `leaveConversation returns success`() = runTest {
    val result = repository.leaveConversation("c1")
    assertTrue(result.isSuccess)
  }

  // ── Get or create conversation ────────────────────────────────────────

  @Test
  fun `getOrCreateConversation returns conversation for member DIDs`() = runTest {
    repository.conversations = listOf(
      makeConvo("existing", members = listOf(
        makeProfile("did:plc:alice"),
        makeProfile("did:plc:bob"),
      ))
    )

    val result = repository.getOrCreateConversation(listOf("did:plc:alice", "did:plc:bob"))
    assertTrue(result.isSuccess)
    assertNotNull(result.getOrThrow())
  }

  @Test
  fun `getOrCreateConversation creates new when none exists`() = runTest {
    repository.conversations = emptyList()

    val result = repository.getOrCreateConversation(listOf("did:plc:charlie"))
    assertTrue(result.isSuccess)
    assertEquals(1, result.getOrThrow().members.size)
  }

  // ── Search users ──────────────────────────────────────────────────────

  @Test
  fun `searchUsers returns matching profiles`() = runTest {
    repository.searchResults = listOf(
      makeProfile("did:plc:alice", handle = "alice.bsky.social"),
      makeProfile("did:plc:alicia", handle = "alicia.bsky.social"),
    )

    val result = repository.searchUsers("ali")
    assertTrue(result.isSuccess)
    assertEquals(2, result.getOrThrow().size)
  }

  @Test
  fun `searchUsers with empty query returns empty list`() = runTest {
    repository.searchResults = emptyList()

    val result = repository.searchUsers("")
    assertTrue(result.isSuccess)
    assertTrue(result.getOrThrow().isEmpty())
  }

  @Test
  fun `searchUsers returns failure on error`() = runTest {
    repository.shouldFail = true

    val result = repository.searchUsers("test")
    assertTrue(result.isFailure)
  }

  // ── Get messages ──────────────────────────────────────────────────────

  @Test
  fun `getMessages returns page with messages`() = runTest {
    repository.messages = listOf(
      makeMessage("m1", text = "Hello"),
      makeMessage("m2", text = "World"),
    )

    val result = repository.getMessages("c1")
    assertTrue(result.isSuccess)
    val page = result.getOrThrow()
    assertEquals(2, page.messages.size)
    assertEquals("Hello", page.messages[0].text)
  }

  @Test
  fun `getMessages with cursor returns next page`() = runTest {
    repository.messages = listOf(makeMessage("m3"))
    repository.messagesCursor = null

    val result = repository.getMessages("c1", cursor = "cursor2")
    assertTrue(result.isSuccess)
    assertNull(result.getOrThrow().cursor)
  }

  // ── Domain model behavior ─────────────────────────────────────────────

  @Test
  fun `BlueskyConvo unread count aggregation across conversations`() {
    val convos = listOf(
      makeConvo("c1", unreadCount = 3),
      makeConvo("c2", unreadCount = 0),
      makeConvo("c3", unreadCount = 7),
    )
    val totalUnread = convos.sumOf { it.unreadCount }
    assertEquals(10, totalUnread)
  }

  @Test
  fun `BlueskyMessage isDeleted flag distinguishes active from deleted`() {
    val active = makeMessage("m1", text = "Hi", isDeleted = false)
    val deleted = makeMessage("m2", text = "", isDeleted = true)
    assertFalse(active.isDeleted)
    assertTrue(deleted.isDeleted)
  }

  @Test
  fun `BlueskyProfile chatDisabled defaults to false`() {
    val profile = makeProfile("did:plc:test")
    assertFalse(profile.chatDisabled)
  }

  // ── replyTo union mapping ─────────────────────────────────────────────

  @Test
  fun `mapReplyToUnion maps a MessageView parent into an available repliedTo`() {
    val parent = ChatBskyConvoDefsMessageView(
      id = "parent-1",
      rev = "rev-parent",
      text = "The original message",
      sender = ChatBskyConvoDefsMessageViewSender(did = DID.parse("did:plc:alice")),
      sentAt = ATProtocolDate("2024-01-01T00:00:00.000Z"),
    )

    val domain = mapReplyToUnionToDomain(
      ChatBskyConvoDefsMessageViewReplyToUnion.MessageView(parent)
    )

    assertEquals("parent-1", domain.id)
    assertEquals("did:plc:alice", domain.senderDid)
    assertEquals("The original message", domain.textPreview)
    assertFalse(domain.isUnavailable)
  }

  @Test
  fun `mapReplyToUnion marks a deleted parent as unavailable`() {
    val deleted = ChatBskyConvoDefsDeletedMessageView(
      id = "parent-2",
      rev = "rev-parent2",
      sender = ChatBskyConvoDefsMessageViewSender(did = DID.parse("did:plc:bob")),
      sentAt = ATProtocolDate("2024-01-01T00:00:00.000Z"),
    )

    val domain = mapReplyToUnionToDomain(
      ChatBskyConvoDefsMessageViewReplyToUnion.DeletedMessageView(deleted)
    )

    assertEquals("parent-2", domain.id)
    assertTrue(domain.isUnavailable)
    assertTrue(domain.textPreview.isEmpty())
  }

  @Test
  fun `mapReplyToUnion marks a pre-join parent as unavailable with no data`() {
    val domain = mapReplyToUnionToDomain(
      ChatBskyConvoDefsMessageViewReplyToUnion.MessageBeforeUserJoinedGroupView(
        ChatBskyConvoDefsMessageBeforeUserJoinedGroupView()
      )
    )

    assertTrue(domain.isUnavailable)
    assertTrue(domain.id.isEmpty())
    assertTrue(domain.senderDid.isEmpty())
  }

  // ── Helpers ───────────────────────────────────────────────────────────

  private fun makeConvo(
    id: String,
    unreadCount: Int = 0,
    muted: Boolean = false,
    members: List<BlueskyProfile> = listOf(makeProfile("did:plc:self")),
    status: String? = null,
  ) = BlueskyConvo(
    id = id,
    rev = "rev-$id",
    members = members,
    lastMessage = null,
    unreadCount = unreadCount,
    muted = muted,
    status = status,
  )

  private fun makeProfile(
    did: String,
    handle: String = "$did.handle",
    displayName: String? = "User",
    chatDisabled: Boolean = false,
  ) = BlueskyProfile(
    did = did,
    handle = handle,
    displayName = displayName,
    avatarUrl = null,
    chatDisabled = chatDisabled,
  )

  private fun makeMessage(
    id: String,
    text: String = "text",
    isFromMe: Boolean = false,
    isDeleted: Boolean = false,
  ) = BlueskyMessage(
    id = id,
    rev = "rev-$id",
    senderDid = if (isFromMe) "did:plc:self" else "did:plc:other",
    text = text,
    sentAt = Date(),
    isFromMe = isFromMe,
    isDeleted = isDeleted,
  )
}

// ---------------------------------------------------------------------------
// Fake repository for unit tests
// ---------------------------------------------------------------------------

class FakeBlueskyConversationRepository : BlueskyConversationRepository {
  var conversations: List<BlueskyConvo> = emptyList()
  var requests: List<BlueskyConvo> = emptyList()
  var nextCursor: String? = null
  var messages: List<BlueskyMessage> = emptyList()
  var messagesCursor: String? = null
  var searchResults: List<BlueskyProfile> = emptyList()
  var availability: ConvoAvailability = ConvoAvailability(canChat = true, existingConvo = null)
  var unreadCounts: UnreadCounts = UnreadCounts(accepted = 0, requests = 0)
  var logEntries: List<ChatLogEntry> = emptyList()
  var shouldFail: Boolean = false
  var sendError: Throwable? = null

  override suspend fun listConversations(
    cursor: String?,
    status: String?,
    readState: String?,
  ): Result<ConvoPage> =
    if (shouldFail) Result.failure(RuntimeException("Network error"))
    else Result.success(ConvoPage(conversations = conversations, cursor = nextCursor))

  override suspend fun listConvoRequests(cursor: String?): Result<ConvoPage> =
    if (shouldFail) Result.failure(RuntimeException("Network error"))
    else Result.success(ConvoPage(conversations = requests, cursor = nextCursor))

  override suspend fun acceptConversation(convoId: String): Result<String?> =
    if (shouldFail) Result.failure(RuntimeException("Accept failed"))
    else Result.success("rev-accepted")

  override suspend fun getConvoAvailability(memberDids: List<String>): Result<ConvoAvailability> =
    if (shouldFail) Result.failure(RuntimeException("Availability failed"))
    else Result.success(availability)

  override suspend fun addReaction(
    convoId: String,
    messageId: String,
    value: String,
  ): Result<BlueskyMessage> =
    if (shouldFail) Result.failure(RuntimeException("AddReaction failed"))
    else Result.success(
      BlueskyMessage(
        id = messageId,
        rev = "rev-reaction",
        senderDid = "did:plc:other",
        text = "text",
        sentAt = Date(),
        reactions = listOf(BlueskyReaction(value = value, senderDid = "did:plc:self", createdAt = Date())),
      )
    )

  override suspend fun removeReaction(
    convoId: String,
    messageId: String,
    value: String,
  ): Result<BlueskyMessage> =
    if (shouldFail) Result.failure(RuntimeException("RemoveReaction failed"))
    else Result.success(
      BlueskyMessage(
        id = messageId,
        rev = "rev-reaction",
        senderDid = "did:plc:other",
        text = "text",
        sentAt = Date(),
        reactions = emptyList(),
      )
    )

  override suspend fun getUnreadCounts(): Result<UnreadCounts> =
    if (shouldFail) Result.failure(RuntimeException("UnreadCounts failed"))
    else Result.success(unreadCounts)

  override suspend fun updateAllRead(status: String): Result<Unit> =
    if (shouldFail) Result.failure(RuntimeException("UpdateAllRead failed"))
    else Result.success(Unit)

  override suspend fun getLog(cursor: String?): Result<ChatLogPage> =
    if (shouldFail) Result.failure(RuntimeException("GetLog failed"))
    else Result.success(ChatLogPage(entries = logEntries, cursor = nextCursor))

  override suspend fun getConversation(convoId: String): Result<BlueskyConvo> =
    if (shouldFail) Result.failure(RuntimeException("Network error"))
    else conversations.find { it.id == convoId }
      ?.let { Result.success(it) }
      ?: Result.failure(NoSuchElementException("Conversation $convoId not found"))

  override suspend fun getMessages(convoId: String, cursor: String?): Result<MessagePage> =
    if (shouldFail) Result.failure(RuntimeException("Network error"))
    else Result.success(MessagePage(messages = messages, cursor = messagesCursor))

  var lastSendReplyToMessageId: String? = null
  var lastSendEmbed: BlueskyEmbedInput? = null

  override suspend fun sendMessage(
    convoId: String,
    text: String,
    replyToMessageId: String?,
    embed: BlueskyEmbedInput?,
  ): Result<BlueskyMessage> {
    lastSendReplyToMessageId = replyToMessageId
    lastSendEmbed = embed
    if (sendError != null) return Result.failure(sendError!!)
    return if (shouldFail) Result.failure(RuntimeException("Send failed"))
    else Result.success(
      BlueskyMessage(
        id = "msg-${System.nanoTime()}",
        rev = "rev-new",
        senderDid = "did:plc:self",
        text = text,
        sentAt = Date(),
        isFromMe = true,
        embed = embed?.let {
          BlueskyMessageEmbed.Post(
            uri = it.postUri,
            cid = it.postCid,
            authorDid = "did:plc:author",
            authorHandle = "author.bsky.social",
            authorDisplayName = "Author",
            authorAvatarUrl = null,
            text = "Embed preview text",
            mediaCount = 0,
            indexedAt = Date(),
            labels = emptyList(),
          )
        },
      )
    )
  }

  override suspend fun deleteMessage(convoId: String, messageId: String): Result<Unit> =
    if (shouldFail) Result.failure(RuntimeException("Delete failed"))
    else Result.success(Unit)

  override suspend fun leaveConversation(convoId: String): Result<Unit> =
    if (shouldFail) Result.failure(RuntimeException("Leave failed"))
    else Result.success(Unit)

  override suspend fun muteConversation(convoId: String): Result<Unit> =
    if (shouldFail) Result.failure(RuntimeException("Mute failed"))
    else Result.success(Unit)

  override suspend fun unmuteConversation(convoId: String): Result<Unit> =
    if (shouldFail) Result.failure(RuntimeException("Unmute failed"))
    else Result.success(Unit)

  override suspend fun updateRead(convoId: String, messageId: String?): Result<BlueskyConvo> =
    if (shouldFail) Result.failure(RuntimeException("UpdateRead failed"))
    else conversations.find { it.id == convoId }
      ?.let { Result.success(it) }
      ?: Result.failure(NoSuchElementException("Conversation $convoId not found"))

  override suspend fun getOrCreateConversation(memberDids: List<String>): Result<BlueskyConvo> {
    if (shouldFail) return Result.failure(RuntimeException("Create failed"))
    val existing = conversations.firstOrNull()
    if (existing != null) return Result.success(existing)
    return Result.success(
      BlueskyConvo(
        id = "new-convo",
        rev = "rev-new",
        members = memberDids.map { did ->
          BlueskyProfile(did = did, handle = "$did.handle", displayName = null, avatarUrl = null)
        },
        lastMessage = null,
        unreadCount = 0,
        muted = false,
        status = null,
      )
    )
  }

  override suspend fun searchUsers(query: String, limit: Int): Result<List<BlueskyProfile>> =
    if (shouldFail) Result.failure(RuntimeException("Search failed"))
    else Result.success(searchResults)
}
